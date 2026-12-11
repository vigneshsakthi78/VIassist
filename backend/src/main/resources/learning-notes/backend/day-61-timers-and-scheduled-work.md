# Backend Day 61: Timers and Scheduled Work (what a real `ScheduledThreadPoolExecutor` does when a run is slow, throws, or shares a thread with another job; why one exception kills a `java.util.Timer`; holding a million timeouts in a heap, a hashed timer wheel and the JDK's scheduler with and without `removeOnCancel`; `nanoTime` wrap-around; a thousand pollers with and without jitter; and what to do with the runs a scheduler missed while it was down)

**Goal:**
- Know exactly what Java's schedulers do in the awkward cases: a run longer than its period, a run that throws, two jobs on one scheduler thread, and a task cancelled long before it is due.
- Hold many timeouts cheaply: know when a heap is fine and when a **timer wheel** is better (most timeouts are cancelled, not fired).
- Measure time with the right clock and compare `nanoTime` values safely.
- Spread periodic load with **jitter**, and choose a **misfire policy** (catch up, run once, skip) on purpose.
- Ready for: "`scheduleAtFixedRate` vs `scheduleWithFixedDelay`?", "Our scheduled job silently stopped running. Why?", "Why do all our `@Scheduled` jobs run late?", "How would you implement a million request timeouts?", "What is a timer wheel?", "Why must you never use `currentTimeMillis` for timeouts?", "Our metrics endpoint gets a spike every 10 seconds. Why?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share.
- `Schedules` uses real threads and the real clock, and prints times rounded to the nearest 50 ms so the output doesn't change between runs: the same md5 (`2e7bc8a1`) on 6 runs; the pasted output is a 7th.
- `TimerQueues` is timed: its ranges come from 7 runs (6 before the build plus the one pasted). Each structure is warmed up once before it is measured.
- `Herds` is a seeded simulation (no threads), so it prints the same output every run (md5 `43991d30` on 6 runs).
- What I say about Spring, Quartz, Netty and Kafka is as I know them; none of them was run today. I couldn't change the box's wall clock, so the "wall clock jumps" advice in section 2 wasn't tried.
- This builds on [Day 19](day-19-caching-scheduling-async-events.md), whose section 11 modelled fixed rate and fixed delay on a simulated clock, and [Day 37](day-37-dates-times-time-zones.md), which covers daylight saving gaps and "every 24 hours" drift; today's section 3 checks the model against the real JDK scheduler, and nothing about time zones is repeated.
- **Things I changed after a run:**
  - My first `Schedules` printed two facts as fixed text ("isDone before cancel false" and "6 runs took about 1.5 s") instead of measuring them. Both are now measured; the measured values agreed with the text.
  - My first `Herds` (then called `Calendars`) also printed the misfire policies as fixed sentences and repeated Day 37's daylight-saving examples. The DST part is gone, and the policies are now computed from the down and up times. Its first table had an "average" column that only showed an edge effect (10.9 against 10.0 for the jittered case); I replaced it with "busiest after 10 s", which shows how slowly jitter spreads a herd.
- **What the runs showed:**
  - **Fixed rate catches up; fixed delay drifts:** after one 700 ms run in a 200 ms schedule, fixed rate ran the three missed runs back to back (1300, 1350, 1400, 1450 ms) and was back on its timetable at 1600 ms; fixed delay started each run 200 ms after the last one ended and never got back.
  - **One exception silently ends a periodic task:** runs stopped at 3 (about 12 were due), nothing was logged, and the error appeared only when `get()` was called. The same task with a try/catch inside ran 10 or more times.
  - **One exception kills a `java.util.Timer`:** its only thread died, and scheduling anything else threw `IllegalStateException: Timer already cancelled.`
  - **A slow job on a one-thread scheduler delays every other job:** a heartbeat due every 100 ms didn't run from 100 to 750 ms, then fired 6 times at once; with 2 threads it kept time.
  - **Most timeouts are cancelled, and the structure should make that cheap:** with 1,000,000 timeouts of which 90% were cancelled, a timer wheel fired the remaining 99,993 in 195–275 ms against 627–810 ms for a heap that marks cancelled entries and pops them all. The JDK's scheduler kept all 1,000,000 cancelled tasks in its queue unless `removeOnCancel` was on.
  - **Jitter on the first delay is what breaks a herd:** 1,000 clients started together hit 1,000 requests in one 100 ms slot every 10 s; ±10% on each interval still left a peak of 61 after 10 s, while a random first delay brought the peak down to 18.

---

## 1. Simple explanation
> **In one line:** a scheduler is a queue sorted by "when", with threads that sleep until the first item is due; almost every scheduling bug comes from forgetting that the threads are few and the queue keeps what you put in it.
>
> **Picture:** an alarm clock with a list of alarms and one pair of hands to act on them. If the hands are busy cooking when the next alarm rings, that alarm waits; if you cross an alarm off the list but leave it pinned to the board, the board fills up.

