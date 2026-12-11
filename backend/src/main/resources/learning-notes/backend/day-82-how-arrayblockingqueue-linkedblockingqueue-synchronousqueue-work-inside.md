# Backend Day 82: How ArrayBlockingQueue, LinkedBlockingQueue and SynchronousQueue Work Inside (three blocking queues that make one producer wait for one consumer in different ways: an `ArrayBlockingQueue` is a circular array behind one lock, a `LinkedBlockingQueue` a chain of nodes behind two locks and an atomic count, and a `SynchronousQueue` holds nothing and hands each item from one thread to another; replicas of the first two agreed with their real private state in 245,423 random operations, an empty `LinkedBlockingQueue` made a producer wait for the consumers' lock, and the unfair `SynchronousQueue` served the last waiting consumer first 20 times of 20)

**Goal:**
- Know how each of the three stores items and which lock a `put` and a `take` need, and what that buys: a fixed array allocated up front, a node per item, or no storage at all.
- Read their private state by reflection and check replicas against it after every operation: the array, `takeIndex`, `putIndex` and `count` of an `ArrayBlockingQueue`; the chain of nodes, `head`, `last` and `count` of a `LinkedBlockingQueue`.
- Show the surprises: `remove(o)` sliding later items back, `clear()` not resetting the indexes, nodes that point to themselves after a `poll`, a producer that waits for the consumers' lock, the default capacity of 2,147,483,647, and the order in which a `SynchronousQueue` serves waiting consumers.
- Time them against each other and `ArrayDeque`, and count their memory by hand.
- Ready for: "How is ArrayBlockingQueue implemented?", "ArrayBlockingQueue or LinkedBlockingQueue?", "Why does LinkedBlockingQueue have two locks?", "What is a SynchronousQueue for?", "Why is my unbounded queue eating the heap?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED QLab.java` on JDK 21 (about 2 s). The flag lets the program read the private fields; without it, it stops with an `IllegalStateException`. The timed part: `java QBench.java` (about 19 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `QLab` printed the same output on 6 runs (md5 `93781583`), and the pasted output is a 7th. Its random choices come from a seeded `Random`; its thread experiments wait for a thread's state (or 300 ms) instead of guessing with sleeps.
- **Reading private fields:** `ArrayBlockingQueue.items`, `takeIndex`, `putIndex`, `count` and `lock`; `LinkedBlockingQueue.head`, `last`, `count`, `capacity`, `takeLock` and `putLock`, and its nodes' `item` and `next`; `SynchronousQueue.transferer`. These are JDK internals; the names are JDK 21's and can change. `--add-opens` is a standard JVM option; nothing was installed.
- **The models** are my reading of the rules, written separately:
  - **`ArrayBlockingQueue`:** a replica of the array and its three numbers, step by step: `offer` writes at `putIndex` and moves it on (wrapping to 0), `poll` clears the slot at `takeIndex` and moves it on, `remove(o)` finds the first equal item from `takeIndex` and, unless it is the head, slides every later item back one slot, `drainTo` takes from the head, and `clear` empties the slots and sets `takeIndex` to `putIndex`. Compared slot by slot after every operation.
  - **`LinkedBlockingQueue`:** an `ArrayDeque` of the items, compared with the chain from `head.next`; also checked: `head.item` is always `null`, `last` is the final node, and the atomic count equals the size.
  - **4,000 random runs each,** with capacities 1 to 8 and values 0 to 4 (so `remove(o)` often has several equal items to choose from): 123,890 and 121,533 operations.
- **A check of the checks:** I broke each model on purpose and reran it:
  | Broken model | Runs that disagreed (of 4,000) |
  |---|---|
  | `remove(o)` leaves a hole instead of sliding the later items back | 1,992 |
  | `clear()` resets both indexes to 0 | 1,787 |
  | `LinkedBlockingQueue.remove(o)` takes the last equal item, not the first | 169 |
