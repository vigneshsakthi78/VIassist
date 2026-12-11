# System Design Day 43: Design a Food Delivery Platform, Like Swiggy or DoorDash (requirements; estimates for 20 million orders a day: 667 orders a second at the dinner peak, 1.9 million couriers online and 468,750 location pings a second; the order as a state machine, where last-write-wins left 2,739 of 10,000 orders with the wrong status and paid couriers 11,369 times for 9,502 deliveries; dispatch policies in a seeded city, where matching all pairs at once with an age bonus averaged 21.9–24.3 minutes at a load where nearest-courier-first took 58.8–76.9; how much padding an ETA promise needs; and a location index that only beat a plain scan when the search circle was small)

**Goal:**
- Design the system behind food delivery: customers browse restaurants near them, order and pay; the restaurant accepts and cooks; the platform picks a courier, who collects the food and brings it; everyone watches the order move on a map.
- Explain the hard parts: the **order state machine** (many apps report events, late and twice), **dispatch** (which courier gets which order, and when), the **ETA promise** (what to tell the customer before anyone has cooked), **courier locations** (a fast-changing map that dispatch reads constantly) and **live tracking**.
- Ready for: "Design Swiggy / Zomato / DoorDash / Uber Eats", "How do you assign couriers to orders?", "How do you compute the delivery time shown at checkout?", "How do you track the courier live?", "How do you keep the order status right when events come out of order?", "What happens at the dinner peak?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, with no libraries, on an 8-core Linux box.
- `DeliveryEstimates`, `OrderStateMachine`, `Dispatch` and `EtaError` are deterministic (fixed seeds or plain formulas) and each printed the same output on 3 runs (the same md5). Their inputs are **made-up but stated assumptions**; the outputs are exact for those assumptions and are useful for directions and ratios, not as facts about any real company.
- `CourierLocations` measures real time on real threads, so its numbers change on every run; the ranges in §11 come from 7 runs (6 before the build plus the one pasted).
- How Swiggy, Zomato, DoorDash and Uber Eats actually work is described **as I know it, not checked here**.
- **Four corrections made while building it:**
  - My first `Dispatch` city spread customers up to 5 km from the restaurant; at 3 orders a minute every policy drowned (orders waited 17 minutes for a courier), so nothing could be compared. Customers within 1.5 km, and three loads from light to heavy, show where policies differ.
  - The same program's "busy" figure counted the quiet tail after the last order, which made a fleet with 200 orders queued look 85% busy. It now counts only the 120 minutes when orders arrive.
  - Its "global" policy first scored a pair by minutes since the order was placed, which quietly punishes old orders: under load, the worst order waited up to 185 minutes, longer than with the simple policy. The "fair" policy in §9 is the fix, and the starving version stays in the table as a warning.
  - My first `CourierLocations` let any thread move any courier. After a storm of pings, a few couriers were missing from their own grid cell; that became §11's last experiment instead of a hidden bug.
- Builds on [Day 16](day-16-ride-sharing.md) (matching riders and drivers), [Day 25](day-25-proximity-service.md) (geo indexes), [Day 14](day-14-notification-system.md) (pushes), [Day 17](day-17-payment-system.md) (payments and idempotency), [Day 6](day-06-message-queues-event-driven.md) (events and outboxes) and [Day 3](day-03-caching.md) (caches).

## 1. The problem
> **In one line:** get hot food from many kitchens to many doors quickly, with couriers who are always moving, and tell everyone the truth about where the order is.
>
> **Picture:** a city map with restaurants as pins, scooters as moving dots and a dispatcher deciding which dot goes to which pin.

- A customer opens the app: restaurants that deliver to them, menus, prices, a promised time ("30–35 min").
- They order and pay. The restaurant accepts (or rejects) and starts cooking.
- The platform picks a courier, who rides to the restaurant, waits if the food isn't ready, collects it and rides to the customer.
- The customer, restaurant and support staff watch the status and the courier on a map.
- Three sides to keep happy: customers (fast, honest times), restaurants (food collected when ready), couriers (paid fairly, not kept waiting).

## 2. Key definitions
> **In one line:** the words of the delivery business.
>
> **Picture:** the labels on the dispatcher's board.

| Term | Meaning |
|---|---|
| Order | one customer's purchase from one restaurant, with items, price, address and a status |
| Courier (rider, Dasher, delivery partner) | the person on a bike or scooter who carries the food |
| Dispatch / assignment | choosing which courier takes which order, and when |
| Prep time | minutes from the restaurant accepting the order until the food is ready |
| Food wait | minutes the ready food sits on the counter before a courier collects it |
| Courier wait | minutes a courier stands at the restaurant before the food is ready |
| ETA | estimated time of arrival; the promise shown at checkout is the ETA plus a buffer |
| Batching / stacking | one courier carrying two orders on one trip |
| Utilization | the share of an online courier's time spent on orders |
| Geo index | a structure that finds things near a point without looking at everything (grid, geohash, H3, quadtree) |
| State machine | a fixed list of statuses and the moves allowed between them |
| At-least-once delivery | a message system that may deliver an event twice, never zero times |
| Idempotent | doing it twice has the same effect as doing it once |

## 3. Step 1: requirements
> **In one line:** browse, order, cook, assign, collect, deliver, track, and survive the dinner peak.
>
> **Picture:** the rule card stuck to the dispatcher's desk.

**Functional:**
- Customers: browse restaurants and menus that deliver to their address; order; pay; see a promised time; track live; cancel before pickup.
- Restaurants: receive orders, accept or reject, mark "preparing" and "ready", pause the store, edit the menu and availability.
- Couriers: go online and offline, share their location, receive offers, accept, mark "picked up" and "delivered", get paid per delivery.
- Platform: assign couriers; compute ETAs; notify everyone at each step; handle refunds and support.

**Non-functional:**
- **Order and payment state strongly consistent:** one truth per order; no double charges, no double payouts.
- **Tracking and locations eventually consistent:** a position a few seconds old is fine.
- **Dispatch fast** (seconds), at the dinner peak, per city.
- **Highly available ordering:** an outage at dinner is lost revenue and cold food.

**Out of scope (say so):** restaurant onboarding and contracts, ads and promotions, grocery, ratings and reviews (some are in the practice set).

## 4. Step 2: estimates
> **In one line:** orders are few; location pings are many; the dinner hour sets the size of everything.
>
> **Picture:** a quiet order desk next to a radio channel where every scooter calls in every 4 seconds.

```java
public class DeliveryEstimates {                                                // back-of-envelope numbers; every input is an assumption written here
    public static void main(String[] a) {
        double ordersDay = 20e6, peakShare = 0.12;                              // 12% of a day's orders in the busiest hour (dinner)
        double peakPerS = ordersDay * peakShare / 3600, avgPerS = ordersDay / 86_400;
        System.out.printf("orders: %,.0f/day = %,.0f/s average, %,.0f/s in the peak hour%n", ordersDay, avgPerS, peakPerS);
        double cycleMin = 45, batch = 1.2;                                       // a courier spends ~45 min per trip (to restaurant, wait, deliver, back); 1.2 orders per trip
        double busy = peakPerS * 3600 * (cycleMin / 60) / batch, online = busy / 0.8;
        System.out.printf("couriers: %,.0f busy in the peak hour (%,.0f orders/h x %.2f h / %.1f orders per trip); %,.0f online at 80%% utilization%n", busy, peakPerS * 3600, cycleMin / 60, batch, online);
        double pingS = 4, pingB = 64;
        System.out.printf("location pings: one every %.0f s from %,.0f couriers = %,.0f writes/s, %.1f MB/s; latest position only: %,.0f MB in memory%n", pingS, online, online / pingS, online / pingS * pingB / 1e6, online * pingB / 1e6);
        double activeMin = 35, active = peakPerS * 60 * activeMin, pollS = 10;                 // about 40% of the 35 minutes is the ride, when the map moves
        System.out.printf("tracking: %,.0f orders in progress at peak (%.0f min each); polling every %.0f s = %,.0f reads/s; pushing on change instead: ~%,.0f messages/s (8 status changes + a position every %.0f s while on the way)%n",
            active, activeMin, pollS, active / pollS, peakPerS * 8 + active * 0.4 / pingS, pingS);
        double menuViews = 15;
        System.out.printf("menus: %.0f menu views per order = %,.0f/day, %,.0f/s at peak: served from cache and CDN%n", menuViews, ordersDay * menuViews, ordersDay * menuViews * peakShare / 3600);
        double orderKb = 2;
        System.out.printf("storage: %.0f KB per order (items, prices, addresses, status history) = %,.0f GB/day, %,.1f TB/year%n", orderKb, ordersDay * orderKb / 1e6, ordersDay * orderKb * 365 / 1e9);
        double candidates = 20;
        System.out.printf("dispatch: %,.0f decisions/s at peak, each scoring about %.0f nearby couriers = %,.0f ETA computations/s (plus re-scoring in batches)%n", peakPerS, candidates, peakPerS * candidates);
    }
}
```

Real output (JDK 21):

