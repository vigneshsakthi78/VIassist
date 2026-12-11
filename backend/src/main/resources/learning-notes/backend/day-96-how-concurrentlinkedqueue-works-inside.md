# Backend Day 96: How ConcurrentLinkedQueue Works Inside (a **Michael-Scott queue** of nodes with a dummy head, where `offer` links a node with one CAS on the last node's `next`, `poll` claims an item with one CAS that sets it to null, and JDK 21 adds three tricks: `tail` and `head` may **lag by one node** so each moves only every other operation, a removed head **points at itself** so lagging threads know to restart, and `size()` is an O(n) walk; my copy matched the real class's internal layout on 2,000 random sequences)

**Goal:**
- Know the shape: singly linked nodes `{item, next}`, a `head` and a `tail`, a node whose `item` is null is **dead** (its element was taken), and null can therefore never be an element.
- Know `offer`: walk from `tail` to the real last node, CAS its `next` from null to the new node, and move `tail` only if it was already one behind ("slack"). Know `poll`: walk from `head` to the first live node, CAS its `item` to null, and move `head` only if it skipped a dead node.
- Know why an unlinked node points at itself (`next == itself`) and what a thread does when it lands on one.
- Know the costs and rules: `offer`/`poll`/`peek` are lock-free and O(1) on average, `size()` walks the whole list, iterators are weakly consistent (no `ConcurrentModificationException`), and how it compares with `LinkedBlockingQueue` and `ArrayBlockingQueue`.
- Ready for: "How does ConcurrentLinkedQueue work?", "Is it lock-free or wait-free?", "Why can't it hold null?", "Why is size() slow?", "Why doesn't tail always point at the last node?", "ConcurrentLinkedQueue vs LinkedBlockingQueue?", "What happens if you replace the CAS with a plain write?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED ClqLab.java` on JDK 21 (about 2 s; the flag lets the lab read the real queue's private `head`, `tail`, `item` and `next` by reflection). The timed part: `javac ClqLab.java ClqTimed.java && java --add-opens java.base/java.util.concurrent=ALL-UNNAMED ClqTimed` (about 30 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box where the JVM saw 8 CPUs that other programs may share. The algorithm is JDK 21's private code: the JDK source wasn't on the box, so I read `offer`, `poll`, `peek`, `first`, `updateHead`, `isEmpty`, `size` and the constructor from the bytecode with `javap -c -p`, and the iterator's fields (`nextNode`, `nextItem`, `lastRet`) with `javap -p`. I didn't read or copy `remove(Object)`, `addAll`, the iterator's code or the bulk removal methods. Other versions may differ.
- `ClqLab` printed the same output on 6 runs (md5 `6e6d7948`), and the pasted output is a 7th. Part D uses real threads, but it prints only counts that must be exact when the queue is correct.
- **The model check (part C)** uses the **real class as the reference**:
  - **My copy** (`MyQ`) is the algorithm as I read it from the bytecode, written with `VarHandle`s.
  - **Each of 2,000 random sequences** (seed 96) has up to 40 operations: offer a number (55%), offer null (3%), poll (25%), peek (7%), size (5%), isEmpty (5%).
  - After **every** operation, the answer (or exception) and the **layout** must match: the items of every node reachable from `head` (dead ones shown as `·`), whether a node points at itself, and the position of `tail`. 0 of 2,000 differed.
  - **12 planted bugs**, all caught. Each changes when `head` or `tail` moves, whether the old head is self-linked, where a walk starts, or the null rule.
