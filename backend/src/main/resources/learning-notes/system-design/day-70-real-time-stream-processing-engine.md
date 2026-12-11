# System Design Day 70: A Real-Time Stream Processing Engine (Flink-style: how 2,000,000 events a second become per-minute counts and sessions within seconds, with results that are exactly right after crashes; event time against processing time; watermarks: a 2-second bound dropped 0.64% of 3,600,000 out-of-order events and answered in 2.2 s, a 300-second bound dropped none and answered in 300.2 s; allowed lateness turns drops into updates; an idle partition held results back by 600 s, and "no events" idle detection still 320 s, while "no progress" detection kept it to 38 s; through 20 crashes, at-most-once lost 87,788 of 1,000,000 counts, at-least-once added 110,448, and checkpoints with a transactional sink were exact; timed: sliding windows from panes at 220–255 ns an event against 702–952 ns for adding each event to every window)

**Goal:**
- Design the engine that runs continuous queries over unbounded streams: **partitioned sources**, **keyed state**, **event-time windows** (tumbling, sliding, session), **watermarks** and **late data**, **checkpoints** for fault tolerance, and **exactly-once** results end to end.
- Know the trade-offs: latency against completeness (the watermark bound), state size against lateness, checkpoint interval against recovery time and output delay, and transactional sinks against idempotent ones.
- Ready for: "Design a real-time analytics pipeline", "Count clicks per ad per minute, exactly", "What is a watermark?", "What happens to late events?", "How does the engine recover from a crash without double counting?", "One partition went quiet and the dashboard stopped updating: why?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No cluster was involved: the rates, delays, sizes and failure points are assumptions fed to arithmetic and simulations. What I say about Flink, Kafka Streams, Spark Structured Streaming, Kafka transactions, Google's Dataflow model and MillWheel is as I know them.
- `StreamEstimates`, `WatermarkSim` and `CheckpointSim` print the same output every run: the same md5 on 6 runs (`f34aa45f`, `3fc5c0a3` and `2f463dea`), and the pasted output is a 7th. Their randomness is seeded.
- `WindowBench` times in-memory window aggregation; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Its counts and its check that both sliding methods agree don't depend on timing and were the same in every run.
- **What I changed after a run:**
  - **A third idle policy.** My first `WatermarkSim` compared no idle detection with "a partition is idle after 30 s without events". The second still let one window wait 319.7 s. A trickle of very late events from offline phones kept the quiet partition "active", while its maximum event time stayed 10 minutes old. I added "idle after 30 s without a new maximum event time", which is the version the lesson recommends.
  - **Layout:** I aligned the labels and the estimate table's columns, said "open per ad" instead of "1 windows", and added the number of crashes each mode actually hit (at-most-once skips some crash points because it skips events). No number changed.
- **What the runs showed:**
  - **Scale:** 2,000,000 events/s of 400 B is 800 MB/s: 80 partitions at 10 MB/s, 40 tasks at 50,000 events/s each, 80 with 2x headroom, on 10 workers of 8 slots. State is 3.46 GB (2.50 GB of sessions and 0.96 GB of panes), 43.3 MB a task. A full checkpoint takes 1.73 s to upload; an incremental one 0.17 s.
  - **Recovery:** with a 30-second restart and 2x catch-up capacity, a 10-second checkpoint interval means 35 s to catch up, and 30 minutes means 930 s.
  - **Watermarks:** over 3,600,000 events with a median delay of 0.5 s and 0.5% delayed 30–300 s, a bound of 0 s, 2 s, 10 s, 60 s and 300 s dropped 1.5539%, 0.6444%, 0.4694%, 0.3705% and 0% of events, and answered 0.2, 2.2, 10.2, 60.2 and 300.2 s after each window ended. Five minutes of allowed lateness dropped nothing and sent 23,200 updates (bound 2 s), keeping about 4.75 fired windows open at any moment.
  - **Idle partitions:** one partition silent for 10 minutes held results back by up to 600.1 s (mean 64.4 s) without idle detection, 319.7 s (mean 26.4 s) with silence-based detection, and 38.2 s (mean 11.0 s) with progress-based detection.
  - **Exactly-once:** through 20 crashes in 1,000,000 events, at-most-once lost 87,788 counts and at-least-once added 110,448. Idempotent upserts ended exact but showed a reader a count going down 17,415 times. Checkpoints with a transactional sink ended exact with no count going down, at the price of results appearing on average 5,000 events (half a checkpoint interval) after their event.
  - **Timed:** tumbling 1-minute counts took 107–145 ns an event; 10-minute windows sliding by a minute took 702–952 ns when each event updates 10 windows, and 220–255 ns with 1-minute panes combined on output (3.2–3.8x faster).
- It builds on [Day 69](day-69-distributed-batch-processing-engine.md) (the batch engine this is the streaming twin of), [Day 26](day-26-ad-click-aggregation.md) (click counting), [Day 29](day-29-distributed-message-queue.md) (the log it reads from), [Day 59](day-59-change-data-capture-pipeline.md) (CDC as a source), and LLD [Day 70](../low-level-design/day-70-chandy-lamport-distributed-snapshot.md) (the snapshot algorithm behind checkpoints).

---

## 1. The problem
> **In one line:** compute answers over data that never stops arriving, arrives out of order, and must be counted exactly once even when machines fail.
>
> **Picture:** a stadium turnstile count reported every minute, while some ticket scanners lose signal and upload their scans late.

