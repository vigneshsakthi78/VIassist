# Backend Day 104: How LocalDate Works Inside (A `LocalDate` is just three numbers, year, month and day, and almost everything it does goes through **one other number: the epoch day**, the count of days since 1970-01-01. `toEpochDay` turns year/month/day into that count with closed formulas (365 per year, plus leap days counted by division, plus a trick for month lengths); `ofEpochDay` turns it back by treating **March as the first month of the year**, so the awkward February 29 becomes the last day of a year. Day of week is `floorMod(epochDay + 3, 7) + 1`. `plusMonths` clamps to the month's last day, and `MONTHS.between` ignores partial months. Rebuilt from the JDK 21 bytecode and checked against the real class and against Python.)

**Goal:**
- Know what a `LocalDate` stores (an `int` year, a `short` month and a `short` day; immutable; no time and no zone) and why the epoch day is the hub for `plusDays`, `DAYS.between`, `getDayOfWeek` and comparisons.
- Be able to run `toEpochDay` and `ofEpochDay` by hand on a real date (2026-12-08 is epoch day 20795) and explain the three tricks: leap days by `(y+3)/4 − (y+99)/100 + (y+399)/400`, month starts by `(367m − 362)/12` with a February correction, and the March-based year for the reverse direction.
- Know the calendar rules exactly: Gregorian leap years (`2100` is not leap, `2000` is), the **proleptic** Gregorian calendar (no 1582 switch, so `LocalDate` and `GregorianCalendar` disagree by 10 days on 1582-10-10), year 0 exists (it is 1 BC), and the range −999,999,999 to +999,999,999.
- Know the arithmetic traps: Jan 31 + 1 month = Feb 28 (and + 1 month again = **Mar 28**, not Mar 31), `MONTHS.between(Jan 31, Feb 28) = 0`, `%` versus `floorMod` for negative days, and that `toString` pads years to 4 digits and adds `+` above 9999.
- Know the costs: the conversions take a few nanoseconds; `DateTimeFormatter` formatting is about 1–2× slower than `toString`; parsing with a formatter is about 8–11× slower than reading the ten characters by hand; `GregorianCalendar` is several times slower than `LocalDate` for the same job.
- Ready for: "How would you compute the day of the week?", "How many days between two dates?", "What is Jan 31 plus one month?", "Why is `LocalDate` better than `Date`/`Calendar`?", "How do you store a date in a database?", "Is `LocalDate` thread-safe?".

**Run:** `javac DateLab.java && java DateLab` on JDK 21 (about 18 s: the numbers inside, the `of` error messages, 45 hand cases, every day from −2000 to 3000, 300,000 random cases against the real class, and 8 planted bugs each re-run on all 300,000). The timed part uses the lab's methods: `javac DateLab.java DateTimed.java && java DateTimed` (about 18 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The JDK source isn't on the box. I read `java.time.LocalDate` with `javap -c -p` (the bytecode of `of`, `create`, `toEpochDay`, `ofEpochDay`, `getDayOfWeek`, `plusDays`, `plusMonths`, `resolvePreviousValid`, `monthsUntil`, `daysUntil`, `lengthOfMonth`, `toString`) and `IsoChronology.isLeapYear`. The rebuild follows that bytecode.
- **Where the rebuild is mine, not the JDK's:** the JDK checks fields through `ChronoField.checkValidValue`, which builds the messages; I wrote the same messages directly (the program prints both and they are identical). `toString` builds the text the same way (`y ± 10000` then drop a character) but I return my own record, not a `LocalDate`. The epoch-day range check in `ofEpochDay` uses the same numbers.
- `DateLab` printed the same output on 6 runs (md5 `9e9e8e09`), and the pasted output is a 7th.
- **The checks, with the real class as the reference:**
  - **45 hand cases** (epoch day, back, day of week, leap years, `plusDays`, `plusMonths`, `MONTHS.between`, `of` errors with messages, `toString`); the rebuild **and** the real `LocalDate` both pass all 45, so the expected values are right too.
  - **Every day from −2000-01-01 to 3000-12-31** (1,826,578 days): `toEpochDay`, `ofEpochDay` and day of week.
  - **300,000 random cases** (seed 104): a day anywhere in the range, around 1970, around year 0, or at the two ends; then `plusDays` with small, medium (28–58, the second fast path) and huge offsets, `plusMonths` with small and huge counts, `MONTHS.between` with a nearby or a far date, and `toString`. Values and exceptions must match.
  - **8 planted bugs** must each change at least one case.
- **A second, independent check, with Python:** `java DateLab dump 50000` prints 50,000 rows from the rebuild (a date anywhere in the range, its epoch day both ways, day of week, `plusDays`, `plusMonths`, `MONTHS.between`). `xcheck.py` recomputes every column with **different formulas**: Howard Hinnant's `days_from_civil` / `civil_from_days` (eras of 400 years from 0000-03-01, with Python's floor division, so no negative-year branch), a month-counter for `plusMonths` and a plain comparison rule for `MONTHS.between`. Those formulas are themselves checked against Python's `datetime.date` on 346,399 days of years 1 to 9999. 0 differences; each planted bug, run through the same dump, differs in the expected columns. Script and output are in section 3.
- `DateTimed`'s numbers are ranges over 7 runs (6 plus the one pasted), each the best of 5 after 3 warm-up rounds; the agreement line is the same on every run.
- **What I changed after a run:**
  - The full-window check first used window constants I had worked out by hand, and they were wrong (it covered 1,826,216 days that started 53 days late and ended 309 days early). I checked with the real `LocalDate.of(-2000, 1, 1).toEpochDay()` (−1,450,013) and `of(3000, 12, 31)` (376,564), and the program now computes both ends with `LocalDate` instead of constants.
  - In the first dump for Python, `plusDays` offsets were all in ±1,000,000, so the fast paths for 1–59 days almost never ran and `PLUSDAYS_NO_YEAR_ROLL` showed **0** differences in Python. Half the offsets are now 0–59; that bug now shows 903.
  - `DateTimed` at first timed each entry right after the previous one. In the text group the first entry pays for the previous entry's garbage (a million objects): one run measured `toString` at 66.2 ms (the other six about 27–28 ms) and a trial run measured the formatter at 192.4 ms (the others about 52–56 ms). I added `System.gc()` before each measured entry and re-ran all seven; the numbers below are from that version. It helped but didn't remove the noise: one of the seven still measured `toString` at about 42 ms, which is why the formatter ratio below is a wide range.

## 1. Simple explanation
> **In one line:** a date becomes "day number N since 1 January 1970", the arithmetic happens on N, and N becomes a date again; the calendar's irregular bits (leap years, month lengths) are handled by a handful of integer formulas.
>
> **Picture:** a very long ruler with one tick per day, tick 0 at 1970-01-01. "Add 40 days" is sliding 40 ticks. Converting a date to a tick means counting whole years, then the extra leap ticks, then the ticks inside the year. Converting back is easier if you imagine every year starts on 1 March, because then the only odd-length month, February, sits at the very end of the year.

**What a `LocalDate` holds:** `private final int year; private final short month; private final short day;`. Nothing else: no time, no zone, no cached epoch day. It is immutable, so it is thread-safe and every "change" returns a new object. `LocalDate.MIN` is −999999999-01-01 and `LocalDate.MAX` is +999999999-12-31.

**Dry run: `toEpochDay(2026-12-08)`** (all integer arithmetic; this is exactly what the program prints)

| Step | Formula | Value |
|---|---|---|
| days in whole years 0–2025 | 365 × 2026 | 739,490 |
| leap days in years 0–2025 | (2026+3)/4 − (2026+99)/100 + (2026+399)/400 = 507 − 21 + 6 | 492 |
| days before December, as if February had 30 days | (367 × 12 − 362) / 12 | 336 |
| days before the 8th | 8 − 1 | 7 |
| February correction | month > 2: −1; and −1 more because 2026 is not leap | −2 |
| total since 0000-01-01 | | 740,323 |
| shift to 1970-01-01 | − 719,528 | **20,795** |

Why `(367m − 362)/12`? It gives 0, 31, 61, 92, 122, 153, 184, 214, 245, 275, 306, 337 for m = 1…12: the start of each month if February had 30 days (31, 30, 31, 30, … repeating). Subtracting 2 (or 1 in a leap year) for months after February fixes it.

**Dry run: `ofEpochDay(20795)`**
- `zeroDay = 20795 + 719528 − 60 = 740263`: days since **0000-03-01** (0000-01-01 plus the 60 days of January and February of year 0, a leap year).
- `yearEst = (400 × 740263 + 591) / 146097 = 2026` (146,097 days per 400 years). Day of the March-based year: `740263 − (365×2026 + 2026/4 − 2026/100 + 2026/400) = 282`. If that had come out negative, the estimate would go down one year.
- Month: `(282 × 5 + 2) / 153 = 9` (153 days per five months 31, 30, 31, 30, 31), so the 10th month counting from March: December. Day: `282 − (9 × 306 + 5)/10 + 1 = 8`. Months 11 and 12 of the March year (January, February) would add 1 to the year.
- For negative `zeroDay` (before year 0), the code first moves the day forward by whole 400-year cycles so the division rounds the right way, and moves the year back afterwards.

