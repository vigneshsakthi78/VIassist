# Backend Day 81: How EnumSet, EnumMap, IdentityHashMap and WeakHashMap Work Inside (four maps and sets that change one rule of `HashMap`: an `EnumSet` is one bit per constant in a `long`, or an array of them past 64; an `EnumMap` is an array indexed by ordinal, with a marker for null values; an `IdentityHashMap` compares with `==` and keeps keys and values side by side in one array with linear probing; a `WeakHashMap` holds its keys through weak references, so the GC can drop entries; models of all four agreed with their private state after every one of 82,000 random operations)

**Goal:**
- Know what each of the four changes about `HashMap`, and what that buys: speed and size for enums, identity for object graphs, and entries that leave when their key does.
- Read their private state by reflection and check models against it after every operation: the bits of an `EnumSet`, the array of an `EnumMap`, the whole table of an `IdentityHashMap`, and when a `WeakHashMap` really removes entries.
- Show the surprises: the null-value marker, `get` with a key of the wrong type, two equal strings that are two keys, values that keep their own keys alive, and keys the GC can never clear.
- Time them against `HashMap` and `HashSet`, and count their memory by hand.
- Ready for: "How is EnumSet implemented?", "When would you use IdentityHashMap?", "Why doesn't my WeakHashMap shrink?", "EnumMap or HashMap?", "What does a weak reference do?".

**Run:** `java --add-opens java.base/java.util=ALL-UNNAMED SmLab.java` on JDK 21 (about 2 s). The flag lets the program read the private fields; without it, it stops with an `IllegalStateException`. The timed part: `java -Xmx2g SmBench.java` (about 8 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `SmLab` printed the same output on 6 runs (md5 `34933e82`), and the pasted output is a 7th. Its random choices come from a seeded `Random`; the identity hash codes, and so the `IdentityHashMap` slots, differ on every run, so it prints only counts of agreement.
- **Reading private fields:** `RegularEnumSet.elements`, `JumboEnumSet.elements`, `EnumMap.vals`, `IdentityHashMap.table` and `NULL_KEY`, and `WeakHashMap.table` with its entries' `next` are JDK internals; the names are JDK 21's and can change. `--add-opens` is a standard JVM option; nothing was installed.
- **The models** are my reading of the rules, written separately:
  - **`EnumSet`:** bit i of word i / 64 is the constant with ordinal i; compared with the real words, the size and the iteration order after each of 8 kinds of call (`add`, `remove`, `addAll`, `removeAll` and `retainAll` of a range, `complementOf`, removing through the iterator, `copyOf`).
  - **`EnumMap`:** a `HashMap` from ordinal to value; slot i must be `null` if the key is absent, the value if it is present, and one shared marker object if the value is `null`.
  - **`IdentityHashMap`:** a replica with the hash `((h << 1) − (h << 8)) & (length − 1)` of the identity hash code h, keys at even slots and values after them, probing two slots on (wrapping to 0), a table that doubles before an insert would make 3 × size > length, the starting length from the constructor's expected size, and the deletion that moves later keys of the run back into the hole. Compared slot by slot, by `==`, with the real table after every operation.
- **A check of the checks:** I broke each model on purpose in a copy and reran it (on the final version):
  | Broken copy | Disagreements |
  |---|---|
  | `IdentityHashMap` hash `(h << 1)` instead of `(h << 1) − (h << 8)` | 22,375 of 50,000 |
  | deletion that moves a key back but keeps looking from the old hole | 23,490 of 50,000 |
  | the smallest presized table (8 slots) up to an expected size of 3 instead of 2 | 28 of 50,000 |
  | growth at 3 × size ≥ length instead of > | 0: a power of two is never a multiple of 3, so the two can't differ |
  | `complementOf` in the model as a NOT of whole words | 3,576 / 0 / 3,718 of 8,000 (5 / 64 / 65 constants): with 64 there are no unused bits, so the two agree |
  | the `EnumMap` null marker expected as a plain `null` | 6,068 of 8,000 |
- **`WeakHashMap`** depends on the GC, so the program calls `System.gc()` up to 50 times, 20 ms apart, until a condition holds, and prints whether it held; it held in all 7 runs.
- `SmBench` times each case twice untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). Its memory lines count the bytes the measuring thread allocated (`com.sun.management.ThreadMXBean`, a HotSpot API), which came out the same in all 7 runs.
- What I say about the JDK source and about reasons behind design choices is as I know it; the programs show only what their outputs show.
- **What I changed after a run:**
  - **The first `IdentityHashMap` check had no teeth for the hash.** Replacing the hash with `(h << 1) & (length − 1)` gave 0 disagreements. The reason: `h << 8` has its lowest 8 bits zero, so the two hashes agree on every table of 256 slots or fewer, and my runs (at most 60 keys) never grew past 256. I added runs with 400 keys and 600 operations, which reach 1,024 slots; the broken hash now disagrees (above).
  - **A broken copy that hung:** growing at 2 × size > length instead of 3 × size lets the key slots fill up completely, and my replica's probing loop then never ends. I stopped it; it shows why the real map must grow before the table is full, but it isn't a measurement.
  - **A raw-type `put`** first printed a lint warning when run from source; it moved into a small helper method with `@SuppressWarnings`. The output didn't change.
  - **My first wording said the `EnumSet` copy took "under 2 ns";** `fill.py`, which checks each claim against every run, failed on the pasted run's 2.1 ns, so the text now gives the range.
  - **`SmBench`'s memory lines** first included about 800 bytes I couldn't account for; I added a line that measures an empty measurement (792 bytes), and section 4 subtracts it.
- It builds on backend [Day 76](day-76-how-hashmap-works-inside.md) (HashMap inside), [Day 80](day-80-how-linkedhashmap-works-inside.md) (LinkedHashMap), [Day 71](day-71-bits-and-binary-data.md) (bits) and [Day 70](day-70-thread-local-state-and-request-context.md) (thread-local state, whose map also holds its keys weakly).

