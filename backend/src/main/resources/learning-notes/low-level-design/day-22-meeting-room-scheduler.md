# Day 22: Design a Meeting Room Scheduler (rooms with capacity and features, half-open time slots, O(log n) conflict checks with TreeMap, best-fit room selection as a strategy, attendee calendars, weekly series booked all-or-nothing, slot suggestions, cancellation, lock ordering for concurrent bookings)

**Goal:** design the booking core behind Outlook/Google Calendar room booking the way interviewers expect: time is a **half-open slot `[start, end)`** so back-to-back meetings never clash, each room and each person has a **calendar sorted by start time** so a conflict check looks at only **two neighbours** (O(log n) with `TreeMap.floorEntry`/`ceilingEntry`), the room is picked by a pluggable **strategy** (smallest room that fits), recurring meetings are booked **all or nothing**, and concurrent bookings lock the room and the people **in one global order** so two people can never grab the same room and threads never deadlock. Proved with 16 tests (including 16 threads racing for one slot) and 6 mutants.

**Run:** `java MeetingRoomLld.java` on JDK 21 (about 1 second). **Practice set:** [Day 22 practice problems](day-22-practice-problems.md). Related: [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 21 digital wallet](day-21-digital-wallet.md) (the same lock-ordering idea), [system design Day 21 collaborative editing](../system-design/day-21-collaborative-editing-google-docs.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 5 Dec 2026; its real output is pasted under it (and it was run 6 more times: 16/16 tests passed and all 6 mutants were killed every time). The small `FloorCeiling` program in §8 was also run.

---

## 1. Words you need today
> **In one line:** the scheduling vocabulary this design uses.
>
> **Picture:** a school timetable on the wall, one row per classroom and one per teacher.

| Word | Meaning |
|---|---|
| slot | a time range `[start, end)`: includes `start`, excludes `end`; stored as minutes since an epoch |
| half-open interval | the `[start, end)` form; 10:00–11:00 and 11:00–12:00 **touch but do not overlap** |
| overlap | two slots share at least one minute: `a.start < b.end && b.start < a.end` |
| calendar | the bookings of one room or one person, kept sorted by start time |
| `TreeMap` | Java's sorted map (a red-black tree); finds neighbours of a key in O(log n) |
| `floorEntry(k)` / `ceilingEntry(k)` | the entry with the largest key ≤ k / the smallest key ≥ k |
| best fit | choose the smallest room that is big enough, keeping big rooms free for big meetings |
| strategy | an interface whose implementation can be swapped (here: how to order candidate rooms) |
| series | a recurring meeting; every occurrence shares a series id |
| all-or-nothing | either every occurrence is booked or none is |
| observer / listener | code told about events (BOOKED, CANCELLED) to send invites |
| lock ordering | always taking several locks in one agreed order so no two threads wait on each other in a circle (deadlock) |
| check-then-act race | two threads both check "free?", both see yes, both book |

## 2. Requirements
> **In one line:** agree on the rules before writing classes.
>
> **Picture:** the school office's rule sheet for booking the hall.

Functional:
1. Rooms have an id, capacity, floor and features (projector, video, whiteboard).
2. Book a meeting: organizer, attendees, slot, needed capacity and features. The system picks a room.
3. No two bookings in the same room overlap; back-to-back is fine.
4. A person cannot be in two overlapping meetings (organizer or attendee).
5. Weekly recurring meetings for N weeks, booked **all or nothing**; cancel one occurrence or the whole series.
6. Cancel a booking: frees the room and the people.
7. Suggest the earliest slot in a window where all given people and some fitting room are free.
8. Notify listeners on book and cancel.

Non-functional: correct under concurrency (no double booking), conflict checks fast for calendars with thousands of entries, easy to add a new room-choice rule.

Out of scope (mention): time zones in the UI, buffer time between meetings, approval workflows, check-in and auto-release.

## 3. Entities and responsibilities
> **In one line:** a few nouns, each with one job.
>
> **Picture:** the hall, the timetable on its door, the booking slip, and the office clerk.

| Class | Responsibility |
|---|---|
| `Slot` (record) | an immutable `[start, end)` that validates `end > start` |
| `Room` | id, capacity, floor, features; `fits(request)`; owns a `Calendar` |
| `Calendar` | a `TreeMap<start, Booking>` plus a lock; used for both rooms and people |
| `Booking` (record) | id, room, organizer, attendees, slot, series id |
| `Request` (record) | what the user asks for: who, when, capacity, features |
| `RoomSelector` (strategy) | orders the fitting rooms: `bestFit()`, `nearFloor(f)` |
| `Listener` (observer) | told about BOOKED / CANCELLED |
| `Scheduler` | the service: book, bookWeekly, cancel, cancelSeries, suggest, agenda |

## 4. Class diagram
> **In one line:** the scheduler holds rooms and people's calendars and uses a strategy and observers.
>
> **Picture:** the clerk's desk with the room keys, the teachers' diaries, a rule card and a bell.

```text
                      ┌──────────────────────────────┐
                      │ Scheduler                    │
                      │ rooms: Map<String, Room>     │──uses──► RoomSelector (bestFit | nearFloor)
                      │ people: Map<String, Calendar>│──tells─► Listener*
                      │ bookings: Map<String,Booking>│
                      │ book / bookWeekly / cancel   │
                      │ suggest / agenda             │
                      └──────┬───────────────┬───────┘
                             │ 1..*          │ 0..*
                      ┌──────▼─────┐   ┌─────▼──────────────────┐
                      │ Room       │   │ Calendar               │
                      │ capacity   │──►│ TreeMap<Long, Booking> │
                      │ floor      │   │ ReentrantLock          │
                      │ features   │   └────────────────────────┘
                      └────────────┘
   Booking(id, roomId, organizer, attendees, Slot, seriesId)     Slot(start, end)  half-open
```

## 5. APIs
> **In one line:** a handful of methods that a REST layer would wrap.
>
> **Picture:** the clerk's window with five buttons.

```text
Booking       book(Request r)                                      -> picks a room, or throws BookingException
List<Booking> bookWeekly(roomId, organizer, attendees, firstSlot, n) -> all n, or throws and books none
void          cancel(bookingId) / cancelSeries(seriesId)
Optional<Slot> suggest(people, capacity, features, minutes, dayStart, dayEnd, stepMinutes)
List<String>  agenda(roomId)
```
A REST layer would add an idempotency key on `POST /bookings` (like Day 21's wallet) so a retried request does not book twice.

## 6. The key design decisions
> **In one line:** five choices carry the whole design.
>
> **Picture:** the five rules painted on the office wall.

1. **Half-open slots.** With `[start, end)`, "ends at 11:00" and "starts at 11:00" do not overlap, and the overlap test is one line: `a.start < b.end && b.start < a.end`. With closed intervals people write `<=` and back-to-back meetings start failing.
2. **Sorted calendars, check only neighbours.** Bookings in one calendar never overlap each other, so when a new slot `s` arrives, only two can clash with it: the last one starting at or before `s.start` (it might run into `s`), and the first one starting at or after `s.start` (it might start before `s` ends). Two O(log n) lookups instead of a scan.
3. **Room choice is a strategy.** Best fit (smallest capacity, then id) by default; "nearest floor" or "has the most features" can be swapped in without touching booking logic.
4. **Check everything, then write everything.** `tryBook` locks, verifies **every** slot for the room and **every** person, and only then inserts. That makes a weekly series all-or-nothing without any undo code.
5. **One global lock order.** Lock the room's calendar first, then people's calendars sorted by name; unlock in reverse. Every booking and cancel follows it, so threads can wait for each other but never in a circle.

## 7. The full program
> **In one line:** the whole design, a demo, 16 tests and 6 mutants in one file.
>
> **Picture:** the working model of the office on a table.

```java
import java.time.*;                                                    // LocalDateTime, Duration
import java.util.*;                                                    // TreeMap, collections
import java.util.concurrent.*;                                         // executors, ConcurrentHashMap
import java.util.concurrent.atomic.*;                                  // AtomicInteger
import java.util.concurrent.locks.*;                                   // ReentrantLock
import java.util.function.*;                                           // Supplier, Predicate

public class MeetingRoomLld {                                          // Day 22: meeting room scheduler
    enum Feature { PROJECTOR, VIDEO, WHITEBOARD }
    record Slot(long start, long end) {                                // half-open [start, end) in minutes since an epoch
        Slot { if (end <= start) throw new BookingException("end must be after start"); }
        static Slot of(LocalDateTime s, LocalDateTime e) { return new Slot(min(s), min(e)); }
        static long min(LocalDateTime t) { return t.toEpochSecond(ZoneOffset.UTC) / 60; }
        static String show(long m) { return LocalDateTime.ofEpochSecond(m * 60, 0, ZoneOffset.UTC).toString().replace('T', ' '); }
        public String toString() { return show(start) + "-" + show(end).substring(11); }
    }
    record Booking(String id, String roomId, String organizer, Set<String> attendees, Slot slot, String seriesId) {
        Set<String> people() { Set<String> p = new TreeSet<>(attendees); p.add(organizer); return p; }
    }
    record Request(String organizer, Set<String> attendees, Slot slot, int capacity, Set<Feature> features) {}
    static class BookingException extends RuntimeException { BookingException(String m) { super(m); } }

    static final class Calendar {                                      // one room's or one person's bookings, sorted by start
        final TreeMap<Long, Booking> byStart = new TreeMap<>();
        final ReentrantLock lock = new ReentrantLock();
    }
    static class Room {
        final String id; final int capacity, floor; final Set<Feature> features; final Calendar cal = new Calendar();
        Room(String id, int capacity, int floor, Set<Feature> f) { this.id = id; this.capacity = capacity; this.floor = floor; features = f.isEmpty() ? EnumSet.noneOf(Feature.class) : EnumSet.copyOf(f); }
        boolean fits(Request r) { return capacity >= r.capacity() && features.containsAll(r.features()); }
    }
    interface RoomSelector { List<Room> order(List<Room> candidates, Request r); } // strategy: which fitting room to try first
    static RoomSelector bestFit() { return (c, r) -> c.stream().sorted(Comparator.comparingInt((Room x) -> x.capacity).thenComparing(x -> x.id)).toList(); }
    static RoomSelector nearFloor(int floor) { return (c, r) -> c.stream().sorted(Comparator.comparingInt((Room x) -> Math.abs(x.floor - floor)).thenComparingInt(x -> x.capacity).thenComparing(x -> x.id)).toList(); }
    interface Listener { void on(String event, Booking b); }          // observer: email/calendar invites

    static class Scheduler {
        final Map<String, Room> rooms = new ConcurrentHashMap<>();
        final Map<String, Calendar> people = new ConcurrentHashMap<>();
        final Map<String, Booking> bookings = new ConcurrentHashMap<>();
        final List<Listener> listeners = new CopyOnWriteArrayList<>();
        final AtomicInteger seq = new AtomicInteger();
        RoomSelector selector = bestFit();

        Room addRoom(String id, int cap, int floor, Feature... f) { Room r = new Room(id, cap, floor, Set.of(f)); rooms.put(id, r); return r; }
        Calendar person(String p) { return people.computeIfAbsent(p, k -> new Calendar()); }

        static boolean overlaps(Slot a, Slot b) { return a.start() < b.end() && b.start() < a.end(); } // touching ends do not overlap
        boolean free(Calendar c, Slot s) {                             // O(log n): only the neighbours can overlap
            Map.Entry<Long, Booking> before = c.byStart.floorEntry(s.start());       // last meeting starting at or before s
            if (before != null && overlaps(before.getValue().slot(), s)) return false;
            Map.Entry<Long, Booking> after = c.byStart.ceilingEntry(s.start());      // first meeting starting at or after s
            return after == null || !overlaps(after.getValue().slot(), s);
        }
        List<Calendar> lockOrder(Room room, Set<String> ppl) {         // global order: the room first, then people by name
            List<Calendar> cs = new ArrayList<>(); cs.add(room.cal); for (String p : new TreeSet<>(ppl)) cs.add(person(p)); return cs;
        }

        Booking book(Request r) {                                       // pick a room with the strategy, all checks under locks
            List<Room> fitting = rooms.values().stream().filter(x -> x.fits(r)).toList();
            if (fitting.isEmpty()) throw new BookingException("no room has capacity " + r.capacity() + " and " + r.features());
            for (Room room : selector.order(fitting, r)) {
                List<Booking> made = tryBook(room, r.organizer(), r.attendees(), List.of(r.slot()), null);
                if (made != null) return made.get(0);
            }
            throw new BookingException("no fitting room free at " + r.slot());
        }
        List<Booking> bookWeekly(String roomId, String organizer, Set<String> attendees, Slot first, int count) { // all or nothing
            List<Slot> slots = new ArrayList<>();
            for (int i = 0; i < count; i++) slots.add(new Slot(first.start() + i * 7L * 24 * 60, first.end() + i * 7L * 24 * 60));
            List<Booking> made = tryBook(room(roomId), organizer, attendees, slots, "S" + seq.incrementAndGet());
            if (made == null) throw new BookingException("series conflicts; nothing booked");
            return made;
        }
        Room room(String id) { Room r = rooms.get(id); if (r == null) throw new BookingException("no room " + id); return r; }

        List<Booking> tryBook(Room room, String organizer, Set<String> attendees, List<Slot> slots, String series) {
            Set<String> ppl = new TreeSet<>(attendees); ppl.add(organizer);
            List<Calendar> locks = lockOrder(room, ppl);
            for (Calendar c : locks) c.lock.lock();
            try {
                if (!allFree(room, ppl, slots)) return null;            // check everything first ...
                List<Booking> made = new ArrayList<>();
                for (Slot s : slots) {                                  // ... then write everything
                    Booking b = new Booking("B" + seq.incrementAndGet(), room.id, organizer, Set.copyOf(attendees), s, series);
                    room.cal.byStart.put(s.start(), b); for (String p : ppl) person(p).byStart.put(s.start(), b);
                    bookings.put(b.id(), b); made.add(b);
                }
                for (Booking b : made) for (Listener l : listeners) l.on("BOOKED", b);
                return made;
            } finally { for (int i = locks.size() - 1; i >= 0; i--) locks.get(i).lock.unlock(); }
        }
        boolean allFree(Room room, Set<String> ppl, List<Slot> slots) {
            for (Slot s : slots) { if (!free(room.cal, s)) return false; for (String p : ppl) if (!free(person(p), s)) return false; }
            return true;
        }
        void cancel(String bookingId) {
            Booking b = bookings.get(bookingId); if (b == null) throw new BookingException("no booking " + bookingId);
            List<Calendar> locks = lockOrder(room(b.roomId()), b.people());
            for (Calendar c : locks) c.lock.lock();
            try {
                if (bookings.remove(bookingId) == null) return;          // someone cancelled it first
                room(b.roomId()).cal.byStart.remove(b.slot().start(), b);
                for (String p : b.people()) person(p).byStart.remove(b.slot().start(), b);
            } finally { for (int i = locks.size() - 1; i >= 0; i--) locks.get(i).lock.unlock(); }
            for (Listener l : listeners) l.on("CANCELLED", b);
        }
        void cancelSeries(String seriesId) { for (Booking b : List.copyOf(bookings.values())) if (seriesId.equals(b.seriesId())) cancel(b.id()); }
        Optional<Slot> suggest(Set<String> ppl, int capacity, Set<Feature> f, int minutes, long dayStart, long dayEnd, int step) { // earliest slot where people and a room are free
            for (long t = dayStart; t + minutes <= dayEnd; t += step) {
                Slot s = new Slot(t, t + minutes);
                boolean peopleFree = ppl.stream().allMatch(p -> free(person(p), s));
                if (peopleFree && rooms.values().stream().anyMatch(r -> r.fits(new Request("", Set.of(), s, capacity, f)) && free(r.cal, s))) return Optional.of(s);
            }
            return Optional.empty();
        }
        List<String> agenda(String roomId) { List<String> out = new ArrayList<>(); for (Booking b : room(roomId).cal.byStart.values()) out.add(b.slot() + " " + b.organizer()); return out; }
    }

    // ---------- mutants: each one breaks one rule ----------
    static class TouchingConflicts extends Scheduler { boolean free(Calendar c, Slot s) { for (Booking b : c.byStart.values()) if (b.slot().start() <= s.end() && s.start() <= b.slot().end()) return false; return true; } } // back-to-back rejected
    static class OnlyLooksBack extends Scheduler { boolean free(Calendar c, Slot s) { var e = c.byStart.floorEntry(s.start()); return e == null || !overlaps(e.getValue().slot(), s); } } // misses a meeting starting inside s
    static class FirstFit extends Scheduler { { selector = (c, r) -> c.stream().sorted(Comparator.comparing((Room x) -> x.id)).toList(); } } // ignores size: wastes big rooms
    static class SeriesNotAtomic extends Scheduler { boolean allFree(Room room, Set<String> ppl, List<Slot> slots) { return super.allFree(room, ppl, slots.subList(0, 1)); } } // checks only the first week
    static class NoLocks extends Scheduler { List<Calendar> lockOrder(Room room, Set<String> ppl) { return List.of(); }
        boolean allFree(Room room, Set<String> ppl, List<Slot> slots) { boolean ok = super.allFree(room, ppl, slots); try { Thread.sleep(1); } catch (InterruptedException e) { } return ok; } } // check-then-act race (sleep widens the window)
    static class CancelKeepsPeopleBusy extends Scheduler { void cancel(String id) { Booking b = bookings.remove(id); room(b.roomId()).cal.byStart.remove(b.slot().start(), b); } } // attendees stay "busy"

    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (BookingException e) { return true; } }
    static final LocalDateTime DAY = LocalDateTime.of(2026, 12, 7, 0, 0); // a Monday
    static Slot at(int h1, int m1, int h2, int m2) { return Slot.of(DAY.withHour(h1).withMinute(m1), DAY.withHour(h2).withMinute(m2)); }
    static Request req(String org, int cap, Slot s, Feature... f) { return new Request(org, Set.of(), s, cap, f.length == 0 ? Set.of() : Set.of(f)); }
    static Scheduler office(Supplier<Scheduler> f) { Scheduler s = f.get(); s.addRoom("Huddle", 4, 1); s.addRoom("Board", 12, 2, Feature.VIDEO, Feature.PROJECTOR); s.addRoom("Lab", 6, 1, Feature.WHITEBOARD); return s; }
    static Scheduler oneRoom(Supplier<Scheduler> f) { Scheduler s = f.get(); s.addRoom("R", 10, 1); return s; }
    static final ThreadFactory DAEMON = r -> { Thread t = new Thread(r); t.setDaemon(true); return t; };
    static final Map<String, Predicate<Supplier<Scheduler>>> TESTS = new LinkedHashMap<>();
    static {
        TESTS.put("overlapping booking in the same room rejected", f -> { Scheduler s = oneRoom(f); s.book(req("a", 2, at(10, 0, 11, 0))); return throwsIt(() -> s.book(req("b", 2, at(10, 30, 11, 30)))); });
        TESTS.put("back-to-back meetings allowed (end == start)", f -> { Scheduler s = oneRoom(f); s.book(req("a", 2, at(10, 0, 11, 0))); s.book(req("b", 2, at(11, 0, 12, 0))); s.book(req("c", 2, at(9, 0, 10, 0))); return s.agenda("R").size() == 3; });
        TESTS.put("a meeting starting inside the new slot is found", f -> { Scheduler s = oneRoom(f); s.book(req("a", 2, at(10, 30, 10, 45))); return throwsIt(() -> s.book(req("b", 2, at(10, 0, 11, 0)))); });
        TESTS.put("a new slot inside a long meeting is rejected", f -> { Scheduler s = oneRoom(f); s.book(req("a", 2, at(9, 0, 17, 0))); return throwsIt(() -> s.book(req("b", 2, at(12, 0, 12, 30)))); });
        TESTS.put("best fit: smallest room with capacity and features", f -> { Scheduler s = office(f); return s.book(req("a", 3, at(10, 0, 11, 0))).roomId().equals("Huddle") && s.book(req("b", 5, at(10, 0, 11, 0))).roomId().equals("Lab") && s.book(req("c", 2, at(12, 0, 13, 0), Feature.VIDEO)).roomId().equals("Board"); });
        TESTS.put("capacity exactly equal is enough", f -> { Scheduler s = office(f); return s.book(req("a", 4, at(10, 0, 11, 0))).roomId().equals("Huddle"); });
        TESTS.put("falls back to the next fitting room when the best is busy", f -> { Scheduler s = office(f); s.book(req("a", 3, at(10, 0, 11, 0))); return s.book(req("b", 3, at(10, 0, 11, 0))).roomId().equals("Lab"); });
        TESTS.put("no fitting room: clear error", f -> { Scheduler s = office(f); return throwsIt(() -> s.book(req("a", 50, at(10, 0, 11, 0)))) && throwsIt(() -> s.book(req("b", 2, at(10, 0, 11, 0), Feature.WHITEBOARD, Feature.VIDEO))); });
        TESTS.put("end before start rejected", f -> throwsIt(() -> at(11, 0, 10, 0)) && throwsIt(() -> at(10, 0, 10, 0)));
        TESTS.put("a busy attendee blocks the booking; cancel frees room and people", f -> { Scheduler s = office(f); Booking b = s.book(new Request("a", Set.of("x"), at(10, 0, 11, 0), 2, Set.of()));
            boolean blocked = throwsIt(() -> s.book(new Request("b", Set.of("x"), at(10, 30, 11, 30), 2, Set.of()))); s.cancel(b.id());
            Booking c = s.book(new Request("b", Set.of("x"), at(10, 30, 11, 30), 2, Set.of())); return blocked && c.roomId().equals("Huddle"); });
        TESTS.put("weekly series: all or nothing", f -> { Scheduler s = oneRoom(f); s.book(req("z", 2, Slot.of(DAY.plusWeeks(2).withHour(9), DAY.plusWeeks(2).withHour(10))));
            boolean failed = throwsIt(() -> s.bookWeekly("R", "a", Set.of(), at(9, 0, 10, 0), 4)); return failed && s.agenda("R").size() == 1; });
        TESTS.put("weekly series books N weeks and cancels as one", f -> { Scheduler s = oneRoom(f); List<Booking> bs = s.bookWeekly("R", "a", Set.of("x"), at(9, 0, 10, 0), 4);
            boolean four = s.agenda("R").size() == 4 && s.person("x").byStart.size() == 4; s.cancelSeries(bs.get(0).seriesId()); return four && s.agenda("R").isEmpty() && s.person("x").byStart.isEmpty(); });
        TESTS.put("suggest: earliest slot when everyone and a room are free", f -> { Scheduler s = office(f); s.book(new Request("x", Set.of(), at(9, 0, 10, 0), 2, Set.of())); s.book(new Request("y", Set.of(), at(9, 30, 11, 0), 2, Set.of()));
            Optional<Slot> o = s.suggest(Set.of("x", "y"), 2, Set.of(), 30, at(9, 0, 18, 0).start(), at(9, 0, 18, 0).end(), 15); return o.isPresent() && o.get().equals(at(11, 0, 11, 30)); });
        TESTS.put("observer hears book and cancel", f -> { Scheduler s = oneRoom(f); List<String> ev = new ArrayList<>(); s.listeners.add((e, b) -> ev.add(e)); Booking b = s.book(req("a", 2, at(10, 0, 11, 0))); s.cancel(b.id()); return ev.equals(List.of("BOOKED", "CANCELLED")); });
        TESTS.put("16 threads race for one room and slot: exactly one wins", f -> { Scheduler s = oneRoom(f); ExecutorService ex = Executors.newFixedThreadPool(16, DAEMON); CountDownLatch go = new CountDownLatch(1); AtomicInteger wins = new AtomicInteger(); List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 16; i++) { String who = "u" + i; fs.add(ex.submit(() -> { try { go.await(); s.book(req(who, 2, at(10, 0, 11, 0))); wins.incrementAndGet(); } catch (BookingException | InterruptedException e) { } })); }
            go.countDown(); try { for (Future<?> x : fs) x.get(5, TimeUnit.SECONDS); return wins.get() == 1 && s.agenda("R").size() == 1; } catch (Exception e) { return false; } finally { ex.shutdownNow(); } });
        TESTS.put("8 threads, 3 rooms, same slot, shared attendee pairs: no double booking, no deadlock", f -> { Scheduler s = office(f); ExecutorService ex = Executors.newFixedThreadPool(8, DAEMON); CountDownLatch go = new CountDownLatch(1); AtomicInteger wins = new AtomicInteger(); List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 8; i++) { String org = "o" + i; Set<String> att = Set.of("p" + (i % 4), "p" + ((i + 1) % 4)); fs.add(ex.submit(() -> { try { go.await(); for (int k = 0; k < 50; k++) { try { s.book(new Request(org, att, at(8, k, 8, k + 1), 2, Set.of())); wins.incrementAndGet(); } catch (BookingException e) { } } } catch (InterruptedException e) { } })); }
            go.countDown(); try { for (Future<?> x : fs) x.get(5, TimeUnit.SECONDS); } catch (Exception e) { return false; } finally { ex.shutdownNow(); }
            int inRooms = s.rooms.values().stream().mapToInt(r -> r.cal.byStart.size()).sum();
            boolean peopleOk = s.people.values().stream().allMatch(c -> { long prev = Long.MIN_VALUE; for (Booking b : c.byStart.values()) { if (b.slot().start() < prev) return false; prev = b.slot().end(); } return true; });
            return inRooms == wins.get() && peopleOk && wins.get() <= 3 * 50 && wins.get() >= 50; });
    }
    static int failures(Supplier<Scheduler> f, boolean print) {
        int bad = 0; for (var t : TESTS.entrySet()) { boolean ok; try { ok = t.getValue().test(f); } catch (RuntimeException e) { ok = false; } if (!ok) bad++; if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); } return bad;
    }

    public static void main(String[] args) {
        Scheduler s = office(Scheduler::new);
        s.listeners.add((e, b) -> System.out.println("  notify " + e + ": " + b.id() + " " + b.roomId() + " " + b.slot() + " by " + b.organizer() + " with " + b.attendees()));
        Booking standup = s.book(new Request("asha", Set.of("ravi", "meena"), at(9, 30, 9, 45), 3, Set.of()));
        Booking review = s.book(new Request("ravi", Set.of("asha"), at(10, 0, 11, 0), 8, Set.of(Feature.PROJECTOR)));
        System.out.println("standup room=" + standup.roomId() + ", review room=" + review.roomId());
        System.out.println("meena at 9:40 elsewhere: " + (throwsIt(() -> s.book(new Request("meena", Set.of(), at(9, 40, 10, 0), 2, Set.of()))) ? "rejected (meena is busy)" : "ALLOWED"));
        List<Booking> oneOnOne = s.bookWeekly("Lab", "asha", Set.of("meena"), at(15, 0, 15, 30), 3);
        System.out.println("weekly 1:1 booked " + oneOnOne.size() + " times, series " + oneOnOne.get(0).seriesId());
        System.out.println("suggest 45 min for asha+ravi+meena from 9:15: " + s.suggest(Set.of("asha", "ravi", "meena"), 3, Set.of(), 45, at(9, 15, 18, 0).start(), at(9, 0, 18, 0).end(), 15).map(Slot::toString).orElse("none"));
        s.cancel(review.id());
        System.out.println("Board agenda after cancelling the review: " + s.agenda("Board"));
        System.out.println("tests on the real design:");
        int bad = failures(Scheduler::new, true); System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed");
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<Scheduler>> m = new LinkedHashMap<>();
        m.put("touching meetings treated as overlapping", TouchingConflicts::new); m.put("only the previous meeting checked", OnlyLooksBack::new); m.put("first fit instead of best fit", FirstFit::new);
        m.put("series checks only week 1", SeriesNotAtomic::new); m.put("no locks (check-then-act race)", NoLocks::new); m.put("cancel leaves attendees busy", CancelKeepsPeopleBusy::new);
        for (var e : m.entrySet()) System.out.println("  " + e.getKey() + ": " + (failures(e.getValue(), false) > 0 ? "killed" : "SURVIVED"));
    }
}
```

Real output (JDK 21):

```text
  notify BOOKED: B1 Huddle 2026-12-07 09:30-09:45 by asha with [meena, ravi]
  notify BOOKED: B2 Board 2026-12-07 10:00-11:00 by ravi with [asha]
standup room=Huddle, review room=Board
meena at 9:40 elsewhere: rejected (meena is busy)
  notify BOOKED: B4 Lab 2026-12-07 15:00-15:30 by asha with [meena]
  notify BOOKED: B5 Lab 2026-12-14 15:00-15:30 by asha with [meena]
  notify BOOKED: B6 Lab 2026-12-21 15:00-15:30 by asha with [meena]
weekly 1:1 booked 3 times, series S3
suggest 45 min for asha+ravi+meena from 9:15: 2026-12-07 11:00-11:45
  notify CANCELLED: B2 Board 2026-12-07 10:00-11:00 by ravi with [asha]
Board agenda after cancelling the review: []
tests on the real design:
  pass  overlapping booking in the same room rejected
  pass  back-to-back meetings allowed (end == start)
  pass  a meeting starting inside the new slot is found
  pass  a new slot inside a long meeting is rejected
  pass  best fit: smallest room with capacity and features
  pass  capacity exactly equal is enough
  pass  falls back to the next fitting room when the best is busy
  pass  no fitting room: clear error
  pass  end before start rejected
  pass  a busy attendee blocks the booking; cancel frees room and people
  pass  weekly series: all or nothing
  pass  weekly series books N weeks and cancels as one
  pass  suggest: earliest slot when everyone and a room are free
  pass  observer hears book and cancel
  pass  16 threads race for one room and slot: exactly one wins
  pass  8 threads, 3 rooms, same slot, shared attendee pairs: no double booking, no deadlock
  16/16 passed
mutants (each must be killed):
  touching meetings treated as overlapping: killed
  only the previous meeting checked: killed
  first fit instead of best fit: killed
  series checks only week 1: killed
  no locks (check-then-act race): killed
  cancel leaves attendees busy: killed
```

## 8. How the built-in pieces work inside
> **In one line:** what each library call does underneath, an equivalent written by hand, and its cost.
>
> **Picture:** the clock with its back cover off.

`TreeMap.floorEntry` / `ceilingEntry` walk down a red-black tree (a binary search tree kept balanced by colour rules, height ≤ about 2·log₂ n), remembering the best candidate so far. On a sorted array the same idea is a binary search:

```java
import java.util.*;                                                    // TreeMap, Random, Arrays

public class FloorCeiling {                                            // what TreeMap.floorKey / ceilingKey do, written by hand on a sorted array
    static Long floor(long[] a, long x) {                              // largest a[i] <= x, or null
        int lo = 0, hi = a.length - 1; Long best = null;
        while (lo <= hi) { int mid = (lo + hi) >>> 1; if (a[mid] <= x) { best = a[mid]; lo = mid + 1; } else hi = mid - 1; }
        return best;
    }
    static Long ceiling(long[] a, long x) {                            // smallest a[i] >= x, or null
        int lo = 0, hi = a.length - 1; Long best = null;
        while (lo <= hi) { int mid = (lo + hi) >>> 1; if (a[mid] >= x) { best = a[mid]; hi = mid - 1; } else lo = mid + 1; }
        return best;
    }
    public static void main(String[] args) {
        TreeMap<Long, String> day = new TreeMap<>(Map.of(540L, "09:00 standup", 600L, "10:00 review", 840L, "14:00 demo")); // minutes after midnight
        System.out.println("floorEntry(610)   = " + day.floorEntry(610L) + "   (the meeting that started last at or before 10:10)");
        System.out.println("ceilingEntry(610) = " + day.ceilingEntry(610L) + "   (the next meeting starting at or after 10:10)");
        System.out.println("floorEntry(500)   = " + day.floorEntry(500L) + "   (nothing before 08:20)");
        Random r = new Random(22); int agree = 0, n = 100_000;         // same answers as TreeMap on random data
        for (int t = 0; t < n; t++) {
            TreeSet<Long> set = new TreeSet<>(); int size = r.nextInt(20); while (set.size() < size) set.add((long) r.nextInt(100));
            long[] a = set.stream().mapToLong(Long::longValue).toArray(); long x = r.nextInt(110) - 5;
            if (Objects.equals(floor(a, x), set.floor(x)) && Objects.equals(ceiling(a, x), set.ceiling(x))) agree++;
        }
        System.out.println("hand-written binary search agreed with TreeSet on " + agree + "/" + n + " random queries");
    }
}
```

Real output (JDK 21):

```text
floorEntry(610)   = 600=10:00 review   (the meeting that started last at or before 10:10)
ceilingEntry(610) = 840=14:00 demo   (the next meeting starting at or after 10:10)
floorEntry(500)   = null   (nothing before 08:20)
hand-written binary search agreed with TreeSet on 100000/100000 random queries
```

| Call | What it does inside | Equivalent by hand | Cost |
|---|---|---|---|
| `TreeMap.put(k, v)` | walk down comparing keys, insert a red leaf, then recolour/rotate to keep balance | insert into a sorted array with a shift (O(n)) | O(log n) |
| `TreeMap.floorEntry(k)` / `ceilingEntry(k)` | walk down; when the node's key ≤ k (floor) remember it and go right, else go left | `floor` / `ceiling` binary search above | O(log n) |
| `TreeMap.remove(k, v)` | removes only if the current value equals `v` (Map default method: get, compare, remove) | `if (Objects.equals(m.get(k), v)) m.remove(k)` | O(log n) |
| `TreeMap.values()` | in-order traversal: ascending keys | recursive left, node, right | O(n) for all |
| `EnumSet.copyOf` / `containsAll` | an `EnumSet` of ≤ 64 constants is one `long` bit mask; `containsAll` of another EnumSet is `(other & ~mine) == 0` | `long mask; mask \|= 1L << e.ordinal()` | O(1) |
| `ConcurrentHashMap.computeIfAbsent` | locks only the bin of that key while creating the value, so two threads never create two calendars for one person | `synchronized (bin) { v = get(k); if (v == null) put(k, v = make()); }` | O(1) average |
| `ReentrantLock.lock / unlock` | an atomic compare-and-set on a state counter; on contention the thread parks in a queue (AQS) | `while (!state.compareAndSet(0, 1)) park();` | O(1) uncontended |
| `CopyOnWriteArrayList` | every write copies the array; reads iterate a snapshot without locks (good for rarely changed listener lists) | `volatile Object[] a; add: a = Arrays.copyOf(a, n+1)` | read O(1), write O(n) |
| `CountDownLatch` | a shared counter; `await` parks until it reaches 0 (used to start all racing threads at once) | `synchronized wait/notifyAll` on a counter | O(1) |
| `Comparator.comparingInt(...).thenComparing(...)` | builds a comparator that compares the first key, and only on a tie the next | `(a, b) -> a.cap != b.cap ? Integer.compare(a.cap, b.cap) : a.id.compareTo(b.id)` | O(1) per compare; sorting O(r log r) |
| `LocalDateTime.toEpochSecond(ZoneOffset.UTC)` | days since 1970 × 86,400 + seconds of the day, minus the offset | arithmetic on year/month/day | O(1) |

## 9. Dry run of the demo
> **In one line:** follow the first lines of output by hand.
>
> **Picture:** tracing the clerk's pen on the timetable.

Rooms: Huddle (4 seats, floor 1), Lab (6, floor 1, whiteboard), Board (12, floor 2, video + projector).

| Step | What the code does | Result |
|---|---|---|
| standup: asha + ravi, meena, 09:30–09:45, 3 seats | fitting rooms: all three; best fit orders Huddle (4), Lab (6), Board (12); Huddle's calendar empty; people free | B1 in Huddle |
| review: ravi + asha, 10:00–11:00, 8 seats, projector | only Board fits | B2 in Board |
| meena 09:40–10:00 | for each fitting room: meena's calendar `floorEntry(09:40)` = standup 09:30–09:45, overlaps → not free | rejected (no seq number used, which is why the next id is S3) |
| weekly 1:1 asha + meena in Lab at 15:00, 3 weeks | builds 3 slots 7 days apart; checks all 3 for Lab, asha, meena; then writes all 3 | S3: B4, B5, B6 |
| suggest 45 min for all three from 09:15, step 15 | 09:15, 09:30 clash with the standup; 09:45 … 10:45 clash with the review (asha, ravi until 11:00); 11:00–11:45 free and Huddle fits | 11:00–11:45 |
| cancel B2 | lock Board, then asha, ravi; remove from all three calendars; notify | Board agenda empty |

Conflict check by hand for "a meeting starting inside the new slot" (test 3): calendar has 10:30–10:45; new slot 10:00–11:00. `floorEntry(10:00)` = none. `ceilingEntry(10:00)` = 10:30–10:45, and 10:30 < 11:00 → overlap → rejected. The mutant that only looks back (`floorEntry`) misses it.

## 10. Concurrency
> **In one line:** lock the room and every person in one fixed order, check, write, unlock.
>
> **Picture:** two teachers both reaching for the hall key; the office says "always take the hall key before any teacher's diary, and diaries in alphabetical order".

- **Race without locks:** threads T1 and T2 both run "is Room R free at 10:00?" → both see yes → both insert. The `NoLocks` mutant shows it (its `Thread.sleep(1)` between check and write only widens the window; the race exists without it).
- **Why lock people too:** two bookings in different rooms can share an attendee; without the person's lock, both could put that person in two meetings at once.
- **Why one order:** booking X locks (Room A, then person p), booking Y locks (Room B, then p): fine. If anyone locked a person before a room, X could hold p and wait for a room Y holds while Y waits for p. Sorting removes that circle. The 8-thread test uses shared attendee pairs and finishes within its 5-second timeout.
- **Granularity:** per-room and per-person locks let unrelated bookings run in parallel; a single global lock would also be correct, but every booking in the company would queue behind one lock.
- **In a database:** the same idea becomes a unique constraint or an exclusion constraint on (room, time range) (PostgreSQL's `EXCLUDE USING gist (room WITH =, during WITH &&)`, as I know it, not re-run today), or `SELECT ... FOR UPDATE` on the room row in a fixed order.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up should touch one or two classes.
>
> **Picture:** adding a new shelf to a bookcase without rebuilding it.

| Follow-up | Change |
|---|---|
| "Prefer rooms on my floor" | new `RoomSelector` (`nearFloor(f)` already exists) |
| "10 minutes of cleaning between meetings" | widen the slot by the buffer inside `free()` checks only for the room's calendar |
| "Tell me why it failed" | return a result object with reasons (room busy vs which attendee is busy) instead of one exception message |
| "Release rooms nobody checks into within 10 minutes" | a scheduled job cancels bookings with no check-in; uses `cancel` |
| "Cancel just the 3rd week of a series" | `cancel(bookingId)` on that occurrence already works; keep the series id for "edit all following" |
| "Daily / monthly recurrence" | a `Recurrence` strategy that yields slots; `tryBook` stays the same |
| "Time zones" | store UTC minutes (as here), convert at the edges |
| "Waitlist for a busy room" | an observer on CANCELLED that offers the slot to the first waiter |

## 12. Common mistakes
> **In one line:** the bugs interviewers look for.
>
> **Picture:** the classic timetable clashes.

1. Closed intervals or `<=` in the overlap test: back-to-back meetings rejected (mutant 1).
2. Checking only the previous meeting: misses one that starts inside the new slot (mutant 2).
3. Scanning every booking for each check: O(n), slow for busy rooms (correct but not what they want).
4. First fit instead of best fit: a 2-person chat takes the 12-seat boardroom (mutant 3).
5. Booking a series week by week and stopping at the first clash: half a series is booked (mutant 4).
6. Check-then-act without a lock (mutant 5).
7. Locking rooms and people in request order: deadlocks under load.
8. Cancel removing the room booking but not the people's entries: people stay "busy" (mutant 6).
9. Storing local times without a zone: daylight-saving days break overlap checks.
10. Keying a calendar by start time and allowing overlaps elsewhere: two bookings with the same start would overwrite each other. Here overlap checks run first, so a calendar never holds two bookings with one start.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the pilot's pre-flight card.

- [ ] Half-open slots, `end > start` validated
- [ ] Overlap test written correctly, touching allowed
- [ ] Neighbour check with floor and ceiling (both!)
- [ ] Capacity ≥ needed, features ⊆ room features
- [ ] Best fit (or another strategy) with a tie-break
- [ ] People's calendars checked, not just rooms
- [ ] Series all-or-nothing
- [ ] Cancel cleans room and people; cancel twice is safe
- [ ] Locks: room then people sorted; unlock in `finally`
- [ ] Suggest: earliest slot, people and a fitting room
- [ ] Notifications after the write
- [ ] Tests: boundaries, races, mutants

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flash cards.

1. **Why half-open intervals?** Back-to-back meetings share an endpoint but no minute; `[start, end)` makes that natural and the overlap test simple.
2. **How do you check a conflict in O(log n)?** Keep bookings sorted by start; only the floor and ceiling neighbours of the new start can overlap, because bookings in one calendar never overlap each other.
3. **How do you choose a room?** Filter by capacity and features, then order with a strategy; best fit keeps big rooms for big meetings.
4. **How is a recurring meeting booked safely?** Generate all occurrences, check them all under the locks, then write them all; on any clash write none.
5. **How do you prevent double booking under concurrency?** Lock the room's calendar (and people's) around check-and-write; in a database, a constraint or row lock.
6. **How do you avoid deadlock?** One global lock order: room first, then people sorted by name; release in reverse.
7. **Why lock people as well as rooms?** Two meetings in different rooms can share a person.
8. **How does "suggest a time" work and what does it cost?** Step through the window; for each candidate check every person and the fitting rooms: O(steps × (people + rooms) × log n). For big searches, merge everyone's busy lists into free gaps first.
9. **How do you scale this across offices?** Partition by building or room; people's calendars live in a calendar service; booking becomes a small transaction across the room and attendee rows, or attendee clashes become warnings (as real calendars often do).
10. **What would you change for "attendees may double-book, only rooms are exclusive"?** Drop the people check (or make it a warning), keep only the room lock; simpler and more parallel.
11. **Where do notifications go?** An observer after the write; in production via an outbox so an invite is never sent for a booking that rolled back.
12. **How do you test it?** Boundary tests (touching, containing, inside), strategy tests, series atomicity, cancel cleanup, thread races with a start latch, and mutants proving each test catches its bug.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the facilities team's complaint box.

1. **"I can't book 11:00–12:00 although the 10:00 meeting ends at 11:00."** The overlap test uses `<=`. Switch to half-open semantics and add a boundary test.
2. **The 12-seat boardroom is always taken by 1:1s.** First-fit selection. Use best fit and a minimum-occupancy rule for big rooms.
3. **Two teams show up to the same room.** Concurrent bookings without a lock or constraint. Lock, or a DB exclusion constraint on (room, range).
4. **Under load, booking requests hang forever.** Two code paths lock in different orders (cancel locked people before the room). Make one helper produce the lock order and use it everywhere.
5. **A weekly series was half booked; weeks 3 and 4 are missing.** Booked occurrence by occurrence. Check all first, then write all, inside one lock scope or transaction.
6. **Meena gets "no room free" but rooms are empty; she is the one who is busy.** The error does not say why. Return reasons per check.
7. **After daylight saving, meetings shift by an hour or clash.** Times stored as local times. Store UTC instants; convert for display with the user's zone.
8. **Rooms are booked but empty half the time.** No check-in. Release unclaimed rooms 10 minutes after start and notify the organizer.

## 16. Quick revision
> **In one line:** the design on one sticky note.
>
> **Picture:** the timetable's legend.

- Slot `[start, end)`; overlap `a.s < b.e && b.s < a.e`.
- Calendar = `TreeMap<start, Booking>` per room and per person; check `floorEntry` + `ceilingEntry`: O(log n).
- `book`: filter (capacity, features) → strategy order (best fit) → `tryBook` each until one succeeds.
- `tryBook`: lock room, then people sorted; check all slots; write all; unlock in reverse; notify.
- Series: all-or-nothing because of check-all-then-write-all.
- Cancel: same locks, remove from room and people, notify.
- Suggest: earliest step where people and a fitting room are free.
- 16 tests and 6 mutants: touching, look-back only, first fit, partial series, no locks, cancel cleanup.
