# System Design Day 42: Design a Hotel Reservation System, Like Booking.com (requirements; estimates for 500,000 hotels: 912 million room-type-night rows, 3,472 searches a second at peak against 52 bookings, and 104 million availability cells a search wave would read; inventory as a count per room type per night with half-open date ranges; 16 threads where check-then-write put up to 198 guests in 10 rooms and a conditional decrement with undo stayed exact at close to the speed of no lock; payment holds and what their time limit costs; overbooking from the exact binomial distribution; and travel sites selling from stale copies of availability)

**Goal:**
- Design the system behind hotel booking: hotels publish room types and rates, guests search a city for dates, pick a room type, hold it while paying, and get a confirmed reservation that is never double-sold (unless the hotel chose to overbook).
- Explain the hard parts: **inventory per night** (a stay is several nights that must all be available, taken together or not at all), **search** at 67 looks per booking (it can't read the booking database), **holds** during payment, **overbooking** as a deliberate business decision, and **distribution** to travel sites that copy availability and sell from their copies.
- Ready for: "Design Booking.com / Expedia / Marriott's booking system", "How do you prevent double booking?", "How does search show availability for thousands of hotels?", "What happens if payment takes too long?", "Why do hotels overbook and by how much?", "How do you keep travel sites in sync?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, with no libraries, on an 8-core Linux box.
- `HotelEstimates`, `Overbooking`, `Holds` and `ChannelSync` are deterministic (fixed seeds or exact formulas) and each printed the same output on 3 runs (the same md5). Their inputs are **made-up but stated assumptions**; the outputs are exact for those assumptions and useful for directions and ratios, not as facts about any real company.
- `NightInventory` measures real time on real threads, so its numbers change on every run; the ranges in §9 come from 7 runs (6 before the build plus the one pasted).
- How Booking.com, Expedia, channel managers and hotel systems actually work is described **as I know it, not checked here**.
- **Three corrections made while building it:**
  - My first `Holds` run had 60 attempts for 20 rooms, so every time limit sold out and the table showed almost no difference. Demand close to capacity (about 24 attempts) is where the time limit matters, and that's what §10 now shows.
  - My first `ChannelSync` had no cancellations, so availability only went down and a stale copy could only **over**state it; the "turned away while a room was free" column was always 0. With 20% of bookings cancelled, stale copies also understate, and the column shows real lost sales.
  - The same program first spread 40 requests over a whole day; a stale copy rarely met a sold-out moment (0.05 overbookings a night with hourly refresh). A 3-hour sale, which is when sync lag hurts, gives about 2 a night.
- Builds on [Day 27](day-27-ticket-booking.md) (holds and contention on seats), [Day 4](day-04-databases-at-scale.md) (sharding), [Day 3](day-03-caching.md) (caches), [Day 17](day-17-payment-system.md) (payments and idempotency), [Day 18](day-18-search-autocomplete.md) (search) and [Day 5](day-05-cap-pacelc-consistency.md) (consistency trade-offs).

## 1. The problem
> **In one line:** sell each room type's nights exactly once (or a chosen number of times over), across many sales channels, while millions of people search for dates.
>
> **Picture:** a hotel's reservation book with one page per night and a column per room type; dozens of travel agents phone in, and each has a photocopy of the book from this morning.

- Guests search by city, dates and guests; they see hotels with an available room type and a price for the whole stay.
- They book a **room type** (not a room number); a room number is assigned at check-in.
- A stay of 3 nights needs all 3 nights available; it takes all 3 or none.
- Payment can take minutes; the room must not be sold to someone else meanwhile, but abandoned holds must come back.
- The hotel also sells through travel sites (OTAs) and its own front desk.

## 2. Key definitions
> **In one line:** the words of hotel distribution.
>
> **Picture:** the labels on the reservation book.

| Term | Meaning |
|---|---|
| Property / hotel | the business; has room types |
| Room type | a sellable category ("Deluxe King"); inventory is counted per type, not per physical room |
| Night | the unit of inventory; a stay from the 10th to the 13th uses the nights of the 10th, 11th and 12th |
| Half-open range | [check-in, check-out): the check-out day is not a night of the stay |
| Inventory / availability | rooms of a type still sellable for a night |
| Rate plan | a price rule for a room type (flexible, non-refundable, breakfast included), per night |
| Hold | a temporary reservation while the guest pays; expires after a time limit (TTL) |
| Overbooking | selling more rooms than exist, expecting no-shows and late cancellations |
| Walk | sending a guest with a confirmed booking to another hotel because the hotel is full |
| OTA | online travel agency (Booking.com, Expedia) selling the hotel's rooms |
| Channel manager | software that pushes the hotel's availability and rates to OTAs |
| Allotment | a fixed number of rooms given to one channel or group |
| Look-to-book ratio | searches per booking |

## 3. Step 1: requirements
> **In one line:** search, hold, book, cancel, never double-sell, and stay available during peaks.
>
> **Picture:** the front desk's rule card.

**Functional:**
- Hotels manage room types, room counts per night, rates per night and rules (minimum stay, closed to arrival).
- Search: city + dates + guests → hotels with a bookable room type and the total price.
- Hold: take the nights for a room type for a limited time while the guest pays.
- Book: confirm the hold with a payment; idempotent (a retried request books once).
- Cancel and modify (change dates = new nights taken, old ones returned, as one change).
- Sync availability and rates to OTAs; accept bookings from them.

**Non-functional:**
- **No double booking** beyond the hotel's chosen overbooking limit: strongly consistent inventory.
- **Search** fast (a few hundred ms) and allowed to be slightly stale (seconds), because the booking step re-checks.
- Booking path highly available; it's revenue.
- Auditable: every change to inventory has a reason (booking, cancel, hotel edit, OTA).

**Out of scope (say so):** loyalty programs, reviews, maps, the hotel's housekeeping and room assignment (some are in the practice set).

## 4. Step 2: estimates
> **In one line:** the booking path is small; search is huge; one hotel's festival night is hot.
>
> **Picture:** a quiet booking desk next to a crowded brochure rack.

```java
public class HotelEstimates {                                                  // back-of-envelope numbers for a hotel booking site; every input is an assumption written here
    public static void main(String[] a) {
        long hotels = 500_000, typesPerHotel = 5, nights = 365, bytesPerRow = 64;
        long rows = hotels * typesPerHotel * nights;
        System.out.printf("inventory: %,d hotels x %d room types x %d nights = %,d rows; at %d bytes each %.1f GB%n", hotels, typesPerHotel, nights, rows, bytesPerRow, rows * bytesPerRow / 1e9);
        long searchesPerDay = 100_000_000, bookingsPerDay = 1_500_000; double peak = 3.0;
        System.out.printf("searches: %,d/day = %,.0f/s average, %,.0f/s at a %.0fx peak; bookings: %,d/day = %.1f/s average, %.0f/s at peak; look-to-book %.0f:1%n",
            searchesPerDay, searchesPerDay / 86_400.0, peak * searchesPerDay / 86_400.0, peak, bookingsPerDay, bookingsPerDay / 86_400.0, peak * bookingsPerDay / 86_400.0, (double) searchesPerDay / bookingsPerDay);
        long hotelsPerCity = 2_000, typesChecked = 5, nightsPerStay = 3;
        double cellReads = peak * searchesPerDay / 86_400.0 * hotelsPerCity * typesChecked * nightsPerStay;
        System.out.printf("one search in a big city checks %,d hotels x %d types x %d nights = %,d cells -> %,.0f million cell reads/s at peak: search must read a precomputed index, not the booking database%n",
            hotelsPerCity, typesChecked, nightsPerStay, hotelsPerCity * typesChecked * nightsPerStay, cellReads / 1e6);
        long festivalRooms = 300, festivalRequestsPerMin = 6_000;
        System.out.printf("hot spot: one hotel's festival night, %,d rooms and %,d booking attempts in the first minute = %.0f/s on one row; %d succeed, %,d must be told 'sold out' fast%n",
            festivalRooms, festivalRequestsPerMin, festivalRequestsPerMin / 60.0, festivalRooms, festivalRequestsPerMin - festivalRooms);
        double holdMin = 10, convert = 0.6; double holdsInFlight = peak * bookingsPerDay / 86_400.0 / convert * holdMin * 60;
        System.out.printf("holds: %.0f%% of holds become bookings -> %.0f holds started/s at peak; each lasts up to %.0f min -> about %,.0f holds open at once (upper bound)%n",
            convert * 100, peak * bookingsPerDay / 86_400.0 / convert, holdMin, holdsInFlight);
        long otaPushesPerChange = 3; double changesPerSec = peak * bookingsPerDay / 86_400.0 * 2 * nightsPerStay;   // each booking or cancel changes ~3 nights; cancels ~ as many as bookings
        System.out.printf("channel sync: about %,.0f night-cells change per second at peak (bookings and cancels x %d nights); pushed to %d channels = %,.0f updates/s%n", changesPerSec, nightsPerStay, otaPushesPerChange, changesPerSec * otaPushesPerChange);
    }
}
```

Real output (JDK 21):

```text
inventory: 500,000 hotels x 5 room types x 365 nights = 912,500,000 rows; at 64 bytes each 58.4 GB
searches: 100,000,000/day = 1,157/s average, 3,472/s at a 3x peak; bookings: 1,500,000/day = 17.4/s average, 52/s at peak; look-to-book 67:1
one search in a big city checks 2,000 hotels x 5 types x 3 nights = 30,000 cells -> 104 million cell reads/s at peak: search must read a precomputed index, not the booking database
hot spot: one hotel's festival night, 300 rooms and 6,000 booking attempts in the first minute = 100/s on one row; 300 succeed, 5,700 must be told 'sold out' fast
holds: 60% of holds become bookings -> 87 holds started/s at peak; each lasts up to 10 min -> about 52,083 holds open at once (upper bound)
channel sync: about 313 night-cells change per second at peak (bookings and cancels x 3 nights); pushed to 3 channels = 938 updates/s
```

- **Bookings are small:** 52 a second at peak is nothing for a database, even with several rows changed per booking. Correctness, not throughput, is the challenge on that path.
- **Search is the volume:** 67 searches per booking, and each city search touches thousands of hotel-type-night cells. Search must read a **precomputed availability index** (per hotel and date, the cheapest available rate for each length of stay or the availability bitmap), updated by events from the booking side, not the booking database.
- **One hotel can be hot:** 100 attempts a second on one room type and night during a festival launch, most of which must quickly hear "sold out" (Day 27's ticket problem, but with counts instead of seats).
- **58 GB of inventory rows** fits on a few database shards by hotel id; all of one hotel's rows on one shard keeps a booking in one transaction.

## 5. Step 3: the API
> **In one line:** search, hold, confirm, cancel; every write carries an idempotency key.
>
> **Picture:** the four windows at the booking desk.

```text
GET  /search?city=paris&checkin=2027-06-10&checkout=2027-06-13&guests=2
     -> [{hotelId, roomTypeId, ratePlanId, totalPrice, currency, cancellationPolicy}]   (from the search index)
POST /holds          {hotelId, roomTypeId, ratePlanId, checkin, checkout, guests}  Idempotency-Key: ...
     -> 201 {holdId, expiresAt, totalPrice}  |  409 {reason: "sold out" | "price changed"}
POST /reservations   {holdId, paymentToken}  Idempotency-Key: ...
     -> 201 {reservationId, status: CONFIRMED}  |  410 hold expired (re-checks availability; see §10)
POST /reservations/{id}/cancel           -> 200 {refund}
PUT  /hotels/{id}/inventory              {roomTypeId, from, to, rooms}   (hotel or channel manager)
```

## 6. Step 4: the data model
> **In one line:** one row per hotel, room type and night with a counter; reservations reference the nights they took.
>
> **Picture:** the reservation book's pages, one per night.

```text
room_type_inventory (hotel_id, room_type_id, night DATE, total INT, sold INT, held INT, overbook_limit INT,
                     PRIMARY KEY (hotel_id, room_type_id, night),  CHECK (sold + held <= total + overbook_limit))
rate         (hotel_id, room_type_id, rate_plan_id, night, price, min_stay, closed_to_arrival)
hold         (hold_id, hotel_id, room_type_id, checkin, checkout, expires_at, status, idempotency_key UNIQUE)
reservation  (reservation_id, hold_id UNIQUE, guest_id, hotel_id, room_type_id, checkin, checkout, total_price, status, channel)
inventory_event (hotel_id, room_type_id, night, delta, reason, ref_id, at)    -- the audit log, also feeds search and channels
```

- **Taking a stay** is one transaction on one shard: for each night, `UPDATE room_type_inventory SET held = held + 1 WHERE hotel_id = ? AND room_type_id = ? AND night = ? AND sold + held < total + overbook_limit`; if any update changes 0 rows, roll back. (That's the "conditional decrement" of §9, with the database doing the undo.)
- Nights are updated **in date order** in every transaction, so two overlapping stays lock rows in the same order and can't deadlock.
- The `CHECK` constraint is the last line of defence against a bug that skips the condition.

## 7. Step 5: the high-level design
> **In one line:** a strongly consistent inventory service owns the counts; everything else (search, OTAs, emails) follows its events.
>
> **Picture:** one master reservation book in a locked room, and photocopies for everyone else, refreshed from a change list.

```text
guests ──► API gateway ──► Search service ──► search index (per city: hotel, dates -> price, available)   (eventually consistent)
                     │                              ▲
                     └──► Booking service ──► Inventory service ──► inventory DB (sharded by hotel_id)   (strongly consistent)
                               │                     │
                               ▼                     └──► outbox -> event stream ──► search indexer
                         Payment service                                       ├──► channel manager ──► OTAs
                                                                               └──► notifications, analytics
hotel extranet / PMS ──► Inventory service (counts, rates, closures)
OTA bookings ─────────► Booking service (same hold/confirm path, with the OTA's reference)
```

- **Inventory service:** the only writer of counts; every change goes into an outbox in the same transaction, so search and channels see every change in order (Day 6).
- **Search service:** reads its own index; results may be seconds old; the hold step re-checks against the inventory database.
- **Hold expiry:** a sweeper (or a delayed message per hold) returns expired holds; the condition `status = HELD AND expires_at <= now` makes it safe to run twice.

## 8. Deep dive: dates and ranges
> **In one line:** a stay is the half-open range [check-in, check-out); availability for a stay is the minimum over its nights.
>
> **Picture:** a row of boxes for nights; you need every box in your row to have a room left.

- Check-in the 10th, check-out the 13th = nights 10, 11, 12: **3 nights**, not 4. Using closed ranges is the classic off-by-one: it charges and blocks an extra night.
- Availability for the stay = min over the nights of (total + overbook limit − sold − held). One sold-out night in the middle blocks the whole stay.
- Dates are **hotel-local dates**, not timestamps: a night belongs to the hotel's calendar, whatever the guest's time zone (backend Day 37).
- Rules per night: minimum stay ("3 nights minimum on Saturday"), closed to arrival ("no check-ins on the 24th"); they apply to the arrival night or every night, depending on the rule (practice C5).

## 9. Deep dive: taking several nights at once (timed)
> **In one line:** check-then-write overbooks under concurrency; one lock, ordered night locks, or a conditional decrement with undo are all exact, and the conditional decrement was the fastest of the correct ones here.
>
> **Picture:** sixteen agents phoning the same hotel at once, each reading the book and then writing in it.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class NightInventory {                                                  // 16 threads book and cancel multi-night stays in one room type (10 rooms x 60 nights); times change every run
    static final int ROOMS = 10, NIGHTS = 60, THREADS = 16, ATTEMPTS = 40_000;
    interface Inv { boolean book(int from, int len); void cancel(int from, int len); int avail(int n); }

    static final class Naive implements Inv {                                  // check every night, then write every night: two separate steps, no lock
        final int[] a = new int[NIGHTS]; Naive() { Arrays.fill(a, ROOMS); }
        public boolean book(int f, int l) { for (int n = f; n < f + l; n++) if (a[n] <= 0) return false; for (int n = f; n < f + l; n++) a[n] = a[n] - 1; return true; }
        public void cancel(int f, int l) { for (int n = f; n < f + l; n++) a[n] = a[n] + 1; }
        public int avail(int n) { return a[n]; }
    }
    static final class OneLock implements Inv {                                // one lock for the whole room type
        final int[] a = new int[NIGHTS]; OneLock() { Arrays.fill(a, ROOMS); }
        public synchronized boolean book(int f, int l) { for (int n = f; n < f + l; n++) if (a[n] <= 0) return false; for (int n = f; n < f + l; n++) a[n]--; return true; }
        public synchronized void cancel(int f, int l) { for (int n = f; n < f + l; n++) a[n]++; }
        public synchronized int avail(int n) { return a[n]; }
    }
    static final class NightLocks implements Inv {                             // a lock per night, always taken in date order (so two stays can't deadlock)
        final int[] a = new int[NIGHTS]; final ReentrantLock[] lk = new ReentrantLock[NIGHTS];
        NightLocks() { Arrays.fill(a, ROOMS); for (int i = 0; i < NIGHTS; i++) lk[i] = new ReentrantLock(); }
        public boolean book(int f, int l) {
            for (int n = f; n < f + l; n++) lk[n].lock();
            try { for (int n = f; n < f + l; n++) if (a[n] <= 0) return false; for (int n = f; n < f + l; n++) a[n]--; return true; }
            finally { for (int n = f + l - 1; n >= f; n--) lk[n].unlock(); }
        }
        public void cancel(int f, int l) { for (int n = f; n < f + l; n++) lk[n].lock(); try { for (int n = f; n < f + l; n++) a[n]++; } finally { for (int n = f + l - 1; n >= f; n--) lk[n].unlock(); } }
        public int avail(int n) { lk[n].lock(); try { return a[n]; } finally { lk[n].unlock(); } }
    }
    static final class CasRollback implements Inv {                            // like UPDATE ... SET avail = avail - 1 WHERE avail > 0, night by night; undo the taken nights if one fails
        final AtomicIntegerArray a = new AtomicIntegerArray(NIGHTS); final AtomicLong undone = new AtomicLong();
        CasRollback() { for (int i = 0; i < NIGHTS; i++) a.set(i, ROOMS); }
        public boolean book(int f, int l) {
            for (int n = f; n < f + l; n++) {
                int v; do { v = a.get(n); if (v <= 0) { for (int m = f; m < n; m++) a.incrementAndGet(m); if (n > f) undone.incrementAndGet(); return false; } } while (!a.compareAndSet(n, v, v - 1));
            }
            return true;
        }
        public void cancel(int f, int l) { for (int n = f; n < f + l; n++) a.incrementAndGet(n); }
        public int avail(int n) { return a.get(n); }
    }

    public static void main(String[] args) throws Exception {
        System.out.println(THREADS + " threads x " + String.format("%,d", ATTEMPTS) + " attempts: book a random 1-4 night stay; half of the successful stays are cancelled soon after (a room type of " + ROOMS + " rooms x " + NIGHTS + " nights)");
        for (int round = 0; round < 2; round++) {                              // round 0 warms up the JIT and is not printed
            for (String name : new String[]{"naive check-then-write", "one lock per room type", "lock per night, in date order", "conditional decrement + undo"}) {
                Inv inv = switch (name.charAt(0)) { case 'n' -> new Naive(); case 'o' -> new OneLock(); case 'l' -> new NightLocks(); default -> new CasRollback(); };
                int[][] held = new int[THREADS][]; AtomicLong ok = new AtomicLong(), cancelled = new AtomicLong();
                List<Thread> ts = new ArrayList<>(); CountDownLatch go = new CountDownLatch(1);
                for (int t = 0; t < THREADS; t++) {
                    final int id = t;
                    Thread th = new Thread(() -> {
                        Random r = new Random(id * 31L + 7); int[] occ = new int[NIGHTS]; ArrayDeque<int[]> mine = new ArrayDeque<>();
                        try { go.await(); } catch (InterruptedException e) { return; }
                        for (int i = 0; i < ATTEMPTS; i++) {
                            int len = 1 + r.nextInt(4), f = r.nextInt(NIGHTS - len + 1);
                            if (inv.book(f, len)) { ok.incrementAndGet(); mine.add(new int[]{f, len}); for (int n = f; n < f + len; n++) occ[n]++; }
                            if (mine.size() > 2 && r.nextBoolean()) { int[] c = mine.poll(); inv.cancel(c[0], c[1]); cancelled.incrementAndGet(); for (int n = c[0]; n < c[0] + c[1]; n++) occ[n]--; }
                        }
                        held[id] = occ;
                    });
                    th.setDaemon(true); ts.add(th); th.start();
                }
                long t0 = System.nanoTime(); go.countDown(); for (Thread th : ts) th.join(60_000); long ms = (System.nanoTime() - t0) / 1_000_000;
                int over = 0, wrong = 0, worst = 0;
                for (int n = 0; n < NIGHTS; n++) { int occ = 0; for (int[] h : held) occ += h[n]; if (occ > ROOMS) over++; worst = Math.max(worst, occ); if (inv.avail(n) != ROOMS - occ) wrong++; }
                if (round == 1) System.out.printf("  %-31s %,7d booked, %,7d cancelled, nights overbooked at the end %2d of %d (worst %d guests for %d rooms), counters wrong %2d, %,5d ms%s%n",
                    name, ok.get(), cancelled.get(), over, NIGHTS, worst, ROOMS, wrong, ms, inv instanceof CasRollback c ? String.format(", %,d partial stays undone", c.undone.get()) : "");
            }
        }
    }
}
```

Real output (JDK 21):

```text
16 threads x 40,000 attempts: book a random 1-4 night stay; half of the successful stays are cancelled soon after (a room type of 10 rooms x 60 nights)
  naive check-then-write          322,459 booked, 318,953 cancelled, nights overbooked at the end 60 of 60 (worst 198 guests for 10 rooms), counters wrong 60,    70 ms
  one lock per room type          308,157 booked, 307,914 cancelled, nights overbooked at the end  0 of 60 (worst 10 guests for 10 rooms), counters wrong  0,   447 ms
  lock per night, in date order   307,126 booked, 306,886 cancelled, nights overbooked at the end  0 of 60 (worst 10 guests for 10 rooms), counters wrong  0,   400 ms
  conditional decrement + undo    309,832 booked, 309,597 cancelled, nights overbooked at the end  0 of 60 (worst 10 guests for 10 rooms), counters wrong  0,   110 ms, 148,071 partial stays undone
```

Ranges over 7 runs:

| Approach | Nights overbooked at the end | Worst night | Time |
|---|---|---|---|
| naive check-then-write | 59–60 of 60 | 66–198 guests for 10 rooms | 42–89 ms |
| one lock per room type | 0 | 10 | 244–447 ms |
| lock per night, in date order | 0 | 10 | 225–408 ms |
| conditional decrement + undo | 0 | 10 | 50–127 ms (147,148–151,894 partial stays undone) |

- **Check-then-write fails as badly as it can:** 59–60 of 60 nights ended overbooked, with up to 198 guests for 10 rooms, and the counters no longer matched the bookings. The check and the write are two steps; another thread writes in between.
- **One lock** is simple and exact. Per-night locks (taken in date order to avoid deadlock) were only 1–18% faster than one lock in the same run: the critical sections are tiny and 16 threads on 60 nights collide often. They pay off when stays are long and many threads book different dates.
- **The conditional decrement** (`avail > 0` checked and decremented in one atomic step, per night; undo the taken nights if a later one fails) was exact, took 1.1–1.7× the broken version's time, and was 3.2–5.6× faster than one lock in the same run. It's the in-memory twin of the SQL `UPDATE ... WHERE sold + held < total` in §6.
- **Its cost:** a booking that gets halfway and undoes briefly held nights that someone else could have taken (the run counted how many stays were undone). A competing booking may see "sold out" for a night that is free a microsecond later. The database version avoids that because the transaction's row locks hide the partial state until rollback.

## 10. Deep dive: holds during payment
> **In one line:** a hold protects the guest while paying; its time limit trades blocked rooms against late payers.
>
> **Picture:** a "reserved" sign on a table that the waiter removes after 10 minutes.

```java
import java.util.*;

public class Holds {                                                            // payment holds with a time limit: what each TTL costs (a simulation in 1 s steps; the same output every run)
    public static void main(String[] a) {
        int rooms = 20, nightsSimulated = 500;
        System.out.println(rooms + " rooms on a popular night, about 24 booking attempts over 4 hours (demand close to the number of rooms); each attempt holds a room while the guest pays:");
        System.out.println("  15% never pay; the rest pay after 0-2 min (50%), 2-8 min (25%) or 8-20 min (10%); a payment after the hold expired is accepted only if a room is still free");
        System.out.println("  (averages over " + nightsSimulated + " simulated nights)");
        System.out.println("  TTL     booked  'sold out' shown  holds expired  late payments rescued  late payments refunded  room-minutes held by people who never paid");
        for (int ttlMin : new int[]{2, 5, 10, 15, 30}) {
            long ttl = ttlMin * 60L; double booked = 0, soldOut = 0, expired = 0, rescued = 0, refunded = 0, wasted = 0;
            for (int night = 0; night < nightsSimulated; night++) {
                Random r = new Random(night);                                   // the same guests for every TTL
                int free = rooms; long end = 4 * 3600;
                List<long[]> arrivals = new ArrayList<>(); for (long t = 0; t < end; ) { t += 1 + (long) (-Math.log(1 - r.nextDouble()) * 600); if (t < end) arrivals.add(new long[]{t, payDelay(r)}); }   // about every 10 min; payDelay -1 = never
                PriorityQueue<long[]> ev = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));   // {time, kind 0 expire / 1 pay / 2 arrive, guest}
                for (int g = 0; g < arrivals.size(); g++) ev.add(new long[]{arrivals.get(g)[0], 2, g});
                boolean[] holding = new boolean[arrivals.size()], done = new boolean[arrivals.size()];
                while (!ev.isEmpty()) {
                    long[] e = ev.poll(); int g = (int) e[2]; long t = e[0];
                    if (e[1] == 2) {
                        if (free == 0) { soldOut++; continue; }
                        free--; holding[g] = true; ev.add(new long[]{t + ttl, 0, g}); long pd = arrivals.get(g)[1];
                        if (pd >= 0) ev.add(new long[]{t + pd, 1, g});
                        else wasted += ttl / 60.0;
                    } else if (e[1] == 0) { if (holding[g] && !done[g]) { holding[g] = false; free++; expired++; } }
                    else {                                                      // payment arrives
                        if (holding[g]) { holding[g] = false; done[g] = true; booked++; }
                        else if (free > 0) { free--; done[g] = true; booked++; rescued++; }
                        else refunded++;
                    }
                }
            }
            double n = nightsSimulated;
            System.out.printf("  %2d min  %6.2f  %16.2f  %13.2f  %21.2f  %22.2f  %41.1f%n", ttlMin, booked / n, soldOut / n, expired / n, rescued / n, refunded / n, wasted / n);
        }
    }
    static long payDelay(Random r) {
        double x = r.nextDouble();
        if (x < 0.15) return -1;
        if (x < 0.65) return (long) (r.nextDouble() * 120);
        if (x < 0.90) return 120 + (long) (r.nextDouble() * 360);
        return 480 + (long) (r.nextDouble() * 720);
    }
}
```

Real output (JDK 21):

```text
20 rooms on a popular night, about 24 booking attempts over 4 hours (demand close to the number of rooms); each attempt holds a room while the guest pays:
  15% never pay; the rest pay after 0-2 min (50%), 2-8 min (25%) or 8-20 min (10%); a payment after the hold expired is accepted only if a room is still free
  (averages over 500 simulated nights)
  TTL     booked  'sold out' shown  holds expired  late payments rescued  late payments refunded  room-minutes held by people who never paid
   2 min   18.34              2.08          10.83                   7.44                    0.11                                        6.6
   5 min   18.33              2.13           8.14                   4.79                    0.07                                       16.4
  10 min   18.32              2.18           5.13                   1.83                    0.04                                       32.7
  15 min   18.30              2.23           4.18                   0.90                    0.02                                       49.0
  30 min   18.23              2.33           3.24                   0.00                    0.00                                       97.3
```

- **Short limits (2 min)** free abandoned rooms quickly (6.6 room-minutes blocked per night by people who never pay) but expire the holds of slow payers: 7.4 late payments a night had to be "rescued" by re-checking, and some found the room gone and had to be refunded (0.11 a night: a guest who paid and got no room).
- **Long limits (30 min)** never expire a real payer in this model, but block rooms for 97 room-minutes a night with abandoned holds, and show "sold out" a little more often.
- **The design:** about 10–15 minutes (common on booking sites, as I know it), plus the **rescue path**: a payment that arrives after expiry re-checks availability and books if it can; if it can't, the payment is voided at once and the guest is told. Never charge without a room.
- **Payment and hold together:** authorize the card (not capture) while holding; capture after the reservation is confirmed; void the authorization if confirmation fails (Day 17).

## 11. Deep dive: overbooking
> **In one line:** with independent no-shows, the number of guests who arrive follows a binomial distribution, and the expected profit has a clear best overbooking level; the business must also price the harm of walking a guest.
>
> **Picture:** an airline selling 105 seats on a 100-seat plane.

```java
public class Overbooking {                                                     // how many extra rooms to sell, from the exact binomial distribution (no simulation)
    static double[] binom(int n, double p) {                                    // P(exactly s guests show up), s = 0..n
        double[] d = new double[n + 1]; d[0] = Math.pow(1 - p, n);
        for (int s = 1; s <= n; s++) d[s] = d[s - 1] * (n - s + 1) / s * p / (1 - p);
        return d;
    }
    public static void main(String[] a) {
        int rooms = 100; double price = 150, walkCost = 400;
        for (double noShow : new double[]{0.08, 0.03}) {
            System.out.printf("%d rooms, %.0f%% of confirmed guests don't come (independently), $%.0f a night, walking a guest costs $%.0f (another hotel + compensation):%n", rooms, noShow * 100, price, walkCost);
            System.out.println("  sold  expected guests  P(walk anyone)  expected walked  expected profit");
            double best = -1; int bestK = 0;
            for (int k = 0; k <= 14; k += (k < 10 ? 1 : 2)) {
                int sold = rooms + k; double[] d = binom(sold, 1 - noShow); double eShow = 0, pWalk = 0, eWalk = 0, eOcc = 0;
                for (int s = 0; s <= sold; s++) { eShow += s * d[s]; if (s > rooms) { pWalk += d[s]; eWalk += (s - rooms) * d[s]; } eOcc += Math.min(s, rooms) * d[s]; }
                double profit = eOcc * price - eWalk * walkCost;                // no-shows here pay nothing (a flexible rate); see the lesson for prepaid rates
                if (profit > best) { best = profit; bestK = k; }
                System.out.printf("  %4d  %15.2f  %13.1f%%  %15.3f  %,15.0f%n", sold, eShow, pWalk * 100, eWalk, profit);
            }
            System.out.printf("  best of these: sell %d (+%d)%n", rooms + bestK, bestK);
        }
    }
}
```

Real output (JDK 21):

```text
100 rooms, 8% of confirmed guests don't come (independently), $150 a night, walking a guest costs $400 (another hotel + compensation):
  sold  expected guests  P(walk anyone)  expected walked  expected profit
   100            92.00            0.0%            0.000           13,800
   101            92.92            0.0%            0.000           13,938
   102            93.84            0.2%            0.002           14,075
   103            94.76            0.9%            0.011           14,208
   104            95.68            2.9%            0.040           14,330
   105            96.60            7.1%            0.108           14,431
   106            97.52           14.0%            0.243           14,495
   107            98.44           23.9%            0.470           14,507
   108            99.36           35.9%            0.810           14,458
   109           100.28           48.9%            1.270           14,343
   110           101.20           61.5%            1.846           14,165
   112           103.04           81.5%            3.280           13,652
   114           104.88           92.8%            4.955           13,007
  best of these: sell 107 (+7)
100 rooms, 3% of confirmed guests don't come (independently), $150 a night, walking a guest costs $400 (another hotel + compensation):
  sold  expected guests  P(walk anyone)  expected walked  expected profit
   100            97.00            0.0%            0.000           14,550
   101            97.97            4.6%            0.046           14,670
   102            98.94           18.6%            0.231           14,714
   103            99.91           40.0%            0.625           14,643
   104           100.88           62.0%            1.233           14,454
   105           101.85           79.2%            2.006           14,174
   106           102.82           90.0%            2.882           13,838
   107           103.79           95.7%            3.813           13,472
   108           104.76           98.4%            4.767           13,092
   109           105.73           99.4%            5.732           12,707
   110           106.70           99.8%            6.701           12,320
   112           108.64          100.0%            8.640           11,544
   114           110.58          100.0%           10.580           10,768
  best of these: sell 102 (+2)
```

- **With 8% no-shows** the profit-best level was +7 rooms, where at least one guest is walked on 23.9% of nights. With 3% no-shows it was +2.
- **What the model leaves out:** the guest's anger and lost future bookings (raise the walk cost), correlated no-shows (a cancelled conference makes many guests vanish together, which the independent binomial understates), and prepaid non-refundable rates (no-shows pay anyway, which changes the revenue side).
- **In the system:** overbooking is a per-hotel, per-night `overbook_limit` that the inventory condition includes. It's a business setting, never an accident of concurrency. The §9 naive version "overbooked" one night by up to 188 guests by accident.

## 12. Deep dive: travel sites and stale copies
> **In one line:** every channel that sells from a copy of availability can sell a room that's gone, or refuse one that came back; either refresh fast, ask before confirming, or split the inventory into allotments.
>
> **Picture:** photocopies of the reservation book given to two agencies; whoever has the older copy may sell a room twice.

```java
import java.util.*;

public class ChannelSync {                                                      // one hotel sold on its own site and two travel sites that copy its availability (the same output every run)
    public static void main(String[] a) {
        int rooms = 10, nights = 2_000, requests = 40;
        System.out.println(rooms + " rooms, " + requests + " one-room requests in a 3-hour sale, 40% on the hotel's site and 30% on each of two travel sites; averages over " + String.format("%,d", nights) + " nights;\n20% of bookings are cancelled later in the sale (the room comes back):");
        System.out.println("  strategy                                      booked  overbooked  turned away while a room was free");
        String[] strategies = {"copy refreshed every 1 h", "copy refreshed every 5 min", "copy refreshed every 30 s", "copy refreshed instantly", "ask the hotel before confirming", "fixed allotment (4 / 3 / 3)"};
        for (String s : strategies) {
            double booked = 0, over = 0, lost = 0;
            for (int n = 0; n < nights; n++) {
                Random r = new Random(n); long[] at = new long[requests]; int[] ch = new int[requests];
                for (int i = 0; i < requests; i++) { at[i] = r.nextInt(10_800); double x = r.nextDouble(); ch[i] = x < .4 ? 0 : x < .7 ? 1 : 2; }
                List<long[]> ev = new ArrayList<>(); for (int i = 0; i < requests; i++) ev.add(new long[]{at[i], 0, i});   // {time, 0 request / 1 cancel, who}
                ev.sort((x, y) -> Long.compare(x[0], y[0]));
                long every = s.contains("1 h") ? 3_600 : s.contains("5 min") ? 300 : s.contains("30 s") ? 30 : 0;
                int truth = rooms; int[] copy = {rooms, rooms, rooms}; long[] refreshed = {0, 0, 0}; int[] allot = {4, 3, 3};
                PriorityQueue<long[]> q = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); q.addAll(ev);
                while (!q.isEmpty()) {
                    long[] e = q.poll(); long t = e[0]; int i = (int) e[2], c = ch[i];
                    if (e[1] == 1) { truth++; if (s.startsWith("fixed")) allot[c]++; continue; }   // a cancellation gives the room back (to its channel's allotment)
                    boolean ok;
                    if (s.startsWith("fixed")) { ok = allot[c] > 0; if (ok) { allot[c]--; truth--; booked++; } else if (truth > 0) lost++; }
                    else if (c == 0 || s.startsWith("ask") || every == 0) { ok = truth > 0; if (ok) { truth--; booked++; } }   // the hotel's own site, or a site that checks with the hotel, sees the truth
                    else {
                        long last = t / every * every; if (last > refreshed[c]) { copy[c] = truth; refreshed[c] = last; }   // the travel site's copy, as of its last refresh
                        ok = copy[c] > 0;
                        if (ok) { copy[c]--; if (truth > 0) { truth--; booked++; } else { over++; ok = false; } }   // it sells from its copy; the hotel learns of the booking at once
                        else if (truth > 0) lost++;
                    }
                    if (ok && r.nextDouble() < 0.2) q.add(new long[]{t + 1 + r.nextInt(10_800 - (int) Math.min(t, 10_799)), 1, i});   // cancelled later in the sale
                }
            }
            System.out.printf("  %-44s %6.2f  %10.3f  %33.3f%n", s, booked / nights, over / nights, lost / nights);
        }
    }
}
```

Real output (JDK 21):

```text
10 rooms, 40 one-room requests in a 3-hour sale, 40% on the hotel's site and 30% on each of two travel sites; averages over 2,000 nights;
20% of bookings are cancelled later in the sale (the room comes back):
  strategy                                      booked  overbooked  turned away while a room was free
  copy refreshed every 1 h                      12.17       1.957                              1.556
  copy refreshed every 5 min                    12.32       0.031                              0.068
  copy refreshed every 30 s                     12.32       0.000                              0.001
  copy refreshed instantly                      12.32       0.000                              0.000
  ask the hotel before confirming               12.32       0.000                              0.000
  fixed allotment (4 / 3 / 3)                   12.10       0.000                              7.900
