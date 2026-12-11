# Backend Day 76: How HashMap Works Inside (hash spreading, power-of-two tables, the 0.75 load factor, resizing by splitting chains, tree bins for colliding keys, and hash flooding; a 60-line copy of HashMap's rules agreed with `java.util.HashMap` on results, sizes and iteration order over 3,000 random runs and 917,764 operations; keys that count their own calls show 1.0 `equals` per get with good hashes, 501.5 with one shared hash, and 10.4 plus 8.4 `compareTo` once the keys are `Comparable`; and what presizing, mutable keys and a missing `hashCode` do)

**Goal:**
- Know what `HashMap.get` and `put` actually do, so you can explain its O(1) claim, its worst cases, and the bugs that come from misusing it.
- Rebuild its rules small enough to read, prove they match the real class, then measure the costs that matter: collisions, resizing and bad keys.
- Ready for: "How does HashMap work internally?", "Why is the capacity a power of two?", "What changed in Java 8 for collisions?", "What happens if you mutate a key?", "Why must you override hashCode with equals?", "What is hash flooding?", "How big should `new HashMap<>(n)` be?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `HashMapLab` printed the same output on 6 runs (md5 `494c2d2e`), and the pasted output is a 7th. Its random runs come from a seeded `Random`. "Calls" are counted inside the key classes, so they count what the real `java.util.HashMap` did, not my copy.
- `HashBench` times each case 5 times after one untimed warm-up and prints the median; its times are ranges over 7 runs (6 before the build plus the one pasted).
- My `MiniMap` copies HashMap's rules as I know them from the JDK source (`hash()`, `tableSizeFor`, `putVal`, `resize`), except tree bins. It can't read the real table's capacity (the field is private to `java.base`), so the agreement on **iteration order** is the evidence that both tables have the same size and the same chains: the order is bucket by bucket, then along each chain.
- What I say about Java versions (tree bins from Java 8, `HashMap.newHashMap` from Java 19), red-black trees, `ConcurrentHashMap` and hash flooding attacks on other languages is as I know it; the programs show only what their outputs show.
- **What I changed after a run:**
  - **Long keys that all collided.** My first random Long keys were `x × 0x1_0000_0001`, and `Long.hashCode` folds the two halves together with XOR, so every one of them hashed to 0. 1,108 of 3,000 runs grew a tree bin and were left out of the order check. I changed the multiplier to 1,000,003; now 197 runs grow a tree bin (from keys that are multiples of 128 in a small table), and their results and sizes are still compared, only their order isn't.
  - **Lookups with the same objects showed 0 `equals` calls.** HashMap checks `==` before `equals`, so looking up the very objects I had inserted never called `equals`. I now look up equal copies too and print both lines.
  - **The fail-fast row:** I had guessed that removing the second-to-last key inside a for-each would slip through without an exception, as it does for an `ArrayList`. HashMap threw. I added the `ArrayList` case next to it, so the difference shows.
- **What the runs showed:**
  - **Agreement:** 3,000 random runs, 917,764 puts, removes and gets on Integer, String and Long keys (with `null`), through `new HashMap<>()`, `new HashMap<>(n)` and `HashMap.newHashMap(n)`: 0 disagreements in return values, sizes or iteration order.
  - **Spreading:** 1,024 keys that differ only above bit 16 all landed in one bucket of 2,048 with the raw `hashCode`, and in 1,024 different buckets after `h ^ (h >>> 16)`.
  - **Collisions in the real HashMap:** 1,000 keys with one shared hash cost 501.5 `equals` per get when the keys aren't `Comparable`, and 10.4 `equals` plus 8.4 `compareTo` when they are; 1,024 different strings built from "Aa" and "BB" share one hash code and cost 10.5 plus 8.5.
  - **Presizing:** 1,000,000 keys into `new HashMap<>()` took 17 resizes and moved 1,572,869 nodes; `new HashMap<>(1,000,000)` still resized once; `HashMap.newHashMap(1,000,000)` didn't resize.
  - **Timed:** a get took 11.3–18.0 ns with Integer keys, 74.9–91.5 ns in a tree bin, 2,926–3,208 ns for non-`Comparable` keys sharing a hash, 16.7–19.1 ns for random strings and 210.3–246.8 ns for colliding strings. 1,000,000 puts took 59.5–80.7 ms unsized and 29.9–48.3 ms presized.
- It builds on backend [Day 51](day-51-collections-and-streams.md) (collections), [Day 71](day-71-bits-and-binary-data.md) (bit tricks), [Day 49](day-49-probabilistic-data-structures.md) (hashing for sketches) and [Day 65](day-65-in-process-caching-eviction-and-stampedes.md) (caches built on maps).

---

## 1. Simple explanation
> **In one line:** HashMap turns a key into a number, uses a few bits of that number to pick one of a power-of-two count of buckets, and keeps a short chain in each; it stays fast only while the chains stay short.
>
> **Picture:** a cloakroom with numbered hooks. Your ticket number picks the hook; several coats may hang on one hook, and the attendant checks each one's label. When the room gets crowded, the cloakroom doubles its hooks and rehangs the coats.

`get(k)` does four things:
1. **Hash:** call `k.hashCode()` and mix it: `h ^ (h >>> 16)`, so the high bits affect the low ones.
2. **Index:** `(n − 1) & h`, the low bits of the hash, where n is the table size (always a power of two, so this equals `h mod n` without a division).
3. **Scan the bucket:** compare the stored hash first (one int), then `==`, then `equals`.
4. **Return** the value of the first match, or `null`.

