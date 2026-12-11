# Day 28: Design a Stock Exchange Order Matching Engine (an order book per symbol, limit and market orders, price-time priority, partial fills, GTC / IOC / FOK, cancel and modify with the right queue rules, top of book and depth, events for every change, one writer per book with a replayable journal, checked against a slow scan-everything model on 3,000 random sequences)

**Goal:** design the core of an exchange the way LLD rounds expect: buyers and sellers send orders; a buy at or above the best sell **trades at the resting order's price**; the **best price goes first**, and at the same price the **oldest order goes first**; an order can fill partly and **rest** with the remainder; **IOC** cancels what doesn't fill at once and **FOK** fills completely or not at all; **market** orders never rest; cancel and modify are O(1) and follow queue rules (a smaller quantity keeps its place, a bigger one goes to the back); the book is **never crossed**. Proved with 15 tests (including 3,000 random sequences compared with a slow model and a 4-thread test with a journal replay) and 8 mutants.

**Run:** `java OrderBookLld.java` on JDK 21 (well under a second). **Practice set:** [Day 28 practice problems](day-28-practice-problems.md). Related: [Day 9 BookMyShow](day-09-bookmyshow-seat-booking.md) (contention on shared inventory), [Day 25 online auction](day-25-online-auction-system.md) (bids and ordering), [Day 5 concurrency](day-05-concurrency-in-lld.md) (single writer), [Day 17 pub-sub](day-17-pub-sub-message-queue.md) (events).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output: 15/15 tests passed, all 8 mutants killed). The `BookScale` program in §8 was run too; its times change a little each run. Real exchanges have many more order types and rules (auctions, tick sizes, circuit breakers, self-trade prevention, hidden and iceberg orders); the rules here are the common core, and **choices like "MARKET never rests" and "a modify that increases quantity loses priority" are stated as this design's rules** (they match how many exchanges work, as I know it, but each venue publishes its own).

---

## 1. Words you need today
> **In one line:** the trading vocabulary this design uses.
>
> **Picture:** a school fete stall where children shout "I'll sell my comic for 10" and "I'll buy one for 9", and the teacher writes them on two lists.

| Word | Meaning |
|---|---|
| order book | for one symbol: the list of resting buy orders (**bids**) and sell orders (**asks**) |
| limit order | "buy up to 100 shares, paying at most 1,501" / "sell, receiving at least 1,500" |
| market order | "buy 100 at whatever price is available now" |
| resting / maker | an order already waiting in the book |
| incoming / taker | the new order that trades against resting ones |
| best bid / best ask | the highest buy price / the lowest sell price; together the **top of book** |
| spread | best ask − best bid; a **crossed** book (bid ≥ ask) must never be left standing |
| price-time priority | best price first; at the same price, earliest first (FIFO) |
| partial fill | an order trades only part of its quantity |
| GTC / IOC / FOK | good till cancelled (rest the rest) / immediate or cancel (cancel the rest) / fill or kill (all now or nothing) |
| depth | quantity per price level, best first |
| price level | all resting orders at one price, in time order |
| journal | the ordered log of inputs; replaying it rebuilds the same book |

## 2. Requirements
> **In one line:** agree on the matching rules before the classes.
>
> **Picture:** the rules pinned on the fete stall.

Functional:
- `submit(id, symbol, side, type, tif, price, qty)`: match against the opposite side, then rest, cancel or kill the remainder. Return a status (`FILLED`, `RESTING`, `PARTIAL_CANCELLED`, `CANCELLED`, `KILLED`, `REJECTED`) and the trades.
- A trade happens when a buy's limit ≥ the ask, or a sell's limit ≤ the bid; **the price is the resting order's price**.
- Priority: best price, then earliest arrival.
- `cancel(id)`: removes a resting order (false if unknown, filled or already cancelled).
- `modify(id, newQty)`: a reduction keeps the order's place; an increase sends it to the back of its level; a price change is a cancel plus a new order.
- Market orders never rest; FOK checks the available quantity first and touches nothing if it isn't enough.
- Reject: quantity ≤ 0, limit price ≤ 0, a duplicate order id.
- Market data: top of book and depth per side; an event for every accept, trade, rest, cancel, modify and reject.

Non-functional:
- Matching, cancel and modify in about O(log levels) or better; no scans of the whole book.
- Deterministic: the same inputs in the same order give the same trades (so a journal can be replayed after a crash).
- Thread-safe from many clients without locks inside the matching loop.

Out of scope (say so): accounts, balances and risk checks, clearing and settlement, auctions (opening/closing), tick sizes and price bands, stop orders, iceberg orders, self-trade prevention (in §11).

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the stall, its two lists, each line on a list, and the teacher who matches them.

| Class | Responsibility |
|---|---|
| `Engine` | routes orders to the book for their symbol; validates; owns order ids and listeners |
| `OrderBook` | one symbol: bids and asks as sorted maps of levels; matching, resting, cancel, modify, depth |
| `Level` | one price: orders in arrival order (`LinkedHashMap`) and their total quantity |
| `Order` | id, side, type, time in force, price, remaining quantity, sequence number |
| `Trade` (record) | maker id, taker id, price, quantity |
| `Result` (record) | status and trades of one submit |
| `Listener` | receives events (Observer) for market data, audit and the journal |

## 4. Class diagram
> **In one line:** one engine, a book per symbol, two sorted sides of levels, each level a queue of orders.
>
> **Picture:** two ladders of price steps, with a queue of children standing on each step.

```text
Engine 1 ──── * OrderBook (by symbol)              Engine ──► Listener * (on(event))
                 │ bids: TreeMap<price, Level> (highest first)    resting: Map<id, Order>  (for O(1) cancel)
                 │ asks: TreeMap<price, Level> (lowest first)     seq: long (arrival counter)
Level(price) ─── orders: LinkedHashMap<id, Order> (oldest first), total
Order(id, side BUY|SELL, type LIMIT|MARKET, tif GTC|IOC|FOK, price, qty, seq)
Trade(symbol, makerId, takerId, price, qty)     Result(status, trades)
```

