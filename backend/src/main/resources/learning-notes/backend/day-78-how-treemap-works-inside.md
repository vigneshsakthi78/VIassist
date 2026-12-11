# Backend Day 78: How TreeMap Works Inside (a red-black tree of 40-byte entries: every put walks down by compareTo and then recolours or rotates at most twice; removal copies the successor in; height stays under 2 log₂(n + 1); views like subMap are live windows on the same tree; a copy of its rules agreed with the real TreeMap node for node, colour for colour, in 441,151 random operations)

**Goal:**
- Know what `TreeMap` (and `TreeSet`, which is a `TreeMap` with dummy values) does inside, so you can explain its O(log n) costs, choose it over `HashMap` for the right reasons, and avoid the comparator traps.
- Rebuild its red-black rules small enough to read, prove they match the real class node by node, then measure what the rules predict: heights, rotations, and the cost against `HashMap` and a sorted array.
- Ready for: "How does TreeMap work?", "What is a red-black tree and why is it balanced?", "TreeMap or HashMap?", "How do floorKey and subMap work?", "Why does my TreeSet drop elements?", "What happens if a key changes after insertion?".

**Run:** `java --add-opens java.base/java.util=ALL-UNNAMED TreeLab.java` on JDK 21 (about 4 s). The flag lets the program read `TreeMap`'s private nodes by reflection; without it the program stops with an `IllegalStateException`. The timed part: `javac TreeLab.java TreeBench.java && java -Xmx2g TreeBench` (about 15 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `TreeLab` printed the same output on 6 runs (md5 `98ffda4b`), and the pasted output is a 7th. Its random runs come from seeded `Random`s.
- **Reading private fields:** `TreeMap.root` and `TreeMap.Entry`'s `key`, `left`, `right` and `color` (`true` means black) are private to `java.base`. The `--add-opens` flag (a standard JVM option, nothing installed) opens `java.util` to the program. Field names are JDK internals that can change between versions; these are JDK 21's.
- **My copy** (`Rb`) follows `TreeMap`'s insert fix-up, its delete-by-successor and its delete fix-up as I know them from the JDK source. 400 random runs compare the whole tree, every key with its colour in pre-order, with the real `TreeMap` **after every operation**: 0 disagreements in 441,151 operations, and the red-black rules held after every one.
- `TreeBench` times each case once untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). Its memory line counts the bytes the building thread allocated (`com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes`, a HotSpot API), which came out the same in all 7 runs.
- What I say about the JDK source, object layouts, CPU caches and other libraries is as I know it; the programs show only what their outputs show.
- **What I changed after a run:**
  - **Two demonstrations didn't demonstrate.** The overflowing comparator `(x, y) -> x - y` first got 7 keys that it happened to order correctly, and my "mutated key" example changed the root's key, which a search still finds first. I changed the keys so that the overflow matters, and mutated a leaf instead. The lesson shows what they do now, including something I didn't expect: the broken comparator still found all 5 keys (section 3).
  - **My first memory measurement was wrong.** It used `totalMemory − freeMemory` after `System.gc()` and reported 22.2 bytes per `TreeMap` entry in every run, which is impossible for an object with 5 references. The thread's allocation counter gives 39,995,728 bytes for 999,892 entries, exactly 40 per entry plus 48 for the map object; I now report that.
- It builds on backend [Day 51](day-51-collections-and-streams.md) (collections), [Day 74](day-74-sorting-and-comparators.md) (comparators), [Day 76](day-76-how-hashmap-works-inside.md) (HashMap inside, including its tree bins) and [Day 77](day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md) (the same approach for the array-backed collections).

---

## 1. Simple explanation
> **In one line:** a TreeMap is a binary search tree that keeps itself balanced by colouring nodes red or black and rotating a few of them after each change, so every lookup walks at most about 2 log₂ n nodes.
>
> **Picture:** a family tree of keys, smaller to the left, larger to the right; a rule about colours stops any branch from growing much longer than another, and a rotation is lifting a child up and pushing its parent down.

- **Lookup:** start at the root, compare, go left or right, repeat. O(height).
- **Insert:** walk down to an empty spot, add a red node, then fix any red-red pair by recolouring up the tree or by one or two rotations.
- **Remove:** a node with two children swaps in its successor's key (the smallest key on its right) and the successor's node is removed instead, then a fix-up restores the colours.
- **Order for free:** an in-order walk visits keys sorted, so `firstKey`, `floorKey`, `subMap` and iteration are all walks in the same tree.

## 2. Key definitions
> **In one line:** the red-black rules, rotations, the successor, and views.
>
> **Picture:** the rules every node in the family tree must keep.

- **Red-black rules:** (1) every node is red or black; (2) the root is black; (3) a red node has no red child; (4) every path from a node down to an empty child passes the same number of black nodes (its **black height**).
- **Why balanced:** by rule 4 the shortest root-to-leaf path is all black, and by rule 3 the longest alternates red and black, so no path is more than twice another: the height is at most 2 log₂(n + 1).
- **Rotation:** a local rearrangement of three links that keeps the in-order sequence; left rotation lifts a node's right child above it.
- **Successor:** the next larger key: the leftmost node of the right subtree, or else the first ancestor reached from its left.
- **Comparator consistency:** a `TreeMap` considers two keys the same when `compare` returns 0, whatever `equals` says.
- **View:** `headMap`, `tailMap`, `subMap`, `descendingMap` and `keySet` are not copies but windows onto the same tree with bounds.
- **Entry layout (JDK 21, as I know it):** key, value, left, right, parent and a boolean colour: 40 bytes with compressed references, measured in section 4.

