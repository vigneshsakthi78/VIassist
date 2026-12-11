# Backend Day 120: How `Arrays.equals`, `Arrays.mismatch`, `Arrays.compare` and `Arrays.hashCode` Work Inside (all four are built on **one** helper, `mismatch`, which finds the first index where two arrays differ. For bytes, shorts, chars and ints it reads **8 bytes at a time** as one `long`, XORs the two words and counts trailing zero bits to find the first differing element. `equals` is "same length and no mismatch"; `compare` looks at the first mismatch with the element type's own `compare` (and for bytes that returns a **difference** like -255, not -1); a common prefix is decided by **length**. For `float` and `double`, "equal" means **same bits after making every NaN one NaN**, so `{NaN}` equals `{NaN}` but `{0.0}` doesn't equal `{-0.0}`. `hashCode` is `31 × result + element` starting from **1**)

**Goal:**
- Know every line that matters in `java.util.Arrays` and `jdk.internal.util.ArraysSupport` (JDK 21): `vectorizedMismatch`, the typed `mismatch` helpers, `equals`, `compare`, `compareUnsigned`, the range versions with `rangeCheck`, `hashCode` for every element type, and `deepEquals` / `deepHashCode`.
- Know the traps: `==` vs `equals` for `double` (NaN, -0.0); `compare` results that aren't -1/0/1; `{1,2}` vs `{1,2,3,4,5}` gives -3; `hashCode(long[]{-1})` equals `hashCode(long[]{0})`; `{0, 31}` and `{1, 0}` collide; arrays as `HashMap` keys or in `Object[]` use **identity**; `deepHashCode` on an array that contains itself overflows the stack.
- Know the costs on this box: `Arrays.equals(byte[])` reads 1,000,000 bytes in 28–32 µs, about 6.5–6.7 faster than a plain loop.
- Ready for: "How does `Arrays.equals` work?", "Why are arrays bad `HashMap` keys?", "What does `Arrays.compare` return?", "How would you compare two byte arrays fast?", "Why is `Arrays.equals(double[])` not `==`?".

