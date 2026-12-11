# Backend Day 34: the Java Memory Model and concurrency primitives (why a plain flag can spin forever, why `count++` loses updates even with `volatile`, reordering caught in the act, happens-before, synchronized vs ReentrantLock vs atomics vs LongAdder, a deadlock found with ThreadMXBean and two fixes, ConcurrentHashMap check-then-act races, CompletableFuture composition with fallbacks and timeouts)

**Goal:**
- Understand **what the Java Memory Model (JMM) promises** and what it doesn't: when one thread's write is guaranteed to be seen by another, and what "happens-before" means in practice.
- Know **which tool fixes which bug**: `volatile` for visibility, locks or atomics for read-modify-write, a lock order for deadlocks, `merge`/`compute` for maps, `CompletableFuture` for parallel calls.
- Be ready for the usual interview questions: "What does volatile do?", "Is `count++` atomic?", "synchronized vs ReentrantLock?", "How do you find and prevent a deadlock?", "Is ConcurrentHashMap enough?", "thenApply vs thenCompose?".

**How this was verified, honestly:**
- Everything below was run with JDK 21 (21.0.13.1) on 6 Dec 2026 on this machine (8 CPUs), nothing installed. The visibility test needs a JVM flag (`-Xint`), so that program starts **child JVMs**.
- **Concurrency bugs are timing-dependent.** I ran each program at least three times. Results that were the same every time are stated plainly; counts and timings that varied are given as ranges or in coarse buckets, and the programs print words ("LOST UPDATES", "some") rather than exact numbers where the number changes run to run. A bug not showing in a run never proves the code is correct.
- Statements about JVM and CPU internals I didn't measure (JIT hoisting, store buffers, lock implementation) are from memory, marked "as I know it".
- Builds on [Day 26](day-26-performance-pools-virtual-threads.md) (thread pools and virtual threads) and [Day 33](day-33-jvm-memory-garbage-collection.md) (JVM memory).

---

## 1. Simple explanation
> **In one line:** threads share memory, but without the right "signal" one thread may never see another's writes, or see them in a strange order, so Java gives you `volatile`, locks and atomic classes to make sharing safe.
>
> **Picture:** two children each with their own notebook copy of the class whiteboard; they only promise to re-copy the board when the teacher rings a bell, so without the bell one child keeps reading an old copy forever.

- **Each thread may work with its own copy** of shared values (in CPU caches, registers, or because the compiler kept a value in a local). The JMM says when copies must be refreshed.
- **Visibility:** "will thread B ever see what thread A wrote?" Fixed by `volatile`, locks, or other happens-before edges.
- **Atomicity:** "can two threads' read-modify-write steps interleave?" `count++` is three steps (read, add, write); fixed by locks or atomic classes, **not** by `volatile`.
- **Ordering:** the compiler and CPU may reorder independent reads and writes; another thread can observe the reordering. `volatile` and locks limit it.
- **Liveness:** with locks come deadlocks (threads waiting for each other forever); fixed by a lock order or timeouts.

## 2. Key definitions
> **In one line:** the words of a concurrency interview.
>
> **Picture:** labels on the bells and rules of the classroom.

| Term | Meaning |
|---|---|
| Data race | two threads access the same variable, at least one writes, with no happens-before between them |
| Race condition | a result depends on timing (a broader term; check-then-act on a thread-safe map is one without a data race) |
| Happens-before (HB) | the JMM rule: if A happens-before B, B sees A's writes (and everything before A) |
| `volatile` | a field whose reads and writes are never cached or reordered across; a write HB every later read of it |
| Monitor / `synchronized` | a lock built into every object; unlock HB every later lock of the same object |
| `ReentrantLock` | a lock object with `tryLock`, timeouts, interruptible waits and fairness options |
| Atomic (CAS) | compare-and-set: "write the new value only if the old one is still X", done by one CPU instruction |
| `LongAdder` | a counter split into cells per thread group, summed on read; fast under contention |
| Deadlock | each thread holds a lock the other one needs |
| Livelock / starvation | threads keep reacting to each other without progress / one thread never gets the lock |
| Safe publication | making an object visible to other threads together with its fully built state (final fields, volatile, locks, concurrent collections) |
| `CompletableFuture` | a result that arrives later, with callbacks to transform, combine and recover |

## 3. Visibility: a plain flag that never stops a thread
> **In one line:** a worker loop reading a plain `boolean` kept spinning after the main thread set it to `true`, in all 3 runs; with `volatile` it stopped every time.
>
> **Picture:** the child never looks up at the board because nobody rang the bell.