| Need | Use | Watch out for |
|---|---|---|
| Run something every N, keeping a timetable | `scheduleAtFixedRate` | catch-up bursts after a slow run |
| Run something N after the last run finished | `scheduleWithFixedDelay` | the schedule drifts by the run time |
| A timeout that is usually cancelled | `schedule` + `cancel`, with `setRemoveOnCancelPolicy(true)`, or a timer wheel | cancelled tasks kept in the queue |
| At a wall-clock time ("02:00 every day") | cron (Spring `@Scheduled(cron=...)`, Quartz) | time zones and DST ([Day 37](day-37-dates-times-time-zones.md)) |
| Exactly once in a cluster | a scheduler with a shared lock or a leader | every instance runs its own copy otherwise |
| Must survive restarts | a persistent scheduler (a database table, Quartz JDBC store) | what to do with missed runs |

## 2. Key definitions
> **In one line:** the words people use when they talk about timers.
>
> **Picture:** the alarm clock's manual.

- **Fixed rate:** run k is planned at `initialDelay + k × period`; it starts at its planned time or when run k−1 ends, whichever is later. **Fixed delay:** run k starts `delay` after run k−1 ends.
- **Misfire:** a planned run that didn't happen at its time (the scheduler was down, or busy). A **misfire policy** says what to do about it: run all the missed runs, run once, or skip to the next.
- **Wall clock** (`System.currentTimeMillis()`, `Instant.now()`): the time of day. It can jump forwards or backwards when NTP or a person corrects it, as I know it. **Monotonic clock** (`System.nanoTime()`): never goes backwards within one JVM; its value means nothing by itself, only differences do, and it can wrap past `Long.MAX_VALUE`.
- **Timer wheel:** a circular array of buckets, one per tick. A timer goes into bucket `(now + delay) mod size`, with a count of the extra turns ("rounds") it must wait. Adding and cancelling are O(1); each tick visits one bucket. **Hierarchical wheel:** several wheels with coarser ticks, like the hands of a clock, so far-away timers don't wait many rounds.
- **Jitter:** a random amount added to a delay or a first start, so that many clients don't act at the same moment. A **thundering herd** is what you get without it.
- **Lateness:** actual start minus planned start. Schedulers promise "not before", never "exactly at".

## 3. What a real ScheduledThreadPoolExecutor does
> **In one line:** six small experiments on the JDK's scheduler: a slow run, an exception, `Timer`, overlap, a shared thread, and `nanoTime` arithmetic.
>
> **Picture:** testing the alarm clock by making the cook slow, clumsy, or busy with another job.

