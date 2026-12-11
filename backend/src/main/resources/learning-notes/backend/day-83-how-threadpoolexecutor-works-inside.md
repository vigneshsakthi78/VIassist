# Backend Day 83: How ThreadPoolExecutor Works Inside (the class behind almost every Java thread pool: one `int` that holds both the pool's state and its number of workers, an `execute` that starts a core thread, then queues, then starts an extra thread, then rejects, in that order, workers that loop taking tasks from the queue, and a shutdown that drains or abandons the queue; a model of those rules agreed with the real pool in 1,000 random runs, a pool with core size 0 and an unbounded queue ran everything on one thread, and with a full queue the 13th task started before the 3rd)

**Goal:**
- Know what happens inside `execute(task)`, step by step, and why a pool configured with "core 2, max 4" usually has 2 threads.
- Read the pool's private `ctl` word and decode it: the run state in the top 3 bits, the worker count in the other 29.
- Check a model of `execute` and of the workers against the real pool after every step, with tasks that wait until released so every state can be checked.
- Show the surprises: the pool grows only when the queue is full, a later task can start before earlier queued ones, core 0 with an unbounded queue means one thread, an exception kills a worker under `execute` but not under `submit`, `keepAlive` and `allowCoreThreadTimeOut`, the four rejection policies, and `shutdown` against `shutdownNow`.
- Time what handing a tiny task to a pool costs, against running it directly, a `ForkJoinPool`, a virtual thread and a new thread.
- Ready for: "How does ThreadPoolExecutor work?", "What happens when you submit a task?", "Why doesn't my pool grow to max?", "Which queue and which rejection policy?", "What's the difference between shutdown and shutdownNow?", "Where did my task's exception go?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED TPLab.java` on JDK 21 (about 18 s). The flag lets the program read the private `ctl` field; without it, it stops with an `IllegalStateException`. The timed part: `java TPBench.java` (about 3 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `TPLab` printed the same output on 6 runs (md5 `620fd905`), and the pasted output is a 7th. One of the 6 ran while a benchmark was using the CPUs, and its output was the same.
- **How a threaded program gives the same output every time:** every task in the model check is a "gate": it records that it is running and then waits on its own latch until the program releases it. After each step the program waits until the set of running tasks is the one the model predicts and every pool thread is parked (waiting in a gate or waiting for work), twice in a row 1 ms apart, for up to 3 s. Nothing depends on how long a thread takes, only on where it ends up.
- **The model** is my reading of the rules, written separately:
  - **`execute(task)`:** if fewer than core workers, start a worker with the task; else offer the task to the queue (with an idle worker waiting, it gets the task at once; a `SynchronousQueue` accepts only then); if the queue took it and there are no workers at all, start one with no task of its own; else, if fewer than max workers, start a worker with the task; else reject.
  - **A worker that finishes a task** takes the head of the queue, or waits for work.
  - **Checked after every step:** whether the task was rejected, which tasks are running, the queue's contents in order, the worker count in `ctl` and `getPoolSize()`, `getLargestPoolSize()` and `getCompletedTaskCount()`. At the end of each run: `shutdown()` and releasing every task lets every accepted task finish, and the pool ends `TERMINATED` with 0 workers.
  - **1,000 random runs:** core 0 to 3, max from max(core, 1) to 2 more than that, a `SynchronousQueue`, an `ArrayBlockingQueue` of 1 to 3 or an unbounded `LinkedBlockingQueue`, and up to 25 steps of submitting a task (65%) or releasing a running one: 13,017 steps, 9,092 tasks offered, 1,799 rejected.
- **A check of the checks:** three broken models ran beside the real one on the same steps:
  | Broken model | Runs that disagreed (of 1,000) |
  |---|---|
  | Offers to the queue before starting core threads | 368 |
  | Grows to max before queueing (the common belief) | 503 |
  | A new extra worker takes the head of the queue and queues its own task | 135 |
- `TPBench` times each case twice untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted).
- What I say about the JDK source and the reasons behind design choices is as I know it; the programs show only what their outputs show. I couldn't read the JDK source on this box (its `src.zip` link is broken), so the model was written from my reading of it and then checked against the running class.
- It builds on backend [Day 26](day-26-performance-pools-virtual-threads.md) (pools and virtual threads, from the outside), [Day 59](day-59-backpressure-and-bounded-queues.md) (bounded queues), [Day 60](day-60-graceful-shutdown-and-jvm-lifecycle.md) (shutdown), [Day 67](day-67-parallel-streams-and-fork-join.md) (`ForkJoinPool`) and [Day 82](day-82-how-arrayblockingqueue-linkedblockingqueue-synchronousqueue-work-inside.md) (the queues a pool uses).

---

## 1. Simple explanation
> **In one line:** a thread pool is a set of worker threads that loop taking tasks from a queue; `ThreadPoolExecutor` decides when to start a worker, when to queue, and when to say no.
>
> **Picture:** a print shop with a few permanent staff (core threads), a tray for waiting jobs (the queue), temps who are called in only when the tray is full (threads up to max), and a sign on the door that says "come back later" when even the temps are busy (rejection). Temps go home after standing idle for a while (keepAlive).

- **Core threads** are started one per task until there are `corePoolSize` of them, even if some are idle.
- **Then tasks queue.** Only when the queue refuses a task (it is full, or it is a `SynchronousQueue` with nobody waiting) does the pool start a thread beyond core, up to `maximumPoolSize`.
- **Then it rejects,** by calling the `RejectedExecutionHandler` (by default `AbortPolicy`, which throws `RejectedExecutionException`).
- **Workers** run their first task, then loop on the queue: `take()` while they count as core, `poll(keepAlive)` otherwise; a worker that times out with nothing to do exits.
- **Shutdown:** `shutdown()` stops accepting tasks and lets the queue drain; `shutdownNow()` also interrupts running tasks and returns the queued ones.

## 2. Key definitions
> **In one line:** ctl, run state, worker, core and max, keepAlive, rejection, the recheck.
>
> **Picture:** the labels on the print shop's whiteboard.

