# Backend Day 80: How LinkedHashMap Works Inside (a HashMap whose entries are also threaded on a doubly linked list, so iteration follows insertion order, or access order when you ask for it; in access order every read that finds a key moves it to the end, which with `removeEldestEntry` makes an LRU cache in a dozen lines; JDK 21 adds `putFirst`, `putLast` and `reversed()`; a model of the list rules agreed with the real links after every one of 58,329 random operations)

**Goal:**
- Know what `LinkedHashMap` adds to `HashMap`: two links per entry, a head and a tail, and three hooks that `HashMap` calls after an access, an insert and a removal.
- Read its real list by reflection, check a model of its rules against it after every operation in both orders, list exactly which calls count as an access, build an LRU cache, and show the surprises: a `get` that throws `ConcurrentModificationException`, a `putFirst` that evicts the key it just added, and a `reversed()` view whose `put` adds at the other end.
- Time it against `HashMap`: put, get in both orders, and iteration over a map that shrank.
- Ready for: "How does LinkedHashMap keep its order?", "Implement an LRU cache in Java", "Why does my LRU cache throw ConcurrentModificationException?", "LinkedHashMap or TreeMap?", "What does accessOrder do?".

**Run:** `java --add-opens java.base/java.util=ALL-UNNAMED LhmLab.java` on JDK 21 (under 1 s). The flag lets the program read `LinkedHashMap`'s private `head`, `tail`, `before` and `after` fields; without it, it stops with an `IllegalStateException`. The timed part: `java -Xmx2g LhmBench.java` (about 6 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `LhmLab` printed the same output on 6 runs (md5 `398dd906`), and the pasted output is a 7th. Its random runs come from a seeded `Random`.
- **Reading private fields:** `LinkedHashMap.head`, `tail` and `accessOrder`, the nested `LinkedHashMap.Entry`'s `before` and `after`, `HashMap.Node.key` and `HashMap.table` are JDK internals; the names are JDK 21's and can change. `--add-opens` is a standard JVM option; nothing was installed.
- **The model** is my reading of the rules, written as a plain `ArrayList` of keys:
  - A new key goes at the end.
  - In access order, any call that finds an existing key moves it to the end: `get`, `getOrDefault`, `put`, `putIfAbsent`, `replace`, `merge`, `compute`, `computeIfAbsent` and `computeIfPresent`.
  - `putLast` moves the key to the end and `putFirst` to the front in either order; a new key from `putFirst` goes at the front.
  - After a new key is inserted (only then), `removeEldestEntry` is asked about the head.
  - `pollFirstEntry` and `pollLastEntry` remove the ends.
- **The check:** 400 random runs over 15 kinds of call, in insertion or access order, with no cap or an LRU cap of 1 to 8. After every operation the program compared four things with the model: the key order walked from `head` by `after` links, the same walked from `tail` by `before` links, the iteration order and the values.
- `LhmBench` times each case once untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). Its memory line counts the bytes the building thread allocated (`com.sun.management.ThreadMXBean`, a HotSpot API), which came out the same in all 7 runs.
- What I say about the JDK source (the hooks, `putMode`) and about reasons behind design choices is as I know it; the programs show only what their outputs show.
- **What I changed after a run:**
  - My first `reversed()` line printed a question ("so at the start of the map?") instead of the result; it now prints the map and the view, and I added `reversed().putLast` beside `reversed().put`.
  - My first benchmark printed memory in MB only; I changed it to exact bytes with the number of distinct keys, so the per-entry difference could be checked by hand (section 4).
  - I removed a statement that did nothing (`else sb.append("")`) and added a `serialVersionUID` to the `Lru` subclass to silence a lint warning. None of these changed the model check.
- It builds on backend [Day 76](day-76-how-hashmap-works-inside.md) (HashMap inside, whose table and tree bins this reuses), [Day 65](day-65-in-process-caching-eviction-and-stampedes.md) (caching and eviction) and [Day 78](day-78-how-treemap-works-inside.md) (TreeMap, the sorted alternative).

---

## 1. Simple explanation
> **In one line:** a LinkedHashMap is a HashMap whose entries also hold hands in a line, so you can walk them in the order they arrived, or, in access order, in the order they were last used.
>
> **Picture:** a cloakroom with numbered hooks (the hash table) where every coat also has a string tied to the coat before and after it. To find a coat you go to its hook; to list all coats you follow the string from the first to the last, without looking at empty hooks.

- **Lookup:** exactly `HashMap`'s: hash, bin, walk the bin.
- **Insert:** `HashMap` puts the entry in its bin; `LinkedHashMap` also links it at the tail of the list.
- **Remove:** `HashMap` unlinks it from its bin; `LinkedHashMap` also unlinks it from the list.
- **Access order:** after a lookup that finds the key, its entry is unlinked and relinked at the tail, so the head is always the least recently used.
- **Iteration:** walks the list from the head: n steps for n entries, whatever the table's size.