**Run:** `javac CmpLab.java && java CmpLab` on JDK 21 (about 1.5 s: corners, word-step counts, 20,000 random pairs next to my rebuilt versions, then 11 planted bugs each re-running them). The timed part: `javac CmpLab.java CmpTimed.java && java CmpTimed` (about 9 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs (an Intel Xeon with AVX2 and AVX-512) that other programs may share.
- **The source of the rules:** I **read the JDK 21 source**, fetched from the OpenJDK `jdk21u` repository on GitHub: `java/util/Arrays.java` (`equals`, `mismatch`, `compare`, `compareUnsigned`, `hashCode`, `deepEquals0`, `deepHashCode`, `rangeCheck`) and `jdk/internal/util/ArraysSupport.java` (`vectorizedMismatch`, the typed `mismatch` helpers, `vectorizedHashCode`). Section 1 is shortened from them. What I say about the JIT's intrinsics (the machine code that replaces these methods) and about other languages is **from memory**.
- **My rebuilt versions** (in the lab) cover `byte[]` (with real 8-byte reads through a `VarHandle`), `int[]` (two ints packed into one `long`), `double[]` (the raw-bits fast path and the NaN fallback), `String[]` with nulls, `boolean[]` hashes and the deep versions. On 20,000 random pairs (lengths 0 to 39; values from pools full of edge cases: `MIN_VALUE`, -1, 0, three different quiet NaNs, a signalling NaN, ±0.0, ±∞) every answer equals the JDK's: `mismatch`, `equals`, `compare`, `compareUnsigned`, `hashCode`, plus a random **range** of each pair and nested arrays for `deepEquals` / `deepHashCode`.
- `CmpLab` printed the same output on 6 runs (md5 `80d610d0`), and the pasted output is a 7th.
- **Checked by a separate program:** `java CmpLab FILE` dumps 26,000 pairs of **all 9 element types** (also `short`, `char`, `long`, `float`, `boolean`, which my rebuild doesn't cover) with the real JDK's five answers. `xcheck.py` recomputes them in Python from the documented rules, using `struct` for float values and explicit 32-bit wrapping (section 3). To make sure it can disagree: without the NaN rule it differed on 4,529 pairs; with `Byte.compare` as -1/0/1 on 1,912; starting the hash at 0 on all 26,000.
- `CmpTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run, disclosed:**
  - One check line for `String[]` compared with a needlessly complicated condition (it also tried a `nullsFirst` comparator); I simplified it to `compare(a, b) != Arrays.compare(a, b)`. The counts didn't change.
  - The planted-bug header first said "each re-runs all 16,000 checks", but the run has 20,000 (the `boolean[]` hashes count too); it now says "all the random checks".
  - **A surprise, not a fix:** I expected `Arrays.hashCode(int[])` to beat a plain loop, because JDK 21 marks `vectorizedHashCode` as an intrinsic and the flag `UseVectorizedHashCodeIntrinsic` is `true` on this box. It didn't: both took about 0.8 ns an element. I ran once more with both intrinsics turned off (`-XX:-UseVectorizedHashCodeIntrinsic -XX:-UseVectorizedMismatchIntrinsic`): the hashes were the same speed again, and `Arrays.equals(byte[])` went from about 30 to 41 µs. So on this box, in this benchmark, the hash intrinsic made no visible difference. I don't know why for sure.
  - **Honest weak spot:** `TAIL_SKIPPED` (forgetting the last 1 to 3 bytes after the word loop) was caught by only 30 pairs: it needs a difference in exactly those positions of an array of 8 or more bytes.

**What you'll be able to do after this:**
- Explain how `Arrays.equals` and `mismatch` compare 8 bytes in one step, and write that loop yourself.
- Predict every return value of `compare`, `mismatch` and `hashCode`, including the float and byte corners.
- Choose the right tool for array keys, deep structures and fast byte comparison.

---

## 1. Simple explanation
**In one line:** `mismatch` finds the first place two arrays differ; `equals`, `compare` and the others are a few lines on top of it.

**Picture:** two long trains of numbered boxes. A slow inspector opens every box. A fast one weighs **eight boxes at a time**: if the eight weigh the same in both trains (bit for bit), he moves on; if not, a quick trick tells him which of the eight is different. `equals` asks "same number of boxes and no difference?". `compare` looks inside the first different box. If one train is just a shorter copy of the other, the shorter one comes first.

**The core, shortened from `ArraysSupport.java`:**
```java
// compare memory 8 bytes at a time; returns the first differing index, or ~tail (the bits of how many are left) if none
static int vectorizedMismatch(Object a, long aOffset, Object b, long bOffset, int length, int log2ArrayIndexScale) {
    int log2ValuesPerWidth = 3 - log2ArrayIndexScale;           // bytes: 8 per long, shorts/chars: 4, ints: 2
    int wi = 0;
    for (; wi < length >> log2ValuesPerWidth; wi++) {
        long bi = ((long) wi) << 3;
        long av = U.getLongUnaligned(a, aOffset + bi), bv = U.getLongUnaligned(b, bOffset + bi);
        if (av != bv) {
            long x = av ^ bv;                                   // 1-bits exactly where they differ
            int o = BIG_ENDIAN ? Long.numberOfLeadingZeros(x) >> (3 + log2ArrayIndexScale)
                               : Long.numberOfTrailingZeros(x) >> (3 + log2ArrayIndexScale);   // which element inside the word
            return (wi << log2ValuesPerWidth) + o;
        }
    }
    int tail = length - (wi << log2ValuesPerWidth);
    // bytes and chars/shorts: one more 4-byte step if at least 4 bytes are left (same XOR trick)
    return ~tail;                                               // no difference; the caller checks the last few elements itself
}
static int mismatch(int[] a, int[] b, int length) {
    int i = 0;
    if (length > 1) {
        if (a[0] != b[0]) return 0;                             // a quick first check
        i = vectorizedMismatch(a, INT_BASE, b, INT_BASE, length, 2);
        if (i >= 0) return i;
        i = length - ~i;                                        // where the unchecked tail starts
    }
    for (; i < length; i++) if (a[i] != b[i]) return i;
    return -1;
}
```

**And `Arrays.java` on top of it:**
```text
mismatch(a, b)       len = min lengths; i = mismatch(a, b, len); if no difference and lengths differ -> len; else i (or -1)
equals(a, b)         same reference -> true; a null -> false; lengths differ -> false; else mismatch(a, b, length) < 0
compare(a, b)        same -> 0; null first (-1 / 1); i = mismatch over the shorter length;
                     i >= 0 -> Type.compare(a[i], b[i]); else a.length - b.length
compareUnsigned      the same with Byte/Short/Integer/Long.compareUnsigned (byte, short, int, long only)
float / double       mismatch first compares RAW bits (fast); at a difference where BOTH are NaN it falls back to
                     floatToIntBits / doubleToLongBits (all NaNs equal) for the rest
hashCode(a)          null -> 0; result = 1; for each e: result = 31 * result + hash(e)
                     hash(e): byte/short/char/int -> e; long -> (int)(e ^ (e >>> 32)); boolean -> 1231 / 1237;
                     float -> floatToIntBits(e); double -> fold doubleToLongBits(e) like a long; Object -> e.hashCode() or 0
deepEquals / deepHashCode   recurse into Object[] and use the typed equals / hashCode for primitive arrays
range versions       rangeCheck(length, from, to) for both arrays, then the same on (from, to - from)
```

**What each `Type.compare` returns** (this is where the numbers come from):

| Element | `compare(x, y)` returns | `compareUnsigned` |
|---|---|---|
| `byte`, `short` | `x - y` (e.g. -255 to 255 for bytes) | `toUnsignedInt(x) - toUnsignedInt(y)` |
| `char` | `x - y` | not offered |
| `int`, `long` | -1, 0 or 1 | -1, 0 or 1 |
| `float`, `double` | -1, 0 or 1; `-0.0 < 0.0`; NaN above everything, equal to itself | not offered |
| `boolean` | `true` > `false`: 1 or -1 | not offered |
| `Object` (`Comparable`) | `compareTo`, nulls first | not offered |

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Mismatch index** | the first index where two arrays differ; -1 if none; the shorter length if one is a prefix of the other |
| **Lexicographic order** | dictionary order: compare at the first difference; if none, the shorter comes first |
| **Word** | 8 bytes read as one `long` |
| **Unaligned read** | reading 8 bytes that may start at any address, not only a multiple of 8 |
| **XOR (`^`)** | 1 where two bits differ, 0 where they're the same |
| **`numberOfTrailingZeros`** | how many 0-bits from the lowest bit up; on a little-endian CPU the lowest bits of the word are the **first** bytes of the array |
| **Little-endian** | the first byte in memory is the lowest byte of the number (x86, ARM as normally used) |
| **Intrinsic** | a method the JIT replaces with hand-written machine code (here: SIMD instructions that compare 32 or 64 bytes at once, from memory) |
| **SIMD / vector instructions** | one CPU instruction working on many values (AVX2: 32 bytes) |
| **Raw bits vs canonical bits** | `doubleToRawLongBits` keeps the exact NaN pattern; `doubleToLongBits` turns every NaN into `0x7ff8000000000000` |
| **NaN payload** | the spare bits of a NaN; many different bit patterns all mean "not a number" |
| **Signed zero** | `0.0` and `-0.0` are equal for `==` but have different bits |
| **Polynomial hash** | `h = 31·h + e` for each element: `1·31^n + e0·31^(n-1) + … + e(n-1)`, wrapped to 32 bits |
| **Identity hash / identity equality** | `Object.hashCode` / `==`: what an array uses for its **own** `hashCode()` and `equals()` |

## 3. The program: the four methods rebuilt, next to the JDK's
```java
import java.io.*; import java.lang.invoke.*; import java.nio.ByteOrder; import java.util.*;
// Backend Day 120: Arrays.equals, mismatch, compare and hashCode rebuilt from the JDK 21 source, next to the real ones.
public class CmpLab {
    enum Bug { NONE, WORD_LEADING_ZEROS, TAIL_SKIPPED, PREFIX_NOT_LENGTH, FLOAT_RAW_BITS, FLOAT_EQ_OPERATOR, COMPARE_SIGNED_FOR_UNSIGNED,
               COMPARE_SUBTRACT_INT, HASH_START_ZERO, HASH_DOUBLE_LOW_HALF, HASH_BOOLEAN_1_0, DEEP_SHALLOW }
    static Bug BUG = Bug.NONE;
    static long steps;                                                       // word or element comparisons made by my mismatch
    static final VarHandle LONGS = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);   // 8 bytes of a byte[] as one long
    static final VarHandle INTS = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);

    // ---------- byte[]: ArraysSupport.mismatch + vectorizedMismatch, 8 bytes at a time ----------
    static int mismatch(byte[] a, byte[] b, int length) {
        int i = 0;
        if (length > 7) {
            if (a[0] != b[0]) { steps++; return 0; }                         // the JDK checks the first element before the word loop
            int wi = 0;
            for (; wi < length >> 3; wi++) {
                steps++; long av = (long) LONGS.get(a, wi << 3), bv = (long) LONGS.get(b, wi << 3);
                if (av != bv) {                                              // the lowest differing byte is the first one (little-endian)
                    long x = av ^ bv;
                    return (wi << 3) + (BUG == Bug.WORD_LEADING_ZEROS ? Long.numberOfLeadingZeros(x) >> 3 : Long.numberOfTrailingZeros(x) >> 3);
                }
            }
            int tail = length - (wi << 3);
            if (tail >= 4) {                                                 // then one int-width step
                steps++; int av = (int) INTS.get(a, wi << 3), bv = (int) INTS.get(b, wi << 3);
                if (av != bv) return (wi << 3) + (Integer.numberOfTrailingZeros(av ^ bv) >> 3);
                tail -= 4;
            }
            if (BUG == Bug.TAIL_SKIPPED) return -1;
            i = length - tail;
        }
        for (; i < length; i++) { steps++; if (a[i] != b[i]) return i; }    // the last 0-3 bytes (or a short array) one by one
        return -1;
    }
    static int mismatch(byte[] a, byte[] b) {
        int len = Math.min(a.length, b.length); if (a == b) return -1;
        int i = mismatch(a, b, len);
        return (i < 0 && a.length != b.length) ? (BUG == Bug.PREFIX_NOT_LENGTH ? -1 : len) : i;   // one is a prefix of the other
    }
    static boolean equals(byte[] a, byte[] b) { if (a == b) return true; if (a == null || b == null) return false; return a.length == b.length && mismatch(a, b, a.length) < 0; }
    static int compare(byte[] a, byte[] b) {
        if (a == b) return 0; if (a == null || b == null) return a == null ? -1 : 1;
        int i = mismatch(a, b, Math.min(a.length, b.length));
        return i >= 0 ? Byte.compare(a[i], b[i]) : a.length - b.length;     // Byte.compare is x - y: anything from -255 to 255
    }
    static int compareUnsigned(byte[] a, byte[] b) {
        if (a == b) return 0; if (a == null || b == null) return a == null ? -1 : 1;
        int i = mismatch(a, b, Math.min(a.length, b.length));
        if (i < 0) return a.length - b.length;
        return BUG == Bug.COMPARE_SIGNED_FOR_UNSIGNED ? a[i] - b[i] : (a[i] & 0xff) - (b[i] & 0xff);
    }
    static int hashCode(byte[] a) { if (a == null) return 0; int r = BUG == Bug.HASH_START_ZERO ? 0 : 1; for (byte e : a) r = 31 * r + e; return r; }

    // ---------- int[]: two ints per 64-bit word ----------
    static int mismatch(int[] a, int[] b, int length) {
        int i = 0;
        if (length > 1) {
            if (a[0] != b[0]) { steps++; return 0; }
            int wi = 0;
            for (; wi < length >> 1; wi++) {
                steps++; long av = (a[2 * wi] & 0xffffffffL) | ((long) a[2 * wi + 1] << 32), bv = (b[2 * wi] & 0xffffffffL) | ((long) b[2 * wi + 1] << 32);
                if (av != bv) return 2 * wi + (Long.numberOfTrailingZeros(av ^ bv) >> 5);
            }
            i = 2 * wi;
        }
        for (; i < length; i++) { steps++; if (a[i] != b[i]) return i; }
        return -1;
    }
    static int mismatch(int[] a, int[] b) { int len = Math.min(a.length, b.length); int i = mismatch(a, b, len); return (i < 0 && a.length != b.length) ? len : i; }
    static boolean equals(int[] a, int[] b) { return a == b || (a != null && b != null && a.length == b.length && mismatch(a, b, a.length) < 0); }
    static int compare(int[] a, int[] b) {
        if (a == b) return 0; if (a == null || b == null) return a == null ? -1 : 1;
        int i = mismatch(a, b, Math.min(a.length, b.length));
        if (i < 0) return a.length - b.length;
        return BUG == Bug.COMPARE_SUBTRACT_INT ? a[i] - b[i] : Integer.compare(a[i], b[i]);
    }
    static int compareUnsigned(int[] a, int[] b) {
        int i = mismatch(a, b, Math.min(a.length, b.length));
        return i >= 0 ? Integer.compareUnsigned(a[i], b[i]) : a.length - b.length;
    }
    static int hashCode(int[] a) { if (a == null) return 0; int r = BUG == Bug.HASH_START_ZERO ? 0 : 1; for (int e : a) r = 31 * r + e; return r; }

    // ---------- double[]: raw bits first, then the NaN rule ----------
    static int mismatch(double[] a, double[] b, int length) {
        if (length == 0) return -1;
        int i = 0;
        if (BUG == Bug.FLOAT_EQ_OPERATOR) { for (; i < length; i++) if (a[i] != b[i]) return i; return -1; }
        while (i < length && Double.doubleToRawLongBits(a[i]) == Double.doubleToRawLongBits(b[i])) { steps++; i++; }   // the fast path compares raw bits
        if (i == length) return -1;
        if (BUG == Bug.FLOAT_RAW_BITS || !Double.isNaN(a[i]) || !Double.isNaN(b[i])) return i;
        for (i++; i < length; i++) { steps++; if (Double.doubleToLongBits(a[i]) != Double.doubleToLongBits(b[i])) return i; }   // two different NaNs: slow path, every NaN is one NaN
        return -1;
    }
    static int mismatch(double[] a, double[] b) { int len = Math.min(a.length, b.length); int i = mismatch(a, b, len); return (i < 0 && a.length != b.length) ? len : i; }
    static boolean equals(double[] a, double[] b) { return a == b || (a != null && b != null && a.length == b.length && mismatch(a, b, a.length) < 0); }
    static int compare(double[] a, double[] b) { int i = mismatch(a, b, Math.min(a.length, b.length)); return i >= 0 ? Double.compare(a[i], b[i]) : a.length - b.length; }
    static int hashCode(double[] a) {
        if (a == null) return 0; int r = BUG == Bug.HASH_START_ZERO ? 0 : 1;
        for (double e : a) { long bits = Double.doubleToLongBits(e); r = 31 * r + (BUG == Bug.HASH_DOUBLE_LOW_HALF ? (int) bits : (int) (bits ^ (bits >>> 32))); }
        return r;
    }
    static int hashCode(boolean[] a) { if (a == null) return 0; int r = 1; for (boolean e : a) r = 31 * r + (BUG == Bug.HASH_BOOLEAN_1_0 ? (e ? 1 : 0) : (e ? 1231 : 1237)); return r; }

    // ---------- Object[] (here String[] with nulls) and the deep versions ----------
    static int mismatch(String[] a, String[] b) { int len = Math.min(a.length, b.length); for (int i = 0; i < len; i++) if (!Objects.equals(a[i], b[i])) return i; return a.length != b.length ? len : -1; }
    static int compare(String[] a, String[] b) {
        int len = Math.min(a.length, b.length);
        for (int i = 0; i < len; i++) { String x = a[i], y = b[i]; if (x != y) { if (x == null || y == null) return x == null ? -1 : 1; int v = x.compareTo(y); if (v != 0) return v; } }
        return a.length - b.length;
    }
    static int hashCode(Object[] a) { if (a == null) return 0; int r = BUG == Bug.HASH_START_ZERO ? 0 : 1; for (Object e : a) r = 31 * r + (e == null ? 0 : e.hashCode()); return r; }
    static boolean deepEquals(Object[] a, Object[] b) {
        if (a == b) return true; if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            Object x = a[i], y = b[i]; if (x == y) continue; if (x == null || y == null) return false;
            boolean eq;
            if (BUG == Bug.DEEP_SHALLOW) eq = x.equals(y);
            else if (x instanceof Object[] p && y instanceof Object[] q) eq = deepEquals(p, q);
            else if (x instanceof int[] p && y instanceof int[] q) eq = Arrays.equals(p, q);
            else if (x instanceof double[] p && y instanceof double[] q) eq = Arrays.equals(p, q);
            else eq = x.equals(y);
            if (!eq) return false;
        }
        return true;
    }
    static int deepHashCode(Object[] a) {
        if (a == null) return 0; int r = 1;
        for (Object e : a) r = 31 * r + (e == null ? 0 : BUG == Bug.DEEP_SHALLOW ? e.hashCode() : e instanceof Object[] o ? deepHashCode(o) : e instanceof int[] p ? Arrays.hashCode(p) : e instanceof double[] d ? Arrays.hashCode(d) : e.hashCode());
        return r;
    }

    // ---------- random inputs ----------
    static final int[] IPOOL = {Integer.MIN_VALUE, -1, 0, 1, 2, 31, Integer.MAX_VALUE, -2};
    static final long[] DBITS = {0L, 0x8000000000000000L, 0x7ff8000000000000L, 0x7ff8000000000001L, 0xfff8000000000000L, 0x7ff0000000000001L, 0x7ff0000000000000L,
                                 0xfff0000000000000L, Double.doubleToLongBits(1.5), Double.doubleToLongBits(-2.25), 1L};   // 0.0, -0.0, three quiet NaNs, a signalling NaN, +-Inf, ...
    static final long[] LPOOL = {Long.MIN_VALUE, -1L, 0L, 1L, 0xffffffffL, 0x100000000L, Long.MAX_VALUE, -4294967296L};
    static final String[] SPOOL = {null, "", "a", "b", "ab", "B", "ba"};
    static int len(Random r) { return r.nextInt(10) < 7 ? r.nextInt(12) : r.nextInt(40); }
    static int[] shape(Random r, int na) {                                   // how b is made from a: kind, length
        int k = r.nextInt(100); if (k < 40) return new int[]{0, na}; if (k < 55) return new int[]{1, r.nextInt(na + 1)}; if (k < 70) return new int[]{2, na + 1 + r.nextInt(4)};
        if (k < 85) return new int[]{3, na}; return new int[]{4, len(r)};
    }
    interface Elem { long pick(Random r); }
    static long[][] pair(Random r, Elem e) {                                 // as raw bit patterns; kind 3 = equal values, maybe another NaN or zero spelling
        long[] a = new long[len(r)]; for (int i = 0; i < a.length; i++) a[i] = e.pick(r);
        int[] s = shape(r, a.length); long[] b = new long[s[1]];
        for (int i = 0; i < b.length; i++) b[i] = s[0] == 4 || i >= a.length ? e.pick(r) : a[i];
        if (s[0] == 0) for (int m = r.nextInt(3); m > 0 && b.length > 0; m--) b[r.nextInt(b.length)] = e.pick(r);
        if (s[0] == 3) for (int i = 0; i < b.length; i++) if (r.nextInt(3) == 0) { long x = b[i]; if (x == 0x7ff8000000000000L) b[i] = 0x7ff8000000000001L; else if (x == 0x7fc00000L) b[i] = 0x7fc00001L; }
        return new long[][]{a, b};
    }
    static String bits(long[] a) { StringJoiner j = new StringJoiner(","); for (long x : a) j.add(Long.toString(x)); return j.toString(); }
    static String strs(String[] a) { StringJoiner j = new StringJoiner(","); for (String x : a) j.add(x == null ? "~" : "s:" + x); return j.toString(); }

    // ---------- the checks: mine vs the JDK on 4,000 pairs of each type; every JDK answer of all 9 types dumped for Python ----------
    static long[] checks(boolean print, PrintWriter dump) {
        Random r = new Random(120); long cases = 0, differ = 0, rangeDiffer = 0, deepDiffer = 0;
        for (int n = 0; n < 4000; n++) {
            long[][] p = pair(r, x -> x.nextInt(3) == 0 ? x.nextInt(256) - 128 : new long[]{-128, -1, 0, 1, 127, 2}[x.nextInt(6)]);
            byte[] a = new byte[p[0].length], b = new byte[p[1].length]; for (int i = 0; i < a.length; i++) a[i] = (byte) p[0][i]; for (int i = 0; i < b.length; i++) b[i] = (byte) p[1][i];
            cases++; if (mismatch(a, b) != Arrays.mismatch(a, b) || equals(a, b) != Arrays.equals(a, b) || compare(a, b) != Arrays.compare(a, b) || compareUnsigned(a, b) != Arrays.compareUnsigned(a, b) || hashCode(a) != Arrays.hashCode(a)) differ++;
            if (a.length > 0 && b.length > 0) {                               // a range of each, checked as whole copies
                int af = r.nextInt(a.length), at = af + r.nextInt(a.length - af + 1), bf = r.nextInt(b.length), bt = bf + r.nextInt(b.length - bf + 1);
                byte[] ca = Arrays.copyOfRange(a, af, at), cb = Arrays.copyOfRange(b, bf, bt);
                if (Arrays.equals(a, af, at, b, bf, bt) != equals(ca, cb) || Arrays.mismatch(a, af, at, b, bf, bt) != mismatch(ca, cb) || Arrays.compare(a, af, at, b, bf, bt) != compare(ca, cb)) rangeDiffer++;
            }
            if (dump != null) dump.println("B|" + bits(p[0]) + "|" + bits(p[1]) + "|" + Arrays.mismatch(a, b) + "|" + Arrays.equals(a, b) + "|" + Arrays.compare(a, b) + "|" + Arrays.compareUnsigned(a, b) + "|" + Arrays.hashCode(a));
        }
        for (int n = 0; n < 4000; n++) {
            long[][] p = pair(r, x -> x.nextInt(3) == 0 ? x.nextInt() : IPOOL[x.nextInt(IPOOL.length)]);
            int[] a = Arrays.stream(p[0]).mapToInt(x -> (int) x).toArray(), b = Arrays.stream(p[1]).mapToInt(x -> (int) x).toArray();
            cases++; if (mismatch(a, b) != Arrays.mismatch(a, b) || equals(a, b) != Arrays.equals(a, b) || compare(a, b) != Arrays.compare(a, b) || compareUnsigned(a, b) != Arrays.compareUnsigned(a, b) || hashCode(a) != Arrays.hashCode(a)) differ++;
            if (dump != null) dump.println("I|" + bits(p[0]) + "|" + bits(p[1]) + "|" + Arrays.mismatch(a, b) + "|" + Arrays.equals(a, b) + "|" + Arrays.compare(a, b) + "|" + Arrays.compareUnsigned(a, b) + "|" + Arrays.hashCode(a));
        }
        for (int n = 0; n < 4000; n++) {
            long[][] p = pair(r, x -> DBITS[x.nextInt(DBITS.length)]);
            double[] a = Arrays.stream(p[0]).mapToDouble(Double::longBitsToDouble).toArray(), b = Arrays.stream(p[1]).mapToDouble(Double::longBitsToDouble).toArray();
            cases++; if (mismatch(a, b) != Arrays.mismatch(a, b) || equals(a, b) != Arrays.equals(a, b) || compare(a, b) != Arrays.compare(a, b) || hashCode(a) != Arrays.hashCode(a)) differ++;
            if (dump != null) dump.println("D|" + bits(p[0]) + "|" + bits(p[1]) + "|" + Arrays.mismatch(a, b) + "|" + Arrays.equals(a, b) + "|" + Arrays.compare(a, b) + "|-|" + Arrays.hashCode(a));
        }
        for (int n = 0; n < 4000; n++) {
            long[][] p = pair(r, x -> x.nextInt(4));
            String[] a = Arrays.stream(p[0]).mapToObj(x -> SPOOL[(int) x]).toArray(String[]::new), b = Arrays.stream(p[1]).mapToObj(x -> SPOOL[(int) x + 3]).toArray(String[]::new);
            if (r.nextBoolean()) b = a.clone();
            cases++; if (mismatch(a, b) != Arrays.mismatch(a, b) || Arrays.equals(a, b) != (a.length == b.length && mismatch(a, b) < 0) || compare(a, b) != Arrays.compare(a, b) || hashCode(a) != Arrays.hashCode(a)) differ++;
            if (dump != null) dump.println("S|" + strs(a) + "|" + strs(b) + "|" + Arrays.mismatch(a, b) + "|" + Arrays.equals(a, b) + "|" + Arrays.compare(a, b) + "|-|" + Arrays.hashCode(a));
            boolean[] z = new boolean[a.length]; for (int i = 0; i < z.length; i++) z[i] = (p[0][i] & 1) == 1;
            cases++; if (hashCode(z) != Arrays.hashCode(z)) differ++;
            Object[] da = {a.clone(), p[0].length > 0 ? new int[]{(int) p[0][0]} : new double[]{-0.0}, new Object[]{a.length > 1 ? a[1] : null}};
            Object[] db = {b.clone(), p[1].length > 0 ? new int[]{(int) p[1][0]} : new double[]{-0.0}, new Object[]{b.length > 1 ? b[1] : null}};
            if (deepEquals(da, db) != Arrays.deepEquals(da, db) || deepHashCode(da) != Arrays.deepHashCode(da)) deepDiffer++;
        }
        if (dump != null) {                                                   // the other five types: JDK answers only, for Python
            for (int n = 0; n < 2000; n++) {
                long[][] p = pair(r, x -> new long[]{-32768, -1, 0, 1, 32767, 255, -256}[x.nextInt(7)]);
                short[] a = new short[p[0].length], b = new short[p[1].length]; for (int i = 0; i < a.length; i++) a[i] = (short) p[0][i]; for (int i = 0; i < b.length; i++) b[i] = (short) p[1][i];
                dump.println("H|" + bits(p[0]) + "|" + bits(p[1]) + "|" + Arrays.mismatch(a, b) + "|" + Arrays.equals(a, b) + "|" + Arrays.compare(a, b) + "|" + Arrays.compareUnsigned(a, b) + "|" + Arrays.hashCode(a));
                long[][] q = pair(r, x -> new long[]{0, 'a', 'B', 0xffff, 0x8000, 0xe9}[x.nextInt(6)]);
                char[] c = new char[q[0].length], d = new char[q[1].length]; for (int i = 0; i < c.length; i++) c[i] = (char) q[0][i]; for (int i = 0; i < d.length; i++) d[i] = (char) q[1][i];
                dump.println("C|" + bits(q[0]) + "|" + bits(q[1]) + "|" + Arrays.mismatch(c, d) + "|" + Arrays.equals(c, d) + "|" + Arrays.compare(c, d) + "|-|" + Arrays.hashCode(c));
                long[][] l = pair(r, x -> x.nextInt(4) == 0 ? x.nextLong() : LPOOL[x.nextInt(LPOOL.length)]);
                dump.println("L|" + bits(l[0]) + "|" + bits(l[1]) + "|" + Arrays.mismatch(l[0], l[1]) + "|" + Arrays.equals(l[0], l[1]) + "|" + Arrays.compare(l[0], l[1]) + "|" + Arrays.compareUnsigned(l[0], l[1]) + "|" + Arrays.hashCode(l[0]));
                long[][] f = pair(r, x -> new long[]{0, 0x80000000L, 0x7fc00000L, 0x7fc00001L, 0xffc00000L, 0x7f800001L, 0x7f800000L, 0xff800000L, Float.floatToIntBits(1.5f), 1}[x.nextInt(10)]);
                float[] fa = new float[f[0].length], fb = new float[f[1].length]; for (int i = 0; i < fa.length; i++) fa[i] = Float.intBitsToFloat((int) f[0][i]); for (int i = 0; i < fb.length; i++) fb[i] = Float.intBitsToFloat((int) f[1][i]);
                dump.println("F|" + bits(f[0]) + "|" + bits(f[1]) + "|" + Arrays.mismatch(fa, fb) + "|" + Arrays.equals(fa, fb) + "|" + Arrays.compare(fa, fb) + "|-|" + Arrays.hashCode(fa));
                long[][] z = pair(r, x -> x.nextInt(2));
                boolean[] za = new boolean[z[0].length], zb = new boolean[z[1].length]; for (int i = 0; i < za.length; i++) za[i] = z[0][i] == 1; for (int i = 0; i < zb.length; i++) zb[i] = z[1][i] == 1;
                dump.println("Z|" + bits(z[0]) + "|" + bits(z[1]) + "|" + Arrays.mismatch(za, zb) + "|" + Arrays.equals(za, zb) + "|" + Arrays.compare(za, zb) + "|-|" + Arrays.hashCode(za));
            }
        }
        if (print) System.out.printf("%,d random pairs (byte, int, double, String, boolean): mine differs from the JDK on %d; ranges differ on %d; deepEquals/deepHashCode differ on %d%n", cases, differ, rangeDiffer, deepDiffer);
        return new long[]{differ, rangeDiffer, deepDiffer};
    }
    static String ex(Runnable x) { try { x.run(); return "no exception"; } catch (Throwable t) { return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage()); } }

    public static void main(String[] args) throws Exception {
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        if (args.length > 1) { BUG = Bug.valueOf(args[1]); checks(false, dump); dump.close(); System.out.println("dumped with " + BUG); return; }
        System.out.println("== equals is not ==, for doubles ==");
        double nan2 = Double.longBitsToDouble(0x7ff8000000000001L);
        System.out.println("  NaN == NaN: " + (Double.NaN == Double.NaN) + "; Arrays.equals({NaN}, {NaN}): " + Arrays.equals(new double[]{Double.NaN}, new double[]{Double.NaN}) + "; with another NaN payload: " + Arrays.equals(new double[]{Double.NaN}, new double[]{nan2}));
        System.out.println("  0.0 == -0.0: " + (0.0 == -0.0) + "; Arrays.equals({0.0}, {-0.0}): " + Arrays.equals(new double[]{0.0}, new double[]{-0.0}) + "; Arrays.compare: " + Arrays.compare(new double[]{0.0}, new double[]{-0.0}) + "; hashCodes " + Arrays.hashCode(new double[]{0.0}) + " and " + Arrays.hashCode(new double[]{-0.0}));
        System.out.println("== compare: what number comes back ==");
        System.out.println("  byte {-128} vs {127}: compare " + Arrays.compare(new byte[]{-128}, new byte[]{127}) + ", compareUnsigned " + Arrays.compareUnsigned(new byte[]{-128}, new byte[]{127}));
        System.out.println("  int {MIN_VALUE} vs {1}: compare " + Arrays.compare(new int[]{Integer.MIN_VALUE}, new int[]{1}) + " (but MIN_VALUE - 1 = " + (Integer.MIN_VALUE - 1) + "), compareUnsigned " + Arrays.compareUnsigned(new int[]{Integer.MIN_VALUE}, new int[]{1}));
        System.out.println("  {1,2} vs {1,2,3,4,5}: compare " + Arrays.compare(new int[]{1, 2}, new int[]{1, 2, 3, 4, 5}) + ", mismatch " + Arrays.mismatch(new int[]{1, 2}, new int[]{1, 2, 3, 4, 5}) + "; equal arrays: mismatch " + Arrays.mismatch(new int[]{7}, new int[]{7}));
        System.out.println("  char {'a'} vs {'B'}: " + Arrays.compare(new char[]{'a'}, new char[]{'B'}) + "; boolean {true} vs {false}: " + Arrays.compare(new boolean[]{true}, new boolean[]{false}) + "; String {null} vs {\"a\"}: " + Arrays.compare(new String[]{null}, new String[]{"a"}) + "; {\"b\"} vs {\"ab\"}: " + Arrays.compare(new String[]{"b"}, new String[]{"ab"}));
        System.out.println("  null vs {}: compare " + Arrays.compare((int[]) null, new int[0]) + ", equals " + Arrays.equals((int[]) null, new int[0]) + ", equals(null, null) " + Arrays.equals((int[]) null, (int[]) null) + ", mismatch: " + ex(() -> Arrays.mismatch((int[]) null, new int[0])));
        System.out.println("== hashCode ==");
        System.out.println("  null " + Arrays.hashCode((int[]) null) + ", {} " + Arrays.hashCode(new int[0]) + ", {0} " + Arrays.hashCode(new int[]{0}) + ", {0, 31} " + Arrays.hashCode(new int[]{0, 31}) + ", {1, 0} " + Arrays.hashCode(new int[]{1, 0}) + "  <- a collision");
        System.out.println("  Integer[]{1,2,3} " + Arrays.hashCode(new Integer[]{1, 2, 3}) + " = List.of(1,2,3).hashCode() " + List.of(1, 2, 3).hashCode() + "; long {-1} " + Arrays.hashCode(new long[]{-1}) + " = long {0} " + Arrays.hashCode(new long[]{0}) + "; boolean {true} " + Arrays.hashCode(new boolean[]{true}) + ", {false} " + Arrays.hashCode(new boolean[]{false}));
        System.out.println("  byte {-1, 2} " + Arrays.hashCode(new byte[]{-1, 2}) + " (signed bytes), char {'a','b'} " + Arrays.hashCode(new char[]{'a', 'b'}) + " vs \"ab\".hashCode() " + "ab".hashCode());
        System.out.println("== deep versions ==");
        Object[] x1 = {new int[]{1, 2}, "k"}, x2 = {new int[]{1, 2}, "k"};
        System.out.println("  equals " + Arrays.equals(x1, x2) + ", deepEquals " + Arrays.deepEquals(x1, x2) + "; hashCode equal? " + (Arrays.hashCode(x1) == Arrays.hashCode(x2)) + ", deepHashCode equal? " + (Arrays.deepHashCode(x1) == Arrays.deepHashCode(x2)));
        Object[] self = new Object[1]; self[0] = self; Object[] self2 = new Object[1]; self2[0] = self2;
        System.out.println("  an array that contains itself: deepHashCode -> " + ex(() -> Arrays.deepHashCode(self)) + "; deepEquals(a, a) " + Arrays.deepEquals(self, self) + "; deepEquals(a, b) -> " + ex(() -> Arrays.deepEquals(self, self2)) + "; hashCode -> " + ex(() -> Arrays.hashCode(self)));
        System.out.println("== ranges ==");
        int[] ra = {9, 1, 2, 3}, rb = {1, 2, 3, 8};
        System.out.println("  equals(a,1,4, b,0,3) " + Arrays.equals(ra, 1, 4, rb, 0, 3) + "; mismatch(a,0,4, b,0,4) " + Arrays.mismatch(ra, 0, 4, rb, 0, 4) + "; compare(a,1,3, b,0,3) " + Arrays.compare(ra, 1, 3, rb, 0, 3));
        System.out.println("  from > to: " + ex(() -> Arrays.equals(ra, 3, 1, rb, 0, 1)) + "; to > length: " + ex(() -> Arrays.equals(ra, 0, 5, rb, 0, 1)) + "; from < 0: " + ex(() -> Arrays.mismatch(ra, -1, 2, rb, 0, 1)));
        System.out.println("== word steps: my mismatch on two equal arrays ==");
        for (int n : new int[]{7, 8, 12, 13, 1000}) { byte[] a = new byte[n]; steps = 0; mismatch(a, a.clone()); long s1 = steps; int[] ia = new int[n]; steps = 0; mismatch(ia, ia.clone()); System.out.printf("  %,5d elements: byte[] %,d steps, int[] %,d steps%n", n, s1, steps); }
        long[] ok = checks(true, dump); if (dump != null) dump.close();
        System.out.println("== planted bugs (each re-runs all the random checks) ==");
        int caught = 0; String[] names = {"pairs differ", "ranges differ", "deep differ"};
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; BUG = b; long[] c = checks(false, null); StringBuilder sb = new StringBuilder();
            for (int i = 0; i < c.length; i++) if (c[i] != 0) sb.append(sb.length() > 0 ? ", " : "").append(names[i]).append(' ').append(c[i]);
            if (sb.length() > 0) caught++;
            System.out.printf("  %-28s %s%n", b, sb.length() > 0 ? sb : "nothing");
        }
        BUG = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== equals is not ==, for doubles ==
  NaN == NaN: false; Arrays.equals({NaN}, {NaN}): true; with another NaN payload: true
  0.0 == -0.0: true; Arrays.equals({0.0}, {-0.0}): false; Arrays.compare: 1; hashCodes 31 and -2147483617