## 5. APIs
> **In one line:** three commands and two reads.
>
> **Picture:** the stall's three slots and its display board.

```text
Result  submit(id, symbol, side, type, tif, price, qty)   -> status + trades
boolean cancel(symbol, id)                                -> true if it was resting
boolean modify(symbol, id, newQty)                        -> true if it was resting and newQty > 0
List<String> depth(side)  e.g. ["5@1497", "15@1495"]      String top()  e.g. "1497x5 / 1500x30"
```

## 6. The key design decisions
> **In one line:** seven choices carry the whole design.
>
> **Picture:** seven rules on the back of the stall's board.

1. **Two sorted maps of price levels.** `TreeMap` with a reverse comparator for bids and natural order for asks, so the best level is always `firstEntry()` in O(log levels). A level is created on the first order at a price and **removed when it becomes empty** (mutant `KeepsEmptyLevels`), otherwise the top of book shows a level with nothing in it.
2. **A `LinkedHashMap` per level.** Iteration order is insertion order, so the first entry is the oldest order (time priority, mutant `NewestFirst`), and `remove(id)` is O(1) for cancels. A separate `resting` map from id to order finds the level without scanning.
3. **The trade price is the maker's price** (mutant `TradeAtTakerPrice`): the resting order's price was public; the taker gets that price or better.
4. **Match only while prices cross** (mutant `IgnoresLimit`): a buy at 101 never takes an ask at 102; market orders cross everything.
5. **Time in force decides the remainder:** GTC rests, IOC and MARKET cancel (mutant `IocRests`), FOK checks first and does nothing unless fully fillable (mutant `FokActsLikeIoc`).
6. **Modify rules:** a reduction keeps the place; an increase gets a new sequence and moves to the back (mutant `IncreaseKeepsPlace`); level totals always follow (mutant `CancelKeepsTotal` forgets to subtract on cancel).
7. **One writer per book.** All changes to one symbol run on one thread in arrival order, so the matching loop needs no locks and a journal of inputs replays to the same result (§10).

## 7. The full program
> **In one line:** the whole design, a demo, 15 tests and 8 mutants in one file.
>
> **Picture:** the working fete stall.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

public class OrderBookLld {
    enum Side { BUY, SELL }
    enum Type { LIMIT, MARKET }
    enum Tif { GTC, IOC, FOK }                                           // good till cancelled, immediate or cancel, fill or kill
    static final class Order {
        final long id; final String symbol; final Side side; final Type type; final Tif tif; final long price; long qty; long seq;
        Order(long id, String symbol, Side side, Type type, Tif tif, long price, long qty) { this.id = id; this.symbol = symbol; this.side = side; this.type = type; this.tif = tif; this.price = price; this.qty = qty; }
    }
    record Trade(String symbol, long makerId, long takerId, long price, long qty) {
        public String toString() { return qty + "@" + price + " (maker " + makerId + ", taker " + takerId + ")"; }
    }
    record Result(String status, List<Trade> trades) {}
    static final class Level {                                           // one price: orders in time order, and their total
        final long price; final LinkedHashMap<Long, Order> orders = new LinkedHashMap<>(); long total;
        Level(long price) { this.price = price; }
    }
    interface Listener { void on(String event); }

    static class OrderBook {
        final String symbol;
        final TreeMap<Long, Level> bids = new TreeMap<>(Comparator.reverseOrder()), asks = new TreeMap<>();   // best price first
        final Map<Long, Order> resting = new HashMap<>();
        final List<Listener> listeners; long seq;
        OrderBook(String symbol, List<Listener> listeners) { this.symbol = symbol; this.listeners = listeners; }
        TreeMap<Long, Level> side(Side s) { return s == Side.BUY ? bids : asks; }
        void emit(String e) { for (Listener l : listeners) l.on(e); }
        boolean crosses(Order in, long levelPrice) { return in.type == Type.MARKET || (in.side == Side.BUY ? levelPrice <= in.price : levelPrice >= in.price); }
        long tradePrice(Order maker, Order taker) { return maker.price; }         // the resting order's price
        Order first(Level l) { return l.orders.values().iterator().next(); }       // time priority: the oldest
        boolean fok(Order in) { return in.tif == Tif.FOK; }
        boolean rests(Order in) { return in.type == Type.LIMIT && in.tif == Tif.GTC; }
        void dropIfEmpty(TreeMap<Long, Level> book, Level l) { if (l.orders.isEmpty()) book.remove(l.price); }
        long available(Order in) {                                                  // how much could fill right now
            long sum = 0;
            for (Level l : side(in.side == Side.BUY ? Side.SELL : Side.BUY).values()) { if (!crosses(in, l.price) || sum >= in.qty) break; sum += l.total; }
            return sum;
        }
        Result submit(Order in) {
            List<Trade> trades = new ArrayList<>();
            if (fok(in) && available(in) < in.qty) { emit("KILLED " + in.id); return new Result("KILLED", trades); }
            TreeMap<Long, Level> opp = side(in.side == Side.BUY ? Side.SELL : Side.BUY);
            long filled = 0;
            while (in.qty > 0 && !opp.isEmpty()) {
                Level best = opp.firstEntry().getValue();
                if (!crosses(in, best.price)) break;
                Order maker = first(best);
                long q = Math.min(in.qty, maker.qty), px = tradePrice(maker, in);
                maker.qty -= q; in.qty -= q; best.total -= q; filled += q;
                Trade t = new Trade(symbol, maker.id, in.id, px, q); trades.add(t); emit("TRADE " + t);
                if (maker.qty == 0) { best.orders.remove(maker.id); resting.remove(maker.id); dropIfEmpty(opp, best); }
            }
            if (in.qty == 0) return new Result("FILLED", trades);
            if (rests(in)) { add(in); emit("REST " + in.id + " " + in.qty + "@" + in.price); return new Result("RESTING", trades); }
            emit("CANCELLED " + in.id + " " + in.qty);
            return new Result(filled > 0 ? "PARTIAL_CANCELLED" : "CANCELLED", trades);
        }
        void add(Order o) {
            o.seq = ++seq;
            Level l = side(o.side).computeIfAbsent(o.price, Level::new);
            l.orders.put(o.id, o); l.total += o.qty; resting.put(o.id, o);
        }
        boolean cancel(long id) {
            Order o = resting.remove(id); if (o == null) return false;
            TreeMap<Long, Level> book = side(o.side); Level l = book.get(o.price);
            l.orders.remove(id); l.total -= o.qty; dropIfEmpty(book, l);
            emit("CANCELLED " + id + " " + o.qty); return true;
        }
        boolean modify(long id, long newQty) {                                     // reduce keeps the place in the queue; increase loses it
            Order o = resting.get(id); if (o == null || newQty <= 0) return false;
            Level l = side(o.side).get(o.price);
            l.total += newQty - o.qty;
            if (newQty > o.qty) loseTimePriority(l, o);
            o.qty = newQty; emit("MODIFIED " + id + " " + newQty); return true;
        }
        void loseTimePriority(Level l, Order o) { l.orders.remove(o.id); l.orders.put(o.id, o); o.seq = ++seq; }   // re-put of an existing key would keep its place: remove first
        List<String> depth(Side s) { List<String> out = new ArrayList<>(); for (Level l : side(s).values()) out.add(l.total + "@" + l.price); return out; }
        String top() { var b = bids.firstEntry(); var a = asks.firstEntry(); return (b == null ? "-" : b.getKey() + "x" + b.getValue().total) + " / " + (a == null ? "-" : a.getKey() + "x" + a.getValue().total); }
    }

