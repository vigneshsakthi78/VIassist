# System Design Day 28: Design a metrics monitoring and alerting system (requirements, estimates for 10 million series, pull vs push collection, the data model of series and labels, an inverted index for label queries, time-series compression measured with a Gorilla-style encoder, downsampling and retention measured on 30 days of data, sharding ingesters with a hash ring measured on 1 million series, the query path, alert evaluation with pending and firing states, high availability, failures)

**Goal:**
- Design the system behind dashboards and alerts (like Prometheus, Datadog or a cloud monitoring service): collect **numbers over time** from tens of thousands of machines, store them cheaply, answer queries in seconds, and **alert** when something is wrong.
- Understand what this question is really about: a **write-heavy** workload of tiny samples, **compression** that turns 16 bytes into one or two, **labels and cardinality**, **rollups** for long ranges, and an alerting pipeline that must keep working when the system it watches is failing.
- Size it, and handle the follow-ups: high cardinality, long retention, multi-region, and monitoring the monitor.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 (21.0.13.1) on 6 Dec 2026 with fixed seeds, and the real outputs are pasted under it: the estimates; a **Gorilla-style encoder and decoder** (delta-of-delta timestamps, XOR'd values, written bit by bit) on one day of four kinds of series, checked to decode exactly; 30 days of one series rolled up to 5 minutes and 1 hour; and 1,000,000 series placed on 10 ingesters with a hash ring with 1, 16 and 256 virtual nodes.
- **No Prometheus, Thanos, Cortex/Mimir or any database is used on this machine; nothing was installed.** Their designs (the Prometheus TSDB with 2-hour blocks and a WAL, remote write, Thanos/Mimir for long-term storage) are described from memory, as I know them, not re-read online today. The Gorilla paper's own numbers (about 1.37 bytes per sample on Facebook's data) are quoted as I remember them.
- Builds on [Day 9](day-09-observability-reliability.md) (the basics of metrics, logs and traces), [Backend Day 30](../backend/day-30-observability-slos-tracing.md) (percentiles, burn-rate alerts, cardinality) and [Day 24](day-24-distributed-key-value-store.md) (hash rings and replication).

---

## 1. The problem
> **In one line:** collect millions of numbers every few seconds, keep them for months, chart them quickly and alert when they look wrong.
>
> **Picture:** a weather service with thousands of small weather stations: each reports temperature, wind and rain every 10 seconds; the office keeps every reading for two weeks, hourly summaries for years, draws charts on request, and sounds a siren when a storm starts.

- A **sample** is (time, number): `cpu=0.73 at 10:00:10`. A **series** is one metric with one set of labels, e.g. `http_requests_total{service="checkout", route="/pay", status="500"}`.
- Writes never stop and are tiny; reads are rarer but scan many series over long ranges.
- Alerts must fire within a minute or two and must not depend on the parts that are broken.

## 2. Key definitions
> **In one line:** the words of time-series monitoring.
>
> **Picture:** labels on the weather office's control panel.

| Term | Meaning |
|---|---|
| Metric / series / sample | A name (`http_requests_total`) / that name with one label set / one (timestamp, value) point. |
| Labels | Key-value pairs that identify a series (`service`, `route`, `status`, `pod`). |
| Cardinality | The number of distinct series; grows with every label value. |
| Counter / gauge / histogram | Only goes up / goes up and down / counts in buckets ([Backend Day 30](../backend/day-30-observability-slos-tracing.md)). |
| Scrape (pull) / push | The monitoring server fetches `/metrics` from targets / targets send samples to the server. |
| TSDB | Time-series database. |
| Head block / WAL | The in-memory part holding recent samples / a write-ahead log so a crash doesn't lose them. |
| Chunk | A compressed run of samples for one series (e.g. 120 samples or 2 hours). |
| Inverted index / postings | For each label pair, the list of series ids that have it. |
| Rollup / downsampling | Storing min/max/sum/count per 5 minutes or 1 hour instead of every sample. |
| Retention | How long each resolution is kept. |
| Recording rule | A query evaluated regularly and saved as a new series (pre-computed). |
| Alert rule | A query plus a condition and a duration (`for: 5m`). |

## 3. Step 1: requirements
> **In one line:** ingest, store, query, alert; cheap and reliable.
>
> **Picture:** the weather office's rule sheet.

Functional:
- Collect metrics from hosts, containers and applications (counters, gauges, histograms).
- Query by metric name and label filters, with functions (`rate`, `sum by`, percentiles from histograms); dashboards over 1 hour to 1 year.
- Alert rules with durations, routing to on-call (pager, chat, email), grouping and silencing.

Non-functional:
- 10 million active series, a sample every 10 s (1 million samples/s); spikes when deployments create new series.
- Full resolution for ~15 days; rollups for 1–2 years.
- Dashboards in a few seconds; alerts evaluated every 15–60 s.
- The monitoring system must stay up when the systems it watches are down; alerting is the most important part.

