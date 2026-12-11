# System Design Day 27: Design a ticket booking system like Ticketmaster (requirements, estimates for a hot on-sale, API, data model, high-level design, preventing double booking measured with real threads, seat holds with expiry measured on a simulated on-sale, a virtual waiting room measured against an unprotected checkout, fairness and bots, the seat map read path, payments and idempotency, general admission counters, failures)

**Goal:**
- Design the system that sells tickets for events, from a quiet Tuesday to the moment **2 million fans** try to buy **60,000 seats** at 10:00:00.
- Understand what this question is really about: **contention** on a small, hot inventory, **never selling a seat twice**, **temporary holds** that expire, and **protecting checkout with a waiting room**.
- Size it, and handle the follow-ups: payments that fail or hang, bots and scalpers, fairness, general admission, and failures.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 (21.0.13.1) on 6 Dec 2026, and the real outputs are pasted under it: the estimates; **real threads** racing for the same seat with check-then-write, a conditional write and a lock per seat; a simulated 30-minute on-sale of 5,000 seats with four hold timers (fixed seed); and 200,000 fans arriving in one minute, with and without a waiting room, plus FIFO vs lottery admission (fixed seed).
- The thread race in part 3 of `DoubleBooking` depends on timing, so its count of double-promised seats **changes from run to run** (51–67 in my runs); the other numbers are the same every run.
- The "no waiting room" case uses an **assumed** overload model (each second, the server finishes `500 × min(1, 2,000 / active sessions)` orders and every waiting fan retries once per second). It shows the shape of congestion collapse; it is not a measurement of a real system.
- **No database, Redis or payment provider is used on this machine; nothing was installed.** SQL and Redis commands are marked `not run` and described as I know them.
- Builds on [Day 4](day-04-databases-at-scale.md) (sharding), [Day 7](day-07-rate-limiting.md) (rate limiting), [Day 17](day-17-payment-system.md) (payments and idempotency) and [Day 6](day-06-message-queues-event-driven.md) (queues).

---

## 1. The problem
> **In one line:** let people pick seats and pay, never sell a seat twice, and stay up when everyone arrives at the same second.
>
> **Picture:** a school concert with numbered chairs: parents put their name card on a chair (a hold), go to pay at the desk, and the card is removed if they don't pay in 10 minutes; when the whole town arrives at once, a teacher at the gate lets people in a few at a time.

- Most of the year traffic is tiny (about 13 tickets per second worldwide in the estimate below).
- A hot on-sale is the opposite: a few minutes of extreme demand for a **small, fixed inventory**, where every request is for the **same rows**.
- Wrong answers are expensive: two fans with the same seat, or a seat stuck "held" while fans are told it's sold out.

## 2. Key definitions
> **In one line:** the words of booking systems.
>
> **Picture:** labels on the concert hall's box office.

| Term | Meaning |
|---|---|
| Event / venue / seat | A show at a place; the venue's seat map has sections, rows and seats. |
| Inventory | The seats (or general admission tickets) for an event and their state. |
| Hold (reservation) | A seat kept for one user for a short time while they pay. |
| TTL | Time to live: when a hold expires by itself. |
| Double booking | One seat sold (or promised) to two people. |
| Conditional write | An update that only happens if the row is still in the expected state (`WHERE status = 'FREE'`), so exactly one writer wins. |
| Optimistic / pessimistic locking | Check a version when writing and retry on conflict / lock the row first (`SELECT ... FOR UPDATE`). |
| On-sale | The moment tickets go on sale. |
| Virtual waiting room | A queue in front of checkout that lets users in at the rate checkout can handle. |
| Admission token | A signed pass that proves a user's turn has come. |
| General admission (GA) | Tickets without seat numbers: only a count. |
| Idempotency key | A client-chosen id that makes retrying a payment or order safe. |
| Goodput | Useful work completed per second (orders), as opposed to requests received. |

## 3. Step 1: requirements
> **In one line:** browse, hold, pay, get a ticket; correct under contention; survive the on-sale peak.
>
> **Picture:** the box office's rule sheet.

Functional:
- Search events; view an event's seat map with availability.
- Hold up to N seats (e.g. 8) for a few minutes; pay; get tickets (QR codes); release or let holds expire.
- Waiting room for hot events; order history; cancellations and refunds (briefly).

Non-functional:
- **Never sell a seat twice** (strong consistency for the seat state).
- The seat map can be slightly stale (seconds); the hold is the source of truth.
- Hot on-sale: 2 million users in the first minute, ~200,000 seat-map requests per second.
- Fair, bot-resistant, and the site stays up even when the event sells out in seconds.

Out of scope (say so): venue management tools, dynamic pricing, the resale marketplace (a follow-up), recommendations.

## 4. Step 2: estimates
> **In one line:** normal traffic is tiny; the on-sale is a short spike on a few MB of data; checkout capacity, not storage, is the limit.
>
> **Picture:** the back of the box-office ledger.