    static class Engine {
        final Map<String, OrderBook> books = new HashMap<>(); final Set<Long> ids = new HashSet<>();
        final List<Listener> listeners = new ArrayList<>(); final Function<String, OrderBook> factory;
        Engine() { this.factory = s -> new OrderBook(s, listeners); }
        Engine(BiFunction<String, List<Listener>, OrderBook> f) { this.factory = s -> f.apply(s, listeners); }
        OrderBook book(String s) { return books.computeIfAbsent(s, factory); }
        Result submit(long id, String symbol, Side side, Type type, Tif tif, long price, long qty) {
            String why = qty <= 0 ? "quantity must be positive" : type == Type.LIMIT && price <= 0 ? "limit price must be positive" : ids.contains(id) ? "duplicate order id" : null;
            if (why != null) { for (Listener l : listeners) l.on("REJECTED " + id + " " + why); return new Result("REJECTED", List.of()); }
            ids.add(id);
            return book(symbol).submit(new Order(id, symbol, side, type, tif, type == Type.MARKET ? 0 : price, qty));
        }
        Result limit(long id, String sym, Side s, long px, long q) { return submit(id, sym, s, Type.LIMIT, Tif.GTC, px, q); }
        boolean cancel(String sym, long id) { return book(sym).cancel(id); }
        boolean modify(String sym, long id, long q) { return book(sym).modify(id, q); }
    }

    // ---------- mutants: each breaks one rule ----------
    static class TradeAtTakerPrice extends OrderBook { TradeAtTakerPrice(String s, List<Listener> l) { super(s, l); } long tradePrice(Order m, Order t) { return t.type == Type.MARKET ? m.price : t.price; } }
    static class NewestFirst extends OrderBook { NewestFirst(String s, List<Listener> l) { super(s, l); } Order first(Level l) { Order last = null; for (Order o : l.orders.values()) last = o; return last; } }
    static class IgnoresLimit extends OrderBook { IgnoresLimit(String s, List<Listener> l) { super(s, l); } boolean crosses(Order in, long p) { return true; } }
    static class FokActsLikeIoc extends OrderBook { FokActsLikeIoc(String s, List<Listener> l) { super(s, l); } boolean fok(Order in) { return false; } }
    static class IocRests extends OrderBook { IocRests(String s, List<Listener> l) { super(s, l); } boolean rests(Order in) { return in.type == Type.LIMIT; } }
    static class KeepsEmptyLevels extends OrderBook { KeepsEmptyLevels(String s, List<Listener> l) { super(s, l); }
        void dropIfEmpty(TreeMap<Long, Level> b, Level l) { }
        Order first(Level l) { return l.orders.isEmpty() ? null : super.first(l); }
        Result submit(Order in) { try { return super.submit(in); } catch (NullPointerException e) { return new Result("STUCK", List.of()); } } }
    static class IncreaseKeepsPlace extends OrderBook { IncreaseKeepsPlace(String s, List<Listener> l) { super(s, l); } void loseTimePriority(Level l, Order o) { } }
    static class CancelKeepsTotal extends OrderBook { CancelKeepsTotal(String s, List<Listener> l) { super(s, l); }
        boolean cancel(long id) { Order o = resting.remove(id); if (o == null) return false; Level l = side(o.side).get(o.price); l.orders.remove(id); dropIfEmpty(side(o.side), l); return true; } }