## 3. The program: the rules rebuilt, then compared with the real class
> **In one line:** read the real tree, replay 400 random runs against my copy, then measure heights and rotations and show the views and the comparator traps.
>
> **Picture:** an inspector holding a photo of the real tree next to a hand-drawn copy after every move.

```java
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.util.*;

public class TreeLab {                                                          // TreeMap's red-black tree: my copy of its rules, compared node by node with the real one
    static final Field ROOT, KEY, LEFT, RIGHT, COLOR;                           // JDK 21 internals: TreeMap.root and TreeMap.Entry's key, left, right, color (true = BLACK)
    static {
        try {
            ROOT = TreeMap.class.getDeclaredField("root"); Class<?> e = Class.forName("java.util.TreeMap$Entry");
            KEY = e.getDeclaredField("key"); LEFT = e.getDeclaredField("left"); RIGHT = e.getDeclaredField("right"); COLOR = e.getDeclaredField("color");
            for (Field f : new Field[] { ROOT, KEY, LEFT, RIGHT, COLOR }) f.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException ex) { throw new IllegalStateException("run with --add-opens java.base/java.util=ALL-UNNAMED", ex); }
    }
    static Object f(Field fl, Object o) { try { return fl.get(o); } catch (IllegalAccessException ex) { throw new IllegalStateException(ex); } }
    static void shape(Object n, StringBuilder sb) {                             // pre-order: key, B or R, then both subtrees; '.' for null
        if (n == null) { sb.append('.'); return; }
        sb.append(f(KEY, n)).append((Boolean) f(COLOR, n) ? 'B' : 'R').append('('); shape(f(LEFT, n), sb); sb.append(','); shape(f(RIGHT, n), sb); sb.append(')');
    }
    static String shape(TreeMap<Integer, ?> t) { StringBuilder sb = new StringBuilder(); shape(f(ROOT, t), sb); return sb.toString(); }
    static int height(Object n) { return n == null ? 0 : 1 + Math.max(height(f(LEFT, n)), height(f(RIGHT, n))); }

    static final class Rb {                                                     // the rules as I know them from TreeMap's source: insert fix-up, delete by successor, delete fix-up
        static final boolean RED = false, BLACK = true;
        static final class N { int key; N left, right, parent; boolean color = BLACK; N(int k, N p) { key = k; parent = p; } }
        N root; int size; long rotations, recolours;
        static boolean colorOf(N p) { return p == null ? BLACK : p.color; }
        static N parentOf(N p) { return p == null ? null : p.parent; }
        static N leftOf(N p) { return p == null ? null : p.left; }
        static N rightOf(N p) { return p == null ? null : p.right; }
        void setColor(N p, boolean c) { if (p != null) { if (p.color != c) recolours++; p.color = c; } }
        void rotateLeft(N p) { if (p == null) return; rotations++; N r = p.right; p.right = r.left; if (r.left != null) r.left.parent = p; r.parent = p.parent;
            if (p.parent == null) root = r; else if (p.parent.left == p) p.parent.left = r; else p.parent.right = r; r.left = p; p.parent = r; }
        void rotateRight(N p) { if (p == null) return; rotations++; N l = p.left; p.left = l.right; if (l.right != null) l.right.parent = p; l.parent = p.parent;
            if (p.parent == null) root = l; else if (p.parent.right == p) p.parent.right = l; else p.parent.left = l; l.right = p; p.parent = l; }
        boolean put(int k) {
            if (root == null) { root = new N(k, null); size = 1; return true; }
            N t = root, parent; int c;
            do { parent = t; c = Integer.compare(k, t.key); if (c < 0) t = t.left; else if (c > 0) t = t.right; else return false; } while (t != null);
            N e = new N(k, parent); if (c < 0) parent.left = e; else parent.right = e; fixAfterInsertion(e); size++; return true;
        }
        void fixAfterInsertion(N x) {
            x.color = RED;
            while (x != null && x != root && x.parent.color == RED) {
                if (parentOf(x) == leftOf(parentOf(parentOf(x)))) {
                    N y = rightOf(parentOf(parentOf(x)));
                    if (colorOf(y) == RED) { setColor(parentOf(x), BLACK); setColor(y, BLACK); setColor(parentOf(parentOf(x)), RED); x = parentOf(parentOf(x)); }   // red uncle: recolour, move up
                    else { if (x == rightOf(parentOf(x))) { x = parentOf(x); rotateLeft(x); } setColor(parentOf(x), BLACK); setColor(parentOf(parentOf(x)), RED); rotateRight(parentOf(parentOf(x))); }
                } else {
                    N y = leftOf(parentOf(parentOf(x)));
                    if (colorOf(y) == RED) { setColor(parentOf(x), BLACK); setColor(y, BLACK); setColor(parentOf(parentOf(x)), RED); x = parentOf(parentOf(x)); }
                    else { if (x == leftOf(parentOf(x))) { x = parentOf(x); rotateRight(x); } setColor(parentOf(x), BLACK); setColor(parentOf(parentOf(x)), RED); rotateLeft(parentOf(parentOf(x))); }
                }
            }
            setColor(root, BLACK);
        }
        N find(int k) { N t = root; while (t != null) { int c = Integer.compare(k, t.key); if (c == 0) return t; t = c < 0 ? t.left : t.right; } return null; }
        static N successor(N t) { if (t.right != null) { N p = t.right; while (p.left != null) p = p.left; return p; } N p = t.parent, ch = t; while (p != null && ch == p.right) { ch = p; p = p.parent; } return p; }
        N first() { N p = root; if (p != null) while (p.left != null) p = p.left; return p; }
        N last() { N p = root; if (p != null) while (p.right != null) p = p.right; return p; }
        boolean remove(int k) { N p = find(k); if (p == null) return false; delete(p); return true; }
        void delete(N p) {
            size--;
            if (p.left != null && p.right != null) { N s = successor(p); p.key = s.key; p = s; }   // two children: copy the successor in, delete the successor's node
            N rep = p.left != null ? p.left : p.right;
            if (rep != null) {
                rep.parent = p.parent;
                if (p.parent == null) root = rep; else if (p == p.parent.left) p.parent.left = rep; else p.parent.right = rep;
                p.left = p.right = p.parent = null;
                if (p.color == BLACK) fixAfterDeletion(rep);
            } else if (p.parent == null) root = null;
            else {
                if (p.color == BLACK) fixAfterDeletion(p);                      // a black leaf: fix first, using it as a placeholder, then unlink it
                if (p.parent != null) { if (p == p.parent.left) p.parent.left = null; else if (p == p.parent.right) p.parent.right = null; p.parent = null; }
            }
        }
        void fixAfterDeletion(N x) {
            while (x != root && colorOf(x) == BLACK) {
                if (x == leftOf(parentOf(x))) {
                    N sib = rightOf(parentOf(x));
                    if (colorOf(sib) == RED) { setColor(sib, BLACK); setColor(parentOf(x), RED); rotateLeft(parentOf(x)); sib = rightOf(parentOf(x)); }
                    if (colorOf(leftOf(sib)) == BLACK && colorOf(rightOf(sib)) == BLACK) { setColor(sib, RED); x = parentOf(x); }
                    else { if (colorOf(rightOf(sib)) == BLACK) { setColor(leftOf(sib), BLACK); setColor(sib, RED); rotateRight(sib); sib = rightOf(parentOf(x)); }
                        setColor(sib, colorOf(parentOf(x))); setColor(parentOf(x), BLACK); setColor(rightOf(sib), BLACK); rotateLeft(parentOf(x)); x = root; }
                } else {
                    N sib = leftOf(parentOf(x));
                    if (colorOf(sib) == RED) { setColor(sib, BLACK); setColor(parentOf(x), RED); rotateRight(parentOf(x)); sib = leftOf(parentOf(x)); }
                    if (colorOf(rightOf(sib)) == BLACK && colorOf(leftOf(sib)) == BLACK) { setColor(sib, RED); x = parentOf(x); }
                    else { if (colorOf(leftOf(sib)) == BLACK) { setColor(rightOf(sib), BLACK); setColor(sib, RED); rotateLeft(sib); sib = leftOf(parentOf(x)); }
                        setColor(sib, colorOf(parentOf(x))); setColor(parentOf(x), BLACK); setColor(leftOf(sib), BLACK); rotateRight(parentOf(x)); x = root; }
                }
            }
            setColor(x, BLACK);
        }
        String shape() { StringBuilder sb = new StringBuilder(); shape(root, sb); return sb.toString(); }
        static void shape(N n, StringBuilder sb) { if (n == null) { sb.append('.'); return; } sb.append(n.key).append(n.color ? 'B' : 'R').append('('); shape(n.left, sb); sb.append(','); shape(n.right, sb); sb.append(')'); }
        String check() {                                                        // null if the red-black rules hold, else which rule broke
            if (colorOf(root) != BLACK) return "red root";
            int[] bh = { -1 }; return check(root, Long.MIN_VALUE, Long.MAX_VALUE, 0, bh);
        }
        static String check(N n, long lo, long hi, int blacks, int[] bh) {
            if (n == null) { if (bh[0] < 0) bh[0] = blacks; return bh[0] == blacks ? null : "black heights differ"; }
            if (n.key <= lo || n.key >= hi) return "order broken at " + n.key;
            if (n.color == RED && (colorOf(n.left) == RED || colorOf(n.right) == RED)) return "red node " + n.key + " with a red child";
            String l = check(n.left, lo, n.key, blacks + (n.color ? 1 : 0), bh); return l != null ? l : check(n.right, n.key, hi, blacks + (n.color ? 1 : 0), bh);
        }
        int height() { return h(root); } static int h(N n) { return n == null ? 0 : 1 + Math.max(h(n.left), h(n.right)); }
    }
    static double bound(int n) { return 2 * Math.log(n + 1) / Math.log(2); }

    public static void main(String[] a) {
        System.out.println("1. my copy against the real TreeMap: after every operation, the same keys, shape and colours");
        long ops = 0, bad = 0, ruleBreaks = 0; String firstBad = null; int[] kinds = new int[5];
        for (long seed = 1; seed <= 400; seed++) {
            Random r = new Random(seed * 0x9E3779B97F4A7C15L); TreeMap<Integer, Integer> real = new TreeMap<>(); Rb mine = new Rb(); int U = 5 + r.nextInt(300);
            for (int op = 0, n = 200 + r.nextInt(1_800); op < n; op++, ops++) {
                int k = r.nextInt(U), x = r.nextInt(10);
                if (x < 5) { real.put(k, op); mine.put(k); kinds[0]++; }
                else if (x < 8) { real.remove(k); mine.remove(k); kinds[1]++; }
                else if (x == 8) { if (!real.isEmpty()) { real.pollFirstEntry(); mine.delete(mine.first()); } kinds[2]++; }
                else { if (!real.isEmpty()) { real.pollLastEntry(); mine.delete(mine.last()); } kinds[3]++; }
                if (!shape(real).equals(mine.shape()) || real.size() != mine.size) { bad++; if (firstBad == null) firstBad = "seed " + seed + " op " + op; }
                if (mine.check() != null) ruleBreaks++;
            }
        }
        System.out.printf("   400 random runs, %,d operations (%,d puts, %,d removes, %,d pollFirst, %,d pollLast): %,d disagreements%s; red-black rules broken %,d times%n",
            ops, kinds[0], kinds[1], kinds[2], kinds[3], bad, firstBad == null ? "" : " (first " + firstBad + ")", ruleBreaks);
        System.out.println("2. heights: the red-black bound is 2 log2(n + 1); a plain binary search tree fed sorted keys has height n");
        for (String order : new String[] { "ascending", "random", "descending" }) {
            int n = 1_000_000; int[] keys = new int[n]; for (int i = 0; i < n; i++) keys[i] = order.equals("descending") ? n - i : i;
            if (order.equals("random")) { Random r = new Random(78); for (int i = n - 1; i > 0; i--) { int j = r.nextInt(i + 1), t = keys[i]; keys[i] = keys[j]; keys[j] = t; } }
            TreeMap<Integer, Integer> t = new TreeMap<>(); Rb mine = new Rb(); for (int k : keys) { t.put(k, k); mine.put(k); }
            System.out.printf("   %-10s 1,000,000 puts: height %d (bound %.1f, perfect balance %d); %,d rotations (%.3f per put), %,d recolourings; same shape as TreeMap: %b%n",
                order, height(f(ROOT, t)), bound(n), 32 - Integer.numberOfLeadingZeros(n), mine.rotations, mine.rotations / (double) n, mine.recolours, shape(t).equals(mine.shape()));
        }
        Rb del = new Rb(); for (int i = 0; i < 100_000; i++) del.put(i); long r0 = del.rotations; Random rr = new Random(7); int removed = 0;
        for (int i = 0; i < 100_000; i++) if (rr.nextBoolean()) { del.remove(i); removed++; }
        System.out.printf("   100,000 ascending puts, then %,d removes at random: %,d rotations for the removes (%.3f each), height %d, rules hold: %b%n", removed, del.rotations - r0, (del.rotations - r0) / (double) removed, del.height(), del.check() == null);
        System.out.println("3. navigation and views");
        TreeMap<Integer, String> m = new TreeMap<>(); for (int k : new int[] { 10, 20, 30, 40, 50 }) m.put(k, "v" + k);
        System.out.printf("   keys %s: floorKey(25)=%s ceilingKey(25)=%s lowerKey(30)=%s higherKey(30)=%s floorKey(5)=%s%n", m.keySet(), m.floorKey(25), m.ceilingKey(25), m.lowerKey(30), m.higherKey(30), m.floorKey(5));
        System.out.printf("   headMap(30)=%s headMap(30, true)=%s tailMap(30)=%s subMap(20, 40)=%s descendingKeySet=%s%n", m.headMap(30).keySet(), m.headMap(30, true).keySet(), m.tailMap(30).keySet(), m.subMap(20, 40).keySet(), m.descendingKeySet());
        SortedMap<Integer, String> view = m.subMap(20, 40); m.put(25, "v25"); m.remove(30);
        String outside; try { view.put(45, "x"); outside = "accepted"; } catch (IllegalArgumentException e) { outside = "IllegalArgumentException: " + e.getMessage(); }
        System.out.printf("   the view subMap(20, 40) after put(25) and remove(30) on the map: %s; view.put(45) -> %s%n", view.keySet(), outside);
        System.out.printf("   pollFirstEntry()=%s, then firstKey()=%s, size %d%n", m.pollFirstEntry(), m.firstKey(), m.size());
        System.out.println("4. comparators decide equality");
        TreeSet<BigDecimal> tb = new TreeSet<>(List.of(new BigDecimal("1.0"), new BigDecimal("1.00"))); HashSet<BigDecimal> hb = new HashSet<>(List.of(new BigDecimal("1.0"), new BigDecimal("1.00")));
        System.out.printf("   BigDecimal 1.0 and 1.00: TreeSet size %d (compareTo says equal), HashSet size %d (equals says different)%n", tb.size(), hb.size());
        TreeMap<String, Integer> ci = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); ci.put("Apple", 1); ci.put("apple", 2); ci.put("APPLE", 3);
        System.out.printf("   CASE_INSENSITIVE_ORDER, put Apple=1, apple=2, APPLE=3: %s (the first key's spelling stays, the last value wins)%n", ci);
        Comparator<Integer> minus = (x, y) -> x - y;                            // overflows when x and y are far apart
        TreeMap<Integer, Integer> bad2 = new TreeMap<>(minus); int[] ks = { -2_000_000_000, 0, 2_000_000_000, 1_000_000_000, -1_000_000_000 }; for (int k : ks) bad2.put(k, k);
        int found = 0; for (int k : ks) if (bad2.containsKey(k)) found++;
        System.out.printf("   comparator (x, y) -> x - y, puts %s: containsKey finds %d of %d, but iteration %s, firstKey() %d, headMap(0) %s%n", Arrays.toString(ks), found, ks.length, bad2.keySet(), bad2.firstKey(), bad2.headMap(0).keySet());
        TreeMap<Integer, Integer> good = new TreeMap<>(Integer::compare); for (int k : ks) good.put(k, k);
        System.out.printf("   the same puts with Integer::compare: iteration %s, firstKey() %d, headMap(0) %s%n", good.keySet(), good.firstKey(), good.headMap(0).keySet());
        String npe; try { new TreeMap<String, Integer>().put(null, 1); npe = "accepted"; } catch (NullPointerException e) { npe = "NullPointerException"; }
        TreeMap<String, Integer> nf = new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder())); nf.put("b", 2); nf.put(null, 0); nf.put("a", 1);
        System.out.printf("   put(null) with natural ordering -> %s; with Comparator.nullsFirst -> %s%n", npe, nf);
        TreeMap<StringBuilder, Integer> mut = new TreeMap<>(); StringBuilder kb = new StringBuilder("c"); mut.put(new StringBuilder("m"), 1); mut.put(kb, 2); mut.put(new StringBuilder("x"), 3);
        kb.setLength(0); kb.append("z");                                         // a key changed after it was inserted
        System.out.printf("   a StringBuilder key changed from c to z after insertion: keys %s, containsKey(z) %b, containsKey(c) %b, size %d%n", mut.keySet(), mut.containsKey(new StringBuilder("z")), mut.containsKey(new StringBuilder("c")), mut.size());
    }
}
```