- `ClqTimed` hands items from producer threads to consumer threads through five queues; its numbers are ranges over 7 runs (6 before the build plus the one pasted), each the best of 3 rounds.
- **What I changed after a run:**
  - **Two planted bugs were harmless in one thread,** so they showed 0 differing sequences: "offer starts walking from head, not tail" (the walk still ends at the same last node, and the tail-moving rule gives the same answer) and "poll on an empty queue doesn't move head" (with one thread, the queue never has two dead nodes in a row at the front, so there is nothing to move). Both only matter when threads interleave, which a deterministic check can't force. I replaced them with "move tail to the old last node, not the new one" and "`first()` (used by `size` and `isEmpty`) doesn't move head".
  - **The first timed run crashed** because I ran it without `--add-opens` (the lab's reflection is in a static initialiser that `ClqTimed` triggers).
  - **My copy was slower than the real class with 4 producers and 4 consumers** in the first runs. I made the planted-bug check skip its `HashSet` lookup when no bug is planted, and turned off the two move counters during timing (every thread writing them is shared-memory traffic). The 4×4 gap got smaller but did not close; see section 4.
  - The md5 above is from after these changes.
- **What the runs showed:**
  - **Layout (part A):** after `offer(1)`, `tail` still points at the dummy node; after `offer(2)` it jumps two nodes. The first `poll()` moves `head` two nodes, the second doesn't move it at all.
  - **Moves (part E):** 1,000,000 offers moved `tail` 500,000 times, and 1,000,000 polls moved `head` 500,000 times: exactly every other operation, which halves the CAS traffic on the two shared fields.
  - **Threads (part D):** both my copy and the real class delivered 800,000 items from 4 producers to 4 consumers, with 0 duplicates, 0 missing and 0 out of order within a consumer.
  - **Speed (4 producers, 4 consumers):** `ConcurrentLinkedQueue` 2.5–3.6 million items a second, `LinkedBlockingQueue` 6.0–8.2, `ArrayBlockingQueue` 13.6–15.0, a `synchronized` `ArrayDeque` 1.8–2.3. With 1 producer and 1 consumer the numbers swung by up to 3.0× between runs.
  - **A plain write instead of the CAS** on `next` lost 1,995,659 to 1,999,998 of 2,000,000 items per try; in every try the final `tail` was no longer reachable from `head`.
- It builds on backend Day 69 (lock-free programming: the plain Michael-Scott queue), Day 82 (`ArrayBlockingQueue`, `LinkedBlockingQueue`), Day 34 (the Java memory model) and Day 77 (`ArrayDeque`).

---

## 1. Simple explanation
> **In one line:** `ConcurrentLinkedQueue` is a linked list where adding means "swap the last node's empty `next` for my node, if it's still empty" and taking means "swap the first full node's item for nothing, if it's still there", each a single compare-and-set, so no thread ever holds a lock.
>
> **Picture:** a chain of buckets along a fence. To add, you hang a new bucket on the last hook, but only if the hook is still free; if someone beat you, walk on to the new last hook. To take, you grab the water from the first full bucket, but only if it's still full; the empty buckets stay on the fence for a while. A signpost marked "end" stands near the end, not always at it, and someone moves it every other bucket.

- **Lock-free:** some thread always finishes its operation in a bounded number of its own steps, even if another thread is paused in the middle. It is **not wait-free**: one unlucky thread can lose CAS races again and again.
- **Unbounded:** `offer` always returns true; there is no capacity, so a slow consumer means growing memory.
- **Non-blocking:** `poll` returns null on an empty queue instead of waiting. If consumers must wait, that's a `BlockingQueue`'s job.
- **Dead nodes:** taking an element only empties its node (item = null); the node is cut out of the list later, when `head` moves past it.

## 2. Key definitions
> **In one line:** node, dummy node, dead node, CAS, slack, self-link, lock-free, linearization point, weakly consistent.
>
> **Picture:** the labels on the fence.

- **Node:** `{volatile E item; volatile Node next}`. **Dummy node:** the node with no item that a new queue starts with (`head = tail = new Node()`).
- **Live node:** `item != null`. **Dead node:** `item == null`, its element already taken (or the dummy).
- **CAS (compare-and-set):** "set this field to `new` only if it is still `expected`", one atomic step that returns whether it worked. Here through `VarHandle.compareAndSet`.
- **Slack:** how far `head`/`tail` may be from the true first/last node. JDK 21 lets each lag by one, so it moves them with a CAS only when they are already one behind.
- **Self-link:** when `head` moves past a node, that node's `next` is set to the node itself (`setRelease(h, h)`). A thread that reads `p.next == p` knows `p` was removed and restarts from `head` (or the current `tail`). It also stops a removed node from keeping a chain of later nodes alive for the garbage collector (that reason is from the JDK's comments as I know them, not from the bytecode).
- **Linearization point:** the single instant at which an operation "takes effect": for `offer`, the successful CAS on `next`; for `poll`, the successful CAS on `item`.
- **Weakly consistent iterator:** it never throws `ConcurrentModificationException`, never returns an element twice, and may or may not show changes made after it was created.
- **`VarHandle`:** a typed handle to a field that offers plain, `volatile`, acquire/release and CAS access. `setRelease` is a write that later reads can't see before the writes that came before it.

## 3. The program: the real queue's insides, then my copy checked against it
> **In one line:** part A prints the real queue's nodes after each operation, B the rules, C my copy against the real class on 2,000 random sequences, D 8 threads on both, E how often `head` and `tail` move.
>
> **Picture:** look inside the real fence, read the rules, build your own fence and compare it bucket by bucket.