## 2. Key definitions
> **In one line:** the entry, head and tail, the two orders, the three hooks, and the eldest entry.
>
> **Picture:** the labels on the cloakroom's string.

- **`LinkedHashMap.Entry`:** `HashMap.Node` (`hash`, `key`, `value`, `next` in the bin) plus `before` and `after` in the list: 8 more bytes per entry with compressed references (section 4 measured exactly 8).
- **`head`, `tail`:** the first and last entries of the list; `head` is the **eldest**.
- **`accessOrder`:** `false` (the default) for insertion order, `true` for access order; set only by the constructor `LinkedHashMap(initialCapacity, loadFactor, accessOrder)`.
- **Hooks** (as I know the source): `HashMap` calls `afterNodeAccess` when a call finds an existing key, `afterNodeInsertion` after adding a new key, and `afterNodeRemoval` after removing one; in `HashMap` they do nothing, and `LinkedHashMap` overrides them to move, evict and unlink.
- **`removeEldestEntry(eldest)`:** a protected method, `false` by default, asked after each insertion of a new key; return `true` to remove the head.
- **Sequenced methods (JDK 21):** `firstEntry`, `lastEntry`, `pollFirstEntry`, `pollLastEntry`, `putFirst`, `putLast`, `reversed`, `sequencedKeySet`, `sequencedValues`, `sequencedEntrySet`.

## 3. The program: the rules checked against the real list
> **In one line:** compare a model with the real links after every operation, then list which calls move a key, build an LRU cache, and show the surprises.
>
> **Picture:** an inspector walking the string from both ends after every coat and comparing it with the rule book.

