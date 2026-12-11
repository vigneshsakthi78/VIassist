# Backend Day 37: Dates, times, time zones and scheduling in depth (Instant vs LocalDateTime vs OffsetDateTime vs ZonedDateTime, offsets like +05:45 and +13:45, the tz database, daylight saving gaps and overlaps in New York and London in 2026, 23- and 25-hour days, Period vs Duration, month-end and leap-day arithmetic, the YYYY week-year bug that prints 1 Jan 2027 as 2026-01-01, pattern letters that bite, a shared SimpleDateFormat giving wrong dates in more than half of 40,000 parses, scheduling "09:00 local" across zones, "every 24 hours" drift, testing with an injected Clock, storing time in databases and APIs)

**Goal:**
- Handle time correctly in a backend: store moments, show local times, schedule jobs and reminders for users in many zones, and compute "one month later" or "expires in 15 minutes" without the classic bugs.
- Know which `java.time` type to use when, what daylight saving time (DST) does to local times, why `Period` and `Duration` differ, why `YYYY` and `SimpleDateFormat` cause production incidents, and how to test time-based code.
- Ready for: "How do you store timestamps?", "A job ran twice / didn't run on the DST weekend", "Why did the report show the wrong year in the last week of December?", "How do you test expiry logic?", "How would you send a reminder at 9 AM in each user's time zone?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries, with the JDK's own time-zone database (version **2026f**, printed by the first program). DST dates for 2026 come from that database; governments change rules, so other years or database versions can differ.
- Four programs printed the same output on 3 repeated runs (same md5). `SdfRace` uses real threads; its counts **change every run**. No timings are reported.
- Database column types, JDBC and Jackson behaviour in sections 8 and 9 are **as I know them, not run here** (no database was used).
- Builds on backend [Day 32](day-32-api-design-in-depth.md) (API formats), [Day 34](day-34-java-memory-model-concurrency.md) (thread safety) and [Day 35](day-35-serialization-formats-compression.md) (encodings), and system design [Day 19](../system-design/day-19-distributed-job-scheduler.md) (job schedulers) and [Day 32](../system-design/day-32-unique-id-generator.md) (clocks going backwards).

---

## 1. Simple explanation
> **In one line:** a moment in time is one point for the whole world; what a clock on the wall shows for it depends on where the wall is and on that country's rules.
>
> **Picture:** one photo of the sky, taken at the same instant by friends in Delhi, London and New York: same instant, three different times written on the back.

- **Store and compare moments as instants (UTC).** Convert to local time only to show it to a person, or to apply a rule a person thinks in ("9 AM my time", "the 1st of every month").
- **Local times are not unique:** in places with DST, some local times never happen and some happen twice each year.
- **Calendar math is not plain arithmetic:** months have different lengths, some days have 23 or 25 hours, and "one month after 31 January" needs a rule.

## 2. Key definitions
> **In one line:** the vocabulary of time.
>
> **Picture:** the labels on a wall of clocks in a hotel lobby.

| Term | Meaning |
|---|---|
| Instant | a point on the timeline, counted from 1970-01-01T00:00Z (the epoch); no zone |
| UTC | the world's reference time; `Z` in ISO strings |
| Offset | the difference from UTC at a moment, like `+05:30` or `-04:00` |
| Time zone (`ZoneId`) | a region's **rules** for offsets over history and future, like `America/New_York` |
| tz database (IANA) | the shared list of every zone's rules, updated several times a year; the JDK ships a copy |
| DST | daylight saving time: clocks move forward in spring (a **gap**) and back in autumn (an **overlap**) |
| `LocalDate` / `LocalTime` / `LocalDateTime` | a wall-calendar date / clock time / both, **without** a zone; not a moment |
| `OffsetDateTime` | a local date-time plus a fixed offset: a moment, but no rules |
| `ZonedDateTime` | a local date-time plus a zone: a moment, with the zone's rules for arithmetic |
| `Duration` | an exact amount of time (seconds and nanoseconds) |
| `Period` | calendar amounts (years, months, days) applied to the wall calendar |
| ISO week / week-based year | weeks starting Monday; week 1 contains the year's first Thursday, so a few days near New Year belong to the other year |
| `Clock` | where `now()` comes from; inject it to make time testable |

## 3. The types: one moment, many faces
> **In one line:** `Instant` is the moment; zones and offsets only change how it's written.
>
> **Picture:** the same photo with different captions.