```java
public class TicketEstimates {                                                  // back-of-the-envelope numbers for a ticket on-sale
    public static void main(String[] a) {
        long eventsPerYear = 500_000, ticketsPerYear = 400_000_000L;
        System.out.printf("normal days: %,d tickets/year = %,.0f per second on average (tiny)%n", ticketsPerYear, ticketsPerYear / (365 * 86_400.0));
        long fans = 2_000_000, seats = 60_000; int refreshPerMin = 6;
        System.out.printf("hot on-sale: %,d fans for %,d seats (%.0f fans per seat)%n", fans, seats, (double) fans / seats);
        System.out.printf("  if every fan hits the seat map %d times a minute: %,d requests/s at 10:00:00%n", refreshPerMin, fans * refreshPerMin / 60);
        long checkoutPerSec = 1_000; double secondsToSell = seats / 4.0 / checkoutPerSec;   // ~4 seats per order
        System.out.printf("  orders of ~4 seats at %,d checkouts/s: all %,d seats sold in %.0f seconds%n", checkoutPerSec, seats, secondsToSell);
        System.out.printf("  so the waiting room admits ~%,d fans/s and most fans learn 'sold out' while still in the queue%n", checkoutPerSec);
        long seatRows = eventsPerYear * 20_000L;                                 // ~20,000 seats per event on average
        System.out.printf("seat inventory: %,d events x 20,000 seats = %,d seat rows/year, %.1f TB at 100 bytes each%n", eventsPerYear, seatRows, seatRows * 100 / 1e12);
        System.out.printf("one hot event's seats: %,d rows x 100 B = %.0f MB: fits in one database shard and in memory%n", seats, seats * 100 / 1e6);
        long holdSec = 600, holds = checkoutPerSec * holdSec;
        System.out.printf("holds alive at once with a %d-minute timer: up to %,d (one row or key each, with an expiry)%n", holdSec / 60, holds);
    }
}
```

Real output (JDK 21):

```text
normal days: 400,000,000 tickets/year = 13 per second on average (tiny)
hot on-sale: 2,000,000 fans for 60,000 seats (33 fans per seat)
  if every fan hits the seat map 6 times a minute: 200,000 requests/s at 10:00:00
  orders of ~4 seats at 1,000 checkouts/s: all 60,000 seats sold in 15 seconds
  so the waiting room admits ~1,000 fans/s and most fans learn 'sold out' while still in the queue
seat inventory: 500,000 events x 20,000 seats = 10,000,000,000 seat rows/year, 1.0 TB at 100 bytes each
one hot event's seats: 60,000 rows x 100 B = 6 MB: fits in one database shard and in memory
holds alive at once with a 10-minute timer: up to 600,000 (one row or key each, with an expiry)
```

- **Storage is easy:** one hot event is ~6 MB of seat rows: it fits on one database shard and in memory. A year's seats are about a terabyte, sharded by event.
- **Reads dominate:** 200,000 seat-map requests per second must come from caches and CDNs, not the seat database.
- **Checkout is the bottleneck:** at ~1,000 checkouts per second the whole event sells in about 15 seconds. Most of the 2 million fans will never buy, so the design must tell them quickly and cheaply.
- **Holds:** up to ~600,000 live holds with a 10-minute timer, each needing an expiry.

## 5. Step 3: the API
> **In one line:** read the map, hold seats, pay for the hold.
>
> **Picture:** the box office's three windows: look, reserve, pay.

```text
GET  /v1/events?city=Chennai&from=2026-12-20                         -> [{eventId, name, venue, time}]
GET  /v1/events/{eventId}/seats                                        -> {sections: [{row, seats: [{seatId, price, status}]}], asOf}
POST /v1/events/{eventId}/holds        (needs an admission token on hot events)
     body {seatIds: [...]}  Idempotency-Key: <uuid>                    -> 201 {holdId, expiresAt} | 409 {takenSeatIds}
POST /v1/holds/{holdId}/purchase       Idempotency-Key: <uuid>  body {paymentMethod}   -> 200 {orderId, tickets} | 410 hold expired
DELETE /v1/holds/{holdId}                                              -> 204
GET  /v1/queue/{eventId}/status                                        -> {position, estimatedWaitSeconds, token?}
```

- A hold request is **all or nothing** for its seats: either all are held or none.
- `409` lists the seats that were taken, so the client can update the map without reloading it all.

## 6. Step 4: the data model
> **In one line:** a seat row per (event, seat) with a status and a version, holds with an expiry, orders and tickets; all of one event on one shard.
>
> **Picture:** one ledger page per concert, one line per chair.

