# System Design Day 52: A Centralised Logging System (sizing a pipeline for 2 million lines/s and 51.8 TB/day; how batch size changes compression from 1.0x to 5.6x; agent buffers that lose 41.61% or 0% of a 10-minute outage; why indexers sized for the average fall 86 minutes behind every afternoon; a noisy service that delays everyone by 219 s or no one; and a real full-text index against label-only search over a million lines)

**Goal:**
- Design the system that collects logs from every server and container, keeps them safe, and lets engineers search them during an incident: the ELK/OpenSearch, Splunk, Loki and cloud-logging family.
- Know the choices that matter: **how logs leave the machine** (agents, batching, buffering), **what sits in the middle** (a durable queue), **how they are stored and found** (full-text index or labels + compressed chunks), **how long and where** (hot, warm, cold tiers), and **how one noisy service is kept from hurting the rest**.
- Ready for: "Design a logging system", "Design Splunk/ELK", "How do you search terabytes of logs?", "What happens when the log pipeline is down?", "Full-text index or not?", "How do you control logging cost?", "How do you stop one service from flooding the pipeline?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic, sizes and capacities are assumptions. The logs are synthetic lines from a seeded generator (`LogGen`), not real application logs. `PipelineSim` is a fluid model (one step per second), not real agents, Kafka or indexers. No Elasticsearch, OpenSearch, Loki, Splunk, Fluent Bit or Kafka was run; what I say about them is "as I know it".
- `LogGen`, `LogEstimates`, `LogCompression` and `PipelineSim` print the same output every run; each gave the same md5 on 3 runs.
- `LogQueryCost` measures real time; its ranges come from 7 runs (6 before the build plus the one pasted). Its counts and sizes were the same in all 7.
- **Fixes I made along the way:** my first `LogEstimates` assumed 8x compression for stored chunks and 4x for Kafka batches. `LogCompression` measured 5.6x and 4.3x on my synthetic lines, so I used the measured numbers; that raised the hot tier from 91 TB to 130 TB (label index) and the full-text indexer count from 91 to 99. I also removed a closing line from `LogQueryCost` that said the full-text index "answers in microseconds", because its own Q2 took milliseconds. Later, while checking the practice set, I found I had written "retention must be longer than the worst catch-up"; re-running `PipelineSim`'s model in Python with a 2-hour outage showed that the lag (the age of the oldest unread data) peaked at the outage length, 7,199 s, while catch-up took hours. So I changed it to "longer than the worst lag" in sections 10, 15, 18, 20 and 21.
- **Three things a run showed me:**
  - **Batching is most of the compression.** The same 200,000 lines compressed one line at a time came out *bigger* than the raw text (1.0x); in batches of 100 lines 4.3x; in batches of 10,000 lines 5.6x. A 32 KB preset dictionary brought single lines to 2.4x.
  - **Size the indexers for the peak, not the average.** With ingest swinging between 0.5x and 1.5x of average over a day, indexers that can do 1.2x of average fell 5,188 s (86 minutes) behind every afternoon with no failure at all. At 1.6x they were never behind, except after an outage.
  - **A full-text index is not always faster.** It found one user's 3 lines among a million in 2.7–4.7 µs, where scanning every compressed chunk took 271–306 ms. But for "payment-svc ERROR lines containing declined", intersecting three long posting lists took 5,520.9–6,300.3 µs, while labels pointed straight at 3 chunks and scanning them took 1.7–3.3 ms.
- Builds on system design [Day 6](day-06-message-queues-event-driven.md) (queues), [Day 9](day-09-observability-reliability.md) (observability), [Day 28](day-28-metrics-monitoring.md) (metrics), [Day 29](day-29-distributed-message-queue.md) (Kafka-style logs), [Day 44](day-44-distributed-tracing-system.md) (tracing), [Day 48](day-48-full-text-search-engine.md) (inverted indexes); low-level design [Day 52](../low-level-design/day-52-write-ahead-log.md) (append-only logs, batching fsyncs) is the same idea on one machine.

---

## 1. The problem
> **In one line:** thousands of machines each write a little text all the time, and during an incident someone needs the right ten lines out of billions, in seconds.
>
> **Picture:** every shop in a city keeps a diary. A central archive collects every page each day, files it, and has a reading room where a detective can ask "show me everything about order 9123 between 10:00 and 10:05".

- **Collect** from every host, container and function, without slowing the application.
- **Don't lose lines** when part of the pipeline is down, at least for important services.
- **Search fast** for recent data (the incident is now), slower for older data.
- **Keep cost under control:** logs grow with traffic, and nobody reads most of them.
- **Isolate tenants:** one service's bug must not blind everyone else.

## 2. Key definitions
> **In one line:** the words you need to talk about a logging pipeline.
>
> **Picture:** the labels on the archive's rooms.

| Term | Meaning |
|---|---|
| **Log line / event** | one record: a timestamp, a level, a source and a message, plain text or structured (JSON key-values) |
| **Agent / shipper** | a process on each host (or a sidecar) that tails log files or stdout, batches and sends them (Fluent Bit, Vector, Filebeat, as I know them) |
| **Stream** | lines that share the same labels, e.g. `{service=order-svc, level=ERROR}` |
| **Label** | a small, low-cardinality key-value used to find streams (service, environment, level, region) |
| **Cardinality** | how many distinct values a field has; a user id or request id has millions |
| **Inverted index** | term → list of lines (postings) that contain it; what full-text search engines build (Day 48) |
| **Chunk** | a compressed block of consecutive lines from one stream |
| **Ingest lag / freshness** | how long after a line is written it becomes searchable |
| **Hot / warm / cold tier** | fast storage for recent data; cheaper storage for older; archive for compliance |
| **Retention** | how long each tier keeps data before deleting it |
| **Sampling** | keeping only some lines (1 in N), usually for high-volume, low-value logs |
| **Backpressure** | a slow consumer making producers slow down, buffer or drop |

## 3. Step 1: requirements
> **In one line:** agree on volume, freshness, retention and what queries must be fast.
>
> **Picture:** the archive's service charter on the wall.

**Functional:**
- Collect logs from 40,000 pods across 2,000 services; plain text and JSON.
- Search by time range plus labels (service, level, host) plus text or field (`user=31337`, "timeout").
- Live tail ("show new lines as they arrive") for one service.
- Retention: 7 days searchable fast, 30 days searchable slowly, 1 year archived for audit.
- Alerts on log patterns (e.g. error rate per service) are a nice-to-have; metrics (Day 28) usually do this better.

**Non-functional:**
- Freshness: searchable within 30 s at p99 in normal operation.
- No loss for a 10-minute outage of any part after the agent; a bounded, visible loss beyond that.
- A query over one service and one hour returns in a few seconds; a query over everything is allowed to take longer.
- Applications must never block on logging.
- Cost: the bill should grow slower than traffic, through compression, tiers and sampling.

**Out of scope:** metrics and traces (Days 28, 44), except that logs carry trace ids so you can jump between them.

## 4. Step 2: estimates
> **In one line:** volume decides everything: bytes per day, queue partitions, storage per tier, and how many indexers.
>
> **Picture:** the archive's back-of-envelope plan: pages per day, boxes per shelf, shelves per room.

`LogEstimates` (all inputs are assumptions; the two compression ratios are what `LogCompression` measured below):

