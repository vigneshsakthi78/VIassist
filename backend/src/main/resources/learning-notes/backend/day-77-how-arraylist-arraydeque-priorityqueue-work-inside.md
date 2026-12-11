# Backend Day 77: How ArrayList, ArrayDeque and PriorityQueue Work Inside (growth by half, the lazy default array, a circular buffer with one empty slot, a binary heap in an array, heapify in under 2 comparisons per element, and the iteration and removal traps; copies of their rules agreed with the JDK classes on capacity, layout and heap order in 745,299 random operations)

**Goal:**
- Know what the three array-backed collections do inside, so you can explain their costs, choose between them, and size them.
- Rebuild their rules small enough to read, prove they match the real classes field by field, then measure what the rules predict: growth copies, front removals, heap comparisons.
- Ready for: "How does ArrayList grow?", "Why is `remove(0)` slow?", "ArrayList or LinkedList?", "How is ArrayDeque a queue and a stack?", "How does PriorityQueue work, and why isn't its `toString` sorted?", "What is heapify and why is it O(n)?", "Why do I get ConcurrentModificationException?".

**Run:** `java --add-opens java.base/java.util=ALL-UNNAMED ListsLab.java` on JDK 21 (about 2 s). The flag lets the program read the classes' private arrays by reflection, and without it the program stops with an `IllegalStateException`. The timed part: `java ListsBench.java` (about 12 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `ListsLab` printed the same output on 6 runs (md5 `765ead17`), and the pasted output is a 7th. Its random runs come from seeded `Random`s.
- **Reading private fields:** `ArrayList.elementData`, `ArrayDeque.elements`, `head` and `tail`, and `PriorityQueue.queue` are private to `java.base`. The `--add-opens` flag (a standard JVM option, nothing installed) opens `java.util` to the program. Field names are JDK internals that can change between versions; these are JDK 21's.
- **My copies** (`MiniList`, `MiniDeque`, `MiniHeap`) follow the rules as I know them from the JDK source. The random runs compare them with the real classes **after every operation**: the capacity and contents for `ArrayList`, the whole array plus `head` and `tail` for `ArrayDeque`, and the whole heap array for `PriorityQueue`. 0 disagreements in 745,299 operations.
- `ListsBench` times each case once untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted).
- What I say about the JDK source, memory per object, CPU caches and other libraries is as I know it; the programs show only what their outputs show.
- **What I expected and didn't get:** I expected an `ArrayDeque` to throw `ConcurrentModificationException` whenever a for-each loop removes an element, as `PriorityQueue` does. It didn't when the 2nd of 5 was removed, and did for the 2nd-to-last: the opposite of `ArrayList`. Section 3 shows both, and section 6 explains what I think its iterator checks.
- It builds on backend [Day 51](day-51-collections-and-streams.md) (collections), [Day 74](day-74-sorting-and-comparators.md) (comparators) and [Day 76](day-76-how-hashmap-works-inside.md) (the same approach for HashMap).

---

## 1. Simple explanation
> **In one line:** all three keep their elements in one plain array; ArrayList appends at the end and grows by half, ArrayDeque wraps around the array so both ends are cheap, and PriorityQueue keeps the array in heap order so the smallest is always at index 0.
>
> **Picture:** a row of numbered lockers. ArrayList fills them left to right and moves to a row 1.5 times longer when full. ArrayDeque treats the row as a circle with two pointers. PriorityQueue arranges the lockers as a family tree where every parent is smaller than its two children.

- **ArrayList:** `get(i)` is one array read. `add` at the end is usually one write; when the array is full, it copies everything into a new array 1.5 times larger. Inserting or removing anywhere else shifts every later element.
- **ArrayDeque:** a circular buffer with `head` and `tail` indexes. Adding or removing at either end moves an index; nothing shifts. Grows like ArrayList when full.
- **PriorityQueue:** a binary min-heap in an array: the children of index i are at 2i + 1 and 2i + 2, and each parent is no larger than its children. `offer` and `poll` cost O(log n) comparisons; `peek` is O(1).

## 2. Key definitions
> **In one line:** capacity, size, growth, a circular index and the heap property.
>
> **Picture:** the length of the locker row, how many lockers are in use, and the rule for the next row's length.

- **Size vs capacity:** `size()` is the number of elements; the capacity is the array's length. They differ, and only the size is public.
- **Growth rule (JDK 21):**
  - **ArrayList:** new = old + max(needed, old >> 1). A `new ArrayList<>()` starts with a shared empty array and jumps to 10 on the first add; `new ArrayList<>(0)` grows 1, 2, 3, 4, 6, 9 …
  - **ArrayDeque and PriorityQueue:** new = old + (old < 64 ? old + 2 : old >> 1), so they roughly double while small, then grow by half.
- **Amortized O(1):** an occasional O(n) copy averaged over many cheap adds. With 1.5× growth, the copies add up to about twice the final capacity (section 3: 2,430,972 copies for a final capacity of 1,215,487).
- **Circular index:** the position after i is (i + 1) mod length. ArrayDeque keeps one slot empty, so `head == tail` means empty, never full.
- **Heap property:** `queue[(i − 1) / 2] <= queue[i]` for every i > 0. **Sift up** moves a new element towards the root; **sift down** moves the last element down from the root after a poll.
- **Heapify:** sift down every parent, from the last parent to the root. That is O(n), under 2 comparisons per element (section 3), not O(n log n).
- **Fail-fast iterator:** an iterator that throws `ConcurrentModificationException` when it notices the collection changed under it, usually by checking a `modCount` counter. It is a best-effort bug detector, not a guarantee.