Out of scope (say so): logs and traces storage (Day 9), anomaly detection with machine learning, billing.

## 4. Step 2: estimates
> **In one line:** a million samples a second is a lot of writes but little data once compressed; the index and the queries are the hard parts.
>
> **Picture:** the back of the weather office's notebook.

```java
public class MetricsEstimates {                                                  // back-of-the-envelope numbers for a metrics system
    public static void main(String[] a) {
        long hosts = 50_000, seriesPerHost = 200; long series = hosts * seriesPerHost; int scrapeSec = 10;
        double samplesPerSec = (double) series / scrapeSec;
        System.out.printf("active series: %,d hosts x %d = %,d; one sample each %d s = %,.0f samples/s%n", hosts, seriesPerHost, series, scrapeSec, samplesPerSec);
        double raw = 16, compressed = 1.5;                                        // bytes per sample: raw (8 B time + 8 B value) vs compressed (measured below: 0.4-7.5; ~1.5 for typical mixes)
        double perDay = samplesPerSec * 86_400;
        System.out.printf("samples per day: %,.0f -> %.1f TB raw, %.2f TB at ~%.1f bytes/sample%n", perDay, perDay * raw / 1e12, perDay * compressed / 1e12, compressed);
        System.out.printf("15 days of full resolution: %.1f TB compressed (x3 replicas = %.1f TB)%n", 15 * perDay * compressed / 1e12, 45 * perDay * compressed / 1e12);
        double rollup5m = series * (86_400 / 300.0) * 4 * 8;                       // min, max, sum, count as 8-byte numbers
        System.out.printf("5-minute rollups (min/max/sum/count): %.2f TB per day uncompressed; 1-hour rollups for 2 years: %.1f TB%n", rollup5m / 1e12, series * 24 * 730 * 4 * 8 / 1e12);
        double ingesters = Math.ceil(samplesPerSec * 3 / 500_000);                // ~500k samples/s per node, 3 replicas
        System.out.printf("ingesters at ~500,000 samples/s each, 3 copies of every sample: %.0f nodes%n", ingesters);
        System.out.printf("index: %,d series x ~10 labels; a query like {service=checkout} must find its series without scanning %,d%n", series, series);
        System.out.printf("a dashboard of 20 panels, each over 2,000 series for 24 h at 10 s: %,d samples read per refresh%n", 20L * 2_000 * 8_640);
    }
}
```

Real output (JDK 21):

```text
active series: 50,000 hosts x 200 = 10,000,000; one sample each 10 s = 1,000,000 samples/s
samples per day: 86,400,000,000 -> 1.4 TB raw, 0.13 TB at ~1.5 bytes/sample
15 days of full resolution: 1.9 TB compressed (x3 replicas = 5.8 TB)
5-minute rollups (min/max/sum/count): 0.09 TB per day uncompressed; 1-hour rollups for 2 years: 5.6 TB
ingesters at ~500,000 samples/s each, 3 copies of every sample: 6 nodes
index: 10,000,000 series x ~10 labels; a query like {service=checkout} must find its series without scanning 10,000,000
a dashboard of 20 panels, each over 2,000 series for 24 h at 10 s: 345,600,000 samples read per refresh
```

- **Raw** samples would be 1.4 TB/day; **compressed** at ~1.5 bytes/sample about 0.13 TB/day. 15 days at full resolution with 3 copies is under 6 TB: a small cluster. §8 measures the compression.
- **Writes:** a handful of ingester nodes at ~500,000 samples/s each, with replication.
- **Index:** 10 million series × ~10 labels. Finding "all series for `service=checkout`" must use an index, not a scan.
- **Queries are the expensive part:** one dashboard refresh can read **345 million samples**. That's why rollups, recording rules and caching matter more than raw write speed.

## 5. Step 3: the API
> **In one line:** a way in for samples, a query language, and alert rules.
>
> **Picture:** the stations' radio, the office's question window, and the siren rules.

```text
GET  /metrics                          (on every target, for pull)   -> text: http_requests_total{route="/pay",status="200"} 1027
POST /api/v1/write                     (push / remote write)          body: batches of (labels, [(ts, value)])  -> 204
GET  /api/v1/query_range?query=sum by (status) (rate(http_requests_total{service="checkout"}[5m]))&start=...&end=...&step=60s
     -> [{labels, values: [[ts, v], ...]}]
GET  /api/v1/series?match[]={service="checkout"}                     -> label sets (uses the index)
alert rule (YAML, not run):  expr: <burn-rate query>   for: 5m   labels: {severity: page}   annotations: {summary: ...}
```

- `step` decides how many points come back: 24 hours at 60 s is 1,440 points per series, whatever the stored resolution.