```java
public class LogEstimates {                                                     // sizing a central logging system; every input is an assumption
    public static void main(String[] args) {
        long pods = 40_000; int linesPerPodSec = 50, lineBytes = 300; double peak = 2.0;
        double rawMBs = pods * linesPerPodSec * (double) lineBytes / 1e6;       // bytes/s -> MB/s
        double rawTBday = rawMBs * 86_400 / 1e6;
        System.out.printf("ingest: %,d pods x %d lines/s x %d B = %,d lines/s, %.0f MB/s average, %.0f MB/s at a %.0fx peak, %.1f TB/day raw%n",
            pods, linesPerPodSec, lineBytes, pods * linesPerPodSec, rawMBs, rawMBs * peak, peak, rawTBday);
        double kafkaComp = 4.3, partMBs = 10; int bufHours = 6, repl = 3;      // 4.3x: LogCompression, batches of 100 lines
        int parts = (int) Math.ceil(rawMBs * peak / kafkaComp / partMBs);
        double kafkaTB = rawMBs / kafkaComp * bufHours * 3600 * repl / 1e6;
        System.out.printf("buffer: Kafka with %.1fx batch compression carries %.0f MB/s at peak; at %.0f MB/s per partition -> %d partitions; %d h kept x %d replicas = %.1f TB of disk%n",
            kafkaComp, rawMBs * peak / kafkaComp, partMBs, parts, bufHours, repl, kafkaTB);
        double chunkComp = 5.6, ftIndex = 0.5; int hotDays = 7, warmDays = 30, hotRepl = 2;   // 5.6x: LogCompression, 10,000-line chunks; the index size is an assumption, see LogQueryCost
        double hotFt = rawTBday * (1 / chunkComp + ftIndex) * hotDays * hotRepl, hotLabel = rawTBday / chunkComp * hotDays * hotRepl;
        System.out.printf("hot tier, %d days x %d copies: full-text indexed %.0f TB (stored %.1fx compressed + an index %.0f%% of raw); label index + compressed chunks %.0f TB%n",
            hotDays, hotRepl, hotFt, chunkComp, ftIndex * 100, hotLabel);
        double warm = rawTBday / chunkComp * warmDays;
        System.out.printf("warm tier: %d days of compressed chunks in object storage = %.0f TB (object storage keeps its own copies)%n", warmDays, warm);
        double ftNodeTB = 5, ftNodeMBs = 15; int ftByDisk = (int) Math.ceil(hotFt / ftNodeTB), ftByCpu = (int) Math.ceil(rawMBs * peak / ftNodeMBs);
        System.out.printf("full-text indexers: %.0f TB of disk per node -> %d nodes; %.0f MB/s indexed per node at peak -> %d nodes; so %d%n", ftNodeTB, ftByDisk, ftNodeMBs, ftByCpu, Math.max(ftByDisk, ftByCpu));
        double scanGBs = 1;
        double oneSvcHour = rawMBs / 2000 * 3600 / 1000;                        // one of 2,000 equal services, in GB raw
        System.out.printf("a query over one service for one hour: %.2f GB raw (1/2,000 of the traffic); at %.0f GB/s of decompress-and-grep that is %.2f s without a full-text index%n", oneSvcHour, scanGBs, oneSvcHour / scanGBs);
        double allHour = rawMBs * 3600 / 1000;
        System.out.printf("the same text search over every service for one hour: %,.0f GB raw, %.0f s at %.0f GB/s, so it must be split over many readers%n", allHour, allHour / scanGBs, scanGBs);
    }
}
```

Real output (JDK 21):

```text
ingest: 40,000 pods x 50 lines/s x 300 B = 2,000,000 lines/s, 600 MB/s average, 1200 MB/s at a 2x peak, 51.8 TB/day raw
buffer: Kafka with 4.3x batch compression carries 279 MB/s at peak; at 10 MB/s per partition -> 28 partitions; 6 h kept x 3 replicas = 9.0 TB of disk
hot tier, 7 days x 2 copies: full-text indexed 492 TB (stored 5.6x compressed + an index 50% of raw); label index + compressed chunks 130 TB
warm tier: 30 days of compressed chunks in object storage = 278 TB (object storage keeps its own copies)
full-text indexers: 5 TB of disk per node -> 99 nodes; 15 MB/s indexed per node at peak -> 80 nodes; so 99
a query over one service for one hour: 1.08 GB raw (1/2,000 of the traffic); at 1 GB/s of decompress-and-grep that is 1.08 s without a full-text index
the same text search over every service for one hour: 2,160 GB raw, 2160 s at 1 GB/s, so it must be split over many readers
```

- **600 MB/s average, 51.8 TB/day raw.** At 300 B a line (my assumption for a real line with a few fields; the synthetic lines below are shorter, 95.8 B), 2 million lines/s.
- **The queue is small in nodes, big in disk:** 28 partitions carry the peak, but 6 hours of buffer at 3 replicas is 9.0 TB.
- **The index is the cost.** With a full-text index assumed at 50% of the raw size, 7 days hot at 2 copies is 492 TB; labels + compressed chunks are 130 TB. Section 9 measures a bare index at 27% of raw; real engines also store positions and per-field data, so I kept 50% as the assumption.
- **Disk, not CPU, decides the full-text indexer count here:** 99 nodes by disk against 80 by indexing speed.
- **Scanning is fine for narrow queries:** one service for one hour is 1.08 GB, about a second at 1 GB/s. Everything for an hour (2,160 GB) needs many readers in parallel, or an index.

## 5. Step 3: the API
> **In one line:** a write API for agents, a query API for people and tools, and settings per tenant.
>
> **Picture:** the archive's two doors: the loading dock and the reading room.

```text
POST /v1/push                       (agents; batched, compressed)
  { "streams": [ { "labels": {"service":"order-svc","level":"INFO","pod":"o-12"},
                   "lines": [ ["1796550000123", "GET /api/orders/9123 200 21ms user=48213"], ... ] } ] }
  -> 204 | 429 (over quota, retry after) | 503 (back off and buffer)

GET /v1/query?q={service="order-svc",level="ERROR"} |= "timeout"&start=...&end=...&limit=1000
  -> lines, newest first, plus "scanned N chunks, M bytes" so users see the cost

GET /v1/tail?q={service="order-svc"}            (live tail over a WebSocket)

PUT /v1/tenants/{service}/limits  { "ingestMBps": 2, "burstMB": 200, "retentionDays": 7, "sampleDebug": 0.1 }
```

- **Push in batches** (hundreds to thousands of lines, compressed): section 7 shows why.
- **429 and 503 are different:** 429 means "you are over your quota" (drop or sample at the agent); 503 means "we are struggling" (buffer and retry with backoff).
- **The query shows its cost**, so people learn that `user=31337` across all services for a week is expensive.

## 6. Step 4: the data model
> **In one line:** streams identified by labels, holding time-ordered compressed chunks, plus an optional index.
>
> **Picture:** boxes labelled by shop and kind of page, each holding a bundle of pages in date order.

```text
stream:   id = hash(sorted labels)    labels = {service, level, env, region, pod}
chunk:    stream_id, min_ts, max_ts, line_count, raw_bytes, compressed bytes   -> object storage key
index:    (stream labels) -> list of chunks by time         [label index: tiny]
          term -> postings (chunk id or line id)             [full-text index: large]
```

- **Labels must be low-cardinality.** `pod` is fine (40,000 values); `user_id` or `request_id` is not: every value makes a new stream with tiny chunks, and the label index explodes.
- **High-cardinality values live in the line**, found by scanning (label systems) or by the full-text index.
- **Time is the first filter:** every query has a time range, so chunks are organised by time, and old chunks can be moved to cheaper storage whole.

## 7. Step 5: the high-level design
> **In one line:** agents batch and buffer, a durable queue absorbs bursts and outages, indexers build chunks and indexes, and queries fan out over the time range.
>
> **Picture:** shop diaries go into a mail truck (agent), to a sorting warehouse with a big waiting room (queue), then to filing clerks (indexers), and finally to shelves near the reading room (hot) or in the basement (warm, cold).

```text
app -> stdout/file -> [agent: tail, parse, batch, compress, disk buffer] --push--> [ingest gateway: auth, quotas]
        -> [Kafka: partitions by stream, 6 h kept] -> [indexers: build chunks + index, flush every 15 s or 1 MB]
        -> hot store (SSD, 7 days)  -> warm (object storage, 30 days) -> cold archive (1 year)
query -> [query frontend: split by time and stream, cache] -> [queriers: read index, fetch chunks, scan] -> merge, sort, limit
```

