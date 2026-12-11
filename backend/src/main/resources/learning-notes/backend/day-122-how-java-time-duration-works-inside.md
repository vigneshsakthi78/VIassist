# Backend Day 122: How `java.time.Duration` Works Inside (a `Duration` is just **two numbers**: `seconds`, any `long`, and `nanos`, always **0 to 999,999,999**. So −0.5 s is stored as **−1 s + 0.5 s**, and that one rule explains almost every surprise: `toSeconds()` of −0.5 s is −1, `toSecondsPart()` is −1 while `toMillisPart()` is 500, and `toString()` has to add 1 back to print `PT-0.5S`. Every factory normalises with `floorDiv` / `floorMod` (Day 121); `plus` and `toMillis` use the exact methods, so overflow throws instead of wrapping; `multipliedBy` and `dividedBy` go through `BigDecimal`, which makes them 12–21× slower than `plus` on this box; and `parse` is one regular expression with a few rules on top. Reading the source and testing 394,080 calls also turned up three quirks: `truncatedTo` rounds **away** from zero at whole negative days, `"P1Dt"` parses while `"P1DT"` doesn't, and `plus` can throw near `Long.MIN_VALUE` although the answer fits)

**Goal:**
- Know every line that matters in `java.time.Duration` (JDK 21): the two fields, `ofSeconds(s, nanoAdjustment)`, `ofMillis`, `ofNanos`, `plus`, `negated`, `abs`, `multipliedBy`, `dividedBy`, `toMillis`, `toNanos`, `toMinutes`, the `to…Part` methods, `compareTo`, `truncatedTo`, `toString` and `parse`.
- Know the traps: −0.5 s is `seconds = -1, nanos = 500,000,000`; `toMinutes()` of −59.5 s is **−1** but `toMillis() / 60,000` is 0; `ofNanos(Long.MIN_VALUE).toNanos()` only works because of a "+1 second, −1e9 nanos" step; `toString()` puts a minus sign on **every** field (`PT-1M-30.5S`); `parse` takes `PT1,5S` and `pt1h` but not `P1W` or 10 fraction digits; `negated()` of `Long.MIN_VALUE` seconds throws.
- Know the costs on this box: `plus` takes 4.33–6.96 ns, `multipliedBy` 78–90 ns, `toString` 42–47 ns and `parse` 207–312 ns, against about 2 ns for plain `long` nanoseconds.
- Ready for: "How is a Duration stored?", "Why is `Duration.ofMillis(-500).getSeconds()` −1?", "Is `Duration` safe to use for timeouts and money-like sums?", "What's the difference between `toMinutes()` and `toMinutesPart()`?".

