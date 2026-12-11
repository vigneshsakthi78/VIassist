# Day 54: Design a Thread Pool Executor (core threads first, then a bounded queue, then extra threads, then a rejection policy; extra threads retire after keep-alive; shutdown runs what is queued and shutdownNow hands it back; the decisions live in a pure core that a virtual-time simulator and a real threaded pool both use; a model on 2,000 random scripts, 8 mutants, and 4 submitters racing three designs)

**Goal:**
- Design `ThreadPoolExecutor` from scratch in an LLD round: the admission rules, the worker loop, keep-alive, rejection policies, futures and shutdown, with the decisions separated from the threads so they can be tested exactly.
- Know what interviewers probe: why the queue fills before extra threads start, what each rejection policy does, why `Executors.newFixedThreadPool` can run out of memory, how a worker waits and wakes, why a check-then-act on the worker count must be atomic, and how to shut down cleanly.
- Ready for: "Design a thread pool", "What happens when you submit a task?", "Why didn't my pool grow past the core size?", "What does CallerRunsPolicy do?", "How do you shut a pool down?", "How would you test it?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share.
- `ThreadPool` printed the same output on 6 runs (the same md5). Its 12 tests passed, and all 8 planted bugs (mutants) were killed. Tests 1–8 and 12 run the pool's core in virtual time, so they're exact; tests 9–11 use real threads with latches, so their outcome doesn't depend on timing either.
- `PoolRace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run, in order:**
  - My first test 5 expected 3 idle threads at time 3. The run said 2, and the run was right: worker 1 had taken task 2 from the queue at time 2 and was busy until time 4. I fixed the test, not the code.
  - My first version also ran the 3 real-thread tests against every mutant. Under a broken core some of them waited for their 5-second timeouts, and in 1 of 6 runs a mutant's count of failing tests came out different, so the output wasn't stable. Mutants now face only the 9 virtual-time tests (still 8 of 8 killed, each by at least one hand-written test besides the random one), and the real-thread tests run on the real design. The program went from about 16 s to under 1 s.
  - My first race used tiny tasks and a 64-slot queue, and the broken pool never went over its maximum in 3 rounds: the queue rarely filled, so the "start an extra thread" branch hardly ran. I shrank the queue to 4, made each task spin for about 10 µs, and added one `Thread.yield()` between the broken pool's decision and its action, to widen the gap. That makes the race show up in seconds; in production the same gap exists, just narrower.
  - While doing that I saw the JDK's `getLargestPoolSize()` report 5 for a maximum of 4. As I read the JDK source, a retiring worker is uncounted slightly before it leaves the workers set, so a replacement can briefly coexist with it. So I stopped trusting pool-size counters and measured what matters: the most tasks running at once on pool threads. For the JDK and for my pool that never went above 4.
- **What the runs showed:**
  - **The JDK's order is core → queue → extra → reject:** with core 1, max 2 and a queue of 2, tasks 2 and 3 waited in the queue while only one thread ran; only task 4, arriving to a full queue, got the second thread, and it ran **before** the queued tasks 2 and 3.
  - **A check-then-act on the worker count overshoots:** the broken pool had more than 4 tasks running at once in 2–7 of 10 rounds in every run, while this lesson's pool and the JDK's never did.
  - **No design lost a task;** caller-runs turned every overflow into work on the submitting thread.
- Builds on low-level design [Day 5](day-05-concurrency-in-lld.md) (locks and races), [Day 26](day-26-job-scheduler.md) (job scheduling), [Day 41](day-41-connection-pool.md) (a pool of resources with waiting); backend [Day 26](../backend/day-26-performance-pools-virtual-threads.md) (pool sizing, virtual threads) and [Day 52](../backend/day-52-completablefuture-async-composition.md) (futures).

---

## 1. Words you need today
> **In one line:** a pool keeps a few threads alive and feeds them tasks from a queue, so you don't pay for a new thread per task or run unlimited threads at once.
>
> **Picture:** a kitchen with a few permanent cooks, a ticket rail with room for a few orders, temporary cooks you can call in when the rail is full, and a host who turns guests away (or makes them cook) when even that isn't enough.

- **Core size:** threads the pool starts first and keeps even when idle (unless core time-out is enabled).
- **Maximum size:** the most threads the pool will ever run.
- **Work queue:** tasks waiting for a thread; bounded (a fixed capacity) or unbounded.
- **Extra (non-core) thread:** a thread above core size; it retires after **keep-alive** time with nothing to do.
- **Rejection policy:** what happens when threads and queue are full, or after shutdown: abort (throw), caller-runs, discard, discard-oldest.
- **Worker:** a thread running a loop: take a task, run it, repeat; wait when there's nothing to do.
- **Shutdown:** stop accepting tasks, finish the queued ones, then stop. **shutdownNow:** stop accepting, hand back the queued ones, interrupt the running ones.
- **Future:** a handle to a task's result or exception, and a way to wait for it.
- **Backpressure:** slowing the producer when consumers can't keep up; caller-runs does it by making the producer do the work.

## 2. Requirements
> **In one line:** what the pool must do, and how it must behave under load and during shutdown.
>
> **Picture:** the kitchen's house rules.

**Functional:**
- `execute(Runnable)` and `submit(Callable) → Future`.
- Admission in the JDK's order: below core, start a thread; else queue if there's room; else start an extra thread below max; else apply the rejection policy.
- Extra threads retire after keep-alive; core threads stay.
- Four rejection policies; `shutdown`, `shutdownNow`, `awaitTermination`.
- A task that throws must not kill the pool; a callable's exception must reach `Future.get`.

**Non-functional:**
- Thread-safe: never more than max threads, never a lost or double-run task.
- Testable: the rules can be checked exactly, without sleeping and hoping.
- Cheap when idle: idle threads block, they don't spin.

## 3. Entities and responsibilities
> **In one line:** a pure core makes decisions; a simulator and a real pool carry them out.
>
> **Picture:** the head chef's rulebook, a training kitchen with a stopwatch, and the real kitchen.

| Class | Responsibility |
|---|---|
| `Core` | the decisions: `submit` (admit how?), `next` (what should this worker do?), `shutdown`, `shutdownNow`, `terminated`. No threads, no clock; callers hold a lock |
| `Task` | an id, a duration (for the simulator) and the `Runnable` body |
| `Sim` + `SimWorker` | virtual time: workers have a finish time or an idle deadline; events run in (time, worker id) order |
| `model(...)` | a separate tick-by-tick simulation written straight from the rules, used as the oracle |
| `Pool` | the real thing: one `ReentrantLock` around the core, real threads, a `Condition` for idle workers, `FutureTask` for results |
| 8 `Core` subclasses | planted bugs (mutants), each overriding one method |

## 4. The flow of submit, run, retire and shutdown
> **In one line:** every arrow below is one call into the core, under the lock.
>
> **Picture:** a ticket's path through the kitchen.

```text
submit(task) ──► state != RUNNING? ─yes─► policy (caller-runs and discard-oldest discard after shutdown)
                    │ no
                    ▼
              workers < core? ─yes─► start a worker with THIS task
                    │ no
                    ▼
              queue has room? ─yes─► enqueue, signal one idle worker
                    │ no
                    ▼
              workers < max?  ─yes─► start an extra worker with THIS task
                    │ no
                    ▼
              policy: abort (throw) | caller-runs | discard | discard-oldest (drop the head, try again)