**Day of week:** 1970-01-01 was a Thursday (value 4, with Monday = 1). So `floorMod(epochDay + 3, 7) + 1`: epoch day 0 gives 4. 20795 + 3 = 20798 = 7 × 2971 + 1, so 2, **Tuesday**. For 1969-12-29 (epoch day −3), `floorMod(0, 7) + 1 = 1`, Monday; with `%` instead, −4 % 7 = −4 for 1969-12-28, giving −3, which is not a day.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Epoch day** | Days since 1970-01-01 (day 0), as a `long`. Negative before 1970. `LocalDate.toEpochDay()` / `ofEpochDay()`. The hub for day arithmetic. |
| **Gregorian leap year** | Divisible by 4, except centuries, except every 400 years: 2024, 2000 leap; 2100, 1900 not. In code `(y & 3) == 0 && (y % 100 != 0 \|\| y % 400 == 0)`; `& 3` is correct for negative years too, where `y % 4` would be negative. |
| **Proleptic Gregorian** | The Gregorian rules applied to every year, also before they were introduced in 1582. `LocalDate` (ISO-8601) does this; `GregorianCalendar` switches to the Julian calendar before 15 October 1582. |
| **Year 0 / proleptic year** | ISO has a year 0 (= 1 BC) and negative years: `-0001` is 2 BC. `getYear()` returns this proleptic year; `get(ChronoField.YEAR_OF_ERA)` and the era give the BC/AD form. |
| **400-year cycle** | 146,097 days exactly (97 leap years), which is 20,871 weeks: the calendar and the weekdays repeat every 400 years. |
| **March-based year** | The trick in `ofEpochDay`: count from 1 March, so the months run 31, 30, 31, 30, 31, 31, 30, 31, 30, 31, 31, 28/29 and February's variable length is last. |
| **`resolvePreviousValid`** | What `plusMonths`, `plusYears`, `withMonth` and `withYear` use when the day doesn't exist in the target month: take the month's last day (Jan 31 + 1 month = Feb 28/29). |
| **`MONTHS.between` / `monthsUntil`** | Packs each date as `(year×12 + month−1) × 32 + day` and divides the difference by 32 (truncating toward zero): a month counts only if the day of month was reached. |
| **`Period`** | Years, months and days as separate fields (`P1M2D`); `Period.between` is calendar-aware. Different from `Duration` (seconds and nanos) and from `DAYS.between` (one `long`). |
| **`DateTimeException`** | The unchecked exception for invalid values; `DateTimeParseException` extends it for text. |

**The fast paths in `plusDays(n)`:** if `day + n` is 1–28, only the day changes; if it is 29–59, at most one month boundary is crossed, so check this month's length, then the next month (and the next year after December). Anything else goes through the epoch day with `Math.addExact`.

## 3. The program: LocalDate rebuilt and compared with the JDK
> **In one line:** the rebuild matches the real `LocalDate` on 45 hand cases, every day of 5,001 years and 300,000 random operations across the whole range; Python, with different formulas, agrees on 50,000 more; every planted bug breaks something.
>
> **Picture:** two people measuring the same long road with different rulers (one counts from January, the other in 400-year eras from March) and arriving at the same mile markers.

