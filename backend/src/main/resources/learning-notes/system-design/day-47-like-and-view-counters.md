# System Design Day 47: Like and View Counters at Scale (counting billions of views and likes a day, on videos where one can take thousands of increments a second: a hot counter measured with 8 threads, where a LongAdder was 41–60 ms against 601–629 ms for one AtomicLong and a lock-based counter was the slowest; adding up in memory, which cut store writes to a quarter with a 1 s flush and turned a top video's 262,474 writes into 60; likes kept exact by counting (user, video) rows, where a plain +1/−1 counter ended 1,232 too high after retries and double taps; and a stream consumer that lost or doubled exactly 10,000 views after 20 crashes unless counts and offsets were saved together)

**Goal:**
- Design the counters behind "1.2M views" and "35K likes" for a site with hundreds of millions of daily users: take the increments, keep likes exact per user, show counts fast, and survive hot videos and crashes.
- Know the three choices that matter: **where increments are added up** (in memory, in a stream, in the database), **which counts must be exact** (likes, per user) and which may be approximate or late (views), and **how a crash affects the count** (lost, doubled, or exact).
- Ready for: "Design YouTube's view counter", "Design a like button for Instagram", "What happens when a video goes viral?", "How do you avoid double counting?", "Why does the view count freeze at 301?", "How do you count across regions?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share (some of the timed runs overlapped with my own test runs). Users, videos, retries and crashes are simulated with assumed numbers; no database, cache or message log was used. Real products (YouTube, Instagram, Kafka, Redis, Cassandra) are described as I know them, not run.
- Four programs print the same output every run (seeded): `CounterEstimates`, `WriteCoalescing`, `LikeDedupe`, `ReplayCrash`. Each gave the same md5 on 3 runs.
- `HotCounter` is timed; its ranges come from 7 runs (6 before the build plus the one pasted). The timings varied a lot between runs, so read the order of magnitude, not the exact number.
- **Three things a run showed me:**
  - **Splitting one counter only helps if the parts are on different cache lines.** Eight `AtomicLong`s side by side in one array took 653–1,096 ms, no faster than one `AtomicLong` (601–629 ms); spaced 128 bytes apart they took 32–179 ms. `LongAdder` does that spacing for you. The same idea, at the database level, is sharding a hot row.
  - **Batching helps hot items and barely helps rare ones.** With a 1 s flush the store got 512,177 writes for 2,000,000 views: the top video went from 262,474 writes to 60, but most of the remaining writes are long-tail videos seen once per second at most.
  - **Where you save the offset decides the error.** Commit first and every crash loses its batch (−10,000 over 20 crashes); write first and every crash replays it (+10,000). Only saving counts and offset in one transaction gave exactly 100,000.
- Builds on system design [Day 6](day-06-message-queues-event-driven.md) (queues), [Day 22](day-22-leaderboard-and-trending-top-k.md) (top-k), [Day 26](day-26-ad-click-aggregation.md) (aggregating clicks), [Day 24](day-24-distributed-key-value-store.md) (key-value stores); backend [Day 49](../backend/day-49-probabilistic-data-structures.md) (HyperLogLog for unique viewers).

---

## 1. The problem
> **In one line:** count every view and like, show the numbers quickly everywhere, and never let one user's like count twice.
>
> **Picture:** a stadium's turnstiles and a show of hands. Turnstiles click millions of times (views): a few clicks lost or late don't matter, but the total should be right by tomorrow. The show of hands (likes) must be exact per person: one hand each, and you can put it down again.

- **Views:** every play that counts (as I know it, sites require a minimum watch time and filter bots) adds 1 to the video's view count.
- **Likes:** a user likes or unlikes a video; the count changes by exactly 1 each time, and the button must show *this user's* state correctly.
- **Reads:** the counts appear on the watch page, in search results, in lists and in creator dashboards, far more often than they change.

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** labels on the turnstiles.

| Term | Meaning |
|---|---|
| Hot key / hot row | one counter receiving a large share of all updates (a viral video) |
| Contention | many writers waiting for the same lock, row or cache line |
| Sharded counter | one logical counter split into N parts; writes go to one part, reads add them up |
| Write coalescing / batching | adding increments up in memory and writing the sum every so often |
| Flush interval | how often the batch is written; also the worst staleness and the most you can lose in a crash |
| Edge row | a row (user, video) that records the like itself, not just the count |
| Idempotent | doing it twice has the same effect as once |
| Offset | a consumer's position in a log partition (Kafka style) |
| At-least-once / at-most-once / exactly-once (effect) | after a crash, events may be repeated / may be lost / affect the result exactly once |
| Reconciliation | recounting from the source of truth (events or like rows) to repair a drifting counter |
| G-counter | a counter replicated across regions where each region keeps its own part and merging takes the maximum per part (a CRDT) |
| False sharing | different variables on the same CPU cache line, so writes to one slow writes to the other |