- **`ctl`:** an `AtomicInteger` holding the run state in its top 3 bits and the worker count in the low 29, so both change together in one compare-and-set.
- **Run states:** `RUNNING` (−1 << 29, 0xe0000000), `SHUTDOWN` (0), `STOP` (1 << 29), `TIDYING` (2 << 29), `TERMINATED` (3 << 29). They only move forward, and comparing the numbers compares the states, because `RUNNING` is negative.
- **Worker:** a private class holding a thread, its first task and a count of completed tasks; it is also a small lock, held while it runs a task, so `shutdown` can tell idle workers (which it interrupts) from busy ones (which it leaves alone).
- **`corePoolSize` / `maximumPoolSize`:** the number of workers kept even when idle, and the most there can ever be. The worker count can't exceed 2^29 − 1 = 536,870,911, whatever max says.
- **`keepAliveTime`:** how long a worker beyond core waits for work before it exits; with `allowCoreThreadTimeOut(true)`, core workers too.
- **Rejection:** `execute` refuses a task when the pool is shut down, or when the queue is full and the pool is at max.
- **The recheck:** after queueing a task, `execute` looks again: if the pool was shut down meanwhile it removes and rejects the task, and if there are no workers at all it starts one, so a queued task is never left with nobody to run it.

## 3. The program: a model of execute() checked against the real pool, and eight experiments
> **In one line:** check the rules after every step of 1,000 random runs, then show each surprise on its own.
>
> **Picture:** an inspector who sends in jobs one by one, lets them finish when she chooses, and checks who is working on what after each move.