A batch job (Day 69) waits for all of yesterday's data and then runs. Many questions can't wait: fraud scores, live dashboards, alerting, per-minute billing caps, recommendations from the last few clicks. A stream processor keeps a job running forever. It reads events from partitioned logs, keeps **state** per key (counts, sessions, recent history), groups events into **windows** by the time they *happened*, and emits results as soon as they are complete enough. The hard parts are time and failure. Events arrive late and out of order, so the engine must decide when a minute is "done". And a crash must not lose or double-count anything.

## 2. Key definitions
> **In one line:** the vocabulary of stream processing.
>
> **Picture:** the labels on the stadium's counting board.

- **Event time:** when the event happened (a timestamp in the event). **Processing time:** when the engine sees it.
- **Window:** a group of events by event time. **Tumbling:** fixed, non-overlapping (each minute). **Sliding:** fixed size, starting every slide (10 minutes, every minute). **Session:** per key, events separated by less than a gap.
- **Watermark:** the engine's claim that no more events with event time ≤ W will arrive; here W = (largest event time seen) − bound, the minimum over the input partitions.
- **Late event:** an event whose window has already fired. **Allowed lateness:** how long after firing a window still accepts updates.
- **Trigger:** when a window emits: at the watermark, early (speculative), and on late updates.
- **Keyed state:** per-key data the job keeps between events, partitioned like the input.
- **Checkpoint:** a consistent snapshot of every task's state plus the input offsets, taken with barriers (LLD Day 70's markers) flowing through the job.
- **Exactly-once:** every event affects the final results once, despite failures and replays. It's achieved by replaying from a checkpoint plus a sink that commits atomically or idempotently.
- **Backpressure:** a slow operator slows its inputs, rather than buffering without limit.

## 3. Step 1: requirements
> **In one line:** continuous, correct, low-latency answers over event time, through failures.
>
> **Picture:** the stadium's promises: a count every minute, correct to the person, whatever happens to the scanners.

**Functional:**
- Submit a job: sources (log topics and partitions), a graph of operators (map, filter, keyBy, window, aggregate, join), sinks.
- Windows by event time: tumbling, sliding and session, with a watermark policy and allowed lateness. Late events beyond it go to a side output.
- Keyed state with time-to-live; joins of two streams within a time bound.
- Exactly-once results in the sinks; stop and resume a job from a savepoint; change its parallelism.

**Non-functional (assumed):**
- 2,000,000 events/s at peak, 400 B each; results within a few seconds of a window's end.
- Machines fail; a job must recover in under a minute or two and catch up.
- State in the gigabytes per job, up to terabytes for big joins.
- A dashboard may show a result that is later corrected; a billing sink must never double-count.

## 4. Step 2: estimates
> **In one line:** partitions and tasks from the rate, state from keys and windows, and recovery from the checkpoint interval.
>
> **Picture:** the stadium manager's sums on the back of a ticket.

```java
public class StreamEstimates {                                                  // back-of-envelope numbers for a stream processor; every input is an assumption written here
    public static void main(String[] a) {
        double rate = 2_000_000, bytes = 400, perPart = 10e6, perTask = 50_000;
        System.out.println("-- ingest: 2,000,000 events/s at peak, 400 B each; a partition carries 10 MB/s; one task handles 50,000 events/s --");
        double mbs = rate * bytes / 1e6; int parts = (int) Math.ceil(rate * bytes / perPart), tasks = (int) Math.ceil(rate / perTask);
        System.out.printf("  %,.0f MB/s in; %d partitions; %d tasks at 100%% busy, %d with 2x headroom; %d workers of 8 slots%n", mbs, parts, tasks, 2 * tasks, (2 * tasks + 7) / 8);
        System.out.println("-- state: 10,000,000 active users an hour with 250 B of session state; 500,000 ads with a 1-hour sliding count in 1-minute panes of 32 B --");
        double sess = 10e6 * 250, panes = 500_000 * 60 * 32.0, st = sess + panes;
        System.out.printf("  sessions %.2f GB + panes %.2f GB = %.2f GB, %.1f MB a task over %d tasks%n", sess / 1e9, panes / 1e9, st / 1e9, st / (2 * tasks) / 1e6, 2 * tasks);
        for (int late : new int[]{ 0, 5, 60 }) System.out.printf("  1-minute tumbling counts for 500,000 ads with %2d min of allowed lateness: %2d open per ad, %,6.0f MB%n", late, late + 1, 500_000 * (late + 1) * 32.0 / 1e6);
        System.out.println("-- checkpoints: 10 workers upload at 200 MB/s each; 10% of the state changes between checkpoints --");
        double up = 10 * 200e6;
        System.out.printf("  a full checkpoint: %.2f GB in %.2f s; an incremental one: %.0f MB in %.2f s%n", st / 1e9, st / up, st * 0.1 / 1e6, st * 0.1 / up);
        System.out.println("-- recovery: a restart takes 30 s; the cluster processes 4,000,000 events/s when catching up (2x the peak input) --");
        System.out.println("  checkpoint every | replayed on average  | backlog when back    | catch-up time | exactly-once output delay (average)");
        for (int c : new int[]{ 10, 60, 300, 1800 }) {
            double replay = rate * c / 2, backlog = replay + rate * 30, catchUp = backlog / (2 * rate - rate);
            System.out.printf("  %6d s         | %,13.0f events | %,13.0f events | %8.0f s    | %5.0f s%n", c, replay, backlog, catchUp, c / 2.0);
        }
    }
}
```

Real output (JDK 21):