```java
import java.lang.reflect.*; import java.util.*; import java.util.function.*;

public class LhmLab {                                                           // LinkedHashMap's linked list read by reflection, checked against a model of its rules after every operation
    static final Class<?> ENTRY = cls("java.util.LinkedHashMap$Entry"), NODE = cls("java.util.HashMap$Node");
    static final Field HEAD = field(LinkedHashMap.class, "head"), TAIL = field(LinkedHashMap.class, "tail"), ACCESS = field(LinkedHashMap.class, "accessOrder"),
        BEFORE = field(ENTRY, "before"), AFTER = field(ENTRY, "after"), KEY = field(NODE, "key"), TABLE = field(HashMap.class, "table");
    static Class<?> cls(String n) { try { return Class.forName(n); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); } }
    static Field field(Class<?> c, String n) {
        try { Field f = c.getDeclaredField(n); f.setAccessible(true); return f; }
        catch (ReflectiveOperationException | RuntimeException e) { throw new IllegalStateException("run with --add-opens java.base/java.util=ALL-UNNAMED", e); }
    }
    static Object get(Field f, Object o) { try { return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); } }
    static List<Object> forward(LinkedHashMap<?, ?> m) { List<Object> l = new ArrayList<>(); for (Object e = get(HEAD, m); e != null; e = get(AFTER, e)) l.add(get(KEY, e)); return l; }
    static List<Object> backward(LinkedHashMap<?, ?> m) { List<Object> l = new ArrayList<>(); for (Object e = get(TAIL, m); e != null; e = get(BEFORE, e)) l.add(0, get(KEY, e)); return l; }
    static int tableLen(HashMap<?, ?> m) { Object[] t = (Object[]) get(TABLE, m); return t == null ? 0 : t.length; }

    static class Lru<K, V> extends LinkedHashMap<K, V> {                        // the classic LRU cache: access order plus removeEldestEntry
        private static final long serialVersionUID = 1L; final int cap; Lru(int cap, boolean access) { super(16, 0.75f, access); this.cap = cap; }
        protected boolean removeEldestEntry(Map.Entry<K, V> e) { return cap > 0 && size() > cap; }
    }
    static final class Model {                                                  // my reading of the rules: a list of keys in order, and the values
        final boolean access; final int cap; final List<Integer> order = new ArrayList<>(); final Map<Integer, Integer> val = new HashMap<>();
        Model(boolean access, int cap) { this.access = access; this.cap = cap; }
        void touch(int k) { if (access) { order.remove((Integer) k); order.add(k); } }
        void last(int k) { order.remove((Integer) k); order.add(k); }
        void first(int k) { order.remove((Integer) k); order.add(0, k); }
        void evict() { if (cap > 0 && val.size() > cap) { int e = order.remove(0); val.remove(e); } }     // after an insert of a new key only: the head goes
        void insert(int k, int v, boolean atFront) { val.put(k, v); if (atFront) order.add(0, k); else order.add(k); evict(); }
        void del(int k) { order.remove((Integer) k); val.remove(k); }
    }
    static final String[] OPS = { "put", "get", "getOrDefault", "containsKey", "remove", "putIfAbsent", "replace", "merge", "compute", "computeIfAbsent", "computeIfPresent", "putFirst", "putLast", "pollFirstEntry", "pollLastEntry" };

    public static void main(String[] a) {
        // 1. the model check
        long ops = 0, checks = 0, bad = 0; String first = null; Random r = new Random(80); int[] used = new int[OPS.length];
        for (int run = 0; run < 400; run++) {
            boolean access = r.nextBoolean(); int cap = r.nextBoolean() ? 0 : 1 + r.nextInt(8), u = 1 + r.nextInt(r.nextBoolean() ? 10 : 60), n = 1 + r.nextInt(300);
            Lru<Integer, Integer> m = new Lru<>(cap, access); Model md = new Model(access, cap);
            for (int i = 0; i < n; i++, ops++) {
                int k = r.nextInt(u), v = r.nextInt(100), op = r.nextInt(OPS.length); boolean has = md.val.containsKey(k); used[op]++;
                switch (op) {
                    case 0 -> { m.put(k, v); if (has) { md.val.put(k, v); md.touch(k); } else md.insert(k, v, false); }
                    case 1 -> { m.get(k); if (has) md.touch(k); }
                    case 2 -> { m.getOrDefault(k, -1); if (has) md.touch(k); }
                    case 3 -> m.containsKey(k);
                    case 4 -> { m.remove(k); md.del(k); }
                    case 5 -> { m.putIfAbsent(k, v); if (has) md.touch(k); else md.insert(k, v, false); }
                    case 6 -> { m.replace(k, v); if (has) { md.val.put(k, v); md.touch(k); } }
                    case 7 -> { m.merge(k, v, Integer::sum); if (has) { md.val.put(k, md.val.get(k) + v); md.touch(k); } else md.insert(k, v, false); }
                    case 8 -> { boolean toNull = v < 20; m.compute(k, (x, y) -> toNull ? null : v); if (toNull) { if (has) md.del(k); } else if (has) { md.val.put(k, v); md.touch(k); } else md.insert(k, v, false); }
                    case 9 -> { m.computeIfAbsent(k, x -> v); if (has) md.touch(k); else md.insert(k, v, false); }
                    case 10 -> { m.computeIfPresent(k, (x, y) -> y + 1); if (has) { md.val.put(k, md.val.get(k) + 1); md.touch(k); } }
                    case 11 -> { m.putFirst(k, v); if (has) { md.val.put(k, v); md.first(k); } else md.insert(k, v, true); }
                    case 12 -> { m.putLast(k, v); if (has) { md.val.put(k, v); md.last(k); } else md.insert(k, v, false); }
                    case 13 -> { m.pollFirstEntry(); if (!md.order.isEmpty()) md.del(md.order.get(0)); }
                    default -> { m.pollLastEntry(); if (!md.order.isEmpty()) md.del(md.order.get(md.order.size() - 1)); }
                }
                String err = null; List<Object> f = forward(m);
                if (!f.equals(md.order)) err = OPS[op] + "(" + k + "): list " + f + ", model " + md.order;
                else if (!backward(m).equals(f)) err = "before links disagree with after links";
                else if (!new ArrayList<>(m.keySet()).equals(f)) err = "iteration order differs from the list";
                else if (!m.equals(md.val)) err = "values differ";
                checks++; if (err != null) { bad++; if (first == null) first = "run " + run + " op " + i + ": " + err; }
            }
        }
        System.out.printf("model check: 400 random runs (insertion or access order, no cap or an LRU cap of 1-8), %,d operations of 15 kinds (fewest %,d of one kind)%n", ops, Arrays.stream(used).min().getAsInt());
        System.out.printf("  after every operation: the list from head by after links, the same from tail by before links, iteration order, values: %,d checks, %d disagreements (first: %s)%n", checks, bad, first == null ? "-" : first);

        // 2. which calls move a key in access order
        System.out.println("\nwhich calls move key 1 to the end, in a map built as [1, 2, 3] (access order / insertion order):");
        Map<String, Consumer<LinkedHashMap<Integer, Integer>>> calls = new LinkedHashMap<>();
        calls.put("get(1)", m -> m.get(1)); calls.put("getOrDefault(1, 0)", m -> m.getOrDefault(1, 0)); calls.put("get(9), absent", m -> m.get(9));
        calls.put("containsKey(1)", m -> m.containsKey(1)); calls.put("containsValue(10)", m -> m.containsValue(10)); calls.put("put(1, 11), existing", m -> m.put(1, 11));
        calls.put("putIfAbsent(1, 11), existing", m -> m.putIfAbsent(1, 11)); calls.put("replace(1, 11)", m -> m.replace(1, 11)); calls.put("merge(1, 1, sum)", m -> m.merge(1, 1, Integer::sum));
        calls.put("compute(1, v + 1)", m -> m.compute(1, (x, y) -> y + 1)); calls.put("computeIfAbsent(1, ...), existing", m -> m.computeIfAbsent(1, x -> 0)); calls.put("computeIfPresent(1, v + 1)", m -> m.computeIfPresent(1, (x, y) -> y + 1));
        calls.put("entrySet() iteration, setValue on 1", m -> { for (var e : m.entrySet()) if (e.getKey() == 1) e.setValue(11); }); calls.put("keySet().contains(1)", m -> m.keySet().contains(1));
        calls.put("putLast(1, 11)", m -> m.putLast(1, 11)); calls.put("putAll({1: 11})", m -> m.putAll(Map.of(1, 11)));
        for (var c : calls.entrySet()) {
            String[] res = new String[2];
            for (int mode = 0; mode < 2; mode++) { LinkedHashMap<Integer, Integer> m = new LinkedHashMap<>(16, 0.75f, mode == 0); m.put(1, 10); m.put(2, 20); m.put(3, 30); c.getValue().accept(m); res[mode] = m.keySet().toString(); }
            System.out.printf("  %-38s %-10s %s%n", c.getKey(), res[0], res[1]);
        }

        // 3. an LRU cache of 3
        Lru<String, Integer> lru = new Lru<>(3, true); StringBuilder sb = new StringBuilder();
        for (String s : "put a, put b, put c, get a, put d, get b, put e, get c".split(", ")) { String[] p = s.split(" "); if (p[0].equals("put")) lru.put(p[1], 0); Object g = p[0].equals("get") ? lru.get(p[1]) : null;
            sb.append(String.format("  %-6s -> %-10s%s%n", s, lru.keySet(), p[0].equals("get") ? (g == null ? " (miss)" : " (hit)") : "")); }
        System.out.print("\nan LRU cache of 3 (access order, removeEldestEntry when size > 3):\n" + sb);
        Lru<String, Integer> ins = new Lru<>(3, false); for (String s : List.of("a", "b", "c")) ins.put(s, 0); ins.get("a"); ins.put("d", 0);
        System.out.println("  the same with insertion order (a FIFO cache): put a, b, c, get a, put d -> " + ins.keySet());

        // 4. putFirst on a full LRU cache, and eviction only on new keys
        Lru<String, Integer> pf = new Lru<>(3, true); for (String s : List.of("a", "b", "c")) pf.put(s, 0); pf.putFirst("z", 0);
        System.out.println("\nputFirst(z) on a full LRU cache [a, b, c] -> " + pf.keySet() + " (z went to the head, then the head was evicted)");
        Lru<String, Integer> ex = new Lru<>(3, true); for (String s : List.of("a", "b", "c")) ex.put(s, 0); ex.put("a", 1);
        System.out.println("put(a, 1), an existing key, on a full cache [a, b, c] -> " + ex.keySet() + ": no eviction; removeEldestEntry runs only after a new key");

        // 5. a get while iterating
        System.out.println("\nget() inside a for-each over keySet(), on [1, 2, 3]:");
        for (boolean acc : new boolean[] { true, false }) { LinkedHashMap<Integer, Integer> m = new LinkedHashMap<>(16, 0.75f, acc); m.put(1, 1); m.put(2, 2); m.put(3, 3); String out;
            try { for (Integer k : m.keySet()) m.get(k); out = "fine, order " + m.keySet(); } catch (ConcurrentModificationException e) { out = "ConcurrentModificationException"; }
            System.out.printf("  %-16s %s%n", acc ? "access order:" : "insertion order:", out); }

        // 6. sequenced views (JDK 21)
        LinkedHashMap<String, Integer> sq = new LinkedHashMap<>(); for (String s : List.of("x", "y", "z")) sq.put(s, s.charAt(0) - 'w');
        System.out.printf("%nJDK 21 SequencedMap on {x=1, y=2, z=3}: firstEntry %s, lastEntry %s, reversed() %s, sequencedKeySet().reversed() %s%n", sq.firstEntry(), sq.lastEntry(), sq.reversed(), sq.sequencedKeySet().reversed());
        var rv = sq.reversed(); rv.put("w", 0); System.out.println("  reversed().put(w, 0): the map is now " + sq + ", the view " + rv);
        rv.putLast("v", 0); System.out.println("  reversed().putLast(v, 0): the map is now " + sq + ", the view " + rv);

        // 7. a tree bin keeps the order
        record C(int id) implements Comparable<C> { public int hashCode() { return 7; } public int compareTo(C o) { return Integer.compare(id, o.id); } public String toString() { return "c" + id; } }
        LinkedHashMap<C, Integer> tb = new LinkedHashMap<>(64); int[] ids = { 5, 3, 9, 1, 7, 2, 8, 0, 6, 4, 11, 10 }; for (int id : ids) tb.put(new C(id), id);
        Object bin = ((Object[]) get(TABLE, tb))[7];
        System.out.printf("%n12 keys with the same hashCode in a table of 64: bin 7 holds a %s; iteration order %s (insertion order kept)%n", bin.getClass().getSimpleName(), tb.keySet());

        // 8. the table never shrinks, but iteration follows the list
        LinkedHashMap<Integer, Integer> big = new LinkedHashMap<>(); HashMap<Integer, Integer> hb = new HashMap<>();
        for (int i = 0; i < 1_000_000; i++) { big.put(i, i); hb.put(i, i); } for (int i = 1_000; i < 1_000_000; i++) { big.remove(i); hb.remove(i); }
        System.out.printf("%nafter 1,000,000 puts and 999,000 removes: table length LinkedHashMap %,d, HashMap %,d; entries %,d; an iteration walks %,d list links in LinkedHashMap and scans %,d slots in HashMap%n",
            tableLen(big), tableLen(hb), big.size(), big.size(), tableLen(hb));
    }
}
```