```java
import java.lang.reflect.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.function.*;

public class TPLab {                                                             // ThreadPoolExecutor inside: a model of execute() checked against the real pool, and its lifecycle in the ctl word
    static int ctl(ThreadPoolExecutor p) {
        try { Field f = ThreadPoolExecutor.class.getDeclaredField("ctl"); f.setAccessible(true); return ((AtomicInteger) f.get(p)).get(); }
        catch (InaccessibleObjectException | ReflectiveOperationException e) { throw new IllegalStateException("run with --add-opens java.base/java.util.concurrent=ALL-UNNAMED", e); }
    }
    static final int COUNT_BITS = Integer.SIZE - 3, COUNT_MASK = (1 << COUNT_BITS) - 1;   // run state in the top 3 bits, worker count in the low 29
    static String state(int c) { return switch (c & ~COUNT_MASK) { case -1 << COUNT_BITS -> "RUNNING"; case 0 -> "SHUTDOWN"; case 1 << COUNT_BITS -> "STOP"; case 2 << COUNT_BITS -> "TIDYING"; case 3 << COUNT_BITS -> "TERMINATED"; default -> "?"; }; }
    static String decode(ThreadPoolExecutor p) { int c = ctl(p); return String.format("ctl 0x%08x = %s, %d workers", c, state(c), c & COUNT_MASK); }

    static final class Factory implements ThreadFactory {                        // names threads w1, w2, ... and remembers them
        final List<Thread> threads = new CopyOnWriteArrayList<>(); final AtomicInteger n = new AtomicInteger(), uncaught = new AtomicInteger();
        public Thread newThread(Runnable r) { Thread t = new Thread(r, "w" + n.incrementAndGet()); t.setDaemon(true); t.setUncaughtExceptionHandler((th, e) -> uncaught.incrementAndGet()); threads.add(t); return t; }
    }
    static class Gate implements Runnable {                                // a task that marks itself running and waits until released
        final int id; final Set<Integer> running; final CountDownLatch go = new CountDownLatch(1); volatile String thread; volatile boolean interrupted;
        Gate(int id, Set<Integer> running) { this.id = id; this.running = running; }
        public void run() { thread = Thread.currentThread().getName(); running.add(id); try { go.await(); } catch (InterruptedException e) { interrupted = true; } finally { running.remove(id); } }
        public String toString() { return "t" + id; }
    }
    static boolean waitFor(BooleanSupplier ok, long ms) {
        long end = System.nanoTime() + ms * 1_000_000;
        while (System.nanoTime() < end) { if (ok.getAsBoolean()) return true; try { Thread.sleep(0, 200_000); } catch (InterruptedException e) { throw new RuntimeException(e); } }
        return ok.getAsBoolean();
    }
    static boolean parked(Factory f) { for (Thread t : f.threads) { Thread.State s = t.getState(); if (s != Thread.State.WAITING && s != Thread.State.TIMED_WAITING && s != Thread.State.TERMINATED) return false; } return true; }
    static boolean settle(Factory f, Set<Integer> running, Set<Integer> want) {   // every pool thread parked (in a gate or waiting for work), twice in a row, and the right tasks running
        return waitFor(() -> running.equals(want) && parked(f) && pause() && running.equals(want) && parked(f), 3_000);
    }
    static boolean pause() { try { Thread.sleep(1); } catch (InterruptedException e) { throw new RuntimeException(e); } return true; }
    static List<Integer> ids(BlockingQueue<Runnable> q) { List<Integer> l = new ArrayList<>(); for (Runnable r : q) l.add(((Gate) r).id); return l; }

    // the model: execute() as I read it, plus "a worker that finishes takes the head of the queue"
    static final class Model {
        final int core, max, cap; final String broken; int workers, largest; long completed; boolean diverged, lastRej;   // cap: -1 unbounded, 0 SynchronousQueue
        final Deque<Integer> queue = new ArrayDeque<>(); final Set<Integer> running = new TreeSet<>();
        Model(int core, int max, int cap, String broken) { this.core = core; this.max = max; this.cap = cap; this.broken = broken; }
        void start(int id) { workers++; largest = Math.max(largest, workers); running.add(id); }
        boolean offer(int id) {                                                  // an idle worker waiting in take() gets the task at once
            boolean idle = workers > running.size();
            if (cap == 0) { if (!idle) return false; running.add(id); return true; }
            if (cap > 0 && queue.size() >= cap) return false;
            if (idle) running.add(id); else queue.add(id); return true;
        }
        boolean execute(int id) {                                                // false = rejected
            if (broken.equals("max first")) { if (workers < max) { start(id); return true; } return offer(id); }
            if (!broken.equals("queue first") && workers < core) { start(id); return true; }
            if (offer(id)) { if (workers == 0) { workers++; largest = Math.max(largest, workers); running.add(queue.poll()); } return true; }   // the recheck: a queued task with no worker gets one
            if (workers < max) {
                if (broken.equals("new takes head") && !queue.isEmpty()) { workers++; largest = Math.max(largest, workers); running.add(queue.poll()); queue.add(id); return true; }
                start(id); return true;
            }
            return false;
        }
        void release(int id) { running.remove(id); completed++; if (!queue.isEmpty()) running.add(queue.poll()); }
        String diff(ThreadPoolExecutor p, Set<Integer> real, boolean rejected, boolean modelRejected) {
            if (rejected != modelRejected) return "rejected " + rejected + ", model " + modelRejected;
            if (!real.equals(running)) return "running " + new TreeSet<>(real) + ", model " + running;
            if (!ids(p.getQueue()).equals(new ArrayList<>(queue))) return "queue " + ids(p.getQueue()) + ", model " + queue;
            int c = ctl(p) & COUNT_MASK;
            if (c != workers || p.getPoolSize() != workers) return "workers " + c + "/" + p.getPoolSize() + ", model " + workers;
            if (p.getLargestPoolSize() != largest || p.getCompletedTaskCount() != completed) return "largest " + p.getLargestPoolSize() + ", completed " + p.getCompletedTaskCount() + ", model " + largest + ", " + completed;
            return null;
        }
    }
    static final int RUNS = 1_000;
    static final String[] BROKEN = { "queue first", "max first", "new takes head" };
    static int[] stats = new int[4];                                             // runs, steps, rejections, tasks
    static String randomRun(long seed, Map<String, Integer> brokenBad) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        int core = r.nextInt(4), max = Math.max(1, core) + r.nextInt(3), kind = r.nextInt(3), cap = kind == 0 ? 0 : kind == 1 ? 1 + r.nextInt(3) : -1;
        BlockingQueue<Runnable> q = cap == 0 ? new SynchronousQueue<>() : cap > 0 ? new ArrayBlockingQueue<>(cap) : new LinkedBlockingQueue<>();
        Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(core, max, 1, TimeUnit.HOURS, q, f);
        Set<Integer> running = ConcurrentHashMap.newKeySet(); Map<Integer, Gate> gates = new HashMap<>();
        Model m = new Model(core, max, cap, ""); List<Model> bad = new ArrayList<>(); for (String b : BROKEN) bad.add(new Model(core, max, cap, b));
        String err = null; stats[0]++;
        try {
            for (int step = 0, steps = 1 + r.nextInt(25); step < steps && err == null; step++) {
                stats[1]++;
                if (m.running.isEmpty() || r.nextInt(100) < 65) {
                    int id = gates.size() + 1; Gate g = new Gate(id, running); gates.put(id, g); stats[3]++;
                    boolean rej = false; try { p.execute(g); } catch (RejectedExecutionException e) { rej = true; stats[2]++; }
                    boolean mr = !m.execute(id); for (Model b : bad) if (!b.diverged) b.lastRej = !b.execute(id);
                    settle(f, running, m.running); err = m.diff(p, running, rej, mr);
                    for (Model b : bad) if (!b.diverged && b.diff(p, running, rej, b.lastRej) != null) b.diverged = true;
                } else {
                    List<Integer> live = new ArrayList<>(m.running); int id = live.get(r.nextInt(live.size()));
                    gates.get(id).go.countDown(); m.release(id); for (Model b : bad) if (!b.diverged) { if (b.running.contains(id)) b.release(id); else b.diverged = true; }
                    settle(f, running, m.running); err = m.diff(p, running, false, false);
                    for (Model b : bad) if (!b.diverged && b.diff(p, running, false, false) != null) b.diverged = true;
                }
            }
            if (err == null) {                                                   // shutdown lets every accepted task run; the pool then ends with 0 workers
                p.shutdown(); for (Gate g : gates.values()) g.go.countDown();
                if (!p.awaitTermination(5, TimeUnit.SECONDS)) err = "not terminated";
                else if (!state(ctl(p)).equals("TERMINATED") || (ctl(p) & COUNT_MASK) != 0) err = decode(p);
                else { long accepted = gates.values().stream().filter(g -> g.thread != null).count(); if (p.getCompletedTaskCount() != accepted) err = "completed " + p.getCompletedTaskCount() + " of " + accepted; }
            }
        } catch (InterruptedException e) { throw new RuntimeException(e); }
        finally { p.shutdownNow(); for (Gate g : gates.values()) g.go.countDown(); }
        for (int i = 0; i < BROKEN.length; i++) if (bad.get(i).diverged) brokenBad.merge(BROKEN[i], 1, Integer::sum);
        return err;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("constants: RUNNING " + String.format("0x%08x", -1 << COUNT_BITS) + ", SHUTDOWN 0x00000000, STOP " + String.format("0x%08x", 1 << COUNT_BITS) + ", TIDYING " + String.format("0x%08x", 2 << COUNT_BITS)
            + ", TERMINATED " + String.format("0x%08x", 3 << COUNT_BITS) + "; worker count mask " + String.format("0x%08x = %,d", COUNT_MASK, COUNT_MASK));
        Map<String, Integer> brokenBad = new LinkedHashMap<>(); int realBad = 0;
        for (long sd = 1; sd <= RUNS; sd++) { String e = randomRun(sd, brokenBad); if (e != null) { realBad++; System.out.println("  seed " + sd + ": " + e); } }
        System.out.printf("real pool vs model: %d of %,d random runs disagreed; %,d steps checked, %,d tasks offered, %,d rejected%n", realBad, stats[0], stats[1], stats[3], stats[2]);
        for (String b : BROKEN) System.out.printf("  broken model '%s' disagreed in %d of %,d runs%n", b, brokenBad.getOrDefault(b, 0), RUNS);
        experiments();
    }

    static void experiments() throws Exception {
        System.out.println("1. the ctl word through a pool's life (core 2, max 4):");
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(2, 4, 1, TimeUnit.HOURS, new LinkedBlockingQueue<>(), f);
          System.out.println("   new:                      " + decode(p)); int n = p.prestartAllCoreThreads(); waitFor(() -> parked(f) && f.threads.size() == 2, 3_000);
          System.out.println("   prestartAllCoreThreads(): " + decode(p) + " (it started " + n + ")");
          p.shutdown(); p.awaitTermination(5, TimeUnit.SECONDS); System.out.println("   shutdown, terminated:     " + decode(p) + "; isTerminated " + p.isTerminated());
          ThreadPoolExecutor big = new ThreadPoolExecutor(1, Integer.MAX_VALUE, 1, TimeUnit.SECONDS, new SynchronousQueue<>());
          System.out.println("   maximumPoolSize Integer.MAX_VALUE accepted: getMaximumPoolSize " + String.format("%,d", big.getMaximumPoolSize()) + " (workers are capped at the mask, " + String.format("%,d", COUNT_MASK) + ")"); big.shutdown(); }

        System.out.println("2. core 2, max 4, ArrayBlockingQueue(10), 20 blocking tasks: the pool grows only when the queue is full");
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(2, 4, 1, TimeUnit.HOURS, new ArrayBlockingQueue<>(10), f); Set<Integer> run = ConcurrentHashMap.newKeySet(); List<Gate> gs = new ArrayList<>(); List<Integer> rej = new ArrayList<>();
          for (int i = 1; i <= 20; i++) { Gate g = new Gate(i, run); gs.add(g); try { p.execute(g); } catch (RejectedExecutionException e) { rej.add(i); } }
          settle(f, run, Set.of(1, 2, 13, 14));
          System.out.println("   running " + new TreeSet<>(run) + " on " + gs.get(0).thread + ", " + gs.get(1).thread + ", " + gs.get(12).thread + ", " + gs.get(13).thread + "; queued " + ids(p.getQueue()) + "; rejected " + rej);
          gs.get(12).go.countDown(); settle(f, run, Set.of(1, 2, 3, 14));
          System.out.println("   task 13 finished: its thread took the head of the queue, task 3; running " + new TreeSet<>(run) + "; pool size " + p.getPoolSize());
          p.shutdownNow(); gs.forEach(g -> g.go.countDown()); p.awaitTermination(5, TimeUnit.SECONDS); }
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(2, 4, 1, TimeUnit.HOURS, new LinkedBlockingQueue<>(), f); Set<Integer> run = ConcurrentHashMap.newKeySet(); List<Gate> gs = new ArrayList<>();
          for (int i = 1; i <= 20; i++) { Gate g = new Gate(i, run); gs.add(g); p.execute(g); } settle(f, run, Set.of(1, 2));
          System.out.println("   the same with an unbounded LinkedBlockingQueue: running " + new TreeSet<>(run) + ", queued " + p.getQueue().size() + ", pool size " + p.getPoolSize() + ", largest " + p.getLargestPoolSize() + " (max 4 is never used)");
          p.shutdownNow(); gs.forEach(g -> g.go.countDown()); p.awaitTermination(5, TimeUnit.SECONDS); }

        System.out.println("3. core 0, max 10, unbounded LinkedBlockingQueue, 5 blocking tasks:");
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(0, 10, 1, TimeUnit.HOURS, new LinkedBlockingQueue<>(), f); Set<Integer> run = ConcurrentHashMap.newKeySet(); List<Gate> gs = new ArrayList<>();
          for (int i = 1; i <= 5; i++) { Gate g = new Gate(i, run); gs.add(g); p.execute(g); } settle(f, run, Set.of(1));
          System.out.println("   pool size " + p.getPoolSize() + ", running " + new TreeSet<>(run) + ", queued " + ids(p.getQueue()) + ": one worker, started by the 'no workers left' recheck, runs them one at a time");
          p.shutdownNow(); gs.forEach(g -> g.go.countDown()); p.awaitTermination(5, TimeUnit.SECONDS); }

        System.out.println("4. core 0, max 3, SynchronousQueue (a bounded cached pool):");
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(0, 3, 1, TimeUnit.HOURS, new SynchronousQueue<>(), f); Set<Integer> run = ConcurrentHashMap.newKeySet(); List<Gate> gs = new ArrayList<>(); List<Integer> rej = new ArrayList<>();
          for (int i = 1; i <= 4; i++) { Gate g = new Gate(i, run); gs.add(g); try { p.execute(g); } catch (RejectedExecutionException e) { rej.add(i); } } settle(f, run, Set.of(1, 2, 3));
          System.out.println("   4 tasks: running " + new TreeSet<>(run) + ", rejected " + rej + ", pool size " + p.getPoolSize());
          gs.get(1).go.countDown(); settle(f, run, Set.of(1, 3)); Gate g5 = new Gate(5, run); gs.add(g5); p.execute(g5); settle(f, run, Set.of(1, 3, 5));
          System.out.println("   task 2 finished, task 5 submitted: it ran on " + g5.thread + " (task 2's thread was " + gs.get(1).thread + "); pool size " + p.getPoolSize() + ", threads ever created " + f.n.get());
          p.shutdownNow(); gs.forEach(g -> g.go.countDown()); p.awaitTermination(5, TimeUnit.SECONDS); }

        System.out.println("5. an exception in a task, core 1, max 1:");
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(1, 1, 1, TimeUnit.HOURS, new LinkedBlockingQueue<>(), f); AtomicReference<String> where = new AtomicReference<>();
          p.execute(() -> { throw new IllegalStateException("boom"); });
          waitFor(() -> !f.threads.get(0).isAlive() && f.threads.size() == 2 && parked(f), 3_000);
          p.execute(() -> where.set(Thread.currentThread().getName())); waitFor(() -> where.get() != null && parked(f), 3_000);
          System.out.println("   execute(): w1 alive " + f.threads.get(0).isAlive() + ", uncaught exceptions " + f.uncaught.get() + ", the next task ran on " + where.get() + ", completed " + p.getCompletedTaskCount());
          Future<?> fu = p.submit(() -> { throw new IllegalStateException("boom"); }); String got; try { fu.get(); got = "no exception"; } catch (ExecutionException e) { got = "ExecutionException caused by " + e.getCause().getClass().getSimpleName(); }
          where.set(null); p.execute(() -> where.set(Thread.currentThread().getName())); waitFor(() -> where.get() != null && parked(f), 3_000);
          System.out.println("   submit(): get() threw " + got + "; uncaught exceptions still " + f.uncaught.get() + ", the next task ran on " + where.get() + ", threads ever created " + f.n.get());
          p.shutdown(); p.awaitTermination(5, TimeUnit.SECONDS); }

        System.out.println("6. keepAlive 50 ms, core 1, max 3, SynchronousQueue:");
        { Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(1, 3, 50, TimeUnit.MILLISECONDS, new SynchronousQueue<>(), f); Set<Integer> run = ConcurrentHashMap.newKeySet(); List<Gate> gs = new ArrayList<>();
          for (int i = 1; i <= 3; i++) { Gate g = new Gate(i, run); gs.add(g); p.execute(g); } settle(f, run, Set.of(1, 2, 3)); int before = p.getPoolSize();
          gs.forEach(g -> g.go.countDown()); boolean one = waitFor(() -> p.getPoolSize() == 1, 3_000); int after = p.getPoolSize();
          p.allowCoreThreadTimeOut(true); boolean zero = waitFor(() -> p.getPoolSize() == 0, 3_000);
          System.out.println("   busy: " + before + " workers; idle: " + after + " (reached 1: " + one + "); after allowCoreThreadTimeOut(true): " + p.getPoolSize() + " (reached 0: " + zero + "); largest " + p.getLargestPoolSize() + "; state " + state(ctl(p)));
          p.shutdown(); p.awaitTermination(5, TimeUnit.SECONDS); }

        System.out.println("7. rejection policies, core 1, max 1, ArrayBlockingQueue(1): task 1 running, task 2 queued, then task 3:");
        for (RejectedExecutionHandler h : new RejectedExecutionHandler[] { new ThreadPoolExecutor.AbortPolicy(), new ThreadPoolExecutor.CallerRunsPolicy(), new ThreadPoolExecutor.DiscardPolicy(), new ThreadPoolExecutor.DiscardOldestPolicy() }) {
            Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(1, 1, 1, TimeUnit.HOURS, new ArrayBlockingQueue<>(1), f, h); Set<Integer> run = ConcurrentHashMap.newKeySet();
            Gate g1 = new Gate(1, run), g2 = new Gate(2, run); p.execute(g1); p.execute(g2); settle(f, run, Set.of(1));
            AtomicReference<String> where = new AtomicReference<>("-"); String res;
            try { p.execute(new Gate(3, run) { public void run() { where.set(Thread.currentThread().getName()); } }); res = "returned"; } catch (RejectedExecutionException e) { res = "threw RejectedExecutionException"; }
            System.out.printf("   %-19s execute %s; task 3 ran on %s; queue now %s%n", h.getClass().getSimpleName(), res, where.get(), ids(p.getQueue()));
            p.shutdownNow(); g1.go.countDown(); g2.go.countDown(); p.awaitTermination(5, TimeUnit.SECONDS);
        }

        System.out.println("8. shutdown() and shutdownNow(), core 2, max 2, unbounded queue, 5 blocking tasks (1 and 2 running, 3 to 5 queued):");
        for (int now = 0; now < 2; now++) {
            Factory f = new Factory(); ThreadPoolExecutor p = new ThreadPoolExecutor(2, 2, 1, TimeUnit.HOURS, new LinkedBlockingQueue<>(), f); Set<Integer> run = ConcurrentHashMap.newKeySet(); List<Gate> gs = new ArrayList<>();
            for (int i = 1; i <= 5; i++) { Gate g = new Gate(i, run); gs.add(g); p.execute(g); } settle(f, run, Set.of(1, 2));
            if (now == 0) {
                p.shutdown(); String st = decode(p); boolean rej = false; try { p.execute(() -> {}); } catch (RejectedExecutionException e) { rej = true; }
                gs.forEach(g -> g.go.countDown()); p.awaitTermination(5, TimeUnit.SECONDS); long ran = gs.stream().filter(g -> g.thread != null).count();
                System.out.println("   shutdown():    right after: " + st + "; a new task rejected " + rej + "; after releasing: " + ran + " of 5 tasks ran; " + decode(p));
            } else {
                List<Runnable> left = p.shutdownNow(); p.awaitTermination(5, TimeUnit.SECONDS); long ran = gs.stream().filter(g -> g.thread != null).count();
                System.out.println("   shutdownNow(): returned " + left + "; tasks 1 and 2 interrupted " + gs.get(0).interrupted + " " + gs.get(1).interrupted + "; " + ran + " of 5 tasks ran; " + decode(p));
                gs.forEach(g -> g.go.countDown());
            }
        }
    }
}
```