**Run:** `javac DurLab.java && java DurLab` on JDK 21 (about 7 s: how values are stored, `toString` and `parse` corners, the negative-duration traps, three quirks, then a grid of tricky values and 20,000 random rounds through 19 operations three ways, then 10 planted bugs each re-running all of it). The timed part: `javac DurTimed.java && java DurTimed` (about 20 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** I **read the JDK 21 source** of `java/time/Duration.java` from this JDK's own `lib/src.zip` (the exact version that ran the tests). Section 1 quotes it (comments removed). Anything about other versions, other languages, Spring Boot and ISO-8601 beyond what the code accepts is **from memory**.
- **My rebuilt version** (record `D` in the lab) copies that logic line for line. Every operation runs three ways: mine, the real `Duration`, and a **truth** computed from one `BigInteger`: the total number of nanoseconds, T = seconds × 10⁹ + nanos. The truth knows nothing about fields or normalising: "overflow" means the floor of T / 10⁹ is outside a `long`; `toMillis` is T / 10⁶ toward zero; `toString` writes the hours, minutes and seconds of |T| with the sign on each field.
- The checks: a **grid** (22 tricky second values × 8 nano values; pairs of them for `plus` and `compareTo`; 11 multipliers and divisors including 0, ±1, `Long.MIN_VALUE` and `Long.MAX_VALUE`), then **20,000 random rounds** (one call of each operation, plus one random, often damaged, text for `parse`): **394,080 calls**. Mine and the JDK agreed on all of them, and the JDK agreed with the truth on all of them except the quirks below, which the lab counts separately and explains one by one.
- `DurLab` printed the same output on 6 runs (md5 `17b4e011`), and the pasted output is a 7th. `DurTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **Checked by a separate program:** `java DurLab FILE` dumps every call with the JDK's answer. `xcheck.py` (Python 3.13.5) recomputes all 394,080 with Python integers and its own **hand-written parser with no regular expression** (section 3). To make sure it can disagree, it counts what changes if each quirk were "fixed": 98 parse answers, 475 truncations and 4 sums, exactly the lab's counts.
- **What I changed after a run, disclosed:**
  - My first rebuild of `parse` rejected **every** empty `T` section. 98 of the 20,000 random texts then differed from the JDK, all of the form `P28Dt`. Reading the source again: the JDK's `charMatch` compares with `'T'` **exactly**, while the pattern itself is case-insensitive. So `P1DT` is rejected and `P1Dt` gives 24 hours. I copied `charMatch`; now 0 differ. It is a real JDK quirk, and the lab now prints it.
  - The first run also showed **4** `plus` calls where the JDK threw although the true sum fits, for example (−1 s + 999,999,999 ns) + (`Long.MIN_VALUE` s + 123,456,789 ns). `plus` adds the two seconds fields with `addExact` **before** it carries the nanos, and −1 + `Long.MIN_VALUE` overflows. The lab now counts these as quirks, and checks that every one has seconds + seconds outside a `long`.
  - The `truncatedTo` quirk was found while reading the source (section 1), and confirmed with a scratch program before I wrote the lab. The demo heading first said "two quirks" while listing three. Fixed.
  - **Weak spots, kept:** `TONANOS_NO_ADJUST` is caught by 177 calls (only seconds near −9,223,372,037, where × 10⁹ overflows but the total fits), and `COMPARE_SECONDS_ONLY` by 233 (only pairs with equal seconds).

**What you'll be able to do after this:**
- Explain how a `Duration` is stored and predict `getSeconds`, `getNano`, `toSeconds`, `toMillis`, the parts and `toString` for any negative value.
- Read and write ISO-8601 durations exactly as Java does, including the odd ones.
- Choose between `Duration` and plain `long` nanoseconds, and avoid the slow and overflowing operations.

---

## 1. Simple explanation
**In one line:** a `Duration` is a whole number of seconds plus a part of a second that is never negative, and every method keeps it that way.

**Picture:** a stopwatch that shows whole seconds on the big dial and the fraction on a small dial that only goes **forward** from 0 to 999,999,999. To show "half a second **before** zero", the big dial goes to −1 and the small dial to +500,000,000: −1 + 0.5 = −0.5. Everything odd about negative durations comes from reading only one dial.

**The core, from `Duration.java` in JDK 21 (comments removed, some methods shortened by me where marked):**
```java
private final long seconds;
private final int nanos;                                   // always 0..999,999,999

public static Duration ofSeconds(long seconds, long nanoAdjustment) {
    long secs = Math.addExact(seconds, Math.floorDiv(nanoAdjustment, NANOS_PER_SECOND));
    int nos = (int) Math.floorMod(nanoAdjustment, NANOS_PER_SECOND);   // floor, so the nanos are never negative
    return create(secs, nos);
}
public static Duration ofMillis(long millis) {
    long secs = millis / 1000;
    int mos = (int) (millis % 1000);
    if (mos < 0) { mos += 1000; secs--; }                  // the same normalising, written by hand
    return create(secs, mos * 1000_000);
}
private Duration plus(long secondsToAdd, long nanosToAdd) {
    if ((secondsToAdd | nanosToAdd) == 0) return this;
    long epochSec = Math.addExact(seconds, secondsToAdd); // the seconds are added first (quirk 3 in section 3)
    epochSec = Math.addExact(epochSec, nanosToAdd / NANOS_PER_SECOND);
    nanosToAdd = nanosToAdd % NANOS_PER_SECOND;
    long nanoAdjustment = nanos + nanosToAdd;
    return ofSeconds(epochSec, nanoAdjustment);
}
public Duration multipliedBy(long multiplicand) {
    if (multiplicand == 0) return ZERO;
    if (multiplicand == 1) return this;
    return create(toBigDecimalSeconds().multiply(BigDecimal.valueOf(multiplicand)));
}
public Duration dividedBy(long divisor) {
    if (divisor == 0) throw new ArithmeticException("Cannot divide by zero");
    if (divisor == 1) return this;
    return create(toBigDecimalSeconds().divide(BigDecimal.valueOf(divisor), RoundingMode.DOWN));   // toward zero
}
public Duration negated() { return multipliedBy(-1); }
public long toMillis() {
    long tempSeconds = seconds;
    long tempNanos = nanos;
    if (tempSeconds < 0) { tempSeconds = tempSeconds + 1; tempNanos = tempNanos - NANOS_PER_SECOND; }   // "handle Long.MIN_VALUE case"
    long millis = Math.multiplyExact(tempSeconds, 1000);
    millis = Math.addExact(millis, tempNanos / NANOS_PER_MILLI);
    return millis;
}
public long toMinutes() { return seconds / SECONDS_PER_MINUTE; }       // the seconds field only
public int toSecondsPart() { return (int) (seconds % SECONDS_PER_MINUTE); }
public int toMillisPart() { return nanos / 1000_000; }
public int compareTo(Duration otherDuration) {
    int cmp = Long.compare(seconds, otherDuration.seconds);
    if (cmp != 0) return cmp;
    return nanos - otherDuration.nanos;
}
public Duration truncatedTo(TemporalUnit unit) {          // shortened: the unit checks removed
    if (unit == ChronoUnit.SECONDS && (seconds >= 0 || nanos == 0)) return new Duration(seconds, 0);
    else if (unit == ChronoUnit.NANOS) return this;
    long dur = unit.getDuration().toNanos();
    long nod = (seconds % LocalTime.SECONDS_PER_DAY) * LocalTime.NANOS_PER_SECOND + nanos;   // "nano of day" (quirk 1)
    long result = (nod / dur) * dur;
    return plusNanos(result - nod);
}
public String toString() {
    if (this == ZERO) return "PT0S";
    long effectiveTotalSecs = seconds;
    if (seconds < 0 && nanos > 0) effectiveTotalSecs++;    // -0.5 s: print around 0, not -1
    long hours = effectiveTotalSecs / SECONDS_PER_HOUR;
    int minutes = (int) ((effectiveTotalSecs % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE);
    int secs = (int) (effectiveTotalSecs % SECONDS_PER_MINUTE);
    StringBuilder buf = new StringBuilder(24);
    buf.append("PT");
    if (hours != 0) buf.append(hours).append('H');
    if (minutes != 0) buf.append(minutes).append('M');
    if (secs == 0 && nanos == 0 && buf.length() > 2) return buf.toString();
    if (seconds < 0 && nanos > 0) {
        if (secs == 0) buf.append("-0"); else buf.append(secs);
    } else buf.append(secs);
    if (nanos > 0) {
        int pos = buf.length();
        if (seconds < 0) buf.append(2 * NANOS_PER_SECOND - nanos);   // the fraction counted back from the next second
        else buf.append(nanos + NANOS_PER_SECOND);         // 50,000,000 -> 1050000000: the leading 1 keeps the zeros
        while (buf.charAt(buf.length() - 1) == '0') buf.setLength(buf.length() - 1);
        buf.setCharAt(pos, '.');                           // ... and is then replaced by the decimal point
    }
    buf.append('S');
    return buf.toString();
}
// parse: one case-insensitive pattern, then the numbers
Pattern.compile("([-+]?)P(?:([-+]?[0-9]+)D)?" +
        "(T(?:([-+]?[0-9]+)H)?(?:([-+]?[0-9]+)M)?(?:([-+]?[0-9]+)(?:[.,]([0-9]{0,9}))?S)?)?", Pattern.CASE_INSENSITIVE);
// if it matches and group 3 is not exactly "T" (charMatch, case-sensitive: quirk 2), and at least one of D, H, M, S is there:
//   each number: Long.parseLong, then Math.multiplyExact(value, 86,400 / 3,600 / 60 / 1);
//   the fraction: padded with zeros to 9 digits, negative if the seconds number starts with '-';
//   seconds = addExact(days, addExact(hours, addExact(minutes, secs))); ofSeconds(seconds, nanos), then negated() for a leading '-'
```
`ofNanos`, `toNanos`, `minus` and the `plusX` / `ofX` helpers are the same patterns.

**`toString` step by step for −90.5 s** (stored as seconds −91, nanos 500,000,000): `effectiveTotalSecs` = −90; hours 0; minutes = (−90 % 3600) / 60 = −1; secs = −90 % 60 = −30. Write `PT-1M`, then `-30`, then 2,000,000,000 − 500,000,000 = `1500000000`, strip the zeros → `15`, replace the `1` with `.` → `-30.5`, then `S`: **`PT-1M-30.5S`**.

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Duration** | an amount of time in seconds and nanoseconds, with no calendar: a "day" in `P1D` is always 86,400 s |
| **Period** | the calendar version (years, months, days), a different class (not covered today) |
| **Normalised** | nanos in 0..999,999,999; every factory and every result is normalised |
| **`getSeconds()` / `toSeconds()`** | the seconds field, which for a negative fraction is one below what you might expect |
| **`getNano()`** | the nanos field, never negative |
| **`toX()`** | the **whole** duration in unit X (e.g. `toMinutes()`), from the seconds field, rounded toward zero |
| **`toXPart()`** | one field of an "hours, minutes, seconds" display (`toMinutesPart()` is 0..59 for positive values) |
| **ISO-8601 duration** | text like `PT1H30M` or `P2DT3H`: `P` = period, `T` = time part, then fields with D, H, M, S |
| **Truncating** | rounding toward zero (dropping the fraction) |
| **`BigDecimal`** | exact decimal numbers (Backend Day 94); slow but exact |
| **Quirk** | behaviour that follows the code but surprises a reasonable reader; not necessarily a bug |

## 3. The program: Duration rebuilt, next to the JDK's
```java
import java.io.*;
import java.math.*;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.*;
// java.time.Duration rebuilt from the JDK 21 source (seconds + nanos 0..999,999,999), checked against the real class
// and against a truth computed from the total number of nanoseconds as a BigInteger; plus 10 planted bugs
public class DurLab {
    enum Bug { NONE, OFSECONDS_TRUNCATING, TONANOS_NO_ADJUST, TOSTRING_NO_EFFECTIVE, TOSTRING_PLAIN_NANOS, FRACTION_NOT_SCALED, NEG_FRACTION_IGNORED, PLUS_NO_NORMALISE, COMPARE_SECONDS_ONLY, DIVIDE_FLOOR, PARSE_CASE_SENSITIVE }
    static Bug BUG = Bug.NONE;
    static final long NPS = 1_000_000_000L;
    // ---------------- my Duration: the JDK's logic, line for line (comments mine) ----------------
    record D(long seconds, int nanos) {
        static final D ZERO = new D(0, 0);
        static D create(long s, int n) { return (s | n) == 0 ? ZERO : new D(s, n); }
        static D ofSeconds(long s, long adj) {
            if (BUG == Bug.OFSECONDS_TRUNCATING) return create(Math.addExact(s, adj / NPS), (int) (adj % NPS));
            return create(Math.addExact(s, Math.floorDiv(adj, NPS)), (int) Math.floorMod(adj, NPS));   // nanos always 0..999,999,999
        }
        static D ofMillis(long ms) { long s = ms / 1000; int m = (int) (ms % 1000); if (m < 0) { m += 1000; s--; } return create(s, m * 1_000_000); }
        static D ofNanos(long ns) { long s = ns / NPS; int n = (int) (ns % NPS); if (n < 0) { n += (int) NPS; s--; } return create(s, n); }
        D plus(D o) {
            long sa = o.seconds, na = o.nanos; if ((sa | na) == 0) return this;
            long es = Math.addExact(seconds, sa); es = Math.addExact(es, na / NPS); na = na % NPS; long adj = nanos + na;
            if (BUG == Bug.PLUS_NO_NORMALISE) return create(es, (int) adj);
            return ofSeconds(es, adj);
        }
        BigDecimal bd() { return BigDecimal.valueOf(seconds).add(BigDecimal.valueOf(nanos, 9)); }    // seconds as an exact decimal, scale 9
        static D create(BigDecimal secs) {
            BigInteger ns = secs.movePointRight(9).toBigIntegerExact(); BigInteger[] qr = ns.divideAndRemainder(BigInteger.valueOf(NPS));
            if (qr[0].bitLength() > 63) throw new ArithmeticException("Exceeds capacity of Duration: " + ns);
            return ofSeconds(qr[0].longValue(), qr[1].intValue());
        }
        D multipliedBy(long k) { if (k == 0) return ZERO; if (k == 1) return this; return create(bd().multiply(BigDecimal.valueOf(k))); }
        D dividedBy(long k) { if (k == 0) throw new ArithmeticException("Cannot divide by zero"); if (k == 1) return this; return create(bd().divide(BigDecimal.valueOf(k), BUG == Bug.DIVIDE_FLOOR ? RoundingMode.FLOOR : RoundingMode.DOWN)); }
        D negated() { return multipliedBy(-1); }
        D abs() { return seconds < 0 ? negated() : this; }
        long toMillis() { long s = seconds, n = nanos; if (s < 0) { s = s + 1; n = n - NPS; } return Math.addExact(Math.multiplyExact(s, 1000), n / 1_000_000); }
        long toNanos() { long s = seconds, n = nanos; if (s < 0 && BUG != Bug.TONANOS_NO_ADJUST) { s = s + 1; n = n - NPS; } return Math.addExact(Math.multiplyExact(s, NPS), n); }
        long toMinutes() { return seconds / 60; }
        int toSecondsPart() { return (int) (seconds % 60); }
        int toMillisPart() { return nanos / 1_000_000; }
        int compareTo(D o) { int c = Long.compare(seconds, o.seconds); return c != 0 || BUG == Bug.COMPARE_SECONDS_ONLY ? c : nanos - o.nanos; }
        D truncatedTo(long unitNanos) {                                   // the JDK's general path (SECONDS has a shortcut for seconds >= 0 or nanos == 0)
            if (unitNanos == NPS && (seconds >= 0 || nanos == 0)) return new D(seconds, 0);
            long nod = (seconds % 86400) * NPS + nanos;                   // "nano of day": seconds % 86400 keeps the sign of seconds
            long result = (nod / unitNanos) * unitNanos;
            return plus(ofNanos(result - nod));
        }
        public String toString() {
            if (this == ZERO) return "PT0S";
            long eff = seconds; if (seconds < 0 && nanos > 0 && BUG != Bug.TOSTRING_NO_EFFECTIVE) eff++;   // -0.5 s is stored as -1 s + 0.5 s
            long h = eff / 3600; int m = (int) ((eff % 3600) / 60), s = (int) (eff % 60);
            StringBuilder b = new StringBuilder(24).append("PT");
            if (h != 0) b.append(h).append('H');
            if (m != 0) b.append(m).append('M');
            if (s == 0 && nanos == 0 && b.length() > 2) return b.toString();
            if (seconds < 0 && nanos > 0) { if (s == 0) b.append("-0"); else b.append(s); } else b.append(s);
            if (nanos > 0) {
                int pos = b.length();
                if (BUG == Bug.TOSTRING_PLAIN_NANOS) b.append(' ').append(seconds < 0 ? NPS - nanos : nanos);
                else if (seconds < 0) b.append(2 * NPS - nanos); else b.append(nanos + NPS);   // a leading 1 keeps the zeros: 1_050_000_000
                while (b.charAt(b.length() - 1) == '0') b.setLength(b.length() - 1);
                b.setCharAt(pos, '.');                                    // ... and then becomes the decimal point
            }
            return b.append('S').toString();
        }
        static final Pattern P = Pattern.compile("([-+]?)P(?:([-+]?[0-9]+)D)?(T(?:([-+]?[0-9]+)H)?(?:([-+]?[0-9]+)M)?(?:([-+]?[0-9]+)(?:[.,]([0-9]{0,9}))?S)?)?", Pattern.CASE_INSENSITIVE);
        static final Pattern PCS = Pattern.compile(P.pattern());          // the PARSE_CASE_SENSITIVE bug
        static long num(String t, int st, int en, int mult) {
            if (st < 0) return 0;
            try { return Math.multiplyExact(Long.parseLong(t, st, en, 10), mult); } catch (NumberFormatException | ArithmeticException e) { throw new DateTimeParseException("overflow", t, 0); }
        }
        static boolean charMatch(String t, int st, int en, char c) { return st >= 0 && en == st + 1 && t.charAt(st) == c; }   // case-sensitive!
        static D parse(String t) {
            Matcher x = (BUG == Bug.PARSE_CASE_SENSITIVE ? PCS : P).matcher(t);
            if (x.matches() && !charMatch(t, x.start(3), x.end(3), 'T')) {              // an upper-case "T" with nothing after it is an error
                boolean neg = charMatch(t, x.start(1), x.end(1), '-');
                if (x.start(2) >= 0 || x.start(4) >= 0 || x.start(5) >= 0 || x.start(6) >= 0) {
                    long d = num(t, x.start(2), x.end(2), 86400), h = num(t, x.start(4), x.end(4), 3600), m = num(t, x.start(5), x.end(5), 60), s = num(t, x.start(6), x.end(6), 1);
                    boolean negS = x.start(6) >= 0 && t.charAt(x.start(6)) == '-' && BUG != Bug.NEG_FRACTION_IGNORED;
                    int f = 0;
                    if (x.start(7) >= 0 && x.end(7) > x.start(7)) { f = Integer.parseInt(t, x.start(7), x.end(7), 10); if (BUG != Bug.FRACTION_NOT_SCALED) for (int i = x.end(7) - x.start(7); i < 9; i++) f *= 10; f *= negS ? -1 : 1; }
                    try { long secs = Math.addExact(d, Math.addExact(h, Math.addExact(m, s))); D r = ofSeconds(secs, f); return neg ? r.negated() : r; }
                    catch (ArithmeticException e) { throw new DateTimeParseException("overflow", t, 0); }
                }
            }
            throw new DateTimeParseException("Text cannot be parsed to a Duration", t, 0);
        }
    }
    // ---------------- the truth: one BigInteger T = total nanoseconds ----------------
    static final BigInteger BN = BigInteger.valueOf(NPS), LMIN = BigInteger.valueOf(Long.MIN_VALUE), LMAX = BigInteger.valueOf(Long.MAX_VALUE);
    static boolean fits(BigInteger v) { return v.compareTo(LMIN) >= 0 && v.compareTo(LMAX) <= 0; }
    static BigInteger T(Duration d) { return BigInteger.valueOf(d.getSeconds()).multiply(BN).add(BigInteger.valueOf(d.getNano())); }
    static String dur(BigInteger t) {                                    // T -> "seconds:nanos" with nanos 0..999,999,999 (floor), or overflow
        BigInteger[] qr = t.divideAndRemainder(BN); BigInteger q = qr[0], r = qr[1]; if (r.signum() < 0) { r = r.add(BN); q = q.subtract(BigInteger.ONE); }
        return fits(q) ? q + ":" + r : "ArithmeticException";
    }
    static String lng(BigInteger v) { return fits(v) ? v.toString() : "ArithmeticException"; }
    static String text(BigInteger t) {                                    // toString from T: every non-zero field carries the sign
        if (t.signum() == 0) return "PT0S";
        String sg = t.signum() < 0 ? "-" : ""; BigInteger a = t.abs(); BigInteger[] sn = a.divideAndRemainder(BN);
        long secs = sn[0].mod(BigInteger.valueOf(60)).longValue(), frac = sn[1].longValue(); BigInteger mins = sn[0].divide(BigInteger.valueOf(60));
        long m = mins.mod(BigInteger.valueOf(60)).longValue(); BigInteger h = mins.divide(BigInteger.valueOf(60));
        StringBuilder b = new StringBuilder("PT");
        if (h.signum() != 0) b.append(sg).append(h).append('H');
        if (m != 0) b.append(sg).append(m).append('M');
        if (secs == 0 && frac == 0) return b.toString();
        b.append(sg).append(secs);
        if (frac != 0) { String f = String.format("%09d", frac); while (f.endsWith("0")) f = f.substring(0, f.length() - 1); b.append('.').append(f); }
        return b.append('S').toString();
    }
    static BigInteger trunc(BigInteger t, long unit) { BigInteger u = BigInteger.valueOf(unit); return t.divide(u).multiply(u); }   // toward zero
    // ---------------- running one operation three ways ----------------
    static String show(D d) { return d.seconds() + ":" + d.nanos(); }
    static String show(Duration d) { return d.getSeconds() + ":" + d.getNano(); }
    interface S { String get() throws Exception; }
    static String safe(S s) { try { return s.get(); } catch (Exception e) { return e.getClass().getSimpleName(); } }
    static final String[] OPS = {"ofSeconds", "ofMillis", "ofNanos", "toString", "parse(toString)", "toMillis", "toNanos", "toMinutes", "toSecondsPart", "toMillisPart", "negated", "abs", "plus", "compareTo", "multipliedBy", "dividedBy", "truncatedTo(SECONDS)", "truncatedTo(MILLIS)", "parse(text)"};
    static long[] diffMine = new long[OPS.length], diffTruth = new long[OPS.length], calls = new long[OPS.length]; static long quirks, quirksExplained, plusQuirks;
    static PrintWriter dump;
    static void one(int op, long a, long b, long c, long e, String txt) {   // a, b = first duration (or raw args); c, e = second duration or k
        String mine, jdk, truth = null;
        switch (op) {
            case 0 -> { mine = safe(() -> show(D.ofSeconds(a, b))); jdk = safe(() -> show(Duration.ofSeconds(a, b))); truth = dur(BigInteger.valueOf(a).multiply(BN).add(BigInteger.valueOf(b))); }
            case 1 -> { mine = safe(() -> show(D.ofMillis(a))); jdk = safe(() -> show(Duration.ofMillis(a))); truth = dur(BigInteger.valueOf(a).multiply(BigInteger.valueOf(1_000_000))); }
            case 2 -> { mine = safe(() -> show(D.ofNanos(a))); jdk = safe(() -> show(Duration.ofNanos(a))); truth = dur(BigInteger.valueOf(a)); }
            case 18 -> { mine = safe(() -> show(D.parse(txt))); jdk = safe(() -> show(Duration.parse(txt))); }
            default -> {
                D m = new D(a, (int) b); Duration j = Duration.ofSeconds(a, b); BigInteger t = T(j);
                D m2 = new D(c, (int) e); Duration j2 = Duration.ofSeconds(c, e); BigInteger t2 = T(j2); long k = c;
                switch (op) {
                    case 3 -> { mine = safe(() -> (a | b) == 0 ? D.ZERO.toString() : m.toString()); jdk = j.toString(); truth = text(t); }
                    case 4 -> { mine = safe(() -> show(D.parse(((a | b) == 0 ? D.ZERO : m).toString()))); jdk = safe(() -> show(Duration.parse(j.toString()))); truth = dur(t); }
                    case 5 -> { mine = safe(() -> "" + m.toMillis()); jdk = safe(() -> "" + j.toMillis()); truth = lng(t.divide(BigInteger.valueOf(1_000_000))); }
                    case 6 -> { mine = safe(() -> "" + m.toNanos()); jdk = safe(() -> "" + j.toNanos()); truth = lng(t); }
                    case 7 -> { mine = "" + m.toMinutes(); jdk = "" + j.toMinutes(); truth = "" + BigInteger.valueOf(a).divide(BigInteger.valueOf(60)); }   // defined on the seconds field
                    case 8 -> { mine = "" + m.toSecondsPart(); jdk = "" + j.toSecondsPart(); truth = "" + BigInteger.valueOf(a).remainder(BigInteger.valueOf(60)); }
                    case 9 -> { mine = "" + m.toMillisPart(); jdk = "" + j.toMillisPart(); truth = "" + b / 1_000_000; }
                    case 10 -> { mine = safe(() -> show(m.negated())); jdk = safe(() -> show(j.negated())); truth = dur(t.negate()); }
                    case 11 -> { mine = safe(() -> show(m.abs())); jdk = safe(() -> show(j.abs())); truth = dur(t.abs()); }
                    case 12 -> { mine = safe(() -> show(m.plus(m2))); jdk = safe(() -> show(j.plus(j2))); truth = dur(t.add(t2));
                        if (BUG == Bug.NONE && !jdk.equals(truth) && jdk.equals("ArithmeticException") && !fits(BigInteger.valueOf(a).add(BigInteger.valueOf(c)))) { plusQuirks++; truth = null; } }
                    case 13 -> { mine = "" + Integer.signum(m.compareTo(m2)); jdk = "" + Integer.signum(j.compareTo(j2)); truth = "" + t.compareTo(t2); }
                    case 14 -> { mine = safe(() -> show(m.multipliedBy(k))); jdk = safe(() -> show(j.multipliedBy(k))); truth = dur(t.multiply(BigInteger.valueOf(k))); }
                    case 15 -> { mine = safe(() -> show(m.dividedBy(k))); jdk = safe(() -> show(j.dividedBy(k))); truth = k == 0 ? "ArithmeticException" : dur(t.divide(BigInteger.valueOf(k))); }
                    default -> {
                        long u = op == 16 ? NPS : 1_000_000;
                        mine = safe(() -> show(m.truncatedTo(u))); jdk = safe(() -> show(j.truncatedTo(op == 16 ? ChronoUnit.SECONDS : ChronoUnit.MILLIS))); truth = dur(trunc(t, u));
                        if (BUG == Bug.NONE && !jdk.equals(truth)) { quirks++; if (a < 0 && a % 86400 == 0 && b % u != 0) quirksExplained++; }
                        truth = null;                                        // checked as a quirk count, not as a failure (section 3)
                    }
                }
            }
        }
        calls[op]++; if (!mine.equals(jdk)) diffMine[op]++; if (truth != null && !jdk.equals(truth)) diffTruth[op]++;
        if (dump != null && BUG == Bug.NONE) dump.println(op + "|" + a + "|" + b + "|" + c + "|" + e + "|" + (txt == null ? "" : txt) + "|" + jdk);
    }
    static final long[] SEC = {0, 1, -1, 59, -59, 60, -60, 3599, -3599, 3600, -3600, 86400, -86400, 86401, -86401, Long.MAX_VALUE, Long.MIN_VALUE, Long.MAX_VALUE - 1, Long.MIN_VALUE + 1, 9223372036L, -9223372037L, -9223372036L};
    static final long[] NAN = {0, 1, 500_000_000, 999_999_999, 145_224_192, 854_775_807, 50_000_000, 123_456_789};
    static final long[] K = {0, 1, -1, 2, 3, -7, 1000, -1000, 1_000_000_007L, Long.MAX_VALUE, Long.MIN_VALUE};
    static long rs(Random r) { return switch (r.nextInt(4)) { case 0 -> r.nextInt(200) - 100; case 1 -> r.nextInt(400_000) - 200_000; case 2 -> r.nextLong() >> r.nextInt(64); default -> SEC[r.nextInt(SEC.length)]; }; }
    static long rn(Random r) { return r.nextInt(3) == 0 ? NAN[r.nextInt(NAN.length)] : r.nextInt(1_000_000_000); }
    static final String[] FIELD = {"D", "H", "M", "S"};
    static String text(Random r) {                                         // a random ISO-8601 duration text, often damaged
        StringBuilder b = new StringBuilder(); String[] sg = {"", "", "-", "+"};
        b.append(sg[r.nextInt(4)]).append(r.nextInt(5) == 0 ? 'p' : 'P');
        if (r.nextInt(3) == 0) b.append(sg[r.nextInt(4)]).append(r.nextInt(r.nextBoolean() ? 40 : 200_000_000)).append(r.nextInt(6) == 0 ? 'd' : 'D');
        if (r.nextInt(5) > 0) {
            b.append(r.nextInt(6) == 0 ? 't' : 'T');
            for (int f = 1; f < 4; f++) if (r.nextInt(2) == 0) {
                long v = r.nextInt(8) == 0 ? r.nextLong() >>> r.nextInt(3) : r.nextInt(100); b.append(sg[r.nextInt(4)]).append(v);
                if (f == 3 && r.nextInt(2) == 0) { b.append(r.nextInt(4) == 0 ? ',' : '.'); int nd = r.nextInt(11); for (int i = 0; i < nd; i++) b.append(r.nextInt(10)); }
                b.append(r.nextInt(6) == 0 ? FIELD[f].toLowerCase() : FIELD[f]);
            }
        }
        if (r.nextInt(6) == 0 && b.length() > 0) { int p = r.nextInt(b.length()); String junk = "PTDHMS.,-+ 0W"; b.insert(p, junk.charAt(r.nextInt(junk.length()))); }
        if (r.nextInt(8) == 0 && b.length() > 1) b.deleteCharAt(r.nextInt(b.length()));
        return b.toString();
    }
    static void all() {
        Arrays.fill(diffMine, 0); Arrays.fill(diffTruth, 0); Arrays.fill(calls, 0); quirks = quirksExplained = plusQuirks = 0;
        for (long s : SEC) for (long n : NAN) for (int op = 3; op < 18; op++) { if (op == 12 || op == 13) { for (long s2 : SEC) one(op, s, n, s2, NAN[(int) ((s2 & 7) ^ (n & 7))], null); } else if (op == 14 || op == 15) { for (long k : K) one(op, s, n, k, 0, null); } else one(op, s, n, 0, 0, null); }
        for (long s : SEC) for (long k : K) { one(0, s, k * 1_000_000_000L, 0, 0, null); one(0, s, k, 0, 0, null); }
        for (long k : SEC) { one(1, k, 0, 0, 0, null); one(2, k, 0, 0, 0, null); }
        Random r = new Random(12201);
        for (int i = 0; i < 20_000; i++) {
            long s = rs(r), n = rn(r), s2 = rs(r), n2 = rn(r), k = r.nextInt(3) == 0 ? K[r.nextInt(K.length)] : r.nextInt(2001) - 1000;
            one(0, s, r.nextLong() >> r.nextInt(64), 0, 0, null); one(1, r.nextLong() >> r.nextInt(64), 0, 0, 0, null); one(2, r.nextLong() >> r.nextInt(64), 0, 0, 0, null);
            for (int op = 3; op < 18; op++) one(op, s, n, op == 14 || op == 15 ? k : s2, n2, null);
            one(18, 0, 0, 0, 0, text(r));
        }
    }
    static long sum(long[] x) { long t = 0; for (long v : x) t += v; return t; }
    public static void main(String[] args) throws IOException {
        System.out.println("== how a Duration is stored: seconds (any long) + nanos (always 0..999,999,999) ==");
        for (Duration d : new Duration[]{Duration.ofMillis(1500), Duration.ofMillis(-500), Duration.ofMillis(-1500), Duration.ofSeconds(-91, 500_000_000), Duration.ofNanos(Long.MIN_VALUE)})
            System.out.printf("  %-36s seconds %,27d  nanos %,12d  toMillis %,d%n", d, d.getSeconds(), d.getNano(), d.toMillis());
        System.out.println("== toString: the leading-1 trick and the sign on every field ==");
        for (Duration d : new Duration[]{Duration.ZERO, Duration.ofMillis(50), Duration.ofSeconds(90), Duration.ofDays(2).plusMinutes(1), Duration.ofSeconds(-90), Duration.ofSeconds(-1, 950_000_000), Duration.ofNanos(1)})
            System.out.printf("  %-24s mine %s%n", d, d.isZero() ? D.ZERO : new D(d.getSeconds(), d.getNano()));
        D h = new D(0, 50_000_000); System.out.println("  0.05 s: append nanos + 1,000,000,000 = 1050000000 -> strip zeros 105 -> replace the 1 with '.' -> .05 -> " + h);
        System.out.println("== parse: what the pattern accepts ==");
        for (String t : new String[]{"PT1H30M", "P2D", "PT1.5S", "PT1,5S", "pt1h", "PT-1H30M", "-PT-1H", "PT-0.5S", "PT1.S", "+PT+5S", "P1DT", "PT", "P1W", "PT0.1234567891S", "PT9223372036854775807H", "PT 1S"})
            System.out.printf("  %-24s JDK %-30s mine %s%n", t, safe(() -> Duration.parse(t).toString()), safe(() -> D.parse(t).toString()));
        System.out.println("== traps on negative durations: -0.5 s and -59.5 s ==");
        Duration hs = Duration.ofMillis(-500), ms = Duration.ofMillis(-59_500);
        System.out.println("  -0.5 s : toSeconds " + hs.toSeconds() + ", toSecondsPart " + hs.toSecondsPart() + ", toMillisPart " + hs.toMillisPart() + ", toMillis " + hs.toMillis());
        System.out.println("  -59.5 s: toMinutes " + ms.toMinutes() + " (toMillis / 60,000 = " + ms.toMillis() / 60_000 + ")");
        System.out.println("  ofNanos(Long.MIN_VALUE).toNanos() = " + Duration.ofNanos(Long.MIN_VALUE).toNanos() + " (needs the +1 / -1e9 step: seconds x 1e9 alone overflows)");
        System.out.println("== three JDK quirks: truncatedTo at whole negative days, an empty lower-case t, and plus near Long.MIN_VALUE ==");
        for (long s : new long[]{-2, -86_399, -86_400, -172_800}) { Duration d = Duration.ofSeconds(s, 500_000_000); System.out.printf("  %-22s truncatedTo(SECONDS) %-14s mine %s%n", d, d.truncatedTo(ChronoUnit.SECONDS), new D(s, 500_000_000).truncatedTo(NPS)); }
        System.out.println("  parse \"P1DT\" -> " + safe(() -> Duration.parse("P1DT").toString()) + ", but \"P1Dt\" -> " + safe(() -> Duration.parse("P1Dt").toString()) + " (the empty-T check compares with 'T' exactly)");
        System.out.println("  ofSeconds(-1, 999,999,999).plus(ofSeconds(Long.MIN_VALUE, 123,456,789)) -> " + safe(() -> Duration.ofSeconds(-1, 999_999_999).plus(Duration.ofSeconds(Long.MIN_VALUE, 123_456_789)).toString()) + ", but the sum is " + dur(BigInteger.valueOf(-1).multiply(BN).add(BigInteger.valueOf(999_999_999)).add(LMIN.multiply(BN)).add(BigInteger.valueOf(123_456_789))) + " (seconds:nanos)");
        System.out.println("== multipliedBy and dividedBy go through BigDecimal; dividedBy rounds toward zero ==");
        Duration odd = Duration.ofNanos(-7); System.out.println("  -7 ns / 2 = " + odd.dividedBy(2) + ", 7 ns / 2 = " + Duration.ofNanos(7).dividedBy(2) + ", ofSeconds(Long.MAX_VALUE).multipliedBy(2) -> " + safe(() -> Duration.ofSeconds(Long.MAX_VALUE).multipliedBy(2).toString()) + ", ofSeconds(Long.MIN_VALUE).negated() -> " + safe(() -> Duration.ofSeconds(Long.MIN_VALUE).negated().toString()));
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        all(); if (dump != null) dump.close(); dump = null;
        System.out.println("== checks: a grid of 22 x 8 tricky durations, then 20,000 random rounds ==");
        for (int op = 0; op < OPS.length; op++) System.out.printf("  %-22s calls %,7d  mine != JDK %d  JDK != truth %s%n", OPS[op], calls[op], diffMine[op], op == 16 || op == 17 || op == 18 ? "(see below)" : "" + diffTruth[op]);
        System.out.printf("checks: %,d calls, mine != JDK %d, JDK != BigInteger truth %d%n", sum(calls), sum(diffMine), sum(diffTruth));
        System.out.printf("JDK quirks, counted apart: truncatedTo differs from toward-zero %d times (%d of them at a whole negative day with a fraction); plus throws although the sum fits %d times (all with seconds + seconds outside a long)%n", quirks, quirksExplained, plusQuirks);
        System.out.println("== planted bugs ==");
        int caught = 0;
        for (Bug bg : Bug.values()) {
            if (bg == Bug.NONE) continue; BUG = bg; all(); StringBuilder p = new StringBuilder();
            for (int op = 0; op < OPS.length; op++) if (diffMine[op] > 0) p.append(p.length() > 0 ? ", " : "").append(OPS[op]).append(' ').append(String.format("%,d", diffMine[op]));
            if (p.length() > 0) caught++; System.out.println("  " + bg + ": " + (p.length() > 0 ? p : "nothing"));
        }
        BUG = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== how a Duration is stored: seconds (any long) + nanos (always 0..999,999,999) ==
  PT1.5S                               seconds                           1  nanos  500,000,000  toMillis 1,500
  PT-0.5S                              seconds                          -1  nanos  500,000,000  toMillis -500
  PT-1.5S                              seconds                          -2  nanos  500,000,000  toMillis -1,500
  PT-1M-30.5S                          seconds                         -91  nanos  500,000,000  toMillis -90,500
  PT-2562047H-47M-16.854775808S        seconds              -9,223,372,037  nanos  145,224,192  toMillis -9,223,372,036,854
== toString: the leading-1 trick and the sign on every field ==
  PT0S                     mine PT0S
  PT0.05S                  mine PT0.05S
  PT1M30S                  mine PT1M30S
  PT48H1M                  mine PT48H1M
  PT-1M-30S                mine PT-1M-30S
  PT-0.05S                 mine PT-0.05S
  PT0.000000001S           mine PT0.000000001S
  0.05 s: append nanos + 1,000,000,000 = 1050000000 -> strip zeros 105 -> replace the 1 with '.' -> .05 -> PT0.05S
== parse: what the pattern accepts ==
  PT1H30M                  JDK PT1H30M                        mine PT1H30M
  P2D                      JDK PT48H                          mine PT48H
  PT1.5S                   JDK PT1.5S                         mine PT1.5S
  PT1,5S                   JDK PT1.5S                         mine PT1.5S
  pt1h                     JDK PT1H                           mine PT1H
  PT-1H30M                 JDK PT-30M                         mine PT-30M
  -PT-1H                   JDK PT1H                           mine PT1H
  PT-0.5S                  JDK PT-0.5S                        mine PT-0.5S
  PT1.S                    JDK PT1S                           mine PT1S
  +PT+5S                   JDK PT5S                           mine PT5S
  P1DT                     JDK DateTimeParseException         mine DateTimeParseException
  PT                       JDK DateTimeParseException         mine DateTimeParseException
  P1W                      JDK DateTimeParseException         mine DateTimeParseException
  PT0.1234567891S          JDK DateTimeParseException         mine DateTimeParseException
  PT9223372036854775807H   JDK DateTimeParseException         mine DateTimeParseException
  PT 1S                    JDK DateTimeParseException         mine DateTimeParseException
== traps on negative durations: -0.5 s and -59.5 s ==
  -0.5 s : toSeconds -1, toSecondsPart -1, toMillisPart 500, toMillis -500
  -59.5 s: toMinutes -1 (toMillis / 60,000 = 0)
  ofNanos(Long.MIN_VALUE).toNanos() = -9223372036854775808 (needs the +1 / -1e9 step: seconds x 1e9 alone overflows)
== three JDK quirks: truncatedTo at whole negative days, an empty lower-case t, and plus near Long.MIN_VALUE ==
  PT-1.5S                truncatedTo(SECONDS) PT-1S          mine PT-1S
  PT-23H-59M-58.5S       truncatedTo(SECONDS) PT-23H-59M-58S mine PT-23H-59M-58S
  PT-23H-59M-59.5S       truncatedTo(SECONDS) PT-24H         mine PT-24H
  PT-47H-59M-59.5S       truncatedTo(SECONDS) PT-48H         mine PT-48H
  parse "P1DT" -> DateTimeParseException, but "P1Dt" -> PT24H (the empty-T check compares with 'T' exactly)
  ofSeconds(-1, 999,999,999).plus(ofSeconds(Long.MIN_VALUE, 123,456,789)) -> ArithmeticException, but the sum is -9223372036854775808:123456788 (seconds:nanos)
== multipliedBy and dividedBy go through BigDecimal; dividedBy rounds toward zero ==
  -7 ns / 2 = PT-0.000000003S, 7 ns / 2 = PT0.000000003S, ofSeconds(Long.MAX_VALUE).multipliedBy(2) -> ArithmeticException, ofSeconds(Long.MIN_VALUE).negated() -> ArithmeticException
== checks: a grid of 22 x 8 tricky durations, then 20,000 random rounds ==
  ofSeconds              calls  20,484  mine != JDK 0  JDK != truth 0
  ofMillis               calls  20,022  mine != JDK 0  JDK != truth 0
  ofNanos                calls  20,022  mine != JDK 0  JDK != truth 0
  toString               calls  20,176  mine != JDK 0  JDK != truth 0
  parse(toString)        calls  20,176  mine != JDK 0  JDK != truth 0
  toMillis               calls  20,176  mine != JDK 0  JDK != truth 0
  toNanos                calls  20,176  mine != JDK 0  JDK != truth 0
  toMinutes              calls  20,176  mine != JDK 0  JDK != truth 0
  toSecondsPart          calls  20,176  mine != JDK 0  JDK != truth 0
  toMillisPart           calls  20,176  mine != JDK 0  JDK != truth 0
  negated                calls  20,176  mine != JDK 0  JDK != truth 0
  abs                    calls  20,176  mine != JDK 0  JDK != truth 0
  plus                   calls  23,872  mine != JDK 0  JDK != truth 0
  compareTo              calls  23,872  mine != JDK 0  JDK != truth 0
  multipliedBy           calls  21,936  mine != JDK 0  JDK != truth 0
  dividedBy              calls  21,936  mine != JDK 0  JDK != truth 0
  truncatedTo(SECONDS)   calls  20,176  mine != JDK 0  JDK != truth (see below)
  truncatedTo(MILLIS)    calls  20,176  mine != JDK 0  JDK != truth (see below)
  parse(text)            calls  20,000  mine != JDK 0  JDK != truth (see below)
checks: 394,080 calls, mine != JDK 0, JDK != BigInteger truth 0
JDK quirks, counted apart: truncatedTo differs from toward-zero 475 times (475 of them at a whole negative day with a fraction); plus throws although the sum fits 4 times (all with seconds + seconds outside a long)
== planted bugs ==
  OFSECONDS_TRUNCATING: ofSeconds 9,938, parse(toString) 9,659, negated 9,678, multipliedBy 8,108, dividedBy 9,449, parse(text) 840
  TONANOS_NO_ADJUST: toNanos 177
  TOSTRING_NO_EFFECTIVE: toString 9,659, parse(toString) 9,659
  TOSTRING_PLAIN_NANOS: toString 2,602, parse(toString) 2,602
  FRACTION_NOT_SCALED: parse(toString) 3,043, parse(text) 1,998
  NEG_FRACTION_IGNORED: parse(toString) 9,659, parse(text) 585
  PLUS_NO_NORMALISE: plus 8,308, truncatedTo(SECONDS) 9,659, truncatedTo(MILLIS) 9,465
  COMPARE_SECONDS_ONLY: compareTo 233
  DIVIDE_FLOOR: dividedBy 9,214
  PARSE_CASE_SENSITIVE: parse(text) 5,598
caught 10 of 10
```

**What the output shows:**
- **Storage:** −0.5 s is (−1, 500,000,000), and −1.5 s is (−2, 500,000,000). `ofNanos(Long.MIN_VALUE)` is (−9,223,372,037, 145,224,192): the seconds go one further down, so `toNanos` has to step back up by one second before it multiplies, or seconds × 10⁹ overflows (`TONANOS_NO_ADJUST` catches exactly those).
- **The three quirks,** each confirmed on all calls by the lab and by `xcheck.py`:
  1. **`truncatedTo` at whole negative days.** It works on the "nano of day", `(seconds % 86,400) × 10⁹ + nanos`. For −23:59:59.5 the seconds are −86,400, so `seconds % 86,400` is **0** and the nano of day becomes **+**0.5 s; truncating that and subtracting gives **−24 h**, away from zero. One second either side it rounds toward zero. 475 calls hit this, all at whole negative days with a fraction.
  2. **An empty lower-case `t`.** The pattern is case-insensitive, but the "T with nothing after it" check compares with `'T'` exactly, so `P1Dt` parses and `P1DT` doesn't. 98 random texts hit this.
  3. **`plus` near `Long.MIN_VALUE`.** It adds the seconds first, so (−1 s + 0.999999999 s) + (`Long.MIN_VALUE` s + 0.123456789 s) throws, although the true sum fits. 4 calls hit this.
  I don't know whether these are reported as JDK bugs; they matter only for very large or very odd values, except quirk 1 (any negative duration that is a whole number of days plus a fraction).
- **Planted bugs:** each changes something measurable, and some only one place: `COMPARE_SECONDS_ONLY` only `compareTo`, `PARSE_CASE_SENSITIVE` only `parse`.

The independent check, `xcheck.py`, reads the dump of all 394,080 calls:

```python
# Independent check of DurLab's dump with Python integers (total nanoseconds) and a hand-written parser (no regex)
import sys
N = 10**9; LMIN, LMAX = -2**63, 2**63 - 1
fits = lambda v: LMIN <= v <= LMAX
def tq(a, b): q = abs(a) // abs(b); return q if (a >= 0) == (b > 0) else -q          # division toward zero
def dur(t): s, n = divmod(t, N); return f'{s}:{n}' if fits(s) else 'ArithmeticException'
def lng(v): return str(v) if fits(v) else 'ArithmeticException'
def text(t):
    if t == 0: return 'PT0S'
    sg = '-' if t < 0 else ''; a = abs(t); secs, frac = divmod(a, N); mins, s = divmod(secs, 60); h, m = divmod(mins, 60)
    out = 'PT' + (f'{sg}{h}H' if h else '') + (f'{sg}{m}M' if m else '')
    if s == 0 and frac == 0: return out
    return out + f'{sg}{s}' + ('.' + f'{frac:09d}'.rstrip('0') if frac else '') + 'S'
def trunc_jdk(a, b, u, quirk=True):
    t = a * N + b
    if quirk and a < 0 and a % 86400 == 0 and t % u: return dur((t // u) * u)    # whole negative day with a fraction: rounds down
    return dur(tq(t, u) * u)
class Bad(Exception): pass
def parse(x, t_rule=True):
    i, L = 0, len(x)
    def num():
        nonlocal i; j = i
        if i < L and x[i] in '+-': i += 1
        k = i
        while i < L and x[i].isascii() and x[i].isdigit(): i += 1
        if i == k: raise Bad
        return x[j:i]
    try:
        neg = False
        if i < L and x[i] in '+-': neg = x[i] == '-'; i += 1
        if i >= L or x[i] not in 'Pp': raise Bad
        i += 1; f = {}
        if i < L and (x[i] in '+-' or x[i].isdigit()):
            f['D'] = num()
            if i >= L or x[i] not in 'Dd': raise Bad
            i += 1
        tchar = None
        if i < L and x[i] in 'Tt':
            tchar = x[i]; i += 1; stage = 0
            while i < L and (x[i] in '+-' or x[i].isdigit()):
                v = num()
                if i < L and x[i] in 'Hh' and stage < 1: f['H'] = v; stage = 1; i += 1
                elif i < L and x[i] in 'Mm' and stage < 2: f['M'] = v; stage = 2; i += 1
                elif i < L and x[i] in 'Ss.,' and stage < 3:
                    f['S'] = v; fr = ''
                    if x[i] in '.,':
                        i += 1; k = i
                        while i < L and x[i].isdigit(): i += 1
                        fr = x[k:i]
                        if len(fr) > 9 or i >= L or x[i] not in 'Ss': raise Bad
                    f['F'] = fr; stage = 3; i += 1
                else: raise Bad
        if i != L: raise Bad
        has = any(k in f for k in 'DHMS')
        if tchar is not None and not any(k in f for k in 'HMS') and (tchar == 'T' or not t_rule): raise Bad   # an empty upper-case T
        if not has: raise Bad
        vals = []
        for k, mult in (('D', 86400), ('H', 3600), ('M', 60), ('S', 1)):
            v = int(f.get(k, '0'))
            if not fits(v) or not fits(v * mult): raise Bad
            vals.append(v * mult)
        s3 = vals[2] + vals[3]; s2 = vals[1] + s3; s1 = vals[0] + s2
        if not (fits(s3) and fits(s2) and fits(s1)): raise Bad
        fr = f.get('F', ''); nano = int(fr.ljust(9, '0')) if fr else 0
        if f.get('S', '').startswith('-'): nano = -nano
        t = s1 * N + nano
        if not fits(t // N): raise Bad
        if neg: t = -t
        if not fits(t // N): raise Bad
        return dur(t)
    except Bad: return 'DateTimeParseException'
def model(op, a, b, c, e, x):
    t, t2 = a * N + b, c * N + e
    return [lambda: dur(a * N + b), lambda: dur(a * 10**6), lambda: dur(a), lambda: text(t), lambda: dur(t), lambda: lng(tq(t, 10**6)), lambda: lng(t),
            lambda: str(tq(a, 60)), lambda: str(a - 60 * tq(a, 60)), lambda: str(b // 10**6), lambda: dur(-t), lambda: dur(abs(t)),
            lambda: 'ArithmeticException' if not fits(a + c) else dur(t + t2), lambda: str((t > t2) - (t < t2)),
            lambda: dur(t * c), lambda: 'ArithmeticException' if c == 0 else dur(tq(t, c)), lambda: trunc_jdk(a, b, N), lambda: trunc_jdk(a, b, 10**6), lambda: parse(x)][op]()
lines = open(sys.argv[1]).read().split('\n')[:-1]; bad = {}; sens_t = sens_trunc = sens_plus = 0
for ln in lines:
    op, a, b, c, e, x, jdk = ln.split('|'); op, a, b, c, e = int(op), int(a), int(b), int(c), int(e)
    if model(op, a, b, c, e, x) != jdk: bad[op] = bad.get(op, 0) + 1
    if op == 18: sens_t += parse(x, False) != jdk
    if op in (16, 17): sens_trunc += trunc_jdk(a, b, N if op == 16 else 10**6, False) != jdk
    if op == 12: sens_plus += dur(a * N + b + c * N + e) != jdk
acc = sum(1 for ln in lines if ln.startswith('18|') and not ln.endswith('|DateTimeParseException'))
print(f'{len(lines):,} lines, 19 operations: differing {sum(bad.values())}{(" " + str(bad)) if bad else ""}; parse texts accepted {acc:,} of {sum(1 for ln in lines if ln.startswith("18|")):,}')
print(f'sensitivity: an empty lower-case t rejected too changes {sens_t:,} parse answers; truncation always toward zero changes {sens_trunc:,}; plus without the seconds + seconds overflow changes {sens_plus:,}')
```

```text
394,080 lines, 19 operations: differing 0; parse texts accepted 10,737 of 20,000
sensitivity: an empty lower-case t rejected too changes 98 parse answers; truncation always toward zero changes 475; plus without the seconds + seconds overflow changes 4
```

## 4. Timed: what the two-field design costs
```java
import java.time.Duration;
// nanoseconds per call: Duration arithmetic next to plain long nanoseconds (best of 5 rounds of 2,000,000 calls)
public class DurTimed {
    static long sink;
    interface Op { long run(int i); }
    static double ns(Op op) { double best = 1e18; for (int r = 0; r < 5; r++) { long t = System.nanoTime(); long s = 0; for (int i = 0; i < 2_000_000; i++) s += op.run(i); sink += s; best = Math.min(best, (System.nanoTime() - t) / 2e6); } return best; }
    public static void main(String[] a) {
        Duration d = Duration.ofSeconds(5_415, 500_000_000); long dn = d.toNanos();
        Duration[] small = new Duration[1024]; long[] smallN = new long[1024]; for (int i = 0; i < 1024; i++) { small[i] = Duration.ofMillis(i * 37L - 9_000); smallN[i] = small[i].toNanos(); }
        String txt = "PT1H30M15.5S";
        for (int w = 0; w < 2; w++) { ns(i -> smallN[i & 1023] + dn); ns(i -> d.plus(small[i & 1023]).getNano()); ns(i -> d.multipliedBy(i & 7).getNano()); ns(i -> Duration.parse(txt).getNano()); }
        System.out.printf("long nanos + long nanos            %6.2f ns%n", ns(i -> smallN[i & 1023] + dn));
        System.out.printf("Duration.plus                      %6.2f ns%n", ns(i -> d.plus(small[i & 1023]).getNano()));
        System.out.printf("long nanos * k                     %6.2f ns%n", ns(i -> dn * (i & 7)));
        System.out.printf("Duration.multipliedBy(k)           %6.2f ns%n", ns(i -> d.multipliedBy((i & 7) + 2).getNano()));
        System.out.printf("Duration.dividedBy(k)              %6.2f ns%n", ns(i -> d.dividedBy((i & 7) + 2).getNano()));
        System.out.printf("Duration.toMillis                  %6.2f ns%n", ns(i -> small[i & 1023].toMillis()));
        System.out.printf("Duration.compareTo                 %6.2f ns%n", ns(i -> small[i & 1023].compareTo(d)));
        System.out.printf("Duration.toString                  %6.2f ns%n", ns(i -> small[i & 1023].toString().length()));
        System.out.printf("Duration.parse(\"PT1H30M15.5S\")     %6.2f ns%n", ns(i -> Duration.parse(txt).getNano()));
    }
}
```

Real output (JDK 21):

```text
long nanos + long nanos              2.31 ns
Duration.plus                        4.48 ns
long nanos * k                       1.97 ns
Duration.multipliedBy(k)            83.84 ns
Duration.dividedBy(k)               93.44 ns
Duration.toMillis                    2.91 ns
Duration.compareTo                   2.17 ns
Duration.toString                   43.78 ns
Duration.parse("PT1H30M15.5S")     296.83 ns
```

Over 7 runs (best of 5 rounds of 2,000,000 calls each):

| Operation | ns per call |
|---|---|
| `long` nanos + `long` nanos | 2.18–2.95 |
| `Duration.plus` | 4.33–6.96 |
| `long` nanos × k | 1.92–3.74 |
| `Duration.multipliedBy(k)` | 78–90 |
| `Duration.dividedBy(k)` | 90–97 |
| `Duration.toMillis` | 2.91–3.29 |
| `Duration.compareTo` | 1.95–3.32 |
| `Duration.toString` | 42–47 |
| `Duration.parse("PT1H30M15.5S")` | 207–312 |

What it shows:
- `plus`, `toMillis` and `compareTo` are a few ns: a few `long` operations and one small object (which the JIT may not even allocate, from memory: escape analysis).
- `multipliedBy` and `dividedBy` are **12–21×** slower than `plus`: they build `BigDecimal`s and a `BigInteger`. In a hot loop, multiply `toNanos()` with `Math.multiplyExact` instead.
- `parse` costs a regex match and several `parseLong`s; parse configuration once, not per request.

## 5. Patterns in production practice
- **Timeouts and intervals in config:** Spring Boot binds `Duration` from `30s`, `500ms` or ISO text (from memory); keep `Duration` in your API so units can't be mixed up (`connectTimeout(Duration)` instead of `int timeoutMillis`).
- **Measuring elapsed time:** `long start = System.nanoTime(); … Duration.ofNanos(System.nanoTime() - start)`. Never `Instant.now()` differences for benchmarks (the wall clock can jump, from memory).
- **Displaying a duration:** use the parts (`toHoursPart()` etc.) only for **non-negative** values; for a negative one, format `d.abs()` and put one `-` in front.
- **Buckets and rounding:** `truncatedTo` for positive durations is fine; for negative ones, or to be safe, do it on `toNanos()` with `Math.floorDiv` or plain `/` as you intend (Day 121).
- **Sums of many durations:** `plus` throws on overflow (good); the range is ±292 billion years in seconds, so overflow means a bug like `Duration.ofSeconds(Long.MAX_VALUE)` used as "infinite". Use `Optional<Duration>` or a named constant instead of a magic maximum.
- **Hot paths:** keep `long` nanoseconds internally and convert at the edges; `multipliedBy`/`dividedBy` are the expensive ones.
- **Comparing:** `compareTo`, or `equals` (both fields). `toMillis()` comparisons lose the sub-millisecond part.

## 6. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `Duration.ofSeconds(s, adj)` / `ofMillis` / `ofNanos` | build and normalise (nanos 0..999,999,999) |
| `getSeconds()` / `getNano()` | the two fields as stored |
| `plus` / `minus` / `negated` / `abs` | arithmetic with overflow checks (`ArithmeticException`) |
| `multipliedBy` / `dividedBy(long)` | through `BigDecimal`; `dividedBy` rounds toward zero |
| `toMillis` / `toNanos` / `toMinutes` | whole units; exact, or `ArithmeticException` |
| `toSecondsPart` / `toMillisPart` | fields for display; surprising for negative values |
| `truncatedTo(unit)` | drop smaller units; units must divide a day (quirk 1 for negatives) |
| `Duration.parse` / `toString` | ISO-8601 text: `PT1H30M15.5S` |
| `Math.floorDiv` / `floorMod` / `addExact` / `multiplyExact` | the normalising and the overflow checks (Day 121) |
| `BigDecimal.valueOf(nanos, 9)` | the nanos as a decimal with 9 places: 500,000,000 → 0.500000000 |
| `Pattern.CASE_INSENSITIVE` | ASCII letters match either case |
| `Long.parseLong(text, start, end, 10)` | parses a slice without making a substring (JDK 9+) |
| `DateTimeParseException` | what `parse` throws, also for overflow |

## 7. Common mistakes
1. **Reading `getSeconds()` as "the seconds"** of a negative duration: −0.5 s gives −1.
2. **Formatting with the parts** for negative values: −0.5 s gives seconds part −1 and millis part 500, so "−1.500".
3. **`toMinutes()` ≠ `toMillis() / 60,000`** for negative fractions (−59.5 s: −1 vs 0).
4. **`Duration.ofSeconds(Long.MAX_VALUE)` as "forever":** any `plus` throws, and `negated()` of `Long.MIN_VALUE` seconds throws.
5. **Assuming `P1D` is a calendar day:** it's always 86,400 s; for "same time tomorrow" across a daylight-saving change use `Period` or `ZonedDateTime.plusDays` (from memory).
6. **Expecting `P1W`, `P1M` or `P1Y` to parse:** only D, H, M, S (`P1M` is rejected because M needs a `T` before it).
7. **More than 9 fraction digits:** `PT0.1234567891S` is rejected, not rounded.
8. **`multipliedBy` in a hot loop:** about 12–21× the cost of `plus`.
9. **`truncatedTo` on negative durations** without testing whole days (quirk 1).
10. **Comparing durations through `toMillis()`:** loses nanoseconds and can overflow.
11. **Trusting `"PT"` + your own string building:** easy to get the sign of the fraction wrong; use `toString()` or test against it.

## 8. Every-corner checklist
- [ ] Negative fractions: −0.5 s = (−1, 500,000,000); −1.5 s = (−2, 500,000,000).
- [ ] `toString`: `PT0S`, `PT0.05S` (leading zeros kept), `PT-0.5S` (the `-0`), `PT-1M-30.5S` (every field signed), `PT48H1M` (no days).
- [ ] `parse`: comma or point; `pt1h`; signs on each field and in front; `PT1.S`; reject `PT`, `P1DT`, `P1W`, 10 fraction digits, spaces; but `P1Dt` is accepted.
- [ ] Overflow: `toMillis`, `toNanos`, `plus`, `multipliedBy`, `negated` of `Long.MIN_VALUE` seconds; `parse` turns it into `DateTimeParseException`.
- [ ] `ofNanos(Long.MIN_VALUE).toNanos()` gives `Long.MIN_VALUE` back.
- [ ] `dividedBy` rounds toward zero: −7 ns / 2 = −3 ns.
- [ ] `truncatedTo(SECONDS)` of −23:59:59.5 is −24 h (quirk 1).
- [ ] `compareTo` uses both fields; `equals` too.
- [ ] Tests: the JDK, a total-nanoseconds truth, another language with its own parser, a grid at every limit, planted bugs.

## 9. Interview questions with answers
1. **How is a `Duration` stored?** A `long` of seconds and an `int` of nanos that is always 0..999,999,999; negative values have a negative seconds field and a positive fraction.
2. **Why is `Duration.ofMillis(-500).getSeconds()` −1?** Because the nanos can't be negative: −0.5 = −1 + 0.5.
3. **What does `ofSeconds(s, nanoAdjustment)` do with a big or negative adjustment?** Adds `floorDiv(adj, 10⁹)` to the seconds (with `addExact`) and keeps `floorMod(adj, 10⁹)`.
4. **Does `Duration` overflow silently?** No: `plus`, `toMillis`, `toNanos`, `multipliedBy` use exact maths or `BigDecimal` and throw `ArithmeticException`.
5. **`toMinutes()` vs `toMinutesPart()`?** The whole duration in minutes (toward zero, from the seconds field) vs the 0..59 field of an h:m:s display.
6. **How does `toString` keep `0.05` from becoming `0.5`?** It appends `nanos + 10⁹` (a 10-digit number starting with 1), strips trailing zeros, then replaces the `1` with the decimal point.
7. **What does `parse` accept?** `[-+]P[nD][T[nH][nM][n[.,]fS]]`, case-insensitive, each number signed, up to 9 fraction digits, at least one field, and no empty `T` (upper case).
8. **Why are `multipliedBy` and `dividedBy` slow?** They go through `BigDecimal` to be exact for every value, including near the limits.
9. **Duration vs Period?** Exact seconds vs calendar units; `P1D` as a Duration is 24 h, as a Period it is one calendar day.
10. **Is `Duration` immutable and thread-safe?** Yes: final fields, every operation returns a new object (or the same one when nothing changes).

## 10. Scenario-based questions
1. **"Our 'time remaining' shows −1:00.500 instead of −0:00.500."** It formats a negative duration with `toSecondsPart()` and `toMillisPart()`. Format `abs()` and add one minus sign.
2. **"A job scheduler crashed with ArithmeticException in Duration.plus."** Someone used `Duration.ofSeconds(Long.MAX_VALUE)` as "never". Model "no timeout" explicitly.
3. **"Config `timeout: PT0.1234567891S` fails at startup."** More than 9 fraction digits; Java rejects it rather than rounding.
4. **"Negative offsets bucketed by `truncatedTo(SECONDS)` put −86,399.5 s into the −86,400 bucket."** Quirk 1. Bucket on `toNanos()` with the rounding you intend.
5. **"Our metrics code spends 10% of its CPU in BigDecimal."** It averages durations with `dividedBy`. Use `long` nanoseconds in the hot path.
6. **"Two services disagree whether `P1Dt` is valid."** Java accepts it and a stricter parser doesn't. Normalise to `toString()` output before storing or comparing.

## 11. Practice tasks and quick revision
**Practice:** [day-122-practice-problems.md](day-122-practice-problems.md): 12 problems.

**Tasks:**
1. Write a formatter that prints any `Duration` as `-1:02:03.5` style text with one sign, and test it against `toString()` on random values.
2. Rewrite `truncatedTo` so it always rounds toward zero, and test it on −86,399.5 s and −23:59:59.5.
3. Measure how many `BigDecimal` objects one `multipliedBy` call makes, with a heap profiler or `-Xlog:gc` and a loop.

**Quick revision:**
- Two fields: `long seconds`, `int nanos` in 0..999,999,999; −0.5 s = (−1, 0.5 s).
- Factories normalise with `floorDiv` / `floorMod`; arithmetic throws on overflow.
- `toMillis` / `toNanos` step back one second first, for `Long.MIN_VALUE`.
- `toX` from the seconds field, toward zero; `toXPart` fields are odd for negatives.
- `toString`: sign on every field, leading-1 trick for the fraction; `parse`: one regex, D H M S only, ≤ 9 fraction digits.
- `multipliedBy` / `dividedBy`: `BigDecimal`, toward zero, about 12–21× slower than `plus`.
- Three quirks: `truncatedTo` at whole negative days, `P1Dt`, `plus` near `Long.MIN_VALUE`.