```sql
-- not run: PostgreSQL-style tables (sharded by event_id)
CREATE TABLE event_seat (
  event_id   BIGINT, seat_id INT, section TEXT, row_label TEXT, seat_no INT, price_cents INT,
  status     TEXT NOT NULL,            -- FREE / HELD / SOLD
  hold_id    UUID, hold_expires_at TIMESTAMPTZ, order_id UUID, version INT NOT NULL DEFAULT 0,
  PRIMARY KEY (event_id, seat_id));
CREATE TABLE hold  (hold_id UUID PRIMARY KEY, event_id BIGINT, user_id BIGINT, expires_at TIMESTAMPTZ, status TEXT, idem_key TEXT UNIQUE);
CREATE TABLE orders(order_id UUID PRIMARY KEY, hold_id UUID UNIQUE, user_id BIGINT, amount_cents INT, status TEXT, idem_key TEXT UNIQUE);
CREATE TABLE ticket(ticket_id UUID PRIMARY KEY, order_id UUID, event_id BIGINT, seat_id INT, qr_secret TEXT,
  UNIQUE (event_id, seat_id));        -- the last line of defence: a seat can have only one ticket
```

- `UNIQUE (event_id, seat_id)` on tickets means that even a bug can't issue two tickets for one seat: the second insert fails.
- `hold_id UNIQUE` on orders means one hold becomes at most one order.

## 7. Step 5: the high-level design
> **In one line:** CDN and cache for event pages and seat maps; a waiting room in front of hold and checkout; a booking service doing conditional writes on the event's shard; a payment step; an expiry worker; tickets out.
>
> **Picture:** a gate with a queue, a box office that marks the ledger, a cashier, and a cleaner who removes old name cards.

```text
users ──► CDN (event pages, static map) ──► API gateway (auth, rate limits, bot checks)
                                              │
              ┌───────────────────────────────┼──────────────────────────────┐
              ▼                               ▼                              ▼
       search service                  waiting room service           seat-map read service
       (events index)                  (queue, admission tokens)       (cache of availability,
                                              │                         refreshed from the seat DB / change stream)
                                              ▼
                                       booking service ──► seat DB (sharded by event; conditional writes)
                                              │                         │
                                              ▼                         ▼
                                       payment service ──► provider   hold-expiry worker (releases expired holds)
                                              │
                                              ▼
                                       ticketing (QR), notifications (email/push via a queue)
```

- **Writes for one event go to one shard**, where a database transaction or conditional update can guarantee correctness. The hot event can get its own shard.
- **Reads are served from a cache** that is a few seconds behind; the hold call is what really decides.

