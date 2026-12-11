# Day 39: Design a Calendar with Recurring Events (like Google Calendar: single and recurring events with DAILY, WEEKLY and MONTHLY rules, INTERVAL, BYDAY, COUNT or UNTIL; time zones, so a 09:00 New York meeting stays at 09:00 when daylight saving moves it from 14:00 to 13:00 UTC; the 31st skipping short months; cancelling or moving one occurrence; "this and following" edits that split a series; guests and RSVPs; agenda, free/busy and conflicts; a day-by-day model on 2,000 random runs; 8 threads double-booking a room 939–30,171 times a round with check-then-put; and 8 mutants)

**Goal:** design the core of a calendar the way LLD rounds ask for it ("design Google Calendar", "design a meeting scheduler with recurring meetings"): a **series** that stores a rule instead of every occurrence, **expansion** of that rule into occurrences for any window, **exceptions** (one occurrence cancelled or moved), **splits** for "this and following", and **people**: organizer, guests, RSVPs, free/busy. Proved with 12 tests (including 2,000 random runs against a model that tries every single day) and 8 mutants.

**Run:** `java CalendarLld.java` on JDK 21 (a second or two, mostly the random runs; the time varies by machine). **Practice set:** [Day 39 practice problems](day-39-practice-problems.md). Related: [Day 22 meeting room scheduler](day-22-meeting-room-scheduler.md) (booking intervals), [Day 26 job scheduler](day-26-job-scheduler.md) (time-driven rules), [Day 31 hotel reservation](day-31-hotel-reservation-system.md) (availability over dates) and [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). Nothing depends on the real clock, so every run is the same. Time zones and daylight-saving dates come from the JDK's own time-zone data (`java.time`), so the 8 March 2026 change in New York is the JDK's rule, as shipped with 21.0.13.1. The `RoomRace` program in §10 was run too; its counts **change every run**. The recurrence rules follow the ideas of iCalendar (RFC 5545) **as I know them, simplified**: no BYSETPOS, no "last Friday of the month", no hourly rules.

**Two things learned while building it:**
- **My first random test failed on the real design, and the bug was in the test.** It tried to start a monthly series on "30 February" and `LocalDate.of` threw. The generator now starts monthly series on the 29th–31st of January or March only. After that fix, 2,000 random runs matched the model.
- **Every mutant was caught by the random runs alone**, not only by the hand-written tests: from 22 runs of 2,000 (`TouchingConflicts`, which only shows when a meeting ends exactly at the edge of the asked window) to 610 (`NoDst`). Each mutant also failed at least one hand-written test.

---

## 1. Words you need today
> **In one line:** the vocabulary of calendars.
>
> **Picture:** a paper diary where you wrote "gym every Monday" once at the front instead of on every page.

