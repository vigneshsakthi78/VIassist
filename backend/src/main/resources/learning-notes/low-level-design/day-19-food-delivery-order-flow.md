# Day 19: Design a Food Delivery Order Flow (Swiggy-Style)

**Goal:** design the core of a food delivery app: a single-restaurant cart, a transparent bill (items, coupon, tax, distance fee), an order **state machine** with notifications, cancellation and refunds, and **delivery-partner assignment** (nearest free rider, atomic claim, a waiting list when nobody is free). Proved with 13 tests (including a forced race) and 6 mutants.

**Run:** `java FoodDeliveryLld.java` on JDK 21. **Practice set:** [Day 19 practice problems](day-19-practice-problems.md).

---

## 1. Words you need today
> **In one line:** food-delivery and design vocabulary.
>
> **Picture:** a phone showing a cart, a bill, and a rider icon moving on a map.

| Word | Meaning |
|---|---|
| cart | items the customer is about to order; here all from one restaurant |
| subtotal | price × quantity summed over items, before discounts, tax and fees |
| coupon | a discount rule, e.g. "Rs 100 off on orders above Rs 500" |
| GST (tax) | here 5% on the food amount after discount, rounded to the nearest paisa |
| delivery fee | Rs 20 + Rs 5 per started km between restaurant and customer |
| paise | 1/100 of a rupee; money is stored as whole paise to avoid floating-point errors |
| order status | PLACED, ACCEPTED, PREPARING, READY, PICKED_UP, DELIVERED, or CANCELLED |
| transition table | a map from each status to the statuses it may move to |
| delivery partner (rider) | the person who picks up and delivers the order |
| assignment | choosing a rider for an order; here the nearest free one |
| atomic claim | choosing a rider and marking them busy as one indivisible step |
| waiting list | orders accepted while no rider was free; served first come, first served |
| observer | a listener told about every status change (push notifications) |

## 2. Requirements
> **In one line:** order from one restaurant, pay a clear bill, track the order, cancel early, and get a rider fast.
>
> **Picture:** the order-tracking screen.

**Questions to ask:** One restaurant per cart? Pricing rules (tax, fees, coupons, surge)? Who can cancel and until when? Refund rules? When is a rider assigned? How is a rider chosen? What if none is free? Notifications? Payments in scope?

**Functional (agreed):**

1. A cart holds items from exactly one restaurant; closed restaurants take no orders.
2. Bill = subtotal − coupon + 5% tax on (subtotal − coupon) + delivery fee; priced once at checkout.
3. Status flow PLACED → ACCEPTED → PREPARING → READY → PICKED_UP → DELIVERED; skipping is refused.
4. Cancel (by restaurant or customer) is allowed in PLACED and ACCEPTED only, with a full refund.
5. On ACCEPTED, assign the nearest free rider to the restaurant; if none, the order waits; a freed rider takes the oldest waiting order.
6. The customer is notified on every change.

**Non-functional:** two orders can never get the same rider; money in integer paise; status changes go through one method.

**Out of scope:** payments gateway, surge pricing, batching two orders per rider, ETA, ratings (practice set).

## 3. Entities and responsibilities
> **In one line:** the cart collects, pricing calculates, the platform runs the order's life and the riders.
>
> **Picture:** the app's three screens: cart, bill, tracking.

| Class | Responsibility |
|---|---|
| `Point` | position with a km distance |
| `MenuItem`, `Restaurant` | menu, location, open flag |
| `Cart` | single-restaurant rule, quantities, subtotal |
| `Coupon` / `FlatOff` | discount strategy with a minimum order |
| `Pricing`, `Bill` | the bill breakdown |
| `Status`, `NEXT` | statuses and the transition table |
| `Order` | cart, bill, status, rider, refund, notifications |
| `Partner` | rider id, position, busy flag |
| `Platform` | `place`, `move` (the only status changer), `assign`, `claimNearest`, `release`, waiting list |