```java
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;

public class ClqLab {                                                           // Backend Day 96: how ConcurrentLinkedQueue works inside: the real class read by reflection, and my copy checked against it
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return !BUGS.isEmpty() && BUGS.contains(b); }   // cheap when no bug is planted

    // ---------- my copy of JDK 21's algorithm (read from the bytecode with javap -c -p) ----------
    static final class MyQ {
        static final class Node { volatile Object item; volatile Node next; Node(Object item) { this.item = item; } }
        volatile Node head, tail; long tailCas, headCas; static boolean COUNT = true;   // ClqTimed turns the counters off: every thread writing them is shared-memory traffic
        static final VarHandle HEAD, TAIL, NEXT, ITEM;
        static { try { MethodHandles.Lookup l = MethodHandles.lookup(); HEAD = l.findVarHandle(MyQ.class, "head", Node.class); TAIL = l.findVarHandle(MyQ.class, "tail", Node.class);
                       NEXT = l.findVarHandle(Node.class, "next", Node.class); ITEM = l.findVarHandle(Node.class, "item", Object.class); } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); } }
        MyQ() { head = tail = new Node(null); }                                  // one dummy node with no item
        boolean offer(Object e) {
            if (e == null && !bug("OFFERNULL")) throw new NullPointerException();
            Node n = new Node(e);
            for (Node t = tail, p = t; ; ) {
                Node q = p.next;
                if (q == null) {                                                // p is the last node: link n after it
                    if (bug("PLAINNEXT") ? plainLink(p, n) : NEXT.compareAndSet(p, null, n)) {   // PLAINNEXT (used only by ClqTimed): a plain write, which two threads can both "win"
                        boolean move = bug("TAILEVERY") || (p != t && !bug("NOTAILUPDATE"));   // the tail may lag by one node: move it only every other time
                        if (move && TAIL.weakCompareAndSet(this, t, bug("TAILTOPREV") ? p : n)) { if (COUNT) tailCas++; }
                        return true;
                    }
                } else if (p == q) p = (t != (t = tail)) ? t : head;            // p was unlinked (self-linked): jump to the tail, or start again at head
                else p = (p != t && t != (t = tail)) ? t : q;                   // walk on; re-read the tail after two hops
            }
        }
        static boolean plainLink(Node p, Node n) { if (p.next != null) return false; p.next = n; return true; }
        void updateHead(Node h, Node p) { if (h != p && HEAD.compareAndSet(this, h, p)) { if (COUNT) headCas++; if (!bug("NOSELFLINK")) NEXT.setRelease(h, h); } }   // the old head points at itself: "I was removed"
        Object poll() {
            restart:
            for (;;) {
                for (Node h = head, p = h, q; ; ) {
                    Object item = p.item;
                    if (item == null && bug("POLLNOSKIP")) return null;
                    if (item != null && ITEM.compareAndSet(p, item, null)) {       // claim the item: the node becomes dead
                        if (p != h || bug("HEADEVERY")) updateHead(h, bug("POLLHEADNEXT") ? p : ((q = p.next) != null) ? q : p);   // head moves only every other poll
                        return item;
                    } else if ((q = p.next) == null) { updateHead(h, p); return null; }
                    else if (p == q) continue restart;
                    else p = q;
                }
            }
        }
        Object peek() {
            restart:
            for (;;) {
                for (Node h = head, p = h, q; ; ) {
                    Object item = p.item;
                    if (item != null || (q = p.next) == null) { if (!bug("PEEKNOHEAD")) updateHead(h, p); return item; }
                    else if (p == q) continue restart;
                    else p = q;
                }
            }
        }
        Node first() {
            restart:
            for (;;) {
                for (Node h = head, p = h, q; ; ) {
                    boolean hasItem = p.item != null;
                    if (hasItem || (q = p.next) == null) { if (!bug("FIRSTNOHEAD")) updateHead(h, p); return hasItem ? p : null; }
                    else if (p == q) continue restart;
                    else p = q;
                }
            }
        }
        boolean isEmpty() { if (bug("ISEMPTYHEADNEXT")) return head.next == null; return first() == null; }
        int size() {
            restart:
            for (;;) {
                int count = 0;
                for (Node p = bug("SIZEFROMHEAD") ? head : first(); p != null; ) {
                    if (p.item != null || bug("SIZEFROMHEAD")) if (++count == Integer.MAX_VALUE) break;
                    if (p == (p = p.next)) continue restart;
                }
                return count;
            }
        }
    }

    // ---------- the layout: nodes from head, which are dead, where tail points ----------
    interface View { Object head(); Object tail(); Object item(Object n); Object next(Object n); }
    static String layout(View v) {
        Object h = v.head(), t = v.tail(), p = h; List<String> nodes = new ArrayList<>(); int tailAt = -1, i = 0;
        while (p != null) { if (p == t) tailAt = i; Object it = v.item(p); nodes.add(it == null ? "·" : String.valueOf(it)); Object q = v.next(p); if (q == p) { nodes.add("(self)"); break; } p = q; i++; }
        String ts = tailAt >= 0 ? "tail@" + tailAt : v.next(t) == t ? "tail off the list (self-linked)" : "tail off the list";
        return "[" + String.join(" ", nodes) + "] " + ts;
    }
    static final Field RH, RT, RI, RN;
    static { try { RH = ConcurrentLinkedQueue.class.getDeclaredField("head"); RT = ConcurrentLinkedQueue.class.getDeclaredField("tail");
                   Class<?> nc = Class.forName("java.util.concurrent.ConcurrentLinkedQueue$Node"); RI = nc.getDeclaredField("item"); RN = nc.getDeclaredField("next");
                   for (Field f : new Field[]{RH, RT, RI, RN}) f.setAccessible(true); } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); } }
    static Object get(Field f, Object o) { try { return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); } }
    static View real(ConcurrentLinkedQueue<Integer> q) { return new View() { public Object head() { return get(RH, q); } public Object tail() { return get(RT, q); } public Object item(Object n) { return get(RI, n); } public Object next(Object n) { return get(RN, n); } }; }
    static View mine(MyQ q) { return new View() { public Object head() { return q.head; } public Object tail() { return q.tail; } public Object item(Object n) { return ((MyQ.Node) n).item; } public Object next(Object n) { return ((MyQ.Node) n).next; } }; }

    // ---------- one operation on either queue; the answer as a string ----------
    static String op(String o, ConcurrentLinkedQueue<Integer> r, MyQ m) {
        try {
            return switch (o.charAt(0)) {
                case 'o' -> { Integer x = o.equals("onull") ? null : Integer.valueOf(o.substring(1)); yield String.valueOf(r != null ? r.offer(x) : m.offer(x)); }
                case 'p' -> String.valueOf(r != null ? r.poll() : m.poll());
                case 'k' -> String.valueOf(r != null ? r.peek() : m.peek());
                case 's' -> String.valueOf(r != null ? r.size() : m.size());
                default -> String.valueOf(r != null ? r.isEmpty() : m.isEmpty());
            };
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }
    static List<String> randomOps(Random rnd) {
        List<String> ops = new ArrayList<>(); int n = rnd.nextInt(41);
        for (int i = 0; i < n; i++) {
            int x = rnd.nextInt(100);
            ops.add(x < 55 ? "o" + rnd.nextInt(100) : x < 58 ? "onull" : x < 83 ? "p" : x < 90 ? "k" : x < 95 ? "s" : "e");
        }
        return ops;
    }
    static int differs(int runs) {                                              // sequences (of runs) where an answer or the layout after any step differs from the real class
        Random rnd = new Random(96); int bad = 0;
        for (int run = 0; run < runs; run++) {
            ConcurrentLinkedQueue<Integer> r = new ConcurrentLinkedQueue<>(); MyQ m = new MyQ(); boolean diff = false;
            for (String o : randomOps(rnd)) {
                String a = op(o, r, null), b = op(o, null, m);
                if (!a.equals(b) || !layout(real(r)).equals(layout(mine(m)))) { diff = true; break; }
            }
            if (diff) bad++;
        }
        return bad;
    }

    // ---------- many threads: every item delivered once, each producer's items in order ----------
    interface Q { boolean offer(Object o); Object poll(); }
    static String stress(Q q, String name) throws InterruptedException {
        final int P = 4, C = 4, N = 200_000; long[] lastSeen = new long[P * C]; Arrays.fill(lastSeen, -1);
        java.util.concurrent.atomic.AtomicIntegerArray seen = new java.util.concurrent.atomic.AtomicIntegerArray(P * N);
        java.util.concurrent.atomic.AtomicInteger taken = new java.util.concurrent.atomic.AtomicInteger(), outOfOrder = new java.util.concurrent.atomic.AtomicInteger();
        Thread[] ts = new Thread[P + C];
        for (int p = 0; p < P; p++) { int id = p; ts[p] = new Thread(() -> { for (int i = 0; i < N; i++) q.offer(id * N + i); }); }
        for (int c = 0; c < C; c++) { int id = c; ts[P + c] = new Thread(() -> {
            long[] last = new long[P]; Arrays.fill(last, -1);
            while (taken.get() < P * N) { Object o = q.poll(); if (o == null) continue; int v = (Integer) o; taken.incrementAndGet(); seen.incrementAndGet(v);
                int prod = v / N; if (v <= last[prod]) outOfOrder.incrementAndGet(); last[prod] = v; } }); }   // one consumer must see each producer's items in increasing order
        for (Thread t : ts) t.start(); for (Thread t : ts) t.join();
        int dup = 0, missing = 0; for (int i = 0; i < P * N; i++) { int s = seen.get(i); if (s == 0) missing++; if (s > 1) dup += s - 1; }
        return String.format("  %-22s %d producers x %,d, %d consumers: delivered %,d, duplicates %d, missing %d, out of order within one consumer %d", name, P, N, C, taken.get(), dup, missing, outOfOrder.get());
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== A. Inside the real ConcurrentLinkedQueue (read by reflection): [items from head; · = no item] and where tail points ==");
        ConcurrentLinkedQueue<Integer> q = new ConcurrentLinkedQueue<>();
        System.out.println("  new             " + layout(real(q)));
        for (String o : new String[]{"o1", "o2", "o3", "o4", "p", "p", "p", "k", "p", "p", "o5", "o6", "s"}) {
            String r = op(o, q, null);
            String label = switch (o.charAt(0)) { case 'o' -> "offer(" + o.substring(1) + ")"; case 'p' -> "poll()"; case 'k' -> "peek()"; default -> "size()"; };
            System.out.printf("  %-9s -> %-5s %s%n", label, r, layout(real(q)));
        }
        System.out.println("\n== B. Rules ==");
        try { q.offer(null); } catch (NullPointerException e) { System.out.println("  offer(null): NullPointerException (null means 'no item' inside, so it can't be an element)"); }
        ConcurrentLinkedQueue<Integer> big = new ConcurrentLinkedQueue<>(); for (int i = 0; i < 10; i++) big.offer(i);
        StringBuilder seenIt = new StringBuilder(); int k = 0;
        for (Integer x : big) { seenIt.append(x).append(' '); if (k++ == 2) { big.poll(); big.poll(); big.poll(); big.poll(); big.offer(99); } }
        System.out.println("  iterating while polling 4 and offering 99 after the 3rd element: " + seenIt.toString().trim() + " (no ConcurrentModificationException; weakly consistent)");
        System.out.println("  size() walks the list: O(n), and only a snapshot while other threads change it; isEmpty() stops at the first live node");
        System.out.println("\n== C. My copy against the real class: 2,000 random sequences of up to 40 operations, answers and layout compared after every step ==");
        System.out.println("  real design: " + differs(2_000) + " of 2,000 sequences differ");
        String[] mutants = {"TAILEVERY", "NOTAILUPDATE", "TAILTOPREV", "HEADEVERY", "POLLHEADNEXT", "FIRSTNOHEAD", "NOSELFLINK", "POLLNOSKIP", "PEEKNOHEAD", "SIZEFROMHEAD", "ISEMPTYHEADNEXT", "OFFERNULL"};
        int killed = 0;
        for (String mu : mutants) { BUGS.add(mu); int d = differs(2_000); BUGS.clear(); if (d > 0) killed++; System.out.printf("  planted bug %-16s %,5d of 2,000 sequences differ%n", mu, d); }
        System.out.println("  " + killed + "/" + mutants.length + " planted bugs caught");
        System.out.println("\n== D. Many threads ==");
        MyQ mq = new MyQ(); ConcurrentLinkedQueue<Object> rq = new ConcurrentLinkedQueue<>();
        System.out.println(stress(new Q() { public boolean offer(Object o) { return mq.offer(o); } public Object poll() { return mq.poll(); } }, "my copy"));
        System.out.println(stress(new Q() { public boolean offer(Object o) { return rq.offer(o); } public Object poll() { return rq.poll(); } }, "ConcurrentLinkedQueue"));
        System.out.println("\n== E. How often head and tail move (one thread, my copy) ==");
        MyQ c = new MyQ(); for (int i = 0; i < 1_000_000; i++) c.offer(i); long tc = c.tailCas; for (int i = 0; i < 1_000_000; i++) c.poll();
        System.out.printf("  1,000,000 offers moved tail %,d times; 1,000,000 polls moved head %,d times%n", tc, c.headCas);
    }
}
```

