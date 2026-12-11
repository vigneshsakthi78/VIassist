# Backend Day 68: Locks and Synchronizers in Depth (what `java.util.concurrent.locks` and its neighbours give you beyond `synchronized`: `ReentrantLock` with hold counts, timed and interruptible acquisition and fairness; `Condition`s for a bounded buffer; `ReentrantReadWriteLock` with downgrade but no upgrade; `StampedLock`'s optimistic reads; `Semaphore`, `CountDownLatch`, `CyclicBarrier` and `Phaser`; a deadlock found by `ThreadMXBean` and avoided by lock ordering; and, timed, a read-mostly workload at 5.0–6.1 million operations a second under `synchronized` against 104.3–122.1 under optimistic reads, and a fair lock at least 160 times slower than an unfair one)

**Goal:**
- Pick the right tool when two threads share state in a Java service: a plain `synchronized` block, a `ReentrantLock` (when you need `tryLock`, timeouts, interruption, fairness or several conditions), a **read-write lock** or a **`StampedLock`** (when reads dominate), or a **synchronizer** (`Semaphore` to limit concurrency, `CountDownLatch` to wait for events, `CyclicBarrier` and `Phaser` to move in steps).
- Know the traps: unlocking in `finally`, **reentrancy** and hold counts, why a **read lock can't be upgraded**, why a **fair** lock is slow, **lost wakeups** and `while` loops around `await`, **deadlocks** and how to find and avoid them, and what **no lock at all** does to a counter.
- Ready for: "`synchronized` or `ReentrantLock`?", "How do you implement a bounded blocking queue?", "When does a read-write lock help?", "What is an optimistic read?", "Find the deadlock in this thread dump", "Limit calls to a downstream service to 10 at a time".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about the JDK's internals (AQS queues, barging, how `StampedLock` encodes its state, what the JIT does with a plain field) is as I know them from its source and docs, and is checked against what the programs printed wherever the output shows it.
- `LockLab` printed the same output on 6 runs (md5 `1427afec`), and the pasted output is a 7th. It uses real threads, but every fact it prints is forced: latches and barriers make the threads reach each state before it is printed, and the fair-lock section waits until each thread is in the lock's queue before starting the next.
- `LockBench` runs each case twice in one JVM and prints the second; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Every run checks that no reader saw a half-done write and that the locked counters lost nothing.
- **One thing I changed after a run:** the `Phaser` line first printed its phase as −2,147,483,645 with no explanation; a terminated phaser reports `Integer.MIN_VALUE` + its last phase, so the lab now prints `isTerminated()` and the decoded phase (3).
- **What the runs showed:**
  - **`ReentrantLock`:** the hold count went 2, 1, 0; unlocking without holding it threw `IllegalMonitorStateException`; `tryLock(200 ms)` against a holder gave up after at least 200 ms; a thread waiting in `lockInterruptibly()` left with `InterruptedException`; a fair lock handed over in exactly the queue order C, A, D, B.
  - **Conditions:** 3 producers and 3 consumers moved 30,000 items through a 4-slot buffer with the right sum and never more than 4 items held.
  - **Read-write and stamped locks:** 4 readers held a read lock at once while `writeLock().tryLock()` failed; a write lock downgraded to a read lock, but a reader could not upgrade. An optimistic `StampedLock` stamp validated until a writer took the lock and never again after.
  - **Synchronizers:** 3 permits kept 10 tasks to at most 3 at a time; a `CyclicBarrier` ran its action once in each of 5 rounds; a `CountDownLatch` stopped at 0; a `Phaser` terminated when its last party left.
  - **Deadlock:** two transfers locking two accounts in opposite orders deadlocked; `findDeadlockedThreads()` named both, each waiting for the other; interrupts broke it; with a global lock order, 160,000 transfers both ways finished.
  - **Timed:** with 8 threads and 1 write in 20 operations: `synchronized` 5.0–6.1 million operations a second, `ReentrantLock` 25.0–32.1, `ReentrantReadWriteLock` 12.4–14.2, `StampedLock` with optimistic reads 104.3–122.1. A tight lock/unlock loop: unfair 37.34–43.95 million pairs a second, fair 0.20–0.23. With no lock, 8 threads adding 1,000,000 each to a plain field lost 48.5–79.1% of the increments.
- Builds on [Day 34](day-34-java-memory-model-concurrency.md) (visibility, `volatile`, atomics), [Day 26](day-26-performance-pools-virtual-threads.md) (pools and virtual threads), [Day 59](day-59-backpressure-and-bounded-queues.md) (bounded queues), [Day 58](day-58-diagnosing-a-running-jvm.md) (thread dumps) and [Day 67](day-67-parallel-streams-and-fork-join.md); low-level design [Day 57](../low-level-design/day-57-lock-manager.md) builds a database lock manager with deadlock detection.

---