Real output (JDK 21):

```text
1. my copy against the real TreeMap: after every operation, the same keys, shape and colours
   400 random runs, 441,151 operations (220,604 puts, 132,140 removes, 44,268 pollFirst, 44,139 pollLast): 0 disagreements; red-black rules broken 0 times
2. heights: the red-black bound is 2 log2(n + 1); a plain binary search tree fed sorted keys has height n
   ascending  1,000,000 puts: height 37 (bound 39.9, perfect balance 20); 999,963 rotations (1.000 per put), 4,999,815 recolourings; same shape as TreeMap: true
   random     1,000,000 puts: height 25 (bound 39.9, perfect balance 20); 583,321 rotations (0.583 per put), 2,317,804 recolourings; same shape as TreeMap: true
   descending 1,000,000 puts: height 37 (bound 39.9, perfect balance 20); 999,963 rotations (1.000 per put), 4,999,815 recolourings; same shape as TreeMap: true
   100,000 ascending puts, then 49,972 removes at random: 15,521 rotations for the removes (0.311 each), height 20, rules hold: true
3. navigation and views
   keys [10, 20, 30, 40, 50]: floorKey(25)=20 ceilingKey(25)=30 lowerKey(30)=20 higherKey(30)=40 floorKey(5)=null
   headMap(30)=[10, 20] headMap(30, true)=[10, 20, 30] tailMap(30)=[30, 40, 50] subMap(20, 40)=[20, 30] descendingKeySet=[50, 40, 30, 20, 10]
   the view subMap(20, 40) after put(25) and remove(30) on the map: [20, 25]; view.put(45) -> IllegalArgumentException: key out of range
   pollFirstEntry()=10=v10, then firstKey()=20, size 4
4. comparators decide equality
   BigDecimal 1.0 and 1.00: TreeSet size 1 (compareTo says equal), HashSet size 2 (equals says different)
   CASE_INSENSITIVE_ORDER, put Apple=1, apple=2, APPLE=3: {Apple=3} (the first key's spelling stays, the last value wins)
   comparator (x, y) -> x - y, puts [-2000000000, 0, 2000000000, 1000000000, -1000000000]: containsKey finds 5 of 5, but iteration [1000000000, 2000000000, -2000000000, -1000000000, 0], firstKey() 1000000000, headMap(0) []
   the same puts with Integer::compare: iteration [-2000000000, -1000000000, 0, 1000000000, 2000000000], firstKey() -2000000000, headMap(0) [-2000000000, -1000000000]
   put(null) with natural ordering -> NullPointerException; with Comparator.nullsFirst -> {null=0, a=1, b=2}
   a StringBuilder key changed from c to z after insertion: keys [z, m, x], containsKey(z) false, containsKey(c) false, size 3
```

