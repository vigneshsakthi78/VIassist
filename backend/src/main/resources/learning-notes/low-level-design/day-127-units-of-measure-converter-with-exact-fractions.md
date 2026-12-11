# Day 127: Design a Units-of-Measure Library with Exact Fractions: Dimensions, Prefixes, Compound Units like km/h and kW*h, Affine Temperatures, and Indian Land Units (cent and ground) (a converter that says `1 ft = 381/1250 m` exactly, refuses `m -> s`, knows that `min` is a minute and not a milli-inch, and never turns 36.6 °C into 97.88000000000001 °F)

**Goal:**
- Build the pieces:
  - a **Rational** (fraction) type: numerator and denominator in `long`, always reduced, the sign kept in the numerator, and overflow **refused** with `Math.multiplyExact`, never wrapped
  - a **dimension**: the powers of length (L), mass (M), time (T) and temperature (K), so `km/h` is `[L=1,T=-1]` and a joule is `[L=2,M=1,T=-2]`
  - a **unit table**: each unit is "this many SI base units" (an exact fraction), plus an **offset** for °C and °F
  - **prefixes** (k, c, m, u) tried **after** exact names, only on units marked as taking them
  - a strict **expression parser** for `kg*m^2/s^2`, read left to right
  - `convert(value, from, to)`: same dimension or an error; the answer as an exact fraction and a 6-place decimal
- Get every corner right: `a/b*c` (left to right), `s^-1` vs `1/s`, `degC/min` (refused), `0 K` in °F, `-40` (°C = °F), a number like `1.` or `1/0`, an exponent of `0`, `m**s`, an answer too big for 64 bits.
- Know the limits: `long` fractions overflow fast when imperial units are raised to powers. Measured: **3,203 of 20,032** dumped conversions overflowed, and **1,532** of those overflowed on the way even though the answer would have fit.
- Ready for: "Design a unit converter", "Why not just use double?", "How do you stop someone adding metres to seconds?", "Why is temperature special?", "How would you add a new unit without a code change?".

**Run:** `javac UnitLab.java && java UnitLab` on JDK 21 (about 1 s: the table, 32 hand-made rows, 20,000 random conversions with 4 checks each, 2,000 temperature triples, 5,000 numbers against `BigDecimal`, the double comparison, then 10 planted bugs). `java UnitLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the JDK traps in Section 8.

**How this was verified, honestly:**
- `UnitLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `4e3631ea`), and the pasted output is a 7th. `BuiltIns` too (md5 `3b345a07`, 3 runs).
- **The unit definitions are from memory:** the 1959 international inch = 0.0254 m and pound = 0.45359237 kg (so foot, yard, mile, ounce follow exactly), acre = 4,840 square yards, 0 °C = 273.15 K, °F = °C × 9/5 + 32. The Indian land units are from memory too: **1 cent = 1/100 acre** (about 435.6 sq ft, used in Tamil Nadu and Kerala), **1 ground = 2,400 sq ft** (Chennai). Land units differ by state (a bigha or a guntha is not the same everywhere), so a real library must name the region.
- **What was checked on the box, not from memory:**
  - 32 hand-made rows give exactly the expected answer or error.
  - 20,000 random pairs of compound units with the same dimension (for example `kJ^2*cent^-1*N^-2` and `N^-2*ground^-1*J^2`): converting a → b → a gives back **exactly** the starting value; a → b → c equals a → c **exactly**; and a → b agrees with plain `double` arithmetic within 1e-9. Plus 2,000 random temperature triples.
  - The number reader equals `java.math.BigDecimal` on 5,000 random decimals.
  - **0 failed checks.** **10 planted bugs** each fail at least one check.
- **An independent check:** `xcheck.py` re-does every dumped conversion with Python's `fractions.Fraction`, its **own** unit table written from the decimal definitions (`Fraction('0.3048')`, not "12 inches"), its own parser and its own half-even rounding by integer division. It compared 16,829 answers (including 1,814 dimension errors): **0 differ**. A **test of the test** changes 100 of Java's answers in a copy, and the check must find exactly 100.
- **What I changed after a run, disclosed:**
  - **Three of my hand-made expected answers were wrong, not the code:** I wrote `201168/125000` for 1 mile in km, `13935456/62500` for a ground in m² and `1562500000/632347353` for a hectare in acres. All three are **not reduced** (the library always reduces); Python's `Fraction` gave the reduced forms `25146/15625`, `3483864/15625` and `390625000/158080329`, which is what the code printed.
  - **My first random-number writer crashed** (`StringIndexOutOfBoundsException`: it cut a 3-character string at 4); it now builds the fraction digits one by one. That was in the test code, not the library.
  - **My first "why not double" examples showed nothing** (98.6 °F → °C happened to give exactly 37.0 in `double`); I replaced them with 36.6 °C → °F, 3 ft → m and m → ft → m, which do show the error.
  - **Five of the ten planted bugs are caught only by a few hand-made rows** (a wrong inch, wrong offsets, a missing dimension check, an offset allowed in a compound). Section 7 explains why: a wrong constant is used the same way in both directions, so round trips can't see it.

---

## 1. Words you need today
- **Quantity:** a number with a unit: 90 km/h. The number alone means nothing.
- **Unit:** a named amount of something: metre, pound, hour.
- **Dimension:** **what kind** of thing a unit measures, written as powers of the base kinds: length L, mass M, time T, temperature K. Speed is L¹T⁻¹. You can convert between units of the **same** dimension only.
- **Base unit:** the one unit per dimension that everything is stored in. Here the SI ones: metre, kilogram, second, kelvin. (The lab keeps grams as the table entry with the factor 1/1000, so `kg` = k + g = 1.)
- **Factor:** how many base units one of this unit is. 1 ft = 381/1250 m, so the foot's factor is 381/1250.
- **Offset (affine unit):** a unit whose zero is not the base unit's zero. 0 °C is 273.15 K, so °C has an offset. "Affine" means "multiply, then add".
- **Prefix:** a letter that multiplies a unit: k = 1,000, c = 1/100, m = 1/1,000, u (for µ) = 1/1,000,000.
- **Compound unit:** units joined by `*` and `/` with powers: `kg*m^2/s^2`.
- **Rational (fraction):** a number stored as numerator/denominator, both integers. Exact for every value a unit table needs.
- **Reduced:** numerator and denominator share no factor (divided by their gcd, the greatest common divisor). 2/4 is stored as 1/2.
- **Overflow:** a result too big for 64 bits. Plain `*` silently wraps around to a wrong number; `Math.multiplyExact` throws instead.

## 2. Requirements
**Functional:**
1. `convert(value, from, to)` → the exact answer as a fraction and a decimal rounded to 6 places (half-even), or the **first** error.
2. Units may be compound: `name[^e]` joined by `*` and `/`, exponents −9…9 except 0, read **left to right** (`a/b*c` = (a/b) × c, like arithmetic).
3. Exact names first, then one prefix on a unit that takes prefixes. No double prefixes (`kkg`).
4. °C and °F only **alone** with power 1. `degC/min` is refused: a rate of temperature change is a **difference**, which has no offset, and the lab doesn't guess which one you meant.
5. Different dimensions are an error that names both: `dimension mismatch: [L=1] vs [T=1]`.