```java
import java.util.*;

// Can a thread miss another thread's write? A worker spins on a plain boolean flag; main sets it after 200 ms.
// Each case runs in a fresh child JVM with a 3-second limit, 3 times. Whether the plain version hangs depends on
// the JIT compiling the loop (it may hoist the read out of the loop); the JMM allows it, and it is not guaranteed.
public class Visibility {
    static boolean plain; static volatile boolean vol;
    public static class Plain { public static void main(String[] a) throws Exception {
        Thread t = new Thread(() -> { long n = 0; while (!plain) n++; System.out.println("worker saw the flag after " + (n > 0 ? "spinning" : "no spin")); });
        t.setDaemon(true); t.start(); Thread.sleep(200); plain = true; t.join(2_000); System.out.println(t.isAlive() ? "STILL SPINNING" : "STOPPED"); } }
    public static class Vol { public static void main(String[] a) throws Exception {
        Thread t = new Thread(() -> { long n = 0; while (!vol) n++; System.out.println("worker saw the flag after " + (n > 0 ? "spinning" : "no spin")); });
        t.setDaemon(true); t.start(); Thread.sleep(200); vol = true; t.join(2_000); System.out.println(t.isAlive() ? "STILL SPINNING" : "STOPPED"); } }
    static String run(String cls, String... flags) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"))); cmd.addAll(List.of(flags));
        cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "Visibility$" + cls));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()).trim().replace("\n", " / "); p.waitFor(); return out;
    }
    public static void main(String[] a) throws Exception {
        for (int i = 1; i <= 3; i++) System.out.println("plain boolean, run " + i + ":            " + run("Plain"));
        for (int i = 1; i <= 3; i++) System.out.println("volatile boolean, run " + i + ":         " + run("Vol"));
        System.out.println("plain boolean, interpreter only (-Xint): " + run("Plain", "-Xint"));
    }
}
```

Real output (JDK 21):

```text
plain boolean, run 1:            STILL SPINNING
plain boolean, run 2:            STILL SPINNING
plain boolean, run 3:            STILL SPINNING
volatile boolean, run 1:         worker saw the flag after spinning / STOPPED
volatile boolean, run 2:         worker saw the flag after spinning / STOPPED
volatile boolean, run 3:         worker saw the flag after spinning / STOPPED
plain boolean, interpreter only (-Xint): worker saw the flag after spinning / STOPPED
```

- **What happened (as I know it):** the JIT compiled `while (!plain) n++;` and, because no happens-before rule forces it to re-read a plain field, hoisted the read out of the loop: it became `if (!plain) while (true) n++;`. That's legal under the JMM.
- **Proof that it's the JIT:** with `-Xint` (interpreter only, no compilation) the same plain flag **stopped**. "It works in my debugger / in a quick test" is exactly how this bug hides.
- **`volatile` fixes visibility** because every read of a volatile field must see the latest write. It is the right tool for a stop flag, a "config reloaded" reference, or a status published by one thread.
- Also correct: an `AtomicBoolean`, or reading the flag inside `synchronized`. `Thread.interrupt()` is the built-in stop signal for blocking code.

## 4. Atomicity: `count++` loses updates, and five ways to count
> **In one line:** 8 threads × 1,000,000 increments gave less than 8,000,000 with a plain or a volatile `long`, and exactly 8,000,000 with `synchronized`, `ReentrantLock`, `AtomicLong` and `LongAdder`.
>
> **Picture:** two children read "5" from the board at the same moment, both write "6": one point is lost.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;

// 8 threads each add 1 a million times to a shared counter, six different ways. Correctness is exact;
// timings vary from run to run, so they are reported only as "fastest/slowest" ranks with rounded milliseconds.
public class LostUpdates {
    static long plain; static volatile long vol; static long synced; static final Object LOCK = new Object();
    static final AtomicLong atomic = new AtomicLong(); static final LongAdder adder = new LongAdder(); static final ReentrantLock rl = new ReentrantLock(); static long locked;
    static long time(Runnable body) throws Exception {
        Thread[] ts = new Thread[8]; long t0 = System.nanoTime();
        for (int i = 0; i < 8; i++) { ts[i] = new Thread(() -> { for (int k = 0; k < 1_000_000; k++) body.run(); }); ts[i].start(); }
        for (Thread t : ts) t.join(); return (System.nanoTime() - t0) / 1_000_000;
    }
    public static void main(String[] a) throws Exception {
        Map<String, long[]> res = new LinkedHashMap<>();
        res.put("plain long, count++", new long[]{time(() -> plain++), 0}); res.get("plain long, count++")[1] = plain;
        res.put("volatile long, count++", new long[]{time(() -> vol++), 0}); res.get("volatile long, count++")[1] = vol;
        res.put("synchronized block", new long[]{time(() -> { synchronized (LOCK) { synced++; } }), 0}); res.get("synchronized block")[1] = synced;
        res.put("ReentrantLock", new long[]{time(() -> { rl.lock(); try { locked++; } finally { rl.unlock(); } }), 0}); res.get("ReentrantLock")[1] = locked;
        res.put("AtomicLong.incrementAndGet", new long[]{time(atomic::incrementAndGet), 0}); res.get("AtomicLong.incrementAndGet")[1] = atomic.get();
        res.put("LongAdder.increment", new long[]{time(adder::increment), 0}); res.get("LongAdder.increment")[1] = adder.sum();
        for (var e : res.entrySet()) {
            long v = e.getValue()[1];
            System.out.printf("%-28s -> %s%n", e.getKey(), v == 8_000_000 ? "8,000,000 (correct)" : "LOST UPDATES: got " + (v < 8_000_000 ? "less than 8,000,000" : "more?!"));
        }
        String fastest = res.entrySet().stream().filter(e -> e.getValue()[1] == 8_000_000).min(Comparator.comparingLong(e -> e.getValue()[0])).get().getKey();
        System.out.println("fastest correct way in this run: " + fastest + " (timings vary; LongAdder is usually fastest under heavy contention)");
    }
}
```

Real output (JDK 21):

```text
plain long, count++          -> LOST UPDATES: got less than 8,000,000
volatile long, count++       -> LOST UPDATES: got less than 8,000,000
synchronized block           -> 8,000,000 (correct)
ReentrantLock                -> 8,000,000 (correct)
AtomicLong.incrementAndGet   -> 8,000,000 (correct)
LongAdder.increment          -> 8,000,000 (correct)
fastest correct way in this run: LongAdder.increment (timings vary; LongAdder is usually fastest under heavy contention)
```

**Dry run of a lost update** (count starts at 5):

| Step | Thread A | Thread B | count in memory |
|---|---|---|---|
| 1 | reads 5 | | 5 |
| 2 | | reads 5 | 5 |
| 3 | adds 1 → 6 | adds 1 → 6 | 5 |
| 4 | writes 6 | | 6 |
| 5 | | writes 6 | **6, not 7** |

- **`volatile` doesn't help:** each read and write is visible, but the three steps still interleave exactly as above.
- **`synchronized` and `ReentrantLock`** make the three steps one critical section. **`AtomicLong`** uses compare-and-set in a loop: "if it's still 5, make it 6; else re-read and retry".
- **`LongAdder` was the fastest correct way in each of my 3 runs** (timings vary; I'm not quoting them). As I know it, it spreads increments over several cells so threads don't fight over one value, and `sum()` adds the cells: great for metrics counters, wrong if you need an exact "read then decide" value.

## 5. Reordering: r1 = r2 = 0, which can't happen in program order
> **In one line:** two threads each write one variable and then read the other's; with plain fields both reads returned 0 in some trials, with volatile access never.
>
> **Picture:** each child writes on their own sticky note and reads the other's notebook before the note reaches it.

```java
import java.util.concurrent.atomic.*;

