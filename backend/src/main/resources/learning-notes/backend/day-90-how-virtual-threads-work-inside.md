# Backend Day 90: How Virtual Threads Work Inside (a virtual thread is a `Continuation`, a piece of stack that can be saved off its carrier and resumed later, plus a scheduler, a `ForkJoinPool` of carrier threads; blocking calls such as `sleep`, `LockSupport.park` and socket reads unmount the virtual thread instead of blocking the carrier, but in JDK 21 a `synchronized` block pins it, so a sleeping lock holder kept 200 tasks to 8 at a time: 1,254–1,255 ms against 50–51 ms with `ReentrantLock`; my own scheduler of about 60 lines on the JDK's `Continuation` matched a separate model on 2,000 random programs)

**Goal:**
- Know what a virtual thread is made of: a `java.lang.VirtualThread` object (a `Thread` subclass), a `jdk.internal.vm.Continuation` holding its stack, and a scheduler (by default a `ForkJoinPool` in FIFO mode with one carrier thread per CPU) that runs the continuation on a **carrier** (platform) thread.
- Know **mount** and **unmount**: running a virtual thread means mounting its continuation on a carrier and calling `run()`; blocking means `Continuation.yield`, which copies the frames off the carrier's stack into the heap and returns to the scheduler; resuming copies them back (lazily, as I know it).
- Know which blocking calls unmount (`Thread.sleep`, `LockSupport.park` and therefore `ReentrantLock`, `BlockingQueue`, `CompletableFuture.get`; socket I/O through an internal poller) and which **pin** the carrier in JDK 21 (blocking inside `synchronized`, `Object.wait`, native frames), and how pinning shows up: `jdk.tracePinnedThreads`, JFR's `jdk.VirtualThreadPinned`.
- Know the visible facts: virtual threads are always daemon, always priority 5, in the "VirtualThreads" group, cheap to create, one per task; `ThreadLocal` works but is per virtual thread.
- Time platform against virtual thread start-up, a pool against a thread per task for sleeping work, `synchronized` against `ReentrantLock` while sleeping, and a raw `yield` + `run()`.
- Ready for: "How do virtual threads work?", "What is a carrier thread?", "What is pinning and how do you find it?", "Why shouldn't you pool virtual threads?", "Are virtual threads faster?", "What happens to `ThreadLocal`?", "What changed in JDK 24?".

**Run:** `java --add-exports java.base/jdk.internal.vm=ALL-UNNAMED VThreadLab.java` on JDK 21 (about 2 s). The flag exports the internal package `jdk.internal.vm` so the program can use `Continuation` and `ContinuationScope` directly; compile with the same flag if you use `javac`. The timed part: `java --add-exports java.base/jdk.internal.vm=ALL-UNNAMED VThreadTimed.java` (about 4 s; its times change on every run). `Continuation` is internal and unsupported: fine for learning, never for production code.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `VThreadLab` printed the same output on 6 runs (md5 `a381dc93`); the pasted output is a 7th. Parts A and C are single-threaded and seeded. Part B uses real virtual threads on **one** carrier (`jdk.virtualThreadScheduler.parallelism=1` and `maxPoolSize=1`, set at the top of `main` before any virtual thread exists) and prints only orders and states, with sleeps of 60 to 1,000 ms between the events it compares, so ordinary timing jitter can't swap them.
- **The model check (part C):**
  - **`Mini`** runs each "mini virtual thread" as a real `Continuation`: it mounts it with `run()`, and the thread unmounts itself with `Continuation.yield` when it yields, sleeps or waits for the lock. Time is a virtual clock, so runs are exact.
  - **The model** follows the same rules as a plain state machine with a program counter per thread and no continuations.
  - **2,000 random programs** (seeds 1 to 2,000) of 1 to 5 threads, each 1 to 8 operations from: work (`W`), `yield` (`Y`), sleep n ticks (`S`n), a **pinned** sleep (`P`n: the carrier is blocked and the clock advances with nothing else running), lock (`L`) and unlock (`U`) of one shared lock. Both must produce the same trace: time, thread and event, in order. The faithful `Mini` agreed on all 2,000 (39,875 trace entries).
  - **12 planted bugs** in `Mini`, each one rule broken; every one disagreed with the model on some programs (71 to 1,667 of 2,000).