## 6. Step 4: the data model
> **In one line:** a series id per unique label set, an inverted index from label pairs to series ids, and compressed chunks per series per time block.
>
> **Picture:** a catalogue card per weather station, an index by town and by sensor type, and a roll of tape per station per day.

| Structure | Key | Value |
|---|---|---|
| Series table | series id | the sorted label set (`__name__`, `service`, `route`, ...) |
| Label → series (postings) | `service="checkout"` | a sorted list of series ids |
| Label values | label name | the set of values (for autocomplete and cardinality limits) |
| Chunks | (series id, time block) | compressed samples (§8) |
| Rollups | (series id, resolution, bucket) | min, max, sum, count |

- A query `{service="checkout", status="500"}` **intersects** two sorted postings lists; `status!="200"` subtracts one. That's an inverted index, the same idea search engines use.
- Time is split into **blocks** (e.g. 2 hours, merged into bigger blocks later); each block has its own index and chunks, so old blocks are immutable and easy to compress, move to object storage, or delete at retention.

## 7. Step 5: the high-level design
> **In one line:** collectors scrape or receive samples → distributors hash series to ingesters → ingesters keep the head in memory with a WAL and flush blocks to object storage → queriers read ingesters and storage → a rule engine evaluates alerts → an alert manager notifies people.
>
> **Picture:** stations → sorting desk → recording rooms → archive; the forecaster reads both; the siren team watches the forecaster.

```text
targets (/metrics) ◄── scrapers / agents ──► distributors (validate, limit cardinality, hash series)
                                                   │ replicate x3
                                                   ▼
                                     ingesters (head block in memory + WAL) ──► object storage (2h blocks, compacted, rollups)
                                                   ▲                                   ▲
                          query frontend (split by time, cache) ──► queriers ──────────┘
                                                   ▲
dashboards ───────────────────────────────────────┘
rule engine (recording rules, alert rules every 15-60 s) ──► alert manager (group, dedupe, silence, route) ──► pager / chat / email
```

- **Pull vs push:** pull (Prometheus style) knows when a target is down (the scrape fails), and targets need no config about where to send. Push suits short-lived jobs, devices behind NAT and very large fleets. Many systems use agents that scrape locally and **push** (remote write) to a central store, as I know it.
- **Ingesters** own series by a hash ring (§10); each sample goes to 3 replicas.
- **Compaction** merges small blocks into bigger ones and writes rollups; **retention** deletes whole old blocks.

## 8. Deep dive: compressing time series
> **In one line:** consecutive timestamps are almost evenly spaced and consecutive values are often equal or close, so store only the differences, bit by bit.
>
> **Picture:** instead of writing the full date and temperature every 10 seconds, the station writes "same gap, same temperature" as a single tick mark.