`put` does the same and either replaces the value or appends a node at the end of the chain. When the number of entries passes **capacity × 0.75**, the table doubles. If one chain still reaches 9 nodes in a table of 64 or more buckets, HashMap turns that chain into a small **red-black tree** (a "tree bin"), ordered by hash and then, if the keys are `Comparable`, by `compareTo`.

## 2. Key definitions
> **In one line:** the words in HashMap's source and in interview questions.
>
> **Picture:** the labels on the cloakroom's floor plan.

- **Bucket (bin):** one slot of the table; holds `null`, a linked chain of nodes, or a tree bin.
- **Capacity:** the table length, a power of two (16 by default). **Size:** the number of entries.
- **Load factor:** 0.75 by default. **Threshold:** capacity × load factor; passing it doubles the table.
- **Spread (perturbation):** `h ^ (h >>> 16)`, which folds the top 16 bits into the bottom 16.
- **`tableSizeFor(c)`:** the smallest power of two ≥ c. `new HashMap<>(c)` uses it for the first table.
- **Resize split:** on doubling, each node of bucket j moves to j or j + oldCapacity, decided by one bit, `hash & oldCapacity`; each half keeps its order.
- **Treeify:** turning a chain into a tree bin, at the 9th node, if the table has at least 64 buckets (otherwise HashMap resizes instead). **Untreeify:** back to a chain when a bin shrinks to 6 or fewer during a split.
- **Fail-fast iterator:** an iterator that throws `ConcurrentModificationException` when the map was structurally changed (an entry added or removed) by anything but the iterator itself.
- **Hash flooding:** sending many keys with one hash code to make every operation on a server's map slow.

## 3. The program: HashMap's rules rebuilt, then the real one measured
> **In one line:** a copy of the rules checked against the JDK, then experiments on spreading, collisions, presizing, order, mutable keys, `equals` without `hashCode`, and fail-fast iteration.
>
> **Picture:** a cardboard model of the cloakroom checked hook by hook against the real one, then the real one stress-tested.

