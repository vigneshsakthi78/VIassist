# Day 31: Design a Hotel Reservation System (room types, stays as half-open date ranges, a per-room calendar in a TreeMap, the lowest free room, pricing rules for weekends, a season and long stays, idempotency keys, date changes that never lose the old booking, a cancellation policy, checked against a slow day-by-day model on 2,000 random sequences, an 8-thread race for the last rooms, and 8 mutants)

**Goal:** design the low-level core of a hotel booking system the way LLD rounds ask for it ("design a hotel reservation system"): search availability for a room type and dates, **book** the lowest-numbered free room (never two guests in one room on one night), **price** the stay with rules (Friday and Saturday nights +20 %, the holiday season +50 %, 10 % off stays of 7+ nights), **change dates** without risking the existing booking, and **cancel** with a refund policy (free until 2 days before check-in, then the first night is kept, nothing on or after check-in). A retried request with the same idempotency key must not book a second room. Proved with 12 tests (including 2,000 random sequences compared with a slow model and a 200-request race on 8 threads) and 8 mutants.

**Run:** `java HotelLld.java` on JDK 21 (about a second). **Practice set:** [Day 31 practice problems](day-31-practice-problems.md). Related: [Day 9 BookMyShow](day-09-bookmyshow-seat-booking.md) (seat holds), [Day 22 meeting rooms](day-22-meeting-room-scheduler.md) (interval overlap), [Day 23 coupons](day-23-coupon-discount-engine.md) (pricing rules), and [System Design Day 27](../system-design/day-27-ticket-booking.md) (booking at scale).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `CalendarScale` program in §8 was run too; its counts don't depend on timing. Dates are real `LocalDate`s (6 March 2026 is a Friday, 25 December 2026 a Friday), and "today" is passed in, so every run is the same. No payment, email or database is involved.

**Two bugs caught while building it:** my first season test used 19 December 2026 as a "normal" night, but it's a Saturday, so the weekend rule added 20 % (the test was wrong, not the code); and the first random run crashed the model when a retried key pointed at a **cancelled** booking, a case I hadn't defined. The rule is now explicit: the same key returns `B<id> CANCELLED (same key)` and never books again.

---

## 1. Words you need today
> **In one line:** the vocabulary of hotel booking.
>
> **Picture:** a small seaside guest house with a big paper calendar on the wall, one row per room.

| Word | Meaning |
|---|---|
| room type | `SINGLE`, `DOUBLE`, `SUITE`: what guests book; a base price per night |
| stay | check-in date to check-out date: the nights in between, **[in, out)** |
| night | the date you sleep there; a stay 6–9 March has the nights of the 6th, 7th and 8th |
| half-open range | includes the start, excludes the end: the check-out day is free for the next guest |
| overlap | two stays clash if `aIn < bOut && bIn < aOut` |
| calendar | per room, the bookings sorted by check-in |
| pricing rule | a change to the nightly price (weekend, season) or to the total (long-stay discount) |
| idempotency key | an id sent with a booking request; a retry with the same key gets the same answer |
| refund policy | how much comes back on cancellation, depending on how early |

## 2. Requirements
> **In one line:** agree on the rules before the classes.
>
> **Picture:** the house rules on the back of the guest-house door.

Functional:
- `available(type, in, out)` → the number of rooms of that type free for every night of the stay.
- `book(guest, type, in, out, key)` → `B<id> room <n> <in>..<out> <price>`, or `SOLD_OUT`, or `INVALID` (zero nights or more than 30). The lowest-numbered free room is used. The same key returns the same booking.
- Prices: base per night; Friday and Saturday nights +20 % of base; nights from 20 Dec to 5 Jan inclusive +50 % of base; 7+ nights: 10 % off the total.
- `changeDates(id, in, out)`: keep the same room if it's free for the new dates, else the lowest free room of the same type, else `NO_ROOM (kept …)` with the old booking unchanged.
- `cancel(id, today)`: the full price back if today is at least 2 days before check-in; the price minus the first night if later; nothing on or after check-in; `UNKNOWN` if no such booking.

Non-functional: correct under concurrent requests (never two bookings for one room on one night); deterministic and testable (dates and "today" passed in).

Out of scope (say so): payments, guests and loyalty, overbooking on purpose, room upgrades, partial-stay room moves, a database (all in §11).

## 3. Entities and responsibilities
> **In one line:** a hotel service owning rooms, calendars and bookings, with the rules as overridable hooks.
>
> **Picture:** the receptionist, the wall calendar, the price list and the booking book.

| Class | Responsibility |
|---|---|
| `Hotel` | the operations; calendars per room; bookings by id; keys; the rule hooks |
| `RoomType` (enum) | type and base price |
| `Room` (record) | number and type |
| `Booking` | id, guest, room, dates, price (mutable: date changes move it) |
| rule hooks (`overlaps`, `validStay`, `weekend`, `season`, `longStayNights`, `refund`) | one rule each, so a variant (or a mutant) changes one rule only |