worker loop: run task ─► next(timedOut):
     STOP ─► exit      queue not empty ─► take the head      SHUTDOWN ─► exit
     timed out and workers > core ─► exit (retire)            otherwise ─► WAIT (timed only if workers > core)
```

## 5. APIs
> **In one line:** the same surface as `ExecutorService`, minus what an interview doesn't need.
>
> **Picture:** the kitchen's order window.

```java
Pool(CoreFactory f, int core, int max, int queueCapacity, long keepAliveMs, Policy policy)
void execute(Runnable task)                    // may throw RejectedExecutionException (abort policy)
<T> Future<T> submit(Callable<T> task)         // a FutureTask, so exceptions come back from get()
void shutdown()                                // no new tasks; queued ones still run
List<Runnable> shutdownNow()                   // no new tasks; queued ones returned; workers interrupted
boolean awaitTermination(long ms)              // true once every worker has exited
```

## 6. The key design decisions
> **In one line:** the choices an interviewer will ask you to defend.
>
> **Picture:** the head chef explaining the rulebook.

| Decision | Choice | Why |
|---|---|---|
| order of growth | core → queue → extra → reject (the JDK's) | threads are expensive; the queue absorbs bursts. The cost: with an unbounded queue the pool never grows past core |
| who gets the extra thread | the task that just arrived | no hand-off needed; but it runs before older queued tasks, so ordering isn't FIFO under overload |
| decisions vs threads | a pure `Core` called under one lock | exact tests in virtual time; the real pool and the simulator can't disagree about the rules |
| one lock or lock-free | one `ReentrantLock` + `Condition` | simple and correct; the JDK packs state and count into one atomic int (`ctl`) for speed, as I know it |
| idle waiting | `Condition.await` / `awaitNanos(keepAlive)` | blocked threads use no CPU; keep-alive is a timed wait |
| which thread retires | whichever times out while workers > core | threads are not labelled "core"; the last ones left are the core |
| failing tasks | caught in the worker loop | the worker survives; the JDK instead lets the worker die and starts a replacement, as I know it |
| futures | `FutureTask` | captures the result or the exception for `get()` |

## 7. The full program
> **In one line:** the core, eight mutants, the simulator, the model, the real pool, the tests and a demo, in one file.
>
> **Picture:** the whole rulebook, the training kitchen and the real kitchen on one page.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class ThreadPool {                                                       // a thread pool with the JDK's admission rules: core, queue, extra threads, reject
    enum Policy { ABORT, CALLER_RUNS, DISCARD, DISCARD_OLDEST }
    enum Admission { NEW_WORKER, QUEUED, CALLER_RUNS, DISCARDED, REJECTED }
    enum State { RUNNING, SHUTDOWN, STOP }
    static final Object WAIT = new Object(), EXIT = new Object();              // what a worker is told when there is no task for it

    static class Task { final int id; final long dur; final Runnable body; Task dropped; Task(int id, long dur, Runnable body) { this.id = id; this.dur = dur; this.body = body; } }

    // ---- the core: every decision, no threads and no clock; callers hold a lock around each call
    static class Core {
        final int core, max, cap; final Policy policy;
        final ArrayDeque<Task> queue = new ArrayDeque<>(); State state = State.RUNNING;
        int workers, peak; long completed; Task lastDropped;
        Core(int core, int max, int cap, Policy policy) { this.core = core; this.max = max; this.cap = cap; this.policy = policy; }
        Admission submit(Task t) {
            if (state != State.RUNNING) return reject(t, true);
            if (workers < core) return newWorker();                             // below core: always a new thread, even if others are idle
            if (queue.size() < cap) { queue.add(t); return Admission.QUEUED; }
            if (workers < max) return newWorker();                              // queue full: an extra thread, which runs THIS task
            return reject(t, false);
        }
        Admission newWorker() { workers++; peak = Math.max(peak, workers); return Admission.NEW_WORKER; }
        Admission reject(Task t, boolean shut) {
            switch (policy) {
                case CALLER_RUNS: return shut ? Admission.DISCARDED : Admission.CALLER_RUNS;   // after shutdown the JDK's CallerRuns discards
                case DISCARD: return Admission.DISCARDED;
                case DISCARD_OLDEST:
                    if (shut) return Admission.DISCARDED;
                    lastDropped = queue.poll();                                 // drop the head, then try again with the new task
                    return submit(t);
                default: return Admission.REJECTED;
            }
        }
        Object next(boolean timedOut) {                                         // a worker asks for work
            if (state == State.STOP) return exit();
            if (!queue.isEmpty()) return queue.poll();
            if (state == State.SHUTDOWN) return exit();
            if (timedOut && workers > core) return exit();                      // an extra thread idle for keep-alive: retire it
            return WAIT;
        }
        boolean timedWait() { return workers > core; }                          // only threads above core wait with a timeout
        Object exit() { workers--; return EXIT; }
        void shutdown() { if (state == State.RUNNING) state = State.SHUTDOWN; }
        List<Task> shutdownNow() { state = State.STOP; List<Task> l = new ArrayList<>(queue); queue.clear(); return l; }
        boolean terminated() { return state != State.RUNNING && workers == 0; }
    }

    // ---- eight planted bugs, each a small override
    static class QueueBeforeCore extends Core { QueueBeforeCore(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Admission submit(Task t) { if (state == State.RUNNING && workers > 0 && workers < core && queue.size() < cap) { queue.add(t); return Admission.QUEUED; } return super.submit(t); } }
    static class ExtraBeforeQueue extends Core { ExtraBeforeQueue(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Admission submit(Task t) { if (state == State.RUNNING && workers >= core && workers < max) return newWorker(); return super.submit(t); } }
    static class ExtraTakesHead extends Core { ExtraTakesHead(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Admission submit(Task t) { if (state == State.RUNNING && workers >= core && queue.size() >= cap && cap > 0 && workers < max) { queue.add(t); lastDropped = null; swap = queue.poll(); return newWorker(); } return super.submit(t); }
        Task swap; }
    static class CoreTimesOut extends Core { CoreTimesOut(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Object next(boolean timedOut) { if (timedOut && state == State.RUNNING && queue.isEmpty() && workers > 0) return exit(); return super.next(timedOut); }
        boolean timedWait() { return true; } }
    static class ShutdownDropsQueue extends Core { ShutdownDropsQueue(int a, int b, int c, Policy p) { super(a, b, c, p); }
        void shutdown() { super.shutdown(); queue.clear(); } }
    static class DiscardNewest extends Core { DiscardNewest(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Admission reject(Task t, boolean shut) { if (policy == Policy.DISCARD_OLDEST) return Admission.DISCARDED; return super.reject(t, shut); } }
    static class CallerRunsAfterShutdown extends Core { CallerRunsAfterShutdown(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Admission reject(Task t, boolean shut) { if (policy == Policy.CALLER_RUNS) return Admission.CALLER_RUNS; return super.reject(t, shut); } }
    static class LeakWorkerCount extends Core { LeakWorkerCount(int a, int b, int c, Policy p) { super(a, b, c, p); }
        Object exit() { return EXIT; } }
    interface CoreFactory { Core make(int core, int max, int cap, Policy p); }
    static final CoreFactory REAL = Core::new;

    // ---- a virtual-time driver: workers are records with a finish time or an idle deadline; events go in (time, worker id) order
    static final long NEVER = Long.MAX_VALUE;
    static final class SimWorker { final int id; Task cur; long busyUntil = NEVER, deadline = NEVER; SimWorker(int id) { this.id = id; } }
    static final class Sim {
        final Core c; final long keepAlive; long now; int ids; final TreeMap<Integer, SimWorker> ws = new TreeMap<>();
        final List<String> out = new ArrayList<>(); final Map<Integer, Long> started = new TreeMap<>(); final Map<Integer, String> where = new TreeMap<>();
        Sim(Core c, long keepAlive) { this.c = c; this.keepAlive = keepAlive; }
        void run(SimWorker w, Task t) { w.cur = t; w.busyUntil = now + t.dur; w.deadline = NEVER; started.put(t.id, now); where.put(t.id, "w" + w.id); }
        void handle(SimWorker w, Object r) {
            if (r instanceof Task t) run(w, t);
            else if (r == EXIT) ws.remove(w.id);
            else { w.cur = null; w.busyUntil = NEVER; w.deadline = c.timedWait() ? now + keepAlive : NEVER; }
        }
        void submit(Task t) {
            Admission a = c.submit(t); String s = t.id + ":" + a.name().toLowerCase();
            if (c.lastDropped != null) { s += "(drop " + c.lastDropped.id + ")"; c.lastDropped = null; }
            if (c instanceof ExtraTakesHead e && e.swap != null) { Task head = e.swap; e.swap = null; SimWorker w = new SimWorker(++ids); ws.put(w.id, w); run(w, head); out.add(s); return; }
            switch (a) {
                case NEW_WORKER -> { SimWorker w = new SimWorker(++ids); ws.put(w.id, w); run(w, t); }
                case QUEUED -> wakeIdle();
                case CALLER_RUNS -> { started.put(t.id, now); where.put(t.id, "caller"); }
                default -> { }
            }
            out.add(s);
        }
        void wakeIdle() { for (SimWorker w : new ArrayList<>(ws.values())) if (w.cur == null && ws.containsKey(w.id)) { handle(w, c.next(false)); return; } }
        void wakeAllIdle() { for (SimWorker w : new ArrayList<>(ws.values())) if (w.cur == null && ws.containsKey(w.id)) handle(w, c.next(false)); }
        void advance(long to) {
            while (true) {
                SimWorker best = null; long bt = NEVER;
                for (SimWorker w : ws.values()) { long t = Math.min(w.busyUntil, w.deadline); if (t < bt) { bt = t; best = w; } }   // ties: lowest id (TreeMap order)
                if (best == null || bt > to) break;
                now = bt;
                if (best.busyUntil == bt) { c.completed++; best.cur = null; best.busyUntil = NEVER; handle(best, c.next(false)); }
                else handle(best, c.next(true));
            }
            now = Math.max(now, to);
        }
        String state() { long idle = ws.values().stream().filter(w -> w.cur == null).count();
            return "t" + now + "[w" + c.workers + " idle" + idle + " q" + c.queue.size() + " done" + c.completed + (c.terminated() ? " terminated" : c.state == State.RUNNING ? "" : " " + c.state.name().toLowerCase()) + "]"; }
    }
    // script: "S id dur" submit, "A t" advance to t, "Q" state, "X" shutdown, "N" shutdownNow
    static String simulate(CoreFactory f, int core, int max, int cap, long keepAlive, Policy p, String script) {
        Sim s = new Sim(f.make(core, max, cap, p), keepAlive);
        for (String op : script.split(";")) {
            String[] q = op.split(" ");
            switch (q[0]) {
                case "S" -> s.submit(new Task(Integer.parseInt(q[1]), Long.parseLong(q[2]), null));
                case "A" -> s.advance(Long.parseLong(q[1]));
                case "Q" -> s.out.add(s.state());
                case "X" -> { s.c.shutdown(); s.wakeAllIdle(); s.out.add("shutdown"); }
                case "N" -> { List<Task> l = s.c.shutdownNow(); s.wakeAllIdle(); StringJoiner j = new StringJoiner(","); l.forEach(t -> j.add("" + t.id)); s.out.add("drained[" + j + "]"); }
                default -> throw new IllegalArgumentException(op);
            }
        }
        s.advance(s.now + 1000); s.out.add(s.state());
        StringJoiner j = new StringJoiner(","); s.started.forEach((id, t) -> j.add(id + "@" + t + s.where.get(id))); s.out.add("ran[" + j + "]");
        return String.join(" ", s.out);
    }

    // ---- the model: a separate tick-by-tick simulation written straight from the rules, with no Core
    static String model(int core, int max, int cap, long keepAlive, Policy p, String script) {
        List<int[]> ws = new ArrayList<>();                                     // {id, busy task id or -1, finish tick, idle deadline (-1 none)}
        ArrayDeque<int[]> q = new ArrayDeque<>();                               // {task id, duration}
        int ids = 0, live = 0; long done = 0, now = 0; String st = "run";
        List<String> out = new ArrayList<>(); TreeMap<Integer, String> ran = new TreeMap<>();
        for (String op : (script + ";A END").split(";")) {
            String[] o = op.split(" ");
            if (o[0].equals("A")) {
                long to = o[1].equals("END") ? now + 1000 : Long.parseLong(o[1]);
                for (long t = now + 1; t <= to; t++) {                          // one tick at a time; workers in id order
                    now = t;
                    for (int i = 0; i < ws.size(); i++) {
                        int[] w = ws.get(i); boolean finished = w[1] >= 0 && w[2] == t, timeout = w[1] < 0 && w[3] == t;
                        if (!finished && !timeout) continue;
                        if (finished) { done++; w[1] = -1; }
                        if (st.equals("stop")) { ws.remove(i--); live--; continue; }
                        if (!q.isEmpty()) { int[] task = q.poll(); w[1] = task[0]; w[2] = (int) (t + task[1]); w[3] = -1; ran.put(task[0], "@" + t + "w" + w[0]); continue; }
                        if (st.equals("shut")) { ws.remove(i--); live--; continue; }
                        if (timeout && live > core) { ws.remove(i--); live--; continue; }
                        w[3] = live > core ? (int) (t + keepAlive) : -1;
                    }
                }
                now = to;
            } else if (o[0].equals("S")) {
                int id = Integer.parseInt(o[1]), dur = Integer.parseInt(o[2]); String res = null; String drop = "";
                for (int attempt = 0; res == null; attempt++) {
                    boolean shut = !st.equals("run"); boolean direct = false;
                    if (!shut && live < core) direct = true;
                    else if (!shut && q.size() < cap) { q.add(new int[]{id, dur}); res = "queued";
                        for (int[] w : ws) if (w[1] < 0) { int[] task = q.poll(); w[1] = task[0]; w[2] = (int) (now + task[1]); w[3] = -1; ran.put(task[0], "@" + now + "w" + w[0]); break; } }
                    else if (!shut && live < max) direct = true;
                    else if (p == Policy.DISCARD_OLDEST && !shut) { int[] h = q.poll(); drop = h == null ? "" : "(drop " + h[0] + ")"; continue; }
                    else res = p == Policy.ABORT ? "rejected" : p == Policy.CALLER_RUNS && !shut ? "caller_runs" : "discarded";
                    if (direct) { ws.add(new int[]{++ids, id, (int) (now + dur), -1}); live++; res = "new_worker"; ran.put(id, "@" + now + "w" + ids); }
                }
                if (res.equals("caller_runs")) ran.put(id, "@" + now + "caller");
                out.add(id + ":" + res + drop);
            } else if (o[0].equals("Q") || o[0].equals("X") || o[0].equals("N")) {
                if (o[0].equals("X")) { if (st.equals("run")) st = "shut"; out.add("shutdown"); }
                if (o[0].equals("N")) { st = "stop"; StringJoiner j = new StringJoiner(","); for (int[] t : q) j.add("" + t[0]); q.clear(); out.add("drained[" + j + "]"); }
                if (!o[0].equals("Q")) for (int i = 0; i < ws.size(); i++) if (ws.get(i)[1] < 0) { ws.remove(i--); live--; }   // idle workers see the new state and leave
                if (o[0].equals("Q")) out.add(stateOf(now, live, ws, q.size(), done, st));
            }
        }
        out.add(stateOf(now, live, ws, q.size(), done, st));
        StringJoiner j = new StringJoiner(","); ran.forEach((id, s) -> j.add(id + s)); out.add("ran[" + j + "]");
        return String.join(" ", out);
    }
    static String stateOf(long now, int live, List<int[]> ws, int q, long done, String st) {
        long idle = ws.stream().filter(w -> w[1] < 0).count();
        String tail = !st.equals("run") && live == 0 ? " terminated" : st.equals("run") ? "" : st.equals("shut") ? " shutdown" : " stop";
        return "t" + now + "[w" + live + " idle" + idle + " q" + q + " done" + done + tail + "]";
    }
    static String randomScript(Random r) {
        List<String> ops = new ArrayList<>(); long t = 0; int id = 0;
        for (int i = 0; i < 30; i++) {
            int x = r.nextInt(100);
            if (x < 55) ops.add("S " + (++id) + " " + (1 + r.nextInt(6)));
            else if (x < 82) { t += r.nextInt(5); ops.add("A " + t); }
            else if (x < 95) ops.add("Q");
            else if (x < 98) ops.add("X");
            else ops.add("N");
        }
        return String.join(";", ops);
    }
    static boolean randomRun(CoreFactory f, long seed) {
        Random r = new Random(seed); int core = 1 + r.nextInt(3), max = core + r.nextInt(3), cap = 1 + r.nextInt(3); long ka = 1 + r.nextInt(5);
        Policy p = Policy.values()[r.nextInt(4)]; String sc = randomScript(r);
        return simulate(f, core, max, cap, ka, p, sc).equals(model(core, max, cap, ka, p, sc));
    }

    // ---- the real pool: the same core under one lock, real threads, a condition to wait for work
    static final class Pool {
        final Core c; final long keepAliveNanos; final ReentrantLock lock = new ReentrantLock();
        final Condition work = lock.newCondition(), finished = lock.newCondition();
        final Set<Thread> threads = ConcurrentHashMap.newKeySet(); final AtomicInteger created = new AtomicInteger(), callerRan = new AtomicInteger(); final LongAdder failures = new LongAdder();
        Pool(CoreFactory f, int core, int max, int cap, long keepAliveMs, Policy p) { c = f.make(core, max, cap, p); keepAliveNanos = TimeUnit.MILLISECONDS.toNanos(keepAliveMs); }
        <T> Future<T> submit(Callable<T> job) { FutureTask<T> ft = new FutureTask<>(job); execute(ft); return ft; }
        void execute(Runnable r) {
            Task t = new Task(0, 0, r); Admission a; Task head = null;
            lock.lock();
            try { a = c.submit(t); if (a == Admission.QUEUED) work.signal(); if (c instanceof ExtraTakesHead e && e.swap != null) { head = e.swap; e.swap = null; } }
            finally { lock.unlock(); }
            switch (a) {
                case NEW_WORKER -> startWorker(head != null ? head : t);
                case CALLER_RUNS -> { callerRan.incrementAndGet(); r.run(); }   // backpressure: the submitter does the work itself
                case REJECTED -> throw new RejectedExecutionException("pool saturated or shut down");
                default -> { }
            }
        }
        void startWorker(Task first) {
            Thread th = new Thread(() -> loop(first), "pool-" + created.incrementAndGet()); threads.add(th); th.start();
        }
        void loop(Task first) {
            Task t = first; boolean timedOut = false;
            try {
                while (true) {
                    boolean ran = t != null;
                    if (ran) {
                        try { t.body.run(); } catch (Throwable e) { failures.increment(); }   // a failing task must not kill the worker
                        t = null;
                    }
                    lock.lock();
                    try {
                        if (ran) c.completed++;
                        Object n = c.next(timedOut); timedOut = false;
                        if (n instanceof Task nt) { t = nt; continue; }
                        if (n == EXIT) { if (c.terminated()) finished.signalAll(); return; }
                        if (c.timedWait()) timedOut = work.awaitNanos(keepAliveNanos) <= 0;   // WAIT: sleep until signalled or keep-alive passes
                        else work.await();
                    } catch (InterruptedException ie) {                         // shutdownNow interrupts: ask again, the core says EXIT
                    } finally { lock.unlock(); }
                }
            } finally { threads.remove(Thread.currentThread()); }
        }
        void shutdown() { lock.lock(); try { c.shutdown(); work.signalAll(); if (c.terminated()) finished.signalAll(); } finally { lock.unlock(); } }
        List<Runnable> shutdownNow() {
            lock.lock();
            try { List<Runnable> l = new ArrayList<>(); for (Task t : c.shutdownNow()) l.add(t.body); work.signalAll(); threads.forEach(Thread::interrupt); if (c.terminated()) finished.signalAll(); return l; }
            finally { lock.unlock(); }
        }
        boolean awaitTermination(long ms) throws InterruptedException {
            long nanos = TimeUnit.MILLISECONDS.toNanos(ms); lock.lock();
            try { while (!c.terminated()) { if (nanos <= 0) return false; nanos = finished.awaitNanos(nanos); } return true; }
            finally { lock.unlock(); }
        }
        int poolSize() { lock.lock(); try { return c.workers; } finally { lock.unlock(); } }
    }

    // ---- tests
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static String sim(CoreFactory f, int core, int max, int cap, long ka, Policy p, String sc) { return simulate(f, core, max, cap, ka, p, sc); }
    static boolean suite(CoreFactory f, boolean verbose) {
        quiet = !verbose; int f0 = failed;
        { String r = sim(f, 2, 4, 2, 5, Policy.ABORT, "S 1 5;A 1;S 2 5;Q");
          check("1 below core a new thread starts even while another is idle: " + r.split(" ran")[0], r.startsWith("1:new_worker 2:new_worker t1[w2 idle0")); }
        { String r = sim(f, 1, 3, 2, 5, Policy.ABORT, "S 1 5;S 2 5;S 3 5;Q");
          check("2 at core, tasks wait in the queue instead of starting threads", r.startsWith("1:new_worker 2:queued 3:queued t0[w1 idle0 q2")); }
        { String r = sim(f, 1, 2, 1, 5, Policy.ABORT, "S 1 5;S 2 5;S 3 5;A 5");
          check("3 with the queue full an extra thread starts and runs the NEW task; the queued one waits: " + r.substring(r.indexOf("ran")), r.startsWith("1:new_worker 2:queued 3:new_worker") && r.contains("2@5w1") && r.contains("3@0w2")); }
        { String a = sim(f, 1, 1, 1, 5, Policy.ABORT, "S 1 5;S 2 5;S 3 5"), cr = sim(f, 1, 1, 1, 5, Policy.CALLER_RUNS, "S 1 5;S 2 5;S 3 5"),
                 d = sim(f, 1, 1, 1, 5, Policy.DISCARD, "S 1 5;S 2 5;S 3 5"), o = sim(f, 1, 1, 1, 5, Policy.DISCARD_OLDEST, "S 1 5;S 2 5;S 3 5");
          check("4 saturated (1 thread, queue of 1): abort rejects, caller-runs runs it in the caller, discard drops it, discard-oldest drops task 2 for task 3",
                a.contains("3:rejected") && cr.contains("3:caller_runs") && cr.contains("3@0caller") && d.contains("3:discarded") && o.contains("3:queued(drop 2)") && o.contains("3@5w1") && !o.contains("2@")); }
        { String r = sim(f, 1, 3, 1, 4, Policy.ABORT, "S 1 2;S 2 2;S 3 2;S 4 2;A 3;Q;A 6;Q;A 50;Q");
          check("5 extra threads retire after keep-alive with no work; the core thread stays: " + r.split(" ran")[0], r.contains("t3[w3 idle2") && r.contains("t6[w1 idle1") && r.contains("t50[w1 idle1")); }
        { String r = sim(f, 1, 1, 3, 5, Policy.ABORT, "S 1 3;S 2 3;S 3 3;X;S 4 3;Q;A 20;Q");
          check("6 shutdown rejects new tasks but runs the queued ones, then terminates", r.contains("4:rejected") && r.contains("t0[w1 idle0 q2 done0 shutdown]") && r.contains("t20[w0 idle0 q0 done3 terminated]")); }
        { String r = sim(f, 1, 1, 3, 5, Policy.ABORT, "S 1 3;S 2 3;S 3 3;S 4 3;N;A 20;Q");
          check("7 shutdownNow hands back the queued tasks in order; the running one finishes; nothing else runs", r.contains("drained[2,3,4]") && r.contains("t20[w0 idle0 q0 done1 terminated]") && r.contains("ran[1@0w1]")); }
        { String r = sim(f, 1, 1, 1, 5, Policy.CALLER_RUNS, "S 1 3;X;S 2 3;A 10;Q");
          check("8 after shutdown, caller-runs discards instead of running in the caller (as the JDK's does)", r.contains("2:discarded") && !r.contains("2@")); }
        if (verbose) try {                                                     // real threads: timing-dependent under a broken core, so only for the real design
          { Pool p = new Pool(f, 4, 4, 2000, 1000, Policy.ABORT); List<Future<Integer>> fs = new ArrayList<>(); AtomicInteger runs = new AtomicInteger();
            for (int i = 0; i < 1000; i++) { int k = i; fs.add(p.submit(() -> { runs.incrementAndGet(); return k * 2; })); }
            long sum = 0; for (Future<Integer> fu : fs) sum += fu.get(5, TimeUnit.SECONDS); p.shutdown(); boolean term = p.awaitTermination(5000);
            check("9 real threads: 1,000 submitted callables each ran once and their futures returned the right values; the pool terminated", runs.get() == 1000 && sum == 999_000 && term && p.created.get() == 4); }
          { Pool p = new Pool(f, 2, 2, 100, 1000, Policy.ABORT); p.execute(() -> { throw new IllegalStateException("boom"); });
            Future<?> bad = p.submit(() -> { throw new IllegalArgumentException("bad input"); }); boolean wrapped = false;
            try { bad.get(5, TimeUnit.SECONDS); } catch (ExecutionException e) { wrapped = e.getCause() instanceof IllegalArgumentException; }
            AtomicInteger later = new AtomicInteger(); for (int i = 0; i < 50; i++) p.execute(later::incrementAndGet);
            p.shutdown(); boolean term = p.awaitTermination(5000);
            check("10 real threads: a throwing task doesn't kill its worker; a callable's exception comes back from Future.get wrapped in ExecutionException", wrapped && later.get() == 50 && term && p.failures.sum() == 1 && p.created.get() == 2); }
          { Pool p = new Pool(f, 1, 2, 2, 1000, Policy.CALLER_RUNS); AtomicInteger runs = new AtomicInteger(); CountDownLatch gate = new CountDownLatch(1);
            for (int i = 0; i < 4; i++) p.execute(() -> { try { gate.await(); } catch (InterruptedException e) { } runs.incrementAndGet(); });
            String who = Thread.currentThread().getName(); String[] ranOn = new String[1]; p.execute(() -> { ranOn[0] = Thread.currentThread().getName(); runs.incrementAndGet(); });
            gate.countDown(); p.shutdown(); boolean term = p.awaitTermination(5000);
            check("11 real threads: when 2 threads and a queue of 2 are full, caller-runs makes the submitting thread run task 5 itself", who.equals(ranOn[0]) && runs.get() == 5 && p.callerRan.get() == 1 && term); }
        } catch (Exception e) { check("9-11 real-thread tests threw " + e, false); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("12 2,000 random scripts (core 1-3, max up to core+2, queue 1-3, keep-alive 1-5, all four policies, shutdown and shutdownNow) match the model", ok); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo (virtual time): core 1, max 2, queue 2, keep-alive 3, abort policy; tasks take the given time");
        System.out.println("  " + simulate(REAL, 1, 2, 2, 3, Policy.ABORT, "S 1 4;S 2 2;S 3 2;S 4 2;S 5 2;Q;A 2;Q;A 4;Q;A 9;Q").replace(" t", "\n  t").replace(" ran", "\n  ran"));
        System.out.println("tests on the real design:");
        boolean ok = suite(REAL, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed by the 9 virtual-time tests, 1-8 and 12):");
        Map<String, CoreFactory> muts = new LinkedHashMap<>();
        muts.put("QueueBeforeCore", QueueBeforeCore::new); muts.put("ExtraBeforeQueue", ExtraBeforeQueue::new); muts.put("ExtraTakesHead", ExtraTakesHead::new);
        muts.put("CoreTimesOut", CoreTimesOut::new); muts.put("ShutdownDropsQueue", ShutdownDropsQueue::new); muts.put("DiscardNewest", DiscardNewest::new);
        muts.put("CallerRunsAfterShutdown", CallerRunsAfterShutdown::new); muts.put("LeakWorkerCount", LeakWorkerCount::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException e3) { bad++; } }
            alone.append(String.format("  %-24s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(REAL, sd)) realBad++;
        System.out.println("  real design              fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo (virtual time): core 1, max 2, queue 2, keep-alive 3, abort policy; tasks take the given time
  1:new_worker 2:queued 3:queued 4:new_worker 5:rejected
  t0[w2 idle0 q2 done0]
  t2[w2 idle0 q1 done1]
  t4[w2 idle1 q0 done3]
  t9[w1 idle1 q0 done4]
  t1009[w1 idle1 q0 done4]
  ran[1@0w1,2@2w2,3@4w1,4@0w2]
tests on the real design:
  PASS 1 below core a new thread starts even while another is idle: 1:new_worker 2:new_worker t1[w2 idle0 q0 done0] t1001[w2 idle2 q0 done2]
  PASS 2 at core, tasks wait in the queue instead of starting threads
  PASS 3 with the queue full an extra thread starts and runs the NEW task; the queued one waits: ran[1@0w1,2@5w1,3@0w2]
  PASS 4 saturated (1 thread, queue of 1): abort rejects, caller-runs runs it in the caller, discard drops it, discard-oldest drops task 2 for task 3
  PASS 5 extra threads retire after keep-alive with no work; the core thread stays: 1:new_worker 2:queued 3:new_worker 4:new_worker t3[w3 idle2 q0 done3] t6[w1 idle1 q0 done4] t50[w1 idle1 q0 done4] t1050[w1 idle1 q0 done4]
  PASS 6 shutdown rejects new tasks but runs the queued ones, then terminates
  PASS 7 shutdownNow hands back the queued tasks in order; the running one finishes; nothing else runs
  PASS 8 after shutdown, caller-runs discards instead of running in the caller (as the JDK's does)
  PASS 9 real threads: 1,000 submitted callables each ran once and their futures returned the right values; the pool terminated
  PASS 10 real threads: a throwing task doesn't kill its worker; a callable's exception comes back from Future.get wrapped in ExecutionException
  PASS 11 real threads: when 2 threads and a queue of 2 are full, caller-runs makes the submitting thread run task 5 itself
  PASS 12 2,000 random scripts (core 1-3, max up to core+2, queue 1-3, keep-alive 1-5, all four policies, shutdown and shutdownNow) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed by the 9 virtual-time tests, 1-8 and 12):
  QueueBeforeCore: killed (2 failing tests)
  ExtraBeforeQueue: killed (3 failing tests)
  ExtraTakesHead: killed (2 failing tests)
  CoreTimesOut: killed (2 failing tests)
  ShutdownDropsQueue: killed (2 failing tests)
  DiscardNewest: killed (2 failing tests)
  CallerRunsAfterShutdown: killed (2 failing tests)
  LeakWorkerCount: killed (4 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  QueueBeforeCore          fails 1,119 of 2,000 random runs
  ExtraBeforeQueue         fails 1,017 of 2,000 random runs
  ExtraTakesHead           fails 744 of 2,000 random runs
  CoreTimesOut             fails 680 of 2,000 random runs
  ShutdownDropsQueue       fails 444 of 2,000 random runs
  DiscardNewest            fails 237 of 2,000 random runs
  CallerRunsAfterShutdown  fails 381 of 2,000 random runs
  LeakWorkerCount          fails 1,665 of 2,000 random runs
  real design              fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK tools the pool stands on, and what they do under the hood.
>
> **Picture:** the kitchen's equipment, opened up.

- **`ReentrantLock` and `Condition`:** `work.await()` releases the lock and parks the thread until `signal`; `awaitNanos(n)` returns the time left (≤ 0 means it timed out). Waiting threads can wake spuriously, which is why the worker always asks the core again rather than assuming it has a task.
- **`signal` vs `signalAll`:** a new queued task needs one worker (`signal`); shutdown must wake every idle worker so each can see the new state and exit (`signalAll`).
- **`Thread.interrupt()`:** sets a flag and wakes a thread blocked in `await`, `sleep` or `join` with `InterruptedException`. `shutdownNow` interrupts; the worker catches it, asks the core, and is told to exit. A running task that ignores interrupts keeps running.
- **`FutureTask`:** wraps a `Callable`; `run()` stores the result or the exception; `get()` blocks until then and throws `ExecutionException` with the cause.
- **`ThreadPoolExecutor`'s real implementation**, as I know it: one `AtomicInteger ctl` holds the run state in its top 3 bits and the worker count in the rest, so admission can CAS the count without a lock; workers live in a `HashSet` under a `mainLock`; the queue is any `BlockingQueue` (`LinkedBlockingQueue`, `ArrayBlockingQueue`, `SynchronousQueue`), and idle workers block in its `take`/`poll(keepAlive)`.
- **`Executors.newFixedThreadPool(n)`** is core = max = n with an **unbounded** `LinkedBlockingQueue`: it never rejects, so a slow consumer fills the heap. **`newCachedThreadPool`** is core 0, max unlimited, with a `SynchronousQueue` (no storage): every task without an idle thread starts a new one.

## 9. Dry run of the demo and two tests
> **In one line:** follow the demo's 5 tasks tick by tick, then two tests.
>
> **Picture:** walking through the training kitchen with a stopwatch.

Demo: core 1, max 2, queue 2, keep-alive 3; task 1 takes 4 ticks, the others 2.

| Time | Event | Workers | Queue |
|---|---|---|---|
| 0 | task 1: below core → new worker w1 | w1 runs 1 | – |
| 0 | tasks 2, 3: at core, room in queue → queued | w1 | 2, 3 |
| 0 | task 4: queue full, below max → extra worker w2 runs **task 4** | w1, w2 | 2, 3 |
| 0 | task 5: 2 threads, full queue → rejected (abort) | | |
| 2 | w2 finishes 4, takes 2 | w1: 1, w2: 2 | 3 |
| 4 | w1 finishes 1, takes 3; w2 finishes 2, waits with deadline 7 (workers 2 > core 1) | w1: 3, w2 idle | – |
| 6 | w1 finishes 3, waits with deadline 9 | both idle | – |
| 7 | w2 times out: workers 2 > core → retires | w1 idle | – |
| 9 | w1 times out: workers 1 = core → keeps waiting, untimed | w1 idle | – |

Task 4 ran at time 0, before tasks 2 and 3 that came earlier: under overload the JDK's order is not FIFO. And w1, not a "core thread" by name, is the one that stayed: it simply timed out when it was the last one.

- **Test 4** fills 1 thread and a queue of 1 and submits a third task under each policy: abort rejects it, caller-runs runs it on the submitting thread (`3@0caller`), discard drops it, and discard-oldest drops task 2 from the queue and queues task 3, which then runs at time 5.
- **Test 7** queues 3 tasks behind a running one and calls `shutdownNow`: it returns `[2,3,4]` in queue order; task 1 finishes, nothing else runs, and the pool terminates.

## 10. Concurrency: three pools under four submitters
> **In one line:** race this lesson's pool, the JDK's `ThreadPoolExecutor` and a broken pool that decides and grows in two separate steps.
>
> **Picture:** three kitchens on the same busy night, counting how many cooks are ever at the stoves at once.

The broken pool checks "should I start a thread?" under the lock, releases it, and then counts the new thread under a second lock. Between the two, another submitter can make the same decision. Ranges over 7 runs:

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class PoolRace {                                                         // 4 submitters in bursts; core 2, max 4, queue 4, keep-alive 1 ms, caller-runs
    static final int SUBMITTERS = 4, BURSTS = 200, PER_BURST = 100, CORE = 2, MAX = 4, CAP = 4;

    static final class BrokenPool {                                             // check-then-act split over two lock acquisitions
        final ThreadPool.Pool p;
        BrokenPool() { p = new ThreadPool.Pool(ThreadPool.REAL, CORE, MAX, CAP, 1, ThreadPool.Policy.CALLER_RUNS); }
        void execute(Runnable r) {
            boolean grow;
            p.lock.lock();
            try { grow = p.c.state == ThreadPool.State.RUNNING && (p.c.workers < CORE || (p.c.queue.size() >= CAP && p.c.workers < MAX)); }
            finally { p.lock.unlock(); }
            if (grow) {                                                         // another submitter may have grown the pool in between
                Thread.yield();                                                 // widens the gap so the race shows up in seconds, not hours
                p.lock.lock(); try { p.c.newWorker(); } finally { p.lock.unlock(); }
                p.startWorker(new ThreadPool.Task(0, 0, r)); return;
            }
            p.execute(r);
        }
    }

    interface Exec { void execute(Runnable r); }

    record Result(long ran, long expected, int maxBusy, int largest, int threads, double perSec) {}

    static Result race(Exec ex, Runnable shutdown, java.util.function.IntSupplier peak, java.util.function.IntSupplier threads) throws Exception {
        LongAdder ran = new LongAdder(); AtomicInteger busy = new AtomicInteger(), maxBusy = new AtomicInteger();
        Set<Thread> submitters = ConcurrentHashMap.newKeySet();
        Runnable task = () -> {                                                 // ~10 us of work; count how many POOL threads run tasks at once
            boolean pool = !submitters.contains(Thread.currentThread());       // caller-runs work on a submitter doesn't count
            if (pool) maxBusy.accumulateAndGet(busy.incrementAndGet(), Math::max);
            long until = System.nanoTime() + 10_000; while (System.nanoTime() < until) Thread.onSpinWait();
            if (pool) busy.decrementAndGet();
            ran.increment();
        };
        CyclicBarrier start = new CyclicBarrier(SUBMITTERS + 1); List<Thread> subs = new ArrayList<>();
        for (int s = 0; s < SUBMITTERS; s++) { Thread t = new Thread(() -> {
            try { start.await(); for (int b = 0; b < BURSTS; b++) { for (int i = 0; i < PER_BURST; i++) ex.execute(task); if (b % 5 == 4) Thread.sleep(2); } }   // pauses let extra threads time out
            catch (Exception e) { throw new RuntimeException(e); } }); subs.add(t); submitters.add(t); t.start(); }
        start.await(); long t0 = System.nanoTime();
        for (Thread t : subs) t.join();
        shutdown.run();
        long expected = (long) SUBMITTERS * BURSTS * PER_BURST; long deadline = System.currentTimeMillis() + 10_000;
        while (ran.sum() < expected && System.currentTimeMillis() < deadline) Thread.sleep(1);
        return new Result(ran.sum(), expected, maxBusy.get(), peak.getAsInt(), threads.getAsInt(), expected / ((System.nanoTime() - t0) / 1e9));
    }

    static void report(String name, List<Result> rs) {
        long lost = rs.stream().mapToLong(r -> r.expected() - r.ran()).sum(); long over = rs.stream().filter(r -> r.maxBusy() > MAX).count();
        System.out.printf("%-36s tasks lost %d  rounds with more than %d running at once %d of %d (worst %d)  reported largest pool up to %d  threads created %d-%d  %,.0f-%,.0f tasks/s%n",
            name, lost, MAX, over, rs.size(), rs.stream().mapToInt(Result::maxBusy).max().getAsInt(), rs.stream().mapToInt(Result::largest).max().getAsInt(),
            rs.stream().mapToInt(Result::threads).min().getAsInt(), rs.stream().mapToInt(Result::threads).max().getAsInt(),
            rs.stream().mapToDouble(Result::perSec).min().getAsDouble(), rs.stream().mapToDouble(Result::perSec).max().getAsDouble());
    }

    public static void main(String[] args) throws Exception {
        int rounds = 10;
        System.out.println(SUBMITTERS + " submitters x " + BURSTS + " bursts x " + PER_BURST + " tasks of about 10 us; core " + CORE + ", max " + MAX + ", queue " + CAP + ", keep-alive 1 ms, caller-runs when full; " + rounds + " rounds each, designs interleaved");
        List<Result> mine = new ArrayList<>(), jdk = new ArrayList<>(), broken = new ArrayList<>();
        for (int round = 0; round < rounds; round++) {
            ThreadPool.Pool p = new ThreadPool.Pool(ThreadPool.REAL, CORE, MAX, CAP, 1, ThreadPool.Policy.CALLER_RUNS);
            mine.add(race(p::execute, p::shutdown, () -> p.c.peak, p.created::get));
            AtomicInteger jdkThreads = new AtomicInteger();
            ThreadPoolExecutor j = new ThreadPoolExecutor(CORE, MAX, 1, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(CAP), r -> { jdkThreads.incrementAndGet(); return new Thread(r); }, new ThreadPoolExecutor.CallerRunsPolicy());
            jdk.add(race(j::execute, j::shutdown, j::getLargestPoolSize, jdkThreads::get));
            BrokenPool b = new BrokenPool();
            broken.add(race(b::execute, b.p::shutdown, () -> b.p.c.peak, b.p.created::get));
        }
        report("this lesson's pool", mine); report("JDK ThreadPoolExecutor", jdk); report("broken: decide and grow in two steps", broken);
    }
}
```

