# Backend Day 118: How `System.arraycopy`, `Arrays.copyOf`, `Arrays.copyOfRange` and `clone()` Work Inside (one native method that checks in a **fixed order**: `null` → not an array → wrong types → a negative index or length → the **last** index, added as an **unsigned** number so it never overflows; then it copies **as if through a temporary array**, so overlapping copies inside one array are safe; for reference arrays whose types don't guarantee the elements fit, it checks **each element** and, on the first one that doesn't fit, throws `ArrayStoreException` **after the earlier ones were already copied**; `Arrays.copyOf` keeps the array's **runtime** type and pads with zeros or `null`; `copyOfRange` allows `to` past the end but fails oddly when `from` is past it; `clone()` copies one level only)

**Goal:**
- Predict exactly what any `System.arraycopy` call does, including the traps: which exception wins when several things are wrong, the message, and what the destination holds afterwards (a **partial copy** is possible).
- Know why `System.arraycopy(a, 0, a, 1, n - 1)` shifts right correctly while a hand-written forward loop smears the first element.
- Know what `Arrays.copyOf`, `copyOfRange` and `clone()` return: the type, the length, the padding, and the errors (`copyOfRange(a, 6, 6)` on 5 elements says "length -1 is negative").
- Know the costs on this box: copying a million ints 229,592–242,642 ns with `arraycopy`, 497,160–550,084 ns with `Arrays.copyOf`; a million references with a type check per element 8 to 9 times slower than without.
- Ready for: "Is `arraycopy` safe for overlapping ranges?", "What does `clone()` copy?", "Why did `toArray()` give me an `Object[]`?", "Why did I get `ArrayStoreException`?", "Loop or `arraycopy`?".