## 3. Step 1: requirements
> **In one line:** decide what must be exact, what may be late, and how late.
>
> **Picture:** the referee's rulebook before kick-off.

**Functional:**
- Record a view (after it qualifies) and a like or unlike.
- Show counts for one video and for lists of videos; show whether *I* liked it.
- Creators see counts over time (per hour, per day).

**Non-functional:**
- Writes: peak hundreds of thousands of views a second; a viral video may take thousands a second alone.
- Likes are exact per user and survive retries; counts may be a few seconds behind.
- View counts may lag (seconds to minutes) and be corrected later; they must not be inflated by bots or double counted on crashes.
- Reads: about a million a second at peak, at low latency.
- Available: losing the counter service must not break video playback.

**Out of scope here:** recommendation, ads billing (which needs stricter exactly-once accounting, see [Day 26](day-26-ad-click-aggregation.md)).

## 4. Step 2: estimates
> **In one line:** the numbers tell you that the average is easy and the hot video is the problem.
>
> **Picture:** counting cars on the motorway, then looking at the one jammed exit.

```java
public class CounterEstimates {
    public static void main(String[] a) {
        double dau = 500e6, viewsPerUser = 20, likeShare = 0.04, peakFactor = 3;   // assumptions for a large video site
        double views = dau * viewsPerUser, likes = views * likeShare;
        double vps = views / 86400, lps = likes / 86400;
        System.out.printf("assumptions: %,.0f daily users, %.0f views each, %.0f%% of views get a like, peak = %.0f x average%n", dau, viewsPerUser, likeShare * 100, peakFactor);
        System.out.printf("views: %,.0f a day = %,.0f/s average, %,.0f/s peak%n", views, vps, vps * peakFactor);
        System.out.printf("likes: %,.0f a day = %,.0f/s average, %,.0f/s peak%n", likes, lps, lps * peakFactor);
        double viralShare = 0.02;                                                // one video can take 2% of all views during a big event
        System.out.printf("one viral video at %.0f%% of peak views: %,.0f increments/s on ONE counter%n", viralShare * 100, vps * peakFactor * viralShare);
        double rowWritesPerSec = 1000;                                           // what one hot database row can take, as an assumption
        System.out.printf("if one row takes about %,.0f updates/s: %,.0f shards for that video, or batch in memory first%n", rowWritesPerSec, Math.ceil(vps * peakFactor * viralShare / rowWritesPerSec));
        double flushSec = 5, hot = vps * peakFactor * viralShare;
        System.out.printf("adding up in memory and flushing every %.0f s: the viral video's row gets 1 write per %.0f s instead of %,.0f/s; rare videos gain little (see WriteCoalescing)%n", flushSec, flushSec, hot);
        double likeRow = 40;                                                     // user id, video id, time, plus index overhead
        System.out.printf("like rows (one per user per video, needed for 'did I like it?' and unlike): %,.0f a day x %.0f B = %,.0f GB/day, %,.1f TB/year%n", likes, likeRow, likes * likeRow / 1e9, likes * likeRow * 365 / 1e12);
        double eventBytes = 100;
        System.out.printf("raw view events kept 7 days for recounts: %,.1f TB%n", views * eventBytes * 7 / 1e12);
        double reads = views * 3;                                                // the count is shown on the watch page, in lists and search
        System.out.printf("count reads: %,.0f/s peak; served from cache, the counter store sees only misses%n", reads / 86400 * peakFactor);
    }
}
```

Real output (JDK 21):

```text
assumptions: 500,000,000 daily users, 20 views each, 4% of views get a like, peak = 3 x average
views: 10,000,000,000 a day = 115,741/s average, 347,222/s peak
likes: 400,000,000 a day = 4,630/s average, 13,889/s peak
one viral video at 2% of peak views: 6,944 increments/s on ONE counter
if one row takes about 1,000 updates/s: 7 shards for that video, or batch in memory first
adding up in memory and flushing every 5 s: the viral video's row gets 1 write per 5 s instead of 6,944/s; rare videos gain little (see WriteCoalescing)
like rows (one per user per video, needed for 'did I like it?' and unlike): 400,000,000 a day x 40 B = 16 GB/day, 5.8 TB/year
raw view events kept 7 days for recounts: 7.0 TB
count reads: 1,041,667/s peak; served from cache, the counter store sees only misses
```

- **The average is modest:** about 347,000 views a second at peak spread over millions of videos is a normal load for a partitioned store.
- **The hot video is the problem:** 2% of peak traffic is about 6,944 increments a second on one key. If one row takes about 1,000 updates a second (an assumption; it depends on the database and the disk), that's 7 shards or an in-memory batch.
- **Likes need storage, not just a number:** to answer "did I like it?" and to make unlike exact you keep one row per (user, video): 16 GB a day, 5.8 TB a year here.
- **Reads dominate:** about a million a second. Cache the counts; the counter store should see mostly writes.