```

- "Booked" can exceed 10 rooms because 20% of bookings are cancelled during the sale and the rooms are sold again.
- **Hourly copies** overbooked about 2 rooms a night and also turned away guests while rooms were free (after cancellations the copy still said "sold out").
- **5-minute refresh** cut overbooking to 0.03 a night; **30 s** to almost nothing.
- **Asking the hotel before confirming** (a real-time availability check and booking call to the hotel's system) removed both errors, at the price of depending on the hotel's system being up and fast.
- **Fixed allotments** never overbook, but a channel with no rooms left turned away 7.9 guests a night while other channels' rooms sat empty.
- What channel managers do, as I know it: push changes within seconds (not periodic snapshots), with the OTA confirming bookings through the channel manager; allotments are mostly used for groups and wholesalers.

## 13. Search
> **In one line:** a denormalized, eventually consistent index per city, re-checked at hold time.
>
> **Picture:** the brochure rack is printed from the book every few seconds; the desk checks the book itself before taking money.

- **Index content:** per hotel and check-in date, for lengths of stay 1–14: available (yes/no) and the lowest total price per room type. Built from inventory and rate events.
- **Updates:** about 313 night-cells change per second at peak (§4); each change touches the index entries for every stay that includes that night (with stays up to 14 nights: check-in 0–13 nights earlier, and only lengths long enough to reach it, 14 + 13 + … + 1 = 105 entries; practice A1 computes it), so the indexer batches by hotel.
- **Staleness:** a few seconds is fine because the hold re-checks; when it fails, the UI says "just sold out" and suggests alternatives.
- **Caching:** cache the search results for popular (city, dates) pairs for seconds; never cache the hold or booking answers.

## 14. Failures
> **In one line:** what breaks and what the system does.
>
> **Picture:** the hotel's emergency procedures binder.

- **Inventory shard down:** that hotel's bookings fail fast with "try again"; search still works from the index (and may show stale availability).
- **Payment slow:** the hold covers it; the rescue path handles payments after expiry.
- **Duplicate requests** (double click, retry after a timeout): idempotency keys on holds and reservations.
- **Lost event to an OTA:** the channel manager resends by sequence number; periodic full syncs repair drift.
- **Overbooked by accident** (a bug or a stale channel): detect by reconciling reservations against counts nightly; the hotel walks guests or the OTA relocates them.
- **Sweeper stopped:** expired holds keep rooms blocked; alert on the oldest expired hold still held.

## 15. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs use.
>
> **Picture:** the toolbox.

| Built-in | What it does inside | Cost / caveat |
|---|---|---|
| `AtomicIntegerArray` | an `int[]` whose elements are read and changed with atomic CPU instructions | `compareAndSet` per element; no lock |
| `compareAndSet(i, v, v - 1)` in a loop | the conditional decrement: retry if someone changed the value meanwhile | spins under contention |
| `ReentrantLock[]` (one per night) | a lock object per night; `lock()` parks the thread if held | lock in a fixed order to avoid deadlock |
| `synchronized` method | the object's monitor | simple, one thread at a time |
| `PriorityQueue<long[]>` (simulations) | a binary heap of events by time | O(log n) add and poll |
| `Random(seed)` | a linear congruential generator; the same seed gives the same sequence | used so every run prints the same numbers |
| `-Math.log(1 - u) * mean` | an exponential gap between arrivals (a Poisson process) | `1 - u` avoids `log(0)` |
| `Math.pow` + the recurrence `d[s] = d[s-1] × (n-s+1)/s × p/(1-p)` | binomial probabilities without huge factorials | stable for n ≈ 100 |

## 16. Common mistakes
> **In one line:** the bugs that cost hotels and booking sites money.
>
> **Picture:** the complaints desk.

1. **Check availability, then book, in two steps** (§9).
2. **Closed date ranges:** an extra night charged and blocked.
3. **Searching the booking database** instead of an index.
4. **Trusting search results at booking time** without re-checking.
5. **Holds that never expire**, or expire without a rescue path for late payments.
6. **Charging the card before the reservation is confirmed**, without a void on failure.
7. **Overbooking by accident** (stale channels, races) instead of by a stated limit.
8. **Locking nights in different orders** in different code paths: deadlocks.
9. **Timestamps instead of hotel-local dates** for nights.
10. **One global lock for all hotels** (only the room type needs one).
11. **Allotments for every channel**: empty rooms in one, refusals in another.
12. **No audit log of inventory changes**: overbookings can't be explained.

## 17. Every-corner checklist
> **In one line:** tick these before the design review ends.
>
> **Picture:** the night manager's checklist.

- [ ] Inventory per hotel, room type and night; [check-in, check-out) everywhere.
- [ ] Taking a stay: conditional update per night, in date order, all or nothing.
- [ ] Overbooking only through a stated per-night limit.
- [ ] Holds with a TTL, a sweeper that's safe to run twice, and a rescue path for late payments.
- [ ] Payment authorized during the hold, captured after confirmation, voided on failure.
- [ ] Idempotency keys on hold and reservation.
- [ ] Outbox → events → search index and channel manager.
- [ ] Search index eventually consistent; hold re-checks.
- [ ] Channels: push changes within seconds; real-time check for bookings where possible.
- [ ] Sharding by hotel; nightly reconciliation of counts against reservations.

## 18. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How do you prevent double booking?** A conditional update per night (`WHERE sold + held < total + limit`) in one transaction, all nights or none, in date order.
2. **Why count per room type instead of per room?** Guests book types; rooms are assigned at check-in, which also lets the hotel move guests between rooms.
3. **How does search scale?** A precomputed, denormalized index per city, updated from inventory events; seconds of staleness are fine because the hold re-checks.
4. **What if payment takes longer than the hold?** Re-check availability when the payment arrives; book if possible, otherwise void the payment and tell the guest.
5. **How long should a hold last?** Long enough for most payers (10–15 minutes); shorter frees rooms faster but rescues more late payments.
6. **Why do hotels overbook?** No-shows and late cancellations; the best level depends on the no-show rate and the cost of walking a guest.
7. **How do you sync with Expedia and Booking.com?** A channel manager pushes every change within seconds; OTAs confirm bookings through it; nightly full syncs repair drift.
8. **How do you shard?** By hotel id, so a booking's rows are on one shard and one transaction.
9. **How do you handle a hot hotel night?** The conditional update fails fast once sold out; cache "sold out" briefly in front; a queue for launches (Day 27).
10. **How do you model dates?** Hotel-local dates; half-open ranges.
11. **What's in the outbox?** Every inventory change with its reason and reference, in the same transaction as the change.
12. **How do you change a booking's dates?** In one transaction: take the new nights (conditionally), return the old ones; if the new nights fail, nothing changes.

## 19. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the hotel group's incident channel.

1. **"Two guests arrived with confirmations for the last room."** Look for check-then-write in a code path, a stale channel, or a missing condition; reconcile; the audit log tells which.
2. **"Search shows rooms, booking says sold out, all day."** The search indexer is lagging or stopped; check its consumer lag.
3. **"Guests were charged but have no booking."** Payment captured before confirmation, or a failed confirmation without a void; fix the order and refund.
4. **"After the festival sale opened, the database fell over."** 100 attempts a second on one row plus retries; fail fast once sold out, cache "sold out", queue the launch.
5. **"An OTA keeps selling a room we closed an hour ago."** Hourly snapshots instead of pushed changes; switch to pushes or real-time checks.
6. **"Every night we walk three guests."** The overbooking limit is too high for the real no-show rate; recompute from recent data and per day of week.
7. **"Deadlocks at check-out time."** Two code paths lock nights in different orders (booking vs modification); always lock in date order.

## 20. Practice tasks
> **In one line:** estimates, designs and code for the same system.
>
> **Picture:** three drills at the training hotel.

**Practice set:** [Day 42 practice problems](day-42-practice-problems.md): A1–A3 estimates (the search index size and update rate, holds during a flash sale, channel update volume), B1–B3 designs (Airbnb-style single listings, group blocks with a release date, per-night dynamic pricing), C1–C6 Java (availability over a half-open range, all-or-nothing booking with undo, holds with late payments, the overbooking limit from the binomial, a stay's price with rate rules, releasing a group block).

## 21. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the night manager's screen.

- Inventory = count per hotel, room type, night; [check-in, check-out).
- Book = conditional update per night, date order, all or none.
- Search = eventually consistent index; hold re-checks.
- Hold 10–15 min + rescue late payments; authorize, then capture.
- Overbook only by a stated limit (binomial: 8% no-shows → about +7 per 100 for the best expected profit, with a 24% chance of a walk).
- Channels: push within seconds or check in real time; allotments waste rooms.