- `VThreadTimed` numbers below are ranges over 7 runs (6 before the build plus the one pasted).
- **What JDK internals I describe beyond the outputs** (the `VirtualThread` state machine, the poller, lazy frame copying, the JDK 24 change) are as I know them; this JDK has no `src.zip`, so I didn't read the source.
- **Things I changed after a run:**
  - **The model had a bug, not `Mini`:** on the first run they disagreed on 214 of 2,000 programs. When the model's run queue emptied, it set the clock to the earliest timer even if a pinned sleep had already moved the clock past it, so time went backwards. `Mini` moves due timers after every run, so it never did that. The model now takes the later of the two; then they agreed on all 2,000, and the planted-bug counts changed (they are the ones shown).
  - **The first "states" line said a sleeping virtual thread was `RUNNABLE`.** Its 400 ms sleep had already ended: a virtual thread blocked on a monitor was pinning the only carrier, so the woken sleeper was runnable with nowhere to run. That's pinning too, but it wasn't what the line meant to show; the sleep is now 1,000 ms and the line reads `TIMED_WAITING`.
  - **Scratch probes before the lab:** in one that used `Continuation` first and set the one-carrier properties afterwards, B ran during A's pinned sleep, so the setting hadn't taken effect (I didn't find out what started the scheduler first); a second probe that set them first, with `-Djdk.tracePinnedThreads=short`, printed the pinned frame (`reason:MONITOR`) and showed B waiting. The lab sets the properties as the first statements of `main`, and part B prints the carrier name (`ForkJoinPool-1-worker-1`).
- It builds on backend [Day 26](day-26-performance-pools-virtual-threads.md) (virtual threads for throughput), [Day 68](day-68-locks-and-synchronizers.md) (locks), [Day 85](day-85-how-abstractqueuedsynchronizer-works-inside.md) (parking in AQS) and [Day 88](day-88-how-forkjoinpool-works-inside.md) (the pool the carriers come from).

---

## 1. Simple explanation
> **In one line:** a virtual thread is a task whose call stack can be packed into a box and put on a shelf whenever it would wait, so a few real threads can take turns running millions of them.
>
> **Picture:** a restaurant with 8 cooks (carriers) and thousands of orders (virtual threads). When an order has to wait (the oven, a delivery), the cook writes down exactly where they were on a card, files the card and picks up another order. When the oven beeps, the card goes back into the queue and whichever cook is free continues from the card. A cook who has locked themselves into the walk-in fridge with an order (`synchronized` in JDK 21) can't file it: they stand there waiting, and the restaurant has one cook fewer.

- **A platform thread** is an OS thread: about 1 MB of reserved stack, a kernel scheduling entity, tens of microseconds to create. A server can have thousands, not millions.
- **A virtual thread** is a Java object plus a stack stored in the heap that grows and shrinks; the JVM runs it on a carrier when it has work and removes it when it blocks. A server can have millions.
- **Same API:** it's a `java.lang.Thread`. `Thread.sleep`, `ReentrantLock`, `BlockingQueue`, JDBC drivers and `HttpClient` all work; most block by parking, and parking a virtual thread unmounts it.
- **Not faster per task:** a virtual thread runs code at the same speed. It wins when tasks spend most of their time waiting, by letting many waits overlap without many OS threads.
- **Pinning:** if the thread can't be unmounted (in JDK 21: blocking while holding a monitor, or with a native frame on the stack), its carrier blocks with it.

## 2. Key definitions
> **In one line:** continuation, scope, mount, unmount, carrier, scheduler, park and unpark, pinning, poller, structured concurrency.
>
> **Picture:** the labels in the restaurant's kitchen.

- **`jdk.internal.vm.Continuation`:** a runnable that can suspend itself. `run()` starts it or resumes it where it left off; inside, `Continuation.yield(scope)` suspends it and makes the `run()` call return; `isDone()` says whether the runnable has finished. One-shot and not thread-safe.
- **`ContinuationScope`:** a name for a kind of continuation; `yield(scope)` suspends the innermost continuation of that scope. Virtual threads use the scope `VirtualThreads`.
- **Mount / unmount:** running a virtual thread's continuation on a carrier (the carrier's `currentThread()` becomes the virtual thread) / yielding it off.
- **Carrier thread:** a platform thread in the scheduler's pool, named like `ForkJoinPool-1-worker-1`.
- **Scheduler:** a `ForkJoinPool` in asynchronous (FIFO) mode; parallelism defaults to the number of CPUs (`jdk.virtualThreadScheduler.parallelism`), and `maxPoolSize` (default 256, as I know it) caps the extra carriers it may add to compensate for some blocking.
- **Park / unpark:** `LockSupport.park()` on a virtual thread yields its continuation (state PARKED); `unpark(t)` submits it to the scheduler again. Everything in `java.util.concurrent` that waits ends up here (Day 85).
- **Pinning:** the virtual thread can't unmount, so blocking blocks the carrier. In JDK 21: inside `synchronized` (`Pinned: MONITOR`, part A), during `Object.wait()`, or with a native method or foreign function on the stack. JDK 24 (JEP 491) removed the `synchronized` case, as I know it.
- **Poller:** for socket I/O, a virtual thread registers the socket with an internal poller (epoll on Linux) and parks; the poller unparks it when the socket is ready, so a blocking `read` doesn't block the carrier.
- **Structured concurrency, scoped values:** preview APIs in JDK 21 built around virtual threads (`StructuredTaskScope`, `ScopedValue`); not used today.

## 3. The program: a raw Continuation, real virtual threads, then my own scheduler checked against a model
> **In one line:** part A drives the JDK's `Continuation` by hand; part B shows real virtual threads' facts, states and pinning on one carrier; part C builds a scheduler on continuations and compares it with a model on 2,000 random programs.
>
> **Picture:** first the cook's card system by itself, then the real kitchen with one cook, then a toy kitchen built from the same cards, checked against a written rule book.

