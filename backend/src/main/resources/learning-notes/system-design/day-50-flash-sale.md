# System Design Day 50: A Flash Sale (50,000 items, 1 million people at 10:00: sizing the spike, 16 threads racing for stock with check-then-decrement, a lock, compare-and-set and sharded counters, a retry storm against a FIFO waiting room, and cart holds of 0 to 15 minutes with and without a waitlist)

**Goal:**
- Design the system behind a limited drop: sneakers, concert tickets, a phone launch, a Big Billion Day deal. Sell exactly the stock, keep the site up under a 100× spike, be fair to people who came first, and tell everyone else quickly.
- Know the four choices that matter: **where the spike is absorbed** (CDN, waiting room, rate limits), **how stock is decremented without overselling** (atomic conditional updates, sharded counters), **how long a cart holds an item** (holds with TTLs, a waitlist), and **how orders and payments stay consistent** (reservation, then payment, then order, with timeouts).
- Ready for: "Design a flash sale", "Design Ticketmaster's on-sale", "How do you prevent overselling?", "How do you handle 1 million users in one minute?", "Hold the item in the cart or not?", "How do you make it fair?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic, capacities and shopper behaviour are assumptions; `WaitingRoom` and `HoldExpiry` are simulations (a model of time, not a real web server or database). No database, queue or CDN was run; what I say about them is "as I know it".
- `FlashEstimates`, `WaitingRoom` and `HoldExpiry` print the same output every run (seeded); each gave the same md5 on 3 runs.
- `OversellRace` uses real threads; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Three things a run showed me:**
  - **Check-then-decrement doesn't oversell by a little; it oversells by millions.** 16 threads "sold" 6,288,991–22,590,163 of 2,000,000 items: two threads read the same count, both decrement, and one decrement is lost, so the count stays above 0 long after the stock is gone. A lock, a compare-and-set loop and sharded counters all sold exactly 2,000,000.
  - **Without a waiting room, retries multiply the load and luck beats arrival order.** With a checkout that takes 2,000 requests/s, 1,000,000 people sent 8,097,381 requests in a minute (peak 354,267/s), and 93.7% of the buyers were not among the first 50,000 to arrive. A FIFO waiting room sent exactly 50,000 requests at 2,000/s, and the first 50,000 arrivals got the 50,000 items.
  - **A long hold without a waitlist leaves stock unsold.** With 1,000 items and 3,000 shoppers of whom 40% walk away, a 15-minute cart hold sold only 577: the 2,000 people turned away never came back when held items were released. With no hold, all 1,000 sold, but 776 people reached the payment page and then failed. A 15-minute hold plus a waitlist sold all 1,000 with 0 payment failures.
- Builds on system design [Day 27](day-27-ticket-booking.md) (seat holds), [Day 7](day-07-rate-limiting.md) (rate limiting), [Day 33](day-33-content-delivery-network.md) (CDN), [Day 49](day-49-distributed-cache.md) (caching), [Day 47](day-47-like-and-view-counters.md) (hot counters), [Day 17](day-17-payment-system.md) (payments); low-level design [Day 50](../low-level-design/day-50-lease-lock-with-fencing-tokens.md) (leases, the same idea as holds).

---

## 1. The problem
> **In one line:** a fixed number of items, many times more buyers than items, and almost all of them arriving in the same minute.
>
> **Picture:** a shop that opens its doors at 10:00 for a limited release with a crowd of 1,000 outside for every 50 pairs of shoes. Without a queue, people push through the door, grab, argue at the till, and the till breaks.

- **Before 10:00:** the product page, the countdown, and people refreshing.
- **At 10:00:** a buy button for everyone at once.
- **After:** checkout, payment, an order and a confirmation for 50,000 people; a fast, honest "sold out" for 950,000.

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the signs on the shop's door.

| Term | Meaning |
|---|---|
| Flash sale / drop | limited stock released at a fixed time |
| Overselling | confirming more orders than there is stock |
| Atomic conditional decrement | "take one if any are left" as one indivisible step (`UPDATE … SET n = n − 1 WHERE n > 0`, CAS, a Redis script) |
| Hot row / hot key | one database row or cache key that every request writes |
| Sharded counter | stock split over several rows or keys so writes spread out |
| Waiting room (virtual queue) | a page that holds people in order and lets them into checkout at a fixed rate |
| Admission rate | how many people per second the waiting room lets through |
| Hold (reservation) | stock set aside for one cart for a limited time (TTL) |
| Waitlist | people turned away who get a released hold next |
| Retry storm | failed users retrying at once, multiplying the load |
| Idempotency key | a key per purchase attempt so a retried payment isn't charged twice |

## 3. Step 1: requirements
> **In one line:** never oversell, stay up, be fair, answer quickly.
>
> **Picture:** the shop's four promises on the door.