```text
-- ingest: 2,000,000 events/s at peak, 400 B each; a partition carries 10 MB/s; one task handles 50,000 events/s --
  800 MB/s in; 80 partitions; 40 tasks at 100% busy, 80 with 2x headroom; 10 workers of 8 slots
-- state: 10,000,000 active users an hour with 250 B of session state; 500,000 ads with a 1-hour sliding count in 1-minute panes of 32 B --
  sessions 2.50 GB + panes 0.96 GB = 3.46 GB, 43.3 MB a task over 80 tasks
  1-minute tumbling counts for 500,000 ads with  0 min of allowed lateness:  1 open per ad,     16 MB
  1-minute tumbling counts for 500,000 ads with  5 min of allowed lateness:  6 open per ad,     96 MB
  1-minute tumbling counts for 500,000 ads with 60 min of allowed lateness: 61 open per ad,    976 MB
-- checkpoints: 10 workers upload at 200 MB/s each; 10% of the state changes between checkpoints --
  a full checkpoint: 3.46 GB in 1.73 s; an incremental one: 346 MB in 0.17 s
-- recovery: a restart takes 30 s; the cluster processes 4,000,000 events/s when catching up (2x the peak input) --
  checkpoint every | replayed on average  | backlog when back    | catch-up time | exactly-once output delay (average)
      10 s         |    10,000,000 events |    70,000,000 events |       35 s    |     5 s
      60 s         |    60,000,000 events |   120,000,000 events |       60 s    |    30 s
     300 s         |   300,000,000 events |   360,000,000 events |      180 s    |   150 s
    1800 s         | 1,800,000,000 events | 1,860,000,000 events |      930 s    |   900 s
```

What the numbers say:
- **Parallelism:** 80 partitions and 80 tasks give 2x headroom, which is what lets the job catch up after a failure. Without headroom, it never catches up: the backlog grows during the outage and is never paid back.
- **State:** 3.46 GB is small per task (43.3 MB), so it fits in memory, or in a local RocksDB with an in-memory cache, as I know Flink does. Lateness multiplies window state: an hour of allowed lateness on minute windows keeps 61 windows per ad, 976 MB instead of 16 MB.
- **Checkpoints:** a full upload is under 2 s here, and an incremental one 0.17 s, so a 10–60 s interval is cheap. A bigger state, or a slower store, pushes towards incremental checkpoints.
- **The interval trade-off:** a shorter interval means less replay and faster recovery (35 s at 10 s, 930 s at 30 minutes). It also means less output delay with a transactional sink (5 s against 900 s on average), but more checkpoint overhead.

## 5. Step 3: the API
> **In one line:** a job is a graph of operators with keys, windows and a watermark policy; the engine runs and checkpoints it.
>
> **Picture:** the stadium's instructions: which gates to count, by what, and how long to wait for late scanners.

```text
POST /jobs   { name, image, parallelism: 80, checkpoint: { interval_s: 30, mode: "exactly_once" },
               graph: [ source("clicks", watermark: { bound_s: 10, idle_after_no_progress_s: 30 }),
                        keyBy("ad_id"), window(tumbling: "1m", allowed_lateness: "5m", late_output: "clicks-late"),
                        aggregate(count), sink("ad_minute_counts", transactional: true) ] }          → 202 { job_id }
GET  /jobs/{id}                → { state, tasks, watermark_lag_s, records_in_per_s, backpressure, last_checkpoint: { id, size, duration_s } }
POST /jobs/{id}/savepoints     → { savepoint_id, location }
POST /jobs  { from_savepoint, parallelism: 120, ... }      // restart with more tasks; state is redistributed by key group
```

## 6. Step 4: the data model
> **In one line:** keyed state in key groups, window state by (key, window), timers, and checkpoint metadata.
>
> **Picture:** the counting board's columns, and the photographs taken of it.

| Data | Key | Where | Notes |
|---|---|---|---|
| keyed state | key group → key | the task's state backend (memory or local RocksDB) | key groups (as I know it, Flink's fixed number of shards, e.g. 128 or 32,768) let state move when parallelism changes |
| window state | key, window start | same | an accumulator per window (count, sum, sketch) or a pane per slide |
| timers | key, timestamp | same | fire windows when the watermark passes their end, and sessions after the gap |
| source offsets | topic, partition | in the checkpoint | the position to replay from |
| checkpoint metadata | checkpoint id | the coordinator, plus durable storage | which state files belong to which checkpoint; the last completed one |
| sink transactions | checkpoint id | the sink (e.g. Kafka transactions, or a DB table of committed ids) | pre-committed at the barrier, committed when the checkpoint completes |

## 7. Step 5: the high-level design
> **In one line:** a coordinator schedules tasks; sources read partitions and emit watermarks; keyed operators keep state; barriers make consistent checkpoints; sinks commit when checkpoints complete.
>
> **Picture:** turnstile scanners, counting desks per section, and a photographer who freezes the board at intervals.

```text
 Kafka topic (80 partitions) ──► source tasks ──(watermarks, barriers)──► keyBy(ad) ──► window + aggregate tasks ──► sink tasks ──► DB / topic
                                   │ offsets                                  │ keyed state (RocksDB)               │ pre-commit per checkpoint
                                   ▼                                          ▼                                     ▼
 job coordinator: schedules tasks; injects barrier n at the sources every 30 s; collects acks; on completion: commit sink transactions
                  on failure: restart tasks from checkpoint n, rewind sources to its offsets, abort uncommitted transactions
```