**Non-functional:**
- **Exact:** no `double` inside. A conversion and its reverse give back exactly the start value.
- **Never wrong silently:** an overflow is an error, not a wrapped number.
- **Strict input:** `1.`, `1/0`, `m**s`, `s^0`, a space or a non-ASCII letter are rejected with a position.
- **Data, not code:** a new unit is a new table row.

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| Fraction | exact arithmetic, reduced, overflow refused | `record Q` (`of`, `times`, `plus`, `minus`, `pow`, `inverse`, `dec`) |
| Dimension | powers of L, M, T, K; add them when units multiply | `record D` (`plus`) |
| Unit | name, factor, dimension, offset, takes prefixes or not | `record U` |
| Unit table | every known unit and prefix | `UNITS`, `PREFIX`, `table()` |
| Name lookup | exact name, else prefix + prefixable unit | `lookup` |
| Parser | a compound expression → factor, dimension, and the unit if it is a single offset unit | `parse`, `record Parsed` |
| Number reader | `-12.5`, `7`, `3/4` → an exact fraction | `number`, `digits` |
| Converter | dimension check, then value × factor + offset, then back | `convertQ`, `convert` |

## 4. The flow
**Converting `90` from `km/h` to `m/s`:**
1. Read the number: `90` → 90/1.
2. Parse `km/h`: term `km` is not in the table, so try prefix `k` + `m` (the metre takes prefixes): factor 1000 × 1 = 1000, dimension [L=1]. Then `/`, so the next term counts with power −1: `h` = 3600, so the factor is 1000 / 3600 = **5/18** and the dimension [L=1,T=−1].
3. Parse `m/s`: factor 1, dimension [L=1,T=−1].
4. Same dimension, so go on. In base units: 90 × 5/18 + 0 = **25** (m/s).
5. Back out: (25 − 0) / 1 = 25. Answer `25 ~ 25`.

**With an offset (98.6 °F to °C):** to base: v × 5/9 + 45967/180; from base: (k − 5463/20) / 1. Section 9 does it step by step.