## 1. Simple explanation
> **In one line:** a lock lets one thread at a time (or many readers at a time) touch shared state; a synchronizer lets threads wait for each other or for a resource; the extra features of `java.util.concurrent` exist for timeouts, interruption, fairness, read-heavy data and coordination.
>
> **Picture:** a single-key bathroom (a lock), a key you can wait for with a stopwatch and give up on (`tryLock`), a library reading room that many can read in but only an empty room can be repainted (a read-write lock), a ticket dispenser with three tickets (a semaphore), and a tour guide who waits until the whole group has arrived before moving on (a barrier).

## 2. Key definitions
> **In one line:** the words of Java locking.
>
> **Picture:** the labels on the keys and doors.

- **Mutual exclusion:** at most one thread inside the critical section. `synchronized` and `ReentrantLock` both give it, plus the memory visibility of [Day 34](day-34-java-memory-model-concurrency.md): what one thread wrote before unlocking, the next one sees after locking.
- **Reentrant:** the owner can lock again without blocking; the lock counts holds and is free only when the count returns to 0.
- **AQS (`AbstractQueuedSynchronizer`):** the queue of waiting threads behind `ReentrantLock`, `Semaphore`, `CountDownLatch` and `ReentrantReadWriteLock`, as I know it.
- **Fair against unfair (barging):** a fair lock gives the lock to the longest waiter; an unfair one lets an arriving thread take it if it happens to be free, which is faster because the lock isn't handed to a thread that must first be woken.
- **`Condition`:** a wait set tied to a lock (`await`, `signal`, `signalAll`), like `wait`/`notify` but with as many as you need per lock.
- **Read-write lock:** many readers or one writer. **Downgrade:** a writer takes the read lock before releasing the write lock. **Upgrade:** a reader taking the write lock, which `ReentrantReadWriteLock` doesn't allow.
- **`StampedLock`:** a non-reentrant lock with write, read and **optimistic read** modes; an optimistic read takes a stamp, reads, and then `validate(stamp)` says whether a writer intervened.
- **`Semaphore`:** a counter of permits; `acquire` waits for one, `release` returns one.
- **`CountDownLatch`:** waits until a count reaches 0, once. **`CyclicBarrier`:** waits until N threads arrive, then resets. **`Phaser`:** a barrier whose parties can register and leave, phase by phase.
- **Deadlock:** threads each holding a lock the other needs, forever. **Lock ordering:** always taking locks in one global order, which makes a cycle impossible.

## 3. The program: every lock and synchronizer, forced into each state
> **In one line:** eight small experiments, each printing only what the latches make certain.
>
> **Picture:** a lab bench where each experiment is set up so it can only come out one way.

