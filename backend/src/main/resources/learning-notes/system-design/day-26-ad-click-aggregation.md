# System Design Day 26: Design ad click event aggregation (requirements, estimates, API, data model, high-level design with a log, a stream aggregator and an OLAP store, event time vs processing time, tumbling and hopping windows, watermarks and late events measured on 1,000,000 clicks, at-least-once delivery and duplicates measured through 20 crashes, deduplication and committing state with offsets, hot ads and key salting measured on 32 partitions, reconciliation with a batch job, lambda vs kappa, fraud filtering, failures)

**Goal:**
- Design the system that counts **ad clicks per ad per minute** for **10 billion clicks a day**, so advertisers see dashboards within a minute or two and are **billed on exact numbers**.
- Understand the stream-processing ideas this question is really about: **event time** and **windows**, **watermarks** and **late events**, **duplicates** under at-least-once delivery and how to get exactly-once results, and **hot keys**.
- Size it, and handle the follow-ups: reconciliation, replays after a bug, fraud and bot clicks, and the trade-off between freshness and correctness.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 (21.0.13) on 6 Dec 2026 with fixed random seeds, and the real outputs are pasted under it: the estimates; 1,000,000 clicks with realistic network delays put through 1-minute tumbling windows with four watermark settings, plus hopping windows; 2,000,000 clicks through an aggregator that crashes 20 times and re-reads from its last committed offset, with three strategies; and a viral ad on 32 partitions with and without key salting.
- **No Kafka, Flink or OLAP database is used on this machine; nothing was installed.** Their behaviour (Kafka offsets and transactions, Flink watermarks and checkpoints, Druid/ClickHouse/Pinot as OLAP stores) is described from memory, as I know it, not re-read online today.
- Builds on [Day 6](day-06-message-queues-event-driven.md) (queues, delivery guarantees), [Day 4](day-04-databases-at-scale.md) (partitioning) and [Day 22](day-22-leaderboard-and-trending-top-k.md) (top-k and heavy hitters).

---

## 1. The problem
> **In one line:** count clicks per ad per minute, fast enough for dashboards and exactly enough for bills.
>
> **Picture:** a cricket stadium's turnstiles: every click of a turnstile is counted per gate per minute, and the ticket office must agree with the gates at the end of the day.

- Every time a user clicks an ad, the ad server logs an event: `(click_id, ad_id, campaign_id, user_id, time, country, device, ip)`.
- Advertisers want: "clicks for my ad in the last 5 minutes", "per minute today", "top 100 ads in the last hour", filtered by country or device.
- The same numbers decide **how much money** advertisers pay, so double-counting overbills and losing events underbills. That's why "approximately right, quickly" is not enough on its own: there must also be a correct final number.

## 2. Key definitions
> **In one line:** the words of stream processing.
>
> **Picture:** labels on the turnstile counter's control panel.