- **Sources** read partitions, assign event times, and track the largest event time per partition. The watermark they emit is that maximum minus the bound, held back by any partition that isn't idle (section 8).
- **keyBy** sends each event to the task owning its key's key group. Every event for a key is processed by one task, in arrival order, with that key's state local.
- **Window operators** keep an accumulator per (key, window) and a timer at the window's end. When the watermark passes it, they emit and, after the allowed lateness, delete the state.
- **Checkpoints:** the coordinator injects barrier n at every source, which records its offsets. Each operator snapshots its state when barrier n has arrived on all its inputs (aligned), or immediately, storing in-flight data (unaligned). The sink pre-commits its open transaction. When every task has acknowledged, checkpoint n is complete and the sinks commit.

## 8. Deep dive: watermarks, late data and idle partitions
> **In one line:** the watermark bound trades answer latency for completeness; allowed lateness turns drops into corrections; an idle partition must not freeze time.
>
> **Picture:** how long the stadium waits for late scanners before posting the minute's count, and what it does when one gate goes silent.

```java
import java.util.*;

public class WatermarkSim {                                                     // event-time windows over out-of-order arrivals: how the watermark's lag trades latency for lost events
    static final int PARTS = 4, RATE = 250, SECONDS = 3_600, WIN = 60;           // 4 partitions x 250 events/s for an hour; 1-minute tumbling windows
    static double[] ev, arr; static int[] part; static Integer[] order;
    static void make(boolean stall) {
        Random r = new Random(70); int n = PARTS * RATE * SECONDS; ev = new double[n]; arr = new double[n]; part = new int[n]; int k = 0;
        for (int p = 0; p < PARTS; p++) for (int i = 0; i < RATE * SECONDS; i++) {
            double t = r.nextDouble() * SECONDS;
            if (stall && p == 3 && t >= 1_200 && t < 1_800) { t = 1_200 - r.nextDouble() * 60; }   // partition 3 sends nothing new from minute 20 to minute 30
            double d = Math.exp(Math.log(0.5) + r.nextGaussian());              // network and queueing delay: lognormal, median 0.5 s
            if (r.nextInt(200) == 0) d += 30 + r.nextDouble() * 270;            // 0.5% of events: a phone offline for 30 s to 5 min
            ev[k] = t; arr[k] = t + d; part[k] = p; k++;
        }
        order = new Integer[n]; for (int i = 0; i < n; i++) order[i] = i; Arrays.sort(order, Comparator.comparingDouble(i -> arr[i]));
    }
    static String run(double bound, double lateness, double idle) { return run(bound, lateness, idle, false); }
    static String run(double bound, double lateness, double idle, boolean byProgress) {   // byProgress: idle means "its max event time hasn't moved", not "no events"             // process in arrival order; per-partition watermark = max event time - bound; overall = min over active partitions
        double[] maxEv = new double[PARTS], lastSeen = new double[PARTS], lastAdv = new double[PARTS]; Arrays.fill(maxEv, Double.NEGATIVE_INFINITY);
        int nw = SECONDS / WIN; boolean[] fired = new boolean[nw], closed = new boolean[nw]; double lat = 0, worst = 0; long dropped = 0, updates = 0, openSum = 0, steps = 0; int firedN = 0;
        List<Double> lats = new ArrayList<>(); int next = 0, nextClose = 0;
        for (int idx : order) {
            double now = arr[idx]; int p = part[idx]; if (ev[idx] > maxEv[p]) { maxEv[p] = ev[idx]; lastAdv[p] = now; } lastSeen[p] = now;
            double wm = Double.POSITIVE_INFINITY;
            for (int q = 0; q < PARTS; q++) if (idle <= 0 || now - (byProgress ? lastAdv[q] : lastSeen[q]) < idle) wm = Math.min(wm, maxEv[q] - bound);
            int w = (int) (ev[idx] / WIN);
            if (closed[w]) dropped++; else if (fired[w]) updates++;             // too late even for lateness: dropped; late but allowed: an update
            while (next < nw && wm >= (next + 1) * WIN) { fired[next] = true; double l = now - (next + 1) * WIN; lats.add(l); lat += l; worst = Math.max(worst, l); next++; firedN++; }
            while (nextClose < next && wm >= (nextClose + 1) * WIN + lateness) closed[nextClose++] = true;
            if ((steps++ & 1023) == 0) openSum += next - nextClose;
        }
        Collections.sort(lats);
        return String.format("%6.1f s | %8.4f%% dropped | %,7d updates | results %5.1f s after the window (p99 %6.1f, worst %6.1f) | %4.2f windows held past firing", bound, 100.0 * dropped / ev.length, updates, lat / firedN, lats.get((int) (lats.size() * 0.99)), worst, (double) openSum / ((steps + 1023) / 1024));
    }
    public static void main(String[] a) {
        make(false);
        System.out.printf("%,d events, 4 partitions, 1-minute windows; delay median 0.5 s, 0.5%% of events 30-300 s late%n", ev.length);
        System.out.println("watermark bound | no allowed lateness:");
        for (double b : new double[]{ 0, 2, 10, 60, 300 }) System.out.println("  " + run(b, 0, 0));
        System.out.println("watermark bound | 5 minutes of allowed lateness (late events update the result):");
        for (double b : new double[]{ 2, 10 }) System.out.println("  " + run(b, 300, 0));
        make(true);
        System.out.println("partition 3 idle from minute 20 to 30, bound 10 s, no lateness:");
        System.out.printf("  %-44s %s%n", "no idle detection:", run(10, 0, 0));
        System.out.printf("  %-44s %s%n", "idle after 30 s with no events:", run(10, 0, 30));
        System.out.printf("  %-44s %s%n", "idle after 30 s with no new max event time:", run(10, 0, 30, true));
    }
}
```