## 8. Deep dive: never sell a seat twice
> **In one line:** "check, then write" lets everyone win; a conditional write (or a row lock) lets exactly one win.
>
> **Picture:** eight parents see an empty chair at the same moment; if each just sits down after looking, they all think it's theirs; if the chair has a name card that can only be placed when no card is there, only the first succeeds.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// Real threads trying to book seats. A seat is 0 (free) or the id of the user who holds it.
public class DoubleBooking {
    public static void main(String[] args) throws Exception {
        // 1) 8 users press "book seat 7" together. Check-then-write with a barrier between the check and the write,
        //    which forces the unlucky timing that happens on a real on-sale.
        int users = 8;
        int[] seat = new int[1]; List<Integer> told = Collections.synchronizedList(new ArrayList<>());
        CyclicBarrier afterCheck = new CyclicBarrier(users);
        runAll(users, u -> {
            boolean free = seat[0] == 0;                                       // SELECT status FROM seats WHERE id = 7
            await(afterCheck);
            if (free) { seat[0] = u; told.add(u); }                            // UPDATE seats SET holder = ? WHERE id = 7
        });
        System.out.printf("check-then-write   : %d users were told 'seat 7 is yours', the seat row says user %d%n", told.size(), seat[0]);

        // 2) the same race with a conditional write: UPDATE ... SET holder = ? WHERE id = 7 AND holder = 0 (rows changed = 1 means you won)
        AtomicInteger seat2 = new AtomicInteger(0); List<Integer> told2 = Collections.synchronizedList(new ArrayList<>());
        CyclicBarrier together = new CyclicBarrier(users);
        runAll(users, u -> { await(together); if (seat2.compareAndSet(0, u)) told2.add(u); });
        System.out.printf("conditional write  : %d user told 'yours' (user %d), %d told 'just taken'%n", told2.size(), seat2.get(), users - told2.size());

        // 3) a busy on-sale: 16 threads, 40,000 attempts on 2,000 seats, random seats; count seats promised to 2+ users
        for (String mode : new String[]{"check-then-write", "conditional write", "lock per seat"}) {
            int n = 2_000; AtomicIntegerArray s = new AtomicIntegerArray(n); int[] plain = new int[n];
            AtomicIntegerArray promised = new AtomicIntegerArray(n); Object[] locks = new Object[n];
            for (int i = 0; i < n; i++) locks[i] = new Object();
            AtomicInteger id = new AtomicInteger(1);
            runAll(16, w -> {
                Random r = new Random(w);
                for (int k = 0; k < 2_500; k++) {
                    int x = r.nextInt(n), u = id.getAndIncrement();
                    switch (mode) {
                        // a simulated 20 us database round trip: between the read and the write, before the conditional write, inside the lock
                        case "check-then-write" -> { if (plain[x] == 0) { rtt(); plain[x] = u; promised.incrementAndGet(x); } }
                        case "conditional write" -> { rtt(); if (s.compareAndSet(x, 0, u)) promised.incrementAndGet(x); }
                        default -> { synchronized (locks[x]) { if (s.get(x) == 0) { rtt(); s.set(x, u); promised.incrementAndGet(x); } } }
                    }
                }
            });
            int dbl = 0, sold = 0; for (int i = 0; i < n; i++) { if (promised.get(i) > 0) sold++; if (promised.get(i) > 1) dbl++; }
            System.out.printf("%-18s : %,d seats sold, %,d seats promised to 2+ users%n", mode, sold, dbl);
        }
    }
    static void rtt() { java.util.concurrent.locks.LockSupport.parkNanos(20_000); }
    interface Body { void run(int u) throws Exception; }
    static void runAll(int n, Body b) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(n); List<Future<?>> fs = new ArrayList<>();
        for (int i = 1; i <= n; i++) { int u = i; fs.add(ex.submit(() -> { b.run(u); return null; })); }
        for (Future<?> f : fs) f.get();
        ex.shutdown();
    }
    static void await(CyclicBarrier b) { try { b.await(); } catch (Exception e) { throw new RuntimeException(e); } }
}
```

Real output (JDK 21):

```text
check-then-write   : 8 users were told 'seat 7 is yours', the seat row says user 7
conditional write  : 1 user told 'yours' (user 8), 7 told 'just taken'
check-then-write   : 2,000 seats sold, 57 seats promised to 2+ users
conditional write  : 2,000 seats sold, 0 seats promised to 2+ users
lock per seat      : 2,000 seats sold, 0 seats promised to 2+ users
```

What it shows:
- **Check-then-write:** all **8** users were told "seat 7 is yours", and the row holds just one of them (the last writer). The other 7 would find out at the stadium. On a busy on-sale with a 20 µs database round trip between the read and the write, **57 of 2,000 seats** were promised to two or more users in the pasted run (51–67 across my runs; it changes every run).
- **Conditional write** (compare-and-set: `UPDATE event_seat SET status='HELD', hold_id=? WHERE event_id=? AND seat_id=? AND status='FREE'`, then check that 1 row changed): exactly **1** winner, 0 double bookings.
- **A lock per seat** (`SELECT ... FOR UPDATE` then `UPDATE`) is also correct, but it holds the lock across a round trip, which makes waiting worse on a hot row.
- For a hold of **several seats**, do it in **one transaction**: `UPDATE ... WHERE seat_id IN (...) AND status='FREE'` and **commit only if the changed row count equals the number of seats**, else roll back and return `409`. Lock rows in a fixed order (by seat id) to avoid deadlocks.
- **Redis as the hold store** is a common alternative, as I know it: `SET hold:{event}:{seat} {holdId} NX EX 600` per seat (NX = only if absent; EX = expiry), or a Lua script to hold several seats atomically. Then the durable database must still get the final sale, with the unique constraint as a safety net.
- **Optimistic locking with a version column** (`WHERE version = ?`) is the same idea; it suits low contention. On a hot on-sale most attempts conflict, so return "taken" at once rather than retrying.

```sql
-- not run: hold 3 seats or none (PostgreSQL style)
BEGIN;
UPDATE event_seat SET status = 'HELD', hold_id = :hold, hold_expires_at = now() + interval '10 minutes', version = version + 1
 WHERE event_id = :e AND seat_id IN (:s1, :s2, :s3) AND status = 'FREE';
-- if the update count != 3: ROLLBACK and return 409; else:
INSERT INTO hold (hold_id, event_id, user_id, expires_at, status, idem_key) VALUES (:hold, :e, :u, now() + interval '10 minutes', 'ACTIVE', :key);
COMMIT;
```

## 9. Deep dive: holds and expiry
> **In one line:** a hold that never expires loses seats to people who left; a hold that expires too soon loses sales from people still paying.
>
> **Picture:** name cards on chairs: without a rule, cards from parents who went home stay forever; with a 30-second rule, parents lose their chair while still at the cash desk.

```java
import java.util.*;

