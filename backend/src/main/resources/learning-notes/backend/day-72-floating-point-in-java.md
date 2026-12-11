# Backend Day 72: Floating Point in Java (why 0.1 + 0.2 is 0.30000000000000004; the 64 bits of a `double`; NaN that isn't equal to itself and −0.0 that is equal to 0.0; where precision runs out (2^53, `Math.ulp`); casts that saturate and `Math.round` that rounds −2.5 up; comparing with tolerances and in ulps; summing 10 million numbers with a plain loop, Kahan, pairwise and `DoubleStream.sum`; the variance formula that returned −128; sorting, `HashSet` and `max` with NaN; and how Java prints and parses doubles; timed: a plain sum at 0.85–1.46 ns per element, Kahan at 2.05–2.39 ns, exact `BigDecimal` at 265–329 ns)

**Goal:**
- Know what a `double` can and can't hold, and predict the result of everyday arithmetic, comparisons, casts and conversions to text.
- Know where it bites in backend code: metrics and averages, percentages and ratios, sums over large datasets, sort orders and keys, JSON numbers, tolerances in tests, and loops with a floating-point counter. (Money is backend [Day 42](day-42-money-bigdecimal-rounding.md): use `BigDecimal` or a `long` of minor units.)
- Ready for: "Why isn't 0.1 + 0.2 equal to 0.3?", "How do you compare two doubles?", "What is NaN, and why did my sort break?", "Why did my sum change when I reordered the data?", "Why did the variance come out negative?", "Why did `(int) (0.29 * 100)` give 28?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about IEEE 754, about the JIT (that it can't reorder floating-point additions, so a plain sum isn't vectorised), about the JDK 19 change to `Double.toString` and about other languages is as I know it, not something these programs show.
- `FloatLab` printed the same output on 6 runs (md5 `91976e57`), and the pasted output is a 7th. Floating-point results in Java are the same on every platform (strict IEEE 754 since JDK 17, as I know it), so this output doesn't depend on the box.
- `FloatBench` runs each measurement twice in one JVM and prints the second; its times are ranges over 7 runs (6 before the build plus the one pasted). The sums and their errors don't depend on timing and were the same in every run, and so was the sort order.
- **What the runs showed:**
  - **Representation:** the double nearest 0.1 is 0.1000000000000000055511151231257827021181583404541015625; `0.1 + 0.2` is 0.30000000000000004, one ulp above the double nearest 0.3.
  - **Special values:** `NaN == NaN` is false, `0.0 == -0.0` is true, and `Double.equals` says the opposite for both; `1 / -0.0` is −Infinity.
  - **Precision:** `1e16 + 1 == 1e16` is true; `(int) (0.29 * 100)` is 28.
  - **Summing:** 0.1 added 10,000,000 times gave 999999.9998389754 with a `double`, 1087937.0 with a `float`, and 1000000.0 with Kahan and with `DoubleStream.sum`.
  - **Cancellation:** E[x²] − E[x]² gave a variance of −128.0 where the answer is 22.5; Welford's method gave 22.5.
  - **Sorting:** a `List<Double>` holding NaN, sorted with a `<`/`>` comparator, came back unchanged.
  - **Timed:** summing 10,000,000 doubles took 0.85–1.46 ns per element in a plain loop (2,566 ulps off), 2.05–2.39 ns with Kahan (1 ulp from the nearest double), 0.45–1.19 ns pairwise (14 ulps), 2.30–2.66 ns with `Arrays.stream(a).sum()` (1 ulp) and 265–329 ns exactly with `BigDecimal`.
- It builds on backend [Day 42](day-42-money-bigdecimal-rounding.md) (money and `BigDecimal`), [Day 67](day-67-parallel-streams-and-fork-join.md) (why a parallel sum of doubles can change) and [Day 71](day-71-bits-and-binary-data.md) (bits and `long` views of them).

---

## 1. Simple explanation
> **In one line:** a `double` is a binary fraction with 53 significant bits and a power of two, so most decimals are stored as the nearest such fraction, and every operation rounds again.
>
> **Picture:** a ruler with marks that get further apart the further you go from zero; every number you write down slides to the nearest mark.

A `double` stores numbers as ±(1.fraction) × 2^exponent, in binary. Numbers like 0.5 and 0.75 are exact, but 0.1 isn't: in binary it repeats forever, like 1/3 in decimal, so Java stores the nearest of the about 2^64 values a `double` can hold. Every `+`, `*` and `/` then rounds its result to the nearest representable value. Each rounding is tiny (about one part in 10^16), but they add up, they make `==` unreliable, and a few special values (NaN, ±Infinity, −0.0) behave differently from ordinary numbers.

## 2. Key definitions
> **In one line:** the vocabulary of floating point.
>
> **Picture:** the markings on the stretched ruler.

- **IEEE 754 binary64:** the `double` format: 1 sign bit, 11 exponent bits (biased by 1,023), 52 fraction bits with a hidden leading 1, so 53 significant bits (about 15–17 decimal digits). `float` is binary32: 24 significant bits (about 7 digits).
- **Ulp (unit in the last place):** the gap between a double and the next one; `Math.ulp(1.0)` is 2.2 × 10^−16, `Math.ulp(1e16)` is 2.
- **Rounding:** every operation's exact result is rounded to the nearest double, ties to the one with an even last bit.
- **Machine epsilon:** the relative size of one rounding, 2^−53 (half an ulp of 1.0).
- **Subnormal:** a number below `Double.MIN_NORMAL` (2.2 × 10^−308), with less precision, down to `Double.MIN_VALUE` (4.9 × 10^−324).
- **NaN:** "not a number", the result of 0/0, ∞ − ∞ or `sqrt(-1)`; it compares false with everything, itself included.
- **Infinity:** the result of overflow or dividing a non-zero number by zero; it has a sign.
- **−0.0:** a zero with the sign bit set; equal to 0.0 under `==`, different under `Double.equals`, `Double.compare` and `1 / x`.
- **Cancellation:** subtracting two nearly equal numbers, which keeps their rounding errors and loses the digits they shared.
- **Compensated summation (Kahan, Neumaier):** carrying the part of each addition that rounding threw away into the next one.

## 3. The program: what floating point does
> **In one line:** every rule above, printed by real code.
>
> **Picture:** measuring the same things with the stretched ruler and writing down where each one lands.