## 4. Class diagram
> **In one line:** one service, three maps, and small value types.
>
> **Picture:** the receptionist's desk with the calendar, the booking book and the key list.

```text
Hotel
 │ rooms: List<Room> (sorted by number)
 │ calendar: Map<roomNumber, TreeMap<checkIn, Booking>>     (no two bookings in one room overlap)
 │ bookings: Map<id, Booking>        byKey: Map<idempotencyKey, Booking>
 │ hooks: overlaps · validStay · weekend · season · longStayNights · refund
 ├── RoomType {SINGLE 3000, DOUBLE 5000, SUITE 12000}
 ├── Room(number, type)
 └── Booking(id, guest, room, in, out, price)
```

## 5. APIs
> **In one line:** five calls.
>
> **Picture:** the five questions guests ask at the desk.

```text
long   available(RoomType t, LocalDate in, LocalDate out)
String book(String guest, RoomType t, LocalDate in, LocalDate out, String key)
String changeDates(int id, LocalDate in, LocalDate out)
String cancel(int id, LocalDate today)
long   price(RoomType t, LocalDate in, LocalDate out)
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines on the guest-house door.

1. **Half-open stays.** `[in, out)`, so one guest can leave on the day the next arrives (mutant `CheckoutDayBlocked` treats the check-out day as taken).
2. **Validate stays.** At least 1 night, at most 30 (mutant `ZeroNightStay` accepts in = out, which would book a room for nothing).
3. **Price per night, by the night's date.** The weekend means **Friday and Saturday nights** (mutant `SundayWeekend`); the season includes the night of 5 January (mutant `SeasonEndsEarly`); the long-stay discount starts at 7 nights (mutant `LongStayFromEight`).
4. **A TreeMap calendar per room.** Finding a clash needs only the bookings just before the stay's check-out (§8), not all bookings.
5. **The lowest free room.** Deterministic (testable) and keeps higher rooms free for long stays; a real hotel might prefer fewer gaps (§11).
6. **Idempotency keys.** A retry returns the first answer (mutant `NoIdempotency` books a second room).
7. **Date changes are all-or-nothing.** Find the new room first, then move; if nothing is free, the old booking stays (mutant `ChangeDropsOld` cancels first and loses it).
8. **A cancellation policy with dates passed in** (mutant `RefundAlwaysFull` ignores the 2-day rule); `synchronized` operations so the check-then-book step is atomic.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working guest house.

```java
import java.time.*; import java.util.*; import java.util.concurrent.*;

// Hotel reservations: room types, stays as half-open date ranges [checkIn, checkOut), a per-room calendar in a TreeMap,
// the lowest free room number of the type, pricing rules (weekend nights, a season, a long-stay discount),
// idempotency keys, date changes that keep the old booking if they fail, and a cancellation policy.
public class HotelLld {
    enum RoomType { SINGLE(3000), DOUBLE(5000), SUITE(12000); final long base; RoomType(long b) { base = b; } }   // base price per night
    record Room(int number, RoomType type) {}
    static final class Booking { final int id; final String guest; Room room; LocalDate in, out; long price;
        Booking(int id, String guest, Room room, LocalDate in, LocalDate out, long price) { this.id = id; this.guest = guest; this.room = room; this.in = in; this.out = out; this.price = price; } }

    static class Hotel {
        final List<Room> rooms; final Map<Integer, TreeMap<LocalDate, Booking>> calendar = new HashMap<>();   // room -> bookings by check-in
        final Map<Integer, Booking> bookings = new HashMap<>(); final Map<String, Booking> byKey = new HashMap<>(); int nextId = 1;
        Hotel(List<Room> rooms) { this.rooms = rooms; for (Room r : rooms) calendar.put(r.number(), new TreeMap<>()); }

        // ----- hooks (each mutant overrides one) -----
        boolean overlaps(LocalDate aIn, LocalDate aOut, LocalDate bIn, LocalDate bOut) { return aIn.isBefore(bOut) && bIn.isBefore(aOut); }   // half-open: checkout day is free
        boolean validStay(LocalDate in, LocalDate out) { return out.isAfter(in) && !out.isAfter(in.plusDays(30)); }   // 1..30 nights
        boolean weekend(LocalDate night) { DayOfWeek d = night.getDayOfWeek(); return d == DayOfWeek.FRIDAY || d == DayOfWeek.SATURDAY; }
        boolean season(LocalDate night) { int m = night.getMonthValue(), day = night.getDayOfMonth(); return (m == 12 && day >= 20) || (m == 1 && day <= 5); }   // Dec 20 - Jan 5 nights
        int longStayNights() { return 7; }
        long refund(Booking b, LocalDate today) {                               // free until 2 days before check-in, then the first night is kept
            if (!today.isBefore(b.in)) return 0;
            return today.plusDays(2).isAfter(b.in) ? b.price - nightPrice(b.room.type(), b.in) : b.price; }
        Booking existing(String key) { return byKey.get(key); }