```java
import java.util.*;

// Gorilla-style compression of (timestamp, double) samples: delta-of-delta timestamps and XOR'd values,
// written bit by bit, then decoded and checked to be exactly the same.
public class GorillaCompression {
    static final class BitWriter {
        long[] buf = new long[1024]; int bits;
        void write(long v, int n) { for (int i = n - 1; i >= 0; i--) { if (bits / 64 == buf.length) buf = Arrays.copyOf(buf, buf.length * 2); if (((v >>> i) & 1) != 0) buf[bits / 64] |= 1L << (63 - bits % 64); bits++; } }
    }
    static final class BitReader {
        final long[] buf; int pos; BitReader(long[] b) { buf = b; }
        long read(int n) { long v = 0; for (int i = 0; i < n; i++) { v = (v << 1) | ((buf[pos / 64] >>> (63 - pos % 64)) & 1); pos++; } return v; }
    }
    static int encode(long[] ts, double[] vs, BitWriter w) {
        w.write(ts[0], 64); w.write(Double.doubleToRawLongBits(vs[0]), 64);
        long prevT = ts[0], prevDelta = 0, prevBits = Double.doubleToRawLongBits(vs[0]); int prevLead = -1, prevTrail = 0;
        for (int i = 1; i < ts.length; i++) {
            long delta = ts[i] - prevT, dod = delta - prevDelta;                 // timestamps: delta of delta, usually 0
            if (dod == 0) w.write(0, 1);
            else if (dod >= -63 && dod <= 64) { w.write(0b10, 2); w.write(dod + 63, 7); }
            else if (dod >= -255 && dod <= 256) { w.write(0b110, 3); w.write(dod + 255, 9); }
            else if (dod >= -2047 && dod <= 2048) { w.write(0b1110, 4); w.write(dod + 2047, 12); }
            else { w.write(0b1111, 4); w.write(dod, 32); }
            prevDelta = delta; prevT = ts[i];
            long bits = Double.doubleToRawLongBits(vs[i]), x = bits ^ prevBits; // values: XOR with the previous value
            if (x == 0) w.write(0, 1);
            else {
                int lead = Math.min(Long.numberOfLeadingZeros(x), 31), trail = Long.numberOfTrailingZeros(x);
                if (prevLead >= 0 && lead >= prevLead && trail >= prevTrail) { w.write(0b10, 2); w.write(x >>> prevTrail, 64 - prevLead - prevTrail); }   // fits the previous window
                else { w.write(0b11, 2); w.write(lead, 5); int len = 64 - lead - trail; w.write(len - 1, 6); w.write(x >>> trail, len); prevLead = lead; prevTrail = trail; }
            }
            prevBits = bits;
        }
        return w.bits;
    }
    static boolean decodeMatches(BitWriter w, long[] ts, double[] vs) {
        BitReader r = new BitReader(w.buf);
        long t = r.read(64), bits = r.read(64), delta = 0; int lead = 0, trail = 0;
        if (t != ts[0] || Double.longBitsToDouble(bits) != vs[0]) return false;
        for (int i = 1; i < ts.length; i++) {
            long dod;
            if (r.read(1) == 0) dod = 0;
            else if (r.read(1) == 0) dod = r.read(7) - 63;
            else if (r.read(1) == 0) dod = r.read(9) - 255;
            else if (r.read(1) == 0) dod = r.read(12) - 2047;
            else dod = (int) r.read(32);
            delta += dod; t += delta;
            if (r.read(1) == 1) {
                if (r.read(1) == 1) { lead = (int) r.read(5); int len = (int) r.read(6) + 1; trail = 64 - lead - len; bits ^= r.read(len) << trail; }
                else bits ^= r.read(64 - lead - trail) << trail;
            }
            if (t != ts[i] || Double.doubleToRawLongBits(vs[i]) != bits) return false;
        }
        return true;
    }
    public static void main(String[] args) {
        int n = 8_640;                                                            // one day of samples every 10 s
        Random r = new Random(28);
        String[] names = {"constant gauge (up = 1)", "counter (requests total)", "gauge, 2 decimals (temperature)", "gauge, full noise (cpu ratio)"};
        System.out.println("one series, one day, a sample every 10 s with +-1 s scrape jitter on 5% of samples: " + String.format("%,d", n) + " samples, 16 bytes each raw");
        for (int kind = 0; kind < 4; kind++) {
            long[] ts = new long[n]; double[] vs = new double[n]; long t = 1_765_000_000_000L; double c = 0;
            for (int i = 0; i < n; i++) {
                t += 10_000 + (r.nextInt(20) == 0 ? r.nextInt(2_001) - 1_000 : 0); ts[i] = t;
                vs[i] = switch (kind) { case 0 -> 1.0; case 1 -> c += r.nextInt(50); case 2 -> Math.round((25 + 3 * Math.sin(i / 500.0) + r.nextGaussian() * 0.2) * 100) / 100.0; default -> r.nextDouble(); };
            }
            BitWriter w = new BitWriter(); int bits = encode(ts, vs, w);
            System.out.printf("  %-32s: %,7d bytes = %5.2f bytes/sample (%4.1fx smaller), decoded exactly: %s%n", names[kind], (bits + 7) / 8, bits / 8.0 / n, 16.0 * n / ((bits + 7) / 8), decodeMatches(w, ts, vs));
        }
        System.out.println("timestamps alone (values constant): how scrape jitter costs bits");
        for (int jitter : new int[]{0, 5, 1_000}) {
            long[] ts = new long[n]; double[] vs = new double[n]; long t = 1_765_000_000_000L;
            for (int i = 0; i < n; i++) { t += 10_000 + (jitter == 0 ? 0 : r.nextInt(2 * jitter + 1) - jitter); ts[i] = t; vs[i] = 1.0; }
            BitWriter w = new BitWriter(); int bits = encode(ts, vs, w) - n + 1 - 128;   // remove the 1 value bit per sample and the 2 header words
            System.out.printf("  jitter +-%,5d ms on every sample: %5.2f bits per timestamp%n", jitter, bits / (double) (n - 1));
        }
    }
}
```

Real output (JDK 21):

```text
one series, one day, a sample every 10 s with +-1 s scrape jitter on 5% of samples: 8,640 samples, 16 bytes each raw
  constant gauge (up = 1)         :   3,687 bytes =  0.43 bytes/sample (37.5x smaller), decoded exactly: true
  counter (requests total)        :  23,614 bytes =  2.73 bytes/sample ( 5.9x smaller), decoded exactly: true
  gauge, 2 decimals (temperature) :  59,801 bytes =  6.92 bytes/sample ( 2.3x smaller), decoded exactly: true
  gauge, full noise (cpu ratio)   :  65,106 bytes =  7.54 bytes/sample ( 2.1x smaller), decoded exactly: true
timestamps alone (values constant): how scrape jitter costs bits
  jitter +-    0 ms on every sample:  1.00 bits per timestamp
  jitter +-    5 ms on every sample:  8.26 bits per timestamp
  jitter +-1,000 ms on every sample: 14.85 bits per timestamp
```