```java
import java.math.*;
import java.util.*;
import java.util.stream.*;

public class FloatLab {                                                         // doubles in Java: binary fractions, the bit layout, NaN and -0.0, precision limits, casts and rounding, comparing, summing, cancellation, sorting and sets, printing and parsing
    static String bits(double d) {
        long b = Double.doubleToRawLongBits(d);
        return String.format("sign %d | exponent %4d (raw %4d) | fraction %013X", b >>> 63, ((b >>> 52) & 0x7FF) - 1023, (b >>> 52) & 0x7FF, b & 0xFFFFFFFFFFFFFL);
    }
    static long ulpsApart(double a, double b) {                                 // distance in representable doubles: map the bits to a line that is ordered like the values
        long x = Double.doubleToLongBits(a), y = Double.doubleToLongBits(b);
        if (x < 0) x = Long.MIN_VALUE - x; if (y < 0) y = Long.MIN_VALUE - y;
        return Math.abs(x - y);
    }
    static boolean absClose(double a, double b, double eps) { return Math.abs(a - b) <= eps; }
    static boolean relClose(double a, double b, double rel) { return Math.abs(a - b) <= rel * Math.max(Math.abs(a), Math.abs(b)); }
    public static void main(String[] args) {
        System.out.println("1. binary fractions");
        double a = 0.1, b = 0.2, c = a + b;
        System.out.println("  0.1 + 0.2 = " + c + " | == 0.3: " + (c == 0.3) + " | 0.1f + 0.2f = " + (0.1f + 0.2f) + " | 0.5 + 0.25 == 0.75: " + (0.5 + 0.25 == 0.75));
        System.out.println("  the double nearest 0.1 is exactly " + new BigDecimal(0.1));
        System.out.println("  Double.toString(0.1) = " + 0.1 + " (the shortest decimal that reads back as the same double) | BigDecimal.valueOf(0.1) = " + BigDecimal.valueOf(0.1));
        System.out.println("2. the bit layout (1 sign bit, 11 exponent bits, 52 fraction bits)");
        String[] names = { "1.0", "0.1", "-2.5", "0.0", "-0.0", "Double.MIN_VALUE", "Double.MIN_NORMAL", "Double.MAX_VALUE", "Infinity", "NaN" };
        double[] vals = { 1.0, 0.1, -2.5, 0.0, -0.0, Double.MIN_VALUE, Double.MIN_NORMAL, Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NaN };
        for (int i = 0; i < vals.length; i++) System.out.printf("  %-18s %s%n", names[i], bits(vals[i]));
        System.out.println("  Double.MIN_VALUE = " + Double.MIN_VALUE + " (subnormal) | MIN_NORMAL = " + Double.MIN_NORMAL + " | MAX_VALUE = " + Double.MAX_VALUE);
        System.out.println("3. special values");
        double nan = Double.NaN, pz = 0.0, nz = -0.0, one = 1, zero = 0;
        System.out.println("  NaN == NaN: " + (nan == nan) + " | NaN != NaN: " + (nan != nan) + " | Double.isNaN: " + Double.isNaN(nan) + " | Double.valueOf(NaN).equals(NaN): " + Double.valueOf(nan).equals(nan) + " | NaN < 1: " + (nan < 1) + ", NaN > 1: " + (nan > 1));
        System.out.println("  0.0 == -0.0: " + (pz == nz) + " | Double.compare(0.0, -0.0) = " + Double.compare(pz, nz) + " | Double.valueOf(0.0).equals(-0.0): " + Double.valueOf(pz).equals(nz) + " | Math.min(0.0, -0.0) = " + Math.min(pz, nz));
        System.out.println("  1 / 0.0 = " + (one / pz) + " | 1 / -0.0 = " + (one / nz) + " | 0.0 / 0.0 = " + (zero / pz) + " | Infinity - Infinity = " + (Double.POSITIVE_INFINITY - Double.POSITIVE_INFINITY) + " | Math.sqrt(-1) = " + Math.sqrt(-1) + " | -1e-320 * 1e-10 = " + (-1e-320 * 1e-10));
        int iz = 0;
        try { System.out.println(1 / iz); } catch (ArithmeticException e) { System.out.println("  1 / 0 with ints threw ArithmeticException: " + e.getMessage() + " | Math.max(NaN, 1.0) = " + Math.max(nan, 1.0)); }
        System.out.println("4. precision limits");
        double e16 = 1e16, two53 = 9007199254740992.0;
        System.out.println("  Math.ulp(1.0) = " + Math.ulp(1.0) + " | Math.ulp(1e16) = " + Math.ulp(e16) + " | 1e16 + 1 == 1e16: " + (e16 + 1 == e16) + " | 2^53 + 1 == 2^53: " + (two53 + 1 == two53));
        System.out.println("  (long) (double) 9007199254740993L = " + (long) (double) 9007199254740993L + " | (float) 123456789 = " + (float) 123456789 + " | 16777217f == 16777216f: " + (16777217f == 16777216f));
        System.out.println("  (double) Long.MAX_VALUE = " + (double) Long.MAX_VALUE + " | (long) (double) Long.MAX_VALUE == Long.MAX_VALUE: " + ((long) (double) Long.MAX_VALUE == Long.MAX_VALUE) + " | Math.ulp(1e300) = " + Math.ulp(1e300));
        System.out.println("5. casts and rounding");
        double[] rs = { 2.5, -2.5, 3.5, -2.7, 0.49999999999999994 };
        for (double r : rs) System.out.printf("  %-20s (int) %2d | Math.round %2d | Math.rint %4s | floor %4s | ceil %4s%n", Double.toString(r), (int) r, Math.round(r), Math.rint(r), Math.floor(r), Math.ceil(r));
        System.out.println("  (int) NaN = " + (int) nan + " | (int) 1e20 = " + (int) 1e20 + " | (int) -1e20 = " + (int) -1e20 + " | (long) Infinity = " + (long) Double.POSITIVE_INFINITY + " | (byte) 300.7 = " + (byte) 300.7);
        double p = 0.29, cents = p * 100;
        System.out.println("  0.29 * 100 = " + cents + " | (int) (0.29 * 100) = " + (int) cents + " | Math.round(0.29 * 100) = " + Math.round(cents) + " | 1.1 * 3 = " + (1.1 * 3));
        System.out.println("6. comparing");
        double s = 0.1 + 0.2, t = 0.3, tiny1 = 1e-20, tiny2 = 2e-20, big1 = 1e17, big2 = 1e17 + 16;
        System.out.printf("  %-24s == %-5s | |a-b| <= 1e-9 %-5s | relative 1e-12 %-5s | ulps apart %d%n", "0.1 + 0.2 vs 0.3", s == t, absClose(s, t, 1e-9), relClose(s, t, 1e-12), ulpsApart(s, t));
        System.out.printf("  %-24s == %-5s | |a-b| <= 1e-9 %-5s | relative 1e-12 %-5s | ulps apart %d%n", "1e-20 vs 2e-20", tiny1 == tiny2, absClose(tiny1, tiny2, 1e-9), relClose(tiny1, tiny2, 1e-12), ulpsApart(tiny1, tiny2));
        System.out.printf("  %-24s == %-5s | |a-b| <= 1e-9 %-5s | relative 1e-12 %-5s | ulps apart %d%n", "1e17 vs 1e17 + 16", big1 == big2, absClose(big1, big2, 1e-9), relClose(big1, big2, 1e-12), ulpsApart(big1, big2));
        System.out.printf("  %-24s == %-5s | |a-b| <= 1e-9 %-5s | relative 1e-12 %-5s | ulps apart %d%n", "1e-16 vs 0.0", 1e-16 == 0.0, absClose(1e-16, 0.0, 1e-9), relClose(1e-16, 0.0, 1e-12), ulpsApart(1e-16, 0.0));
        System.out.println("  ulps apart 0.0 and -0.0: " + ulpsApart(0.0, -0.0) + " | Math.fma(0.1, 10, -1) = " + Math.fma(0.1, 10, -1) + " (the error 0.1 * 10 rounded away: 0.1 * 10 == 1.0 is " + (0.1 * 10 == 1.0) + ")");
        System.out.println("7. summing");
        double ten = 0; for (int i = 0; i < 10; i++) ten += 0.1;
        System.out.println("  0.1 added 10 times = " + ten + " | 0.1 * 10 = " + (0.1 * 10));
        int n = 10_000_000; double naive = 0, kSum = 0, kc = 0; float fl = 0;
        for (int i = 0; i < n; i++) {
            naive += 0.1; fl += 0.1f;
            double y = 0.1 - kc, tt = kSum + y; kc = (tt - kSum) - y; kSum = tt;          // Kahan: carry the low bits each addition lost
        }
        double streamSum = DoubleStream.generate(() -> 0.1).limit(n).sum();
        BigDecimal exact = new BigDecimal(0.1).multiply(BigDecimal.valueOf(n));
        System.out.println("  0.1 added 10,000,000 times: float " + fl + " | double loop " + naive + " | Kahan " + kSum + " | DoubleStream.sum " + streamSum);
        System.out.println("  exact sum of that double 10,000,000 times = " + exact.round(new MathContext(20)) + " | the double loop is off by " + new BigDecimal(naive).subtract(exact).round(new MathContext(3)) + ", Kahan by " + new BigDecimal(kSum).subtract(exact).round(new MathContext(3)));
        double bigFirst = 1e16; for (int i = 0; i < 1000; i++) bigFirst += 1.0;
        double smallFirst = 0; for (int i = 0; i < 1000; i++) smallFirst += 1.0; smallFirst += 1e16;
        System.out.println("  1e16 then 1,000 ones: " + bigFirst + " | 1,000 ones then 1e16: " + smallFirst + " (order changes the answer)");
        System.out.println("8. cancellation");
        double[] xs = { 1e9 + 4, 1e9 + 7, 1e9 + 13, 1e9 + 16 };
        double sx = 0, sxx = 0; for (double x : xs) { sx += x; sxx += x * x; }
        double naiveVar = sxx / xs.length - (sx / xs.length) * (sx / xs.length);
        double mean = 0, m2 = 0; int k = 0; for (double x : xs) { k++; double d = x - mean; mean += d / k; m2 += d * (x - mean); }   // Welford
        System.out.println("  variance of 1e9 + {4, 7, 13, 16} (exactly 22.5): E[x^2] - E[x]^2 = " + naiveVar + " | Welford = " + (m2 / xs.length) + " | shifted by the first value = " + shifted(xs));
        System.out.println("  (1e16 + 2) - 1e16 = " + ((1e16 + 2) - 1e16) + " | (1e16 + 3) - 1e16 = " + ((1e16 + 3) - 1e16) + " | 1 - Math.cos(1e-8) = " + (1 - Math.cos(1e-8)) + " | 2 * sin^2(0.5e-8) = " + 2 * Math.pow(Math.sin(0.5e-8), 2));
        System.out.println("9. sorting, sets and maps");
        double[] arr = { 3.0, Double.NaN, -0.0, 1.0, 0.0, Double.NEGATIVE_INFINITY, -1.0 };
        double[] sorted = arr.clone(); Arrays.sort(sorted);
        System.out.println("  Arrays.sort: " + Arrays.toString(sorted));
        List<Double> boxed = new ArrayList<>(List.of(3.0, Double.NaN, 1.0, 2.0, Double.NaN, 0.5));
        List<Double> bad = new ArrayList<>(boxed); bad.sort((x, y) -> x < y ? -1 : x > y ? 1 : 0);
        List<Double> good = new ArrayList<>(boxed); good.sort(Double::compare);
        System.out.println("  sort with (x < y ? -1 : x > y ? 1 : 0): " + bad + " | with Double::compare: " + good);
        Set<Double> set = new HashSet<>(List.of(0.0, -0.0)); set.add(Double.NaN); set.add(Double.NaN); set.add(0.1 + 0.2); set.add(0.3);
        Map<Double, String> m = new HashMap<>(); m.put(Double.NaN, "found");
        System.out.println("  HashSet of 0.0, -0.0, NaN, NaN, 0.1 + 0.2, 0.3 has size " + set.size() + " | map.get(NaN) = " + m.get(Double.NaN) + " | TreeSet of 0.0, -0.0 = " + new TreeSet<>(List.of(0.0, -0.0)));
        System.out.println("  DoubleStream.of(1, NaN, 3).max() = " + DoubleStream.of(1, Double.NaN, 3).max().getAsDouble() + " | Collections.max = " + Collections.max(List.of(1.0, Double.NaN, 3.0)) + " | Math.max chain = " + Math.max(Math.max(1, Double.NaN), 3));
        System.out.println("10. printing and parsing");
        for (double d : new double[]{ 1e7, 1.0E-3, 1e-4, 100.0, 2e23, 1.0 / 3, 0.1 + 0.7 }) System.out.print("  " + d + (d == 0.1 + 0.7 ? "\n" : ""));
        System.out.printf("  %%.2f of 0.125 = %.2f | of 0.135 = %.2f | of 1.005 = %.2f | of 2.675 = %.2f | %%.20f of 0.1 = %.20f%n", 0.125, 0.135, 1.005, 2.675, 0.1);
        System.out.println("  new BigDecimal(1.005) = " + new BigDecimal(1.005) + " | its HALF_UP to 2 places = " + new BigDecimal(1.005).setScale(2, RoundingMode.HALF_UP) + " | BigDecimal.valueOf(1.005) HALF_UP = " + BigDecimal.valueOf(1.005).setScale(2, RoundingMode.HALF_UP));
        System.out.println("  parse: \"1e400\" -> " + Double.parseDouble("1e400") + " | \"1e-400\" -> " + Double.parseDouble("1e-400") + " | \"-0\" -> " + Double.parseDouble("-0") + " | \"NaN\" -> " + Double.parseDouble("NaN") + " | \"0x1.8p1\" -> " + Double.parseDouble("0x1.8p1") + " | \" 2.5 \" -> " + Double.parseDouble(" 2.5 ") + " | \"2.5d\" -> " + Double.parseDouble("2.5d"));
        try { Double.parseDouble("2,5"); } catch (NumberFormatException e) { System.out.println("  \"2,5\" throws NumberFormatException: " + e.getMessage() + " | Double.toHexString(0.1) = " + Double.toHexString(0.1)); }
    }
    static double shifted(double[] xs) { double k = xs[0], s = 0, ss = 0; for (double x : xs) { s += x - k; ss += (x - k) * (x - k); } return (ss - s * s / xs.length) / xs.length; }
}
```