Real output (JDK 21):

```text
model check: 400 random runs (insertion or access order, no cap or an LRU cap of 1-8), 58,329 operations of 15 kinds (fewest 3,754 of one kind)
  after every operation: the list from head by after links, the same from tail by before links, iteration order, values: 58,329 checks, 0 disagreements (first: -)

which calls move key 1 to the end, in a map built as [1, 2, 3] (access order / insertion order):
  get(1)                                 [2, 3, 1]  [1, 2, 3]
  getOrDefault(1, 0)                     [2, 3, 1]  [1, 2, 3]
  get(9), absent                         [1, 2, 3]  [1, 2, 3]
  containsKey(1)                         [1, 2, 3]  [1, 2, 3]
  containsValue(10)                      [1, 2, 3]  [1, 2, 3]
  put(1, 11), existing                   [2, 3, 1]  [1, 2, 3]
  putIfAbsent(1, 11), existing           [2, 3, 1]  [1, 2, 3]
  replace(1, 11)                         [2, 3, 1]  [1, 2, 3]
  merge(1, 1, sum)                       [2, 3, 1]  [1, 2, 3]
  compute(1, v + 1)                      [2, 3, 1]  [1, 2, 3]
  computeIfAbsent(1, ...), existing      [2, 3, 1]  [1, 2, 3]
  computeIfPresent(1, v + 1)             [2, 3, 1]  [1, 2, 3]
  entrySet() iteration, setValue on 1    [1, 2, 3]  [1, 2, 3]
  keySet().contains(1)                   [1, 2, 3]  [1, 2, 3]
  putLast(1, 11)                         [2, 3, 1]  [2, 3, 1]
  putAll({1: 11})                        [2, 3, 1]  [1, 2, 3]

an LRU cache of 3 (access order, removeEldestEntry when size > 3):
  put a  -> [a]       
  put b  -> [a, b]    
  put c  -> [a, b, c] 
  get a  -> [b, c, a]  (hit)
  put d  -> [c, a, d] 
  get b  -> [c, a, d]  (miss)
  put e  -> [a, d, e] 
  get c  -> [a, d, e]  (miss)
  the same with insertion order (a FIFO cache): put a, b, c, get a, put d -> [b, c, d]

putFirst(z) on a full LRU cache [a, b, c] -> [a, b, c] (z went to the head, then the head was evicted)
put(a, 1), an existing key, on a full cache [a, b, c] -> [b, c, a]: no eviction; removeEldestEntry runs only after a new key

get() inside a for-each over keySet(), on [1, 2, 3]:
  access order:    ConcurrentModificationException
  insertion order: fine, order [1, 2, 3]

JDK 21 SequencedMap on {x=1, y=2, z=3}: firstEntry x=1, lastEntry z=3, reversed() {z=3, y=2, x=1}, sequencedKeySet().reversed() [z, y, x]
  reversed().put(w, 0): the map is now {x=1, y=2, z=3, w=0}, the view {w=0, z=3, y=2, x=1}
  reversed().putLast(v, 0): the map is now {v=0, x=1, y=2, z=3, w=0}, the view {w=0, z=3, y=2, x=1, v=0}

12 keys with the same hashCode in a table of 64: bin 7 holds a TreeNode; iteration order [c5, c3, c9, c1, c7, c2, c8, c0, c6, c4, c11, c10] (insertion order kept)

after 1,000,000 puts and 999,000 removes: table length LinkedHashMap 2,097,152, HashMap 2,097,152; entries 1,000; an iteration walks 1,000 list links in LinkedHashMap and scans 2,097,152 slots in HashMap
```