## 4. Class diagram
> **In one line:** the platform creates orders from carts, prices them, moves them through statuses and assigns partners.
>
> **Picture:** a control room with a map of riders.

```mermaid
classDiagram
    class Restaurant {
        +id
        +at Point
        +open
        +menu
    }
    class MenuItem {
        +id
        +name
        +price
    }
    class Cart {
        +restaurant
        +lines
        +add(restaurant, itemId, qty)
        +subtotal() long
    }
    class Coupon {
        <<interface>>
        +discount(subtotal) long
    }
    class FlatOff
    class Pricing {
        +bill(cart, customer, coupon) Bill
    }
    class Bill {
        +subtotal
        +discount
        +tax
        +deliveryFee
        +total
    }
    class Order {
        +id
        +status Status
        +partner
        +refunded
        +notifications
    }
    class Partner {
        +id
        +at
        +busy
    }
    class Platform {
        +place(cart, customer, coupon) Order
        +move(order, status)
        -assign(order)
        -claimNearest(point) Partner
        -release(order)
    }
    Restaurant o-- MenuItem
    Cart --> Restaurant
    Coupon <|.. FlatOff
    Pricing ..> Bill
    Order --> Cart
    Order --> Bill
    Order --> Partner
    Platform o-- Partner
    Platform --> Pricing
    Platform ..> Order
```

## 5. APIs
> **In one line:** add to cart, place, and move; everything else happens inside.
>
> **Picture:** three buttons: "Add", "Place order", and the restaurant/rider app's status buttons.

| Call | Meaning |
|---|---|
| `cart.add(restaurant, "B1", 2)` | add items; refuses a second restaurant |
| `platform.place(cart, customerPoint, coupon)` | price and create the order (PLACED) |
| `platform.move(order, Status.ACCEPTED)` | restaurant accepts; a rider is assigned or the order waits |
| `move(order, PREPARING / READY)` | kitchen updates |
| `move(order, PICKED_UP / DELIVERED)` | rider updates; delivery frees the rider |
| `move(order, CANCELLED)` | only from PLACED or ACCEPTED; full refund |

## 6. Order states
> **In one line:** a straight line with an early exit to CANCELLED.
>
> **Picture:** a progress bar with a "cancel" button that disappears once cooking starts.

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED : restaurant accepts (rider assigned or waiting)
    PLACED --> CANCELLED : restaurant rejects / customer cancels
    ACCEPTED --> PREPARING
    ACCEPTED --> CANCELLED : customer cancels (rider freed)
    PREPARING --> READY
    READY --> PICKED_UP
    PICKED_UP --> DELIVERED : rider freed, next waiting order assigned
    DELIVERED --> [*]
    CANCELLED --> [*]
```

**Key decisions:**

- **Transition table + one `move` method.** All rules in one readable map; side effects (assign, refund, release) in one place.
- **Price once at checkout** and store the bill on the order, so later menu or fee changes do not alter a placed order.
- **Tax after discount**, a common real rule; the test fixes the exact numbers.
- **Assign at ACCEPTED** so the rider travels while the food cooks.
- **Choose + claim under one lock** so two orders cannot take the same rider.
- **Waiting list (FIFO)** instead of failing the order when riders are busy.

## 7. The full program
> **In one line:** cart, pricing, state machine, rider assignment, a demo, 13 tests and 6 mutants.
>
> **Picture:** the app's backend on one page.

```java
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // barrier, executors
import java.util.function.*;                                   // Predicate

public class FoodDeliveryLld {                                 // Day 19: Swiggy-style order flow (cart, pricing, order state machine, partner assignment)
    record Point(double x, double y) { double km(Point o) { return Math.hypot(x - o.x, y - o.y); } } // positions on a simple km grid
    record MenuItem(String id, String name, long price) {}     // price in paise
    static class Restaurant { final String id; final Point at; boolean open = true; final Map<String, MenuItem> menu = new LinkedHashMap<>(); Restaurant(String id, Point at) { this.id = id; this.at = at; } } // a kitchen
    static class Partner { final String id; Point at; boolean busy; Partner(String id, Point at) { this.id = id; this.at = at; } } // a delivery rider

