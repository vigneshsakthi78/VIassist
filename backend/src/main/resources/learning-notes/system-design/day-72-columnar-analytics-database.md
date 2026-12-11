# System Design Day 72: A Columnar Analytics Database (an OLAP warehouse for product events in the style of ClickHouse, BigQuery, Redshift or Druid: 10 billion events a day, 237 TB compressed for 13 months; why a dashboard query reads 6 TB instead of 90 TB from columns; what encodings did to 1M synthetic events (4.0x smaller overall, the country column from 2 MB to 746 bytes once sorted, but the timestamp column 76% bigger); zone maps that cut a country filter from 128 granules to 7 and why the same sort made a one-day filter read 76; two-phase aggregation that sent 0.30% of the rows for GROUP BY country but 75.6% for GROUP BY user; HyperLogLog within about 2% (−0.34% to −2.28%) in 4 KB, merging exactly across nodes; rollups that make a query 416,667x cheaper; timed: the same query 27.53–28.85 ms on row objects, 6.84–7.93 ms on column arrays, 0.32–0.35 ms with sorting and zone maps)

**Goal:**
- Design an analytics database for append-heavy event data and ad-hoc aggregate queries: **columnar storage** with per-column **encodings**, tables **partitioned** by time and **sorted** by a chosen key, **zone maps** to skip data, **distributed scans** with **two-phase aggregation**, **approximate** distinct counts, **rollups** kept by materialized views, and **batched ingest** with background **merges**.
- Know the trade-offs: row vs column layout, which sort key, compression vs scan speed, exact vs approximate answers, raw data vs rollups, and freshness vs ingest efficiency.
- Ready for: "Design a data warehouse / analytics backend for a product", "Why are column stores fast for analytics?", "How do you choose the sort key?", "How do you count distinct users at scale?", "How do you make dashboards fast?", "How do updates and deletes work?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real warehouse was involved: event volumes, row sizes and scan rates are assumptions fed to arithmetic, and the data is synthetic (seeded, with Zipf-skewed countries, URLs and users). What I say about ClickHouse, BigQuery, Redshift, Druid, Parquet and their internals is as I know them.
- `OlapEstimates` and `ColumnSim` print the same output every run: the same md5 on 6 runs (`9675a8e1` and `23709968`), and the pasted outputs are a 7th.
- `ScanBench` times scans of 4,194,304 events held in memory; its times are ranges over 7 runs (6 before the build plus the one pasted). Its check that all three plans return the same sums, and the granule count, don't depend on timing.
- **What I changed after a run:** nothing in the programs. While writing, I checked every number quoted below against the outputs.
- **What the runs showed:**
  - **Sizing:** 10 billion events a day is 115,741 a second (347,222 at peak), 3.0 TB raw a day, 237 TB compressed for 395 days (711 TB with 3 replicas). A 30-day query over 4 of 60 columns reads 6 TB of column data instead of 90 TB of rows, and still needs 6,000 core-seconds, so 50 of them a minute would keep 5,000 cores busy. An hourly rollup makes it 416,667x smaller.
  - **Encodings:** the smallest encoding per column made 32,505,856 bytes into 8,130,487 (4.0x) in arrival order and 7,593,488 (4.3x) after sorting by (country, device, ts). Sorting shrank country to 746 bytes and device to 2,664 (run-length), but the timestamp column grew from 1,048,580 to 1,841,249 bytes.
  - **Zone maps:** in arrival order a country filter read all 128 granules and a one-day filter 5. Sorted by (country, ts), the country filter read 7 (1 for a rare country) but the one-day filter read 76.
  - **Distributed GROUP BY on 16 nodes:** pre-aggregating on each node sent 3,000 pairs instead of 983,651 rows for country (0.30%), 75 for device, but 743,075 of 983,019 (75.59%) for user_id.
  - **HyperLogLog:** 490,594 for 500,152 distinct users (−1.91%) with 4,096 one-byte registers; merging 16 nodes' sketches gave identical registers and the same estimate.
  - **Timed (4,194,304 events):** `WHERE country = 3 GROUP BY device` took 27.53–28.85 ms on row objects, 6.84–7.93 ms on column arrays, 0.32–0.35 ms on sorted columns with zone maps (21 of 512 granules); `SUM(revenue)` took 19.25–20.42 ms on row objects and 3.58–4.22 ms on a column array.
- It builds on Day 26 (ad-click aggregation), Day 28 (metrics monitoring), Day 48 (full-text search engine), Day 69 (batch processing) and Day 70 (stream processing), and backend Day 71 (bits and binary data) for the encodings.

---

## 1. The problem
> **In one line:** product teams want to ask any aggregate question about billions of events ("revenue by country and device, last 30 days") and get an answer in seconds, while new events keep arriving.
>
> **Picture:** a library of receipts where nobody ever reads a whole receipt: they only add up one line ("total") across millions of them, so the library stores each line of every receipt in its own drawer.

An OLTP database (Day 4) is built to read and change a few whole rows by key. Analytics is the opposite: read a few columns of a huge number of rows, never change them, and aggregate. A columnar analytics database stores each column separately and compressed, sorts the rows so filters can skip most of the data, and spreads scans across many machines. As I know them, ClickHouse, Druid, Pinot, Redshift, Snowflake and BigQuery are all built on these ideas, with different choices about storage (local disks vs object storage) and freshness.

## 2. Key definitions
> **In one line:** the vocabulary of column stores.
>
> **Picture:** the labels on the receipt drawers.