| Word | Meaning |
|---|---|
| Event / series | what the user created: title, start, duration, zone, guests and maybe a rule |
| Occurrence (instance) | one concrete time the event happens |
| Recurrence rule (RRULE) | how a series repeats: FREQ (DAILY, WEEKLY, MONTHLY), INTERVAL (every N), BYDAY (which weekdays), and an end: COUNT or UNTIL |
| Expansion | turning a rule into the occurrences inside a time window |
| Original start | an occurrence's planned start; its permanent key, even after it is moved |
| Exception (EXDATE) | one occurrence cancelled |
| Override | one occurrence moved (or changed), keyed by its original start |
| "This and following" | an edit from one occurrence onward: the old series ends just before it and a new series starts there |
| Time zone (`ZoneId`) | a region's rules, like `America/New_York`, including daylight saving |
| Offset | the difference from UTC at one moment: −05:00 in New York winter, −04:00 in summer |
| DST gap / overlap | the hour skipped in spring (02:00–03:00 doesn't exist) / the hour repeated in autumn |
| Wall-clock time | the local time on the clock on the wall: what a recurring meeting keeps |
| RSVP | a guest's answer: NEEDS_ACTION, ACCEPTED, TENTATIVE, DECLINED |
| Free/busy | the time blocks someone is busy, without the details |
| Conflict | a proposed time overlapping a busy occurrence |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the settings page of a calendar app.

**Functional:**
- Create single and recurring events: DAILY, WEEKLY (with BYDAY), MONTHLY (by day of month), every N, ending by COUNT, by UNTIL (inclusive) or never.
- Each event has a time zone; occurrences keep their **local** time across daylight-saving changes.
- Cancel one occurrence; move one occurrence; edit "this and following" (split); cancelling a moved occurrence removes it.
- Organizer and guests; guests answer with an RSVP.
- Agenda for a user and a window; free/busy (declined invites are free); conflicts for a proposed slot (back-to-back is fine).
- Clear errors for impossible rules and edits.

**Non-functional:** an infinite series must be stored in constant space; expansion only for the asked window; same answers whatever order the data was added in; booking a shared room must be safe with many threads.

**Out of scope (say so):** sending invites by email, reminders and notifications, the full RFC 5545 grammar (BYSETPOS, BYMONTHDAY lists, "last Friday"), hourly rules, sync protocols (CalDAV, as I know it), room-finding suggestions and permissions.

## 3. Entities and responsibilities
> **In one line:** one `Series` per created event holding its rule and its exceptions, and a `Calendar` that expands them and answers queries, with each rule a hook.
>
> **Picture:** the front page of the diary (the rules) and a helper who reads it to fill any week you ask about.

| Class / method | Responsibility |
|---|---|
| `Rule` (record) | freq, interval, BYDAY, COUNT or UNTIL; immutable; `withEnd` makes the changed copy for a split |
| `Series` | id, organizer, title, local start, zone, duration, rule, cancelled originals, moved originals → new start, guests with RSVPs |
| `Occ` (record) | one occurrence in an answer: id, title, zoned start and end, original start, the viewer's RSVP |
| `Calendar.create` | validates and stores a series |
| `candidates(series, lastDate)` | the rule's planned starts up to a date, with COUNT and UNTIL applied |
| `cancelOccurrence`, `moveOccurrence`, `splitFrom`, `rsvp` | the edits, each checking that the occurrence exists |
| `agenda`, `freeBusy`, `conflicts` | the queries |
| rule hooks (`place`, `monthDay`, `cancelledCountTowardCount`, `untilInclusive`, `overlaps`, `busy`, `oldPartEnds`, `moveHidesOriginal`) | one rule each, so a variant (or a mutant) changes exactly one |
| `Model` | a separate implementation that tests every day one by one and keeps splits as segments of one series |

## 4. Class diagram and the data flow
> **In one line:** the calendar owns series; a query walks each series, expands its rule, removes and moves exceptions, then filters and sorts.
>
> **Picture:** a recipe card (the rule) turned into a list of dinners for next week.

```text
Calendar 1 ──── * Series ──── 1 Rule (record)
                   │  ├── Set<LocalDateTime>  cancelled (original starts)
                   │  ├── Map<LocalDateTime, LocalDateTime> moved (original -> new local start)
                   │  └── Map<String, Rsvp>   guests
agenda(user, from, to):
   for each Series the user is in
     candidates(series, last local date of the window + 1)   <- rule, COUNT, UNTIL
     minus cancelled, minus moved originals; plus moved ones at their new times
     place each local start in the series' zone -> ZonedDateTime
   keep those overlapping [from, to); sort by instant, id, original
```

## 5. APIs
> **In one line:** a small set of calls with clear errors.
>
> **Picture:** the buttons in the calendar app.

| Call | Returns / throws |
|---|---|
| `create(organizer, title, localStart, zone, duration, rule, guests...)` | the new id `S1`, `S2`, …; `IllegalArgumentException` for interval < 1, COUNT with UNTIL, BYDAY without WEEKLY, a start not on a BYDAY day, UNTIL before the start, a duration outside 1 min–24 h |
| `cancelOccurrence(id, originalStart)` | throws if it isn't an occurrence (including a second cancel) |
| `moveOccurrence(id, originalStart, newLocalStart)` | moving again is allowed; the key stays the original start |
| `splitFrom(id, originalStart, newTitle)` | the new series id; refuses the first occurrence ("edit the whole series instead") |
| `rsvp(id, user, answer)` | throws for someone not invited |
| `agenda(user, fromInstant, toInstant)` | occurrences overlapping the window, sorted |
| `freeBusy(user, from, to)` | merged busy blocks as `start/end` instants; declined invites left out |
| `conflicts(user, zonedStart, zonedEnd)` | busy occurrences overlapping the proposal |

## 6. The key design decisions
> **In one line:** store rules, not occurrences; key exceptions by original start; keep local time plus zone; split instead of rewriting history.
>
> **Picture:** the diary's front page with notes like "not on 11 March" and "9 March moved to 10:00".

1. **Store the rule, expand on demand.** A daily meeting with no end would be infinite as rows; one rule is a few bytes. Expansion only covers the asked window. Real systems often also cache the expanded instances for a time range for fast queries, as I know them.
2. **Local start + zone, not a UTC instant.** "Every Monday at 09:00 New York" is a wall-clock promise. Adding 7 days of exact time to a UTC instant drifts an hour at DST (the `NoDst` mutant, caught by 610 random runs). Store the zone **id** (`America/New_York`), not an offset (`-05:00`), because the offset changes.
3. **Exceptions keyed by the original start.** Moving 9 March to 10:00 keeps the key "9 March 09:00", so cancelling it later, or a split, still finds it. That's how iCalendar's RECURRENCE-ID works, as I know it.
4. **COUNT counts cancelled occurrences too.** "5 classes" stays 5 planned dates; cancelling one leaves 4, it doesn't add a sixth. RFC 5545 works this way, as I know it (EXDATE removes after the rule is expanded).
5. **UNTIL is inclusive**, and a series takes either COUNT or UNTIL, never both.
6. **The 31st skips short months** rather than moving to the 30th, as RFC 5545 does with invalid dates, as I know it. Some apps instead offer "last day of the month" as a separate rule.
7. **"This and following" splits the series:** the old one gets UNTIL = the day before; the new one starts at that occurrence, with the remaining COUNT and the exceptions after it. History (past meetings and their notes) is untouched.
8. **A declined invite is free; tentative is busy** (a common choice; say yours).
9. **Back-to-back isn't a conflict:** intervals are half-open, `[start, end)`.
10. **A DST-gap time moves forward:** an event at 02:30 on the night clocks jump to 03:00 is shown at 03:30, which is what `LocalDateTime.atZone` does. Say which rule you pick; some apps move it to 03:00.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working calendar.

```java
import java.time.*; import java.time.temporal.TemporalAdjusters; import java.util.*; import java.util.concurrent.Callable; import java.util.function.Supplier;

// A calendar with recurring events: DAILY/WEEKLY/MONTHLY rules with INTERVAL, BYDAY, COUNT or UNTIL; time zones and daylight saving;
// cancelling or moving one occurrence; "this and following" splits; guests with RSVPs; agenda, free/busy and conflicts.
public class CalendarLld {
    enum Freq { NONE, DAILY, WEEKLY, MONTHLY }
    enum Rsvp { NEEDS_ACTION, ACCEPTED, TENTATIVE, DECLINED }
    record Rule(Freq freq, int interval, Set<DayOfWeek> byDay, Integer count, LocalDate until) {
        static Rule once() { return new Rule(Freq.NONE, 1, Set.of(), null, null); }
        Rule withEnd(Integer c, LocalDate u) { return new Rule(freq, interval, byDay, c, u); }
    }
    record Occ(String id, String title, ZonedDateTime start, ZonedDateTime end, LocalDateTime original, Rsvp rsvp) {
        public String toString() { return start.toOffsetDateTime() + " " + id + " '" + title + "' " + Duration.between(start, end).toMinutes() + "m" + (rsvp == null ? " (organizer)" : " " + rsvp); }
    }
    static final class Series {                                               // one recurring (or single) event
        final String id, organizer; final String title; final LocalDateTime start; final ZoneId zone; final Duration dur; Rule rule;
        final Set<LocalDateTime> cancelled = new TreeSet<>(); final Map<LocalDateTime, LocalDateTime> moved = new TreeMap<>();   // original start -> new local start
        final Map<String, Rsvp> guests = new TreeMap<>();
        Series(String id, String organizer, String title, LocalDateTime start, ZoneId zone, Duration dur, Rule rule) { this.id = id; this.organizer = organizer; this.title = title; this.start = start; this.zone = zone; this.dur = dur; this.rule = rule; }
        boolean involves(String user) { return organizer.equals(user) || guests.containsKey(user); }
    }

    static class Calendar {
        final Map<String, Series> all = new LinkedHashMap<>(); int nextId = 1;
        // ---- the rules a mutant may break ----
        ZonedDateTime place(Series s, LocalDateTime local) { return local.atZone(s.zone); }          // wall-clock time in the event's zone
        LocalDate monthDay(YearMonth ym, int dom) { return ym.isValidDay(dom) ? ym.atDay(dom) : null; }   // the 31st skips short months
        boolean cancelledCountTowardCount() { return true; }                                        // COUNT counts cancelled occurrences too
        boolean untilInclusive() { return true; }
        boolean overlaps(Instant a0, Instant a1, Instant b0, Instant b1) { return a0.isBefore(b1) && b0.isBefore(a1); }   // back-to-back is fine
        boolean busy(Rsvp r) { return r != Rsvp.DECLINED; }
        LocalDate oldPartEnds(LocalDateTime cut) { return cut.toLocalDate().minusDays(1); }
        boolean moveHidesOriginal() { return true; }

        String create(String organizer, String title, LocalDateTime start, ZoneId zone, Duration dur, Rule rule, String... guests) {
            if (dur.isZero() || dur.isNegative() || dur.compareTo(Duration.ofHours(24)) >= 0) throw new IllegalArgumentException("duration must be between 1 minute and 24 hours");
            if (rule.interval() < 1) throw new IllegalArgumentException("interval must be at least 1");
            if (rule.count() != null && rule.until() != null) throw new IllegalArgumentException("use COUNT or UNTIL, not both");
            if (rule.count() != null && rule.count() < 1) throw new IllegalArgumentException("count must be at least 1");
            if (!rule.byDay().isEmpty() && rule.freq() != Freq.WEEKLY) throw new IllegalArgumentException("BYDAY needs WEEKLY");
            if (rule.freq() == Freq.WEEKLY && !rule.byDay().isEmpty() && !rule.byDay().contains(start.getDayOfWeek())) throw new IllegalArgumentException("the first occurrence must be on one of the BYDAY days");
            if (rule.until() != null && rule.until().isBefore(start.toLocalDate())) throw new IllegalArgumentException("UNTIL is before the start");
            Series s = new Series("S" + nextId++, organizer, title, start, zone, dur, rule);
            for (String g : guests) if (!g.equals(organizer)) s.guests.put(g, Rsvp.NEEDS_ACTION);
            all.put(s.id, s); return s.id;
        }
        Series get(String id) { Series s = all.get(id); if (s == null) throw new NoSuchElementException("no event " + id); return s; }

        // every candidate start up to `last` (local date), in order, cancelled ones included; COUNT and UNTIL applied
        List<LocalDateTime> candidates(Series s, LocalDate last) {
            Rule r = s.rule; LocalDate d0 = s.start.toLocalDate(); LocalTime t = s.start.toLocalTime(); List<LocalDate> dates = new ArrayList<>();
            LocalDate bound = last;
            if (r.until() != null) { LocalDate u = untilInclusive() ? r.until() : r.until().minusDays(1); if (u.isBefore(bound)) bound = u; }
            switch (r.freq()) {
                case NONE -> { if (!d0.isAfter(bound)) dates.add(d0); }
                case DAILY -> { for (LocalDate d = d0; !d.isAfter(bound); d = d.plusDays(r.interval())) dates.add(d); }
                case WEEKLY -> {
                    List<DayOfWeek> days = r.byDay().isEmpty() ? List.of(d0.getDayOfWeek()) : r.byDay().stream().sorted().toList();
                    for (LocalDate w = d0.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); !w.isAfter(bound); w = w.plusWeeks(r.interval()))
                        for (DayOfWeek dw : days) { LocalDate d = w.plusDays(dw.getValue() - 1); if (!d.isBefore(d0) && !d.isAfter(bound)) dates.add(d); }
                }
                case MONTHLY -> {
                    for (YearMonth ym = YearMonth.from(d0); !ym.atDay(1).isAfter(bound); ym = ym.plusMonths(r.interval())) {
                        LocalDate d = monthDay(ym, d0.getDayOfMonth()); if (d != null && !d.isBefore(d0) && !d.isAfter(bound)) dates.add(d);
                    }
                }
            }
            List<LocalDateTime> out = new ArrayList<>(); int counted = 0;
            for (LocalDate d : dates) {
                LocalDateTime ldt = d.atTime(t);
                if (r.count() != null && counted >= r.count()) break;
                if (cancelledCountTowardCount() || !s.cancelled.contains(ldt)) counted++;
                out.add(ldt);
            }
            return out;
        }
        boolean isOccurrence(Series s, LocalDateTime orig) { return s.moved.containsKey(orig) || (!s.cancelled.contains(orig) && candidates(s, orig.toLocalDate()).contains(orig)); }
        void requireOccurrence(Series s, LocalDateTime orig) { if (!isOccurrence(s, orig)) throw new IllegalArgumentException(orig + " is not an occurrence of " + s.id); }

        void cancelOccurrence(String id, LocalDateTime orig) { Series s = get(id); requireOccurrence(s, orig); s.cancelled.add(orig); s.moved.remove(orig); }
        void moveOccurrence(String id, LocalDateTime orig, LocalDateTime to) { Series s = get(id); requireOccurrence(s, orig); s.moved.put(orig, to); }
        void rsvp(String id, String user, Rsvp r) { Series s = get(id); if (!s.guests.containsKey(user)) throw new IllegalArgumentException(user + " is not invited to " + id); s.guests.put(user, r); }
        String splitFrom(String id, LocalDateTime orig, String newTitle) {           // "this and following events"
            Series s = get(id); requireOccurrence(s, orig);
            if (orig.equals(s.start)) throw new IllegalArgumentException("splitting at the first occurrence: edit the whole series instead");
            Integer left = null;
            if (s.rule.count() != null) {
                int before = 0; for (LocalDateTime c : candidates(s, orig.toLocalDate())) if (c.isBefore(orig) && (cancelledCountTowardCount() || !s.cancelled.contains(c))) before++;
                left = s.rule.count() - before;
            }
            Series n = new Series("S" + nextId++, s.organizer, newTitle, orig, s.zone, s.dur, s.rule.withEnd(left, s.rule.until()));
            n.guests.putAll(s.guests);
            for (Iterator<LocalDateTime> it = s.cancelled.iterator(); it.hasNext(); ) { LocalDateTime c = it.next(); if (!c.isBefore(orig)) { n.cancelled.add(c); it.remove(); } }
            for (Iterator<Map.Entry<LocalDateTime, LocalDateTime>> it = s.moved.entrySet().iterator(); it.hasNext(); ) { var e = it.next(); if (!e.getKey().isBefore(orig)) { n.moved.put(e.getKey(), e.getValue()); it.remove(); } }
            s.rule = s.rule.withEnd(null, oldPartEnds(orig));
            all.put(n.id, n); return n.id;
        }
        List<Occ> agenda(String user, Instant from, Instant to) {
            List<Occ> out = new ArrayList<>();
            for (Series s : all.values()) {
                if (!s.involves(user)) continue;
                Rsvp rs = s.organizer.equals(user) ? null : s.guests.get(user);
                LocalDate last = to.atZone(s.zone).toLocalDate().plusDays(1);
                List<Occ> mine = new ArrayList<>();
                for (LocalDateTime o : candidates(s, last)) {
                    if (s.cancelled.contains(o) || (s.moved.containsKey(o) && moveHidesOriginal())) continue;
                    ZonedDateTime st = place(s, o); mine.add(new Occ(s.id, s.title, st, st.plus(s.dur), o, rs));
                }
                for (var e : s.moved.entrySet()) { ZonedDateTime st = e.getValue().atZone(s.zone); mine.add(new Occ(s.id, s.title, st, st.plus(s.dur), e.getKey(), rs)); }
                for (Occ o : mine) if (overlaps(o.start().toInstant(), o.end().toInstant(), from, to)) out.add(o);
            }
            out.sort(Comparator.comparing((Occ o) -> o.start().toInstant()).thenComparing(Occ::id).thenComparing(Occ::original));
            return out;
        }
        List<String> freeBusy(String user, Instant from, Instant to) {
            List<Instant[]> busy = new ArrayList<>();
            for (Occ o : agenda(user, from, to)) if (o.rsvp() == null || busy(o.rsvp())) busy.add(new Instant[]{o.start().toInstant(), o.end().toInstant()});
            busy.sort(Comparator.comparing(x -> x[0])); List<Instant[]> merged = new ArrayList<>();
            for (Instant[] b : busy) { if (!merged.isEmpty() && !b[0].isAfter(merged.get(merged.size() - 1)[1])) { Instant[] m = merged.get(merged.size() - 1); if (b[1].isAfter(m[1])) m[1] = b[1]; } else merged.add(b.clone()); }
            return merged.stream().map(x -> x[0] + "/" + x[1]).toList();
        }
        List<String> conflicts(String user, ZonedDateTime start, ZonedDateTime end) {
            List<String> c = new ArrayList<>();
            for (Occ o : agenda(user, start.toInstant().minus(Duration.ofDays(1)), end.toInstant().plus(Duration.ofDays(1))))
                if ((o.rsvp() == null || busy(o.rsvp())) && overlaps(o.start().toInstant(), o.end().toInstant(), start.toInstant(), end.toInstant())) c.add(o.id() + " " + o.start().toLocalTime());
            return c;
        }
    }

    // ---- an independent model: tries every single day, keeps splits as "segments" of one root series, never edits rules ----
    static final class Model {
        static final class Root { String org; LocalDateTime start; ZoneId zone; Duration dur; Rule rule; Set<LocalDateTime> cancelled = new HashSet<>(); Map<LocalDateTime, LocalDateTime> moved = new HashMap<>();
            TreeMap<LocalDateTime, Seg> segs = new TreeMap<>(); }
        static final class Seg { String id, title; Map<String, Rsvp> guests = new HashMap<>(); }
        final List<Root> roots = new ArrayList<>(); int nextId = 1; static final LocalDate HORIZON = LocalDate.of(2027, 12, 31);
        String create(String org, String title, LocalDateTime start, ZoneId zone, Duration dur, Rule rule, String... guests) {
            Root r = new Root(); r.org = org; r.start = start; r.zone = zone; r.dur = dur; r.rule = rule; Seg g = new Seg(); g.id = "S" + nextId++; g.title = title;
            for (String x : guests) if (!x.equals(org)) g.guests.put(x, Rsvp.NEEDS_ACTION);
            r.segs.put(LocalDateTime.MIN, g); roots.add(r); return g.id;
        }
        static boolean matches(Root r, LocalDate d) {
            LocalDate d0 = r.start.toLocalDate(); Rule u = r.rule; if (d.isBefore(d0)) return false;
            return switch (u.freq()) {
                case NONE -> d.equals(d0);
                case DAILY -> (d.toEpochDay() - d0.toEpochDay()) % u.interval() == 0;
                case WEEKLY -> {
                    long weeks = (d.with(DayOfWeek.MONDAY).toEpochDay() - d0.with(DayOfWeek.MONDAY).toEpochDay()) / 7;
                    yield weeks % u.interval() == 0 && (u.byDay().isEmpty() ? d.getDayOfWeek() == d0.getDayOfWeek() : u.byDay().contains(d.getDayOfWeek()));
                }
                case MONTHLY -> ((d.getYear() * 12L + d.getMonthValue()) - (d0.getYear() * 12L + d0.getMonthValue())) % u.interval() == 0 && d.getDayOfMonth() == d0.getDayOfMonth();
            };
        }
        static List<LocalDateTime> all(Root r) {                              // every real occurrence (cancelled included) up to the horizon
            List<LocalDateTime> out = new ArrayList<>(); int n = 0;
            for (LocalDate d = r.start.toLocalDate(); !d.isAfter(HORIZON); d = d.plusDays(1)) {
                if (r.rule.until() != null && d.isAfter(r.rule.until())) break;
                if (r.rule.count() != null && n == r.rule.count()) break;
                if (matches(r, d)) { out.add(d.atTime(r.start.toLocalTime())); n++; }
            }
            return out;
        }
        List<Object[]> live() {                                                // {root, original, segment id} of occurrences that can still be edited
            List<Object[]> out = new ArrayList<>();
            for (Root r : roots) for (LocalDateTime o : all(r)) if (!r.cancelled.contains(o)) out.add(new Object[]{r, o, r.segs.floorEntry(o).getValue().id});
            return out;
        }
        void cancel(Root r, LocalDateTime o) { r.cancelled.add(o); r.moved.remove(o); }
        void move(Root r, LocalDateTime o, LocalDateTime to) { r.moved.put(o, to); }
        String split(Root r, LocalDateTime o, String title) {
            Seg old = r.segs.floorEntry(o).getValue(), n = new Seg(); n.id = "S" + nextId++; n.title = title; n.guests.putAll(old.guests); r.segs.put(o, n); return n.id;
        }
        void rsvp(String id, String user, Rsvp v) { for (Root r : roots) for (Seg g : r.segs.values()) if (g.id.equals(id)) g.guests.put(user, v); }
        List<Occ> agenda(String user, Instant from, Instant to) {
            List<Occ> out = new ArrayList<>();
            for (Root r : roots) for (LocalDateTime o : all(r)) {
                if (r.cancelled.contains(o)) continue;
                Seg g = r.segs.floorEntry(o).getValue(); if (!r.org.equals(user) && !g.guests.containsKey(user)) continue;
                ZonedDateTime st = r.moved.getOrDefault(o, o).atZone(r.zone), en = st.plus(r.dur);
                if (st.toInstant().isBefore(to) && en.toInstant().isAfter(from)) out.add(new Occ(g.id, g.title, st, en, o, r.org.equals(user) ? null : g.guests.get(user)));
            }
            out.sort(Comparator.comparing((Occ o) -> o.start().toInstant()).thenComparing(Occ::id).thenComparing(Occ::original));
            return out;
        }
        List<String> freeBusy(String user, Instant from, Instant to) {         // mark busy minutes in a bit set, then read off the runs
            Instant base = from.minus(Duration.ofDays(2)); BitSet bits = new BitSet();
            for (Occ o : agenda(user, from, to)) if (o.rsvp() != Rsvp.DECLINED) bits.set((int) Duration.between(base, o.start().toInstant()).toMinutes(), (int) Duration.between(base, o.end().toInstant()).toMinutes());
            List<String> out = new ArrayList<>();
            for (int i = bits.nextSetBit(0); i >= 0; ) { int j = bits.nextClearBit(i); out.add(base.plus(Duration.ofMinutes(i)) + "/" + base.plus(Duration.ofMinutes(j))); i = bits.nextSetBit(j); }
            return out;
        }
    }

    // ---- 8 mutants, one broken rule each ----
    static class NoDst extends Calendar { ZonedDateTime place(Series s, LocalDateTime l) { return s.start.atZone(s.zone).plus(Duration.between(s.start, l)); } }
    static class MonthClamps extends Calendar { LocalDate monthDay(YearMonth ym, int dom) { return ym.atDay(Math.min(dom, ym.lengthOfMonth())); } }
    static class CountSkipsCancelled extends Calendar { boolean cancelledCountTowardCount() { return false; } }
    static class UntilExclusive extends Calendar { boolean untilInclusive() { return false; } }
    static class TouchingConflicts extends Calendar { boolean overlaps(Instant a0, Instant a1, Instant b0, Instant b1) { return !a0.isAfter(b1) && !b0.isAfter(a1); } }
    static class DeclinedBusy extends Calendar { boolean busy(Rsvp r) { return true; } }
    static class SplitKeepsCut extends Calendar { LocalDate oldPartEnds(LocalDateTime cut) { return cut.toLocalDate(); } }
    static class MoveKeepsOriginal extends Calendar { boolean moveHidesOriginal() { return false; } }

    interface Factory { Calendar make(); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static final ZoneId NY = ZoneId.of("America/New_York"), LON = ZoneId.of("Europe/London"), IST = ZoneId.of("Asia/Kolkata");
    static LocalDateTime at(String s) { return LocalDateTime.parse(s); }
    static Instant utc(String s) { return Instant.parse(s); }
    static Rule rule(Freq f, int iv, Integer count, LocalDate until, DayOfWeek... days) { return new Rule(f, iv, days.length == 0 ? Set.of() : EnumSet.copyOf(Arrays.asList(days)), count, until); }
    static List<String> starts(List<Occ> os) { return os.stream().map(o -> o.start().toLocalDateTime().toString()).toList(); }
    static boolean throwsIt(Runnable r, String part) { try { r.run(); return false; } catch (RuntimeException e) { return e.getMessage() != null && e.getMessage().contains(part); } }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Calendar c = f.make(); Model m = new Model(); String[] users = {"ann", "raj", "li"}; ZoneId[] zones = {NY, LON, IST};
        String[] titles = {"Standup", "1:1", "Review", "Gym", "Planning"};
        try {
            int n = 1 + r.nextInt(4);
            for (int i = 0; i < n; i++) {
                String org = users[r.nextInt(2)]; List<String> gs = new ArrayList<>(); for (String u : users) if (!u.equals(org) && r.nextBoolean()) gs.add(u);
                LocalDate d = LocalDate.of(2026, 1, 1).plusDays(r.nextInt(110)); LocalTime t = r.nextInt(8) == 0 ? LocalTime.of(2, 30) : LocalTime.of(6 + r.nextInt(16), 15 * r.nextInt(4));
                Freq fq = Freq.values()[r.nextInt(4)]; int iv = 1 + r.nextInt(3);
                if (fq == Freq.MONTHLY && r.nextBoolean()) d = LocalDate.of(2026, r.nextBoolean() ? 1 : 3, 29 + r.nextInt(3));   // the 29th to 31st of Jan or Mar
                Set<DayOfWeek> bd = new TreeSet<>();
                if (fq == Freq.WEEKLY && r.nextBoolean()) { bd.add(d.getDayOfWeek()); for (int k = 0; k < 3; k++) bd.add(DayOfWeek.of(1 + r.nextInt(7))); }
                Integer cnt = null; LocalDate until = null; double x = r.nextDouble();
                if (x < .4) cnt = 1 + r.nextInt(12); else if (x < .7) until = d.plusDays(r.nextInt(120));
                Rule ru = new Rule(fq, iv, bd.isEmpty() ? Set.of() : EnumSet.copyOf(bd), cnt, until);
                Duration du = Duration.ofMinutes(new int[]{15, 30, 60, 90, 180}[r.nextInt(5)]); String ti = titles[r.nextInt(titles.length)]; ZoneId z = zones[r.nextInt(3)];
                String[] g = gs.toArray(new String[0]);
                if (!c.create(org, ti, d.atTime(t), z, du, ru, g).equals(m.create(org, ti, d.atTime(t), z, du, ru, g))) return false;
            }
            int ops = r.nextInt(13);
            for (int k = 0; k <= ops; k++) {
                List<Object[]> live = m.live();
                if (k > 0 && !live.isEmpty()) {
                    Object[] pick = live.get(r.nextInt(Math.min(live.size(), 40))); Model.Root root = (Model.Root) pick[0]; LocalDateTime o = (LocalDateTime) pick[1]; String id = (String) pick[2];
                    double y = r.nextDouble();
                    if (y < .2) {
                        List<String> gs = new ArrayList<>(new TreeSet<>(root.segs.floorEntry(o).getValue().guests.keySet()));
                        if (!gs.isEmpty()) { String u = gs.get(r.nextInt(gs.size())); Rsvp v = Rsvp.values()[r.nextInt(4)]; c.rsvp(id, u, v); m.rsvp(id, u, v); }
                    } else if (y < .45) { c.cancelOccurrence(id, o); m.cancel(root, o); }
                    else if (y < .7) { LocalDateTime to = o.plusDays(r.nextInt(7) - 3).plusHours(r.nextInt(11) - 5).withMinute(15 * r.nextInt(4)); c.moveOccurrence(id, o, to); m.move(root, o, to); }
                    else if (y < .85) {
                        LocalDateTime segStart = root.segs.floorKey(o).equals(LocalDateTime.MIN) ? root.start : root.segs.floorKey(o);
                        if (!o.equals(segStart)) { String t2 = titles[r.nextInt(titles.length)] + " v2"; if (!c.splitFrom(id, o, t2).equals(m.split(root, o, t2))) return false; }
                    }
                }
                String u = users[r.nextInt(3)]; Instant from = LocalDate.of(2026, 1, 1).plusDays(r.nextInt(150)).atStartOfDay(ZoneOffset.UTC).toInstant(), to = from.plus(Duration.ofDays(1 + r.nextInt(21)));
                if (!c.agenda(u, from, to).toString().equals(m.agenda(u, from, to).toString())) return false;
                if (!c.freeBusy(u, from, to).equals(m.freeBusy(u, from, to))) return false;
            }
            return true;
        } catch (RuntimeException e) { return false; }
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        { Calendar c = f.make(); c.create("ann", "Dentist", at("2026-03-10T15:00"), NY, Duration.ofMinutes(45), Rule.once(), "raj");
          List<Occ> a = c.agenda("ann", utc("2026-03-10T00:00:00Z"), utc("2026-03-11T00:00:00Z")), b = c.agenda("raj", utc("2026-03-10T00:00:00Z"), utc("2026-03-11T00:00:00Z"));
          check("a single event: the organizer and the guest both see it, the guest as NEEDS_ACTION", a.size() == 1 && a.get(0).rsvp() == null && b.size() == 1 && b.get(0).rsvp() == Rsvp.NEEDS_ACTION && c.agenda("li", utc("2026-03-10T00:00:00Z"), utc("2026-03-11T00:00:00Z")).isEmpty()); }
        { Calendar c = f.make(); c.create("ann", "Gym", at("2026-01-05T07:00"), LON, Duration.ofMinutes(60), rule(Freq.DAILY, 2, 4, null));
          check("DAILY every 2 days, COUNT 4: Jan 5, 7, 9, 11 and nothing after", starts(c.agenda("ann", utc("2026-01-01T00:00:00Z"), utc("2026-02-01T00:00:00Z"))).equals(List.of("2026-01-05T07:00", "2026-01-07T07:00", "2026-01-09T07:00", "2026-01-11T07:00"))); }
        { Calendar c = f.make(); c.create("ann", "Swim", at("2026-01-05T18:00"), LON, Duration.ofMinutes(30), rule(Freq.WEEKLY, 1, null, LocalDate.of(2026, 1, 16), DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY));
          check("WEEKLY MO,WE,FR UNTIL Fri 16 Jan includes the 16th (6 occurrences)", starts(c.agenda("ann", utc("2026-01-01T00:00:00Z"), utc("2026-02-01T00:00:00Z"))).equals(List.of("2026-01-05T18:00", "2026-01-07T18:00", "2026-01-09T18:00", "2026-01-12T18:00", "2026-01-14T18:00", "2026-01-16T18:00"))); }
        { Calendar c = f.make(); c.create("ann", "Rent", at("2026-01-31T10:00"), IST, Duration.ofMinutes(15), rule(Freq.MONTHLY, 1, null, LocalDate.of(2026, 7, 31)));
          check("MONTHLY on the 31st skips months without a 31st: Jan, Mar, May, Jul", starts(c.agenda("ann", utc("2026-01-01T00:00:00Z"), utc("2026-08-15T00:00:00Z"))).equals(List.of("2026-01-31T10:00", "2026-03-31T10:00", "2026-05-31T10:00", "2026-07-31T10:00"))); }
        { Calendar c = f.make(); c.create("ann", "Sync", at("2026-03-02T09:00"), NY, Duration.ofMinutes(30), rule(Freq.WEEKLY, 1, 3, null));
          List<Occ> a = c.agenda("ann", utc("2026-03-01T00:00:00Z"), utc("2026-03-31T00:00:00Z"));
          check("a 09:00 New York meeting stays 09:00 local across the 8 Mar DST change (14:00 UTC, then 13:00 UTC)", starts(a).equals(List.of("2026-03-02T09:00", "2026-03-09T09:00", "2026-03-16T09:00"))
              && a.stream().map(o -> o.start().toInstant().toString()).toList().equals(List.of("2026-03-02T14:00:00Z", "2026-03-09T13:00:00Z", "2026-03-16T13:00:00Z"))); }
        { Calendar c = f.make(); String id = c.create("ann", "Class", at("2026-02-02T17:00"), IST, Duration.ofMinutes(60), rule(Freq.WEEKLY, 1, 5, null)); c.cancelOccurrence(id, at("2026-02-09T17:00"));
          check("COUNT 5 with one cancelled shows 4 and still ends on the 5th date (2 Mar)", starts(c.agenda("ann", utc("2026-01-01T00:00:00Z"), utc("2026-06-01T00:00:00Z"))).equals(List.of("2026-02-02T17:00", "2026-02-16T17:00", "2026-02-23T17:00", "2026-03-02T17:00"))); }
        { Calendar c = f.make(); String id = c.create("ann", "1:1", at("2026-04-06T11:00"), LON, Duration.ofMinutes(30), rule(Freq.WEEKLY, 1, 3, null)); c.moveOccurrence(id, at("2026-04-13T11:00"), at("2026-04-14T15:00"));
          check("moving one occurrence shows it once, at the new time", starts(c.agenda("ann", utc("2026-04-01T00:00:00Z"), utc("2026-05-01T00:00:00Z"))).equals(List.of("2026-04-06T11:00", "2026-04-14T15:00", "2026-04-20T11:00"))); }
        { Calendar c = f.make(); String id = c.create("ann", "Review", at("2026-01-07T10:00"), NY, Duration.ofMinutes(60), rule(Freq.WEEKLY, 1, 6, null), "raj"); String id2 = c.splitFrom(id, at("2026-01-28T10:00"), "Review v2");
          List<Occ> a = c.agenda("raj", utc("2026-01-01T00:00:00Z"), utc("2026-03-01T00:00:00Z"));
          check("'this and following' at the 4th of 6: 3 old + 3 new with the new title, no duplicate, guest kept", a.size() == 6 && a.stream().filter(o -> o.id().equals(id)).count() == 3 && a.stream().filter(o -> o.id().equals(id2) && o.title().equals("Review v2")).count() == 3
              && starts(a).equals(List.of("2026-01-07T10:00", "2026-01-14T10:00", "2026-01-21T10:00", "2026-01-28T10:00", "2026-02-04T10:00", "2026-02-11T10:00"))); }
        { Calendar c = f.make(); String id = c.create("ann", "Offsite", at("2026-05-04T09:00"), LON, Duration.ofMinutes(180), Rule.once(), "raj", "li"); c.rsvp(id, "raj", Rsvp.DECLINED); c.rsvp(id, "li", Rsvp.TENTATIVE);
          Instant f1 = utc("2026-05-04T00:00:00Z"), t1 = utc("2026-05-05T00:00:00Z");
          check("a declined invite is not busy; tentative and the organizer are", c.freeBusy("raj", f1, t1).isEmpty() && c.freeBusy("li", f1, t1).equals(List.of("2026-05-04T08:00:00Z/2026-05-04T11:00:00Z")) && c.freeBusy("ann", f1, t1).size() == 1); }
        { Calendar c = f.make(); c.create("ann", "A", at("2026-06-01T10:00"), IST, Duration.ofMinutes(30), Rule.once()); c.create("ann", "B", at("2026-06-01T10:30"), IST, Duration.ofMinutes(30), Rule.once());
          ZonedDateTime s1 = at("2026-06-01T11:00").atZone(IST), s2 = at("2026-06-01T10:15").atZone(IST);
          check("back-to-back is not a conflict; an overlap is; free/busy merges touching meetings", c.conflicts("ann", s1, s1.plusMinutes(30)).isEmpty() && c.conflicts("ann", s2, s2.plusMinutes(30)).equals(List.of("S1 10:00", "S2 10:30"))
              && c.freeBusy("ann", utc("2026-06-01T00:00:00Z"), utc("2026-06-02T00:00:00Z")).equals(List.of("2026-06-01T04:30:00Z/2026-06-01T05:30:00Z"))); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random runs (rules, zones, cancels, moves, splits, RSVPs) match the day-by-day model", ok); }
        { Calendar c = f.make(); String id = c.create("ann", "X", at("2026-01-05T09:00"), NY, Duration.ofMinutes(30), rule(Freq.WEEKLY, 1, 3, null), "raj");
          boolean ok = throwsIt(() -> c.create("ann", "Y", at("2026-01-05T09:00"), NY, Duration.ofMinutes(30), rule(Freq.DAILY, 0, null, null)), "interval")
              && throwsIt(() -> c.create("ann", "Y", at("2026-01-05T09:00"), NY, Duration.ofMinutes(30), rule(Freq.DAILY, 1, 3, LocalDate.of(2026, 2, 1))), "not both")
              && throwsIt(() -> c.create("ann", "Y", at("2026-01-05T09:00"), NY, Duration.ofMinutes(30), rule(Freq.DAILY, 1, 3, null, DayOfWeek.MONDAY)), "BYDAY")
              && throwsIt(() -> c.create("ann", "Y", at("2026-01-05T09:00"), NY, Duration.ZERO, Rule.once()), "duration")
              && throwsIt(() -> c.rsvp(id, "li", Rsvp.ACCEPTED), "not invited") && throwsIt(() -> c.cancelOccurrence(id, at("2026-01-06T09:00")), "not an occurrence")
              && throwsIt(() -> c.splitFrom(id, at("2026-01-05T09:00"), "Z"), "first occurrence") && throwsIt(() -> c.rsvp("S9", "raj", Rsvp.ACCEPTED), "no event");
          c.cancelOccurrence(id, at("2026-01-12T09:00"));
          check("bad rules, strangers, non-occurrences, double cancels and unknown ids are refused", ok && throwsIt(() -> c.cancelOccurrence(id, at("2026-01-12T09:00")), "not an occurrence")); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo (times are local to each event's zone; the UTC instant is shown where it matters):");
        Calendar g = new Calendar(); String[] ids = new String[2]; Instant from = utc("2026-03-01T00:00:00Z"), to = utc("2026-03-21T00:00:00Z");
        Object[][] steps = {
            {"standup Mon+Wed 09:00 New York, 6 times", (Callable<String>) () -> { ids[0] = g.create("ann", "Standup", at("2026-03-02T09:00"), NY, Duration.ofMinutes(15), rule(Freq.WEEKLY, 1, 6, null, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), "raj", "li"); return ids[0]; }},
            {"li's agenda, 1-21 Mar (UTC moves at DST)", (Callable<String>) () -> g.agenda("li", from, to).stream().map(o -> o.start().toLocalDate() + "@" + o.start().toInstant().toString().substring(11, 16) + "Z").toList().toString()},
            {"li declines, raj accepts: li's free/busy", (Callable<String>) () -> { g.rsvp(ids[0], "li", Rsvp.DECLINED); g.rsvp(ids[0], "raj", Rsvp.ACCEPTED); return g.freeBusy("li", from, to).toString(); }},
            {"raj's busy blocks", (Callable<String>) () -> g.freeBusy("raj", from, to).size() + " blocks, first " + g.freeBusy("raj", from, to).get(0)},
            {"cancel Wed 11 Mar, move Mon 9 Mar to 10:00", (Callable<String>) () -> { g.cancelOccurrence(ids[0], at("2026-03-11T09:00")); g.moveOccurrence(ids[0], at("2026-03-09T09:00"), at("2026-03-09T10:00")); return starts(g.agenda("raj", from, to)).toString(); }},
            {"'this and following' from 16 Mar, new title", (Callable<String>) () -> { ids[1] = g.splitFrom(ids[0], at("2026-03-16T09:00"), "Standup (new room)"); return g.agenda("raj", from, to).stream().map(o -> o.start().toLocalDate().getDayOfMonth() + ":" + o.id()).toList().toString(); }},
            {"raj proposes 16 Mar 09:10-09:40 NY: conflicts", (Callable<String>) () -> g.conflicts("raj", at("2026-03-16T09:10").atZone(NY), at("2026-03-16T09:40").atZone(NY)).toString()},
            {"and 09:15-09:45 (back-to-back)", (Callable<String>) () -> g.conflicts("raj", at("2026-03-16T09:15").atZone(NY), at("2026-03-16T09:45").atZone(NY)).toString()},
            {"rent on the 31st, Jan-Jul (India)", (Callable<String>) () -> { String r = g.create("ann", "Rent", at("2026-01-31T10:00"), IST, Duration.ofMinutes(15), rule(Freq.MONTHLY, 1, null, LocalDate.of(2026, 7, 31))); return g.agenda("ann", utc("2026-01-01T00:00:00Z"), utc("2026-08-31T00:00:00Z")).stream().filter(o -> o.id().equals(r)).map(o -> o.start().toLocalDate().toString()).toList().toString(); }},
            {"a 02:30 meeting on 8 Mar in New York", (Callable<String>) () -> { String r = g.create("ann", "Night ops", at("2026-03-08T02:30"), NY, Duration.ofMinutes(30), Rule.once()); return g.agenda("ann", utc("2026-03-08T00:00:00Z"), utc("2026-03-09T00:00:00Z")).stream().filter(o -> o.id().equals(r)).findFirst().get().start().toString() + " (02:30 doesn't exist that night)"; }},
            {"a rule with COUNT and UNTIL", (Callable<String>) () -> { try { g.create("ann", "Bad", at("2026-01-05T09:00"), NY, Duration.ofMinutes(30), rule(Freq.DAILY, 1, 3, LocalDate.of(2026, 2, 1))); return "accepted?"; } catch (IllegalArgumentException e) { return "refused: " + e.getMessage(); } }}};
        for (Object[] s : steps) { try { System.out.printf("  %-46s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        System.out.println("tests on the real design:");
        boolean ok = suite(Calendar::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("NoDst", NoDst::new); muts.put("MonthClamps", MonthClamps::new); muts.put("CountSkipsCancelled", CountSkipsCancelled::new); muts.put("UntilExclusive", UntilExclusive::new);
        muts.put("TouchingConflicts", TouchingConflicts::new); muts.put("DeclinedBusy", DeclinedBusy::new); muts.put("SplitKeepsCut", SplitKeepsCut::new); muts.put("MoveKeepsOriginal", MoveKeepsOriginal::new);
        int killed = 0;
        for (var m : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived;
            try { survived = suite(m.getValue(), false); } catch (RuntimeException e2) { survived = false; }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo (times are local to each event's zone; the UTC instant is shown where it matters):
  standup Mon+Wed 09:00 New York, 6 times        -> S1
  li's agenda, 1-21 Mar (UTC moves at DST)       -> [2026-03-02@14:00Z, 2026-03-04@14:00Z, 2026-03-09@13:00Z, 2026-03-11@13:00Z, 2026-03-16@13:00Z, 2026-03-18@13:00Z]
  li declines, raj accepts: li's free/busy       -> []
  raj's busy blocks                              -> 6 blocks, first 2026-03-02T14:00:00Z/2026-03-02T14:15:00Z
  cancel Wed 11 Mar, move Mon 9 Mar to 10:00     -> [2026-03-02T09:00, 2026-03-04T09:00, 2026-03-09T10:00, 2026-03-16T09:00, 2026-03-18T09:00]
  'this and following' from 16 Mar, new title    -> [2:S1, 4:S1, 9:S1, 16:S2, 18:S2]
  raj proposes 16 Mar 09:10-09:40 NY: conflicts  -> [S2 09:00]
  and 09:15-09:45 (back-to-back)                 -> []
  rent on the 31st, Jan-Jul (India)              -> [2026-01-31, 2026-03-31, 2026-05-31, 2026-07-31]
  a 02:30 meeting on 8 Mar in New York           -> 2026-03-08T03:30-04:00[America/New_York] (02:30 doesn't exist that night)
  a rule with COUNT and UNTIL                    -> refused: use COUNT or UNTIL, not both
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  NoDst: killed (2 failing tests)
  MonthClamps: killed (2 failing tests)
  CountSkipsCancelled: killed (2 failing tests)
  UntilExclusive: killed (3 failing tests)
  TouchingConflicts: killed (2 failing tests)
  DeclinedBusy: killed (2 failing tests)
  SplitKeepsCut: killed (2 failing tests)
  MoveKeepsOriginal: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the `java.time` calls do inside, with equivalent code and cost.
>
> **Picture:** the gears behind the calendar page.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `LocalDateTime.atZone(zone)` | looks up the zone's offset rules for that local time; in a gap moves forward by the gap length, in an overlap picks the earlier offset | a table lookup in the zone's transitions | O(log transitions) |
| `ZoneId.of("America/New_York")` | loads the rules from the JDK's time-zone database | the IANA tz database | cached after the first load |
| `ZonedDateTime.plus(Duration)` | adds exact time on the timeline (the instant), then re-reads the local time | `Instant.plus` + `atZone` | O(1) |
| `LocalDate.plusDays / plusWeeks`, `YearMonth.plusMonths` | calendar arithmetic, no zones involved | epoch-day arithmetic | O(1) |
| `YearMonth.isValidDay(31)` | is the day within the month's length (leap years included) | `day <= lengthOfMonth()` | O(1) |
| `TemporalAdjusters.previousOrSame(MONDAY)` | the Monday of that week | subtract `dayOfWeek - 1` days | O(1) |
| `TreeSet` / `TreeMap` of `LocalDateTime` | sorted exceptions; a split moves everything from the cut onward | sorted list | O(log n) per operation |
| `EnumSet` for BYDAY | a bit set of 7 bits | a `boolean[7]` | O(1) |
| `BitSet` (the model's free/busy) | one bit per minute, then `nextSetBit` / `nextClearBit` read the runs | a boolean array | O(minutes in the window) |

## 9. Dry run of the demo
> **In one line:** follow one standup through the demo.
>
> **Picture:** three weeks of a team's calendar.

| Step | What happens | Result |
|---|---|---|
| create | weekly Mon + Wed 09:00 New York, COUNT 6, guests raj and li | `S1`: 2, 4, 9, 11, 16, 18 March |
| li's agenda | 09:00 New York is 14:00 UTC before 8 March and 13:00 UTC after it | `14:00Z, 14:00Z, 13:00Z, 13:00Z, 13:00Z, 13:00Z` |
| li declines, raj accepts | li's free/busy is empty; raj has 6 blocks | `[]`, 6 blocks |
| cancel 11 Mar, move 9 Mar to 10:00 | 5 occurrences left, one at 10:00 | `…09T10:00…` |
| split from 16 Mar | 2, 4, 9 stay in `S1`; 16 and 18 become `S2` with the new title | `[2:S1, 4:S1, 9:S1, 16:S2, 18:S2]` |
| raj proposes 09:10–09:40 | overlaps the 09:00–09:15 standup | `[S2 09:00]` |
| 09:15–09:45 | starts exactly when the standup ends | `[]` |
| rent on the 31st | February, April and June have no 31st | Jan 31, Mar 31, May 31, Jul 31 |
| 02:30 on 8 Mar | that time doesn't exist in New York | shown at 03:30 −04:00 |
| COUNT and UNTIL | ambiguous end | refused |

## 10. Concurrency: two people booking the same room
> **In one line:** "is it free? then book it" is two steps, and two threads can both see "free" before either books.
>
> **Picture:** two people looking at the same empty meeting-room sign, both walking in.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// 8 threads all try to book the same room for the same 20,000 half-hour slots. A slot must be booked at most once.
// "Check, then book" is a race even on a ConcurrentHashMap; one atomic call (putIfAbsent) or a lock fixes it.
// Thread timing differs every run, so the double-booking counts change every run.
public class RoomRace {
    interface Room { boolean book(int slot, String who); }
    static int run(Room room, int slots, int threads) throws Exception {
        AtomicIntegerArray wins = new AtomicIntegerArray(slots); ExecutorService ex = Executors.newFixedThreadPool(threads); CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) { String me = "t" + t; ex.submit(() -> { go.await(); for (int s = 0; s < slots; s++) if (room.book(s, me)) wins.incrementAndGet(s); return null; }); }
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES);
        int doubles = 0; for (int s = 0; s < slots; s++) if (wins.get(s) > 1) doubles += wins.get(s) - 1;
        return doubles;
    }
    public static void main(String[] a) throws Exception {
        int slots = 20_000, threads = 8, rounds = 20;
        String[] names = {"containsKey then put (ConcurrentHashMap)", "putIfAbsent (one atomic step)", "synchronized book()"};
        for (int k = 0; k < 3; k++) {
            int min = Integer.MAX_VALUE, max = 0; long total = 0;
            for (int r = 0; r < rounds; r++) {
                ConcurrentHashMap<Integer, String> m = new ConcurrentHashMap<>(); Object lock = new Object();
                Room room = switch (k) {
                    case 0 -> (s, who) -> { if (m.containsKey(s)) return false; m.put(s, who); return true; };
                    case 1 -> (s, who) -> m.putIfAbsent(s, who) == null;
                    default -> (s, who) -> { synchronized (lock) { if (m.containsKey(s)) return false; m.put(s, who); return true; } };
                };
                int d = run(room, slots, threads); min = Math.min(min, d); max = Math.max(max, d); total += d;
            }
            System.out.printf("%-42s double bookings per round: min %,d  max %,d  (total %,d over %d rounds of %,d slots x %d threads)%n", names[k], min, max, total, rounds, slots, threads);
        }
    }
}
```

Real output (JDK 21):

```text
containsKey then put (ConcurrentHashMap)   double bookings per round: min 3,285  max 15,604  (total 250,476 over 20 rounds of 20,000 slots x 8 threads)
putIfAbsent (one atomic step)              double bookings per round: min 0  max 0  (total 0 over 20 rounds of 20,000 slots x 8 threads)
synchronized book()                        double bookings per round: min 0  max 0  (total 0 over 20 rounds of 20,000 slots x 8 threads)
```

**Ranges over 7 runs of 20 rounds each, including the pasted run (they change every run):** check-then-put double-booked between **939 and 30,171** slots in a round (totals per run 238,900–304,323 of 400,000 slot-rounds); `putIfAbsent` and `synchronized` had **0 in all 140 rounds**.

- **`ConcurrentHashMap` does not make check-then-act safe.** Each single call is thread-safe, but between `containsKey` and `put` another thread can do the same.
- **`putIfAbsent` (or `computeIfAbsent`) is one atomic step** and gave 0 double bookings. A `synchronized` block around check and put also gave 0; it's simpler when the check needs several maps (the room **and** each attendee's calendar).
- **In a real service** the same rule moves to the database: a unique constraint on (room, slot), or an exclusion constraint on time ranges in PostgreSQL, or an optimistic version check, as I know them. The in-memory lock only protects one process.
- The main design isn't thread-safe by itself; wrap the `Calendar` in a lock per user or per room, or put the state in a database. Say so in the interview.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up maps to one place in the design.
>
> **Picture:** new tabs in the settings page.