    static class Cart {                                        // one restaurant per cart
        Restaurant restaurant; final Map<MenuItem, Integer> lines = new LinkedHashMap<>(); // item -> quantity
        void add(Restaurant r, String itemId, int qty) {       // add, enforcing the single-restaurant rule
            if (restaurant != null && restaurant != r) throw new IllegalStateException("cart has items from " + restaurant.id + "; clear it first"); // rule
            MenuItem m = r.menu.get(itemId); if (m == null || qty <= 0) throw new IllegalArgumentException("bad item"); // validation
            restaurant = r; lines.merge(m, qty, Integer::sum); // add
        }
        long subtotal() { long s = 0; for (var e : lines.entrySet()) s += e.getKey().price() * e.getValue(); return s; } // items only
    }

    interface Coupon { long discount(long subtotal); }         // strategy
    record FlatOff(long off, long minOrder) implements Coupon { public long discount(long s) { return s >= minOrder ? Math.min(off, s) : 0; } } // e.g. Rs 100 off above Rs 500
    record Bill(long subtotal, long discount, long tax, long deliveryFee, long total) {} // all paise
    static class Pricing {                                     // the bill: items - discount + 5% tax on the discounted amount + distance fee
        Bill bill(Cart c, Point customer, Coupon coupon) {    // one breakdown per order, computed at checkout
            long sub = c.subtotal(), disc = coupon == null ? 0 : discount(coupon, sub); // discount first
            long tax = Math.round((sub - disc) * 0.05);        // 5% GST on what the customer pays for food
            long fee = 2000 + 500 * (long) Math.ceil(c.restaurant.at.km(customer)); // Rs 20 + Rs 5 per started km
            return new Bill(sub, disc, tax, fee, sub - disc + tax + fee); // breakdown
        }
        long discount(Coupon c, long sub) { return c.discount(sub); } // overridable
    }

    enum Status { PLACED, ACCEPTED, PREPARING, READY, PICKED_UP, DELIVERED, CANCELLED } // order lifecycle
    static final Map<Status, Set<Status>> NEXT = Map.of(       // the allowed transitions (a table is easy to review)
        Status.PLACED, EnumSet.of(Status.ACCEPTED, Status.CANCELLED), Status.ACCEPTED, EnumSet.of(Status.PREPARING, Status.CANCELLED), // customer may cancel until preparing starts
        Status.PREPARING, EnumSet.of(Status.READY), Status.READY, EnumSet.of(Status.PICKED_UP), Status.PICKED_UP, EnumSet.of(Status.DELIVERED), // no cancelling once cooking
        Status.DELIVERED, EnumSet.noneOf(Status.class), Status.CANCELLED, EnumSet.noneOf(Status.class)); // terminal states
    static class Order {                                       // one order
        final String id; final Cart cart; final Point customer; final Bill bill; Status status = Status.PLACED; Partner partner; long refunded; // data
        final List<String> notifications = new ArrayList<>();  // what the customer was told
        Order(String id, Cart c, Point p, Bill b) { this.id = id; cart = c; customer = p; bill = b; } // created by the platform
    }

