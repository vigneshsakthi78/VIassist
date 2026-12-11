# Day 23: Design a Coupon and Discount Engine (money as paise, sealed conditions and benefits with pattern-matching switch, a fixed stacking order, caps and half-up rounding, buy-X-get-Y, non-stackable coupons, "best coupon" selection, usage limits per user and overall under many threads, idempotent redemption per order, release on cancel, splitting a discount across lines for refunds)

**Goal:** design the coupon core behind an e-commerce checkout the way interviewers expect: money is a **whole number of paise** (never `double`), each coupon is **conditions + one benefit** modelled as **sealed interfaces** so the compiler checks every kind is handled, coupons are applied in a **fixed stacking order** (item-level, then percent, then flat, then shipping), **pricing is pure** (a quote changes nothing), and **redemption** at checkout is **all-or-nothing, idempotent per order and safe under many threads** (one lock per coupon, taken in code order). Proved with 18 tests (including 32 threads racing for 10 uses) and 7 mutants.

**Run:** `java CouponEngineLld.java` on JDK 21 (about 1 second). **Practice set:** [Day 23 practice problems](day-23-practice-problems.md). Related: [Day 21 digital wallet](day-21-digital-wallet.md) (idempotency keys and lock ordering), [Day 22 meeting room scheduler](day-22-meeting-room-scheduler.md) (half-open windows), [Day 3 design patterns](day-03-design-patterns-for-lld.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 5 Dec 2026; its real output is pasted under it (it was also run 6 more times: 18/18 tests passed and all 7 mutants were killed every time). The small `MoneyRounding` program in §8 was also run.

---

## 1. Words you need today
> **In one line:** the checkout vocabulary this design uses.
>
> **Picture:** the coupon booklet that comes with the newspaper, and the shop's rule card for using it.

| Word | Meaning |
|---|---|
| paise | 1/100 of a rupee; all money is a `long` count of paise, so Rs 10.10 = 1010 |
| subtotal | the sum of line totals (unit price × quantity) before discounts |
| condition | a rule that must hold to use a coupon: minimum cart value, category in cart, first order, validity window |
| benefit | what the coupon gives: percent off (with a cap), flat off, buy X get Y free, free shipping |
| cap | the most a percent coupon may give, e.g. "20% off up to Rs 100" |
| stackable | may be combined with other coupons; a non-stackable coupon must be used alone |
| stacking order | the fixed order coupons are applied in, each on what is left |
| quote | a price calculation for a cart and some codes; changes no counters |
| redemption | using the coupons for a real order: counts a use for each |
| global / per-user limit | total uses allowed / uses allowed per user |
| idempotent | doing it twice has the same effect as once (a retried checkout with the same order id counts once) |
| release | giving uses back when an order is cancelled or payment fails |
| allocation / proration | splitting a cart-level discount across the lines, so a returned item refunds the right amount |
| largest remainder | a way to split whole paise so the parts add up exactly |
| sealed interface | an interface that lists every class allowed to implement it (`permits`) |
| pattern-matching `switch` | `switch (x) { case FlatOff f -> ... }`: picks the case by type and names the value; with a sealed type no `default` is needed |
| check-then-act race | two threads both see "1 use left", both take it |

## 2. Requirements
> **In one line:** agree on the rules before writing classes.
>
> **Picture:** the shopkeeper's rule card pinned next to the till.

Functional:
1. A cart has lines (SKU, category, unit price, quantity), shipping, and the user (first order or not).
2. Coupons have conditions: minimum cart value, a category present, first order only, a validity window `[from, to)`.
3. Benefits: percent off (optionally only on one category, optionally capped), flat off, buy X get Y free on a SKU, free shipping.
4. A quote takes a list of codes and returns the applied discounts, a reason for every rejected code, and the total.
5. A non-stackable coupon cannot be combined with any other coupon.
6. Suggest the single best coupon for a cart.
7. Redeem at checkout: enforce global and per-user limits; a retry with the same order id must not count twice; all codes succeed or none.
8. Release the uses if the order is cancelled.
9. Split a cart-level discount across lines for refunds, exactly to the paisa.

Non-functional: no floating-point money; quotes are fast and side-effect free; correct under concurrent checkouts; new coupon kinds easy to add.

Out of scope (say so): coupon creation UI, fraud scoring, taxes (mention that tax is usually computed on the discounted price).

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the till, the coupon booklet, the rule card and the tally sheet, each on its own.

| Class | Job |
|---|---|
| `Line`, `Cart` | the facts: what is bought, shipping, which user; `subtotal()` |
| `Condition` (sealed: `MinCart`, `InCategory`, `FirstOrder`, `ValidBetween`) | data describing a rule |
| `Benefit` (sealed: `BuyXGetY`, `PercentOff`, `FlatOff`, `FreeShipping`) | data describing a reward; `stage(benefit)` gives its place in the stacking order |
| `Coupon` | code + conditions + benefit + stackable + limits |
| `Quote`, `Applied` | the result of pricing: applied discounts, rejection reasons, total |
| `Usage` | per-coupon counters (overall and per user) with its own lock |
| `Redemption` | which codes an order used (stored by order id for idempotency and release) |
| `CouponService` | validates, prices, picks the best coupon, redeems, releases, allocates |

## 4. Class diagram
> **In one line:** a small core with two sealed families.
>
> **Picture:** a family tree with two branches whose members are all listed by name.

```text
CouponService ──has many──> Coupon ──has──> Condition*  (sealed)
      │                        │               ├─ MinCart(paise)
      │                        │               ├─ InCategory(category)
      │                        │               ├─ FirstOrder()
      │                        │               └─ ValidBetween(from, to)
      │                        └──has one──> Benefit (sealed)
      │                                        ├─ BuyXGetY(sku, buy, free)   stage 0
      │                                        ├─ PercentOff(pct, cap, cat)   stage 1
      │                                        ├─ FlatOff(paise)              stage 2
      │                                        └─ FreeShipping()              stage 3
      ├──has one Usage per coupon (lock, used, byUser)
      ├──has Redemption per orderId
      └──quote(Cart, codes, now) ──> Quote(subtotal, applied[], rejected{}, shipping, total)
```

## 5. APIs
> **In one line:** five methods carry the whole system.
>
> **Picture:** the five buttons on the till.

```text
Quote            quote(cart, codes, now)            -> pure: discounts, reasons, total
Optional<String> best(cart, now)                    -> the single code that saves the most
Redemption       redeem(orderId, userId, codes)     -> counts uses, all-or-nothing, idempotent per orderId
void             release(orderId)                   -> gives the uses back
long[]           allocate(discount, lineTotals)     -> split to the paisa, sums exactly
```
At checkout the order service calls `quote` (to show the price), then `redeem` with the order id **inside the same flow that creates the order**, and `release` if payment fails.

## 6. The key design decisions
> **In one line:** six choices carry the whole design.
>
> **Picture:** six rules painted on the shop wall.

1. **Money is `long` paise.** `double` cannot hold 0.1 exactly (§8 shows 1.15 × 100 becoming 114 paise). Integers are exact; round once, at a known place, with a known rule.
2. **Conditions and benefits are data, decided by a `switch` over sealed types.** Adding a new benefit kind (say "cashback") makes every `switch` that does not handle it fail to compile, so no rule is silently forgotten. (The classic alternative, a `Benefit` interface with an `apply` method per class, is also fine; say why you chose one.)
3. **A fixed stacking order:** item-level (buy X get Y) → percent → flat → shipping, each on what is still left. Percent before flat gives the customer less than flat before percent (10% of 750 vs 10% of 650), so the business must pick, and the code must apply it the same way every time, independent of the order the user typed the codes.
4. **Quote is pure; redeem is the only writer.** Users try many codes; none of that should touch counters. Only checkout counts uses.
5. **Redeem is all-or-nothing and idempotent.** Lock every coupon used (in code order), check every limit, then write every counter. Store the result by order id, so a retried checkout returns the stored result instead of counting again.
6. **Exact splitting for refunds.** Proportional shares are rounded down, then the leftover paise go to the lines with the biggest leftovers, so the parts always add up to the discount.

## 7. The full program
> **In one line:** the whole design, a demo, 18 tests and 7 mutants in one file.
>
> **Picture:** the working model of the checkout counter on a table.

```java
import java.time.LocalDateTime;                                          // coupon validity windows
import java.util.*;                                                      // List, Map, TreeMap, Optional ...
import java.util.concurrent.*;                                           // ConcurrentHashMap, ExecutorService, CountDownLatch
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.*;                                             // Supplier, Predicate

public class CouponEngineLld {
    // ---------- money is a long number of paise (1 rupee = 100 paise): no floating-point errors ----------
    static String rs(long paise) { return String.format("Rs %d.%02d", paise / 100, paise % 100); }

    record Line(String sku, String category, long unitPaise, int qty) { long total() { return unitPaise * qty; } }
    record Cart(String userId, List<Line> lines, long shippingPaise, boolean firstOrder) {
        long subtotal() { long s = 0; for (Line l : lines) s += l.total(); return s; }
    }

    // ---------- conditions: when a coupon may be used (sealed: the compiler knows every kind) ----------
    sealed interface Condition permits MinCart, InCategory, FirstOrder, ValidBetween {}
    record MinCart(long paise) implements Condition {}
    record InCategory(String category) implements Condition {}
    record FirstOrder() implements Condition {}
    record ValidBetween(LocalDateTime from, LocalDateTime to) implements Condition {}   // half-open [from, to)

    // ---------- benefits: what a coupon gives ----------
    sealed interface Benefit permits BuyXGetY, PercentOff, FlatOff, FreeShipping {}
    record BuyXGetY(String sku, int buy, int free) implements Benefit {}               // stage 0: item level
    record PercentOff(int percent, long capPaise, String category) implements Benefit {} // stage 1: category null = whole cart; cap 0 = no cap
    record FlatOff(long paise) implements Benefit {}                                    // stage 2
    record FreeShipping() implements Benefit {}                                         // stage 3: on shipping only
    static int stage(Benefit b) { return switch (b) { case BuyXGetY x -> 0; case PercentOff p -> 1; case FlatOff f -> 2; case FreeShipping s -> 3; }; }

    record Coupon(String code, List<Condition> conditions, Benefit benefit, boolean stackable, int globalLimit, int perUserLimit) {}
    record Applied(String code, long discountPaise) {}
    record Quote(long subtotal, List<Applied> applied, Map<String, String> rejected, long shipping, long total) {}
    static class CouponException extends RuntimeException { CouponException(String m) { super(m); } }

    // ---------- usage counters, one lock per coupon ----------
    static class Usage { final ReentrantLock lock = new ReentrantLock(); int used; final Map<String, Integer> byUser = new HashMap<>(); }
    record Redemption(String orderId, String userId, List<String> codes) {}

    static class CouponService {
        final Map<String, Coupon> coupons = new ConcurrentHashMap<>();
        final Map<String, Usage> usage = new ConcurrentHashMap<>();
        final Map<String, Redemption> byOrder = new ConcurrentHashMap<>();   // idempotency: one redemption per order id

        void add(Coupon c) { coupons.put(c.code(), c); usage.put(c.code(), new Usage()); }

        // ----- rules kept as small methods so each can be tested (and broken by a mutant) on its own -----
        boolean minOk(long subtotal, long min) { return subtotal >= min; }                 // exactly the minimum is enough
        long percentOf(long base, int pct, long cap) {
            long d = (base * pct + 50) / 100;                                               // round half up to the nearest paisa
            return cap > 0 ? Math.min(d, cap) : d;
        }
        long flat(long remaining, long paise) { return Math.min(paise, remaining); }       // never below zero
        Optional<String> failReason(Condition c, Cart cart, LocalDateTime now) {
            return switch (c) {                                                             // pattern matching over the sealed type
                case MinCart m -> minOk(cart.subtotal(), m.paise()) ? Optional.empty() : Optional.of("cart below " + rs(m.paise()));
                case InCategory ic -> cart.lines().stream().anyMatch(l -> l.category().equals(ic.category())) ? Optional.empty() : Optional.of("needs a " + ic.category() + " item");
                case FirstOrder f -> cart.firstOrder() ? Optional.empty() : Optional.of("first order only");
                case ValidBetween v -> !now.isBefore(v.from()) && now.isBefore(v.to()) ? Optional.empty() : Optional.of("not valid now");
            };
        }
        boolean hasUsesLeft(Coupon c, String user) {                                        // a read for the quote; the real check is in redeem
            Usage u = usage.get(c.code()); u.lock.lock();
            try { return u.used < c.globalLimit() && u.byUser.getOrDefault(user, 0) < c.perUserLimit(); } finally { u.lock.unlock(); }
        }

        // ----- pricing: pure calculation, no counters change -----
        Quote quote(Cart cart, List<String> codes, LocalDateTime now) {
            Map<String, String> rejected = new LinkedHashMap<>(); List<Coupon> accepted = new ArrayList<>();
            for (String code : codes) {
                Coupon c = coupons.get(code);
                if (c == null) { rejected.put(code, "unknown code"); continue; }
                Optional<String> why = c.conditions().stream().map(x -> failReason(x, cart, now)).flatMap(Optional::stream).findFirst();
                if (why.isPresent()) { rejected.put(code, why.get()); continue; }
                if (!hasUsesLeft(c, cart.userId())) { rejected.put(code, "usage limit reached"); continue; }
                boolean clash = !accepted.isEmpty() && (!c.stackable() || accepted.stream().anyMatch(a -> !a.stackable()));
                if (clash) { rejected.put(code, "cannot be combined"); continue; }
                accepted.add(c);
            }
            accepted.sort(Comparator.comparingInt((Coupon c) -> stage(c.benefit())).thenComparing(Coupon::code)); // item, percent, flat, shipping
            long remaining = cart.subtotal(), shipDiscount = 0; List<Applied> applied = new ArrayList<>();
            Map<String, Long> catLeft = new HashMap<>();                      // what is still paid per category after item-level discounts
            for (Line l : cart.lines()) catLeft.merge(l.category(), l.total(), Long::sum);
            for (Coupon c : accepted) {
                long d = switch (c.benefit()) {
                    case BuyXGetY b -> {
                        long free = 0;
                        for (Line l : cart.lines()) if (l.sku().equals(b.sku())) {
                            long f = (long) (l.qty() / (b.buy() + b.free())) * b.free() * l.unitPaise();
                            free += f; catLeft.merge(l.category(), -f, Long::sum);      // free books are not paid for, so no % off on them later
                        }
                        yield Math.min(free, remaining);
                    }
                    case PercentOff p -> {
                        long base = remaining;
                        if (p.category() != null) base = Math.min(base, catLeft.getOrDefault(p.category(), 0L));
                        long d2 = percentOf(base, p.percent(), p.capPaise());
                        if (p.category() != null) catLeft.merge(p.category(), -d2, Long::sum);
                        yield d2;
                    }
                    case FlatOff f -> flat(remaining, f.paise());
                    case FreeShipping s -> { shipDiscount = cart.shippingPaise(); yield cart.shippingPaise(); }
                };
                if (!(c.benefit() instanceof FreeShipping)) remaining -= d;
                applied.add(new Applied(c.code(), d));
            }
            return new Quote(cart.subtotal(), applied, rejected, cart.shippingPaise(), remaining + cart.shippingPaise() - shipDiscount);
        }

        // "which single coupon saves the most?" (ties: the smaller code)
        Optional<String> best(Cart cart, LocalDateTime now) {
            String bestCode = null; long bestSave = 0;
            for (String code : new TreeSet<>(coupons.keySet())) {
                Quote q = quote(cart, List.of(code), now);
                long save = q.subtotal() + q.shipping() - q.total();
                if (q.rejected().isEmpty() && save > bestSave) { bestSave = save; bestCode = code; }
            }
            return Optional.ofNullable(bestCode);
        }

        // ----- redemption at checkout: all-or-nothing, idempotent per order, safe under many threads -----
        Redemption redeem(String orderId, String userId, List<String> codes) {
            return byOrder.computeIfAbsent(orderId, id -> {                  // same order id again: return the stored result, count nothing
                reserve(userId, codes); return new Redemption(id, userId, List.copyOf(codes));
            });
        }
        void reserve(String user, List<String> codes) {
            List<String> sorted = new ArrayList<>(new TreeSet<>(codes));      // one global lock order (by code): no deadlock between orders
            List<Usage> locked = new ArrayList<>();
            try {
                for (String c : sorted) { Usage u = usage.get(c); u.lock.lock(); locked.add(u); }
                for (String c : sorted) {                                     // check every coupon first ...
                    Coupon cp = coupons.get(c); Usage u = usage.get(c);
                    if (u.used >= cp.globalLimit()) throw new CouponException(c + ": all uses taken");
                    if (u.byUser.getOrDefault(user, 0) >= cp.perUserLimit()) throw new CouponException(c + ": you already used it");
                }
                for (String c : sorted) { Usage u = usage.get(c); u.used++; u.byUser.merge(user, 1, Integer::sum); } // ... then write all
            } finally { for (int i = locked.size() - 1; i >= 0; i--) locked.get(i).lock.unlock(); }
        }
        void release(String orderId) {                                        // order cancelled or payment failed: give the uses back
            Redemption r = byOrder.remove(orderId); if (r == null) return;
            for (String c : new TreeSet<>(r.codes())) {
                Usage u = usage.get(c); u.lock.lock();
                try { u.used--; u.byUser.merge(r.userId(), -1, (a, b) -> a + b == 0 ? null : a + b); } finally { u.lock.unlock(); }
            }
        }
        int used(String code) { return usage.get(code).used; }

        // ----- split a cart-level discount across lines for refunds: largest remainder, sums exactly -----
        long[] allocate(long discount, long[] lineTotals) {
            long total = 0; for (long t : lineTotals) total += t;
            long[] share = new long[lineTotals.length]; long given = 0; Integer[] idx = new Integer[lineTotals.length];
            for (int i = 0; i < share.length; i++) { share[i] = discount * lineTotals[i] / total; given += share[i]; idx[i] = i; }
            final long tot = total;
            Arrays.sort(idx, Comparator.comparingLong((Integer i) -> -(discount * lineTotals[i] % tot)).thenComparingInt(i -> i)); // biggest leftover first
            for (int k = 0; k < discount - given; k++) share[idx[k]]++;       // hand out the few leftover paise one by one
            return share;
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class StrictMinimum extends CouponService { boolean minOk(long s, long min) { return s > min; } }
    static class NoCap extends CouponService { long percentOf(long b, int p, long cap) { return (b * p + 50) / 100; } }
    static class Truncates extends CouponService { long percentOf(long b, int p, long cap) { long d = b * p / 100; return cap > 0 ? Math.min(d, cap) : d; } }
    static class FlatGoesNegative extends CouponService { long flat(long rem, long paise) { return paise; } }
    static class NoLocks extends CouponService { void reserve(String user, List<String> codes) {
        for (String c : codes) { Usage u = usage.get(c); if (u.used >= coupons.get(c).globalLimit()) throw new CouponException("taken"); }
        try { Thread.sleep(1); } catch (InterruptedException e) { }                       // widens the check-then-act window
        for (String c : codes) { Usage u = usage.get(c); synchronized (u) { u.used++; u.byUser.merge(user, 1, Integer::sum); } } } }
    static class NotIdempotent extends CouponService { Redemption redeem(String o, String u, List<String> codes) { reserve(u, codes); Redemption r = new Redemption(o, u, codes); byOrder.put(o, r); return r; } }
    static class TruncatingSplit extends CouponService { long[] allocate(long d, long[] t) { long tot = 0; for (long x : t) tot += x; long[] s = new long[t.length]; for (int i = 0; i < t.length; i++) s[i] = d * t[i] / tot; return s; } }

    // ---------- fixtures ----------
    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);
    static Coupon c(String code, Benefit b, boolean stack, Condition... cs) { return new Coupon(code, List.of(cs), b, stack, 1_000, 1_000); }
    static Cart cart(Line... ls) { return new Cart("u1", List.of(ls), 4_000, false); }
    static Line book(int qty) { return new Line("BOOK", "books", 25_000, qty); }        // Rs 250 each
    static Line shirt() { return new Line("SHIRT", "fashion", 99_900, 1); }             // Rs 999
    static long total(CouponService s, Cart c, String... codes) { return s.quote(c, List.of(codes), NOW).total(); }
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (CouponException e) { return true; } }
    static final ThreadFactory DAEMON = r -> { Thread t = new Thread(r); t.setDaemon(true); return t; };

    static final Map<String, Predicate<Supplier<CouponService>>> TESTS = new LinkedHashMap<>();
    static {
        TESTS.put("minimum cart value: exactly the minimum qualifies, 1 paisa less does not", f -> { CouponService s = f.get(); s.add(c("MIN500", new FlatOff(5_000), true, new MinCart(50_000)));
            return total(s, cart(book(2)), "MIN500") == 50_000 - 5_000 + 4_000 && s.quote(cart(new Line("X", "books", 49_999, 1)), List.of("MIN500"), NOW).rejected().containsKey("MIN500"); });
        TESTS.put("validity window is half-open [from, to)", f -> { CouponService s = f.get(); s.add(c("WIN", new FlatOff(100), true, new ValidBetween(NOW.minusDays(1), NOW))); s.add(c("WIN2", new FlatOff(100), true, new ValidBetween(NOW, NOW.plusDays(1))));
            Quote q = s.quote(cart(book(1)), List.of("WIN", "WIN2"), NOW); return "not valid now".equals(q.rejected().get("WIN")) && !q.rejected().containsKey("WIN2"); });
        TESTS.put("percent off respects its cap", f -> { CouponService s = f.get(); s.add(c("P20", new PercentOff(20, 10_000, null), true)); return total(s, cart(book(4)), "P20") == 100_000 - 10_000 + 4_000; });
        TESTS.put("percent rounds half up to the paisa", f -> { CouponService s = f.get(); s.add(c("P15", new PercentOff(15, 0, null), true)); return total(s, cart(new Line("X", "misc", 1_010, 1)), "P15") == 1_010 - 152 + 4_000; }); // 151.5 -> 152
        TESTS.put("flat off never makes the items negative", f -> { CouponService s = f.get(); s.add(c("BIG", new FlatOff(1_000_000), true)); return total(s, cart(book(1)), "BIG") == 4_000; });
        TESTS.put("category percent applies only to that category", f -> { CouponService s = f.get(); s.add(c("BOOKS10", new PercentOff(10, 0, "books"), true, new InCategory("books")));
            return total(s, cart(book(2), shirt()), "BOOKS10") == 50_000 + 99_900 - 5_000 + 4_000 && s.quote(cart(shirt()), List.of("BOOKS10"), NOW).rejected().containsKey("BOOKS10"); });
        TESTS.put("buy 2 get 1: 7 books -> 2 free", f -> { CouponService s = f.get(); s.add(c("B2G1", new BuyXGetY("BOOK", 2, 1), true)); return total(s, cart(book(7)), "B2G1") == 5 * 25_000 + 4_000; });
        TESTS.put("category percent is taken on what is still paid after buy-X-get-Y", f -> { CouponService s = f.get(); s.add(c("B2G1", new BuyXGetY("BOOK", 2, 1), true)); s.add(c("BOOKS10", new PercentOff(10, 0, "books"), true));
            Quote q = s.quote(cart(book(3), shirt()), List.of("BOOKS10", "B2G1"), NOW); return q.applied().get(1).discountPaise() == 5_000; });
        TESTS.put("a non-stackable coupon is used alone", f -> { CouponService s = f.get(); s.add(c("SOLO", new FlatOff(100), false)); s.add(c("ADD", new FlatOff(200), true));
            Quote a = s.quote(cart(book(1)), List.of("SOLO", "ADD"), NOW), b = s.quote(cart(book(1)), List.of("ADD", "SOLO"), NOW);
            return a.applied().size() == 1 && "cannot be combined".equals(a.rejected().get("ADD")) && "cannot be combined".equals(b.rejected().get("SOLO")); });
        TESTS.put("stacking order: item, then percent on the rest, then flat, then shipping", f -> { CouponService s = f.get(); s.add(c("F100", new FlatOff(10_000), true)); s.add(c("P10", new PercentOff(10, 0, null), true)); s.add(c("B2G1", new BuyXGetY("BOOK", 2, 1), true)); s.add(c("SHIP", new FreeShipping(), true));
            Quote q = s.quote(cart(book(3)), List.of("F100", "SHIP", "P10", "B2G1"), NOW); // 75,000 -> -25,000 = 50,000 -> -5,000 = 45,000 -> -10,000 = 35,000; shipping free
            return q.total() == 35_000 && q.applied().stream().map(Applied::code).toList().equals(List.of("B2G1", "P10", "F100", "SHIP")); });
        TESTS.put("best single coupon is picked (ties: smaller code)", f -> { CouponService s = f.get(); s.add(c("A5", new FlatOff(5_000), true)); s.add(c("B5", new FlatOff(5_000), true)); s.add(c("C10P", new PercentOff(10, 0, null), true, new MinCart(1_000_000)));
            return s.best(cart(book(2)), NOW).equals(Optional.of("A5")) && s.best(cart(book(40)), NOW).equals(Optional.of("C10P")); });
        TESTS.put("first-order coupon rejected on a repeat order", f -> { CouponService s = f.get(); s.add(c("NEW", new FlatOff(100), true, new FirstOrder()));
            return s.quote(new Cart("u", List.of(book(1)), 0, true), List.of("NEW"), NOW).rejected().isEmpty() && "first order only".equals(s.quote(cart(book(1)), List.of("NEW"), NOW).rejected().get("NEW")); });
        TESTS.put("per-user limit: second use by the same user fails, another user is fine", f -> { CouponService s = f.get(); s.add(new Coupon("ONCE", List.of(), new FlatOff(100), true, 10, 1));
            s.redeem("o1", "u1", List.of("ONCE")); return throwsIt(() -> s.redeem("o2", "u1", List.of("ONCE"))) && !throwsIt(() -> s.redeem("o3", "u2", List.of("ONCE"))) && s.used("ONCE") == 2; });
        TESTS.put("redeeming the same order twice counts once", f -> { CouponService s = f.get(); s.add(new Coupon("X", List.of(), new FlatOff(100), true, 10, 5));
            s.redeem("o1", "u1", List.of("X")); s.redeem("o1", "u1", List.of("X")); return s.used("X") == 1; });
        TESTS.put("all-or-nothing: one exhausted coupon reserves none", f -> { CouponService s = f.get(); s.add(new Coupon("A", List.of(), new FlatOff(1), true, 10, 10)); s.add(new Coupon("Z", List.of(), new FlatOff(1), true, 0, 10));
            return throwsIt(() -> s.redeem("o1", "u1", List.of("A", "Z"))) && s.used("A") == 0 && !s.byOrder.containsKey("o1"); });
        TESTS.put("release gives the use back", f -> { CouponService s = f.get(); s.add(new Coupon("ONE", List.of(), new FlatOff(100), true, 1, 1));
            s.redeem("o1", "u1", List.of("ONE")); boolean full = throwsIt(() -> s.redeem("o2", "u2", List.of("ONE"))); s.release("o1"); return full && !throwsIt(() -> s.redeem("o3", "u1", List.of("ONE"))); });
        TESTS.put("32 threads race for 10 uses: exactly 10 succeed", f -> { CouponService s = f.get(); s.add(new Coupon("FLASH", List.of(), new FlatOff(100), true, 10, 1));
            ExecutorService ex = Executors.newFixedThreadPool(32, DAEMON); CountDownLatch go = new CountDownLatch(1); AtomicInteger wins = new AtomicInteger(); List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 32; i++) { int n = i; fs.add(ex.submit(() -> { try { go.await(); s.redeem("o" + n, "u" + n, List.of("FLASH")); wins.incrementAndGet(); } catch (CouponException | InterruptedException e) { } })); }
            go.countDown(); try { for (Future<?> x : fs) x.get(5, TimeUnit.SECONDS); } catch (Exception e) { return false; } finally { ex.shutdownNow(); }
            return wins.get() == 10 && s.used("FLASH") == 10; });
        TESTS.put("refund split sums exactly and favours the biggest leftovers", f -> { CouponService s = f.get(); long[] a = s.allocate(1_000, new long[]{3_333, 3_333, 3_334});
            Random r = new Random(23); boolean ok = Arrays.equals(a, new long[]{333, 333, 334});
            for (int t = 0; t < 2_000 && ok; t++) { int n = 1 + r.nextInt(6); long[] lt = new long[n]; long tot = 0; for (int i = 0; i < n; i++) { lt[i] = 1 + r.nextInt(100_000); tot += lt[i]; } long d = r.nextLong(tot + 1);
                long[] sh = s.allocate(d, lt); long sum = 0; for (int i = 0; i < n; i++) { sum += sh[i]; if (sh[i] > lt[i]) ok = false; } if (sum != d) ok = false; }
            return ok; });
    }
    static int failures(Supplier<CouponService> f, boolean print) {
        int bad = 0; for (var t : TESTS.entrySet()) { boolean ok; try { ok = t.getValue().test(f); } catch (RuntimeException e) { ok = false; } if (!ok) bad++; if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); } return bad;
    }

    public static void main(String[] args) {
        CouponService s = new CouponService();
        s.add(c("WELCOME100", new FlatOff(10_000), false, new FirstOrder()));
        s.add(c("BOOKS10", new PercentOff(10, 20_000, "books"), true, new InCategory("books")));
        s.add(c("B2G1", new BuyXGetY("BOOK", 2, 1), true));
        s.add(c("FREESHIP", new FreeShipping(), true, new MinCart(50_000)));
        s.add(c("DIWALI", new FlatOff(15_000), true, new ValidBetween(LocalDateTime.of(2026, 10, 20, 0, 0), LocalDateTime.of(2026, 11, 3, 0, 0))));
        Cart c1 = cart(book(3), shirt());
        System.out.println("cart: 3 books x " + rs(25_000) + " + shirt " + rs(99_900) + " = " + rs(c1.subtotal()) + ", shipping " + rs(c1.shippingPaise()));
        Quote q = s.quote(c1, List.of("FREESHIP", "BOOKS10", "B2G1", "WELCOME100", "DIWALI", "NOPE"), NOW);
        for (Applied a : q.applied()) System.out.println("  applied  " + a.code() + " -" + rs(a.discountPaise()));
        q.rejected().forEach((k, v) -> System.out.println("  rejected " + k + ": " + v));
        System.out.println("  total " + rs(q.total()));
        System.out.println("best single coupon for this cart: " + s.best(c1, NOW).orElse("none"));
        Redemption r = s.redeem("order-42", "u1", List.of("B2G1", "BOOKS10", "FREESHIP"));
        s.redeem("order-42", "u1", List.of("B2G1", "BOOKS10", "FREESHIP"));         // a retry of the same checkout
        System.out.println("redeemed " + r.codes() + " for " + r.orderId() + "; BOOKS10 used " + s.used("BOOKS10") + " time(s) after a retry");
        long[] split = s.allocate(30_000, new long[]{75_000, 99_900});
        System.out.println("a cart-level Rs 300.00 off split across books/shirt for refunds: " + rs(split[0]) + " + " + rs(split[1]));
        s.release("order-42");
        System.out.println("after cancelling order-42, BOOKS10 used " + s.used("BOOKS10"));
        System.out.println("tests on the real design:");
        int bad = failures(CouponService::new, true); System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed");
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<CouponService>> m = new LinkedHashMap<>();
        m.put("minimum needs strictly more", StrictMinimum::new); m.put("percent cap ignored", NoCap::new); m.put("percent truncated instead of rounded", Truncates::new);
        m.put("flat off can go below zero", FlatGoesNegative::new); m.put("no locks (check-then-act race)", NoLocks::new); m.put("same order redeemed twice", NotIdempotent::new); m.put("refund split truncates", TruncatingSplit::new);
        for (var e : m.entrySet()) System.out.println("  " + e.getKey() + ": " + (failures(e.getValue(), false) > 0 ? "killed" : "SURVIVED"));
    }
}
```

Real output (JDK 21):

```text
cart: 3 books x Rs 250.00 + shirt Rs 999.00 = Rs 1749.00, shipping Rs 40.00
  applied  B2G1 -Rs 250.00
  applied  BOOKS10 -Rs 50.00
  applied  FREESHIP -Rs 40.00
  rejected WELCOME100: first order only
  rejected DIWALI: not valid now
  rejected NOPE: unknown code
  total Rs 1449.00
best single coupon for this cart: B2G1
redeemed [B2G1, BOOKS10, FREESHIP] for order-42; BOOKS10 used 1 time(s) after a retry
a cart-level Rs 300.00 off split across books/shirt for refunds: Rs 128.64 + Rs 171.36
after cancelling order-42, BOOKS10 used 0
tests on the real design:
  pass  minimum cart value: exactly the minimum qualifies, 1 paisa less does not
  pass  validity window is half-open [from, to)
  pass  percent off respects its cap
  pass  percent rounds half up to the paisa
  pass  flat off never makes the items negative
  pass  category percent applies only to that category
  pass  buy 2 get 1: 7 books -> 2 free
  pass  category percent is taken on what is still paid after buy-X-get-Y
  pass  a non-stackable coupon is used alone
  pass  stacking order: item, then percent on the rest, then flat, then shipping
  pass  best single coupon is picked (ties: smaller code)
  pass  first-order coupon rejected on a repeat order
  pass  per-user limit: second use by the same user fails, another user is fine
  pass  redeeming the same order twice counts once
  pass  all-or-nothing: one exhausted coupon reserves none
  pass  release gives the use back
  pass  32 threads race for 10 uses: exactly 10 succeed
  pass  refund split sums exactly and favours the biggest leftovers
  18/18 passed
mutants (each must be killed):
  minimum needs strictly more: killed
  percent cap ignored: killed
  percent truncated instead of rounded: killed
  flat off can go below zero: killed
  no locks (check-then-act race): killed
  same order redeemed twice: killed
  refund split truncates: killed
```

## 8. How the built-in pieces work inside
> **In one line:** what each library call does underneath, an equivalent written by hand, and its cost.
>
> **Picture:** the till with its back cover off.

Why paise, and how half-up rounding works:

```java
import java.math.BigDecimal;                                             // exact decimal numbers
import java.math.RoundingMode;
import java.util.Random;

public class MoneyRounding {                                             // why money is long paise, and how half-up rounding works
    public static void main(String[] args) {
        System.out.println("double: 0.10 + 0.20 = " + (0.10 + 0.20) + "  (binary fractions cannot hold 0.1 exactly)");
        System.out.println("double: 1.15 * 100 = " + (1.15 * 100) + "  -> (long) gives " + (long) (1.15 * 100) + " paise, not 115");
        System.out.println("BigDecimal(\"1.15\") * 100 = " + new BigDecimal("1.15").multiply(BigDecimal.valueOf(100)));
        long base = 1_505; int pct = 10;                                 // Rs 15.05 at 10% = 150.5 paise
        System.out.println("10% of 1505 paise: exact 150.5, truncated " + base * pct / 100 + ", half up " + (base * pct + 50) / 100
            + ", BigDecimal HALF_UP " + BigDecimal.valueOf(base * pct).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
            + ", HALF_EVEN " + BigDecimal.valueOf(base * pct).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_EVEN));
        Random r = new Random(23); int same = 0, n = 100_000;
        for (int i = 0; i < n; i++) {                                    // the integer trick equals BigDecimal HALF_UP for non-negative values
            long b = r.nextInt(10_000_000); int p = 1 + r.nextInt(100);
            long mine = (b * p + 50) / 100;
            long ref = BigDecimal.valueOf(b * p).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
            if (mine == ref) same++;
        }
        System.out.println("(b*p + 50) / 100 matched BigDecimal HALF_UP on " + same + " of " + n + " random carts");
    }
}
```

Real output (JDK 21):

```text
double: 0.10 + 0.20 = 0.30000000000000004  (binary fractions cannot hold 0.1 exactly)
double: 1.15 * 100 = 114.99999999999999  -> (long) gives 114 paise, not 115
BigDecimal("1.15") * 100 = 115.00
10% of 1505 paise: exact 150.5, truncated 150, half up 151, BigDecimal HALF_UP 151, HALF_EVEN 150
(b*p + 50) / 100 matched BigDecimal HALF_UP on 100000 of 100000 random carts
```

- `(b × p + 50) / 100` is "add half, then cut off": 150.5 + 0.5 = 151.0 → 151, and 150.4 + 0.5 = 150.9 → 150. It equals `BigDecimal` `HALF_UP` for non-negative values (100,000 random checks above).
- `HALF_EVEN` ("banker's rounding") sends exact halves to the even neighbour (150.5 → 150, 151.5 → 152), so rounding errors cancel over many sums. Pick one rule and write it down.

| Call | What it does inside | Equivalent by hand | Cost |
|---|---|---|---|
| `sealed interface X permits A, B` | the compiler records the allowed subclasses; any other class implementing X fails to compile | a comment saying "only A and B" (but unchecked) | compile time only |
| pattern `switch (b) { case FlatOff f -> ... }` | tests the type of `b` case by case (like `instanceof`) and binds `f`; over a sealed type the compiler checks all cases are covered | `if (b instanceof FlatOff f) ... else if (b instanceof PercentOff p) ... else throw` | O(cases) type checks |
| record (`Line`, `Coupon`) | generated constructor, accessors, `equals`/`hashCode`/`toString` from the components | write them by hand | O(components) |
| `Optional.flatMap(Optional::stream)` in a stream | turns each empty Optional into no elements and a full one into one element; `findFirst` then stops at the first reason | a loop that returns the first non-empty reason | O(conditions) and stops early |
| `Comparator.comparingInt(...).thenComparing(...)` | compares the first key; only on a tie, the next | `(a, b) -> a.s != b.s ? Integer.compare(a.s, b.s) : a.code.compareTo(b.code)` | O(1) per compare |
| `List.sort` / `Arrays.sort(Integer[], cmp)` | TimSort: merges sorted runs; stable | merge sort | O(n log n) |
| `ConcurrentHashMap.computeIfAbsent(k, f)` | locks only k's bin while `f` runs, so a second caller with the same k waits and then gets the stored value; if `f` throws, nothing is stored. `f` must be short and must not modify the same map | `synchronized (bin) { v = get(k); if (v == null) { v = f(k); put(k, v); } }` | O(1) average + the cost of `f` |
| `ReentrantLock.lock / unlock` | compare-and-set on a state counter; on contention the thread parks in a queue (AQS) | `while (!state.compareAndSet(0, 1)) park();` | O(1) uncontended |
| `Map.merge(k, -1, (a, b) -> a + b == 0 ? null : a + b)` | adds −1; returning `null` removes the key, so per-user counts of 0 vanish | `int v = m.get(k) - 1; if (v == 0) m.remove(k); else m.put(k, v);` | O(1) |
| `TreeSet<>(codes)` | builds a red-black tree: sorted, duplicates removed (gives the global lock order) | sort a copy and skip duplicates | O(n log n) |
| `String.format("%d.%02d", ...)` | parses the pattern; `%02d` pads with zeros to 2 digits | `(p % 100 < 10 ? "0" : "") + p % 100` | O(length) |
| `CountDownLatch` | a counter; `await` parks until it reaches 0 (starts all racing threads together) | `synchronized wait/notifyAll` | O(1) |

## 9. Dry run of the demo
> **In one line:** follow the first lines of output by hand.
>
> **Picture:** tracing the cashier's pen on the bill.

Cart: 3 books × Rs 250 (75,000 paise) + a shirt Rs 999 (99,900) = 174,900 paise; shipping 4,000. Codes typed: FREESHIP, BOOKS10, B2G1, WELCOME100, DIWALI, NOPE.

| Step | What the code does | Result |
|---|---|---|
| FREESHIP | condition MinCart(50,000): 174,900 ≥ 50,000; uses left; nothing accepted yet | accepted |
| BOOKS10 | InCategory(books): yes; stackable and nothing non-stackable accepted | accepted |
| B2G1 | no conditions; stackable | accepted |
| WELCOME100 | FirstOrder: the cart is not a first order | rejected "first order only" |
| DIWALI | ValidBetween 20 Oct – 3 Nov; now = 5 Dec | rejected "not valid now" |
| NOPE | not in the map | rejected "unknown code" |
| sort accepted by stage | B2G1 (0), BOOKS10 (1), FREESHIP (3) | |
| B2G1 | 3 books / (2 + 1) = 1 group → 1 free × 25,000; books still paid: 75,000 − 25,000 = 50,000 | −Rs 250.00, remaining 149,900 |
| BOOKS10 | 10% of min(149,900, books still paid 50,000) = 5,000; cap 20,000 not hit | −Rs 50.00, remaining 144,900 |
| FREESHIP | shipping discount = 4,000 | −Rs 40.00 |
| total | 144,900 + 4,000 − 4,000 | Rs 1449.00 |

- The retry of `redeem("order-42", ...)` finds `order-42` in `byOrder` and returns it, so BOOKS10 shows 1 use.
- Split of Rs 300 (30,000) over 75,000 and 99,900 (total 174,900): exact shares 12,864.49 and 17,135.51 → rounded down 12,864 + 17,135 = 29,999; 1 paisa left goes to the bigger leftover (shirt, .51) → 12,864 + 17,136.

## 10. Concurrency
> **In one line:** lock every coupon in the order, in code order, check all limits, then write all counters.
>
> **Picture:** a stack of 10 flash-sale tokens on the counter; the cashier holds the stack while counting, so two customers never take the last one.

- **Race without locks:** checkouts A and B both read "9 of 10 used", both pass the check, both write 10 and 11. The `NoLocks` mutant shows more than 10 winners out of 32 (its `Thread.sleep(1)` only widens the window; the race exists without it).
- **Why one lock per coupon:** checkouts for different coupons don't wait for each other. A single global lock is also correct but serialises every checkout in the shop.
- **Why code order:** order X uses (A, B), order Y uses (B, A). If X locked A then B and Y locked B then A, each could wait for the other forever. Both sort to A, B, so there is no circle.
- **Idempotency under concurrency:** `computeIfAbsent` on the order id makes a second request with the same id wait for the first, then return its result. If the first throws (limit reached), nothing is stored and a retry tries again.
- **In a database:** the same rule becomes `UPDATE coupon SET used = used + 1 WHERE code = ? AND used < global_limit` (check and write in one statement; 0 rows updated = limit reached) plus a table `coupon_redemption(order_id, code)` with a primary key on `(order_id, code)` for idempotency and a unique or counted key on `(code, user_id)` for the per-user limit. In Redis, a Lua script or `DECR` on a "uses left" counter (undo if it went below 0).

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up should touch one or two classes.
>
> **Picture:** adding a new page to the coupon booklet without reprinting it.

| Follow-up | Change |
|---|---|
| "Cashback to the wallet instead of a discount" | new `Benefit` record; the compiler points at every `switch` to update; redemption also posts to the wallet (Day 21) |
| "Coupon only for users in segment GOLD" | new `Condition` record `InSegment(seg)`; the cart (or a user lookup) supplies the segment |
| "Pick the best combination, not just one coupon" | try every valid combination (few coupons per user, so 2^k is small), skipping clashes; keep the biggest saving |
| "Bank offer: 10% off with HDFC cards" | a condition on the payment method; usually re-quoted after the user picks a card |
| "Single-use unique codes (one per customer)" | a code table with `redeemed_by` / `order_id`; global limit 1 per code |
| "Show why a code failed" | already returned in `rejected` with a reason |

## 12. Common mistakes
> **In one line:** the traps that lose money or annoy customers.
>
> **Picture:** potholes on the road to the till, painted bright yellow.

1. Money in `double` (rounding drift; 1.15 × 100 = 114.999…).
2. Rounding at a different place each time, or truncating where the business expects half-up.
3. Ignoring the cap on a percent coupon.
4. Letting a flat coupon push the total below zero.
5. Applying coupons in the order the user typed them (the total then depends on typing order).
6. Taking a category percent on the full category price after some items were already free.
7. Counting uses on every quote instead of at checkout.
8. Check-then-act on the usage limit without a lock or an atomic update.
9. No idempotency key: a network retry consumes a second use.
10. Partial redemption: one code counted, the next fails, and the first is never given back.
11. Not releasing uses when payment fails or the order is cancelled.
12. Splitting a discount by rounding each line separately, so refunds add up to 1 paisa more or less than the discount.
13. A minimum-cart check with `>` where the rule says "Rs 500 or more".

## 13. Every-corner checklist
> **In one line:** tick these before you say "done" in the round.
>
> **Picture:** the cashier's closing checklist.

- [ ] Money as integer paise; one rounding rule
- [ ] Conditions and benefits as small types; adding a new kind touches few places
- [ ] Rejection reasons per code
- [ ] Stacking order fixed; non-stackable rule
- [ ] Caps, floors at zero, category bases after item-level discounts
- [ ] Quote is pure
- [ ] Redeem: limits per user and overall, all-or-nothing, idempotent by order id
- [ ] Locks per coupon in a fixed order (or one atomic DB update)
- [ ] Release on cancel / payment failure
- [ ] Refund allocation adds up exactly
- [ ] Validity windows half-open, time zone stated
- [ ] Tests for each boundary and a race test

## 14. Interview questions with answers
> **In one line:** short, confident answers to the usual questions.
>
> **Picture:** flash cards.

1. **Why not `double` for money?** Binary fractions can't hold most decimal amounts exactly, so totals drift by a paisa; use `long` minor units or `BigDecimal` with an explicit rounding mode.
2. **How do you model coupon rules so new ones are easy?** Conditions and benefits as small types (sealed records here, or strategy objects); the engine combines them. A new kind is a new class plus its case.
3. **In what order do you apply coupons?** A fixed business order: item-level, then percent, then flat, then shipping, each on what is left; never the typing order.
4. **How do you stop a coupon being used more than its limit under load?** Lock and check-then-write in one critical section, or a single conditional update in the database (`... WHERE used < limit`).
5. **What if checkout is retried?** The order id is the idempotency key; the second call returns the stored redemption.
6. **What if payment fails after redemption?** Release the uses for that order id (or reserve with an expiry and confirm on payment).
7. **What does "non-stackable" mean in code?** It can be accepted only if nothing else is accepted, and nothing can be added after it.
8. **How do you choose the best coupon?** Quote each valid coupon alone and pick the biggest saving, with a fixed tie-break; for combinations, try the valid subsets (few per user).
9. **Why split a cart discount across lines?** Partial returns need the paid price of each item; largest-remainder rounding makes the parts sum exactly.
10. **Which design patterns appear?** Specification (conditions), Strategy (benefits / selection rule), a pipeline with a fixed order, Factory for building coupons from config, and idempotency keys.
11. **Where is the time zone a problem?** Validity windows: "ends 31 Dec" must say in which zone; store instants and compare half-open.
12. **How would you test it?** Boundary tests per rule (exactly the minimum, cap hit, rounding at .5), an order-independence test, a race test with many threads, and mutants that prove each test can fail.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the shop manager's incident notebook.

1. **A flash coupon with 1,000 uses was redeemed 1,043 times.** Check-then-act across app servers. Use one conditional `UPDATE ... WHERE used < limit` (or a Redis atomic counter) and treat 0 rows as "sold out".
2. **Customers get different totals for the same codes typed in a different order.** Coupons applied in typing order. Sort by stage and code before applying.
3. **Refund totals are off by a paisa now and then.** Each line's share rounded on its own. Use largest remainder so shares sum to the discount.
4. **A user's coupon shows "already used" after a failed payment.** Uses were not released. Release on payment failure, or reserve with a short expiry that is confirmed on success.
5. **Double-click on "Place order" used two coupon uses.** No idempotency key. Use the order id (created once, before payment) as the key.
6. **"20% off up to Rs 100" gave Rs 4,000 off a TV.** Cap not applied (or applied before rounding on the wrong amount). Add a cap test.
7. **A coupon valid "till 31 Dec" stopped working at 5:30 am on 31 Dec for Indian users.** The end was stored as 31 Dec 00:00 UTC. Store the end as the next day 00:00 in the stated zone and compare half-open.
8. **Ops wants a "cashback" coupon quickly.** Add a `Benefit` record; the compiler lists every `switch` to update; post cashback after the order is delivered, not at quote time.

## 16. Quick revision
> **In one line:** the whole design on one screen.
>
> **Picture:** the sticky note on the till.

- Money: `long` paise; round half up once: `(b*p + 50) / 100`.
- Coupon = conditions (sealed) + benefit (sealed) + stackable + limits.
- Quote (pure): validate → reasons; non-stackable alone; sort by stage (item → % → flat → shipping); cap; floor at 0; category base after free items.
- Best = quote each alone, biggest saving, tie by code.
- Redeem: `computeIfAbsent(orderId)` → lock coupons in code order → check all → write all. Release on cancel.
- Refund split: floor shares + leftover paise to biggest remainders.
- 18 tests, 7 mutants killed.