== compare: what number comes back ==
  byte {-128} vs {127}: compare -255, compareUnsigned 1
  int {MIN_VALUE} vs {1}: compare -1 (but MIN_VALUE - 1 = 2147483647), compareUnsigned 1
  {1,2} vs {1,2,3,4,5}: compare -3, mismatch 2; equal arrays: mismatch -1
  char {'a'} vs {'B'}: 31; boolean {true} vs {false}: 1; String {null} vs {"a"}: -1; {"b"} vs {"ab"}: 1
  null vs {}: compare -1, equals false, equals(null, null) true, mismatch: NullPointerException: Cannot read the array length because "a" is null
== hashCode ==
  null 0, {} 1, {0} 31, {0, 31} 992, {1, 0} 992  <- a collision
  Integer[]{1,2,3} 30817 = List.of(1,2,3).hashCode() 30817; long {-1} 31 = long {0} 31; boolean {true} 1262, {false} 1268
  byte {-1, 2} 932 (signed bytes), char {'a','b'} 4066 vs "ab".hashCode() 3105
== deep versions ==
  equals false, deepEquals true; hashCode equal? false, deepHashCode equal? true
  an array that contains itself: deepHashCode -> StackOverflowError; deepEquals(a, a) true; deepEquals(a, b) -> StackOverflowError; hashCode -> no exception
