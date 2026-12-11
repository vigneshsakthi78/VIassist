# Backend Day 108: How `Double.toString` and `Double.parseDouble` Work Inside (JDK 21 prints the **shortest decimal that reads back as the same double**, chosen from the double's **rounding interval** with a twist for one-digit answers, then formats it as plain text or `E` notation by the exponent; parsing finds the double **nearest the exact decimal**, ties to even, however many digits the text has)

**Goal:**
- Know exactly what `Double.toString` promises since JDK 19, from the JDK 21 specification: the set R of decimals that round to the double, the shortest length p, the rule that a one-digit answer may be replaced by a closer two-digit one, "closest, then even", and the plain/`E` thresholds.
- Understand the **rounding interval**: half an ulp each side, **closed** when the significand is even (round half to even), **half as wide below** at a power of two, and **huge relative to the value** for subnormals.
- See why the obvious method ("round to 1, 2, 3, … digits until it reads back") is subtly wrong: it is longer than necessary at powers of two and picks `5.0E-324` instead of `4.9E-324`.
- Know what `parseDouble` guarantees: the double nearest the exact value of the text (with hundreds of digits if need be), ties to even, `Infinity` from `MAX_VALUE + ulp/2` up, zero at or below `MIN_VALUE / 2`, and a sign kept on zero.
- Know the costs: about 97.8–113.5 ns for `Double.toString` and 159–174 ns for parsing short text on this box, against microseconds for `String.format` and `BigDecimal`.
- Ready for: "Why does `0.1 + 0.2` print `0.30000000000000004`?", "Why does `0.1` print as `0.1` if it isn't 0.1?", "Is `Double.toString` → `parseDouble` always lossless?", "When does Java switch to `E` notation?", "How many digits does a double need?", "Why is `String.format` slow?".