        long nightPrice(RoomType t, LocalDate night) { long p = t.base; if (weekend(night)) p += t.base * 20 / 100; if (season(night)) p += t.base * 50 / 100; return p; }
        long price(RoomType t, LocalDate in, LocalDate out) {
            long sum = 0; int n = 0; for (LocalDate d = in; d.isBefore(out); d = d.plusDays(1)) { sum += nightPrice(t, d); n++; }
            return n >= longStayNights() ? sum - sum / 10 : sum; }             // 10% off long stays
        boolean free(Room r, LocalDate in, LocalDate out, Booking ignore) {
            // walk back from the last booking starting on or before our checkout; bookings in one room never overlap,
            // so the first one that ends on or before our check-in means everything earlier is clear too
            for (Booking b : calendar.get(r.number()).headMap(out, true).descendingMap().values()) {
                if (b == ignore) continue;
                if (overlaps(in, out, b.in, b.out)) return false;
                if (!b.out.isAfter(in)) return true;
            }
            return true; }

        synchronized long available(RoomType t, LocalDate in, LocalDate out) {
            if (!validStay(in, out)) return 0; return rooms.stream().filter(r -> r.type() == t && free(r, in, out, null)).count(); }
        synchronized String book(String guest, RoomType t, LocalDate in, LocalDate out, String key) {
            Booking old = existing(key); if (old != null) return (bookings.containsKey(old.id) ? describe(old) : "B" + old.id + " CANCELLED") + " (same key)";
            if (!validStay(in, out)) return "INVALID";
            for (Room r : rooms) if (r.type() == t && free(r, in, out, null)) {     // rooms are listed by number: the lowest free one
                Booking b = new Booking(nextId++, guest, r, in, out, price(t, in, out));
                calendar.get(r.number()).put(in, b); bookings.put(b.id, b); byKey.put(key, b); return describe(b); }
            return "SOLD_OUT";
        }
        synchronized String changeDates(int id, LocalDate in, LocalDate out) {
            Booking b = bookings.get(id); if (b == null) return "UNKNOWN"; if (!validStay(in, out)) return "INVALID";
            Room target = free(b.room, in, out, b) ? b.room : null;             // keep the same room if possible
            if (target == null) for (Room r : rooms) if (r.type() == b.room.type() && free(r, in, out, b)) { target = r; break; }
            if (target == null) return "NO_ROOM (kept " + describe(b) + ")";     // the old booking stays untouched
            calendar.get(b.room.number()).remove(b.in); b.room = target; b.in = in; b.out = out; b.price = price(target.type(), in, out);
            calendar.get(target.number()).put(in, b); return describe(b);
        }
        synchronized String cancel(int id, LocalDate today) {
            Booking b = bookings.remove(id); if (b == null) return "UNKNOWN";
            calendar.get(b.room.number()).remove(b.in); return "CANCELLED refund " + refund(b, today);
        }
        String describe(Booking b) { return "B" + b.id + " room " + b.room.number() + " " + b.in + ".." + b.out + " " + b.price; }
    }

    // ---------- mutants ----------
    static class CheckoutDayBlocked extends Hotel { CheckoutDayBlocked(List<Room> r) { super(r); }
        boolean overlaps(LocalDate aIn, LocalDate aOut, LocalDate bIn, LocalDate bOut) { return !aIn.isAfter(bOut) && !bIn.isAfter(aOut); } }
    static class ZeroNightStay extends Hotel { ZeroNightStay(List<Room> r) { super(r); } boolean validStay(LocalDate in, LocalDate out) { return !out.isBefore(in) && !out.isAfter(in.plusDays(30)); } }
    static class SundayWeekend extends Hotel { SundayWeekend(List<Room> r) { super(r); }
        boolean weekend(LocalDate n) { DayOfWeek d = n.getDayOfWeek(); return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY; } }
    static class SeasonEndsEarly extends Hotel { SeasonEndsEarly(List<Room> r) { super(r); }
        boolean season(LocalDate n) { int m = n.getMonthValue(), day = n.getDayOfMonth(); return (m == 12 && day >= 20) || (m == 1 && day < 5); } }
    static class LongStayFromEight extends Hotel { LongStayFromEight(List<Room> r) { super(r); } int longStayNights() { return 8; } }
    static class RefundAlwaysFull extends Hotel { RefundAlwaysFull(List<Room> r) { super(r); } long refund(Booking b, LocalDate today) { return today.isBefore(b.in) ? b.price : 0; } }
    static class NoIdempotency extends Hotel { NoIdempotency(List<Room> r) { super(r); } Booking existing(String key) { return null; } }
    static class ChangeDropsOld extends Hotel { ChangeDropsOld(List<Room> r) { super(r); }
        synchronized String changeDates(int id, LocalDate in, LocalDate out) {   // cancels first, then fails without putting it back
            Booking b = bookings.get(id); if (b == null) return "UNKNOWN"; calendar.get(b.room.number()).remove(b.in);
            String s = super.changeDates(id, in, out); if (s.startsWith("NO_ROOM")) bookings.remove(id); return s; } }