**Functional:**
- Show the product and a countdown; open purchases at a set time.
- Reserve an item, pay, and confirm the order; at most N per customer.
- Tell people their place in the queue, and "sold out" as soon as it's true.

**Non-functional (assumed):**
- **Correctness:** orders ≤ stock, always. This is the one that can't bend.
- **Availability:** the rest of the site keeps working during the spike.
- **Fairness:** roughly first come, first served; bots limited.
- **Latency:** the queue page and "sold out" in well under a second; checkout in a few seconds.

**Out of scope:** recommendations, search, and everything not on the sale's path.

## 4. Step 2: estimates
> **In one line:** the spike is a hundred times the checkout's capacity, so most of it must never reach the checkout.
>
> **Picture:** counting the crowd before opening the door.

```java
public class FlashEstimates {                                                   // a flash sale: 50,000 items, 1 million people at 10:00 (all inputs are assumptions)
    public static void main(String[] a) {
        double users = 1_000_000, stock = 50_000, firstSec = 0.30, refreshPerSec = 1;   // 30% press "buy" in the first second; impatient users refresh once a second
        double peak = users * firstSec;
        System.out.printf("peak: %,.0f buy clicks in the first second (%.0f%% of %,.0f users)%n", peak, firstSec * 100, users);
        System.out.printf("next 10 s: the other %,.0f arrive (%,.0f/s), and if half of all users refresh once a second that adds %,.0f/s: about %,.0f requests/s%n", users - peak, (users - peak) / 10, users * 0.5 * refreshPerSec, (users - peak) / 10 + users * 0.5 * refreshPerSec);
        double dbWrites = 3_000;                                                // one primary row update ~ 0.3 ms under contention -> ~3,000 updates/s on one hot row
        System.out.printf("one stock row: about %,.0f decrements/s -> %.0f s to sell %,.0f items, while %,.0f/s are knocking%n", dbWrites, stock / dbWrites, stock, peak);
        double shards = 20;
        System.out.printf("stock split over %.0f rows (%,.0f each): about %,.0f decrements/s -> %.1f s%n", shards, stock / shards, dbWrites * shards, stock / (dbWrites * shards));
        double admit = 2_000, payMinutes = 5;                                   // checkout pages per second the payment provider can take; time a buyer spends paying
        System.out.printf("waiting room admitting %,.0f/s: the %,.0f items are offered in %.0f s; if paying takes %.0f min, up to %,.0f people are paying at the same time%n", admit, stock, stock / admit, payMinutes, Math.min(stock, admit * payMinutes * 60));
        double pageKb = 50;
        System.out.printf("static sale page from a CDN: %,.0f req/s x %.0f KB = %.1f GB/s at the edge, 0 at the origin if cached%n", peak, pageKb, peak * pageKb * 1e3 / 1e9);
        System.out.printf("%,.0f of %,.0f people (%.0f%%) will be told 'sold out': tell them fast and cheaply%n", users - stock, users, 100 * (users - stock) / users);
    }
}
```

Real output (JDK 21):

```text
peak: 300,000 buy clicks in the first second (30% of 1,000,000 users)
next 10 s: the other 700,000 arrive (70,000/s), and if half of all users refresh once a second that adds 500,000/s: about 570,000 requests/s
one stock row: about 3,000 decrements/s -> 17 s to sell 50,000 items, while 300,000/s are knocking
stock split over 20 rows (2,500 each): about 60,000 decrements/s -> 0.8 s
waiting room admitting 2,000/s: the 50,000 items are offered in 25 s; if paying takes 5 min, up to 50,000 people are paying at the same time
static sale page from a CDN: 300,000 req/s x 50 KB = 15.0 GB/s at the edge, 0 at the origin if cached
950,000 of 1,000,000 people (95%) will be told 'sold out': tell them fast and cheaply
```

- **The first second is the problem:** 300,000 clicks, then about 570,000 requests/s if people refresh, against a checkout that might do a few thousand.
- **One hot row is too slow:** at an assumed 3,000 decrements/s, one stock row needs 17 s to sell 50,000; 20 rows of 2,500 do it in under a second. Whether that matters depends on the next point.
- **The checkout and payment set the real pace:** a waiting room at 2,000/s offers all 50,000 items in 25 s. The stock counter only has to keep up with that, not with the crowd.
- **The CDN carries the crowd:** 15 GB/s of a static sale page at the edge and nothing at the origin, if the page is cacheable and personal parts load separately.
- **95% will be disappointed:** "sold out" must be the cheapest response in the system.

## 5. Step 3: the API
> **In one line:** join the queue, poll your turn, reserve, pay.
>
> **Picture:** the ticket machine, the screen with your number, and the till.

```text
POST /sales/{saleId}/queue                 -> { ticket, position }       (signed, one per user)
GET  /sales/{saleId}/queue/{ticket}        -> { position | admitted(token, until) | soldOut }
POST /sales/{saleId}/reservations          (admission token) -> { reservationId, expiresAt } | soldOut
POST /reservations/{id}/payment            (Idempotency-Key) -> { orderId } | expired
DELETE /reservations/{id}                  -> release early
```

