# System Design Day 30: Design a stock exchange (requirements, estimates for a billion orders a day, the order book and price-time priority matching checked against a slow model on 2,000 random sequences, limit/market/IOC orders and cancels, a single sequencer and a deterministic engine measured through 200 crash-and-replay points, why two engines without a sequencer disagree, pre-trade risk checks, market data over a lossy feed measured for 1,000 subscribers with sequence numbers, snapshots and heartbeats, sharding by symbol, failures)

**Goal:**
- Design the core of an exchange (like NASDAQ or a crypto exchange): members send **orders**; a **matching engine** pairs buyers and sellers by **price-time priority**; every member sees the same **market data**; nothing is ever lost or done twice.
- Understand the key ideas: the **order book** data structure, **one sequencer + a deterministic, single-threaded engine per symbol**, a **journal** that can be replayed exactly, **hot standby** engines, **pre-trade risk checks**, and **market data** with sequence numbers, snapshots and multicast.
- Handle the follow-ups: latency, fairness, sharding by symbol, the trading day (auctions, halts), and failures.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 (21.0.13.1) on 6 Dec 2026 with fixed seeds, and the real outputs are pasted under it: the estimates; an order book for one symbol checked against a slow list-scanning model on 2,000 random sequences and then run on 1,000,000 orders; a sequencer and journal with a primary, a hot backup and 200 crash-and-replay points, compared with two engines fed directly; and a market-data feed to 1,000 subscribers with 1 % packet loss.
- **No real exchange software, FIX engine or multicast network is used; nothing was installed.** How real exchanges work (FIX and binary protocols, multicast feeds such as ITCH, retransmission servers, auctions, circuit breakers, colocation) is described from memory, as I know it, not re-read online today. The loss rate, sizes and delays are my assumptions; the one timing figure (the 1,000,000-order run) varies between runs and only says "under 2 seconds".
- Builds on [Day 17](day-17-payment-system.md) (money and idempotency), [Day 27](day-27-ticket-booking.md) (contention on one hot item), [Day 29](day-29-distributed-message-queue.md) (logs and replication) and [LLD Day 26](../low-level-design/day-26-job-scheduler.md) (priority queues).

---

## 1. The problem
> **In one line:** match buy and sell orders fairly and instantly, never lose one, and tell everyone exactly what happened in the same order.
>
> **Picture:** a school swap market with one teacher at the desk: children queue with "I'll buy a sticker for up to 5 sweets" or "I'll sell one for at least 4"; the teacher pairs the best offers, first come first served at the same price, writes every swap in a numbered notebook and reads each line out to the whole room.

- **Fairness:** the best price wins; at the same price, whoever came first wins. Everyone must agree on "first".
- **Correctness:** no trade twice, none lost, no money or shares created; after a crash, the same state.
- **Speed:** members compete in microseconds; latency and its **predictability** matter.
- **Transparency:** all members get the same market data at the same time.

## 2. Key definitions
> **In one line:** the words of exchange design interviews.
>
> **Picture:** labels on the swap market's desk.

| Term | Meaning |
|---|---|
| Symbol / instrument | what is traded (`AAPL`, `BTC-USD`) |
| Bid / ask (offer) | an order to buy / to sell |
| Limit order | "buy 100 at **at most** 101" (or sell at **at least**); rests in the book if not filled |
| Market order | "buy 100 at any price"; takes the best prices now; never rests |
| IOC (immediate or cancel) | fill what you can now at the limit, cancel the rest |
| Order book | all resting orders: bids sorted high to low, asks low to high |
| Best bid / best ask, spread | the highest bid, the lowest ask, and the gap between them |
| Price-time priority | best price first; at the same price, the earliest order first (FIFO) |
| Maker / taker | the resting order / the incoming order that trades with it |
| Tick | the smallest price step (prices kept as integers of ticks, never floating point) |
| Sequencer | the single component that gives every event a number: the official order of events |
| Journal | the append-only, numbered list of input events; replaying it rebuilds the state |
| Market data (L1 / L2 / L3) | top of book / totals per price level / every order |
| Pre-trade risk check | "can this member afford this order?" before it reaches the book |

## 3. Step 1: requirements
> **In one line:** agree on order types, scale and guarantees before boxes.
>
> **Picture:** the rules pinned above the swap desk.

Functional:
- Place limit, market and IOC orders; cancel and modify (modify = cancel + new, losing time priority if the size goes up or the price changes, as I know most venues do).
- Match by price-time priority; report fills to both sides (execution reports).
- Publish market data (trades, L2 levels) to all members; members can recover from gaps.
- Pre-trade risk: reject orders exceeding buying power or position limits.
- Out of scope unless asked: clearing and settlement (T+1 days later), auctions, the members' trading UIs.

Non-functional:
- **Deterministic and exactly-once:** the same inputs in the same order always give the same trades.
- **Low and predictable latency:** say single-digit to tens of microseconds inside the engine; the network dominates.
- **High availability:** a failed engine is replaced in seconds without losing an accepted order.
- **Fairness:** one official order of events; equal access to market data.
- **Auditability:** every event kept for years (regulators).

## 4. Step 2: estimates
> **In one line:** a billion orders a day is under a million a second at peak; one thread per symbol shard easily keeps up; the journal is tens of GB a day.
>
> **Picture:** the back of the teacher's notebook.