Real output (JDK 21):

```text
3,600,000 events, 4 partitions, 1-minute windows; delay median 0.5 s, 0.5% of events 30-300 s late
watermark bound | no allowed lateness:
     0.0 s |   1.5539% dropped |       0 updates | results   0.2 s after the window (p99    0.2, worst    0.2) | 0.00 windows held past firing
     2.0 s |   0.6444% dropped |       0 updates | results   2.2 s after the window (p99    2.3, worst    2.3) | 0.00 windows held past firing
    10.0 s |   0.4694% dropped |       0 updates | results  10.2 s after the window (p99   10.3, worst   10.3) | 0.00 windows held past firing
    60.0 s |   0.3705% dropped |       0 updates | results  60.2 s after the window (p99   60.2, worst   60.2) | 0.00 windows held past firing
   300.0 s |   0.0000% dropped |       0 updates | results 300.2 s after the window (p99  300.2, worst  300.2) | 0.00 windows held past firing
watermark bound | 5 minutes of allowed lateness (late events update the result):
     2.0 s |   0.0000% dropped |  23,200 updates | results   2.2 s after the window (p99    2.3, worst    2.3) | 4.75 windows held past firing
    10.0 s |   0.0000% dropped |  16,900 updates | results  10.2 s after the window (p99   10.3, worst   10.3) | 4.74 windows held past firing
partition 3 idle from minute 20 to 30, bound 10 s, no lateness:
  no idle detection:                             10.0 s |   0.4007% dropped |       0 updates | results  64.4 s after the window (p99  600.1, worst  600.1) | 0.00 windows held past firing
  idle after 30 s with no events:                10.0 s |   0.4276% dropped |       0 updates | results  26.4 s after the window (p99  319.7, worst  319.7) | 0.00 windows held past firing
  idle after 30 s with no new max event time:    10.0 s |   0.4773% dropped |       0 updates | results  11.0 s after the window (p99   38.2, worst   38.2) | 0.00 windows held past firing
```

What it shows:
- **The bound is the latency:** results came 0.2 s after a window ended with a bound of 0, and bound + 0.2 s for every other bound. The 0.2 s is how far the largest event time seen trails the clock: the freshest of the many recent events arrived about that long after it happened.
- **Completeness has a long tail:**
  - **A small bound:** a bound of 2 s dropped 0.6444%, and going to 60 s only reduced that to 0.3705%. The 0.5% of events delayed 30–300 s dominate, and only a bound of 300 s dropped nothing.
  - **The cost of waiting:** every result then comes 5 minutes late.
- **Allowed lateness is the better tool for the tail:** a 2 s bound plus 5 minutes of lateness fired every window after 2.2 s, dropped nothing, and sent 23,200 corrections. It kept about 4.75 fired windows open at any moment (per key, in a real job). A dashboard shows the fast answer and then the corrected one; a billing sink can take only the final value after the lateness ends.
- **Idle partitions:**
  - **No detection:** the overall watermark is the minimum over partitions, so one silent partition stops every window from firing. Here the results waited up to 600.1 s, the whole outage.
  - **Silence-based detection** ("idle after 30 s without events") helped, but late events from offline phones kept trickling in on that partition. It stayed "active" with an old maximum and still held results back by 319.7 s.
  - **Progress-based detection** ("idle after 30 s without a new maximum event time") brought the worst case to 38.2 s.
  - **The price:** a little more was dropped (0.4773% against 0.4007%), because once the quiet partition is ignored the watermark runs ahead of its stragglers.

## 9. Deep dive: exactly-once through crashes
> **In one line:** replay from a consistent checkpoint, and let the sink see only what a completed checkpoint covers, or make every write idempotent.
>
> **Picture:** if the counting desk faints, rewind the turnstile tape to the last photograph and recount from there, and don't post numbers the photograph doesn't cover.