What it shows:
- **Timestamps:** store the first one, then the **delta of the delta**. With perfect 10 s spacing that's 0 every time: **1 bit per timestamp**. Scrape jitter costs bits: ±5 ms needed about 8 bits, ±1 s about 15 bits. So schedulers align scrapes, and storage can round timestamps.
- **Values:** XOR each value's 64 bits with the previous one. Equal values give 0 (1 bit). Close values share leading and trailing zero bits, so only the middle bits are stored.
- **Results:** a constant series (`up = 1`) took **0.43 bytes/sample** (37x smaller), a counter 2.73, a 2-decimal gauge 6.92, and random noise 7.54 (only 2.1x). Values with few significant bits compress best; random doubles barely compress.
- Every series **decoded exactly**: this compression is lossless.
- The Gorilla paper reported about 1.37 bytes/sample on Facebook's real data, as I remember it; real fleets have many constant and slowly changing series, so an average of 1–2 bytes is a fair planning number.
- Chunks are per series and per time range (e.g. 120 samples), so a query decodes only the chunks it needs.

## 9. Deep dive: downsampling and retention
> **In one line:** keep full resolution for days and rollups for years, and store min, max, sum and count so spikes and averages both survive.
>
> **Picture:** the weather office keeps every reading for two weeks, then only each hour's lowest, highest, total and count.

```java
import java.util.*;

// 30 days of one latency series every 10 s, rolled up to 5 minutes and 1 hour with min / max / sum / count.
public class Downsampling {
    public static void main(String[] args) {
        int n = 30 * 8_640; Random r = new Random(9); double[] v = new double[n];
        for (int i = 0; i < n; i++) v[i] = 50 + 20 * Math.sin(i / 1_000.0) + r.nextGaussian() * 5 + (r.nextInt(5_000) == 0 ? 2_000 : 0);   // rare spikes
        int[] widths = {1, 30, 360};                                              // 10 s, 5 min, 1 h in samples
        String[] names = {"raw 10 s", "5-minute rollup", "1-hour rollup"};
        for (int k = 0; k < 3; k++) {
            int w = widths[k], buckets = n / w; double maxOfMax = 0, sum = 0; long cnt = 0; double avgOfAvgs = 0;
            for (int b = 0; b < buckets; b++) {
                double mx = Double.NEGATIVE_INFINITY, s = 0;
                for (int i = b * w; i < (b + 1) * w; i++) { mx = Math.max(mx, v[i]); s += v[i]; }
                maxOfMax = Math.max(maxOfMax, mx); sum += s; cnt += w; avgOfAvgs += s / w;
            }
            System.out.printf("%-16s: %,7d points for 30 days, max %.0f ms, mean %.2f ms (sum/count)%n", names[k], buckets, maxOfMax, sum / cnt);
        }
        // an hour bucket stores only the average -> the spike disappears; the max column keeps it
        double hourAvgMax = 0;
        for (int b = 0; b < n / 360; b++) { double s = 0; for (int i = b * 360; i < (b + 1) * 360; i++) s += v[i]; hourAvgMax = Math.max(hourAvgMax, s / 360); }
        System.out.printf("if the 1-hour rollup kept only the average: highest point on the chart %.0f ms (the 2,000 ms spikes vanish)%n", hourAvgMax);
        // averaging averages over uneven buckets is wrong; sum/count is right
        double a1 = 0, a2 = 0; for (int i = 0; i < 100; i++) a1 += v[i]; for (int i = 100; i < 10_100; i++) a2 += v[i];
        System.out.printf("bucket A: 100 samples mean %.2f; bucket B: 10,000 samples mean %.2f; mean of means %.2f vs true mean %.2f%n", a1 / 100, a2 / 10_000, (a1 / 100 + a2 / 10_000) / 2, (a1 + a2) / 10_100);
    }
}
```

Real output (JDK 21):

```text
raw 10 s        : 259,200 points for 30 days, max 2076 ms, mean 50.45 ms (sum/count)
5-minute rollup :   8,640 points for 30 days, max 2076 ms, mean 50.45 ms (sum/count)
1-hour rollup   :     720 points for 30 days, max 2076 ms, mean 50.45 ms (sum/count)
if the 1-hour rollup kept only the average: highest point on the chart 75 ms (the 2,000 ms spikes vanish)
bucket A: 100 samples mean 50.68; bucket B: 10,000 samples mean 53.47; mean of means 52.07 vs true mean 53.44
```

