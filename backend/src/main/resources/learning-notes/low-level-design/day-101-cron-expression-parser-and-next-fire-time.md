# Day 101: Design a Cron Expression Parser and Next-Fire-Time Calculator (parse the 5 fields `minute hour day-of-month month day-of-week` into **one bit mask per field**, apply Vixie cron's odd **day-of-month OR day-of-week** rule, find the next fire time by **jumping field by field** instead of stepping minute by minute, and decide explicitly what happens when **daylight saving time** skips or repeats an hour)

**Goal:**
- Design `Cron.parse(text)` and `next(cron, after)` the way Unix cron, Quartz, Spring's `CronExpression` and Kubernetes `CronJob` do at their core, at a size you can write in an interview:
  - **The syntax:** `*`, a value, `a-b`, `*/n`, `a-b/n`, `a/n` (meaning `a`-max every n), lists with `,`, month names `JAN`–`DEC`, day names `SUN`–`SAT`, day of week 0–7 with both 0 and 7 meaning Sunday, and the macros `@yearly @monthly @weekly @daily @hourly`.
  - **The day rule (Vixie cron, as Linux cron does it):** if both day fields are restricted, a day matches when **either** matches (`0 0 13 * FRI` is "the 13th, and every Friday"). If either field starts with `*`, a day must match **both**, which means just the other one. `*/2` starts with `*`, so it counts as a star.
  - **`next` is strictly after** the given time, and returns "never" for expressions like `0 0 30 2 *`.
  - **The DST policy, made explicit:** a wall time that doesn't exist (spring forward) fires after the gap, shifted by the gap's length (02:30 → 03:30); a wall time that happens twice (fall back) fires **once**, at the earlier offset.
- Get the edge cases right: `0 0 * * 7`, `*/2` in a day field, `3-20/5`, `10-12`, `FRI-MON` (backwards), `*/0`, `60`, `0` as a day of month, 29 February across 2100 (not a leap year), the 31st in a 30-day month, a start that isn't on a whole minute, New York's skipped and repeated hours, and Lord Howe Island's 30-minute DST shift.
- Know what interviewers probe: why bit masks, why jumping beats stepping, why "strictly after", what cron does at DST changes, how a scheduler uses `next`, and how Quartz's 6- and 7-field syntax (`?`, `L`, `W`, `#`) differs.
- Ready for: "Implement a cron parser", "Given a cron string, list the next 5 run times", "Design a job scheduler's trigger", "Why did my 02:30 job not run on Sunday?", "Why did my job run twice?".