== ranges ==
  equals(a,1,4, b,0,3) true; mismatch(a,0,4, b,0,4) 0; compare(a,1,3, b,0,3) -1
  from > to: IllegalArgumentException: fromIndex(3) > toIndex(1); to > length: ArrayIndexOutOfBoundsException: Array index out of range: 5; from < 0: ArrayIndexOutOfBoundsException: Array index out of range: -1
== word steps: my mismatch on two equal arrays ==
      7 elements: byte[] 7 steps, int[] 4 steps
      8 elements: byte[] 1 steps, int[] 4 steps
     12 elements: byte[] 2 steps, int[] 6 steps
     13 elements: byte[] 3 steps, int[] 7 steps
  1,000 elements: byte[] 125 steps, int[] 500 steps
20,000 random pairs (byte, int, double, String, boolean): mine differs from the JDK on 0; ranges differ on 0; deepEquals/deepHashCode differ on 0
== planted bugs (each re-runs all the random checks) ==
  WORD_LEADING_ZEROS           pairs differ 380, ranges differ 8
  TAIL_SKIPPED                 pairs differ 30
  PREFIX_NOT_LENGTH            pairs differ 1144, ranges differ 1477
  FLOAT_RAW_BITS               pairs differ 327
  FLOAT_EQ_OPERATOR            pairs differ 2431
  COMPARE_SIGNED_FOR_UNSIGNED  pairs differ 776
  COMPARE_SUBTRACT_INT         pairs differ 1370
  HASH_START_ZERO              pairs differ 16000
  HASH_DOUBLE_LOW_HALF         pairs differ 3669
  HASH_BOOLEAN_1_0             pairs differ 3711
  DEEP_SHALLOW                 deep differ 4000
