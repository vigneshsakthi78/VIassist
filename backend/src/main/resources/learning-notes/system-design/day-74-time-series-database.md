# System Design Day 74: A Time-Series Database (the storage engine behind metrics, in the style of Prometheus's TSDB, Gorilla, InfluxDB, VictoriaMetrics, M3 or TimescaleDB: an append-only head block in memory with a write-ahead log, 2-hour blocks compressed with delta-of-delta timestamps and XOR-encoded floats, an inverted index from labels to series, rollups for old data and retention by dropping whole blocks; 10 million active series at 1 million samples a second; a bit-exact codec that round-tripped 1,003,778 samples in 2,000 random series while three tempting mistakes failed 262 to 1,685 of them; why a counter costs 1.36 bytes a sample and a noisy gauge 7.20; and why a 30-day graph should read rollups)

**Goal:**
- Design the storage engine for metrics: **write** a million samples a second as `(series, timestamp, value)`, **compress** them about 10x where the data allows, **find** series by label matchers through an **inverted index**, **query** ranges with functions like `rate()`, **downsample** old data into rollups, and **expire** it by dropping whole time blocks.
- Know the trade-offs: compression vs data shape (repeats and integers vs noisy decimals), block length vs memory vs query speed, rejecting late samples vs buffering them, what rollups can and cannot answer, and why label cardinality, not sample count, is what kills a TSDB.
- Ready for: "Design a time-series database", "How does Prometheus store samples so compactly?", "How would you store metrics for 5 years?", "Why did adding a label take down our monitoring?", "How do you compute rate() on a counter that restarts?", "How do you handle late or out-of-order samples?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real TSDB was involved: series, scrape intervals, delays and sizes are assumptions fed to arithmetic or to a simulation. What I say about Prometheus, Gorilla (Facebook's 2015 paper), InfluxDB, VictoriaMetrics, M3, Thanos, Mimir and TimescaleDB is as I know them.
- `TsdbEstimates` and `TsdbSim` print the same output every run: the same md5 on 6 runs (`d912c4ed` and `a186d812`), and the pasted outputs are a 7th.
- `TsdbBench` times the simulation's own code; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`TsdbSim`):**
  - **The codec:** a bit stream; the first timestamp and value in 64 bits each; then each timestamp as a **delta of deltas** in a 1, 9, 12, 16 or 68-bit code, and each value as the **XOR** with the previous value: 1 bit if equal, otherwise either the meaningful bits inside the previous window of leading and trailing zeros, or a new window (5 bits of leading zeros capped at 31, 6 bits of length, then the bits). This follows the Gorilla paper's scheme as I know it, with my own sizes for the largest timestamp codes.
  - **Checked:** 2,000 random series (0 to 999 samples, regular, jittered or gappy timestamps, six kinds of values, some with NaN, -0.0 and `Double.MAX_VALUE`) must decode to exactly the same timestamps and the same raw bits of every double. Three variants with one tempting mistake each run on the same series.
  - **Also:** bytes per sample for each kind of data; rollups vs raw; `rate()` over a counter reset; late samples into an append-only block vs a reorder buffer; posting-list intersection for label matchers.
- **What I changed after a run:**
  - **Two variants were not mistakes at all.** My first "leading zeros not capped" variant capped them anyway one line later, and my first third variant (writing a length of 64 into 6 bits "as is") writes the same 6 bits as the real code, so both failed 0 runs. I removed the extra cap and replaced the third variant with a real desynchronisation: the encoder narrows its window on reuse while the decoder keeps the old one.
  - **The uncapped variant still failed 0 runs**, because none of the five value kinds ever produced an XOR with 32 or more leading zeros. I added a sixth kind, "tiny steps" (changes of a billionth around 1,000), to the round-trip set; then the variant failed 262 of 2,000 runs. The bytes-per-sample table still uses the original five kinds.
  - **The `rate()` truth was computed with a convoluted second random stream;** I rewrote it to sum the true increments while building the counter. The printed numbers stayed the same.
