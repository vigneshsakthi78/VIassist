# Backend Day 121: How `Math.addExact`, `multiplyExact`, `multiplyHigh`, `floorDiv` and `floorMod` Work Inside (Java's `+`, `-` and `*` on `int` and `long` silently **wrap around** when the answer is too big: `Integer.MAX_VALUE + 1` is `-2147483648`. The `...Exact` methods do the same sum and then check it with a few bit tricks. For `addExact` the check is: **overflow happened exactly when the result's sign differs from both inputs' signs**, written `((x ^ r) & (y ^ r)) < 0`. `multiplyExact(int)` multiplies in `long` and checks that the answer still fits in an `int`; `multiplyExact(long)` divides back. `/` and `%` round **toward zero** (`-7 / 3` is `-2`, `-7 % 3` is `-1`); `floorDiv` and `floorMod` round **down** (`-3` and `2`), which is what you want for clocks, buckets and array wrap-around)

**Goal:**
- Know every line that matters in `java.lang.Math` (JDK 21) for `addExact`, `subtractExact`, `multiplyExact` (int, long), `divideExact`, `negateExact`, `absExact`, `toIntExact`, `multiplyHigh`, `unsignedMultiplyHigh`, `floorDiv`, `floorMod`, `ceilDiv` and `ceilMod`.
- Know the traps: `Math.abs(Integer.MIN_VALUE)` is negative; `Long.MIN_VALUE * -1` and `Long.MIN_VALUE / -1` are both `Long.MIN_VALUE`; `46,341 * 46,341` is negative; `-1 % 24` is `-1`; `floorDiv(MIN, -1)` still overflows silently; after JIT warm-up, an `ArithmeticException` may have **no message**.
- Know the costs on this box: `addExact` takes 2.23–4.44 ns against 1.65–3.07 ns for a plain `+` in a loop; `floorMod` 6.39–7.60 ns against 2.04–2.63 ns for `%`.
- Ready for: "How do you detect integer overflow in Java?", "Why is `Math.abs` sometimes negative?", "What's the difference between `%` and `floorMod`?", "How do you get the high 64 bits of a 64 × 64 product?".