- The admission token is short-lived and signed by the waiting room; the checkout accepts only those, so nobody can skip the queue by calling the API directly.
- `soldOut` is a flag every layer can return without touching the stock row.

## 6. Step 4: the data model
> **In one line:** stock counters, reservations with deadlines, orders, and a queue.
>
> **Picture:** the shelf count, the holds behind the counter, the receipts, and the line outside.

| Table / key | Holds | Note |
|---|---|---|
| `stock(sale_id, shard, left)` | items left per shard | `UPDATE … SET left = left − 1 WHERE sale_id = ? AND shard = ? AND left > 0`; one row updated = success |
| `reservations(id, sale_id, user_id, status, expires_at)` | holds | unique (sale_id, user_id) for "one per customer" |
| `orders(id, reservation_id unique, payment_id, status)` | confirmed purchases | unique reservation_id: one order per hold |
| queue (Redis sorted set or a log, as I know them) | ticket → arrival order | position = rank |
| `sold_out` flag (cache, CDN header) | true/false | set once, read everywhere |

## 7. Step 5: the high-level design
> **In one line:** a CDN for the page, a waiting room in front of checkout, atomic stock decrements behind it, and holds that expire.
>
> **Picture:** the crowd outside, a numbered queue, a doorman letting a few in at a time, and a till that can't sell what isn't on the shelf.

```text
 users --> CDN (static sale page, countdown, "sold out" when set)
             |
             v
       waiting room (queue tickets, positions, admission tokens at N/s)
             | admitted
             v
       checkout API --reserve--> stock shards (atomic decrement) --> reservations (TTL)
             |                                           ^
             |--pay (idempotency key)--> payment provider |  expired holds -> waitlist or stock
             v
       orders --> confirmation (queue/async email)
```

1. Before 10:00 the page and countdown come from the CDN; the buy button opens on the client at 10:00 and joins the queue.
2. The waiting room gives each user one signed ticket in arrival order and admits N per second with a short-lived token.
3. An admitted user reserves: one atomic decrement on a stock shard; on success a reservation with `expires_at` is written.
4. The user pays with an idempotency key; on success the order is written and the hold becomes final.
5. Holds that expire go to the waitlist (or back to stock). When stock and holds are both gone, `sold_out` is set and everyone still queued is told.

### A dry run with 3 items and 5 people

| Time | Event | Stock | Holds | Note |
|---|---|---|---|---|
| 10:00:00.1 | U1–U5 join the queue | 3 | – | positions 1–5 |
| 10:00:01 | U1, U2 admitted, reserve | 1 | U1, U2 (until 10:05) | 2 per second |
| 10:00:02 | U3, U4 admitted; U3 reserves, U4 finds 0 | 0 | U1, U2, U3 | U4 joins the waitlist; U5 is told "waitlist" |
| 10:02 | U1, U3 pay | 0 | U2 | orders 1, 2 |
| 10:05 | U2's hold expires | 0 | U4 (until 10:10) | offered to U4 first |
| 10:06 | U4 pays | 0 | – | order 3; sold out, U5 told |

## 8. Deep dive: never oversell (timed)
> **In one line:** "is there stock?" and "take one" must be one atomic step, in the database or in memory.
>
> **Picture:** two clerks both see one pair left on the shelf screen, both sell it.