// The "store buffering" test. Thread A: x = 1; r1 = y.  Thread B: y = 1; r2 = x.
// With sequential consistency at least one thread must see the other's write, so r1 = r2 = 0 is impossible.
// The JMM allows it for plain fields (CPUs buffer stores; compilers may reorder). Volatile (here: AtomicIntegerArray
// get/set, which have volatile semantics) forbids it. Each trial uses its own array slots; the threads race through them.
public class Reordering {
    static final int N = 2_000_000;
    static int both0Plain() throws Exception {
        int[] x = new int[N], y = new int[N], r1 = new int[N], r2 = new int[N];
        Thread a = new Thread(() -> { for (int i = 0; i < N; i++) { x[i] = 1; r1[i] = y[i]; } });
        Thread b = new Thread(() -> { for (int i = 0; i < N; i++) { y[i] = 1; r2[i] = x[i]; } });
        a.start(); b.start(); a.join(); b.join(); int c = 0; for (int i = 0; i < N; i++) if (r1[i] == 0 && r2[i] == 0) c++; return c;
    }
    static int both0Volatile() throws Exception {
        AtomicIntegerArray x = new AtomicIntegerArray(N), y = new AtomicIntegerArray(N); int[] r1 = new int[N], r2 = new int[N];
        Thread a = new Thread(() -> { for (int i = 0; i < N; i++) { x.set(i, 1); r1[i] = y.get(i); } });
        Thread b = new Thread(() -> { for (int i = 0; i < N; i++) { y.set(i, 1); r2[i] = x.get(i); } });
        a.start(); b.start(); a.join(); b.join(); int c = 0; for (int i = 0; i < N; i++) if (r1[i] == 0 && r2[i] == 0) c++; return c;
    }
    public static void main(String[] a) throws Exception {
        int p = 0, v = 0; for (int k = 0; k < 5; k++) { p += both0Plain(); v += both0Volatile(); }
        System.out.printf("plain fields:    r1 = r2 = 0 seen %s in 5 x 2,000,000 trials%n", p > 0 ? "(yes, " + (p >= 1000 ? "thousands of times or more" : "a few times") + ")" : "0 times (not seen in this run; it is still allowed)");
        System.out.printf("volatile access: r1 = r2 = 0 seen %d times in 5 x 2,000,000 trials (forbidden by the JMM)%n", v);
    }
}
```

Real output (JDK 21):

```text
plain fields:    r1 = r2 = 0 seen (yes, thousands of times or more) in 5 x 2,000,000 trials
volatile access: r1 = r2 = 0 seen 0 times in 5 x 2,000,000 trials (forbidden by the JMM)
```

**Dry run: why 0/0 "can't happen" in any interleaving of the program order:**

| Order | r1 (A reads y) | r2 (B reads x) |
|---|---|---|
| A: x=1, r1=y, then B: y=1, r2=x | 0 | 1 |
| B: y=1, r2=x, then A: x=1, r1=y | 1 | 0 |
| A: x=1, B: y=1, A: r1=y, B: r2=x (and other mixes) | 1 | 1 |

- Every interleaving has at least one 1. Seeing **0 and 0** means a write was delayed after the following read. As I know it, x86 CPUs buffer stores (a "store buffer") so a later load can complete first; this is the one reordering x86 allows, and the JIT may reorder too.
- How often it showed up **varied a lot**: in one extra check I saw about 15,000 out of 2,000,000 trials in the first batch and 0 in the next two (the threads only overlap in time for part of a run). The program sums 5 batches; in each of my 3 runs the total was in the thousands. With volatile access: **0 in every run**, as the JMM requires.
- Lesson: you can't reason about shared plain fields by reading the code top to bottom. Use the happens-before rules below.

## 6. Happens-before: the rules you actually use
> **In one line:** if a happens-before edge connects a write to a read, the read sees the write and everything the writer did before it.
>
> **Picture:** the bell rings when the first child finishes writing, and the second child copies the whole board after hearing it.

The rules (as I know them from the JMM, JLS chapter 17):
1. **Program order:** each action in a thread HB later actions in that thread.
2. **Monitor:** unlocking a monitor HB every later lock of the same monitor (same for `Lock.unlock`/`lock`).
3. **Volatile:** a write to a volatile field HB every later read of that field.
4. **Thread start/join:** `t.start()` HB everything in `t`; everything in `t` HB a successful `t.join()`.
5. **Transitivity:** A HB B and B HB C ⇒ A HB C.
6. **Final fields:** after a constructor finishes, other threads see the final fields' values set in it (if `this` didn't escape the constructor).
7. **Library edges:** putting into a concurrent collection HB taking it out; `Executor.submit` HB the task runs; a task's completion HB `Future.get()` returning.

**Dry run: publishing a config object safely with a volatile reference**

| Step | Writer thread | Reader thread | Why the reader is safe |
|---|---|---|---|
| 1 | `Config c = new Config(); c.timeout = 30;` | | program order |
| 2 | `current = c;` (volatile write) | | |
| 3 | | `Config r = current;` (volatile read sees c) | rule 3: write HB read |
| 4 | | `r.timeout` is 30 | transitivity: step 1 HB step 2 HB step 3 |

If `current` weren't volatile, the reader could see the new reference but an old `timeout` (as I know it, a real risk with double-checked locking without `volatile`).

## 7. Locks: synchronized vs ReentrantLock, and read/write locks
> **In one line:** `synchronized` is simpler and released automatically; `ReentrantLock` adds tryLock, timeouts, interruptible waits and fairness, but you must unlock in `finally`.
>
> **Picture:** a classroom key on a hook vs a key in a lockbox with a timer.

| | `synchronized` | `ReentrantLock` | `ReentrantReadWriteLock` | `StampedLock` |
|---|---|---|---|---|
| Released automatically | yes, even on exceptions | no: `try { } finally { unlock(); }` | no | no |
| Try / timeout | no | `tryLock()`, `tryLock(t, unit)` | yes | yes |
| Interruptible wait | no | `lockInterruptibly()` | yes | partly |
| Many readers at once | no | no | yes | yes, plus optimistic reads |
| Re-entrant | yes | yes | yes | **no** |
| Conditions | `wait`/`notify` (one per object) | `newCondition()` (many) | yes | no |

- Both kinds are re-entrant (the same thread can lock again), as the names say for `ReentrantLock`.
- As I know it, in JDK 21 a virtual thread that blocks inside `synchronized` **pins** its carrier thread ([Day 26](day-26-performance-pools-virtual-threads.md)); `ReentrantLock` doesn't. Later JDKs reduce this, as I understand it.
- Keep critical sections small: never call a remote service or do I/O while holding a lock.

## 8. Deadlock: found with ThreadMXBean, fixed two ways
> **In one line:** two transfers locking accounts in opposite orders deadlocked every time; the JVM's `findDeadlockedThreads()` named both threads, and a fixed lock order or `tryLock` with back-off removed the deadlock.
>
> **Picture:** two children each holding one end of a skipping rope, each waiting for the other to let go.

```java
import java.lang.management.*; import java.util.concurrent.*; import java.util.concurrent.locks.*;