- **"Last Friday of the month" / "2nd Tuesday":** a new `Freq.MONTHLY_BY_WEEKDAY` with (week number, weekday); only `candidates` changes.
- **Reminders:** each occurrence's start minus an offset; a scheduler (Day 26) expands the next window and queues them.
- **Room booking:** a room is a calendar with the rule "no overlaps"; booking checks the room's free/busy atomically (§10).
- **Find a time for 5 people:** merge their free/busy lists and walk the gaps (practice C5).
- **Edit the whole series:** change the rule; keep overrides whose original start still exists, drop the rest (and tell the user).
- **Time zone of the viewer:** answers are instants; the UI converts to the viewer's zone. The event's zone stays the one it was created in.
- **Sync with other calendars:** export the series as iCalendar text: DTSTART with TZID, RRULE, EXDATE, and one VEVENT per override with RECURRENCE-ID (practice C6), as I know the format.

## 12. Common mistakes
> **In one line:** the bugs interviewers look for.
>
> **Picture:** a diary with the wrong dates written in it.

1. **Storing every occurrence** of an infinite rule.
2. **Storing UTC and adding 7 days:** the meeting moves an hour at DST.
3. **Storing an offset instead of a zone id.**
4. **Keying exceptions by the new time** instead of the original start.
5. **COUNT that skips cancelled ones** (a 6th class appears).
6. **UNTIL exclusive** (the last day disappears).
7. **Clamping the 31st** to the 30th without saying it's a choice.
8. **A split that keeps the cut occurrence in both series** (a duplicate meeting).
9. **A move that leaves the original too** (a ghost meeting).
10. **Declined invites shown as busy**, blocking scheduling.
11. **Closed intervals,** so back-to-back meetings "conflict".
12. **Check-then-book without one atomic step** (§10).

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the checklist on the diary's back cover.