```java
import java.lang.management.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class LockLab {                                                          // each fact printed here is forced by latches or a single thread, so the output is the same every run
    static void waitQueued(ReentrantLock l, Thread t) throws InterruptedException { while (!l.hasQueuedThread(t)) Thread.sleep(1); }
    public static void main(String[] args) throws Exception {
        System.out.println("-- 1. ReentrantLock: reentrancy and ownership --");
        ReentrantLock lock = new ReentrantLock();
        lock.lock(); lock.lock(); System.out.println("after two lock(): held by me " + lock.isHeldByCurrentThread() + ", hold count " + lock.getHoldCount());
        lock.unlock(); System.out.println("after one unlock(): hold count " + lock.getHoldCount() + ", locked " + lock.isLocked());
        lock.unlock(); System.out.println("after the second: hold count " + lock.getHoldCount() + ", locked " + lock.isLocked());
        try { lock.unlock(); } catch (IllegalMonitorStateException e) { System.out.println("unlock() without holding it: " + e.getClass().getSimpleName()); }

        System.out.println("-- 2. tryLock with a timeout, and lockInterruptibly --");
        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread holder = new Thread(() -> { lock.lock(); try { held.countDown(); release.await(); } catch (InterruptedException e) { } finally { lock.unlock(); } }, "holder");
        holder.start(); held.await();
        long t0 = System.nanoTime(); boolean got = lock.tryLock(200, TimeUnit.MILLISECONDS); long waited = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("tryLock(200 ms) while another thread holds it: " + got + ", waited at least 200 ms: " + (waited >= 200));
        AtomicReference<String> seen = new AtomicReference<>();
        Thread waiter = new Thread(() -> { try { lock.lockInterruptibly(); lock.unlock(); seen.set("got the lock"); } catch (InterruptedException e) { seen.set("InterruptedException while waiting"); } }, "waiter");
        waiter.start(); waitQueued(lock, waiter); waiter.interrupt(); waiter.join();
        System.out.println("a thread waiting in lockInterruptibly() is interrupted: " + seen.get());
        release.countDown(); holder.join();
        System.out.println("tryLock() after the holder released it: " + lock.tryLock()); lock.unlock();

        System.out.println("-- 3. a fair lock hands over in queue order --");
        ReentrantLock fair = new ReentrantLock(true); List<String> order = Collections.synchronizedList(new ArrayList<>());
        fair.lock(); List<Thread> ts = new ArrayList<>();
        for (String name : List.of("C", "A", "D", "B")) { Thread t = new Thread(() -> { fair.lock(); order.add(name); fair.unlock(); }, name); t.start(); waitQueued(fair, t); ts.add(t); }
        System.out.println("queued in the order C, A, D, B; queue length " + fair.getQueueLength()); fair.unlock(); for (Thread t : ts) t.join();
        System.out.println("acquired in the order " + order);

        System.out.println("-- 4. Condition: a bounded buffer with two conditions --");
        BoundedBuffer buf = new BoundedBuffer(4); AtomicLong sum = new AtomicLong(); List<Thread> pc = new ArrayList<>();
        for (int p = 0; p < 3; p++) { final int base = p * 10_000; pc.add(new Thread(() -> { for (int i = 1; i <= 10_000; i++) buf.put(base + i); })); }
        for (int c = 0; c < 3; c++) pc.add(new Thread(() -> { for (int i = 0; i < 10_000; i++) sum.addAndGet(buf.take()); }));
        for (Thread t : pc) t.start(); for (Thread t : pc) t.join();
        long want = 0; for (int i = 1; i <= 30_000; i++) want += i;
        System.out.println("3 producers and 3 consumers moved 30,000 items through 4 slots: sum correct " + (sum.get() == want) + ", never more than 4 held: " + (buf.maxSize <= 4) + ", empty at the end: " + (buf.size == 0));

        System.out.println("-- 5. ReentrantReadWriteLock: shared readers, an exclusive writer, downgrade but no upgrade --");
        ReentrantReadWriteLock rw = new ReentrantReadWriteLock(); CountDownLatch allIn = new CountDownLatch(4), out = new CountDownLatch(1); List<Thread> rs = new ArrayList<>();
        for (int i = 0; i < 4; i++) { Thread t = new Thread(() -> { rw.readLock().lock(); try { allIn.countDown(); out.await(); } catch (InterruptedException e) { } finally { rw.readLock().unlock(); } }); t.start(); rs.add(t); }
        allIn.await(); System.out.println("readers holding the read lock at once: " + rw.getReadLockCount());
        System.out.println("writeLock().tryLock() while they read: " + rw.writeLock().tryLock()); out.countDown(); for (Thread t : rs) t.join();
        rw.writeLock().lock(); rw.readLock().lock(); rw.writeLock().unlock();
        System.out.println("downgrade (take the read lock while writing, then release the write lock): read holds " + rw.getReadHoldCount() + ", write locked " + rw.isWriteLocked());
        System.out.println("upgrade attempt (writeLock().tryLock() while holding the read lock): " + rw.writeLock().tryLock() + " (a blocking lock() here would wait forever)"); rw.readLock().unlock();

        System.out.println("-- 6. StampedLock: optimistic reads --");
        StampedLock sl = new StampedLock(); long s1 = sl.tryOptimisticRead();
        System.out.println("optimistic stamp is non-zero: " + (s1 != 0) + "; validate with no write in between: " + sl.validate(s1));
        long w = sl.writeLock(); System.out.println("tryOptimisticRead() while a writer holds it returns 0: " + (sl.tryOptimisticRead() == 0) + "; the earlier stamp validates: " + sl.validate(s1));
        sl.unlockWrite(w); System.out.println("after the write is released, the earlier stamp validates: " + sl.validate(s1) + "; a new one does: " + sl.validate(sl.tryOptimisticRead()));
        long r = sl.readLock(); long up = sl.tryConvertToWriteLock(r); System.out.println("the only reader converts to a write lock: " + (up != 0)); sl.unlockWrite(up);

        System.out.println("-- 7. Semaphore, CountDownLatch, CyclicBarrier, Phaser --");
        Semaphore sem = new Semaphore(3); AtomicInteger inside = new AtomicInteger(), max = new AtomicInteger(); ExecutorService pool = Executors.newFixedThreadPool(10); CyclicBarrier firstThree = new CyclicBarrier(3);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 10; i++) { final int id = i; fs.add(pool.submit(() -> { sem.acquire(); try { int n = inside.incrementAndGet(); max.accumulateAndGet(n, Math::max); if (id < 3) firstThree.await(); Thread.sleep(2); inside.decrementAndGet(); } finally { sem.release(); } return null; })); }
        for (Future<?> f : fs) f.get();
        System.out.println("10 tasks, 3 permits: most inside at once " + max.get() + "; permits back at the end " + sem.availablePermits());
        AtomicInteger actions = new AtomicInteger(); CyclicBarrier bar = new CyclicBarrier(4, actions::incrementAndGet); List<Future<?>> bs = new ArrayList<>();
        for (int i = 0; i < 4; i++) bs.add(pool.submit(() -> { for (int round = 0; round < 5; round++) bar.await(); return null; }));
        for (Future<?> f : bs) f.get(); System.out.println("CyclicBarrier(4) used for 5 rounds: barrier action ran " + actions.get() + " times; it is reusable, a CountDownLatch is not");
        CountDownLatch once = new CountDownLatch(2); once.countDown(); once.countDown(); once.countDown(); System.out.println("CountDownLatch(2) counted down 3 times: count " + once.getCount() + " (it stops at 0)");
        Phaser ph = new Phaser(3); List<Future<Integer>> ps = new ArrayList<>();
        for (int i = 0; i < 3; i++) { final int rounds = i + 1; ps.add(pool.submit(() -> { for (int k = 1; k < rounds; k++) ph.arriveAndAwaitAdvance(); ph.arriveAndDeregister(); return rounds; })); }
        for (Future<Integer> f : ps) f.get(); System.out.println("Phaser with 3 parties that leave after 1, 2 and 3 rounds: terminated " + ph.isTerminated() + ", getPhase() " + ph.getPhase() + " = Integer.MIN_VALUE + " + (ph.getPhase() - Integer.MIN_VALUE) + " (the phase it reached), registered " + ph.getRegisteredParties());
        pool.shutdown();

        System.out.println("-- 8. a deadlock, found by ThreadMXBean, then broken by interrupts --");
        ReentrantLock a = new ReentrantLock(), b = new ReentrantLock(); CyclicBarrier both = new CyclicBarrier(2);
        Thread t1 = new Thread(() -> lockBoth(a, b, both), "transfer A->B"), t2 = new Thread(() -> lockBoth(b, a, both), "transfer B->A"); t1.start(); t2.start();
        ThreadMXBean mx = ManagementFactory.getThreadMXBean(); long[] dl = null; for (int i = 0; i < 500 && dl == null; i++) { Thread.sleep(5); dl = mx.findDeadlockedThreads(); }
        List<String> names = new ArrayList<>(); for (ThreadInfo ti : mx.getThreadInfo(dl)) names.add(ti.getThreadName() + " waits for a lock held by " + ti.getLockOwnerName()); Collections.sort(names);
        System.out.println("findDeadlockedThreads(): " + dl.length + " threads"); for (String n : names) System.out.println("  " + n);
        t1.interrupt(); t2.interrupt(); t1.join(); t2.join(); System.out.println("after interrupting both: deadlocked threads " + (mx.findDeadlockedThreads() == null ? 0 : mx.findDeadlockedThreads().length));
        ReentrantLock[] acct = new ReentrantLock[2]; acct[0] = a; acct[1] = b; ExecutorService p2 = Executors.newFixedThreadPool(8); List<Future<?>> tr = new ArrayList<>(); AtomicInteger done = new AtomicInteger();
        for (int i = 0; i < 8; i++) { final int from = i % 2; tr.add(p2.submit(() -> { for (int k = 0; k < 20_000; k++) { ReentrantLock first = acct[Math.min(from, 1 - from)], second = acct[Math.max(from, 1 - from)]; first.lock(); second.lock(); done.incrementAndGet(); second.unlock(); first.unlock(); } })); }
        for (Future<?> f : tr) f.get(5, TimeUnit.SECONDS); p2.shutdown(); System.out.println("with a global lock order (lower account first), 8 threads made " + String.format("%,d", done.get()) + " transfers both ways without a deadlock");
    }
    static void lockBoth(ReentrantLock x, ReentrantLock y, CyclicBarrier both) {
        try { x.lockInterruptibly(); try { both.await(); y.lockInterruptibly(); y.unlock(); } finally { x.unlock(); } } catch (InterruptedException | BrokenBarrierException e) { }
    }
    static final class BoundedBuffer {
        final int[] items; int head, size, maxSize; final ReentrantLock l = new ReentrantLock(); final Condition notFull = l.newCondition(), notEmpty = l.newCondition();
        BoundedBuffer(int cap) { items = new int[cap]; }
        void put(int x) { l.lock(); try { while (size == items.length) notFull.awaitUninterruptibly(); items[(head + size) % items.length] = x; size++; maxSize = Math.max(maxSize, size); notEmpty.signal(); } finally { l.unlock(); } }
        int take() { l.lock(); try { while (size == 0) notEmpty.awaitUninterruptibly(); int x = items[head]; head = (head + 1) % items.length; size--; notFull.signal(); return x; } finally { l.unlock(); } }
    }
}
```