```java
import java.util.*;

public class HashMapLab {                                                       // how java.util.HashMap works inside, rebuilt and checked against the real one
    // ---- MiniMap: HashMap's rules (spread, power-of-two table, 0.75 load factor, tail insertion, lo/hi split on resize), without tree bins ----
    static final class MiniMap<K, V> {
        static final class Node<K, V> { final int hash; final K key; V val; Node<K, V> next; Node(int h, K k, V v) { hash = h; key = k; val = v; } }
        Node<K, V>[] tab; int size, threshold, resizes, moved; boolean spread = true, treeWouldForm;
        MiniMap() {}
        MiniMap(int initialCapacity) { threshold = tableSizeFor(initialCapacity); }   // HashMap keeps the requested size in threshold until the first put
        static <K, V> MiniMap<K, V> forEntries(int n) { return new MiniMap<>((int) Math.ceil(n / 0.75)); }   // what HashMap.newHashMap(n) does
        static int tableSizeFor(int c) { int n = -1 >>> Integer.numberOfLeadingZeros(c - 1); return n < 0 ? 1 : n >= 1 << 30 ? 1 << 30 : n + 1; }
        int hash(Object k) { if (k == null) return 0; int h = k.hashCode(); return spread ? h ^ (h >>> 16) : h; }
        int capacity() { return tab == null ? 0 : tab.length; }
        V get(Object k) { if (tab == null) return null; int h = hash(k); for (Node<K, V> e = tab[(tab.length - 1) & h]; e != null; e = e.next) if (e.hash == h && Objects.equals(e.key, k)) return e.val; return null; }
        V put(K k, V v) {
            if (tab == null) resize();
            int h = hash(k), i = (tab.length - 1) & h; Node<K, V> p = tab[i];
            if (p == null) tab[i] = new Node<>(h, k, v);
            else {
                for (int bin = 0; ; bin++) {
                    if (p.hash == h && Objects.equals(p.key, k)) { V old = p.val; p.val = v; return old; }
                    if (p.next == null) {
                        p.next = new Node<>(h, k, v);
                        if (bin >= 7) { if (tab.length < 64) resize(); else treeWouldForm = true; }   // a 9th node: HashMap resizes a small table, else makes a tree bin
                        break;
                    }
                    p = p.next;
                }
            }
            if (++size > threshold) resize();
            return null;
        }
        V remove(Object k) {
            if (tab == null) return null; int h = hash(k), i = (tab.length - 1) & h;
            for (Node<K, V> e = tab[i], prev = null; e != null; prev = e, e = e.next)
                if (e.hash == h && Objects.equals(e.key, k)) { if (prev == null) tab[i] = e.next; else prev.next = e.next; size--; return e.val; }
            return null;
        }
        @SuppressWarnings({ "unchecked", "rawtypes" }) void resize() {
            int oldCap = capacity(), oldThr = threshold, newCap, newThr = 0;
            if (oldCap > 0) { newCap = oldCap << 1; if (oldCap >= 16) newThr = oldThr << 1; }
            else if (oldThr > 0) newCap = oldThr;
            else { newCap = 16; newThr = 12; }
            if (newThr == 0) newThr = (int) (newCap * 0.75f);
            Node<K, V>[] old = tab; tab = (Node<K, V>[]) new Node[newCap]; threshold = newThr; if (old != null) resizes++;
            if (old == null) return;
            for (int j = 0; j < oldCap; j++) {                                  // each chain splits in two, order kept: hash & oldCap decides
                Node<K, V> loH = null, loT = null, hiH = null, hiT = null;
                for (Node<K, V> e = old[j]; e != null; e = e.next) {
                    moved++;
                    if ((e.hash & oldCap) == 0) { if (loT == null) loH = e; else loT.next = e; loT = e; }
                    else { if (hiT == null) hiH = e; else hiT.next = e; hiT = e; }
                }
                if (loT != null) { loT.next = null; tab[j] = loH; }
                if (hiT != null) { hiT.next = null; tab[j + oldCap] = hiH; }
            }
        }
        List<K> keys() { List<K> r = new ArrayList<>(); if (tab != null) for (Node<K, V> b : tab) for (Node<K, V> e = b; e != null; e = e.next) r.add(e.key); return r; }
        int longestChain() { int m = 0; if (tab != null) for (Node<K, V> b : tab) { int c = 0; for (Node<K, V> e = b; e != null; e = e.next) c++; m = Math.max(m, c); } return m; }
    }
    // ---- keys that count how often HashMap calls them ----
    static long equalsCalls, compareCalls;
    static final class Plain { final int id, h; Plain(int id, int h) { this.id = id; this.h = h; }
        @Override public int hashCode() { return h; } @Override public boolean equals(Object o) { equalsCalls++; return o instanceof Plain p && p.id == id; } }
    static final class Ranked implements Comparable<Ranked> { final int id, h; Ranked(int id, int h) { this.id = id; this.h = h; }
        @Override public int hashCode() { return h; } @Override public boolean equals(Object o) { equalsCalls++; return o instanceof Ranked r && r.id == id; }
        @Override public int compareTo(Ranked o) { compareCalls++; return Integer.compare(id, o.id); } }
    static final class Str implements Comparable<Str> { final String s; Str(String s) { this.s = s; }
        @Override public int hashCode() { return s.hashCode(); } @Override public boolean equals(Object o) { equalsCalls++; return o instanceof Str t && t.s.equals(s); }
        @Override public int compareTo(Str o) { compareCalls++; return s.compareTo(o.s); } }
    @SuppressWarnings("overrides")                                              // the bug on purpose: equals without hashCode
    static final class OnlyEquals { final String name; OnlyEquals(String n) { name = n; } @Override public boolean equals(Object o) { return o instanceof OnlyEquals x && x.name.equals(name); } }
    record Point(int x, int y) {}
    static List<String> colliding(int blocks) {                                 // "Aa" and "BB" have the same hashCode, so any mix of them does too
        List<String> r = new ArrayList<>(List.of("")); for (int b = 0; b < blocks; b++) { List<String> n = new ArrayList<>(); for (String s : r) { n.add(s + "Aa"); n.add(s + "BB"); } r = n; } return r;
    }
    static <K> String lookups(Map<K, Integer> m, List<K> keys) {               // equals and compareTo calls per successful get; keys[i] maps to i
        equalsCalls = compareCalls = 0; long sum = 0; for (K k : keys) sum += m.get(k);
        if (sum != (long) keys.size() * (keys.size() - 1) / 2) throw new AssertionError("wrong values");
        return String.format("%,9.1f equals + %,6.1f compareTo per get", equalsCalls / (double) keys.size(), compareCalls / (double) keys.size());
    }
    public static void main(String[] args) {
        // 1. agreement with java.util.HashMap
        Random r = new Random(76); int runs = 3_000, bad = 0, treeRuns = 0, maxCap = 0; long ops = 0, resizes = 0, moved = 0;
        for (int run = 0; run < runs; run++) {
            int kind = r.nextInt(3), cons = r.nextInt(3), req = r.nextInt(200), range = 1 + r.nextInt(r.nextBoolean() ? 64 : 5_000), stride = r.nextBoolean() ? 1 : 1 << r.nextInt(8);
            Map<Object, Integer> real = cons == 0 ? new HashMap<>() : cons == 1 ? new HashMap<>(req) : HashMap.newHashMap(req);
            MiniMap<Object, Integer> mine = cons == 0 ? new MiniMap<>() : cons == 1 ? new MiniMap<>(req) : MiniMap.forEntries(req);
            int n = r.nextInt(600);
            for (int i = 0; i < n; i++) {
                int x = r.nextInt(range) * stride; Object k = kind == 0 ? (Object) x : kind == 1 ? "k" + x : (x % 7 == 0 ? null : (Object) ((long) x * 1_000_003L));
                int op = r.nextInt(10); ops++;
                if (op < 6) { if (!Objects.equals(real.put(k, i), mine.put(k, i))) bad++; }
                else if (op < 8) { if (!Objects.equals(real.remove(k), mine.remove(k))) bad++; }
                else if (!Objects.equals(real.get(k), mine.get(k))) bad++;
            }
            if (mine.treeWouldForm) { treeRuns++; continue; }
            if (!new ArrayList<>(real.keySet()).equals(mine.keys()) || real.size() != mine.size) bad++;
            resizes += mine.resizes; moved += mine.moved; maxCap = Math.max(maxCap, mine.capacity());
        }
        System.out.println("1. MiniMap against java.util.HashMap:");
        System.out.printf("   %,d random runs, %,d operations (Integer, String and Long keys with null; 3 constructors): %d disagreements in results, sizes or iteration order%n", runs, ops, bad);
        System.out.printf("   runs where a 9th node in one bin of a 64+ table would make a tree bin (order not compared): %d; resizes %,d, nodes moved %,d, largest table %,d%n", treeRuns, resizes, moved, maxCap);
        // 2. why HashMap spreads the hash
        System.out.println("2. 1,024 keys i << 16 (differ only in high bits), table of 2,048 buckets:");
        for (boolean sp : new boolean[] { false, true }) { MiniMap<Integer, Integer> m = new MiniMap<>(2_048); m.spread = sp; for (int i = 0; i < 1_024; i++) m.put(i << 16, i);
            System.out.printf("   %-28s longest chain %,5d, capacity %,d%n", sp ? "h ^ (h >>> 16) (HashMap)" : "raw hashCode", m.longestChain(), m.capacity()); }
        // 3. collisions, counted inside the real HashMap
        System.out.println("3. 1,000 keys in java.util.HashMap, then a get for each (calls counted in the keys):");
        int n = 1_000; List<Plain> good = new ArrayList<>(), samePlain = new ArrayList<>(); List<Ranked> sameRanked = new ArrayList<>();
        for (int i = 0; i < n; i++) { good.add(new Plain(i, i * 31 + 7)); samePlain.add(new Plain(i, 42)); sameRanked.add(new Ranked(i, 42)); }
        Map<Plain, Integer> mg = new HashMap<>(), mp = new HashMap<>(); Map<Ranked, Integer> mr = new HashMap<>();
        for (int i = 0; i < n; i++) { mg.put(good.get(i), i); mp.put(samePlain.get(i), i); mr.put(sameRanked.get(i), i); }
        List<Plain> goodCopy = new ArrayList<>(), plainCopy = new ArrayList<>(); List<Ranked> rankedCopy = new ArrayList<>();   // equal keys, different objects
        for (int i = 0; i < n; i++) { goodCopy.add(new Plain(i, i * 31 + 7)); plainCopy.add(new Plain(i, 42)); rankedCopy.add(new Ranked(i, 42)); }
        System.out.println("   distinct hash codes, same objects:    " + lookups(mg, good));
        System.out.println("   distinct hash codes, equal copies:    " + lookups(mg, goodCopy));
        System.out.println("   one hash code, keys not Comparable:   " + lookups(mp, plainCopy));
        System.out.println("   one hash code, keys Comparable:       " + lookups(mr, rankedCopy));
        List<String> flood = colliding(10); Set<Integer> hs = new HashSet<>(); for (String s : flood) hs.add(s.hashCode());
        List<Str> fk = new ArrayList<>(), fc = new ArrayList<>(); for (String s : flood) { fk.add(new Str(s)); fc.add(new Str(new String(s))); } Map<Str, Integer> mf = new HashMap<>(); for (int i = 0; i < fk.size(); i++) mf.put(fk.get(i), i);
        System.out.printf("   %,d strings of \"Aa\"/\"BB\" blocks, %d distinct hash code(s): %s%n", flood.size(), hs.size(), lookups(mf, fc));
        // 4. presizing
        System.out.println("4. inserting N keys 0..N-1 (MiniMap, same rules as HashMap):");
        for (int N : new int[] { 12, 13, 100, 10_000, 1_000_000 }) {
            MiniMap<Integer, Integer> a = new MiniMap<>(), b = new MiniMap<>(N), c = MiniMap.forEntries(N); for (int i = 0; i < N; i++) { a.put(i, i); b.put(i, i); c.put(i, i); }
            System.out.printf("   N = %,9d | new HashMap<>(): %2d resizes, %,10d nodes moved, capacity %,9d | new HashMap<>(N): %d resizes, capacity %,9d | HashMap.newHashMap(N): %d resizes, capacity %,9d%n",
                N, a.resizes, a.moved, a.capacity(), b.resizes, b.capacity(), c.resizes, c.capacity());
        }
        // 5. iteration order depends on the capacity
        List<Integer> ks = List.of(33, 17, 1, 2, 65); Map<Integer, Integer> d16 = new HashMap<>(), d128 = HashMap.newHashMap(100); for (int k : ks) { d16.put(k, k); d128.put(k, k); }
        Map<Integer, Integer> grown = new HashMap<>(d16); for (int i = 100; i < 120; i++) grown.put(i, i); for (int i = 100; i < 120; i++) grown.remove(i);
        System.out.println("5. the same 5 keys, inserted as " + ks + ": default map " + d16.keySet() + ", newHashMap(100) " + d128.keySet() + ", default after growing and shrinking back " + grown.keySet());
        // 6. a key mutated after insertion
        List<Integer> key = new ArrayList<>(List.of(1, 2)); Map<List<Integer>, String> ml = new HashMap<>(); ml.put(key, "v"); int before = key.hashCode(); key.add(3);
        System.out.printf("6. a list key changed after put (hash %d -> %d): get = %s, containsKey = %b, size = %d, iteration finds it = %b, remove = %s%n",
            before, key.hashCode(), ml.get(key), ml.containsKey(key), ml.size(), ml.keySet().iterator().next() == key, ml.remove(key));
        // 7. equals without hashCode
        Set<Object> s1 = new HashSet<>(List.of(new OnlyEquals("a"))); s1.add(new OnlyEquals("a")); Set<Object> s2 = new HashSet<>(List.of(new Point(1, 2))); s2.add(new Point(1, 2));
        System.out.printf("7. two equal objects added to a HashSet: equals without hashCode -> size %d (equals says %b); a record -> size %d%n", s1.size(), new OnlyEquals("a").equals(new OnlyEquals("a")), s2.size());
        // 8. fail-fast iteration
        Map<Integer, Integer> ff = new HashMap<>(); for (int i = 0; i < 10; i++) ff.put(i, i); String what;
        try { for (Integer k : ff.keySet()) if (k == 3) ff.remove(k); what = "no exception"; } catch (ConcurrentModificationException e) { what = "ConcurrentModificationException"; }
        Map<Integer, Integer> f2 = new HashMap<>(ff); f2.keySet().removeIf(k -> k % 2 == 0); Map<Integer, Integer> f3 = new HashMap<>(); for (int i = 0; i < 10; i++) f3.put(i, i);
        try { for (Integer k : f3.keySet()) if (k == 8) f3.remove(k); what += "; removing key 8 (second-to-last): no exception"; } catch (ConcurrentModificationException e) { what += "; removing key 8 (second-to-last): ConcurrentModificationException too"; }
        List<Integer> al = new ArrayList<>(List.of(0, 1, 2, 3, 4)); List<Integer> seen = new ArrayList<>();
        try { for (Integer x : al) { seen.add(x); if (x == 3) al.remove(x); } what += "; an ArrayList, removing its second-to-last element: no exception, visited " + seen + ", left " + al; } catch (ConcurrentModificationException e) { what += "; ArrayList: CME"; }
        System.out.println("8. removing key 3 inside a for-each over 10 keys: " + what + "; removeIf(even) leaves " + f2.keySet());
    }
}
```