- [ ] Rule validated: interval ≥ 1, COUNT xor UNTIL, BYDAY only weekly, start on a BYDAY day, UNTIL not before start.
- [ ] Expansion bounded by the window; infinite series fine.
- [ ] DST: local time kept; gap and overlap behaviour stated.
- [ ] 29th/30th/31st and leap years handled (skip or clamp, stated).
- [ ] COUNT counts cancelled; UNTIL inclusive.
- [ ] Exceptions keyed by original start; cancel after move works; moves can leave the series' date range.
- [ ] Split: old ends the day before; new gets remaining COUNT, exceptions and guests; the first occurrence can't be split.
- [ ] RSVP rules for busy stated; organizer always busy.
- [ ] Half-open intervals everywhere.
- [ ] Sorted, deterministic answers.
- [ ] Booking is atomic.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How do you store a daily meeting with no end?** As one series with a rule; expand only the window you're asked for.
2. **Why store the zone id, not UTC?** The promise is a local time; the UTC time of 09:00 New York changes at DST (14:00 → 13:00 UTC on 9 March 2026).
3. **How do you move one occurrence?** An override keyed by its original start; the expansion hides the original and adds the new time.
4. **What does "this and following" do?** Ends the old series the day before (UNTIL) and creates a new series from that occurrence with the rest of the COUNT and the later exceptions.
5. **Does cancelling one of "5 classes" give a 6th?** No; COUNT counts planned occurrences, cancelled ones included.
6. **What about the 31st in February?** Skipped here (as RFC 5545 does, as I know it); offering "last day of month" is a separate rule.
7. **How do you find conflicts?** Expand everyone's busy occurrences around the slot and test `start < otherEnd && otherStart < end`.
8. **Is a declined meeting busy?** Not here; tentative is. State your choice.
9. **How do you stop two people booking a room at once?** One atomic check-and-book: `putIfAbsent`, a lock, or a unique constraint in the database.
10. **How would you test recurrence?** A brute-force model that checks every day against the rule, compared on thousands of random series, plus fixed cases for DST, month ends and COUNT.
11. **What happens at 02:30 on the spring-forward night?** That time doesn't exist; `atZone` moves it forward to 03:30. Pick and state a rule.
12. **How do you make agenda queries fast for many users?** Cache expanded instances per user for a rolling window (say a year) and refresh on edits, as I know big systems do.