Real output (JDK 21):

```text
1. binary fractions
  0.1 + 0.2 = 0.30000000000000004 | == 0.3: false | 0.1f + 0.2f = 0.3 | 0.5 + 0.25 == 0.75: true
  the double nearest 0.1 is exactly 0.1000000000000000055511151231257827021181583404541015625
  Double.toString(0.1) = 0.1 (the shortest decimal that reads back as the same double) | BigDecimal.valueOf(0.1) = 0.1
2. the bit layout (1 sign bit, 11 exponent bits, 52 fraction bits)
  1.0                sign 0 | exponent    0 (raw 1023) | fraction 0000000000000
  0.1                sign 0 | exponent   -4 (raw 1019) | fraction 999999999999A
  -2.5               sign 1 | exponent    1 (raw 1024) | fraction 4000000000000
  0.0                sign 0 | exponent -1023 (raw    0) | fraction 0000000000000
  -0.0               sign 1 | exponent -1023 (raw    0) | fraction 0000000000000
  Double.MIN_VALUE   sign 0 | exponent -1023 (raw    0) | fraction 0000000000001
  Double.MIN_NORMAL  sign 0 | exponent -1022 (raw    1) | fraction 0000000000000
  Double.MAX_VALUE   sign 0 | exponent 1023 (raw 2046) | fraction FFFFFFFFFFFFF
  Infinity           sign 0 | exponent 1024 (raw 2047) | fraction 0000000000000
  NaN                sign 0 | exponent 1024 (raw 2047) | fraction 8000000000000
  Double.MIN_VALUE = 4.9E-324 (subnormal) | MIN_NORMAL = 2.2250738585072014E-308 | MAX_VALUE = 1.7976931348623157E308
3. special values
  NaN == NaN: false | NaN != NaN: true | Double.isNaN: true | Double.valueOf(NaN).equals(NaN): true | NaN < 1: false, NaN > 1: false
  0.0 == -0.0: true | Double.compare(0.0, -0.0) = 1 | Double.valueOf(0.0).equals(-0.0): false | Math.min(0.0, -0.0) = -0.0
  1 / 0.0 = Infinity | 1 / -0.0 = -Infinity | 0.0 / 0.0 = NaN | Infinity - Infinity = NaN | Math.sqrt(-1) = NaN | -1e-320 * 1e-10 = -0.0
  1 / 0 with ints threw ArithmeticException: / by zero | Math.max(NaN, 1.0) = NaN
4. precision limits
  Math.ulp(1.0) = 2.220446049250313E-16 | Math.ulp(1e16) = 2.0 | 1e16 + 1 == 1e16: true | 2^53 + 1 == 2^53: true
  (long) (double) 9007199254740993L = 9007199254740992 | (float) 123456789 = 1.2345679E8 | 16777217f == 16777216f: true
  (double) Long.MAX_VALUE = 9.223372036854776E18 | (long) (double) Long.MAX_VALUE == Long.MAX_VALUE: true | Math.ulp(1e300) = 1.487016908477783E284
5. casts and rounding
  2.5                  (int)  2 | Math.round  3 | Math.rint  2.0 | floor  2.0 | ceil  3.0
  -2.5                 (int) -2 | Math.round -2 | Math.rint -2.0 | floor -3.0 | ceil -2.0
  3.5                  (int)  3 | Math.round  4 | Math.rint  4.0 | floor  3.0 | ceil  4.0
  -2.7                 (int) -2 | Math.round -3 | Math.rint -3.0 | floor -3.0 | ceil -2.0
  0.49999999999999994  (int)  0 | Math.round  0 | Math.rint  0.0 | floor  0.0 | ceil  1.0
  (int) NaN = 0 | (int) 1e20 = 2147483647 | (int) -1e20 = -2147483648 | (long) Infinity = 9223372036854775807 | (byte) 300.7 = 44
  0.29 * 100 = 28.999999999999996 | (int) (0.29 * 100) = 28 | Math.round(0.29 * 100) = 29 | 1.1 * 3 = 3.3000000000000003
6. comparing
  0.1 + 0.2 vs 0.3         == false | |a-b| <= 1e-9 true  | relative 1e-12 true  | ulps apart 1
  1e-20 vs 2e-20           == false | |a-b| <= 1e-9 true  | relative 1e-12 false | ulps apart 4503599627370496
  1e17 vs 1e17 + 16        == false | |a-b| <= 1e-9 false | relative 1e-12 true  | ulps apart 1
  1e-16 vs 0.0             == false | |a-b| <= 1e-9 true  | relative 1e-12 false | ulps apart 4367597403136100796
  ulps apart 0.0 and -0.0: 0 | Math.fma(0.1, 10, -1) = 5.551115123125783E-17 (the error 0.1 * 10 rounded away: 0.1 * 10 == 1.0 is true)
7. summing
  0.1 added 10 times = 0.9999999999999999 | 0.1 * 10 = 1.0
  0.1 added 10,000,000 times: float 1087937.0 | double loop 999999.9998389754 | Kahan 1000000.0 | DoubleStream.sum 1000000.0
  exact sum of that double 10,000,000 times = 1000000.0000000000555 | the double loop is off by -0.000161, Kahan by -5.55E-11
  1e16 then 1,000 ones: 1.0E16 | 1,000 ones then 1e16: 1.0000000000001E16 (order changes the answer)
8. cancellation
  variance of 1e9 + {4, 7, 13, 16} (exactly 22.5): E[x^2] - E[x]^2 = -128.0 | Welford = 22.5 | shifted by the first value = 22.5
  (1e16 + 2) - 1e16 = 2.0 | (1e16 + 3) - 1e16 = 4.0 | 1 - Math.cos(1e-8) = 0.0 | 2 * sin^2(0.5e-8) = 5.0000000000000005E-17
9. sorting, sets and maps
  Arrays.sort: [-Infinity, -1.0, -0.0, 0.0, 1.0, 3.0, NaN]
  sort with (x < y ? -1 : x > y ? 1 : 0): [3.0, NaN, 1.0, 2.0, NaN, 0.5] | with Double::compare: [0.5, 1.0, 2.0, 3.0, NaN, NaN]
  HashSet of 0.0, -0.0, NaN, NaN, 0.1 + 0.2, 0.3 has size 5 | map.get(NaN) = found | TreeSet of 0.0, -0.0 = [-0.0, 0.0]
  DoubleStream.of(1, NaN, 3).max() = NaN | Collections.max = NaN | Math.max chain = NaN
10. printing and parsing
  1.0E7  0.001  1.0E-4  100.0  2.0E23  0.3333333333333333  0.7999999999999999
  %.2f of 0.125 = 0.13 | of 0.135 = 0.14 | of 1.005 = 1.01 | of 2.675 = 2.68 | %.20f of 0.1 = 0.10000000000000000000
  new BigDecimal(1.005) = 1.00499999999999989341858963598497211933135986328125 | its HALF_UP to 2 places = 1.00 | BigDecimal.valueOf(1.005) HALF_UP = 1.01
  parse: "1e400" -> Infinity | "1e-400" -> 0.0 | "-0" -> -0.0 | "NaN" -> NaN | "0x1.8p1" -> 3.0 | " 2.5 " -> 2.5 | "2.5d" -> 2.5
  "2,5" throws NumberFormatException: For input string: "2,5" | Double.toHexString(0.1) = 0x1.999999999999ap-4
```