What it shows:
- 30 days of 10 s data is **259,200 points**; a 5-minute rollup is 8,640 and a 1-hour rollup **720**. A 30-day chart only needs a few hundred points anyway, so reading rollups is 360x less work.
- With **max** kept, the 2,000 ms spikes are still visible in the hourly rollup; with **sum/count**, the mean is exactly the same (50.45 ms) at every resolution.
- If the hourly rollup kept **only the average**, the highest point on the chart was **75 ms**: the spikes vanished. Keep min/max (and histogram buckets for percentiles).
- **Never average averages** from buckets of different sizes: 52.07 vs the true 53.44. Keep sum and count.
- Retention per tier, as an example: raw 15 days, 5-minute 90 days, 1-hour 2 years. Old blocks go to object storage, which is cheap.

## 10. Deep dive: sharding the ingesters
> **In one line:** hash each series to ingesters on a ring with many virtual nodes, replicate each series to 3 of them, and adding a node moves only its share.
>
> **Picture:** dividing weather stations among recording rooms by a wheel: each room owns many small slices, so the load is even and a new room takes a little from everyone.

```java
import java.util.*;

// 1,000,000 series placed on ingesters with a hash ring: load balance with and without virtual nodes, and what moves when a node is added.
public class ShardRing {
    static long hash(String s) { long h = 1125899906842597L; for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; return h ^ (h >>> 33); }
    static TreeMap<Long, String> ring(int nodes, int vnodes) { TreeMap<Long, String> t = new TreeMap<>(); for (int i = 0; i < nodes; i++) for (int v = 0; v < vnodes; v++) t.put(hash("node-" + i + "#" + v), "node-" + i); return t; }
    static String owner(TreeMap<Long, String> t, long h) { var e = t.ceilingEntry(h); return (e == null ? t.firstEntry() : e).getValue(); }
    public static void main(String[] args) {
        int series = 1_000_000; long[] h = new long[series];
        for (int i = 0; i < series; i++) h[i] = hash("http_requests_total{pod=\"p" + i % 5_000 + "\",route=\"/r" + i / 5_000 + "\"}");
        for (int vn : new int[]{1, 16, 256}) {
            TreeMap<Long, String> t = ring(10, vn); Map<String, Integer> load = new HashMap<>();
            for (long x : h) load.merge(owner(t, x), 1, Integer::sum);
            int mx = Collections.max(load.values()), mn = Collections.min(load.values());
            TreeMap<Long, String> t2 = ring(11, vn); int moved = 0;
            for (long x : h) if (!owner(t, x).equals(owner(t2, x))) moved++;
            System.out.printf("10 nodes, %3d virtual nodes each: busiest %,7d series, quietest %,7d (max/avg %.2f); adding an 11th node moves %.1f%% of series%n", vn, mx, mn, mx / (series / 10.0), 100.0 * moved / series);
        }
        int moved = 0; for (long x : h) if (Math.floorMod(x, 10) != Math.floorMod(x, 11)) moved++;
        System.out.printf("plain hash %% N instead: adding an 11th node moves %.1f%% of series%n", 100.0 * moved / series);
    }
}
```

Real output (JDK 21):

```text
10 nodes,   1 virtual nodes each: busiest 200,361 series, quietest  15,450 (max/avg 2.00); adding an 11th node moves 13.7% of series
10 nodes,  16 virtual nodes each: busiest 129,289 series, quietest  59,208 (max/avg 1.29); adding an 11th node moves 6.7% of series
10 nodes, 256 virtual nodes each: busiest 118,468 series, quietest  86,572 (max/avg 1.18); adding an 11th node moves 9.3% of series
plain hash % N instead: adding an 11th node moves 90.9% of series
```

What it shows:
- With **1 point per node** on the ring, the busiest node had **200,361** series and the quietest 15,450: a 13x spread. With **256 virtual nodes** the spread fell to 118,468 vs 86,572 (max/avg 1.18).
- Adding an 11th node moved **9.3%** of series with 256 virtual nodes (close to the ideal 1/11 = 9.1%), while **plain `hash % N` moved 90.9%**: nearly every series would change ingester and start a new chunk.
- **Shard by series**, not by metric name: one popular metric (`http_requests_total`) can have millions of series and would overload a single node.
- Writes go to 3 replicas and succeed on 2 (a quorum); queries read from enough replicas and **deduplicate** samples.
- **Cardinality limits** per tenant and per metric (at the distributor) protect the ingesters from a label with user ids ([Backend Day 30](../backend/day-30-observability-slos-tracing.md) §7).

## 11. Deep dive: the query path
> **In one line:** find series with the index, read only the needed chunks or rollups, compute in parallel, and cache.
>
> **Picture:** the forecaster asks the index for "all stations in Chennai", fetches only today's tapes, and keeps last hour's answer handy.