All times are from the first run (A, D) or from a common start (E), rounded to the nearest 50 ms. Run 3 in part A sleeps 700 ms; the others sleep 50 ms.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class Schedules {
    static long r50(long ms) { return Math.round(ms / 50.0) * 50; }             // times printed to the nearest 50 ms, so the output doesn't change between runs

    // period 200 ms; each run takes 50 ms, except run 3, which takes 700 ms
    static void periodic(String name, boolean fixedRate) throws Exception {
        ScheduledExecutorService ses = Executors.newScheduledThreadPool(1);
        List<Long> starts = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(9);
        long t0 = System.nanoTime();
        Runnable task = () -> {
            int k = starts.size(); starts.add((System.nanoTime() - t0) / 1_000_000);
            try { Thread.sleep(k == 3 ? 700 : 50); } catch (InterruptedException e) { return; }
            done.countDown();
        };
        ScheduledFuture<?> f = fixedRate ? ses.scheduleAtFixedRate(task, 0, 200, TimeUnit.MILLISECONDS)
                                         : ses.scheduleWithFixedDelay(task, 0, 200, TimeUnit.MILLISECONDS);
        done.await(); f.cancel(false); ses.shutdown(); ses.awaitTermination(2, TimeUnit.SECONDS);
        StringJoiner sj = new StringJoiner(" ");
        for (int k = 0; k < 9; k++) sj.add(String.valueOf(r50(starts.get(k))));
        System.out.printf("%-14s starts (ms, nearest 50): %s%n", name, sj);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("A. A periodic task, period 200 ms, each run 50 ms except run 3 (700 ms)");
        periodic("fixed rate", true);
        periodic("fixed delay", false);

        System.out.println();
        System.out.println("B. A periodic task that throws on its 3rd run");
        ScheduledExecutorService ses = Executors.newScheduledThreadPool(1);
        AtomicInteger runs = new AtomicInteger();
        ScheduledFuture<?> f = ses.scheduleAtFixedRate(() -> {
            if (runs.incrementAndGet() == 3) throw new IllegalStateException("bad row");
        }, 0, 50, TimeUnit.MILLISECONDS);
        Thread.sleep(600);
        System.out.println("  runs after 600 ms: " + runs.get() + " (about 12 if it had kept going); isDone " + f.isDone() + "; nothing was printed or logged");
        try { f.get(); } catch (ExecutionException e) { System.out.println("  get() threw ExecutionException, cause: " + e.getCause()); }
        AtomicInteger safeRuns = new AtomicInteger();
        ScheduledFuture<?> g = ses.scheduleAtFixedRate(() -> {
            try { if (safeRuns.incrementAndGet() == 3) throw new IllegalStateException("bad row"); }
            catch (RuntimeException e) { /* log it and carry on */ }
        }, 0, 50, TimeUnit.MILLISECONDS);
        Thread.sleep(600); boolean gDone = g.isDone(); g.cancel(false);
        System.out.println("  with try/catch inside the task: runs after 600 ms " + (safeRuns.get() >= 10 ? "10 or more" : String.valueOf(safeRuns.get())) + "; isDone before cancel " + gDone);
        ses.shutdown();

        System.out.println();
        System.out.println("C. java.util.Timer and one exception");
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> System.out.println("  uncaught in " + t.getName() + ": " + e));
        java.util.Timer timer = new java.util.Timer("Timer-0", true);
        timer.schedule(new TimerTask() { public void run() { throw new IllegalStateException("bad row"); } }, 0);
        Thread.sleep(200);
        try { timer.schedule(new TimerTask() { public void run() { } }, 0); System.out.println("  second task accepted"); }
        catch (IllegalStateException e) { System.out.println("  scheduling another task: " + e); }

        System.out.println();
        System.out.println("D. Does a fixed-rate task overlap itself? 4 threads, period 100 ms, each run 250 ms");
        ScheduledExecutorService four = Executors.newScheduledThreadPool(4);
        AtomicInteger now = new AtomicInteger(), max = new AtomicInteger(), n = new AtomicInteger();
        CountDownLatch six = new CountDownLatch(6); long d0 = System.nanoTime();
        ScheduledFuture<?> h = four.scheduleAtFixedRate(() -> {
            max.accumulateAndGet(now.incrementAndGet(), Math::max); n.incrementAndGet();
            try { Thread.sleep(250); } catch (InterruptedException e) { }
            now.decrementAndGet(); six.countDown();
        }, 0, 100, TimeUnit.MILLISECONDS);
        six.await(); long took = (System.nanoTime() - d0) / 1_000_000; h.cancel(false); four.shutdown(); four.awaitTermination(2, TimeUnit.SECONDS);
        System.out.println("  most runs at the same time: " + max.get() + "; 6 runs took " + (took >= 1400 && took < 1700 ? "1.4–1.7 s (6 × 250 ms back to back)" : took + " ms"));

        System.out.println();
        System.out.println("E. One scheduler thread shared by two jobs: a heartbeat every 100 ms, and a 600 ms report at 150 ms");
        for (int threads : new int[]{1, 2}) {
            ScheduledExecutorService pool = Executors.newScheduledThreadPool(threads);
            List<Long> beats = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch ten = new CountDownLatch(10);
            long b0 = System.nanoTime() + 50_000_000;                          // both jobs are scheduled relative to b0, 50 ms from now
            ScheduledFuture<?> hb = pool.scheduleAtFixedRate(() -> { beats.add((System.nanoTime() - b0) / 1_000_000); ten.countDown(); },
                                                             b0 - System.nanoTime(), 100_000_000, TimeUnit.NANOSECONDS);
            pool.schedule(() -> { try { Thread.sleep(600); } catch (InterruptedException e) { } }, b0 + 150_000_000 - System.nanoTime(), TimeUnit.NANOSECONDS);
            ten.await(); hb.cancel(false); pool.shutdown(); pool.awaitTermination(2, TimeUnit.SECONDS);
            StringJoiner sj = new StringJoiner(" ");
            for (int k = 0; k < 10; k++) sj.add(String.valueOf(r50(beats.get(k))));
            System.out.printf("  %d thread%s: heartbeats at (ms, nearest 50) %s%n", threads, threads == 1 ? " " : "s", sj);
        }

        System.out.println();
        System.out.println("F. nanoTime values can wrap; compare differences, not values");
        long t0 = Long.MAX_VALUE - 100, deadline = t0 + 200;                  // a deadline 200 ns after t0 overflows to a negative number
        System.out.println("  t0 = " + t0 + ", deadline = t0 + 200 = " + deadline);
        System.out.println("  deadline > t0: " + (deadline > t0) + "    deadline - t0 > 0: " + (deadline - t0 > 0) + " (difference " + (deadline - t0) + ")");
    }
}
```

Real output (JDK 21):

```text
A. A periodic task, period 200 ms, each run 50 ms except run 3 (700 ms)
fixed rate     starts (ms, nearest 50): 0 200 400 600 1300 1350 1400 1450 1600
fixed delay    starts (ms, nearest 50): 0 250 500 750 1650 1900 2150 2400 2650

