# Backend Day 98: How Autoboxing and the Integer Cache Work Inside (the compiler turns `Integer x = 5` into **`Integer.valueOf(5)`** and `int y = x` into **`x.intValue()`**; `valueOf` returns a **shared object from a cache** for −128 to 127 and a **new object** otherwise, so `==` on boxes works for small numbers and silently fails for big ones; `Long`, `Short`, `Byte` and `Character` have fixed caches, `Double` and `Float` none, and only `Integer`'s top can be raised with `-XX:AutoBoxCacheMax`; plus the surprises: `Map<Long, …>.get(1)` finds nothing, a ternary unboxes `null` into a `NullPointerException`, `list.remove(1)` removes an index, and a boxed number costs about 5 times the memory of an `int`)

**Goal:**
- Know what the compiler writes: boxing is a call to `valueOf`, unboxing a call to `xxxValue()`; `x++` on an `Integer` is unbox, add, box (a new reference in the variable).
- Know the caches: `Integer` −128..127 (top configurable), `Long`/`Short` −128..127, `Byte` all 256 values, `Character` 0..127, `Boolean` two constants, `Double`/`Float` none; and where they live (`Integer$IntegerCache.cache`, built at startup or loaded from the CDS archive).
- Know the rules that bite: `==` compares references when both sides are boxes and values when one side is a primitive; `equals` is false across wrapper types; overload resolution prefers widening over boxing; the conditional operator's type can be primitive, which unboxes.
- Know boxed equality and hashing: `Double.equals` compares bits (so `0.0` ≠ `-0.0` and `NaN` equals `NaN`), `Long.hashCode` folds the two halves, `Boolean.hashCode` is 1231/1237.
- Know the cost: an `Integer` takes 16 bytes plus a 4-byte reference, a `Long` in a loop allocates, and collections of boxes chase pointers.
- Ready for: "What does `Integer a = 128, b = 128; a == b` print and why?", "What is the Integer cache?", "Can you change it?", "Why does my `Map<Long, String>` return null?", "Why does this ternary throw a NullPointerException?", "What's the cost of `List<Integer>` against `int[]`?", "Why is `Long sum` in a loop slow?".