What it shows:
- **Agreement:** 0 disagreements over 441,151 operations (220,604 puts, 132,140 removes, 44,268 `pollFirstEntry` and 44,139 `pollLastEntry`), comparing every key and every colour, and the four rules were never broken.
- **Heights for 1,000,000 keys:** 37 for ascending or descending puts and 25 for random ones, against a bound of 39.9 and 20 for a perfectly balanced tree. A plain binary search tree fed sorted keys would be a linked list of height 1,000,000. Ascending input is the worst case for the red-black tree too, but only by a constant factor.
- **Work per change:** ascending puts cost exactly one rotation each after the first few (999,963 for 1,000,000) and about 5 recolourings; random puts 0.583 rotations each. Removes of half of 100,000 keys cost 0.311 rotations each. An insert does at most 2 rotations and a delete at most 3, as I know the theory; recolouring can travel up the tree, but it is cheap.
- **Navigation:** for keys 10 to 50, `floorKey(25)` is 20 and `ceilingKey(25)` is 30; `lowerKey` and `higherKey` are strict; `floorKey(5)` is `null`. `headMap(30)` excludes 30 and `headMap(30, true)` includes it.
- **Views are live:** after `put(25)` and `remove(30)` on the map, the earlier `subMap(20, 40)` showed `[20, 25]`; putting 45 into it threw `IllegalArgumentException: key out of range`.
- **Comparators decide equality:**
  - `BigDecimal` 1.0 and 1.00: a `TreeSet` keeps 1 (they compare equal), a `HashSet` keeps 2 (they are not `equals`).
  - With `CASE_INSENSITIVE_ORDER`, three spellings of "apple" became one entry `{Apple=3}`: the key from the first put, the value from the last.