    // ---------- a slow, independent model: a flat list of resting orders, scanned for the best maker every time ----------
    static final class Model {
        final List<long[]> rest = new ArrayList<>();                       // {id, side 0 buy / 1 sell, price, qty, seq}
        final Set<Long> used = new HashSet<>(); long seq;
        String submit(long id, int side, boolean market, int tif, long price, long qty, List<String> trades) {
            if (qty <= 0 || (!market && price <= 0) || used.contains(id)) return "REJECTED";
            used.add(id);
            Predicate<long[]> ok = m -> m[1] != side && (market || (side == 0 ? m[2] <= price : m[2] >= price));
            if (tif == 2 && rest.stream().filter(ok).mapToLong(m -> m[3]).sum() < qty) return "KILLED";
            long left = qty, filled = 0;
            while (left > 0) {
                long[] best = null;
                for (long[] m : rest) if (ok.test(m) && (best == null || (m[2] != best[2] ? (side == 0 ? m[2] < best[2] : m[2] > best[2]) : m[4] < best[4]))) best = m;
                if (best == null) break;
                long q = Math.min(left, best[3]); trades.add(q + "@" + best[2] + " (maker " + best[0] + ", taker " + id + ")");
                best[3] -= q; left -= q; filled += q; if (best[3] == 0) rest.remove(best);
            }
            if (left == 0) return "FILLED";
            if (!market && tif == 0) { rest.add(new long[]{id, side, price, left, ++seq}); return "RESTING"; }
            return filled > 0 ? "PARTIAL_CANCELLED" : "CANCELLED";
        }
        boolean cancel(long id) { return rest.removeIf(m -> m[0] == id); }
        boolean modify(long id, long q) {
            for (long[] m : rest) if (m[0] == id) { if (q <= 0) return false; if (q > m[3]) m[4] = ++seq; m[3] = q; return true; }
            return false;
        }
        List<String> depth(int side) {
            Comparator<Long> order = side == 0 ? Comparator.reverseOrder() : Comparator.naturalOrder(); TreeMap<Long, Long> lv = new TreeMap<>(order);
            for (long[] m : rest) if (m[1] == side) lv.merge(m[2], m[3], Long::sum);
            List<String> out = new ArrayList<>(); lv.forEach((p, q) -> out.add(q + "@" + p)); return out;
        }
    }
    static boolean randomRun(BiFunction<String, List<Listener>, OrderBook> f, long seed) {
        Random r = new Random(seed); Engine e = new Engine(f); Model m = new Model(); List<Long> ids = new ArrayList<>(); long next = 1;
        for (int step = 0; step < 40; step++) {
            int what = r.nextInt(10);
            if (what < 7) {
                long id = r.nextInt(25) == 0 && !ids.isEmpty() ? ids.get(r.nextInt(ids.size())) : next++;
                int side = r.nextInt(2), tif = r.nextInt(5) < 3 ? 0 : r.nextInt(2) + 1; boolean market = r.nextInt(8) == 0;
                long px = 98 + r.nextInt(5), q = r.nextInt(20) == 0 ? 0 : 1 + r.nextInt(6);
                ids.add(id); List<String> mt = new ArrayList<>();
                String want = m.submit(id, side, market, tif, px, q, mt);
                Result got = e.submit(id, "X", side == 0 ? Side.BUY : Side.SELL, market ? Type.MARKET : Type.LIMIT, Tif.values()[tif], px, q);
                if (!got.status().equals(want) || !got.trades().toString().equals(mt.toString())) return false;
            } else if (what < 9) { if (ids.isEmpty()) continue; long id = ids.get(r.nextInt(ids.size())); if (e.cancel("X", id) != m.cancel(id)) return false; }
            else { if (ids.isEmpty()) continue; long id = ids.get(r.nextInt(ids.size())); long q = r.nextInt(7); if (e.modify("X", id, q) != m.modify(id, q)) return false; }
            if (!e.book("X").depth(Side.BUY).equals(m.depth(0)) || !e.book("X").depth(Side.SELL).equals(m.depth(1))) return false;
        }
        return true;
    }