// Two transfers lock two accounts in opposite orders -> deadlock, found with ThreadMXBean (what a thread dump shows).
// Fixes: always lock in a fixed order (by account id), or tryLock with a timeout and back off.
public class Deadlocks {
    static final class Account { final int id; long balance = 1000; final ReentrantLock lock = new ReentrantLock(); Account(int id) { this.id = id; } }
    static void transferNaive(Account from, Account to, long amt, CountDownLatch bothHoldFirst) throws InterruptedException {
        from.lock.lock(); try { bothHoldFirst.countDown(); bothHoldFirst.await(); to.lock.lock(); try { from.balance -= amt; to.balance += amt; } finally { to.lock.unlock(); } } finally { from.lock.unlock(); } }
    static void transferOrdered(Account from, Account to, long amt) {
        Account first = from.id < to.id ? from : to, second = first == from ? to : from;      // a global lock order
        first.lock.lock(); try { second.lock.lock(); try { from.balance -= amt; to.balance += amt; } finally { second.lock.unlock(); } } finally { first.lock.unlock(); } }
    static int transferTry(Account from, Account to, long amt) throws InterruptedException {
        int tries = 0;
        while (true) { tries++;
            if (from.lock.tryLock(1, TimeUnit.MILLISECONDS)) { try { if (to.lock.tryLock(1, TimeUnit.MILLISECONDS)) { try { from.balance -= amt; to.balance += amt; return tries; } finally { to.lock.unlock(); } } } finally { from.lock.unlock(); } }
            Thread.sleep(ThreadLocalRandom.current().nextInt(1, 3));             // back off a random moment, then retry
        } }
    public static void main(String[] a) throws Exception {
        Account x = new Account(1), y = new Account(2); CountDownLatch l = new CountDownLatch(2);
        Thread t1 = new Thread(() -> { try { transferNaive(x, y, 10, l); } catch (InterruptedException e) { } }, "transfer-1-to-2");
        Thread t2 = new Thread(() -> { try { transferNaive(y, x, 20, l); } catch (InterruptedException e) { } }, "transfer-2-to-1");
        t1.setDaemon(true); t2.setDaemon(true); t1.start(); t2.start(); Thread.sleep(300);
        ThreadMXBean mx = ManagementFactory.getThreadMXBean(); long[] ids = mx.findDeadlockedThreads();
        System.out.println("naive opposite-order locking: deadlocked threads found = " + (ids == null ? 0 : ids.length));
        if (ids != null) for (ThreadInfo ti : mx.getThreadInfo(ids)) System.out.println("  " + ti.getThreadName() + " is " + ti.getThreadState() + ", waiting for a lock held by " + ti.getLockOwnerName());
        Account p = new Account(1), q = new Account(2); ExecutorService ex = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 10_000; i++) { boolean dir = i % 2 == 0; ex.submit(() -> transferOrdered(dir ? p : q, dir ? q : p, 1)); }
        ex.shutdown(); boolean done = ex.awaitTermination(30, TimeUnit.SECONDS);
        System.out.println("fixed lock order: 10,000 transfers both ways finished=" + done + ", total money " + (p.balance + q.balance) + " (still 2000)");
        Account m = new Account(1), n = new Account(2); ExecutorService ex2 = Executors.newFixedThreadPool(8); java.util.List<Future<Integer>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 2_000; i++) { boolean dir = i % 2 == 0; fs.add(ex2.submit(() -> transferTry(dir ? m : n, dir ? n : m, 1))); }
        int retried = 0; for (Future<Integer> f : fs) if (f.get() > 1) retried++; ex2.shutdown();
        System.out.println("tryLock with back-off: 2,000 transfers finished, total money " + (m.balance + n.balance) + "; " + (retried > 0 ? "some" : "none") + " needed a retry (the number varies)");
    }
}
```

Real output (JDK 21):

```text
naive opposite-order locking: deadlocked threads found = 2
  transfer-1-to-2 is WAITING, waiting for a lock held by transfer-2-to-1
  transfer-2-to-1 is WAITING, waiting for a lock held by transfer-1-to-2
