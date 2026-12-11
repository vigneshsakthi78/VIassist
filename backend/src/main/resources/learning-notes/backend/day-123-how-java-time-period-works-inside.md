# Backend Day 123: How `java.time.Period` Works Inside (a `Period` is just **three separate `int`s**: years, months and days, and Java **never mixes them**: `P1Y` is not equal to `P12M`, `P1M` is not `P30D`, and `P1Y-13M` stays exactly that until you call `normalized()`. All the calendar meaning is added only when the period meets a date: `date.plus(period)` adds **all the months in one step** (years × 12 + months, with month-end clamping, so 31 Jan + `P1M` = 28 Feb), **then** the days. `Period.between` counts the month difference and the day difference and borrows one month when their signs disagree. Testing 390,000 calls on this box found it correct but full of surprises: 29 Feb 2024 → 28 Feb 2025 is `P11M30D`, not one year; going **backwards** in time, `start.plus(between(start, end))` misses `end` in 739 of 13,577 backward pairs; and `P306783379W` throws a raw `ArithmeticException` instead of a parse error)

**Goal:**
- Know every line that matters in `java.time.Period` (JDK 21): the three fields, `create` and the `ZERO` singleton, `of` / `ofWeeks`, `parse`, `toString`, `plus` / `minus` / `multipliedBy` / `negated`, `normalized`, `toTotalMonths`, `isZero` / `isNegative`, `equals` / `hashCode`, `addTo` / `subtractFrom`, and `Period.between` (which is `LocalDate.until`).
- Know the traps: `equals` compares fields, not lengths; `P2W` is stored as 14 days and prints `P14D`; `date.plus(P1M).plus(P1M)` can differ from `date.plus(P2M)`; adding months first and then days matters (`2023-01-30 + P1M2D` = 2 Mar, not 1 Mar); `between` is not symmetric and its backward answers don't always add back.
- Know the costs on this box: `Period.between` about 9.12–15.42 ns, `date.plus(period)` 12.66–14.51 ns, `Period.toString` 28.80–45.96 ns and `Period.parse` 163.36–243.78 ns.
- Ready for: "How is a Period stored?", "Is `P1Y` equal to `P12M`?", "Period vs Duration?", "How do you compute someone's age?", "Why did adding one month twice lose a day?".