- **Applications write to stdout or a local file** and never wait for the network; the agent does the rest.
- **The queue decouples** agents from indexers: an indexer deploy or crash doesn't push back to 40,000 agents (section 10).
- **Indexers flush small and often for freshness** (15 s), then merge small chunks into bigger ones later for compression and fewer objects.
- **Queries split by time** (one sub-query per hour) and run in parallel; recent hours come from the indexers' memory and the hot store.

### A dry run: one error line
1. 10:15:32.123 order-svc writes `ERROR timeout calling inventory-svc after 1040ms user=31337` to stdout.
2. The agent reads it within a second, adds labels `{service=order-svc, level=ERROR, pod=o-12}`, and puts it in the current batch.
3. After 1 s or 1 MB, the batch (say 800 lines) is compressed and pushed; the gateway checks the quota and writes to the Kafka partition for that stream.
4. An indexer appends it to the open chunk for the stream (and, with full text, adds its terms to the in-memory index). It is searchable from the indexer's memory within a few seconds.
5. After 15 s the chunk is flushed to the hot store; at 7 days it moves to object storage; at 30 days only the archive copy remains.
6. A query `{service="order-svc"} |= "user=31337"` for 10:00–10:30 reads the label index, finds the order-svc chunks for that half hour, and scans them.

## 8. Deep dive: compression and batching
> **In one line:** compressors need context; one line alone has none, so ship and store in big batches.
>
> **Picture:** vacuum-packing clothes: one sock in its own bag saves nothing; a full suitcase halves the space.

`LogGen` makes the synthetic lines for this section and the next: a seeded mix of 12 services (some louder than others), 85% INFO and 5% each of DEBUG, WARN and ERROR, with request ids, user ids and durations drawn at random. Its `main` prints the first 8 lines of seed 1:

```java
import java.util.*;
public class LogGen {                                                           // seeded synthetic application logs, shared by the programs below
    static final String[] SVC = {"order-svc", "payment-svc", "inventory-svc", "search-svc", "user-svc", "cart-svc", "shipping-svc", "email-svc", "pricing-svc", "auth-svc", "review-svc", "gateway"};
    static final String[] LEVEL_INFO = {"INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "INFO", "DEBUG", "WARN", "ERROR"};
    final Random r; long ts = 1_796_550_000_000L;                               // 2026-12-06 in ms since 1970
    LogGen(long seed) { r = new Random(seed); }
    String hex(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append("0123456789abcdef".charAt(r.nextInt(16))); return b.toString(); }
    int svcIndex() { double u = r.nextDouble(); int i = (int) (SVC.length * u * u); return Math.min(i, SVC.length - 1); }   // skewed: early services are louder
    String message(String level) {
        int uid = r.nextInt(100_000), ms = 1 + (int) (-Math.log(1 - r.nextDouble()) * 40);
        if (level.equals("ERROR")) return switch (r.nextInt(3)) {
            case 0 -> "timeout calling inventory-svc after " + (1000 + ms) + "ms attempt=" + (1 + r.nextInt(3)) + " req=" + hex(8) + " user=" + uid;
            case 1 -> "java.lang.NullPointerException at com.acme.orders.OrderService.place(OrderService.java:" + (100 + r.nextInt(50)) + ") req=" + hex(8);
            default -> "payment declined code=" + (51 + r.nextInt(5)) + " order=" + r.nextInt(10_000_000) + " user=" + uid;
        };
        if (level.equals("WARN")) return r.nextBoolean() ? "slow query took " + (200 + ms * 5) + "ms rows=" + r.nextInt(5000) + " table=orders" : "retrying request req=" + hex(8) + " attempt=" + (1 + r.nextInt(3));
        if (level.equals("DEBUG")) return "cache " + (r.nextBoolean() ? "hit" : "miss") + " key=product:" + r.nextInt(500_000) + " ttl=" + (60 * (1 + r.nextInt(10))) + "s";
        return switch (r.nextInt(6)) {
            case 0 -> "GET /api/orders/" + r.nextInt(10_000_000) + " 200 " + ms + "ms req=" + hex(8) + " user=" + uid;
            case 1 -> "POST /api/cart/items 201 " + ms + "ms req=" + hex(8) + " user=" + uid;
            case 2 -> "GET /api/search?q=" + hex(4) + " 200 " + ms + "ms req=" + hex(8) + " results=" + r.nextInt(100);
            case 3 -> "user " + uid + " logged in from 10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(256);
            case 4 -> "consumer lag topic=orders partition=" + r.nextInt(32) + " lag=" + r.nextInt(2000);
            default -> "GC pause " + (1 + r.nextInt(30)) + "ms heap=" + (512 + r.nextInt(1536)) + "MB";
        };
    }
    String line() {
        ts += r.nextInt(3);
        int s = svcIndex(); String level = LEVEL_INFO[r.nextInt(LEVEL_INFO.length)];
        long sec = ts / 1000; int milli = (int) (ts % 1000);
        String t = String.format("2026-12-06T%02d:%02d:%02d.%03dZ", (sec / 3600) % 24, (sec / 60) % 60, sec % 60, milli);
        return t + " " + level + " " + SVC[s] + " pod-" + SVC[s].charAt(0) + (s * 7 + r.nextInt(4)) + " " + message(level);
    }
    static List<String> lines(long seed, int n) { LogGen g = new LogGen(seed); List<String> out = new ArrayList<>(n); for (int i = 0; i < n; i++) out.add(g.line()); return out; }
    public static void main(String[] args) { for (String l : lines(1, 8)) System.out.println(l); }
}
```

Real output (JDK 21):

```text
2026-12-06T09:40:00.000Z INFO order-svc pod-o0 consumer lag topic=orders partition=22 lag=569
2026-12-06T09:40:00.001Z INFO gateway pod-g79 GC pause 27ms heap=1612MB
2026-12-06T09:40:00.002Z ERROR order-svc pod-o2 java.lang.NullPointerException at com.acme.orders.OrderService.place(OrderService.java:104) req=a02c692e
2026-12-06T09:40:00.003Z DEBUG inventory-svc pod-i14 cache hit key=product:497357 ttl=180s
2026-12-06T09:40:00.003Z INFO inventory-svc pod-i16 GET /api/search?q=9320 200 124ms req=0a272782 results=15
2026-12-06T09:40:00.004Z INFO order-svc pod-o3 GET /api/orders/698241 200 21ms req=8e60491a user=97001
2026-12-06T09:40:00.004Z INFO order-svc pod-o2 GET /api/orders/4553674 200 132ms req=57e54708 user=17101
2026-12-06T09:40:00.005Z INFO gateway pod-g78 GC pause 11ms heap=1905MB
```