Real output (JDK 21):

```text
== A. Inside the real ConcurrentLinkedQueue (read by reflection): [items from head; · = no item] and where tail points ==
  new             [·] tail@0
  offer(1)  -> true  [· 1] tail@0
  offer(2)  -> true  [· 1 2] tail@2
  offer(3)  -> true  [· 1 2 3] tail@2
  offer(4)  -> true  [· 1 2 3 4] tail@4
  poll()    -> 1     [2 3 4] tail@2
  poll()    -> 2     [· 3 4] tail@2
  poll()    -> 3     [4] tail@0
  peek()    -> 4     [4] tail@0
  poll()    -> 4     [·] tail@0
  poll()    -> null  [·] tail@0
  offer(5)  -> true  [· 5] tail@0
  offer(6)  -> true  [· 5 6] tail@2
  size()    -> 2     [5 6] tail@1

== B. Rules ==
  offer(null): NullPointerException (null means 'no item' inside, so it can't be an element)
  iterating while polling 4 and offering 99 after the 3rd element: 0 1 2 3 4 5 6 7 8 9 99 (no ConcurrentModificationException; weakly consistent)
  size() walks the list: O(n), and only a snapshot while other threads change it; isEmpty() stops at the first live node

== C. My copy against the real class: 2,000 random sequences of up to 40 operations, answers and layout compared after every step ==
  real design: 0 of 2,000 sequences differ
  planted bug TAILEVERY        1,909 of 2,000 sequences differ
  planted bug NOTAILUPDATE     1,811 of 2,000 sequences differ
  planted bug TAILTOPREV       1,811 of 2,000 sequences differ
  planted bug HEADEVERY        1,425 of 2,000 sequences differ
  planted bug POLLHEADNEXT     1,370 of 2,000 sequences differ
  planted bug FIRSTNOHEAD      1,031 of 2,000 sequences differ
  planted bug NOSELFLINK         948 of 2,000 sequences differ
  planted bug POLLNOSKIP       1,578 of 2,000 sequences differ
  planted bug PEEKNOHEAD         802 of 2,000 sequences differ
  planted bug SIZEFROMHEAD       792 of 2,000 sequences differ
  planted bug ISEMPTYHEADNEXT    669 of 2,000 sequences differ
  planted bug OFFERNULL          830 of 2,000 sequences differ
  12/12 planted bugs caught

== D. Many threads ==
  my copy                4 producers x 200,000, 4 consumers: delivered 800,000, duplicates 0, missing 0, out of order within one consumer 0
  ConcurrentLinkedQueue  4 producers x 200,000, 4 consumers: delivered 800,000, duplicates 0, missing 0, out of order within one consumer 0

== E. How often head and tail move (one thread, my copy) ==
  1,000,000 offers moved tail 500,000 times; 1,000,000 polls moved head 500,000 times
```

