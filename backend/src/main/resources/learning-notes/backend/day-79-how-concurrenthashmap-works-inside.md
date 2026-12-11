# Backend Day 79: How ConcurrentHashMap Works Inside (one table of bins like HashMap's, but an empty bin is filled by compare-and-set and a full one is locked on its first node, reads take no lock, the size is a striped counter, a resize leaves forwarding nodes behind and copies the nodes it can't reuse, a crowded bin becomes a tree only in a table of 64 or more, nulls are refused, and compound updates are atomic per key; a model of its rules agreed with the real table after every one of 87,317 random operations)

**Goal:**
- Know what `ConcurrentHashMap` does inside, so you can explain why it is safe and fast under threads, where it is not atomic, and what it costs over `HashMap`.
- Read its real table by reflection, check a model of its rules against it after every operation, show the cases where it differs from `HashMap`, then time it against `HashMap`, a synchronized map and `LongAdder` counters.
- Ready for: "How does ConcurrentHashMap work?", "Why doesn't it allow null?", "Is `get` then `put` safe on it?", "How does it resize while other threads write?", "Why is my computeIfAbsent throwing IllegalStateException?", "ConcurrentHashMap or Collections.synchronizedMap?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED --add-opens java.base/java.util=ALL-UNNAMED CmhLab.java` on JDK 21 (about 2 s). The flags let the program read the private tables of `ConcurrentHashMap` and `HashMap`; without them it stops with an `IllegalStateException`. The timed part: `java -Xmx2g CmhBench.java` (about 12 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `CmhLab` printed the same output on 6 runs (md5 `d573e49b`), and the pasted output is a 7th. Its random runs come from seeded `Random`s; its two 8-thread checks print only results that the map guarantees (an exact total, a function run once per key), so they don't vary.
- **Reading private fields:** `ConcurrentHashMap`'s `table` and `sizeCtl`, its nested `Node` (`hash`, `key`, `val`, `next`), `TreeBin.first` and `ForwardingNode.nextTable`, and `HashMap.table` are JDK internals; the names are JDK 21's and can change. The `--add-opens` flags are standard JVM options; nothing was installed.
- **The model** is my reading of the rules: the stored hash is `(h ^ (h >>> 16)) & 0x7fffffff`, a node lives in bin `hash & (n − 1)`, the table is created by the first write, and after an insert that brings the count to 0.75 n the table doubles. After every operation of 300 random runs, the program compared the table length, `sizeCtl`, every node's stored hash and bin, every value and the size with the model and with a `HashMap` given the same operations.
- `CmhBench` times each case once untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). "ns per increment" in the 8-thread lines is wall time divided by all 3,200,000 increments, a throughput figure, not the time one increment takes. Its memory line counts the bytes the building thread allocated (`com.sun.management.ThreadMXBean`, a HotSpot API), which came out the same in all 7 runs.
- What I say about the JDK source (CAS on empty bins, locking the first node, counter cells, helping with a resize, `TreeBin`'s lock), the Java Memory Model and the reasons behind design choices is as I know it; the programs show only what their outputs show.
- **What I changed after a run:**
  - **My first recursive-update demonstration reused maps.** Its second `HashMap` attempt found the key that the first attempt had left behind, so it printed "ok" without running the function. Each attempt now gets fresh maps, and I added a third case: another key in the same bin.
  - **The memory gap needed an explanation, not a guess.** `ConcurrentHashMap` allocated 8,354,408 bytes more than `HashMap` for the same keys. I counted, from the real old tables before each resize, the nodes a resize must copy (section 3): 261,050 × 32 bytes = 8,353,600, which accounts for all but 808 bytes of the gap; I didn't trace those 808.
- It builds on backend [Day 34](day-34-java-memory-model-concurrency.md) (the memory model), [Day 68](day-68-locks-and-synchronizers.md) (locks), [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (CAS and `LongAdder`) and [Day 76](day-76-how-hashmap-works-inside.md) (HashMap inside, whose table this shares).

---

## 1. Simple explanation
> **In one line:** a ConcurrentHashMap is a HashMap whose bins are claimed one at a time: an empty bin by a single compare-and-set, a full bin by locking its first node, so threads writing to different bins never wait for each other, and readers never wait at all.
>
> **Picture:** a wall of pigeonholes where anyone may look at any time; to put a letter into an empty hole you just drop it in if it is still empty, and to rearrange a hole that already has letters you hold its first letter while you work, so only people who need that same hole wait.

- **Lookup:** spread the hash, pick the bin, walk it. No lock; volatile reads make other threads' completed writes visible.
- **Insert:** if the bin is empty, CAS a new node in; if not, lock the bin's first node and add or replace in the list or tree.
- **Size:** a base counter plus extra counter cells used when threads collide, summed when you ask (like `LongAdder`).
- **Resize:** a new table twice as big; bins are moved one by one, and each finished bin in the old table gets a forwarding node, so a reader that lands there is sent to the new table. Writers that arrive during a resize help move bins.

## 2. Key definitions
> **In one line:** bins, the spread hash, `sizeCtl`, forwarding nodes, tree bins, counter cells, and "weakly consistent".
>
> **Picture:** the labels on the pigeonhole wall.

- **Node:** `hash`, `key`, `val`, `next`, the last two `volatile`; 32 bytes with compressed references, like `HashMap.Node` (section 4).
- **Spread hash:** `(h ^ (h >>> 16)) & 0x7fffffff`: the high half folded into the low half, as in `HashMap`, and the sign bit cleared, because negative hash values are reserved for special nodes.
- **Special nodes:** a `ForwardingNode` (hash −1) marks a moved bin, a `TreeBin` (hash −2) heads a bin stored as a red-black tree, and a `ReservationNode` (hash −3) holds an empty bin while `computeIfAbsent` or `compute` runs its function.
- **`sizeCtl`:** 0.75 n in a working table (the count that triggers the next resize), negative while the table is being created or resized.
- **Counter cells:** an array of padded counters; a thread whose CAS on the base count fails adds to a cell instead.
- **Weakly consistent iterator:** never throws `ConcurrentModificationException`; as I know the documentation, it visits once each key that was there when it was created (unless removed), and may or may not show later changes.

## 3. The program: the rules checked against the real table
> **In one line:** compare a model with the real table after every operation, then show growth, collisions, nulls, iteration, forwarding nodes, atomic updates from 8 threads, recursive updates and what a resize copies.
>
> **Picture:** an inspector photographing the pigeonhole wall after every letter and comparing it with the rule book.

```java
import java.lang.reflect.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

public class CmhLab {                                                           // ConcurrentHashMap's table read by reflection, checked against a model of its rules after every operation
    static final Class<?> NODE = cls("Node"), TREEBIN = cls("TreeBin"), FWD = cls("ForwardingNode");
    static final Field TABLE = field(ConcurrentHashMap.class, "table"), SIZECTL = field(ConcurrentHashMap.class, "sizeCtl"),
        HASH = field(NODE, "hash"), KEY = field(NODE, "key"), VAL = field(NODE, "val"), NEXT = field(NODE, "next"), FIRST = field(TREEBIN, "first"),
        HM_TABLE = field(HashMap.class, "table");
    static Class<?> cls(String n) { try { return Class.forName("java.util.concurrent.ConcurrentHashMap$" + n); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); } }
    static Field field(Class<?> c, String n) {
        try { Field f = c.getDeclaredField(n); f.setAccessible(true); return f; }
        catch (ReflectiveOperationException | RuntimeException e) { throw new IllegalStateException("run with --add-opens java.base/java.util.concurrent=ALL-UNNAMED --add-opens java.base/java.util=ALL-UNNAMED", e); }
    }
    static Object get(Field f, Object o) { try { return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); } }
    static Object[] table(ConcurrentHashMap<?, ?> m) { return (Object[]) get(TABLE, m); }
    static int len(ConcurrentHashMap<?, ?> m) { Object[] t = table(m); return t == null ? 0 : t.length; }
    static int sizeCtl(ConcurrentHashMap<?, ?> m) { return (int) get(SIZECTL, m); }
    static int hmLen(HashMap<?, ?> m) { Object[] t = (Object[]) get(HM_TABLE, m); return t == null ? 0 : t.length; }
    static int spread(int h) { return (h ^ (h >>> 16)) & 0x7fffffff; }          // my copy of the rule: fold the high half in, clear the sign bit
    static List<Object> binNodes(Object b) {                                    // the nodes of one bin, whether it is a list or a tree bin
        List<Object> l = new ArrayList<>(); if (b == null) return l;
        for (Object n = TREEBIN.isInstance(b) ? get(FIRST, b) : b; n != null; n = get(NEXT, n)) l.add(n); return l;
    }
    static String binKind(Object b) { return b == null ? "empty" : TREEBIN.isInstance(b) ? "TreeBin" : FWD.isInstance(b) ? "ForwardingNode" : "list"; }

    record K(int id) implements Comparable<K> { public int hashCode() { return 42; } public int compareTo(K o) { return Integer.compare(id, o.id); } }

    public static void main(String[] a) throws Exception {
        // 1. the model check
        long ops = 0, checks = 0, bad = 0, grows = 0; String first = null; Random r = new Random(79);
        for (int run = 0; run < 300; run++) {
            ConcurrentHashMap<Object, Integer> m = new ConcurrentHashMap<>(); HashMap<Object, Integer> ref = new HashMap<>(); int L = 0;
            int u = r.nextBoolean() ? 1 + r.nextInt(30) : 1 + r.nextInt(400), n = 1 + r.nextInt(600);
            for (int i = 0; i < n; i++, ops++) {
                Object k = r.nextInt(4) == 0 ? "k" + r.nextInt(u) : (Object) (r.nextInt(2 * u + 1) - u); int v = r.nextInt(100), op = r.nextInt(20);
                boolean inserts = false, init = true;
                if (op < 10) { inserts = !ref.containsKey(k); m.put(k, v); ref.put(k, v); }
                else if (op < 15) { init = false; m.remove(k); ref.remove(k); }
                else if (op < 17) { inserts = !ref.containsKey(k); m.putIfAbsent(k, v); ref.putIfAbsent(k, v); }
                else if (op < 19) { inserts = !ref.containsKey(k); m.merge(k, v, Integer::sum); ref.merge(k, v, Integer::sum); }
                else { m.compute(k, (x, y) -> null); ref.compute(k, (x, y) -> null); }
                if (init && L == 0) L = 16;                                     // the table is created by the first write that can insert, not by the constructor
                if (inserts) while (ref.size() >= L - (L >>> 2)) { L <<= 1; grows++; }   // a resize when the count reaches 0.75 n, after the insert
                String err = null; Object[] t = table(m); int nodes = 0;
                if (len(m) != L) err = "length " + len(m) + " vs model " + L;
                else if (t != null) for (int b = 0; b < t.length && err == null; b++) for (Object nd : binNodes(t[b])) {
                    Object key = get(KEY, nd); int h = (int) get(HASH, nd); nodes++;
                    if (h != spread(key.hashCode())) err = "hash of " + key;
                    else if ((h & (t.length - 1)) != b) err = key + " in bin " + b;
                    else if (!get(VAL, nd).equals(ref.get(key))) err = "value of " + key;
                }
                if (err == null && (nodes != ref.size() || m.size() != ref.size() || (L > 0 && sizeCtl(m) != L - (L >>> 2)))) err = "count " + nodes + "/" + m.size() + " vs " + ref.size();
                checks++; if (err != null) { bad++; if (first == null) first = "run " + run + " op " + i + ": " + err; }
            }
        }
        System.out.printf("model check: 300 random runs, %,d operations (put, remove, putIfAbsent, merge, compute to null) on Integer and String keys%n", ops);
        System.out.printf("  after every operation: table length, sizeCtl, every node's stored hash and bin, every value, size: %,d checks, %d disagreements (first: %s); %,d resizes%n", checks, bad, first == null ? "-" : first, grows);

        // 2. growth compared with HashMap
        ConcurrentHashMap<Integer, Integer> c = new ConcurrentHashMap<>(); HashMap<Integer, Integer> h = new HashMap<>();
        System.out.printf("%ngrowth, default constructors: before any put, table length CHM %d, HashMap %d%n", len(c), hmLen(h));
        StringBuilder sc = new StringBuilder(), sh = new StringBuilder(); int lc = 0, lh = 0;
        for (int i = 1; i <= 200; i++) { c.put(i, i); h.put(i, i);
            if (len(c) != lc) { sc.append(lc == 0 ? "" : ", ").append(i).append(" -> ").append(len(c)); lc = len(c); }
            if (hmLen(h) != lh) { sh.append(lh == 0 ? "" : ", ").append(i).append(" -> ").append(hmLen(h)); lh = hmLen(h); } }
        System.out.println("  CHM:     entries when the table changed: " + sc);
        System.out.println("  HashMap: entries when the table changed: " + sh);
        for (int cap : new int[] { 16, 100, 1_000 }) {
            ConcurrentHashMap<Integer, Integer> cc = new ConcurrentHashMap<>(cap); HashMap<Integer, Integer> hh = new HashMap<>(cap); cc.put(1, 1); hh.put(1, 1);
            int fitC = 0, fitH = 0; int l0 = len(cc), h0 = hmLen(hh); for (int i = 2; len(cc) == l0; i++) { cc.put(i, i); fitC = i - 1; } for (int i = 2; hmLen(hh) == h0; i++) { hh.put(i, i); fitH = i - 1; }
            System.out.printf("  new ...(%,d): CHM table %,d (holds %,d before growing), HashMap table %,d (holds %,d)%n", cap, l0, fitC, h0, fitH);
        }

        // 3. keys that all collide
        ConcurrentHashMap<K, Integer> col = new ConcurrentHashMap<>(); StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 12; i++) { col.put(new K(i), i); Object[] t = table(col); Object b = t[spread(42) & (t.length - 1)];
            sb.append(String.format("  %2d keys: table %3d, bin %d is a %s of %d%n", i, t.length, spread(42) & (t.length - 1), binKind(b), binNodes(b).size())); }
        System.out.print("\nkeys whose hashCode is always 42 (and Comparable), default constructor:\n" + sb);
        System.out.println("  get(new K(7)) = " + col.get(new K(7)) + ", size " + col.size());

        // 4. nulls
        ConcurrentHashMap<String, String> nm = new ConcurrentHashMap<>(); StringBuilder ns = new StringBuilder("\nnulls:");
        for (String what : new String[] { "put(null, v)", "put(k, null)", "get(null)", "containsValue(null)" }) {
            try { switch (what) { case "put(null, v)" -> nm.put(null, "v"); case "put(k, null)" -> nm.put("k", null); case "get(null)" -> nm.get(null); default -> nm.containsValue(null); }
                ns.append(" ").append(what).append(" ok;"); }
            catch (NullPointerException e) { ns.append(" ").append(what).append(" -> NullPointerException;"); } }
        HashMap<String, String> hn = new HashMap<>(); hn.put(null, "v"); hn.put("k", null);
        System.out.println(ns + " HashMap accepts both: get(\"k\") = " + hn.get("k") + ", containsKey(\"k\") = " + hn.containsKey("k"));

        // 5. iterating while writing
        ConcurrentHashMap<Integer, Integer> it = new ConcurrentHashMap<>(); HashMap<Integer, Integer> ih = new HashMap<>();
        for (int i = 0; i < 10; i++) { it.put(i, i); ih.put(i, i); }
        int seen = 0; for (Integer k : it.keySet()) { seen++; if (k % 2 == 0) it.remove(k); if (k < 3) it.put(100 + k, k); }
        String hres; try { for (Integer k : ih.keySet()) if (k % 2 == 0) ih.remove(k); hres = "no exception"; } catch (ConcurrentModificationException e) { hres = "ConcurrentModificationException"; }
        System.out.printf("%niterating 10 keys while removing the even ones and adding 100, 101, 102: CHM no exception, %d keys visited, map now %s; HashMap: %s%n", seen, new TreeMap<>(it).keySet(), hres);

        // 6. the old table after a resize
        ConcurrentHashMap<Integer, Integer> fm = new ConcurrentHashMap<>(); for (int i = 0; i < 11; i++) fm.put(i, i);
        Object[] old = table(fm); fm.put(11, 11); Map<String, Integer> kinds = new TreeMap<>(); for (Object b : old) kinds.merge(binKind(b), 1, Integer::sum);
        Object fwdNext = FWD.isInstance(old[0]) ? get(field(FWD, "nextTable"), old[0]) : null;
        System.out.printf("%nthe 12th put resized 16 -> %d; the old table's 16 bins now hold: %s; each forwards to the new table: %s%n", len(fm), kinds, fwdNext == table(fm));

        // 7. compound operations from 8 threads
        ConcurrentHashMap<Integer, Integer> cnt = new ConcurrentHashMap<>(); ConcurrentHashMap<Integer, Integer> once = new ConcurrentHashMap<>(); AtomicInteger calls = new AtomicInteger();
        Thread[] ts = new Thread[8]; CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < 8; t++) { int id = t; ts[t] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; }
            for (int i = 0; i < 100_000; i++) cnt.merge(i % 100, 1, Integer::sum);
            for (int i = 0; i < 10_000; i++) once.computeIfAbsent((i * 7 + id) % 10_000, k -> { calls.incrementAndGet(); return k; }); }); ts[t].start(); }
        go.countDown(); for (Thread t : ts) t.join();
        System.out.printf("%n8 threads, merge(key, 1, Integer::sum) 100,000 times each over 100 keys: total %,d (expected 800,000), every key %s%n", cnt.values().stream().mapToInt(Integer::intValue).sum(), new HashSet<>(cnt.values()));
        System.out.printf("8 threads racing computeIfAbsent on the same 10,000 keys: the function ran %,d times, size %,d%n", calls.get(), once.size());

        // 8. modifying the map from inside compute (a fresh map for every attempt)
        System.out.println();
        String[][] cases = { { "the same key", "a" }, { "another key, another bin", "b" }, { "another key, the same bin", "q" } };   // "q".hashCode() = 113 = 97 + 16: the same bin as "a" in a table of 16 or 32
        for (String[] cs : cases) {
            ConcurrentHashMap<String, Integer> cm = new ConcurrentHashMap<>(); HashMap<String, Integer> hm = new HashMap<>(); String inner = cs[1];
            String rc = attempt(() -> cm.computeIfAbsent("a", k -> { cm.computeIfAbsent(inner, x -> 2); return 1; }));
            String rhm = attempt(() -> hm.computeIfAbsent("a", k -> { hm.computeIfAbsent(inner, x -> 2); return 1; }));
            System.out.printf("computeIfAbsent(\"a\", k -> { map.computeIfAbsent(\"%s\", ...); return 1; }) [%s]: CHM %s, map %s; HashMap %s, map %s%n", inner, cs[0], rc, new TreeMap<>(cm), rhm, new TreeMap<>(hm));
        }

        // 9. what a resize copies
        Random kr = new Random(7979); Integer[] keys = new Integer[1_000_000]; for (int i = 0; i < keys.length; i++) keys[i] = kr.nextInt();
        ConcurrentHashMap<Integer, Integer> big = new ConcurrentHashMap<>(); long copies = 0, kept = 0; int resizes = 0;
        for (Integer k : keys) {
            Object[] t = table(big); int L = t == null ? 0 : t.length;
            if (t != null && !big.containsKey(k) && big.size() + 1 >= L - (L >>> 2)) {   // this put will resize: in each bin, the nodes before the last run of same-side nodes get copied
                resizes++;
                for (Object b : t) { List<Object> bn = binNodes(b); if (bn.isEmpty()) continue; int last = bn.size() - 1, bit = (int) get(HASH, bn.get(last)) & L;
                    while (last > 0 && ((int) get(HASH, bn.get(last - 1)) & L) == bit) last--; copies += last; kept += bn.size() - last; }
            }
            big.put(k, k);
        }
        System.out.printf("%nbuilding a CHM of the benchmark's 1,000,000 keys (%,d distinct): %d resizes moved %,d nodes; %,d were relinked as they were (each bin's last run) and %,d copied into new nodes (%,d bytes at 32 each)%n", big.size(), resizes, copies + kept, kept, copies, copies * 32);
    }
    static String attempt(Runnable x) { try { x.run(); return "ok"; } catch (RuntimeException e) { return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()); } }
}
```

Real output (JDK 21):

```text
model check: 300 random runs, 87,317 operations (put, remove, putIfAbsent, merge, compute to null) on Integer and String keys
  after every operation: table length, sizeCtl, every node's stored hash and bin, every value, size: 87,317 checks, 0 disagreements (first: -); 767 resizes

growth, default constructors: before any put, table length CHM 0, HashMap 0
  CHM:     entries when the table changed: 1 -> 16, 12 -> 32, 24 -> 64, 48 -> 128, 96 -> 256, 192 -> 512
  HashMap: entries when the table changed: 1 -> 16, 13 -> 32, 25 -> 64, 49 -> 128, 97 -> 256, 193 -> 512
  new ...(16): CHM table 32 (holds 23 before growing), HashMap table 16 (holds 12)
  new ...(100): CHM table 256 (holds 191 before growing), HashMap table 128 (holds 96)
  new ...(1,000): CHM table 2,048 (holds 1,535 before growing), HashMap table 1,024 (holds 768)

keys whose hashCode is always 42 (and Comparable), default constructor:
   1 keys: table  16, bin 10 is a list of 1
   2 keys: table  16, bin 10 is a list of 2
   3 keys: table  16, bin 10 is a list of 3
   4 keys: table  16, bin 10 is a list of 4
   5 keys: table  16, bin 10 is a list of 5
   6 keys: table  16, bin 10 is a list of 6
   7 keys: table  16, bin 10 is a list of 7
   8 keys: table  16, bin 10 is a list of 8
   9 keys: table 128, bin 42 is a list of 9
  10 keys: table 128, bin 42 is a TreeBin of 10
  11 keys: table 128, bin 42 is a TreeBin of 11
  12 keys: table 128, bin 42 is a TreeBin of 12
  get(new K(7)) = 7, size 12

nulls: put(null, v) -> NullPointerException; put(k, null) -> NullPointerException; get(null) -> NullPointerException; containsValue(null) -> NullPointerException; HashMap accepts both: get("k") = null, containsKey("k") = true

iterating 10 keys while removing the even ones and adding 100, 101, 102: CHM no exception, 13 keys visited, map now [1, 3, 5, 7, 9, 101]; HashMap: ConcurrentModificationException

the 12th put resized 16 -> 32; the old table's 16 bins now hold: {ForwardingNode=16}; each forwards to the new table: true

8 threads, merge(key, 1, Integer::sum) 100,000 times each over 100 keys: total 800,000 (expected 800,000), every key [8000]
8 threads racing computeIfAbsent on the same 10,000 keys: the function ran 10,000 times, size 10,000

computeIfAbsent("a", k -> { map.computeIfAbsent("a", ...); return 1; }) [the same key]: CHM IllegalStateException: Recursive update, map {}; HashMap ConcurrentModificationException, map {a=2}
computeIfAbsent("a", k -> { map.computeIfAbsent("b", ...); return 1; }) [another key, another bin]: CHM ok, map {a=1, b=2}; HashMap ConcurrentModificationException, map {b=2}
computeIfAbsent("a", k -> { map.computeIfAbsent("q", ...); return 1; }) [another key, the same bin]: CHM IllegalStateException: Recursive update, map {}; HashMap ConcurrentModificationException, map {q=2}

building a CHM of the benchmark's 1,000,000 keys (999,903 distinct): 17 resizes moved 1,572,835 nodes; 1,311,785 were relinked as they were (each bin's last run) and 261,050 copied into new nodes (8,353,600 bytes at 32 each)
```

What it shows:
- **The model holds:** 0 disagreements in 87,317 checks over 300 random runs and 767 resizes: every node carried the spread hash, sat in bin `hash & (n − 1)`, had the right value, and the table length and `sizeCtl` matched "double when the count reaches 0.75 n".
- **Growth is one entry earlier than HashMap's:** the default table of 16 grows at the 12th entry, `HashMap`'s at the 13th. `ConcurrentHashMap` resizes when the count reaches the threshold; `HashMap` when it exceeds it.
- **The capacity constructor means something else:** `new ConcurrentHashMap<>(16)` made a table of 32 that holds 23 entries before growing; `new HashMap<>(16)` made 16 that holds 12. `ConcurrentHashMap` sizes for that many entries (16 / 0.75, rounded up to a power of two); `HashMap` treats the number as a table size.
- **Collisions:** 8 keys with the same hash code stayed a list in a table of 16. The 9th grew the table straight to 128 instead of making a tree, because a tree is only built in a table of 64 or more; the 10th made the bin a `TreeBin`. The growth went to 128, not 32: as I read the source, the request for a table of 32 is turned into a capacity for 1.5 × 32 + 1 entries, and the table doubles until its threshold reaches that. `get` still found its key in the tree.
- **Nulls:** a null key or value, `get(null)` and `containsValue(null)` all threw `NullPointerException`. In a `HashMap`, `get("k")` returning `null` is ambiguous (here the key is present with a null value); in a concurrent map you couldn't fix that with a follow-up `containsKey` because another thread can change the map in between, so `null` always means absent.
- **Iterating while writing:** removing the even keys and adding three during iteration threw nothing in `ConcurrentHashMap` (13 keys visited, including the new 100, 101 and 102, and 100 and 102 were then removed by the same loop); `HashMap` threw `ConcurrentModificationException`.
- **Forwarding nodes:** after the 12th put, all 16 bins of the old table held a `ForwardingNode` pointing at the new table: a thread still holding the old table is sent on rather than shown an empty bin.
- **Compound updates are atomic per key:** 8 threads doing `merge(key, 1, Integer::sum)` 800,000 times ended with exactly 8,000 on each of the 100 keys; 8 threads racing `computeIfAbsent` on the same 10,000 keys ran the function exactly 10,000 times.
- **Changing the map from inside `computeIfAbsent`:** the same key, or another key that falls in the same bin, threw `IllegalStateException: Recursive update` and left the map empty; another key in another bin worked. Whether it works depends on where the keys land, so the documentation forbids it. `HashMap` threw `ConcurrentModificationException` in all three cases but kept the inner key's entry.
- **What a resize copies:** building the benchmark's map moved 1,572,835 nodes over 17 resizes. In each bin, the tail of nodes that all go to the same side was relinked as it was; the 261,050 nodes before such a tail were copied into new nodes, so the old table still holds intact lists for readers. `HashMap` relinks every node instead.

## 4. Speed, timed
> **In one line:** a single thread pays about 1.5–2.2 times HashMap's cost to put and nothing extra to get; with 8 threads ConcurrentHashMap beats a synchronized map about 9–13 times, and a single hot key wants a LongAdder.
>
> **Picture:** one clerk alone works faster without the sign-in sheet; eight clerks are faster with a hole each than with one shared key to the whole room.

```java
import java.lang.management.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.function.*;

public class CmhBench {                                                         // ConcurrentHashMap against HashMap and a synchronized map, one thread and eight; times change every run
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    static long allocated() { return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes(); }
    static final int T = 8, PER = 400_000;
    static double threads(IntFunction<Runnable> body) {                         // ns per operation, wall time over all T × PER operations
        Thread[] ts = new Thread[T]; CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < T; t++) { Runnable b = body.apply(t); ts[t] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } b.run(); }); ts[t].start(); }
        long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) try { t.join(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        return (System.nanoTime() - t0) / (double) (T * PER);
    }
    public static void main(String[] a) {
        Random r = new Random(7979); Integer[] keys = new Integer[1_000_000]; for (int i = 0; i < keys.length; i++) keys[i] = r.nextInt();
        Integer[] probe = keys.clone(); Collections.shuffle(Arrays.asList(probe), new Random(1)); int n = keys.length;
        double hp = median(() -> { HashMap<Integer, Integer> m = new HashMap<>(); long t0 = System.nanoTime(); for (Integer k : keys) m.put(k, k); sink += m.size(); return (System.nanoTime() - t0) / (double) n; });
        double cp = median(() -> { ConcurrentHashMap<Integer, Integer> m = new ConcurrentHashMap<>(); long t0 = System.nanoTime(); for (Integer k : keys) m.put(k, k); sink += m.size(); return (System.nanoTime() - t0) / (double) n; });
        HashMap<Integer, Integer> hm = new HashMap<>(); ConcurrentHashMap<Integer, Integer> cm = new ConcurrentHashMap<>(); for (Integer k : keys) { hm.put(k, k); cm.put(k, k); }
        double hg = median(() -> { long t0 = System.nanoTime(), s = 0; for (Integer k : probe) s += hm.get(k); sink += s; return (System.nanoTime() - t0) / (double) n; });
        double cg = median(() -> { long t0 = System.nanoTime(), s = 0; for (Integer k : probe) s += cm.get(k); sink += s; return (System.nanoTime() - t0) / (double) n; });
        System.out.printf("1,000,000 random Integer keys (%,d distinct), one thread: put HashMap %5.1f ns, CHM %5.1f ns; get HashMap %5.1f ns, CHM %5.1f ns%n", hm.size(), hp, cp, hg, cg);

        int[][] ks = new int[T][PER]; for (int t = 0; t < T; t++) { Random rt = new Random(t); for (int i = 0; i < PER; i++) ks[t][i] = rt.nextInt(1_000); }
        Integer[] box = new Integer[1_000]; for (int i = 0; i < box.length; i++) box[i] = i;
        long[] totals = new long[3];
        double mCHM = median(() -> { ConcurrentHashMap<Integer, Long> m = new ConcurrentHashMap<>(); double ns = threads(t -> () -> { for (int k : ks[t]) m.merge(box[k], 1L, Long::sum); });
            totals[0] = m.values().stream().mapToLong(Long::longValue).sum(); return ns; });
        double mSync = median(() -> { Map<Integer, Long> m = Collections.synchronizedMap(new HashMap<>()); double ns = threads(t -> () -> { for (int k : ks[t]) m.merge(box[k], 1L, Long::sum); });
            synchronized (m) { totals[1] = m.values().stream().mapToLong(Long::longValue).sum(); } return ns; });
        double mAdd = median(() -> { ConcurrentHashMap<Integer, LongAdder> m = new ConcurrentHashMap<>(); double ns = threads(t -> () -> { for (int k : ks[t]) m.computeIfAbsent(box[k], x -> new LongAdder()).increment(); });
            totals[2] = m.values().stream().mapToLong(LongAdder::sum).sum(); return ns; });
        System.out.printf("8 threads x 400,000 increments over 1,000 keys: CHM.merge %5.1f ns, synchronizedMap.merge %5.1f ns, CHM of LongAdder %5.1f ns per increment; totals %s (expected 3,200,000 each)%n", mCHM, mSync, mAdd, Arrays.toString(totals));
        double hot = median(() -> { ConcurrentHashMap<Integer, Long> m = new ConcurrentHashMap<>(); double ns = threads(t -> () -> { for (int i = 0; i < PER; i++) m.merge(box[0], 1L, Long::sum); }); sink += m.get(0); return ns; });
        double hotAdd = median(() -> { ConcurrentHashMap<Integer, LongAdder> m = new ConcurrentHashMap<>(); double ns = threads(t -> () -> { for (int i = 0; i < PER; i++) m.computeIfAbsent(box[0], x -> new LongAdder()).increment(); }); sink += m.get(0).sum(); return ns; });
        System.out.printf("8 threads x 400,000 increments of one key: CHM.merge %5.1f ns, CHM of LongAdder %5.1f ns per increment%n", hot, hotAdd);

        long[] lost = new long[2];
        for (int rep = 0; rep < 2; rep++) { int nk = rep == 0 ? 1 : 1_000; ConcurrentHashMap<Integer, Long> m = new ConcurrentHashMap<>(); for (int i = 0; i < nk; i++) m.put(box[i], 0L);
            threads(t -> () -> { for (int i = 0; i < PER; i++) { Integer k = box[nk == 1 ? 0 : ks[t][i]]; Long v = m.get(k); m.put(k, v + 1); } });
            lost[rep] = (long) T * PER - m.values().stream().mapToLong(Long::longValue).sum(); }
        System.out.printf("get-then-put from 8 threads (3,200,000 increments): lost %,d on one key, %,d over 1,000 keys%n", lost[0], lost[1]);

        long b0 = allocated(); ConcurrentHashMap<Integer, Integer> c2 = new ConcurrentHashMap<>(); for (Integer k : keys) c2.put(k, k); long cb = allocated() - b0;
        b0 = allocated(); HashMap<Integer, Integer> h2 = new HashMap<>(); for (Integer k : keys) h2.put(k, k); long hb = allocated() - b0; sink += c2.size() + h2.size();
        System.out.printf("memory to build the 1,000,000-key maps: CHM %,d bytes, HashMap %,d bytes%n", cb, hb);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
1,000,000 random Integer keys (999,903 distinct), one thread: put HashMap 150.5 ns, CHM 330.0 ns; get HashMap  25.3 ns, CHM  25.7 ns
8 threads x 400,000 increments over 1,000 keys: CHM.merge  32.9 ns, synchronizedMap.merge 294.2 ns, CHM of LongAdder  12.9 ns per increment; totals [3200000, 3200000, 3200000] (expected 3,200,000 each)
8 threads x 400,000 increments of one key: CHM.merge 262.7 ns, CHM of LongAdder   1.5 ns per increment
get-then-put from 8 threads (3,200,000 increments): lost 2,632,031 on one key, 17,503 over 1,000 keys
memory to build the 1,000,000-key maps: CHM 57,130,376 bytes, HashMap 48,775,968 bytes
```

- **One thread, 1,000,000 random keys (999,903 distinct), pre-boxed.** Over 7 runs:
  - **Put:** `HashMap` 95.3–150.5 ns, `ConcurrentHashMap` 163.4–330.0 ns (1.5–2.2 times). The extra work, as I know it: a CAS or a lock per insert, a CAS on the count, volatile writes, and the node copies counted in section 3.
  - **Get:** `HashMap` 21.8–28.7 ns, `ConcurrentHashMap` 22.6–26.3 ns: about the same, because a read takes no lock.
- **8 threads, 400,000 increments each over 1,000 keys** (throughput, wall time over all increments):
  - `ConcurrentHashMap.merge` 14.5–32.9 ns per increment; `Collections.synchronizedMap(new HashMap<>()).merge` 153.0–294.2 ns (9–13 times slower: every thread queues for one lock); a map of `LongAdder`s 6.9–12.9 ns. All three counted exactly 3,200,000 in every run.
- **8 threads on one key:** `merge` 152.7–262.7 ns per increment, since every update locks the same bin; a `LongAdder` 1.3–2.4 ns, since its cells spread the threads out.
- **Lost updates:** `get` then `put` from 8 threads lost 2,632,031–2,720,319 of 3,200,000 increments on one key and 16,927–18,709 over 1,000 keys. Each call is atomic; the pair is not.
- **Memory:** building the map allocated 57,130,376 bytes for `ConcurrentHashMap` and 48,775,968 for `HashMap`; the difference is the copied nodes (section 3) but for 808 bytes. By hand, 999,903 nodes of 32 bytes plus every table `HashMap` outgrew (16 to 2,097,152 slots of 4 bytes, 16.8 MB) comes to 48,774,384, within 1,584 bytes of its figure; the live maps hold the same nodes and the same last table.

## 5. Patterns in production practice
> **In one line:** one atomic call per update, LongAdder for hot counters, short functions inside compute, and no nulls.
>
> **Picture:** the shared pigeonhole wall's house rules.

- **Counters:** `map.merge(key, 1L, Long::sum)`, or `map.computeIfAbsent(key, k -> new LongAdder()).increment()` when a few keys are hot.
- **Caches and memoisation:** `computeIfAbsent(key, this::load)` runs `load` once per key even under a stampede (Day 65). Keep `load` short: it runs while the bin is held, and other keys in that bin wait. For slow loads, store a `CompletableFuture` and let callers wait on it outside the lock.
- **Check-then-act becomes one call:** `putIfAbsent`, `replace(key, old, new)`, `remove(key, value)`, `compute`. Never `if (!containsKey) put`, never `get` then `put`.
- **Sets:** `ConcurrentHashMap.newKeySet()` for a concurrent set; `keySet(defaultValue)` for a set view you can add to.
- **Sorted and concurrent:** `ConcurrentSkipListMap` (LLD Day 64); `ConcurrentHashMap` has no order.
- **Presize:** `new ConcurrentHashMap<>(expectedEntries)` already accounts for the load factor (section 3); for `HashMap` use `HashMap.newHashMap(expectedEntries)` (Day 76).
- **Bulk operations:** `forEach`, `search` and `reduce` with a parallelism threshold run over the map in the common fork-join pool (Day 67), as I know it; their results are weakly consistent.

## 6. Java built-ins used today, explained
> **In one line:** the atomic per-key methods, the views, the counters, and the reflection flags.
>
> **Picture:** the labels on the wall's levers.

- **`merge(k, v, f)`:** puts v if absent, else f(old, v); a null result removes the key. Atomic per key.
- **`compute(k, f)` / `computeIfAbsent(k, f)` / `computeIfPresent(k, f)`:** the function runs at most once per call, under the bin's lock; a null result means "no mapping". It must not change other mappings of the same map.
- **`putIfAbsent`, `replace(k, old, new)`, `remove(k, v)`:** compare-and-set on one key.
- **`mappingCount()`:** the size as a `long`; `size()` clamps to `Integer.MAX_VALUE`. Both are sums of counters and are a snapshot only when nothing is changing.
- **`ConcurrentHashMap.newKeySet()`** and **`keySet(V)`**: concurrent sets backed by the map.
- **`LongAdder`:** a counter with striped cells; `increment` is cheap under contention, `sum` adds the cells (Day 69).
- **`Collections.synchronizedMap`:** wraps every method in one lock; iteration needs `synchronized (map)` by hand.
- **`--add-opens java.base/java.util.concurrent=ALL-UNNAMED`:** lets reflection read the package's private fields (JDK 16's strong encapsulation, as I know it).

## 7. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the wall's incident list.

1. **`get` then `put`** (lost 2,632,031–2,720,319 of 3,200,000 increments on one key).
2. **`containsKey` then `put`**: two threads both see "absent"; use `putIfAbsent` or `computeIfAbsent`.
3. **Changing the map inside `computeIfAbsent`** (`IllegalStateException: Recursive update`, or not, depending on the bin).
4. **Slow work inside `compute`**: other keys in the same bin wait for it.
5. **Storing `null`** (`NullPointerException`); use `Optional` or a sentinel value if "known absent" matters.
6. **Reading `size()` as exact during writes**; it is a sum taken while counters move.
7. **Expecting an iterator to show a snapshot**: it is weakly consistent.
8. **`new ConcurrentHashMap<>(n)` read as a table size** (16 gives 32 slots), or `new HashMap<>(n)` read as an entry count (16 holds only 12).
9. **`synchronizedMap` for a hot shared map** (9–13 times slower here with 8 threads).
10. **`merge` on one hot key from many threads** instead of a `LongAdder` (152.7–262.7 against 1.3–2.4 ns per increment).

## 8. Every-corner checklist
> **In one line:** tick each before you share a map between threads.
>
> **Picture:** the inspector's form.

- [ ] Every read-modify-write is one call: `merge`, `compute`, `putIfAbsent`, `replace`.
- [ ] Functions passed to `compute*` are short and touch no other mappings.
- [ ] No `null` keys or values; absence is `null` from `get`.
- [ ] Hot counters use `LongAdder`.
- [ ] Sizes and iteration are treated as approximate while writes go on.
- [ ] Presized with the expected entry count if it is known.
- [ ] Keys have good `hashCode`s and are `Comparable` if collisions are possible (tree bins use it).
- [ ] Order needed? `ConcurrentSkipListMap`.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the wall's FAQ.

1. **How does ConcurrentHashMap work?** A table of bins; an empty bin is filled by CAS, a non-empty bin is locked on its first node, reads take no lock; size is a striped counter.
2. **How did it work before Java 8?** As I know it, with 16 segments, each a small locked hash table; Java 8 replaced them with per-bin locking, and `concurrencyLevel` is now only a sizing hint.
3. **Why no nulls?** So `get` returning `null` always means absent; with concurrent writers a follow-up `containsKey` couldn't tell you anything reliable.
4. **How does it resize under writes?** A new table of twice the size; threads claim ranges of bins, move them, and leave a forwarding node in each; a writer that meets a forwarding node helps; readers follow it to the new table.
5. **Is `get` then `put` safe?** No: each call is atomic, the pair isn't (lost 2,632,031–2,720,319 of 3,200,000 here). Use `merge` or `compute`.
6. **When does a bin become a tree?** At 8 nodes and a table of at least 64; in a smaller table it grows the table instead (16 jumped to 128 here).
7. **ConcurrentHashMap or synchronizedMap?** ConcurrentHashMap: 9–13 times the throughput here with 8 threads; synchronizedMap only for low contention or when you need to lock the whole map for a compound operation.
8. **Why does computeIfAbsent throw "Recursive update"?** The function changed the same bin of the same map while its bin was reserved; never update the map from inside the function.

## 10. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the wall's incident log.

1. **"The request counter is lower than the access log."** `get` then `put` (or `++` on a boxed value read with `get`); use `merge` or a `LongAdder`.
2. **"computeIfAbsent intermittently throws IllegalStateException."** The loader populates other keys of the same map; it fails only when they share a bin.
3. **"Everything slowed down when one tenant got busy."** All threads `merge` on one key; that bin's lock serialises them; use a `LongAdder` per key.
4. **"A cache load blocks unrelated keys."** A slow function inside `computeIfAbsent` holds the bin; store a future instead.
5. **"NullPointerException after switching from HashMap."** Code that stored `null` values or looked up `null` keys.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 79 practice problems](day-79-practice-problems.md): 12 Java problems on the spread hash, growth, presizing, resize splits, tree bins, lost updates, atomic counters, memoisation, the striped size, CAS retry loops, resize helpers and tree-bin splits.
- **Quick revision:**
  - Empty bin: CAS. Full bin: lock its first node. Reads: no lock.
  - Hash: `(h ^ h >>> 16) & 0x7fffffff`; negative hashes are special nodes.
  - Resize at count = 0.75 n; forwarding nodes; helpers; copied nodes before each bin's last run.
  - Tree bins at 8 only in tables of 64+; otherwise grow.
  - No nulls; one atomic call per update; `LongAdder` for hot keys.