Real output (JDK 21):

```text
constants: RUNNING 0xe0000000, SHUTDOWN 0x00000000, STOP 0x20000000, TIDYING 0x40000000, TERMINATED 0x60000000; worker count mask 0x1fffffff = 536,870,911
real pool vs model: 0 of 1,000 random runs disagreed; 13,017 steps checked, 9,092 tasks offered, 1,799 rejected
  broken model 'queue first' disagreed in 368 of 1,000 runs
  broken model 'max first' disagreed in 503 of 1,000 runs
  broken model 'new takes head' disagreed in 135 of 1,000 runs
1. the ctl word through a pool's life (core 2, max 4):
   new:                      ctl 0xe0000000 = RUNNING, 0 workers
   prestartAllCoreThreads(): ctl 0xe0000002 = RUNNING, 2 workers (it started 2)
   shutdown, terminated:     ctl 0x60000000 = TERMINATED, 0 workers; isTerminated true
   maximumPoolSize Integer.MAX_VALUE accepted: getMaximumPoolSize 2,147,483,647 (workers are capped at the mask, 536,870,911)
2. core 2, max 4, ArrayBlockingQueue(10), 20 blocking tasks: the pool grows only when the queue is full
   running [1, 2, 13, 14] on w1, w2, w3, w4; queued [3, 4, 5, 6, 7, 8, 9, 10, 11, 12]; rejected [15, 16, 17, 18, 19, 20]
   task 13 finished: its thread took the head of the queue, task 3; running [1, 2, 3, 14]; pool size 4
   the same with an unbounded LinkedBlockingQueue: running [1, 2], queued 18, pool size 2, largest 2 (max 4 is never used)
3. core 0, max 10, unbounded LinkedBlockingQueue, 5 blocking tasks:
   pool size 1, running [1], queued [2, 3, 4, 5]: one worker, started by the 'no workers left' recheck, runs them one at a time
4. core 0, max 3, SynchronousQueue (a bounded cached pool):
   4 tasks: running [1, 2, 3], rejected [4], pool size 3
   task 2 finished, task 5 submitted: it ran on w2 (task 2's thread was w2); pool size 3, threads ever created 3
5. an exception in a task, core 1, max 1:
   execute(): w1 alive false, uncaught exceptions 1, the next task ran on w2, completed 2
   submit(): get() threw ExecutionException caused by IllegalStateException; uncaught exceptions still 1, the next task ran on w2, threads ever created 2
6. keepAlive 50 ms, core 1, max 3, SynchronousQueue:
   busy: 3 workers; idle: 1 (reached 1: true); after allowCoreThreadTimeOut(true): 0 (reached 0: true); largest 3; state RUNNING
7. rejection policies, core 1, max 1, ArrayBlockingQueue(1): task 1 running, task 2 queued, then task 3:
   AbortPolicy         execute threw RejectedExecutionException; task 3 ran on -; queue now [2]
   CallerRunsPolicy    execute returned; task 3 ran on main; queue now [2]
   DiscardPolicy       execute returned; task 3 ran on -; queue now [2]
   DiscardOldestPolicy execute returned; task 3 ran on -; queue now [3]
8. shutdown() and shutdownNow(), core 2, max 2, unbounded queue, 5 blocking tasks (1 and 2 running, 3 to 5 queued):
   shutdown():    right after: ctl 0x00000002 = SHUTDOWN, 2 workers; a new task rejected true; after releasing: 5 of 5 tasks ran; ctl 0x60000000 = TERMINATED, 0 workers
   shutdownNow(): returned [t3, t4, t5]; tasks 1 and 2 interrupted true true; 2 of 5 tasks ran; ctl 0x60000000 = TERMINATED, 0 workers
```