`LogCompression` compresses 200,000 of these lines with the JDK's `Deflater` (zlib), the same bytes in different ways:

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
public class LogCompression {                                                   // real Deflater (zlib) sizes on 200,000 synthetic lines; sizes only, no timing
    static long deflate(byte[] in, int level, byte[] dict) {
        Deflater d = new Deflater(level); if (dict != null) d.setDictionary(dict);
        d.setInput(in); d.finish(); byte[] buf = new byte[8_192]; long n = 0;
        while (!d.finished()) n += d.deflate(buf);
        d.end(); return n;
    }
    static byte[] join(List<String> ls) { return (String.join("\n", ls) + "\n").getBytes(StandardCharsets.UTF_8); }
    static long batched(List<String> ls, int batch, int level, byte[] dict) {
        long n = 0; for (int i = 0; i < ls.size(); i += batch) n += deflate(join(ls.subList(i, Math.min(ls.size(), i + batch))), level, dict); return n;
    }
    public static void main(String[] args) {
        List<String> ls = LogGen.lines(42, 200_000); byte[] all = join(ls); long raw = all.length;
        System.out.printf("%,d lines, %,d bytes raw, %.1f bytes per line%n", ls.size(), raw, (double) raw / ls.size());
        System.out.println("-- the whole file as one stream --");
        for (int lv : new int[]{1, 6, 9}) { long c = deflate(all, lv, null); System.out.printf("level %d: %,d bytes, %.1fx%n", lv, c, (double) raw / c); }
        System.out.println("-- compressed in separate batches (level 6), as an agent ships them --");
        for (int b : new int[]{1, 10, 100, 1_000, 10_000}) { long c = batched(ls, b, 6, null); System.out.printf("batch of %,6d lines: %,11d bytes, %5.1fx%n", b, c, (double) raw / c); }
        byte[] full = join(LogGen.lines(7, 2_000)); byte[] dict = Arrays.copyOfRange(full, full.length - 32_768, full.length);   // trained on other lines
        System.out.println("-- with a 32 KB preset dictionary made from 2,000 other lines --");
        for (int b : new int[]{1, 10, 100}) { long c = batched(ls, b, 6, dict); System.out.printf("batch of %,6d lines: %,11d bytes, %5.1fx%n", b, c, (double) raw / c); }
        System.out.println("-- grouping lines by service inside each 10,000-line batch before compressing --");
        long grouped = 0;
        for (int i = 0; i < ls.size(); i += 10_000) {
            List<String> part = new ArrayList<>(ls.subList(i, i + 10_000)); part.sort(Comparator.comparing(l -> l.split(" ", 4)[2]));   // stable sort keeps time order per service
            grouped += deflate(join(part), 6, null);
        }
        System.out.printf("grouped: %,d bytes, %.2fx (ungrouped %.2fx)%n", grouped, (double) raw / grouped, (double) raw / batched(ls, 10_000, 6, null));
        System.out.println("-- templates: tokens with a digit become <*>, stored as template id + parameters --");
        Map<String, Integer> tid = new LinkedHashMap<>(); StringBuilder ids = new StringBuilder(), params = new StringBuilder();
        for (String l : ls) {
            String[] t = l.split(" "); StringBuilder tpl = new StringBuilder(); List<String> ps = new ArrayList<>();
            for (int k = 0; k < t.length; k++) {
                if (k == 0 || t[k].chars().anyMatch(Character::isDigit)) { tpl.append("<*> "); ps.add(t[k]); } else tpl.append(t[k]).append(' ');
            }
            int id = tid.computeIfAbsent(tpl.toString(), x -> tid.size()); ids.append(id).append('\n'); params.append(String.join(" ", ps)).append('\n');
        }
        byte[] tb = String.join("\n", tid.keySet()).getBytes(StandardCharsets.UTF_8), ib = ids.toString().getBytes(StandardCharsets.UTF_8), pb = params.toString().getBytes(StandardCharsets.UTF_8);
        long tc = deflate(tb, 6, null), ic = deflate(ib, 6, null), pc = deflate(pb, 6, null), plain = deflate(all, 6, null);
        System.out.printf("%,d distinct templates; compressed: templates %,d + ids %,d + parameters %,d = %,d bytes, %.1fx (plain level 6: %.1fx)%n",
            tid.size(), tc, ic, pc, tc + ic + pc, (double) raw / (tc + ic + pc), (double) raw / plain);
        System.out.printf("the parameters are %.0f%% of the compressed bytes: ids, users, timestamps and durations are what is left to store%n", 100.0 * pc / (tc + ic + pc));
    }
}
```

Real output (JDK 21):

```text
200,000 lines, 19,162,850 bytes raw, 95.8 bytes per line
-- the whole file as one stream --
level 1: 4,408,676 bytes, 4.3x
level 6: 3,390,673 bytes, 5.7x
level 9: 3,230,109 bytes, 5.9x
-- compressed in separate batches (level 6), as an agent ships them --
batch of      1 lines:  20,141,965 bytes,   1.0x
batch of     10 lines:   8,062,084 bytes,   2.4x
batch of    100 lines:   4,451,244 bytes,   4.3x
batch of  1,000 lines:   3,549,703 bytes,   5.4x
batch of 10,000 lines:   3,406,101 bytes,   5.6x
-- with a 32 KB preset dictionary made from 2,000 other lines --
batch of      1 lines:   7,858,639 bytes,   2.4x
batch of     10 lines:   4,364,264 bytes,   4.4x
batch of    100 lines:   3,540,820 bytes,   5.4x
-- grouping lines by service inside each 10,000-line batch before compressing --
grouped: 3,393,559 bytes, 5.65x (ungrouped 5.63x)
-- templates: tokens with a digit become <*>, stored as template id + parameters --
696 distinct templates; compressed: templates 3,832 + ids 201,708 + parameters 3,108,379 = 3,313,919 bytes, 5.8x (plain level 6: 5.7x)
the parameters are 94% of the compressed bytes: ids, users, timestamps and durations are what is left to store
```

| How the 19.2 MB were compressed (level 6 unless stated) | Ratio |
|---|---|
| one line at a time | 1.0x (bigger than raw: 20.1 MB) |
| batches of 10 lines | 2.4x |
| batches of 100 lines | 4.3x |
| batches of 1,000 lines | 5.4x |
| batches of 10,000 lines | 5.6x |
| one line at a time with a 32 KB preset dictionary | 2.4x |
| batches of 100 lines with the dictionary | 5.4x |
| the whole file, level 1 / 6 / 9 | 4.3x / 5.7x / 5.9x |

- **A single line costs more than raw** because each zlib stream has a header and checksum, and there is nothing earlier to point back to.
- **A preset dictionary gives small batches the context** they lack (2.4x for single lines), which is what dictionary compression in zstd is for, as I know it. Above 1,000 lines a batch has its own context and the dictionary adds little.
- **Level 9 buys little over level 6** (5.9x against 5.7x); level 1 gives 4.3x and is meant to be the fastest (I did not time the levels). Logging systems tend to use fast codecs (Snappy, LZ4, zstd at a low level) on the write path, as I know them.
- **My lines compress less than real logs probably do:** each carries random request ids, user ids, durations and timestamps, and those are 94% of the compressed bytes in the template test. Real logs often have more repeated text; the 5.6x here is a floor for planning, not a promise.
- **Two ideas that did not help here:** grouping lines by service inside a batch gave 5.65x against 5.63x, and turning lines into 696 templates plus parameters gave 5.8x against 5.7x. Deflater already finds the repeated text; what remains is the variable part. (Templates still help people: "this error pattern went from 10 to 10,000 a minute".)

## 9. Deep dive: full-text index or labels (timed)
> **In one line:** an index pays at write time and in storage so queries are instant; labels pay almost nothing up front and scan at query time.
>
> **Picture:** a library with a card catalogue for every word, against one that only sorts books by shelf and lets you skim.

`LogQueryCost` builds both over 1,000,000 synthetic lines: an inverted index of every token (after the timestamp) to line ids, and a label index over 48 streams (12 services × 4 levels) holding compressed chunks of up to 2,000 lines (Deflater level 1). Then it runs three queries both ways and checks they return the same count. Ranges over 7 runs:

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
public class LogQueryCost {                                                     // one million synthetic lines: a full-text index against labels + compressed chunks; timed
    static int[] grow(int[] a) { return Arrays.copyOf(a, a.length * 2); }
    static byte[] deflate(byte[] in) { Deflater d = new Deflater(1); d.setInput(in); d.finish(); byte[] buf = new byte[in.length + 64]; int n = 0; while (!d.finished()) n += d.deflate(buf, n, buf.length - n); d.end(); return Arrays.copyOf(buf, n); }
    static String inflate(byte[] c, int rawLen) { try { Inflater f = new Inflater(); f.setInput(c); byte[] out = new byte[rawLen]; int n = 0; while (n < rawLen) n += f.inflate(out, n, rawLen - n); f.end(); return new String(out, StandardCharsets.ISO_8859_1); } catch (DataFormatException e) { throw new RuntimeException(e); } }
    record Chunk(String stream, byte[] data, int rawLen, int lines) {}
    static boolean hasToken(String text, String tok) {                          // tok must be followed by a space or a line end, so user=123 does not match user=1234
        for (int i = text.indexOf(tok); i >= 0; i = text.indexOf(tok, i + 1)) { int e = i + tok.length(); if ((i == 0 || text.charAt(i - 1) == ' ' || text.charAt(i - 1) == '\n') && (e == text.length() || text.charAt(e) == ' ' || text.charAt(e) == '\n')) return true; }
        return false;
    }
    static long countIn(String text, String tok) { long n = 0; for (String l : text.split("\n")) if (hasToken(l, tok)) n++; return n; }
    static long countIn(String text, String a, String b) { long n = 0; for (String l : text.split("\n")) if (hasToken(l, a) && l.contains(b)) n++; return n; }
    public static void main(String[] args) {
        int N = 1_000_000; List<String> lines = LogGen.lines(42, N); long raw = 0; for (String l : lines) raw += l.length() + 1;
        System.out.printf("%,d lines, %.1f MB raw%n", N, raw / 1e6);
        // full-text: every space-separated token (after the timestamp) -> the ids of the lines that have it
        long t0 = System.nanoTime(); Map<String, int[]> post = new HashMap<>(); Map<String, Integer> len = new HashMap<>(); long postings = 0;
        for (int id = 0; id < N; id++) {
            String[] tok = lines.get(id).split(" ");
            for (int k = 1; k < tok.length; k++) {
                int[] p = post.computeIfAbsent(tok[k], x -> new int[2]); int m = len.getOrDefault(tok[k], 0);
                if (m > 0 && p[m - 1] == id) continue;                         // the same token twice in one line counts once
                if (m == p.length) { p = grow(p); post.put(tok[k], p); }
                p[m] = id; len.put(tok[k], m + 1); postings++;
            }
        }
        long ftMs = (System.nanoTime() - t0) / 1_000_000;
        long termBytes = 0, vint = 0;
        for (var e : post.entrySet()) { termBytes += e.getKey().length(); int[] p = e.getValue(); int prev = 0; for (int i = 0; i < len.get(e.getKey()); i++) { int gap = p[i] - prev; prev = p[i]; vint += gap < 128 ? 1 : gap < 16_384 ? 2 : gap < 2_097_152 ? 3 : 4; } }
        System.out.printf("full-text index: built in %,d ms; %,d distinct terms, %,d postings; as 4-byte ints %.1f MB, as delta varints %.1f MB, plus %.1f MB of term text = %.0f%% of raw with varints%n",
            ftMs, post.size(), postings, postings * 4 / 1e6, vint / 1e6, termBytes / 1e6, 100.0 * (vint + termBytes) / raw);
        // labels: stream = service + level; each stream's lines go into compressed chunks of up to 2,000 lines
        t0 = System.nanoTime(); Map<String, List<String>> open = new TreeMap<>(); List<Chunk> chunks = new ArrayList<>(); Map<String, List<Chunk>> byStream = new TreeMap<>();
        for (String l : lines) {
            String[] f = l.split(" ", 4); String stream = "{service=" + f[2] + ",level=" + f[1] + "}";
            List<String> buf = open.computeIfAbsent(stream, x -> new ArrayList<>()); buf.add(l);
            if (buf.size() == 2_000) { byte[] b = (String.join("\n", buf) + "\n").getBytes(StandardCharsets.ISO_8859_1); Chunk c = new Chunk(stream, deflate(b), b.length, buf.size()); chunks.add(c); byStream.computeIfAbsent(stream, x -> new ArrayList<>()).add(c); buf.clear(); }
        }
        for (var e : open.entrySet()) if (!e.getValue().isEmpty()) { byte[] b = (String.join("\n", e.getValue()) + "\n").getBytes(StandardCharsets.ISO_8859_1); Chunk c = new Chunk(e.getKey(), deflate(b), b.length, e.getValue().size()); chunks.add(c); byStream.computeIfAbsent(e.getKey(), x -> new ArrayList<>()).add(c); }
        long chMs = (System.nanoTime() - t0) / 1_000_000; long comp = chunks.stream().mapToLong(c -> c.data().length).sum();
        System.out.printf("label index: built in %,d ms; %d streams, %,d chunks, %.1f MB compressed (%.1fx, Deflater level 1); the index itself is %d stream names%n", chMs, byStream.size(), chunks.size(), comp / 1e6, (double) raw / comp, byStream.size());
        String user = "user=31337";
        // Q1: a needle across everything
        t0 = System.nanoTime(); long a1 = len.getOrDefault(user, 0); long q1ft = System.nanoTime() - t0;
        t0 = System.nanoTime(); long b1 = 0; for (Chunk c : chunks) b1 += countIn(inflate(c.data(), c.rawLen()), user); long q1lab = System.nanoTime() - t0;
        t0 = System.nanoTime(); long b1p = chunks.parallelStream().mapToLong(c -> countIn(inflate(c.data(), c.rawLen()), user)).sum(); long q1par = System.nanoTime() - t0;
        if (a1 != b1 || b1 != b1p) throw new AssertionError(a1 + " " + b1 + " " + b1p);
        System.out.printf("Q1 lines with %s anywhere (%d lines): full-text lookup %,.1f us; labels scan every chunk %,d ms on 1 thread (%.0f MB/s of raw text), %,d ms on 8%n",
            user, a1, q1ft / 1e3, q1lab / 1_000_000, raw / 1e6 / (q1lab / 1e9), q1par / 1_000_000);
        // Q2: narrow by labels, then a word
        t0 = System.nanoTime(); int[] s = post.get("payment-svc"), e = post.get("ERROR"), w = post.get("declined"); long a2 = 0; int i = 0, j = 0, k = 0;
        int ls = len.get("payment-svc"), le = len.get("ERROR"), lw = len.get("declined");
        while (i < ls && j < le && k < lw) { int m = Math.max(s[i], Math.max(e[j], w[k])); if (s[i] == m && e[j] == m && w[k] == m) { a2++; i++; j++; k++; } else { if (s[i] < m) i++; if (e[j] < m) j++; if (w[k] < m) k++; } }
        long q2ft = System.nanoTime() - t0;
        t0 = System.nanoTime(); long b2 = 0; int read = 0; for (Chunk c : byStream.get("{service=payment-svc,level=ERROR}")) { b2 += countIn(inflate(c.data(), c.rawLen()), "declined"); read++; } long q2lab = System.nanoTime() - t0;
        if (a2 != b2) throw new AssertionError(a2 + " " + b2);
        System.out.printf("Q2 {service=payment-svc, level=ERROR} containing declined (%d lines): full-text intersection of 3 posting lists %,.1f us; labels read %d of %,d chunks in %,.1f ms%n", a2, q2ft / 1e3, read, chunks.size(), q2lab / 1e6);
        // Q3: one user in one service, which the labels can narrow only to the service
        t0 = System.nanoTime(); long b3 = 0; int read3 = 0; for (var en : byStream.entrySet()) if (en.getKey().startsWith("{service=order-svc,")) for (Chunk c : en.getValue()) { b3 += countIn(inflate(c.data(), c.rawLen()), user); read3++; } long q3lab = System.nanoTime() - t0;
        System.out.printf("Q3 %s in {service=order-svc} (%d lines): labels read %,d of %,d chunks in %,d ms, since the user id is not a label%n", user, b3, read3, chunks.size(), q3lab / 1_000_000);
    }
}
```