| Term | Meaning |
|---|---|
| Event time | When the click happened (on the user's device or the ad server). |
| Processing time | When the aggregator sees it; later than event time, sometimes by a lot. |
| Window | A time range that groups events: **tumbling** (fixed, non-overlapping: 12:00-12:01), **hopping/sliding** (fixed length, overlapping: 5 min every 1 min), **session** (ends after a gap). |
| Watermark | The aggregator's claim "I don't expect events older than T any more"; windows ending before T can be emitted. |
| Allowed lateness | How far behind the newest event time the watermark trails. |
| Late event | An event for a window already emitted. |
| At-least-once | Nothing is lost, but some events may be processed twice (after a crash). |
| Exactly-once (results) | Each event affects the result once, even though it may be *read* twice. |
| Offset | A position in a log partition; committing it says "everything before this is done". |
| Hot key | A key (a viral ad) with far more events than others; it overloads one partition. |
| Salting | Splitting a hot key into `key#0..key#n-1` sub-keys and merging their counts later. |
| Lambda architecture | A fast stream path plus a slow batch path that recomputes the truth. |
| Kappa architecture | Only a stream path; recompute by replaying the log. |
| OLAP store | A database built for fast aggregations over many rows (Druid, ClickHouse, Pinot, as I know them). |

## 3. Step 1: requirements
> **In one line:** agree what is counted, how fresh, and how exact.
>
> **Picture:** the stadium's rule sheet.

Functional:
- Ingest click events; count per ad (and campaign) per minute, with filters on a few dimensions (country, device).
- Query: counts over a time range for an ad; top-N ads in the last M minutes.
- Bills use the **final** daily numbers.

Non-functional:
- 10 billion clicks/day, peaks of ~5x the average.
- Dashboard freshness: under ~1-2 minutes. Billing correctness: exact (no double counting, no losses) after reconciliation.
- Raw events kept (e.g. 30 days) to recompute after bugs.
- Highly available ingestion: never drop clicks because the aggregator is down.

Out of scope (say so): the ad serving and auction itself, fraud model training (only the filter hook), user-level analytics.

## 4. Step 2: estimates
> **In one line:** ~116,000 clicks/s average, ~580,000 at peak; 2 TB/day raw; the aggregates are small.
>
> **Picture:** the back of the turnstile log book.

```java
public class AdEstimates {                                                      // back-of-the-envelope numbers for ad click aggregation
    public static void main(String[] a) {
        long clicksPerDay = 10_000_000_000L; double avg = clicksPerDay / 86_400.0, peak = avg * 5;
        System.out.printf("clicks: %,d per day = %,.0f per second on average, ~%,.0f at a 5x peak%n", clicksPerDay, avg, peak);
        long eventBytes = 200; double rawTbDay = clicksPerDay * eventBytes / 1e12;
        System.out.printf("raw events at %d bytes: %.1f TB per day, %.0f TB per 30 days (kept for replay and audits)%n", eventBytes, rawTbDay, rawTbDay * 30);
        long activePerMinute = 300_000; long rowBytes = 64;
        System.out.printf("aggregates: %,d active ads per minute x 1,440 minutes = %,d rows per day, %.1f GB at %d bytes each%n", activePerMinute, activePerMinute * 1_440, activePerMinute * 1_440 * rowBytes / 1e9, rowBytes);
        double perPartition = 10_000; long partitions = (long) Math.ceil(peak / perPartition);
        System.out.printf("stream partitions at ~%,.0f events/s each: %d for the peak (round up to %d for growth)%n", perPartition, partitions, Long.highestOneBit(partitions) * 2);
        System.out.printf("dedupe window of 10 min at the peak: %,.0f event ids x 16 bytes = %.1f GB of state across the cluster%n", peak * 600, peak * 600 * 16 / 1e9);
    }
}
```

Real output (JDK 21):

```text
clicks: 10,000,000,000 per day = 115,741 per second on average, ~578,704 at a 5x peak
raw events at 200 bytes: 2.0 TB per day, 60 TB per 30 days (kept for replay and audits)
aggregates: 300,000 active ads per minute x 1,440 minutes = 432,000,000 rows per day, 27.6 GB at 64 bytes each
stream partitions at ~10,000 events/s each: 58 for the peak (round up to 64 for growth)
dedupe window of 10 min at the peak: 347,222,222 event ids x 16 bytes = 5.6 GB of state across the cluster
```

- The **raw stream** is the big part (2 TB/day): it lives in a partitioned log (Kafka-style) for days and in cheap object storage for a month.
- The **aggregates** are small (tens of GB/day at minute level) and fit an OLAP store easily; roll them up to hours and days for long ranges.
- About **64 partitions** for the peak; the aggregator has one worker per partition (or a few partitions each).
- A dedupe window of 10 minutes at peak is ~5.6 GB of ids across the cluster: fine as partitioned state, not in one process.

## 5. Step 3: the API
> **In one line:** one ingest endpoint and two query endpoints.
>
> **Picture:** the turnstile's input slot and the scoreboard.

```text
POST /v1/clicks                     (from ad servers, batched)  body: [{click_id, ad_id, ts, country, device, ...}]  -> 202 Accepted
GET  /v1/ads/{adId}/clicks?from=2026-12-06T10:00Z&to=...&granularity=minute&country=IN   -> [{minute, count}]
GET  /v1/ads/top?window=60m&n=100&country=IN                                             -> [{adId, count}]
```

- `click_id` is created by the ad server when it renders the click URL: it is the **idempotency key** for deduplication.
- Ingest returns 202 as soon as the event is durably in the log; counting happens asynchronously.

## 6. Step 4: the data model
> **In one line:** raw events in a log and object storage; minute aggregates in an OLAP store keyed by (ad, minute, dimensions).
>
> **Picture:** the raw turnstile tape and the neat per-minute tally sheet.

| Store | Key | Value |
|---|---|---|
| Click log (partitioned by `ad_id`, or salted) | offset | the raw event |
| Raw archive (object storage, Parquet by hour) | date/hour/partition | raw events for replay and batch jobs |
| Aggregates (OLAP) | (ad_id, minute, country, device) | clicks, unique users (approx.), version |
| Top-N cache | (window, country) | the current top list |

- Aggregates are written by **upsert** on the key, so writing the same window twice (after a retry) gives the same row, not a doubled one.

## 7. Step 5: the high-level design
> **In one line:** ad servers → log → stream aggregator (dedupe, window, count) → OLAP store → query service; plus the archive and a daily batch reconciliation.
>
> **Picture:** the turnstiles feed a tape; a clerk tallies the tape per minute; at night an auditor recounts the whole tape.

```text
ad servers ──► ingest API ──► click log (64+ partitions, replicated) ──► stream aggregator ──► OLAP store ──► query API / dashboards
                                  │                                       (filter bots, dedupe click_id,          ▲
                                  │                                        1-min windows by event time,           │
                                  ▼                                        watermark, upsert per window)          │
                            raw archive (object storage) ──► daily batch job (recount, dedupe, fraud rules) ──► corrected rows (billing)
```

- The log decouples ingestion from counting: if the aggregator is down, events wait in the log.
- The stream path gives fresh numbers; the batch path gives the **final** numbers for billing (lambda). Or replay the log through the same stream code (kappa).

## 8. Deep dive: event time, windows and watermarks
> **In one line:** count by when the click happened, emit a window once the watermark passes its end, and decide what to do with clicks that arrive after that.
>
> **Picture:** the clerk closes the 12:00 tally sheet a bit after 12:01, in case a few slow turnstile tapes are still coming.

- Counting by processing time is simple but wrong: a phone that was offline for a minute pushes its clicks into the wrong minute, and a replay of yesterday's log would count everything as "now".
- With event time, the aggregator must guess when a window is complete. A **watermark** = newest event time seen − allowed lateness. Larger lateness: more complete, but later results.

```java
import java.util.*;                                                             // TreeMap, Random, ArrayList

public class WindowsWatermark {
    // 1,000,000 clicks over 10 minutes of event time; network delay: most arrive within 2 s, 2% take 5-60 s (phones offline)
    public static void main(String[] args) {
        Random r = new Random(26); int n = 1_000_000; long[][] ev = new long[n][2];   // {eventTime, arrivalTime} in ms
        for (int i = 0; i < n; i++) {
            long t = (long) (r.nextDouble() * 600_000);
            long delay = r.nextInt(100) < 98 ? (long) (r.nextDouble() * 2_000) : 5_000 + (long) (r.nextDouble() * 55_000);
            ev[i][0] = t; ev[i][1] = t + delay;
        }
        Arrays.sort(ev, Comparator.comparingLong(e -> e[1]));                   // the stream processor sees them in arrival order
        long[] truth = new long[10]; for (long[] e : ev) truth[(int) (e[0] / 60_000)]++;
        System.out.println("1-minute tumbling windows by event time; a window is emitted when the watermark passes its end");
        System.out.println("watermark = max event time seen - allowed lateness; events for an already-emitted window are late");
        for (long lateness : new long[]{0, 2_000, 10_000, 60_000}) {
            long[] counted = new long[10]; boolean[] emitted = new boolean[10]; long maxSeen = 0, late = 0, delaySum = 0; int emits = 0;
            for (long[] e : ev) {
                int w = (int) (e[0] / 60_000);
                if (emitted[w]) late++; else counted[w]++;
                maxSeen = Math.max(maxSeen, e[0]); long wm = maxSeen - lateness;
                for (int k = 0; k < 10; k++) if (!emitted[k] && (k + 1) * 60_000L <= wm) { emitted[k] = true; delaySum += e[1] - (k + 1) * 60_000L; emits++; }
            }
            long maxErr = 0; for (int k = 0; k < 10; k++) if (emitted[k]) maxErr = Math.max(maxErr, truth[k] - counted[k]);
            System.out.printf("  allowed lateness %,6d ms: late (dropped or sent to a fix-up path) %,6d = %.2f%%, worst window undercount %,5d, result ready %,6d ms after the window ends (avg over %d windows)%n",
                lateness, late, 100.0 * late / n, maxErr, emits == 0 ? 0 : delaySum / emits, emits);
        }
        // hopping windows: 5-minute windows every minute: each event counts in 5 windows
        TreeMap<Long, Long> hop = new TreeMap<>();
        for (long[] e : ev) for (long s = (e[0] / 60_000 - 4) * 60_000; s <= e[0]; s += 60_000) if (s >= 0) hop.merge(s, 1L, Long::sum);
        System.out.println("hopping 5-minute windows starting every minute (full windows only):");
        for (var en : hop.entrySet()) if (en.getKey() + 300_000 <= 600_000) System.out.printf("  [%d, %d) min: %,d%n", en.getKey() / 60_000, en.getKey() / 60_000 + 5, en.getValue());
    }
}
```

Real output (JDK 21):

```text
1-minute tumbling windows by event time; a window is emitted when the watermark passes its end
watermark = max event time seen - allowed lateness; events for an already-emitted window are late
  allowed lateness      0 ms: late (dropped or sent to a fix-up path) 23,739 = 2.37%, worst window undercount 2,707, result ready     39 ms after the window ends (avg over 9 windows)
  allowed lateness  2,000 ms: late (dropped or sent to a fix-up path)  9,254 = 0.93%, worst window undercount 1,070, result ready  2,054 ms after the window ends (avg over 9 windows)
  allowed lateness 10,000 ms: late (dropped or sent to a fix-up path)  6,902 = 0.69%, worst window undercount   800, result ready 10,045 ms after the window ends (avg over 9 windows)
  allowed lateness 60,000 ms: late (dropped or sent to a fix-up path)      0 = 0.00%, worst window undercount     0, result ready 60,036 ms after the window ends (avg over 8 windows)
hopping 5-minute windows starting every minute (full windows only):
  [0, 5) min: 500,025
  [1, 6) min: 500,208
  [2, 7) min: 501,020
  [3, 8) min: 500,604
  [4, 9) min: 500,197
  [5, 10) min: 499,975
```

What it shows (98% of clicks arrive within 2 s, 2% take 5-60 s):
- With **no lateness** results come at once (~40 ms after the window ends) but 2.4% of clicks are late; a window can be undercounted by 2,707.
- **2 s** of lateness catches all the normal delay: late events fall to 0.93%, results come ~2 s after the window. **10 s**: 0.69%, ~10 s later. **60 s**: nothing is late, but every result waits a minute (and the last windows aren't emitted yet because the newest event isn't a minute past them).
- No setting is both instant and complete. The usual answer: a short lateness for dashboards (seconds), plus a way to **correct** windows for late events: keep windows open for updates for a while (Flink's allowed lateness, as I know it, re-emits an updated result), or send late events to a side output that the batch job folds in.
- **Hopping windows** (5 min, every 1 min) count each click in 5 windows: the "last 5 minutes" dashboard. They cost 5x the updates; for long ranges, sum the 1-minute tumbling rows instead.

## 9. Deep dive: duplicates and exactly-once results
> **In one line:** the log delivers at least once, so either deduplicate by click id or commit the counts and the read position together.
>
> **Picture:** if the clerk spills coffee and restarts from the last bookmark, he must not tick the same turnstile clicks twice.

```java
import java.util.*;                                                             // HashSet, HashMap, Random

public class DedupeReplay {
    // the aggregator commits its input offset every 5,000 events; it crashes 20 times and re-reads from the last commit (at-least-once)
    public static void main(String[] args) {
        Random r = new Random(7); int n = 2_000_000, ads = 1_000; int[] ad = new int[n]; for (int i = 0; i < n; i++) ad[i] = r.nextInt(ads);
        long[] truth = new long[ads]; for (int x : ad) truth[x]++;
        Set<Integer> crashAt = new HashSet<>(); while (crashAt.size() < 20) crashAt.add(r.nextInt(n));
        for (int mode = 0; mode < 3; mode++) {
            long[] cnt = new long[ads]; Set<Integer> seen = new HashSet<>(); long processed = 0; int committed = 0, i = 0;
            long[] snapshot = new long[ads];                                     // mode 2: counts saved together with the offset
            Set<Integer> crashes = new HashSet<>(crashAt);
            while (i < n) {
                if (crashes.remove(i)) {                                          // crash: lose in-memory progress since the last commit
                    if (mode == 2) cnt = snapshot.clone();
                    i = committed; continue;
                }
                processed++;
                if (mode == 1) { if (seen.add(i)) cnt[ad[i]]++; }                // dedupe by event id
                else cnt[ad[i]]++;
                i++;
                if (i % 5_000 == 0) { committed = i; if (mode == 2) snapshot = cnt.clone(); }
            }
            long total = 0, wrong = 0; for (int k = 0; k < ads; k++) { total += cnt[k]; if (cnt[k] != truth[k]) wrong++; }
            String name = mode == 0 ? "at-least-once, no dedupe" : mode == 1 ? "dedupe by event id" : "counts + offset committed together";
            System.out.printf("  %-36s events read %,d, total counted %,d (truth %,d, %+.3f%%), ads with wrong counts %,d%n", name, processed, total, n, 100.0 * (total - n) / n, wrong);
        }
    }
}
```

Real output (JDK 21):

```text
  at-least-once, no dedupe             events read 2,051,399, total counted 2,051,399 (truth 2,000,000, +2.570%), ads with wrong counts 1,000
  dedupe by event id                   events read 2,051,399, total counted 2,000,000 (truth 2,000,000, +0.000%), ads with wrong counts 0
  counts + offset committed together   events read 2,051,399, total counted 2,000,000 (truth 2,000,000, +0.000%), ads with wrong counts 0
```

What it shows (2,000,000 clicks, a commit every 5,000 events, 20 crashes):
- The aggregator re-read 51,399 events after crashes. **Without dedupe** they were counted twice: +2.57% clicks, and **every one** of the 1,000 ads has a wrong count. That is overbilling.
- **Dedupe by `click_id`** fixes it: a set of ids seen (per window, with a TTL) skips the re-read events. It also removes duplicates that come from the ad server or the client retrying.
- **Committing counts with the offset** (the counts snapshot and the offset saved atomically) also gives exact results: after a crash, both go back to the same point. This is what Flink checkpoints do with Kafka offsets, and what Kafka transactions do for read-process-write, as I know them.
- In practice you want both: checkpoints for the aggregator's own restarts, and `click_id` dedupe for duplicates created **before** the log. And the sink must be idempotent (upsert by window key), or a retried write doubles the row.

## 10. Deep dive: hot ads and partitioning
> **In one line:** partition by ad id so one worker owns each ad's counts, and split a viral ad's key so it doesn't melt one partition.
>
> **Picture:** one gate where the whole crowd wants to enter: open 8 turnstiles for that gate and add their counts.

```java
import java.util.*;                                                             // Random

public class HotKeySalting {
    // 32 partitions; 1,000,000 clicks; one viral ad gets 30% of all clicks, the rest are spread over 100,000 ads
    public static void main(String[] args) {
        Random r = new Random(3); int parts = 32, n = 1_000_000;
        for (int salts : new int[]{1, 8, 32}) {
            long[] load = new long[parts]; long[] perSalt = new long[salts];
            for (int i = 0; i < n; i++) {
                int ad = r.nextInt(100) < 30 ? 42 : 1_000 + r.nextInt(100_000);
                int salt = ad == 42 ? r.nextInt(salts) : 0;                      // only the hot key is split
                String key = salt == 0 && ad != 42 ? "ad" + ad : "ad" + ad + "#" + salt;
                load[Math.floorMod(key.hashCode(), parts)]++;
                if (ad == 42) perSalt[salt]++;
            }
            long max = Arrays.stream(load).max().getAsLong(); double avg = n / (double) parts;
            System.out.printf("  hot ad split into %2d sub-keys: busiest partition %,7d events = %.1fx the average (%,.0f); merge step adds %d partial counts per window%n", salts, max, max / avg, avg, salts);
        }
    }
}
```

Real output (JDK 21):

```text
  hot ad split into  1 sub-keys: busiest partition 333,089 events = 10.7x the average (31,250); merge step adds 1 partial counts per window
  hot ad split into  8 sub-keys: busiest partition  76,251 events = 2.4x the average (31,250); merge step adds 8 partial counts per window
  hot ad split into 32 sub-keys: busiest partition  48,253 events = 1.5x the average (31,250); merge step adds 32 partial counts per window
```

What it shows (32 partitions, one ad with 30% of all clicks):
- Without salting, the partition holding the viral ad gets **10.7x** the average load: that one worker falls behind and the whole pipeline's watermark waits for it.
- Splitting the hot key into **8 sub-keys** brings the busiest partition to 2.4x; **32** to 1.5x (hashing 32 sub-keys onto 32 partitions isn't perfectly even). The price: a second, small step that merges the sub-key counts per window.
- Detect hot keys with a heavy-hitter sketch ([Day 22](day-22-leaderboard-and-trending-top-k.md)) or a config list, and salt only those; salting every key multiplies the merge work for nothing.
- Pre-aggregate **before** the network: each ingest node sums clicks per (ad, minute) for a second and sends one partial count, not every event (a "combiner").

## 11. Deep dive: reconciliation, lambda and kappa
> **In one line:** the stream gives fast numbers; a recount from the raw archive gives the numbers you bill on.
>
> **Picture:** the auditor recounts the turnstile tape at night and corrects the tally sheet.

- **Lambda:** stream path for freshness, a daily batch job (Spark-style) over the raw archive for the final counts: full dedupe, late events included, fraud rules applied. Two code bases that must agree: the classic downside.
- **Kappa:** only the stream code; to fix a bug or recompute, replay the log (or the archive) through a new version of the job into a new table, then switch. One code base; needs long log retention and a fast replay.
- Either way, publish a **"final" flag** per day: dashboards may change for a few hours; invoices use only final numbers. Compare stream and batch totals daily and alert on a difference above a threshold.

## 12. Deep dive: fraud and bot clicks
> **In one line:** filter obvious bots in the stream, apply heavier rules in the batch, and never bill a click twice.
>
> **Picture:** a guard at the gate stopping someone who walks through the turnstile 50 times a minute.

- Stream rules: known bot user agents and data-centre IP ranges, more than N clicks per user/IP per ad per minute, clicks with no matching impression.
- Batch rules: patterns over hours (click farms), models; the batch result **corrects** the billable counts.
- Keep both "raw clicks" and "billable clicks"; advertisers often see both.

## 13. Deep dive: the query side
> **In one line:** an OLAP store with minute rows, rolled up to hours and days, plus a cache for the top lists.
>
> **Picture:** the scoreboard reading from neat tally sheets, not from the tape.

- Store minute rows for a few days, hour rows for months, day rows for years (rollups).
- Range queries sum rows; "last 5 minutes" sums 5 minute rows (or reads a hopping window).
- Top-N per window is computed by the aggregator (a heap per window) or by the OLAP store, cached for a few seconds.

## 14. Failures
> **In one line:** buffer in the log, restart from checkpoints, and replay what was wrong.
>
> **Picture:** the tape keeps rolling even if the clerk is out for lunch.

| Failure | What happens |
|---|---|
| Aggregator worker crash | another takes its partitions; restores the last checkpoint (counts + offsets) and re-reads; dedupe/upserts keep results exact |
| OLAP store down | the aggregator buffers or retries upserts; the log holds events; dashboards show stale data with a timestamp |
| A slow partition (hot key, bad node) | the watermark waits for the slowest partition; alert on consumer lag; salt hot keys; idle partitions must not hold the watermark back (idleness timeouts, as I know them in Flink) |
| A bug in the counting code | fix, replay from the archive into a new table, compare, switch |
| Clock skew on ad servers | event times in the future or far past: clamp or route to a side output; use the server's receive time as a sanity check |
| Region outage | ingestion in each region with its own log; aggregate per region and merge, or replicate logs to a central region |

## 15. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the turnstile counter.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Arrays.sort(long[][], Comparator)` | a merge sort (TimSort) on object arrays; stable | sort the events by arrival time by hand | O(n log n) |
| `TreeMap.merge(key, 1L, Long::sum)` | a red-black tree lookup; inserts 1 or adds 1 to the old value | `map.put(k, map.getOrDefault(k, 0L) + 1)` | O(log n) |
| `HashSet.add(x)` returning false for a duplicate | hashes x into a bucket; returns false if an equal element is there | `if (!set.contains(x)) { set.add(x); ... }` | O(1) average |
| `long[].clone()` | copies the array (a shallow copy, fine for primitives) | `Arrays.copyOf(a, a.length)` | O(n) |
| `String.hashCode()` + `Math.floorMod(h, parts)` | `s[0]·31^(n−1) + ... + s[n−1]` in int arithmetic; `floorMod` keeps the result in [0, parts) even for negative hashes | `((h % p) + p) % p` | O(length) |
| `Long.highestOneBit(x)` | the highest power of two ≤ x (bit tricks) | a loop doubling from 1 | O(1) |

## 16. Common mistakes
> **In one line:** the ways this design goes wrong in interviews and in production.
>
> **Picture:** the stadium's incident book.

1. **Counting by processing time.** Wrong minutes for delayed events and nonsense during replays.
2. **Waiting forever for late events** (results never come) or **not handling them at all** (silent undercount).
3. **Assuming the queue is exactly-once.** Crashes re-deliver; without dedupe or checkpointed state, bills go up.
4. **A non-idempotent sink** (`count = count + x` on retry).
5. **Partitioning by ad and ignoring hot ads.** One worker falls behind and holds back everyone's watermark.
6. **Writing every click to the database.** 580,000 writes/s; aggregate first.
7. **No raw archive.** Without it you can't recompute after a bug.
8. **Billing from the real-time numbers.** Bill from reconciled, final numbers.
9. **Salting every key.** Extra merge work for no benefit.
10. **Hopping windows for long ranges.** Sum tumbling minutes instead.

## 17. Every-corner checklist
> **In one line:** questions to answer before saying "done".
>
> **Picture:** the stadium manager's checklist.

- Event time or processing time? How late can events be, and what happens to later ones?
- Where can duplicates come from (client retries, ad servers, the log, the sink), and what removes each?
- What is the idempotency key, and where is it created?
- Partitioning key, hot keys, partition count for the peak, consumer lag alerts.
- Checkpoints: what state, how often, how long a restore takes.
- Real-time vs final numbers; when a day becomes final; reconciliation alerts.
- Retention: log, archive, minute/hour/day rollups.
- Fraud filtering in the stream and in the batch.
- Replays: how to recompute a day without double counting.

## 18. Interview questions with answers
> **In one line:** short answers that show you've built pipelines.
>
> **Picture:** the whiteboard round.

1. **Why a log (Kafka) in the middle?** It absorbs peaks, keeps events durable while the aggregator is down, and allows replays.
2. **Event time vs processing time?** Count by event time for correctness; processing time only for "how far behind are we".
3. **What is a watermark?** A moving "no events older than T expected"; windows ending before T are emitted. Lateness trades freshness against completeness.
4. **What do you do with late events?** Update the window if it's still open for corrections, else send them to a side output and let the batch job include them.
5. **How do you get exactly-once counts?** Dedupe by click id, checkpoint counts together with offsets, and write idempotently (upsert by window key).
6. **How do you handle a viral ad?** Detect hot keys, split them into sub-keys, pre-aggregate, merge per window.
7. **Lambda or kappa?** Lambda when the batch path already exists or rules differ (fraud); kappa when one code base and replays are enough.
8. **How fresh can dashboards be?** Seconds to a minute (window length + lateness + write time); bills are final after reconciliation.
9. **How do you compute top 100 ads in the last hour?** Per-minute counts per ad; a heap over the sum of the last 60 minutes, or a heavy-hitters sketch at scale; cache the result.
10. **How do you count unique users per ad?** HyperLogLog sketches per window (mergeable across minutes), approximate within ~1-2%.
11. **Where do you store aggregates?** An OLAP store with minute rows and rollups; time-partitioned.
12. **How do you recompute after a bug?** Replay the archive through the fixed job into a new table, compare with the old, switch atomically.

## 19. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **An advertiser says he was billed for 3% more clicks than his own logs show.** Duplicates after aggregator restarts; add click-id dedupe and checkpointed offsets; recompute from the archive and credit him.
2. **Dashboards froze for every ad during a celebrity campaign.** One hot partition held back the watermark; salt the hot ad and alert on per-partition lag.
3. **Counts for 23:59 keep changing the next morning.** Late events from offline phones; mark days final after a cut-off and show "provisional" before that.
4. **After a deploy, the job replayed 2 hours of the log and doubled those counts.** The offset reset with a non-idempotent sink; use upserts by window key and restore from the checkpoint.
5. **The batch total is 0.5% lower than the stream total every day.** The batch job filters bots the stream doesn't; that's expected; show both "raw" and "billable".
6. **A region's ad servers had a clock 10 minutes ahead.** Their clicks landed in future windows; clamp event times to the receive time ± a limit and alert.
7. **Query latency grew with 2 years of minute rows.** Add hour and day rollups and drop minute rows after a few days.
8. **The dedupe state is too big for memory.** Keep ids only for the dedupe window (TTL), partition it with the stream, use RocksDB-style state on disk, or a Bloom filter with exact checks for positives.

## 20. Practice tasks
> **In one line:** the 12-problem set is [day-26-practice-problems.md](day-26-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A (estimates), Part B (designs with model answers) and Part C (Java: tumbling windows by event time, a watermark with allowed lateness, hopping windows, dedupe with a TTL, checkpoint and replay, merging salted partial counts).

## 21. Quick revision
> **In one line:** the pipeline on one card.
>
> **Picture:** the sticky note on the clerk's desk.

- Ad servers → log → stream aggregator → OLAP; raw archive → batch reconciliation for billing.
- Count by event time in windows; watermark = newest event time − lateness; plan for late events.
- At-least-once delivery: dedupe by click id, checkpoint state with offsets, upsert results.
- Partition by ad; salt hot ads; pre-aggregate.
- Real-time numbers are provisional; bills use final, reconciled numbers; keep raw events for replays.
