# Backend Day 69: Lock-Free Programming in Java (compare-and-set and the CAS loop; `compareAndExchange` and its witness; a lost update forced step by step and fixed by CAS; the Treiber stack and the Michael-Scott queue built from CAS; the ABA problem played out on reused nodes and stopped by `AtomicStampedReference`; `VarHandle`s and field updaters; copy-on-write snapshots and lazy initialisation by CAS; and, timed, 8 threads counting at 62.8–71.1 million increments a second through `AtomicLong` against 662–1070 through `LongAdder`, and a lock-free stack that did not reliably beat a locked one)

**Goal:**
- Know what **compare-and-set (CAS)** gives you: an update that happens only if the value is still the one you read, so a thread that lost the race finds out and retries instead of overwriting.
- Write the standard lock-free pieces correctly: the **CAS loop**, the **Treiber stack**, the **Michael-Scott queue**, a **copy-on-write snapshot** behind an `AtomicReference`, **lazy initialisation** by CAS, and fields updated through a **`VarHandle`**.
- Know the traps: **ABA**, side effects inside `updateAndGet`, **contention** that makes a single CAS target slower than a lock-free design should be, and the cases where a plain lock is simpler and just as fast.
- Ready for: "What is CAS?", "Implement a lock-free stack", "What is the ABA problem and does it happen in Java?", "`AtomicLong` or `LongAdder`?", "What is a `VarHandle`?", "Is lock-free always faster?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about the JDK's internals and the hardware (which instructions a CAS becomes, how `LongAdder` spreads its cells, how `ConcurrentLinkedDeque` unlinks nodes) is as I know them from the JDK source and docs, not something these programs show.
- `AtomicLab` printed the same output on 6 runs (md5 `98b78cbc`), and the pasted output is a 7th. Every fact it prints is forced: latches order the threads in the lost-update section, the ABA section is one thread playing both threads' steps in a fixed order, and the concurrent sections print only facts that hold in any interleaving (counts, exactly-once, per-producer order).
- `AtomicBench` runs each case twice in one JVM and prints the second; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Every case checks that its total is exact, and the stack cases check that every pop found an element.
- **What I changed after a run:** the lab first printed "some CAS attempts failed and were retried: true" for 8 threads. That is near-certain but not forced, so it doesn't belong in a program whose output must be the same every run; the timed program counts retries instead.
- **What the runs showed:**
  - **CAS:** `compareAndSet(5, 6)` on 5 succeeded and a second one failed; `compareAndExchange` returned the value it found (the **witness**), whether it succeeded or not.
  - **A lost update, forced:** two threads both read 5. With `get()` then `set()` both wrote 6, and one increment was lost. With CAS, the second thread's `compareAndSet(5, 6)` failed, it re-read 6 and set 7.
  - **ABA:** with a node object handed back by a pool, a paused pop's `CAS(top A → B)` succeeded after another thread had popped A and B and pushed A again, and put the popped B back on top. With fresh nodes, the CAS failed (a new node is a different object). With an `AtomicStampedReference`, it failed too (the stamp had moved from 0 to 3).
  - **Lock-free structures:** a Treiber stack (4 pushers, 4 poppers) and a Michael-Scott queue (4 producers, 4 consumers) each moved 400,000 values exactly once, and no consumer saw one producer's items out of order.
  - **`VarHandle`:** CAS, `getAndAdd` and `getAndBitwiseOr` worked on volatile and plain fields and on array elements; an `int` argument for a `long` field was widened, but a `long` for an `int` field threw `WrongMethodTypeException`. `AtomicIntegerFieldUpdater` refused a non-volatile field.
  - **Patterns:** 8 threads inserting 1,000 keys each into an immutable map behind `updateAndGet` ended with 8,000 keys. In the lazy-init race, 8 threads each built a candidate, exactly 1 was installed, and all 8 used it.
  - **Timed, 8 threads:** `synchronized` 24.1–33.7 million increments a second, `ReentrantLock` 38.2–42.1, a hand-written CAS loop 33.8–37.8 (with 0.096–0.185 failed CAS per increment), `AtomicLong.incrementAndGet` 62.8–71.1, `LongAdder` 662–1070. One thread alone: `synchronized` 46.0–55.4, `AtomicLong` 180.9–195.8. Push+pop pairs: Treiber stack 4.3–4.5 million a second, a `synchronized` `ArrayDeque` 2.4–5.0, `ConcurrentLinkedDeque` 2.0–2.1. A `volatile long` with `++` lost 71.4–77.3% of the increments.
- Builds on [Day 34](day-34-java-memory-model-concurrency.md) (visibility, `volatile`, the atomic classes) and [Day 68](day-68-locks-and-synchronizers.md) (locks and synchronizers); [Day 59](day-59-backpressure-and-bounded-queues.md) uses bounded queues, and low-level design [Day 66](../low-level-design/day-66-crdt-counters-registers-and-sets.md) shows the same "merge, don't lock" idea across machines.

---

## 1. Simple explanation
> **In one line:** instead of locking, read the value, compute the new one, and ask the hardware to store it only if nobody changed it meanwhile; if somebody did, try again.
>
> **Picture:** a shared whiteboard with one number on it. You don't hold the marker; you write your answer on a sticky note together with the number you saw, and the board's keeper puts it up only if the board still shows that number. Otherwise you look again and redo your sum.

A lock makes other threads wait. A CAS makes a thread that lost the race redo its small piece of work. "Lock-free" means that some thread always makes progress: a thread paused in the middle of an update (by the scheduler, a page fault or a GC safepoint) can't stop the others, because it holds nothing. It does not mean "faster": under heavy contention on one variable, many threads redo work, and the timed section shows a hand-written CAS loop losing to a plain `incrementAndGet` and a lock-free stack only roughly matching a locked one.

## 2. Key definitions
> **In one line:** the words of lock-free code.
>
> **Picture:** the labels on the sticky notes and the board.