```java
import java.util.*;

public class CheckpointSim {                                                    // counting per key through crashes: at-most-once, at-least-once, idempotent upserts, and checkpoints with a transactional sink
    static final int N = 1_000_000, KEYS = 1_000, EVERY = 10_000, CRASHES = 20;
    public static void main(String[] a) {
        Random r = new Random(70); int[] key = new int[N]; for (int i = 0; i < N; i++) key[i] = r.nextInt(KEYS);
        TreeSet<Integer> crashAt = new TreeSet<>(); while (crashAt.size() < CRASHES) crashAt.add(1 + r.nextInt(N - 1));
        long[] truth = new long[KEYS]; for (int k : key) truth[k]++;
        System.out.printf("%,d events over %,d keys; %d crashes at random points; offsets or checkpoints every %,d events%n", N, KEYS, CRASHES, EVERY);
        for (String mode : new String[]{ "at-most-once", "at-least-once", "idempotent upsert", "exactly-once" }) {
            long[] sink = new long[KEYS], state = new long[KEYS], snap = new long[KEYS], pending = new long[KEYS]; long[] lastSeen = new long[KEYS];
            int committed = 0, pos = 0, crashes = 0, backwards = 0; long processed = 0, delaySum = 0, visible = 0; Set<Integer> crashed = new HashSet<>();
            while (pos < N) {
                if (mode.equals("at-most-once") && pos % EVERY == 0) committed = pos + EVERY;   // offsets committed before the batch is processed
                if (crashAt.contains(pos) && crashed.add(pos)) {                // a crash: in-memory state and uncommitted work are lost; restart from the committed offset
                    crashes++;
                    switch (mode) {
                        case "at-most-once" -> { pos = Math.min(committed, N); Arrays.fill(state, 0); continue; }
                        case "at-least-once" -> { pos = committed; continue; }
                        case "idempotent upsert" -> { pos = committed; state = snap.clone(); continue; }
                        default -> { pos = committed; state = snap.clone(); Arrays.fill(pending, 0); continue; }
                    }
                }
                int k = key[pos]; processed++;
                switch (mode) {
                    case "at-most-once", "at-least-once" -> sink[k]++;          // the sink is incremented directly
                    case "idempotent upsert" -> { state[k]++; if (state[k] < lastSeen[k]) backwards++; sink[k] = state[k]; lastSeen[k] = sink[k]; }
                    default -> { state[k]++; pending[k]++; }
                }
                pos++;
                if (pos % EVERY == 0 || pos == N) {
                    if (mode.equals("at-least-once")) committed = pos;
                    if (mode.equals("idempotent upsert")) { committed = pos; snap = state.clone(); }
                    if (mode.equals("exactly-once")) { committed = pos; snap = state.clone(); for (int i = 0; i < KEYS; i++) { sink[i] += pending[i]; pending[i] = 0; } delaySum += (long) EVERY * (EVERY - 1) / 2; visible += EVERY; }
                }
            }
            long total = 0, wrong = 0; for (int i = 0; i < KEYS; i++) { total += sink[i]; if (sink[i] != truth[i]) wrong++; }
            System.out.printf("  %-18s | %2d crashes hit | sink total %,9d (%+,8d) | %,4d of %,d keys wrong | %,9d events processed | %,5d times a reader saw a count go down%s%n",
                mode, crashes, total, total - N, wrong, KEYS, processed, backwards, mode.equals("exactly-once") ? String.format(" | results visible %,.0f events after arrival on average", (double) delaySum / visible) : "");
        }
    }
}
```

Real output (JDK 21):

```text
1,000,000 events over 1,000 keys; 20 crashes at random points; offsets or checkpoints every 10,000 events
  at-most-once       | 19 crashes hit | sink total   912,212 ( -87,788) | 1,000 of 1,000 keys wrong |   912,212 events processed |     0 times a reader saw a count go down
  at-least-once      | 20 crashes hit | sink total 1,110,448 (+110,448) | 1,000 of 1,000 keys wrong | 1,110,448 events processed |     0 times a reader saw a count go down
  idempotent upsert  | 20 crashes hit | sink total 1,000,000 (      +0) |    0 of 1,000 keys wrong | 1,110,448 events processed | 17,415 times a reader saw a count go down
  exactly-once       | 20 crashes hit | sink total 1,000,000 (      +0) |    0 of 1,000 keys wrong | 1,110,448 events processed |     0 times a reader saw a count go down | results visible 5,000 events after arrival on average
```

What it shows:
- **At-most-once** (commit the input offset before processing) lost 87,788 of 1,000,000 counts over 19 crashes: every batch in progress at a crash.
- **At-least-once** (process, increment the sink, commit offsets every 10,000) added 110,448: every crash replays up to 10,000 events whose increments already reached the sink. This is the default of many consumer setups.
- **Idempotent upserts** (write the absolute count per key, keep state in the checkpoint) ended exact. But during replay a reader saw counts go *down* 17,415 times, because the replay rewrites older, smaller values. Fine for a dashboard; wrong for anything that alerts on decreases or reads "the latest" as final.
- **Exactly-once with a transactional sink** ended exact with no count going down. The sink only ever shows what a completed checkpoint covers, so results appear on average half an interval (here 5,000 events) after their event.
- **Both exact modes did the same extra work:** 1,110,448 events processed for 1,000,000, about 11% replay. Exactly-once isn't "processing once"; it's "affecting the results once".

## 10. Deep dive: window aggregation, timed
> **In one line:** a sliding window should store panes once and combine them on output, not add each event to every window.
>
> **Picture:** writing each minute's count on one card and adding ten cards at the end, instead of writing every scan on ten cards.

```java
import java.util.*;

public class WindowBench {                                                      // sliding windows two ways: add each event to every window it belongs to, or to one pane and combine panes on output
    public static void main(String[] a) {
        int n = 10_000_000, keys = 100_000, pane = 60, size = 600;              // 10-minute windows sliding every minute: 10 windows per event
        Random r = new Random(70); int[] k = new int[n]; long[] t = new long[n];
        for (int i = 0; i < n; i++) { k[i] = r.nextInt(keys); t[i] = i / 2_000L + r.nextInt(5); }   // 2,000 events a second, a little out of order
        for (int round = 0; round < 2; round++) {
            long t0 = System.nanoTime(); HashMap<Long, long[]> tumble = new HashMap<>();
            for (int i = 0; i < n; i++) tumble.computeIfAbsent(k[i] * 100_000L + t[i] / pane, x -> new long[1])[0]++;
            double tu = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); HashMap<Long, long[]> naive = new HashMap<>();
            for (int i = 0; i < n; i++) { long last = t[i] / pane; for (long s = last - size / pane + 1; s <= last; s++) naive.computeIfAbsent(k[i] * 100_000L + s, x -> new long[1])[0]++; }
            double na = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); HashMap<Long, long[]> panes = new HashMap<>();
            for (int i = 0; i < n; i++) panes.computeIfAbsent(k[i] * 100_000L + t[i] / pane, x -> new long[1])[0]++;
            HashMap<Long, Long> slid = new HashMap<>(panes.size() * 2);
            for (var e : panes.entrySet()) { long key = e.getKey() / 100_000L, p = e.getKey() % 100_000L; for (long s = p - size / pane + 1; s <= p; s++) slid.merge(key * 100_000L + s, e.getValue()[0], Long::sum); }
            double pa = (System.nanoTime() - t0) / (double) n;
            if (round == 0) continue;
            long c1 = 0, c2 = 0; for (var e : naive.entrySet()) c1 += e.getValue()[0] * (e.getKey() % 9_973); for (var e : slid.entrySet()) c2 += e.getValue() * (e.getKey() % 9_973);
            System.out.printf("%,d events, %,d keys, 1-minute panes, 10-minute windows sliding by 1 minute%n", n, keys);
            System.out.printf("  tumbling 1-minute counts          %6.1f ns an event, %,d windows%n", tu, tumble.size());
            System.out.printf("  sliding, each event in 10 windows %6.1f ns an event, %,d windows%n", na, naive.size());
            System.out.printf("  sliding, panes combined on output %6.1f ns an event, %,d panes -> %,d windows%n", pa, panes.size(), slid.size());
            System.out.println("  the two sliding results are the same: " + (c1 == c2 && naive.size() == slid.size()));
        }
    }
}
```