What it shows:
- **1. Binary fractions:**
  - 0.1 is stored as a value slightly above 0.1, and 0.2 as slightly above 0.2. Their sum rounds to the double just above the one nearest 0.3, so `== 0.3` is false. Sums of halves and quarters are exact.
  - `Double.toString` prints the shortest decimal that reads back as the same double, which is why 0.1 prints as "0.1" although it isn't 0.1. `new BigDecimal(0.1)` shows the exact stored value; `BigDecimal.valueOf(0.1)` goes through the string and gives 0.1.
  - `0.1f + 0.2f` printed 0.3 because a `float` prints fewer digits; it isn't more accurate.
- **2. The bit layout:**
  - 1.0 has a biased exponent of 1,023 (2^0) and a zero fraction (the leading 1 is implied); 0.1 is 1.6 × 2^−4 with the repeating fraction `999…9A`, rounded up in the last hex digit.
  - 0.0 and −0.0 differ only in the sign bit. `MIN_VALUE` is the smallest subnormal (the last fraction bit alone), and `MIN_NORMAL` the smallest number with the full 53 bits.
  - An all-ones exponent means Infinity (zero fraction) or NaN (non-zero fraction).
- **3. Special values:**
  - **NaN:** `NaN == NaN` is false and every `<` or `>` with NaN is false, so code that checks `x == x` or `!(x > limit)` treats NaN in surprising ways. `Double.isNaN` is the test. `Double.equals` compares bits, so a boxed NaN equals itself.
  - **−0.0:** `0.0 == -0.0`, but `Double.compare` and `equals` tell them apart. `Math.min(0.0, -0.0)` is −0.0, and a negative number too small to represent becomes −0.0.
  - **Dividing by zero:** gives ±Infinity for doubles, or NaN for 0/0. Integer division by zero throws. `Math.max(NaN, 1.0)` is NaN: one NaN poisons a whole computation.