## 5. Step 3: the API
> **In one line:** a few endpoints; the like ones are idempotent by design.
>
> **Picture:** the buttons on the remote.

```text
POST /videos/{id}/views              {sessionId, watchedSec}        -> 202 Accepted (counted later)
PUT  /videos/{id}/likes/me                                           -> 200 {liked: true,  likes: 35012}
DELETE /videos/{id}/likes/me                                         -> 200 {liked: false, likes: 35011}
GET  /videos/{id}/counts                                             -> {views: 1203456, likes: 35012, likedByMe: true}
GET  /counts?ids=a,b,c                                               -> batch for lists and search results
```

- **PUT and DELETE, not POST "toggle":** "set my like to on" can be repeated safely; "toggle" repeated twice undoes itself. That alone fixes double taps.
- **Views return 202:** the client doesn't wait for the count to change.
- **The like response returns the new count** from the write path, so the user sees their own change at once (read-your-writes), even if lists are a few seconds behind.

## 6. Step 4: the data model
> **In one line:** events and like rows are the truth; counters are a fast copy that can be rebuilt.
>
> **Picture:** the ledger and the scoreboard: the ledger proves the score, the scoreboard is what people look at.

| Table / stream | Key | Columns | Notes |
|---|---|---|---|
| `view_events` (log) | partition by video id | video, session, user (if signed in), time, watched seconds | kept for days for recounts and fraud checks |
| `likes` | (video id, user id) | liked_at | unique key: one row per user per video; also indexed by (user, time) for "my liked videos" |
| `counts` | video id (+ shard) | views, likes, updated_at | the scoreboard; may be sharded for hot videos |
| `counts_hourly` | (video id, hour) | views, likes | for creator charts |
| `consumer_offsets` | (consumer group, partition) | offset | stored **with** `counts` when exactness matters (section 11) |

## 7. Step 5: the high-level design
> **In one line:** views flow through a log and are added up in batches; likes write a row and bump the count in the same step; reads come from a cache.
>
> **Picture:** two lanes at the toll: a fast lane with a counter that clicks in bundles (views), and a staffed lane where each car is checked (likes).

```text
 views:  client -> API -> view_events log (partitioned by video) -> aggregator (adds up per video, 1-5 s) -> counts store
                                                                         \-> counts_hourly, fraud filter
 likes:  client -> API -> likes table (insert-if-absent / delete-if-present) -> +1/-1 on counts in the same transaction
                                                                              (or a change stream that applies it)
 reads:  client -> API -> counts cache (short TTL, or updated by the aggregator) -> counts store on a miss
 repair: nightly job recounts likes rows and view events -> fixes counts
```

- **Partition by video id** so all events of a video reach the same aggregator, which can add them up in memory.
- **A very hot video** can still overload one partition; split its key into `videoId#0..N-1` (random suffix) and add the parts when reading (section 8).
- **Likes stay on the synchronous path**, because the user expects to see their own like and the unique key is what makes it exact (section 10).

## 8. Deep dive: one hot counter (timed)
> **In one line:** many writers on one counter wait for each other; splitting the counter into parts that don't share a cache line or a row removes the wait.
>
> **Picture:** one turnstile with a queue, against eight turnstiles whose clicks are added at the end of the day.

```java
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// 8 threads add 1 to the SAME counter 40 million times in total. Which counter survives a hot key?
public class HotCounter {
    static final int THREADS = 8, PER = 5_000_000;
    interface Inc { void inc(int thread); long sum(); }
    static long run(Inc c) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1); Future<?>[] f = new Future<?>[THREADS];
        for (int t = 0; t < THREADS; t++) { int id = t; f[t] = ex.submit(() -> { go.await(); for (int i = 0; i < PER; i++) c.inc(id); return null; }); }
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> x : f) x.get(); long ms = (System.nanoTime() - t0) / 1_000_000;
        ex.shutdown(); return ms;
    }
    static void show(String name, Inc c) throws Exception {
        run(c); run(c);                                                          // warm-up rounds
        long best = Long.MAX_VALUE; long before = c.sum();
        for (int r = 0; r < 3; r++) best = Math.min(best, run(c));
        long added = c.sum() - before;
        long lost = 3L * THREADS * PER - added;
        System.out.printf("  %-44s %5d ms  (%,5.0f M increments/s), lost: %s%n", name, best, THREADS * (double) PER / best / 1000, lost == 0 ? "0" : String.format("%,d of %,d (%.0f%%)", lost, 3L * THREADS * PER, 100.0 * lost / (3L * THREADS * PER)));
    }
    static class Plain { volatile long v; }
    public static void main(String[] a) throws Exception {
        System.out.println(THREADS + " threads x " + String.format("%,d", PER) + " increments, best of 3 after 2 warm-ups:");
        Plain p = new Plain();
        show("volatile long, v++ (read, add, write)", new Inc() { public void inc(int t) { p.v++; } public long sum() { return p.v; } });
        Object lock = new Object(); long[] s = {0};
        show("synchronized block", new Inc() { public void inc(int t) { synchronized (lock) { s[0]++; } } public long sum() { synchronized (lock) { return s[0]; } } });
        AtomicLong al = new AtomicLong();
        show("one AtomicLong", new Inc() { public void inc(int t) { al.incrementAndGet(); } public long sum() { return al.get(); } });
        AtomicLongArray adj = new AtomicLongArray(THREADS);
        show("8 shards side by side (same cache lines)", new Inc() { public void inc(int t) { adj.incrementAndGet(t); } public long sum() { long x = 0; for (int i = 0; i < THREADS; i++) x += adj.get(i); return x; } });
        AtomicLongArray pad = new AtomicLongArray(THREADS * 16);
        show("8 shards, 128 bytes apart", new Inc() { public void inc(int t) { pad.incrementAndGet(t * 16); } public long sum() { long x = 0; for (int i = 0; i < THREADS; i++) x += pad.get(i * 16); return x; } });
        LongAdder ad = new LongAdder();
        show("LongAdder", new Inc() { public void inc(int t) { ad.increment(); } public long sum() { return ad.sum(); } });
    }
}
```