    interface Factory { Hotel make(List<Room> rooms); }
    static List<Room> rooms() { return List.of(new Room(101, RoomType.SINGLE), new Room(102, RoomType.SINGLE), new Room(201, RoomType.DOUBLE),
        new Room(202, RoomType.DOUBLE), new Room(203, RoomType.DOUBLE), new Room(301, RoomType.SUITE)); }
    static LocalDate d(String s) { return LocalDate.parse(s); }

    // ---------- the slow model: a day-by-day grid of who holds each room ----------
    static final class Model {
        final List<Room> rooms = rooms(); final LocalDate start = d("2026-12-01"); final int[][] grid = new int[6][120];   // booking id per room per night
        final Map<Integer, int[]> b = new HashMap<>(); final Map<String, Integer> keys = new HashMap<>(); int next = 1;   // id -> {roomIdx, inDay, outDay, price}
        int day(LocalDate x) { return (int) (x.toEpochDay() - start.toEpochDay()); }
        long night(RoomType t, int dd) { LocalDate x = start.plusDays(dd); int dow = (int) Math.floorMod(x.toEpochDay() + 3, 7L);   // 0 = Monday
            long p = t.base; if (dow == 4 || dow == 5) p += t.base / 5; int m = x.getMonthValue(), dm = x.getDayOfMonth();
            if ((m == 12 && dm >= 20) || (m == 1 && dm <= 5)) p += t.base / 2; return p; }
        long price(RoomType t, int i, int o) { long s = 0; for (int x = i; x < o; x++) s += night(t, x); return o - i >= 7 ? (9 * s + 9) / 10 : s; }   // ceil(0.9 s), the same as s - floor(s / 10)
        boolean freeRoom(int r, int i, int o, int ignore) { for (int x = i; x < o; x++) if (grid[r][x] != 0 && grid[r][x] != ignore) return false; return true; }
        String desc(int id) { int[] v = b.get(id); return "B" + id + " room " + rooms.get(v[0]).number() + " " + start.plusDays(v[1]) + ".." + start.plusDays(v[2]) + " " + v[3]; }
        String book(String g, RoomType t, LocalDate in, LocalDate out, String key) {
            if (keys.containsKey(key)) return (b.containsKey(keys.get(key)) ? desc(keys.get(key)) : "B" + keys.get(key) + " CANCELLED") + " (same key)";
            int i = day(in), o = day(out); if (o <= i || o - i > 30) return "INVALID";
            for (int r = 0; r < 6; r++) if (rooms.get(r).type() == t && freeRoom(r, i, o, 0)) {
                int id = next++; for (int x = i; x < o; x++) grid[r][x] = id; b.put(id, new int[]{r, i, o, (int) price(t, i, o)}); keys.put(key, id); return desc(id); }
            return "SOLD_OUT"; }
        String change(int id, LocalDate in, LocalDate out) {
            int[] v = b.get(id); if (v == null) return "UNKNOWN"; int i = day(in), o = day(out); if (o <= i || o - i > 30) return "INVALID";
            int target = freeRoom(v[0], i, o, id) ? v[0] : -1;
            for (int r = 0; r < 6 && target < 0; r++) if (rooms.get(r).type() == rooms.get(v[0]).type() && freeRoom(r, i, o, id)) target = r;
            if (target < 0) return "NO_ROOM (kept " + desc(id) + ")";
            for (int x = v[1]; x < v[2]; x++) grid[v[0]][x] = 0; for (int x = i; x < o; x++) grid[target][x] = id;
            b.put(id, new int[]{target, i, o, (int) price(rooms.get(target).type(), i, o)}); return desc(id); }
        String cancel(int id, LocalDate today) {
            int[] v = b.remove(id); if (v == null) return "UNKNOWN"; for (int x = v[1]; x < v[2]; x++) grid[v[0]][x] = 0;
            int t = day(today); long ref = t >= v[1] ? 0 : v[1] - t >= 2 ? v[3] : v[3] - night(rooms.get(v[0]).type(), v[1]); return "CANCELLED refund " + ref; }
    }
    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Hotel h = f.make(rooms()); Model m = new Model(); LocalDate base = d("2026-12-01");
        for (int step = 0; step < 40; step++) {
            int k = r.nextInt(10); LocalDate in = base.plusDays(r.nextInt(60)), out = in.plusDays(r.nextInt(12) - 1);
            String a, b;
            if (k < 6) { RoomType t = RoomType.values()[r.nextInt(3)]; String key = "k" + r.nextInt(30); a = h.book("g", t, in, out, key); b = m.book("g", t, in, out, key); }
            else if (k < 8) { int id = 1 + r.nextInt(Math.max(1, m.next)); a = h.changeDates(id, in, out); b = m.change(id, in, out); }
            else { int id = 1 + r.nextInt(Math.max(1, m.next)); LocalDate today = base.plusDays(r.nextInt(60)); a = h.cancel(id, today); b = m.cancel(id, today); }
            if (!a.equals(b)) return false;
        }
        return true;
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static boolean suite(Factory f, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { Hotel h = f.make(rooms()); h.book("ana", RoomType.SUITE, d("2026-03-02"), d("2026-03-05"), "k1");
          check("checkout day is free: a stay can start the day another ends", h.book("ben", RoomType.SUITE, d("2026-03-05"), d("2026-03-07"), "k2").startsWith("B2 room 301"));
          check("overlapping stays in the only suite: sold out", h.book("cy", RoomType.SUITE, d("2026-03-04"), d("2026-03-06"), "k3").equals("SOLD_OUT")); }
        { Hotel h = f.make(rooms());
          check("zero-night and 31-night stays are invalid", h.book("a", RoomType.SINGLE, d("2026-03-02"), d("2026-03-02"), "z").equals("INVALID")
              && h.book("a", RoomType.SINGLE, d("2026-03-01"), d("2026-04-01"), "y").equals("INVALID") && h.available(RoomType.SINGLE, d("2026-03-02"), d("2026-03-02")) == 0); }
        { Hotel h = f.make(rooms());
          check("Friday and Saturday nights cost 20% more (Thu..Mon: 3000+3600+3600+3000)", h.price(RoomType.SINGLE, d("2026-03-05"), d("2026-03-09")) == 13200);
          check("season nights Dec 20 - Jan 5 cost 50% more, inclusive of Jan 5", h.price(RoomType.SINGLE, d("2027-01-05"), d("2027-01-06")) == 4500 && h.price(RoomType.SINGLE, d("2027-01-06"), d("2027-01-07")) == 3000
              && h.price(RoomType.SINGLE, d("2026-12-17"), d("2026-12-18")) == 3000);
          check("7 nights or more: 10% off; 6 nights: none", h.price(RoomType.DOUBLE, d("2026-03-02"), d("2026-03-09")) == (5000 * 5 + 6000 * 2) * 9 / 10
              && h.price(RoomType.DOUBLE, d("2026-03-02"), d("2026-03-08")) == 5000 * 4 + 6000 * 2); }
        { Hotel h = f.make(rooms()); h.book("ana", RoomType.DOUBLE, d("2026-03-10"), d("2026-03-12"), "k");
          check("free cancellation up to 2 days before; later the first night is kept; on or after check-in nothing back",
              h.cancel(1, d("2026-03-08")).equals("CANCELLED refund 10000") && h.book("ana", RoomType.DOUBLE, d("2026-03-10"), d("2026-03-12"), "k2").startsWith("B2")
              && h.cancel(2, d("2026-03-09")).equals("CANCELLED refund 5000") && h.book("ana", RoomType.DOUBLE, d("2026-03-10"), d("2026-03-12"), "k3").startsWith("B3")
              && h.cancel(3, d("2026-03-10")).equals("CANCELLED refund 0") && h.cancel(3, d("2026-03-01")).equals("UNKNOWN")); }
        { Hotel h = f.make(rooms()); String a = h.book("ana", RoomType.SINGLE, d("2026-03-02"), d("2026-03-04"), "same"), b = h.book("ana", RoomType.SINGLE, d("2026-03-02"), d("2026-03-04"), "same");
          check("the same idempotency key returns the same booking, not a second room", b.equals(a + " (same key)") && h.available(RoomType.SINGLE, d("2026-03-02"), d("2026-03-04")) == 1); }
        { Hotel h = f.make(rooms()); h.book("ana", RoomType.SUITE, d("2026-03-02"), d("2026-03-04"), "a"); h.book("ben", RoomType.SUITE, d("2026-03-06"), d("2026-03-08"), "b");
          String r = h.changeDates(1, d("2026-03-05"), d("2026-03-07"));
          check("a date change that can't be met keeps the original booking", r.startsWith("NO_ROOM (kept B1 room 301 2026-03-02..2026-03-04")
              && h.available(RoomType.SUITE, d("2026-03-02"), d("2026-03-04")) == 0 && h.bookings.containsKey(1)); }
        { Hotel h = f.make(rooms()); h.book("a", RoomType.DOUBLE, d("2026-03-02"), d("2026-03-05"), "a"); h.book("b", RoomType.DOUBLE, d("2026-03-06"), d("2026-03-08"), "b");
          check("a date change keeps the same room when it's free, else moves to the lowest free room of the type",
              h.changeDates(1, d("2026-03-03"), d("2026-03-06")).startsWith("B1 room 201") && h.changeDates(1, d("2026-03-05"), d("2026-03-07")).startsWith("B1 room 202")); }
        { boolean ok = true; for (long s = 1; s <= 2_000 && ok; s++) ok = randomRun(f, s); check("2,000 random sequences of 40 operations match the day-by-day model", ok); }
        { Hotel h = f.make(rooms()); ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<String>> fu = new ArrayList<>();
          for (int i = 0; i < 200; i++) { int n = i; fu.add(ex.submit(() -> h.book("g" + n, RoomType.DOUBLE, d("2026-03-02"), d("2026-03-05"), "t" + n))); }
          int ok = 0, sold = 0; Set<Integer> roomsUsed = new HashSet<>();
          for (Future<String> x : fu) try { String r = x.get(); if (r.startsWith("B")) { ok++; roomsUsed.add(Integer.parseInt(r.split(" ")[2])); } else if (r.equals("SOLD_OUT")) sold++; } catch (Exception e) { }
          ex.shutdown(); check("200 threads racing for 3 double rooms: exactly 3 bookings, 3 different rooms, 197 sold out", ok == 3 && roomsUsed.size() == 3 && sold == 197); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Hotel h = new Hotel(rooms());
        System.out.println("demo (prices in rupees; stays are [check-in, check-out)):");
        System.out.println("  ana DOUBLE Fri 6 Mar .. Mon 9 Mar  -> " + h.book("ana", RoomType.DOUBLE, d("2026-03-06"), d("2026-03-09"), "a1") + "  (Fri+Sat at 6000, Sun 5000)");
        System.out.println("  ana again with the same key        -> " + h.book("ana", RoomType.DOUBLE, d("2026-03-06"), d("2026-03-09"), "a1"));
        System.out.println("  ben DOUBLE Mon 9 Mar .. 11 Mar      -> " + h.book("ben", RoomType.DOUBLE, d("2026-03-09"), d("2026-03-11"), "b1") + "  (checkout day reused: same room)");
        System.out.println("  doubles free 7..10 Mar              -> " + h.available(RoomType.DOUBLE, d("2026-03-07"), d("2026-03-10")));
        System.out.println("  cy SUITE 22 Dec .. 29 Dec (7 nights) -> " + h.book("cy", RoomType.SUITE, d("2026-12-22"), d("2026-12-29"), "c1") + "  (season +50%, weekend +20%, 10% off)");
        System.out.println("  dan SUITE 24 Dec .. 26 Dec          -> " + h.book("dan", RoomType.SUITE, d("2026-12-24"), d("2026-12-26"), "d1"));
        System.out.println("  move ana to 8..10 Mar               -> " + h.changeDates(1, d("2026-03-08"), d("2026-03-10")) + "  (room 201 is taken from the 9th)");
        System.out.println("  cancel cy on 21 Dec                 -> " + h.cancel(3, d("2026-12-21")) + "  (inside 2 days: first night kept)");
        System.out.println("  cancel cy again                     -> " + h.cancel(3, d("2026-12-21")));
        System.out.println("tests on the real design:");
        boolean ok = suite(Hotel::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("CheckoutDayBlocked", CheckoutDayBlocked::new); muts.put("ZeroNightStay", ZeroNightStay::new); muts.put("SundayWeekend", SundayWeekend::new); muts.put("SeasonEndsEarly", SeasonEndsEarly::new);
        muts.put("LongStayFromEight", LongStayFromEight::new); muts.put("RefundAlwaysFull", RefundAlwaysFull::new); muts.put("NoIdempotency", NoIdempotency::new); muts.put("ChangeDropsOld", ChangeDropsOld::new);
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
demo (prices in rupees; stays are [check-in, check-out)):
  ana DOUBLE Fri 6 Mar .. Mon 9 Mar  -> B1 room 201 2026-03-06..2026-03-09 17000  (Fri+Sat at 6000, Sun 5000)
  ana again with the same key        -> B1 room 201 2026-03-06..2026-03-09 17000 (same key)
  ben DOUBLE Mon 9 Mar .. 11 Mar      -> B2 room 201 2026-03-09..2026-03-11 10000  (checkout day reused: same room)
  doubles free 7..10 Mar              -> 2
  cy SUITE 22 Dec .. 29 Dec (7 nights) -> B3 room 301 2026-12-22..2026-12-29 117720  (season +50%, weekend +20%, 10% off)
  dan SUITE 24 Dec .. 26 Dec          -> SOLD_OUT
  move ana to 8..10 Mar               -> B1 room 202 2026-03-08..2026-03-10 10000  (room 201 is taken from the 9th)
  cancel cy on 21 Dec                 -> CANCELLED refund 99720  (inside 2 days: first night kept)
  cancel cy again                     -> UNKNOWN
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  CheckoutDayBlocked: killed (3 failing tests)
  ZeroNightStay: killed (2 failing tests)
  SundayWeekend: killed (2 failing tests)
  SeasonEndsEarly: killed (2 failing tests)
  LongStayFromEight: killed (2 failing tests)
  RefundAlwaysFull: killed (2 failing tests)
  NoIdempotency: killed (2 failing tests)
  ChangeDropsOld: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the receptionist's cupboard.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `LocalDate` | an immutable date (year, month, day); `plusDays`, `isBefore`, `getDayOfWeek` | an epoch-day number | O(1) |
| `LocalDate.toEpochDay()` | days since 1970-01-01 (a Thursday, which is why the model adds 3 to get Monday = 0) | - | O(1) |
| `TreeMap.headMap(out, true).descendingMap()` | a view of keys ≤ out, iterated from the largest down; starts with a descent to `out` | a binary search, then walking left | O(log n) to start, O(1) per step |
| `TreeMap.put/remove` | red-black tree insert/delete | a sorted array | O(log n) |
| `HashMap` for bookings and keys | id → booking, key → booking | arrays | O(1) |
| `synchronized` methods | one monitor per hotel; check-and-book is atomic | a `ReentrantLock` | uncontended: cheap |
| `ExecutorService` + `Future.get()` | 8 threads run 200 booking tasks; `get` waits for each result | raw threads + join | - |

How many bookings each approach looks at, on one room with 50,000 bookings and 100,000 "is it free?" questions (`CalendarScale`):

```java
import java.util.*;

// One room with 50,000 bookings laid end to end with small gaps (day numbers), then 100,000 "is it free?" questions.
// Counts how many bookings each approach looks at: a TreeMap walk (as in HotelLld.free) vs scanning a list.
public class CalendarScale {
    public static void main(String[] a) {
        Random r = new Random(31); TreeMap<Integer, int[]> cal = new TreeMap<>(); List<int[]> list = new ArrayList<>(); int day = 0;
        for (int i = 0; i < 50_000; i++) { day += r.nextInt(3); int len = 1 + r.nextInt(4); int[] b = {day, day + len}; cal.put(day, b); list.add(b); day += len; }
        long treeLooks = 0, listLooks = 0; int agree = 0, freeCount = 0;
        for (int q = 0; q < 100_000; q++) {
            int in = r.nextInt(day), out = in + 1 + r.nextInt(3);
            boolean t = true;
            for (int[] b : cal.headMap(out, true).descendingMap().values()) { treeLooks++; if (in < b[1] && b[0] < out) { t = false; break; } if (b[1] <= in) break; }
            boolean l = true; for (int[] b : list) { listLooks++; if (in < b[1] && b[0] < out) { l = false; break; } }   // stops at the first clash
            if (t == l) agree++; if (t) freeCount++;
        }
        System.out.printf("50,000 bookings over %,d days, 100,000 queries (%,d free): answers agreed %,d times%n", day, freeCount, agree);
        System.out.printf("bookings looked at: TreeMap walk %,d (%.1f per query) vs list scan %,d (%,.0f per query)%n", treeLooks, treeLooks / 1e5, listLooks, listLooks / 1e5);
        System.out.println("(the TreeMap also pays O(log n) to find its starting point: about 16 steps for 50,000 entries)");
    }
}
```

Real output (JDK 21):

```text
50,000 bookings over 174,268 days, 100,000 queries (12,593 free): answers agreed 100,000 times
bookings looked at: TreeMap walk 128,685 (1.3 per query) vs list scan 2,819,449,020 (28,194 per query)
(the TreeMap also pays O(log n) to find its starting point: about 16 steps for 50,000 entries)
```

- The TreeMap walk looked at **1.3 bookings per query**; a list scan looked at about **28,000** (and must keep scanning all 50,000 when the room is free). Both answers agreed on all 100,000 queries.
- Why the walk is short: bookings in one room never overlap, so walking back from the last booking that starts on or before our check-out, the first booking that ends on or before our check-in proves everything earlier is clear.

## 9. Dry run of the demo
> **In one line:** follow the demo, line by line.
>
> **Picture:** the receptionist's notebook for one day.

1. ana books a DOUBLE for Fri 6 – Mon 9 March: nights Fri, Sat (6,000 each) and Sun (5,000) = **17,000** in room 201, the lowest double.
2. The same key again: the same booking, marked `(same key)`; no second room.
3. ben books a DOUBLE for 9–11 March: room 201 is free from the 9th (ana checks out that day), so he gets **201** too.
4. Doubles free for 7–10 March: 201 is taken (ana until the 9th, ben from the 9th), so **2** (202 and 203).
5. cy books the SUITE for 22–29 December: every night is in the season (18,000), Fri 25 and Sat 26 also weekend (20,400); 5 × 18,000 + 2 × 20,400 = 130,800, minus 10 % for 7 nights = **117,720**.
6. dan wants the suite for 24–26 December: it overlaps cy's stay → **SOLD_OUT**.
7. ana moves to 8–10 March: room 201 has ben from the 9th, so she moves to **202**, price 10,000 (Sun + Mon).
8. cy cancels on 21 December, one day before check-in: inside the 2-day window, so the first night (18,000) is kept: refund **99,720**. Cancelling again: `UNKNOWN`.

## 10. Concurrency
> **In one line:** "is it free? then take it" must be one atomic step.
>
> **Picture:** two guests at two desks asking for the last room: only one receptionist may write in the calendar at a time.

- Here `book`, `changeDates`, `cancel` and `available` are `synchronized`. In the race test, 200 requests on 8 threads for the same three doubles produced exactly **3 bookings in 3 different rooms and 197 SOLD_OUT**.
- **Finer locks:** one lock per room type (rooms of different types never compete), or per room, taking locks in room-number order when a date change moves between rooms.
- **With a database:** a unique constraint on (room, night) rows, or `SELECT … FOR UPDATE` on the room's rows, or optimistic versioning; as I know it, many systems store **inventory counts per room type per night** and assign actual room numbers at check-in, which makes booking a counter decrement ([System Design Day 27](../system-design/day-27-ticket-booking.md)).

## 11. Extensibility: likely follow-ups
> **In one line:** how the design grows when the interviewer adds rules.
>
> **Picture:** new pages in the guest-house binder.

- **More pricing rules:** make them a list of `PricingRule` strategies (per-night adjustments, then total adjustments) loaded from configuration; the hooks here are the first step.
- **Room assignment strategies:** lowest number (here), fewest gaps (best fit, so long stays still find rooms), guest preferences (floor, view): a `RoomPicker` strategy.
- **Holds:** reserve for 10 minutes while the guest pays, then confirm or release (like seat holds in [Day 9](day-09-bookmyshow-seat-booking.md)).
- **Overbooking:** sell N% more than rooms by type, expecting cancellations; needs counts per night instead of room-level calendars.
- **Multiple hotels:** a `Hotel` per property behind a search service; time zones per property.
- **Payments and refunds:** a payment service with idempotent charges and refunds ([Day 21](day-21-digital-wallet.md)).

## 12. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** complaints in the guest book.

1. Closed ranges: the check-out day blocked for the next guest.
2. Overlap tests with the wrong comparisons (missing contained stays).
3. Pricing by stay start instead of by each night's date.
4. "Weekend" meaning Saturday and Sunday nights (hotels charge Friday and Saturday nights).
5. Checking availability and booking in two unsynchronised steps.
6. No idempotency: double bookings on retries.
7. Date changes that cancel first and fail later.
8. Using `Date`/`Calendar` or time zones for date-only logic; use `LocalDate`.
9. Floating-point money.
10. Scanning every booking for availability.

## 13. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the guest house.

- Zero-night, max-length and reversed stays? Back-to-back stays?
- Overlap cases: before, after, touching, contained, containing?
- Prices: weekends, season boundaries, the long-stay threshold, rounding?
- Refunds: exactly 2 days before, the day before, the check-in day, after?
- Idempotent retries, including after a cancel?
- Date changes: same room, other room, no room (old kept)?
- Concurrency: the last room, two changes into one room?

## 14. Interview questions with answers
> **In one line:** short answers for the hotel round.
>
> **Picture:** the whiteboard round.

1. **How do you check availability?** Per room, find bookings around the stay in a sorted calendar; or keep counts per type per night.
2. **What's the overlap condition?** `aIn < bOut && bIn < aOut` for half-open ranges.
3. **How do you price?** Per night with rules, then total-level discounts; integers for money.
4. **How do you prevent double booking?** Atomic check-and-book (locks, DB constraints, or conditional updates).
5. **Which room do you assign?** A strategy: lowest number, best fit, preferences.
6. **How do you handle retries?** Idempotency keys stored with the booking.
7. **How do you change dates safely?** Find the new room first; move atomically; keep the old booking on failure.
8. **How do you model cancellation policies?** A policy strategy taking the booking and today's date.
9. **How would you scale it?** Inventory counts per type per night in a database with row locks, caching search results, assigning rooms at check-in.
10. **How did you test it?** Rule tests, a day-by-day model on random sequences, mutants, and a thread race.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the guest house's incident notebook.

1. **A guest couldn't book the night another guest checks out.** Closed ranges; use half-open.
2. **Two guests were given the same room.** Availability check and insert weren't atomic.
3. **Friday nights were charged as normal.** "Weekend" defined as Saturday and Sunday.
4. **New Year's Eve stays were too cheap.** The season was checked against the check-in date only.
5. **A guest was charged twice after a timeout.** No idempotency key.
6. **A date change left the guest with no booking.** Cancel-then-book without rollback.
7. **Searching availability got slow as bookings grew.** A full scan per room; use a sorted calendar or per-night counts.
8. **Refunds were wrong around midnight.** "Today" computed in the server's time zone instead of the hotel's.

## 16. Quick revision
> **In one line:** the hotel reservation system on one card.
>
> **Picture:** the sticky note on the reception desk.

- Stays are `[in, out)`; overlap = `aIn < bOut && bIn < aOut`.
- Per-room `TreeMap` calendar; walk back from check-out; stop at the first booking ending by check-in.
- Lowest free room (a strategy); idempotency keys; synchronized check-and-book.
- Price per night (Fri/Sat +20 %, season +50 %), then 10 % off 7+ nights; integers.
- Change dates: find first, then move; cancel: free ≥ 2 days before, then the first night is kept, nothing from check-in.