```text
orders: 20,000,000/day = 231/s average, 667/s in the peak hour
couriers: 1,500,000 busy in the peak hour (2,400,000 orders/h x 0.75 h / 1.2 orders per trip); 1,875,000 online at 80% utilization
location pings: one every 4 s from 1,875,000 couriers = 468,750 writes/s, 30.0 MB/s; latest position only: 120 MB in memory
tracking: 1,400,000 orders in progress at peak (35 min each); polling every 10 s = 140,000 reads/s; pushing on change instead: ~145,333 messages/s (8 status changes + a position every 4 s while on the way)
menus: 15 menu views per order = 300,000,000/day, 10,000/s at peak: served from cache and CDN
storage: 2 KB per order (items, prices, addresses, status history) = 40 GB/day, 14.6 TB/year
dispatch: 667 decisions/s at peak, each scoring about 20 nearby couriers = 13,333 ETA computations/s (plus re-scoring in batches)
```

- **Orders are small:** 667 a second at peak is modest for a database. As in Day 42, correctness of each order matters more than throughput.
- **Location pings are the volume:** 468,750 writes a second, but each courier only needs its **latest** position for dispatch (120 MB in memory), so pings go to an in-memory store, not the order database. The history is written to cheap storage in batches, for disputes and ETA learning.
- **Push vs poll is about freshness, not count:** with these assumptions pushing changes is about the same number of messages as polling every 10 seconds (145,333 vs 140,000 a second). Push wins because the map moves when the courier moves, and the server does no work for orders that didn't change. I expected push to be much cheaper; the numbers said otherwise.
- **Everything is per city:** a courier in Chennai can't deliver in Delhi, so dispatch, the location index and the ETA models are split by city (or by zone in big cities). That's the natural shard key.
- **Menus are read-heavy:** 15 views per order; cache and CDN, like Day 3.

## 5. Step 3: the API
> **In one line:** a few writes per order, each with an idempotency key; events in from three apps; pushes out.
>
> **Picture:** three counters: one for customers, one for kitchens, one for couriers.

```text
GET  /restaurants?lat=..&lng=..                      -> [{restaurantId, name, eta "30-35 min", open, deliveryFee}]   (cache, per area)
GET  /restaurants/{id}/menu                          -> items, prices, availability                                   (cache + CDN)
POST /orders  {restaurantId, items, addressId, paymentToken}   Idempotency-Key: ...
     -> 201 {orderId, status: PLACED, promisedBy}  |  409 {reason: "item unavailable" | "store closed"}
POST /orders/{id}/cancel                             -> 200 {refund}  |  409 "already picked up"
POST /restaurant/orders/{id}/events  {eventId, type: ACCEPTED | PREPARING | READY | REJECTED, at}
POST /courier/location  {courierId, lat, lng, at}    (every ~4 s; fire and forget)
POST /courier/offers/{offerId}/accept | /decline
POST /courier/orders/{id}/events     {eventId, type: PICKED_UP | DELIVERED, at, photo?}
WS   /orders/{id}/track                              <- status changes and the courier's position
```

- Every event carries an **eventId** made by the sender, so a retried event is recognized (§8).
- Location writes are fire and forget: the next ping replaces a lost one 4 seconds later.

## 6. Step 4: the data model
> **In one line:** orders and their events in a database; latest courier positions in memory; history in cheap storage.
>
> **Picture:** a ledger for orders, a whiteboard for where couriers are now, and a box of old whiteboard photos.

```text
order        (order_id, customer_id, restaurant_id, courier_id NULL, status, version, items JSON, total, address,
              placed_at, promised_by, ready_eta, ...)                          -- sharded by city, then order_id
order_event  (order_id, event_id UNIQUE, type, source, at, received_at)        -- append-only history and the dedupe check
payout       (order_id UNIQUE, courier_id, amount, status)                     -- one payout per order, by construction
courier      (courier_id, city, vehicle, status ONLINE | OFFLINE, rating, ...)
courier_live (in memory, per city: courier_id -> lat, lng, at, state IDLE | TO_RESTAURANT | WAITING | TO_CUSTOMER, order_ids)
location_log (courier_id, at, lat, lng)                                        -- batched to object storage, for disputes and ETA models
menu         (restaurant_id, item_id, name, price, available, ...)             -- read through a cache
```

- **Status changes** are conditional updates: `UPDATE order SET status = 'PICKED_UP', version = version + 1 WHERE order_id = ? AND status IN ('ACCEPTED','PREPARING','READY')`. Zero rows changed means the move isn't allowed now (§8).
- **The payout table's UNIQUE key** makes the second "delivered" event harmless even if the event dedupe fails.

## 7. Step 5: the high-level design
> **In one line:** an order service owns the truth; dispatch reads live courier positions per city; everything else follows events.
>
> **Picture:** one ledger clerk, one dispatcher looking at the live map, and messengers who carry news of every ledger change.

```text
customer app ──► API gateway ──► Restaurant/menu service (cache, CDN)
                      │
                      ├──► Order service ──► orders DB (by city)  ──► outbox -> event stream ──► notifications (push, SMS)
                      │        ▲    │                                             ├──► tracking service ──► WebSocket to apps
                      │        │    └──► Payment service                          ├──► ETA learning, analytics
                      │        │                                                  └──► restaurant tablet
restaurant app ───────┘   events (accepted, ready)
courier app ──► Location service ──► courier_live (in memory, per city) ──► location log (batched)
     │                                    ▲
     └── offers / accept ◄── Dispatch service (per city: every few seconds, match waiting orders to couriers)
                                           │
                                     ETA service (prep model per restaurant, travel model per city)
```

- **Order service:** the only writer of an order's status; applies events through the state machine; writes an outbox row with every change (Day 6).
- **Location service:** takes pings, keeps the latest position per courier in memory (sharded by city), and appends history in batches.
- **Dispatch service:** one logical dispatcher per city (or zone); every few seconds it looks at waiting orders and nearby idle couriers and sends offers. If the courier declines or doesn't answer in about 30 seconds (as I know it, varies), the order goes back in the pool.
- **ETA service:** the prep-time model per restaurant and the travel-time model per city; called at checkout, at assignment and while tracking.

## 8. Deep dive: the order as a state machine
> **In one line:** events arrive late and twice from three different apps, so the order moves only forward along allowed steps, and every event id is applied once.
>
> **Picture:** a board game where the token can only move forward, and a second card for a square you've passed is thrown away.

The statuses: PLACED → ACCEPTED → PREPARING → READY → PICKED_UP → DELIVERED, with CANCELLED allowed before PICKED_UP. The restaurant's tablet and the courier's phone both send events over flaky mobile networks with retries, so some events arrive twice and some after later ones.

```java
import java.util.*;
public class OrderStateMachine {                                                // events arrive twice and out of order: what does the order end up saying?
    enum S { PLACED, ACCEPTED, PREPARING, READY, PICKED_UP, DELIVERED, CANCELLED }
    record Event(int order, long id, S to, double sentAt, double arrivesAt) {}
    static boolean allowed(S from, S to) {
        if (from == S.DELIVERED || from == S.CANCELLED) return false;           // finished orders never change
        if (to == S.CANCELLED) return from.ordinal() < S.PICKED_UP.ordinal();   // no cancelling food that is already on a scooter
        return to.ordinal() > from.ordinal();                                   // forward only; skipping a step is fine (its event is late)
    }
    public static void main(String[] a) {
        Random r = new Random(4343); int N = 10_000; S[] truth = new S[N]; List<Event> events = new ArrayList<>(); long nextId = 1;
        for (int o = 0; o < N; o++) {
            boolean cancel = r.nextDouble() < 0.05; int stop = cancel ? 1 + r.nextInt(3) : 5; double t = 0;
            for (int k = 1; k <= stop; k++) { t += 1 + r.nextDouble() * 6; S to = S.values()[k];
                long id = nextId++; int copies = r.nextDouble() < 0.2 ? 2 : 1;      // at-least-once delivery: 1 in 5 events arrives twice
                for (int c = 0; c < copies; c++) events.add(new Event(o, id, to, t, t + r.nextDouble() * r.nextDouble() * 15)); }   // queues and retries delay some by up to 15 min
            if (cancel) { t += 1 + r.nextDouble() * 6; events.add(new Event(o, nextId++, S.CANCELLED, t, t + r.nextDouble() * 2)); truth[o] = S.CANCELLED; } else truth[o] = S.DELIVERED;
        }
        events.sort(Comparator.comparingDouble(Event::arrivesAt));
        int outOfOrder = 0; double[] lastSent = new double[N]; for (Event e : events) { if (e.sentAt < lastSent[e.order]) outOfOrder++; lastSent[e.order] = Math.max(lastSent[e.order], e.sentAt); }
        System.out.printf("%,d orders, %,d events delivered (%,d duplicates of %,d real steps), %,d arrived after a later event of the same order%n", N, events.size(), events.size() - (nextId - 1), nextId - 1, outOfOrder);
        for (String way : new String[]{"last write wins", "rules + seen ids"}) {
            S[] now = new S[N]; Arrays.fill(now, S.PLACED); Set<Long> seen = new HashSet<>(); int pushes = 0, payouts = 0, refused = 0, backwards = 0;
            for (Event e : events) {
                if (way.startsWith("last")) { if (e.to.ordinal() < now[e.order].ordinal() && e.to != S.CANCELLED) backwards++; now[e.order] = e.to; pushes++; if (e.to == S.DELIVERED) payouts++; continue; }
                if (!seen.add(e.id)) continue;                                  // a copy we already applied
                if (!allowed(now[e.order], e.to)) { refused++; continue; }      // late news about a step we have passed
                now[e.order] = e.to; pushes++; if (e.to == S.DELIVERED) payouts++;
            }
            int wrong = 0, stuck = 0; for (int o = 0; o < N; o++) { if (now[o] != truth[o]) wrong++; if (truth[o] == S.DELIVERED && now[o] != S.DELIVERED) stuck++; }
            System.out.printf("%-17s final status wrong for %,4d orders (%,d delivered orders shown as not delivered), %,5d moves backwards, %,6d pushes sent, %,d courier payouts for %,d deliveries, %,d late events ignored%n",
                way, wrong, stuck, backwards, pushes, payouts, Arrays.stream(truth).filter(s -> s == S.DELIVERED).count(), refused);
        }
    }
}
```