B. A periodic task that throws on its 3rd run
  runs after 600 ms: 3 (about 12 if it had kept going); isDone true; nothing was printed or logged
  get() threw ExecutionException, cause: java.lang.IllegalStateException: bad row
  with try/catch inside the task: runs after 600 ms 10 or more; isDone before cancel false

C. java.util.Timer and one exception
  uncaught in Timer-0: java.lang.IllegalStateException: bad row
  scheduling another task: java.lang.IllegalStateException: Timer already cancelled.

D. Does a fixed-rate task overlap itself? 4 threads, period 100 ms, each run 250 ms
  most runs at the same time: 1; 6 runs took 1.4–1.7 s (6 × 250 ms back to back)

E. One scheduler thread shared by two jobs: a heartbeat every 100 ms, and a 600 ms report at 150 ms
  1 thread : heartbeats at (ms, nearest 50) 0 100 750 750 750 750 750 750 800 900
  2 threads: heartbeats at (ms, nearest 50) 0 100 200 300 400 500 600 700 800 900

F. nanoTime values can wrap; compare differences, not values
  t0 = 9223372036854775707, deadline = t0 + 200 = -9223372036854775709
  deadline > t0: false    deadline - t0 > 0: true (difference 200)
```

**What it shows:**
- **A. Fixed rate:** planned times 0, 200, 400, ...; run 3 started at 600 and ended at 1300. Runs 4, 5, 6 and 7 were planned for 800, 1000, 1200 and 1400, all in the past by then, so each started as soon as the previous ended (1300, 1350, 1400, 1450); run 8 was on time at 1600. This is Day 19's simulated rule, confirmed by the real thing. **Fixed delay:** every start is 200 ms after the previous end (each run lasts 50 ms, so starts are 250 ms apart), and after the slow run the whole schedule stays 650 ms behind.
- **B. An exception ends a periodic task for good,** and nobody is told: the future is done, `get()` rethrows the cause inside an `ExecutionException`, and no thread printed anything. The JDK documents this ("subsequent executions are suppressed", as I remember the Javadoc). Catch everything inside a periodic task and log it, or the job just stops one night. As I know it, Spring's `@Scheduled` wraps tasks in an error handler that logs and keeps going, so this bites plain-Java schedulers more than Spring ones.
- **C. `java.util.Timer` has one thread,** and an exception in any task kills it: every later `schedule` threw `IllegalStateException: Timer already cancelled.` Use a `ScheduledExecutorService` instead.
- **D. A fixed-rate task never runs twice at the same time,** even with 4 idle threads: when each run (250 ms) is longer than the period (100 ms), runs just follow each other. You don't need a lock against overlap of the *same* task in one JVM; you do need one across instances.
- **E. A slow job on a shared thread delays the others:** with one thread, the heartbeats planned for 200 to 700 ms couldn't run while the report did, then ran back to back at 750. As I know it, Spring Boot's default task scheduler has one thread, so one slow `@Scheduled` method delays every other one; give it a pool (`spring.task.scheduling.pool.size`) or move slow work to its own executor.
- **F. `nanoTime` can overflow:** 200 ns after a value near `Long.MAX_VALUE` is a negative number, so `deadline > now` is wrong, while `deadline - now > 0` is right. The `nanoTime` Javadoc says to compare values this way, as I remember it. `nanoTime` can start anywhere; this example puts it near the edge on purpose.

## 4. A million timeouts: heap, timer wheel and the JDK's queue (timed)
> **In one line:** add 1,000,000 timeouts, cancel 90% of them (the reply came in time), then fire the rest, in three structures.
>
> **Picture:** a doctor's waiting room: a numbered queue sorted by appointment time (heap), or 512 chairs around a clock face where each patient sits under their minute (wheel). Most patients cancel; in the first room they stay seated until called and told to leave.

The heap orders by due time and marks a cancelled timer instead of removing it (removing from a `PriorityQueue` is O(n)); popping skips marked ones. The wheel has 512 one-tick slots in doubly linked lists, so cancel unlinks in O(1); firing walks the 60,000 ticks. Both fire the same timers in the same order, and the program checks that with a checksum. The JDK part schedules 1,000,000 tasks an hour away and cancels 900,007 of them.

```java
import java.util.*;
import java.util.concurrent.*;

public class TimerQueues {
    static final int N = 1_000_000, MAXD = 60_000;                             // 1,000,000 timeouts, each due 1..60,000 ticks (1 tick = 1 ms) from now
    static final class T { final int id, due; boolean cancelled; int rounds; T prev, next; T(int id, int due) { this.id = id; this.due = due; } }