fixed lock order: 10,000 transfers both ways finished=true, total money 2000 (still 2000)
tryLock with back-off: 2,000 transfers finished, total money 2000; some needed a retry (the number varies)
```

**Dry run of the deadlock** (a latch makes sure both threads hold their first lock before asking for the second, so it happens every time):

| Step | transfer-1-to-2 | transfer-2-to-1 |
|---|---|---|
| 1 | locks account 1 | locks account 2 |
| 2 | waits for account 2 (held by the other) | waits for account 1 (held by the other) |
| 3 | waits forever | waits forever |

- **The four conditions** for a deadlock (as usually taught): mutual exclusion, hold and wait, no preemption, circular wait. Break any one; the lock order breaks "circular wait".
- **Fix 1: a global lock order.** Lock the account with the smaller id first, whatever the transfer's direction: 10,000 transfers both ways finished and the total stayed 2,000.
- **Fix 2: `tryLock` with a timeout, release everything, wait a random moment, retry.** All 2,000 transfers finished; in my runs some needed a retry (the number varies). The random back-off avoids a livelock where both threads keep retrying in step.
- **In production:** `jstack <pid>` or `jcmd <pid> Thread.print` prints "Found one Java-level deadlock" with the threads and locks (as I know it; not run here). The program's `ThreadMXBean` is the same data from inside the JVM, and is how a health check can detect it.

## 9. ConcurrentHashMap: thread-safe calls, unsafe sequences
> **In one line:** `get()` then `put()` on a `ConcurrentHashMap` lost counts and ran a slow cache load more than once per key; `merge()` and `computeIfAbsent()` did each job in one atomic step.
>
> **Picture:** the shared notebook lets only one child write at a time, but two children both checked "no entry yet" before either wrote.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// ConcurrentHashMap is thread-safe per call, but "get, then put" is two calls: other threads can run in between.
public class MapRaces {
    static void run8(Runnable r) throws Exception { Thread[] t = new Thread[8]; for (int i = 0; i < 8; i++) { t[i] = new Thread(r); t[i].start(); } for (Thread x : t) x.join(); }
    public static void main(String[] a) throws Exception {
        ConcurrentHashMap<String, Integer> m1 = new ConcurrentHashMap<>(), m2 = new ConcurrentHashMap<>();
        run8(() -> { for (int i = 0; i < 100_000; i++) { String k = "k" + (i % 10); Integer v = m1.get(k); m1.put(k, v == null ? 1 : v + 1); } });   // check-then-act
        run8(() -> { for (int i = 0; i < 100_000; i++) m2.merge("k" + (i % 10), 1, Integer::sum); });                                               // one atomic step
        int s1 = m1.values().stream().mapToInt(Integer::intValue).sum(), s2 = m2.values().stream().mapToInt(Integer::intValue).sum();
        System.out.println("word counts, get() then put(): " + (s1 == 800_000 ? "800,000" : "LOST UPDATES (less than 800,000)") + "; merge(): " + s2);
        ConcurrentHashMap<String, String> c1 = new ConcurrentHashMap<>(), c2 = new ConcurrentHashMap<>(); AtomicInteger loads1 = new AtomicInteger(), loads2 = new AtomicInteger();
        CyclicBarrier go = new CyclicBarrier(8);
        run8(() -> { try { go.await(); } catch (Exception e) { } for (int i = 0; i < 50; i++) { String k = "user" + i;
            if (c1.get(k) == null) { loads1.incrementAndGet(); sleep1(); c1.putIfAbsent(k, "profile of " + k); } } });   // the slow load can run 8 times
        CyclicBarrier go2 = new CyclicBarrier(8);
        run8(() -> { try { go2.await(); } catch (Exception e) { } for (int i = 0; i < 50; i++) { String k = "user" + i;
            c2.computeIfAbsent(k, kk -> { loads2.incrementAndGet(); sleep1(); return "profile of " + kk; }); } });   // at most once per key
        System.out.println("cache of 50 keys, 8 threads: get-then-putIfAbsent ran the slow load " + (loads1.get() > 50 ? "more than 50 times" : loads1.get() + " times")
            + "; computeIfAbsent ran it " + loads2.get() + " times");
    }
    static void sleep1() { try { Thread.sleep(1); } catch (InterruptedException e) { } }
}
```

