# Backend Day 42: Money and numbers in Java (why `double` is wrong for money and where it is actually "fine", `BigDecimal` equals vs compareTo, scale vs precision, the seven rounding modes on one table, `divide` that throws, the vanished and the invented paisa, largest-remainder allocation, tax per line vs on the total, rounding bias over a million amounts, `int`/`long` overflow and `Math.*Exact`, currencies with 0, 2, 3 and 4 decimals, locale formatting and the missing lakh grouping, lenient parsing, the JSON double trap, a small `Money` type, and an EMI schedule that needs a last-payment fix)

**Goal:**
- Store, add, split, round, format and send money without losing or inventing a paisa.
- Know the exact `BigDecimal` rules that cause bugs (`equals`, scale, `divide`, `setScale`) because you saw them run.
- Ready for: "Why not `double` for money?", "`equals` vs `compareTo` on `BigDecimal`?", "What is banker's rounding?", "How do you split ₹100 three ways?", "Tax per line or on the total?", "How do you send money in JSON?", "How many decimals does JPY have?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, no libraries, no database, no network.
- Every program is deterministic (fixed random seeds, no clocks): each printed the same output on 3 runs (same md5). The output pasted below is the real output of the build run.
- The EMI schedule in §7 was re-computed independently with Python's `decimal` module and matched to the paisa (EMI 43725.74, total interest 24708.85, last payment 43725.71). The rounding drift in §5 matches a hand estimate (about +500 for HALF_UP, about −4,500 for truncation, per million amounts).
- Locale output (§6) comes from the JDK's built-in CLDR data; another JDK version can print different spaces or symbols (**as I know it**). Database types, JSON libraries and Spring notes in §8 are **as I know them, not run**.
- Builds on backend [Day 1](day-01-sql-basics.md) (SQL types), [Day 32](day-32-api-design-in-depth.md) (API design), [Day 35](day-35-serialization-formats-compression.md) (JSON) and [Day 39](day-39-text-encodings-unicode-utf8.md) (the non-ASCII spaces in §6).

---

## 1. Simple explanation
> **In one line:** a computer's normal decimal numbers (`double`) are tiny approximations, so for money we count whole paise (a `long`) or use exact decimals (`BigDecimal`), and we decide on purpose where and how to round.
>
> **Picture:** a shopkeeper with a jar of coins. You can't hand someone a third of a coin. When three friends split ₹100, someone gets the extra paisa, and the shopkeeper writes down exactly who. A `double` is like a scale that weighs coins almost right; fine for flour, wrong for coins.

- **`double` stores binary fractions.** 0.1 has no exact binary form (like 1/3 in decimal), so `0.1 + 0.2` is `0.30000000000000004`.
- **Two safe ways to hold money:** a `long` count of the smallest unit (paise, cents), or `BigDecimal` (an exact decimal: digits + where the point is).
- **Rounding is a business rule.** Which mode (HALF_UP, HALF_EVEN …), at which step (each line or the total), to how many decimals (depends on the currency).
- **Splitting must add up.** 100.00 / 3 = 33.33 three times = 99.99; one paisa has to go to someone on purpose.
- **Edges:** numbers overflow silently, currencies have 0 to 4 decimals, every country writes numbers differently, and JSON readers often turn numbers into `double`.

## 2. Key definitions
> **In one line:** the words for exact money.
>
> **Picture:** the labels on the coin jar.

