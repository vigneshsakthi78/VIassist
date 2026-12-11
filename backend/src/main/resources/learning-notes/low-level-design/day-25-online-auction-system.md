# Day 25: Design an Online Auction System (proxy bidding with secret maximums, bid increments by price band as a Strategy, a hidden reserve price, soft close against last-second sniping, an auction state machine, outbid and won notifications as Observers, a per-auction lock, money in paise, checked against a sort-from-scratch model on 2,000 random auctions)

**Goal:** design the core of an eBay-style auction the way LLD rounds expect: each bidder gives a **secret maximum** and the system bids for them (**proxy bidding**), the visible price is **the second-highest maximum plus one increment** (never above the leader's maximum), equal maximums go to the **earlier** bidder, increments depend on the **price band**, a **reserve price** decides whether the item sells, a bid in the last seconds **extends the end** (soft close), sellers can't bid on their own items, and every change to one auction happens under **that auction's lock**. Proved with 15 tests (including 2,000 random auctions compared with a slow model and 8 threads bidding at once) and 7 mutants.

**Run:** `java AuctionLld.java` on JDK 21 (about 1 second). **Practice set:** [Day 25 practice problems](day-25-practice-problems.md). Related: [Day 3 design patterns](day-03-design-patterns-for-lld.md) (Strategy, Observer, State), [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 9 seat booking](day-09-bookmyshow-seat-booking.md) (locks per resource), [Day 23 coupons](day-23-coupon-discount-engine.md) (money as paise).

**How this was verified:** the full program below was compiled and run with JDK 21 on 5 Dec 2026; its real output is pasted under it (it was also run 6 more times with the same result: 15/15 tests passed, all 7 mutants killed). The `SnipeSim` program in §8 was also run. The rules modelled (proxy bidding, increments, reserve, soft close) are common auction rules as I know them; real sites differ in details (eBay, for example, uses a hard close as far as I know), so the interview answer is to **state the rules you chose**.

---

## 1. Words you need today
> **In one line:** the auction vocabulary this design uses.
>
> **Picture:** a village fair auction: an auctioneer, a hammer, numbered paddles, and a clerk who knows everyone's secret limit.

| Word | Meaning |
|---|---|
| listing / auction | one item for sale with a start price, an end time and rules |
| bid | an offer; here always a **maximum** the bidder is willing to pay |
| proxy bidding | the system raises your bid automatically, one increment at a time, up to your maximum |
| current price | what the leader would pay now: second-highest maximum + one increment, capped at the leader's maximum |
| increment | the smallest step between bids; depends on the price band (Rs 5 below Rs 100, ...) |
| minimum next bid | current price + increment (or the start price if there are no bids) |
| reserve price | a hidden lowest price the seller accepts; below it there is no sale |
| hard close | the auction ends exactly at the end time |
| soft close (anti-sniping) | a bid in the last W seconds pushes the end to now + W |
| sniping | bidding in the last seconds so others can't respond |
| shill bidding | the seller (or friends) bidding to push the price up |
| outbid | you were leading and someone now leads, or your new maximum lost to a higher hidden one |
| paise | money as whole numbers of 1/100 rupee, so no rounding errors |

## 2. Requirements
> **In one line:** agree on the auction rules before the classes.
>
> **Picture:** the fair's rule board.

Functional:
- A seller creates an auction: start price, optional reserve, duration, soft-close window.
- Bidders place a maximum; the system answers LEADING, OUTBID (accepted but a higher hidden maximum leads) or REJECTED with a reason.
- Rules: minimum next bid; the leader may only **raise** their own maximum; the seller can't bid; no bids before opening or after the end; equal maximums go to the earlier bid.
- The visible price follows proxy rules; a single bidder whose maximum reaches the reserve lifts the price to the reserve.
- At the end: SOLD (winner, price), RESERVE_NOT_MET, UNSOLD (no bids) or CANCELLED.
- Notifications: outbid, auction extended, won.

Non-functional:
- Correct under many simultaneous bids on the same auction (a hot item in its last minute).
- Different auctions don't block each other.
- Deterministic tests: time comes from an injected clock.

Out of scope (say so): payments and shipping, Dutch/sealed-bid auctions (mentioned in §11), search.

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the auctioneer, the clerk's ledger, the rule card and the town crier.

| Class | Responsibility |
|---|---|
| `AuctionHouse` | creates auctions with ids, keeps them in a `ConcurrentHashMap`, wires the notification listener |
| `Auction` | state, end time, the ranking of proxies, the current price; validates and applies bids under its lock; closes and computes the result |
| `Proxy` (record) | one bidder's maximum and a sequence number (earlier = smaller) |
| `IncrementPolicy` (Strategy) | the step for a given price |
| `State` (enum) | SCHEDULED → OPEN → CLOSED, or → CANCELLED |
| `BidResult`, `Result` (records) | what a bid and a close return |
| `Listener` (Observer) | receives outbid/extended/won events |

## 4. Class diagram
> **In one line:** one house, many auctions, each with its own ranking and lock.
>
> **Picture:** one fairground, many stalls, each with its own clerk.

```text
AuctionHouse 1 ──── * Auction ──── 1 IncrementPolicy (Strategy: BANDS)
                         │ state: State          endsAt, price, seq, extensions
                         │ ranking: TreeSet<Proxy> (max desc, seq asc)   byBidder: Map<String, Proxy>
                         │ lock: ReentrantLock   clock: LongSupplier
                         └── * Listener (Observer)  ── events: "outbid at", "extended to", "won at"
Proxy(bidder, max, seq)   BidResult(outcome, reason, price, leader)   Result(status, winner, price)
```

## 5. APIs
> **In one line:** a few methods carry the whole flow.
>
> **Picture:** the buttons on the auctioneer's desk.

```text
Auction   AuctionHouse.create(seller, startPaise, reservePaise, durationMs, softWindowMs)   (opens it)
BidResult Auction.bid(bidder, maxPaise)     -> LEADING | OUTBID | REJECTED(reason), price, leader
long      Auction.minNext()                 -> start if no bids, else price + step(price)
Result    Auction.close()                   -> SOLD / RESERVE_NOT_MET / UNSOLD / CANCELLED (idempotent)
void      Auction.cancel()
```

## 6. The key design decisions
> **In one line:** six choices carry the whole design.
>
> **Picture:** six rules on the auctioneer's card.

1. **Store maximums, compute the price.** The price is a function of the two best maximums (and start/reserve), so it is recomputed after every bid instead of being patched. Recomputing is what makes the random test against a model possible.
2. **A `TreeSet` ordered by (max descending, seq ascending).** The leader is `first()`, the runner-up the next element; equal maximums are broken by the earlier sequence number, so the earlier bidder keeps the lead, the fair rule.
3. **Increments as a Strategy.** Price bands change per category or country; swapping the policy needs no change to `Auction` (a mutant with a flat increment shows tests notice).
4. **Soft close inside `bid`.** Extending the end is part of accepting a bid, under the same lock, so a bid and the extension can't be split by a close.
5. **Lazy closing.** No timer thread is required for correctness: any `bid` or `close` at or after `endsAt` closes the auction first. (A scheduler still calls `close()` at the end time to send "won" quickly.)
6. **One lock per auction.** A `ReentrantLock` inside each `Auction` serialises its bids; different auctions run in parallel. Sequence numbers are assigned under the lock, so "earlier" means "earlier through the lock".

## 7. The full program
> **In one line:** the whole design, a demo, 15 tests and 7 mutants in one file.
>
> **Picture:** the working auction on the table.

```java
import java.util.*;                                                      // TreeSet, HashMap, ArrayList, Random ...
import java.util.concurrent.*;                                           // ExecutorService, ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.*;                                             // LongSupplier, Supplier

public class AuctionLld {
    // ---------- money and rules ----------
    static String rs(long paise) { return String.format("Rs %,d.%02d", paise / 100, paise % 100); }
    interface IncrementPolicy { long step(long price); }                 // Strategy: how much the next bid must add
    static final IncrementPolicy BANDS = p -> p < 100_00 ? 5_00 : p < 1_000_00 ? 10_00 : p < 10_000_00 ? 50_00 : 100_00; // by price band, in paise

    enum State { SCHEDULED, OPEN, CLOSED, CANCELLED }
    enum Outcome { LEADING, OUTBID, REJECTED }
    record BidResult(Outcome outcome, String reason, long price, String leader) {
        public String toString() { return outcome + (reason.isEmpty() ? "" : "(" + reason + ")") + " price=" + rs(price) + " leader=" + leader; }
    }
    record Proxy(String bidder, long max, long seq) {}                   // a bidder's secret maximum; seq orders equal maximums (earlier wins)
    record Result(String status, String winner, long price) { public String toString() { return status + " winner=" + winner + " price=" + rs(price); } }
    interface Listener { void onEvent(String auctionId, String bidder, String event); } // Observer: outbid, won, extended ...

    // ---------- one auction: all changes under its own lock ----------
    static class Auction {
        final String id, seller; final long start, reserve, softWindowMs; final IncrementPolicy inc; final LongSupplier clock;
        long endsAt; State state = State.SCHEDULED; long price; long seq = 0; int extensions = 0;
        final TreeSet<Proxy> ranking = new TreeSet<>(Comparator.comparingLong(Proxy::max).reversed().thenComparingLong(Proxy::seq)); // best first
        final Map<String, Proxy> byBidder = new HashMap<>(); final List<String> log = new ArrayList<>(); final List<Listener> listeners = new ArrayList<>();
        final ReentrantLock lock = new ReentrantLock();
        Auction(String id, String seller, long start, long reserve, long endsAt, long softWindowMs, IncrementPolicy inc, LongSupplier clock) {
            if (start <= 0 || reserve < 0) throw new IllegalArgumentException("bad prices");
            this.id = id; this.seller = seller; this.start = start; this.reserve = reserve; this.endsAt = endsAt; this.softWindowMs = softWindowMs; this.inc = inc; this.clock = clock; this.price = start;
        }
        void open() { lock.lock(); try { if (state != State.SCHEDULED) throw new IllegalStateException(state + " -> OPEN"); state = State.OPEN; } finally { lock.unlock(); } }
        void cancel() { lock.lock(); try { if (state == State.CLOSED) throw new IllegalStateException("already closed"); state = State.CANCELLED; } finally { lock.unlock(); } }
        String leader() { return ranking.isEmpty() ? "-" : ranking.first().bidder(); }
        long minNext() { return ranking.isEmpty() ? start : price + inc.step(price); }
        boolean sellerMayBid() { return false; }
        boolean softClose() { return true; }

        long computePrice() {                                            // the visible price from the two best maximums
            if (ranking.isEmpty()) return start;
            Proxy top = ranking.first(); Iterator<Proxy> it = ranking.iterator(); it.next();
            long p = it.hasNext() ? priceFromSecond(top, it.next()) : start;
            p = Math.max(p, start);
            if (reserve > 0 && top.max() >= reserve) p = Math.max(p, reserve); // a single serious bidder lifts the price to the reserve
            return Math.min(p, top.max());
        }
        long priceFromSecond(Proxy top, Proxy second) { return Math.min(top.max(), second.max() + inc.step(second.max())); }

        BidResult bid(String bidder, long max) {
            lock.lock();
            try {
                long now = clock.getAsLong();
                if (state == State.OPEN && now >= endsAt) closeLocked();        // a late bid closes the auction first
                if (state != State.OPEN) return reject("not open: " + state);
                if (bidder.equals(seller) && !sellerMayBid()) return reject("seller cannot bid");
                Proxy old = byBidder.get(bidder); String before = leader();
                if (bidder.equals(before)) { if (max <= old.max()) return reject("must raise own max"); }
                else if (max < minNext()) return reject("below minimum " + rs(minNext()));
                if (old != null) ranking.remove(old);
                Proxy p = new Proxy(bidder, max, ++seq); ranking.add(p); byBidder.put(bidder, p);
                price = computePrice(); String after = leader();
                log.add(now + " " + bidder + " max " + rs(max) + " -> " + rs(price) + " " + after);
                if (!after.equals(before) && !before.equals("-")) fire(before, "outbid at " + rs(price));
                if (!after.equals(bidder)) fire(bidder, "outbid at " + rs(price)); // your proxy lost to a higher secret maximum
                if (softClose() && endsAt - now < softWindowMs) { endsAt = now + softWindowMs; extensions++; fire("*", "extended to " + endsAt); }
                return new BidResult(after.equals(bidder) ? Outcome.LEADING : Outcome.OUTBID, "", price, after);
            } finally { lock.unlock(); }
        }
        BidResult reject(String why) { return new BidResult(Outcome.REJECTED, why, price, leader()); }
        void fire(String who, String what) { for (Listener l : listeners) l.onEvent(id, who, what); }

        Result close() { lock.lock(); try { if (state == State.OPEN && clock.getAsLong() >= endsAt) closeLocked(); return result(); } finally { lock.unlock(); } }
        void closeLocked() {
            state = State.CLOSED;
            Result r = result(); if (r.status().equals("SOLD")) fire(r.winner(), "won at " + rs(r.price()));
        }
        Result result() {
            if (state == State.CANCELLED) return new Result("CANCELLED", "-", 0);
            if (state != State.CLOSED) return new Result(state.toString(), leader(), price);
            if (ranking.isEmpty()) return new Result("UNSOLD", "-", 0);
            if (reserve > 0 && ranking.first().max() < reserve) return new Result("RESERVE_NOT_MET", "-", 0);
            return new Result("SOLD", leader(), price);
        }
    }

    // ---------- the house: creates auctions and finds them ----------
    static class AuctionHouse {
        final Map<String, Auction> auctions = new ConcurrentHashMap<>(); final LongSupplier clock; final AtomicLong ids = new AtomicLong();
        final List<String> inbox = Collections.synchronizedList(new ArrayList<>()); final BiFunction<AuctionHouse, Object[], Auction> factory;
        AuctionHouse(LongSupplier clock) { this(clock, (h, a) -> new Auction((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], BANDS, h.clock)); }
        AuctionHouse(LongSupplier clock, BiFunction<AuctionHouse, Object[], Auction> factory) { this.clock = clock; this.factory = factory; }
        Auction create(String seller, long start, long reserve, long durationMs, long softWindowMs) {
            Auction a = factory.apply(this, new Object[]{"A" + ids.incrementAndGet(), seller, start, reserve, clock.getAsLong() + durationMs, softWindowMs});
            a.listeners.add((id, who, what) -> inbox.add(id + ":" + who + ":" + what)); auctions.put(a.id, a); a.open(); return a;
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class LaterTieWins extends Auction { LaterTieWins(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], BANDS, c); }
        BidResult bid(String b, long max) { Proxy old = byBidder.get(b); if (old == null && !ranking.isEmpty() && ranking.first().max() == max) { ranking.remove(ranking.first()); Proxy f = byBidder.values().stream().filter(p -> p.max() == max).findFirst().get(); ranking.add(new Proxy(f.bidder(), f.max(), Long.MAX_VALUE)); } return super.bid(b, max); } }
    static class PricePaysTopMax extends Auction { PricePaysTopMax(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], BANDS, c); }
        long priceFromSecond(Proxy top, Proxy second) { return top.max(); } }
    static class FlatIncrement extends Auction { FlatIncrement(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], p -> 5_00, c); } }
    static class HardClose extends Auction { HardClose(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], BANDS, c); }
        boolean softClose() { return false; } }
    static class SellerShills extends Auction { SellerShills(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], BANDS, c); }
        boolean sellerMayBid() { return true; } }
    static class IgnoresReserve extends Auction { IgnoresReserve(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], 0L, (long) a[4], (long) a[5], BANDS, c); } }
    static class NoMinimumCheck extends Auction { NoMinimumCheck(Object[] a, LongSupplier c) { super((String) a[0], (String) a[1], (long) a[2], (long) a[3], (long) a[4], (long) a[5], BANDS, c); }
        long minNext() { return 1; } }

    // ---------- a slow, obviously-right model: sort every bid from scratch ----------
    static long modelPrice(List<long[]> bids, long start, long reserve) {    // bids: {bidderIndex, max, seq}, latest per bidder only
        if (bids.isEmpty()) return start;
        List<long[]> s = new ArrayList<>(bids); s.sort((x, y) -> x[1] != y[1] ? Long.compare(y[1], x[1]) : Long.compare(x[2], y[2]));
        long top = s.get(0)[1], p = start;
        if (s.size() > 1) { long sec = s.get(1)[1]; p = Math.min(top, sec + BANDS.step(sec)); }
        p = Math.max(p, start); if (reserve > 0 && top >= reserve) p = Math.max(p, reserve); return Math.min(p, top);
    }
    static boolean randomRun(AuctionHouse h, long seed) {
        Random r = new Random(seed); long[] now = {0};
        AuctionHouse house = new AuctionHouse(() -> now[0], h.factory);
        long start = (1 + r.nextInt(50)) * 100_00L, reserve = r.nextBoolean() ? 0 : start + r.nextInt(5_000) * 100L;
        Auction a = house.create("seller", start, reserve, 60_000, 5_000);
        Map<Integer, long[]> latest = new HashMap<>(); long seq = 0; long end = 60_000;
        for (int k = 0; k < 40; k++) {
            now[0] += r.nextInt(4_000);
            int b = r.nextInt(5); String name = b == 4 ? "seller" : "u" + b;
            long modelPriceNow = modelPrice(new ArrayList<>(latest.values()), start, reserve);
            String leader = latest.isEmpty() ? "-" : "u" + latest.values().stream().sorted((x, y) -> x[1] != y[1] ? Long.compare(y[1], x[1]) : Long.compare(x[2], y[2])).findFirst().get()[0];
            long min = latest.isEmpty() ? start : modelPriceNow + BANDS.step(modelPriceNow);
            long max = r.nextInt(3) == 0 ? min + r.nextInt(3) * 5_00L : r.nextInt(3) == 0 ? min - 1 : min + r.nextInt(400_00);
            if (r.nextInt(6) == 0 && latest.containsKey(b)) max = latest.get(b)[1];  // the same max again
            boolean open = now[0] < end;
            boolean ok = open && b != 4 && (name.equals(leader) ? max > latest.get(b)[1] : max >= min);
            BidResult res = a.bid(name, max);
            if (ok) { latest.put(b, new long[]{b, max, ++seq}); if (end - now[0] < 5_000) end = now[0] + 5_000; }
            long mp = modelPrice(new ArrayList<>(latest.values()), start, reserve);
            if ((res.outcome() != Outcome.REJECTED) != ok || res.price() != mp && ok) return false;
            if (!open) break;
        }
        now[0] = end + 1; Result fin = a.close();
        long top = latest.values().stream().mapToLong(x -> x[1]).max().orElse(-1);
        String want = latest.isEmpty() ? "UNSOLD" : reserve > 0 && top < reserve ? "RESERVE_NOT_MET" : "SOLD";
        return fin.status().equals(want) && (!want.equals("SOLD") || fin.price() == modelPrice(new ArrayList<>(latest.values()), start, reserve));
    }

    // ---------- tests ----------
    static int passed = 0, failed = 0;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!PrintStreamHolder.quiet) System.out.println("  FAIL " + name); } }
    static boolean suite(BiFunction<AuctionHouse, Object[], Auction> f, boolean verbose) {
        int p0 = passed, f0 = failed; long[] now = {0}; Supplier<AuctionHouse> mk = () -> new AuctionHouse(() -> now[0], f);
        PrintStreamHolder.quiet = !verbose;
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 1: proxy: price = second max + increment
          a.bid("asha", 300_00); BidResult r = a.bid("ravi", 200_00);
          check("proxy price", r.outcome() == Outcome.OUTBID && r.price() == 210_00 && r.leader().equals("asha")); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 2: equal maximums: the earlier one wins
          a.bid("asha", 300_00); BidResult r = a.bid("ravi", 300_00);
          check("tie earlier wins", r.leader().equals("asha") && r.price() == 300_00); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 3: the increment depends on the price band
          a.bid("asha", 5_000_00); a.bid("ravi", 1_200_00);
          check("increment band", a.price == 1_250_00 && a.minNext() == 1_300_00); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 4: a bid below the minimum is refused
          a.bid("asha", 150_00); BidResult r = a.bid("ravi", 104_99);
          check("below minimum", r.outcome() == Outcome.REJECTED && a.price == 100_00); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 5: the seller cannot bid on their own item
          check("no shill bids", a.bid("sam", 500_00).outcome() == Outcome.REJECTED && a.leader().equals("-")); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 10_000); // 6: a bid in the last 10 s extends the end
          now[0] = 55_000; a.bid("asha", 200_00);
          check("soft close", a.endsAt == 65_000 && a.extensions == 1); now[0] = 60_001; check("still open after old end", a.bid("ravi", 300_00).outcome() == Outcome.LEADING); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 1_000_00, 60_000, 0); // 7: reserve not met: no sale
          a.bid("asha", 900_00); now[0] = 60_000;
          check("reserve not met", a.close().status().equals("RESERVE_NOT_MET")); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 1_000_00, 60_000, 0); // 8: one bidder above the reserve pays the reserve
          a.bid("asha", 1_500_00); now[0] = 60_000; Result r = a.close();
          check("reserve lifts price", r.status().equals("SOLD") && r.price() == 1_000_00 && r.winner().equals("asha")); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 9: the leader raising their own max doesn't raise the price
          a.bid("asha", 200_00); a.bid("ravi", 150_00); long p = a.price; BidResult r = a.bid("asha", 900_00);
          check("raise own max", r.outcome() == Outcome.LEADING && a.price == p && a.bid("asha", 900_00).outcome() == Outcome.REJECTED); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 10: notifications
          a.bid("asha", 200_00); a.bid("ravi", 400_00); now[0] = 60_000; a.close();
          check("events", h.inbox.equals(List.of("A1:asha:outbid at Rs 210.00", "A1:ravi:won at Rs 210.00"))); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 11: bids after the end are refused, and close is idempotent
          now[0] = 60_000; BidResult r = a.bid("asha", 500_00);
          check("late bid", r.outcome() == Outcome.REJECTED && a.close().status().equals("UNSOLD") && a.close().status().equals("UNSOLD")); }
        { now[0] = 0; AuctionHouse h = mk.get(); Auction a = h.create("sam", 100_00, 0, 60_000, 0);   // 12: cancelled auctions take no bids
          a.cancel(); check("cancelled", a.bid("asha", 500_00).outcome() == Outcome.REJECTED && a.close().status().equals("CANCELLED")); }
        boolean allRandom = true;                                              // 13: 2,000 random auctions against the model
        for (long s = 0; s < 2_000 && allRandom; s++) allRandom = randomRun(mk.get(), s);
        check("2,000 random auctions match the model", allRandom);
        { AtomicLong clk = new AtomicLong(); AuctionHouse h = new AuctionHouse(clk::get, f); Auction a = h.create("sam", 100_00, 0, Long.MAX_VALUE / 2, 0); // 14: 8 threads at once
          try (ExecutorService ex = Executors.newFixedThreadPool(8)) {
              for (int t = 0; t < 8; t++) { int id = t; ex.submit(() -> { Random r = new Random(id); for (int i = 0; i < 2_000; i++) a.bid("u" + id, a.minNext() + r.nextInt(50) * 100L); }); }
          }
          List<long[]> bids = new ArrayList<>(); for (Proxy p : a.byBidder.values()) bids.add(new long[]{0, p.max(), p.seq()});
          check("8 threads: price consistent with the final maximums", a.price == modelPrice(bids, 100_00, 0) && a.log.size() == a.seq); }
        PrintStreamHolder.quiet = false;
        return failed - f0 == 0 && passed - p0 == 15;
    }
    static class PrintStreamHolder { static boolean quiet; }

    public static void main(String[] args) {
        long[] now = {0}; AuctionHouse h = new AuctionHouse(() -> now[0]);
        Auction a = h.create("sam", 500_00, 2_000_00, 60_000, 10_000);         // start Rs 500, reserve Rs 2,000, 60 s, 10 s soft close
        System.out.println("demo: " + a.id + " start " + rs(a.start) + ", reserve hidden, ends at " + a.endsAt);
        String[][] script = {{"5000", "asha", "1500"}, {"8000", "ravi", "1200"}, {"20000", "ravi", "2600"}, {"30000", "sam", "9000"}, {"52000", "meena", "2650"}, {"58000", "asha", "3000"}, {"66000", "ravi", "3100"}};
        for (String[] s : script) { now[0] = Long.parseLong(s[0]); System.out.printf("  t=%5d %-6s max %-12s -> %s%n", now[0], s[1], rs(Long.parseLong(s[2]) * 100), a.bid(s[1], Long.parseLong(s[2]) * 100)); }
        System.out.println("  ends at " + a.endsAt + " after " + a.extensions + " extensions");
        now[0] = a.endsAt; System.out.println("  result: " + a.close());
        h.inbox.forEach(e -> System.out.println("  event " + e));
        System.out.println("tests on the real design:");
        boolean ok = suite((hh, x) -> new Auction((String) x[0], (String) x[1], (long) x[2], (long) x[3], (long) x[4], (long) x[5], BANDS, hh.clock), true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, BiFunction<AuctionHouse, Object[], Auction>> muts = new LinkedHashMap<>();
        muts.put("LaterTieWins", (hh, x) -> new LaterTieWins(x, hh.clock)); muts.put("PricePaysTopMax", (hh, x) -> new PricePaysTopMax(x, hh.clock));
        muts.put("FlatIncrement", (hh, x) -> new FlatIncrement(x, hh.clock)); muts.put("HardClose", (hh, x) -> new HardClose(x, hh.clock));
        muts.put("SellerShills", (hh, x) -> new SellerShills(x, hh.clock)); muts.put("IgnoresReserve", (hh, x) -> new IgnoresReserve(x, hh.clock));
        muts.put("NoMinimumCheck", (hh, x) -> new NoMinimumCheck(x, hh.clock));
        int killed = 0;
        for (var m : muts.entrySet()) { int p = passed, fl = failed; boolean survived = suite(m.getValue(), false); int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++; System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)")); }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo: A1 start Rs 500.00, reserve hidden, ends at 60000
  t= 5000 asha   max Rs 1,500.00  -> LEADING price=Rs 500.00 leader=asha
  t= 8000 ravi   max Rs 1,200.00  -> OUTBID price=Rs 1,250.00 leader=asha
  t=20000 ravi   max Rs 2,600.00  -> LEADING price=Rs 2,000.00 leader=ravi
  t=30000 sam    max Rs 9,000.00  -> REJECTED(seller cannot bid) price=Rs 2,000.00 leader=ravi
  t=52000 meena  max Rs 2,650.00  -> LEADING price=Rs 2,650.00 leader=meena
  t=58000 asha   max Rs 3,000.00  -> LEADING price=Rs 2,700.00 leader=asha
  t=66000 ravi   max Rs 3,100.00  -> LEADING price=Rs 3,050.00 leader=ravi
  ends at 76000 after 3 extensions
  result: SOLD winner=ravi price=Rs 3,050.00
  event A1:ravi:outbid at Rs 1,250.00
  event A1:asha:outbid at Rs 2,000.00
  event A1:ravi:outbid at Rs 2,650.00
  event A1:*:extended to 62000
  event A1:meena:outbid at Rs 2,700.00
  event A1:*:extended to 68000
  event A1:asha:outbid at Rs 3,050.00
  event A1:*:extended to 76000
  event A1:ravi:won at Rs 3,050.00
tests on the real design:
  15 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  LaterTieWins: killed (2 failing tests)
  PricePaysTopMax: killed (6 failing tests)
  FlatIncrement: killed (5 failing tests)
  HardClose: killed (3 failing tests)
  SellerShills: killed (2 failing tests)
  IgnoresReserve: killed (3 failing tests)
  NoMinimumCheck: killed (3 failing tests)
  7/7 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeSet` with a `Comparator` | a red-black tree; `add`/`remove` find the place by comparing, then rebalance | a sorted `ArrayList` with binary search and shifting | O(log n) (array: O(n) per insert) |
| `Comparator.comparingLong(Proxy::max).reversed().thenComparingLong(Proxy::seq)` | builds `(a, b) -> { int c = Long.compare(b.max(), a.max()); return c != 0 ? c : Long.compare(a.seq(), b.seq()); }` | that lambda written by hand | O(1) per compare |
| `ReentrantLock.lock()/unlock()` | a CAS on a state field; if taken, the thread is parked in a queue; `unlock` wakes the next | `synchronized (this) { ... }` | uncontended: a few ns |
| `ConcurrentHashMap.put` | locks only one bin while writing | a `HashMap` with one lock per bucket | O(1) average |
| `LongSupplier` clock | an interface with `getAsLong()`; tests pass `() -> now[0]` | `System.currentTimeMillis()` in production | O(1) |
| `Collections.synchronizedList` | wraps every method in `synchronized (mutex)` | a list guarded by one lock | O(1) extra per call |

Why **soft close** matters, simulated: 2,000 auctions, four bidders who raise by the minimum step each time they're outbid (coming back 1-30 s later) and one sniper who bids his full value 2 s before the end; all values random:

```java
import java.util.*;                                                      // Random, PriorityQueue

public class SnipeSim {                                                  // last-second sniping against bidders who raise step by step: hard close vs soft close
    static long step(long p) { return p < 1_000 ? 10 : 50; }             // rupees
    public static void main(String[] a) {
        for (boolean soft : new boolean[]{false, true}) {
            Random r = new Random(25); int auctions = 2_000, highestWon = 0, sniperWon = 0; long gapSum = 0;
            for (int t = 0; t < auctions; t++) {
                int n = 4; long[] val = new long[n + 1]; for (int i = 0; i <= n; i++) val[i] = 1_000 + r.nextInt(4_000); // bidder n is the sniper
                long[] max = new long[n + 1]; long end = 600, now = 0, price = 500; int leader = -1;
                PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.comparingLong(x -> x[0])); // {time, bidder}
                for (int i = 0; i < n; i++) q.add(new long[]{r.nextInt(500), i});        // incremental bidders arrive at random times
                q.add(new long[]{end - 2, n});                                  // the sniper bids his full value 2 s before the end
                while (!q.isEmpty() && q.peek()[0] < end) {
                    long[] e = q.poll(); now = e[0]; int b = (int) e[1]; if (b == leader) continue;
                    long minNext = leader < 0 ? price : price + step(price);
                    long bid = b == n ? val[n] : minNext;                       // step bidders offer just the minimum each time
                    if (bid > val[b] || bid < minNext) continue;
                    max[b] = Math.max(max[b], bid);
                    int top = -1, sec = -1; for (int i = 0; i <= n; i++) if (max[i] > 0) { if (top < 0 || max[i] > max[top]) { sec = top; top = i; } else if (sec < 0 || max[i] > max[sec]) sec = i; }
                    if (leader >= 0 && max[leader] == max[top]) top = leader;  // equal maximums: the earlier one keeps the lead
                    int old = leader; leader = top; price = sec < 0 ? Math.max(price, 500) : Math.min(max[top], max[sec] + step(max[sec]));
                    if (old >= 0 && old != leader && old != n) q.add(new long[]{now + 1 + r.nextInt(30), old}); // the outbid step bidder comes back 1-30 s later
                    if (b != leader && b != n) q.add(new long[]{now + 1 + r.nextInt(30), b});
                    if (soft && end - now < 60) end = now + 60;                 // a bid in the last minute adds a minute
                }
                int best = 0; for (int i = 1; i <= n; i++) if (val[i] > val[best]) best = i;
                long second = Arrays.stream(val).sorted().toArray()[n - 1];
                if (leader == best) highestWon++; if (leader == n) sniperWon++; gapSum += second - price;
            }
            System.out.printf("%s: highest-value bidder won %.1f%%, sniper won %.1f%% (fair share 20%%), price below the 2nd-highest value by Rs %d on average%n",
                soft ? "soft close (+60 s)" : "hard close        ", 100.0 * highestWon / auctions, 100.0 * sniperWon / auctions, gapSum / auctions);
        }
    }
}
```

Real output (JDK 21):

```text
hard close        : highest-value bidder won 25.4%, sniper won 86.1% (fair share 20%), price below the 2nd-highest value by Rs 2124 on average
soft close (+60 s): highest-value bidder won 98.0%, sniper won 21.2% (fair share 20%), price below the 2nd-highest value by Rs -7 on average
```

What it shows:
- **Hard close:** the sniper wins 86% of auctions (a fair share is 20%), often against people who valued the item more; the price ends ~Rs 2,100 below the second-highest value, so the seller loses too.
- **Soft close:** every late bid gives the others a minute to answer; the highest-value bidder wins 98% and the price lands at the second-highest value (plus at most an increment), which is what proxy bidding promises.
- Proxy bidding by itself already defeats sniping **if** everyone enters their true maximum early; soft close protects people who bid step by step.

## 9. Dry run of the demo
> **In one line:** follow the first lines of output by hand.
>
> **Picture:** tracing the auctioneer's ledger.

Start Rs 500, hidden reserve Rs 2,000, ends at 60 s, soft window 10 s.

| t (ms) | Bid | Ranking (max) after | Price rule | Price |
|---|---|---|---|---|
| 5,000 | asha 1,500 | asha 1,500 | one bidder, below reserve → start | 500 |
| 8,000 | ravi 1,200 (≥ min 510) | asha 1,500, ravi 1,200 | min(1,500, 1,200 + 50) | 1,250 (ravi OUTBID) |
| 20,000 | ravi 2,600 (≥ 1,300) | ravi 2,600, asha 1,500 | min(2,600, 1,550) = 1,550, then the leader's max ≥ reserve → 2,000 | 2,000 |
| 30,000 | sam 9,000 | unchanged | the seller can't bid | 2,000 |
| 52,000 | meena 2,650 (≥ 2,050) | meena 2,650, ravi 2,600 | min(2,650, 2,650); 8 s left < 10 s → ends at 62,000 | 2,650 |
| 58,000 | asha 3,000 | asha 3,000, meena 2,650 | min(3,000, 2,700); → ends at 68,000 | 2,700 |
| 66,000 | ravi 3,100 (accepted: the old end has passed but the extended end hasn't) | ravi 3,100, asha 3,000 | min(3,100, 3,050); → ends at 76,000 | 3,050 |

At 76,000 the close sells to ravi at Rs 3,050. He pays Rs 50 more than asha's maximum, not his own Rs 3,100.

## 10. Concurrency
> **In one line:** one lock per auction, sequence numbers taken under the lock, and nothing slow inside it.
>
> **Picture:** each stall has one clerk with one ledger; customers queue at that stall only.

- Test 14 runs **8 threads × 2,000 bids** on one auction; afterwards the price equals the model's price from the final maximums, and the log has exactly one line per accepted bid.
- `minNext()` read outside the lock is only a hint for the client; the real check is repeated inside `bid` under the lock.
- Notifications are fired while holding the lock here (simple, in-process). In production, put them on a queue (an outbox table or Kafka) and send after the commit, so a slow email server can't hold the auction lock.
- Across many servers, a JVM lock is not enough: keep each auction's bids on one owner (shard by auction id, single writer) or use a database row lock / optimistic version on the auction row (`UPDATE ... WHERE version = ?`).
- The end time is compared with the clock **inside** the lock, so a bid and the close can't both win.

## 11. Extensibility: likely follow-ups
> **In one line:** where each new rule plugs in.
>
> **Picture:** spare slots on the rule board.

| Follow-up | Change |
|---|---|
| Buy It Now | a `buyNowPrice`; a bid ≥ it (before the first bid, or while price < reserve) closes immediately as SOLD |
| Different increment tables | another `IncrementPolicy`, chosen per category |
| Cap on extensions | count `extensions` and stop extending after k, or never past a hard limit |
| Retract a bid | allowed only in narrow cases; remove the proxy, recompute the price from the remaining maximums (the recompute design makes this easy) |
| Sealed-bid / Vickrey | no visible price; at close the highest wins and pays the second-highest bid: the same `computePrice` without increments |
| Dutch (descending) auction | a price that drops on a schedule; the first acceptance wins: a different `Auction` type behind the same interface |
| Multiple units | sort maximums, the top k win, each pays the (k+1)-th maximum (uniform price), or their own bid |
| Deposits / blocked bidders | a `BidderPolicy` check before validation (KYC done, not banned, deposit held) |

## 12. Common mistakes
> **In one line:** the ways auction designs go wrong.
>
> **Picture:** the fair's complaint box.

1. **Charging the leader their own maximum.** Proxy bidding charges second-highest + increment; charging the maximum punishes honest bidders (mutant `PricePaysTopMax`).
2. **Ties to the later bidder.** The earlier bid must win equal maximums, or bidders learn to wait (mutant `LaterTieWins`).
3. **One fixed increment.** Rs 5 steps on a Rs 50,000 item make thousands of tiny bids (mutant `FlatIncrement`).
4. **No minimum bid check.** Lets bids below the current price in (mutant `NoMinimumCheck`).
5. **Letting the seller bid.** Shill bidding (mutant `SellerShills`); in real life also check linked accounts.
6. **Ignoring the reserve at close.** Sells below what the seller accepted (mutant `IgnoresReserve`).
7. **Hard close by accident.** Sniping wins (mutant `HardClose`, and §8's simulation).
8. **`double` for money.** Use paise in a `long`.
9. **Comparing the end time outside the lock.** A bid can be accepted after the close decided the winner.
10. **Reading `System.currentTimeMillis()` everywhere.** Tests become flaky; inject a clock.

## 13. Every-corner checklist
> **In one line:** the questions to answer before saying "done".
>
> **Picture:** the auctioneer's checklist before the hammer.

- No bids, one bid, equal maximums, the leader raising their own maximum, the same maximum twice.
- Bid exactly at the minimum, one paisa below it, exactly at the end time, just after an extension.
- Reserve 0 (none), a reserve met by one bidder, a reserve never met, a maximum exactly equal to the reserve.
- Seller bidding, cancelled auction, closing twice.
- Increment band boundaries (price exactly Rs 100, Rs 1,000, Rs 10,000).
- Many threads bidding at once; two servers seeing the same auction.
- Notifications: who is told what, and are they sent after the change is durable?

## 14. Interview questions with answers
> **In one line:** short answers that show you've thought it through.
>
> **Picture:** the whiteboard round.

1. **How is the current price computed?** min(leader's max, second max + increment(second max)), at least the start price; lifted to the reserve if the leader's max reaches it.
2. **Why store maximums instead of bids?** The bidder states their limit once; the system bids for them, and the price is always reproducible from the maximums.
3. **How do you break ties?** Earlier sequence number wins; the sequence is assigned under the auction's lock.
4. **Which patterns?** Strategy (increments), Observer (notifications), State (SCHEDULED/OPEN/CLOSED/CANCELLED), Factory (the house creates auctions).
5. **How do you stop sniping?** Soft close: a bid in the last W seconds extends the end to now + W; optionally cap the extensions.
6. **How do you close an auction?** Lazily on the next bid or close call at/after `endsAt`, plus a scheduler that calls `close()` at the end time to notify the winner.
7. **How do you handle concurrent bids?** One lock (or one writer) per auction; check and update inside it.
8. **How would you scale to millions of auctions?** Shard auctions by id; each auction has one owner; bids go through a queue per shard; reads of the price come from a cache updated by events.
9. **What if the winner doesn't pay?** Offer to the runner-up at their maximum ("second chance offer"), and mark the non-payer.
10. **How do you hide the reserve but tell people?** Show "reserve not met" until a maximum reaches it; never show the number.
11. **Why is the price not the leader's max?** That's what makes it safe to enter your true limit: you only pay what was needed to beat the others.
12. **How do you test it?** An injected clock, unit tests for each rule, a random comparison against a sort-from-scratch model, a multi-thread test, and mutants for each rule.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Two people both got "you won".** Two servers each closed the auction. Make close a conditional update (`state = CLOSED WHERE state = OPEN`) and send "won" only from the one that changed the row.
2. **A bid at 23:59:59.900 was accepted but the auction showed closed at 23:59:59.000 on the user's screen.** Client clocks differ; the server's clock and lock decide; show a server-time countdown.
3. **Sellers complain prices are low in the last minute.** Hard close and snipers; switch to soft close.
4. **The leader's maximum leaked in the UI.** The API returned the ranking; return only the price and the leader's display name.
5. **A hot auction's bids time out in its last minute.** Notifications sent inside the lock; move them to an outbox so the lock is held only for the in-memory update.
6. **A seller bids from a second account.** Detect shared devices, payment cards and addresses; block linked accounts per listing.
7. **Increment rules changed for one category, and old auctions changed price mid-way.** Store the increment policy version on the auction when it is created.
8. **Users ask for "bid retraction" after typos (Rs 50,000 instead of Rs 5,000).** Allow retraction within a short window or before the last hour; recompute the price from the remaining maximums.

## 16. Quick revision
> **In one line:** the auction on one card.
>
> **Picture:** the sticky note on the auctioneer's desk.

- Store maximums; price = min(top max, second max + step); ≥ start; lift to reserve when top max ≥ reserve.
- Ranking: TreeSet by (max desc, seq asc); earlier wins ties.
- Minimum next = price + step(price) (start if no bids); the leader may only raise.
- Soft close: a bid in the last W extends to now + W.
- States: SCHEDULED → OPEN → CLOSED / CANCELLED; close lazily and idempotently.
- One lock per auction; inject the clock; send notifications after the change.