- **An overflowing comparator:** `(x, y) -> x - y` with keys of ±1 and ±2 billion iterated as `[1000000000, 2000000000, -2000000000, -1000000000, 0]`; `firstKey()` returned 1,000,000,000 and `headMap(0)` was empty. What I didn't expect: `containsKey` still found all 5. A lookup repeats the same wrong comparisons that placed the key, so it lands on it; everything that relies on order is wrong. `Integer::compare` gives the right order.
- **null keys:** natural ordering throws `NullPointerException` on `put(null)`; `Comparator.nullsFirst` accepts it and sorts it first.
- **A key changed after insertion:** a `StringBuilder` key changed from "c" to "z" left the keys iterating as `[z, m, x]`, and neither `containsKey(z)` nor `containsKey(c)` found it, although the size is 3. The search for z goes right at m, but the node sits on the left.

## 4. Speed, timed
> **In one line:** HashMap is several times faster for single keys; TreeMap wins when you need order or ranges.
>
> **Picture:** walking down 25 floors of a building versus taking a lift straight to the right flat.

```java
import java.util.*;
import java.util.function.*;

public class TreeBench {                                                        // TreeMap against HashMap and a sorted array: puts, gets, ordered iteration, a range count, memory
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    static final com.sun.management.ThreadMXBean MX = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
    static long allocated() { return MX.getCurrentThreadAllocatedBytes(); }   // bytes this thread has allocated so far (HotSpot)
    public static void main(String[] a) {
        int n = 1_000_000; Random r = new Random(78); Integer[] keys = new Integer[n]; for (int i = 0; i < n; i++) keys[i] = r.nextInt();
        Integer[] probes = new Integer[n]; for (int i = 0; i < n; i++) probes[i] = keys[r.nextInt(n)];
        double tPut = median(() -> { TreeMap<Integer, Integer> t = new TreeMap<>(); long t0 = System.nanoTime(); for (Integer k : keys) t.put(k, k); sink += t.size(); return (System.nanoTime() - t0) / (double) n; });
        double hPut = median(() -> { HashMap<Integer, Integer> h = new HashMap<>(); long t0 = System.nanoTime(); for (Integer k : keys) h.put(k, k); sink += h.size(); return (System.nanoTime() - t0) / (double) n; });
        TreeMap<Integer, Integer> t = new TreeMap<>(); HashMap<Integer, Integer> h = new HashMap<>(); for (Integer k : keys) { t.put(k, k); h.put(k, k); }
        int[] sorted = t.keySet().stream().mapToInt(Integer::intValue).toArray();
        double tGet = median(() -> { long t0 = System.nanoTime(), s = 0; for (Integer k : probes) s += t.get(k); sink += s; return (System.nanoTime() - t0) / (double) n; });
        double hGet = median(() -> { long t0 = System.nanoTime(), s = 0; for (Integer k : probes) s += h.get(k); sink += s; return (System.nanoTime() - t0) / (double) n; });
        double aGet = median(() -> { long t0 = System.nanoTime(), s = 0; for (Integer k : probes) s += Arrays.binarySearch(sorted, k); sink += s; return (System.nanoTime() - t0) / (double) n; });
        double tIter = median(() -> { long t0 = System.nanoTime(), s = 0; for (Map.Entry<Integer, Integer> e : t.entrySet()) s += e.getKey(); sink += s; return (System.nanoTime() - t0) / 1e6; });
        double hSort = median(() -> { long t0 = System.nanoTime(); int[] ks = new int[h.size()]; int i = 0; for (Integer k : h.keySet()) ks[i++] = k; Arrays.sort(ks); sink += ks[0]; return (System.nanoTime() - t0) / 1e6; });
        int lo = -10_000_000, hi = lo + 42_949_673;                             // about 1% of the int range
        double tRange = median(() -> { long t0 = System.nanoTime(); int c = t.subMap(lo, hi).size(); sink += c; return (System.nanoTime() - t0) / 1e6; });
        double hRange = median(() -> { long t0 = System.nanoTime(); int c = 0; for (Integer k : h.keySet()) if (k >= lo && k < hi) c++; sink += c; return (System.nanoTime() - t0) / 1e6; });
        int inRange = t.subMap(lo, hi).size();
        long b0 = allocated(); TreeMap<Integer, Integer> t2 = new TreeMap<>(); for (Integer k : keys) t2.put(k, k); long tm = allocated() - b0; sink += t2.size();
        long b1 = allocated(); HashMap<Integer, Integer> h2 = new HashMap<>(); for (Integer k : keys) h2.put(k, k); long hm = allocated() - b1; sink += h2.size();
        System.out.printf("put 1,000,000 random Integers (%,d distinct): TreeMap %6.1f ns, HashMap %6.1f ns per put%n", t2.size(), tPut, hPut);
        System.out.printf("get a present key: TreeMap %6.1f ns, HashMap %6.1f ns, binary search in a sorted int[] %6.1f ns%n", tGet, hGet, aGet);
        System.out.printf("all keys in order: TreeMap iteration %6.2f ms; HashMap keys copied and sorted %6.2f ms%n", tIter, hSort);
        System.out.printf("count the %,d keys in a 1%% range: TreeMap subMap().size() %6.2f ms; HashMap scan %6.2f ms%n", inRange, tRange, hRange);
        System.out.printf("bytes allocated to build each map (the Integer objects already existed): TreeMap %,d (%.1f per entry), HashMap %,d (%.1f per entry, every table it outgrew included)%n", tm, tm / (double) t2.size(), hm, hm / (double) h2.size());
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
put 1,000,000 random Integers (999,892 distinct): TreeMap  679.3 ns, HashMap   93.2 ns per put
get a present key: TreeMap  873.7 ns, HashMap   29.8 ns, binary search in a sorted int[]  219.7 ns
all keys in order: TreeMap iteration 144.32 ms; HashMap keys copied and sorted 123.92 ms
count the 9,953 keys in a 1% range: TreeMap subMap().size()   0.80 ms; HashMap scan  45.08 ms
bytes allocated to build each map (the Integer objects already existed): TreeMap 39,995,728 (40.0 per entry), HashMap 48,774,032 (48.8 per entry, every table it outgrew included)
```