- **4. Precision limits:**
  - At 10^16 the gap between doubles is 2, so adding 1 changes nothing. Above 2^53 not every `long` is a double: 9,007,199,254,740,993 comes back as …992.
  - A `float` loses whole integers above 2^24 (16,777,217 is 16,777,216).
  - `(double) Long.MAX_VALUE` is 2^63, one more than `Long.MAX_VALUE`, and casting it back saturates to `MAX_VALUE`, so the round trip looks exact when it isn't.
- **5. Casts and rounding:**
  - `(int)` truncates toward zero; `Math.round` is floor(x + 0.5), so 2.5 → 3 but −2.5 → −2; `Math.rint` rounds half to even (2.5 → 2.0).
  - `Math.round(0.49999999999999994)` is 0, as it should be (an old JDK bug gave 1, as I know it).
  - Casts from double saturate: NaN → 0, 10^20 → `Integer.MAX_VALUE`. But `(byte) 300.7` is 44, because it goes through `int` first (300) and then wraps.
  - `0.29 * 100` is 28.999999999999996, so `(int)` gives 28 and `Math.round` 29: **round, don't truncate**, when turning a computed double into an integer.
- **6. Comparing:**
  - **An absolute tolerance** (1e−9) works near 1 but calls 1e−20 and 2e−20 equal, and calls 10^17 and its next double different.
  - **A relative tolerance** handles both, but fails near zero: nothing is relatively close to 0.0.
  - **Ulps** count the representable doubles between two values: 0.1 + 0.2 is 1 ulp from 0.3, and 0.0 and −0.0 are 0 ulps apart.
  - In tests, use an absolute tolerance chosen for the quantity, a relative one, or both (P03 of the practice set).
  - `Math.fma` computes a·b + c with one rounding: it shows that 0.1 × 10 is 5.55 × 10^−17 above 1 before the rounding that makes `0.1 * 10 == 1.0` true.
