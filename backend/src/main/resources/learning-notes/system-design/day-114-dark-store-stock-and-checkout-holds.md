# System Design Day 114: Dark-Store Stock and Checkout Holds for 10-Minute Delivery, like Blinkit, Zepto or Swiggy Instamart (each **dark store** owns its own stock; checkout takes an **all-or-nothing hold** on every item for **300 s**; the payment result **commits** the hold, **releases** it, or arrives **late**, after the hold ended, and then the stock is **checked again** (confirm late, or refund); a retried checkout and a repeated payment webhook are answered from the **first** result; restocks and damage change the shelf; every change is written to a **log first**, and after a crash the store's stock is rebuilt from the log alone)

**Goal:**
- Design the system end to end: the app shows "in stock" badges from a per-store cache; checkout goes to the **stock service** of the one dark store that will deliver, which holds all the items or none; the payment gateway's result commits or releases the hold; a sweeper ends holds whose 300 s are up; pickers' restocks and damage reports change the shelf.
- Understand the core rules: units move between four columns, **available → held → sold**, or **available → damaged**, and **received = available + held + sold + damaged** at every moment; a hold is alive while `now < hold time + 300`; a payment success on a live hold commits it; a success after the hold ended re-checks the shelf: **CONFIRMED_LATE** if the units are still there, **REFUNDED** if not; a failure releases a live hold; a repeated request changes nothing.
- Know the trade-offs: holding at **checkout** (not at add-to-cart), the **length** of the hold, and locking per **store** versus per **product**.
- Know the numbers: about **167 checkouts a second** at the peak hour for 4 million orders a day, but only **one every 15 s per store**; about **13,000 holds** alive at once; a **1 GB** stock table; and **3 million** in-stock badge reads a second, 18,000 times the checkouts.
- Ready for: "Design the inventory for Blinkit/Zepto", "How do you prevent overselling?", "What happens when the payment comes after the reservation expired?", "How do you make checkout idempotent?", "How do you recover stock counts after a crash?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real quick-commerce app was involved:
  - The sizes and rates in the estimates are my assumptions (2,500 dark stores, 6,000 products each, 4 million orders a day, 15% of them in the busiest hour); I didn't check any of them.
  - The stores, orders, payments and failures in the simulation come from seeds.
  - What I say about how Blinkit, Zepto, Swiggy Instamart, Amazon or payment gateways behave is from memory, not checked on the box. The code is my model, not theirs.
