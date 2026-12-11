# Backend Day 97: How PriorityBlockingQueue and DelayQueue Work Inside (a **binary heap in an array** behind **one lock**: `offer` sifts the new element up, `poll` moves the last element to the root and sifts it down, the array grows by about 2× while small and 1.5× later, the iterator walks a **copy of the array** (so not in priority order), and `remove(Object)` is an O(n) scan; `DelayQueue` wraps a `PriorityQueue` ordered by due time and hands out only expired elements, with a **leader thread** that alone sleeps until the head is due while the others wait without a timeout; my copies matched the real classes on 2,000 random sequences, including the whole heap array after every step)

**Goal:**
- Know the shape: an `Object[]` heap (the parent of slot k is slot (k − 1) / 2), a `size`, one `ReentrantLock` and one `notEmpty` condition; unbounded, so `put` never blocks; null is refused.
- Know the operations: sift up on `offer`, take the root and sift the last element down on `poll`, and `removeAt(i)`, which sifts the moved element down **and, if it didn't move, up**.
- Know growth (11 → 24 → 50 → 102 → 153 → …) and why the real class allocates the new array **after releasing the lock**.
- Know what the iterator, `toString` and `toArray` show (array order), and that the iterator's `remove` removes **that object** (identity) while `remove(o)` removes the first **equal** one.
- Know `DelayQueue`: `poll` returns null until the head is due, `peek` shows the head anyway, `drainTo` takes only expired elements, `size` counts all; and the leader–follower pattern in `take`.
- Know the cost picture: O(log n) offer and poll, O(n) `remove(Object)`, one lock for producers and consumers, and why `ScheduledThreadPoolExecutor` keeps a heap index in each task.
- Ready for: "How does PriorityBlockingQueue work?", "Why doesn't iterating it give sorted order?", "Is it bounded?", "How does DelayQueue know when to wake up?", "What is the leader in DelayQueue?", "Why is cancelling a scheduled task cheap but removing from a PriorityBlockingQueue slow?", "PriorityBlockingQueue vs ArrayBlockingQueue throughput?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED PqLab.java` on JDK 21 (about 1 s; the flag lets the lab read the real queue's private `queue` array and `DelayQueue`'s `leader` field). The timed part: `javac PqLab.java PqTimed.java && java PqTimed` (about 6 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box where the JVM saw 8 CPUs that other programs may share. The JDK source wasn't on the box: I read `PriorityBlockingQueue`'s fields and `tryGrow` and `drainTo`, and `DelayQueue`'s fields, `offer` and `take`, from the bytecode with `javap -c -p`; the sift and `removeAt` code in my copy is the textbook heap code as I know it from the JDK, and the layout check below is what confirms it matches. Other versions may differ.
- `PqLab` printed the same output on 6 runs (md5 `369cf194`), and the pasted output is a 7th. Its one multi-threaded part waits until the three threads are parked and prints only their states.
- **The model checks (part 3)** use the **real classes as the reference**:
  - **1,000 `PriorityBlockingQueue` sequences** (seeds 97,000–97,999) of 20–139 operations: offer a task with priority 0–11 (50%), poll, `remove(o)` with an equal task, `drainTo` with a limit of 0–3, iterate and remove one element through the iterator, and peek (10% each). After **every** operation the answer and the **whole array** (capacity, every slot, nulls) must match.
  - **1,000 `DelayQueue` sequences** with a **fake clock** (each job's `getDelay` reads a static `NOW`): offer a job due between 3 ticks ago and 16 ahead, advance the clock 0–5 ticks, poll, peek, size, `drainTo` with a limit of 1–4. The answers must match.
  - The tasks compare and are **equal by priority only**, so two different tasks can be equal; that's what separates `remove(o)` from the iterator's `remove`.
  - 0 of 2,000 differed, and **12 planted bugs** (8 in the heap, 4 in the delay rules) were all caught.
- Two facts in section 5 and 8 were checked with a small throwaway program (not part of the lesson's code): `remainingCapacity()` printed 2147483647, and a `ThreadPoolExecutor` on a `PriorityBlockingQueue` threw `ClassCastException: class java.util.concurrent.FutureTask cannot be cast to class java.lang.Comparable` when a second task was `submit`ted while the first was running.
- `PqTimed`'s numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **What I changed after a run:** I deleted one leftover line in the leader demo that set the fake clock to a meaningless value before it was reset (it changed nothing printed). The md5 above is from after that. Nothing else changed.
- **What the runs showed:**
  - **Layout:** offering 5, 1, 4, 2, 3 gives the array `[1 2 4 5 3]`; the iterator and `toString` show that order, `poll` gives 1 2 3 4 5.
  - **Growth:** 11 → 24 → 50 → 102 → 153 → 229 → 343 → 514 → 771 → 1,156 while adding 1,000.
  - **Leader:** 3 threads blocked in `take()` on a job far in the future: 1 in a timed wait (the leader), 2 in plain waits.
  - **Waking up (2,000 jobs over 1 s, 16 threads):** my copy with a leader woke 1.77–1.80 times per job delivered; without a leader (everyone sleeps until the head is due) 13.01–13.17. Lateness at the 99th percentile: real `DelayQueue` 0.25–0.50 ms, my leader copy 0.26–0.47 ms, no leader 0.07–0.08 ms.
  - **Removal of 10,000 of 100,000:** `PriorityBlockingQueue.remove(Object)` 384–423 ms; cancelling scheduled tasks with `removeOnCancel` 0.9–1.6 ms (the queue really shrank to 90,000).
  - **4 producers, 4 consumers:** `PriorityBlockingQueue` 2.89–3.20, `LinkedBlockingQueue` 9.5–13.7, `ArrayBlockingQueue` 19.4–22.7 million items a second.
- It builds on backend Day 77 (`PriorityQueue`'s heap), Day 82 (`ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`), Day 61 (timers, `ScheduledThreadPoolExecutor`, `removeOnCancel` memory) and Day 85 (`ReentrantLock` and conditions on AQS).

---

## 1. Simple explanation
> **In one line:** `PriorityBlockingQueue` is `PriorityQueue` with one lock around it and a condition so `take` can wait; `DelayQueue` is a `PriorityQueue` sorted by due time where `take` waits until the earliest element is due, and only one waiting thread sets an alarm.
>
> **Picture:** a hospital triage board. Patients are pinned in a tree so the most urgent is always on top; one clerk at a time may change the board (the lock). For `DelayQueue`, think of appointment cards: the earliest appointment is on top; one nurse (the leader) sets an alarm for it, the others sit in the staff room until called.

- **Heap:** a complete binary tree stored in an array; every parent is ≤ its children, so the smallest is at index 0. Parent of k: (k − 1) / 2; children: 2k + 1 and 2k + 2.
- **One lock:** every operation, reads included, takes the same `ReentrantLock`; `take` waits on `notEmpty` when empty.
- **Unbounded:** `put` and `offer` never block; the array grows until memory runs out.
- **Delay:** an element of a `DelayQueue` implements `Delayed` (`getDelay(unit)` and `compareTo`); it's **expired** when `getDelay` ≤ 0.

## 2. Key definitions
> **In one line:** sift up, sift down, removeAt, growth, snapshot iterator, identity removal, expired, leader, follower, heap index.
>
> **Picture:** the board's rules, one per card.

- **Sift up:** put the new element at the end; while it's smaller than its parent, move the parent down. It stops at an **equal** parent, so equal elements keep their insertion side (the lab's bug SIFTUPGT changes this and the array differs).
- **Sift down:** put an element at index k; while it's larger than its **smaller** child, move that child up.
- **`removeAt(i)`:** move the last element into slot i, sift it down, and if it didn't move, sift it up: the last element may be smaller than the removed one's parent.
- **Growth (`tryGrow`):** new capacity = old + (old < 64 ? old + 2 : old / 2). The real class **releases the lock**, allocates under a spin flag (`allocationSpinLock`, set by CAS), then re-takes the lock and copies; consumers can keep polling during the allocation.
- **Snapshot iterator:** `iterator()` copies the array; it never throws `ConcurrentModificationException` and shows the heap order, not the priority order. Its `remove()` removes the exact object it returned (`removeEq`, identity).
- **Leader:** in `DelayQueue.take`, the one thread that does `awaitNanos(delay)` for the head. **Followers** do a plain `await()`. When the leader takes an element (or a new earliest element arrives, which clears the leader), the next follower is signalled.
- **Heap index:** `ScheduledThreadPoolExecutor`'s tasks store their own position in the heap (`heapIndex`), so cancelling one doesn't need a scan.

## 3. The program: the real queues' insides, then my copies checked against them
> **In one line:** part 1 prints the real heap array after each offer; part 2 drives a real `DelayQueue` with a fake clock and shows the leader; part 3 compares my copies with the real classes and plants 12 bugs.
>
> **Picture:** photographs of the board after each change, then a second board kept by hand and compared after every move.

```java
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class PqLab {                                                            // Backend Day 97: PriorityBlockingQueue and DelayQueue inside, checked against the real classes
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return !BUGS.isEmpty() && BUGS.contains(b); }

    // an element ordered by priority only; equals compares priority only too, so two tasks can be equal but not the same object
    static final class Task implements Comparable<Task> {
        final int prio, id; Task(int p, int i) { prio = p; id = i; }
        public int compareTo(Task o) { return Integer.compare(prio, o.prio); }
        public boolean equals(Object o) { return o instanceof Task t && t.prio == prio; }
        public int hashCode() { return prio; }
        public String toString() { return prio + "#" + id; }
    }

    // ---------- my copy of PriorityBlockingQueue (same array, same growth, same sifts) ----------
    static final class MyPbq {
        Object[] queue = new Object[11]; int size; final ReentrantLock lock = new ReentrantLock(); final Condition notEmpty = lock.newCondition();
        boolean offer(Task e) {
            Objects.requireNonNull(e); lock.lock();
            try {
                while (size >= queue.length) grow();
                siftUp(size, e); size++; notEmpty.signal(); return true;
            } finally { lock.unlock(); }
        }
        void grow() {                                                          // the real one drops the lock and allocates under a spin flag; same sizes
            int old = queue.length;
            int newCap = bug("GROWDOUBLE") ? old * 2 : old + (old < 64 ? old + 2 : old >> 1);
            queue = Arrays.copyOf(queue, newCap);
        }
        void siftUp(int k, Task x) {
            while (k > 0) { int parent = (k - 1) >>> 1; Task e = (Task) queue[parent]; if (bug("SIFTUPGT") ? x.compareTo(e) > 0 : x.compareTo(e) >= 0) break; queue[k] = e; k = parent; }
            queue[k] = x;
        }
        void siftDown(int k, Task x, int n) {
            int half = n >>> 1;
            while (k < half) {
                int child = 2 * k + 1; Task c = (Task) queue[child]; int right = child + 1;
                if (right < n && (bug("LARGERCHILD") ? c.compareTo((Task) queue[right]) < 0 : c.compareTo((Task) queue[right]) > 0)) c = (Task) queue[child = right];
                if (x.compareTo(c) <= 0) break;
                queue[k] = c; k = child;
            }
            queue[k] = x;
        }
        Task dequeue() {
            if (size == 0) return null;
            Task result = (Task) queue[0]; int n = --size; Task x = (Task) queue[n];
            if (!bug("STALESLOT")) queue[n] = null;
            if (n > 0) siftDown(0, x, n);
            return result;
        }
        Task poll() { lock.lock(); try { return dequeue(); } finally { lock.unlock(); } }
        Task peek() { lock.lock(); try { return (Task) queue[0]; } finally { lock.unlock(); } }
        void removeAt(int i) {
            int s = size - 1;
            if (s == i) queue[i] = null;
            else { Task moved = (Task) queue[s]; queue[s] = null; siftDown(i, moved, s); if (!bug("REMOVEATNOUP") && queue[i] == moved) siftUp(i, moved); }   // the moved element may need to go up instead
            size = s;
        }
        boolean remove(Object o) { lock.lock(); try { for (int i = 0; i < size; i++) if (o.equals(queue[i])) { removeAt(i); return true; } return false; } finally { lock.unlock(); } }
        boolean removeEq(Object o) {                                           // what the iterator's remove() calls: by identity
            lock.lock(); try { for (int i = 0; i < size; i++) if (bug("ITEREQUALS") ? o.equals(queue[i]) : o == queue[i]) { removeAt(i); return true; } return false; } finally { lock.unlock(); }
        }
        int drainTo(List<Task> c, int max) {
            lock.lock(); try { int n = bug("DRAINALL") ? size : Math.min(size, max); for (int i = 0; i < n; i++) { c.add((Task) queue[0]); dequeue(); } return n; } finally { lock.unlock(); }
        }
        Object[] snapshot() { lock.lock(); try { return bug("ITERSORTED") ? sortedCopy() : Arrays.copyOf(queue, size); } finally { lock.unlock(); } }   // the iterator walks a copy of the array
        Object[] sortedCopy() { Object[] a = Arrays.copyOf(queue, size); Arrays.sort(a); return a; }
    }

    // ---------- the real class's array, read by reflection ----------
    static Field PQ_QUEUE;
    static Object[] realArray(PriorityBlockingQueue<Task> q) { try { return (Object[]) PQ_QUEUE.get(q); } catch (IllegalAccessException e) { throw new RuntimeException(e); } }
    static String layout(Object[] a) { StringBuilder sb = new StringBuilder("cap " + a.length + " ["); int last = a.length - 1; while (last >= 0 && a[last] == null) last--; for (int i = 0; i <= last; i++) sb.append(i > 0 ? " " : "").append(a[i] == null ? "·" : a[i]); return sb.append("]").toString(); }

    // one random operation sequence on both queues; returns a description of the first difference, or null
    static String comparePbq(long seed) {
        Random r = new Random(seed); PriorityBlockingQueue<Task> real = new PriorityBlockingQueue<>(); MyPbq mine = new MyPbq(); int ids = 0;
        int ops = 20 + r.nextInt(120);
        for (int i = 0; i < ops; i++) {
            int op = r.nextInt(10); String a, b;
            if (op < 5) { Task t = new Task(r.nextInt(12), ids++); a = "" + real.offer(t); b = "" + mine.offer(t); }
            else if (op == 5) { a = "" + real.poll(); b = "" + mine.poll(); }
            else if (op == 6) { Task t = new Task(r.nextInt(12), -1); a = "" + real.remove(t); b = "" + mine.remove(t); }
            else if (op == 7) { int max = r.nextInt(4); List<Task> x = new ArrayList<>(), y = new ArrayList<>(); a = real.drainTo(x, max) + "" + x; b = mine.drainTo(y, max) + "" + y; }
            else if (op == 8) {                                               // iterate, and remove the j-th element seen through the iterator
                Iterator<Task> it = real.iterator(); Object[] snap = mine.snapshot(); int j = snap.length == 0 ? -1 : r.nextInt(snap.length);
                StringBuilder sa = new StringBuilder(), sb = new StringBuilder(); int c = 0;
                while (it.hasNext()) { Task t = it.next(); sa.append(t).append(' '); if (c++ == j) it.remove(); }
                for (int c2 = 0; c2 < snap.length; c2++) { sb.append(snap[c2]).append(' '); }
                if (j >= 0) mine.removeEq(snap[j]);
                a = sa.toString(); b = sb.toString();
            }
            else { a = "" + real.peek(); b = "" + mine.peek(); }
            if (!a.equals(b)) return "op " + i + ": real " + a + " | mine " + b;
            String la = layout(realArray(real)), lb = layout(mine.queue);
            if (!la.equals(lb) || real.size() != mine.size) return "op " + i + ": real " + la + " | mine " + lb;
        }
        return null;
    }

    // ---------- DelayQueue with a fake clock ----------
    static long NOW;                                                            // the fake clock, in nanoseconds
    static final class Job implements Delayed {
        final long due; final int id; Job(long d, int i) { due = d; id = i; }
        public long getDelay(TimeUnit u) { return u.convert(due - NOW, TimeUnit.NANOSECONDS); }
        public int compareTo(Delayed o) { return Long.compare(due, ((Job) o).due); }
        public String toString() { return "j" + id + "@" + due; }
    }
    static final class MyDelayQueue {                                          // the real design: a PriorityQueue, one lock, one condition and a leader
        final PriorityQueue<Job> q = new PriorityQueue<>(); final ReentrantLock lock = new ReentrantLock(); final Condition available = lock.newCondition(); Thread leader;
        boolean offer(Job e) { lock.lock(); try { q.offer(e); if (q.peek() == e) { leader = null; available.signal(); } return true; } finally { lock.unlock(); } }
        Job peek() { lock.lock(); try { Job f = q.peek(); return bug("PEEKEXPIRED") && f != null && f.getDelay(TimeUnit.NANOSECONDS) > 0 ? null : f; } finally { lock.unlock(); } }
        Job poll() { lock.lock(); try { Job f = q.peek(); return f == null || (!bug("POLLNODELAY") && f.getDelay(TimeUnit.NANOSECONDS) > 0) ? null : q.poll(); } finally { lock.unlock(); } }
        int size() { lock.lock(); try { if (bug("SIZEEXPIRED")) { int c = 0; for (Job j : q) if (j.getDelay(TimeUnit.NANOSECONDS) <= 0) c++; return c; } return q.size(); } finally { lock.unlock(); } }
        int drainTo(List<Job> c, int max) {
            lock.lock(); try { int n = 0; for (Job f; n < max && (f = q.peek()) != null && (bug("DRAINUNEXPIRED") || f.getDelay(TimeUnit.NANOSECONDS) <= 0); n++) c.add(q.poll()); return n; } finally { lock.unlock(); }
        }
        Job take() throws InterruptedException {
            lock.lockInterruptibly();
            try {
                for (;;) {
                    Job first = q.peek();
                    if (first == null) available.await();
                    else {
                        long delay = first.getDelay(TimeUnit.NANOSECONDS);
                        if (delay <= 0L) return q.poll();
                        first = null;                                            // don't keep a reference while waiting
                        if (leader != null) available.await();                  // someone else is already waiting for the head
                        else {
                            Thread me = Thread.currentThread(); leader = me;
                            try { available.awaitNanos(delay); } finally { if (leader == me) leader = null; }
                        }
                    }
                }
            } finally { if (leader == null && q.peek() != null) available.signal(); lock.unlock(); }   // hand over to the next waiter
        }
    }
    static String compareDelay(long seed) {
        Random r = new Random(seed); DelayQueue<Job> real = new DelayQueue<>(); MyDelayQueue mine = new MyDelayQueue(); NOW = 0; int ids = 0;
        int ops = 20 + r.nextInt(100);
        for (int i = 0; i < ops; i++) {
            int op = r.nextInt(8); String a, b;
            if (op < 3) { Job j = new Job(NOW + r.nextInt(20) - 3, ids++); a = "" + real.offer(j); b = "" + mine.offer(j); }
            else if (op == 3) { NOW += r.nextInt(6); a = b = ""; }
            else if (op == 4) { a = "" + real.poll(); b = "" + mine.poll(); }
            else if (op == 5) { a = "" + real.peek(); b = "" + mine.peek(); }
            else if (op == 6) { a = "" + real.size(); b = "" + mine.size(); }
            else { int max = 1 + r.nextInt(4); List<Job> x = new ArrayList<>(), y = new ArrayList<>(); a = real.drainTo(x, max) + "" + x; b = mine.drainTo(y, max) + "" + y; }
            if (!a.equals(b)) return "op " + i + ": real " + a + " | mine " + b;
        }
        return null;
    }
    static int randomFailures() { int f = 0; for (int s = 0; s < 1000; s++) { if (comparePbq(97_000 + s) != null) f++; if (compareDelay(97_000 + s) != null) f++; } return f; }

    public static void main(String[] args) throws Exception {
        PQ_QUEUE = PriorityBlockingQueue.class.getDeclaredField("queue"); PQ_QUEUE.setAccessible(true);
        System.out.println("== 1. Inside a real PriorityBlockingQueue (its array read by reflection) ==");
        PriorityBlockingQueue<Task> q = new PriorityBlockingQueue<>(); MyPbq m = new MyPbq(); int id = 0;
        for (int p : new int[]{5, 1, 4, 2, 3}) { Task t = new Task(p, id++); q.offer(t); m.offer(t); System.out.printf("  offer(%-4s) -> %s%n", t, layout(realArray(q))); }
        StringBuilder it = new StringBuilder(); for (Task t : q) it.append(t).append(' ');
        System.out.println("  iterator order: " + it.toString().trim() + "   (array order, not priority order)");
        System.out.println("  toString:       " + q);
        StringBuilder po = new StringBuilder(); while (!q.isEmpty()) po.append(q.poll()).append(' ');
        System.out.println("  poll order:     " + po.toString().trim());
        Task a1 = new Task(7, 100), a2 = new Task(7, 101); q.offer(a1); q.offer(a2);
        Iterator<Task> itr = q.iterator(); itr.next(); itr.next(); itr.remove();
        System.out.println("  two equal tasks 7#100, 7#101; iterator removes the second one seen: left " + q + " (by identity); remove(new 7) removes " + (q.remove(new Task(7, -1)) ? "the remaining one" : "nothing"));
        StringBuilder caps = new StringBuilder(); int lastCap = 11; caps.append(11);
        for (int i = 0; i < 1000; i++) { q.offer(new Task(i, i)); int c = realArray(q).length; if (c != lastCap) { caps.append(" -> ").append(c); lastCap = c; } }
        System.out.println("  capacity while adding 1,000: " + caps);
        StringBuilder mc = new StringBuilder(); MyPbq g = new MyPbq(); lastCap = 11; mc.append(11);
        for (int i = 0; i < 1000; i++) { g.offer(new Task(i, i)); int c = g.queue.length; if (c != lastCap) { mc.append(" -> ").append(c); lastCap = c; } }
        System.out.println("  my copy grows the same way: " + caps.toString().equals(mc.toString()));

        System.out.println("\n== 2. DelayQueue with a fake clock ==");
        DelayQueue<Job> dq = new DelayQueue<>(); NOW = 0;
        dq.offer(new Job(30, 1)); dq.offer(new Job(10, 2)); dq.offer(new Job(20, 3));
        System.out.println("  t=0:  size " + dq.size() + ", peek " + dq.peek() + ", poll " + dq.poll() + "   (peek shows the head even before it is due)");
        NOW = 20; List<Job> out = new ArrayList<>(); int n = dq.drainTo(out);
        System.out.println("  t=20: drainTo took " + n + " " + out + ", left " + dq.size() + " (only expired ones are drained)");
        NOW = 29; System.out.println("  t=29: poll " + dq.poll() + "; t=30: poll " + ((NOW = 30) == 30 ? dq.poll() : null));
        Field lf = DelayQueue.class.getDeclaredField("leader"); lf.setAccessible(true);
        DelayQueue<Job> live = new DelayQueue<>();
        Thread[] waiters = new Thread[3];
        for (int i = 0; i < 3; i++) { waiters[i] = new Thread(() -> { try { live.take(); } catch (InterruptedException e) { } }); waiters[i].setDaemon(true); }
        NOW = 0; live.offer(new Job(Long.MAX_VALUE / 4, 9));                     // one job far in the future
        for (Thread w : waiters) w.start();
        long until = System.nanoTime() + 2_000_000_000L; while (System.nanoTime() < until) { int timed = 0, plain = 0; for (Thread w : waiters) { if (w.getState() == Thread.State.TIMED_WAITING) timed++; if (w.getState() == Thread.State.WAITING) plain++; } if (timed == 1 && plain == 2) break; Thread.sleep(5); }
        int timed = 0, plain = 0; for (Thread w : waiters) { if (w.getState() == Thread.State.TIMED_WAITING) timed++; if (w.getState() == Thread.State.WAITING) plain++; }
        System.out.println("  3 threads in take() on a job far in the future: " + timed + " timed wait (the leader), " + plain + " plain waits; leader is one of them: " + Arrays.asList(waiters).contains(lf.get(live)));
        for (Thread w : waiters) w.interrupt();

        System.out.println("\n== 3. My copies against the real classes ==");
        System.out.println("  real design: " + randomFailures() + " of 2,000 random sequences differ (1,000 PriorityBlockingQueue: answers and the whole array after every step; 1,000 DelayQueue: answers)");
        String[] bugs = {"SIFTUPGT", "LARGERCHILD", "GROWDOUBLE", "STALESLOT", "REMOVEATNOUP", "ITEREQUALS", "DRAINALL", "ITERSORTED", "POLLNODELAY", "PEEKEXPIRED", "SIZEEXPIRED", "DRAINUNEXPIRED"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); int f = randomFailures(); BUGS.clear(); if (f > 0) caught++; System.out.printf("  planted bug %-15s %,5d of 2,000 sequences differ%n", b, f); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. Inside a real PriorityBlockingQueue (its array read by reflection) ==
  offer(5#0 ) -> cap 11 [5#0]
  offer(1#1 ) -> cap 11 [1#1 5#0]
  offer(4#2 ) -> cap 11 [1#1 5#0 4#2]
  offer(2#3 ) -> cap 11 [1#1 2#3 4#2 5#0]
  offer(3#4 ) -> cap 11 [1#1 2#3 4#2 5#0 3#4]
  iterator order: 1#1 2#3 4#2 5#0 3#4   (array order, not priority order)
  toString:       [1#1, 2#3, 4#2, 5#0, 3#4]
  poll order:     1#1 2#3 3#4 4#2 5#0
  two equal tasks 7#100, 7#101; iterator removes the second one seen: left [7#100] (by identity); remove(new 7) removes the remaining one
  capacity while adding 1,000: 11 -> 24 -> 50 -> 102 -> 153 -> 229 -> 343 -> 514 -> 771 -> 1156
  my copy grows the same way: true

== 2. DelayQueue with a fake clock ==
  t=0:  size 3, peek j2@10, poll null   (peek shows the head even before it is due)
  t=20: drainTo took 2 [j2@10, j3@20], left 1 (only expired ones are drained)
  t=29: poll null; t=30: poll j1@30
  3 threads in take() on a job far in the future: 1 timed wait (the leader), 2 plain waits; leader is one of them: true

== 3. My copies against the real classes ==
  real design: 0 of 2,000 random sequences differ (1,000 PriorityBlockingQueue: answers and the whole array after every step; 1,000 DelayQueue: answers)
  planted bug SIFTUPGT          954 of 2,000 sequences differ
  planted bug LARGERCHILD       975 of 2,000 sequences differ
  planted bug GROWDOUBLE        612 of 2,000 sequences differ
  planted bug STALESLOT         997 of 2,000 sequences differ
  planted bug REMOVEATNOUP      231 of 2,000 sequences differ
  planted bug ITEREQUALS        735 of 2,000 sequences differ
  planted bug DRAINALL          975 of 2,000 sequences differ
  planted bug ITERSORTED        912 of 2,000 sequences differ
  planted bug POLLNODELAY       901 of 2,000 sequences differ
  planted bug PEEKEXPIRED       908 of 2,000 sequences differ
  planted bug SIZEEXPIRED       991 of 2,000 sequences differ
  planted bug DRAINUNEXPIRED    963 of 2,000 sequences differ
  12/12 planted bugs caught
```

- **Part 1:** after `offer(2#3)`, 2 sifts up past 5 to slot 1. `poll` order is 1 2 3 4 5 even though the array is `[1 2 4 5 3]`. The two equal tasks show the identity rule: the iterator removed `7#101`, the one it had returned, and `remove(new Task(7))` then removed `7#100`, the first equal one.
- **Part 2:** at t = 0 `poll` returns null but `peek` shows `j2@10`; at t = 20 `drainTo` takes the two expired jobs and leaves `j1@30`; at t = 29 it's still not due, at t = 30 it is.
- **Part 3:** each heap bug is caught on hundreds of sequences, because the check compares the whole array, not only answers. REMOVEATNOUP is the rarest (231): it matters only when the moved last element is smaller than the removed slot's parent, which needs a removal from the middle of a deep enough heap.

## 4. Timed: waking up, removing, and one lock under load
> **In one line:** the leader cuts wake-ups by about 7 times at a small cost in tail lateness; removing by value is a scan; one lock with a log-n sift is slower than the two-lock linked queue.
>
> **Picture:** one nurse with an alarm against the whole staff setting alarms; finding a patient's card by reading every card; one clerk for the whole board.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class PqTimed {                                                          // Backend Day 97, timed: the leader, removal cost, and one lock under contention
    static final class Job implements Delayed {
        final long due; Job(long d) { due = d; }
        public long getDelay(TimeUnit u) { return u.convert(due - System.nanoTime(), TimeUnit.NANOSECONDS); }
        public int compareTo(Delayed o) { return Long.compare(due, ((Job) o).due); }
    }
    interface Q { void offer(Job j); Job take() throws InterruptedException; long wakeups(); }
    static final class Real implements Q { final DelayQueue<Job> q = new DelayQueue<>(); public void offer(Job j) { q.offer(j); } public Job take() throws InterruptedException { return q.take(); } public long wakeups() { return -1; } }
    static final class Mine implements Q {                                     // the lab's design, plus a counter of returns from await
        final boolean useLeader; Mine(boolean l) { useLeader = l; }
        final PriorityQueue<Job> q = new PriorityQueue<>(); final ReentrantLock lock = new ReentrantLock(); final Condition available = lock.newCondition(); Thread leader; long wakes;
        public long wakeups() { return wakes; }
        public void offer(Job e) { lock.lock(); try { q.offer(e); if (q.peek() == e) { leader = null; if (useLeader) available.signal(); else available.signalAll(); } } finally { lock.unlock(); } }
        public Job take() throws InterruptedException {
            lock.lockInterruptibly();
            try {
                for (;;) {
                    Job first = q.peek();
                    if (first == null) { available.await(); wakes++; continue; }
                    long delay = first.getDelay(TimeUnit.NANOSECONDS);
                    if (delay <= 0L) return q.poll();
                    first = null;
                    if (!useLeader) { available.awaitNanos(delay); wakes++; }      // everybody sleeps until the head is due
                    else if (leader != null) { available.await(); wakes++; }
                    else { Thread me = Thread.currentThread(); leader = me; try { available.awaitNanos(delay); wakes++; } finally { if (leader == me) leader = null; } }
                }
            } finally { if (useLeader && leader == null && q.peek() != null) available.signal(); lock.unlock(); }
        }
    }
    static String lateness(Q q, int jobs, int threads) throws Exception {
        Random r = new Random(97); long start = System.nanoTime() + 50_000_000L; long[] late = new long[jobs]; AtomicInteger idx = new AtomicInteger();
        for (int i = 0; i < jobs; i++) q.offer(new Job(start + (long) (r.nextDouble() * 1_000_000_000L)));
        Thread[] ts = new Thread[threads];
        for (int t = 0; t < threads; t++) { ts[t] = new Thread(() -> { try { while (true) { int i = idx.getAndIncrement(); if (i >= jobs) return; Job j = q.take(); late[i] = System.nanoTime() - j.due; } } catch (InterruptedException e) { } }); ts[t].start(); }
        for (Thread t : ts) t.join();
        Arrays.sort(late);
        return String.format("late p50 %.2f ms, p99 %.2f ms, max %.2f ms%s", late[jobs / 2] / 1e6, late[jobs * 99 / 100] / 1e6, late[jobs - 1] / 1e6, q.wakeups() < 0 ? "" : String.format(", %.2f wake-ups per job", q.wakeups() / (double) jobs));
    }
    static double best(Callable<Double> c) throws Exception { double b = Double.MAX_VALUE; for (int i = 0; i < 3; i++) b = Math.min(b, c.call()); return b; }
    static double throughput(BlockingQueue<Integer> q, int pairs, int perProducer) throws Exception {
        Thread[] ts = new Thread[2 * pairs]; long t0 = System.nanoTime();
        for (int p = 0; p < pairs; p++) {
            final int base = p * perProducer;
            ts[p] = new Thread(() -> { try { for (int i = 0; i < perProducer; i++) q.put(base + (i * 7919) % perProducer); } catch (InterruptedException e) { } });
            ts[pairs + p] = new Thread(() -> { try { for (int i = 0; i < perProducer; i++) q.take(); } catch (InterruptedException e) { } });
        }
        for (Thread t : ts) t.start(); for (Thread t : ts) t.join();
        if (!q.isEmpty()) throw new AssertionError();
        return 2.0 * pairs * perProducer / ((System.nanoTime() - t0) / 1e9) / 1e6;
    }
    public static void main(String[] a) throws Exception {
        System.out.println("== 1. 2,000 jobs due over 1 s, 16 threads in take() ==");
        System.out.println("  real DelayQueue:          " + lateness(new Real(), 2000, 16));
        System.out.println("  my copy with a leader:    " + lateness(new Mine(true), 2000, 16));
        System.out.println("  my copy without a leader: " + lateness(new Mine(false), 2000, 16));
        System.out.println("== 2. Removing 10,000 of 100,000 queued items (best of 3; ms) ==");
        double pbq = best(() -> {
            PriorityBlockingQueue<Integer> q = new PriorityBlockingQueue<>(); List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < 100_000; i++) { Integer x = 1_000_000 + i; q.offer(x); if (i % 10 == 0) keep.add(x); }
            long t0 = System.nanoTime(); for (Integer x : keep) q.remove(x); double ms = (System.nanoTime() - t0) / 1e6; if (q.size() != 90_000) throw new AssertionError(); return ms; });
        System.out.printf("  PriorityBlockingQueue.remove(Object) (scan, then fix the heap): %.1f ms%n", pbq);
        for (boolean roc : new boolean[]{true, false}) {
            double[] left = new double[1];
            double ms = best(() -> {
                ScheduledThreadPoolExecutor ex = new ScheduledThreadPoolExecutor(1); ex.setRemoveOnCancelPolicy(roc); List<ScheduledFuture<?>> keep = new ArrayList<>();
                for (int i = 0; i < 100_000; i++) { ScheduledFuture<?> f = ex.schedule(() -> { }, 1, TimeUnit.HOURS); if (i % 10 == 0) keep.add(f); }
                long t0 = System.nanoTime(); for (ScheduledFuture<?> f : keep) f.cancel(false); double t = (System.nanoTime() - t0) / 1e6; left[0] = ex.getQueue().size(); ex.shutdownNow(); return t; });
            System.out.printf("  ScheduledThreadPoolExecutor cancel, removeOnCancel %-5s: %.1f ms, queue still holds %,.0f%n", roc, ms, left[0]);
        }
        System.out.println("== 3. 4 producers + 4 consumers, 2,000,000 items (M items/s) ==");
        System.out.printf("  PriorityBlockingQueue %.2f | LinkedBlockingQueue %.2f | ArrayBlockingQueue(1,024) %.2f%n",
            throughput(new PriorityBlockingQueue<>(), 4, 250_000), throughput(new LinkedBlockingQueue<>(), 4, 250_000), throughput(new ArrayBlockingQueue<>(1024), 4, 250_000));
    }
}
```

Real output (JDK 21):

```text
== 1. 2,000 jobs due over 1 s, 16 threads in take() ==
  real DelayQueue:          late p50 0.06 ms, p99 0.28 ms, max 0.59 ms
  my copy with a leader:    late p50 0.06 ms, p99 0.27 ms, max 0.64 ms, 1.80 wake-ups per job
  my copy without a leader: late p50 0.06 ms, p99 0.08 ms, max 0.15 ms, 13.01 wake-ups per job