// An on-sale of 5,000 seats, one simulated second per step. Buyers arrive, hold 2 seats, and either pay
// (after 60-240 s) or walk away without releasing. Compare hold timers.
public class HoldExpiry {
    public static void main(String[] args) {
        System.out.println("hold timer | sold after 10 min | sold after 30 min | seats stuck in dead holds at 30 min | payments refused (hold already expired)");
        for (int ttl : new int[]{0, 900, 300, 120}) {                          // 0 = holds never expire
            Random r = new Random(11);
            int seats = 5_000, free = seats, sold = 0, lateBuyers = 0, at10 = 0;
            PriorityQueue<long[]> expiries = new PriorityQueue<>(Comparator.comparingLong(x -> x[0]));   // {time, seatsHeld, holdId}
            PriorityQueue<long[]> pays = new PriorityQueue<>(Comparator.comparingLong(x -> x[0]));       // {time, seatsHeld, holdId}
            Set<Long> live = new HashSet<>(); long nextId = 0; int dead = 0;
            for (int t = 0; t < 1_800; t++) {
                while (!expiries.isEmpty() && expiries.peek()[0] <= t) { long[] e = expiries.poll(); if (live.remove(e[2])) free += e[1]; }
                while (!pays.isEmpty() && pays.peek()[0] <= t) {
                    long[] p = pays.poll();
                    if (live.remove(p[2])) sold += p[1]; else lateBuyers++;         // the hold had expired: the payment is refused
                }
                for (int k = 0; k < 20 && free >= 2; k++) {                        // 20 buyers per second reach checkout
                    free -= 2; long id = nextId++; live.add(id);
                    boolean abandons = r.nextInt(100) < 30;                        // 30% close the tab and never come back
                    if (ttl > 0) expiries.add(new long[]{t + ttl, 2, id});
                    if (!abandons) pays.add(new long[]{t + 60 + r.nextInt(181), 2, id});
                    else if (ttl == 0) dead += 2;
                }
                if (t == 599) at10 = sold;
            }
            int stuck = ttl == 0 ? dead : 0;
            if (ttl > 0) { for (long[] e : expiries) if (live.contains(e[2]) && pays.stream().noneMatch(p -> p[2] == e[2])) stuck += e[1]; }
            System.out.printf("%-10s | %,17d | %,17d | %,35d | %,d%n", ttl == 0 ? "none" : ttl / 60 + " min", at10, sold, stuck, lateBuyers);
        }
    }
}
```

Real output (JDK 21):

```text
hold timer | sold after 10 min | sold after 30 min | seats stuck in dead holds at 30 min | payments refused (hold already expired)
none       |             3,418 |             3,418 |                               1,582 | 0
15 min     |             3,418 |             4,504 |                                 496 | 0
5 min      |             4,402 |             4,996 |                                   4 | 0
2 min      |             3,432 |             4,888 |                                  38 | 4,731
```

What it shows:
- **No expiry:** 30% of buyers walked away, so **1,582 seats stayed in dead holds** and only 3,418 of 5,000 were sold, while fans were told "sold out".
- **A 15-minute hold** recovered the abandoned seats, but only after 15 minutes: 4,504 sold after 30 minutes.
- **A 5-minute hold** sold **4,996** of 5,000: abandoned seats came back quickly, and every buyer who pays within 1–4 minutes finished in time.
- **A 2-minute hold** was too short for these buyers: **4,731 payments were refused** because the hold had already expired. Each of those is an unhappy fan who typed in a card, and seats churn between holders.
- So: choose the timer from the real **checkout time distribution** (e.g. its p95 plus a margin), show a **countdown**, and maybe allow one extension.
- **How expiry runs:** keep `hold_expires_at` on the row and treat an expired hold as free **when reading and writing** (`WHERE status='FREE' OR (status='HELD' AND hold_expires_at < now())`), so correctness doesn't depend on a cleaner. A background worker (or Redis key expiry, or a delayed queue) then releases seats and refreshes the cache. The payment step must check the hold is still valid **in the same transaction** that marks seats SOLD.

## 10. Deep dive: the virtual waiting room
> **In one line:** let fans in at the rate checkout can serve; everyone else waits in a cheap queue and hears "sold out" without touching the database.
>
> **Picture:** a teacher at the hall door letting in 20 parents a minute, handing each a numbered slip.

```java
import java.util.*;