Real output (JDK 21):

```text
1,000,000 lines, 95.8 MB raw
full-text index: built in 1,322 ms; 1,069,064 distinct terms, 8,407,801 postings; as 4-byte ints 33.6 MB, as delta varints 12.3 MB, plus 13.8 MB of term text = 27% of raw with varints
label index: built in 880 ms; 48 streams, 527 chunks, 20.0 MB compressed (4.8x, Deflater level 1); the index itself is 48 stream names
Q1 lines with user=31337 anywhere (3 lines): full-text lookup 3.6 us; labels scan every chunk 277 ms on 1 thread (345 MB/s of raw text), 42 ms on 8
Q2 {service=payment-svc, level=ERROR} containing declined (1929 lines): full-text intersection of 3 posting lists 5,767.4 us; labels read 3 of 527 chunks in 1.7 ms
Q3 user=31337 in {service=order-svc} (1 lines): labels read 147 of 527 chunks in 74 ms, since the user id is not a label
```

| | Full-text index | Labels + chunks |
|---|---|---|
| build 1 M lines | 1,225–1,372 ms | 794–1,112 ms (including compression) |
| size | 26.1 MB of postings (delta varints) and terms, 27% of raw | 20.0 MB of chunks (4.8x) and 48 stream names |
| Q1 `user=31337` anywhere (3 lines) | 2.7–4.7 µs | 271–306 ms scanning all 527 chunks on 1 thread, 42–55 ms on 8 |
| Q2 payment-svc, ERROR, "declined" (1,929 lines) | 5,520.9–6,300.3 µs (intersecting 3 lists) | 1.7–3.3 ms (3 chunks) |
| Q3 `user=31337` in order-svc (1 line) | (one lookup, like Q1) | 72–77 ms (147 chunks) |