## 3. The program: the rules rebuilt, then compared with the real classes
> **In one line:** read the real arrays, replay 1,000 random runs per class against my copies, then measure growth copies, heap comparisons and the traps.
>
> **Picture:** an inspector with a key to the locker room, comparing every locker after every move.

```java
import java.lang.reflect.Field;
import java.util.*;

public class ListsLab {                                                         // ArrayList, ArrayDeque and PriorityQueue inside: growth rules, layout and heap order, checked against the JDK
    static Object[] arr(Object o, Class<?> c, String f) { try { Field x = c.getDeclaredField(f); x.setAccessible(true); return (Object[]) x.get(o); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } }
    static int intField(Object o, Class<?> c, String f) { try { Field x = c.getDeclaredField(f); x.setAccessible(true); return x.getInt(o); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } }

    static final class MiniList {                                               // only the capacity rules: the elements themselves are checked through the real list
        int cap, size; boolean lazy; long copied;                                // lazy: the shared empty array of new ArrayList<>(), which grows to 10 on first use
        MiniList(int initial) { cap = initial; }
        static MiniList lazyDefault() { MiniList m = new MiniList(0); m.lazy = true; return m; }
        void grow(int min) {
            if (cap > 0 || !lazy) { int n = cap + Math.max(min - cap, cap >> 1); copied += size; cap = n; }   // old + max(needed, old / 2)
            else cap = Math.max(10, min);
            lazy = false;
        }
        void add() { if (size == cap) grow(size + 1); size++; }
        void addAll(int k) { if (k > cap - size) grow(size + k); size += k; }
        void remove() { size--; }                                               // never shrinks
        void ensure(int min) { if (min > cap && !(lazy && min <= 10)) grow(min); }
        void trim() { if (size < cap) { cap = size; lazy = false; copied += size; } }
    }
    static final class MiniDeque {                                              // a circular array with one slot always empty
        Object[] es; int head, tail;
        MiniDeque(int n) { es = new Object[n < 1 ? 1 : n + 1]; }
        void addLast(Object e) { es[tail] = e; tail = (tail + 1) % es.length; if (head == tail) grow(); }
        void addFirst(Object e) { head = (head - 1 + es.length) % es.length; es[head] = e; if (head == tail) grow(); }
        Object pollFirst() { Object e = es[head]; if (e != null) { es[head] = null; head = (head + 1) % es.length; } return e; }
        Object pollLast() { int t = (tail - 1 + es.length) % es.length; Object e = es[t]; if (e != null) { es[t] = null; tail = t; } return e; }
        void grow() {
            int old = es.length, n = old + (old < 64 ? old + 2 : old >> 1); es = Arrays.copyOf(es, n);
            if (tail < head || (tail == head && es[head] != null)) {            // the part from head to the old end moves to the new end
                int space = n - old; System.arraycopy(es, head, es, head + space, old - head);
                for (int i = head; i < head + space; i++) es[i] = null; head += space;
            }
        }
    }
    static final class MiniHeap {                                               // a binary min-heap in an array: children of i at 2i + 1 and 2i + 2
        Integer[] q; int n; long compares;
        MiniHeap(int cap) { q = new Integer[cap]; }
        boolean less(int a, int b) { compares++; return a < b; }
        void offer(Integer x) { if (n == q.length) q = Arrays.copyOf(q, q.length + (q.length < 64 ? q.length + 2 : q.length >> 1)); up(n++, x); }
        void up(int k, Integer x) { while (k > 0) { int p = (k - 1) >>> 1; if (!less(x, q[p])) break; q[k] = q[p]; k = p; } q[k] = x; }
        void down(int k, Integer x) { int half = n >>> 1; while (k < half) { int c = 2 * k + 1, r = c + 1; if (r < n && less(q[r], q[c])) c = r; if (!less(q[c], x)) break; q[k] = q[c]; k = c; } q[k] = x; }
        Integer poll() { if (n == 0) return null; Integer r = q[0]; Integer x = q[--n]; q[n] = null; if (n > 0) down(0, x); return r; }
        boolean remove(Integer o) { for (int i = 0; i < n; i++) if (q[i].equals(o)) { removeAt(i); return true; } return false; }
        void removeAt(int i) { int s = --n; if (s == i) q[i] = null; else { Integer moved = q[s]; q[s] = null; down(i, moved); if (q[i] == moved) up(i, moved); } }
        void heapify() { for (int i = (n >>> 1) - 1; i >= 0; i--) down(i, q[i]); }
    }

    static String listRuns() {                                                  // random operations on ArrayList and MiniList; compare capacity and contents after each
        int bad = 0; long ops = 0; String first = null;
        for (long seed = 1; seed <= 1_000; seed++) {
            Random r = new Random(seed * 0x9E3779B97F4A7C15L); int kind = r.nextInt(3), init = r.nextInt(30);
            ArrayList<Integer> real = kind == 0 ? new ArrayList<>() : new ArrayList<>(kind == 1 ? 0 : init);
            MiniList mini = kind == 0 ? MiniList.lazyDefault() : new MiniList(kind == 1 ? 0 : init); List<Integer> shadow = new ArrayList<>();
            for (int op = 0, n = 50 + r.nextInt(400); op < n; op++, ops++) {
                int x = r.nextInt(100);
                switch (r.nextInt(10)) {
                    case 0, 1, 2, 3 -> { real.add(x); mini.add(); shadow.add(x); }
                    case 4 -> { int k = r.nextInt(r.nextBoolean() ? 3 : 40); List<Integer> c = Collections.nCopies(k, x); real.addAll(c); mini.addAll(k); shadow.addAll(c); }
                    case 5, 6 -> { if (!real.isEmpty()) { int i = r.nextInt(real.size()); real.remove(i); mini.remove(); shadow.remove(i); } }
                    case 7 -> { int c = r.nextInt(120); real.ensureCapacity(c); mini.ensure(c); }
                    case 8 -> { if (r.nextInt(8) == 0) { real.trimToSize(); mini.trim(); } }
                    default -> { if (r.nextInt(6) == 0) { real.clear(); while (mini.size > 0) mini.remove(); shadow.clear(); } }
                }
                int cap = arr(real, ArrayList.class, "elementData").length;
                if (cap != mini.cap || !real.equals(shadow)) { bad++; if (first == null) first = "seed " + seed + " op " + op + ": capacity " + cap + " vs " + mini.cap; break; }
            }
        }
        return String.format("ArrayList: 1,000 random runs, %,d operations (add, addAll, remove, ensureCapacity, trimToSize, clear; three constructors): %d disagreements in capacity or contents%s", ops, bad, first == null ? "" : "; first " + first);
    }
    static String dequeRuns() {
        int bad = 0; long ops = 0; String first = null;
        for (long seed = 1; seed <= 1_000; seed++) {
            Random r = new Random(seed * 0x9E3779B97F4A7C15L ^ 7); boolean sized = r.nextBoolean(); int init = r.nextInt(20);
            ArrayDeque<Integer> real = sized ? new ArrayDeque<>(init) : new ArrayDeque<>(); MiniDeque mini = new MiniDeque(sized ? init : 16);
            for (int op = 0, n = 50 + r.nextInt(400); op < n; op++, ops++) {
                Integer x = r.nextInt(100); Object a = null, b = null;
                switch (r.nextInt(6)) { case 0, 1 -> { real.addLast(x); mini.addLast(x); } case 2, 3 -> { real.addFirst(x); mini.addFirst(x); } case 4 -> { a = real.pollFirst(); b = mini.pollFirst(); } default -> { a = real.pollLast(); b = mini.pollLast(); } }
                if (!Objects.equals(a, b) || !Arrays.equals(arr(real, ArrayDeque.class, "elements"), mini.es) || intField(real, ArrayDeque.class, "head") != mini.head || intField(real, ArrayDeque.class, "tail") != mini.tail) {
                    bad++; if (first == null) first = "seed " + seed + " op " + op; break; }
            }
        }
        return String.format("ArrayDeque: 1,000 random runs, %,d operations at both ends: %d disagreements in the array, head or tail%s", ops, bad, first == null ? "" : "; first " + first);
    }
    static String heapRuns() {
        int bad = 0; long ops = 0; String first = null;
        for (long seed = 1; seed <= 1_000; seed++) {
            Random r = new Random(seed * 0x9E3779B97F4A7C15L ^ 11);
            List<Integer> start = new ArrayList<>(); for (int i = 0, n = r.nextInt(30); i < n; i++) start.add(r.nextInt(50));
            PriorityQueue<Integer> real = new PriorityQueue<>(start); MiniHeap mini = new MiniHeap(Math.max(1, start.size())); for (Integer v : start) mini.q[mini.n++] = v; mini.heapify();
            for (int op = 0, n = 50 + r.nextInt(400); op < n; op++, ops++) {
                Integer x = r.nextInt(50); Object a = null, b = null;
                switch (r.nextInt(5)) { case 0, 1 -> { real.offer(x); mini.offer(x); } case 2, 3 -> { a = real.poll(); b = mini.poll(); } default -> { a = real.remove(x); b = mini.remove(x); } }
                Object[] q = arr(real, PriorityQueue.class, "queue");
                if (!Objects.equals(a, b) || !Arrays.equals(q, 0, q.length, mini.q, 0, mini.q.length)) { bad++; if (first == null) first = "seed " + seed + " op " + op; break; }
            }
        }
        return String.format("PriorityQueue: 1,000 random runs (built from a collection, then offer, poll, remove(Object)), %,d operations: %d disagreements in the heap array%s", ops, bad, first == null ? "" : "; first " + first);
    }
    static String caps(Object o, Class<?> c, String f, java.util.function.IntConsumer add, int n) {
        StringBuilder sb = new StringBuilder(); int last = -1;
        for (int i = 0; i <= n; i++) { int cap = arr(o, c, f).length; if (cap != last) { sb.append(sb.length() == 0 ? "" : " ").append(cap); last = cap; } if (i < n) add.accept(i); }
        return sb.toString();
    }
    public static void main(String[] a) {
        System.out.println("capacity as elements are added one at a time (up to 2,000):");
        ArrayList<Integer> l1 = new ArrayList<>(), l0 = new ArrayList<>(0); ArrayDeque<Integer> d = new ArrayDeque<>(); PriorityQueue<Integer> p = new PriorityQueue<>();
        System.out.println("  new ArrayList<>():     " + caps(l1, ArrayList.class, "elementData", l1::add, 2_000));
        System.out.println("  new ArrayList<>(0):    " + caps(l0, ArrayList.class, "elementData", l0::add, 40));
        System.out.println("  new ArrayDeque<>():    " + caps(d, ArrayDeque.class, "elements", d::add, 2_000));
        System.out.println("  new PriorityQueue<>(): " + caps(p, PriorityQueue.class, "queue", p::add, 2_000));
        System.out.println(listRuns()); System.out.println(dequeRuns()); System.out.println(heapRuns());
        System.out.println("cost of growing to 1,000,000 elements (MiniList, which agreed with ArrayList above):");
        for (String how : new String[] { "new ArrayList<>()", "new ArrayList<>(1_000_000)" }) {
            MiniList m = how.endsWith("()") ? MiniList.lazyDefault() : new MiniList(1_000_000); int grows = 0, c = m.cap;
            for (int i = 0; i < 1_000_000; i++) { m.add(); if (m.cap != c) { grows++; c = m.cap; } }
            System.out.printf("  %-27s %2d grows, %,9d elements copied (%.2f per element added), final capacity %,d%n", how, grows, m.copied, m.copied / 1e6, m.cap);
        }
        System.out.println("heap: comparisons to build a heap of 1,000,000 Integers, and to poll it empty:");
        Random r = new Random(77);
        for (String order : new String[] { "random", "ascending", "descending" }) {
            int n = 1_000_000; Integer[] v = new Integer[n]; for (int i = 0; i < n; i++) v[i] = order.equals("random") ? r.nextInt() : order.equals("ascending") ? i : n - i;
            MiniHeap one = new MiniHeap(16); for (Integer x : v) one.offer(x); long offers = one.compares;
            MiniHeap all = new MiniHeap(n); System.arraycopy(v, 0, all.q, 0, n); all.n = n; all.heapify(); long heapify = all.compares;
            all.compares = 0; long prev = Long.MIN_VALUE; boolean sorted = true; while (all.n > 0) { long x = all.poll(); sorted &= x >= prev; prev = x; }
            System.out.printf("  %-10s n offers %,11d (%.2f per element); heapify %,10d (%.2f); polling all %,11d (%.1f per poll, log2 n = 19.9); polled in order: %b%n", order, offers, offers / 1e6, heapify, heapify / 1e6, all.compares, all.compares / 1e6, sorted);
        }
        PriorityQueue<Integer> show = new PriorityQueue<>(List.of(5, 3, 8, 1, 9, 2)); List<Integer> polled = new ArrayList<>(); PriorityQueue<Integer> copy = new PriorityQueue<>(show); while (!copy.isEmpty()) polled.add(copy.poll());
        System.out.println("iteration is heap order, not sorted: new PriorityQueue<>(List.of(5, 3, 8, 1, 9, 2)) prints " + show + "; polling gives " + polled);
        List<Integer> nums = new ArrayList<>(List.of(10, 20, 30, 40)); nums.remove(1); List<Integer> nums2 = new ArrayList<>(List.of(10, 20, 30, 40)); nums2.remove(Integer.valueOf(1)); nums2.remove(Integer.valueOf(30));
        System.out.println("remove(int) vs remove(Object) on [10, 20, 30, 40]: remove(1) -> " + nums + "; remove(Integer.valueOf(1)) then remove(Integer.valueOf(30)) -> " + nums2);
        System.out.println("removing inside a for-each loop:");
        for (String what : new String[] { "ArrayList, remove the 2nd element", "ArrayList, remove the 2nd-to-last", "ArrayDeque, remove the 2nd element", "ArrayDeque, remove the 2nd-to-last", "PriorityQueue, remove the 2nd element" }) {
            Collection<Integer> c = what.startsWith("ArrayList") ? new ArrayList<>(List.of(1, 2, 3, 4, 5)) : what.startsWith("ArrayDeque") ? new ArrayDeque<>(List.of(1, 2, 3, 4, 5)) : new PriorityQueue<>(List.of(1, 2, 3, 4, 5));
            Integer victim = what.endsWith("2nd element") ? 2 : 4; String res;
            try { for (Integer x : c) if (x.equals(victim)) c.remove(x); res = "no exception, left " + c; } catch (ConcurrentModificationException e) { res = "ConcurrentModificationException"; }
            System.out.printf("  %-38s %s%n", what, res);
        }
        List<Integer> fixed = Arrays.asList(1, 2, 3); String r1, r2, r3;
        try { fixed.add(4); r1 = "added"; } catch (UnsupportedOperationException e) { r1 = "UnsupportedOperationException"; }
        fixed.set(0, 9); try { List.of(1, 2).set(0, 9); r2 = "set"; } catch (UnsupportedOperationException e) { r2 = "UnsupportedOperationException"; }
        try { List.of(1, null); r3 = "ok"; } catch (NullPointerException e) { r3 = "NullPointerException"; }
        System.out.println("Arrays.asList(1, 2, 3).add(4): " + r1 + "; its set(0, 9) works: " + fixed + "; List.of(1, 2).set(0, 9): " + r2 + "; List.of(1, null): " + r3);
        List<Integer> base = new ArrayList<>(List.of(1, 2, 3, 4, 5)), view = base.subList(1, 4); view.clear(); String r4; base.add(6);
        try { view.size(); r4 = "ok"; } catch (ConcurrentModificationException e) { r4 = "ConcurrentModificationException"; }
        System.out.println("subList(1, 4).clear() on [1..5] leaves " + base.subList(0, 2) + " then base.add(6); using the old view afterwards: " + r4);
    }
}
```