- `QcEstimates` and `QcSim` print the same output every run: the same md5 on 6 runs (`6027e597` and `a14836bf`), and the pasted outputs are a 7th run.
- `QcBench` times three ways of locking one store's stock. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`QcSim`), with its checks:** 3 dark stores with 40 products each, **3 hours, second by second** (plus 1,000 s for late results). Customers check out 1 to 4 products, 1 to 3 units each; one in ten taps **checkout twice**; 75% pay, 15% fail, 10% never answer; one in five results comes **late** (up to 500 s, or 900 s in the rush), one in twenty exactly on the hold's **last second**; one in ten webhooks arrives **twice**, and one in fifty orders gets **the other result** later too. Pickers restock and report damage; the stock service **crashes** (every hour, or every 20 minutes in the rush) and is rebuilt from its log. The app reads stock 3 times a second.
  - **The checks:** every checkout, payment and damage answer is compared with a **brute-force truth** that keeps **no counters**: it recomputes a product's available units from scratch, at that second, from the starting stock, every restock and damage, and every order's hold and sale intervals. Every app read is compared the same way. Every minute, an **audit** of all 120 store-products: available below 0, held below 0, **oversold** (sold more than received minus damaged), **unbalanced** (the four columns don't add up), and different from the truth.
  - Two worlds: a **normal evening** and a **Sunday rush** (twice the checkouts on 12 hot products with little stock, more late payments, a crash every 20 minutes).
  - **An independent check:** `xcheck.py` replays the dumped inputs of both worlds in Python with plain counters and an expiry sweep, and compares every answer the Java service gave (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - The first run passed every check, but **two thirds** of the normal world's checkouts were refused (1,958 of 2,989 orders short of stock): the starting stock and the restocks were too small, so most of the rules were rarely reached. I raised the normal world's starting stock and restocks (now 983 short), and kept the rush world tight on purpose.
  - `EXPIRY_ONE_SECOND_LATE` was caught only by the minute audit (4 and 3 cells), never by a decision, because almost no payment came at the exact second a hold ended. Real webhooks do (a gateway's own timeout is often a round number, from memory), so I made one in twenty results land on that second; now 68 and 53 decisions are wrong with the bug.
  - The audit had no "held below 0" check, and `FAIL_AFTER_EXPIRY_RELEASES_AGAIN` drove the held column negative while every other column still added up. I added the check. The correct runs passed before and after every change.
  - `xcheck.py` agreed on its first run. To make sure it can disagree at all, I ran it with a 299 s hold: it then disagreed on 2 and 78 answers.

**What you'll be able to do after this:**
- Design stock and reservations for any "limited units, many buyers" system (groceries, tickets, flash sales, cab seats) with exact rules for holds, late payments and retries.
- Explain why the shelf is partitioned by store, why holds expire, and why a late payment must re-check the shelf.
- Rebuild a stock table from a write-ahead log, and test the whole thing against a brute-force truth.

---

## 1. The problem
Priya in Chennai opens a quick-commerce app at 7:58 AM: milk, bread, eggs and coffee, delivered in 10 minutes. The order is packed in a **dark store** 2 km away, a small warehouse with no customers inside, about 6,000 products on its shelves. When she taps **Pay**, the app must be sure those exact units are on **that** store's shelf, keep them for her while the payment goes through, and never sell the last packet of milk to two people. Payments are slow and unreliable: the bank may answer in 3 seconds, in 6 minutes, twice, or never.

**In one line:** count each store's units exactly, hold them for a buyer for a few minutes, and turn the hold into a sale or give it back, whatever order the payment news arrives in.

**Picture:** a sweet shop at Deepavali. The shopkeeper puts your boxes aside with your name on a slip while you go to the ATM. If you're back within 5 minutes, they're yours. If you're later, he may already have sold them; he checks the shelf: if more boxes are there, you still get yours; if not, he gives your money back.

## 2. Key definitions
- **Dark store:** a small warehouse that only fulfils online orders for a few kilometres around it. Each one has its **own** stock: milk in Adyar is not milk in Velachery.
- **SKU (stock-keeping unit):** one product as sold: "Aavin toned milk 500 ml" is one SKU. Here also called a product.
- **Available / held / sold / damaged:** the four columns every unit is in. **Received** is everything that ever arrived (starting stock plus restocks).
- **Hold (reservation):** units taken out of available for one order, with an **expiry** time. Holding is not selling.
- **All-or-nothing:** an order's hold covers every item or none, never a part.
- **TTL (time to live):** how long a hold lasts: 300 s here.
- **Commit:** a successful payment turns the hold into a sale (held → sold).
- **Release:** a failed payment or an expired hold gives the units back (held → available).
- **Late payment:** a payment success that arrives after the hold expired. The shelf is checked again.
- **CONFIRMED_LATE / REFUNDED:** a late payment that still found the units / that didn't (the money goes back).
- **Idempotency key:** an id the app sends with checkout (here the request id), so a second tap returns the first answer instead of making a second order.
- **Webhook:** the payment gateway calling our server with the result. It may call **more than once**.
- **Oversell:** selling more units than the shelf has. The one thing that must never happen.
- **Write-ahead log (WAL):** every change is appended to a log before it is applied, so the state can be rebuilt by replaying the log.
- **Sweeper:** a loop that ends holds whose time is up.
- **Little's law:** items in a system = arrival rate × time each stays. Used to count holds alive at once.

## 3. Step 1: requirements
**Functional:**
- Show "in stock / only 2 left / out of stock" for every product the app shows, for the store that serves the customer.
- Checkout: hold every item of the cart for 300 s, or say which items are short.
- Payment success commits; failure releases; late success re-checks; repeated results change nothing.
- Pickers restock and report damage; the counts follow.

**Non-functional:**
- **Never oversell:** at every moment, sold ≤ received − damaged, and nothing is negative.
- **Exact:** the four columns add up to received at every moment; a hold ends exactly at its expiry.
- **Idempotent:** a retried checkout or a repeated webhook gives the same answer and no second change.
- **Fast enough per store, huge in total:** a store sees a checkout every few seconds; the badges see millions of reads a second.
- **Survive crashes:** after a crash, the counts are rebuilt exactly; no hold is lost or doubled.

**Out of scope today:** the cart and coupons (Day 92 and Day 89), the payment system itself (Day 17), rider assignment and delivery (Day 43), and warehouse replenishment planning.

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for a quick-commerce stock and checkout-hold service (India, 10-minute delivery). Every input is an assumption.
public class QcEstimates {
    public static void main(String[] args) {
        double stores = 2_500, skus = 6_000;           // dark stores, products stocked in each (assumption)
        double ordersDay = 4e6, items = 5;             // orders a day, distinct products per order (assumption)
        double peakShare = 0.15;                       // share of the day's orders in the busiest hour (assumption)
        double paidShare = 0.85, paySec = 40, abandonSec = 300;   // paid orders and their time to pay; the rest sit until the 300 s hold ends (assumption)
        double avg = ordersDay / 86_400, peak = ordersDay * peakShare / 3_600;
        System.out.printf("checkouts: %,.0f per second on average, %,.0f in the peak hour%n", avg, peak);
        System.out.printf("stock-row changes: %,.0f per second at peak (hold %,.0f rows, then commit or release the same rows)%n", peak * items * 2, items);
        double holdSec = paidShare * paySec + (1 - paidShare) * abandonSec;
        System.out.printf("holds alive at peak (Little's law): %,.0f checkouts/s x %.0f s average hold = %,.0f holds%n", peak, holdSec, peak * holdSec);
        System.out.printf("per store at peak: %.3f checkouts per second (one every %.0f s); the busiest store at 10x: one every %.1f s%n", peak / stores, stores / peak, stores / peak / 10);
        double rowBytes = 64;
        System.out.printf("stock table: %,.0f rows (%,.0f stores x %,.0f products), %.2f GB at %.0f bytes a row; one store %.0f KB%n", stores * skus, stores, skus, stores * skus * rowBytes / 1e9, rowBytes, skus * rowBytes / 1e3);
        double recBytes = 120, recsPerOrder = 2.2;
        System.out.printf("write-ahead log: %,.0f records a day, %.2f GB at %.0f bytes; one store %,.0f records a day%n", ordersDay * recsPerOrder, ordersDay * recsPerOrder * recBytes / 1e9, recBytes, ordersDay * recsPerOrder / stores);
        double sessions = 3e6, cardsPerMin = 60;      // app sessions open at peak, product cards scrolled past per minute (assumption)
        System.out.printf("in-stock badges read: %,.0f per second at peak (%,.0f sessions x %.0f cards a minute), %,.0f times the checkouts%n", sessions * cardsPerMin / 60, sessions, cardsPerMin, sessions * cardsPerMin / 60 / peak);
    }
}
```

Real output (JDK 21):

```text
checkouts: 46 per second on average, 167 in the peak hour
stock-row changes: 1,667 per second at peak (hold 5 rows, then commit or release the same rows)
holds alive at peak (Little's law): 167 checkouts/s x 79 s average hold = 13,167 holds
per store at peak: 0.067 checkouts per second (one every 15 s); the busiest store at 10x: one every 1.5 s
stock table: 15,000,000 rows (2,500 stores x 6,000 products), 0.96 GB at 64 bytes a row; one store 384 KB
write-ahead log: 8,800,000 records a day, 1.06 GB at 120 bytes; one store 3,520 records a day
in-stock badges read: 3,000,000 per second at peak (3,000,000 sessions x 60 cards a minute), 18,000 times the checkouts
```

- **The total is big, each store is small:** 167 checkouts a second across the country, but one every 15 s in a store. A store's whole stock (6,000 rows, 384 KB) fits in memory on one machine with room for hundreds of stores. **Partition by store**: no lock or transaction ever spans two stores.
- **Holds are few:** about 13,000 alive at once. The abandoned orders dominate: 15% of orders sit for the full 300 s, which is more than half the hold-seconds.
- **Reads are 18,000 times the writes:** badges must come from a cache per store, a few seconds stale at most; only checkout reads the true count.
- **The log is small:** about 1 GB a day in total, 3,520 records per store: replaying a store's day takes milliseconds.

## 5. Step 3: the API
```text
(app -> API)
GET  /stores/{store}/stock?skus=...         -> {sku: "in_stock" | "few_left" | "out"}  (cached, seconds stale)
POST /checkout  {request_id, store, items:[{sku, qty}]}
                                            -> HELD {order_id, expires_at} | SHORT {items short}
(payment gateway -> API, a webhook, may repeat)
POST /payments/callback {order_id, status: success | failed, payment_id}
                                            -> CONFIRMED | CONFIRMED_LATE | REFUNDED | CANCELLED | NO_ORDER
(picker app -> API)
POST /stores/{store}/restock {sku, qty}      POST /stores/{store}/damage {sku, qty} -> units actually removed
```
- `request_id` is made by the app **once per tap of Pay** and sent again on every retry.
- The checkout answer always gives `expires_at`, so the app can show "complete payment in 4:59".
- `damage` returns the units removed: it can't remove units that are held or sold.

## 6. Step 4: the data model
| Store | Key | Columns | Notes |
|---|---|---|---|
| `stock` (memory, per store) | (store, sku) | available, held, sold, damaged, received | the hot table; rebuilt from the log |
| `orders` (memory + log) | order_id = request_id | store, items, expires_at, state | the state machine below |
| `expiries` (memory) | expires_at | order ids | a sorted map: the sweeper takes from the front |
| `log` (disk, per store) | sequence number | one change: init, restock, damage, hold, short, commit, release, late, state | appended **before** applying |
| `badge cache` | (store, sku) | in_stock / few / out | refreshed from `stock` every few seconds |

**The order state machine:**

```text
                 checkout fits            pay ok (alive)
   (new) ----------------------> HELD --------------------> CONFIRMED
     |                            |  \  pay failed (alive)
     | checkout short             |   +-------------------> CANCELLED
     v                            | t >= expires_at
   SHORT                          v
                               EXPIRED --pay ok, units there--> CONFIRMED_LATE
                                  |   \--pay ok, units gone---> REFUNDED
                                  +----pay failed-------------> CANCELLED (nothing to release)
   any repeat of a result already applied: answer the current state, change nothing
```

## 7. Step 5: the high-level design
```text
 app --badges--> CDN/API --> badge cache (per store, refreshed every few s) <---- stock service
 app --checkout(request_id)--> API --> router (store -> stock-service shard) --> stock service for that store
                                                                                   | 1. append to log  2. apply
 payment gateway --webhook--> API --> router --------------------------------------+
 picker app --restock/damage--> API --> router ------------------------------------+
                                                       sweeper (inside the stock service): ends holds at expires_at
```
- **One owner per store:** every request for a store goes to the one stock-service instance that owns it (by a store → shard map). Inside, one lock per store (section 11) makes every change atomic.
- **Log, then apply:** each change is one log record; the in-memory table is a cache of the log. A standby can follow the log and take over (from memory, this is the usual way such services fail over; not something I can check about these apps).
- **Badges are allowed to be stale; checkout is not:** the badge says "in stock" from a cache, but the hold decision reads the true count.
- **The sweeper** ends holds on time, so stock comes back to the shelf even if no payment result ever arrives.

## 8. Deep dive: the rules
**Checkout at second t** (request id r, store s, items):
1. If r was seen before: answer what it got the first time (`HELD` or `SHORT`). Nothing changes.
2. If **every** item has `available ≥ qty`: log `hold` (expires `t + 300`), move each item's qty from available to held: `HELD`.
3. Otherwise: log `short`, change nothing: `SHORT`.

**At the start of every second t:** every hold with `expires_at ≤ t` that is still `HELD` is released: `EXPIRED`. A hold made at 0 is alive at 299 and gone at 300.

**Payment success for order r:** `HELD` → commit (held → sold): `CONFIRMED`. `EXPIRED` → if every item is available now: take them (available → sold): `CONFIRMED_LATE`; else `REFUNDED`. Anything else: answer the state, change nothing.

**Payment failure for order r:** `HELD` → release: `CANCELLED`. `EXPIRED` → `CANCELLED` (the units went back at expiry already). Anything else: unchanged.

**Restock:** available and received grow. **Damage of n:** remove `min(n, available)`; never held or sold units.

**Why hold at checkout, not at add-to-cart:** carts are abandoned far more often than checkouts; holding from add-to-cart would lock the last units of everything for people who are just browsing. Holding at checkout keeps holds few (13,000) and short.

**Why 300 s:** long enough for a UPI app switch and a slow bank, short enough that abandoned holds come back quickly. A longer hold means more `SHORT` for others; a shorter one more late payments and refunds.

**Why the late re-check:** after expiry the units are back on the shelf and may have been sold. Confirming without checking is how you oversell (`LATE_PAY_NO_RECHECK`); refunding without checking throws away a sale you could make.

## 9. The simulation: two worlds and ten planted bugs
What it does:
- `Service` is the stock service: four columns per store-product, the orders, a sorted map of expiries, and the log. **Every** change goes through `write` (append, then `apply`), and `apply` is also what replays the log after a crash.
- `Truth` keeps no counters. For "available at t" it starts from the starting stock and adds every restock and damage up to t, then subtracts every order whose hold interval contains t or whose sale started at or before t.
- `world` runs one world second by second, compares every answer with the truth, and audits all 120 store-products every minute.

```java
import java.util.*; import java.io.*;
// System Design Day 114: a quick-commerce dark store's stock with checkout holds (like Blinkit, Zepto, Swiggy Instamart), simulated second by second.
// The service: all-or-nothing holds that expire after 300 s, idempotent checkout, payment results that may come late or twice,
// restocks and damage, and a write-ahead log replayed after every crash. A brute-force truth recomputes everything from the inputs.
public class QcSim {
    static int BUG = 0;
    static final String[] BUGS = {"", "NO_IDEMPOTENCY", "PARTIAL_HOLD_KEPT", "HOLD_NEVER_EXPIRES", "LATE_PAY_NO_RECHECK", "FAIL_KEEPS_HOLD",
        "DUP_WEBHOOK_COMMITS_TWICE", "EXPIRY_ONE_SECOND_LATE", "RESTOCK_NOT_LOGGED", "DAMAGE_NOT_CLAMPED", "FAIL_AFTER_EXPIRY_RELEASES_AGAIN"};
    static final int TTL = 300, STORES = 3, SKUS = 40;
    static final int CHECKOUT = 0, PAY_OK = 1, PAY_FAIL = 2, RESTOCK = 3, DAMAGE = 4, CRASH = 5, QUERY = 6;
    record In(int t, int kind, int req, int store, int[] sku, int[] qty) {}
    // ---------------- the service ----------------
    static final class Order { int req, store; int[] sku, qty; long expiry; String state; Order(int r, int s, int[] k, int[] q) { req = r; store = s; sku = k; qty = q; } }
    static final class Service {
        final int[][] avail = new int[STORES][SKUS], held = new int[STORES][SKUS], sold = new int[STORES][SKUS], damaged = new int[STORES][SKUS], received = new int[STORES][SKUS];
        final Map<Integer, Order> orders = new HashMap<>(); final TreeMap<Long, List<Order>> expiries = new TreeMap<>();
        final List<Object[]> log;                          // the write-ahead log: every change, written before it is applied
        Service(List<Object[]> log) { this.log = log; for (Object[] r : new ArrayList<>(log)) apply(r); }
        void write(Object... r) { log.add(r); apply(r); }
        void apply(Object[] r) {                           // the only place state changes, live or in replay
            String op = (String) r[0];
            switch (op) {
                case "init", "restock" -> { int s = (int) r[1], k = (int) r[2], n = (int) r[3]; avail[s][k] += n; received[s][k] += n; }
                case "damage" -> { int s = (int) r[1], k = (int) r[2], n = (int) r[3]; avail[s][k] -= n; damaged[s][k] += n; }
                case "hold" -> { Order o = (Order) r[1]; o.expiry = (long) r[2]; o.state = (String) r[3]; orders.put(o.req, o);
                    for (int i = 0; i < o.sku.length; i++) { avail[o.store][o.sku[i]] -= o.qty[i]; held[o.store][o.sku[i]] += o.qty[i]; }
                    expiries.computeIfAbsent(o.expiry, x -> new ArrayList<>()).add(o); }
                case "short" -> { Order o = (Order) r[1]; o.state = "SHORT"; orders.put(o.req, o); }
                case "release" -> { Order o = (Order) r[1]; o.state = (String) r[2]; for (int i = 0; i < o.sku.length; i++) { avail[o.store][o.sku[i]] += o.qty[i]; held[o.store][o.sku[i]] -= o.qty[i]; } }
                case "commit" -> { Order o = (Order) r[1]; o.state = "CONFIRMED"; for (int i = 0; i < o.sku.length; i++) { held[o.store][o.sku[i]] -= o.qty[i]; sold[o.store][o.sku[i]] += o.qty[i]; } }
                case "late" -> { Order o = (Order) r[1]; o.state = (String) r[2]; for (int i = 0; i < o.sku.length; i++) { avail[o.store][o.sku[i]] -= o.qty[i]; sold[o.store][o.sku[i]] += o.qty[i]; } }
                case "state" -> ((Order) r[1]).state = (String) r[2];
                default -> throw new IllegalStateException(op);
            }
        }
        void tick(long t) {                                // expire holds whose time is up: alive while t < expiry
            if (BUG == 3) return;
            while (!expiries.isEmpty() && (BUG == 7 ? expiries.firstKey() < t : expiries.firstKey() <= t))
                for (Order o : expiries.pollFirstEntry().getValue()) if (o.state.equals("HELD")) write("release", o, "EXPIRED");
        }
        boolean fits(int s, int[] k, int[] q) { for (int i = 0; i < k.length; i++) if (avail[s][k[i]] < q[i]) return false; return true; }
        String checkout(long t, int req, int s, int[] k, int[] q) {
            Order old = orders.get(req);
            if (old != null && BUG != 1) return old.state.equals("SHORT") ? "SHORT" : "HELD";   // a retry gets the first answer
            if (fits(s, k, q)) { write("hold", new Order(req, s, k, q), t + TTL, "HELD"); return "HELD"; }
            if (BUG == 2) { int i = 0; while (avail[s][k[i]] >= q[i]) i++;            // keeps what fitted before the first short item
                if (i > 0) { write("hold", new Order(req, s, Arrays.copyOf(k, i), Arrays.copyOf(q, i)), t + TTL, "SHORT"); return "SHORT"; } }
            write("short", new Order(req, s, k, q)); return "SHORT";
        }
        String payOk(int req) {
            Order o = orders.get(req); if (o == null || o.state.equals("SHORT")) return "NO_ORDER";
            switch (o.state) {
                case "HELD" -> write("commit", o);
                case "EXPIRED" -> { if (BUG == 4 || fits(o.store, o.sku, o.qty)) write("late", o, "CONFIRMED_LATE"); else write("state", o, "REFUNDED"); }
                case "CONFIRMED" -> { if (BUG == 6) write("late", o, "CONFIRMED"); }
                default -> { }
            }
            return o.state;
        }
        String payFail(int req) {
            Order o = orders.get(req); if (o == null || o.state.equals("SHORT")) return "NO_ORDER";
            if (o.state.equals("HELD")) { if (BUG == 5) write("state", o, "CANCELLED"); else write("release", o, "CANCELLED"); }
            else if (o.state.equals("EXPIRED")) { if (BUG == 10) write("release", o, "CANCELLED"); else write("state", o, "CANCELLED"); }
            return o.state;
        }
        void restock(int s, int k, int n) { if (BUG == 8) apply(new Object[]{"restock", s, k, n}); else write("restock", s, k, n); }
        int damage(int s, int k, int n) { int m = BUG == 9 ? n : Math.min(n, avail[s][k]); if (m > 0) write("damage", s, k, m); return m; }
    }
    // ---------------- the brute-force truth: no counters, everything recomputed from the decisions so far ----------------
    static final class Truth {
        final int[][] init; final List<int[]> stockEvents = new ArrayList<>();   // {t, store, sku, +n or -n}
        final List<int[]> ordersAt = new ArrayList<>();                          // per order: req, store, holdT, endT (exclusive, MAX if sold), soldFrom, then sku/qty pairs
        final Map<Integer, String> state = new HashMap<>(); final Map<Integer, int[]> byReq = new HashMap<>();
        Truth(int[][] init) { this.init = init; }
        int avail(int s, int k, long t) {                                        // at time t, after everything decided before
            int a = init[s][k];
            for (int[] e : stockEvents) if (e[1] == s && e[2] == k && e[0] <= t) a += e[3];
            for (int[] o : ordersAt) if (o[1] == s) for (int i = 5; i < o.length; i += 2) if (o[i] == k) {
                boolean holding = o[2] <= t && t < o[3], soldNow = o[4] <= t; if (holding || soldNow) a -= o[i + 1]; }
            return a;
        }
        boolean fits(int s, int[] k, int[] q, long t) { for (int i = 0; i < k.length; i++) if (avail(s, k[i], t) < q[i]) return false; return true; }
        String checkout(long t, int req, int s, int[] k, int[] q) {
            if (state.containsKey(req)) return state.get(req).equals("SHORT") ? "SHORT" : "HELD";
            if (!fits(s, k, q, t)) { state.put(req, "SHORT"); return "SHORT"; }
            int[] o = new int[5 + 2 * k.length]; o[0] = req; o[1] = s; o[2] = (int) t; o[3] = (int) t + TTL; o[4] = Integer.MAX_VALUE;
            for (int i = 0; i < k.length; i++) { o[5 + 2 * i] = k[i]; o[6 + 2 * i] = q[i]; }
            ordersAt.add(o); byReq.put(req, o); state.put(req, "HELD"); return "HELD";
        }
        String st(int req, long t) { String s = state.get(req); if (s != null && s.equals("HELD") && t >= byReq.get(req)[3]) { state.put(req, "EXPIRED"); s = "EXPIRED"; } return s; }
        String payOk(long t, int req) {
            String s = st(req, t); if (s == null || s.equals("SHORT")) return "NO_ORDER"; int[] o = byReq.get(req);
            if (s.equals("HELD")) { o[4] = o[2]; o[3] = o[2]; state.put(req, "CONFIRMED"); }                    // sold since the hold began
            else if (s.equals("EXPIRED")) {
                int[] k = new int[(o.length - 5) / 2], q = new int[k.length]; for (int i = 0; i < k.length; i++) { k[i] = o[5 + 2 * i]; q[i] = o[6 + 2 * i]; }
                if (fits(o[1], k, q, t)) { o[4] = (int) t; state.put(req, "CONFIRMED_LATE"); } else state.put(req, "REFUNDED");
            }
            return state.get(req);
        }
        String payFail(long t, int req) {
            String s = st(req, t); if (s == null || s.equals("SHORT")) return "NO_ORDER";
            if (s.equals("HELD")) { byReq.get(req)[3] = (int) t; state.put(req, "CANCELLED"); }
            else if (s.equals("EXPIRED")) state.put(req, "CANCELLED");
            return state.get(req);
        }
        int damage(long t, int s, int k, int n) { int m = Math.min(n, avail(s, k, t)); if (m > 0) stockEvents.add(new int[]{(int) t, s, k, -m}); return m; }
    }
    // ---------------- one world ----------------
    static List<In> inputs(long seed, boolean rush) {
        Random R = new Random(seed); List<In> in = new ArrayList<>(); int req = 0; int H = 3 * 3600;
        for (int t = 0; t < H; t++) {
            if (R.nextInt(rush ? 2 : 4) == 0) {                                            // a checkout
                int s = R.nextInt(STORES), n = 1 + R.nextInt(4); int[] k = R.ints(0, rush ? 12 : SKUS).distinct().limit(n).toArray(); int[] q = new int[k.length];
                for (int i = 0; i < q.length; i++) q[i] = 1 + R.nextInt(3);
                int r = ++req; in.add(new In(t, CHECKOUT, r, s, k, q));
                if (R.nextInt(10) == 0) in.add(new In(t + 1 + R.nextInt(5), CHECKOUT, r, s, k, q));          // the customer taps again
                int p = R.nextInt(100), at = R.nextInt(20) == 0 ? t + TTL : t + 5 + (R.nextInt(5) == 0 ? R.nextInt(rush ? 900 : 500) : R.nextInt(120));   // some land on the hold's last second
                if (p < 75) in.add(new In(at, PAY_OK, r, 0, null, null)); else if (p < 90) in.add(new In(at, PAY_FAIL, r, 0, null, null));
                if (p < 90 && R.nextInt(10) == 0) in.add(new In(at + 1 + R.nextInt(30), p < 75 ? PAY_OK : PAY_FAIL, r, 0, null, null));   // the webhook, again
                if (R.nextInt(50) == 0) in.add(new In(at + R.nextInt(200), p < 75 ? PAY_FAIL : PAY_OK, r, 0, null, null));            // the other result, late
            }
            if (R.nextInt(rush ? 60 : 40) == 0) in.add(new In(t, RESTOCK, 0, R.nextInt(STORES), new int[]{R.nextInt(rush ? 12 : SKUS)}, new int[]{(rush ? 5 : 10) + R.nextInt(rush ? 20 : 30)}));
            if (R.nextInt(200) == 0) in.add(new In(t, DAMAGE, 0, R.nextInt(STORES), new int[]{R.nextInt(SKUS)}, new int[]{1 + R.nextInt(4)}));
            if (R.nextInt(3) == 0) in.add(new In(t, QUERY, 0, R.nextInt(STORES), new int[]{R.nextInt(SKUS)}, null));
            if (t % (rush ? 1200 : 3600) == 1000) in.add(new In(t, CRASH, 0, 0, null, null));
        }
        in.sort(Comparator.comparingInt(In::t));                                         // stable: same-second inputs keep their order
        return in;
    }
    static int[][] initStock(long seed, boolean rush) { Random R = new Random(seed * 31); int[][] a = new int[STORES][SKUS]; for (int[] r : a) for (int k = 0; k < SKUS; k++) r[k] = rush ? R.nextInt(15) : 15 + R.nextInt(40); return a; }
    static PrintWriter dump;
    static int[] world(String name, long seed, boolean rush, boolean print) {
        List<In> in = inputs(seed, rush); int[][] init = initStock(seed, rush);
        List<Object[]> log = new ArrayList<>(); for (int s = 0; s < STORES; s++) for (int k = 0; k < SKUS; k++) log.add(new Object[]{"init", s, k, init[s][k]});
        Service sv = new Service(log); Truth tr = new Truth(init);
        int wrongDecisions = 0, wrongShown = 0, negative = 0, oversold = 0, unbalanced = 0, heldNeg = 0, staleAudit = 0, crashes = 0;
        Map<String, Integer> outcome = new TreeMap<>(); int idx = 0, checkouts = 0, queries = 0, pays = 0;
        if (dump != null) { dump.println("W " + name); for (int s = 0; s < STORES; s++) { StringBuilder b = new StringBuilder("I " + s); for (int v : init[s]) b.append(' ').append(v); dump.println(b); } }
        for (int t = 0; t <= 3 * 3600 + 1000; t++) {
            sv.tick(t);
            while (idx < in.size() && in.get(idx).t() == t) {
                In e = in.get(idx++); String got, want;
                switch (e.kind()) {
                    case CHECKOUT -> { got = sv.checkout(t, e.req(), e.store(), e.sku(), e.qty()); want = tr.checkout(t, e.req(), e.store(), e.sku(), e.qty()); checkouts++; }
                    case PAY_OK -> { got = sv.payOk(e.req()); want = tr.payOk(t, e.req()); pays++; }
                    case PAY_FAIL -> { got = sv.payFail(e.req()); want = tr.payFail(t, e.req()); pays++; }
                    case RESTOCK -> { sv.restock(e.store(), e.sku()[0], e.qty()[0]); tr.stockEvents.add(new int[]{t, e.store(), e.sku()[0], e.qty()[0]}); got = want = "ok"; }
                    case DAMAGE -> { got = "" + sv.damage(e.store(), e.sku()[0], e.qty()[0]); want = "" + tr.damage(t, e.store(), e.sku()[0], e.qty()[0]); }
                    case CRASH -> { sv = new Service(sv.log); crashes++; got = want = "ok"; }        // memory lost: rebuilt from the log alone
                    default -> { got = "" + Math.max(0, sv.avail[e.store()][e.sku()[0]]); want = "" + tr.avail(e.store(), e.sku()[0], t); queries++; if (!got.equals(want)) wrongShown++; }
                }
                if (e.kind() <= PAY_FAIL || e.kind() == DAMAGE) { if (!got.equals(want)) wrongDecisions++; }
                if (dump != null) dump.println(e.t() + " " + e.kind() + " " + e.req() + " " + e.store() + " " + (e.sku() == null ? "-" : join(e.sku())) + " " + (e.qty() == null ? "-" : join(e.qty())) + " " + got);
            }
            if (t % 60 == 0 || t == 3 * 3600 + 1000) for (int s = 0; s < STORES; s++) for (int k = 0; k < SKUS; k++) {   // the audit, every minute
                if (sv.avail[s][k] < 0) negative++;
                if (sv.held[s][k] < 0) heldNeg++;
                if (sv.sold[s][k] > sv.received[s][k] - sv.damaged[s][k]) oversold++;
                if (sv.avail[s][k] + sv.held[s][k] + sv.sold[s][k] + sv.damaged[s][k] != sv.received[s][k]) unbalanced++;
                if (sv.avail[s][k] != tr.avail(s, k, t)) staleAudit++;
            }
        }
        for (int r : tr.state.keySet()) outcome.merge(tr.st(r, 1 << 30), 1, Integer::sum);
        if (print) {
            System.out.printf("%s: %,d inputs (%,d checkouts, %,d payment results, %,d app reads), %d crashes replayed from a %,d-record log%n", name, in.size(), checkouts, pays, queries, crashes, sv.log.size());
            System.out.println("  orders by final state: " + outcome);
            System.out.printf("  checks: wrong decisions %d, wrong stock shown %d, audit (each minute, %d cells): negative %d, held below 0 %d, oversold %d, unbalanced %d, different from truth %d%n",
                wrongDecisions, wrongShown, STORES * SKUS, negative, heldNeg, oversold, unbalanced, staleAudit);
        }
        return new int[]{wrongDecisions, wrongShown, negative, heldNeg, oversold, unbalanced, staleAudit};
    }
    static String join(int[] a) { StringBuilder b = new StringBuilder(); for (int x : a) b.append(b.length() > 0 ? "," : "").append(x); return b.toString(); }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        world("normal evening", 114, false, true); world("Sunday rush", 1140, true, true);
        if (dump != null) { dump.close(); dump = null; }
        System.out.println("planted bugs (each runs both worlds; numbers: decisions, shown, negative, held below 0, oversold, unbalanced, truth):");
        int caught = 0;
        for (int b = 1; b < BUGS.length; b++) {
            BUG = b; int[] x = world("", 114, false, false), y = world("", 1140, true, false); BUG = 0;
            boolean c = Arrays.stream(x).sum() + Arrays.stream(y).sum() > 0; caught += c ? 1 : 0;
            System.out.printf("  %-34s normal %s  rush %s -> %s%n", BUGS[b], Arrays.toString(x), Arrays.toString(y), c ? "caught" : "MISSED");
        }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
normal evening: 9,673 inputs (3,012 checkouts, 2,783 payment results, 3,562 app reads), 3 crashes replayed from a 5,158-record log
  orders by final state: {CANCELLED=258, CONFIRMED=1158, CONFIRMED_LATE=164, EXPIRED=184, REFUNDED=6, SHORT=983}
  checks: wrong decisions 0, wrong stock shown 0, audit (each minute, 120 cells): negative 0, held below 0 0, oversold 0, unbalanced 0, different from truth 0
Sunday rush: 15,225 inputs (5,944 checkouts, 5,486 payment results, 3,535 app reads), 9 crashes replayed from a 7,053-record log
  orders by final state: {CANCELLED=166, CONFIRMED=668, CONFIRMED_LATE=125, EXPIRED=119, REFUNDED=30, SHORT=4289}
  checks: wrong decisions 0, wrong stock shown 0, audit (each minute, 120 cells): negative 0, held below 0 0, oversold 0, unbalanced 0, different from truth 0
planted bugs (each runs both worlds; numbers: decisions, shown, negative, held below 0, oversold, unbalanced, truth):
  NO_IDEMPOTENCY                     normal [149, 933, 0, 0, 0, 0, 6428]  rush [517, 385, 0, 0, 0, 0, 2714] -> caught
  PARTIAL_HOLD_KEPT                  normal [365, 1795, 0, 0, 0, 0, 12343]  rush [1482, 522, 0, 0, 0, 0, 3624] -> caught
  HOLD_NEVER_EXPIRES                 normal [542, 2141, 0, 0, 0, 0, 14349]  rush [689, 447, 0, 0, 0, 0, 2959] -> caught
  LATE_PAY_NO_RECHECK                normal [32, 295, 386, 0, 382, 0, 2592]  rush [300, 286, 863, 0, 856, 0, 2756] -> caught
  FAIL_KEEPS_HOLD                    normal [314, 2192, 0, 0, 0, 0, 14823]  rush [527, 435, 0, 0, 0, 0, 2916] -> caught
  DUP_WEBHOOK_COMMITS_TWICE          normal [333, 2124, 422, 0, 417, 0, 14698]  rush [367, 368, 560, 0, 540, 0, 3089] -> caught
  EXPIRY_ONE_SECOND_LATE             normal [68, 2, 0, 0, 0, 0, 6]  rush [53, 1, 0, 0, 0, 0, 5] -> caught
  RESTOCK_NOT_LOGGED                 normal [1186, 1954, 2717, 0, 2707, 0, 13840]  rush [1639, 507, 4316, 0, 4292, 0, 5586] -> caught
  DAMAGE_NOT_CLAMPED                 normal [7, 11, 276, 0, 276, 0, 407]  rush [232, 239, 725, 0, 723, 0, 2421] -> caught
  FAIL_AFTER_EXPIRY_RELEASES_AGAIN   normal [113, 1223, 0, 6863, 1321, 0, 8650]  rush [134, 215, 0, 2052, 946, 0, 1572] -> caught
10/10 planted bugs caught
```

How to read it:
- **Normal evening:** 3,012 checkouts (with the retries), 1,158 orders confirmed in time, 164 confirmed late, 6 refunded, 258 cancelled, 184 expired with no payment, 983 short. Three crashes, each rebuilt from the log. Every check is 0.
- **Sunday rush:** 5,944 checkouts on 12 hot products, 4,289 short: scarcity is the normal state of a rush, and the rules must stay exact through it. 30 refunds: late payments that found the shelf empty. Nine crashes. Every check is 0.
- **Planted bugs** (wrong decisions, wrong stock shown, then the minute audit):
  - `NO_IDEMPOTENCY`: a second tap takes a second hold for the same order, and the first one is never released: stock disappears (149 and 517 wrong decisions).
  - `PARTIAL_HOLD_KEPT`: a short order keeps the items that fitted before the first short one. Nothing is oversold, but other customers are refused for 5 minutes (365 and 1,482).
  - `HOLD_NEVER_EXPIRES`: no sweeper: abandoned holds keep their units for ever (542 and 689).
  - `LATE_PAY_NO_RECHECK`: a late success is confirmed without looking: **oversold** in 382 and 856 audited cells, available below 0.
  - `FAIL_KEEPS_HOLD`: a failed payment leaves the units held until expiry (314 and 527).
  - `DUP_WEBHOOK_COMMITS_TWICE`: a repeated success sells the units again: oversold (417 and 540).
  - `EXPIRY_ONE_SECOND_LATE`: `<` instead of `≤` in the sweeper: a hold lives one second too long. Small (68 and 53 decisions), and only because some payments land on that exact second.
  - `RESTOCK_NOT_LOGGED`: restocks change memory but not the log: everything is right **until the first crash**, then the restocked units vanish and earlier sales become oversells (2,707 and 4,292 cells).
  - `DAMAGE_NOT_CLAMPED`: damage removes units that are held: available goes below 0 (276 and 725 cells).
  - `FAIL_AFTER_EXPIRY_RELEASES_AGAIN`: a failure after expiry gives the units back a **second** time: units appear from nowhere, held goes below 0 (6,863 and 2,052 cells) and later buyers are sold stock that isn't there.
- **The balance check never fired**, not even with a bug. Every change in this design moves units between columns, so the sum can only break if the log itself loses or doubles part of a change. It is still worth running in production: it is the cheapest alarm for a corrupted log or a hand-edited row.

**The independent check** (`java QcSim dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check: replay QcSim's dumped inputs in Python with plain counters and an expiry sweep, and compare every answer the Java service gave.
import sys
TTL = int(sys.argv[2]) if len(sys.argv) > 2 else 300   # the hold length; pass 299 to see the check disagree
def run(lines):
    stock, orders, n, same = {}, {}, 0, 0
    def fits(s, ks, qs): return all(stock[s, k] >= q for k, q in zip(ks, qs))
    def take(s, ks, qs, sign):
        for k, q in zip(ks, qs): stock[s, k] -= sign * q
    for l in lines:
        if l[0] == 'I': p = l.split(); s = int(p[1]); [stock.__setitem__((s, k), int(v)) for k, v in enumerate(p[2:])]; continue
        t, kind, req, s, ks, qs, got = l.split(); t, kind, req, s = int(t), int(kind), int(req), int(s)
        for o in orders.values():                                           # holds whose time is up are released first
            if o['state'] == 'HELD' and o['exp'] <= t: o['state'] = 'EXPIRED'; take(o['s'], o['ks'], o['qs'], -1)
        ks = [int(x) for x in ks.split(',')] if ks != '-' else []; qs = [int(x) for x in qs.split(',')] if qs != '-' else []
        if kind == 0:
            if req in orders: want = 'SHORT' if orders[req]['state'] == 'SHORT' else 'HELD'
            elif fits(s, ks, qs): orders[req] = dict(s=s, ks=ks, qs=qs, exp=t + TTL, state='HELD'); take(s, ks, qs, 1); want = 'HELD'
            else: orders[req] = dict(state='SHORT'); want = 'SHORT'
        elif kind in (1, 2):
            o = orders.get(req)
            if o is None or o['state'] == 'SHORT': want = 'NO_ORDER'
            else:
                if kind == 1 and o['state'] == 'HELD': o['state'] = 'CONFIRMED'
                elif kind == 1 and o['state'] == 'EXPIRED':
                    if fits(o['s'], o['ks'], o['qs']): take(o['s'], o['ks'], o['qs'], 1); o['state'] = 'CONFIRMED_LATE'
                    else: o['state'] = 'REFUNDED'
                elif kind == 2 and o['state'] == 'HELD': take(o['s'], o['ks'], o['qs'], -1); o['state'] = 'CANCELLED'
                elif kind == 2 and o['state'] == 'EXPIRED': o['state'] = 'CANCELLED'
                want = o['state']
        elif kind == 3: stock[s, ks[0]] += qs[0]; want = 'ok'
        elif kind == 4: m = min(qs[0], stock[s, ks[0]]); stock[s, ks[0]] -= m; want = str(m)
        elif kind == 5: want = 'ok'                                          # a crash changes nothing in the rules
        else: want = str(stock[s, ks[0]])
        n += 1; same += want == got
    return n, same
W, cur = [], None
for l in open(sys.argv[1]).read().split('\n'):
    if l.startswith('W '): cur = [l[2:], []]; W.append(cur)
    elif l: cur[1].append(l)
for name, lines in W:
    n, same = run(lines); print(f'{name}: {n:,} answers, Python equal {same:,}')
```

```text
normal evening: 9,673 answers, Python equal 9,673
Sunday rush: 15,225 answers, Python equal 15,225
```

With a 299 s hold (`python3 xcheck.py dump.txt 299`) it disagrees on 2 and 78 answers, so it can tell the difference.

## 10. Deep dive: holds and their expiry
- **Two ways to end a hold on time:** a **sweeper** (a sorted map by expiry; each second, take everything at the front with `expires_at ≤ now`), or **lazy expiry** (each read first ends any expired hold it touches). The sweeper puts the stock back on the shelf even if nobody reads; lazy expiry makes reads right even if the sweeper is late. Use both in production; the simulation uses the sweeper and checks the boundary exactly.
- **The boundary is a rule, not an accident:** alive while `now < expires_at`. The `EXPIRY_ONE_SECOND_LATE` bug shows that one second matters exactly when a payment lands on it.
- **Show the customer the same clock:** the checkout answer carries `expires_at`; the app counts down from it. If the app says "1 s left" and the server says "expired", the customer pays and gets a refund.
- **Extend, don't re-hold:** if the payment app reports "still processing" (a pending UPI request), extending the hold once (say to 600 s) is kinder than a refund; it's one more log record (`extend`), and the same sweeper. (Not modelled today.)
- **Cost:** one sorted-map entry per hold, O(log n) to add, O(1) per hold to expire; at 13,000 holds that's nothing.

## 11. Deep dive: locking a store's stock, timed
A hold must check and change several products **atomically**: if two orders both see "1 milk left" and both take it, the store oversells. Three ways, timed with 8 threads taking 2,000,000 orders of 1 to 4 products from one store:
- **One lock per store** (`synchronized`): simplest; every order waits for the one before.
- **One lock per product**, always taken in the **same order** (sorted product ids, so two orders can't wait for each other for ever: no deadlock).
- **Compare-and-set (CAS) per product**, giving back what it took if a later product is short. No locks, but another order may see the units "taken" for a moment.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;
// Three ways to take all-or-nothing holds on one store's stock from 8 threads at once. Each order wants 1 to 4 products, 1 unit each.
public class QcBench {
    interface Store { boolean take(int[] k); int left(int k); }
    static final class Sync implements Store { final int[] a; Sync(int n, int s) { a = new int[n]; Arrays.fill(a, s); }
        public synchronized boolean take(int[] k) { for (int x : k) if (a[x] < 1) return false; for (int x : k) a[x]--; return true; }
        public synchronized int left(int k) { return a[k]; } }
    static final class Locks implements Store { final int[] a; final ReentrantLock[] l; Locks(int n, int s) { a = new int[n]; Arrays.fill(a, s); l = new ReentrantLock[n]; for (int i = 0; i < n; i++) l[i] = new ReentrantLock(); }
        public boolean take(int[] k) { for (int x : k) l[x].lock();                 // k is sorted: locks always taken in the same order, so no deadlock
            try { for (int x : k) if (a[x] < 1) return false; for (int x : k) a[x]--; return true; } finally { for (int x : k) l[x].unlock(); } }
        public int left(int k) { l[k].lock(); try { return a[k]; } finally { l[k].unlock(); } } }
    static final class Cas implements Store { final AtomicIntegerArray a; Cas(int n, int s) { a = new AtomicIntegerArray(n); for (int i = 0; i < n; i++) a.set(i, s); }
        public boolean take(int[] k) { for (int i = 0; i < k.length; i++) {
                int v; do { v = a.get(k[i]); if (v < 1) { for (int j = 0; j < i; j++) a.incrementAndGet(k[j]); return false; } } while (!a.compareAndSet(k[i], v, v - 1)); }
            return true; }                                                         // a failed order gives back what it took (others may see it briefly)
        public int left(int k) { return a.get(k); } }
    public static void main(String[] x) throws Exception {
        int N = 40, OR = 2_000_000, T = 8; Random R = new Random(1141);
        for (boolean hot : new boolean[]{false, true}) {
            int[][] orders = new int[OR][];
            for (int i = 0; i < OR; i++) { TreeSet<Integer> s = new TreeSet<>(); int n = 1 + R.nextInt(4); if (hot) s.add(0); while (s.size() < n) s.add(R.nextInt(N));
                orders[i] = s.stream().mapToInt(Integer::intValue).toArray(); }
            int stock = hot ? OR : OR / 8;                                           // enough for every order: we time the locking, not running out
            System.out.println(hot ? "every order wants product 0 (milk in the morning):" : "orders spread over 40 products:");
            for (int r = 0; r < 3; r++) for (String name : new String[]{"one lock per store (synchronized)", "one lock per product, taken in order", "CAS per product, give back on failure"}) {
                Store st = name.startsWith("one lock per store") ? new Sync(N, stock) : name.startsWith("one lock per product") ? new Locks(N, stock) : new Cas(N, stock);
                long[] res = time(st, orders, T); if (r < 2) continue;
                long left = 0; for (int k = 0; k < N; k++) left += st.left(k);
                long want = (long) N * stock - res[1];
                System.out.printf("  %-40s %6.0f ns per order (8 threads), %,d orders held, units balance %s%n", name, res[0] / (double) OR, res[2], left == want ? "ok" : "BROKEN");
            }
        }
    }
    static long[] time(Store st, int[][] orders, int threads) throws Exception {
        AtomicLong ok = new AtomicLong(), units = new AtomicLong(); ExecutorService ex = Executors.newFixedThreadPool(threads); CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>(); int per = orders.length / threads;
        for (int t = 0; t < threads; t++) { int from = t * per; fs.add(ex.submit(() -> { go.await(); long c = 0, u = 0; for (int i = from; i < from + per; i++) if (st.take(orders[i])) { c++; u += orders[i].length; } ok.addAndGet(c); units.addAndGet(u); return null; })); }
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> f : fs) f.get(); long d = System.nanoTime() - t0; ex.shutdown();
        return new long[]{d, units.get(), ok.get()};
    }
}
```

Real output (JDK 21):

```text
orders spread over 40 products:
  one lock per store (synchronized)           243 ns per order (8 threads), 2,000,000 orders held, units balance ok
  one lock per product, taken in order        361 ns per order (8 threads), 2,000,000 orders held, units balance ok
  CAS per product, give back on failure       189 ns per order (8 threads), 2,000,000 orders held, units balance ok
every order wants product 0 (milk in the morning):
  one lock per store (synchronized)           351 ns per order (8 threads), 2,000,000 orders held, units balance ok
  one lock per product, taken in order         86 ns per order (8 threads), 2,000,000 orders held, units balance ok
  CAS per product, give back on failure       138 ns per order (8 threads), 2,000,000 orders held, units balance ok
```

Ranges over 7 runs (ns per order, 8 threads):

| Way | Orders spread over 40 products | Every order wants product 0 |
|---|---|---|
| one lock per store | 243–289 | 209–351 |
| one lock per product, in order | 355–377 | 82–86 |
| CAS per product, give back | 73–197 | 74–202 |

What it shows:
- **Every way is fast enough by a factor of millions:** a store sees a checkout every 15 s (section 4), and even the slowest way handles a few million a second. The busiest store at 10× still needs one every 1.5 s.
- **So use one lock per store** (or one thread per store reading a queue): it's the simplest to get right, it makes a multi-product hold trivially all-or-nothing, and the log records come out in one clear order.
- **Finer locking isn't automatically faster:** taking 2 to 4 product locks per order cost more than one store lock when orders were spread out; when every order wanted product 0, the per-product locks were cheap because they queue on that one lock. CAS was fastest when spread out. These are this box's numbers, not a law.
- **Every run kept the units balanced** (taken units = stock decrease) for all three: the bench checks it at the end.

## 12. Deep dive: the write-ahead log and crashes
- **The rule:** append the change, then apply it. The in-memory table is never ahead of the log.
- **Replay:** a new instance starts empty and applies every record in order. Because each record says exactly what changed (including `release ... EXPIRED`, written by the sweeper), replay needs no clock and no guessing.
- **What the bug showed:** `RESTOCK_NOT_LOGGED` is invisible until a crash, and then wrong in thousands of places. Any change that skips the log is a time bomb. Test with crashes.
- **Snapshots:** replaying a whole history gets slow; write a snapshot of the table every N records and replay only the tail (from memory, this is what Kafka-style compacted topics or database checkpoints do).
- **Replicas:** a standby applies the same log; on failover it continues from the last record. Two writers for one store must be prevented (a lease with a fencing token, LLD Day 50).

## 13. Failures
| Failure | What happens | What saves you |
|---|---|---|
| Stock service crashes | memory lost | rebuild from the log (checked 3 and 9 times) |
| Customer taps Pay twice | same request id | the first answer is returned |
| Webhook delivered twice | same order, same result | state machine: a repeat changes nothing |
| Payment result never comes | hold sits | the sweeper releases it at 300 s |
| Payment arrives after expiry | units may be gone | re-check: confirm late or refund |
| Both "failed" and later "success" arrive | contradictory | the first applied result wins; the later success on a CANCELLED order changes nothing and must trigger a refund in the payment system (out of scope) |
| Picker finds broken eggs | fewer units | damage removes only available units |
| Badge cache is stale | "in stock" shown for a sold-out item | checkout reads the truth and says SHORT with the items |
| Store's shard moves | two owners briefly | a lease and fencing token on the log |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `TreeMap<Long, List<Order>>` + `firstKey`, `pollFirstEntry` | the expiry index: the earliest expiry first |
| `HashMap.computeIfAbsent` | a list per expiry second, created on first use |
| `record In(...)` | one immutable input event |
| `List.sort(Comparator.comparingInt(In::t))` | a **stable** sort: inputs in the same second keep their order |
| `Random(seed).ints(0, n).distinct().limit(k)` | k distinct products for an order |
| `synchronized` method | one lock per store in the bench |
| `ReentrantLock` | one lock per product, taken in sorted order |
| `AtomicIntegerArray.compareAndSet` | CAS per product |
| `ExecutorService`, `CountDownLatch`, `Future.get` | 8 threads started together, then joined |

## 15. Common mistakes
1. **Check, then act, without a lock:** "is there 1 milk? yes; take it" in two steps lets two orders take the last milk.
2. **Holding items one by one and not undoing on a shortage** (`PARTIAL_HOLD_KEPT`).
3. **No expiry for holds,** or expiry only when someone reads.
4. **Confirming a late payment without checking the shelf** (`LATE_PAY_NO_RECHECK`).
5. **Treating webhooks as exactly-once** (`DUP_WEBHOOK_COMMITS_TWICE`).
6. **No idempotency key on checkout** (`NO_IDEMPOTENCY`).
7. **Releasing twice:** on expiry and again on the failure after it.
8. **One global stock table with cross-store transactions**, when every order belongs to one store.
9. **Using the cached badge to decide a hold.**
10. **Any state change that bypasses the log** (`RESTOCK_NOT_LOGGED`).
11. **Off-by-one at the expiry second,** and a client countdown that disagrees with the server.

## 16. Every-corner checklist
- [ ] All items held or none; the short answer lists every short item.
- [ ] Hold alive while `now < expires_at`; released at exactly `expires_at`.
- [ ] Success on HELD → CONFIRMED; on EXPIRED → re-check: CONFIRMED_LATE or REFUNDED.
- [ ] Failure on HELD → release; on EXPIRED → no second release.
- [ ] A repeated checkout (same request id) or a repeated result: same answer, no change.
- [ ] Damage only from available; restock grows available and received.
- [ ] Audit: nothing negative, sold ≤ received − damaged, columns add up.
- [ ] Every change logged before applied; replay rebuilds exactly; crash tests in CI.
- [ ] Badges stale by seconds at most; checkout never uses them.

## 17. Interview questions with answers
1. **How do you prevent overselling?** One owner per store, every change under one lock (or one thread), all-or-nothing holds that check every item, and a re-check for late payments. Audit `sold ≤ received − damaged`.
2. **Why hold at checkout and not at add-to-cart?** Carts are abandoned often; holds there would lock stock for browsers. Holding at checkout keeps holds few and short.
3. **The payment came after the hold expired. Now what?** Re-check: if the units are on the shelf, take them and confirm late; if not, refund. Never confirm blindly.
4. **How do you make checkout idempotent?** The app sends a request id per tap; the server stores the first answer by that id and returns it for any repeat.
5. **How do webhooks get handled safely?** A state machine per order: each result is applied only in the state where it means something; repeats return the current state.
6. **How do holds expire?** A sweeper on a sorted map by expiry, plus lazy checks at read time; the boundary rule is `now < expires_at`.
7. **How do you rebuild stock after a crash?** Replay the write-ahead log (from a snapshot); every change, including expiries, is a record.
8. **How do you partition?** By store: one store's stock is small and all its orders are local, so no distributed transaction is ever needed.
9. **How do you serve "in stock" badges at millions of reads a second?** A per-store cache refreshed every few seconds, or pushed on change; checkout reads the truth.
10. **Per-store lock or per-product locks?** Per store: the rate per store is tiny, and one lock makes multi-product holds trivially atomic. Per-product locks (in sorted order) only if one store becomes truly hot.

## 18. Scenario-based questions
1. **"A 6 AM milk rush: 'out of stock' shows for milk that's on the shelf."** Abandoned holds: shorten the hold for low-stock hot items, or extend only on "payment pending".
2. **"Customers were charged and then refunded for the same eggs."** Late payments after expiry with the shelf empty: the hold was too short for UPI; measure payment times and tune the TTL.
3. **"After a deploy, a store shows 40 more chocolates than it has."** A failure after expiry released a second time; replay the log with the fixed code, and add the "held below 0" alarm.
4. **"After a crash, counts went wrong only for products restocked that day."** Restocks weren't logged. Make every change go through one `write` path.
5. **"Two pickers in one store report the same broken jar."** Damage requests need their own idempotency key, like checkout.
6. **"A ₹1 mango flash sale in one store."** Thousands of checkouts a second on one product: put a queue in front (a virtual waiting room, Day 90) and hold one unit per customer.

## 19. Practice tasks and quick revision
**Practice:** [Day 114 practice problems](day-114-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems (all-or-nothing holds, hold expiry, idempotent checkout, payment outcomes, the stock audit, and holds alive at once).

**Tasks:**
1. Add **"extend on pending"**: a `pending` webhook extends a live hold once to 600 s. What new records, rules and checks do you need?
2. Add **substitutions**: when milk is short, offer another brand. Where does the offer live, and does it need a new hold?
3. Make the badge cache **push** "out of stock" within 1 s. What sends it, and to whom?

**Quick revision:**
- Partition by store; one owner and one lock per store; log first, then apply.
- Available → held → sold, or → damaged; received = sum of the four.
- Hold all items or none, for 300 s; alive while `now < expires_at`.
- Success: HELD → CONFIRMED; EXPIRED → re-check → CONFIRMED_LATE or REFUNDED. Failure: HELD → release; EXPIRED → nothing.
- Repeats (checkout id, webhook) change nothing.
- Badges from a cache; checkout from the truth.