    static class Platform {                                    // the order service
        final List<Partner> partners = new ArrayList<>(); final Deque<Order> waiting = new ArrayDeque<>(); // riders and orders waiting for one
        final Pricing pricing = new Pricing(); int seq = 0;    // shared parts
        volatile Runnable gap = () -> { };                     // test hook inside the claim, to force races
        Order place(Cart c, Point customer, Coupon coupon) {   // checkout
            if (c.restaurant == null || c.lines.isEmpty()) throw new IllegalStateException("empty cart"); // validation
            if (!c.restaurant.open) throw new IllegalStateException("restaurant closed"); // validation
            Order o = new Order("O" + (++seq), c, customer, pricing.bill(c, customer, coupon)); // priced once, at checkout
            notify(o, "placed, pay " + o.bill.total());        // tell the customer
            return o;                                          // pending restaurant acceptance
        }
        void move(Order o, Status to) {                        // the only way to change status
            if (!allowed(o.status, to)) throw new IllegalStateException(o.status + " -> " + to + " not allowed"); // state machine
            o.status = to; notify(o, to.name().toLowerCase()); // apply and notify (observer)
            if (to == Status.ACCEPTED) assign(o);              // find a rider as soon as the kitchen accepts
            if (to == Status.CANCELLED) { o.refunded = o.bill.total(); release(o); } // full refund before cooking
            if (to == Status.DELIVERED) release(o);            // rider free again
        }
        boolean allowed(Status from, Status to) { return NEXT.get(from).contains(to); } // overridable
        void notify(Order o, String msg) { o.notifications.add(msg); } // stands in for push/SMS
        void assign(Order o) {                                 // nearest free rider to the restaurant, claimed atomically
            Partner p = claimNearest(o.cart.restaurant.at);    // may be null
            if (p == null) { waiting.addLast(o); notify(o, "waiting for a rider"); return; } // queue the order
            o.partner = p; notify(o, "rider " + p.id + " assigned"); // done
        }
        Partner claimNearest(Point at) {                       // pick and mark busy in one atomic step
            synchronized (partners) {                          // all claims go through one lock
                Partner best = choose(at); if (best == null) return null; // nobody free
                gap.run();                                     // test hook: pause between choosing and claiming
                best.busy = true; return best;                 // claimed
            }
        }
        Partner choose(Point at) { Partner best = null; for (Partner p : partners) if (!p.busy && (best == null || p.at.km(at) < best.at.km(at))) best = p; return best; } // nearest free
        void release(Order o) {                                // rider finished or order cancelled
            if (o.partner == null) { waiting.remove(o); return; } // a waiting order simply leaves the queue
            synchronized (partners) { o.partner.busy = false; } // free
            Order next = waiting.pollFirst();                  // the oldest waiting order gets the rider
            if (next != null) assign(next);                    // re-run assignment
        }
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // two restaurants, three riders
        Platform platform() { Platform p = make(); p.partners.add(new Partner("far", new Point(9, 9))); p.partners.add(new Partner("near", new Point(1, 1))); p.partners.add(new Partner("mid", new Point(4, 4))); return p; } // order chosen so "first in list" is wrong
        Platform make() { return new Platform(); }             // overridable
        Restaurant biryani() { Restaurant r = new Restaurant("biryani-house", new Point(0, 0)); r.menu.put("B1", new MenuItem("B1", "chicken biryani", 25000)); r.menu.put("D1", new MenuItem("D1", "lassi", 6000)); return r; } // Rs 250, Rs 60
        Restaurant pizza() { Restaurant r = new Restaurant("pizza-point", new Point(5, 0)); r.menu.put("P1", new MenuItem("P1", "margherita", 30000)); return r; } // Rs 300
        Cart cart() { return new Cart(); }                     // overridable
    }
    static class MixedCart extends Kit { @Override Cart cart() { return new Cart() { @Override void add(Restaurant r, String id, int q) { restaurant = r; lines.merge(r.menu.get(id), q, Integer::sum); } }; } } // bug: no single-restaurant rule
    static class AnyTransition extends Kit { @Override Platform make() { return new Platform() { @Override boolean allowed(Status f, Status t) { return f != Status.DELIVERED; } }; } } // bug: state machine ignored
    static class FirstFreeRider extends Kit { @Override Platform make() { return new Platform() { @Override Partner choose(Point at) { for (Partner p : partners) if (!p.busy) return p; return null; } }; } } // bug: not the nearest
    static class UnsafeClaim extends Kit { @Override Platform make() { return new Platform() { @Override Partner claimNearest(Point at) { Partner best = choose(at); if (best == null) return null; gap.run(); best.busy = true; return best; } }; } } // bug: choose and claim not atomic
    static class WaitingIgnored extends Kit { @Override Platform make() { return new Platform() { @Override void release(Order o) { if (o.partner != null) synchronized (partners) { o.partner.busy = false; } } }; } } // bug: waiting orders never served

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static void rendezvous(CyclicBarrier b) { try { b.await(500, TimeUnit.MILLISECONDS); } catch (Exception e) { /* timeout: the other thread waits on the lock, as it should */ } } // forced race helper
    static Order order(Kit k, Platform p, Point at) { Cart c = k.cart(); c.add(k.biryani(), "B1", 2); return p.place(c, at, null); } // Rs 500 of biryani
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one per rule
        TESTS.put("cart refuses a second restaurant", k -> { Cart c = k.cart(); c.add(k.biryani(), "B1", 1); return throwsIt(() -> c.add(k.pizza(), "P1", 1)); }); // single restaurant
        TESTS.put("bill: items - coupon + 5% tax + distance fee", k -> { Platform p = k.platform(); Cart c = k.cart(); Restaurant r = k.biryani(); c.add(r, "B1", 2); c.add(r, "D1", 1); Bill b = p.place(c, new Point(3, 4), new FlatOff(10000, 50000)).bill; return b.equals(new Bill(56000, 10000, 2300, 4500, 52800)); }); // 560 - 100 + 23 + (20 + 5x5)
        TESTS.put("coupon below its minimum order gives nothing", k -> { Platform p = k.platform(); Cart c = k.cart(); c.add(k.biryani(), "B1", 1); return p.place(c, new Point(0, 1), new FlatOff(10000, 50000)).bill.discount() == 0; }); // Rs 250 < Rs 500
        TESTS.put("happy path notifies every step in order", k -> { Platform p = k.platform(); Order o = order(k, p, new Point(0, 2)); for (Status s : List.of(Status.ACCEPTED, Status.PREPARING, Status.READY, Status.PICKED_UP, Status.DELIVERED)) p.move(o, s); return o.notifications.equals(List.of("placed, pay 55500", "accepted", "rider near assigned", "preparing", "ready", "picked_up", "delivered")); }); // Rs 500 + 5% = 25 + fee 20 + 5x2 km = 555
        TESTS.put("skipping states is refused", k -> { Platform p = k.platform(); Order o = order(k, p, new Point(0, 1)); return throwsIt(() -> p.move(o, Status.PICKED_UP)) && o.status == Status.PLACED; }); // PLACED -> PICKED_UP
        TESTS.put("cancel before cooking refunds in full and frees the rider", k -> { Platform p = k.platform(); Order o = order(k, p, new Point(0, 1)); p.move(o, Status.ACCEPTED); p.move(o, Status.CANCELLED); return o.refunded == o.bill.total() && !o.partner.busy; }); // refund
        TESTS.put("no cancelling once picked up", k -> { Platform p = k.platform(); Order o = order(k, p, new Point(0, 1)); for (Status s : List.of(Status.ACCEPTED, Status.PREPARING, Status.READY, Status.PICKED_UP)) p.move(o, s); return throwsIt(() -> p.move(o, Status.CANCELLED)); }); // too late
        TESTS.put("restaurant rejection cancels with a refund", k -> { Platform p = k.platform(); Order o = order(k, p, new Point(0, 1)); p.move(o, Status.CANCELLED); return o.status == Status.CANCELLED && o.refunded > 0 && o.partner == null; }); // PLACED -> CANCELLED
        TESTS.put("nearest free rider is assigned", k -> { Platform p = k.platform(); Order o = order(k, p, new Point(0, 1)); p.move(o, Status.ACCEPTED); return o.partner.id.equals("near"); }); // (1,1) is closest to (0,0)
        TESTS.put("busy riders are skipped, freed riders reused", k -> { Platform p = k.platform(); Order a = order(k, p, new Point(0, 1)), b = order(k, p, new Point(0, 1)); p.move(a, Status.ACCEPTED); p.move(b, Status.ACCEPTED); return a.partner.id.equals("near") && b.partner.id.equals("mid"); }); // second nearest
        TESTS.put("with no rider free, the oldest waiting order gets the next one", k -> { Platform p = k.platform(); List<Order> os = new ArrayList<>(); for (int i = 0; i < 5; i++) { Order o = order(k, p, new Point(0, 1)); p.move(o, Status.ACCEPTED); os.add(o); } Order first = os.get(0); for (Status s : List.of(Status.PREPARING, Status.READY, Status.PICKED_UP, Status.DELIVERED)) p.move(first, s); return os.get(3).partner != null && os.get(3).partner.id.equals("near") && os.get(4).partner == null && p.waiting.size() == 1; }); // FIFO waiting list
        TESTS.put("a closed restaurant takes no orders", k -> { Platform p = k.platform(); Restaurant r = k.biryani(); r.open = false; Cart c = k.cart(); c.add(r, "B1", 1); return throwsIt(() -> p.place(c, new Point(0, 1), null)); }); // validation
        TESTS.put("forced race: two orders, one free rider -> one assignment", k -> { Platform p = k.platform(); p.partners.removeIf(x -> !x.id.equals("near")); Order a = order(k, p, new Point(0, 1)), b = order(k, p, new Point(0, 1)); CyclicBarrier bar = new CyclicBarrier(2); p.gap = () -> rendezvous(bar); ExecutorService ex = Executors.newFixedThreadPool(2); try { Future<?> f1 = ex.submit(() -> p.move(a, Status.ACCEPTED)), f2 = ex.submit(() -> p.move(b, Status.ACCEPTED)); f1.get(5, TimeUnit.SECONDS); f2.get(5, TimeUnit.SECONDS); int assigned = (a.partner != null ? 1 : 0) + (b.partner != null ? 1 : 0); return assigned == 1; } catch (Exception e) { return false; } finally { ex.shutdownNow(); p.gap = () -> { }; } }); // atomic claim
    }
    static int failures(Kit kit, boolean print) {              // run all
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = good
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Kit kit = new Kit(); Platform p = kit.platform(); Restaurant r = kit.biryani(); // setup
        Cart c = kit.cart(); c.add(r, "B1", 2); c.add(r, "D1", 1); // Rs 560 of food
        Order o = p.place(c, new Point(3, 4), new FlatOff(10000, 50000)); // 5 km away, Rs 100 off above Rs 500
        System.out.println("demo bill (paise): " + o.bill);    // breakdown
        for (Status s : List.of(Status.ACCEPTED, Status.PREPARING, Status.READY, Status.PICKED_UP, Status.DELIVERED)) p.move(o, s); // full journey
        System.out.println("notifications: " + o.notifications); // observer output
        System.out.println("rider " + o.partner.id + " busy after delivery: " + o.partner.busy); // released
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed; verdicts only, because thread timing varies):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("cart mixes restaurants", new MixedCart()); // 1
        mutants.put("coupon ignores its minimum", new CouponNoMinimum()); // 2
        mutants.put("any status change allowed", new AnyTransition()); // 3
        mutants.put("first free rider, not nearest", new FirstFreeRider()); // 4
        mutants.put("rider chosen and claimed separately", new UnsafeClaim()); // 5
        mutants.put("waiting orders never served", new WaitingIgnored()); // 6
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed" : "SURVIVED")); // verdict
        }
    }
    // mutant 2 lives here because it needs a whole replacement Pricing object
    static class CouponNoMinimum extends Kit { @Override Platform make() { return new Platform() { final Pricing broken = new Pricing() { @Override long discount(Coupon c, long sub) { return c instanceof FlatOff f ? Math.min(f.off(), sub) : c.discount(sub); } }; @Override Order place(Cart c, Point at, Coupon coupon) { Order o = new Order("O" + (++seq), c, at, broken.bill(c, at, coupon)); notify(o, "placed, pay " + o.bill.total()); return o; } }; } } // bug: minimum order ignored
}
```

Real output (JDK 21):

```text
demo bill (paise): Bill[subtotal=56000, discount=10000, tax=2300, deliveryFee=4500, total=52800]
notifications: [placed, pay 52800, accepted, rider near assigned, preparing, ready, picked_up, delivered]
rider near busy after delivery: false
tests on the real design:
  pass  cart refuses a second restaurant
  pass  bill: items - coupon + 5% tax + distance fee
  pass  coupon below its minimum order gives nothing
  pass  happy path notifies every step in order
  pass  skipping states is refused
  pass  cancel before cooking refunds in full and frees the rider
  pass  no cancelling once picked up
  pass  restaurant rejection cancels with a refund
  pass  nearest free rider is assigned
  pass  busy riders are skipped, freed riders reused
  pass  with no rider free, the oldest waiting order gets the next one
  pass  a closed restaurant takes no orders
  pass  forced race: two orders, one free rider -> one assignment
  13/13 passed