Real output (JDK 21):

```text
4 submitters x 200 bursts x 100 tasks of about 10 us; core 2, max 4, queue 4, keep-alive 1 ms, caller-runs when full; 10 rounds each, designs interleaved
this lesson's pool                   tasks lost 0  rounds with more than 4 running at once 0 of 10 (worst 4)  reported largest pool up to 4  threads created 8-23  318,156-444,240 tasks/s
JDK ThreadPoolExecutor               tasks lost 0  rounds with more than 4 running at once 0 of 10 (worst 4)  reported largest pool up to 4  threads created 6-30  365,914-466,591 tasks/s
broken: decide and grow in two steps tasks lost 0  rounds with more than 4 running at once 3 of 10 (worst 5)  reported largest pool up to 5  threads created 9-41  345,661-420,290 tasks/s
```

| Design | Tasks lost | Rounds with more than 4 running at once | Threads created per round | Tasks/s |
|---|---|---|---|---|
| this lesson's pool | 0 | 0 of 10 in every run | 4–60 | 302,039–457,240 |
| JDK `ThreadPoolExecutor` | 0 | 0 of 10 in every run | 5–58 | 337,543–502,536 |
| broken: decide and grow in two steps | 0 | 2–7 of 10 (worst 5) | 6–65 | 312,625–467,143 |