// 200,000 fans arrive within the first minute; checkout can serve 500 orders per second at most.
// Without admission control, too many concurrent sessions slow everyone down (timeouts, retries).
public class WaitingRoom {
    public static void main(String[] args) {
        int fans = 200_000, cap = 500, seats = 60_000 / 4;                      // 15,000 orders of 4 seats
        Random r = new Random(5);
        int[] arrive = new int[fans]; for (int i = 0; i < fans; i++) arrive[i] = r.nextInt(60);
        Arrays.sort(arrive);

        // A) no waiting room: everyone hammers checkout. Goodput falls as concurrency grows past capacity:
        //    each second the server completes cap * min(1, cap*4 / active) orders (the rest time out and retry).
        int active = 0, idx = 0, sold = 0, t = 0, soldOutAt = -1; long attempts = 0;
        while (sold < seats && t < 3_600) {
            while (idx < fans && arrive[idx] <= t) { active++; idx++; }
            attempts += active;
            int done = (int) Math.min(active, cap * Math.min(1.0, cap * 4.0 / Math.max(1, active)));
            done = Math.min(done, seats - sold); sold += done; active -= done; t++;
        }
        soldOutAt = t;
        System.out.printf("A) no waiting room : sold out after %,d s; %,d checkout requests hit the servers (%.0f per order)%n", soldOutAt, attempts, (double) attempts / seats);

        // B) waiting room: fans get a queue position; checkout admits up to cap per second, FIFO by arrival
        int admitted = 0, soldB = 0, tB = 0; long sumWait = 0; int maxWait = 0;
        while (soldB < seats) {
            int ready = 0; while (admitted + ready < fans && arrive[admitted + ready] <= tB && ready < cap) ready++;
            int n = Math.min(ready, seats - soldB);
            for (int k = 0; k < n; k++) { int w = tB - arrive[admitted + k]; sumWait += w; maxWait = Math.max(maxWait, w); }
            admitted += n; soldB += n; tB++;
        }
        System.out.printf("B) waiting room    : sold out after %,d s; %,d checkout requests (1 per order); buyers waited %.1f s on average, %d s at most%n", tB, soldB, (double) sumWait / soldB, maxWait);
        System.out.printf("   fans told 'sold out' while still in the queue: %,d of %,d%n", fans - soldB, fans);

        // C) fairness: who gets in? FIFO rewards the fastest clickers (and bots); a lottery among everyone who arrived by 10:00:00 + 60 s does not
        int early = 0; for (int i = 0; i < soldB; i++) if (arrive[i] < 5) early++;
        int[] perm = new int[fans]; for (int i = 0; i < fans; i++) perm[i] = i;
        for (int i = fans - 1; i > 0; i--) { int j = r.nextInt(i + 1); int x = perm[i]; perm[i] = perm[j]; perm[j] = x; }
        int earlyL = 0; for (int i = 0; i < soldB; i++) if (arrive[perm[i]] < 5) earlyL++;
        int firstFive = 0; for (int x : arrive) if (x < 5) firstFive++;
        System.out.printf("C) %,d fans (%.1f%%) arrived in the first 5 s: FIFO gave them %,d of %,d orders; a lottery gave them %,d%n",
            firstFive, 100.0 * firstFive / fans, early, soldB, earlyL);
    }
}
```

Real output (JDK 21):

```text
A) no waiting room : sold out after 2,778 s; 527,316,484 checkout requests hit the servers (35154 per order)
B) waiting room    : sold out after 30 s; 15,000 checkout requests (1 per order); buyers waited 12.7 s on average, 25 s at most
   fans told 'sold out' while still in the queue: 185,000 of 200,000