Real output (JDK 21):

```text
word counts, get() then put(): LOST UPDATES (less than 800,000); merge(): 800000
cache of 50 keys, 8 threads: get-then-putIfAbsent ran the slow load more than 50 times; computeIfAbsent ran it 50 times
```

- **Each call is atomic; a sequence of calls is not.** "If absent then put" and "get then put(old + 1)" are check-then-act races, the same bug as `count++` one level up.
- **The atomic forms:** `merge(k, 1, Integer::sum)`, `compute`, `computeIfAbsent`, `putIfAbsent`, `replace(k, old, new)`. As I know it, `computeIfAbsent` runs the loader at most once per key while other callers for the same key wait, so keep the loader short and **never** modify the same map from inside it.
- **Iteration is weakly consistent:** no `ConcurrentModificationException`, but you may or may not see updates made during the loop. `size()` is an estimate while others write.
- A plain `HashMap` shared between writers can lose entries or corrupt itself (as I know it; not run here); `Collections.synchronizedMap` is safe per call but has the same check-then-act problem.

## 10. CompletableFuture: parallel calls, fallbacks and timeouts
> **In one line:** two calls of 100 and 150 ms took about 250 ms one after another and about 150 ms with `thenCombine`; `exceptionally` and `orTimeout` turned failures into defaults.
>
> **Picture:** sending two children to fetch two books at once, instead of one child fetching both one after the other.

```java
import java.util.*; import java.util.concurrent.*;

// CompletableFuture: run two slow calls in parallel and combine, fan out with allOf, fall back on errors and timeouts.
// The "services" sleep a fixed time; elapsed times are reported in coarse buckets because exact times vary.
public class Futures {
    static String slow(String what, int ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { } return what; }
    static String bucket(long ms) { return ms < 190 ? "under 190 ms" : ms < 240 ? "190-240 ms" : ms < 300 ? "240-300 ms" : "300 ms or more"; }
    public static void main(String[] a) throws Exception {
        ExecutorService io = Executors.newFixedThreadPool(8);
        long t0 = System.nanoTime();
        String seq = slow("user", 100) + " + " + slow("orders", 150);
        System.out.println("one after another: " + seq + " in " + bucket((System.nanoTime() - t0) / 1_000_000) + " (about 250 expected)");
        t0 = System.nanoTime();
        String par = CompletableFuture.supplyAsync(() -> slow("user", 100), io).thenCombine(CompletableFuture.supplyAsync(() -> slow("orders", 150), io), (u, o) -> u + " + " + o).join();
        System.out.println("thenCombine in parallel: " + par + " in " + bucket((System.nanoTime() - t0) / 1_000_000) + " (about 150 expected: the slower call)");
        t0 = System.nanoTime(); List<CompletableFuture<String>> all = new ArrayList<>();
        for (int i = 1; i <= 8; i++) { int n = i; all.add(CompletableFuture.supplyAsync(() -> slow("p" + n, 150), io)); }
        CompletableFuture.allOf(all.toArray(new CompletableFuture[0])).join();
        System.out.println("allOf 8 calls of 150 ms on 8 threads: " + all.stream().map(CompletableFuture::join).toList() + " in " + bucket((System.nanoTime() - t0) / 1_000_000));
        String chained = CompletableFuture.supplyAsync(() -> 42, io).thenCompose(id -> CompletableFuture.supplyAsync(() -> "order-" + id, io)).thenApply(String::toUpperCase).join();
        System.out.println("thenCompose (a call that needs the first result) then thenApply: " + chained);
        String fallback = CompletableFuture.supplyAsync(() -> { if (true) throw new IllegalStateException("pricing down"); return "price"; }, io)
            .exceptionally(e -> "cached price (because: " + e.getCause().getMessage() + ")").join();
        System.out.println("exceptionally: " + fallback);
        String timed = CompletableFuture.supplyAsync(() -> slow("late answer", 500), io).orTimeout(50, TimeUnit.MILLISECONDS)
            .exceptionally(e -> "default after " + e.getClass().getSimpleName()).join();
        System.out.println("orTimeout(50 ms) on a 500 ms call: " + timed);
        String noFallback; try { CompletableFuture.supplyAsync(() -> { throw new IllegalArgumentException("bad id"); }, io).join(); noFallback = "no error?"; }
        catch (CompletionException e) { noFallback = "join() threw CompletionException wrapping " + e.getCause().getClass().getSimpleName() + ": " + e.getCause().getMessage(); }
        System.out.println(noFallback);
        io.shutdownNow();
    }
}
```