---

## 1. Simple explanation
> **In one line:** each of the four keeps `Map`'s or `Set`'s methods but changes one rule: enums become bits or array slots, equality becomes `==`, or the map stops keeping its keys alive.
>
> **Picture:** four kinds of cloakroom. One for a club with exactly 20 members, with one named hook each (`EnumMap`) or one tick box each (`EnumSet`). One that goes by the coat itself, not by the name tag, so two coats with the same tag get two hooks (`IdentityHashMap`). And one that throws a coat away once nobody holds its ticket any more (`WeakHashMap`).

- **`EnumSet`:** the constants of one enum are numbered 0, 1, 2, … (their ordinals), so a set is a row of bits; `contains` is one shift and one AND, and union or intersection is one OR or AND per 64 constants.
- **`EnumMap`:** an array with one slot per constant; `get(k)` is `vals[k.ordinal()]`. No hashing and no entry objects.
- **`IdentityHashMap`:** keys are equal only if they are the same object (`==`), and hashing uses `System.identityHashCode`, never the key's own `equals` or `hashCode`.
- **`WeakHashMap`:** an ordinary hash map whose entries are weak references to their keys; when no one else holds a key, the GC may clear it, and the map removes that entry the next time it is used.

## 2. Key definitions
> **In one line:** ordinal, universe, the two `EnumSet` classes, the null marker, identity hash code, linear probing, weak reference, reference queue.
>
> **Picture:** the labels on the four cloakrooms' doors.

- **Ordinal:** an enum constant's position in its declaration, from 0 (`Enum.ordinal()`).
- **Universe:** all constants of the enum; an `EnumSet` or `EnumMap` is tied to one enum type.
- **`RegularEnumSet`, `JumboEnumSet`:** the two package-private classes behind `EnumSet`: a single `long` called `elements` for up to 64 constants, a `long[]` (plus a size count) above that. The choice is made from the universe's size, not from how many constants the set holds.
- **The null marker:** `EnumMap` stores a null value as one shared private object (it prints as `java.util.EnumMap.NULL`), so that a `null` slot can mean "absent".
- **Identity hash code:** `System.identityHashCode(o)`, a number tied to the object, not to its contents; `Object.hashCode` returns it unless a class overrides it. It differs between runs.
- **Linear probing (open addressing):** no buckets and no entry objects; a key goes to its home slot, or the next free one.
- **Weak reference:** `java.lang.ref.WeakReference`, a reference the GC ignores when it decides whether an object is reachable; once the object is otherwise unreachable, the GC clears the reference.
- **Reference queue:** where the JVM puts cleared references (`ReferenceQueue`); `WeakHashMap` reads its queue to find entries to remove.

## 3. The program: four models against the real private state
> **In one line:** check each class against a model after every operation, then show what each one does differently from `HashMap`.
>
> **Picture:** an inspector who checks every hook, tick box and coat after every visitor.