Real output (JDK 21):

```text
-- 1. ReentrantLock: reentrancy and ownership --
after two lock(): held by me true, hold count 2
after one unlock(): hold count 1, locked true
after the second: hold count 0, locked false
unlock() without holding it: IllegalMonitorStateException
-- 2. tryLock with a timeout, and lockInterruptibly --
tryLock(200 ms) while another thread holds it: false, waited at least 200 ms: true
a thread waiting in lockInterruptibly() is interrupted: InterruptedException while waiting
tryLock() after the holder released it: true
-- 3. a fair lock hands over in queue order --
queued in the order C, A, D, B; queue length 4
acquired in the order [C, A, D, B]
-- 4. Condition: a bounded buffer with two conditions --
3 producers and 3 consumers moved 30,000 items through 4 slots: sum correct true, never more than 4 held: true, empty at the end: true
-- 5. ReentrantReadWriteLock: shared readers, an exclusive writer, downgrade but no upgrade --
readers holding the read lock at once: 4
writeLock().tryLock() while they read: false
downgrade (take the read lock while writing, then release the write lock): read holds 1, write locked false
upgrade attempt (writeLock().tryLock() while holding the read lock): false (a blocking lock() here would wait forever)
-- 6. StampedLock: optimistic reads --
optimistic stamp is non-zero: true; validate with no write in between: true
tryOptimisticRead() while a writer holds it returns 0: true; the earlier stamp validates: false
after the write is released, the earlier stamp validates: false; a new one does: true
the only reader converts to a write lock: true
-- 7. Semaphore, CountDownLatch, CyclicBarrier, Phaser --
10 tasks, 3 permits: most inside at once 3; permits back at the end 3
CyclicBarrier(4) used for 5 rounds: barrier action ran 5 times; it is reusable, a CountDownLatch is not
CountDownLatch(2) counted down 3 times: count 0 (it stops at 0)
Phaser with 3 parties that leave after 1, 2 and 3 rounds: terminated true, getPhase() -2147483645 = Integer.MIN_VALUE + 3 (the phase it reached), registered 0
-- 8. a deadlock, found by ThreadMXBean, then broken by interrupts --
findDeadlockedThreads(): 2 threads
  transfer A->B waits for a lock held by transfer B->A
  transfer B->A waits for a lock held by transfer A->B
after interrupting both: deadlocked threads 0
with a global lock order (lower account first), 8 threads made 160,000 transfers both ways without a deadlock
```