**Reading part A, step by step** (positions count from `head`, starting at 0):

| Step | What happened inside |
|---|---|
| `new` | one dummy node; `head` and `tail` both point at it |
| `offer(1)` | `tail` is the last node (`p == t`), so link node 1 after it and **don't** move `tail`: it now lags by one |
| `offer(2)` | start at `tail` (the dummy), its `next` is node 1, walk on; node 1 is last, link node 2. We walked (`p != t`), so CAS `tail` to node 2 (position 2) |
| `offer(3)` | `tail` is last again: link, don't move |
| `offer(4)` | walked one node: link and move `tail` to node 4 |
| `poll() -> 1` | `head` is the dummy (dead), walk to node 1, CAS its item to null. We skipped a node (`p != h`), so move `head` to node 2 (the next one) and self-link the old dummy. Node 1 is cut out too |
| `poll() -> 2` | `head` itself is live: CAS its item, **don't** move `head` (it lags by one: the `·` at position 0) |
| `poll() -> 3` | skip the dead head, take 3, move `head` to node 4 |
| `peek() -> 4` | `head` is live: nothing to fix |
| `poll() -> 4` | `head` is live: take it, don't move |
| `poll() -> null` | `head` is dead and has no `next`: empty |
| `offer(5)`, `offer(6)` | as before: link without moving, then link and move |
| `size() -> 2` | `size()` starts from `first()`, which moves `head` past the dead node, so the layout shrinks to `[5 6]` |

**Reading the rest:**
- **B:** null is refused because null in `item` already means "dead". The iterator printed `3` even though `3` was polled before it got there: an iterator holds its next node **and its next item** (`nextNode`, `nextItem` fields), so once `hasNext()` said yes, it returns that item. The four polls took `0`–`3`; `4` onwards were still in the queue, and `99`, offered later, was seen because it was linked before the iterator reached the end.
- **C:** 0 of 2,000 differ. `NOTAILUPDATE` and `TAILTOPREV` are caught by exactly the same 1,811 sequences: both first differ at the first offer that should move `tail` (the second offer into a fresh queue), and they are already caught there.
- **D:** each consumer checks that it sees each producer's numbers in increasing order. That's guaranteed: a producer's offers are linked in program order, and a consumer's polls take nodes in list order.
- **E:** exactly half, because each move happens only when the pointer is already one behind.

**The code, as a dry run of a race:** two threads offer at once, and `tail` points at the last node `L`.
1. Both read `p = L`, `q = L.next = null`.
2. Thread A's CAS `L.next: null -> A` succeeds. Thread B's CAS `L.next: null -> B` fails (it is now `A`).
3. B loops: `q = L.next = A`, so `p = A` (walk on). `A.next` is null; B's CAS `A.next: null -> B` succeeds. B walked (`p != t`), so it CASes `tail` from `L` to `B`.
4. Order in the queue: L, A, B. Nobody waited, nobody was lost. With a plain write in step 2 both threads would "succeed", B's write would replace A's, and A's node would be gone (section 4).