What it shows:
- **The model holds:** 0 of 1,000 runs disagreed with the real pool in 13,017 steps; the three broken models disagreed in 135 to 503 runs each.
- **The ctl word (1):** a new pool is 0xe0000000, `RUNNING` with 0 workers; `prestartAllCoreThreads()` made it 0xe0000002; after `shutdown` and termination it is 0x60000000, `TERMINATED` with 0. `maximumPoolSize` accepts `Integer.MAX_VALUE`; as I know it, the worker count is checked against max masked to 29 bits.
- **The pool grows only when the queue is full (2):** core 2, max 4 and a queue of 10: of 20 tasks, 1 and 2 started core threads, 3 to 12 queued, 13 and 14 found the queue full and started threads w3 and w4, and 15 to 20 were rejected. Tasks 13 and 14 ran **before** 3 to 12, which arrived earlier: a task that starts a new worker becomes that worker's first task, skipping the queue. When 13 finished, its thread took 3 from the head of the queue. With an unbounded queue instead, the queue never refuses, so the pool stayed at 2 threads with 18 tasks waiting and `getLargestPoolSize()` 2: max 4 never mattered.
- **Core 0 and an unbounded queue (3):** max 10, 5 tasks, and the pool had **1** thread: each task was queued, and the recheck started a worker only for the first one, when there were none. As I know it, this is a common surprise for people who set core to 0 to "let it scale".
- **A `SynchronousQueue` reuses idle threads (4):** with core 0 and max 3, three tasks started three threads and the fourth was rejected. After task 2 finished, task 5 was handed to the idle w2, and no fourth thread was created. This is a bounded version of `Executors.newCachedThreadPool()` (core 0, max `Integer.MAX_VALUE`, 60 s keepAlive, a `SynchronousQueue`, as I know it).
- **Exceptions (5):** a task passed to `execute` that throws kills its worker: w1 died, the uncaught-exception handler ran, and a new worker w2 replaced it. The failed task still counts in `getCompletedTaskCount()` (2 after two tasks). The same exception through `submit` is caught by the `FutureTask` and rethrown by `get()` as an `ExecutionException`; the worker survived and no thread was created. An exception from a `submit`ted task that nobody calls `get()` on is silently lost.
- **keepAlive (6):** with 50 ms, the three busy workers fell back to 1 (core) once idle, and to 0 after `allowCoreThreadTimeOut(true)`; the pool stays `RUNNING` with 0 workers and starts one again for the next task.
- **Rejection policies (7):** with one task running and one queued, a third task: `AbortPolicy` threw; `CallerRunsPolicy` ran it on the calling thread (`main`); `DiscardPolicy` dropped it without a word; `DiscardOldestPolicy` dropped the head of the queue (task 2) and queued task 3.
- **Shutdown (8):** right after `shutdown()` the state was `SHUTDOWN` with both workers alive, a new task was rejected, and after releasing the gates all 5 tasks ran. `shutdownNow()` returned the 3 queued tasks, interrupted the 2 running ones (their `await` threw `InterruptedException`), and only those 2 ran.