```java
import java.lang.reflect.*; import java.util.*;

public class SmLab {                                                            // four special-purpose collections: their private state checked against models after every operation
    enum Small { A, B, C, D, E }
    enum Full { F0, F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12, F13, F14, F15, F16, F17, F18, F19, F20, F21, F22, F23, F24, F25, F26, F27, F28, F29, F30, F31, F32, F33, F34, F35, F36, F37, F38, F39, F40, F41, F42, F43, F44, F45, F46, F47, F48, F49, F50, F51, F52, F53, F54, F55, F56, F57, F58, F59, F60, F61, F62, F63 }                                                          // 64 constants: the most a RegularEnumSet holds
    enum Big { C0, C1, C2, C3, C4, C5, C6, C7, C8, C9, C10, C11, C12, C13, C14, C15, C16, C17, C18, C19, C20, C21, C22, C23, C24, C25, C26, C27, C28, C29, C30, C31, C32, C33, C34, C35, C36, C37, C38, C39, C40, C41, C42, C43, C44, C45, C46, C47, C48, C49, C50, C51, C52, C53, C54, C55, C56, C57, C58, C59, C60, C61, C62, C63, C64 }                                                            // 65 constants: one too many, so a JumboEnumSet
    static Object f(Object o, Class<?> c, String name) {                        // read a private field (needs --add-opens java.base/java.util=ALL-UNNAMED)
        try { Field fl = c.getDeclaredField(name); fl.setAccessible(true); return fl.get(o); }
        catch (InaccessibleObjectException e) { throw new IllegalStateException("run with --add-opens java.base/java.util=ALL-UNNAMED"); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    static Class<?> cls(String n) { try { return Class.forName(n); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); } }

    // ---- 1. EnumSet: one bit per constant ----
    static long[] words(EnumSet<?> s) {                                         // the real bits: RegularEnumSet.elements (a long) or JumboEnumSet.elements (a long[])
        Object e = f(s, s.getClass(), "elements"); return e instanceof Long l ? new long[] { l } : ((long[]) e).clone();
    }
    static <E extends Enum<E>> int[] checkSet(Class<E> c, Random r, int runs) {
        E[] u = c.getEnumConstants(); int n = u.length, ops = 0, bad = 0;
        for (int run = 0; run < runs; run++) {
            EnumSet<E> s = EnumSet.noneOf(c); long[] m = new long[(n + 63) / 64];   // the model: bit i of word i / 64 is constant i
            for (int step = 0; step < 40; step++) {
                int a = r.nextInt(n), b = a + r.nextInt(n - a), op = r.nextInt(8);
                switch (op) {
                    case 0 -> { s.add(u[a]); m[a >> 6] |= 1L << a; }
                    case 1 -> { s.remove(u[a]); m[a >> 6] &= ~(1L << a); }
                    case 2 -> { s.addAll(EnumSet.range(u[a], u[b])); for (int i = a; i <= b; i++) m[i >> 6] |= 1L << i; }
                    case 3 -> { s.removeAll(EnumSet.range(u[a], u[b])); for (int i = a; i <= b; i++) m[i >> 6] &= ~(1L << i); }
                    case 4 -> { s.retainAll(EnumSet.range(u[a], u[b])); for (int i = 0; i < n; i++) if (i < a || i > b) m[i >> 6] &= ~(1L << i); }
                    case 5 -> { s = EnumSet.complementOf(s); for (int i = 0; i < n; i++) m[i >> 6] ^= 1L << i; }
                    case 6 -> { for (Iterator<E> it = s.iterator(); it.hasNext(); ) if (it.next().ordinal() % 2 == a % 2) it.remove();
                                for (int i = 0; i < n; i++) if (i % 2 == a % 2) m[i >> 6] &= ~(1L << i); }
                    default -> { s = EnumSet.copyOf(s); }
                }
                ops++; int cnt = 0; List<E> order = new ArrayList<>();
                for (int i = 0; i < n; i++) if ((m[i >> 6] >>> i & 1) == 1) { cnt++; order.add(u[i]); }
                if (!Arrays.equals(words(s), m) || s.size() != cnt || !new ArrayList<>(s).equals(order)) bad++;
            }
        }
        return new int[] { ops, bad };
    }

    // ---- 2. EnumMap: one array slot per constant, with a marker for null values ----
    static int[] checkMap(Random r) {
        Big[] u = Big.values(); int ops = 0, bad = 0; Object marker = null; Set<String> markerNames = new TreeSet<>();
        for (int run = 0; run < 200; run++) {
            EnumMap<Big, Integer> m = new EnumMap<>(Big.class); Map<Integer, Integer> model = new HashMap<>();   // ordinal -> value, null allowed
            for (int step = 0; step < 40; step++) {
                int k = r.nextInt(u.length), op = r.nextInt(4); Integer v = r.nextInt(3) == 0 ? null : Integer.valueOf(1000 + r.nextInt(1000));
                switch (op) { case 0, 1 -> { m.put(u[k], v); model.put(k, v); } case 2 -> { m.remove(u[k]); model.remove(k); } default -> { if (r.nextInt(10) == 0) { m.clear(); model.clear(); } } }
                ops++; Object[] vals = (Object[]) f(m, EnumMap.class, "vals"); boolean ok = vals.length == u.length && m.size() == model.size();
                for (int i = 0; i < u.length && ok; i++) {
                    if (!model.containsKey(i)) ok = vals[i] == null && !m.containsKey(u[i]);
                    else if (model.get(i) == null) { if (marker == null) marker = vals[i]; ok = vals[i] != null && vals[i] == marker && m.containsKey(u[i]) && m.get(u[i]) == null; if (vals[i] != null) markerNames.add(vals[i].toString()); }
                    else ok = vals[i] == model.get(i);
                }
                List<Integer> keys = new ArrayList<>(); for (Big b : m.keySet()) keys.add(b.ordinal());
                if (!ok || !keys.equals(new ArrayList<>(new TreeSet<>(model.keySet())))) bad++;
            }
        }
        System.out.println("  the null-value marker prints as " + markerNames);
        return new int[] { ops, bad };
    }

    // ---- 3. IdentityHashMap: keys and values side by side in one array, linear probing, == ----
    static final class Replica {                                                // my reading of JDK 21's IdentityHashMap, written separately
        Object[] t; int size;
        Replica(int expected) { int cap = expected < 0 ? 32 : expected <= 2 ? 4 : Integer.highestOneBit(expected + (expected << 1)); t = new Object[2 * cap]; }
        static int hash(Object x, int len) { int h = System.identityHashCode(x); return ((h << 1) - (h << 8)) & (len - 1); }
        static int next(int i, int len) { return i + 2 < len ? i + 2 : 0; }
        void put(Object k, Object v) {
            for (;;) {
                int len = t.length, i = hash(k, len);
                for (; t[i] != null; i = next(i, len)) if (t[i] == k) { t[i + 1] = v; return; }
                int s = size + 1;
                if (3 * s > len) { grow(); continue; }                          // grow before the insert that would make the table more than a third full of keys
                t[i] = k; t[i + 1] = v; size = s; return;
            }
        }
        void grow() {
            Object[] old = t; t = new Object[2 * old.length];
            for (int j = 0; j < old.length; j += 2) if (old[j] != null) { int i = hash(old[j], t.length); while (t[i] != null) i = next(i, t.length); t[i] = old[j]; t[i + 1] = old[j + 1]; }
        }
        void remove(Object k) {
            int len = t.length, i = hash(k, len);
            for (; t[i] != null; i = next(i, len)) if (t[i] == k) { t[i] = t[i + 1] = null; size--; close(i); return; }
        }
        void close(int d) {                                                     // move later keys of the run back into the hole if their home allows it
            int len = t.length;
            for (int i = next(d, len); t[i] != null; i = next(i, len)) {
                int h = hash(t[i], len);
                if ((i < h && (h <= d || d <= i)) || (h <= d && d <= i)) { t[d] = t[i]; t[d + 1] = t[i + 1]; t[i] = t[i + 1] = null; d = i; }
            }
        }
    }
    static int maxLen;
    static int[] checkIdentity(Random r) {
        int ops = 0, bad = 0;
        for (int run = 0; run < 300; run++) {
            boolean big = run % 6 == 0; int expected = r.nextInt(3) == 0 ? -1 : r.nextInt(40); Object[] pool = new Object[big ? 400 : 60]; for (int i = 0; i < pool.length; i++) pool[i] = new Object();
            IdentityHashMap<Object, Object> m = expected < 0 ? new IdentityHashMap<>() : new IdentityHashMap<>(expected); Replica rep = new Replica(expected);
            for (int step = 0; step < (big ? 600 : 80); step++) {
                Object k = pool[r.nextInt(pool.length)];
                if (r.nextInt(3) > 0) { Object v = new Object(); m.put(k, v); rep.put(k, v); } else { m.remove(k); rep.remove(k); }
                ops++; Object[] t = (Object[]) f(m, IdentityHashMap.class, "table"); maxLen = Math.max(maxLen, t.length); boolean ok = t.length == rep.t.length && m.size() == rep.size;
                for (int i = 0; i < t.length && ok; i++) ok = t[i] == rep.t[i];
                if (!ok) bad++;
            }
        }
        return new int[] { ops, bad };
    }
    static int tableLen(IdentityHashMap<?, ?> m) { return ((Object[]) f(m, IdentityHashMap.class, "table")).length; }

    // ---- 4. WeakHashMap: entries are weak references to their keys ----
    record Key(int id) { }
    static int stale(WeakHashMap<?, ?> m) {                                     // entries still in the table whose key the GC has cleared, counted without calling the map
        int c = 0; Object[] tab = (Object[]) f(m, WeakHashMap.class, "table"); Class<?> ec = cls("java.util.WeakHashMap$Entry");
        for (Object e : tab) for (; e != null; e = f(e, ec, "next")) if (((java.lang.ref.Reference<?>) e).refersTo(null)) c++;
        return c;
    }
    static int inTable(WeakHashMap<?, ?> m) {
        int c = 0; Object[] tab = (Object[]) f(m, WeakHashMap.class, "table"); Class<?> ec = cls("java.util.WeakHashMap$Entry");
        for (Object e : tab) for (; e != null; e = f(e, ec, "next")) c++;
        return c;
    }
    static boolean gcUntil(java.util.function.BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 50; i++) { if (done.getAsBoolean()) return true; System.gc(); Thread.sleep(20); }
        return done.getAsBoolean();
    }

    @SuppressWarnings({ "unchecked", "rawtypes" }) static Object rawPut(Map m, Object k, Object v) { return m.put(k, v); }   // what generic code that lost its types can do
    public static void main(String[] a) throws Exception {
        Random r = new Random(8181);
        System.out.println("1. EnumSet");
        System.out.println("  classes: 5 constants " + EnumSet.noneOf(Small.class).getClass().getSimpleName() + ", 64 " + EnumSet.noneOf(Full.class).getClass().getSimpleName() + ", 65 " + EnumSet.noneOf(Big.class).getClass().getSimpleName());
        System.out.println("  allOf bits: 5 -> " + Long.toHexString(words(EnumSet.allOf(Small.class))[0]) + ", 64 -> " + Long.toHexString(words(EnumSet.allOf(Full.class))[0])
            + ", 65 -> " + Arrays.toString(Arrays.stream(words(EnumSet.allOf(Big.class))).mapToObj(Long::toHexString).toArray()));
        System.out.println("  EnumSet.of(E, B, D) prints " + EnumSet.of(Small.E, Small.B, Small.D) + "; bits " + Long.toBinaryString(words(EnumSet.of(Small.E, Small.B, Small.D))[0]));
        int[] c1 = checkSet(Small.class, r, 200), c2 = checkSet(Full.class, r, 200), c3 = checkSet(Big.class, r, 200);
        System.out.printf("  bits, size and order against a model: %,d / %,d / %,d operations (5 / 64 / 65 constants), disagreements %d / %d / %d%n", c1[0], c2[0], c3[0], c1[1], c2[1], c3[1]);

        System.out.println("2. EnumMap");
        EnumMap<Small, String> em = new EnumMap<>(Small.class); em.put(Small.D, "d"); em.put(Small.A, null); em.put(Small.C, "c");
        System.out.println("  put D, A=null, C -> " + em + "; vals length " + ((Object[]) f(em, EnumMap.class, "vals")).length + "; containsKey(A) " + em.containsKey(Small.A) + ", containsKey(B) " + em.containsKey(Small.B));
        try { em.put(null, "x"); } catch (NullPointerException e) { System.out.println("  put(null, x): NullPointerException"); }
        @SuppressWarnings("rawtypes") Map raw = em;
        try { rawPut(raw, "A", "x"); } catch (ClassCastException e) { System.out.println("  a String key through a raw Map: ClassCastException"); }
        System.out.println("  get(\"A\") through a raw Map: " + raw.get("A") + " (no exception)");
        int[] c4 = checkMap(r);
        System.out.printf("  vals, size, containsKey and key order against a model: %,d operations, disagreements %d%n", c4[0], c4[1]);

        System.out.println("3. IdentityHashMap");
        String s1 = new String("id"), s2 = new String("id"); Map<String, Integer> hm = new HashMap<>(), im = new IdentityHashMap<>();
        hm.put(s1, 1); hm.put(s2, 2); im.put(s1, 1); im.put(s2, 2);
        System.out.println("  two equal Strings that are different objects: HashMap size " + hm.size() + ", IdentityHashMap size " + im.size() + "; im.get(\"id\") " + im.get("id") + ", im.containsKey(s2) " + im.containsKey(s2));
        StringBuilder sb = new StringBuilder();
        for (int e : new int[] { 0, 2, 3, 5, 10, 21, 22, 42, 43, 100 }) sb.append(e).append("->").append(tableLen(new IdentityHashMap<>(e))).append(' ');
        System.out.println("  table length for new IdentityHashMap(n): " + sb.toString().trim() + "; default " + tableLen(new IdentityHashMap<>()));
        IdentityHashMap<Object, Object> g = new IdentityHashMap<>(); sb.setLength(0); int last = tableLen(g);
        for (int i = 1; i <= 200; i++) { g.put(new Object(), null); if (tableLen(g) != last) { last = tableLen(g); sb.append("size ").append(i).append(" -> ").append(last).append(", "); } }
        System.out.println("  growth from the default while adding 200 keys: " + sb.substring(0, sb.length() - 2));
        Object nk = f(null, IdentityHashMap.class, "NULL_KEY"); IdentityHashMap<Object, Object> nm = new IdentityHashMap<>(); nm.put(null, "n");
        boolean found = false; for (Object o : (Object[]) f(nm, IdentityHashMap.class, "table")) found |= o == nk;
        System.out.println("  put(null, n): get(null) " + nm.get(null) + "; the table holds the NULL_KEY marker: " + found);
        int[] c5 = checkIdentity(r);
        System.out.printf("  the whole table against a replica (hash, probing, growth, deletion): %,d operations, tables up to %,d slots, disagreements %d%n", c5[0], maxLen, c5[1]);

        System.out.println("4. WeakHashMap");
        WeakHashMap<Key, String> w = new WeakHashMap<>(); List<Key> strong = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) { Key k = new Key(i); w.put(k, "v" + i); if (i % 2 == 0) strong.add(k); }
        boolean cleared = gcUntil(() -> stale(w) == 500);
        System.out.println("  1,000 keys, 500 still held elsewhere: after System.gc() the GC cleared 500 keys: " + cleared + "; entries still in the table " + inTable(w));
        boolean gone = gcUntil(() -> w.size() == 500);
        System.out.println("  then size() " + w.size() + " (reached: " + gone + "), entries in the table " + inTable(w) + "; get(new Key(0)) " + w.get(new Key(0)) + ", get(new Key(1)) " + w.get(new Key(1)));
        WeakHashMap<Key, Object[]> back = new WeakHashMap<>(); for (int i = 0; i < 1_000; i++) { Key k = new Key(i); back.put(k, new Object[] { k }); }
        gcUntil(() -> false);
        System.out.println("  1,000 values that point at their own keys, after 50 System.gc() calls: size " + back.size());
        WeakHashMap<Object, String> lit = new WeakHashMap<>(); lit.put("literal", "a"); lit.put(Integer.valueOf(7), "b"); lit.put(Integer.valueOf(1_000_000), "c"); lit.put(new String("built"), "d");
        gcUntil(() -> lit.size() == 2);
        System.out.println("  keys \"literal\", Integer 7, Integer 1,000,000 (unshared), new String(built): left after GC " + new TreeSet<>(lit.values()));
        strong.clear(); boolean all = gcUntil(() -> w.isEmpty());
        System.out.println("  after dropping the other 500: empty " + all);
    }
}
```