Real output (JDK 21):

```text
capacity as elements are added one at a time (up to 2,000):
  new ArrayList<>():     0 10 15 22 33 49 73 109 163 244 366 549 823 1234 1851 2776
  new ArrayList<>(0):    0 1 2 3 4 6 9 13 19 28 42
  new ArrayDeque<>():    17 36 74 111 166 249 373 559 838 1257 1885 2827
  new PriorityQueue<>(): 11 24 50 102 153 229 343 514 771 1156 1734 2601
ArrayList: 1,000 random runs, 243,248 operations (add, addAll, remove, ensureCapacity, trimToSize, clear; three constructors): 0 disagreements in capacity or contents
ArrayDeque: 1,000 random runs, 252,659 operations at both ends: 0 disagreements in the array, head or tail
PriorityQueue: 1,000 random runs (built from a collection, then offer, poll, remove(Object)), 249,392 operations: 0 disagreements in the heap array
cost of growing to 1,000,000 elements (MiniList, which agreed with ArrayList above):
  new ArrayList<>()           30 grows, 2,430,972 elements copied (2.43 per element added), final capacity 1,215,487
  new ArrayList<>(1_000_000)   0 grows,         0 elements copied (0.00 per element added), final capacity 1,000,000
heap: comparisons to build a heap of 1,000,000 Integers, and to poll it empty:
  random     n offers   2,277,393 (2.28 per element); heapify  1,879,979 (1.88); polling all  34,913,219 (34.9 per poll, log2 n = 19.9); polled in order: true
  ascending  n offers     999,999 (1.00 per element); heapify    999,999 (1.00); polling all  35,001,437 (35.0 per poll, log2 n = 19.9); polled in order: true
  descending n offers  17,951,445 (17.95 per element); heapify  1,999,974 (2.00); polling all  35,692,095 (35.7 per poll, log2 n = 19.9); polled in order: true
iteration is heap order, not sorted: new PriorityQueue<>(List.of(5, 3, 8, 1, 9, 2)) prints [1, 3, 2, 5, 9, 8]; polling gives [1, 2, 3, 5, 8, 9]
remove(int) vs remove(Object) on [10, 20, 30, 40]: remove(1) -> [10, 30, 40]; remove(Integer.valueOf(1)) then remove(Integer.valueOf(30)) -> [10, 20, 40]
removing inside a for-each loop:
  ArrayList, remove the 2nd element      ConcurrentModificationException
  ArrayList, remove the 2nd-to-last      no exception, left [1, 2, 3, 5]
  ArrayDeque, remove the 2nd element     no exception, left [1, 3, 4, 5]
  ArrayDeque, remove the 2nd-to-last     ConcurrentModificationException
  PriorityQueue, remove the 2nd element  ConcurrentModificationException
Arrays.asList(1, 2, 3).add(4): UnsupportedOperationException; its set(0, 9) works: [9, 2, 3]; List.of(1, 2).set(0, 9): UnsupportedOperationException; List.of(1, null): NullPointerException
subList(1, 4).clear() on [1..5] leaves [1, 5] then base.add(6); using the old view afterwards: ConcurrentModificationException
```