```java
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

// java.time.LocalDate's arithmetic rebuilt from the JDK 21 bytecode (javap -c -p java.time.LocalDate), compared with the real class.
public class DateLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final long DAYS_0000_TO_1970 = 719_528L;          // days from 0000-01-01 to 1970-01-01 (the JDK's constant)
    static final long DAYS_PER_CYCLE = 146_097L;             // days in 400 Gregorian years
    static final long MIN_DAY = -365_243_219_162L, MAX_DAY = 365_241_780_471L;
    static final String[] NAMES = {"JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER"};

    static boolean isLeap(long y) {
        if (bug("LEAP_DIV4_ONLY")) return (y & 3) == 0;
        return (y & 3) == 0 && (y % 100 != 0 || y % 400 == 0);   // IsoChronology.isLeapYear: & 3 works for negative years too
    }
    static int lengthOfMonth(int y, int m) { return m == 2 ? (isLeap(y) ? 29 : 28) : (m == 4 || m == 6 || m == 9 || m == 11) ? 30 : 31; }

    record D(int y, int m, int d) {
        public String toString() {                              // LocalDate.toString: 4+ digit year, '+' above 9999, sign below 0
            int ay = Math.abs(y); StringBuilder sb = new StringBuilder(10);
            if (ay < 1000 && !bug("TOSTRING_NO_PAD")) {
                if (y < 0) sb.append(y - 10000).deleteCharAt(1); else sb.append(y + 10000).deleteCharAt(0);
            } else { if (y > 9999) sb.append('+'); sb.append(y); }
            return sb.append(m < 10 ? "-0" : "-").append(m).append(d < 10 ? "-0" : "-").append(d).toString();
        }
    }

    static D of(int y, int m, int d) {
        if (y < -999_999_999 || y > 999_999_999) throw new DateTimeException("Invalid value for Year (valid values -999999999 - 999999999): " + y);
        if (m < 1 || m > 12) throw new DateTimeException("Invalid value for MonthOfYear (valid values 1 - 12): " + m);
        if (d < 1 || d > 31) throw new DateTimeException("Invalid value for DayOfMonth (valid values 1 - 28/31): " + d);
        if (d > 28 && d > lengthOfMonth(y, m)) {
            if (d == 29) throw new DateTimeException("Invalid date 'February 29' as '" + y + "' is not a leap year");
            throw new DateTimeException("Invalid date '" + NAMES[m - 1] + " " + d + "'");
        }
        return new D(y, m, d);
    }

    static long toEpochDay(D x) {
        long y = x.y(), m = x.m(), total = 365 * y;
        if (y >= 0 || bug("EPOCH_POSITIVE_FORMULA")) total += (y + 3) / 4 - (y + 99) / 100 + (y + 399) / 400;   // leap days before year y
        else total -= y / -4 - y / -100 + y / -400;
        total += (367 * m - 362) / 12;                          // days before month m, as if February had 30 days
        total += x.d() - 1;
        if (m > 2) { total--; if (!isLeap(y)) total--; }        // correct February to 29 or 28
        return total - DAYS_0000_TO_1970;
    }

    static D ofEpochDay(long epochDay) {
        if (epochDay < MIN_DAY || epochDay > MAX_DAY) throw new DateTimeException("Invalid value for EpochDay (valid values -365243219162 - 365241780471): " + epochDay);
        long zeroDay = epochDay + DAYS_0000_TO_1970 - 60;       // days since 0000-03-01: the year starts in March, so Feb 29 is the year's last day
        long adjust = 0;
        if (zeroDay < 0 && !bug("OFEPOCH_NO_NEG_ADJUST")) {    // move negative days into a positive 400-year cycle
            long adjustCycles = (zeroDay + 1) / DAYS_PER_CYCLE - 1;
            adjust = adjustCycles * 400;
            zeroDay += -adjustCycles * DAYS_PER_CYCLE;
        }
        long yearEst = (400 * zeroDay + 591) / DAYS_PER_CYCLE;
        long doyEst = zeroDay - (365 * yearEst + yearEst / 4 - yearEst / 100 + yearEst / 400);
        if (doyEst < 0) { yearEst--; doyEst = zeroDay - (365 * yearEst + yearEst / 4 - yearEst / 100 + yearEst / 400); }
        yearEst += adjust;
        int marchDoy0 = (int) doyEst;
        int marchMonth0 = (marchDoy0 * 5 + 2) / 153;            // 153 days per 5 months (31,30,31,30,31)
        int month = marchMonth0 + 3; if (month > 12) month -= 12;
        int dom = marchDoy0 - (marchMonth0 * 306 + 5) / 10 + 1;
        if (marchDoy0 >= 306) yearEst++;                       // January and February belong to the next calendar year
        return new D((int) yearEst, month, dom);
    }

    static int dayOfWeek(long epochDay) {                       // 1 = Monday ... 7 = Sunday; 1970-01-01 was a Thursday
        if (bug("DOW_REMAINDER")) return (int) ((epochDay + 3) % 7) + 1;
        return Math.floorMod(epochDay + 3, 7) + 1;
    }

    static D plusDays(D x, long n) {
        if (n == 0) return x;
        long dom = x.d() + n;
        if (dom > 0) {
            if (dom <= 28) return new D(x.y(), x.m(), (int) dom);                    // fast path: still in the month
            if (dom <= 59) {                                                          // fast path: at most one month boundary
                long len = lengthOfMonth(x.y(), x.m());
                if (dom <= len) return new D(x.y(), x.m(), (int) dom);
                if (x.m() < 12) return new D(x.y(), x.m() + 1, (int) (dom - len));
                if (bug("PLUSDAYS_NO_YEAR_ROLL")) return new D(x.y(), 1, (int) (dom - len));
                if (x.y() + 1 > 999_999_999) throw new DateTimeException("Invalid value for Year (valid values -999999999 - 999999999): " + (x.y() + 1));
                return new D(x.y() + 1, 1, (int) (dom - len));
            }
        }
        return ofEpochDay(Math.addExact(toEpochDay(x), n));
    }

    static D plusMonths(D x, long n) {
        if (n == 0) return x;
        long monthCount = x.y() * 12L + (x.m() - 1);
        long calc = monthCount + n;
        long ny = Math.floorDiv(calc, 12);
        if (ny < -999_999_999 || ny > 999_999_999) throw new DateTimeException("Invalid value for Year (valid values -999999999 - 999999999): " + ny);
        int nm = Math.floorMod(calc, 12) + 1;
        int day = x.d(), len = lengthOfMonth((int) ny, nm);
        if (day > len) {
            if (bug("PLUSMONTHS_OVERFLOW")) return plusDays(new D((int) ny, nm, len), day - len);   // JavaScript Date style: Jan 31 + 1 month = Mar 3
            day = len;                                                                               // resolvePreviousValid: clamp to the month's last day
        }
        return new D((int) ny, nm, day);
    }

    static long monthsUntil(D a, D b) {                         // ChronoUnit.MONTHS.between: pack month and day as month * 32 + day
        if (bug("MONTHS_IGNORE_DAY")) return (b.y() * 12L + b.m()) - (a.y() * 12L + a.m());
        long p1 = (a.y() * 12L + a.m() - 1) * 32 + a.d(), p2 = (b.y() * 12L + b.m() - 1) * 32 + b.d();
        return (p2 - p1) / 32;                                  // Java's / truncates toward zero, so partial months are dropped either way
    }

    static String real(LocalDate x) { return x.toString(); }
    static D mine(LocalDate x) { return new D(x.getYear(), x.getMonthValue(), x.getDayOfMonth()); }

    // hand cases: method, arguments, expected (all checked against the real LocalDate too)
    static final String[][] CASES = {
        {"epochDay", "1970-01-01", "0"}, {"epochDay", "2000-03-01", "11017"}, {"epochDay", "1969-12-31", "-1"}, {"epochDay", "0000-01-01", "-719528"},
        {"epochDay", "-0001-12-31", "-719529"}, {"epochDay", "-0004-02-29", "-720930"},
        {"ofEpochDay", "0", "1970-01-01"}, {"ofEpochDay", "-1", "1969-12-31"}, {"ofEpochDay", "11016", "2000-02-29"}, {"ofEpochDay", "-719529", "-0001-12-31"},
        {"ofEpochDay", "365241780471", "+999999999-12-31"}, {"ofEpochDay", "-365243219162", "-999999999-01-01"}, {"ofEpochDay", "365241780472", "ERR"},
        {"dow", "1970-01-01", "THURSDAY"}, {"dow", "2026-12-08", "TUESDAY"}, {"dow", "1969-12-29", "MONDAY"}, {"dow", "-0001-01-01", "FRIDAY"},
        {"leap", "2024", "true"}, {"leap", "2100", "false"}, {"leap", "2000", "true"}, {"leap", "-4", "true"}, {"leap", "-100", "false"}, {"leap", "1900", "false"},
        {"plusDays", "2026-12-31 1", "2027-01-01"}, {"plusDays", "2024-02-28 1", "2024-02-29"}, {"plusDays", "2026-12-20 40", "2027-01-29"}, {"plusDays", "2026-03-01 -1", "2026-02-28"},
        {"plusDays", "+999999999-12-31 1", "ERR"},
        {"plusMonths", "2026-01-31 1", "2026-02-28"}, {"plusMonths", "2024-01-31 1", "2024-02-29"}, {"plusMonths", "2026-03-31 -1", "2026-02-28"}, {"plusMonths", "2026-05-15 -17", "2024-12-15"},
        {"monthsBetween", "2026-01-31 2026-02-28", "0"}, {"monthsBetween", "2026-01-28 2026-02-28", "1"}, {"monthsBetween", "2026-03-31 2026-02-28", "-1"}, {"monthsBetween", "2026-03-15 2026-02-16", "0"},
        {"of", "2026 2 29", "ERR Invalid date 'February 29' as '2026' is not a leap year"}, {"of", "2026 4 31", "ERR Invalid date 'APRIL 31'"}, {"of", "2026 13 1", "ERR Invalid value for MonthOfYear (valid values 1 - 12): 13"},
        {"of", "2026 1 0", "ERR Invalid value for DayOfMonth (valid values 1 - 28/31): 0"}, {"of", "2024 2 29", "2024-02-29"},
        {"toString", "-5 1 1", "-0005-01-01"}, {"toString", "12345 6 7", "+12345-06-07"}, {"toString", "999 3 4", "0999-03-04"}, {"toString", "-10000 1 1", "-10000-01-01"},
    };
    static D pd(String s) { LocalDate l = LocalDate.parse(s); return mine(l); }
    static String runCase(String[] c, boolean useReal) {
        String[] a = c[1].split(" ");
        try {
            switch (c[0]) {
                case "epochDay": return String.valueOf(useReal ? LocalDate.parse(a[0]).toEpochDay() : toEpochDay(pd(a[0])));
                case "ofEpochDay": return useReal ? LocalDate.ofEpochDay(Long.parseLong(a[0])).toString() : ofEpochDay(Long.parseLong(a[0])).toString();
                case "dow": return useReal ? LocalDate.parse(a[0]).getDayOfWeek().toString() : DayOfWeek.of(dayOfWeek(toEpochDay(pd(a[0])))).toString();
                case "leap": return String.valueOf(useReal ? Year.isLeap(Long.parseLong(a[0])) : isLeap(Long.parseLong(a[0])));
                case "plusDays": return useReal ? LocalDate.parse(a[0]).plusDays(Long.parseLong(a[1])).toString() : plusDays(pd(a[0]), Long.parseLong(a[1])).toString();
                case "plusMonths": return useReal ? LocalDate.parse(a[0]).plusMonths(Long.parseLong(a[1])).toString() : plusMonths(pd(a[0]), Long.parseLong(a[1])).toString();
                case "monthsBetween": return String.valueOf(useReal ? ChronoUnit.MONTHS.between(LocalDate.parse(a[0]), LocalDate.parse(a[1])) : monthsUntil(pd(a[0]), pd(a[1])));
                case "of": { int y = Integer.parseInt(a[0]), m = Integer.parseInt(a[1]), d = Integer.parseInt(a[2]); return useReal ? LocalDate.of(y, m, d).toString() : of(y, m, d).toString(); }
                case "toString": { int y = Integer.parseInt(a[0]), m = Integer.parseInt(a[1]), d = Integer.parseInt(a[2]); return useReal ? LocalDate.of(y, m, d).toString() : new D(y, m, d).toString(); }
            }
        } catch (DateTimeException e) { return c[0].equals("of") ? "ERR " + e.getMessage() : "ERR"; }
        throw new IllegalArgumentException(c[0]);
    }

    static long randDay(Random r) {
        int k = r.nextInt(4);
        if (k == 0) return MIN_DAY + (long) (r.nextDouble() * (MAX_DAY - MIN_DAY));            // anywhere
        if (k == 1) return -1_000_000 + r.nextInt(2_000_000);                                    // years 0..4700, around the epoch
        if (k == 2) return -800_000 + r.nextInt(80_000);                                         // around year 0 (negative years)
        return (r.nextBoolean() ? MIN_DAY : MAX_DAY - 2000) + r.nextInt(2000);                   // the ends of the range
    }

    // returns the number of differences from the real LocalDate over n random operations
    static long[] randomCheck(int n, long seed) {
        Random r = new Random(seed); long[] diff = new long[7];   // epochDay, ofEpochDay, dow, plusDays, plusMonths, monthsBetween, toString
        for (int i = 0; i < n; i++) {
            long e = randDay(r); LocalDate L = LocalDate.ofEpochDay(e); D x = mine(L);
            if (toEpochDay(x) != e) diff[0]++;
            try { if (!ofEpochDay(e).equals(x)) diff[1]++; } catch (RuntimeException ex) { diff[1]++; }
            if (dayOfWeek(e) != L.getDayOfWeek().getValue()) diff[2]++;
            long nd = switch (r.nextInt(4)) { case 0 -> r.nextInt(60) - 30; case 1 -> r.nextInt(120); case 2 -> r.nextInt(2_000_000) - 1_000_000; default -> r.nextInt(31) + 28; };
            diff[3] += cmp(() -> L.plusDays(nd).toString(), () -> plusDays(x, nd).toString());
            long nm = r.nextBoolean() ? r.nextInt(25) - 12 : r.nextInt(20_000) - 10_000;
            diff[4] += cmp(() -> L.plusMonths(nm).toString(), () -> plusMonths(x, nm).toString());
            LocalDate L2 = LocalDate.ofEpochDay(Math.max(MIN_DAY, Math.min(MAX_DAY, e + (r.nextBoolean() ? r.nextInt(400) - 200 : r.nextInt(200_000) - 100_000))));
            if (ChronoUnit.MONTHS.between(L, L2) != monthsUntil(x, mine(L2))) diff[5]++;
            if (!L.toString().equals(x.toString())) diff[6]++;
        }
        return diff;
    }
    interface S { String get(); }
    static int cmp(S real, S mine) {
        String a, b;
        try { a = real.get(); } catch (DateTimeException ex) { a = "ERR"; }
        try { b = mine.get(); } catch (DateTimeException ex) { b = "ERR"; } catch (ArithmeticException ex) { b = "ARITH"; }
        return a.equals(b) ? 0 : 1;
    }
    // every day in a window, both directions
    static long exhaustive(long from, long to) {
        long bad = 0;
        for (long e = from; e <= to; e++) { LocalDate L = LocalDate.ofEpochDay(e); D x = mine(L); if (toEpochDay(x) != e || !ofEpochDay(e).equals(x) || dayOfWeek(e) != L.getDayOfWeek().getValue()) bad++; }
        return bad;
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { if (args.length > 2) BUGS.add(args[2]); dump(Integer.parseInt(args[1])); return; }
        System.out.println("== the numbers inside ==");
        System.out.println("2026-12-08: epoch day " + toEpochDay(new D(2026, 12, 8)) + ", day of week " + DayOfWeek.of(dayOfWeek(toEpochDay(new D(2026, 12, 8)))) + " (floorMod(epochDay + 3, 7) + 1)");
        System.out.println("toEpochDay(2026-12-08) step by step: 365*2026 = " + 365L * 2026 + ", leap days before 2026 = " + ((2026 + 3) / 4 - (2026 + 99) / 100 + (2026 + 399) / 400)
                + ", (367*12 - 362)/12 = " + (367 * 12 - 362) / 12 + ", + day - 1 = 7, March or later: -1, and -1 more as 2026 is not leap; minus 719528");
        long z = 20_795 + 719_528 - 60;
        System.out.println("ofEpochDay(20795): zeroDay (days since 0000-03-01) = " + z + ", yearEst = (400*zeroDay + 591)/146097 = " + (400 * z + 591) / 146_097
                + ", March-based day of year = " + (z - (365 * 2026L + 2026 / 4 - 2026 / 100 + 2026 / 400)) + ", month0 = (doy*5 + 2)/153 = " + ((z - (365 * 2026L + 2026 / 4 - 2026 / 100 + 2026 / 400)) * 5 + 2) / 153 + " -> month 12, day 8");
        System.out.println("range: " + LocalDate.MIN + " (epoch day " + LocalDate.MIN.toEpochDay() + ") to " + LocalDate.MAX + " (" + LocalDate.MAX.toEpochDay() + ")");
        System.out.println("Jan 31 + 1 month = " + plusMonths(new D(2026, 1, 31), 1) + "; + 1 month again = " + plusMonths(plusMonths(new D(2026, 1, 31), 1), 1) + "; Jan 31 + 2 months = " + plusMonths(new D(2026, 1, 31), 2));
        System.out.println("MONTHS.between(2026-01-31, 2026-02-28) = " + monthsUntil(new D(2026, 1, 31), new D(2026, 2, 28)) + " (packed: " + ((2026 * 12L) * 32 + 31) + " -> " + ((2026 * 12L + 1) * 32 + 28) + ", difference 29 < 32)");
        GregorianCalendar g = new GregorianCalendar(TimeZone.getTimeZone("UTC")); g.clear(); g.set(1582, Calendar.OCTOBER, 10);
        System.out.println("1582-10-10: GregorianCalendar epoch day " + Math.floorDiv(g.getTimeInMillis(), 86_400_000L) + " (Julian calendar before 15 Oct 1582), LocalDate " + toEpochDay(new D(1582, 10, 10)) + " (proleptic Gregorian): 10 days apart");
        System.out.println("== errors ==");
        for (int[] x : new int[][]{{2026, 2, 29}, {2026, 4, 31}, {2026, 13, 1}, {2026, 1, 0}, {1_000_000_000, 1, 1}}) {
            String a, b; try { a = of(x[0], x[1], x[2]).toString(); } catch (DateTimeException e) { a = e.getMessage(); }
            try { b = LocalDate.of(x[0], x[1], x[2]).toString(); } catch (DateTimeException e) { b = e.getMessage(); }
            System.out.println(Arrays.toString(x) + " -> " + a + (a.equals(b) ? " (same as the JDK)" : " (JDK: " + b + ")"));
        }
        System.out.println("== checks ==");
        int ok = 0, okReal = 0;
        for (String[] c : CASES) { if (runCase(c, false).equals(c[2])) ok++; if (runCase(c, true).equals(c[2])) okReal++; }
        System.out.println("hand cases: rebuild " + ok + " of " + CASES.length + ", real LocalDate " + okReal + " of " + CASES.length);
        long from = LocalDate.of(-2000, 1, 1).toEpochDay(), to = LocalDate.of(3000, 12, 31).toEpochDay();
        System.out.println("every day from -2000-01-01 to 3000-12-31 (" + String.format("%,d", to - from + 1) + " days): toEpochDay, ofEpochDay and day of week differ " + exhaustive(from, to) + " times");
        long[] d = randomCheck(300_000, 104);
        System.out.println("300,000 random dates (the whole range, around year 0, the ends): differences epochDay " + d[0] + ", ofEpochDay " + d[1] + ", dayOfWeek " + d[2] + ", plusDays " + d[3] + ", plusMonths " + d[4] + ", MONTHS.between " + d[5] + ", toString " + d[6]);
        String[] bugs = {"LEAP_DIV4_ONLY", "EPOCH_POSITIVE_FORMULA", "OFEPOCH_NO_NEG_ADJUST", "DOW_REMAINDER", "PLUSDAYS_NO_YEAR_ROLL", "PLUSMONTHS_OVERFLOW", "MONTHS_IGNORE_DAY", "TOSTRING_NO_PAD"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b);
            int h = 0; for (String[] c : CASES) if (!runCase(c, false).equals(c[2])) h++;
            long[] x = randomCheck(300_000, 104); long tot = 0; for (long v : x) tot += v;
            BUGS.clear();
            if (h > 0 || tot > 0) caught++;
            System.out.println(b + ": hand cases failing " + h + ", random differences " + String.format("%,d", tot) + " " + Arrays.toString(x));
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }

    // For xcheck.py: epochDay | rebuilt date | dow | plusDays n -> date | plusMonths n -> date | other day | months between
    static void dump(int n) {
        Random r = new Random(4104); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            long e = randDay(r); D x = ofEpochDay(e);
            long nd = r.nextBoolean() ? r.nextInt(60) : r.nextInt(2_000_000) - 1_000_000, nm = r.nextInt(20_000) - 10_000;   // half small, so the fast paths run
            long e2 = Math.max(MIN_DAY, Math.min(MAX_DAY, e + r.nextInt(200_000) - 100_000)); D x2 = ofEpochDay(e2);
            String pdS, pmS;
            try { pdS = plusDays(x, nd).toString(); } catch (RuntimeException ex) { pdS = "ERR"; }
            try { pmS = plusMonths(x, nm).toString(); } catch (RuntimeException ex) { pmS = "ERR"; }
            sb.append(e).append('|').append(x).append('|').append(toEpochDay(x)).append('|').append(dayOfWeek(e)).append('|').append(nd).append('|').append(pdS)
              .append('|').append(nm).append('|').append(pmS).append('|').append(e2).append('|').append(monthsUntil(x, x2)).append('\n');
        }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== the numbers inside ==
2026-12-08: epoch day 20795, day of week TUESDAY (floorMod(epochDay + 3, 7) + 1)
toEpochDay(2026-12-08) step by step: 365*2026 = 739490, leap days before 2026 = 492, (367*12 - 362)/12 = 336, + day - 1 = 7, March or later: -1, and -1 more as 2026 is not leap; minus 719528
ofEpochDay(20795): zeroDay (days since 0000-03-01) = 740263, yearEst = (400*zeroDay + 591)/146097 = 2026, March-based day of year = 282, month0 = (doy*5 + 2)/153 = 9 -> month 12, day 8
range: -999999999-01-01 (epoch day -365243219162) to +999999999-12-31 (365241780471)
Jan 31 + 1 month = 2026-02-28; + 1 month again = 2026-03-28; Jan 31 + 2 months = 2026-03-31
MONTHS.between(2026-01-31, 2026-02-28) = 0 (packed: 778015 -> 778044, difference 29 < 32)
1582-10-10: GregorianCalendar epoch day -141422 (Julian calendar before 15 Oct 1582), LocalDate -141432 (proleptic Gregorian): 10 days apart
== errors ==
[2026, 2, 29] -> Invalid date 'February 29' as '2026' is not a leap year (same as the JDK)
[2026, 4, 31] -> Invalid date 'APRIL 31' (same as the JDK)
[2026, 13, 1] -> Invalid value for MonthOfYear (valid values 1 - 12): 13 (same as the JDK)
[2026, 1, 0] -> Invalid value for DayOfMonth (valid values 1 - 28/31): 0 (same as the JDK)
[1000000000, 1, 1] -> Invalid value for Year (valid values -999999999 - 999999999): 1000000000 (same as the JDK)
== checks ==
hand cases: rebuild 45 of 45, real LocalDate 45 of 45
every day from -2000-01-01 to 3000-12-31 (1,826,578 days): toEpochDay, ofEpochDay and day of week differ 0 times
300,000 random dates (the whole range, around year 0, the ends): differences epochDay 0, ofEpochDay 0, dayOfWeek 0, plusDays 0, plusMonths 0, MONTHS.between 0, toString 0
LEAP_DIV4_ONLY: hand cases failing 3, random differences 2,510 [1551, 0, 0, 940, 19, 0, 0]
EPOCH_POSITIVE_FORMULA: hand cases failing 1, random differences 144,427 [92669, 0, 0, 51758, 0, 0, 0]
OFEPOCH_NO_NEG_ADJUST: hand cases failing 1, random differences 186,235 [0, 123047, 0, 63188, 0, 0, 0]
DOW_REMAINDER: hand cases failing 1, random differences 160,840 [0, 0, 160840, 0, 0, 0, 0]
PLUSDAYS_NO_YEAR_ROLL: hand cases failing 2, random differences 6,204 [0, 0, 0, 6204, 0, 0, 0]
PLUSMONTHS_OVERFLOW: hand cases failing 3, random differences 3,398 [0, 0, 0, 0, 3398, 0, 0]
MONTHS_IGNORE_DAY: hand cases failing 2, random differences 133,503 [0, 0, 0, 0, 0, 133503, 0]
TOSTRING_NO_PAD: hand cases failing 3, random differences 283,416 [0, 0, 0, 85658, 98457, 0, 99301]
8/8 planted bugs caught
```