- **CAS (compare-and-set):** atomically, "if the value is `expected`, set it to `new` and say true; otherwise change nothing and say false". On x86 it is the `LOCK CMPXCHG` instruction, as I know it.
- **`compareAndExchange`:** the same, but it returns the value it found (the **witness**), so a failed attempt already tells you the current value without another read.
- **CAS loop:** read, compute, CAS, and on failure go back to read. `updateAndGet`, `accumulateAndGet` and friends are CAS loops written for you.
- **Lock-free:** some thread always completes in a bounded number of its own steps, whatever the others do. **Wait-free:** every thread does. **Obstruction-free:** a thread completes if it runs alone. A CAS loop is lock-free but not wait-free: one thread can keep losing.
- **Treiber stack:** a linked stack whose `push` and `pop` are each one CAS on the `top` pointer.
- **Michael-Scott queue:** a linked queue with a dummy head node, a `head` and a `tail`; an enqueue first links the node (a CAS on the last node's `next`), then swings `tail` (a second CAS), and any thread that finds `tail` behind helps move it. `ConcurrentLinkedQueue` is based on it, as I know it.
- **ABA:** a value goes from A to B and back to A between your read and your CAS; the CAS succeeds although the world changed. With references in Java it needs the **same object** to come back, which happens with pooled or reused nodes, not with `new` nodes while you still hold the old reference (the garbage collector can't reuse an object you can still reach).
- **`AtomicStampedReference`:** a reference plus an `int` stamp, compared and set together; bump the stamp on every change and ABA can't fool the CAS. **`AtomicMarkableReference`:** the same with a boolean.
- **`VarHandle`** (Java 9+): a typed handle to a field, a static or an array element, with plain, opaque, acquire/release and volatile access and the atomic operations (CAS, `getAndAdd`, bitwise ops), replacing most uses of `sun.misc.Unsafe`.
- **Contention:** many threads updating the same memory location; each CAS moves the cache line between cores, as I know the hardware does.
- **`LongAdder`:** a counter split into a base and cells; under contention, threads add into different cells, and `sum()` adds them up.

## 3. The program: atomics, CAS loops, ABA and lock-free structures
> **In one line:** ten experiments, each printing only what the threads can't change.
>
> **Picture:** a lab bench where the ABA experiment is played out by one person moving both hands in a fixed order.

```java
import java.lang.invoke.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

public class AtomicLab {                                                        // every fact printed is forced (latches, joins, or one thread playing two), so the output is the same every run
    static final int T = 8;
    static void par(int n, IntConsumer body) throws Exception {                 // n threads, released together, joined
        CyclicBarrier go = new CyclicBarrier(n); List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < n; i++) { final int id = i; Thread t = new Thread(() -> { try { go.await(); } catch (Exception e) { throw new RuntimeException(e); } body.accept(id); }); t.start(); ts.add(t); }
        for (Thread t : ts) t.join();
    }
    // a Treiber stack: push and pop are one CAS on the top pointer
    static final class Node<E> { final E item; Node<E> next; Node(E item) { this.item = item; } }
    static final class TreiberStack<E> {
        final AtomicReference<Node<E>> top = new AtomicReference<>();
        void push(E e) { Node<E> n = new Node<>(e); Node<E> t; do { t = top.get(); n.next = t; } while (!top.compareAndSet(t, n)); }
        E pop() { Node<E> t; do { t = top.get(); if (t == null) return null; } while (!top.compareAndSet(t, t.next)); return t.item; }
    }
    // a Michael-Scott queue: enqueue links the node, then swings the tail; anyone who finds the tail lagging helps
    static final class MSQueue<E> {
        static final class QNode<E> { final E item; final AtomicReference<QNode<E>> next = new AtomicReference<>(); QNode(E item) { this.item = item; } }
        final AtomicReference<QNode<E>> head, tail;
        MSQueue() { QNode<E> d = new QNode<>(null); head = new AtomicReference<>(d); tail = new AtomicReference<>(d); }
        void offer(E e) {
            QNode<E> n = new QNode<>(e);
            while (true) {
                QNode<E> t = tail.get(), nx = t.next.get();
                if (t != tail.get()) continue;
                if (nx == null) { if (t.next.compareAndSet(null, n)) { tail.compareAndSet(t, n); return; } }
                else tail.compareAndSet(t, nx);                                  // help: the tail lags one node behind
            }
        }
        E poll() {
            while (true) {
                QNode<E> h = head.get(), t = tail.get(), first = h.next.get();
                if (h != head.get()) continue;
                if (first == null) return null;
                if (h == t) { tail.compareAndSet(t, first); continue; }
                if (head.compareAndSet(h, first)) return first.item;            // the old dummy is dropped; first becomes the dummy
            }
        }
    }
    static class Counter { volatile int hits; int plain; long big; }
    static final VarHandle HITS, PLAIN, BIG, ARR;
    static { try { MethodHandles.Lookup l = MethodHandles.lookup(); HITS = l.findVarHandle(Counter.class, "hits", int.class); PLAIN = l.findVarHandle(Counter.class, "plain", int.class); BIG = l.findVarHandle(Counter.class, "big", long.class); ARR = MethodHandles.arrayElementVarHandle(long[].class); } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); } }

    public static void main(String[] args) throws Exception {
        System.out.println("-- 1. the atomic operations --");
        AtomicInteger a = new AtomicInteger(5);
        System.out.println("compareAndSet(5, 6) on 5: " + a.compareAndSet(5, 6) + ", value " + a.get() + "; compareAndSet(5, 7) again: " + a.compareAndSet(5, 7) + ", value " + a.get());
        System.out.println("compareAndExchange(5, 9) on 6 returns the witness " + a.compareAndExchange(5, 9) + " (failed); compareAndExchange(6, 9) returns " + a.compareAndExchange(6, 9) + " (succeeded), value " + a.get());
        System.out.println("getAndIncrement " + a.getAndIncrement() + ", incrementAndGet " + a.incrementAndGet() + ", getAndUpdate(x*2) " + a.getAndUpdate(x -> x * 2) + ", updateAndGet(x-1) " + a.updateAndGet(x -> x - 1) + ", accumulateAndGet(100, max) " + a.accumulateAndGet(100, Math::max));

        System.out.println("-- 2. a lost update, forced: two threads read 5, both write 6 --");
        for (boolean cas : new boolean[]{false, true}) {
            AtomicInteger v = new AtomicInteger(5); CountDownLatch bothRead = new CountDownLatch(2), firstWrote = new CountDownLatch(1); List<String> log = Collections.synchronizedList(new ArrayList<>());
            Runnable[] r = new Runnable[2];
            for (int i = 0; i < 2; i++) { final int id = i; r[i] = () -> {
                try {
                    int seen = v.get(); bothRead.countDown(); bothRead.await();
                    if (id == 1) firstWrote.await();
                    if (!cas) { v.set(seen + 1); log.add("T" + id + " read " + seen + ", set " + (seen + 1)); }
                    else { while (!v.compareAndSet(seen, seen + 1)) { log.add("T" + id + " CAS(" + seen + ", " + (seen + 1) + ") failed, re-read " + v.get()); seen = v.get(); } log.add("T" + id + " CAS(" + seen + ", " + (seen + 1) + ") succeeded"); }
                    if (id == 0) firstWrote.countDown();
                } catch (InterruptedException e) { throw new RuntimeException(e); } }; }
            Thread t0 = new Thread(r[0]), t1 = new Thread(r[1]); t0.start(); t1.start(); t0.join(); t1.join();
            System.out.println((cas ? "with a CAS loop:  " : "with get() + set(): ") + String.join("; ", log) + " -> final " + v.get() + (v.get() == 7 ? " (both increments kept)" : " (one increment lost)"));
        }

        System.out.println("-- 3. a CAS loop under contention keeps every increment --");
        AtomicLong c = new AtomicLong();
        par(T, id -> { for (int i = 0; i < 250_000; i++) { long x; do { x = c.get(); } while (!c.compareAndSet(x, x + 1)); } });
        System.out.println(T + " threads x 250,000 CAS-loop increments = " + c.get() + " (exact: " + (c.get() == 2_000_000) + "; how many CAS attempts failed varies, so the timed program counts them)");

        System.out.println("-- 4. ABA on a Treiber stack, played out step by step by one thread acting as two --");
        for (String mode : new String[]{"reused nodes", "fresh nodes", "stamped reference"}) {
            Node<String> A = new Node<>("A"), B = new Node<>("B"), C = new Node<>("C"); A.next = B; B.next = C;
            AtomicReference<Node<String>> top = new AtomicReference<>(A); AtomicStampedReference<Node<String>> stop = new AtomicStampedReference<>(A, 0);
            Node<String> t1top = A, t1next = A.next; int[] st = new int[1]; stop.get(st); int t1stamp = st[0];   // thread 1 starts pop(): reads top A and its next B, then is paused
            // thread 2: pop A, pop B, push A again (a pool hands back the same node object), or push a fresh node holding "A"
            Node<String> again = mode.equals("fresh nodes") ? new Node<>("A") : A; again.next = C;
            if (mode.equals("stamped reference")) { stop.compareAndSet(A, B, 0, 1); stop.compareAndSet(B, C, 1, 2); stop.compareAndSet(C, again, 2, 3); }
            else { top.compareAndSet(A, B); top.compareAndSet(B, C); top.compareAndSet(C, again); }
            boolean ok = mode.equals("stamped reference") ? stop.compareAndSet(t1top, t1next, t1stamp, t1stamp + 1) : top.compareAndSet(t1top, t1next);   // thread 1 resumes: CAS(top A -> B)
            Node<String> now = mode.equals("stamped reference") ? stop.getReference() : top.get(); List<String> items = new ArrayList<>(); for (Node<String> n = now; n != null; n = n.next) items.add(n.item);
            System.out.println(String.format("%-19s thread 1's CAS(A -> B) %s; stack now %s%s", mode + ":", ok ? "succeeded" : "failed", items, ok ? "  <- B was popped by thread 2, yet it is back on top" : ""));
        }

        System.out.println("-- 5. the Treiber stack under 4 pushers and 4 poppers --");
        TreiberStack<Integer> stack = new TreiberStack<>(); int per = 100_000; AtomicIntegerArray seenTimes = new AtomicIntegerArray(4 * per); AtomicInteger popped = new AtomicInteger();
        par(T, id -> { if (id < 4) { for (int i = 0; i < per; i++) stack.push(id * per + i); } else { while (popped.get() < 4 * per) { Integer x = stack.pop(); if (x != null) { seenTimes.incrementAndGet(x); popped.incrementAndGet(); } else Thread.onSpinWait(); } } });
        boolean once = true; for (int i = 0; i < 4 * per; i++) once &= seenTimes.get(i) == 1;
        System.out.println("400,000 pushed, " + popped.get() + " popped; every value popped exactly once: " + once + "; stack empty: " + (stack.pop() == null));

        System.out.println("-- 6. a Michael-Scott queue: 4 producers, 4 consumers, FIFO per producer --");
        MSQueue<Long> q = new MSQueue<>(); AtomicInteger got = new AtomicInteger(); AtomicIntegerArray qseen = new AtomicIntegerArray(4 * per); AtomicInteger orderBroken = new AtomicInteger();
        par(T, id -> { if (id < 4) { for (int i = 0; i < per; i++) q.offer(((long) id << 32) | i); }
                       else { long[] last = {-1, -1, -1, -1}; while (got.get() < 4 * per) { Long x = q.poll(); if (x == null) { Thread.onSpinWait(); continue; } int p = (int) (x >>> 32), i = (int) (long) x; if (i <= last[p]) orderBroken.incrementAndGet(); last[p] = i; qseen.incrementAndGet(p * per + i); got.incrementAndGet(); } } });
        boolean qonce = true; for (int i = 0; i < 4 * per; i++) qonce &= qseen.get(i) == 1;
        System.out.println("400,000 offered, " + got.get() + " polled; each exactly once: " + qonce + "; a consumer ever saw a producer's items out of order: " + (orderBroken.get() > 0) + "; empty: " + (q.poll() == null));

        System.out.println("-- 7. VarHandle and field updaters --");
        Counter k = new Counter();
        System.out.println("CAS on a volatile int field: " + HITS.compareAndSet(k, 0, 10) + ", then getAndAdd(5) returns " + (int) HITS.getAndAdd(k, 5) + ", field " + k.hits);
        System.out.println("CAS on a plain (non-volatile) field works too: " + PLAIN.compareAndSet(k, 0, 3) + ", field " + k.plain + "; getAndBitwiseOr(4) returns " + (int) PLAIN.getAndBitwiseOr(k, 4) + ", field " + k.plain);
        long[] arr = new long[4]; ARR.setRelease(arr, 2, 7L); System.out.println("array element VarHandle: setRelease(arr, 2, 7), getAcquire " + (long) ARR.getAcquire(arr, 2) + ", getAndAdd(arr, 2, 3) returns " + (long) ARR.getAndAdd(arr, 2, 3L) + ", arr " + Arrays.toString(arr));
        BIG.set(k, 1); System.out.println("an int argument for a long field is widened: getAndAdd(k, 2) returns " + (long) BIG.getAndAdd(k, 2) + ", field " + k.big);
        try { HITS.set(k, 5L); System.out.println("a long argument for an int field: accepted"); } catch (WrongMethodTypeException e) { System.out.println("a long argument for an int field: " + e.getClass().getSimpleName()); }
        try { HITS.withInvokeExactBehavior().set(k, (short) 1); System.out.println("withInvokeExactBehavior and a short: accepted"); } catch (WrongMethodTypeException e) { System.out.println("withInvokeExactBehavior() and a short argument for an int field: " + e.getClass().getSimpleName()); }
        AtomicIntegerFieldUpdater<Counter> up = AtomicIntegerFieldUpdater.newUpdater(Counter.class, "hits");
        System.out.println("AtomicIntegerFieldUpdater on the same field: incrementAndGet " + up.incrementAndGet(k));
        try { AtomicIntegerFieldUpdater.newUpdater(Counter.class, "plain"); } catch (IllegalArgumentException e) { System.out.println("a field updater on a non-volatile field: " + e.getClass().getSimpleName() + ": " + e.getMessage()); }

        System.out.println("-- 8. copy-on-write snapshots through AtomicReference.updateAndGet --");
        AtomicReference<Map<Integer, Integer>> snap = new AtomicReference<>(Map.of()); LongAdder calls = new LongAdder();
        par(T, id -> { for (int i = 0; i < 1_000; i++) { final int key = id * 1_000 + i; snap.updateAndGet(m -> { calls.increment(); HashMap<Integer, Integer> n = new HashMap<>(m); n.put(key, key); return Map.copyOf(n); }); } });
        System.out.println(T + " threads x 1,000 inserts into an immutable map: size " + snap.get().size() + "; the update function ran at least 8,000 times: " + (calls.sum() >= 8_000) + " (a failed CAS runs it again, so it must have no side effects)");
        try { snap.get().put(-1, -1); } catch (UnsupportedOperationException e) { System.out.println("a reader's snapshot can't be changed: " + e.getClass().getSimpleName()); }

        System.out.println("-- 9. LongAdder and LongAccumulator --");
        LongAdder add = new LongAdder(); LongAccumulator mx = new LongAccumulator(Math::max, Long.MIN_VALUE);
        par(T, id -> { for (int i = 0; i < 250_000; i++) { add.increment(); mx.accumulate(id * 1_000_000L + i); } });
        System.out.println("LongAdder after 8 x 250,000: sum " + add.sum() + "; sumThenReset " + add.sumThenReset() + ", then sum " + add.sum() + "; LongAccumulator(max) " + mx.get());

        System.out.println("-- 10. lazy initialisation by CAS: everyone builds, one wins --");
        AtomicReference<Object> inst = new AtomicReference<>(); AtomicInteger built = new AtomicInteger(), won = new AtomicInteger(); Set<Object> used = ConcurrentHashMap.newKeySet();
        par(T, id -> { Object mine = new Object(); built.incrementAndGet(); Object w = inst.compareAndExchange(null, mine); if (w == null) { won.incrementAndGet(); w = mine; } used.add(w); });
        System.out.println(built.get() + " candidates built, " + won.get() + " installed, distinct instances in use " + used.size() + " (if building is expensive or has effects, use a holder class or a lock instead)");
    }
}
```

Real output (JDK 21):

```text
-- 1. the atomic operations --
compareAndSet(5, 6) on 5: true, value 6; compareAndSet(5, 7) again: false, value 6
compareAndExchange(5, 9) on 6 returns the witness 6 (failed); compareAndExchange(6, 9) returns 6 (succeeded), value 9
getAndIncrement 9, incrementAndGet 11, getAndUpdate(x*2) 11, updateAndGet(x-1) 21, accumulateAndGet(100, max) 100
-- 2. a lost update, forced: two threads read 5, both write 6 --
with get() + set(): T0 read 5, set 6; T1 read 5, set 6 -> final 6 (one increment lost)
with a CAS loop:  T0 CAS(5, 6) succeeded; T1 CAS(5, 6) failed, re-read 6; T1 CAS(6, 7) succeeded -> final 7 (both increments kept)
-- 3. a CAS loop under contention keeps every increment --
8 threads x 250,000 CAS-loop increments = 2000000 (exact: true; how many CAS attempts failed varies, so the timed program counts them)
-- 4. ABA on a Treiber stack, played out step by step by one thread acting as two --
reused nodes:       thread 1's CAS(A -> B) succeeded; stack now [B, C]  <- B was popped by thread 2, yet it is back on top
fresh nodes:        thread 1's CAS(A -> B) failed; stack now [A, C]
stamped reference:  thread 1's CAS(A -> B) failed; stack now [A, C]
-- 5. the Treiber stack under 4 pushers and 4 poppers --
400,000 pushed, 400000 popped; every value popped exactly once: true; stack empty: true
-- 6. a Michael-Scott queue: 4 producers, 4 consumers, FIFO per producer --
400,000 offered, 400000 polled; each exactly once: true; a consumer ever saw a producer's items out of order: false; empty: true
-- 7. VarHandle and field updaters --
CAS on a volatile int field: true, then getAndAdd(5) returns 10, field 15
CAS on a plain (non-volatile) field works too: true, field 3; getAndBitwiseOr(4) returns 3, field 7
array element VarHandle: setRelease(arr, 2, 7), getAcquire 7, getAndAdd(arr, 2, 3) returns 7, arr [0, 0, 10, 0]
an int argument for a long field is widened: getAndAdd(k, 2) returns 1, field 3
a long argument for an int field: WrongMethodTypeException
withInvokeExactBehavior() and a short argument for an int field: WrongMethodTypeException
AtomicIntegerFieldUpdater on the same field: incrementAndGet 16
a field updater on a non-volatile field: IllegalArgumentException: Must be volatile type
-- 8. copy-on-write snapshots through AtomicReference.updateAndGet --
8 threads x 1,000 inserts into an immutable map: size 8000; the update function ran at least 8,000 times: true (a failed CAS runs it again, so it must have no side effects)
a reader's snapshot can't be changed: UnsupportedOperationException
-- 9. LongAdder and LongAccumulator --
LongAdder after 8 x 250,000: sum 2000000; sumThenReset 2000000, then sum 0; LongAccumulator(max) 7249999
-- 10. lazy initialisation by CAS: everyone builds, one wins --
8 candidates built, 1 installed, distinct instances in use 1 (if building is expensive or has effects, use a holder class or a lock instead)
```

What it shows:
- **Section 1:** a failed `compareAndSet` changes nothing; `compareAndExchange(5, 9)` on 6 returned 6 and failed, and `compareAndExchange(6, 9)` returned 6 and succeeded. You compare the witness with your expected value to know which.
- **Section 2:** the lost update needs no bad luck, just two reads before either write; the latches force that order. The CAS version is the same code with `compareAndSet` instead of `set`, plus the loop.
- **Section 3:** 8 threads × 250,000 increments came out exact with a CAS loop; the timed program measures how many CAS attempts failed on the way.
- **Section 4:** the first line is ABA: thread 1 read top A and next B, thread 2 popped A and B and pushed **the same node A** back, and thread 1's CAS saw A and installed B, a node that is no longer in the stack. In C or C++ this is how freed memory gets reused; in Java it takes an object pool or a node you reuse on purpose. A fresh node (second line) or a stamp (third line) makes the CAS fail, and thread 1 re-reads.
- **Sections 5 and 6:** the two classic structures, with every value accounted for. Per-producer order in the queue is a real guarantee: one consumer polls in sequence, and a linearizable queue can't hand it a producer's later item before an earlier one.
- **Section 7:** a `VarHandle` is found once (in a `static final` field, so the JIT can treat it as a constant, as I know it) and works on plain fields too. Its calls are checked at run time against the field's type: widening is allowed, narrowing is not, and `withInvokeExactBehavior()` rejects any conversion. The older `Atomic*FieldUpdater` classes insist on `volatile` fields.
- **Section 8:** a copy-on-write map gives readers a snapshot that can never change under them; the cost is a full copy per write, so it suits data read far more often than written (configuration, routing tables, feature flags as on [Day 62](day-62-feature-flags-and-dynamic-configuration.md)). The update function may run more than once, so it must have no side effects.
- **Section 9:** `LongAdder` gave the exact sum; `sumThenReset` read it and zeroed it. Its `sum()` is exact only when no thread is adding; while they are, it is a moment-in-the-middle value, as the JDK docs say.
- **Section 10:** CAS-based lazy init builds a candidate in every thread that races, then keeps one. That is fine for cheap objects; for expensive ones or ones with side effects (opening a connection), use a holder class (the JVM runs a class's initialiser once) or a lock.

## 4. What lock-free costs (timed)
> **In one line:** the same counter and the same stack, done with a lock, with CAS and with striping, on 1 and 8 threads.
>
> **Picture:** a race between a turnstile, a scramble for one door, and a hall with many doors.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;
import java.util.function.*;

public class AtomicBench {                                                      // each case runs twice in this JVM; the second run is printed
    static final int T = 8, N = 2_000_000;
    static long par(int n, IntConsumer body) throws Exception {                 // returns elapsed ns from the common start
        CyclicBarrier go = new CyclicBarrier(n + 1); List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < n; i++) { final int id = i; Thread t = new Thread(() -> { try { go.await(); } catch (Exception e) { throw new RuntimeException(e); } body.accept(id); }); t.start(); ts.add(t); }
        go.await(); long t0 = System.nanoTime(); for (Thread t : ts) t.join(); return System.nanoTime() - t0;
    }
    static final class Node { final int item; Node next; Node(int item) { this.item = item; } }
    static final AtomicReference<Node> top = new AtomicReference<>();
    static void push(int e) { Node n = new Node(e); Node t; do { t = top.get(); n.next = t; } while (!top.compareAndSet(t, n)); }
    static int pop() { Node t; do { t = top.get(); if (t == null) return -1; } while (!top.compareAndSet(t, t.next)); return t.item; }
    static long syncCount; static final Object LOCK = new Object(); static final ReentrantLock RL = new ReentrantLock();
    static long lockCount; static final AtomicLong al = new AtomicLong(), casC = new AtomicLong(), retries = new AtomicLong(); static final LongAdder adder = new LongAdder();
    static volatile long racy;
    static final ArrayDeque<Integer> sdq = new ArrayDeque<>(); static final ConcurrentLinkedDeque<Integer> cld = new ConcurrentLinkedDeque<>();
    static final Map<String, double[]> res = new LinkedHashMap<>();

    static void count(String name, int threads, Runnable reset, IntConsumer body, LongSupplier total) throws Exception {
        for (int rep = 0; rep < 2; rep++) {
            reset.run(); long ns = par(threads, body); long want = (long) threads * N;
            if (total.getAsLong() != want) throw new AssertionError(name + " lost increments: " + total.getAsLong());
            res.put(name, new double[]{ns / 1e6, want / (ns / 1e3)});
        }
    }
    public static void main(String[] args) throws Exception {
        for (int threads : new int[]{1, T}) {
            String s = threads == 1 ? "1 thread,  " : T + " threads, ";
            count(s + "synchronized", threads, () -> syncCount = 0, id -> { for (int i = 0; i < N; i++) synchronized (LOCK) { syncCount++; } }, () -> syncCount);
            count(s + "ReentrantLock", threads, () -> lockCount = 0, id -> { for (int i = 0; i < N; i++) { RL.lock(); try { lockCount++; } finally { RL.unlock(); } } }, () -> lockCount);
            count(s + "AtomicLong.incrementAndGet", threads, () -> al.set(0), id -> { for (int i = 0; i < N; i++) al.incrementAndGet(); }, al::get);
            count(s + "CAS loop (get, compareAndSet)", threads, () -> { casC.set(0); retries.set(0); }, id -> { long rt = 0; for (int i = 0; i < N; i++) { long x; while (true) { x = casC.get(); if (casC.compareAndSet(x, x + 1)) break; rt++; } } retries.addAndGet(rt); }, casC::get);
 double rpo = retries.get() / (double) ((long) threads * N); res.put(s + "CAS retries per increment", new double[]{-1, rpo});
            count(s + "LongAdder.increment", threads, adder::reset, id -> { for (int i = 0; i < N; i++) adder.increment(); }, adder::sum);
        }
        long lostPct = 0;
        for (int rep = 0; rep < 2; rep++) { racy = 0; par(T, id -> { for (int i = 0; i < N; i++) racy++; }); lostPct = Math.round(100.0 * (T * (long) N - racy) / (T * (long) N) * 10); }
        int P = 500_000;
        for (int rep = 0; rep < 2; rep++) {
            top.set(null); long ns = par(T, id -> { for (int i = 0; i < P; i++) { push(i); if (pop() < 0) throw new AssertionError("empty"); } });
            if (top.get() != null) throw new AssertionError("left over"); res.put("8 threads, Treiber stack push+pop", new double[]{ns / 1e6, T * (double) P / (ns / 1e3)});
            ns = par(T, id -> { for (int i = 0; i < P; i++) { cld.push(i); if (cld.poll() == null) throw new AssertionError("empty"); } });
            res.put("8 threads, ConcurrentLinkedDeque push+poll", new double[]{ns / 1e6, T * (double) P / (ns / 1e3)});
            ns = par(T, id -> { for (int i = 0; i < P; i++) { synchronized (sdq) { sdq.push(i); } synchronized (sdq) { if (sdq.poll() == null) throw new AssertionError("empty"); } } });
            res.put("8 threads, synchronized ArrayDeque push+poll", new double[]{ns / 1e6, T * (double) P / (ns / 1e3)});
        }
        System.out.println("CPUs: " + Runtime.getRuntime().availableProcessors() + "; " + N + " increments per thread, " + P + " push+pop pairs per thread");
        for (var e : res.entrySet()) {
            double[] v = e.getValue();
            if (v[0] < 0) System.out.println(String.format("%-46s %8.3f", e.getKey(), v[1]));
            else System.out.println(String.format("%-46s %8.1f ms %8.1f M %s/s", e.getKey(), v[0], v[1], e.getKey().contains("push") ? "pairs" : "increments"));
        }
        System.out.println("8 threads, volatile long racy++ (no lock):      " + (lostPct / 10.0) + "% of the increments lost");
    }
}
```

Real output (JDK 21):

```text
CPUs: 8; 2000000 increments per thread, 500000 push+pop pairs per thread
1 thread,  synchronized                            36.6 ms     54.7 M increments/s
1 thread,  ReentrantLock                           31.4 ms     63.7 M increments/s
1 thread,  AtomicLong.incrementAndGet              11.0 ms    182.3 M increments/s
1 thread,  CAS loop (get, compareAndSet)           17.6 ms    113.8 M increments/s
1 thread,  CAS retries per increment              0.000
1 thread,  LongAdder.increment                     18.6 ms    107.5 M increments/s
8 threads, synchronized                           475.2 ms     33.7 M increments/s
8 threads, ReentrantLock                          407.7 ms     39.2 M increments/s
8 threads, AtomicLong.incrementAndGet             246.5 ms     64.9 M increments/s
8 threads, CAS loop (get, compareAndSet)          457.2 ms     35.0 M increments/s
8 threads, CAS retries per increment              0.096
8 threads, LongAdder.increment                     19.0 ms    842.7 M increments/s
8 threads, Treiber stack push+pop                 923.4 ms      4.3 M pairs/s
8 threads, ConcurrentLinkedDeque push+poll       1879.5 ms      2.1 M pairs/s
8 threads, synchronized ArrayDeque push+poll     1149.0 ms      3.5 M pairs/s
8 threads, volatile long racy++ (no lock):      74.9% of the increments lost
```

| Case (ranges over 7 runs) | Result |
|---|---|
| 1 thread, `synchronized` | 46.0–55.4 M increments/s |
| 1 thread, `ReentrantLock` | 60.7–68.2 M increments/s |
| 1 thread, `AtomicLong.incrementAndGet` | 180.9–195.8 M increments/s |
| 1 thread, CAS loop | 86.4–115.4 M increments/s |
| 1 thread, `LongAdder` | 107.5–116.7 M increments/s |
| 8 threads, `synchronized` | 24.1–33.7 M increments/s |
| 8 threads, `ReentrantLock` | 38.2–42.1 M increments/s |
| 8 threads, `AtomicLong.incrementAndGet` | 62.8–71.1 M increments/s |
| 8 threads, CAS loop | 33.8–37.8 M increments/s, 0.096–0.185 failed CAS per increment |
| 8 threads, `LongAdder` | 662–1070 M increments/s |
| 8 threads, Treiber stack | 4.3–4.5 M push+pop pairs/s |
| 8 threads, `synchronized` `ArrayDeque` | 2.4–5.0 M push+pop pairs/s |
| 8 threads, `ConcurrentLinkedDeque` | 2.0–2.1 M push+pop pairs/s |
| 8 threads, `volatile long` `++` | 71.4–77.3% of increments lost |

How to read it:
- **8 threads on one `AtomicLong` together did fewer increments a second than 1 thread alone** in every run (62.8–71.1 against 180.9–195.8 million). Adding threads to one hot variable adds no throughput: each increment must own the cache line, so the cores take turns.
- **`LongAdder` was at least 9 times faster than `AtomicLong` with 8 threads** in every run, because the threads mostly add into different cells. With 1 thread it was slower than `AtomicLong` (107.5–116.7 against 180.9–195.8): it pays for the cells it doesn't need. Use it for counters that are written much more than read (metrics, hit counts); use `AtomicLong` when you need the exact current value or a CAS on it, such as an id or a sequence number.
- **`incrementAndGet` beat my hand-written CAS loop by at least 1.7 times with 8 threads.** On x86, `getAndAdd` becomes one `LOCK XADD` that always succeeds, while a CAS loop can fail and go round again (0.096–0.185 failed attempts per increment here), as I know the JIT does it. Prefer the specific atomic method when there is one.
- **The locked `ArrayDeque` and the Treiber stack overlapped** (2.4–5.0 against 4.3–4.5 million pairs a second): in at least one of the 7 runs the lock was faster. Both have one hot spot (the lock, or the `top` pointer), and the Treiber stack also allocates a node for every push. `ConcurrentLinkedDeque` was the slowest in every run; it is a doubly linked deque that does more CAS work per operation, as I know it. Lock-free structures pay off when a thread holding a lock could be paused, or when there are several hot spots to spread over, not because CAS is magic.
- **The `volatile long` lost 71.4–77.3% of 16,000,000 increments.** `volatile` makes each read and write visible; it does not make `++` atomic ([Day 34](day-34-java-memory-model-concurrency.md)).

## 5. Patterns in production practice
> **In one line:** the few lock-free shapes worth using in service code, and the rest left to the JDK.
>
> **Picture:** the toolbox shelf with the ready-made tools at the front.

- **Counters and gauges:** `LongAdder` for hot metrics, `AtomicLong` for sequence numbers and anything you CAS. Micrometer counters are built on adders, as I know it.
- **Immutable snapshot behind an `AtomicReference`:** configuration, routing tables, feature flags, a circuit breaker's state. Readers do one volatile read; writers build a new object and CAS (or just `set` it, if there is one writer).
- **State machines by CAS:** `compareAndSet(STARTING, RUNNING)` makes exactly one thread perform a transition (start once, close once, complete a future once, as `CompletableFuture.complete` does, as I know it).
- **Use the JDK's lock-free structures** (`ConcurrentLinkedQueue`, `ConcurrentHashMap`, `ConcurrentSkipListMap`, the atomic classes) rather than writing your own; writing one is an interview exercise and a library author's job.
- **Avoid hot spots:** stripe a counter, shard a map, give each thread its own buffer and merge later. Contention costs more than the choice between CAS and a lock.
- **Measure before switching:** a lock with a short critical section is often as fast, and much easier to reason about ([Day 63](day-63-benchmarking-and-load-testing.md)).

## 6. Java built-ins used today, explained
> **In one line:** the classes and methods in the programs.
>
> **Picture:** the label on each tool.

| Built-in | What it does | Note |
|---|---|---|
| `AtomicInteger`/`AtomicLong` `compareAndSet(e, n)` | sets to n if the value is e; returns success | the base of everything else |
| `compareAndExchange(e, n)` | the same, returns the witness | saves a read after a failure |
| `weakCompareAndSet*` | may fail spuriously even when the value matches | only inside a loop |
| `getAndIncrement`, `getAndAdd`, `incrementAndGet` | atomic add | one instruction on x86, as I know it |
| `updateAndGet(f)`, `getAndUpdate(f)`, `accumulateAndGet(x, f)` | CAS loops with your function | the function may run several times |
| `AtomicReference<V>` | the same for a reference | compares with `==`, not `equals` |
| `AtomicStampedReference<V>` | reference plus `int` stamp | fixes ABA |
| `AtomicIntegerArray`, `AtomicLongArray` | atomic array elements | |
| `AtomicIntegerFieldUpdater` | atomic ops on a `volatile int` field of many objects | saves an object per field |
| `LongAdder`, `LongAccumulator` | striped counter, striped reduce (max, min) | `sum()` not a snapshot under writes |
| `MethodHandles.lookup().findVarHandle(C, name, type)` | a `VarHandle` for a field | keep it in a `static final` |
| `MethodHandles.arrayElementVarHandle(long[].class)` | a `VarHandle` for array elements | |
| `VarHandle` `getAcquire`/`setRelease`, `getOpaque`, `get`/`set` | weaker or plain access modes | release/acquire is enough for publishing |
| `Thread.onSpinWait()` | a hint inside a spin loop | `PAUSE` on x86, as I know it |

## 7. Common mistakes
> **In one line:** the bugs that come with going lock-free.
>
> **Picture:** the sticky notes that went up on the board when they shouldn't have.

1. **`get()` then `set()`** instead of a CAS: the lost update of section 2.
2. **`volatile` for a counter:** visibility without atomicity; 71.4–77.3% lost here.
3. **Side effects inside `updateAndGet`:** the function re-runs after a failed CAS (logging twice, sending twice).
4. **A CAS loop that doesn't re-read** after a failure: it fails forever, or (with a sloppy compare) overwrites.
5. **Pooling or reusing nodes in a lock-free structure** without a stamp: ABA (section 4).
6. **Comparing boxed values with `AtomicReference.compareAndSet`:** it uses `==`; `Integer` 1000 boxed twice is two objects, so the CAS fails although the numbers are equal.
7. **Checking two atomics separately** ("if count < max, increment") instead of one CAS on one value: the check and the act are not atomic together.
8. **Believing lock-free means faster:** see section 4; one hot variable is slow whatever guards it.
9. **`LongAdder.sum()` used as an exact snapshot** while threads add, or `LongAdder` used for an id sequence (it has no `incrementAndGet`).
10. **Busy-spinning without a limit or a hint:** burns a core; spin a little with `Thread.onSpinWait()`, then park or back off.
11. **Using `weakCompareAndSet` outside a loop:** it may fail for no reason.
12. **A `VarHandle` looked up on every call** or stored in a non-final field: slow, and the JIT can't fold it, as I know it.

## 8. Every-corner checklist
> **In one line:** what to check before saying "it's thread-safe without locks".
>
> **Picture:** the inspection list on the board keeper's clipboard.

- [ ] Every read-modify-write is one atomic method or a CAS loop that re-reads on failure.
- [ ] Each invariant lives in **one** atomic variable (or one immutable object behind one `AtomicReference`).
- [ ] Functions passed to `updateAndGet`/`accumulateAndGet` are pure.
- [ ] No reused nodes, or a stamp on the reference.
- [ ] Hot counters are `LongAdder`; sequences are `AtomicLong`.
- [ ] Spin loops are bounded or use `onSpinWait` and back off.
- [ ] Two-step updates (like the queue's link-then-swing) leave a state that other threads can recognise and help finish.
- [ ] Benchmarked against a plain lock with the real thread count.
- [ ] `VarHandle`s are `static final`; field updaters point at `volatile` fields.
- [ ] Reference CAS compares identity; values are not boxed numbers or strings compared by value.

## 9. Interview questions with answers
> **In one line:** the questions on lock-free code and how to answer them.
>
> **Picture:** the board keeper's oral exam.

1. **What is CAS?** An atomic "set to new if it is still expected", returning whether it worked; the hardware provides it (`LOCK CMPXCHG` on x86, as I know it). Build updates on it as read, compute, CAS, retry.
2. **Lock-free versus wait-free?** Lock-free: the system as a whole always progresses; one thread may starve. Wait-free: every thread finishes in bounded steps. A CAS loop is lock-free.
3. **Write a lock-free stack.** The Treiber stack: push makes a node pointing at the current top and CASes top to it; pop reads top, CASes top to top.next, and returns the old top's item; both retry on failure (section 5's program).
4. **What is ABA, and does it happen in Java?** Value A becomes B and then A again between a read and a CAS, so the CAS succeeds wrongly. In Java it needs the same object back (a pool or reused nodes) because the GC doesn't reuse a reachable object; fix it with `AtomicStampedReference` or by not reusing nodes (section 4).
5. **`AtomicLong` or `LongAdder`?** `LongAdder` for write-heavy counters (at least 9 times faster with 8 threads here); `AtomicLong` when you need the exact value, a CAS, or `incrementAndGet` for ids.
6. **Is lock-free always faster than a lock?** No. With one hot spot, the cache line is the bottleneck either way; here a locked `ArrayDeque` overlapped a Treiber stack. Lock-free helps against paused lock holders and priority problems, and when work spreads over many locations.
7. **What is a `VarHandle`?** A typed handle to a field or array element with access modes (plain, opaque, acquire/release, volatile) and atomic operations; the supported replacement for `Unsafe` in libraries.
8. **How does the Michael-Scott queue stay consistent with two CAS per enqueue?** After the first CAS links the node, the tail is one behind; every thread that sees `tail.next != null` helps by CASing `tail` forward, so the half-done state is always recognisable and finishable.
9. **What does `updateAndGet` require of its function?** No side effects, because it can run more than once.
10. **How do you make "start only once" thread-safe without a lock?** `if (state.compareAndSet(NEW, STARTING)) start();`: exactly one thread wins.
11. **Why is `volatile x++` wrong?** It is a read and a write; another thread's write can land in between. `volatile` gives visibility and ordering, not atomicity.
12. **What is false sharing?** Two variables written by different threads that sit on one cache line, so the cores fight over it although they share nothing; `LongAdder`'s cells are padded against it (with `@Contended`, as I know it).

## 10. Scenario-based questions
> **In one line:** production symptoms and the lock-free cause behind them.
>
> **Picture:** the incident tickets on the board.

1. **A request counter on a dashboard reads far too low under load.** A `volatile long` with `++`, or `get()` then `set()`; use `LongAdder` (or `AtomicLong.incrementAndGet` if you need each value).
2. **CPU went up after a lock was replaced by a CAS loop, and throughput didn't.** The loop spins on one hot variable; measure the retries, use the dedicated atomic method, stripe the data, or go back to the lock.
3. **An object pool in a lock-free queue occasionally returns an item twice.** ABA on reused nodes; add a stamp or stop pooling the nodes.
4. **A config reload sometimes sends two notifications.** A side effect inside `updateAndGet`'s function, re-run after a failed CAS; do the CAS first, then notify once with the result.
5. **An id generator built on `LongAdder` handed out duplicates.** `LongAdder` has no atomic read-and-increment; use `AtomicLong.incrementAndGet` ([Day 66](day-66-unique-ids-uuid-snowflake-sequences.md)).
6. **A service's "initialise once" opened two database pools.** CAS-based lazy init builds in every racing thread; use a holder class, a lock, or build the pool before serving traffic.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the card.
>
> **Picture:** the homework and the pocket card.

- **Practice:** [Day 69 practice problems](day-69-practice-problems.md): 12 problems that model lock-free algorithms step by step (atomic operations, lost updates and CAS loops under a schedule, ABA with and without stamps, the Michael-Scott queue's lagging tail, a striped counter, a seqlock, a single-producer ring buffer, CAS lazy init, exponential backoff, a CAS max tracker, and a work-stealing deque's last-element race).
- **Quick revision:**
  - CAS: set only if unchanged; on failure, re-read and retry.
  - `compareAndExchange` returns the witness.
  - Prefer `incrementAndGet` to a hand loop; `LongAdder` for hot counters.
  - ABA needs the same object back; stamps or fresh nodes fix it.
  - Treiber: one CAS on top. Michael-Scott: link, then swing tail; help a lagging tail.
  - `updateAndGet` functions must be pure.
  - Lock-free ≠ faster; one hot spot is slow either way.