`OversellRace` lets 16 threads buy from 2,000,000 items until they're gone, with four kinds of counter. Ranges over 7 runs:

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class OversellRace {                                                     // 16 buyer threads race for 2,000,000 items: who oversells, and how fast?
    static final int STOCK = 2_000_000, THREADS = 16;
    interface Stock { boolean buy(int thread); }
    static class CheckThenAct implements Stock { volatile int left = STOCK; public boolean buy(int t) { if (left > 0) { left--; return true; } return false; } }
    static class Synced implements Stock { int left = STOCK; public synchronized boolean buy(int t) { if (left > 0) { left--; return true; } return false; } }
    static class Cas implements Stock { final AtomicInteger left = new AtomicInteger(STOCK);
        public boolean buy(int t) { while (true) { int v = left.get(); if (v <= 0) return false; if (left.compareAndSet(v, v - 1)) return true; } } }
    static class Sharded implements Stock {                                     // stock split into 16 counters; a thread starts at its own and moves on when empty
        final AtomicInteger[] s = new AtomicInteger[16];
        Sharded() { for (int i = 0; i < 16; i++) s[i] = new AtomicInteger(STOCK / 16); }
        public boolean buy(int t) {
            for (int k = 0; k < 16; k++) { AtomicInteger c = s[(t + k) % 16];
                while (true) { int v = c.get(); if (v <= 0) break; if (c.compareAndSet(v, v - 1)) return true; } }
            return false;
        }
    }
    static String race(Stock st) throws Exception {
        AtomicLong sold = new AtomicLong(); ExecutorService ex = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) { int id = t; fs.add(ex.submit(() -> { go.await(); long mine = 0; while (st.buy(id)) mine++; sold.addAndGet(mine); return null; })); }
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> f : fs) f.get(); long ms = (System.nanoTime() - t0) / 1_000_000; ex.shutdown();
        return String.format("%,10d sold (%,8d oversold) in %,5d ms", sold.get(), sold.get() - STOCK, ms);
    }
    public static void main(String[] a) throws Exception {
        String[] names = {"check-then-decrement (volatile)", "synchronized", "compare-and-set loop", "16 sharded CAS counters"};
        for (int round = 0; round < 2; round++) for (int m = 0; m < 4; m++) {   // round 0 warms up
            Stock st = switch (m) { case 0 -> new CheckThenAct(); case 1 -> new Synced(); case 2 -> new Cas(); default -> new Sharded(); };
            String r = race(st); if (round == 1) System.out.printf("%-32s: %s%n", names[m], r);
        }
    }
}
```

Real output (JDK 21):

```text
check-then-decrement (volatile) :  6,830,690 sold (4,830,690 oversold) in   220 ms
synchronized                    :  2,000,000 sold (       0 oversold) in   710 ms
compare-and-set loop            :  2,000,000 sold (       0 oversold) in   128 ms
16 sharded CAS counters         :  2,000,000 sold (       0 oversold) in    55 ms
```

| 2,000,000 items, 16 threads | Sold | Time to sell out |
|---|---|---|
| check-then-decrement (`volatile int`) | 6,288,991–22,590,163 | 170–524 ms |
| `synchronized` | 2,000,000 | 523–832 ms |
| compare-and-set loop (`AtomicInteger`) | 2,000,000 | 68–142 ms |
| 16 sharded CAS counters | 2,000,000 | 18–55 ms |

- **`volatile` doesn't make `left--` atomic:** it's a read, a subtract and a write. Lost decrements keep the counter above zero, so each item "sells" several times.
- **In a database the same mistake is `SELECT left` then `UPDATE … SET left = ?`.** The fix is the conditional update `WHERE left > 0` and checking that one row changed, or `SELECT … FOR UPDATE` in a transaction (slower, it holds the lock).
- **Contention sets the speed:** one lock was the slowest in all 7 runs, one CAS counter in between, and 16 sharded counters the fastest. The same holds for a hot database row, which is why stock is often split into shards (with a sweep that moves leftovers when some shards run out).
- **Don't over-engineer it:** behind a waiting room at 2,000/s, even one row at an assumed 3,000 updates/s keeps up (section 4). Sharding matters when the decrement is on the crowd's path.

## 9. Deep dive: the waiting room
> **In one line:** let people in at the rate checkout can serve, in the order they came, and tell the rest early.
>
> **Picture:** a numbered queue outside the shop and a doorman with a clicker.

`WaitingRoom` sends 1,000,000 people (30% in the first second, the rest over 10 s) at a checkout that serves 20 requests per 10 ms (2,000/s), with 50,000 items. Without a waiting room, a request over capacity gets an error and the person retries after 1–5 s, up to 10 times.

```java
import java.util.*;

