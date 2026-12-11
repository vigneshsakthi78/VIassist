# Backend Day 95: How List.of, Set.of and Map.of Work Inside (they return small final classes from `java.util.ImmutableCollections`: `List12`/`Set12` keep one or two elements in fields, `ListN` keeps a private array, `SetN` and `MapN` are **open-addressing** hash tables of twice the needed size with **linear probing**, and the sets and maps iterate from a **random salt chosen when the JVM starts**, so their order changes from run to run on purpose)

**Goal:**
- Know which class each factory returns: `List12`, `ListN`, `Set12`, `SetN`, `Map1`, `MapN`; that `List.of()` and `Set.of()` are shared empty instances; and that `copyOf` returns the same object when it is already immutable.
- Know the rules people trip over: no nulls (not even in `contains(null)`), duplicates in `Set.of`/`Map.of` throw `IllegalArgumentException`, every mutator throws `UnsupportedOperationException`, and `List.of(array)` copies the array.
- Know how `SetN` and `MapN` store and find elements: a table of 2n slots (sets) or 2n key–value pairs (maps), slot = `floorMod(hashCode, slots)`, step to the next slot on a collision, wrap at the end; and how the iterator walks the table from a salted start in a salted direction.
- Know how these differ from `Arrays.asList`, `Collections.unmodifiableList`, `Stream.toList()` and `Collectors.toUnmodifiableList()`.
- Ready for: "What does List.of return?", "Why can't Set.of hold null?", "Why does Set.of print in a different order each run?", "List.of vs Arrays.asList vs unmodifiableList?", "How is Set.of implemented?", "Is Set.copyOf free?", "Why did my test pass locally and fail in CI after switching to Set.of?".