- **Cardinality bloats the index:** 1,069,064 distinct terms for a million lines, because every request id is new. Real systems often skip or hash such fields, as I know it.
- **The needle query is where the index wins**, by about five orders of magnitude here: 2.7–4.7 µs against 271–306 ms.
- **Common terms make the index slow:** `payment-svc` and `ERROR` each have long posting lists, and my plain merge walks them: 5,520.9–6,300.3 µs. Real engines skip through long lists (skip lists, block-max), as I know it, so they would do better than my loop. Labels went straight to the 3 chunks of one stream.
- **Scanning speed is the label system's budget:** decompress and search ran at 313–353 MB/s of raw text per core here, and 8 threads cut the full scan to 42–55 ms. At that rate the estimate's "1 GB/s" needs about 2.8–3.2 cores per query.
- **A middle way** (as I know it): label systems add small per-chunk filters (bloom filters of tokens) so scans skip chunks that cannot match; full-text systems index only chosen fields.

## 10. Deep dive: buffering, backpressure and freshness
> **In one line:** buffer on disk at the agent, keep hours in the queue, and give indexers headroom above the daily peak.
>
> **Picture:** a mail truck with a big boot, a warehouse that can hold a day's post, and enough clerks for the busiest hour, not the average one.

`PipelineSim` models three situations, one step per second:

```java
import java.util.*;
public class PipelineSim {                                                      // a fluid model of the pipeline, one step per second; seeded, not real servers
    static final double AVG_MBS = 600;                                          // the average ingest from LogEstimates
    // lag of the data being indexed at time t: how long ago the bytes now being indexed were produced (first in, first out)
    static int[] fifoLag(double[] in, double[] out) {
        int n = in.length; double[] P = new double[n + 1], Q = new double[n + 1];
        for (int t = 0; t < n; t++) { P[t + 1] = P[t] + in[t]; Q[t + 1] = Q[t] + out[t]; }
        int[] lag = new int[n]; int s = 0;
        for (int t = 0; t < n; t++) { while (s < t && P[s + 1] <= Q[t + 1] + 1e-9) s++; lag[t] = t - s; }
        return lag;
    }
    static String hm(int sec) { return String.format("%02d:%02d", sec / 3600 % 24, sec / 60 % 60); }
    public static void main(String[] args) {
        System.out.println("-- A: agents ship straight to the indexers, which are down for 10 minutes --");
        Random r = new Random(52); int pods = 40_000; double[] rate = new double[pods]; double sigma = 1.0, median = 15.0 / Math.exp(sigma * sigma / 2);   // KB/s, mean 15
        for (int i = 0; i < pods; i++) rate[i] = median * Math.exp(sigma * r.nextGaussian());
        double outageBytes = 0; for (double x : rate) outageBytes += x * 600;
        for (double bufMB : new double[]{8, 64, 1024}) {
            int losing = 0; double lost = 0;
            for (double x : rate) { double over = x * 600 - bufMB * 1000; if (over > 0) { losing++; lost += over; } }
            System.out.printf("buffer %,5.0f MB per pod: %,6d of %,d pods drop lines, %,8.0f MB lost = %5.2f%% of the %,.0f MB written during the outage%n", bufMB, losing, pods, lost / 1000, 100 * lost / outageBytes, outageBytes / 1000);
        }
        double max = Arrays.stream(rate).max().getAsDouble(); Arrays.sort(rate);
        System.out.printf("pod rates: median %.1f KB/s, 99th percentile %.1f KB/s, loudest %.1f KB/s; an 8 MB buffer lasts %.0f s on the median pod and %.0f s on the loudest%n",
            rate[pods / 2], rate[pods * 99 / 100], max, 8000 / rate[pods / 2], 8000 / max);

        System.out.println("-- B: agents -> Kafka (6 h kept) -> indexers; ingest follows a day curve between 0.5x and 1.5x of average --");
        int day = 86_400, n = 2 * day; double[] in = new double[n];
        for (int t = 0; t < n; t++) in[t] = 1 + 0.5 * Math.sin(2 * Math.PI * (t - 6 * 3600) / day);   // peak at 12:00, trough at 00:00
        for (double cap : new double[]{1.2, 1.6, 2.0}) {
            for (int start : new int[]{-1, 3 * 3600, 12 * 3600}) {
                double[] out = new double[n]; double backlog = 0, lostMB = 0;
                for (int t = 0; t < n; t++) {
                    backlog += in[t];
                    boolean down = start >= 0 && t >= day + start && t < day + start + 1800;   // a 30-minute indexer outage on day 2
                    double c = down ? 0 : Math.min(cap, backlog); out[t] = c; backlog -= c;
                }
                int[] lag = fifoLag(in, out); int worst = 0, at = 0, back = -1;
                for (int t = day; t < n; t++) if (lag[t] > worst) { worst = lag[t]; at = t; }
                for (int t = at; t < n; t++) if (lag[t] <= 60) { back = t; break; }
                if (worst > 6 * 3600) lostMB = -1;
                String what = start < 0 ? "no outage      " : "outage at " + hm(start);
                System.out.printf("capacity %.1fx, %s: worst lag %,6d s at %s; %s%s%n", cap, what, worst, hm(at), worst <= 60 ? "never behind by more than a minute" : back < 0 ? "still behind at the end of the day" : "under 60 s again at " + hm(back),
                    lostMB < 0 ? "; older than 6 h, so Kafka deleted unread data" : "");
            }
        }

        System.out.println("-- C: 100 equal services, capacity 1.6x; one service logs 100x its normal volume for 15 minutes --");
        int T = 3600, b0 = 600, b1 = 1500; double per = 0.01, cap = 1.6;
        double[] quietIn = new double[T], noisyIn = new double[T];
        for (int t = 0; t < T; t++) { quietIn[t] = 99 * per; noisyIn[t] = (t >= b0 && t < b1 ? 100 : 1) * per; }
        // shared FIFO: one queue for everyone
        double[] allIn = new double[T], allOut = new double[T]; double q = 0;
        for (int t = 0; t < T; t++) { allIn[t] = quietIn[t] + noisyIn[t]; q += allIn[t]; allOut[t] = Math.min(cap, q); q -= allOut[t]; }
        int[] lagF = fifoLag(allIn, allOut); int wF = Arrays.stream(lagF).max().getAsInt();
        System.out.printf("one shared queue: a quiet service's lines wait up to %d s; nothing is dropped%n", wF);
        // a per-service quota: anything above 10x a service's normal volume is dropped
        double dropped = 0, burst = 0;
        for (int t = 0; t < T; t++) { double keep = Math.min(noisyIn[t], 10 * per); dropped += noisyIn[t] - keep; burst += noisyIn[t]; }
        System.out.printf("a quota of 10x normal per service: quiet services wait 0 s (total stays %.2fx, under 1.6x); the noisy service loses %.0f%% of its lines in that hour%n", 99 * per + 10 * per, 100 * dropped / burst);
        // fair sharing: each service's own queue; quiet services are under their fair share, so they are served first and the noisy one gets the rest
        double[] nOut = new double[T]; double nq = 0;
        for (int t = 0; t < T; t++) { nq += noisyIn[t]; nOut[t] = Math.min(cap - quietIn[t], nq); nq -= nOut[t]; }
        int[] lagN = fifoLag(noisyIn, nOut); int wN = Arrays.stream(lagN).max().getAsInt(), endN = -1;
        for (int t = b1; t < T; t++) if (lagN[t] <= 1) { endN = t; break; }
        System.out.printf("fair sharing per service: quiet services wait 0 s; the noisy service's own lines wait up to %d s and are caught up %d s after its burst ends; nothing is dropped%n", wN, endN - b1);
        System.out.printf("in bytes: the burst adds %.0f MB/s for %d minutes, %,.0f GB above what 1.6x capacity can index at the time%n", 0.99 * AVG_MBS, (b1 - b0) / 60, (allIn[b0] - cap) * AVG_MBS * (b1 - b0) / 1000);
    }
}
```