What it shows:
- **The growth sequences:**
  - ArrayList: 0 → 10 → 15 → 22 → 33 …, each step old + old / 2.
  - `new ArrayList<>(0)`: 0 → 1 → 2 → 3 → 4 → 6 …, because it starts from a real empty array, not the lazy default one.
  - ArrayDeque starts at 17 (16 slots usable plus the empty one) and goes 36, 74, 111. PriorityQueue starts at 11 and goes 24, 50, 102, 153.
- **Agreement:** 0 disagreements over 243,248, 252,659 and 249,392 random operations. Every capacity, every array slot, `head`, `tail` and the heap array matched my copies after every single operation.
- **Growth costs:** 1,000,000 adds to `new ArrayList<>()` took 30 grows and copied 2,430,972 elements, 2.43 per element added, and left a capacity of 1,215,487: 215,487 empty slots, 17.7% of the array. Presized: 0 grows, 0 copies.
- **Heap comparisons for 1,000,000 Integers:**
  - **Offering one at a time** took 2.28 comparisons per element for random input, 1.00 for ascending input (each new element is already larger than its parent), and 17.95 for descending input (each new element climbs to the root).
  - **Heapify** took 1.88, 1.00 and 2.00 per element: never more than 2, whatever the order.
  - **Polling all** took about 35 comparisons per poll, under 2 × log₂ n = 39.8, and gave sorted order every time.