- **The setup:** 1,000,000 pre-boxed random `Integer`s (999,892 distinct), so boxing isn't timed; lookups use present keys in random order. Over 7 runs:
  - **Put:** `TreeMap` 641.5–723.1 ns, `HashMap` 85.5–111.1 ns.
  - **Get:** `TreeMap` 674.9–873.7 ns, `HashMap` 24.8–29.8 ns (25–29 times faster), binary search in a sorted `int[]` 187.6–219.7 ns. In a tree of height about 25, each step is a likely cache miss on a node somewhere in memory; the array search has about 20 steps on a compact array, and the hash map one or two.
  - **Everything in order:** `TreeMap` iteration 31.29–144.32 ms; copying `HashMap`'s keys and sorting them 90.13–123.92 ms. Iteration was faster in 6 of 7 runs.
  - **A 1% range (9,953 keys):** `subMap(lo, hi).size()` 0.59–0.80 ms, a `HashMap` scan of all keys 28.36–45.08 ms, 48–56 times slower. (`subMap().size()` walks the keys in range; it doesn't know the count in advance.)
  - **Memory:** building the `TreeMap` allocated 39,995,728 bytes, exactly 40 per entry plus 48 for the map object; building the `HashMap` allocated 48,774,032 bytes. By hand, that is 32 per node plus every table it outgrew: 16 up to 2,097,152 slots of 4 bytes, 16.8 MB in all. The last table alone, 8.4 MB, stays in use, so the live `HashMap` is about 40.4 MB, about the same as the `TreeMap`.
- **If the data doesn't change:** a sorted array with binary search is both smaller and faster than either map.

## 5. Patterns in production practice
> **In one line:** use TreeMap for order, ranges and nearest keys; HashMap for everything else.
>
> **Picture:** the shelf of tools: a phone book for "who is just before Smith", a hash index for "Smith's number".

- **Nearest key:** time-based lookups such as "the price in effect at time t" (`floorEntry(t)`), IP range tables (`floorEntry(ip)` then check the end), and consistent hashing rings (`ceilingEntry(hash)`, wrapping to `firstEntry()`; LLD Day 49).
- **Ranges and windows:** `subMap(from, to)` for events in a time window; `headMap(t).clear()` drops everything older than t in one call.
- **Sorted output:** a leaderboard or report that must stay sorted while it changes. For a one-off sort, sort a list.
- **Comparators:** use `Comparator.comparing(...).thenComparing(...)` or `Integer::compare`, never subtraction; make them consistent with `equals` or know what you merge.
- **Immutable keys:** never change a field the comparator reads while the key is in the map; remove, change, re-insert.
- **Concurrency:** `TreeMap` is not thread-safe. `ConcurrentSkipListMap` is the concurrent sorted map (a skip list, LLD Day 64), or wrap with `Collections.synchronizedSortedMap` for low contention.

## 6. Java built-ins used today, explained
> **In one line:** the navigation methods, the views, comparator factories, and reflection with `--add-opens`.
>
> **Picture:** the labels on the tree's controls.

- **`floorKey / ceilingKey / lowerKey / higherKey`** (and the `...Entry` versions): ≤, ≥, <, > the given key; `null` if none.
- **`firstKey / lastKey`** throw `NoSuchElementException` on an empty map; **`firstEntry / pollFirstEntry`** return `null`.
- **`headMap(to)`** is exclusive, `tailMap(from)` inclusive, `subMap(from, to)` half-open; the boolean overloads choose. Writes through a view outside its bounds throw `IllegalArgumentException`.
- **`descendingMap()`** is a reversed view, not a copy.
- **`Comparator.nullsFirst`, `String.CASE_INSENSITIVE_ORDER`, `Integer::compare`:** ready-made comparators; the first wraps another to allow `null`.
- **`Field.setAccessible(true)`** on a `java.base` class needs `--add-opens java.base/java.util=ALL-UNNAMED` since JDK 16's strong encapsulation (as I know it).
- **`ThreadMXBean.getCurrentThreadAllocatedBytes()`** (in `com.sun.management`): bytes allocated by the current thread, a reliable way to measure what building a structure costs.

## 7. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the tree's incident list.

1. **A subtraction comparator** (order and ranges silently wrong, lookups still "work", section 3).
2. **A comparator inconsistent with equals** (`BigDecimal` 1.0 vs 1.00; case-insensitive keys merging).
3. **Changing a key after insertion** (the entry becomes unreachable but still counted).
4. **`put(null)` with natural ordering** (`NullPointerException`).
5. **Expecting `headMap(k)` to include k.**
6. **Writing outside a view's bounds** (`IllegalArgumentException`).
7. **Choosing TreeMap for plain lookups** (25–29 times slower than HashMap here).
8. **Assuming `subMap().size()` is O(1)** (it walks the range).
9. **Sharing a TreeMap between threads** without a lock (use `ConcurrentSkipListMap`).
10. **Expecting a TreeSet to keep duplicates by `equals`**: it keeps one per comparator class.

## 8. Every-corner checklist
> **In one line:** tick each before you ship a sorted map.
>
> **Picture:** the inspector's form.

- [ ] Do I need order, ranges or nearest keys? If not, a `HashMap`.
- [ ] The comparator is total, consistent with `equals` (or deliberately not), and overflow-free.
- [ ] Keys are immutable in the fields the comparator reads.
- [ ] `null` keys either impossible or handled with `nullsFirst/Last`.
- [ ] Bounds of every view are inclusive or exclusive on purpose.
- [ ] Empty-map behaviour: `firstKey` throws, `firstEntry` returns `null`.
- [ ] Threads: confined, locked, or `ConcurrentSkipListMap`.
- [ ] Static data: consider a sorted array.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the tree's FAQ.

1. **How is TreeMap implemented?** A red-black tree of entries with key, value, left, right, parent and colour; O(log n) get, put and remove.
2. **Why is a red-black tree balanced?** Equal black heights and no red-red pairs mean the longest path is at most twice the shortest, so height ≤ 2 log₂(n + 1): 37 for a million ascending keys here, bound 39.9.
3. **What happens on insert?** Add a red leaf; while its parent is red: a red uncle means recolour and move up, a black uncle means one or two rotations. The root ends black.
4. **On remove?** A node with two children takes its successor's key, and the successor is removed; removing a black node runs a fix-up with at most three rotations.
5. **TreeMap or HashMap?** HashMap for lookups (25–29 times faster here); TreeMap for order, ranges and nearest-key queries (a 1% range in 0.59–0.80 ms against 28.36–45.08 ms for a full scan).
6. **How does TreeSet decide duplicates?** By `compareTo` or the comparator returning 0, not `equals`.
7. **Is TreeMap thread-safe?** No; `ConcurrentSkipListMap` is the concurrent sorted map.
8. **What does HashMap have to do with red-black trees?** A HashMap bin with 8 or more colliding keys (in a table of at least 64) turns into a small red-black tree (Day 76).

## 10. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the tree's incident log.

1. **"The report shows the largest IDs first, but only sometimes."** A subtraction comparator overflowing for far-apart values.
2. **"Prices with different scales collapse into one row."** `BigDecimal` keys in a `TreeMap`: 1.0 and 1.00 compare equal; normalise with `stripTrailingZeros` or decide which is meant.
3. **"An entry exists (size says so) but get returns null."** A key changed after insertion.
4. **"Lookups got about 25 times slower after switching to a sorted map."** That is the cost of order; use a HashMap for the lookup path and keep the sorted structure only where order is needed.
5. **"ConcurrentModificationException or a corrupted tree under load."** Unsynchronised writes from several threads.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 78 practice problems](day-78-practice-problems.md): 12 Java problems on the red-black rules, rotations, insert fix-up, successors and deletes, height bounds, navigation, views and comparator traps.
- **Quick revision:**
  - Red-black rules: black root, no red-red, equal black heights; height ≤ 2 log₂(n + 1).
  - Insert: red leaf, recolour up or rotate once or twice. Remove: successor swap, fix-up.
  - Compare-to-zero is equality; never subtract; never mutate keys.
  - Views are live and bounded; `headMap` is exclusive.
  - 40 bytes per entry; HashMap for lookups, TreeMap for order.