- **OLAP vs OLTP:** analytical scans and aggregates vs short transactions on rows.
- **Column store:** each column stored contiguously; a query reads only the columns it uses. **Row store:** each row stored contiguously.
- **Encoding:** a column-specific representation. **Dictionary** (values → small codes), **bit-packing** (codes in as few bits as needed), **run-length** (value, count), **delta** (differences between neighbours, as variable-length integers). A **general-purpose compressor** (LZ4, ZSTD; Deflate here) can run on top.
- **Partition:** a coarse split of a table, usually by day or month; dropped or skipped as a whole.
- **Sort key (ORDER BY key):** the order of rows inside each part. Decides compression and which filters can skip data.
- **Part / segment:** an immutable file set for a batch of rows; background **merges** combine small parts into bigger ones.
- **Granule:** a block of rows (8,192 here, ClickHouse's default as I know it) that is read or skipped as a unit. **Zone map / min-max index:** each column's min and max per granule.
- **Two-phase aggregation:** each node aggregates its own rows first, then partial results are shuffled by group key and merged.
- **HyperLogLog (HLL):** a fixed-size sketch for approximate distinct counts; sketches merge by taking the maximum of each register.
- **Rollup / materialized view:** a pre-aggregated table updated as data arrives.
- **Vectorized execution:** processing a column in batches with tight loops, as I know modern engines do.

## 3. Step 1: requirements
> **In one line:** append-heavy ingest, ad-hoc aggregate queries in seconds, cheap long retention, fresh data within a minute.
>
> **Picture:** the receipts keep coming while the accountants keep asking.

- **Functional:**
  - Ingest product events (time, user, country, device, URL, revenue and about 55 more columns) from a stream.
  - SQL queries: filters, GROUP BY, joins with small dimension tables, distinct counts, percentiles, time buckets.
  - Dashboards with fixed queries refreshed every minute; ad-hoc queries by analysts.
  - Deletes for privacy requests (delete one user's events) and occasional corrections.
- **Non-functional:**
  - 10 billion events a day, peaks of 3x; 13 months of retention.
  - Dashboard queries in under a second; ad-hoc queries over 30 days in under 10 s.
  - Data visible within about a minute of the event.
  - Cost: storage compressed, compute that can scale with query load.
- **Out of scope:** row-level transactions, frequent updates of single rows, and serving user-facing requests with strict latency (a key-value store or cache does that).

## 4. Step 2: estimates
> **In one line:** storage is manageable once compressed; scanning raw events for every dashboard is not, which is why rollups exist.
>
> **Picture:** counting how many drawers exist and how many an accountant must open per question.

```java
public class OlapEstimates {                                                    // sizing an analytics warehouse for product events; every input is an assumption
    public static void main(String[] a) {
        double perDay = 10e9, rowBytes = 300, columns = 60, days = 395, ratio = 5, peak = 3;   // 5x: a planning figure; ColumnSim measured 4.0-4.3x with light encodings alone
        double avg = perDay / 86400;
        System.out.println("Ingest:");
        System.out.printf("  %,.0f events/s on average, %,.0f at a 3x peak; %,.0f MB/s raw at peak, %,.0f MB/s compressed%n", avg, avg * peak, avg * peak * rowBytes / 1e6, avg * peak * rowBytes / ratio / 1e6);
        System.out.printf("  inserted in batches of 100,000 rows: %.1f new parts a second at peak, %,.0f a day, so background merges must keep up%n", avg * peak / 1e5, perDay / 1e5);
        double rawDay = perDay * rowBytes;
        System.out.println("Storage:");
        System.out.printf("  %.1f TB raw a day, %.2f TB compressed; %d days: %,.0f TB compressed, %,.0f TB with 3 replicas (raw would be %,.0f TB)%n", rawDay / 1e12, rawDay / ratio / 1e12, (int) days, rawDay / ratio * days / 1e12, 3 * rawDay / ratio * days / 1e12, rawDay * days / 1e12);
        System.out.println("One dashboard query: 4 of the 60 columns (20 bytes a row), last 30 days, GROUP BY country:");
        double rows = 30 * perDay, rowStore = rows * rowBytes, colRaw = rows * 20, colDisk = colRaw / ratio;
        System.out.printf("  a row store reads whole rows: %,.0f TB; a column store reads %,.0f TB of those columns, %,.1f TB from disk compressed%n", rowStore / 1e12, colRaw / 1e12, colDisk / 1e12);
        double coreRate = 1e9, nodeCores = 32, nodeDisk = 2e9;                  // 1 GB/s of uncompressed column data per core; 2 GB/s of disk per node
        double coreSec = colRaw / coreRate;
        System.out.printf("  CPU: %,.0f core-seconds; for a 10 s answer: %,.0f cores = %,.0f nodes of 32 cores%n", coreSec, coreSec / 10, Math.ceil(coreSec / 10 / nodeCores));
        System.out.printf("  disk: %,.1f TB in 10 s needs %,.0f nodes at 2 GB/s each, unless the columns are cached in memory%n", colDisk / 1e12, Math.ceil(colDisk / 10 / nodeDisk));
        double qpm = 50;
        System.out.printf("  50 such queries a minute: %,.0f cores busy all the time%n", qpm / 60 * coreSec);
        double rollupRows = 30 * 24 * 200 * 5;
        System.out.println("The same query on an hourly rollup by (country, device), kept up to date by a materialized view:");
        System.out.printf("  %,.0f rows instead of %,.0f (%,.0fx fewer): %.4f core-seconds%n", rollupRows, rows, rows / rollupRows, rollupRows * 20 / coreRate);
        System.out.println("COUNT(DISTINCT user) over 30 days with HyperLogLog sketches per (hour, country):");
        System.out.printf("  %,.0f sketches of 4 KB = %,.0f MB, merged at query time; an exact distinct set of 500 M user ids at 8 B each is %,.0f GB%n", 30 * 24 * 200.0, 30 * 24 * 200 * 4096 / 1e6, 500e6 * 8 / 1e9);
    }
}
```

Real output (JDK 21):

```text
Ingest:
  115,741 events/s on average, 347,222 at a 3x peak; 104 MB/s raw at peak, 21 MB/s compressed
  inserted in batches of 100,000 rows: 3.5 new parts a second at peak, 100,000 a day, so background merges must keep up
Storage:
  3.0 TB raw a day, 0.60 TB compressed; 395 days: 237 TB compressed, 711 TB with 3 replicas (raw would be 1,185 TB)
One dashboard query: 4 of the 60 columns (20 bytes a row), last 30 days, GROUP BY country:
  a row store reads whole rows: 90 TB; a column store reads 6 TB of those columns, 1.2 TB from disk compressed
  CPU: 6,000 core-seconds; for a 10 s answer: 600 cores = 19 nodes of 32 cores
  disk: 1.2 TB in 10 s needs 60 nodes at 2 GB/s each, unless the columns are cached in memory
  50 such queries a minute: 5,000 cores busy all the time
The same query on an hourly rollup by (country, device), kept up to date by a materialized view:
  720,000 rows instead of 300,000,000,000 (416,667x fewer): 0.0144 core-seconds
COUNT(DISTINCT user) over 30 days with HyperLogLog sketches per (hour, country):
  144,000 sketches of 4 KB = 590 MB, merged at query time; an exact distinct set of 500 M user ids at 8 B each is 4 GB
```

- **Ingest:** 347,222 events a second at peak is only 104 MB/s raw, but inserting row by row would create too many small parts; batching to 100,000 rows still makes 3.5 parts a second, and background merges must keep up (section 12).
- **Storage:** 237 TB compressed for 13 months; 711 TB with 3 replicas, or a single copy in object storage with local caches (section 7). Raw, it would be 1,185 TB before replicas.
- **One ad-hoc query:** reading 4 of 60 columns cuts 90 TB to 6 TB, and compression to 1.2 TB from disk. That still takes 6,000 core-seconds of decoding and aggregating at an assumed 1 GB/s per core: 19 nodes of 32 cores for 10 s, and disk bandwidth alone would want 60 nodes unless the hot columns are cached.
- **Dashboards:** 50 such queries a minute would keep 5,000 cores busy. An hourly rollup by (country, device) has 720,000 rows for 30 days instead of 300 billion: dashboards must read rollups, and ad-hoc queries read raw data.
- **Distinct users:** 144,000 HLL sketches of 4 KB (590 MB) answer "distinct users per country per hour, any range" by merging; an exact set of 500 M ids is 4 GB per query and can't be pre-aggregated, because distinct counts don't add up.

## 5. Step 3: the API
> **In one line:** SQL for queries; a batched insert API (or a stream consumer) for ingest.
>
> **Picture:** one window for depositing receipts in bundles, one for asking questions.

```text
-- table definition (ClickHouse-like syntax, as I know it)
CREATE TABLE events (
  ts DateTime, user_id UInt64, country LowCardinality(String), device LowCardinality(String),
  url_id UInt32, revenue_cents UInt64, ...
) ENGINE = MergeTree
PARTITION BY toYYYYMMDD(ts)
ORDER BY (country, device, ts);

-- ingest: batches of 10k-1M rows per insert, from a Kafka consumer
INSERT INTO events FORMAT RowBinary <batch>

-- a dashboard query, served from the rollup
SELECT country, device, sum(revenue_cents), uniqMerge(users_hll)
FROM events_hourly WHERE hour >= now() - INTERVAL 30 DAY GROUP BY country, device;

-- privacy delete: an asynchronous mutation
ALTER TABLE events DELETE WHERE user_id = 123;   -- rewrites the affected parts in the background
```

- **Errors and limits:** per-query memory and time limits, a maximum number of concurrent queries per user, and back-pressure on inserts when merges fall behind ("too many parts", as ClickHouse calls it).

## 6. Step 4: the data model
> **In one line:** one wide, denormalised fact table partitioned by day and sorted by the columns most queries filter on, plus small dimension tables and rollups.
>
> **Picture:** one drawer per receipt line, in boxes by day, each box's receipts sorted by country.

- **Fact table `events`:** about 60 columns, append-only. Low-cardinality strings (country, device) stored dictionary-encoded.
- **Partitioning:** by day. Retention drops whole partitions; queries on a date range skip other days without reading anything.
- **Sort key:** `(country, device, ts)` if most queries filter by country; `(ts)` first if most filter by short time ranges. Section 9 measures the trade-off.
- **Parts:** each insert writes a part per partition: one file per column (values plus per-granule marks), a primary index of the sort key's first row per granule, and min-max indexes.
- **Dimension tables:** `urls(url_id, path, team)` and `countries` are small and replicated to every node for local joins.
- **Rollups:** `events_hourly(hour, country, device, revenue sum, event count, users HLL)`, filled by a materialized view at insert time.

## 7. Step 5: the high-level design
> **In one line:** a stream feeds batch writers that create immutable column parts; a coordinator fans queries out to workers that scan their shards and send partial aggregates back.
>
> **Picture:** clerks bundling receipts into sorted boxes, and a head accountant who splits each question among assistants and adds up their subtotals.

```text
  apps ──▶ Kafka (events, partitioned) ──▶ ingest workers (batch 100k rows / 1 s, sort, encode)
                                              │ write immutable parts
                                              ▼
         ┌───────────────────── shard 1..S (each with replicas) ─────────────────────┐
         │  parts per day partition: column files + marks + min-max indexes          │
         │  background merges (small parts → big ones), TTL drops old partitions     │
         └────────────────────────────────────────────────────────────────────────────┘
                  ▲ scan its own parts, partial aggregates                 │
  client SQL ──▶ coordinator (parse, plan, prune partitions) ─fan out─▶ workers ──▶ merge partials ──▶ result
                  catalog/metadata (tables, parts, shard map) in a consensus store (Day 38)
  materialized views: at insert time, rows also aggregated into events_hourly
```

- **Sharding:** by a hash of `user_id` (so per-user queries and deletes touch one shard) or randomly; every query that isn't per-user goes to all shards anyway.
- **Storage choice:** local NVMe with replicas (ClickHouse, Druid historicals, as I know them) is fastest; separating storage (parts in object storage, Day 61) from compute (stateless workers with local caches) lets compute scale with query load, as I know Snowflake and BigQuery do.
- **Freshness:** batches every second or so make events queryable within seconds of reaching the ingest workers; the stream is the buffer.

## 8. Deep dive: encodings and the sort key
> **In one line:** each column gets the encoding that suits its values, and sorting the rows makes the sort-key columns nearly free while costing other columns.
>
> **Picture:** a drawer of receipts' "country" lines, sorted, reduced to "IN × 48,419".

```java
import java.util.*;
import java.util.zip.Deflater;

public class ColumnSim {                                                        // 1M synthetic events: column encodings, sort order, zone maps, two-phase aggregation, HyperLogLog
    static final int N = 1 << 20, GRANULE = 8192, NODES = 16;
    static long[] ts, user, revenue; static int[] country, device, url;          // one array per column
    static int[] zipf(Random r, int n, double s, int count) {                   // count samples of ranks 0..n-1 with P(rank k) ~ 1/(k+1)^s
        double[] cdf = new double[n]; double sum = 0; for (int k = 0; k < n; k++) { sum += 1 / Math.pow(k + 1, s); cdf[k] = sum; }
        int[] out = new int[count]; for (int i = 0; i < count; i++) { int k = Arrays.binarySearch(cdf, r.nextDouble() * sum); out[i] = k >= 0 ? k : -k - 1; } return out;
    }
    static void generate() {
        Random r = new Random(72); ts = new long[N]; user = new long[N]; revenue = new long[N];
        country = zipf(r, 200, 1.1, N); device = zipf(r, 5, 1.5, N); url = zipf(r, 100_000, 1.0, N); int[] u = zipf(r, 2_000_000, 0.8, N);
        long t0 = 1_780_000_000L;                                               // 30 days of events in arrival order, each up to 5 s late
        for (int i = 0; i < N; i++) { ts[i] = t0 + (long) i * 30 * 86400 / N + r.nextInt(5); user[i] = 1_000_000_000L + u[i] * 7919L % 2_000_000; revenue[i] = r.nextInt(20) == 0 ? 99 + r.nextInt(5000) : 0; }
    }
    static void sortBy(Comparator<Integer> c) {                                 // reorder every column by the same permutation
        Integer[] idx = new Integer[N]; for (int i = 0; i < N; i++) idx[i] = i; Arrays.sort(idx, c);
        long[][] L = { ts, user, revenue }; int[][] I = { country, device, url };
        for (int k = 0; k < 3; k++) { long[] a = L[k], b = new long[N]; for (int i = 0; i < N; i++) b[i] = a[idx[i]]; System.arraycopy(b, 0, a, 0, N); }
        for (int k = 0; k < 3; k++) { int[] a = I[k], b = new int[N]; for (int i = 0; i < N; i++) b[i] = a[idx[i]]; System.arraycopy(b, 0, a, 0, N); }
    }
    static int varint(long v) { int n = 1; while ((v >>>= 7) != 0) n++; return n; }
    static long zigzag(long v) { return (v << 1) ^ (v >> 63); }
    static long dictBits(long[] v) {                                            // dictionary + bit-packing: each value becomes a code of ceil(log2(distinct)) bits
        Map<Long, Integer> d = new HashMap<>(); for (long x : v) d.putIfAbsent(x, d.size());
        int bits = Math.max(1, 64 - Long.numberOfLeadingZeros(d.size() - 1)); return (long) N * bits / 8 + (long) d.size() * 8;
    }
    static long rle(long[] v) {                                                 // run-length: (value, run length) pairs, both as varints
        long b = 0; for (int i = 0; i < N; ) { int j = i; while (j < N && v[j] == v[i]) j++; b += varint(zigzag(v[i])) + varint(j - i); i = j; } return b;
    }
    static long delta(long[] v) { long b = varint(zigzag(v[0])); for (int i = 1; i < N; i++) b += varint(zigzag(v[i] - v[i - 1])); return b; }
    static long deflate(long[] v, int width) {                                  // a general-purpose compressor over the plain bytes
        byte[] raw = new byte[N * width]; for (int i = 0; i < N; i++) for (int k = 0; k < width; k++) raw[i * width + k] = (byte) (v[i] >>> (8 * k));
        Deflater d = new Deflater(6); d.setInput(raw); d.finish(); byte[] buf = new byte[1 << 16]; long n = 0; while (!d.finished()) n += d.deflate(buf); d.end(); return n;
    }
    static long[] L(int[] a) { long[] b = new long[a.length]; for (int i = 0; i < a.length; i++) b[i] = a[i]; return b; }
    static long encodings(String title) {
        System.out.println(title);
        System.out.println("  column    | plain      | deflate    | dictionary | run-length | delta      | smallest");
        String[] names = { "ts", "country", "device", "user_id", "revenue", "url_id" }; long[][] cols = { ts, L(country), L(device), user, revenue, L(url) }; int[] width = { 8, 2, 1, 8, 8, 4 };
        long plain = 0, best = 0;
        for (int c = 0; c < 6; c++) {
            long p = (long) N * width[c], z = deflate(cols[c], width[c]), di = dictBits(cols[c]), r = rle(cols[c]), de = delta(cols[c]); long b = Math.min(Math.min(p, z), Math.min(di, Math.min(r, de)));
            String which = b == p ? "plain" : b == z ? "deflate" : b == di ? "dictionary" : b == r ? "run-length" : "delta";
            System.out.printf("  %-9s | %,10d | %,10d | %,10d | %,10d | %,10d | %,10d (%s)%n", names[c], p, z, di, r, de, b, which); plain += p; best += b;
        }
        System.out.printf("  total     | %,10d plain bytes, %,d with the smallest encoding per column: %.1fx smaller%n", plain, best, (double) plain / best);
        return best;
    }
    static void zoneMaps(String order, int hot, long dayStart) {                // per granule of 8,192 rows: min and max of country and ts; skip granules that can't match
        int g = N / GRANULE, a = 0, b = 0, both = 0; long matchA = 0, matchB = 0, matchBoth = 0;
        for (int k = 0; k < g; k++) {
            int cmin = Integer.MAX_VALUE, cmax = -1; long tmin = Long.MAX_VALUE, tmax = Long.MIN_VALUE;
            for (int i = k * GRANULE; i < (k + 1) * GRANULE; i++) {
                cmin = Math.min(cmin, country[i]); cmax = Math.max(cmax, country[i]); tmin = Math.min(tmin, ts[i]); tmax = Math.max(tmax, ts[i]);
                boolean inC = country[i] == hot, inT = ts[i] >= dayStart && ts[i] < dayStart + 86400; matchA += inC ? 1 : 0; matchB += inT ? 1 : 0; matchBoth += inC && inT ? 1 : 0;
            }
            boolean mayC = cmin <= hot && hot <= cmax, mayT = tmax >= dayStart && tmin < dayStart + 86400;
            a += mayC ? 1 : 0; b += mayT ? 1 : 0; both += mayC && mayT ? 1 : 0;
        }
        System.out.printf("  %-26s | country = %d: %3d of %d granules (%,d rows match) | one day: %3d (%,d) | both: %3d (%,d)%n", order, hot, a, g, matchA, b, matchB, both, matchBoth);
    }
    static long splitmix(long x) { x += 0x9E3779B97F4A7C15L; x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L; x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL; return x ^ (x >>> 31); }
    static double hll(byte[] reg) {                                             // HyperLogLog estimate, with linear counting for small counts
        int m = reg.length; double sum = 0; int zeros = 0; for (byte b : reg) { sum += Math.pow(2, -b); if (b == 0) zeros++; }
        double e = 0.7213 / (1 + 1.079 / m) * m * m / sum; return e <= 2.5 * m && zeros > 0 ? m * Math.log((double) m / zeros) : e;
    }
    static void add(byte[] reg, long v) { long h = splitmix(v); int idx = (int) (h >>> (64 - 12)); int rank = Long.numberOfLeadingZeros(h << 12 | 1L << 11) + 1; reg[idx] = (byte) Math.max(reg[idx], rank); }

    public static void main(String[] a) {
        generate();
        System.out.printf("%,d events over 30 days: 200 countries, 5 devices, %,d distinct users, 100,000 URLs, 5%% with revenue%n", N, Arrays.stream(user).distinct().count());
        long arrival = encodings("1. bytes per column in arrival order (time order, a few seconds of jitter):");
        sortBy(Comparator.<Integer>comparingInt(i -> country[i]).thenComparingInt(i -> device[i]).thenComparingLong(i -> ts[i]));
        long sorted = encodings("   the same rows sorted by (country, device, ts):");
        System.out.printf("   sorting changed the encoded total from %,d to %,d bytes%n", arrival, sorted);
        generate(); long day = 1_780_000_000L + 10 * 86400;
        System.out.println("2. zone maps: granules read (of 128) for three filters");
        zoneMaps("arrival order", 3, day);
        sortBy(Comparator.<Integer>comparingInt(i -> country[i]).thenComparingLong(i -> ts[i])); zoneMaps("sorted by (country, ts)", 3, day);
        zoneMaps("  ...rare country 150", 150, day);
        generate();
        System.out.println("3. GROUP BY on 16 nodes (rows spread round-robin): key-value pairs sent over the network");
        for (String key : new String[] { "country", "device", "user_id" }) {
            long rows = 0; List<Set<Long>> partial = new ArrayList<>(); for (int n = 0; n < NODES; n++) partial.add(new HashSet<>());
            for (int i = 0; i < N; i++) { long k = key.equals("country") ? country[i] : key.equals("device") ? device[i] : user[i]; int node = i % NODES, owner = (int) Math.floorMod(splitmix(k), (long) NODES); if (owner != node) rows++; partial.get(node).add(k); }
            long pairs = 0; for (int n = 0; n < NODES; n++) for (long k : partial.get(n)) if ((int) Math.floorMod(splitmix(k), (long) NODES) != n) pairs++;
            System.out.printf("  GROUP BY %-8s | every row: %,9d | pre-aggregated per node first: %,9d (%.2f%% of the rows)%n", key, rows, pairs, 100.0 * pairs / rows);
        }
        System.out.println("4. COUNT(DISTINCT user_id): exact vs HyperLogLog with 4,096 registers (4 KB)");
        byte[] all = new byte[4096]; byte[][] node = new byte[NODES][4096]; Set<Long> exact = new HashSet<>();
        for (int i = 0; i < N; i++) { add(all, user[i]); add(node[i % NODES], user[i]); exact.add(user[i]); }
        byte[] merged = new byte[4096]; for (byte[] r : node) for (int k = 0; k < 4096; k++) merged[k] = (byte) Math.max(merged[k], r[k]);
        double est = hll(all);
        System.out.printf("  exact %,d | HLL %,.0f (error %+.2f%%) | merged from 16 nodes: %,.0f, identical registers: %b%n", exact.size(), est, 100 * (est - exact.size()) / exact.size(), hll(merged), Arrays.equals(all, merged));
        for (int days : new int[] { 1, 7 }) {
            byte[] r = new byte[4096]; Set<Long> e = new HashSet<>(); for (int i = 0; i < N * days / 30; i++) { add(r, user[i]); e.add(user[i]); }
            double x = hll(r); System.out.printf("  first %d day(s): exact %,d | HLL %,.0f (error %+.2f%%)%n", days, e.size(), x, 100 * (x - e.size()) / e.size());
        }
    }
}
```

Real output (JDK 21):

```text
1,048,576 events over 30 days: 200 countries, 5 devices, 500,152 distinct users, 100,000 URLs, 5% with revenue
1. bytes per column in arrival order (time order, a few seconds of jitter):
  column    | plain      | deflate    | dictionary | run-length | delta      | smallest
  ts        |  8,388,608 |  1,518,588 | 10,142,184 |  5,651,952 |  1,048,580 |  1,048,580 (delta)
  country   |  2,097,152 |  1,007,207 |  1,050,176 |  2,115,346 |  1,289,072 |  1,007,207 (deflate)
  device    |  1,048,576 |    301,357 |    393,256 |  1,293,664 |  1,048,576 |    301,357 (deflate)
  user_id   |  8,388,608 |  3,561,647 |  6,491,584 |  6,289,530 |  3,395,734 |  3,395,734 (delta)
  revenue   |  8,388,608 |    229,924 |  1,743,936 |    258,163 |  1,151,221 |    229,924 (deflate)
  url_id    |  4,194,304 |  2,147,685 |  2,883,008 |  2,927,631 |  2,279,376 |  2,147,685 (deflate)
  total     | 32,505,856 plain bytes, 8,130,487 with the smallest encoding per column: 4.0x smaller
   the same rows sorted by (country, device, ts):
  column    | plain      | deflate    | dictionary | run-length | delta      | smallest
  ts        |  8,388,608 |  2,573,875 | 10,142,184 |  6,274,470 |  1,841,249 |  1,841,249 (delta)
  country   |  2,097,152 |      2,578 |  1,050,176 |        746 |  1,048,576 |        746 (run-length)
  device    |  1,048,576 |      3,874 |    393,256 |      2,664 |  1,048,576 |      2,664 (run-length)
  user_id   |  8,388,608 |  3,559,874 |  6,491,584 |  6,289,350 |  3,394,367 |  3,394,367 (delta)
  revenue   |  8,388,608 |    229,919 |  1,743,936 |    257,843 |  1,151,058 |    229,919 (deflate)
  url_id    |  4,194,304 |  2,124,543 |  2,883,008 |  2,918,398 |  2,258,380 |  2,124,543 (deflate)
  total     | 32,505,856 plain bytes, 7,593,488 with the smallest encoding per column: 4.3x smaller
   sorting changed the encoded total from 8,130,487 to 7,593,488 bytes
2. zone maps: granules read (of 128) for three filters
  arrival order              | country = 3: 128 of 128 granules (48,419 rows match) | one day:   5 (34,953) | both:   5 (1,625)
  sorted by (country, ts)    | country = 3:   7 of 128 granules (48,419 rows match) | one day:  76 (34,953) | both:   4 (1,625)
    ...rare country 150      | country = 150:   1 of 128 granules (896 rows match) | one day:  76 (34,953) | both:   1 (22)
3. GROUP BY on 16 nodes (rows spread round-robin): key-value pairs sent over the network
  GROUP BY country  | every row:   983,651 | pre-aggregated per node first:     3,000 (0.30% of the rows)
  GROUP BY device   | every row:   983,394 | pre-aggregated per node first:        75 (0.01% of the rows)
  GROUP BY user_id  | every row:   983,019 | pre-aggregated per node first:   743,075 (75.59% of the rows)
4. COUNT(DISTINCT user_id): exact vs HyperLogLog with 4,096 registers (4 KB)
  exact 500,152 | HLL 490,594 (error -1.91%) | merged from 16 nodes: 490,594, identical registers: true
  first 1 day(s): exact 28,039 | HLL 27,944 (error -0.34%)
  first 7 day(s): exact 157,239 | HLL 153,657 (error -2.28%)
```

- **Part 1, arrival order:**
  - Plain storage is 32,505,856 bytes for 1,048,576 rows. With the smallest encoding per column it's 8,130,487: **4.0x smaller** with light encodings only.
  - **Timestamps:** delta encoding gave about 1 byte per value (1,048,580 bytes vs 8,388,608 plain). Neighbouring events are seconds apart.
  - **revenue:** 95% zeros, so Deflate made it 36x smaller (229,924 bytes); run-length was close behind.
  - **Dictionary** won only where values repeat: a dictionary of timestamps (10,142,184 bytes) was bigger than plain.
  - **user_id** barely compressed (3,395,734 bytes at best): 500,152 distinct, randomly ordered ids carry real information.
- **Part 1, sorted by (country, device, ts):**
  - country fell from 1,007,207 bytes (Deflate, arrival order) to **746 bytes** (run-length): 200 runs. device fell to 2,664 bytes.
  - But **ts grew from 1,048,580 to 1,841,249** bytes: within each (country, device) run timestamps still increase, but jump back at every new run, and the gaps are bigger. The total improved only from 4.0x to 4.3x, because user_id and url_id dominate and don't care about the order.
  - **Lesson:** the sort key mostly matters for **skipping** (section 9) and for the columns in the key; it rarely transforms total storage.
- **As I know it,** production engines combine these: dictionary or delta first, then LZ4 or ZSTD per block, and choose per column (Parquet and ClickHouse codecs both allow this).

## 9. Deep dive: zone maps and pruning
> **In one line:** a min and max per granule lets a scan skip blocks that can't match, but only for filters on columns the data is sorted or clustered by.
>
> **Picture:** box labels that say "countries 3–3": the accountant looking for country 3 opens only those boxes.

- **Arrival order (≈ time order):** a one-day filter read 5 of 128 granules (34,953 matching rows), because time is clustered. A country filter read all 128: every granule contains country 3.
- **Sorted by (country, ts):** country 3 read 7 granules; the rare country 150 read 1 (896 rows). But the one-day filter now read 76: each country's run spans all 30 days, so most granules cover the day.
- **Both filters together** read 4 granules sorted (5 in arrival order), and 1 for the rare country.
- **Choosing the key:** put first the column most queries filter on with equality and that has modest cardinality (country, tenant), then time. Day partitions still prune time ranges coarsely, so `(country, ts)` inside a daily partition gets most of both. As I know it, ClickHouse also offers **data-skipping indexes** (bloom filters, sets) for other columns, and Druid and BigQuery cluster by time first.
- **Late materialization:** read the filter column first, build a list of matching positions, then read the other columns only for those granules (section 11 times the effect).

## 10. Deep dive: distributed aggregation and approximate answers
> **In one line:** aggregate where the data is, ship only partials; for distinct counts, ship sketches.
>
> **Picture:** each assistant hands the head accountant one subtotal per country instead of every receipt.

- **Two-phase aggregation:** with rows spread over 16 nodes, shipping every row to the node that owns its group sent about 983,000 of 1,048,576 rows (15/16 of them). Aggregating on each node first sent **3,000 pairs for country** (16 nodes × at most 200 groups, minus local ones) and 75 for device.
- **High-cardinality keys:** for `GROUP BY user_id`, pre-aggregation still sent 743,075 pairs (75.59% of the rows): most users appear on one node only. Engines detect this and skip local pre-aggregation, or spill to disk, as I know it.
- **HyperLogLog:** 4,096 one-byte registers estimated 500,152 users as 490,594 (−1.91%). As I know it, the standard error is about 1.04/√m = 1.6% for m = 4,096, so −1.91% is about 1.2 standard errors. For one day it was −0.34%, for 7 days −2.28%.
- **Merging:** the sketch merged from 16 nodes' registers was identical to the sketch built over all data, so distinct counts can be pre-aggregated per hour and per country and combined for any range: that's the rollup's `users_hll` column.
- **Other approximations** (as I know them): t-digest or KLL sketches for percentiles, sampling for exploratory queries, top-k sketches. Exact answers stay available for billing and finance.

## 11. Deep dive: scanning, timed
> **In one line:** column arrays scan several times faster than row objects, and skipping beats any scan.
>
> **Picture:** the accountant timed with whole receipts, with only the needed drawers, and with labelled boxes.

```java
import java.util.*;

public class ScanBench {                                                        // the same queries on row objects, on column arrays, and on sorted columns with zone maps
    record Event(long ts, int country, int device, long user, long revenue, int url) {}
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    public static void main(String[] a) {
        int n = 4 << 20, G = 8192; Random r = new Random(72);
        Event[] rows = new Event[n]; int[] country = new int[n], device = new int[n]; long[] revenue = new long[n];
        for (int i = 0; i < n; i++) {
            int c = (int) Math.min(199, Math.abs(r.nextGaussian()) * 20); int d = r.nextInt(5); long rev = r.nextInt(20) == 0 ? 99 + r.nextInt(5000) : 0;
            rows[i] = new Event(1_780_000_000L + i, c, d, r.nextInt(2_000_000), rev, r.nextInt(100_000)); country[i] = c; device[i] = d; revenue[i] = rev;
        }
        Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = i;                 // a sorted copy (by country) with min/max per granule
        Arrays.sort(idx, Comparator.comparingInt(i -> country[i]));
        int[] sc = new int[n], sd = new int[n]; long[] sr = new long[n]; for (int i = 0; i < n; i++) { sc[i] = country[idx[i]]; sd[i] = device[idx[i]]; sr[i] = revenue[idx[i]]; }
        int g = n / G; int[] gmin = new int[g], gmax = new int[g]; for (int k = 0; k < g; k++) { gmin[k] = sc[k * G]; gmax[k] = sc[(k + 1) * G - 1]; }
        int want = 3; String[] names = { "row objects, WHERE country = 3 GROUP BY device", "column arrays, same query", "sorted columns + zone maps, same query", "row objects, SUM(revenue) of all rows", "column array, SUM(revenue) of all rows" };
        double[] res = new double[5]; long check = 0; int read = 0;
        for (int round = 0; round < 2; round++) {
            double[][] t = new double[5][5];
            for (int rep = 0; rep < 5; rep++) {
                long[] s0 = new long[5], s1 = new long[5], s2 = new long[5]; long t0, x3 = 0, x4 = 0;
                t0 = System.nanoTime(); for (Event e : rows) if (e.country() == want) s0[e.device()] += e.revenue(); t[0][rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); for (int i = 0; i < n; i++) if (country[i] == want) s1[device[i]] += revenue[i]; t[1][rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); read = 0;
                for (int k = 0; k < g; k++) { if (gmin[k] > want || gmax[k] < want) continue; read++; for (int i = k * G; i < (k + 1) * G; i++) if (sc[i] == want) s2[sd[i]] += sr[i]; }
                t[2][rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); for (Event e : rows) x3 += e.revenue(); t[3][rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); for (int i = 0; i < n; i++) x4 += revenue[i]; t[4][rep] = (System.nanoTime() - t0) / 1e6;
                if (!Arrays.equals(s0, s1) || !Arrays.equals(s1, s2) || x3 != x4) throw new AssertionError(); check = Arrays.stream(s0).sum();
            }
            for (int i = 0; i < 5; i++) res[i] = median(t[i]);
        }
        System.out.printf("%,d events, median of 5, second round; revenue for country 3: %,d (the same from all three)%n", n, check);
        for (int i = 0; i < 5; i++) System.out.printf("  %-48s | %7.2f ms%n", names[i], res[i]);
        System.out.printf("  the zone maps let the sorted scan read %d of %d granules%n", read, g);
    }
}
```

Real output (JDK 21):

```text
4,194,304 events, median of 5, second round; revenue for country 3: 21,326,511 (the same from all three)
  row objects, WHERE country = 3 GROUP BY device   |   28.21 ms
  column arrays, same query                        |    7.93 ms
  sorted columns + zone maps, same query           |    0.32 ms
  row objects, SUM(revenue) of all rows            |   20.09 ms
  column array, SUM(revenue) of all rows           |    4.21 ms
  the zone maps let the sorted scan read 21 of 512 granules
```

- **Row objects vs column arrays:** the filtered GROUP BY took 27.53–28.85 ms on `record` objects and 6.84–7.93 ms on three primitive arrays; the plain sum 19.25–20.42 ms vs 3.58–4.22 ms. A column scan reads 4 or 8 bytes per value, contiguously, while each row object drags its whole object (header, six fields) through the cache and must be reached through a reference.
- **Sorted + zone maps:** 0.32–0.35 ms, reading 21 of 512 granules. No scan speed-up competes with not reading data.
- **What this doesn't measure:** decompression (real columns are encoded, and decoding is often the main cost), disk or network reads, SIMD vectorization, and concurrency across queries.

## 12. Ingest, merges, updates and deletes
> **In one line:** data arrives in immutable parts that merge in the background; changes are rewrites or tombstones, never in-place edits.
>
> **Picture:** new bundles are boxed separately and the clerks combine small boxes into big ones overnight.

- **Batching:** each insert sorts its batch by the sort key and writes a new part. Small inserts mean many tiny parts, slow queries (one scan per part) and merge storms; batch to at least about a second or 100k rows (section 4: 3.5 parts a second at peak).
- **Merges:** an LSM-like process (backend Day 64, HLD Day 24) merges sorted parts into bigger sorted parts. They must keep up with ingest, or the engine throttles inserts.
- **Deletes and updates:** a mutation rewrites the affected parts without the deleted rows (expensive, asynchronous), or a delete mask/tombstone hides rows until the next merge. For privacy deletes, sharding by user keeps the rewrite to one shard; deadlines are met by batching deletes daily.
- **Deduplication:** at-least-once ingest (Day 6) creates duplicates; use an insert deduplication token per batch, or a "replacing" table that keeps one row per event id at merge time, as I know ClickHouse offers.
- **Late events:** go into older day partitions as new small parts; rollups must update those hours too.

## 13. Failures and changes
> **In one line:** replicas or object storage protect the data; the stream lets ingest replay; queries retry on other replicas.
>
> **Picture:** spare copies of every box, and the receipt pile kept until boxes are safe.

- **A worker dies:** its shard's replica serves queries; with object storage, another worker loads its parts from the cache-miss path.
- **Ingest worker dies:** it commits Kafka offsets only after the part is durable, so it replays the batch; the deduplication token stops doubles.
- **A merge or mutation dies halfway:** parts are immutable and the new part is switched in atomically in the catalog, so the old parts stay valid until then.
- **Schema change:** adding a column is cheap (old parts return a default); changing a type rewrites parts in the background.
- **A runaway query:** memory and time limits per query, and separate pools for dashboards and ad-hoc work.
- **Resharding:** with object storage, reassign parts to workers; with local disks, copy parts to new shards and switch the shard map.

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces behind the experiments.
>
> **Picture:** the accountant's desk.

| API | What it does | Notes |
|---|---|---|
| primitive arrays (`long[]`, `int[]`) | one array per column | contiguous, no per-value header |
| `record Event(...)` | the row-store layout | one object per row |
| `java.util.zip.Deflater` | Deflate compression | a stand-in for LZ4/ZSTD; same level and input give the same size |
| `Arrays.sort(Integer[], Comparator)` | sorts row indexes by the sort key | stable, so ties keep arrival order |
| `HashMap`, `HashSet` | dictionaries, partial aggregates, exact distinct counts | |
| `Long.numberOfLeadingZeros` | bit widths and HLL ranks | |
| `Math.floorMod` | the owner node of a group key | never negative |

## 15. Common mistakes
> **In one line:** treating an analytics database like an OLTP one, or a sort key like an afterthought.
>
> **Picture:** the receipts library run like a bank counter.

1. **Row-by-row inserts:** thousands of tiny parts and merges that never catch up.
2. **Sort key chosen without the queries:** time first when every query filters by tenant, or the reverse (a one-day filter read 76 of 128 granules under the wrong key).
3. **Dashboards on raw events:** 6,000 core-seconds per query instead of a rollup.
4. **Exact distinct counts everywhere,** which can't be pre-aggregated.
5. **Updates and deletes as if rows were mutable:** each one rewrites parts.
6. **Normalised schemas with big joins** on every query, instead of a wide table and small dimensions.
7. **SELECT \*** on a column store: reads every column.
8. **High-cardinality GROUP BY without limits:** memory blow-ups; pre-aggregation doesn't help (75.6% of rows still shuffled).
9. **No per-query limits:** one ad-hoc query starves every dashboard.

## 16. Every-corner checklist
> **In one line:** the questions to answer before shipping.
>
> **Picture:** the head accountant's list.

- [ ] Partition key (day/month) and retention by dropping partitions.
- [ ] Sort key matched to the most common filters; data-skipping indexes for the rest.
- [ ] Encodings per column; low-cardinality strings dictionary-encoded.
- [ ] Insert batch size and a merge budget; back-pressure when parts pile up.
- [ ] Rollups for every dashboard, with late data handled.
- [ ] Sketch columns for distinct counts and percentiles.
- [ ] Deduplication of at-least-once ingest.
- [ ] Privacy deletes: how, and by when.
- [ ] Query limits and workload isolation.
- [ ] Replication or object storage, and the recovery path.

## 17. Interview questions with answers
> **In one line:** short, precise answers.
>
> **Picture:** the accountant's interview.

1. **Why are column stores fast for analytics?** They read only the needed columns, compress each column well (4.0x here with light encodings), skip granules with zone maps, and scan primitive arrays in tight loops (6.84–7.93 vs 27.53–28.85 ms here).
2. **How do you choose the sort key?** By the most common equality filters, low cardinality first, then time. It decides what can be skipped: a country filter read 7 of 128 granules sorted by country, all 128 in time order.
3. **What is a zone map?** Min and max per block of rows; a block whose range excludes the filter value is skipped.
4. **How do distributed GROUP BYs work?** Each node aggregates locally, partials are shuffled by group key and merged; it shrinks traffic for low-cardinality keys (0.30% of rows for country) but not for high-cardinality ones (75.6% for user).
5. **How do you count distinct users fast?** HyperLogLog sketches: a few KB, about 1.6% standard error with 4,096 registers, mergeable, so they can be pre-aggregated per hour.
6. **How do you make dashboards fast?** Rollups maintained by materialized views; the 30-day query became 720,000 rows instead of 300 billion.
7. **How are updates and deletes handled?** Asynchronous rewrites of parts or delete masks applied at merge time; batch them.
8. **Local disks or object storage?** Local NVMe is fastest and simplest for steady load; object storage plus stateless compute scales queries independently and costs less for long retention.
9. **How fresh can data be?** Seconds, with micro-batches from a stream; the limit is part count and merge work, not the query engine.
10. **Why not just use the OLTP database?** It reads whole rows, can't skip by column ranges, and analytics scans would hurt transactional latency.

## 18. Scenario-based questions
> **In one line:** apply it to real failures.
>
> **Picture:** the receipts library on a busy day.

1. **Inserts start failing with "too many parts" after a new service began sending events one at a time.** Put a buffer in front (Kafka plus a batching consumer, or the engine's async inserts, as I know ClickHouse has) and insert in batches of a second or more.
2. **A tenant dashboard takes 20 s although each tenant's data is small.** The sort key starts with time, so every granule mixes all tenants: re-sort by `(tenant, ts)` (a new table plus backfill), or add a skipping index on tenant.
3. **Analysts' ad-hoc queries slow down the executive dashboards every morning.** Serve dashboards from rollups, put ad-hoc queries in a separate pool with memory and concurrency limits, or a separate compute cluster on the same storage.
4. **A privacy deletion request must be honoured within 30 days across 13 months of data.** Collect deletes and run one mutation per partition per week; shard by user so each rewrite touches one shard; verify with a count query afterwards.
5. **Monthly active users differ between two dashboards by 1.5%.** One uses HLL and the other an exact count: document which numbers are approximate and use exact counts for anything billed.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the accountant's homework and pocket card.

- **Practice:** [Day 72 practice problems](day-72-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems.
- **Quick revision:**
  - Columns, encodings, sort key, zone maps: read less.
  - Partition by day, sort by the main filter, then time.
  - Two-phase aggregation; sketches for distinct counts.
  - Rollups for dashboards, raw data for ad-hoc questions.
  - Batch inserts; merges; deletes are rewrites.