Real output (JDK 21):

```text
10,000 orders, 58,661 events delivered (9,636 duplicates of 49,025 real steps), 10,788 arrived after a later event of the same order
last write wins   final status wrong for 2,739 orders (2,521 delivered orders shown as not delivered), 9,739 moves backwards, 58,661 pushes sent, 11,369 courier payouts for 9,502 deliveries, 0 late events ignored
rules + seen ids  final status wrong for    0 orders (0 delivered orders shown as not delivered),     0 moves backwards, 41,185 pushes sent, 9,502 courier payouts for 9,502 deliveries, 7,840 late events ignored
```

- **Last write wins** (set the status to whatever the latest event says): 2,739 of 10,000 orders ended with the wrong status, and 2,521 delivered orders looked undelivered because a late "preparing" or "ready" overwrote "delivered". The status moved backwards 9,739 times (the customer saw "on the way" turn into "being prepared"). Customers got 58,661 pushes for 49,025 real steps, and couriers were paid 11,369 times for 9,502 deliveries, because every duplicate "delivered" triggered a payout.
- **Rules + seen ids:** 0 wrong statuses, 0 backward moves, exactly one payout per delivery. 7,840 events were ignored as late news, so a customer whose "ready" arrived before "preparing" never saw "preparing". That's the right trade: a skipped step is harmless; a backward step is confusing.
- **Dry run** for one order: events arrive as ACCEPTED, READY, PREPARING (late), READY (duplicate), PICKED_UP, DELIVERED, DELIVERED (duplicate).
  - ACCEPTED: PLACED → ACCEPTED, allowed. Push.
  - READY: a forward skip, allowed. Push.
  - PREPARING: backwards from READY, ignored.
  - READY (same eventId): seen, ignored.
  - PICKED_UP, then DELIVERED: allowed. One push each, one payout.
  - DELIVERED (same eventId): seen, ignored; and the payout table's UNIQUE key would have refused it anyway.
- **In the database**, the rules are the `WHERE status IN (...)` condition of §6, and the dedupe is `order_event.event_id UNIQUE`. The model keeps all seen ids in one set; a real system only needs them per order, until the order is finished.
- **Cancellation races:** a customer cancels while the courier is picking up. The order service decides, with a conditional update (`WHERE status < PICKED_UP`); whichever arrives first wins, and the loser gets a clear answer ("already picked up, can't cancel" or "cancelled, don't collect"). The courier app must check the answer before handing over food.

## 9. Deep dive: dispatch
> **In one line:** giving each order the nearest free courier, oldest order first, collapses under load; matching all waiting orders and couriers together, cheapest pair first with a bonus for waiting longer, kept deliveries fast at loads where the simple rule failed.
>
> **Picture:** a dispatcher with a list of waiting orders and a list of free couriers, choosing pairs.

`Dispatch` simulates a 10 × 10 km city with 25 restaurants and 60 couriers on scooters at 15 km/h (straight streets, so distance is city blocks: |dx| + |dy|). Food takes 8–20 minutes; customers live within 1.5 km of the restaurant; orders arrive at random (a Poisson process) for 120 minutes. Each order is carried alone (no batching). Five policies, three loads, three seeds:

- **nearest:** at once, oldest order first, give it the nearest idle courier.
- **late:** like nearest, but wait until that courier would arrive within 2 minutes of the food being ready.
- **global:** every 10 seconds, score every (waiting order, idle courier) pair and assign the cheapest pairs first; the score is the minutes from order to pickup, plus half the courier's idle wait.
- **batch:** global, but only every 2 minutes.
- **fair:** global, but the score is the trip from now minus the order's age, so long waiters get first pick.

```java
import java.util.*;
public class Dispatch {                                                         // which courier gets which order, and when: three policies on the same seeded city
    static final double SPEED = 250.0 / 60;                                     // meters per second (15 km/h, a scooter in traffic)
    static final int TICK = 10;
    static int checked = 0, broken = 0;                                                 // seconds per simulation step
    static final class Order { int id; double rx, ry, cx, cy; int placed, ready, assigned = -1, picked = -1, delivered = -1; }
    static final class Courier { double x, y; int state = 0; Order o; double busySec = 0, waitSec = 0; }   // 0 idle, 1 to restaurant, 2 waiting for food, 3 to customer
    static double dist(double ax, double ay, double bx, double by) { return Math.abs(ax - bx) + Math.abs(ay - by); }   // city blocks
    static List<Order> orders(long seed, double perMin, int minutes) {
        Random r = new Random(seed); double[][] rest = new double[25][2]; for (double[] p : rest) { p[0] = 1000 + r.nextDouble() * 8000; p[1] = 1000 + r.nextDouble() * 8000; }
        List<Order> l = new ArrayList<>(); double t = 0; int id = 0;
        while (true) {
            t += -Math.log(1 - r.nextDouble()) / (perMin / 60); if (t >= minutes * 60) break;   // Poisson arrivals
            Order o = new Order(); o.id = id++; double[] p = rest[r.nextInt(rest.length)]; o.rx = p[0]; o.ry = p[1];
            o.cx = Math.max(0, Math.min(10_000, o.rx + (r.nextDouble() - .5) * 3000)); o.cy = Math.max(0, Math.min(10_000, o.ry + (r.nextDouble() - .5) * 3000));
            o.placed = (int) t / TICK * TICK; o.ready = o.placed + (8 + r.nextInt(13)) * 60; l.add(o);   // food takes 8-20 min
        }
        return l;
    }
    static String run(String policy, long seed, double perMin, int couriersN) {
        List<Order> all = orders(seed, perMin, 120); Random r = new Random(seed + 1); List<Courier> cs = new ArrayList<>();
        for (int i = 0; i < couriersN; i++) { Courier c = new Courier(); c.x = r.nextDouble() * 10_000; c.y = r.nextDouble() * 10_000; cs.add(c); }
        List<Order> waiting = new ArrayList<>(); int next = 0, done = 0, end = 0;
        for (int t = 0; done < all.size(); t += TICK) {
            while (next < all.size() && all.get(next).placed <= t) waiting.add(all.get(next++));
            if (!waiting.isEmpty() && (!policy.equals("batch") || t % 120 == 0)) assign(policy, t, waiting, cs);
            for (Courier c : cs) {
                if (c.state == 0) continue; if (t < 7200) c.busySec += TICK; Order o = c.o; double step = SPEED * TICK;   // busy share counted over the 120 order minutes
                double tx = c.state == 3 ? o.cx : o.rx, ty = c.state == 3 ? o.cy : o.ry;
                if (c.state != 2) { double d = dist(c.x, c.y, tx, ty);
                    if (d <= step) { c.x = tx; c.y = ty; if (c.state == 1) c.state = 2; else { o.delivered = t + TICK; c.state = 0; c.o = null; done++; end = t; continue; } }
                    else { double dx = tx - c.x, f = Math.min(Math.abs(dx), step); c.x += Math.signum(dx) * f; double rest = step - f; c.y += Math.signum(ty - c.y) * Math.min(Math.abs(ty - c.y), rest); } }
                if (c.state == 2) { if (t + TICK >= o.ready) { o.picked = Math.max(t + TICK, o.ready); c.state = 3; } else c.waitSec += TICK; }   // standing at the counter
            }
        }
        for (Order o : all) { checked++; if (o.picked < o.ready || o.assigned < o.placed || o.picked < o.assigned
            || o.delivered - o.picked + TICK < dist(o.rx, o.ry, o.cx, o.cy) / SPEED - 1e-6) broken++; }   // no pickup before the food, no delivery faster than the scooter
        double[] dt = new double[all.size()]; double sumD = 0, foodWait = 0, courierWait = 0, assignWait = 0; int late45 = 0;
        for (int i = 0; i < all.size(); i++) { Order o = all.get(i); dt[i] = (o.delivered - o.placed) / 60.0; sumD += dt[i]; if (dt[i] > 45) late45++;
            foodWait += (o.picked - o.ready) / 60.0; assignWait += (o.assigned - o.placed) / 60.0; }
        Arrays.sort(dt); double busy = 0; for (Courier c : cs) busy += c.busySec; int n = all.size();
        for (Courier c : cs) courierWait += c.waitSec / 60.0;
        return String.format("%-8s delivery avg %5.1f min, p90 %5.1f, max %5.1f, over 45 min %3d of %d | food waits %4.1f | courier waits %4.1f | assigned after %4.1f | busy %3.0f%%",
            policy, sumD / n, dt[(int) (n * 0.9)], dt[n - 1], late45, n, foodWait / n, courierWait / n, assignWait / n, 100 * busy / (couriersN * 7200.0));
    }
    static void assign(String policy, int t, List<Order> waiting, List<Courier> cs) {
        if (policy.equals("nearest")) {                                          // at once, oldest order first, nearest idle courier
            for (Iterator<Order> it = waiting.iterator(); it.hasNext(); ) { Order o = it.next(); Courier best = null;
                for (Courier c : cs) if (c.state == 0 && (best == null || dist(c.x, c.y, o.rx, o.ry) < dist(best.x, best.y, o.rx, o.ry))) best = c;
                if (best == null) return; give(best, o, t); it.remove(); }
        } else if (policy.equals("late")) {                                     // wait until the nearest idle courier would arrive just as the food is ready
            for (Iterator<Order> it = waiting.iterator(); it.hasNext(); ) { Order o = it.next(); Courier best = null;
                for (Courier c : cs) if (c.state == 0 && (best == null || dist(c.x, c.y, o.rx, o.ry) < dist(best.x, best.y, o.rx, o.ry))) best = c;
                if (best == null) return;
                if (t + dist(best.x, best.y, o.rx, o.ry) / SPEED + 120 >= o.ready) { give(best, o, t); it.remove(); } }   // 2 minutes of slack
        } else {                                                                 // global and fair: every tick; batch: every 2 minutes. All pairs, cheapest pickup time first
            List<double[]> pairs = new ArrayList<>();
            for (int i = 0; i < waiting.size(); i++) for (int j = 0; j < cs.size(); j++) { Courier c = cs.get(j); if (c.state != 0) continue; Order o = waiting.get(i);
                double arrive = t + dist(c.x, c.y, o.rx, o.ry) / SPEED; double score = Math.max(arrive, o.ready) + 0.5 * Math.max(0, o.ready - arrive) - o.placed;   // minutes since ordering at pickup, plus half the courier's idle wait
                if (policy.equals("fair")) score = Math.max(arrive, o.ready) - t + 0.5 * Math.max(0, o.ready - arrive) - (t - o.placed);   // cost from now, minus the order's age
                pairs.add(new double[]{score, i, j}); }
            pairs.sort(Comparator.comparingDouble(p -> p[0])); boolean[] oUsed = new boolean[waiting.size()], cUsed = new boolean[cs.size()]; List<Order> taken = new ArrayList<>();
            for (double[] p : pairs) { int i = (int) p[1], j = (int) p[2]; if (oUsed[i] || cUsed[j]) continue; oUsed[i] = cUsed[j] = true; give(cs.get(j), waiting.get(i), t); taken.add(waiting.get(i)); }
            waiting.removeAll(taken);
        }
    }
    static void give(Courier c, Order o, int t) { c.o = o; c.state = 1; o.assigned = t; }
    public static void main(String[] a) {
        for (long seed : new long[]{43, 44, 45}) {
        System.out.println("seed " + seed + ": a 10 x 10 km city, 25 restaurants, food ready 8-20 min after ordering, scooters at 15 km/h, 120 minutes of orders:");
        for (double[] load : new double[][]{{2, 60}, {3, 60}, {4, 60}}) {
            System.out.printf("%.1f orders/min, %d couriers:%n", load[0], (int) load[1]);
            for (String p : new String[]{"nearest", "late", "global", "batch", "fair"}) System.out.println("  " + run(p, seed, load[0], (int) load[1]));
        }
        }
        System.out.println("physics checks: " + checked + " orders, " + broken + " broken");
    }
}
```