```java
import jdk.internal.vm.Continuation;
import jdk.internal.vm.ContinuationScope;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;

public class VThreadLab {                                                       // Day 90: how virtual threads work inside: continuations, a scheduler, parking, pinning
    // ---------- part C: a mini virtual-thread scheduler built on the JDK's own Continuation ----------
    static String BUG = "";
    static boolean bug(String n) { return BUG.equals(n); }
    static final String[] MUTANTS = { "the run queue is LIFO", "a woken sleeper goes to the front of the queue", "the clock jumps to the latest timer, not the earliest",
        "timers due at the same time run newest first", "yield doesn't requeue the thread", "unlock wakes the newest waiter", "unlock releases without handing off (barging)",
        "a pinned sleep lets others run", "a sleeper wakes one tick late", "a handed-off waiter jumps the queue", "a pinned sleep doesn't take time", "a parked waiter stays in the run queue" };
    static final ContinuationScope SCOPE = new ContinuationScope("mini");
    static final class MT { final String name; final Continuation c; long wake, seq; MT(String n, Runnable r) { name = n; c = new Continuation(SCOPE, r); } }
    static ArrayDeque<MT> runq; static PriorityQueue<MT> timers; static long now, seqC; static MT cur, owner; static ArrayDeque<MT> waiters; static List<String> trace;

    static void enqueue(MT t) { if (bug("the run queue is LIFO")) runq.addFirst(t); else runq.addLast(t); }
    static void log(String e) { trace.add("t" + now + " " + cur.name + " " + e); }
    static void yieldNow() { log("y"); if (!bug("yield doesn't requeue the thread")) enqueue(cur); Continuation.yield(SCOPE); }   // unmount: the stack stays in the continuation
    static void sleep(long ms) { cur.wake = now + ms + (bug("a sleeper wakes one tick late") ? 1 : 0); cur.seq = seqC++; timers.add(cur); Continuation.yield(SCOPE); }
    static void pinnedSleep(long ms) { if (bug("a pinned sleep lets others run")) { sleep(ms); return; } if (!bug("a pinned sleep doesn't take time")) now += ms; }   // the carrier is blocked: nothing else runs, time passes
    static void lock() {
        if (owner == null) owner = cur;
        else {
            if (bug("unlock wakes the newest waiter")) waiters.addFirst(cur); else waiters.addLast(cur);
            if (bug("a parked waiter stays in the run queue")) enqueue(cur);
            Continuation.yield(SCOPE);                                          // park; unlock hands the lock over and unparks us
            if (bug("unlock releases without handing off (barging)")) { while (owner != null && owner != cur) { waiters.addLast(cur); Continuation.yield(SCOPE); } owner = cur; }
            else if (bug("a parked waiter stays in the run queue")) owner = cur;
        }
        log("L");
    }
    static void unlock() {
        log("U"); MT w = waiters.pollFirst();
        if (w == null) owner = null;
        else if (bug("unlock releases without handing off (barging)")) { owner = null; enqueue(w); }
        else { owner = w; if (bug("a handed-off waiter jumps the queue")) runq.addFirst(w); else enqueue(w); }
    }
    static void moveDue() {                                                     // timers whose time has come go to the back of the run queue
        while (!timers.isEmpty() && timers.peek().wake <= now) { MT t = timers.poll(); if (bug("a woken sleeper goes to the front of the queue")) runq.addFirst(t); else enqueue(t); }
    }
    static List<String> mini(List<String[]> progs) {
        runq = new ArrayDeque<>(); waiters = new ArrayDeque<>(); trace = new ArrayList<>(); now = 0; seqC = 0; owner = null;
        Comparator<MT> byWake = Comparator.comparingLong((MT t) -> t.wake); timers = new PriorityQueue<>(bug("timers due at the same time run newest first") ? byWake.thenComparing((MT t) -> -t.seq) : byWake.thenComparingLong(t -> t.seq));
        for (int i = 0; i < progs.size(); i++) { String[] ops = progs.get(i); enqueue(new MT("T" + i, () -> body(ops))); }
        int guard = 0;
        while (++guard < 100_000) {
            if (runq.isEmpty()) { if (timers.isEmpty()) break; now = bug("the clock jumps to the latest timer, not the earliest") ? timers.stream().mapToLong(t -> t.wake).max().getAsLong() : timers.peek().wake; moveDue(); }
            cur = runq.pollFirst(); if (cur.c.isDone()) continue; cur.c.run(); moveDue();   // mount, run until it yields or ends, unmount
        }
        return trace;
    }
    static void body(String[] ops) {                                            // what a mini virtual thread runs: its program, op by op
        log("start");
        for (String op : ops) switch (op.charAt(0)) {
            case 'W' -> log("w");
            case 'Y' -> yieldNow();
            case 'S' -> { log("s"); sleep(Long.parseLong(op.substring(1))); }
            case 'P' -> { log("p"); pinnedSleep(Long.parseLong(op.substring(1))); }
            case 'L' -> lock();
            case 'U' -> unlock();
            default -> throw new IllegalArgumentException(op);
        }
        log("end");
    }

    // ---------- the model: the same rules as a state machine, without continuations ----------
    static List<String> model(List<String[]> progs) {
        int n = progs.size(); int[] pc = new int[n]; boolean[] started = new boolean[n]; ArrayDeque<Integer> rq = new ArrayDeque<>(), wq = new ArrayDeque<>();
        TreeMap<long[], Integer> tm = new TreeMap<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
        List<String> tr = new ArrayList<>(); long t = 0, seq = 0; int own = -1;
        for (int i = 0; i < n; i++) rq.add(i);
        while (true) {
            if (rq.isEmpty()) { if (tm.isEmpty()) break; t = Math.max(t, tm.firstKey()[0]); }   // the clock never goes back
            while (!tm.isEmpty() && tm.firstKey()[0] <= t) rq.add(tm.pollFirstEntry().getValue());
            if (rq.isEmpty()) continue;
            int i = rq.poll(); String[] ops = progs.get(i); String me = "T" + i;
            if (!started[i]) { started[i] = true; tr.add("t" + t + " " + me + " start"); }
            boolean blocked = false;
            while (!blocked) {
                if (pc[i] == ops.length) { tr.add("t" + t + " " + me + " end"); pc[i]++; break; }
                if (pc[i] > ops.length) break;
                String op = ops[pc[i]];
                switch (op.charAt(0)) {
                    case 'W' -> { tr.add("t" + t + " " + me + " w"); pc[i]++; }
                    case 'Y' -> { tr.add("t" + t + " " + me + " y"); pc[i]++; rq.add(i); blocked = true; }
                    case 'S' -> { tr.add("t" + t + " " + me + " s"); pc[i]++; tm.put(new long[] { t + Long.parseLong(op.substring(1)), seq++ }, i); blocked = true; }
                    case 'P' -> { tr.add("t" + t + " " + me + " p"); pc[i]++; t += Long.parseLong(op.substring(1)); }
                    case 'L' -> { if (own == -1 || own == i) { own = i; tr.add("t" + t + " " + me + " L"); pc[i]++; } else { if (!wq.contains(i)) wq.add(i); blocked = true; } }
                    case 'U' -> { tr.add("t" + t + " " + me + " U"); pc[i]++; if (wq.isEmpty()) own = -1; else { own = wq.poll(); rq.add(own); } }
                }
            }
        }
        return tr;
    }
    static List<String[]> randomProgs(Random r) {
        List<String[]> ps = new ArrayList<>(); int n = 1 + r.nextInt(5);
        for (int i = 0; i < n; i++) { List<String> ops = new ArrayList<>(); boolean held = false; int len = 1 + r.nextInt(8);
            for (int j = 0; j < len; j++) { int k = r.nextInt(held ? 6 : 5);
                if (held && (k == 5 || j == len - 1)) { ops.add("U"); held = false; continue; }
                switch (k) { case 0 -> ops.add("W"); case 1 -> ops.add("Y"); case 2 -> ops.add("S" + (1 + r.nextInt(5))); case 3 -> ops.add("P" + (1 + r.nextInt(3))); default -> { if (!held) { ops.add("L"); held = true; } else ops.add("W"); } } }
            if (held) ops.add("U"); ps.add(ops.toArray(new String[0])); }
        return ps;
    }
    static String show(List<String[]> ps) { StringJoiner j = new StringJoiner(" | "); for (String[] p : ps) j.add(String.join(" ", p)); return j.toString(); }

    // ---------- part A: the JDK's Continuation, directly ----------
    static int depth(int d, List<String> out) { if (d == 0) { out.add("  at the bottom, yielding"); Continuation.yield(SCOPE); out.add("  resumed at the bottom"); return 1; } int r = depth(d - 1, out) + 1; out.add("  returning " + r + " from depth " + d); return r; }

    public static void main(String[] a) throws Exception {
        System.setProperty("jdk.virtualThreadScheduler.parallelism", "1");    // must be set before the first virtual thread exists: one carrier thread
        System.setProperty("jdk.virtualThreadScheduler.maxPoolSize", "1");
        System.out.println("A. jdk.internal.vm.Continuation, the engine under every virtual thread:");
        List<String> out = new ArrayList<>(); int[] x = { 0 };
        Continuation c = new Continuation(SCOPE, () -> { int local = 10; out.add("  first run, local = " + local); Continuation.yield(SCOPE); local++; out.add("  second run, local = " + local); Continuation.yield(SCOPE); out.add("  third run, finishing"); });
        while (!c.isDone()) { x[0]++; out.add(" run() call " + x[0]); c.run(); }
        out.forEach(System.out::println); System.out.println("  isDone after " + x[0] + " run() calls: " + c.isDone());
        out.clear(); Continuation deep = new Continuation(SCOPE, () -> out.add("  result " + depth(3, out))); deep.run(); out.add(" (back in main between the two runs; the 4 frames are saved in the continuation)"); deep.run(); out.forEach(System.out::println);
        Object mon = new Object(); Continuation pin = new Continuation(SCOPE, () -> { synchronized (mon) { try { Continuation.yield(SCOPE); System.out.println("  yielded inside synchronized"); } catch (IllegalStateException e) { System.out.println("  yield inside synchronized: " + e.getMessage()); } } }); pin.run();

        System.out.println("B. real virtual threads (one carrier: parallelism 1, maxPoolSize 1):");
        Thread v = Thread.ofVirtual().name("v1").unstarted(() -> { }); v.setPriority(Thread.MAX_PRIORITY); v.setDaemon(true);
        System.out.println("  isVirtual " + v.isVirtual() + ", isDaemon " + v.isDaemon() + ", priority after setPriority(10) " + v.getPriority() + ", group " + v.getThreadGroup().getName() + ", state " + v.getState());
        String[] seen = new String[1]; Thread t2 = Thread.ofVirtual().name("v2").start(() -> seen[0] = Thread.currentThread().toString().replaceAll("#\\d+", "#N")); t2.join();
        System.out.println("  inside, Thread.currentThread() is " + seen[0]);
        Thread sl = Thread.ofVirtual().start(() -> { try { Thread.sleep(1_000); } catch (InterruptedException e) { } }); Thread.sleep(150);
        ReentrantLock rl = new ReentrantLock(); rl.lock(); Thread pk = Thread.ofVirtual().start(() -> { rl.lock(); rl.unlock(); }); Thread.sleep(150);
        Object m2 = new Object(); Thread bl; synchronized (m2) { bl = Thread.ofVirtual().start(() -> { synchronized (m2) { } }); Thread.sleep(150); System.out.println("  states: sleeping " + sl.getState() + ", waiting for a ReentrantLock " + pk.getState() + ", waiting for a monitor " + bl.getState()); }
        rl.unlock(); sl.join(); pk.join(); bl.join();
        for (String kind : new String[] { "synchronized", "ReentrantLock" }) {
            List<String> ev = Collections.synchronizedList(new ArrayList<>()); Object mon2 = new Object(); ReentrantLock lk = new ReentrantLock();
            Runnable hold = () -> { try { if (kind.equals("synchronized")) { synchronized (mon2) { ev.add("A holds the lock and sleeps 300 ms"); Thread.sleep(300); ev.add("A wakes"); } }
                else { lk.lock(); try { ev.add("A holds the lock and sleeps 300 ms"); Thread.sleep(300); ev.add("A wakes"); } finally { lk.unlock(); } } } catch (InterruptedException e) { } };
            Thread ta = Thread.ofVirtual().start(hold); Thread.sleep(60); Thread tb = Thread.ofVirtual().start(() -> ev.add("B runs")); ta.join(); tb.join();
            System.out.println("  A sleeps while holding a " + kind + "; B needs no lock, only the carrier: " + ev);
        }
        Set<Long> ids = ConcurrentHashMap.newKeySet(); long sum = 0; List<Future<Integer>> fs = new ArrayList<>();
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 10_000; i++) { int k = i; fs.add(ex.submit(() -> { ids.add(Thread.currentThread().threadId()); Thread.sleep(1); return k; })); } for (Future<Integer> f : fs) sum += f.get(); }
        System.out.println("  newVirtualThreadPerTaskExecutor: 10,000 tasks, sum " + sum + ", distinct threads " + ids.size());
        ThreadLocal<String> tl = new ThreadLocal<>(); InheritableThreadLocal<String> itl = new InheritableThreadLocal<>(); itl.set("parent's"); tl.set("main's"); String[] got = new String[2];
        Thread t3 = Thread.ofVirtual().start(() -> { got[0] = tl.get(); got[1] = itl.get(); }); t3.join(); System.out.println("  in a new virtual thread: ThreadLocal " + got[0] + ", InheritableThreadLocal " + got[1]);

        System.out.println("C. a mini scheduler on Continuations (FIFO run queue, a virtual clock, one parking lock with hand-off, pinned sleeps):");
        List<String[]> demo = List.of("W S3 W".split(" "), "L Y P2 U W".split(" "), "S1 L W U".split(" "));
        System.out.println("  programs: " + show(demo)); System.out.println("  trace: " + mini(demo));
        System.out.println("  model agrees: " + mini(demo).equals(model(demo)));
        int bad = 0; long entries = 0; for (int s = 1; s <= 2_000; s++) { List<String[]> ps = randomProgs(new Random(s)); List<String> m = mini(ps), md = model(ps); entries += md.size(); if (!m.equals(md)) { bad++; if (bad < 3) System.out.println("  seed " + s + ": " + show(ps) + "\n    mini  " + m + "\n    model " + md); } }
        System.out.printf("  faithful mini disagrees with the model on %d of 2,000 random programs (%,d trace entries compared)%n", bad, entries);
        int caught = 0;
        for (String mu : MUTANTS) { BUG = mu; int d = 0; String first = null;
            for (int s = 1; s <= 2_000; s++) { List<String[]> ps = randomProgs(new Random(s)); List<String> m; try { m = mini(ps); } catch (RuntimeException e) { m = List.of("error " + e); } if (!m.equals(model(ps))) { d++; if (first == null) first = "seed " + s; } }
            BUG = ""; if (d > 0) caught++; System.out.printf("  planted bug %-56s disagrees on %,5d of 2,000 (first: %s)%n", "\"" + mu + "\"", d, first == null ? "-" : first); }
        System.out.println("  " + caught + "/" + MUTANTS.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
A. jdk.internal.vm.Continuation, the engine under every virtual thread:
 run() call 1
  first run, local = 10
 run() call 2
  second run, local = 11
 run() call 3
  third run, finishing
  isDone after 3 run() calls: true
  at the bottom, yielding
 (back in main between the two runs; the 4 frames are saved in the continuation)
  resumed at the bottom
  returning 2 from depth 1
  returning 3 from depth 2
  returning 4 from depth 3
  result 4
  yield inside synchronized: Pinned: MONITOR
B. real virtual threads (one carrier: parallelism 1, maxPoolSize 1):
  isVirtual true, isDaemon true, priority after setPriority(10) 5, group VirtualThreads, state NEW
  inside, Thread.currentThread() is VirtualThread[#N,v2]/runnable@ForkJoinPool-1-worker-1
  states: sleeping TIMED_WAITING, waiting for a ReentrantLock WAITING, waiting for a monitor BLOCKED
  A sleeps while holding a synchronized; B needs no lock, only the carrier: [A holds the lock and sleeps 300 ms, A wakes, B runs]
  A sleeps while holding a ReentrantLock; B needs no lock, only the carrier: [A holds the lock and sleeps 300 ms, B runs, A wakes]
  newVirtualThreadPerTaskExecutor: 10,000 tasks, sum 49995000, distinct threads 10000
  in a new virtual thread: ThreadLocal null, InheritableThreadLocal parent's
C. a mini scheduler on Continuations (FIFO run queue, a virtual clock, one parking lock with hand-off, pinned sleeps):
  programs: W S3 W | L Y P2 U W | S1 L W U
  trace: [t0 T0 start, t0 T0 w, t0 T0 s, t0 T1 start, t0 T1 L, t0 T1 y, t0 T2 start, t0 T2 s, t0 T1 p, t2 T1 U, t2 T1 w, t2 T1 end, t2 T2 L, t2 T2 w, t2 T2 U, t2 T2 end, t3 T0 w, t3 T0 end]
  model agrees: true
  faithful mini disagrees with the model on 0 of 2,000 random programs (39,875 trace entries compared)
  planted bug "the run queue is LIFO"                                  disagrees on 1,599 of 2,000 (first: seed 2)
  planted bug "a woken sleeper goes to the front of the queue"         disagrees on   705 of 2,000 (first: seed 2)
  planted bug "the clock jumps to the latest timer, not the earliest"  disagrees on   640 of 2,000 (first: seed 2)
  planted bug "timers due at the same time run newest first"           disagrees on   334 of 2,000 (first: seed 2)
  planted bug "yield doesn't requeue the thread"                       disagrees on 1,648 of 2,000 (first: seed 2)
  planted bug "unlock wakes the newest waiter"                         disagrees on   140 of 2,000 (first: seed 3)
  planted bug "unlock releases without handing off (barging)"          disagrees on    71 of 2,000 (first: seed 44)
  planted bug "a pinned sleep lets others run"                         disagrees on 1,263 of 2,000 (first: seed 3)
  planted bug "a sleeper wakes one tick late"                          disagrees on 1,568 of 2,000 (first: seed 1)
  planted bug "a handed-off waiter jumps the queue"                    disagrees on   102 of 2,000 (first: seed 3)
  planted bug "a pinned sleep doesn't take time"                       disagrees on 1,667 of 2,000 (first: seed 3)
  planted bug "a parked waiter stays in the run queue"                 disagrees on   364 of 2,000 (first: seed 3)
  12/12 planted bugs caught
```