mutants (each must be killed; verdicts only, because thread timing varies):
  cart mixes restaurants: killed
  coupon ignores its minimum: killed
  any status change allowed: killed
  first free rider, not nearest: killed
  rider chosen and claimed separately: killed
  waiting orders never served: killed
```

## 8. Dry run of the demo
> **In one line:** a Rs 560 order 5 km away with a Rs 100 coupon costs Rs 528, and the nearest rider delivers it.
>
> **Picture:** the bill on the checkout screen.

Cart: 2 × chicken biryani (Rs 250) + 1 × lassi (Rs 60) from the restaurant at (0, 0). Customer at (3, 4), so the distance is exactly 5 km.

| Line | Calculation | Paise |
|---|---|---|
| subtotal | 2 × 25,000 + 6,000 | 56,000 |
| discount | FlatOff(Rs 100, min Rs 500): 56,000 ≥ 50,000 | 10,000 |
| tax | 5% of (56,000 − 10,000) = 2,300 | 2,300 |
| delivery fee | 2,000 + 500 × ceil(5.0) | 4,500 |
| total | 56,000 − 10,000 + 2,300 + 4,500 | 52,800 |

| Step | Status | Side effect |
|---|---|---|
| place | PLACED | "placed, pay 52800" |
| accept | ACCEPTED | riders: far (9, 9) ≈ 12.7 km, near (1, 1) ≈ 1.4 km, mid (4, 4) ≈ 5.7 km → **near** claimed |
| kitchen | PREPARING, READY | notifications |
| rider | PICKED_UP, DELIVERED | near released (busy = false); waiting list empty |

## 9. Extensibility: likely follow-ups
> **In one line:** pricing, assignment and status rules are all strategies or tables, so they change cheaply.
>
> **Picture:** switches on the control-room wall.

| Follow-up | Change |
|---|---|
| surge pricing | a fee strategy using demand/supply ratio (practice set) |
| partial refunds after cooking | refund policy per status (practice set) |
| rider rejects an order | re-run assignment excluding that rider (practice set) |
| percentage coupons with caps, multiple coupons | more `Coupon` classes; a rule for stacking |
| batching (one rider, two nearby orders) | assignment strategy that considers active routes |
| ETA | prep time + rider travel time; updated on events |
| ratings and tips | new entities attached to delivered orders |

## 10. Concurrency
> **In one line:** thousands of orders compete for the same nearby riders; the claim must be atomic.
>
> **Picture:** two dispatchers both pointing at the same rider on the map.

- `claimNearest` chooses and marks busy inside `synchronized (partners)`. The forced race (`gap` + `CyclicBarrier`) pauses between choosing and claiming; with the lock, the second order waits and finds nobody free, so exactly one is assigned. The "choose then claim separately" mutant assigns the rider twice.
- Real systems: a conditional update (`UPDATE rider SET busy = true WHERE id = ? AND busy = false`) or a per-region dispatcher thread that owns the riders of that area.
- Status changes for one order should be serialised (per-order lock or a single consumer per order id) so "cancel" and "picked up" cannot race; the transition table then rejects the loser.
- The waiting list is touched by release and assign; in production, use a per-region queue owned by the dispatcher.

## 11. Common mistakes
> **In one line:** food-delivery bugs interviewers look for.
>
> **Picture:** a rider sent to two restaurants at once.

- Allowing items from two restaurants in one cart.
- Floating-point rupees (rounding errors); use paise.
- Recomputing the bill later from current prices.
- Status changes scattered across classes with no transition rules.
- Allowing cancellation after the food is cooked or picked up without a policy.
- Picking the first free rider instead of the nearest (or best) one.
- Choosing and claiming a rider in two steps (double assignment).
- Dropping orders when no rider is free instead of queueing them.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the launch checklist for a new city.

- [ ] Single-restaurant cart; closed restaurant; empty cart.
- [ ] Bill numbers exact; coupon minimum; tax after discount; fee per started km.
- [ ] Every allowed and refused transition.
- [ ] Cancel and refund rules; rider freed on cancel.
- [ ] Nearest free rider; busy riders skipped.
- [ ] Waiting list FIFO when riders are busy.
- [ ] Atomic rider claim under a forced race.
- [ ] Notifications in order.

## 13. Interview questions with answers
> **In one line:** order-flow questions.
>
> **Picture:** the interviewer drawing the status bar on the whiteboard.

1. **Why one restaurant per cart?** One kitchen, one pickup, one rider; mixing makes delivery and refunds complicated.
2. **Why store money in paise?** Integers are exact; floating-point sums drift.
3. **Where do status rules live?** In a transition table checked by one `move` method.
4. **When do you assign the rider?** At acceptance, so travel overlaps cooking; some apps wait until food is nearly ready.
5. **How do you choose a rider?** Nearest free rider here; real systems score distance, rating, current load and direction.
6. **How do you avoid assigning one rider twice?** Choose and claim atomically.
7. **What if no rider is free?** Queue the order and assign when one is released, oldest first.
8. **How are refunds decided?** By status: full before cooking, partial or none after (policy object).
9. **Which patterns appear?** State (table), strategy (coupons, pricing, assignment), observer (notifications), facade (platform).
10. **Why price at checkout and store the bill?** The customer agreed to that amount; later changes must not affect it.
11. **How would you add surge pricing?** A fee strategy using current demand and free riders in the area.
12. **How do you notify the customer reliably?** Publish status events to a queue (Day 17); notification services consume them.
13. **How do you handle a rider rejecting an order?** Free them, exclude them for this order, and re-run assignment.
14. **How do you scale assignment?** Partition by geography (city/zone); one dispatcher per zone owns its riders and queue.

## 14. Scenario-based questions
> **In one line:** situations from a real delivery platform.
>
> **Picture:** the operations team's alert channel.

1. **"Two orders show the same rider."** Non-atomic claim.
2. **"The bill was off by one paisa."** Floating-point arithmetic or inconsistent rounding.
3. **"A customer cancelled after pickup and got a full refund."** Transition table missing or bypassed.
4. **"Orders placed at peak sat unassigned forever."** No waiting list or no re-assignment on rider release.
5. **"The coupon applied on a Rs 250 order."** Minimum order not checked.
6. **"Menu price changed and old orders changed too."** Bill recomputed instead of stored.
7. **"Riders from across the city were assigned."** Nearest not computed, or zone limits missing.
8. **"Notifications arrived out of order."** Publish events with sequence numbers per order.

## 15. Quick revision
> **In one line:** the order flow on one screen.
>
> **Picture:** cart → bill → progress bar → rider on a map.

- Cart: one restaurant. Bill: subtotal − coupon + 5% tax + (20 + 5/km) in paise, stored at checkout.
- Status table; one `move`; cancel only before cooking; refunds.
- Assign nearest free rider at ACCEPTED with an atomic claim; FIFO waiting list; release on delivery or cancel.
- Practice: [Day 19 practice problems](day-19-practice-problems.md).