## 4. Throughput, timed, and what a plain write loses
> **In one line:** with 4 producers and 4 consumers spinning on `poll`, `ArrayBlockingQueue` handed over the most items here and `ConcurrentLinkedQueue` far fewer; with 1 and 1 the numbers were too noisy to rank; and a plain write in place of the CAS lost almost everything.
>
> **Picture:** five kinds of fence, timed with the same buckets, then one fence with a hook anyone can overwrite.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class ClqTimed {                                                         // Backend Day 96, timed: handing items between threads through five queues, and what a plain write instead of a CAS loses
    interface Q { boolean offer(Integer o); Integer poll(); }
    static long[] run(Q q, int producers, int consumers, int perProducer) throws InterruptedException {   // {items taken, nanoseconds}
        AtomicInteger producing = new AtomicInteger(producers); LongAdder taken = new LongAdder(); Thread[] ts = new Thread[producers + consumers]; CountDownLatch go = new CountDownLatch(1);
        for (int p = 0; p < producers; p++) ts[p] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } for (int i = 0; i < perProducer; i++) while (!q.offer(i)) Thread.onSpinWait(); producing.decrementAndGet(); });
        for (int c = 0; c < consumers; c++) ts[producers + c] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } long n = 0;
            for (;;) { if (q.poll() != null) n++; else if (producing.get() == 0 && q.poll() == null) break; } taken.add(n); });   // stop once producers are done and the queue is empty
        for (Thread t : ts) t.start(); long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(); return new long[]{taken.sum(), System.nanoTime() - t0};
    }
    static Q clq() { ConcurrentLinkedQueue<Integer> q = new ConcurrentLinkedQueue<>(); return new Q() { public boolean offer(Integer o) { return q.offer(o); } public Integer poll() { return q.poll(); } }; }
    static Q mine() { ClqLab.MyQ q = new ClqLab.MyQ(); return new Q() { public boolean offer(Integer o) { return q.offer(o); } public Integer poll() { return (Integer) q.poll(); } }; }
    static Q lbq() { LinkedBlockingQueue<Integer> q = new LinkedBlockingQueue<>(); return new Q() { public boolean offer(Integer o) { return q.offer(o); } public Integer poll() { return q.poll(); } }; }
    static Q abq() { ArrayBlockingQueue<Integer> q = new ArrayBlockingQueue<>(1 << 16); return new Q() { public boolean offer(Integer o) { return q.offer(o); } public Integer poll() { return q.poll(); } }; }
    static Q syncDeque() { ArrayDeque<Integer> q = new ArrayDeque<>(); return new Q() { public synchronized boolean offer(Integer o) { return q.offer(o); } public synchronized Integer poll() { return q.poll(); } }; }
    public static void main(String[] args) throws Exception {
        ClqLab.MyQ.COUNT = false;
        System.out.println("cores the JVM sees: " + Runtime.getRuntime().availableProcessors());
        String[] names = {"ConcurrentLinkedQueue", "my copy", "LinkedBlockingQueue", "ArrayBlockingQueue(65,536)", "synchronized ArrayDeque"};
        int N = 2_000_000;
        for (int[] pc : new int[][]{{1, 1}, {4, 4}}) {
            System.out.printf("== %d producer(s), %d consumer(s), %,d items each (best of 3 rounds; million items handed over a second) ==%n", pc[0], pc[1], N / pc[0]);
            for (int k = 0; k < names.length; k++) {
                double best = 0;
                for (int round = 0; round < 3; round++) {
                    Q q = switch (k) { case 0 -> clq(); case 1 -> mine(); case 2 -> lbq(); case 3 -> abq(); default -> syncDeque(); };
                    long[] r = run(q, pc[0], pc[1], N / pc[0]);
                    if (r[0] != (long) (N / pc[0]) * pc[0]) throw new AssertionError(names[k] + " lost items: " + r[0]);
                    best = Math.max(best, r[0] * 1e3 / r[1]);
                }
                System.out.printf("  %-28s %6.1f%n", names[k], best);
            }
        }
        System.out.println("== My copy with a plain write instead of the CAS on next (4 producers x 500,000, 4 consumers, 3 tries) ==");
        ClqLab.BUGS.add("PLAINNEXT"); StringJoiner lost = new StringJoiner(", ");
        StringJoiner orphan = new StringJoiner(", ");
        for (int t = 0; t < 3; t++) {
            ClqLab.MyQ raw = new ClqLab.MyQ(); Q q = new Q() { public boolean offer(Integer o) { return raw.offer(o); } public Integer poll() { return (Integer) raw.poll(); } };
            long[] r = run(q, 4, 4, 500_000); lost.add(String.format("%,d", 2_000_000 - r[0]));
            boolean seen = false; for (ClqLab.MyQ.Node p = raw.head; p != null && !seen; p = p.next == p ? null : p.next) seen = p == raw.tail;   // can the consumers' path from head still reach tail?
            long stranded = 0; for (ClqLab.MyQ.Node p = raw.tail; p != null; p = p.next) if (p.item != null) stranded++;
            orphan.add((seen ? "tail reachable from head" : "tail NOT reachable from head") + String.format(" (live nodes from tail on: %,d)", stranded));
        }
        ClqLab.BUGS.clear();
        System.out.println("  items lost: " + lost);
        System.out.println("  at the end: " + orphan);
    }
}
```

Real output (JDK 21):

```text
cores the JVM sees: 8
== 1 producer(s), 1 consumer(s), 2,000,000 items each (best of 3 rounds; million items handed over a second) ==
  ConcurrentLinkedQueue           9.1
  my copy                        20.5
  LinkedBlockingQueue             6.4
  ArrayBlockingQueue(65,536)      7.0
  synchronized ArrayDeque         5.5
== 4 producer(s), 4 consumer(s), 500,000 items each (best of 3 rounds; million items handed over a second) ==
  ConcurrentLinkedQueue           3.6
  my copy                         2.6
  LinkedBlockingQueue             6.0
  ArrayBlockingQueue(65,536)     14.4
  synchronized ArrayDeque         2.3
== My copy with a plain write instead of the CAS on next (4 producers x 500,000, 4 consumers, 3 tries) ==
  items lost: 1,999,987, 1,999,953, 1,999,417
  at the end: tail NOT reachable from head (live nodes from tail on: 1), tail NOT reachable from head (live nodes from tail on: 1), tail NOT reachable from head (live nodes from tail on: 2)