Real output (JDK 21):

```text
seed 43: a 10 x 10 km city, 25 restaurants, food ready 8-20 min after ordering, scooters at 15 km/h, 120 minutes of orders:
2.0 orders/min, 60 couriers:
  nearest  delivery avg  21.9 min, p90  27.8, max  61.7, over 45 min   3 of 262 | food waits  1.6 | courier waits  6.6 | assigned after  0.0 | busy  73%
  late     delivery avg  21.8 min, p90  27.8, max  67.7, over 45 min   3 of 262 | food waits  1.5 | courier waits  1.2 | assigned after  6.1 | busy  51%
  global   delivery avg  21.3 min, p90  27.5, max  38.3, over 45 min   0 of 262 | food waits  1.0 | courier waits  1.2 | assigned after  0.0 | busy  71%
  batch    delivery avg  21.5 min, p90  27.8, max  42.2, over 45 min   0 of 262 | food waits  1.2 | courier waits  1.1 | assigned after  1.0 | busy  69%
  fair     delivery avg  21.3 min, p90  27.5, max  38.3, over 45 min   0 of 262 | food waits  1.0 | courier waits  1.2 | assigned after  0.0 | busy  71%
3.0 orders/min, 60 couriers:
  nearest  delivery avg  46.2 min, p90  76.5, max 101.0, over 45 min 203 of 390 | food waits 25.8 | courier waits  1.3 | assigned after 19.0 | busy  92%
  late     delivery avg  47.8 min, p90  77.7, max 101.8, over 45 min 207 of 390 | food waits 27.5 | courier waits  0.2 | assigned after 21.2 | busy  88%
  global   delivery avg  26.6 min, p90  36.5, max 135.2, over 45 min  25 of 390 | food waits  6.3 | courier waits  1.3 | assigned after  6.0 | busy  92%
  batch    delivery avg  27.9 min, p90  42.0, max 163.0, over 45 min  35 of 390 | food waits  7.6 | courier waits  1.3 | assigned after  7.3 | busy  88%
  fair     delivery avg  22.9 min, p90  29.8, max  61.2, over 45 min   5 of 390 | food waits  2.6 | courier waits  1.3 | assigned after  3.6 | busy  92%
4.0 orders/min, 60 couriers:
  nearest  delivery avg  76.9 min, p90 129.0, max 164.2, over 45 min 374 of 500 | food waits 56.7 | courier waits  0.8 | assigned after 48.1 | busy  94%
  late     delivery avg  73.7 min, p90 118.2, max 158.7, over 45 min 374 of 500 | food waits 53.5 | courier waits  0.1 | assigned after 46.6 | busy  91%
  global   delivery avg  35.5 min, p90  91.0, max 184.8, over 45 min  81 of 500 | food waits 15.3 | courier waits  1.1 | assigned after 16.5 | busy  94%
  batch    delivery avg  36.8 min, p90  97.8, max 187.5, over 45 min  93 of 500 | food waits 16.6 | courier waits  1.0 | assigned after 18.6 | busy  89%
  fair     delivery avg  24.3 min, p90  33.2, max  51.5, over 45 min   1 of 500 | food waits  4.2 | courier waits  0.6 | assigned after  8.8 | busy  94%
seed 44: a 10 x 10 km city, 25 restaurants, food ready 8-20 min after ordering, scooters at 15 km/h, 120 minutes of orders:
2.0 orders/min, 60 couriers:
  nearest  delivery avg  20.6 min, p90  26.5, max  44.3, over 45 min   0 of 246 | food waits  0.8 | courier waits  7.4 | assigned after  0.0 | busy  63%
  late     delivery avg  20.4 min, p90  27.0, max  50.3, over 45 min   1 of 246 | food waits  0.7 | courier waits  1.4 | assigned after  6.3 | busy  42%
  global   delivery avg  20.3 min, p90  26.5, max  34.7, over 45 min   0 of 246 | food waits  0.5 | courier waits  0.9 | assigned after  0.0 | busy  62%
  batch    delivery avg  20.2 min, p90  26.5, max  38.2, over 45 min   0 of 246 | food waits  0.4 | courier waits  0.8 | assigned after  0.9 | busy  59%
  fair     delivery avg  20.3 min, p90  26.5, max  34.7, over 45 min   0 of 246 | food waits  0.5 | courier waits  0.9 | assigned after  0.0 | busy  62%
3.0 orders/min, 60 couriers:
  nearest  delivery avg  35.1 min, p90  53.8, max  78.3, over 45 min  87 of 366 | food waits 15.5 | courier waits  1.4 | assigned after  9.7 | busy  93%
  late     delivery avg  36.9 min, p90  55.5, max  88.2, over 45 min 105 of 366 | food waits 17.3 | courier waits  0.2 | assigned after 11.9 | busy  89%
  global   delivery avg  23.6 min, p90  33.0, max 101.8, over 45 min  11 of 366 | food waits  4.0 | courier waits  1.7 | assigned after  2.3 | busy  92%
  batch    delivery avg  22.1 min, p90  29.5, max 101.5, over 45 min   6 of 366 | food waits  2.5 | courier waits  1.3 | assigned after  2.3 | busy  88%
  fair     delivery avg  22.6 min, p90  30.8, max  58.3, over 45 min   4 of 366 | food waits  2.9 | courier waits  1.7 | assigned after  1.5 | busy  92%
4.0 orders/min, 60 couriers:
  nearest  delivery avg  58.8 min, p90  94.7, max 127.7, over 45 min 319 of 483 | food waits 39.3 | courier waits  0.8 | assigned after 33.3 | busy  95%
  late     delivery avg  56.6 min, p90  89.2, max 120.7, over 45 min 301 of 483 | food waits 37.1 | courier waits  0.1 | assigned after 32.1 | busy  91%
  global   delivery avg  29.8 min, p90  64.5, max 150.5, over 45 min  55 of 483 | food waits 10.3 | courier waits  1.3 | assigned after 12.0 | busy  95%
  batch    delivery avg  30.5 min, p90  72.5, max 160.5, over 45 min  59 of 483 | food waits 11.0 | courier waits  1.0 | assigned after 13.2 | busy  90%
  fair     delivery avg  21.9 min, p90  29.0, max  45.8, over 45 min   1 of 483 | food waits  2.4 | courier waits  0.8 | assigned after  5.8 | busy  95%
seed 45: a 10 x 10 km city, 25 restaurants, food ready 8-20 min after ordering, scooters at 15 km/h, 120 minutes of orders:
2.0 orders/min, 60 couriers:
  nearest  delivery avg  20.3 min, p90  26.0, max  38.5, over 45 min   0 of 220 | food waits  0.5 | courier waits  7.1 | assigned after  0.0 | busy  57%
  late     delivery avg  20.1 min, p90  25.7, max  30.3, over 45 min   0 of 220 | food waits  0.3 | courier waits  1.4 | assigned after  6.3 | busy  38%
  global   delivery avg  20.2 min, p90  25.5, max  30.7, over 45 min   0 of 220 | food waits  0.4 | courier waits  0.9 | assigned after  0.0 | busy  56%
  batch    delivery avg  20.1 min, p90  25.7, max  30.3, over 45 min   0 of 220 | food waits  0.4 | courier waits  0.8 | assigned after  0.9 | busy  54%
  fair     delivery avg  20.2 min, p90  25.5, max  30.7, over 45 min   0 of 220 | food waits  0.4 | courier waits  0.9 | assigned after  0.0 | busy  56%
3.0 orders/min, 60 couriers:
  nearest  delivery avg  34.0 min, p90  54.3, max  79.0, over 45 min  72 of 333 | food waits 14.2 | courier waits  1.9 | assigned after  8.1 | busy  88%
  late     delivery avg  39.7 min, p90  62.8, max  87.0, over 45 min 127 of 333 | food waits 19.9 | courier waits  0.3 | assigned after 13.2 | busy  82%
  global   delivery avg  23.8 min, p90  31.3, max  84.3, over 45 min  12 of 333 | food waits  4.0 | courier waits  1.2 | assigned after  2.1 | busy  88%
  batch    delivery avg  22.4 min, p90  28.7, max  53.7, over 45 min   5 of 333 | food waits  2.6 | courier waits  1.2 | assigned after  1.9 | busy  83%
  fair     delivery avg  22.8 min, p90  30.0, max  59.7, over 45 min   5 of 333 | food waits  3.1 | courier waits  1.3 | assigned after  1.6 | busy  87%
4.0 orders/min, 60 couriers:
  nearest  delivery avg  58.9 min, p90  97.7, max 133.7, over 45 min 300 of 451 | food waits 39.1 | courier waits  1.0 | assigned after 31.7 | busy  92%
  late     delivery avg  60.6 min, p90  95.5, max 141.7, over 45 min 294 of 451 | food waits 40.8 | courier waits  0.1 | assigned after 34.1 | busy  88%
  global   delivery avg  29.5 min, p90  53.3, max 143.0, over 45 min  53 of 451 | food waits  9.7 | courier waits  1.2 | assigned after 10.5 | busy  92%
  batch    delivery avg  29.7 min, p90  60.7, max 139.3, over 45 min  55 of 451 | food waits  9.9 | courier waits  1.0 | assigned after 11.9 | busy  87%
  fair     delivery avg  22.7 min, p90  30.0, max  52.0, over 45 min   3 of 451 | food waits  3.0 | courier waits  0.9 | assigned after  6.1 | busy  92%
physics checks: 16255 orders, 0 broken
```