- **What the runs showed:**
  - **Sizing:** 20,000 targets with 500 series each are 10,000,000 active series and, at a 10 s scrape, 1,000,000 samples a second, 86.4 billion a day. At 16 bytes raw that is 1,382.4 GB a day; at 1.4 bytes (the typical compressed size I assume from the Gorilla paper's reported 1.37, as I know it) 121.0 GB a day and 1.81 TB for 15 days. The head block needs about 50 GB of memory.
  - **Codec:** the real codec failed 0 of 2,000 series (1,003,778 samples); not capping leading zeros at 31 failed 262; reusing the window when only one side fits failed 1,652; narrowing the window on reuse failed 1,685.
  - **Compression depends on the data:** with regular 10 s timestamps a constant cost 0.29 bytes a sample, a counter 1.36, a gauge rounded to one decimal 7.00, a full-precision gauge 7.20 and random doubles 7.53. With ±20 ms jitter the timestamps alone cost 1.26 bytes instead of 0.29 and a noisy gauge 8.17.
  - **Rollups:** the mean and max of a day computed from 288 rows of (min, max, sum, count) equalled the raw ones exactly (mean 50.117587, max 72.949118); the mean of the 5-minute means was 50.214647, wrong because windows had different counts.
  - **rate():** "last minus first" gave 0.0817 per second over a counter that restarted; with reset handling 0.2002, the true rate.
  - **Late samples:** an append-only block rejected 4,104 of 100,000 (4.10%) samples delayed by up to 60 s; a 2-minute reorder buffer rejected 0 and held at most 13 samples.
  - **Timed:** encoding took 35.1–51.1 ns a sample for a counter and 277.9–305.3 ns for a noisy gauge; decoding 21.2–30.3 and 62.2–74.3 ns. A 30-day mean of one gauge took 16.7–18.7 ms from raw blocks and 129.5–157.7 µs from 5-minute rollups, 110–133 times faster.
- It builds on Day 9 (observability), Day 26 (ad click aggregation), Day 28 (metrics monitoring, the product around this engine), Day 48 (full-text search, for the inverted index), Day 70 (stream processing) and Day 72 (columnar analytics database).

---

## 1. The problem
> **In one line:** store a firehose of tiny `(timestamp, number)` points per series cheaply, and answer "what did these series do over this time range" fast.
>
> **Picture:** a weather service with 10 million thermometers, each reporting every 10 seconds, where forecasters ask for "all thermometers in Chennai, last 6 hours" and archivists keep monthly summaries for decades.

Day 28 designed the monitoring product: scraping, alerting, dashboards. Today is the database underneath. A general-purpose store fails here in three ways. A row of 16 bytes of data costs 50 or more bytes with its key and overhead. A B-tree insert per sample is a random write a million times a second. Queries read millions of points by time range, which wants data laid out by series and time. A TSDB is built around these facts: writes are appends to the newest time, data is immutable once its block closes, queries select **series** by labels and then read **time ranges**, and old data is summarised or dropped in bulk.

## 2. Key definitions
> **In one line:** the vocabulary of time-series storage.
>
> **Picture:** the labels on the thermometers and the shelves of the archive.

- **Sample:** one `(timestamp, value)`, here a millisecond timestamp and a 64-bit double.
- **Series:** all samples of one metric with one exact set of labels, e.g. `http_requests_total{method="GET", status="500", pod="api-7"}`. A series id is assigned on first sight.
- **Labels and cardinality:** the key-value pairs identifying a series; a metric's **cardinality** is its number of distinct label combinations, so its number of series.
- **Head block:** the open, in-memory part covering the newest time (2 hours in Prometheus, as I know it), protected by a **write-ahead log (WAL)**.
- **Block (chunk):** an immutable file of compressed samples for one time range, with its own index; older blocks are **compacted** into larger ones.
- **Delta-of-delta:** a timestamp stored as the change in the interval since the last sample; 0 for regular scrapes.
- **XOR encoding:** a value stored as its bitwise XOR with the previous value, keeping only the bits between the leading and trailing zeros.
- **Inverted index / postings:** for each `label=value`, the sorted list of series ids having it; matchers intersect these lists.
- **Rollup (downsampling):** one row per series and window, e.g. 5 minutes, holding min, max, sum and count.
- **Counter, gauge:** a counter only goes up (until its process restarts and it resets to 0); a gauge goes up and down.
- **Retention:** how long each tier is kept; expiry deletes whole blocks.

## 3. Step 1: requirements
> **In one line:** a million samples a second in, sub-second queries over hours, cheap years of summaries.
>
> **Picture:** the weather service's charter.

- **Functional:** append samples for any series; select series by label matchers (`=`, `!=`, regex); range queries with aggregation (`sum by`, `rate`, quantiles over histograms); rollups for old data; retention per tier; deletion of series (for privacy or mistakes).
- **Non-functional (assumed):** 10 million active series, 1 million samples a second, at most 2 hours of data lost on a node loss before replication (better with replicas); dashboard queries over 6 hours under 1 s; 15 days raw, 1 year at 5 minutes, 5 years at 1 hour.
- **Out of scope:** logs and traces (Days 52 and 44), the scraping and alerting product (Day 28), arbitrary SQL analytics (Day 72).

## 4. Step 2: estimates
> **In one line:** samples per second, bytes per sample, head memory, cardinality, and the rows behind a 30-day graph.
>
> **Picture:** the weather service's back-of-envelope ledger.

```java
public class TsdbEstimates {                                                    // sizing arithmetic for a time-series database; every input is an assumption
    public static void main(String[] a) {
        double targets = 20_000, perTarget = 500, scrape = 10, bytesTypical = 1.4, bytesBad = 8.2, raw = 16;
        double series = targets * perTarget, rate = series / scrape, perDay = rate * 86_400;
        System.out.println("1. ingest");
        System.out.printf("   %,.0f targets x %,.0f series each = %,.0f active series, scraped every %.0f s: %,.0f samples/s, %,.1f billion samples a day%n", targets, perTarget, series, scrape, rate, perDay / 1e9);
        System.out.printf("   write-ahead log at about %.0f bytes per sample: %,.0f MB/s before compression%n", raw, rate * raw / 1e6);
        System.out.println("2. disk per day and for 15 days of raw samples");
        for (double b : new double[] { raw, bytesBad, bytesTypical }) System.out.printf("   %5.1f bytes per sample: %,8.1f GB a day, %,6.2f TB for 15 days%n", b, perDay * b / 1e9, perDay * b * 15 / 1e12);
        System.out.println("3. memory for the open (head) block: the last 2 hours of every active series");
        double idx = 4_000, chunk = 720 * bytesTypical, nodeGB = 64, use = 0.5;
        double mem = series * (idx + chunk), perNode = nodeGB * 1e9 * use / (idx + chunk);
        System.out.printf("   %,.0f bytes of labels, index and buffers per series (assumed) + a 2-hour chunk of %,.0f bytes: %,.0f GB in total%n", idx, chunk, mem / 1e9);
        System.out.printf("   nodes with %.0f GB, half of it for the head: %,.0f series per node, %,.0f nodes, %,.0f with 2 copies of every series%n", nodeGB, perNode, Math.ceil(series / perNode), 2 * Math.ceil(series / perNode));
        System.out.println("4. cardinality: the series one metric creates is the product of its label value counts");
        long m = 5L * 8 * 200; System.out.printf("   method (5) x status (8) x endpoint (200) = %,d series per pod; x 500 pods = %,d%n", m, m * 500);
        System.out.printf("   + a histogram with 12 buckets (plus sum and count): %,d series%n", m * 500 * 14);
        System.out.printf("   + a user_id label with 1,000,000 users: %,d series, which no database stores%n", m * 500 * 1_000_000L);
        System.out.println("5. a 30-day graph of one series");
        double s30 = 30 * 86_400 / scrape;
        System.out.printf("   raw: %,.0f samples to decode; 5-minute rollups: %,.0f rows; 1-hour rollups: %,.0f rows%n", s30, 30 * 288.0, 30 * 24.0);
        System.out.printf("   a dashboard of 1,000 such series: %,.0f raw samples vs %,.0f 5-minute rows; the screen has about 1,000 pixels per line%n", s30 * 1_000, 30 * 288.0 * 1_000);
        System.out.println("6. tiers: raw 15 days, 5-minute rollups 1 year, 1-hour rollups 5 years (rollup row = min, max, sum, count, about 10 bytes compressed, assumed)");
        double rawTB = perDay * bytesTypical * 15 / 1e12, r5 = series * 288 * 365 * 10 / 1e12, r60 = series * 24 * 365 * 5 * 10 / 1e12;
        System.out.printf("   raw %,.2f TB + 5-minute %,.2f TB + 1-hour %,.2f TB = %,.2f TB; 1 year of raw samples alone would be %,.2f TB%n", rawTB, r5, r60, rawTB + r5 + r60, perDay * bytesTypical * 365 / 1e12);
    }
}
```

Real output (JDK 21):

```text
1. ingest
   20,000 targets x 500 series each = 10,000,000 active series, scraped every 10 s: 1,000,000 samples/s, 86.4 billion samples a day
   write-ahead log at about 16 bytes per sample: 16 MB/s before compression
2. disk per day and for 15 days of raw samples
    16.0 bytes per sample:  1,382.4 GB a day,  20.74 TB for 15 days
     8.2 bytes per sample:    708.5 GB a day,  10.63 TB for 15 days
     1.4 bytes per sample:    121.0 GB a day,   1.81 TB for 15 days
3. memory for the open (head) block: the last 2 hours of every active series
   4,000 bytes of labels, index and buffers per series (assumed) + a 2-hour chunk of 1,008 bytes: 50 GB in total
   nodes with 64 GB, half of it for the head: 6,389,776 series per node, 2 nodes, 4 with 2 copies of every series
4. cardinality: the series one metric creates is the product of its label value counts
   method (5) x status (8) x endpoint (200) = 8,000 series per pod; x 500 pods = 4,000,000
   + a histogram with 12 buckets (plus sum and count): 56,000,000 series
   + a user_id label with 1,000,000 users: 4,000,000,000,000 series, which no database stores
5. a 30-day graph of one series
   raw: 259,200 samples to decode; 5-minute rollups: 8,640 rows; 1-hour rollups: 720 rows
   a dashboard of 1,000 such series: 259,200,000 raw samples vs 8,640,000 5-minute rows; the screen has about 1,000 pixels per line
6. tiers: raw 15 days, 5-minute rollups 1 year, 1-hour rollups 5 years (rollup row = min, max, sum, count, about 10 bytes compressed, assumed)
   raw 1.81 TB + 5-minute 10.51 TB + 1-hour 4.38 TB = 16.71 TB; 1 year of raw samples alone would be 44.15 TB
```

- **Bytes per sample decide the budget:** the same day of data is 1,382.4 GB raw, 708.5 GB at the 8.2 bytes a noisy gauge with jittered timestamps measured in section 8, and 121.0 GB at 1.4 bytes. Which number you get depends on your data, so measure it (section 8).
- **Memory is per series, not per sample:** the head block's 50 GB is dominated by an assumed 4,000 bytes of labels, index and buffers per series; the 2-hour chunk is only 1,008 bytes. Prometheus's guidance, as I know it, is also "a few KB per active series".
- **Cardinality multiplies:** one metric with four ordinary labels is 4,000,000 series; making it a histogram is 56,000,000; a `user_id` label is 4,000,000,000,000. A label value set must be bounded, and each new label multiplies.
- **Old queries need rollups:** a 30-day dashboard of 1,000 series is 259,200,000 raw samples to draw about 1,000 pixels per line; 5-minute rollups are 8,640,000 rows.
- **Tiers save space:** raw for 15 days plus rollups for 1 and 5 years is 16.71 TB, against 44.15 TB for just one year of raw samples.

## 5. Step 3: the API
> **In one line:** a remote-write endpoint, a query endpoint, and metadata endpoints.
>
> **Picture:** the thermometers' mailbox and the forecasters' desk.

```text
POST /api/v1/write          body: batches of {labels, [(ts, value)...]} (Prometheus remote write is protobuf + snappy, as I know it)
GET  /api/v1/query_range    ?query=sum by (status)(rate(http_requests_total{job="api"}[5m]))&start=...&end=...&step=60s
GET  /api/v1/series         ?match[]=up{job="api"}            -> the matching label sets
GET  /api/v1/labels, /api/v1/label/<name>/values             -> for autocompletion
POST /api/v1/admin/delete_series ?match[]=...                -> tombstones, applied at compaction
```

- **Writes are batched** per target and acknowledged after the WAL append. **Query results** are computed at `step` intervals, so the number of output points is `(end - start) / step`, independent of the raw sample count.

## 6. Step 4: the data model
> **In one line:** a series table, an inverted index, and per-series compressed chunks in time blocks.
>
> **Picture:** a card for each thermometer, a catalogue by city and type, and one tape per thermometer per 2 hours.

- **Series table:** `series_id -> sorted label set`, plus a hash map `label set -> series_id` to find existing series on write.
- **Postings:** `label=value -> sorted [series_id]`; the special posting "all series" answers negative matchers by difference.
- **Chunks:** per series and block, the bit stream of section 8, about 120 to 720 samples each; a block file holds all chunks of its time range plus its own copy of the index (so it can be dropped as a whole).
- **Rollups:** per series and window, `(min, max, sum, count)` and, for counters, the increase with resets handled (section 9).
- **Sharding (in clustered TSDBs such as Mimir, M3 or VictoriaMetrics, as I know them):** series are hashed to ingesters by their label set; every query fans out to the shards holding the series and merges.

## 7. Step 5: the high-level design
> **In one line:** distributors hash series to replicated ingesters that keep a head block and a WAL, flush immutable blocks to object storage, and a query layer reads both.
>
> **Picture:** mail sorters, desks that keep the latest pages, and an archive of bound volumes.

1. **Distributor:** validates batches, enforces per-tenant limits (series count, samples per second, labels per series), hashes each series to 3 ingesters.
2. **Ingester:** appends to the WAL, then to the head block's in-memory chunk for the series; every 2 hours cuts a block, writes it to local disk and then to object storage (Day 61).
3. **Compactor:** merges adjacent blocks into larger ones (2 h → 8 h → 2 days, roughly), deduplicates the 3 replicas' copies, applies deletions, and builds rollup blocks.
4. **Store gateway:** serves old blocks from object storage with cached indexes.
5. **Querier:** parses PromQL, selects series via postings, reads chunks from ingesters (recent) and the store gateway (old), picks rollups when the step is large, and evaluates functions.
6. **Retention:** a block whose end time is older than the tier's retention is deleted whole; no per-sample deletes.

## 8. Deep dive: compression
> **In one line:** regular timestamps cost one bit, repeated values one bit, and changing values cost the bits that actually changed.
>
> **Picture:** instead of writing "21.4 °C at 10:00:10", the clerk writes "same gap, same reading" as a tick mark.

```java
import java.util.*;

public class TsdbSim {                                                          // a time-series storage engine in miniature: a Gorilla codec, rollups, rate(), late samples, a label index
    static final class Bits {                                                   // an append-only bit stream and its reader
        long[] w = new long[16]; long n;
        void put(long v, int k) { for (int i = k - 1; i >= 0; i--) { if ((n >>> 6) >= w.length) w = Arrays.copyOf(w, w.length * 2); if ((v >>> i & 1) != 0) w[(int) (n >>> 6)] |= 1L << (63 - (n & 63)); n++; } }
        long pos; long get(int k) { long v = 0; for (int i = 0; i < k; i++) { v = v << 1 | (w[(int) (pos >>> 6)] >>> (63 - (pos & 63)) & 1); pos++; } return v; }
    }
    static int variant;                                                         // 0 = the real codec; 1-3 = tempting mistakes
    static Bits encode(long[] ts, double[] vs) {
        Bits b = new Bits(); int n = ts.length; b.put(n, 32); if (n == 0) return b;
        b.put(ts[0], 64); b.put(Double.doubleToRawLongBits(vs[0]), 64);
        long prevDelta = 0, prevV = Double.doubleToRawLongBits(vs[0]); int pl = -1, pt = -1;
        for (int i = 1; i < n; i++) {
            long delta = ts[i] - ts[i - 1], dod = delta - prevDelta; prevDelta = delta;
            if (dod == 0) b.put(0, 1);                                          // the usual case: same interval as last time
            else if (dod >= -63 && dod <= 64) { b.put(0b10, 2); b.put(dod + 63, 7); }
            else if (dod >= -255 && dod <= 256) { b.put(0b110, 3); b.put(dod + 255, 9); }
            else if (dod >= -2047 && dod <= 2048) { b.put(0b1110, 4); b.put(dod + 2047, 12); }
            else { b.put(0b1111, 4); b.put(dod, 64); }
            long v = Double.doubleToRawLongBits(vs[i]), x = v ^ prevV; prevV = v;
            if (x == 0) { b.put(0, 1); continue; }                              // same value: one bit
            int lead = Math.min(variant == 1 ? 63 : 31, Long.numberOfLeadingZeros(x)), trail = Long.numberOfTrailingZeros(x);
            boolean reuse = pl >= 0 && (variant == 2 ? lead >= pl || trail >= pt : lead >= pl && trail >= pt);   // the meaningful bits fit in the previous window
            if (reuse) { b.put(0b10, 2); b.put(x >>> pt, 64 - pl - pt); if (variant == 3) { pl = lead; pt = trail; } }
            else { int len = 64 - lead - trail; b.put(0b11, 2); b.put(lead, 5); b.put(len & 63, 6); b.put(x >>> trail, len); pl = lead; pt = trail; }   // 64 is stored as 0
        }
        return b;
    }
    static long[][] decode(Bits b) {
        b.pos = 0; int n = (int) b.get(32); long[] ts = new long[n], vs = new long[n]; if (n == 0) return new long[][] { ts, vs };
        ts[0] = b.get(64); vs[0] = b.get(64); long delta = 0; int pl = 0, pt = 0;
        for (int i = 1; i < n; i++) {
            long dod;
            if (b.get(1) == 0) dod = 0; else if (b.get(1) == 0) dod = b.get(7) - 63; else if (b.get(1) == 0) dod = b.get(9) - 255; else if (b.get(1) == 0) dod = b.get(12) - 2047; else dod = b.get(64);
            delta += dod; ts[i] = ts[i - 1] + delta;
            if (b.get(1) == 0) { vs[i] = vs[i - 1]; continue; }
            if (b.get(1) == 0) vs[i] = vs[i - 1] ^ (b.get(64 - pl - pt) << pt);
            else { pl = (int) b.get(5); int len = (int) b.get(6); if (len == 0) len = 64; pt = 64 - pl - len; vs[i] = vs[i - 1] ^ (b.get(len) << pt); }
        }
        return new long[][] { ts, vs };
    }
    static double[] series(String kind, int n, Random r) {
        double[] v = new double[n]; double c = r.nextInt(1000);
        for (int i = 0; i < n; i++) switch (kind) {
            case "constant" -> v[i] = 1.0;
            case "counter" -> { c += r.nextInt(5); v[i] = c; }
            case "gauge 1 dp" -> v[i] = Math.round((50 + 20 * Math.sin(i / 50.0) + r.nextGaussian()) * 10) / 10.0;
            case "tiny steps" -> { c += r.nextInt(3) * 1e-9; v[i] = 1_000 + c; }
            case "gauge full" -> v[i] = 50 + 20 * Math.sin(i / 50.0) + r.nextGaussian();
            default -> v[i] = r.nextDouble() * 1e6;
        }
        return v;
    }
    static long[] times(String kind, int n, Random r) {
        long[] t = new long[n]; long x = 1_733_500_000_000L + r.nextInt(1_000_000);
        for (int i = 0; i < n; i++) { t[i] = x; x += switch (kind) { case "regular" -> 10_000; case "jitter" -> 10_000 + r.nextInt(41) - 20; default -> r.nextInt(10) == 0 ? 1 + r.nextInt(1 << 30) : 10_000 + r.nextInt(5_000); }; }
        return t;
    }
    static String roundTrips(int v) {
        variant = v; int bad = 0; long samples = 0; String first = null;
        for (long seed = 1; seed <= 2_000; seed++) {
            Random r = new Random(seed * 0x9E3779B97F4A7C15L); int n = r.nextInt(1_000);
            String[] kinds = { "constant", "counter", "gauge 1 dp", "gauge full", "random", "tiny steps" }, tk = { "regular", "jitter", "gaps" };
            long[] t = times(tk[r.nextInt(3)], n, r); double[] x = series(kinds[r.nextInt(6)], n, r);
            if (n > 2 && r.nextInt(4) == 0) { x[n / 2] = Double.NaN; x[n / 3] = -0.0; x[1] = Double.MAX_VALUE; }   // odd values: NaN, negative zero, the largest double
            samples += n;
            try { long[][] d = decode(encode(t, x)); boolean ok = Arrays.equals(d[0], t); for (int i = 0; ok && i < n; i++) ok = d[1][i] == Double.doubleToRawLongBits(x[i]);
                if (!ok) { bad++; if (first == null) first = "seed " + seed; } }
            catch (RuntimeException e) { bad++; if (first == null) first = "seed " + seed + ": " + e.getClass().getSimpleName(); }
        }
        variant = 0;
        return String.format("fails %,d of 2,000 (%,d samples)%s", bad, samples, first == null ? "" : "; first " + first);
    }
    public static void main(String[] a) {
        System.out.println("Gorilla codec round trips (2,000 random series: 0-999 samples; regular, jittered or gappy timestamps; six value kinds; some with NaN, -0.0 and Double.MAX_VALUE):");
        System.out.println("  real codec                                         " + roundTrips(0));
        System.out.println("  variant: leading zeros not capped at 31 (5 bits)   " + roundTrips(1));
        System.out.println("  variant: reuse the window if lead OR trail fits     " + roundTrips(2));
        System.out.println("  variant: encoder narrows the window on reuse too   " + roundTrips(3));
        System.out.println("bytes per sample, 720 samples (2 hours at 10 s), 200 series of each kind, raw = 16 bytes:");
        Random r = new Random(74);
        for (String tk : new String[] { "regular", "jitter" }) for (String k : new String[] { "constant", "counter", "gauge 1 dp", "gauge full", "random" }) {
            long bits = 0, tbits = 0; for (int s = 0; s < 200; s++) { long[] t = times(tk, 720, r); double[] x = series(k, 720, r); bits += encode(t, x).n; double[] same = new double[720]; tbits += encode(t, same).n; }
            System.out.printf("  %-8s timestamps, %-10s values: %5.2f bytes per sample (timestamps alone %.2f)%n", tk, k, bits / 8.0 / 200 / 720, tbits / 8.0 / 200 / 720);
        }
        System.out.println("rollups of one day at 10 s (8,640 samples) into 5-minute (min, max, sum, count) rows, with 10% of samples missing:");
        double[] v = series("gauge full", 8_640, r); boolean[] miss = new boolean[8_640]; for (int i = 0; i < 8_640; i++) miss[i] = r.nextInt(10) == 0;
        for (int i = 4_000; i < 4_300; i++) miss[i] = i % 30 != 0;              // one bad hour: only 1 sample per 5 minutes arrived
        double rawSum = 0, rawMax = -1e9; int rawN = 0; double[] sum = new double[288], max = new double[288]; int[] cnt = new int[288]; Arrays.fill(max, -1e9);
        for (int i = 0; i < 8_640; i++) if (!miss[i]) { int w = i / 30; sum[w] += v[i]; cnt[w]++; max[w] = Math.max(max[w], v[i]); rawSum += v[i]; rawN++; rawMax = Math.max(rawMax, v[i]); }
        double rSum = 0, rMax = -1e9, avgOfAvg = 0; int rN = 0, win = 0; for (int w = 0; w < 288; w++) if (cnt[w] > 0) { rSum += sum[w]; rN += cnt[w]; rMax = Math.max(rMax, max[w]); avgOfAvg += sum[w] / cnt[w]; win++; }
        System.out.printf("  raw: %,d samples, mean %.6f, max %.6f | from 288 rollup rows: mean %.6f (sum / count), max %.6f | mean of the 5-minute means %.6f%n", rawN, rawSum / rawN, rawMax, rSum / rN, rMax, avgOfAvg / win);
        System.out.println("rate() over a counter that restarts (resets to 0) at sample 600 of 1,000, 10 s apart:");
        double[] cnt2 = new double[1_000]; double c = 0, truth = 0; Random r2 = new Random(5);
        for (int i = 0; i < 1_000; i++) { if (i == 600) c = 0; int step = 1 + r2.nextInt(3); c += step; cnt2[i] = c; if (i > 0) truth += step; }
        double naive = (cnt2[999] - cnt2[0]) / 9_990.0, inc = 0; for (int i = 1; i < 1_000; i++) inc += cnt2[i] >= cnt2[i - 1] ? cnt2[i] - cnt2[i - 1] : cnt2[i];
        System.out.printf("  last minus first: %.4f per second | with reset handling: %.4f per second | true increase %.0f over 9,990 s = %.4f per second%n", naive, inc / 9_990.0, truth, truth / 9_990.0);
        System.out.println("late samples: 100,000 samples, 10 s apart, each delayed 0-60 s by the network with probability 5%; an append-only block vs a 2-minute reorder buffer:");
        Random r4 = new Random(9); long[][] arr = new long[100_000][2]; for (int i = 0; i < 100_000; i++) { arr[i][0] = i * 10_000L; arr[i][1] = arr[i][0] + (r4.nextInt(20) == 0 ? r4.nextInt(60_001) : 0); }
        Arrays.sort(arr, Comparator.<long[]>comparingLong(x -> x[1]).thenComparingLong(x -> x[0]));
        long last = Long.MIN_VALUE; int rej = 0; for (long[] s : arr) { if (s[0] <= last) rej++; else last = s[0]; }
        PriorityQueue<Long> buf = new PriorityQueue<>(); long flushed = Long.MIN_VALUE; int rej2 = 0, maxBuf = 0;
        for (long[] s : arr) { if (s[0] <= flushed) { rej2++; continue; } buf.add(s[0]); maxBuf = Math.max(maxBuf, buf.size()); while (!buf.isEmpty() && buf.peek() <= s[1] - 120_000) flushed = buf.poll(); }
        System.out.printf("  append-only: %,d rejected (%.2f%%) | reorder buffer: %,d rejected, at most %,d samples buffered%n", rej, rej / 1e3, rej2, maxBuf);
        System.out.println("label index: 20,000 series, labels job (20), instance (1,000), status (8); posting lists of series ids, intersected:");
        Map<String, List<Integer>> post = new TreeMap<>(); Random r5 = new Random(11);
        for (int id = 0; id < 20_000; id++) { String[] lab = { "job=" + "j" + r5.nextInt(20), "instance=" + "i" + r5.nextInt(1_000), "status=" + new String[] { "200", "200", "200", "200", "404", "500", "301", "503" }[r5.nextInt(8)] }; for (String l : lab) post.computeIfAbsent(l, k -> new ArrayList<>()).add(id); }
        for (String[] q : new String[][] { { "job=j3", "status=500" }, { "job=j3", "instance=i7" }, { "status=200", "status=500" } }) {
            List<Integer> x = post.getOrDefault(q[0], List.of()), y = post.getOrDefault(q[1], List.of()); int i = 0, j = 0, steps = 0, hits = 0;
            while (i < x.size() && j < y.size()) { steps++; int cmp = Integer.compare(x.get(i), y.get(j)); if (cmp == 0) { hits++; i++; j++; } else if (cmp < 0) i++; else j++; }
            System.out.printf("  {%s, %s}: lists of %,d and %,d ids, %,d merge steps, %,d series match (a scan of all series checks 20,000)%n", q[0], q[1], x.size(), y.size(), steps, hits);
        }
    }
}
```

Real output (JDK 21):

```text
Gorilla codec round trips (2,000 random series: 0-999 samples; regular, jittered or gappy timestamps; six value kinds; some with NaN, -0.0 and Double.MAX_VALUE):
  real codec                                         fails 0 of 2,000 (1,003,778 samples)
  variant: leading zeros not capped at 31 (5 bits)   fails 262 of 2,000 (1,003,778 samples); first seed 8
  variant: reuse the window if lead OR trail fits     fails 1,652 of 2,000 (1,003,778 samples); first seed 1
  variant: encoder narrows the window on reuse too   fails 1,685 of 2,000 (1,003,778 samples); first seed 1
bytes per sample, 720 samples (2 hours at 10 s), 200 series of each kind, raw = 16 bytes:
  regular  timestamps, constant   values:  0.29 bytes per sample (timestamps alone 0.29)
  regular  timestamps, counter    values:  1.36 bytes per sample (timestamps alone 0.29)
  regular  timestamps, gauge 1 dp values:  7.00 bytes per sample (timestamps alone 0.29)
  regular  timestamps, gauge full values:  7.20 bytes per sample (timestamps alone 0.29)
  regular  timestamps, random     values:  7.53 bytes per sample (timestamps alone 0.29)
  jitter   timestamps, constant   values:  1.26 bytes per sample (timestamps alone 1.26)
  jitter   timestamps, counter    values:  2.34 bytes per sample (timestamps alone 1.26)
  jitter   timestamps, gauge 1 dp values:  7.96 bytes per sample (timestamps alone 1.26)
  jitter   timestamps, gauge full values:  8.17 bytes per sample (timestamps alone 1.26)
  jitter   timestamps, random     values:  8.51 bytes per sample (timestamps alone 1.26)
rollups of one day at 10 s (8,640 samples) into 5-minute (min, max, sum, count) rows, with 10% of samples missing:
  raw: 7,517 samples, mean 50.117587, max 72.949118 | from 288 rollup rows: mean 50.117587 (sum / count), max 72.949118 | mean of the 5-minute means 50.214647
rate() over a counter that restarts (resets to 0) at sample 600 of 1,000, 10 s apart:
  last minus first: 0.0817 per second | with reset handling: 0.2002 per second | true increase 2000 over 9,990 s = 0.2002 per second
late samples: 100,000 samples, 10 s apart, each delayed 0-60 s by the network with probability 5%; an append-only block vs a 2-minute reorder buffer:
  append-only: 4,104 rejected (4.10%) | reorder buffer: 0 rejected, at most 13 samples buffered
label index: 20,000 series, labels job (20), instance (1,000), status (8); posting lists of series ids, intersected:
  {job=j3, status=500}: lists of 1,010 and 2,507 ids, 3,373 merge steps, 140 series match (a scan of all series checks 20,000)
  {job=j3, instance=i7}: lists of 1,010 and 17 ids, 1,022 merge steps, 0 series match (a scan of all series checks 20,000)
  {status=200, status=500}: lists of 9,997 and 2,507 ids, 12,501 merge steps, 0 series match (a scan of all series checks 20,000)
```

- **The real codec round-tripped exactly:** 0 of 2,000 series failed, over 1,003,778 samples including NaN, negative zero and the largest double, compared by their raw bits.
- **Each mistake broke a different rule:**
  - **Leading zeros not capped at 31:** the count is stored in 5 bits, so 32 or more wraps around and the decoder puts the bits in the wrong place. It failed 262 series, only those with "tiny steps" values, which is why my first set of five kinds could not catch it (see "What I changed").
  - **Reusing the window when only the leading or the trailing zeros fit:** the meaningful bits do not fit in the old window, so some are cut off. It failed 1,652 series.
  - **The encoder narrowing its window on reuse:** the decoder has no way of knowing, so the two drift apart. It failed 1,685. The window may only change when the bits that describe it are written.
- **What the data costs** (raw = 16 bytes):
  - **Timestamps:** regular 10 s scrapes cost 0.29 bytes a sample (measured with a constant value: one bit for the timestamp and one for the value per sample, plus the header and the first interval, spread over 720 samples); ±20 ms jitter costs 1.26, 4.3 times as much, because each delta-of-delta needs a 9-bit or 12-bit code. As I know it, recent Prometheus versions can align scrape timestamps within a small tolerance for this reason.
  - **Values:** a constant costs nothing beyond its 1 bit; a counter with small integer steps 1.36 bytes in total (11.8 times smaller than raw); a gauge with one decimal 7.00; a full-precision gauge 7.20; random doubles 7.53. A decimal like 51.3 has no short binary form, so neighbouring values differ in most mantissa bits, and rounding to one decimal saved almost nothing.
  - **The worst case,** a noisy gauge with jittered timestamps, is 8.17 bytes a sample, only 2.0 times smaller than raw. The Gorilla paper's average of 1.37 bytes (as I know it) reflects data in which most values repeat or change little; measure your own.
- **What real engines add (as I know them):** VictoriaMetrics converts floats to scaled integers before compressing, and many engines add a general compressor (zstd, Snappy) on top; all write whole words at a time instead of bit by bit (section 11).

## 9. Deep dive: rollups and rate()
> **In one line:** store sums and counts, not averages, and treat a counter decrease as a restart.
>
> **Picture:** the archivist keeps "total of readings and number of readings" for each hour, so any longer average can be rebuilt exactly.

- **Rollups that compose:** from 288 rows of (min, max, sum, count), the day's mean was 50.117587 and its max 72.949118, exactly the raw values, although 10% of samples were missing and one stretch of 50 minutes kept only every 30th sample. The **mean of the 5-minute means** was 50.214647: windows with few samples counted as much as full ones. Store sum and count; derive means at query time.
- **What rollups cannot answer:** exact percentiles (a p99 of p99s is not a p99) and anything below the window size. Keep histograms (bucket counters) or sketches (t-digest, DDSketch) for quantiles; their buckets roll up by addition.
- **Counters reset:** a process restart sets a counter back to 0. "Last minus first" over the window gave 0.0817 per second, under half the true 0.2002. Treating every decrease as a reset (adding the new value, as if it counted up from 0) gave 0.2002. As I know it, Prometheus's `rate()` does this and also extrapolates to the window's edges; rollups of counters must store the reset-adjusted increase, not just the last value.

## 10. Deep dive: late samples and the label index
> **In one line:** an append-only chunk needs time order, so buffer a little or keep a separate out-of-order area; find series through sorted posting lists.
>
> **Picture:** letters arriving late go into a small tray sorted by date before being glued into the logbook; the catalogue lists every thermometer by city.

- **Late samples:** with 5% of 100,000 samples delayed by up to 60 s, a chunk that accepts only increasing timestamps rejected 4,104 (4.10%). A 2-minute reorder buffer, flushing samples older than the newest arrival minus 2 minutes, rejected 0 and never held more than 13. The cost is memory and a 2-minute delay before samples are compressed (they are still queryable from the buffer). As I know it, Prometheus long rejected out-of-order samples and since 2.39 can accept them within a configured window, keeping them in a separate out-of-order head that is merged at compaction.
- **Postings:** with 20,000 series, `{job="j3", status="500"}` merged lists of 1,010 and 2,507 ids in 3,373 steps to find 140 series; `{job="j3", instance="i7"}` took 1,022 steps for 0; `{status="200", status="500"}` 12,501 steps for 0, the most work although nothing can match. A full scan checks all 20,000. Real engines start from the shortest list and skip with galloping search or bitmaps (Roaring), as I know it, so a selective matcher costs about its own list size.

## 11. Deep dive: the cost of the codec and of queries, timed
> **In one line:** decoding is tens of nanoseconds a sample, so long-range queries must read fewer samples, not decode faster.
>
> **Picture:** reading the tapes vs reading the monthly summaries.

```java
import java.util.*;
import java.util.function.*;

public class TsdbBench {                                                        // the codec's cost per sample, and a 30-day query from raw blocks vs rollups
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    public static void main(String[] a) {
        Random r = new Random(74); int blocks = 360, n = 720;                  // 30 days = 360 blocks of 2 hours at 10 s
        long[][] ts = new long[blocks][]; double[][] cv = new double[blocks][], gv = new double[blocks][];
        for (int b = 0; b < blocks; b++) { ts[b] = TsdbSim.times("regular", n, r); cv[b] = TsdbSim.series("counter", n, r); gv[b] = TsdbSim.series("gauge full", n, r); }
        for (String kind : new String[] { "counter", "gauge full" }) {
            double[][] v = kind.equals("counter") ? cv : gv; TsdbSim.Bits[] enc = new TsdbSim.Bits[blocks];
            double e = median(() -> { long t0 = System.nanoTime(); for (int b = 0; b < blocks; b++) enc[b] = TsdbSim.encode(ts[b], v[b]); return (System.nanoTime() - t0) / (double) (blocks * n); });
            double d = median(() -> { long t0 = System.nanoTime(), s = 0; for (int b = 0; b < blocks; b++) s += TsdbSim.decode(enc[b])[1][n - 1]; sink += s; return (System.nanoTime() - t0) / (double) (blocks * n); });
            System.out.printf("%-10s encode %6.1f ns per sample, decode %6.1f ns per sample%n", kind, e, d);
        }
        TsdbSim.Bits[] enc = new TsdbSim.Bits[blocks]; for (int b = 0; b < blocks; b++) enc[b] = TsdbSim.encode(ts[b], gv[b]);
        double[] sum5 = new double[blocks * 24]; int[] cnt5 = new int[blocks * 24];
        for (int b = 0; b < blocks; b++) for (int i = 0; i < n; i++) { sum5[b * 24 + i / 30] += gv[b][i]; cnt5[b * 24 + i / 30]++; }
        double qr = median(() -> { long t0 = System.nanoTime(); double s = 0; for (int b = 0; b < blocks; b++) { long[] vv = TsdbSim.decode(enc[b])[1]; for (long x : vv) s += Double.longBitsToDouble(x); } sink += (long) s; return (System.nanoTime() - t0) / 1e3; });
        double q5 = median(() -> { long t0 = System.nanoTime(); double s = 0; long c = 0; for (int w = 0; w < sum5.length; w++) { s += sum5[w]; c += cnt5[w]; } sink += (long) (s / c); return (System.nanoTime() - t0) / 1e3; });
        System.out.printf("30-day mean of one gauge: decode 259,200 raw samples %8.1f us; read 8,640 5-minute rollup rows %8.1f us%n", qr, q5);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
counter    encode   38.8 ns per sample, decode   28.9 ns per sample
gauge full encode  278.1 ns per sample, decode   62.2 ns per sample
30-day mean of one gauge: decode 259,200 raw samples  17475.8 us; read 8,640 5-minute rollup rows    131.8 us
```

- **Over 7 runs:** encoding took 35.1–51.1 ns a sample for a counter and 277.9–305.3 ns for a noisy gauge; decoding took 21.2–30.3 and 62.2–74.3 ns. The noisy gauge costs more because each value writes and reads dozens of bits, and my `Bits` class handles one bit per loop step; a real codec shifts whole 64-bit words.
- **The 30-day query:** decoding 259,200 raw samples of one gauge took 16.7–18.7 ms; reading its 8,640 rollup rows took 129.5–157.7 µs, 110–133 times faster. For a dashboard of 1,000 series on one core that is 16.7–18.7 s against 129.5–157.7 ms, which is why the querier picks the coarsest tier that still gives one point per step.

## 12. Compaction, retention and scaling
> **In one line:** immutable blocks make merging, deduplication, rollups and expiry simple bulk jobs.
>
> **Picture:** the archive binds daily logbooks into monthly volumes and throws out whole volumes when they expire.

- **Compaction:** merge 2-hour blocks into larger ones so a query opens fewer index files; deduplicate the replicas' copies (Mimir and Thanos do this in the compactor, as I know it).
- **Retention:** delete whole blocks past their tier's age; rollup blocks are built before raw blocks expire.
- **Deletes:** tombstones mark deleted series or ranges; compaction rewrites blocks without them.
- **Scaling writes:** add ingesters; series are hashed by label set on a ring (Day 24), and a new ingester takes series as new ones appear.
- **Scaling queries:** split by time (each day separately, then merge) and by shard; cache results of completed time ranges (they never change).
- **Limits:** per-tenant caps on active series, labels per series and label value length, enforced at the distributor before a cardinality explosion reaches the ingesters.

## 13. Failures and changes
> **In one line:** the WAL covers a crash, replication covers a lost node, and limits cover a bad deploy.
>
> **Picture:** the weather service's emergency plan.

- **An ingester crashes:** it replays its WAL on restart (minutes for a large head); the other 2 replicas keep serving queries meanwhile.
- **An ingester's disk is lost:** the 2 other replicas hold the same series; the lost head is rebuilt only for new samples.
- **A deploy adds a label with a user or request id:** active series multiply (section 4); per-tenant series limits reject the new series and alert, instead of ingesters running out of memory.
- **A target's clock or network delays samples:** the out-of-order window accepts them; beyond it they are rejected and counted.
- **Object storage is slow or down:** recent data is served from ingesters; block uploads retry, and ingesters keep blocks on local disk until uploaded.
- **A process restarts:** its counters reset; `rate()` and counter rollups handle the decrease (section 9).

## 14. Java built-ins used today, explained
> **In one line:** a long array as a bit stream, and a few collections for the rest.
>
> **Picture:** the clerk's tape and filing tools.

- **`long[]` with shifts:** the bit stream; `w[pos >>> 6]` picks the word, `63 - (pos & 63)` the bit; `Arrays.copyOf` doubles it when full (backend Day 77).
- **`Double.doubleToRawLongBits` / `longBitsToDouble`:** the exact 64 bits of a double, keeping NaN payloads and -0.0 (the non-raw version maps every NaN to one bit pattern).
- **`Long.numberOfLeadingZeros` / `numberOfTrailingZeros`:** the window of meaningful XOR bits, each a single CPU instruction on common hardware, as I know it.
- **`PriorityQueue<Long>`:** the reorder buffer, a min-heap by timestamp.
- **`TreeMap<String, List<Integer>>`:** postings in a stable order; the lists are sorted because ids are added in increasing order.
- **`Random` with a scrambled seed:** reproducible random series (LLD Day 73).

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from the estimates.
>
> **Picture:** the thermometers that broke the archive.

1. **Unbounded label values** (user ids, request ids, full URLs): 4,000,000,000,000 series in section 4.
2. **Averaging averages** in rollups (50.214647 instead of 50.117587).
3. **Ignoring counter resets** (0.0817 instead of 0.2002 per second).
4. **Rejecting all out-of-order samples** (4.10% lost here).
5. **Assuming the paper's 1.37 bytes** for noisy floats with jittered timestamps (8.17 measured).
6. **Bit-codec edge cases:** an uncapped 5-bit count (262 failures), a window reused when it doesn't fit (1,652), and encoder and decoder windows that drift apart (1,685).
7. **Testing a codec only on friendly data:** my first test set could not catch the uncapped count.
8. **Querying raw data for long ranges** (110–133 times slower than rollups here).
9. **Percentiles of percentiles** in rollups.
10. **Deleting samples one by one** instead of dropping blocks.

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the archivist's form.

- [ ] Samples per second, active series and bytes per sample measured, not assumed.
- [ ] WAL before acknowledgement; replication factor for ingesters.
- [ ] Codec round-trip tested with NaN, -0.0, extremes, tiny steps, gaps and jitter.
- [ ] Inverted index with sorted postings; negative matchers and regexes planned.
- [ ] Out-of-order window or explicit rejection with a counter.
- [ ] Rollups of min, max, sum, count, and reset-adjusted counter increases; histograms for quantiles.
- [ ] Tiers and retention by block; deletes via tombstones.
- [ ] Per-tenant cardinality and rate limits at the front door.
- [ ] The querier picks the tier by step.
- [ ] Compaction and deduplication of replicas.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the weather service's FAQ.

1. **Why not store metrics in a regular database?** Per-row overhead, random inserts at a million a second, and no compression by series; a TSDB appends to per-series chunks and compresses them about 10x for typical data.
2. **How does Gorilla compress timestamps?** Delta of deltas: regular intervals give 0, stored in one bit (0.29 bytes a sample here, header included).
3. **And values?** XOR with the previous value; equal values cost one bit, otherwise only the bits between the leading and trailing zeros, reusing the previous window when the new bits fit inside it.
4. **When does it compress badly?** Noisy full-precision floats and jittered timestamps: 8.17 bytes a sample here, 2.0 times smaller than raw.
5. **What limits a TSDB?** Active series (memory and index), not samples; cardinality multiplies across labels.
6. **How do you find series for `{job="api", status="500"}`?** Intersect the two sorted posting lists, starting from the shorter.
7. **How do you keep 5 years of data?** Rollups of (min, max, sum, count) per 5 minutes or hour; raw only for weeks.
8. **Why sum and count instead of averages?** Averages of averages are wrong when windows have different counts (50.214647 vs 50.117587).
9. **How does rate() handle restarts?** A decrease means a reset; add the new value as the increase since the reset.
10. **Late samples?** A small reorder buffer or an out-of-order head for a bounded window; beyond it, reject and count.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the weather service's incident log.

1. **Ingesters ran out of memory after a deploy.** A new label with unbounded values; find it in the top series-count metrics and cap it with per-tenant series limits.
2. **Disk use per day doubled with the same series count.** Timestamps lost their alignment (jitter) or a counter became a float gauge; compare bytes per sample per metric.
3. **A 90-day dashboard takes 30 s.** It reads raw samples; route long ranges to rollups.
4. **Error rate graphs show a deep dip at every deploy.** A naive increase over counters that reset; use `rate()` or `increase()`.
5. **"out of order sample" errors from one region.** A delayed pipeline or skewed clocks; enable a bounded out-of-order window and fix the delay.
6. **Rollup averages disagree with raw averages for the same hour.** The rollup stores averages; store sum and count.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the weather service's training day and pocket card.

- **Practice:** [Day 74 practice problems](day-74-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (delta-of-delta timestamp codes, XOR value windows, rollups that compose, rate() with resets, a reorder buffer for late samples, and posting-list intersection).
- **Quick revision:**
  - Append-only head + WAL; immutable 2-hour blocks; compaction; retention by block.
  - Delta-of-delta timestamps, XOR values; data shape decides the ratio.
  - Postings per label; intersect sorted lists.
  - Rollups of min, max, sum, count; reset-aware counters; histograms for quantiles.
  - Cardinality is the budget; enforce limits at the front door.