What it shows:
- **The model holds:** 0 disagreements in 58,329 checks over 400 random runs. Every one of the 15 kinds of call ran at least 3,754 times. The list from `head` and the list from `tail` always agreed, and iteration always followed the list.
- **What counts as an access:** in access order, every call that finds key 1 and goes through the map moved it to the end. That covers `get`, `getOrDefault`, `put`, `putIfAbsent`, `replace`, `merge`, `compute`, `computeIfAbsent` and `computeIfPresent`, and also `putAll`, which puts one key at a time. Some calls left the order alone:
  - `containsKey`, `containsValue` and `keySet().contains`;
  - `get` of an absent key;
  - `setValue` on an entry during iteration, which changes the value without going through the map's lookup.
  - In insertion order, nothing but `putLast` moved it.
- **The LRU cache of 3:** `get a` moved a to the end, so `put d` evicted b, the least recently used, and the later `get b` missed. With insertion order the same trace evicted a, because a FIFO cache ignores reads.
- **Eviction happens only after a new key:** `put(a, 1)` on a full cache moved a but evicted nothing.
- **`putFirst` on a full LRU cache evicts the key it adds:** the new z went to the head, the size became 4, and `removeEldestEntry` removed the head, which was z. The map stayed [a, b, c]. The model predicted this from the two rules (a new `putFirst` key goes to the front; eviction removes the head).
- **A `get` inside a for-each throws in access order:** moving the entry is a structural change to the list, so the iterator's next step threw `ConcurrentModificationException`. In insertion order the same loop was fine.
- **`reversed()` is a view, and `put` on it is the map's `put`:** `reversed().put(w, 0)` added w at the end of the map, so at the start of the view. `reversed().putLast(v, 0)` put v at the end of the view, which is the start of the map.
- **Tree bins keep the order:** 12 keys with the same hash code in a table of 64 made bin 7 a tree (`TreeNode`, which in the JDK extends `LinkedHashMap.Entry`), and iteration still gave insertion order.
- **The table never shrinks, but iteration doesn't care:** after 1,000,000 puts and 999,000 removes both tables were still 2,097,152 slots. An iteration over the 1,000 entries left walks 1,000 links in `LinkedHashMap`, but `HashMap`'s iterator scans all 2,097,152 slots to find them (timed in section 4).

