# Backend Day 84: How CopyOnWriteArrayList and ConcurrentSkipListMap Work Inside (two thread-safe collections that never make a reader wait: a list that copies its whole array on every change and swaps in the copy, so an iterator is a frozen snapshot, and a sorted map built as a linked list with "express lanes" of random height above it, changed with compare-and-set instead of locks; my rules for when the list copies agreed with the real class in 1,000 random runs while four plausible variants didn't, the skip list matched a `TreeMap` and kept its structure clean after 101,110 operations, a quarter of the keys got an express lane and each lane above held half of the one below, and building 20,000 elements one add at a time copied 199,990,000 references)

**Goal:**
- Know how `CopyOnWriteArrayList` works: one `volatile` array, writes that copy it under a lock and publish the copy, reads and iterators that use whichever array they started with.
- Know exactly which operations copy, including the surprising ones: `set` to the same object doesn't, `clear()` on an empty list does, `sort` always does.
- Know how `ConcurrentSkipListMap` works: a sorted linked list of nodes, index levels of random height above it, a lazily created head, and no locks.
- Check both against the real classes after every step of random runs, reading their private fields.
- Show what that means in practice: snapshot iterators, readers that never see a half-built list, weakly consistent iteration, exact concurrent counting with `merge`, keys that are equal by `compareTo`, and live views.
- Time reads, writes and iteration against `ArrayList`, a synchronized list, `TreeMap` and `ConcurrentHashMap`.
- Ready for: "How does CopyOnWriteArrayList work and when would you use it?", "Why is iterating it safe?", "What is a skip list?", "Why is there no ConcurrentTreeMap?", "Which concurrent sorted map do you use?", "What does weakly consistent mean?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED CowSkipLab.java` on JDK 21 (about 2 s). The flag lets the program read the private fields `array`, `head`, `node`, `down`, `right`, `key`, `val`, `next` and `adder`; without it, it prints the flag it needs and stops. The timed part: `java CowSkipTimed.java` (about 7 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `CowSkipLab` printed the same output on 6 runs (md5 `82c05b5b`), and on a 7th while 8 busy loops of mine kept every CPU occupied; the pasted output is an 8th.
- **How threaded experiments give the same output every time:** they print only facts that hold whatever the timing (every snapshot was a prefix, all keys present, the total exact), never counts that depend on it.
- **The list check:**
  - **1,000 random runs** of up to 60 operations each: adds, inserts, `set` to the same object, to an equal new object or to another, removes by index and by object, `addIfAbsent`, `removeIf`, `clear`, `sort`, `addAll` of 0 to 2 elements, reads, and iterators kept for later.
  - **The model** is an `ArrayList` plus my rules for when a new array is installed: every operation that changes the contents or replaces an element with another object, plus `clear` and `sort` always; nothing else.
  - **Checked after every step:** the elements by identity, whether the private `array` field now holds a different array, and that its length equals the size. At the end, every saved iterator must replay the contents it started with, and `iterator.remove()` must throw.
  - **Four broken rule sets** ran beside mine on the same steps (section 3).
- **The skip-list check:**
  - **1,000 random runs** of up to 200 `put`, `putIfAbsent`, `remove`, `merge`, `replace`, `pollFirstEntry` and `pollLastEntry`, each compared with a `TreeMap` by return value, followed by a round of `floorKey`, `ceilingKey`, `lowerKey`, `higherKey`, `headMap` and `tailMap` sizes, `size`, `firstKey` and the descending map's first key.
  - **The structure, walked after every operation:** the base list holds exactly the model's entries in order, with no marker or deleted node left behind; every index level is in order, points only at live nodes, sits above the same node all the way down, and is a subset of the level below.
- `CowSkipTimed` times each case twice untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted).
- What I say about the JDK source and the history of these classes is as I know it; the programs show only what their outputs show. The rules I checked were written from my reading of the classes and then tested against the running JDK, in a probe program first and then in the lab.
- **Things I changed after a run:**
  - **The first skip-list walk crashed** on a map that had never been written to: its `head` field is `null` until the first insert. The walk now accepts no head only while the model is empty, and counts those walks.
  - **I removed printed numbers that depend on the random index heights:** the count of index entries checked, and the ratios of levels 2 to 5 to the level below. A build run printed 0.49 for level 5 where 6 runs had printed 0.50 (level 4 holds only about 31,000 entries, so that ratio varies by about 0.003). The program now prints whether each ratio is within 0.02 of 1/2, and level 1's share, which varies by about 0.0004. For the same reason I widened the bound on the number of levels from 15–24 to 12–28 and stopped printing whether removes changed it, after a probe of 40 trials found 16 to 20 levels and two heights that dropped.