caught 11 of 11
```

**The independent Python check** (`xcheck.py`, on the dump of 26,000 pairs of 9 element types):

```python
# Independent check, in Python (3.13.5 on the box), of every JDK answer CmpLab dumped for 9 element types:
# Arrays.mismatch, equals, compare, compareUnsigned and hashCode recomputed from the Javadoc rules, with struct for float values and explicit 32-bit wrapping.
import struct, sys
def s32(x): x &= 0xffffffff; return x - (1 << 32) if x >> 31 else x
def sgn(x): return (x > 0) - (x < 0)
def isnan(t, b): return (b & 0x7f800000) == 0x7f800000 and b & 0x7fffff if t == 'F' else (b & 0x7ff0000000000000) == 0x7ff0000000000000 and b & 0xfffffffffffff
def canon(t, b):                                         # floatToIntBits / doubleToLongBits: every NaN becomes the one canonical NaN; as a signed number
    if t == 'F': b &= 0xffffffff; b = 0x7fc00000 if isnan(t, b) else b; return b - (1 << 32) if b >> 31 else b
    b &= (1 << 64) - 1; b = 0x7ff8000000000000 if isnan(t, b) else b; return b - (1 << 64) if b >> 63 else b
def fval(t, b): return struct.unpack('>f', struct.pack('>I', b & 0xffffffff))[0] if t == 'F' else struct.unpack('>d', struct.pack('>Q', b & (1 << 64) - 1))[0]
def jstr_cmp(x, y):                                      # String.compareTo: first differing char difference, else length difference
    for p, q in zip(x, y):
        if p != q: return ord(p) - ord(q)
    return len(x) - len(y)