**What the output shows:**
- **The numbers inside:** the two dry runs from section 1, printed by the program. The range ends are epoch days −365,243,219,162 and 365,241,780,471. Jan 31 + 1 month is Feb 28; adding another month gives **Mar 28** (the 31 was lost at the first step), while Jan 31 + 2 months is Mar 31. `MONTHS.between(Jan 31, Feb 28)` is 0: the packed values differ by 29, less than 32. On 1582-10-10, `GregorianCalendar` and `LocalDate` are 10 days apart, because that day didn't exist in the Gregorian calendar (4 October was followed by 15 October) and `GregorianCalendar` reads it as Julian.
- **Errors:** the five messages are word for word the JDK's. February 29 in a non-leap year gets its own message; `APRIL 31` uses the enum name in capitals; out-of-range fields name the field and its valid range (day of month says `1 - 28/31`).
- **Checks:** 45/45 for both the rebuild and the real class; 0 differences on 1,826,578 consecutive days and on 300,000 random cases.
- **Planted bugs** (hand cases failing, random differences; the bracket splits them over epochDay, ofEpochDay, dayOfWeek, plusDays, plusMonths, MONTHS.between, toString):
  - **`LEAP_DIV4_ONLY` (3 hand, 2,510):** the "every 4 years" rule. It only matters in century years like 1900 and 2100, which is why it survives casual testing.
  - **`EPOCH_POSITIVE_FORMULA` (1, 144,427):** using the positive-year leap-day count for negative years; Java's `/` rounds toward zero, so `(y+3)/4` is wrong below 0. Every BC date is shifted.
  - **`OFEPOCH_NO_NEG_ADJUST` (1, 186,235):** skipping the 400-year shift for days before year 0; the same truncation problem in the other direction.
  - **`DOW_REMAINDER` (1, 160,840):** `%` instead of `floorMod`; every date before 1970 whose remainder is negative gets a day-of-week value of 0 or less (the real method would throw from `DayOfWeek.of`).
  - **`PLUSDAYS_NO_YEAR_ROLL` (2, 6,204):** the fast path forgets the year when crossing 31 December (2026-12-31 + 1 = 2026-01-01). Only offsets that land in the next month by the fast path hit it.
  - **`PLUSMONTHS_OVERFLOW` (3, 3,398):** JavaScript's `Date` behaviour: Jan 31 + 1 month = Mar 3. Java clamps instead.
  - **`MONTHS_IGNORE_DAY` (2, 133,503):** counting calendar-month changes, so Jan 31 → Feb 1 counts as 1 month.
  - **`TOSTRING_NO_PAD` (3, 283,416):** year 999 printed as `999-03-04` instead of `0999-03-04`; ISO-8601 needs at least four digits, and `LocalDate.parse` would reject the unpadded form.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent check of DateLab's rebuild in Python 3: Howard Hinnant's days_from_civil / civil_from_days with Python's floor division,
