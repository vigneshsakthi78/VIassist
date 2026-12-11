# Day 9: Design BookMyShow Seat Booking (with Concurrency)

**Goal:** design movie-ticket booking the way real systems do it: search shows, **hold** seats for 10 minutes, pay, then **confirm**; release seats on expiry or failed payment; and make sure two people can never get the same seat, even when they click at the same moment.

**Run:** `java BookMyShowLld.java` on JDK 21. **Practice set:** [Day 9 practice problems](day-09-practice-problems.md). Concurrency background: [Day 5](day-05-concurrency-in-lld.md).

---

## 1. Words you need today
> **In one line:** the booking vocabulary.
>
> **Picture:** the seat map on your phone, with grey, green and blue seats.

| Word | Meaning |
|---|---|
| show | one screening of a movie on a screen at a start time |
| seat map | the seats of one show and their states |
| AVAILABLE / HELD / BOOKED | free; reserved for a few minutes while paying; sold |
| hold | a temporary claim on seats, with an expiry time and a price |
| expiry | the minute a hold stops being valid; seats return to sale |
| lazy expiry | expired holds are released when the show is next touched, not by a timer thread |
| confirm | pay for a hold and turn its seats into a booking |
| all-or-nothing | a request for several seats gets all of them or none |
| per-show lock | one lock per show, so different shows never wait for each other |
| payment gateway | the external service that charges the card; a fake in tests |
| idempotent | doing it twice has the same effect as once (confirm must not charge twice) |

## 2. Requirements
> **In one line:** search, hold with a timer, pay, confirm, cancel, and never sell a seat twice.
>
> **Picture:** the four screens of the booking flow: shows, seats, payment, ticket.

**Questions to ask:** How long is a hold? Max seats per booking? Seat categories and prices? What happens on payment failure? Refunds? Many app servers or one?

**Functional (agreed):**

1. Search shows by movie title.
2. A show has a seat layout (gold rows Rs 250, silver rows Rs 150).
3. `hold(show, user, seats, now)`: 1–10 distinct seats, all-or-nothing; returns the hold with expiry (now + 10 minutes) and total price, or empty if any seat is not available.
4. A hold expires **at** `expiresAt`: at minute 10 the seats are available again.
5. `confirm(holdId, now)`: if the hold is still valid, charge the user; on success seats become BOOKED; on decline seats are released. A hold can be confirmed only once.
6. `cancel(bookingId)`: seats return to sale and the full price is refunded.
7. Unknown seats, more than 10 seats or duplicates are rejected.

**Non-functional:** many users hold seats concurrently; a seat is never held or sold to two users; different shows do not block each other; time is passed in, so expiry is testable.

## 3. Entities and responsibilities
> **In one line:** a show's seat map guards its own seats; the service coordinates holds, payment and bookings.
>
> **Picture:** each cinema hall has its own usher; the box office coordinates them.