public class WaitingRoom {                                                      // 1,000,000 people, 50,000 items, a checkout that takes 2,000 requests/s (10 ms ticks)
    static final int USERS = 1_000_000, STOCK = 50_000, PER_TICK = 20, TICKS = 6_000;   // 60 s
    static int[] arrivals(Random r) {                                           // 30% in the first second, the rest spread over the next 10 s
        int[] at = new int[USERS];
        for (int u = 0; u < USERS; u++) at[u] = u < USERS * 3 / 10 ? r.nextInt(100) : 100 + r.nextInt(1_000);
        return at;
    }
    public static void main(String[] a) {
        Random r = new Random(50); int[] at = arrivals(r);
        Integer[] byTime = new Integer[USERS]; for (int i = 0; i < USERS; i++) byTime[i] = i;
        Arrays.sort(byTime, Comparator.comparingInt((Integer i) -> at[i]).thenComparingInt(i -> i));
        int[] rank = new int[USERS]; for (int k = 0; k < USERS; k++) rank[byTime[k]] = k;   // arrival position, 0 = first

        // A) no waiting room: everyone hits checkout; over capacity -> error; the user retries after 1-5 s, up to 10 tries
        List<List<Integer>> tick = new ArrayList<>(); for (int t = 0; t < TICKS + 600; t++) tick.add(new ArrayList<>());
        for (int u = 0; u < USERS; u++) tick.get(at[u]).add(u);
        int[] tries = new int[USERS]; int left = STOCK, soldAt = -1, peakReq = 0, unfair = 0; long requests = 0; Random rr = new Random(7);
        int[] perSec = new int[70];
        for (int t = 0; t < TICKS; t++) {
            List<Integer> q = tick.get(t); Collections.shuffle(q, rr); requests += q.size(); perSec[t / 100] += q.size();
            for (int i = 0; i < q.size(); i++) {
                int u = q.get(i);
                if (left == 0) continue;                                        // sold out: the page says so, no retry
                if (i < PER_TICK) { left--; if (rank[u] >= STOCK) unfair++; if (left == 0) soldAt = t; }
                else if (++tries[u] < 10) tick.get(t + 100 + rr.nextInt(401)).add(u);   // error page; try again in 1-5 s
            }
        }
        for (int v : perSec) peakReq = Math.max(peakReq, v);
        long gaveUp = Arrays.stream(tries).filter(x -> x >= 10).count();
        System.out.printf("A) no waiting room : %,d checkout requests in 60 s, peak %,d/s against a limit of 2,000/s; sold out at %.1f s; %,d people gave up after 10 errors; %,d of the %,d buyers (%.1f%%) were not among the first %,d to arrive%n",
            requests, peakReq, soldAt / 100.0, gaveUp, unfair, STOCK - left, 100.0 * unfair / (STOCK - left), STOCK);

        // B) waiting room: a FIFO queue by arrival; 20 admitted per tick; once the stock is gone, everyone still waiting is told at once
        int admitted = 0, t = 0, sold = 0, unfairB = 0; long reqB = 0; int[] secB = new int[70];
        while (sold < STOCK) {
            int canAdmit = PER_TICK;
            while (canAdmit > 0 && admitted < USERS && at[byTime[admitted]] <= t && sold < STOCK) { int u = byTime[admitted++]; reqB++; secB[t / 100]++; sold++; if (rank[u] >= STOCK) unfairB++; canAdmit--; }
            t++;
        }
        int peakB = Arrays.stream(secB).max().getAsInt();
        System.out.printf("B) waiting room    : %,d checkout requests, peak %,d/s; sold out at %.1f s; the %,d still queued were told 'sold out' at %.1f s; %,d of the buyers were not among the first %,d%n",
            reqB, peakB, t / 100.0, USERS - admitted, t / 100.0, unfairB, STOCK);
    }
}
```

Real output (JDK 21):

```text
A) no waiting room : 8,097,381 checkout requests in 60 s, peak 354,267/s against a limit of 2,000/s; sold out at 25.0 s; 90,235 people gave up after 10 errors; 46,863 of the 50,000 buyers (93.7%) were not among the first 50,000 to arrive
B) waiting room    : 50,000 checkout requests, peak 2,000/s; sold out at 25.0 s; the 950,000 still queued were told 'sold out' at 25.0 s; 0 of the buyers were not among the first 50,000
```

- **Load:** 8,097,381 requests against 50,000, a peak of 354,267/s against a limit of 2,000/s. In the model the checkout still sells its 2,000 a second; a real overloaded checkout would slow down or fall over, so this is the optimistic case for "no waiting room".
- **Fairness:** without a queue, who buys is decided by whose retry lands in a free slot: 93.7% of buyers were not in the first 50,000. With a FIFO queue, 0.
- **Sold out at the same moment (25.0 s), told very differently:** in the waiting room the 950,000 still queued were told at 25.0 s; without it, 90,235 people gave up after 10 errors and the rest learned only when they retried.
- **Making the queue hard to cheat:** one signed ticket per logged-in user, admission tokens that expire in minutes, a bot check at join time, and a per-account and per-card limit. Joining before 10:00 gets a random position among the early joiners (as I know some ticket sites do), so refreshing at 09:59:59.9 doesn't win.

## 10. Deep dive: holds, timeouts and the waitlist
> **In one line:** hold stock long enough to pay, give expired holds to the next person waiting, and never charge for an item you can't deliver.
>
> **Picture:** the shop keeps your pair behind the counter for a few minutes while you find your card; if you don't come back, the next person in line gets it, not the shelf.

`HoldExpiry`: 3,000 shoppers arrive over 10 minutes for 1,000 items. 60% go on to pay, taking 1–10 minutes; 40% walk away. People turned away don't come back.

```java
import java.util.*;

