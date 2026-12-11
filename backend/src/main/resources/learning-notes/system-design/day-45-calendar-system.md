# System Design Day 45: Calendar System (Google Calendar style: events, guests and rooms; recurring meetings stored as a local time plus a zone, because a series kept in UTC sat at 10:00 instead of 09:00 in New York for 34 of 52 weeks; rules plus exceptions instead of 121 times as many occurrence rows; free/busy where a common free hour existed on 55.2% of days for 2 people but 1.5% for 5, at 50% busy; and reminders where about 6,000 due at the same instant were up to 302.0–304.5 ms late with one sender and 76.3–77.1 ms with four)

**Goal:**
- Design a calendar service for 100 million daily users: create and edit events, invite guests, book rooms, repeat meetings, see free/busy, sync to phones and send reminders on time.
- Know the four places where calendars go wrong: time zones and daylight saving, recurring events and their exceptions, finding a common free time, and the reminder spike at the top of the hour.
- Ready for: "Design Google Calendar / Outlook calendar", "How do you store recurring events?", "How do you find a time when everyone is free?", "How do you send 10 million reminders at 9:50?", "How do you stop a room being double-booked?", "What happens to a weekly meeting when the clocks change?"

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK. Time zones come from the JDK's own time-zone database (`java.time`). No database, push service or mail server was used; storage, rooms and devices are described "as I know them", not run.
- Four programs print the same output every run: `CalendarEstimates`, `RecurrenceDst`, `FreeBusy` (seeded random days) and `ExpandVsStore` (seeded random users). Each gave the same md5 on 3 runs.
- `ReminderLateness` uses real threads and a real 50 µs of CPU per send; its ranges come from 7 runs (6 before the build plus the one pasted). The four designs kept the same order in all 7 runs.
- **Three things a run showed me:**
  - **"Store everything in UTC" breaks repeating meetings.** A weekly 09:00 New York meeting kept as "first UTC instant + 7 days" was at 10:00 local for 34 of 52 weeks of 2026 (all of daylight saving time). Stored as "09:00, America/New_York", it stayed at 09:00, and the guest in India saw it move from 19:30 to 18:30, which is correct.
  - **Common free time vanishes fast.** If each person's half-hour blocks are busy half the time, two people share a free hour on 55.2% of days, five on 1.5%, eight on none of 10,000 days. My model assumes blocks are independent, which real calendars aren't, but the trend is why "find a time" needs to search several days and rank by how many people can come.
  - **The reminder problem is the burst, not the timer.** With a `DelayQueue`, reminders that were spread out went out 0.1 ms late at the median. The roughly 6,000 due at the same instant (30% of 20,000) needed about 6,000 × 50 µs ≈ 300 ms of sending on one thread; four sender threads cut the worst case to 76.3–77.1 ms. Polling every 500 ms added up to half a second on top, plus the time to send each batch.
- Builds on system design [Day 14](day-14-notification-system.md) (notifications), [Day 19](day-19-distributed-job-scheduler.md) (job scheduler), [Day 27](day-27-ticket-booking.md) and [Day 42](day-42-hotel-reservation-system.md) (no double booking), [Day 24](day-24-distributed-key-value-store.md) (storage at scale); backend [Day 37](../backend/day-37-dates-times-time-zones.md) (dates, times and zones).

---

## 1. The problem
> **In one line:** a shared diary for millions of people, where every entry has a time that must mean the same moment for everyone, now and every week it repeats.
>
> **Picture:** a giant office wall planner. Every person has a column, meetings span several columns, some cards say "every Monday", the planner hangs in offices in different countries whose clocks change on different dates, and a bell must ring ten minutes before every meeting.