    // ---------- tests ----------
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static String t(Result r) { return r.status() + " " + r.trades(); }
    static boolean suite(BiFunction<String, List<Listener>, OrderBook> f, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 101, 5); Result r = e.limit(2, "X", Side.BUY, 103, 5);        // 1
          check("a buy at 103 trades at the resting 101", t(r).equals("FILLED [5@101 (maker 1, taker 2)]")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 101, 2); e.limit(2, "X", Side.SELL, 100, 2); Result r = e.limit(3, "X", Side.BUY, 101, 3);   // 2
          check("best price first", t(r).equals("FILLED [2@100 (maker 2, taker 3), 1@101 (maker 1, taker 3)]")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 100, 2); e.limit(2, "X", Side.SELL, 100, 2); Result r = e.limit(3, "X", Side.BUY, 100, 3);   // 3
          check("same price: oldest first", t(r).equals("FILLED [2@100 (maker 1, taker 3), 1@100 (maker 2, taker 3)]")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 100, 2); Result r = e.limit(2, "X", Side.BUY, 101, 5);        // 4
          check("partial fill, the rest rests at the limit", r.status().equals("RESTING") && e.book("X").top().equals("101x3 / -")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 100, 2); e.limit(2, "X", Side.SELL, 105, 2);                  // 5
          Result r = e.submit(3, "X", Side.BUY, Type.MARKET, Tif.GTC, 0, 6); Result r2 = e.submit(4, "X", Side.SELL, Type.MARKET, Tif.GTC, 0, 1);
          check("market walks the book and never rests", t(r).equals("PARTIAL_CANCELLED [2@100 (maker 1, taker 3), 2@105 (maker 2, taker 3)]") && r2.status().equals("CANCELLED") && e.book("X").top().equals("- / -")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.BUY, 99, 3); Result r = e.submit(2, "X", Side.SELL, Type.LIMIT, Tif.IOC, 99, 5);   // 6
          check("IOC fills what it can and cancels the rest", t(r).equals("PARTIAL_CANCELLED [3@99 (maker 1, taker 2)]") && e.book("X").top().equals("- / -")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 100, 3); e.limit(2, "X", Side.SELL, 102, 3);                  // 7
          Result k = e.submit(3, "X", Side.BUY, Type.LIMIT, Tif.FOK, 101, 4); Result ok = e.submit(4, "X", Side.BUY, Type.LIMIT, Tif.FOK, 102, 6);
          check("FOK: all or nothing", k.status().equals("KILLED") && k.trades().isEmpty() && ok.status().equals("FILLED") && ok.trades().size() == 2 && e.book("X").top().equals("- / -")); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.BUY, 99, 3); e.limit(2, "X", Side.BUY, 99, 4);                      // 8
          boolean c1 = e.cancel("X", 1), c2 = e.cancel("X", 1); e.limit(3, "X", Side.SELL, 99, 4); boolean c3 = e.cancel("X", 2);
          check("cancel removes, twice is false, filled is false", c1 && !c2 && !c3 && e.book("X").depth(Side.BUY).isEmpty()); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.SELL, 100, 5); e.limit(2, "X", Side.SELL, 100, 5); e.modify("X", 1, 3);   // 9
          Result r = e.limit(3, "X", Side.BUY, 100, 2); e.modify("X", 1, 9); Result r2 = e.limit(4, "X", Side.BUY, 100, 1);
          check("reduce keeps the place, increase loses it", t(r).equals("FILLED [2@100 (maker 1, taker 3)]") && t(r2).equals("FILLED [1@100 (maker 2, taker 4)]") && e.book("X").depth(Side.SELL).equals(List.of("13@100"))); }
        { Engine e = new Engine(f); e.limit(1, "X", Side.BUY, 99, 3); e.limit(2, "X", Side.BUY, 98, 4); e.limit(3, "X", Side.BUY, 99, 1); e.limit(4, "X", Side.SELL, 101, 2);   // 10
          e.cancel("X", 2); e.limit(5, "X", Side.SELL, 99, 4);
          check("depth aggregates and drops empty levels", e.book("X").depth(Side.BUY).isEmpty() && e.book("X").depth(Side.SELL).equals(List.of("2@101")) && e.book("X").top().equals("- / 101x2")); }
        { Engine e = new Engine(f); List<String> ev = new ArrayList<>(); e.listeners.add(ev::add);                        // 11
          Result a = e.limit(1, "X", Side.BUY, 100, 0), b = e.limit(2, "X", Side.BUY, 0, 1); e.limit(3, "X", Side.BUY, 100, 1); Result c = e.limit(3, "X", Side.SELL, 100, 1);
          check("rejects bad quantity, price and duplicate ids", a.status().equals("REJECTED") && b.status().equals("REJECTED") && c.status().equals("REJECTED") && e.book("X").top().equals("100x1 / -") && ev.get(0).startsWith("REJECTED 1")); }
        { Engine e = new Engine(f); e.limit(1, "AAA", Side.SELL, 100, 1); Result r = e.limit(2, "BBB", Side.BUY, 200, 1);   // 12
          check("symbols are separate books", r.status().equals("RESTING") && e.book("AAA").top().equals("- / 100x1")); }
        { Engine e = new Engine(f); List<String> ev = new ArrayList<>(); e.listeners.add(ev::add);                        // 13
          e.limit(1, "X", Side.SELL, 100, 2); e.limit(2, "X", Side.BUY, 100, 3); e.cancel("X", 2);
          check("events in order", ev.equals(List.of("REST 1 2@100", "TRADE 2@100 (maker 1, taker 2)", "REST 2 1@100", "CANCELLED 2 1"))); }
        boolean all = true;                                                                                                  // 14
        for (long seed = 0; seed < 3_000 && all; seed++) all = randomRun(f, seed);
        check("3,000 random sequences match the model (statuses, trades, depth)", all);
        { // 15: four threads send orders; one single-thread executor per symbol applies them in arrival order; the journal replays to the same result
          Engine e = new Engine(f); ExecutorService book = Executors.newSingleThreadExecutor(); List<Object[]> journal = Collections.synchronizedList(new ArrayList<>());
          List<String> live = Collections.synchronizedList(new ArrayList<>()); ExecutorService clients = Executors.newFixedThreadPool(4); List<Future<?>> fs = new ArrayList<>();
          for (int c = 0; c < 4; c++) { int cc = c; fs.add(clients.submit(() -> { Random r = new Random(cc); for (int i = 0; i < 500; i++) {
              long id = cc * 10_000L + i; Side s = r.nextBoolean() ? Side.BUY : Side.SELL; long px = 95 + r.nextInt(11), q = 1 + r.nextInt(9);
              try { book.submit(() -> { journal.add(new Object[]{id, s, px, q}); live.add(t(e.limit(id, "X", s, px, q))); }).get(); } catch (Exception ex) { throw new RuntimeException(ex); } } })); }
          boolean ok = true; for (Future<?> x : fs) try { x.get(); } catch (Exception ex) { ok = false; }
          clients.shutdown(); book.shutdown();
          Engine replay = new Engine(f); List<String> again = new ArrayList<>();
          for (Object[] j : journal) again.add(t(replay.limit((Long) j[0], "X", (Side) j[1], (Long) j[2], (Long) j[3])));
          var bb = e.book("X").bids.firstEntry(); var aa = e.book("X").asks.firstEntry();
          check("concurrent clients, one writer per book: book never crossed, replay gives the same trades",
              ok && live.equals(again) && live.size() == 2000 && (bb == null || aa == null || bb.getKey() < aa.getKey()) && e.book("X").depth(Side.BUY).equals(replay.book("X").depth(Side.BUY))); }
        quiet = false;
        return failed - f0 == 0 && passed - p0 == 15;
    }

    public static void main(String[] args) {
        Engine e = new Engine(); List<String> events = new ArrayList<>(); e.listeners.add(events::add);
        System.out.println("demo: one symbol, prices in rupees");
        e.limit(1, "INFY", Side.SELL, 1502, 30); e.limit(2, "INFY", Side.SELL, 1500, 10); e.limit(3, "INFY", Side.SELL, 1500, 20);
        e.limit(4, "INFY", Side.BUY, 1495, 15); e.limit(5, "INFY", Side.BUY, 1497, 5);
        OrderBook b = e.book("INFY");
        System.out.println("  book: bids " + b.depth(Side.BUY) + "  asks " + b.depth(Side.SELL) + "  top " + b.top());
        System.out.println("  buy 25 @1501 GTC  -> " + t(e.limit(6, "INFY", Side.BUY, 1501, 25)));
        System.out.println("  book: bids " + b.depth(Side.BUY) + "  asks " + b.depth(Side.SELL));
        System.out.println("  buy 40 @1502 FOK  -> " + t(e.submit(7, "INFY", Side.BUY, Type.LIMIT, Tif.FOK, 1502, 40)));
        System.out.println("  sell 30 MARKET    -> " + t(e.submit(8, "INFY", Side.SELL, Type.MARKET, Tif.GTC, 0, 30)));
        System.out.println("  modify 1 to 50    -> " + e.modify("INFY", 1, 50) + ", cancel 1 -> " + e.cancel("INFY", 1) + ", cancel 1 again -> " + e.cancel("INFY", 1));
        System.out.println("  sell 0 @1500      -> " + e.limit(9, "INFY", Side.SELL, 1500, 0).status());
        System.out.println("  book: bids " + b.depth(Side.BUY) + "  asks " + b.depth(Side.SELL) + "  top " + b.top());
        System.out.println("  events: " + events.size() + ", last 3: " + events.subList(events.size() - 3, events.size()));
        System.out.println("tests on the real design:");
        boolean ok = suite(OrderBook::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, BiFunction<String, List<Listener>, OrderBook>> muts = new LinkedHashMap<>();
        muts.put("TradeAtTakerPrice", TradeAtTakerPrice::new); muts.put("NewestFirst", NewestFirst::new); muts.put("IgnoresLimit", IgnoresLimit::new); muts.put("FokActsLikeIoc", FokActsLikeIoc::new);
        muts.put("IocRests", IocRests::new); muts.put("KeepsEmptyLevels", KeepsEmptyLevels::new); muts.put("IncreaseKeepsPlace", IncreaseKeepsPlace::new); muts.put("CancelKeepsTotal", CancelKeepsTotal::new);
        int killed = 0;
        for (var m : muts.entrySet()) { int p = passed, fl = failed; boolean survived; try { survived = suite(m.getValue(), false); } catch (RuntimeException e2) { survived = false; } int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++; System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)")); }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo: one symbol, prices in rupees
  book: bids [5@1497, 15@1495]  asks [30@1500, 30@1502]  top 1497x5 / 1500x30
  buy 25 @1501 GTC  -> FILLED [10@1500 (maker 2, taker 6), 15@1500 (maker 3, taker 6)]
  book: bids [5@1497, 15@1495]  asks [5@1500, 30@1502]
  buy 40 @1502 FOK  -> KILLED []
  sell 30 MARKET    -> PARTIAL_CANCELLED [5@1497 (maker 5, taker 8), 15@1495 (maker 4, taker 8)]
  modify 1 to 50    -> true, cancel 1 -> true, cancel 1 again -> false
  sell 0 @1500      -> REJECTED
  book: bids []  asks [5@1500]  top - / 1500x5
  events: 14, last 3: [MODIFIED 1 50, CANCELLED 1 50, REJECTED 9 quantity must be positive]
tests on the real design:
  15 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  TradeAtTakerPrice: killed (3 failing tests)
  NewestFirst: killed (3 failing tests)
  IgnoresLimit: killed (3 failing tests)
  FokActsLikeIoc: killed (2 failing tests)
  IocRests: killed (2 failing tests)
  KeepsEmptyLevels: killed (9 failing tests)
  IncreaseKeepsPlace: killed (2 failing tests)
  CancelKeepsTotal: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the stall's machines.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `new TreeMap<>(Comparator.reverseOrder())` | a red-black tree ordered by the comparator; `firstEntry()` walks to the leftmost node | a sorted array with binary search (slow inserts) | O(log n) get/put/remove/first |
| `TreeMap.computeIfAbsent(price, Level::new)` | finds the node or inserts a new level in one call | `get`, then `put` if null | O(log n) |
| `LinkedHashMap` | a hash table plus a doubly linked list through the entries in insertion order | a `HashMap` plus your own linked list of orders | O(1) put/remove/first |
| `map.put(existingKey, v)` on a `LinkedHashMap` | replaces the value and **keeps the old position** (insertion order) | - | O(1): that's why `loseTimePriority` removes first |
| `values().iterator().next()` | the head of the linked list: the oldest entry | `head` pointer | O(1) |
| `Executors.newSingleThreadExecutor()` | one worker thread and an unbounded queue: tasks run one at a time in submit order | a queue plus a loop on one thread (the single-writer pattern) | O(1) per submit |
| `Collections.synchronizedList` | wraps every method in `synchronized` | a list guarded by one lock | lock per call |
| `List.equals` | same size and equal elements in the same order | a loop | O(n) |

Why the tree-of-levels design matters, measured (`BookScale`): the same 60,000 operations (20% cancels) on this book and on a naive book that keeps one sorted `ArrayList` per side and scans to find orders:

```java
import java.util.*;

// The same 60,000 random operations on the real book (TreeMap of levels + LinkedHashMap per level + id map)
// and on a naive book (one ArrayList per side kept sorted, cancels found by scanning).
public class BookScale {
    static final class Naive {
        final List<long[]> bids = new ArrayList<>(), asks = new ArrayList<>();   // {id, price, qty}, best first, then oldest first
        long trades;
        void limit(long id, boolean buy, long px, long q) {
            List<long[]> opp = buy ? asks : bids;
            while (q > 0 && !opp.isEmpty() && (buy ? opp.get(0)[1] <= px : opp.get(0)[1] >= px)) {
                long[] m = opp.get(0); long x = Math.min(q, m[2]); m[2] -= x; q -= x; trades++;
                if (m[2] == 0) opp.remove(0);                                    // shifts the whole list
            }
            if (q == 0) return;
            List<long[]> mine = buy ? bids : asks; int i = 0;
            while (i < mine.size() && (buy ? mine.get(i)[1] >= px : mine.get(i)[1] <= px)) i++;   // after every better or equal price
            mine.add(i, new long[]{id, px, q});
        }
        boolean cancel(long id) {
            for (List<long[]> s : List.of(bids, asks)) for (int i = 0; i < s.size(); i++) if (s.get(i)[0] == id) { s.remove(i); return true; }
            return false;
        }
        long resting() { long t = 0; for (long[] o : bids) t += o[2]; for (long[] o : asks) t += o[2]; return t; }
    }
    public static void main(String[] args) {
        int n = 60_000; Random r = new Random(28); long[][] ops = new long[n][];
        long mid = 10_000;
        for (int i = 0; i < n; i++) {
            if (i > 0 && r.nextInt(5) == 0) { ops[i] = new long[]{0, 1 + r.nextInt(i)}; continue; }       // cancel a random earlier id
            boolean buy = r.nextBoolean(); long off = r.nextInt(10) == 0 ? -r.nextInt(20) : r.nextInt(500);   // 10% cross the spread
            ops[i] = new long[]{1, i + 1, buy ? 1 : 0, buy ? mid - off : mid + off, 1 + r.nextInt(100)};
        }
        for (int round = 1; round <= 2; round++) {                                // round 1 warms up the JIT
            OrderBookLld.Engine e = new OrderBookLld.Engine(); long tradesReal = 0;
            long t0 = System.nanoTime();
            for (long[] o : ops) {
                if (o[0] == 0) e.cancel("X", o[1]);
                else tradesReal += e.limit(o[1], "X", o[2] == 1 ? OrderBookLld.Side.BUY : OrderBookLld.Side.SELL, o[3], o[4]).trades().size();
            }
            long real = System.nanoTime() - t0;
            Naive nv = new Naive(); t0 = System.nanoTime();
            for (long[] o : ops) { if (o[0] == 0) nv.cancel(o[1]); else nv.limit(o[1], o[2] == 1, o[3], o[4]); }
            long naive = System.nanoTime() - t0;
            var b = e.book("X"); long restReal = 0; for (var l : b.bids.values()) restReal += l.total; for (var l : b.asks.values()) restReal += l.total;
            if (round == 2) {
                System.out.printf("%,d operations (20%% cancels), resting at the end: %,d orders on %,d price levels%n", n, b.resting.size(), b.bids.size() + b.asks.size());
                System.out.printf("real book : %,6d ms, %,d trades, %,d shares resting%n", real / 1_000_000, tradesReal, restReal);
                System.out.printf("naive book: %,6d ms, %,d trades, %,d shares resting  (same results: %s)%n", naive / 1_000_000, nv.trades, nv.resting(), tradesReal == nv.trades && restReal == nv.resting());
            }
        }
    }
}
```

Real output (JDK 21):

```text
60,000 operations (20% cancels), resting at the end: 34,994 orders on 972 price levels
real book :     37 ms, 6,129 trades, 1,775,585 shares resting
naive book:    354 ms, 6,129 trades, 1,775,585 shares resting  (same results: true)
```

- Both books gave **the same 6,129 trades and the same 1,775,585 shares resting**: the naive one is a correct but slow second opinion.
- The naive book was about **9-10x slower** here, because each insert scans to its position and shifts the array, and each cancel scans for the id; both get slower as the book grows (35,000 resting orders at the end). The real book's cost depends on the number of **price levels** (972), not orders.
- Real matching engines go further, as I know it: prices as integer ticks in arrays indexed by price (O(1) level lookup), object pools to avoid garbage collection pauses, and one thread pinned to a CPU core per group of symbols.

## 9. Dry run of the demo
> **In one line:** follow the book through the demo, line by line.
>
> **Picture:** the teacher's two lists, crossed out and rewritten.

1. Sells: id 1 for 30 @1502, id 2 for 10 @1500, id 3 for 20 @1500; buys: id 4 for 15 @1495, id 5 for 5 @1497. Asks are lowest first: `30@1500` (ids 2 then 3), `30@1502`. Bids are highest first: `5@1497`, `15@1495`. Top: `1497x5 / 1500x30`; spread 3.
2. **Buy 25 @1501 GTC:** the best ask 1500 ≤ 1501, so it trades. Within 1500, id 2 is older: 10 @1500 from id 2, then 15 @1500 from id 3 (which keeps 5). Next ask 1502 > 1501: stop. Nothing left, so `FILLED`. Both trades at **1500**, the makers' price, not 1501.
3. **Buy 40 @1502 FOK:** available at ≤ 1502 is 5 + 30 = 35 < 40, so `KILLED` and **nothing changes**.
4. **Sell 30 MARKET:** takes 5 @1497 (id 5), then 15 @1495 (id 4); the bids are empty, 10 remain and are cancelled, because market orders never rest: `PARTIAL_CANCELLED`.
5. **Modify id 1 to 50:** an increase, so it moves to the back of 1502 (alone there anyway); cancel id 1 → true; again → false.
6. **Sell 0:** `REJECTED quantity must be positive`. The book ends with only `5@1500` (id 3's remainder).

## 10. Concurrency
> **In one line:** one thread owns each book; clients hand it work through a queue; the order of that queue is the truth.
>
> **Picture:** one teacher writes on the lists; children queue up to tell her their orders.

- Matching touches both sides and several orders per call; locking each order or level would be slow and deadlock-prone. Instead, **one writer thread per book** (or per group of symbols) takes commands from a queue and applies them one at a time. Test 15 does this with `Executors.newSingleThreadExecutor()` and 4 client threads sending 2,000 orders.
- The input queue's order is the official order. Write each command to a **journal** before applying it; after a crash, replay the journal into an empty engine to get the same book and trades. Test 15 replays the journal and checks every result matches, and that the book was never crossed.
- Different symbols are independent, so books scale out across threads and machines by symbol.
- Market data (depth, trades) is published from the writer as events; readers use their own copies and never read the live book.
- The LMAX Disruptor (a ring buffer with one writer, as I know it) is the well-known low-latency version of this pattern.

## 11. Extensibility: likely follow-ups
> **In one line:** where each new feature plugs in.
>
> **Picture:** spare hooks on the stall.

| Follow-up | Change |
|---|---|
| Self-trade prevention | orders carry an account id; in the matching loop, if maker and taker share it, cancel the resting (or incoming) order instead of trading, as the venue's rule says |
| Stop orders | a separate book of stops keyed by trigger price; after each trade, move triggered stops into `submit` as market or limit orders |
| Iceberg orders | a visible slice in the level; when it fills, the next slice joins the **back** of the level |
| Tick sizes and price bands | validation in `Engine.submit` (price % tick == 0, within ± x% of the last price) |
| Opening auction | collect orders without matching, then find the price that trades the most quantity, fill at one price |
| Many symbols | `Engine` shards books across writer threads by symbol hash |
| Risk checks | a pre-trade step (buying power, position limits) before the order reaches the book |
| Persistence | the journal plus periodic snapshots of the book; replay from the last snapshot |
| Price change on modify | cancel + new order (new id or the same id with a new sequence): loses priority |

## 12. Common mistakes
> **In one line:** the bugs that show up in interviews and in real engines.
>
> **Picture:** the fete stall's complaints book.

1. **Trading at the taker's price** instead of the resting order's.
2. **Newest first within a price level**, or sorting the whole book on every insert.
3. **Matching across prices that don't cross** (a buy at 101 taking an ask at 102).
4. **FOK that partially fills**, or IOC/market orders that rest.
5. **Leaving empty levels** in the map, so the top of book is wrong.
6. **Re-putting into a `LinkedHashMap`** and expecting the order to move to the back (it doesn't).
7. **Not updating level totals** on fills, cancels and modifies.
8. **Cancelling by scanning** the book instead of an id map.
9. **Locks around orders** from many threads, with races and deadlocks, instead of one writer per book.
10. **Using `double` for prices**: rounding errors; use integer ticks or paise.

## 13. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the stall.

- Equal prices: oldest first? Better prices: always first?
- Trade price: the maker's? Market orders with an empty book?
- IOC/FOK/MARKET remainders; FOK touching nothing when killed?
- Cancel of unknown, filled or already cancelled ids; modify to 0, to the same, up, down?
- Empty levels removed; totals right after every change; book never crossed?
- Duplicate ids, zero quantity, zero or negative price?
- Deterministic replay; one writer per book; events in the right order?

## 14. Interview questions with answers
> **In one line:** short answers for the matching-engine round.
>
> **Picture:** the whiteboard round.

1. **What data structures?** Per side a sorted map of price → level (best first), each level a FIFO with O(1) removal (linked hash map or an intrusive doubly linked list), plus an id → order map.
2. **What is price-time priority?** Best price first; at the same price the earliest order first.
3. **At what price does a trade happen?** The resting (maker) order's price.
4. **How do IOC and FOK differ?** IOC fills what it can and cancels the rest; FOK fills everything at once or nothing.
5. **Why does increasing quantity lose priority?** Otherwise an order could join early with 1 share and grow to jump the queue; reducing doesn't hurt others.
6. **How do you make cancel O(1)?** An id map to the order and its level, and a list with O(1) removal.
7. **How do you handle concurrency?** One writer thread per book with an input queue; no locks in matching; scale by symbol.
8. **How do you recover after a crash?** Journal every input before applying it, snapshot periodically, replay from the snapshot.
9. **Why integers for prices?** Exact comparisons and sums; floating point would make 0.1 + 0.2 ≠ 0.3.
10. **How would you test it?** Unit tests per rule, a slow model compared on random sequences, invariants (never crossed, quantities conserved), and mutation testing.
11. **What about market orders when the book is thin?** They can walk far through prices; venues add price protection (a limit) or reject market orders in some sessions, as I know it.
12. **What events does the engine publish?** Accepted, trade, rest, cancel, modify, reject: for market data feeds, client confirmations and the audit trail.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the exchange's incident notebook.

1. **Clients complain they got 1,501 when the screen showed 1,500.** Trades were priced at the taker's limit; use the maker's price.
2. **An order placed first at 1,500 filled after a later one.** The level iterated newest first, or a modify re-put kept the wrong order; check FIFO and modify rules.
3. **The top of book shows 0 shares at 1,499.** An empty level wasn't removed.
4. **A FOK order filled 30 of 40.** FOK didn't check availability first.
5. **After a restart, yesterday's trades differ from the replay.** Inputs were applied before being journalled, or from several threads; journal first and apply on one writer.
6. **Cancels get slower during the day.** Cancel scans the book; add the id map.
7. **Depth shows more shares than orders hold.** Level totals weren't updated on cancel or modify.
8. **Two threads matched the same resting order.** Shared books updated from many threads; move to one writer per book.

## 16. Quick revision
> **In one line:** the matching engine on one card.
>
> **Picture:** the sticky note on the teacher's desk.

- Per symbol: bids (highest first) and asks (lowest first) as `TreeMap<price, Level>`; each level a FIFO `LinkedHashMap`; an id map for O(1) cancel.
- Match while prices cross; trade at the maker's price; best price, then oldest.
- GTC rests the rest; IOC/MARKET cancel it; FOK checks first and does nothing if short.
- Modify down keeps the place, up goes to the back; remove empty levels; keep totals right.
- One writer per book, journal before apply, replay to recover; integer prices.
