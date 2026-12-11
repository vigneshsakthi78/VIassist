# System Design Day 92: Shopping Cart and Checkout, like Amazon, Flipkart or Shopify (20,000,000 daily users fill 5,000,000 carts and place 600,000 orders a day, only 21 a second at the peak, so the hard part is correctness, not volume; in a seeded run, checking stock when checkout starts and decrementing it blindly at payment sold 2,031 of 1,000 units; retries without an idempotency key made 4,126 duplicate orders in 100,000 checkouts; checkout steps without a saga log stranded 285 stock holds and Rs 493,158 of authorised money; 22% of carts had a different total at payment than when the items were added)

**Goal:**
- Design the **cart and checkout** of an online shop: add items to a cart that survives across devices and days, show the right price, and turn the cart into exactly one paid order without selling stock you don't have.
- Know the trade-offs: holding stock when checkout starts against taking it at payment; how long a hold lasts; idempotency keys and where they're stored; a saga with compensation against a distributed transaction; the cart's saved price against the live price; a guest cart against a logged-in one.
- Ready for: "Design Amazon's shopping cart", "Design a checkout system", "How do you avoid overselling in a flash sale?", "What happens if the user presses Pay twice?", "How do you keep inventory, payment and orders consistent without a distributed transaction?", "The price changed while the item was in the cart; what do you charge?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real shop, payment gateway or database was involved: traffic, behaviour and failure rates are assumptions fed to arithmetic or seeded simulations. What I say about real products (Amazon, Flipkart, Shopify, Stripe, Razorpay, DynamoDB, Redis, PostgreSQL, Kafka, Temporal) is as I know it.
- `CheckoutEstimates` and `CheckoutSim` print the same output every run: the same md5 on 6 runs (`2ab5dee8` and `354e922d`), and the pasted outputs are a 7th.
- `CheckoutBench` times selling 20,000,000 units of one item from 8 threads, four ways, plus idempotency-key checks; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Every run checks itself: the three safe ways must sell exactly 20,000,000 and leave 0, and the key map must answer exactly 400,000 repeats.
- **The simulations (`CheckoutSim`, seed 92):**
  - **A, one hot item:** 1,000 units; 10,000 shoppers whose arrival times are exponential with a mean of 10 minutes after the sale opens. Each fills the checkout form for 30 s plus an exponential time with a mean of 90 s (at most 15 minutes); 25% abandon at a random moment while filling it, without telling us; payment takes 2 s and 3% are declined (a declined shopper's unit goes back at once). A shopper who finds the item sold out when starting checkout is turned away. Five strategies: check the stock at the start and decrement it at payment with no condition; decrement at payment only if a unit is left; take a hold at the start that expires after 2, 10 or 30 minutes.
  - **B, retries:** 100,000 checkouts, up to 4 tries each. A try's request is lost 2% of the time (the server never sees it), its response 3% (the server did the work, the client times out), and 1% of tries crash the server right after it commits the order. The same random draws are replayed for four ways of handling it.
  - **C, the saga:** 50,000 checkouts through reserve stock → authorise payment → create order → confirm. The first three fail 2%, 5% and 0.5% of the time; after each of the first three steps the orchestrator crashes 0.2% of the time. Amounts are Rs 200 to Rs 5,000.
  - **D, prices:** 2,000 products, each repriced as a Poisson process about every 20 days by a factor between 0.7 and 1.3. 100,000 carts of 1 to 5 items, added on a random day in a 30-day month and paid an exponential time later with a mean of 2 days.
- **What I changed after a run:**
  - Part A first had all shoppers arrive in the first 10 minutes; with nobody arriving later, 10-minute and 30-minute holds gave identical results (every unit that came back from an abandoned hold went unsold). Arrivals now fall off exponentially, which is closer to a real sale and makes the hold length matter.
  - Part B first let a crash after creating the order matter only for the "key saved separately" way. A crash does the same harm without a key (the client retries and a second order is made), so it now applies to every way, and for the atomic way the crash rolls back the order and its key together. Duplicates without a key went from 3,042 to 4,126.
  - `CheckoutEstimates`' line about saved carts first said "kept 90 days" while the arithmetic multiplied by 3 replicas; the label now says what is computed. The md5s above are from after these changes.
- **What the runs showed:**
  - **Sizing:** 5,000,000 carts and 20,000,000 cart writes a day (694 a second at the peak), 600,000 orders (20.8 a second at the peak), 9.2 TB of orders over 7 years with 3 replicas. A sale is the exception: 200,000 shoppers for 5,000 units in 2 minutes is 1,667 attempts a second on one stock row that takes 200 a second.
  - **A:** with no condition on the decrement, 2,031 units were sold of 1,000 (1,031 oversold); with a conditional decrement nothing was oversold but 1,031 shoppers learned it was sold out only after filling the form. A 2-minute hold left 482 such shoppers (forms take longer than 2 minutes) and a 10-minute hold 5; a 30-minute hold turned away 8,686 shoppers, every one of them while units sat in the holds of shoppers who had left (up to 266 units), and left 44 units unsold.
  - **B:** no key: 4,126 duplicate orders (double charges) in 100,000 checkouts; a new key on every try: the same 4,126; one key per checkout saved after the order: 1,048; key and order saved in one transaction: 0.
  - **C:** with no compensation, 3,032 stock holds were stranded and Rs 1,096,380 stayed authorised without an order; compensating failures in memory left the 285 checkouts whose orchestrator crashed (Rs 493,158 held, 89 orders stuck as pending); a saga log with recovery left 0 and finished 89 orders forward.
  - **D:** 21,957 of 100,000 carts (22.0%) had a different total at payment. Charging the cart's saved prices undercharged Rs 10,148,605 and overcharged Rs 9,669,878; charging live prices silently surprised 11,080 customers; showing the change at review needs 22.0 notices per 100 checkouts.
  - **Timed (8 threads, million sales a second):** a `synchronized` check-and-decrement 4.3–7.8, an `AtomicInteger` compare-and-set loop 27.3–32.9, 16 stock stripes 32.3–138.1; read-then-write without a lock ran at 33.8–41.9 and sold 91–123 million units of 20 million. `ConcurrentHashMap.putIfAbsent` checked 29.0–65.2 million idempotency keys a second.
- It builds on Day 7 (rate limiting), Day 17 (payment system), Day 27 (ticket booking), Day 38 (distributed locks), Day 49 (distributed cache), Day 50 (flash sale), Day 53 (workflow orchestration), Day 88 (digital wallet), Day 89 (coupons and promotions) and Day 90 (virtual waiting room).

---

## 1. The problem
> **In one line:** a cart is easy to store; the hard part is turning it into exactly one paid order, at the right price, without selling stock that isn't there.
>
> **Picture:** a supermarket trolley that follows you home and back, a checkout counter where the cashier must not sell the last pack twice, and a card machine that must not charge you twice when the receipt printer jams.

- **What shoppers do:** add, change and remove items; come back days later on another device; log in after filling a guest cart; apply a coupon; pick an address and delivery slot; pay; get one order confirmation.
- **What makes it hard:**
  - **Stock is shared:** thousands of shoppers want the same last units, and the stock check and the sale happen minutes apart (the form takes time).
  - **Networks fail in the middle:** a timeout doesn't say whether the order was made, so clients retry; without care each retry is a new order and a new charge.
  - **Several services must agree:** inventory, payments and orders are separate systems with separate databases; a crash between steps leaves one done and another not.
  - **Prices move:** an item sits in a cart for days while the price, the stock and the coupons change.
- **Out of scope today:** the payment gateway's internals (Day 17), search and recommendations (Days 18 and 55), the coupon engine (Day 89), the waiting room in front of a sale (Day 90), warehouse fulfilment and delivery tracking (Day 84).

## 2. Key definitions
> **In one line:** cart, SKU, available and reserved stock, hold (reservation) with a TTL, oversell, idempotency key, saga and compensation, authorise and capture, price snapshot.
>
> **Picture:** the labels on the supermarket's shelves and tills.

- **Cart:** a list of `(SKU, quantity)` lines owned by a user or a guest id, with the prices last shown. It's a wish list, not a promise: nothing is held for it.
- **SKU (stock keeping unit):** one sellable variant, for example "this shirt, blue, size M".
- **On hand, reserved, available:** units in the warehouse; units promised to checkouts in progress; available = on hand − reserved, which is what the product page may sell.
- **Hold (reservation):** a temporary claim on units for one checkout, with a **TTL** (time to live) after which it expires by itself if the shopper never pays.
- **Oversell:** selling more units than exist; the shop must cancel orders and apologise.
- **Conditional decrement:** "subtract 1 only if at least 1 is left" as one atomic step, for example `UPDATE stock SET available = available - 1 WHERE sku = ? AND available >= 1`, then check that one row changed.
- **Idempotency key:** a unique id the client makes once per checkout and sends with every retry; the server stores it with the result, so a repeat returns the first result instead of doing the work again.
- **Saga:** a long operation split into local steps, each with a **compensation** (an undo, such as releasing a hold or voiding an authorisation) that runs if a later step fails.
- **Authorise and capture:** a card payment first **authorises** (the bank holds the money) and later **captures** (takes it); an authorisation can be **voided**.
- **Price snapshot:** the price saved in the cart line when it was added, used to show the cart and to detect a change at checkout.

## 3. Step 1: requirements
> **In one line:** carts that never lose an item, a checkout that makes exactly one order per payment, no oversell, honest prices, and the shop stays up on sale day.
>
> **Picture:** the shop owner's promises on the wall.

- **Functional:**
  - Cart: add, update quantity, remove, view; works for guests; merges into the user's cart on login; survives across devices for weeks.
  - Show price, stock status ("only 3 left"), delivery estimate and coupons in the cart.
  - Checkout: address, delivery slot, payment method, review (with any price or stock change shown), pay, confirmation.
  - Order history and cancellation; stock returns on cancellation.
- **Non-functional:**
  - **Availability:** the cart must always accept an add (a lost add is a lost sale); checkout may refuse cleanly, never half-succeed.
  - **Correctness:** no oversell; one order and one charge per checkout, whatever retries happen; the amount charged is the amount shown on the review page.
  - **Latency:** cart reads under 50 ms; the Pay button answers within a few seconds.
  - **Scale:** 694 cart writes and 21 orders a second at a normal peak (section 4); on sale day thousands of attempts a second on one SKU.

## 4. Step 2: estimates
> **In one line:** carts and orders are small numbers for a database; one hot SKU on sale day is the only real throughput problem.
>
> **Picture:** the back of the envelope.

```java
public class CheckoutEstimates {                                                // System Design Day 92: sizing a shopping cart and checkout service (all inputs are assumptions)
    static void line(String what, String value) { System.out.printf("%-74s %s%n", what, value); }
    public static void main(String[] args) {
        double dau = 20e6, cartShare = 0.25, cartWrites = 4, readsPerWrite = 3, orderShare = 0.03, itemsPerOrder = 2.5, peakHour = 3;
        System.out.println("== Carts ==");
        double carts = dau * cartShare, writes = carts * cartWrites, reads = writes * readsPerWrite;
        line(String.format("carts touched a day (%,.0f daily users x %.0f%%)", dau, cartShare * 100), String.format("%,.0f", carts));
        line(String.format("cart writes a day (%.0f each: add, change, remove)", cartWrites), String.format("%,.0f (%,.0f a second on average, %,.0f at a %.0fx peak)", writes, writes / 86_400, writes / 86_400 * peakHour, peakHour));
        line(String.format("cart reads (%.0f per write: badge, cart page, checkout)", readsPerWrite), String.format("%,.0f a second at the peak", reads / 86_400 * peakHour));
        double cartBytes = 1_000, saved = 0.30;
        line(String.format("saved carts: %.0f%% of daily users, %,.0f B each, x3 replicas", saved * 100, cartBytes), String.format("%.1f GB (one key-value item per cart)", dau * saved * cartBytes / 1e9 * 3));
        System.out.println("\n== Orders ==");
        double orders = dau * orderShare, orderBytes = 2_000, years = 7, replicas = 3;
        line(String.format("orders a day (%.0f%% of daily users), items a day (%.1f an order)", orderShare * 100, itemsPerOrder), String.format("%,.0f orders, %,.0f items", orders, orders * itemsPerOrder));
        line(String.format("orders a second: average, and peak at %.0fx", peakHour), String.format("%.1f average, %.1f peak", orders / 86_400, orders / 86_400 * peakHour));
        line(String.format("order rows a year (%,.0f B with items and addresses), kept %.0f years, x%.0f", orderBytes, years, replicas), String.format("%.0f GB a year, %.1f TB in all", orders * 365 * orderBytes / 1e9, orders * 365 * orderBytes * years * replicas / 1e12));
        double stepsPerOrder = 6;                                               // reserve, price, tax, authorise, create order, publish
        line(String.format("internal calls at the peak (%.0f service calls an order)", stepsPerOrder), String.format("%.0f a second", orders / 86_400 * peakHour * stepsPerOrder));
        System.out.println("\n== Sale day: one hot item ==");
        double tryers = 200_000, window = 120, units = 5_000;
        line(String.format("%,.0f shoppers press Buy for %,.0f units in the first %.0f s", tryers, units, window), String.format("%,.0f attempts a second, %.0f per unit", tryers / window, tryers / units));
        double txnMs = 5;
        line(String.format("one stock row, %.0f ms a locked transaction", txnMs), String.format("%.0f a second at most: the queue grows %,.0f a second", 1000 / txnMs, tryers / window - 1000 / txnMs));
        double stripes = 20;
        line(String.format("stock split into %.0f rows (%.0f units each)", stripes, units / stripes), String.format("%,.0f a second at most", stripes * 1000 / txnMs));
        line("an in-memory atomic counter in front (section 12 measures it)", "millions a second: the database sees only the winners");
        System.out.println("\n== Inventory and holds ==");
        double skus = 10e6, warehouses = 8, rowBytes = 120;
        line(String.format("stock rows: %,.0f SKUs x %.0f warehouses x %.0f B", skus, warehouses, rowBytes), String.format("%.1f GB", skus * warehouses * rowBytes / 1e9));
        double holdMin = 10, checkoutsPerSec = orders / 86_400 * peakHour / 0.5;   // half of started checkouts finish
        line(String.format("open holds at the peak: %.1f checkouts started a second x %.0f min", checkoutsPerSec, holdMin), String.format("%,.0f holds (tiny), but on a hot item they hide stock", checkoutsPerSec * holdMin * 60));
    }
}
```

Real output (JDK 21):

```text
== Carts ==
carts touched a day (20,000,000 daily users x 25%)                         5,000,000
cart writes a day (4 each: add, change, remove)                            20,000,000 (231 a second on average, 694 at a 3x peak)
cart reads (3 per write: badge, cart page, checkout)                       2,083 a second at the peak
saved carts: 30% of daily users, 1,000 B each, x3 replicas                 18.0 GB (one key-value item per cart)

== Orders ==
orders a day (3% of daily users), items a day (2.5 an order)               600,000 orders, 1,500,000 items
orders a second: average, and peak at 3x                                   6.9 average, 20.8 peak
order rows a year (2,000 B with items and addresses), kept 7 years, x3     438 GB a year, 9.2 TB in all
internal calls at the peak (6 service calls an order)                      125 a second

== Sale day: one hot item ==
200,000 shoppers press Buy for 5,000 units in the first 120 s              1,667 attempts a second, 40 per unit
one stock row, 5 ms a locked transaction                                   200 a second at most: the queue grows 1,467 a second
stock split into 20 rows (250 units each)                                  4,000 a second at most
an in-memory atomic counter in front (section 12 measures it)              millions a second: the database sees only the winners

== Inventory and holds ==
stock rows: 10,000,000 SKUs x 8 warehouses x 120 B                         9.6 GB
open holds at the peak: 41.7 checkouts started a second x 10 min           25,000 holds (tiny), but on a hot item they hide stock
```

- **Normal days are small:** 694 cart writes and 21 orders a second fit on a handful of machines. Design for correctness and availability, not throughput.
- **Carts are a key-value problem:** 18 GB of saved carts, read and written by cart id; a key-value store (DynamoDB, Cassandra, Redis with persistence) fits better than joins in a relational database.
- **Orders are a relational problem:** they need transactions, constraints and history for 7 years; 9.2 TB over that time is fine for a sharded relational database.
- **The sale is the exception:** 1,667 attempts a second on one row that takes about 200 a second means a queue that grows by 1,467 every second. Fixes: split the stock into rows (4,000 a second with 20), sell from an atomic in-memory counter and write only the winners, or put a waiting room in front (Day 90).

## 5. Step 3: the API
> **In one line:** cart CRUD keyed by cart id; checkout as a session that ends in one idempotent "place order" call.
>
> **Picture:** the trolley's handle and the till's buttons.

- `GET /v1/cart` → `{cartId, lines: [{sku, qty, priceShown, available}], subtotal, version}`.
- `PUT /v1/cart/lines/{sku}` `{qty, expectedVersion}` → the new cart; `qty = 0` removes the line. `expectedVersion` makes two tabs editing the same cart detect each other (optimistic concurrency).
- `POST /v1/cart/merge` `{guestCartId}` after login: merge the guest cart into the user's cart (section 9).
- `POST /v1/checkout` `{cartId}` → `{checkoutId, lines with live prices, priceChanges: […], stockProblems: […], total, expiresAt}`: freezes a copy of the cart and, for scarce items, takes holds.
- `POST /v1/checkout/{checkoutId}/place-order` with header `Idempotency-Key: <uuid made once by the client>` and `{paymentMethod, address, expectedTotal}` → `201 {orderId, status}`; a repeat with the same key returns the same answer; a different body with the same key returns `422`; `expectedTotal` not matching the server's total returns `409` so the client shows the new price.
- `GET /v1/orders/{orderId}` and `GET /v1/orders?idempotencyKey=…`: how a client that never got an answer finds out what happened.

## 6. Step 4: the data model
> **In one line:** carts in a key-value store; stock, holds, orders and idempotency keys in a transactional database; an outbox for events.
>
> **Picture:** the trolley park, the stockroom ledger and the till roll.

- **`carts`** (key-value): key `user:<id>` or `guest:<id>` → `{lines: [{sku, qty, priceShown, addedAt}], version, updatedAt}`, with a TTL (for example 30 days for guests, longer for users).
- **`stock`** (relational, sharded by SKU): `(sku, warehouse) → on_hand, reserved, version`; a check constraint `reserved <= on_hand`.
- **`holds`:** `(hold_id, sku, warehouse, qty, checkout_id, expires_at, status)`; an index on `expires_at` for the sweeper that releases expired holds.
- **`orders`** and **`order_lines`:** `(order_id, user_id, status, total, currency, idempotency_key UNIQUE, created_at)` and `(order_id, sku, qty, unit_price)`. The unique key on `idempotency_key` is what makes "place order" safe to repeat.
- **`saga_log`:** `(checkout_id, step, state, updated_at)`: which steps are done and which compensations are owed.
- **`outbox`:** events (`OrderPlaced`, `StockReleased`) written in the same transaction as the change and published to Kafka by a relay, so an event is never lost or sent for a change that rolled back.

## 7. Step 5: the high-level design
> **In one line:** a cart service on a key-value store; a checkout orchestrator that reserves stock, prices, authorises, creates the order and confirms, with a saga log; inventory, pricing, payment and order services behind it; events through an outbox.
>
> **Picture:** the trolley, the cashier who runs the checklist, and the stockroom, price list and card machine she calls.

- **Cart service:** stateless; reads and writes carts by id; enriches lines with live price and availability from caches when showing the cart (a read, never a hold).
- **Checkout orchestrator:** the only place that changes several services for one order. For each checkout it writes the saga log, then calls in order:
  1. **Inventory:** take holds (conditional decrement of available) for each line.
  2. **Pricing and promotions:** compute the final total from live prices, coupons, tax and shipping; compare with the shopper's `expectedTotal`.
  3. **Payment:** authorise the amount with the gateway, passing the same idempotency key.
  4. **Orders:** insert the order with the idempotency key (unique), and an `OrderPlaced` outbox row in the same transaction.
  5. **Confirm:** turn the holds into sales and capture the payment (or capture at shipping).
- **Inventory service:** owns stock and holds; a sweeper releases expired holds; for hot SKUs an in-memory counter in front (section 12).
- **Recovery worker:** scans the saga log for checkouts stuck in the middle and either finishes them forward (if the order exists) or runs the compensations backwards.
- **Events:** order placed → email, fulfilment, analytics, cart cleared.

## 8. Deep dive: holding stock, and for how long
> **In one line:** decrement only if a unit is left, as one atomic step; hold scarce stock at checkout for about as long as the form takes, and no longer.
>
> **Picture:** the cashier puts the last pack under the counter while you find your wallet, but not for half an hour.

```java
import java.util.*;

public class CheckoutSim {                                                      // System Design Day 92: seeded simulations of a cart and checkout service (seed 92)
    static final int SEED = 92;

    // ---------- A: one hot item, 1,000 units, 10,000 shoppers, arrivals falling off exponentially (mean 10 minutes after the sale opens) ----------
    record Shopper(double arrive, double form, boolean abandons, double leaveAt, boolean declined) {}
    static List<Shopper> shoppers(Random r) {
        List<Shopper> s = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            double a = -600 * Math.log(1 - r.nextDouble()), f = Math.min(900, 30 + -90 * Math.log(1 - r.nextDouble()));
            boolean ab = r.nextDouble() < 0.25; double leave = a + r.nextDouble() * f; boolean dec = r.nextDouble() < 0.03;
            s.add(new Shopper(a, f, ab, leave, dec));
        }
        return s;
    }
    static final int ARRIVE = 0, LEAVE = 1, PAY = 2, EXPIRE = 3;
    record Ev(double t, int type, int who, long seq) {}
    // mode 0: check at start, blind decrement when paid; 1: conditional decrement when paid; 2: hold at start for ttl seconds
    static String partA(List<Shopper> s, int mode, double ttl) {
        final int UNITS = 1_000; int stock = UNITS, sold = 0, away = 0, afterForm = 0, awayWhileGhosts = 0, ghostHeld = 0, peakGhost = 0, declined = 0;
        PriorityQueue<Ev> q = new PriorityQueue<>(Comparator.comparingDouble(Ev::t).thenComparingLong(Ev::seq)); long seq = 0;
        for (int i = 0; i < s.size(); i++) q.add(new Ev(s.get(i).arrive(), ARRIVE, i, seq++));
        boolean[] holding = new boolean[s.size()], left = new boolean[s.size()];
        while (!q.isEmpty()) {
            Ev e = q.poll(); Shopper sh = s.get(e.who());
            switch (e.type()) {
                case ARRIVE -> {
                    if (stock <= 0) { away++; if (ghostHeld > 0) awayWhileGhosts++; continue; }
                    if (mode == 2) { stock--; holding[e.who()] = true; q.add(new Ev(e.t() + ttl, EXPIRE, e.who(), seq++)); }
                    q.add(sh.abandons() ? new Ev(sh.leaveAt(), LEAVE, e.who(), seq++) : new Ev(e.t() + sh.form() + 2, PAY, e.who(), seq++));
                }
                case LEAVE -> { left[e.who()] = true; if (holding[e.who()]) { ghostHeld++; peakGhost = Math.max(peakGhost, ghostHeld); } }
                case EXPIRE -> { if (holding[e.who()]) { holding[e.who()] = false; stock++; if (left[e.who()]) ghostHeld--; } }
                case PAY -> {
                    if (sh.declined()) { declined++; if (holding[e.who()]) { holding[e.who()] = false; stock++; } continue; }   // declined: give the unit back at once
                    if (mode == 0) { stock--; sold++; }                                   // the stock was checked minutes ago; decrement anyway
                    else if (holding[e.who()]) { holding[e.who()] = false; sold++; }      // the hold is still valid: it becomes the sale
                    else if (stock > 0) { stock--; sold++; }                              // no hold (mode 1, or it expired): take one if any is left
                    else afterForm++;
                }
            }
        }
        String name = mode == 0 ? "check at start, decrement at payment " : mode == 1 ? "conditional decrement at payment      " : String.format("hold at start for %2.0f min               ", ttl / 60);
        return String.format("  %s sold %,5d, oversold %,4d, turned away %,5d, sold out after filling the form %,4d, turned away while units sat in holds of shoppers who had left %,5d (peak %,3d such units), unsold %,3d",
            name, sold, Math.max(0, sold - UNITS), away, afterForm, awayWhileGhosts, peakGhost, Math.max(0, stock));
    }

    // ---------- B: retries and idempotency keys ----------
    static String partB(Random r) {
        int N = 100_000, TRIES = 4; boolean[][] reqLost = new boolean[N][TRIES], respLost = new boolean[N][TRIES], crash = new boolean[N][TRIES];
        for (int i = 0; i < N; i++) for (int k = 0; k < TRIES; k++) { reqLost[i][k] = r.nextDouble() < 0.02; respLost[i][k] = r.nextDouble() < 0.03; crash[i][k] = r.nextDouble() < 0.01; }
        StringBuilder out = new StringBuilder();
        String[] names = {"no idempotency key                     ", "a new key on every attempt             ", "one key per checkout, saved separately ", "one key per checkout, saved atomically "};
        for (int mode = 0; mode < 4; mode++) {
            int orders = 0, dupes = 0, gaveUpWithOrder = 0, gaveUpNoOrder = 0;
            for (int i = 0; i < N; i++) {
                int made = 0; boolean keySaved = false, confirmed = false;
                for (int k = 0; k < TRIES && !confirmed; k++) {
                    if (reqLost[i][k]) continue;                                    // the request never reached the server; the client times out and retries
                    if (mode >= 2 && keySaved) { if (!respLost[i][k]) confirmed = true; continue; }   // the key is known: return the first order, don't create another
                    if (mode == 3 && crash[i][k]) continue;                         // order and key are one transaction: the crash rolls both back, the client retries
                    made++;                                                         // the server creates an order and charges
                    if (crash[i][k]) continue;                                      // it crashed after committing the order (and before saving the key): the client sees a 500 and retries
                    if (mode >= 2) keySaved = true;
                    if (!respLost[i][k]) confirmed = true;
                }
                orders += made; dupes += Math.max(0, made - 1);
                if (!confirmed) { if (made > 0) gaveUpWithOrder++; else gaveUpNoOrder++; }
            }
            out.append(String.format("  %s orders %,7d, duplicate orders (double charges) %,5d; no answer after %d tries: %,3d with an order, %,2d without%n", names[mode], orders, dupes, TRIES, gaveUpWithOrder, gaveUpNoOrder));
        }
        return out.toString();
    }

    // ---------- C: the checkout saga ----------
    static String partC(Random r) {
        int N = 50_000; double[][] u = new double[N][8]; long[] amount = new long[N];
        for (int i = 0; i < N; i++) { for (int k = 0; k < 8; k++) u[i][k] = r.nextDouble(); amount[i] = 200 + r.nextInt(4_801); }
        double[] fail = {0.02, 0.05, 0.005, 0.0}; double CRASH = 0.002;
        String[] names = {"no compensation                        ", "compensate on failure, state in memory ", "saga log + recovery                    "};
        StringBuilder out = new StringBuilder();
        for (int mode = 0; mode < 3; mode++) {
            int done = 0, failed = 0, strandedHolds = 0, heldAuths = 0, pendingOrders = 0, recovered = 0, rolledForward = 0; long heldMoney = 0;
            for (int i = 0; i < N; i++) {
                int step = 0; boolean crashed = false, failedStep = false;              // steps: 0 reserve, 1 authorise, 2 create order, 3 confirm
                for (; step < 4; step++) {
                    if (u[i][2 * step] < fail[step]) { failedStep = true; break; }
                    if (step < 3 && u[i][2 * step + 1] < CRASH) { crashed = true; step++; break; }   // finished this step, then the orchestrator died
                }
                if (!failedStep && !crashed) { done++; continue; }
                int finished = step;                                                     // steps 0 .. finished-1 completed
                if (crashed && mode == 2) {
                    recovered++;
                    if (finished >= 3) { done++; rolledForward++; continue; }           // the order exists: finish confirming it
                    failed++; continue;                                                  // otherwise undo the finished steps from the log
                }
                failed++;
                if (failedStep && mode >= 1) continue;                                   // compensated: release the hold, void the authorisation
                if (finished >= 1 && finished < 4) strandedHolds++;
                if (finished >= 2 && finished < 4) { heldAuths++; heldMoney += amount[i]; }
                if (finished == 3) pendingOrders++;
            }
            out.append(String.format("  %s completed %,6d, failed %,5d, stranded stock holds %,4d, authorisations holding money %,4d (Rs %,9d), orders stuck as pending %,3d%s%n",
                names[mode], done, failed, strandedHolds, heldAuths, heldMoney, pendingOrders, mode == 2 ? String.format("; %d crashed sagas recovered, %d of them finished forward", recovered, rolledForward) : ""));
        }
        return out.toString();
    }

    // ---------- D: prices that change while items sit in carts ----------
    static String partD(Random r) {
        int P = 2_000; List<List<double[]>> changes = new ArrayList<>(); long[] base = new long[P];
        for (int p = 0; p < P; p++) {
            base[p] = 100 + r.nextInt(9_901); List<double[]> c = new ArrayList<>(); long price = base[p];
            for (double t = 0; ; ) { t += -Math.log(1 - r.nextDouble()) / 0.05; if (t > 60) break; price = Math.max(1, Math.round(price * (0.7 + 0.6 * r.nextDouble()))); c.add(new double[]{t, price}); }
            changes.add(c);
        }
        int N = 100_000, stale = 0, liveHigher = 0, notices = 0, notices24 = 0, stale24 = 0; long lost = 0, over = 0, extra = 0, lost24 = 0;
        for (int i = 0; i < N; i++) {
            int items = 1 + r.nextInt(5); double add = r.nextDouble() * 30, pay = Math.min(add + -2 * Math.log(1 - r.nextDouble()), 60);
            long shown = 0, live = 0;
            for (int k = 0; k < items; k++) { int p = r.nextInt(P); shown += priceAt(base[p], changes.get(p), add); live += priceAt(base[p], changes.get(p), pay); }
            if (shown != live) {
                stale++; if (live > shown) lost += live - shown; else over += shown - live;
                if (live > shown) { liveHigher++; extra += live - shown; }
                notices++;
                if (pay - add > 1) notices24++; else { stale24++; if (live > shown) lost24 += live - shown; }
            }
        }
        return String.format("  %,d carts paid on average 2 days after the last add; %,d (%.1f%%) had a different total at payment than in the cart%n", N, stale, 100.0 * stale / N)
             + String.format("  charge the cart's saved prices: %,d stale charges, Rs %,d under the live price (lost) and Rs %,d over it (customers overpaid)%n", stale, lost, over)
             + String.format("  charge live prices silently:    %,d customers charged more than the cart showed, Rs %,d in all%n", liveHigher, extra)
             + String.format("  reprice at review and show it:  %,d \"price changed\" notices (%.1f per 100 checkouts), no surprise charges%n", notices, 100.0 * notices / N)
             + String.format("  keep cart prices for 24 h:      %,d notices (carts older than a day whose total changed), %,d stale charges inside the day, Rs %,d under the live price%n", notices24, stale24, lost24);
    }
    static long priceAt(long base, List<double[]> c, double t) { long p = base; for (double[] x : c) { if (x[0] > t) break; p = (long) x[1]; } return p; }

    public static void main(String[] args) {
        Random r = new Random(SEED);
        System.out.println("== A: one hot item, 1,000 units, 10,000 shoppers arriving on average 10 minutes after the sale opens (63% in the first 10 minutes); 25% abandon checkout without telling us, 3% are declined ==");
        List<Shopper> s = shoppers(r);
        System.out.println(partA(s, 0, 0)); System.out.println(partA(s, 1, 0));
        for (double ttl : new double[]{120, 600, 1800}) System.out.println(partA(s, 2, ttl));
        System.out.println("\n== B: 100,000 checkouts; 2% of requests lost, 3% of responses lost, 1% of attempts crash the server right after it creates the order; up to 4 tries ==");
        System.out.print(partB(r));
        System.out.println("\n== C: 50,000 checkouts through reserve -> authorise -> create order -> confirm; 2% / 5% / 0.5% step failures, 0.2% orchestrator crashes after a step ==");
        System.out.print(partC(r));
        System.out.println("\n== D: 2,000 products, each repriced about every 20 days by -30% to +30% ==");
        System.out.print(partD(r));
    }
}
```

Real output (JDK 21):

```text
== A: one hot item, 1,000 units, 10,000 shoppers arriving on average 10 minutes after the sale opens (63% in the first 10 minutes); 25% abandon checkout without telling us, 3% are declined ==
  check at start, decrement at payment  sold 2,031, oversold 1,031, turned away 7,215, sold out after filling the form    0, turned away while units sat in holds of shoppers who had left     0 (peak   0 such units), unsold   0
  conditional decrement at payment       sold 1,000, oversold    0, turned away 7,215, sold out after filling the form 1,031, turned away while units sat in holds of shoppers who had left     0 (peak   0 such units), unsold   0
  hold at start for  2 min                sold 1,000, oversold    0, turned away 7,944, sold out after filling the form  482, turned away while units sat in holds of shoppers who had left 6,958 (peak 208 such units), unsold   0
  hold at start for 10 min                sold 1,000, oversold    0, turned away 8,598, sold out after filling the form    5, turned away while units sat in holds of shoppers who had left 8,552 (peak 266 such units), unsold   0
  hold at start for 30 min                sold   956, oversold    0, turned away 8,686, sold out after filling the form    0, turned away while units sat in holds of shoppers who had left 8,686 (peak 266 such units), unsold  44

== B: 100,000 checkouts; 2% of requests lost, 3% of responses lost, 1% of attempts crash the server right after it creates the order; up to 4 tries ==
  no idempotency key                      orders 104,126, duplicate orders (double charges) 4,126; no answer after 4 tries:   1 with an order,  0 without
  a new key on every attempt              orders 104,126, duplicate orders (double charges) 4,126; no answer after 4 tries:   1 with an order,  0 without
  one key per checkout, saved separately  orders 101,048, duplicate orders (double charges) 1,048; no answer after 4 tries:   1 with an order,  0 without
  one key per checkout, saved atomically  orders 100,000, duplicate orders (double charges)     0; no answer after 4 tries:   1 with an order,  0 without

== C: 50,000 checkouts through reserve -> authorise -> create order -> confirm; 2% / 5% / 0.5% step failures, 0.2% orchestrator crashes after a step ==
  no compensation                         completed 45,969, failed 4,031, stranded stock holds 3,032, authorisations holding money  420 (Rs 1,096,380), orders stuck as pending  89
  compensate on failure, state in memory  completed 45,969, failed 4,031, stranded stock holds  285, authorisations holding money  185 (Rs   493,158), orders stuck as pending  89
  saga log + recovery                     completed 46,058, failed 3,942, stranded stock holds    0, authorisations holding money    0 (Rs         0), orders stuck as pending   0; 285 crashed sagas recovered, 89 of them finished forward

== D: 2,000 products, each repriced about every 20 days by -30% to +30% ==
  100,000 carts paid on average 2 days after the last add; 21,957 (22.0%) had a different total at payment than in the cart
  charge the cart's saved prices: 21,957 stale charges, Rs 10,148,605 under the live price (lost) and Rs 9,669,878 over it (customers overpaid)
  charge live prices silently:    11,080 customers charged more than the cart showed, Rs 10,148,605 in all
  reprice at review and show it:  21,957 "price changed" notices (22.0 per 100 checkouts), no surprise charges
  keep cart prices for 24 h:      19,487 notices (carts older than a day whose total changed), 2,470 stale charges inside the day, Rs 957,348 under the live price
```

- **Part A, the blind decrement:** the stock check happened when checkout started, minutes before payment; by then other shoppers had taken the units. Decrementing without a condition sold 2,031 units of 1,000. Every check must happen in the same atomic step as the change.
- **The conditional decrement** never oversells, but 1,031 shoppers filled the form and then heard "sold out". That's correct and still a bad experience.
- **A hold at the start** fixes that, at a cost: holds of shoppers who left keep units away from real buyers until they expire.
  - **2 minutes:** shorter than many forms, so 482 shoppers lost their hold before paying and found nothing left.
  - **10 minutes:** only 5 lost it; everything sold.
  - **30 minutes:** 8,686 shoppers were turned away, every one of them while units sat in abandoned holds (up to 266 units at once), and 44 units came back after the crowd was gone and were never sold.
- **What real shops do:** most don't hold anything for an item in a cart (a cart is a wish list); they take a short hold when checkout starts, only when stock is scarce (or for tickets and seats, Day 27), and release it at once on decline or cancel. Showing "only 3 left" is a read, not a hold.

## 9. Deep dive: the cart itself
> **In one line:** a key-value item per cart, always writable, merged on login, and showing live prices as hints.
>
> **Picture:** the trolley with your name on it, waiting at the door.

- **Always writable:** Amazon's Dynamo paper (2007) used the shopping cart as its example: an add must never fail, so the store accepts writes during failures and merges conflicting versions later. A lost "remove" can come back, which is acceptable for a cart and not for an order. Today a single-region strongly consistent store with high availability is common, and the version number catches two tabs editing at once.
- **Guest carts:** keyed by a random id in a cookie or on the device. On login, **merge**: for each SKU in both, keep the larger quantity (adding them doubles items people already had); keep lines only in one. Tell the shopper if anything changed.
- **Prices in the cart are hints:** the cart stores the price shown when the item was added and shows the live price with a note if it differs; the amount charged is computed at checkout.
- **Cleaning up:** guest carts expire (TTL); saved items move to "saved for later" instead of holding stock.

## 10. Deep dive: exactly one order per checkout
> **In one line:** the client makes one key per checkout and sends it on every retry; the server saves the key and the order in one transaction and answers repeats from it.
>
> **Picture:** the receipt number written before you pay, so a second swipe with the same number just reprints the receipt.

- **Part B:**
  - **No key:** 4,126 duplicate orders in 100,000 checkouts: every lost response and every crash after the order makes the client try again.
  - **A new key on every try:** exactly the same 4,126. A key helps only if it's made once per checkout, before the first try, and reused.
  - **One key, saved after the order in a separate step:** 1,048 duplicates, one for each crash between "order committed" and "key saved".
  - **Key and order in one transaction:** 0. The `UNIQUE` constraint on `orders.idempotency_key` does it: a repeat finds the existing row and returns it.
- **Pass the key down:** the payment gateway call carries the same key (Stripe and Razorpay accept idempotency keys, as I know them), so even a retry of the authorisation doesn't charge twice.
- **Same key, different body:** reject with `422`; it's a client bug, not a retry.
- **Keys expire:** keep them for at least the client's retry window (often 24 hours or more); afterwards the order itself still prevents a second checkout of the same cart, because the checkout is marked done.
- **"No answer after 4 tries":** the client looks the order up by key instead of placing it again.

## 11. Deep dive: the checkout saga
> **In one line:** no distributed transaction across inventory, payment and orders; local steps, each with an undo, driven by a log that survives crashes.
>
> **Picture:** the cashier's checklist on paper, so the next cashier can finish it if she faints.

- **Why not two-phase commit:** the payment gateway is an outside company and won't take part; locks held across services during a slow card payment would block everyone.
- **Part C:**
  - **No compensation:** every failed step left earlier steps done: 3,032 stranded holds and Rs 1,096,380 held on shoppers' cards with no order.
  - **Compensation on failure, state only in memory:** failures were undone, but the 285 checkouts whose orchestrator crashed between steps were forgotten: holds stranded, Rs 493,158 held, 89 orders stuck as pending.
  - **Saga log and recovery:** 0 stranded; the recovery worker finished the 89 checkouts whose order existed (forward) and undid the other 196 (backward).
- **Order the steps by how hard they are to undo:** reserve stock first (cheap to release), authorise next (voidable), create the order, and capture last; never capture before the order exists.
- **Compensations must be idempotent and retried** until they succeed: "release hold 123" twice must release once.
- **Hold TTLs are a safety net:** even with a perfect saga, an expired hold returns stock if everything else fails.
- **Tools:** an orchestrator with a database table works; workflow engines (Temporal, AWS Step Functions, Day 53) give the log, retries and timers ready-made.

## 12. Deep dive: the hot SKU, timed
> **In one line:** one stock row is the bottleneck; an atomic counter in memory sells millions a second and the database writes only the winners.
>
> **Picture:** a ticket roll at the door: whoever tears a ticket may queue to pay.

```java
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class CheckoutBench {                                                    // System Design Day 92, timed: selling the last units of a hot item from 8 threads
    static final int THREADS = 8, STOCK = 20_000_000;
    interface Seller { boolean sell(int thread); }
    static volatile int unsafeStock;
    static int lockedStock; static final Object LOCK = new Object();
    static final AtomicInteger atomicStock = new AtomicInteger();
    static AtomicInteger[] stripes;

    static long[] race(Seller s) throws Exception {                            // every thread sells until it fails; returns {units sold, nanoseconds}
        long[] sold = new long[THREADS]; CountDownLatch go = new CountDownLatch(1); Thread[] ts = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) { int id = t; ts[t] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } long n = 0; while (s.sell(id)) n++; sold[id] = n; }); ts[t].start(); }
        long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(); long ns = System.nanoTime() - t0;
        long total = 0; for (long x : sold) total += x; return new long[]{total, ns};
    }
    static boolean unsafeSell(int id) { int s = unsafeStock; if (s <= 0) return false; unsafeStock = s - 1; return true; }   // read, then write: two shoppers can read the same s
    static boolean lockedSell(int id) { synchronized (LOCK) { if (lockedStock <= 0) return false; lockedStock--; return true; } }
    static boolean atomicSell(int id) { for (;;) { int s = atomicStock.get(); if (s <= 0) return false; if (atomicStock.compareAndSet(s, s - 1)) return true; } }
    static boolean stripedSell(int id) {
        for (int k = 0; k < stripes.length; k++) {
            AtomicInteger a = stripes[(id + k) % stripes.length];
            for (;;) { int s = a.get(); if (s <= 0) break; if (a.compareAndSet(s, s - 1)) return true; }
        }
        return false;
    }
    public static void main(String[] args) throws Exception {
        long[] r = null; String[] lines = new String[5];
        for (int round = 0; round < 3; round++) {                               // rounds 1-2 warm up; round 3 is reported
            unsafeStock = STOCK; r = race(CheckoutBench::unsafeSell);
            if (r[0] < STOCK) throw new AssertionError("unsafe sold fewer than the stock");
            lines[0] = String.format("  read-then-write, no lock: %6.1f M sales/s, sold %,d of %,d (%,d oversold)", r[0] * 1e3 / r[1], r[0], STOCK, r[0] - STOCK);
            lockedStock = STOCK; r = race(CheckoutBench::lockedSell);
            if (r[0] != STOCK || lockedStock != 0) throw new AssertionError("locked");
            lines[1] = String.format("  synchronized check-and-decrement: %6.1f M sales/s, sold exactly %,d", r[0] * 1e3 / r[1], r[0]);
            atomicStock.set(STOCK); r = race(CheckoutBench::atomicSell);
            if (r[0] != STOCK || atomicStock.get() != 0) throw new AssertionError("atomic");
            lines[2] = String.format("  AtomicInteger compare-and-set loop: %6.1f M sales/s, sold exactly %,d", r[0] * 1e3 / r[1], r[0]);
            stripes = new AtomicInteger[16]; for (int k = 0; k < 16; k++) stripes[k] = new AtomicInteger(STOCK / 16); r = race(CheckoutBench::stripedSell);
            long left = 0; for (AtomicInteger a : stripes) left += a.get();
            if (r[0] != STOCK || left != 0) throw new AssertionError("striped");
            lines[3] = String.format("  16 stock stripes, compare-and-set: %6.1f M sales/s, sold exactly %,d", r[0] * 1e3 / r[1], r[0]);
            ConcurrentHashMap<Long, Long> keys = new ConcurrentHashMap<>(1 << 23); int per = 500_000; LongAdder dup = new LongAdder();
            long t0 = System.nanoTime(); Thread[] ts = new Thread[THREADS];
            for (int t = 0; t < THREADS; t++) { int id = t; ts[t] = new Thread(() -> { for (int i = 0; i < per; i++) { long key = (long) id * per + (i % 10 == 9 ? i - 1 : i); if (keys.putIfAbsent(key, key) != null) dup.increment(); } }); ts[t].start(); }
            for (Thread t : ts) t.join(); long ns = System.nanoTime() - t0;
            if (dup.sum() != THREADS * (per / 10)) throw new AssertionError("dup " + dup.sum());
            lines[4] = String.format("  idempotency keys, ConcurrentHashMap.putIfAbsent: %6.1f M checks/s, %,d repeats answered from the map", THREADS * (double) per * 1e3 / ns, dup.sum());
        }
        System.out.println("8 threads sell " + String.format("%,d", STOCK) + " units of one item as fast as they can (round 3 of 3):");
        for (String l : lines) System.out.println(l);
    }
}
```

Real output (JDK 21):

```text
8 threads sell 20,000,000 units of one item as fast as they can (round 3 of 3):
  read-then-write, no lock:   40.3 M sales/s, sold 105,288,326 of 20,000,000 (85,288,326 oversold)
  synchronized check-and-decrement:    4.5 M sales/s, sold exactly 20,000,000
  AtomicInteger compare-and-set loop:   32.3 M sales/s, sold exactly 20,000,000
  16 stock stripes, compare-and-set:   33.1 M sales/s, sold exactly 20,000,000
  idempotency keys, ConcurrentHashMap.putIfAbsent:   29.0 M checks/s, 400,000 repeats answered from the map
```

- **Read-then-write without a lock** is the bug behind every oversell: it sold 91–123 million units of 20 million. It is worse than "a few extra": a thread that read 15,000,000 and was paused writes 14,999,999 back after others had brought the stock down, giving millions of units back.
- **`synchronized`** is correct but slow under contention (4.3–7.8 M/s): 8 threads take turns on one lock.
- **`AtomicInteger.compareAndSet`** in a loop is correct and lock-free (27.3–32.9 M/s, 4.2–7.4 times the lock).
- **16 stripes** spread threads across counters (32.3–138.1 M/s). The range is wide: the 16 `AtomicInteger` objects were allocated one after another, so several share a 64-byte cache line and threads on "different" stripes still fight over it (false sharing is the likely cause; I didn't test padded counters). In a database the same idea is splitting stock into rows; near the end some stripes run dry and buyers must look in others.
- **What it means for the design:** even the slowest correct way here is thousands of times the 1,667 attempts a second of section 4. Gate sale traffic with an atomic counter (in memory, or Redis `DECR` checked for ≥ 0, or a Lua script), let only winners through to the database, and keep the database's conditional decrement as the final guard.
- **Idempotency checks** in a `ConcurrentHashMap` ran at 29.0–65.2 M/s on one machine; a real store (database unique index or Redis `SET NX`) is slower but nowhere near the limit at 21 orders a second.

## 13. Failures
> **In one line:** what breaks and what the design does about it.
>
> **Picture:** the fire drill posted by the till.

- **Client timeout on Pay:** retry with the same idempotency key; if still no answer, look the order up by key.
- **Orchestrator crash mid-checkout:** the recovery worker reads the saga log and finishes forward or compensates; hold TTLs return stock regardless.
- **Payment gateway slow or down:** time out the call, keep the key, and retry or ask the shopper; never create a second authorisation with a new key. A circuit breaker stops piling requests on a sick gateway.
- **Gateway says "unknown":** query the payment by key before deciding; a webhook from the gateway later settles it.
- **Inventory database overloaded on sale day:** the in-memory counter and a waiting room (Day 90) shed load before it; the conditional decrement still protects correctness.
- **Cart store region down:** carts are replicated; a stale cart is acceptable for a short while, a lost order is not.
- **Hold sweeper stopped:** holds pile up and items look sold out; alert on the count of expired-but-unreleased holds.
- **Price or tax service down:** don't guess; fail the checkout cleanly with "try again" rather than charge a wrong amount.

## 14. Java built-ins used today, explained
> **In one line:** what the programs use and what it costs.
>
> **Picture:** the tools on the bench.

- **`PriorityQueue<Ev>` with `Comparator.comparingDouble(...).thenComparingLong(...)`:** the event queue of the part A simulation: a binary heap, `add` and `poll` in O(log n). The sequence number breaks ties so events at the same time come out in a fixed order, which keeps the output identical on every run.
- **`AtomicInteger.compareAndSet(expect, update)`:** one CPU instruction (`lock cmpxchg` on x86) that writes only if the value is still `expect`; in a loop it gives a lock-free conditional decrement. Under heavy contention many attempts fail and retry.
- **`synchronized (LOCK) { … }`:** a monitor: one thread at a time; uncontended it is cheap, contended threads park and wake, which is why it was slowest here.
- **`volatile int`:** every read and write goes to memory and is seen by other threads, but a read followed by a write is still two steps; `volatile` gives visibility, not atomicity.
- **`ConcurrentHashMap.putIfAbsent(k, v)`:** inserts only if the key is absent and returns the existing value otherwise, atomically per key (it locks one bin, not the map); O(1) on average. It's the in-memory version of a unique constraint.
- **`LongAdder`:** a counter split into cells per thread and summed on read; fast for counting from many threads, but not usable for "decrement only if positive", because no single cell knows the total.
- **`CountDownLatch`:** makes all 8 threads start at the same moment, so they really compete.
- **`Math.log(1 - r.nextDouble())`:** turns a uniform random number into an exponential one (the time between random events), used for arrivals, form times and price changes.

## 15. Common mistakes
> **In one line:** checking stock in one step and selling in another, retries without a key, multi-service changes without a log, and charging a price nobody showed.

1. **Check, then decrement, as two steps:** 1,031 units oversold in part A; read-then-write without a lock sold 91–123 million of 20 million in the bench.
2. **Holding stock when an item goes into the cart:** carts are wish lists; holds belong to checkout, and only for scarce items.
3. **Holds that last too long** (30 minutes left 44 units unsold and turned away thousands while abandoned holds sat on 266 units) or too short (2 minutes: 482 shoppers lost their hold mid-form).
4. **No idempotency key, or a new key per try:** 4,126 double charges either way.
5. **Saving the key in a separate step from the order:** 1,048 duplicates from crashes in between.
6. **Compensation only in memory:** 285 crashed checkouts stranded holds and Rs 493,158 of authorisations.
7. **Capturing payment before the order exists,** so a failed order means a refund instead of a void.
8. **Charging the cart's old price, or the live price without saying so:** Rs 10,148,605 undercharged one way, 11,080 surprised customers the other.
9. **Adding quantities on cart merge,** so a shopper who had 1 in each cart gets 2.
10. **Treating "only 3 left" as a promise** and not re-checking at checkout.
11. **A distributed transaction across an external gateway** that will never join it.
12. **No sweeper alerting,** so expired holds silently hide stock.

## 16. Every-corner checklist
> **In one line:** the questions to answer before calling it done.

- [ ] Cart store always writable; version for concurrent edits; TTL for guest carts.
- [ ] Guest-to-user merge rule written down (max quantity) and shown to the shopper.
- [ ] Cart shows live price and stock as hints; checkout recomputes everything.
- [ ] Every stock change is one atomic conditional step; a constraint stops negative stock.
- [ ] Holds only at checkout, only where stock is scarce, with a TTL near the form time; released at once on decline or cancel; a sweeper with alerts.
- [ ] One idempotency key per checkout, made by the client before the first try; stored with the order in one transaction (`UNIQUE`); passed to the payment gateway.
- [ ] Same key with a different body rejected; lookup by key for clients with no answer.
- [ ] Saga log with steps and compensations; compensations idempotent and retried; recovery worker for stuck checkouts.
- [ ] Authorise before the order, capture after; void on failure.
- [ ] `expectedTotal` checked; any price change shown before payment.
- [ ] Outbox for events; consumers idempotent.
- [ ] Hot SKUs: in-memory counter or striped rows, plus a waiting room on sale day.

## 17. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How would you design a shopping cart?** A key-value item per cart (user or guest id), always writable, with a version for concurrent edits and a TTL; live price and stock shown as hints; merge the guest cart on login by taking the larger quantity.
2. **How do you avoid overselling?** Make the check and the decrement one atomic step (`UPDATE … WHERE available >= qty` and check the row count, or a compare-and-set); in my run two separate steps sold 2,031 of 1,000.
3. **When do you reserve stock?** At checkout, only for scarce items, with a TTL about as long as the form takes; 10 minutes worked here, 2 was too short and 30 too long.
4. **What if the user presses Pay twice, or the network times out?** The client sends the same idempotency key every time; the server stores it with the order in one transaction and returns the first result; 4,126 duplicates without it, 0 with it.
5. **How do you keep inventory, payment and orders consistent?** A saga: reserve, authorise, create order, confirm, each with a compensation, driven by a persistent log and a recovery worker; no two-phase commit with an outside gateway.
6. **Why authorise and capture separately?** An authorisation can be voided for free if a later step fails; capture after the order exists (or at shipping).
7. **The price changed while the item was in the cart; what do you charge?** The live price, shown on the review page before payment, with the shopper's `expectedTotal` checked; 22% of carts needed a notice in my run.
8. **How do you handle a flash sale on one item?** An atomic counter in memory or Redis lets only winners through, a waiting room smooths the crowd, the database's conditional decrement is the final guard, and stock can be split into rows.
9. **SQL or NoSQL?** Both: carts in a key-value store (simple access, always writable), orders, stock and keys in a relational database (transactions and constraints).
10. **How do you send "order placed" emails reliably?** An outbox row in the same transaction as the order, published by a relay; the email consumer dedupes by order id.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Some customers were charged twice last night."** Look for retries with new idempotency keys or keys saved outside the order's transaction; check that the gateway call carries the key.
2. **"We sold 120 units of an item we had 100 of."** Find the non-atomic check-then-decrement path (often a cache or a second code path such as the app's "buy now").
3. **"The item shows sold out but the warehouse has stock."** Expired holds not released: the sweeper is down or holds are too long.
4. **"Authorised money stays on cards for days after failed checkouts."** Missing compensation after a crash; look for checkouts stuck mid-saga and run recovery.
5. **"Customers complain the price at payment differs from the cart."** That's expected; check the review page shows the change and `expectedTotal` is enforced.
6. **"After logging in, carts have doubled quantities."** The merge adds quantities; take the maximum instead.
7. **"On sale day the database CPU is at 100% on one row."** Put an atomic counter and a waiting room in front; split the stock row.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 92 practice problems](day-92-practice-problems.md): 3 estimates (sale-day sizing, a hot SKU's stock rows, holds and idempotency-key storage), 3 design questions (one-click Buy now, an order split across warehouses, a marketplace checkout with many sellers), and 6 Java problems (holds with a TTL, an idempotency-key store, merging a guest cart, a saga with compensations, repricing at checkout, striped stock), each checked against Python with a planted bug.
- **Quick revision:**
  - Cart: key-value, always writable, versioned, guest merge by maximum; prices are hints.
  - Stock: one atomic conditional decrement; holds only at checkout, TTL near the form time; sweeper.
  - Exactly one order: one key per checkout, stored with the order in one transaction, passed to the gateway.
  - Saga: reserve → authorise → create order → confirm; compensations idempotent; a log and a recovery worker.
  - Prices: recompute at checkout, show changes, check `expectedTotal`.
  - Sale day: atomic counter or stripes in front, waiting room, the database as the final guard.