public class HoldExpiry {                                                       // 1,000 items; shoppers add to cart, some pay, some walk away: hold the item or not, and for how long?
    public static void main(String[] a) {
        int stock = 1_000, shoppers = 3_000;                                    // all arrive in the first 10 minutes
        System.out.println("3,000 shoppers for 1,000 items in 10 minutes; 60% go on to pay, taking 1-10 minutes; the rest walk away");
        for (int mode : new int[]{0, 3, 5, 15, -15}) {                           // hold minutes; 0 = no hold (stock taken at payment); -15 = 15 min plus a waitlist
            int ttl = Math.abs(mode); boolean waitlist = mode < 0; ArrayDeque<Integer> wl = new ArrayDeque<>(); int fromWaitlist = 0;
            Random r = new Random(50); int left = stock, sold = 0, turnedAway = 0, failedAtPay = 0, tooSlow = 0, turnedAwayButReturned = 0;
            PriorityQueue<double[]> ev = new PriorityQueue<>(Comparator.comparingDouble((double[] e) -> e[0]).thenComparingDouble(e -> e[2]));   // {time, kind, id}: 0 arrive, 1 pay, 2 hold expires
            for (int i = 0; i < shoppers; i++) ev.add(new double[]{r.nextDouble() * 10, 0, i});
            boolean[] holding = new boolean[shoppers], willPay = new boolean[shoppers]; double[] payAt = new double[shoppers];
            for (int i = 0; i < shoppers; i++) { willPay[i] = r.nextDouble() < 0.6; payAt[i] = 1 + r.nextDouble() * 9; }
            double lastTurnAway = -1; int returnedAfterTurnAway = 0;
            while (!ev.isEmpty()) {
                double[] e = ev.poll(); int id = (int) e[2];
                switch ((int) e[1]) {
                    case 0 -> {
                        if (ttl == 0) { if (willPay[id]) ev.add(new double[]{e[0] + payAt[id], 1, id}); }
                        else if (left > 0) { left--; holding[id] = true; ev.add(new double[]{e[0] + ttl, 2, id}); if (willPay[id]) ev.add(new double[]{e[0] + payAt[id], 1, id}); }
                        else { turnedAway++; lastTurnAway = e[0]; if (waitlist) wl.add(id); }
                    }
                    case 1 -> {
                        if (ttl == 0) { if (left > 0) { left--; sold++; } else failedAtPay++; }
                        else if (holding[id]) { holding[id] = false; sold++; }
                        else if (left > 0) { left--; sold++; }                   // hold expired, but stock is still there
                        else tooSlow++;
                    }
                    default -> { if (holding[id]) { holding[id] = false;
                        if (lastTurnAway >= 0) returnedAfterTurnAway++;
                        if (waitlist && !wl.isEmpty()) { int w = wl.poll(); holding[w] = true; fromWaitlist++; ev.add(new double[]{e[0] + ttl, 2, w}); if (willPay[w]) ev.add(new double[]{e[0] + payAt[w], 1, w}); }   // offered to the next on the list
                        else left++; } }
                }
            }
            System.out.printf("%-18s: sold %,5d, left unsold %,4d, told 'sold out' on arrival %,5d, failed at payment %,4d (%d of them after their hold expired); %,4d held items came back after someone had been turned away%n",
                mode == 0 ? "no hold" : waitlist ? "hold 15 + waitlist" : "hold " + ttl + " min", sold, left, turnedAway, failedAtPay + tooSlow, tooSlow, returnedAfterTurnAway);
            if (waitlist) System.out.printf("%-18s  (%,d items went to people on the waitlist)%n", "", fromWaitlist);
        }
    }
}
```

Real output (JDK 21):

```text
3,000 shoppers for 1,000 items in 10 minutes; 60% go on to pay, taking 1-10 minutes; the rest walk away
no hold           : sold 1,000, left unsold    0, told 'sold out' on arrival     0, failed at payment  776 (0 of them after their hold expired);    0 held items came back after someone had been turned away
hold 3 min        : sold 1,000, left unsold    0, told 'sold out' on arrival   603, failed at payment  402 (402 of them after their hold expired); 1,507 held items came back after someone had been turned away
hold 5 min        : sold   835, left unsold  165, told 'sold out' on arrival 1,315, failed at payment  153 (153 of them after their hold expired); 1,271 held items came back after someone had been turned away
hold 15 min       : sold   577, left unsold  423, told 'sold out' on arrival 2,000, failed at payment    0 (0 of them after their hold expired);  423 held items came back after someone had been turned away
hold 15 + waitlist: sold 1,000, left unsold    0, told 'sold out' on arrival 2,000, failed at payment    0 (0 of them after their hold expired);  697 held items came back after someone had been turned away
                    (697 items went to people on the waitlist)