```java
import java.time.*; import java.time.format.*; import java.time.zone.*;

// One moment, many types: Instant, LocalDateTime, OffsetDateTime, ZonedDateTime; offsets that aren't whole hours; parsing.
public class TimeTypes {
    public static void main(String[] a) {
        Instant t = Instant.parse("2026-12-06T04:30:00Z");
        System.out.println("tz database in this JDK: " + ZoneRulesProvider.getVersions("Europe/London").lastKey());
        System.out.println("Instant                 : " + t + "  = " + t.getEpochSecond() + " s since 1970-01-01T00:00Z");
        for (String z : new String[]{"UTC", "Asia/Kolkata", "Asia/Kathmandu", "America/New_York", "Europe/London", "Australia/Sydney", "Pacific/Chatham"}) {
            ZonedDateTime zt = t.atZone(ZoneId.of(z));
            System.out.printf("  in %-17s: %s  (offset %s, local date %s)%n", z, zt.toLocalDateTime(), zt.getOffset(), zt.toLocalDate());
        }
        LocalDateTime local = LocalDateTime.of(2026, 12, 6, 10, 0);
        System.out.println("LocalDateTime 2026-12-06T10:00 has no zone; it is a different instant in each place:");
        for (String z : new String[]{"Asia/Kolkata", "America/New_York"}) System.out.println("  as " + z + " -> " + local.atZone(ZoneId.of(z)).toInstant());
        OffsetDateTime o = OffsetDateTime.parse("2026-12-06T10:00+05:30");
        System.out.println("OffsetDateTime parsed   : " + o + " -> " + o.toInstant() + " (an offset, but no rules for future changes)");
        ZonedDateTime june = ZonedDateTime.of(LocalDateTime.of(2026, 6, 6, 10, 0), ZoneId.of("Europe/London")), dec = june.withMonth(12);
        System.out.println("ZonedDateTime London    : " + june + " vs " + dec + " (the zone's rules pick the offset)");
        System.out.println("equal instants?           " + o.toInstant().equals(t) + " (10:00 in Kolkata is 04:30Z)");
        System.out.println("isEqual vs equals       : " + o.isEqual(t.atOffset(ZoneOffset.UTC)) + " / " + o.equals(t.atOffset(ZoneOffset.UTC)) + " (equals also compares the offset)");
        try { LocalDateTime.parse("2026-12-06T10:00Z"); } catch (DateTimeParseException e) { System.out.println("LocalDateTime.parse(\"...Z\") fails: " + e.getMessage()); }
        System.out.println("Instant.ofEpochMilli(1765000000000L) = " + Instant.ofEpochMilli(1765000000000L) + "; seconds mistaken for millis: " + Instant.ofEpochMilli(1765000000L));
    }
}
```

Real output (JDK 21):

```text
tz database in this JDK: 2026f
Instant                 : 2026-12-06T04:30:00Z  = 1796531400 s since 1970-01-01T00:00Z
  in UTC              : 2026-12-06T04:30  (offset Z, local date 2026-12-06)
  in Asia/Kolkata     : 2026-12-06T10:00  (offset +05:30, local date 2026-12-06)
  in Asia/Kathmandu   : 2026-12-06T10:15  (offset +05:45, local date 2026-12-06)
  in America/New_York : 2026-12-05T23:30  (offset -05:00, local date 2026-12-05)
  in Europe/London    : 2026-12-06T04:30  (offset Z, local date 2026-12-06)
  in Australia/Sydney : 2026-12-06T15:30  (offset +11:00, local date 2026-12-06)
  in Pacific/Chatham  : 2026-12-06T18:15  (offset +13:45, local date 2026-12-06)
LocalDateTime 2026-12-06T10:00 has no zone; it is a different instant in each place:
  as Asia/Kolkata -> 2026-12-06T04:30:00Z
  as America/New_York -> 2026-12-06T15:00:00Z
OffsetDateTime parsed   : 2026-12-06T10:00+05:30 -> 2026-12-06T04:30:00Z (an offset, but no rules for future changes)
ZonedDateTime London    : 2026-06-06T10:00+01:00[Europe/London] vs 2026-12-06T10:00Z[Europe/London] (the zone's rules pick the offset)
equal instants?           true (10:00 in Kolkata is 04:30Z)
isEqual vs equals       : true / false (equals also compares the offset)
LocalDateTime.parse("...Z") fails: Text '2026-12-06T10:00Z' could not be parsed, unparsed text found at index 16
Instant.ofEpochMilli(1765000000000L) = 2025-12-06T05:46:40Z; seconds mistaken for millis: 1970-01-21T10:16:40Z
```

- **One instant, seven captions:** 04:30Z is 10:00 in Kolkata, 10:15 in Kathmandu (+05:45), 15:30 in Sydney, 18:15 on the Chatham Islands (+13:45 in their summer), and still **5 December** in New York. Never assume offsets are whole hours or that "today" is the same everywhere.
- **`LocalDateTime` is not a moment:** 10:00 on 6 December is 04:30Z in Kolkata and 15:00Z in New York. Storing a `LocalDateTime` for "when it happened" loses information.
- **`ZonedDateTime` applies rules:** 10:00 in London is +01:00 in June and Z in December; an `OffsetDateTime` can't know that.
- **`equals` vs `isEqual`:** two values for the same instant with different offsets are `isEqual` but not `equals`. Compare instants.
- **Seconds vs milliseconds:** 1,765,000,000,000 ms is December 2025; reading 1,765,000,000 **seconds** as milliseconds lands in January 1970, a common bug at API boundaries (JavaScript uses ms, many APIs use s).

## 4. Daylight saving time: the missing hour and the repeated hour
> **In one line:** on the spring day some local times don't exist, on the autumn day some happen twice, and those days are 23 and 25 hours long.
>
> **Picture:** a clock whose hand jumps from 1:59 to 3:00 in March, and runs 1:00 to 1:59 twice in November.