**What the output shows:**
- **Part A, the continuation:** three `run()` calls for a body that yields twice; the local variable `local` kept its value (10, then 11) across the suspension because the frame was saved with it. The deep example yields from 4 frames down (`depth(3)` → `depth(0)`); `main` runs in between, then the second `run()` resumes at the bottom and the frames return 2, 3, 4 normally. **`yield` inside `synchronized` threw `Pinned: MONITOR`:** the JDK 21 continuation refuses to unmount while the frame holds a monitor, which is exactly what pins a virtual thread.
- **Part B, facts:** `isVirtual` true; always daemon; `setPriority(10)` is ignored (5); the group is `VirtualThreads`. Inside, `Thread.currentThread()` is the virtual thread, and its `toString` names the carrier it's mounted on: `ForkJoinPool-1-worker-1`, the only one.
- **States:** a sleeping virtual thread is `TIMED_WAITING`, one waiting for a `ReentrantLock` is `WAITING` (parked), and one waiting to enter a monitor is `BLOCKED` (and, in JDK 21, pinned).
- **Pinning, on one carrier:** A sleeps 300 ms holding a lock; B needs only a carrier. With `synchronized`, B ran only after A woke: A's sleep kept the carrier. With `ReentrantLock`, B ran during A's sleep: A unmounted.
- **One thread per task:** 10,000 tasks gave 10,000 distinct virtual threads; the executor doesn't reuse them, and you shouldn't pool them.
- **ThreadLocal:** a new virtual thread doesn't see the creator's `ThreadLocal` but does inherit an `InheritableThreadLocal`, as platform threads do.
- **Part C:** the demo's trace shows the run queue (T0, T1, T2 in order), T0 sleeping from t0 to t3, T1 taking the lock, yielding while holding it (T2 then runs and goes to sleep), then a pinned sleep that moves the clock to t2 with nothing else running; T2, woken at t1, has to wait until t2 to run; T0 last at t3. Each planted bug breaks one rule:
  - **"the run queue is LIFO"** (1,599 programs) and **"yield doesn't requeue the thread"** (1,648: the thread never runs again).
  - **"a woken sleeper goes to the front of the queue"** (705) and **"timers due at the same time run newest first"** (334): fairness among wake-ups.
  - **"the clock jumps to the latest timer"** (640) and **"a sleeper wakes one tick late"** (1,568).
  - **"unlock wakes the newest waiter"** (140), **"unlock releases without handing off"** (71: a running thread can barge in before the woken waiter), **"a handed-off waiter jumps the queue"** (102) and **"a parked waiter stays in the run queue"** (364: two threads inside the lock).
  - **"a pinned sleep lets others run"** (1,263: the JDK 24 behaviour for `synchronized`, wrong for a pinned frame in JDK 21) and **"a pinned sleep doesn't take time"** (1,667).

