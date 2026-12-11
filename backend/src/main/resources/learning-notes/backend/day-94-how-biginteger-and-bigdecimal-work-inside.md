# Backend Day 94: How BigInteger and BigDecimal Work Inside (a `BigInteger` is an `int signum` and an `int[] mag`: the magnitude in base 2³², most significant int first, never with a leading zero int; it multiplies with schoolbook, Karatsuba or Toom-Cook depending on size, and its bit operations act as if negatives were in infinite two's complement; a `BigDecimal` is an unscaled integer and an `int scale`, kept in a `long` when it fits; `1.10` and `1.1` are `compareTo`-equal but not `equals`; my 120-line copy of the integer arithmetic matched the real class on 2,000 random programs, and multiplying two 5,000-int numbers took 30,557–34,418 us with schoolbook against 2,517–3,048 us with `BigInteger`)

**Goal:**
- Know the layout of `BigInteger`: `signum` (−1, 0, 1) and `mag` (big-endian `int[]`, stripped of leading zeros, empty for zero), plus lazily cached `bitLength`, `bitCount` and `lowestSetBit`; `valueOf(-16..16)` returns shared constants.
- Know how it computes: add and subtract with a carry or borrow per int; multiply by schoolbook below 80 ints, Karatsuba from 80, Toom-Cook 3 from 240 (squares have their own thresholds, 128 and 216); division with Knuth's algorithm D, and Burnikel–Ziegler for big divisors; `toString` by repeated division, recursively above 20 ints.
- Know the semantics people get wrong: `divide` and `remainder` truncate toward zero, `mod` is never negative and throws for a non-positive modulus, `shiftRight` floors, `and`/`or`/`not`/`testBit`/`bitLength` behave like infinite two's complement, and `longValue()` silently keeps the low 64 bits.
- Know the layout of `BigDecimal`: value = unscaled × 10^−scale; `intCompact` (a `long`, or `INFLATED`) or `intVal` (a `BigInteger`); `precision` cached; `equals` compares the scale too while `compareTo` doesn't; `hashCode` = 31 × unscaled.hashCode() + scale; `new BigDecimal(0.1)` against `valueOf(0.1)`; exact division throws for 1/3; the eight rounding modes.
- Ready for: "How does BigInteger store a number?", "Why is BigInteger slow, and how slow?", "Why are 1.10 and 1.1 not equal?", "What goes wrong with BigDecimal in a HashSet?", "new BigDecimal(0.1) vs BigDecimal.valueOf(0.1)?", "Why does divide throw?", "HALF_UP vs HALF_EVEN?", "What does -5 >> 1 give for a BigInteger?".