| Term | Meaning |
|---|---|
| Binary floating point | `float`/`double`: a binary fraction × a power of 2; most decimals are stored approximately |
| Minor unit | the smallest unit of a currency: paisa (INR), cent (USD), fils (BHD, 1/1000); JPY has none beyond the yen |
| `BigDecimal` | an exact decimal = `unscaledValue × 10^-scale`; 123.45 is 12345 with scale 2 |
| Scale | how many digits are after the point (2.00 has scale 2); can be negative (1E+3 has scale −3) |
| Precision | how many significant digits in total (1234.5678 has precision 8) |
| `MathContext` | a precision + rounding mode, for operations whose exact result never ends (1/3) |
| `RoundingMode` | the rule for dropping digits: UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN |
| HALF_EVEN (banker's rounding) | a tie (exactly .5) goes to the even neighbour: 2.5 → 2, 3.5 → 4; ties don't all push one way |
| Allocation | splitting an amount into parts that add up exactly |
| Largest remainder | allocation method: floor each share, give the leftover units to the biggest fractional parts |
| Overflow | a result too big for the type; `int`/`long` wrap around to negative without an error |
| ISO 4217 | the 3-letter currency codes (INR, USD) and their minor-unit digits |
| Locale | a language + country setting that decides `1,234.56` vs `1.234,56` and the currency symbol |
| EMI | equated monthly instalment: a fixed loan payment covering interest + principal |

## 3. Why money is not a `double`
> **In one line:** `double` gets almost every decimal slightly wrong; the error is tiny in sums but bites in comparisons, multiplication, rounding at .5 and very large amounts.
>
> **Picture:** a ruler with marks every 1/1024 of a metre; you can't mark exactly 10 cm, only very close.

```java
import java.math.*; import java.util.*;

// Why money is not a double. Every number here is exact and the same on every run (fixed seed).
public class Floats {
    public static void main(String[] a) {
        System.out.println("1) 0.1 + 0.2 = " + (0.1 + 0.2) + "   == 0.3? " + (0.1 + 0.2 == 0.3));
        System.out.println("2) new BigDecimal(0.1)     = " + new BigDecimal(0.1));
        System.out.println("   BigDecimal.valueOf(0.1) = " + BigDecimal.valueOf(0.1) + "   (uses Double.toString, the shortest decimal that round-trips)");
        double d = 0; for (int i = 0; i < 1_000_000; i++) d += 0.01;
        long cents = 0; for (int i = 0; i < 1_000_000; i++) cents += 1;
        BigDecimal b = BigDecimal.ZERO, c = new BigDecimal("0.01"); for (int i = 0; i < 1_000_000; i++) b = b.add(c);
        System.out.println("3) add 0.01 a million times: double " + d + " | long cents " + cents / 100 + "." + String.format("%02d", cents % 100) + " | BigDecimal " + b);
        Random r = new Random(42); double sum = 0; BigDecimal exact = BigDecimal.ZERO; int wrongAfterRounding = 0; BigDecimal worst = BigDecimal.ZERO;
        for (int i = 0; i < 1_000_000; i++) {
            long p = 1 + r.nextInt(100_000_00); double pd = p / 100.0; sum += pd; exact = exact.add(BigDecimal.valueOf(p, 2));
            if (i % 1000 == 999) { BigDecimal err = new BigDecimal(sum).subtract(exact).abs(); if (err.compareTo(worst) > 0) worst = err; if (new BigDecimal(sum).setScale(2, RoundingMode.HALF_EVEN).compareTo(exact) != 0) wrongAfterRounding++; }
        }
        System.out.println("4) 1,000,000 random prices up to 100,000.00: exact total " + exact + ", double total " + BigDecimal.valueOf(sum) + ";");
        System.out.println("   checked every 1,000 items: the double, rounded to cents, was wrong at " + wrongAfterRounding + " of 1,000 checkpoints; largest error " + worst.setScale(6, RoundingMode.HALF_EVEN) + " (far below half a cent)");
        System.out.println("5) 1.10 * 3 as double = " + (1.10 * 3) + "; as BigDecimal = " + new BigDecimal("1.10").multiply(BigDecimal.valueOf(3)));
        System.out.println("6) float has ~7 digits: 16777217f = " + (long) 16777217f + "; 123456.78f = " + new BigDecimal(123456.78f));
        double big = 90_071_992_547_409.93;
        System.out.println("7) a double near 2^53 cents: 90,071,992,547,409.93 is stored as " + new BigDecimal(big).setScale(4, RoundingMode.HALF_EVEN) + " (cents are gone)");
        System.out.println("8) round 1.005 to cents: Math.round(1.005 * 100) / 100.0 = " + Math.round(1.005 * 100) / 100.0 + "; new BigDecimal(1.005) HALF_UP = " + new BigDecimal(1.005).setScale(2, RoundingMode.HALF_UP)
            + "; new BigDecimal(\"1.005\") HALF_UP = " + new BigDecimal("1.005").setScale(2, RoundingMode.HALF_UP) + "  (the double is really 1.00499999...)");
        System.out.println("9) Math.round(2.5) = " + Math.round(2.5) + ", Math.round(-2.5) = " + Math.round(-2.5) + ", Math.rint(2.5) = " + Math.rint(2.5) + "  (three different rules)");
    }
}
```

Real output (JDK 21):

```text
1) 0.1 + 0.2 = 0.30000000000000004   == 0.3? false
2) new BigDecimal(0.1)     = 0.1000000000000000055511151231257827021181583404541015625
   BigDecimal.valueOf(0.1) = 0.1   (uses Double.toString, the shortest decimal that round-trips)
3) add 0.01 a million times: double 10000.000000171856 | long cents 10000.00 | BigDecimal 10000.00
4) 1,000,000 random prices up to 100,000.00: exact total 49984676231.41, double total 49984676231.41043;
   checked every 1,000 items: the double, rounded to cents, was wrong at 0 of 1,000 checkpoints; largest error 0.000922 (far below half a cent)
5) 1.10 * 3 as double = 3.3000000000000003; as BigDecimal = 3.30
6) float has ~7 digits: 16777217f = 16777216; 123456.78f = 123456.78125
7) a double near 2^53 cents: 90,071,992,547,409.93 is stored as 90071992547409.9375 (cents are gone)
8) round 1.005 to cents: Math.round(1.005 * 100) / 100.0 = 1.0; new BigDecimal(1.005) HALF_UP = 1.00; new BigDecimal("1.005") HALF_UP = 1.01  (the double is really 1.00499999...)
9) Math.round(2.5) = 3, Math.round(-2.5) = -2, Math.rint(2.5) = 2.0  (three different rules)
```

**What the run shows:**
- **1–2:** `0.1` is really `0.1000000000000000055511151231257827021181583404541015625`. `new BigDecimal(0.1)` shows you the true stored value; `BigDecimal.valueOf(0.1)` goes through `Double.toString`, which gives the shortest decimal that maps back to the same double, so it says `0.1`.
- **3:** adding 0.01 a million times gave `10000.000000171856` with `double`, but exactly `10000.00` with `long` paise or `BigDecimal`.
- **4 (an honest finding):** a million random prices summed as `double`, then rounded to 2 decimals, gave the **right** paise at all 1,000 checkpoints; the largest error was 0.000922, far under half a paisa. So `double` sums of normal sizes often round back correctly. That is luck with size, not a guarantee: the next lines show where it really breaks.
- **5:** `1.10 * 3` is `3.3000000000000003`; `== 3.3` is false, so an "is the bill paid?" check fails.
- **6:** `float` keeps about 7 digits: 16,777,217 becomes 16,777,216 and 123456.78 becomes 123456.78125. Never use `float` for money.
- **7:** near 2^53 paise the gap between doubles is bigger than a paisa: 90,071,992,547,409.93 is stored as …409.9375.
- **8:** rounding 1.005 to 2 decimals: the double is really 1.00499999…, so `Math.round(1.005 * 100) / 100.0` gives `1.0` and `new BigDecimal(1.005)` HALF_UP gives `1.00`, while the string `"1.005"` gives `1.01`. This is the classic "the customer's receipt is 1 paisa off" bug.
- **9:** `Math.round` rounds ties up (toward +∞: 2.5 → 3, −2.5 → −2), `Math.rint` rounds ties to even (2.5 → 2.0). Two built-ins, two rules.

**Dry run of line 1 (simplified):** 0.1 in binary is 0.000110011001100… forever. The double keeps 53 significant bits, so it stores a value a little above 0.1. 0.2 is the same pattern shifted, also a little above. Their sum lands on the double just above 0.3 (…04), not on the double nearest 0.3 (which is a little below 0.3). So `==` says false.

## 4. `BigDecimal` rules that surprise people
> **In one line:** `BigDecimal` is exact, but it remembers how many decimals you wrote, refuses to guess when rounding is needed, and `equals` cares about that scale.
>
> **Picture:** a price tag that says "2.00" is a different tag from "2.0", even though they are the same price.

```java
import java.math.*; import java.util.*;

// The BigDecimal rules that surprise people. Every line is deterministic.
public class BigDecimalRules {
    public static void main(String[] a) {
        BigDecimal two = new BigDecimal("2.0"), twoo = new BigDecimal("2.00");
        System.out.println("1) 2.0 equals 2.00? " + two.equals(twoo) + " | compareTo == 0? " + (two.compareTo(twoo) == 0) + " | scales " + two.scale() + " and " + twoo.scale());
        Set<BigDecimal> hs = new HashSet<>(List.of(two, twoo)); Set<BigDecimal> ts = new TreeSet<>(List.of(two, twoo));
        System.out.println("2) HashSet{2.0, 2.00} size " + hs.size() + " | TreeSet size " + ts.size() + "  (HashSet uses equals, TreeSet uses compareTo)");
        System.out.println("3) 2.00.stripTrailingZeros() = " + twoo.stripTrailingZeros() + " | 100.stripTrailingZeros() = " + new BigDecimal("100").stripTrailingZeros()
            + " | toPlainString = " + new BigDecimal("100").stripTrailingZeros().toPlainString());
        BigDecimal p = new BigDecimal("19.99"), q = new BigDecimal("3"), rate = new BigDecimal("0.18");
        System.out.println("4) scale grows: 19.99 * 0.18 = " + p.multiply(rate) + " (scale " + p.multiply(rate).scale() + "); 19.99 + 0.180 = " + p.add(new BigDecimal("0.180")));
        try { System.out.println(BigDecimal.ONE.divide(q)); } catch (ArithmeticException e) { System.out.println("5) 1 / 3 with no rounding -> ArithmeticException: " + e.getMessage()); }
        System.out.println("   1 / 3 with scale 2 HALF_EVEN = " + BigDecimal.ONE.divide(q, 2, RoundingMode.HALF_EVEN) + " | MathContext.DECIMAL64 = " + BigDecimal.ONE.divide(q, MathContext.DECIMAL64));
        System.out.println("   1 / 8 with no rounding = " + BigDecimal.ONE.divide(new BigDecimal("8")) + " (exact, so allowed)");
        System.out.println("6) precision is not scale: 1234.5678 round(MathContext(3)) = " + new BigDecimal("1234.5678").round(new MathContext(3)) + " ; setScale(3) = " + new BigDecimal("1234.5678").setScale(3, RoundingMode.HALF_EVEN));
        try { new BigDecimal("1.235").setScale(2); } catch (ArithmeticException e) { System.out.println("7) 1.235.setScale(2) with no mode -> ArithmeticException: " + e.getMessage()); }
        System.out.println("   1.230.setScale(2) with no mode = " + new BigDecimal("1.230").setScale(2) + " (no digits lost, so allowed)");
        String[] vals = {"2.5", "3.5", "-2.5", "2.4", "2.6", "1.005", "-1.005"};
        RoundingMode[] modes = {RoundingMode.UP, RoundingMode.DOWN, RoundingMode.CEILING, RoundingMode.FLOOR, RoundingMode.HALF_UP, RoundingMode.HALF_DOWN, RoundingMode.HALF_EVEN};
        System.out.println("8) rounding table (to 0 places; 1.005 rows to 2 places):");
        StringBuilder h = new StringBuilder(String.format("   %-7s", "value")); for (RoundingMode m : modes) h.append(String.format("%10s", m)); System.out.println(h);
        for (String v : vals) {
            int sc = v.contains("1.005") ? 2 : 0; StringBuilder sb = new StringBuilder(String.format("   %-7s", v));
            for (RoundingMode m : modes) sb.append(String.format("%10s", new BigDecimal(v).setScale(sc, m).toPlainString())); System.out.println(sb);
        }
        System.out.println("9) 1E+3 toString = " + new BigDecimal("1E+3") + " | toPlainString = " + new BigDecimal("1E+3").toPlainString() + " | scale " + new BigDecimal("1E+3").scale());
        System.out.println("10) BigDecimal.valueOf(12345, 2) = " + BigDecimal.valueOf(12345, 2) + " | unscaledValue of 123.45 = " + new BigDecimal("123.45").unscaledValue()
            + " | movePointRight(2).longValueExact() = " + new BigDecimal("123.45").movePointRight(2).longValueExact());
        try { new BigDecimal("123.456").movePointRight(2).longValueExact(); } catch (ArithmeticException e) { System.out.println("    123.456 -> cents longValueExact -> ArithmeticException: " + e.getMessage()); }
        System.out.println("    123.456 -> cents longValue (no Exact) = " + new BigDecimal("123.456").movePointRight(2).longValue() + " (silently dropped .6)");
    }
}
```

Real output (JDK 21):

```text
1) 2.0 equals 2.00? false | compareTo == 0? true | scales 1 and 2
2) HashSet{2.0, 2.00} size 2 | TreeSet size 1  (HashSet uses equals, TreeSet uses compareTo)
3) 2.00.stripTrailingZeros() = 2 | 100.stripTrailingZeros() = 1E+2 | toPlainString = 100
4) scale grows: 19.99 * 0.18 = 3.5982 (scale 4); 19.99 + 0.180 = 20.170
5) 1 / 3 with no rounding -> ArithmeticException: Non-terminating decimal expansion; no exact representable decimal result.
   1 / 3 with scale 2 HALF_EVEN = 0.33 | MathContext.DECIMAL64 = 0.3333333333333333
   1 / 8 with no rounding = 0.125 (exact, so allowed)
6) precision is not scale: 1234.5678 round(MathContext(3)) = 1.23E+3 ; setScale(3) = 1234.568
7) 1.235.setScale(2) with no mode -> ArithmeticException: Rounding necessary
   1.230.setScale(2) with no mode = 1.23 (no digits lost, so allowed)
8) rounding table (to 0 places; 1.005 rows to 2 places):
   value          UP      DOWN   CEILING     FLOOR   HALF_UP HALF_DOWN HALF_EVEN
   2.5             3         2         3         2         3         2         2
   3.5             4         3         4         3         4         3         4
   -2.5           -3        -2        -2        -3        -3        -2        -2
   2.4             3         2         3         2         2         2         2
   2.6             3         2         3         2         3         3         3
   1.005        1.01      1.00      1.01      1.00      1.01      1.00      1.00
   -1.005      -1.01     -1.00     -1.00     -1.01     -1.01     -1.00     -1.00
9) 1E+3 toString = 1E+3 | toPlainString = 1000 | scale -3
10) BigDecimal.valueOf(12345, 2) = 123.45 | unscaledValue of 123.45 = 12345 | movePointRight(2).longValueExact() = 12345
    123.456 -> cents longValueExact -> ArithmeticException: Rounding necessary
    123.456 -> cents longValue (no Exact) = 12345 (silently dropped .6)
```

**What the run shows:**
- **1–2:** `2.0.equals(2.00)` is **false** (different scale); `compareTo` is 0. So a `HashSet` (uses `equals`/`hashCode`) keeps both, and a `TreeSet` (uses `compareTo`) keeps one. Same trap for `HashMap` keys and for `assertEquals` in tests. Compare money with `compareTo`, or normalise the scale first.
- **3:** `stripTrailingZeros()` on 100 gives `1E+2`, and `toString` shows that as scientific notation; print with `toPlainString()`.
- **4:** scale grows on multiply (19.99 × 0.18 = 3.5982, scale 4) and add takes the larger scale (20.170). Round at the step your business rule names, not at random places.
- **5:** `1 / 3` with no rounding **throws** (`Non-terminating decimal expansion`). Give a scale + mode or a `MathContext`. `1 / 8` is allowed because 0.125 is exact.
- **6:** precision ≠ scale: rounding 1234.5678 to precision 3 gives `1.23E+3`; to scale 3 gives `1234.568`. For money you almost always want `setScale`.
- **7:** `setScale(2)` with no mode throws `Rounding necessary` if digits would be lost, and works when they wouldn't (1.230 → 1.23). That makes it a good guard: "this amount must already have at most 2 decimals".
- **8, the table:** read the 2.5 row: UP and HALF_UP give 3, DOWN, HALF_DOWN and HALF_EVEN give 2. Read the −2.5 row: CEILING gives −2 and FLOOR gives −3 (towards +∞ and −∞), while UP/DOWN mean away from or towards zero. The 3.5 row is where HALF_EVEN differs from HALF_DOWN (4 vs 3).
- **9–10:** `1E+3` has scale −3. `BigDecimal.valueOf(12345, 2)` builds 123.45 straight from paise; `movePointRight(2).longValueExact()` turns rupees back into paise and **throws** if there are leftover digits, while `longValue()` silently dropped .6.

**Dry run, HALF_EVEN on 2.345 → 2 decimals:** the digit dropped is 5 with nothing after it, so it's a tie. The kept last digit is 4 (even), so stay: 2.34. For 2.355: kept digit 5 is odd, so go up to the even 6: 2.36. For 2.3451: not a tie (more than half), go up: 2.35.

## 5. Splitting money and where to round
> **In one line:** split in whole minor units and give the leftover paise out on purpose; and pick one place to round tax, because "per line" and "on the total" give different answers.
>
> **Picture:** sharing 10 sweets between 3 children: each gets 3 and one child gets the extra; you don't cut a sweet into thirds or hand out 11.

```java
import java.math.*; import java.util.*;

// Splitting money without losing or inventing a paisa, and where rounding happens.
public class Allocation {
    // Largest-remainder: floor every share in minor units, then hand the leftover units one each
    // to the biggest remainders (ties -> earlier index). Sum is always exact.
    static long[] allocate(long total, long[] weights) {
        long w = 0; for (long x : weights) w += x;
        long[] out = new long[weights.length]; long given = 0; long[] rem = new long[weights.length];
        for (int i = 0; i < weights.length; i++) { out[i] = Math.floorDiv(total * weights[i], w); rem[i] = Math.floorMod(total * weights[i], w); given += out[i]; }
        Integer[] idx = new Integer[weights.length]; for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (x, y) -> rem[y] != rem[x] ? Long.compare(rem[y], rem[x]) : Integer.compare(x, y));
        for (int k = 0; k < total - given; k++) out[idx[k]]++;
        return out;
    }
    static String rs(long paise) { return BigDecimal.valueOf(paise, 2).toPlainString(); }
    static String rs(long[] v) { StringBuilder s = new StringBuilder("["); long t = 0; for (long x : v) { s.append(s.length() > 1 ? ", " : "").append(rs(x)); t += x; } return s + "] sum " + rs(t); }

    public static void main(String[] a) {
        BigDecimal hundred = new BigDecimal("100.00"), each = hundred.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_EVEN);
        System.out.println("1) 100.00 / 3 = " + each + " each; 3 x " + each + " = " + each.multiply(BigDecimal.valueOf(3)) + "  -> one paisa vanished");
        System.out.println("   largest remainder, equal weights: " + rs(allocate(10000, new long[]{1, 1, 1})));
        System.out.println("2) 1000.00 by ratio 1:2:4         : " + rs(allocate(100000, new long[]{1, 2, 4})));
        System.out.println("   100.00 by ratio 1:1:1:1:1:1:1   : " + rs(allocate(10000, new long[]{1, 1, 1, 1, 1, 1, 1})));
        long[] naive = new long[7]; long ns = 0; for (int i = 0; i < 7; i++) { naive[i] = Math.round(10000 / 7.0); ns += naive[i]; }
        System.out.println("   naive round each (14.29 x 7)    : sum " + rs(ns) + "  -> three paise invented");
        System.out.println("   0.05 split 3 ways               : " + rs(allocate(5, new long[]{1, 1, 1})));

        // Tax: per line then sum, vs sum then tax once. Both are 'correct'; they differ, and the invoice must say which.
        BigDecimal rate = new BigDecimal("0.18"); Random r = new Random(7);
        System.out.println("3) 18% tax on invoices of 50 lines (prices 0.01..99.99), HALF_UP, per line vs on the total:");
        int differ = 0; long maxDiff = 0;
        for (int inv = 0; inv < 10_000; inv++) {
            BigDecimal perLine = BigDecimal.ZERO, net = BigDecimal.ZERO;
            for (int l = 0; l < 50; l++) { BigDecimal pr = BigDecimal.valueOf(1 + r.nextInt(9999), 2); net = net.add(pr); perLine = perLine.add(pr.multiply(rate).setScale(2, RoundingMode.HALF_UP)); }
            BigDecimal onTotal = net.multiply(rate).setScale(2, RoundingMode.HALF_UP);
            long diff = Math.abs(perLine.subtract(onTotal).movePointRight(2).longValueExact());
            if (diff != 0) differ++; maxDiff = Math.max(maxDiff, diff);
        }
        System.out.println("   10,000 invoices: " + differ + " differ; largest difference " + maxDiff + " paise");
        BigDecimal tiny = new BigDecimal("0.02"); BigDecimal lines = BigDecimal.ZERO;
        for (int i = 0; i < 1000; i++) lines = lines.add(tiny.multiply(rate).setScale(2, RoundingMode.HALF_UP));
        System.out.println("   extreme: 1,000 lines of 0.02 -> tax per line " + tiny.multiply(rate) + " rounds to " + tiny.multiply(rate).setScale(2, RoundingMode.HALF_UP)
            + "; per-line total " + lines + " vs on total " + tiny.multiply(BigDecimal.valueOf(1000)).multiply(rate).setScale(2, RoundingMode.HALF_UP));

        // Bias: rounding 1,000,000 amounts with 3 decimals to 2 decimals.
        Random r2 = new Random(11);
        BigDecimal errUp = BigDecimal.ZERO, errEven = BigDecimal.ZERO, errDown = BigDecimal.ZERO;
        for (int i = 0; i < 1_000_000; i++) {
            BigDecimal v = BigDecimal.valueOf(r2.nextInt(1_000_000), 3);
            errUp = errUp.add(v.setScale(2, RoundingMode.HALF_UP).subtract(v));
            errEven = errEven.add(v.setScale(2, RoundingMode.HALF_EVEN).subtract(v));
            errDown = errDown.add(v.setScale(2, RoundingMode.DOWN).subtract(v));
        }
        System.out.println("4) rounding 1,000,000 random 3-decimal amounts to 2 decimals, total drift: HALF_UP " + errUp + " | HALF_EVEN " + errEven + " | DOWN (truncate) " + errDown);
    }
}
```

Real output (JDK 21):

```text
1) 100.00 / 3 = 33.33 each; 3 x 33.33 = 99.99  -> one paisa vanished
   largest remainder, equal weights: [33.34, 33.33, 33.33] sum 100.00
2) 1000.00 by ratio 1:2:4         : [142.86, 285.71, 571.43] sum 1000.00
   100.00 by ratio 1:1:1:1:1:1:1   : [14.29, 14.29, 14.29, 14.29, 14.28, 14.28, 14.28] sum 100.00
   naive round each (14.29 x 7)    : sum 100.03  -> three paise invented
   0.05 split 3 ways               : [0.02, 0.02, 0.01] sum 0.05
3) 18% tax on invoices of 50 lines (prices 0.01..99.99), HALF_UP, per line vs on the total:
   10,000 invoices: 8132 differ; largest difference 8 paise
   extreme: 1,000 lines of 0.02 -> tax per line 0.0036 rounds to 0.00; per-line total 0.00 vs on total 3.60
4) rounding 1,000,000 random 3-decimal amounts to 2 decimals, total drift: HALF_UP 503.501 | HALF_EVEN 4.391 | DOWN (truncate) -4503.619
```

**What the run shows:**
- **1:** 100.00 / 3 = 33.33 each, and 3 × 33.33 = 99.99: a paisa **vanished**. Largest remainder gives [33.34, 33.33, 33.33], sum 100.00.
- **2:** ratio 1:2:4 of 1000.00 → [142.86, 285.71, 571.43], sum exact. Seven equal parts of 100.00 → four of 14.29 and three of 14.28. Rounding each share on its own (14.29 × 7) gives 100.03: three paise **invented**. 0.05 three ways → [0.02, 0.02, 0.01].
- **3:** for 10,000 invoices of 50 random lines, tax per line (rounded each line) and tax on the total (rounded once) differed on **8,132 invoices**, by up to **8 paise**. In the extreme case, 1,000 lines of ₹0.02 have tax ₹0.0036 each, which rounds to 0.00, so per-line tax is 0.00 while tax on the total is 3.60. Neither is "wrong"; the law, your contract or your tax authority says which, and the invoice and the payment system must use the **same** rule.
- **4:** rounding a million 3-decimal amounts to 2 decimals: HALF_UP drifted **+503.501** (ties always go up), truncating drifted **−4,503.619**, HALF_EVEN only **+4.391**. That's why banks and many ledgers use HALF_EVEN for interest. Check: a tie (third decimal = 5) happens on 1 in 10 amounts and HALF_UP adds 0.005 each time, so expect about 0.0005 × 1,000,000 = +500.

**Dry run, largest remainder for 100.00 into 7 equal parts (in paise):**

| Step | Value |
|---|---|
| total × weight / sum of weights | 10000 × 1 / 7 = 1428 remainder 4, for every share |
| floors | 1428 × 7 = 9996 given |
| leftover | 10000 − 9996 = 4 paise |
| remainders all equal (4), tie → lower index first | shares 0, 1, 2, 3 get +1 |
| result | 1429, 1429, 1429, 1429, 1428, 1428, 1428 = 10000 |

## 6. Overflow, currencies, locales, parsing and JSON
> **In one line:** whole numbers wrap around silently, currencies have different decimals, every locale writes numbers differently, and JSON readers can turn your amount into a `double`.
>
> **Picture:** an old car odometer that rolls from 99999 back to 00000, shown at a border where each country writes the number its own way.

```java
import java.math.*; import java.text.*; import java.util.*;

// Overflow, currencies, locales, parsing, and the JSON trap.
public class Edges {
    public static void main(String[] a) throws Exception {
        int maxCents = Integer.MAX_VALUE;
        System.out.println("1) int cents max = " + BigDecimal.valueOf(maxCents, 2) + " ; +1 paisa wraps to " + BigDecimal.valueOf(maxCents + 1, 2));
        try { Math.addExact(maxCents, 1); } catch (ArithmeticException e) { System.out.println("   Math.addExact(int max, 1) -> ArithmeticException: " + e.getMessage()); }
        System.out.println("   long cents max = " + BigDecimal.valueOf(Long.MAX_VALUE, 2).toPlainString());
        long price = 4_000_000_000L, qty = 3_000_000_000L;
        System.out.println("   4e9 * 3e9 as long = " + price * qty + " (wrapped, no error)");
        try { Math.multiplyExact(price, qty); } catch (ArithmeticException e) { System.out.println("   Math.multiplyExact -> ArithmeticException: " + e.getMessage()); }
        System.out.println("   Math.abs(Long.MIN_VALUE) = " + Math.abs(Long.MIN_VALUE) + " (still negative)");

        System.out.println("2) minor units per currency (Currency.getDefaultFractionDigits):");
        for (String c : new String[]{"INR", "USD", "EUR", "JPY", "KRW", "BHD", "KWD", "CLF", "XAU"}) {
            Currency cur = Currency.getInstance(c); System.out.println("   " + c + " " + cur.getDefaultFractionDigits() + "  " + cur.getDisplayName(Locale.ENGLISH));
        }
        long minor = 123456;
        System.out.println("   the same 123456 minor units: INR " + BigDecimal.valueOf(minor, 2) + " | JPY " + BigDecimal.valueOf(minor, 0) + " | BHD " + BigDecimal.valueOf(minor, 3));

        BigDecimal amt = new BigDecimal("1234567.891");
        System.out.println("3) formatting 1234567.891 as currency:");
        for (Locale l : new Locale[]{Locale.US, Locale.GERMANY, Locale.FRANCE, Locale.forLanguageTag("en-IN"), Locale.forLanguageTag("hi-IN"), Locale.JAPAN, Locale.forLanguageTag("de-CH")}) {
            NumberFormat f = NumberFormat.getCurrencyInstance(l);
            String s = f.format(amt); StringBuilder cps = new StringBuilder();
            for (char ch : s.toCharArray()) if (ch > 127) cps.append(String.format(" U+%04X", (int) ch));
            System.out.println(String.format("   %-6s %-22s non-ASCII:%s", l.toLanguageTag(), s, cps.length() == 0 ? " none" : cps));
        }
        NumberFormat inr = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")); inr.setCurrency(Currency.getInstance("JPY"));
        System.out.println("   en-IN format but currency JPY: " + inr.format(amt) + " (setCurrency does not change the fraction digits; getCurrencyInstance(Locale.JAPAN) gave 0)");
        DecimalFormat inPat = (DecimalFormat) NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        System.out.println("   en-IN pattern " + inPat.toPattern() + " grouping size " + inPat.getGroupingSize() + " -> 12,34,567.89 (lakh) is NOT produced by DecimalFormat");
        DecimalFormat lakhTry = new DecimalFormat("#,##,##0.00");
        System.out.println("   new DecimalFormat(\"#,##,##0.00\").format(1234567.891) = " + lakhTry.format(amt) + " (only the last group size is used)");

        System.out.println("4) parsing \"1.234,56\":");
        NumberFormat de = NumberFormat.getNumberInstance(Locale.GERMANY), us = NumberFormat.getNumberInstance(Locale.US);
        System.out.println("   de-DE parse -> " + de.parse("1.234,56") + " | en-US parse -> " + us.parse("1.234,56") + " (stops at the comma, no error)");
        ParsePosition pp = new ParsePosition(0); us.parse("1.234,56", pp);
        System.out.println("   en-US ParsePosition index after parse = " + pp.getIndex() + " of 8 -> use this to reject partial parses");
        DecimalFormat df = (DecimalFormat) NumberFormat.getNumberInstance(Locale.US); df.setParseBigDecimal(true);
        System.out.println("   setParseBigDecimal(true): 0.1 -> " + df.parse("0.1").getClass().getSimpleName() + " " + df.parse("0.1") + " ; default gives " + us.parse("0.1").getClass().getSimpleName());
        try { new BigDecimal("1,234.56"); } catch (NumberFormatException e) { System.out.println("   new BigDecimal(\"1,234.56\") -> NumberFormatException"); }

        System.out.println("5) JSON numbers are often read as double (JavaScript always does):");
        String[] wire = {"12345678901234567.89", "9007199254740993", "0.1"};
        for (String w : wire) System.out.println("   " + w + " -> as double -> " + new BigDecimal(Double.parseDouble(w)).toPlainString() + " | sent as string \"" + w + "\" -> " + new BigDecimal(w));
    }
}
```

Real output (JDK 21):

```text
1) int cents max = 21474836.47 ; +1 paisa wraps to -21474836.48
   Math.addExact(int max, 1) -> ArithmeticException: integer overflow
   long cents max = 92233720368547758.07
   4e9 * 3e9 as long = -6446744073709551616 (wrapped, no error)
   Math.multiplyExact -> ArithmeticException: long overflow
   Math.abs(Long.MIN_VALUE) = -9223372036854775808 (still negative)
2) minor units per currency (Currency.getDefaultFractionDigits):
   INR 2  Indian Rupee
   USD 2  US Dollar
   EUR 2  Euro
   JPY 0  Japanese Yen
   KRW 0  South Korean Won
   BHD 3  Bahraini Dinar
   KWD 3  Kuwaiti Dinar
   CLF 4  Chilean Unit of Account (UF)
   XAU -1  Gold
   the same 123456 minor units: INR 1234.56 | JPY 123456 | BHD 123.456
3) formatting 1234567.891 as currency:
   en-US  $1,234,567.89          non-ASCII: none
   de-DE  1.234.567,89 €         non-ASCII: U+00A0 U+20AC
   fr-FR  1 234 567,89 €         non-ASCII: U+202F U+202F U+00A0 U+20AC
   en-IN  ₹1,234,567.89          non-ASCII: U+20B9
   hi-IN  ₹1,234,567.89          non-ASCII: U+20B9
   ja-JP  ￥1,234,568             non-ASCII: U+FFE5
   de-CH  CHF 1’234’567.89       non-ASCII: U+00A0 U+2019 U+2019
   en-IN format but currency JPY: JP¥1,234,567.89 (setCurrency does not change the fraction digits; getCurrencyInstance(Locale.JAPAN) gave 0)
   en-IN pattern #,##0.### grouping size 3 -> 12,34,567.89 (lakh) is NOT produced by DecimalFormat
   new DecimalFormat("#,##,##0.00").format(1234567.891) = 1,234,567.89 (only the last group size is used)
4) parsing "1.234,56":
   de-DE parse -> 1234.56 | en-US parse -> 1.234 (stops at the comma, no error)
   en-US ParsePosition index after parse = 5 of 8 -> use this to reject partial parses
   setParseBigDecimal(true): 0.1 -> BigDecimal 0.1 ; default gives Double
   new BigDecimal("1,234.56") -> NumberFormatException
5) JSON numbers are often read as double (JavaScript always does):
   12345678901234567.89 -> as double -> 12345678901234568 | sent as string "12345678901234567.89" -> 12345678901234567.89
   9007199254740993 -> as double -> 9007199254740992 | sent as string "9007199254740993" -> 9007199254740993
   0.1 -> as double -> 0.1000000000000000055511151231257827021181583404541015625 | sent as string "0.1" -> 0.1
```

**What the run shows:**
- **1:** an `int` of paise tops out at ₹21,474,836.47; one more paisa wraps to **−₹21,474,836.48** with no error. `long` paise go up to about ₹92 quadrillion, but a multiply (4e9 × 3e9) still wrapped silently. `Math.addExact`/`multiplyExact` throw instead. `Math.abs(Long.MIN_VALUE)` is still negative.
- **2:** minor units differ: INR/USD/EUR 2, JPY/KRW 0, BHD/KWD 3, CLF 4, and XAU (gold) says −1 (not a normal currency). The same `123456` minor units means 1234.56 rupees, 123456 yen or 123.456 dinars. **Always store the currency next to the amount.**
- **3:** the same amount in seven locales: `$1,234,567.89`, `1.234.567,89 €`, `1 234 567,89 €`, `￥1,234,568` (0 decimals, and rounded). The spaces are **not** ASCII spaces: German uses U+00A0 (no-break space), French uses U+202F (narrow no-break space), Swiss uses U+2019 (’) as the grouping mark. Tests that compare against a typed `"1 234,56 €"` fail because of these invisible differences.
- **3, an honest finding:** `en-IN` and `hi-IN` printed `₹1,234,567.89`, **not** the Indian `₹12,34,567.89`. The en-IN pattern in this JDK is `#,##0.###` with grouping size 3, and even `new DecimalFormat("#,##,##0.00")` printed `1,234,567.89`, because `DecimalFormat` uses only one group size. For lakh/crore grouping, write a small formatter (it's one of the practice problems) or use a library such as ICU4J (**as I know it, not run**).
- **3:** `setCurrency(JPY)` on an en-IN currency format kept 2 decimals (`JP¥1,234,567.89`); it changes the symbol, not the digits. Use `setMaximumFractionDigits(currency.getDefaultFractionDigits())` too.
- **4:** parsing `"1.234,56"`: de-DE gives 1234.56; en-US quietly gives **1.234** and stops at the comma. `ParsePosition` showed it stopped at index 5 of 8, so check that the whole string was used. `parse` returns `Double` unless `setParseBigDecimal(true)`. `new BigDecimal("1,234.56")` throws; it accepts only plain digits, a point, a sign and an exponent.
- **5:** `12345678901234567.89` read as a double becomes `12345678901234568`; `9007199254740993` becomes `…992`. JavaScript reads every JSON number as a double. Send money as a **string** (`"amount": "1234.56"`) or as integer minor units with a currency (`"amount_minor": 123456, "currency": "INR"`).

## 7. A small `Money` type and an EMI schedule
> **In one line:** wrap amount + currency in one value type that refuses bad input, and when a schedule rounds every period, fix the last payment so the balance ends at exactly zero.
>
> **Picture:** coins that come in a labelled bag (INR, USD) so nobody adds rupees to dollars; and a loan whose last instalment is a few paise different so the account closes at 0.00.

```java
import java.math.*; import java.util.*;

// A tiny Money value type, and a loan EMI schedule where rounding forces a last-payment fix.
public class MoneyType {
    record Money(long minor, Currency cur) {
        static Money of(String amount, String code) {
            Currency c = Currency.getInstance(code);
            BigDecimal v = new BigDecimal(amount).setScale(c.getDefaultFractionDigits()); // throws if more digits than the currency has
            return new Money(v.unscaledValue().longValueExact(), c);
        }
        Money plus(Money o) { if (!cur.equals(o.cur)) throw new IllegalArgumentException("currency mismatch " + cur + " vs " + o.cur); return new Money(Math.addExact(minor, o.minor), cur); }
        public String toString() { return cur.getCurrencyCode() + " " + BigDecimal.valueOf(minor, cur.getDefaultFractionDigits()).toPlainString(); }
    }

    public static void main(String[] a) {
        Money x = Money.of("10.50", "INR"), y = Money.of("10.5", "INR");
        System.out.println("1) Money.of(\"10.50\") equals Money.of(\"10.5\")? " + x.equals(y) + " (minor units 1050 both; compare BigDecimal 10.50 vs 10.5 equals: " + new BigDecimal("10.50").equals(new BigDecimal("10.5")) + ")");
        System.out.println("   " + x + " + " + y + " = " + x.plus(y) + " ; JPY 500 = " + Money.of("500", "JPY") + " ; BHD 1.250 = " + Money.of("1.250", "BHD"));
        try { x.plus(Money.of("1", "USD")); } catch (IllegalArgumentException e) { System.out.println("   INR + USD -> " + e.getMessage()); }
        try { Money.of("10.555", "INR"); } catch (ArithmeticException e) { System.out.println("   Money.of(\"10.555\", INR) -> ArithmeticException: " + e.getMessage() + " (refuse, don't guess)"); }
        try { Money.of("1.5", "JPY"); } catch (ArithmeticException e) { System.out.println("   Money.of(\"1.5\", JPY) -> ArithmeticException: " + e.getMessage()); }

        // EMI = P r (1+r)^n / ((1+r)^n - 1), r = annual/12. Loan 5,00,000 at 9% for 12 months.
        BigDecimal P = new BigDecimal("500000.00"), r = new BigDecimal("0.09").divide(BigDecimal.valueOf(12), MathContext.DECIMAL128); int n = 12;
        BigDecimal pw = BigDecimal.ONE.add(r).pow(n, MathContext.DECIMAL128);
        BigDecimal emiExact = P.multiply(r).multiply(pw).divide(pw.subtract(BigDecimal.ONE), MathContext.DECIMAL128);
        BigDecimal emi = emiExact.setScale(2, RoundingMode.HALF_UP);
        System.out.println("2) loan 500000.00 at 9%/yr, 12 months: EMI exact " + emiExact.round(new MathContext(12)) + " -> charged " + emi);
        BigDecimal bal = P, totalInt = BigDecimal.ZERO;
        System.out.println("   month  interest   principal   balance");
        for (int m = 1; m <= n; m++) {
            BigDecimal interest = bal.multiply(r).setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal pay = (m == n) ? bal.add(interest) : emi;   // last month: pay whatever closes the loan
            BigDecimal princ = pay.subtract(interest); bal = bal.subtract(princ); totalInt = totalInt.add(interest);
            if (m <= 2 || m >= n - 1) System.out.println(String.format("   %5d %9s %11s %9s%s", m, interest, princ, bal, m == n ? "   (last payment " + pay + ")" : ""));
            else if (m == 3) System.out.println("   ...");
        }
        BigDecimal bal2 = P; for (int m = 1; m <= n; m++) bal2 = bal2.subtract(emi.subtract(bal2.multiply(r).setScale(2, RoundingMode.HALF_EVEN)));
        System.out.println("   total interest " + totalInt + " ; without the last-payment fix, balance after 12 EMIs = " + bal2);
        BigDecimal bal3 = P; for (int m = 1; m <= n; m++) bal3 = bal3.subtract(emi.subtract(bal3.multiply(r)));
        System.out.println("   never rounding interest (balance carries fractions) leaves " + bal3.setScale(6, RoundingMode.HALF_EVEN) + " -> still not 0, because the EMI itself was rounded");
    }
}
```

Real output (JDK 21):

```text
1) Money.of("10.50") equals Money.of("10.5")? true (minor units 1050 both; compare BigDecimal 10.50 vs 10.5 equals: false)
   INR 10.50 + INR 10.50 = INR 21.00 ; JPY 500 = JPY 500 ; BHD 1.250 = BHD 1.250
   INR + USD -> currency mismatch INR vs USD
   Money.of("10.555", INR) -> ArithmeticException: Rounding necessary (refuse, don't guess)
   Money.of("1.5", JPY) -> ArithmeticException: Rounding necessary
2) loan 500000.00 at 9%/yr, 12 months: EMI exact 43725.7383850 -> charged 43725.74
   month  interest   principal   balance
       1   3750.00    39975.74 460024.26
       2   3450.18    40275.56 419748.70
   ...
      11    648.58    43077.16  43400.21
      12    325.50    43400.21      0.00   (last payment 43725.71)
   total interest 24708.85 ; without the last-payment fix, balance after 12 EMIs = -0.03
   never rounding interest (balance carries fractions) leaves -0.020200 -> still not 0, because the EMI itself was rounded
```

**What the run shows:**
- **1:** the record stores `long` minor units + `Currency`, so `10.50` and `10.5` are **equal** (both 1050), unlike `BigDecimal.equals`. `plus` refuses INR + USD and uses `addExact`. `Money.of("10.555", "INR")` and `Money.of("1.5", "JPY")` **throw** instead of guessing a rounding, because `setScale(digits)` without a mode is used as a guard.
- **2:** a ₹5,00,000 loan at 9% a year for 12 months: exact EMI 43725.7383850…, charged 43725.74. Each month's interest is rounded to paise (HALF_EVEN). Paying 43725.74 all 12 times would end at **−0.03** (overpaid), so the last payment is whatever closes the loan: **43725.71**, balance 0.00. Total interest 24708.85.
- **2:** even never rounding interest left −0.0202, because the EMI itself was rounded. Every real schedule needs a rule for the last payment. Python's `decimal` gave the same EMI, total interest and last payment.

**Dry run, month 1:** interest = 500000.00 × 0.0075 = 3750.00. Principal = 43725.74 − 3750.00 = 39975.74. Balance = 500000.00 − 39975.74 = 460024.26 (matches the table).

## 8. Databases, JSON libraries, Spring and production (as I know them, not run)
> **In one line:** keep money exact at every hop: column type, JSON, API and logs.
>
> **Picture:** the coin bag must stay sealed from the shop to the bank.

- **SQL:** use `NUMERIC(19,4)`/`DECIMAL(19,4)` (or `BIGINT` minor units) plus a `CHAR(3)` currency column. Never `FLOAT`/`REAL`/`DOUBLE PRECISION`. PostgreSQL's `money` type depends on the locale setting; most teams avoid it. JDBC maps `NUMERIC` to `BigDecimal` (`getBigDecimal`).
- **JPA:** `@Column(precision = 19, scale = 4) BigDecimal amount`. The entity's `equals` should not use `BigDecimal.equals` on amounts read back with a different scale.
- **Jackson:** `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS` reads decimals as `BigDecimal`; `JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN` avoids `1E+2`; `@JsonFormat(shape = STRING)` sends a string.
- **JavaScript clients:** use strings or minor units; a JS `Number` is a double.
- **Libraries:** JSR 354 (Moneta, `javax.money`) gives `MonetaryAmount`, currency-aware rounding and formatting; Joda-Money is a smaller option.
- **Ledgers:** store every movement as an entry, with the amounts summing to zero (double entry); never update a balance in place without an entry. Reconcile totals daily.
- **Exchange rates:** store the rate used with the transaction, with enough decimals (often 6–10), and round only the final converted amount.

## 9. Java built-ins used today, explained
> **In one line:** every API used in the programs.
>
> **Picture:** the shopkeeper's tools.

| Built-in | What it does here |
|---|---|
| `new BigDecimal("1.10")` | exact decimal from a string; the safe constructor |
| `new BigDecimal(double)` | shows the double's exact binary value (never use it for money input) |
| `BigDecimal.valueOf(double)` | goes through `Double.toString`; `valueOf(0.1)` is 0.1 |
| `BigDecimal.valueOf(long unscaled, int scale)` | builds 123.45 from 12345 paise |
| `add`, `subtract`, `multiply` | exact; scale = max (add) or sum (multiply) of the scales |
| `divide(x, scale, mode)` / `divide(x, MathContext)` | division with a rounding rule; plain `divide` throws if the result never ends |
| `setScale(n, mode)` / `setScale(n)` | round to n decimals / guard that throws if digits would be lost |
| `round(MathContext)` | round to a number of significant digits (precision), not decimals |
| `compareTo` / `equals` | value comparison / value **and** scale |
| `stripTrailingZeros`, `toPlainString` | drop trailing zeros / print without exponent |
| `unscaledValue`, `scale`, `movePointRight`, `longValueExact` | to and from minor units; `Exact` throws on leftovers |
| `RoundingMode.*`, `MathContext.DECIMAL64/DECIMAL128` | rounding rules; 16 / 34 significant digits |
| `Math.addExact`, `multiplyExact`, `floorDiv`, `floorMod` | overflow-checked math; floor division for allocation |
| `Math.round`, `Math.rint` | ties up vs ties to even, on doubles |
| `Currency.getInstance(code).getDefaultFractionDigits()` | minor-unit digits per ISO 4217 currency |
| `NumberFormat.getCurrencyInstance(locale)`, `getNumberInstance` | locale formatting and parsing |
| `DecimalFormat.toPattern`, `setParseBigDecimal`, `ParsePosition` | inspect pattern, parse to `BigDecimal`, detect partial parses |
| `record Money(long minor, Currency cur)` | a value type with `equals`/`hashCode` for free |

## 10. Common mistakes
> **In one line:** the bugs that make the accounts not add up.
>
> **Picture:** the shopkeeper's worst day.

1. **`double` or `float` for money,** including in DTOs, JSON and DB columns.
2. **`new BigDecimal(0.1)`** instead of `new BigDecimal("0.1")`.
3. **`BigDecimal.equals` for amounts** (2.0 ≠ 2.00), or `BigDecimal` keys in a `HashMap`.
4. **`divide` with no rounding** (throws on 1/3 in production, only for some inputs).
5. **Rounding each share of a split** (invents or loses paise) instead of allocating.
6. **Rounding in different places** in the invoice and the payment service (per line vs on total).
7. **HALF_UP everywhere by habit,** where a ledger needs HALF_EVEN, or the reverse where a regulation says HALF_UP.
8. **`int` paise** (overflows at ₹2.1 crore) and unchecked `long` multiplication.
9. **Amount without currency,** or assuming 2 decimals for every currency (JPY 0, BHD 3).
10. **Lenient parsing:** en-US reads `"1.234,56"` as 1.234 without an error.
11. **Sending money as a JSON number** to a JavaScript client.
12. **`longValue()` instead of `longValueExact()`** when converting to minor units.
13. **Comparing formatted strings in tests** without noticing no-break spaces.
14. **No last-payment rule** in a schedule, leaving −0.03 balances.

## 11. Every-corner checklist
> **In one line:** tick these before shipping anything that touches money.
>
> **Picture:** the end-of-day cash count.

- [ ] Amounts are `long` minor units or `BigDecimal`, never `double`/`float`, end to end.
- [ ] Every amount travels with its currency; minor-unit digits come from the currency.
- [ ] `BigDecimal` built from strings; compared with `compareTo`; no `BigDecimal` hash keys without normalising scale.
- [ ] Every `divide` has a scale + mode or a `MathContext`.
- [ ] Rounding mode and rounding step (line, invoice, period) written down and shared by all services.
- [ ] Splits use allocation (largest remainder or a stated rule) and are tested to sum exactly.
- [ ] Overflow-checked arithmetic (`addExact`/`multiplyExact`) or `BigDecimal` for totals.
- [ ] Parsing is strict (whole string consumed, expected locale, `BigDecimal` result); input with too many decimals is rejected.
- [ ] Formatting uses the user's locale; Indian grouping handled if you show lakh/crore.
- [ ] JSON uses strings or minor units; Jackson configured for `BigDecimal`.
- [ ] DB columns `NUMERIC(p,s)` or `BIGINT` + currency.
- [ ] Schedules (EMI, instalments) have a last-payment fix; totals reconcile.

## 12. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Why not `double` for money?** It stores binary fractions; 0.1 isn't exact, so 1.10 × 3 ≠ 3.30 and 1.005 rounds to 1.00. Sums of normal sizes often round back correctly (my million-price test did), but comparisons, multiplication, .5 cases and huge amounts break.
2. **`long` paise or `BigDecimal`?** `long` is fast and simple for adding and storing; `BigDecimal` is needed for rates, interest, tax and division. Many systems store `long`/`NUMERIC` and compute with `BigDecimal`.
3. **`equals` vs `compareTo` on `BigDecimal`?** `equals` checks value and scale (2.0 ≠ 2.00); `compareTo` checks value only.
4. **Why does `divide` throw?** The exact result never ends (1/3); give a scale and a rounding mode.
5. **What is banker's rounding?** HALF_EVEN: ties go to the even digit; over many amounts the ties cancel out (+4 vs +504 drift per million in §5).
6. **How do you split ₹100 among 3?** In paise: 3333 each, the leftover paisa to one of them (largest remainder); the parts always sum to 10000.
7. **Tax per line or on the total?** They differ (8,132 of 10,000 invoices in §5). It's a legal/business rule; pick one and use it everywhere.
8. **How many decimals for a currency?** Ask the currency: `Currency.getDefaultFractionDigits()`: INR 2, JPY 0, BHD 3.
9. **How do you send money in JSON?** As a string, or as integer minor units, always with a currency code.
10. **`setScale(2)` without a mode?** Throws if it would lose digits; useful as a validation guard.
11. **What happens on `int` overflow?** It wraps silently to negative; use `Math.addExact` or `long`/`BigDecimal`.
12. **Why does a loan schedule need a special last payment?** Each payment and each interest amount is rounded; the leftover paise (−0.03 in §7) go into the last payment.

## 13. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the auditor's questions.

1. **A refund job pays customers ₹0.01 more than they paid, now and then.** Amounts pass through `double` (or `Math.round(x * 100) / 100.0`). Move to `BigDecimal` from strings or `long` paise end to end; add a test with 1.005-style values.
2. **A group-booking split shows ₹100.03 collected for a ₹100 bill.** Each share was rounded separately. Use allocation; assert `sum(parts) == total` in code.
3. **The invoice PDF and the payment gateway disagree by a few paise.** One rounds tax per line, the other on the total. Agree on one rule, put it in a shared library, and reconcile past invoices.
4. **A dashboard shows ₹-21,474,836.48 revenue.** An `int` of paise overflowed. Use `long` + `addExact` (or `BigDecimal`) for totals; add an overflow test.
5. **Japanese customers are charged 100× too much.** The code assumed 2 decimals and multiplied yen by 100. Read minor units from `Currency`; store currency with every amount.
6. **A German partner's CSV `1.234,56` is imported as 1.23.** Parsed with the en-US default locale, leniently. Parse with the file's locale, check `ParsePosition`, reject leftovers.
7. **The web app shows ₹12345678901234568 for a large settlement.** The JSON number was read as a JS double. Send a string.
8. **Monthly interest totals drift upward over a year across millions of accounts.** HALF_UP ties bias up; use HALF_EVEN if the rules allow, and reconcile.

## 14. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the note taped inside the cash drawer.

**Practice:** [Day 42 practice problems](day-42-practice-problems.md): 12 problems that implement money logic by hand on strings and `long`s (all seven rounding modes on decimal strings, largest-remainder allocation, a strict money parser, Indian lakh/crore grouping, tax per line vs on the total, an EMI schedule with a last-payment fix, overflow-checked sums, decimal comparison ignoring scale, currency conversion with a stated rounding point, and more), each checked against an independent Python reference built on the `decimal` module.

**Quick revision:**
- Money = `long` minor units or `BigDecimal` from strings. Never `double`/`float`.
- `compareTo`, not `equals`. Every `divide` gets a scale + mode.
- Rounding mode and step are business rules; HALF_EVEN avoids drift; write it down.
- Split by allocation; parts must sum to the total.
- Amount + currency always; digits from `Currency`.
- `Math.*Exact` for `long` math; `longValueExact` for conversions.
- Parse strictly with the right locale; format per locale; Java's `DecimalFormat` doesn't do lakh grouping.
- JSON: strings or minor units. DB: `NUMERIC` or `BIGINT` + currency.
- Schedules need a last-payment fix.