## 4. What virtual threads cost and save, timed
> **In one line:** on this box starting and joining a virtual thread cost 0.6–2.0 µs against 51–56 µs for a platform thread; 2,000 tasks that sleep 50 ms took 1,009–1,013 ms on a pool of 100 threads and 61–64 ms with a virtual thread each; with `synchronized` around the sleep, 200 tasks took 1,254–1,255 ms, with `ReentrantLock` 50–51 ms; one raw `yield` + `run()` took 103–138 ns.
>
> **Picture:** filing a card is cheap; hiring a new cook is not; a cook stuck in the fridge costs a whole cook.

```java
import jdk.internal.vm.Continuation;
import jdk.internal.vm.ContinuationScope;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;

public class VThreadTimed {                                                     // Day 90: what virtual threads cost and save (times change on every run)
    static double startJoin(boolean virtual, int n) throws InterruptedException {   // microseconds per thread to start, run an empty task, and join
        Thread[] ts = new Thread[n]; long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) ts[i] = virtual ? Thread.ofVirtual().start(() -> { }) : Thread.ofPlatform().start(() -> { });
        for (Thread t : ts) t.join();
        return (System.nanoTime() - t0) / 1e3 / n;
    }
    static long wall(ExecutorService ex, int tasks, Callable<Integer> c) throws Exception {   // ms until all tasks finish
        long t0 = System.nanoTime(); List<Future<Integer>> fs = new ArrayList<>(); for (int i = 0; i < tasks; i++) fs.add(ex.submit(c)); for (Future<Integer> f : fs) f.get(); ex.shutdown();
        return (System.nanoTime() - t0) / 1_000_000;
    }
    public static void main(String[] a) throws Exception {
        for (int rep = 0; rep < 2; rep++) { double p = startJoin(false, 10_000), v = startJoin(true, 10_000);   // round 0 warms up
            if (rep == 1) System.out.printf("start + join an empty thread, 10,000 of each: platform %.1f us, virtual %.2f us (%.0fx cheaper)%n", p, v, p / v); }
        Callable<Integer> sleeper = () -> { Thread.sleep(50); return 1; };
        long pool = wall(Executors.newFixedThreadPool(100), 2_000, sleeper), virt = wall(Executors.newVirtualThreadPerTaskExecutor(), 2_000, sleeper);
        System.out.printf("2,000 tasks that each sleep 50 ms: a pool of 100 platform threads %,d ms, a virtual thread per task %,d ms%n", pool, virt);
        Callable<Integer> pinned = () -> { Object m = new Object(); synchronized (m) { Thread.sleep(50); } return 1; };
        Callable<Integer> free = () -> { ReentrantLock l = new ReentrantLock(); l.lock(); try { Thread.sleep(50); } finally { l.unlock(); } return 1; };
        long pin = wall(Executors.newVirtualThreadPerTaskExecutor(), 200, pinned), unpin = wall(Executors.newVirtualThreadPerTaskExecutor(), 200, free);
        System.out.printf("200 virtual threads that each sleep 50 ms holding their own lock (%d carriers): synchronized %,d ms, ReentrantLock %,d ms%n", Runtime.getRuntime().availableProcessors(), pin, unpin);
        ContinuationScope s = new ContinuationScope("bench"); int n = 2_000_000;
        for (int rep = 0; rep < 2; rep++) {
            Continuation c = new Continuation(s, () -> { for (int i = 0; i < n; i++) Continuation.yield(s); });
            long t0 = System.nanoTime(); while (!c.isDone()) c.run(); double ns = (System.nanoTime() - t0) / (double) n;
            if (rep == 1) System.out.printf("Continuation: one yield + one run() (unmount and mount a shallow stack) %.0f ns%n", ns);
        }
    }
}
```