def jstr_hash(x):
    h = 0
    for ch in x: h = s32(31 * h + ord(ch))
    return h
def elems(t, s):
    if s == '': return []
    if t == 'S': return [None if v == '~' else v[2:] for v in s.split(',')]
    v = [int(x) for x in s.split(',')]
    return [canon(t, x) for x in v] if t in 'FD' else v
def same(t, x, y): return x == y                          # for F and D the canonical bits are compared: NaN = NaN, 0.0 != -0.0
def cmp1(t, x, y):
    if t in 'BH': return x - y                            # Byte.compare / Short.compare are x - y
    if t == 'C': return x - y
    if t in 'IL': return sgn(x - y)
    if t == 'Z': return 0 if x == y else (1 if x else -1)
    if t in 'FD':                                         # Float.compare / Double.compare
        a, b = fval(t, x), fval(t, y)
        if a < b: return -1
        if a > b: return 1
        return sgn(x - y)                                 # equal values or NaN: the canonical bits decide (-0.0 < 0.0, NaN largest)
    if x is None or y is None: return -1 if x is None else 1
    return jstr_cmp(x, y)
def cmpu(t, x, y):
    if t == 'B': return (x & 0xff) - (y & 0xff)
    if t == 'H': return (x & 0xffff) - (y & 0xffff)
    if t == 'I': return sgn((x & 0xffffffff) - (y & 0xffffffff))
    return sgn((x & (1 << 64) - 1) - (y & (1 << 64) - 1))
def h1(t, x):
    if t in 'BHIC': return x
    if t == 'L': return s32(x ^ ((x & (1 << 64) - 1) >> 32))
    if t == 'Z': return 1231 if x else 1237
    if t == 'F': return x
    if t == 'D': return s32(x ^ ((x & (1 << 64) - 1) >> 32))
    return 0 if x is None else jstr_hash(x)
n = bad = 0; per = {}; shown = []
for line in open(sys.argv[1]):
    t, sa, sb, mis, eq, cmp, cu, hs = line.rstrip('\n').split('|'); a, b = elems(t, sa), elems(t, sb); m = min(len(a), len(b))
    i = next((k for k in range(m) if not same(t, a[k], b[k])), None)
    pm = i if i is not None else (m if len(a) != len(b) else -1)
    pc = cmp1(t, a[i], b[i]) if i is not None else len(a) - len(b)
    pu = '-' if cu == '-' else str(cmpu(t, a[i], b[i]) if i is not None else len(a) - len(b))
    h = 1
    for x in a: h = s32(31 * h + h1(t, x))
    got = (str(pm), 'true' if len(a) == len(b) and pm == -1 else 'false', str(pc), pu, str(h))
    n += 1; per.setdefault(t, [0, 0]); per[t][0] += 1
    if got != (mis, eq, cmp, cu, hs):
        bad += 1; per[t][1] += 1
        if len(shown) < 4: shown.append(f'  {t} {sa} | {sb}: Java {(mis, eq, cmp, cu, hs)}, Python {got}')