Real output (JDK 21):

```text
8 threads x 5,000,000 increments, best of 3 after 2 warm-ups:
  volatile long, v++ (read, add, write)          828 ms  (   48 M increments/s), lost: 88,899,006 of 120,000,000 (74%)
  synchronized block                            6341 ms  (    6 M increments/s), lost: 0
  one AtomicLong                                 619 ms  (   65 M increments/s), lost: 0
  8 shards side by side (same cache lines)       949 ms  (   42 M increments/s), lost: 0
  8 shards, 128 bytes apart                      166 ms  (  241 M increments/s), lost: 0
  LongAdder                                       60 ms  (  667 M increments/s), lost: 0
```

Ranges over 7 runs (6 before the build plus the one above):

| Counter | Time for 40 M increments (8 threads) | Lost increments |
|---|---|---|
| `volatile long`, `v++` | 782–953 ms | 71–78% of the 120 M added over the 3 timed rounds |
| `synchronized` block | 3,692–10,289 ms | 0 |
| one `AtomicLong` | 601–629 ms | 0 |
| 8 `AtomicLong`s side by side | 653–1,096 ms | 0 |
| 8 `AtomicLong`s 128 bytes apart | 32–179 ms | 0 |
| `LongAdder` | 41–60 ms | 0 |

- **`v++` is three steps** (read, add, write); two threads interleave and one update disappears. Most of the increments were lost in every run. `volatile` makes each read and write visible, not the three steps atomic.
- **The lock was the slowest** in every run: every increment takes and releases the lock, and threads park and wake. One `AtomicLong` (a compare-and-swap loop on one cache line) was faster but still serial: every CPU fights for the same 64 bytes.
- **Sharding needs real separation:** 8 counters in a plain array sit on one or two cache lines, so every write still invalidates the others' copy (false sharing): no faster than one counter. 128 bytes apart, each thread writes its own line. `LongAdder` keeps padded cells per contending thread and adds them up on `sum()`, as I know it.
- **The same pattern at the database level:** one row = one cache line. Split a hot counter row into N rows (`video#0` ... `video#N-1`), add to a random one, sum them on read (and cache the sum). Reads get N times more expensive, so only hot videos should be split.

## 9. Deep dive: adding up before writing
> **In one line:** keep a map of counts per video in memory and write the sums every interval: fewer writes, at the price of staleness and a window you can lose.
>
> **Picture:** the turnstile operator writes "+412" on the board every minute instead of walking to the board for every click.

```java
import java.util.*;

// 2,000,000 view events over 60 s for 200,000 videos (a few are very popular). How many store writes, how stale, how much lost in a crash?
public class WriteCoalescing {
    public static void main(String[] a) {
        int n = 2_000_000, videos = 200_000; Random r = new Random(47);
        double[] cdf = new double[videos]; double tot = 0;
        for (int i = 0; i < videos; i++) { tot += 1.0 / Math.pow(i + 1, 1.1); cdf[i] = tot; }   // Zipf-like popularity
        int[] vid = new int[n]; long[] tMs = new long[n];
        for (int i = 0; i < n; i++) { int k = Arrays.binarySearch(cdf, r.nextDouble() * tot); vid[i] = k < 0 ? -k - 1 : k; tMs[i] = (long) i * 60_000 / n; }
        long top = 0; int[] cnt = new int[videos]; for (int v : vid) cnt[v]++; for (int c : cnt) top = Math.max(top, c);
        int distinct = 0; for (int c : cnt) if (c > 0) distinct++;
        System.out.printf("%,d events, %,d distinct videos watched, the top video got %,d (%.1f%%)%n", n, distinct, top, 100.0 * top / n);
        System.out.println("flush every  | store writes | writes/event | worst staleness | lost if the process dies just before a flush");
        for (long flush : new long[]{0, 100, 1_000, 5_000, 30_000}) {
            Map<Integer, Integer> buf = new HashMap<>(); long writes = 0, next = flush, maxLost = 0; long pending = 0;
            for (int i = 0; i < n; i++) {
                if (flush == 0) { writes++; continue; }
                while (tMs[i] >= next) { writes += buf.size(); maxLost = Math.max(maxLost, pending); buf.clear(); pending = 0; next += flush; }
                buf.merge(vid[i], 1, Integer::sum); pending++;
            }
            writes += buf.size(); maxLost = Math.max(maxLost, pending);
            System.out.printf("  %-9s   | %,12d | %12.4f | %15s | %,d views%n", flush == 0 ? "never" : flush + " ms", writes, (double) writes / n, flush == 0 ? "0" : flush + " ms", maxLost);
        }
        System.out.println("hot video only: with a 1 s flush its counter is written 60 times instead of " + String.format("%,d", top));
    }
}
```