Real output (JDK 21):

```text
1. MiniMap against java.util.HashMap:
   3,000 random runs, 917,764 operations (Integer, String and Long keys with null; 3 constructors): 0 disagreements in results, sizes or iteration order
   runs where a 9th node in one bin of a 64+ table would make a tree bin (order not compared): 197; resizes 3,701, nodes moved 219,007, largest table 512
2. 1,024 keys i << 16 (differ only in high bits), table of 2,048 buckets:
   raw hashCode                 longest chain 1,024, capacity 2,048
   h ^ (h >>> 16) (HashMap)     longest chain     1, capacity 2,048
3. 1,000 keys in java.util.HashMap, then a get for each (calls counted in the keys):
   distinct hash codes, same objects:          0.0 equals +    0.0 compareTo per get
   distinct hash codes, equal copies:          1.0 equals +    0.0 compareTo per get
   one hash code, keys not Comparable:       501.5 equals +    0.0 compareTo per get
   one hash code, keys Comparable:            10.4 equals +    8.4 compareTo per get
   1,024 strings of "Aa"/"BB" blocks, 1 distinct hash code(s):      10.5 equals +    8.5 compareTo per get
4. inserting N keys 0..N-1 (MiniMap, same rules as HashMap):
   N =        12 | new HashMap<>():  0 resizes,          0 nodes moved, capacity        16 | new HashMap<>(N): 0 resizes, capacity        16 | HashMap.newHashMap(N): 0 resizes, capacity        16
   N =        13 | new HashMap<>():  1 resizes,         13 nodes moved, capacity        32 | new HashMap<>(N): 1 resizes, capacity        32 | HashMap.newHashMap(N): 0 resizes, capacity        32
   N =       100 | new HashMap<>():  4 resizes,        184 nodes moved, capacity       256 | new HashMap<>(N): 1 resizes, capacity       256 | HashMap.newHashMap(N): 0 resizes, capacity       256
   N =    10,000 | new HashMap<>(): 10 resizes,     12,286 nodes moved, capacity    16,384 | new HashMap<>(N): 0 resizes, capacity    16,384 | HashMap.newHashMap(N): 0 resizes, capacity    16,384
   N = 1,000,000 | new HashMap<>(): 17 resizes,  1,572,869 nodes moved, capacity 2,097,152 | new HashMap<>(N): 1 resizes, capacity 2,097,152 | HashMap.newHashMap(N): 0 resizes, capacity 2,097,152
5. the same 5 keys, inserted as [33, 17, 1, 2, 65]: default map [33, 17, 1, 65, 2], newHashMap(100) [1, 2, 17, 33, 65], default after growing and shrinking back [1, 65, 2, 17, 33]
6. a list key changed after put (hash 994 -> 30817): get = null, containsKey = false, size = 1, iteration finds it = true, remove = null
7. two equal objects added to a HashSet: equals without hashCode -> size 2 (equals says true); a record -> size 1
8. removing key 3 inside a for-each over 10 keys: ConcurrentModificationException; removing key 8 (second-to-last): ConcurrentModificationException too; an ArrayList, removing its second-to-last element: no exception, visited [0, 1, 2, 3], left [0, 1, 2, 4]; removeIf(even) leaves [1, 5, 7, 9]
```