```

| Policy | Sold | Unsold | Turned away | Failed at payment |
|---|---|---|---|---|
| no hold (stock taken at payment) | 1,000 | 0 | 0 | 776 |
| hold 3 min | 1,000 | 0 | 603 | 402 (their hold had expired) |
| hold 5 min | 835 | 165 | 1,315 | 153 |
| hold 15 min | 577 | 423 | 2,000 | 0 |
| hold 15 min + waitlist | 1,000 | 0 | 2,000 (waitlisted) | 0 |

- **No hold** sells everything, but 776 people fill in their card details and then hear "sold out": the worst experience, and a pile of payment authorisations to void.
- **Short holds** lose slow payers (402 at 3 minutes); **long holds** keep items away from people who would buy them. Without a waitlist, a 15-minute hold left 423 items unsold.
- **The waitlist fixes the trade-off:** a released hold went straight to the next waiting person (697 did), so all 1,000 sold and nobody failed at payment.
- **Real numbers to choose:** a hold of a few minutes longer than a typical payment (measure it), a visible countdown, one extension at most, and a waitlist with a short claim window.

## 11. Deep dive: payment and order consistency
> **In one line:** reserve, then pay with an idempotency key, then confirm; every step can time out, so every step must be safe to repeat.
>
> **Picture:** the till prints a numbered slip before taking the card, so a second swipe for the same slip is refused.

- **Order of steps:** reservation (stock taken) → payment authorised → order written → hold marked sold. If payment fails or times out, release the hold (to the waitlist).
- **Idempotency key per reservation:** a retried "pay" after a timeout returns the first result instead of charging twice (backend [Day 41](../backend/day-41-java-httpclient-timeouts-retries.md) on safe retries, system design Day 17 on payments).
- **Unknown outcomes:** if the payment provider timed out, ask it for the status before releasing the hold; release only when the payment is known to have failed, or after the hold plus a grace period.
- **Unique constraints as the last line:** `orders.reservation_id` unique, `reservations(sale_id, user_id)` unique, so a bug or a race can't create two orders for one hold or two holds for one person.
- **Reconciliation:** after the sale, compare stock sold, orders and captured payments; refund anything captured without an order.

## 12. Protecting the rest of the site
> **In one line:** keep the sale's traffic on its own path, and cut everything non-essential.
>
> **Picture:** a separate entrance for the launch queue so regular customers can still shop.

- **Separate capacity:** the sale's checkout and stock shards don't share pools or a database primary with the normal store; if they must, give them strict limits.
- **Rate limits per user, IP and card**, at the edge (Day 7).
- **Cache everything that isn't per-user:** the product, the price, the countdown, the sold-out state (Day 49, with short TTLs and a pushed sold-out flag).
- **Turn things off:** recommendations, reviews and "people also bought" on the sale page.
- **Pre-scale and rehearse:** load-test at 2–3× the expected peak; warm caches and connection pools before 10:00.

## 13. Bots and fairness
> **In one line:** a fair queue is worthless if one person holds a thousand tickets.
>
> **Picture:** one numbered ticket per person, checked at the door.

- One queue ticket per verified account; new accounts created this week rank last or need more checks.
- A bot challenge when joining the queue, not at checkout, where it would slow real buyers.
- Purchase limits per account, card, address and device; cancel orders that break them after the sale.
- A randomised start among people who joined before opening time, so millisecond scripts don't win.

## 14. Failures
> **In one line:** every failure must end in "you didn't get it" or "you got it", never "you were charged and didn't get it".
>
> **Picture:** the shop's rules for a power cut during the sale.

- **The checkout falls behind:** lower the admission rate; the queue absorbs the difference.
- **The stock database fails over:** pause admissions; conditional updates on the new primary are still correct if no write was lost (synchronous replication for this table).
- **The cache says stock is left but the database says 0:** the database decides; the cache only decides what page to show.
- **The payment provider is slow:** extend holds for those in payment, stop admitting, and resume.
- **The waiting room itself fails:** fail closed (show "please wait"), never fail open (everyone rushes checkout).
- **Holds not expiring** (a stuck worker): expiry is checked lazily on read too (`expires_at < now`), with a sweeper as the backstop.

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `volatile int` with `left--` | visible to all threads, but the decrement is still read-then-write | the overselling counter |
| `synchronized` method | one thread at a time | the locked counter |
| `AtomicInteger.compareAndSet(v, v − 1)` | writes only if the value is still v | "take one if any left" without a lock |
| `AtomicInteger[]` | several independent counters | sharded stock |
| `CountDownLatch` | threads wait until it reaches 0 | starting all buyers at once |
| `ExecutorService`, `Future.get()` | a thread pool; wait for each task | the 16 buyer threads |
| `PriorityQueue` with a comparator | the earliest event first | the hold-expiry simulation |
| `ArrayDeque` | a FIFO queue | the waitlist |
| `Collections.shuffle(list, rng)` | random order with a seeded generator | who gets the free checkout slots |
| `Arrays.sort` with `Comparator.comparingInt(...).thenComparingInt(...)` | sort by arrival, then id | the queue order |

## 16. Common mistakes
> **In one line:** the slips that oversell, crash or upset everyone.
>
> **Picture:** the warning signs at the shop door.

- **Read stock, then write it:** 6,288,991–22,590,163 "sold" of 2,000,000 in the race.
- **Decrementing stock in the cache only**, with no atomic step in the database of record.
- **No waiting room:** 8.1 million requests for 50,000 items, and a lottery decided by retries.
- **Failing open when the queue breaks:** the whole crowd hits checkout at once.
- **No hold, or holds without a waitlist:** 776 payment failures, or 423 unsold items.
- **Payment retries without an idempotency key:** double charges.
- **Releasing a hold while the payment outcome is unknown:** two people get one item.
- **Sharing the database primary with the normal store:** the sale takes the whole site down.
- **"Sold out" computed by an expensive query:** the cheapest answer must be the fastest.
- **A countdown driven by each user's clock:** use the server's time.

## 17. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Numbers: users, stock, first-second peak, checkout and payment capacity.
- [ ] Edge: CDN for the page and the sold-out state; rate limits; bot checks at queue join.
- [ ] Waiting room: FIFO tickets, admission rate tied to checkout capacity, signed tokens, positions, early sold-out.
- [ ] Stock: atomic conditional decrement; shards if on the hot path; the database is the truth.
- [ ] Holds: TTL from measured payment time, lazy expiry plus a sweeper, a waitlist.
- [ ] Payment: idempotency key, unknown-outcome handling, unique constraints, reconciliation.
- [ ] Limits per account, card and address.
- [ ] Isolation from the main site; load tests; a rehearsal; a kill switch.
- [ ] Monitoring: queue length, admission rate, stock left, holds, payment errors, orders vs stock.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **How do you prevent overselling?** Make "check and take" one atomic step: `UPDATE stock SET left = left − 1 WHERE id = ? AND left > 0` and check one row changed, a CAS, or a Redis script; never read then write. The race "sold" 6,288,991–22,590,163 of 2,000,000 the wrong way.
2. **How do you handle 1 million users in a minute?** CDN for the page, a waiting room that admits at checkout's rate, and a cheap sold-out answer; the checkout sees 2,000/s, not 300,000/s.
3. **Why a waiting room instead of just scaling?** The scarce resource is stock and payment capacity, not servers. Retries multiplied 1 M users into 8.1 M requests, and the queue made it fair.
4. **Hold the item in the cart?** Yes, for a few minutes, with a waitlist: no hold gave 776 payment failures; a long hold without a waitlist left 423 unsold.
5. **Hot row?** Shard the stock over several rows and sum when needed; or put the decrement behind the waiting room so its rate is bounded.
6. **Can Redis hold the stock?** As the fast gate, yes (an atomic `DECR` or a script), but the database of record must still decrement atomically, and the two must be reconciled.
7. **How do you stop bots?** One ticket per verified account, challenges at queue join, purchase limits per account, card and address, randomised order among early joiners.
8. **What if payment times out?** Keep the hold, query the payment status, retry with the same idempotency key; release only when it has failed.
9. **How do you tell people it's sold out?** Set a flag once; the waiting room and the CDN serve it; everyone still queued is told immediately.
10. **How do you keep the rest of the site up?** Separate capacity, rate limits, caching, and switching off non-essential features.
11. **How do you test it?** Load tests at 2–3× peak with realistic retry behaviour, a full rehearsal with internal users, and a kill switch.
12. **What must reconcile after the sale?** Stock sold = orders = captured payments; refund the differences.

## 19. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"We sold 52,000 of 50,000 items."** A read-then-write decrement, or a cache-only decrement. Switch to a conditional update, add a unique constraint check, and contact the 2,000 customers.
2. **"The site went down at 10:00:01."** The crowd reached the origin: missing CDN caching, no waiting room, or a shared database. Put the queue in front and isolate the sale.
3. **"Customers complain that bots bought everything."** Add verification at queue join, per-card and per-address limits, and cancel orders that break them.
4. **"People were charged but got no order."** Payment succeeded after the hold was released, or the order write failed. Keep holds while payment is pending, make order creation idempotent, and reconcile and refund.
5. **"Items appeared back in stock an hour after the sale."** Long holds released with no waitlist; next time offer them to waitlisted users, with a short claim window.
6. **"The queue page is slow."** Serve positions from a cache that updates every few seconds; the exact position matters less than a steady answer.
7. **"Payments are failing at the provider during the sale."** Lower the admission rate, extend holds for people in payment, and talk to the provider about capacity before the next sale.

## 20. Practice tasks
> **In one line:** do these before the practice file.
>
> **Picture:** the warm-up laps.

1. Add `synchronized` only around the check in `OversellRace` (not the decrement) and see why it still oversells.
2. In `WaitingRoom`, make an overloaded checkout serve only 1,000/s when it gets more than 10,000 requests/s, and compare sell-out times.
3. In `HoldExpiry`, give the waitlist a 2-minute claim window (a waitlisted person who doesn't claim in time is skipped).
4. In `FlashEstimates`, add a bot share of 20% of clicks and a per-account limit, and redo the numbers.

**Practice:** [Day 50 practice problems](day-50-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 coding problems checked against independent Python versions.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- The page from the CDN; the crowd in a waiting room; checkout at its own rate.
- Stock: one atomic conditional decrement; shard if it's on the hot path.
- Holds of a few minutes plus a waitlist; lazy expiry plus a sweeper.
- Payment with an idempotency key; release a hold only when payment surely failed.
- Fairness: one ticket per verified account, limits per card and address.
- Sold out: one flag, served everywhere, fast.