Real output (JDK 21):

```text
one after another: user + orders in 240-300 ms (about 250 expected)
thenCombine in parallel: user + orders in under 190 ms (about 150 expected: the slower call)
allOf 8 calls of 150 ms on 8 threads: [p1, p2, p3, p4, p5, p6, p7, p8] in under 190 ms
thenCompose (a call that needs the first result) then thenApply: ORDER-42
exceptionally: cached price (because: pricing down)
orTimeout(50 ms) on a 500 ms call: default after TimeoutException
join() threw CompletionException wrapping IllegalArgumentException: bad id
```

- **Parallel cost = the slowest call**, not the sum (timings shown in buckets; they vary by a few ms per run). Eight 150 ms calls on an 8-thread pool also finished in under 190 ms; on a smaller pool they would queue.
- **`thenApply` vs `thenCompose`:** `thenApply(f)` when `f` returns a value; `thenCompose(f)` when `f` itself returns a `CompletableFuture` (otherwise you get a future of a future). Like `map` vs `flatMap`.
- **Errors:** an exception inside a stage completes the future exceptionally; `join()` throws `CompletionException` wrapping it (`get()` throws `ExecutionException`). `exceptionally` gives a fallback, `handle` sees both value and error.
- **Timeouts:** `orTimeout(50 ms)` completes the future with `TimeoutException`; `completeOnTimeout(value, ...)` gives a default instead. As I know it, neither stops the slow task itself: it keeps running on its thread.
- **Always pass an executor for blocking work.** Without one, `supplyAsync` uses the shared `ForkJoinPool.commonPool()` (as I know it, sized to CPUs − 1), which blocking calls can starve. With virtual threads, `Executors.newVirtualThreadPerTaskExecutor()` is a good choice for I/O ([Day 26](day-26-performance-pools-virtual-threads.md)).