What it shows:
- **1. Agreement.** The copy is about 60 lines of `MiniMap`, and it reproduced every return value, size and iteration order. The resize rule is the subtle part: `new HashMap<>(n)` stores `tableSizeFor(n)` until the first `put`, and a 9th node in one bin of a small table triggers a resize, not a tree. In 197 runs a tree bin would have formed, and only their iteration order was left unchecked.
- **2. Spreading.** `Integer.hashCode` is the value itself, so keys `i << 16` have all-zero low 16 bits, and a 2,048-bucket table looks only at the low 11. Without the spread, all 1,024 keys share bucket 0; with it, each key gets its own.
- **3. Collisions, counted in the real HashMap:**
  - **Same objects:** 0 `equals` per get, because `==` is checked first. **Equal copies:** exactly 1.0, the match itself.
  - **One hash, not `Comparable`:** 501.5 `equals` per get, about n / 2. The keys still sit in a tree bin, but with no order between keys of the same hash, the tree must search both sides.
  - **One hash, `Comparable`:** 8.4 `compareTo` per get, close to log₂ 1,000 ≈ 10, plus 10.4 `equals` along the way. This is why tree bins exist.
  - **Strings:** `"Aa"` and `"BB"` have the same `hashCode` (65 × 31 + 97 = 66 × 31 + 66 = 2,112), so every string of 10 such blocks has one hash: 1,024 keys, 1 hash code. `String` is `Comparable`, so the tree bin keeps lookups near log n.