Real output (JDK 21):

```text
10,000,000 events, 100,000 keys, 1-minute panes, 10-minute windows sliding by 1 minute
  tumbling 1-minute counts           145.0 ns an event, 5,834,422 windows
  sliding, each event in 10 windows  796.6 ns an event, 9,162,620 windows
  sliding, panes combined on output  224.5 ns an event, 5,834,422 panes -> 9,162,620 windows
  the two sliding results are the same: true
```

Over 7 runs (the counts and the agreement check were the same in every run):
- **Tumbling 1-minute counts:** 107–145 ns an event: one hash-map update.
- **Sliding 10-minute windows:**
  - **Adding each event to its 10 windows:** 702–952 ns an event.
  - **Panes:** 220–255 ns, 3.2–3.8x faster. Each event updates one 1-minute pane, and each pane is added into its 10 windows once at output.
- **Sparse data:** here the data was sparse (10,000,000 events over 5,834,422 key-minute panes, about 1.7 events a pane), so panes saved less than they would on dense keys. The saving grows with the number of events per pane.
- **In production** the state lives in RocksDB, as I know it, where each update is a serialised read-modify-write. The number of state updates per event matters even more there.

## 11. Deep dive: checkpoints, barriers and sinks
> **In one line:** barriers give a consistent cut without stopping the job; sinks join the checkpoint with a two-phase commit.
>
> **Picture:** the photographer's flash travels through the stadium with the crowd; the posted scores change only after the photo is developed.