- **Iteration order:** `new PriorityQueue<>(List.of(5, 3, 8, 1, 9, 2))` prints `[1, 3, 2, 5, 9, 8]`, the heap array. Only `poll` gives sorted order.
- **`remove(1)` on a `List<Integer>`** removes index 1 (the 20). `remove(Integer.valueOf(1))` looks for the value 1, finds none and changes nothing; `remove(Integer.valueOf(30))` removes the 30.
- **Removing inside for-each:**
  - **ArrayList:** removing the 2nd of 5 throws. Removing the 2nd-to-last doesn't, and silently skips the last element: after the removal the size is 4 and the cursor is 4, so `hasNext()` is false and 5 is never visited.
  - **PriorityQueue:** throws.
  - **ArrayDeque:** the opposite of ArrayList (section 6).
- **Views and fixed lists:** `Arrays.asList` is fixed-size but writable (`set` works, `add` throws); `List.of` is immutable and rejects `null`; a `subList` view is invalid after the base list changes size.

## 4. Speed, timed
> **In one line:** presizing halves the cost of adds, `remove(0)` on an ArrayList is hundreds of times slower than a deque, LinkedList `get(i)` walks the list, and sorting beats a PriorityQueue when you need everything in order.
>
> **Picture:** timing the locker moves with a stopwatch.