- **4. Presizing.** Default maps resize at 13, 25, 49, … entries; 1,000,000 keys took 17 resizes and moved 1,572,869 nodes in total. `new HashMap<>(N)` means "N buckets", not "N entries": at N = 100 it got 128 buckets and a threshold of 96, so it still resized once. `HashMap.newHashMap(N)` sizes for N entries (`ceil(N / 0.75)`) and never resized here.
- **5. Order.** The same 5 keys came out in three different orders: in a 16-bucket table 33, 17 and 1 share bucket 1 in insertion order; in a 128-bucket table each has its own bucket. After 20 more keys were added and removed again, the same 5 keys came out in a third order: the table had grown to 64 buckets (the order shows it: 1 and 65 now share bucket 1, and 33 doesn't), and HashMap never shrinks its table. Never depend on HashMap's order.
- **6. A mutated key.** The `List` key's hash changed from 994 to 30,817 after `add(3)`. The entry is still in the old bucket: `get`, `containsKey` and `remove` all look in the new bucket and fail, while iteration still finds the key. The entry is unreachable but can't be garbage-collected.
- **7. `equals` without `hashCode`.** Two "equal" objects got two different identity hash codes, so the set held both; a `record` generates both methods and held one.
- **8. Fail-fast.** Removing a key inside a for-each threw `ConcurrentModificationException`, even for the second-to-last key, because HashMap's iterator has already stepped to the next node and checks the modification count there. An `ArrayList` didn't throw in the same spot: its loop ended early and silently skipped element 4. Use `removeIf` or `iterator.remove()`.

## 4. Speed, timed
> **In one line:** with good hashes a get costs about as much as a cache miss; colliding keys cost several times more in a tree bin and hundreds of times more without an order.
>
> **Picture:** the attendant fetching a coat from an empty hook, from a hook with a sorted rack, and from a hook with a heap.

```java
import java.util.*;
import java.util.function.*;

public class HashBench {                                                        // time per get and per put in java.util.HashMap, with good and bad hash codes
    static final class Plain { final int id, h; Plain(int id, int h) { this.id = id; this.h = h; }
        @Override public int hashCode() { return h; } @Override public boolean equals(Object o) { return o instanceof Plain p && p.id == id; } }
    static final class Ranked implements Comparable<Ranked> { final int id, h; Ranked(int id, int h) { this.id = id; this.h = h; }
        @Override public int hashCode() { return h; } @Override public boolean equals(Object o) { return o instanceof Ranked r && r.id == id; }
        @Override public int compareTo(Ranked o) { return Integer.compare(id, o.id); } }
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }   // one untimed warm-up
    static <K> double gets(Map<K, Integer> m, List<K> probe, int rounds) {
        return median(() -> { long t0 = System.nanoTime(), s = 0; for (int r = 0; r < rounds; r++) for (K k : probe) s += m.get(k); sink += s; return (System.nanoTime() - t0) / (double) (rounds * probe.size()); });
    }
    static <K> Map<K, Integer> fill(List<K> keys) { Map<K, Integer> m = new HashMap<>(); for (int i = 0; i < keys.size(); i++) m.put(keys.get(i), i); return m; }
    public static void main(String[] a) {
        List<Integer> ints = new ArrayList<>(); for (int i = 0; i < 100_000; i++) ints.add(i);
        List<Integer> intProbe = new ArrayList<>(); for (int i = 0; i < 100_000; i++) intProbe.add(Integer.valueOf((i * 7919) % 100_000));   // a scattered order
        List<Ranked> rk = new ArrayList<>(), rkp = new ArrayList<>(); List<Plain> pk = new ArrayList<>(), pkp = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) { rk.add(new Ranked(i, 42)); rkp.add(new Ranked(i, 42)); }
        for (int i = 0; i < 2_000; i++) { pk.add(new Plain(i, 42)); pkp.add(new Plain(i, 42)); }
        List<String> flood = new ArrayList<>(List.of("")); for (int b = 0; b < 14; b++) { List<String> n = new ArrayList<>(); for (String s : flood) { n.add(s + "Aa"); n.add(s + "BB"); } flood = n; }
        Random r = new Random(76); List<String> rnd = new ArrayList<>(); Set<String> seen = new HashSet<>();
        while (rnd.size() < flood.size()) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < 28; i++) sb.append((char) ('A' + r.nextInt(58))); if (seen.add(sb.toString())) rnd.add(sb.toString()); }
        List<String> floodProbe = new ArrayList<>(), rndProbe = new ArrayList<>(); for (String s : flood) floodProbe.add(new String(s)); for (String s : rnd) rndProbe.add(new String(s));
        System.out.printf("get, 100,000 Integer keys (distinct hashes)              %8.1f ns%n", gets(fill(ints), intProbe, 20));
        System.out.printf("get, 10,000 keys with one hash, Comparable (tree bin)     %8.1f ns%n", gets(fill(rk), rkp, 20));
        System.out.printf("get, 2,000 keys with one hash, not Comparable             %8.1f ns%n", gets(fill(pk), pkp, 2));
        System.out.printf("get, 16,384 random 28-char strings                        %8.1f ns%n", gets(fill(rnd), rndProbe, 20));
        System.out.printf("get, 16,384 28-char strings with one hash (Aa/BB)         %8.1f ns%n", gets(fill(flood), floodProbe, 20));
        for (boolean pre : new boolean[] { false, true }) {
            double t = median(() -> { long t0 = System.nanoTime(); Map<Integer, Integer> m = pre ? HashMap.newHashMap(1_000_000) : new HashMap<>(); for (int i = 0; i < 1_000_000; i++) m.put(ints.get(i % 100_000) + (i / 100_000) * 100_000, i); sink += m.size(); return (System.nanoTime() - t0) / 1e6; });
            System.out.printf("put 1,000,000 Integer keys, %-29s %8.1f ms%n", pre ? "HashMap.newHashMap(1,000,000)" : "new HashMap<>()", t);
        }
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
get, 100,000 Integer keys (distinct hashes)                  18.0 ns
get, 10,000 keys with one hash, Comparable (tree bin)         91.5 ns
get, 2,000 keys with one hash, not Comparable               3002.3 ns
get, 16,384 random 28-char strings                            17.2 ns
get, 16,384 28-char strings with one hash (Aa/BB)            246.8 ns
put 1,000,000 Integer keys, new HashMap<>()                   80.7 ms
put 1,000,000 Integer keys, HashMap.newHashMap(1,000,000)     48.3 ms
```

- **The setup:** gets of every key in a scattered order, looked up with equal copies, not the stored objects; 20 rounds (2 for the slowest case), median of 5 after a warm-up. Over 7 runs:
  - **100,000 Integer keys:** 11.3–18.0 ns per get.
  - **10,000 keys with one hash, `Comparable`:** 74.9–91.5 ns, at least 5 times the Integer case in every run: a tree walk of about 13 levels with a `compareTo` at each.
  - **2,000 keys with one hash, not `Comparable`:** 2,926–3,208 ns, at least 32 times the tree bin case with 5 times the keys: a scan of about half the bin.
  - **16,384 random 28-character strings:** 16.7–19.1 ns. **16,384 strings with one hash:** 210.3–246.8 ns, at least 11 times as slow in every run. This is hash flooding, slowed down but not stopped by tree bins.
  - **1,000,000 puts:** 59.5–80.7 ms into `new HashMap<>()`, 29.9–48.3 ms into `HashMap.newHashMap(1,000,000)`, faster in every run. GC and memory allocation move these numbers a lot from run to run.
- **What this doesn't show:** `String` caches its hash code, so repeated gets don't recompute it (my copies compute it once each); real keys are often bigger objects whose `equals` costs more; and a map shared between threads needs `ConcurrentHashMap`, not `HashMap`.

## 5. Patterns in production practice
> **In one line:** good immutable keys, the right size, and a limit on what attackers can put into a map.
>
> **Picture:** the cloakroom manager's rules.

- **Keys:** immutable (`String`, `Integer`, records with immutable fields, enums). `equals` and `hashCode` from the same fields; records and IDE generators get this right.
- **Sizing:** `HashMap.newHashMap(expected)` (Java 19+), or `new HashMap<>((int) (expected / 0.75f) + 1)` before that. Don't presize hugely "just in case": an empty table of 2²¹ buckets is 8 MB of references (with compressed references, 4 bytes each, as I know it).
- **Enum keys:** `EnumMap` (an array indexed by ordinal), never hashing at all.
- **Hash flooding:** cap the number of parameters, headers and JSON fields a request may carry (servers such as Tomcat have such limits, as I know it), and prefer `Comparable` keys so tree bins keep collisions logarithmic. Languages with randomised hashing (Python, Ruby, Rust's default) make collisions hard to precompute; Java's `String.hashCode` is fixed by its specification.
- **Concurrency:** `ConcurrentHashMap` for shared maps; `HashMap` under concurrent writes can lose entries and corrupt its chains.
- **Ordering:** `LinkedHashMap` for insertion or access order (an LRU cache with `removeEldestEntry`), `TreeMap` for sorted order.

## 6. Java built-ins used today, explained
> **In one line:** the methods and classes HashMap relies on.
>
> **Picture:** the attendant's tools.

- **`Object.hashCode()`:** by default an identity-based number (not a memory address, as I know it in modern JVMs); stable for the object's lifetime.
- **`String.hashCode()`:** `s[0]·31^(n−1) + … + s[n−1]` in `int` arithmetic, cached in the string after the first call.
- **`Integer.hashCode()`** is the value; **`Long.hashCode()`** is `(int) (v ^ (v >>> 32))`, which is why `x × 0x1_0000_0001` collapsed to 0; **`Boolean`** is 1231 or 1237.
- **`Objects.hash(a, b, c)`** and **`Arrays.hashCode`:** `31 × h + element` starting from 1. Records use a similar combination (the exact formula is unspecified, as I know it).
- **`HashMap.newHashMap(int)`:** a map sized for that many entries (Java 19+).
- **`Integer.numberOfLeadingZeros`:** how `tableSizeFor` finds the next power of two in one instruction on most CPUs.
- **`Collection.removeIf`:** removes through the iterator, so no `ConcurrentModificationException`.
- **`System.identityHashCode`:** what tree bins use to break ties between keys that are neither different in hash nor `Comparable`.

## 7. Common mistakes
> **In one line:** each of these appeared in today's runs or follows directly from them.
>
> **Picture:** the coats that got lost.

1. **Overriding `equals` without `hashCode`** (row 7): equal keys become two entries.
2. **Mutating a key after `put`** (row 6): the entry becomes unreachable, a memory leak and a lookup bug at once.
3. **`new HashMap<>(n)` for n entries** (row 4): still a resize when n > 0.75 × the power of two above it.
4. **Relying on iteration order** (row 5): it changes with capacity and history.
5. **Removing inside a for-each** (row 8): `ConcurrentModificationException`; use `removeIf`.
6. **A `hashCode` that ignores fields or returns a constant:** every key in one bucket (row 3: 501.5 `equals` per get).
7. **Hashing only high-varying bits** with your own table, without a spread (row 2).
8. **Using `HashMap` across threads** without synchronisation.
9. **Using `Math.abs(h) % n`** in your own hash table: `Math.abs(Integer.MIN_VALUE)` is negative.

## 8. Every-corner checklist
> **In one line:** tick each before you trust a map in production.
>
> **Picture:** the manager's checklist.

- [ ] Keys immutable, or at least never changed while in a map.
- [ ] `equals` and `hashCode` from the same fields (or a record).
- [ ] `null` keys and values: allowed in HashMap, not in `ConcurrentHashMap` or `Map.of`.
- [ ] Expected size known: `HashMap.newHashMap(n)`.
- [ ] No dependence on iteration order.
- [ ] No structural change during iteration except through the iterator.
- [ ] Untrusted keys: count limits; `Comparable` keys if collisions are possible.
- [ ] Shared between threads: `ConcurrentHashMap`.
- [ ] Enum keys: `EnumMap`; sorted needs: `TreeMap`; LRU: `LinkedHashMap`.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the cloakroom FAQ.

1. **How does `get` work?** Hash, spread, index by the low bits, compare stored hash, `==`, then `equals` along the chain or tree.
2. **Why a power of two?** The index is `(n − 1) & h`, one AND instead of a division, and doubling splits each chain by one bit, so nodes move to j or j + oldCap.
3. **Why `h ^ (h >>> 16)`?** The index uses only the low bits; the spread lets the high bits matter (row 2: 1,024 keys in one bucket without it).
4. **What changed in Java 8?** Chains of 9 or more in tables of 64+ become red-black trees, making the worst case O(log n) for `Comparable` keys; insertion moved to the tail of the chain (as I know it; before, new nodes went to the head).
5. **What is the load factor?** The fill ratio that triggers doubling (0.75): lower wastes memory, higher lengthens chains.
6. **Why override `hashCode` with `equals`?** Equal objects must land in the same bucket; otherwise the map never compares them (row 7).
7. **Mutable keys?** The entry stays in the bucket of its old hash: lookups miss, iteration still sees it (row 6).
8. **Is HashMap thread-safe?** No; use `ConcurrentHashMap`, which locks per bin and uses CAS for empty bins, as I know it.
9. **Time complexity?** O(1) on average with good hashes; O(log n) per bin for colliding `Comparable` keys; O(n) for colliding non-`Comparable` keys (row 3).
10. **How do you size it for 1,000 entries?** `HashMap.newHashMap(1000)`: ceil(1,000 / 0.75) = 1,334, rounded up to 2,048 buckets with a threshold of 1,536, so no resize. `new HashMap<>(1000)` gets 1,024 buckets and a threshold of 768, and resizes once.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the cloakroom's incident log.

1. **A cache lookup always misses for one kind of key.** The key's `hashCode` or `equals` is missing, inconsistent, or changes after insertion.
2. **A service gets slow on requests with thousands of parameters.** Hash flooding on the parameter map; cap counts and sizes.
3. **Memory grows although the map's logical content is constant.** Mutated keys left behind, or a map used as a cache without eviction.
4. **Output order changed after a JDK upgrade or a size change.** Code relied on HashMap's order; use `LinkedHashMap` or sort.
5. **Random `ConcurrentModificationException` in production.** Removal during iteration, or another thread modifying the map.
6. **An occasional infinite loop or lost entries under load.** A plain HashMap written by several threads; switch to `ConcurrentHashMap`.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the cloakroom homework and pocket card.

- **Practice:** [Day 76 practice problems](day-76-practice-problems.md): 12 problems checked against Python (`String.hashCode` and bucket indexes, table sizes and resizes, splitting a chain on resize, HashMap's iteration order, treeify or resize, colliding string blocks, `Arrays.hashCode` of mixed fields, an LRU cache with `LinkedHashMap`, linear probing with tombstones, a set of mutable keys, fail-fast iteration, and cuckoo hashing).
- **Quick revision:**
  - Hash → spread → `(n − 1) & h` → chain or tree → `equals`.
  - Doubling at 0.75 × capacity; each chain splits by one bit, order kept.
  - 9th node in a bin of a 64+ table → tree bin; smaller table → resize.
  - Immutable keys; `equals` with `hashCode`; never rely on order.
  - Presize with `HashMap.newHashMap(n)`; `new HashMap<>(n)` means buckets.