- **The check and the action must be one atomic step:** the broken pool went over its maximum in 2–7 of 10 rounds in every run. Most likely two submitters both saw "queue full, 3 workers, below max 4" and both started a thread, so 5 ran at once (the program counts the result, not the interleaving). Here it costs one extra thread; with a database connection per thread it breaks a connection limit. This lesson's pool decides and counts inside one `lock` section; the JDK uses a CAS on its `ctl` counter, retrying if another thread changed it first, as I know it.
- **Counters can mislead:** the JDK's `getLargestPoolSize()` reported 5 in 1 of 7 runs, although its pool threads never ran more than 4 tasks at once (the retiring-worker overlap described above). Measure the property you care about.
- **Keep-alive churns threads:** with a 1 ms keep-alive and pauses every 5 bursts, the pools created up to 65 threads in a round, where 4 would do. Thread creation costs tens of microseconds, as I know it; a keep-alive of seconds or minutes is normal, and 1 ms is only to provoke the race.
- **Throughput was similar for all three** (302,039–502,536 tasks/s): with 10 µs tasks the work dominates, not the pool. I don't rank them on this; the ranges overlap.

## 11. Extensibility: likely follow-ups
> **In one line:** what the interviewer adds next, and where it goes.
>
> **Picture:** new dishes for the same kitchen.