**Run:** `javac ArrLab.java && java ArrLab` on JDK 21 (about 2 seconds: 25 corners, the `copyOf`/`copyOfRange`/`clone` demos, 32,000 random calls next to my model, then 10 planted bugs each re-running all of it). The timed part: `javac ArrTimed.java && java ArrTimed` (about 7 seconds).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** I **read the JDK 21 source**, fetched from the OpenJDK `jdk21u` repository on GitHub: HotSpot's `prims/jvm.cpp` (`JVM_ArrayCopy`: the `null` check), `oops/typeArrayKlass.cpp` and `oops/objArrayKlass.cpp` (`copy_array` with every check and message, `do_copy` with the element checks), and `java/util/Arrays.java` (`copyOf`, `copyOfRange`, `checkLength`). Sections 1 and 6 are shortened from them. What I say about the JIT's intrinsic copy stubs is **from memory**.
- **My model** (`arraycopy` in the lab) re-writes those rules with reflection (`java.lang.reflect.Array`), and the lab compares it with the real `System.arraycopy`: the result (or the exception's class and **exact message**) and every array of the world afterwards.
- `ArrLab` printed the same output on 6 runs (md5 `f857e6ae`), and the pasted output is a 7th.
- **Checked by a separate program:** `java ArrLab FILE` dumps all 30,000 random `arraycopy` calls with the arrays before, the JDK's outcome and the destination after; `xcheck.py` re-derives each one in Python with its own type table (section 3). Made to copy forwards element by element (no temporary), it disagreed on 271 calls, so it can tell.
- `ArrTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:**
  - A first probe program (not kept) printed the real messages before I wrote the model, and showed two things I had not expected from the Javadoc: `Integer[]` into `String[]` **succeeds** when the copied elements are all `null`, and `long[][]` into `int[][]` does too. The source explains it: the check is per element, and `null` fits anywhere.
  - The first fuzz run had only 2,599 successful calls out of 30,000, because random positions were mostly out of range and random array types rarely matched. I made 6 in 10 calls use in-range positions and gave each world a mode (any types, reference arrays only, `int[]` only); now 15,119 succeed and 146 stop at an element check.
  - The `SIGNED_SUM` planted bug made my model try to allocate an array of `Integer.MAX_VALUE` and the lab died with `OutOfMemoryError`. My harness now records any `Throwable` from the model as "model crashed" (which counts as a difference).
  - My first `NO_PARTIAL_COPY` bug set the already-copied elements back to `null`, which is not what a "check first" implementation would do (it would leave the old values). I rewrote it to check every element before copying any.

**What you'll be able to do after this:**
- Write `arraycopy`'s check order and its two copy rules from memory, and say what the destination holds after any failure.
- Choose between a loop, `arraycopy`, `clone()`, `Arrays.copyOf` and `copyOfRange`, knowing the type and padding each gives.

---

## 1. Simple explanation
**In one line:** `System.arraycopy(src, srcPos, dest, destPos, length)` copies `length` elements from `src[srcPos…]` to `dest[destPos…]`, but first refuses anything wrong, in a fixed order, and it copies as if the source were first photocopied, so overlapping is safe.

**Picture:** moving a row of books along one shelf. If you move them one place to the right by picking up the leftmost book first, you put it on top of the second book, which you haven't moved yet, and you end up with the first book everywhere. A careful mover either starts from the right end, or takes a photo of the row first and rebuilds it from the photo. `arraycopy` behaves like the photo method (in practice it picks the right direction, `memmove`-style, from memory).

**The checks, in order** (the first one that fails throws; nothing is copied):
```text
1. src == null or dest == null                         -> NullPointerException (message null)
2. src is not an array                                 -> ArrayStoreException "arraycopy: source type java.lang.String is not an array"
   dest is not an array                                -> ArrayStoreException "... destination type ... is not an array"
3. one is primitive, the other a reference array       -> ArrayStoreException "type mismatch: can not copy int[] into object array[]"
   two different primitive types                       -> ArrayStoreException "type mismatch: can not copy int[] into long[]"
4. srcPos < 0, then destPos < 0, then length < 0       -> ArrayIndexOutOfBoundsException "source index -1 out of bounds for int[5]" ...
5. srcPos + length > src.length, then the same for dest -> "last source index 6 out of bounds for int[5]"
   (the sum is computed as an UNSIGNED 32-bit number: 1 + Integer.MAX_VALUE is 2147483648, not negative)
6. length == 0                                         -> return (so a zero-length copy at srcPos == src.length is fine)
```
**Then the copy:**
- **Primitive arrays, or the same array, or a source whose element type is the destination's or a subtype** (`String[]` into `Object[]`): one fast block copy, overlap-safe.
- **Otherwise** (`Object[]` into `String[]`, `Integer[]` into `String[]`, `Object[]` into `CharSequence[]`): **element by element**, each checked; `null` always fits. At the first element that doesn't fit: `ArrayStoreException`, and **the elements before it stay copied**. The message says "element type mismatch" when the destination type is a subtype of the source's (`Object` → `String`: some elements could fit) and "type mismatch" when the two are unrelated (`Integer` → `String`).

**The helpers on top** (`java/util/Arrays.java`):
```java
public static int[] copyOf(int[] original, int newLength) {
    if (newLength == original.length) return original.clone();
    int[] copy = new int[newLength];                                     // NegativeArraySizeException if newLength < 0
    System.arraycopy(original, 0, copy, 0, Math.min(original.length, newLength));   // the rest stays 0
    return copy;
}
public static <T,U> T[] copyOf(U[] original, int newLength, Class<? extends T[]> newType) {   // copyOf(T[]) passes original.getClass()
    T[] copy = newType == Object[].class ? (T[]) new Object[newLength] : (T[]) Array.newInstance(newType.getComponentType(), newLength);
    System.arraycopy(original, 0, copy, 0, Math.min(original.length, newLength));
    return copy;
}
private static int[] copyOfRangeInt(int[] original, int from, int to) {   // copyOfRange(a, 0, a.length) is a clone()
    if (to < from) throw new IllegalArgumentException(from + " > " + to); // checkLength
    int newLength = to - from;
    int[] copy = new int[newLength];
    System.arraycopy(original, from, copy, 0, Math.min(original.length - from, newLength));   // from > length: a NEGATIVE length here
    return copy;
}
```
- **`clone()` on an array** makes a new array of the same type and length with the same elements: for an `int[][]` that means the same **row objects**, so it is shallow.

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Primitive array** | `int[]`, `long[]`, `byte[]`, …: holds the values themselves (HotSpot calls it a type array) |
| **Reference array** | `Object[]`, `String[]`, `int[][]`, …: holds references; HotSpot calls it an object array and its messages say `object array[5]` |
| **Component (element) type** | the type of one element: `String` for `String[]`, `int[]` for `int[][]` |
| **Runtime type of an array** | the class it was created with; a `String[]` stays a `String[]` even when held in an `Object[]` variable |
| **Array covariance** | Java lets a `String[]` be used as an `Object[]`; the price is a check on every store |
| **Store check** | the JVM's check that a value stored into a reference array fits its runtime component type; failing gives `ArrayStoreException` |
| **Subtype** | `String` is a subtype of `CharSequence` and `Object`; `Integer` of `Object`; `String` and `Integer` are unrelated |
| **Overlap** | source and destination ranges share elements of the same array |
| **`memmove` vs `memcpy`** | C's two copy functions: `memmove` is correct for overlap (copies in the safe direction), `memcpy` may not be |
| **Unsigned 32-bit sum** | adding two `int`s as numbers from 0 to 4,294,967,295, so `1 + 2,147,483,647` is 2,147,483,648 instead of wrapping negative |
| **Partial copy** | some elements copied before an exception stopped the call |
| **Shallow copy** | a new container with the same element references; the elements themselves are not copied |
| **Deep copy** | copies the elements too, recursively (for a 2-D array: a new array per row) |
| **Intrinsic** | a method the JIT replaces with its own machine code instead of calling it (`arraycopy` and `Arrays.copyOf` are marked `@IntrinsicCandidate`) |
| **Native method** | a method implemented in C++ inside the JVM, not in Java |

## 3. The program: arraycopy rebuilt, next to the JDK's
What it does:
- **My model:** `arraycopy` with the checks of section 1 and two copy paths (a temporary array for the fast path; one checked element at a time for the slow path), `bounds` with the unsigned sums (done in `long`), `copyOf` and `copyOfRange` as in `Arrays.java` but calling **my** `arraycopy`.
- **25 corners**, each run on the JDK and on my model; a line shows the JDK's result and the destination afterwards (mine only where it differs).
- **`copyOfRange`, `copyOf`, `clone()` and `toArray` demos.**
- **Fuzz:** 3,000 worlds, each with four random arrays (`int[]`, `long[]`, `Object[]`, `String[]`, `CharSequence[]`, `Integer[]`, lengths 0 to 8, holding strings, `Integer`s, `StringBuilder`s and `null`s) plus a non-array `"x"` and `null`; 10 calls per world on the **same** arrays, so earlier copies change later ones; a quarter of the calls copy within one array; positions are in range 6 times in 10, otherwise anything from -1 to `Integer.MAX_VALUE`. Then 2,000 `copyOf`/`copyOfRange` calls. Everything must match exactly, including messages and every array afterwards.
- **10 planted bugs** in my model, each re-running all of it.

```java
import java.io.*; import java.lang.reflect.Array; import java.util.*;
// Backend Day 118: System.arraycopy, Arrays.copyOf, Arrays.copyOfRange and clone() next to my model of what HotSpot does
// (jvm.cpp JVM_ArrayCopy, typeArrayKlass.cpp and objArrayKlass.cpp copy_array/do_copy; java/util/Arrays.java, JDK 21).
public class ArrLab {
    static int BUG = 0;
    static final String[] BUGS = {"", "FORWARD_LOOP", "NO_PARTIAL_COPY", "BOUNDS_BEFORE_TYPES", "SIGNED_SUM", "LEN0_RETURNS_EARLY",
        "DEST_BEFORE_SRC", "ONE_MESSAGE", "NULL_FAILS_CHECK", "COPYOF_OBJECT_ARRAY", "RANGE_EMPTY_REJECTED"};
    // ---------- the model ----------
    static final class Thrown extends RuntimeException { Thrown(String s) { super(s, null, false, false); } }
    static Thrown ex(String cls, String msg) { return new Thrown(cls + ": " + msg); }
    static String tname(Object a) { Class<?> c = a.getClass().getComponentType(); return c.isPrimitive() ? c.getName() : "object array"; }
    static void arraycopy(Object s, int sp, Object d, int dp, int n) {
        if (s == null || d == null) throw ex("NullPointerException", "null");
        if (BUG == 3) bounds(s, sp, d, dp, n);
        if (!s.getClass().isArray()) throw ex("ArrayStoreException", "arraycopy: source type " + s.getClass().getName() + " is not an array");
        Class<?> sc = s.getClass().getComponentType();
        if (!d.getClass().isArray()) throw ex("ArrayStoreException", "arraycopy: destination type " + d.getClass().getName() + " is not an array");
        Class<?> dc = d.getClass().getComponentType();
        if (sc.isPrimitive() != dc.isPrimitive())
            throw ex("ArrayStoreException", "arraycopy: type mismatch: can not copy " + (sc.isPrimitive() ? sc.getName() : "object array") + "[] into " + (dc.isPrimitive() ? dc.getName() : "object array") + "[]");
        if (sc.isPrimitive() && sc != dc) throw ex("ArrayStoreException", "arraycopy: type mismatch: can not copy " + sc.getName() + "[] into " + dc.getName() + "[]");
        if (BUG == 5 && n == 0) return;
        if (BUG != 3) bounds(s, sp, d, dp, n);
        if (n == 0) return;
        if (sc.isPrimitive() || s == d || dc.isAssignableFrom(sc)) {         // no element checks: same array or a subtype component
            if (BUG == 1) { for (int k = 0; k < n; k++) Array.set(d, dp + k, Array.get(s, sp + k)); return; }
            Object tmp = Array.newInstance(sc, n);                            // as if through a temporary copy: overlap is safe (memmove)
            for (int k = 0; k < n; k++) Array.set(tmp, k, Array.get(s, sp + k));
            for (int k = 0; k < n; k++) Array.set(d, dp + k, Array.get(tmp, k));
            return;
        }
        String why = !sc.isAssignableFrom(dc) && BUG != 7
            ? "arraycopy: type mismatch: can not copy " + sc.getName() + "[] into " + dc.getName() + "[]"
            : "arraycopy: element type mismatch: can not cast one of the elements of " + sc.getName() + "[] to the type of the destination array, " + dc.getName();
        if (BUG == 2) for (int k = 0; k < n; k++) { Object e = Array.get(s, sp + k); if (e != null && !dc.isInstance(e)) throw ex("ArrayStoreException", why); }   // the bug checks all first
        for (int k = 0; k < n; k++) {                                          // one by one, so elements before a bad one ARE copied
            Object e = Array.get(s, sp + k);
            if (e == null ? BUG == 8 : !dc.isInstance(e)) throw ex("ArrayStoreException", why);
            Array.set(d, dp + k, e);
        }
    }
    static void bounds(Object s, int sp, Object d, int dp, int n) {
        if (sp < 0) throw ex("ArrayIndexOutOfBoundsException", "arraycopy: source index " + sp + " out of bounds for " + tname(s) + "[" + Array.getLength(s) + "]");
        if (dp < 0) throw ex("ArrayIndexOutOfBoundsException", "arraycopy: destination index " + dp + " out of bounds for " + tname(d) + "[" + Array.getLength(d) + "]");
        if (n < 0) throw ex("ArrayIndexOutOfBoundsException", "arraycopy: length " + n + " is negative");
        long ls = BUG == 4 ? sp + n : (long) sp + n, ld = BUG == 4 ? dp + n : (long) dp + n;      // HotSpot adds as unsigned 32-bit: no overflow
        if (BUG == 6 && ld > Array.getLength(d)) throw ex("ArrayIndexOutOfBoundsException", "arraycopy: last destination index " + ld + " out of bounds for " + tname(d) + "[" + Array.getLength(d) + "]");
        if (ls > Array.getLength(s)) throw ex("ArrayIndexOutOfBoundsException", "arraycopy: last source index " + ls + " out of bounds for " + tname(s) + "[" + Array.getLength(s) + "]");
        if (ld > Array.getLength(d)) throw ex("ArrayIndexOutOfBoundsException", "arraycopy: last destination index " + ld + " out of bounds for " + tname(d) + "[" + Array.getLength(d) + "]");
    }
    static Object copyOf(Object orig, int newLength) {                          // Arrays.copyOf for int[] and T[] (keeps the runtime type)
        if (newLength < 0) throw ex("NegativeArraySizeException", "" + newLength);
        Class<?> c = BUG == 9 && !orig.getClass().getComponentType().isPrimitive() ? Object.class : orig.getClass().getComponentType();
        Object copy = Array.newInstance(c, newLength);
        arraycopy(orig, 0, copy, 0, Math.min(Array.getLength(orig), newLength)); return copy;
    }
    static Object copyOfRange(Object orig, int from, int to) {
        int len = Array.getLength(orig);
        if (from == 0 && to == len) return copyOf(orig, len);                   // the JDK clones here: same result
        if (BUG == 10 ? to <= from : to < from) throw ex("IllegalArgumentException", from + " > " + to);
        Object copy = Array.newInstance(orig.getClass().getComponentType(), to - from);
        arraycopy(orig, from, copy, 0, Math.min(len - from, to - from)); return copy;   // from > length: a negative length, from arraycopy
    }
    // ---------- running both sides ----------
    static String show(Object a) {
        if (a == null) return "null";
        if (!a.getClass().isArray()) return "\"" + a + "\"";
        StringJoiner j = new StringJoiner(", ", a.getClass().getComponentType().getSimpleName() + "[", "]");
        for (int k = 0; k < Array.getLength(a); k++) { Object e = Array.get(a, k); j.add(e instanceof StringBuilder b ? "sb:" + b : e instanceof Object[] o ? show(o) : String.valueOf(e)); }
        return j.toString();
    }
    interface Op { Object run(); }
    static String jdk(Op o) { try { Object r = o.run(); return r == null ? "ok" : "ok " + show(r); } catch (Throwable t) { return t.getClass().getSimpleName() + ": " + t.getMessage(); } }
    static String mine(Op o) { try { Object r = o.run(); return r == null ? "ok" : "ok " + show(r); } catch (Thrown t) { return t.getMessage().replaceFirst("^\\w+\\.", ""); }
                               catch (Throwable t) { return "model crashed: " + t; } }
    static Object deep(Object a) {                                               // a copy for the other side (elements are shared, like the real thing)
        if (a == null || !a.getClass().isArray()) return a;
        Object c = Array.newInstance(a.getClass().getComponentType(), Array.getLength(a));
        for (int k = 0; k < Array.getLength(a); k++) Array.set(c, k, Array.get(a, k)); return c;
    }
    // ---------- corners ----------
    static int cornersSame, cornersTotal;
    static void corner(String label, Object s, int sp, Object d, int dp, int n, boolean print) {
        Object s2 = s == d ? null : deep(s), d2 = deep(d); if (s == d) s2 = d2;
        String a = jdk(() -> { System.arraycopy(s, sp, d, dp, n); return null; }) + " -> dest " + show(d);
        Object fs = s2, fd = d2;
        String b = mine(() -> { arraycopy(fs, sp, fd, dp, n); return null; }) + " -> dest " + show(d2);
        cornersTotal++; if (a.equals(b)) cornersSame++;
        if (print) System.out.printf("  %-34s %s%s%n", label, a, a.equals(b) ? "" : "   <-- MINE: " + b);
    }
    static void corners(boolean print) {
        cornersSame = cornersTotal = 0;
        int[] i5 = {1, 2, 3, 4, 5}; Object[] mixed = {"a", "b", 7, "c", null};
        corner("null source", null, 0, new int[3], 0, 1, print);
        corner("source not an array", "x", 0, new int[3], 0, 1, print);
        corner("dest not an array", new int[3], 0, "x", 0, 1, print);
        corner("int[] into long[]", new int[3], 0, new long[3], 0, 1, print);
        corner("int[] into Object[]", new int[3], 0, new Object[3], 0, 1, print);
        corner("type error beats bad index", mixed, -1, new int[3], 0, 1, print);
        corner("srcPos -1", i5.clone(), -1, new int[5], 0, 1, print);
        corner("destPos -2", i5.clone(), 0, new int[5], -2, 1, print);
        corner("length -3", i5.clone(), 0, new int[5], 0, -3, print);
        corner("source runs past the end", i5.clone(), 2, new int[5], 0, 4, print);
        corner("dest runs past the end", i5.clone(), 0, new int[5], 2, 4, print);
        corner("both past: source reported", i5.clone(), 2, new int[5], 2, 4, print);
        corner("srcPos 1 + MAX_VALUE (no overflow)", i5.clone(), 1, new int[5], 0, Integer.MAX_VALUE, print);
        corner("length 0 at the very end", i5.clone(), 5, new int[5], 5, 0, print);
        corner("length 0, one past the end", i5.clone(), 6, new int[5], 0, 0, print);
        corner("length 0, srcPos -1", i5.clone(), -1, new int[5], 0, 0, print);
        int[] o1 = i5.clone(); corner("overlap: shift right by 1", o1, 0, o1, 1, 4, print);
        int[] o2 = i5.clone(); corner("overlap: shift left by 1", o2, 1, o2, 0, 4, print);
        corner("Object[] into String[], stops at 7", mixed.clone(), 0, new String[5], 0, 5, print);
        corner("Integer[] into String[], nulls only", new Integer[]{null, null}, 0, new String[2], 0, 2, print);
        corner("Integer[] into String[], a 5", new Integer[]{null, 5}, 0, new String[2], 0, 2, print);
        corner("String[] into Object[]", new String[]{"p", "q"}, 0, new Object[3], 1, 2, print);
        corner("Object[] of sb into CharSequence[]", new Object[]{new StringBuilder("q"), "r", 5}, 0, new CharSequence[3], 0, 3, print);
        corner("long[][] into int[][] (only nulls)", new long[2][], 0, new int[2][], 0, 2, print);
        corner("Object[][] into String[][]", new Object[][]{null, {1}}, 0, new String[2][], 0, 2, print);
    }
    // ---------- random worlds ----------
    static final String[] TYPES = {"int", "long", "Object", "String", "CharSequence", "Integer"};
    static int mode;                                                             // 0: any types, 1: reference arrays only, 2: int[] only
    static Object randomArray(Random R) {
        String t = mode == 2 ? "int" : TYPES[(mode == 1 ? 2 : 0) + R.nextInt(mode == 1 ? 4 : TYPES.length)]; int n = R.nextInt(9);
        switch (t) {
            case "int": { int[] a = new int[n]; for (int k = 0; k < n; k++) a[k] = R.nextInt(100); return a; }
            case "long": { long[] a = new long[n]; for (int k = 0; k < n; k++) a[k] = R.nextInt(100); return a; }
        }
        Object[] a = switch (t) { case "Object" -> new Object[n]; case "String" -> new String[n]; case "CharSequence" -> new CharSequence[n]; default -> new Integer[n]; };
        for (int k = 0; k < n; k++) {
            int c = R.nextInt(5); Object e = c == 0 ? null : c <= 2 ? "s" + R.nextInt(10) : c == 3 ? (Object) R.nextInt(10) : new StringBuilder("b" + R.nextInt(10));
            if (a.getClass().getComponentType().isInstance(e) || e == null) a[k] = e; else if (R.nextBoolean()) a[k] = null;
            else a[k] = t.equals("Integer") ? (Object) R.nextInt(10) : t.equals("String") ? "s" + R.nextInt(10) : "c" + R.nextInt(10);
        }
        return a;
    }
    static int pos(Random R, int len) { int c = R.nextInt(20); return c == 0 ? -1 : c == 1 ? Integer.MAX_VALUE : c == 2 ? len + 1 : R.nextInt(len + 2); }
    static PrintWriter dump;
    static int[] fuzz(boolean print) {
        Random R = new Random(118); int calls = 0, differ = 0; TreeMap<String, Integer> kinds = new TreeMap<>();
        for (int w = 0; w < 3000; w++) {
            mode = R.nextInt(3); Object[] jw = new Object[6]; for (int k = 0; k < 4; k++) jw[k] = randomArray(R); jw[4] = "x"; jw[5] = null;
            Object[] mw = new Object[6]; for (int k = 0; k < 6; k++) mw[k] = deep(jw[k]);
            for (int q = 0; q < 10; q++) {
                int si = R.nextInt(12) < 11 ? R.nextInt(4) : 4 + R.nextInt(2), di = R.nextInt(4) == 0 ? si : R.nextInt(12) < 11 ? R.nextInt(4) : 4 + R.nextInt(2);
                int sl = jw[si] != null && jw[si].getClass().isArray() ? Array.getLength(jw[si]) : 3, dl = jw[di] != null && jw[di].getClass().isArray() ? Array.getLength(jw[di]) : 3;
                int sp, dp, n;
                if (R.nextInt(10) < 6) { sp = R.nextInt(sl + 1); dp = R.nextInt(dl + 1); n = R.nextInt(Math.min(sl - sp, dl - dp) + 1); }   // in range (added after the first run)
                else { sp = pos(R, sl); dp = pos(R, dl); n = R.nextInt(25) == 0 ? (R.nextBoolean() ? -1 - R.nextInt(3) : Integer.MAX_VALUE) : R.nextInt(Math.max(sl, dl) + 2); }
                String before = show(jw[si]) + "\t" + show(jw[di]);
                Object js = jw[si], jd = jw[di], ms = mw[si], md = mw[di];
                String a = jdk(() -> { System.arraycopy(js, sp, jd, dp, n); return null; }), b = mine(() -> { arraycopy(ms, sp, md, dp, n); return null; });
                calls++; boolean same = a.equals(b); for (int k = 0; k < 4; k++) same &= show(jw[k]).equals(show(mw[k]));
                if (!same) differ++;
                if (BUG == 0) kinds.merge(a.startsWith("ok") ? "ok" : a.contains("element type") ? "ASE element" : a.contains(": type mismatch") ? "ASE type mismatch" : a.contains("not an array") ? "ASE not an array" : a.split(":")[0], 1, Integer::sum);
                if (dump != null) dump.println(before + "\t" + (si == di) + "\t" + sp + "\t" + dp + "\t" + n + "\t" + a + "\t" + show(jw[di]));
            }
        }
        Random C = new Random(1181); int cc = 0; mode = 0;                                // Arrays.copyOf and copyOfRange
        for (int t = 0; t < 2000; t++) {
            Object o = C.nextBoolean() ? randomArray(C) : new String[]{"a", "b", "c"}; if (!o.getClass().getComponentType().isPrimitive() && C.nextBoolean()) o = Arrays.copyOf((Object[]) o, ((Object[]) o).length);
            int len = Array.getLength(o), x = C.nextInt(len + 4) - 1, y = C.nextInt(len + 5) - 1; boolean range = C.nextBoolean(); Object oo = o;
            String a = jdk(() -> range ? oo instanceof int[] ia ? Arrays.copyOfRange(ia, x, y) : oo instanceof long[] la ? Arrays.copyOfRange(la, x, y) : Arrays.copyOfRange((Object[]) oo, x, y)
                                       : oo instanceof int[] ia ? Arrays.copyOf(ia, x) : oo instanceof long[] la ? Arrays.copyOf(la, x) : Arrays.copyOf((Object[]) oo, x));
            String b = mine(() -> range ? copyOfRange(oo, x, y) : copyOf(oo, x));
            cc++; if (!a.equals(b)) differ++;
            if (BUG == 0) kinds.merge(range ? "copyOfRange " + a.split("[ :]")[0] : "copyOf " + a.split("[ :]")[0], 1, Integer::sum);
        }
        if (print) System.out.printf("fuzz: 3,000 worlds, %,d arraycopy calls + %,d copyOf/copyOfRange calls; outcomes %s; mine differs from the JDK on %d%n", calls, cc, kinds, differ);
        return new int[]{differ};
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        System.out.println("corners (the JDK's result and the destination afterwards; mine is shown only where it differs):");
        corners(true); System.out.println("corners: mine = JDK on " + cornersSame + " of " + cornersTotal);
        System.out.println("copyOf and copyOfRange corners:");
        int[] a5 = {1, 2, 3, 4, 5};
        for (int[] xy : new int[][]{{0, 5}, {1, 3}, {3, 3}, {5, 5}, {5, 7}, {6, 6}, {6, 8}, {-1, 2}, {3, 1}}) {
            String r = jdk(() -> Arrays.copyOfRange(a5, xy[0], xy[1])); System.out.printf("  copyOfRange({1,2,3,4,5}, %d, %d) %-22s %s%n", xy[0], xy[1], "", r);
        }
        System.out.println("  copyOf({1,2,3,4,5}, 7) " + jdk(() -> Arrays.copyOf(a5, 7)) + "; copyOf(.., 2) " + jdk(() -> Arrays.copyOf(a5, 2)) + "; copyOf(.., -1) " + jdk(() -> Arrays.copyOf(a5, -1)));
        System.out.println("clone() and the runtime type:");
        int[][] g = {{1, 2}, {3, 4}}; int[][] h = g.clone(); h[0][0] = 9; h[1] = new int[]{7};
        System.out.println("  g = {{1,2},{3,4}}; h = g.clone(); h[0][0] = 9; h[1] = {7}  ->  g = " + Arrays.deepToString(g) + ", h = " + Arrays.deepToString(h) + " (rows are shared: shallow)");
        Object[] asObj = new String[]{"a"}; Object[] c2 = Arrays.copyOf(asObj, 2);
        System.out.println("  Object[] o = new String[]{\"a\"}; Arrays.copyOf(o, 2) is a " + c2.getClass().getSimpleName() + "; storing 1 into it: " + jdk(() -> { c2[1] = 1; return null; }));
        System.out.println("  Arrays.asList(\"a\").toArray() is " + Arrays.asList("a").toArray().getClass().getSimpleName() + ", List.of(\"a\").toArray() is " + List.of("a").toArray().getClass().getSimpleName()
            + ", new ArrayList<>(List.of(\"a\")).toArray(new String[0]) is " + new ArrayList<>(List.of("a")).toArray(new String[0]).getClass().getSimpleName());
        fuzz(true); if (dump != null) { dump.close(); dump = null; }
        System.out.println("planted bugs in my model (corners and fuzz calls where it now differs from the JDK):");
        int caught = 0;
        for (int b = 1; b < BUGS.length; b++) {
            BUG = b; corners(false); int cd = cornersTotal - cornersSame, fd = fuzz(false)[0]; BUG = 0;
            caught += cd + fd > 0 ? 1 : 0; System.out.printf("  %-22s corners %2d, fuzz %5d -> %s%n", BUGS[b], cd, fd, cd + fd > 0 ? "caught" : "MISSED");
        }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
corners (the JDK's result and the destination afterwards; mine is shown only where it differs):
  null source                        NullPointerException: null -> dest int[0, 0, 0]
  source not an array                ArrayStoreException: arraycopy: source type java.lang.String is not an array -> dest int[0, 0, 0]
  dest not an array                  ArrayStoreException: arraycopy: destination type java.lang.String is not an array -> dest "x"
  int[] into long[]                  ArrayStoreException: arraycopy: type mismatch: can not copy int[] into long[] -> dest long[0, 0, 0]
  int[] into Object[]                ArrayStoreException: arraycopy: type mismatch: can not copy int[] into object array[] -> dest Object[null, null, null]
  type error beats bad index         ArrayStoreException: arraycopy: type mismatch: can not copy object array[] into int[] -> dest int[0, 0, 0]
  srcPos -1                          ArrayIndexOutOfBoundsException: arraycopy: source index -1 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  destPos -2                         ArrayIndexOutOfBoundsException: arraycopy: destination index -2 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  length -3                          ArrayIndexOutOfBoundsException: arraycopy: length -3 is negative -> dest int[0, 0, 0, 0, 0]
  source runs past the end           ArrayIndexOutOfBoundsException: arraycopy: last source index 6 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  dest runs past the end             ArrayIndexOutOfBoundsException: arraycopy: last destination index 6 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  both past: source reported         ArrayIndexOutOfBoundsException: arraycopy: last source index 6 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  srcPos 1 + MAX_VALUE (no overflow) ArrayIndexOutOfBoundsException: arraycopy: last source index 2147483648 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  length 0 at the very end           ok -> dest int[0, 0, 0, 0, 0]
  length 0, one past the end         ArrayIndexOutOfBoundsException: arraycopy: last source index 6 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  length 0, srcPos -1                ArrayIndexOutOfBoundsException: arraycopy: source index -1 out of bounds for int[5] -> dest int[0, 0, 0, 0, 0]
  overlap: shift right by 1          ok -> dest int[1, 1, 2, 3, 4]
  overlap: shift left by 1           ok -> dest int[2, 3, 4, 5, 5]
  Object[] into String[], stops at 7 ArrayStoreException: arraycopy: element type mismatch: can not cast one of the elements of java.lang.Object[] to the type of the destination array, java.lang.String -> dest String[a, b, null, null, null]
  Integer[] into String[], nulls only ok -> dest String[null, null]
  Integer[] into String[], a 5       ArrayStoreException: arraycopy: type mismatch: can not copy java.lang.Integer[] into java.lang.String[] -> dest String[null, null]
  String[] into Object[]             ok -> dest Object[null, p, q]
  Object[] of sb into CharSequence[] ArrayStoreException: arraycopy: element type mismatch: can not cast one of the elements of java.lang.Object[] to the type of the destination array, java.lang.CharSequence -> dest CharSequence[sb:q, r, null]
  long[][] into int[][] (only nulls) ok -> dest int[][null, null]
  Object[][] into String[][]         ArrayStoreException: arraycopy: element type mismatch: can not cast one of the elements of [Ljava.lang.Object;[] to the type of the destination array, [Ljava.lang.String; -> dest String[][null, null]
corners: mine = JDK on 25 of 25
copyOf and copyOfRange corners:
  copyOfRange({1,2,3,4,5}, 0, 5)                        ok int[1, 2, 3, 4, 5]
  copyOfRange({1,2,3,4,5}, 1, 3)                        ok int[2, 3]
  copyOfRange({1,2,3,4,5}, 3, 3)                        ok int[]
  copyOfRange({1,2,3,4,5}, 5, 5)                        ok int[]
  copyOfRange({1,2,3,4,5}, 5, 7)                        ok int[0, 0]
  copyOfRange({1,2,3,4,5}, 6, 6)                        ArrayIndexOutOfBoundsException: arraycopy: length -1 is negative
  copyOfRange({1,2,3,4,5}, 6, 8)                        ArrayIndexOutOfBoundsException: arraycopy: length -1 is negative
  copyOfRange({1,2,3,4,5}, -1, 2)                        ArrayIndexOutOfBoundsException: arraycopy: source index -1 out of bounds for int[5]
  copyOfRange({1,2,3,4,5}, 3, 1)                        IllegalArgumentException: 3 > 1
  copyOf({1,2,3,4,5}, 7) ok int[1, 2, 3, 4, 5, 0, 0]; copyOf(.., 2) ok int[1, 2]; copyOf(.., -1) NegativeArraySizeException: -1
clone() and the runtime type:
  g = {{1,2},{3,4}}; h = g.clone(); h[0][0] = 9; h[1] = {7}  ->  g = [[9, 2], [3, 4]], h = [[9, 2], [7]] (rows are shared: shallow)
  Object[] o = new String[]{"a"}; Arrays.copyOf(o, 2) is a String[]; storing 1 into it: ArrayStoreException: java.lang.Integer
  Arrays.asList("a").toArray() is Object[], List.of("a").toArray() is Object[], new ArrayList<>(List.of("a")).toArray(new String[0]) is String[]
fuzz: 3,000 worlds, 30,000 arraycopy calls + 2,000 copyOf/copyOfRange calls; outcomes {ASE element=146, ASE not an array=2107, ASE type mismatch=2616, ArrayIndexOutOfBoundsException=7912, NullPointerException=2100, copyOf NegativeArraySizeException=150, copyOf ok=844, copyOfRange ArrayIndexOutOfBoundsException=261, copyOfRange IllegalArgumentException=383, copyOfRange ok=362, ok=15119}; mine differs from the JDK on 0
planted bugs in my model (corners and fuzz calls where it now differs from the JDK):
  FORWARD_LOOP           corners  1, fuzz  1441 -> caught
  NO_PARTIAL_COPY        corners  2, fuzz   260 -> caught
  BOUNDS_BEFORE_TYPES    corners  3, fuzz  2942 -> caught
  SIGNED_SUM             corners  1, fuzz   565 -> caught
  LEN0_RETURNS_EARLY     corners  2, fuzz   945 -> caught
  DEST_BEFORE_SRC        corners  2, fuzz  4309 -> caught
  ONE_MESSAGE            corners  1, fuzz   247 -> caught
  NULL_FAILS_CHECK       corners  2, fuzz   719 -> caught
  COPYOF_OBJECT_ARRAY    corners  0, fuzz   637 -> caught
  RANGE_EMPTY_REJECTED   corners  0, fuzz   136 -> caught
10/10 planted bugs caught
```

Reading the corners:
- **Order:** `type error beats bad index`: an `Object[]` into an `int[]` with `srcPos -1` reports the type, because types are checked first. `both past: source reported`.
- **`srcPos 1 + MAX_VALUE`:** "last source index 2147483648": the sum is unsigned, so it can't wrap to a negative number that would pass the check.
- **Length 0:** at `srcPos == length` fine; one past it, or `srcPos -1`, still an error: zero-length copies are checked too.
- **Overlap:** `{1,2,3,4,5}` shifted right by 1 gives `{1,1,2,3,4}` (correct; a forward loop would give `{1,1,1,1,1}`), left gives `{2,3,4,5,5}`.
- **Partial copy:** `{"a","b",7,"c",null}` into a `String[5]` leaves `{a, b, null, null, null}` and throws: `a` and `b` **were** copied.
- **Integer[] into String[]:** fine with only `null`s; with a `5`, "type mismatch" (unrelated types), not "element type mismatch".
- **The `[L…;` names:** for a 2-D array the message uses the JVM's internal name of the row type (`[Ljava.lang.Object;`) followed by `[]`.
- **`copyOfRange`:** `to` may be past the end (`(5, 7)` gives `{0, 0}`), `from == length` gives an empty array, but `from` past the end fails inside `arraycopy` with "length -1 is negative", a confusing message for "from is too big"; `(3, 1)` is `IllegalArgumentException: 3 > 1`; `-1` fails as a source index.
- **The runtime type:** `Arrays.copyOf` of a `String[]` held as `Object[]` is a `String[]`, so storing `1` into it throws `ArrayStoreException: java.lang.Integer` (the store check, with a different message). `Arrays.asList(...).toArray()` is an `Object[]` since JDK 9 (from memory: it used to return the backing array's type, bug JDK-6260652); `toArray(new String[0])` gives a `String[]`.

What each planted bug shows:
- `FORWARD_LOOP`: copying forwards in place: 1 corner (the right shift) and 1,441 fuzz calls.
- `NO_PARTIAL_COPY`: checking every element before copying any: 2 corners, 260 calls (later calls in a world see different arrays too).
- `BOUNDS_BEFORE_TYPES`: index checks before type checks: 2,942 calls.
- `SIGNED_SUM`: `srcPos + length` in `int`: `1 + MAX_VALUE` is negative, passes, and the copy runs off the array (565 calls).
- `LEN0_RETURNS_EARLY`: skipping all checks for `length == 0` (945 calls).
- `DEST_BEFORE_SRC`: the last destination index checked before the last source index (4,309 calls).
- `ONE_MESSAGE`: always "element type mismatch" (247 calls).
- `NULL_FAILS_CHECK`: `dest.getComponentType().isInstance(null)` is `false`, so a model that forgets `null` refuses it (719 calls). An easy bug to write.
- `COPYOF_OBJECT_ARRAY`: `copyOf` always makes an `Object[]` (637 calls; this is the old `toArray` bug).
- `RANGE_EMPTY_REJECTED`: `to <= from` instead of `to < from` refuses empty ranges (136 calls).

**The independent check** (`java ArrLab dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check of the 30,000 dumped System.arraycopy calls: Python re-derives the outcome (exception class and message)
# and the destination afterwards from the "before" state, with its own type table instead of Java reflection.
import re, sys
SUPER = {'String': 'CharSequence', 'StringBuilder': 'CharSequence', 'CharSequence': 'Object', 'Integer': 'Object', 'Object': None}
def sub(a, b):                                   # is class a a subtype of class b?
    while a:
        if a == b: return True
        a = SUPER[a]
    return False
def parse(t):
    if t == 'null': return None
    if t.startswith('"'): return ('notarray', t[1:-1])
    m = re.fullmatch(r'(\w+)\[(.*)\]', t); typ, body = m[1], m[2]
    items = body.split(', ') if body else []
    if typ in ('int', 'long'): return (typ, [int(x) for x in items])
    def el(x):
        if x == 'null': return None
        if x.startswith('sb:'): return ('StringBuilder', x[3:])
        if x.isdigit(): return ('Integer', x)
        return ('String', x)
    return (typ, [el(x) for x in items])
def show(a):
    if a is None: return 'null'
    if a[0] == 'notarray': return f'"{a[1]}"'
    out = [str(x) if a[0] in ('int', 'long') else 'null' if x is None else ('sb:' + x[1] if x[0] == 'StringBuilder' else x[1]) for x in a[1]]
    return f'{a[0]}[' + ', '.join(out) + ']'
J = lambda c: 'java.lang.' + c
def tn(a): return a[0] if a[0] in ('int', 'long') else 'object array'
def copy(s, sp, d, dp, n):
    if s is None or d is None: return 'NullPointerException: null'
    if s[0] == 'notarray': return f'ArrayStoreException: arraycopy: source type java.lang.String is not an array'
    if d[0] == 'notarray': return f'ArrayStoreException: arraycopy: destination type java.lang.String is not an array'
    sprim, dprim = s[0] in ('int', 'long'), d[0] in ('int', 'long')
    if sprim != dprim or (sprim and s[0] != d[0]):
        return f'ArrayStoreException: arraycopy: type mismatch: can not copy {tn(s)}[] into {tn(d)}[]'
    A = 'ArrayIndexOutOfBoundsException: arraycopy: '
    if sp < 0: return A + f'source index {sp} out of bounds for {tn(s)}[{len(s[1])}]'
    if dp < 0: return A + f'destination index {dp} out of bounds for {tn(d)}[{len(d[1])}]'
    if n < 0: return A + f'length {n} is negative'
    if sp + n > len(s[1]): return A + f'last source index {sp + n} out of bounds for {tn(s)}[{len(s[1])}]'   # Python ints never overflow
    if dp + n > len(d[1]): return A + f'last destination index {dp + n} out of bounds for {tn(d)}[{len(d[1])}]'
    chunk = s[1][sp:sp + n]                      # a slice is a fresh list, so overlap is safe
    if sprim or s is d or sub(s[0], d[0]): d[1][dp:dp + n] = chunk; return 'ok'
    for k, e in enumerate(chunk):
        if e is not None and not sub(e[0], d[0]):
            if not sub(d[0], s[0]): return f'ArrayStoreException: arraycopy: type mismatch: can not copy {J(s[0])}[] into {J(d[0])}[]'
            return f'ArrayStoreException: arraycopy: element type mismatch: can not cast one of the elements of {J(s[0])}[] to the type of the destination array, {J(d[0])}'
        d[1][dp + k] = e
    return 'ok'
n = same = 0; kinds = {}
for line in open(sys.argv[1]):
    bs, bd, same_arr, sp, dp, ln, out, after = line.rstrip('\n').split('\t'); n += 1
    s = parse(bs); d = s if same_arr == 'true' else parse(bd)
    got = copy(s, int(sp), d, int(dp), int(ln))
    ok = got == out and show(d) == after; same += ok
    if not ok and n - same < 4: print('DIFF', line.strip(), '| python:', got, show(d))
print(f'arraycopy calls {n:,}: Python equal (outcome and destination) {same:,}')
```

```text
arraycopy calls 30,000: Python equal (outcome and destination) 30,000
```

## 4. Timed: what a copy costs
`ArrTimed` times each copy many times, 5 rounds, and prints the median of rounds 3 to 5 in nanoseconds per copy. Not JMH; one machine; other programs may share it.

```java
import java.util.*;

// Copying arrays on this box: a loop, System.arraycopy, clone() and Arrays.copyOf, for 16 and 1,000,000 ints;
// then 1,000,000 references with and without the per-element type check, and an overlapping shift.
public class ArrTimed {
    static long sink;
    interface Job { void run(); }
    static double time(Job j, int reps) {
        double[] r = new double[5];
        for (int round = 0; round < 5; round++) { long t0 = System.nanoTime(); for (int i = 0; i < reps; i++) j.run(); r[round] = (System.nanoTime() - t0) / (double) reps; }
        double[] m = Arrays.copyOfRange(r, 2, 5); Arrays.sort(m); return m[1];
    }
    public static void main(String[] args) {
        for (int n : new int[]{16, 1_000_000}) {
            int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = i * 7; int[] d = new int[n]; int reps = n == 16 ? 2_000_000 : 400;
            double loop = time(() -> { for (int i = 0; i < a.length; i++) d[i] = a[i]; sink += d[n - 1]; }, reps);
            double ac = time(() -> { System.arraycopy(a, 0, d, 0, a.length); sink += d[n - 1]; }, reps);
            double cl = time(() -> { int[] c = a.clone(); sink += c[n - 1]; }, reps);
            double co = time(() -> { int[] c = Arrays.copyOf(a, a.length); sink += c[n - 1]; }, reps);
            System.out.printf("int[%,d]: loop %,.1f ns, System.arraycopy %,.1f ns, clone() %,.1f ns, Arrays.copyOf %,.1f ns (median of rounds 3-5)%n", n, loop, ac, cl, co);
        }
        int n = 1_000_000; String[] s = new String[n]; for (int i = 0; i < n; i++) s[i] = "v" + (i % 1000);
        Object[] o = new Object[n]; System.arraycopy(s, 0, o, 0, n); String[] ds = new String[n];
        double same = time(() -> { System.arraycopy(s, 0, ds, 0, n); sink += ds[n - 1].length(); }, 200);
        double check = time(() -> { System.arraycopy(o, 0, ds, 0, n); sink += ds[n - 1].length(); }, 200);
        System.out.printf("1,000,000 references: String[] -> String[] %,.0f ns, Object[] (all Strings) -> String[] with a check per element %,.0f ns%n", same, check);
        int[] big = new int[n + 1];
        double shift = time(() -> { System.arraycopy(big, 0, big, 1, n); sink += big[n]; }, 400);
        double apart = time(() -> { System.arraycopy(big, 1, big, 0, n); sink += big[0]; }, 400);
        System.out.printf("1,000,000 ints inside one array: shift right by 1 (copies backwards) %,.0f ns, shift left by 1 (forwards) %,.0f ns%n", shift, apart);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
int[16]: loop 4.1 ns, System.arraycopy 6.9 ns, clone() 13.6 ns, Arrays.copyOf 17.1 ns (median of rounds 3-5)
int[1,000,000]: loop 258,318.4 ns, System.arraycopy 239,791.3 ns, clone() 555,105.3 ns, Arrays.copyOf 550,084.2 ns (median of rounds 3-5)
1,000,000 references: String[] -> String[] 252,497 ns, Object[] (all Strings) -> String[] with a check per element 2,200,007 ns
1,000,000 ints inside one array: shift right by 1 (copies backwards) 134,970 ns, shift left by 1 (forwards) 132,480 ns
```

Ranges over 7 runs (ns per copy):

| Copy | 16 ints | 1,000,000 ints |
|---|---|---|
| a `for` loop into an existing array | 4.0–4.1 | 231,426–258,318 |
| `System.arraycopy` into an existing array | 6.6–6.9 | 229,592–242,642 |
| `clone()` (a new array) | 12.9–15.3 | 520,218–561,553 |
| `Arrays.copyOf` (a new array) | 11.8–17.1 | 497,160–550,084 |

| 1,000,000 references or ints | ns |
|---|---|
| `String[]` into `String[]` (no element checks) | 233,014–252,497 |
| `Object[]` (all strings) into `String[]` (a check per element) | 1,857,793–2,200,007 |
| one `int[]`, shift right by 1 (overlap, copied backwards) | 122,471–134,970 |
| one `int[]`, shift left by 1 (overlap, copied forwards) | 122,892–132,480 |

What it shows:
- **The loop kept up with `arraycopy`:** at a million ints the two were equal, and at 16 ints the loop was even faster (4.0–4.1 against 6.6–6.9 ns; `arraycopy` pays for its checks and a jump into a copy stub). The JIT turns a simple copy loop into a vectorized copy (from memory, C2 recognises the pattern; I did not look at the machine code). `arraycopy` is still the better choice: it is one line, it is safe for overlap, and it doesn't depend on the JIT recognising the loop.
- **`clone()` and `Arrays.copyOf` cost about twice as much at a million ints** because they also **allocate** a fresh 4 MB array, which the JVM must zero or at least take from fresh memory (my explanation, not measured further). For 16 ints the allocation is a few nanoseconds.
- **The per-element check is 8 to 9 times slower:** each element's class is loaded and compared with `String`. Copy between arrays of the same type when you can.
- **Overlap costs nothing extra:** shifting a million ints inside one array took 122,471–134,970 ns backwards and 122,892–132,480 ns forwards, faster than the two-array copy (probably because one 4 MB array is touched instead of two; my explanation).

## 5. Patterns in production practice
1. **Growing a buffer:** `buf = Arrays.copyOf(buf, newCapacity)` is how `ArrayList`, `StringBuilder` and `ByteArrayOutputStream` grow (Day 77, Day 93).
2. **Inserting or removing in the middle:** `System.arraycopy(a, i, a, i + 1, size - i)` to open a gap (right shift), `System.arraycopy(a, i + 1, a, i, size - i - 1)` to close one; then clear the freed slot (`a[--size] = null`) so the garbage collector can free the object.
3. **Defensive copies:** a class that takes or returns an array keeps its own copy (`this.items = items.clone()`), so callers can't change its state. For 2-D arrays, copy each row.
4. **Typed `toArray`:** `list.toArray(new String[0])` (or `toArray(String[]::new)`, JDK 11) gives the right runtime type; casting `(String[]) list.toArray()` throws `ClassCastException`.
5. **Ring buffers:** copying out a wrapped region takes two `arraycopy` calls: the tail, then the head.
6. **Same types for speed:** keep data in arrays of the exact type you copy into; an `Object[]` → `String[]` copy pays a check per element.
7. **Validate before a bulk copy** when a partial copy would leave inconsistent state (for example copying user-provided `Object[]` into a typed cache): check first, or copy into a fresh array and swap it in only on success.

## 6. Java built-ins used today, explained
| API | What it does |
|---|---|
| `System.arraycopy(src, srcPos, dest, destPos, length)` | native; the checks and copy rules of section 1 |
| `Arrays.copyOf(a, n)` | a new array of the **same runtime type**, length `n`, padded with `0`/`false`/`null`; `n < 0` → `NegativeArraySizeException` |
| `Arrays.copyOf(a, n, String[].class)` | the same with a chosen array type (elements must fit: per-element checks) |
| `Arrays.copyOfRange(a, from, to)` | a new array of length `to - from`; `to` may pass the end (padding); `from > to` → `IllegalArgumentException("from > to")`; `from < 0` or `from > length` → `ArrayIndexOutOfBoundsException` from `arraycopy` |
| `a.clone()` | a new array of the same type and length with the same elements (shallow); the return type is the array's type, no cast needed |
| `Arrays.fill(a, v)` | sets every element (or a range); used to clear |
| `List.toArray()` / `toArray(T[])` / `toArray(IntFunction)` | `Object[]`, or the given type |
| `java.lang.reflect.Array.newInstance(type, n)`, `get`, `set`, `getLength` | build and access an array whose type is known only at run time (my model uses them) |
| `Class.getComponentType()`, `isArray()`, `isPrimitive()`, `isAssignableFrom()`, `isInstance()` | the type questions `arraycopy` asks; note `isInstance(null)` is `false` |

## 7. Common mistakes
| Mistake | What happens | Fix |
|---|---|---|
| A forward loop to shift right inside one array | the first element is copied everywhere | `System.arraycopy`, or loop from the end |
| Assuming an `ArrayStoreException` left the destination untouched | earlier elements were already copied | check first, or copy into a fresh array |
| Treating `clone()` of a 2-D array as a deep copy | changing `h[0][0]` changes `g[0][0]` | clone each row |
| `(String[]) list.toArray()` | `ClassCastException`: it is an `Object[]` | `list.toArray(new String[0])` |
| Storing into an array returned by `Arrays.copyOf(objArrayVariable, n)` | `ArrayStoreException` if its runtime type is narrower | know the runtime type; pass `Object[].class` to get a real `Object[]` |
| `copyOfRange(a, from, to)` with `from > a.length` | "length -1 is negative": a confusing message | validate `from` yourself and say what is wrong |
| `srcPos + length > a.length` computed in `int` in your own checks | overflows to negative and passes | `length > a.length - srcPos` (after checking `srcPos >= 0`) or `Objects.checkFromIndexSize` |
| Forgetting to clear the freed slot after removing | the object can't be garbage collected (a memory leak) | `a[--size] = null` |
| Copying `Object[]` into `String[]` in a hot loop | a check per element: several times slower | keep the exact type |

## 8. Every-corner checklist
- [ ] `null` source or destination: `NullPointerException` with a `null` message, even when other arguments are wrong too.
- [ ] Not an array; primitive vs reference; two different primitive types: `ArrayStoreException`, before any index check.
- [ ] `srcPos < 0`, `destPos < 0`, `length < 0`, in that order; then the last source index, then the last destination index.
- [ ] `srcPos + length` near `Integer.MAX_VALUE`: no overflow, the message shows the real sum.
- [ ] `length == 0`: still checked; `srcPos == src.length` is allowed.
- [ ] Overlap both ways inside one array.
- [ ] Reference arrays: subtype source (no checks), supertype source (element checks, "element type mismatch"), unrelated source ("type mismatch"), `null` elements always fit, partial copy on failure.
- [ ] `copyOf`: shorter (truncates), longer (pads), same (clone), negative (`NegativeArraySizeException`), runtime type kept.
- [ ] `copyOfRange`: `to` past the end (pads), `from == to`, `from == length`, `from > length`, `from > to`, `from < 0`.
- [ ] `clone()` is shallow; `toArray()` is `Object[]`.

## 9. Interview questions with answers
1. **Is `System.arraycopy` safe when source and destination overlap?** Yes: the Javadoc says it behaves as if the source range were first copied to a temporary array. Shifting `{1,2,3,4,5}` right by 1 gives `{1,1,2,3,4}`.
2. **What does `clone()` do on an array?** A new array of the same runtime type and length with the same element values; for reference elements the same objects (shallow). An `int[][]` clone shares its rows.
3. **`Arrays.copyOf` vs `clone()` vs `arraycopy`?** `clone()` copies all, same length; `copyOf` can change the length (pad or truncate) and keeps the runtime type; `arraycopy` copies into an array you already have, any range.
4. **When does `arraycopy` throw `ArrayStoreException`?** When either argument isn't an array, when primitive types differ or one side is primitive, or, element by element, when a reference doesn't fit the destination's component type. In the last case the elements before it were already copied.
5. **Why can `String[]` → `Object[]` skip the checks but `Object[]` → `String[]` can't?** Every `String` is an `Object`; but an `Object[]` may hold anything.
6. **Which check wins when several arguments are wrong?** `null`, then types, then negative positions and length, then the last source index, then the last destination index.
7. **Why does the bound check use unsigned sums?** `srcPos + length` in signed `int` can overflow to a negative number and pass `> length`; as unsigned 32-bit numbers two non-negative `int`s can't overflow.
8. **Why does `list.toArray()` return `Object[]`, and how do you get a `String[]`?** Generics are erased, so the list doesn't know its element type at run time; pass an array (`new String[0]`) or a generator (`String[]::new`).
9. **Loop or `arraycopy`?** `arraycopy`: clearer, overlap-safe, and at least as fast (here the JIT made the loop equally fast, which you shouldn't rely on).
10. **What does `copyOfRange(a, 6, 6)` do on a 5-element array?** It throws `ArrayIndexOutOfBoundsException: arraycopy: length -1 is negative`, because the copy length is `min(5 - 6, 0) = -1`.

## 10. Scenario-based questions
1. **"After removing an item, our list shows the next item twice."** The shift-left `arraycopy` used the wrong length (`size - i` instead of `size - i - 1`) or the last slot wasn't cleared and `size` wasn't decreased. Write the three steps together and test removal at the start, middle and end.
2. **"Our insert shifts everything into a copy of the first element."** A forward loop shifting right in place. Use `arraycopy` or loop backwards.
3. **"An import failed halfway with `ArrayStoreException`, and the cache now holds half old and half new entries."** The partial copy. Copy into a fresh array and publish it only if the copy succeeded, or check the element types first.
4. **"Changing a cell in the undo snapshot changes the live board."** The snapshot was `board.clone()` on an `int[][]`: shallow. Clone each row.
5. **"`(String[]) names.toArray()` throws `ClassCastException`."** `toArray()` is `Object[]`; use `names.toArray(new String[0])`.
6. **"A report copy is slow; profiling shows `arraycopy`'s checked loop."** The data is in an `Object[]` copied into a `String[]`. Store it as `String[]` from the start.

## 11. Practice tasks and quick revision
**Practice:** [Day 118 practice problems](day-118-practice-problems.md): 12 problems (P01–P12) on the check order and messages, the unsigned bound check, overlap, the partial copy, `Arrays.copyOf` padding and truncation, `copyOfRange`'s errors, shallow vs deep `clone`, inserting and removing with shifts, a ring buffer copy-out, growing a buffer, the runtime type of a copy, and merging two sorted arrays with `arraycopy` for the leftovers.

**Quick revision:**
- Order: `null` → not an array → types → `srcPos`/`destPos`/`length` negative → last source → last destination; length 0 returns after the checks.
- Bounds use unsigned 32-bit sums: no overflow.
- Copy as if through a temporary: overlap is safe.
- Reference arrays with a narrower destination: per-element checks, `null` fits, **partial copy** before the exception.
- `copyOf` keeps the runtime type and pads; `copyOfRange` pads past the end but fails on `from > length`; `clone()` is shallow; `toArray()` is `Object[]`.