```java
import java.util.*;
import java.util.function.LongSupplier;

public class ListsBench {                                                       // each case: one untimed warm-up, then the median of 5 timed runs
    static long sink;
    static double median(LongSupplier run, double per) { run.getAsLong(); double[] t = new double[5]; for (int i = 0; i < 5; i++) { long t0 = System.nanoTime(); sink += run.getAsLong(); t[i] = (System.nanoTime() - t0) / per; } Arrays.sort(t); return t[2]; }
    public static void main(String[] a) {
        int N = 1_000_000; Integer[] box = new Integer[N]; Random r = new Random(1); for (int i = 0; i < N; i++) box[i] = r.nextInt();
        double addDef = median(() -> { ArrayList<Integer> l = new ArrayList<>(); for (Integer x : box) l.add(x); return l.size(); }, N);
        double addPre = median(() -> { ArrayList<Integer> l = new ArrayList<>(N); for (Integer x : box) l.add(x); return l.size(); }, N);
        double addDq = median(() -> { ArrayDeque<Integer> d = new ArrayDeque<>(); for (Integer x : box) d.addLast(x); return d.size(); }, N);
        double addLl = median(() -> { LinkedList<Integer> l = new LinkedList<>(); for (Integer x : box) l.add(x); return l.size(); }, N);
        System.out.printf("add 1,000,000: ArrayList %.1f ns, presized ArrayList %.1f ns, ArrayDeque %.1f ns, LinkedList %.1f ns per add%n", addDef, addPre, addDq, addLl);
        int M = 10_000; ArrayList<Integer> al = new ArrayList<>(Arrays.asList(box).subList(0, M)); LinkedList<Integer> ll = new LinkedList<>(al); int[] idx = new int[100_000]; for (int i = 0; i < idx.length; i++) idx[i] = r.nextInt(M);
        double getA = median(() -> { long s = 0; for (int i : idx) s += al.get(i); return s; }, idx.length);
        double getL = median(() -> { long s = 0; for (int i = 0; i < 10_000; i++) s += ll.get(idx[i]); return s; }, 10_000);
        System.out.printf("get(random index) in 10,000 elements: ArrayList %.1f ns, LinkedList %,.0f ns%n", getA, getL);
        int Q = 100_000;
        double qA = median(() -> { ArrayList<Integer> l = new ArrayList<>(Arrays.asList(box).subList(0, Q)); long s = 0; while (!l.isEmpty()) s += l.remove(0); return s; }, 1e6);
        double qD = median(() -> { ArrayDeque<Integer> d = new ArrayDeque<>(Arrays.asList(box).subList(0, Q)); long s = 0; while (!d.isEmpty()) s += d.pollFirst(); return s; }, 1e6);
        double qL = median(() -> { LinkedList<Integer> l = new LinkedList<>(Arrays.asList(box).subList(0, Q)); long s = 0; while (!l.isEmpty()) s += l.pollFirst(); return s; }, 1e6);
        System.out.printf("drain 100,000 from the front: ArrayList.remove(0) %.2f ms, ArrayDeque.pollFirst %.2f ms, LinkedList.pollFirst %.2f ms%n", qA, qD, qL);
        double pq = median(() -> { PriorityQueue<Integer> p = new PriorityQueue<>(); for (Integer x : box) p.offer(x); long s = 0; while (!p.isEmpty()) s += p.poll(); return s; }, 1e6);
        double pqH = median(() -> { PriorityQueue<Integer> p = new PriorityQueue<>(Arrays.asList(box)); long s = 0; while (!p.isEmpty()) s += p.poll(); return s; }, 1e6);
        double srt = median(() -> { Integer[] c = box.clone(); Arrays.sort(c); return c[0]; }, 1e6);
        System.out.printf("1,000,000 random Integers in order: PriorityQueue offer all + poll all %.1f ms, built from the collection + poll all %.1f ms, Arrays.sort %.1f ms%n", pq, pqH, srt);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
add 1,000,000: ArrayList 15.3 ns, presized ArrayList 7.2 ns, ArrayDeque 13.2 ns, LinkedList 129.3 ns per add
get(random index) in 10,000 elements: ArrayList 4.5 ns, LinkedList 3,268 ns
drain 100,000 from the front: ArrayList.remove(0) 344.82 ms, ArrayDeque.pollFirst 1.47 ms, LinkedList.pollFirst 1.53 ms
1,000,000 random Integers in order: PriorityQueue offer all + poll all 443.5 ms, built from the collection + poll all 425.2 ms, Arrays.sort 239.0 ms
```