- **Priorities:** a `PriorityBlockingQueue`-like queue in the core; beware starvation (age the priority) and that it's unbounded in the JDK.
- **Scheduled tasks** ("run in 5 s", "every minute"): a delay queue ordered by due time, as `ScheduledThreadPoolExecutor` does; workers wait until the head is due ([Day 26](day-26-job-scheduler.md)).
- **Growing before queueing** (better for I/O-bound work): a queue whose `offer` refuses while threads can still be added; Tomcat's executor does this, as I know it. In this design it's the `ExtraBeforeQueue` mutant, which shows it's a real policy choice, not just a bug.
- **Per-tenant fairness:** a queue per tenant, round-robin in `next`.
- **Metrics:** queue depth, active count, rejected count, task wait time (submit to start) and run time.
- **Virtual threads (JDK 21):** `Executors.newVirtualThreadPerTaskExecutor()` gives one cheap thread per task; pools then exist to limit **concurrency** (a semaphore around a database), not to save threads ([backend Day 26](../backend/day-26-performance-pools-virtual-threads.md)).

## 12. Common mistakes
> **In one line:** the bugs that show up in production pools.
>
> **Picture:** kitchen accidents.

- **An unbounded queue with core < max:** the pool never grows past core, and memory grows instead (`newFixedThreadPool` under a slow consumer).
- **A check-then-act on the worker count across two lock sections:** more than max threads (5 of 4 here).
- **Expecting FIFO under overload:** the extra thread runs the newest task first.
- **Swallowing exceptions silently:** `execute` with a throwing task and no handler loses the error; log it, or use `submit` and check the future.
- **Ignoring the future of `submit`:** the exception sits in the future forever, unseen.
- **Never shutting down:** non-daemon workers keep the JVM alive.
- **Calling `shutdownNow` and assuming tasks stopped:** only tasks that respond to interrupts stop.
- **Tasks that wait on other tasks in the same bounded pool:** all threads wait, nothing runs: a deadlock.
- **Caller-runs on a thread that must not block** (an event loop): the caller does the work and stalls everything behind it.