## 4. Speed, timed
> **In one line:** insertion order costs little over HashMap; access order turns every hit into writes; iteration over a shrunk map is where the list wins.
>
> **Picture:** the cloakroom attendant with and without the string: finding a coat is the same; listing coats after a busy night is far quicker by the string; and retying the string on every visit slows the counter.

```java
import java.lang.management.*; import java.util.*;

public class LhmBench {                                                         // LinkedHashMap against HashMap: put, get in both orders, iteration after a shrink, memory; times change on every run
    static long med(long[] v) { long[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static long alloc() { return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes(); }
    interface Mk { Map<Integer, Integer> mk(); }
    public static void main(String[] a) {
        int n = 1_000_000; Random r = new Random(8); Integer[] keys = new Integer[n], probe = new Integer[n];
        for (int i = 0; i < n; i++) keys[i] = r.nextInt(); for (int i = 0; i < n; i++) probe[i] = keys[r.nextInt(n)];
        Mk[] mks = { HashMap::new, LinkedHashMap::new, () -> new LinkedHashMap<>(16, 0.75f, true) }; String[] names = { "HashMap", "LinkedHashMap (insertion order)", "LinkedHashMap (access order)" };
        long sink = 0; double[] put = new double[3], get = new double[3];
        for (int k = 0; k < 3; k++) {
            long[] tp = new long[5], tg = new long[5];
            for (int rep = -1; rep < 5; rep++) {
                Map<Integer, Integer> m = mks[k].mk(); long t0 = System.nanoTime(); for (Integer x : keys) m.put(x, x); long t1 = System.nanoTime();
                for (Integer x : probe) sink += m.get(x); long t2 = System.nanoTime();
                if (rep >= 0) { tp[rep] = t1 - t0; tg[rep] = t2 - t1; }
            }
            put[k] = med(tp) / (double) n; get[k] = med(tg) / (double) n;
        }
        for (int k = 0; k < 3; k++) System.out.printf("%-32s put %.1f ns, get %.1f ns%n", names[k], put[k], get[k]);
        double[] it = new double[2];
        for (int k = 0; k < 2; k++) {
            Map<Integer, Integer> m = mks[k].mk(); for (int i = 0; i < n; i++) m.put(i, i); for (int i = 1_000; i < n; i++) m.remove(i);
            long[] t = new long[5]; for (int rep = -3; rep < 5; rep++) { long t0 = System.nanoTime(); for (int q = 0; q < 100; q++) for (var e : m.entrySet()) sink += e.getKey(); if (rep >= 0) t[rep] = System.nanoTime() - t0; }
            it[k] = med(t) / 100.0 / 1_000.0;
        }
        System.out.printf("one iteration over 1,000 entries left after 1,000,000 puts and 999,000 removes: HashMap %.1f us, LinkedHashMap %.1f us%n", it[0], it[1]);
        long[] mem = new long[2];
        for (int k = 0; k < 2; k++) { Map<Integer, Integer> m = mks[k].mk(); long b0 = alloc(); for (Integer x : keys) m.put(x, x); mem[k] = alloc() - b0; sink += m.size(); }
        System.out.printf("allocated while building from pre-boxed keys (%,d distinct): HashMap %,d bytes, LinkedHashMap %,d bytes, difference %,d%n", new HashSet<>(Arrays.asList(keys)).size(), mem[0], mem[1], mem[1] - mem[0]);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
HashMap                          put 116.7 ns, get 32.0 ns
LinkedHashMap (insertion order)  put 135.3 ns, get 40.6 ns
LinkedHashMap (access order)     put 165.7 ns, get 140.6 ns
one iteration over 1,000 entries left after 1,000,000 puts and 999,000 removes: HashMap 2128.3 us, LinkedHashMap 9.2 us
allocated while building from pre-boxed keys (999,880 distinct): HashMap 48,774,392 bytes, LinkedHashMap 56,773,432 bytes, difference 7,999,040
```