| Class | Responsibility |
|---|---|
| `Movie`, `Show` | catalogue data (records) |
| `Category`, `State` | enums for seat class and seat life cycle |
| `SeatInfo` | category, state, hold or booking id, expiry (mutable, guarded by its show's lock) |
| `ShowSeats` | the seat map of one show; `tryHold`, `stillHeld`, `book`, `release`, `counts`; lazy expiry; its monitor is the per-show lock |
| `Hold`, `Booking` | immutable records returned to the user |
| `PaymentGateway` | charge a user; injected |
| `BookingService` | facade: search, `hold`, `confirm`, `cancel`; ids; maps of holds and bookings |

## 4. Class diagram
> **In one line:** the service owns show seat maps and records, and uses a payment gateway.
>
> **Picture:** the box office's organisation chart.

```mermaid
classDiagram
    class BookingService {
        -Map~String,ShowSeats~ shows
        -Map~Integer,Hold~ holds
        -Map~Integer,Booking~ bookings
        +showsFor(title) List~Show~
        +hold(showId, user, seats, now) Optional~Hold~
        +confirm(holdId, now) Optional~Booking~
        +cancel(bookingId) long
    }
    class ShowSeats {
        -Show show
        -Map~String,SeatInfo~ seats
        +tryHold(holdId, seats, now)
        +stillHeld(hold, now) boolean
        +book(hold, bookingId)
        +release(seats, id)
        +counts(now) Map
    }
    class SeatInfo {
        +Category category
        +State state
        +int holdId
        +long expiresAt
    }
    class PaymentGateway {
        <<interface>>
        +charge(user, paise) boolean
    }
    class Show
    class Hold
    class Booking
    BookingService "1" *-- "1..*" ShowSeats
    ShowSeats "1" *-- "1..*" SeatInfo
    ShowSeats --> Show
    BookingService --> PaymentGateway
    BookingService ..> Hold : creates
    BookingService ..> Booking : creates
```

## 5. The seat state machine
> **In one line:** AVAILABLE → HELD → BOOKED, with HELD falling back to AVAILABLE on expiry or failed payment, and BOOKED back to AVAILABLE on cancel.
>
> **Picture:** a seat changing colour on the map.

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> HELD : hold (all seats free)
    HELD --> AVAILABLE : expiry (now >= expiresAt)
    HELD --> AVAILABLE : payment declined
    HELD --> BOOKED : payment approved
    BOOKED --> AVAILABLE : cancel (refund)
```

## 6. APIs
> **In one line:** three user actions plus search, each with clear "no" answers and errors.
>
> **Picture:** the buttons in the app: "Book seats", "Pay", "Cancel ticket".

| Method | Returns | Normal "no" | Errors |
|---|---|---|---|
| `showsFor(title)` | list of shows | empty list | none |
| `hold(show, user, seats, now)` | `Optional<Hold>` | empty if any seat is held or booked | unknown show or seat, 0 or > 10 seats, duplicates |
| `confirm(holdId, now)` | `Optional<Booking>` | empty if expired or declined | hold not found or already used |
| `cancel(bookingId)` | refund in paise | none | unknown or already cancelled |

## 7. Concurrency design
> **In one line:** the check "are all seats free?" and the act "mark them held" run under the show's lock; ids and record maps use concurrent types.
>
> **Picture:** one usher per hall with a single clipboard; only the usher writes on it.

- **Per-show lock:** `ShowSeats.tryHold` is `synchronized`, so the monitor of that show's `ShowSeats` object guards its seats. Two users in different shows never wait for each other (test "shows are independent").
- **Race proven:** the "no per-show lock" mutant runs the same code without `synchronized`. The hook `gap` plus a `CyclicBarrier` makes two users both see seat A1 free and both mark it held; the test "forced race" fails, and a 16-user stampede repeated 10 times backs it up. Kill counts vary with timing, so this program prints only "killed".
- **Atomic confirm:** `holds.remove(holdId)` on a `ConcurrentHashMap` is atomic, so two simultaneous confirms of one hold cannot both proceed (no double charge).
- **Ids:** `AtomicInteger`, safe from any thread.
- **Payment outside the lock:** charging a card can take seconds; holding the show lock during it would block every other user of that show. Known gap: if the hold expires *while* the card is being charged, another user could hold the seat. Real systems mark the seat "payment in progress" (extending the hold) or re-check inside `book` and refund on conflict; see the practice set.
- **Many servers:** the seat map lives in a database or Redis; use a conditional update per seat (`UPDATE seat SET state='HELD', hold_id=? WHERE show_id=? AND seat=? AND state='AVAILABLE'`) inside one transaction for all seats, or a Redis `SET NX PX` per seat with rollback.

## 8. Expiry design
> **In one line:** expiry is checked lazily with an injected clock, which is simple, deterministic and needs no background thread.
>
> **Picture:** the usher glancing at the clock each time someone walks up, instead of patrolling the hall.

- `releaseExpired(now)` runs at the start of `tryHold`, `stillHeld` and `counts`. A hold with `now >= expiresAt` turns back into AVAILABLE.
- Boundary: at minute 10 of a hold made at 0, the seat is free. The "expiry off by one minute" mutant uses `>` and is caught by the boundary test.
- Production adds a scheduled sweeper (or Redis key expiry) so the seat map looks right even when nobody touches the show.

## 9. The full program
> **In one line:** two shows, holds, expiry, payment, cancel, 13 tests (including a forced race and a stampede) and 5 mutants.
>
> **Picture:** a working box office with a stopwatch on every hold.

```java
import java.util.*;                                            // List, Map, Optional
import java.util.concurrent.*;                                 // CyclicBarrier, CountDownLatch, TimeUnit
import java.util.concurrent.atomic.AtomicInteger;              // counters
import java.util.function.*;                                   // Predicate

public class BookMyShowLld {                                   // Day 9: movie seat booking with holds, expiry, payment and races
    static final long HOLD_MINUTES = 10;                       // a hold lasts 10 minutes
    static final int MAX_SEATS = 10;                           // per hold
    enum Category { GOLD, SILVER }                             // seat classes
    enum State { AVAILABLE, HELD, BOOKED }                     // seat life cycle per show

    record Movie(String title, int minutes) {}                 // catalogue entry
    record Show(String id, Movie movie, String screen, long startMin) {} // one screening
    record Hold(int id, String showId, String user, List<String> seats, long expiresAt, long pricePaise) {} // temporary claim
    record Booking(int id, String showId, String user, List<String> seats, long pricePaise) {} // paid
    interface PaymentGateway { boolean charge(String user, long paise); } // fake in tests, real gateway in production

    static final class SeatInfo {                              // one seat in one show
        final Category category; State state = State.AVAILABLE; int holdId; int bookingId; long expiresAt; // mutable, guarded by ShowSeats' lock
        SeatInfo(Category c) { category = c; }                 // constructor
    }

    static class ShowSeats {                                   // seats of ONE show; its monitor is the per-show lock
        final Show show;                                       // which show
        final Map<String, SeatInfo> seats = new LinkedHashMap<>(); // "A1" -> info, in layout order
        final Map<Category, Long> price;                       // paise per category
        volatile Runnable gap = () -> { };                     // test hook between check and act
        ShowSeats(Show show, Map<Category, Long> price, int goldRows, int silverRows, int perRow) { // layout: gold rows first
            this.show = show; this.price = price;              // keep
            for (int r = 0; r < goldRows + silverRows; r++)    // rows A, B, C, ...
                for (int c = 1; c <= perRow; c++) seats.put("" + (char) ('A' + r) + c, new SeatInfo(r < goldRows ? Category.GOLD : Category.SILVER)); // seat ids
        }
        boolean expired(SeatInfo s, long now) { return s.state == State.HELD && now >= s.expiresAt; } // at the expiry minute the hold is gone
        void releaseExpired(long now) { for (SeatInfo s : seats.values()) if (expired(s, now)) s.state = State.AVAILABLE; } // lazy cleanup, deterministic with injected time
        synchronized Optional<long[]> tryHold(int holdId, List<String> want, long now) { return holdUnlocked(holdId, want, now); } // the per-show critical section
        Optional<long[]> holdUnlocked(int holdId, List<String> want, long now) { // returns {expiresAt, price} or empty
            releaseExpired(now);                               // first drop stale holds
            for (String id : want) if (!seats.containsKey(id)) throw new IllegalArgumentException("no seat " + id); // validation
            for (String id : want) if (seats.get(id).state != State.AVAILABLE) return Optional.empty(); // all-or-nothing check
            gap.run();                                         // test hook: the dangerous gap
            long total = 0;                                    // price
            for (String id : want) { SeatInfo s = seats.get(id); s.state = State.HELD; s.holdId = holdId; s.expiresAt = now + HOLD_MINUTES; total += price.get(s.category); } // act
            return Optional.of(new long[] {now + HOLD_MINUTES, total}); // hold details
        }
        synchronized boolean stillHeld(Hold h, long now) {     // is the hold valid right now?
            releaseExpired(now);                               // expire first
            return h.seats().stream().allMatch(id -> { SeatInfo s = seats.get(id); return s.state == State.HELD && s.holdId == h.id(); }); // every seat still ours
        }
        synchronized void book(Hold h, int bookingId) { for (String id : h.seats()) { SeatInfo s = seats.get(id); s.state = State.BOOKED; s.bookingId = bookingId; } } // final
        synchronized void release(List<String> ids, int holdOrBooking) { for (String id : ids) seats.get(id).state = State.AVAILABLE; } // back on sale
        synchronized Map<State, Long> counts(long now) { releaseExpired(now); Map<State, Long> m = new EnumMap<>(State.class); for (State st : State.values()) m.put(st, seats.values().stream().filter(s -> s.state == st).count()); return m; } // seat map summary
    }

    static class BookingService {                              // the facade
        final Map<String, ShowSeats> shows = new LinkedHashMap<>(); // showId -> seats
        final Map<Integer, Hold> holds = new ConcurrentHashMap<>(); // open holds
        final Map<Integer, Booking> bookings = new ConcurrentHashMap<>(); // confirmed
        final AtomicInteger ids = new AtomicInteger(1);        // thread-safe ids
        final PaymentGateway gateway;                          // injected
        BookingService(PaymentGateway g) { gateway = g; }      // constructor
        void addShow(ShowSeats s) { shows.put(s.show.id(), s); } // admin
        List<Show> showsFor(String title) { return shows.values().stream().map(s -> s.show).filter(s -> s.movie().title().equals(title)).toList(); } // search
        ShowSeats seatsOf(String showId) { ShowSeats s = shows.get(showId); if (s == null) throw new IllegalArgumentException("no show " + showId); return s; } // lookup
        Optional<Hold> hold(String showId, String user, List<String> want, long now) { // step 1: hold seats
            if (want.isEmpty() || want.size() > MAX_SEATS) throw new IllegalArgumentException("1.." + MAX_SEATS + " seats per hold"); // limit
            if (new HashSet<>(want).size() != want.size()) throw new IllegalArgumentException("duplicate seat"); // no repeats
            int id = ids.getAndIncrement();                    // hold id
            Optional<long[]> r = seatsOf(showId).tryHold(id, want, now); // atomic per show
            if (r.isEmpty()) return Optional.empty();          // someone else has a seat: normal answer
            Hold h = new Hold(id, showId, user, List.copyOf(want), r.get()[0], r.get()[1]); // details
            holds.put(id, h);                                  // remember
            return Optional.of(h);                             // show the timer and price
        }
        Optional<Booking> confirm(int holdId, long now) {      // step 2: pay and book
            Hold h = holds.remove(holdId);                     // atomic take: a second confirm finds nothing
            if (h == null) throw new IllegalStateException("hold " + holdId + " not found or already used"); // double confirm
            ShowSeats ss = seatsOf(h.showId());                // the show
            if (!ss.stillHeld(h, now)) return Optional.empty(); // expired: seats may be with someone else now
            if (!gateway.charge(h.user(), h.pricePaise())) { ss.release(h.seats(), h.id()); return Optional.empty(); } // payment failed: give seats back
            Booking b = new Booking(ids.getAndIncrement(), h.showId(), h.user(), h.seats(), h.pricePaise()); // paid
            ss.book(h, b.id());                                // seats sold
            bookings.put(b.id(), b);                           // record
            return Optional.of(b);                             // ticket
        }
        long cancel(int bookingId) {                           // returns the refund
            Booking b = bookings.remove(bookingId);            // atomic take
            if (b == null) throw new IllegalArgumentException("no booking " + bookingId); // unknown or cancelled
            seatsOf(b.showId()).release(b.seats(), b.id());    // back on sale
            return b.pricePaise();                             // full refund in this version
        }
    }

    // ---------- kit and mutants ----------
    static final Map<Category, Long> PRICES = Map.of(Category.GOLD, 25000L, Category.SILVER, 15000L); // Rs 250 / Rs 150
    static class Kit {                                         // two shows of one movie, 2 gold rows + 2 silver rows x 5 seats
        BookingService service(PaymentGateway g) { BookingService s = new BookingService(g); Movie m = new Movie("Jawan", 169); s.addShow(seats(new Show("S1", m, "Screen 1", 1080))); s.addShow(seats(new Show("S2", m, "Screen 2", 1260))); return s; } // 18:00 and 21:00
        ShowSeats seats(Show sh) { return new ShowSeats(sh, PRICES, 2, 2, 5); } // overridable
    }
    static class NoShowLock extends Kit {                      // bug: hold not synchronized
        @Override ShowSeats seats(Show sh) { return new ShowSeats(sh, PRICES, 2, 2, 5) { @Override Optional<long[]> tryHold(int id, List<String> w, long n) { return holdUnlocked(id, w, n); } }; } // race
    }
    static class HoldsNeverExpire extends Kit {                // bug: expiry ignored
        @Override ShowSeats seats(Show sh) { return new ShowSeats(sh, PRICES, 2, 2, 5) { @Override boolean expired(SeatInfo s, long n) { return false; } }; } // seats stuck forever
    }
    static class ExpiryOffByOne extends Kit {                  // bug: hold still valid at the expiry minute
        @Override ShowSeats seats(Show sh) { return new ShowSeats(sh, PRICES, 2, 2, 5) { @Override boolean expired(SeatInfo s, long n) { return s.state == State.HELD && n > s.expiresAt; } }; } // > instead of >=
    }
    static class FailedPaymentKeepsHold extends Kit {          // bug: seats stay held after a declined payment
        @Override ShowSeats seats(Show sh) { return new ShowSeats(sh, PRICES, 2, 2, 5) { @Override synchronized void release(List<String> ids, int x) { } }; } // never released (also breaks cancel)
    }
    static class PartialHold extends Kit {                     // bug: holds the free seats even if some are taken
        @Override ShowSeats seats(Show sh) { return new ShowSeats(sh, PRICES, 2, 2, 5) { @Override synchronized Optional<long[]> tryHold(int id, List<String> w, long n) { releaseExpired(n); long t = 0; for (String s : w) { SeatInfo si = seats.get(s); if (si.state == State.AVAILABLE) { si.state = State.HELD; si.holdId = id; si.expiresAt = n + HOLD_MINUTES; t += price.get(si.category); } } return Optional.of(new long[] {n + HOLD_MINUTES, t}); } }; } // not all-or-nothing
    }

    // ---------- test driver ----------
    static final PaymentGateway OK = (u, p) -> true;           // always approves
    static final PaymentGateway DECLINE = (u, p) -> false;     // always declines
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static Runnable rendezvous(CyclicBarrier b) { return () -> { try { b.await(500, TimeUnit.MILLISECONDS); } catch (TimeoutException | BrokenBarrierException e) { } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }; } // meet or time out
    static void joinAll(List<Thread> ts) { for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } } // wait
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("hold prices gold + silver", k -> k.service(OK).hold("S1", "asha", List.of("A1", "C1"), 0).get().pricePaise() == 40000); // 25000 + 15000
        TESTS.put("held seat cannot be held again", k -> { BookingService s = k.service(OK); s.hold("S1", "asha", List.of("A1"), 0); return s.hold("S1", "ravi", List.of("A1"), 1).isEmpty(); }); // exclusive
        TESTS.put("hold is all-or-nothing", k -> { BookingService s = k.service(OK); s.hold("S1", "asha", List.of("A2"), 0); s.hold("S1", "ravi", List.of("A1", "A2"), 1); return s.seatsOf("S1").counts(1).get(State.HELD) == 1; }); // A1 untouched
        TESTS.put("hold expires at exactly 10 minutes", k -> { BookingService s = k.service(OK); s.hold("S1", "asha", List.of("A1"), 0); return s.hold("S1", "ravi", List.of("A1"), 9).isEmpty() && s.hold("S1", "ravi", List.of("A1"), 10).isPresent(); }); // boundary
        TESTS.put("confirm after expiry fails", k -> { BookingService s = k.service(OK); Hold h = s.hold("S1", "asha", List.of("A1"), 0).get(); return s.confirm(h.id(), 10).isEmpty(); }); // too late
        TESTS.put("declined payment releases seats", k -> { BookingService s = k.service(DECLINE); Hold h = s.hold("S1", "asha", List.of("A1"), 0).get(); return s.confirm(h.id(), 2).isEmpty() && s.hold("S1", "ravi", List.of("A1"), 3).isPresent(); }); // back on sale
        TESTS.put("confirmed seats are sold", k -> { BookingService s = k.service(OK); Hold h = s.hold("S1", "asha", List.of("A1"), 0).get(); s.confirm(h.id(), 2); return s.hold("S1", "ravi", List.of("A1"), 50).isEmpty(); }); // booked never expires
        TESTS.put("a hold cannot be confirmed twice", k -> { BookingService s = k.service(OK); Hold h = s.hold("S1", "asha", List.of("A1"), 0).get(); s.confirm(h.id(), 1); return throwsIt(() -> s.confirm(h.id(), 2)); }); // no double charge
        TESTS.put("more than 10 seats or unknown seat rejected", k -> { BookingService s = k.service(OK); List<String> eleven = new ArrayList<>(); for (int i = 1; i <= 5; i++) { eleven.add("A" + i); eleven.add("B" + i); } eleven.add("C1"); return throwsIt(() -> s.hold("S1", "a", eleven, 0)) && throwsIt(() -> s.hold("S1", "a", List.of("Z9"), 0)); }); // validation
        TESTS.put("cancel refunds and frees seats", k -> { BookingService s = k.service(OK); Hold h = s.hold("S1", "asha", List.of("A1", "A2"), 0).get(); Booking b = s.confirm(h.id(), 1).get(); return s.cancel(b.id()) == 50000 && s.hold("S1", "ravi", List.of("A1", "A2"), 5).isPresent(); }); // refund
        TESTS.put("shows are independent", k -> { BookingService s = k.service(OK); s.hold("S1", "asha", List.of("A1"), 0); return s.hold("S2", "ravi", List.of("A1"), 0).isPresent(); }); // same seat id, other show
        TESTS.put("forced race: one seat, two users, one hold", k -> { BookingService s = k.service(OK); s.seatsOf("S1").gap = rendezvous(new CyclicBarrier(2)); AtomicInteger wins = new AtomicInteger(); List<Thread> ts = new ArrayList<>(); for (String u : List.of("asha", "ravi")) { Thread t = new Thread(() -> { if (s.hold("S1", u, List.of("A1"), 0).isPresent()) wins.incrementAndGet(); }); ts.add(t); t.start(); } joinAll(ts); return wins.get() == 1; }); // exactly one
        TESTS.put("16-user stampede on one seat: 1 hold (x10)", k -> { for (int r = 0; r < 10; r++) { BookingService s = k.service(OK); CountDownLatch go = new CountDownLatch(1); AtomicInteger wins = new AtomicInteger(); List<Thread> ts = new ArrayList<>(); for (int i = 0; i < 16; i++) { String u = "u" + i; Thread t = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } if (s.hold("S1", u, List.of("B3"), 0).isPresent()) wins.incrementAndGet(); }); ts.add(t); t.start(); } go.countDown(); joinAll(ts); if (wins.get() != 1) return false; } return true; }); // stress
    }
    static int failures(Kit kit, boolean print) {              // run all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }
    static String rs(long p) { return String.format("Rs %d.%02d", p / 100, p % 100); } // paise to rupees

    public static void main(String[] args) {                   // demo, tests, mutants
        List<String> declineFor = new ArrayList<>(List.of("ravi")); // ravi's card fails
        BookingService s = new Kit().service((u, p) -> !declineFor.contains(u)); // gateway
        System.out.println("demo:");                           // an evening
        System.out.println("  shows for Jawan: " + s.showsFor("Jawan").stream().map(Show::id).toList()); // search
        Hold a = s.hold("S1", "asha", List.of("A3", "A4"), 0).orElseThrow(); // asha holds two gold seats
        System.out.println("  asha holds " + a.seats() + " until minute " + a.expiresAt() + " for " + rs(a.pricePaise())); // timer
        System.out.println("  ravi tries A4: " + s.hold("S1", "ravi", List.of("A4", "A5"), 1)); // blocked, all-or-nothing
        Hold r = s.hold("S1", "ravi", List.of("C1"), 2).orElseThrow(); // ravi holds a silver seat
        System.out.println("  ravi pays for C1: " + s.confirm(r.id(), 3)); // declined -> released
        System.out.println("  asha pays at minute 4: " + s.confirm(a.id(), 4).map(b -> "booking " + b.id() + " " + b.seats()).orElse("failed")); // success
        Hold m = s.hold("S1", "meena", List.of("C1"), 5).orElseThrow(); // C1 is free again
        System.out.println("  meena pays at minute 16: " + s.confirm(m.id(), 16)); // expired at 15
        System.out.println("  seat map: " + s.seatsOf("S1").counts(16)); // 2 booked, rest free
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("no per-show lock", new NoShowLock());     // bug 1
        mutants.put("holds never expire", new HoldsNeverExpire()); // bug 2
        mutants.put("expiry off by one minute", new ExpiryOffByOne()); // bug 3
        mutants.put("declined payment keeps seats", new FailedPaymentKeepsHold()); // bug 4
        mutants.put("partial holds", new PartialHold());       // bug 5
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // tests that noticed
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed" : "SURVIVED")); // only the verdict: race tests may fail a varying number of times
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  shows for Jawan: [S1, S2]
  asha holds [A3, A4] until minute 10 for Rs 500.00
  ravi tries A4: Optional.empty
  ravi pays for C1: Optional.empty
  asha pays at minute 4: booking 4 [A3, A4]
  meena pays at minute 16: Optional.empty
  seat map: {AVAILABLE=18, HELD=0, BOOKED=2}
tests on the real design:
  pass  hold prices gold + silver
  pass  held seat cannot be held again
  pass  hold is all-or-nothing
  pass  hold expires at exactly 10 minutes
  pass  confirm after expiry fails
  pass  declined payment releases seats
  pass  confirmed seats are sold
  pass  a hold cannot be confirmed twice
  pass  more than 10 seats or unknown seat rejected
  pass  cancel refunds and frees seats
  pass  shows are independent
  pass  forced race: one seat, two users, one hold
  pass  16-user stampede on one seat: 1 hold (x10)
  13/13 passed
mutants (each must be killed by at least one test):
  no per-show lock: killed
  holds never expire: killed
  expiry off by one minute: killed
  declined payment keeps seats: killed
  partial holds: killed
```

## 10. Dry run of the demo
> **In one line:** follow each user and the seat states minute by minute.
>
> **Picture:** the seat map refreshing on four phones.

| Minute | Action | Result | Why |
|---|---|---|---|
| 0 | Asha holds A3, A4 (gold) | hold 1, expires at 10, Rs 500 | both free; 2 × 25000 |
| 1 | Ravi holds A4, A5 | empty (hold id 2 used up) | A4 is held; all-or-nothing leaves A5 free |
| 2 | Ravi holds C1 (silver) | hold 3 | free |
| 3 | Ravi confirms hold 3 | empty | his card is declined; C1 released |
| 4 | Asha confirms hold 1 | booking 4, A3 and A4 | still valid (4 < 10); payment approved |
| 5 | Meena holds C1 | hold 5, expires at 15 | released at minute 3 |
| 16 | Meena confirms hold 5 | empty | 16 ≥ 15, expired |
| 16 | seat map | 18 available, 0 held, 2 booked | 20 seats; only Asha's are sold |

## 11. Extensibility: likely follow-ups
> **In one line:** most follow-ups are new strategies or a new seat state.
>
> **Picture:** new tabs in the booking app.

| Follow-up | Change |
|---|---|
| dynamic pricing (weekend, demand) | `PricingStrategy` used by `tryHold` (practice set) |
| coupons and offers | decorator around pricing, applied at confirm |
| cancellation fee depends on time before the show | refund policy strategy (practice set) |
| no single empty seat left between bookings | a seat-selection rule checked in `tryHold` (practice set) |
| waitlist when sold out | observer: notify the next user when seats are released |
| payment-in-progress state | new seat state that blocks expiry while charging (practice set) |
| food and beverages | separate cart items attached to a booking |
| multiple cities and theatres | catalogue service; search by city, date, language |

## 12. Common mistakes
> **In one line:** the booking bugs that lose money or anger customers.
>
> **Picture:** two people arriving at the same seat with tickets.

- Booking directly without a hold, so the seat is taken while the user is paying.
- Checking all seats, then marking them in a separate unlocked step (the classic race).
- A global lock for all shows, so one blockbuster slows every booking.
- Holds that never expire, so seats disappear from sale.
- Off-by-one expiry; using wall-clock time inside the logic.
- Releasing seats on payment failure but forgetting on timeout (or vice versa).
- Allowing confirm twice, charging the card twice.
- Partial holds when one seat of a group is taken.

## 13. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the projectionist's pre-show checklist.

- [ ] Hold is all-or-nothing and atomic per show.
- [ ] Hold expires at exactly `expiresAt`; booked seats never expire.
- [ ] Confirm: valid hold, charge once, book; decline releases; expired returns empty.
- [ ] Confirm twice impossible.
- [ ] Seat limits, unknown seats and duplicates rejected.
- [ ] Cancel refunds and frees seats.
- [ ] Shows independent; per-show lock.
- [ ] Forced-race and stampede tests.
- [ ] Multi-server answer: conditional updates or Redis `SET NX`.

## 14. Interview questions with answers
> **In one line:** the questions asked about seat booking.
>
> **Picture:** the interviewer pointing at seat A4.

1. **Why hold seats before payment?** Payment takes time; without a hold, the seat could be sold to someone else while the first user pays.
2. **How do you stop double booking?** Make "check all seats free + mark held" atomic: a per-show lock in one JVM, a conditional update or unique constraint in a database.
3. **Why a lock per show, not per seat?** A multi-seat hold needs all its seats at once; per-show locking is simple and avoids deadlock; per-seat locks would need ordered locking (Day 5).
4. **How are holds released?** On expiry (lazy check plus an optional sweeper), on payment decline, or on explicit cancel.
5. **What if two confirms for one hold arrive together?** `ConcurrentHashMap.remove` lets only one take the hold; the other gets "already used".
6. **Why not hold the lock during payment?** It would block the whole show for seconds; use a payment-in-progress state instead.
7. **How do you scale to a big release with millions of users?** Shard by show, keep seat maps in Redis with per-seat atomic operations, queue users in a virtual waiting room, and rate-limit.
8. **How would you test expiry?** Pass time in (or inject a `Clock`) and test minute 9 vs minute 10.
9. **How do you price seats?** Category price today; a `PricingStrategy` for dynamic pricing.
10. **What is the refund policy?** Full refund here; a strategy based on time before the show in the practice set.
11. **What happens if the server crashes after charging but before booking?** Store a payment record first; a reconciliation job books or refunds based on the gateway's status (idempotent with the hold id as the payment reference).
12. **How do you show live seat maps to thousands of viewers?** Read from a cache updated on each state change, pushed over WebSockets; reads do not take the show lock.
13. **Why `Optional.empty()` for a taken seat instead of an exception?** It is a normal outcome the UI must handle ("seat just taken").
14. **How do you avoid lost ids under concurrency?** `AtomicInteger` or database sequences.

## 15. Scenario-based questions
> **In one line:** live incidents and change requests.
>
> **Picture:** the box office on a blockbuster's opening night.

1. **"Two customers have tickets for the same seat."** The check-and-mark step is not atomic, or two servers each locked in memory; move the guard to the database with a conditional update.
2. **"Seats show as unavailable for hours after users left the payment page."** Holds are not expiring; add expiry checks and a sweeper.
3. **"My card was charged but I have no ticket."** Payment succeeded after the hold expired; implement payment-in-progress or refund on conflict, and reconcile.
4. **"Opening night: the booking service is slow for every movie."** A global lock or a hot shard; use per-show locks and spread shows across shards.
5. **"Users grab 10 seats and never pay."** Shorter holds, per-user limits on active holds, and rate limiting (Day 11).
6. **"Groups want seats together."** Seat-selection rules: contiguous seats only, and no single empty seat left behind (practice set).
7. **"A show is cancelled by the theatre."** Bulk refund all bookings, release holds, notify users; mark the show cancelled so new holds are rejected.
8. **"Add a recliner category at Rs 500."** Add the category and price; layout gets a new row type; no logic changes.

## 16. Quick revision
> **In one line:** BookMyShow on one screen.
>
> **Picture:** the ticket QR code.

- AVAILABLE → HELD (10 min) → BOOKED; HELD → AVAILABLE on expiry or decline; BOOKED → AVAILABLE on cancel.
- Atomic all-or-nothing hold under a per-show lock; lazy expiry with injected time.
- Confirm once (atomic remove), payment outside the lock, payment-in-progress for safety.
- Multi-server: conditional updates or Redis `SET NX`.
- Practice: [Day 9 practice problems](day-09-practice-problems.md).