Real output (JDK 21):

```text
2,000,000 events, 123,975 distinct videos watched, the top video got 262,474 (13.1%)
flush every  | store writes | writes/event | worst staleness | lost if the process dies just before a flush
  never       |    2,000,000 |       1.0000 |               0 | 0 views
  100 ms      |      810,911 |       0.4055 |          100 ms | 3,334 views
  1000 ms     |      512,177 |       0.2561 |         1000 ms | 33,334 views
  5000 ms     |      337,763 |       0.1689 |         5000 ms | 166,667 views
  30000 ms    |      175,935 |       0.0880 |        30000 ms | 1,000,000 views
hot video only: with a 1 s flush its counter is written 60 times instead of 262,474
```

- **The flush interval is three things at once:** how many writes you save, how stale the count is, and how many views a crash before the flush loses. 1 s: a quarter of the writes, 1 s stale, up to 33,334 views at risk in this stream.
- **Hot videos benefit most:** the top video (13.1% of views) was written 60 times in a minute instead of 262,474. The long tail doesn't compress: a video seen once in a second is still one write.
- **Don't lose the window:** consume from a log and commit the offset only after the flush (section 11), so a crash replays instead of losing. The in-memory map is then just a cache of the log.
- **Bound memory too:** flush when the map reaches a size limit, not only on a timer.

## 10. Deep dive: likes that stay exact
> **In one line:** count a like when the (user, video) row is created and an unlike when it's deleted; never count requests.
>
> **Picture:** a guest list: adding a name that's already there changes nothing, so the head count stays right.

```java
import java.util.*;

// 1,000 users press like/unlike on 50 videos 200,000 times. Clients retry 3% of requests and double-tap 2%.
public class LikeDedupe {
    public static void main(String[] a) {
        Random r = new Random(4747); int users = 1000, videos = 50, actions = 200_000;
        Set<Long> truth = new HashSet<>();                                        // what users intended: (user, video) liked
        long naive = 0; long[] naivePer = new long[videos];                       // +1 / -1 for every request received
        Set<Long> edges = new HashSet<>(); long[] edgeCount = new long[videos];   // unique (user, video) rows: insert only if absent
        Set<String> seenReq = new HashSet<>(); long reqDup = 0;
        long sent = 0;
        for (int i = 0; i < actions; i++) {
            int u = r.nextInt(users), v = r.nextInt(videos); long key = (long) u * videos + v;
            boolean like = !truth.contains(key);                                  // the button shows the current state; pressing toggles it
            if (like) truth.add(key); else truth.remove(key);
            int copies = 1 + (r.nextDouble() < 0.03 ? 1 : 0) + (r.nextDouble() < 0.02 ? 1 : 0);   // a retry and/or a double tap
            String req = "r" + i;
            for (int c = 0; c < copies; c++) {
                sent++;
                naive += like ? 1 : -1; naivePer[v] += like ? 1 : -1;
                if (like) { if (edges.add(key)) edgeCount[v]++; } else { if (edges.remove(key)) edgeCount[v]--; }
                if (!seenReq.add(req)) reqDup++;
            }
        }
        long trueTotal = truth.size(); long edgeTotal = 0; for (long x : edgeCount) edgeTotal += x;
        int wrongNaive = 0, wrongEdge = 0; long worst = 0;
        long[] truePer = new long[videos]; for (long k : truth) truePer[(int) (k % videos)]++;
        for (int v = 0; v < videos; v++) { if (naivePer[v] != truePer[v]) wrongNaive++; if (edgeCount[v] != truePer[v]) wrongEdge++; worst = Math.max(worst, Math.abs(naivePer[v] - truePer[v])); }
        System.out.printf("requests sent %,d for %,d presses (%,d duplicates)%n", sent, actions, sent - actions);
        System.out.printf("true likes now: %,d%n", trueTotal);
        System.out.printf("counter += 1 / -= 1 per request: %,d (off by %+,d); %d of %d videos wrong, worst by %d%n", naive, naive - trueTotal, wrongNaive, videos, worst);
        System.out.printf("count changes only when the (user, video) row is inserted or deleted: %,d; %d videos wrong%n", edgeTotal, wrongEdge);
        System.out.printf("a request id would also have caught the %,d duplicates%n", reqDup);
        long recount = 0; for (int v = 0; v < videos; v++) recount += truePer[v];
        System.out.printf("a nightly recount from the like rows gives %,d and repairs any counter drift%n", recount);
    }
}
```