- **One thread, 1,000,000 random `Integer` keys (999,880 distinct), pre-boxed,** over 7 runs:

  | Map | Put (ns) | Get, 1,000,000 random hits (ns) |
  |---|---|---|
  | `HashMap` | 104.6–116.7 | 27.4–32.0 |
  | `LinkedHashMap`, insertion order | 116.5–138.6 | 38.4–43.4 |
  | `LinkedHashMap`, access order | 118.0–186.0 | 87.5–179.6 |

  - **Gets:** in access order every hit relinks its entry at the tail (section 3), and gets were the slowest of the three in every run. A get in insertion order does no extra linking, yet it was slower than `HashMap`'s in every run as well; I did not measure why.
  - **Puts:** both `LinkedHashMap` orders were slower than `HashMap` in each of the 7 runs. Neither order was consistently faster than the other. A `LinkedHashMap` put also links the new entry at the tail, but I did not separate that cost from the rest.
- **Iteration after a shrink:** one pass over the 1,000 entries left took 1,940–2,365 µs with `HashMap` (scanning 2,097,152 slots) and 9.1–43.8 µs with `LinkedHashMap` (1,000 links).
- **Memory:** building the map allocated exactly 7,999,040 bytes more for `LinkedHashMap`. By hand, that is 999,880 × 8: two 4-byte references per entry, the same in all 7 runs.

## 5. Patterns in production practice
> **In one line:** use it for a stable order, an LRU or FIFO cache in one thread, and ordered JSON-like output; use something else for concurrency or sorting.
>
> **Picture:** the cloakroom's house rules.

- **A small LRU cache:** `new LinkedHashMap<>(16, 0.75f, true)` with `removeEldestEntry` returning `size() > cap` (section 3). It is not thread-safe: in access order even `get` writes, so wrap every call in one lock, or use a concurrent cache library (Caffeine, as I know it, with TinyLFU admission; LLD Day 76 covers the sketch inside it).
- **A FIFO cache or a bounded history:** the same with insertion order.
- **Stable output order:** deduplicate while keeping first-seen order (`new LinkedHashMap<>()` or `LinkedHashSet`), building JSON objects whose fields keep the insertion order, or grouping with `Collectors.groupingBy(f, LinkedHashMap::new, toList())`.
- **Expiry by age:** in insertion order the head is the oldest insert; to refresh an entry's age, remove and re-put it (plain `put` of an existing key keeps its place).
- **Sorted keys** need `TreeMap` (Day 78), not this: the order here is the history of calls, not the keys.
- **Presize:** `LinkedHashMap.newLinkedHashMap(expectedEntries)` (JDK 19) accounts for the load factor, like `HashMap.newHashMap`.

## 6. Java built-ins used today, explained
> **In one line:** the three-argument constructor, `removeEldestEntry`, the sequenced methods, and the reflection flag.
>
> **Picture:** the labels on the cloakroom's levers.