```java
// Back-of-the-envelope numbers for a stock exchange (all inputs are assumptions stated here).
public class ExchangeEstimates {
    public static void main(String[] a) {
        long ordersPerDay = 1_000_000_000L; double hours = 6.5; long peakFactor = 20;
        double avg = ordersPerDay / (hours * 3600); double peak = avg * peakFactor;
        System.out.printf("orders: %,d per day over %.1f trading hours -> average %,.0f/s, peak (x%d) %,.0f/s%n", ordersPerDay, hours, avg, peakFactor, peak);
        long msgBytes = 64; double journalGB = ordersPerDay * 1.3 * msgBytes / 1e9;   // orders + cancels/modifies ~ 1.3 events per order
        System.out.printf("journal: ~1.3 events per order x %d bytes = %.0f GB per day, %.1f TB per year (250 trading days)%n", msgBytes, journalGB, journalGB * 250 / 1000);
        double budgetUs = 1e6 / peak;
        System.out.printf("one engine thread at peak: %.1f microseconds per order if a single thread handled every symbol%n", budgetUs);
        long symbols = 8_000; double topShare = 0.30;
        System.out.printf("sharded by symbol: %,d symbols; if the top 10 symbols take %.0f%% of traffic, each of them alone gets about %,.0f orders/s at peak%n", symbols, topShare * 100, peak * topShare / 10);
        double mdUpdates = peak * 1.5, mdBytes = 40;
        System.out.printf("market data at peak: %,.0f updates/s x %.0f bytes = %.0f MB/s per feed; unicast to 500 members would be %.1f GB/s%n", mdUpdates, mdBytes, mdUpdates * mdBytes / 1e6, mdUpdates * mdBytes * 500 / 1e9);
        long accounts = 5_000_000, perAccountBytes = 200;
        System.out.printf("risk state in memory: %,d accounts x %d bytes = %.1f GB%n", accounts, perAccountBytes, accounts * perAccountBytes / 1e9);
    }
}
```

Real output (JDK 21):

```text
orders: 1,000,000,000 per day over 6.5 trading hours -> average 42,735/s, peak (x20) 854,701/s
journal: ~1.3 events per order x 64 bytes = 83 GB per day, 20.8 TB per year (250 trading days)
one engine thread at peak: 1.2 microseconds per order if a single thread handled every symbol
sharded by symbol: 8,000 symbols; if the top 10 symbols take 30% of traffic, each of them alone gets about 25,641 orders/s at peak
market data at peak: 1,282,051 updates/s x 40 bytes = 51 MB/s per feed; unicast to 500 members would be 25.6 GB/s
risk state in memory: 5,000,000 accounts x 200 bytes = 1.0 GB
```