**Run:** `java --add-opens java.base/java.math=ALL-UNNAMED BigLab.java` on JDK 21 (about 6 s; the flag lets the lab read the JDK's private fields by reflection). The timed part: `java BigTimed.java` (about 3 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. Field names (`signum`, `mag`, `intCompact`, `intVal`, `precision`) and the threshold constants are JDK 21's private internals, read by reflection; other versions may differ.
- `BigLab` printed the same output on 6 runs (md5 `d0c27899`); the pasted output is a 7th.
- **The model check (part C)** uses the **real `BigInteger` as the reference**:
  - **`MB`** is my copy: a sign and a big-endian `int[]` magnitude, with add, subtract, schoolbook multiply, bit-by-bit long division, `mod`, shifts, `bitLength` and `toString`, written from how I understand the rules, not from the JDK's code. It never calls `BigInteger`'s arithmetic (the converter `real(...)` builds the starting values with shifts and `or`).
  - **Each of 2,000 random programs** makes 30 steps on a value: add, subtract, `x − x`, multiply, square, divide, remainder, `mod`, `shiftLeft` and `shiftRight` by 0 to 69 bits, or a fresh value. Values are 0 to 6 ints, or 80 to 279 ints one time in 12, built from ints that are often 0, `0xFFFFFFFF`, 1 or `0x80000000` so carries, borrows and powers of two come up. Division only runs on values of up to 24 ints, because my division walks one bit at a time.
  - After every step the real `signum` and `mag` fields must equal mine (so leading zeros and the sign of zero count), and so must `bitLength()`, and `toString()` while the value is at most 40 ints. 0 of 2,000 programs differed (56,645 steps; the real class multiplied 4,489 times by schoolbook, 34 times by Karatsuba and 29 times by Toom-Cook, by its thresholds as I read its source, plus 1,473 squares), so my schoolbook results match its faster algorithms bit for bit.
  - **12 planted bugs** in `MB`, each changing one rule; all 12 were caught, by 275 to 2,000 programs.
- **The rounding check (part E)** compares my `setScale` for a `long` unscaled value (truncating division, then a remainder test per mode) with the real `BigDecimal.setScale` on 20,000 random (value, scale, new scale) triples in all 8 modes: 0 of 160,000 differed, 4 planted bugs were caught. The HALF_UP and HALF_DOWN bugs both flip exactly the ties, so they are caught by the same 1,035 cases.
- `BigTimed` warms each size before timing it and checks that my schoolbook product equals `BigInteger.multiply` at every size and that the `BigDecimal` total equals the `long` total; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **What I changed after a run:**
  - Part D first claimed the `precision` field of `new BigDecimal("123.456")` was "not computed yet" before calling `precision()`; the run showed 6, because the string constructor counts the digits while parsing. The lab now prints that and shows the lazy case with `valueOf(123456, 3)`, which is 0 before the call.
  - The planted bug "a zero result keeps a sign" made the real `divideAndRemainder` divide by zero (my zero kept a sign, so the guard didn't skip it); the guard now also checks the real divisor, and a mutant that throws now counts as a difference.
  - Part E's fourth planted bug ("UP skips a negative remainder") flipped exactly the same cases as the FLOOR bug, so I replaced it with the HALF_DOWN bug, and I simplified how the new scale is drawn (1 to 6 places fewer).
  - `BigTimed`'s first run had the real class slower than my schoolbook at 200 ints (131 against 54 us) because its Karatsuba code had not been compiled yet and another job was running; it now warms each size first, and N went from 5,000,000 to 2,000,000 prices to keep memory down. All 7 timed runs were made after that change.
- **What the runs showed:**
  - **Layout:** 2³² − 1 is one int `ffffffff` (no sign bit needed, since the sign is separate); 2³² is two ints; −2³² has the same `mag` with `signum` −1; zero has an empty `mag`.
  - **Semantics:** `-5 >> 1` is −3 (floor) while `-5 / 2` is −2; `-5 % 3` gives remainder −2 and `mod` 1; `bitLength(-128)` is 7; `toByteArray()` of 128 is `[0, -128]`; `2^64.longValue()` is 0.
  - **BigDecimal:** `1.10` is `110` with scale 2 in a `long`; `9223372036854775808` (one past `Long.MAX_VALUE`) is `INFLATED` with a `BigInteger`; `1.10` and `1.1` have hash codes 3,412 and 342 and make a `HashSet` of 2 but a `TreeSet` of 1.
  - **Timed:** multiplying two 5,000-int (48,164-digit) numbers took 30,557–34,418 us with my schoolbook and 2,517–3,048 us with `BigInteger` (10.1–13.6 times faster); at 50 ints both are schoolbook and took 2–4 against 3–4 us. Summing 2,000,000 prices took 766–931 us in `long` cents, 1,228–1,341 us in `double`, 19,112–23,932 us in `BigDecimal` and 68,512–72,319 us when every value needed 21+ digits.
- It builds on backend Day 42 (money, `BigDecimal` and rounding), backend Day 71 (bits and binary data) and backend Day 72 (floating point in Java).

---

## 1. Simple explanation
> **In one line:** a `BigInteger` writes a number as a list of "digits" in base 4,294,967,296 (one `int` each) plus a separate plus/minus sign, and does the school arithmetic you learned, only faster tricks kick in for huge numbers; a `BigDecimal` is a `BigInteger`-style whole number plus a note saying where the decimal point goes.
>
> **Picture:** an abacus with as many rods as you need, each rod counting up to four billion, and a card on the side saying "+" or "−"; for decimals, a second card saying "move the point 2 places left".

- **Arbitrary size:** the array grows as needed, so 20000! (77,338 digits) is just an array of about 8,000 ints. Each operation makes a new object: like `String`, both classes are immutable.
- **Sign and magnitude, not two's complement:** the array holds the absolute value. Methods that talk about bits (`and`, `not`, `testBit`, `shiftRight`, `toByteArray`) pretend the number is in two's complement with infinitely many sign bits, so they agree with what `int` and `long` do.
- **Decimal for money:** `0.1` cannot be written exactly in binary, but `BigDecimal` stores `1` with scale 1, so `0.1 + 0.2` is exactly `0.3`. The cost is speed: summing prices was about 20 to 30 times slower than `long` cents here.

## 2. Key definitions
> **In one line:** signum, magnitude, limb, normalisation, Karatsuba, Toom-Cook, unscaled value, scale, precision, intCompact, INFLATED, MathContext, rounding mode.
>
> **Picture:** the labels on the abacus.

- **`signum`:** −1, 0 or 1. Zero always has signum 0 and an empty magnitude, so there is exactly one zero.
- **`mag` (magnitude):** the absolute value as unsigned 32-bit ints, most significant first. Each int is sometimes called a **limb** (a "digit" in base 2³²).
- **Normalised:** no leading zero ints. Equality, `hashCode` and comparisons rely on it.
- **Karatsuba:** multiplies by splitting each number into two halves and using 3 half-size multiplies instead of 4: about n^1.585 instead of n².
- **Toom-Cook 3:** splits into three parts and uses 5 third-size multiplies: about n^1.465.
- **Burnikel–Ziegler:** a recursive division that uses the fast multiplies; JDK uses it when the divisor is at least 80 ints and the dividend is at least 40 ints longer (as I read the source).
- **Unscaled value and scale:** a `BigDecimal` equals unscaled × 10^−scale. `1.10` is 110 with scale 2; `1E+3` is 1 with scale −3.
- **Precision:** the number of decimal digits in the unscaled value (`123.456` has 6).
- **`intCompact` and `INFLATED`:** the unscaled value as a `long` when it fits; otherwise `intCompact` holds the marker `Long.MIN_VALUE` (`INFLATED`) and `intVal` holds a `BigInteger`.
- **`MathContext`:** a precision and a rounding mode, for operations whose exact result may be endless (`DECIMAL64` is 16 digits, `HALF_EVEN`).
- **`RoundingMode`:** UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN and UNNECESSARY (throw if rounding would be needed).

## 3. The program: the real classes, then my copy checked against them
> **In one line:** look inside real numbers by reflection, then check my schoolbook copy against the real `BigInteger` on 2,000 random programs and my rounding against the real `setScale` on 160,000 cases.
>
> **Picture:** opening the abacus, then building a second one by hand and checking that they show the same beads after every move.

```java
import java.lang.reflect.*;
import java.math.*;
import java.util.*;

public class BigLab {                                                           // Backend Day 94: how BigInteger and BigDecimal work inside (run with --add-opens java.base/java.math=ALL-UNNAMED)
    static Field f(Class<?> c, String n) throws Exception { Field x = c.getDeclaredField(n); x.setAccessible(true); return x; }
    static Field SIG, MAG, ICOMP, IVAL, PREC;
    static int[] mag(BigInteger b) throws Exception { return (int[]) MAG.get(b); }
    static String hex(int[] m) { StringJoiner j = new StringJoiner(" ", "[", "]"); for (int w : m) j.add(String.format("%08x", w)); return j.toString(); }

    // ---------------- C. my copy of BigInteger: a sign and a big-endian int[] magnitude, schoolbook arithmetic ----------------
    static String BUG = ""; static boolean bug(String n) { return BUG.equals(n); }
    static final String[] MUTANTS = {"add drops the final carry", "subtract forgets the borrow", "leading zero ints are not stripped",
        "a product takes the first operand's sign", "multiply drops the carry out of each row", "divide rounds toward minus infinity",
        "the remainder takes the divisor's sign", "mod can return a negative result", "shiftRight of a negative rounds toward zero",
        "bitLength of a negative counts the magnitude's bits", "toString doesn't pad inner 9-digit chunks", "a zero result keeps a sign"};
    static final long M = 0xFFFFFFFFL;
    record MB(int sign, int[] mag) {}
    static int[] strip(int[] a) { if (bug(MUTANTS[2])) return a; int i = 0; while (i < a.length && a[i] == 0) i++; return Arrays.copyOfRange(a, i, a.length); }
    static boolean isZero(int[] a) { for (int w : a) if (w != 0) return false; return true; }
    static MB mk(int sign, int[] mag) { mag = strip(mag); return new MB(isZero(mag) && !bug(MUTANTS[11]) ? 0 : sign, mag); }
    static int cmpMag(int[] a, int[] b) {
        int i = 0, j = 0; while (i < a.length && a[i] == 0) i++; while (j < b.length && b[j] == 0) j++;
        if (a.length - i != b.length - j) return a.length - i < b.length - j ? -1 : 1;
        for (; i < a.length; i++, j++) if (a[i] != b[j]) return (a[i] & M) < (b[j] & M) ? -1 : 1;
        return 0;
    }
    static int[] addMag(int[] a, int[] b) {
        int n = Math.max(a.length, b.length); int[] r = new int[n + 1]; long carry = 0;
        for (int k = 0; k < n; k++) { long s = (k < a.length ? a[a.length - 1 - k] & M : 0) + (k < b.length ? b[b.length - 1 - k] & M : 0) + carry; r[n - k] = (int) s; carry = s >>> 32; }
        if (!bug(MUTANTS[0])) r[0] = (int) carry;
        return r;
    }
    static int[] subMag(int[] a, int[] b) {                                     // a >= b
        int[] r = new int[a.length]; long borrow = 0;
        for (int k = 0; k < a.length; k++) { long d = (a[a.length - 1 - k] & M) - (k < b.length ? b[b.length - 1 - k] & M : 0) - borrow; r[a.length - 1 - k] = (int) d; borrow = d < 0 && !bug(MUTANTS[1]) ? 1 : 0; }
        return r;
    }
    static MB add(MB x, MB y) {
        if (x.sign == 0 && isZero(x.mag)) return y; if (y.sign == 0 && isZero(y.mag)) return x;
        if (x.sign == y.sign) return mk(x.sign, addMag(x.mag, y.mag));
        int c = cmpMag(x.mag, y.mag);
        if (c == 0) return mk(bug(MUTANTS[11]) ? x.sign : 0, new int[0]);
        return c > 0 ? mk(x.sign, subMag(x.mag, y.mag)) : mk(y.sign, subMag(y.mag, x.mag));
    }
    static MB neg(MB x) { return new MB(-x.sign, x.mag); }
    static MB mul(MB x, MB y) {
        int[] a = x.mag, b = y.mag; int[] r = new int[a.length + b.length];
        for (int i = b.length - 1; i >= 0; i--) {
            long carry = 0; int k = i + a.length;
            for (int j = a.length - 1; j >= 0; j--, k--) { long p = (a[j] & M) * (b[i] & M) + (r[k] & M) + carry; r[k] = (int) p; carry = p >>> 32; }
            if (!bug(MUTANTS[4])) r[k] = (int) carry;
        }
        return mk(bug(MUTANTS[3]) ? x.sign : x.sign * y.sign, r);
    }
    static int[][] divMag(int[] a, int[] b) {                                   // unsigned long division, one bit at a time: {quotient, remainder}
        int[] q = new int[a.length], r = new int[b.length + 1];
        for (int bit = a.length * 32 - 1; bit >= 0; bit--) {
            for (int k = 0; k < r.length; k++) r[k] = (r[k] << 1) | (k + 1 < r.length ? r[k + 1] >>> 31 : 0);
            r[r.length - 1] |= (a[a.length - 1 - bit / 32] >>> (bit % 32)) & 1;
            if (cmpMag(r, b) >= 0) { r = subMag(r, b); q[a.length - 1 - bit / 32] |= 1 << (bit % 32); }
        }
        return new int[][]{q, r};
    }
    static MB[] divRem(MB x, MB y) {
        int[][] qr = divMag(x.mag, y.mag); MB q = mk(x.sign * y.sign, qr[0]), r = mk(bug(MUTANTS[6]) ? y.sign : x.sign, qr[1]);
        if (bug(MUTANTS[5]) && x.sign * y.sign < 0 && r.sign != 0) { q = add(q, new MB(-1, new int[]{1})); r = add(r, y); }
        return new MB[]{q, r};
    }
    static MB mod(MB x, MB m) { MB r = divRem(x, m)[1]; return r.sign < 0 && !bug(MUTANTS[7]) ? add(r, m) : r; }
    static MB shl(MB x, int n) {
        int words = n / 32, bits = n % 32; int[] r = new int[x.mag.length + words + 1];
        for (int i = 0; i < x.mag.length; i++) { long v = (x.mag[i] & M) << bits; int pos = i + 1; r[pos] |= (int) v; r[pos - 1] |= (int) (v >>> 32); }
        return mk(x.sign, r);
    }
    static MB shr(MB x, int n) {
        int len = x.mag.length, words = n / 32, bits = n % 32; boolean lost = false;
        for (int k = 0; k < len; k++) { int w = x.mag[len - 1 - k]; if (k < words) lost |= w != 0; else if (k == words) lost |= bits > 0 && (w << (32 - bits)) != 0; }
        int keep = Math.max(0, len - words); int[] r = new int[keep];
        for (int i = 0; i < keep; i++) { long hi = i > 0 ? x.mag[i - 1] & M : 0; long v = ((hi << 32) | (x.mag[i] & M)) >>> bits; r[i] = (int) v; }
        MB out = mk(x.sign, r);
        if (x.sign < 0 && lost && !bug(MUTANTS[8])) out = add(out, new MB(-1, new int[]{1}));
        return out;
    }
    static int bitLen(MB x) {
        int[] m = strip(x.mag); int i = 0; while (i < m.length && m[i] == 0) i++; if (i == m.length) return 0;
        int bits = (m.length - i - 1) * 32 + 32 - Integer.numberOfLeadingZeros(m[i]);
        if (x.sign < 0 && !bug(MUTANTS[9])) { boolean pow2 = Integer.bitCount(m[i]) == 1; for (int k = i + 1; k < m.length; k++) pow2 &= m[k] == 0; if (pow2) bits--; }
        return bits;
    }
    static String str(MB x) {
        int[] m = x.mag.clone(); List<Integer> chunks = new ArrayList<>();
        while (!isZero(m)) { long rem = 0; for (int i = 0; i < m.length; i++) { long cur = (rem << 32) | (m[i] & M); m[i] = (int) (cur / 1_000_000_000L); rem = cur % 1_000_000_000L; } chunks.add((int) rem); }
        if (chunks.isEmpty()) return "0";
        StringBuilder b = new StringBuilder(x.sign < 0 ? "-" : ""); b.append(chunks.get(chunks.size() - 1));
        for (int i = chunks.size() - 2; i >= 0; i--) b.append(bug(MUTANTS[10]) ? String.valueOf(chunks.get(i)) : String.format("%09d", chunks.get(i)));
        return b.toString();
    }
    static BigInteger real(MB x) { BigInteger b = BigInteger.ZERO; for (int w : x.mag) b = b.shiftLeft(32).or(BigInteger.valueOf(w & M)); return x.sign < 0 ? b.negate() : b; }

    static int[] rmag(Random r, int len) { int[] m = new int[len]; for (int i = 0; i < len; i++) m[i] = switch (r.nextInt(6)) { case 0 -> 0; case 1 -> -1; case 2 -> 1; case 3 -> 0x80000000; default -> r.nextInt(); }; return m; }
    static MB rval(Random r) {
        int len = r.nextInt(12) == 0 ? 80 + r.nextInt(200) : r.nextInt(7);
        MB v = mk(r.nextBoolean() ? 1 : -1, rmag(r, len)); return v;
    }
    static long[] stats = new long[5];                                          // steps, schoolbook, Karatsuba, Toom-Cook, squares
    static final int KARA = 80, TOOM = 240;
    static String program(long seed) throws Exception {                         // null if my copy and the real BigInteger agree after every step
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); MB x = rval(r); BigInteger rx = real(x);
        for (int step = 0; step < 30; step++) {
            MB y = rval(r); BigInteger ry = real(y); String what;
            switch (r.nextInt(10)) {
                case 0, 1 -> { x = add(x, y); rx = rx.add(ry); what = "add"; }
                case 2 -> { x = add(x, neg(y)); rx = rx.subtract(ry); what = "subtract"; }
                case 3 -> { x = add(x, neg(x)); rx = rx.subtract(rx); what = "x - x"; }
                case 4 -> { if (r.nextInt(4) == 0) { x = mul(x, x); rx = rx.multiply(rx); stats[4]++; what = "square"; } else { tally(rx, ry); x = mul(x, y); rx = rx.multiply(ry); what = "multiply"; } }
                case 5 -> { if (y.sign == 0 || ry.signum() == 0 || x.mag.length > 24) continue; MB[] qr = divRem(x, y); BigInteger[] rq = rx.divideAndRemainder(ry);
                            if (r.nextBoolean()) { x = qr[0]; rx = rq[0]; what = "divide"; } else { x = qr[1]; rx = rq[1]; what = "remainder"; } }
                case 6 -> { if (y.sign == 0 || ry.signum() == 0 || x.mag.length > 24) continue; MB m = new MB(1, y.mag); x = mod(x, m); rx = rx.mod(ry.abs()); what = "mod"; }
                case 7 -> { int n = r.nextInt(70); x = shl(x, n); rx = rx.shiftLeft(n); what = "shiftLeft " + n; }
                case 8 -> { int n = r.nextInt(70); x = shr(x, n); rx = rx.shiftRight(n); what = "shiftRight " + n; }
                default -> { x = y; rx = ry; what = "new value"; }
            }
            stats[0]++;
            if (x.mag.length > 300) { x = rval(r); rx = real(x); }
            if (rx.signum() != x.sign || !Arrays.equals(mag(rx), x.mag)) return what + ": fields differ";
            if (rx.bitLength() != bitLen(x)) return what + ": bitLength " + rx.bitLength() + " vs " + bitLen(x);
            if (x.mag.length <= 40 && !rx.toString().equals(str(x))) return what + ": toString differs";
        }
        return null;
    }
    static void tally(BigInteger a, BigInteger b) throws Exception {           // which algorithm JDK 21's multiply picks, by the thresholds as I read its source
        int xl = mag(a).length, yl = mag(b).length;
        if (xl < KARA || yl < KARA) stats[1]++; else if (xl < TOOM && yl < TOOM) stats[2]++; else stats[3]++;
    }
    static int fails() throws Exception { int f = 0; for (int s = 1; s <= 2_000; s++) { String w; try { w = program(s); } catch (RuntimeException e) { w = "threw " + e; } if (w != null) f++; } return f; }

    // ---------------- E. my copy of BigDecimal.setScale for a long unscaled value, all eight rounding modes ----------------
    static final String[] RMUT = {"HALF_UP rounds a tie toward zero", "HALF_EVEN checks the remainder's parity, not the quotient's", "FLOOR rounds negatives toward zero", "HALF_DOWN rounds a tie away from zero"};
    static String RBUG = "";
    static String miniSetScale(long u, int s, int ns, RoundingMode mode) {
        long d = 1; for (int i = 0; i < s - ns; i++) d *= 10;
        long q = u / d, rem = u % d; int sign = Long.signum(u);
        if (rem != 0) {
            long twice = Math.abs(rem) * 2; int half = Long.compare(twice, d);   // -1 below a half, 0 a tie, 1 above
            boolean away = switch (mode) {
                case UP -> true;
                case DOWN -> false;
                case CEILING -> sign > 0;
                case FLOOR -> sign < 0 && !RBUG.equals(RMUT[2]);
                case HALF_UP -> half > 0 || (half == 0 && !RBUG.equals(RMUT[0]));
                case HALF_DOWN -> half > 0 || (half == 0 && RBUG.equals(RMUT[3]));
                case HALF_EVEN -> half > 0 || (half == 0 && ((RBUG.equals(RMUT[1]) ? Math.abs(rem) : Math.abs(q)) % 2 == 1));
                case UNNECESSARY -> throw new ArithmeticException("Rounding necessary");
            };
            if (away) q += sign;
        }
        return q + "E-" + ns;
    }
    static long rlong(Random r) {
        return switch (r.nextInt(6)) { case 0 -> r.nextInt(2001) - 1000; case 1 -> (r.nextInt(400) - 200) * 5L; case 2 -> r.nextLong();
            case 3 -> r.nextBoolean() ? Long.MAX_VALUE - r.nextInt(3) : Long.MIN_VALUE + r.nextInt(3); case 4 -> (r.nextInt(2_000_001) - 1_000_000) * 50L + (r.nextBoolean() ? 0 : 5); default -> r.nextInt(); };
    }
    static int roundFails(long[] count) {
        Random r = new Random(94); int bad = 0;
        for (int i = 0; i < 20_000; i++) {
            long u = rlong(r); int s = r.nextInt(8), ns = s - 1 - r.nextInt(6);
            for (RoundingMode mode : RoundingMode.values()) {
                String mine, real; count[0]++;
                try { mine = miniSetScale(u, s, ns, mode); } catch (ArithmeticException e) { mine = "throws"; }
                try { BigDecimal v = BigDecimal.valueOf(u, s).setScale(ns, mode); real = v.unscaledValue() + "E-" + v.scale(); } catch (ArithmeticException e) { real = "throws"; count[1]++; }
                if (!mine.equals(real)) bad++;
            }
        }
        return bad;
    }
    static String dec(BigDecimal d) throws Exception {
        long ic = (long) ICOMP.get(d); Object iv = IVAL.get(d);
        return String.format("intCompact %s, intVal %s, scale %d", ic == Long.MIN_VALUE ? "INFLATED" : String.valueOf(ic), iv == null ? "null" : "set", d.scale());
    }

    public static void main(String[] a) throws Exception {
        SIG = f(BigInteger.class, "signum"); MAG = f(BigInteger.class, "mag"); ICOMP = f(BigDecimal.class, "intCompact"); IVAL = f(BigDecimal.class, "intVal"); PREC = f(BigDecimal.class, "precision");

        System.out.println("A. BigInteger = int signum (-1, 0, 1) + int[] mag (the magnitude, big-endian, no leading zero ints)");
        for (String s : new String[]{"0", "1", "-1", "4294967295", "4294967296", "-4294967296", "18446744073709551615", "100000000000000000000"}) {
            BigInteger b = new BigInteger(s); System.out.printf("  %-22s signum %2d, mag %s (%d ints), bitLength %d%n", s, (int) SIG.get(b), hex(mag(b)), mag(b).length, b.bitLength());
        }
        System.out.printf("  valueOf(16) == valueOf(16) %b, valueOf(17) == valueOf(17) %b, valueOf(-16) == valueOf(-16) %b (cached -16..16)%n",
            BigInteger.valueOf(16) == BigInteger.valueOf(16), BigInteger.valueOf(17) == BigInteger.valueOf(17), BigInteger.valueOf(-16) == BigInteger.valueOf(-16));
        StringJoiner th = new StringJoiner(", ");
        for (String n : new String[]{"KARATSUBA_THRESHOLD", "TOOM_COOK_THRESHOLD", "KARATSUBA_SQUARE_THRESHOLD", "TOOM_COOK_SQUARE_THRESHOLD", "BURNIKEL_ZIEGLER_THRESHOLD", "SCHOENHAGE_BASE_CONVERSION_THRESHOLD"})
            th.add(n + " " + f(BigInteger.class, n).get(null));
        System.out.println("  thresholds in ints: " + th);

        System.out.println("B. bit operations act as if the number were in infinite two's complement");
        BigInteger m5 = BigInteger.valueOf(-5);
        System.out.printf("  -5 >> 1 = %s (floor, like int's %d); -5 / 2 = %s (toward zero); -5 %% 3: remainder %s, mod %s%n", m5.shiftRight(1), -5 >> 1, m5.divide(BigInteger.TWO), m5.remainder(BigInteger.valueOf(3)), m5.mod(BigInteger.valueOf(3)));
        System.out.printf("  -5 & 0xFF = %s, ~5 = %s, -5 testBit(1) %b, bitCount(-5) %d (bits that differ from the sign), bitLength(-128) %d, bitLength(128) %d%n",
            m5.and(BigInteger.valueOf(0xFF)), BigInteger.valueOf(5).not(), m5.testBit(1), m5.bitCount(), BigInteger.valueOf(-128).bitLength(), BigInteger.valueOf(128).bitLength());
        System.out.printf("  toByteArray: 128 -> %s, -1 -> %s, 255 -> %s (minimal two's complement, big-endian)%n",
            Arrays.toString(BigInteger.valueOf(128).toByteArray()), Arrays.toString(BigInteger.valueOf(-1).toByteArray()), Arrays.toString(BigInteger.valueOf(255).toByteArray()));
        try { BigInteger.TEN.mod(BigInteger.valueOf(-3)); } catch (ArithmeticException e) { System.out.println("  10 mod -3 throws ArithmeticException: " + e.getMessage()); }
        BigInteger big = BigInteger.ONE.shiftLeft(64);
        System.out.printf("  2^64: longValue() %d (silently the low 64 bits), longValueExact() ", big.longValue());
        try { big.longValueExact(); } catch (ArithmeticException e) { System.out.println("throws: " + e.getMessage()); }

        System.out.println("C. my copy (sign + int[] magnitude, schoolbook multiply, bit-by-bit division) against the real BigInteger");
        int realFails = fails();
        System.out.printf("  %d of 2,000 random programs differ (%,d steps; multiplies by the real class's rule: %,d schoolbook, %,d Karatsuba, %,d Toom-Cook; %,d squares)%n",
            realFails, stats[0], stats[1], stats[2], stats[3], stats[4]);
        int killed = 0;
        for (String mu : MUTANTS) { BUG = mu; int fl = fails(); BUG = ""; if (fl > 0) killed++; System.out.printf("    %-52s differs in %,6d programs%n", mu, fl); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " planted bugs caught");

        System.out.println("D. BigDecimal = unscaled value x 10^-scale; the unscaled value sits in a long (intCompact) when it fits, else a BigInteger (intVal)");
        for (String s : new String[]{"1.10", "123.456", "-0.00", "9223372036854775807", "9223372036854775808", "1E+3"}) System.out.printf("  %-20s %s%n", s, dec(new BigDecimal(s)));
        BigDecimal p = new BigDecimal("123.456"), q = BigDecimal.valueOf(123456, 3); int pf = (int) PREC.get(p), before = (int) PREC.get(q); int pr = q.precision();
        System.out.printf("  precision field (0 = not computed yet): new BigDecimal(\"123.456\") %d already; valueOf(123456, 3) %d before precision(), %d returned, %d cached after%n", pf, before, pr, (int) PREC.get(q));
        BigDecimal a1 = new BigDecimal("1.10"), a2 = new BigDecimal("1.1");
        System.out.printf("  1.10 vs 1.1: equals %b, compareTo %d, hashCodes %d and %d; HashSet of both has %d, TreeSet has %d%n", a1.equals(a2), a1.compareTo(a2), a1.hashCode(), a2.hashCode(),
            new HashSet<>(List.of(a1, a2)).size(), new TreeSet<>(List.of(a1, a2)).size());
        BigDecimal h = new BigDecimal("100");
        System.out.printf("  100.stripTrailingZeros(): %s (scale %d), toPlainString %s; 0.000 stripped: %s%n", h.stripTrailingZeros(), h.stripTrailingZeros().scale(), h.stripTrailingZeros().toPlainString(), new BigDecimal("0.000").stripTrailingZeros());
        System.out.printf("  new BigDecimal(0.1) = %s%n  BigDecimal.valueOf(0.1) = %s (goes through Double.toString)%n", new BigDecimal(0.1), BigDecimal.valueOf(0.1));
        try { BigDecimal.ONE.divide(BigDecimal.valueOf(3)); } catch (ArithmeticException e) { System.out.println("  1 / 3 with no MathContext throws: " + e.getMessage()); }
        System.out.printf("  1 / 3 with DECIMAL64: %s; 10 / 4: %s; 1.10 + 2.205 = %s (scale = max); 1.10 x 2.205 = %s (scale = sum)%n",
            BigDecimal.ONE.divide(BigDecimal.valueOf(3), MathContext.DECIMAL64), BigDecimal.TEN.divide(BigDecimal.valueOf(4)), a1.add(new BigDecimal("2.205")), a1.multiply(new BigDecimal("2.205")));

        System.out.println("E. setScale with each rounding mode: my copy (long division and a remainder test) against the real BigDecimal");
        long[] cnt = new long[2]; int rb = roundFails(cnt);
        System.out.printf("  %d of %,d (value, scale, mode) cases differ (%,d of them throw for UNNECESSARY)%n", rb, cnt[0], cnt[1]);
        int rk = 0; for (String mu : RMUT) { RBUG = mu; int fl = roundFails(new long[2]); RBUG = ""; if (fl > 0) rk++; System.out.printf("    %-60s differs in %,6d cases%n", mu, fl); }
        System.out.println("  " + rk + "/" + RMUT.length + " planted bugs caught");
        StringBuilder t = new StringBuilder("  2.5, -2.5, 1.15 to 0/0/1 places:");
        for (RoundingMode mode : RoundingMode.values()) { if (mode == RoundingMode.UNNECESSARY) continue;
            t.append(' ').append(mode).append(' ').append(new BigDecimal("2.5").setScale(0, mode)).append('/').append(new BigDecimal("-2.5").setScale(0, mode)).append('/').append(new BigDecimal("1.15").setScale(1, mode)); }
        System.out.println(t);
    }
}
```

Real output (JDK 21):

```text
A. BigInteger = int signum (-1, 0, 1) + int[] mag (the magnitude, big-endian, no leading zero ints)
  0                      signum  0, mag [] (0 ints), bitLength 0
  1                      signum  1, mag [00000001] (1 ints), bitLength 1
  -1                     signum -1, mag [00000001] (1 ints), bitLength 0
  4294967295             signum  1, mag [ffffffff] (1 ints), bitLength 32
  4294967296             signum  1, mag [00000001 00000000] (2 ints), bitLength 33
  -4294967296            signum -1, mag [00000001 00000000] (2 ints), bitLength 32
  18446744073709551615   signum  1, mag [ffffffff ffffffff] (2 ints), bitLength 64
  100000000000000000000  signum  1, mag [00000005 6bc75e2d 63100000] (3 ints), bitLength 67
  valueOf(16) == valueOf(16) true, valueOf(17) == valueOf(17) false, valueOf(-16) == valueOf(-16) true (cached -16..16)
  thresholds in ints: KARATSUBA_THRESHOLD 80, TOOM_COOK_THRESHOLD 240, KARATSUBA_SQUARE_THRESHOLD 128, TOOM_COOK_SQUARE_THRESHOLD 216, BURNIKEL_ZIEGLER_THRESHOLD 80, SCHOENHAGE_BASE_CONVERSION_THRESHOLD 20
B. bit operations act as if the number were in infinite two's complement
  -5 >> 1 = -3 (floor, like int's -3); -5 / 2 = -2 (toward zero); -5 % 3: remainder -2, mod 1
  -5 & 0xFF = 251, ~5 = -6, -5 testBit(1) true, bitCount(-5) 1 (bits that differ from the sign), bitLength(-128) 7, bitLength(128) 8
  toByteArray: 128 -> [0, -128], -1 -> [-1], 255 -> [0, -1] (minimal two's complement, big-endian)
  10 mod -3 throws ArithmeticException: BigInteger: modulus not positive
  2^64: longValue() 0 (silently the low 64 bits), longValueExact() throws: BigInteger out of long range
C. my copy (sign + int[] magnitude, schoolbook multiply, bit-by-bit division) against the real BigInteger
  0 of 2,000 random programs differ (56,645 steps; multiplies by the real class's rule: 4,489 schoolbook, 34 Karatsuba, 29 Toom-Cook; 1,473 squares)
    add drops the final carry                            differs in    275 programs
    subtract forgets the borrow                          differs in  1,903 programs
    leading zero ints are not stripped                   differs in  2,000 programs
    a product takes the first operand's sign             differs in  1,126 programs
    multiply drops the carry out of each row             differs in  1,564 programs
    divide rounds toward minus infinity                  differs in    980 programs
    the remainder takes the divisor's sign               differs in  1,155 programs
    mod can return a negative result                     differs in    855 programs
    shiftRight of a negative rounds toward zero          differs in    961 programs
    bitLength of a negative counts the magnitude's bits  differs in    504 programs
    toString doesn't pad inner 9-digit chunks            differs in  1,938 programs
    a zero result keeps a sign                           differs in  1,988 programs
  12/12 planted bugs caught
D. BigDecimal = unscaled value x 10^-scale; the unscaled value sits in a long (intCompact) when it fits, else a BigInteger (intVal)
  1.10                 intCompact 110, intVal null, scale 2
  123.456              intCompact 123456, intVal null, scale 3
  -0.00                intCompact 0, intVal null, scale 2
  9223372036854775807  intCompact 9223372036854775807, intVal set, scale 0
  9223372036854775808  intCompact INFLATED, intVal set, scale 0
  1E+3                 intCompact 1, intVal null, scale -3
  precision field (0 = not computed yet): new BigDecimal("123.456") 6 already; valueOf(123456, 3) 0 before precision(), 6 returned, 6 cached after
  1.10 vs 1.1: equals false, compareTo 0, hashCodes 3412 and 342; HashSet of both has 2, TreeSet has 1
  100.stripTrailingZeros(): 1E+2 (scale -2), toPlainString 100; 0.000 stripped: 0
  new BigDecimal(0.1) = 0.1000000000000000055511151231257827021181583404541015625
  BigDecimal.valueOf(0.1) = 0.1 (goes through Double.toString)
  1 / 3 with no MathContext throws: Non-terminating decimal expansion; no exact representable decimal result.
  1 / 3 with DECIMAL64: 0.3333333333333333; 10 / 4: 2.5; 1.10 + 2.205 = 3.305 (scale = max); 1.10 x 2.205 = 2.42550 (scale = sum)
E. setScale with each rounding mode: my copy (long division and a remainder test) against the real BigDecimal
  0 of 160,000 (value, scale, mode) cases differ (19,064 of them throw for UNNECESSARY)
    HALF_UP rounds a tie toward zero                             differs in  1,035 cases
    HALF_EVEN checks the remainder's parity, not the quotient's  differs in    572 cases
    FLOOR rounds negatives toward zero                           differs in  9,430 cases
    HALF_DOWN rounds a tie away from zero                        differs in  1,035 cases
  4/4 planted bugs caught
  2.5, -2.5, 1.15 to 0/0/1 places: UP 3/-3/1.2 DOWN 2/-2/1.1 CEILING 3/-2/1.2 FLOOR 2/-3/1.1 HALF_UP 3/-3/1.2 HALF_DOWN 2/-2/1.1 HALF_EVEN 2/-2/1.2
```

- **Part A:** the sign is separate, so `4294967295` fits in one int (`ffffffff`) even though, as a Java `int`, that pattern means −1. `-1` has `bitLength` 0, because in two's complement −1 is all ones and needs no bits besides the sign. `valueOf(16)` is the same object twice, `valueOf(17)` is not: there are cached constants for −16 to 16. The thresholds are counted in ints: 80 ints is about 770 decimal digits.
- **Part B:** `shiftRight` floors (−5 → −3) while `divide` truncates (−5 → −2); `remainder` keeps the dividend's sign (−2), `mod` is never negative (1) and refuses a negative modulus. `bitCount(-5)` is 1: it counts the bits that differ from the sign bit (−5 is `…11111011`). `toByteArray()` of 128 needs a leading 0 byte, otherwise `0x80` would read as −128.
- **Part C:** my copy uses only the schoolbook method, so matching the real class on 34 Karatsuba and 29 Toom-Cook products means its fast algorithms give the same bits. "Leading zero ints are not stripped" broke all 2,000 programs: an unstripped `[0, 5]` is the same number as `[5]` but not the same fields, and the real class would compute wrong `equals` and `bitLength` from it. "A zero result keeps a sign" broke 1,988: there must be exactly one zero.
- **Part D:** `9223372036854775807` is `Long.MAX_VALUE` and still compact (the string constructor also kept the `BigInteger` it parsed with, for this 19-digit input); one more and it is `INFLATED`. `-0.00` is 0 with scale 2: `BigDecimal` has no negative zero. `precision` is computed lazily and cached, except where a constructor already counted the digits. `hashCode` is `31 × unscaled.hashCode() + scale`: 31 × 110 + 2 = 3,412 and 31 × 11 + 1 = 342. `stripTrailingZeros` turns 100 into `1E+2` (scale −2), which `toString` prints in scientific notation; `toPlainString` gives `100`.
- **Part E:** `setScale` is a division by 10^(old − new scale) followed by one decision per mode. The last line is the table to remember: 2.5 → 3 with HALF_UP and 2 with HALF_EVEN; −2.5 → −2 with CEILING and −3 with FLOOR; 1.15 (exact, since it came from a string) → 1.1 with HALF_DOWN and 1.2 with HALF_EVEN.

## 4. Multiplying, printing and summing, timed
> **In one line:** at 50 ints the two were within a couple of microseconds (ratio 0.6–1.1); from 200 ints Karatsuba wins (1.8–4.0 times), and at 5,000 ints Toom-Cook is 10.1–13.6 times faster; `toString` of 20000! took 18,208–30,677 us; `BigDecimal` sums were about 20 to 95 times slower than `long` cents.
>
> **Picture:** long multiplication on paper against splitting the numbers into pieces and multiplying fewer pieces.

```java
import java.math.*;
import java.util.*;

public class BigTimed {                                                         // Backend Day 94, timed: multiply algorithms by size, toString, and BigDecimal against long and double
    static volatile Object sink;
    static final long M = 0xFFFFFFFFL;
    static int[] school(int[] a, int[] b) {                                     // plain O(n^2) multiply of big-endian magnitudes
        int[] r = new int[a.length + b.length];
        for (int i = b.length - 1; i >= 0; i--) { long carry = 0; int k = i + a.length;
            for (int j = a.length - 1; j >= 0; j--, k--) { long p = (a[j] & M) * (b[i] & M) + (r[k] & M) + carry; r[k] = (int) p; carry = p >>> 32; } r[k] = (int) carry; }
        return r;
    }
    static BigInteger of(int[] m) { byte[] b = new byte[m.length * 4 + 1]; for (int i = 0; i < m.length; i++) for (int k = 0; k < 4; k++) b[1 + i * 4 + k] = (byte) (m[i] >>> (24 - 8 * k)); return new BigInteger(b); }
    static long best(Runnable f, int reps) { long b = Long.MAX_VALUE; for (int r = 0; r < reps; r++) { long t = System.nanoTime(); f.run(); b = Math.min(b, System.nanoTime() - t); } return b; }
    public static void main(String[] args) {
        Random r = new Random(94);
        for (int i = 0; i < 3_000; i++) { int[] a = new int[30], b = new int[30]; for (int k = 0; k < 30; k++) { a[k] = r.nextInt(); b[k] = r.nextInt(); } sink = school(a, b); sink = of(a).multiply(of(b)); }   // warm up
        System.out.println("multiplying two n-int numbers (n x 32 bits), best of 5, microseconds; the real class picks its algorithm by size");
        System.out.printf("  %7s %10s %12s %12s %8s%n", "n ints", "digits", "schoolbook", "BigInteger", "ratio");
        for (int n : new int[]{50, 200, 1_000, 5_000}) {
            int[] a = new int[n], b = new int[n]; for (int k = 0; k < n; k++) { a[k] = r.nextInt(); b[k] = r.nextInt(); } a[0] |= 1; b[0] |= 1;
            BigInteger x = of(a), y = of(b); if (!of(school(a, b)).equals(x.multiply(y))) throw new AssertionError();
            for (int w = 0; w < (n <= 200 ? 2_000 : 20); w++) { sink = school(a, b); sink = x.multiply(y); }   // warm this size's code path too
            long s = best(() -> sink = school(a, b), 5), j = best(() -> sink = x.multiply(y), 5);
            System.out.printf("  %,7d %,10d %,12d %,12d %7.1fx%n", n, (int) (n * 32 * Math.log10(2)), s / 1_000, j / 1_000, (double) s / j);
        }
        BigInteger f = BigInteger.ONE; for (int i = 2; i <= 20_000; i++) f = f.multiply(BigInteger.valueOf(i));
        final BigInteger fact = f; long ts = best(() -> sink = fact.toString(), 3);
        System.out.printf("20000! has %,d decimal digits; toString took %,d us (best of 3)%n", fact.toString().length(), ts / 1_000);
        int N = 2_000_000; long[] cents = new long[N]; double[] dbl = new double[N]; BigDecimal[] bd = new BigDecimal[N], bigBd = new BigDecimal[N];
        BigDecimal huge = new BigDecimal("100000000000000000000");
        for (int i = 0; i < N; i++) { long c = r.nextInt(100_000); cents[i] = c; dbl[i] = c / 100.0; bd[i] = BigDecimal.valueOf(c, 2); bigBd[i] = bd[i].add(huge); }
        long[] tl = new long[1]; double[] td = new double[1]; BigDecimal[] tb = new BigDecimal[2];
        long lt = best(() -> { long s = 0; for (long c : cents) s += c; tl[0] = s; }, 5);
        long dt = best(() -> { double s = 0; for (double d : dbl) s += d; td[0] = s; }, 5);
        long bt = best(() -> { BigDecimal s = BigDecimal.ZERO; for (BigDecimal d : bd) s = s.add(d); tb[0] = s; }, 5);
        long it = best(() -> { BigDecimal s = BigDecimal.ZERO; for (BigDecimal d : bigBd) s = s.add(d); tb[1] = s; }, 5);
        if (!tb[0].equals(BigDecimal.valueOf(tl[0], 2))) throw new AssertionError();
        System.out.printf("summing %,d prices: long cents %,d us, double %,d us, BigDecimal (fits in a long) %,d us, BigDecimal (21+ digits) %,d us%n", N, lt / 1_000, dt / 1_000, bt / 1_000, it / 1_000);
        System.out.printf("  exact total %s; the double total is %s (off by %s)%n", tb[0], new BigDecimal(td[0]).setScale(6, RoundingMode.HALF_EVEN), new BigDecimal(td[0]).subtract(tb[0]).abs().round(new MathContext(2)));
    }
}
```

Real output (JDK 21):

```text
multiplying two n-int numbers (n x 32 bits), best of 5, microseconds; the real class picks its algorithm by size
   n ints     digits   schoolbook   BigInteger    ratio
       50        481            4            3     1.1x
      200      1,926           53           29     1.8x
    1,000      9,632        1,260          595     2.1x
    5,000     48,164       31,633        2,598    12.2x
20000! has 77,338 decimal digits; toString took 21,352 us (best of 3)
summing 2,000,000 prices: long cents 882 us, double 1,250 us, BigDecimal (fits in a long) 21,890 us, BigDecimal (21+ digits) 69,531 us
  exact total 999739097.43; the double total is 999739097.430034 (off by 0.000034)
```

| n ints (digits) | my schoolbook (us) | `BigInteger.multiply` (us) | ratio | the real class's algorithm |
|---|---|---|---|---|
| 50 (481) | 2–4 | 3–4 | 0.6–1.1 | schoolbook |
| 200 (1,926) | 40–61 | 13–29 | 1.8–4.0 | Karatsuba |
| 1,000 (9,632) | 1,150–1,584 | 364–595 | 2.1–3.4 | Toom-Cook 3 |
| 5,000 (48,164) | 30,557–34,418 | 2,517–3,048 | 10.1–13.6 | Toom-Cook 3 |

- **Growth:** 5 times more ints made my schoolbook about 25 times slower (n²: 1,000 → 5,000 ints is 25 times the work), and `BigInteger` about 4 to 8 times (n^1.465 predicts about 10; the small times are noisy). At 50 ints both are schoolbook and the times (2 to 4 us) are too small to rank them.
- **`toString`** of a 77,338-digit number took 18,208–30,677 us; above 20 ints it splits the number by a power of ten and converts each half recursively (Schönhage's method, as I read the source), instead of dividing by 10^9 over and over (which is quadratic).
- **Summing 2,000,000 prices:** `long` cents 766–931 us, `double` 1,228–1,341 us, `BigDecimal` 19,112–23,932 us, `BigDecimal` with 21+ digits 68,512–72,319 us. Each `BigDecimal.add` allocates a new object; with 21+ digits it also adds two `BigInteger`s. The `double` total was off by 0.000034: harmless for one sum, wrong for money that must reconcile to the cent.

## 5. Patterns in production practice
> **In one line:** use `long` minor units where they fit, `BigDecimal` with an explicit scale and rounding mode where they don't, construct from strings or `valueOf`, compare with `compareTo`, and normalise before using as keys.
>
> **Picture:** the house rules for the abacus.

- **Money:** many systems store amounts as `long` minor units (cents, paise) in the hot path and use `BigDecimal` at the edges for tax, FX and display; others use `BigDecimal` throughout and accept the cost. Both are fine; `double` is not.
- **Always give division a rounding rule:** `a.divide(b, 2, RoundingMode.HALF_EVEN)` or a `MathContext`; plain `divide` throws for 1/3.
- **HALF_EVEN** (banker's rounding) for financial totals: ties go to the even neighbour, so rounding many values doesn't drift upwards. HALF_UP is what people learn at school and what many invoices expect; pick one per business rule and write it down.
- **Keys and equality:** `BigDecimal` in a `HashSet`/`HashMap` key treats `1.10` and `1.1` as different. Normalise with `setScale(2)` (or `stripTrailingZeros()`) before using as a key, or use a `TreeMap` (which uses `compareTo`).
- **Database columns:** `NUMERIC(19, 4)` maps to `BigDecimal` with scale 4; JDBC returns the column's scale, so `1.1000` comes back and `equals(1.1)` is false.
- **JSON:** Jackson can read numbers as `BigDecimal` (`USE_BIG_DECIMAL_FOR_FLOATS`) so prices don't pass through `double`, as I know it.
- **Cryptography:** `BigInteger.modPow`, `modInverse` and `isProbablePrime` work, but they are not constant-time; real key code uses the JDK's providers (backend Day 43).
- **Limits on user input:** parsing a 1,000,000-digit number or computing `pow` with a huge exponent costs real CPU; cap input lengths before `new BigInteger(s)` or `new BigDecimal(s)`.

## 6. Java built-ins used today, explained
> **In one line:** the pieces the programs use and what they do inside.
>
> **Picture:** the tools on the bench.

- **`BigInteger.add`:** if the signs match, add magnitudes with a carry; else subtract the smaller magnitude from the larger and take its sign; zero gets signum 0.
- **`BigInteger.multiply`:** below 80 ints in either operand, `multiplyToLen` (schoolbook, often a JIT intrinsic); both under 240, Karatsuba; otherwise Toom-Cook 3. `x.multiply(x)` goes to `square`, with thresholds 128 and 216.
- **`divideAndRemainder`:** `MutableBigInteger` with Knuth's algorithm D, or Burnikel–Ziegler for big divisors; the quotient truncates, the remainder has the dividend's sign.
- **`mod(m)`:** `remainder`, plus `m` if negative; throws `ArithmeticException` for `m ≤ 0`.
- **`shiftRight(n)`:** for negatives, drops the bits and adds 1 to the magnitude if any dropped bit was 1, which is floor division by 2ⁿ.
- **`bitLength()`:** bits of the magnitude, minus 1 for a negative power of two; cached in `bitLengthPlusOne`.
- **`toByteArray()` / `new BigInteger(byte[])`:** minimal big-endian two's complement, the format used by DER encodings and many wire protocols.
- **`longValue()` vs `longValueExact()`:** the first keeps the low 64 bits silently, the second throws `ArithmeticException`. Same for `intValue`.
- **`new BigDecimal(String)`:** parses digits and an exponent; keeps the value in `intCompact` when it fits a `long`. **`new BigDecimal(double)`:** the exact binary value (55 digits for 0.1). **`BigDecimal.valueOf(double)`:** uses `Double.toString`, the shortest decimal that rounds back to the double.
- **`add` / `multiply`:** exact; scale is the max of the scales for `add` and the sum for `multiply`.
- **`divide(BigDecimal)`:** exact or throws "Non-terminating decimal expansion"; `divide(b, scale, mode)` and `divide(b, MathContext)` round.
- **`setScale(n, mode)`:** rescale, rounding if digits are dropped; `setScale(n)` alone means UNNECESSARY and throws if rounding is needed.
- **`compareTo` / `equals` / `hashCode`:** `compareTo` compares values; `equals` needs the same value and scale; `hashCode` is `31 × unscaled.hashCode() + scale`.
- **`stripTrailingZeros()`, `toPlainString()`, `precision()`, `unscaledValue()`, `scale()`:** what they say; `toString` may use scientific notation when the scale is negative or the exponent is small.

## 7. Common mistakes
> **In one line:** `new BigDecimal(0.1)`, `equals` instead of `compareTo`, division without rounding, `double` for money, and assuming BigInteger bit operations act like unsigned.

1. **`new BigDecimal(0.1)`:** gives `0.1000000000000000055511151231257827021181583404541015625`; use `new BigDecimal("0.1")` or `BigDecimal.valueOf(0.1)`.
2. **`a.equals(b)` for amounts:** `1.10` ≠ `1.1`; use `compareTo(...) == 0`.
3. **`BigDecimal` keys in a `HashSet`:** duplicates by scale; normalise first.
4. **`divide` without a scale or `MathContext`:** throws for 1/3, 2/3, 1/7.
5. **`setScale(2)` without a rounding mode** on a 3-decimal value: throws.
6. **`double` for money:** the `double` total of 2,000,000 prices was off by 0.000034 here.
7. **`longValue()` on a big value:** `2^64.longValue()` is 0, silently.
8. **Expecting `remainder` to be non-negative:** `-5 remainder 3` is −2; use `mod` (with a positive modulus).
9. **`shiftRight` as division:** −5 >> 1 is −3, but −5 / 2 is −2.
10. **Comparing with `==`:** works for `valueOf(-16..16)` by caching, fails for 17.
11. **Accepting unbounded numeric strings from users:** parsing and arithmetic on huge numbers costs CPU.
12. **`stripTrailingZeros().toString()` in an API:** `100` becomes `1E+2`; use `toPlainString()`.

## 8. Every-corner checklist
> **In one line:** the questions to answer before calling it done.

- [ ] Money is `long` minor units or `BigDecimal`, never `double`/`float`.
- [ ] `BigDecimal` is built from strings, `valueOf`, or integers, never `new BigDecimal(double)`.
- [ ] Every division and `setScale` names a rounding mode; the mode is a written business rule.
- [ ] Equality uses `compareTo`; hash keys are normalised to one scale.
- [ ] Output uses `toPlainString()` where scientific notation would surprise a client.
- [ ] Conversions to `long`/`int` use the `...Exact` methods.
- [ ] `mod` (not `remainder`) where a non-negative result is needed; modulus positive.
- [ ] Input lengths are capped before parsing big numbers.
- [ ] Database scale and Java scale agree (`NUMERIC(p, s)` vs `setScale(s)`).
- [ ] Code doesn't depend on `BigInteger`'s or `BigDecimal`'s private fields.

## 9. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How does `BigInteger` store a number?** An `int signum` and an `int[] mag` with the magnitude in base 2³², most significant first, no leading zeros; zero is signum 0 and an empty array. It's immutable.
2. **Is it two's complement?** No, sign and magnitude inside; bit methods behave as if it were infinite two's complement.
3. **How does it multiply?** Schoolbook below 80 ints, Karatsuba up to 240, then Toom-Cook 3; squaring has its own thresholds. At 5,000 ints it was 10.1–13.6 times faster than schoolbook here.
4. **What is the layout of `BigDecimal`?** Unscaled value × 10^−scale; the unscaled value in a `long` (`intCompact`) when it fits, else a `BigInteger`; plus a cached precision and string.
5. **Why is `new BigDecimal("1.10").equals(new BigDecimal("1.1"))` false?** `equals` compares scale too (2 vs 1); `compareTo` returns 0. Their hash codes are 3,412 and 342.
6. **`new BigDecimal(0.1)` vs `BigDecimal.valueOf(0.1)`?** The first is the exact binary value of the double; the second goes through `Double.toString` and gives `0.1`.
7. **Why does `divide` throw?** Without a scale or `MathContext`, it must be exact; 1/3 has no finite decimal expansion.
8. **HALF_UP vs HALF_EVEN?** They differ only on ties: 2.5 → 3 vs 2; HALF_EVEN avoids a systematic upward bias over many roundings.
9. **`remainder` vs `mod`?** `remainder` has the dividend's sign (−5 rem 3 = −2); `mod` is in [0, m) (= 1) and needs m > 0.
10. **Why is `BigDecimal` slow?** Every operation allocates, and values beyond a `long` use `BigInteger` arithmetic; summing 2,000,000 prices took 19,112–23,932 us against 766–931 us with `long`.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Invoices are off by one cent against the bank's statement."** Different rounding modes or rounding at a different step (per line vs per total); find where each side rounds.
2. **"A `Set<BigDecimal>` of prices has duplicates."** Scales differ (`1.1`, `1.10`, `1.100` from the database); normalise with `setScale` before adding, or use a `TreeSet`.
3. **"An endpoint throws `ArithmeticException: Non-terminating decimal expansion`."** A plain `divide`; add a scale and rounding mode.
4. **"Our API started returning `1E+2` instead of `100`."** Someone called `stripTrailingZeros()`; serialise with `toPlainString()`.
5. **"A request with a 200,000-digit number pinned a CPU."** No limit on numeric input length; cap it at the parser.
6. **"A hash over IDs went negative after we switched to BigInteger."** `longValue()` or `intValue()` truncated; use the `...Exact` methods or keep the `BigInteger`.
7. **"An interest calculation in `double` doesn't match the spreadsheet."** Use `BigDecimal` with the spreadsheet's precision and rounding rule.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 94 practice problems](day-94-practice-problems.md): 12 Java problems (P01–P12) on the fields of a `BigInteger`, carries, borrows and normalisation, what Karatsuba saves and Karatsuba by hand, truncating vs flooring division, two's complement bytes, bits of negatives, the parts of a `BigDecimal` and how it prints, equality and hashing, rounding modes by hand and splitting a bill without losing a cent, each checked against Python with a planted bug.
- **Quick revision:**
  - `BigInteger` = `signum` + big-endian `int[] mag`, normalised; zero = 0 + `[]`; cached −16..16.
  - Multiply: schoolbook < 80 ints, Karatsuba < 240, Toom-Cook 3 above (10.1–13.6 times faster than schoolbook at 5,000 ints here).
  - `divide`/`remainder` truncate; `mod` ≥ 0 and needs m > 0; `shiftRight` floors; bits as infinite two's complement.
  - `BigDecimal` = unscaled × 10^−scale, in a `long` when it fits; `equals` checks scale, `compareTo` doesn't; hash = 31 × unscaled.hashCode() + scale.
  - Build from strings or `valueOf`; every `divide`/`setScale` names a rounding mode; HALF_EVEN ties go to even.