**Run:** `javac BoxLab.java && java BoxLab` on JDK 21 (about 1 s; part 1 runs the JDK's own `javap` on the lab's class file through `ToolProvider`, so it needs the compiled class, not the single-file source launcher; part 3 starts three short child JVMs). The timed part: `javac BoxTimed.java && java BoxTimed` (about 7 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs and 15 GB of memory that other programs may share. The JDK source wasn't on the box: I read `Integer.valueOf` and the static initializer of `Integer$IntegerCache` with `javap -c -p`, and the fields of the `Long`, `Character` and `Byte` caches with `javap -p` (section 6 quotes them). Other versions may differ.
- `BoxLab` printed the same output on 6 runs (md5 `99b5096e`), and the pasted output is a 7th.
- **The model checks (part 5)** use the **real JDK as the reference**: my small copies of the rules (which values each wrapper caches, `Long`/`Double`/`Boolean`/`Character` hash codes, `Double.equals`, `equals` across `Integer` and `Long`, and comparing two `Integer`s) are compared with what the real classes do.
  - **12 hand-picked tests** (the cache edges, a raised cache top, `NaN` and `-0.0`, hash codes).
  - **2,000 random seeds** (98,000 to 99,999, each spread by multiplying by a large odd constant), each checking 20 values: half picked near the edges (−129, −128, 127, 128, 255, `Integer.MIN_VALUE`, …), half random; for doubles, half from a list of special values (`0.0`, `-0.0`, two different `NaN` bit patterns, infinity). A seed fails if any rule disagrees with the JDK.
  - 0 of 2,000 disagreed, and **12 planted bugs** were all caught.
- The two `javac` warnings quoted in sections 5 and 9 come from compiling a throwaway two-line file (not part of the lesson's code).
- `BoxTimed`'s numbers are ranges over 7 runs (6 before the build plus the one pasted); each time is the median of 5 passes inside a run. Memory is measured as heap used after `System.gc()`, so it includes the GC's own rounding; the ranges show how stable it was.
- **What I changed after a run:**
  - **One planted bug caught nothing at first.** "Cache one value too many at the top" was harmless in my first copy because `valueOf` also checked the index against the array length, which quietly undid the bug. I removed that extra check (the real `valueOf` doesn't have it, per its bytecode), and the bug is now caught by 2 tests and 1,009 seeds.
  - **A bad example:** my first `remove(1)` example used the list `[10, 1, 20, 1]`, where removing index 1 and removing the value 1 give the same result. I changed it to `[10, 20, 1, 30]`.
  - The md5 above is from after these changes.
- **What the runs showed:**
  - **The compiler's calls:** `box` calls `Integer.valueOf`, `unbox` calls `intValue`, `bump` (`x++`) calls both, and `pick` (`f ? n : 0`) unboxes `n` and boxes the result again.
  - **Caches:** `Integer` 127 shared, 128 not; −128 shared, −129 not; `Character` `'a'` shared, `'é'` not; `Double` and `Float` 1.0 not shared.
  - **Raising the cache:** both `-XX:AutoBoxCacheMax=1000` and `-Djava.lang.Integer.IntegerCache.high=1000` made `Integer` 1000 shared (1001 still not); `Long` 1000 stayed unshared.
  - **Memory (10,000,000 elements):** `int[]` 4.2 bytes per element, `Integer[]` of distinct values 20.2, `Integer[]` of `i % 100` 4.2 (all elements point to 100 cached boxes), `ArrayList<Integer>` grown by `add` 21.7.
  - **Time:** summing 10,000,000: `int[]` 1.8–2.4 ms, `Integer[]` 23.4–26.4 ms, the same boxes shuffled 150.5–161.4 ms; `Long sum += i` 50,000,000 times 115.1–135.3 ms against 14.2–15.2 ms for `long`; counting with `HashMap<Integer, Integer>` 118.1–129.7 ms against 5.7–8.8 ms with an `int[]`.
- It builds on backend Day 76 (`HashMap`: why `equals` and `hashCode` decide lookups), Day 72 (floating point: `-0.0` and `NaN`), Day 93 (`String` and its interning, the same "shared object" idea) and Day 74 (comparators).

---

## 1. Simple explanation
> **In one line:** a box is a small object holding one primitive; Java makes boxes for you when a primitive goes where an object is needed and opens them when an object goes where a primitive is needed, and for small numbers it hands out the same pre-made box every time.
>
> **Picture:** a cloakroom that gives out numbered tokens. For the popular numbers −128 to 127 it has a rack of ready-made tokens and gives everyone asking for "7" the very same token. For "128" it carves a new token each time, so two people asking for 128 hold two different tokens with the same number on them. `==` asks "is it the same token?"; `equals` asks "is it the same number?".

- **Why boxes exist:** generics, collections and `Object` parameters take objects only, so `List<int>` isn't allowed; `List<Integer>` is.
- **Autoboxing (since Java 5):** the compiler inserts the conversions; nothing happens at run time that you couldn't write yourself.
- **Wrappers are immutable:** `x++` doesn't change the box; it makes (or fetches) another one and points `x` at it.

## 2. Key definitions
> **In one line:** boxing, unboxing, wrapper class, the box cache, reference equality, value equality, binary numeric promotion, overload phases.
>
> **Picture:** the cloakroom's rules.

- **Boxing:** primitive → wrapper, compiled as `Integer.valueOf(int)` (and `Long.valueOf(long)`, …).
- **Unboxing:** wrapper → primitive, compiled as `intValue()` (`longValue()`, …); on `null` it throws `NullPointerException`.
- **Wrapper classes:** `Integer`, `Long`, `Short`, `Byte`, `Character`, `Boolean`, `Double`, `Float`; all `final`, all immutable, each with one `private final` field `value`.
- **Box cache:** an array of pre-made boxes filled once; `valueOf` returns an element of it for values in range. Required by the Java Language Specification for `int`, `short` and `char` values in a small range and for `boolean` and `byte` (as I know it, JLS 5.1.7); larger values *may* be cached.
- **Reference equality (`==` on two objects):** the same object. **Value equality (`equals`):** same type and same value.
- **Binary numeric promotion:** in `a == b`, `a < b`, `a + b` with at least one primitive or a comparison operator like `<`, boxes are unboxed first. `==` with **both** sides boxes is the exception: no unboxing, references are compared.
- **Overload phases:** the compiler looks for a match first **without** boxing (widening `int` → `long` allowed), then **with** boxing, then with varargs. So `f(5)` picks `f(long)` over `f(Integer)`.

## 3. The program: what the compiler writes, the caches, the surprises, and my copies checked against the JDK
> **In one line:** part 1 shows the bytecode calls, part 2 which boxes are shared, part 3 the cache raised in child JVMs, part 4 the classic surprises, part 5 my rules against the real ones with 12 planted bugs.
>
> **Picture:** X-rays of five lines of code, then the cloakroom's racks counted one by one.

```java
import java.util.*;
import java.util.spi.ToolProvider;
import java.io.*;

public class BoxLab {                                                           // Backend Day 98: how autoboxing and the wrapper caches work inside, checked against the real JDK
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- 1. what the compiler writes ----------
    static class Snip {
        static Integer box(int i) { return i; }
        static int unbox(Integer i) { return i; }
        static Integer bump(Integer x) { x++; return x; }
        static Integer pick(boolean f, Integer n) { return f ? n : 0; }
        static long widen(Integer i) { return i; }
    }

    // ---------- my copies of the JDK's rules ----------
    static final class MyInteger {                                              // a stand-in for Integer: a final int and a cache of 256 shared objects
        final int value; MyInteger(int v) { value = v; }
        static int LOW = -128, HIGH = 127; static MyInteger[] CACHE;
        static void init(int high) { HIGH = bug("CACHEHIGH") ? high + 1 : high; int low = bug("CACHELOW") ? -127 : LOW; CACHE = new MyInteger[HIGH - low + 1]; for (int i = 0; i < CACHE.length; i++) CACHE[i] = new MyInteger(low + i); }
        static MyInteger valueOf(int i) {
            int low = bug("CACHELOW") ? -127 : LOW;
            if (i >= low && i <= HIGH) return CACHE[i - low];                 // in range: the shared object
            return new MyInteger(i);                                            // outside: a new object every time
        }
    }
    static boolean myCachedInt(int v, int high) { MyInteger.init(high); return MyInteger.valueOf(v) == MyInteger.valueOf(v); }
    static boolean myCachedLong(long v) { return bug("LONGNOCACHE") ? false : v >= -128 && v <= 127; }
    static boolean myCachedShort(short v) { return bug("SHORTPOS") ? v >= 0 && v <= 127 : v >= -128 && v <= 127; }
    static boolean myCachedChar(char c) { return c <= (bug("CHAR255") ? 255 : 127); }
    static boolean myCachedDouble(double d) { return bug("DOUBLECACHE") && d == Math.rint(d) && Math.abs(d) <= 127; }
    static int myLongHash(long v) { return bug("LONGHASH") ? (int) (v ^ (v << 32)) : (int) (v ^ (v >>> 32)); }
    static int myDoubleHash(double d) { long b = bug("DOUBLEHASHRAW") ? Double.doubleToRawLongBits(d) : Double.doubleToLongBits(d); return (int) (b ^ (b >>> 32)); }
    static boolean myDoubleEquals(double a, double b) { return bug("DOUBLEEQ") ? a == b : Double.doubleToLongBits(a) == Double.doubleToLongBits(b); }
    static int myBoolHash(boolean b) { return bug("BOOLHASH") ? (b ? 1 : 0) : (b ? 1231 : 1237); }
    static int myCharHash(char c) { return c; }
    static boolean myCrossEquals(Object a, Object b) { return bug("CROSSEQ") ? (a instanceof Number x && b instanceof Number y && x.longValue() == y.longValue()) : a.equals(b); }
    static int myCompare(Integer a, Integer b) { return bug("IDENTITYCMP") ? (a == b ? 0 : a < b ? -1 : 1) : (a.intValue() == b.intValue() ? 0 : a < b ? -1 : 1); }

    // one random check: true if all my rules agree with the real JDK for this seed
    static String randomRun(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        int[] edges = {-129, -128, -127, -1, 0, 1, 126, 127, 128, 129, 255, 256, 1000, Integer.MIN_VALUE, Integer.MAX_VALUE};
        for (int k = 0; k < 20; k++) {
            int v = r.nextBoolean() ? edges[r.nextInt(edges.length)] + r.nextInt(3) - 1 : r.nextInt(600) - 300;
            if (myCachedInt(v, 127) != (Integer.valueOf(v) == Integer.valueOf(v))) return "Integer cache " + v;
            long lv = r.nextBoolean() ? v : r.nextLong();
            if (myCachedLong(lv) != (Long.valueOf(lv) == Long.valueOf(lv))) return "Long cache " + lv;
            if (myLongHash(lv) != Long.valueOf(lv).hashCode()) return "Long hash " + lv;
            short sv = (short) v; if (myCachedShort(sv) != (Short.valueOf(sv) == Short.valueOf(sv))) return "Short cache " + sv;
            char cv = (char) (r.nextBoolean() ? Math.floorMod(v, 300) : r.nextInt(65536)); if (myCachedChar(cv) != (Character.valueOf(cv) == Character.valueOf(cv))) return "Character cache " + (int) cv;
            if (myCharHash(cv) != Character.valueOf(cv).hashCode()) return "Character hash";
            double[] specials = {0.0, -0.0, Double.NaN, Double.longBitsToDouble(0x7ff8000000000001L), 1.0, -1.0, 127.0, Double.POSITIVE_INFINITY};
            double a = r.nextBoolean() ? specials[r.nextInt(specials.length)] : r.nextInt(5) - 2, b = r.nextBoolean() ? specials[r.nextInt(specials.length)] : a;
            if (myCachedDouble(a) != (Double.valueOf(a) == Double.valueOf(a))) return "Double cache " + a;
            if (myDoubleEquals(a, b) != Double.valueOf(a).equals(b)) return "Double equals " + a + " " + b;
            if (myDoubleHash(a) != Double.valueOf(a).hashCode()) return "Double hash " + a;
            boolean bv = r.nextBoolean(); if (myBoolHash(bv) != Boolean.valueOf(bv).hashCode()) return "Boolean hash";
            Object x = r.nextBoolean() ? (Object) Integer.valueOf(v % 50) : (Object) Long.valueOf(v % 50), y = r.nextBoolean() ? (Object) Integer.valueOf(v % 50) : (Object) Long.valueOf(v % 50);
            if (myCrossEquals(x, y) != x.equals(y)) return "equals across types " + x.getClass().getSimpleName() + " " + y.getClass().getSimpleName();
            Integer p = v, q = r.nextBoolean() ? Integer.valueOf(v) : Integer.valueOf(r.nextInt(600) - 300);
            if (Integer.signum(myCompare(p, q)) != Integer.signum(Integer.compare(p, q))) return "compare " + p + " " + q;
        }
        return null;
    }
    static int randomFailures() { int f = 0; for (int s = 0; s < 2_000; s++) { String e; try { e = randomRun(98_000 + s); } catch (Throwable x) { e = x.toString(); } if (e != null) f++; } return f; }

    // ---------- tests: hand-picked cases ----------
    interface T { boolean ok(); }
    static final T[] TESTS = {
        () -> myCachedInt(127, 127) && !myCachedInt(128, 127),                  // 1: top of the Integer cache
        () -> myCachedInt(-128, 127) && !myCachedInt(-129, 127),                // 2: bottom of the Integer cache
        () -> myCachedInt(1000, 1000) && !myCachedInt(1001, 1000),              // 3: a raised high end
        () -> myCachedLong(127) && !myCachedLong(128) && myCachedLong(-128),    // 4: Long caches the same range, not configurable
        () -> myCachedShort((short) -128) && !myCachedShort((short) 128),       // 5: Short too
        () -> myCachedChar((char) 127) && !myCachedChar((char) 128),            // 6: Character only 0..127
        () -> !myCachedDouble(1.0),                                             // 7: no Double cache
        () -> myLongHash(1L << 32) == 1 && myLongHash(-1L) == 0,                // 8: Long.hashCode folds the halves
        () -> myDoubleHash(Double.longBitsToDouble(0x7ff8000000000001L)) == myDoubleHash(Double.NaN),   // 9: all NaNs hash alike
        () -> !myDoubleEquals(0.0, -0.0) && myDoubleEquals(Double.NaN, Double.NaN),                     // 10: boxed equality is bitwise
        () -> myBoolHash(true) == 1231 && myBoolHash(false) == 1237,            // 11: Boolean's odd hash codes
        () -> !myCrossEquals(Integer.valueOf(1), Long.valueOf(1)) && myCompare(1000, 1000) == 0,         // 12: Integer.equals(Long) is false; compare by value
    };
    static int tests() { int f = 0; for (T t : TESTS) { boolean ok; try { ok = t.ok(); } catch (Throwable e) { ok = false; } if (!ok) f++; } return f; }

    static void javap() throws Exception {
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow(); StringWriter sw = new StringWriter();
        String cp = new File(BoxLab.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
        javap.run(new PrintWriter(sw), new PrintWriter(System.err), "-c", "-p", "-cp", cp, "BoxLab$Snip");
        String method = null;
        for (String l : sw.toString().split("\n")) {
            String t = l.trim();
            if (t.startsWith("static") && t.endsWith(";")) method = t.replace("java.lang.", "");
            else if (method != null && t.contains("invoke")) System.out.printf("  %-38s %s%n", method, t.replaceAll("^\\d+: ", "").replaceAll("\\s+// ", "  // ").replace("java/lang/", ""));
        }
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) { Integer x = 1000, y = 1000; Long l1 = 1000L, l2 = 1000L; System.out.println("  child JVM " + a[0] + ": Integer 1000 == 1000 " + (x == y) + ", 1001 == 1001 " + (Integer.valueOf(1001) == Integer.valueOf(1001)) + ", Long 1000 == 1000 " + (l1 == l2)); return; }
        System.out.println("== 1. What the compiler writes (javap -c of tiny methods; only the calls) ==");
        javap();

        System.out.println("\n== 2. Which boxes are shared: Type.valueOf(v) == Type.valueOf(v) ==");
        Integer i127a = 127, i127b = 127, i128a = 128, i128b = 128, im128a = -128, im128b = -128, im129a = -129, im129b = -129;
        System.out.println("  Integer   127: " + (i127a == i127b) + "   128: " + (i128a == i128b) + "   -128: " + (im128a == im128b) + "   -129: " + (im129a == im129b));
        Long l127a = 127L, l127b = 127L, l128a = 128L, l128b = 128L; Short s1 = 127, s2 = 127, s3 = 128, s4 = 128; Byte b1 = -128, b2 = -128;
        System.out.println("  Long      127: " + (l127a == l127b) + "   128: " + (l128a == l128b) + "   | Short 127: " + (s1 == s2) + "   128: " + (s3 == s4) + "   | Byte -128: " + (b1 == b2) + " (every byte is cached)");
        Character c1 = 'a', c2 = 'a', c3 = '\u00e9', c4 = '\u00e9'; Boolean t1 = true, t2 = Boolean.valueOf("TRUE"); Double d1 = 1.0, d2 = 1.0; Float f1 = 1f, f2 = 1f;
        System.out.println("  Character 'a': " + (c1 == c2) + "   'é' (233): " + (c3 == c4) + "   | Boolean: " + (t1 == t2) + "   | Double 1.0: " + (d1 == d2) + "   | Float 1.0: " + (f1 == f2));
        Integer parsed = Integer.valueOf("100"), lit = 100; System.out.println("  Integer.valueOf(\"100\") is the same object as a boxed 100 literal: " + (parsed == lit));

        System.out.println("\n== 3. Raising the Integer cache in a child JVM ==");
        String java = ProcessHandle.current().info().command().orElse("java"), cp = System.getProperty("java.class.path");
        for (String[] opt : new String[][]{{"(default)"}, {"-XX:AutoBoxCacheMax=1000"}, {"-Djava.lang.Integer.IntegerCache.high=1000"}}) {
            List<String> cmd = new ArrayList<>(List.of(java)); if (!opt[0].startsWith("(")) cmd.add(opt[0]); cmd.addAll(List.of("-cp", cp, "BoxLab", opt[0]));
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start(); System.out.print(new String(p.getInputStream().readAllBytes())); p.waitFor();
        }

        System.out.println("\n== 4. The classic surprises ==");
        Integer big1 = 1000, big2 = 1000;
        System.out.println("  Integer 1000 == Integer 1000: " + (big1 == big2) + " | .equals: " + big1.equals(big2) + " | big1 == 1000 (unboxes): " + (big1 == 1000) + " | big1 <= big2 && big1 >= big2: " + (big1 <= big2 && big1 >= big2));
        Long one = 1L; System.out.println("  Long 1L .equals(1): " + one.equals(1) + " | .equals(1L): " + one.equals(1L) + " | 1L == 1 (both unbox): " + (one == 1));
        Map<Long, String> users = new HashMap<>(); users.put(1L, "asha"); int key = 1;
        System.out.println("  Map<Long,String>.get(int 1): " + users.get(key) + " | get((long) 1): " + users.get((long) key) + " | containsKey(1): " + users.containsKey(1));
        List<Integer> list = new ArrayList<>(List.of(10, 20, 1, 30)); list.remove(1); List<Integer> list2 = new ArrayList<>(List.of(10, 20, 1, 30)); list2.remove(Integer.valueOf(1));
        System.out.println("  [10, 20, 1, 30].remove(1) -> " + list + " (removes index 1) | .remove(Integer.valueOf(1)) -> " + list2 + " (removes the value 1)");
        Set<Short> shorts = new HashSet<>(); for (short s = 0; s < 5; s++) { shorts.add(s); shorts.remove(s - 1); }
        System.out.println("  Set<Short>: add(s) then remove(s - 1) five times leaves " + shorts.size() + " elements (s - 1 is an int, boxed to Integer, never equal to a Short)");
        Integer missing = null; boolean flag = true;
        try { Integer r = flag ? missing : 0; System.out.println("  no exception: " + r); } catch (NullPointerException e) { System.out.println("  Integer r = flag ? (Integer) null : 0  -> NullPointerException (the ternary's type is int, so null is unboxed)"); }
        Integer r2 = flag ? missing : Integer.valueOf(0); System.out.println("  Integer r = flag ? (Integer) null : Integer.valueOf(0)  -> " + r2 + " (both sides Integer: no unboxing)");
        Map<String, Integer> counts = new HashMap<>();
        try { int c = counts.get("x"); System.out.println(c); } catch (NullPointerException e) { System.out.println("  int c = counts.get(\"missing\")  -> NullPointerException; counts.getOrDefault(\"missing\", 0) -> " + counts.getOrDefault("missing", 0)); }
        System.out.println("  overloads f(long) and f(Integer), called with an int: " + f(5) + " | g(Object) and g(int...): " + g(5));
        System.out.println("  0.0 == -0.0: " + (0.0 == -0.0) + " but Double.valueOf(0.0).equals(-0.0): " + Double.valueOf(0.0).equals(-0.0) + " | NaN == NaN: " + (Double.NaN == Double.NaN) + " but boxed equals: " + Double.valueOf(Double.NaN).equals(Double.NaN));
        System.out.println("  hashCode: Integer 7 -> " + Integer.valueOf(7).hashCode() + ", Long 1L<<32 -> " + Long.valueOf(1L << 32).hashCode() + ", Long -1 -> " + Long.valueOf(-1).hashCode() + ", Boolean true/false -> " + Boolean.TRUE.hashCode() + "/" + Boolean.FALSE.hashCode() + ", Double 1.0 -> " + Double.valueOf(1.0).hashCode() + ", Character 'a' -> " + Character.valueOf('a').hashCode());

        System.out.println("\n== 5. My copies against the real JDK ==");
        System.out.println("  " + (TESTS.length - tests()) + "/" + TESTS.length + " tests pass");
        System.out.println("  real rules: " + randomFailures() + " of 2,000 random seeds disagree with the JDK (20 values each: caches, hashCode, equals, compare)");
        String[] bugs = {"CACHELOW", "CACHEHIGH", "LONGNOCACHE", "SHORTPOS", "CHAR255", "DOUBLECACHE", "LONGHASH", "DOUBLEHASHRAW", "DOUBLEEQ", "BOOLHASH", "CROSSEQ", "IDENTITYCMP"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); int tf = tests(), rf = randomFailures(); BUGS.clear(); if (tf > 0 || rf > 0) caught++; System.out.printf("  planted bug %-14s %2d tests failed, %,5d of 2,000 seeds%n", b, tf, rf); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
    static String f(long x) { return "f(long)"; }
    static String f(Integer x) { return "f(Integer)"; }
    static String g(Object x) { return "g(Object)"; }
    static String g(int... x) { return "g(int...)"; }
}
```

Real output (JDK 21):

```text
== 1. What the compiler writes (javap -c of tiny methods; only the calls) ==
  static Integer box(int);               invokestatic  #7  // Method Integer.valueOf:(I)LInteger;
  static int unbox(Integer);             invokevirtual #13  // Method Integer.intValue:()I
  static Integer bump(Integer);          invokevirtual #13  // Method Integer.intValue:()I
  static Integer bump(Integer);          invokestatic  #7  // Method Integer.valueOf:(I)LInteger;
  static Integer pick(boolean, Integer); invokevirtual #13  // Method Integer.intValue:()I
  static Integer pick(boolean, Integer); invokestatic  #7  // Method Integer.valueOf:(I)LInteger;
  static long widen(Integer);            invokevirtual #13  // Method Integer.intValue:()I

== 2. Which boxes are shared: Type.valueOf(v) == Type.valueOf(v) ==
  Integer   127: true   128: false   -128: true   -129: false
  Long      127: true   128: false   | Short 127: true   128: false   | Byte -128: true (every byte is cached)
  Character 'a': true   'é' (233): false   | Boolean: true   | Double 1.0: false   | Float 1.0: false
  Integer.valueOf("100") is the same object as a boxed 100 literal: true

== 3. Raising the Integer cache in a child JVM ==
  child JVM (default): Integer 1000 == 1000 false, 1001 == 1001 false, Long 1000 == 1000 false
  child JVM -XX:AutoBoxCacheMax=1000: Integer 1000 == 1000 true, 1001 == 1001 false, Long 1000 == 1000 false
  child JVM -Djava.lang.Integer.IntegerCache.high=1000: Integer 1000 == 1000 true, 1001 == 1001 false, Long 1000 == 1000 false

== 4. The classic surprises ==
  Integer 1000 == Integer 1000: false | .equals: true | big1 == 1000 (unboxes): true | big1 <= big2 && big1 >= big2: true
  Long 1L .equals(1): false | .equals(1L): true | 1L == 1 (both unbox): true
  Map<Long,String>.get(int 1): null | get((long) 1): asha | containsKey(1): false
  [10, 20, 1, 30].remove(1) -> [10, 1, 30] (removes index 1) | .remove(Integer.valueOf(1)) -> [10, 20, 30] (removes the value 1)
  Set<Short>: add(s) then remove(s - 1) five times leaves 5 elements (s - 1 is an int, boxed to Integer, never equal to a Short)
  Integer r = flag ? (Integer) null : 0  -> NullPointerException (the ternary's type is int, so null is unboxed)
  Integer r = flag ? (Integer) null : Integer.valueOf(0)  -> null (both sides Integer: no unboxing)
  int c = counts.get("missing")  -> NullPointerException; counts.getOrDefault("missing", 0) -> 0
  overloads f(long) and f(Integer), called with an int: f(long) | g(Object) and g(int...): g(Object)
  0.0 == -0.0: true but Double.valueOf(0.0).equals(-0.0): false | NaN == NaN: false but boxed equals: true
  hashCode: Integer 7 -> 7, Long 1L<<32 -> 1, Long -1 -> 0, Boolean true/false -> 1231/1237, Double 1.0 -> 1072693248, Character 'a' -> 97

== 5. My copies against the real JDK ==
  12/12 tests pass
  real rules: 0 of 2,000 random seeds disagree with the JDK (20 values each: caches, hashCode, equals, compare)
  planted bug CACHELOW        1 tests failed,   994 of 2,000 seeds
  planted bug CACHEHIGH       2 tests failed, 1,009 of 2,000 seeds
  planted bug LONGNOCACHE     1 tests failed, 1,983 of 2,000 seeds
  planted bug SHORTPOS        1 tests failed, 1,995 of 2,000 seeds
  planted bug CHAR255         1 tests failed, 1,982 of 2,000 seeds
  planted bug DOUBLECACHE     1 tests failed, 2,000 of 2,000 seeds
  planted bug LONGHASH        1 tests failed, 2,000 of 2,000 seeds
  planted bug DOUBLEHASHRAW   1 tests failed, 1,463 of 2,000 seeds
  planted bug DOUBLEEQ        1 tests failed, 1,739 of 2,000 seeds
  planted bug BOOLHASH        1 tests failed, 2,000 of 2,000 seeds
  planted bug CROSSEQ         1 tests failed, 2,000 of 2,000 seeds
  planted bug IDENTITYCMP     1 tests failed, 1,997 of 2,000 seeds
  12/12 planted bugs caught
```

- **Part 1:** the method `pick(boolean f, Integer n) { return f ? n : 0; }` unboxes `n` even when `f` is true: the conditional's type is `int` because one side is `int` (JLS 15.25, as I know it), and the result is boxed again for the `Integer` return. That's the bytecode behind part 4's `NullPointerException`.
- **Part 2:** `Byte` caches all 256 values, so any two boxed bytes with the same value are the same object.
- **Part 3:** the child JVMs show that `AutoBoxCacheMax` sets the same property the cache reads (`java.lang.Integer.IntegerCache.high`), and that only `Integer` is configurable.
- **Part 4:** `Set<Short>` keeps all 5 elements: `s - 1` is an `int`, so `remove` gets an `Integer`, which never equals a `Short`. The compiler accepts it because `remove` takes `Object`.
- **Part 5:** each planted bug changes one rule. Bugs that matter only for a few special values (the two ends of the `Integer` cache, one non-standard `NaN` bit pattern, `0.0` against `-0.0`) are caught by fewer seeds, because only some seeds draw those values; each is still caught by at least one hand-picked test.

## 4. Timed: what boxes cost
> **In one line:** a box is about 5 times the memory of an `int`; summing boxes is 11–14 times slower than an `int[]` in allocation order and 67–88 times slower when the boxes are scattered; an accidental `Long` in a loop costs 7–10 times the `long` version, and a `HashMap` of counters 13–23 times an `int[]`.
>
> **Picture:** reading numbers off a sheet of paper, against fetching each number from a different locker.

```java
import java.util.*;

public class BoxTimed {                                                         // Backend Day 98, timed: what boxing costs in time and memory
    static final int N = 10_000_000;
    static long used() { for (int i = 0; i < 3; i++) System.gc(); Runtime r = Runtime.getRuntime(); return r.totalMemory() - r.freeMemory(); }
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    interface Job { long run(); }
    static double time(Job j) { double[] t = new double[5]; long sink = 0; for (int k = 0; k < 5; k++) { long t0 = System.nanoTime(); sink += j.run(); t[k] = (System.nanoTime() - t0) / 1e6; } if (sink == 42) System.out.print(""); return median(t); }
    static Object keep;
    public static void main(String[] a) {
        System.out.println("== 1. Memory per element, 10,000,000 elements (heap used after GC) ==");
        long base = used(); int[] ints = new int[N]; for (int i = 0; i < N; i++) ints[i] = i; keep = ints; long m1 = used() - base; keep = null; ints = null;
        base = used(); Integer[] boxed = new Integer[N]; for (int i = 0; i < N; i++) boxed[i] = i; keep = boxed; long m2 = used() - base; keep = null; boxed = null;
        base = used(); Integer[] small = new Integer[N]; for (int i = 0; i < N; i++) small[i] = i % 100; keep = small; long m3 = used() - base; keep = null; small = null;
        base = used(); List<Integer> list = new ArrayList<>(); for (int i = 0; i < N; i++) list.add(i); keep = list; long m4 = used() - base; keep = null; list = null;
        System.out.printf("  int[]: %.1f bytes | Integer[] of distinct values 0..9,999,999: %.1f bytes | Integer[] of i %% 100 (cached boxes): %.1f bytes | ArrayList<Integer> (grown by add): %.1f bytes%n", m1 / (double) N, m2 / (double) N, m3 / (double) N, m4 / (double) N);

        System.out.println("== 2. Summing 10,000,000 numbers (median of 5 passes) ==");
        int[] arr = new int[N]; Integer[] box = new Integer[N]; List<Integer> lst = new ArrayList<>(N); Random r = new Random(98);
        for (int i = 0; i < N; i++) { arr[i] = r.nextInt(1_000_000); box[i] = arr[i]; lst.add(box[i]); }
        Integer[] shuffled = box.clone(); Collections.shuffle(Arrays.asList(shuffled), new Random(981));
        double tA = time(() -> { long s = 0; for (int v : arr) s += v; return s; });
        double tB = time(() -> { long s = 0; for (Integer v : box) s += v; return s; });
        double tC = time(() -> { long s = 0; for (Integer v : shuffled) s += v; return s; });
        double tD = time(() -> { long s = 0; for (int v : lst) s += v; return s; });
        System.out.printf("  int[] %.1f ms | Integer[] in allocation order %.1f ms | Integer[] shuffled (boxes scattered in memory) %.1f ms | ArrayList<Integer> %.1f ms%n", tA, tB, tC, tD);

        System.out.println("== 3. An accidental box in a loop: sum += i for 50,000,000 values ==");
        double tL = time(() -> { long s = 0L; for (long i = 0; i < 50_000_000L; i++) s += i; return s; });
        double tW = time(() -> { Long s = 0L; for (long i = 0; i < 50_000_000L; i++) s += i; return s; });
        System.out.printf("  long sum %.1f ms | Long sum (unbox, add, Long.valueOf each time) %.1f ms%n", tL, tW);

        System.out.println("== 4. Counting 10,000,000 values in 0..999 ==");
        int[] vals = new int[N]; for (int i = 0; i < N; i++) vals[i] = r.nextInt(1000);
        double tH = time(() -> { Map<Integer, Integer> m = new HashMap<>(); for (int v : vals) m.merge(v, 1, Integer::sum); return m.size(); });
        double tI = time(() -> { int[] c = new int[1000]; for (int v : vals) c[v]++; return c[7]; });
        Map<Integer, Integer> check = new HashMap<>(); for (int v : vals) check.merge(v, 1, Integer::sum); int[] c2 = new int[1000]; for (int v : vals) c2[v]++;
        boolean same = true; for (int v = 0; v < 1000; v++) same &= check.getOrDefault(v, 0) == c2[v];
        System.out.printf("  HashMap<Integer,Integer>.merge %.1f ms | int[1000] counters %.1f ms | same counts: %b%n", tH, tI, same);
    }
}
```

Real output (JDK 21):

```text
== 1. Memory per element, 10,000,000 elements (heap used after GC) ==
  int[]: 4.2 bytes | Integer[] of distinct values 0..9,999,999: 20.2 bytes | Integer[] of i % 100 (cached boxes): 4.2 bytes | ArrayList<Integer> (grown by add): 21.7 bytes
== 2. Summing 10,000,000 numbers (median of 5 passes) ==
  int[] 2.0 ms | Integer[] in allocation order 24.4 ms | Integer[] shuffled (boxes scattered in memory) 154.6 ms | ArrayList<Integer> 27.2 ms
== 3. An accidental box in a loop: sum += i for 50,000,000 values ==
  long sum 14.2 ms | Long sum (unbox, add, Long.valueOf each time) 116.7 ms
== 4. Counting 10,000,000 values in 0..999 ==
  HashMap<Integer,Integer>.merge 118.1 ms | int[1000] counters 7.2 ms | same counts: true
```

**Reading it (ranges over 7 runs):**
- **Memory:** `int[]` 4.2 bytes per element (4 bytes plus a little GC noise). `Integer[]` of distinct values 20.2: a 4-byte reference plus a 16-byte object (12-byte header with compressed class pointers, 4-byte `int`, as I understand HotSpot's layout on a 64-bit JVM with compressed references). `Integer[]` of `i % 100` 4.2: only the references, because all 10,000,000 point into the cache. `ArrayList<Integer>` 21.7: the boxes plus spare capacity left by 1.5× growth.
- **Summing:** `int[]` 1.8–2.4 ms; `Integer[]` in allocation order 23.4–26.4 ms (the boxes happen to sit one after another in memory, so the CPU's prefetcher still helps); the same boxes shuffled 150.5–161.4 ms (every element is a cache miss); `ArrayList<Integer>` 26.9–32.7 ms.
- **`Long sum`:** 115.1–135.3 ms against 14.2–15.2 ms. Each `s += i` is `Long.valueOf(s.longValue() + i)`, a new object for every value above 127. The JIT's escape analysis can sometimes remove such boxes; here it clearly didn't remove all of them.
- **Counting:** `HashMap<Integer, Integer>.merge` 118.1–129.7 ms against 5.7–8.8 ms for `int[1000]`: hashing, boxing keys above 127 and boxing every new count. When keys are small dense integers, an array wins; for sparse keys, primitive maps from libraries (not in the JDK) avoid the boxes.

## 5. Patterns in production practice
> **In one line:** compare boxes with `equals` or `Objects.equals`, keep hot numeric data primitive, and be explicit at the edges where `null` can appear.
>
> **Picture:** cloakroom etiquette.

1. **Compare with `equals`, never `==`,** when both sides are boxes (IDs as `Long` in entities are the classic trap: tests with small IDs pass, production IDs fail). `Objects.equals(a, b)` also handles `null`.
2. **Primitive streams and arrays for hot paths:** `IntStream`, `int[]`, `long[]`; `mapToInt(Integer::intValue)` before summing.
3. **`getOrDefault` / `merge` instead of `int c = map.get(k)`**, which throws for a missing key.
4. **Match map key types exactly:** `Map<Long, …>` must be queried with a `long` or `Long`; static analysis tools flag `get` with the wrong type (as I know, IntelliJ and Error Prone do).
5. **Nullable numbers from databases or JSON:** a nullable column maps to `Integer`; unboxing it into `int` throws on the first `NULL`. Decide explicitly (`Optional`, a default, or keep `Integer`).
6. **Don't lock on boxes:** `synchronized (Integer.valueOf(1))` locks a JVM-wide shared object (the cache), so unrelated code using the same box contends; `javac` 21 warns by default: `warning: [synchronization] attempt to synchronize on an instance of a value-based class` (checked with a throwaway file).
7. **Raising `AutoBoxCacheMax`** is rarely worth it: it helps only code that boxes the same values over and over, and makes `==` bugs appear "fixed" up to a new limit.

## 6. Java built-ins used today, explained
> **In one line:** `valueOf`, the cache classes, `xxxValue`, `equals`/`hashCode` of each wrapper, `ToolProvider`, `ProcessBuilder`, and `Runtime` memory numbers.
>
> **Picture:** the cloakroom's machinery.

| Built-in | What it does inside | Cost | Simple equivalent |
|---|---|---|---|
| `Integer.valueOf(int i)` | bytecode: `if (i >= -128 && i <= IntegerCache.high) return IntegerCache.cache[i + 128]; return new Integer(i);` | O(1); an allocation outside the cache | `new Integer(i)` (deprecated for removal) |
| `Integer$IntegerCache` | fields `low`, `high`, `cache`, `archivedCache`; `high` = max(127, the property `java.lang.Integer.IntegerCache.high`), capped at 2,147,483,518; the array may come from the CDS archive (`CDS.initializeFromArchive`) | built once at startup | a static array filled in a loop |
| `Long$LongCache`, `Short$ShortCache`, `Byte$ByteCache`, `Character$CharacterCache` | a `cache` array (and `archivedCache`); no `high` field, so the range is fixed | built once | the same |
| `Boolean.valueOf(b)` | returns `Boolean.TRUE` or `Boolean.FALSE` | O(1) | `b ? TRUE : FALSE` |
| `Double.valueOf(d)` | always `new Double(d)` | an allocation | |
| `x.intValue()` | returns the `value` field | O(1), throws NPE on null | |
| `Integer.equals(o)` | `o instanceof Integer && value == ((Integer) o).intValue()` | O(1) | false for a `Long` with the same value |
| `Integer.hashCode()` / `Long.hashCode()` | the value / `(int) (value ^ (value >>> 32))` | O(1) | |
| `Double.equals` / `Double.hashCode` | compare / fold `doubleToLongBits` (all `NaN`s become one bit pattern) | O(1) | `Double.compare(a, b) == 0` gives the same equality |
| `Boolean.hashCode()` | 1231 for true, 1237 for false (two primes) | O(1) | |
| `Integer.compare(a, b)` | `(a < b) ? -1 : ((a == b) ? 0 : 1)` on `int`s | O(1) | never `a - b` (overflow, Day 74) |
| `ToolProvider.findFirst("javap")` | runs a JDK tool in the same JVM, writing to the given writers | | running `javap` in a shell |
| `ProcessBuilder(...).start()` | starts a child process; `readAllBytes` collects its output | | `Runtime.exec` |
| `Runtime.totalMemory() - freeMemory()` | heap in use right now, including garbage not yet collected | O(1) | a profiler or JOL for exact object sizes |

## 7. Common mistakes
> **In one line:** `==` on boxes, mixed wrapper types, unboxing `null`, and boxing in hot loops.
>
> **Picture:** the tokens people keep mixing up.

- `if (order.getId() == other.getId())` with `Long` ids: passes in tests (ids below 128), fails in production.
- `map.get(1)` on a `Map<Long, …>`, `set.remove(s - 1)` on a `Set<Short>`, `Long.valueOf(1).equals(1)`: all quietly false.
- `int total = map.get(key)` for a missing key, or `int n = rs.getObject("count")` for a `NULL` column: `NullPointerException`.
- `cond ? boxedValue : 0` when `boxedValue` may be null: `NullPointerException`, even when `cond` picks the box.
- `list.remove(i)` on a `List<Integer>` meaning the value: removes by index.
- `Long sum = 0L;` or `Integer count` as a loop accumulator.
- Comparing `Double`s with `equals` expecting `0.0` to equal `-0.0`, or with `==` expecting `NaN` to equal itself.
- Locking on a box or using boxes as identity keys (`IdentityHashMap<Integer, …>`).

## 8. Every-corner checklist
> **In one line:** the values and situations that change the answer.
>
> **Picture:** the edges of the token rack.

- [ ] −129, −128, 127, 128 for `Integer`, `Long`, `Short`.
- [ ] `Character` 127 and 128; `Byte` (always cached); `Boolean` (always the constants).
- [ ] `Double`/`Float` (never cached): `0.0` vs `-0.0`, `NaN` with `==` and with `equals`.
- [ ] One side primitive (`box == 1000` unboxes) vs both sides boxes (`box1 == box2` compares references).
- [ ] `equals` across `Integer` and `Long`; collection lookups with the wrong boxed type.
- [ ] `null` unboxed: assignments, arithmetic, the conditional operator, `switch` on a boxed value.
- [ ] Overloads: widening beats boxing; boxing beats varargs.
- [ ] `-XX:AutoBoxCacheMax` set (equality "works" up to a new limit).

## 9. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the whiteboard.

1. **`Integer a = 127, b = 127; a == b`? And 128?** True, false. Boxing calls `Integer.valueOf`, which returns cached objects for −128..127 and new ones otherwise; `==` on two objects compares references.
2. **What is the Integer cache?** An array of 256 `Integer` objects (−128..127) in `Integer$IntegerCache`, built at startup (or loaded from the CDS archive); `valueOf` returns from it. The top can be raised with `-XX:AutoBoxCacheMax=N`.
3. **Which wrappers cache?** `Integer`, `Long`, `Short` (−128..127), `Byte` (all), `Character` (0..127), `Boolean` (two constants); `Float` and `Double` never.
4. **What does `x++` do on an `Integer`?** `x = Integer.valueOf(x.intValue() + 1)`: a different object; the old box is unchanged.
5. **Why does `map.get(1)` return null on a `Map<Long, String>`?** The `int` is boxed to `Integer`; `Integer.equals(Long)` is false and their hash codes may match, but `equals` decides.
6. **Why can `flag ? boxed : 0` throw a NullPointerException?** One operand is `int`, so the expression's type is `int` and `boxed` is unboxed; if it's null, that throws.
7. **`new Integer(5)` vs `Integer.valueOf(5)`?** The constructor always allocates and is deprecated for removal (`javac` 21 warns `[removal] Integer(int) in Integer has been deprecated and marked for removal`); `valueOf` may return a cached object. Prefer `valueOf` (or just autoboxing).
8. **How much memory does a `List<Integer>` of a million numbers use?** About 20 bytes per element for distinct values (4-byte reference + 16-byte object on a typical 64-bit JVM with compressed references) plus spare capacity, against 4 bytes in an `int[]` (section 4: 20.2 against 4.2).
9. **How do you compare two `Double`s?** `Double.compare(a, b)` or `equals` if you want `NaN` equal to itself and `0.0` different from `-0.0`; `==` on unboxed values for IEEE semantics; a tolerance for computed values.
10. **Which overload does `f(5)` call with `f(long)` and `f(Integer)`?** `f(long)`: phase 1 (no boxing) finds it via widening.

## 10. Scenario-based questions
> **In one line:** symptoms from real systems and what they point to.
>
> **Picture:** the pager.

1. **"Duplicate-detection works in staging but lets duplicates through in production."** `==` on `Long` or `Integer` ids; staging ids were below 128. Use `equals`.
2. **"A report crashes with NullPointerException on a line with no method call."** Unboxing: a nullable column or a missing map key assigned to `int`, or a conditional with a null box.
3. **"Cache lookups always miss after a refactor."** The key type changed (`Integer` to `Long`), and callers still pass `int`.
4. **"A batch job's GC time is high; the profiler shows millions of `Long` objects."** A boxed accumulator or `Map<Long, Long>` counters; switch to primitives or `LongAdder`/`long[]`.
5. **"After setting `-XX:AutoBoxCacheMax=20000` a bug disappeared."** It hid a `==` comparison; ids above 20,000 will bring it back. Fix the comparison.
6. **"Deduplicating doubles with a `HashSet<Double>` keeps both 0.0 and -0.0."** Boxed equality is bitwise; normalise (`d == 0.0 ? 0.0 : d`) before adding if they should be one.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-98-practice-problems.md](day-98-practice-problems.md): 12 problems on the caches, `==` against `equals`, a configurable cache, boxed hash codes, `Double` equality, cross-type lookups, `remove(int)` against `remove(Object)`, the conditional's type, overload phases, counters, and memory estimates.
- **Quick revision:**
  - Boxing = `valueOf`; unboxing = `xxxValue()`; `null` unboxed throws.
  - Caches: `Integer`/`Long`/`Short` −128..127, `Byte` all, `Character` 0..127, `Boolean` 2, `Double`/`Float` none; only `Integer`'s top is configurable.
  - `==` on two boxes compares references; with a primitive on one side it compares values.
  - `equals` is false across wrapper types; `Double.equals` is bitwise.
  - Widening beats boxing beats varargs; `cond ? box : 0` is an `int`.
  - About 20 bytes per distinct boxed `int` against 4; keep hot data primitive.