- **Users** create events with a title, a start, an end, a time zone, guests and maybe a room and a repeat rule.
- **Guests** see invitations, answer yes/no/maybe, and see the event in their own time zone.
- **Everyone** wants free/busy ("when can all five of us meet?"), phone sync, and reminders on time.
- The hard parts aren't the boxes on the diagram; they're the meaning of time (zones, daylight saving, repeats) and the spikes (everyone's meetings start at :00).

## 2. Key definitions
> **In one line:** the words of every calendar design.
>
> **Picture:** the legend printed on the wall planner.

| Term | Meaning |
|---|---|
| Event | a meeting or appointment: title, start, end, time zone, organiser, guests |
| Instance / occurrence | one meeting of a repeating series ("Monday 9 March") |
| Recurrence rule (RRULE) | the repeat pattern, e.g. `FREQ=WEEKLY;BYDAY=MO`, from the iCalendar standard (RFC 5545) |
| Exception | a change to one occurrence (moved, cancelled: EXDATE) |
| All-day event | a date, not a time; the same date in every zone (a birthday) |
| Floating time | a time with no zone ("wake up at 07:00" wherever you are) |
| Zone id | a place's rules, e.g. `America/New_York`; not a fixed offset like `-05:00` |
| DST gap / overlap | a local time that doesn't exist (02:30 on the spring change) or happens twice (01:30 in autumn) |
| Free/busy | when a person is busy, without the details |
| RSVP | a guest's answer: accepted, declined, tentative |
| Sync token | a cursor a device keeps so it can ask "what changed since?" |
| iCalendar (.ics), CalDAV | the file format and the protocol many calendars share, as I know them |

## 3. Step 1: requirements
> **In one line:** agree on what's in, what's out, and the numbers.
>
> **Picture:** the planner's rules pinned next to it.

**Functional:**
- Create, edit, delete events; single or repeating; with guests, rooms, reminders.
- Edit one occurrence, or "this and following"; cancel one occurrence.
- Guests answer; the organiser sees answers; guests' own calendars show the event.
- View a day, week or month in the viewer's zone; search events.
- Free/busy for a set of people and rooms; suggest times.
- Sync to phones and other apps; reminders by push, email or pop-up.

**Non-functional:**
- Reads dominate (views, sync); a view returns in under 200 ms.
- No room double-booked; no lost edits.
- Reminders on time: within a few seconds of the planned moment, even at the :00 spike.
- Correct across zones and daylight-saving changes, for years ahead.
- Highly available for reading; a short write delay is acceptable.

**Out of scope (say so):** video-call links, the booking pages for outside people, AI scheduling assistants.

## 4. Step 2: estimates
> **In one line:** reads are modest, storage is large, and the reminder spike is the number to design for.
>
> **Picture:** counting the planner's cards, how often people look, and how many bells ring at once.

```java
// Back-of-the-envelope numbers for a calendar service. Every input is a stated assumption.
public class CalendarEstimates {
    public static void main(String[] args) {
        double dau = 100e6;                  // daily active users
        double viewsPerUser = 8;             // calendar opens or refreshes a day (phone widget, web tab, sync)
        double createsPerUser = 1.5;         // events created or edited a day
        double guestsPerEvent = 4;           // invitations per event, the organiser included
        double eventBytes = 1_500;           // one event row: title, times, zone, rule, location, description start
        double recurringShare = 0.3;         // share of created events that repeat
        double peakToAvg = 3;                // mornings on weekdays in the biggest regions
        double reads = dau * viewsPerUser / 86_400 * peakToAvg, writes = dau * createsPerUser / 86_400 * peakToAvg;
        System.out.printf("reads at the peak: %,.0f views/s; writes: %,.0f event changes/s (%.0f reads per write)%n", reads, writes, reads / writes);
        System.out.printf("fan-out: each change touches %.0f calendars -> %,.0f calendar updates/s and as many sync pushes%n", guestsPerEvent, writes * guestsPerEvent);
        double eventsPerYear = dau * createsPerUser * 365;
        System.out.printf("storage: %,.0f billion event rows a year, %.0f TB a year (one row per event, guests in a separate table)%n", eventsPerYear / 1e9, eventsPerYear * eventBytes / 1e12);
        double guestRowBytes = 100;
        System.out.printf("guest rows: %,.0f billion a year, %.0f TB a year%n", eventsPerYear * guestsPerEvent / 1e9, eventsPerYear * guestsPerEvent * guestRowBytes / 1e12);
        double weeklyOccurrences2y = 104, dailyOccurrences2y = 520;          // weekly for two years; working days for two years
        double seriesPerYear = eventsPerYear * recurringShare;
        System.out.printf("recurring series: %,.0f billion a year; storing every occurrence two years ahead: %,.0f to %,.0f billion extra rows a year (weekly to daily)%n",
                seriesPerYear / 1e9, seriesPerYear * weeklyOccurrences2y / 1e9, seriesPerYear * dailyOccurrences2y / 1e9);
        System.out.println();
        double remindersPerUser = 4;         // reminders fired per user a day (10 minutes before, 1 day before)
        double perDay = dau * remindersPerUser;
        System.out.printf("reminders: %,.0f million a day, %,.0f/s on average%n", perDay / 1e6, perDay / 86_400);
        double onTheHour = 0.6;              // share of meetings starting at :00 or :30
        double busiestHalfHourShare = 0.04;  // share of a day's meetings starting in the busiest half hour (assumed)
        double spike = perDay * busiestHalfHourShare * onTheHour;
        System.out.printf("but %.0f%% of meetings start at :00 or :30: the busiest boundary fires about %,.0f reminders in the same second (%,.0fx the average)%n",
                onTheHour * 100, spike, spike / (perDay / 86_400));
        System.out.printf("spread over 60 s by sending '10 minutes before' anywhere from 10:30 to 9:30 before: %,.0f/s%n", spike / 60);
    }
}
```

Real output (JDK 21):

```text
reads at the peak: 27,778 views/s; writes: 5,208 event changes/s (5 reads per write)
fan-out: each change touches 4 calendars -> 20,833 calendar updates/s and as many sync pushes
storage: 55 billion event rows a year, 82 TB a year (one row per event, guests in a separate table)
guest rows: 219 billion a year, 22 TB a year
recurring series: 16 billion a year; storing every occurrence two years ahead: 1,708 to 8,541 billion extra rows a year (weekly to daily)

reminders: 400 million a day, 4,630/s on average
but 60% of meetings start at :00 or :30: the busiest boundary fires about 9,600,000 reminders in the same second (2,074x the average)
spread over 60 s by sending '10 minutes before' anywhere from 10:30 to 9:30 before: 160,000/s
```

- **Reads are only 5 per write** at these assumptions, but every write fans out to about 4 calendars, so fan-out and sync pushes matter more than raw reads.
- **Storing every occurrence** of repeating events two years ahead would add 1.7 to 8.5 trillion rows a year, against 16 billion series rows. That's §9's question.
- **Reminders average 4,630 a second but spike.** If 60% of meetings start at :00 or :30 and everyone uses "10 minutes before", the busiest boundary asks for about 9.6 million reminders in the same second under my assumptions: 2,074 times the average. Spreading them over a minute (sending a little early) cuts that to 160,000 a second. §11 measures what a burst does to lateness.

## 5. Step 3: the API
> **In one line:** events, instances in a range, answers, free/busy and sync.
>
> **Picture:** the slots in the planner's front desk.

| Call | What it does |
|---|---|
| `POST /calendars/{cal}/events` | create; body has `start`, `end` (local date-time), `timeZone`, `recurrence` (RRULE lines), `attendees`, `reminders` |
| `GET /calendars/{cal}/events?from&to&expand=true` | instances in a range, with repeats expanded and exceptions applied |
| `PATCH /events/{id}?scope=this\|following\|all&instance=2026-03-09` | edit one occurrence, this and following, or the whole series; `If-Match: <etag>` |
| `POST /events/{id}/rsvp` | answer: accepted, declined, tentative |
| `POST /freeBusy` | for people and rooms over a range: busy intervals only |
| `GET /calendars/{cal}/changes?syncToken=…` | everything changed since the token; returns a new token |

## 6. Step 4: the data model
> **In one line:** a series row with its rule and zone, exception rows, guest rows, and a few derived tables for fast reads.
>
> **Picture:** the master card for each meeting, sticky notes for exceptions, and a carbon copy in each guest's column.

```text
event        (event_id, organiser, calendar_id, title, start_local, end_local, time_zone, all_day,
              rrule, until_utc, series_end_utc, version, updated_at)          -- one row per single event or series
exception    (event_id, original_start_local, status: moved|cancelled, new_start_local, new_end_local, fields…)
attendee     (event_id, user_id, rsvp, role)                                 -- also gives each guest's list of events
calendar_ev  (calendar_id, event_id, first_start_utc, last_end_utc)          -- which events can appear in a range
busy_cache   (user_id, day, busy intervals)                                   -- derived, for free/busy; rebuilt on change
reminder     (fire_at_utc, event_id, user_id, instance_start, channel)        -- the next reminder per user and series only
change_log   (calendar_id, seq, event_id, kind)                               -- for sync tokens
```

- **Times:** store `start_local` + `time_zone` for the event, and compute UTC when needed. Store `first_start_utc` and `last_end_utc` (infinity for open-ended series) to find candidate events for a range quickly.
- **Sharding:** by calendar (user) id; an event lives with its organiser, guests get rows in `attendee` and `calendar_ev` on their own shards.
- **Reminders:** only the **next** reminder of each series is stored; after it fires, the worker computes and inserts the next one. That keeps the table small and handles open-ended series.

## 7. Step 5: the high-level design
> **In one line:** an event service owns the truth; derived views, free/busy, sync and reminders follow from its change stream.
>
> **Picture:** the master planner in the middle, with copy clerks, a bell ringer and a postman around it.

```text
 apps ──► API gateway ──► Event service ── writes ──► event store (sharded by calendar; event, exception, attendee)
                              │                         │ change stream (outbox)
                              │                         ├─► fan-out workers: guests' calendar_ev rows, invitation emails
                              │                         ├─► free/busy builder: busy_cache per user/day
                              │                         ├─► sync service: change_log, push "something changed" to devices
                              │                         └─► reminder planner: next reminder per series → reminder store
                              │
 reads: View service ── calendar_ev range scan + expand rules (cache) ──► instances in the viewer's zone
 free/busy: FreeBusy service ── busy_cache for N users ──► merge, find slots
 reminders: Reminder workers ── due reminders (partitioned by time and shard) ──► notification system (Day 14)
```

## 8. Deep dive: time zones and repeating events
> **In one line:** a meeting is "09:00 in New York", not "14:00 UTC"; keep the wall-clock time and the zone, and let the zone rules decide each week's UTC.
>
> **Picture:** the planner card says "Monday 9 a.m., New York office"; whoever reads it converts with that office's current clock.

```java
import java.time.*; import java.time.format.DateTimeFormatter; import java.util.*;

// A weekly Monday 09:00 meeting in New York, stored two ways, seen by its organiser and by a guest in India.
public class RecurrenceDst {
    static final ZoneId NY = ZoneId.of("America/New_York"), IN = ZoneId.of("Asia/Kolkata");
    static final DateTimeFormatter F = DateTimeFormatter.ofPattern("EEE dd MMM HH:mm");

    public static void main(String[] a) {
        ZonedDateTime first = ZonedDateTime.of(LocalDate.of(2026, 1, 5), LocalTime.of(9, 0), NY);
        Instant firstUtc = first.toInstant();
        System.out.println("weekly on Monday at 09:00 New York, first on " + first.format(F) + " (" + firstUtc + ")");
        System.out.println("  week | stored as a UTC instant + 7 days      | stored as 09:00 local + zone");
        System.out.println("       | New York          India             | New York          India");
        int wrongNy = 0, weeks = 52;
        List<Integer> show = List.of(0, 8, 9, 10, 42, 43, 44);
        for (int w = 0; w < weeks; w++) {
            ZonedDateTime fixedUtc = firstUtc.plus(Duration.ofDays(7L * w)).atZone(NY);        // the "keep everything in UTC" mistake
            ZonedDateTime local = first.plusWeeks(w);                                           // local wall-clock time plus the zone's rules
            if (!fixedUtc.toLocalTime().equals(LocalTime.of(9, 0))) wrongNy++;
            if (show.contains(w))
                System.out.println(String.format("  %4d | %-17s %-17s | %-17s %-17s%s", w + 1, fixedUtc.format(F), fixedUtc.withZoneSameInstant(IN).format(F),
                        local.format(F), local.withZoneSameInstant(IN).format(F), fixedUtc.toLocalTime().getHour() != 9 ? "  <- UTC-stored: 10:00 in New York" : "").stripTrailing());
        }
        System.out.printf("weeks of 2026 where the UTC-stored series is not at 09:00 in New York: %d of %d%n%n", wrongNy, weeks);

        System.out.println("local times that don't exist or happen twice (java.time's choices):");
        LocalDateTime gap = LocalDateTime.of(2026, 3, 8, 2, 30), overlap = LocalDateTime.of(2026, 11, 1, 1, 30);
        System.out.println("  daily 02:30 on 8 Mar 2026 (clocks jump 02:00 -> 03:00): " + ZonedDateTime.of(gap, NY) + "  valid offsets: " + NY.getRules().getValidOffsets(gap));
        System.out.println("  daily 01:30 on 1 Nov 2026 (clocks go 02:00 -> 01:00):  " + ZonedDateTime.of(overlap, NY) + "  valid offsets: " + NY.getRules().getValidOffsets(overlap));
        System.out.println("  the later 01:30 on request:                            " + ZonedDateTime.of(overlap, NY).withLaterOffsetAtOverlap());
        System.out.println();

        System.out.println("monthly on the 31st, starting 31 Jan 2026, two ways:");
        LocalDate start = LocalDate.of(2026, 1, 31); StringJoiner clamp = new StringJoiner(", "), skip = new StringJoiner(", ");
        for (int m = 0; m < 12; m++) clamp.add(start.plusMonths(m).toString().substring(5));                // plusMonths clamps to the month's last day
        for (int m = 0; m < 12; m++) { YearMonth ym = YearMonth.of(2026, 1).plusMonths(m); if (ym.isValidDay(31)) skip.add(ym.atDay(31).toString().substring(5)); }   // RFC 5545: skip months without a 31st
        System.out.println("  start.plusMonths(m):          " + clamp);
        System.out.println("  only months that have a 31st: " + skip);
        LocalDate chained = start; StringJoiner ch = new StringJoiner(", ");
        for (int m = 0; m < 12; m++) { ch.add(chained.toString().substring(5)); chained = chained.plusMonths(1); }
        System.out.println("  previous.plusMonths(1):       " + ch + "   <- drifts to the 28th after February");
    }
}
```

Real output (JDK 21):

```text
weekly on Monday at 09:00 New York, first on Mon 05 Jan 09:00 (2026-01-05T14:00:00Z)
  week | stored as a UTC instant + 7 days      | stored as 09:00 local + zone
       | New York          India             | New York          India
     1 | Mon 05 Jan 09:00  Mon 05 Jan 19:30  | Mon 05 Jan 09:00  Mon 05 Jan 19:30
     9 | Mon 02 Mar 09:00  Mon 02 Mar 19:30  | Mon 02 Mar 09:00  Mon 02 Mar 19:30
    10 | Mon 09 Mar 10:00  Mon 09 Mar 19:30  | Mon 09 Mar 09:00  Mon 09 Mar 18:30   <- UTC-stored: 10:00 in New York
    11 | Mon 16 Mar 10:00  Mon 16 Mar 19:30  | Mon 16 Mar 09:00  Mon 16 Mar 18:30   <- UTC-stored: 10:00 in New York
    43 | Mon 26 Oct 10:00  Mon 26 Oct 19:30  | Mon 26 Oct 09:00  Mon 26 Oct 18:30   <- UTC-stored: 10:00 in New York
    44 | Mon 02 Nov 09:00  Mon 02 Nov 19:30  | Mon 02 Nov 09:00  Mon 02 Nov 19:30
    45 | Mon 09 Nov 09:00  Mon 09 Nov 19:30  | Mon 09 Nov 09:00  Mon 09 Nov 19:30
weeks of 2026 where the UTC-stored series is not at 09:00 in New York: 34 of 52

local times that don't exist or happen twice (java.time's choices):
  daily 02:30 on 8 Mar 2026 (clocks jump 02:00 -> 03:00): 2026-03-08T03:30-04:00[America/New_York]  valid offsets: []
  daily 01:30 on 1 Nov 2026 (clocks go 02:00 -> 01:00):  2026-11-01T01:30-04:00[America/New_York]  valid offsets: [-04:00, -05:00]
  the later 01:30 on request:                            2026-11-01T01:30-05:00[America/New_York]

monthly on the 31st, starting 31 Jan 2026, two ways:
  start.plusMonths(m):          01-31, 02-28, 03-31, 04-30, 05-31, 06-30, 07-31, 08-31, 09-30, 10-31, 11-30, 12-31
  only months that have a 31st: 01-31, 03-31, 05-31, 07-31, 08-31, 10-31, 12-31
  previous.plusMonths(1):       01-31, 02-28, 03-28, 04-28, 05-28, 06-28, 07-28, 08-28, 09-28, 10-28, 11-28, 12-28   <- drifts to the 28th after February
```

- **UTC plus 7 days drifts.** It was right in winter and an hour late in New York all through daylight saving (34 of 52 weeks of 2026). Users notice at once.
- **Local time plus zone is right for the organiser.** The guest in India sees 19:30 in winter and 18:30 in summer, because India has no daylight saving and New York does. That's correct: the meeting follows the organiser's office.
- **Gaps and overlaps need a rule.** `java.time` moves a time in the spring gap forward by the gap's length (02:30 became 03:30) and picks the earlier offset in an autumn overlap (01:30 −04:00); you can ask for the later one. iCalendar has its own rules, as I know them; whatever you choose, apply it the same way in every service.
- **"Monthly on the 31st" has two answers.** `plusMonths` from the start clamps (28 Feb, 30 Apr), while iCalendar's rule skips months without a 31st (7 dates in 2026). Chaining `previous.plusMonths(1)` drifts to the 28th forever, a classic bug.
- **Zone rules change.** Governments change daylight saving with little notice; times stored as local + zone follow the update automatically, once the time-zone database is updated. Times already converted to UTC don't.
- **All-day events** are dates, not times: a birthday on 9 March is 9 March in every zone.

## 9. Deep dive: store the rule, or every occurrence?
> **In one line:** store the rule and its exceptions; expand when reading, with a cache; materialise only what needs indexes (reminders, free/busy for the next weeks).
>
> **Picture:** one card saying "every Monday" with sticky notes for exceptions, instead of 104 identical cards.

```java
import java.time.*; import java.util.*;

// Recurring events: store the rule and expand when reading, or store every occurrence? 2,000 users, seeded.
public class ExpandVsStore {
    record Series(int user, LocalDate start, LocalDate until, int everyDays, Set<LocalDate> cancelled) {}   // until == null: no end

    public static void main(String[] a) {
        Random r = new Random(4545); int users = 2000; LocalDate today = LocalDate.of(2026, 12, 7);
        List<Series> series = new ArrayList<>(); int singles = 0;
        for (int u = 0; u < users; u++) {
            int k = r.nextInt(6);                                                  // 0-5 recurring series per user
            for (int i = 0; i < k; i++) {
                int every = r.nextDouble() < 0.25 ? 1 : 7;                          // daily stand-ups or weekly meetings
                LocalDate start = today.minusDays(r.nextInt(700));
                LocalDate until = r.nextDouble() < 0.6 ? null : start.plusDays(30 + r.nextInt(900));
                Set<LocalDate> cancelled = new HashSet<>();
                int nc = r.nextInt(4); for (int c = 0; c < nc; c++) cancelled.add(start.plusDays((long) every * r.nextInt(50)));
                series.add(new Series(u, start, until, every, cancelled));
            }
            singles += r.nextInt(40);
        }
        int horizonDays = 730;                                                     // materialise two years ahead
        long stored = 0, infinite = 0;
        for (Series s : series) {
            if (s.until() == null) infinite++;
            LocalDate end = s.until() == null ? today.plusDays(horizonDays) : s.until();
            for (LocalDate d = s.start(); !d.isAfter(end); d = d.plusDays(s.everyDays())) if (!s.cancelled().contains(d)) stored++;
        }
        System.out.printf("%,d users: %,d recurring series (%,d with no end date) and %,d single events%n", users, series.size(), infinite, singles);
        System.out.printf("rows if every occurrence is stored (past ones too, open-ended series up to %d days ahead): %,d occurrence rows + %,d singles%n", horizonDays, stored, singles);
        long ruleRows = series.size(), exceptionRows = series.stream().mapToLong(s -> s.cancelled().size()).sum();
        System.out.printf("rows if rules are stored: %,d series + %,d exception rows + %,d singles (%.0fx fewer rows for the recurring part)%n%n", ruleRows, exceptionRows, singles, (double) stored / (ruleRows + exceptionRows));

        // reading one user's week: count the work
        LocalDate wFrom = today, wTo = today.plusDays(6); long seriesScanned = 0, expandedChecks = 0, shown = 0;
        int u0 = 0; int maxSeries = 0;
        for (int u = 0; u < users; u++) { int c = 0; for (Series s : series) if (s.user() == u) c++; if (c > maxSeries) { maxSeries = c; u0 = u; } }
        for (Series s : series) {
            if (s.user() != u0) continue;
            seriesScanned++;
            if (s.start().isAfter(wTo) || (s.until() != null && s.until().isBefore(wFrom))) continue;
            long skip = Math.max(0, (wFrom.toEpochDay() - s.start().toEpochDay() + s.everyDays() - 1) / s.everyDays());   // jump straight to the first occurrence in the week
            for (LocalDate d = s.start().plusDays(skip * s.everyDays()); !d.isAfter(wTo) && (s.until() == null || !d.isAfter(s.until())); d = d.plusDays(s.everyDays())) {
                expandedChecks++; if (!s.cancelled().contains(d)) shown++;
            }
        }
        System.out.printf("one week for user %d (%d series): expand on read = %d series rows read, %d dates generated, %d occurrences shown; stored rows = an index range read of %d rows%n%n",
                u0, maxSeries, seriesScanned, expandedChecks, shown, shown);

        // editing "this and all following" on a daily series that started 400 days ago with no end
        Series daily = new Series(-1, today.minusDays(400), null, 1, Set.of());
        long future = 0; for (LocalDate d = today; !d.isAfter(today.plusDays(horizonDays)); d = d.plusDays(1)) future++;
        System.out.println("change the time of a daily stand-up 'from today on' (started 400 days ago, no end):");
        System.out.printf("  stored occurrences: update %,d future rows (and insert more as the horizon moves)%n", future);
        System.out.printf("  stored rule: end the old series yesterday (1 update) and insert a new series from today (1 insert); past occurrences untouched%n");
        System.out.printf("  open-ended series can never be stored completely: a nightly job must add a day's worth of rows for %,d series%n", infinite);
    }
}
```

Real output (JDK 21):

```text
2,000 users: 4,979 recurring series (2,934 with no end date) and 39,744 single events
rows if every occurrence is stored (past ones too, open-ended series up to 730 days ahead): 1,488,663 occurrence rows + 39,744 singles
rows if rules are stored: 4,979 series + 7,277 exception rows + 39,744 singles (121x fewer rows for the recurring part)

one week for user 4 (5 series): expand on read = 5 series rows read, 17 dates generated, 16 occurrences shown; stored rows = an index range read of 16 rows

change the time of a daily stand-up 'from today on' (started 400 days ago, no end):
  stored occurrences: update 731 future rows (and insert more as the horizon moves)
  stored rule: end the old series yesterday (1 update) and insert a new series from today (1 insert); past occurrences untouched
  open-ended series can never be stored completely: a nightly job must add a day's worth of rows for 2,934 series
```

- **Rows:** storing every occurrence (past ones and two years ahead) took 121 times as many rows for the recurring part as storing rules plus exceptions.
- **Reading a week:** expanding cost reading the user's 5 series rows and generating 17 dates (16 shown, 1 cancelled), cheap. The stored-occurrence version reads the same 16 rows from an index. Both are fast for one person; expansion moves the cost to CPU, which caches well.
- **Editing "from today on":** with stored occurrences, 731 future rows change (and keep changing as the horizon moves). With rules, the old series ends yesterday and a new one starts today: two writes.
- **Open-ended series** (2,934 here) can never be stored completely; a job must keep extending them.
- **The usual hybrid, as I know it:** the truth is rules plus exceptions; derived stores (busy cache, the next reminder, search) hold expanded occurrences for a limited window, rebuilt when the series changes.

## 10. Deep dive: free/busy and finding a time
> **In one line:** merge everyone's busy intervals and walk the gaps; expect few common slots, so search several days and rank partial matches.
>
> **Picture:** laying the guests' planner columns on top of each other and looking for a gap that goes through all of them.

```java
import java.time.*; import java.util.*;

// Finding a meeting time: common free slots across attendees, two algorithms, and what time zones do to working hours.
public class FreeBusy {
    // busy intervals [start, end) in minutes; merge them, then walk the gaps inside [from, to)
    static int firstSlotSweep(List<int[]> busy, int from, int to, int len) {
        List<int[]> b = new ArrayList<>(busy); b.sort(Comparator.comparingInt(x -> x[0]));
        int t = from;
        for (int[] x : b) { if (x[0] - t >= len && t + len <= to) return t; t = Math.max(t, x[1]); if (t >= to) break; }
        return to - t >= len ? t : -1;
    }
    // one bit per minute: mark busy minutes, then scan for a free run
    static int firstSlotBitmap(List<int[]> busy, int from, int to, int len) {
        BitSet used = new BitSet(); for (int[] x : busy) used.set(x[0], x[1]);
        int run = 0;
        for (int m = from; m < to; m++) { run = used.get(m) ? 0 : run + 1; if (run == len) return m - len + 1; }
        return -1;
    }

    public static void main(String[] a) {
        Random r = new Random(45); int days = 10_000;
        System.out.println("a working day 09:00-17:00 in 30-minute blocks; each block busy with probability p, independently");
        System.out.println("share of days with at least one common free hour (two free blocks in a row), " + String.format("%,d", days) + " simulated days:");
        System.out.print("  attendees:");
        int[] counts = {2, 3, 5, 8, 10, 15, 20};
        for (int n : counts) System.out.printf("%7d", n);
        System.out.println();
        int mismatches = 0;
        for (double p : new double[]{0.3, 0.5}) {
            System.out.printf("  p = %.1f:  ", p);
            for (int n : counts) {
                int ok = 0;
                for (int d = 0; d < days; d++) {
                    List<int[]> busy = new ArrayList<>();
                    for (int i = 0; i < n; i++) for (int blk = 0; blk < 16; blk++) if (r.nextDouble() < p) busy.add(new int[]{540 + 30 * blk, 570 + 30 * blk});
                    int s1 = firstSlotSweep(busy, 540, 1020, 60), s2 = firstSlotBitmap(busy, 540, 1020, 60);
                    if (s1 != s2) mismatches++;
                    if (s1 >= 0) ok++;
                }
                System.out.printf("%6.1f%%", 100.0 * ok / days);
            }
            System.out.println();
        }
        System.out.println("sweep and bitmap disagreed on " + mismatches + " days");
        System.out.println();

        System.out.println("working hours 09:00-17:00 local, overlap on Mon 12 Jan and Mon 16 Mar 2026 (UTC):");
        String[] zones = {"America/Los_Angeles", "America/New_York", "Europe/London", "Asia/Kolkata", "Asia/Tokyo"};
        for (LocalDate day : List.of(LocalDate.of(2026, 1, 12), LocalDate.of(2026, 3, 16))) {
            System.out.println("  " + day + ":");
            for (int i = 0; i < zones.length; i++) for (int j = i + 1; j < zones.length; j++) {
                Instant s1 = ZonedDateTime.of(day, LocalTime.of(9, 0), ZoneId.of(zones[i])).toInstant(), e1 = s1.plus(Duration.ofHours(8));
                Instant s2 = ZonedDateTime.of(day, LocalTime.of(9, 0), ZoneId.of(zones[j])).toInstant(), e2 = s2.plus(Duration.ofHours(8));
                long overlap = Math.max(0, Duration.between(s1.isAfter(s2) ? s1 : s2, e1.isBefore(e2) ? e1 : e2).toMinutes());
                if (i == 1 || j == 3) System.out.printf("    %-20s + %-15s %4.1f h%n", zones[i], zones[j], overlap / 60.0);
            }
        }
    }
}
```

Real output (JDK 21):

```text
a working day 09:00-17:00 in 30-minute blocks; each block busy with probability p, independently
share of days with at least one common free hour (two free blocks in a row), 10,000 simulated days:
  attendees:      2      3      5      8     10     15     20
  p = 0.3:    95.5%  78.4%  31.4%   4.9%   1.1%   0.0%   0.0%
  p = 0.5:    55.2%  19.0%   1.5%   0.0%   0.0%   0.0%   0.0%
sweep and bitmap disagreed on 0 days

working hours 09:00-17:00 local, overlap on Mon 12 Jan and Mon 16 Mar 2026 (UTC):
  2026-01-12:
    America/Los_Angeles  + Asia/Kolkata     0.0 h
    America/New_York     + Europe/London    3.0 h
    America/New_York     + Asia/Kolkata     0.0 h
    America/New_York     + Asia/Tokyo       0.0 h
    Europe/London        + Asia/Kolkata     2.5 h
  2026-03-16:
    America/Los_Angeles  + Asia/Kolkata     0.0 h
    America/New_York     + Europe/London    4.0 h
    America/New_York     + Asia/Kolkata     0.0 h
    America/New_York     + Asia/Tokyo       0.0 h
    Europe/London        + Asia/Kolkata     2.5 h
```

- **Two algorithms, same answers:** sorting and merging busy intervals then walking the gaps (O(n log n) in the number of intervals) and a bitmap of busy minutes (O(minutes)) agreed on every one of 140,000 simulated days. The sweep wins for long ranges; the bitmap is simple for one day.
- **Common time disappears fast:** at 50% busy, 2 people share a free hour on 55.2% of days, 3 on 19.0%, 5 on 1.5%. At 30% busy, 5 people still manage 31.4%, 10 only 1.1%. Real calendars are correlated (lunch, team meetings), so the real numbers differ, but the lesson holds: search a week, offer "4 of 5 can attend" options, and let people mark optional guests.
- **Time zones shrink the window:** working hours 09:00–17:00 in New York and India never overlap; London overlaps New York by 3 hours in January, and by 4 hours on 16 March 2026, because the US changes its clocks three weeks before the UK.
- **At scale:** the busy cache per user per day (derived from expansions) makes a 10-person query 10 small reads; rooms are just calendars with busy intervals.

## 11. Deep dive: reminders on time (timed)
> **In one line:** wake exactly when the next reminder is due, and have enough senders for the burst at :50 and :20.
>
> **Picture:** a bell ringer who sleeps until the next bell, but who needs helpers when a thousand bells are due at the same second.

```java
import java.util.*; import java.util.concurrent.*;

// 20,000 reminders: 70% due at random times over 2 s, 30% due at the same instant (meetings at 10:00 sharp).
// Sending one reminder costs about 50 microseconds of CPU (building and queueing a push). How late are they?
public class ReminderLateness {
    static final int N = 20_000; static final double BURST_SHARE = 0.3; static final long BURST_AT_MS = 1_200, SEND_NS = 50_000;

    static final class R implements Delayed {
        final long dueNs; final boolean burst; long firedNs;
        R(long dueNs, boolean burst) { this.dueNs = dueNs; this.burst = burst; }
        public long getDelay(TimeUnit u) { return u.convert(dueNs - System.nanoTime(), TimeUnit.NANOSECONDS); }
        public int compareTo(Delayed o) { return Long.compare(dueNs, ((R) o).dueNs); }
    }
    static void send(R r) { long end = System.nanoTime() + SEND_NS; while (System.nanoTime() < end) { } r.firedNs = System.nanoTime(); }
    static List<R> make(long t0) {
        Random rnd = new Random(45); List<R> l = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            boolean b = rnd.nextDouble() < BURST_SHARE;
            l.add(new R(t0 + TimeUnit.MILLISECONDS.toNanos(b ? BURST_AT_MS : 200 + rnd.nextInt(2000)) + (b ? 0 : rnd.nextInt(1_000_000)), b));
        }
        return l;
    }
    static String stats(List<R> l, boolean burst) {
        double[] late = l.stream().filter(r -> r.burst == burst).mapToDouble(r -> (r.firedNs - r.dueNs) / 1e6).sorted().toArray();
        return String.format("median %6.1f ms, p99 %6.1f ms, max %6.1f ms", late[late.length / 2], late[(int) (late.length * 0.99)], late[late.length - 1]);
    }
    static void report(String name, List<R> l) { System.out.printf("  %-30s spread out: %s | burst: %s%n", name, stats(l, false), stats(l, true)); }

    static void poll(long everyMs) throws Exception {                            // every N ms: "SELECT ... WHERE due <= now ORDER BY due"
        long t0 = System.nanoTime() + 50_000_000; List<R> all = make(t0); all.sort(Comparator.comparingLong(r -> r.dueNs));
        int next = 0; long tick = t0;
        while (next < all.size()) {
            tick += everyMs * 1_000_000; long sleep = tick - System.nanoTime(); if (sleep > 0) Thread.sleep(sleep / 1_000_000, (int) (sleep % 1_000_000));
            long now = System.nanoTime();
            while (next < all.size() && all.get(next).dueNs <= now) send(all.get(next++));
        }
        report("poll every " + everyMs + " ms, one sender", all);
    }
    static void delayQueue(int senders) throws Exception {                      // one thread waits for exactly the next due reminder
        long t0 = System.nanoTime() + 50_000_000; List<R> all = make(t0); DelayQueue<R> q = new DelayQueue<>(all);
        ExecutorService pool = senders > 0 ? Executors.newFixedThreadPool(senders) : null; CountDownLatch done = new CountDownLatch(N);
        for (int i = 0; i < N; i++) { R r = q.take(); if (pool == null) { send(r); done.countDown(); } else pool.execute(() -> { send(r); done.countDown(); }); }
        done.await(); if (pool != null) pool.shutdown();
        report(senders == 0 ? "DelayQueue, the taker sends" : "DelayQueue, " + senders + " sender threads", all);
    }

    public static void main(String[] a) throws Exception {
        System.out.printf("%,d reminders, %.0f%% of them due at the same instant; about %d us of CPU per send, %d cores:%n", N, BURST_SHARE * 100, SEND_NS / 1000, Runtime.getRuntime().availableProcessors());
        poll(500);
        poll(50);
        delayQueue(0);
        delayQueue(4);
    }
}
```

Real output (JDK 21):

```text
20,000 reminders, 30% of them due at the same instant; about 50 us of CPU per send, 8 cores:
  poll every 500 ms, one sender  spread out: median  387.5 ms, p99  659.6 ms, max  672.0 ms | burst: median  521.0 ms, p99  668.8 ms, max  671.9 ms
  poll every 50 ms, one sender   spread out: median   37.5 ms, p99  305.0 ms, max  317.4 ms | burst: median  166.7 ms, p99  314.3 ms, max  317.3 ms
  DelayQueue, the taker sends    spread out: median    0.1 ms, p99  292.3 ms, max  304.6 ms | burst: median  153.1 ms, p99  301.5 ms, max  304.5 ms
  DelayQueue, 4 sender threads   spread out: median    0.1 ms, p99   58.8 ms, max   76.3 ms | burst: median   38.2 ms, p99   75.5 ms, max   76.3 ms
```

Over 7 runs:

| Design | Spread-out: median | Spread-out: p99 | Burst: median | Burst: max |
|---|---|---|---|---|
| Poll every 500 ms, one sender | 386.8–387.5 ms | 657.6–660.6 ms | 519.0–522.2 ms | 669.8–672.9 ms |
| Poll every 50 ms, one sender | 37.5–37.7 ms | 305.0–308.0 ms | 166.7–169.0 ms | 317.3–320.2 ms |
| `DelayQueue`, the taker sends | 0.1 ms | 289.8–292.3 ms | 151.1–153.1 ms | 302.0–304.5 ms |
| `DelayQueue`, 4 sender threads | 0.1 ms | 58.7–59.6 ms | 38.2–38.8 ms | 76.3–77.1 ms |

- **Polling adds half the interval on average,** plus the time to send each batch: about 3,500 reminders fall due in each 500 ms window, and sending them takes about 175 ms on one thread. That's why the 500 ms poller's median was about 387 ms.
- **A `DelayQueue` wakes when the next reminder is due,** so spread-out reminders went out 0.1 ms late at the median.
- **The burst is a throughput problem:** about 6,000 sends × 50 µs ≈ 300 ms on one thread, whatever the timer. Four sender threads on this 8-core box cut the worst case to about a quarter. The spread-out reminders' p99 is high in every design because the ones due just after the burst wait behind it.
- **At real scale** (§4: millions in one second), split the reminders by shard and time bucket across many workers, pre-load the next minute's reminders into memory, and start sending a little early: "10 minutes before" doesn't have to be 10:00.000 minutes before.
- **Exactly once?** A worker that crashes after sending but before marking will send again on restart: mark first and risk a lost reminder, or send first and risk a duplicate (backend [Day 48](../backend/day-48-webhooks.md), the outbox). Most teams prefer a rare duplicate, as I know it.

## 12. Invitations, fan-out and sync
> **In one line:** the organiser's write is the truth; guests' copies and devices catch up from the change stream.
>
> **Picture:** the master card is written once; clerks copy it into each guest's column and phone the guests' assistants.

- **Fan-out on write** for guests' calendars (`calendar_ev` rows), because reads dominate and each guest's view should be one range scan. A 5,000-person all-hands is the hot case: fan out asynchronously, and show "updating" until done.
- **RSVPs** are writes to the `attendee` row; the organiser's view counts them.
- **Sync:** each calendar has a change log with increasing sequence numbers; a device sends its sync token (the last sequence it saw) and gets the changes since. If the token is too old (the log was trimmed), the device does a full re-sync. Push notifications say only "something changed".
- **External calendars:** invitations to other providers go as iCalendar emails, as I know it; their answers come back the same way.

## 13. Concurrency: edits and double booking
> **In one line:** versions on every event, and a uniqueness rule for rooms.
>
> **Picture:** a card with a version number in the corner, and a room column where two cards can't overlap.

- **Lost updates:** two people edit the same event; each sends `If-Match: <version>`; the second gets 412 and must reload. Merge field by field if you want (title from one, time from the other).
- **Rooms:** booking must check "no overlapping accepted booking for this room" atomically. In PostgreSQL, as I know it, an exclusion constraint on `(room_id, time range)` does it; otherwise lock the room's row while checking, or book per time slot with a unique key, as in [Day 42](day-42-hotel-reservation-system.md). Not run here.
- **Repeating room bookings:** check every occurrence in the window (expand the rule), and report which occurrences conflict.

## 14. Failures
> **In one line:** what breaks, and what the user sees.
>
> **Picture:** the planner's emergency card.

| Failure | Effect | Handling |
|---|---|---|
| Event shard down | its users can't write; guests still read their copies | replicas; fail over; reads from followers |
| Fan-out workers behind | guests see changes late | queue lag alarm; prioritise small fan-outs |
| Reminder worker crash | reminders for its buckets late or duplicated | leases on buckets; another worker takes over; send-then-mark |
| Time-zone database out of date | events in a changed zone off by an hour | update the zone data everywhere at once; re-plan reminders |
| Push service slow | reminders late on phones | email or in-app fallback; don't block senders |
| Busy cache stale | a suggested time is actually busy | rebuild on change; re-check before booking |

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the five programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `ZoneId`, `ZonedDateTime` | a place's time rules; a local time in a zone | §8 |
| `LocalDate`, `LocalTime`, `LocalDateTime` | dates and times without a zone | event start, all-day dates |
| `Instant`, `Duration` | a moment in UTC; an exact length of time | the UTC-stored series; overlaps |
| `plusWeeks`, `plusMonths` | calendar arithmetic in local time | weekly series; the monthly clamp |
| `ZoneRules.getValidOffsets` | offsets valid at a local time: 0 in a gap, 2 in an overlap | DST gaps and overlaps |
| `withLaterOffsetAtOverlap` | picks the later of two offsets | the second 01:30 |
| `YearMonth.isValidDay` | whether a month has day 31 | RFC 5545-style skipping |
| `BitSet` | one bit per minute | the bitmap free/busy |
| `DelayQueue`, `Delayed` | a queue that releases items when due | the reminder timer |
| `Executors.newFixedThreadPool` | sender threads | the burst |
| `CountDownLatch` | waits until all reminders are sent | §11 |

## 16. Common mistakes
> **In one line:** each of these has made someone miss a meeting.
>
> **Picture:** the planner's incident board.

1. Storing repeating events as UTC instants (§8: wrong for 34 of 52 weeks).
2. Storing an offset (`-05:00`) instead of a zone id.
3. Treating all-day events as midnight UTC (they show on the wrong day west of London).
4. Chaining `plusMonths(1)` for monthly rules (§8: stuck on the 28th).
5. Storing every occurrence of open-ended series (§9).
6. Editing "this and following" by updating hundreds of rows, or by changing the past.
7. Free/busy without time zones or working hours (§10: New York and India never overlap).
8. Polling for reminders every minute; or one sender for the :50 burst (§11).
9. Fanning out a 5,000-guest event synchronously in the request.
10. No version check on edits; no atomic room check.
11. Forgetting to re-plan reminders when an event moves or the zone rules change.

## 17. Every-corner checklist
> **In one line:** go through this before the design review.
>
> **Picture:** the pre-flight card.

- [ ] Event time stored as local + zone id; all-day as dates; floating times supported if needed.
- [ ] DST gap and overlap rules written down and shared by every service.
- [ ] Recurrence as RRULE + exceptions; "this", "following" and "all" edits defined.
- [ ] Expansion with a horizon for derived stores; open-ended series handled.
- [ ] Free/busy across zones, working hours, optional guests, rooms.
- [ ] Reminders: next-only storage, exact wake-up, burst capacity, send-then-mark.
- [ ] Fan-out async with progress; sync tokens with full re-sync.
- [ ] Versions on edits; atomic room booking.
- [ ] Time-zone database updates rolled out everywhere.
- [ ] Tests that cross DST changes in several zones and the 29th–31st of months.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **How do you store an event's time?** Local start and end plus a zone id; compute UTC for each occurrence with the zone's rules.
2. **Why not UTC?** A repeating meeting must stay at 09:00 local across daylight saving; UTC + 7 days doesn't (§8).
3. **How do you store repeating events?** The rule and exceptions; expand on read with caching; materialise a window for reminders and free/busy.
4. **Edit "this and following"?** End the series before that date and start a new series; move exceptions after the split to the new series.
5. **Find a time for 8 people?** Busy intervals from each person's cache, merge, walk gaps within everyone's working hours; search several days; rank options by attendance.
6. **Reminders at scale?** Store the next reminder per series; partition by time bucket and shard; workers pre-load the next minute and send with many threads; send slightly early.
7. **Prevent room double booking?** An atomic overlap check: an exclusion constraint, a row lock on the room, or per-slot unique keys.
8. **How do phones sync?** A change log per calendar and a sync token; push "changed"; the phone pulls the delta; full re-sync if the token is too old.
9. **Big meetings?** Asynchronous fan-out; guests' views show it once fan-out reaches them; RSVPs counted separately.
10. **What changes when a country abolishes daylight saving?** Update the zone database everywhere; local + zone events follow automatically; re-plan reminders for affected zones.

## 19. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the support phone.

1. **"Since Sunday my weekly meeting shows an hour late."** The series is stored in UTC; daylight saving started (§8).
2. **"Birthdays show a day early for users in California."** All-day events stored as midnight UTC.
3. **"A monthly bill reminder on the 31st now comes on the 28th."** Chained `plusMonths` (§8).
4. **"At 09:50 reminders arrive two minutes late."** The burst exceeds sender capacity (§11); add senders, pre-load, send early.
5. **"Two teams booked the same room."** No atomic overlap check (§13).
6. **"The phone shows a deleted meeting."** Sync token older than the change log; force a full re-sync.
7. **"The suggested time is busy for one guest."** Stale busy cache, or that guest's zone or working hours were ignored (§10).
8. **"After editing one occurrence, the whole series moved."** The edit scope wasn't passed (`scope=this`), or exceptions are keyed by the new time instead of the original.

## 20. Practice tasks
> **In one line:** do the problems.
>
> **Picture:** the training ground.

**Practice:** [Day 45 practice problems](day-45-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the card in your pocket.

- Local time + zone id; all-day = dates; agree on DST gap/overlap rules.
- Rules + exceptions are the truth; expand on read; materialise a window for reminders and free/busy.
- "This and following" = split the series.
- Free/busy: merge, walk gaps, mind zones and working hours; common time is rare, so rank options.
- Reminders: next-only, exact wake-up, many senders for :50, send early, send-then-mark.
- Fan-out async; sync tokens; versions on edits; atomic room booking.