- **Barriers are Chandy–Lamport markers** (LLD Day 70) on a graph whose channels are FIFO. **Aligned:** an operator with several inputs waits for barrier n on each, buffering the faster inputs, then snapshots; channel state is empty. **Unaligned:** it snapshots at the first barrier and stores the in-flight buffers, which avoids waiting under backpressure (as I know it, Flink offers both).
- **What a checkpoint holds:** source offsets, every operator's keyed state (incremental: only new RocksDB files), timers, and the sinks' pre-committed transaction ids.
- **Two-phase commit sink:** at barrier n, flush and pre-commit transaction n (Kafka transactions, or a staging table). When the coordinator announces checkpoint n complete, commit it. On recovery, commit any pre-committed transaction recorded in the checkpoint and abort the rest.
- **Idempotent sink instead:** upsert by (key, window) with the result, possibly with a version (the window's checkpoint id) so older writes can't overwrite newer ones. That avoids the reader seeing values go down.

## 12. Consistency: determinism and replay
> **In one line:** replay gives the same results only if the job is deterministic given its input and its checkpointed state.
>
> **Picture:** recounting the tape must give the same number as the first count.

- **Event time, not wall-clock time,** in windows and logic, so a replay assigns events to the same windows.
- **Watermarks from the data,** so a replay fires windows at the same points in the stream.
- **No external calls with side effects** inside operators, or make them idempotent with keys derived from the event.
- **Random numbers and the current time** must come from the checkpointed state or the event, not from the machine.
- **Joins with a lookup table that changes:** version the table (a temporal join) or accept that a replay may see a newer version.

## 13. Failures and changes
> **In one line:** restart from the last checkpoint, rescale through savepoints, and handle the slow, the skewed and the poisoned.
>
> **Picture:** the stadium's plans for a fainting clerk, a new section, and a broken scanner.

- **A task or machine dies:** restart the affected tasks (or the whole job, the simpler default) from the last completed checkpoint. Rewind sources, abort the sinks' open transactions, and catch up with the headroom (section 4).
- **The coordinator dies:** a standby takes over through leader election (Day 38) and reads the last completed checkpoint from durable storage.
- **Rescaling:** take a savepoint, restart with a new parallelism; key groups move between tasks.
- **Backpressure:** a slow sink slows everything upstream, rather than buffering until memory runs out (backend Day 59). The source lag then grows in the log, which is where it belongs.
- **Hot keys:** pre-aggregate in two stages (a random salt first, then the key), as in the batch skew deep dive (Day 69).
- **Poison events:** an event that crashes the operator would crash every replay. Catch the error, send the event to a dead-letter output, and continue.
- **Schema changes:** state is serialised; version its schema, or migrate it through a savepoint.

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs lean on.
>
> **Picture:** the stadium's office supplies.

- **`Arrays.sort(Integer[], Comparator.comparingDouble(...))`** orders 3,600,000 events by arrival time in `WatermarkSim`. It is boxed and slower than a primitive sort, but simple.
- **`HashMap.computeIfAbsent(key, k -> new long[1])[0]++`:** a mutable counter per key without boxing each update; `merge(key, v, Long::sum)` when combining panes.
- **`long` keys built as `key × 100,000 + window`:** a composite key without an object per entry.
- **`TreeSet<Integer>`** for the crash points, and `long[].clone()` as the "snapshot" in `CheckpointSim`.
- **`Random.nextGaussian` and `Math.exp`** for lognormal delays.

## 15. Common mistakes
> **In one line:** the stream bugs that give wrong numbers quietly.
>
> **Picture:** the stadium's miscounts.

1. Windows by processing time when the question is about event time.
2. A watermark from the latest event instead of the largest event time seen, so it moves backwards.
3. A bound chosen for the median delay, not the tail, with no allowed lateness and no side output for late events.
4. No idle-partition handling, or one based only on silence.
5. At-least-once processing with a non-idempotent sink ("increment by 1").
6. Committing offsets before processing (at-most-once) and calling it "fast".
7. Treating results as final before the allowed lateness ends.
8. Sliding windows that update every window per event, with a long window and a short slide.
9. State without a time-to-live: joins and sessions that never forget.
10. Wall-clock time or random numbers inside operators, so replays differ.
11. No headroom: the job can't catch up after an outage.
12. A poison event that crashes every restart.

## 16. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the stadium manager's checklist.

- Event time defined for every event; the watermark bound set from the measured delay tail; allowed lateness and a late-event output.
- Idle detection based on progress; a per-partition watermark in the metrics.
- Checkpoint interval from the recovery-time and output-delay targets; incremental for large state.
- Each sink: transactional (two-phase commit) or idempotent with versions; readers know which results are provisional.
- State: size estimated with lateness; TTL; key groups for rescaling.
- Headroom for catch-up; backpressure visible; a dead-letter output for poison events.
- Determinism: no wall-clock time or external side effects inside operators.

## 17. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards on the stadium manager's clipboard.

1. **Event time or processing time?** Event time for anything that is about when things happened; processing time only for operational metrics.
2. **What is a watermark?** A claim that no more events at or before time W will arrive: here, the largest event time seen minus a bound, minimum over partitions.
3. **How do you pick the bound?** From the delay distribution, against the latency you can accept: 2 s dropped 0.64% and answered in 2.2 s; 300 s dropped nothing and answered in 300.2 s.
4. **What happens to late events?** Within the allowed lateness they update the result (23,200 updates here); beyond it they go to a side output, never silently away.
5. **Why did the dashboard freeze?** An idle partition held the minimum watermark. Detect idleness by lack of progress: the worst case went from 600 s to 38 s.
6. **How is exactly-once achieved?** Consistent checkpoints of state and offsets (barriers), replay from the last one, and a sink that commits per checkpoint or writes idempotently.
7. **Is that processing each event once?** No: 11% of events were processed twice here; each affects the results once.
8. **At-least-once with upserts: good enough?** The final values are right, but readers saw counts go down 17,415 times during replays; add versions or use a transactional sink.
9. **How often should you checkpoint?** Often enough for recovery and output delay (10 s: 35 s to catch up and 5 s of delay), rarely enough that checkpoint overhead stays small.
10. **How do sliding windows stay cheap?** Panes: 220–255 ns an event against 702–952 for updating every window.
11. **How do you rescale a running job?** A savepoint, then a restart with more tasks; state moves by key group.
12. **Stream or batch?** Stream when answers are needed in seconds and the logic is incremental; batch (Day 69) for whole-history recomputation, often from the same log.

## 18. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the stadium manager's incident book.

1. **Per-minute counts are 0.5% lower than the nightly batch.** Late events dropped by a short bound. Add allowed lateness and a late-event output, and reconcile with the batch.
2. **After a deploy, billing totals were 11% high for an hour.** At-least-once replay into an incrementing sink. Use a transactional sink or idempotent upserts keyed by (customer, window).
3. **The dashboard stopped updating, but the job is healthy.** One partition went idle and the watermark is its minimum. Use progress-based idle detection.
4. **Recovery takes 20 minutes after every failure.** A 30-minute checkpoint interval, or no headroom to catch up. Checkpoint every 30–60 s and keep 2x capacity.
5. **State grows every day until the job runs out of disk.** Session or join state without TTL, or an hour of allowed lateness on many keys. Add TTLs and size the lateness.
6. **A replay produced different results from the original run.** Processing-time windows or wall-clock calls in an operator. Use event time and keep operators deterministic.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the stadium manager's homework and pocket card.

- **Practice:** [Day 70 practice problems](day-70-practice-problems.md): 3 estimates, 3 design questions, and 6 Java problems (watermarks with a bound, tumbling windows that fire on the watermark, sliding window assignment, session windows that merge, per-partition watermarks with idle detection, and exactly-once counting through crashes).
- **Quick revision:**
  - Event time; watermark = max event time − bound, minimum over active partitions.
  - The bound is the latency; allowed lateness handles the tail; late events go to a side output.
  - Idle = no progress, not just no events.
  - Exactly-once = checkpoint (state + offsets) + replay + a transactional or versioned idempotent sink.
  - Sliding windows from panes; state with TTL; 2x headroom to catch up.