- `QBench` times each case twice untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). Its memory lines count the bytes the measuring thread allocated (`com.sun.management.ThreadMXBean`, a HotSpot API), and came out the same in all 7 runs.
- What I say about the JDK source and the reasons behind design choices is as I know it; the programs show only what their outputs show.
- **What I changed after a run:** the first `QLab` left a dead line in the replica's `removeAt` from an earlier way of building the broken copy; I removed it, and the output didn't change. I added the third broken model after the first two, because the `LinkedBlockingQueue` checks had no check of their own.
- It builds on backend [Day 59](day-59-backpressure-and-bounded-queues.md) (bounded queues and backpressure, from the outside), [Day 68](day-68-locks-and-synchronizers.md) (locks and conditions), [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (CAS) and [Day 77](day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md) (`ArrayDeque`'s circular array, without the locks).

---

## 1. Simple explanation
> **In one line:** a blocking queue is a queue whose `put` waits while it is full and whose `take` waits while it is empty; the three differ in where they keep items and which lock each side needs.
>
> **Picture:** three ways to pass parcels between two shifts. A rack with 1,024 numbered slots and one key to the room (`ArrayBlockingQueue`). A conveyor belt you add trays to at one end and take from at the other, with separate doors for loaders and pickers (`LinkedBlockingQueue`). And no rack at all: the loader waits until a picker holds out their hands (`SynchronousQueue`).

- **`ArrayBlockingQueue`:** an `Object[]` of the capacity, allocated in the constructor; `putIndex` and `takeIndex` chase each other round it, and `count` says how full it is. One `ReentrantLock` guards everything, with two conditions: `notEmpty` (takers wait) and `notFull` (putters wait).
- **`LinkedBlockingQueue`:** a singly linked chain with a dummy first node; `put` appends a node at `last` under `putLock`, `take` advances `head` under `takeLock`, and an `AtomicInteger count` connects the two sides. Optionally bounded; by default its capacity is `Integer.MAX_VALUE`.
- **`SynchronousQueue`:** no capacity: `put` waits until a `take` arrives and the item passes from hand to hand. `offer` without a waiting taker returns `false`, `size()` is always 0. In JDK 21 its work is done by a subclass of `LinkedTransferQueue`.

## 2. Key definitions
> **In one line:** condition, signal, circular array, dummy node, self-link, fairness, hand-off.
>
> **Picture:** the labels on the three loading bays.

- **Condition:** `lock.newCondition()`, a waiting room tied to a lock: `await()` releases the lock and sleeps; `signal()` wakes one waiter, which takes the lock again before returning.
- **`put` / `take`:** block; **`offer` / `poll`:** return `false` / `null` at once (or after a timeout, in their timed forms); **`add` / `remove()`:** throw.
- **Circular array:** indexes that wrap from the last slot to 0, so items never move during `offer` and `poll`.
- **Dummy node:** the first node of a `LinkedBlockingQueue` holds no item; the real first item is `head.next`. Both ends then always exist, and `put` and `take` touch different nodes.
- **Self-link:** after a `poll`, the old dummy's `next` points to itself, so it can't keep the rest of the chain reachable from an old reference to it (as I know it, this helps the GC and tells iterators the node is gone).
- **Fairness:** with `fair = true`, `ArrayBlockingQueue`'s lock (and a `SynchronousQueue`'s matching) serves waiting threads in arrival order; unfair lets a newcomer go first, which is usually faster.
- **Hand-off:** passing an item directly from a producer thread to a consumer thread with nothing stored in between.

## 3. The program: two replicas against the real private state, and three experiments with threads
> **In one line:** check each queue against a model after every operation, then show who waits for which lock and who gets served first.
>
> **Picture:** an inspector who checks every slot and tray after every parcel, then tries the doors.

```java
import java.lang.reflect.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.locks.*;

public class QLab {                                                              // ArrayBlockingQueue, LinkedBlockingQueue and SynchronousQueue: models checked against the real private state
    static Object get(Object o, String name) { try { Class<?> c = o.getClass(); while (c != null) { try { Field f = c.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException e) { c = c.getSuperclass(); } } throw new IllegalStateException("no field " + name); }
        catch (InaccessibleObjectException | IllegalAccessException e) { throw new IllegalStateException("run with --add-opens java.base/java.util.concurrent=ALL-UNNAMED", e); } }

    // ---- ArrayBlockingQueue: a replica of the circular array, step by step
    static final class AbqModel {
        final Object[] items; int take, put, count; boolean breakRemove, breakClear;
        AbqModel(int cap) { items = new Object[cap]; }
        boolean offer(Object e) { if (count == items.length) return false; items[put] = e; if (++put == items.length) put = 0; count++; return true; }
        Object poll() { if (count == 0) return null; Object e = items[take]; items[take] = null; if (++take == items.length) take = 0; count--; return e; }
        void removeAt(int r) {
            if (r == take) { items[take] = null; if (++take == items.length) take = 0; count--; return; }
            for (int i = r; ; ) { int pred = i; if (++i == items.length) i = 0; if (i == put) { items[pred] = null; put = pred; break; } items[pred] = items[i]; }   // slide the later items back by one
            count--;
        }
        boolean remove(Object o) { for (int k = 0, i = take; k < count; k++, i = (i + 1) % items.length) if (o.equals(items[i])) { if (breakRemove) { items[i] = null; count--; return true; } removeAt(i); return true; } return false; }
        void clear() { int i = take; for (int k = 0; k < count; k++, i = (i + 1) % items.length) items[i] = null; if (breakClear) { take = put = 0; } else take = put; count = 0; }
        int drainTo(List<Object> c, int max) { int n = Math.min(max, count), i = 0; for (; i < n; i++) { c.add(items[take]); items[take] = null; if (++take == items.length) take = 0; } count -= n; return n; }
    }
    static String abqDiff(ArrayBlockingQueue<Integer> q, AbqModel m) {
        Object[] it = (Object[]) get(q, "items"); int t = (int) get(q, "takeIndex"), p = (int) get(q, "putIndex"), c = (int) get(q, "count");
        if (t != m.take || p != m.put || c != m.count) return "indexes take " + t + "/" + m.take + " put " + p + "/" + m.put + " count " + c + "/" + m.count;
        for (int i = 0; i < it.length; i++) if (!Objects.equals(it[i], m.items[i])) return "slot " + i + ": " + it[i] + " vs " + m.items[i];
        return null;
    }
    static int[] abqRuns(int runs, boolean brRemove, boolean brClear, long seed) {    // {runs with a disagreement, operations checked}
        Random r = new Random(seed); int bad = 0, ops = 0;
        for (int run = 0; run < runs; run++) {
            int cap = 1 + r.nextInt(8); ArrayBlockingQueue<Integer> q = new ArrayBlockingQueue<>(cap); AbqModel m = new AbqModel(cap); m.breakRemove = brRemove; m.breakClear = brClear;
            for (int k = 0, n = 1 + r.nextInt(60); k < n; k++, ops++) {
                int op = r.nextInt(100); Integer v = r.nextInt(5); Object a, b;
                if (op < 40) { a = q.offer(v); b = m.offer(v); } else if (op < 70) { a = q.poll(); b = m.poll(); } else if (op < 85) { a = q.remove(v); b = m.remove(v); }
                else if (op < 92) { int mx = r.nextInt(4); List<Object> x = new ArrayList<>(), y = new ArrayList<>(); a = q.drainTo(x, mx) + " " + x; b = m.drainTo(y, mx) + " " + y; }
                else if (op < 96) { q.clear(); m.clear(); a = b = null; } else { a = q.peek(); b = m.count == 0 ? null : m.items[m.take]; }
                if (!Objects.equals(a, b) || abqDiff(q, m) != null) { bad++; break; }
            }
        }
        return new int[] { bad, ops };
    }

    // ---- LinkedBlockingQueue: a list model plus checks of the node structure
    static int[] lbqRuns(int runs, long seed, int[] st, boolean brLast) {                         // st: {polls whose old head was self-linked, polls, removes whose node kept its next, removes, clears leaving head == last}
        Random r = new Random(seed); int bad = 0, ops = 0;
        for (int run = 0; run < runs; run++) {
            int cap = 1 + r.nextInt(8); LinkedBlockingQueue<Integer> q = new LinkedBlockingQueue<>(cap); ArrayDeque<Integer> m = new ArrayDeque<>();
            for (int k = 0, n = 1 + r.nextInt(60); k < n; k++, ops++) {
                int op = r.nextInt(100); Integer v = r.nextInt(5); Object a, b;
                if (op < 40) { a = q.offer(v); b = m.size() < cap && m.add(v); }
                else if (op < 70) { Object h = get(q, "head"); a = q.poll(); b = m.poll(); if (a != null) { st[1]++; if (get(h, "next") == h) st[0]++; } }
                else if (op < 85) { Object node = null, after = null; for (Object p = get(get(q, "head"), "next"); p != null; p = get(p, "next")) if (v.equals(get(p, "item"))) { node = p; after = get(p, "next"); break; }
                    a = q.remove(v); b = brLast ? m.removeLastOccurrence(v) : m.removeFirstOccurrence(v); if (node != null) { st[3]++; if (get(node, "next") == after && get(node, "item") == null) st[2]++; } }
                else if (op < 92) { int mx = r.nextInt(4); List<Object> x = new ArrayList<>(), y = new ArrayList<>(); a = q.drainTo(x, mx) + " " + x; for (int i = 0; i < mx && !m.isEmpty(); i++) y.add(m.poll()); b = y.size() + " " + y; }
                else { q.clear(); m.clear(); a = b = null; if (get(q, "head") == get(q, "last")) st[4]++; }
                List<Object> chain = new ArrayList<>(); Object h = get(q, "head"), last = null; for (Object p = get(h, "next"); p != null; p = get(p, "next")) { chain.add(get(p, "item")); last = p; }
                boolean ok = Objects.equals(a, b) && get(h, "item") == null && chain.equals(new ArrayList<>(m)) && get(q, "last") == (last == null ? h : last) && ((java.util.concurrent.atomic.AtomicInteger) get(q, "count")).get() == m.size();
                if (!ok) { bad++; break; }
            }
        }
        return new int[] { bad, ops };
    }

    // ---- thread experiments: who blocks while a queue's lock is held, and which waiting consumer a SynchronousQueue serves first
    static String offerWhileLocked(BlockingQueue<Integer> q, String lockField) throws Exception {
        ReentrantLock l = (ReentrantLock) get(q, lockField); l.lock();
        try { Thread t = new Thread(() -> q.offer(42)); t.start(); t.join(300); String s = t.isAlive() ? "blocked (" + t.getState() + "), size " + q.size() : "finished, size " + q.size(); l.unlock(); t.join(); return s; }
        finally { if (l.isHeldByCurrentThread()) l.unlock(); }
    }
    static String handoffOrder(boolean fair) throws Exception {
        int[] firstGot = new int[3];
        for (int rep = 0; rep < 20; rep++) {
            SynchronousQueue<Integer> q = new SynchronousQueue<>(fair); int[] got = new int[3]; Thread[] c = new Thread[3];
            for (int i = 0; i < 3; i++) { int id = i; c[i] = new Thread(() -> { try { got[id] = q.take(); } catch (InterruptedException e) { } }); c[i].start(); while (c[i].getState() != Thread.State.WAITING) Thread.onSpinWait(); }
            for (int v = 0; v < 3; v++) q.put(v); for (Thread t : c) t.join();
            for (int i = 0; i < 3; i++) if (got[i] == 0) firstGot[i]++;
        }
        return "the first item went to the first waiting consumer " + firstGot[0] + " times, the second " + firstGot[1] + ", the last " + firstGot[2] + " (of 20)";
    }

    public static void main(String[] args) throws Exception {
        System.out.println("ArrayBlockingQueue against a replica of its circular array (offer, poll, remove(o), drainTo, clear, peek; capacities 1-8, values 0-4):");
        int[] a = abqRuns(4_000, false, false, 1); System.out.printf("  real vs replica: %d of 4,000 runs disagreed; %,d operations checked (items array slot by slot, takeIndex, putIndex, count)%n", a[0], a[1]);
        int[] b1 = abqRuns(4_000, true, false, 1), b2 = abqRuns(4_000, false, true, 1);
        System.out.printf("  check of the check: a replica whose remove(o) leaves a hole disagreed in %,d runs; one whose clear() resets both indexes to 0 in %,d runs%n", b1[0], b2[0]);
        ArrayBlockingQueue<Integer> w = new ArrayBlockingQueue<>(5); for (int i = 1; i <= 5; i++) w.offer(i); w.poll(); w.poll(); w.offer(6); w.offer(7); w.remove(4);
        System.out.println("  example: capacity 5, offer 1..5, poll twice, offer 6 and 7, remove(4): items " + Arrays.toString((Object[]) get(w, "items")) + ", takeIndex " + get(w, "takeIndex") + ", putIndex " + get(w, "putIndex") + ", count " + get(w, "count"));
        w.clear(); System.out.println("  after clear(): takeIndex " + get(w, "takeIndex") + ", putIndex " + get(w, "putIndex") + " (not reset to 0)");
        System.out.println("LinkedBlockingQueue against a list, and its nodes (the same operations except peek):");
        int[] st = new int[5]; int[] l = lbqRuns(4_000, 2, st, false); int[] lb = lbqRuns(4_000, 2, new int[5], true);
        System.out.printf("  real vs model: %d of 4,000 runs disagreed; %,d operations checked (head's item null, the chain, last, count)%n", l[0], l[1]);
        System.out.printf("  poll: the old head node pointed to itself afterwards in %,d of %,d polls; remove(o): the unlinked node kept its next (item cleared) in %,d of %,d; clear(): head == last afterwards in %,d clears%n", st[0], st[1], st[2], st[3], st[4]);
        System.out.printf("  check of the check: a model whose remove(o) takes the last equal item, not the first, disagreed in %,d runs%n", lb[0]);
        LinkedBlockingQueue<Integer> d = new LinkedBlockingQueue<>(); System.out.println("  new LinkedBlockingQueue<>(): capacity " + get(d, "capacity") + ", remainingCapacity " + d.remainingCapacity());
        System.out.println("offer from a second thread while this thread holds the queue's lock (waited 300 ms):");
        ArrayBlockingQueue<Integer> q1 = new ArrayBlockingQueue<>(4); q1.offer(1); System.out.println("  ArrayBlockingQueue, holding its only lock:               " + offerWhileLocked(q1, "lock"));
        LinkedBlockingQueue<Integer> q2 = new LinkedBlockingQueue<>(4); q2.offer(1); System.out.println("  LinkedBlockingQueue holding 1 item, holding takeLock:    " + offerWhileLocked(q2, "takeLock"));
        LinkedBlockingQueue<Integer> q3 = new LinkedBlockingQueue<>(4); System.out.println("  LinkedBlockingQueue, empty, holding takeLock:            " + offerWhileLocked(q3, "takeLock"));
        LinkedBlockingQueue<Integer> q4 = new LinkedBlockingQueue<>(4); q4.offer(1); System.out.println("  LinkedBlockingQueue holding 1 item, holding putLock:     " + offerWhileLocked(q4, "putLock"));
        System.out.println("  fairness: new ArrayBlockingQueue<>(4).lock fair " + ((ReentrantLock) get(new ArrayBlockingQueue<>(4), "lock")).isFair() + ", new ArrayBlockingQueue<>(4, true).lock fair " + ((ReentrantLock) get(new ArrayBlockingQueue<>(4, true), "lock")).isFair());
        SynchronousQueue<Integer> sq = new SynchronousQueue<>();
        System.out.println("SynchronousQueue: offer with nobody waiting " + sq.offer(1) + "; size " + sq.size() + "; peek " + sq.peek() + "; remainingCapacity " + sq.remainingCapacity() + "; its transferer is a " + get(sq, "transferer").getClass().getSuperclass().getSimpleName());
        System.out.println("  three consumers wait in turn, then three puts (20 repetitions):");
        System.out.println("  unfair (default): " + handoffOrder(false)); System.out.println("  fair:             " + handoffOrder(true));
    }
}
```

Real output (JDK 21):

```text
ArrayBlockingQueue against a replica of its circular array (offer, poll, remove(o), drainTo, clear, peek; capacities 1-8, values 0-4):
  real vs replica: 0 of 4,000 runs disagreed; 123,890 operations checked (items array slot by slot, takeIndex, putIndex, count)
  check of the check: a replica whose remove(o) leaves a hole disagreed in 1,992 runs; one whose clear() resets both indexes to 0 in 1,787 runs
  example: capacity 5, offer 1..5, poll twice, offer 6 and 7, remove(4): items [7, null, 3, 5, 6], takeIndex 2, putIndex 1, count 4
  after clear(): takeIndex 1, putIndex 1 (not reset to 0)
LinkedBlockingQueue against a list, and its nodes (the same operations except peek):
  real vs model: 0 of 4,000 runs disagreed; 121,533 operations checked (head's item null, the chain, last, count)
  poll: the old head node pointed to itself afterwards in 20,159 of 20,159 polls; remove(o): the unlinked node kept its next (item cleared) in 3,268 of 3,268; clear(): head == last afterwards in 9,756 clears
  check of the check: a model whose remove(o) takes the last equal item, not the first, disagreed in 169 runs
  new LinkedBlockingQueue<>(): capacity 2147483647, remainingCapacity 2147483647
offer from a second thread while this thread holds the queue's lock (waited 300 ms):
  ArrayBlockingQueue, holding its only lock:               blocked (WAITING), size 1
  LinkedBlockingQueue holding 1 item, holding takeLock:    finished, size 2
  LinkedBlockingQueue, empty, holding takeLock:            blocked (WAITING), size 1
  LinkedBlockingQueue holding 1 item, holding putLock:     blocked (WAITING), size 1
  fairness: new ArrayBlockingQueue<>(4).lock fair false, new ArrayBlockingQueue<>(4, true).lock fair true
SynchronousQueue: offer with nobody waiting false; size 0; peek null; remainingCapacity 0; its transferer is a LinkedTransferQueue
  three consumers wait in turn, then three puts (20 repetitions):
  unfair (default): the first item went to the first waiting consumer 0 times, the second 0, the last 20 (of 20)
  fair:             the first item went to the first waiting consumer 20 times, the second 0, the last 0 (of 20)
```

What it shows:
- **Both models hold:** 0 disagreements in 123,890 `ArrayBlockingQueue` operations and 121,533 `LinkedBlockingQueue` operations, and each broken model disagreed in 169 to 1,992 of 4,000 runs.
- **`remove(o)` slides items back:** capacity 5, offer 1 to 5, poll twice, offer 6 and 7: the array is `[6, 7, 3, 4, 5]` with `takeIndex` 2 and `putIndex` 2 (full). `remove(4)` finds 4 at slot 3 and moves 5, 6 and 7 back one slot each, wrapping round: `[7, null, 3, 5, 6]`, `putIndex` 1, count 4; the order from the head is still 3, 5, 6, 7. Removing from the middle costs a move per later item.
- **`clear()` doesn't reset the indexes:** after it, `takeIndex` and `putIndex` are both 1, not 0; an empty queue is "takeIndex = putIndex and count = 0", wherever they point.
- **Nodes leave by pointing to themselves:** in 20,159 of 20,159 polls the old dummy's `next` pointed to itself afterwards; a node unlinked by `remove(o)` had its item cleared but kept its `next` (3,268 of 3,268), as I know it so that an iterator standing on it can still move on; after `clear()`, `head` and `last` were the same node.
- **The default `LinkedBlockingQueue` is unbounded in practice:** capacity 2,147,483,647, so producers never wait and a slow consumer turns into a full heap (Day 59).
- **Who waits for which lock:**
  - **`ArrayBlockingQueue`:** while this thread held its only lock, another thread's `offer` waited.
  - **`LinkedBlockingQueue` holding one item:** with `takeLock` held, an `offer` finished (size 2): putters and takers don't block each other. With `putLock` held, it waited.
  - **Empty `LinkedBlockingQueue`:** with `takeLock` held, the `offer` added its item (size 1) and then waited: a put that makes the queue non-empty must take `takeLock` to signal `notEmpty`, so a waiting taker wakes up. The two locks meet exactly when the queue goes from empty to non-empty (and, for takes, from full to not full).
- **Fairness:** `ArrayBlockingQueue`'s lock is unfair unless the constructor asks for `fair = true`.
- **`SynchronousQueue`:** `offer` with nobody waiting returned `false`; `size()` was 0, `peek()` `null` and `remainingCapacity()` 0, and its transferer extends `LinkedTransferQueue` in JDK 21. With three consumers waiting in turn, the unfair queue (the default) gave the first item to the **last** consumer to arrive in 20 of 20 repetitions, and the fair one to the **first** in 20 of 20: unfair matching is last-in, first-out.

## 4. Speed and memory, timed
> **In one line:** the array queue beat the linked one in every case here, and the linked one paid 24 bytes per item.
>
> **Picture:** the three bays timed on the same shift.

```java
import java.lang.management.*; import java.util.*; import java.util.concurrent.*;

public class QBench {                                                           // the three queues against each other and ArrayDeque; times change on every run
    static long med(long[] v) { long[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static long alloc() { return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes(); }
    static long sink; static final Integer[] BOX = new Integer[1024]; static { for (int i = 0; i < BOX.length; i++) BOX[i] = i + 1000; }   // pre-made items: no boxing in the timed loops
    interface Job { void run() throws Exception; }
    static double time(Job job, long ops) throws Exception { long[] t = new long[5]; for (int rep = -2; rep < 5; rep++) { long t0 = System.nanoTime(); job.run(); if (rep >= 0) t[rep] = System.nanoTime() - t0; } return med(t) / (double) ops; }
    static double oneThread(Queue<Integer> q, int n) throws Exception { return time(() -> { for (int i = 0; i < n; i++) { q.offer(BOX[i & 1023]); sink += q.poll(); } }, n); }
    static double handoff(Supplier<BlockingQueue<Integer>> mk, int producers, int consumers, int n) throws Exception {   // n items in all, split evenly
        return time(() -> { BlockingQueue<Integer> q = mk.get(); ExecutorService ex = Executors.newFixedThreadPool(producers + consumers); List<Future<?>> fs = new ArrayList<>();
            for (int p = 0; p < producers; p++) fs.add(ex.submit(() -> { for (int i = 0; i < n / producers; i++) q.put(BOX[i & 1023]); return null; }));
            for (int c = 0; c < consumers; c++) fs.add(ex.submit(() -> { long s = 0; for (int i = 0; i < n / consumers; i++) s += q.take(); return s; }));
            for (Future<?> f : fs) f.get(); ex.shutdown(); }, n);
    }
    interface Supplier<T> { T get(); }
    interface Mk { BlockingQueue<Integer> mk(int cap); }
    static double removeMiddle(Mk mk, Integer mid) {                            // only the remove calls are timed; the queues are built before each repetition
        long[] t = new long[5];
        for (int rep = -2; rep < 5; rep++) { List<BlockingQueue<Integer>> qs = new ArrayList<>(); for (int k = 0; k < 200; k++) { BlockingQueue<Integer> q = mk.mk(10_000); for (int i = 0; i < 10_000; i++) q.offer(i == 5_000 ? mid : BOX[i & 1023]); qs.add(q); }
            long t0 = System.nanoTime(); for (BlockingQueue<Integer> q : qs) if (q.remove(mid)) sink++; if (rep >= 0) t[rep] = System.nanoTime() - t0; }
        return med(t) / 200.0;
    }
    public static void main(String[] a) throws Exception {
        int n = 5_000_000;
        System.out.printf("one thread, offer then poll, %,d times: ArrayDeque %.1f ns, ArrayBlockingQueue %.1f ns, LinkedBlockingQueue %.1f ns, LinkedTransferQueue %.1f ns%n", n,
            oneThread(new ArrayDeque<>(), n), oneThread(new ArrayBlockingQueue<>(1024), n), oneThread(new LinkedBlockingQueue<>(1024), n), oneThread(new LinkedTransferQueue<>(), n));
        int h = 2_000_000;
        System.out.printf("1 producer, 1 consumer, %,d items: ArrayBlockingQueue(1024) %.1f ns an item, LinkedBlockingQueue(1024) %.1f ns, LinkedTransferQueue %.1f ns%n", h,
            handoff(() -> new ArrayBlockingQueue<>(1024), 1, 1, h), handoff(() -> new LinkedBlockingQueue<>(1024), 1, 1, h), handoff(LinkedTransferQueue::new, 1, 1, h));
        int sh = 200_000;
        System.out.printf("1 producer, 1 consumer, %,d items: SynchronousQueue %.1f ns an item (every put waits for a take)%n", sh, handoff(SynchronousQueue::new, 1, 1, sh));
        System.out.printf("4 producers, 4 consumers, %,d items: ArrayBlockingQueue(1024) %.1f ns an item, LinkedBlockingQueue(1024) %.1f ns%n", h,
            handoff(() -> new ArrayBlockingQueue<>(1024), 4, 4, h), handoff(() -> new LinkedBlockingQueue<>(1024), 4, 4, h));
        Integer mid = 5_000_000; double ar = removeMiddle(ArrayBlockingQueue::new, mid), lr = removeMiddle(LinkedBlockingQueue::new, mid);
        System.out.printf("remove(o) of the item 5,000 places from the head of 10,000 (200 fresh queues per repetition): ArrayBlockingQueue %.1f us, LinkedBlockingQueue %.1f us%n", ar / 1e3, lr / 1e3);
        long b0 = alloc(); ArrayBlockingQueue<Integer> big = new ArrayBlockingQueue<>(100_000); long b1 = alloc(); LinkedBlockingQueue<Integer> lbig = new LinkedBlockingQueue<>(100_000); long b2 = alloc();
        System.out.printf("allocated by the constructors with capacity 100,000: ArrayBlockingQueue %,d bytes, LinkedBlockingQueue %,d bytes%n", b1 - b0, b2 - b1);
        long c0 = alloc(); for (int i = 0; i < 100_000; i++) big.offer(BOX[i & 1023]); long c1 = alloc(); for (int i = 0; i < 100_000; i++) lbig.offer(BOX[i & 1023]); long c2 = alloc();
        System.out.printf("allocated by 100,000 offers of pre-made items: ArrayBlockingQueue %,d bytes, LinkedBlockingQueue %,d bytes%n", c1 - c0, c2 - c1);
        long d0 = alloc(); long d1 = alloc(); System.out.printf("an empty measurement (two calls in a row) allocated %,d bytes%n", d1 - d0);
        sink += big.size() + lbig.size(); if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
one thread, offer then poll, 5,000,000 times: ArrayDeque 2.9 ns, ArrayBlockingQueue 36.5 ns, LinkedBlockingQueue 65.7 ns, LinkedTransferQueue 39.4 ns
1 producer, 1 consumer, 2,000,000 items: ArrayBlockingQueue(1024) 195.5 ns an item, LinkedBlockingQueue(1024) 386.9 ns, LinkedTransferQueue 191.4 ns
1 producer, 1 consumer, 200,000 items: SynchronousQueue 250.2 ns an item (every put waits for a take)
4 producers, 4 consumers, 2,000,000 items: ArrayBlockingQueue(1024) 76.2 ns an item, LinkedBlockingQueue(1024) 194.5 ns
remove(o) of the item 5,000 places from the head of 10,000 (200 fresh queues per repetition): ArrayBlockingQueue 14.1 us, LinkedBlockingQueue 26.2 us
allocated by the constructors with capacity 100,000: ArrayBlockingQueue 400,952 bytes, LinkedBlockingQueue 1,024 bytes
allocated by 100,000 offers of pre-made items: ArrayBlockingQueue 792 bytes, LinkedBlockingQueue 2,400,792 bytes
an empty measurement (two calls in a row) allocated 792 bytes
```

- **One thread, offer then poll:** `ArrayDeque` 2.8–3.1 ns, `ArrayBlockingQueue` 31.3–36.5 ns, `LinkedBlockingQueue` 55.0–65.7 ns, `LinkedTransferQueue` 35.3–41.0 ns. Even without contention, the blocking queues pay for their lock (or CAS) on every call; a queue used by one thread should be an `ArrayDeque`.
- **One producer, one consumer, capacity 1,024:** `ArrayBlockingQueue` 118.5–199.1 ns an item, `LinkedBlockingQueue` 149.8–386.9 ns, `LinkedTransferQueue` 168.0–191.4 ns. The two locks of `LinkedBlockingQueue` didn't make it faster here in any run. I didn't measure why. My guess: the consumer keeps up, so the queue is often empty, and every put that finds it empty takes `takeLock` too (section 3); and every put allocates a node.
- **`SynchronousQueue`:** 250.2–983.9 ns an item; every put waits for a take, so producer and consumer run in lock-step. This line varied the most across runs (one run was more than three times the others); I didn't measure why.
- **Four producers, four consumers:** `ArrayBlockingQueue` 72.1–79.9 ns an item, `LinkedBlockingQueue` 141.0–207.9 ns. These are one machine's numbers for tiny items; with real work per item, the queue's cost usually disappears into it.
- **`remove(o)` of the item 5,000 places from the head of 10,000:** `ArrayBlockingQueue` 11.8–18.5 us (a scan of 5,000 slots, then 4,999 moves), `LinkedBlockingQueue` 25.7–27.0 us (a scan of 5,000 nodes with both locks held, then one unlink). Both are O(n); don't use either as a set.
- **Memory, counted by hand** (the empty measurement allocated 792 bytes, subtracted here):
  - **The constructors:** `new ArrayBlockingQueue<>(100_000)` allocated 400,160 bytes: the array is 16 + 100,000 × 4 = 400,016 bytes (4-byte compressed references), and my count of the other 144 is 48 for the queue object, 16 for its `ReentrantLock`, 32 for the lock's `Sync` and 24 for each condition. `new LinkedBlockingQueue<>(100_000)` allocated 232 bytes, nothing per unit of capacity: by my count 48 for the queue object, 16 for the `AtomicInteger`, 2 × 48 for the two locks with their `Sync`s, 2 × 24 for the conditions, and 24 for the dummy node.
  - **100,000 offers:** `ArrayBlockingQueue` 0 bytes; `LinkedBlockingQueue` 2,400,000 bytes, exactly 24 bytes a node (a 12-byte header, two 4-byte references, padded to 8). A bounded array queue costs its capacity up front; a linked one costs 24 bytes per item while it is in the queue, and garbage after.

## 5. Patterns in production practice
> **In one line:** bound every queue, pick the array queue by default, and use a hand-off when there should be no buffer at all.
>
> **Picture:** the loading-bay rules on the warehouse wall.

- **Bound it:** `new LinkedBlockingQueue<>()` has room for 2,147,483,647 items; a stuck consumer fills the heap long before. Give every queue a capacity and decide what happens when it is full (block, drop, reject: Day 59).
- **`ArrayBlockingQueue` by default** for a bounded queue: no allocation per item, and faster than `LinkedBlockingQueue` in every case here. Consider `LinkedBlockingQueue` when the capacity is large and usually far from full (it doesn't preallocate), or when putters and takers are both busy and the queue is rarely empty or full.
- **Thread pools:** as I know it, `Executors.newFixedThreadPool` uses an unbounded `LinkedBlockingQueue`, and `newCachedThreadPool` a `SynchronousQueue`: no queueing, so each task either finds an idle thread or starts a new one. For a `ThreadPoolExecutor` you build yourself, a bounded `ArrayBlockingQueue` plus a rejection policy is the usual safe choice.
- **Batching:** `drainTo(list, max)` takes up to max items under one lock acquisition, which is cheaper than many `poll` calls.
- **Shutdown:** a consumer blocked in `take()` needs an interrupt or a "poison pill" item to stop (Day 60).
- **Not for lookups:** `remove(o)` and `contains(o)` scan.
- **Fairness costs throughput;** use it only when a waiting thread must not starve.

## 6. Java built-ins used today, explained
> **In one line:** a lock with two conditions, an atomic counter, and reflection into another module.
>
> **Picture:** the tools in the inspector's bag.

- **`ReentrantLock` and `Condition`:** `ArrayBlockingQueue.put` is, as I know it, `lock.lockInterruptibly(); while (count == items.length) notFull.await(); enqueue(e);` and `enqueue` ends with `notEmpty.signal()`; `take` mirrors it. The `while` (not `if`) re-checks after waking, because another thread may have taken the slot first.
- **`AtomicInteger count` in `LinkedBlockingQueue`:** each side changes it with `getAndIncrement` or `getAndDecrement` and reads the old value to know whether it made the queue non-empty (then signal the takers, under `takeLock`) or non-full (then signal the putters, under `putLock`). As I know it, a put that leaves room also signals the next waiting putter itself, so wake-ups cascade within one side without crossing locks.
- **`Thread.getState()`:** `WAITING` once a thread has parked in `await()` or `take()`; the experiments wait for it instead of sleeping and hoping.
- **`Field.setAccessible(true)`:** needs `--add-opens java.base/java.util.concurrent=ALL-UNNAMED`, because `java.base` doesn't open that package to other modules.
- **`ManagementFactory.getThreadMXBean()` as `com.sun.management.ThreadMXBean`:** `getCurrentThreadAllocatedBytes()` counts what the current thread allocated (Day 81).
- **`ExecutorService` and `Future.get()`** in `QBench`: run producers and consumers and wait for them; `get()` rethrows a worker's exception.

## 7. Common mistakes
> **In one line:** most of these showed up in today's runs or follow from them.
>
> **Picture:** the warehouse's incident board.

1. **`new LinkedBlockingQueue<>()` without a capacity:** 2,147,483,647 slots; memory is the real bound.
2. **Assuming two locks are always faster:** `LinkedBlockingQueue` was slower than `ArrayBlockingQueue` in every timed run here, with one or with four threads on each side.
3. **Using `offer` on a `SynchronousQueue` and ignoring `false`:** with nobody waiting, the item is simply not taken.
4. **Expecting `size()` or `peek()` on a `SynchronousQueue` to show anything:** 0 and `null`, always.
5. **Calling `remove(o)` or `contains(o)` in a hot path:** O(n) scans (11.8–18.5 us and 25.7–27.0 us for an item halfway along 10,000).
6. **Expecting FIFO hand-offs from the default `SynchronousQueue`:** the unfair one served the last waiting consumer first, 20 times of 20.
7. **`if` instead of `while` around `await()`** in your own queue: a woken thread can find the condition false again.
8. **Using a blocking queue inside one thread:** 31.3–36.5 ns against 2.8–3.1 ns for `ArrayDeque`.
9. **Forgetting that `ArrayBlockingQueue(1_000_000)` allocates its array at once:** about 4 MB per queue, used or not.

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the warehouse manager's form.

- [ ] Every queue has a capacity, and the full case has a policy.
- [ ] `ArrayBlockingQueue` unless there is a measured reason for another.
- [ ] `put`/`take` where waiting is right; `offer`/`poll` with a timeout where it isn't.
- [ ] Consumers can be stopped: interrupt or poison pill.
- [ ] `drainTo` for batches.
- [ ] No `remove(o)` or `contains(o)` on hot paths.
- [ ] `SynchronousQueue` only for direct hand-off, and its `offer` result checked.
- [ ] Fairness chosen on purpose.
- [ ] Memory: capacity × 4 bytes up front (array), or 24 bytes per queued item (linked), plus the items.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the warehouse FAQ.

1. **How is `ArrayBlockingQueue` implemented?** A circular `Object[]` with `takeIndex`, `putIndex` and `count`, one `ReentrantLock`, and two conditions, `notEmpty` and `notFull`.
2. **And `LinkedBlockingQueue`?** A linked chain with a dummy head, `putLock` for the tail, `takeLock` for the head, and an `AtomicInteger` count; a put and a take can run at the same time.
3. **When do its two locks meet?** When a put makes the queue non-empty (it takes `takeLock` to signal takers) or a take makes it non-full; shown in section 3 by an `offer` that waited on an empty queue.
4. **Which is faster?** Measure; here `ArrayBlockingQueue` beat `LinkedBlockingQueue` in every case, and it allocates nothing per item.
5. **What is a `SynchronousQueue`?** A queue of capacity 0: each `put` waits for a `take`. It is what a cached thread pool uses, as I know it, so that a task either goes to an idle thread or starts a new one.
6. **What does `remove(o)` cost in `ArrayBlockingQueue`?** A scan and a slide of every later item back by one slot.
7. **Why does a polled node point to itself?** So an old reference to it can't keep the rest of the chain alive, and so iterators can tell it has left (as I know it).
8. **What does fairness change?** The order in which waiting threads are served; it costs throughput.
9. **Is the default `LinkedBlockingQueue` bounded?** At 2,147,483,647, which in practice means no.
10. **How do you stop a consumer blocked in `take()`?** Interrupt it, or send a poison-pill item it recognises.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the warehouse's incident log.

1. **"The service ran out of heap during a downstream outage."** An unbounded `LinkedBlockingQueue` (often inside `newFixedThreadPool`); bound it and reject or shed load.
2. **"Tasks are rejected although the pool has a large queue configured."** It may be a `SynchronousQueue` (a cached pool or a custom one): no queueing at all.
3. **"Our producer occasionally stalls for the consumer's lock."** A `LinkedBlockingQueue` going from empty to non-empty takes `takeLock`; under heavy take contention that wait is real.
4. **"Some workers never get work from our hand-off queue."** The default `SynchronousQueue` serves the most recent waiter first; use `fair = true` if every worker must get a turn.
5. **"Throughput dropped after we switched to a fair queue."** Fairness hands the lock over in order instead of letting the running thread keep it.
6. **"A cancel feature made the queue slow."** `remove(o)` on a long queue; mark items cancelled and skip them when taken instead.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 82 practice problems](day-82-practice-problems.md): 12 Java problems on the circular array's indexes, `remove(o)` sliding items back, `drainTo`, `clear` and the indexes, a linked queue with a dummy head, which operations cross `LinkedBlockingQueue`'s locks, the signals a sequence of calls sends, a bounded buffer with conditions, a hand-off schedule for fair and unfair `SynchronousQueue`s, a producer and consumer timeline, memory by hand, and choosing a queue.
- **Quick revision:**
  - `ArrayBlockingQueue`: circular array, `takeIndex`/`putIndex`/`count`, one lock, `notEmpty`/`notFull`; preallocated; `remove(o)` slides.
  - `LinkedBlockingQueue`: dummy head, `putLock`/`takeLock`, atomic count; 24 bytes a node; default capacity `Integer.MAX_VALUE`.
  - The locks meet at empty → non-empty and full → not full.
  - `SynchronousQueue`: capacity 0, hand-off; unfair is LIFO, fair FIFO; `offer` fails with nobody waiting.
  - Bound every queue; `ArrayDeque` within one thread.