- **`LinkedHashMap(int initialCapacity, float loadFactor, boolean accessOrder)`:** the only way to get access order.
- **`protected boolean removeEldestEntry(Map.Entry<K, V> eldest)`:** override it to bound the size; it removes at most one entry per insertion.
- **`putFirst(k, v)`, `putLast(k, v)` (JDK 21):** insert or move to that end in either order.
- **`firstEntry`, `lastEntry`, `pollFirstEntry`, `pollLastEntry` (JDK 21):** the ends; `poll` removes. The entries returned are snapshots, as I know the specification, and don't support `setValue`.
- **`reversed()` (JDK 21):** a view in the opposite order; changes through it change the map.
- **`LinkedHashSet`:** a `LinkedHashMap` underneath, in insertion order.
- **`--add-opens java.base/java.util=ALL-UNNAMED`:** lets reflection read the package's private fields.

## 7. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the cloakroom's list of tangled strings.

1. **Expecting `put` of an existing key to move it in insertion order:** it doesn't; remove and re-put, or `putLast`.
2. **Calling `get` while iterating an access-ordered map** (`ConcurrentModificationException`).
3. **Expecting `containsKey` to count as a use in an LRU cache:** it doesn't move the key.
4. **`putFirst` into a full LRU cache:** the new key is evicted at once.
5. **A weight-bounded cache with `removeEldestEntry`:** it removes at most one entry per insert, so one heavy insert can leave the cache over its limit; remove in a loop instead.
6. **Sharing an LRU `LinkedHashMap` between threads with only reads unlocked:** reads write the list in access order.
7. **Reading `reversed().put` as "put first":** it is the map's `put`.
8. **Expecting key order:** use `TreeMap`.
9. **Forgetting that `HashMap` iteration costs the table's size:** after a large shrink a `HashMap` iteration scanned 2,097,152 slots for 1,000 entries (1,940–2,365 against 9.1–43.8 µs).

## 8. Every-corner checklist
> **In one line:** tick each before you rely on the order.
>
> **Picture:** the inspector's form.

- [ ] Insertion or access order chosen in the constructor.
- [ ] For an LRU: access order, `removeEldestEntry` with `size() > cap`, no `get` during iteration.
- [ ] Which calls count as a use: the finding calls, not `containsKey` or `setValue`.
- [ ] `putFirst` and `putLast` understood, including on a full cache.
- [ ] One lock around every call if threads share it.
- [ ] Presized with `newLinkedHashMap(n)` if the count is known.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the cloakroom's FAQ.

1. **How does LinkedHashMap keep order?** Each entry has `before` and `after` links; new entries go at the tail; iteration walks from the head.
2. **What does accessOrder do?** Every call that finds a key moves its entry to the tail, so the head is the least recently used.
3. **Implement an LRU cache.** Extend `LinkedHashMap` with access order and override `removeEldestEntry` to return `size() > capacity` (section 3).
4. **Why did my LRU cache throw ConcurrentModificationException?** A `get` inside an iteration moves the entry, which changes the list's structure.
5. **What does it cost over HashMap?** 8 bytes per entry (measured exactly) and some time on writes; in access order, writes on every hit (87.5–179.6 against 27.4–32.0 ns per get here).
6. **Is it thread-safe?** No, and in access order not even for concurrent reads.
7. **LinkedHashMap or TreeMap?** History order with O(1) operations, or key order with O(log n) and range queries.
8. **When is iteration faster than HashMap's?** When the table is much bigger than the entry count: 1,000 entries in 2,097,152 slots here.

## 10. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the cloakroom's incident log.

1. **"The LRU cache evicts entries that are read all the time."** It was built in insertion order (the default constructor), so it is a FIFO cache; or the reads use `containsKey`.
2. **"Our cache throws ConcurrentModificationException in a report loop."** The loop calls `get` on an access-ordered map; iterate over `entrySet` and use `getValue`.
3. **"Cache entries vanish right after being added."** `putFirst` into a full cache, or a `removeEldestEntry` that compares with the wrong size.
4. **"The cache sometimes holds more than its byte limit."** `removeEldestEntry` removes one entry per insert; loop.
5. **"Throughput dropped after making the cache shared."** A lock around every call, including reads, because reads write in access order; shard it, or use a concurrent cache.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 80 practice problems](day-80-practice-problems.md): 12 Java problems on insertion order, access order, an LRU cache, `putFirst` and `putLast`, hit ratios, FIFO against LRU, expiry by age, reversed views, iteration cost, memory per entry, a weight-bounded cache, and relinking an entry by hand.
- **Quick revision:**
  - HashMap plus `before`/`after` links, head and tail; 8 bytes more per entry.
  - Insertion order by default; access order moves every found key to the tail.
  - `removeEldestEntry` after a new key only; at most one removal.
  - `putFirst`/`putLast` move in either order; `reversed().put` is the map's `put`.
  - No `get` during iteration in access order; not thread-safe.