- **Peak ~855,000 orders/s** across all symbols, but **per symbol** far less: even a very busy symbol gets tens of thousands per second, which **one thread** handles (the lesson's simple Java book did 1,000,000 orders in under 2 seconds; tuned engines are much faster, as I know it).
- **Journal ~83 GB/day:** small enough to keep on fast local disks and replicate; years of it go to cheap storage for audit.
- **Market data:** 51 MB/s per feed is fine with **multicast** (sent once, copied by the network); unicast to every member would be 25.6 GB/s.
- **Risk state** fits in memory (about 1 GB), so checks can be in-process lookups, not database calls.

## 5. Step 3: the API
> **In one line:** members speak a session protocol (FIX or binary) to a gateway; everything is asynchronous messages, not request/response.
>
> **Picture:** order slips handed over the counter and receipts read back.

```text
NewOrder     {clOrdId, account, symbol, side, type LMT|MKT|IOC, price (ticks), qty}
Cancel       {clOrdId, origClOrdId}
Replace      {clOrdId, origClOrdId, newPrice, newQty}
ExecReport   {clOrdId, orderId, status NEW|PARTIAL|FILLED|CANCELED|REJECTED, lastQty, lastPx, leavesQty, seq}
MarketData   {seq, symbol, type ADD|DEL|TRADE|LEVEL, side, price, qty}   (multicast; recovery by snapshot/retransmit)
```

- **`clOrdId` makes sends idempotent per session:** a retry with the same id is recognised (as in [Day 17](day-17-payment-system.md)).
- **Sessions have sequence numbers** both ways, so gaps after reconnects are detected and resent (FIX does this, as I know it).

## 6. Step 4: the data model
> **In one line:** in memory, a sorted map of price levels with a FIFO queue per level and an index by order id; on disk, only the journal.
>
> **Picture:** the teacher's two trays of slips, sorted by price, each a queue.

| Structure | Holds | Why |
|---|---|---|
| bids: sorted map price → queue (high to low) | resting buys | best bid = first key: O(log levels) |
| asks: sorted map price → queue (low to high) | resting sells | best ask = first key |
| index orderId → order | every resting order | cancel in O(1) to find (real engines unlink from an intrusive list in O(1)) |
| journal (append-only file) | every sequenced input event | replay = recovery, audit |
| accounts: id → balance, reserved, positions | risk state | pre-trade checks |

Prices are **integers in ticks** (cents), never `double`: 0.1 + 0.2 isn't 0.3 in floating point, and equal prices must compare equal.

## 7. Step 5: the high-level design
> **In one line:** gateways → risk → sequencer (journal) → one matching engine per symbol shard (plus hot backups reading the same journal) → execution reports and market data.
>
> **Picture:** clerks take slips, a checker checks pockets, one numberer stamps each slip, the teacher matches them, a reader announces every swap.

```text
members ──FIX/binary──► gateways (sessions, validation, clOrdId dedupe)
                            │
                            ▼
                     pre-trade risk (in memory)
                            │
                            ▼
              sequencer: assign seq, append to journal (replicated) ──► journal on disk
                            │ (same numbered stream)
                ┌───────────┴─────────────┐
                ▼                         ▼
      matching engine (primary)   matching engine (hot backup, same inputs, outputs discarded)
                │
                ├──► execution reports ──► gateways ──► members
                └──► market data publisher ──multicast──► members (+ snapshot and retransmit servers)
```

- **Single-threaded engine per shard:** no locks, no races, perfectly deterministic; shard by symbol so many engines run in parallel.
- **The sequencer is the single source of "first"** and the journal makes everything after it replayable (an event-sourcing design, [Backend Day 31](../backend/day-31-event-sourcing-cqrs.md)).

## 8. Deep dive: the order book and matching
> **In one line:** an incoming order eats the best opposite level, oldest first, until it no longer crosses; a limit order's remainder rests.
>
> **Picture:** the teacher takes the cheapest seller's slip first, and among equal prices the slip at the front of the queue.

```java
import java.util.*;

// A price-time priority matching engine for one symbol: limit, market and IOC orders, cancels.
// Checked against a slow model (a plain list scanned for the best order) on 2,000 random sequences,
// then run on 1,000,000 random orders with a count of resting orders looked at, tree book vs list scan.
public class OrderBook {
    static final class Order { final long id, price; final boolean buy; long qty; final String type;
        Order(long id, boolean buy, long price, long qty, String type) { this.id = id; this.buy = buy; this.price = price; this.qty = qty; this.type = type; } }

    // the real book: price levels in sorted maps, a FIFO queue per level, an id index for cancels
    final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder()), asks = new TreeMap<>();
    final Map<Long, Order> byId = new HashMap<>(); long looked = 0;
    List<String> submit(Order o) {
        List<String> trades = new ArrayList<>(); TreeMap<Long, ArrayDeque<Order>> other = o.buy ? asks : bids;
        while (o.qty > 0 && !other.isEmpty()) {
            Map.Entry<Long, ArrayDeque<Order>> best = other.firstEntry(); long p = best.getKey();
            if (!o.type.equals("MKT") && (o.buy ? p > o.price : p < o.price)) break;    // no longer crosses
            ArrayDeque<Order> q = best.getValue(); Order r = q.peekFirst(); looked++;
            long f = Math.min(o.qty, r.qty); o.qty -= f; r.qty -= f;
            trades.add((o.buy ? o.id + "<-" + r.id : r.id + "<-" + o.id) + " " + f + "@" + p);   // buyer<-seller qty@resting price
            if (r.qty == 0) { q.pollFirst(); byId.remove(r.id); if (q.isEmpty()) other.pollFirstEntry(); }
        }
        if (o.qty > 0 && o.type.equals("LMT")) { (o.buy ? bids : asks).computeIfAbsent(o.price, k -> new ArrayDeque<>()).addLast(o); byId.put(o.id, o); }
        return trades;                                                          // MKT and IOC leftovers are cancelled
    }
    boolean cancel(long id) {
        Order o = byId.remove(id); if (o == null) return false;
        TreeMap<Long, ArrayDeque<Order>> side = o.buy ? bids : asks; ArrayDeque<Order> q = side.get(o.price);
        q.remove(o); if (q.isEmpty()) side.remove(o.price); return true;        // O(level length); real engines use an intrusive linked list
    }
    String state() { StringBuilder sb = new StringBuilder();
        for (var e : bids.entrySet()) for (Order o : e.getValue()) sb.append("B").append(o.id).append(':').append(o.qty).append('@').append(e.getKey()).append(' ');
        for (var e : asks.entrySet()) for (Order o : e.getValue()) sb.append("S").append(o.id).append(':').append(o.qty).append('@').append(e.getKey()).append(' ');
        return sb.toString(); }

    // the slow model: all resting orders in one list in arrival order; each step scans for the best
    static final class Model { final List<Order> rest = new ArrayList<>(); long looked = 0;
        List<String> submit(Order o) { List<String> t = new ArrayList<>();
            while (o.qty > 0) { Order best = null;
                for (Order r : rest) { looked++; if (r.buy == o.buy) continue;
                    boolean crosses = o.type.equals("MKT") || (o.buy ? r.price <= o.price : r.price >= o.price);
                    if (crosses && (best == null || (o.buy ? r.price < best.price : r.price > best.price))) best = r; }   // first in list wins ties = earliest
                if (best == null) break;
                long f = Math.min(o.qty, best.qty); o.qty -= f; best.qty -= f;
                t.add((o.buy ? o.id + "<-" + best.id : best.id + "<-" + o.id) + " " + f + "@" + best.price);
                if (best.qty == 0) rest.remove(best); }
            if (o.qty > 0 && o.type.equals("LMT")) rest.add(o); return t; }
        boolean cancel(long id) { return rest.removeIf(r -> r.id == id); }
        String state() { List<Order> b = new ArrayList<>(), s = new ArrayList<>();
            for (Order r : rest) (r.buy ? b : s).add(r);
            b.sort(Comparator.comparingLong((Order r) -> -r.price)); s.sort(Comparator.comparingLong(r -> r.price));   // stable: arrival order inside a price
            StringBuilder sb = new StringBuilder();
            for (Order o : b) sb.append("B").append(o.id).append(':').append(o.qty).append('@').append(o.price).append(' ');
            for (Order o : s) sb.append("S").append(o.id).append(':').append(o.qty).append('@').append(o.price).append(' ');
            return sb.toString(); } }

    static Order rnd(Random r, long id) { String t = r.nextInt(10) < 7 ? "LMT" : r.nextBoolean() ? "MKT" : "IOC";
        return new Order(id, r.nextBoolean(), 95 + r.nextInt(11), 1 + r.nextInt(50), t); }

    public static void main(String[] a) {
        OrderBook b = new OrderBook();
        System.out.println("demo (prices in cents; trades are buyer<-seller qty@price):");
        System.out.println("  S1 sell 100 @ 101          -> " + b.submit(new Order(1, false, 101, 100, "LMT")));
        System.out.println("  S2 sell  50 @ 100          -> " + b.submit(new Order(2, false, 100, 50, "LMT")));
        System.out.println("  S3 sell  70 @ 101          -> " + b.submit(new Order(3, false, 101, 70, "LMT")));
        System.out.println("  B4 buy  120 @ 101          -> " + b.submit(new Order(4, true, 101, 120, "LMT")) + "  (best price first, then oldest)");
        System.out.println("  B5 buy  200 @ 99           -> " + b.submit(new Order(5, true, 99, 200, "LMT")) + "  (rests)");
        System.out.println("  B6 market buy 200          -> " + b.submit(new Order(6, true, 0, 200, "MKT")) + "  (the 100 left over is cancelled)");
        System.out.println("  S7 IOC sell 300 @ 98       -> " + b.submit(new Order(7, false, 98, 300, "IOC")) + "  (fills 200 at 99, rest cancelled)");
        System.out.println("  B8 buy 10 @ 97, cancel B8  -> " + b.submit(new Order(8, true, 97, 10, "LMT")) + " cancel=" + b.cancel(8) + " cancel again=" + b.cancel(8));
        System.out.println("  book now: [" + b.state().trim() + "]");

        int ok = 0; long trades = 0;
        for (int seed = 1; seed <= 2_000; seed++) {
            Random r = new Random(seed), r2 = new Random(seed); OrderBook x = new OrderBook(); Model m = new Model(); boolean same = true; long id = 0;
            for (int step = 0; step < 200 && same; step++) {
                if (r.nextInt(6) == 0) { long c = 1 + r.nextInt((int) Math.max(1, id)); same = x.cancel(c) == m.cancel(c); continue; }
                id++; long s = r.nextLong(); Random o1 = new Random(s), o2 = new Random(s);
                List<String> t1 = x.submit(rnd(o1, id)), t2 = m.submit(rnd(o2, id)); trades += t1.size(); same = t1.equals(t2);
            }
            if (same && x.state().equals(m.state())) ok++;
        }
        System.out.printf("random check: %,d of 2,000 sequences (200 operations each, %,d trades) gave the same trades and book as the slow model%n", ok, trades);

        Random r = new Random(30); OrderBook big = new OrderBook(); long nTrades = 0; long t0 = System.nanoTime();
        for (long id = 1; id <= 1_000_000; id++) nTrades += big.submit(rnd(r, id)).size();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.printf("1,000,000 orders on the tree book: %,d trades, %,d resting orders looked at, %,d orders resting at the end%n", nTrades, big.looked, big.byId.size());
        Random r3 = new Random(30); Model slow = new Model(); OrderBook same = new OrderBook();
        for (long id = 1; id <= 20_000; id++) { long s = r3.nextLong(); slow.submit(rnd(new Random(s), id)); same.submit(rnd(new Random(s), id)); }
        System.out.printf("a separate run of 20,000 orders: list scan looked at %,d resting orders, the tree book at %,d (%,d times fewer)%n", slow.looked, same.looked, slow.looked / same.looked);
        System.out.println("time for the 1,000,000 orders: " + (ms < 2000 ? "under 2 seconds" : "over 2 seconds") + " on this machine (varies; real engines are tuned far more)");
    }
}
```

Real output (JDK 21):

```text
demo (prices in cents; trades are buyer<-seller qty@price):
  S1 sell 100 @ 101          -> []
  S2 sell  50 @ 100          -> []
  S3 sell  70 @ 101          -> []
  B4 buy  120 @ 101          -> [4<-2 50@100, 4<-1 70@101]  (best price first, then oldest)
  B5 buy  200 @ 99           -> []  (rests)
  B6 market buy 200          -> [6<-1 30@101, 6<-3 70@101]  (the 100 left over is cancelled)
  S7 IOC sell 300 @ 98       -> [5<-7 200@99]  (fills 200 at 99, rest cancelled)
  B8 buy 10 @ 97, cancel B8  -> [] cancel=true cancel again=false
  book now: []
random check: 2,000 of 2,000 sequences (200 operations each, 242,272 trades) gave the same trades and book as the slow model
1,000,000 orders on the tree book: 856,050 trades, 856,050 resting orders looked at, 23,426 orders resting at the end
a separate run of 20,000 orders: list scan looked at 8,103,547 resting orders, the tree book at 17,003 (476 times fewer)
time for the 1,000,000 orders: under 2 seconds on this machine (varies; real engines are tuned far more)
```

- **Demo:** B4 (buy 120 at 101) first took S2's 50 at **100** (better price, even though S1 came earlier), then **70 of S1** at 101 (S1 is older than S3 at the same price). The trade price is the **resting order's price**: the buyer willing to pay 101 got 50 at 100.
- **Market** B6 swept 30 + 70 and the 100 left over was cancelled (never rests). **IOC** S7 filled 200 against B5 at 99 and cancelled the remaining 100. A second cancel of B8 returned false (already gone).
- **2,000 of 2,000 random sequences** (with cancels, 242,272 trades) produced exactly the same trades and final book as the slow model, which simply scans a list for the best order.
- **Why the tree:** on a separate run of 20,000 orders the list scan looked at **8,103,547** resting orders, the tree book at **17,003** (476× fewer): the tree jumps straight to the best level, and each look results in a trade.
- **Real engines** (as I know them) go further: arrays indexed by price tick instead of a tree when the price range is narrow, intrusive doubly linked lists for O(1) cancel, preallocated objects (no GC pauses, see [Backend Day 33](../backend/day-33-jvm-memory-garbage-collection.md)), and pinned CPU cores.

## 9. Deep dive: the sequencer, the journal and determinism
> **In one line:** give every event one official number, journal it, and run a deterministic engine: primaries, backups and replays then always agree.
>
> **Picture:** the numbered notebook: anyone who reads it from line 1 can redo every swap and end up with exactly the same trays.

```java
import java.util.*;

// Why exchanges put one sequencer in front of a deterministic engine.
// 3 gateways send 100,000 orders. (1) With a sequencer: every event gets a number, is journaled, and the
// primary, a hot backup and any replay after a crash apply the same list in the same order.
// (2) Without one: each engine receives the gateways' messages directly with its own network delays.
public class Sequencer {
    record Ev(long id, int gw, long sentUs, boolean buy, long price, long qty) {}
    static final class Engine {                                                // a compact price-time book + a running fingerprint
        final TreeMap<Long, ArrayDeque<long[]>> bids = new TreeMap<>(Comparator.reverseOrder()), asks = new TreeMap<>();
        long hash = 17, trades = 0;
        void apply(Ev e) {
            long q = e.qty(); TreeMap<Long, ArrayDeque<long[]>> other = e.buy() ? asks : bids;
            while (q > 0 && !other.isEmpty()) {
                long p = other.firstKey(); if (e.buy() ? p > e.price() : p < e.price()) break;
                ArrayDeque<long[]> lv = other.firstEntry().getValue(); long[] r = lv.peekFirst(); long f = Math.min(q, r[1]);
                q -= f; r[1] -= f; trades++; hash = hash * 31 + e.id() * 1_000_003 + r[0] * 7919 + f * 101 + p;   // every trade changes the fingerprint
                if (r[1] == 0) { lv.pollFirst(); if (lv.isEmpty()) other.pollFirstEntry(); }
            }
            if (q > 0) (e.buy() ? bids : asks).computeIfAbsent(e.price(), k -> new ArrayDeque<>()).addLast(new long[]{e.id(), q});
        }
    }
    public static void main(String[] a) {
        Random r = new Random(30); List<Ev> sent = new ArrayList<>(); long[] clock = new long[3];
        for (long id = 1; id <= 100_000; id++) { int g = r.nextInt(3); clock[g] += 1 + r.nextInt(20);   // microseconds
            sent.add(new Ev(id, g, clock[g], r.nextBoolean(), 98 + r.nextInt(5), 1 + r.nextInt(100))); }
        // the sequencer: orders by arrival at the sequencer (send time + one network delay), numbers them, journals them
        Random net = new Random(7); List<long[]> arr = new ArrayList<>();
        for (Ev e : sent) arr.add(new long[]{e.sentUs() + 5 + net.nextInt(30), e.id()});
        arr.sort(Comparator.<long[]>comparingLong(x -> x[0]).thenComparingLong(x -> x[1]));
        List<Ev> journal = new ArrayList<>(); for (long[] x : arr) journal.add(sent.get((int) x[1] - 1));
        Engine primary = new Engine(), backup = new Engine(); long[] after = new long[journal.size()]; int agree = 0;
        for (int i = 0; i < journal.size(); i++) { primary.apply(journal.get(i)); backup.apply(journal.get(i)); after[i] = primary.hash;
            if ((i + 1) % 10_000 == 0 && primary.hash == backup.hash) agree++; }
        System.out.printf("with a sequencer: %,d events journaled, %,d trades; primary and hot backup identical at %d of 10 checkpoints%n", journal.size(), primary.trades, agree);
        Random cr = new Random(99); int recovered = 0;
        for (int t = 0; t < 200; t++) { int crashAt = 1 + cr.nextInt(journal.size() - 1);           // the engine dies after event crashAt
            Engine fresh = new Engine(); for (int i = 0; i < crashAt; i++) fresh.apply(journal.get(i));   // a new process replays the journal
            boolean sameAtCrash = fresh.hash == after[crashAt - 1];
            for (int i = crashAt; i < journal.size(); i++) fresh.apply(journal.get(i));               // then carries on with live traffic
            if (sameAtCrash && fresh.hash == primary.hash) recovered++; }
        System.out.printf("crash and replay: at %d of 200 random crash points, replaying the journal rebuilt exactly the state at the crash and the same final state%n", recovered);
        int diverged = 0; long diffTrades = 0;
        for (int run = 1; run <= 20; run++) {                                   // no sequencer: each engine has its own delays
            Engine x = new Engine(), y = new Engine();
            for (Engine en : new Engine[]{x, y}) { Random d = new Random(run * 2L + (en == x ? 0 : 1)); List<long[]> got = new ArrayList<>();
                for (Ev e : sent) got.add(new long[]{e.sentUs() + 5 + d.nextInt(30), e.id()});
                got.sort(Comparator.<long[]>comparingLong(z -> z[0]).thenComparingLong(z -> z[1]));
                for (long[] z : got) en.apply(sent.get((int) z[1] - 1)); }
            if (x.hash != y.hash) diverged++; diffTrades += Math.abs(x.trades - y.trades);
        }
        System.out.printf("without a sequencer: the two engines ended in different states in %d of 20 runs (trade counts differed by %,d in total)%n", diverged, diffTrades);
    }
}
```

Real output (JDK 21):

```text
with a sequencer: 100,000 events journaled, 83,757 trades; primary and hot backup identical at 10 of 10 checkpoints
crash and replay: at 200 of 200 random crash points, replaying the journal rebuilt exactly the state at the crash and the same final state
without a sequencer: the two engines ended in different states in 20 of 20 runs (trade counts differed by 924 in total)
```

- **With a sequencer:** primary and hot backup were identical at **10 of 10** checkpoints, and at **200 of 200** random crash points a fresh engine replaying the journal rebuilt **exactly** the state at the crash and then the same final state. Recovery = replay; failover = switch to the backup that already has the state.
- **Without one:** two engines receiving the same orders directly (each with its own small network delays) ended **different in 20 of 20 runs**: a few microseconds of reordering changes who is "first" at a price, and so who trades. That's why "first" must be decided in **one** place.
- **Determinism rules for the engine:** no wall-clock reads (timestamps come from the sequencer), no randomness, no iteration over unordered hash maps that could affect output, no threads inside a shard.
- **Faster recovery:** snapshot the engine state every N events (e.g. at the end of each sequencer batch) and replay only the journal after the snapshot.
- **The sequencer itself** must be replicated: the journal is written to a quorum (or a primary with synchronous standbys) before events go to the engine; its failover uses a consensus or a fencing step so that two sequencers never number events at once (as in [Day 24](day-24-distributed-key-value-store.md)).

## 10. Deep dive: pre-trade risk
> **In one line:** check and reserve the buyer's money or the seller's shares before the order reaches the book.
>
> **Picture:** the checker looks in your pocket and holds your sweets aside until the swap is done.

- **Buy limit order:** reserve price × qty (+ fees) from available cash; release the unused part on cancel or a fill at a better price. **Market buy:** reserve with a price collar (e.g. last price + 5 %) or reject.
- **Sell:** reserve the shares (or margin for short sales).
- **Where:** in memory, in the same sequenced path (or as its own deterministic step before the engine), so two orders can't both spend the same cash.
- **Limits:** max order size, max notional, max orders per second per member ("fat finger" and runaway-algorithm protection), price bands around the last trade.

## 11. Deep dive: market data
> **In one line:** publish numbered incremental updates by multicast; clients detect gaps by sequence numbers and recover by snapshot or retransmit; heartbeats reveal a lost tail.
>
> **Picture:** the reader announces numbered lines; a child who missed line 41 asks for the current trays (or for line 41 again); a regular "we're at line 500" announcement tells children they missed the end.

```java
import java.util.*;

// Market data: the engine publishes incremental price-level updates (seq, side, price, new total qty; 0 = level gone).
// 1,000 subscribers receive them over a lossy feed (each packet lost with probability 1%, like UDP multicast).
// Naive clients apply whatever arrives; careful clients check sequence numbers and, on a gap, fetch a snapshot.
public class MarketData {
    record Upd(long seq, boolean bid, int price, long qty) {}
    public static void main(String[] a) {
        Random r = new Random(30); TreeMap<Integer, Long> bids = new TreeMap<>(), asks = new TreeMap<>(); List<Upd> feed = new ArrayList<>();
        for (long s = 1; s <= 50_000; s++) {
            boolean bid = r.nextBoolean(); int price = bid ? 9_980 + r.nextInt(20) : 10_001 + r.nextInt(20);
            long q = r.nextInt(4) == 0 ? 0 : 100 * (1 + r.nextInt(50));
            (bid ? bids : asks).put(price, q); if (q == 0) (bid ? bids : asks).remove(price);
            feed.add(new Upd(s, bid, price, q));
        }
        int naiveOk = 0, carefulOk = 0, hbOk = 0; long snapshots = 0, lost = 0; Random loss = new Random(5);
        for (int c = 0; c < 1_000; c++) {
            TreeMap<Integer, Long> nb = new TreeMap<>(), na = new TreeMap<>(), cb = new TreeMap<>(), ca = new TreeMap<>(); long expect = 1;
            TreeMap<Integer, Long> tb = new TreeMap<>(), ta = new TreeMap<>();   // the server's book as it publishes (for snapshots)
            for (Upd u : feed) {
                (u.bid() ? tb : ta).put(u.price(), u.qty()); if (u.qty() == 0) (u.bid() ? tb : ta).remove(u.price());
                if (loss.nextInt(100) == 0) { lost++; continue; }                 // this subscriber never sees the packet
                apply(u.bid() ? nb : na, u);                                     // naive: apply and hope
                if (u.seq() == expect) { apply(u.bid() ? cb : ca, u); expect++; }
                else { snapshots++; cb = new TreeMap<>(tb); ca = new TreeMap<>(ta); expect = u.seq() + 1; }   // gap: snapshot as of this seq
            }
            if (nb.equals(bids) && na.equals(asks)) naiveOk++;
            if (cb.equals(bids) && ca.equals(asks)) carefulOk++;
            if (expect <= feed.size()) { snapshots++; cb = new TreeMap<>(tb); ca = new TreeMap<>(ta); }   // a heartbeat says "last seq = 50,000": the tail was lost
            if (cb.equals(bids) && ca.equals(asks)) hbOk++;
        }
        System.out.printf("50,000 updates to 1,000 subscribers, %,d packets lost in total (1%%)%n", lost);
        System.out.printf("naive clients with the correct final book:            %,d of 1,000%n", naiveOk);
        System.out.printf("clients checking sequence numbers (snapshot on a gap): %,d of 1,000 (a lost last packet leaves no gap to see)%n", carefulOk);
        System.out.printf("... plus a heartbeat carrying the latest seq:          %,d of 1,000, using %,d snapshots in total (about %d per client)%n", hbOk, snapshots, snapshots / 1_000);
        long updBytes = 32, levels = bids.size() + asks.size();
        System.out.printf("sizes: one update %d bytes; one snapshot of this book %d levels x 16 bytes = %d bytes%n", updBytes, levels, levels * 16);
        System.out.printf("recovery cost per client: snapshots about %,d bytes vs re-sending just the lost packets about %,d bytes%n", snapshots / 1_000 * levels * 16, lost / 1_000 * updBytes);
        System.out.printf("sending: multicast = 50,000 packets from the exchange; unicast to 1,000 clients = %,d packets%n", 50_000L * 1_000);
    }
    static void apply(TreeMap<Integer, Long> side, Upd u) { if (u.qty() == 0) side.remove(u.price()); else side.put(u.price(), u.qty()); }
}
```

Real output (JDK 21):

```text
50,000 updates to 1,000 subscribers, 500,838 packets lost in total (1%)
naive clients with the correct final book:            651 of 1,000
clients checking sequence numbers (snapshot on a gap): 989 of 1,000 (a lost last packet leaves no gap to see)
... plus a heartbeat carrying the latest seq:          1,000 of 1,000, using 495,881 snapshots in total (about 495 per client)
sizes: one update 32 bytes; one snapshot of this book 32 levels x 16 bytes = 512 bytes
recovery cost per client: snapshots about 253,440 bytes vs re-sending just the lost packets about 16,000 bytes
sending: multicast = 50,000 packets from the exchange; unicast to 1,000 clients = 50,000,000 packets
```

- **Naive clients** (apply whatever arrives) had the right final book in only **651 of 1,000** cases, and silently: nothing tells them they're wrong (most lost updates happened to be overwritten later by newer updates to the same level).
- **Checking sequence numbers** and fetching a snapshot on a gap fixed that for **989**; the other 11 lost the **last** packets, so no later packet revealed the gap. **Heartbeats carrying the latest sequence number** fixed the rest: **1,000 of 1,000**.
- **Recovery cost:** about 495 snapshots per client (253,440 bytes) vs about 16,000 bytes if only the lost packets were re-sent: real feeds offer a **retransmission service** for small gaps and **snapshots** for big ones (or for late joiners), as I know it.
- **Multicast** sends 50,000 packets once instead of 50,000,000; it's also fairer (everyone gets the packet at about the same time). Members colocated in the exchange's data centre get equal cable lengths, as I know it.
- **Levels:** L1 (best bid/ask) for most users, L2 (per-level totals, as here), L3 (every order) for professional members; public websites get conflated, delayed data.

## 12. Deep dive: sharding and the trading day
> **In one line:** shard by symbol (no trade ever spans symbols); the day has phases: auctions, continuous trading, halts.
>
> **Picture:** one desk per kind of sticker; the market opens with a bell and can be paused if prices go wild.

- **Sharding:** each engine owns a set of symbols; assignment by a static table (rebalanced off-hours), with the busiest symbols on their own shards. Cross-symbol orders (spreads) need special handling.
- **Opening/closing auctions:** orders collect without matching, then one price is computed that maximises traded volume, as I know it, and everything crosses at that price.
- **Halts and circuit breakers:** if the price moves more than a band in a short time, trading in that symbol pauses (then reopens with an auction).
- **End of day:** cancel day orders, write the final journal, hand trades to clearing.

## 13. Deep dive: latency
> **In one line:** keep the hot path in memory, on one thread, with no locks, no allocation and no disk waits except the journal's replicated append.
>
> **Picture:** the teacher never leaves the desk and keeps everything needed in reach.

- **Journal writes:** batch many events per write and replicate to standbys in the same data centre; the fsync or replication round trip is the main fixed cost.
- **Kernel bypass and busy polling** on the network, CPU pinning, huge pages, no GC (preallocation or off-heap), as I know exchanges and trading firms do.
- **Measure tails** (p99.9), not averages: one GC pause or page fault is a fairness problem, not just a slow request.

## 14. Failures
> **In one line:** every accepted event is in the replicated journal; everything else can be rebuilt from it.
>
> **Picture:** if the teacher faints, the assistant who followed the notebook takes over at the same line.

| Failure | What happens | Mitigation |
|---|---|---|
| Matching engine crashes | in-memory book lost | hot backup already has the state; or snapshot + journal replay |
| Sequencer crashes | no new events numbered | standby sequencer with the replicated journal; fencing so only one numbers |
| Journal disk lost | history gone on that node | journal replicated before events are released; remote copies |
| Gateway crashes | sessions drop | members reconnect elsewhere; session sequence numbers and `clOrdId` make resends safe |
| Market data packets lost | clients' books wrong | sequence numbers, heartbeats, retransmit and snapshot servers |
| Bad algorithm floods orders | engine overloaded, wild prices | per-member rate limits, risk limits, price bands, kill switches |
| Whole data centre fails | trading stops | warm site with the replicated journal; as I know it exchanges usually halt rather than risk divergence |

## 15. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the teacher's desk.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeMap` with `Comparator.reverseOrder()` | a red-black tree; bids sorted high to low | a sorted array of levels | O(log levels) |
| `firstEntry()` / `pollFirstEntry()` | the best level / remove it when empty | the head of a heap | O(log levels) |
| `ArrayDeque` per level | a circular array: FIFO for time priority | a linked list | O(1) at the ends; `remove(o)` O(n) |
| `HashMap<Long, Order>` | id → order for cancels | an array indexed by id | O(1) |
| `computeIfAbsent(price, k -> new ArrayDeque<>())` | creates the level the first time a price is used | get, null check, put | O(log levels) |
| `Comparator.comparingLong(...).thenComparingLong(...)` | sorts arrivals by time, ties by id (a deterministic order) | a hand-written compare | - |
| `new Random(seed)` | a repeatable pseudo-random stream (48-bit LCG, as I know it) | recorded test data | O(1) |
| `List.equals` / `TreeMap.equals` | element by element, in order | a loop | O(n) |

## 16. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the complaints box at the swap market.

1. Prices as `double`.
2. A multi-threaded engine with locks per order book (slower and nondeterministic).
3. Letting several components decide event order (no single sequencer).
4. Reading the wall clock inside the engine (replays differ).
5. Storing the book in a database and matching with SQL.
6. Trading at the incoming order's price instead of the resting one's.
7. Market orders resting in the book, or IOC remainders not cancelled.
8. Market data without sequence numbers or heartbeats.
9. Unicast fan-out to thousands of members.
10. No pre-trade risk, or risk checked outside the ordered path (double spending).
11. Forgetting cancels and modifies (and time-priority rules on modify).
12. No plan for failover that keeps exactly the same state.

## 17. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the teacher's checklist before the bell.

- Order types: limit, market, IOC (and FOK, stop, iceberg if asked)? Cancel and modify rules?
- Price-time priority, the trade price, partial fills, self-trade prevention?
- One sequencer, journal replicated before release, deterministic engine?
- Hot backup, snapshots, replay time?
- Risk: reservations, release on cancel/fill, rate limits, price bands?
- Market data: sequence numbers, heartbeats, retransmit, snapshots, multicast, L1/L2/L3?
- Sharding by symbol, hot symbols, auctions, halts?
- Idempotent client requests (`clOrdId`), session sequence numbers?
- Audit retention, clock sync for timestamps?

## 18. Interview questions with answers
> **In one line:** short answers for the exchange round.
>
> **Picture:** the whiteboard round.

1. **What data structure is the order book?** Two sorted maps of price levels (bids descending, asks ascending), a FIFO queue per level, and an id index for cancels.
2. **What is price-time priority?** Best price first; at equal price, earliest first.
3. **At what price does a trade happen?** The resting (maker) order's price.
4. **Why single-threaded?** No locks, predictable latency, determinism; parallelism comes from sharding by symbol.
5. **Why a sequencer?** One official order of events; without it, replicas and replays disagree (20 of 20 runs here).
6. **How do you recover from a crash?** Replay the journal (from a snapshot) or fail over to a hot backup fed the same journal.
7. **How do members get market data?** Numbered multicast updates; gap detection; retransmit or snapshot; heartbeats.
8. **How do you stop someone spending money twice?** Pre-trade risk with reservations in the ordered path.
9. **How do you scale?** Shard by symbol; multicast fan-out; gateways scale horizontally.
10. **How do you handle a market order with no liquidity?** Fill what exists, cancel the rest (often with a price collar).
11. **How would you test the engine?** A slow reference model on random sequences, replay determinism checks, latency tests at the tails.
12. **What about fairness for distant clients?** Colocation with equal cable lengths, the same multicast feed; some venues add speed bumps, as I know it.

## 19. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the swap market's incident notebook.

1. **The backup's book differs from the primary's after failover.** The backup received orders through a different path; feed both from the sequenced journal.
2. **A replay produced different trades.** The engine read the wall clock or iterated a hash map; make it deterministic.
3. **A member's screen shows a price level that no longer exists.** They lost a market-data packet without noticing; check sequence numbers and recover.
4. **A runaway algorithm sent 50,000 orders in a second.** Per-member rate limits and kill switches in risk.
5. **One symbol's engine falls behind at the open.** It shares a shard with other hot symbols; give it its own shard.
6. **A buyer was charged more than the ask.** The trade used the incoming price; use the resting price.
7. **p99.9 latency spikes every few minutes.** GC pauses in the engine; preallocate or switch collector.
8. **Two sequencers both numbered events after a network split.** Missing fencing; use a lease/epoch so only one is active.

## 20. Practice tasks
> **In one line:** the practice set is [day-30-practice-problems.md](day-30-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A: design questions (an iceberg order, a crypto exchange running 24/7, the opening auction, self-trade prevention, a stop order, a regional outage). Part C: Java problems on the book, cancels and risk, auctions, sequencing and market-data recovery, plus estimates.

## 21. Quick revision
> **In one line:** the stock exchange on one card.
>
> **Picture:** the sticky note on the teacher's desk.

- Gateways → risk → **sequencer + replicated journal** → **single-threaded engine per symbol shard** (+ hot backup) → exec reports + multicast market data.
- Book: sorted price levels, FIFO per level, id index; price-time priority; trades at the resting price; MKT/IOC leftovers cancelled.
- Determinism: no clocks, no randomness, no unordered iteration; replay = recovery.
- Market data: numbered, multicast, retransmit/snapshot, heartbeats.
- Integers for prices; risk reservations in the ordered path; shard by symbol.