Real output (JDK 21):

```text
1. EnumSet
  classes: 5 constants RegularEnumSet, 64 RegularEnumSet, 65 JumboEnumSet
  allOf bits: 5 -> 1f, 64 -> ffffffffffffffff, 65 -> [ffffffffffffffff, 1]
  EnumSet.of(E, B, D) prints [B, D, E]; bits 11010
  bits, size and order against a model: 8,000 / 8,000 / 8,000 operations (5 / 64 / 65 constants), disagreements 0 / 0 / 0
2. EnumMap
  put D, A=null, C -> {A=null, C=c, D=d}; vals length 5; containsKey(A) true, containsKey(B) false
  put(null, x): NullPointerException
  a String key through a raw Map: ClassCastException
  get("A") through a raw Map: null (no exception)
  the null-value marker prints as [java.util.EnumMap.NULL]
  vals, size, containsKey and key order against a model: 8,000 operations, disagreements 0
3. IdentityHashMap
  two equal Strings that are different objects: HashMap size 1, IdentityHashMap size 2; im.get("id") null, im.containsKey(s2) true
  table length for new IdentityHashMap(n): 0->8 2->8 3->16 5->16 10->32 21->64 22->128 42->128 43->256 100->512; default 64
  growth from the default while adding 200 keys: size 22 -> 128, size 43 -> 256, size 86 -> 512, size 171 -> 1024
  put(null, n): get(null) n; the table holds the NULL_KEY marker: true
  the whole table against a replica (hash, probing, growth, deletion): 50,000 operations, tables up to 1,024 slots, disagreements 0
4. WeakHashMap
  1,000 keys, 500 still held elsewhere: after System.gc() the GC cleared 500 keys: true; entries still in the table 1000
  then size() 500 (reached: true), entries in the table 500; get(new Key(0)) v0, get(new Key(1)) null
  1,000 values that point at their own keys, after 50 System.gc() calls: size 1000
  keys "literal", Integer 7, Integer 1,000,000 (unshared), new String(built): left after GC [a, b]
  after dropping the other 500: empty true
```