## 4. Speed, timed
> **In one line:** handing a tiny task to a pool costs a few hundred nanoseconds, a new thread costs tens of microseconds, and running it directly costs almost nothing.
>
> **Picture:** the shop's paperwork per job, timed.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

public class TPBench {                                                           // the cost of handing a tiny task to a pool; times change on every run
    static final LongAdder sum = new LongAdder();
    interface Case { double nsPerTask() throws Exception; }
    static double median(Case c) throws Exception { c.nsPerTask(); c.nsPerTask(); double[] t = new double[5]; for (int i = 0; i < 5; i++) t[i] = c.nsPerTask(); Arrays.sort(t); return t[2]; }
    static double viaExecutor(ExecutorService ex, int n) throws Exception {
        CountDownLatch done = new CountDownLatch(n); long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) ex.execute(() -> { sum.increment(); done.countDown(); });
        done.await(); return (System.nanoTime() - t0) / (double) n;
    }
    public static void main(String[] a) throws Exception {
        int N = 200_000;
        double direct = median(() -> { Runnable r = () -> sum.increment(); long t0 = System.nanoTime(); for (int i = 0; i < N; i++) r.run(); return (System.nanoTime() - t0) / (double) N; });
        ThreadPoolExecutor one = new ThreadPoolExecutor(1, 1, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>());
        ThreadPoolExecutor four = new ThreadPoolExecutor(4, 4, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>());
        ThreadPoolExecutor fourAbq = new ThreadPoolExecutor(4, 4, 1, TimeUnit.MINUTES, new ArrayBlockingQueue<>(1024), new ThreadPoolExecutor.CallerRunsPolicy());
        ExecutorService fj = new ForkJoinPool(4), virt = Executors.newVirtualThreadPerTaskExecutor();
        double d1 = median(() -> viaExecutor(one, N)), d4 = median(() -> viaExecutor(four, N)), d4a = median(() -> viaExecutor(fourAbq, N)), dfj = median(() -> viaExecutor(fj, N)), dv = median(() -> viaExecutor(virt, N));
        double dt = median(() -> { int n = 5_000; long t0 = System.nanoTime(); Thread[] ts = new Thread[n]; for (int i = 0; i < n; i++) { ts[i] = new Thread(() -> sum.increment()); ts[i].start(); } for (Thread t : ts) t.join(); return (System.nanoTime() - t0) / (double) n; });
        System.out.printf("ns per tiny task (median of 5 runs of %,d tasks; a new platform thread per task: 5,000):%n", N);
        System.out.printf("  %-70s %9.1f%n", "run directly", direct);
        System.out.printf("  %-70s %9.1f%n", "ThreadPoolExecutor, 1 thread, LinkedBlockingQueue", d1);
        System.out.printf("  %-70s %9.1f%n", "ThreadPoolExecutor, 4 threads, LinkedBlockingQueue", d4);
        System.out.printf("  %-70s %9.1f%n", "ThreadPoolExecutor, 4 threads, ArrayBlockingQueue(1024) + CallerRuns", d4a);
        System.out.printf("  %-70s %9.1f%n", "ForkJoinPool(4)", dfj);
        System.out.printf("  %-70s %9.1f%n", "a virtual thread per task", dv);
        System.out.printf("  %-70s %9.1f%n", "a new platform thread per task", dt);
        System.out.printf("CallerRuns: the submitting thread ran %,d of the last run's tasks itself%n", callerRan(fourAbq, N));
        one.shutdown(); four.shutdown(); fourAbq.shutdown(); fj.shutdown(); virt.shutdown();
        if (sum.sum() == -1) System.out.println();
    }
    static long callerRan(ThreadPoolExecutor p, int n) throws Exception {
        Thread me = Thread.currentThread(); LongAdder mine = new LongAdder(); CountDownLatch done = new CountDownLatch(n);
        for (int i = 0; i < n; i++) p.execute(() -> { if (Thread.currentThread() == me) mine.increment(); done.countDown(); });
        done.await(); return mine.sum();
    }
}
```

Real output (JDK 21):

```text
ns per tiny task (median of 5 runs of 200,000 tasks; a new platform thread per task: 5,000):
  run directly                                                                 8.4
  ThreadPoolExecutor, 1 thread, LinkedBlockingQueue                          202.1
  ThreadPoolExecutor, 4 threads, LinkedBlockingQueue                         157.7
  ThreadPoolExecutor, 4 threads, ArrayBlockingQueue(1024) + CallerRuns       175.8
  ForkJoinPool(4)                                                             82.4
  a virtual thread per task                                                  160.1
  a new platform thread per task                                           44806.9