```java
import java.time.*; import java.time.temporal.*;

// Daylight saving time in New York and London in 2026: the missing hour, the repeated hour, and days that aren't 24 hours.
public class DstTraps {
    public static void main(String[] a) {
        ZoneId ny = ZoneId.of("America/New_York"), ldn = ZoneId.of("Europe/London");
        System.out.println("gap: 2026-03-08 02:30 doesn't exist in New York -> ZonedDateTime.of gives " + ZonedDateTime.of(LocalDateTime.of(2026, 3, 8, 2, 30), ny));
        ZonedDateTime ov = ZonedDateTime.of(LocalDateTime.of(2026, 11, 1, 1, 30), ny);
        System.out.println("overlap: 2026-11-01 01:30 happens twice -> default " + ov + ", later " + ov.withLaterOffsetAtOverlap() + "; " + Duration.between(ov, ov.withLaterOffsetAtOverlap()).toMinutes() + " minutes apart");
        System.out.println("valid offsets at 01:30 on 1 Nov: " + ny.getRules().getValidOffsets(LocalDateTime.of(2026, 11, 1, 1, 30)) + "; at 02:30 on 8 Mar: " + ny.getRules().getValidOffsets(LocalDateTime.of(2026, 3, 8, 2, 30)));
        ZonedDateTime sat = ZonedDateTime.of(LocalDateTime.of(2026, 3, 7, 12, 0), ny);
        System.out.println("Sat 7 Mar 12:00 NY + Period 1 day  = " + sat.plus(Period.ofDays(1)) + "  (same wall clock)");
        System.out.println("Sat 7 Mar 12:00 NY + Duration 24 h = " + sat.plus(Duration.ofHours(24)) + "  (exact elapsed time)");
        for (Object[] d : new Object[][]{{ny, LocalDate.of(2026, 3, 8)}, {ny, LocalDate.of(2026, 11, 1)}, {ldn, LocalDate.of(2026, 3, 29)}, {ldn, LocalDate.of(2026, 10, 25)}, {ldn, LocalDate.of(2026, 12, 6)}}) {
            ZoneId z = (ZoneId) d[0]; LocalDate day = (LocalDate) d[1];
            System.out.printf("length of %s in %-16s: %d hours%n", day, z, Duration.between(day.atStartOfDay(z), day.plusDays(1).atStartOfDay(z)).toHours());
        }
        System.out.println("a job at 02:30 local every day in New York (ZonedDateTime.of each day):");
        for (LocalDate d = LocalDate.of(2026, 3, 7); d.isBefore(LocalDate.of(2026, 3, 10)); d = d.plusDays(1)) System.out.println("  " + d + " -> " + ZonedDateTime.of(d.atTime(2, 30), ny).toInstant() + "  local " + ZonedDateTime.of(d.atTime(2, 30), ny).toLocalTime());
        System.out.println("a job at 01:30 local, 1 Nov: runs at " + ov.toInstant() + " only (the earlier offset); the second 01:30 at " + ov.withLaterOffsetAtOverlap().toInstant() + " is skipped unless you ask for it");
        System.out.println("a job at 07:00 UTC every day, seen in New York: 7 Mar " + Instant.parse("2026-03-07T07:00:00Z").atZone(ny).toLocalTime() + ", 9 Mar " + Instant.parse("2026-03-09T07:00:00Z").atZone(ny).toLocalTime() + " (the local time moves)");
        System.out.println("hours between 7 Mar 00:00 and 9 Mar 00:00 New York: ChronoUnit.HOURS " + ChronoUnit.HOURS.between(ZonedDateTime.of(LocalDateTime.of(2026, 3, 7, 0, 0), ny), ZonedDateTime.of(LocalDateTime.of(2026, 3, 9, 0, 0), ny))
            + ", ChronoUnit.DAYS " + ChronoUnit.DAYS.between(ZonedDateTime.of(LocalDateTime.of(2026, 3, 7, 0, 0), ny), ZonedDateTime.of(LocalDateTime.of(2026, 3, 9, 0, 0), ny)));
    }
}
```

Real output (JDK 21):

```text
gap: 2026-03-08 02:30 doesn't exist in New York -> ZonedDateTime.of gives 2026-03-08T03:30-04:00[America/New_York]
overlap: 2026-11-01 01:30 happens twice -> default 2026-11-01T01:30-04:00[America/New_York], later 2026-11-01T01:30-05:00[America/New_York]; 60 minutes apart
valid offsets at 01:30 on 1 Nov: [-04:00, -05:00]; at 02:30 on 8 Mar: []
Sat 7 Mar 12:00 NY + Period 1 day  = 2026-03-08T12:00-04:00[America/New_York]  (same wall clock)
Sat 7 Mar 12:00 NY + Duration 24 h = 2026-03-08T13:00-04:00[America/New_York]  (exact elapsed time)
length of 2026-03-08 in America/New_York: 23 hours
length of 2026-11-01 in America/New_York: 25 hours
length of 2026-03-29 in Europe/London   : 23 hours
length of 2026-10-25 in Europe/London   : 25 hours
length of 2026-12-06 in Europe/London   : 24 hours
a job at 02:30 local every day in New York (ZonedDateTime.of each day):
  2026-03-07 -> 2026-03-07T07:30:00Z  local 02:30
  2026-03-08 -> 2026-03-08T07:30:00Z  local 03:30
  2026-03-09 -> 2026-03-09T06:30:00Z  local 02:30
a job at 01:30 local, 1 Nov: runs at 2026-11-01T05:30:00Z only (the earlier offset); the second 01:30 at 2026-11-01T06:30:00Z is skipped unless you ask for it
a job at 07:00 UTC every day, seen in New York: 7 Mar 02:00, 9 Mar 03:00 (the local time moves)
hours between 7 Mar 00:00 and 9 Mar 00:00 New York: ChronoUnit.HOURS 47, ChronoUnit.DAYS 2
```