Real output (JDK 21):

```text
start + join an empty thread, 10,000 of each: platform 52.2 us, virtual 2.03 us (26x cheaper)
2,000 tasks that each sleep 50 ms: a pool of 100 platform threads 1,010 ms, a virtual thread per task 61 ms
200 virtual threads that each sleep 50 ms holding their own lock (8 carriers): synchronized 1,254 ms, ReentrantLock 50 ms
Continuation: one yield + one run() (unmount and mount a shallow stack) 138 ns
```

- **Over 7 runs:** start + join of an empty thread, platform 51–56 µs, virtual 0.6–2.0 µs (26–82 times cheaper). Sleeping tasks: pool of 100 1,009–1,013 ms, thread per task 61–64 ms. Pinned: `synchronized` 1,254–1,255 ms, `ReentrantLock` 50–51 ms. `Continuation` yield + run: 103–138 ns.
- **Start-up:** a platform thread is a system call to create an OS thread with its own stack; a virtual thread is an object allocation plus a submit to the pool.
- **Sleeping work:** 2,000 × 50 ms with 100 threads must take at least 20 rounds, 1,000 ms; with a virtual thread each, all 2,000 sleeps overlap and the time is about one sleep plus overhead. That's Little's law (Day 26): concurrency = throughput × time in the system, and virtual threads make concurrency cheap.
- **Pinning:** with `synchronized`, each sleeping task held one of the 8 carriers, so 200 tasks ran 8 at a time: 200 ÷ 8 × 50 ms = 1,250 ms. `ReentrantLock` parks, the thread unmounts, all 200 sleep together. In JDK 21, use `ReentrantLock` around blocking calls on hot paths, or move to JDK 24+.
- **The raw switch:** about a hundred nanoseconds to yield and resume a shallow stack: copying frames is cheap when the stack is small, so keep deep recursion out of code that blocks often.
- **One machine's numbers:** the ratios are the point.