- **7. Summing:**
  - Adding 0.1 ten times gives 0.9999999999999999, but `0.1 * 10` gives 1.0.
  - Ten million additions: the plain `double` loop drifted by 1.6 × 10^−4; a `float` accumulator gave 1,087,937, 9% off, because once the sum is large each 0.1f is a fraction of an ulp and rounds badly.
  - Kahan's loop and `DoubleStream.sum` (which compensates, as its documentation allows) gave 1000000.0, 5.55 × 10^−11 from the exact sum of the stored 0.1s.
  - Adding 1,000 ones to 10^16 one at a time loses all of them; adding them first keeps them. Order matters, which is also why a parallel sum can differ from a sequential one (Day 67).
- **8. Cancellation:**
  - **Variance:** E[x²] − E[x]² subtracts two numbers near 10^18 whose rounding errors are larger than the answer, and gave −128. Welford's update, or shifting every value by the first one, gave 22.5.
  - **Subtraction near 10^16:** `(1e16 + 3) − 1e16` is 4, because 10^16 + 3 rounded to 10^16 + 4 (ties to even).
  - **`1 − cos(1e−8)`** is 0, while the equal `2·sin²(0.5e−8)` keeps the answer, 5 × 10^−17. Rewrite formulas so they don't subtract nearly equal numbers.
- **9. Sorting, sets and maps:**
  - **`Arrays.sort(double[])` uses a total order:** −∞, negatives, −0.0, 0.0, positives, NaN last.
  - **A `<`/`>` comparator** says NaN "equals" everything. The list came back **unchanged**: TimSort found one ascending run, because no pair compared as out of order. On longer lists such a comparator can also throw "Comparison method violates its general contract", as I know it. `Double::compare` sorted correctly, NaN last.
  - **Hash sets:** 0.0 and −0.0 are two members; two NaNs are one. `0.1 + 0.2` and 0.3 are two members, so computed doubles make poor keys.
  - **Max:** `DoubleStream.max`, `Collections.max` and `Math.max` all returned NaN when one value was NaN.
