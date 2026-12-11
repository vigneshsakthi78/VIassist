# System Design Day 97: An ML Feature Store, like Feast, Tecton, Uber Michelangelo's Palette or Databricks' feature store (feature pipelines compute values such as "payments in the last hour" or "a user's 7-day click rate"; an **offline store** keeps their full history so training sets can be built with **point-in-time correct joins**; an **online store** keeps the latest value of each feature per entity so a model can read hundreds of them in a few milliseconds at prediction time; and one definition feeds both so training and serving see the same numbers)

**Goal:**
- Design a feature store end to end: feature definitions and a registry, batch and streaming pipelines, an offline store (history), an online store (latest values), the training-set API with point-in-time joins, the online serving API with batch reads, TTLs, backfills, monitoring for freshness and skew.
- Understand the three bugs a feature store exists to prevent: **label leakage** from joining the latest value instead of the value as of the prediction time; **stale features** from slow materialisation; and **training-serving skew** from computing a feature two different ways.
- Know the numbers: online store size, entity reads and keys per second, streaming writes, offline storage as snapshots vs a change log, training data volume.
- Ready for: "Design a feature store", "How do you build training data without leakage?", "How fresh must fraud features be?", "Why does my model do worse online than offline?", "Redis or Cassandra for online features?", "How do you backfill a new feature?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real feature store or model was involved: the sizes and rates are my assumptions, the simulations are seeded models, and what I say about Feast, Tecton, Michelangelo, Redis, Cassandra, DynamoDB, Spark and Flink is as I know them.
- `FsEstimates` and `FsSim` print the same output every run: the same md5 on 6 runs (`3492900b` and `6512ffc9`), and the pasted outputs are a 7th.
- `FsBench` times an in-memory online store in two layouts and an as-of join done two ways; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulations (`FsSim`), with their checks:**
  - **1, leakage (seed 97):** 20,000 users over 30 days. A nightly-ish risk model rescores each user at random times (every 2 days on average; a random walk clamped to [−3, 5]). Each user makes 1–5 payments; a payment is fraud with probability sigmoid(1.2·risk − 3.5), using the risk as of that moment (missing after a 7-day TTL counts as 0). When fraud is confirmed, 1 hour to 3 days later, the account is flagged and its risk jumps by 4. Training rows are payments in days 0–20, test rows days 20–30. A one-feature "model" (flag if risk ≥ threshold) picks the threshold with the best F1 on the training rows, joined either the naive way (the user's latest risk, as a nightly snapshot table would give) or as of the payment time. It is then scored on test rows with the same join ("offline") and with as-of values, which are what the serving path really sees ("online").
  - **2, freshness (seed 9797):** 2,000 users over 7 days; payments arrive as a Poisson process (one per 2 hours on average), and 10% of users have one card-testing burst of 12 payments 50 s apart. The feature is "payments in the hour before this one". Four ways to materialise it: a daily batch, an hourly batch, a 5-minute micro-batch (each serves its last snapshot), and streaming that is 2 s behind. A burst counts as caught if any of its payments is served a value ≥ 6.
  - **3, skew (seed 979797):** 2,000 users over 2 days, one event per 10 minutes on average; 95% arrive with an exponential 2 s delay, 5% from phones that were offline arrive 30 s to 10 min late. 25 decisions per user at random times compare the online 1-hour count (by arrival time, or by event time among events that have arrived) with what an offline backfill computes later (by event time, everything).
  - **The checks (2,000 random worlds, seed 1997):** random updates (at most one per entity and second) and random lookups with ties and TTL boundaries; the as-of value must be the same from a per-entity sorted map (`floorEntry`), a sort-merge pass over all updates and lookups, and a brute-force scan; a sliding-window count must equal a brute count; and a batch snapshot must never come from the future and be at most one period old.
  - **6 planted bugs** must each fail a check.
- **What I changed after a run:**
  - The first run printed only "training rows whose latest value was written after the payment: 100.0%", which says nothing (a later rescore exists for almost everyone). I added two lines: rows whose value differs from the as-of value, and fraud rows whose latest value carries the later flag.
  - The first run counted the payment being scored in its own feature, so streaming 2 s behind was always exactly 1 short (0.0% exact, mean error 1.000) and the comparison was meaningless. I redefined the feature as payments in the hour **before** this one, which is what a fraud model would use.
  - Both changes were before the md5 runs. `FsBench` compares two sums of doubles for equality; that is safe only because every value is a whole number below 1,000, so every partial sum is exact.
- **What the runs showed:**
  - **Sizing:** 800 GB of raw online features (3,600 GB with overhead and 3 replicas, 15 nodes of 256 GB); 25 million entity reads a second, 75 million keys a second with one key per entity per group, 5 billion with one key per feature; 12 million streaming writes a second; daily snapshots cost 292 TB a year against 88 TB for a change log.
  - **Leakage:** 47.9% of the fraud rows' latest risk carried the flag written after the payment. Trained on the latest values, the model looked **better** offline (F1 0.864) than the point-in-time model (0.789), but online it scored 0.766 with recall 0.672; the point-in-time model scored 0.789 both offline and online, recall 0.807. The naive join would make you ship the worse model.
  - **Freshness:** a daily batch served the exact value 48.6% of the time and caught 1 of 181 bursts; hourly 66.6% and 10; a 5-minute micro-batch 95.0% and all 181 (median 400 s into the burst); streaming 99.9% and all 181 (median 300 s, at the 7th payment).
  - **Skew:** a processing-time online window disagreed with the event-time backfill on 5.48% of decisions; an event-time online window on 2.84% (events that hadn't arrived yet); training on logged served values removes it (0.00%, by construction).
  - **Timed:** reading 101 entities × 50 features, one row per entity served 55,548–71,882 requests a second, one key per feature 4,554–6,104; an as-of join of 1,000,000 rows against 5,000,000 updates took 644–743 ms as a sort-merge pass (1.35–1.55 million rows a second), while building per-entity sorted maps alone took 3,244–5,233 ms.
- It builds on Day 55 (recommendations, which mentions point-in-time features), Day 57 (real-time fraud detection), Day 3 (caching), Day 70 (stream processing: event time, windows, watermarks), Day 59 (change data capture), Day 72 (columnar analytics databases) and Day 51 (load balancing).

---

## 1. The problem
> **In one line:** give every model the same feature values at training time and at prediction time, fresh enough and fast enough, without letting the future leak into the past.
>
> **Picture:** a pharmacy that keeps every patient's full medical history in the archive (for researchers) and the latest chart at the front desk (for the doctor on call), both written from the same lab reports.

- **Who:** data scientists building training sets; ML engineers serving models (fraud, ranking, recommendations, ETA, pricing); data engineers writing feature pipelines.
- **What goes wrong without one:** each team computes "payments in the last hour" its own way, once in SQL for training and once in Java for serving; the numbers differ, models lose accuracy online, nobody can tell why, and nobody can reuse anyone's features.
- **The core tensions:** freshness against cost (streaming is fresh and expensive); correctness of history (point-in-time) against convenience (just join the latest table); read latency against storage layout (hundreds of features per request in single-digit milliseconds).

## 2. Key definitions
> **In one line:** the words of the feature store.
>
> **Picture:** the pharmacy's glossary.

| Word | Meaning |
|---|---|
| **Entity** | The thing a feature describes, with a key: a user, an item, a card, a (user, item) pair |
| **Feature** | A named value per entity that changes over time: `user.payments_1h`, `item.ctr_7d` |
| **Feature view / group** | Features computed by one pipeline from one source, stored and served together |
| **Event time / processing time** | When something happened vs when the system saw it |
| **Offline store** | Every value with its event time (history), in a warehouse or lake (Parquet, Delta, Iceberg, BigQuery, Snowflake) |
| **Online store** | The latest value per entity and feature, in a low-latency key-value store (Redis, DynamoDB, Cassandra, Bigtable) |
| **Materialisation** | Copying the newest values from the pipelines (or the offline store) into the online store |
| **Point-in-time (as-of) join** | For each training row (entity, timestamp), the latest feature value with event time ≤ that timestamp |
| **Label leakage** | Training on information that wasn't available at prediction time, so offline metrics are too good |
| **TTL** | How old a value may be before it counts as missing |
| **Training-serving skew** | The value the model saw online differs from the value it was trained on for the same moment |
| **Backfill** | Computing a new feature's history over past data so it can be used for training |
| **Feature logging** | Recording the exact feature values served with each prediction, to train on later |

## 3. Step 1: requirements
> **In one line:** define once, compute in batch or streaming, train on correct history, serve the latest fast.
>
> **Picture:** the pharmacy's service contract.

**Functional:**
1. Register features declaratively: entity, source, transformation, window, owner, TTL, freshness target.
2. Compute features in batch (from the warehouse), streaming (from event logs) or on demand (from request data, e.g. "distance from the user's home").
3. Build training sets: given rows of (entity keys, timestamp, label), return point-in-time correct feature values.
4. Serve online: given entity keys and a feature list, return the latest values in one call.
5. Discover and reuse features (search, lineage, owners); version definitions.
6. Monitor freshness, missing rates, distribution drift and online/offline skew.

**Non-functional:**
- **Online latency:** p99 under 10 ms for a batch read of hundreds of entities.
- **Throughput:** 50,000 prediction requests a second, 25 million entity reads a second (today's assumptions).
- **Freshness:** per feature: fraud counters within seconds; daily aggregates within hours.
- **Correctness:** no leakage in training sets; the same value online and offline for the same moment.
- **Availability:** the online store is on the critical path of every prediction; 99.99%, with a fallback (default values) when a read fails.

**Out of scope (say so):** model training and model serving themselves, experiment tracking, the details of each model.

## 4. Step 2: estimates
> **In one line:** the online store fits in memory on a few dozen nodes; the read path multiplies by candidates; layout decides the key count.
>
> **Picture:** the front desk holds one card per patient; the archive holds every visit.

```java
public class FsEstimates {                                                      // System design Day 97: sizing a feature store for a large consumer app (assumptions in the comments)
    public static void main(String[] a) {
        long users = 500_000_000;           // entities with features
        int features = 200;                 // features per user served online
        int bytesPerValue = 8;              // a double or a long; strings are hashed or encoded
        int replicas = 3;
        System.out.println("== Online store ==");
        double rawGb = users * (double) features * bytesPerValue / 1e9;
        double overhead = 1.5;              // keys, per-row metadata, the store's own overhead
        System.out.printf("  %,d users x %d features x %d B = %,.0f GB raw; x%.1f overhead x %d replicas = %,.0f GB%n", users, features, bytesPerValue, rawGb, overhead, replicas, rawGb * overhead * replicas);
        double perNodeGb = 256;             // usable memory per online-store node
        System.out.printf("  at %.0f GB per node: %.0f nodes%n", perNodeGb, Math.ceil(rawGb * overhead * replicas / perNodeGb));
        System.out.println("\n== Online reads ==");
        double predictions = 50_000;        // ranking requests per second at peak
        int candidates = 500, groups = 3;   // items scored per request; feature groups per item (item, user-item, item stats)
        System.out.printf("  %,.0f requests/s x (1 user + %d candidates) entity reads = %,.0f entity reads/s%n", predictions, candidates, predictions * (1 + candidates));
        System.out.printf("  one key per entity per group: %,.0f keys/s; one key per feature (%d): %,.0f keys/s%n", predictions * (1 + candidates * groups), features, predictions * (1 + candidates) * features);
        System.out.printf("  batched as one multi-get per shard (say 50 shards): %,.0f round trips/s%n", predictions * 50);
        System.out.println("\n== Streaming writes ==");
        double events = 2_000_000;          // interaction events per second at peak
        int aggsPerEvent = 6;               // windowed aggregates each event updates (1 h, 24 h, 7 d for user and item)
        System.out.printf("  %,.0f events/s x %d aggregates = %,.0f online writes/s (before batching per key)%n", events, aggsPerEvent, events * aggsPerEvent);
        System.out.println("\n== Offline store ==");
        double daily = users * (double) features * bytesPerValue / 1e12;
        System.out.printf("  a full daily snapshot: %.1f TB; a year of snapshots: %,.0f TB%n", daily, daily * 365);
        double changedShare = 0.10;         // values that change on a given day
        System.out.printf("  a change log instead (%.0f%% of values change a day, 24 B per change with key and timestamp): %.1f TB/day, %,.0f TB/year%n", changedShare * 100, users * features * changedShare * 24 / 1e12, users * features * changedShare * 24 / 1e12 * 365);
        System.out.println("\n== Training data ==");
        double labels = 10e9;               // labelled examples a month (impressions with outcomes)
        int joined = 300;                   // features joined per example
        System.out.printf("  %,.0f examples x %d features x %d B = %,.0f TB per month of training data%n", labels, joined, bytesPerValue, labels * joined * bytesPerValue / 1e12);
    }
}
```

Real output (JDK 21):

```text
== Online store ==
  500,000,000 users x 200 features x 8 B = 800 GB raw; x1.5 overhead x 3 replicas = 3,600 GB
  at 256 GB per node: 15 nodes

== Online reads ==
  50,000 requests/s x (1 user + 500 candidates) entity reads = 25,050,000 entity reads/s
  one key per entity per group: 75,050,000 keys/s; one key per feature (200): 5,010,000,000 keys/s
  batched as one multi-get per shard (say 50 shards): 2,500,000 round trips/s

== Streaming writes ==
  2,000,000 events/s x 6 aggregates = 12,000,000 online writes/s (before batching per key)

== Offline store ==
  a full daily snapshot: 0.8 TB; a year of snapshots: 292 TB
  a change log instead (10% of values change a day, 24 B per change with key and timestamp): 0.2 TB/day, 88 TB/year

== Training data ==
  10,000,000,000 examples x 300 features x 8 B = 24 TB per month of training data
```

- **The online store is small** next to the request rate: 800 GB raw, 3.6 TB with overhead and replicas, about 15 large-memory nodes.
- **Reads multiply by candidates:** one ranking request scores 500 items, so 50,000 requests a second become 25 million entity reads a second. Batching per shard (one multi-get per shard per request) is what keeps round trips sane.
- **Layout decides the key count:** one key per entity per feature group gives 75 million keys a second; one key per feature would be 5 billion. Store a group's features together.
- **Streaming writes are heavy** (12 million a second before batching); combine updates per key in the stream processor and write every few seconds.
- **Offline, store changes, not snapshots** when most values don't change daily: 88 TB a year against 292 TB, and the change log is exactly what as-of joins need.

## 5. Step 3: the API
> **In one line:** define features, ask for history by (entity, timestamp), ask for the present by entity.
>
> **Picture:** the archive's request slip and the front desk's phone line.

```text
# definition (code, reviewed like code; the registry stores it)
feature_view user_payments:
    entity: user            source: kafka://payments (stream) + warehouse.payments (backfill)
    features: payments_1h = count(*) over 1h,  amount_24h = sum(amount) over 24h
    ttl: 2h   freshness target: 10s   owner: fraud-team

POST /v1/training-sets   { rows: "s3://.../labels.parquet" (user_id, ts, label), features: ["user_payments:payments_1h", "user_risk:score"] }
     -> { job_id }  -> output parquet with one point-in-time correct value per row and feature (or null when missing / past TTL)
POST /v1/online/get      { entities: { user_id: [42], item_id: [7, 9, ... 500 ids] }, features: [...] }
     -> { values: [[...]], statuses: [PRESENT | MISSING | EXPIRED] }       (p99 < 10 ms)
POST /v1/online/push     { feature_view, rows }                             (from stream processors)
POST /v1/materialize     { feature_view, start, end }                       (batch -> online)
POST /v1/log             { request_id, entity keys, served values, model }  (feature logging)
```

## 6. Step 4: the data model
> **In one line:** history keyed by (entity, event time) offline; latest values keyed by entity online; definitions in a registry.
>
> **Picture:** the archive's dated folders, the front desk's index cards, and the formulary.

| Data | Store | Key fields |
|---|---|---|
| Feature definitions, versions, owners, lineage | registry (SQL) + Git | feature view, version, schema, source, TTL, freshness target |
| Offline history | lake/warehouse tables, partitioned by date, clustered by entity | entity key, event_time, created_time, feature values |
| Online latest values | key-value store, one row per entity per feature view | key = view:entity_id; value = encoded feature vector + event time per view |
| Served-feature log | append-only log → lake | request_id, ts, entity keys, values, model version |
| Monitoring metrics | time-series DB | freshness lag, missing rate, drift statistics, skew rate per feature |

Keep two timestamps offline: **event time** (when the value became true) for as-of joins, and **created time** (when the pipeline wrote it) so you can rebuild exactly what was known at any moment, including late corrections.

## 7. Step 5: the high-level design
> **In one line:** sources → batch and streaming pipelines → offline and online stores → training jobs and model servers, all driven by one registry.
>
> **Picture:** one lab writing every report twice: to the archive and to the front desk.

```text
 [warehouse tables] --> [batch pipelines (Spark), daily/hourly] --+--> [offline store: history, Parquet/Delta]  --> [training-set builder: as-of joins] --> training
                                                                  |                ^
 [event log (Kafka)] --> [stream pipelines (Flink), event time] --+-----> [online store: latest per entity, Redis/Cassandra] --> [feature server: batch get] --> model servers
                                                                  |                                                                                    |
                         [registry: definitions, versions, TTLs] -+--> [materialiser: batch -> online]        [served-feature log] <-------------------+
                         [monitoring: freshness, missing, drift, online vs offline skew] <-- samples from both stores and the log
```

- **One definition, two outputs:** each pipeline writes the same values to the offline store (with event time) and the online store (latest), so the two can't drift apart by construction.
- **The feature server** hides the online store: it batches keys per shard, applies TTLs, fills defaults, and records what it served.

## 8. Deep dive: point-in-time joins and leakage
> **In one line:** for each training row, take the feature value as it was at the row's timestamp, never the value as it is now.
>
> **Picture:** a historian reading yesterday's newspaper to learn what people knew yesterday, not today's.

```text
risk updates for user 42:   day 1: 0.4      day 5: 0.9      day 12: 4.9 (flagged after the fraud on day 10)
payment on day 10 (fraud)   as-of join -> 0.9 (latest with ts <= day 10)    latest join -> 4.9  (leak: the flag came from this very fraud)
payment on day 3            as-of join -> 0.4                               latest join -> 4.9
```

- **The rule:** latest value with event time ≤ the row's time; missing if none or older than the TTL. Decide ties explicitly (in today's code an update at exactly the row's time counts, and is applied before the row); for safety some teams require strictly earlier, or subtract the pipeline's known delay.
- **Part 1's lesson:** the naive join scored better offline (0.864 against 0.789) and worse online (0.766 against 0.789). Leakage doesn't just inflate a metric; it picks the wrong threshold (3.41 instead of 2.30, tuned to flagged accounts that don't exist yet at prediction time) and the wrong model.
- **How to compute it at scale:** sort-merge by time per entity partition (Spark/Flink "as-of join" or a window function: rank updates ≤ row time, take the first), or an interval join on [valid_from, valid_to) if the offline table stores validity ranges. Per-row lookups into a sorted index work for small sets.
- **Late data:** a value with event time 10:00 written at 10:30 wasn't known at 10:10. For exact reproduction, join on created time ≤ row time too (two-timestamp join), or add the pipeline's lag.
- **Labels have time too:** the label (fraud confirmed) arrives days later; the features must be as of the **prediction** time, not the label time.

## 9. The simulation: leakage, freshness and skew
> **In one line:** part 1 trains on the wrong join and the right one, part 2 measures what each refresh rate serves, part 3 measures skew from late events, part 4 checks it all.
>
> **Picture:** a historian, a stopwatch and a tape measure.

```java
import java.util.*;

public class FsSim {                                                            // System design Day 97: feature store behaviour, simulated (seeded, deterministic)
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final double MISSING = Double.NaN;

    // ---------- point-in-time ("as-of") lookups, three independent ways ----------
    // Rule: the value of the latest update with ts <= t; missing if there is none or if t - ts > ttl.
    static double asOfTree(TreeMap<Long, Double> series, long t, long ttl) {     // way 1: per-entity sorted map, the online-store way
        if (series == null) return MISSING;
        Map.Entry<Long, Double> e = bug("ASOF_STRICT") ? series.lowerEntry(t) : series.floorEntry(t);
        if (e == null) return MISSING;
        long age = t - e.getKey();
        if (bug("NO_TTL")) return e.getValue();
        if (bug("TTL_OFF") ? age >= ttl : age > ttl) return MISSING;
        return e.getValue();
    }
    // way 2: sort-merge of all updates and all queries by time, the batch (Spark-style) way; updates win ties
    static double[] asOfMerge(int[] ue, long[] ut, double[] uv, int[] qe, long[] qt, long ttl, int entities) {
        Integer[] uo = new Integer[ue.length], qo = new Integer[qe.length];
        for (int i = 0; i < uo.length; i++) uo[i] = i;
        for (int i = 0; i < qo.length; i++) qo[i] = i;
        Arrays.sort(uo, Comparator.comparingLong(i -> ut[i]));                  // stable: of two updates with the same ts, the later one in input order wins
        Arrays.sort(qo, Comparator.comparingLong(i -> qt[i]));
        double[] lastV = new double[entities]; long[] lastT = new long[entities]; boolean[] has = new boolean[entities];
        double[] out = new double[qe.length]; int u = 0;
        for (int qi : qo) {
            while (u < uo.length && (bug("MERGE_TIE") ? ut[uo[u]] < qt[qi] : ut[uo[u]] <= qt[qi])) { int k = uo[u++]; lastV[ue[k]] = uv[k]; lastT[ue[k]] = ut[k]; has[ue[k]] = true; }
            int e = qe[qi];
            out[qi] = (!has[e] || qt[qi] - lastT[e] > ttl) ? MISSING : lastV[e];
        }
        return out;
    }
    static double asOfBrute(int[] ue, long[] ut, double[] uv, int e, long t, long ttl) {   // way 3: scan everything
        int best = -1;
        for (int k = 0; k < ue.length; k++) if (ue[k] == e && ut[k] <= t && (best < 0 || ut[k] >= ut[best])) best = k;
        if (best < 0 || t - ut[best] > ttl) return MISSING;
        return uv[best];
    }
    static boolean same(double a, double b) { return (Double.isNaN(a) && Double.isNaN(b)) || a == b; }

    // ---------- windowed counts: events with ts in (t - w, t] ----------
    static int countBrute(long[] ev, long t, long w) { int c = 0; for (long x : ev) if (x > t - w && x <= t) c++; return c; }
    static int[] countSliding(long[] evSorted, long[] qSorted, long w) {        // the streaming way: one pass, a moving left edge
        int[] out = new int[qSorted.length]; int lo = 0, hi = 0;
        for (int i = 0; i < qSorted.length; i++) {
            long t = qSorted[i];
            while (hi < evSorted.length && evSorted[hi] <= t) hi++;
            while (lo < hi && (bug("WINDOW_INCL") ? evSorted[lo] < t - w : evSorted[lo] <= t - w)) lo++;
            out[i] = hi - lo;
        }
        return out;
    }
    static long batchTime(long t, long period) { long b = (t / period) * period; return bug("BATCH_FUTURE") ? b + period : b; }   // the snapshot a batch job wrote last

    // ---------- 1. point-in-time join vs latest-value join ----------
    record Row(int e, long t, boolean fraud, double pit, double latest, long latestTs) {}
    static final long DAY = 86_400, HOUR = 3_600;
    static void leakage() {
        Random r = new Random(97);
        int E = 20_000; long H = 30 * DAY, ttl = 7 * DAY;
        List<Row> rows = new ArrayList<>(); int flags = 0;
        for (int e = 0; e < E; e++) {
            TreeMap<Long, Double> s = new TreeMap<>();
            PriorityQueue<long[]> todo = new PriorityQueue<>(Comparator.comparingLong((long[] z) -> z[0]).thenComparingLong(z -> z[1]));
            double x = r.nextGaussian();
            s.put(0L, x);
            for (long t = (long) (-Math.log(1 - r.nextDouble()) * 2 * DAY); t < H; t += 1 + (long) (-Math.log(1 - r.nextDouble()) * 2 * DAY)) todo.add(new long[]{t, 0});   // kind 0: the nightly risk model rescored this user
            int nd = 1 + r.nextInt(5);
            for (int i = 0; i < nd; i++) todo.add(new long[]{(long) (r.nextDouble() * H), 1});                                     // kind 1: a payment to decide on
            List<long[]> decisions = new ArrayList<>();
            while (!todo.isEmpty()) {
                long[] ev = todo.poll(); long t = ev[0];
                if (ev[1] == 0) { x = Math.max(-3, Math.min(5, x + 0.5 * r.nextGaussian())); s.put(t, x); }
                else if (ev[1] == 2) { x = x + 4; s.put(t, x); }                                                                // kind 2: fraud confirmed -> the account is flagged, its risk jumps
                else {
                    double cur = asOfTree(s, t, ttl), v = Double.isNaN(cur) ? 0 : cur;
                    boolean fraud = r.nextDouble() < 1 / (1 + Math.exp(-(1.2 * v - 3.5)));
                    decisions.add(new long[]{t, fraud ? 1 : 0});
                    if (fraud) { long d = t + HOUR + (long) (r.nextDouble() * 3 * DAY); if (d < H) { todo.add(new long[]{d, 2}); flags++; } }
                }
            }
            Map.Entry<Long, Double> last = s.lastEntry();
            for (long[] d : decisions) rows.add(new Row(e, d[0], d[1] == 1, asOfTree(s, d[0], ttl), last.getValue(), last.getKey()));
        }
        long split = 20 * DAY;
        List<Row> train = new ArrayList<>(), test = new ArrayList<>();
        for (Row w : rows) (w.t() < split ? train : test).add(w);
        int leaked = 0, differs = 0, fraudTrain = 0, leakedFraud = 0;
        for (Row w : train) { if (w.latestTs() > w.t()) leaked++; if (!same(w.latest(), w.pit())) differs++; if (w.fraud()) { fraudTrain++; if (val(w, false) - val(w, true) >= 2) leakedFraud++; } }
        System.out.printf("  %,d entities, %,d payments decided (%,d in training, days 0-20; %,d in test, days 20-30); %,d fraud flags written after the fact%n", E, rows.size(), train.size(), test.size(), flags);
        System.out.printf("  fraud rate in training: %.2f%%; training rows whose 'latest' value was written after the payment: %.1f%%; whose value differs from the as-of value: %.1f%%%n", 100.0 * fraudTrain / train.size(), 100.0 * leaked / train.size(), 100.0 * differs / train.size());
        System.out.printf("  fraud rows where 'latest' carries the later flag (at least 2 above the as-of value): %,d of %,d (%.1f%%)%n", leakedFraud, fraudTrain, 100.0 * leakedFraud / fraudTrain);
        System.out.println("  join used for training   threshold   offline F1 (test, same join)   online F1 (test, as-of = what serving sees)   online recall");
        for (boolean pit : new boolean[]{false, true}) {
            double th = bestThreshold(train, pit);
            double[] off = f1(test, pit, th), on = f1(test, true, th);
            System.out.printf("  %-24s %9.2f   %28.3f   %43.3f   %13.3f%n", pit ? "point-in-time (as-of)" : "latest value (naive)", th, off[0], on[0], on[1]);
        }
    }
    static double val(Row w, boolean pit) { double v = pit ? w.pit() : w.latest(); return Double.isNaN(v) ? 0 : v; }
    static double bestThreshold(List<Row> rows, boolean pit) {
        double[] v = new double[rows.size()]; for (int i = 0; i < v.length; i++) v[i] = val(rows.get(i), pit);
        Integer[] o = new Integer[v.length]; for (int i = 0; i < o.length; i++) o[i] = i;
        Arrays.sort(o, (p, q) -> Double.compare(v[q], v[p]));                    // descending: flag the top k
        int pos = 0; for (Row w : rows) if (w.fraud()) pos++;
        double best = -1, th = 0; int tp = 0;
        for (int k = 0; k < o.length; k++) {
            if (rows.get(o[k]).fraud()) tp++;
            if (k + 1 < o.length && v[o[k + 1]] == v[o[k]]) continue;           // only cut between distinct values
            double f = 2.0 * tp / (k + 1 + pos);
            if (f > best) { best = f; th = v[o[k]]; }
        }
        return th;
    }
    static double[] f1(List<Row> rows, boolean pit, double th) {
        int tp = 0, fp = 0, fn = 0;
        for (Row w : rows) { boolean p = val(w, pit) >= th; if (p && w.fraud()) tp++; else if (p) fp++; else if (w.fraud()) fn++; }
        return new double[]{2.0 * tp / (2 * tp + fp + fn), tp / (double) Math.max(1, tp + fn)};
    }

    // ---------- 2. freshness: batch vs streaming materialisation ----------
    static void freshness() {
        Random r = new Random(9797);
        int E = 2_000; long H = 7 * DAY, W = HOUR;
        List<long[]> perEntity = new ArrayList<>(); List<long[]> bursts = new ArrayList<>();   // burst = {entity, start}
        for (int e = 0; e < E; e++) {
            List<Long> ev = new ArrayList<>();
            for (long t = (long) (-Math.log(1 - r.nextDouble()) * 2 * HOUR); t < H; t += 1 + (long) (-Math.log(1 - r.nextDouble()) * 2 * HOUR)) ev.add(t);
            if (r.nextDouble() < 0.10) { long b = (long) (r.nextDouble() * (H - 600)); bursts.add(new long[]{e, b}); for (int i = 0; i < 12; i++) ev.add(b + i * 50); }   // a card-testing burst: 12 payments in 10 minutes
            Collections.sort(ev); perEntity.add(ev.stream().mapToLong(Long::longValue).toArray());
        }
        String[] names = {"daily batch", "hourly batch", "5-minute micro-batch", "streaming, 2 s lag"};
        long[] period = {DAY, HOUR, 300, 0};
        System.out.println("  materialisation          mean |served - true|   served exact   bursts caught (served >= 6)   median delay to catch");
        for (int s = 0; s < 4; s++) {
            double err = 0; long n = 0, exact = 0; int caught = 0; List<Long> delays = new ArrayList<>();
            for (int e = 0; e < E; e++) {
                long[] ev = perEntity.get(e);
                long[] before = new long[ev.length];                           // the feature: payments in the hour before this one, i.e. the window ending at t - 1
                for (int i = 0; i < ev.length; i++) before[i] = ev[i] - 1;
                int[] truth = countSliding(ev, before, W);
                long[] asOf = new long[ev.length];
                for (int i = 0; i < ev.length; i++) asOf[i] = period[s] == 0 ? before[i] - 2 : batchTime(before[i], period[s]);   // streaming state is 2 s behind; a batch serves its last snapshot
                for (int i = 0; i < ev.length; i++) {
                    int served = countBrute(ev, asOf[i], W);
                    err += Math.abs(served - truth[i]); n++; if (served == truth[i]) exact++;
                }
                for (long[] b : bursts) if (b[0] == e) {
                    for (int i = 0; i < ev.length; i++) if (ev[i] >= b[1] && ev[i] <= b[1] + 600 && countBrute(ev, asOf[i], W) >= 6) { caught++; delays.add(ev[i] - b[1]); break; }
                }
            }
            Collections.sort(delays);
            System.out.printf("  %-24s %20.3f   %11.1f%%   %15d of %d (%3.0f%%)   %s%n", names[s], err / n, 100.0 * exact / n, caught, bursts.size(), 100.0 * caught / bursts.size(), delays.isEmpty() ? "-" : delays.get(delays.size() / 2) + " s");
        }
    }

    // ---------- 3. training-serving skew from late events ----------
    static void skew() {
        Random r = new Random(979797);
        int E = 2_000; long H = 2 * DAY, W = HOUR;
        long mism[] = new long[3], diff[] = new long[3], n = 0;
        for (int e = 0; e < E; e++) {
            List<long[]> ev = new ArrayList<>();                                // {event time, arrival time}
            for (long t = (long) (-Math.log(1 - r.nextDouble()) * 600); t < H; t += 1 + (long) (-Math.log(1 - r.nextDouble()) * 600)) {
                long lag = r.nextDouble() < 0.95 ? (long) (-Math.log(1 - r.nextDouble()) * 2) : 30 + r.nextInt(571);   // 5% of phones were offline for 30 s to 10 min
                ev.add(new long[]{t, t + lag});
            }
            for (int q = 0; q < 25; q++) {
                long t = W + (long) (r.nextDouble() * (H - W));
                int procTime = 0, eventTime = 0, offline = 0;
                for (long[] x : ev) {
                    if (x[1] > t - W && x[1] <= t) procTime++;                // online, processing-time window: what arrived in the last hour
                    if (x[0] > t - W && x[0] <= t && x[1] <= t) eventTime++;   // online, event-time window: what happened in the last hour and has arrived
                    if (x[0] > t - W && x[0] <= t) offline++;                  // offline backfill, days later: everything that happened in the last hour
                }
                int logged = eventTime;                                         // log what was served, train on the log
                int[] online = {procTime, eventTime, logged}, train = {offline, offline, logged};
                for (int k = 0; k < 3; k++) { if (online[k] != train[k]) mism[k]++; diff[k] += Math.abs(online[k] - train[k]); }
                n++;
            }
        }
        String[] names = {"processing-time online, event-time backfill", "event-time online, event-time backfill", "event-time online, train on logged values"};
        System.out.println("  online vs training value                              requests with skew   mean |difference|");
        for (int k = 0; k < 3; k++) System.out.printf("  %-52s %16.2f%%   %16.3f%n", names[k], 100.0 * mism[k] / n, diff[k] / (double) n);
        System.out.printf("  (%,d decisions over %,d users, 1 h count of events)%n", n, E);
    }

    // ---------- 4. random checks ----------
    static int randomChecks() {
        Random r = new Random(1997); int bad = 0;
        for (int c = 0; c < 2000; c++) {
            int ents = 1 + r.nextInt(4), nu = r.nextInt(12), nq = 1 + r.nextInt(12); long span = 1 + r.nextInt(40), ttl = r.nextInt(25);
            int[] ue = new int[nu]; long[] ut = new long[nu]; double[] uv = new double[nu];
            for (int i = 0; i < nu; i++) { ue[i] = r.nextInt(ents); ut[i] = r.nextInt((int) span); uv[i] = r.nextInt(100); }
            // keep one update per (entity, ts) so "latest" is unambiguous for every way
            Set<Long> seen = new HashSet<>(); List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < nu; i++) if (seen.add(ue[i] * 1000L + ut[i])) keep.add(i);
            int m = keep.size(); int[] ue2 = new int[m]; long[] ut2 = new long[m]; double[] uv2 = new double[m];
            for (int i = 0; i < m; i++) { ue2[i] = ue[keep.get(i)]; ut2[i] = ut[keep.get(i)]; uv2[i] = uv[keep.get(i)]; }
            int[] qe = new int[nq]; long[] qt = new long[nq];
            for (int i = 0; i < nq; i++) { qe[i] = r.nextInt(ents); qt[i] = r.nextInt((int) span + 5); }
            List<TreeMap<Long, Double>> tm = new ArrayList<>(); for (int i = 0; i < ents; i++) tm.add(new TreeMap<>());
            for (int i = 0; i < m; i++) tm.get(ue2[i]).put(ut2[i], uv2[i]);
            double[] mg = asOfMerge(ue2, ut2, uv2, qe, qt, ttl, ents);
            boolean ok = true;
            for (int i = 0; i < nq; i++) {
                double b = asOfBrute(ue2, ut2, uv2, qe[i], qt[i], ttl);
                if (!same(b, asOfTree(tm.get(qe[i]), qt[i], ttl)) || !same(b, mg[i])) ok = false;
            }
            long[] ev = new long[r.nextInt(15)]; for (int i = 0; i < ev.length; i++) ev[i] = r.nextInt((int) span); Arrays.sort(ev);
            long[] qs = new long[nq]; for (int i = 0; i < nq; i++) qs[i] = r.nextInt((int) span + 5); Arrays.sort(qs);
            long w = 1 + r.nextInt(10); int[] sl = countSliding(ev, qs, w);
            for (int i = 0; i < nq; i++) if (sl[i] != countBrute(ev, qs[i], w)) ok = false;
            long p = 1 + r.nextInt(10);
            for (int i = 0; i < nq; i++) { long bt = batchTime(qs[i], p); if (bt > qs[i] || qs[i] - bt >= p) ok = false; }   // a snapshot is never from the future and at most one period old
            if (!ok) bad++;
        }
        return bad;
    }

    public static void main(String[] args) {
        System.out.println("== 1. Point-in-time join vs latest-value join ==");
        leakage();
        System.out.println("\n== 2. Freshness: batch vs streaming ==");
        freshness();
        System.out.println("\n== 3. Training-serving skew from late events ==");
        skew();
        System.out.println("\n== 4. Random checks and planted bugs ==");
        System.out.printf("  real design: %,d of 2,000 random worlds fail (as-of: sorted map = sort-merge = brute force; sliding count = brute count; snapshots never from the future)%n", randomChecks());
        String[] bugs = {"ASOF_STRICT", "NO_TTL", "TTL_OFF", "MERGE_TIE", "WINDOW_INCL", "BATCH_FUTURE"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); int rc = randomChecks(); BUGS.clear(); if (rc > 0) caught++;
            System.out.printf("  planted bug %-13s %,5d of 2,000 random worlds fail%n", b, rc); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. Point-in-time join vs latest-value join ==
  20,000 entities, 60,235 payments decided (39,846 in training, days 0-20; 20,389 in test, days 20-30); 7,864 fraud flags written after the fact
  fraud rate in training: 11.42%; training rows whose 'latest' value was written after the payment: 100.0%; whose value differs from the as-of value: 99.0%
  fraud rows where 'latest' carries the later flag (at least 2 above the as-of value): 2,178 of 4,549 (47.9%)
  join used for training   threshold   offline F1 (test, same join)   online F1 (test, as-of = what serving sees)   online recall
  latest value (naive)          3.41                          0.864                                         0.766           0.672
  point-in-time (as-of)         2.30                          0.789                                         0.789           0.807

== 2. Freshness: batch vs streaming ==
  materialisation          mean |served - true|   served exact   bursts caught (served >= 6)   median delay to catch
  daily batch                             0.719          48.6%                 1 of 181 (  1%)   450 s
  hourly batch                            0.446          66.6%                10 of 181 (  6%)   400 s
  5-minute micro-batch                    0.067          95.0%               181 of 181 (100%)   400 s
  streaming, 2 s lag                      0.001          99.9%               181 of 181 (100%)   300 s

== 3. Training-serving skew from late events ==
  online vs training value                              requests with skew   mean |difference|
  processing-time online, event-time backfill                      5.48%              0.056
  event-time online, event-time backfill                           2.84%              0.029
  event-time online, train on logged values                        0.00%              0.000
  (50,000 decisions over 2,000 users, 1 h count of events)

== 4. Random checks and planted bugs ==
  real design: 0 of 2,000 random worlds fail (as-of: sorted map = sort-merge = brute force; sliding count = brute count; snapshots never from the future)
  planted bug ASOF_STRICT     839 of 2,000 random worlds fail
  planted bug NO_TTL          644 of 2,000 random worlds fail
  planted bug TTL_OFF         248 of 2,000 random worlds fail
  planted bug MERGE_TIE       839 of 2,000 random worlds fail
  planted bug WINDOW_INCL   1,198 of 2,000 random worlds fail
  planted bug BATCH_FUTURE  2,000 of 2,000 random worlds fail
  6/6 planted bugs caught
```

**Part 1, leakage:**
- 99.0% of training rows got a different value from the latest join than from the as-of join, because the risk was rescored after the payment; for 47.9% of fraud rows it was the fraud flag itself, written up to 3 days later.
- The naive model learned "risk ≥ 3.41 means fraud", which is mostly "this account was later flagged". Online, flags don't exist yet at payment time, so recall fell to 0.672.
- The point-in-time model's offline score (0.789) equalled its online score: **an honest offline metric is the whole point.**

**Part 2, freshness:**
- The error shrinks with the refresh period: daily 0.719, hourly 0.446, 5 minutes 0.067, streaming 0.001 payments per decision.
- **Bursts are what matter for fraud:** card testing lasts minutes, so a daily or hourly batch almost never sees it (1 and 10 of 181). A 5-minute micro-batch caught all, but a median 400 s into a 600 s burst; streaming caught all at 300 s, the earliest the rule "6 payments in the past hour" can fire (the 7th payment).
- **Pick freshness per feature:** a 30-day spending average doesn't need streaming; a 1-hour count for fraud does.

**Part 3, skew:**
- A processing-time window counts what **arrived** in the last hour; the backfill counts what **happened**. Late events land in the wrong window online, so 5.48% of decisions saw a different value than training would use.
- An event-time window online halves it (2.84%), but it can't count events that haven't arrived yet.
- **Logging served features** and training on the log removes the gap entirely (0.00%; it holds by construction, which is exactly the argument for it). The cost: a new feature has no log history, so it needs a backfill first, and that backfill has the skew above.

**Part 4, checks:** the three as-of implementations, the two window counts and the snapshot rule agreed on all 2,000 random worlds; each planted bug failed between 248 and 2,000 of them.

## 10. Deep dive: freshness: batch, micro-batch and streaming
> **In one line:** batch pipelines are cheap and simple; streaming is fresh and needs care with time and state.
>
> **Picture:** the morning paper, the hourly radio bulletin, and the live ticker.

| Way | Freshness | Cost and complexity | Good for |
|---|---|---|---|
| Daily batch (Spark over the warehouse) | hours to a day | cheapest; easy to backfill | slow aggregates (30-day spend), embeddings, demographics |
| Hourly / micro-batch | minutes to an hour | moderate | trending item stats, session-level features |
| Streaming (Flink/Kafka Streams, event time, watermarks) | seconds | state per key and window; late events; exactly-once writes | fraud counters, real-time CTR, "items viewed in this session" |
| On-demand (computed in the request) | instant | runs per request; must be cheap; same code offline | distance, time of day, request context |

- **Streaming windows:** keep sliding windows as rolling buckets (e.g. 60 one-minute buckets for a 1-hour count) per key; emit to the online store every few seconds, not per event.
- **Backfill a streaming feature** by running the same logic over historical events in batch (Flink in batch mode, or Spark with the same windowing code), so history and present agree.
- **Freshness is a monitored SLO:** "age of the newest value" per feature view; alert when it grows.

## 11. Deep dive: online store layout and the as-of join, timed
> **In one line:** one row per entity per feature group, read with one batched call; build training sets with a sort-merge, not per-row lookups.
>
> **Picture:** one index card per patient with all results on it, rather than a separate card for every test.

```java
import java.util.*;

public class FsBench {                                                          // System design Day 97: timed - online store layout and as-of join strategies (numbers vary run to run)
    public static void main(String[] args) {
        int N = 100_000, F = 50; Random r = new Random(97);
        // layout 1: one row per entity (all features together), like one Redis hash / one Cassandra row per entity
        HashMap<Long, double[]> rows = new HashMap<>();
        // layout 2: one key per (entity, feature), like SET user:42:f17 0.3
        HashMap<Long, Double> keys = new HashMap<>();
        for (long e = 0; e < N; e++) { double[] v = new double[F]; for (int f = 0; f < F; f++) { v[f] = r.nextInt(1000) / 10.0; keys.put(e * 64 + f, v[f]); } rows.put(e, v); }
        System.out.printf("== Online store: %,d entities x %d features; one request reads 1 user + 100 candidates, all %d features ==%n", N, F, F);
        int REQ = 20_000; long[][] req = new long[REQ][101];
        for (int q = 0; q < REQ; q++) for (int i = 0; i < 101; i++) req[q][i] = r.nextInt(N);
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT
            long t0 = System.nanoTime(); double s1 = 0;
            for (long[] q : req) for (long e : q) { double[] v = rows.get(e); for (int f = 0; f < F; f++) s1 += v[f]; }
            long t1 = System.nanoTime(); double s2 = 0;
            for (long[] q : req) for (long e : q) for (int f = 0; f < F; f++) s2 += keys.get(e * 64 + f);
            long t2 = System.nanoTime();
            if (round == 1) {
                System.out.printf("  row per entity:   %,9.0f requests/s (%,d lookups per request)%n", REQ / ((t1 - t0) / 1e9), 101);
                System.out.printf("  key per feature:  %,9.0f requests/s (%,d lookups per request)%n", REQ / ((t2 - t1) / 1e9), 101 * F);
                System.out.printf("  same values read both ways: %b%n", s1 == s2);
            }
        }
        int U = 5_000_000, Q = 1_000_000, E = 100_000; long H = 30L * 86_400, ttl = 7L * 86_400;
        int[] ue = new int[U]; long[] ut = new long[U]; double[] uv = new double[U];
        for (int i = 0; i < U; i++) { ue[i] = r.nextInt(E); ut[i] = (long) (r.nextDouble() * H); uv[i] = r.nextInt(1000); }
        int[] qe = new int[Q]; long[] qt = new long[Q];
        for (int i = 0; i < Q; i++) { qe[i] = r.nextInt(E); qt[i] = (long) (r.nextDouble() * H); }
        System.out.printf("%n== As-of join: %,d feature updates, %,d labelled rows, %,d entities, TTL 7 days ==%n", U, Q, E);
        for (int round = 0; round < 2; round++) {
            long t0 = System.nanoTime();
            List<TreeMap<Long, Double>> tm = new ArrayList<>(E); for (int i = 0; i < E; i++) tm.add(new TreeMap<>());
            for (int i = 0; i < U; i++) tm.get(ue[i]).put(ut[i], uv[i]);
            long t1 = System.nanoTime(); double s1 = 0; int miss1 = 0;
            for (int i = 0; i < Q; i++) { Map.Entry<Long, Double> en = tm.get(qe[i]).floorEntry(qt[i]); if (en == null || qt[i] - en.getKey() > ttl) miss1++; else s1 += en.getValue(); }
            long t2 = System.nanoTime();
            // sort-merge: sort update and row indexes by time (packed into longs), then one pass
            long[] uk = new long[U]; for (int i = 0; i < U; i++) uk[i] = ut[i] << 23 | i;   // ts < 2^22... fits: 30 days = 2.6M s < 2^22, index < 2^23
            long[] qk = new long[Q]; for (int i = 0; i < Q; i++) qk[i] = qt[i] << 23 | i;
            Arrays.sort(uk); Arrays.sort(qk);
            double[] lastV = new double[E]; long[] lastT = new long[E]; Arrays.fill(lastT, Long.MIN_VALUE);
            double s2 = 0; int miss2 = 0, u = 0;
            for (long k : qk) {
                int qi = (int) (k & ((1 << 23) - 1)); long t = k >>> 23;
                while (u < U && (uk[u] >>> 23) <= t) { int j = (int) (uk[u] & ((1 << 23) - 1)); lastV[ue[j]] = uv[j]; lastT[ue[j]] = ut[j]; u++; }
                int e = qe[qi]; if (lastT[e] == Long.MIN_VALUE || t - lastT[e] > ttl) miss2++; else s2 += lastV[e];
            }
            long t3 = System.nanoTime();
            if (round == 1) {
                System.out.printf("  sorted map per entity: build %,6.0f ms, %,5.2f M rows/s lookup%n", (t1 - t0) / 1e6, Q / ((t2 - t1) / 1e9) / 1e6);
                System.out.printf("  sort-merge, one pass:  %,6.0f ms total, %,5.2f M rows/s end to end%n", (t3 - t2) / 1e6, Q / ((t3 - t2) / 1e9) / 1e6);
                System.out.printf("  same result both ways: %b (%,d rows missing after TTL)%n", s1 == s2 && miss1 == miss2, miss1);
            }
        }
    }
}
```

Real output (JDK 21):

```text
== Online store: 100,000 entities x 50 features; one request reads 1 user + 100 candidates, all 50 features ==
  row per entity:      66,197 requests/s (101 lookups per request)
  key per feature:      5,537 requests/s (5,050 lookups per request)
  same values read both ways: true

== As-of join: 5,000,000 feature updates, 1,000,000 labelled rows, 100,000 entities, TTL 7 days ==
  sorted map per entity: build  4,161 ms,  2.15 M rows/s lookup
  sort-merge, one pass:     705 ms total,  1.42 M rows/s end to end
  same result both ways: true (19,973 rows missing after TTL)
```

- **Layout:** a row per entity served 55,548–71,882 requests a second against 4,554–6,104 for a key per feature: the same 5,050 values, but 101 lookups instead of 5,050. In a remote store each lookup is also network and per-key overhead, so the gap grows. Redis hashes or one serialized vector per key, Cassandra/Bigtable wide rows, DynamoDB items per entity are the usual choices.
- **Batched reads:** group keys by shard and issue one multi-get per shard in parallel; the request's latency is the slowest shard's, so keep shards balanced and replicas hedged (Day 51).
- **As-of join:** the sort-merge pass (sort 6 million timestamps, one scan) took 644–743 ms end to end; just building per-entity sorted maps took 3,244–5,233 ms before any lookup. At warehouse scale the sort-merge is partitioned by entity and runs in parallel; per-row index lookups belong to small interactive requests.
- **Both answers matched** (and 19,973 rows were past the 7-day TTL), which is the check you want before trusting any faster join.

## 12. Deep dive: training-serving skew and consistency
> **In one line:** skew comes from two code paths, two notions of time, or two moments; remove the causes and measure what's left.
>
> **Picture:** two pharmacists reading the same prescription in different handwriting.

- **Causes:** different code for training (SQL) and serving (Java); processing time online vs event time offline (part 3); different defaults for missing values; offline joins using values written later (leakage); online values expired by TTL but offline not; floating-point or encoding differences.
- **Cures:** one definition compiled to both paths; event-time windows online; the same TTL and default logic in the feature server and the training-set builder; log served features and train on the log for the most sensitive models.
- **Measure:** sample (entity, time) pairs, compare the logged online value with the offline value for the same moment, and report a skew rate per feature; alert on drift between the training distribution and today's serving distribution (population stability, KS distance).
- **Online/offline write consistency:** write both stores from the same pipeline output; if the online write fails, retry idempotently (the value carries its event time, and the store keeps the newer one), so a late retry never overwrites a fresher value.

## 13. Failures
> **In one line:** the model must keep answering when features are late, missing or wrong.
>
> **Picture:** the front desk's plan for a lab outage.

| Failure | What happens | Mitigation |
|---|---|---|
| Online store node down | Reads fail for its shard | Replicas, hedged reads, defaults with a "missing" flag the model was trained with |
| Streaming pipeline stuck | Features go stale silently | Freshness SLO alerts; TTLs so stale values become missing, not wrong; fall back to the batch value |
| Bad batch job writes garbage | Every prediction degrades | Validate distributions before materialising; versioned snapshots; one-click rollback |
| Late events | Online counts lag | Event-time windows, watermarks, allowed lateness; logged features for training |
| Backfill with leakage | Offline metrics too good, online worse | Point-in-time joins only; test training-set builder with planted future values |
| Hot entity (a celebrity item) | One shard overloaded | Replicate hot keys, cache in the feature server for a second |
| Schema change in a source | Pipeline breaks or silently miscomputes | Contracts on sources, new feature versions instead of in-place edits |

## 14. Java built-ins used today, explained
> **In one line:** what the simulations and the bench use, and what each costs.
>
> **Picture:** the tools on the lab bench.

| Built-in | Use today | Cost |
|---|---|---|
| `TreeMap.floorEntry(t)` | the as-of lookup: latest update with ts ≤ t | O(log n) |
| `TreeMap.lowerEntry(t)` | strictly earlier (the planted ASOF_STRICT bug uses it where ties should count) | O(log n) |
| `TreeMap.lastEntry()` | the naive "latest value" join | O(log n) |
| `Arrays.sort(Integer[], Comparator)` | the sort-merge join's order (stable, so equal timestamps keep input order) | O(n log n), boxing |
| `Arrays.sort(long[])` | the bench's sort-merge on packed (timestamp, index) longs | O(n log n) dual-pivot quicksort, no boxing |
| `PriorityQueue<long[]>` | each user's timeline of rescoring, payments and flags in time order | O(log n) per event |
| `HashMap<Long, double[]>` vs `HashMap<Long, Double>` | the two online layouts | O(1) per lookup; boxing and 50× more lookups in the second |
| `Random.nextGaussian()` | the risk random walk | O(1) |

## 15. Common mistakes
> **In one line:** joining the present onto the past, and computing things twice.
>
> **Picture:** a historian quoting tomorrow's paper.

1. **Joining the latest feature table onto historical labels:** leakage; offline metrics lie (part 1).
2. **Two implementations of the same feature** (SQL for training, Java for serving): skew.
3. **Processing-time windows online, event-time offline** (part 3).
4. **No TTL:** a dead pipeline serves a week-old value as if it were current.
5. **One key per feature:** 50× more lookups than one row per entity.
6. **One fetch per entity** instead of one batched call per shard.
7. **Streaming everything:** expensive; most features are fine daily.
8. **Daily batch for fraud counters:** blind to bursts (part 2).
9. **Overwriting a value with an older retry:** keep event time with each value and keep the newer.
10. **Editing a feature definition in place:** old models now get different inputs; version it.

## 16. Every-corner checklist
> **In one line:** say these before you finish.
>
> **Picture:** the pharmacy's opening checklist.

- [ ] Entities, feature views, definitions in a registry; versioning and owners.
- [ ] Batch, streaming and on-demand features; freshness per feature.
- [ ] Offline store with event and created time; snapshots vs change log.
- [ ] Point-in-time joins, tie rule, TTL, late data.
- [ ] Online store choice, layout (row per entity per group), batched reads, sizing.
- [ ] One definition for both paths; event-time windows; feature logging.
- [ ] Backfills for new features.
- [ ] Monitoring: freshness, missing rate, drift, skew.
- [ ] Failures: defaults with missing flags, fallbacks, rollbacks.
- [ ] Access control and PII (features are often personal data); deletion on request.

## 17. Interview questions with answers
> **In one line:** 30-second answers.
>
> **Picture:** the data science lead's grilling.

1. **Why a feature store?** Reuse features across teams, compute them once for training and serving (no skew), build leak-free training sets, and serve the latest values fast.
2. **What is a point-in-time join?** For each (entity, timestamp) training row, the latest feature value with event time ≤ that timestamp, missing if older than the TTL. Without it, future information leaks into training.
3. **How does leakage show up?** Offline metrics better than online. In part 1 the naive model scored F1 0.864 offline and 0.766 online; the point-in-time model 0.789 both ways.
4. **Offline vs online store?** Offline: all history, cheap columnar storage, scanned by training jobs. Online: latest values per entity in a key-value store, millisecond reads.
5. **How fresh must features be?** Per feature: seconds for fraud counters (bursts last minutes), hours for slow aggregates; measure it as an SLO.
6. **What causes training-serving skew?** Two code paths, two notions of time, different defaults or TTLs, leakage. Fix with one definition, event time, and logging served features.
7. **Redis, DynamoDB or Cassandra?** Redis for lowest latency when it fits in memory; DynamoDB/Cassandra/Bigtable for larger data and cheaper storage, at a few milliseconds. Either way, one row per entity per feature group and batched reads.
8. **How do you add a new feature for training?** Backfill its history with the same logic over past events, then materialise it online; start logging it once it's served.
9. **How do you handle a missing feature online?** Return a default plus a missing flag the model saw during training; never a silent zero the model never saw.
10. **How do you build a 10-billion-row training set?** A partitioned sort-merge as-of join in Spark over the change log, partitioned by entity, not per-row lookups.

## 18. Scenario-based questions
> **In one line:** what you'd do.
>
> **Picture:** the ML on-call channel.

1. **"Our new fraud model had 0.95 AUC offline and is barely better than the old one in production."** Check for leakage first: were features joined as of the prediction time? Rebuild the training set with point-in-time joins and compare; then check skew between logged online values and offline values.
2. **"Card-testing attacks get through for an hour before we react."** The counters are from an hourly batch; move them to a streaming pipeline with event-time sliding windows and a seconds-level freshness SLO.
3. **"Ranking p99 latency doubled after adding 30 features."** Each feature became its own key; store each feature view as one row per entity and read with one multi-get per shard.
4. **"A pipeline was down for 6 hours and nobody noticed."** Add freshness alerts per feature view and TTLs so stale values become missing (which the model handles) instead of silently old.
5. **"Data scientists say a feature's values differ between their notebook and production."** Two implementations; move the definition into the registry, generate both paths from it, and add a skew monitor.
6. **"A user asked us to delete their data."** Delete their rows from the online store, the offline history and the served-feature log (or anonymise), and keep a deletion list that backfills honour.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-97-practice-problems.md](day-97-practice-problems.md): estimates (online store size, read rate, offline storage), three design exercises with model answers, and six Java problems (an as-of lookup with TTL, a point-in-time join by sort-merge, a sliding window count, what a batch snapshot serves, F1 for a threshold, and a skew rate from late events).
- **Quick revision:**
  - Offline store = history (event time) for training; online store = latest per entity for serving; one definition writes both.
  - As-of join: latest value with ts ≤ row time, missing past the TTL; the naive latest join leaks (offline 0.864, online 0.766 in part 1).
  - Freshness per feature: streaming for fraud counters (bursts caught at 300 s), batch for slow aggregates.
  - Skew: two code paths, processing vs event time (5.48% vs 2.84%), defaults; log served features.
  - Online layout: one row per entity per group, batched multi-gets per shard.
  - Monitor freshness, missing rate, drift and skew; version definitions; backfill new features.