What it shows:
- **All four models hold:** 0 disagreements in 24,000 `EnumSet` operations (8,000 for each of 5, 64 and 65 constants), 8,000 `EnumMap` operations and 50,000 `IdentityHashMap` operations. That makes 82,000 operations, each followed by a comparison of the whole private state, not only of the answers.
- **`EnumSet` switches class at 65 constants:** 64 constants still fit one `long` (`allOf` is all 64 bits set, `ffffffffffffffff`); 65 need two words, the second holding one bit. The 5-constant `allOf` is `1f`: bits 0 to 4, and the 59 unused bits stay 0. The broken model that flipped whole words in `complementOf` disagreed for 5 and 65 constants, so the real class keeps the unused bits clear even after a complement.
- **Order is ordinal order:** `EnumSet.of(E, B, D)` prints `[B, D, E]`, and its bits are `11010` (B is bit 1, D bit 3, E bit 4). An `EnumMap` iterates in declaration order too, whatever the order of the `put`s: `{A=null, C=c, D=d}`.
- **`EnumMap` and nulls:** a null value is allowed, and stored as the marker, so `containsKey(A)` is true while `containsKey(B)` is false. A null key throws `NullPointerException`. A key of the wrong type throws `ClassCastException` on `put`, but `get("A")` just returns `null` (as I know the source, the lookup checks the key's class first).
- **`IdentityHashMap` goes by the object:** two `new String("id")` are one key in `HashMap` and two in `IdentityHashMap`, and `get("id")` with the literal finds neither, because the literal is a third object.
- **Its table:** the length is always a power of two, holds 2 slots per key, and grows before 3 × size would exceed it. So the default table of 64 slots takes 21 keys, and the 22nd doubled it to 128; then 43 → 256, 86 → 512 and 171 → 1,024. `new IdentityHashMap(n)` picks the table that takes n keys without growing: 21 → 64 slots, 22 → 128; the smallest is 8 slots. `null` is a legal key, stored as a private `NULL_KEY` object.
- **`WeakHashMap` keeps cleared entries until it is used:** after the GC cleared 500 keys, all 1,000 entries were still in its table; the first `size()` call removed the 500 stale ones (the table then held 500). Lookups still use `equals`: `get(new Key(0))` found key 0, a record equal to the one still held.
- **Values that point at their keys keep them alive:** with each value holding its own key, the GC cleared nothing after 50 `System.gc()` calls, and the map kept all 1,000 entries. The map holds its values strongly, and the value holds the key.
- **Some keys can't be cleared:** the string literal and `Integer.valueOf(7)` stayed (literals are held by the class's constant pool, and small `Integer`s by `Integer`'s cache of −128 to 127, as I know them); `Integer.valueOf(1_000_000)` and `new String("built")` went.

## 4. Speed and memory, timed
> **In one line:** the enum collections are several times faster and smaller than the hash versions; `IdentityHashMap` is smaller still and faster to read, but its puts were slower here.
>
> **Picture:** the named hooks beat a hash table for a fixed club; the coat-by-coat cloakroom has no tickets to print.

```java
import java.lang.management.*; import java.util.*;

public class SmBench {                                                          // the special-purpose collections against HashMap and HashSet; times change on every run
    enum Field { F0, F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12, F13, F14, F15, F16, F17, F18, F19 }
    static long med(long[] v) { long[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static long alloc() { return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes(); }
    static long sink;
    static double time(Runnable job, int ops) { long[] t = new long[5]; for (int rep = -2; rep < 5; rep++) { long t0 = System.nanoTime(); job.run(); if (rep >= 0) t[rep] = System.nanoTime() - t0; } return med(t) / (double) ops; }
    public static void main(String[] a) {
        Random r = new Random(81); Field[] u = Field.values(); int n = 10_000_000; Field[] probe = new Field[n]; for (int i = 0; i < n; i++) probe[i] = u[r.nextInt(u.length)];
        Map<Field, Integer> em = new EnumMap<>(Field.class), hm = new HashMap<>(); for (Field f : u) { em.put(f, f.ordinal()); hm.put(f, f.ordinal()); }
        double eg = time(() -> { for (Field f : probe) sink += em.get(f); }, n), hg = time(() -> { for (Field f : probe) sink += hm.get(f); }, n);
        System.out.printf("get over 20 enum keys: EnumMap %.2f ns, HashMap %.2f ns%n", eg, hg);
        Set<Field> es = EnumSet.noneOf(Field.class), hs = new HashSet<>(); for (Field f : u) if (f.ordinal() % 3 == 0) { es.add(f); hs.add(f); }
        double ec = time(() -> { for (Field f : probe) if (es.contains(f)) sink++; }, n), hc = time(() -> { for (Field f : probe) if (hs.contains(f)) sink++; }, n);
        System.out.printf("contains over 20 enum constants: EnumSet %.2f ns, HashSet %.2f ns%n", ec, hc);
        EnumSet<Field> x = EnumSet.range(Field.F2, Field.F15), y = EnumSet.range(Field.F10, Field.F19); Set<Field> hx = new HashSet<>(x), hy = new HashSet<>(y);
        double eu = time(() -> { for (int i = 0; i < 1_000_000; i++) { EnumSet<Field> z = EnumSet.copyOf(x); z.retainAll(y); sink += z.size(); } }, 1_000_000);
        double hu = time(() -> { for (int i = 0; i < 1_000_000; i++) { Set<Field> z = new HashSet<>(hx); z.retainAll(hy); sink += z.size(); } }, 1_000_000);
        System.out.printf("copy and intersect two sets of 14 and 10 constants: EnumSet %.1f ns, HashSet %.1f ns%n", eu, hu);
        int m = 1_000_000; Object[] keys = new Object[m]; for (int i = 0; i < m; i++) keys[i] = new Object(); Object[] look = new Object[m]; for (int i = 0; i < m; i++) look[i] = keys[r.nextInt(m)];
        double ip = time(() -> { Map<Object, Object> z = new IdentityHashMap<>(); for (Object k : keys) z.put(k, k); sink += z.size(); }, m);
        double hp = time(() -> { Map<Object, Object> z = new HashMap<>(); for (Object k : keys) z.put(k, k); sink += z.size(); }, m);
        Map<Object, Object> im = new IdentityHashMap<>(), hm2 = new HashMap<>(); for (Object k : keys) { im.put(k, k); hm2.put(k, k); }
        double ig = time(() -> { for (Object k : look) if (im.get(k) != null) sink++; }, m), hg2 = time(() -> { for (Object k : look) if (hm2.get(k) != null) sink++; }, m);
        System.out.printf("1,000,000 Object keys: put IdentityHashMap %.1f ns, HashMap %.1f ns; get IdentityHashMap %.1f ns, HashMap %.1f ns%n", ip, hp, ig, hg2);
        long b0 = alloc(); Map<Object, Object> zi = new IdentityHashMap<>(); for (Object k : keys) zi.put(k, k); long b1 = alloc(); Map<Object, Object> zh = new HashMap<>(); for (Object k : keys) zh.put(k, k); long b2 = alloc();
        System.out.printf("allocated while building from 1,000,000 pre-made keys: IdentityHashMap %,d bytes, HashMap %,d bytes%n", b1 - b0, b2 - b1);
        long c0 = alloc(); Map<Field, Integer> ze = new EnumMap<>(Field.class); for (Field f : u) ze.put(f, 1); long c1 = alloc(); Map<Field, Integer> zz = new HashMap<>(); for (Field f : u) zz.put(f, 1); long c2 = alloc();
        System.out.printf("allocated for a map of all 20 constants: EnumMap %,d bytes, HashMap %,d bytes%n", c1 - c0, c2 - c1);
        long d0 = alloc(); long d1 = alloc(); System.out.printf("an empty measurement (two calls in a row) allocated %,d bytes%n", d1 - d0);
        sink += zi.size() + zh.size() + ze.size() + zz.size(); if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
get over 20 enum keys: EnumMap 0.75 ns, HashMap 6.30 ns
contains over 20 enum constants: EnumSet 3.45 ns, HashSet 11.41 ns
copy and intersect two sets of 14 and 10 constants: EnumSet 2.0 ns, HashSet 389.4 ns
1,000,000 Object keys: put IdentityHashMap 99.8 ns, HashMap 89.1 ns; get IdentityHashMap 17.3 ns, HashMap 27.1 ns
allocated while building from 1,000,000 pre-made keys: IdentityHashMap 33,555,280 bytes, HashMap 48,779,976 bytes
allocated for a map of all 20 constants: EnumMap 928 bytes, HashMap 1,704 bytes
an empty measurement (two calls in a row) allocated 792 bytes
```

- **One thread, 7 runs.** Times are per operation; the keys were made before timing.

  | Case | Special collection (ns) | Hash version (ns) |
  |---|---|---|
  | `get`, 20 enum keys, 10,000,000 random lookups | `EnumMap` 0.75–0.96 | `HashMap` 4.63–6.30 |
  | `contains`, 20 constants, 7 in the set | `EnumSet` 3.26–3.51 | `HashSet` 9.77–11.41 |
  | copy a set of 14 constants and intersect with 10 | `EnumSet` 1.8–2.0 | `HashSet` 232.4–389.4 |
  | `put` of 1,000,000 `Object` keys into a new map | `IdentityHashMap` 89.1–147.8 | `HashMap` 71.4–109.9 |
  | `get` of 1,000,000 random present keys | `IdentityHashMap` 15.8–17.3 | `HashMap` 25.2–29.4 |

  - **Enum keys:** `EnumMap.get` was 5.6 to 8.4 times faster than `HashMap.get` in each run, and `EnumSet.contains` 2.9 to 3.3 times faster than `HashSet.contains`: an array read or a bit test against a hash, a bin and an `equals`.
  - **Copy and intersect:** about 2 ns (1.8–2.0) is less than a heap allocation should cost, so the JIT probably removed the copy (escape analysis, as I know it); I didn't check. Read it as "the `EnumSet` version can vanish into a few bit operations", not as a price; the `HashSet` version allocated a table and nodes every time.
  - **`IdentityHashMap`:** its `get` was faster than `HashMap`'s in every run, and its `put` slower in every run. The put times spread more across runs than the others did (89.1–147.8 and 71.4–109.9); I didn't measure why, nor why its puts are slower.
- **Memory, the same in all 7 runs** (each number minus the 792 bytes an empty measurement allocated):
  - **`IdentityHashMap`, 1,000,000 keys:** 33,554,488 bytes. By hand: its 17 tables from 64 to 4,194,304 slots (3 × 1,000,000 needs more than 2,097,152), each a 16-byte array header plus 4 bytes per slot, are 33,554,448; the other 40 are the map object, as I count it. About 16.8 bytes per key in the final table.
  - **`HashMap`, the same keys:** 48,779,184 bytes. By hand: 1,000,000 nodes of 32 bytes (12-byte header, hash, key, value, next, as I know the layout) and 18 tables from 16 to 2,097,152 slots, 16,777,440 bytes, plus 48 for the map: 48,777,488. I didn't account for the other 1,696.
  - **20 enum keys:** `EnumMap` 136 bytes (a 96-byte array of 20 references, plus 40 for the map), `HashMap` 912 (20 nodes of 32, tables of 16 and 32 slots, 80 and 144 bytes, and 48 for the map): both match my counts exactly.
  - **The 792 bytes** are what reading the allocation counter itself allocates (between two readings in a row); they are probably the 792 bytes that [Day 80's practice](day-80-practice-problems.md) left untraced, since that set's formula fell short of the measured allocation by exactly 792 bytes for both maps.

## 5. Patterns in production practice
> **In one line:** enum collections for flags, states and per-enum tables; identity maps for object graphs; weak maps only for metadata about objects someone else owns.
>
> **Picture:** the house rules of each cloakroom.

- **Flags and permissions:** `EnumSet<Permission>` instead of an `int` of bit flags: the same bits, with type safety and readable `toString`. Store it as a bitmask (or a list of names) if it must outlive the enum's declaration order, because ordinals change when constants are reordered.
- **State machines:** `EnumMap<State, EnumSet<State>>` for the allowed transitions (LLD covers state machines); lookups are array reads.
- **Counting by category:** `EnumMap<Status, Long>`, or `Collectors.groupingBy(f, () -> new EnumMap<>(Status.class), counting())`.
- **Object graphs:** `IdentityHashMap` as the "visited" or "already copied" table when walking or deep-copying objects whose `equals` would merge distinct objects, or whose `hashCode` changes as they mutate; serializers and proxies do this, as I know them. `Collections.newSetFromMap(new IdentityHashMap<>())` gives an identity set.
- **Metadata attached to objects you don't own:** `WeakHashMap<Owner, Extra>`, so the entry leaves when the owner does. The value must not refer to the key (section 3), and the key's `equals` should be identity-like, or a different but equal key keeps finding the entry.
- **Caches:** not `WeakHashMap`: its entries go when the key is unreachable, not when memory is short, and with a key like a string you rebuilt yourself they go at the next GC. Use a size-bounded cache (Day 65; Caffeine has weak and soft keys and values, as I know it).
- **Threads:** none of the four is thread-safe; wrap with `Collections.synchronizedMap`, or use a concurrent map. A `WeakHashMap` changes even on reads (its stale-entry cleanup), so reads need the lock too.

## 6. Java built-ins used today, explained
> **In one line:** the factories, the constructors, and the reference classes.
>
> **Picture:** the labels on the levers.

- **`EnumSet.noneOf(C.class)`, `allOf`, `of(a, b, …)`, `range(from, to)` (both ends included), `complementOf(s)`, `copyOf(c)`:** the only ways to make one; there is no public constructor.
- **`new EnumMap<>(C.class)`:** tied to one enum; `new EnumMap<>(otherMap)` copies, and needs a non-empty map unless it is itself an `EnumMap`, as I know the Javadoc.
- **`new IdentityHashMap<>(expectedMaxSize)`:** presizes for that many keys (section 3).
- **`System.identityHashCode(o)`:** the hash `Object.hashCode` would give, even if the class overrides it.
- **`WeakReference<T>`, `ReferenceQueue<T>`, `Reference.refersTo(o)` (JDK 16):** a weak reference, the queue for cleared ones, and a test that doesn't create a strong reference (the program used `refersTo(null)` to count cleared keys).
- **`System.gc()`:** a request, not a command; the program retries and reports whether the condition was reached.
- **`--add-opens java.base/java.util=ALL-UNNAMED`:** lets reflection read the package's private fields.

## 7. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the cloakrooms' incident book.

1. **Persisting ordinals or `EnumSet` bits** and then reordering the enum: every stored set changes meaning.
2. **Expecting `EnumMap` to keep insertion order:** it iterates in declaration order.
3. **Assuming `EnumMap.get` with a wrong-type key fails loudly:** it returns `null`.
4. **Using `IdentityHashMap` with string or boxed keys built at run time:** equal values are different keys, and a lookup with a literal finds nothing.
5. **Using it as a general map:** it breaks `Map`'s contract on purpose (the Javadoc says so, as I know it); pass it only where identity is meant.
6. **A `WeakHashMap` whose values refer to their keys:** nothing is ever cleared (1,000 of 1,000 kept).
7. **String literals, small `Integer`s or enum constants as `WeakHashMap` keys:** they are always reachable, so their entries never go.
8. **`WeakHashMap` as a cache:** entries vanish at the next GC whenever only the map refers to the key.
9. **Reading a `WeakHashMap` from several threads without a lock:** reads remove stale entries.

## 8. Every-corner checklist
> **In one line:** tick each before choosing one of the four.
>
> **Picture:** the inspector's form.

- [ ] Enum keys or elements: `EnumMap`/`EnumSet`, unless the enum's order will change and the data is stored.
- [ ] Null values in an `EnumMap` are fine; null keys are not.
- [ ] Identity really wanted (object graphs), and no one will pass it where `equals` is expected.
- [ ] `IdentityHashMap` presized when the count is known.
- [ ] `WeakHashMap` keys compared by identity in practice, values that don't refer to keys, and no reliance on when entries go.
- [ ] A lock if threads share any of them.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the cloakrooms' FAQ.

1. **How is EnumSet implemented?** As bits: one `long` for up to 64 constants (`RegularEnumSet`), a `long[]` above (`JumboEnumSet`); `contains`, `add` and set operations are bit operations.
2. **How is EnumMap implemented?** An array indexed by ordinal, with a marker object for null values, so `null` in a slot means absent.
3. **When would you use IdentityHashMap?** When two equal objects must count as two, as in walking or copying an object graph; it uses `==` and the identity hash code.
4. **How does IdentityHashMap store entries?** Keys and values side by side in one array, linear probing, a table kept at most a third full of keys, and deletion that moves later keys back to close the gap.
5. **How does WeakHashMap work?** Its entries are weak references to the keys; when the GC clears one, the reference goes on a queue (as I know the source), and the map removes those entries on its next use (section 3 saw 1,000 entries in the table until the first `size()`).
6. **Why doesn't my WeakHashMap shrink?** Something still refers to the keys: often the values themselves, or keys that are literals or cached boxes.
7. **EnumMap or HashMap for enum keys?** `EnumMap`: in these runs its `get` was 5.6 to 8.4 times faster, and a map of 20 keys took 136 bytes against 912 (section 4).
8. **Are any of them thread-safe?** No.

## 10. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the incident log.

1. **"After adding a constant to the enum, users have permissions they never had."** Sets were stored as bits or ordinals and the new constant was inserted in the middle; store names, or only ever append constants.
2. **"Our deep-copy tool merges objects that happen to be equal."** Its visited table is a `HashMap`; use an `IdentityHashMap`.
3. **"Memory grows although we use a WeakHashMap for per-session data."** The values hold the sessions (the keys); hold something else, or remove entries explicitly.
4. **"Our WeakHashMap cache has a 3% hit ratio."** Its keys are rebuilt strings, unreachable right after the `put`, so each GC empties it; use a bounded cache.
5. **"A map lookup returns null for a key we just added."** An `IdentityHashMap`, and the lookup key is an equal but different object.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 81 practice problems](day-81-practice-problems.md): 12 Java problems on `EnumSet` bits, a reordered enum, `EnumMap` with null values, `IdentityHashMap`'s table growth, linear probing with deletion, equality against identity, a deep copy, which `WeakHashMap` entries survive a GC, when stale entries go, memory per map, set algebra past 64 constants, and counting by an enum.
- **Quick revision:**
  - `EnumSet`: bits, one `long` up to 64 constants, `long[]` above; ordinal order.
  - `EnumMap`: an array by ordinal, a marker for null values, no null keys, declaration order.
  - `IdentityHashMap`: `==`, keys and values in one array, linear probing, grows before 3 × size > length.
  - `WeakHashMap`: weak keys, strong values, stale entries removed on the next call.
  - None is thread-safe.