- **The setup:** 1,000,000 pre-boxed random `Integer`s, so boxing isn't timed. Each case runs once untimed, then 5 times, and the median is printed. Over 7 runs (the 6 below and the pasted one):
  - **Add 1,000,000:** ArrayList 15.2–19.9 ns, presized 7.2–8.1 ns, ArrayDeque 11.2–13.2 ns, LinkedList 10.7–129.3 ns per add. Presizing was faster than growing in every run.
  - **`get(random index)` in 10,000 elements:** ArrayList 4.0–7.8 ns, LinkedList 3,268–3,580 ns. LinkedList walks from the nearer end, up to 5,000 nodes.
  - **Drain 100,000 from the front:** `ArrayList.remove(0)` 323.60–357.54 ms, `ArrayDeque.pollFirst` 1.27–1.47 ms, `LinkedList.pollFirst` 1.44–3.62 ms. Each `remove(0)` shifts every remaining element: about 5 × 10⁹ element moves in total (n² / 2).
  - **1,000,000 Integers in order:** PriorityQueue offer and poll 426.2–462.2 ms, built from the collection then polled 419.3–443.3 ms, `Arrays.sort` 230.2–296.1 ms. The sort was faster in every run.
- **LinkedList's add varied the most** (10.7–129.3 ns). As I know it, each add allocates a 24-byte node, so the time depends on the garbage collector more than the others do.
- **Why arrays win:** consecutive elements sit in consecutive memory, so the CPU reads them a cache line at a time and prefetches the next. A linked list's nodes are wherever they were allocated.

## 5. Patterns in production practice
> **In one line:** presize when you know n, use ArrayDeque for queues and stacks, use PriorityQueue for "the next smallest" and sort when you need everything.
>
> **Picture:** the locker room's posted rules.