- **Index first:** intersect postings for the label matchers; refuse queries that would match too many series (a limit).
- **Time:** recent hours come from ingesters (in memory); older data from blocks in object storage, with a cache for chunks and index headers.
- **Split and cache:** the query frontend splits a 7-day query into days, runs them in parallel, and caches finished days (they don't change).
- **Choose the resolution** from the step: a 30-day query reads 1-hour rollups.
- **Recording rules** pre-compute expensive expressions (`sum by (service) (rate(...[5m]))`) every minute, so dashboards read a few series instead of thousands.

## 12. Deep dive: alerting
> **In one line:** evaluate rules on a schedule, require the condition to hold for a while (pending → firing), then group, deduplicate and route notifications.
>
> **Picture:** the siren team waits until the wind has been strong for five minutes before sounding it, and doesn't sound it twenty times for twenty stations in the same storm.

- **Rule evaluation:** every 15–60 s, run each rule's query. When true it becomes **pending**; if it stays true for the `for` duration it becomes **firing**; when false it **resolves**. The `for` stops one noisy point from paging.
- **Alert manager:** **groups** alerts (one page for "checkout is failing in 40 pods"), **deduplicates** across replicated rule engines, **silences** during maintenance, **inhibits** (don't page for "high latency" when "datacenter down" is firing), and routes by labels (team, severity).
- **What to alert on:** user-facing symptoms and SLO burn rates ([Backend Day 30](../backend/day-30-observability-slos-tracing.md) §4), not every CPU spike.
- **Monitor the monitor:** a **dead man's switch**, an alert that always fires and is sent to an outside service that pages if it stops arriving. And run the rule engines and alert managers in more than one zone.

## 13. Deep dive: high cardinality and long-term storage
> **In one line:** limit labels at the door, and keep old data in object storage behind a global query layer.
>
> **Picture:** refusing to open a new folder for every raindrop, and moving old folders to a cheap warehouse that the forecaster can still read.

- **Cardinality:** per-tenant series limits, rejecting or dropping labels like `user_id` and `request_id`, and alerting on fast growth of series. Exemplars link a few samples to traces instead of labels with ids.
- **Long-term:** blocks uploaded to object storage; a store layer reads them; a global querier merges across clusters and regions (Thanos, Mimir and Cortex do this, as I know them).
- **Multi-region:** keep collection and alerting **local** to each region (alerts must work when the link is cut); replicate or federate for global dashboards.

## 14. Failures
> **In one line:** buffer, replicate, and keep alerting independent of what's broken.
>
> **Picture:** each weather station keeps a small notebook when the radio is down.

| Failure | What happens |
|---|---|
| Ingester crash | replicas still have the samples; the WAL replays the head on restart; ownership moves on the ring |
| Network split between agents and the cluster | agents buffer (remote write queues) and resend; gaps if the buffer fills |
| A cardinality explosion | distributor limits reject new series for that tenant; alert on series growth |
| Object storage slow | recent queries still served from ingesters; long queries degrade; caches help |
| Rule engine down | a second replica evaluates the same rules; the alert manager deduplicates |
| The whole monitoring cluster down | the dead man's switch stops and an outside service pages |
| A target is down | pull notices at once (`up == 0`); with push you need an absence alert (`absent(...)`) |
| Clock skew on targets | samples out of order or in the future; rejected or clamped; prefer server-side timestamps for scrapes |

## 15. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the weather station.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Double.doubleToRawLongBits(d)` / `longBitsToDouble` | reinterprets the 64 bits of a double as a long and back (sign, 11 exponent bits, 52 fraction bits) | a `union` in C | O(1) |
| `Long.numberOfLeadingZeros(x)` / `numberOfTrailingZeros` | counts zero bits from the top / bottom with one CPU instruction (LZCNT/TZCNT) | a loop shifting until a 1 appears | O(1) |
| `v >>> i` and `& 1` | unsigned shift right and mask: reads bit i | - | O(1) |
| `buf[bits / 64] \|= 1L << (63 - bits % 64)` | sets one bit in an array of longs used as a bit stream | a `BitSet` | O(1) per bit |
| `Arrays.copyOf(buf, 2 * len)` | grows the array by copying (like `ArrayList`) | - | O(n), amortised O(1) per bit |
| `TreeMap.ceilingEntry(h)` | the first ring point ≥ h in a red-black tree; wrap to `firstEntry()` at the end | binary search in a sorted array | O(log points) |
| `Math.floorMod(x, n)` | a modulo that is never negative | `((x % n) + n) % n` | O(1) |
| `Math.sin`, `Random.nextGaussian` | used only to make realistic test data | - | O(1) |

## 16. Common mistakes
> **In one line:** the ways monitoring systems fail or mislead.
>
> **Picture:** the weather office's list of false sirens and missed storms.

1. **Unbounded labels** (user id, URL, error message): millions of series.
2. **Sharding by metric name**: one hot metric overloads one node.
3. **`hash % N`** for ingesters: adding a node reshuffles everything.
4. **Rollups that keep only averages**: spikes disappear; averages of averages are wrong.
5. **Dashboards reading raw data for 30-day ranges**: slow and expensive; use rollups and recording rules.
6. **Alerting on causes and single points** without a `for` duration: noise.
7. **Alerting that depends on the broken system** (same cluster, same region) and no dead man's switch.
8. **Push without absence alerts**: a dead target just goes quiet.
9. **No WAL or replication** for the in-memory head: a crash loses the last hours.
10. **Ignoring scrape jitter and out-of-order samples**: worse compression and rejected writes.

## 17. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the weather office.

- Series count and growth; cardinality limits per tenant and metric?
- Pull, push or both; how are dead targets detected?
- Sharding by series on a ring with virtual nodes; replication and quorum?
- Compression; block size; WAL; compaction; object storage?
- Retention and rollups per tier (with min/max/sum/count and histogram buckets)?
- Query limits, splitting, caching, recording rules?
- Alert rules with `for`, grouping, dedupe, silences, inhibition; runs in several zones; dead man's switch?
- Multi-region: local alerting, global views?

## 18. Interview questions with answers
> **In one line:** short answers for the monitoring round.
>
> **Picture:** the whiteboard round.

1. **Why a special time-series database?** Append-only writes of tiny samples, queries by time range and labels, and very good compression; general databases waste space and write capacity.
2. **How does time-series compression work?** Delta-of-delta for timestamps and XOR of consecutive values, stored bit by bit; about 1–2 bytes per sample instead of 16.
3. **Pull or push?** Pull detects down targets and needs no target config; push suits short jobs, NAT and huge fleets; agents that scrape locally and push centrally combine both.
4. **How do you query by labels fast?** An inverted index from label pairs to sorted series ids; intersect for AND, subtract for `!=`.
5. **How do you shard?** By series hash on a ring with virtual nodes, 3 replicas, quorum writes, deduplication on read.
6. **What is cardinality and how do you control it?** The number of series; limit per tenant/metric at ingestion, drop id-like labels, alert on growth.
7. **How do you keep a year of data cheaply?** Rollups (min/max/sum/count, histogram buckets) and object storage; full resolution only for days.
8. **How do alerts avoid noise?** Symptom and burn-rate rules, `for` durations, grouping, inhibition and silences.
9. **How do you monitor the monitoring system?** A dead man's switch to an outside service, and alerting running in several zones.
10. **How do you make dashboards fast?** Recording rules, rollups chosen by step, query splitting and caching, and limits.
11. **What happens when an ingester dies?** Replicas keep serving; the WAL replays on restart; the ring moves its series.
12. **How would you handle many regions?** Collect and alert locally; replicate or federate for global queries.

## 19. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the weather office's incident log.

1. **After a deploy, ingesters ran out of memory.** A new label with request ids created millions of series; enforce cardinality limits and drop the label.
2. **30-day dashboards time out.** They read raw data; use 1-hour rollups and recording rules, split and cache the query.
3. **Adding two ingesters caused hours of high load.** `hash % N` moved most series; use a ring with virtual nodes.
4. **A weekly latency chart shows no spikes, but users saw them.** The rollup kept only averages; store max (and histograms).
5. **The whole region went down and nobody was paged.** Alerting ran in the same region; add a dead man's switch and alerting outside it.
6. **One page per pod during an outage, 200 pages.** No grouping; group by service and alert name.
7. **A batch job's metrics disappear when it ends.** Pull can't scrape short jobs; push them (via a gateway or agent).
8. **Storage costs doubled with the same series count.** Scrapes became jittery (timestamps no longer compress) or the scrape interval was halved; align scrapes, check the interval.

## 20. Practice tasks
> **In one line:** the 12-problem set is [day-28-practice-problems.md](day-28-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A (estimates), Part B (designs with model answers) and Part C (Java: delta-of-delta timestamp encoding sizes, XOR value encoding decisions, rollups with min/max/sum/count and gaps, alert states with a `for` duration, label matching with postings lists, block compaction and retention).

## 21. Quick revision
> **In one line:** the monitoring system on one card.
>
> **Picture:** the sticky note on the weather office's wall.

- Series = metric + labels; cardinality is the main cost; limit it at the door.
- Collect by pull or push (agents pushing); distributors hash series onto a ring of ingesters with 3 replicas.
- Head in memory with a WAL; 2-hour blocks; Gorilla-style compression (~1–2 bytes/sample); blocks to object storage.
- Inverted index from label pairs to series; rollups with min/max/sum/count for long ranges; recording rules and caching for dashboards.
- Alerts: rule → pending → firing with `for`; group, dedupe, silence, inhibit; dead man's switch; alert locally per region.