    // 1. a min-heap ordered by due time; cancel only marks the timer, and it is skipped when popped
    static long[] heap(int[] due, boolean[] cancel) {
        long t0 = System.nanoTime();
        PriorityQueue<T> pq = new PriorityQueue<>(Comparator.comparingInt((T t) -> t.due).thenComparingInt(t -> t.id));
        T[] all = new T[N]; for (int i = 0; i < N; i++) pq.add(all[i] = new T(i, due[i]));
        long t1 = System.nanoTime();
        for (int i = 0; i < N; i++) if (cancel[i]) all[i].cancelled = true;
        long t2 = System.nanoTime(), sum = 0, fired = 0; int sizeAfterCancel = pq.size();
        while (!pq.isEmpty()) { T t = pq.poll(); if (!t.cancelled) { fired++; sum = sum * 31 + (long) t.id * 100_003 + t.due; } }
        long t3 = System.nanoTime();
        return new long[]{(t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000, fired, sum, sizeAfterCancel};
    }

    // 2. a hashed timer wheel: 512 slots, one per tick; a timer further away waits extra turns ("rounds"); cancel unlinks it
    static long[] wheel(int[] due, boolean[] cancel) {
        final int S = 512; T[] head = new T[S];
        long t0 = System.nanoTime();
        T[] all = new T[N];
        for (int i = 0; i < N; i++) {
            T t = all[i] = new T(i, due[i]); t.rounds = due[i] / S; int s = due[i] % S;
            t.next = head[s]; if (head[s] != null) head[s].prev = t; head[s] = t;
        }
        long t1 = System.nanoTime(); int live = N;
        for (int i = 0; i < N; i++) if (cancel[i]) {
            T t = all[i]; int s = t.due % S;
            if (t.prev != null) t.prev.next = t.next; else head[s] = t.next;
            if (t.next != null) t.next.prev = t.prev; live--;
        }
        long t2 = System.nanoTime(), sum = 0, fired = 0;
        List<T> due_ = new ArrayList<>();
        for (int tick = 0; tick <= MAXD; tick++) {
            int s = tick % S; due_.clear();
            for (T t = head[s]; t != null; t = t.next) {
                if (t.rounds == 0) {                                          // due now: unlink and fire
                    if (t.prev != null) t.prev.next = t.next; else head[s] = t.next;
                    if (t.next != null) t.next.prev = t.prev;
                    due_.add(t);
                } else t.rounds--;
            }
            due_.sort(Comparator.comparingInt(t -> t.id));                    // same order as the heap, so the checksums can be compared
            for (T t : due_) { fired++; sum = sum * 31 + (long) t.id * 100_003 + t.due; }
        }
        long t3 = System.nanoTime();
        return new long[]{(t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000, fired, sum, live};
    }

    // 3. the JDK's ScheduledThreadPoolExecutor: schedule far in the future, then cancel 90%
    static long[] stpe(boolean[] cancel, boolean removeOnCancel) throws Exception {
        ScheduledThreadPoolExecutor ex = new ScheduledThreadPoolExecutor(1);
        ex.setRemoveOnCancelPolicy(removeOnCancel);
        Runnable r = () -> { };
        long t0 = System.nanoTime();
        List<ScheduledFuture<?>> fs = new ArrayList<>(N);
        for (int i = 0; i < N; i++) fs.add(ex.schedule(r, 3_600_000 + i, TimeUnit.MILLISECONDS));   // an hour away, so nothing runs
        long t1 = System.nanoTime();
        for (int i = 0; i < N; i++) if (cancel[i]) fs.get(i).cancel(false);
        long t2 = System.nanoTime(); int size = ex.getQueue().size();
        ex.shutdownNow();
        return new long[]{(t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, size};
    }

    public static void main(String[] args) throws Exception {
        Random rnd = new Random(61);
        int[] due = new int[N]; boolean[] cancel = new boolean[N]; int nc = 0;
        for (int i = 0; i < N; i++) { due[i] = 1 + rnd.nextInt(MAXD); cancel[i] = rnd.nextInt(10) != 0; if (cancel[i]) nc++; }
        System.out.printf("%,d timeouts due in 1..%,d ms; %,d of them (%.1f%%) cancelled before they fire%n%n", N, MAXD, nc, 100.0 * nc / N);
        heap(due, cancel); wheel(due, cancel);                                // warm-up, not reported
        long[] h = heap(due, cancel), w = wheel(due, cancel);
        System.out.printf("%-34s %9s %9s %13s %14s%n", "", "add (ms)", "cancel", "fire all", "left after cancel");
        System.out.printf("%-34s %9d %9d %13d %14s%n", "heap, cancel marks the timer", h[0], h[1], h[2], String.format("%,d", h[5]));
        System.out.printf("%-34s %9d %9d %13d %14s%n", "timer wheel, 512 slots", w[0], w[1], w[2], String.format("%,d", w[5]));
        System.out.printf("same timers fired: heap %,d, wheel %,d, same order checksum: %b%n%n", h[3], w[3], h[4] == w[4]);
        stpe(cancel, false); stpe(cancel, true);                              // warm-up
        long[] a = stpe(cancel, false), b = stpe(cancel, true);
        System.out.printf("%-34s %9s %9s %13s%n", "ScheduledThreadPoolExecutor", "schedule", "cancel", "queue size");
        System.out.printf("%-34s %9d %9d %13s%n", "removeOnCancel false (default)", a[0], a[1], String.format("%,d", a[2]));
        System.out.printf("%-34s %9d %9d %13s%n", "removeOnCancel true", b[0], b[1], String.format("%,d", b[2]));
    }
}
```

Real output (JDK 21):

```text
1,000,000 timeouts due in 1..60,000 ms; 900,007 of them (90.0%) cancelled before they fire

                                    add (ms)    cancel      fire all left after cancel
heap, cancel marks the timer              78         8           810      1,000,000
timer wheel, 512 slots                    62        29           217         99,993
same timers fired: heap 99,993, wheel 99,993, same order checksum: true

ScheduledThreadPoolExecutor         schedule    cancel    queue size
removeOnCancel false (default)           152        15     1,000,000
removeOnCancel true                      142       145        99,993
```

**What it shows (ranges over 7 runs):**
- **Adding:** heap 65–80 ms, wheel 26–62 ms. Both are fast; the heap pays O(log n) per add.
- **Cancelling:** marking a heap entry took 4–9 ms; unlinking from the wheel 18–29 ms. Both are O(1), but it was slower here, probably because unlinking writes to two neighbours scattered in memory.
- **Firing:** heap 627–810 ms, wheel 195–275 ms. The heap still held all 1,000,000 entries, so it popped 900,007 dead ones in O(log n) each; the wheel only visited the 99,993 live timers (each once per turn of the wheel until it was due, at most 118 turns for 60,000 ticks). The wheel also keeps memory flat: cancelled timers are gone at once.
- **JDK scheduler:** with the default policy, `cancel` took 14–17 ms but left the queue at 1,000,000 entries (each holding its task and whatever it captured: a leak if timeouts are scheduled for every request). With `setRemoveOnCancelPolicy(true)`, cancel removed each one from the heap (its tasks remember their heap index, as I know the code, so a removal is O(log n)): 104–145 ms, and the queue held only the 99,993 live tasks.
- **What production code uses, as I know it:** Netty's `HashedWheelTimer` for connection and request timeouts, Kafka's hierarchical timing wheels for delayed requests, and the JDK's heap for general scheduling. A wheel's catch is precision: a timer fires on a tick, not at its exact nanosecond, which is fine for timeouts.

## 5. Herds and missed runs
> **In one line:** a seeded simulation of 1,000 pollers, and the three answers to "the scheduler was down; what now?".
>
> **Picture:** a whole office leaving for lunch at 12:00 sharp, and a newspaper delivery after a strike: deliver every missed paper, just today's, or wait for tomorrow's.

```java
import java.time.*;
import java.util.*;

public class Herds {

    public static void main(String[] args) {
        System.out.println("A. 1,000 clients poll every 10 s, all starting at the same moment (after a deploy); requests in the busiest 100 ms of 60 s");
        System.out.printf("  %-38s %8s  %18s%n", "", "busiest", "busiest after 10 s");
        herd("no jitter", 0, false);
        herd("each interval 10 s ± 10%", 0.10, false);
        herd("random first delay 0..10 s, no jitter", 0, true);
        herd("random first delay and ± 10%", 0.10, true);

        System.out.println();
        System.out.println("B. An hourly job (due on the hour); the scheduler was down from 09:40 to 15:20; what runs when it comes back");
        LocalTime down = LocalTime.of(9, 40), up = LocalTime.of(15, 20);
        List<LocalTime> missed = new ArrayList<>();
        for (LocalTime t = LocalTime.of(10, 0); !t.isAfter(up); t = t.plusHours(1)) if (t.isAfter(down)) missed.add(t);
        LocalTime next = up.withMinute(0).plusHours(1);
        System.out.println("  missed: " + missed.size() + " runs " + missed);
        for (String p : new String[]{"run all missed", "run once (coalesce)", "skip to the next"}) {
            int now = p.startsWith("run all") ? missed.size() : p.startsWith("run once") ? (missed.isEmpty() ? 0 : 1) : 0;
            System.out.printf("  %-20s %d run(s) at %s, then the next at %s%n", p + ":", now, up, next);
        }
    }

    static void herd(String name, double jitter, boolean randomStart) {
        Random r = new Random(61);
        int[] bucket = new int[600];                                          // 100 ms buckets over 60 s
        int total = 0;
        for (int c = 0; c < 1000; c++) {
            double t = randomStart ? r.nextDouble() * 10_000 : 0;
            while (t < 60_000) {
                bucket[(int) (t / 100)]++; total++;
                t += 10_000 * (1 + jitter * (2 * r.nextDouble() - 1));
            }
        }
        int max = Arrays.stream(bucket).max().getAsInt(), late = Arrays.stream(bucket, 100, 600).max().getAsInt();
        System.out.printf("  %-38s %8d  %18d%n", name, max, late);
    }
}
```

Real output (JDK 21):

```text
A. 1,000 clients poll every 10 s, all starting at the same moment (after a deploy); requests in the busiest 100 ms of 60 s
                                          busiest  busiest after 10 s
  no jitter                                  1000                1000
  each interval 10 s ± 10%                   1000                  61
  random first delay 0..10 s, no jitter        18                  18
  random first delay and ± 10%                 20                  19

B. An hourly job (due on the hour); the scheduler was down from 09:40 to 15:20; what runs when it comes back
  missed: 6 runs [10:00, 11:00, 12:00, 13:00, 14:00, 15:00]
  run all missed:      6 run(s) at 15:20, then the next at 16:00
  run once (coalesce): 1 run(s) at 15:20, then the next at 16:00
  skip to the next:    0 run(s) at 15:20, then the next at 16:00
```

**What it shows:**
- **No jitter:** every client polled in the same 100 ms slot, every 10 s, for the whole minute: 1,000 requests at once against an average of 10 per slot.
- **Jitter on each interval only** (10 s ± 10%) didn't help at first: the first slot still had all 1,000, and 10 s later the herd had spread only to 61 in the busiest slot. The spread grows slowly, round by round.
- **A random first delay** (anywhere in the first period) spread the load at once: a busiest slot of 18. Adding interval jitter on top barely changed it (20 and 19), but keeps clients from falling back into step.
- **Misfires:** six hourly runs were missed. "Run all" does 6 runs the moment the scheduler is back, right for something like hourly billing that must run for each hour (and must then be idempotent); "run once" suits a job that processes everything outstanding anyway; "skip" suits a job whose output is replaced by the next run. As I know it, Quartz lets you pick this per trigger ("misfire instructions"), and a plain `ScheduledExecutorService` has no memory of missed runs at all: they are lost when the JVM is down.

## 6. Scheduling in production
> **In one line:** a scheduled job in a service needs a thread budget, error handling, a cluster-wide "only one runs" rule, and a stored record of what ran.
>
> **Picture:** a night-shift rota: who is on duty, what happens if they're ill, and a logbook.

- **Threads:** give the scheduler enough threads for the jobs that can be due together, and keep slow work off it (the scheduled method hands work to another executor and returns).
- **Errors:** catch and log in every periodic task, and alert on "hasn't run successfully for 2 periods", because a job that stopped makes no noise (part B).
- **Cluster:** each instance runs its own scheduler, so 5 pods run the job 5 times. Use a lock row with an expiry (ShedLock does this, as I know it), a leader, or a single scheduler service; make the job idempotent anyway, because a lock with an expiry can be held twice ([Day 27](day-27-redis-in-depth.md) covers leases and fencing tokens).
- **Persistence:** if a run must not be lost, store the schedule and "last successful run" in a database and decide the misfire policy explicitly; an in-memory scheduler forgets everything on restart.
- **Timeouts at scale:** cancel timeouts when the reply arrives, and turn on `removeOnCancel` (or use a wheel) so cancelled ones don't pile up.
- **Clocks:** measure durations and deadlines with `nanoTime`; use the wall clock only for "what time is it" and for wall-clock schedules.
- **Shutdown:** stop the scheduler first and let the current runs finish ([Day 60](day-60-graceful-shutdown-and-jvm-lifecycle.md)); `ScheduledThreadPoolExecutor` by default doesn't run delayed tasks after `shutdown`, as I remember its policies (`setExecuteExistingDelayedTasksAfterShutdownPolicy`), not tried today.

## 7. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels on the alarm clock's buttons.

- `Executors.newScheduledThreadPool(n)`: a `ScheduledThreadPoolExecutor` with n threads, all non-daemon.
- `schedule(task, delay, unit)`: run once after the delay; returns a `ScheduledFuture`.
- `scheduleAtFixedRate(task, initialDelay, period, unit)` and `scheduleWithFixedDelay(task, initialDelay, delay, unit)`: periodic; the future completes only when cancelled or when a run throws.
- `ScheduledFuture.cancel(false)`: stop future runs but don't interrupt a run in progress. `isDone()`, `get()`: as for any `Future`; `get()` throws `ExecutionException` wrapping the task's exception.
- `ScheduledThreadPoolExecutor.setRemoveOnCancelPolicy(true)`: remove a task from the queue when it is cancelled. `getQueue()`: the delay queue, used here only to count.
- `java.util.Timer`, `TimerTask`: the old single-thread timer; `Timer(name, true)` makes its thread a daemon.
- `Thread.setDefaultUncaughtExceptionHandler`: called when a thread dies from an exception; used to print the `Timer`'s death in one line.
- `System.nanoTime()`: the monotonic clock, in nanoseconds.
- `CountDownLatch`, `AtomicInteger`, `Collections.synchronizedList`: to wait for a number of runs and count them safely from scheduler threads.
- `PriorityQueue` with a `Comparator`: the heap in section 4.
- `LocalTime`: the hours in the misfire example.

## 8. Common mistakes
> **In one line:** the scheduling bugs that reach production.
>
> **Picture:** the alarm clock's "known issues" sheet.

- A periodic task without try/catch: one bad row and it stops forever, silently.
- `java.util.Timer` in server code: one exception and every timer in it is gone.
- All `@Scheduled` methods on Spring's default single thread, so one slow job delays the rest.
- Fixed rate for a job that can run long, then a burst of catch-up runs after a pause (GC, a slow database); use fixed delay when "rest between runs" is what you mean.
- Request timeouts scheduled and cancelled without `removeOnCancel`, so the queue grows with every request.
- `currentTimeMillis` for timeouts or durations, so a clock correction makes timeouts fire early or never; `a > b` on `nanoTime` values.
- Every client polling, refreshing a token or retrying on the same round number, because they started together.
- A job that runs on every instance in the cluster, or none of them during a deploy.
- Assuming missed runs will happen later: an in-memory scheduler forgets them.

## 9. Every-corner checklist
> **In one line:** what to check before saying "the job is scheduled".
>
> **Picture:** the rota, signed off.

- Fixed rate or fixed delay, chosen on purpose; what happens when a run is longer than the period.
- Exceptions caught and logged inside the task; an alert if it hasn't succeeded for a while.
- Enough scheduler threads; slow work moved to its own executor.
- One run per cluster (lock or leader), and the job idempotent anyway.
- Time zone and DST behaviour for wall-clock schedules ([Day 37](day-37-dates-times-time-zones.md)).
- Misfire policy: catch up, once, or skip; written down.
- Jitter on first start and on intervals for anything many clients do.
- Timeouts cancelled on success, with `removeOnCancel` or a wheel; measured with `nanoTime` and compared by difference.
- Shutdown: stop scheduling, finish or abandon runs on purpose.
- Tests use a controllable clock instead of sleeping.

## 10. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **Fixed rate vs fixed delay?** Fixed rate keeps a timetable and runs late runs back to back (1300, 1350, 1400, 1450 ms here after one slow run, then back on time); fixed delay waits after each run ends and never catches up.
2. **Can a fixed-rate task run twice at once?** Not in one executor: with 4 threads and a run longer than the period, at most 1 ran at a time.
3. **Our scheduled job stopped and nothing was logged. Why?** A run threw; a periodic task's later runs are then suppressed, and the exception sits in the future until someone calls `get()`. Catch inside the task.
4. **What's wrong with `java.util.Timer`?** One thread, and one exception cancels the whole timer ("Timer already cancelled.").
5. **Why do all our scheduled jobs run late?** They share one thread and one of them is slow: a 600 ms job here pushed a 100 ms heartbeat back by 650 ms.
6. **How would you handle a million request timeouts?** A timer wheel, or the JDK scheduler with `removeOnCancel`, because most are cancelled; here a wheel fired the remaining 10% in 195–275 ms against 627–810 ms for a heap full of dead entries.
7. **What is a timer wheel?** A ring of buckets, one per tick; O(1) add and cancel, one bucket per tick to fire; precision is one tick. Netty and Kafka use them, as I know it.
8. **`currentTimeMillis` or `nanoTime` for a timeout?** `nanoTime`: it doesn't jump when the clock is corrected; compare with `deadline - now > 0`, because the values can wrap.
9. **How do you stop a thundering herd of pollers?** A random first delay (the peak fell from 1,000 to 18 here) plus jitter on each interval.
10. **The scheduler was down for 6 hours. What runs?** Whatever the misfire policy says: all 6, one, or none; an in-memory scheduler runs none and remembers nothing.

## 11. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the on-call channel at 3 AM.

1. **"The nightly cleanup hasn't run for a week, and there's no error in the logs."** A run threw and the periodic task was suppressed; look for a `ScheduledFuture` nobody checks. Catch inside, and alert on "last success".
2. **"Heap usage grows all day and drops at restart; the heap dump is full of `ScheduledFutureTask`."** Timeouts are scheduled per request and cancelled without `removeOnCancel`.
3. **"Every 10 s our config service gets a spike and some calls time out."** All clients started together after a deploy and poll on the same beat; add a random first delay.
4. **"After a long GC pause, a job ran five times in a row."** Fixed rate caught up; use fixed delay, or skip runs that are already late.
5. **"Emails were sent three times."** The job runs on every instance; add a cluster lock and make sending idempotent.
6. **"Request timeouts fired all at once after the server's clock was corrected."** The deadline used the wall clock; use `nanoTime`.

## 12. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on schedules, timer structures, clocks, jitter and misfires; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-61-practice-problems.md](day-61-practice-problems.md).

Quick revision:
- Fixed rate catches up in bursts; fixed delay drifts; neither overlaps itself.
- A throw ends a periodic task silently; `Timer` dies completely.
- One scheduler thread means every job waits for the slowest.
- Most timeouts are cancelled: wheel, or `removeOnCancel`.
- `nanoTime` for durations, compared by difference.
- Jitter the first start; choose a misfire policy.