## 5. Patterns in production practice
> **In one line:** one virtual thread per task, no pools, limit concurrency with semaphores, avoid blocking inside `synchronized` on JDK 21, find pinning with JFR, and keep `ThreadLocal`s small.
>
> **Picture:** the kitchen's standing orders.

- **Thread per task:** `Executors.newVirtualThreadPerTaskExecutor()`, or in Spring Boot 3.2+ `spring.threads.virtual.enabled=true` (Tomcat and `@Async` on virtual threads, as I know it).
- **Don't pool virtual threads:** a pool exists to reuse expensive threads; virtual threads are cheap, and pooling them brings back the queueing limit you wanted to remove.
- **Limit what's scarce, not threads:** a database pool of 20 connections still allows only 20 queries at once; use a `Semaphore` or the pool itself to bound access, or 10,000 virtual threads will all wait for a connection (and time out).
- **Pinning, JDK 21:** replace `synchronized` around blocking I/O with `ReentrantLock`; find offenders with `-Djdk.tracePinnedThreads=full` or JFR's `jdk.VirtualThreadPinned` event (longer than 20 ms by default, as I know it).
- **CPU-bound work doesn't benefit:** it needs cores, not threads; use a bounded pool or parallel streams for that.
- **`ThreadLocal`:** works, but a million threads with a large cached object each is a million objects; don't use `ThreadLocal` as a cache of expensive objects. Scoped values (preview in 21) are the intended replacement for passing context.
- **Thread dumps:** `jcmd <pid> Thread.dump_to_file -format=json file` includes virtual threads; `Thread.getAllStackTraces()` doesn't.

## 6. Java built-ins used today, explained
> **In one line:** what each call does inside, a simple equivalent, and its cost.
>
> **Picture:** the kitchen's equipment list.

- **`Thread.ofVirtual().name(..).start(r)` / `unstarted(r)`:** builds a `VirtualThread` with the default scheduler; `start()` submits its continuation's run to the scheduler. O(1); no OS thread is created.
- **`VirtualThread.run` on a carrier (as I know it):** set the state to RUNNING, mount (`currentThread` becomes the virtual thread), `cont.run()`; when it returns, unmount; if the continuation yielded because of a park, set PARKED; if it finished, terminate. A simple equivalent is `Mini`'s loop: `cur = runq.pollFirst(); cur.c.run(); moveDue();`.
- **`Thread.sleep(ms)` on a virtual thread:** schedules an unpark on a timer (a `ScheduledThreadPoolExecutor` inside the JDK, as I know it) and parks. `Mini`'s equivalent:
  ```java
  static void sleep(long ms) {
      cur.wake = now + ms; cur.seq = seqC++;    // a timer keyed by wake time, ties in arrival order
      timers.add(cur);                          // a PriorityQueue: O(log n)
      Continuation.yield(SCOPE);                // unmount; the scheduler moves it back when the clock reaches wake
  }
  ```
- **`LockSupport.park()` / `unpark(t)`:** on a virtual thread, park yields the continuation unless pinned (then it parks the carrier); unpark resubmits the virtual thread to the scheduler. `ReentrantLock` parks through AQS (Day 85); `Mini`'s lock parks with `yield` and unlock hands the lock to the first waiter and requeues it.
- **`Continuation.yield(scope)`:** freezes the frames between the `run()` call and here into a heap object (`StackChunk`) and returns from `run()`; throws `IllegalStateException("Pinned: MONITOR")` (or returns false for a virtual thread, which then parks the carrier, as I know it) when a monitor is held. Cost: proportional to the frames copied; 103–138 ns for a shallow stack here.
- **`Executors.newVirtualThreadPerTaskExecutor()`:** a `ThreadPerTaskExecutor` that starts a new virtual thread for every task; `close()` (try-with-resources) waits for all tasks.
- **`ForkJoinPool` in async mode:** each carrier has a deque; submissions from outside go to a shared queue; carriers take their own tasks FIFO and steal from others (Day 88).
- **`synchronized` in JDK 21:** the monitor is owned by the carrier's OS thread identity, which is why the frame can't move to another carrier; JDK 24 changed monitor ownership to the virtual thread, as I know it.
- **`InheritableThreadLocal`:** copied from the creating thread when a thread is constructed; `ThreadLocal` values are per thread and start empty.