Over the three seeds:

| Load | nearest avg | late avg | global avg | batch avg | fair avg | fair worst vs global worst |
|---|---|---|---|---|---|---|
| 2 orders/min | 20.3–21.9 | 20.1–21.8 | 20.2–21.3 | 20.1–21.5 | 20.2–21.3 | the same (30.7–38.3) |
| 3 orders/min | 34.0–46.2 | 36.9–47.8 | 23.6–26.6 | 22.1–27.9 | 22.6–22.9 | 58.3–61.2 vs 84.3–135.2 |
| 4 orders/min | 58.8–76.9 | 56.6–73.7 | 29.5–35.5 | 29.7–36.8 | 21.9–24.3 | 45.8–52.0 vs 143.0–184.8 |

(Average delivery minutes, from order to door. The physics check at the end found no pickup before the food was ready and no ride faster than the scooter, over all 16,255 simulated orders.)

- **At light load the policies tie on speed, but not on couriers' time:** with "nearest", couriers stood at counters 6.6–7.4 minutes per order, against 0.8–1.4 for the others, and were 57–73% busy against 38–51% for "late" doing the same deliveries. Assigning when the food will be ready frees couriers for other orders, or lets the platform run a smaller fleet.
- **Under load, oldest-first is the trap** (the likely reason, from how the policy works rather than a separate measurement): the oldest order grabs the nearest idle courier even if that courier is 6 km away, and while that courier rides across town, three closer orders wait. Matching all pairs together and taking short pickups first raised throughput a lot: at 4 orders a minute, global averaged 29.5–35.5 minutes against 58.8–76.9.
- **But cheapest-first starves:** an order whose restaurant is far from every free courier keeps losing to closer pairs. Global's worst order took 143–185 minutes at 4 a minute, worse than nearest's. The scoring also counted minutes since the order was placed, which makes old orders look expensive and pushes them further back.
- **The fix is an age bonus:** "fair" subtracts the order's age from its score, so after a few minutes any order outbids a fresh one. Average 21.9–24.3 minutes, worst 45.8–52.0, and only 1–3 of 451–500 orders took over 45 minutes. Orders still waited 5.8–8.8 minutes for a courier at 4 a minute (less than with any other policy: global 10.5–16.5, nearest 31.7–48.1), and that wait overlaps the 8–20 minutes of cooking, so it costs the customer little.
- **Waiting 2 minutes to batch decisions didn't help here:** batch and global were within about 1.5 minutes of each other on every row. As I know it, real dispatchers do collect a short window (seconds to a couple of minutes) mainly so that they can **stack** two orders from the same restaurant onto one courier, which this model doesn't do (practice B2).
- **What real dispatchers add (as I know it):** an optimization solver (the assignment problem, or a min-cost flow) instead of greedy; predicted prep times rather than known ones; acceptance probability per courier; stacking; and fairness across couriers' earnings.
- **Dry run of one tick** (made-up numbers): orders A (age 6 min) and B (age 1 min); couriers X and Y. Trip costs from now: A–X 9 min, A–Y 12, B–X 4, B–Y 5. Say all the food is ready, so the courier-wait term is 0. Global scores trip + age (minutes since ordering at pickup): A–X 15, A–Y 18, B–X 5, B–Y 6; it takes B–X (5), then A–Y (18): 16 minutes of riding, and the old order gets the far courier. Fair scores trip − age: A–X 9−6 = 3, B–X 4−1 = 3, A–Y 12−6 = 6, B–Y 5−1 = 4; sorted A–X 3 (a tie with B–X, and the stable sort keeps A first), B–X skipped (X taken), then B–Y 4: 14 minutes of riding, and the old order gets the closer courier.

## 10. Deep dive: the ETA promise
> **In one line:** a promise equal to the best guess is late half the time; a buffer learned from past errors per restaurant hits the target late rate and spreads lateness evenly across kitchens.
>
> **Picture:** two kitchens, one that's always 15 minutes and one that's 10 or 25 depending on the cook; the same padding can't suit both.

`EtaError` has 40 restaurants: 30 calm kitchens (prep varies by 1–3 minutes) and 10 chaotic ones (5–9 minutes). The ride varies with traffic. The model knows every average and nothing more; it learns from 20,000 past orders and is scored on 20,000 new ones.

