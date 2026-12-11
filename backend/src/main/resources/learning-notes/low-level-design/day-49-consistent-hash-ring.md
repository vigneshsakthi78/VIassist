# Day 49: Design a Consistent Hash Ring (keys spread over cache or database nodes so that adding or removing a node moves only about 1/N of the keys: virtual nodes for balance, weights for bigger machines, replicas as the next distinct nodes clockwise, two nodes on one point handled, a copy-on-write snapshot so lookups never lock, a model on 2,000 random scripts, 8 mutants, and real threads swapping the ring)

**Goal:** design the class that answers "which node owns this key?" for a sharded cache, a key-value store or a set of chat servers. Interviewers ask it as "design consistent hashing", or as the routing part of "design a distributed cache". The questions that sink candidates: **why not `hash % N`**, **why virtual nodes**, **how replicas are chosen**, and **how lookups stay fast and correct while the ring changes**.

**Run:** `java ConsistentRing.java` on JDK 21 (about 2 s) and `java ConsistentRace.java` (about 3 s; its numbers change every run). **Practice set:** [Day 49 practice problems](day-49-practice-problems.md). Related: system design [Day 24 distributed key-value store](../system-design/day-24-distributed-key-value-store.md) (the distributed view), [Day 3 caching](../system-design/day-03-caching.md), [Day 10 LRU/LFU cache](day-10-lru-lfu-cache.md), [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `ConsistentRing` was run 6 more times with identical output (md5 `413d707b…` each time: 12/12 tests passed, all 8 mutants killed). It uses MD5 positions and fixed seeds, so it's deterministic. `ConsistentRace` uses real threads on a box with 8 CPUs; its ranges come from 7 runs (6 before the build plus the one pasted). Its writer swaps the ring as fast as it can, millions of times a second, which is far harsher than real life, where a ring changes a few times a day. That's on purpose: it makes rare races common.

**Three things learned while building it:**
- **One point per node is badly unbalanced.** With 10 nodes and 100,000 keys, one point each gave the busiest node 2.79× the average and the quietest 0.03×. With 100 virtual nodes each it was 1.10× and 0.91×, and with 1,000 it was 1.03× and 0.97×. Adding an 11th node then moved 7.8% of keys, all to the new node; `hash % N` would have moved 90.9%.
- **A signed `TreeMap` works fine on a ring of unsigned hashes.** My model compares points as unsigned numbers. The real ring keeps them in a `TreeMap<Long, …>`, which orders them as signed. Flipping the sign bit adds 2^63 to every value, which rotates the circle without changing the order around it, so "the next point clockwise" stays the same. Of the 2,000 random scripts, 503 used full 64-bit hashes, and the two never disagreed.
- **Publishing two fields separately is a real bug, not a theoretical one.** When the ring was published as two `volatile` arrays (points, then owners), readers got 398,654–1,005,525 wrong answers and 20,469–62,008 out-of-bounds exceptions in 0.5 s. With one `volatile` reference to an immutable snapshot, they got 0 and 0, with 11.4–13.7 million lookups, against 1.6–1.8 million behind a read-write lock.

---

## 1. Words you need today
> **In one line:** the ring, the points on it, and who owns a key.
>
> **Picture:** a round table with numbered seats from 0 to 2^64 − 1; each server sits in many seats, and a guest (a key) is served by the first server seated clockwise from the guest's own number.

| Word | Meaning |
|---|---|
| Hash ring | the 64-bit hash space bent into a circle: after the largest value comes 0 again |
| Point (position) | where something sits on the ring: hash("node-3#17") for a node's 17th virtual node, hash(key) for a key |
| Virtual node | one of many points owned by the same physical node; spreads its share around the ring |
| Weight | how many virtual nodes a node gets relative to others (a bigger machine gets more) |
| Successor | the first point at or after the key's point, wrapping to the first point after the end |
| Replicas | the first n **distinct** nodes clockwise from the key; used for copies of the data |
| Rebalancing | the keys that change owner when a node joins or leaves |
| Copy-on-write snapshot | each change builds a new immutable ring and publishes it with one reference write |

## 2. Requirements
> **In one line:** route keys evenly, move few keys on change, give replicas, and never block or mislead readers.
>
> **Picture:** the seating plan for that round table.

**Functional:**
- `add(node, weight)`, `remove(node)`, `nodeFor(key)`, `nodesFor(key, n)` and `nodes()`.
- Adding a node moves keys only **to** it; removing a node moves only **its** keys.
- Weights give a node a proportional share; replicas are distinct nodes in clockwise order.
- A pluggable hash function (MD5 in production here; a lookup table in tests).

**Non-functional:**
- `nodeFor` is O(log P) for P points and takes no lock.
- Thread-safe: lookups during changes see either the whole old ring or the whole new one.
- Deterministic: the same nodes and keys give the same answers on every machine and JVM.
- Bad input refused: duplicate node, unknown node, weight ≤ 0, n ≤ 0, an empty ring.

## 3. Entities and responsibilities
> **In one line:** a ring, an immutable snapshot it publishes, and a hash function it doesn't own.
>
> **Picture:** the table (ring), a printed seating chart (snapshot) that is replaced as a whole, and the rule that turns a name into a seat number (hash).

| Class | Responsibility |
|---|---|
| `Ring` | validates changes, builds the next snapshot, answers lookups from the current one |
| `Snapshot(points, weights)` | immutable: `TreeMap<Long, TreeSet<String>>` from point to the nodes on it, and node → weight |
| `ToLongFunction<String>` hash | turns "node#i" and keys into positions; MD5 in the demo, a table in tests |
| Mutant subclasses | each overrides one protected step to break one rule, to prove the tests catch it |

## 4. The flow of `nodeFor(key)`
> **In one line:** read the snapshot once, hash the key, find the ceiling point, wrap if needed, return its owner.
>
> **Picture:** walk clockwise from your seat number to the first occupied seat.

1. `Snapshot s = snap;`: one volatile read. Everything after uses this snapshot only.
2. If `s.points()` is empty, throw `IllegalStateException("ring is empty")`.
3. `h = hash(key)`; `e = points.ceilingEntry(h)`: the first point ≥ h.
4. If `e` is null, the key is past the last point, so wrap: `e = points.firstEntry()`.
5. Return `e.getValue().first()`. If two nodes share the point, the smallest name owns it.

`nodesFor(key, n)` starts at the same entry, walks `tailMap(start, true)` then `headMap(start, false)`, adds each point's owner to a `LinkedHashSet`, and stops at n distinct nodes or when every point has been seen.

## 5. APIs
> **In one line:** five public methods; everything else is protected steps.
>
> **Picture:** the buttons on the front of the box.

| Method | Returns / throws |
|---|---|
| `Ring(int perWeight, ToLongFunction<String> hash)` | IAE "virtual nodes per weight must be positive" |
| `add(String node, int weight)` | IAE "weight must be positive", IAE "node X already present" |
| `remove(String node)` | IAE "node X not present" |
| `nodeFor(String key)` | the owner; ISE "ring is empty" |
| `nodesFor(String key, int n)` | up to n distinct nodes clockwise; IAE "n must be positive"; ISE "ring is empty" |
| `nodes()`, `pointCount()` | a copy of node → weight; the number of distinct points |

## 6. The key design decisions
> **In one line:** virtual nodes for balance, ceiling-then-wrap for ownership, a set per point for collisions, and copy-on-write for concurrency.
>
> **Picture:** the four rules on the seating chart.

- **Why not `hash % N`?** Changing N changes almost every key's owner: 90.9% of 100,000 keys moved going from 10 to 11 in the demo. On a ring, a new node takes over only the arcs just before its points: 7.8%.
- **Virtual nodes:** one point per node leaves arcs of very different lengths (2.79× against 0.03× in the demo). Many points per node average them out. More points cost memory and a slightly deeper tree; 100–200 is a common choice, as I know it.
- **Weights** are just more virtual nodes: weight 3 against 1 and 1 gave 61,866 against 20,936 and 17,198 keys (60%, 20%, 20% would be exact).
- **Ceiling, not higher:** a key whose hash equals a point belongs to that point. Either rule could work, but every client must use the same one. The test "150 → A" pins it down, and the `HigherNotCeiling` mutant breaks it.
- **Collisions:** with a 64-bit hash two points almost never coincide, but with a tiny hash range in tests they do. Each point keeps a `TreeSet` of nodes, the smallest name owns it, and when that node leaves the next one takes over. Overwriting the point instead (`CollisionOverwrite`) loses a node's point for good.
- **Replicas are distinct nodes:** the next few points often belong to the same node (it has 100 of them), so collect owners in a set and skip repeats.
- **Concurrency:** writes are rare, reads are constant. Writers take `synchronized`, copy the map, change the copy, and publish a new immutable `Snapshot` through one `volatile` field. Readers read that field once, with no lock (section 10 measures the alternatives).
- **Signed order is fine:** see "things learned". A `TreeMap<Long, …>` and an unsigned scan give the same successor on a circle.

## 7. The full program
> **In one line:** the ring, 8 mutants, a model, 12 tests and a demo, in one file.
>
> **Picture:** the whole machine on the bench, with its test rig.

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.ToLongFunction;

public class ConsistentRing {
    static long md5(String s) {                                                  // first 8 bytes of MD5 as a long: well spread and the same on every JVM
        try { byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)); long h = 0; for (int i = 0; i < 8; i++) h = h << 8 | (d[i] & 0xFF); return h; }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    record Snapshot(TreeMap<Long, TreeSet<String>> points, Map<String, Integer> weights) {}   // never changed after it is published

    static class Ring {
        protected final int perWeight; protected final ToLongFunction<String> hash;
        private volatile Snapshot snap = new Snapshot(new TreeMap<>(), Map.of());   // readers take one reference: a whole old ring or a whole new one
        Ring(int perWeight, ToLongFunction<String> hash) {
            if (perWeight <= 0) throw new IllegalArgumentException("virtual nodes per weight must be positive");
            this.perWeight = perWeight; this.hash = hash;
        }
        protected long point(String node, int i) { return hash.applyAsLong(node + "#" + i); }
        public synchronized void add(String node, int weight) {                 // writers are serialised; each builds a new snapshot
            if (weight <= 0) throw new IllegalArgumentException("weight must be positive");
            checkNew(node);
            TreeMap<Long, TreeSet<String>> p = copy(snap.points());
            for (int i = 0; i < vnodes(weight); i++) place(p, point(node, i), node);
            Map<String, Integer> w = new HashMap<>(snap.weights()); w.put(node, weight);
            snap = new Snapshot(p, Map.copyOf(w));
        }
        public synchronized void remove(String node) {
            Integer w = snap.weights().get(node);
            if (w == null) throw new IllegalArgumentException("node " + node + " not present");
            TreeMap<Long, TreeSet<String>> p = copy(snap.points());
            for (int i = 0; i < removeCount(w); i++) unplace(p, point(node, i), node);
            Map<String, Integer> m = new HashMap<>(snap.weights()); m.remove(node);
            snap = new Snapshot(p, Map.copyOf(m));
        }
        public String nodeFor(String key) {
            Snapshot s = snap;
            if (s.points().isEmpty()) return empty();
            return successor(s.points(), hash.applyAsLong(key)).getValue().first();   // on a shared point the smallest name owns it
        }
        public List<String> nodesFor(String key, int n) {                       // replicas: walk clockwise, collecting distinct owners
            if (n <= 0) throw new IllegalArgumentException("n must be positive");
            Snapshot s = snap;
            if (s.points().isEmpty()) { empty(); return List.of(); }
            long start = successor(s.points(), hash.applyAsLong(key)).getKey();
            Collection<String> out = newOut();
            for (var part : List.of(s.points().tailMap(start, true), s.points().headMap(start, false)))
                for (TreeSet<String> owners : part.values()) { out.add(owners.first()); if (out.size() == n) return List.copyOf(out); }
            return List.copyOf(out);
        }
        public Map<String, Integer> nodes() { return new TreeMap<>(snap.weights()); }
        public int pointCount() { return snap.points().size(); }
        // ---- the steps that the mutants below override
        protected void checkNew(String node) { if (snap.weights().containsKey(node)) throw new IllegalArgumentException("node " + node + " already present"); }
        protected int vnodes(int weight) { return perWeight * weight; }
        protected int removeCount(int weight) { return vnodes(weight); }
        protected void place(TreeMap<Long, TreeSet<String>> p, long pt, String node) { p.computeIfAbsent(pt, k -> new TreeSet<>()).add(node); }
        protected void unplace(TreeMap<Long, TreeSet<String>> p, long pt, String node) { TreeSet<String> s = p.get(pt); if (s != null) { s.remove(node); if (s.isEmpty()) p.remove(pt); } }
        protected Map.Entry<Long, TreeSet<String>> successor(TreeMap<Long, TreeSet<String>> p, long h) { var e = p.ceilingEntry(h); return e != null ? e : wrap(p); }
        protected Map.Entry<Long, TreeSet<String>> wrap(TreeMap<Long, TreeSet<String>> p) { return p.firstEntry(); }
        protected Collection<String> newOut() { return new LinkedHashSet<>(); }
        protected String empty() { throw new IllegalStateException("ring is empty"); }
        static TreeMap<Long, TreeSet<String>> copy(TreeMap<Long, TreeSet<String>> p) { TreeMap<Long, TreeSet<String>> c = new TreeMap<>(); p.forEach((k, v) -> c.put(k, new TreeSet<>(v))); return c; }
    }
    // ---- mutants: each breaks one rule
    static class NoWrap extends Ring { NoWrap(int v, ToLongFunction<String> h) { super(v, h); } protected Map.Entry<Long, TreeSet<String>> wrap(TreeMap<Long, TreeSet<String>> p) { return null; } }
    static class CollisionOverwrite extends Ring { CollisionOverwrite(int v, ToLongFunction<String> h) { super(v, h); }
        protected void place(TreeMap<Long, TreeSet<String>> p, long pt, String node) { p.put(pt, new TreeSet<>(Set.of(node))); }
        protected void unplace(TreeMap<Long, TreeSet<String>> p, long pt, String node) { p.remove(pt); } }
    static class ReplicasNotDistinct extends Ring { ReplicasNotDistinct(int v, ToLongFunction<String> h) { super(v, h); } protected Collection<String> newOut() { return new ArrayList<>(); } }
    static class WeightIgnored extends Ring { WeightIgnored(int v, ToLongFunction<String> h) { super(v, h); } protected int vnodes(int weight) { return perWeight; } }
    static class RemovePartial extends Ring { RemovePartial(int v, ToLongFunction<String> h) { super(v, h); } protected int removeCount(int weight) { return 1; } }
    static class HigherNotCeiling extends Ring { HigherNotCeiling(int v, ToLongFunction<String> h) { super(v, h); }
        protected Map.Entry<Long, TreeSet<String>> successor(TreeMap<Long, TreeSet<String>> p, long hh) { var e = p.higherEntry(hh); return e != null ? e : wrap(p); } }
    static class NoDuplicateCheck extends Ring { NoDuplicateCheck(int v, ToLongFunction<String> h) { super(v, h); } protected void checkNew(String node) {} }
    static class EmptyReturnsNull extends Ring { EmptyReturnsNull(int v, ToLongFunction<String> h) { super(v, h); } protected String empty() { return null; } }
    interface Factory { Ring make(int perWeight, ToLongFunction<String> hash); }

    // ---- a scripted run: "+A:2" add with weight, "-A" remove, "?k" nodeFor, "*k:2" nodesFor
    static String script(Factory f, int perWeight, ToLongFunction<String> h, List<String> ops) {
        Ring r; try { r = f.make(perWeight, h); } catch (IllegalArgumentException e) { return "ERR " + e.getMessage(); }
        StringJoiner j = new StringJoiner(" ");
        for (String op : ops) {
            try {
                String b = op.substring(1);
                switch (op.charAt(0)) {
                    case '+' -> { String[] p = b.split(":"); r.add(p[0], Integer.parseInt(p[1])); j.add("ok"); }
                    case '-' -> { r.remove(b); j.add("ok"); }
                    case '?' -> j.add(String.valueOf(r.nodeFor(b)));
                    default -> { String[] p = b.split(":"); j.add(String.join(",", r.nodesFor(p[0], Integer.parseInt(p[1])))); }
                }
            } catch (IllegalArgumentException | IllegalStateException e) { j.add("ERR " + e.getMessage()); }
        }
        return j + " | points " + r.pointCount();
    }
    // the model: no TreeMap; a plain list of points scanned with UNSIGNED comparison, owners found by a minimum
    static String model(int perWeight, ToLongFunction<String> h, List<String> ops) {
        if (perWeight <= 0) return "ERR virtual nodes per weight must be positive";
        Map<String, Integer> nodes = new HashMap<>(); List<String> out = new ArrayList<>();
        for (String op : ops) {
            String b = op.substring(1); char c = op.charAt(0);
            if (c == '+') {
                String[] p = b.split(":"); int w = Integer.parseInt(p[1]);
                if (w <= 0) out.add("ERR weight must be positive"); else if (nodes.containsKey(p[0])) out.add("ERR node " + p[0] + " already present"); else { nodes.put(p[0], w); out.add("ok"); }
                continue;
            }
            if (c == '-') { if (nodes.remove(b) == null) out.add("ERR node " + b + " not present"); else out.add("ok"); continue; }
            int n = 1; String key = b;
            if (c == '*') { String[] p = b.split(":"); key = p[0]; n = Integer.parseInt(p[1]); if (n <= 0) { out.add("ERR n must be positive"); continue; } }
            Map<Long, String> owner = new HashMap<>();                          // each distinct point -> the smallest node name on it
            for (var e : nodes.entrySet()) for (int i = 0; i < perWeight * e.getValue(); i++) owner.merge(h.applyAsLong(e.getKey() + "#" + i), e.getKey(), (x, y) -> x.compareTo(y) <= 0 ? x : y);
            if (owner.isEmpty()) { out.add("ERR ring is empty"); continue; }
            List<Long> pts = new ArrayList<>(owner.keySet()); pts.sort(Long::compareUnsigned);
            long kh = h.applyAsLong(key); int at = 0; while (at < pts.size() && Long.compareUnsigned(pts.get(at), kh) < 0) at++;
            if (at == pts.size()) at = 0;
            List<String> got = new ArrayList<>();
            for (int k = 0; k < pts.size() && got.size() < n; k++) { String o = owner.get(pts.get((at + k) % pts.size())); if (!got.contains(o)) got.add(o); }
            out.add(c == '?' ? got.get(0) : String.join(",", got));
        }
        int pc = 0; { Set<Long> all = new HashSet<>(); for (var e : nodes.entrySet()) for (int i = 0; i < perWeight * e.getValue(); i++) all.add(h.applyAsLong(e.getKey() + "#" + i)); pc = all.size(); }
        return String.join(" ", out) + " | points " + pc;
    }
    static Object[] randomCase(Random r) {
        int perWeight = 1 + r.nextInt(3), bits = new int[]{3, 5, 8, 64}[r.nextInt(4)];
        long mask = bits == 64 ? -1L : (1L << bits) - 1;
        ToLongFunction<String> h = s -> md5(s) & mask;                          // small masks force shared points and exact hits
        List<String> ops = new ArrayList<>();
        for (int i = 0, n = 5 + r.nextInt(36); i < n; i++) {
            String node = String.valueOf((char) ('A' + r.nextInt(6))); int k = r.nextInt(10);
            ops.add(switch (r.nextInt(10)) {
                case 0, 1, 2 -> "+" + node + ":" + (r.nextInt(12) == 0 ? r.nextInt(2) - 1 : 1 + r.nextInt(3));
                case 3, 4 -> "-" + node;
                case 5, 6, 7 -> "?k" + k;
                default -> "*k" + k + ":" + r.nextInt(5);
            });
        }
        return new Object[]{perWeight, h, ops};
    }
    @SuppressWarnings("unchecked")
    static boolean randomRun(Factory f, long seed) {
        Object[] c = randomCase(new Random(seed));
        int pw = (int) c[0]; ToLongFunction<String> h = (ToLongFunction<String>) c[1]; List<String> ops = (List<String>) c[2];
        String got; try { got = script(f, pw, h, ops); } catch (Throwable x) { got = "THREW " + x; }
        return got.equals(model(pw, h, ops));
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static List<String> ops(String s) { return List.of(s.split(" ")); }
    static final Map<String, Long> TABLE = new HashMap<>();
    static { String[][] t = {{"A#0", "100"}, {"A#1", "150"}, {"B#0", "200"}, {"B#1", "250"}, {"C#0", "300"}, {"C#1", "350"}, {"D#0", "200"}, {"D#1", "260"}};
             for (String[] e : t) TABLE.put(e[0], Long.parseLong(e[1])); }
    static long table(String s) { Long v = TABLE.get(s); return v != null ? v : Long.parseLong(s.substring(1)); }   // keys "k120" hash to 120
    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        check("an empty ring refuses lookups", script(f, 1, ConsistentRing::table, ops("?k5 *k5:2")).equals("ERR ring is empty ERR ring is empty | points 0"));
        check("one node owns every key", script(f, 3, ConsistentRing::md5, ops("+A:1 ?x ?y ?z")).equals("ok A A A | points 3"));
        check("a key goes to the first point clockwise (120 -> A at 150, 210 -> B at 250)", script(f, 2, ConsistentRing::table, ops("+A:1 +B:1 +C:1 ?k120 ?k210")).equals("ok ok ok A B | points 6"));
        check("a key exactly on a point belongs to that point (150 -> A there, not B at 200)", script(f, 2, ConsistentRing::table, ops("+A:1 +B:1 +C:1 ?k150")).equals("ok ok ok A | points 6"));
        check("past the last point a key wraps to the first (360 -> A at 100)", script(f, 2, ConsistentRing::table, ops("+A:1 +B:1 +C:1 ?k360")).equals("ok ok ok A | points 6"));
        check("removing a node moves only its keys", removeMovesOnlyItsKeys(f));
        check("adding a node moves keys only to the new node", addMovesOnlyToNew(f));
        check("weight 3 gets three times the virtual nodes", script(f, 4, ConsistentRing::md5, ops("+A:3 +B:1")).equals("ok ok | points 16"));
        check("replicas are distinct nodes in clockwise order (90 -> A, then B, then C)", script(f, 2, ConsistentRing::table, ops("+A:1 +B:1 +C:1 *k90:2 *k90:3 *k90:9")).equals("ok ok ok A,B A,B,C A,B,C | points 6"));
        check("two nodes on one point: the smaller name owns it, the other takes over when it leaves",
            script(f, 2, ConsistentRing::table, ops("+D:1 +B:1 ?k200 -B ?k200 ?k255")).equals("ok ok B ok D D | points 2"));
        check("bad input is refused: duplicate node, unknown node, weight 0, n 0, no virtual nodes",
            script(f, 1, ConsistentRing::md5, ops("+A:1 +A:2 -Z +B:0 *k:0")).equals("ok ERR node A already present ERR node Z not present ERR weight must be positive ERR n must be positive | points 1")
            && script(f, 0, ConsistentRing::md5, ops("?k")).equals("ERR virtual nodes per weight must be positive"));
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random scripts (tiny hash ranges with shared points, full 64-bit hashes, weights, removals, replicas) match the model", ok); }
        quiet = false; return failed == f0;
    }
    static boolean removeMovesOnlyItsKeys(Factory f) {
        Ring r = f.make(50, ConsistentRing::md5); for (String n : List.of("A", "B", "C", "D")) r.add(n, 1);
        Map<String, String> before = new HashMap<>(); for (int i = 0; i < 2_000; i++) before.put("key" + i, r.nodeFor("key" + i));
        r.remove("B");
        for (var e : before.entrySet()) { String now = r.nodeFor(e.getKey()); if (now.equals("B") || (!e.getValue().equals("B") && !now.equals(e.getValue()))) return false; }
        return true;
    }
    static boolean addMovesOnlyToNew(Factory f) {
        Ring r = f.make(50, ConsistentRing::md5); for (String n : List.of("A", "B", "C")) r.add(n, 1);
        Map<String, String> before = new HashMap<>(); for (int i = 0; i < 2_000; i++) before.put("key" + i, r.nodeFor("key" + i));
        r.add("D", 1); int moved = 0;
        for (var e : before.entrySet()) { String now = r.nodeFor(e.getKey()); if (!now.equals(e.getValue())) { if (!now.equals("D")) return false; moved++; } }
        return moved > 0;
    }

    public static void main(String[] args) {
        System.out.println("demo: 10 nodes, 100,000 keys, MD5 positions");
        int K = 100_000;
        for (int v : new int[]{1, 10, 100, 1_000}) {
            Ring r = new Ring(v, ConsistentRing::md5); for (int i = 0; i < 10; i++) r.add("node-" + i, 1);
            Map<String, Integer> cnt = new TreeMap<>(); for (int k = 0; k < K; k++) cnt.merge(r.nodeFor("key-" + k), 1, Integer::sum);
            int mx = Collections.max(cnt.values()), mn = cnt.size() < 10 ? 0 : Collections.min(cnt.values());
            System.out.printf("  %,5d virtual nodes each: busiest %,6d keys (%.2fx the average), quietest %,6d (%.2fx)%n", v, mx, mx / (K / 10.0), mn, mn / (K / 10.0));
        }
        Ring r = new Ring(100, ConsistentRing::md5); for (int i = 0; i < 10; i++) r.add("node-" + i, 1);
        String[] before = new String[K]; for (int k = 0; k < K; k++) before[k] = r.nodeFor("key-" + k);
        r.add("node-10", 1); int moved = 0, wrong = 0;
        for (int k = 0; k < K; k++) { String now = r.nodeFor("key-" + k); if (!now.equals(before[k])) { moved++; if (!now.equals("node-10")) wrong++; } }
        int modMoved = 0; for (int k = 0; k < K; k++) { long h = md5("key-" + k); if (Math.floorMod(h, 10) != Math.floorMod(h, 11)) modMoved++; }
        System.out.printf("  adding an 11th node (100 virtual each): %,d keys moved (%.1f%%), %d of them to a node other than the new one; hash %% N would move %,d (%.1f%%)%n", moved, 100.0 * moved / K, wrong, modMoved, 100.0 * modMoved / K);
        Ring w = new Ring(100, ConsistentRing::md5); w.add("big", 3); w.add("small-1", 1); w.add("small-2", 1);
        Map<String, Integer> wc = new TreeMap<>(); for (int k = 0; k < K; k++) wc.merge(w.nodeFor("key-" + k), 1, Integer::sum);
        System.out.println("  weights 3, 1, 1: " + wc + " keys; replicas of key-7: " + w.nodesFor("key-7", 2));
        System.out.println("tests on the real design:");
        boolean ok = suite(Ring::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("NoWrap", NoWrap::new); muts.put("CollisionOverwrite", CollisionOverwrite::new); muts.put("ReplicasNotDistinct", ReplicasNotDistinct::new); muts.put("WeightIgnored", WeightIgnored::new);
        muts.put("RemovePartial", RemovePartial::new); muts.put("HigherNotCeiling", HigherNotCeiling::new); muts.put("NoDuplicateCheck", NoDuplicateCheck::new); muts.put("EmptyReturnsNull", EmptyReturnsNull::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; threw = e2.getClass().getSimpleName(); }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ", then a test threw " + threw + ")" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(mu.getValue(), sd)) bad++;
            alone.append(String.format("  %-20s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Ring::new, sd)) realBad++;
        System.out.println("  real design          fails " + realBad + " of 2,000 random runs");
        int full = 0; for (long sd = 1; sd <= 2_000; sd++) { Random rr = new Random(sd); rr.nextInt(3); if (rr.nextInt(4) == 3) full++; }
        System.out.println("  " + full + " of those 2,000 used full 64-bit hashes, where the signed TreeMap and the model's unsigned scan could disagree; they never did");
    }
}
```

Real output (JDK 21):

```text
demo: 10 nodes, 100,000 keys, MD5 positions
      1 virtual nodes each: busiest 27,902 keys (2.79x the average), quietest    323 (0.03x)
     10 virtual nodes each: busiest 16,217 keys (1.62x the average), quietest  7,341 (0.73x)
    100 virtual nodes each: busiest 10,988 keys (1.10x the average), quietest  9,052 (0.91x)
  1,000 virtual nodes each: busiest 10,328 keys (1.03x the average), quietest  9,667 (0.97x)
  adding an 11th node (100 virtual each): 7,831 keys moved (7.8%), 0 of them to a node other than the new one; hash % N would move 90,919 (90.9%)
  weights 3, 1, 1: {big=61866, small-1=20936, small-2=17198} keys; replicas of key-7: [big, small-1]
tests on the real design:
  PASS an empty ring refuses lookups
  PASS one node owns every key
  PASS a key goes to the first point clockwise (120 -> A at 150, 210 -> B at 250)
  PASS a key exactly on a point belongs to that point (150 -> A there, not B at 200)
  PASS past the last point a key wraps to the first (360 -> A at 100)
  PASS removing a node moves only its keys
  PASS adding a node moves keys only to the new node
  PASS weight 3 gets three times the virtual nodes
  PASS replicas are distinct nodes in clockwise order (90 -> A, then B, then C)
  PASS two nodes on one point: the smaller name owns it, the other takes over when it leaves
  PASS bad input is refused: duplicate node, unknown node, weight 0, n 0, no virtual nodes
  PASS 2,000 random scripts (tiny hash ranges with shared points, full 64-bit hashes, weights, removals, replicas) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  NoWrap: killed (0 failing tests, then a test threw NullPointerException)
  CollisionOverwrite: killed (2 failing tests)
  ReplicasNotDistinct: killed (2 failing tests)
  WeightIgnored: killed (2 failing tests)
  RemovePartial: killed (3 failing tests)
  HigherNotCeiling: killed (2 failing tests)
  NoDuplicateCheck: killed (2 failing tests)
  EmptyReturnsNull: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  NoWrap               fails 813 of 2,000 random runs
  CollisionOverwrite   fails 598 of 2,000 random runs
  ReplicasNotDistinct  fails 1,428 of 2,000 random runs
  WeightIgnored        fails 1,762 of 2,000 random runs
  RemovePartial        fails 1,203 of 2,000 random runs
  HigherNotCeiling     fails 760 of 2,000 random runs
  NoDuplicateCheck     fails 1,446 of 2,000 random runs
  EmptyReturnsNull     fails 1,319 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
  503 of those 2,000 used full 64-bit hashes, where the signed TreeMap and the model's unsigned scan could disagree; they never did
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts the design leans on.
>
> **Picture:** the parts list.

| Built-in | What it does inside | Why here |
|---|---|---|
| `TreeMap.ceilingEntry(k)` | red-black tree walk, O(log n): the smallest key ≥ k, or null | the successor point |
| `TreeMap.firstEntry()` | the leftmost node | wrapping around |
| `tailMap(k, true)` / `headMap(k, false)` | views of the tree from k on / before k, no copy | walking clockwise for replicas |
| `TreeSet<String>.first()` | the smallest element | the owner of a shared point |
| `LinkedHashSet` | a hash set that keeps insertion order | distinct replicas in clockwise order |
| `volatile` field | a write is visible to every later read; the reads and writes around it are ordered | publishing a snapshot safely |
| `record Snapshot` + `Map.copyOf` | final fields; an unmodifiable copy | nothing changes after publishing |
| `MessageDigest.getInstance("MD5")` | the 128-bit MD5 digest; the first 8 bytes become the position | a well-spread hash that is the same on every JVM (`String.hashCode` is too, but clusters badly) |
| `Long.compareUnsigned` | compares as if unsigned | the model's independent ordering |
| `ToLongFunction<String>` | a functional interface returning a primitive `long` | a pluggable hash without boxing |

## 9. Dry run of the demo and two tests
> **In one line:** follow a few keys around a small ring.
>
> **Picture:** seats 100, 150 (A), 200, 250 (B), 300, 350 (C).

- **Test "a key goes to the first point clockwise":** the table hash puts A at 100 and 150, B at 200 and 250, and C at 300 and 350. Key k120 → ceiling(120) = 150 → A. Key k210 → ceiling(210) = 250 → B.
- **Exact hit:** k150 → ceiling(150) = 150 → A. With `higherEntry` it would go to 200 → B. My first version of this test used k300, where `higherEntry` gives 350, which is also C, so it couldn't catch that mutant; only the random scripts did. I moved the test to k150.
- **Wrap:** k360 → no point ≥ 360 → firstEntry 100 → A.
- **Replicas:** k90 → ceiling 100 (A), then 150 (A again, skipped), then 200 (B), then 250 (B, skipped), then 300 (C). `nodesFor(k90, 2)` = [A, B], and n = 9 stops after all six points with [A, B, C].
- **Collision:** D also sits at 200 (and 260). After `+D +B`, point 200 holds {B, D}; B is smaller, so k200 → B. After `-B`, point 200 holds {D}, so k200 → D, and k255 → 260 → D. The ring now has 2 points.
- **Demo, adding node-10:** 7,831 of 100,000 keys moved (the ideal is 1/11 = 9.1%; this node's 100 arcs happened to be a little short), and every one of them moved to node-10.

## 10. Concurrency: many threads, one ring
> **In one line:** publish one immutable snapshot through one volatile reference; don't publish two fields, and don't lock readers.
>
> **Picture:** replacing the whole printed seating chart at once, instead of changing the seat numbers and the names on two separate boards.

`ConsistentRace` keeps two rings: A with 10 nodes and B with 11 (799 of 10,000 keys answer differently). 7 reader threads look keys up for 0.5 s while 1 writer swaps A and B as fast as it can. Every answer is checked against both rings: it must be A's answer or B's. Ranges over 7 runs:

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class ConsistentRace {                                                    // 7 threads look keys up while 1 thread keeps swapping the ring between two versions
    static long md5(String s) { try { byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)); long h = 0; for (int i = 0; i < 8; i++) h = h << 8 | (d[i] & 0xFF); return h; } catch (Exception e) { throw new IllegalStateException(e); } }
    record Ring(long[] pts, String[] owners) {
        static Ring of(int nodes) {
            TreeMap<Long, String> m = new TreeMap<>();
            for (int n = 0; n < nodes; n++) for (int i = 0; i < 100; i++) m.merge(md5("node-" + n + "#" + i), "node-" + n, (a, b) -> a.compareTo(b) <= 0 ? a : b);
            long[] p = new long[m.size()]; String[] o = new String[m.size()]; int i = 0; for (var e : m.entrySet()) { p[i] = e.getKey(); o[i++] = e.getValue(); }
            return new Ring(p, o);
        }
        static int idx(long[] p, long h) { int i = Arrays.binarySearch(p, h); if (i < 0) i = -i - 1; return i == p.length ? 0 : i; }
        String lookup(long h) { return owners[idx(pts, h)]; }
    }
    static final int KEYS = 10_000; static long[] kh = new long[KEYS]; static String[] ansA = new String[KEYS], ansB = new String[KEYS];
    static final Ring A = Ring.of(10), B = Ring.of(11);
    // the four ways to publish a new ring
    static volatile long[] tornPts = A.pts(); static volatile String[] tornOwners = A.owners();
    static volatile Ring cow = A;
    static Ring guarded = A; static final ReentrantReadWriteLock rw = new ReentrantReadWriteLock(); static final Object mon = new Object();

    static String read(int mode, long h) {
        switch (mode) {
            case 0: { long[] p = tornPts; String[] o = tornOwners; return o[Ring.idx(p, h)]; }      // two separate reads: they may come from different versions
            case 1: return cow.lookup(h);                                                       // one read of one immutable snapshot
            case 2: { rw.readLock().lock(); try { return guarded.lookup(h); } finally { rw.readLock().unlock(); } }
            default: synchronized (mon) { return guarded.lookup(h); }
        }
    }
    static void write(int mode, Ring r) {
        switch (mode) {
            case 0 -> { tornPts = r.pts(); tornOwners = r.owners(); }
            case 1 -> cow = r;
            case 2 -> { rw.writeLock().lock(); try { guarded = r; } finally { rw.writeLock().unlock(); } }
            default -> { synchronized (mon) { guarded = r; } }
        }
    }
    public static void main(String[] x) throws Exception {
        for (int k = 0; k < KEYS; k++) { kh[k] = md5("key-" + k); ansA[k] = A.lookup(kh[k]); ansB[k] = B.lookup(kh[k]); }
        int differ = 0; for (int k = 0; k < KEYS; k++) if (!ansA[k].equals(ansB[k])) differ++;
        System.out.printf("ring A: 10 nodes, ring B: 11 nodes (100 virtual each); %,d of %,d keys answer differently%n", differ, KEYS);
        String[] name = {"two volatile arrays", "one volatile snapshot", "read-write lock", "synchronized"};
        for (int mode = 0; mode < 4; mode++) {
            write(mode, A); final int md = mode; AtomicBoolean stop = new AtomicBoolean(); LongAdder looks = new LongAdder(), wrong = new LongAdder(), threw = new LongAdder(); AtomicLong swaps = new AtomicLong();
            List<Thread> ts = new ArrayList<>();
            for (int t = 0; t < 7; t++) { int seed = t; ts.add(new Thread(() -> {
                int k = seed * 1_237, n = 0;
                while (!stop.get()) {
                    k = (k + 7) % KEYS; String got;
                    try { got = read(md, kh[k]); if (!got.equals(ansA[k]) && !got.equals(ansB[k])) wrong.increment(); } catch (ArrayIndexOutOfBoundsException e) { threw.increment(); }
                    if (++n == 1_000) { looks.add(n); n = 0; }
                }
                looks.add(n);
            })); }
            Thread w = new Thread(() -> { boolean b = false; while (!stop.get()) { write(md, b ? A : B); b = !b; swaps.incrementAndGet(); } });
            for (Thread t : ts) t.start(); w.start();
            Thread.sleep(500); stop.set(true); for (Thread t : ts) t.join(); w.join();
            System.out.printf("%-22s: %6.1f M lookups, %,9d writer swaps, wrong answers %,8d, exceptions %,8d%n", name[mode], looks.sum() / 1e6, swaps.get(), wrong.sum(), threw.sum());
        }
    }
}
```

Real output (JDK 21):

```text
ring A: 10 nodes, ring B: 11 nodes (100 virtual each); 799 of 10,000 keys answer differently
two volatile arrays   :   15.0 M lookups, 2,822,078 writer swaps, wrong answers  778,921, exceptions   47,868
one volatile snapshot :   13.7 M lookups, 5,360,649 writer swaps, wrong answers        0, exceptions        0
read-write lock       :    1.7 M lookups, 1,304,680 writer swaps, wrong answers        0, exceptions        0
synchronized          :    3.2 M lookups,    64,478 writer swaps, wrong answers        0, exceptions        0
```

| Publishing | Lookups in 0.5 s | Writer swaps | Wrong answers | Exceptions |
|---|---|---|---|---|
| two volatile arrays (points, then owners) | 11.8–15.0 M | 2,557,145–2,822,078 | 398,654–1,005,525 | 20,469–62,008 |
| one volatile snapshot | 11.4–13.7 M | 4,977,825–5,990,567 | 0 | 0 |
| read-write lock | 1.6–1.8 M | 1,059,896–1,692,345 | 0 | 0 |
| synchronized | 2.1–3.2 M | 64,478–292,339 | 0 | 0 |

- **Two volatile fields aren't one atomic change.** A reader can take B's points with A's owners, so the index found in one array points at the wrong name, or past the end of the shorter array (A has 1,000 points, B 1,100). Each field is "safe" on its own; the pair isn't.
- **The snapshot is the fastest correct choice:** one volatile read per lookup, no lock and no shared writes, so readers don't slow each other down. The torn version was about as fast (sometimes a little faster), but wrong.
- **A read-write lock was the slowest** here: every read lock and unlock writes to a shared counter in the lock, so 7 readers fight over one cache line. `synchronized` was in between in all 7 runs. Both are correct, and both get much worse when writes are frequent.
- **Writers still need `synchronized`:** two concurrent `add` calls would each copy the same old snapshot, and one change would be lost.

## 11. Extensibility: likely follow-ups
> **In one line:** what interviewers ask next, and where it plugs in.
>
> **Picture:** the extra sockets on the back.

- **"Move the data, not just the routing":** compute the arcs that change owner on `add` (from each new point back to the previous point) and stream those keys from the old owner. Serve reads from the old owner until the copy finishes.
- **Bounded loads:** cap each node at (1 + ε) × average and send overflow to the next node clockwise (consistent hashing with bounded loads, as I know it).
- **Other algorithms:** jump consistent hash (no memory, but nodes can only be added or removed at the end), and rendezvous (highest-random-weight) hashing, where each key picks the node with the highest hash(key, node). Both are as I know them; not run here.
- **Zones and racks:** in `nodesFor`, skip nodes in a zone already chosen, so replicas land in different zones.
- **Membership:** the ring comes from a config service or gossip; every client must build the same ring (same hash, same virtual-node names, same tie rule).

## 12. Common mistakes
> **In one line:** the slips that move too many keys or route them wrong.
>
> **Picture:** the warning stickers.

- `hash % N` for a changing N: 90.9% of keys move.
- One point per node: 2.79× load on one node in the demo.
- Forgetting the wrap-around, so keys past the last point get null (the `NoWrap` mutant threw a NullPointerException).
- Replicas that repeat a node (the `ReplicasNotDistinct` mutant failed 1,428 of 2,000 random scripts).
- Removing only some of a node's virtual nodes, so it keeps getting keys after it has gone (`RemovePartial`).
- Overwriting a shared point instead of keeping both nodes.
- `String.hashCode()` or a JVM-specific hash for positions: positions must be the same in every client.
- Publishing two fields separately (398,654–1,005,525 wrong answers in 0.5 s), or mutating a shared `TreeMap` that readers walk without a lock.
- Different clients with different virtual-node naming, such as "A-1" against "A#1": each builds a different ring.

## 13. Every-corner checklist
> **In one line:** what to check before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Empty ring: a clear error.
- [ ] One node: owns everything.
- [ ] Exact hit on a point; wrap past the last point.
- [ ] Add moves keys only to the new node; remove moves only its keys.
- [ ] Weights proportional; virtual-node count tunable.
- [ ] Replicas distinct, clockwise, at most the number of nodes.
- [ ] Shared points: deterministic owner, hand-over on removal.
- [ ] Bad input: duplicate, unknown, weight ≤ 0, n ≤ 0, no virtual nodes.
- [ ] Lock-free reads from one immutable snapshot; serialised writers.
- [ ] Same hash and naming in every client; 64-bit positions.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **What problem does consistent hashing solve?** With `hash % N`, changing N moves almost every key. On a ring, only about 1/N move: 7.8% against 90.9% in the demo.
2. **Why virtual nodes?** A single point per node gives uneven arcs; many points per node average them out (1.03× the average at 1,000 virtual nodes).
3. **How do you find a key's node?** `ceilingEntry(hash(key))` in a sorted map, or `firstEntry()` if there is none. That is O(log P).
4. **How do you pick replicas?** Walk clockwise from the key's point and take the first n distinct nodes, optionally in distinct zones.
5. **How do you give a bigger machine more load?** More virtual nodes, in proportion to its weight.
6. **What happens when a node fails?** Its arcs fall to the next node clockwise for each of its points, so its load is spread over many nodes, not dumped on one.
7. **How do you keep lookups fast during changes?** Copy-on-write: build a new immutable ring and publish it with one volatile write; readers never lock.
8. **Why not a read-write lock?** It is correct, but every reader writes to the lock's state. Here it was the slowest of the four (1.6–1.8 million lookups against 11.4–13.7 million).
9. **Does a signed `TreeMap` break unsigned hashes?** No: flipping the sign bit rotates the circle, and the clockwise successor stays the same. 503 random 64-bit scripts agreed with an unsigned model.
10. **What if two virtual nodes hash to the same point?** Keep both and pick a deterministic owner (the smallest name), so the other takes over when it leaves.
11. **Alternatives?** Rendezvous hashing (no ring, O(N) per lookup) and jump hash (O(1) memory, but nodes only change at the end), as I know them.
12. **What must every client agree on?** The hash function, the virtual-node names, the tie rule and the membership list.

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"After adding a cache node, the database load spiked."** Check whether the client used `hash % N`, which empties almost the whole cache. A ring moves about 1/N of the keys. Warm the new node, or add nodes one at a time.
2. **"One cache node is at 2× the load of the others."** It may have too few virtual nodes, or a hot key. Raise the virtual-node count (100+) or check the hot keys; a ring balances key counts, not traffic.
3. **"Two services disagree on where a key lives."** They built different rings: a different hash, naming ("A-1" against "A#1"), tie rule or member list. Share one library and one membership source.
4. **"Lookups sometimes return a node that was never in the cluster."** That points to a torn publish of two fields, or a mutated shared map. Use one immutable snapshot behind one volatile reference.
5. **"A node is twice as big as the others."** Give it weight 2: twice the virtual nodes, about twice the keys.
6. **"All three replicas of a key were on one rack, and the rack died."** Make `nodesFor` skip nodes in a rack or zone already chosen.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Ring of 64-bit positions; key → first point ≥ hash, else wrap to the first.
- 100+ virtual nodes per node; weight = more virtual nodes.
- Add/remove moves about 1/N of keys (7.8% against 90.9% for `hash % N`).
- Replicas = the next n distinct nodes clockwise, across zones.
- Shared point: a set of nodes, the smallest owns it.
- Copy-on-write snapshot + one volatile field; `synchronized` writers; no reader locks.