Real output (JDK 21):

```text
requests sent 210,070 for 200,000 presses (10,070 duplicates)
true likes now: 25,078
counter += 1 / -= 1 per request: 26,310 (off by +1,232); 49 of 50 videos wrong, worst by 53
count changes only when the (user, video) row is inserted or deleted: 25,078; 0 videos wrong
a request id would also have caught the 10,070 duplicates
a nightly recount from the like rows gives 25,078 and repairs any counter drift
```

- **Requests are not presses:** 2% double taps and 3% retries turned 200,000 presses into 210,070 requests. A counter that adds 1 per like request and subtracts 1 per unlike request ended 1,232 too high, wrong on 49 of 50 videos.
- **The row decides:** `INSERT ... ON CONFLICT DO NOTHING` (or "insert if absent") reports whether a row was actually added; only then add 1. Delete reports whether a row was removed; only then subtract 1. All 50 videos were exact.
- **Do both in one transaction**, or update the count from the table's change stream; otherwise a crash between the row and the count leaves drift. The nightly recount from the rows repairs any drift either way.
- **What this simulation didn't cover:** here a retry arrives right after its original. A retry of a *like* that arrives after a later *unlike* would add the like back. A request id (an idempotency key) or a client timestamp on each change handles that; I didn't simulate reordering.
- **Hot videos and likes:** likes are about 25 times rarer than views here, so the likes table rarely needs sharding by itself; the like *count* row of a viral video may still need the hot-row treatment from section 8.

## 11. Deep dive: counting from a stream without losing or doubling
> **In one line:** save the counts and the log position together, or a crash either skips events or counts them again.
>
> **Picture:** a cashier counting notes: if he writes "counted up to bundle 7" before adding bundle 7 to the total and then faints, bundle 7 is never added; if he adds it first and faints before writing the note, he adds it again.

```java
import java.util.*;

// A consumer reads view events from a log partition, adds them to counts in a store, and records its offset. It crashes 20 times.
public class ReplayCrash {
    public static void main(String[] a) {
        int n = 100_000, batch = 500; Random r = new Random(4848);
        int[] ev = new int[n]; for (int i = 0; i < n; i++) ev[i] = r.nextInt(100);
        long[] truth = new long[100]; for (int v : ev) truth[v]++;
        Set<Integer> crashAt = new TreeSet<>(); while (crashAt.size() < 20) crashAt.add(r.nextInt(n / batch));   // batch numbers where a crash happens mid-step
        for (String mode : new String[]{"commit offset, then write counts", "write counts, then commit offset", "write counts and offset in one transaction"}) {
            long[] store = new long[100]; int committed = 0; Set<Integer> crashed = new HashSet<>();
            while (committed < n) {
                int b = committed / batch, end = Math.min(n, committed + batch);
                long[] delta = new long[100]; for (int i = committed; i < end; i++) delta[ev[i]]++;
                boolean crash = crashAt.contains(b) && crashed.add(b);           // each crash point fires once
                if (mode.startsWith("commit")) { committed = end; if (crash) continue; for (int v = 0; v < 100; v++) store[v] += delta[v]; }
                else if (mode.startsWith("write counts,")) { for (int v = 0; v < 100; v++) store[v] += delta[v]; if (crash) continue; committed = end; }
                else { if (crash) continue; for (int v = 0; v < 100; v++) store[v] += delta[v]; committed = end; }
            }
            long tot = 0, diff = 0; int wrong = 0; for (int v = 0; v < 100; v++) { tot += store[v]; diff += store[v] - truth[v]; if (store[v] != truth[v]) wrong++; }
            System.out.printf("%-44s total %,d (%+,d), %d of 100 videos wrong%n", mode + ":", tot, diff, wrong);
        }
        System.out.printf("truth: %,d views; 20 crashes x %d events per batch = %,d events at risk%n", n, batch, 20 * batch);
    }
}
```

Real output (JDK 21):

```text
commit offset, then write counts:            total 90,000 (-10,000), 100 of 100 videos wrong
write counts, then commit offset:            total 110,000 (+10,000), 100 of 100 videos wrong
write counts and offset in one transaction:  total 100,000 (+0), 0 of 100 videos wrong
truth: 100,000 views; 20 crashes x 500 events per batch = 10,000 events at risk
```