C) 16,519 fans (8.3%) arrived in the first 5 s: FIFO gave them 15,000 of 15,000 orders; a lottery gave them 1,256
```

What it shows:
- **Without a waiting room** (the assumed overload model): with 200,000 sessions all retrying, checkout spends its time on timeouts. Goodput collapsed, the 15,000 orders took **2,778 s** instead of 30 s, and the servers saw **527 million** checkout requests. The real numbers depend on the system, but **congestion collapse** is real: past capacity, more load means less useful work.
- **With a waiting room** admitting 500 per second: sold out after **30 s**, exactly 1 checkout request per order, buyers waited 12.7 s on average. **185,000** fans learned "sold out" from the queue page, a cheap static response.
- **Fairness (C):** a pure FIFO queue gave **all 15,000 orders** to the 8.3% of fans who arrived in the first 5 seconds: the fastest clickers and **bots**. A **lottery** among everyone who joined in the first minute gave that group only 1,256, close to their share. Many ticketing sites, as I know it, open a waiting room before the sale and randomise positions of everyone already in it; later arrivals go to the back.
- **How it works:** the queue service gives each user a position; a ticker admits N per second (tuned to checkout capacity); admitted users get a **signed, short-lived admission token** (user id, event, expiry) that the hold API checks. The queue state is small (a sorted set or a counter of "now serving" plus each user's number), and the queue page can be served from a CDN with a status poll every few seconds.
- **Stop admitting when sold out:** watch the remaining inventory and close the queue, so fans aren't admitted to an empty event.

## 11. Deep dive: the seat map read path
> **In one line:** serve availability from a cache that is a few seconds old; the hold call is the truth.
>
> **Picture:** a board at the entrance showing taken chairs, updated every few seconds; the chair itself has the final say.

- The static part (layout, sections, prices) is cached on a CDN for hours.
- The dynamic part (which seats are free) is a **bitmap** per event (60,000 seats = 7.5 KB) in Redis or memory, updated from the seat database's changes (CDC or the booking service publishing events), and served with a short TTL (1–2 s).
- During a hot on-sale, show sections as "few left" instead of exact seats, or let users choose "best available" in a price range so the server picks seats (fewer conflicts than everyone clicking the same front-row seat).
- A user who clicks a seat that's just been taken gets `409` with the taken ids; the map updates locally.

## 12. Deep dive: payments and idempotency
> **In one line:** the hold protects the seat while paying; idempotency keys make retries safe; a timeout means "unknown", not "failed".
>
> **Picture:** the cashier writes down your receipt number before charging, so pressing "pay" twice charges once.

- **Flow:** purchase(holdId, key) → check the hold is active → create an order PENDING with the key (unique) → call the payment provider with the same idempotency key → on success, in one transaction: seats SOLD where `hold_id = ?` and the hold is still valid, order PAID, tickets inserted → send tickets.
- **The hold expired during payment:** either extend the hold when payment starts (status PAYING, no expiry while a payment is in progress, with a cap), or refund automatically. Never sell a seat that was re-held by someone else.
- **Timeouts:** an unknown result is resolved by asking the provider (by the key) or by its webhook, as in [Day 17](day-17-payment-system.md). Retries reuse the same key.
- **Reconciliation:** a daily job compares orders with the provider's settlement report.

## 13. Deep dive: general admission and other inventory
> **In one line:** without seat numbers, inventory is a counter; split a very hot counter into shards.
>
> **Picture:** a festival field with 100,000 wristbands in boxes at several desks.

- GA: `UPDATE ga_inventory SET remaining = remaining - :n WHERE event_id = ? AND remaining >= :n` (the conditional write again), or a Redis `DECRBY` with a check (Lua) as I know it.
- One row for 100,000 tickets is a hot spot. **Shard the counter**: split the stock into, e.g., 16 rows; each request picks one at random and moves on to another if it's empty. When every shard is empty it's sold out; no shard goes below 0, so nothing is oversold.
- **Mixed**: reserved seats plus GA areas; tiers (early bird) as separate counters.

## 14. Failures
> **In one line:** correctness lives in the seat database's conditional writes and constraints; everything else can fail and be rebuilt.
>
> **Picture:** the ledger is the truth; the notice board and the queue can be redrawn.

| Failure | What happens |
|---|---|
| Seat DB primary fails | failover to a synchronous replica (no lost holds); holds/purchases fail for seconds; clients retry with the same keys |
| Cache / seat-map service down | serve the static map and "availability loading"; holds still work and are correct |
| Waiting room service down | fail **closed** for hot events (show "please wait") rather than letting everyone into checkout |
| Hold-expiry worker stops | correctness is kept because expired holds count as free on read and write; the cache is stale until it recovers |
| Payment provider slow | holds are extended while paying (capped); a circuit breaker and a "we'll email you" path |
| Duplicate purchase requests | the idempotency key returns the first result |
| A bug issues a second ticket for a seat | the unique constraint on (event, seat) rejects it |
| Region outage | each event's inventory has one home region (one writer); other regions serve reads; fail over the shard if the region is lost |

## 15. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the box-office machine.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `AtomicInteger.compareAndSet(expect, update)` | one CPU compare-and-swap: writes only if the value is still `expect`; returns whether it did | `UPDATE ... WHERE status = 'FREE'` and checking the row count | O(1) |
| `AtomicIntegerArray` | an `int[]` whose elements are read and CAS'd atomically | an array of `AtomicInteger` | O(1) per element |
| `CyclicBarrier(n).await()` | blocks until n threads arrive, then releases them all together | a counter and `wait/notifyAll` | O(n) per round |
| `synchronized (locks[x])` | the thread takes the monitor of that object; others wait | `ReentrantLock` per seat | O(1), but waiting threads queue |
| `LockSupport.parkNanos(20_000)` | parks the thread for about 20 µs (a simulated database round trip; the real time is longer on a busy machine) | `Thread.sleep(0, 20_000)` | - |
| `ExecutorService.submit` + `Future.get()` | runs the task on a pool thread; `get` rethrows any exception | `new Thread(...).start()` + `join()` | - |
| `PriorityQueue` of `{time, ...}` | a binary heap: the next expiry or payment is on top | a sorted list | O(log n) add/poll |
| `Arrays.sort(int[])` | dual-pivot quicksort on the arrival times | - | O(n log n) |
| Fisher–Yates shuffle with `Random.nextInt(i + 1)` | swaps each position with a random earlier one: every order is equally likely | `Collections.shuffle` | O(n) |

## 16. Common mistakes
> **In one line:** the ways ticket systems oversell, undersell or fall over.
>
> **Picture:** the box office's complaints book.

1. **Check-then-write** without a conditional update or lock: double bookings.
2. **Holding several seats one at a time** without a transaction: half-held orders and deadlocks.
3. **Holds without expiry**, or relying only on a cleaner job for correctness.
4. **A hold timer shorter than real checkout times**: failed payments and churn.
5. **No waiting room**: the checkout and database collapse exactly when it matters.
6. **Reading availability from the primary database** for every seat-map view.
7. **Plain FIFO admission** that rewards bots, or a queue that keeps admitting after sell-out.
8. **Payment timeouts treated as failures**: the user is charged and the seats are released.
9. **No unique constraint** on (event, seat) for tickets.
10. **Spreading one event's seats over many shards**, so a multi-seat hold becomes a distributed transaction.

## 17. Every-corner checklist
> **In one line:** questions to ask before the on-sale.
>
> **Picture:** the box office's opening checklist.

- How is a seat held atomically? Several seats? What is the source of truth?
- How long is a hold, how is it extended, and what counts as expired on read?
- What protects checkout at the on-sale (waiting room rate, tokens, sold-out shutdown)?
- How are bots slowed (accounts, captchas, purchase limits, lottery) and how fair is admission?
- Where do seat-map reads come from, and how stale can they be?
- Payment idempotency, timeouts, and expiry during payment?
- Unique constraints as the last line of defence? Reconciliation with the payment provider?
- Failover of the event's shard; what happens if the queue, cache or expiry worker fails?

## 18. Interview questions with answers
> **In one line:** short answers that show you've thought about contention.
>
> **Picture:** the whiteboard round.

1. **How do you prevent double booking?** A conditional update (`WHERE status='FREE'` and checking the count) or a row lock in a transaction on the event's shard, plus a unique constraint on tickets.
2. **Why not just use a distributed lock?** A database conditional write is simpler and correct with failover; a lock service adds a second system whose lease can expire mid-write (fencing problems, [Backend Day 27](../backend/day-27-redis-in-depth.md)).
3. **How do holds expire?** An expiry time on the row, treated as free on read/write; a worker or key expiry releases them and updates caches.
4. **How long should a hold be?** From the measured checkout time (p95 plus a margin); show a countdown.
5. **How do you survive 2 million users at 10:00?** CDN for pages, cached availability, and a waiting room that admits users at checkout capacity with signed tokens.
6. **Is the seat map strongly consistent?** No; it's a cache a few seconds old. The hold call is strongly consistent.
7. **How do you shard?** By event id: one event's seats stay together so a hold is a local transaction; a hot event gets its own shard.
8. **How do you handle payment failures and timeouts?** Idempotency keys, hold extended while paying, query the provider for unknown results, refund if the hold was lost.
9. **How do you make it fair and stop bots?** Pre-queue with randomised positions, per-account limits, verified accounts and captchas, rate limits by device and IP, admission tokens bound to the user.
10. **General admission?** A counter with a conditional decrement; shard it if it's hot.
11. **What if the waiting room fails?** Fail closed for hot events; the checkout must not be exposed to everyone at once.
12. **What about "best available"?** The server picks adjacent free seats by a score (section, row, centre), which reduces conflicts compared with users all clicking the same seats.

## 19. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Two fans arrived with tickets for the same seat.** Check-then-write in the hold code; switch to a conditional update and add a unique constraint on tickets.
2. **"Sold out" in 2 minutes, but 20% of seats were still free an hour later.** Holds without expiry or a stuck cleaner; expire on read and fix the worker.
3. **Many "your hold expired" errors at the payment step.** The hold is shorter than checkout takes; lengthen it, or extend while paying.
4. **The database fell over at 10:00:01.** No admission control; add a waiting room at checkout capacity.
5. **Bots bought most of the tickets.** FIFO admission and no limits; pre-queue lottery, account verification, per-account limits.
6. **Users charged but no tickets.** The payment succeeded after a client timeout and the seats were released; resolve unknowns by key and extend holds while paying.
7. **Seat-map requests are 90% of database load.** Serve availability from a cached bitmap updated by change events.
8. **A deadlock storm when holding groups of seats.** Lock seats in a consistent order (by seat id) within one transaction.

## 20. Practice tasks
> **In one line:** the 12-problem set is [day-27-practice-problems.md](day-27-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A (estimates), Part B (designs with model answers) and Part C (Java: seat holds with expiry, conditional writes with versions, waiting-room admission, best available adjacent seats, idempotent purchases, a sharded general-admission counter).

## 21. Quick revision
> **In one line:** the ticket system on one card.
>
> **Picture:** the sticky note on the box-office window.

- Correctness lives on the event's shard: conditional writes (`WHERE status='FREE'`, check the count), multi-seat holds in one transaction, a unique constraint on tickets.
- Holds have an expiry that counts on read; set the timer from real checkout times.
- A waiting room admits users at checkout capacity with signed tokens; tell the rest "sold out" cheaply; randomise for fairness.
- Seat maps come from caches; the hold is the truth.
- Payments: idempotency keys, extend holds while paying, resolve unknowns, reconcile.