**Run:** `javac PerLab.java && java PerLab` on JDK 21 (about 9 s: how the fields are stored, `parse` corners, adding a period to a date, `between` examples, then 30,000 random rounds through 13 operations three ways, then 10 planted bugs each re-running all of it). The timed part: `javac PerTimed.java && java PerTimed` (about 25 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** this box's `lib/src.zip` turned out to be a **broken link** (it points to a folder that isn't installed), so I read `java/time/Period.java` and `LocalDate.java` from the OpenJDK **jdk21u** repository on GitHub (the JDK 21 update line). Section 1 quotes them (comments removed). Because that is not byte-for-byte the installed copy, **every rule was then checked against the installed JDK** by the lab below: 0 differences in 390,000 calls. Anything about other versions, other languages and Spring Boot is **from memory**.
- **My rebuilt version** (record `P` plus a few date functions on plain numbers) copies that logic line for line. Every operation runs three ways: mine, the real `Period`/`LocalDate`, and a **truth** that shares no code with either: plain `long` maths for the field operations, and a **proleptic `GregorianCalendar`** (Java's old calendar class, set to use Gregorian rules for all years) for adding to dates. The truth only works for years 1 to 9,999, so it is skipped for the edge rounds near year ±999,999,999 and for results outside that range: 257,360 of the 390,000 calls were compared with it.
- **`between` has its own truth:** "the most whole months that don't pass the end, then the remaining days", computed with `GregorianCalendar`. The JDK agrees with that on every pair **except** 97 forward and 739 backward pairs out of 27,000, and the lab checks that every one of them involves a month end that had to be clamped. Those are explained in section 1, not hidden.
- `PerLab` printed the same output on 6 runs (md5 `316f1c90`), and the pasted output is a 7th. `PerTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **Checked by a separate program:** `java PerLab FILE` dumps every call with the JDK's answer. `xcheck.py` (Python 3.13.5) recomputes all 390,000 with Python integers, its own day numbers (Python's `datetime` plus a 400-year cycle, so any year works) and a **hand-written parser with no regular expression**. 0 differ. To make sure it can disagree, it also counts what would change if `between` were greedy (864 answers: the lab's 836 in years 1..9,999 plus 28 near the year limits) and if the weeks overflow were a parse error (166 answers).
- **What I changed after a run, disclosed:**
  - The first truth for dates passed huge month counts to `GregorianCalendar.add`, which takes an `int`, and let it wander into years before 1 (it counts those as "BC" with positive years). That gave 1,139 false "JDK != truth" lines, all from the truth's side. I limited the truth to years 1..9,999 at every step (after the months and after the days); now 0.
  - The first check of the `between` quirk ("every difference is a clamped month end") was too narrow and said `false`: it only looked at the JDK's month count, but the 97 **forward** differences clamp on the greedy side (29 Feb + 12 months = 28 Feb). I check both sides now, and it says `true`.
  - Counters were split after the first run so `between` pairs are reported apart, and the numbers got thousands separators. The results did not change.
  - **Weak spots, kept:** `YEARS_THEN_MONTHS` is caught by only 129 calls (it needs a 29 Feb, or a 31st, plus both years and months), and `FEB_ALWAYS_28` by 423 (only February results in leap years with day 29).

**What you'll be able to do after this:**
- Explain how a `Period` is stored, predict `toString`, `normalized`, `equals` and `hashCode` for any three numbers, and read and write ISO-8601 periods exactly like Java.
- Predict `date.plus(period)` and `Period.between(a, b)` around month ends and leap days, including the backward-in-time surprises.
- Choose between `Period`, `Duration` and plain day counts for ages, billing cycles, deadlines and reports.

---

## 1. Simple explanation
> **In one line:** a `Period` is a note saying "move the calendar by Y years, M months and D days"; it doesn't know how long that is until you apply it to a real date.
>
> **Picture:** three separate dials on a time machine: a year dial, a month dial and a day dial. Setting the month dial to 14 doesn't move the year dial. Only when you press "go" from a real date does the machine work out where you land, and a short month can make it land early (31 Jan + 1 month stops at 28 Feb because there is no 31 Feb).

**Why Java has both `Duration` (Day 122) and `Period`:** a `Duration` is an exact amount of time (seconds and nanos). A `Period` is a **calendar** amount: "one month" is 28, 29, 30 or 31 days depending on where you start, so it can't be stored as seconds. That is why a `Period` keeps three separate numbers and does almost nothing with them on its own.

### 1.1 The fields and the ZERO singleton (from the JDK 21 source)

```java
public final class Period implements ChronoPeriod, Serializable {
    public static final Period ZERO = new Period(0, 0, 0);
    private final int years;
    private final int months;
    private final int days;

    private static Period create(int years, int months, int days) {
        if ((years | months | days) == 0) {        // all three zero -> always the same object
            return ZERO;
        }
        return new Period(years, months, days);
    }
    public boolean isZero() { return (this == ZERO); }            // identity, safe only because of create()
    public boolean isNegative() { return years < 0 || months < 0 || days < 0; }
    public static Period ofWeeks(int weeks) { return create(0, 0, Math.multiplyExact(weeks, 7)); }
```

- **Three `int`s**, each can be anything from −2,147,483,648 to 2,147,483,647, and each can have its **own sign**: `P1Y-2M` is legal (one year minus two months).
- **`(years | months | days) == 0`:** `|` is bitwise OR (Day 71). The result is 0 only if every bit of all three is 0, so only if all three are 0. One test instead of three.
- **`isZero()` uses `==` (same object):** this only works because **every** way of making a period (`of`, `parse`, `plus`, `between`, even deserialising) goes through `create`, which hands back the one `ZERO` object. The lab's planted bug `NO_ZERO_SINGLETON` (skip that in `create`) makes `isZero()` say `false` for `Period.of(0, 0, 0)`: caught 838 times.
- **`isNegative()` is true if ANY field is negative:** `P1Y-1D` is "negative" though it is almost a year forward.
- **Weeks don't exist inside:** `ofWeeks(2)` stores 14 days and prints `P14D`.

### 1.2 Arithmetic: field by field, never carrying

```java
    public Period plus(TemporalAmount amountToAdd) {
        Period isoAmount = Period.from(amountToAdd);
        return create(Math.addExact(years, isoAmount.years),
                      Math.addExact(months, isoAmount.months),
                      Math.addExact(days, isoAmount.days));
    }
    public Period multipliedBy(int scalar) {
        if (this == ZERO || scalar == 1) { return this; }
        return create(Math.multiplyExact(years, scalar), Math.multiplyExact(months, scalar), Math.multiplyExact(days, scalar));
    }
    public Period negated() { return multipliedBy(-1); }
    public long toTotalMonths() { return years * 12L + months; }   // 12L: done in long, can't overflow
    public Period normalized() {
        long totalMonths = toTotalMonths();
        long splitYears = totalMonths / 12;
        int splitMonths = (int) (totalMonths % 12);
        if (splitYears == years && splitMonths == months) { return this; }
        return create(Math.toIntExact(splitYears), splitMonths, days);
    }
```

- **No carrying, ever:** `P11M` + `P1M` = `P12M`, not `P1Y`. `P30D` + `P1D` = `P31D`, never a month (a month has no fixed length).
- **Overflow throws** (`addExact`, `multiplyExact`, Day 121): `P2147483647D` + `P1D` → `ArithmeticException`. `negated()` of `Period.ofDays(Integer.MIN_VALUE)` throws too.
- **`normalized()` only touches years and months**, and divides **toward zero** (Java's `/` and `%`): `P1Y-13M` → total −1 month → `P-1M`; `P-1Y13M` → total +1 → `P1M`; `P0Y-25M` → `P-2Y-1M`. Days are never moved. With `Math.floorDiv` instead (planted bug `NORMALIZE_FLOOR`), −1 month would become `P-1Y11M`: caught 13,170 times.
- **`normalized()` can throw:** `P2147483647Y12M` has 2,147,483,648 whole years → `Math.toIntExact` → `ArithmeticException`.

**Dry run: `Period.of(1, -13, 5).normalized()`**
1. totalMonths = 1 × 12 + (−13) = −1.
2. splitYears = −1 / 12 = 0 (toward zero); splitMonths = −1 % 12 = −1.
3. (0, −1) ≠ (1, −13), so `create(0, -1, 5)` → `P-1M5D`.

### 1.3 equals, hashCode and toString

```java
    public boolean equals(Object obj) {
        if (this == obj) { return true; }
        return (obj instanceof Period other) && years == other.years && months == other.months && days == other.days;
    }
    public int hashCode() { return years + Integer.rotateLeft(months, 8) + Integer.rotateLeft(days, 16); }
    public String toString() {
        if (this == ZERO) { return "P0D"; }
        StringBuilder buf = new StringBuilder();
        buf.append('P');
        if (years != 0) { buf.append(years).append('Y'); }
        if (months != 0) { buf.append(months).append('M'); }
        if (days != 0) { buf.append(days).append('D'); }
        return buf.toString();
    }
```

- **`equals` compares the three fields**, so `P1Y` ≠ `P12M` and `P1M` ≠ `P30D`. To compare "year-month amounts", compare `normalized()` (then `P1Y` equals `P12M`), and remember days still aren't converted.
- **`hashCode`:** `rotateLeft(x, 8)` moves the bits of `x` 8 places to the left, and the bits that fall off the top come back at the bottom. The three fields land on roughly different bit ranges, but they **overlap**: `P256Y` and `P1M` both hash to 256. Equal periods always have equal hashes (required); different ones sometimes collide (allowed).
- **`toString`** writes only non-zero fields, each with its own sign: `P-1Y2M`, `P1Y-13M`. Zero is `P0D`. Weeks never appear.

### 1.4 parse: one regular expression and two small rules

```java
    private static final Pattern PATTERN = Pattern.compile(
        "([-+]?)P(?:([-+]?[0-9]+)Y)?(?:([-+]?[0-9]+)M)?(?:([-+]?[0-9]+)W)?(?:([-+]?[0-9]+)D)?", Pattern.CASE_INSENSITIVE);

    public static Period parse(CharSequence text) {
        Matcher matcher = PATTERN.matcher(text);
        if (matcher.matches()) {
            int negate = (charMatch(text, matcher.start(1), matcher.end(1), '-') ? -1 : 1);
            ... // yearStart, monthStart, weekStart, dayStart = where groups 2..5 start (-1 if absent)
            if (yearStart >= 0 || monthStart >= 0 || weekStart >= 0 || dayStart >= 0) {
                try {
                    int years = parseNumber(text, yearStart, yearEnd, negate);
                    int months = parseNumber(text, monthStart, monthEnd, negate);
                    int weeks = parseNumber(text, weekStart, weekEnd, negate);
                    int days = parseNumber(text, dayStart, dayEnd, negate);
                    days = Math.addExact(days, Math.multiplyExact(weeks, 7));
                    return create(years, months, days);
                } catch (NumberFormatException ex) {
                    throw new DateTimeParseException("Text cannot be parsed to a Period", text, 0, ex);
                }
            }
        }
        throw new DateTimeParseException("Text cannot be parsed to a Period", text, 0);
    }
    private static int parseNumber(CharSequence text, int start, int end, int negate) {
        if (start < 0 || end < 0) { return 0; }
        int val = Integer.parseInt(text, start, end, 10);
        try { return Math.multiplyExact(val, negate); }
        catch (ArithmeticException ex) { throw new DateTimeParseException("Text cannot be parsed to a Period", text, 0, ex); }
    }
```

Read the pattern piece by piece:
- `([-+]?)` an optional sign for the whole period, then `P` (or `p`: the pattern ignores ASCII case).
- Then up to four optional groups **in this order**: number + `Y`, number + `M`, number + `W`, number + `D`. Each number may have its own sign. `(?: … )?` means "an optional group that isn't captured by itself".
- **At least one** of the four must be present (`P` alone fails), and there is **no `T`** (time parts like `PT1H` belong to `Duration`).

The two rules on top:
- **The front `-` flips every field:** `-P1Y-2M` → years −1, months +2 → `P-1Y2M`.
- **Weeks are turned into days:** days + weeks × 7, with exact maths.

**The parse quirks (all measured, section 3):**
- **`P306783379W` throws a plain `ArithmeticException`, not a `DateTimeParseException`.** 306,783,379 × 7 doesn't fit an `int`; `multiplyExact` throws, and the `catch` only catches `NumberFormatException`. Code that catches `DateTimeParseException` around `Period.parse(userInput)` will crash on this input. (`P306783378W` = 2,147,483,646 days is fine.)
- **`-P-2147483648D` fails** (flipping −2,147,483,648 overflows) and **`-P2147483648D` fails** (`Integer.parseInt` can't read 2,147,483,648 first), so the smallest `int` of days can only be written `P-2147483648D`.
- Leading zeros and `+` signs are fine (`P0001D`, `+P+3D`); `P-0D` is zero; fractions (`P1.5D`), repeats (`P1W1W`) and wrong order (`P1D1Y`) are rejected.

### 1.5 Adding a Period to a date: all months in one step, then days

```java
    public Temporal addTo(Temporal temporal) {
        validateChrono(temporal);
        if (months == 0) {
            if (years != 0) { temporal = temporal.plus(years, YEARS); }
        } else {
            long totalMonths = toTotalMonths();
            if (totalMonths != 0) { temporal = temporal.plus(totalMonths, MONTHS); }
        }
        if (days != 0) { temporal = temporal.plus(days, DAYS); }
        return temporal;
    }
```

And from `LocalDate` (what `plus(…, MONTHS)` ends up calling):

```java
    public LocalDate plusMonths(long monthsToAdd) {
        if (monthsToAdd == 0) { return this; }
        long monthCount = year * 12L + (month - 1);
        long calcMonths = monthCount + monthsToAdd;
        int newYear = YEAR.checkValidIntValue(Math.floorDiv(calcMonths, 12));   // throws outside -999,999,999..999,999,999
        int newMonth = Math.floorMod(calcMonths, 12) + 1;
        return resolvePreviousValid(newYear, newMonth, day);
    }
    private static LocalDate resolvePreviousValid(int year, int month, int day) {
        switch (month) {
            case 2 -> day = Math.min(day, IsoChronology.INSTANCE.isLeapYear(year) ? 29 : 28);
            case 4, 6, 9, 11 -> day = Math.min(day, 30);
        }
        return new LocalDate(year, month, day);
    }
```

- **Months are counted on one long line** (year × 12 + month − 1), then split back with `floorDiv` / `floorMod` (Day 121), so going back from January works: 2023-01 − 1 month = 2022-12.
- **Clamping ("resolve previous valid"):** if the day doesn't exist in the new month, use the month's last day. 31 Jan → 28 Feb (29 in a leap year); 31 May + 1 month → 30 Jun.
- **One clamp for years and months together:** 29 Feb 2024 + `P1Y1M` = 13 months = **29 Mar 2025**. Adding the year first (→ 28 Feb 2025) and then the month would give 28 Mar (planted bug `YEARS_THEN_MONTHS`).
- **Days after months:** 30 Jan 2023 + `P1M2D` → 28 Feb (clamped) + 2 = **2 Mar**. Days first would give 1 Feb + 1 month = 1 Mar (planted bug `DAYS_FIRST`, caught 12,892 times).
- **Clamping loses information:** 31 Jan + `P1M` + `P1M` = 28 Mar, but 31 Jan + `P2M` = 31 Mar. Always add from the original anchor date.

### 1.6 Period.between: month difference, day difference, one borrow

```java
    public Period until(ChronoLocalDate endDateExclusive) {     // Period.between(start, end) calls start.until(end)
        LocalDate end = LocalDate.from(endDateExclusive);
        long totalMonths = end.getProlepticMonth() - this.getProlepticMonth();   // year * 12 + month - 1 for each
        int days = end.day - this.day;
        if (totalMonths > 0 && days < 0) {
            totalMonths--;
            LocalDate calcDate = this.plusMonths(totalMonths);
            days = (int) (end.toEpochDay() - calcDate.toEpochDay());
        } else if (totalMonths < 0 && days > 0) {
            totalMonths++;
            days -= end.lengthOfMonth();
        }
        long years = totalMonths / 12;
        int months = (int) (totalMonths % 12);
        return Period.of(Math.toIntExact(years), months, days);
    }
```

**Dry run 1 (forward, needs a borrow): 15 Jan 2023 → 10 Mar 2023**
1. totalMonths = (2023×12 + 2) − (2023×12 + 0) = 2. days = 10 − 15 = −5.
2. Months positive, days negative → borrow: totalMonths = 1; calcDate = 15 Jan + 1 month = 15 Feb.
3. days = 10 Mar − 15 Feb = 23 (February 2023 has 28 days: 13 left in Feb + 10).
4. `P1M23D`. Check: 15 Jan + 1 month = 15 Feb, + 23 days = 10 Mar ✓.

**Dry run 2 (backward): 10 Mar 2023 → 15 Jan 2023**
1. totalMonths = −2, days = 15 − 10 = +5.
2. Months negative, days positive → totalMonths = −1, days = 5 − (length of **January**, the end's month) = 5 − 31 = −26.
3. `P-1M-26D`. Not the mirror of `P1M23D`! Going forward the borrowed month was February (28 days), going backward the formula uses January (31 days). **`between(a, b)` is not always `between(b, a).negated()`.**

**Dry run 3 (the leap-day birthday): 29 Feb 2024 → 28 Feb 2025**
1. totalMonths = 12, days = 28 − 29 = −1 → borrow: totalMonths = 11; calcDate = 29 Feb 2024 + 11 months = 29 Jan 2025.
2. days = 28 Feb − 29 Jan = 30. Result `P11M30D`: **not a whole year**, so someone born on 29 Feb is still 0 on 28 Feb 2025 by `getYears()`, and turns 1 on 1 Mar (`P1Y1D`). A "greedy" count would say 29 Feb 2024 + 12 months = 28 Feb 2025 (clamped), so exactly 1 year. These are the 97 forward differences: a legal, different convention, not a bug.

**Dry run 4 (backward, does not add back): 31 Mar 2023 → 28 Feb 2023**
1. totalMonths = −1, days = 28 − 31 = −3. Signs agree, no adjustment → `P-1M-3D`.
2. Adding it back: 31 Mar − 1 month = 28 Feb (clamped!), − 3 days = **25 Feb**, not 28 Feb.
3. The formula subtracted days as if "31 Feb" existed. That is the backward quirk: in the lab's 27,000 random pairs, the JDK differs from the greedy answer on **739** backward pairs, and `start.plus(between(start, end))` misses `end` on **739** backward pairs too (the same count; the lab counts them separately, not pair by pair), while every forward pair adds back correctly (0 failures).

**So what is the rule you can rely on?** For `end ≥ start`: `start.plus(Period.between(start, end))` always equals `end` (0 failures in 13,423 forward pairs; and section 1.5's months-then-days order is what makes this work). For `end < start`, don't rely on it; compute `Period.between(end, start)` and think of it as "how long ago".

---

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Period** | a calendar amount: years, months and days as three separate `int`s |
| **Duration** | an exact amount of time: seconds and nanoseconds (Day 122) |
| **ISO-8601 period text** | `PnYnMnWnD`, e.g. `P1Y2M3D`; Java's `Period.parse` accepts weeks too, never a `T` part |
| **normalise** | here: move whole 12-month groups into years (toward zero); days are never touched |
| **proleptic month** | `year × 12 + (month − 1)`: all months on one number line, so differences are a subtraction |
| **clamping / "resolve previous valid"** | when the day doesn't exist in the target month, use the month's last day |
| **epoch day** | days since 1970-01-01 (negative before it); turns date differences into subtraction |
| **singleton** | the one shared object for a value; here `Period.ZERO` |
| **rotateLeft(x, k)** | shift the 32 bits of `x` left by `k`, with the bits that fall off coming back on the right |
| **inclusive / exclusive** | `between(start, end)` counts `start` but not `end`: 1 Jan → 2 Jan is `P1D` |
| **greedy months** | the most whole months you can add to the start without passing the end; the lab's truth for `between` |
| **proleptic Gregorian** | today's leap-year rules applied to all years, even before 1582; `LocalDate` works this way |

---

## 3. The program: Period rebuilt, next to the JDK's

What it does, in order:
1. **Storage:** eight texts, their fields, total months, `normalized()` and `isNegative()`; `equals` and a `hashCode` collision.
2. **parse corners:** 20 texts, including the three quirks.
3. **Adding to dates:** seven examples, each also done "days first" and "years then months" to show why the order matters.
4. **between:** nine pairs, each next to the greedy answer and whether adding it back reaches the end.
5. **30,000 random rounds:** each round calls 13 operations (`plus`, `minus`, `multipliedBy`, `normalized`, `toTotalMonths`, `isZero`, `isNegative`, `hashCode`, `toString`, `parse`, `addTo`, `subtractFrom`, `between`) on mine and on the JDK, and where possible on the truth. Random numbers lean on the edges (0, ±1, ±12, ±13, `int` limits, 306,783,378/9 for weeks); random dates lean on month ends, leap days and the years 1900, 2000, 2100. Every 10th round uses dates near the limits of `LocalDate` (year ±999,999,999) to test the "out of range" paths.
6. **Planted bugs:** ten small changes to my version, each switched on in turn while all 30,000 rounds run again; "caught" counts calls where mine then differs from the JDK.

```java
// java.time.Period rebuilt (JDK 21 logic, record P below) next to the real Period and an independent truth
import java.time.*; import java.time.format.DateTimeParseException; import java.util.*; import java.util.regex.*; import java.io.*;
public class PerLab {
    static String BUG = "";                                   // which planted bug is switched on ("" = none)
    // ---- my Period: three ints, nothing else ----
    record P(int y, int m, int d) {
        static final P ZERO = new P(0, 0, 0);
        static P create(int y, int m, int d) { return (y | m | d) == 0 && !BUG.equals("NO_ZERO_SINGLETON") ? ZERO : new P(y, m, d); }
        boolean isZero() { return this == ZERO; }             // identity, exactly like the JDK
        boolean isNegative() { return y < 0 || m < 0 || d < 0; }
        P plus(P o) { return create(Math.addExact(y, o.y), Math.addExact(m, o.m), Math.addExact(d, o.d)); }
        P minus(P o) { return create(Math.subtractExact(y, o.y), Math.subtractExact(m, o.m), Math.subtractExact(d, o.d)); }
        P times(int k) {
            if (this == ZERO || k == 1) return this;
            if (BUG.equals("MULTIPLY_WRAPS")) return create(y * k, m * k, d * k);
            return create(Math.multiplyExact(y, k), Math.multiplyExact(m, k), Math.multiplyExact(d, k));
        }
        long totalMonths() { return y * 12L + m; }
        P normalized() {
            long t = totalMonths(); long sy = t / 12; int sm = (int) (t % 12);
            if (BUG.equals("NORMALIZE_FLOOR")) { sy = Math.floorDiv(t, 12); sm = (int) Math.floorMod(t, 12); }
            if (sy == y && sm == m) return this;
            return create(Math.toIntExact(sy), sm, d);
        }
        public int hashCode() { return BUG.equals("HASH_NO_ROTATE") ? y + m + d : y + Integer.rotateLeft(m, 8) + Integer.rotateLeft(d, 16); }
        public String toString() {
            if (this == ZERO) return "P0D";
            StringBuilder b = new StringBuilder("P");
            if (y != 0) b.append(y).append('Y');
            if (m != 0) b.append(m).append('M');
            if (d != 0) b.append(d).append('D');
            return b.toString();
        }
        static final Pattern PAT = Pattern.compile("([-+]?)P(?:([-+]?[0-9]+)Y)?(?:([-+]?[0-9]+)M)?(?:([-+]?[0-9]+)W)?(?:([-+]?[0-9]+)D)?", Pattern.CASE_INSENSITIVE);
        static P parse(String t) {
            Matcher x = PAT.matcher(t);
            if (x.matches() && (x.start(2) >= 0 || x.start(3) >= 0 || x.start(4) >= 0 || x.start(5) >= 0)) {
                int neg = x.end(1) == x.start(1) + 1 && t.charAt(x.start(1)) == '-' ? -1 : 1;
                try {
                    int yy = num(t, x.start(2), x.end(2), neg), mm = num(t, x.start(3), x.end(3), neg), ww = num(t, x.start(4), x.end(4), neg), dd = num(t, x.start(5), x.end(5), neg);
                    if (BUG.equals("PARSE_WEEKS_IGNORED")) ww = 0;
                    dd = Math.addExact(dd, Math.multiplyExact(ww, 7));    // outside the catch below: ArithmeticException escapes as it is
                    return create(yy, mm, dd);
                } catch (NumberFormatException e) { throw new DateTimeParseException("Text cannot be parsed to a Period", t, 0, e); }
            }
            throw new DateTimeParseException("Text cannot be parsed to a Period", t, 0);
        }
        static int num(String t, int s, int e, int neg) {
            if (s < 0) return 0;
            int v = Integer.parseInt(t, s, e, 10);
            try { return Math.multiplyExact(v, neg); } catch (ArithmeticException ex) { throw new DateTimeParseException("Text cannot be parsed to a Period", t, 0, ex); }
        }
    }
    // ---- my LocalDate arithmetic on plain numbers: {year, month, day} ----
    static final int MAXY = 999_999_999;
    static boolean leap(long y) { return (y & 3) == 0 && (y % 100 != 0 || y % 400 == 0); }
    static int len(long y, int m) { return m == 2 ? (leap(y) ? 29 : 28) : (m == 4 || m == 6 || m == 9 || m == 11) ? 30 : 31; }
    static long epochDay(long y, int m, int d) {                        // days since 1970-01-01 (Howard Hinnant's days_from_civil)
        long yy = m <= 2 ? y - 1 : y; long era = Math.floorDiv(yy, 400); long yoe = yy - era * 400;
        long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1; long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }
    static long[] civil(long z) {
        z += 719468; long era = Math.floorDiv(z, 146097); long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365; long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100); long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1, m = mp < 10 ? mp + 3 : mp - 9;
        return new long[]{m <= 2 ? y + 1 : y, m, d};
    }
    static long[] chk(long[] v) { if (v[0] < -MAXY || v[0] > MAXY) throw new DateTimeException("year out of range"); return v; }
    static long[] plusMonths(long[] a, long k) {
        if (k == 0) return a;
        long mc = a[0] * 12 + (a[1] - 1) + k; long ny = Math.floorDiv(mc, 12); int nm = (int) Math.floorMod(mc, 12) + 1;
        if (ny < -MAXY || ny > MAXY) throw new DateTimeException("year out of range");
        int cap = BUG.equals("FEB_ALWAYS_28") && nm == 2 ? 28 : len(ny, nm);
        return new long[]{ny, nm, Math.min(a[2], cap)};
    }
    static long[] plusDays(long[] a, long k) { return k == 0 ? a : chk(civil(Math.addExact(epochDay(a[0], (int) a[1], (int) a[2]), k))); }
    static long[] addTo(P p, long[] a) {
        if (BUG.equals("DAYS_FIRST")) { a = plusDays(a, p.d); return p.totalMonths() != 0 ? plusMonths(a, p.totalMonths()) : a; }
        if (BUG.equals("YEARS_THEN_MONTHS")) { a = plusMonths(a, p.y * 12L); a = plusMonths(a, p.m); return plusDays(a, p.d); }
        if (p.totalMonths() != 0) a = plusMonths(a, p.totalMonths());   // months == 0 -> plus(years, YEARS): the same answer
        if (p.d != 0) a = plusDays(a, p.d);
        return a;
    }
    static long[] subtractFrom(P p, long[] a) {
        if (p.totalMonths() != 0) a = plusMonths(a, -p.totalMonths());
        if (p.d != 0) a = plusDays(a, -(long) p.d);
        return a;
    }
    static P until(long[] s, long[] e) {
        long tm = (e[0] * 12 + e[1] - 1) - (s[0] * 12 + s[1] - 1); int days = (int) (e[2] - s[2]);
        if (tm > 0 && days < 0 && !BUG.equals("NO_BORROW")) { tm--; long[] c = plusMonths(s, tm); days = (int) (epochDay(e[0], (int) e[1], (int) e[2]) - epochDay(c[0], (int) c[1], (int) c[2])); }
        else if (tm < 0 && days > 0) { tm++; days -= BUG.equals("NEG_START_LENGTH") ? len(s[0], (int) s[1]) : len(e[0], (int) e[1]); }
        return P.create(Math.toIntExact(tm / 12), (int) (tm % 12), days);
    }
    // ---- helpers: run a call, turn the answer or the exception into text ----
    interface Call { Object get() throws Exception; }
    static String ans(Call c) {
        try { Object o = c.get(); if (o instanceof long[] v) return v[0] + "-" + v[1] + "-" + v[2]; if (o instanceof LocalDate x) return x.getYear() + "-" + x.getMonthValue() + "-" + x.getDayOfMonth(); return String.valueOf(o); }
        catch (DateTimeParseException e) { return "parse error"; } catch (DateTimeException e) { return "date error"; } catch (ArithmeticException e) { return "arith"; }
        catch (Exception e) { return "other " + e.getClass().getSimpleName(); }
    }
    static Period jp(P p) { return Period.of(p.y, p.m, p.d); }
    static LocalDate jd(long[] a) { return LocalDate.of((int) a[0], (int) a[1], (int) a[2]); }
    // ---- the truth: plain long maths for fields, a proleptic GregorianCalendar for dates (years 1..9999 only) ----
    static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    static GregorianCalendar gc(long[] a) { GregorianCalendar g = new GregorianCalendar(UTC); g.setGregorianChange(new Date(Long.MIN_VALUE)); g.clear(); g.set((int) a[0], (int) a[1] - 1, (int) a[2]); return g; }
    static long[] back(GregorianCalendar g) { if (g.get(Calendar.ERA) == GregorianCalendar.BC) return new long[]{0, 1, 1}; return new long[]{g.get(Calendar.YEAR), g.get(Calendar.MONTH) + 1, g.get(Calendar.DAY_OF_MONTH)}; }
    static long day(long[] a) { return Math.floorDiv(gc(a).getTimeInMillis(), 86_400_000L); }
    static long[] tAddMonths(long[] a, long k) { GregorianCalendar g = gc(a); g.add(Calendar.MONTH, (int) k); return back(g); }
    static long[] tAddDays(long[] a, long k) { GregorianCalendar g = gc(a); g.add(Calendar.DAY_OF_MONTH, (int) k); return back(g); }
    static boolean inGc(long[] a) { return a[0] >= 1 && a[0] <= 9999; }
    static String tAddTo(P p, long[] a, int sign) {
        if (Math.abs(p.totalMonths()) > 120_000 || Math.abs((long) p.d) > 3_700_000) return null;   // would leave years 1..9999 anyway
        long[] r = a; if (p.totalMonths() != 0) r = tAddMonths(r, sign * p.totalMonths()); if (!inGc(r)) return null;
        if (p.d != 0) r = tAddDays(r, sign * (long) p.d);
        return inGc(r) ? r[0] + "-" + r[1] + "-" + r[2] : null;          // null = outside the truth's range, not compared
    }
    static String fieldsTruth(long y, long m, long d) {
        if (y != (int) y || m != (int) m || d != (int) d) return "arith";
        return P.create((int) y, (int) m, (int) d).toString();
    }
    static String tBetween(long[] s, long[] e) {                        // greedy: the most whole months that don't pass the end, then days
        long ds = day(s), de = day(e); long mdiff = (e[0] * 12 + e[1]) - (s[0] * 12 + s[1]); long k;
        if (de >= ds) { k = mdiff; if (day(tAddMonths(s, k)) > de) k--; }
        else { k = mdiff; if (day(tAddMonths(s, k)) < de) k++; }
        long rest = de - day(tAddMonths(s, k));
        return P.create((int) (k / 12), (int) (k % 12), (int) rest).toString();
    }
    static long[] greedyLanding(long[] s, long[] e) { Period g = Period.parse(tBetween(s, e)); return tAddMonths(s, g.toTotalMonths()); }
    // ---- random and edge inputs ----
    static Random R;
    static final int[] EI = {0, 1, -1, 2, -2, 7, 11, 12, 13, -11, -12, -13, 100, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE - 1, Integer.MIN_VALUE + 1, 306783378, -306783378, 178956970, -178956971};
    static int rint() { return switch (R.nextInt(5)) { case 0 -> EI[R.nextInt(EI.length)]; case 1 -> R.nextInt(25) - 12; case 2 -> R.nextInt(800) - 400; case 3 -> R.nextInt() >> R.nextInt(32); default -> R.nextInt(80) - 40; }; }
    static P rper() { return P.create(rint(), rint(), rint()); }
    static P rsmall() { return P.create(R.nextInt(41) - 20, R.nextInt(61) - 30, R.nextInt(201) - 100); }
    static long[] rdate() {
        int y = switch (R.nextInt(6)) { case 0 -> 1 + R.nextInt(9999); case 1 -> 2000 + R.nextInt(30); case 2 -> new int[]{1900, 2000, 2100, 2024, 2023, 1, 9999}[R.nextInt(7)]; default -> 1600 + R.nextInt(800); };
        int m = 1 + R.nextInt(12); int d = R.nextInt(3) == 0 ? len(y, m) - R.nextInt(3) : 1 + R.nextInt(len(y, m));
        return new long[]{y, m, d};
    }
    static long[] redge() { int y = R.nextBoolean() ? MAXY - R.nextInt(2) : -MAXY + R.nextInt(2); int m = 1 + R.nextInt(12); return new long[]{y, m, 1 + R.nextInt(len(y, m))}; }
    static final String[] PARTS = {"", "-", "+", "P", "p", "1", "-1", "+0", "2147483647", "-2147483648", "2147483648", "306783379", "Y", "y", "M", "W", "w", "D", "T", "1Y", "2M", "3W", "4D", ".5", "00", "-0D", "12"};
    static String rtext() {
        if (R.nextInt(3) > 0) { P p = rsmall(); String t = jp(p).toString(); if (R.nextBoolean()) t = t.toLowerCase(); if (R.nextInt(4) == 0) t = "-" + t; if (R.nextInt(5) == 0) t = t.replace("D", "W"); return t; }
        StringBuilder b = new StringBuilder(); if (R.nextInt(3) == 0) b.append(R.nextBoolean() ? "-" : "+"); b.append(R.nextInt(8) == 0 ? "" : "P");
        for (int i = R.nextInt(4); i > 0; i--) b.append(PARTS[R.nextInt(PARTS.length)]);
        if (R.nextBoolean()) b.append(new String[]{"1Y", "-2M", "3W", "4D", "+5D", "-306783379W", "2147483647D", "-2147483648Y"}[R.nextInt(8)]);
        return b.toString();
    }
    // ---- one round: every operation, three ways ----
    static long nFwd, nBack, bcompared, calls, differ, truthDiffer, compared, quirkNeg, quirkPos, quirkNotClamped, rtFail, rtNegFail;
    static PrintWriter dump;
    static void same(String op, String in, String mine, String jdk, String truth) {
        calls++; if (!mine.equals(jdk)) { differ++; if (BUG.isEmpty() && differ <= 3) System.out.println("  DIFFER " + op + " " + in + " mine " + mine + " jdk " + jdk); }
        if (truth != null) { compared++; if (!truth.equals(jdk)) { truthDiffer++; if (BUG.isEmpty() && truthDiffer <= 3) System.out.println("  TRUTH " + op + " " + in + " truth " + truth + " jdk " + jdk); } }
        if (dump != null) dump.println(op + "|" + in + "|" + jdk);
    }
    static String f(P p) { return p.y + "," + p.m + "," + p.d; }
    static String f(long[] a) { return a[0] + "-" + a[1] + "-" + a[2]; }
    static void round(boolean edge) {
        P a = rper(), b = rper(); P s = R.nextBoolean() ? rsmall() : a; int k = rint(); Period ja = jp(a), jb = jp(b);
        same("plus", f(a) + ";" + f(b), ans(() -> a.plus(b)), ans(() -> ja.plus(jb)), fieldsTruth((long) a.y + b.y, (long) a.m + b.m, (long) a.d + b.d));
        same("minus", f(a) + ";" + f(b), ans(() -> a.minus(b)), ans(() -> ja.minus(jb)), fieldsTruth((long) a.y - b.y, (long) a.m - b.m, (long) a.d - b.d));
        same("times", f(a) + ";" + k, ans(() -> a.times(k)), ans(() -> ja.multipliedBy(k)), fieldsTruth((long) a.y * k, (long) a.m * k, (long) a.d * k));
        long t = a.y * 12L + a.m;
        same("normalized", f(a), ans(() -> a.normalized()), ans(() -> ja.normalized()), fieldsTruth(t / 12, t % 12, a.d));
        same("totalMonths", f(a), ans(() -> a.totalMonths()), ans(() -> ja.toTotalMonths()), String.valueOf(a.y * 12L + a.m));
        same("isZero", f(s), ans(() -> P.create(s.y, s.m, s.d).isZero()), ans(() -> Period.of(s.y, s.m, s.d).isZero()), String.valueOf(s.y == 0 && s.m == 0 && s.d == 0));
        same("isNegative", f(a), ans(() -> a.isNegative()), ans(() -> ja.isNegative()), String.valueOf(a.y < 0 || a.m < 0 || a.d < 0));
        same("hashCode", f(a), ans(() -> a.hashCode()), ans(() -> ja.hashCode()), null);
        same("toString", f(s), ans(() -> s.toString()), ans(() -> jp(s).toString()), null);
        String x = rtext();
        same("parse", x, ans(() -> P.parse(x)), ans(() -> Period.parse(x)), null);
        long[] d1 = edge ? redge() : rdate(), d2 = edge ? redge() : rdate(); P q = R.nextInt(4) == 0 ? a : rsmall();
        same("addTo", f(q) + ";" + f(d1), ans(() -> addTo(q, d1)), ans(() -> jd(d1).plus(jp(q))), edge ? null : tAddTo(q, d1, 1));
        same("subtractFrom", f(q) + ";" + f(d1), ans(() -> subtractFrom(q, d1)), ans(() -> jd(d1).minus(jp(q))), edge ? null : tAddTo(q, d1, -1));
        String jb2 = ans(() -> Period.between(jd(d1), jd(d2)));
        String tb = edge ? null : tBetween(d1, d2);
        same("between", f(d1) + ";" + f(d2), ans(() -> until(d1, d2)), jb2, null);
        if (tb != null && BUG.isEmpty()) {                               // the JDK against the greedy truth, split by direction
            boolean neg = epochDay(d2[0], (int) d2[1], (int) d2[2]) < epochDay(d1[0], (int) d1[1], (int) d1[2]); bcompared++; if (neg) nBack++; else nFwd++;
            if (!tb.equals(jb2)) {
                if (neg) quirkNeg++; else quirkPos++;
                Period jbp = Period.between(jd(d1), jd(d2)); long[] mid = tAddMonths(d1, jbp.toTotalMonths());
                if (mid[2] == d1[2] && greedyLanding(d1, d2)[2] == d1[2]) quirkNotClamped++;   // every quirk should be at a clamped month end
            }
            Period jbp = Period.between(jd(d1), jd(d2)); if (!jd(d1).plus(jbp).equals(jd(d2))) { if (neg) rtNegFail++; else rtFail++; }
        }
    }
    static String run(long seed, int rounds) {
        R = new Random(seed); nFwd = nBack = bcompared = calls = differ = truthDiffer = compared = quirkNeg = quirkPos = quirkNotClamped = rtFail = rtNegFail = 0;
        for (int i = 0; i < rounds; i++) round(i % 10 == 9);
        return String.format("%,d calls, mine != JDK %,d, compared with the truth %,d, JDK != truth %,d (between is counted apart below)", calls, differ, compared, truthDiffer);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Storage: three separate ints, never mixed ==");
        for (String t : new String[]{"P1Y2M3D", "P14M", "P1Y2M", "P2W", "P0D", "P-1Y2M", "-P1Y2M", "P1Y-13M"}) { Period p = Period.parse(t);
            System.out.printf("  %-9s years %3d  months %4d  days %3d  toTotalMonths %4d  normalized %-8s isNegative %s%n", t, p.getYears(), p.getMonths(), p.getDays(), p.toTotalMonths(), p.normalized(), p.isNegative()); }
        System.out.println("  P1Y.equals(P12M) = " + Period.ofYears(1).equals(Period.ofMonths(12)) + ", P1M.equals(P30D) = " + Period.ofMonths(1).equals(Period.ofDays(30))
            + ", P1Y.normalized().equals(P12M.normalized()) = " + Period.ofYears(1).normalized().equals(Period.ofMonths(12).normalized()));
        System.out.println("  hashCode P256Y " + Period.ofYears(256).hashCode() + " = P1M " + Period.ofMonths(1).hashCode() + " (years + months<<<8 + days<<<16)");
        System.out.println("== 2. parse corners ==");
        for (String t : new String[]{"P1Y2M3W4D", "p1y2m", "-P1Y-2M", "+P+3D", "P-0D", "P0001D", "P3W", "P", "PT1H", "P1D1Y", "P1W1W", "P1.5D", "P2147483647D", "P-2147483648D", "-P-2147483648D", "-P2147483648D", "P2147483648D", "P306783378W", "P306783379W", "P1Y2W"}) {
            String r; try { r = Period.parse(t).toString(); } catch (DateTimeParseException e) { r = "DateTimeParseException" + (e.getCause() != null ? " (cause " + e.getCause().getClass().getSimpleName() + ")" : ""); } catch (ArithmeticException e) { r = "ArithmeticException (not a parse exception!)"; }
            System.out.printf("  %-16s -> %s%n", t, r); }
        System.out.println("== 3. Adding a Period to a date: months first (with month-end clamping), then days ==");
        Object[][] demo = {{2023, 1, 31, "P1M"}, {2024, 1, 31, "P1M"}, {2023, 1, 30, "P1M2D"}, {2024, 2, 29, "P1Y"}, {2024, 2, 29, "P1Y1M"}, {2023, 3, 31, "P-1M"}, {2023, 5, 31, "P1M"}};
        for (Object[] r : demo) { LocalDate s = LocalDate.of((int) r[0], (int) r[1], (int) r[2]); Period p = Period.parse((String) r[3]);
            LocalDate daysFirst = s.plusDays(p.getDays()).plusMonths(p.toTotalMonths()), yThenM = s.plusYears(p.getYears()).plusMonths(p.getMonths()).plusDays(p.getDays());
            System.out.printf("  %s + %-6s = %s   (days first %s, years then months %s)%n", s, p, s.plus(p), daysFirst, yThenM); }
        System.out.println("  " + LocalDate.of(2023, 1, 31) + " + P1M + P1M = " + LocalDate.of(2023, 1, 31).plus(Period.ofMonths(1)).plus(Period.ofMonths(1)) + ", but + P2M = " + LocalDate.of(2023, 1, 31).plus(Period.ofMonths(2)));
        System.out.println("== 4. between: whole months, then days (start included, end excluded) ==");
        long[][] pairs = {{2023, 1, 15, 2023, 3, 10}, {2023, 3, 10, 2023, 1, 15}, {2023, 1, 31, 2023, 3, 1}, {2023, 3, 1, 2023, 1, 31}, {2024, 2, 29, 2025, 2, 28}, {2024, 2, 29, 2025, 3, 1}, {2023, 3, 31, 2023, 2, 28}, {2023, 2, 28, 2023, 3, 31}, {2000, 1, 1, 2026, 12, 8}};
        for (long[] r : pairs) { long[] s = {r[0], r[1], r[2]}, e = {r[3], r[4], r[5]}; Period p = Period.between(jd(s), jd(e));
            System.out.printf("  %s -> %s  JDK %-9s greedy %-9s start + JDK = %s%s%n", jd(s), jd(e), p, tBetween(s, e), jd(s).plus(p), jd(s).plus(p).equals(jd(e)) ? "" : "   <- misses the end"); }
        System.out.println("  between(a, b) vs between(b, a): 2023-01-15/2023-03-10 gives " + Period.between(LocalDate.of(2023, 1, 15), LocalDate.of(2023, 3, 10)) + " one way and " + Period.between(LocalDate.of(2023, 3, 10), LocalDate.of(2023, 1, 15)) + " back");
        System.out.println("== 5. 30,000 random rounds x 13 operations (every 10th round near year +-999,999,999): mine vs JDK vs truth ==");
        if (args.length == 1) dump = new PrintWriter(new BufferedWriter(new FileWriter(args[0])));
        System.out.println("  " + run(12300, 30_000));
        if (dump != null) { dump.close(); dump = null; }
        System.out.println(String.format("  between, JDK vs greedy truth (%,d pairs in years 1..9999): forward pairs differ %d, backward pairs differ %d", bcompared, quirkPos, quirkNeg) + " (every one at a clamped month end: " + (quirkNotClamped == 0) + ")");
        System.out.println(String.format("  start.plus(between(start, end)) == end fails: forward %d of %,d, backward %d of %,d", rtFail, nFwd, rtNegFail, nBack));
        System.out.println("== 6. Planted bugs (each re-runs all 30,000 rounds; 'caught' = mine != JDK) ==");
        String[] bugs = {"NO_ZERO_SINGLETON", "MULTIPLY_WRAPS", "NORMALIZE_FLOOR", "HASH_NO_ROTATE", "PARSE_WEEKS_IGNORED", "FEB_ALWAYS_28", "DAYS_FIRST", "YEARS_THEN_MONTHS", "NO_BORROW", "NEG_START_LENGTH"};
        int caught = 0; for (String g : bugs) { BUG = g; run(12300, 30_000); BUG = ""; System.out.printf("  %-20s %,d%n", g + ":", differ); if (differ > 0) caught++; }
        System.out.println("  caught " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. Storage: three separate ints, never mixed ==
  P1Y2M3D   years   1  months    2  days   3  toTotalMonths   14  normalized P1Y2M3D  isNegative false
  P14M      years   0  months   14  days   0  toTotalMonths   14  normalized P1Y2M    isNegative false
  P1Y2M     years   1  months    2  days   0  toTotalMonths   14  normalized P1Y2M    isNegative false
  P2W       years   0  months    0  days  14  toTotalMonths    0  normalized P14D     isNegative false
  P0D       years   0  months    0  days   0  toTotalMonths    0  normalized P0D      isNegative false
  P-1Y2M    years  -1  months    2  days   0  toTotalMonths  -10  normalized P-10M    isNegative true
  -P1Y2M    years  -1  months   -2  days   0  toTotalMonths  -14  normalized P-1Y-2M  isNegative true
  P1Y-13M   years   1  months  -13  days   0  toTotalMonths   -1  normalized P-1M     isNegative true
  P1Y.equals(P12M) = false, P1M.equals(P30D) = false, P1Y.normalized().equals(P12M.normalized()) = true
  hashCode P256Y 256 = P1M 256 (years + months<<<8 + days<<<16)
== 2. parse corners ==
  P1Y2M3W4D        -> P1Y2M25D
  p1y2m            -> P1Y2M
  -P1Y-2M          -> P-1Y2M
  +P+3D            -> P3D
  P-0D             -> P0D
  P0001D           -> P1D
  P3W              -> P21D
  P                -> DateTimeParseException
  PT1H             -> DateTimeParseException
  P1D1Y            -> DateTimeParseException
  P1W1W            -> DateTimeParseException
  P1.5D            -> DateTimeParseException
  P2147483647D     -> P2147483647D
  P-2147483648D    -> P-2147483648D
  -P-2147483648D   -> DateTimeParseException (cause ArithmeticException)
  -P2147483648D    -> DateTimeParseException (cause NumberFormatException)
  P2147483648D     -> DateTimeParseException (cause NumberFormatException)
  P306783378W      -> P2147483646D
  P306783379W      -> ArithmeticException (not a parse exception!)
  P1Y2W            -> P1Y14D
== 3. Adding a Period to a date: months first (with month-end clamping), then days ==
  2023-01-31 + P1M    = 2023-02-28   (days first 2023-02-28, years then months 2023-02-28)
  2024-01-31 + P1M    = 2024-02-29   (days first 2024-02-29, years then months 2024-02-29)
  2023-01-30 + P1M2D  = 2023-03-02   (days first 2023-03-01, years then months 2023-03-02)
  2024-02-29 + P1Y    = 2025-02-28   (days first 2025-02-28, years then months 2025-02-28)
  2024-02-29 + P1Y1M  = 2025-03-29   (days first 2025-03-29, years then months 2025-03-28)
  2023-03-31 + P-1M   = 2023-02-28   (days first 2023-02-28, years then months 2023-02-28)
  2023-05-31 + P1M    = 2023-06-30   (days first 2023-06-30, years then months 2023-06-30)
  2023-01-31 + P1M + P1M = 2023-03-28, but + P2M = 2023-03-31
== 4. between: whole months, then days (start included, end excluded) ==
  2023-01-15 -> 2023-03-10  JDK P1M23D    greedy P1M23D    start + JDK = 2023-03-10
  2023-03-10 -> 2023-01-15  JDK P-1M-26D  greedy P-1M-26D  start + JDK = 2023-01-15
  2023-01-31 -> 2023-03-01  JDK P1M1D     greedy P1M1D     start + JDK = 2023-03-01
  2023-03-01 -> 2023-01-31  JDK P-1M-1D   greedy P-1M-1D   start + JDK = 2023-01-31
  2024-02-29 -> 2025-02-28  JDK P11M30D   greedy P1Y       start + JDK = 2025-02-28
  2024-02-29 -> 2025-03-01  JDK P1Y1D     greedy P1Y1D     start + JDK = 2025-03-01
  2023-03-31 -> 2023-02-28  JDK P-1M-3D   greedy P-1M      start + JDK = 2023-02-25   <- misses the end
  2023-02-28 -> 2023-03-31  JDK P1M3D     greedy P1M3D     start + JDK = 2023-03-31
  2000-01-01 -> 2026-12-08  JDK P26Y11M7D greedy P26Y11M7D start + JDK = 2026-12-08
  between(a, b) vs between(b, a): 2023-01-15/2023-03-10 gives P1M23D one way and P-1M-26D back
== 5. 30,000 random rounds x 13 operations (every 10th round near year +-999,999,999): mine vs JDK vs truth ==
  390,000 calls, mine != JDK 0, compared with the truth 257,360, JDK != truth 0 (between is counted apart below)
  between, JDK vs greedy truth (27,000 pairs in years 1..9999): forward pairs differ 97, backward pairs differ 739 (every one at a clamped month end: true)
  start.plus(between(start, end)) == end fails: forward 0 of 13,423, backward 739 of 13,577
== 6. Planted bugs (each re-runs all 30,000 rounds; 'caught' = mine != JDK) ==
  NO_ZERO_SINGLETON:   838
  MULTIPLY_WRAPS:      9,618
  NORMALIZE_FLOOR:     13,170
  HASH_NO_ROTATE:      29,917
  PARSE_WEEKS_IGNORED: 2,498
  FEB_ALWAYS_28:       423
  DAYS_FIRST:          12,892
  YEARS_THEN_MONTHS:   129
  NO_BORROW:           7,147
  NEG_START_LENGTH:    3,887
  caught 10 of 10
```

What the output shows:
- **Section 1:** `P14M` stays 14 months until `normalized()`; `P1Y-13M` normalises to `P-1M`; `-P1Y2M` flips both fields; `P1Y.equals(P12M)` is false.
- **Section 2:** `P306783379W` is the only input that escapes as a raw `ArithmeticException`.
- **Section 3:** `P1M2D` from 30 Jan: 2 Mar (JDK) vs 1 Mar (days first); `P1Y1M` from 29 Feb 2024: 29 Mar (JDK) vs 28 Mar (years then months). And the "+ P1M + P1M" vs "+ P2M" difference.
- **Section 4:** the four dry runs from section 1.6, including the one line that misses its end.
- **Section 5:** 0 differences between mine and the JDK; 0 between the JDK and the truth on 257,360 compared calls; and the `between` convention measured: 97 forward and 739 backward pairs differ from greedy, all at clamped month ends, and 739 backward pairs don't add back (the same count as the backward differences).
- **Section 6:** all 10 bugs caught; `HASH_NO_ROTATE` almost always (29,917), `YEARS_THEN_MONTHS` least (129).

**Checked by a separate program** (`python3 xcheck.py dump.txt` after `java PerLab dump.txt`):

```python
# Independent check of PerLab's dump: Python integers, dates by day numbers (a 400-year cycle on top of datetime), a hand-written parser (no regex)
import sys, datetime
IMIN, IMAX = -2**31, 2**31 - 1
fits = lambda v: IMIN <= v <= IMAX
MAXY = 999_999_999
def per(y, m, d):
    if not (fits(y) and fits(m) and fits(d)): return 'arith'
    if y == m == d == 0: return 'P0D'
    return 'P' + (f'{y}Y' if y else '') + (f'{m}M' if m else '') + (f'{d}D' if d else '')
def tz(a, b): q = abs(a) // abs(b); return q if (a >= 0) == (b > 0) else -q     # toward zero, written out
def leap(y): return y % 4 == 0 and (y % 100 != 0 or y % 400 == 0)
def mlen(y, m): return [31, 29 if leap(y) else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][m - 1]
EPOCH = datetime.date(1970, 1, 1).toordinal()
def dayno(y, m, d): c, r = divmod(y - 2000, 400); return datetime.date(2000 + r, m, d).toordinal() - EPOCH + c * 146097
def fromday(n):
    c, r = divmod(n + EPOCH - datetime.date(2000, 1, 1).toordinal(), 146097); x = datetime.date.fromordinal(datetime.date(2000, 1, 1).toordinal() + r)
    return x.year + 400 * c, x.month, x.day
def ok(t): return t if -MAXY <= t[0] <= MAXY else None
def add_months(t, k):
    if k == 0: return t
    y, m = divmod(t[0] * 12 + t[1] - 1 + k, 12); m += 1
    return ok((y, m, min(t[2], mlen(y, m))))
def add_days(t, k): return t if k == 0 else ok(fromday(dayno(*t) + k))
def date_add(p, t, sign):
    y, m, d = p; tm = y * 12 + m
    if tm: t = add_months(t, sign * tm)
    if t is None: return 'date error'
    if d: t = add_days(t, sign * d)
    return 'date error' if t is None else f'{t[0]}-{t[1]}-{t[2]}'
def between(s, e, greedy=False):
    if greedy:                                         # sensitivity: the most whole months that don't pass the end
        k = (e[0] * 12 + e[1]) - (s[0] * 12 + s[1]); de = dayno(*e)
        if de >= dayno(*s):
            if dayno(*add_months(s, k)) > de: k -= 1
        elif dayno(*add_months(s, k)) < de: k += 1
        return per(tz(k, 12), k - 12 * tz(k, 12), de - dayno(*add_months(s, k)))
    tm = (e[0] * 12 + e[1]) - (s[0] * 12 + s[1]); days = e[2] - s[2]
    if tm > 0 and days < 0: tm -= 1; days = dayno(*e) - dayno(*add_months(s, tm))
    elif tm < 0 and days > 0: tm += 1; days -= mlen(e[0], e[1])
    return per(tz(tm, 12), tm - 12 * tz(tm, 12), days)
def parse(t, weeks_overflow_is_parse_error=False):
    i, n = 0, len(t); neg = 1
    if i < n and t[i] in '+-': neg = -1 if t[i] == '-' else 1; i += 1
    if i >= n or t[i] not in 'Pp': return 'parse error'
    i += 1; vals = {}; order = 'YMWD'; last = -1
    while i < n:
        j = i
        if j < n and t[j] in '+-': j += 1
        k = j
        while k < n and '0' <= t[k] <= '9': k += 1
        if k == j or k >= n or t[k].upper() not in order: return 'parse error'
        u = order.index(t[k].upper())
        if u <= last: return 'parse error'
        v = int(t[i:k])
        if not fits(v) or not fits(v * neg): return 'parse error'     # Integer.parseInt fails, or the sign flip overflows
        vals[t[k].upper()] = v * neg; last = u; i = k + 1
    if not vals: return 'parse error'
    d = vals.get('D', 0) + 7 * vals.get('W', 0)
    if not fits(7 * vals.get('W', 0)) or not fits(d): return 'parse error' if weeks_overflow_is_parse_error else 'arith'
    return per(vals.get('Y', 0), vals.get('M', 0), d)
def rotl(x, k): x &= 0xffffffff; return ((x << k) | (x >> (32 - k))) & 0xffffffff
def i32(x): x &= 0xffffffff; return x - 2**32 if x >= 2**31 else x
P3 = lambda s: tuple(map(int, s.split(',')))
D3 = lambda s: tuple(map(int, s.split('-'))) if not s.startswith('-') else (-int(s[1:].split('-')[0]),) + tuple(map(int, s[1:].split('-')[1:]))
def answer(op, a):
    if op in ('plus', 'minus'):
        (y1, m1, d1), (y2, m2, d2) = map(P3, a.split(';')); g = 1 if op == 'plus' else -1
        return per(y1 + g * y2, m1 + g * m2, d1 + g * d2)
    if op == 'times':
        p, k = a.split(';'); y, m, d = P3(p); k = int(k); return per(y * k, m * k, d * k)
    if op == 'normalized': y, m, d = P3(a); t = 12 * y + m; return per(tz(t, 12), t - 12 * tz(t, 12), d)
    if op == 'totalMonths': y, m, d = P3(a); return str(12 * y + m)
    if op == 'isZero': return str(P3(a) == (0, 0, 0)).lower()
    if op == 'isNegative': return str(min(P3(a)) < 0).lower()
    if op == 'hashCode': y, m, d = P3(a); return str(i32(y + rotl(m, 8) + rotl(d, 16)))
    if op == 'toString': return per(*P3(a))
    if op == 'parse': return parse(a)
    if op in ('addTo', 'subtractFrom'): p, t = a.split(';'); return date_add(P3(p), D3(t), 1 if op == 'addTo' else -1)
    if op == 'between': s, e = a.split(';'); return between(D3(s), D3(e))
rows = [l.rstrip('\n').split('|') for l in open(sys.argv[1])]
bad = 0; ops = set(); greedy = wk = 0
for op, a, jdk in rows:
    ops.add(op); mine = answer(op, a)
    if mine != jdk:
        bad += 1
        if bad <= 5: print('DIFF', op, a, 'python', mine, 'jdk', jdk)
    if op == 'between': s, e = a.split(';'); greedy += between(D3(s), D3(e), True) != jdk
    if op == 'parse': wk += parse(a, True) != jdk
print(f'{len(rows):,} lines, {len(ops)} operations: differing {bad}')
print(f'sensitivity: greedy between changes {greedy:,} answers; weeks overflow as a parse error changes {wk:,}')
inr = lambda t: 1 <= t[0] <= 9999
g2 = sum(1 for op, a, jdk in rows if op == 'between' and all(inr(D3(x)) for x in a.split(';')) and between(*map(D3, a.split(';')), True) != jdk)
print(f'  of them in years 1..9999: {g2:,} (the rest are pairs near year +-999,999,999, which the lab does not compare with its calendar truth)')
```

Real output:

```text
390,000 lines, 13 operations: differing 0
sensitivity: greedy between changes 864 answers; weeks overflow as a parse error changes 166
  of them in years 1..9999: 836 (the rest are pairs near year +-999,999,999, which the lab does not compare with its calendar truth)
```

---

## 4. Timed: what calendar arithmetic costs

```java
import java.time.*; import java.time.temporal.ChronoUnit;
// nanoseconds per call: Period and date arithmetic (best of 5 rounds of 2,000,000 calls)
public class PerTimed {
    static long sink;
    interface Op { long run(int i); }
    static double ns(Op op) { double best = 1e18; for (int r = 0; r < 5; r++) { long t = System.nanoTime(); long s = 0; for (int i = 0; i < 2_000_000; i++) s += op.run(i); sink += s; best = Math.min(best, (System.nanoTime() - t) / 2e6); } return best; }
    public static void main(String[] a) {
        LocalDate[] ds = new LocalDate[1024]; Period[] ps = new Period[1024];
        for (int i = 0; i < 1024; i++) { ds[i] = LocalDate.of(1990, 1, 1).plusDays(i * 37L); ps[i] = Period.of(i % 5, i % 13 - 6, i % 40 - 20); }
        LocalDate today = LocalDate.of(2026, 12, 8); String txt = "P1Y2M3W4D";
        for (int w = 0; w < 2; w++) { ns(i -> Period.between(ds[i & 1023], today).getDays()); ns(i -> ds[i & 1023].plus(ps[i & 1023]).getDayOfMonth()); ns(i -> Period.parse(txt).getDays()); ns(i -> ChronoUnit.DAYS.between(ds[i & 1023], today)); }
        System.out.printf("Period.between(date, today)        %6.2f ns%n", ns(i -> Period.between(ds[i & 1023], today).getDays()));
        System.out.printf("ChronoUnit.DAYS.between            %6.2f ns%n", ns(i -> ChronoUnit.DAYS.between(ds[i & 1023], today)));
        System.out.printf("toEpochDay difference              %6.2f ns%n", ns(i -> today.toEpochDay() - ds[i & 1023].toEpochDay()));
        System.out.printf("date.plus(Period)                  %6.2f ns%n", ns(i -> ds[i & 1023].plus(ps[i & 1023]).getDayOfMonth()));
        System.out.printf("date.plusMonths(k).plusDays(d)     %6.2f ns%n", ns(i -> ds[i & 1023].plusMonths(ps[i & 1023].toTotalMonths()).plusDays(ps[i & 1023].getDays()).getDayOfMonth()));
        System.out.printf("date.plusDays(d)                   %6.2f ns%n", ns(i -> ds[i & 1023].plusDays(ps[i & 1023].getDays()).getDayOfMonth()));
        System.out.printf("Period.plus(Period)                %6.2f ns%n", ns(i -> ps[i & 1023].plus(ps[(i + 1) & 1023]).getDays()));
        System.out.printf("Period.normalized                  %6.2f ns%n", ns(i -> ps[i & 1023].normalized().getMonths()));
        System.out.printf("Period.toString                    %6.2f ns%n", ns(i -> ps[i & 1023].toString().length()));
        System.out.printf("Period.parse(\"P1Y2M3W4D\")          %6.2f ns%n", ns(i -> Period.parse(txt).getDays()));
    }
}
```

Real output (JDK 21):

```text
Period.between(date, today)          9.12 ns
ChronoUnit.DAYS.between              8.79 ns
toEpochDay difference                9.19 ns
date.plus(Period)                   13.55 ns
date.plusMonths(k).plusDays(d)      13.09 ns
date.plusDays(d)                     6.93 ns
Period.plus(Period)                  5.33 ns
Period.normalized                    3.45 ns
Period.toString                     29.79 ns
Period.parse("P1Y2M3W4D")          212.07 ns
```

Ranges over 7 runs (6 + the pasted one), best of 5 rounds of 2,000,000 calls each:

| Operation | ns per call |
|---|---|
| `Period.between(date, today)` | 9.12–15.42 |
| `ChronoUnit.DAYS.between` | 8.79–16.50 |
| `toEpochDay()` difference | 8.97–15.47 |
| `date.plus(period)` | 12.66–14.51 |
| `date.plusMonths(k).plusDays(d)` | 12.77–14.45 |
| `date.plusDays(d)` | 6.71–7.91 |
| `Period.plus(Period)` | 5.33–5.91 |
| `Period.normalized()` | 3.45–3.92 |
| `Period.toString()` | 28.80–45.96 |
| `Period.parse("P1Y2M3W4D")` | 163.36–243.78 |

What this means:
- **Everything except `parse` and `toString` is cheap:** tens of nanoseconds at most; nobody needs to cache a `Period` or a `between` result for speed.
- **`between` costs about the same as counting days:** most of the time in both goes into turning dates into epoch days (the 400-year arithmetic), not into the borrow logic.
- **`date.plus(period)` is about two `plusX` calls:** it really is "plus months, then plus days", and the two measured the same within noise on this box.
- **`parse` is the expensive one** (a regular expression match plus four `parseInt` calls): parse once at startup (config), not per request.
- These are micro-benchmarks on a shared box; the order of magnitude matters, not the last digit.

---

## 5. Patterns in production practice
- **Age:** `Period.between(birthDate, today).getYears()` (or `ChronoUnit.YEARS.between`, from memory the same here). Decide and document the 29 Feb rule: Java says a 29 Feb baby turns 1 on **1 Mar** in non-leap years.
- **Billing cycles and subscriptions:** compute the n-th date as `anchor.plusMonths(n)`, never by adding one month to the previous bill date; otherwise 31 Jan → 28 Feb → 28 Mar → … loses the 31st for good (practice P12, and HLD Day 118).
- **"Same time next month" for a timestamp:** use `ZonedDateTime.plus(Period)` (calendar) vs `plus(Duration)` (exact hours); they differ across daylight-saving changes (from memory; this box's lab only uses `LocalDate`).
- **Config values:** Spring Boot can bind `Period` from `1y2m3d` style text or ISO text (from memory). Validate the range yourself; `Period.parse` accepts negative and huge values.
- **Storing a period:** store the ISO text (`toString()`) or the three numbers; don't store "days" for something that was entered as months.
- **Comparing periods:** there is no `compareTo` (a month has no fixed length). Compare `toTotalMonths()` when days are 0, or apply both to the same date and compare the dates.
- **Catch both exceptions** around `Period.parse(userInput)`: `DateTimeParseException` **and** `ArithmeticException` (the weeks overflow).
- **Reports "x months y days ago":** compute `Period.between(past, today)` (forward), not `between(today, past)`, so the answer adds back.

## 6. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `Period.of(y, m, d)` / `ofYears` / `ofMonths` / `ofWeeks` / `ofDays` | build; `ofWeeks` stores days; all-zero gives `ZERO` |
| `getYears()` / `getMonths()` / `getDays()` | the three fields as stored (not normalised) |
| `plus` / `minus` / `multipliedBy` / `negated` | field by field, `ArithmeticException` on overflow |
| `normalized()` / `toTotalMonths()` | years × 12 + months, split toward zero; days untouched |
| `isZero()` / `isNegative()` | identity with `ZERO`; any field negative |
| `Period.parse` / `toString` | ISO text `[-+]P[nY][nM][nW][nD]`, case-insensitive |
| `Period.between(a, b)` = `a.until(b)` | month difference, day difference, one borrow |
| `LocalDate.plus(period)` / `minus(period)` | `addTo` / `subtractFrom`: months in one step, then days |
| `LocalDate.plusMonths` | proleptic month + `floorDiv`/`floorMod`, then clamp to the month's last day |
| `ChronoUnit.DAYS.between(a, b)` | `b.toEpochDay() - a.toEpochDay()` |
| `Integer.rotateLeft(x, k)` | bits move left, the top `k` bits come back at the bottom |
| `Math.addExact` / `multiplyExact` / `toIntExact` | overflow → `ArithmeticException` (Day 121) |
| `Integer.parseInt(text, start, end, 10)` | parses a slice of the text without a substring (JDK 9+) |
| `GregorianCalendar.setGregorianChange(new Date(Long.MIN_VALUE))` | makes the old calendar class proleptic Gregorian (used only by the lab's truth) |

## 7. Common mistakes
1. **Expecting `P1Y.equals(P12M)`:** false; compare `normalized()`, and remember days are never converted.
2. **Converting a Period to days by × 30 or × 365:** wrong for most months and leap years; apply it to a real date and count with `ChronoUnit.DAYS.between`.
3. **Adding one month repeatedly** to get a monthly schedule: month-end dates drift (31 → 28 → 28). Add n months to the anchor.
4. **Assuming `between` is symmetric:** 15 Jan → 10 Mar is `P1M23D`, back is `P-1M-26D`.
5. **Assuming a backward `between` adds back:** 31 Mar → 28 Feb is `P-1M-3D`, and 31 Mar + that = 25 Feb.
6. **Using `getMonths()` as "total months":** `P1Y2M.getMonths()` is 2; use `toTotalMonths()` (14).
7. **Using `getDays()` as "total days" of a `between`:** `between(1 Jan 2023, 1 Jan 2024).getDays()` is 0; use `ChronoUnit.DAYS.between` (365).
8. **`isNegative()` as "goes backwards":** `P1Y-1D` is "negative" but moves forward almost a year.
9. **Catching only `DateTimeParseException`** around `parse`: `P306783379W` throws `ArithmeticException`.
10. **Expecting `PT1H` or `P1DT2H` to parse as a Period:** no time part; that's `Duration`.
11. **Writing the week form back out:** `Period.parse("P2W").toString()` is `P14D`, which may surprise a config diff.

## 8. Every-corner checklist
- [ ] Fields are independent and signed: `P1Y-13M`, `P-1Y2M` are legal; `-P1Y-2M` = `P-1Y2M`.
- [ ] `normalized`: toward zero, only years/months, can throw at `P2147483647Y12M`.
- [ ] `equals` and `hashCode`: field by field; `P256Y` and `P1M` collide (allowed).
- [ ] `toString`: `P0D` for zero, non-zero fields only, never weeks.
- [ ] `parse`: case, signs, leading zeros, `P` alone, `T`, order, repeats, fractions, `int` limits, the weeks overflow escaping as `ArithmeticException`.
- [ ] Adding to dates: month-end clamping, leap years (2000 yes, 1900 and 2100 no), months before days, years and months together, the limits ±999,999,999.
- [ ] `between`: borrow forward, end-month length backward, 29 Feb birthdays, not symmetric, backward answers that don't add back.
- [ ] Tests: the JDK, a calendar truth from a different class, another language with its own parser, edge-heavy random inputs, planted bugs.

## 9. Interview questions with answers
1. **How is a `Period` stored?** Three `int`s (years, months, days), independent and each with its own sign; zero is the shared `Period.ZERO`.
2. **Is `Period.ofYears(1)` equal to `Period.ofMonths(12)`?** No: `equals` compares fields. `normalized()` makes them equal.
3. **What does `normalized()` do?** Splits years × 12 + months into years and months toward zero; days are untouched because a month has no fixed number of days.
4. **How does `LocalDate.plus(Period)` work?** Adds all the months in one step (years × 12 + months) with clamping to the month's last day, then the days.
5. **What is `Period.between(31 Jan, 1 Mar 2023)`?** `P1M1D`: two months' difference, days −30 → borrow → 31 Jan + 1 month = 28 Feb, then 1 day.
6. **How do you compute an age?** `Period.between(birth, today).getYears()`; a 29 Feb birthday turns over on 1 Mar in non-leap years.
7. **Period vs Duration?** Calendar units vs exact seconds; `P1D` (Period) is one calendar day, `PT24H` (Duration) is exactly 24 hours, and they differ across daylight-saving changes.
8. **Why is there no `Period.compareTo`?** Because `P1M` vs `P30D` depends on the start date.
9. **What exceptions can `Period.parse` throw?** `DateTimeParseException`, and `ArithmeticException` when weeks × 7 overflows.
10. **Is `Period` thread-safe?** Yes: immutable, final fields, every operation returns a new object or `this`.

## 10. Scenario-based questions
1. **"Customers billed on the 31st are now billed on the 28th every month."** The code adds one month to the last bill date. Store the anchor date and compute `anchor.plusMonths(n)`.
2. **"Our 'age' column says a 29 Feb customer is 0 on 28 Feb 2025."** That's Java's rule (`P11M30D`). If the business wants 28 Feb, write that rule explicitly and test it.
3. **"A report shows 'P-1M-3D ago', and adding it back doesn't give the original date."** It calls `between(today, past)`. Compute `between(past, today)` and show it as "ago".
4. **"Config `retention: P400000000W` crashed the app with ArithmeticException, not a validation error."** Catch `ArithmeticException` too, and validate ranges after parsing.
5. **"A cache keyed by Period has two entries for one year."** `P1Y` and `P12M` are different keys. Normalise before using as a key, or key by the ISO text you control.
6. **"Expiry = created + P1M; a row created 31 Jan expired on 28 Feb, a row created 28 Feb expired on 28 Mar."** Both are correct by Java's clamping. If "one month" must be a fixed length, use `Duration.ofDays(30)` and say so in the contract.

## 11. Practice tasks and quick revision
**Practice:** [day-123-practice-problems.md](day-123-practice-problems.md): 12 problems.

**Tasks:**
1. Write `between` the greedy way (most whole months, then days) and list the date pairs where it differs from Java's, for every pair in 2023–2025.
2. Write a `parsePeriodSafely(String)` that returns `Optional<Period>` and never throws, and test it with the 20 corner texts from section 3.
3. Build a monthly schedule generator that takes an anchor and returns the next 24 dates, and test it on 29, 30 and 31 Jan.

**Quick revision:**
- Three separate `int`s; `create` returns `ZERO` for all zeros; `isZero` is `==`.
- No carrying: `P11M + P1M = P12M`; `normalized()` splits months toward zero, never days.
- `equals` field by field (`P1Y` ≠ `P12M`); `hashCode` = y + rotl(m, 8) + rotl(d, 16).
- `parse`: `[-+]P[nY][nM][nW][nD]`, weeks become days; `P306783379W` → `ArithmeticException`.
- `date.plus(period)`: all months in one step with clamping, then days.
- `between`: month diff, day diff, borrow; forward answers always add back, backward ones may not; 29 Feb → 28 Feb is `P11M30D`.