**Run:** `javac DoubleLab.java && java DoubleLab` on JDK 21 (about 15 s: the selection traced for 8 doubles, the formatting thresholds, the spec port against `Double.toString` on 94,769 doubles, the naive method for contrast, the parser against `parseDouble` on 4,000 hard strings, and 9 planted bugs). The timed part uses the lab's classes: `javac DoubleLab.java DoubleTimed.java && java DoubleTimed` (about 2 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** the JDK 21 javadoc of `Double.toString(double)` and `Double.valueOf(String)`, read on docs.oracle.com on 8 Dec 2026; section 1 follows its wording. I did **not** port the JDK's code: that the JDK implements the rules with Raffaello Giulietti's Schubfach algorithm (since JDK 19, fixing the long-standing bug JDK-4511638) and parses in `jdk.internal.math.FloatingDecimal` is as I know it. My port is a slow, exact implementation of the specification with `BigDecimal`, meant to be obviously right rather than fast.
- `DoubleLab` printed the same output on 6 runs (md5 `881c0c63`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **The spec port against `Double.toString`** on 34,769 hand-picked doubles (every power of two from 2^−1074 to 2^1023 with both neighbours; the doubles nearest 15 short decimals per power of ten from 10^−324 to 10^308 with both neighbours; the 50 smallest subnormals; 21 fixed values) and 60,000 random bit patterns (seed 1081): every string must be equal, and every JDK string must parse back to the same double.
  - **The parser against `Double.parseDouble`** on 4,000 strings (seed 1082): 13 fixed ones, random decimals of 1 to 25 digits with exponents from −340 to 309, **exact midpoints** between neighbouring doubles (written out in full, up to hundreds of digits), and midpoints moved by a tiny amount up or down.
  - **9 planted bugs** must each make the port or the parser differ from the JDK somewhere.
- **Checked by a separate program:** `xcheck.py` implements the specification again in Python with exact fractions, formulated differently (every multiple of 10^(k−n+1) inside the interval, instead of the two neighbours of the value), and compares it with the JDK's strings for 54,769 doubles; it parses the 4,000 strings with Python's own `float()` (a correctly rounded parser written independently of Java's) and compares the bits; and it counts where Python's `repr` picks different digits from Java (section 3).
- `DoubleTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - **My parser lost the sign of `-0.0`:** I took the sign from `BigDecimal.signum()`, which is 0 for `-0.0`, so the correct parser differed from the JDK on 1 string of 4,000. The sign now comes from the text.
  - The naive method's examples first repeated the same two values; the lab now shows two different examples of each kind and counts how many of the differences are at exact powers of two and how many have p = 1.

**What you'll be able to do after this:**
- Explain precisely why doubles print the way they do, and predict the output for tricky values (`0.1 + 0.2`, `1e23`, `Double.MIN_VALUE`, 9,999,999 vs 10,000,000).
- Write a correct (slow) shortest-decimal printer and a correctly rounded parser with `BigDecimal`, and know which shortcuts break them.
- Choose between `Double.toString`, `String.format`, `BigDecimal` and a fixed number of decimals for logs, JSON, money and user display.

---

## 1. Simple explanation
A `double` is a binary fraction m × 2^e. Most decimals you type (0.1, 0.3) aren't exactly representable, so the double is the **nearest** binary fraction. Printing it in full would show dozens of digits (`0.1000000000000000055511151231257827021181583404541015625`). Instead, `Double.toString` prints the **shortest decimal that would be read back as the same double**: every number in the double's rounding interval reads back as that double, so any decimal inside it is a faithful name for it, and the shortest one is the friendliest.

**The steps (JDK 21 specification), for a positive finite v:**
1. **R** = all decimals that round to v under round-to-nearest. They fill the **rounding interval**: from halfway to the double below to halfway to the double above. The interval is **closed** (its ends belong to v) when v's significand m is even, because a value exactly halfway rounds to the even neighbour; otherwise it's open. At a **power of two** the double below is twice as close, so the lower half is half as wide.
2. **p** = the smallest number of significant digits among the decimals in R.
3. **T** = the decimals in R with p digits, or, **when p = 1, those with 1 or 2 digits**.
4. Pick the decimal in T **closest to v**; if two are equally close, the one with the even significand.
5. **Format** with e = the exponent of its first digit: `0.00ddd` for −3 ≤ e < 0, plain `ddd.d` for 0 ≤ e < 7, otherwise `d.dddE±e` (`1.0E7`, `1.0E-4`).

**Why the length-2 rule?** For `Double.MIN_VALUE` (4.94 × 10^−324, the smallest subnormal) the interval is enormous relative to the value (2.47 to 7.41 × 10^−324), so the shortest decimal is a single digit, and both 4 and 5 qualify; plain "shortest, then closest" gives `5.0E-324`. Allowing two digits gives `4.9E-324`, which is much closer to the true value and still reads back.

**Parsing** goes the other way: take the exact value of the text (all its digits, however many), and return the double nearest it; exactly halfway goes to the neighbour with the even significand. Text too large becomes `Infinity`, too small becomes 0 (with its sign).

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Significand, exponent** | A double is m × 2^e with a 53-bit m for normal numbers (the leading 1 implicit in the bits) |
| **ulp** | The gap between a double and the next one up; `Math.ulp(v)` |
| **Subnormal** | A tiny double (below 2^−1022) with no implicit leading 1, so fewer significant bits; the smallest is 2^−1074 |
| **Rounding interval** | All real numbers that round to this double: half an ulp either side (half of that below a power of two) |
| **Round half to even** | A value exactly halfway between two doubles goes to the one whose significand is even |
| **Decimal s × 10^i, length n** | s not a multiple of 10; n = the number of digits of s (`0.30000000000000004` has n = 17) |
| **Shortest round-trip** | The shortest decimal that parses back to the same double; at most 17 significant digits for a double |
| **Correctly rounded parsing** | The result is the double nearest the exact decimal value of the text, as if computed with infinite precision |
| **Midpoint** | The number exactly halfway between two neighbouring doubles; parsing it is the hardest case |

## 3. The program: the specification rebuilt and checked against the JDK
> **In one line:** an exact `BigDecimal` implementation of the specification agrees with `Double.toString` on all 94,769 doubles tried, an exact parser agrees with `parseDouble` on 4,000 hard strings, and every planted bug breaks one of them.
>
> **Picture:** a ruler with the double marked on it, a bracket showing the stretch of the ruler that rounds to it, and a search for the shortest decimal tick mark inside the bracket.

```java
import java.math.*;
import java.util.*;

// Day 108: Double.toString and Double.parseDouble rebuilt from the JDK 21 specification with exact BigDecimal arithmetic,
// and checked against the JDK on random and hand-picked doubles and strings.
public class DoubleLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final BigDecimal TWO = BigDecimal.valueOf(2);
    static final Map<Integer, BigDecimal> POW2 = new HashMap<>();
    static BigDecimal pow2(int k) {                  // 2^k exactly, also for negative k (a terminating decimal)
        return POW2.computeIfAbsent(k, x -> x >= 0 ? new BigDecimal(BigInteger.ONE.shiftLeft(x)) : BigDecimal.ONE.divide(new BigDecimal(BigInteger.ONE.shiftLeft(-x))));
    }

    // ---------- toString by the specification ----------
    record Pick(BigDecimal decimal, int p, BigDecimal lo, BigDecimal hi, boolean closed) {}
    static Pick select(double v) {                    // v finite and > 0
        long bits = Double.doubleToRawLongBits(v); int be = (int) (bits >>> 52) & 0x7ff; long frac = bits & ((1L << 52) - 1);
        long m; int e2;
        if (be == 0 && !bug("SUBNORMAL_AS_NORMAL")) { m = frac; e2 = -1074; } else { m = frac | (1L << 52); e2 = Math.max(be, 0) - 1075; if (be == 0) e2 = -1075; }
        BigDecimal x = new BigDecimal(BigInteger.valueOf(m)).multiply(pow2(e2));
        boolean powerBoundary = frac == 0 && be > 1 && !bug("SYMMETRIC_AT_POWER_OF_TWO");   // the double below is closer: half the gap
        BigDecimal hi = x.add(pow2(e2 - 1)), lo = x.subtract(powerBoundary ? pow2(e2 - 2) : pow2(e2 - 1));
        boolean closed = (m & 1) == 0 && !bug("INTERVAL_ALWAYS_OPEN");                     // round half to even: an even significand owns its midpoints
        int k = x.precision() - x.scale() - 1;                                              // x = d.ddd... x 10^k
        int p = 0; List<BigDecimal> found = null;
        for (int n = 1; n <= 17 && found == null; n++) {
            List<BigDecimal> c = candidates(x, k, n, lo, hi, closed);
            if (!c.isEmpty()) { p = n; found = c; }
        }
        if (p == 1 && !bug("NO_LENGTH_TWO_RULE")) found = candidates(x, k, 2, lo, hi, closed);   // T = decimals of length 1 or 2
        BigDecimal best = null;
        for (BigDecimal c : found) {
            if (best == null) { best = c; continue; }
            int cmp = c.subtract(x).abs().compareTo(best.subtract(x).abs());
            if (cmp < 0 || (cmp == 0 && c.stripTrailingZeros().unscaledValue().testBit(0) == false)) best = c;
        }
        return new Pick(best.stripTrailingZeros(), p, lo, hi, closed);
    }
    static List<BigDecimal> candidates(BigDecimal x, int k, int n, BigDecimal lo, BigDecimal hi, boolean closed) {
        int scale = n - 1 - k; List<BigDecimal> out = new ArrayList<>();
        BigDecimal[] grid = bug("ROUNDED_ONLY") ? new BigDecimal[]{x.setScale(scale, RoundingMode.HALF_EVEN)}
                                                : new BigDecimal[]{x.setScale(scale, RoundingMode.FLOOR), x.setScale(scale, RoundingMode.CEILING)};
        for (BigDecimal c : grid) {
            if (c.signum() <= 0) continue;
            int a = c.compareTo(lo), b = c.compareTo(hi);
            if ((closed ? a >= 0 : a > 0) && (closed ? b <= 0 : b < 0) && !out.contains(c)) out.add(c);
        }
        return out;
    }
    static String format(BigDecimal d) {
        String s = d.unscaledValue().toString(); int n = s.length(), i = -d.scale(), e = n + i - 1;
        boolean plain = bug("PLAIN_FROM_E_MINUS_4") ? e >= -4 && e < 7 : bug("SCI_FROM_E6") ? e >= -3 && e < 6 : e >= -3 && e < 7;
        if (plain && e < 0) return "0." + "0".repeat(-(n + i)) + s;
        if (plain && i >= 0) return s + "0".repeat(i) + ".0";
        if (plain) return s.substring(0, n + i) + "." + s.substring(n + i);
        return s.charAt(0) + "." + (n == 1 ? "0" : s.substring(1)) + "E" + e;
    }
    static String toStringBySpec(double v) {
        if (Double.isNaN(v)) return "NaN";
        String sign = (Double.doubleToRawLongBits(v) < 0) ? "-" : ""; double m = Math.abs(v);
        if (Double.isInfinite(m)) return sign + "Infinity";
        if (m == 0) return sign + "0.0";
        return sign + format(select(m).decimal());
    }
    // the obvious approach: round to 1, 2, 3, ... significant digits until the text reads back as the same double
    static String naive(double v) {
        BigDecimal x = new BigDecimal(v);
        for (int n = 1; n <= 17; n++) { BigDecimal r = x.round(new MathContext(n, RoundingMode.HALF_EVEN)); if (Double.parseDouble(r.toString()) == v) return format(r.stripTrailingZeros()); }
        return "?";
    }

    // ---------- parseDouble by the specification: the double nearest the exact decimal, ties to even ----------
    static double parseBySpec(String s) {
        BigDecimal x = new BigDecimal(s.trim());
        if (bug("PARSE_FIRST_19_DIGITS") && x.precision() > 19) x = x.round(new MathContext(19, RoundingMode.DOWN));
        boolean neg = s.trim().startsWith("-"); x = x.abs();          // the sign comes from the text: "-0.0" has signum 0
        if (x.signum() == 0) return neg ? -0.0 : 0.0;
        BigDecimal max = new BigDecimal(Double.MAX_VALUE), maxUlp = new BigDecimal(Math.ulp(Double.MAX_VALUE));
        if (x.compareTo(max.add(maxUlp.divide(TWO))) >= 0) return neg ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        long lo = 0, hi = 0x7fefffffffffffffL;           // the largest double <= x, by binary search over the bit patterns
        while (lo < hi) { long mid = (lo + hi + 1) >>> 1; if (new BigDecimal(Double.longBitsToDouble(mid)).compareTo(x) <= 0) lo = mid; else hi = mid - 1; }
        long below = lo; double d = Double.longBitsToDouble(below), up = Math.nextUp(d);
        BigDecimal mid = new BigDecimal(d).add(Double.isInfinite(up) ? max.add(maxUlp.divide(TWO)).multiply(TWO).subtract(new BigDecimal(d)) : new BigDecimal(up)).divide(TWO);
        int c = x.compareTo(mid); long r;
        if (c < 0) r = below; else if (c > 0) r = below + 1;
        else r = bug("PARSE_TIES_AWAY") ? below + 1 : ((below & 1) == 0 ? below : below + 1);
        double res = Double.longBitsToDouble(r);
        return neg ? -res : res;
    }

    // ---------- test sets ----------
    static List<Double> edges() {
        List<Double> out = new ArrayList<>();
        double[] fixed = {Double.MIN_VALUE, 2 * Double.MIN_VALUE, Double.MIN_NORMAL, Math.nextDown(Double.MIN_NORMAL), Double.MAX_VALUE, 1e23, 2e23, 9e22, 0.1, 0.2, 0.3, 0.1 + 0.2, 1.0, 100.0, 1e7, 9999999.0, 1e-3, 9.99e-4, 5e-324, 1e-323, 2.0 / 3};
        for (double f : fixed) out.add(f);
        for (int k = -1074; k <= 1023; k++) { double p = Math.scalb(1.0, k); out.add(p); out.add(Math.nextUp(p)); out.add(Math.nextDown(p)); }  // powers of two and their neighbours
        for (int i = -324; i <= 308; i++) for (int s = 1; s <= 99; s += 7) {                                    // doubles at and around short decimals
            double d = Double.parseDouble(s + "e" + i); if (d == 0 || Double.isInfinite(d)) continue;
            out.add(d); out.add(Math.nextUp(d)); out.add(Math.nextDown(d));
        }
        for (long b = 1; b <= 50; b++) out.add(Double.longBitsToDouble(b));                                       // the smallest subnormals
        return out;
    }
    static List<Double> randoms(long seed, int n) {
        Random r = new Random(seed); List<Double> out = new ArrayList<>();
        while (out.size() < n) { double d = Double.longBitsToDouble(r.nextLong() & 0x7fffffffffffffffL); if (!Double.isNaN(d) && !Double.isInfinite(d) && d != 0) out.add(r.nextBoolean() ? d : -d); }
        return out;
    }
    static List<String> hardStrings(long seed, int n) {
        Random r = new Random(seed); List<String> out = new ArrayList<>(List.of("2.2250738585072012e-308", "2.2250738585072011e-308", "1e23", "8.98846567431158e307", "1.7976931348623157e308", "1.7976931348623158e308", "1.7976931348623159e308", "4.9e-324", "2.4703282292062327e-324", "2.4703282292062328e-324", "0.1", "-0.0", "123456789012345678901234567890"));
        while (out.size() < n) {
            int kind = r.nextInt(3);
            if (kind == 0) {                                                                                   // random digits, random exponent
                StringBuilder sb = new StringBuilder(); int len = 1 + r.nextInt(25);
                for (int i = 0; i < len; i++) sb.append((char) ('0' + (i == 0 ? 1 + r.nextInt(9) : r.nextInt(10))));
                out.add(sb + "e" + (r.nextInt(650) - 340));
            } else {                                                                                            // the exact midpoint between two doubles, and just off it
                double d = Double.longBitsToDouble(r.nextLong() & 0x7fefffffffffffffL); if (d == 0 || Double.isNaN(d)) continue;
                BigDecimal mid = new BigDecimal(d).add(new BigDecimal(Math.nextUp(d))).divide(TWO);
                if (kind == 1) out.add(mid.toString());
                else { BigDecimal eps = BigDecimal.ONE.movePointLeft(mid.scale() + 3); out.add((r.nextBoolean() ? mid.add(eps) : mid.subtract(eps)).toString()); }
            }
        }
        return out;
    }

    static int[] checkToString(List<Double> vs, StringBuilder firstBad) {
        int bad = 0, notRoundTrip = 0;
        for (double v : vs) {
            String mine = toStringBySpec(v), jdk = Double.toString(v);
            if (!mine.equals(jdk)) { bad++; if (firstBad.length() == 0) firstBad.append(String.format("%s gave %s, JDK %s", Double.toHexString(v), mine, jdk)); }
            if (Double.parseDouble(jdk) != v) notRoundTrip++;
        }
        return new int[]{bad, notRoundTrip};
    }
    static int checkParse(List<String> ss, StringBuilder firstBad) {
        int bad = 0;
        for (String s : ss) {
            double mine = parseBySpec(s), jdk = Double.parseDouble(s);
            if (Double.doubleToRawLongBits(mine) != Double.doubleToRawLongBits(jdk)) { bad++; if (firstBad.length() == 0) firstBad.append(String.format("%s gave %s, JDK %s", s.length() > 40 ? s.substring(0, 40) + "..." : s, mine, jdk)); }
        }
        return bad;
    }

    public static void main(String[] args) {
        List<Double> edge = edges(), rnd = randoms(1081, 60_000); List<String> hard = hardStrings(1082, 4_000);
        if (args.length > 0 && args[0].equals("dump")) {
            StringBuilder sb = new StringBuilder();
            for (List<Double> l : List.of(edge, rnd.subList(0, 20_000))) for (double v : l) sb.append("T ").append(Long.toHexString(Double.doubleToRawLongBits(v))).append(' ').append(Double.toString(v)).append('\n');
            for (String s : hard) sb.append("P ").append(s).append(' ').append(Long.toHexString(Double.doubleToRawLongBits(Double.parseDouble(s)))).append('\n');
            System.out.print(sb); return;
        }
        System.out.println("== 1. Inside the selection: the rounding interval, the shortest length p, and the pick ==");
        for (double v : new double[]{0.1, 0.3, 0.1 + 0.2, 1e23, 2e23, Double.MIN_VALUE, Math.scalb(1.0, -1022) , 2.0 / 3}) {
            Pick pk = select(v);
            System.out.printf("  %-24s p = %2d, interval %s, %s ... %s -> %s%n", Double.toString(v), pk.p(), pk.closed() ? "closed" : "open",
                pk.lo().round(new MathContext(20)).toString(), pk.hi().round(new MathContext(20)).toString(), format(pk.decimal()));
        }
        System.out.println("  exact value of 0.1: " + new BigDecimal(0.1));
        System.out.println("  exact value of the double nearest 1e23: " + new BigDecimal(1e23).toPlainString() + " (1e23 itself is the midpoint between it and the next double: " + new BigDecimal(1e23).add(new BigDecimal(Math.nextUp(1e23))).divide(TWO).toPlainString() + ")");

        System.out.println("\n== 2. Plain or E notation: decided by the exponent e of the first digit ==");
        StringJoiner sj = new StringJoiner(" | ");
        for (double v : new double[]{1e-4, 1e-3, 0.0123, 12.3, 12300.0, 9999999.0, 1e7, 1.23e-19, -0.0, Double.NaN, Double.NEGATIVE_INFINITY}) sj.add(Double.toString(v));
        System.out.println("  " + sj);

        System.out.println("\n== 3. The spec port against Double.toString ==");
        StringBuilder fb = new StringBuilder();
        int[] e = checkToString(edge, fb), r = checkToString(rnd, fb);
        System.out.printf("  %,d hand-picked doubles (powers of two and neighbours, doubles at and around short decimals, subnormals): %,d differ; %,d don't read back%n", edge.size(), e[0], e[1]);
        System.out.printf("  %,d random bit patterns: %,d differ; %,d don't read back%s%n", rnd.size(), r[0], r[1], fb.length() > 0 ? " (first: " + fb + ")" : "");
        int naiveDiff = 0, naiveLonger = 0, atPow2 = 0, lenOne = 0; List<String> exLonger = new ArrayList<>(), exSame = new ArrayList<>();
        List<Double> both = new ArrayList<>(edge); both.addAll(rnd);
        for (double v : both) {
            String a = naive(Math.abs(v)), b = Double.toString(Math.abs(v)); if (a.equals(b)) continue;
            naiveDiff++; String item = "JDK " + b + " vs naive " + a;
            if ((Double.doubleToRawLongBits(v) & ((1L << 52) - 1)) == 0) atPow2++;
            if (select(Math.abs(v)).p() == 1) lenOne++;
            if (a.length() > b.length()) { naiveLonger++; if (exLonger.size() < 2 && !exLonger.contains(item)) exLonger.add(item); }
            else if (exSame.size() < 2 && !exSame.contains(item)) exSame.add(item);
        }
        System.out.printf("  naive 'round to n digits until it reads back': differs on %,d of %,d%n", naiveDiff, both.size());
        System.out.printf("    %,d longer than the JDK's, e.g. %s%n", naiveLonger, String.join("; ", exLonger));
        System.out.printf("    %,d not longer, e.g. %s%n", naiveDiff - naiveLonger, String.join("; ", exSame));
        System.out.printf("    of the %,d: %,d are exact powers of two (significand bits all 0), %,d have p = 1 (the length-2 rule applies)%n", naiveDiff, atPow2, lenOne);

        System.out.println("\n== 4. parseDouble against the definition (nearest double to the exact decimal, ties to even) ==");
        StringBuilder pb = new StringBuilder(); int pbad = checkParse(hard, pb);
        System.out.printf("  %,d strings (13 fixed, random 1-25 digit decimals, exact midpoints between doubles, midpoints +/- a tiny amount): %,d differ%s%n", hard.size(), pbad, pb.length() > 0 ? " (first: " + pb + ")" : "");
        for (String s : new String[]{"2.2250738585072012e-308", "1.7976931348623158e308", "1.7976931348623159e308", "2.4703282292062327e-324", "2.4703282292062328e-324", "1e23"})
            System.out.printf("  %-26s -> %s%n", s, Double.parseDouble(s));

        System.out.println("\n== 5. Planted bugs (each must differ from the JDK somewhere) ==");
        String[] bugs = {"INTERVAL_ALWAYS_OPEN", "SYMMETRIC_AT_POWER_OF_TWO", "NO_LENGTH_TWO_RULE", "ROUNDED_ONLY", "SCI_FROM_E6", "PLAIN_FROM_E_MINUS_4", "SUBNORMAL_AS_NORMAL", "PARSE_TIES_AWAY", "PARSE_FIRST_19_DIGITS"};
        int caught = 0; List<Double> rs = rnd.subList(0, 10_000);
        for (String b : bugs) {
            BUG = b; StringBuilder f = new StringBuilder(); String res;
            if (b.startsWith("PARSE")) { int k = checkParse(hard, f); res = String.format("%,d of %,d strings differ", k, hard.size()); if (k > 0) caught++; }
            else { int k1 = checkToString(edge, f)[0], k2 = checkToString(rs, f)[0]; res = String.format("%,d hand-picked and %,d of 10,000 random differ", k1, k2); if (k1 + k2 > 0) caught++; }
            BUG = "";
            System.out.printf("  %-26s %s%s%n", b, res, f.length() > 0 ? "; e.g. " + f : "  NOT CAUGHT");
        }
        System.out.printf("  %d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. Inside the selection: the rounding interval, the shortest length p, and the pick ==
  0.1                      p =  1, interval closed, 0.099999999999999998612 ... 0.10000000000000001249 -> 0.1
  0.3                      p =  1, interval open, 0.29999999999999996114 ... 0.30000000000000001665 -> 0.3
  0.30000000000000004      p = 17, interval closed, 0.30000000000000001665 ... 0.30000000000000007216 -> 0.30000000000000004
  1.0E23                   p =  1, interval closed, 9.9999999999999983223E+22 ... 1.0000000000000000000E+23 -> 1.0E23
  2.0E23                   p =  1, interval closed, 1.9999999999999996645E+23 ... 2.0000000000000000000E+23 -> 2.0E23
  4.9E-324                 p =  1, interval open, 2.4703282292062327209E-324 ... 7.4109846876186981626E-324 -> 4.9E-324
  2.2250738585072014E-308  p = 17, interval closed, 2.2250738585072011361E-308 ... 2.2250738585072016301E-308 -> 2.2250738585072014E-308
  0.6666666666666666       p = 16, interval open, 0.66666666666666657415 ... 0.66666666666666668517 -> 0.6666666666666666
  exact value of 0.1: 0.1000000000000000055511151231257827021181583404541015625
  exact value of the double nearest 1e23: 99999999999999991611392 (1e23 itself is the midpoint between it and the next double: 100000000000000000000000)

== 2. Plain or E notation: decided by the exponent e of the first digit ==
  1.0E-4 | 0.001 | 0.0123 | 12.3 | 12300.0 | 9999999.0 | 1.0E7 | 1.23E-19 | -0.0 | NaN | -Infinity

== 3. The spec port against Double.toString ==
  34,769 hand-picked doubles (powers of two and neighbours, doubles at and around short decimals, subnormals): 0 differ; 0 don't read back
  60,000 random bit patterns: 0 differ; 0 don't read back
  naive 'round to n digits until it reads back': differs on 82 of 94,769
    46 longer than the JDK's, e.g. JDK 7.120236347223045E-307 vs naive 7.1202363472230444E-307; JDK 7.291122019556398E-304 vs naive 7.2911220195563975E-304
    36 not longer, e.g. JDK 4.9E-324 vs naive 5.0E-324; JDK 9.9E-324 vs naive 1.0E-323
    of the 82: 46 are exact powers of two (significand bits all 0), 36 have p = 1 (the length-2 rule applies)

== 4. parseDouble against the definition (nearest double to the exact decimal, ties to even) ==
  4,000 strings (13 fixed, random 1-25 digit decimals, exact midpoints between doubles, midpoints +/- a tiny amount): 0 differ
  2.2250738585072012e-308    -> 2.2250738585072014E-308
  1.7976931348623158e308     -> 1.7976931348623157E308
  1.7976931348623159e308     -> Infinity
  2.4703282292062327e-324    -> 0.0
  2.4703282292062328e-324    -> 4.9E-324
  1e23                       -> 1.0E23

== 5. Planted bugs (each must differ from the JDK somewhere) ==
  INTERVAL_ALWAYS_OPEN       9 hand-picked and 1 of 10,000 random differ; e.g. 0x1.52d02c7e14af6p76 gave 9.999999999999999E22, JDK 1.0E23
  SYMMETRIC_AT_POWER_OF_TWO  255 hand-picked and 0 of 10,000 random differ; e.g. 0x1.0p-1019 gave 1.780059086805761E-307, JDK 1.7800590868057611E-307
  NO_LENGTH_TWO_RULE         36 hand-picked and 0 of 10,000 random differ; e.g. 0x0.0000000000001p-1022 gave 5.0E-324, JDK 4.9E-324
  ROUNDED_ONLY               46 hand-picked and 0 of 10,000 random differ; e.g. 0x1.0p-1017 gave 7.1202363472230444E-307, JDK 7.120236347223045E-307
  SCI_FROM_E6                58 hand-picked and 15 of 10,000 random differ; e.g. 0x1.312cfep23 gave 9.999999E6, JDK 9999999.0
  PLAIN_FROM_E_MINUS_4       58 hand-picked and 13 of 10,000 random differ; e.g. 0x1.05e1c15097c81p-10 gave 0.000999, JDK 9.99E-4
  SUBNORMAL_AS_NORMAL        898 hand-picked and 6 of 10,000 random differ; e.g. 0x0.0000000000001p-1022 gave 1.112536929253601E-308, JDK 4.9E-324
  PARSE_TIES_AWAY            670 of 4,000 strings differ; e.g. 1e23 gave 1.0000000000000001E23, JDK 1.0E23
  PARSE_FIRST_19_DIGITS      1,289 of 4,000 strings differ; e.g. 4.31932480227246741768393344989635715561... gave 4.319324802272467E-14, JDK 4.319324802272468E-14
  9/9 planted bugs caught
```

**What the output shows:**
- **The traces (section 1 of the output):**
  - **0.1** has an even significand, so a closed interval; "0.1" (p = 1) lies inside it, and among the 1- and 2-digit decimals inside, 0.1 itself is closest. The exact value printed below it shows how far 0.1 is from the double.
  - **0.3** has an open interval, which doesn't matter: 0.3 is well inside.
  - **0.1 + 0.2** is the next double above 0.3's (its interval starts exactly where 0.3's ends), and no decimal shorter than 17 digits lies inside its interval: hence `0.30000000000000004`.
  - **1e23** is the famous case: the decimal 10^23 is **exactly the midpoint** between two doubles (the exact values are printed). Round half to even gives it to the one with the even significand, whose interval is closed, so "1.0E23" (p = 1) is in its R, at the very end of the interval. **2e23** is the same story, one binade up.
  - **`Double.MIN_VALUE`**: the interval runs from 2.47 to 7.41 × 10^−324; p = 1, and the length-2 rule picks 4.9.
  - **2^−1022** (`MIN_NORMAL`) is a power of two, but the double below it is a subnormal with the **same** spacing, so its interval is symmetric (the code halves the lower side only when the exponent field is above 1); 17 digits are needed.
  - **2/3** needs 16 digits.
- **Formatting (section 2):** 1.0E-4 but 0.001; 9999999.0 but 1.0E7; `-0.0`, `NaN` and `-Infinity` are special cases.
- **The port (section 3):** 0 differences on 34,769 hand-picked and 60,000 random doubles, and every JDK string reads back exactly.
- **The naive method** (round to n digits, n = 1, 2, …, until it parses back) differs on 82 of the 94,769 doubles, none of them random ones:
  - 46 at exact powers of two, where it is **longer** than the JDK's: rounding to 16 digits lands just below the (narrower) lower half of the interval, so the naive method goes on to 17 digits, while the JDK takes the 16-digit decimal just **above** the value, which is inside.
  - 36 with p = 1 (tiny subnormals like `MIN_VALUE`), where it picks the 1-digit decimal and the JDK the closer 2-digit one.
  - (The hand-picked set contains some values twice, for example `MIN_VALUE`, so these counts include repeats.)
- **The parser (section 4):** 0 differences on 4,000 strings, exact midpoints included. The six examples:
  - `2.2250738585072012e-308` is the string that famously sent Java's parser into an endless loop in 2011 (as I know it; fixed long ago); here it parses at once to `MIN_NORMAL`.
  - `1.7976931348623158e308` still rounds down to `MAX_VALUE`; `…159e308` is past `MAX_VALUE + ulp/2` and becomes `Infinity`.
  - `2.4703282292062327e-324` is just below `MIN_VALUE / 2` and becomes 0.0; `…328e-324` is just above and becomes `MIN_VALUE`.
- **The planted bugs (section 5), all caught:**
  - `INTERVAL_ALWAYS_OPEN` (forgetting that an even significand owns its midpoints) changes only values whose shortest decimal is exactly an interval end, like 1e23: 9 hand-picked, 1 random. It prints `9.999999999999999E22`.
  - `SYMMETRIC_AT_POWER_OF_TWO`, `NO_LENGTH_TWO_RULE` and `ROUNDED_ONLY` (only the rounded n-digit decimal, not both neighbours) **never show up on 10,000 random doubles**; only the hand-picked powers of two and subnormals catch them. Random testing alone would have passed three wrong implementations.
  - `SCI_FROM_E6` and `PLAIN_FROM_E_MINUS_4` (threshold off by one) and `SUBNORMAL_AS_NORMAL` (an implicit 1 bit on subnormals) are caught by both sets.
  - `PARSE_TIES_AWAY` (midpoints rounded up) fails 670 strings, including "1e23", which becomes `1.0000000000000001E23`; `PARSE_FIRST_19_DIGITS` (keep 19 significant digits, the classic shortcut that fits a `long`) fails 1,289: a midpoint truncated is no longer a midpoint, and a value just above one truncated falls below it.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent re-check of DoubleLab: the JDK 21 Double.toString specification written again in Python with exact Fractions
# (a different formulation: all multiples of 10^(k-n+1) inside the interval, not floor/ceil), compared with the JDK's output;
# Python's own float() (David Gay's correctly rounded parser) compared with Double.parseDouble; and Python's repr digits counted.
import subprocess, sys, struct, math
from fractions import Fraction as F

def parts(bits):
    be = (bits >> 52) & 0x7ff; frac = bits & ((1 << 52) - 1)
    return (frac, -1074, frac == 0 and False) if be == 0 else (frac | 1 << 52, be - 1075, frac == 0 and be > 1)

def dec_exp(x):                                   # the k with 10^k <= x < 10^(k+1), exactly
    k = len(str(x.numerator // x.denominator)) - 1 if x >= 1 else -1
    while F(10) ** k > x: k -= 1
    while F(10) ** (k + 1) <= x: k += 1
    return k

def spec_digits(bits):
    m, e2, pow_boundary = parts(bits & ~(1 << 63)); x = F(m) * F(2) ** e2
    half_up = F(2) ** (e2 - 1); half_down = F(2) ** (e2 - 2) if pow_boundary else half_up
    lo, hi, closed = x - half_down, x + half_up, m % 2 == 0
    k = dec_exp(x)
    def members(n):                                # every n-digit-grid decimal t*u in the rounding interval
        u = F(10) ** (k - n + 1); a = math.ceil(lo / u); b = math.floor(hi / u)
        if not closed:
            if a * u == lo: a += 1
            if b * u == hi: b -= 1
        return [(t, k - n + 1) for t in range(max(a, 1), b + 1)] if b - a < 50 else [(math.floor(x / u), k - n + 1), (math.ceil(x / u), k - n + 1)]
    p = next(n for n in range(1, 18) if members(n))
    T = members(2 if p == 1 else p)
    def key(c):
        t, i = c; d = abs(F(t) * F(10) ** i - x); s = t
        while s % 10 == 0: s //= 10
        return (d, s % 2)
    t, i = min(T, key=key)
    while t % 10 == 0: t //= 10; i += 1
    return str(t), i

def fmt(sign, s, i):
    n = len(s); e = n + i - 1
    if -3 <= e < 0: body = '0.' + '0' * (-(n + i)) + s
    elif 0 <= e < 7: body = s + '0' * i + '.0' if i >= 0 else s[:n + i] + '.' + s[n + i:]
    else: body = s[0] + '.' + (s[1:] or '0') + 'E' + str(e)
    return sign + body

def to_string(bits):
    v = struct.unpack('>d', struct.pack('>Q', bits))[0]; sign = '-' if bits >> 63 else ''
    if v != v: return 'NaN'
    if math.isinf(v): return sign + 'Infinity'
    if v == 0: return sign + '0.0'
    return fmt(sign, *spec_digits(bits))

def repr_digits(v):                               # Python's shortest repr, as (digits, exponent of the first digit)
    r = repr(abs(v)); mant, _, ex = r.partition('e'); ex = int(ex) if ex else 0
    ip, _, fp = mant.partition('.'); digits = (ip + fp).lstrip('0'); lead = len(ip.lstrip('0')) - 1 if ip.lstrip('0') else -(len(fp) - len(fp.lstrip('0')) + 1)
    return digits.rstrip('0') or '0', lead + ex

out = subprocess.run(['java', '-cp', sys.argv[1], 'DoubleLab', 'dump'], capture_output=True, text=True, check=True).stdout.split('\n')
nt = bad_t = np = bad_p = rep_diff = 0; first = []; rex = []
for line in out:
    if not line: continue
    kind, a, b = line.split(' ')
    if kind == 'T':
        bits = int(a, 16); nt += 1; mine = to_string(bits)
        if mine != b:
            bad_t += 1
            if len(first) < 3: first.append(f'{a}: python {mine}, java {b}')
        v = struct.unpack('>d', struct.pack('>Q', bits))[0]
        jd = b.lstrip('-').replace('.', '').split('E')[0].lstrip('0').rstrip('0') or '0'
        pd, _ = repr_digits(v)
        if pd != jd:
            rep_diff += 1
            if len(rex) < 3: rex.append(f'repr {repr(abs(v))} vs Java {b.lstrip("-")}')
    else:
        np += 1; got = struct.unpack('>Q', struct.pack('>d', float(a)))[0]
        if got != int(b, 16):
            bad_p += 1
            if len(first) < 3: first.append(f'parse {a[:40]}: python {got:x}, java {b}')
print('Python', sys.version.split()[0])
print(f'toString: {nt:,} doubles, Python spec port differs on {bad_t:,}')
print(f'parseDouble: {np:,} strings, Python float() gives different bits on {bad_p:,}')
print(f"Python's repr picks different digits on {rep_diff:,} of {nt:,}: " + '; '.join(rex))
if first: print('first differences:', first)
```

Output:

```text
Python 3.13.5
toString: 54,769 doubles, Python spec port differs on 0
parseDouble: 4,000 strings, Python float() gives different bits on 0
Python's repr picks different digits on 36 of 54,769: repr 5e-324 vs Java 4.9E-324; repr 1e-323 vs Java 9.9E-324; repr 5e-324 vs Java 4.9E-324
```

- A second implementation of the specification, in another language with another formulation, produces the JDK's exact strings for all 54,769 dumped doubles (the hand-picked set and the first 20,000 random ones).
- Python's correctly rounded `float()` gives the same bits as `Double.parseDouble` on all 4,000 hard strings: two independent parsers agree on every midpoint.
- **Python's `repr` and Java's `toString` differ in digits only where the length-2 rule applies** (36 doubles, all tiny subnormals): `repr` gives `5e-324` where Java gives `4.9E-324`. Both read back correctly. JSON numbers produced by one and parsed by the other are therefore safe; only the text differs.

## 4. Timed: what printing and parsing a double cost
> **In one line:** `Double.toString` about 97.8–113.5 ns, parsing it back 159–174 ns; `String.format` and `BigDecimal` are several times slower; exact arithmetic (my port) is far slower still.
>
> **Picture:** the same number written by a sign painter with stencils, by a calligrapher, and by a mathematician proving each digit.

```java
import java.math.*;
import java.util.*;

// Day 108, timed: what formatting and parsing a double costs. Best of 5 rounds over the same 200,000 random doubles; times vary run to run.
public class DoubleTimed {
    static long sink;
    interface Job { long run(); }
    static double best(int n, Job j) { double b = Double.MAX_VALUE; for (int r = 0; r < 5; r++) { long t0 = System.nanoTime(); sink += j.run(); b = Math.min(b, (System.nanoTime() - t0) / (double) n); } return b; }
    public static void main(String[] a) {
        Random r = new Random(108); int n = 200_000; double[] v = new double[n];
        for (int i = 0; i < n; i++) v[i] = r.nextDouble() * Math.pow(10, r.nextInt(20) - 10);
        String[] shortS = new String[n], longS = new String[n];
        for (int i = 0; i < n; i++) { shortS[i] = Double.toString(v[i]); longS[i] = new BigDecimal(v[i]).toString(); }
        StringBuilder sb = new StringBuilder();
        double ts = best(n, () -> { long s = 0; for (double d : v) s += Double.toString(d).length(); return s; });
        double ap = best(n, () -> { long s = 0; for (double d : v) { sb.setLength(0); sb.append(d); s += sb.length(); } return s; });
        double fm = best(n, () -> { long s = 0; for (int i = 0; i < n; i += 10) s += String.format("%.17g", v[i]).length(); return s; }) * 10;
        double bd = best(n, () -> { long s = 0; for (int i = 0; i < n; i += 10) s += new BigDecimal(v[i]).toString().length(); return s; }) * 10;
        double sp = best(n, () -> { long s = 0; for (int i = 0; i < n; i += 100) s += DoubleLab.toStringBySpec(v[i]).length(); return s; }) * 100;
        double ps = best(n, () -> { long s = 0; for (String x : shortS) s += Double.doubleToRawLongBits(Double.parseDouble(x)); return s; });
        double pl = best(n, () -> { long s = 0; for (int i = 0; i < n; i += 10) s += Double.doubleToRawLongBits(Double.parseDouble(longS[i])); return s; }) * 10;
        double pp = best(n, () -> { long s = 0; for (int i = 0; i < n; i += 1000) s += Double.doubleToRawLongBits(DoubleLab.parseBySpec(shortS[i])); return s; }) * 1000;
        System.out.println("== ns per call, 200,000 random doubles between 1e-10 and 1e10 (best of 5) ==");
        System.out.printf("  Double.toString                      %8.1f ns%n", ts);
        System.out.printf("  StringBuilder.append(double)         %8.1f ns%n", ap);
        System.out.printf("  String.format(\"%%.17g\")               %8.1f ns (every 10th)%n", fm);
        System.out.printf("  new BigDecimal(d).toString() (exact) %8.1f ns (every 10th)%n", bd);
        System.out.printf("  this lesson's spec port (BigDecimal) %8.1f ns (every 100th)%n", sp);
        System.out.printf("  Double.parseDouble, shortest text    %8.1f ns%n", ps);
        System.out.printf("  Double.parseDouble, exact text       %8.1f ns (every 10th; %d characters on average)%n", pl, Arrays.stream(longS).mapToInt(String::length).sum() / n);
        System.out.printf("  this lesson's parser (binary search) %8.1f ns (every 1,000th)%n", pp);
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
== ns per call, 200,000 random doubles between 1e-10 and 1e10 (best of 5) ==
  Double.toString                         113.5 ns
  StringBuilder.append(double)             89.8 ns
  String.format("%.17g")                  526.3 ns (every 10th)
  new BigDecimal(d).toString() (exact)    990.2 ns (every 10th)
  this lesson's spec port (BigDecimal)   9375.6 ns (every 100th)
  Double.parseDouble, shortest text       173.6 ns
  Double.parseDouble, exact text          527.0 ns (every 10th; 56 characters on average)
  this lesson's parser (binary search)  30753.9 ns (every 1,000th)
(sink true)
```

- **`Double.toString`:** 97.8–113.5 ns; **`StringBuilder.append(double)`:** 77.0–89.8 ns (no intermediate `String`). Logging a few doubles per request is cheap.
- **`String.format("%.17g")`:** 452–623 ns: it parses the format string and goes through `Formatter` on every call, and 17 digits aren't the shortest anyway.
- **`new BigDecimal(d).toString()`:** 804–990 ns for the **exact** value (56 characters on average here).
- **My exact port:** 7,634–9,376 ns, and my binary-search parser 18,118–30,754 ns: correct by construction but slow. The JDK's algorithms do the same job with 64- and 128-bit integer arithmetic.
- **`parseDouble`:** 159–174 ns for the short text, 353–696 ns for the exact text: long inputs cost more, but no input makes it unbounded.
- The sampled rows (every 10th, 100th or 1,000th value) time fewer calls, so their ranges are wider.

## 5. Patterns in production practice
- **`Double.toString` / `String.valueOf` / string concatenation** are the right default for logs and machine-readable text: shortest, lossless, locale-independent.
- **For people, round explicitly:** `String.format("%.2f", x)` or a `DecimalFormat`/`NumberFormat` (locale-aware). Never show raw `toString` output in a UI.
- **For money, don't use `double` at all:** `BigDecimal` from a string, or a `long` of cents.
- **JSON:** emit `Double.toString`; any correctly rounded parser (Jackson, Python, JavaScript) reads back the same double. `NaN` and `Infinity` aren't valid JSON numbers: decide what to send instead.
- **Don't compare doubles through text:** `"0.30000000000000004".equals(...)` tests formatting, not values; compare with a tolerance or compare the `double`s.
- **Parsing user input:** `parseDouble` accepts `"1e400"` (→ `Infinity`), hex floats, a trailing `d` and spaces (Day 72); validate with a grammar first and reject non-finite results.
- **Hot loops that print millions of numbers** (CSV exports): `StringBuilder.append(double)` into one builder, not `String.format`.
- **Upgrades:** before JDK 19, `Double.toString` sometimes printed more digits than needed (`2.0E-3` as `0.0020`, `2e23` as `1.9999999999999998E23`, as I know it); text produced by old and new JDKs can differ for the same double while parsing to the same value.

## 6. Java built-ins used today, explained
| Built-in | What it does | Note |
|---|---|---|
| `Double.toString(d)`, `String.valueOf(d)`, `"" + d` | The shortest round-trip decimal, formatted per section 1 | Specified exactly since JDK 19 |
| `StringBuilder.append(double)` | The same digits, appended without a temporary `String` | The fastest way to write many doubles |
| `Double.parseDouble(s)`, `Double.valueOf(s)` | The double nearest the exact decimal (or hex) value of `s`, ties to even | Accepts surrounding spaces, `d`/`f` suffixes, hex floats, `NaN`, `Infinity` |
| `new BigDecimal(double)` | The exact value of the double, all its digits | Not `BigDecimal.valueOf(double)`, which goes through `Double.toString` |
| `BigDecimal.setScale(n, FLOOR / CEILING)` | The decimal grid neighbours below and above a value | How the port finds candidates |
| `Double.doubleToRawLongBits`, `longBitsToDouble` | The 64 bits and back | Sign, 11 exponent bits, 52 fraction bits |
| `Math.ulp`, `Math.nextUp`, `Math.nextDown` | The gap to the next double; the neighbours | `nextUp(MAX_VALUE)` is `Infinity` |
| `Double.toHexString(d)` | The exact value in hex (`0x1.999999999999ap-4` for 0.1) | Lossless and short; the lab prints its bug examples this way |

## 7. Common mistakes
1. **Thinking `0.1` prints as `0.1` because it is 0.1.** It prints the shortest name of the nearest double; `new BigDecimal(0.1)` shows the truth.
2. **"Round to n digits until it reads back" as a shortest-printer:** longer at powers of two, and different from the JDK for tiny subnormals (82 differences in the lab).
3. **An always-open rounding interval:** `1e23` prints as `9.999999999999999E22`.
4. **Ignoring the narrower lower half at powers of two.**
5. **Treating subnormals like normal numbers** (an implicit leading 1): wrong values entirely.
6. **Parsing with a fixed 19 digits** (or with `long` arithmetic and a multiplication by 10^k): wrong for long inputs and midpoints.
7. **Rounding midpoints up when parsing:** ties go to even.
8. **Losing the sign of `-0.0`** (the lab's own first parser did).
9. **Testing number formatting only on random values:** three of the planted bugs passed 10,000 random doubles.
10. **`String.format` in hot loops** and **doubles for money.**

## 8. Every-corner checklist
- [ ] 0.1, 0.2, 0.3, 0.1 + 0.2, 2/3.
- [ ] 1e23 and 2e23 (decimal exactly at a midpoint).
- [ ] Every power of two and its neighbours (lopsided intervals).
- [ ] `MIN_VALUE`, the smallest subnormals, `MIN_NORMAL` and the double below it, `MAX_VALUE`.
- [ ] The format thresholds: 0.001 vs 1.0E-4, 9999999.0 vs 1.0E7.
- [ ] `-0.0`, `NaN`, `±Infinity`.
- [ ] Parsing: exact midpoints written in full, and midpoints ± a tiny amount; more than 19 digits; `MAX_VALUE + ulp/2`; `MIN_VALUE / 2`.
- [ ] Round trip: `parseDouble(toString(v)) == v` for everything you print.

## 9. Interview questions with answers
1. **Why does `0.1 + 0.2` print `0.30000000000000004`?** The sum is the double just above the one nearest 0.3; no decimal shorter than 17 digits falls inside its rounding interval, so all 17 are printed.
2. **Then why does `0.1` print as `0.1`?** The double nearest 0.1 isn't 0.1, but the decimal 0.1 lies in its rounding interval and is the shortest such decimal.
3. **Is `toString` then `parseDouble` lossless?** Yes, by specification, for every finite double (and the lab checked 94,769).
4. **How many significant digits can a double need?** Up to 17; the shortest is often far fewer.
5. **When does Java use `E` notation?** When the exponent of the first digit is below −3 or at least 7: `0.001` but `1.0E-4`; `9999999.0` but `1.0E7`.
6. **What does correctly rounded parsing mean?** The result is the double nearest the exact value of all the digits in the text; exactly halfway goes to the even significand.
7. **Why can't a parser just use the first 17 or 19 digits?** A long input can sit exactly on, or a hair above or below, a midpoint between two doubles; the digits after the 19th decide which way it rounds.
8. **Why is `String.format` slower than `Double.toString`?** It parses the format pattern and builds a `Formatter` each call; and `%.17g` doesn't give the shortest digits.
9. **What changed in JDK 19?** `Double.toString`'s output was specified exactly (shortest, closest, with the length-2 rule) and reimplemented; some outputs changed (for example `2e23`), as I know it.

## 10. Scenario-based questions
1. **"An invoice shows €19.990000000000002."** The amount is a `double` printed raw. Use `BigDecimal` or cents for money, and format with 2 decimals for display.
2. **"After a JDK upgrade, a golden-file test of our CSV export fails, but the numbers are the same."** `Double.toString` output changed for some values in JDK 19 (shorter digits). Compare parsed values, not text, or regenerate the golden files.
3. **"Python and Java disagree on a JSON value: `5e-324` vs `4.9E-324`."** Both denote the same double (`MIN_VALUE`); only Java's length-2 rule differs. Parse and compare values.
4. **"A user typed 1e400 and our total became Infinity."** `parseDouble` doesn't reject overflow. Validate the range (and `Double.isFinite`) after parsing.
5. **"Exporting 50 million rows of doubles takes minutes."** `String.format` per value. Append with `StringBuilder.append(double)` (shortest digits, lossless) or a fixed-decimals formatter written once.
6. **"Our hand-written fast parser is off by one ulp on rare inputs."** It truncates digits or rounds midpoints the wrong way. Use `Double.parseDouble`, or test against it on midpoints and long inputs, not only random short ones.

## 11. Practice tasks and quick revision
**Practice:** [day-108-practice-problems.md](day-108-practice-problems.md) has 12 problems: the bits of a double, ulp and neighbours, the rounding interval, the plain/`E` formatter, round half to even, the shortest length p, the full `Double.toString` selection, a correctly rounded parser for a toy format, midpoints, an exact sum, what `%.nf` rounds, and input validation, each checked against Python.

**Tasks:**
1. Extend the port to `float` (`Float.toString`) and check it against the JDK on all 2^32 bit patterns (a few hours with `BigDecimal`; try it on every 1,000th).
2. Speed the port up: compute p from the interval width first, and test only the grid at that length.
3. Write the parser with `BigInteger` arithmetic instead of a binary search: scale to an integer, take the top 54 bits, and round with the remainder.
4. Find all doubles below 10^6 for which the naive printer is longer than the JDK's.
5. Measure `Double.toString` against `BigDecimal.valueOf(d).toPlainString()` and a fixed-decimals formatter on your machine.

**Quick revision:**
- R = decimals rounding to v; interval ± ulp/2 (lower half halved at a power of two), closed iff the significand is even.
- p = shortest length in R; T = length p, or length 1–2 when p = 1; closest to v, then even.
- Plain for −3 ≤ e < 7, else `d.dddE±e`; `-0.0`, `NaN`, `Infinity` special.
- Parse: nearest double to the exact text, ties to even; ≥ `MAX_VALUE + ulp/2` → `Infinity`; ≤ `MIN_VALUE/2` → 0.
- Round trip is lossless; 17 digits are always enough.
- Test with powers of two, subnormals, 1e23 and midpoints, not only random values.