**Run:** `javac CronLab.java && java CronLab` on JDK 21 (about 3 s: demos, DST cases, error messages, 36 hand cases, 3,000 random expressions against a brute force, and 10 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac CronLab.java CronTimed.java && java CronTimed` (about 15 s; times change on every run, the dates and counts don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. Time zones come from the JDK's own tz database. What I say about Vixie cron, Quartz, Spring and Kubernetes is as I know them; none of them were run.
- `CronLab` printed the same output on 6 runs (md5 `5a4c971d`), and the pasted output is a 7th. All 36 hand cases (written by me, with expected answers worked out from the rules and a calendar) gave the expected result.
- **The random check inside the lab:** 3,000 random expressions in 5 zones (UTC, New York, London, Kolkata, Lord Howe), with half the start times within 3 hours of a DST change and a quarter of them not on a whole minute. `next` (field jumps) was compared with a minute-by-minute brute force over an 800-day window: 0 differences. **Its limit:** the brute force shares the parser, the day rule and the DST resolution with `next`, so it checks only the jumping. That is why 8 of the 10 planted bugs show 0 there and are caught by the hand cases instead.
- **A second, independent implementation:** `xcheck.py` is a Python 3.13 version written separately (its own parser with sets, its own day rule, its own search, and `zoneinfo` with the system tz database, where `fold=0` gives the earlier offset in an overlap and the pre-gap offset in a gap). `java CronLab dump 4000` prints the 36 hand cases plus 4,000 random cases (5% with a broken field) with Java's answer. Python agreed on **all 4,036**, and on each planted bug it disagreed on between 5 and 1,657 cases, so all 10 are caught independently. The script and its output are in section 10.
- `CronTimed` checks that jumping and stepping give the same answers. Its dates and counts were identical on all 6 runs; times are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - The random generator crashed on its first run (`ArrayIndexOutOfBoundsException: Index 7`): it tried to write day 7 as a name, and there are only 7 names (0–6). It now uses a name only when one exists.
  - The planted bug `NO_STRICTLY_AFTER` was caught by nothing at first. I had planted it as "start the search at the given minute", but the final `isAfter` check still refused the given instant, so the bug did nothing. I re-planted it as the real mistake: start at the given minute **and** accept an equal instant. Then 9 hand cases and 320 random cases caught it.
  - `CronTimed` first took 34 s: the scheduler had 100,000 jobs, and the 29 February chain ran 20,000 fires out to the year 84496. I cut them to 20,000 jobs and 2,000 fires, so it fits the build's time limit. The per-fire costs were about the same.
  - I added a bug argument to `dump` so `xcheck.py` could compare each planted bug with Python (the normal output and its md5 didn't change).
  - The md5 runs were after all of these.

**What you'll be able to do after this:**
- Write a cron parser with bit masks and good error messages from memory.
- Compute next fire times by jumping, and explain the day rule and the DST policy.
- Build a scheduler loop on a priority queue of next fire times.

---

## 1. Words you need today

**One-line summary:** five fields, each a set of allowed values; a time fires when every field allows it.

| Word | Meaning | Example from today |
|---|---|---|
| **Cron expression** | Five space-separated fields: minute, hour, day of month, month, day of week | `*/15 9-17 * * MON-FRI` |
| **Field** | One of the five; a list of items, each a value, a range or a step | `15,45` · `8-18/2` |
| **Step** | `/n`: every n-th value of the range, starting at its first value | `3-20/5` → 3, 8, 13, 18 |
| **Bit mask** | A `long` where bit v is 1 when value v is allowed | minutes `*/15` → bits 0, 15, 30, 45 |
| **Restricted field** | A day field that does not start with `*` | `13`, `FRI`, `1-7` (but not `*/2`) |
| **Vixie rule** | Both day fields restricted → OR; otherwise AND | `0 0 13 * FRI` fires on the 13th and on Fridays |
| **Next fire time** | The first matching minute strictly after a given instant | after 10:15, `*/15` → 10:30 |
| **Field jump** | Skip to the next allowed month, day, hour or minute in one step | 10:01 with minute mask {0} → 11:00 |
| **Wall time / local time** | What the clock on the wall says in a zone | 02:30 in New York |
| **DST gap** | Wall times that don't exist when clocks spring forward | 8 Mar 2026, 02:00–02:59 in New York |
| **DST overlap** | Wall times that happen twice when clocks fall back | 1 Nov 2026, 01:00–01:59 in New York |
| **Offset** | The zone's distance from UTC at an instant | −05:00 (EST), −04:00 (EDT), +05:30 (IST) |
| **Macro** | A name for a common expression | `@daily` = `0 0 * * *` |

---

## 2. Requirements

**One-line summary:** parse the standard 5-field syntax strictly, and answer "when next?" exactly, in any time zone.

**Functional:**
1. `parse(text)` accepts the 5-field syntax (values, ranges, steps, lists, names, 0–7 for day of week, macros) and throws `CronException` with a clear message for anything else.
2. `next(cron, after)` returns the first fire time strictly after `after`, as a `ZonedDateTime` in `after`'s zone, or `null` if it never fires within 28 years.
3. The Vixie day rule, and the DST policy above.

**Non-functional:**
- `next` costs well under a microsecond for common expressions (measured 62–67 ns to 159–179 ns), so a scheduler with many jobs can call it on every fire.
- Deterministic and side-effect free, so it can be tested exactly.
- Errors name the field and the value.

**Out of scope (say so in the interview):** seconds and years fields (Quartz has them), `?`, `L` (last day), `W` (nearest weekday) and `#` (the n-th weekday), `@reboot`, wrap-around ranges like `FRI-MON`, and running the jobs (the scheduler loop in section 10 shows how `next` is used).

---

## 3. Entities and responsibilities

**One-line summary:** an immutable `Cron` of five masks, a parser, `next`, and the DST resolver.

| Class or method | Responsibility |
|---|---|
| `Cron` (record) | The text, five bit masks and the two "starts with `*`" flags; `dayMatches`, `matches` |
| `parse(text)` | Expand a macro, split into 5 fields, build each mask, fold day 7 into day 0, set the star flags |
| `field(s, lo, hi, names, what)` | One field: split by `,`, then each item into range and step, set the bits |
| `value(v, ...)` | A name or a number, checked against `lo`–`hi` |
| `next(cron, after)` | Walk forward by field jumps; resolve the wall time in the zone; insist on strictly after |
| `resolve(local, zone)` | One offset → use it; gap → shift by the gap; overlap → the earlier offset |
| `brute`, `CASES`, `randomCheck`, `dump` | The test machinery: a minute-by-minute search, hand cases, random checks, the Python export |
| `CronException` | A message naming the field and the problem |

---

## 4. The flow

**One-line summary:** fix the biggest unit that's wrong first: month, then day, then hour, then minute.

```text
next(c, after):
  t = after's wall time, truncated to the minute, + 1 minute
  loop (until 28 years pass):
    month not allowed      → t = 1st of next month 00:00; again
    day not allowed        → t = next day 00:00; again
    no allowed hour ≥ t.h  → t = next day 00:00; again
    first allowed hour > t.h → t = that hour :00; again
    no allowed minute ≥ t.m → t = next hour :00; again
    t.m = first allowed minute ≥ t.m
    z = resolve(t, zone)            (gap: shifted later; overlap: earlier offset)
    if z is strictly after `after` → return z
    t += 1 minute; again
  return never
```

```text
How the masks answer "the first allowed value ≥ x" in one instruction:

  minute mask for "0,15,30,45":  bits ...0001 0000 0000 0000 0001 0000 0000 0000 0001 0000 0000 0000 0001
  current minute x = 16
  mask & (-1L << 16)  → clears bits 0..15 → lowest set bit is 30
  Long.numberOfTrailingZeros(...) = 30   → jump straight to :30
  if the AND is 0 → nothing left in this hour → go to the next hour
```

---

## 5. APIs

**One-line summary:** one parse method, one next method, and an immutable value in between.

```java
static Cron parse(String text);                                 // throws CronException("minute 60 is outside 0-59")
static ZonedDateTime next(Cron cron, ZonedDateTime after);      // strictly after; null = never fires
record Cron(String text, long min, long hour, long dom, long mon, long dow, boolean domStar, boolean dowStar) {
    boolean dayMatches(LocalDate d); boolean matches(LocalDateTime t);
}
```

- **Why `ZonedDateTime` and not `Instant`?** A cron expression is about wall time in a zone ("09:00 in Kolkata"). The zone travels with the argument and the answer. A scheduler can store `toInstant()`.
- **Why `null` for never?** `Optional<ZonedDateTime>` is the cleaner public API; the lab uses `null` to keep loops short.
- **Spring's `CronExpression.parse(...).next(temporal)`** is a close match (6 fields, with seconds, as I know it). Quartz's `CronExpression.getNextValidTimeAfter(Date)` is the older equivalent.

---

## 6. The key design decisions

**One-line summary:** six choices, each with the alternative an interviewer may suggest.

1. **Bit masks, one `long` per field.** Membership is a shift and an AND, and "the next allowed value ≥ x" is `numberOfTrailingZeros(mask & (-1L << x))`. A `TreeSet<Integer>` per field (`ceiling(x)`) works too, with boxing and a tree walk. Minutes need 60 bits, so one `long` covers every field.
2. **Jump, don't step.** Stepping minute by minute is the obvious brute force: 33,405–37,588 ns per answer for `0 9 * * MON-FRI`, against 115–125 ns by jumping (measured). For `0 0 29 2 *` stepping (even with whole days skipped) took 69,851–130,424 ns, against 3,231–3,693 ns.
3. **The Vixie day rule, including its `*` test.** It's surprising (`0 0 13 * FRI` is not "Friday the 13th"), but it's what Linux cron does and what people's crontabs assume. Quartz avoids the question by requiring `?` in one of the two day fields. Say which rule you implement.
4. **Strictly after.** A scheduler calls `next(lastFire)`. If `next` could return its argument, the job would fire again at once, forever. The planted bug `NO_STRICTLY_AFTER` failed 9 hand cases.
5. **An explicit DST policy.** The local wall time is what the user wrote, so search in wall time, then resolve:
   - **Gap (spring forward):** shift later by the gap's length, which is what `ZonedDateTime.of` does. A daily 02:30 job runs at 03:30 on that day, instead of not at all. Vixie cron also runs skipped jobs right after the change, as I know it.
   - **Overlap (fall back):** fire once, at the earlier offset. A daily 01:30 job runs once. The cost: a `*/30` job skips the repeated hour (the demo shows 01:00 and 01:30 EDT, then 02:00 EST). For interval jobs that must run every 30 real minutes, schedule in UTC.
6. **A 28-year search limit.** The calendar repeats every 28 years between century exceptions, so 29 February on a given weekday is never further. "Never" can then be answered instead of looping forever. 29 February itself took 8 years across 2100 (the demo: 2096 → 2104).

---

## 7. The full program

`CronLab.java`: the parser, the masks, `next`, the DST resolver, 36 hand cases, the random check against a brute force, 10 planted bugs, and `dump` for the Python check.

```java
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.util.*;

// A 5-field cron expression parser and next-fire-time calculator, with Vixie cron's day rule and an explicit DST policy.
public class CronLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    static class CronException extends RuntimeException { CronException(String m) { super(m); } }

    static final String[] MONTHS = {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
    static final String[] DAYS = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
    static final Map<String, String> MACROS = Map.of("@yearly", "0 0 1 1 *", "@annually", "0 0 1 1 *", "@monthly", "0 0 1 * *",
            "@weekly", "0 0 * * 0", "@daily", "0 0 * * *", "@midnight", "0 0 * * *", "@hourly", "0 * * * *");

    // one bit per allowed value: minute bits 0-59, hour 0-23, day of month 1-31, month 1-12, day of week 0-6 (0 = Sunday)
    record Cron(String text, long min, long hour, long dom, long mon, long dow, boolean domStar, boolean dowStar) {
        boolean dayMatches(LocalDate d) {
            boolean a = (dom >>> d.getDayOfMonth() & 1) != 0, b = (dow >>> (d.getDayOfWeek().getValue() % 7) & 1) != 0;
            if (bug("DOM_DOW_AND") || domStar || dowStar) return a && b;      // a '*' field matches every day, so AND leaves the other one
            return a || b;                                                     // both restricted: Vixie cron fires when EITHER matches
        }
        boolean matches(LocalDateTime t) {
            return (mon >>> t.getMonthValue() & 1) != 0 && dayMatches(t.toLocalDate()) && (hour >>> t.getHour() & 1) != 0 && (min >>> t.getMinute() & 1) != 0;
        }
    }

    static Cron parse(String text) {
        String s = text.trim();
        if (s.startsWith("@")) { String m = MACROS.get(s.toLowerCase(Locale.ROOT)); if (m == null) throw new CronException("unknown macro " + s); s = m; }
        String[] f = s.isEmpty() ? new String[0] : s.split("\\s+");
        if (f.length != 5) throw new CronException("expected 5 fields, got " + f.length);
        long min = field(f[0], 0, 59, null, "minute"), hour = field(f[1], 0, 23, null, "hour"), dom = field(f[2], 1, 31, null, "day of month");
        long mon = field(f[3], 1, 12, MONTHS, "month");
        long dow = field(f[4], 0, bug("DOW_7_NOT_SUNDAY") ? 6 : 7, DAYS, "day of week");
        if ((dow >>> 7 & 1) != 0) dow = (dow | 1) & ~(1L << 7);                // 7 is Sunday too
        boolean domStar = bug("STAR_STEP_NOT_STAR") ? f[2].equals("*") : f[2].startsWith("*");
        boolean dowStar = bug("STAR_STEP_NOT_STAR") ? f[4].equals("*") : f[4].startsWith("*");
        return new Cron(text, min, hour, dom, mon, dow, domStar, dowStar);
    }

    static long field(String s, int lo, int hi, String[] names, String what) {
        long bits = 0;
        for (String part : s.split(",", -1)) {
            if (part.isEmpty()) throw new CronException("empty item in the " + what + " field");
            int slash = part.indexOf('/'), step = 1;
            String range = slash < 0 ? part : part.substring(0, slash);
            if (slash >= 0) {
                String st = part.substring(slash + 1);
                if (!st.matches("[0-9]{1,4}")) throw new CronException("bad step '" + st + "' in the " + what + " field");
                step = Integer.parseInt(st);
                if (step == 0) throw new CronException("step 0 in the " + what + " field");
            }
            int a, b;
            if (range.equals("*")) { a = lo; b = hi; }
            else {
                int dash = range.indexOf('-', 1);
                if (dash > 0) { a = value(range.substring(0, dash), lo, hi, names, what); b = value(range.substring(dash + 1), lo, hi, names, what);
                    if (a > b) throw new CronException(what + " range " + range + " goes backwards"); }
                else { a = value(range, lo, hi, names, what); b = slash >= 0 ? hi : a; }   // "5/15" means 5-max/15
            }
            if (bug("RANGE_EXCLUSIVE") && b > a && !range.equals("*")) b--;
            int start = bug("STEP_FROM_ZERO") ? lo : a;
            for (int v = start; v <= b; v += step) if (v >= a) bits |= 1L << v;
        }
        return bits;
    }

    static int value(String v, int lo, int hi, String[] names, String what) {
        if (names != null) for (int i = 0; i < names.length; i++) if (names[i].equalsIgnoreCase(v)) return names == MONTHS && !bug("MONTH_NAMES_ZERO_BASED") ? i + 1 : i;
        if (!v.matches("[0-9]{1,4}")) throw new CronException("bad value '" + v + "' in the " + what + " field");
        int x = Integer.parseInt(v);
        if (x < lo || x > hi) throw new CronException(what + " " + x + " is outside " + lo + "-" + hi);
        return x;
    }

    // The first fire time strictly after `after`. DST policy: a wall time that doesn't exist (spring forward) fires at the
    // same offset distance after the gap (02:30 -> 03:30); a wall time that happens twice (fall back) fires once, at the earlier offset.
    static ZonedDateTime next(Cron c, ZonedDateTime after) {
        ZoneId z = after.getZone(); Instant ai = after.toInstant();
        LocalDateTime t = after.toLocalDateTime().truncatedTo(ChronoUnit.MINUTES);
        if (!bug("NO_STRICTLY_AFTER") || !after.toLocalDateTime().equals(t)) t = t.plusMinutes(1);
        int lastYear = t.getYear() + 28;                                       // Feb 29 on a Friday can be 28 years away
        while (t.getYear() <= lastYear) {
            if ((c.mon() >>> t.getMonthValue() & 1) == 0) {
                t = bug("NO_ROLLOVER_RESET") ? t.plusMonths(1) : t.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay(); continue;
            }
            if (!c.dayMatches(t.toLocalDate())) { t = t.toLocalDate().plusDays(1).atStartOfDay(); continue; }
            long h = c.hour() & (-1L << t.getHour());
            if (h == 0) { t = t.toLocalDate().plusDays(1).atStartOfDay(); continue; }
            int nh = Long.numberOfTrailingZeros(h);
            if (nh != t.getHour()) { t = t.toLocalDate().atTime(nh, 0); continue; }
            long m = c.min() & (-1L << t.getMinute());
            if (m == 0) { t = t.truncatedTo(ChronoUnit.HOURS).plusHours(1); continue; }
            t = t.withMinute(Long.numberOfTrailingZeros(m));
            ZonedDateTime zdt = resolve(t, z);
            if (zdt != null && (bug("NO_STRICTLY_AFTER") ? !zdt.toInstant().isBefore(ai) : zdt.toInstant().isAfter(ai))) return zdt;
            t = t.plusMinutes(1);
        }
        return null;                                                           // never fires (for example "0 0 30 2 *")
    }

    static ZonedDateTime resolve(LocalDateTime t, ZoneId z) {
        List<ZoneOffset> offs = z.getRules().getValidOffsets(t);
        if (offs.size() == 1) return ZonedDateTime.ofLocal(t, z, offs.get(0));
        if (offs.isEmpty()) return bug("GAP_SKIP") ? null : ZonedDateTime.of(t, z);   // ZonedDateTime.of moves a gap time later by the gap's length
        return ZonedDateTime.ofLocal(t, z, offs.get(bug("OVERLAP_LATER") ? 1 : 0));    // earlier offset first in the list
    }

    // Brute force for the random check: step one minute at a time (skipping days that can't match), same DST policy.
    static ZonedDateTime brute(Cron c, ZonedDateTime after, int days) {
        ZoneId z = after.getZone(); Instant ai = after.toInstant();
        LocalDateTime t = after.toLocalDateTime().truncatedTo(ChronoUnit.MINUTES).plusMinutes(1), end = t.plusDays(days);
        while (t.isBefore(end)) {
            if ((c.mon() >>> t.getMonthValue() & 1) == 0 || !c.dayMatches(t.toLocalDate())) { t = t.toLocalDate().plusDays(1).atStartOfDay(); continue; }
            if (c.matches(t)) { ZonedDateTime zdt = resolve(t, z); if (zdt != null && zdt.toInstant().isAfter(ai)) return zdt; }
            t = t.plusMinutes(1);
        }
        return null;
    }

    static String show(ZonedDateTime z) { return z == null ? "never" : z.toLocalDateTime() + " " + z.getOffset() + " " + z.getDayOfWeek().toString().substring(0, 3); }
    static String nextN(String expr, String zone, String after, int n) {
        Cron c = parse(expr); ZonedDateTime t = LocalDateTime.parse(after).atZone(ZoneId.of(zone)); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { t = next(c, t); sb.append(i == 0 ? "" : " | ").append(show(t)); if (t == null) break; }
        return sb.toString();
    }

    // hand cases: expression, zone, start (local), expected next fire (local + offset) or "ERR: message"
    static final String[][] CASES = {
        {"*/15 * * * *", "UTC", "2026-03-01T10:07", "2026-03-01T10:15 Z SUN"},
        {"*/15 * * * *", "UTC", "2026-03-01T10:15", "2026-03-01T10:30 Z SUN"},
        {"0 9 * * MON-FRI", "UTC", "2026-12-04T09:00", "2026-12-07T09:00 Z MON"},
        {"0 0 * * 7", "UTC", "2026-12-08T00:00", "2026-12-13T00:00 Z SUN"},
        {"0 0 * * 0", "UTC", "2026-12-08T00:00", "2026-12-13T00:00 Z SUN"},
        {"0 0 13 * FRI", "UTC", "2026-02-01T00:00", "2026-02-06T00:00 Z FRI"},
        {"0 0 13 * *", "UTC", "2026-02-01T00:00", "2026-02-13T00:00 Z FRI"},
        {"0 0 */2 * MON", "UTC", "2026-06-01T00:00", "2026-06-15T00:00 Z MON"},
        {"0 0 1-7 * MON", "UTC", "2026-06-01T00:00", "2026-06-02T00:00 Z TUE"},
        {"3-20/5 * * * *", "UTC", "2026-01-01T00:00", "2026-01-01T00:03 Z THU"},
        {"0 0 1 JAN,JUL *", "UTC", "2026-02-01T00:00", "2026-07-01T00:00 Z WED"},
        {"0 12 1 FEB *", "UTC", "2026-01-15T00:00", "2026-02-01T12:00 Z SUN"},
        {"10-12 0 * * *", "UTC", "2026-01-01T00:11", "2026-01-01T00:12 Z THU"},
        {"0 0 29 2 *", "UTC", "2026-03-01T00:00", "2028-02-29T00:00 Z TUE"},
        {"0 0 29 2 *", "UTC", "2096-03-01T00:00", "2104-02-29T00:00 Z FRI"},
        {"0 0 31 * *", "UTC", "2026-04-15T00:00", "2026-05-31T00:00 Z SUN"},
        {"0 0 30 2 *", "UTC", "2026-01-01T00:00", "never"},
        {"30 23 31 12 *", "UTC", "2026-12-31T23:30", "2027-12-31T23:30 Z FRI"},
        {"30 2 * * *", "America/New_York", "2026-03-08T00:00", "2026-03-08T03:30 -04:00 SUN"},
        {"30 * * * *", "America/New_York", "2026-03-08T01:30", "2026-03-08T03:30 -04:00 SUN"},
        {"30 1 * * *", "America/New_York", "2026-11-01T00:00", "2026-11-01T01:30 -04:00 SUN"},
        {"*/20 * * * *", "America/New_York", "2026-11-01T01:45", "2026-11-01T02:00 -05:00 SUN"},
        {"15 2 * * *", "Australia/Lord_Howe", "2026-10-04T00:00", "2026-10-04T02:45 +11:00 SUN"},
        {"0 9 * * *", "Asia/Kolkata", "2026-12-08T09:00", "2026-12-09T09:00 +05:30 WED"},
        {"@weekly", "UTC", "2026-12-08T00:00", "2026-12-13T00:00 Z SUN"},
        {"@hourly", "UTC", "2026-12-08T10:59", "2026-12-08T11:00 Z TUE"},
        {"0 0 * * SUN-SAT", "UTC", "2026-12-08T00:00", "2026-12-09T00:00 Z WED"},
        {"60 * * * *", "UTC", "2026-01-01T00:00", "ERR: minute 60 is outside 0-59"},
        {"0 0 * * 8", "UTC", "2026-01-01T00:00", "ERR: day of week 8 is outside 0-7"},
        {"0 0 * *", "UTC", "2026-01-01T00:00", "ERR: expected 5 fields, got 4"},
        {"*/0 * * * *", "UTC", "2026-01-01T00:00", "ERR: step 0 in the minute field"},
        {"0 0 * * FRI-MON", "UTC", "2026-01-01T00:00", "ERR: day of week range FRI-MON goes backwards"},
        {"1,,2 * * * *", "UTC", "2026-01-01T00:00", "ERR: empty item in the minute field"},
        {"0 0 0 * *", "UTC", "2026-01-01T00:00", "ERR: day of month 0 is outside 1-31"},
        {"@reboot", "UTC", "2026-01-01T00:00", "ERR: unknown macro @reboot"},
        {"0 0 * JANUARY *", "UTC", "2026-01-01T00:00", "ERR: bad value 'JANUARY' in the month field"},
    };

    static String runCase(String[] cs) {
        try { return show(next(parse(cs[0]), LocalDateTime.parse(cs[2]).atZone(ZoneId.of(cs[1])))); }
        catch (CronException e) { return "ERR: " + e.getMessage(); }
    }
    static int handFails() { int bad = 0; for (String[] cs : CASES) if (!runCase(cs).equals(cs[3])) bad++; return bad; }

    static final String[] ZONES = {"UTC", "America/New_York", "Europe/London", "Asia/Kolkata", "Australia/Lord_Howe"};
    static String randomField(Random r, int lo, int hi, String[] names) {
        int k = r.nextInt(10);
        if (k < 3) return "*";
        if (k < 4) return "*/" + (1 + r.nextInt(Math.min(hi - lo + 1, 20)));
        StringBuilder sb = new StringBuilder();
        int items = 1 + r.nextInt(3);
        for (int i = 0; i < items; i++) {
            if (i > 0) sb.append(',');
            int a = lo + r.nextInt(hi - lo + 1), b = a + r.nextInt(hi - a + 1);
            String sa = String.valueOf(a);
            if (names != null && r.nextInt(3) == 0) { int idx = names.length == 12 ? a - 1 : a; if (idx < names.length) sa = names[idx]; }
            int form = r.nextInt(4);
            if (form == 0) sb.append(sa);
            else if (form == 1) sb.append(sa).append('-').append(b);
            else if (form == 2) sb.append(sa).append('-').append(b).append('/').append(1 + r.nextInt(5));
            else sb.append(sa).append('/').append(1 + r.nextInt(10));
        }
        return sb.toString();
    }
    static String randomExpr(Random r) {
        return randomField(r, 0, 59, null) + " " + randomField(r, 0, 23, null) + " " + (r.nextInt(3) == 0 ? randomField(r, 1, 31, null) : "*") + " "
                + (r.nextInt(4) == 0 ? randomField(r, 1, 12, MONTHS) : "*") + " " + (r.nextInt(3) == 0 ? randomField(r, 0, 7, DAYS) : "*");
    }
    static ZonedDateTime randomStart(Random r, String zone) {
        ZoneId z = ZoneId.of(zone);
        Instant base = Instant.parse("2026-01-01T00:00:00Z").plusSeconds((long) r.nextInt(2 * 365 * 24 * 60) * 60);
        if (r.nextBoolean()) {                                                 // half the starts sit within 3 hours of a DST change
            ZoneOffsetTransition tr = z.getRules().nextTransition(base);
            if (tr != null) base = tr.getInstant().plusSeconds((r.nextInt(361) - 180) * 60L);
        }
        if (r.nextInt(4) == 0) base = base.plusSeconds(r.nextInt(60));       // sometimes not on a whole minute
        return base.atZone(z);
    }

    // returns {differences, cases compared, never-in-window}
    static int[] randomCheck(int n, long seed) {
        Random r = new Random(seed); int diff = 0, cmp = 0, none = 0;
        for (int i = 0; i < n; i++) {
            String e = randomExpr(r); String zone = ZONES[r.nextInt(ZONES.length)]; ZonedDateTime st = randomStart(r, zone);
            Cron c;
            try { c = parse(e); } catch (CronException ex) { continue; }
            ZonedDateTime f = next(c, st), b = brute(c, st, 800);
            cmp++;
            if (b == null) { none++; if (f != null && f.toInstant().isBefore(st.toInstant().plus(Duration.ofDays(799)))) diff++; }
            else if (f == null || !f.equals(b)) diff++;
        }
        return new int[]{diff, cmp, none};
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { if (args.length > 2) BUGS.add(args[2]); dump(Integer.parseInt(args[1])); return; }
        System.out.println("== next fire times ==");
        System.out.println("*/15 9-17 * * MON-FRI in UTC after Fri 2026-12-11 16:50: " + nextN("*/15 9-17 * * MON-FRI", "UTC", "2026-12-11T16:50", 4));
        System.out.println("0 0 13 * FRI (13th OR Friday) after 2026-02-01: " + nextN("0 0 13 * FRI", "UTC", "2026-02-01T00:00", 4));
        System.out.println("0 0 */2 * MON ('*/2' counts as '*', so odd days AND Mondays): " + nextN("0 0 */2 * MON", "UTC", "2026-06-01T00:00", 3));
        System.out.println("0 0 29 2 * after 2096-03-01 (2100 is not a leap year): " + nextN("0 0 29 2 *", "UTC", "2096-03-01T00:00", 2));
        System.out.println("0 0 30 2 *: " + nextN("0 0 30 2 *", "UTC", "2026-01-01T00:00", 1));
        System.out.println("== DST ==");
        System.out.println("30 2 * * * in New York around 8 Mar 2026 (02:00-03:00 doesn't exist): " + nextN("30 2 * * *", "America/New_York", "2026-03-07T00:00", 3));
        System.out.println("30 1 * * * in New York around 1 Nov 2026 (01:00-02:00 happens twice): " + nextN("30 1 * * *", "America/New_York", "2026-10-31T00:00", 3));
        System.out.println("*/30 * * * * in New York from 00:40 on 1 Nov 2026: " + nextN("*/30 * * * *", "America/New_York", "2026-11-01T00:40", 4));
        System.out.println("15 2 * * * on Lord Howe Island (a 30-minute DST shift) around 4 Oct 2026: " + nextN("15 2 * * *", "Australia/Lord_Howe", "2026-10-03T00:00", 2));
        System.out.println("== errors ==");
        for (String bad : new String[]{"60 * * * *", "0 0 * *", "*/0 * * * *", "0 0 * * FRI-MON", "0 0 * JANUARY *", "0 0 0 * *", "@reboot"}) {
            try { parse(bad); System.out.println(bad + " -> accepted?"); } catch (CronException e) { System.out.println("'" + bad + "' -> " + e.getMessage()); }
        }
        int hf = handFails();
        System.out.println("== checks ==");
        System.out.println("hand cases: " + (CASES.length - hf) + " of " + CASES.length + " as expected");
        for (String[] cs : CASES) if (!runCase(cs).equals(cs[3])) System.out.println("  FAIL " + Arrays.toString(cs) + " got " + runCase(cs));
        int[] rc = randomCheck(3000, 42);
        System.out.println("random expressions vs minute-by-minute brute force (800-day window, 5 zones, half the starts near a DST change): " + rc[0] + " differ of " + rc[1] + " (" + rc[2] + " never fire inside the window)");
        String[] bugs = {"DOM_DOW_AND", "STAR_STEP_NOT_STAR", "DOW_7_NOT_SUNDAY", "STEP_FROM_ZERO", "RANGE_EXCLUSIVE", "MONTH_NAMES_ZERO_BASED", "NO_ROLLOVER_RESET", "NO_STRICTLY_AFTER", "GAP_SKIP", "OVERLAP_LATER"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b);
            int h = handFails(); int[] x = randomCheck(3000, 42);
            BUGS.clear();
            if (h > 0 || x[0] > 0) caught++;
            System.out.println(b + ": hand cases failing " + h + ", random differing from brute force " + x[0]);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }

    // For xcheck.py: expression | zone | start (ISO with offset) | Java's answer; "dump N BUG" plants one bug first
    static void dump(int n) {
        Random r = new Random(4242);
        StringBuilder sb = new StringBuilder();
        for (String[] cs : CASES) {
            ZonedDateTime st = LocalDateTime.parse(cs[2]).atZone(ZoneId.of(cs[1]));
            sb.append(cs[0]).append('|').append(cs[1]).append('|').append(st.toOffsetDateTime()).append('|').append(answer(cs[0], st)).append('\n');
        }
        for (int i = 0; i < n; i++) {
            String e = r.nextInt(20) == 0 ? mangle(randomExpr(r), r) : randomExpr(r); String zone = ZONES[r.nextInt(ZONES.length)]; ZonedDateTime st = randomStart(r, zone);
            sb.append(e).append('|').append(zone).append('|').append(st.toOffsetDateTime()).append('|').append(answer(e, st)).append('\n');
        }
        System.out.print(sb);
    }
    static String mangle(String e, Random r) {
        String[] bad = {"60", "24", "32", "13", "8", "0", "*/0", "5-1", ",", "MON-SUN", "x"};
        String[] f = e.split(" "); f[r.nextInt(5)] = bad[r.nextInt(bad.length)]; return String.join(" ", f);
    }
    static String answer(String e, ZonedDateTime st) {
        try { ZonedDateTime f = next(parse(e), st); return f == null ? "never" : f.toOffsetDateTime().toString(); }
        catch (CronException ex) { return "ERR"; }
    }
}
```

Real output (JDK 21):

```text
== next fire times ==
*/15 9-17 * * MON-FRI in UTC after Fri 2026-12-11 16:50: 2026-12-11T17:00 Z FRI | 2026-12-11T17:15 Z FRI | 2026-12-11T17:30 Z FRI | 2026-12-11T17:45 Z FRI
0 0 13 * FRI (13th OR Friday) after 2026-02-01: 2026-02-06T00:00 Z FRI | 2026-02-13T00:00 Z FRI | 2026-02-20T00:00 Z FRI | 2026-02-27T00:00 Z FRI
0 0 */2 * MON ('*/2' counts as '*', so odd days AND Mondays): 2026-06-15T00:00 Z MON | 2026-06-29T00:00 Z MON | 2026-07-13T00:00 Z MON
0 0 29 2 * after 2096-03-01 (2100 is not a leap year): 2104-02-29T00:00 Z FRI | 2108-02-29T00:00 Z WED
0 0 30 2 *: never
== DST ==
30 2 * * * in New York around 8 Mar 2026 (02:00-03:00 doesn't exist): 2026-03-07T02:30 -05:00 SAT | 2026-03-08T03:30 -04:00 SUN | 2026-03-09T02:30 -04:00 MON
30 1 * * * in New York around 1 Nov 2026 (01:00-02:00 happens twice): 2026-10-31T01:30 -04:00 SAT | 2026-11-01T01:30 -04:00 SUN | 2026-11-02T01:30 -05:00 MON
*/30 * * * * in New York from 00:40 on 1 Nov 2026: 2026-11-01T01:00 -04:00 SUN | 2026-11-01T01:30 -04:00 SUN | 2026-11-01T02:00 -05:00 SUN | 2026-11-01T02:30 -05:00 SUN
15 2 * * * on Lord Howe Island (a 30-minute DST shift) around 4 Oct 2026: 2026-10-03T02:15 +10:30 SAT | 2026-10-04T02:45 +11:00 SUN
== errors ==
'60 * * * *' -> minute 60 is outside 0-59
'0 0 * *' -> expected 5 fields, got 4
'*/0 * * * *' -> step 0 in the minute field
'0 0 * * FRI-MON' -> day of week range FRI-MON goes backwards
'0 0 * JANUARY *' -> bad value 'JANUARY' in the month field
'0 0 0 * *' -> day of month 0 is outside 1-31
'@reboot' -> unknown macro @reboot
== checks ==
hand cases: 36 of 36 as expected
random expressions vs minute-by-minute brute force (800-day window, 5 zones, half the starts near a DST change): 0 differ of 3000 (0 never fire inside the window)
DOM_DOW_AND: hand cases failing 2, random differing from brute force 0
STAR_STEP_NOT_STAR: hand cases failing 1, random differing from brute force 0
DOW_7_NOT_SUNDAY: hand cases failing 2, random differing from brute force 0
STEP_FROM_ZERO: hand cases failing 1, random differing from brute force 0
RANGE_EXCLUSIVE: hand cases failing 1, random differing from brute force 0
MONTH_NAMES_ZERO_BASED: hand cases failing 2, random differing from brute force 0
NO_ROLLOVER_RESET: hand cases failing 2, random differing from brute force 316
NO_STRICTLY_AFTER: hand cases failing 9, random differing from brute force 320
GAP_SKIP: hand cases failing 2, random differing from brute force 0
OVERLAP_LATER: hand cases failing 1, random differing from brute force 0
10/10 planted bugs caught
```

---

## 8. How the built-in pieces work inside

**One-line summary:** `java.time` does the calendar and the zones; `Long` does the bit tricks; know the costs.

| Built-in | What it does inside | Cost |
|---|---|---|
| `Long.numberOfTrailingZeros(x)` | Index of the lowest 1 bit; a single CPU instruction (`TZCNT`) as a JIT intrinsic | O(1) |
| `mask & (-1L << x)` | Clears bits below x | O(1) |
| `LocalDateTime.plusDays/plusMonths/withMinute` | Immutable: each returns a new object; `plusMonths` clamps the day (31 Jan + 1 month = 28 Feb) | O(1), one allocation |
| `LocalDate.getDayOfWeek()` | Computed from the epoch day with a modulo | O(1) |
| `ZoneRules.getValidOffsets(local)` | 1 offset normally, 0 in a gap, 2 in an overlap; a binary search over the zone's transitions | O(log transitions) |
| `ZonedDateTime.of(local, zone)` | In a gap, moves the time later by the gap's length; in an overlap, picks the earlier offset | O(log transitions) |
| `ZonedDateTime.ofLocal(local, zone, preferred)` | Uses the preferred offset when it's valid | same |
| `ZoneRules.nextTransition(instant)` | The next DST change (used by the test to start near one) | O(log transitions) |
| `String.split("\\s+")` | Compiles a regex each call (a single-character literal has a fast path, this one doesn't) | O(n) plus the compile |
| `String.matches("[0-9]{1,4}")` | `Pattern.matches`: compiles the pattern on **every** call | about a microsecond with the compile |
| `PriorityQueue` | Binary heap: `poll` and `add` are O(log n) | used by the scheduler |

- **Why parsing costs about a microsecond (986–1,075 ns measured):** each value goes through `String.matches`, which compiles its regex every time. A precompiled `Pattern` or a hand-written digit loop would be several times faster. It rarely matters, since an expression is parsed once and `next` is called many times.
- **The `plusMonths` trap:** jumping to "the same day next month" clamps the 31st to the 30th. The lab always jumps to the **1st** of the next month at 00:00 and lets the day check find the day. The planted bug `NO_ROLLOVER_RESET` used `t.plusMonths(1)`, keeping the day, hour and minute: 2 hand cases and 316 random cases failed.

---

## 9. Dry run: `0 9 * * MON-FRI` after Friday 2026-12-04 09:00 UTC

**One-line summary:** follow `t` through each jump.

Masks: minute {0}, hour {9}, day of month all (`*`), month all, day of week {1..5}. The day-of-month field is `*`, so a day must match day of week only.

| Step | `t` | Check | Effect |
|---|---|---|---|
| 1 | Fri 09:00 → 09:01 | strictly after: start one minute later | `t` = Fri 09:01 |
| 2 | Fri 09:01 | month ok, day ok (Fri), first allowed hour ≥ 9 is 9 = current | stay in hour 9 |
| 3 | Fri 09:01 | minute mask {0} & bits ≥ 1 = empty | `t` = Fri 10:00 |
| 4 | Fri 10:00 | hour mask {9} & bits ≥ 10 = empty | `t` = Sat 00:00 |
| 5 | Sat 00:00 | Saturday not in MON-FRI | `t` = Sun 00:00 |
| 6 | Sun 00:00 | Sunday not in MON-FRI | `t` = Mon 00:00 |
| 7 | Mon 00:00 | day ok; first allowed hour ≥ 0 is 9 | `t` = Mon 09:00 |
| 8 | Mon 09:00 | first allowed minute ≥ 0 is 0 | `t` = Mon 09:00 |
| 9 | Mon 09:00 | UTC: one offset; after Fri 09:00? yes | return **Mon 2026-12-07 09:00 Z** |

**Dry run with DST: `30 2 * * *` in New York after Sat 2026-03-07 02:30 −05:00**

| Step | `t` | Check | Effect |
|---|---|---|---|
| 1 | Sat 02:31 | hour 2 ok, minute mask {30} & bits ≥ 31 empty | `t` = Sat 03:00 |
| 2 | Sat 03:00 | hour mask {2} & bits ≥ 3 empty | `t` = Sun 00:00 |
| 3 | Sun 00:00 | first hour ≥ 0 is 2; first minute is 30 | `t` = Sun 02:30 |
| 4 | Sun 02:30 | `getValidOffsets` is empty: a gap (02:00–03:00 doesn't exist) | `ZonedDateTime.of` shifts by 1 hour: 03:30 −04:00 |
| 5 | | 03:30 EDT is after Sat 02:30 EST | return **Sun 03:30 −04:00** |

The next call starts at Sun 03:31, so the job doesn't run again at a "real" 03:30 hour. On Monday it is back at 02:30 −04:00.

---

## 10. Sizes and speed, measured

**One-line summary:** jumping costs about a hundred nanoseconds, stepping costs tens of microseconds; a scheduler is dominated by the heap and `next`.

```java
import java.time.*;
import java.util.*;

// Timings for CronLab: parsing, next() by field jumps vs minute stepping, time zones, and a scheduler loop. Best of 5 after a warm-up.
public class CronTimed {
    interface Job { long run(); }
    static double best(Job j) { long chk = j.run(); long b = Long.MAX_VALUE; for (int i = 0; i < 5; i++) { long t = System.nanoTime(); long c = j.run(); b = Math.min(b, System.nanoTime() - t); if (c != chk) throw new AssertionError(); } return b / 1e6; }
    static long chain(CronLab.Cron c, ZonedDateTime t, int n) { long s = 0; for (int i = 0; i < n; i++) { t = CronLab.next(c, t); s += t.toEpochSecond(); } return s; }
    static long chainBrute(CronLab.Cron c, ZonedDateTime t, int n) { long s = 0; for (int i = 0; i < n; i++) { t = CronLab.brute(c, t, 4000); s += t.toEpochSecond(); } return s; }

    public static void main(String[] args) {
        String[] pool = {"*/5 * * * *", "0 9 * * MON-FRI", "0 0 13 * FRI", "15,45 8-18/2 1-15 JAN-JUN *", "@daily", "0 0 29 2 *", "30 2 * * *", "1-59/7 */3 * * SUN,SAT"};
        int P = 1_000_000;
        double tp = best(() -> { long s = 0; for (int i = 0; i < P; i++) s += CronLab.parse(pool[i & 7]).min(); return s; });
        System.out.printf("parse %,d expressions: %.1f ms (%.0f ns each)%n", P, tp, tp * 1e6 / P);
        ZonedDateTime u = LocalDateTime.parse("2026-01-01T00:00").atZone(ZoneId.of("UTC")), ny = LocalDateTime.parse("2026-01-01T00:00").atZone(ZoneId.of("America/New_York"));
        String[][] ex = {{"*/5 * * * *", "200000"}, {"0 9 * * MON-FRI", "200000"}, {"0 0 13 * FRI", "200000"}, {"0 0 29 2 *", "2000"}};
        for (String[] e : ex) {
            CronLab.Cron c = CronLab.parse(e[0]); int n = Integer.parseInt(e[1]), nb = n / 100;
            double f = best(() -> chain(c, u, n)), fz = best(() -> chain(c, ny, n)), b = best(() -> chainBrute(c, u, nb));
            ZonedDateTime last = u; for (int i = 0; i < n; i++) last = CronLab.next(c, last);
            boolean same = true; ZonedDateTime a1 = u, a2 = u; for (int i = 0; i < nb; i++) { a1 = CronLab.next(c, a1); a2 = CronLab.brute(c, a2, 4000); same &= a1.equals(a2); }
            System.out.printf("%-16s %,7d fires to %s: jumps %.1f ms (%.0f ns each) in UTC, %.1f ms in New York; minute stepping %.0f ns each (%,d fires, same answers %b)%n",
                    e[0], n, last.toLocalDate(), f, f * 1e6 / n, fz, b * 1e6 / nb, nb, same);
        }
        // a scheduler: 100,000 jobs in a priority queue keyed by next fire time, run for one simulated day
        Random r = new Random(5);
        String[] shapes = {"*/5 * * * *", "0 * * * *", "0 9 * * MON-FRI", "*/15 9-17 * * *", "30 2 * * *", "0 0 1 * *", "0 0 13 * FRI", "45 */6 * * *"};
        int J = 20_000;
        CronLab.Cron[] jobs = new CronLab.Cron[J]; for (int i = 0; i < J; i++) jobs[i] = CronLab.parse(shapes[r.nextInt(shapes.length)]);
        ZonedDateTime start = LocalDateTime.parse("2026-12-07T00:00").atZone(ZoneId.of("Asia/Kolkata")); Instant end = start.plusDays(1).toInstant();
        long[] fires = new long[1];
        double ts = best(() -> {
            PriorityQueue<Object[]> pq = new PriorityQueue<>(Comparator.comparing((Object[] o) -> (ZonedDateTime) o[0]));
            for (int i = 0; i < J; i++) pq.add(new Object[]{CronLab.next(jobs[i], start), i});
            long count = 0;
            while (((ZonedDateTime) pq.peek()[0]).toInstant().isBefore(end)) {
                Object[] o = pq.poll(); count++; int i = (Integer) o[1];
                pq.add(new Object[]{CronLab.next(jobs[i], (ZonedDateTime) o[0]), i});
            }
            fires[0] = count; return count;
        });
        System.out.printf("scheduler: %,d jobs, one day from Mon 2026-12-07 00:00 IST: %,d fires in %.0f ms (%.0f ns per fire, a PriorityQueue poll + next() + add)%n", J, fires[0], ts, ts * 1e6 / fires[0]);
    }
}
```

Real output (JDK 21):

```text
parse 1,000,000 expressions: 1014.5 ms (1015 ns each)
*/5 * * * *      200,000 fires to 2027-11-26: jumps 12.8 ms (64 ns each) in UTC, 26.1 ms in New York; minute stepping 298 ns each (2,000 fires, same answers true)
0 9 * * MON-FRI  200,000 fires to 2792-08-12: jumps 24.8 ms (124 ns each) in UTC, 52.8 ms in New York; minute stepping 35936 ns each (2,000 fires, same answers true)
0 0 13 * FRI     200,000 fires to 5228-03-03: jumps 34.3 ms (171 ns each) in UTC, 66.7 ms in New York; minute stepping 37848 ns each (2,000 fires, same answers true)
0 0 29 2 *         2,000 fires to +10272-02-29: jumps 6.8 ms (3401 ns each) in UTC, 6.9 ms in New York; minute stepping 69851 ns each (20 fires, same answers true)
scheduler: 20,000 jobs, one day from Mon 2026-12-07 00:00 IST: 865,862 fires in 548 ms (633 ns per fire, a PriorityQueue poll + next() + add)
```

- **Parsing:** 986.2–1075.0 ms for 1,000,000 expressions (986–1,075 ns each), mostly regex compiles (section 8).
- **`next` by jumping, in UTC:**
  - `*/5 * * * *`: 62–67 ns each.
  - `0 9 * * MON-FRI`: 115–125 ns.
  - `0 0 13 * FRI`: 159–179 ns.
  - `0 0 29 2 *`: 3,231–3,693 ns, because it jumps month by month through 4 years.
- **In New York** the same chains took 23.8–26.1, 47.8–53.0, 60.2–66.7 and 6.9–8.5 ms, against 12.4–13.3, 23.1–24.9, 31.9–35.7 and 6.5–7.4 ms in UTC. The extra time is the zone rules lookup (`getValidOffsets`) on every candidate.
- **Minute stepping** (the brute force, which skips non-matching days) took 296–323, 33,405–37,588, 34,744–41,427 and 69,851–130,424 ns per answer. It agreed with jumping on every answer, but it is about 5 to several hundred times slower.
- **The scheduler:** 20,000 jobs of 8 shapes, one simulated day in Kolkata: 865,862 fires in 547–592 ms (632–683 ns per fire, for one heap `poll`, one `next` and one `add`).
- **The dates show the chains are long:** 200,000 weekday 09:00 fires reach the year 2792, and 2,000 leap-day fires reach the year 10272. `java.time` handles years up to ±999,999,999.

**The independent check in Python (`xcheck.py`):**

```python
# Independent check of CronLab in Python 3 (zoneinfo + the system tz database): its own parser and a minute-by-minute search.
import sys, subprocess, re
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo
MONTHS = 'JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC'.split(); DAYS = 'SUN MON TUE WED THU FRI SAT'.split()
MACROS = {'@yearly': '0 0 1 1 *', '@annually': '0 0 1 1 *', '@monthly': '0 0 1 * *', '@weekly': '0 0 * * 0', '@daily': '0 0 * * *', '@midnight': '0 0 * * *', '@hourly': '0 * * * *'}
class Bad(Exception): pass
def val(v, lo, hi, names, base):
    if names and v.upper() in names: return names.index(v.upper()) + base
    if not re.fullmatch(r'[0-9]{1,4}', v): raise Bad(v)
    x = int(v)
    if not lo <= x <= hi: raise Bad(v)
    return x
def field(s, lo, hi, names=None, base=0):
    out = set()
    for part in s.split(','):
        if not part: raise Bad('empty')
        rng, _, st = part.partition('/'); step = 1
        if '/' in part:
            if not re.fullmatch(r'[0-9]{1,4}', st) or int(st) == 0: raise Bad('step')
            step = int(st)
        if rng == '*': a, b = lo, hi
        elif '-' in rng[1:]:
            i = rng.index('-', 1); a, b = val(rng[:i], lo, hi, names, base), val(rng[i + 1:], lo, hi, names, base)
            if a > b: raise Bad('backwards')
        else:
            a = val(rng, lo, hi, names, base); b = hi if '/' in part else a
        out |= set(range(a, b + 1, step))
    return out
def parse(e):
    e = e.strip()
    if e.startswith('@'):
        if e.lower() not in MACROS: raise Bad('macro')
        e = MACROS[e.lower()]
    f = e.split()
    if len(f) != 5: raise Bad('fields')
    dow = field(f[4], 0, 7, DAYS, 0)
    if 7 in dow: dow = (dow - {7}) | {0}
    return dict(mi=field(f[0], 0, 59), h=field(f[1], 0, 23), dom=field(f[2], 1, 31), mon=field(f[3], 1, 12, MONTHS, 1), dow=dow, ds=f[2].startswith('*'), ws=f[4].startswith('*'))
def day_ok(c, d):
    a = d.day in c['dom']; b = (d.isoweekday() % 7) in c['dow']
    return (a and b) if (c['ds'] or c['ws']) else (a or b)
def fmt(dt):
    off = dt.utcoffset(); s = dt.strftime('%Y-%m-%dT%H:%M') + (':%02d' % dt.second if dt.second else '')
    if off == timedelta(0): return s + 'Z'
    m = int(off.total_seconds() // 60); sign = '+' if m >= 0 else '-'; m = abs(m)
    return s + '%s%02d:%02d' % (sign, m // 60, m % 60)
def nxt(c, zone, start):
    z = ZoneInfo(zone); after = datetime.fromisoformat(start); au = after.astimezone(timezone.utc)
    loc = after.astimezone(z).replace(tzinfo=None, second=0, microsecond=0) + timedelta(minutes=1)
    d = loc.date(); first = True
    for _ in range(366 * 29):
        if d.month in c['mon'] and day_ok(c, d):
            t0 = loc if first else datetime(d.year, d.month, d.day)
            for hh in sorted(c['h']):
                if hh < t0.hour and d == t0.date(): continue
                for mm in sorted(c['mi']):
                    if d == t0.date() and (hh, mm) < (t0.hour, t0.minute): continue
                    cand = datetime(d.year, d.month, d.day, hh, mm, tzinfo=z, fold=0)     # fold=0: the earlier offset; in a gap, the offset before it
                    if cand.astimezone(timezone.utc) > au: return fmt(cand.astimezone(timezone.utc).astimezone(z))
        first = False; d += timedelta(days=1)
        if d.year > loc.year + 28: break
    return 'never'
def answer(e, zone, start):
    try: c = parse(e)
    except Bad: return 'ERR'
    return nxt(c, zone, start)
d, n = sys.argv[1], int(sys.argv[2])
rows = subprocess.run(['java', '-cp', d, 'CronLab', 'dump', str(n)], capture_output=True, text=True, check=True).stdout.splitlines()
py = [answer(*r.split('|')[:3]) for r in rows]
hand = 36
print('hand cases: Python agrees with Java on', sum(p == r.split('|')[3] for p, r in zip(py[:hand], rows[:hand])), 'of', hand)
bad = [(r, p) for p, r in zip(py, rows) if p != r.split('|')[3]]
print('the real CronLab:', len(bad), 'of', len(rows), 'differ from Python (Python: ERR', py.count('ERR'), ', never', py.count('never'), ')')
for r, p in bad[:5]: print('  ', r, '| python', p)
for b in ['DOM_DOW_AND', 'STAR_STEP_NOT_STAR', 'DOW_7_NOT_SUNDAY', 'STEP_FROM_ZERO', 'RANGE_EXCLUSIVE', 'MONTH_NAMES_ZERO_BASED', 'NO_ROLLOVER_RESET', 'NO_STRICTLY_AFTER', 'GAP_SKIP', 'OVERLAP_LATER']:
    rb = subprocess.run(['java', '-cp', d, 'CronLab', 'dump', str(n), b], capture_output=True, text=True, check=True).stdout.splitlines()
    print(f'{b}: {sum(p != r.split("|")[3] for p, r in zip(py, rb))} of {len(rb)} differ from Python')
```

Output (`python3 xcheck.py <classes dir> 4000`):

```text
hand cases: Python agrees with Java on 36 of 36
the real CronLab: 0 of 4036 differ from Python (Python: ERR 164 , never 1 )
DOM_DOW_AND: 123 of 4036 differ from Python
STAR_STEP_NOT_STAR: 43 of 4036 differ from Python
DOW_7_NOT_SUNDAY: 316 of 4036 differ from Python
STEP_FROM_ZERO: 1657 of 4036 differ from Python
RANGE_EXCLUSIVE: 176 of 4036 differ from Python
MONTH_NAMES_ZERO_BASED: 131 of 4036 differ from Python
NO_ROLLOVER_RESET: 383 of 4036 differ from Python
NO_STRICTLY_AFTER: 410 of 4036 differ from Python
GAP_SKIP: 5 of 4036 differ from Python
OVERLAP_LATER: 60 of 4036 differ from Python
```

- **Python agrees on all 4,036 cases**, including all 164 errors and the one "never".
- **Every planted bug is caught here,** including the 8 that the in-Java brute force can't see because it shares the code: `STEP_FROM_ZERO` on 1,657 cases, `NO_STRICTLY_AFTER` 410, `NO_ROLLOVER_RESET` 383, `DOW_7_NOT_SUNDAY` 316, `RANGE_EXCLUSIVE` 176, `MONTH_NAMES_ZERO_BASED` 131, `DOM_DOW_AND` 123, `OVERLAP_LATER` 60, `STAR_STEP_NOT_STAR` 43 and `GAP_SKIP` 5. `GAP_SKIP` is rare because a random expression must name a minute inside the one skipped hour of the year.

---

## 11. Extensibility: likely follow-ups

**One-line summary:** each follow-up is one more field, one more token or one more policy.

1. **Seconds (Spring, Quartz):** a sixth mask, and the search starts one second later.
2. **Quartz's `L`, `W`, `#`:** `L` in day of month is "the last day" (compute `YearMonth.lengthOfMonth()`), `15W` is "the weekday nearest the 15th", `FRI#3` is "the third Friday". They don't fit a static mask, so `dayMatches` gets a small rule list per field.
3. **Wrap-around ranges (`FRI-MON`, `22-2`):** set bits from a to max and from min to b. The lab refuses them, because some crons do and some don't.
4. **Jitter and `H` (Jenkins):** `H` is a hash of the job name, so 1,000 hourly jobs don't all start at :00.
5. **Missed runs:** a scheduler that was down from 01:00 to 05:00 can fire once on recovery, fire every missed time, or skip (Kubernetes' `startingDeadlineSeconds`, Quartz's misfire instructions, as I know them). `next(lastRun)` repeated until now lists the missed times.
6. **A per-job time zone:** store the zone with the expression (`CRON_TZ=` in some crons, `timeZone` in Kubernetes CronJob).
7. **Human-readable output:** "every 15 minutes from 09:00 to 17:45 on weekdays", generated from the masks.

---

## 12. Common mistakes

1. **Treating `0 0 13 * FRI` as "Friday the 13th".** It fires on every 13th and every Friday.
2. **Thinking `*/2` in a day field is restricted.** It starts with `*`, so the AND rule applies (`STAR_STEP_NOT_STAR`).
3. **Rejecting `7` for Sunday** (`DOW_7_NOT_SUNDAY`), or numbering months from 0 (`MONTH_NAMES_ZERO_BASED`).
4. **Stepping from 0 instead of from the range start** (`STEP_FROM_ZERO`: `3-20/5` became 5, 10, 15, 20). Caught on 1,657 of 4,036 Python cases.
5. **Off-by-one ranges** (`RANGE_EXCLUSIVE`: `10-12` lost 12).
6. **Jumping a month with `plusMonths` and keeping the time** (`NO_ROLLOVER_RESET`).
7. **Returning the argument itself** (`NO_STRICTLY_AFTER`): the scheduler fires the job again immediately.
8. **Doing arithmetic on `Instant`s for wall-time schedules:** `09:00 + 24 h` is 10:00 the day after DST ends.
9. **No DST policy:** jobs vanish on the spring-forward day (`GAP_SKIP`) or run an hour late in the repeated hour (`OVERLAP_LATER`).
10. **Stepping minute by minute in production:** fine for tests, 5 to several hundred times slower here, and a sparse expression like `0 0 29 2 *` makes it scan years.
11. **Looping forever on `0 0 30 2 *`:** cap the search and return "never".

---

## 13. Every-corner checklist

- [ ] Exactly 5 fields; macros; names case-insensitive; numbers checked against each field's range.
- [ ] `a-b` inclusive; `a > b` refused; `/0` refused; empty list items refused.
- [ ] `a/n` means a-max every n; `a-b/n` starts at a.
- [ ] Day of week 0–7, with 7 folded into 0.
- [ ] Vixie day rule, with "starts with `*`" deciding.
- [ ] `next` strictly after; the start truncated to the minute plus one minute; a start with seconds handled.
- [ ] Month jump goes to the 1st at 00:00; day jump to 00:00; hour jump to :00.
- [ ] 29 February across 2100; the 31st in short months; "never" after 28 years.
- [ ] Gap: shifted later; overlap: once, earlier offset; both written down.
- [ ] Tested against an independent implementation, with planted bugs that the tests must catch.

---

## 14. Interview questions with answers

**Q1. How do you represent a parsed cron field?** As a bit mask: a `long` with bit v set when v is allowed. Membership is `(mask >>> v & 1) != 0`, and the next allowed value ≥ x is `numberOfTrailingZeros(mask & (-1L << x))`, or "none" when the AND is 0.

**Q2. How do you compute the next fire time efficiently?** Start one minute after the given time. Fix the largest wrong unit first: jump to the next allowed month, then day, then hour, then minute, resetting the smaller units each time. It takes a few jumps, about 115–125 ns for a weekday job here, against 33,405–37,588 ns for minute stepping.

**Q3. What does `0 0 13 * FRI` mean?** Midnight on every 13th **and** every Friday, because when both day fields are restricted Vixie cron ORs them. If either starts with `*`, they are ANDed, which in practice means the other field alone.

**Q4. Why must `next` be strictly after?** A scheduler computes `next(lastFire)`. If that can return `lastFire`, the job fires in a loop.

**Q5. What happens to a 02:30 job on the day clocks spring forward?** 02:30 doesn't exist. Pick a policy: here it runs at 03:30 (shifted by the gap, like `ZonedDateTime.of`). Skipping it silently is the bug users report.

**Q6. And a 01:30 job when clocks fall back?** 01:30 happens twice. Here it runs once, at the first (earlier-offset) occurrence. An "every 30 minutes" job then skips the repeated hour; schedule interval jobs in UTC if that matters.

**Q7. How do you know an expression never fires?** Cap the search. The weekday pattern of dates repeats every 28 years (within a century rule), so if nothing fires in 28 years, nothing ever will. `0 0 30 2 *` returns never.

**Q8. How would you test it?** Hand cases with dates checked on a calendar, a brute-force search for the jumping logic, and an independent implementation (here in Python with `zoneinfo`) for the parser and the rules, with planted bugs to prove each test can fail. 4,036 cases agreed, and all 10 planted bugs were caught.

**Q9. How does a scheduler use this?** A priority queue of (next fire instant, job). Pop the earliest, wait until its time, run the job, push `next(job, thatTime)`. Here 20,000 jobs gave 865,862 fires a day at 632–683 ns each.

**Q10. How is Quartz's syntax different?** Quartz has seconds first and an optional year; it needs `?` in one day field; it adds `L`, `W` and `#`; and its day of week is 1–7 with 1 = Sunday (as I know it). Converting between the two is a common source of bugs.

**Q11. Why store the zone with the job?** "09:00" means a different instant in Kolkata and New York, and DST changes the offset during the year. Store the zone name (`Asia/Kolkata`), not an offset (`+05:30`).

---

## 15. Scenario-based questions

1. **"The nightly 02:30 backup didn't run on 8 March."** The job used a skip-the-gap policy. Change to run after the gap, or move the job out of 02:00–03:00, or schedule it in UTC.
2. **"A job ran twice on 1 November."** The scheduler fired both occurrences of 01:30. Pick one occurrence (the earlier offset), or schedule in UTC.
3. **"`0 0 1-7 * MON` fires every day in the first week, not on the first Monday."** That's the Vixie OR rule. Use `0 0 * * MON` and check `day <= 7` in the job, or use Quartz's `MON#1`.
4. **"10,000 jobs all start at :00 and overload the database."** Add jitter (Jenkins-style `H`) or spread minutes by a hash of the job id.
5. **"The scheduler was down for 3 hours. What runs when it comes back?"** It depends on the misfire policy. List the missed times with repeated `next`, then run once, run all, or skip, per job.
6. **"A user enters `*/0 * * * *` in the UI."** Reject it at save time with "step 0 in the minute field", and show the next 5 fire times so people can see what they wrote.

---

## 16. Quick revision

**One-line summary:** the whole day in a few lines.

- 5 fields: minute 0–59, hour 0–23, day of month 1–31, month 1–12 or `JAN`–`DEC`, day of week 0–7 or `SUN`–`SAT` (0 and 7 are Sunday).
- Items: `*`, `v`, `a-b`, `*/n`, `a-b/n`, `a/n`; lists with `,`; macros.
- One `long` mask per field; the next allowed value is `numberOfTrailingZeros(mask & (-1L << x))`.
- Day rule: both restricted → OR; either starting with `*` → AND.
- `next`: start one minute later; fix month, then day, then hour, then minute; resolve the zone; strictly after; never after 28 years.
- DST: gap → shift later; overlap → once, earlier offset; interval jobs in UTC.
- Measured: about 115–125 ns per `next` by jumping, 33,405–37,588 ns by stepping; Python agrees on 4,036/4,036; 10/10 planted bugs caught.
