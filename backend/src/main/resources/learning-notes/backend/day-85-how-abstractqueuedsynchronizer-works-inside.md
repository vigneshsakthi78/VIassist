# Backend Day 85: How AbstractQueuedSynchronizer Works Inside (the one class behind `ReentrantLock`, `Semaphore`, `CountDownLatch`, `ReentrantReadWriteLock` and every `Condition`: one `int` of state whose meaning each synchronizer chooses, and a queue of parked threads that AQS manages for all of them; my model of the state int agreed with the real classes after every one of 39,613 random calls while six plausible wrong rules each disagreed in 297 to 928 of 1,000 runs, the queue was read field by field in every state from empty to cancelled to condition transfer, a fair lock's timed `tryLock` never jumped a queued thread in 200 trials, and under 8-thread contention a fair lock cost 4,261–4,917 ns per increment against 23.7–26.2 ns unfair)

**Goal:**
- Know what AQS is: a `volatile int state`, a FIFO queue of waiting threads (`head`, `tail`, nodes with `prev`, `next`, `waiter` and `status`), and the template methods `tryAcquire`, `tryRelease`, `tryAcquireShared`, `tryReleaseShared` that each synchronizer fills in.
- Know what the state means in each class: a hold count, a number of permits, a count left, and two 16-bit counts packed into one `int` for the read-write lock.
- Know the queue's life: created lazily on the first contention, a dummy head, a node per waiting thread, the acquirer's node becoming the new head, cancelled nodes unlinked, condition nodes moved from a condition's own list into the lock's queue.
- Know barging, fairness, shared propagation and the writer-first rule for readers, from outputs rather than from memory.
- Build a synchronizer of your own on AQS, and time what locks cost with and without contention.
- Ready for: "What is AQS?", "How does `ReentrantLock` work inside?", "What is the difference between a fair and an unfair lock?", "How does `Condition.await` release the lock?", "How does a `CountDownLatch` wake all waiters?", "Why can't you upgrade a read lock?", "Write a mutex using AQS".