Real output (JDK 21):

```text
-- A: agents ship straight to the indexers, which are down for 10 minutes --
buffer     8 MB per pod: 14,052 of 40,000 pods drop lines,  149,362 MB lost = 41.61% of the 358,916 MB written during the outage
buffer    64 MB per pod:    287 of 40,000 pods drop lines,    8,784 MB lost =  2.45% of the 358,916 MB written during the outage
buffer 1,024 MB per pod:      0 of 40,000 pods drop lines,        0 MB lost =  0.00% of the 358,916 MB written during the outage
pod rates: median 9.1 KB/s, 99th percentile 92.4 KB/s, loudest 842.1 KB/s; an 8 MB buffer lasts 880 s on the median pod and 9 s on the loudest
-- B: agents -> Kafka (6 h kept) -> indexers; ingest follows a day curve between 0.5x and 1.5x of average --
capacity 1.2x, no outage      : worst lag  5,188 s at 17:48; under 60 s again at 21:41
capacity 1.2x, outage at 03:00: worst lag  5,188 s at 17:48; under 60 s again at 21:41
capacity 1.2x, outage at 12:00: worst lag  6,988 s at 18:18; under 60 s again at 22:37
capacity 1.6x, no outage      : worst lag      0 s at 00:00; never behind by more than a minute
capacity 1.6x, outage at 03:00: worst lag  1,799 s at 03:29; under 60 s again at 03:51
capacity 1.6x, outage at 12:00: worst lag  1,799 s at 12:29; under 60 s again at 16:05
capacity 2.0x, no outage      : worst lag      0 s at 00:00; never behind by more than a minute
capacity 2.0x, outage at 03:00: worst lag  1,799 s at 03:29; under 60 s again at 03:45
capacity 2.0x, outage at 12:00: worst lag  1,799 s at 12:29; under 60 s again at 13:52
-- C: 100 equal services, capacity 1.6x; one service logs 100x its normal volume for 15 minutes --
one shared queue: a quiet service's lines wait up to 219 s; nothing is dropped
a quota of 10x normal per service: quiet services wait 0 s (total stays 1.09x, under 1.6x); the noisy service loses 87% of its lines in that hour
fair sharing per service: quiet services wait 0 s; the noisy service's own lines wait up to 575 s and are caught up 584 s after its burst ends; nothing is dropped
in bytes: the burst adds 594 MB/s for 15 minutes, 211 GB above what 1.6x capacity can index at the time
```

**A: agents shipping straight to the indexers, which are down for 10 minutes** (40,000 pods; pod rates spread widely, median 9.1 KB/s, loudest 842.1 KB/s):

| Agent buffer per pod | Pods that drop lines | Lost |
|---|---|---|
| 8 MB in memory | 14,052 | 41.61% of the outage's lines |
| 64 MB in memory | 287 | 2.45% |
| 1 GB on disk | 0 | 0% |

- **The loudest pods lose first:** 8 MB lasts 880 s on the median pod and 9 s on the loudest. They are usually the ones you need during the incident.
- **Memory buffers are also lost on restart**, which is when you most want the last lines; disk buffers survive it.

**B: with Kafka (6 h) between agents and indexers; ingest follows a day curve from 0.5x to 1.5x of average; a 30-minute indexer outage:**

| Indexer capacity | No outage | Outage at 03:00 | Outage at 12:00 |
|---|---|---|---|
| 1.2x average | 5,188 s behind at 17:48, caught up at 21:41 | the same (caught up before the peak) | 6,988 s behind at 18:18, caught up at 22:37 |
| 1.6x average | never more than 60 s behind | 1,799 s, caught up at 03:51 | 1,799 s, caught up at 16:05 |
| 2.0x average | never more than 60 s behind | 1,799 s, caught up at 03:45 | 1,799 s, caught up at 13:52 |

- **Capacity below the peak means daily lag** without any failure: 1.2x is under the 1.5x peak, so logs were up to 86 minutes old every afternoon.
- **When the outage happens matters more than how long it is:** at 1.6x, a 30-minute outage at night was caught up 21 minutes after it ended; the same outage at noon took 3 h 35 min after it ended, because spare capacity at the peak is only 0.1x.
- **Kafka's 6 hours protected the data in every case** (no lag reached 6 h), so these outages cost freshness, not lines. Retention must be longer than the worst lag (the age of the oldest unread data), not the time to catch up: when capacity is above ingest after an outage, the lag peaks at the outage's length and then falls, even if the backlog takes hours to clear.

## 11. Deep dive: the noisy neighbour
> **In one line:** give each service its own quota or fair share, or one bug delays everyone.
>
> **Picture:** one shop sends a truck of junk mail, and every other shop's letters wait behind it.

From `PipelineSim` part C: 100 equal services, indexers at 1.6x of total average, and one service logging 100x its normal volume for 15 minutes (an extra 594 MB/s; 211 GB above what the indexers can take at the time):

| Policy | Quiet services wait | The noisy service |
|---|---|---|
| one shared queue | up to 219 s | nothing dropped |
| quota of 10x normal per service | 0 s | loses 87% of its lines that hour |
| fair sharing (a queue per service) | 0 s | waits up to 575 s, caught up 584 s after the burst; nothing dropped |

- **A shared queue spreads one team's bug over everyone:** every other service's errors arrived 219 s late, during what may be their incident too.
- **Quotas are simple and protect the system,** but drop the noisy service's lines, maybe the very lines that explain its bug. Drop DEBUG and INFO first, keep WARN and ERROR, and count what was dropped.
- **Fair sharing keeps everything** but needs per-tenant queues (Kafka partitions by stream or tenant) and the noisy tenant's lag can grow until its retention runs out.
- **In practice both:** a generous per-tenant quota at the gateway (429 to the agent, which samples), plus fair scheduling inside.

## 12. Retention, tiers and cost
> **In one line:** keep recent logs fast, older logs cheap, and the rest only if the law asks.
>
> **Picture:** this week's files on the desk, this month's in the basement, older ones in a warehouse across town.

- **Hot (7 days):** SSD on the indexers or a fast store; most queries are about the last hour or day.
- **Warm (30 days):** chunks in object storage, 278 TB at 5.6x; queries are slower (fetch from object storage) but cost far less per TB.
- **Cold (1 year):** compressed archives, often only restorable on request; for audit and security.
- **Retention per service and level:** DEBUG for 1 day, INFO for 7, ERROR for 30, audit logs for a year.
- **The cheapest line is the one never sent:** log levels in production, sampling of repetitive INFO lines (keep 1 in 10, record the factor), and turning per-request INFO into metrics.

