# Backend Day 88: How ForkJoinPool Works Inside (every worker owns a double-ended queue of tasks: it pushes and pops its own work at the top, newest first, while idle workers steal from the bottom, oldest first; a join on an unfinished task runs it, or helps the thief, or adds a spare thread instead of just waiting; my model of a worker's queue agreed with the real one after every one of 20,505 random steps, and six wrong rule sets each failed)

**Goal:**
- Know the shape of a `ForkJoinPool`: an array of `WorkQueue`s (one per worker, plus shared queues for tasks submitted from outside), each a circular array of tasks with two indexes, `base` (the oldest end) and `top` (the newest end), and one 64-bit `ctl` word that counts running and total workers and keeps a stack of idle ones.
- Know who takes from which end: the owner pushes at `top` and pops at `top` (LIFO); a thief takes from `base` (FIFO); with `asyncMode = true` the owner also takes from `base`. And know what `fork`, `join`, `invoke`, `tryUnfork`, `pollNextLocalTask`, `peekNextLocalTask` and `helpQuiesce` do to the queue.
- Know what `join` does when the task isn't finished: takes it out of its own queue and runs it (even from the middle), or steals back from whoever stole it, or, when a thread truly blocks, lets the pool add a spare thread (`managedBlock`); and why a plain blocking call inside a task can freeze the pool.
- Know the task's `status` word (DONE, ABNORMAL, THROWN bits), how an exception thrown on another thread comes back from `join` (a fresh copy, with the original as its cause), and what the common pool is (CPUs − 1 threads, daemon).
- Time a fork+join pair, and a split-in-half sum at six thresholds on three pools.
- Ready for: "What is work stealing and why LIFO for the owner but FIFO for thieves?", "What does `join` do that `Future.get` doesn't?", "Why did my parallel stream freeze when a task blocked?", "What is `asyncMode`?", "How do I choose a split threshold?", "Why is the stack trace of a ForkJoin exception odd?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED FjLab.java` on JDK 21 (about 1.5 s). The flag lets the program read the private fields `WorkQueue.array`, `base` and `top`, `ForkJoinWorkerThread.workQueue`, `ForkJoinTask.status` and `ForkJoinPool.ctl`; without it, the program prints what it needs and stops. The timed part: `javac FjTimed.java && java FjTimed` (about 1.5 s; no flag needed; it uses about 64 MB for its array).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `FjLab` printed the same output on 6 runs (md5 `f81e9c94`), and on 2 more while 8 busy loops of mine kept every CPU occupied; the pasted output is a 9th.
- **How a program with threads gives the same output every time:** the model check (section 1) and the step-by-step part (section 2) run inside a pool with **one** worker, so nothing else can touch that worker's queue. In section 4, every experiment waits for a condition instead of a fixed sleep: the owner spins until its tasks are done, the joiner waits until the thief has forked its children, and the blocked workers count down a latch before the third task is sent. Worker names are printed with the numbers taken out.
- **The model check (section 1):**
  - **1,000 random runs** (seeds 1 to 1,000; odd seeds on a normal pool, even seeds on an `asyncMode` pool) of 1 to 40 steps each. A step forks a new task, invokes a new task, peeks, polls (and runs what it got), `tryUnfork`s a task forked earlier (and runs it if that worked), joins a task forked earlier, counts the queue, or calls `helpQuiesce`.
  - **The model** is mine: a list of task numbers from base to top, with rules written from my reading of the class. After every step the program compares what the call returned, which tasks ran (in order), and the whole queue read from `array[base..top)` by reflection.
  - **Six broken rule sets** ran beside it on the same steps.
  - The total of 20,505 steps is the same as on Day 87: both programs draw each run's length first from `new Random(seed)` with the same seeds and the same `1 + nextInt(40)`.
- `FjTimed` runs each case 8 times and averages the last 5; its numbers below are ranges over 7 runs (6 before the build plus the one pasted).
- The JDK on this box has no `src.zip`, so I didn't read the source: field and constant names (`WorkQueue`, `base`, `top`, `array`, `ctl`, `INITIAL_QUEUE_CAPACITY` = 64, `DONE` = `0x80000000`, `ABNORMAL` = `0x10000`, `THROWN` = `0x20000`, `RC_SHIFT` = 48, `TC_SHIFT` = 32) were read from the running JDK by reflection, and what I say about the code beyond what the outputs show is marked "as I know it".
- **Things I changed after a run:**
  - **My first plan for the helping experiment slept 50 ms** before `join` so that the other worker would have stolen the big task by then. On a busy box that could fail, and then the owner would run the big task itself and print a different line. It now waits for a flag the big task sets after forking its children.
  - **My first thought was to print `getStealCount` everywhere.** In a scratch run it said 5 after 4 steals in one experiment and 2 after 4 helped steals in another, so I print it once, as measured, and don't build a rule on it (section 3 says why, as I know it).