What it shows:
- **Sections 1 and 2:** `unlock()` must match `lock()` one for one, which is why it goes in `finally`; `tryLock` with a timeout and `lockInterruptibly` are the two ways a waiting thread can give up, and the reason to choose `ReentrantLock` over `synchronized` (a thread blocked on `synchronized` can't be interrupted or timed out).
- **Section 3:** the fair lock served C, A, D, B exactly as they queued. An unfair lock would serve the queue in the same order too, but a newly arriving thread could jump ahead of all of them; the benchmark below shows what fairness costs.
- **Section 4:** two conditions (`notFull`, `notEmpty`) mean a `signal` always wakes a thread of the right kind; with one condition you would need `signalAll`. The `while` around `await` handles spurious wakeups and a thread that took the item first.
- **Section 5:** many readers at once, no writer meanwhile; downgrade works; an upgrade would wait for all readers to leave, including itself, so it would wait forever. Release the read lock and take the write lock, then re-check the state.
- **Section 6:** an optimistic stamp is not a lock: no thread waits for it; a write in between makes it fail for good, and the reader retries under a real read lock (as the benchmark does). A lone reader could convert its read lock to a write lock with `tryConvertToWriteLock`, which `StampedLock` offers and `ReentrantReadWriteLock` doesn't.
- **Section 7:** a semaphore is the in-process bulkhead of [Day 29](day-29-resilience-patterns.md); a barrier is reusable and runs its action once per round; a latch is single-use and never goes below 0; a phaser handles a changing number of parties.
- **Section 8:** `findDeadlockedThreads()` covers `ReentrantLock`s as well as monitors (the same information appears in a thread dump as "Found one Java-level deadlock", as I know it); the fix is a global order, not detection.

## 4. What each lock costs (timed)
> **In one line:** under contention, how a lock lets readers in matters more than the lock's raw speed, and fairness is very expensive.
>
> **Picture:** the same busy doorway with a bouncer letting one person in at a time, letting groups of readers in, or not checking readers at all and asking them to re-read if a painter came by.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class LockBench {                                                        // times change every run: a read-mostly workload under four locks, fair against unfair handover, and lost updates without a lock
    static long x, y;                                                           // a writer keeps x == y; a reader that sees x != y saw a torn update
    interface Guard { long read(); void write(); }
    static Guard make(int k) {
        return switch (k) {
            case 0 -> new Guard() { final Object m = new Object(); public long read() { synchronized (m) { return x - y; } } public void write() { synchronized (m) { x++; y++; } } };
            case 1 -> new Guard() { final ReentrantLock l = new ReentrantLock(); public long read() { l.lock(); try { return x - y; } finally { l.unlock(); } } public void write() { l.lock(); try { x++; y++; } finally { l.unlock(); } } };
            case 2 -> new Guard() { final ReentrantReadWriteLock l = new ReentrantReadWriteLock(); public long read() { l.readLock().lock(); try { return x - y; } finally { l.readLock().unlock(); } } public void write() { l.writeLock().lock(); try { x++; y++; } finally { l.writeLock().unlock(); } } };
            default -> new Guard() { final StampedLock l = new StampedLock();
                public long read() { long s = l.tryOptimisticRead(); long a = x, b = y; if (l.validate(s)) return a - b; s = l.readLock(); try { return x - y; } finally { l.unlockRead(s); } }   // retry under a real read lock if a write intervened
                public void write() { long s = l.writeLock(); try { x++; y++; } finally { l.unlockWrite(s); } } };
        };
    }
    static final String[] NAMES = {"synchronized", "ReentrantLock", "ReentrantReadWriteLock", "StampedLock (optimistic)"};
    static double runThreads(int threads, IntRunnable body) throws Exception {
        Thread[] ts = new Thread[threads]; CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) { final int id = t; ts[t] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { } body.run(id); }); ts[t].start(); }
        long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(); return (System.nanoTime() - t0) / 1e6;
    }
    interface IntRunnable { void run(int id); }
    static long unsafeCount;
    public static void main(String[] args) throws Exception {
        int T = 8, OPS = 1_000_000;
        for (int round = 0; round < 2; round++) {
            boolean show = round == 1;
            if (show) System.out.println("-- 8 threads x 1,000,000 operations, 1 in 20 a write; the second of two rounds --");
            for (int k = 0; k < 4; k++) {
                Guard g = make(k); x = 0; y = 0; long[] torn = new long[T];
                double ms = runThreads(T, id -> { SplittableRandom r = new SplittableRandom(68 + id); for (int i = 0; i < OPS; i++) { if (r.nextInt(20) == 0) g.write(); else if (g.read() != 0) torn[id]++; } });
                long bad = Arrays.stream(torn).sum(); if (bad != 0 || x != y) throw new AssertionError(NAMES[k] + " saw a torn update");
                if (show) System.out.printf("%-26s %,8.1f ms  %6.1f M ops/s  (no torn reads; %,d writes)%n", NAMES[k], ms, T * OPS / ms / 1000, x);
            }
            if (show) System.out.println("-- 8 threads x 200,000 lock/unlock pairs around one increment --");
            for (boolean fair : new boolean[]{false, true}) {
                ReentrantLock l = new ReentrantLock(fair); long[] c = {0};
                double ms = runThreads(T, id -> { for (int i = 0; i < 200_000; i++) { l.lock(); try { c[0]++; } finally { l.unlock(); } } });
                if (c[0] != T * 200_000L) throw new AssertionError("lost updates under a lock");
                if (show) System.out.printf("%-26s %,8.1f ms  %6.2f M lock pairs/s%n", fair ? "fair ReentrantLock" : "unfair ReentrantLock", ms, T * 200_000 / ms / 1000);
            }
            unsafeCount = 0;
            double ms = runThreads(T, id -> { for (int i = 0; i < 1_000_000; i++) unsafeCount++; });   // a data race, on purpose
            if (show) System.out.printf("no lock: 8 threads x 1,000,000 increments of a plain static long gave %,d (%.1f%% lost) in %.1f ms%n", unsafeCount, 100.0 * (8_000_000 - unsafeCount) / 8_000_000, ms);
        }
    }
}
```

Real output (JDK 21):

```text
-- 8 threads x 1,000,000 operations, 1 in 20 a write; the second of two rounds --
synchronized                1,462.3 ms     5.5 M ops/s  (no torn reads; 400,353 writes)
ReentrantLock                 252.7 ms    31.7 M ops/s  (no torn reads; 400,353 writes)
ReentrantReadWriteLock        604.6 ms    13.2 M ops/s  (no torn reads; 400,353 writes)
StampedLock (optimistic)       72.5 ms   110.3 M ops/s  (no torn reads; 400,353 writes)
-- 8 threads x 200,000 lock/unlock pairs around one increment --
unfair ReentrantLock           39.8 ms   40.16 M lock pairs/s
fair ReentrantLock          7,969.7 ms    0.20 M lock pairs/s
no lock: 8 threads x 1,000,000 increments of a plain static long gave 1,669,351 (79.1% lost) in 3.2 ms
```

Over 7 runs:

| Case (8 threads) | Range |
|---|---|
| 95% reads, `synchronized` | 5.0–6.1 M ops/s |
| 95% reads, `ReentrantLock` | 25.0–32.1 M ops/s |
| 95% reads, `ReentrantReadWriteLock` | 12.4–14.2 M ops/s |
| 95% reads, `StampedLock`, optimistic reads | 104.3–122.1 M ops/s |
| lock/unlock pairs, unfair `ReentrantLock` | 37.34–43.95 M pairs/s |
| lock/unlock pairs, fair `ReentrantLock` | 0.20–0.23 M pairs/s |
| no lock: increments lost | 48.5–79.1% |

What it says:
- **Optimistic reads won by far** in every run: a reader writes nothing shared, so readers don't fight over the lock's state; only the 5% of writes serialise.
- **The read-write lock lost to a plain `ReentrantLock`** in every run here: each read lock and unlock still updates one shared counter, and with a critical section this short that traffic costs more than the parallelism gains. A read-write lock pays when reads are long (a lookup in a big structure, not two field reads).
- **`synchronized` was slowest** in every run on this box under this much contention; with little contention it is cheap; under contention a monitor inflates to a heavier form, and biased locking (disabled by default since JDK 15, later removed) no longer helps the uncontended case either, as I know it. Don't rewrite working `synchronized` code on the strength of one benchmark; measure your own case (backend [Day 63](day-63-benchmarking-and-load-testing.md)).
- **Fairness cost two orders of magnitude** (at least 160 times slower in every run): every handover wakes a parked thread instead of letting the running one continue.
- **No lock lost most of the increments** and finished in milliseconds: as I understand it, the JIT may keep the plain field in a register for the whole loop, so each thread overwrote the others' totals with its own. A data race isn't just "a few lost updates".

## 5. Patterns in production practice
> **In one line:** the shapes these tools usually take in a service.
>
> **Picture:** the standard keys on a building manager's ring.

- **Lock and `finally`:** `l.lock(); try { ... } finally { l.unlock(); }`, with `lock()` outside the `try` so a failed lock never unlocks.
- **A downstream bulkhead:** `if (!sem.tryAcquire(50, MILLISECONDS)) return fallback(); try { call(); } finally { sem.release(); }`.
- **Wait for startup:** a `CountDownLatch(n)` counted down by each initialiser; `await(timeout)` in health checks.
- **Read-mostly configuration:** better than any lock is an immutable snapshot in a `volatile` field or an `AtomicReference` (system design Day 63's client cache); use a read-write lock when copying is too expensive.
- **Per-key locks:** a striped array of locks indexed by `floorMod(key.hashCode(), n)` (practice P10), not one lock per key in an ever-growing map.
- **Avoiding deadlock:** take locks in a global order (by id), never call unknown code (callbacks, listeners) while holding a lock, and use `tryLock` with a timeout where ordering is impossible.
- **Virtual threads:** in JDK 21, blocking inside `synchronized` pins the virtual thread to its carrier, as I know it; `ReentrantLock` doesn't, which is a reason to prefer it in code that blocks while holding a lock under virtual threads.

## 6. Java built-ins used today, explained
> **In one line:** the classes and methods in the two programs.
>
> **Picture:** the labels on each tool in the drawer.

- `ReentrantLock(boolean fair)`: `lock`, `unlock`, `tryLock()`, `tryLock(time, unit)`, `lockInterruptibly`, `getHoldCount`, `isHeldByCurrentThread`, `hasQueuedThread`, `getQueueLength`, `newCondition`.
- `Condition`: `await`, `awaitUninterruptibly`, `signal`, `signalAll` (always inside `while (!condition)`).
- `ReentrantReadWriteLock`: `readLock()`, `writeLock()`, `getReadLockCount`, `getReadHoldCount`, `isWriteLocked`.
- `StampedLock`: `writeLock`/`unlockWrite`, `readLock`/`unlockRead`, `tryOptimisticRead`, `validate`, `tryConvertToWriteLock`; not reentrant.
- `Semaphore(permits)`: `acquire`, `tryAcquire`, `release`, `availablePermits`.
- `CountDownLatch(count)`: `countDown`, `await`, `getCount`. `CyclicBarrier(parties, action)`: `await`. `Phaser(parties)`: `arriveAndAwaitAdvance`, `arriveAndDeregister`, `getPhase`, `isTerminated`.
- `ManagementFactory.getThreadMXBean().findDeadlockedThreads()` and `getThreadInfo(ids)`: the deadlock check behind a thread dump's report.
- `SplittableRandom`: per-thread random numbers without sharing a `Random` (which would itself be contended).

## 7. Common mistakes
> **In one line:** the ways locking usually goes wrong.
>
> **Picture:** the building manager's incident log.

1. `unlock()` not in `finally`: one exception and the lock is held forever.
2. `lock()` inside the `try`: if it fails, `finally` unlocks a lock you don't hold.
3. `if` instead of `while` around `await`: a spurious wakeup or a faster thread breaks the invariant.
4. One condition with `signal()` for both producers and consumers: a producer can wake another producer and everyone sleeps.
5. Trying to upgrade a read lock to a write lock: it waits forever.
6. Using a fair lock "to be safe": it was over a hundred times slower here.
7. Locks taken in different orders in different code paths: a deadlock waiting for load.
8. Calling external code (a listener, a remote call) while holding a lock.
9. Reentering a `StampedLock`: it isn't reentrant, so a thread blocks on itself.
10. Forgetting to `release()` a semaphore on an error path: permits leak until nothing runs.
11. Treating a `CountDownLatch` as reusable; it is single-use (use `CyclicBarrier` or `Phaser`).
12. Assuming a read-write lock is always faster for reads; with short critical sections it was slower here.

## 8. Every-corner checklist
> **In one line:** what to check in code that locks.
>
> **Picture:** the manager's checklist before handing out keys.

- [ ] Every `lock()` has an `unlock()` in `finally`; every `acquire()` a `release()`.
- [ ] Waiting threads can give up (timeouts, interruption) where it matters.
- [ ] `await` inside `while`; the right condition is signalled.
- [ ] A global lock order, documented; no foreign calls under a lock.
- [ ] Read-heavy state: an immutable snapshot first, then a read-write or stamped lock, chosen by measurement.
- [ ] Fairness only with a reason (starvation actually observed).
- [ ] Deadlock detection in monitoring (thread dumps, `findDeadlockedThreads`).
- [ ] Virtual threads: no blocking under `synchronized` in hot paths (pinning).
- [ ] Tests that force interleavings with latches, as `LockLab` does, instead of sleeping and hoping.

## 9. Interview questions with answers
> **In one line:** short answers worth knowing by heart.
>
> **Picture:** the manager's rehearsal cards.

1. **`synchronized` or `ReentrantLock`?** `synchronized` for simple critical sections; `ReentrantLock` when you need `tryLock`, timeouts, interruption, fairness, several conditions, or no pinning under virtual threads.
2. **What does reentrant mean?** The owner can lock again; the hold count must return to 0 before others get it.
3. **Why is a fair lock slow?** Every handover goes to a parked thread that must be woken, instead of the running thread continuing (barging).
4. **How do you build a bounded blocking queue?** One lock, two conditions (`notFull`, `notEmpty`), `while` loops around `await`, `signal` the other condition after each put or take.
5. **Can you upgrade a read lock?** Not with `ReentrantReadWriteLock` (it would wait for itself); release, take the write lock, re-check. `StampedLock` can try (`tryConvertToWriteLock`).
6. **What is an optimistic read?** Read without locking, then validate that no writer intervened; retry under a read lock if one did. Cheap for readers because they write no shared state.
7. **When does a read-write lock help?** Many readers, few writers, and read sections long enough to outweigh the extra bookkeeping; here, with two-field reads, it lost to a plain lock.
8. **Latch, barrier, phaser?** Latch: wait for N events, once. Barrier: N threads meet repeatedly. Phaser: a barrier with a changing number of parties.
9. **How do you find a deadlock?** A thread dump ("Found one Java-level deadlock") or `ThreadMXBean.findDeadlockedThreads()`.
10. **How do you prevent one?** A global lock order; `tryLock` with timeouts and back-off; never hold a lock while calling out.
11. **What happens to `count++` without a lock?** Lost updates; here 8 threads lost about half to four fifths of 8 M increments.
12. **How do you limit concurrent calls to a service?** A `Semaphore` (or a bounded pool) with `tryAcquire` and a fallback.

## 10. Scenario-based questions
> **In one line:** situations, and what I'd do.
>
> **Picture:** the manager's busiest days.

1. **The service hangs and a thread dump shows two threads "waiting to lock" each other's monitors.** A deadlock: find the two code paths, impose a lock order, and add a deadlock check to monitoring.
2. **Latency rose after someone made a lock fair.** Revert to unfair unless starvation was measured; fairness here cost two orders of magnitude in throughput.
3. **A read-mostly cache behind a read-write lock is slower than expected.** Reads are short; switch to an immutable snapshot (copy on write) or optimistic reads, and measure.
4. **After an error, all requests to a downstream time out waiting for a permit.** A path that doesn't release the semaphore; move `release()` into `finally`.
5. **Virtual-thread throughput collapses under load.** Blocking calls inside `synchronized` pin carriers; switch those locks to `ReentrantLock` or move the blocking call outside the lock.
6. **A counter shown on a dashboard is far too low.** An unsynchronized `long` updated from many threads; use `LongAdder` or `AtomicLong`.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the card.
>
> **Picture:** the homework and the pocket card.

- **Practice:** [Day 68 practice problems](day-68-practice-problems.md): 12 problems that model each primitive exactly (a fair semaphore, a latch, a cyclic barrier, a phaser, a wait-for graph, hold counts, a fair read-write lock, `StampedLock` stamps, a bounded buffer, lock striping, `tryLock` timeouts and a bulkhead).
- **Quick revision:**
  - `lock()` before `try`, `unlock()` in `finally`.
  - `tryLock(timeout)` and `lockInterruptibly()` let a waiter give up; `synchronized` can't.
  - Two conditions for a bounded buffer; `await` in `while`.
  - Read-write: downgrade yes, upgrade no; pays only for long reads.
  - `StampedLock`: optimistic read, validate, fall back; not reentrant.
  - Semaphore = bulkhead; latch once; barrier repeats; phaser changes parties.
  - Deadlock: global lock order; find it with `ThreadMXBean`.