```java
import java.util.*;
public class EtaError {                                                         // how much padding should the promised delivery time carry?
    static final int R = 40; static double[] prepMean = new double[R], prepSpread = new double[R];
    record Order(int rest, double guess, double actual) {}
    static List<Order> orders(Random r, int n) {
        List<Order> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int k = r.nextInt(R); double km = 0.5 + r.nextDouble() * 4.5, ride = km * 4;    // 15 km/h is 4 minutes per km
            double prep = Math.max(3, prepMean[k] + r.nextGaussian() * prepSpread[k]);
            double traffic = Math.exp(r.nextGaussian() * 0.2);                  // rides run 20% long or short, sometimes much longer
            double actual = prep + ride * traffic + 2 + r.nextDouble() * 3;      // plus 2-5 minutes of handoff at both ends
            double guess = prepMean[k] + ride + 3.5;                            // the model knows every average, nothing more
            l.add(new Order(k, guess, actual));
        }
        return l;
    }
    static double quantile(List<Double> xs, double q) { List<Double> s = new ArrayList<>(xs); Collections.sort(s); return s.get((int) Math.min(s.size() - 1, q * s.size())); }
    public static void main(String[] a) {
        Random r = new Random(4300);
        for (int k = 0; k < R; k++) { prepMean[k] = 10 + r.nextDouble() * 10; prepSpread[k] = k < 30 ? 1 + r.nextDouble() * 2 : 5 + r.nextDouble() * 4; }   // 10 of 40 kitchens are chaotic
        List<Order> past = orders(r, 20_000), next = orders(r, 20_000);
        List<Double> err = new ArrayList<>(); Map<Integer, List<Double>> errBy = new HashMap<>();
        for (Order o : past) { err.add(o.actual - o.guess); errBy.computeIfAbsent(o.rest, x -> new ArrayList<>()).add(o.actual - o.guess); }
        double p90 = quantile(err, 0.90); double[] p90By = new double[R]; for (int k = 0; k < R; k++) p90By[k] = quantile(errBy.get(k), 0.90);
        System.out.printf("past 20,000 orders: the plain guess was off by %.1f min on average and late %.1f%% of the time; global 90th percentile of the error %.1f min%n",
            err.stream().mapToDouble(Math::abs).average().getAsDouble(), 100.0 * err.stream().filter(e -> e > 0).count() / err.size(), p90);
        System.out.println("promise rule                         late   avg promise  late by (avg)  worst kitchen late  calm kitchens late");
        String[] names = {"plain guess", "guess + 5 min", "guess + 10 min", "guess + global p90", "guess + this kitchen's p90"};
        for (int p = 0; p < names.length; p++) {
            int late = 0; double promiseSum = 0, lateBy = 0; int[] lk = new int[R], nk = new int[R];
            for (Order o : next) {
                double pad = switch (p) { case 0 -> 0; case 1 -> 5; case 2 -> 10; case 3 -> p90; default -> p90By[o.rest]; };
                double promise = o.guess + pad; promiseSum += promise; nk[o.rest]++;
                if (o.actual > promise) { late++; lateBy += o.actual - promise; lk[o.rest]++; }
            }
            double worst = 0; int calmLate = 0, calmN = 0; for (int k = 0; k < R; k++) { worst = Math.max(worst, 100.0 * lk[k] / nk[k]); if (k < 30) { calmLate += lk[k]; calmN += nk[k]; } }
            System.out.printf("%-34s %5.1f%%  %6.1f min  %8.1f min  %14.1f%%  %15.1f%%%n", names[p], 100.0 * late / next.size(), promiseSum / next.size(), late == 0 ? 0 : lateBy / late, worst, 100.0 * calmLate / calmN);
        }
    }
}
```

Real output (JDK 21):

```text
past 20,000 orders: the plain guess was off by 3.4 min on average and late 51.8% of the time; global 90th percentile of the error 5.7 min
promise rule                         late   avg promise  late by (avg)  worst kitchen late  calm kitchens late
plain guess                         51.2%    28.9 min       3.6 min            55.8%             51.5%
guess + 5 min                       12.1%    33.9 min       3.4 min            31.0%              7.9%
guess + 10 min                       2.8%    38.9 min       3.5 min            14.5%              0.7%
guess + global p90                   9.8%    34.6 min       3.5 min            28.5%              5.8%
guess + this kitchen's p90           9.9%    34.7 min       2.6 min            15.1%              9.8%
```

- **The plain guess** (sum of averages) was late 51.2% of the time. An honest average is a coin flip.
- **A fixed pad** trades lateness for longer promises: +5 minutes gave 12.1% late with a 33.9-minute promise; +10 gave 2.8% late with 38.9 minutes. Every minute added to the promise loses some customers at checkout (the trade the business must price; not modelled here).
- **The global 90th percentile** (pad 5.7 minutes) hit 9.8% late overall, but calm kitchens were late only 5.8% (over-padded) and the worst chaotic one 28.5%.
- **Each kitchen's own 90th percentile** got the same 9.9% late and the same average promise (34.7 minutes), but the worst kitchen fell to 15.1%, calm kitchens sat at the 9.8% target, and late orders were late by 2.6 minutes instead of 3.5. Per-restaurant padding didn't make promises shorter on average here; it made them **honest per restaurant**.
- **In the product:** show a range ("30–35 min") from two percentiles; re-estimate when the restaurant marks "ready" and when the courier picks up; learn prep times from the gap between "accepted" and "ready" (when restaurants press "ready" honestly, as I know it a known problem).

## 11. Deep dive: courier locations (timed)
> **In one line:** a grid index only beat a plain scan when the search circle covered a small part of the map, because a scan reads memory in order and the index jumps around; and the index stays correct only if one thread owns each courier's updates.
>
> **Picture:** a map cut into 500 m squares, with a list of couriers in each square; a courier who moves to the next square must be added there and crossed off the old one.

`CourierLocations` keeps each courier's latest position in an `AtomicLongArray` and a grid of 500 m cells (`ConcurrentHashMap` of cell → set of courier ids). Six threads move couriers by up to 40 m per ping, as fast as they can, while two threads ask "the 5 nearest couriers within 2 km (or 1 km) of a random point". It first checks that the grid and the scan give the same answer.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
public class CourierLocations {                                                 // "who is near this restaurant?" while every courier keeps moving
    static final int SIDE = 30_000, CELL = 500, PINGERS = 6, ASKERS = 2;
    static int N, RADIUS = 2_000; static AtomicLongArray pos; static ConcurrentHashMap<Long, Set<Integer>> grid;
    static int x(long p) { return (int) (p >>> 32); } static int y(long p) { return (int) p; }
    static long pack(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }
    static long cell(int x, int y) { return ((long) (x / CELL) << 32) | (y / CELL); }
    static Set<Integer> bucket(long c) { return grid.computeIfAbsent(c, k -> ConcurrentHashMap.newKeySet()); }
    static void move(int id, int nx, int ny) {
        long old = pos.get(id); long oc = cell(x(old), y(old)), nc = cell(nx, ny);
        if (oc != nc) bucket(nc).add(id);                                       // join the new cell first ...
        pos.set(id, pack(nx, ny));
        if (oc != nc) bucket(oc).remove(id);                                    // ... then leave the old one, so a reader never misses the courier
    }
    static int[] nearestScan(int qx, int qy, long[] looked) {                  // look at every courier
        long[] best = new long[5]; int n = 0;
        for (int id = 0; id < N; id++) { long p = pos.get(id); long d = Math.abs(x(p) - qx) + Math.abs(y(p) - qy); if (d <= RADIUS) n = keep(best, n, d << 24 | id); }
        looked[0] += N; return ids(best, n);
    }
    static int[] nearestGrid(int qx, int qy, long[] looked) {                  // look only at cells that touch the 2 km square
        long[] best = new long[5]; int n = 0;
        for (int cx = (qx - RADIUS) / CELL; cx <= (qx + RADIUS) / CELL; cx++) for (int cy = (qy - RADIUS) / CELL; cy <= (qy + RADIUS) / CELL; cy++) {
            Set<Integer> b = grid.get(((long) cx << 32) | cy); if (b == null) continue;
            for (int id : b) { looked[0]++; long p = pos.get(id); long d = Math.abs(x(p) - qx) + Math.abs(y(p) - qy); if (d <= RADIUS) n = keep(best, n, d << 24 | id); }
        }
        return ids(best, n);
    }
    static int keep(long[] best, int n, long v) {                                // the five smallest (distance, id) pairs, one per courier
        for (int i = 0; i < n; i++) if ((best[i] & 0xffffff) == (v & 0xffffff)) { if (v < best[i]) { best[i] = v; Arrays.sort(best, 0, n); } return n; }   // mid-move a courier sits in two cells
        if (n < 5) { best[n++] = v; Arrays.sort(best, 0, n); return n; }
        if (v < best[4]) { best[4] = v; Arrays.sort(best, 0, 5); } return n;
    }
    static int[] ids(long[] best, int n) { int[] r = new int[n]; for (int i = 0; i < n; i++) r[i] = (int) (best[i] & 0xffffff); return r; }
    static void fill(int n, Random r) {
        N = n; pos = new AtomicLongArray(N); grid = new ConcurrentHashMap<>();
        for (int id = 0; id < N; id++) { int px = r.nextInt(SIDE), py = r.nextInt(SIDE); pos.set(id, pack(px, py)); bucket(cell(px, py)).add(id); }
    }
    static void ping(SplittableRandom g, int id) { long p = pos.get(id);
        move(id, Math.max(0, Math.min(SIDE - 1, x(p) + g.nextInt(-40, 41))), Math.max(0, Math.min(SIDE - 1, y(p) + g.nextInt(-40, 41)))); }
    public static void main(String[] a) throws Exception {
        Random r = new Random(43);
        for (int n : new int[]{200_000, 2_000_000}) {
            fill(n, r); long[] junk = new long[1];
            RADIUS = 2_000; int agree = 0; for (int q = 0; q < 200; q++) { int qx = r.nextInt(SIDE), qy = r.nextInt(SIDE); if (Arrays.equals(nearestScan(qx, qy, junk), nearestGrid(qx, qy, junk))) agree++; }
            System.out.printf("%,d couriers in a 30 x 30 km city, standing still: grid and full scan named the same 5 nearest in %d of 200 queries%n", n, agree);
            for (String mode : new String[]{"full scan, 2 km", "grid, 2 km", "grid, 1 km"}) {
                RADIUS = mode.endsWith("1 km") ? 1_000 : 2_000;
                AtomicBoolean stop = new AtomicBoolean(); LongAdder pings = new LongAdder(), looked = new LongAdder(); List<Long> lat = Collections.synchronizedList(new ArrayList<>()); List<Thread> ts = new ArrayList<>();
                for (int t = 0; t < PINGERS; t++) { int me = t; ts.add(new Thread(() -> { SplittableRandom g = new SplittableRandom(me);
                    while (!stop.get()) { ping(g, g.nextInt(N / PINGERS) * PINGERS + me); pings.increment(); } })); }   // each courier belongs to one ping thread
                for (int t = 0; t < ASKERS; t++) { int seed = 100 + t; ts.add(new Thread(() -> { SplittableRandom g = new SplittableRandom(seed); long[] lk = new long[1];
                    while (!stop.get()) { long s = System.nanoTime(); if (mode.startsWith("full")) nearestScan(g.nextInt(SIDE), g.nextInt(SIDE), lk); else nearestGrid(g.nextInt(SIDE), g.nextInt(SIDE), lk); lat.add(System.nanoTime() - s); }
                    looked.add(lk[0]); })); }
                ts.forEach(Thread::start); Thread.sleep(1500); stop.set(true); for (Thread t : ts) t.join();
                List<Long> l = new ArrayList<>(lat); Collections.sort(l);
                System.out.printf("  %-15s %,9.0f couriers looked at per query, %,7d queries/s, p50 %6.2f ms, p99 %6.2f ms, while %,d pings/s%n", mode, looked.sum() / (double) l.size(),
                    l.size() * 2 / 3, l.get(l.size() / 2) / 1e6, l.get((int) (l.size() * 0.99)) / 1e6, pings.sum() * 2 / 3);
            }
        }
        for (String mode : new String[]{"any thread may move any courier", "each courier has one thread"}) {
            AtomicBoolean stop = new AtomicBoolean(); List<Thread> ts = new ArrayList<>(); fill(200_000, new Random(7));
            for (int t = 0; t < 8; t++) { int me = t; ts.add(new Thread(() -> { SplittableRandom g = new SplittableRandom(me);
                while (!stop.get()) ping(g, mode.startsWith("any") ? g.nextInt(N) : g.nextInt(N / 8) * 8 + me); })); }
            ts.forEach(Thread::start); Thread.sleep(1000); stop.set(true); for (Thread t : ts) t.join();
            int listed = 0; for (Set<Integer> b : grid.values()) listed += b.size(); int missing = 0;
            for (int id = 0; id < N; id++) { long p = pos.get(id); if (!grid.get(cell(x(p), y(p))).contains(id)) missing++; }
            System.out.printf("8 ping threads for 1 s, %s: %,d cell entries for %,d couriers, %d missing from their own cell%n", mode, listed, N, missing);
        }
    }
}
```

Real output (JDK 21):

```text
200,000 couriers in a 30 x 30 km city, standing still: grid and full scan named the same 5 nearest in 200 of 200 queries
  full scan, 2 km   200,000 couriers looked at per query,   5,581 queries/s, p50   0.34 ms, p99   0.61 ms, while 33,418,131 pings/s
  grid, 2 km          4,178 couriers looked at per query,   6,504 queries/s, p50   0.27 ms, p99   1.67 ms, while 45,635,974 pings/s
  grid, 1 km          1,325 couriers looked at per query,  22,343 queries/s, p50   0.09 ms, p99   0.13 ms, while 47,876,846 pings/s