## 11. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the classroom's bell and lock cupboard.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `volatile` field | reads/writes go to memory order with fences (as I know it) | an `AtomicX.get/set` | a little more than a plain field |
| `synchronized (o) { }` | lock o's monitor; spins then parks when contended (as I know it) | `lock(); try { } finally { unlock(); }` | cheap uncontended |
| `ReentrantLock` | a queue of waiting threads built on `AbstractQueuedSynchronizer` and CAS | `synchronized` + extras | similar |
| `AtomicLong.incrementAndGet` | a CAS loop (one atomic CPU instruction on x86, as I know it) | `synchronized` `++` | cheap; slows under heavy contention |
| `LongAdder` | per-thread-group cells, `sum()` adds them | many `AtomicLong`s | fastest under contention; `sum()` not a snapshot |
| `AtomicIntegerArray.get/set` | volatile semantics per element | a volatile array element (which Java doesn't have) | small |
| `ThreadMXBean.findDeadlockedThreads()` | the JVM checks the lock-wait graph for cycles | `jstack` | ms |
| `CountDownLatch` / `CyclicBarrier` | wait until N arrivals / N threads meet, reusable | `join` / manual counting | small |
| `ConcurrentHashMap.merge / computeIfAbsent` | lock one bin, run the function, write | `synchronized` get+put | O(1) average |
| `CompletableFuture.supplyAsync(f, ex)` | runs f on ex, completes the future, triggers dependent stages | `ex.submit` + callbacks | one task |
| `thenCombine / allOf / thenCompose` | a stage that waits for two / all / a nested future | `join()` each | - |
| `orTimeout / exceptionally` | a scheduled timer completes it with `TimeoutException` / maps the error to a value | try/catch around `get(timeout)` | - |
| `ProcessBuilder` + `ProcessHandle.current().info().command()` | starts a child JVM with `-Xint` | `Runtime.exec` | ~0.1–0.3 s |

## 12. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the broken bells in the lost-and-found.

1. Stopping a thread with a plain `boolean` (it may never stop).
2. Believing `volatile` makes `count++` atomic.
3. Check-then-act on a concurrent map (`if (!map.containsKey(k)) map.put(k, v)`).
4. Locking in different orders in different places (deadlock under load).
5. Forgetting `unlock()` in `finally` with `ReentrantLock`.
6. Holding a lock while doing I/O or calling another service.
7. Double-checked locking without `volatile`.
8. Letting `this` escape from a constructor (starting a thread or registering a listener there).
9. Blocking calls in `CompletableFuture` stages on the common pool.
10. `thenApply` with a function that returns a future (a future of a future).
11. Swallowing exceptions in futures: nobody calls `join()`, so the error is never seen.
12. "It passed the test 10 times" as proof of thread safety.

## 13. Every-corner checklist
> **In one line:** questions to ask before calling code thread-safe.
>
> **Picture:** the teacher's checklist before leaving children alone.

- Which fields are shared between threads? For each: immutable, volatile, guarded by a named lock, or confined to one thread?
- Every read-modify-write (counters, check-then-act, put-if-absent) atomic?
- More than one lock taken anywhere? A documented order, or `tryLock` with timeouts?
- Locks released in `finally`? No I/O inside critical sections?
- Objects shared through a safe publication (final fields, volatile, concurrent collection)?
- Futures: own executor, timeouts, a fallback, and errors logged?
- Tested under load with many threads, and with thread dumps checked for blocked threads?

## 14. Interview questions with answers
> **In one line:** short answers for the concurrency round.
>
> **Picture:** the whiteboard round.

1. **What does `volatile` guarantee?** Visibility (a write HB later reads) and no reordering across it; not atomicity of compound actions.
2. **Is `count++` atomic?** No: read, add, write; use `AtomicLong`, `LongAdder` or a lock.
3. **What is happens-before?** The JMM's ordering rule: if A HB B, B sees A's effects. Edges come from locks, volatile, thread start/join and concurrent libraries.
4. **`synchronized` vs `ReentrantLock`?** Same mutual exclusion and visibility; the lock adds tryLock, timeouts, interruptibility, several conditions and fairness, but needs `finally`.
5. **`AtomicLong` vs `LongAdder`?** CAS on one value, exact reads; striped cells, faster under contention, `sum()` not a consistent snapshot.
6. **How do you detect a deadlock?** A thread dump (`jstack`, `jcmd Thread.print`) or `ThreadMXBean.findDeadlockedThreads()`.
7. **How do you prevent one?** A global lock order, `tryLock` with timeouts and back-off, fewer locks, or no shared state (message passing).
8. **Is `ConcurrentHashMap` enough?** For single calls yes; compound logic needs `compute`/`merge`/`computeIfAbsent`.
9. **Why must double-checked locking use `volatile`?** Without it another thread may see the reference before the constructor's writes.
10. **`thenApply` vs `thenCompose`?** map vs flatMap: a value vs a function returning another future.
11. **What does `join()` throw?** `CompletionException` wrapping the real cause; `get()` throws checked `ExecutionException`.
12. **What is false sharing?** (as I know it) two threads writing different variables on the same CPU cache line slow each other; `LongAdder` pads its cells to avoid it.
13. **Why are immutable objects thread-safe?** No writes after construction, and final fields are safely published.
14. **What is a livelock?** Threads keep responding to each other (e.g. both back off and retry in step) without progress; random back-off fixes it.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the classroom's incident notebook.

1. **A shutdown hook sets `running = false` but the worker never stops in production, only in the debugger.** A plain flag hoisted by the JIT: make it `volatile` or use interrupts.
2. **A request counter is a little low under load.** `count++` on a shared field: use `LongAdder`.
3. **The app freezes once a week; CPU is idle.** Take thread dumps: "Found one Java-level deadlock"; fix the lock order.
4. **A cache calls the database 8 times for the same key at startup.** get-then-put race: use `computeIfAbsent` (or a loading cache).
5. **An endpoint calling three services takes the sum of their latencies.** Call them in parallel with `CompletableFuture` and `allOf`, each with `orTimeout` and a fallback.
6. **All async calls stop under load.** Blocking calls on `commonPool` starved it: use a dedicated (or virtual-thread) executor.
7. **A singleton occasionally returns half-initialised config.** Double-checked locking without `volatile`, or `this` escaping the constructor.
8. **Two services transfer money between accounts and sometimes hang.** Opposite lock order (or DB row lock order): lock by account id.

## 16. Practice tasks and quick revision
> **In one line:** the 12-problem set is [day-34-practice-problems.md](day-34-practice-problems.md); the card below is the day on one page.
>
> **Picture:** the gym after the lecture and the sticky note on the door.

Practice: interleaving enumeration for lost updates, store buffering outcomes, happens-before chains, CAS retry loops, a striped counter, deadlock detection in a wait-for graph, lock ordering, check-then-act on a map, a bounded blocking queue, a read-write lock simulation, future dependency timing, and timeouts with fallbacks.

Revision card:
- Visibility (`volatile`), atomicity (locks, atomics), ordering (HB rules); a plain flag can spin forever.
- `count++` is three steps; `volatile` doesn't fix it; `LongAdder` for hot counters.
- HB: program order, unlock→lock, volatile write→read, start/join, final fields, concurrent collections, transitivity.
- Deadlock = circular wait: one lock order, or tryLock + random back-off; find with thread dumps.
- CHM: use `merge`/`compute`/`computeIfAbsent`, never get-then-put.
- CompletableFuture: parallel = slowest call; thenCompose for nested futures; own executor; timeouts and fallbacks.