## 7. Common mistakes
> **In one line:** each of these appears in the outputs above or in the timed part.

1. **Pooling virtual threads** (`newFixedThreadPool(100, virtualFactory)`): concurrency is capped at 100 again, so 2,000 sleeps of 50 ms take 20 rounds, about 1,000 ms (the platform pool took 1,009–1,013 ms), not the 61–64 ms of thread per task.
2. **Blocking inside `synchronized` on JDK 21:** 200 tasks ran 8 at a time (1,254–1,255 ms against 50–51 ms).
3. **Expecting virtual threads to speed up CPU-bound work:** they don't add cores.
4. **Unbounded fan-out to a bounded resource:** 10,000 virtual threads against a 20-connection database pool.
5. **Setting `setPriority` or `setDaemon(false)` and expecting it to matter:** priority stays 5; `setDaemon(false)` throws `IllegalArgumentException` for a virtual thread, as I know it (the lab only set `true`).
6. **Large objects in `ThreadLocal` per request thread,** multiplied by a million threads.
7. **Reading `Thread.getAllStackTraces()` to find stuck virtual threads:** it lists platform threads only; use `jcmd Thread.dump_to_file`.
8. **Changing the scheduler's system properties after virtual threads exist:** too late; set them on the command line.
9. **Using `jdk.internal.vm.Continuation` in application code:** internal, unsupported, can change in any release.

## 8. Every-corner checklist
> **In one line:** tick each before you call a migration to virtual threads done.

- [ ] Request handling runs one virtual thread per request; no pools of virtual threads.
- [ ] Every scarce resource (DB connections, rate-limited APIs) is bounded by its pool or a `Semaphore`.
- [ ] On JDK 21, no blocking call inside `synchronized` on a hot path (checked with JFR `jdk.VirtualThreadPinned` or `jdk.tracePinnedThreads`).
- [ ] CPU-heavy work goes to a bounded platform pool.
- [ ] `ThreadLocal` use reviewed: small values only, `remove()` where values are set.
- [ ] Thread dumps and metrics tools understand virtual threads.
- [ ] Load tested: latency and throughput before and after, with the database as the bottleneck it really is.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.

1. **What is a virtual thread?** A `Thread` whose stack lives in the heap as a continuation and runs on a carrier thread from a `ForkJoinPool` only while it has work; blocking unmounts it.
2. **What happens when a virtual thread blocks on a socket read?** It registers with the poller and parks; parking yields the continuation, freeing the carrier; when data arrives the poller unparks it and the scheduler mounts it on any free carrier.
3. **What is pinning?** The virtual thread can't unmount, so blocking blocks the carrier: in JDK 21 inside `synchronized`, in `Object.wait`, or with native frames. Part A showed `Pinned: MONITOR`; the timed part showed 200 tasks running 8 at a time.
4. **How do you find pinning?** `-Djdk.tracePinnedThreads=full`, or JFR's `jdk.VirtualThreadPinned` event; then replace `synchronized` with `ReentrantLock` around the blocking call.
5. **Should you pool virtual threads?** No: they're cheap (0.6–2.0 µs to start and join here); pooling limits concurrency for no gain. Limit the scarce resource instead.
6. **Are virtual threads faster?** Not per task; they raise throughput for waiting-heavy work by allowing far more concurrent waits.
7. **How many carriers are there?** One per CPU by default (`parallelism`), with extra ones up to `maxPoolSize` added only to compensate for some blocking operations.
8. **Do `ThreadLocal`s work?** Yes, per virtual thread; with millions of threads, keep them small; scoped values are the intended replacement for context.
9. **What changed in JDK 24?** JEP 491: `synchronized` no longer pins; monitors are owned by the virtual thread, so it can unmount while holding or waiting for one, as I know it.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"After switching to virtual threads, throughput didn't change and only 8 requests progress at a time."** Pinning: a `synchronized` block around a blocking call (often in a driver or a logging library on JDK 21).
2. **"We switched to virtual threads and the database started timing out."** Unbounded concurrency: thousands of requests now wait for 20 connections; bound with the pool size or a semaphore.
3. **"CPU is at 100% and latency went up."** CPU-bound work on virtual threads; they don't add cores.
4. **"Memory grew after the switch."** A per-thread cache in `ThreadLocal`, now per request instead of per pooled thread.
5. **"The thread dump doesn't show the stuck request."** Platform-only tooling; use `jcmd Thread.dump_to_file` with JSON output.
6. **"Setting the scheduler's parallelism had no effect."** The property was set after the first virtual thread was created; pass it with `-D`.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 90 practice problems](day-90-practice-problems.md): P01–P12, each modelling a piece of today's machinery exactly (run queue, timers, parking locks, pinning, carriers, Little's law, the executor), with Python cross-checks and planted bugs.
- **Quick revision:**
  - Virtual thread = `Continuation` (stack in the heap) + scheduler (`ForkJoinPool`, one carrier per CPU).
  - Block → park → `yield` → unmount; unpark → resubmit → mount on any carrier.
  - JDK 21 pins inside `synchronized`, `Object.wait`, native frames; find with JFR; fix with `ReentrantLock`; JDK 24 fixed `synchronized`.
  - One virtual thread per task; never pool; bound scarce resources.
  - Daemon, priority 5, group VirtualThreads; `ThreadLocal` per thread.
  - Timed here: start 0.6–2.0 µs vs 51–56 µs; sleeping tasks 61–64 ms vs 1,009–1,013 ms; pinned 1,254–1,255 ms vs 50–51 ms.