2,000,000 couriers in a 30 x 30 km city, standing still: grid and full scan named the same 5 nearest in 200 of 200 queries
  full scan, 2 km 2,000,000 couriers looked at per query,     592 queries/s, p50   3.14 ms, p99   6.22 ms, while 41,201,595 pings/s
  grid, 2 km         41,721 couriers looked at per query,     616 queries/s, p50   3.11 ms, p99   5.12 ms, while 44,385,513 pings/s
  grid, 1 km         13,355 couriers looked at per query,   1,842 queries/s, p50   1.04 ms, p99   1.75 ms, while 43,185,577 pings/s
8 ping threads for 1 s, any thread may move any courier: 200,007 cell entries for 200,000 couriers, 2 missing from their own cell
8 ping threads for 1 s, each courier has one thread: 200,000 cell entries for 200,000 couriers, 0 missing from their own cell
```

Ranges over 7 runs (queries a second from 2 threads; the grid and the scan agreed in 200 of 200 checks in every run):

| Couriers | Method | Looked at per query | Queries/s | p50 | p99 |
|---|---|---|---|---|---|
| 200,000 | full scan, 2 km | 200,000 | 5,581–6,093 | 0.30–0.34 ms | 0.43–0.67 ms |
| 200,000 | grid, 2 km | about 4,200 | 6,408–6,937 | 0.26–0.28 ms | 1.12–2.30 ms |
| 200,000 | grid, 1 km | about 1,300 | 22,343–23,762 | 0.08–0.09 ms | 0.12–0.13 ms |
| 2,000,000 | full scan, 2 km | 2,000,000 | 579–615 | 3.01–3.14 ms | 4.65–23.51 ms |
| 2,000,000 | grid, 2 km | about 41,700 | 570–674 | 2.81–3.31 ms | 4.32–7.74 ms |
| 2,000,000 | grid, 1 km | about 13,300 | 1,710–2,101 | 0.92–1.13 ms | 1.23–2.39 ms |

Pings meanwhile: 27.0–41.2 million a second during the scans and 34.9–51.0 million during the grid queries (about 58–109 times the national peak of §4, so this is a stress test). After 1 second of 8 threads pinging: "any thread may move any courier" left 2–6 couriers missing from their own cell (and 200,004–200,019 cell entries for 200,000 couriers); "each courier has one thread" left 0.

- **The 2 km grid looked at about 48 times fewer couriers but was barely faster than the scan:** slightly faster at the median with 200,000 couriers (0.26–0.28 against 0.30–0.34 ms), slower at p99 (1.12–2.30 against 0.43–0.67 ms; my guess is garbage collection from the boxed iteration, not measured), and a tie with 2,000,000. The scan walks one array in order (the CPU prefetches it; 1.5–1.7 ns per courier at the median here), while each grid entry is a boxed `Integer` in a hash set followed by a jump into the position array (62–67 ns each). An index has to cut the work by more than its per-item cost.
- **With a 1 km circle** the grid looks at about a third as many couriers (it reads 5 × 5 cells instead of 9 × 9) and was clearly faster than the scan: 0.08–0.09 against 0.30–0.34 ms with 200,000 couriers, 0.92–1.13 against 3.01–3.14 ms with 2,000,000. (One run's scan p99 at 2,000,000 reached 23.51 ms, a single pause; the other six runs were 4.65–9.29 ms.) Real dispatch searches a small area first and widens only if it finds nobody, so the index pays off there.
- **At city scale a scan is not crazy:** for one city with tens of thousands of couriers, a scan is well under a millisecond (200,000 took about 0.3 ms here), and dispatch can scan once per tick rather than once per order. Production systems use geohash or H3 cells (as I know it, Uber built H3) mainly to shard by area and to make "nearby" queries cheap at country scale.
- **The race:** a move is three steps (add to the new cell, write the position, remove from the old cell). If two threads move the same courier at once, one can remove the entry the other just added, and the courier vanishes from the index until its next cell change: dispatch would never offer it orders. Routing every courier's pings to one partition (by courier id, as Kafka keys do) makes the updates one thread's job and removes the race. The extra entries in "any thread" runs are the opposite leftover: a courier listed in two cells.
- **Add before remove:** within one thread, joining the new cell before leaving the old one means a reader may see the courier twice (the query de-duplicates) but never zero times.

## 12. Live tracking
> **In one line:** push status changes and positions over a WebSocket, through a fan-out service that only follows active orders.
>
> **Picture:** a radio that only plays the station for your own order.

- The tracking service subscribes to order events and to the location stream of couriers who carry an active order; it pushes to the customer's open connection (WebSocket, or server-sent events), and to a push notification for big steps when the app is closed (Day 14).
- **Throttle and smooth:** the courier pings every 4 seconds; the map interpolates between points; at most one position message every few seconds per order.
- **Reconnects:** the app reconnects and asks for the current state (status, last position, ETA), then continues with pushes. State must be readable, not only streamed.
- **Polling fallback:** if WebSockets are blocked, poll every 10 seconds; §4 showed the message count is similar, so this is a safe fallback, not a disaster.

## 13. Restaurants, menus and payments
> **In one line:** menus are cached reads; restaurant availability is a fast switch; money follows Day 17.
>
> **Picture:** a printed menu at the door, a "closed" sign the owner can flip, and a till that charges once.

- **Restaurant list for an address:** precompute delivery zones (a polygon or a set of cells per restaurant); the list is a cell lookup plus filters (open, not paused, ETA under a limit), cached per area for a minute.
- **Menus:** cached at the edge; an item marked unavailable invalidates the cache entry; the order step re-checks availability and price (like the hotel hold re-check in Day 42).
- **Restaurant tablet:** orders reach the kitchen through a long-lived connection with acknowledgements, plus a phone call or SMS fallback if the tablet doesn't acknowledge in a minute or two (as I know it, common).
- **Payments:** authorize at checkout, capture when the order is accepted or delivered, refund on cancellation; idempotency keys everywhere (Day 17).
- **Courier payouts:** one row per order with a UNIQUE key (§6); paid in batches.

## 14. Failures
> **In one line:** what breaks at dinner time and what the system does.
>
> **Picture:** the operations room on a rainy Friday evening.

- **Rain or a cricket final (demand spike):** surge fees, longer promised times, pausing far-away restaurants, widening the dispatch radius; protect the order path with rate limits (Day 7).
- **Location service shard down:** dispatch for that city uses positions that are seconds old, then falls back to "last known + offers to many couriers"; orders keep flowing.
- **Dispatch down:** orders queue; a standby dispatcher takes over the city (one leader per city via a lease, Day 19); orders are not lost because they live in the order database.
- **Restaurant tablet offline:** no acknowledgement → phone call, then auto-cancel with a refund after a few minutes.
- **Courier app offline mid-delivery:** the last position stays; support can call; "delivered" may arrive late, and the state machine accepts it.
- **Duplicate and late events:** the state machine and the UNIQUE keys (§8).
- **Event stream lagging:** tracking and notifications fall behind; the order truth is still right; alert on consumer lag.

## 15. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs use.
>
> **Picture:** the toolbox.

| Built-in | What it does inside | Cost / caveat |
|---|---|---|
| `enum S { ... }` with `ordinal()` | a fixed set of constants, each with its position number | `ordinal()` gives the step order; don't store it in a database (reordering the enum changes it) |
| `record Event(...)` | a small immutable class with fields, `equals` and `hashCode` written for you | fields are final |
| `AtomicLongArray` | a `long[]` whose elements are read and written atomically (with memory visibility between threads) | one atomic `get`/`set` per element; packing x and y into one long keeps them consistent |
| `ConcurrentHashMap.newKeySet()` | a thread-safe set backed by a `ConcurrentHashMap` | boxed `Integer`s; iteration is weakly consistent (may or may not show concurrent changes) |
| `computeIfAbsent` | creates a cell's set atomically the first time it's needed | the function must be quick and must not touch the same map |
| `LongAdder` | a counter split into cells per thread, summed on read | fast for many writers; `sum()` is not a snapshot |
| `AtomicBoolean` | a shared stop flag | volatile semantics: other threads see the change |
| `SplittableRandom` | a fast random generator per thread | not shared between threads |
| `Random(seed)`, `nextGaussian()` | the same seed gives the same sequence; `nextGaussian` gives a bell-curve number | used so every run prints the same numbers |
| `-Math.log(1 - u) / rate` | an exponential gap between arrivals (a Poisson process) | `1 - u` avoids `log(0)` |
| `Math.exp(gaussian × 0.2)` | a log-normal factor: usually near 1, sometimes much more | travel times are skewed to the late side |

## 16. Common mistakes
> **In one line:** the bugs that cost delivery platforms money and customers.
>
> **Picture:** the complaints desk.

1. **Last write wins on order status** (§8): backwards moves and lost deliveries.
2. **Paying on every "delivered" event** instead of once per order.
3. **Oldest order first, nearest courier** as the whole dispatch policy (§9).
4. **Cheapest pairs first without an age bonus**: starving far-away orders.
5. **Assigning couriers the moment an order is placed**: couriers stand at counters (§9).
6. **Promising the average time**: late half the time (§10).
7. **One global buffer for all restaurants**: chaotic kitchens late, calm ones over-padded.
8. **Writing every location ping into the order database.**
9. **An index nobody measured** against a plain scan (§11).
10. **Letting several workers update the same courier's position** without partitioning (§11).
11. **No fallback when the restaurant tablet is offline.**
12. **One dispatcher for the whole country** instead of one per city or zone.

## 17. Every-corner checklist
> **In one line:** tick these before the design review ends.
>
> **Picture:** the dispatcher's pre-dinner checklist.

- [ ] Order statuses as a state machine; conditional updates; forward only.
- [ ] Event ids from senders; dedupe per order; UNIQUE payout per order.
- [ ] Cancellation decided by the order service against the current status.
- [ ] Latest courier positions in memory, per city; history batched to cheap storage.
- [ ] Pings partitioned by courier id; add-before-remove in the index.
- [ ] Dispatch per city: global matching every few seconds, with an age bonus; assign close to food-ready time.
- [ ] ETA: per-restaurant prep model, per-city travel model, promise from a percentile, shown as a range, re-estimated at each step.
- [ ] Tracking by push with reconnect-and-read; polling fallback.
- [ ] Menus cached; availability and price re-checked at order time.
- [ ] Payments idempotent; authorize, capture, refund (Day 17).
- [ ] Rain and peak plan: surge, wider radius, paused far restaurants.

## 18. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How do you assign couriers?** Per city, every few seconds: score waiting orders against idle couriers nearby (pickup time, courier wait, order age) and match all pairs together; send offers; re-pool declined orders.
2. **Why not the nearest courier for each order as it comes in?** Under load the oldest orders pull far-away couriers across town; the simulation's average took 58.8–76.9 minutes where global matching with an age bonus took 21.9–24.3.
3. **When should a courier be assigned?** When their arrival would match the food being ready; earlier means waiting at the counter.
4. **How do you compute the ETA at checkout?** Predicted prep time for that restaurant + ride time for that distance and hour + handoff; promise a percentile (say the 80th–90th), shown as a range.
5. **How do you track the courier live?** Pings every few seconds into an in-memory store; a tracking service pushes positions of active orders over WebSockets.
6. **How do you handle duplicate and out-of-order events?** Event ids for dedupe; a forward-only state machine; UNIQUE keys on side effects like payouts.
7. **How do you find nearby couriers?** A grid, geohash or H3 index per city, searching a small radius first; measure it against a scan.
8. **How do you shard?** By city (or zone): orders, couriers, dispatch and indexes all live there.
9. **What's strongly consistent and what isn't?** Order status, payments and payouts are; positions, ETAs, menus and tracking can be seconds old.
10. **How do you handle the dinner peak?** Capacity per city sized for the peak hour; surge pricing and longer promises; pause restaurants far from couriers.
11. **What if the customer cancels while the courier is at the restaurant?** The order service decides with a conditional update; if it's before pickup, cancel and pay the courier for the trip; after pickup, refuse.
12. **How do you batch two orders on one courier?** Same restaurant (or close restaurants), similar ready times, customers in the same direction; accept if neither order gets later than its promise.

## 19. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the operations channel on a Friday night.

1. **"Customers see 'preparing' after 'out for delivery'."** Last-write-wins somewhere (a consumer or the app); apply the state machine on the server and make the app ignore older versions.
2. **"Couriers complain they wait 10 minutes at restaurants."** Assigning too early or prep times underestimated; assign closer to the predicted ready time and relearn prep per restaurant.
3. **"Some orders wait an hour for a courier while others get one at once."** Cheapest-first matching without an age bonus; add it (§9).
4. **"A courier was paid twice for one order."** Duplicate "delivered" event and no UNIQUE payout key; add it, reconcile, recover.
5. **"An idle courier gets no offers for an hour."** Missing from the location index (a race or a lost update); partition pings by courier, and rebuild the index from the latest positions periodically.
6. **"Promised 30 minutes, delivered in 45, for one restaurant chain."** The ETA pad is global; learn prep per restaurant (§10).
7. **"Rain started and dispatch latency jumped to a minute."** Order spike, wider search radius and a slow index; cap the radius, shed far restaurants, scale the city's dispatcher.

## 20. Practice tasks
> **In one line:** estimates, designs and code for the same system.
>
> **Picture:** three drills at the training kitchen.

**Practice set:** [Day 43 practice problems](day-43-practice-problems.md): A1–A3 estimates (couriers a city needs, location storage, tracking connections), B1–B3 designs (restaurant onboarding with delivery zones, stacking two orders on one courier, scheduled orders), C1–C6 Java (the order state machine, dispatch with an age bonus, the ETA percentile per restaurant, grid cells for a radius, delivery-zone lookup, a stacking check).

## 21. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the dispatcher's screen.

- Shard by city; one dispatcher per city or zone.
- Order status = forward-only state machine + event-id dedupe + UNIQUE payout.
- Dispatch: global matching every few seconds, with an age bonus; assign near food-ready time.
- ETA promise = per-restaurant percentile, not the average (the average is late about half the time).
- Locations: latest in memory, history batched; partition pings by courier; small search radius first.
- Tracking: push over WebSockets, reconnect-and-read, poll as fallback.