- It builds on backend [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (compare-and-set), [Day 78](day-78-how-treemap-works-inside.md) (`TreeMap`), [Day 79](day-79-how-concurrenthashmap-works-inside.md) (`ConcurrentHashMap`, including `LongAdder`-style counting) and [Day 77](day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md) (`ArrayList`), and on LLD [Day 81](../low-level-design/day-81-persistent-hash-map-hamt.md) (immutable versions shared by readers).

---

## 1. Simple explanation
> **In one line:** one list makes every change on a private copy and swaps it in; one map keeps a sorted chain of nodes with randomly built express lanes, and both let readers go without locks.
>
> **Picture:** a notice board behind glass. To change a notice, the caretaker writes a whole new board in the back room and swaps it in; anyone reading keeps reading the board they started with. The second picture is a metro line: every station is on the local line (the base list), a quarter of them are also express stops, half of those are super-express stops, and so on. To find a station you ride the fastest line as far as it goes without passing it, then drop down a line.

- **`CopyOnWriteArrayList`:** reads use the current array with no lock. A write takes a lock, copies the array with the change, and stores the copy in the `volatile` field. An iterator holds the array it started with, so it never sees a change and never throws `ConcurrentModificationException`.
- **The cost:** every write copies the whole array: n single adds copy about n²/2 references. Use it for small lists read far more often than written: listeners, configuration, routing tables.
- **`ConcurrentSkipListMap`:** a sorted map, the concurrent counterpart of `TreeMap`. Nodes form a sorted linked list; about one key in four gets an index entry one level up, and each level above holds about half the entries of the one below, so a search skips most nodes and takes O(log n) steps on average.
- **No locks:** inserts and removes link and unlink nodes with compare-and-set; a removal first marks the node as deleted, then unlinks it, so concurrent threads can't lose each other's changes.
- **Both iterate weakly consistently or as snapshots:** neither throws because of a concurrent change.

## 2. Key definitions
> **In one line:** copy-on-write, snapshot iterator, skip list, index level, marker, weakly consistent.
>
> **Picture:** the labels on the caretaker's and the metro planner's notes.

- **Copy-on-write:** never change shared data in place; build a changed copy and publish it with one reference write. Readers see the old or the new version, never a half-changed one.
- **`array`:** the `CopyOnWriteArrayList`'s one `private transient volatile Object[]` field. Its length is always exactly the size: there is no spare capacity, because every write makes a new array anyway.
- **`lock`:** a plain `Object` the writers synchronize on (since JDK 9, as I know it; earlier versions used a `ReentrantLock`). Readers never take it.
- **Snapshot iterator:** an iterator over the array that existed when it was created; `remove`, `set` and `add` on it throw `UnsupportedOperationException`.
- **Skip list:** a sorted linked list with extra levels of links, each skipping more nodes, with each node's height chosen at random (William Pugh, 1990, as I know it).
- **Base list and index levels:** in `ConcurrentSkipListMap`, `Node` (`key`, `val`, `next`) forms the base list starting at a header node with no key; `Index` (`node`, `down`, `right`) entries form the levels, and the `head` field points at the top level's first index.
- **Deletion:** a removed node's `val` is set to `null`, a marker node is linked after it, and then it is unlinked; that is why the map rejects `null` values (null means "deleted"), as I know it.
- **Weakly consistent:** an iterator or view that reflects the map at some point at or after its creation, never throws because of concurrent changes, and sees each key at most once; it may or may not see changes made while it runs.

## 3. The program: rules checked against the real classes, and eleven experiments
> **In one line:** check the list's copy rules and the map's structure after every step of 2,000 random runs, then show each property on its own.
>
> **Picture:** an inspector who reads the caretaker's back room and walks every metro line after each change.

```java
import java.lang.reflect.*; import java.math.BigDecimal; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

public class CowSkipLab {                                                        // CopyOnWriteArrayList and ConcurrentSkipListMap inside: rules checked against the real classes, then experiments
    static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();
    static Object read(Object o, String name) {                                 // a private field, through reflection (needs --add-opens java.base/java.util.concurrent=ALL-UNNAMED)
        try {
            Field f = FIELDS.computeIfAbsent(o.getClass().getName() + "." + name, k -> {
                for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) try { Field x = c.getDeclaredField(name); x.setAccessible(true); return x; } catch (NoSuchFieldException e) { }
                throw new IllegalStateException("no field " + name);
            });
            return f.get(o);
        } catch (InaccessibleObjectException | IllegalAccessException e) { throw new IllegalStateException("run with --add-opens java.base/java.util.concurrent=ALL-UNNAMED", e); }
    }
    static Object[] array(CopyOnWriteArrayList<?> l) { return (Object[]) read(l, "array"); }
    record V(int v) { }                                                         // equal by value, distinct by identity: new V(3) equals new V(3) but isn't the same object

    // ---------------------------------------------------------------- 1. CopyOnWriteArrayList: which operations install a new array
    static final String[] RULES = { "my reading", "set always copies, even the same object", "clear of an empty list keeps its array", "every write copies, even one that changes nothing", "sort copies only when the order changes" };
    static boolean predict(String rule, String op, boolean changes) {           // changes: the operation changes the contents (or the identity of an element)
        switch (op) {
            case "read", "iterator": return false;
            case "set same": return rule.startsWith("set always") || rule.startsWith("every write");
            case "clear": return changes || !rule.startsWith("clear of an empty");
            case "sort": return rule.startsWith("sort copies only") ? changes : true;
            default: return changes || rule.startsWith("every write");          // add, add at, set, remove, remove object, addIfAbsent, removeIf, addAll
        }
    }
    static String cowRun(long seed, long[] st, boolean[] wrong) {               // st: ops, copies, iterators checked; wrong[r]: rule set r mispredicted at least once
        SplittableRandom r = new SplittableRandom(seed); CopyOnWriteArrayList<V> l = new CopyOnWriteArrayList<>(); List<V> m = new ArrayList<>();
        List<Iterator<V>> its = new ArrayList<>(); List<List<V>> snaps = new ArrayList<>(); V[] pool = new V[6]; for (int i = 0; i < 6; i++) pool[i] = new V(i);
        int steps = 1 + r.nextInt(60);
        for (int s = 0; s < steps; s++) {
            Object[] before = array(l); int k = r.nextInt(15); String op; boolean ch;
            V e = pool[r.nextInt(6)];
            switch (k) {
                case 0, 1 -> { op = "add"; ch = true; l.add(e); m.add(e); }
                case 2 -> { op = "add at"; ch = true; int i = r.nextInt(m.size() + 1); l.add(i, e); m.add(i, e); }
                case 3 -> { if (m.isEmpty()) { op = "read"; ch = false; break; } int i = r.nextInt(m.size()); op = "set same"; ch = false; l.set(i, l.get(i)); }
                case 4 -> { if (m.isEmpty()) { op = "read"; ch = false; break; } int i = r.nextInt(m.size()); V eq = new V(m.get(i).v()); op = "set"; ch = true; l.set(i, eq); m.set(i, eq); }   // equal, not the same object
                case 5 -> { if (m.isEmpty()) { op = "read"; ch = false; break; } int i = r.nextInt(m.size()); op = "set"; ch = m.get(i) != e; l.set(i, e); m.set(i, e); if (!ch) op = "set same"; }
                case 6 -> { if (m.isEmpty()) { op = "read"; ch = false; break; } int i = r.nextInt(m.size()); op = "remove"; ch = true; l.remove(i); m.remove(i); }
                case 7 -> { op = "remove object"; ch = m.remove(e); l.remove(e); }
                case 8 -> { op = "addIfAbsent"; ch = !m.contains(e); l.addIfAbsent(e); if (ch) m.add(e); }
                case 9 -> { op = "removeIf"; int v = r.nextInt(8); ch = m.removeIf(x -> x.v() == v); l.removeIf(x -> x.v() == v); }
                case 10 -> { op = "clear"; ch = !m.isEmpty(); l.clear(); m.clear(); }
                case 11 -> { op = "sort"; List<V> c = new ArrayList<>(m); Comparator<V> by = Comparator.comparingInt(V::v); m.sort(by); ch = !c.equals(m); l.sort(by); }
                case 12 -> { op = "addAll"; int n = r.nextInt(3); List<V> add = new ArrayList<>(); for (int i = 0; i < n; i++) add.add(pool[r.nextInt(6)]); ch = n > 0; l.addAll(add); m.addAll(add); }
                case 13 -> { op = "iterator"; ch = false; its.add(l.iterator()); snaps.add(new ArrayList<>(m)); }
                default -> { op = "read"; ch = false; l.contains(e); l.indexOf(e); if (!m.isEmpty()) l.get(r.nextInt(m.size())); }
            }
            Object[] after = array(l); boolean copied = before != after; st[0]++; if (copied) st[1]++;
            for (int i = 0; i < RULES.length; i++) if (predict(RULES[i], op, ch) != copied) { if (i == 0) return "step " + s + " " + op + ": copied " + copied; wrong[i] = true; }
            if (!sameElements(l, m)) return "step " + s + " " + op + ": contents " + l + " vs " + m;
            if (after.length != m.size()) return "step " + s + ": array length " + after.length + " for " + m.size() + " elements";
        }
        for (int i = 0; i < its.size(); i++) { List<V> got = new ArrayList<>(); its.get(i).forEachRemaining(got::add); st[2]++; if (!sameElements(got, snaps.get(i))) return "iterator " + i + " saw " + got + " vs " + snaps.get(i); }
        try { Iterator<V> it = l.iterator(); if (it.hasNext()) { it.next(); it.remove(); return "iterator.remove worked"; } } catch (UnsupportedOperationException ok) { }
        return null;
    }
    static boolean sameElements(List<V> a, List<V> b) { if (a.size() != b.size()) return false; for (int i = 0; i < a.size(); i++) if (a.get(i) != b.get(i)) return false; return true; }   // by identity

    // ---------------------------------------------------------------- 2. ConcurrentSkipListMap: contents against a TreeMap, structure walked after every operation
    static String structure(ConcurrentSkipListMap<Integer, Integer> m, TreeMap<Integer, Integer> model, long[] st) {   // st: ..., index entries, levels, walks with no head
        Object head = read(m, "head"); if (head == null) { st[5]++; return model.isEmpty() ? null : "no head but " + model.size() + " keys"; }   // the head is created on the first insert
        Object hdr = read(head, "node"); if (read(hdr, "key") != null) return "header has a key";
        List<Object> base = new ArrayList<>(); Set<Object> live = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object n = read(hdr, "next"); n != null; n = read(n, "next")) { base.add(n); if (read(n, "key") == null || read(n, "val") == null) return "a marker or deleted node left in the base list"; live.add(n); }
        if (base.size() != model.size()) return "base list has " + base.size() + " nodes, model " + model.size();
        int j = 0; for (var e : model.entrySet()) { Object n = base.get(j++); if (!e.getKey().equals(read(n, "key")) || !e.getValue().equals(read(n, "val"))) return "base list differs at " + e.getKey(); }
        List<Set<Object>> levels = new ArrayList<>();
        for (Object h = head; h != null; h = read(h, "down")) {
            if (read(h, "node") != hdr) return "a head index not on the header";
            Set<Object> lv = Collections.newSetFromMap(new IdentityHashMap<>()); Integer prev = null;
            for (Object x = read(h, "right"); x != null; x = read(x, "right")) {
                Object n = read(x, "node"); Integer key = (Integer) read(n, "key");
                if (!live.contains(n)) return "an index entry for a removed key " + key;
                if (prev != null && prev >= key) return "an index level out of order";
                Object d = read(x, "down"); if (d != null && read(d, "node") != n) return "a tower not aligned at " + key;
                prev = key; lv.add(n); st[3]++;
            }
            levels.add(lv);
        }
        for (int i = 0; i + 1 < levels.size(); i++) if (!levels.get(i + 1).containsAll(levels.get(i))) return "a level not a subset of the one below";
        st[4] += levels.size(); return null;
    }
    static String skipRun(long seed, long[] st) {                               // st: ops, queries, checks
        SplittableRandom r = new SplittableRandom(seed); ConcurrentSkipListMap<Integer, Integer> m = new ConcurrentSkipListMap<>(); TreeMap<Integer, Integer> t = new TreeMap<>();
        int range = 4 + r.nextInt(120), steps = 1 + r.nextInt(200);
        for (int s = 0; s < steps; s++) {
            int k = r.nextInt(range), v = r.nextInt(100), op = r.nextInt(9); Object a, b;
            switch (op) {
                case 0, 1, 2 -> { a = m.put(k, v); b = t.put(k, v); }
                case 3 -> { a = m.putIfAbsent(k, v); b = t.putIfAbsent(k, v); }
                case 4, 5 -> { a = m.remove(k); b = t.remove(k); }
                case 6 -> { a = m.merge(k, v, Integer::sum); b = t.merge(k, v, Integer::sum); }
                case 7 -> { a = m.replace(k, v); b = t.replace(k, v); }
                default -> { if (r.nextBoolean()) { a = m.pollFirstEntry(); b = t.pollFirstEntry(); } else { a = m.pollLastEntry(); b = t.pollLastEntry(); } }
            }
            st[0]++; if (!Objects.equals(a, b)) return "step " + s + ": returned " + a + ", model " + b;
            int q = r.nextInt(range + 2) - 1; st[1]++;
            if (!Objects.equals(m.floorKey(q), t.floorKey(q)) || !Objects.equals(m.ceilingKey(q), t.ceilingKey(q)) || !Objects.equals(m.lowerKey(q), t.lowerKey(q)) || !Objects.equals(m.higherKey(q), t.higherKey(q)))
                return "step " + s + ": navigation at " + q;
            if (m.headMap(q).size() != t.headMap(q).size() || m.tailMap(q, true).size() != t.tailMap(q, true).size() || m.size() != t.size()) return "step " + s + ": view sizes at " + q;
            if (!t.isEmpty() && (!m.firstKey().equals(t.firstKey()) || !m.descendingMap().firstKey().equals(t.lastKey()))) return "step " + s + ": first/last";
            String bad = structure(m, t, st); st[2]++; if (bad != null) return "step " + s + ": " + bad;
        }
        return null;
    }

    // ---------------------------------------------------------------- 3. experiments
    static List<Integer> levelCounts(ConcurrentSkipListMap<?, ?> m) {           // index entries per level, bottom level first
        List<Integer> c = new ArrayList<>();
        for (Object h = read(m, "head"); h != null; h = read(h, "down")) { int n = 0; for (Object x = read(h, "right"); x != null; x = read(x, "right")) n++; c.add(0, n); }
        return c;
    }
    static int deadIndex(ConcurrentSkipListMap<?, ?> m) { int d = 0; for (Object h = read(m, "head"); h != null; h = read(h, "down")) for (Object x = read(h, "right"); x != null; x = read(x, "right")) if (read(read(x, "node"), "val") == null) d++; return d; }
    static void experiments() throws Exception {
        System.out.println("1. snapshot iterators:");
        CopyOnWriteArrayList<String> c = new CopyOnWriteArrayList<>(List.of("a", "b", "c")); Iterator<String> it = c.iterator(); c.add("d"); c.remove("a");
        List<String> seen = new ArrayList<>(); it.forEachRemaining(seen::add); String rem;
        try { Iterator<String> i2 = c.iterator(); i2.next(); i2.remove(); rem = "worked"; } catch (UnsupportedOperationException e) { rem = "UnsupportedOperationException"; }
        System.out.println("   CopyOnWriteArrayList: iterator made on [a, b, c], then add d and remove a: the iterator saw " + seen + ", the list is " + c + "; iterator.remove(): " + rem);
        List<String> al = new ArrayList<>(List.of("a", "b", "c")); String cme = "no exception";
        try { for (String s : al) if (s.equals("a")) al.add("d"); } catch (ConcurrentModificationException e) { cme = "ConcurrentModificationException"; }
        System.out.println("   ArrayList: adding during a for-each: " + cme);
        System.out.println("2. which operations install a new array (the real class, read through the private field):");
        CopyOnWriteArrayList<Object> l = new CopyOnWriteArrayList<>(); V x = new V(1); l.add(x); l.add(new V(2)); l.add(new V(3));
        String[] ops = { "get(0)", "add(4)", "set(0, the same object)", "set(0, an equal new object)", "remove(an absent element)", "remove(a present element)", "addIfAbsent(a present element)", "addIfAbsent(an absent one)",
            "removeIf(matching nothing)", "removeIf(matching one)", "addAll(an empty list)", "sort(an already sorted list)", "replaceAll(e -> e)", "iterator()", "clear()", "clear() on an empty list" };
        for (String op : ops) {
            Object[] before = array(l);
            switch (op) {
                case "get(0)" -> l.get(0); case "add(4)" -> l.add(new V(4)); case "set(0, the same object)" -> l.set(0, l.get(0)); case "set(0, an equal new object)" -> l.set(0, new V(((V) l.get(0)).v()));
                case "remove(an absent element)" -> l.remove(new V(99)); case "remove(a present element)" -> l.remove(new V(4)); case "addIfAbsent(a present element)" -> l.addIfAbsent(new V(2)); case "addIfAbsent(an absent one)" -> l.addIfAbsent(new V(5));
                case "removeIf(matching nothing)" -> l.removeIf(e -> ((V) e).v() == 77); case "removeIf(matching one)" -> l.removeIf(e -> ((V) e).v() == 5); case "addAll(an empty list)" -> l.addAll(List.of());
                case "sort(an already sorted list)" -> l.sort(Comparator.comparingInt(e -> ((V) e).v())); case "replaceAll(e -> e)" -> l.replaceAll(e -> e); case "iterator()" -> l.iterator(); case "clear()" -> l.clear(); default -> l.clear();
            }
            Object[] after = array(l); System.out.printf("   %-34s %-9s array length %d, size %d%n", op, before == after ? "same" : "NEW", after.length, l.size());
        }
        int n = 20_000; System.out.printf("3. building a list of %,d by single adds copies %,d references in all (0 + 1 + ... + %,d); addAll copies %,d once%n", n, (long) n * (n - 1) / 2, n - 1, n);
        CopyOnWriteArrayList<Integer> cw = new CopyOnWriteArrayList<>(); AtomicBoolean done = new AtomicBoolean(); AtomicLong snaps = new AtomicLong(), notPrefix = new AtomicLong(), backwards = new AtomicLong();
        Thread[] readers = new Thread[4];
        for (int i = 0; i < 4; i++) { readers[i] = new Thread(() -> { int last = 0; while (!done.get() || last < n) { int k = 0; for (int v : cw) { if (v != k) notPrefix.incrementAndGet(); k++; } if (k < last) backwards.incrementAndGet(); last = k; snaps.incrementAndGet(); if (done.get() && k == n) break; } }); readers[i].start(); }
        for (int i = 0; i < n; i++) cw.add(i); done.set(true); for (Thread t : readers) t.join();
        System.out.printf("4. 4 readers iterating while a writer adds 0 to %,d: snapshots read at least 1,000: %s; snapshots that weren't 0, 1, 2, ... in order: %d; a reader seeing a shorter list than before: %d%n", n - 1, snaps.get() >= 1_000 ? "yes" : "no (" + snaps.get() + ")", notPrefix.get(), backwards.get());
        ConcurrentSkipListMap<Integer, Integer> sk = new ConcurrentSkipListMap<>(); int N = 1_000_000; for (int i = 0; i < N; i++) sk.put(i, i);
        List<Integer> lc = levelCounts(sk); boolean ratios = Math.abs(lc.get(0) / (double) N - 0.25) < 0.01; for (int i = 1; i < 5; i++) ratios &= Math.abs(lc.get(i) / (double) lc.get(i - 1) - 0.5) < 0.02;
        System.out.printf("5. index levels for %,d keys: level 1 holds %.2f of the keys; level 1 within 0.01 of 1/4 and levels 2 to 5 each within 0.02 of half the level below: %s; between 12 and 28 levels: %s%n",   // the ratios themselves vary from run to run
            N, lc.get(0) / (double) N, ratios ? "yes" : "no", lc.size() >= 12 && lc.size() <= 28 ? "yes" : "no (" + lc.size() + ")");
        long idxBefore = lc.stream().mapToLong(Integer::intValue).sum(); for (int i = 0; i < N; i += 2) sk.remove(i);
        long idxAfter = levelCounts(sk).stream().mapToLong(Integer::intValue).sum();
        System.out.printf("6. after removing every even key: index entries pointing at removed keys %d; index entries kept %.2f of before%n", deadIndex(sk), idxAfter / (double) idxBefore);
        ConcurrentSkipListMap<Integer, Integer> cm = new ConcurrentSkipListMap<>(); Thread[] ws = new Thread[8];
        for (int w = 0; w < 8; w++) { int base = w; ws[w] = new Thread(() -> { for (int i = 0; i < 50_000; i++) cm.put(i * 8 + base, base); for (int i = 0; i < 100_000; i++) cm.merge(-1 - i % 100, 1, Integer::sum); }); ws[w].start(); }
        for (Thread t : ws) t.join();
        boolean all = true; int expect = 0; for (int k : cm.tailMap(0).keySet()) all &= k == expect++; all &= expect == 400_000; int sum = 0; boolean each = true; for (int v : cm.headMap(0).values()) { sum += v; each &= v == 8_000; }
        System.out.printf("7. 8 threads: 400,000 distinct puts -> keys 0 to 399,999 all present and in order: %s; 800,000 merges onto 100 keys -> total %,d, each key 8,000: %s%n", all ? "yes" : "no", sum, each ? "yes" : "no");
        ConcurrentSkipListMap<Integer, Integer> wm = new ConcurrentSkipListMap<>(); for (int i = 0; i < 200_000; i += 2) wm.put(i, i);
        Thread adder = new Thread(() -> { for (int i = 1; i < 200_000; i += 2) wm.put(i, i); }); adder.start();
        int prev = -1, evens = 0; boolean ordered = true; String exc = "none";
        try { for (int k : wm.keySet()) { ordered &= k > prev; prev = k; if (k % 2 == 0) evens++; } } catch (RuntimeException e) { exc = e.getClass().getSimpleName(); }
        adder.join();
        System.out.printf("8. iterating while another thread inserts the odd keys: exception %s; keys in order: %s; all 100,000 even keys seen: %s; how many odd keys it saw depends on timing (not printed)%n", exc, ordered ? "yes" : "no", evens == 100_000 ? "yes" : "no");
        System.out.println("9. size(): the map keeps a " + read(wm, "adder").getClass().getSimpleName() + " (field adder), so size() sums counter cells instead of walking the list: " + wm.size());
        ConcurrentSkipListMap<BigDecimal, String> bd = new ConcurrentSkipListMap<>(); bd.put(new BigDecimal("1.0"), "first"); bd.put(new BigDecimal("1.00"), "second");
        HashMap<BigDecimal, String> hm = new HashMap<>(); hm.put(new BigDecimal("1.0"), "first"); hm.put(new BigDecimal("1.00"), "second");
        String nk, nv; try { bd.put(null, "x"); nk = "accepted"; } catch (NullPointerException e) { nk = "NullPointerException"; } try { bd.put(BigDecimal.TEN, null); nv = "accepted"; } catch (NullPointerException e) { nv = "NullPointerException"; }
        TreeMap<Integer, String> tn = new TreeMap<>(); tn.put(1, null);
        System.out.println("10. keys compare with compareTo: BigDecimal 1.0 and 1.00 -> skip list " + bd + " (size " + bd.size() + "), HashMap size " + hm.size() + "; a null key: " + nk + ", a null value: " + nv + " (a TreeMap takes a null value: " + tn + ")");
        ConcurrentSkipListMap<Integer, String> vm = new ConcurrentSkipListMap<>(Map.of(1, "a", 5, "e", 9, "i")); ConcurrentNavigableMap<Integer, String> head = vm.headMap(5); vm.put(3, "c"); vm.put(7, "g");
        String out; try { head.put(6, "f"); out = "accepted"; } catch (IllegalArgumentException e) { out = "IllegalArgumentException"; }
        System.out.println("11. views are live: headMap(5) made before put(3) and put(7) is " + head + "; putting 6 into it: " + out + "; descendingMap " + vm.descendingMap());
    }

    public static void main(String[] a) throws Exception {
        try { read(new CopyOnWriteArrayList<>(), "array"); } catch (IllegalStateException e) { System.out.println(e.getMessage()); return; }
        System.out.println("CopyOnWriteArrayList: 1,000 random runs of up to 60 operations, each checked for contents, whether a new array was installed, the array's length, and every saved iterator:");
        long[] st = new long[3]; int bad = 0; boolean[][] wrong = new boolean[1_001][RULES.length]; int[] wrongRuns = new int[RULES.length];
        for (int sd = 1; sd <= 1_000; sd++) { String res = cowRun(sd, st, wrong[sd]); if (res != null) { bad++; System.out.println("  seed " + sd + ": " + res); } for (int i = 1; i < RULES.length; i++) if (wrong[sd][i]) wrongRuns[i]++; }
        System.out.printf("  my reading of the rules: %d of 1,000 runs disagreed; %,d operations, %,d installed a new array, %,d iterators replayed their snapshot%n", bad, st[0], st[1], st[2]);
        for (int i = 1; i < RULES.length; i++) System.out.printf("  broken rule set: %-52s disagreed in %3d runs%n", RULES[i], wrongRuns[i]);
        System.out.println("ConcurrentSkipListMap: 1,000 random runs of up to 200 operations against a TreeMap, with navigation and view queries, and the base list and every index level walked after each operation:");
        long[] ss = new long[6]; int sbad = 0;
        for (int sd = 1; sd <= 1_000; sd++) { String res = skipRun(sd, ss); if (res != null) { sbad++; System.out.println("  seed " + sd + ": " + res); } }
        System.out.printf("  %d of 1,000 runs disagreed or broke a structure rule; %,d operations, %,d query rounds, %,d structure walks; %,d walks found no head yet, every one while the map was still empty%n", sbad, ss[0], ss[1], ss[2], ss[5]);
        experiments();
    }
}
```

Real output (JDK 21):

```text
CopyOnWriteArrayList: 1,000 random runs of up to 60 operations, each checked for contents, whether a new array was installed, the array's length, and every saved iterator:
  my reading of the rules: 0 of 1,000 runs disagreed; 29,566 operations, 17,502 installed a new array, 2,065 iterators replayed their snapshot
  broken rule set: set always copies, even the same object              disagreed in 671 runs
  broken rule set: clear of an empty list keeps its array               disagreed in 369 runs
  broken rule set: every write copies, even one that changes nothing    disagreed in 915 runs
  broken rule set: sort copies only when the order changes              disagreed in 657 runs
ConcurrentSkipListMap: 1,000 random runs of up to 200 operations against a TreeMap, with navigation and view queries, and the base list and every index level walked after each operation:
  0 of 1,000 runs disagreed or broke a structure rule; 101,110 operations, 101,110 query rounds, 101,110 structure walks; 774 walks found no head yet, every one while the map was still empty
1. snapshot iterators:
   CopyOnWriteArrayList: iterator made on [a, b, c], then add d and remove a: the iterator saw [a, b, c], the list is [b, c, d]; iterator.remove(): UnsupportedOperationException
   ArrayList: adding during a for-each: ConcurrentModificationException
2. which operations install a new array (the real class, read through the private field):
   get(0)                             same      array length 3, size 3
   add(4)                             NEW       array length 4, size 4
   set(0, the same object)            same      array length 4, size 4
   set(0, an equal new object)        NEW       array length 4, size 4
   remove(an absent element)          same      array length 4, size 4
   remove(a present element)          NEW       array length 3, size 3
   addIfAbsent(a present element)     same      array length 3, size 3
   addIfAbsent(an absent one)         NEW       array length 4, size 4
   removeIf(matching nothing)         same      array length 4, size 4
   removeIf(matching one)             NEW       array length 3, size 3
   addAll(an empty list)              same      array length 3, size 3
   sort(an already sorted list)       NEW       array length 3, size 3
   replaceAll(e -> e)                 NEW       array length 3, size 3
   iterator()                         same      array length 3, size 3
   clear()                            NEW       array length 0, size 0
   clear() on an empty list           NEW       array length 0, size 0
3. building a list of 20,000 by single adds copies 199,990,000 references in all (0 + 1 + ... + 19,999); addAll copies 20,000 once
4. 4 readers iterating while a writer adds 0 to 19,999: snapshots read at least 1,000: yes; snapshots that weren't 0, 1, 2, ... in order: 0; a reader seeing a shorter list than before: 0
5. index levels for 1,000,000 keys: level 1 holds 0.25 of the keys; level 1 within 0.01 of 1/4 and levels 2 to 5 each within 0.02 of half the level below: yes; between 12 and 28 levels: yes
6. after removing every even key: index entries pointing at removed keys 0; index entries kept 0.50 of before
7. 8 threads: 400,000 distinct puts -> keys 0 to 399,999 all present and in order: yes; 800,000 merges onto 100 keys -> total 800,000, each key 8,000: yes
8. iterating while another thread inserts the odd keys: exception none; keys in order: yes; all 100,000 even keys seen: yes; how many odd keys it saw depends on timing (not printed)
9. size(): the map keeps a LongAdder (field adder), so size() sums counter cells instead of walking the list: 200000
10. keys compare with compareTo: BigDecimal 1.0 and 1.00 -> skip list {1.0=second} (size 1), HashMap size 2; a null key: NullPointerException, a null value: NullPointerException (a TreeMap takes a null value: {1=null})
11. views are live: headMap(5) made before put(3) and put(7) is {1=a, 3=c}; putting 6 into it: IllegalArgumentException; descendingMap {9=i, 7=g, 5=e, 3=c, 1=a}
```

What it shows:
- **The list's copy rules hold:** 0 of 1,000 runs disagreed over 29,566 operations, of which 17,502 installed a new array, and 2,065 saved iterators each replayed exactly their snapshot. Each of the four broken rule sets disagreed in 369 to 915 runs:
  | Broken rule set | Runs that disagreed (of 1,000) |
  |---|---|
  | `set` always copies, even to the same object | 671 |
  | `clear` of an empty list keeps its array | 369 |
  | Every write copies, even one that changes nothing | 915 |
  | `sort` copies only when the order changes | 657 |
- **The skip list matches a `TreeMap` and stays clean:** 0 of 1,000 runs disagreed over 101,110 operations, each followed by navigation and view queries and a walk of the whole structure. No marker or deleted node was left behind, no index pointed at a removed key, and every level was a subset of the one below. In 774 walks the map had no head yet, every one while it was still empty: the head is created by the first insert.
- **Snapshot iterators (1):** an iterator made on [a, b, c] still returned [a, b, c] after `add(d)` and `remove(a)`, and its `remove()` threw `UnsupportedOperationException`. The same change during an `ArrayList` for-each threw `ConcurrentModificationException`.
- **Which operations copy (2):** reads, `iterator()`, `set` to the same object, removing an absent element, `addIfAbsent` of a present one, `removeIf` that matches nothing and `addAll` of an empty list kept the array. Every real change made a new array, and so did `sort` of a sorted list, `replaceAll(e -> e)` and `clear()` of an empty list. After every operation the array's length was the size.
- **The cost of single adds (3):** each add copies the whole array, so 20,000 adds copy 0 + 1 + … + 19,999 = 199,990,000 references, against 20,000 for one `addAll`. Timed in section 4.
- **Readers never see a half-built list (4):** four threads iterated while a writer added 0 to 19,999. In at least 1,000 snapshots, every one read 0, 1, 2, … in order with nothing missing, and no reader ever saw a shorter list than before. With a plain `ArrayList`, the same test would be a data race.
- **Index levels (5):** for 1,000,000 keys, 0.25 of them had an index entry at level 1, and each of levels 2 to 5 held half the level below, within 0.02; there were between 12 and 28 levels in all (16 to 20 in 40 trials of a separate probe). (A probe run before the lab counted 250,034, 125,137, 62,414, 31,323 and 15,772 entries on levels 1 to 5, and 17 levels.) As I know the source, a new node gets an index with chance 1/4, and each further level with chance 1/2, from a random number per insert. Sequential keys don't make it degenerate, because heights don't depend on the keys.
- **Removes clean up the index (6):** after removing every even key, no index entry pointed at a removed key, and half the index entries were left. The height barely changes: in 40 trials of a separate probe it stayed the same 38 times and dropped by one level twice. As I know it, the map lowers its height only when its top three levels are empty.
- **Exact under contention (7):** 8 threads put 400,000 distinct keys and all were present, in order; 800,000 `merge(k, 1, Integer::sum)` calls onto 100 keys added up to exactly 800,000, 8,000 on each key. `merge` is atomic per key.
- **Weakly consistent iteration (8):** iterating while another thread inserted the odd keys threw nothing, returned keys in order, and saw all 100,000 keys that were there from the start. How many new keys it saw depends on timing.
- **`size()` (9):** the map keeps a `LongAdder`, so `size()` adds up a few counter cells. As I know it, before JDK 9 it walked the whole list, which made `size()` O(n). Under concurrent changes it is still only an estimate.
- **Equality is `compareTo` (10):** `BigDecimal` 1.0 and 1.00 are one key in a skip list (the second put replaced the value and kept the first key), and two keys in a `HashMap`, where `equals` also compares the scale. Null keys and null values throw `NullPointerException`; a `TreeMap` accepts a null value.
- **Views are live (11):** a `headMap(5)` made earlier showed the later `put(3)`, rejected a `put(6)` outside its range with `IllegalArgumentException`, and the descending map ran from 9 to 1.

## 4. Speed, timed
> **In one line:** copy-on-write reads cost what `ArrayList` reads cost, its writes cost a whole copy, and the skip list is about twice as slow as a `TreeMap` alone but far faster when many threads read at once.
>
> **Picture:** the glass notice board is as quick to read as a paper one, but every change means writing a whole new board; the metro is slower for one rider than a taxi, but doesn't need a queue at the door when a crowd arrives.

```java
import java.util.*; import java.util.concurrent.*;

public class CowSkipTimed {                                                      // timed: copy-on-write lists and skip-list maps against their plain and locked neighbours
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static long sink;
    interface Job { double run() throws Exception; }                            // returns the measured figure
    static double time(Job j) throws Exception { double[] t = new double[5]; for (int rep = -2; rep < 5; rep++) { double x = j.run(); if (rep >= 0) t[rep] = x; } return median(t); }   // 2 untimed warm-ups, then 5 timed
    public static void main(String[] a) throws Exception {
        List<Integer> src = new ArrayList<>(); for (int i = 0; i < 1_000; i++) src.add(i);
        CopyOnWriteArrayList<Integer> cow = new CopyOnWriteArrayList<>(src); ArrayList<Integer> al = new ArrayList<>(src); List<Integer> sync = Collections.synchronizedList(new ArrayList<>(src));
        int G = 10_000_000;
        double cg = time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < G; i++) sink += cow.get(i % 1_000); return (System.nanoTime() - t0) / (double) G; });
        double ag = time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < G; i++) sink += al.get(i % 1_000); return (System.nanoTime() - t0) / (double) G; });
        double ci = time(() -> { long t0 = System.nanoTime(); for (int r = 0; r < 10_000; r++) for (int v : cow) sink += v; return (System.nanoTime() - t0) / 1e7; });
        double ai = time(() -> { long t0 = System.nanoTime(); for (int r = 0; r < 10_000; r++) for (int v : al) sink += v; return (System.nanoTime() - t0) / 1e7; });
        double si = time(() -> { long t0 = System.nanoTime(); for (int r = 0; r < 10_000; r++) synchronized (sync) { for (int v : sync) sink += v; } return (System.nanoTime() - t0) / 1e7; });
        System.out.printf("a 1,000-element list (median of 5): get %.2f ns copy-on-write, %.2f ns ArrayList; iterating, per element: %.2f ns copy-on-write, %.2f ns ArrayList, %.2f ns synchronizedList with the lock held%n", cg, ag, ci, ai, si);
        int N = 20_000;
        double cb = time(() -> { long t0 = System.nanoTime(); CopyOnWriteArrayList<Integer> l = new CopyOnWriteArrayList<>(); for (int i = 0; i < N; i++) l.add(i); sink += l.size(); return (System.nanoTime() - t0) / 1e6; });
        double ab = time(() -> { long t0 = System.nanoTime(); ArrayList<Integer> l = new ArrayList<>(); for (int i = 0; i < N; i++) l.add(i); sink += l.size(); return (System.nanoTime() - t0) / 1e6; });
        List<Integer> big = new ArrayList<>(); for (int i = 0; i < N; i++) big.add(i);
        double cba = time(() -> { long t0 = System.nanoTime(); CopyOnWriteArrayList<Integer> l = new CopyOnWriteArrayList<>(); l.addAll(big); sink += l.size(); return (System.nanoTime() - t0) / 1e6; });
        System.out.printf("building 20,000 elements: %.1f ms by single adds to a copy-on-write list, %.3f ms to an ArrayList, %.3f ms by one addAll to a copy-on-write list%n", cb, ab, cba);
        int K = 100_000; SplittableRandom r = new SplittableRandom(84); Integer[] keys = new Integer[K]; for (int i = 0; i < K; i++) keys[i] = r.nextInt(); Integer[] probe = new Integer[K]; for (int i = 0; i < K; i++) probe[i] = keys[r.nextInt(K)];
        Map<String, double[]> res = new LinkedHashMap<>();
        for (String kind : List.of("ConcurrentSkipListMap", "TreeMap", "ConcurrentHashMap")) {
            double[] pg = new double[2];
            pg[0] = time(() -> { Map<Integer, Integer> m = kind.equals("TreeMap") ? new TreeMap<>() : kind.equals("ConcurrentHashMap") ? new ConcurrentHashMap<>() : new ConcurrentSkipListMap<>(); long t0 = System.nanoTime(); for (Integer k : keys) m.put(k, k); sink += m.size(); return (System.nanoTime() - t0) / (double) K; });
            Map<Integer, Integer> m = kind.equals("TreeMap") ? new TreeMap<>() : kind.equals("ConcurrentHashMap") ? new ConcurrentHashMap<>() : new ConcurrentSkipListMap<>(); for (Integer k : keys) m.put(k, k);
            pg[1] = time(() -> { long t0 = System.nanoTime(); for (Integer k : probe) sink += m.get(k); return (System.nanoTime() - t0) / (double) K; });
            res.put(kind, pg);
        }
        System.out.printf("100,000 random Integer keys, one thread: put %.0f / %.0f / %.0f ns and get %.0f / %.0f / %.0f ns (ConcurrentSkipListMap / TreeMap / ConcurrentHashMap)%n",
            res.get("ConcurrentSkipListMap")[0], res.get("TreeMap")[0], res.get("ConcurrentHashMap")[0], res.get("ConcurrentSkipListMap")[1], res.get("TreeMap")[1], res.get("ConcurrentHashMap")[1]);
        ConcurrentSkipListMap<Integer, Integer> sk = new ConcurrentSkipListMap<>(); TreeMap<Integer, Integer> tm = new TreeMap<>(); for (Integer k : keys) { sk.put(k, k); tm.put(k, k); }
        SortedMap<Integer, Integer> locked = Collections.synchronizedSortedMap(tm);
        double[] par = new double[2];
        for (int w = 0; w < 2; w++) {
            Map<Integer, Integer> m = w == 0 ? sk : locked;
            par[w] = time(() -> {
                Thread[] ts = new Thread[8]; long[] sums = new long[8]; long t0 = System.nanoTime();
                for (int t = 0; t < 8; t++) { int id = t; ts[t] = new Thread(() -> { long s = 0; for (int i = 0; i < K; i++) s += m.get(probe[(i * 7 + id) % K]); sums[id] = s; }); ts[t].start(); }
                for (Thread t : ts) t.join(); for (long s : sums) sink += s; return (System.nanoTime() - t0) / (8.0 * K);
            });
        }
        System.out.printf("8 threads doing gets at once: %.1f ns of wall time per get for ConcurrentSkipListMap, %.1f ns for a synchronized TreeMap%n", par[0], par[1]);
        double sz = time(() -> { long t0 = System.nanoTime(); for (int i = 0; i < 1_000_000; i++) sink += sk.size(); return (System.nanoTime() - t0) / 1e6; });
        System.out.printf("size() of the 100,000-key skip list: %.1f ns%n", sz);
        System.out.println("(checksum " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
a 1,000-element list (median of 5): get 1.25 ns copy-on-write, 1.11 ns ArrayList; iterating, per element: 0.37 ns copy-on-write, 0.37 ns ArrayList, 1.56 ns synchronizedList with the lock held
building 20,000 elements: 121.3 ms by single adds to a copy-on-write list, 0.400 ms to an ArrayList, 0.013 ms by one addAll to a copy-on-write list
100,000 random Integer keys, one thread: put 435 / 230 / 119 ns and get 501 / 247 / 33 ns (ConcurrentSkipListMap / TreeMap / ConcurrentHashMap)
8 threads doing gets at once: 77.7 ns of wall time per get for ConcurrentSkipListMap, 546.9 ns for a synchronized TreeMap
size() of the 100,000-key skip list: 0.8 ns
(checksum true)
```

- **Over 7 runs:**

  | Operation | Copy-on-write list | `ArrayList` | Synchronized list |
  |---|---|---|---|
  | `get` (1,000 elements) | 1.24–1.39 ns | 1.11–1.23 ns | |
  | iterating, per element | 0.37–0.39 ns | 0.37–1.61 ns | 0.66–1.56 ns (lock held) |
  | 20,000 single adds | 96.1–133.0 ms | 0.246–0.502 ms | |
  | one `addAll` of 20,000 | 0.011–0.016 ms | | |

  | 100,000 random `Integer` keys | `ConcurrentSkipListMap` | `TreeMap` | `ConcurrentHashMap` |
  |---|---|---|---|
  | put, one thread | 396–435 ns | 223–246 ns | 119–136 ns |
  | get, one thread | 456–501 ns | 218–293 ns | 22–33 ns |
  | get, 8 threads at once (wall time per get) | 72.9–87.4 ns | 513.2–663.8 ns (synchronized) | |

- **Reads:** a copy-on-write `get` is a `volatile` read of the array and an index, nearly the same as `ArrayList`. Iterating holds a plain array, so it is as fast as an `ArrayList`'s (the top of the `ArrayList` range, 1.61 ns, is one run; the other six were 0.37 to 0.45 ns); a synchronized list must be locked by hand for the whole loop, or it can throw.
- **Writes:** 20,000 single adds took 96.1–133.0 ms against 0.246–0.502 ms, the n²/2 copying of section 3. One `addAll` copies once: 0.011–0.016 ms.
- **The skip list alone** was about twice as slow as a `TreeMap` for puts and gets: a red-black tree visits about log₂ n ≈ 17 nodes, a skip list more, with a pointer to follow at every step. `ConcurrentHashMap` was fastest of all, but has no order.
- **With 8 threads reading,** the skip list served a get every 72.9–87.4 ns of wall time, against 513.2–663.8 ns for a `TreeMap` behind one lock, where the threads take turns.
- **`size()`** of the 100,000-key skip list took 0.8 ns: a counter read, not a walk.

## 5. Patterns in production practice
> **In one line:** copy-on-write for small, read-mostly lists; the skip list for sorted data that many threads share.
>
> **Picture:** the notice board for the few notices everyone reads; the metro for a busy city.

- **Listener and observer lists:** events are fired far more often than listeners are added, and a listener may remove itself during the callback; a snapshot iterator handles both. As I know it, much of the JDK's and frameworks' event plumbing works this way.
- **Read-mostly configuration:** a list of routes or allowed hosts replaced a few times a day. For many changes at once, build a new list and swap a reference (or `addAll` once) instead of many single writes.
- **Not for big or busy lists:** a 100,000-element list with a write a millisecond copies 100,000 references per write, and the garbage it makes grows with it.
- **`CopyOnWriteArraySet`** is backed by a `CopyOnWriteArrayList` and uses `addIfAbsent`, so its `add` is O(n); fine for a handful of elements.
- **Sorted, concurrent data:** leaderboards, order books by price, time-ordered queues of deadlines, rate-limit windows by timestamp; `ConcurrentSkipListMap` with `headMap`, `tailMap`, `pollFirstEntry` and `ceilingKey`.
- **`ConcurrentSkipListSet`** is backed by the map, as I know it, and gives a concurrent sorted set.
- **Not a replacement for `ConcurrentHashMap`** when order doesn't matter: the hash map's gets were about 20 times faster here (22–33 ns against 456–501 ns).
- **Compound actions:** use the atomic methods (`merge`, `compute`, `putIfAbsent`, `replace(k, old, new)`), not get-then-put. Bulk methods such as `putAll` and `clear` are not atomic as a whole.

## 6. Java built-ins used today, explained
> **In one line:** the fields and methods that make these classes work, and the ones the program used to look inside.
>
> **Picture:** the caretaker's and the planner's toolboxes.

- **`volatile Object[] array`:** the write that publishes a new array happens-before every later read of the field, so a reader sees all of the new array's contents, never a half-filled one.
- **`Arrays.copyOf`:** how a write builds its new array (one native copy); the list's `add` is in effect `copyOf(array, n + 1)` plus one store.
- **`VarHandle` and compare-and-set:** the skip list's `NEXT`, `VAL`, `RIGHT` and `HEAD` fields are updated with `VarHandle.compareAndSet`, so a change applies only if nobody changed the link first (backend Day 69).
- **`LongAdder`:** a counter with several cells that threads update without contending; `sum()` adds them up (backend Day 79).
- **`ThreadLocalRandom`:** the source of each new node's height, as I know it, so threads don't share one random number generator.
- **Reflection with `--add-opens`:** `Field.setAccessible(true)` on a JDK class's private field throws `InaccessibleObjectException` unless the package is opened to the program's module; the lab needs `java.util.concurrent` opened.
- **`Collections.newSetFromMap(new IdentityHashMap<>())`:** an identity set, used to check that index entries point at the very nodes of the base list.
- **`ConcurrentNavigableMap`:** the interface behind `headMap`, `tailMap`, `subMap` and `descendingMap`, all live views.

## 7. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the caretaker's and the planner's incident notes.

1. **Building a big `CopyOnWriteArrayList` with single adds** (199,990,000 references copied for 20,000 elements; 96.1–133.0 ms instead of 0.011–0.016 ms).
2. **Calling `iterator.remove()` on it** (`UnsupportedOperationException`); remove from the list instead.
3. **Expecting an iterator to see later changes** (it saw [a, b, c] after the list became [b, c, d]).
4. **Assuming `sort` or `replaceAll` on an unchanged list costs nothing** (both made a new array).
5. **Using `ConcurrentSkipListMap` where order doesn't matter** (gets 456–501 ns against 22–33 ns for `ConcurrentHashMap`).
6. **Keys whose `compareTo` disagrees with `equals`** (1.0 and 1.00 became one key).
7. **Storing null values** (`NullPointerException`; use an `Optional` or a sentinel).
8. **Treating `size()` as exact under concurrent changes**, or as free in older JDKs.
9. **Get-then-put instead of `merge` or `compute`** (lost updates; `merge` gave exactly 800,000).
10. **Putting outside a view's range** (`IllegalArgumentException`).

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the inspector's form.

- [ ] Copy-on-write only for small, read-mostly lists; writes batched with `addAll` or a swapped reference.
- [ ] No `iterator.remove()`; no expectation that iterators see later changes.
- [ ] Listener lists: removal during a callback is safe; adding during one doesn't affect the current loop.
- [ ] Sorted concurrent data: `ConcurrentSkipListMap` or `ConcurrentSkipListSet`, not a synchronized `TreeMap`, when many threads share it.
- [ ] Unordered concurrent data: `ConcurrentHashMap`.
- [ ] Keys: `compareTo` consistent with `equals`, no nulls; values never null.
- [ ] Compound updates through `merge`, `compute`, `putIfAbsent`, `replace`.
- [ ] Views used within their range; `size()` treated as an estimate under change.
- [ ] Iteration code doesn't assume it sees concurrent inserts.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the notice board and metro FAQ.

1. **How does `CopyOnWriteArrayList` work?** One `volatile` array. A write locks, copies the array with the change and publishes the copy; reads and iterators use whichever array they started with, with no lock.
2. **Why can you iterate it while another thread writes?** The iterator holds its own array, which nobody changes; the writer builds a new one.
3. **When is it the right choice?** Small lists read far more than written, such as listeners; never for large or write-heavy lists, since each write is O(n).
4. **Does every write copy?** Every change does. A `set` to the same object, removing an absent element, `addIfAbsent` of a present one and an empty `addAll` don't. `clear`, `sort` and `replaceAll` always do.
5. **What is a skip list?** A sorted linked list with levels of express links built at random heights (here 1/4 of nodes at level 1, then half per level), giving O(log n) search, insert and delete on average.
6. **Why is there no `ConcurrentTreeMap`?** Rebalancing a tree changes many nodes at once, which is hard to do without locks. A skip list changes only local links, each with one compare-and-set, as I know the design reasoning.
7. **How does a removal work without locks?** Set the node's value to null (marking it deleted), link a marker after it so no one inserts behind it, then unlink it and its index entries; others that find a deleted node help unlink it.
8. **What does weakly consistent mean?** No `ConcurrentModificationException`; you see the map as of some moment at or after the start, plus maybe some later changes; each key at most once.
9. **How fast is it?** Here about 456–501 ns a get against 218–293 ns for a `TreeMap` with one thread, but 72.9–87.4 ns of wall time per get with 8 threads against 513.2–663.8 ns for a locked `TreeMap`.
10. **Why are nulls rejected?** A null value means "deleted" inside, and a null result from `get` must mean "absent" unambiguously.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the inspector's incident log.

1. **"Startup takes seconds, and the profiler shows `Arrays.copyOf`."** A `CopyOnWriteArrayList` filled with single adds; collect into an `ArrayList` and `addAll` once.
2. **"GC pressure rose after we made the subscriber list thread-safe."** A busy list on copy-on-write: each write allocates a full array. Use a concurrent queue or map, or batch the writes.
3. **"A listener removed itself, but was still called once more."** It was in the snapshot being iterated; that is expected.
4. **"Two prices that are equal ended up as one entry" (or the reverse).** `BigDecimal` keys: a sorted map compares with `compareTo`; normalize the scale or use a hash map deliberately.
5. **"Our leaderboard under load is slow with a synchronized `TreeMap`."** Readers take turns on one lock; switch to `ConcurrentSkipListMap`.
6. **"The report's count doesn't match the rows we iterated."** `size()` and iteration taken at different moments under concurrent writes; both are weakly consistent.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 84 practice problems](day-84-practice-problems.md): 12 Java problems on which list operations copy, what snapshot iterators return, the references copied while building a list, readers and writers on a copy-on-write list, a skip list's search path, its index levels from given coin flips, inserting with given heights, removing and cleaning up, the expected cost of a search, floor and ceiling queries, a concurrent counter with `merge`, and keys that are equal by `compareTo`.
- **Quick revision:**
  - Copy-on-write: volatile array; writes lock, copy, publish; reads and iterators lock-free on their own array; length = size.
  - It copies on every change, plus `clear`, `sort`, `replaceAll` always; not on a same-object `set` or a no-op remove.
  - Single adds cost O(n) each, n²/2 in all; `addAll` once.
  - Skip list: base list + index levels (1/4, then 1/2 a level); search right then down; CAS links; null value = deleted, then marker, then unlink.
  - `size()` sums a `LongAdder`; iteration weakly consistent; views live; `compareTo` is equality; no nulls.