- **Gap (8 March 2026, New York):** 02:30 doesn't exist; `ZonedDateTime.of` moves it **forward by the gap length** to 03:30. `getValidOffsets` returned an empty list there.
- **Overlap (1 November 2026, New York):** 01:30 happens twice; Java picks the **earlier** offset (−04:00) by default, and `withLaterOffsetAtOverlap()` gives the second one, 60 minutes later.
- **Period vs Duration:** Saturday 12:00 + 1 day (`Period`) is Sunday 12:00; + 24 hours (`Duration`) is Sunday **13:00**, because that Sunday had only 23 hours. Use `Period` for "same time tomorrow", `Duration` for "24 hours from now".
- **Day lengths:** 23 hours on 8 March and 25 on 1 November in New York; 23 and 25 on 29 March and 25 October in London; 24 on ordinary days. 7–9 March was 47 hours but 2 days.
- **Scheduling consequences:** a job "at 02:30 local" ran at 03:30 local on 8 March (not skipped, by Java's rule; other schedulers skip it, as I know some do); a job at 01:30 on 1 November runs once unless you choose the later offset too. A job fixed in UTC (07:00Z) moved from 02:00 to 03:00 local.
- **Places without DST** (India, as the program's Kolkata column shows in section 7) never see this, but your users elsewhere do, and rules change: countries add, drop or move DST with little notice.

## 5. Calendar arithmetic and formatting traps
> **In one line:** months are uneven, leap days exist, and one wrong letter in a date pattern prints the wrong year.
>
> **Picture:** a desk calendar where some pages are thinner and the week numbers don't always match the year on the cover.

```java
import java.time.*; import java.time.format.*; import java.time.temporal.*; import java.util.*;

// Calendar arithmetic that surprises people: month ends, leap days, partial months, and formatter letters (YYYY, hh, DD, mm).
public class CalendarMath {
    public static void main(String[] a) {
        LocalDate j31 = LocalDate.of(2026, 1, 31);
        System.out.println("2026-01-31 plusMonths(1)              = " + j31.plusMonths(1) + "  (clamped to the month's last day)");
        System.out.println("2026-01-31 plusMonths(1).plusMonths(1) = " + j31.plusMonths(1).plusMonths(1) + " vs plusMonths(2) = " + j31.plusMonths(2));
        System.out.println("2026-03-31 minusMonths(1)             = " + LocalDate.of(2026, 3, 31).minusMonths(1));
        System.out.println("2028-02-29 plusYears(1)               = " + LocalDate.of(2028, 2, 29).plusYears(1) + "; plusYears(4) = " + LocalDate.of(2028, 2, 29).plusYears(4));
        System.out.println("MONTHS.between(2026-01-31, 2026-02-28) = " + ChronoUnit.MONTHS.between(j31, LocalDate.of(2026, 2, 28)) + "  (not a whole month yet)");
        System.out.println("Period.between(2026-01-31, 2026-03-01) = " + Period.between(j31, LocalDate.of(2026, 3, 1)) + "; DAYS.between = " + ChronoUnit.DAYS.between(j31, LocalDate.of(2026, 3, 1)));
        System.out.println("leap years 1900, 2000, 2024, 2026, 2100 -> " + Year.isLeap(1900) + ", " + Year.isLeap(2000) + ", " + Year.isLeap(2024) + ", " + Year.isLeap(2026) + ", " + Year.isLeap(2100));
        System.out.println("days in 2026: " + Year.of(2026).length() + "; ISO weeks in 2026: " + LocalDate.of(2026, 12, 28).range(IsoFields.WEEK_OF_WEEK_BASED_YEAR).getMaximum());
        DateTimeFormatter good = DateTimeFormatter.ofPattern("yyyy-MM-dd"), us = DateTimeFormatter.ofPattern("YYYY-MM-dd", Locale.US), uk = DateTimeFormatter.ofPattern("YYYY-MM-dd", Locale.UK);
        System.out.println("date        yyyy-MM-dd   YYYY (Locale.US)   YYYY (Locale.UK)   ISO week");
        for (LocalDate d = LocalDate.of(2026, 12, 26); d.isBefore(LocalDate.of(2027, 1, 5)); d = d.plusDays(1))
            System.out.printf("%s %-3s  %s   %s         %s         %d-W%02d%n", d, d.getDayOfWeek().toString().substring(0, 3), d.format(good), d.format(us), d.format(uk), d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
        LocalDateTime t = LocalDateTime.of(2026, 2, 5, 14, 7);
        System.out.println("pattern letters on 2026-02-05 14:07: HH:mm=" + t.format(DateTimeFormatter.ofPattern("HH:mm")) + ", hh:mm=" + t.format(DateTimeFormatter.ofPattern("hh:mm")) + ", hh:mm a=" + t.format(DateTimeFormatter.ofPattern("hh:mm a", Locale.US))
            + ", yyyy-mm-dd=" + t.format(DateTimeFormatter.ofPattern("yyyy-mm-dd")) + ", DD=" + t.format(DateTimeFormatter.ofPattern("DD")) + " (day of year), dd=" + t.format(DateTimeFormatter.ofPattern("dd")));
        try { LocalDate.parse("2026-02-30"); } catch (DateTimeParseException e) { System.out.println("LocalDate.parse(\"2026-02-30\") -> " + e.getMessage()); }
        System.out.println("ofPattern(\"uuuu-MM-dd\") STRICT parses 2026-02-28: " + LocalDate.parse("2026-02-28", DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)));
        try { LocalDate.parse("2026-02-28", DateTimeFormatter.ofPattern("yyyy-MM-dd").withResolverStyle(ResolverStyle.STRICT)); } catch (DateTimeParseException e) { System.out.println("ofPattern(\"yyyy-MM-dd\") STRICT fails on 2026-02-28 (yyyy is year-of-era, needs an era): " + e.getMessage()); }
    }
}
```

Real output (JDK 21):

```text
2026-01-31 plusMonths(1)              = 2026-02-28  (clamped to the month's last day)
2026-01-31 plusMonths(1).plusMonths(1) = 2026-03-28 vs plusMonths(2) = 2026-03-31
2026-03-31 minusMonths(1)             = 2026-02-28
2028-02-29 plusYears(1)               = 2029-02-28; plusYears(4) = 2032-02-29
MONTHS.between(2026-01-31, 2026-02-28) = 0  (not a whole month yet)
Period.between(2026-01-31, 2026-03-01) = P1M1D; DAYS.between = 29
leap years 1900, 2000, 2024, 2026, 2100 -> false, true, true, false, false
days in 2026: 365; ISO weeks in 2026: 53
date        yyyy-MM-dd   YYYY (Locale.US)   YYYY (Locale.UK)   ISO week
2026-12-26 SAT  2026-12-26   2026-12-26         2026-12-26         2026-W52
2026-12-27 SUN  2026-12-27   2027-12-27         2026-12-27         2026-W52
2026-12-28 MON  2026-12-28   2027-12-28         2026-12-28         2026-W53
2026-12-29 TUE  2026-12-29   2027-12-29         2026-12-29         2026-W53
2026-12-30 WED  2026-12-30   2027-12-30         2026-12-30         2026-W53
2026-12-31 THU  2026-12-31   2027-12-31         2026-12-31         2026-W53
2027-01-01 FRI  2027-01-01   2027-01-01         2026-01-01         2026-W53
2027-01-02 SAT  2027-01-02   2027-01-02         2026-01-02         2026-W53
2027-01-03 SUN  2027-01-03   2027-01-03         2026-01-03         2026-W53
2027-01-04 MON  2027-01-04   2027-01-04         2027-01-04         2027-W01
pattern letters on 2026-02-05 14:07: HH:mm=14:07, hh:mm=02:07, hh:mm a=02:07 PM, yyyy-mm-dd=2026-07-05, DD=36 (day of year), dd=05
LocalDate.parse("2026-02-30") -> Text '2026-02-30' could not be parsed: Invalid date 'FEBRUARY 30'
ofPattern("uuuu-MM-dd") STRICT parses 2026-02-28: 2026-02-28
ofPattern("yyyy-MM-dd") STRICT fails on 2026-02-28 (yyyy is year-of-era, needs an era): Text '2026-02-28' could not be parsed: Unable to obtain LocalDate from TemporalAccessor: {MonthOfYear=2, YearOfEra=2026, DayOfMonth=28},ISO of type java.time.format.Parsed
```

- **Month ends clamp:** 31 January + 1 month = 28 February 2026; doing it twice gives 28 March, but + 2 months gives 31 March. For "the last day of every month", store the rule (`TemporalAdjusters.lastDayOfMonth()`), not a date you keep adding to.
- **Leap days:** 29 February 2028 + 1 year = 28 February 2029; + 4 years = 29 February 2032. 1900 and 2100 aren't leap years; 2000 was.
- **Partial months:** `MONTHS.between(31 Jan, 28 Feb)` is **0**; `Period.between(31 Jan, 1 Mar)` is 1 month 1 day, and that's 29 days. Decide what "a month" means for billing and write it down.
- **`YYYY` is the week-based year:** with `Locale.US` it printed **2027**-12-27 to 2027-12-31 for the last days of December 2026, and with `Locale.UK` it printed **2026-01-01** for 1 January 2027. Both are a full year wrong, only for a few days a year, so the bug passes every test written in June. Use `yyyy` (or `uuuu`).
- **Other letters:** `hh` is the 12-hour clock (02:07 for 14:07, without `a` you can't tell AM from PM), `mm` is minutes (so `yyyy-mm-dd` printed 2026-**07**-05 for 5 February at 14:07), `DD` is the day of the year (36), `dd` is the day of the month.
- **Strict parsing:** `LocalDate.parse("2026-02-30")` fails, good. With `ResolverStyle.STRICT`, `yyyy` (year of era) fails without an era, so use `uuuu` with STRICT.

## 6. Thread safety: the legacy API
> **In one line:** `SimpleDateFormat` keeps parsing state in fields, so a shared instance gives wrong dates under load; `java.time` formatters are immutable.
>
> **Picture:** eight clerks sharing one notepad to copy dates, each scribbling over the others' numbers.

```java
import java.text.*; import java.time.*; import java.time.format.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// One SimpleDateFormat shared by 8 threads vs one DateTimeFormatter: each thread parses its own date 5,000 times
// and checks the result. SimpleDateFormat keeps parse state in fields, so threads overwrite each other. Counts vary by run.
public class SdfRace {
    static int[] run(boolean legacy) throws Exception {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd"); sdf.setTimeZone(TimeZone.getTimeZone("UTC")); DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        AtomicInteger wrong = new AtomicInteger(), thrown = new AtomicInteger(); CountDownLatch go = new CountDownLatch(1); ExecutorService ex = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) { String s = String.format("20%02d-%02d-%02d", 10 + t, 1 + t, 10 + t); LocalDate want = LocalDate.parse(s);
            ex.submit(() -> { go.await(); for (int i = 0; i < 5_000; i++) {
                try { LocalDate got = legacy ? sdf.parse(s).toInstant().atZone(ZoneOffset.UTC).toLocalDate() : LocalDate.parse(s, dtf); if (!got.equals(want)) wrong.incrementAndGet(); }
                catch (Exception e) { thrown.incrementAndGet(); } } return null; }); }
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES); return new int[]{wrong.get(), thrown.get()};
    }
    public static void main(String[] a) throws Exception {
        for (boolean legacy : new boolean[]{true, false}) {
            StringJoiner j = new StringJoiner(", "); int bad = 0;
            for (int r = 0; r < 5; r++) { int[] x = run(legacy); j.add(x[0] + " wrong + " + x[1] + " exceptions"); if (x[0] + x[1] > 0) bad++; }
            System.out.printf("%-26s of 40,000 parses per run: %s  (bad in %d of 5 runs)%n", legacy ? "shared SimpleDateFormat" : "shared DateTimeFormatter", j, bad);
        }
    }
}
```

Real output (JDK 21):

```text
shared SimpleDateFormat    of 40,000 parses per run: 27654 wrong + 2220 exceptions, 25778 wrong + 2566 exceptions, 25863 wrong + 5438 exceptions, 30374 wrong + 1143 exceptions, 26806 wrong + 1375 exceptions  (bad in 5 of 5 runs)
shared DateTimeFormatter   of 40,000 parses per run: 0 wrong + 0 exceptions, 0 wrong + 0 exceptions, 0 wrong + 0 exceptions, 0 wrong + 0 exceptions, 0 wrong + 0 exceptions  (bad in 0 of 5 runs)
```

- **The shared `SimpleDateFormat` returned wrong dates in more than half of the parses in every run, plus exceptions**; how many changes every run. The worst part is that most errors are **silent**: a valid but wrong date, not an exception.
- **`DateTimeFormatter` was correct every time:** it's immutable and safe to share as a `static final`.
- **If you must use the legacy API** (old libraries): a new instance per call or a `ThreadLocal<SimpleDateFormat>`, and convert to `java.time` at the boundary (`date.toInstant()`, `Date.from(instant)`).
- `java.util.Date` is a mutable instant with a misleading `toString` (it prints in the JVM's default zone); `Calendar` is mutable and months start at 0. Avoid both in new code.

## 7. Scheduling across zones, and testing with a Clock
> **In one line:** schedule people's events by local time and zone, schedule machine work by UTC, and inject a `Clock` so tests can jump through time.
>
> **Picture:** an alarm clock per user set to their own 9 AM, and a test lab where you can turn the hands by hand.

```java
import java.time.*; import java.time.temporal.*; import java.util.*;

// Scheduling: "09:00 local every day" for users in four zones across the March 2026 changes; "every 24 hours" drift;
// and testing time-based code with an injected Clock instead of the system clock.
public class Scheduler {
    static Instant nextAt(LocalTime at, ZoneId z, Instant after) {             // the next instant at which the wall clock in z shows `at`
        LocalDate d = after.atZone(z).toLocalDate().minusDays(1);
        while (true) { Instant c = ZonedDateTime.of(d, at, z).toInstant(); if (c.isAfter(after)) return c; d = d.plusDays(1); }
    }
    record Token(Instant expires) { boolean valid(Clock c) { return Instant.now(c).isBefore(expires); } }
    public static void main(String[] a) {
        String[] zs = {"America/New_York", "Europe/London", "Asia/Kolkata", "Australia/Sydney"};
        System.out.println("09:00 local reminders, shown in UTC:");
        System.out.println("  date        New York   London     Kolkata    Sydney");
        for (LocalDate d : new LocalDate[]{LocalDate.of(2026, 3, 6), LocalDate.of(2026, 3, 9), LocalDate.of(2026, 3, 30), LocalDate.of(2026, 4, 6)}) {
            StringBuilder b = new StringBuilder("  " + d + "  ");
            for (String z : zs) b.append(String.format("%-11s", ZonedDateTime.of(d, LocalTime.of(9, 0), ZoneId.of(z)).withZoneSameInstant(ZoneOffset.UTC).toLocalTime()));
            System.out.println(b.toString().stripTrailing());
        }
        ZoneId ny = ZoneId.of("America/New_York"); Instant after = Instant.parse("2026-03-07T15:00:00Z");
        System.out.println("next 09:00 New York after " + after + ": " + nextAt(LocalTime.of(9, 0), ny, after) + "; the one after: " + nextAt(LocalTime.of(9, 0), ny, nextAt(LocalTime.of(9, 0), ny, after)));
        System.out.println("next 02:30 New York after 2026-03-07T08:00Z (the 8 Mar run falls in the gap): " + nextAt(LocalTime.of(2, 30), ny, Instant.parse("2026-03-07T08:00:00Z")) + " = " + nextAt(LocalTime.of(2, 30), ny, Instant.parse("2026-03-07T08:00:00Z")).atZone(ny).toLocalDateTime());
        Instant start = ZonedDateTime.of(LocalDate.of(2026, 3, 6), LocalTime.of(9, 0), ny).toInstant();
        System.out.print("'every 24 hours' from Fri 6 Mar 09:00 New York, local times:");
        for (int i = 0; i < 4; i++) System.out.print(" " + start.plus(Duration.ofHours(24L * i)).atZone(ny).toLocalTime());
        System.out.println("  (drifts to 10:00 after the change)");
        Clock fixed = Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC);
        Token tok = new Token(Instant.now(fixed).plus(Duration.ofMinutes(15)));
        System.out.println("token issued at 10:00Z for 15 min; valid at +14:59? " + tok.valid(Clock.offset(fixed, Duration.ofSeconds(899))) + ", at +15:00? " + tok.valid(Clock.offset(fixed, Duration.ofMinutes(15))) + ", at +15:01? " + tok.valid(Clock.offset(fixed, Duration.ofSeconds(901))) + "  (tests jump time without sleeping)");
        System.out.println("System.nanoTime() is for measuring elapsed time (monotonic, no date); Instant.now() is for timestamps (can jump when the clock is corrected)");
    }
}
```

Real output (JDK 21):

```text
09:00 local reminders, shown in UTC:
  date        New York   London     Kolkata    Sydney
  2026-03-06  14:00      09:00      03:30      22:00
  2026-03-09  13:00      09:00      03:30      22:00
  2026-03-30  13:00      08:00      03:30      22:00
  2026-04-06  13:00      08:00      03:30      23:00
next 09:00 New York after 2026-03-07T15:00:00Z: 2026-03-08T13:00:00Z; the one after: 2026-03-09T13:00:00Z
next 02:30 New York after 2026-03-07T08:00Z (the 8 Mar run falls in the gap): 2026-03-08T07:30:00Z = 2026-03-08T03:30
'every 24 hours' from Fri 6 Mar 09:00 New York, local times: 09:00 09:00 10:00 10:00  (drifts to 10:00 after the change)
token issued at 10:00Z for 15 min; valid at +14:59? true, at +15:00? false, at +15:01? false  (tests jump time without sleeping)
System.nanoTime() is for measuring elapsed time (monotonic, no date); Instant.now() is for timestamps (can jump when the clock is corrected)
```

- **09:00 local moves in UTC:** New York's reminder went from 14:00Z to 13:00Z after 8 March; London's from 09:00Z to 08:00Z after 29 March; Sydney's from 22:00Z to 23:00Z after its own change on 5 April (its autumn), on the **previous UTC day**; Kolkata's stayed at 03:30Z. One UTC cron for all users can't do this; compute each user's next run from their zone.
- **Compute the next run from the rule each time** (`nextAt`): after a run, ask for the next local 09:00 again instead of adding 24 hours. "Every 24 hours" drifted from 09:00 to 10:00 local after the change.
- **Store future events as local time + zone**, not as a UTC instant computed today: if the country changes its rules before the event (the tz database gets an update), recomputing from local time + zone gives the time people expect (as I know it; the update itself wasn't simulated here). Store **past** events as instants.
- **Testing:** pass a `Clock` into code that reads the time. With `Clock.fixed` and `Clock.offset`, the 15-minute token was valid at +14:59 and expired at exactly +15:00 and after, with no sleeping and no flaky tests.
- **Measuring durations:** `System.nanoTime()` is monotonic (never goes back) but isn't a date; `Instant.now()` can jump when NTP corrects the clock (system design Day 32 shows what that does to ids).

## 8. Storing time in databases and APIs (as I know it, not run)
> **In one line:** store instants in a type that means "a moment", send ISO-8601 with an offset, and keep the user's zone as a separate field.
>
> **Picture:** the photo archive stores the exact moment; the caption is written fresh for each viewer.

| Need | Store | Notes |
|---|---|---|
| when something happened | PostgreSQL `timestamptz` (stores UTC), MySQL `TIMESTAMP` or `DATETIME` with a UTC convention | `timestamptz` doesn't store the zone, only the instant; map to `Instant` / `OffsetDateTime` |
| a future local event (meeting, reminder) | local date-time + zone id (`'2027-03-08 09:00'`, `'America/New_York'`) | recompute the instant when needed |
| a date with no time (birthday, invoice date) | `date` / `LocalDate` | no zone conversion ever |
| a user's preference | zone id string (`Asia/Kolkata`), never an offset like `+05:30` | offsets change with DST and law |

- **JDBC:** `setObject(i, offsetDateTime)` / `getObject(i, OffsetDateTime.class)` with JDBC 4.2 drivers; avoid `java.sql.Timestamp`, which quietly uses the JVM default zone.
- **JVM and DB server time zone:** set the JVM to UTC (`-Duser.timezone=UTC`) or never rely on the default; check the database session time zone too.
- **APIs:** send `2026-12-06T04:30:00Z` or `2026-12-06T10:00:00+05:30` (RFC 3339 / ISO-8601), never `06/12/2026` (is it June or December?). If you send epoch numbers, say seconds or milliseconds in the field name (`createdAtMs`).

## 9. Spring Boot and Jackson settings (as I know them, not run)
> **In one line:** make serialisation ISO strings in UTC and stop the JVM default zone from leaking in.
>
> **Picture:** one caption style for every photo the service hands out.

```yaml
spring:
  jackson:
    serialization:
      write-dates-as-timestamps: false   # ISO strings instead of numbers
    time-zone: UTC
  jpa:
    properties:
      hibernate.jdbc.time_zone: UTC      # convert at the JDBC boundary
```

```java
@Bean Clock clock() { return Clock.systemUTC(); }          // inject; tests provide Clock.fixed(...)
@Scheduled(cron = "0 0 9 * * *", zone = "Asia/Kolkata")    // a machine job tied to one zone; per-user schedules need their own computation
```

## 10. Java built-ins used today, explained
> **In one line:** the library pieces in today's programs, what they do inside, and their cost.
>
> **Picture:** the gears inside the lobby clocks.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Instant.parse`, `Instant.ofEpochMilli` | seconds + nanos since the epoch | `long` milliseconds | O(1) |
| `ZoneId.of("America/New_York")` | loads the zone's rules from the bundled tz database (cached) | a list of transitions | first use reads data; then O(1) |
| `ZoneRules.getValidOffsets(ldt)` | 0 offsets (gap), 1 (normal) or 2 (overlap) | a binary search over transitions | O(log transitions) |
| `ZonedDateTime.of(ldt, zone)` | picks the offset; in a gap shifts forward, in an overlap picks the earlier | `ZonedDateTime.ofStrict` (throws instead) | O(log transitions) |
| `withLaterOffsetAtOverlap()` | the second occurrence of an overlapping local time | `ofLocal(ldt, zone, laterOffset)` | O(1) |
| `plus(Period)` vs `plus(Duration)` | local calendar arithmetic, then re-resolve / add seconds to the instant | `plusDays` vs `plusHours` | O(1) |
| `LocalDate.plusMonths` | adds months, clamps the day to the month's length | `YearMonth` + `atEndOfMonth` | O(1) |
| `ChronoUnit.X.between(a, b)` | whole units completed, rounded toward zero | `Period.between` for y/m/d | O(1) |
| `IsoFields.WEEK_BASED_YEAR`, `WEEK_OF_WEEK_BASED_YEAR` | ISO week rules (Monday start, first Thursday) | `WeekFields.of(locale)` for local rules | O(1) |
| `DateTimeFormatter.ofPattern` | an immutable, thread-safe formatter | `SimpleDateFormat` (mutable, unsafe) | build once, share |
| `ResolverStyle.STRICT` | rejects invalid fields instead of adjusting | `SMART` (default), `LENIENT` | O(1) |
| `Clock.fixed`, `Clock.offset` | a clock that always returns one instant / shifted by a duration | a `Supplier<Instant>` | O(1) |

## 11. Common mistakes
> **In one line:** the bugs behind most time incidents.
>
> **Picture:** the lobby clocks that were set wrong.

1. Storing `LocalDateTime` for events that happened (no zone, no moment).
2. Storing an offset (`+05:30`) as a user's time zone.
3. Scheduling per-user events with one UTC cron.
4. Adding `Duration.ofDays(1)` when you meant "same time tomorrow" (or the reverse).
5. `YYYY` instead of `yyyy`; `mm` instead of `MM`; `hh` without `a`.
6. Sharing a `SimpleDateFormat` (or a `Calendar`) across threads.
7. Calling `Instant.now()` / `LocalDate.now()` inside business logic, making tests flaky.
8. Using the JVM default time zone implicitly (`new Date().toString()`, `LocalDate.now()` without a zone or clock).
9. Mixing up seconds and milliseconds at API boundaries.
10. Assuming every day has 24 hours, every hour exists once, or every offset is a whole number of hours.

## 12. Every-corner checklist
> **In one line:** questions to ask about any feature that touches time.
>
> **Picture:** the lobby manager's list before opening.

- Is this a moment (instant) or a wall-calendar value (local date/time)? Which zone is it in?
- What happens in the gap and the overlap on DST days? 23- and 25-hour days?
- "A month later" from the 29th, 30th or 31st? 29 February?
- Week numbers and week-based years near New Year?
- Where does `now` come from? Can tests set it?
- What format goes over the wire? Seconds or milliseconds?
- What type in the database? What zone is the JVM / DB session in?
- What if the tz rules change before a future event?
- Is the formatter shared? Is it thread-safe?
- Are elapsed times measured with a monotonic clock?

## 13. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How do you store timestamps?** As instants in UTC (`timestamptz` or equivalent), mapped to `Instant`/`OffsetDateTime`; convert to local time only for display.
2. **`LocalDateTime` vs `ZonedDateTime` vs `OffsetDateTime`?** No zone / a zone with rules / a fixed offset without rules.
3. **What's a DST gap and overlap?** Local times that don't exist (spring) or happen twice (autumn); Java shifts gaps forward and picks the earlier offset in overlaps by default.
4. **`Period` vs `Duration`?** Calendar units on the wall clock vs exact elapsed seconds; they differ across DST and month lengths.
5. **How do you send a reminder at 9 AM in each user's zone?** Store the user's zone id; compute the next local 09:00 in that zone as an instant; after it fires, compute the next one again from the rule.
6. **What's wrong with `SimpleDateFormat`?** Mutable, not thread-safe: shared instances give wrong dates; use `DateTimeFormatter`.
7. **Why did a report show 2027 on 28 December 2026?** `YYYY` (week-based year) instead of `yyyy`.
8. **How do you test expiry logic?** Inject a `Clock`; use `Clock.fixed`/`offset` to check just before, at and after the boundary.
9. **How do you measure how long something took?** `System.nanoTime()` (monotonic), not wall-clock time.
10. **What is 31 January plus one month?** 28 February (or 29 in leap years) with `plusMonths`; define the business rule explicitly.
11. **How do you store a future meeting?** Local date-time + zone id, so a tz rule change keeps the meeting at the expected local time.
12. **What should APIs send?** ISO-8601 / RFC 3339 strings with `Z` or an offset; if numbers, name the unit.

## 14. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the lobby's incident log.

1. **The nightly 02:30 job didn't run (or ran at 03:30) on the second Sunday of March.** It's scheduled in a DST zone; schedule machine jobs in UTC, or pick a time outside 01:00–03:00 local.
2. **Customers in Sydney got their "9 AM" email at 8 AM after early April.** The send time was stored as a UTC instant computed once; compute per occurrence from local time + zone.
3. **Invoices dated 28–31 December 2026 show 2027.** `YYYY` in the pattern: fix to `yyyy`, re-issue the affected documents.
4. **Random wrong dates in logs under load, no exceptions.** A shared `SimpleDateFormat`: replace with a static `DateTimeFormatter`.
5. **Subscriptions renewed on 28 March instead of 31 March.** The renewal date was computed by adding one month to the previous renewal (31 Jan → 28 Feb → 28 Mar); compute from the original anchor date: anchor + n months.
6. **A test fails only when run around midnight UTC.** Business logic calls `LocalDate.now()`; inject a `Clock`.
7. **The mobile app shows times off by 5 hours 30 minutes.** The API sends `LocalDateTime` without an offset and the app assumes UTC; send instants with `Z` or an offset.

## 15. Practice tasks and quick revision
> **In one line:** twelve Java problems are in [day-37-practice-problems.md](day-37-practice-problems.md); the card below is the day on one page.
>
> **Picture:** the sticky note on the lobby clock.

- Problems: ISO-8601 durations, month addition with clamping, ISO weeks and the week-based year, days between dates, local time to UTC with gaps and overlaps, the next daily run in a zone, a small cron matcher, business days with holidays, meeting overlaps across offsets, human-readable durations, counting events per local day, and real elapsed hours between local times.
- **Moments as `Instant` (UTC); local times only for display and human rules; zones as ids, never offsets.**
- **Gaps shift forward, overlaps pick the earlier offset; DST days have 23 or 25 hours.**
- **`Period` = calendar, `Duration` = elapsed.** 31 Jan + 1 month = 28 Feb; compute repeats from the anchor.
- **`yyyy` not `YYYY`, `MM` not `mm`, `HH` or `hh a`; `uuuu` with STRICT.**
- **`DateTimeFormatter` (immutable) not `SimpleDateFormat`.**
- **Schedule people by local time + zone, machines by UTC; recompute the next run from the rule.**
- **Inject a `Clock`; measure elapsed time with `nanoTime`.**