# itself checked against datetime.date (years 1-9999), then compared line by line with `java DateLab dump N` (and with each planted bug).
import sys, subprocess, random
from datetime import date
MIN, MAX = -365243219162, 365241780471
def leap(y): return y % 4 == 0 and (y % 100 != 0 or y % 400 == 0)
def mlen(y, m): return 29 if m == 2 and leap(y) else 28 if m == 2 else 30 if m in (4, 6, 9, 11) else 31
def days_from_civil(y, m, d):
    y -= m <= 2; era = y // 400; yoe = y - era * 400
    doy = (153 * (m + (-3 if m > 2 else 9)) + 2) // 5 + d - 1
    return era * 146097 + yoe * 365 + yoe // 4 - yoe // 100 + doy - 719468
def civil_from_days(z):
    z += 719468; era = z // 146097; doe = z - era * 146097
    yoe = (doe - doe // 1460 + doe // 36524 - doe // 146096) // 365
    y = yoe + era * 400; doy = doe - (365 * yoe + yoe // 4 - yoe // 100); mp = (5 * doy + 2) // 153
    d = doy - (153 * mp + 2) // 5 + 1; m = mp + (3 if mp < 10 else -9)
    return (y + (m <= 2), m, d)
def fmt(y, m, d):
    ys = ('+' if y > 9999 else '') + str(y) if abs(y) >= 1000 else ('-' if y < 0 else '') + '%04d' % abs(y)
    return f'{ys}-{m:02d}-{d:02d}'
def plus_days(e, n):
    t = e + n
    return 'ERR' if not MIN <= t <= MAX else fmt(*civil_from_days(t))
def plus_months(y, m, d, n):
    c = y * 12 + (m - 1) + n; ny, nm = c // 12, c % 12 + 1
    if not -999999999 <= ny <= 999999999: return 'ERR'
    return fmt(ny, nm, min(d, mlen(ny, nm)))
def months_between(a, b):
    k = (b[0] * 12 + b[1]) - (a[0] * 12 + a[1])
    if k > 0 and b[2] < a[2]: k -= 1
    if k < 0 and b[2] > a[2]: k += 1
    return k
# 1. the Python formulas against datetime.date for every day of years 1-9999
bad = 0
r = random.Random(1); n_dt = 0
for o in list(range(1, 400 * 366)) + [r.randint(1, date(9999, 12, 31).toordinal()) for _ in range(200000)]:
    dd = date.fromordinal(o); e = o - 719163; n_dt += 1
    if civil_from_days(e) != (dd.year, dd.month, dd.day) or days_from_civil(dd.year, dd.month, dd.day) != e or (dd.isoweekday() != (e + 3) % 7 + 1): bad += 1
print(f'Python formulas vs datetime.date: {bad} of {n_dt:,} days differ (the first 400 years day by day, then 200,000 random days up to 9999)')
d, N = sys.argv[1], sys.argv[2]
def expected(row):
    e, _, _, _, nd, _, nm, _, e2, _ = row.split('|'); e, nd, nm, e2 = int(e), int(nd), int(nm), int(e2)
    y, m, dd = civil_from_days(e)
    return [str(e), fmt(y, m, dd), str(e), str((e + 3) % 7 + 1), str(nd), plus_days(e, nd), str(nm), plus_months(y, m, dd, nm), str(e2), str(months_between((y, m, dd), civil_from_days(e2)))]
names = ['epoch day', 'date', 'toEpochDay', 'day of week', '', 'plusDays', '', 'plusMonths', '', 'MONTHS.between']
def compare(bugname=None):
    cmd = ['java', '-cp', d, 'DateLab', 'dump', N] + ([bugname] if bugname else [])
    rows = subprocess.run(cmd, capture_output=True, text=True, check=True).stdout.splitlines()
    per = [0] * 10; badrows = 0
    for row in rows:
        got = row.split('|'); exp = expected(row); diff = [i for i in range(10) if got[i] != exp[i]]
        for i in diff: per[i] += 1
        badrows += bool(diff)
    return len(rows), badrows, {names[i]: per[i] for i in range(10) if per[i]}
n, b, per = compare()
print(f'the rebuild: {b} of {n:,} rows differ from Python {per}')
for bug in ['LEAP_DIV4_ONLY', 'EPOCH_POSITIVE_FORMULA', 'OFEPOCH_NO_NEG_ADJUST', 'DOW_REMAINDER', 'PLUSDAYS_NO_YEAR_ROLL', 'PLUSMONTHS_OVERFLOW', 'MONTHS_IGNORE_DAY', 'TOSTRING_NO_PAD']:
    n, b, per = compare(bug); print(f'{bug}: {b:,} of {n:,} rows differ {per}')
```

Output:

```text
Python formulas vs datetime.date: 0 of 346,399 days differ (the first 400 years day by day, then 200,000 random days up to 9999)
the rebuild: 0 of 50,000 rows differ from Python {}
LEAP_DIV4_ONLY: 275 of 50,000 rows differ {'toEpochDay': 267, 'plusDays': 174, 'plusMonths': 2}
EPOCH_POSITIVE_FORMULA: 15,560 of 50,000 rows differ {'toEpochDay': 15560, 'plusDays': 8826}
OFEPOCH_NO_NEG_ADJUST: 22,765 of 50,000 rows differ {'date': 20429, 'toEpochDay': 20412, 'plusDays': 21477, 'plusMonths': 17852, 'MONTHS.between': 410}
DOW_REMAINDER: 26,679 of 50,000 rows differ {'day of week': 26679}
PLUSDAYS_NO_YEAR_ROLL: 903 of 50,000 rows differ {'plusDays': 903}
PLUSMONTHS_OVERFLOW: 529 of 50,000 rows differ {'plusMonths': 529}
MONTHS_IGNORE_DAY: 21,189 of 50,000 rows differ {'MONTHS.between': 21189}
TOSTRING_NO_PAD: 17,628 of 50,000 rows differ {'date': 16472, 'plusDays': 12048, 'plusMonths': 16189}
```

- Python's `//` rounds down, so Hinnant's formulas need no special case for negative years: the JDK's negative-year branches (`y / -4`, the 400-year adjust) are confirmed by a method that doesn't have them.
- Each bug's damage lands in the columns you would expect: `DOW_REMAINDER` only in day of week, `MONTHS_IGNORE_DAY` only in `MONTHS.between`, `TOSTRING_NO_PAD` in every column that prints a date.

## 4. Timed: conversions, arithmetic, text, the old API
> **In one line:** the date math itself is a few nanoseconds per call; text is where the time goes: formatting with a `DateTimeFormatter` costs about 1–2× `toString`, and parsing with a formatter about 8–11× a hand-written reader; `GregorianCalendar` is the slowest way to get year, month and day out of a day number.
>
> **Picture:** the arithmetic is a calculator; the formatter is a clerk who reads the instruction sheet before writing each date.

```java
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

public class DateTimed {
    static volatile long sink;
    static final String[] OUT = new String[1_000_000];                           // results are kept, so every String must really be built
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static LocalDate manualParse(String s) {                                      // "yyyy-MM-dd" only, by hand: what people write to skip the formatter
        int y = (s.charAt(0) - '0') * 1000 + (s.charAt(1) - '0') * 100 + (s.charAt(2) - '0') * 10 + (s.charAt(3) - '0');
        return LocalDate.of(y, (s.charAt(5) - '0') * 10 + (s.charAt(6) - '0'), (s.charAt(8) - '0') * 10 + (s.charAt(9) - '0'));
    }
    public static void main(String[] a) {
        Random r = new Random(104); int N = 1_000_000;
        LocalDate[] ds = new LocalDate[N]; long[] eds = new long[N]; String[] strs = new String[N]; int[] small = new int[N], big = new int[N], months = new int[N];
        long lo = LocalDate.of(1900, 1, 1).toEpochDay(), hi = LocalDate.of(2100, 12, 31).toEpochDay();
        for (int i = 0; i < N; i++) { eds[i] = lo + (long) (r.nextDouble() * (hi - lo + 1)); ds[i] = LocalDate.ofEpochDay(eds[i]); strs[i] = ds[i].toString(); small[i] = 1 + r.nextInt(20); big[i] = 100 + r.nextInt(10_000); months[i] = 1 + r.nextInt(24); }
        long agree = 0; DateTimeFormatter iso = DateTimeFormatter.ISO_LOCAL_DATE, pat = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        for (int i = 0; i < N; i++) {
            DateLab.D x = DateLab.ofEpochDay(eds[i]); LocalDate d = ds[i];
            agree += x.toString().equals(strs[i]) && DateLab.toEpochDay(x) == eds[i] && LocalDate.parse(strs[i]).equals(d) && manualParse(strs[i]).equals(d) && pat.format(d).equals(strs[i])
                && DateLab.plusDays(x, big[i]).toString().equals(d.plusDays(big[i]).toString()) && DateLab.plusMonths(x, months[i]).toString().equals(d.plusMonths(months[i]).toString()) ? 1 : 0;
        }
        System.out.println("1,000,000 random dates from 1900 to 2100; rebuild, JDK, parsers and formatters agree on " + String.format("%,d", agree));
        System.out.println("== 1. the two conversions, 1,000,000 calls (ms, best of 5 after warm-up) ==");
        Map<String, Runnable> C = new LinkedHashMap<>();
        C.put("LocalDate.toEpochDay", () -> { long s = 0; for (LocalDate d : ds) s += d.toEpochDay(); sink = s; });
        C.put("DateLab.toEpochDay (the rebuild)", () -> { long s = 0; for (LocalDate d : ds) s += DateLab.toEpochDay(new DateLab.D(d.getYear(), d.getMonthValue(), d.getDayOfMonth())); sink = s; });
        C.put("LocalDate.ofEpochDay", () -> { long s = 0; for (long e : eds) s += LocalDate.ofEpochDay(e).getDayOfMonth(); sink = s; });
        C.put("DateLab.ofEpochDay (the rebuild)", () -> { long s = 0; for (long e : eds) s += DateLab.ofEpochDay(e).d(); sink = s; });
        C.put("getDayOfWeek", () -> { long s = 0; for (LocalDate d : ds) s += d.getDayOfWeek().getValue(); sink = s; });
        run(C);
        System.out.println("== 2. arithmetic, 1,000,000 calls ==");
        Map<String, Runnable> P = new LinkedHashMap<>();
        P.put("plusDays(1..20) (mostly the fast path)", () -> { long s = 0; for (int i = 0; i < N; i++) s += ds[i].plusDays(small[i]).getDayOfMonth(); sink = s; });
        P.put("plusDays(100..10,099) (via the epoch day)", () -> { long s = 0; for (int i = 0; i < N; i++) s += ds[i].plusDays(big[i]).getDayOfMonth(); sink = s; });
        P.put("plusMonths(1..24)", () -> { long s = 0; for (int i = 0; i < N; i++) s += ds[i].plusMonths(months[i]).getDayOfMonth(); sink = s; });
        P.put("ChronoUnit.DAYS.between", () -> { long s = 0; for (int i = 1; i < N; i++) s += ChronoUnit.DAYS.between(ds[i - 1], ds[i]); sink = s; });
        P.put("ChronoUnit.MONTHS.between", () -> { long s = 0; for (int i = 1; i < N; i++) s += ChronoUnit.MONTHS.between(ds[i - 1], ds[i]); sink = s; });
        P.put("Period.between", () -> { long s = 0; for (int i = 1; i < N; i++) s += Period.between(ds[i - 1], ds[i]).getDays(); sink = s; });
        run(P);
        System.out.println("== 3. text, 1,000,000 dates (results stored, so every object is really built) ==");
        LocalDate[] PD = new LocalDate[N];
        Map<String, Runnable> T = new LinkedHashMap<>();
        T.put("LocalDate.toString", () -> { for (int i = 0; i < N; i++) OUT[i] = ds[i].toString(); sink = OUT[N - 1].length(); });
        T.put("DateTimeFormatter.ofPattern(\"yyyy-MM-dd\").format", () -> { for (int i = 0; i < N; i++) OUT[i] = pat.format(ds[i]); sink = OUT[N - 1].length(); });
        T.put("LocalDate.parse (ISO formatter)", () -> { for (int i = 0; i < N; i++) PD[i] = LocalDate.parse(strs[i]); sink = PD[N - 1].getDayOfMonth(); });
        T.put("LocalDate.parse(s, ofPattern(\"yyyy-MM-dd\"))", () -> { for (int i = 0; i < N; i++) PD[i] = LocalDate.parse(strs[i], pat); sink = PD[N - 1].getDayOfMonth(); });
        T.put("by hand: charAt digits + LocalDate.of", () -> { for (int i = 0; i < N; i++) PD[i] = manualParse(strs[i]); sink = PD[N - 1].getDayOfMonth(); });
        run(T);
        System.out.println("== 4. the old API, 1,000,000 dates: epoch day -> year, month, day ==");
        Map<String, Runnable> G = new LinkedHashMap<>();
        TimeZone utc = TimeZone.getTimeZone("UTC"); GregorianCalendar gc = new GregorianCalendar(utc);
        G.put("LocalDate.ofEpochDay + getters", () -> { long s = 0; for (long e : eds) { LocalDate d = LocalDate.ofEpochDay(e); s += d.getYear() + d.getMonthValue() + d.getDayOfMonth(); } sink = s; });
        G.put("GregorianCalendar, reused, setTimeInMillis + get", () -> { long s = 0; for (long e : eds) { gc.setTimeInMillis(e * 86_400_000L); s += gc.get(Calendar.YEAR) + gc.get(Calendar.MONTH) + 1 + gc.get(Calendar.DAY_OF_MONTH); } sink = s; });
        G.put("new GregorianCalendar each time", () -> { long s = 0; for (long e : eds) { GregorianCalendar g = new GregorianCalendar(utc); g.setTimeInMillis(e * 86_400_000L); s += g.get(Calendar.YEAR) + g.get(Calendar.MONTH) + 1 + g.get(Calendar.DAY_OF_MONTH); } sink = s; });
        run(G);
    }
    static void run(Map<String, Runnable> m) {
        for (int w = 0; w < 3; w++) for (Runnable x : m.values()) x.run();
        for (var e : m.entrySet()) { System.gc(); System.out.printf("  %-50s %8.1f ms%n", e.getKey(), best(5, e.getValue())); }   // gc first: the previous entry left up to 1,000,000 objects of garbage
    }
}
```

Real output (JDK 21):

```text
1,000,000 random dates from 1900 to 2100; rebuild, JDK, parsers and formatters agree on 1,000,000
== 1. the two conversions, 1,000,000 calls (ms, best of 5 after warm-up) ==
  LocalDate.toEpochDay                                    6.5 ms
  DateLab.toEpochDay (the rebuild)                        7.1 ms
  LocalDate.ofEpochDay                                    4.6 ms
  DateLab.ofEpochDay (the rebuild)                        4.3 ms
  getDayOfWeek                                           12.0 ms
== 2. arithmetic, 1,000,000 calls ==
  plusDays(1..20) (mostly the fast path)                 12.2 ms
  plusDays(100..10,099) (via the epoch day)              18.0 ms
  plusMonths(1..24)                                      14.7 ms
  ChronoUnit.DAYS.between                                10.1 ms
  ChronoUnit.MONTHS.between                               2.2 ms
  Period.between                                         18.0 ms
== 3. text, 1,000,000 dates (results stored, so every object is really built) ==
  LocalDate.toString                                     29.7 ms
  DateTimeFormatter.ofPattern("yyyy-MM-dd").format       55.7 ms
  LocalDate.parse (ISO formatter)                       152.0 ms
  LocalDate.parse(s, ofPattern("yyyy-MM-dd"))           144.6 ms
  by hand: charAt digits + LocalDate.of                  13.5 ms
== 4. the old API, 1,000,000 dates: epoch day -> year, month, day ==
  LocalDate.ofEpochDay + getters                          7.6 ms
  GregorianCalendar, reused, setTimeInMillis + get       63.1 ms
  new GregorianCalendar each time                       149.2 ms
```

- **Conversions (1,000,000 calls):** `LocalDate.toEpochDay` 6.5–9.7 ms and my rebuild 7.1–9.5 ms; `ofEpochDay` 4.6–6.8 ms and mine 4.3–5.2 ms. Both are a few ns per call: a handful of multiplications and divisions, no loops, no tables. `getDayOfWeek` 12.0–14.8 ms (it computes the epoch day, then `floorMod`, then the enum lookup).
- **Arithmetic:** `plusDays` with 1–20 days 11.4–12.4 ms (mostly the fast path, no epoch day) against 100–10,099 days 17.6–19.0 ms (both conversions); `plusMonths` 14.7–15.7 ms. `DAYS.between` 10.1–10.8 ms (two epoch days and a subtraction), `MONTHS.between` 2.2–2.4 ms (packing; the lowest number in the table, which may partly be the JIT simplifying the loop, I didn't check), `Period.between` 18.0–25.1 ms (it builds a `Period` with years, months and days).
- **Text:** `toString` 28.2–41.6 ms; `DateTimeFormatter.ofPattern("yyyy-MM-dd").format` 55.2–60.1 ms (it walks a list of printer objects with a `StringBuilder` and a context object for every date). `LocalDate.parse` 131.6–152.0 ms with the ISO formatter and 141.0–149.9 ms with a pattern: parsing builds a `Parsed` field map and resolves it. Reading the digits with `charAt` and calling `LocalDate.of` took 13.3–18.2 ms, but it accepts only exactly `yyyy-MM-dd` and checks nothing about the characters (`'x' - '0'` is 72, so a stray letter becomes a wrong number instead of an error; `LocalDate.of` only catches it if the result is not a valid date).
- **Old API:** getting year, month and day from an epoch day with `LocalDate.ofEpochDay` 7.6–8.8 ms; a reused `GregorianCalendar` 58.8–64.8 ms (it recomputes all its fields and handles zone and Julian rules); a new `GregorianCalendar` each time 146.8–166.2 ms (each one has a time zone and a 17-field array).

## 5. Patterns in production practice
- **Use `LocalDate` for dates without a time:** birthdays, due dates, billing days, business dates. Never store a date as midnight in some zone (`Date`, `Instant`); it shifts when read in another zone. Databases: SQL `DATE` maps to `LocalDate` in JDBC 4.2 (`setObject`/`getObject(…, LocalDate.class)`).
- **"Today" needs a zone:** `LocalDate.now()` uses the JVM default zone. On a server in UTC, `now()` is still "yesterday" in India until 05:30 IST. Pass the zone that defines the business day: `LocalDate.now(ZoneId.of("Asia/Kolkata"))`, or better a `Clock` you can fix in tests.
- **Day counts:** `ChronoUnit.DAYS.between(a, b)` (end exclusive). For "inclusive" counts add 1 explicitly and say so in the name.
- **Month-end billing:** decide the rule. `plusMonths` from the original anchor each time (`start.plusMonths(k)`), not repeatedly from the last result, or Jan 31 drifts to the 28th forever. For "last day of the month" use `with(TemporalAdjusters.lastDayOfMonth())`.
- **Store and send ISO text** (`2026-12-08`, `LocalDate.toString`/`parse`): sortable as text, no locale. Use a `DateTimeFormatter` constant (it is immutable and thread-safe, unlike `SimpleDateFormat`) for human formats.
- **Weekdays and holidays:** loops of `plusDays(1)` with `getDayOfWeek()` checks are fine for ranges of years; for long ranges compute whole weeks first (`DAYS.between / 7 × 5`) and then the remainder.
- **Hot parsing paths** (logs, big CSV files with fixed formats): a hand-written `yyyy-MM-dd` reader with `LocalDate.of` (which still validates the date) is much faster than a formatter, but check the separators and digits yourself.

## 6. Java built-ins used today, explained
| Built-in | What it does inside | Cost |
|---|---|---|
| `LocalDate.of(y, m, d)` | Range checks for each field, then the month-length check with its own message for February 29 | O(1) |
| `toEpochDay()` | 365y + leap days by division (separate branch for y < 0) + `(367m−362)/12` + day − 1, February correction, − 719,528 | O(1), a few ns |
| `ofEpochDay(e)` | Range check, shift to 0000-03-01, 400-year adjust if negative, year estimate by `(400z+591)/146097`, March-based month by `(5d+2)/153` | O(1) |
| `getDayOfWeek()` | `floorMod(toEpochDay() + 3, 7)` → `DayOfWeek` enum | O(1) |
| `plusDays(n)` | Fast paths for day + n in 1–59, else `ofEpochDay(addExact(toEpochDay(), n))` | O(1) |
| `plusMonths(n)` | Month counter `y×12 + m−1 + n`, `floorDiv`/`floorMod`, year range check, `resolvePreviousValid` clamp | O(1) |
| `ChronoUnit.DAYS.between(a, b)` | `b.toEpochDay() − a.toEpochDay()` (via `until`) | O(1) |
| `ChronoUnit.MONTHS.between(a, b)` | `monthsUntil`: packed (month × 32 + day) difference / 32 | O(1) |
| `Period.between(a, b)` | Total months (adjusted by days), then days, split into years and months | O(1), allocates |
| `LocalDate.toString()` | Year padded to 4 digits (sign kept, `+` above 9999), `-MM-dd` with `StringBuilder` | O(1) |
| `LocalDate.parse(s)` | `DateTimeFormatter.ISO_LOCAL_DATE`: parse into a field map, resolve, validate | about 8–11× a hand reader (measured) |
| `DateTimeFormatter.format` | Runs its printer-parser list against a temporal context | about 1–2× `toString` (measured) |
| `Year.isLeap(y)` / `isLeapYear()` | `(y & 3) == 0 && (y % 100 != 0 \|\| y % 400 == 0)` | O(1) |
| `Math.floorMod`, `floorDiv` | Remainder with the sign of the divisor / division rounding down | O(1) |
| `GregorianCalendar` | Mutable, zone-aware, Julian before 15 Oct 1582, recomputes all fields on change | several × `LocalDate` (measured) |

## 7. Common mistakes
1. **`year % 4 == 0` as the leap rule:** 1900 and 2100 are not leap years (`LEAP_DIV4_ONLY`).
2. **`%` for day of week or anything with negative numbers:** use `Math.floorMod` (`DOW_REMAINDER`). The same goes for `(y + 3) / 4` with negative years (`EPOCH_POSITIVE_FORMULA`).
3. **Adding months repeatedly from the last result:** Jan 31 → Feb 28 → Mar 28 → … Anchor on the original date.
4. **Expecting `MONTHS.between` to count calendar months:** Jan 31 to Feb 28 is 0 months; Jan 31 to Mar 1 is 1. Use `YearMonth.from(a).until(YearMonth.from(b), MONTHS)` if you want month changes.
5. **`LocalDate.now()` without a zone on a server:** the business date is wrong for part of every day.
6. **Using `Date`/`Calendar` for a date:** they are instants with a zone; a birthday stored at midnight IST is the day before in UTC. `Calendar` months start at 0 (`Calendar.OCTOBER` is 9).
7. **Comparing with `==`:** `LocalDate` is a value class; use `equals`, `isBefore`, `isAfter`, `compareTo`.
8. **Formatting with `"YYYY"`:** in a `DateTimeFormatter` pattern, `Y` is the week-based year. Checked on JDK 21: `ofPattern("YYYY-MM-dd", Locale.US)` prints 2026-12-31 as **`2027-12-31`** (and 2026-12-27 as `2027-12-27`), while `Locale.UK` prints `2026-12-31`. Use `yyyy` or `uuuu`.
9. **Writing years below 1000 without padding** or accepting them in custom code (`TOSTRING_NO_PAD`); ISO wants at least four digits.
10. **Assuming `plusDays(1)` is free in hot loops:** it is cheap, but `DateTimeFormatter` around it is not; build text once.

## 8. Every-corner checklist
| Input | Result | Why |
|---|---|---|
| `LocalDate.of(2026, 2, 29)` | `DateTimeException: Invalid date 'February 29' as '2026' is not a leap year` | its own message |
| `LocalDate.of(2026, 4, 31)` | `Invalid date 'APRIL 31'` | enum name |
| `of(2026, 13, 1)` | `Invalid value for MonthOfYear (valid values 1 - 12): 13` | field range |
| `of(1970, 1, 1).toEpochDay()` | 0 | the epoch |
| `of(0, 1, 1).toEpochDay()` | −719,528 | the JDK's constant |
| `ofEpochDay(11016)` | 2000-02-29 | a 400-year leap day |
| `ofEpochDay(365241780472)` | `DateTimeException` | past `LocalDate.MAX` |
| `of(2026, 12, 31).plusDays(1)` | 2027-01-01 | fast path rolls the year |
| `LocalDate.MAX.plusDays(1)` | `DateTimeException` | year 1,000,000,000 is invalid |
| `of(2024, 1, 31).plusMonths(1)` | 2024-02-29 | clamp to a leap February |
| `of(2026, 3, 31).plusMonths(-1)` | 2026-02-28 | clamp works backwards too |
| `MONTHS.between(2026-03-31, 2026-02-28)` | −1 | a full month back (day 28 ≤ 31) |
| `MONTHS.between(2026-03-15, 2026-02-16)` | 0 | not quite a month back |
| `of(-1, 1, 1).getDayOfWeek()` | FRIDAY | floorMod on a negative epoch day |
| `of(999, 3, 4).toString()` | `0999-03-04` | 4-digit padding |
| `of(12345, 6, 7).toString()` | `+12345-06-07` | `+` above 9999 |
| `of(-5, 1, 1).toString()` | `-0005-01-01` | sign, then padding |

## 9. Interview questions with answers
1. **How does `LocalDate` store a date?** Three final fields: `int year`, `short month`, `short day`. Immutable, so thread-safe; no time, no zone.
2. **How do you compute the number of days between two dates?** Convert both to a day count from a fixed origin and subtract: `DAYS.between(a, b) = b.toEpochDay() − a.toEpochDay()`. Never loop day by day.
3. **Write `toEpochDay`.** `365y + (y+3)/4 − (y+99)/100 + (y+399)/400` (for y ≥ 0) + `(367m − 362)/12` + d − 1, minus 1 if m > 2 and minus 1 more if not a leap year, minus 719,528. Explain each term.
4. **Why does `ofEpochDay` start the year in March?** So February, the only month whose length varies, is last; the months before it follow a fixed 153-days-per-5-months pattern that a linear formula captures.
5. **How do you get the day of the week?** `floorMod(epochDay + 3, 7) + 1` with Monday = 1, because 1970-01-01 was a Thursday. `floorMod`, not `%`, for dates before 1970. (Zeller's congruence is the classic formula without an epoch day.)
6. **What is Jan 31 + 1 month?** Feb 28 (29 in a leap year): `plusMonths` clamps with `resolvePreviousValid`. JavaScript's `Date` rolls over to March 3 instead.
7. **What does "proleptic Gregorian" mean, and when does it matter?** Gregorian rules for all years, also before 1582; historical dates before the switch differ from `GregorianCalendar` (10 days in 1582) and from what documents of the time say.
8. **Why prefer `java.time` over `Date`/`Calendar`/`SimpleDateFormat`?** Immutable and thread-safe; separate types for date, time, zone and instant; months 1–12; clear exceptions; faster (measured here: `GregorianCalendar` several times slower). `SimpleDateFormat` is mutable and not thread-safe.
9. **`MONTHS.between(2026-01-31, 2026-02-28)`?** 0: a month counts only when the day of month is reached; the JDK packs month × 32 + day and divides the difference by 32.
10. **`Period` versus `Duration` versus `DAYS.between`?** `Period`: years, months, days (calendar); `Duration`: seconds and nanos (exact time, for `Instant`/`LocalDateTime`); `DAYS.between`: one number of days.
11. **How would you store dates in a database and in JSON?** SQL `DATE` ↔ `LocalDate`; JSON as ISO text `"2026-12-08"` (Jackson's `JavaTimeModule` with `WRITE_DATES_AS_TIMESTAMPS` off, as I know it).
12. **Why is `LocalDate.now()` dangerous on servers?** It uses the default zone; the date depends on where the server runs. Pass a `ZoneId` or inject a `Clock`.

## 10. Scenario-based questions
1. **"Customers in India got their 'due today' email a day late."** The job ran at 00:30 IST, which is 19:00 UTC the previous day, and `LocalDate.now()` on the UTC server returned yesterday's date. Use `LocalDate.now(ZoneId.of("Asia/Kolkata"))` (or the customer's zone) and test with a fixed `Clock`.
2. **"Subscriptions that started on the 31st now renew on the 28th every month."** The code did `next = last.plusMonths(1)`. After February, the 31 is gone. Compute `start.plusMonths(k)` from the anchor, which gives Mar 31 again.
3. **"Two services disagree on whether someone born on 29 Feb 2004 turned 22 on 28 Feb 2026."** One used `Period.between(birth, today).getYears()`: `P21Y11M30D` on 2026-02-28, so 21, and `P22Y1D` on 2026-03-01. The other checked `!today.isBefore(birth.plusYears(22))`, and `birth.plusYears(22)` is **2026-02-28** (clamped), so 22 a day earlier (all three values checked on JDK 21). Pick the legal rule (in some countries the birthday is 1 March in non-leap years) and implement it once.
4. **"A historical archive shows 1582-10-10 as a valid date and the old system said it didn't exist."** The old system used `GregorianCalendar` (Julian before the switch, and the gap); `LocalDate` is proleptic. Decide which calendar the data uses; for pre-1582 European dates, `java.time.chrono` has no Julian chronology built in (as I know it), so convert explicitly.
5. **"Parsing 200 million log lines spends most of its time in `LocalDate.parse`."** Section 4: a formatter parse is about 8–11× a hand reader. Check the fixed `yyyy-MM-dd` layout yourself (digits and dashes), then call `LocalDate.of` (which still validates the date); or cache by the 10-character string, since log dates repeat.
6. **"Report shows 0 months between Jan 31 and Feb 28, finance expected 1."** That is `MONTHS.between`'s rule. Agree on the definition (calendar-month changes: `YearMonth` difference; full months: `MONTHS.between`) and name the method after it.

## 11. Practice tasks and quick revision
**Practice:** [day-104-practice-problems.md](day-104-practice-problems.md) has 12 problems: leap years, `toEpochDay` and `ofEpochDay` by formula, day of week with `floorMod`, the `plusDays` fast paths, `plusMonths` clamping, `MONTHS.between` by packing, `toString` padding, business days, ISO week numbers and more. Each is checked against an independent Python model.

**Tasks:**
1. Run `toEpochDay` by hand for 2000-03-01 (answer 11,017) and `ofEpochDay` for −1 (1969-12-31).
2. Write `dayOfWeek(y, m, d)` without `java.time`, then test it against `LocalDate` for every day of 400 years.
3. Print `start.plusMonths(k)` and the repeated version for `start` = 2026-01-31, k = 1…12, side by side.
4. Count the Friday-the-13ths in one 400-year cycle (I got 688 of 4,800 thirteenths with `LocalDate`; the 13th is slightly more often a Friday than any other weekday).
5. Time `LocalDate.parse` against your hand reader with a `ConcurrentHashMap<String, LocalDate>` cache on 1,000,000 log dates that repeat.

**Quick revision:**
- `LocalDate` = `int year`, `short month`, `short day`; immutable; range ±999,999,999.
- `toEpochDay`: 365y + leap days (division, separate negative branch) + `(367m−362)/12` + d − 1, February correction, − 719,528.
- `ofEpochDay`: + 719,528 − 60 (from 0000-03-01), 400-year adjust if negative, year by `(400z+591)/146097`, month by `(5d+2)/153`, Jan/Feb → next year.
- Day of week: `floorMod(e + 3, 7) + 1`; 1970-01-01 was Thursday.
- Leap: `(y & 3) == 0 && (y % 100 != 0 || y % 400 == 0)`. 400 years = 146,097 days = 20,871 weeks.
- `plusMonths` clamps to the last day; `MONTHS.between` = packed difference / 32.
- Measured: conversions a few ns; formatter format about 1–2× `toString`; formatter parse about 8–11× by hand.