- **Commit first:** each crash skipped its batch: 20 × 500 = −10,000 (at-most-once).
- **Write first:** each crash replayed its batch: +10,000 (at-least-once). This is the usual default, and the reason to make the write idempotent.
- **Together:** store the offset in the same transaction as the counts (or keep per-partition "applied up to" in the counter row and skip older batches): exact (exactly-once *effect*). As I know it, Kafka transactions and Flink checkpoints give the same effect inside their own systems; the database write still has to cooperate.
- **For views, at-least-once plus a nightly recount** is often acceptable; for money (ad clicks, creator payouts) it isn't.

## 12. Views: what counts as one
> **In one line:** a view is a rule, not a request: watched long enough, not a bot, not counted twice for the same session.
>
> **Picture:** the club counts a visitor only after they've stayed ten minutes, and the same person returning in an hour isn't a new visitor.

- **Qualifying:** as I know it, video sites count a view after some seconds of watching and filter automated traffic; the exact rules are not public.
- **Session dedupe:** count at most one view per (session, video) per window; keep a short-lived set per video, or a HyperLogLog for unique viewers (backend [Day 49](../backend/day-49-probabilistic-data-structures.md)).
- **Fraud checks are slower than counting:** as I know it, YouTube once paused public counts at about 301 while checking a fast-growing video; today it shows a count and corrects it later. Either way the public number lags the raw events.
- **Show rounded numbers:** "1.2M" hides staleness of a few thousand; exact numbers belong in the creator dashboard, later.

## 13. Many regions
> **In one line:** let each region count its own part and add the parts; never overwrite a count with another region's copy.
>
> **Picture:** two ticket booths at opposite gates each keep their own tally; the total is the sum, not whichever booth called last.

- **Last-writer-wins loses increments:** if region A writes 105 and region B writes 103 (both started at 100), keeping the later value loses 3 or 5.
- **A G-counter keeps one part per region**: A's part, B's part; merging takes the maximum of each part, and the total is the sum. Repeated or reordered merges give the same result. A PN-counter (two G-counters, plus and minus) allows unlikes, as I know it.
- **Likes as rows** replicate naturally if each (user, video) row lives in one home region or merges by key.

## 14. Failures
> **In one line:** every failure should make counts late, not wrong forever.
>
> **Picture:** the scoreboard can go dark for a minute; the ledger must not lose pages.

| Failure | Effect | Handling |
|---|---|---|
| Aggregator crashes | the in-memory batch is gone | replay from the last committed offset; counts are late by the replay time |
| Counter store slow or down | views pile up in the log | the log absorbs it; catch up later; reads keep serving cached counts |
| Hot partition | one aggregator falls behind | split the hot key with a suffix; more partitions |
| Duplicate events | inflated counts | idempotent writes (offset with counts), session dedupe |
| Like row written but count not updated | drift | one transaction or change stream; nightly recount |
| Cache outage | a million reads a second hit the store | request coalescing, stale-while-revalidate, a local in-process cache for hot videos |
| Region partition | regions count separately | per-region parts merge later (section 13) |

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `AtomicLong.incrementAndGet()` | lock-free add with compare-and-swap | one shared counter |
| `AtomicLongArray` | atomic operations on array slots | sharded counters, side by side or spaced |
| `LongAdder` | per-thread padded cells, summed on `sum()` | the hot counter |
| `volatile` | visibility and ordering of single reads and writes, not atomic `++` | showing lost updates |
| `synchronized` | a monitor lock | the lock-based counter |
| `ExecutorService`, `CountDownLatch`, `Future.get()` | thread pool, a starting gun, waiting for results | running 8 writers together |
| `HashMap.merge(key, 1, Integer::sum)` | add to a count, creating it if absent | the flush buffer |
| `Arrays.binarySearch` on a cumulative array | pick an item by weight | Zipf-like popularity |
| `HashSet.add` / `remove` return values | tell whether the set changed | counting likes only when a row is really added or removed |
| `Random(seed)` | repeatable simulations | every simulation |

## 16. Common mistakes
> **In one line:** each of these shows up as a wrong or stuck number.
>
> **Picture:** the incident board.

1. **One row per counter with `UPDATE count = count + 1`** for every view: the viral video's row becomes the bottleneck.
2. **Counting requests instead of state changes** for likes: retries and double taps inflate counts (+1,232 here).
3. **A "toggle" endpoint:** a repeated toggle undoes itself; use PUT/DELETE.
4. **Committing the offset before the write**, or writing without storing the offset: lost or doubled batches (±10,000 here).
5. **Sharding without spacing** (or without enough shards): false sharing in memory, the same hot partition in a database.
6. **Sharding every counter:** reads become N times more expensive for videos that didn't need it.
7. **No recount job:** small drifts accumulate for years.
8. **Last-writer-wins across regions** for counters.
9. **Exact numbers everywhere:** they reveal staleness and cost more; round for display.
10. **Unbounded in-memory batches:** a burst of distinct videos exhausts memory; flush on size too.
11. **Counting views on page load** instead of after a watch threshold: bots and refreshes inflate counts.
12. **Using `volatile` for a counter:** visibility isn't atomicity (most increments were lost).