**Run:** `java --add-opens java.base/java.util.concurrent.locks=ALL-UNNAMED --add-opens java.base/java.util.concurrent=ALL-UNNAMED AqsLab.java` on JDK 21 (about 2 s). The flags let the program read the private fields `state`, `head`, `tail`, the nodes' `prev`, `next`, `waiter` and `status`, `exclusiveOwnerThread`, a condition's `firstWaiter`, and the `sync` field of each class; without them, it prints the flags it needs and stops. The timed part: `java AqsTimed.java` (about 18 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `AqsLab` printed the same output on 6 runs (md5 `2d77e32e`), and on 2 more while 8 busy loops of mine kept every CPU occupied; the pasted output is a 9th.
- **How threaded experiments give the same output every time:** every waiting thread is started only after the previous one is parked (its `Thread.State` is `WAITING`) and counted in the queue, and every print waits until the state it describes is reached. Where the outcome is a race (barging), the program prints only "at least one of 200", never a count, except for the case where the rules forbid it, which must be 0.
- **The model check (section 1):**
  - **1,000 random runs** of 1 to 80 calls each on a fresh `ReentrantLock` (fair or not), `Semaphore` (−2 to 3 permits, fair or not), `CountDownLatch` (0 to 3) and `ReentrantReadWriteLock` (fair or not), all on one thread: `lock`, `tryLock`, `unlock` (also when not held), `tryAcquire(n)`, `acquire(n)` (only when it can't block), `release(n)`, `drainPermits`, `countDown`, `getCount`, `await(0 ms)`, read and write `lock`, `tryLock` and `unlock`, and the hold counts.
  - **The model** is mine: what each call returns (including the exception) and what the `state` int then holds, written from my reading of the classes.
  - **Checked after every call:** the return value, the four `state` ints read by reflection, and that `exclusiveOwnerThread` is the current thread exactly when the lock or write lock is held.
  - **Six broken rule sets** ran beside mine on the same calls (section 3 of the output).
- `AqsTimed` times each case twice untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). The contended runs check that no increment was lost.
- What I say about the JDK source (method names, the history of the queue) is as I know it; the programs show only what their outputs show. The node classes, field names and status values were read from the running JDK 21 by a probe before the lab was written.
- **Things I changed after a run:**
  - **The fair lock's timed `tryLock` took the lock in 1 of 200 trials** in the first version. The queued thread had woken, taken the lock and released it before the main thread's `tryLock`, so the lock was free with nobody waiting, which the rules allow. The queued thread now keeps the lock until the trial ends, so the only cases left are "still queued" and "holding it", and the count is 0 in every run.
  - **A queue walk right after `release(3)` could catch a waiting node with status 0:** as I read the source, the thread that wakes up next clears its successor's status before waking it, and the successor sets it again before parking. The program now waits until every queued node is back to `WAITING` before printing, instead of sleeping 50 ms.
  - **The first timed version used one call site for all seven lock kinds,** which makes the JIT compile a call that can go to any of seven classes. Each kind now has its own loop.
- It builds on backend [Day 68](day-68-locks-and-synchronizers.md) (how to use these locks and synchronizers), [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (compare-and-set), [Day 34](day-34-java-memory-model-concurrency.md) (the memory model) and [Day 82](day-82-how-arrayblockingqueue-linkedblockingqueue-synchronousqueue-work-inside.md) (blocking queues, built on `ReentrantLock` and `Condition`).

---

## 1. Simple explanation
> **In one line:** every lock and synchronizer in `java.util.concurrent` is one number plus a waiting line; AQS runs the line, and each class only says what the number means.
>
> **Picture:** a ticket counter at a railway station. The board behind the clerk shows one number (seats left, or who is being served and how many times). People who can't be served take a place in a single queue, sit down and doze; when the number changes, the clerk taps the first sleeper on the shoulder. Every counter in the station, whatever it sells, uses the same queue rules; only the meaning of the board differs.

- **One number:** `state` is a `volatile int`. Changing it with compare-and-set is how a thread takes the lock or a permit without waiting.
- **One queue:** a thread that can't take what it wants appends a node to a linked queue and parks (`LockSupport.park`). The thread that releases unparks the first waiter, which tries again.
- **Each class fills in two methods:** `tryAcquire` ("can I have it? if so, change the state") and `tryRelease` ("give it back; is it now free?"), or their shared versions. AQS does all the queueing, parking, timeouts, interrupts and conditions.
- **The fast path never touches the queue:** a lock taken by one thread at a time is only a compare-and-set; the queue is created the first time a thread has to wait.

## 2. Key definitions
> **In one line:** state, exclusive and shared mode, the wait queue and its nodes, barging, fairness, condition queue, propagation.
>
> **Picture:** the labels on the station's rule book.

- **AQS (`AbstractQueuedSynchronizer`):** the base class (Doug Lea, JDK 5, as I know it) with `state`, `head`, `tail`, `acquire`, `release`, `acquireShared`, `releaseShared` and `ConditionObject`. Its subclasses are private inner `Sync` classes of the public types.
- **`state`:** `ReentrantLock`: the hold count (0 = free). `Semaphore`: the permits left (it can be negative). `CountDownLatch`: the count left. `ReentrantReadWriteLock`: read holds in the high 16 bits, write holds in the low 16.
- **Exclusive and shared mode:** exclusive acquires let one thread through (`tryAcquire` returns true or false); shared acquires can let several through (`tryAcquireShared` returns a negative number for "no", 0 for "yes, but nothing left", positive for "yes, and others may succeed too").
- **The wait queue:** a doubly linked list of `Node`s (`ExclusiveNode`, `SharedNode` or `ConditionNode` in JDK 21), from `head` to `tail`. The head is a dummy that holds no thread; each other node holds a parked thread in `waiter`.
- **Node `status`:** in JDK 21, `WAITING` (1) means "unpark me when you release"; `COND` (2) means "in a condition's list"; a negative value means cancelled (a timeout or an interrupt). Older JDKs used `SIGNAL`, `CONDITION`, `PROPAGATE` and `CANCELLED` with other values, as I know it.
- **`exclusiveOwnerThread`:** from `AbstractOwnableSynchronizer`; the thread that holds an exclusive lock, used for reentrancy and for the `IllegalMonitorStateException` on a wrong `unlock`.
- **Barging:** an arriving thread takes a free lock even though others are queued. Unfair locks allow it; fair locks check `hasQueuedPredecessors()` first, except in the untimed `tryLock()`.
- **Condition queue:** a `ConditionObject` keeps its own singly linked list of `ConditionNode`s (`firstWaiter`, `lastWaiter`); `signal` moves the first node into the lock's wait queue.
- **Propagation:** in shared mode, a thread that acquires wakes the next shared waiter, which tries in turn; that is how one `countDown` releases every waiter.

## 3. The program: a model of the state int, and the queue in every state
> **In one line:** check my rules for the state against the real classes after every call of 1,000 random runs, then force the wait queue into each state and read it field by field.
>
> **Picture:** an inspector with a key to the clerk's board and a list of everyone dozing in the queue.

```java
import java.lang.reflect.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*; import java.util.function.*;

public class AqsLab {                                                            // AbstractQueuedSynchronizer from the inside: one int of state, a queue of waiting threads, and the rules each synchronizer builds on them
    static final String A = "java.util.concurrent.locks.AbstractQueuedSynchronizer";
    static Field STATE, HEAD, TAIL, NEXT, PREV, WAITER, STATUS, OWNER, FIRST_WAITER, RL_SYNC, RW_SYNC, SEM_SYNC, CDL_SYNC;
    static Field field(String cls, String name) throws Exception { Field f = Class.forName(cls).getDeclaredField(name); f.setAccessible(true); return f; }
    static Object sync(Object o) throws Exception { return (o instanceof ReentrantLock ? RL_SYNC : o instanceof ReentrantReadWriteLock ? RW_SYNC : o instanceof Semaphore ? SEM_SYNC : CDL_SYNC).get(o); }
    static int state(Object o) throws Exception { return STATE.getInt(o instanceof AbstractQueuedSynchronizer ? o : sync(o)); }
    static Thread owner(Object o) throws Exception { return (Thread) OWNER.get(sync(o)); }
    static String status(int s) { return s == 0 ? "0" : s < 0 ? "cancelled" : ((s & 2) != 0 ? "COND" : "") + ((s & 3) == 3 ? "+" : "") + ((s & 1) != 0 ? "WAITING" : ""); }
    static String walk(Object aqs) throws Exception {                            // the wait queue from head to tail
        Object h = HEAD.get(aqs); if (h == null) return "no head, no tail (tail " + (TAIL.get(aqs) == null ? "null" : "set") + ")";
        StringBuilder sb = new StringBuilder(); Object last = null; boolean prevOk = true;
        for (Object n = h; n != null; n = NEXT.get(n)) {
            if (last != null && PREV.get(n) != last) prevOk = false;
            Thread w = (Thread) WAITER.get(n); if (last != null) sb.append(" -> ");
            sb.append(n.getClass().getSimpleName().replace("Node", "")).append('(').append(w == null ? "no thread" : w.getName()).append(", ").append(status(STATUS.getInt(n))).append(')'); last = n;
        }
        return sb + "; tail is the last node: " + (TAIL.get(aqs) == last ? "yes" : "NO") + (prevOk ? "" : "; prev links BROKEN");
    }
    static void until(BooleanSupplier b) { long end = System.nanoTime() + 20_000_000_000L; while (!b.getAsBoolean()) { if (System.nanoTime() > end) throw new AssertionError("timed out"); Thread.onSpinWait(); } }
    static void parked(Thread t) { until(() -> t.getState() == Thread.State.WAITING || t.getState() == Thread.State.TIMED_WAITING); }
    static boolean allWaiting(Object aqs) { try { Object h = HEAD.get(aqs); for (Object n = NEXT.get(h); n != null; n = NEXT.get(n)) if (STATUS.getInt(n) != 1) return false; return true; } catch (Exception e) { return false; } }
    static Thread start(String name, Runnable r) { Thread t = new Thread(r, name); t.start(); return t; }
    static String ex(Throwable e) { return e.getClass().getSimpleName(); }

    // ---- 1. the model: what each call returns, and what the state int holds afterwards ----
    static final String[] VARIANT = { "my reading of the rules",
        "unlocking a lock you don't hold is a silent no-op", "release can't raise the permits above the starting count",
        "a semaphore can't start below zero", "countDown at zero still counts down", "a thread holding the write lock can't take the read lock (no downgrade)",
        "a thread holding only the read lock can take the write lock (upgrade)" };
    static final class Model {
        final int v; int rl, sem, semInit, cnt, rd, wr;
        Model(int v, int semInit, int cnt) { this.v = v; this.semInit = semInit; this.sem = v == 3 ? Math.max(0, semInit) : semInit; this.cnt = cnt; }
        String apply(String op, int n) {
            switch (op) {
                case "rl.lock": rl++; return "ok";
                case "rl.tryLock": rl++; return "true";
                case "rl.unlock": if (rl == 0) return v == 1 ? "ok" : "IllegalMonitorStateException"; rl--; return "ok";
                case "sem.tryAcquire": if (sem - n >= 0) { sem -= n; return "true"; } return "false";
                case "sem.acquire": sem -= n; return "ok";
                case "sem.release": sem = v == 2 && sem + n > semInit ? Math.max(sem, semInit) : sem + n; return "ok";
                case "sem.drainPermits": { int r = sem; sem = 0; return "" + r; }
                case "sem.availablePermits": return "" + sem;
                case "cdl.countDown": if (cnt > 0 || v == 4) cnt--; return "ok";
                case "cdl.getCount": return "" + cnt;
                case "cdl.await0": return "" + (cnt <= 0);
                case "rw.readTry": if (wr > 0 && v == 5) return "false"; rd++; return "true";
                case "rw.readLock": rd++; return "ok";
                case "rw.readUnlock": if (rd == 0) return v == 1 ? "ok" : "IllegalMonitorStateException"; rd--; return "ok";
                case "rw.writeTry": if (wr == 0 && rd > 0 && v != 6) return "false"; wr++; return "true";
                case "rw.writeLock": wr++; return "ok";
                case "rw.writeUnlock": if (wr == 0) return v == 1 ? "ok" : "IllegalMonitorStateException"; wr--; return "ok";
                default: return "r" + rd + " w" + wr;                         // rw.holds
            }
        }
        int[] states() { return new int[] { rl, sem, cnt, (rd << 16) | wr }; }
    }
    static String real(String op, int n, ReentrantLock rl, Semaphore sem, CountDownLatch cdl, ReentrantReadWriteLock rw) {
        try {
            switch (op) {
                case "rl.lock": rl.lock(); return "ok";
                case "rl.tryLock": return "" + rl.tryLock();
                case "rl.unlock": rl.unlock(); return "ok";
                case "sem.tryAcquire": return "" + sem.tryAcquire(n);
                case "sem.acquire": sem.acquire(n); return "ok";
                case "sem.release": sem.release(n); return "ok";
                case "sem.drainPermits": return "" + sem.drainPermits();
                case "sem.availablePermits": return "" + sem.availablePermits();
                case "cdl.countDown": cdl.countDown(); return "ok";
                case "cdl.getCount": return "" + cdl.getCount();
                case "cdl.await0": return "" + cdl.await(0, TimeUnit.MILLISECONDS);
                case "rw.readTry": return "" + rw.readLock().tryLock();
                case "rw.readLock": rw.readLock().lock(); return "ok";
                case "rw.readUnlock": rw.readLock().unlock(); return "ok";
                case "rw.writeTry": return "" + rw.writeLock().tryLock();
                case "rw.writeLock": rw.writeLock().lock(); return "ok";
                case "rw.writeUnlock": rw.writeLock().unlock(); return "ok";
                default: return "r" + rw.getReadHoldCount() + " w" + rw.getWriteHoldCount();
            }
        } catch (Exception e) { return ex(e); }
    }
    static final String[] OPS = { "rl.lock", "rl.tryLock", "rl.unlock", "rl.unlock", "sem.tryAcquire", "sem.tryAcquire", "sem.acquire", "sem.release", "sem.release", "sem.drainPermits", "sem.availablePermits",
        "cdl.countDown", "cdl.countDown", "cdl.getCount", "cdl.await0", "rw.readTry", "rw.readLock", "rw.readUnlock", "rw.readUnlock", "rw.writeTry", "rw.writeTry", "rw.writeLock", "rw.writeUnlock", "rw.writeUnlock", "rw.holds" };

    static void modelCheck() throws Exception {
        SplittableRandom r = new SplittableRandom(85); int V = VARIANT.length; int[] bad = new int[V]; long ops = 0, stateChecks = 0; Thread me = Thread.currentThread(); int maxRd = 0, maxWr = 0, minSem = 0;
        for (int run = 0; run < 1_000; run++) {
            int semInit = r.nextInt(-2, 4), cnt = r.nextInt(0, 4);
            ReentrantLock rl = new ReentrantLock(r.nextBoolean()); Semaphore sem = new Semaphore(semInit, r.nextBoolean()); CountDownLatch cdl = new CountDownLatch(cnt); ReentrantReadWriteLock rw = new ReentrantReadWriteLock(r.nextBoolean());
            Model[] m = new Model[V]; boolean[] off = new boolean[V]; for (int v = 0; v < V; v++) m[v] = new Model(v, semInit, cnt);
            int len = r.nextInt(1, 81);
            for (int s = 0; s < len; s++) {
                String op = OPS[r.nextInt(OPS.length)]; int n = r.nextInt(0, 4);
                if (op.equals("sem.acquire") && sem.availablePermits() < n) op = "sem.tryAcquire";         // a real acquire would wait for ever
                if (op.equals("rw.writeLock") && rw.getReadHoldCount() > 0 && rw.getWriteHoldCount() == 0) op = "rw.writeTry";   // so would a write lock over our own read lock
                String got = real(op, n, rl, sem, cdl, rw); ops++;
                int[] st = { state(rl), state(sem), state(cdl), state(rw) };
                boolean ownersOk = (owner(rl) == (rl.getHoldCount() > 0 ? me : null)) && (owner(rw) == (rw.getWriteHoldCount() > 0 ? me : null));
                for (int v = 0; v < V; v++) {
                    if (off[v]) continue;
                    String want = m[v].apply(op, n); int[] ws = m[v].states(); stateChecks += v == 0 ? 1 : 0;
                    boolean ok = want.equals(got) && Arrays.equals(ws, st) && ownersOk && m[v].rl == rl.getHoldCount();
                    if (!ok) { off[v] = true; bad[v]++; if (v == 0) System.out.println("  DISAGREE run " + run + " op " + op + " " + n + ": real " + got + " " + Arrays.toString(st) + ", model " + want + " " + Arrays.toString(ws)); }
                }
                maxRd = Math.max(maxRd, rw.getReadHoldCount()); maxWr = Math.max(maxWr, rw.getWriteHoldCount()); minSem = Math.min(minSem, sem.availablePermits());
            }
        }
        System.out.printf("%s: %,d of 1,000 runs disagreed; %,d calls, each followed by a check of the four state ints and both owner fields%n", VARIANT[0], bad[0], ops);
        System.out.printf("  (the runs reached %d read holds, %d write holds and %d permits at the extremes)%n", maxRd, maxWr, minSem);
        for (int v = 1; v < V; v++) System.out.printf("  broken rule set \"%s\": disagreed in %d runs%n", VARIANT[v], bad[v]);
    }

    // ---- a synchronizer of my own on AQS: a non-reentrant mutex (state 0 or 1) and a one-shot latch (shared) ----
    static final class Mutex extends AbstractQueuedSynchronizer {
        protected boolean tryAcquire(int x) { if (compareAndSetState(0, 1)) { setExclusiveOwnerThread(Thread.currentThread()); return true; } return false; }
        protected boolean tryRelease(int x) { if (getExclusiveOwnerThread() != Thread.currentThread()) throw new IllegalMonitorStateException(); setExclusiveOwnerThread(null); setState(0); return true; }
        protected boolean isHeldExclusively() { return getExclusiveOwnerThread() == Thread.currentThread(); }
        void lock() { acquire(1); } boolean tryLock() { return tryAcquire(1); } void unlock() { release(1); }
    }
    static final class OneShot extends AbstractQueuedSynchronizer {
        protected int tryAcquireShared(int x) { return getState() != 0 ? 1 : -1; }
        protected boolean tryReleaseShared(int x) { setState(1); return true; }
    }

    public static void main(String[] args) throws Exception {
        try {
            STATE = field(A, "state"); HEAD = field(A, "head"); TAIL = field(A, "tail"); NEXT = field(A + "$Node", "next"); PREV = field(A + "$Node", "prev"); WAITER = field(A + "$Node", "waiter"); STATUS = field(A + "$Node", "status");
            OWNER = field("java.util.concurrent.locks.AbstractOwnableSynchronizer", "exclusiveOwnerThread"); FIRST_WAITER = field(A + "$ConditionObject", "firstWaiter");
            RL_SYNC = field("java.util.concurrent.locks.ReentrantLock", "sync"); RW_SYNC = field("java.util.concurrent.locks.ReentrantReadWriteLock", "sync"); SEM_SYNC = field("java.util.concurrent.Semaphore", "sync"); CDL_SYNC = field("java.util.concurrent.CountDownLatch", "sync");
        } catch (InaccessibleObjectException e) { System.out.println("run with --add-opens java.base/java.util.concurrent.locks=ALL-UNNAMED --add-opens java.base/java.util.concurrent=ALL-UNNAMED"); return; }
        System.out.println("== 1. Random calls on one thread, checked against a model of the state int ==");
        modelCheck();

        System.out.println("\n== 2. The state int of each synchronizer ==");
        ReentrantLock l0 = new ReentrantLock(); l0.lock(); l0.lock(); ReentrantReadWriteLock rw0 = new ReentrantReadWriteLock(); rw0.writeLock().lock(); rw0.writeLock().lock(); rw0.readLock().lock();
        Semaphore s0 = new Semaphore(5); s0.acquire(2); CountDownLatch c0 = new CountDownLatch(3); c0.countDown();
        System.out.printf("ReentrantLock locked twice: state %d (the hold count), owner %s%n", state(l0), owner(l0).getName());
        System.out.printf("Semaphore(5) after acquire(2): state %d (the permits left); CountDownLatch(3) after one countDown: state %d (the count)%n", state(s0), state(c0));
        System.out.printf("ReentrantReadWriteLock, write lock twice then read lock once: state 0x%08X = %d reads << 16 | %d writes%n", state(rw0), state(rw0) >>> 16, state(rw0) & 0xFFFF);
        ReentrantReadWriteLock rw1 = new ReentrantReadWriteLock(); int k = 0; try { while (true) { rw1.readLock().lock(); k++; } } catch (Error e) { System.out.printf("read lock taken %,d times, then: %s (\"%s\")%n", k, ex(e), e.getMessage()); }
        ReentrantReadWriteLock rw2 = new ReentrantReadWriteLock(); k = 0; try { while (true) { rw2.writeLock().lock(); k++; } } catch (Error e) { System.out.printf("write lock taken %,d times, then: %s%n", k, ex(e)); }
        ReentrantLock big = new ReentrantLock(); big.lock(); STATE.setInt(sync(big), Integer.MAX_VALUE);
        try { big.lock(); System.out.println("ReentrantLock past Integer.MAX_VALUE holds: no error"); } catch (Error e) { System.out.printf("ReentrantLock with its state set to %,d holds, one more lock(): %s; holds still %,d%n", Integer.MAX_VALUE, ex(e), big.getHoldCount()); }

        System.out.println("\n== 3. The wait queue, forced into each state ==");
        ReentrantLock lk = new ReentrantLock(); Object q = sync(lk);
        for (int i = 0; i < 1_000_000; i++) { lk.lock(); lk.unlock(); }
        System.out.println("after 1,000,000 uncontended lock/unlock pairs: " + walk(q));
        lk.lock(); List<String> order = Collections.synchronizedList(new ArrayList<>()); Semaphore go = new Semaphore(0); List<Thread> ts = new ArrayList<>();
        Runnable body = () -> { lk.lock(); try { order.add(Thread.currentThread().getName() + (Thread.currentThread().isInterrupted() ? " (interrupt flag set)" : "")); go.acquireUninterruptibly(); } finally { lk.unlock(); } };
        for (int i = 1; i <= 3; i++) { Thread t = start("T" + i, body); parked(t); ts.add(t); }
        System.out.println("main holds it, T1, T2, T3 arrived in that order: " + walk(q));
        String[] res = new String[2];
        Thread tc = start("C", () -> { try { res[0] = "tryLock(150 ms) returned " + lk.tryLock(150, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { res[0] = ex(e); } });
        until(() -> lk.getQueueLength() == 4); tc.join();
        System.out.println("C waited with a timeout: " + res[0] + "; queue length " + lk.getQueueLength() + "; " + walk(q));
        Thread ti = start("I", () -> { try { lk.lockInterruptibly(); res[1] = "got the lock"; lk.unlock(); } catch (InterruptedException e) { res[1] = "lockInterruptibly threw " + ex(e); } });
        parked(ti); until(() -> lk.getQueueLength() == 4); ti.interrupt(); ti.join();
        System.out.println("I was interrupted while waiting: " + res[1] + "; queue length " + lk.getQueueLength() + "; " + walk(q));
        Thread tu = start("U", body); parked(tu); until(() -> lk.getQueueLength() == 4); tu.interrupt(); Thread.sleep(50); ts.add(tu);
        System.out.println("U used lock() and was interrupted while waiting: still queued: " + (lk.hasQueuedThread(tu) ? "yes" : "no") + "; " + walk(q));
        Object firstNode = NEXT.get(HEAD.get(q)); lk.unlock();
        until(() -> { try { return owner(lk) == ts.get(0); } catch (Exception e) { return false; } });
        until(() -> allWaiting(q)); Object h = HEAD.get(q);
        System.out.printf("main unlocked; T1 now owns it; the new head is the node T1 waited in: %s; its thread field cleared: %s, its prev cleared: %s%n", h == firstNode ? "yes" : "no", WAITER.get(h) == null ? "yes" : "no", PREV.get(h) == null ? "yes" : "no");
        System.out.println("  " + walk(q));
        go.release(4); for (Thread t : ts) t.join();
        System.out.println("order the lock was granted: " + order + "; afterwards: " + walk(q) + "; state " + state(lk));

        System.out.println("\n== 4. A Condition: its own queue, then a transfer to the lock's queue ==");
        ReentrantLock m = new ReentrantLock(); Condition cd = m.newCondition(); Object ms = sync(m); int[] hold = { 0 };
        Thread w = start("W", () -> { m.lock(); m.lock(); m.lock(); try { cd.await(); hold[0] = m.getHoldCount(); } catch (InterruptedException e) { } finally { m.unlock(); m.unlock(); m.unlock(); } });
        parked(w); until(() -> { m.lock(); try { return m.getWaitQueueLength(cd) == 1; } finally { m.unlock(); } });
        Object cn = FIRST_WAITER.get(cd);
        System.out.printf("W locked 3 times and called await(): lock state %d, owner %s; condition queue: %s(%s, %s); lock queue: %s%n", state(m), owner(m) == null ? "none" : owner(m).getName(), cn.getClass().getSimpleName(), ((Thread) WAITER.get(cn)).getName(), status(STATUS.getInt(cn)), walk(ms));
        m.lock(); cd.signal();
        Object inSync = NEXT.get(HEAD.get(ms));
        System.out.printf("main locked and signalled: condition queue %s; lock queue: %s; the very same node: %s; W still waiting: %s%n", FIRST_WAITER.get(cd) == null ? "empty" : "not empty", walk(ms), inSync == cn ? "yes" : "no", w.getState() == Thread.State.WAITING ? "yes" : "no");
        m.unlock(); w.join();
        System.out.println("main unlocked: W returned from await() holding the lock " + hold[0] + " times again");
        try { cd.await(); } catch (IllegalMonitorStateException e) { System.out.println("await() without holding the lock: " + ex(e)); }
        try { cd.signal(); } catch (IllegalMonitorStateException e) { System.out.println("signal() without holding the lock: " + ex(e)); }

        System.out.println("\n== 5. Shared mode: one release can wake several threads ==");
        Semaphore sem = new Semaphore(0); List<String> passed = Collections.synchronizedList(new ArrayList<>()); List<Thread> ss = new ArrayList<>();
        for (int i = 1; i <= 5; i++) { Thread t = start("S" + i, () -> { sem.acquireUninterruptibly(); passed.add(Thread.currentThread().getName()); }); parked(t); ss.add(t); }
        System.out.println("5 threads in acquire() on Semaphore(0): " + walk(sync(sem)));
        Object semSync = sync(sem); sem.release(3); until(() -> passed.size() == 3 && sem.getQueueLength() == 2 && allWaiting(semSync));
        System.out.println("release(3): passed " + new TreeSet<>(passed) + "; still waiting: " + walk(sync(sem)) + "; permits " + sem.availablePermits());
        sem.release(2); for (Thread t : ss) t.join();
        CountDownLatch cdl = new CountDownLatch(1); AtomicInteger through = new AtomicInteger(); List<Thread> cs = new ArrayList<>();
        for (int i = 1; i <= 5; i++) { Thread t = start("A" + i, () -> { try { cdl.await(); through.incrementAndGet(); } catch (InterruptedException e) { } }); parked(t); cs.add(t); }
        cdl.countDown(); for (Thread t : cs) t.join();
        System.out.println("CountDownLatch(1) with 5 waiting, one countDown(): " + through.get() + " passed; " + walk(sync(cdl)) + "; a later await() returns at once: " + cdl.await(0, TimeUnit.SECONDS));

        System.out.println("\n== 6. Barging: who gets a lock that was just released while a thread waits ==");
        String[] kinds = { "unfair lock, tryLock()", "unfair lock, tryLock(0 s)", "fair lock, tryLock()", "fair lock, tryLock(0 s)" };
        for (int kd = 0; kd < 4; kd++) {
            int took = 0;
            for (int trial = 0; trial < 200; trial++) {
                ReentrantLock b = new ReentrantLock(kd >= 2); b.lock();
                CountDownLatch keep = new CountDownLatch(1);                      // the queued thread, once it has the lock, keeps it until the trial ends
                Thread t = start("B", () -> { b.lock(); try { keep.await(); } catch (InterruptedException e) { } finally { b.unlock(); } }); parked(t); until(() -> b.getQueueLength() == 1);
                b.unlock(); boolean got = kd % 2 == 0 ? b.tryLock() : b.tryLock(0, TimeUnit.SECONDS);
                if (got) { took++; b.unlock(); } keep.countDown(); t.join();
            }
            System.out.printf("  %s by the releasing thread, a thread queued: took it in %s of 200 trials%n", kinds[kd], kd == 3 ? "" + took : took > 0 ? "at least one" : "none");
        }
        ReentrantReadWriteLock rr = new ReentrantReadWriteLock(); rr.readLock().lock();
        Thread wq = start("Wr", () -> { rr.writeLock().lock(); rr.writeLock().unlock(); }); parked(wq); until(() -> rr.getQueueLength() == 1);
        boolean[] rb = new boolean[2]; Thread nr = start("R2", () -> { try { rb[0] = rr.readLock().tryLock(0, TimeUnit.SECONDS); if (rb[0]) rr.readLock().unlock(); rb[1] = rr.readLock().tryLock(); if (rb[1]) rr.readLock().unlock(); } catch (InterruptedException e) { } }); nr.join();
        System.out.printf("unfair read-write lock: R1 holds the read lock, a writer queued; a new reader's tryLock(0 s): %s, tryLock(): %s%n", rb[0], rb[1]);
        rr.readLock().unlock(); wq.join();

        System.out.println("\n== 7. A synchronizer of my own on AQS ==");
        Mutex mx = new Mutex(); long[] counter = { 0 }; List<Thread> ms8 = new ArrayList<>();
        for (int t = 0; t < 8; t++) ms8.add(start("M" + t, () -> { for (int i = 0; i < 100_000; i++) { mx.lock(); try { counter[0]++; } finally { mx.unlock(); } } }));
        for (Thread t : ms8) t.join();
        mx.lock(); boolean again = mx.tryLock();
        String[] fr = new String[1]; Thread f2 = start("F", () -> { try { mx.unlock(); fr[0] = "no error"; } catch (IllegalMonitorStateException e) { fr[0] = ex(e); } }); f2.join(); mx.unlock();
        System.out.printf("Mutex (tryAcquire = compareAndSetState(0, 1)): 8 threads x 100,000 increments -> %,d; the owner's tryLock() again: %s (not reentrant); unlock() from another thread: %s%n", counter[0], again, fr[0]);
        OneShot os = new OneShot(); AtomicInteger osp = new AtomicInteger(); List<Thread> ow = new ArrayList<>();
        for (int i = 0; i < 4; i++) { Thread t = start("O" + i, () -> { os.acquireShared(1); osp.incrementAndGet(); }); parked(t); ow.add(t); }
        int queued = os.getQueueLength(); os.releaseShared(1); for (Thread t : ow) t.join();
        System.out.printf("one-shot latch (tryAcquireShared = state != 0 ? 1 : -1): %d queued, one releaseShared -> %d passed%n", queued, osp.get());

        System.out.println("\n== 8. 8 threads, random operations, invariants checked inside every critical section ==");
        ReentrantLock sl = new ReentrantLock(); ReentrantReadWriteLock srw = new ReentrantReadWriteLock(); Semaphore ssem = new Semaphore(3); Mutex smx = new Mutex();
        AtomicInteger inL = new AtomicInteger(), inW = new AtomicInteger(), inR = new AtomicInteger(), inS = new AtomicInteger(), inM = new AtomicInteger(), viol = new AtomicInteger(); AtomicLong done = new AtomicLong();
        List<Thread> st8 = new ArrayList<>();
        for (int t = 0; t < 8; t++) { long seed = 850 + t; st8.add(start("X" + t, () -> {
            SplittableRandom r = new SplittableRandom(seed);
            for (int i = 0; i < 25_000; i++) {
                try {
                    switch (r.nextInt(6)) {
                        case 0 -> { sl.lock(); try { if (inL.incrementAndGet() != 1) viol.incrementAndGet(); if (r.nextInt(4) == 0) { sl.lock(); sl.unlock(); } inL.decrementAndGet(); } finally { sl.unlock(); } }
                        case 1 -> { if (sl.tryLock(r.nextInt(1, 20), TimeUnit.MICROSECONDS)) try { if (inL.incrementAndGet() != 1) viol.incrementAndGet(); inL.decrementAndGet(); } finally { sl.unlock(); } }
                        case 2 -> { srw.writeLock().lock(); try { if (inW.incrementAndGet() != 1 || inR.get() != 0) viol.incrementAndGet(); inW.decrementAndGet(); } finally { srw.writeLock().unlock(); } }
                        case 3 -> { srw.readLock().lock(); try { inR.incrementAndGet(); if (inW.get() != 0) viol.incrementAndGet(); inR.decrementAndGet(); } finally { srw.readLock().unlock(); } }
                        case 4 -> { ssem.acquire(); try { if (inS.incrementAndGet() > 3) viol.incrementAndGet(); inS.decrementAndGet(); } finally { ssem.release(); } }
                        default -> { smx.lock(); try { if (inM.incrementAndGet() != 1) viol.incrementAndGet(); inM.decrementAndGet(); } finally { smx.unlock(); } }
                    }
                    done.incrementAndGet();
                } catch (InterruptedException e) { throw new RuntimeException(e); }
            } })); }
        for (Thread t : st8) t.join();
        boolean clean = !sl.hasQueuedThreads() && !srw.hasQueuedThreads() && !ssem.hasQueuedThreads() && !smx.hasQueuedThreads() && state(sl) == 0 && state(srw) == 0 && state(ssem) == 3 && state(smx) == 0 && owner(sl) == null && owner(srw) == null;
        System.out.printf("%,d operations; invariant violations %d; afterwards no queued threads, states 0, 0, 3 permits, 0 and no owners: %s%n", done.get(), viol.get(), clean ? "yes" : "NO");
    }
}
```

Real output (JDK 21):

```text
== 1. Random calls on one thread, checked against a model of the state int ==
my reading of the rules: 0 of 1,000 runs disagreed; 39,613 calls, each followed by a check of the four state ints and both owner fields
  (the runs reached 10 read holds, 13 write holds and -2 permits at the extremes)
  broken rule set "unlocking a lock you don't hold is a silent no-op": disagreed in 928 runs
  broken rule set "release can't raise the permits above the starting count": disagreed in 742 runs
  broken rule set "a semaphore can't start below zero": disagreed in 297 runs
  broken rule set "countDown at zero still counts down": disagreed in 628 runs
  broken rule set "a thread holding the write lock can't take the read lock (no downgrade)": disagreed in 366 runs
  broken rule set "a thread holding only the read lock can take the write lock (upgrade)": disagreed in 429 runs

== 2. The state int of each synchronizer ==
ReentrantLock locked twice: state 2 (the hold count), owner main
Semaphore(5) after acquire(2): state 3 (the permits left); CountDownLatch(3) after one countDown: state 2 (the count)
ReentrantReadWriteLock, write lock twice then read lock once: state 0x00010002 = 1 reads << 16 | 2 writes
read lock taken 65,535 times, then: Error ("Maximum lock count exceeded")
write lock taken 65,535 times, then: Error
ReentrantLock with its state set to 2,147,483,647 holds, one more lock(): Error; holds still 2,147,483,647

== 3. The wait queue, forced into each state ==
after 1,000,000 uncontended lock/unlock pairs: no head, no tail (tail null)
main holds it, T1, T2, T3 arrived in that order: Exclusive(no thread, 0) -> Exclusive(T1, WAITING) -> Exclusive(T2, WAITING) -> Exclusive(T3, WAITING); tail is the last node: yes
C waited with a timeout: tryLock(150 ms) returned false; queue length 3; Exclusive(no thread, 0) -> Exclusive(T1, WAITING) -> Exclusive(T2, WAITING) -> Exclusive(T3, WAITING); tail is the last node: yes
I was interrupted while waiting: lockInterruptibly threw InterruptedException; queue length 3; Exclusive(no thread, 0) -> Exclusive(T1, WAITING) -> Exclusive(T2, WAITING) -> Exclusive(T3, WAITING); tail is the last node: yes
U used lock() and was interrupted while waiting: still queued: yes; Exclusive(no thread, 0) -> Exclusive(T1, WAITING) -> Exclusive(T2, WAITING) -> Exclusive(T3, WAITING) -> Exclusive(U, WAITING); tail is the last node: yes
main unlocked; T1 now owns it; the new head is the node T1 waited in: yes; its thread field cleared: yes, its prev cleared: yes
  Exclusive(no thread, 0) -> Exclusive(T2, WAITING) -> Exclusive(T3, WAITING) -> Exclusive(U, WAITING); tail is the last node: yes
order the lock was granted: [T1, T2, T3, U (interrupt flag set)]; afterwards: Exclusive(no thread, 0); tail is the last node: yes; state 0

== 4. A Condition: its own queue, then a transfer to the lock's queue ==
W locked 3 times and called await(): lock state 0, owner none; condition queue: ConditionNode(W, COND+WAITING); lock queue: Exclusive(no thread, 0); tail is the last node: yes
main locked and signalled: condition queue empty; lock queue: Exclusive(no thread, 0) -> Condition(W, WAITING); tail is the last node: yes; the very same node: yes; W still waiting: yes
main unlocked: W returned from await() holding the lock 3 times again
await() without holding the lock: IllegalMonitorStateException
signal() without holding the lock: IllegalMonitorStateException

== 5. Shared mode: one release can wake several threads ==
5 threads in acquire() on Semaphore(0): Exclusive(no thread, 0) -> Shared(S1, WAITING) -> Shared(S2, WAITING) -> Shared(S3, WAITING) -> Shared(S4, WAITING) -> Shared(S5, WAITING); tail is the last node: yes
release(3): passed [S1, S2, S3]; still waiting: Shared(no thread, 0) -> Shared(S4, WAITING) -> Shared(S5, WAITING); tail is the last node: yes; permits 0
CountDownLatch(1) with 5 waiting, one countDown(): 5 passed; Shared(no thread, 0); tail is the last node: yes; a later await() returns at once: true

== 6. Barging: who gets a lock that was just released while a thread waits ==
  unfair lock, tryLock() by the releasing thread, a thread queued: took it in at least one of 200 trials
  unfair lock, tryLock(0 s) by the releasing thread, a thread queued: took it in at least one of 200 trials
  fair lock, tryLock() by the releasing thread, a thread queued: took it in at least one of 200 trials
  fair lock, tryLock(0 s) by the releasing thread, a thread queued: took it in 0 of 200 trials
unfair read-write lock: R1 holds the read lock, a writer queued; a new reader's tryLock(0 s): false, tryLock(): true

== 7. A synchronizer of my own on AQS ==
Mutex (tryAcquire = compareAndSetState(0, 1)): 8 threads x 100,000 increments -> 800,000; the owner's tryLock() again: false (not reentrant); unlock() from another thread: IllegalMonitorStateException
one-shot latch (tryAcquireShared = state != 0 ? 1 : -1): 4 queued, one releaseShared -> 4 passed

== 8. 8 threads, random operations, invariants checked inside every critical section ==
200,000 operations; invariant violations 0; afterwards no queued threads, states 0, 0, 3 permits, 0 and no owners: yes
```

What it shows:
- **My model of the state int holds (1):** 0 of 1,000 runs disagreed over 39,613 calls, each checked for its return value, the four `state` ints and both owner fields. The six broken rule sets disagreed in 297 to 928 runs:

  | Broken rule set | Runs that disagreed (of 1,000) | The real rule |
  |---|---|---|
  | unlocking a lock you don't hold is a silent no-op | 928 | `IllegalMonitorStateException`, for the lock, the read lock and the write lock |
  | `release` can't raise the permits above the starting count | 742 | a semaphore has no maximum: `release` just adds, and any thread may call it |
  | a semaphore can't start below zero | 297 | `new Semaphore(-2)` is allowed; it needs 3 releases before an acquire succeeds |
  | `countDown` at zero still counts down | 628 | the count stops at 0; extra `countDown`s do nothing |
  | no downgrade: the write-lock holder can't take the read lock | 366 | it can, which is how you downgrade: take read, then release write |
  | upgrade: a read-lock holder can take the write lock | 429 | `writeLock().tryLock()` returns false; `writeLock().lock()` would wait for ever |

  Two surprises in my rules: `drainPermits()` on −2 permits returned −2 and set the count to 0, and `tryAcquire(0)` on a negative semaphore returned false (it succeeds only when permits − n ≥ 0).
- **What the state holds (2):** a `ReentrantLock` locked twice had state 2 and owner `main`; a `Semaphore(5)` after `acquire(2)` had 3; a latch of 3 after one `countDown` had 2; a read-write lock with 2 write holds and 1 read hold had 0x00010002. That packing is why each count stops at 65,535 with `Error: Maximum lock count exceeded`. A `ReentrantLock` keeps the whole `int`, so its limit is 2,147,483,647 holds (I set the field to reach it, rather than locking two billion times).
- **The queue is lazy (3):** a million uncontended lock and unlock pairs left `head` and `tail` null: an uncontended lock is a compare-and-set and nothing else.
- **The queue in order:** with `main` holding the lock, T1, T2 and T3 queued behind a dummy head with no thread and status 0, each with status `WAITING`, and `tail` pointing at T3; each node's `prev` pointed at the one before.
- **Giving up leaves no trace:** a `tryLock(150 ms)` that timed out returned false, and an interrupted `lockInterruptibly` threw `InterruptedException`; both nodes were gone from the queue afterwards. A thread in plain `lock()` that was interrupted stayed queued, got the lock in its turn, and found its interrupt flag set: `lock()` remembers the interrupt instead of acting on it.
- **The acquirer's node becomes the head:** when `main` unlocked, T1 took the lock, and the new `head` was the very node T1 had waited in, with its thread and `prev` cleared. The queue is never torn down: after everyone finished, a dummy head was left with `tail` pointing at it.
- **The order granted** was T1, T2, T3, U: an unfair lock still serves its queue in order; unfairness only lets newcomers barge.
- **A condition has its own queue (4):** W locked 3 times and called `await()`. While it waited, the lock was free (state 0, no owner), W's `ConditionNode` was in the condition's list with status `COND+WAITING`, and the lock's queue was empty. `signal()` moved the same node object into the lock's queue with status `WAITING`, and W kept waiting until `main` unlocked; it then returned from `await()` holding the lock 3 times again. `await` and `signal` without the lock throw `IllegalMonitorStateException`.
- **Shared mode wakes in a chain (5):** five threads waiting on `Semaphore(0)` were `SharedNode`s behind an `ExclusiveNode` head (the dummy head is always created as one). `release(3)` let exactly S1, S2 and S3 through, in queue order, and left S4 and S5 queued, with a `SharedNode` now at the head. One `countDown()` on a latch of 1 let all five of its waiters through.
- **Barging (6):** with a thread queued, the releasing thread got the lock back at once in at least one of 200 trials with an unfair `tryLock()`, an unfair `tryLock(0 s)`, and even a fair lock's untimed `tryLock()`, which the documentation says ignores fairness. A fair lock's `tryLock(0 s)` got it in 0 of 200: it sees a queued thread and refuses.
- **Readers wait behind a queued writer:** with one reader holding an unfair read-write lock and a writer queued, a new reader's `tryLock(0 s)` returned false, while the untimed `tryLock()` returned true. As I know the source, an unfair read-write lock makes new readers queue when the first waiter is a writer, so a stream of readers can't starve writers.
- **A synchronizer of my own (7):** a mutex whose `tryAcquire` is `compareAndSetState(0, 1)` counted 800,000 increments from 8 threads exactly, refused its owner a second time (not reentrant), and threw `IllegalMonitorStateException` when another thread unlocked it. A one-shot latch whose `tryAcquireShared` returns 1 once the state is set released all 4 of its waiters with one `releaseShared`.
- **Under contention (8):** 8 threads doing 200,000 random operations on a lock (including 1–19 µs timed `tryLock`s that time out and cancel), a read-write lock, a semaphore of 3 and my mutex found 0 invariant violations, and left every queue empty and every state back where it started.

## 4. What a lock costs, timed
> **In one line:** an uncontended AQS lock is a few compare-and-sets; contention costs a little for an unfair lock and a great deal for a fair one, and every wake-up costs microseconds.
>
> **Picture:** walking up to an empty counter takes a second; a queue that moves takes longer; a clerk who must wake each sleeper in turn, even when someone awake is standing at the counter, is slowest of all.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;

public class AqsTimed {                                                          // timed: what a lock costs when nobody else wants it, when 8 threads want it, and what one wake-up costs
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static long sink; static final Object MON = new Object();
    interface Job { double run() throws Exception; }
    static double time(Job j) throws Exception { double[] t = new double[5]; for (int rep = -2; rep < 5; rep++) { double x = j.run(); if (rep >= 0) t[rep] = x; } return median(t); }   // 2 untimed warm-ups, then 5 timed
    static final class Mutex extends AbstractQueuedSynchronizer {                // the lab's non-reentrant mutex
        protected boolean tryAcquire(int x) { if (compareAndSetState(0, 1)) { setExclusiveOwnerThread(Thread.currentThread()); return true; } return false; }
        protected boolean tryRelease(int x) { setExclusiveOwnerThread(null); setState(0); return true; }
        void lock() { acquire(1); } void unlock() { release(1); }
    }
    static final int N = 10_000_000;                                            // each kind gets its own loop, so every call site sees one class
    static double uncontended(String k) throws Exception {
        switch (k) {
            case "synchronized": return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) synchronized (MON) { sink++; } return (System.nanoTime() - t0) / (double) N; });
            case "ReentrantLock": { ReentrantLock l = new ReentrantLock(); return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) { l.lock(); try { sink++; } finally { l.unlock(); } } return (System.nanoTime() - t0) / (double) N; }); }
            case "fair ReentrantLock": { ReentrantLock l = new ReentrantLock(true); return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) { l.lock(); try { sink++; } finally { l.unlock(); } } return (System.nanoTime() - t0) / (double) N; }); }
            case "own AQS mutex": { Mutex l = new Mutex(); return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) { l.lock(); try { sink++; } finally { l.unlock(); } } return (System.nanoTime() - t0) / (double) N; }); }
            case "Semaphore(1)": { Semaphore l = new Semaphore(1); return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) { l.acquire(); try { sink++; } finally { l.release(); } } return (System.nanoTime() - t0) / (double) N; }); }
            case "read lock": { Lock l = new ReentrantReadWriteLock().readLock(); return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) { l.lock(); try { sink++; } finally { l.unlock(); } } return (System.nanoTime() - t0) / (double) N; }); }
            default: { Lock l = new ReentrantReadWriteLock().writeLock(); return time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < N; i++) { l.lock(); try { sink++; } finally { l.unlock(); } } return (System.nanoTime() - t0) / (double) N; }); }
        }
    }
    static double contended(String k, int per) throws Exception {               // 8 threads, per increments each; ns of wall time per increment
        return time(() -> {
            ReentrantLock rl = new ReentrantLock(k.startsWith("fair")); Mutex mx = new Mutex(); AtomicLong al = new AtomicLong(); long[] c = { 0 };
            Runnable body = switch (k) {
                case "synchronized" -> () -> { for (int j = 0; j < per; j++) synchronized (c) { c[0]++; } };
                case "own AQS mutex" -> () -> { for (int j = 0; j < per; j++) { mx.lock(); try { c[0]++; } finally { mx.unlock(); } } };
                case "AtomicLong" -> () -> { for (int j = 0; j < per; j++) al.incrementAndGet(); };
                default -> () -> { for (int j = 0; j < per; j++) { rl.lock(); try { c[0]++; } finally { rl.unlock(); } } };
            };
            Thread[] ts = new Thread[8]; CountDownLatch go = new CountDownLatch(1);
            for (int i = 0; i < 8; i++) ts[i] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { throw new RuntimeException(e); } body.run(); });
            for (Thread t : ts) t.start(); long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(); long el = System.nanoTime() - t0;
            if (c[0] + al.get() != 8L * per) throw new AssertionError(k + " lost updates");
            return el / (8.0 * per);
        });
    }
    public static void main(String[] a) throws Exception {
        StringBuilder sb = new StringBuilder("one thread, no contention, ns per lock + unlock (median of 5):");
        for (String k : List.of("synchronized", "ReentrantLock", "fair ReentrantLock", "own AQS mutex", "Semaphore(1)", "read lock", "write lock")) sb.append(String.format(" %s %.2f,", k, uncontended(k)));
        System.out.println(sb.substring(0, sb.length() - 1));
        sb = new StringBuilder("8 threads incrementing one counter, ns of wall time per increment:");
        for (String k : List.of("synchronized", "ReentrantLock", "own AQS mutex", "AtomicLong", "fair ReentrantLock")) sb.append(String.format(" %s %.1f,", k, contended(k, k.startsWith("fair") ? 20_000 : 200_000)));
        System.out.println(sb.substring(0, sb.length() - 1));
        int R = 50_000;
        double pp = time(() -> {
            ReentrantLock l = new ReentrantLock(); Condition c = l.newCondition(); int[] turn = { 0 };
            Thread b = new Thread(() -> { for (int i = 0; i < R; i++) { l.lock(); try { while (turn[0] != 1) c.awaitUninterruptibly(); turn[0] = 0; c.signal(); } finally { l.unlock(); } } });
            b.start(); long t0 = System.nanoTime();
            for (int i = 0; i < R; i++) { l.lock(); try { turn[0] = 1; c.signal(); while (turn[0] != 0) c.awaitUninterruptibly(); } finally { l.unlock(); } }
            long el = System.nanoTime() - t0; b.join(); return el / 1e3 / R;
        });
        System.out.printf("two threads taking turns through a Condition (park and unpark each way): %.1f µs per round trip%n", pp);
        System.out.println("(checksum " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
one thread, no contention, ns per lock + unlock (median of 5): synchronized 4.48, ReentrantLock 14.39, fair ReentrantLock 14.41, own AQS mutex 12.78, Semaphore(1) 17.36, read lock 17.53, write lock 14.32
8 threads incrementing one counter, ns of wall time per increment: synchronized 53.4, ReentrantLock 24.3, own AQS mutex 21.0, AtomicLong 14.5, fair ReentrantLock 4462.3
two threads taking turns through a Condition (park and unpark each way): 8.3 µs per round trip
(checksum true)
```

- **Over 7 runs:**

  | One thread, no contention | ns per lock + unlock |
  |---|---|
  | `synchronized` | 4.48–5.21 |
  | `ReentrantLock` | 14.07–14.49 |
  | fair `ReentrantLock` | 14.41–15.57 |
  | my AQS mutex | 12.27–13.21 |
  | `Semaphore(1)` | 17.36–17.86 |
  | read lock | 17.53–18.48 |
  | write lock | 14.32–14.55 |

  | 8 threads, one counter | ns of wall time per increment |
  |---|---|
  | `synchronized` | 53.4–68.9 |
  | `ReentrantLock` | 23.7–26.2 |
  | my AQS mutex | 20.3–22.5 |
  | `AtomicLong` (no lock) | 14.5–15.7 |
  | fair `ReentrantLock` | 4,261–4,917 |

  | Two threads taking turns through a `Condition` | 8.1–8.4 µs per round trip |
  |---|---|

- **Uncontended:** every AQS lock costs a compare-and-set to take and a volatile write (plus a look at `head`) to release, about 12 to 18 ns here. `synchronized` was cheaper alone (4.48–5.21 ns); fairness costs almost nothing when nobody waits, because `hasQueuedPredecessors()` finds no queue. The read lock was among the slowest, because it also keeps a per-thread hold count.
- **Contended:** an unfair lock lets the running thread take the lock again while the woken one is still getting up, so most handovers involve no parking: 23.7–26.2 ns, close to `AtomicLong`'s 14.5–15.7 ns. `synchronized` was slower here (53.4–68.9 ns). A fair lock hands over to the longest waiter every time, so every increment pays a park and an unpark: 4,261–4,917 ns, 178 to 201 times slower in each run (Day 68 measured a gap of the same size).
- **A wake-up:** a round trip through a `Condition` is two parks and two unparks: 8.1–8.4 µs, about 600 times an uncontended lock and unlock. That is the real price of blocking, and why the queue is avoided whenever the fast path works.

## 5. Patterns in production practice
> **In one line:** use the built-in synchronizers, pick unfair unless you must, and write your own AQS subclass only for a rule no built-in class has.
>
> **Picture:** the station's standard counters for almost everything; a custom counter only for a rule no standard one has.

- **Default to unfair locks.** Fairness is for long critical sections where starvation is a real risk, and it costs two orders of magnitude under contention.
- **Bounded concurrency:** `Semaphore` (permits); **wait for N events:** `CountDownLatch`; **mutual exclusion with timeouts or interruption:** `ReentrantLock`; **read-mostly data with long reads:** `ReentrantReadWriteLock` or `StampedLock`.
- **Your own AQS subclass** when the rule is genuinely new: a latch that can be reset, a gate that opens and closes, a "resource limit" whose permits come from a size in bytes. Implement only the `try*` methods; keep `state` the whole truth; never block inside them.
- **Thread dumps:** a thread waiting on any of these appears as `parking to wait for <0x...> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)` and so on, as I know it; the address identifies the AQS instance, and the owner shows in `jstack -l` as "Locked ownable synchronizers".
- **Virtual threads:** they park and unpark through the same `LockSupport` calls, so an AQS lock unmounts a waiting virtual thread instead of blocking its carrier, as I know it (backend Day 26).
- **Interrupts:** use `lockInterruptibly` or a timed `tryLock` where cancellation must work; plain `lock()` only sets the flag again afterwards.

## 6. Java built-ins used today, explained
> **In one line:** the AQS methods each synchronizer overrides, the ones it inherits, and the tools the program used to look inside.
>
> **Picture:** the clerk's rule book and the inspector's keys.

- **`getState`, `setState`, `compareAndSetState`:** the only access to `state` a subclass needs; the compare-and-set is what makes a fast path safe.
- **`tryAcquire` / `tryRelease`, `tryAcquireShared` / `tryReleaseShared`, `isHeldExclusively`:** the methods a subclass overrides; the rest of AQS calls them.
- **`acquire`, `acquireInterruptibly`, `tryAcquireNanos`, `release` (and the shared versions):** the inherited methods that queue, park, time out, cancel and wake.
- **`hasQueuedPredecessors()`:** "is someone ahead of me?"; the one line that makes a lock fair.
- **`LockSupport.park` / `unpark`:** park the current thread until another thread unparks it (a permit, so an unpark before the park is not lost); this is what `WAITING` threads in a dump are doing.
- **`AbstractOwnableSynchronizer.setExclusiveOwnerThread`:** records the owner for reentrancy, error checks and thread dumps.
- **`ConditionObject`:** AQS's `Condition`; `await` saves and fully releases the state, then reacquires the same amount.
- **Reflection with `--add-opens`:** `Field.setAccessible(true)` on the private fields of `java.util.concurrent.locks` and `java.util.concurrent` needs both packages opened; otherwise `InaccessibleObjectException`.
- **`Thread.getState()`:** `WAITING` or `TIMED_WAITING` once a thread is parked; the lab uses it to start each thread only after the previous one is in the queue.

## 7. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the station's incident book.

1. **Unlocking a lock you don't hold** (`IllegalMonitorStateException`): put `lock()` before `try` and `unlock()` in `finally`.
2. **Expecting a semaphore to cap its permits** (any thread can `release`, and the permits grow).
3. **Trying to upgrade a read lock** (`tryLock` false; `lock()` waits for ever).
4. **Assuming `lock()` responds to interrupts** (it queued on and set the flag afterwards).
5. **Choosing a fair lock "to be safe"** (4,261–4,917 ns against 23.7–26.2 ns per increment).
6. **Assuming `tryLock()` respects fairness** (it barged on a fair lock).
7. **Calling `await` or `signal` without the lock** (`IllegalMonitorStateException`).
8. **Forgetting that `await` releases every hold** (the lock was free while W, holding it 3 times, waited).
9. **Writing a custom synchronizer that blocks or sleeps inside `tryAcquire`** instead of returning false and letting AQS queue the thread.
10. **Reentering a lock 65,536 times** through a read-write lock in a recursive call (`Error: Maximum lock count exceeded`).

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the inspector's form.

- [ ] `lock()` before `try`, `unlock()` in `finally`, once per `lock()`.
- [ ] Unfair unless starvation has been shown to matter; timed `tryLock(t)` where fairness must hold.
- [ ] Interruptible or timed acquires where cancellation matters.
- [ ] Conditions awaited in a `while` loop, with the lock held; `signal` under the lock.
- [ ] No read-to-write upgrade; downgrade as write → read → release write.
- [ ] Semaphores: each `release` paired with a successful acquire (or a deliberate grant).
- [ ] Latches: count equals the events; `countDown` in `finally` of each task.
- [ ] Custom AQS: `state` is the whole truth; `try*` methods never block; exclusive owner set and cleared.
- [ ] Thread dumps read for "parking to wait for" and ownable synchronizers.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the station's FAQ board.

1. **What is AQS?** A framework class with one `volatile int state` and a FIFO queue of parked threads; subclasses define what acquiring and releasing mean through `tryAcquire`/`tryRelease` (or the shared versions), and AQS handles queueing, parking, timeouts, interrupts and conditions.
2. **How does `ReentrantLock` work?** State is the hold count. `lock` compare-and-sets 0 → 1 and records the owner, or adds 1 if the owner is the current thread; otherwise it queues and parks. `unlock` subtracts 1 and, at 0, clears the owner and unparks the first waiter.
3. **Fair against unfair?** Unfair lets an arriving thread take a free lock ahead of the queue; fair first checks `hasQueuedPredecessors()`. Unfair is much faster under contention (23.7–26.2 against 4,261–4,917 ns here), because the running thread doesn't have to wait for a sleeper to wake.
4. **What happens to a thread that waits?** It appends a node at the tail with compare-and-set, marks it `WAITING`, parks; when unparked it tries again; on success its node becomes the new head.
5. **How does `Condition.await` work?** It adds a node to the condition's own list, fully releases the lock (saving the hold count), parks; `signal` moves the node into the lock's queue; when it gets the lock it restores the saved count.
6. **How does one `countDown` wake all waiters?** Shared mode: the first waiter acquires and wakes the next shared waiter, which does the same, down the queue.
7. **What does the read-write lock's state look like?** Read holds in the high 16 bits, write holds in the low 16; so each is limited to 65,535.
8. **Why no upgrade?** Two readers both wanting to upgrade would each wait for the other to release its read lock: deadlock. So the write lock requires no readers at all.
9. **What does `lock()` do on interrupt?** Keeps waiting, then sets the interrupt flag again after acquiring; `lockInterruptibly` throws `InterruptedException` and cancels its node.
10. **Write a mutex with AQS.** `tryAcquire`: `compareAndSetState(0, 1)`, set the owner; `tryRelease`: check the owner, clear it, `setState(0)`; `lock` = `acquire(1)`, `unlock` = `release(1)`.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the station manager's incident log.

1. **"Throughput fell 100 times after we made the lock fair."** Every handover is a park and unpark; go back to unfair, or shorten the critical section.
2. **"Threads hang in `ReentrantReadWriteLock$WriteLock.lock`."** A thread holding a read lock asked for the write lock; release the read lock first.
3. **"The connection limiter lets more than 10 through."** Someone calls `release` without a successful acquire (for example, in a `finally` around a failed `tryAcquire`).
4. **"Cancelling the task didn't stop the thread waiting for the lock."** It used `lock()`; use `lockInterruptibly` or a timed `tryLock`.
5. **"A thread dump shows 200 threads parked on one `NonfairSync`."** One hot lock; find the owner under "Locked ownable synchronizers", then shorten, split or remove the lock.
6. **"Readers time out while writes are rare."** A queued writer blocks new readers on an unfair read-write lock; long reads plus one writer stall everyone, so keep read sections short or use `StampedLock`'s optimistic reads.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 85 practice problems](day-85-practice-problems.md): 12 Java problems on a reentrant lock's state and owner, a semaphore's permits, a latch, the read-write lock's packed state, the wait queue as threads arrive and leave, cancellation, fair and unfair grants, shared propagation, a condition's transfer, readers behind a queued writer, a mutex of your own on AQS, and the cost of handovers.
- **Quick revision:**
  - AQS = `volatile int state` + FIFO queue of parked threads; subclasses write `tryAcquire`/`tryRelease` (or shared).
  - States: hold count; permits (can be negative, no maximum); count left (stops at 0); reads << 16 | writes.
  - Queue: created on first contention; dummy head; node per waiter; the acquirer's node becomes the head; cancelled nodes unlinked.
  - Unfair = barging allowed; fair = `hasQueuedPredecessors()`; untimed `tryLock()` always barges.
  - Condition: own list, full release, `signal` moves the node, same hold count restored.
  - Shared mode propagates; queued writer blocks new readers; no upgrade, downgrade allowed.