- **Presize:** `new ArrayList<>(n)` when n is known (a result set's row count, a batch size). For a temporary list built and thrown away, the default is fine.
- **Queues and stacks:** `ArrayDeque` (`offer`/`poll` for FIFO, `push`/`pop` for LIFO), not `LinkedList` and not the legacy `Stack`. It rejects `null` elements, because `null` means "empty" in `poll`.
- **Top-k:** a PriorityQueue of size k (a min-heap of the k largest so far): O(n log k), with k elements of memory.
- **Scheduling by time:** a PriorityQueue ordered by due time (as I know it, `ScheduledThreadPoolExecutor` uses its own heap). To change a priority, remove and re-add, because `remove(Object)` is O(n) to find the element.
- **Bulk build:** `new PriorityQueue<>(collection)` heapifies in O(n); but if you need every element in order, sort.
- **Shrinking:** lists never shrink by themselves. After a large one-off batch, `trimToSize()` or simply a new list, if memory matters.
- **Thread safety:** none of the three is thread-safe. Use `ArrayBlockingQueue`, `ConcurrentLinkedDeque`, `PriorityBlockingQueue` or `CopyOnWriteArrayList` for their concurrent roles.

## 6. Java built-ins used today, explained
> **In one line:** the growth helpers, `System.arraycopy`, the modCount check, and reflection with `--add-opens`.
>
> **Picture:** the locker room's tools.

- **`Arrays.copyOf(array, newLength)`:** allocates and copies; this is the "grow" step, O(old length).
- **`System.arraycopy`:** shifts elements inside one array (`remove(i)`, `add(i, x)`, and the deque's wrap-around move when it grows). It is handled correctly even when source and destination overlap.
- **`ArraysSupport.newLength`** (internal, as I know it): computes old + max(minimum growth, preferred growth) and guards against overflow near `Integer.MAX_VALUE`.
- **`modCount`:** `ArrayList` and `PriorityQueue` count structural changes. Their iterators remember the count and throw when it differs, which is what for-each hit.
- **ArrayDeque's iterator,** as I read the JDK source, has no `modCount`. It notices a change only when the slot it expects to read next was emptied or moved, so whether a removal is caught depends on where it happened. That matches the two rows in section 3, but I haven't traced the source line by line here.
- **`Field.setAccessible(true)`** on a `java.base` class needs `--add-opens java.base/java.util=ALL-UNNAMED`. Without it, JDK 17 and later refuse with `InaccessibleObjectException`, which is the strong encapsulation of the JDK's internals.
- **`Iterator.remove()` and `removeIf`:** the safe ways to remove while iterating.

## 7. Common mistakes
> **In one line:** each of these appeared in today's output or in production code I have seen described.
>
> **Picture:** the ways lockers got lost.

1. **Using `ArrayList.remove(0)` as a queue:** hundreds of times slower than `ArrayDeque.pollFirst` for 100,000 elements.
2. **`list.remove(i)` with an `int` when you meant the value:** `remove(1)` removed the 20.
3. **Removing in a for-each loop:** an exception, or, worse, a silently skipped element (ArrayList, 2nd-to-last).
4. **Printing a PriorityQueue to "see the order":** `[1, 3, 2, 5, 9, 8]` is heap order.
5. **Changing an element's priority while it is in the queue:** the heap isn't re-sifted, so `poll` returns the wrong element. Remove it, change it, re-add it.
6. **`LinkedList.get(i)` in a loop:** O(n) per call; 3,268–3,580 ns at 10,000 elements.
7. **`Arrays.asList(...).add(x)`:** `UnsupportedOperationException`. Copy into `new ArrayList<>(...)` first.
8. **Holding a `subList` across changes to the base list:** `ConcurrentModificationException`.
9. **Expecting `new ArrayList<>(0)` to behave like `new ArrayList<>()`:** it grows 1, 2, 3, 4, 6, which means more copies for small lists.
10. **Sharing them between threads without a lock:** lost elements and corrupted size.

## 8. Every-corner checklist
> **In one line:** tick each before you say "done".
>
> **Picture:** the inspector's form.

- [ ] Known size: presized (`new ArrayList<>(n)`, `new ArrayDeque<>(n)`, `new PriorityQueue<>(n, cmp)`).
- [ ] No `remove(0)` or `add(0, x)` on an ArrayList in a loop.
- [ ] `remove(int)` vs `remove(Object)` checked for `List<Integer>`.
- [ ] Removal while iterating via `Iterator.remove` or `removeIf`.
- [ ] PriorityQueue: a consistent comparator; elements not mutated while queued; order read with `poll`, not iteration.
- [ ] No `null` in ArrayDeque or PriorityQueue (both throw `NullPointerException`).
- [ ] Immutable lists where callers shouldn't change them (`List.copyOf`, `List.of`).
- [ ] Concurrency: a concurrent collection or a lock.
- [ ] Very large lists: memory measured (array of references plus the objects themselves).

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the locker room's FAQ.

1. **How does ArrayList grow?** By half: new = old + old / 2, starting at 10 for `new ArrayList<>()`. Copies total about twice the final capacity, so add is amortized O(1).
2. **Why 1.5 and not 2?** Less unused space (at most a third of the array right after growth), at the cost of more frequent copies. As I know it, some argue it also lets freed blocks be reused by later growth, which doubling never allows; I didn't measure that.
3. **ArrayList or LinkedList?** Almost always ArrayList (or ArrayDeque for queues): random access in nanoseconds, cache-friendly scans. LinkedList wins only for many inserts in the middle through an iterator you already hold.
4. **How does ArrayDeque work?** A circular array with head and tail, one slot always empty; both ends are O(1), and it grows like a list when full, moving the wrapped part to the new end.
5. **How does PriorityQueue work?** A binary min-heap in an array; offer sifts up, poll moves the last element to the root and sifts down, both O(log n); peek is O(1); remove(Object) is O(n).
6. **Why is heapify O(n)?** Most nodes are near the bottom and sift down only a level or two; the sum is under 2n comparisons (1.88n for random input, 2.00n at worst here).
7. **Why ConcurrentModificationException?** The iterator saw a structural change it didn't make; use `Iterator.remove` or `removeIf`.
8. **Top 10 of a billion numbers?** A min-heap of size 10: replace the root when a larger number arrives; O(n log 10), 10 elements of memory.

## 10. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the locker room's incident log.

1. **"A batch job's CPU went up 100× after a refactor."** Look for `remove(0)` or `add(0, x)` on an ArrayList, or `get(i)` on a LinkedList, inside a loop.
2. **"The scheduler sometimes runs a later job first."** A job's due time was changed while it was in the PriorityQueue, or the comparator is inconsistent (for example, it subtracts timestamps and overflows).
3. **"Heap dumps show lists with millions of empty slots."** Large one-off lists kept alive; trim or rebuild them, or don't keep them.
4. **"An occasional `ArrayIndexOutOfBoundsException` from `ArrayList.add`."** Two threads adding without a lock: one grew the array while the other wrote past the old end.
5. **"A report skips the last row now and then."** Removal inside a for-each loop that happened to remove the 2nd-to-last element.

## 11. Practice tasks and quick revision
> **In one line:** the pocket card, then the practice set.
>
> **Picture:** three locker rows on one card.

- ArrayList: grows by half from 10; `get` O(1), append amortized O(1), insert or remove inside O(n). Presize when n is known.
- ArrayDeque: circular, one slot empty, both ends O(1); the queue and the stack of choice; no nulls.
- PriorityQueue: an array heap; offer and poll O(log n), peek O(1), heapify O(n), iteration not sorted.
- Fail-fast iterators are best effort: removal can throw, or silently skip.
- Practice: [day-77-practice-problems.md](day-77-practice-problems.md): 12 problems on growth, shifting, circular buffers, heaps and iterator rules.