## 13. Structured logs and parsing
> **In one line:** parse once, near the source, into fields; but keep the original line.
>
> **Picture:** filling in a form instead of writing a letter.

- **JSON logs** make fields reliable (`"user":31337`), with no regex at query time.
- **Parse at the agent or ingest** for known formats (nginx, Java stack traces); a multi-line stack trace must be joined into one event before shipping, or each line becomes its own event.
- **Never turn every field into a label**: fields stay inside the line (searched by scan or index); only a handful of low-cardinality ones become labels.
- **Trace and request ids in every line** connect logs with traces (Day 44) and let you follow one request across services.

## 14. Security and privacy
> **In one line:** logs leak secrets and personal data unless you stop them on the way in.
>
> **Picture:** a shredder at the archive's door for anything with a card number on it.

- **Redact at the agent:** card numbers, passwords, tokens, emails; a pattern list plus a field allow-list for structured logs.
- **Access control per service or team:** a developer sees their own service; security sees everything.
- **Encryption** in transit (TLS from the agent) and at rest; audit who searched what.
- **Deletion requests** (privacy laws) are hard in immutable chunks; keep personal data out of logs, or keep it in a store that can delete by user.

## 15. Failures
> **In one line:** the pipeline must lose freshness before it loses lines, and never slow down the applications.
>
> **Picture:** the archive's rules for a broken truck, a flooded warehouse and a missing clerk.

- **An agent dies:** the next agent run resumes from its saved file offset (a checkpoint); lines written meanwhile are still in the file, unless it was rotated and deleted.
- **The gateway or Kafka is unreachable:** agents buffer on disk (section 10, part A) and retry with backoff and jitter.
- **Indexers are down or slow:** Kafka absorbs the backlog; lag grows; keep retention longer than the worst lag, and capacity above the peak so the lag falls once indexing restarts.
- **A noisy service:** quotas and fair sharing (section 11).
- **The disk buffer fills on a host:** drop the oldest DEBUG/INFO first, keep a counter of dropped lines, and never block the application's writes.
- **A query of death** (a regex over a month): limits on bytes scanned per query, timeouts, and per-user concurrency.
- **Logging itself breaks the app:** synchronous logging to a full disk or slow network stalls request threads; use asynchronous appenders with a bounded queue that drops rather than blocks.

## 16. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `java.util.zip.Deflater` (`setLevel`, `setDictionary`, `deflate`) | zlib compression, with a preset dictionary | every compression ratio |
| `java.util.zip.Inflater` | zlib decompression | scanning chunks |
| `Random(seed)`, `nextGaussian()` | repeatable random numbers; lognormal pod rates via `exp(σ·z)` | logs and the pipeline model |
| `HashMap<String, int[]>` with manual growth | a term's postings as a growing int array | the inverted index |
| `List.parallelStream().mapToLong(...).sum()` | split work over the common fork-join pool | the 8-thread scan |
| `String.indexOf(String, from)` | fast substring search | finding a token in a chunk |
| `record Chunk(...)` | a small immutable data carrier | chunks with their metadata |
| `System.nanoTime()` | a monotonic clock for durations | timing builds and queries |

## 17. Common mistakes
> **In one line:** the slips that make logging slow, lossy or expensive.
>
> **Picture:** the warning signs on the archive's door.

- **Shipping line by line:** no compression (1.0x) and a request per line.
- **Small memory buffers at the agent:** 41.61% of a 10-minute outage lost with 8 MB.
- **Indexers sized for the average:** 86 minutes of lag every afternoon at 1.2x.
- **No buffer between agents and indexers:** every indexer problem reaches 40,000 agents.
- **High-cardinality labels** (user id, request id): millions of tiny streams.
- **Full-text indexing everything forever:** the index can cost more than the logs.
- **One shared queue for all tenants:** one bug, 219 s of delay for everyone.
- **Multi-line stack traces split into separate events.**
- **Secrets and personal data in logs.**
- **Synchronous logging on the request path.**

## 18. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Numbers: lines/s, bytes/day, peak factor, compression ratio, storage per tier.
- [ ] Collection: agent, batching, disk buffer, checkpoints, multi-line, redaction.
- [ ] Middle: durable queue, partitions, retention longer than the worst lag (the age of the oldest unread data).
- [ ] Storage: labels + chunks or full text, or both; low-cardinality labels.
- [ ] Freshness: flush interval, capacity above the peak, lag monitoring.
- [ ] Tenants: quotas, fair sharing, sampling, dropped-line counters.
- [ ] Query: time first, split and parallel, limits on bytes scanned, cache.
- [ ] Retention and tiers; deletion and privacy; access control.

## 19. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **How do logs get from a pod to storage?** An agent tails stdout or files, adds labels, batches, compresses, buffers on disk and pushes to an ingest gateway, which writes to a durable queue; indexers consume and store.
2. **Why batch?** Compression needs context: 1.0x for single lines, 5.6x for 10,000-line batches here; and far fewer requests.
3. **Why a queue in the middle?** It absorbs outages and bursts (6 hours here) so indexer problems cost freshness, not lines, and don't push back to every host.
4. **Full-text index or labels?** Full text for fast needle searches over everything, at a large storage and write cost; labels + chunks for cheap storage, scanning within a narrowed set. Many systems now do labels plus scan, as I know it.
5. **What's a bad label?** Anything high-cardinality, like user id or request id; it makes millions of streams.
6. **How do you size the indexers?** For the daily peak plus headroom to catch up after an outage, not the average: 1.2x of average fell 86 minutes behind daily in the model.
7. **What happens when the pipeline is down?** Agents buffer to disk; the queue holds hours; after recovery, the backlog drains at (capacity − ingest), which is slow at peak.
8. **How do you stop a noisy service?** A per-tenant quota (drop or sample, lower levels first) and fair sharing between tenants.
9. **How do you cut cost?** Fewer lines (levels, sampling, metrics instead), better compression (batches, chunks), tiers and retention per level.
10. **How fast is search?** A needle via the index: microseconds (2.7–4.7 µs here); a scan: about 313–353 MB/s per core, so parallelise and narrow by labels and time first.
11. **How do you handle stack traces?** Join multi-line events at the agent by a start-of-event pattern.
12. **How do you keep secrets out?** Redact at the agent; allow-lists for structured fields; access control and audit on queries.

## 20. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"During every incident, logs are 20 minutes behind."** Indexers lack headroom at peak, or the incident itself floods logs; add capacity above the peak, quotas on the noisy service, and keep ERROR lines in a priority lane.
2. **"We lost logs from the pods that crashed."** Memory buffers and fast container log rotation; use disk buffers at the agent and ship from the node, not from inside the dying pod.
3. **"The logging bill doubled this quarter."** Find the top services and levels by bytes; sample or drop DEBUG, move per-request INFO to metrics, shorten hot retention, check compression and batch sizes.
4. **"Searching for a request id across all services takes minutes."** Labels can't narrow it; add per-chunk bloom filters, a small index on trace/request id, or start from the trace (Day 44) to find which services to search.
5. **"Developers want to add `customer_id` as a label."** Explain cardinality; keep it in the line (or in a structured field) and search by scan or index.
6. **"Kafka filled its disks during a long indexer outage."** Retention must exceed the worst lag (the age of the oldest unread data); alert on consumer lag in hours of retention left, not in messages.
7. **"An app slowed down when the logging cluster was sick."** It logged synchronously over the network; switch to stdout or a local file with an asynchronous agent.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Agent: tail, label, batch (1.0x → 5.6x), compress, disk buffer, checkpoint, redact.
- Kafka in the middle, retention longer than the worst lag (the age of the oldest unread data).
- Indexers above the peak (1.2x of average → 86 minutes of daily lag).
- Labels low-cardinality; text in the line; full text only where needle searches pay for it.
- Quotas plus fair sharing per tenant; drop low levels first; count drops.
- Hot 7 days, warm 30 in object storage, cold archive; retention per level.