**Run:** `javac MathLab.java && java MathLab` on JDK 21 (about 5 s: corner cases, a grid of every pair of 28 tricky values, 360,000 random calls next to my rebuilt versions and a `BigInteger` answer, then 11 planted bugs each re-running all of it). The timed part: `javac MathLab.java MathTimed.java && java MathTimed` (under 1 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** I **read the JDK 21 source** of `java/lang/Math.java`, fetched from the OpenJDK `jdk21u` repository on GitHub. Section 1 quotes it (comments removed). The Java version each method first appeared in, what the JIT does with them (the "intrinsics") and what other languages do are **from memory**.
- **My rebuilt versions** (in the lab) are line-for-line copies of that logic. Every operation is checked three ways on the same arguments: my version, the real `Math` method, and a **truth** computed with `BigInteger` (exact integers that never overflow). The truth for "exact" methods is "overflow" whenever the real answer is outside the type's range; for floor and ceil it uses `BigInteger.mod` (never negative), a different route from the JDK's sign tricks.
- First a **grid**: every pair of 28 tricky values (0, ±1, ±2, ±3, ±7, 46,340, ±46,341, the `int` and `long` limits and their neighbours, 2^31, 2^32, ±3,037,000,499/500 whose squares sit on the `long` limit) for all 18 operations: 11,844 calls. Then 360,000 random calls (18 operations × 20,000 argument pairs). Mine, the JDK and the truth agreed on **all** of them.
- `MathLab` printed the same output on 6 runs (md5 `06d2e6f1`), and the pasted output is a 7th.
- **Checked by a separate program:** `java MathLab FILE` dumps all 371,844 calls with the real JDK's answer. `xcheck.py` recomputes each one with Python's integers, which never overflow, and Python's `//` and `%`, which already round down (section 3). To make sure it can disagree: if Python's `floorMod` used the truncating `%`, 16,420 answers differed; if the exact methods wrapped silently, 24,112 differed.
- `MathTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run, disclosed:**
  - **A surprise that broke my first version:** I first told "divided by zero" from "overflow" by the exception's **message** (`"/ by zero"`). After a few thousand calls the counts went wrong. The reason: once the JIT has compiled a hot method, HotSpot may throw a ready-made `ArithmeticException` **without a message and without a stack trace** (the `OmitStackTraceInFastThrow` optimisation, on by default). I measured it on this box with a separate scratch program: of 200,000 `floorDiv(i, 0)` calls, 51,764 exceptions had a message and 148,236 had `null`; with `-XX:-OmitStackTraceInFastThrow` all 200,000 had it. The lab now decides by the arguments (`y == 0` for a division), and prints a line showing the effect (section 3).
  - **Grid added:** the first version had only the random calls, and the bug `MUL_LONG_NO_MIN_TIMES_MINUS1` was caught **0 times** (random picks never made exactly `Long.MIN_VALUE × -1`). I added the grid of every pair of tricky values; now all 11 bugs are caught. The checks still showed 0 differences.
  - **Honest weak spots:** `MUL_LONG_NO_MIN_TIMES_MINUS1` is caught by exactly **1** call, and that's not bad luck: `Long.MIN_VALUE × -1` is the only pair where "divide back" fails to spot an overflow (`MIN / -1` overflows back to `MIN`). `MUL_LONG_GUARD_32` (30) needs both factors between 2^31 and 2^32; `ABS_EXACT_ALLOWS_MIN` (284) needs exactly `Integer.MIN_VALUE`.

**What you'll be able to do after this:**
- Explain each overflow check line by line and write it yourself.
- Predict `/`, `%`, `floorDiv`, `floorMod`, `ceilDiv` and `ceilMod` for every sign combination, including `MIN_VALUE` and `-1`.
- Choose the right method for money, counters, time buckets, hashing and 128-bit products.

---

## 1. Simple explanation
**In one line:** the computer does the plain sum, and a couple of cheap bit tests decide whether that sum is the real answer or a wrapped-around one.

**Picture:** a car's odometer with 6 digits. Drive past 999,999 and it shows 000,000: no error, just a wrong number. Java's `int` is the same, except that the "odometer" also has a sign: after the biggest positive number, 2,147,483,647, comes the most negative, -2,147,483,648. `addExact` is a passenger who looks at the reading after each trip: "we added two positive numbers and got a negative one? That can't be right, stop!"

**Why the sign test works for `+`:** two numbers with **different** signs can never overflow (the sum is between them). Two numbers with the **same** sign overflow exactly when the result has the **other** sign. `x ^ r` has its top (sign) bit set when `x` and `r` have different signs; `&` keeps it only if that's true for **both** `x` and `y`; and "top bit set" is the same as "negative". So `((x ^ r) & (y ^ r)) < 0` means "the result's sign differs from both inputs".

**The core, from `Math.java` in JDK 21 (comments removed):**
```java
public static int addExact(int x, int y) {
    int r = x + y;
    if (((x ^ r) & (y ^ r)) < 0) throw new ArithmeticException("integer overflow");
    return r;
}
public static int subtractExact(int x, int y) {
    int r = x - y;
    if (((x ^ y) & (x ^ r)) < 0) throw new ArithmeticException("integer overflow");   // signs of x and y differ, and r's sign differs from x's
    return r;
}
public static int multiplyExact(int x, int y) {
    long r = (long) x * (long) y;                  // a 64-bit product of two 32-bit numbers never overflows
    if ((int) r != r) throw new ArithmeticException("integer overflow");               // does it still fit in an int?
    return (int) r;
}
public static long multiplyExact(long x, long y) {
    long r = x * y;
    long ax = Math.abs(x), ay = Math.abs(y);
    if (((ax | ay) >>> 31 != 0)) {                 // both below 2^31: the product is below 2^62, it fits
        if (((y != 0) && (r / y != x)) || (x == Long.MIN_VALUE && y == -1))             // divide back; MIN * -1 fools that test
            throw new ArithmeticException("long overflow");
    }
    return r;
}
public static int divideExact(int x, int y) {
    int q = x / y;                                 // y == 0 throws "/ by zero" here
    if ((x & y & q) >= 0) return q;                // only MIN / -1 overflows: x, y and q all negative
    throw new ArithmeticException("integer overflow");
}
public static int toIntExact(long value) { if ((int) value != value) throw new ArithmeticException("integer overflow"); return (int) value; }
public static int negateExact(int a) { if (a == Integer.MIN_VALUE) throw new ArithmeticException("integer overflow"); return -a; }
public static int absExact(int a) {
    if (a == Integer.MIN_VALUE) throw new ArithmeticException("Overflow to represent absolute value of Integer.MIN_VALUE");
    else return abs(a);
}
public static int floorDiv(int x, int y) {
    final int q = x / y;
    if ((x ^ y) < 0 && (q * y != x)) return q - 1; // signs differ and not exact: / rounded up toward zero, so go one down
    return q;
}
public static int floorMod(int x, int y) {
    final int r = x % y;
    if ((x ^ y) < 0 && r != 0) return r + y;       // the result takes the sign of y
    return r;
}
public static int ceilDiv(int x, int y) {
    final int q = x / y;
    if ((x ^ y) >= 0 && (q * y != x)) return q + 1;   // same signs and not exact: / rounded down toward zero, so go one up
    return q;
}
public static int ceilMod(int x, int y) {
    final int r = x % y;
    if ((x ^ y) >= 0 && r != 0) return r - y;      // the result takes the opposite sign of y
    return r;
}
public static long multiplyHigh(long x, long y) {  // the top 64 bits of the 128-bit product (Hacker's Delight 8-2)
    long x1 = x >> 32, x2 = x & 0xFFFFFFFFL;       // high half keeps the sign; low half is unsigned
    long y1 = y >> 32, y2 = y & 0xFFFFFFFFL;
    long z2 = x2 * y2;
    long t = x1 * y2 + (z2 >>> 32);
    long z1 = t & 0xFFFFFFFFL, z0 = t >> 32;
    z1 += x2 * y1;
    return x1 * y1 + z0 + (z1 >> 32);
}
public static long unsignedMultiplyHigh(long x, long y) {
    long result = Math.multiplyHigh(x, y);
    result += (y & (x >> 63));                     // if x < 0 (as signed), add y
    result += (x & (y >> 63));                     // if y < 0, add x
    return result;
}
```
The `long` versions of `addExact`, `subtractExact`, `floorDiv`, `floorMod`, `ceilDiv` and `ceilMod` are the same code with `long`; there are also mixed `(long, int)` versions.

**The four ways to divide, for every sign** (`/` and `%` round toward zero; floor rounds down; ceil rounds up):

| `x`, `y` | `x / y` | `x % y` | `floorDiv` | `floorMod` | `ceilDiv` | `ceilMod` |
|---|---|---|---|---|---|---|
| 7, 3 | 2 | 1 | 2 | 1 | 3 | -2 |
| -7, 3 | -2 | -1 | -3 | 2 | -2 | -1 |
| 7, -3 | -2 | 1 | -3 | -2 | -2 | 1 |
| -7, -3 | 2 | -1 | 2 | -1 | 3 | 2 |

The rule that always holds: `x == q * y + r` for each matching pair (`/` with `%`, `floorDiv` with `floorMod`, `ceilDiv` with `ceilMod`). `%` takes the sign of `x`, `floorMod` the sign of `y`, `ceilMod` the opposite sign of `y`.

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Overflow** | the true answer doesn't fit in the type; Java's `+ - *` then keep only the low 32 (or 64) bits |
| **Wrap around** | what those low bits look like: past the maximum you land at the minimum |
| **Two's complement** | how Java stores signed integers: the top bit means "minus 2^31" (or 2^63); that's why there is one more negative number than positive |
| **`Integer.MIN_VALUE`** | -2,147,483,648; it has **no** positive partner, so `-MIN` and `abs(MIN)` are `MIN` again |
| **Sign bit** | the top bit; set means negative. `v < 0` tests it |
| **`x ^ y`** | XOR: the sign bit of the result is set exactly when `x` and `y` have different signs |
| **Truncating division** | rounds toward zero (`/`, `%` in Java, C, Go) |
| **Floor division** | rounds down, toward minus infinity (`floorDiv`, Python's `//`) |
| **Ceiling division** | rounds up, toward plus infinity (`ceilDiv`; "how many pages for n items") |
| **Remainder vs modulus** | `%` is a remainder (sign of `x`); `floorMod` is the maths "mod" for a positive `y` (always 0 to y-1) |
| **High word** | the top 64 bits of a 128-bit product; `multiplyHigh` returns it |
| **Unsigned** | reading the same 64 bits as 0 to 2^64-1 instead of -2^63 to 2^63-1 |
| **Intrinsic** | a method the JIT replaces with a few machine instructions (from memory: the exact methods use the CPU's overflow flag; `multiplyHigh` one 64×64→128 multiply) |
| **`OmitStackTraceInFastThrow`** | a HotSpot setting (on by default) that, in hot compiled code, throws a pre-built exception with no message and no stack trace |

## 3. The program: the methods rebuilt, next to the JDK's
```java
import java.io.*;
import java.math.BigInteger;
import java.util.*;
// Math's exact and floor/ceil arithmetic rebuilt from the JDK 21 source, checked against the real Math and against BigInteger
public class MathLab {
    enum Bug { NONE, ADD_OR_INSTEAD_OF_AND, SUB_CHECKS_Y, MUL_INT_IN_INT, MUL_LONG_NO_MIN_TIMES_MINUS1, MUL_LONG_GUARD_32, MULHIGH_UNSIGNED_HALVES,
        FLOORDIV_ALWAYS_ADJUST, FLOORMOD_NO_ADJUST, CEILMOD_WRONG_SIGN, ABS_EXACT_ALLOWS_MIN, TOINT_SIGNED_SHIFT }
    static Bug BUG = Bug.NONE;
    static ArithmeticException ovf() { return new ArithmeticException("overflow"); }

    // ---------- my versions, line for line like the JDK's ----------
    static int addExact(int x, int y) { int r = x + y; if ((BUG == Bug.ADD_OR_INSTEAD_OF_AND ? ((x ^ r) | (y ^ r)) : ((x ^ r) & (y ^ r))) < 0) throw ovf(); return r; }
    static long addExact(long x, long y) { long r = x + y; if ((BUG == Bug.ADD_OR_INSTEAD_OF_AND ? ((x ^ r) | (y ^ r)) : ((x ^ r) & (y ^ r))) < 0) throw ovf(); return r; }
    static int subtractExact(int x, int y) { int r = x - y; if ((BUG == Bug.SUB_CHECKS_Y ? ((x ^ y) & (y ^ r)) : ((x ^ y) & (x ^ r))) < 0) throw ovf(); return r; }
    static long subtractExact(long x, long y) { long r = x - y; if ((BUG == Bug.SUB_CHECKS_Y ? ((x ^ y) & (y ^ r)) : ((x ^ y) & (x ^ r))) < 0) throw ovf(); return r; }
    static int multiplyExact(int x, int y) { long r = BUG == Bug.MUL_INT_IN_INT ? (long) (x * y) : (long) x * (long) y; if ((int) r != r) throw ovf(); return (int) r; }
    static long multiplyExact(long x, long y) {
        long r = x * y, ax = Math.abs(x), ay = Math.abs(y);
        if (((ax | ay) >>> (BUG == Bug.MUL_LONG_GUARD_32 ? 32 : 31)) != 0) {           // a factor of 2^31 or more: check by dividing back
            if ((y != 0 && r / y != x) || (x == Long.MIN_VALUE && y == -1 && BUG != Bug.MUL_LONG_NO_MIN_TIMES_MINUS1)) throw ovf();
        }
        return r;
    }
    static int divideExact(int x, int y) { int q = x / y; if ((x & y & q) >= 0) return q; throw ovf(); }   // only MIN / -1 overflows
    static long multiplyHigh(long x, long y) {                         // Hacker's Delight 8-2: four 32 x 32 products
        long x1 = BUG == Bug.MULHIGH_UNSIGNED_HALVES ? x >>> 32 : x >> 32, x2 = x & 0xFFFFFFFFL, y1 = BUG == Bug.MULHIGH_UNSIGNED_HALVES ? y >>> 32 : y >> 32, y2 = y & 0xFFFFFFFFL;
        long z2 = x2 * y2, t = x1 * y2 + (z2 >>> 32), z1 = t & 0xFFFFFFFFL, z0 = t >> 32;
        z1 += x2 * y1;
        return x1 * y1 + z0 + (z1 >> 32);
    }
    static long unsignedMultiplyHigh(long x, long y) { long r = multiplyHigh(x, y); r += y & (x >> 63); r += x & (y >> 63); return r; }
    static int floorDiv(int x, int y) { int q = x / y; if ((BUG == Bug.FLOORDIV_ALWAYS_ADJUST || (x ^ y) < 0) && q * y != x) return q - 1; return q; }
    static long floorDiv(long x, long y) { long q = x / y; if ((BUG == Bug.FLOORDIV_ALWAYS_ADJUST || (x ^ y) < 0) && q * y != x) return q - 1; return q; }
    static int floorMod(int x, int y) { int r = x % y; if (BUG != Bug.FLOORMOD_NO_ADJUST && (x ^ y) < 0 && r != 0) return r + y; return r; }
    static long floorMod(long x, long y) { long r = x % y; if (BUG != Bug.FLOORMOD_NO_ADJUST && (x ^ y) < 0 && r != 0) return r + y; return r; }
    static int ceilDiv(int x, int y) { int q = x / y; if ((x ^ y) >= 0 && q * y != x) return q + 1; return q; }
    static int ceilMod(int x, int y) { int r = x % y; if ((x ^ y) >= 0 && r != 0) return BUG == Bug.CEILMOD_WRONG_SIGN ? r + y : r - y; return r; }
    static int negateExact(int a) { if (a == Integer.MIN_VALUE) throw ovf(); return -a; }
    static int absExact(int a) { if (a == Integer.MIN_VALUE && BUG != Bug.ABS_EXACT_ALLOWS_MIN) throw ovf(); return Math.abs(a); }
    static int toIntExact(long v) { if (BUG == Bug.TOINT_SIGNED_SHIFT ? (v >> 31) != 0 : (int) v != v) throw ovf(); return (int) v; }

    // ---------- the truth: exact integers ----------
    static final BigInteger I_MIN = BigInteger.valueOf(Integer.MIN_VALUE), I_MAX = BigInteger.valueOf(Integer.MAX_VALUE), L_MIN = BigInteger.valueOf(Long.MIN_VALUE), L_MAX = BigInteger.valueOf(Long.MAX_VALUE);
    static String exact(BigInteger v, boolean isInt) { return v.compareTo(isInt ? I_MIN : L_MIN) < 0 || v.compareTo(isInt ? I_MAX : L_MAX) > 0 ? "overflow" : v.toString(); }
    static String wrap(BigInteger v, boolean isInt) { return isInt ? String.valueOf(v.intValue()) : String.valueOf(v.longValue()); }   // low 32 / 64 bits
    static BigInteger floorB(BigInteger x, BigInteger y) {               // via BigInteger.mod, which is never negative
        BigInteger m = y.signum() > 0 ? x.mod(y) : x.negate().mod(y.negate()).negate();
        return x.subtract(m).divide(y);
    }
    interface F { long f(long x, long y); }
    interface T { String f(BigInteger x, BigInteger y); }
    record Op(String name, boolean isInt, boolean unary, boolean divides, F jdk, F mine, T truth) {}
    static final Op[] OPS = {
        new Op("addExact(int)", true, false, false, (x, y) -> Math.addExact((int) x, (int) y), (x, y) -> addExact((int) x, (int) y), (x, y) -> exact(x.add(y), true)),
        new Op("addExact(long)", false, false, false, Math::addExact, MathLab::addExact, (x, y) -> exact(x.add(y), false)),
        new Op("subtractExact(int)", true, false, false, (x, y) -> Math.subtractExact((int) x, (int) y), (x, y) -> subtractExact((int) x, (int) y), (x, y) -> exact(x.subtract(y), true)),
        new Op("subtractExact(long)", false, false, false, Math::subtractExact, MathLab::subtractExact, (x, y) -> exact(x.subtract(y), false)),
        new Op("multiplyExact(int)", true, false, false, (x, y) -> Math.multiplyExact((int) x, (int) y), (x, y) -> multiplyExact((int) x, (int) y), (x, y) -> exact(x.multiply(y), true)),
        new Op("multiplyExact(long)", false, false, false, Math::multiplyExact, MathLab::multiplyExact, (x, y) -> exact(x.multiply(y), false)),
        new Op("divideExact(int)", true, false, true, (x, y) -> Math.divideExact((int) x, (int) y), (x, y) -> divideExact((int) x, (int) y), (x, y) -> exact(x.divide(y), true)),
        new Op("multiplyHigh", false, false, false, Math::multiplyHigh, MathLab::multiplyHigh, (x, y) -> x.multiply(y).shiftRight(64).toString()),
        new Op("unsignedMultiplyHigh", false, false, false, Math::unsignedMultiplyHigh, MathLab::unsignedMultiplyHigh,
            (x, y) -> wrap(u(x).multiply(u(y)).shiftRight(64), false)),
        new Op("floorDiv(int)", true, false, true, (x, y) -> Math.floorDiv((int) x, (int) y), (x, y) -> floorDiv((int) x, (int) y), (x, y) -> wrap(floorB(x, y), true)),
        new Op("floorDiv(long)", false, false, true, Math::floorDiv, MathLab::floorDiv, (x, y) -> wrap(floorB(x, y), false)),
        new Op("floorMod(int)", true, false, true, (x, y) -> Math.floorMod((int) x, (int) y), (x, y) -> floorMod((int) x, (int) y), (x, y) -> x.subtract(floorB(x, y).multiply(y)).toString()),
        new Op("floorMod(long)", false, false, true, Math::floorMod, MathLab::floorMod, (x, y) -> x.subtract(floorB(x, y).multiply(y)).toString()),
        new Op("ceilDiv(int)", true, false, true, (x, y) -> Math.ceilDiv((int) x, (int) y), (x, y) -> ceilDiv((int) x, (int) y), (x, y) -> wrap(floorB(x.negate(), y).negate(), true)),
        new Op("ceilMod(int)", true, false, true, (x, y) -> Math.ceilMod((int) x, (int) y), (x, y) -> ceilMod((int) x, (int) y), (x, y) -> x.subtract(floorB(x.negate(), y).negate().multiply(y)).toString()),
        new Op("negateExact(int)", true, true, false, (x, y) -> Math.negateExact((int) x), (x, y) -> negateExact((int) x), (x, y) -> exact(x.negate(), true)),
        new Op("absExact(int)", true, true, false, (x, y) -> Math.absExact((int) x), (x, y) -> absExact((int) x), (x, y) -> exact(x.abs(), true)),
        new Op("toIntExact", false, true, false, (x, y) -> Math.toIntExact(x), (x, y) -> toIntExact(x), (x, y) -> exact(x, true)),
    };
    static BigInteger u(BigInteger v) { return v.signum() < 0 ? v.add(BigInteger.ONE.shiftLeft(64)) : v; }
    static String call(F f, long x, long y) { return call(f, x, y, false); }
    static String call(F f, long x, long y, boolean divides) {       // not by the message: after JIT warm-up it may be null (section 3)
        try { return String.valueOf(f.f(x, y)); }
        catch (ArithmeticException e) { return divides && y == 0 ? "/ by zero" : "overflow"; }
    }
    static String truth(Op op, long x, long y) { if (op.divides() && y == 0) return "/ by zero"; return op.truth().f(BigInteger.valueOf(x), BigInteger.valueOf(y)); }

    static final long[] SPECIAL = {0, 1, -1, 2, -2, 3, -3, 7, -7, 46_340, 46_341, -46_341, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE - 1L, Integer.MIN_VALUE + 1L,
        1L << 31, -(1L << 31) - 1, 1L << 32, (1L << 32) - 1, 3_037_000_499L, 3_037_000_500L, -3_037_000_499L, -3_037_000_500L, Long.MAX_VALUE, Long.MIN_VALUE, Long.MAX_VALUE - 1, Long.MIN_VALUE + 1};
    static long pick(Random r, boolean isInt) {
        long v = switch (r.nextInt(6)) {
            case 0 -> SPECIAL[r.nextInt(SPECIAL.length)];
            case 1 -> r.nextInt(201) - 100;
            case 2 -> (r.nextBoolean() ? 1L : -1L) << r.nextInt(63);
            case 3 -> ((r.nextBoolean() ? 1L : -1L) << r.nextInt(63)) + r.nextInt(5) - 2;
            case 4 -> r.nextInt();
            default -> r.nextLong();
        };
        return isInt ? (int) v : v;
    }
    static PrintWriter dump;
    static long[] check(boolean print) {                               // {mine vs JDK, mine vs truth, JDK vs truth}
        long[] bad = new long[3]; Random r = new Random(121); int n = 0, grid = 0;
        for (Op op : OPS) for (long gx : SPECIAL) for (long gy : op.unary() ? new long[]{0} : SPECIAL) {   // every pair of tricky values first
            long x = op.isInt() ? (int) gx : gx, y = op.isInt() ? (int) gy : gy;
            String j = call(op.jdk(), x, y, op.divides()), m = call(op.mine(), x, y, op.divides()), t = truth(op, x, y); grid++;
            if (!m.equals(j)) bad[0]++; if (!m.equals(t)) bad[1]++; if (!j.equals(t)) bad[2]++;
            if (dump != null) dump.println(op.name() + " " + x + " " + y + " " + j);
        }
        for (int i = 0; i < 20_000; i++) for (Op op : OPS) {
            long x = pick(r, op.isInt()), y = op.unary() ? 0 : pick(r, op.isInt());
            if (op.name().equals("toIntExact") && r.nextBoolean()) x = r.nextInt();
            String j = call(op.jdk(), x, y, op.divides()), m = call(op.mine(), x, y, op.divides()), t = truth(op, x, y); n++;
            if (!m.equals(j)) bad[0]++; if (!m.equals(t)) bad[1]++; if (!j.equals(t)) bad[2]++;
            if (dump != null) dump.println(op.name() + " " + x + " " + y + " " + j);
        }
        if (print) System.out.printf("grid: %,d calls (every pair of the %d tricky values, cast to int for the int versions)%n", grid, SPECIAL.length);
        if (print) System.out.printf("random: %,d calls (%d operations x 20,000 argument pairs from the tricky values, small numbers, powers of two, random ints and longs)%n", n, OPS.length);
        return bad;
    }
    static String show(F f, long x, long y) { return call(f, x, y); }
    public static void main(String[] args) throws IOException {
        System.out.println("== overflow, the plain way and the exact way ==");
        System.out.println("  Integer.MAX_VALUE + 1 = " + (Integer.MAX_VALUE + 1) + "; addExact -> " + show((x, y) -> Math.addExact((int) x, (int) y), Integer.MAX_VALUE, 1));
        System.out.println("  46,341 * 46,341 = " + (46_341 * 46_341) + " (true value 2,147,488,281); multiplyExact -> " + show((x, y) -> Math.multiplyExact((int) x, (int) y), 46_341, 46_341));
        System.out.println("  Long.MIN_VALUE * -1 = " + (Long.MIN_VALUE * -1) + "; Long.MIN_VALUE / -1 = " + (Long.MIN_VALUE / -1) + "; multiplyExact -> " + show(Math::multiplyExact, Long.MIN_VALUE, -1));
        System.out.println("  Math.abs(Integer.MIN_VALUE) = " + Math.abs(Integer.MIN_VALUE) + "; absExact -> " + show((x, y) -> Math.absExact((int) x), Integer.MIN_VALUE, 0) + "; -Integer.MIN_VALUE = " + (-Integer.MIN_VALUE));
        System.out.println("  3,037,000,499^2 fits in a long: " + show(Math::multiplyExact, 3_037_000_499L, 3_037_000_499L) + "; 3,037,000,500^2: " + show(Math::multiplyExact, 3_037_000_500L, 3_037_000_500L));
        System.out.println("  toIntExact(2^31) -> " + show((x, y) -> Math.toIntExact(x), 1L << 31, 0) + "; (int) 2^31 = " + (int) (1L << 31) + "; divideExact(MIN, -1) -> " + show((x, y) -> Math.divideExact((int) x, (int) y), Integer.MIN_VALUE, -1));
        System.out.println("== the sign trick of addExact: overflow iff both arguments have the opposite sign of the result ==");
        for (int[] p : new int[][]{{Integer.MAX_VALUE, 1}, {-5, 3}, {Integer.MIN_VALUE, -1}, {Integer.MAX_VALUE, Integer.MIN_VALUE}}) {
            int x = p[0], y = p[1], s = x + y;
            System.out.printf("  %,d + %,d: r = %,d; (x ^ r) & (y ^ r) = %s -> %s%n", x, y, s, Integer.toBinaryString((x ^ s) & (y ^ s)).length() == 32 ? "negative" : "not negative", ((x ^ s) & (y ^ s)) < 0 ? "overflow" : "ok");
        }
        System.out.println("== division: / and % truncate toward zero; floor and ceil versions ==");
        System.out.println("   x   y |  x/y  x%y | floorDiv floorMod | ceilDiv ceilMod");
        for (int[] p : new int[][]{{7, 3}, {-7, 3}, {7, -3}, {-7, -3}, {6, 3}, {-6, 3}, {Integer.MIN_VALUE, -1}})
            System.out.printf("  %3s %3d | %4s %4d | %8s %8d | %7s %7d%n", p[0] == Integer.MIN_VALUE ? "MIN" : String.valueOf(p[0]), p[1], p[0] == Integer.MIN_VALUE ? "MIN" : String.valueOf(p[0] / p[1]), p[0] % p[1],
                p[0] == Integer.MIN_VALUE ? "MIN" : String.valueOf(Math.floorDiv(p[0], p[1])), Math.floorMod(p[0], p[1]), p[0] == Integer.MIN_VALUE ? "MIN" : String.valueOf(Math.ceilDiv(p[0], p[1])), Math.ceilMod(p[0], p[1]));
        System.out.println("  floorMod(-1, 24) = " + Math.floorMod(-1, 24) + " (an hour before midnight is 23:00); -1 % 24 = " + (-1 % 24) + "; floorDiv(5, 0) -> " + call((x, y) -> Math.floorDiv((int) x, (int) y), 5, 0, true));
        int noMsg = 0, withMsg = 0;
        for (int i = 0; i < 200_000; i++) { try { Math.floorDiv(i, 0); } catch (ArithmeticException e) { if (e.getMessage() == null) noMsg++; else withMsg++; } }
        System.out.println("  200,000 x floorDiv(i, 0): the first ones say \"/ by zero\"; some later ones have no message at all: " + (noMsg > 0 && withMsg > 0));
        System.out.println("== multiplyHigh: the top 64 bits of a 128-bit product ==");
        long a = 0x1234_5678_9ABC_DEF0L, b = -0x0FED_CBA9_8765_4321L;
        System.out.printf("  %d * %d: mine %d, JDK %d, BigInteger %s%n", a, b, multiplyHigh(a, b), Math.multiplyHigh(a, b), BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)).shiftRight(64));
        System.out.printf("  unsigned (-1) * (-1) = (2^64 - 1)^2: high %s = 2^64 - 2 as unsigned (JDK %s)%n", Long.toUnsignedString(unsignedMultiplyHigh(-1, -1)), Long.toUnsignedString(Math.unsignedMultiplyHigh(-1, -1)));
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        long[] r = check(true); if (dump != null) { dump.close(); dump = null; }
        System.out.println("checks: mine vs JDK differ " + r[0] + ", mine vs BigInteger truth differ " + r[1] + ", JDK vs truth differ " + r[2]);
        System.out.println("== planted bugs (each re-runs the grid and all the random calls) ==");
        int caught = 0;
        for (Bug bg : Bug.values()) {
            if (bg == Bug.NONE) continue; BUG = bg; long[] q = check(false);
            if (q[0] > 0 || q[1] > 0) caught++;
            System.out.printf("  %-28s mine vs JDK %,d, mine vs truth %,d%n", bg + ":", q[0], q[1]);
        }
        BUG = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== overflow, the plain way and the exact way ==
  Integer.MAX_VALUE + 1 = -2147483648; addExact -> overflow
  46,341 * 46,341 = -2147479015 (true value 2,147,488,281); multiplyExact -> overflow
  Long.MIN_VALUE * -1 = -9223372036854775808; Long.MIN_VALUE / -1 = -9223372036854775808; multiplyExact -> overflow
  Math.abs(Integer.MIN_VALUE) = -2147483648; absExact -> overflow; -Integer.MIN_VALUE = -2147483648
  3,037,000,499^2 fits in a long: 9223372030926249001; 3,037,000,500^2: overflow
  toIntExact(2^31) -> overflow; (int) 2^31 = -2147483648; divideExact(MIN, -1) -> overflow
== the sign trick of addExact: overflow iff both arguments have the opposite sign of the result ==
  2,147,483,647 + 1: r = -2,147,483,648; (x ^ r) & (y ^ r) = negative -> overflow
  -5 + 3: r = -2; (x ^ r) & (y ^ r) = not negative -> ok
  -2,147,483,648 + -1: r = 2,147,483,647; (x ^ r) & (y ^ r) = negative -> overflow
  2,147,483,647 + -2,147,483,648: r = -1; (x ^ r) & (y ^ r) = not negative -> ok
== division: / and % truncate toward zero; floor and ceil versions ==
   x   y |  x/y  x%y | floorDiv floorMod | ceilDiv ceilMod
    7   3 |    2    1 |        2        1 |       3      -2
   -7   3 |   -2   -1 |       -3        2 |      -2      -1
    7  -3 |   -2    1 |       -3       -2 |      -2       1
   -7  -3 |    2   -1 |        2       -1 |       3       2
    6   3 |    2    0 |        2        0 |       2       0
   -6   3 |   -2    0 |       -2        0 |      -2       0
  MIN  -1 |  MIN    0 |      MIN        0 |     MIN       0
  floorMod(-1, 24) = 23 (an hour before midnight is 23:00); -1 % 24 = -1; floorDiv(5, 0) -> / by zero
  200,000 x floorDiv(i, 0): the first ones say "/ by zero"; some later ones have no message at all: true
== multiplyHigh: the top 64 bits of a 128-bit product ==
  1311768467463790320 * -1147797409030816545: mine -81621149086635843, JDK -81621149086635843, BigInteger -81621149086635843
  unsigned (-1) * (-1) = (2^64 - 1)^2: high 18446744073709551614 = 2^64 - 2 as unsigned (JDK 18446744073709551614)
grid: 11,844 calls (every pair of the 28 tricky values, cast to int for the int versions)
random: 360,000 calls (18 operations x 20,000 argument pairs from the tricky values, small numbers, powers of two, random ints and longs)
checks: mine vs JDK differ 0, mine vs BigInteger truth differ 0, JDK vs truth differ 0
== planted bugs (each re-runs the grid and all the random calls) ==
  ADD_OR_INSTEAD_OF_AND:       mine vs JDK 20,556, mine vs truth 20,556
  SUB_CHECKS_Y:                mine vs JDK 20,588, mine vs truth 20,588
  MUL_INT_IN_INT:              mine vs JDK 10,031, mine vs truth 10,031
  MUL_LONG_NO_MIN_TIMES_MINUS1: mine vs JDK 1, mine vs truth 1
  MUL_LONG_GUARD_32:           mine vs JDK 30, mine vs truth 30
  MULHIGH_UNSIGNED_HALVES:     mine vs JDK 30,082, mine vs truth 30,082
  FLOORDIV_ALWAYS_ADJUST:      mine vs JDK 16,366, mine vs truth 16,366
  FLOORMOD_NO_ADJUST:          mine vs JDK 16,420, mine vs truth 16,420
  CEILMOD_WRONG_SIGN:          mine vs JDK 6,713, mine vs truth 6,713
  ABS_EXACT_ALLOWS_MIN:        mine vs JDK 284, mine vs truth 284
  TOINT_SIGNED_SHIFT:          mine vs JDK 7,878, mine vs truth 7,878
caught 11 of 11
```

**The independent Python check** (`xcheck.py`, on the dump of all 371,844 calls):

```python
# Independent check of MathLab's dump with Python's unbounded integers: every real java.lang.Math answer
import sys
I = (-2**31, 2**31 - 1); L = (-2**63, 2**63 - 1)
def wrap(v, bits): v &= (1 << bits) - 1; return v - (1 << bits) if v >> (bits - 1) else v
def exact(v, rng): return str(v) if rng[0] <= v <= rng[1] else 'overflow'
def trunc(x, y): q = abs(x) // abs(y); return q if (x < 0) == (y < 0) else -q
def want(op, x, y, variant=None):
    divides = op.split('(')[0] in ('divideExact', 'floorDiv', 'floorMod', 'ceilDiv', 'ceilMod')
    if divides and y == 0: return '/ by zero'
    bits, rng = (32, I) if '(int)' in op else (64, L)
    if variant == 'wrapping' and op.split('(')[0] in ('addExact', 'subtractExact', 'multiplyExact'):
        return str(wrap({'addExact': x + y, 'subtractExact': x - y, 'multiplyExact': x * y}[op.split('(')[0]], bits))
    name = op.split('(')[0]
    if name == 'addExact': return exact(x + y, rng)
    if name == 'subtractExact': return exact(x - y, rng)
    if name == 'multiplyExact': return exact(x * y, rng)
    if name == 'divideExact': return exact(trunc(x, y), rng)
    if name == 'multiplyHigh': return str((x * y) >> 64)
    if name == 'unsignedMultiplyHigh': return str(wrap(((x % 2**64) * (y % 2**64)) >> 64, 64))
    if name == 'floorDiv': return str(wrap(x // y, bits))
    if name == 'floorMod': return str(x - trunc(x, y) * y) if variant == 'truncating' else str(x % y)
    if name == 'ceilDiv': return str(wrap(-((-x) // y), bits))
    if name == 'ceilMod': return str(x - (-((-x) // y)) * y)
    if name == 'negateExact': return exact(-x, I)
    if name == 'absExact': return exact(abs(x), I)
    if name == 'toIntExact': return exact(x, I)
    raise ValueError(op)
n = bad = 0; ops = {}; v_trunc = v_wrap = 0
for line in open(sys.argv[1]):
    op, x, y, jdk = line.rstrip('\n').split(' ', 3); x, y = int(x), int(y); n += 1; ops[op] = ops.get(op, 0) + 1
    if want(op, x, y) != jdk: bad += 1
    if op.startswith('floorMod') and want(op, x, y, 'truncating') != jdk: v_trunc += 1
    if want(op, x, y, 'wrapping') != jdk: v_wrap += 1
print(f'{n:,} JDK answers over {len(ops)} operations: differing from Python {bad}')
print(f'  [if floorMod were the truncating %] floorMod answers differing: {v_trunc:,}')
print(f'  [if the exact methods wrapped silently] answers differing: {v_wrap:,}')
```

```text
371,844 JDK answers over 18 operations: differing from Python 0
  [if floorMod were the truncating %] floorMod answers differing: 16,420
  [if the exact methods wrapped silently] answers differing: 24,112
```

**Reading the output:**
- **Overflow, plain vs exact:** `MAX_VALUE + 1` wraps to `MIN_VALUE`; `46,341²` (just over 2^31) becomes negative; `Long.MIN_VALUE * -1` and `Long.MIN_VALUE / -1` both give `MIN_VALUE` with no error. `Math.abs(Integer.MIN_VALUE)` is negative, and so is `-Integer.MIN_VALUE`. In each case the exact method throws instead. 3,037,000,499² is the biggest square that fits in a `long`; one more and `multiplyExact` throws.
- **The sign table:** `MAX + 1` and `MIN + (-1)` have both inputs on one side and the result on the other, so the test is negative: overflow. `-5 + 3` and `MAX + MIN` mix signs, so they can't overflow.
- **The division table:** see section 1. In the last row, `MIN` means `Integer.MIN_VALUE`: `MIN / -1`, `floorDiv(MIN, -1)` and `ceilDiv(MIN, -1)` all give `MIN` back (the true answer 2^31 doesn't fit) **without** an exception; only `divideExact` (and, from memory, the `floorDivExact` / `ceilDivExact` methods added in JDK 18) throw.
- **Clock arithmetic:** `floorMod(-1, 24)` is 23 (one hour before midnight), but `-1 % 24` is -1. `floorDiv(5, 0)` throws "/ by zero", like `/`.
- **The message surprise:** the line "some later ones have no message at all: true" is the JIT effect from the header. It prints a yes/no only: both kinds occurred (that the ones with a message come **first** is my reading, from the interpreter running before the JIT; the program doesn't check the order). The exact counts change from run to run, so printing them would break the identical-output check.
- **`multiplyHigh`:** my four-product version, the JDK and `BigInteger` give the same top 64 bits. Unsigned, (2^64-1)² = 2^128 - 2^65 + 1, whose high word is 2^64 - 2.
- **The checks:** 0 differences between mine, the JDK and `BigInteger` across the grid and the 360,000 random calls. Every planted bug is caught; the counts show how often each mistake changes an answer.
- **Python:** 0 of 371,844 differ. Python gets there in a completely different way: it just computes the exact answer and asks "is it in range?", and its `//` already rounds down.

## 4. Timed: what exactness costs
```java
import java.math.BigInteger;
import java.util.*;
// What exactness costs, timed on 65,536 values: plain + and * against addExact and multiplyExact, multiplyHigh three ways, floorMod against %
public class MathTimed {
    interface Job { long run(); }
    static double best(Job j, int n) {
        long b = Long.MAX_VALUE, sink = 0;
        for (int round = 0; round < 8; round++) { long t0 = System.nanoTime(); sink += j.run(); long el = System.nanoTime() - t0; if (round >= 3) b = Math.min(b, el); }
        if (sink == 42) System.out.print(""); return b / (double) n;
    }
    public static void main(String[] args) {
        int n = 1 << 16; Random r = new Random(121); int[] a = new int[n], b = new int[n]; long[] p = new long[n], q = new long[n];
        for (int i = 0; i < n; i++) { a[i] = r.nextInt(1 << 20) - (1 << 19); b[i] = r.nextInt(1 << 10) + 1; p[i] = r.nextLong(); q[i] = r.nextLong(); }
        long s1 = 0, s2 = 0; for (int i = 0; i < n; i++) { s1 += a[i] + b[i]; s2 += Math.addExact(a[i], b[i]); }
        System.out.println("same sums from + and addExact: " + (s1 == s2) + "; multiplyHigh mine = JDK on all: " + java.util.stream.IntStream.range(0, n).allMatch(i -> MathLab.multiplyHigh(p[i], q[i]) == Math.multiplyHigh(p[i], q[i])));
        System.out.printf("int a + b:              %.2f ns   Math.addExact:      %.2f ns%n", best(() -> { long s = 0; for (int i = 0; i < n; i++) s += a[i] + b[i]; return s; }, n), best(() -> { long s = 0; for (int i = 0; i < n; i++) s += Math.addExact(a[i], b[i]); return s; }, n));
        System.out.printf("int a * b:              %.2f ns   Math.multiplyExact: %.2f ns%n", best(() -> { long s = 0; for (int i = 0; i < n; i++) s += a[i] * b[i]; return s; }, n), best(() -> { long s = 0; for (int i = 0; i < n; i++) s += Math.multiplyExact(a[i], b[i]); return s; }, n));
        System.out.printf("long a * b:             %.2f ns   Math.multiplyExact: %.2f ns (int-sized longs)%n", best(() -> { long s = 0; for (int i = 0; i < n; i++) s += (long) a[i] * b[i]; return s; }, n), best(() -> { long s = 0; for (int i = 0; i < n; i++) s += Math.multiplyExact((long) a[i], (long) b[i]); return s; }, n));
        System.out.printf("multiplyHigh: JDK %.2f ns, my four products %.2f ns, BigInteger %.1f ns%n", best(() -> { long s = 0; for (int i = 0; i < n; i++) s += Math.multiplyHigh(p[i], q[i]); return s; }, n),
            best(() -> { long s = 0; for (int i = 0; i < n; i++) s += MathLab.multiplyHigh(p[i], q[i]); return s; }, n), best(() -> { long s = 0; for (int i = 0; i < n; i++) s += BigInteger.valueOf(p[i]).multiply(BigInteger.valueOf(q[i])).shiftRight(64).longValue(); return s; }, n));
        System.out.printf("a %% b: %.2f ns   Math.floorMod: %.2f ns%n", best(() -> { long s = 0; for (int i = 0; i < n; i++) s += a[i] % b[i]; return s; }, n), best(() -> { long s = 0; for (int i = 0; i < n; i++) s += Math.floorMod(a[i], b[i]); return s; }, n));
    }
}
```

Real output (JDK 21):

```text
same sums from + and addExact: true; multiplyHigh mine = JDK on all: true
int a + b:              1.65 ns   Math.addExact:      2.23 ns
int a * b:              1.92 ns   Math.multiplyExact: 2.77 ns
long a * b:             1.59 ns   Math.multiplyExact: 2.97 ns (int-sized longs)
multiplyHigh: JDK 3.18 ns, my four products 3.54 ns, BigInteger 29.0 ns
a % b: 2.09 ns   Math.floorMod: 6.69 ns
```

Over 7 runs (6 plus the pasted one), per element of a 65,536-element loop that sums the results (best of 5 timed rounds after 3 warm-up rounds):
- **`int` add:** plain `+` 1.65–3.07 ns, `addExact` 2.23–4.44 ns. **`int` multiply:** 1.92–2.43 ns vs 2.70–4.94 ns. **`long` multiply** (of `int`-sized values): 1.59–3.15 ns vs 2.81–5.23 ns. In every run the exact version was the slower one, by 0.5 to 2.5 ns: a check and a branch that is never taken. A loop with an exact call also can't be vectorised as freely (my reading, not measured separately).
- **`multiplyHigh`:** JDK 3.18–4.67 ns, my four-product version 3.54–5.23 ns, `BigInteger` 26.6–29.7 ns. `BigInteger` creates three objects per call, so it's about 6–9x slower than the JDK; use it only when the numbers really don't fit in 64 bits.
- **`floorMod` vs `%`:** 6.39–7.60 ns vs 2.04–2.63 ns (it's `%` plus a sign test and an add). Still tiny; correctness wins.
- **Rule:** use the exact methods wherever an overflow would be a bug (money, sizes, counters, offsets). The cost is a nanosecond or so; a silent wrong number can cost a lot more.

## 5. Patterns in production practice
- **Money in minor units** (`long` cents/paise): add and multiply with `addExact` / `multiplyExact`, so an absurd amount fails loudly instead of turning negative. For rates and rounding, use `BigDecimal`.
- **Sizes and offsets:** `Math.toIntExact(file.length())` before allocating an array; `addExact(offset, length)` before `offset + length > array.length` (the plain sum can overflow and pass the check).
- **Ring buffers and hash buckets:** `floorMod(hash, n)`, never `hash % n` (a negative hash gives a negative index) and never `Math.abs(hash) % n` (`abs(MIN_VALUE)` is negative). For a power-of-two `n`, `hash & (n - 1)` is the same as `floorMod`.
- **Time buckets:** `floorDiv(epochSecond, 3600)` puts 1969-12-31 23:59:59 (-1) in bucket -1, not 0. `java.time` uses `floorDiv` / `floorMod` the same way (from memory).
- **Pages:** `ceilDiv(items, pageSize)` (JDK 18+, from memory) instead of `(items + pageSize - 1) / pageSize`, which can overflow.
- **Binary search midpoint:** `(low + high) >>> 1` instead of `(low + high) / 2`, which overflows for big indices (the bug that sat in `Arrays.binarySearch` for years, from memory).
- **128-bit maths:** `multiplyHigh` / `unsignedMultiplyHigh` for fast hashing, random number generators and fixed-point maths, without `BigInteger`.
- **Catching overflow:** catch `ArithmeticException` near the calculation, and don't rely on its message (section 3).

## 6. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `Math.addExact` / `subtractExact` / `multiplyExact` | the normal operation, or `ArithmeticException` on overflow |
| `Math.negateExact` / `absExact` / `toIntExact` | `-a`, `abs(a)`, `(int) v`, or an exception |
| `Math.divideExact` | `x / y`, or an exception for `MIN / -1` (and "/ by zero") |
| `Math.floorDiv` / `floorMod` | round down; result of `floorMod` has `y`'s sign |
| `Math.ceilDiv` / `ceilMod` | round up; result of `ceilMod` has the opposite sign of `y` |
| `Math.multiplyHigh` / `unsignedMultiplyHigh` | the top 64 bits of the 128-bit product, signed / unsigned |
| `Math.multiplyFull(int, int)` | `(long) x * (long) y` (not used in the lab) |
| `BigInteger.mod` | always 0 or positive; the lab's independent truth for floor and ceil |
| `BigInteger.intValue()` / `longValue()` | the low 32 / 64 bits: exactly what a wrapped Java result looks like |
| `Long.toUnsignedString` | prints a `long` as 0 to 2^64-1 |
| `Integer.toBinaryString` | 32 characters exactly when the sign bit is set (used to print "negative") |

## 7. Common mistakes
1. **Trusting `+` and `*` on `int`/`long`** for anything that can grow: no error, just a wrong number.
2. **`Math.abs(x)` and assuming it's ≥ 0:** not for `MIN_VALUE`. Same for `-x`.
3. **`hash % n` or `Math.abs(hash) % n` as an index:** use `floorMod(hash, n)`.
4. **`x % 2 == 1` to test "odd":** false for negative odd numbers (`-3 % 2` is -1); use `x % 2 != 0` or `(x & 1) == 1`.
5. **Multiplying two `int`s and then widening:** `long total = a * b;` overflows **before** the widening; write `(long) a * b` (that's the planted `MUL_INT_IN_INT`).
6. **Checking overflow after the fact with `if (a + b < 0)`:** only works for positive inputs; use `addExact`.
7. **`(int) someLong`** to "convert": silently keeps the low 32 bits; use `toIntExact`.
8. **Assuming `floorDiv` is exact:** `floorDiv(MIN, -1)` wraps silently.
9. **Checking divide-back for `long` multiply without the `MIN × -1` case** (`MUL_LONG_NO_MIN_TIMES_MINUS1`).
10. **Classifying `ArithmeticException`s by message**, or logging only the message: in hot code it can be `null`.

## 8. Every-corner checklist
- [ ] `addExact`: overflow iff `((x ^ r) & (y ^ r)) < 0`; mixed signs never overflow.
- [ ] `subtractExact`: overflow iff `((x ^ y) & (x ^ r)) < 0`.
- [ ] `multiplyExact(int)`: compute in `long`, check `(int) r == r`. `(long)`: both under 2^31 → fine; else divide back, plus `MIN × -1`.
- [ ] `divideExact`: only `MIN / -1`; zero divisor → "/ by zero".
- [ ] `negateExact` / `absExact` / `toIntExact`: `MIN_VALUE` and out-of-range values throw.
- [ ] `/` and `%` round toward zero; `%` has `x`'s sign.
- [ ] `floorDiv`/`floorMod`: adjust only when signs differ and the division isn't exact; `floorMod` has `y`'s sign.
- [ ] `ceilDiv`/`ceilMod`: adjust only when signs agree and it isn't exact; `ceilMod` has the opposite sign of `y`.
- [ ] `floorDiv(MIN, -1)`, `ceilDiv(MIN, -1)`, `MIN / -1` give `MIN` silently.
- [ ] `multiplyHigh`: signed high halves, unsigned low halves; unsigned version adds `y` if `x < 0` and `x` if `y < 0`.
- [ ] Exception messages may be `null` after warm-up.

## 9. Interview questions with answers
1. **How do you detect integer overflow when adding in Java?** `Math.addExact`; inside it's `((x ^ r) & (y ^ r)) < 0`: the result's sign differs from both inputs.
2. **Why can't two numbers with different signs overflow when added?** The sum lies between them, so it's in range.
3. **How does `multiplyExact(int, int)` work?** Multiply as `long` (never overflows for two `int`s) and check that casting to `int` gives the same value.
4. **And `multiplyExact(long, long)`?** If both absolute values are below 2^31, the product is below 2^62: fine. Otherwise check `r / y == x`, plus the special case `MIN × -1`, where the division overflows too and hides the problem.
5. **Why is `Math.abs(Integer.MIN_VALUE)` negative?** +2^31 doesn't exist in an `int`; negating wraps back to `MIN_VALUE`. Use `absExact` to get an exception.
6. **`%` vs `Math.floorMod`?** `%` keeps the sign of the dividend (`-1 % 24 = -1`); `floorMod` keeps the sign of the divisor (`23`). Use `floorMod` for indices and clocks.
7. **How does `floorDiv` work?** Do `/` (toward zero); if the signs differ and there's a remainder, subtract 1.
8. **Which integer division can overflow?** Only `MIN_VALUE / -1`. `/` returns `MIN_VALUE`; `divideExact` throws.
9. **How do you get the full 128-bit product of two `long`s?** Low half: `x * y`; high half: `Math.multiplyHigh(x, y)` (signed) or `unsignedMultiplyHigh`.
10. **Why might a caught `ArithmeticException` have a `null` message?** HotSpot's `OmitStackTraceInFastThrow`: in hot compiled code it throws a shared pre-built exception. Turn it off with `-XX:-OmitStackTraceInFastThrow` when debugging.
11. **How is overflow handled in other languages?** From memory: C/C++ signed overflow is undefined behaviour; Rust panics in debug builds and wraps in release (with `checked_add` etc.); Python's integers never overflow; Go wraps.

## 10. Scenario-based questions
1. **"A customer's balance showed as -21 million after a big deposit."** `int` (or `long`) overflow in a sum; switch to `long` and `addExact` (or `BigDecimal`), and add a test at the limit.
2. **"Our sharding sends some users to shard -3 and crashes."** `hashCode() % shards` with negative hash codes; use `floorMod`.
3. **"After a few minutes our error logs say `java.lang.ArithmeticException: null` with no stack trace."** The JIT fast-throw; restart with `-XX:-OmitStackTraceInFastThrow` to see where, and log the exception object, not just its message.
4. **"Daily buckets put events from 31 Dec 1969 into 1 Jan 1970's bucket."** `epochSeconds / 86400` rounds -1 toward zero; use `floorDiv`.
5. **"A file upload of 3 GB fails with `NegativeArraySizeException`."** `(int) size` wrapped; use `toIntExact` and stream instead of loading into one array.
6. **"A bounds check `if (off + len > buf.length)` let a bad request through."** `off + len` overflowed to a negative number; check `len > buf.length - off` or use `addExact`.

## 11. Practice tasks and quick revision
**Practice:** [day-121-practice-problems.md](day-121-practice-problems.md): 12 problems.

**Tasks:**
1. Write `addExact` without the XOR trick (using `long`), and check it against `Math.addExact` on random pairs.
2. Measure the cost of `try { addExact } catch` when it **does** throw on every call, with and without `-XX:-OmitStackTraceInFastThrow`.
3. Rewrite a `hash % n` in your own code with `floorMod`, and write the test that fails before the fix.

**Quick revision:**
- `+ - *` wrap silently; `...Exact` throws `ArithmeticException`.
- Add: result sign differs from both → overflow. Subtract: `x`, `y` differ and result differs from `x`.
- Multiply int: do it in `long`. Multiply long: divide back, plus `MIN × -1`.
- `MIN_VALUE` has no positive partner: `abs`, `-`, `/ -1` all give `MIN`.
- `%` sign of `x`; `floorMod` sign of `y`; `ceilMod` the opposite.
- `multiplyHigh` = top half of 128 bits; messages can be `null` in hot code.