**Run:** `java --add-opens java.base/java.util=ALL-UNNAMED ImmLab.java` on JDK 21 (about 1 s; the flag lets the lab read the JDK's private fields and call `MapN`'s constructor by reflection). The timed part: `javac ImmLab.java ImmTimed.java && java ImmTimed` (about 5 s; it starts 8 child JVMs, and its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. Class names, field names (`elements`, `table`, `SALT32L`, `REVERSE`) and the algorithms are JDK 21's private internals: the JDK source wasn't on the box, so I read them from the bytecode with `javap -c -p` (the constructor and `probe` of `SetN` and `MapN`, both iterators, `Set12`'s iterator, the static initialiser that sets the salt, and `Set.copyOf`). Other versions may differ.
- `ImmLab` printed the same output on 6 runs (md5 `ce917346`), and the pasted output is a 7th; every run is a fresh JVM with a different salt, and the output is written so that it doesn't depend on the salt (12 more runs while writing gave the same md5).
- **The model check (part D)** uses the **real classes as the reference**:
  - **My copy** (`MySet`, `MyMap`) is a table built from the rules above, with its own probing and its own iterator; it reads only the salt (`SALT32L`, `REVERSE`) from the real class, by reflection.
  - **Each of 2,000 random calls** builds a set of 0 to 12 elements with `Set.of(array)`, or a map of 2 to 8 pairs with `MapN`'s own constructor (the one `Map.of` calls for 2 or more pairs). Keys are chosen so collisions come up: small ints, multiples of 8, negative ints near `Integer.MIN_VALUE` (negative hash codes), random ints, strings with equal hash codes (`"Aa"` and `"BB"` are both 2112) and short random strings. About 1 call in 15 repeats an element (a duplicate), about 1 in 25 sets contains a null, about 1 in 40 map values is null.
  - The real and my copy must throw the same exception (and the same message for duplicates), or else build exactly the same table array (`elements` or `table`, slot by slot), iterate in the same order, and answer the same `contains`/`get` for 10 random probes. 0 of 2,000 differed.
  - **12 planted bugs** in my copy, all caught. Whether a bug that only changes the iteration order shows up against the real class depends on this JVM's salt, so the lab reports each bug twice, both independent of the salt: **layout** = calls (of the 2,000) whose exceptions, table or lookups differ from the real class; **order** = inputs (the same 2,000) where the bug's iteration order differs from my correct copy's under 4 fixed salts in both directions. My correct copy's order is itself checked against the real iterator in every run.
- `ImmTimed` builds every collection from the same elements and counts hits, so the work can't be skipped; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Each lookup figure is the best of 5 rounds.
- **What I changed after a run:**
  - **The first random check differed in 42 of 2,000 calls,** all about nulls: the real `SetN` checks elements one by one (a duplicate before a null throws `IllegalArgumentException`, not `NullPointerException`) and its null error carries a "helpful NPE" message, while my copy checked all nulls first. I moved the check into the loop and compare exception classes (plus the message for duplicates). For maps I had built them with `Map.ofEntries`, where `Map.entry(k, null)` throws before any table exists; the check now calls `MapN`'s constructor directly.
  - **One planted bug was harmless:** "map probing steps 1 slot, not 2" can't change anything, because a value slot is never empty while its key slot is full (values can't be null), so the probe always lands on the same empty key slot. I replaced it with "the map table has 2n slots, not 4n".
  - **The md5 changed between runs at first,** because some bugs were caught or not depending on the salt: "map iteration starts at the pair number" is invisible in a JVM whose start pair is 0, and it threw in others. That's why the order bugs are now measured against my own correct copy under fixed salts (above).
  - **While chasing that, I found a bug in the lab itself:** a `//` comment I had put in the middle of a line swallowed the set-order check that followed it, so for a while the iteration order of sets wasn't compared with the real class at all. With the check restored, the real design still differs in 0 of 2,000 calls.
  - The md5 above is from after these changes.
- **What the runs showed:**
  - **Classes:** sizes 1–2 give `List12`/`Set12`, 0 and 3+ give `ListN`/`SetN`; `Map.of(k, v)` is `Map1`, more pairs `MapN`; `Stream.toList()` and `toUnmodifiableList()` are `ListN` too, but `Stream.toList()` allows nulls.
  - **Layout:** `Set.of("a", "b", "c", "d", "e")` is a table of 10 slots `[d, e, null, null, null, null, null, a, b, c]`; three keys with hash 2112 sit in consecutive pairs of a 12-slot map table. With 1,000 random ints in 2,000 slots, a hit looked at 1.529 slots on average and a miss 2.510.
  - **Order across JVMs:** 8 fresh JVMs printed `Set.of("a" .. "h")` in 2 to 6 different orders per run of `ImmTimed`, always a rotation of a–h forwards or backwards.
  - **Speed:** `contains` took 4.98–5.94 ns on `Set.of` and 4.80–6.96 on `HashSet` at 4 elements, 6.83–8.15 against 5.26–6.47 at 4,096; `List.of(...).contains` scans and took 2372.06–6598.59 ns at 4,096. `Set.copyOf` of 1,000 elements took 19.77–23.04 us against 11.53–12.94 for `new HashSet<>(list)`, because it builds a `HashSet` first.
- It builds on backend Day 76 (how `HashMap` works inside), Day 77 (`ArrayList`, `ArrayDeque`, `PriorityQueue`) and Day 81 (`EnumSet`, `IdentityHashMap`: another open-addressing table).

---

## 1. Simple explanation
> **In one line:** `List.of`, `Set.of` and `Map.of` give you small, read-only, null-free collections built by tiny special classes: tiny sizes keep elements in fields, larger sets and maps use a half-empty array and look for the next free seat on a clash.
>
> **Picture:** a cinema with twice as many seats as guests. Each guest's ticket names a seat (the hash); if it's taken, they sit in the next free one along the row, wrapping to the front. The usher who reads out the guests starts at a seat chosen by a die rolled when the cinema opened that day.

- **Read-only, for real:** unlike `Collections.unmodifiableList`, there is no list behind it that someone else can change; the contents are fixed when it's built.
- **No nulls:** `Set.of(1, null)` and even `Set.of(1).contains(null)` throw `NullPointerException`, so "absent" can never be confused with "null element".
- **Duplicates are a bug:** `Set.of(1, 1)` throws, because a literal with a repeated element is almost always a mistake; `Set.copyOf` quietly removes duplicates instead.
- **Unpredictable order, deliberately:** the salt changes per JVM so code doesn't come to depend on an order nobody promised.

## 2. Key definitions
> **In one line:** immutable vs unmodifiable view, value-based class, open addressing, linear probing, load factor, probe, salt, `floorMod`.
>
> **Picture:** the labels on the cinema's walls.

- **Immutable collection:** its contents can't change after construction, through any reference. **Unmodifiable view:** a wrapper that refuses changes but shows changes made to the collection behind it.
- **`List12` / `Set12`:** fields `e0` and `e1`; for one element, `e1` holds a private marker object `EMPTY`.
- **`ListN`:** a private `Object[] elements` and a flag `allowNulls` (true only for `Stream.toList()`).
- **`SetN`:** `Object[] elements` of 2 × size slots (`EXPAND_FACTOR` = 2) and `size`. **`MapN`:** `Object[] table` of 4 × size slots: key at an even index, its value right after.
- **Open addressing:** elements live in the array itself, not in linked nodes; a clash is resolved by trying other slots. **Linear probing:** try the next slot, then the next, wrapping to 0.
- **Load factor:** elements ÷ slots; here at most 0.5, so an empty slot is always found and probes stay short.
- **Probe:** looking at one slot during a search. `probe(o)` returns the slot that holds `o`, or −(empty slot + 1) if it isn't there.
- **`Math.floorMod(h, n)`:** the remainder in 0 … n − 1 even for negative `h` (`%` would give a negative index).
- **Salt (`SALT32L`) and `REVERSE`:** set once per JVM from `System.nanoTime()` (or a seed stored in a CDS archive): `SALT32L = (int)((0x243F6A8885A308D3L × seed) >> 16)` as an unsigned 32-bit number, and `REVERSE` = its lowest bit is 0. (0x243F6A8885A308D3 is 2611923443488327891, the digits of π in hex; that's my observation, the bytecode just shows the number.)
- **Value-based class:** the docs warn not to rely on identity (`==`) or synchronise on these objects; a later release may share or merge instances.

## 3. The program: the real classes, then my copy checked against them
> **In one line:** part A prints the classes, B the rules, C the tables inside, D my copy against the real classes on 2,000 random calls.
>
> **Picture:** open the cinema, check the rules on the door, look at the seating plan, then compare your own plan with the real one.

```java
import java.lang.reflect.*;
import java.util.*;
import java.util.stream.*;

public class ImmLab {                                                           // Backend Day 95: how List.of, Set.of and Map.of work inside (java.util.ImmutableCollections, JDK 21)
    static String BUG = "";                                                     // planted bugs in my copy: each name turns one rule off
    static boolean bug(String n) { return BUG.equals(n); }
    static final String TABLE1 = "the set table has n slots, not 2n", MODNEG = "the slot is hashCode % length, not floorMod",
        NOWRAP = "probing doesn't wrap from the last slot to 0", NODUP = "a duplicate element is silently dropped",
        FIRSTIDX = "iteration returns the start slot first instead of moving first", DIRECTION = "REVERSE walks the other way",
        SALTMOD = "the start slot is SALT % length, not (SALT x length) >>> 32", MAPHALF = "the map table has 2n slots (n pairs), not 4n",
        MAPODD = "the map slot isn't doubled (keys can land in value slots)", MAPSTART = "map iteration starts at the pair number, not 2 x it",
        SET12 = "a 2-element set iterates in the other order", NULLVAL = "a null map value is accepted";
    static final String[] MUTANTS = {TABLE1, MODNEG, NOWRAP, NODUP, FIRSTIDX, DIRECTION, SALTMOD, MAPHALF, MAPODD, MAPSTART, SET12, NULLVAL};

    static Object field(Object o, Class<?> c, String name) {
        try { Field f = c.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
    static final Class<?> IC = cls("java.util.ImmutableCollections");
    static Class<?> cls(String n) { try { return Class.forName(n); } catch (ClassNotFoundException e) { throw new RuntimeException(e); } }
    static final long SALT = (long) field(null, IC, "SALT32L"); static final boolean REVERSE = (boolean) field(null, IC, "REVERSE");
    static String name(Object o) { return o.getClass().getName().replace("java.util.", ""); }
    static String ex(RuntimeException e) { return e.getClass().getSimpleName() + (e instanceof IllegalArgumentException ? " " + e.getMessage() : ""); }
    static String tryIt(Runnable r) { try { r.run(); return "ok"; } catch (RuntimeException e) { return e.getClass().getSimpleName().replace("Exception", "") + (e.getMessage() == null ? "" : ": " + e.getMessage()); } }

    /** my copy of SetN / Set12: an open-addressing table of 2n slots with linear probing, iterated from a salted start */
    static final class MySet {
        final Object[] table; final Object e0, e1; final int size;              // Set12 keeps up to two elements in fields; SetN uses the table
        MySet(Object... es) {
            size = es.length;
            if (es.length <= 2) {
                for (Object e : es) Objects.requireNonNull(e);                  // Set12 checks both first, then compares them
                table = null; e0 = es.length > 0 ? es[0] : null; e1 = es.length > 1 ? es[1] : null;
                if (es.length == 2 && es[0].equals(es[1]) && !bug(NODUP)) throw new IllegalArgumentException("duplicate element: " + es[0]);
                return;
            }
            e0 = e1 = null; table = new Object[bug(TABLE1) ? es.length : 2 * es.length];
            for (Object e : es) {                                               // SetN checks each element in turn: a duplicate before a null throws IAE
                int i = probe(Objects.requireNonNull(e));
                if (i >= 0) { if (bug(NODUP)) continue; throw new IllegalArgumentException("duplicate element: " + e); }
                table[-(i + 1)] = e;
            }
        }
        int probe(Object o) {                                                   // the slot holding o (>= 0), or -(empty slot + 1)
            int i = bug(MODNEG) ? o.hashCode() % table.length : Math.floorMod(o.hashCode(), table.length);
            for (int step = 0; step < table.length; step++) {
                if (table[i] == null) return -i - 1;
                if (o.equals(table[i])) return i;
                if (++i == table.length && !bug(NOWRAP)) i = 0;
            }
            throw new IllegalStateException("table full");
        }
        boolean contains(Object o) {
            Objects.requireNonNull(o);
            if (table == null) return o.equals(e0) || o.equals(e1);
            return probe(o) >= 0;
        }
        List<Object> order() { return order(SALT, REVERSE); }
        List<Object> order(long salt, boolean reverse) {
            List<Object> out = new ArrayList<>();
            if (table == null) {
                if (size == 1) out.add(e0);
                if (size == 2) { boolean rev = bug(SET12) != reverse; if (rev) { out.add(e1); out.add(e0); } else { out.add(e0); out.add(e1); } }
                if (size == 2 && e0.equals(e1)) out.remove(1);                  // only reachable under the NODUP bug
                return out;
            }
            int len = table.length, idx = bug(SALTMOD) ? (int) (salt % len) : (int) ((salt * len) >>> 32);
            boolean up = bug(DIRECTION) ? !reverse : reverse; int left = 0; for (Object e : table) if (e != null) left++;
            boolean first = true;
            while (left > 0) {
                if (!(bug(FIRSTIDX) && first)) { if (up) { if (++idx >= len) idx = 0; } else { if (--idx < 0) idx = len - 1; } }
                first = false;
                if (table[idx] != null) { out.add(table[idx]); left--; }
            }
            return out;
        }
    }
    /** my copy of MapN: keys at even slots, values right after them, in a table of 4n slots (2n pairs) */
    static final class MyMap {
        final Object[] table;
        MyMap(Object... kv) {
            table = new Object[bug(MAPHALF) ? kv.length : 2 * kv.length];
            for (int i = 0; i < kv.length; i += 2) {
                Object k = Objects.requireNonNull(kv[i]), v = bug(NULLVAL) ? kv[i + 1] : Objects.requireNonNull(kv[i + 1]);
                int s = probe(k);
                if (s >= 0) throw new IllegalArgumentException("duplicate key: " + k);
                s = -(s + 1); table[s] = k; table[s + 1] = v;
            }
        }
        int probe(Object k) {
            int pairs = table.length >> 1, i = bug(MAPODD) ? Math.floorMod(k.hashCode(), pairs) : Math.floorMod(k.hashCode(), pairs) << 1;
            for (int step = 0; step < table.length; step++) {
                if (table[i] == null) return -i - 1;
                if (k.equals(table[i])) return i;
                i += 2; if (i >= table.length) i = 0;
            }
            throw new IllegalStateException("table full");
        }
        Object get(Object k) { int s = probe(Objects.requireNonNull(k)); return s >= 0 ? table[s + 1] : null; }
        List<Object> order() { return order(SALT, REVERSE); }
        List<Object> order(long salt, boolean reverse) {
            List<Object> out = new ArrayList<>(); int len = table.length, pairs = len >> 1;
            int idx = bug(MAPSTART) ? (int) ((salt * pairs) >>> 32) : (int) ((salt * pairs) >>> 32) << 1, left = 0;
            for (int i = 0; i < len; i += 2) if (table[i] != null) left++;
            while (left > 0) {
                if (reverse) { idx += 2; if (idx >= len) idx = 0; } else { idx -= 2; if (idx < 0) idx = len - 2; }
                if (idx >= 0 && idx < len && table[idx] != null) { out.add(table[idx] + "=" + table[idx + 1]); left--; }
            }
            return out;
        }
    }

    static Object pick(Random r) {                                              // keys chosen so that collisions, negative hashes and equal hashes come up
        switch (r.nextInt(6)) {
            case 0: return r.nextInt(21);
            case 1: return 8 * r.nextInt(12) - 40;
            case 2: return r.nextBoolean() ? Integer.MIN_VALUE + r.nextInt(3) : -1 - r.nextInt(5);
            case 3: return r.nextInt();
            case 4: { String[] s = {"Aa", "BB", "AaAa", "AaBB", "BBAa", "BBBB", "C#", "Bb"}; return s[r.nextInt(s.length)]; }   // "Aa" and "BB" share hashCode 2112
            default: { char[] c = new char[1 + r.nextInt(3)]; for (int i = 0; i < c.length; i++) c[i] = (char) ('a' + r.nextInt(6)); return new String(c); }
        }
    }
    static final long[] SALTS = {0x12345678L, 0x9ABCDEF0L, 0xFEDCBA98L, 0x0BADCAFEL};
    static int layoutDiffs(String m) {                                          // run() with the bug, but blind to iteration order (which depends on this JVM's salt)
        BUG = m; noOrder = true; int f = 0; for (int sd = 1; sd <= 2_000; sd++) if (run(sd) != null) f++; noOrder = false; BUG = ""; return f;
    }
    static int orderDiffs(String m) {                                           // the same inputs: my copy with the bug against my copy without it, under fixed salts
        int f = 0;
        for (int sd = 1; sd <= 2_000; sd++) {
            Object[] in = input(sd); boolean set = (boolean) in[0]; Object[] es = (Object[]) in[1]; Object c;
            BUG = ""; try { c = set ? new MySet(es) : new MyMap(es); } catch (RuntimeException e) { continue; }
            boolean differs = false;
            for (long salt : SALTS) for (boolean rev : new boolean[]{false, true}) {
                BUG = ""; List<Object> good = set ? ((MySet) c).order(salt, rev) : ((MyMap) c).order(salt, rev); List<Object> bad;
                BUG = m; try { bad = set ? ((MySet) c).order(salt, rev) : ((MyMap) c).order(salt, rev); } catch (RuntimeException e) { bad = null; }
                if (!good.equals(bad)) differs = true;
            }
            BUG = ""; if (differs) f++;
        }
        return f;
    }
    static boolean noOrder;
    /** the random input of call number seed: {true, elements} for Set.of, {false, k1, v1, k2, v2 ...} for MapN */
    static Object[] input(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L + 95);
        if (r.nextBoolean()) {
            int n = r.nextInt(13); Object[] es = new Object[n];
            for (int i = 0; i < n; i++) es[i] = r.nextInt(15) == 0 && i > 0 ? es[r.nextInt(i)] : pick(r);   // sometimes a duplicate
            if (n > 0 && r.nextInt(25) == 0) es[r.nextInt(n)] = null;
            return new Object[]{true, es, r};
        }
        int n = 2 + r.nextInt(7); Object[] kv = new Object[2 * n];
        for (int i = 0; i < n; i++) { kv[2 * i] = r.nextInt(15) == 0 && i > 0 ? kv[2 * r.nextInt(i)] : pick(r); kv[2 * i + 1] = r.nextInt(40) == 0 ? null : "v" + i; }
        return new Object[]{false, kv, r};
    }
    /** one random comparison of my copy against the real class; returns null if they agree */
    static String run(long seed) {
        Object[] in = input(seed); Random r = (Random) in[2];                   // the same generator goes on to pick the lookup probes
        try {
            if ((boolean) in[0]) {
                Object[] es = (Object[]) in[1]; int n = es.length;
                String re, me; Set<Object> real = null; MySet mine = null;
                try { real = Set.of(es); re = "ok"; } catch (RuntimeException e) { re = ex(e); }
                try { mine = new MySet(es); me = "ok"; } catch (IllegalStateException e) { me = "full"; } catch (RuntimeException e) { me = ex(e); }
                if (!re.equals(me)) return "Set.of" + Arrays.toString(es) + ": " + re + " vs " + me;
                if (real == null) return null;
                if (n >= 3 && !Arrays.equals((Object[]) field(real, real.getClass(), "elements"), mine.table)) return "table " + Arrays.toString((Object[]) field(real, real.getClass(), "elements")) + " vs " + Arrays.toString(mine.table);
                if (!noOrder && !new ArrayList<>(real).equals(mine.order())) return "order " + real + " vs " + mine.order();
                for (int k = 0; k < 10; k++) { Object q = pick(r); if (real.contains(q) != mine.contains(q)) return "contains " + q; }
            } else {
                Object[] kv = (Object[]) in[1];
                String re, me; Map<Object, Object> real = null; MyMap mine = null;
                try { real = mapN(kv); re = "ok"; } catch (RuntimeException e) { re = ex(e); }
                try { mine = new MyMap(kv); me = "ok"; } catch (IllegalStateException e) { me = "full"; } catch (RuntimeException e) { me = ex(e); }
                if (!re.equals(me)) return "Map.of" + Arrays.toString(kv) + ": " + re + " vs " + me;
                if (real == null) return null;
                if (!Arrays.equals((Object[]) field(real, real.getClass(), "table"), mine.table)) return "map table differs";
                List<Object> ro = new ArrayList<>(); for (Map.Entry<Object, Object> e : real.entrySet()) ro.add(e.getKey() + "=" + e.getValue());
                if (!noOrder && !ro.equals(mine.order())) return "map order " + ro + " vs " + mine.order();
                for (int k = 0; k < 10; k++) { Object q = pick(r); if (!Objects.equals(real.get(q), mine.get(q))) return "get " + q; }
            }
        } catch (RuntimeException e) { return "threw " + e; }
        return null;
    }
    @SuppressWarnings("unchecked")
    static Map<Object, Object> mapN(Object[] kv) {                             // MapN's own constructor, as Map.of(k1, v1, k2, v2, ...) calls it for 2 or more pairs
        try { Constructor<?> c = cls("java.util.ImmutableCollections$MapN").getDeclaredConstructor(Object[].class); c.setAccessible(true); return (Map<Object, Object>) c.newInstance((Object) kv); }
        catch (InvocationTargetException e) { throw (RuntimeException) e.getCause(); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
    public static void main(String[] args) {
        System.out.println("A. which class each factory returns:");
        Object[][] made = {{"List.of()", List.of()}, {"List.of(1)", List.of(1)}, {"List.of(1, 2)", List.of(1, 2)}, {"List.of(1, 2, 3)", List.of(1, 2, 3)},
            {"Set.of()", Set.of()}, {"Set.of(1)", Set.of(1)}, {"Set.of(1, 2)", Set.of(1, 2)}, {"Set.of(1, 2, 3)", Set.of(1, 2, 3)},
            {"Map.of()", Map.of()}, {"Map.of(1, a)", Map.of(1, "a")}, {"Map.of(1, a, 2, b)", Map.of(1, "a", 2, "b")},
            {"Stream.of(1, 2, 3).toList()", Stream.of(1, 2, 3).toList()}, {"collect(toUnmodifiableList())", Stream.of(1, 2, 3).collect(Collectors.toUnmodifiableList())},
            {"Arrays.asList(1, 2, 3)", Arrays.asList(1, 2, 3)}, {"Collections.unmodifiableList(list)", Collections.unmodifiableList(new ArrayList<>(List.of(1)))}};
        for (Object[] m : made) System.out.printf("  %-36s %s%n", m[0], name(m[1]));
        List<Integer> l3 = List.of(1, 2, 3);
        System.out.println("  List.of() == List.of(): " + (List.of() == List.of()) + "; Set.of() == Set.of(): " + (Set.of() == Set.of()) + "; List.copyOf(l3) == l3: " + (List.copyOf(l3) == l3)
            + "; List.copyOf(arrayList) is a new " + name(List.copyOf(new ArrayList<>(l3))));
        Object[] els = (Object[]) field(List.of(1, 2, 3), cls("java.util.ImmutableCollections$ListN"), "elements"); Integer[] src = {1, 2, 3}; List<Integer> fromArr = List.of(src); src[0] = 99;
        System.out.println("  ListN keeps a private Object[" + els.length + "]; List.of(array) copies it: after array[0] = 99 the list is " + fromArr);

        System.out.println("B. what each kind of list allows (ArrayList for comparison):");
        System.out.printf("  %-24s %-6s %-6s %-6s %-14s %-16s %s%n", "", "add", "set", "clear", "contains(null)", "holds null", "sees later changes to its source");
        for (String k : new String[]{"List.of", "Stream.toList", "toUnmodifiableList", "Arrays.asList", "unmodifiableList", "ArrayList"}) {
            List<Integer> base = new ArrayList<>(List.of(1, 2, 3)); Integer[] arr = {1, 2, 3}; List<Integer> l = make(k, base, arr);
            String add = tryIt(() -> l.add(4)), set = tryIt(() -> l.set(0, 7)), clr = tryIt(() -> make(k, new ArrayList<>(List.of(1)), new Integer[]{1}).clear());
            String cn = tryIt(() -> l.contains(null)), hn = tryIt(() -> make(k, new ArrayList<>(Arrays.asList(1, null)), new Integer[]{1, null}));
            base.set(1, 42); arr[1] = 42; boolean sees = make(k, base, arr) != l && l.get(1) == 42;
            System.out.printf("  %-24s %-6s %-6s %-6s %-14s %-16s %s%n", k, add.split(":")[0], set.split(":")[0], clr.split(":")[0], cn.split(":")[0], hn.split(":")[0], sees);
        }
        System.out.println("  Set.of(1, 1): " + tryIt(() -> Set.of(1, 1)) + " | Set.of(1, 2, 1): " + tryIt(() -> Set.of(1, 2, 1)) + " | Map.of(1, a, 1, b): " + tryIt(() -> Map.of(1, "a", 1, "b")));
        System.out.println("  Set.copyOf(List.of(1, 1, 2)) has size " + Set.copyOf(List.of(1, 1, 2)).size() + " | Set.of(1, 2).contains(null): " + tryIt(() -> Set.of(1, 2).contains(null))
            + " | Map.of(1, null): " + tryIt(() -> Map.of(1, null)) + " | List.of(1).hashCode() == new ArrayList<>(List.of(1)).hashCode(): " + (List.of(1).hashCode() == new ArrayList<>(List.of(1)).hashCode()));

        System.out.println("C. inside Set.of(\"a\", \"b\", \"c\", \"d\", \"e\") and Map.of(\"Aa\", 1, \"BB\", 2, \"C#\", 3):");
        Set<String> s5 = Set.of("a", "b", "c", "d", "e"); Object[] t = (Object[]) field(s5, s5.getClass(), "elements");
        System.out.println("  " + name(s5) + ".elements (2 x 5 = " + t.length + " slots): " + Arrays.toString(t) + "  (\"a\".hashCode() = 97, 97 mod 10 = 7)");
        Map<String, Integer> m3 = Map.of("Aa", 1, "BB", 2, "C#", 3); Object[] mt = (Object[]) field(m3, m3.getClass(), "table");
        System.out.println("  " + name(m3) + ".table (4 x 3 = " + mt.length + " slots, key then value): " + Arrays.toString(mt) + "  (all three hash to 2112; 2112 mod 6 pairs = 0)");
        System.out.println("  my copy builds the same tables: " + Arrays.equals(t, new MySet("a", "b", "c", "d", "e").table) + ", " + Arrays.equals(mt, new MyMap("Aa", 1, "BB", 2, "C#", 3).table));
        Random pr = new Random(95); Integer[] big = new Integer[1000]; Set<Integer> uniq = new LinkedHashSet<>(); while (uniq.size() < 1000) uniq.add(pr.nextInt()); uniq.toArray(big);
        MySet ms = new MySet((Object[]) big); long hit = 0, miss = 0; int misses = 0;
        for (Integer x : big) hit += probes(ms.table, x);
        for (int i = 0; i < 1000; i++) { int q = pr.nextInt(); if (!uniq.contains(q)) { miss += probes(ms.table, q); misses++; } }
        System.out.printf("  1,000 random ints in 2,000 slots: %.3f slots looked at per hit, %.3f per miss (%d misses)%n", hit / 1000.0, (double) miss / misses, misses);

        System.out.println("D. my copy against the real classes, 2,000 random Set.of / MapN calls (layout, iteration order with this JVM's salt, lookups, exceptions):");
        int fails = 0; for (int sd = 1; sd <= 2_000; sd++) if (run(sd) != null) fails++;
        System.out.println("  real design: " + fails + " of 2,000 differ");
        System.out.println("  planted bugs: calls where the bug differs from the real class in this JVM are salt-dependent, so each bug is reported as");
        System.out.println("  (layout) calls whose exceptions, table or lookups differ from the real class, and (order) of the same 2,000 inputs, how many");
        System.out.println("  iterate differently from my correct copy under 4 fixed salts x both directions:");
        int killed = 0;
        for (String m : MUTANTS) { int f = layoutDiffs(m), o = orderDiffs(m); if (f > 0 || o > 0) killed++;
            System.out.printf("  %-66s layout %,5d | order %,5d%n", m, f, o); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " planted bugs caught");
    }
    static int probes(Object[] table, Object o) { int i = Math.floorMod(o.hashCode(), table.length), n = 1; while (table[i] != null && !table[i].equals(o)) { n++; if (++i == table.length) i = 0; } return n; }
    static List<Integer> make(String k, List<Integer> base, Integer[] arr) {
        switch (k) {
            case "List.of": return List.of(arr);
            case "Stream.toList": return Arrays.stream(arr).toList();
            case "toUnmodifiableList": return Arrays.stream(arr).collect(Collectors.toUnmodifiableList());
            case "Arrays.asList": return Arrays.asList(arr);
            case "unmodifiableList": return Collections.unmodifiableList(base);
            default: return base;
        }
    }
}
```

Real output (JDK 21):

```text
A. which class each factory returns:
  List.of()                            ImmutableCollections$ListN
  List.of(1)                           ImmutableCollections$List12
  List.of(1, 2)                        ImmutableCollections$List12
  List.of(1, 2, 3)                     ImmutableCollections$ListN
  Set.of()                             ImmutableCollections$SetN
  Set.of(1)                            ImmutableCollections$Set12
  Set.of(1, 2)                         ImmutableCollections$Set12
  Set.of(1, 2, 3)                      ImmutableCollections$SetN
  Map.of()                             ImmutableCollections$MapN
  Map.of(1, a)                         ImmutableCollections$Map1
  Map.of(1, a, 2, b)                   ImmutableCollections$MapN
  Stream.of(1, 2, 3).toList()          ImmutableCollections$ListN
  collect(toUnmodifiableList())        ImmutableCollections$ListN
  Arrays.asList(1, 2, 3)               Arrays$ArrayList
  Collections.unmodifiableList(list)   Collections$UnmodifiableRandomAccessList
  List.of() == List.of(): true; Set.of() == Set.of(): true; List.copyOf(l3) == l3: true; List.copyOf(arrayList) is a new ImmutableCollections$ListN
  ListN keeps a private Object[3]; List.of(array) copies it: after array[0] = 99 the list is [1, 2, 3]
B. what each kind of list allows (ArrayList for comparison):
                           add    set    clear  contains(null) holds null       sees later changes to its source
  List.of                  UnsupportedOperation UnsupportedOperation UnsupportedOperation NullPointer    NullPointer      false
  Stream.toList            UnsupportedOperation UnsupportedOperation UnsupportedOperation ok             ok               false
  toUnmodifiableList       UnsupportedOperation UnsupportedOperation UnsupportedOperation NullPointer    NullPointer      false
  Arrays.asList            UnsupportedOperation ok     UnsupportedOperation ok             ok               true
  unmodifiableList         UnsupportedOperation UnsupportedOperation UnsupportedOperation ok             ok               true
  ArrayList                ok     ok     ok     ok             ok               false
  Set.of(1, 1): IllegalArgument: duplicate element: 1 | Set.of(1, 2, 1): IllegalArgument: duplicate element: 1 | Map.of(1, a, 1, b): IllegalArgument: duplicate key: 1
  Set.copyOf(List.of(1, 1, 2)) has size 2 | Set.of(1, 2).contains(null): NullPointer: Cannot invoke "Object.equals(Object)" because "o" is null | Map.of(1, null): NullPointer | List.of(1).hashCode() == new ArrayList<>(List.of(1)).hashCode(): true
C. inside Set.of("a", "b", "c", "d", "e") and Map.of("Aa", 1, "BB", 2, "C#", 3):
  ImmutableCollections$SetN.elements (2 x 5 = 10 slots): [d, e, null, null, null, null, null, a, b, c]  ("a".hashCode() = 97, 97 mod 10 = 7)
  ImmutableCollections$MapN.table (4 x 3 = 12 slots, key then value): [Aa, 1, BB, 2, C#, 3, null, null, null, null, null, null]  (all three hash to 2112; 2112 mod 6 pairs = 0)
  my copy builds the same tables: true, true
  1,000 random ints in 2,000 slots: 1.529 slots looked at per hit, 2.510 per miss (1000 misses)
D. my copy against the real classes, 2,000 random Set.of / MapN calls (layout, iteration order with this JVM's salt, lookups, exceptions):
  real design: 0 of 2,000 differ
  planted bugs: calls where the bug differs from the real class in this JVM are salt-dependent, so each bug is reported as
  (layout) calls whose exceptions, table or lookups differ from the real class, and (order) of the same 2,000 inputs, how many
  iterate differently from my correct copy under 4 fixed salts x both directions:
  the set table has n slots, not 2n                                  layout   355 | order     0
  the slot is hashCode % length, not floorMod                        layout   624 | order     0
  probing doesn't wrap from the last slot to 0                       layout   120 | order     0
  a duplicate element is silently dropped                            layout   364 | order     0
  iteration returns the start slot first instead of moving first     layout     0 | order   343
  REVERSE walks the other way                                        layout     0 | order   355
  the start slot is SALT % length, not (SALT x length) >>> 32        layout     0 | order   355
  the map table has 2n slots (n pairs), not 4n                       layout   646 | order     0
  the map slot isn't doubled (keys can land in value slots)          layout   628 | order     0
  map iteration starts at the pair number, not 2 x it                layout     0 | order   646
  a 2-element set iterates in the other order                        layout     0 | order    72
  a null map value is accepted                                       layout   100 | order     0
  12/12 planted bugs caught
```

**Reading the output:**
- **A:** the empty list and set are shared instances (`==` is true). `List.copyOf` of an immutable list returns the same object; of an `ArrayList`, a new `ListN`. `List.of(array)` copied the array: changing `array[0]` later didn't change the list.
- **B:**
  - `List.of` and `toUnmodifiableList` refuse nulls even in `contains(null)`; `Stream.toList()` holds nulls (its `ListN` has `allowNulls` true).
  - `Arrays.asList` is a fixed-size **view** of the array: `set` works and writes through, `add` and `clear` throw, and later array changes show.
  - `unmodifiableList` refuses every change itself, but shows later changes to its `ArrayList`.
  - `clear()` throws even on an empty immutable list.
- **C:** `"a"` hashes to 97, slot 97 mod 10 = 7, so a, b, c fill slots 7–9 and d, e wrap to 0–1. `"Aa"`, `"BB"` and `"C#"` all hash to 2112, 2112 mod 6 pairs = pair 0, so they fill pairs 0, 1, 2 in order. A hit looked at 1.529 slots on average and a miss 2.510, close to the textbook ½(1 + 1/(1 − α)) = 1.5 and ½(1 + 1/(1 − α)²) = 2.5 at load α = 0.5 (Knuth's estimates for linear probing, as I know them).
- **D:** 0 of 2,000 differ. The order bugs show 0 under "layout" (they build the right table) and hundreds under "order"; the table bugs the other way round. "A 2-element set iterates in the other order" is caught only by the 72 inputs that are 2-element sets.

**The iteration rule, from the bytecode:** `idx = (int)((SALT32L × slots) >>> 32)`, a number in 0 … slots − 1; each `next()` first moves (up and wrapping to 0 if `REVERSE`, else down and wrapping to the end), then returns the element there, skipping empty slots. `MapN` does the same over pairs (`× pairs`, then `<< 1`, steps of 2). `Set12` returns `e1, e0` if `REVERSE`, else `e0, e1`.

## 4. Lookups and builds, timed
> **In one line:** `Set.of` lookups are within a few ns of `HashSet`; `List.of(...).contains` is a linear scan; `Set.copyOf` costs more than a `HashSet` because it builds one first.
>
> **Picture:** finding a guest by seat number against walking the row.

```java
import java.util.*;
public class ImmTimed {                                                         // Backend Day 95: Set.of order across JVMs, and lookup and build costs against HashSet and List.of
    public static void main(String[] a) throws Exception {
        if (a.length > 0) { System.out.println(Set.of("a", "b", "c", "d", "e", "f", "g", "h")); return; }   // child mode: print one order and exit
        Set<String> orders = new TreeSet<>(); String java = ProcessHandle.current().info().command().orElse("java");
        for (int i = 0; i < 8; i++) {
            Process p = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "ImmTimed", "child").redirectErrorStream(true).start();
            orders.add(new String(p.getInputStream().readAllBytes()).trim()); p.waitFor();
        }
        System.out.println("Set.of(\"a\" .. \"h\") printed by 8 fresh JVMs: " + orders.size() + " different orders, e.g. " + String.join("  ", new ArrayList<>(orders).subList(0, Math.min(3, orders.size()))));
        System.out.println("lookups (ns per contains, half hits, half misses; best of 5 rounds of 2,000,000):");
        Random r = new Random(95); long sink = 0;
        for (int n : new int[]{4, 16, 256, 4096}) {
            Integer[] es = new Integer[n]; Set<Integer> u = new LinkedHashSet<>(); while (u.size() < n) u.add(r.nextInt(1 << 20)); u.toArray(es);
            Set<Integer> imm = Set.of(es); Set<Integer> hs = new HashSet<>(u); List<Integer> lst = List.of(es);
            Integer[] q = new Integer[1024]; for (int i = 0; i < q.length; i++) q[i] = i % 2 == 0 ? es[r.nextInt(n)] : Integer.valueOf((1 << 20) + r.nextInt(1000));
            double[] best = {1e18, 1e18, 1e18};
            for (int round = 0; round < 5; round++) {
                for (int k = 0; k < 3; k++) {
                    Collection<Integer> c = k == 0 ? imm : k == 1 ? hs : lst; int reps = k == 2 && n >= 256 ? 200_000 : 2_000_000;
                    long t0 = System.nanoTime(); for (int i = 0; i < reps; i++) if (c.contains(q[i & 1023])) sink++; long t1 = System.nanoTime();
                    best[k] = Math.min(best[k], (t1 - t0) / (double) reps);
                }
            }
            System.out.printf("  n = %,5d: Set.of %6.2f | HashSet %6.2f | List.of (linear scan) %8.2f%n", n, best[0], best[1], best[2]);
        }
        Integer[] es = new Integer[1000]; for (int i = 0; i < es.length; i++) es[i] = i * 7919; List<Integer> src = Arrays.asList(es); double b1 = 1e18, b2 = 1e18;
        for (int round = 0; round < 5; round++) {
            long t0 = System.nanoTime(); for (int i = 0; i < 2000; i++) sink += Set.copyOf(src).size(); long t1 = System.nanoTime();
            for (int i = 0; i < 2000; i++) sink += new HashSet<>(src).size(); long t2 = System.nanoTime();
            b1 = Math.min(b1, (t1 - t0) / 2000.0 / 1000); b2 = Math.min(b2, (t2 - t1) / 2000.0 / 1000);
        }
        System.out.printf("build from 1,000 elements (us): Set.copyOf %.2f | new HashSet<>(list) %.2f   (sink %d)%n", b1, b2, sink % 7);
    }
}
```

Real output (JDK 21):

```text
Set.of("a" .. "h") printed by 8 fresh JVMs: 6 different orders, e.g. [a, b, c, d, e, f, g, h]  [a, h, g, f, e, d, c, b]  [c, d, e, f, g, h, a, b]
lookups (ns per contains, half hits, half misses; best of 5 rounds of 2,000,000):
  n =     4: Set.of   5.45 | HashSet   6.96 | List.of (linear scan)    12.10
  n =    16: Set.of   6.58 | HashSet   6.43 | List.of (linear scan)    32.06
  n =   256: Set.of   5.49 | HashSet   6.01 | List.of (linear scan)   414.20
  n = 4,096: Set.of   6.83 | HashSet   6.47 | List.of (linear scan)  6598.59
build from 1,000 elements (us): Set.copyOf 20.00 | new HashSet<>(list) 12.94   (sink 1)
```

| `contains`, ns (best of 5; 7 runs) | `Set.of` | `HashSet` | `List.of` (scan) |
|---|---|---|---|
| 4 elements | 4.98–5.94 | 4.80–6.96 | 5.35–12.10 |
| 16 elements | 6.50–8.94 | 4.47–6.43 | 10.81–32.06 |
| 256 elements | 5.19–7.30 | 3.99–6.01 | 148.41–414.20 |
| 4,096 elements | 6.83–8.15 | 5.26–6.47 | 2372.06–6598.59 |

- **Order across JVMs:** 2–6 distinct orders among 8 child JVMs per run; with only a few possible starts and 2 directions, repeats are expected. a–h hash to 97–104, consecutive slots in a 16-slot table, so every order is a rotation, forwards or backwards.
- **Lookups:** both sets are O(1) on average. `HashSet` was a little faster at 16+ elements in 6 of the 7 runs (not in the pasted one); my reading, not measured further: its `HashMap` spreads the hash (`h ^ h >>> 16`) and compares cached hashes before calling `equals`, while `SetN` calls `equals` on every slot it probes. Either way the difference is a few ns.
- **The pasted run's list scans were about 2.5 times slower than the other six** (6,598.59 ns at 4,096 against 2,372.06–2,659.49), most likely another program sharing the CPUs; the table keeps the full range.
- **`List.of(...).contains`** is O(n): about 2372.06–6598.59 ns at 4,096 elements. Fine for 3 elements, wrong for a lookup table.
- **`Set.copyOf` (19.77–23.04 us) vs `new HashSet<>(list)` (11.53–12.94 us) for 1,000 elements:** `Set.copyOf` is `Set.of(new HashSet<>(coll).toArray())` (from its bytecode), so it pays for a `HashSet`, an array and the probe table. It's free only when its argument is already an immutable set.

## 5. Patterns in production practice
> **In one line:** use the factories for constants and defensive copies, never depend on their order, and convert at the boundary where nulls or changes are allowed.
>
> **Picture:** the cinema's house rules.

- **Constants:** `static final Set<String> ALLOWED = Set.of("GET", "POST")` instead of building a `HashSet` in a static block.
- **Defensive copies in constructors and records:** `this.items = List.copyOf(items)`. It rejects nulls early, and it's free when the caller already passed an immutable list.
- **Return types:** returning `List.copyOf(internal)` (or `Collections.unmodifiableList(internal)` if callers should see live changes) stops callers from mutating your state.
- **Never depend on `Set.of`/`Map.of` order:** in tests, compare sets with sets, or sort; in JSON or logs that must be stable, use a `TreeMap`/`LinkedHashMap` or sort first. A test that passes on your machine can fail in CI because the salt differs.
- **Nulls at boundaries:** data from JSON, JDBC or users can contain nulls; `Stream.toList()` keeps them, `List.copyOf` throws. Decide which you want.
- **Frameworks:** Jackson and JPA usually need mutable collections for deserialization and entity fields; keep immutables for DTOs you build yourself, as I know the usual advice.

## 6. Java built-ins used today, explained
> **In one line:** the pieces the programs use and what they do inside.
>
> **Picture:** the tools on the bench.

- **`Set.of(E... es)`:** length 0 → the shared empty `SetN`; 1 or 2 → `Set12` (null checks, then a duplicate check); 3+ → `new SetN(es)`: a table of 2n slots, and for each element in order `probe` it (its `hashCode()` throws for null), throw if found, else store it in the empty slot. A simple equivalent of `probe`, O(1) on average and O(n) at worst (every element in one cluster), O(1) extra space:

  ```java
  static int probe(Object[] table, Object o) {             // slot of o, or -(free slot + 1)
      int i = Math.floorMod(o.hashCode(), table.length);   // a slot in 0..length-1 even for negative hashes
      while (true) {
          if (table[i] == null) return -i - 1;             // an empty slot: o isn't here
          if (o.equals(table[i])) return i;                // found
          if (++i == table.length) i = 0;                  // next slot, wrapping
      }                                                    // ends because at most half the slots are full
  }
  ```

- **`Map.of(k1, v1, …)`:** 1 pair → `Map1`; more → `MapN`: table of 4n slots; for each pair, `requireNonNull` the key and the value, probe from `floorMod(hash, pairs) << 1` in steps of 2; throw "duplicate key" if found. `get` is the same probe, returning `table[slot + 1]`.
- **`List.of(E... es)`:** 1–2 → `List12`; otherwise a `ListN` over a copy of the array with every element null-checked. `get(i)` is an array read. `indexOf(null)` throws.
- **`List.copyOf(c)` / `Set.copyOf(c)` / `Map.copyOf(m)`:** return `c` itself if it's already an immutable collection of that kind (for lists: a `List12`, or a `ListN` that doesn't allow nulls, so a `Stream.toList()` result is copied and its nulls throw); otherwise an empty input gives the shared empty instance and anything else is copied through `toArray()` (sets through a `HashSet` first, dropping duplicates). Read from the bytecode of `listCopy` and `Set.copyOf`.
- **`Stream.toList()`:** a `ListN` that allows nulls. **`Collectors.toUnmodifiableList()`:** collects into an `ArrayList`, then hands its `toArray()` to `listFromTrustedArray`, which wraps it as a `ListN` without another copy and rejects nulls (part B: `NullPointer`).
- **`Arrays.asList(array)`:** `Arrays$ArrayList`, a fixed-size view over your array; O(1) to make, `set` writes through.
- **`Collections.unmodifiableList(list)`:** a wrapper whose mutators throw and whose reads delegate to `list`; O(1) to make.
- **`hashCode()` and `equals()`:** an immutable list equals any `List` with the same elements in order, and its `hashCode` follows the `List` contract, so `List.of(1)` and `new ArrayList<>(List.of(1))` are equal with equal hash codes. Sets compare as sets.
- **`Math.floorMod(h, n)`:** `((h % n) + n) % n` in effect; one or two instructions.
- **Reflection (`Field.setAccessible`, `Constructor.newInstance`):** reads private JDK fields; needs `--add-opens java.base/java.util=ALL-UNNAMED` since JDK 16 strongly encapsulates the JDK. For labs only.

## 7. Common mistakes
> **In one line:** nulls, mutation, order, identity, and the wrong kind of copy.
>
> **Picture:** the guests who try to bring a ghost, rearrange the seats, or expect the usher to start at seat 1.

- Passing data with nulls to `List.of`/`List.copyOf` and getting a `NullPointerException` far from where the null came from.
- Calling `add` on a list returned by a method that used `List.of` (`UnsupportedOperationException`).
- Testing `assertEquals("[a, b, c]", set.toString())`: passes in some JVMs, fails in others.
- `Set.of(a, b)` with `a.equals(b)` at run time (two config values that happen to be equal): `IllegalArgumentException`. Use `Set.copyOf(List.of(a, b))` or a `HashSet` if duplicates are legal.
- Thinking `Collections.unmodifiableList(list)` freezes the data: the original list can still change underneath.
- Using `Arrays.asList(int[])`: a list of one `int[]`, not of ints.
- Relying on `==` or synchronising on these value-based objects.
- `list.contains(x)` on a big `List.of` in a loop: O(n) per call.

## 8. Every-corner checklist
> **In one line:** what to say before you use or explain the factories.
>
> **Picture:** the usher's clipboard.

- [ ] Which class for which size; shared empty instances; `copyOf` short-cuts.
- [ ] No nulls (elements, keys, values, `contains(null)`); `Stream.toList()` is the exception.
- [ ] Duplicates throw in `Set.of`/`Map.of` (and `Collectors.toMap` without a merge function throws `IllegalStateException` too); `Set.copyOf` removes them.
- [ ] `SetN`: 2n slots, `floorMod`, linear probing with wrap; `MapN`: pairs, steps of 2.
- [ ] Iteration: salted start and direction per JVM; never depend on it.
- [ ] Views vs copies: `Arrays.asList`, `unmodifiableList`, `List.copyOf`.
- [ ] Costs: lookups O(1) average, list `contains` O(n), `Set.copyOf` builds a `HashSet`.
- [ ] Edge cases: empty, one element, two equal elements, negative hash codes, equal hash codes, a key whose `hashCode` is expensive.

## 9. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **What does `List.of(1, 2, 3)` return?** An `ImmutableCollections.ListN` over a private copy of the array; 1–2 elements give `List12`.
2. **How is `Set.of` implemented?** An open-addressing table of twice the size, linear probing from `floorMod(hashCode, length)`, duplicates rejected while building.
3. **Why no nulls?** So `get`/`contains` returning null or false is unambiguous, and the table can use null for "empty slot".
4. **Why does the order change between runs?** The iterator starts at a slot and direction chosen from a per-JVM salt, so nobody depends on an unspecified order.
5. **`List.of` vs `Arrays.asList` vs `unmodifiableList`?** Immutable copy, no nulls; fixed-size view, `set` works, nulls allowed; read-only wrapper over a list that can still change.
6. **Is `List.copyOf` a copy?** Only if needed: it returns the argument when it's already an immutable list.
7. **Cost of `contains`?** `Set.of`: O(1) average (6.83–8.15 ns at 4,096 here); `List.of`: O(n) (2372.06–6598.59 ns).
8. **`Stream.toList()` vs `collect(Collectors.toList())`?** The first is unmodifiable and allows nulls; the second is currently an `ArrayList` (not promised).
9. **Why open addressing here and chaining in `HashMap`?** These tables never change size or delete, so a flat array with load ≤ 0.5 is compact and fast; `HashMap` must handle inserts, deletes and bad hashes (it turns long chains into trees).
10. **What happens with many equal hash codes?** They form one cluster; lookups degrade toward O(n), with no tree fallback.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"A test passes locally and fails in CI after switching to `Set.of`."** It depends on iteration order; compare as sets or sort.
2. **"`UnsupportedOperationException` from a list we got from a library."** It's immutable; copy into an `ArrayList` before changing it.
3. **"`NullPointerException` in a constructor after adding `List.copyOf`."** The input has nulls; decide whether nulls are legal and filter or reject them with a clear message.
4. **"Startup fails with `IllegalArgumentException: duplicate element`."** Two configured values are equal; use `Set.copyOf` if that's allowed, or report which config keys clash.
5. **"A 'read-only' list changed under us."** It was `Collections.unmodifiableList` over a list someone else still modifies; take a `List.copyOf`.
6. **"Permission checks got slow."** Someone replaced a `Set` with `List.of(...)` and calls `contains` per request on thousands of entries.
7. **"JSON output order changes between deployments."** A `Map.of` is serialized; use a `LinkedHashMap` or sorted keys.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 95 practice problems](day-95-practice-problems.md): 12 Java problems (P01–P12) on which class a factory returns, home slots and `floorMod`, building a set table with duplicates, `contains` with probe counts, map pairs and null values, the set and map iterators, the salt from a seed, views against copies, `Set.of` against `Set.copyOf`, hash codes by contract, and why these tables never delete.
- **Quick revision:**
  - 1–2 elements: `List12`/`Set12`; 0 or 3+: `ListN`/`SetN`; `Map1`/`MapN`; empty ones shared.
  - No nulls (except `Stream.toList()`); duplicates throw in `of`; all mutators throw.
  - `SetN`: 2n slots, `floorMod(hash, slots)`, next slot on a clash, wrap; `MapN`: key/value pairs, steps of 2.
  - Iteration: start `(SALT × slots) >>> 32`, move before reading, direction by `REVERSE`; different per JVM.
  - `copyOf` returns the same object if already immutable; `Set.copyOf` otherwise builds a `HashSet`.
  - Here: hit 1.529 / miss 2.510 slots at load 0.5; `contains` 6.83–8.15 ns (`Set.of`) vs 5.26–6.47 (`HashSet`) vs 2372.06–6598.59 (`List.of`) at 4,096.