- It builds on backend [Day 67](day-67-parallel-streams-and-fork-join.md) (parallel streams and using the pool), [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (compare-and-set), [Day 83](day-83-how-threadpoolexecutor-works-inside.md) (a pool with one shared queue, for contrast), [Day 85](day-85-how-abstractqueuedsynchronizer-works-inside.md) (parking threads) and [Day 87](day-87-how-completablefuture-works-inside.md) (the common pool runs default `…Async` stages).

---

## 1. Simple explanation
> **In one line:** instead of one shared to-do list for all workers (Day 83), every worker has its own pile of tasks; it works on the top of its own pile, and when its pile is empty it quietly takes a task from the bottom of someone else's.
>
> **Picture:** a team of cooks, each with a stack of order tickets on their own spike. A cook always takes the ticket they spiked last (it's the one they just split off and still remember). A cook with an empty spike walks over and pulls the oldest ticket from the bottom of a busy cook's spike: the oldest ticket is usually the biggest job, so one walk brings back a lot of work.

- **Why not one shared queue?** With one queue (Day 83's `ThreadPoolExecutor`), every take is a fight for the same lock or the same compare-and-set. With one deque per worker, the owner's push and pop at `top` touch only its own memory; only thieves at `base` need a compare-and-set, and steals are rare when work is balanced.
- **Why LIFO for the owner?** A divide-and-conquer task splits itself in half, forks one half and works on the other. The task it pushed last is the smallest and its data is still in the CPU cache. Popping it back first keeps the work deep and local, and the queue stays short (about the depth of the split, not the number of pieces).
- **Why FIFO for thieves?** The task at `base` was forked first, near the top of the split tree, so it is the biggest piece. A thief that takes it will split it again in its own queue and stay busy for a long time: few steals, big ones.
- **`join` never just sleeps if it can help it:** if the task is still in my own queue, I take it out and run it myself; if someone stole it, I help that thief by stealing from its queue; only if I truly must block does the pool consider adding a spare thread so that the pool keeps its parallelism.
- **`asyncMode`:** a flag for pools that run event-style tasks which are never joined: the owner also takes from `base`, so tasks run roughly in the order they were submitted.

## 2. Key definitions
> **In one line:** WorkQueue, base, top, array, fork, join, invoke, steal, asyncMode, tryUnfork, helpQuiesce, status, ctl, compensation, ManagedBlocker, common pool.
>
> **Picture:** the labels on the cooks' spikes and the head chef's board.

- **`WorkQueue`:** a private nested class of `ForkJoinPool`. Fields include `ForkJoinTask[] array` (circular, its length a power of two), `int base` (index of the oldest task), `int top` (index of the next free slot), `owner` (the worker thread, or none for a shared queue) and `nsteals`. A slot is `array[i & (array.length - 1)]`, so the indexes just keep growing; section 2 shows `base 104, top 104` on a queue that had already seen 104 tasks.
- **`queues`:** the pool's `WorkQueue[]`. Worker queues sit at odd indexes and shared submission queues at even ones (as I know it); a task you `submit` from a non-pool thread goes into a shared queue, and any worker can take it.
- **`fork()`:** push this task at `top` of the current worker's queue (from a non-pool thread, into a shared queue of the common pool). It returns at once.
- **`join()`:** wait for the result and return it; if the task threw, rethrow (unchecked). Unlike `Future.get`, a waiting worker tries to *do* the work first (section 4).
- **`invoke()`:** run the task now, on this thread, and return its result; no queue involved.
- **`invokeAll(a, b)`:** fork `b`, run `a` here, then join `b`; the usual way to write the two halves.
- **Steal:** a worker (or a joining worker) taking a task from `base` of another queue with a compare-and-set.
- **`asyncMode`:** the fourth constructor argument; `true` makes owners take from `base` too (FIFO). The common pool and `new ForkJoinPool(n)` use `false`.
- **`tryUnfork()`:** take this task back out of my queue if it is on `top`; `true` if that worked (then you run it yourself or drop it).
- **`pollNextLocalTask()` / `peekNextLocalTask()`:** protected static methods of `ForkJoinTask`: take (or look at) the task the owner would run next: `top` in LIFO mode, `base` in `asyncMode`.
- **`helpQuiesce()`:** run tasks until the pool is quiet; on one worker that means emptying my queue in the order I'd pop it.
- **`status`:** a `volatile int` on every task. `DONE` (`0x80000000`, so a finished task's status is negative) is set on completion; `ABNORMAL` (`0x10000`) when cancelled or failed; `THROWN` (`0x20000`) when an exception was recorded. The low 16 bits (`SMASK`) are used while waiting (as I know it).
- **`ctl`:** a `volatile long` in the pool: the top 16 bits (`RC`) count workers that are running (not idle), the next 16 (`TC`) the total workers, and the low 32 bits point to the top of a stack of idle workers (`SP`). Creating, parking and waking workers are compare-and-sets on it.
- **Compensation:** when a worker must block (in `join` it can't help, or in `managedBlock`), the pool may wake an idle worker or create a spare one, so that the number of *running* workers stays near the parallelism.
- **`ForkJoinPool.ManagedBlocker`:** an interface with `block()` and `isReleasable()`; passing one to `ForkJoinPool.managedBlock(b)` tells the pool "I'm about to block", so it can compensate.
- **Common pool:** `ForkJoinPool.commonPool()`, one per JVM, with parallelism CPUs − 1 by default (set with `-Djava.util.concurrent.ForkJoinPool.common.parallelism=N`); its threads are daemon threads named `ForkJoinPool.commonPool-worker-N`. Parallel streams and default `…Async` stages run in it.

## 3. The program: a model of one worker's deque, checked after every step
> **In one line:** check my rules for a worker's own queue against the real one over 1,000 random runs, then show it step by step in both modes, read the status word, and watch stealing, helping and compensation happen.
>
> **Picture:** a kitchen inspector with a camera over every spike.

```java
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

public class FjLab {
    static Field ARRAY, BASE, TOP, WQ, STATUS, CTL;                              // WorkQueue.array/base/top, ForkJoinWorkerThread.workQueue, ForkJoinTask.status, ForkJoinPool.ctl
    static List<Integer> ran = new ArrayList<>();                                // ids of tasks run, in order (section 1 runs on one worker thread only)

    static class T extends RecursiveAction {                                     // a task that only records that it ran
        final int id; T(int id) { this.id = id; }
        protected void compute() { ran.add(id); }
        public String toString() { return "t" + id; }
    }

    // ---------- reading the worker's own deque ----------
    static Object myQueue() throws Exception { return WQ.get(Thread.currentThread()); }
    static List<Integer> realQueue() throws Exception {                          // task ids from base (oldest) to top (newest), empty slots skipped
        Object q = myQueue(); Object[] a = (Object[]) ARRAY.get(q); int b = BASE.getInt(q), t = TOP.getInt(q); List<Integer> l = new ArrayList<>();
        for (int i = b; i < t; i++) { Object x = a[i & (a.length - 1)]; if (x != null) l.add(((T) x).id); }
        return l;
    }

    // ---------- my model of one worker's deque ----------
    static class Model {
        final boolean fifoAlways, lifoAlways, unforkAnywhere, joinPopsAbove, unforkAtBaseIfAsync, quiesceInForkOrder; final String name;
        final boolean async; final ArrayList<Integer> q = new ArrayList<>(); final Set<Integer> done = new HashSet<>(); final List<Integer> ran = new ArrayList<>();
        Model(String name, boolean async, boolean... b) { this.name = name; this.async = async; fifoAlways = b[0]; lifoAlways = b[1]; unforkAnywhere = b[2]; joinPopsAbove = b[3]; unforkAtBaseIfAsync = b[4]; quiesceInForkOrder = b[5]; }
        boolean takesFromBase() { return fifoAlways || (async && !lifoAlways); }  // the real rule: LIFO from the top, unless the pool is in asyncMode (FIFO from the base)
        void run(int id) { ran.add(id); done.add(id); }
        String step(String op, int id) {
            switch (op) {
                case "fork": q.add(id); return "-";
                case "invoke": run(id); return "-";
                case "peek": return q.isEmpty() ? "null" : "t" + (takesFromBase() ? q.get(0) : q.get(q.size() - 1));
                case "poll": { if (q.isEmpty()) return "null"; int x = takesFromBase() ? q.remove(0) : q.remove(q.size() - 1); run(x); return "t" + x; }
                case "unfork": {
                    int end = (unforkAtBaseIfAsync && async) ? 0 : q.size() - 1; boolean ok = !q.isEmpty() && (unforkAnywhere ? q.contains(id) : q.get(end) == id);
                    if (ok) { q.remove((Integer) id); run(id); } return "" + ok; }
                case "join": {
                    if (done.contains(id)) return "done";
                    if (joinPopsAbove) { while (true) { int x = q.remove(q.size() - 1); run(x); if (x == id) break; } }
                    else { q.remove((Integer) id); run(id); }
                    return "ran"; }
                case "quiesce": while (!q.isEmpty()) run((takesFromBase() && !quiesceInForkOrder) || quiesceInForkOrder ? q.remove(0) : q.remove(q.size() - 1)); return "-";
                default: return "" + q.size();                                   // count
            }
        }
    }

    // ---------- section 1: the random model check, run inside a one-worker pool ----------
    static int steps, forks, joins, unforks, polls, okUnforks, deepJoins; static int[] brokenRuns = new int[6]; static String[] firstFail = new String[6];
    static int disagreeRuns; static String firstReal;
    static class Driver extends RecursiveAction {
        final int seed; final boolean async; Driver(int s, boolean a) { seed = s; async = a; }
        protected void compute() {
            try {
                Random r = new Random(seed); ran.clear(); Model m = new Model("mine", async, false, false, false, false, false, false);
                Model[] bad = { new Model("b0", async, true, false, false, false, false, false), new Model("b1", async, false, true, false, false, false, false),
                                new Model("b2", async, false, false, true, false, false, false), new Model("b3", async, false, false, false, true, false, false),
                                new Model("b4", async, false, false, false, false, true, false), new Model("b5", async, false, false, false, false, false, true) };
                boolean[] badHit = new boolean[6]; boolean hit = false; Map<Integer, T> made = new HashMap<>(); int next = 0; int n = 1 + r.nextInt(40);
                String[] ops = { "fork", "fork", "fork", "fork", "invoke", "peek", "poll", "unfork", "unfork", "join", "join", "count", "quiesce" };
                for (int s = 0; s < n; s++) {
                    String op = ops[r.nextInt(ops.length)]; int id;
                    if (op.equals("fork") || op.equals("invoke")) id = next++; else id = made.isEmpty() ? -1 : r.nextInt(next);
                    if ((op.equals("unfork") || op.equals("join")) && !made.containsKey(id)) op = "count";   // only tasks that were forked
                    int before = ran.size(); String ret;
                    switch (op) {
                        case "fork": { T t = new T(id); made.put(id, t); t.fork(); ret = "-"; forks++; break; }
                        case "invoke": new T(id).invoke(); ret = "-"; break;
                        case "peek": { ForkJoinTask<?> t = peekNextLocalTask(); ret = String.valueOf(t); break; }
                        case "poll": { ForkJoinTask<?> t = pollNextLocalTask(); ret = String.valueOf(t); if (t != null) t.invoke(); polls++; break; }  // a polled task is run at once
                        case "unfork": { T t = made.get(id); boolean ok = t.tryUnfork(); if (ok) { t.invoke(); okUnforks++; } ret = "" + ok; unforks++; break; }
                        case "join": { T t = made.get(id); boolean d = t.isDone(); List<Integer> q0 = realQueue(); if (!d && q0.indexOf(id) != q0.size() - 1) deepJoins++;
                                       t.join(); ret = d ? "done" : "ran"; joins++; break; }
                        case "quiesce": helpQuiesce(); ret = "-"; break;
                        default: ret = "" + getQueuedTaskCount();
                    }
                    steps++;
                    String real = op + " t" + id + " -> " + ret + " ran " + ran.subList(before, ran.size()) + " queue " + realQueue();
                    String mine = m.step(op, id); List<Integer> mr = new ArrayList<>(m.ran.subList(Math.min(before, m.ran.size()), m.ran.size()));
                    String model = op + " t" + id + " -> " + mine + " ran " + mr + " queue " + m.q; m.ran.clear(); m.ran.addAll(ran);
                    if (!hit && !real.equals(model)) { hit = true; disagreeRuns++; if (firstReal == null) firstReal = "seed " + seed + ": real " + real + " | model " + model; }
                    for (int k = 0; k < 6; k++) {
                        if (badHit[k]) continue; int b0 = bad[k].ran.size(); String bm = bad[k].step(op, id);
                        String bs = op + " t" + id + " -> " + bm + " ran " + bad[k].ran.subList(b0, bad[k].ran.size()) + " queue " + bad[k].q;
                        if (!bs.equals(real)) { badHit[k] = true; brokenRuns[k]++; if (firstFail[k] == null) firstFail[k] = "seed " + seed + " (" + (async ? "asyncMode" : "LIFO") + ") step " + (s + 1) + ": real `" + real + "`, broken `" + bs + "`"; }
                    }
                }
                helpQuiesce(); ran.clear();
            } catch (Exception e) { throw new RuntimeException(e); }
        }
    }

    // ---------- section 2: step by step on one worker ----------
    static String slots() throws Exception { Object q = myQueue(); return "base " + BASE.getInt(q) + ", top " + TOP.getInt(q) + ", capacity " + ((Object[]) ARRAY.get(q)).length + ", queue (base..top) " + realQueue(); }
    static class Walk extends RecursiveAction {
        final boolean async; Walk(boolean a) { async = a; }
        protected void compute() {
            try {
                String mode = async ? "asyncMode (FIFO)" : "default (LIFO)"; ran.clear(); T[] t = new T[5];
                System.out.println("  [" + mode + "] fresh queue: " + slots());
                for (int i = 0; i < 5; i++) { t[i] = new T(i); t[i].fork(); }
                System.out.println("  after fork t0..t4: " + slots() + "; getQueuedTaskCount " + getQueuedTaskCount());
                System.out.println("  peekNextLocalTask " + peekNextLocalTask() + "; t0.tryUnfork() " + t[0].tryUnfork() + "; t4.tryUnfork() " + t[4].tryUnfork() + " -> " + realQueue());
                ForkJoinTask<?> p = pollNextLocalTask(); System.out.println("  pollNextLocalTask " + p + " -> " + realQueue());
                t[2].join(); System.out.println("  t2.join() ran " + ran + " -> " + realQueue() + " (t2 taken out of the middle)");
                ran.clear(); helpQuiesce(); System.out.println("  helpQuiesce ran " + ran + " -> " + realQueue());
            } catch (Exception e) { throw new RuntimeException(e); }
        }
    }
    static class Grow extends RecursiveAction {
        protected void compute() {
            try { List<String> l = new ArrayList<>(); int last = ((Object[]) ARRAY.get(myQueue())).length; l.add("empty: " + last);
                for (int i = 1; i <= 1100; i++) { new T(i).fork(); int c = ((Object[]) ARRAY.get(myQueue())).length; if (c != last) { l.add("after task " + i + ": " + c); last = c; } }
                System.out.println("  capacity " + String.join(", ", l) + "; queued " + getQueuedTaskCount()); helpQuiesce(); ran.clear();
            } catch (Exception e) { throw new RuntimeException(e); }
        }
    }

    static String bits(int s) { return String.format("0x%08X", s) + " (" + ((s & 0x80000000) != 0 ? "DONE" : "not done") + ((s & 0x10000) != 0 ? " ABNORMAL" : "") + ((s & 0x20000) != 0 ? " THROWN" : "") + ")"; }
    static String name() { return Thread.currentThread().getName().replaceAll("\\d+$", "N").replaceAll("Pool-\\d+-", "Pool-K-"); }
    static volatile Throwable original; static volatile boolean flag;

    public static void main(String[] args) throws Exception {
        try {
            Class<?> wq = Class.forName("java.util.concurrent.ForkJoinPool$WorkQueue");
            ARRAY = wq.getDeclaredField("array"); BASE = wq.getDeclaredField("base"); TOP = wq.getDeclaredField("top");
            WQ = ForkJoinWorkerThread.class.getDeclaredField("workQueue"); STATUS = ForkJoinTask.class.getDeclaredField("status"); CTL = ForkJoinPool.class.getDeclaredField("ctl");
            for (Field f : new Field[] { ARRAY, BASE, TOP, WQ, STATUS, CTL }) f.setAccessible(true);
        } catch (RuntimeException e) { System.out.println("run with --add-opens java.base/java.util.concurrent=ALL-UNNAMED (" + e.getClass().getSimpleName() + ")"); return; }

        System.out.println("== 1. my model of a worker's deque vs the real one: 1,000 random runs on a 1-worker pool ==");
        ForkJoinPool lifo = new ForkJoinPool(1), fifo = new ForkJoinPool(1, ForkJoinPool.defaultForkJoinWorkerThreadFactory, null, true);
        for (int seed = 1; seed <= 1000; seed++) (seed % 2 == 0 ? fifo : lifo).invoke(new Driver(seed, seed % 2 == 0));
        System.out.printf("my model disagreed in %d of 1,000 runs (500 LIFO, 500 asyncMode); %,d steps: %,d forks, %,d polls, %,d tryUnforks (%,d true), %,d joins (%,d of a task not on top)%n",
                disagreeRuns, steps, forks, polls, unforks, okUnforks, joins, deepJoins);
        if (firstReal != null) System.out.println("first disagreement: " + firstReal);
        String[] bn = { "the owner takes from the base (FIFO) in LIFO mode too", "asyncMode changes nothing for the owner", "tryUnfork removes the task wherever it is",
                        "join of a deeper task first runs every task above it", "in asyncMode tryUnfork checks the base end", "helpQuiesce runs the queue in fork order" };
        for (int k = 0; k < 6; k++) System.out.printf("  broken: %-55s disagreed in %3d runs; first: %s%n", bn[k], brokenRuns[k], firstFail[k]);

        System.out.println("== 2. step by step on one worker ==");
        lifo.invoke(new Walk(false)); fifo.invoke(new Walk(true));
        ForkJoinPool g = new ForkJoinPool(1); g.invoke(new Grow()); g.shutdown();

        System.out.println("== 3. the status word and exceptions ==");
        lifo.invoke(new RecursiveAction() { protected void compute() { try {
            T a = new T(1); System.out.println("  new task: " + bits(STATUS.getInt(a)));
            a.invoke(); System.out.println("  completed normally: " + bits(STATUS.getInt(a)));
            RecursiveAction bad = new RecursiveAction() { protected void compute() { throw new IllegalStateException("boom"); } };
            try { bad.invoke(); } catch (IllegalStateException e) { System.out.println("  threw: " + bits(STATUS.getInt(bad)) + "; invoke() on the same thread rethrew the original (cause " + e.getCause() + ")"); }
            T c = new T(2); System.out.println("  cancel(true) on a new task: " + c.cancel(true) + "; " + bits(STATUS.getInt(c)) + "; isCancelled " + c.isCancelled() + ", isCompletedAbnormally " + c.isCompletedAbnormally());
            ran.clear(); } catch (Exception e) { throw new RuntimeException(e); } } });
        ForkJoinTask<?> far = lifo.submit(() -> { IllegalStateException e = new IllegalStateException("far"); original = e; throw e; });
        try { far.join(); } catch (IllegalStateException e) {
            System.out.println("  join() from main of a task that threw on a worker: a new " + e.getClass().getSimpleName() + " (same object " + (e == original) + "), whose cause is the original (same object " + (e.getCause() == original) + ")"); }
        try { far.get(); } catch (ExecutionException e) { System.out.println("  get(): ExecutionException whose cause is that copy (" + (e.getCause().getCause() == original) + "); getException() is the copy too (" + (far.getException().getCause() == original) + ")"); }

        System.out.println("== 4. stealing, helping, compensating ==");
        List<String> log = Collections.synchronizedList(new ArrayList<>());
        ForkJoinPool two = new ForkJoinPool(2);
        two.invoke(new RecursiveAction() { protected void compute() {
            String A = Thread.currentThread().getName(); List<RecursiveAction> ts = new ArrayList<>();
            for (int i = 0; i < 4; i++) { int k = i; RecursiveAction t = new RecursiveAction() { protected void compute() { log.add("s" + k + (Thread.currentThread().getName().equals(A) ? "@owner" : "@thief")); } }; ts.add(t); t.fork(); }
            while (!ts.stream().allMatch(ForkJoinTask::isDone)) Thread.onSpinWait(); } });   // the owner spins instead of popping: only the thief can run them
        System.out.println("  owner forked s0..s3 and spun; the other worker ran " + log + "; getStealCount " + two.getStealCount()); log.clear();
        two.invoke(new RecursiveAction() { protected void compute() {
            String A = Thread.currentThread().getName(); String[] B = new String[1]; flag = false;
            RecursiveAction big = new RecursiveAction() { protected void compute() { B[0] = Thread.currentThread().getName(); List<RecursiveAction> cs = new ArrayList<>();
                for (int i = 0; i < 4; i++) { int k = i; RecursiveAction c = new RecursiveAction() { protected void compute() { String w = Thread.currentThread().getName(); log.add("c" + k + (w.equals(A) ? "@A" : w.equals(B[0]) ? "@B" : "@other")); } }; cs.add(c); c.fork(); }
                flag = true; while (!cs.stream().allMatch(ForkJoinTask::isDone)) Thread.onSpinWait(); log.add("big@" + (B[0].equals(A) ? "A" : "B")); } };
            big.fork(); while (!flag) Thread.onSpinWait(); big.join(); } });   // wait until the thief is inside big and has forked its children, then join
        System.out.println("  A forked big, B stole it and forked c0..c3 then spun; A's big.join() ran " + log + "; pool size " + two.getPoolSize()); two.shutdown();
        for (boolean managed : new boolean[] { true, false }) {
            ForkJoinPool p = new ForkJoinPool(2); CountDownLatch gate = new CountDownLatch(1), in = new CountDownLatch(2); List<ForkJoinTask<?>> ts = new ArrayList<>();
            for (int i = 0; i < 2; i++) ts.add(p.submit(() -> { in.countDown(); try {
                if (managed) ForkJoinPool.managedBlock(new ForkJoinPool.ManagedBlocker() { public boolean block() throws InterruptedException { gate.await(); return true; } public boolean isReleasable() { return gate.getCount() == 0; } });
                else gate.await(); } catch (InterruptedException e) { } }));
            in.await(); ForkJoinTask<?> opener = p.submit(gate::countDown);
            try { opener.get(500, TimeUnit.MILLISECONDS); System.out.println("  2 workers blocked " + (managed ? "in managedBlock" : "in plain await") + ": the gate-opening task ran; pool size " + p.getPoolSize()); }
            catch (TimeoutException e) { System.out.println("  2 workers blocked " + (managed ? "in managedBlock" : "in plain await") + ": the gate-opening task did not run in 500 ms; pool size " + p.getPoolSize() + " (I opened the gate from main)"); gate.countDown(); }
            for (ForkJoinTask<?> t : ts) t.join(); p.shutdown();
        }
        ForkJoinPool three = new ForkJoinPool(3); long c0 = CTL.getLong(three); CountDownLatch go = new CountDownLatch(1), in3 = new CountDownLatch(3);
        for (int i = 0; i < 3; i++) three.submit(() -> { in3.countDown(); try { go.await(); } catch (InterruptedException e) { } });
        in3.await(); long c1 = CTL.getLong(three); go.countDown(); while (three.getActiveThreadCount() > 0) Thread.sleep(5); Thread.sleep(100); long c2 = CTL.getLong(three);
        System.out.printf("  ctl of a 3-worker pool: fresh RC %d TC %d; 3 busy RC %d TC %d; all idle RC %d TC %d, idle-stack top non-zero %b%n", (short) (c0 >>> 48), (short) (c0 >>> 32), (short) (c1 >>> 48), (short) (c1 >>> 32), (short) (c2 >>> 48), (short) (c2 >>> 32), (c2 & 0xffffffffL) != 0);
        three.shutdown();
        ForkJoinPool cp = ForkJoinPool.commonPool();
        System.out.println("  common pool: parallelism " + cp.getParallelism() + " on " + Runtime.getRuntime().availableProcessors() + " CPUs, asyncMode " + cp.getAsyncMode() + "; a common-pool thread is daemon: " + cp.submit(() -> Thread.currentThread().isDaemon()).join() + ", named " + cp.submit(FjLab::name).join());
        lifo.shutdown(); fifo.shutdown();
    }
}
```

Real output (JDK 21):

```text
== 1. my model of a worker's deque vs the real one: 1,000 random runs on a 1-worker pool ==
my model disagreed in 0 of 1,000 runs (500 LIFO, 500 asyncMode); 20,505 steps: 6,373 forks, 1,558 polls, 2,170 tryUnforks (489 true), 2,213 joins (389 of a task not on top)
  broken: the owner takes from the base (FIFO) in LIFO mode too   disagreed in 322 runs; first: seed 1 (LIFO) step 18: real `quiesce t8 -> - ran [8, 7, 6, 4] queue []`, broken `quiesce t8 -> - ran [4, 6, 7, 8] queue []`
  broken: asyncMode changes nothing for the owner                 disagreed in 315 runs; first: seed 2 (asyncMode) step 20: real `quiesce t1 -> - ran [2, 4, 5, 8] queue []`, broken `quiesce t1 -> - ran [8, 5, 4, 2] queue []`
  broken: tryUnfork removes the task wherever it is               disagreed in 240 runs; first: seed 12 (asyncMode) step 10: real `unfork t1 -> false ran [] queue [1, 2, 3]`, broken `unfork t1 -> true ran [1] queue [2, 3]`
  broken: join of a deeper task first runs every task above it    disagreed in 279 runs; first: seed 4 (asyncMode) step 23: real `join t7 -> ran ran [7] queue [4, 5, 6, 8, 9]`, broken `join t7 -> ran ran [9, 8, 7] queue [4, 5, 6]`
  broken: in asyncMode tryUnfork checks the base end              disagreed in 143 runs; first: seed 12 (asyncMode) step 10: real `unfork t1 -> false ran [] queue [1, 2, 3]`, broken `unfork t1 -> true ran [1] queue [2, 3]`
  broken: helpQuiesce runs the queue in fork order                disagreed in 201 runs; first: seed 1 (LIFO) step 18: real `quiesce t8 -> - ran [8, 7, 6, 4] queue []`, broken `quiesce t8 -> - ran [4, 6, 7, 8] queue []`
== 2. step by step on one worker ==
  [default (LIFO)] fresh queue: base 104, top 104, capacity 64, queue (base..top) []
  after fork t0..t4: base 104, top 109, capacity 64, queue (base..top) [0, 1, 2, 3, 4]; getQueuedTaskCount 5
  peekNextLocalTask t4; t0.tryUnfork() false; t4.tryUnfork() true -> [0, 1, 2, 3]
  pollNextLocalTask t3 -> [0, 1, 2]
  t2.join() ran [2] -> [0, 1] (t2 taken out of the middle)
  helpQuiesce ran [1, 0] -> []
  [asyncMode (FIFO)] fresh queue: base 1635, top 1635, capacity 64, queue (base..top) []
  after fork t0..t4: base 1635, top 1640, capacity 64, queue (base..top) [0, 1, 2, 3, 4]; getQueuedTaskCount 5
  peekNextLocalTask t0; t0.tryUnfork() false; t4.tryUnfork() true -> [0, 1, 2, 3]
  pollNextLocalTask t0 -> [1, 2, 3]
  t2.join() ran [2] -> [1, 3] (t2 taken out of the middle)
  helpQuiesce ran [1, 3] -> []
  capacity empty: 64, after task 64: 256, after task 256: 1024, after task 1024: 4096; queued 1100
== 3. the status word and exceptions ==
  new task: 0x00000000 (not done)
  completed normally: 0x80000000 (DONE)
  threw: 0x80030000 (DONE ABNORMAL THROWN); invoke() on the same thread rethrew the original (cause null)
  cancel(true) on a new task: true; 0x80010000 (DONE ABNORMAL); isCancelled true, isCompletedAbnormally true
  join() from main of a task that threw on a worker: a new IllegalStateException (same object false), whose cause is the original (same object true)
  get(): ExecutionException whose cause is that copy (true); getException() is the copy too (true)
== 4. stealing, helping, compensating ==
  owner forked s0..s3 and spun; the other worker ran [s0@thief, s1@thief, s2@thief, s3@thief]; getStealCount 5
  A forked big, B stole it and forked c0..c3 then spun; A's big.join() ran [c0@A, c1@A, c2@A, c3@A, big@B]; pool size 2
  2 workers blocked in managedBlock: the gate-opening task ran; pool size 3
  2 workers blocked in plain await: the gate-opening task did not run in 500 ms; pool size 2 (I opened the gate from main)
  ctl of a 3-worker pool: fresh RC 0 TC 0; 3 busy RC 3 TC 3; all idle RC 0 TC 3, idle-stack top non-zero true
  common pool: parallelism 7 on 8 CPUs, asyncMode false; a common-pool thread is daemon: true, named ForkJoinPool.commonPool-worker-N
```

**What the output shows:**
- **The model check (1):** my rules agreed with the real queue after every step of all 1,000 runs: 6,373 forks, 1,558 polls, 2,170 `tryUnfork`s (489 of which worked) and 2,213 joins, 389 of them on a task that was *not* on top of the queue. Each broken rule set failed in hundreds of runs:

  | Broken rule set | Runs that disagreed (of 1,000) | The real rule |
  |---|---|---|
  | the owner takes from the base (FIFO) in LIFO mode too | 322 | in a normal pool the owner pops at `top`: `helpQuiesce` ran `[8, 7, 6, 4]`, newest first |
  | `asyncMode` changes nothing for the owner | 315 | with `asyncMode` the owner takes from `base`: `helpQuiesce` ran `[2, 4, 5, 8]`, oldest first |
  | `tryUnfork` removes the task wherever it is | 240 | `tryUnfork` works only for the task on `top`; for t1 at the bottom of `[1, 2, 3]` it returned `false` |
  | join of a deeper task first runs every task above it | 279 | `join` takes the task out of the middle and runs only it: `join t7` on `[4, 5, 6, 7, 8, 9]` ran `[7]` and left `[4, 5, 6, 8, 9]` |
  | in `asyncMode`, `tryUnfork` checks the base end | 143 | `tryUnfork` checks `top` in both modes |
  | `helpQuiesce` runs the queue in fork order | 201 | it runs the queue in the order the owner pops: newest first in a normal pool |

- **Step by step (2):** after five forks, `base` and `top` are 5 apart and the capacity is 64. In LIFO mode `peek` shows t4 and `poll` takes t3 (t4 was un-forked first); in `asyncMode` both look at t0. In both modes `tryUnfork` works for t4 (top) and not for t0, and `t2.join()` took t2 out of the middle and ran only t2.
- **Capacity:** a fresh queue's array has 64 slots; it grew to 256 when the 64th task was pushed, then to 1,024 at the 256th and 4,096 at the 1,024th. So it grew 4 times each time here, and only when full; I didn't see it shrink. (On older JDKs the starting size was 8,192 and growth was doubling, as I know it; read your JDK, don't memorise one number.)
- **Status (3):** a new task is `0`; a finished one `0x80000000` (negative, so "done" is the test `status < 0`); a failed one `0x80030000` (DONE, ABNORMAL, THROWN); a cancelled one `0x80010000` (DONE, ABNORMAL, no THROWN). `cancel(true)` on a task that never started just marks it; like `CompletableFuture`, it doesn't interrupt anyone.
- **Exceptions across threads:** `invoke()` on the same thread rethrew the original exception. But `join()` from `main` of a task that threw on a worker threw a **new** `IllegalStateException` whose cause is the original; `get()` threw an `ExecutionException` around that copy, and `getException()` returned the copy too. The pool makes the copy (by reflection, with the original as cause, as I know it) so that the stack trace also shows where you joined. When you log it, print the cause too.
- **Stealing (4):** the owner forked s0..s3 and spun without popping; the other worker took them **oldest first**, s0, s1, s2, s3: a thief takes from `base`. `getStealCount` said 5: the four tasks plus, as I read it, the first task, which a worker also took from the pool's shared submission queue. The JDK counts steals per queue and adds them to the pool's total lazily, so treat the number as an estimate.
- **Helping:** worker A forked `big`; worker B stole it, forked c0..c3 into **its own** queue and spun. A's `big.join()` did not sleep: A ran c0, c1, c2 and c3, taking them oldest first from B's queue, and `big` itself finished on B. The pool never grew (size 2).
- **Compensation:** two workers of a 2-worker pool blocked waiting for a gate that only a third task opens. With `ForkJoinPool.managedBlock`, the pool added a spare thread (size 3) and the third task ran. With a plain `gate.await()`, the pool didn't know they were blocked: the third task sat in the queue for 500 ms, and only my opening the gate from `main` ended it. That is the classic "parallel stream frozen by a blocking call" bug in miniature.
- **`ctl`:** a fresh 3-worker pool has no threads (`RC 0 TC 0`): workers are created lazily. With 3 busy tasks: 3 running, 3 total. When all went idle: 0 running, 3 total, and the low half points to the idle stack.
- **The common pool:** parallelism 7 on 8 CPUs, LIFO, daemon threads (so they don't keep the JVM alive; a `main` that returns while common-pool work is pending just exits).

## 4. What fork and join cost, and what a threshold does, timed
> **In one line:** a fork and join of an empty task cost about 28.3–34.2 ns against 8.0–9.6 ns for `invoke`; the split-in-half sum of 16 million ints took 0.50–0.68 ms on 8 workers at a threshold of 100,000, against 2.31–3.12 ms for the plain loop (3.7–5.5 times faster), and tiny tasks (threshold 100, 262,144 leaves) made one worker 3.8–5.0 times slower than the plain loop.
>
> **Picture:** splitting a pile of paperwork among cooks pays only when each slice is worth the walk to hand it over.

```java
import java.util.*;
import java.util.concurrent.*;

public class FjTimed {
    static final int N = 16_000_000; static final int[] DATA = new int[N];
    static class Empty extends RecursiveAction { protected void compute() { } }
    static class Sum extends RecursiveTask<Long> {                               // the classic split-in-half sum
        final int lo, hi, th; Sum(int lo, int hi, int th) { this.lo = lo; this.hi = hi; this.th = th; }
        protected Long compute() {
            if (hi - lo <= th) { long s = 0; for (int i = lo; i < hi; i++) s += DATA[i]; return s; }
            int mid = (lo + hi) >>> 1; Sum left = new Sum(lo, mid, th); left.fork();     // fork one half,
            long right = new Sum(mid, hi, th).compute();                               // compute the other here,
            return right + left.join();                                                // then join the forked one
        }
    }
    static long sink;
    static double forkJoinPair(ForkJoinPool p, int n) {                          // one worker: fork then join the same task (the owner pops it back)
        return p.invoke(new RecursiveTask<Double>() { protected Double compute() {
            long t0 = System.nanoTime(); for (int i = 0; i < n; i++) { Empty e = new Empty(); e.fork(); e.join(); } return (System.nanoTime() - t0) / (double) n; } });
    }
    static double invokeOnly(ForkJoinPool p, int n) {
        return p.invoke(new RecursiveTask<Double>() { protected Double compute() {
            long t0 = System.nanoTime(); for (int i = 0; i < n; i++) new Empty().invoke(); return (System.nanoTime() - t0) / (double) n; } });
    }
    static double seq() { long t0 = System.nanoTime(); long s = 0; for (int i = 0; i < N; i++) s += DATA[i]; sink += s; return (System.nanoTime() - t0) / 1e6; }
    static double par(ForkJoinPool p, int th) { long t0 = System.nanoTime(); sink += p.invoke(new Sum(0, N, th)); return (System.nanoTime() - t0) / 1e6; }
    static double avg(java.util.function.DoubleSupplier f) { double s = 0; for (int r = 0; r < 8; r++) { double v = f.getAsDouble(); if (r >= 3) s += v; } return s / 5; }   // 8 runs, mean of the last 5

    public static void main(String[] a) {
        Random r = new Random(88); for (int i = 0; i < N; i++) DATA[i] = r.nextInt(100);
        long expect = 0; for (int x : DATA) expect += x;
        ForkJoinPool one = new ForkJoinPool(1), eight = new ForkJoinPool(8), common = ForkJoinPool.commonPool();
        System.out.printf("fork() then join() of an empty task on one worker: %.1f ns; invoke() of it: %.1f ns%n", avg(() -> forkJoinPair(one, 1_000_000)), avg(() -> invokeOnly(one, 1_000_000)));
        System.out.printf("sum of %,d ints, plain loop: %.2f ms%n", N, avg(FjTimed::seq));
        for (int th : new int[] { 100, 1_000, 10_000, 100_000, 1_000_000, 4_000_000 })
            System.out.printf("threshold %,9d (%,7d leaves): 8-worker pool %.2f ms, common pool (7) %.2f ms, 1-worker pool %.2f ms%n", th, leaves(N, th), avg(() -> par(eight, th)), avg(() -> par(common, th)), avg(() -> par(one, th)));
        boolean ok = eight.invoke(new Sum(0, N, 1000)) == expect && common.invoke(new Sum(0, N, 100)) == expect && one.invoke(new Sum(0, N, 4_000_000)) == expect;
        System.out.println("check: every pool and threshold gave the plain loop's sum: " + ok + " (" + (sink != 0) + ")");
        one.shutdown(); eight.shutdown();
    }
    static int leaves(int n, int th) { return n <= th ? 1 : leaves(n / 2, th) + leaves(n - n / 2, th); }
}
```

Real output (JDK 21):

```text
fork() then join() of an empty task on one worker: 28.3 ns; invoke() of it: 8.0 ns
sum of 16,000,000 ints, plain loop: 2.31 ms
threshold       100 (262,144 leaves): 8-worker pool 5.88 ms, common pool (7) 2.53 ms, 1-worker pool 11.26 ms
threshold     1,000 ( 16,384 leaves): 8-worker pool 0.72 ms, common pool (7) 0.75 ms, 1-worker pool 4.12 ms
threshold    10,000 (  2,048 leaves): 8-worker pool 0.76 ms, common pool (7) 0.57 ms, 1-worker pool 3.11 ms
threshold   100,000 (    256 leaves): 8-worker pool 0.62 ms, common pool (7) 0.53 ms, 1-worker pool 3.05 ms
threshold 1,000,000 (     16 leaves): 8-worker pool 1.03 ms, common pool (7) 0.61 ms, 1-worker pool 3.05 ms
threshold 4,000,000 (      4 leaves): 8-worker pool 1.35 ms, common pool (7) 1.31 ms, 1-worker pool 3.03 ms
check: every pool and threshold gave the plain loop's sum: true (true)
```

**What the numbers say (ranges over 7 runs):**
- **Fork + join on one worker:** 28.3–34.2 ns per pair (push, pop it back, run it, mark it done) against 8.0–9.6 ns for `invoke` (just run and mark done): 3.4–3.9 times more, but still only tens of nanoseconds. A leaf should do at least a few microseconds of work so that this is noise.
- **Thresholds on 8 workers:** 100 → 2.27–9.36 ms (262,144 leaves: the bookkeeping swamps the work; this case also swung the most between runs, with 8 workers on 8 shared CPUs); 1,000 → 0.72–1.08 ms; 10,000 → 0.56–0.91 ms; 100,000 → 0.50–0.68 ms (256 leaves); 1,000,000 → 0.64–1.03 ms; 4,000,000 → 0.86–1.35 ms (only 4 leaves for 8 workers: half the workers have nothing to do).
- **The common pool (7 workers)** behaved about the same: 0.53–0.86 ms at 100,000.
- **One worker** shows the pure overhead: 11.16–12.01 ms at threshold 100, 2.98–3.55 ms at 100,000, against 2.31–3.12 ms for the plain loop. With big leaves the overhead disappears; the plain loop is a little faster because its single loop gets vectorised by the JIT as one piece.
- **The rule of thumb that matches:** aim for leaves of roughly 10,000–1,000,000 simple operations (100,000 was best here), and for many more leaves than workers (here 256 leaves for 8 workers); then stealing balances the load.
- Every pool and threshold gave the same sum as the plain loop.

## 5. Patterns in production practice
> **In one line:** use the pool for CPU-bound divide-and-conquer, keep blocking out of it (or tell it with `managedBlock`), pick a threshold by measuring, and fork one half while computing the other.
>
> **Picture:** the kitchen's standing orders.

- **The split pattern:** `left.fork(); right = rightTask.compute(); return right + left.join();` (or `invokeAll(left, right)`). Fork one, compute the other yourself, join last. Forking both and joining both wastes the current thread's turn; joining before computing makes it serial.
- **Join in reverse order of forking** when you fork several: the last forked is on top and gets popped back cheaply; joining the first forked may find it stolen.
- **CPU-bound only:** blocking I/O in a fork/join task (or in a parallel stream, or a default `…Async` stage) holds one of the common pool's 7 threads. If you must block, wrap it in a `ManagedBlocker` so the pool can add a spare, or better, run it on your own executor or on virtual threads (backend [Day 26](day-26-performance-pools-virtual-threads.md)).
- **Your own pool for isolation:** `new ForkJoinPool(n)` and `pool.submit(() -> list.parallelStream()...).get()` runs the stream's tasks in that pool (a known, widely used trick; as I know it, the stream uses the pool of the worker thread it starts on). Shut your pool down when done, so its idle threads don't linger until the keep-alive ends (`DEFAULT_KEEPALIVE` read as 60,000 ms).
- **`asyncMode = true` for event-style work** that is never joined (message handlers, actors): tasks then run in about the order they arrived. As I know it, the JDK's default scheduler for virtual threads is a `ForkJoinPool` in `asyncMode`.
- **Measure the threshold** with your data and your CPU count, as in section 4; `getSurplusQueuedTaskCount() > 3` is an adaptive alternative some code uses ("split while my queue has few spare tasks").
- **Watch it:** `pool.toString()` shows parallelism, size, active, running, steals, queued tasks and submissions; `getQueuedTaskCount`, `getQueuedSubmissionCount` and `getActiveThreadCount` give the same numbers for metrics. A thread dump with all workers in `WAITING` inside your code and a growing submission count means something blocked them.

## 6. Java built-ins used today, explained
> **In one line:** the pool, its tasks, the protected queue helpers, the blocker interface, and the private fields read by reflection.
>
> **Picture:** the kitchen's equipment list.

- **`ForkJoinPool(parallelism, factory, handler, asyncMode)`**, `new ForkJoinPool(n)`, `ForkJoinPool.commonPool()`, `getCommonPoolParallelism()`, `invoke(task)` (run and wait), `submit(task)` (returns the task as a `Future`), `execute(task)` (no result), `shutdown()`, `awaitQuiescence`, `getParallelism`, `getPoolSize`, `getActiveThreadCount`, `getRunningThreadCount`, `getStealCount`, `getQueuedTaskCount`, `getQueuedSubmissionCount`, `getAsyncMode`, `isQuiescent`.
- **`ForkJoinTask<V>`**: `fork`, `join`, `invoke`, `invokeAll(a, b)` and `invokeAll(tasks...)`, `get` (checked exceptions, from `Future`), `isDone`, `isCompletedNormally`, `isCompletedAbnormally`, `getException`, `cancel`, `tryUnfork`, `quietlyJoin` (join without throwing). Protected static: `peekNextLocalTask`, `pollNextLocalTask`, `pollTask`, `getQueuedTaskCount`, `getSurplusQueuedTaskCount`, `helpQuiesce`.
- **`RecursiveTask<V>`** (override `V compute()`), **`RecursiveAction`** (override `void compute()`), **`CountedCompleter<T>`** (completion by pending counts instead of joins; used inside parallel streams).
- **`ForkJoinPool.managedBlock(ManagedBlocker)`**: calls `isReleasable()`, and if needed lets the pool compensate, then calls `block()` until it returns `true`.
- **A simple equivalent of the owner's side of the deque** (no thieves, no memory fences), to show the index arithmetic:
  ```java
  Object[] a = new Object[64]; int base = 0, top = 0;                         // capacity: a power of two
  void push(Object t) { if (top - base == a.length) grow(); a[top & (a.length - 1)] = t; top++; }        // O(1) amortised
  Object pop()  { if (top == base) return null; top--; Object t = a[top & (a.length - 1)]; a[top & (a.length - 1)] = null; return t; }   // LIFO, O(1)
  Object steal(){ if (top == base) return null; Object t = a[base & (a.length - 1)]; a[base & (a.length - 1)] = null; base++; return t; } // FIFO, O(1); the real one does this with a CAS on the slot
  void grow() { Object[] b = new Object[a.length * 4]; for (int i = base; i < top; i++) b[i & (b.length - 1)] = a[i & (a.length - 1)]; a = b; }  // O(n), rare: x4 as measured
  ```
  Time: push, pop and steal O(1) (push amortised); taking a task out of the middle in `join` is O(queue length) (it shifts the tasks above it, as I know it). Space: O(capacity) per worker.
- **Reflection with `--add-opens java.base/java.util.concurrent=ALL-UNNAMED`:** for `setAccessible(true)` on the private fields; otherwise `InaccessibleObjectException`.

## 7. Common mistakes
> **In one line:** blocking inside tasks, forking everything and joining in the wrong order, and tasks too small or too few.
>
> **Picture:** the kitchen's complaint file.

1. **Blocking I/O or `latch.await()` inside a fork/join task or parallel stream:** section 3 froze a 2-worker pool for 500 ms with exactly this. Use `managedBlock` or another executor.
2. **`left.fork(); right.fork(); left.join(); right.join();`** the current thread does nothing between forks and joins; compute one half yourself.
3. **`left.fork(); left.join(); right.compute();`** joins immediately, so it runs serially with extra overhead.
4. **Joining in fork order when you forked many:** the first forked is at the bottom and may be stolen; join the last forked first.
5. **A threshold of 1 or 100:** 262,144 tasks made one worker 3.8–5.0 times slower than the plain loop.
6. **Too few leaves:** threshold 4,000,000 gave 4 leaves for 8 workers.
7. **Logging only `e.getMessage()` of a joined exception:** the joined one is a copy; its cause holds the original stack trace.
8. **Expecting `cancel(true)` to stop a running task:** it marks the task; check `isCancelled()` in long loops yourself.
9. **Assuming the common pool has as many threads as CPUs:** it has CPUs − 1 (7 here), and on a 1- or 2-CPU container that can be 1 or less (as I know it, `…Async` then uses a new thread per task).
10. **Sharing mutable state between subtasks:** tasks run on different threads; combine results through return values (Day 67's lost updates).

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the kitchen inspector's form.

- [ ] The work is CPU-bound; anything that blocks is in a `ManagedBlocker` or on another executor.
- [ ] Each task forks one half and computes the other; joins happen last, newest fork first.
- [ ] The threshold was measured; there are many more leaves than workers.
- [ ] Subtasks share no mutable state; results combine through return values.
- [ ] Exceptions are logged with their cause chain.
- [ ] A dedicated pool is shut down; work that must not compete with parallel streams doesn't use the common pool.
- [ ] Event-style tasks that are never joined run in an `asyncMode` pool, or a plain executor.
- [ ] Container CPU limits are known, since they set the common pool's size.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the kitchen's FAQ.

1. **What is work stealing?** Each worker has its own deque; it pushes and pops at the top, and an idle worker steals from the bottom of another's deque with a compare-and-set. Owners rarely contend, and thieves take the oldest, usually biggest, tasks.
2. **Why LIFO for the owner and FIFO for thieves?** LIFO keeps the owner on the most recent, smallest, cache-hot piece and the queue short; FIFO gives a thief the biggest piece, so steals are few.
3. **What does `join` do if the task isn't done?** If it's in my own queue, take it out (even from the middle) and run it; if it was stolen, help by stealing from the thief's queue; if I must block, the pool may add or wake a worker to compensate.
4. **What's `asyncMode`?** Owners take from the bottom too (FIFO); for event-style tasks that are never joined.
5. **Why can a blocking call freeze a fork/join pool?** The pool can't see a plain blocking call, so it doesn't add a thread; with every worker blocked, queued tasks never run. `managedBlock` tells it.
6. **How big is the common pool?** CPUs − 1 by default (7 on 8 CPUs), daemon threads; change it with the system property `java.util.concurrent.ForkJoinPool.common.parallelism`.
7. **How does a fork/join task store its state?** A `volatile int status`: negative (DONE bit) once finished, plus ABNORMAL and THROWN bits; the exception is kept aside.
8. **Why is the exception from `join` different from the one thrown?** When it was thrown on another thread, `join` throws a new instance of the same type with the original as the cause, so both stack traces are visible.
9. **How do you pick a threshold?** Measure; here 100,000 ints per leaf was best (0.50–0.68 ms) with 10,000 and 1,000,000 close behind, 100 took 2.27–9.36 ms, and 4 leaves left half the 8 workers idle (0.86–1.35 ms).
10. **`ForkJoinPool` vs `ThreadPoolExecutor`?** One deque per worker with stealing and helping joins, for many small, recursive, CPU-bound tasks; versus one shared queue for independent tasks, often blocking ones.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the kitchen's incident log.

1. **"Every parallel stream in the service stalls for seconds at a time."** Some code does blocking I/O inside a parallel stream or a default `supplyAsync`, holding the 7 common-pool threads; move it to its own executor.
2. **"Our recursive task is slower than the loop."** The threshold is tiny (hundreds of thousands of tasks); raise it until leaves do microseconds of work, as in section 4.
3. **"Only 2 of 16 cores are busy during the parallel job."** Too few leaves (or the split is uneven); lower the threshold or split by count, not by a fixed data boundary.
4. **"The error log shows the exception without the line in our task."** You logged the joined copy's message; log the whole chain (`e.getCause()`).
5. **"The job runs fine on laptops and hangs in a 2-CPU container."** The common pool has 1 worker there; a task that joins work needing another blocked thread, or any blocking call, now stalls everything; use a sized pool of your own.
6. **"A message handler pool processes old messages late under load."** It's a LIFO pool: newer tasks keep being popped first; use `asyncMode = true` or a FIFO executor.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the cook's training day and pocket card.

- **Practice:** [Day 88 practice problems](day-88-practice-problems.md): 12 Java problems on a worker's deque, owner and thief ends, `asyncMode`, `tryUnfork`, `join` out of the middle, the queue's growth, the status word, split thresholds and leaf counts, a schedule of steals, compensation, and fork/join order mistakes.
- **Quick revision:**
  - One deque per worker: owner push/pop at `top` (LIFO), thieves at `base` (FIFO); `asyncMode` = owner FIFO too.
  - `tryUnfork` only the top; `join` takes the task out of the middle and runs only it; `helpQuiesce` drains in pop order.
  - Array 64 → 256 → 1,024 → 4,096 here, growing when full.
  - Status: `DONE 0x80000000`, `ABNORMAL 0x10000`, `THROWN 0x20000`; a cross-thread exception comes back as a copy with the original as cause.
  - Waiting joiners help the thief; blocking needs `managedBlock` (spare thread) or the pool can freeze.
  - Common pool: CPUs − 1 daemon threads. Fork+join 28.3–34.2 ns; best threshold here 100,000 ints (10,000 and 1,000,000 close).