```

| Million items handed over a second (best of 3; 7 runs) | 1 producer, 1 consumer | 4 producers, 4 consumers |
|---|---|---|
| `ConcurrentLinkedQueue` | 8.2–21.7 | 2.5–3.6 |
| my copy | 8.6–25.9 | 2.4–2.9 |
| `LinkedBlockingQueue` | 4.9–6.9 | 6.0–8.2 |
| `ArrayBlockingQueue(65,536)` | 5.9–8.0 | 13.6–15.0 |
| `synchronized ArrayDeque` | 5.5–8.5 | 1.8–2.3 |

- **The setup is a worst case for non-blocking queues:** consumers never sleep, they call `poll()` in a loop, so on an empty queue they hammer `head` and the first node. Real consumers usually do other work between items or block on a `BlockingQueue`.
- **4×4:** `ArrayBlockingQueue` (13.6–15.0) beat `ConcurrentLinkedQueue` (2.5–3.6) on every run here. My reading, not measured further: the array queue allocates nothing per item and its one lock is held for a few nanoseconds, while every `offer` on the linked queue allocates a node and every `poll` leaves garbage, and 8 threads CASing the same few nodes keep moving those cache lines between cores. Don't generalise from one box and one workload; measure your own (backend Day 63).
- **1×1:** the ranges are wide (for example 8.2–21.7 for `ConcurrentLinkedQueue`), so I don't rank queues from them.
- **My copy against the real class:** 2.4–2.9 against 2.5–3.6 at 4×4. I didn't find the cause of the remaining gap; turning off my counters and the bug check narrowed it.
- **A plain write in place of the CAS on `next`** (`if (p.next == null) p.next = n`, a check-then-act) lost 1,995,659 to 1,999,998 of 2,000,000 items per try, and the final `tail` was never reachable from `head`. What I think happened, consistent with that measurement: two producers saw the same `next == null` and both wrote, the second overwrote the first, and the losing node's thread could then move `tail` onto **its** node, which is no longer on the list. Every later offer walks from `tail`, so everything after that point was appended to a branch no consumer can reach. One lost race doesn't lose one item; it can lose all later ones.

## 5. Patterns in production practice
> **In one line:** use it for non-blocking hand-off and work lists, avoid `size()` in hot paths, add your own bound and your own waiting.
>
> **Picture:** the house rules for the fence.

- **Good fits:** event lists drained by a single thread (`while ((e = q.poll()) != null) handle(e)`), queues inside non-blocking frameworks, logging/metrics buffers flushed periodically, and "pending callbacks" lists added to by many threads.
- **Don't call `size()` to decide anything:** it's O(n) and stale the moment it returns. Use `isEmpty()` (stops at the first live node), or keep a separate `AtomicInteger`/`LongAdder` if you need a count.
- **Unbounded means a memory leak in disguise** if producers outrun consumers. Add a bound (an `AtomicInteger` checked before `offer`) or use `ArrayBlockingQueue`/`LinkedBlockingQueue` with a capacity (backend Day 59).
- **Waiting consumers:** don't spin on `poll()`; use a `BlockingQueue`, or `LinkedTransferQueue` (also unbounded and CAS-based, but it can block).
- **`remove(Object)` and `contains` are O(n):** fine for rare cancellations, wrong as a lookup.
- **Deques:** `ConcurrentLinkedDeque` is the double-ended version (same ideas, harder code). For one owner thread plus thieves, `ForkJoinPool` uses its own array deques (backend Day 88).
- **Don't write your own** lock-free queue for production; part C shows how many details (12 planted bugs) a copy must get exactly right, and two of the first bugs I planted could only be seen with real races.

## 6. Java built-ins used today, explained
> **In one line:** the pieces the programs use and what they do inside.
>
> **Picture:** the tools on the bench.

- **`ConcurrentLinkedQueue.offer(e)`:** null check, new node, then the loop below. O(1) amortised (the walk from `tail` is at most a couple of nodes when nothing else is happening), lock-free. A simple equivalent of what JDK 21 does:

  ```java
  boolean offer(E e) {
      Node n = new Node(Objects.requireNonNull(e));
      for (Node t = tail, p = t; ; ) {
          Node q = p.next;
          if (q == null) {                                   // p is the last node
              if (NEXT.compareAndSet(p, null, n)) {          // the linearization point
                  if (p != t) TAIL.weakCompareAndSet(this, t, n);   // move tail only if it was already behind
                  return true;
              }                                              // lost the race: read p.next again
          } else if (p == q) {                               // p was removed (self-linked)
              p = (t != (t = tail)) ? t : head;              // tail moved? use it; else restart from head
          } else {
              p = (p != t && t != (t = tail)) ? t : q;       // after two hops, jump to tail if it moved
          }
      }
  }
  ```

- **`poll()`:** walk from `head`; on the first node whose item is non-null, CAS the item to null; if that node wasn't `head`, move `head` to its `next` (or to it, if it is last) and self-link the old head. If the walk reaches a node with no `next`, the queue is empty: move `head` there and return null. O(1) amortised.
- **`peek()`:** the same walk without the CAS; it also moves `head` past dead nodes. **`isEmpty()`:** `first() == null`. **`size()`:** counts live nodes from `first()`, restarting if it lands on a self-link; O(n), capped at `Integer.MAX_VALUE`.
- **`iterator()`:** keeps `nextNode` and `nextItem` (one item read ahead) and `lastRet` (for `remove()`), and never throws `ConcurrentModificationException`. I read only its fields, not its code.
- **`VarHandle.compareAndSet` / `weakCompareAndSet`:** a single atomic instruction (on x86, `lock cmpxchg`). The weak form may fail spuriously; that's fine for `tail`/`head` because a missed move is repaired by a later operation.
- **`VarHandle.setRelease(h, h)`:** an ordered write of the self-link, cheaper than a full `volatile` write; nobody needs it to be seen immediately, only not before the `head` move.
- **`LinkedBlockingQueue`:** two locks (`putLock`, `takeLock`) and a count; `offer`/`poll` lock one of them. **`ArrayBlockingQueue`:** one lock over a ring array (backend Day 82).
- **`Field.setAccessible(true)`:** used by the lab only, to read the real queue's private fields; needs `--add-opens java.base/java.util.concurrent=ALL-UNNAMED` since JDK 16.
- **`AtomicIntegerArray`, `LongAdder`, `CountDownLatch`:** the stress test's bookkeeping: a per-item delivery counter, a total, and a start gate so all threads begin together.

## 7. Common mistakes
> **In one line:** nulls, `size()`, spinning, unboundedness, check-then-act, and trusting a single-threaded test.
>
> **Picture:** the people who misuse the fence.

- Offering null (`NullPointerException`), or using `poll() == null` as "empty" while also wanting to store "nothing" values.
- `if (!q.isEmpty()) x = q.poll();` and assuming `x` is non-null: another consumer can take it in between. Just `poll()` and check for null.
- `while (q.size() > 0)` in a loop: O(n) per check, so O(n²) to drain.
- Busy-spinning on `poll()` in consumers: burns a core per consumer and, as section 4 shows, slows the producers too.
- Using it where a bound is needed (no back-pressure; memory grows until the JVM dies).
- Expecting the iterator to show a snapshot, or to show nothing that was removed after it started (part B printed an element polled earlier).
- Writing a "simpler" lock-free queue with a plain write or a missing self-link check: it may pass every single-threaded test (two of my first planted bugs did) and lose items under load.
- Assuming lock-free means fast: it means no thread can block others; throughput depends on contention, allocation and the workload (section 4).

## 8. Every-corner checklist
> **In one line:** what to cover when you explain or use it.
>
> **Picture:** the fence inspector's clipboard.

- [ ] Nodes with a dummy head; dead = item null; no null elements.
- [ ] `offer`: CAS on `next` of the true last node; `tail` moves every other time.
- [ ] `poll`: CAS on `item`; `head` moves past dead nodes every other time; old head self-linked.
- [ ] A thread on a self-linked node restarts from `head` (or the new `tail`).
- [ ] Lock-free, not wait-free; unbounded; non-blocking.
- [ ] `size()` O(n) and approximate; `isEmpty()` cheap; iterators weakly consistent.
- [ ] Edge cases: empty queue, one element, poll right after offer, many polls on empty, iterator during polls, two offers racing for the same last node.
- [ ] When to choose a `BlockingQueue` instead (bound, waiting consumers).

## 9. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How does `ConcurrentLinkedQueue` work?** A Michael-Scott linked queue: `offer` CASes the last node's `next` from null to the new node, `poll` CASes the first live node's `item` to null; `head` and `tail` are hints that may lag by one.
2. **Lock-free or wait-free?** Lock-free: a failed CAS means another thread succeeded. Not wait-free: a single thread can keep losing.
3. **Why no nulls?** A null item marks a dead node; a null element would be indistinguishable from "taken".
4. **Why doesn't `tail` always point at the last node?** Moving it costs a CAS on a hot field; JDK 21 moves it only when it's already one behind, which halved the moves here (500,000 for 1,000,000 offers). Every `offer` walks from `tail` to the real end anyway.
5. **What is the self-link for?** It marks a node that's off the list, so a thread that read it before it was removed knows to restart, and it stops dead nodes from keeping later nodes reachable for the GC.
6. **Why is `size()` slow?** There is no counter (a shared counter would be a contention point); it walks the list, O(n), and the answer may be stale.
7. **`ConcurrentLinkedQueue` vs `LinkedBlockingQueue`?** No locks, no bound, no blocking, O(n) `size`; versus two locks, an optional capacity, blocking `put`/`take`, O(1) `size`.
8. **What breaks if `offer` uses a plain write?** Two producers can both link at the same node; one node is overwritten, and here `tail` ended up on a branch `head` couldn't reach, losing 1,995,659–1,999,998 of 2,000,000 items.
9. **Is FIFO guaranteed per producer?** Yes: each producer's items are linked in the order it offered them (part D checked it).
10. **Is it always faster than a locked queue?** No: with 4 producers and 4 spinning consumers here, `ArrayBlockingQueue` handed over 13.6–15.0 million items a second against 2.5–3.6.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Memory grows steadily, heap dump full of `ConcurrentLinkedQueue$Node`."** Producers outrun consumers and the queue is unbounded; add a bound or switch to a bounded `BlockingQueue`.
2. **"A metrics endpoint that reports queue length is using a lot of CPU."** It calls `size()` on a long queue on every scrape; keep a counter next to the queue.
3. **"Consumers use 100% CPU while idle."** They spin on `poll()`; block on a `BlockingQueue` or park between attempts.
4. **"`NullPointerException` deep inside `offer`."** Someone offered null (perhaps an absent value from a map); filter or use an `Optional`-like holder.
5. **"Our hand-written lock-free queue passes unit tests and loses messages in production."** Single-threaded tests can't see races; use the JDK class, or stress-test with many threads and count every item as part D does.
6. **"After `if (!q.isEmpty())`, `q.poll()` returned null."** Another consumer took the last item; rely on `poll()`'s return value only.
7. **"Switching from `ArrayBlockingQueue` to `ConcurrentLinkedQueue` made the pipeline slower."** Plausible (section 4): allocation per item and contention on a few nodes; measure with your real consumers.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 96 practice problems](day-96-practice-problems.md): 12 Java problems (P01–P12) on the node layout after a sequence, when `tail` moves, when `head` moves, the self-link restart, `peek` and `first`, `size` and `isEmpty`, a race replayed step by step, a plain write losing nodes, iterator read-ahead, counting CAS moves, a bounded wrapper, and a draining loop.
- **Quick revision:**
  - Nodes `{item, next}`, dummy head, dead = item null, no null elements.
  - `offer`: CAS `next` null → node on the true last node; `tail` moves every other offer.
  - `poll`: CAS `item` → null on the first live node; `head` moves every other poll; old head points at itself.
  - Self-link seen → restart from `head` (or the new `tail`).
  - Lock-free, unbounded, non-blocking; `size()` O(n); iterators weakly consistent and read one ahead.
  - Here: 0 of 2,000 sequences differed from the real layout; 12/12 bugs caught; 4×4: `ArrayBlockingQueue` 13.6–15.0 vs `ConcurrentLinkedQueue` 2.5–3.6 million a second; a plain write lost 1,995,659–1,999,998 of 2,000,000.