print(f'{n:,} pairs, 5 answers each: Python differs on {bad} (' + ', '.join(f'{k} {v[0]:,}/{v[1]}' for k, v in per.items()) + ')')
print('\n'.join(shown))
```

```text
26,000 pairs, 5 answers each: Python differs on 0 (B 4,000/0, I 4,000/0, D 4,000/0, S 4,000/0, H 2,000/0, C 2,000/0, L 2,000/0, F 2,000/0, Z 2,000/0)
```

**Reading the output:**
- **Doubles:** `Arrays.equals` says `{NaN}` equals `{NaN}` (even with a different NaN payload), while `NaN == NaN` is false; and `{0.0}` is **not** equal to `{-0.0}`, while `0.0 == -0.0` is true. That's the rule "compare `doubleToLongBits`", the same as `Double.equals`. The two hashes (31 and -2147483617) differ for the same reason.
- **`compare`'s numbers:** `byte {-128}` vs `{127}` gives **-255** (`Byte.compare` is a subtraction), and `compareUnsigned` gives 1 (128 - 127). `int` gives -1, even though `MIN_VALUE - 1` would overflow to a positive number; that's why `Integer.compare` isn't a subtraction. `{1,2}` vs `{1,2,3,4,5}` gives **-3** (the length difference), and `mismatch` gives 2 (the shorter length). `'a'` vs `'B'` gives 31 (97 - 66).
- **null:** `compare(null, {})` is -1 (null first) and `equals(null, null)` is true, but `mismatch(null, …)` throws: it reads the length first.
- **Hashes:** null 0, empty 1, `{0}` 31. `{0, 31}` and `{1, 0}` both give 992: 31·31 + 31 = 31·(31 + 1). `Integer[]{1,2,3}` gives 30817, the same as `List.of(1,2,3).hashCode()`, because `List.hashCode` is specified with the same formula. `long {-1}` folds to 0, so it hashes like `{0}`. Booleans add 1231 or 1237. `char {'a','b'}` (4066) is **not** `"ab".hashCode()` (3105): the array starts at 1, the string at 0.
- **Deep:** two `Object[]` holding equal `int[]` are not `equals` (the inner arrays are compared by identity) but are `deepEquals`, and only `deepHashCode` agrees. An array that contains itself: `deepHashCode` recurses forever (`StackOverflowError`); `deepEquals(a, a)` returns true at once (same reference); `hashCode` is fine (it uses the inner array's identity hash).
- **Ranges:** `rangeCheck` throws `IllegalArgumentException` for `from > to`, and `ArrayIndexOutOfBoundsException` with the bad index for the rest.
- **Word steps:** for two equal byte arrays, 7 bytes need 7 steps, 8 bytes **1** word, 12 bytes a word and a 4-byte step, 13 bytes one more byte, 1,000 bytes 125 words. `int[]` needs one step per 2 elements.

## 4. Timed: what a comparison costs
```java
import java.util.*;
// Arrays.equals / hashCode on 1,000,000 elements, against the plain loops they replace (and my 8-bytes-at-a-time mismatch from CmpLab).
public class CmpTimed {
    static long sink;
    interface Job { long run(); }
    static double us(Job j, int reps) { long t0 = System.nanoTime(); long s = 0; for (int i = 0; i < reps; i++) s += j.run(); sink += s; return (System.nanoTime() - t0) / 1e3 / reps; }
    static boolean loopEq(byte[] a, byte[] b) { if (a.length != b.length) return false; for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false; return true; }
    static boolean loopEq(int[] a, int[] b) { if (a.length != b.length) return false; for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false; return true; }
    static boolean loopEq(double[] a, double[] b) { if (a.length != b.length) return false; for (int i = 0; i < a.length; i++) if (Double.doubleToLongBits(a[i]) != Double.doubleToLongBits(b[i])) return false; return true; }
    static int loopHash(int[] a) { int r = 1; for (int e : a) r = 31 * r + e; return r; }
    static int loopHash(byte[] a) { int r = 1; for (byte e : a) r = 31 * r + e; return r; }
    public static void main(String[] args) {
        int n = 1_000_000; Random R = new Random(1200);
        byte[] b1 = new byte[n]; R.nextBytes(b1); byte[] b2 = b1.clone();
        int[] i1 = R.ints(n).toArray(), i2 = i1.clone(); double[] d1 = R.doubles(n).toArray(), d2 = d1.clone();
        String[] names = {"Arrays.equals(byte[])", "plain loop, byte[]", "my 8-byte words (CmpLab)", "Arrays.equals(int[])", "plain loop, int[]",
            "Arrays.equals(double[])", "plain loop, double[]", "Arrays.hashCode(int[])", "plain loop hash, int[]", "Arrays.hashCode(byte[])", "plain loop hash, byte[]"};
        Job[] jobs = {() -> Arrays.equals(b1, b2) ? 1 : 0, () -> loopEq(b1, b2) ? 1 : 0, () -> CmpLab.mismatch(b1, b2, n), () -> Arrays.equals(i1, i2) ? 1 : 0, () -> loopEq(i1, i2) ? 1 : 0,
            () -> Arrays.equals(d1, d2) ? 1 : 0, () -> loopEq(d1, d2) ? 1 : 0, () -> Arrays.hashCode(i1), () -> loopHash(i1), () -> Arrays.hashCode(b1), () -> loopHash(b1)};
        double[] best = new double[jobs.length]; Arrays.fill(best, 1e18);
        for (int round = 0; round < 7; round++) for (int k = 0; k < jobs.length; k++) { double t = us(jobs[k], 200); if (round >= 2) best[k] = Math.min(best[k], t); }
        for (int k = 0; k < jobs.length; k++) System.out.printf("%-28s %7.1f us  (%.3f ns an element)%n", names[k], best[k], best[k] * 1e3 / n);
        System.out.printf("(1,000,000 equal elements, so every element is read; best of 5 rounds after 2 warm-ups, 200 calls each; sink %d)%n", sink % 7);
    }
}
```

Real output (JDK 21):

```text
Arrays.equals(byte[])           29.0 us  (0.029 ns an element)
plain loop, byte[]             191.8 us  (0.192 ns an element)
my 8-byte words (CmpLab)        48.5 us  (0.049 ns an element)
Arrays.equals(int[])           246.8 us  (0.247 ns an element)
plain loop, int[]              271.6 us  (0.272 ns an element)
Arrays.equals(double[])        487.4 us  (0.487 ns an element)
plain loop, double[]          1221.2 us  (1.221 ns an element)
Arrays.hashCode(int[])         806.9 us  (0.807 ns an element)
plain loop hash, int[]         798.1 us  (0.798 ns an element)
Arrays.hashCode(byte[])        804.6 us  (0.805 ns an element)
plain loop hash, byte[]        832.3 us  (0.832 ns an element)
(1,000,000 equal elements, so every element is read; best of 5 rounds after 2 warm-ups, 200 calls each; sink 0)
```

Over 7 runs (6 plus the pasted one), on 1,000,000 equal elements (so everything is read):
- **`Arrays.equals(byte[])`:** 28–32 µs, against 187–205 µs for a plain loop: about **6.5–6.7** faster. My 8-byte-word version in plain Java: 46–50 µs. The word trick alone gives most of the gain; the intrinsic adds the rest (from memory, it uses 32- or 64-byte vector registers).
- **`int[]`:** 239–254 µs vs 261–282 µs: almost the same. Each array is 4 MB here, so both arrays together (8 MB) don't fit in one core's 2 MB L2 cache; my reading (not measured separately) is that memory speed is the limit either way, while the 1 MB byte arrays stay in cache.
- **`double[]`:** 481–513 µs vs 1,103–1,295 µs for a loop calling `doubleToLongBits` on every element. The JDK's raw-bits fast path is the reason: it only looks at NaNs when the raw bits differ.
- **`hashCode`:** `int[]` 797–872 µs vs a plain loop 798–863 µs; `byte[]` 805–873 µs vs 832–883 µs. About 0.8 to 0.9 ns an element both ways: each step needs the previous result (`31 × result`), so it's one long chain of multiplications. As said above, turning the intrinsics off changed nothing here (`t_off.txt` in the scratch folder: 836 µs for `Arrays.hashCode(int[])`).
- **Rule:** use `Arrays.equals` / `Arrays.mismatch`, never a hand loop, for byte arrays (files, hashes, buffers). Avoid hashing big arrays repeatedly; cache the hash, or hash a smaller key.

## 5. Patterns in production practice
- **Arrays as map keys:** don't. `new HashMap<int[], V>()` uses identity, so a lookup with an equal new array misses. Wrap it (`List.of(...)`, a `record Key(int[] a)` with `equals`/`hashCode` from `Arrays`, or `ByteBuffer.wrap(bytes)`, which compares contents, from memory).
- **Comparing secrets** (HMACs, tokens): don't use `Arrays.equals`, because it stops at the first difference and its time leaks how many bytes matched. Use `MessageDigest.isEqual`, which (from memory) compares in constant time.
- **Sorting byte keys** (as databases and LSM trees do): `Arrays.compareUnsigned(byte[], byte[])`, so `0x80` sorts after `0x7f`. `Arrays.compare` would sort it first.
- **Records with array fields:** a record's generated `equals` compares the array **reference**; override `equals`, `hashCode` and `toString` with `Arrays.equals`, `Arrays.hashCode` and `Arrays.toString`.
- **Tests:** `assertArrayEquals` (from memory, JUnit compares element by element and reports the first differing index, like `mismatch`).
- **Doubles in tests:** `Arrays.equals(double[])` is exact (bit-level after NaN folding). For computed values, compare with a tolerance.

## 6. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `MethodHandles.byteArrayViewVarHandle(long[].class, LITTLE_ENDIAN)` | reads 8 bytes of a `byte[]` at any index as one `long`; my stand-in for `Unsafe.getLongUnaligned` |
| `Long.numberOfTrailingZeros(x)` | the index of the lowest 1-bit; `>> 3` turns a bit number into a byte number, `>> 5` into an int number |
| `x ^ y` | XOR: 1-bits exactly where two words differ |
| `Double.doubleToRawLongBits` / `doubleToLongBits` | the exact bits / the bits with every NaN made canonical |
| `Byte.compare(x, y)` | `x - y`; `Byte.compareUnsigned` is `(x & 0xff) - (y & 0xff)` |
| `Integer.compare` / `compareUnsigned` | -1, 0 or 1; the unsigned one flips the sign bit first (from memory: `compare(x + MIN_VALUE, y + MIN_VALUE)`) |
| `Objects.equals(x, y)` | `x == y || (x != null && x.equals(y))`, used for `Object[]` |
| `Arrays.copyOfRange` | a copy of a range; the lab checks the range versions against whole copies |
| `List.hashCode()` | specified as the same polynomial, starting at 1 |
| `StackOverflowError` | thrown when recursion goes too deep, as `deepHashCode` does on a self-containing array |

## 7. Common mistakes
1. **`a.equals(b)` or `a == b` on arrays:** identity, not contents.
2. **Arrays as `HashMap` / `HashSet` keys** or inside `Object[]` compared with `Arrays.equals` (not deep).
3. **Expecting `Arrays.equals(double[])` to behave like `==`:** NaN equals NaN, and 0.0 doesn't equal -0.0.
4. **Expecting `compare` to return -1/0/1** for bytes, shorts, chars and different lengths.
5. **Writing compare as `a[i] - b[i]` for ints** (`COMPARE_SUBTRACT_INT`): overflow flips the sign.
6. **Sorting binary keys with `compare`** instead of `compareUnsigned`.
7. **Forgetting the prefix rule:** `mismatch` returns the shorter length, not -1 (`PREFIX_NOT_LENGTH`).
8. **Comparing secrets with `Arrays.equals`:** timing leak; use `MessageDigest.isEqual`.
9. **`deepHashCode` / `deepEquals` on structures that can contain themselves.**
10. **Assuming `Arrays.hashCode(char[])` equals the String's hash** (start 1 vs 0).

## 8. Every-corner checklist
- [ ] `mismatch`: -1 if equal; the shorter length if one is a prefix; NPE on null.
- [ ] `equals`: same reference true; one null false; both null true; lengths first.
- [ ] `compare`: null first; `Type.compare` at the mismatch (bytes: a difference); otherwise the length difference.
- [ ] `compareUnsigned`: byte, short, int, long only.
- [ ] Floats: canonical NaN; -0.0 ≠ 0.0; `compare` puts -0.0 first and NaN last.
- [ ] `hashCode`: null 0, empty 1, 31-polynomial; long folding; booleans 1231/1237; floats by `floatToIntBits`.
- [ ] Deep versions recurse into nested arrays; self-containing arrays overflow.
- [ ] Ranges: `IllegalArgumentException` for from > to, `ArrayIndexOutOfBoundsException` otherwise.

## 9. Interview questions with answers
1. **How does `Arrays.equals(byte[], byte[])` work?** Length check, then `mismatch`: 8 bytes at a time as `long`s (and SIMD in the JIT's intrinsic), the first differing byte found with XOR and `numberOfTrailingZeros`, then the last few bytes one by one.
2. **What does `Arrays.mismatch` return?** The first differing index; the shorter length if one array is a prefix of the other; -1 if equal.
3. **What does `Arrays.compare(byte[], byte[])` return?** `Byte.compare` at the first difference, which is `a[i] - b[i]`, or the length difference. So it can be -255 or -3, not only -1.
4. **Why is `Arrays.equals(new double[]{NaN}, new double[]{NaN})` true?** It compares `doubleToLongBits`, which maps every NaN to one bit pattern; the same rule makes `0.0` and `-0.0` different.
5. **How is `Arrays.hashCode` computed?** `31 × result + element hash`, starting at 1; null is 0. It's the same formula as `List.hashCode`.
6. **Why are arrays bad `HashMap` keys?** Their own `equals`/`hashCode` are identity-based; wrap them or use a `List`.
7. **`equals` vs `deepEquals`?** `equals(Object[])` uses each element's `equals`, which for an inner array is identity; `deepEquals` recurses.
8. **How would you compare two 1 GB byte arrays fast?** `Arrays.mismatch` / `Arrays.equals` (vectorised); for files, compare in chunks with the same method, or compare hashes first if they're stored.
9. **Is `Arrays.equals` safe for comparing a MAC?** No: it returns early. Use `MessageDigest.isEqual`.
10. **Why does `Arrays.compare(int[])` use `Integer.compare` instead of subtraction?** Subtraction overflows: `MIN_VALUE - 1` is positive.

## 10. Scenario-based questions
1. **"Our cache keyed by `byte[]` never hits."** `HashMap<byte[], V>` uses identity; key by `ByteBuffer.wrap(bytes)` or a wrapper record with `Arrays.equals`/`Arrays.hashCode`.
2. **"Sorted keys in our storage engine put `0x80…` before `0x01…`."** `Arrays.compare` treats bytes as signed; use `compareUnsigned`.
3. **"A unit test says two result arrays differ, but printing them shows the same numbers."** One has `-0.0` (printed `-0.0`, easy to miss) or the test used `==`; decide whether -0.0 should count, and compare with a tolerance for computed values.
4. **"A security review flagged our token check."** `Arrays.equals` on a secret; switch to `MessageDigest.isEqual`.
5. **"A record `Point(int[] coords)` doesn't deduplicate in a `Set`."** The generated `equals` compares the array reference; override with `Arrays.equals`/`Arrays.hashCode`.
6. **"Saving a settings tree crashed with `StackOverflowError` in `deepHashCode`."** The structure contains itself (a parent link); hash only the parts that form a tree.

## 11. Practice tasks and quick revision
**Practice:** [day-120-practice-problems.md](day-120-practice-problems.md): 12 problems (the first difference in a 64-bit word, `mismatch` with the prefix rule, `equals`, `compare` for bytes, `compareUnsigned`, `compare` for ints without overflow, float equality with NaN and -0.0, `Double.compare` order, `hashCode` of ints, `hashCode` of longs and booleans, `hashCode` of doubles, and finding a hash collision).

**Tasks:**
1. Write `mismatch` for `long[]` with the same structure, and check it against `Arrays.mismatch` on random arrays.
2. Measure `MessageDigest.isEqual` against `Arrays.equals` on 32-byte arrays that differ in the first byte and in the last byte.
3. Build two different `int[2]` arrays with the same `Arrays.hashCode` for any target value.

**Quick revision:**
- One helper: `mismatch`; 8 bytes a step; XOR + trailing zeros.
- `equals` = length + no mismatch; `compare` = `Type.compare` at the mismatch, else length difference.
- Bytes/shorts/chars compare by subtraction; ints/longs/floats/doubles by -1/0/1.
- Doubles: NaN = NaN, 0.0 ≠ -0.0.
- `hashCode`: start 1, `31 × h + e`; arrays' own `equals`/`hashCode` are identity.