## 5. APIs
```java
String convert(String value, String from, String to);   // "25 ~ 25" or "error: ..."
Q convertQ(Q value, String from, String to) throws Bad; // exact; ArithmeticException on overflow
Parsed parse(String unitExpr) throws Bad;               // factor, dimension, single offset unit or null
Q number(String text) throws Bad;                       // strict: -12.5, 7, 3/4
```
- `convert` returns text for a screen or a log line; `convertQ` is for code that keeps the exact value.
- A real library would return a `Quantity(Q value, Unit unit)` and let you `add` two quantities only when their dimensions match (the compiler can't check this in Java; the library must at run time).

## 6. The key design decisions
1. **Fractions, not `double`.** Every definition is an exact decimal (0.0254, 0.45359237, 273.15), so a fraction holds it exactly. `double` can't hold 0.3048 (Section 8), and errors show up in the 16th digit where users see them.
2. **Store reduced, sign on top.** Then a record's field-by-field `equals` is real equality: 1/2 = 2/4 only if both are stored as 1/2.
3. **Cross-reduce before multiplying.** (a/b) × (c/d): divide a and d by their gcd, and c and b by theirs, **before** multiplying. Smaller products overflow less often.
4. **Overflow is an error.** `Math.multiplyExact` and `addExact` throw; `convert` reports `error: overflow`. A wrong number is worse than no number.
5. **Dimensions as a small vector of powers.** Multiplying units adds powers, dividing subtracts. Comparing two dimensions is comparing 4 integers.
6. **Exact names before prefixes.** `min` is in the table, so it is a minute. Trying prefixes first would read it as m + in = a milli-inch (the planted bug `PREFIX_FIRST`).
7. **Offsets only alone.** `v × factor + offset` is right for "what temperature is it?", wrong for "how much warmer?". Refusing `degC/min` is safer than guessing.
8. **Left to right, like arithmetic.** `m/s*s` is (m/s) × s = m. Some people read everything after `/` as the denominator; the rule must be written down either way (`DIV_TO_END` is the other reading, and fails 206 checks).

## 7. The full program
```java
import java.io.*; import java.math.*; import java.util.*;
// Low-Level Design Day 127: a units-of-measure library with exact fractions (rationals), dimensions, prefixes and affine temperatures.
// The unit definitions are the exact international ones as I remember them (from memory); cent and Chennai's "ground" are local land units, from memory. Run: java UnitLab [dumpFile]
public class UnitLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static class Bad extends Exception { Bad(String m) { super(m); } }

    // ---------- an exact fraction: always reduced, the sign in the numerator, overflow refused ----------
    record Q(long n, long d) {
        static long mul(long a, long b) { return bug("OVERFLOW_SILENT") ? a * b : Math.multiplyExact(a, b); }
        static long gcd(long a, long b) { a = Math.absExact(a); b = Math.absExact(b); while (b != 0) { long t = a % b; a = b; b = t; } return a; }
        static Q of(long n, long d) {
            if (d == 0) throw new ArithmeticException("zero denominator");
            if (d < 0) { n = Math.negateExact(n); d = Math.negateExact(d); }
            long g = gcd(n, d);
            if (g > 1 && !bug("NOT_REDUCED")) { n /= g; d /= g; }
            return new Q(n, d);
        }
        static Q of(long n) { return new Q(n, 1); }
        Q times(Q o) {                                                   // cross-reduce first, so fewer products overflow
            long g1 = gcd(n, o.d), g2 = gcd(o.n, d); if (g1 == 0) g1 = 1; if (g2 == 0) g2 = 1;
            return of(mul(n / g1, o.n / g2), mul(d / g2, o.d / g1));
        }
        Q inverse() { if (n == 0) throw new ArithmeticException("divide by zero"); return of(d, n); }
        Q div(Q o) { return times(o.inverse()); }
        Q plus(Q o) { return of(Math.addExact(mul(n, o.d), mul(o.n, d)), mul(d, o.d)); }
        Q minus(Q o) { return plus(new Q(Math.negateExact(o.n), o.d)); }
        Q pow(int e) { Q r = of(1); for (int i = 0; i < Math.abs(e); i++) r = r.times(this); return e < 0 ? r.inverse() : r; }
        boolean isZero() { return n == 0; }
        public String toString() { return d == 1 ? Long.toString(n) : n + "/" + d; }
        String dec() { return new BigDecimal(n).divide(new BigDecimal(d), 6, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString(); }
        double dbl() { return (double) n / d; }
    }

    // ---------- a dimension: exponents of length, mass, time and temperature ----------
    record D(int l, int m, int t, int k) {
        D plus(D o, int e) { return new D(l + e * o.l, m + e * o.m, t + e * o.t, k + e * o.k); }
        public String toString() {
            StringJoiner j = new StringJoiner(",", "[", "]"); int[] v = {l, m, t, k}; String[] s = {"L", "M", "T", "K"};
            for (int i = 0; i < 4; i++) if (v[i] != 0) j.add(s[i] + "=" + v[i]);
            return j.toString();
        }
    }
    static final D NONE = new D(0, 0, 0, 0), LEN = new D(1, 0, 0, 0), MASS = new D(0, 1, 0, 0), TIME = new D(0, 0, 1, 0), TEMP = new D(0, 0, 0, 1);

    // ---------- a unit: value in SI base units = value * factor + offset ----------
    record U(String name, Q factor, D dim, Q offset, boolean prefixable) {}
    static final Map<String, U> UNITS = new LinkedHashMap<>();
    static final Map<String, Q> PREFIX = new LinkedHashMap<>();
    static void unit(String n, Q f, D dim, boolean p) { UNITS.put(n, new U(n, f, dim, Q.of(0), p)); }
    static void table() {
        UNITS.clear(); PREFIX.clear();
        PREFIX.put("k", Q.of(1000)); PREFIX.put("c", Q.of(1, 100)); PREFIX.put("m", Q.of(1, 1000)); PREFIX.put("u", Q.of(1, 1_000_000));
        unit("m", Q.of(1), LEN, true); unit("g", Q.of(1, 1000), MASS, true); unit("s", Q.of(1), TIME, true); unit("K", Q.of(1), TEMP, false);
        Q in = bug("INCH_0_025") ? Q.of(1, 40) : Q.of(127, 5000);           // 0.0254 m exactly (the 1959 inch)
        unit("in", in, LEN, false); unit("ft", in.times(Q.of(12)), LEN, false); unit("yd", in.times(Q.of(36)), LEN, false); unit("mi", in.times(Q.of(36 * 1760)), LEN, false);
        Q lb = Q.of(45_359_237, 100_000_000);                              // 0.45359237 kg exactly
        unit("t", Q.of(1000), MASS, true); unit("lb", lb, MASS, false); unit("oz", lb.div(Q.of(16)), MASS, false);
        unit("min", Q.of(60), TIME, false); unit("h", Q.of(3600), TIME, false); unit("d", Q.of(86400), TIME, false);
        UNITS.put("degC", new U("degC", Q.of(1), TEMP, bug("C_OFFSET_273") ? Q.of(273) : Q.of(5463, 20), false));               // K = C + 273.15
        UNITS.put("degF", new U("degF", Q.of(5, 9), TEMP, bug("F_OFFSET_459") ? Q.of(459 * 5, 9) : Q.of(45967, 180), false));  // K = (F + 459.67) * 5/9
        D area = new D(2, 0, 0, 0), vol = new D(3, 0, 0, 0);
        unit("L", Q.of(1, 1000), vol, true);
        Q acre = UNITS.get("yd").factor().pow(2).times(Q.of(4840));
        unit("ha", Q.of(10_000), area, false); unit("acre", acre, area, false); unit("cent", acre.div(Q.of(100)), area, false);
        unit("ground", UNITS.get("ft").factor().pow(2).times(Q.of(2400)), area, false);
        unit("N", Q.of(1), new D(1, 1, -2, 0), true); unit("J", Q.of(1), new D(2, 1, -2, 0), true); unit("W", Q.of(1), new D(2, 1, -3, 0), true);
    }
    static U lookup(String name) throws Bad {
        if (bug("PREFIX_FIRST") && name.length() > 1 && PREFIX.containsKey(name.substring(0, 1)) && UNITS.containsKey(name.substring(1)))
            return prefixed(name.substring(0, 1), UNITS.get(name.substring(1)));
        U u = UNITS.get(name); if (u != null) return u;                    // exact names first: "min" is a minute, never a milli-inch
        if (name.length() > 1 && PREFIX.containsKey(name.substring(0, 1))) {
            U base = UNITS.get(name.substring(1));
            if (base != null && base.prefixable()) return prefixed(name.substring(0, 1), base);
        }
        throw new Bad("unknown unit " + name);
    }
    static U prefixed(String p, U b) { return new U(p + b.name(), PREFIX.get(p).times(b.factor()), b.dim(), b.offset(), false); }

    // ---------- the expression parser: name[^e] joined by * and /, read left to right ----------
    record Parsed(Q factor, D dim, U single) {}
    static Parsed parse(String s) throws Bad {
        Q f = Q.of(1); D dim = NONE; int i = 0, terms = 0; boolean slash = false, seenSlash = false; U single = null;
        while (true) {
            int st = i; while (i < s.length() && Character.isLetter(s.charAt(i)) && s.charAt(i) < 128) i++;
            String name = s.substring(st, i); int e = 1;
            if (name.isEmpty()) { if (i < s.length() && s.charAt(i) == '1' && terms == 0) { i++; name = "1"; } else throw new Bad("empty term at " + st); }
            if (i < s.length() && s.charAt(i) == '^') {
                i++; boolean neg = i < s.length() && s.charAt(i) == '-'; if (neg) i++;
                if (i >= s.length() || s.charAt(i) < '1' || s.charAt(i) > '9') throw new Bad("bad exponent at " + i);
                e = s.charAt(i++) - '0'; if (neg && !bug("NEG_EXPONENT_DROPPED")) e = -e;
            }
            if (!name.equals("1")) {
                U u = lookup(name); int sign = (slash || (seenSlash && bug("DIV_TO_END"))) ? -1 : 1;
                if (!u.offset().isZero() && !bug("OFFSET_IN_COMPOUND")) single = u;
                f = f.times(u.factor().pow(sign * e)); dim = dim.plus(u.dim(), sign * e);
                if (u.offset().isZero() || bug("OFFSET_IN_COMPOUND")) { if (terms == 0 && e == 1) single = u; }
                if (!u.offset().isZero() && !bug("OFFSET_IN_COMPOUND") && (terms > 0 || e != 1 || slash)) throw new Bad(u.name() + " has an offset: only alone");
            }
            terms++;
            if (i == s.length()) break;
            char c = s.charAt(i++);
            if (c == '*') slash = false; else if (c == '/') { slash = true; seenSlash = true; } else throw new Bad("bad character at " + (i - 1));
        }
        if (single != null && !single.offset().isZero() && terms > 1 && !bug("OFFSET_IN_COMPOUND")) throw new Bad(single.name() + " has an offset: only alone");
        if (terms > 1 || (single != null && !single.offset().isZero() && bug("OFFSET_IN_COMPOUND"))) single = (single != null && !single.offset().isZero() && !bug("OFFSET_IN_COMPOUND")) ? single : null;
        return new Parsed(f, dim, single);
    }
    static Q offsetOf(Parsed p) { return p.single() == null ? Q.of(0) : p.single().offset(); }

    // ---------- a strict number: -12.5, 7, 3/4 ----------
    static Q number(String s) throws Bad {
        int i = 0; boolean neg = s.startsWith("-"); if (neg) i = 1;
        int slash = s.indexOf('/');
        if (slash >= 0) { long a = digits(s.substring(i, slash)), b = digits(s.substring(slash + 1)); if (b == 0) throw new Bad("zero denominator"); return Q.of(neg ? -a : a, b); }
        int dot = s.indexOf('.');
        String w = dot < 0 ? s.substring(i) : s.substring(i, dot), fr = dot < 0 ? "" : s.substring(dot + 1);
        if (dot >= 0 && fr.isEmpty()) throw new Bad("bad number " + s);
        long whole = digits(w), frac = fr.isEmpty() ? 0 : digits(fr), p = 1;
        for (int k = 0; k < fr.length(); k++) p = Math.multiplyExact(p, 10);
        long n = Math.addExact(Math.multiplyExact(whole, p), frac); return Q.of(neg ? -n : n, p);
    }
    static long digits(String s) throws Bad {
        if (s.isEmpty() || s.length() > 15) throw new Bad("bad number");
        long v = 0; for (char c : s.toCharArray()) { if (c < '0' || c > '9') throw new Bad("bad number"); v = v * 10 + (c - '0'); } return v;
    }

    // ---------- the API ----------
    static Q convertQ(Q v, String from, String to) throws Bad {
        Parsed a = parse(from), b = parse(to);
        if (!a.dim().equals(b.dim()) && !bug("NO_DIM_CHECK")) throw new Bad("dimension mismatch: " + a.dim() + " vs " + b.dim());
        Q si = v.times(a.factor()).plus(offsetOf(a));
        return si.minus(offsetOf(b)).div(b.factor());
    }
    static String convert(String v, String from, String to) {
        try { Q q = convertQ(number(v), from, to); return q + " ~ " + q.dec(); }
        catch (Bad e) { return "error: " + e.getMessage(); }
        catch (ArithmeticException e) { return "error: overflow"; }
    }

    // ---------- hand-made rows: value, from, to, expected ----------
    static String[][] ROWS() { return new String[][] {
        {"1", "in", "cm", "127/50 ~ 2.54"}, {"1", "mi", "km", "25146/15625 ~ 1.609344"}, {"1", "ft", "m", "381/1250 ~ 0.3048"},
        {"1", "lb", "g", "45359237/100000 ~ 453.59237"}, {"16", "oz", "lb", "1 ~ 1"}, {"1", "min", "s", "60 ~ 60"}, {"90", "km/h", "m/s", "25 ~ 25"},
        {"100", "degC", "degF", "212 ~ 212"}, {"-40", "degC", "degF", "-40 ~ -40"}, {"0", "K", "degF", "-45967/100 ~ -459.67"}, {"0", "degC", "K", "5463/20 ~ 273.15"},
        {"98.6", "degF", "degC", "37 ~ 37"}, {"1", "acre", "cent", "100 ~ 100"}, {"1", "ground", "m^2", "3483864/15625 ~ 222.967296"}, {"1", "ha", "acre", "390625000/158080329 ~ 2.471054"},
        {"1", "kW*h", "kJ", "3600 ~ 3600"}, {"1", "N", "kg*m/s^2", "1 ~ 1"}, {"1", "m/s*s", "m", "1 ~ 1"}, {"1", "1/s", "s^-1", "1 ~ 1"},
        {"1", "L", "cm^3", "1000 ~ 1000"}, {"1", "m", "s", "error: dimension mismatch: [L=1] vs [T=1]"}, {"1", "degC/min", "K/s", "error: degC has an offset: only alone"},
        {"1", "degC^2", "K^2", "error: degC has an offset: only alone"}, {"1", "mi^9", "mm^9", "error: overflow"}, {"1", "kmin", "s", "error: unknown unit kmin"},
        {"1", "m**s", "m*s", "error: empty term at 2"}, {"1", "s^0", "s", "error: bad exponent at 2"}, {"1.", "m", "m", "error: bad number 1."}, {"1/0", "m", "m", "error: zero denominator"},
        {"2.5", "t", "kg", "2500 ~ 2500"}, {"1", "kg*m^2/s^2", "J", "1 ~ 1"}, {"3/4", "h", "min", "45 ~ 45"},
    }; }

    // ---------- random same-dimension pairs ----------
    static final String[][] CLASSES = {{"m", "km", "cm", "mm", "in", "ft", "yd", "mi"}, {"g", "kg", "mg", "t", "lb", "oz"}, {"s", "ms", "min", "h", "d"},
        {"L", "mL"}, {"ha", "acre", "cent", "ground"}, {"N", "kN"}, {"J", "kJ"}, {"W", "kW"}};
    record Term(int cls, String u, int e) {}
    static List<Term> terms(Random r) {
        List<Term> t = new ArrayList<>(); int k = 1 + r.nextInt(3); Set<Integer> used = new HashSet<>();
        while (t.size() < k) { int c = r.nextInt(CLASSES.length); if (!used.add(c)) continue; int e; do e = r.nextInt(5) - 2; while (e == 0); t.add(new Term(c, pick(r, c), e)); }
        return t;
    }
    static String pick(Random r, int c) { return CLASSES[c][r.nextInt(CLASSES[c].length)]; }
    static List<Term> rewrite(Random r, List<Term> t) { List<Term> o = new ArrayList<>(); for (Term x : t) o.add(new Term(x.cls(), pick(r, x.cls()), x.e())); Collections.shuffle(o, r); return o; }
    static String write(Random r, List<Term> t) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < t.size(); i++) { Term x = t.get(i); int e = x.e(); boolean div = i > 0 && e < 0 && r.nextBoolean();
            if (i > 0) b.append(div ? '/' : '*'); if (div) e = -e;
            b.append(x.u()); if (e != 1 || r.nextInt(4) == 0) b.append('^').append(e); }
        return b.toString();
    }
    static String value(Random r) {
        switch (r.nextInt(3)) {
            case 0: return (r.nextBoolean() ? "-" : "") + r.nextInt(100000);
            case 1: { StringBuilder f = new StringBuilder(); int k = 1 + r.nextInt(4); for (int i = 0; i < k; i++) f.append((char) ('0' + r.nextInt(10)));
                      return (r.nextInt(4) == 0 ? "-" : "") + r.nextInt(10000) + "." + f; }
            default: return r.nextInt(1000) + "/" + (1 + r.nextInt(999));
        }
    }

    // the checks the planted bugs must fail: hand rows, exact round trips, a->b->c = a->c, temperatures
    static long quick(int n, int[] cnt) {
        long fails = 0;
        for (String[] row : ROWS()) if (!convert(row[0], row[1], row[2]).equals(row[3])) fails++;
        Random r = new Random(127);
        for (int i = 0; i < n; i++) {
            List<Term> t = terms(r); String a = write(r, t), b = write(r, rewrite(r, t)), c = write(r, rewrite(r, t)); String vs = value(r);
            try { Q v = number(vs), ab = convertQ(v, a, b), aba = convertQ(ab, b, a), abc = convertQ(ab, b, c), ac = convertQ(v, a, c);
                if (!aba.equals(v)) fails++; if (!abc.equals(ac)) fails++;
                double dv = v.dbl() * parse(a).factor().dbl() / parse(b).factor().dbl();
                if (Math.abs(dv - ab.dbl()) > 1e-9 * Math.max(1e-300, Math.abs(ab.dbl()))) fails++;
                if (cnt != null) cnt[0]++;
            } catch (ArithmeticException e) { if (cnt != null) cnt[1]++; }
              catch (Bad e) { fails++; }
        }
        String[] tu = {"degC", "degF", "K"};
        for (int i = 0; i < n / 10; i++) { String vs = value(r), a = tu[r.nextInt(3)], b = tu[r.nextInt(3)], c = tu[r.nextInt(3)];
            try { Q v = number(vs), ab = convertQ(v, a, b); if (!convertQ(ab, b, a).equals(v) || !convertQ(ab, b, c).equals(convertQ(v, a, c))) fails++; if (cnt != null) cnt[2]++; }
            catch (Exception e) { fails++; } }
        return fails;
    }

    public static void main(String[] args) throws Exception {
        table(); long fails = 0;
        System.out.println("== 1. The table: every unit in SI base units, exactly ==");
        for (U u : UNITS.values()) System.out.printf("  %-6s = %-35s %-14s %s%s%n", u.name(), u.factor() + (u.factor().d() == 1 ? "" : " ~ " + u.factor().dec()), u.dim(),
                u.offset().isZero() ? "" : "+ " + u.offset() + " (" + u.offset().dec() + ")", u.prefixable() ? "  prefixes k c m u" : "");

        System.out.println("\n== 2. Hand-made rows: expected vs got ==");
        for (String[] row : ROWS()) { String got = convert(row[0], row[1], row[2]); boolean ok = got.equals(row[3]); if (!ok) fails++;
            System.out.printf("  %-4s %-8s %-11s -> %-9s = %s%n", ok ? "ok" : "FAIL", row[0], row[1], row[2], got); }

        System.out.println("\n== 3. 20,000 random pairs with the same dimension (1-3 terms, exponents -2..2), and 2,000 temperatures ==");
        int[] cnt = new int[3]; long q = quick(20000, cnt); fails += q;
        System.out.printf("  converted exactly: %,d; refused as overflow (a number past 64 bits): %,d; temperature triples: %,d%n", cnt[0], cnt[1], cnt[2]);
        System.out.println("  checks: a->b->a gives back the exact value, a->b->c = a->c exactly, and a->b within 1e-9 of plain double arithmetic; failed: " + q);

        System.out.println("\n== 4. The number reader vs java.math.BigDecimal, 5,000 random decimals ==");
        Random r = new Random(4); int same = 0;
        for (int i = 0; i < 5000; i++) { String s = value(r); if (s.contains("/")) s = s.replace('/', '.'); Q v = number(s); BigDecimal b = new BigDecimal(s);
            if (BigInteger.valueOf(v.n()).multiply(BigInteger.TEN.pow(b.scale())).equals(b.unscaledValue().multiply(BigInteger.valueOf(v.d())))) same++; else fails++; }
        System.out.println("  equal as exact fractions: " + same + " of 5000");

        System.out.println("\n== 5. Why fractions: the same conversions in double ==");
        System.out.println("  36.6 degC -> degF in double: " + (36.6 * 9 / 5 + 32) + "; with fractions: " + convert("36.6", "degC", "degF"));
        System.out.println("  3 ft -> m in double: " + (3 * 0.3048) + "; with fractions: " + convert("3", "ft", "m"));
        System.out.println("  1 m -> ft -> m in double: " + (1 / 0.3048 * 0.3048) + "; with fractions: " + convertQ(convertQ(Q.of(1), "m", "ft"), "ft", "m"));

        System.out.println("\n== checks failed in sections 2-4: " + fails + " ==");
        if (args.length > 0) try (PrintWriter w = new PrintWriter(args[0])) {
            for (String[] row : ROWS()) w.println(row[0] + "\t" + row[1] + "\t" + row[2] + "\t" + convert(row[0], row[1], row[2]));
            Random g = new Random(12700);
            for (int i = 0; i < 20000; i++) { List<Term> t = terms(g); String a = write(g, t), b = g.nextInt(10) == 0 ? write(g, terms(g)) : write(g, rewrite(g, t)), v = value(g);
                w.println(v + "\t" + a + "\t" + b + "\t" + convert(v, a, b)); }
        }
        System.out.println("\n== 6. Planted bugs (each must fail a hand row, a round trip, a path check or the double comparison) ==");
        String[] bugs = {"NOT_REDUCED", "OVERFLOW_SILENT", "DIV_TO_END", "PREFIX_FIRST", "F_OFFSET_459", "C_OFFSET_273", "INCH_0_025", "OFFSET_IN_COMPOUND", "NO_DIM_CHECK", "NEG_EXPONENT_DROPPED"};
        int caught = 0;
        for (String b : bugs) { BUG = b; table(); long n = quick(2000, null); BUG = ""; table(); if (n > 0) caught++; System.out.printf("  %-22s failed checks: %,d%s%n", b, n, n > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("  caught " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. The table: every unit in SI base units, exactly ==
  m      = 1                                   [L=1]            prefixes k c m u
  g      = 1/1000 ~ 0.001                      [M=1]            prefixes k c m u
  s      = 1                                   [T=1]            prefixes k c m u
  K      = 1                                   [K=1]          
  in     = 127/5000 ~ 0.0254                   [L=1]          
  ft     = 381/1250 ~ 0.3048                   [L=1]          
  yd     = 1143/1250 ~ 0.9144                  [L=1]          
  mi     = 201168/125 ~ 1609.344               [L=1]          
  t      = 1000                                [M=1]            prefixes k c m u
  lb     = 45359237/100000000 ~ 0.453592       [M=1]          
  oz     = 45359237/1600000000 ~ 0.02835       [M=1]          
  min    = 60                                  [T=1]          
  h      = 3600                                [T=1]          
  d      = 86400                               [T=1]          
  degC   = 1                                   [K=1]          + 5463/20 (273.15)
  degF   = 5/9 ~ 0.555556                      [K=1]          + 45967/180 (255.372222)
  L      = 1/1000 ~ 0.001                      [L=3]            prefixes k c m u
  ha     = 10000                               [L=2]          
  acre   = 316160658/78125 ~ 4046.856422       [L=2]          
  cent   = 158080329/3906250 ~ 40.468564       [L=2]          
  ground = 3483864/15625 ~ 222.967296          [L=2]          
  N      = 1                                   [L=1,M=1,T=-2]   prefixes k c m u
  J      = 1                                   [L=2,M=1,T=-2]   prefixes k c m u
  W      = 1                                   [L=2,M=1,T=-3]   prefixes k c m u

== 2. Hand-made rows: expected vs got ==
  ok   1        in          -> cm        = 127/50 ~ 2.54
  ok   1        mi          -> km        = 25146/15625 ~ 1.609344
  ok   1        ft          -> m         = 381/1250 ~ 0.3048
  ok   1        lb          -> g         = 45359237/100000 ~ 453.59237
  ok   16       oz          -> lb        = 1 ~ 1
  ok   1        min         -> s         = 60 ~ 60
  ok   90       km/h        -> m/s       = 25 ~ 25
  ok   100      degC        -> degF      = 212 ~ 212
  ok   -40      degC        -> degF      = -40 ~ -40
  ok   0        K           -> degF      = -45967/100 ~ -459.67
  ok   0        degC        -> K         = 5463/20 ~ 273.15
  ok   98.6     degF        -> degC      = 37 ~ 37
  ok   1        acre        -> cent      = 100 ~ 100
  ok   1        ground      -> m^2       = 3483864/15625 ~ 222.967296
  ok   1        ha          -> acre      = 390625000/158080329 ~ 2.471054
  ok   1        kW*h        -> kJ        = 3600 ~ 3600
  ok   1        N           -> kg*m/s^2  = 1 ~ 1
  ok   1        m/s*s       -> m         = 1 ~ 1
  ok   1        1/s         -> s^-1      = 1 ~ 1
  ok   1        L           -> cm^3      = 1000 ~ 1000
  ok   1        m           -> s         = error: dimension mismatch: [L=1] vs [T=1]
  ok   1        degC/min    -> K/s       = error: degC has an offset: only alone
  ok   1        degC^2      -> K^2       = error: degC has an offset: only alone
  ok   1        mi^9        -> mm^9      = error: overflow
  ok   1        kmin        -> s         = error: unknown unit kmin
  ok   1        m**s        -> m*s       = error: empty term at 2
  ok   1        s^0         -> s         = error: bad exponent at 2
  ok   1.       m           -> m         = error: bad number 1.
  ok   1/0      m           -> m         = error: zero denominator
  ok   2.5      t           -> kg        = 2500 ~ 2500
  ok   1        kg*m^2/s^2  -> J         = 1 ~ 1
  ok   3/4      h           -> min       = 45 ~ 45

== 3. 20,000 random pairs with the same dimension (1-3 terms, exponents -2..2), and 2,000 temperatures ==
  converted exactly: 15,772; refused as overflow (a number past 64 bits): 4,228; temperature triples: 2,000
  checks: a->b->a gives back the exact value, a->b->c = a->c exactly, and a->b within 1e-9 of plain double arithmetic; failed: 0

== 4. The number reader vs java.math.BigDecimal, 5,000 random decimals ==
  equal as exact fractions: 5000 of 5000

== 5. Why fractions: the same conversions in double ==
  36.6 degC -> degF in double: 97.88000000000001; with fractions: 2447/25 ~ 97.88
  3 ft -> m in double: 0.9144000000000001; with fractions: 1143/1250 ~ 0.9144
  1 m -> ft -> m in double: 0.9999999999999999; with fractions: 1

== checks failed in sections 2-4: 0 ==

== 6. Planted bugs (each must fail a hand row, a round trip, a path check or the double comparison) ==
  NOT_REDUCED            failed checks: 677
  OVERFLOW_SILENT        failed checks: 855
  DIV_TO_END             failed checks: 206
  PREFIX_FIRST           failed checks: 188
  F_OFFSET_459           failed checks: 4
  C_OFFSET_273           failed checks: 4
  INCH_0_025             failed checks: 5
  OFFSET_IN_COMPOUND     failed checks: 7
  NO_DIM_CHECK           failed checks: 1
  NEG_EXPONENT_DROPPED   failed checks: 656
  caught 10 of 10
```

**What the output shows:**
- **Section 1:** the table in base units. The **acre is 316160658/78125 m²** (4,046.856422…), a cent is a hundredth of that, a ground is 3483864/15625 m² (222.967296 exactly). Every value is an exact fraction.
- **Section 2:** 32 hand-made rows, each exactly as expected, including 8 kinds of error in 9 rows.
- **Section 3:** of 20,000 random conversions, 15,772 were done exactly; **4,228 were refused as overflow** somewhere in the four conversions of the check (for example `oz^-2*lb^2…`: the ounce's denominator 1,600,000,000 squared is 2.56 × 10¹⁸, already more than a quarter of the 64-bit limit, so one more factor overflows). None of the exact ones failed any check.
- **Section 4:** the number reader agrees with `BigDecimal` on 5,000 decimals.
- **Section 5:** the reason for fractions, in three lines.
- **Section 6, the planted bugs, and what they teach:**
  - `NOT_REDUCED`, `OVERFLOW_SILENT`, `DIV_TO_END`, `PREFIX_FIRST` and `NEG_EXPONENT_DROPPED` fail hundreds of checks: they break round trips or the double comparison.
  - `INCH_0_025` (an inch of 0.025 m) fails only **5** checks, `F_OFFSET_459` and `C_OFFSET_273` only **4**, `OFFSET_IN_COMPOUND` 7 and `NO_DIM_CHECK` **1**. **A wrong constant is used the same way in both directions**, so a → b → a still gives back the start value, and the double comparison uses the same wrong constant. Only rows checked against **published values** (1 in = 2.54 cm, 100 °C = 212 °F, −40 °C = −40 °F) catch them. A unit library needs those rows for every unit, not only round trips.

**The independent Python check** (run on the dump of the same run):

```python
# Independent check of UnitLab's dump: Python's fractions.Fraction, its own unit table (from the decimal definitions), its own parser and rounding.
import sys, random
from fractions import Fraction as F
yd, ft, lb = F('0.9144'), F('0.3048'), F('0.45359237')
L1, M1, T1, K1 = (1, 0, 0, 0), (0, 1, 0, 0), (0, 0, 1, 0), (0, 0, 0, 1)
U = {'m': (F(1), L1, 0, True), 'g': (F('0.001'), M1, 0, True), 's': (F(1), T1, 0, True), 'K': (F(1), K1, 0, False),
     'in': (F('0.0254'), L1, 0, False), 'ft': (ft, L1, 0, False), 'yd': (yd, L1, 0, False), 'mi': (F('1609.344'), L1, 0, False),
     't': (F(1000), M1, 0, True), 'lb': (lb, M1, 0, False), 'oz': (lb / 16, M1, 0, False), 'min': (F(60), T1, 0, False), 'h': (F(3600), T1, 0, False), 'd': (F(86400), T1, 0, False),
     'degC': (F(1), K1, F('273.15'), False), 'degF': (F(5, 9), K1, F('459.67') * F(5, 9), False), 'L': (F('0.001'), (3, 0, 0, 0), 0, True),
     'ha': (F(10000), (2, 0, 0, 0), 0, False), 'acre': (4840 * yd * yd, (2, 0, 0, 0), 0, False), 'cent': (F(4840, 100) * yd * yd, (2, 0, 0, 0), 0, False),
     'ground': (2400 * ft * ft, (2, 0, 0, 0), 0, False), 'N': (F(1), (1, 1, -2, 0), 0, True), 'J': (F(1), (2, 1, -2, 0), 0, True), 'W': (F(1), (2, 1, -3, 0), 0, True)}
P = {'k': F(1000), 'c': F(1, 100), 'm': F(1, 1000), 'u': F(1, 10 ** 6)}
class Bad(Exception): pass
def unit(n):
    if n in U: return U[n]
    if len(n) > 1 and n[0] in P and n[1:] in U and U[n[1:]][3]: f, d, o, _ = U[n[1:]]; return (P[n[0]] * f, d, o, False)
    raise Bad('unknown unit ' + n)
def parse(s):
    f, dim, i, terms, sign, offs = F(1), [0, 0, 0, 0], 0, [], 1, []
    letters = set('abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ')
    while True:
        st = i
        while i < len(s) and s[i] in letters: i += 1
        name, e = s[st:i], 1
        if not name:
            if i < len(s) and s[i] == '1' and not terms: i += 1; name = '1'
            else: raise Bad(f'empty term at {st}')
        if i < len(s) and s[i] == '^':
            i += 1; neg = i < len(s) and s[i] == '-'; i += neg
            if i >= len(s) or s[i] not in '123456789': raise Bad(f'bad exponent at {i}')
            e = int(s[i]) * (-1 if neg else 1); i += 1
        if name != '1':
            uf, ud, uo, _ = unit(name); f *= uf ** (sign * e); dim = [a + sign * e * b for a, b in zip(dim, ud)]
            if uo: offs.append((name, e, len(terms), sign))
        terms.append(name)
        if i == len(s): break
        c = s[i]; i += 1
        if c == '*': sign = 1
        elif c == '/': sign = -1
        else: raise Bad(f'bad character at {i - 1}')
        for (n, e, k, sg) in offs:
            if k > 0 or e != 1 or sg < 0: raise Bad(n + ' has an offset: only alone')
    for (n, e, k, sg) in offs:
        if len(terms) > 1 or e != 1 or sg < 0: raise Bad(n + ' has an offset: only alone')
    return f, tuple(dim), (unit(offs[0][0])[2] if offs else 0)
def dims(d): return '[' + ','.join(f'{s}={v}' for s, v in zip('LMTK', d) if v) + ']'
def digits(s):
    if not s or len(s) > 15 or any(c not in '0123456789' for c in s): raise Bad('bad number')
    return int(s)
def number(s):
    neg = s[:1] == '-'; body = s[1:] if neg else s
    if '/' in s:
        a, _, b = body.partition('/'); a, b = digits(a), digits(b)
        if b == 0: raise Bad('zero denominator')
        return F(-a if neg else a, b)
    w, dot, fr = body.partition('.')
    if dot and not fr: raise Bad('bad number ' + s)
    v = F(digits(w)) + (F(digits(fr), 10 ** len(fr)) if fr else 0)
    return -v if neg else v
def dec(q):
    n = q.numerator * 10 ** 6; d = q.denominator; k, r = divmod(n, d)          # floor division, then half-even by hand
    if 2 * r > d or (2 * r == d and k % 2): k += 1
    sgn = '-' if k < 0 else ''; k = abs(k); t = f'{k // 10 ** 6}.{k % 10 ** 6:06d}'.rstrip('0').rstrip('.')
    return sgn + t if t != '0' else '0'
def frac(q): return str(q.numerator) if q.denominator == 1 else f'{q.numerator}/{q.denominator}'
def answer(v, a, b):
    try:
        x = number(v); fa, da, oa = parse(a); fb, db, ob = parse(b)
        if da != db: raise Bad(f'dimension mismatch: {dims(da)} vs {dims(db)}')
        q = ((x * fa + oa) - ob) / fb; return f'{frac(q)} ~ {dec(q)}', q
    except Bad as e: return 'error: ' + str(e), None
def run(lines, quiet=False):
    differ = n = over = big = 0
    for ln in lines:
        v, a, b, java = ln.split('\t'); py, q = answer(v, a, b); n += 1
        if java == 'error: overflow':
            over += 1; big += q is not None and max(abs(q.numerator), q.denominator) >= 2 ** 63; continue
        if py != java:
            differ += 1
            if differ <= 3 and not quiet: print('  differ:', v, a, b, '| java', java, '| python', py)
    return n, differ, over, big
lines = open(sys.argv[1]).read().splitlines()
n, differ, over, big = run(lines)
print(f'lines: {n:,} (32 hand rows + 20,000 random); compared: {n - over:,} (of them {sum("dimension mismatch" in l for l in lines)} dimension mismatches), differ: {differ}')
print(f'Java refused {over:,} as overflow; Python computed all of them exactly; in {big:,} the exact answer itself needs more than 64 bits, the rest overflowed on the way')
rnd = random.Random(5); bad = list(lines); idx = rnd.sample([i for i, l in enumerate(lines) if not l.endswith('error: overflow')], 100)
for i in idx: bad[i] = bad[i] + 'x'
print('test of the test (100 Java answers changed in a copy): differ', run(bad, True)[1])
```

Real output:

```text
lines: 20,032 (32 hand rows + 20,000 random); compared: 16,829 (of them 1814 dimension mismatches), differ: 0
Java refused 3,203 as overflow; Python computed all of them exactly; in 1,671 the exact answer itself needs more than 64 bits, the rest overflowed on the way
test of the test (100 Java answers changed in a copy): differ 100
```

- The dump has 20,000 random conversions, 1 in 10 of them between **different** dimensions, so the error text is compared too.
- **3,203 overflowed in Java.** Python (whose integers never overflow) computed them all: **1,671** have an answer that itself needs more than 64 bits, and **1,532** only overflowed **on the way** (the factor of `oz^2` is huge before it is divided by the factor of `lb^2`). Section 11 gives two fixes.

## 8. How the built-in pieces work inside
```java
import java.math.*;
// The JDK pieces under today's library, and their traps (JDK 21)
public class BuiltIns {
    public static void main(String[] a) {
        long big = 10_000_000_000L;
        System.out.println("(1) 10^10 * 10^10 with *: " + big * big + "; with Math.multiplyExact: " + attempt(() -> Math.multiplyExact(big, big)));
        System.out.println("(2) Math.abs(Long.MIN_VALUE) = " + Math.abs(Long.MIN_VALUE) + "; Math.absExact: " + attempt(() -> Math.absExact(Long.MIN_VALUE)));
        System.out.println("(3) -7 / 2 = " + (-7 / 2) + ", -7 % 2 = " + (-7 % 2) + "; Math.floorDiv(-7, 2) = " + Math.floorDiv(-7, 2) + " (so a gcd must work on absolute values)");
        System.out.println("(4) new BigDecimal(0.1) = " + new BigDecimal(0.1));
        System.out.println("    BigDecimal.valueOf(0.1) = " + BigDecimal.valueOf(0.1) + ", new BigDecimal(\"0.1\") = " + new BigDecimal("0.1"));
        System.out.println("(5) 1/3 as BigDecimal without a scale: " + attempt(() -> BigDecimal.ONE.divide(BigDecimal.valueOf(3))) + "; with scale 6 HALF_EVEN: " + BigDecimal.ONE.divide(BigDecimal.valueOf(3), 6, RoundingMode.HALF_EVEN));
        System.out.println("(6) 100.000000 stripTrailingZeros: toString " + new BigDecimal("100.000000").stripTrailingZeros() + ", toPlainString " + new BigDecimal("100.000000").stripTrailingZeros().toPlainString());
        System.out.println("(7) 2.0 equals 2.00: " + new BigDecimal("2.0").equals(new BigDecimal("2.00")) + "; compareTo: " + new BigDecimal("2.0").compareTo(new BigDecimal("2.00")));
        System.out.println("(8) micro sign U+00B5 \u00b5 vs Greek mu U+03BC \u03bc: equal " + ("\u00b5".equals("\u03bc")) + "; Character.isLetter both: " + Character.isLetter('\u00b5') + " " + Character.isLetter('\u03bc'));
        System.out.println("(9) 3 * 0.3048 = " + 3 * 0.3048 + "; 0.3048 is stored as " + new BigDecimal(0.3048));
        System.out.println("(10) a record's equals compares fields: new Q(1, 2) equals new Q(2, 4)? " + new Q(1, 2).equals(new Q(2, 4)) + " (so a fraction must be stored reduced)");
    }
    record Q(long n, long d) {}
    static String attempt(java.util.function.Supplier<Object> s) { try { return String.valueOf(s.get()); } catch (ArithmeticException e) { return "ArithmeticException: " + e.getMessage(); } }
}
```

Real output (JDK 21):

```text
(1) 10^10 * 10^10 with *: 7766279631452241920; with Math.multiplyExact: ArithmeticException: long overflow
(2) Math.abs(Long.MIN_VALUE) = -9223372036854775808; Math.absExact: ArithmeticException: Overflow to represent absolute value of Long.MIN_VALUE
(3) -7 / 2 = -3, -7 % 2 = -1; Math.floorDiv(-7, 2) = -4 (so a gcd must work on absolute values)
(4) new BigDecimal(0.1) = 0.1000000000000000055511151231257827021181583404541015625
    BigDecimal.valueOf(0.1) = 0.1, new BigDecimal("0.1") = 0.1
(5) 1/3 as BigDecimal without a scale: ArithmeticException: Non-terminating decimal expansion; no exact representable decimal result.; with scale 6 HALF_EVEN: 0.333333
(6) 100.000000 stripTrailingZeros: toString 1E+2, toPlainString 100
(7) 2.0 equals 2.00: false; compareTo: 0
(8) micro sign U+00B5 µ vs Greek mu U+03BC μ: equal false; Character.isLetter both: true true
(9) 3 * 0.3048 = 0.9144000000000001; 0.3048 is stored as 0.304800000000000015365486660812166519463062286376953125
(10) a record's equals compares fields: new Q(1, 2) equals new Q(2, 4)? false (so a fraction must be stored reduced)
```

- **(1)** `*` on `long` wraps silently: 10²⁰ became 7,766,279,631,452,241,920. `Math.multiplyExact` checks and throws (how it checks is [Backend Day 121](../backend/day-121-how-math-addexact-multiplyexact-floordiv-and-floormod-work-inside.md)).
- **(2)** `Math.abs(Long.MIN_VALUE)` is still negative, because +2⁶³ doesn't fit. The lab's `gcd` uses `Math.absExact`, so that one value throws instead of giving a negative gcd.
- **(3)** `/` and `%` round toward zero, so −7 % 2 = −1. A gcd loop with negative numbers can return a negative gcd; working on absolute values avoids it.
- **(4)** `new BigDecimal(0.1)` shows the `double` that 0.1 really is. `BigDecimal.valueOf(0.1)` goes through `Double.toString` and gives 0.1. Text in, `new BigDecimal("0.1")`, is the safe way; the lab reads text straight into a fraction.
- **(5)** `BigDecimal` division without a scale throws on 1/3. The lab only uses `BigDecimal` for **display**, with scale 6 and `HALF_EVEN`.
- **(6)** `stripTrailingZeros()` on 100.000000 gives `1E+2` with `toString`; `toPlainString` gives `100`. The lab uses `toPlainString`.
- **(7)** `BigDecimal.equals` compares the scale too (2.0 ≠ 2.00); `compareTo` compares the value. More in [Backend Day 94](../backend/day-94-how-biginteger-and-bigdecimal-work-inside.md).
- **(8)** There are **two** characters that look like µ: the micro sign U+00B5 and the Greek small mu U+03BC. Both are letters to Java. A table keyed by one misses the other. The lab uses ASCII `u` and rejects any letter ≥ 128.
- **(9)** 0.3048 is stored as 0.304800000000000015…, so 3 × 0.3048 = 0.9144000000000001. Why, in [Backend Day 72](../backend/day-72-floating-point-in-java.md).
- **(10)** A record's `equals` compares fields, so an unreduced 2/4 is not equal to 1/2. That is why `Q.of` always reduces (and the planted bug `NOT_REDUCED` fails 677 checks).

## 9. Dry run
**98.6 °F to °C:**
1. Number: `98.6` → whole 98, fraction "6" → 986/10 → reduced **493/5**.
2. To kelvin: 493/5 × 5/9 = 493/9 (cross-reduce: the 5s cancel). Plus 45967/180: 493/9 = 9860/180, total 55827/180 = **6203/20** (310.15 K).
3. From kelvin to °C: 6203/20 − 5463/20 = 740/20 = **37**. Divide by the factor 1: `37 ~ 37`.

**Why `-40` °C = `-40` °F:** to kelvin −40 + 5463/20 = 4663/20; to °F: (4663/20 − 45967/180) / (5/9) = (41967/180 − 45967/180) × 9/5 = (−4000/180) × 9/5 = **−40**.

**Parsing `kg*m^2/s^2`:**

| step | term | power | factor so far | dimension so far |
|---|---|---|---|---|
| 1 | `kg` = k + g = 1000 × 1/1000 | +1 | 1 | [M=1] |
| 2 | `m` | +2 | 1 | [L=2,M=1] |
| 3 | `/` then `s` | −2 | 1 | [L=2,M=1,T=−2] |

The same as `J`, so `1 kg*m^2/s^2 = 1 J`.

**Parsing `m/s*s`:** `m` (+1), `/s` (−1), `*s` (+1): [L=1]. With the "everything after `/` is the denominator" reading it would be [L=1,T=−2] and the row would fail.

**Overflow `mi^9 -> mm^9`:** the mile's factor is 201168/125; 201,168⁹ is about 5.4 × 10⁴⁷, far past 2⁶³ ≈ 9.2 × 10¹⁸, so `multiplyExact` throws during `pow`, and the answer is `error: overflow`.

## 10. Sizes and speed, measured
- **The table:** 24 units and 4 prefixes; with prefixes on the 8 that take them, 56 names.
- **How fast `long` fractions run out:** a denominator of 10⁸ (the pound) squared is 10¹⁶, cubed 10²⁴: already too big. **16% of the dumped random conversions overflowed** (3,203 of 20,032), about half of them on the way to an answer that fits.
- **Speed:** not timed. A conversion is a handful of gcds and multiplications per term; the whole run of 100,000-odd conversions takes about a second including JVM start.

## 11. Extensibility: likely follow-ups
1. **No overflow at all:** store `BigInteger` numerator and denominator (slower, but exact for any size). Or keep `long` and fall back to `BigInteger` only when `multiplyExact` throws.
2. **Fewer overflows with `long`:** convert the **factor ratio first** (from-factor / to-factor, which often cancels: lb²/oz² = 256) and multiply the value last.
3. **Temperature differences:** add `dK`, `ddegC`, `ddegF` (factor only, no offset) so `degC/min` can be written as `ddegC/min`.
4. **Units from data:** load the table from a file or database; check each new unit against a published value before accepting it (Section 7 shows round trips can't).
5. **Regional land units:** `bigha@WB`, `bigha@UP`… a unit name plus a region, because the same word means different areas.
6. **More dimensions:** current, amount of substance, luminous intensity, money (with a rate that changes daily, so not in a fixed table).
7. **Typed quantities:** `Quantity add(Quantity other)` that converts `other` to this unit first and refuses different dimensions.

## 12. Common mistakes
1. **Using `double` for the factors.** 3 × 0.3048 = 0.9144000000000001.
2. **Plain `*` on `long`.** `OVERFLOW_SILENT` failed 855 checks with wrapped garbage.
3. **Not reducing fractions,** so equal values compare unequal (`NOT_REDUCED`: 677).
4. **Prefixes before exact names** (`min` as milli-inch: `PREFIX_FIRST`, 188).
5. **Dropping the minus in `s^-2`** (`NEG_EXPONENT_DROPPED`: 656).
6. **Not writing down how `/` binds** (`DIV_TO_END`: 206).
7. **A temperature offset inside a compound unit.**
8. **Rounding 273.15 to 273,** or 459.67 to 459: round trips still pass, only published values catch it.
9. **Testing only round trips.** A wrong constant survives every round trip.
10. **Assuming a land unit means the same everywhere.**

## 13. Every-corner checklist
- [ ] Every factor is an exact fraction from a published definition; each unit has a row checked against a published value.
- [ ] Fractions reduced, sign in the numerator, denominator never 0.
- [ ] `multiplyExact`, `addExact`, `negateExact`, `absExact` everywhere; overflow reported.
- [ ] Exact names before prefixes; one prefix at most; only on prefixable units.
- [ ] `/` binds to the next term only; exponents −9…9, not 0; `1/s` allowed.
- [ ] Offsets only alone with power 1; offset applied going in **and** coming out.
- [ ] Dimension check before any arithmetic; the error names both dimensions.
- [ ] Numbers: optional `-`, digits, optional `.` with digits after it, or `a/b` with b > 0.
- [ ] Display rounding is separate from the exact value (scale 6, half-even, plain string).

## 14. Interview questions with answers
1. **Why not `double`?** Unit definitions are decimal; `double` is binary and can't hold 0.3048 or 0.1 exactly. Fractions keep conversions exact and reversible.
2. **How do you stop `m + s`?** Every quantity carries a dimension vector; adding or converting checks the vectors are equal.
3. **How do you represent km/h?** Factor 1000/3600 = 5/18 to base, dimension [L=1,T=−1].
4. **Why is temperature special?** °C and °F have offsets: 0 °C ≠ 0 K. So converting is multiply-then-add, and a temperature **difference** converts without the offset.
5. **What happens when a fraction gets too big?** With `long`, `multiplyExact` throws and the library reports it; with `BigInteger`, nothing overflows but it is slower.
6. **How would you test it?** Published values for every unit (round trips can't catch a wrong constant), round trips, path independence (a → b → c = a → c), comparison with `double` within a tolerance, and an independent implementation.
7. **How do prefixes interact with names?** Exact names win (`min`, `mi`, `ha`), then one prefix on a unit that accepts prefixes.
8. **What does `a/b*c` mean?** Whatever you write down; this lab reads left to right, (a/b) × c, like arithmetic.
9. **How do you add a unit without code?** A table row: name, factor as a fraction, dimension, offset, prefixable.
10. **Equality of fractions?** Reduce on creation, then compare fields (or cross-multiply with exact arithmetic).

## 15. Scenario-based questions
1. **"A recipe app shows 0.9144000000000001 m."** Factors in `double`; switch to fractions or `BigDecimal` from text, and round only for display.
2. **"Our land-records app gives a different area than the registrar."** Check which cent, ground or bigha the region uses; keep the region in the unit name; compare with the registrar's published conversions.
3. **"A dashboard shows the temperature rise as 274 °C per minute."** An offset was applied to a difference. Use a delta unit.
4. **"After a refactor, inch conversions are slightly off but all tests pass."** The tests are round trips; add rows against published values (1 in = 2.54 cm).
5. **"Some scientific conversions say 'overflow'."** `long` fractions; either convert the factor ratio first or switch to `BigInteger`.

## 16. Quick revision
- A unit = factor (exact fraction) + dimension (powers of L, M, T, K) + offset (°C, °F only).
- Convert: same dimension → value × from.factor + from.offset → minus to.offset, divided by to.factor.
- Fractions: reduced, sign on top, cross-reduce, `*Exact` everywhere, overflow is an error.
- Names: exact first, then one prefix on a prefixable unit. `/` binds to the next term. Offsets only alone.
- Test against published values; round trips can't see a wrong constant.
- Related: money with `BigDecimal` in [Backend Day 42](../backend/day-42-money-bigdecimal-rounding.md); `double` in [Backend Day 72](../backend/day-72-floating-point-in-java.md); `BigInteger`/`BigDecimal` inside in [Backend Day 94](../backend/day-94-how-biginteger-and-bigdecimal-work-inside.md); `Math.*Exact` in [Backend Day 121](../backend/day-121-how-math-addexact-multiplyexact-floordiv-and-floormod-work-inside.md); a strict text-to-number parser in [Low-Level Design Day 125](day-125-amount-in-words-indian-and-international-scales.md).

**Practice:** [day-127-practice-problems.md](day-127-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.