## 13. Every-corner checklist
> **In one line:** what to cover in the interview.
>
> **Picture:** the kitchen's opening checklist.

- [ ] Admission order and its consequences (unbounded queue, non-FIFO overload).
- [ ] All four rejection policies, and what each does after shutdown.
- [ ] Worker loop: take, run, catch, wait (timed above core), exit on stop/shutdown/keep-alive.
- [ ] One atomic decision-and-count; never more than max.
- [ ] Futures carry exceptions; `execute` exceptions handled.
- [ ] Shutdown vs shutdownNow vs awaitTermination; interrupts.
- [ ] Tests in virtual time for the rules; real threads with latches for the plumbing.
- [ ] Sizing: CPU-bound ≈ cores; I/O-bound larger or virtual threads with a concurrency limit.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **What happens when you submit a task?** Below core: a new thread runs it. Else it's queued if there's room. Else, below max, a new thread runs it. Else the rejection policy applies.
2. **Why didn't my pool grow past core?** The queue never filled: with an unbounded queue, max is never reached.
3. **What do the rejection policies do?** Abort throws `RejectedExecutionException`; caller-runs runs the task on the submitting thread (backpressure); discard drops it; discard-oldest drops the oldest queued task and retries.
4. **Is task order FIFO?** Mostly; under overload the newest task can get a new thread before older queued tasks (task 4 before 2 and 3 in the demo).
5. **How does an idle thread wait?** Blocked on a condition (or the queue's `take`/`poll`), using no CPU; extra threads use a timed wait and retire on time-out.
6. **How do you make admission thread-safe?** Make "check the count and increment it" one atomic step: one lock, or a CAS loop on a counter. Two steps let two threads both grow the pool (5 of 4 here).
7. **What happens to an exception in a task?** With `execute` it reaches the worker (log it; the JDK replaces the dead worker); with `submit` it's stored in the future and rethrown by `get` as `ExecutionException`.
8. **`shutdown` vs `shutdownNow`?** `shutdown` stops new work and finishes the queue; `shutdownNow` also returns the queued tasks and interrupts running ones.
9. **How do you size a pool?** CPU-bound: about the number of cores. I/O-bound: cores × (1 + wait/compute), or virtual threads with a semaphore for the scarce resource. Measure.
10. **Why are `Executors.newFixedThreadPool` and `newCachedThreadPool` risky?** The first queues without limit (memory); the second creates threads without limit (threads, memory). Build a `ThreadPoolExecutor` with explicit bounds.
11. **How did you test it?** The decisions are a pure core, run in virtual time: 8 exact tests plus 2,000 random scripts against an independent tick-by-tick model; 3 real-thread tests with latches; 8 planted bugs all caught.
12. **Can a pool deadlock?** Yes, if tasks wait for other tasks in the same bounded pool; use separate pools or non-blocking composition.

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Memory grows during traffic spikes, and thread dumps show only 8 pool threads."** `newFixedThreadPool(8)` with an unbounded queue; bound the queue and choose a rejection policy (caller-runs for backpressure, or abort with a retry upstream).
2. **"We set max to 200, but the pool never goes above 20."** Core 20 with an unbounded queue; use a bounded queue, or grow-before-queue for I/O-bound work.
3. **"Errors in our async jobs disappear."** Tasks submitted with `submit` and futures never read; check the futures, or wrap tasks to log failures.
4. **"Shutdown hangs on deploy."** A task ignores interrupts (a blocking socket read without a timeout); add timeouts, and `awaitTermination` then `shutdownNow` with a limit.
5. **"After moving a call into a pool task, the service deadlocked under load."** The task waits for another task in the same pool; with all threads waiting, none runs. Separate the pools or compose with `CompletableFuture`.
6. **"Our database allows 50 connections and the pool sometimes opens 51."** A check-then-act on a count across two lock sections, like the broken pool here; make the check and the increment one atomic step.

## 16. Quick revision
- Order: core → queue → extra → reject.
- Unbounded queue = never grows past core.
- Extra thread runs the new task: not FIFO under overload.
- Policies: abort, caller-runs (backpressure), discard, discard-oldest; after shutdown caller-runs and discard-oldest discard.
- Worker: take → run → catch → wait (timed above core) → exit on stop, shutdown or keep-alive.
- Check-and-count atomically: 5 of 4 otherwise.
- `submit` hides exceptions in the future.
- Test rules in virtual time; plumbing with latches.

**Practice:** [Day 54 practice problems](day-54-practice-problems.md): 6 change requests with model answers and 6 Java problems checked against independent Python versions.