## 17. Every-corner checklist
> **In one line:** go through this before you call it done.
>
> **Picture:** the pre-flight card.

- [ ] Which counts must be exact (likes per user), which may lag (views), and by how much?
- [ ] Like path: unique (user, video) row, count changes only on a real insert or delete, same transaction or change stream.
- [ ] Idempotent API (PUT/DELETE), request ids for retries.
- [ ] View path: log partitioned by video; aggregator flushes on time and on size; offsets saved with counts or writes idempotent.
- [ ] Hot keys: detection (updates per second per key) and splitting with suffixes; reads add the parts and are cached.
- [ ] Reads: cache, batch endpoint for lists, read-your-writes for the user's own like.
- [ ] Repair: recount from rows and events; alert on drift above a tolerance.
- [ ] Regions: per-region parts, merge by max per part.
- [ ] Fraud and dedupe: watch threshold, session window, bot filtering.
- [ ] Failures: counter outage doesn't affect playback; backlog catch-up time is known.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **How do you count views at YouTube scale?** Log every qualifying view to a partitioned log; aggregators add them up per video in memory and flush every few seconds; counts are cached for reads; raw events allow recounts.
2. **What happens when one video goes viral?** Its counter becomes a hot key. Batch in memory (one write per interval) and, if one partition still can't keep up, split the key into N sub-counters and sum on read.
3. **How do you keep likes exact?** Store one row per (user, video) with a unique key; change the count only when an insert or delete actually happened, in the same transaction.
4. **Why not just `count = count + 1`?** It's fine at low rates; a hot row serializes all writers, and counting requests double-counts retries.
5. **At-least-once or exactly-once?** Write-then-commit is at-least-once (duplicates on replay); store the offset with the counts to get exactly-once effect. For views, at-least-once plus recount is often acceptable.
6. **How fresh are counts?** Seconds behind for views (the flush interval plus pipeline lag); the user's own like is shown immediately from the write response.
7. **How do you show counts in a list of 50 videos?** A batch read from the cache, misses filled from the store; rounded numbers.
8. **Why did YouTube views freeze at 301?** As I know it, counts were held while views were verified for fraud; the public counter lagged the raw events.
9. **How do you count across regions?** Each region counts its own part; a G-counter merges by taking the max per region part; never overwrite with another region's total.
10. **How many shards for a hot counter?** Peak increments per second divided by what one row (or partition) can take, with headroom: about 7 for 6,944/s at 1,000 per row here, and only for hot videos.
11. **What does `LongAdder` have to do with this?** It's the in-memory version of a sharded counter: padded cells per contending thread, summed on read; in the run it was far faster than one `AtomicLong`.
12. **How do you detect drift?** Recount from like rows or view events on a schedule, compare, alert above a tolerance, and correct.

## 19. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **Like counts are slightly higher than the number of like rows, and growing.** Count updates aren't tied to real inserts or deletes (retries, toggles); move the count change into the insert/delete transaction and run a recount.
2. **After a deploy, view counts jumped by exactly one batch per restart.** The consumer writes counts then commits offsets; on restart it replays. Store offsets with counts or make batches idempotent.
3. **One database shard is at 100% CPU during a live event.** A hot counter row; check updates per key, enable key splitting or in-memory batching for that video.
4. **The count shown to a user doesn't include their own like.** The page reads from a cache refreshed every few seconds; return the new count from the like response and show it locally.
5. **Counts went backwards after a region failover.** Last-writer-wins replication overwrote a total; switch to per-region parts.
6. **The aggregator's memory keeps growing during a spike.** Flushing only on a timer while distinct keys explode; add a size-based flush and backpressure from the log.
7. **The views of a video doubled overnight and look suspicious.** Bot traffic or a client bug sending views on page load; check events per session and per IP range, and the watch-time threshold.
8. **The nightly recount takes longer than a night.** Recount incrementally (per hour partition) and only for videos whose counts changed.

## 20. Practice tasks
> **In one line:** do these, then check the model answers.
>
> **Picture:** the training ground.

**Practice:** [Day 47 practice problems](day-47-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems on the exact rules.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Views: log → aggregate in memory per video → flush every few seconds → cache; recount from events.
- Likes: unique (user, video) row; count only real inserts/deletes; PUT/DELETE, not toggle.
- Hot key: batch, then split into N sub-counters (spaced apart, in memory or in rows); sum on read.
- Crashes: offset with counts = exact; write-then-commit = duplicates; commit-then-write = losses.
- Regions: per-region parts, merge by max (G-counter).
- Display: rounded, a few seconds stale, the user's own change shown at once.