CallerRuns: the submitting thread ran 10,486 of the last run's tasks itself
```

- **Over 7 runs, for a task that increments a counter:** directly 8.1–10.7 ns; a `ThreadPoolExecutor` with 1 thread 188–344 ns a task, with 4 threads 153–177 ns, with 4 threads, a bounded queue and `CallerRunsPolicy` 168–194 ns; `ForkJoinPool(4)` 68.5–82.4 ns; a virtual thread per task 143–179 ns; a new platform thread per task 44.8–47.9 us.
- **What that means:** these numbers measure one thread submitting as fast as it can, so the submitting thread's queue operations are the limit. A pool is worth it when a task does at least microseconds of work; for nanosecond tasks, batch them. The pool with one worker was slower than with four in every run. I didn't measure why; my guess is that one worker often empties the queue and parks, so many submissions have to wake it.
- **`ForkJoinPool` was the fastest pool here:** as I know it, an external submission goes into a shared submission queue with a CAS, and workers steal; there's no lock around one queue as in `LinkedBlockingQueue`.
- **A new platform thread per task** cost 44.8–47.9 µs (creating, starting and joining an OS thread), more than a hundred times a pool hand-off. That cost is the reason pools exist. A virtual thread per task cost about the same as a pool here.
- **CallerRuns as backpressure:** when the queue of 1,024 was full, the submitting thread ran tasks itself: 2,853–57,340 of 200,000 in the measured runs, which slowed the submitter down until the workers caught up.

## 5. Patterns in production practice
> **In one line:** build `ThreadPoolExecutor` yourself with a bounded queue, a named thread factory and a rejection policy you chose; size it from the work; shut it down.
>
> **Picture:** the print shop's rules on the wall.

- **Avoid the unbounded defaults:** as I know them, `Executors.newFixedThreadPool(n)` uses an unbounded `LinkedBlockingQueue` (a backlog grows until the heap is gone) and `newCachedThreadPool()` allows `Integer.MAX_VALUE` threads (a burst creates thousands). Build the pool with a bounded `ArrayBlockingQueue` and a max you can afford.
- **Core equals max** for a pool with a queue, unless you really want "extra threads only when the queue is full". With core < max and a big queue, the extra threads arrive only after the queue is full, which is late (section 3, experiment 2).
- **Choose the rejection policy on purpose:** `AbortPolicy` and handle the exception (return 503, retry later); `CallerRunsPolicy` for backpressure from a producer you own (not from a request thread you can't afford to block); never `DiscardPolicy` without a metric.
- **Name the threads** with a `ThreadFactory`, so thread dumps and logs show which pool a thread belongs to.
- **Handle exceptions:** with `submit`, call `get()` or the exception is lost; with `execute`, set an `UncaughtExceptionHandler` or override `afterExecute(r, t)`; wrap tasks to log failures.
- **Size from the work:** CPU-bound, about the number of cores; blocking on I/O, cores × (1 + wait time / compute time), or by Little's law: threads ≈ throughput × time per task. Measure, don't guess.
- **Separate pools for separate dependencies** (bulkheads), so one slow dependency can't take every thread.
- **Shut down:** `shutdown()`, `awaitTermination(timeout)`, then `shutdownNow()` (Day 60). `ExecutorService` is `AutoCloseable` since JDK 19, and `close()` does the first two.
- **Virtual threads** (JDK 21) for blocking I/O tasks: one per task, no pool; limit concurrency with a `Semaphore` instead of a pool size.
- **Monitor:** `getPoolSize`, `getActiveCount`, `getQueue().size()`, `getCompletedTaskCount`, and the number of rejections.

## 6. Java built-ins used today, explained
> **In one line:** the pool's parts and the tools to watch them.
>
> **Picture:** the tools in the inspector's bag.

- **`ThreadPoolExecutor(core, max, keepAlive, unit, queue, threadFactory, handler)`:** the full constructor; the constructor rejects core < 0, max ≤ 0, max < core and keepAlive < 0.
- **`execute(Runnable)` against `submit(...)`:** `submit` wraps the task in a `FutureTask` and calls `execute`; the `FutureTask` catches what the task throws and keeps it for `get()`.
- **`prestartAllCoreThreads()` / `prestartCoreThread()`:** start core workers before any task arrives.
- **`allowCoreThreadTimeOut(true)`:** lets core workers exit after keepAlive too.
- **`beforeExecute(t, r)` / `afterExecute(r, t)` / `terminated()`:** protected hooks for timing, context and metrics.
- **`shutdown()`, `shutdownNow()`, `awaitTermination`, `isShutdown`, `isTerminated`:** the lifecycle; `shutdownNow()` returns the tasks it took out of the queue.
- **`CountDownLatch`:** each gate waits on its own latch; `countDown()` releases it.
- **`Thread.getState()`:** `WAITING` or `TIMED_WAITING` once a thread is parked; the program waits for that instead of sleeping.
- **`Field.setAccessible(true)` on `ctl`:** needs `--add-opens java.base/java.util.concurrent=ALL-UNNAMED`.

## 7. Common mistakes
> **In one line:** most of these showed up in today's runs.
>
> **Picture:** the print shop's incident board.

1. **Expecting the pool to grow to max before queueing:** it queues first (the broken model disagreed in 503 of 1,000 runs).
2. **Core < max with an unbounded queue:** max never matters (2 threads with 18 tasks waiting).
3. **Core 0 with an unbounded queue:** 1 thread for everything.
4. **`newFixedThreadPool` under overload:** an unbounded queue and, in the end, `OutOfMemoryError`.
5. **`submit` and never `get()`:** the exception disappears.
6. **Assuming task order is submission order:** with a full queue, task 13 started before task 3.
7. **Silently discarding tasks** with `DiscardPolicy` or `DiscardOldestPolicy`.
8. **`CallerRunsPolicy` on a request thread:** the caller does the work itself, and its own latency suffers.
9. **Never shutting a pool down:** its non-daemon threads keep the JVM alive.
10. **A pool for nanosecond tasks:** 188–344 ns of overhead around an 8.1–10.7 ns task.

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the shop manager's form.

- [ ] Built with `ThreadPoolExecutor` directly: core, max, keepAlive, a **bounded** queue, a named thread factory, a chosen handler.
- [ ] Core = max for a queued pool, or the "grow only when full" behaviour is wanted.
- [ ] Size from the work (cores; cores × (1 + W/C); Little's law), then measured.
- [ ] Rejections handled and counted.
- [ ] Exceptions: `get()` every `Future`, or `afterExecute` / an uncaught-exception handler.
- [ ] Shutdown: `shutdown`, `awaitTermination`, `shutdownNow`; interruption respected by tasks.
- [ ] Separate pools for separate dependencies.
- [ ] Metrics: pool size, active, queue length, completed, rejected.
- [ ] Virtual threads considered for blocking I/O.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the print shop FAQ.

1. **What happens when you call `execute`?** Fewer than core workers: start one with the task. Otherwise offer it to the queue. If the queue refuses and there are fewer than max workers, start one with the task. Otherwise reject.
2. **Why didn't my pool grow beyond core?** Its queue never refused a task: an unbounded queue means max never matters.
3. **What is `ctl`?** One `AtomicInteger` holding the run state (3 bits) and the worker count (29 bits), so both can be checked and changed in one CAS.
4. **What does a worker do?** Runs its first task, then loops: `take()` (core) or `poll(keepAlive)` (beyond core) from the queue, running each task between `beforeExecute` and `afterExecute`; it exits when it times out or the pool stops.
5. **`shutdown` or `shutdownNow`?** `shutdown` rejects new tasks and lets queued ones run; `shutdownNow` also interrupts running tasks and returns the queued ones without running them.
6. **Which rejection policies are there?** Abort (throw), CallerRuns (the caller runs it), Discard (drop it), DiscardOldest (drop the queue's head and retry).
7. **Where did the exception go?** With `execute`, to the thread's uncaught-exception handler, and the worker is replaced; with `submit`, into the `Future`, rethrown by `get()`.
8. **Which queue?** `SynchronousQueue` for direct hand-off (a cached pool), a bounded `ArrayBlockingQueue` for a fixed pool with backpressure, an unbounded `LinkedBlockingQueue` only if the producer is bounded some other way.
9. **How many threads?** About the core count for CPU work; more for blocking work, by cores × (1 + W/C) or Little's law; then measure.
10. **Pool or virtual threads?** For blocking I/O on JDK 21, a virtual thread per task and a `Semaphore` to limit concurrency; pools for CPU work and to bound resources.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the print shop's incident log.

1. **"Latency grows and the pool shows 2 threads although max is 50."** Core 2 with an unbounded (or large) queue: tasks wait in the queue and the pool never grows. Make core = max, or bound the queue.
2. **"The service died with OutOfMemoryError during a downstream outage."** An unbounded work queue (`newFixedThreadPool`) filling with tasks; bound it and reject.
3. **"Thousands of threads appeared during a spike."** `newCachedThreadPool` or a large max with a `SynchronousQueue`; cap max.
4. **"Some tasks fail silently."** `submit` without `get()`, or `DiscardPolicy`.
5. **"After deploy, the JVM won't exit."** A pool never shut down, with non-daemon threads.
6. **"Requests time out but CPU is idle."** All threads blocked on one slow dependency; use separate pools (bulkheads) or virtual threads with timeouts.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 83 practice problems](day-83-practice-problems.md): 12 Java problems on packing and unpacking `ctl`, what `execute` does with each task, the order tasks start in, the four rejection policies, `shutdown` against `shutdownNow`, exceptions under `execute` and `submit`, a keepAlive timeline, sizing a pool, a burst of arrivals against a pool, the completion order of a batch, fixed-rate against fixed-delay schedules, and the pool's counters.
- **Quick revision:**
  - `execute`: core → queue → extra thread up to max → reject; the recheck starts a worker if none.
  - `ctl` = run state (top 3 bits: RUNNING < SHUTDOWN < STOP < TIDYING < TERMINATED) + worker count (29 bits).
  - Workers: first task, then `take()` (core) or `poll(keepAlive)`; exceptions under `execute` kill the worker.
  - Unbounded queue ⇒ max unused; core 0 + unbounded queue ⇒ 1 thread.
  - Bounded queue + named factory + chosen policy; `shutdown`, `awaitTermination`, `shutdownNow`.