## 15. Scenario-based questions
> **In one line:** real bug reports and what you'd do.
>
> **Picture:** the support inbox.

1. **"My 9 am standup showed at 8 am after the clocks changed."** The series was stored in UTC; store a zone id and expand in it.
2. **"My rent reminder disappeared in February."** Monthly on the 31st is skipped in short months; offer "last day of the month".
3. **"I moved one meeting and now it shows twice."** The override didn't hide the original; key it by the original start.
4. **"I changed the time from next week on, and last month's notes vanished."** The edit rewrote the whole series; split instead.
5. **"I declined, but people can't book me."** Declined invites counted as busy.
6. **"Two teams got the same room."** Check-then-book race; make booking atomic or constrained in the database.
7. **"An invite from London shows at the wrong hour in India for one week a year."** The two zones change DST on different dates (India has none); always convert through the instant, never with a fixed offset difference.

## 16. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the diary's bookmark.

- Series = rule + local start + zone id + exceptions + guests; expand only the window.
- Wall-clock time across DST; gap → forward; store the zone id.
- COUNT counts cancelled; UNTIL inclusive; COUNT xor UNTIL; the 31st skips short months.
- Exceptions keyed by original start; moves hide the original.
- "This and following" = UNTIL the day before + a new series with the rest.
- Declined = free; half-open intervals; back-to-back is fine.
- Booking = one atomic check-and-book.