== 2. Removing 10,000 of 100,000 queued items (best of 3; ms) ==
  PriorityBlockingQueue.remove(Object) (scan, then fix the heap): 422.6 ms
  ScheduledThreadPoolExecutor cancel, removeOnCancel true : 0.9 ms, queue still holds 90,000
  ScheduledThreadPoolExecutor cancel, removeOnCancel false: 0.3 ms, queue still holds 100,000
== 3. 4 producers + 4 consumers, 2,000,000 items (M items/s) ==
  PriorityBlockingQueue 2.99 | LinkedBlockingQueue 13.52 | ArrayBlockingQueue(1,024) 19.41
```

| Measured (7 runs) | Result |
|---|---|
| wake-ups per job, my copy with a leader | 1.77–1.80 |
| wake-ups per job, my copy without a leader | 13.01–13.17 |
| lateness p99 (ms): real / leader copy / no leader | 0.25–0.50 / 0.26–0.47 / 0.07–0.08 |
| lateness max (ms): real / leader copy / no leader | 0.44–3.37 / 0.40–3.25 / 0.11–0.15 |
| remove 10,000 of 100,000 (ms): `PriorityBlockingQueue.remove(Object)` | 384–423 |
| cancel 10,000 of 100,000 scheduled tasks, `removeOnCancel` true / false (ms) | 0.9–1.6 / 0.3 |
| 4 + 4 threads (M items/s): PBQ / LBQ / ABQ(1,024) | 2.89–3.20 / 9.5–13.7 / 19.4–22.7 |

- **The leader saves wake-ups:** without it, every waiting thread sleeps until the head is due, all wake together, one wins and the others go back to sleep: 13.01–13.17 wake-ups per job against 1.77–1.80. Each wake-up is a context switch and a lock acquisition.
- **But tail lateness was lower without a leader** (p99 0.07–0.08 ms against 0.26–0.47 ms for my leader copy). My explanation, not separately measured: with a leader, a job due right after the previous one waits for a hand-off (the leader takes its job, signals one follower, which must wake and become the next leader), while without a leader 16 threads are already awake and racing. The real class's p99 (0.25–0.50 ms) is in the same range as my leader copy's or above it, never near the no-leader copy's, as expected from the same design. The JDK chose fewer wake-ups; for jobs that must start within microseconds, neither is a real-time scheduler.
- **Removal:** `remove(Object)` scans the array for an equal element (O(n)) and then fixes the heap (O(log n)): 384–423 ms for 10,000 removals from 100,000. `ScheduledThreadPoolExecutor` stores each task's `heapIndex`, so `cancel` with `removeOnCancel` removed 10,000 in 0.9–1.6 ms. Without the policy cancel was even cheaper (0.3 ms) but the cancelled tasks stayed in the queue (100,000), which is Day 61's memory problem.
- **Throughput:** with 4 producers and 4 consumers `PriorityBlockingQueue` moved 2.89–3.20 M items/s against 9.5–13.7 for `LinkedBlockingQueue` (separate put and take locks) and 19.4–22.7 for `ArrayBlockingQueue`. The PBQ's one lock covers every offer and poll, and each poll sifts through about log₂ n levels while holding it. (The ABQ was bounded at 1,024, so its producers also blocked sometimes; I didn't measure why it beat the LBQ here.)

## 5. Patterns in production practice
> **In one line:** use priority queues for real priorities, keep elements immutable while queued, prefer a scheduler for delays, and bound what is unbounded.
>
> **Picture:** triage rules that keep the board honest.

- **Never change an element's priority while it's queued:** the heap won't notice. Remove, change, re-offer (O(n) for the remove), or use a different structure.
- **Ties:** the heap isn't stable. For first-in-first-out among equal priorities, add a sequence number to the comparison (as `ScheduledFutureTask` does with `sequenceNumber`).
- **Unbounded means memory:** put a limit in front (a `Semaphore`, or reject when `size()` exceeds a threshold), or use a bounded priority structure.
- **Thread pools:** a `ThreadPoolExecutor` on a `PriorityBlockingQueue` needs `Comparable` tasks, and `submit` wraps them in `FutureTask`s that aren't comparable (a `ClassCastException`); use `execute` with comparable `Runnable`s or a custom `newTaskFor`. Also, with an unbounded queue, the pool never grows past its core size.
- **Delays:** for many timeouts use `ScheduledThreadPoolExecutor` with `removeOnCancel`, or a timer wheel (Day 61); use `DelayQueue` when a consumer thread should pull due items itself (cache expiry, retry queues).
- **Don't iterate for order:** call `poll` in a loop or copy and sort (`toArray` then `Arrays.sort`).

## 6. Java built-ins used today, explained
> **In one line:** `PriorityBlockingQueue`, `DelayQueue`, `Delayed`, `PriorityQueue`, `ReentrantLock` and `Condition`, `ScheduledThreadPoolExecutor`, and reflection.
>
> **Picture:** the tools on the clerk's desk.

- **`PriorityBlockingQueue<E>`:** offer/put/add O(log n), poll/take O(log n), peek O(1), `remove(Object)` and `contains` O(n), `size` O(1), `drainTo` O(k log n), iterator O(n) copy. A simple equivalent:

  ```java
  class SimplePbq<E extends Comparable<E>> {
      private final PriorityQueue<E> q = new PriorityQueue<>();
      synchronized void put(E e) { q.add(e); notifyAll(); }
      synchronized E take() throws InterruptedException { while (q.isEmpty()) wait(); return q.poll(); }
  }
  ```

- **`DelayQueue<E extends Delayed>`:** a `PriorityQueue` plus a lock, one `available` condition and a `leader`. `offer` signals only if the new element became the head (and clears the leader so a fresh wait starts with the new, shorter delay). `poll`, `drainTo`: expired only; `peek`, `size`, `iterator`: all elements. A simple equivalent of `take`:

  ```java
  synchronized E take() throws InterruptedException {
      while (true) {
          E first = q.peek();
          if (first == null) { wait(); continue; }
          long ns = first.getDelay(TimeUnit.NANOSECONDS);
          if (ns <= 0) return q.poll();
          TimeUnit.NANOSECONDS.timedWait(this, ns);   // everyone waits: the "no leader" version
      }
  }
  ```

- **`Condition.awaitNanos(n)`:** releases the lock, waits up to n ns, re-takes the lock; returns the time left (≤ 0 means timed out). `signal` wakes one waiter, `signalAll` all.
- **`ScheduledThreadPoolExecutor`:** its `DelayedWorkQueue` is the same leader design on its own array heap of `ScheduledFutureTask`s, each holding `heapIndex`, `time`, `period` and `sequenceNumber`; `setRemoveOnCancelPolicy(true)` makes `cancel` remove the task at its index in O(log n).
- **Reflection:** `getDeclaredField("queue").setAccessible(true)` needs `--add-opens java.base/java.util.concurrent=ALL-UNNAMED` since JDK 16; for tests and learning only.

## 7. Common mistakes
> **In one line:** expecting order from iteration, mutating keys, ignoring that it's unbounded, and assuming fairness.
>
> **Picture:** a board read the wrong way.

- Printing or iterating the queue and expecting sorted order (part 1 shows `[1 2 4 5 3]`).
- Changing a field used by `compareTo` while the element is queued.
- Expecting FIFO among equal priorities.
- Using it as a bounded buffer: `put` never blocks, and `remainingCapacity()` is `Integer.MAX_VALUE`.
- `remove(Object)` in a hot path on a big queue (384–423 ms for 10,000 of 100,000).
- Using `submit` on a pool backed by a `PriorityBlockingQueue` (`FutureTask` isn't comparable).
- In a `DelayQueue`, a `getDelay` that disagrees with `compareTo` (the head might not be the earliest due), or `getDelay` in milliseconds when asked for nanoseconds.
- Expecting `peek` to return only due elements, or `size()` to count only due ones.

## 8. Every-corner checklist
> **In one line:** what to test before you trust a priority or delay queue.
>
> **Picture:** the inspector's list for the board.

- [ ] Empty queue: `poll` null, `peek` null, `take` blocks.
- [ ] Equal priorities: order between them isn't guaranteed.
- [ ] `remove(o)` with two equal elements removes one (the first found in array order).
- [ ] Iterator's `remove` removes the exact element returned.
- [ ] Growth past 11, 64 and large sizes.
- [ ] `drainTo(c, 0)` returns 0; `drainTo(q itself)` throws `IllegalArgumentException`.
- [ ] Null offered: `NullPointerException`.
- [ ] `DelayQueue`: elements already expired on arrival; a new earlier element while a leader sleeps (the leader must re-wait with the shorter delay).
- [ ] Interrupting a thread in `take()` (it throws `InterruptedException` and the next waiter is signalled).
- [ ] Clock: `getDelay` based on `System.nanoTime`, not `currentTimeMillis`.

## 9. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How does PriorityBlockingQueue work?** An array binary heap behind one `ReentrantLock`, with a `notEmpty` condition for `take`; O(log n) offer and poll.
2. **Is it bounded?** No; `put` never blocks. It grows by about 2× while small, 1.5× later, allocating outside the lock.
3. **Why isn't iteration sorted?** The iterator walks a copy of the heap array; only the root is guaranteed smallest.
4. **What does `remove(Object)` cost?** O(n) to find it, O(log n) to fix the heap; `removeAt` must sift down and, if nothing moved, up.
5. **How does DelayQueue work?** A `PriorityQueue` by due time; `take` returns the head when expired; otherwise one thread (the leader) waits for the head's delay and the rest wait indefinitely.
6. **Why the leader?** So only one thread wakes per due element instead of all of them (here 1.77–1.80 against 13.01–13.17 wake-ups per job).
7. **What happens when an earlier element is added?** `offer` sees it became the head, clears the leader and signals, so a thread re-waits with the new, shorter delay.
8. **Why is cancelling scheduled tasks cheap?** `ScheduledFutureTask` stores its heap index; with `removeOnCancel` the removal is O(log n) (0.9–1.6 ms for 10,000).
9. **PBQ vs LBQ throughput?** PBQ has one lock and does log-n work under it; LBQ has separate put and take locks: 2.89–3.20 against 9.5–13.7 M items/s here.
10. **How do you get FIFO among equal priorities?** Add a sequence number as a tie-breaker in `compareTo`.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"High-priority jobs sometimes wait behind low-priority ones."** Someone changed a job's priority while queued, or `compareTo` is inconsistent; re-offer instead of mutating.
2. **"Our priority pool never uses more than core threads."** The queue is unbounded, so the pool never needs more; set core = max or bound the queue.
3. **"`ClassCastException: FutureTask cannot be cast to Comparable`."** `submit` on a pool with a `PriorityBlockingQueue`; use `execute` or override `newTaskFor`.
4. **"Memory grows during traffic spikes."** Unbounded queue; add admission control.
5. **"Cancelling retries is slow."** Retries kept in a `PriorityBlockingQueue` and removed with `remove(Object)`; use a scheduler with `removeOnCancel`, or mark cancelled and skip on poll.
6. **"Expired cache entries are evicted seconds late."** A `getDelay` in the wrong unit, or a long-running consumer; check `getDelay(NANOSECONDS)` and that the consumer thread isn't blocked elsewhere.
7. **"CPU is busy with many idle consumer threads on a delay queue."** A custom delay queue that wakes everyone (as my no-leader copy, 13.01–13.17 wake-ups per job); use `DelayQueue` or a leader design.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-97-practice-problems.md](day-97-practice-problems.md): 12 problems on heap layout, `removeAt`, growth, snapshot iteration, identity removal, `drainTo`, the delay rules, the leader, heap-index cancellation, tie-breaking and bounded admission.
- **Quick revision:**
  - PBQ = array heap + one lock + `notEmpty`; unbounded; null refused.
  - Sift up stops at an equal parent; sift down picks the smaller child; `removeAt` sifts down then up.
  - Growth: old + (old < 64 ? old + 2 : old / 2), allocated outside the lock.
  - Iterator = array copy, heap order; its `remove` is by identity; `remove(o)` by equals, O(n).
  - DelayQueue: `poll`/`drainTo` only expired; `peek`/`size` all; one leader sleeps with a timeout, the rest without.
  - STPE tasks carry `heapIndex`; `removeOnCancel` makes cancel O(log n).
  - Here: 0 of 2,000 random sequences differed from the real classes; 12/12 planted bugs caught.