- **10. Printing and parsing:**
  - **Text format:** `Double.toString` switches to E notation at 10^7 and below 10^−3. `2e23` prints as 2.0E23 (before JDK 19 it printed 1.9999999999999998E23, as I know it).
  - **`String.format("%.2f")`** rounds half up from the *decimal string*, not the stored value: 1.005 (stored as 1.00499999…) gave 1.01, and `%.20f` of 0.1 printed zeros instead of the stored digits. `new BigDecimal(1.005)` rounds the stored value and gives 1.00; `BigDecimal.valueOf` gives 1.01.
  - **`Double.parseDouble`:** "1e400" became Infinity and "1e−400" became 0.0 without an error. Spaces, a trailing `d` and hex floats were accepted; "2,5" was refused. Validate input with a grammar (JSON's, for example) before parsing.

## 4. Sums and sorts, timed
> **In one line:** compensated summation costs about twice a plain loop and is about 2,500 times more accurate here; exact `BigDecimal` costs hundreds of times more; primitives sort at least 3 times faster than boxes.
>
> **Picture:** the stretched ruler again, now with a stopwatch.

```java
import java.math.*;
import java.util.*;

public class FloatBench {                                                       // summing 10,000,000 doubles five ways (time and error against the exact sum), and sorting primitives against boxes
    static double naive(double[] a) { double s = 0; for (double x : a) s += x; return s; }
    static double kahan(double[] a) { double s = 0, c = 0; for (double x : a) { double y = x - c, t = s + y; c = (t - s) - y; s = t; } return s; }
    static double pairwise(double[] a, int lo, int hi) {                        // split in halves down to blocks of 128: the error grows with log n instead of n
        if (hi - lo <= 128) { double s = 0; for (int i = lo; i < hi; i++) s += a[i]; return s; }
        int mid = (lo + hi) >>> 1; return pairwise(a, lo, mid) + pairwise(a, mid, hi);
    }
    static float floatSum(double[] a) { float s = 0; for (double x : a) s += (float) x; return s; }
    static BigDecimal exact(double[] a, int n) { BigDecimal s = BigDecimal.ZERO; for (int i = 0; i < n; i++) s = s.add(new BigDecimal(a[i])); return s; }
    static double sink;
    static double time(Runnable r, int reps) { long t0 = System.nanoTime(); for (int i = 0; i < reps; i++) r.run(); return (System.nanoTime() - t0) / (double) reps; }
    public static void main(String[] args) {
        int n = 10_000_000; Random rnd = new Random(72); double[] a = new double[n];
        for (int i = 0; i < n; i++) a[i] = (rnd.nextDouble() - 0.5) * Math.pow(10, rnd.nextInt(7));   // signs mixed, magnitudes 0.5 to 500,000
        BigDecimal ex = exact(a, n); double exD = ex.doubleValue();
        double[] res = { naive(a), kahan(a), pairwise(a, 0, n), Arrays.stream(a).sum(), floatSum(a) };
        String[] name = { "plain loop", "Kahan loop", "pairwise (blocks of 128)", "Arrays.stream(a).sum()", "float accumulator" };
        System.out.println("10,000,000 doubles, exact sum " + ex.round(new MathContext(17)) + " (the nearest double is " + exD + ")");
        for (int i = 0; i < 5; i++) System.out.printf("  %-26s %-24s error %10.3e (%s ulps from the nearest double)%n", name[i], Double.toString(res[i]), new BigDecimal(res[i]).subtract(ex).doubleValue(), String.format("%,d", Math.abs(Math.round((res[i] - exD) / Math.ulp(exD)))));
        double[] ns = new double[6];
        for (int round = 0; round < 2; round++) {                               // the second round is printed: the first warms up the JIT
            ns[0] = time(() -> sink += naive(a), 5) / n; ns[1] = time(() -> sink += kahan(a), 5) / n; ns[2] = time(() -> sink += pairwise(a, 0, n), 5) / n;
            ns[3] = time(() -> sink += Arrays.stream(a).sum(), 5) / n; ns[4] = time(() -> sink += floatSum(a), 5) / n; ns[5] = time(() -> sink += exact(a, 1_000_000).doubleValue(), 1) / 1_000_000;
        }
        System.out.println("time per element:");
        for (int i = 0; i < 5; i++) System.out.printf("  %-26s %6.2f ns%n", name[i], ns[i]);
        System.out.printf("  %-26s %6.2f ns (first 1,000,000 only)%n", "BigDecimal, exact", ns[5]);
        int m = 2_000_000; double[] prim = Arrays.copyOf(a, m); double ps = 0, bs = 0;
        for (int round = 0; round < 2; round++) {
            double[] p = prim.clone(); long t0 = System.nanoTime(); Arrays.sort(p); ps = (System.nanoTime() - t0) / 1e6;
            List<Double> box = new ArrayList<>(m); for (double x : prim) box.add(x); t0 = System.nanoTime(); box.sort(null); bs = (System.nanoTime() - t0) / 1e6;
            boolean same = true; for (int i = 0; i < m; i++) same &= box.get(i) == p[i];
            if (round == 1) System.out.printf("sorting 2,000,000 values: double[] %.1f ms | List<Double> %.1f ms | same order: %s%n", ps, bs, same);
        }
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
10,000,000 doubles, exact sum 36935525.274308100 (the nearest double is 3.69355252743081E7)
  plain loop                 3.693552527432722E7      error  1.912e-05 (2,566 ulps from the nearest double)
  Kahan loop                 3.693552527430811E7      error  7.414e-09 (1 ulps from the nearest double)
  pairwise (blocks of 128)   3.6935525274307996E7     error -1.043e-07 (14 ulps from the nearest double)
  Arrays.stream(a).sum()     3.693552527430811E7      error  7.414e-09 (1 ulps from the nearest double)
  float accumulator          3.6935348E7              error -1.773e+02 (23,793,354,866 ulps from the nearest double)
time per element:
  plain loop                   0.85 ns
  Kahan loop                   2.05 ns
  pairwise (blocks of 128)     0.45 ns
  Arrays.stream(a).sum()       2.30 ns
  float accumulator            0.84 ns
  BigDecimal, exact          329.49 ns (first 1,000,000 only)
sorting 2,000,000 values: double[] 155.9 ms | List<Double> 655.9 ms | same order: true
```

Over 7 runs:
- **Accuracy:** on 10,000,000 values with mixed signs and magnitudes up to 500,000, the plain loop's result was 2,566 ulps from the nearest double to the exact sum. Pairwise summation was 14 ulps away, and Kahan and `Arrays.stream(a).sum()` 1 ulp. A `float` accumulator was off by 177, which is useless.
- **Speed:**
  - **Plain loop:** 0.85–1.46 ns per element. Every addition waits for the previous one, because the JIT may not reorder floating-point additions: reordering changes the result. As I know it, that is why it can't use SIMD here.
  - **Kahan and `Arrays.stream(a).sum()`:** 2.05–2.39 ns and 2.30–2.66 ns, about twice the plain loop, with four dependent operations per element instead of one.
  - **Pairwise:** 0.45–1.19 ns, faster than the plain loop in 7 of 7 runs, probably because separate blocks give the CPU independent additions to overlap.
  - **`BigDecimal`:** exact, but 265–329 ns per element (a new object per addition).
- **Sorting:** 2,000,000 values took 153–164 ms as a `double[]` and 590–656 ms as a `List<Double>`, at least 3 times slower: boxes to follow, `compareTo` calls, and a merge sort instead of the primitive dual-pivot quicksort, as I know them. Both gave the same order (no NaN or −0.0 here).
- **What to use:** for most metrics and averages a plain `double` sum is fine (2,566 ulps is still 5 × 10^−13 relative here). Use `DoubleStream.sum` or Kahan when you add millions of values or values of very different sizes, and `BigDecimal` or `long` only when the result must be exact (money, Day 42).

## 5. Patterns in production practice
> **In one line:** where floating point shows up in real services, and the habit for each.
>
> **Picture:** the stretched ruler in each room of the house.

- **Money:** never `double`. Use `BigDecimal` or a `long` of minor units (Day 42). Even "just for display", `%.2f` on a computed double can print a different cent than an exact calculation.
- **Metrics and averages:** doubles are fine. Keep running sums in a compensated form or use `DoubleStream.sum`, and compute variance with Welford's method (Micrometer and HdrHistogram avoid the problem differently, with buckets and integer counts, as I know them).
- **Comparisons in tests:** `assertEquals(expected, actual, delta)` with a delta chosen for the quantity, never `==` on computed values.
- **Converting to integers:** `Math.round` (or `Math.toIntExact(Math.round(x))` when overflow must be an error), never `(int)` on a computed value; check for NaN and range first (P09).
- **Keys and sort orders:** don't use computed doubles as map keys; round to a fixed number of decimal places or convert to a `long`. Sort with `Double.compare`, and decide where NaN goes.
- **JSON and APIs:** JSON numbers are often parsed as doubles. Ids above 2^53 lose digits in JavaScript clients, so send them as strings. Validate the number grammar and reject Infinity and NaN, which JSON doesn't allow (P11).
- **Loops:** count with an integer and compute `start + i * step`; a loop `for (double x = 0; x <= 1; x += 0.1)` runs a number of times that depends on rounding (P10).

## 6. Java built-ins used today, explained
> **In one line:** the JDK pieces for floating point.
>
> **Picture:** the tools on the ruler-maker's bench.

- **`Double.doubleToLongBits` / `doubleToRawLongBits` / `longBitsToDouble`:** the 64 bits; the first collapses every NaN to one canonical NaN (that is what `equals` and `hashCode` use), the raw one keeps the payload.
- **`Double.compare`, `Double.equals`, `Double.isNaN`, `isInfinite`, `isFinite`:** a total order (−0.0 < 0.0, NaN largest) and the tests.
- **`Math.ulp`, `Math.nextUp`, `Math.nextDown`, `Math.nextAfter`, `Math.getExponent`:** the gaps and neighbours.
- **`Math.round`, `Math.rint`, `Math.floor`, `Math.ceil`:** half up (toward +∞), half even, down, up; `round` returns a `long` (or `int` for a `float`).
- **`Math.fma`:** a·b + c with a single rounding.
- **`DoubleStream.sum` / `average`, `DoubleSummaryStatistics`:** compensated sums.
- **`Double.toString`, `Double.toHexString`, `String.format("%.nf")`, `Double.parseDouble`, `Double.valueOf`:** text in and out.
- **`BigDecimal(double)` against `BigDecimal.valueOf(double)`:** the exact stored value against the value of its shortest decimal string.
- **`StrictMath`:** the same results on every platform for functions like `sin` and `pow`; `Math` may use faster intrinsics that differ in the last bit, as I know it.

## 7. Common mistakes
> **In one line:** the floating-point bugs that reach production.
>
> **Picture:** the measurements that slid to the wrong mark.

1. `==` on computed doubles (0.1 + 0.2 != 0.3).
2. Money in `double`.
3. `(int) (x * 100)` instead of `Math.round`: 0.29 × 100 truncates to 28.
4. `x == Double.NaN` (always false) instead of `Double.isNaN(x)`.
5. A comparator using `<` and `>` on doubles with NaN in the data: the list wasn't sorted.
6. Computed doubles as map keys or in `distinct()`.
7. An absolute tolerance on values of very different sizes, or a relative one near zero.
8. E[x²] − E[x]² for variance: −128 here.
9. A `float` accumulator, or summing millions of values in a plain loop when the result matters.
10. A `double` loop counter: `x += 0.1` until `x <= 1`.
11. Trusting `Double.parseDouble` to validate input: "1e400" becomes Infinity, " 2.5d " is accepted.
12. Ids or `long` values above 2^53 passed through a `double` (or JavaScript), losing their last digits.

## 8. Every-corner checklist
> **In one line:** what to check in any floating-point code.
>
> **Picture:** the ruler inspection.

- Should this be a `double` at all (money, ids, counts)?
- Every `==` on a double: a tolerance, ulps, or a reason it's exact.
- Every cast to an integer: rounding mode, NaN, range.
- Every division: can the divisor be 0, and is Infinity or NaN handled?
- Every sum over many values: order, compensation.
- Every subtraction of similar values: cancellation.
- Sorting and keys: `Double.compare`, NaN, −0.0.
- Text: format with an explicit precision and locale; parse with validation.
- Tests with 0.0, −0.0, NaN, ±Infinity, `MIN_VALUE`, 2^53 + 1, and values like 0.1, 0.29, 1.005.

## 9. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards with a stretched ruler on the back.

1. **Why is 0.1 + 0.2 not 0.3?** Neither 0.1 nor 0.2 is exact in binary, and the sum rounds to the double above the one nearest 0.3 (1 ulp away).
2. **How do you compare doubles?** With a tolerance suited to the quantity: absolute, relative, or both. `==` only for values known to be exact.
3. **What is NaN?** The result of an undefined operation; it isn't equal to anything, itself included. Test with `Double.isNaN`.
4. **`0.0 == -0.0`?** True with `==`, false with `Double.equals` and `Double.compare`.
5. **How many digits does a double hold?** 53 bits, about 15–17 decimal digits; integers are exact only up to 2^53.
6. **`Math.round(-2.5)`?** −2: it rounds half toward +∞. `Math.rint(-2.5)` is −2.0 (half even), and `(int) -2.5` is −2.
7. **Why did my sum change when I reordered the data?** Addition of doubles isn't associative: 10^16 plus 1,000 ones depends on the order.
8. **How do you sum accurately?** Kahan or Neumaier compensation, pairwise summation, or `DoubleStream.sum`: 1 ulp against 2,566 for a plain loop here, at about twice the cost.
9. **Why use `BigDecimal.valueOf(d)` rather than `new BigDecimal(d)`?** `new` gives the exact binary value (0.1000000000000000055…), `valueOf` the decimal you meant.
10. **Why was my variance negative?** E[x²] − E[x]² cancels catastrophically for values far from zero; use Welford or shift the data.
11. **How does `Arrays.sort(double[])` treat NaN and −0.0?** A total order: −0.0 before 0.0, NaN last.
12. **`float` or `double`?** `double`, unless memory for huge arrays matters; a `float` accumulator was 9% off here.

## 10. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the ruler-maker's incident book.

1. **An invoice shows ₹28 instead of ₹29.** `(int) (0.29 * 100)` truncated 28.999999999999996. Use `BigDecimal`, or `Math.round` if it must stay in doubles.
2. **A dashboard shows a negative standard deviation (NaN after `sqrt`).** E[x²] − E[x]² on values near 10^9. Use Welford's method.
3. **A sort occasionally throws "Comparison method violates its general contract".** A comparator with `<`/`>` on doubles that include NaN. Use `Double.compare` and filter NaN.
4. **A JavaScript client shows order id 9007199254740993 as …992.** JSON numbers became doubles. Send ids as strings.
5. **A nightly total differs by 0.0002 from yesterday's for the same data.** The rows came back in a different order, or the sum went parallel. Use compensated summation, or exact arithmetic if the total must reconcile.
6. **A loop over 0.0, 0.1, …, 1.0 sometimes skips 1.0.** The accumulated counter reached 1.0000000000000002. Loop over integers and compute each value.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the ruler-maker's homework and pocket card.

- **Practice:** [Day 72 practice problems](day-72-practice-problems.md): 12 problems checked against Python (decoding the 64 bits, ulps apart, a tolerance compare, Neumaier summation, Java's casts and rounding, Welford's variance, the total order, histogram buckets at the edge, a safe conversion to `long`, counting grid points, validating JSON numbers, and NaN-aware keys).
- **Quick revision:**
  - 53 bits: 0.1 isn't exact; integers exact to 2^53.
  - NaN ≠ NaN; −0.0 == 0.0; `equals`/`compare` disagree with `==`.
  - Compare with a tolerance; count ulps for precision.
  - `Math.round`, not `(int)`; casts saturate; `round(-2.5)` = −2.
  - Sum with compensation; avoid subtracting near-equal values; Welford for variance.
  - Sort with `Double.compare`; no computed doubles as keys.
  - Money: `BigDecimal`. Text: `valueOf`, validated parsing.
