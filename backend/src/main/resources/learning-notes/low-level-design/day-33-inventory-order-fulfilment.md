# Day 33: Design an Inventory and Order Fulfilment System (warehouses with on-hand and reserved stock per SKU, reservations that hold stock for 15 minutes, one-warehouse-first allocation with nearest-first splitting as the fallback, all-or-nothing orders, confirm and cancel with restock, lazy expiry, low-stock alerts once per dip, idempotency keys, checked against a slow model on 2,000 random sequences, a 400-order race for 100 units on 8 threads, an oversell demo, and 8 mutants)

**Goal:** design the stock side of an e-commerce or quick-commerce app the way LLD rounds ask for it ("design inventory management", "design Flipkart/Amazon order allocation", "how do you stop overselling?"): warehouses hold **on-hand** stock per SKU; placing an order **reserves** stock for 15 minutes while the customer pays; the order is served from **one warehouse if any has everything** (nearest, ties by lower id), else **split line by line, nearest first**; an order either reserves **all** its lines or none; **confirm** takes the stock off the shelf, **cancel** releases a hold or restocks a confirmed order; expired holds give their stock back; a **low-stock alert** fires once each time available stock dips below 5; a retried request with the same key doesn't reserve twice. Proved with 12 tests (including 2,000 random sequences against a slow model and a 400-order race on 8 threads) and 8 mutants.

**Run:** `java InventoryLld.java` on JDK 21 (a few seconds). **Practice set:** [Day 33 practice problems](day-33-practice-problems.md). Related: [Day 9 BookMyShow](day-09-bookmyshow-seat-booking.md) (holds with expiry), [Day 23 coupon engine](day-23-coupon-discount-engine.md) (pricing the cart), [Day 31 hotel](day-31-hotel-reservation-system.md) (reservations and idempotency) and [System Design Day 27](../system-design/day-27-ticket-booking.md) (reservations at scale).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `Oversell` program in §10 was run too; its counts **change every run**. Positions are whole km, times whole minutes, and "now" is passed in, so every run of the main program is the same. No database, payment or network is involved.

**One mistake caught while building it:** the first run failed the random test, and the bug was in my **slow model**, not the design: when a later line of a split order ran out, the model undid the earlier lines a second time (they had already been undone), so its reserved counts went negative. Fixed in the model; the design was unchanged. It's a good reminder that a model is code too.

---

## 1. Words you need today
> **In one line:** the vocabulary of inventory.
>
> **Picture:** a warehouse shelf with a sticky note on some boxes saying "kept for ana until 3:15".

| Word | Meaning |
|---|---|
| SKU | stock-keeping unit: one sellable product variant (phone 128 GB black) |
| on hand | units physically in the warehouse |
| reserved | units promised to unpaid orders (holds) |
| available | on hand − reserved: what a new order may take |
| hold / reservation | a time-limited promise of stock for one order |
| allocation | deciding which warehouse ships which line |
| split shipment | one order served from more than one warehouse |
| confirm | payment succeeded: the units leave the shelf (on hand and reserved both go down) |
| restock | a cancelled confirmed order puts units back on hand |
| oversell | promising more units than exist |
| low-stock alert | a signal to reorder when available drops below a threshold |

## 2. Requirements
> **In one line:** agree on the rules before the classes.
>
> **Picture:** the rule card pinned up in the warehouse office.

Functional:
- `addWarehouse(id, x, y)`, `addStock(wh, sku, qty, now)`.
- `reserve(key, x, y, "sku:qty,...", now)` → `R<id> <wh>:<sku>=<qty>,... until=<now + 15>` or `OUT_OF_STOCK <sku>`. Lines for the same SKU are added up; lines are handled in SKU order.
- Allocation: if one warehouse has enough of **every** line, use the nearest such one (Manhattan distance; ties: lower id). Otherwise, for each line, take from warehouses nearest first until it's filled. If any line can't be filled, **nothing** is reserved.
- A hold made at minute t is valid while now < t + 15; expired holds release their stock (checked lazily at the start of every call).
- `confirm(id, now)`: only a HELD reservation → CONFIRMED; on hand and reserved both drop. Else `BAD_STATE <state>`.
- `cancel(id, now)`: HELD → released; CONFIRMED → restocked; both become CANCELLED. Else `BAD_STATE`.
- Alerts: after every call, each warehouse–SKU with available < 5 raises `LOW <wh> <sku> <available>` once, and again only after it has gone back to 5 or more.
- `available(sku, now)` across warehouses; idempotency keys on `reserve`.

Non-functional: never oversell, even under concurrent orders; deterministic and testable (time passed in).

Out of scope (say so): payments, pricing and coupons ([Day 23](day-23-coupon-discount-engine.md)), shipping cost optimisation, purchase orders to suppliers, batches/expiry dates of goods, returns inspection, multi-node databases (§11).

## 3. Entities and responsibilities
> **In one line:** a service owning warehouses, holds and keys, with each rule as an overridable hook.
>
> **Picture:** the warehouse office: the shelf ledger, the hold book and the rule card.

| Class | Responsibility |
|---|---|
| `Service` | the operations; warehouses by id; holds by id; keys; alert flags; the rule hooks |
| `Warehouse` | id, position, `stock: sku → {onHand, reserved}` |
| `Hold` | id, allocations, expiry, state |
| `Alloc` (record) | one line of a hold: warehouse, SKU, quantity |
| `State` (enum) | HELD, CONFIRMED, CANCELLED, EXPIRED |
| rule hooks (`active`, `avail`, `preferSingle`, `order`, `allOrNothing`, `onExpire`, `restock`, `alertOnce`) | one rule each, so a variant (or a mutant) changes exactly one |

## 4. Class diagram
> **In one line:** one service, three maps, two small classes, a record and an enum.
>
> **Picture:** the office desk with the ledger and the hold book.

```text
Service
 │ whs: TreeMap<id, Warehouse>     holds: TreeMap<id, Hold>     byKey: Map<key, Hold>
 │ low: Set<"wh sku">  alerts: List<String>
 │ hooks: active · avail · preferSingle · order · allOrNothing · onExpire · restock · alertOnce
 ├── Warehouse(id, x, y, stock: TreeMap<sku, {onHand, reserved}>)
 ├── Hold(id, List<Alloc>, expires, state)
 ├── record Alloc(wh, sku, qty)
 └── enum State {HELD, CONFIRMED, CANCELLED, EXPIRED}
```

State machine:

```text
reserve ──► HELD ──confirm──► CONFIRMED
              │  \                 │
   (now ≥ expiry) cancel         cancel (restock)
              ▼     \              ▼
           EXPIRED   └──────► CANCELLED
```

## 5. APIs
> **In one line:** seven calls.
>
> **Picture:** the buttons on the warehouse terminal.

```text
void   addWarehouse(String id, long x, long y)          addStock(String wh, String sku, long qty, long now)
String reserve(String key, long x, long y, String lines, long now)
String confirm(int holdId, long now)                     cancel(int holdId, long now)
long   available(String sku, long now)                   String stock(String wh, String sku)   // "onHand/reserved"
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines on the office rule card.

1. **Expiry is exclusive.** A hold made at 0 is valid at 14 and gone at 15 (mutant `HoldInclusive` uses `<=`). Lazy expiry at the start of every call means no timer thread, and tests can jump time.
2. **Expiry gives the stock back** (mutant `ExpiryKeepsReservation` marks the hold expired but leaves the units reserved, so stock leaks away forever).
3. **Available = on hand − reserved** (mutant `IgnoreReserved` uses on hand: the classic oversell).
4. **One parcel when possible.** If one warehouse has everything, use it even if a nearer one has part (mutant `NoSinglePreference` always splits). Fewer parcels usually cost less than the extra distance (a business rule to confirm with the interviewer).
5. **Deterministic tie-breaks.** Equal distance → lower warehouse id (mutant `TieHigherId`).
6. **All-or-nothing.** If a later line fails, the earlier lines' reservations are undone (mutant `PartialOnFailure` leaves them reserved with no hold to release them).
7. **Cancel after confirm restocks** (mutant `CancelConfirmedNoRestock` loses the units).
8. **Alerts once per dip** (mutant `AlertEveryTime` repeats the alert on every call while stock is low, which is how alert fatigue starts). Idempotency keys stop a retry from reserving twice.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working warehouse office.

```java
import java.util.*; import java.util.concurrent.*;

// Inventory and order fulfilment: warehouses with stock per SKU (on hand and reserved), reservations that hold stock for
// 15 minutes, one-warehouse-first allocation (nearest, ties by lower id) with a split across warehouses as the fallback,
// all-or-nothing reservations, confirm and cancel (with restock), lazy expiry, low-stock alerts once per dip, idempotency keys.
// Positions are whole km (Manhattan distance), times whole minutes; "now" is passed in, so every run is the same.
public class InventoryLld {
    enum State { HELD, CONFIRMED, CANCELLED, EXPIRED }
    record Alloc(String wh, String sku, long qty) {}
    static final class Warehouse { final String id; final long x, y; final Map<String, long[]> stock = new TreeMap<>();   // sku -> {onHand, reserved}
        Warehouse(String id, long x, long y) { this.id = id; this.x = x; this.y = y; } }
    static final class Hold { final int id; final List<Alloc> alloc; final long expires; State state = State.HELD;
        Hold(int id, List<Alloc> alloc, long expires) { this.id = id; this.alloc = alloc; this.expires = expires; } }

    static class Service {
        static final long HOLD_MIN = 15, LOW = 5;
        final Map<String, Warehouse> whs = new TreeMap<>(); final Map<Integer, Hold> holds = new TreeMap<>(); final Map<String, Hold> byKey = new HashMap<>();
        final Set<String> low = new HashSet<>(); final List<String> alerts = new ArrayList<>(); int next = 1;

        // ----- hooks (each mutant overrides one) -----
        boolean active(Hold h, long now) { return now < h.expires; }                  // a hold made at 0 is valid up to minute 14
        long avail(long[] c) { return c[0] - c[1]; }                                   // on hand minus reserved
        boolean preferSingle() { return true; }                                        // one parcel if any warehouse has everything
        Comparator<Warehouse> order(long x, long y) { return Comparator.comparingLong((Warehouse w) -> Math.abs(w.x - x) + Math.abs(w.y - y)).thenComparing(w -> w.id); }
        boolean allOrNothing() { return true; }                                        // a failed line undoes the lines before it
        void onExpire(Hold h) { release(h); }                                          // expiry gives the stock back
        void restock(Hold h) { for (Alloc a : h.alloc) cell(a.wh(), a.sku())[0] += a.qty(); }   // cancelling a confirmed order
        boolean alertOnce() { return true; }                                           // one alert per dip below LOW

        long[] cell(String wh, String sku) { return whs.get(wh).stock.computeIfAbsent(sku, k -> new long[2]); }
        void release(Hold h) { for (Alloc a : h.alloc) cell(a.wh(), a.sku())[1] -= a.qty(); }
        void expire(long now) { for (Hold h : holds.values()) if (h.state == State.HELD && !active(h, now)) { h.state = State.EXPIRED; onExpire(h); } }
        void checkAlerts() {
            for (Warehouse w : whs.values()) for (var e : w.stock.entrySet()) {
                String k = w.id + " " + e.getKey(); long av = avail(e.getValue());
                if (av < LOW) { if (!alertOnce() || low.add(k)) alerts.add("LOW " + k + " " + av); } else low.remove(k);
            }
        }
        String describe(Hold h) { StringJoiner j = new StringJoiner(","); for (Alloc a : h.alloc) j.add(a.wh() + ":" + a.sku() + "=" + a.qty()); return "R" + h.id + " " + j + " until=" + h.expires; }

        synchronized void addWarehouse(String id, long x, long y) { whs.put(id, new Warehouse(id, x, y)); }
        synchronized void addStock(String wh, String sku, long q, long now) { expire(now); cell(wh, sku)[0] += q; checkAlerts(); }
        synchronized long available(String sku, long now) {
            expire(now); long t = 0;
            for (Warehouse w : whs.values()) { long[] c = w.stock.get(sku); if (c != null) t += avail(c); }
            checkAlerts(); return t;
        }
        synchronized String reserve(String key, long x, long y, String lines, long now) {
            expire(now);
            Hold old = byKey.get(key); if (old != null) { checkAlerts(); return describe(old) + " (same key)"; }
            TreeMap<String, Long> want = new TreeMap<>();
            for (String l : lines.split(",")) { String[] p = l.split(":"); want.merge(p[0], Long.parseLong(p[1]), Long::sum); }
            List<Warehouse> ws = new ArrayList<>(whs.values()); ws.sort(order(x, y));
            List<Alloc> alloc = new ArrayList<>(); Warehouse single = null;
            if (preferSingle()) for (Warehouse w : ws) {
                boolean all = true;
                for (var e : want.entrySet()) { long[] c = w.stock.get(e.getKey()); if (c == null || avail(c) < e.getValue()) all = false; }
                if (all) { single = w; break; }
            }
            if (single != null) for (var e : want.entrySet()) { alloc.add(new Alloc(single.id, e.getKey(), e.getValue())); cell(single.id, e.getKey())[1] += e.getValue(); }
            else for (var e : want.entrySet()) {                                       // split: nearest first, line by line
                long left = e.getValue();
                for (Warehouse w : ws) {
                    long[] c = w.stock.get(e.getKey()); if (c == null || left == 0) continue;
                    long take = Math.min(left, Math.max(0, avail(c)));
                    if (take > 0) { c[1] += take; left -= take; alloc.add(new Alloc(w.id, e.getKey(), take)); }
                }
                if (left > 0) {
                    if (allOrNothing()) for (Alloc a : alloc) cell(a.wh(), a.sku())[1] -= a.qty();
                    checkAlerts(); return "OUT_OF_STOCK " + e.getKey();
                }
            }
            Hold h = new Hold(next++, alloc, now + HOLD_MIN); holds.put(h.id, h); byKey.put(key, h); checkAlerts(); return describe(h);
        }
        synchronized String confirm(int id, long now) {
            expire(now); Hold h = holds.get(id); String r;
            if (h == null) r = "NO_SUCH";
            else if (h.state != State.HELD) r = "BAD_STATE " + h.state;
            else { for (Alloc a : h.alloc) { long[] c = cell(a.wh(), a.sku()); c[0] -= a.qty(); c[1] -= a.qty(); } h.state = State.CONFIRMED; r = "CONFIRMED R" + id; }
            checkAlerts(); return r;
        }
        synchronized String cancel(int id, long now) {
            expire(now); Hold h = holds.get(id); String r;
            if (h == null) r = "NO_SUCH";
            else if (h.state == State.HELD) { release(h); h.state = State.CANCELLED; r = "CANCELLED R" + id + " (released)"; }
            else if (h.state == State.CONFIRMED) { restock(h); h.state = State.CANCELLED; r = "CANCELLED R" + id + " (restocked)"; }
            else r = "BAD_STATE " + h.state;
            checkAlerts(); return r;
        }
        synchronized String stock(String wh, String sku) { long[] c = whs.get(wh).stock.getOrDefault(sku, new long[2]); return c[0] + "/" + c[1]; }   // onHand/reserved
    }

    // ---------- mutants ----------
    static class HoldInclusive extends Service { boolean active(Hold h, long now) { return now <= h.expires; } }
    static class ExpiryKeepsReservation extends Service { void onExpire(Hold h) { } }
    static class IgnoreReserved extends Service { long avail(long[] c) { return c[0]; } }
    static class NoSinglePreference extends Service { boolean preferSingle() { return false; } }
    static class TieHigherId extends Service { Comparator<Warehouse> order(long x, long y) { return Comparator.comparingLong((Warehouse w) -> Math.abs(w.x - x) + Math.abs(w.y - y)).thenComparing(w -> w.id, Comparator.reverseOrder()); } }
    static class PartialOnFailure extends Service { boolean allOrNothing() { return false; } }
    static class CancelConfirmedNoRestock extends Service { void restock(Hold h) { } }
    static class AlertEveryTime extends Service { boolean alertOnce() { return false; } }

    // ---------- the slow model: strings as keys, every rule written again ----------
    static final class Model {
        final List<Object[]> wh = new ArrayList<>();                                   // {id, x, y}
        final Map<String, long[]> st = new HashMap<>();                                // "wh sku" -> {onHand, reserved}
        final List<Object[]> hs = new ArrayList<>();                                   // {List<Object[]{wh, sku, qty}>, expires, state}
        final Map<String, Integer> keys = new HashMap<>(); final List<String> alerts = new ArrayList<>(); final Set<String> flagged = new TreeSet<>();
        long[] c(String w, String s) { return st.computeIfAbsent(w + " " + s, k -> new long[2]); }
        void tick(long now) {
            for (Object[] h : hs) if (h[2].equals("HELD") && now >= (Long) h[1]) { h[2] = "EXPIRED"; for (Object[] a : lines(h)) c((String) a[0], (String) a[1])[1] -= (Long) a[2]; }
        }
        @SuppressWarnings("unchecked") List<Object[]> lines(Object[] h) { return (List<Object[]>) h[0]; }
        void alertScan() {
            List<String> ks = new ArrayList<>(st.keySet());
            ks.sort(Comparator.comparing((String k) -> k.split(" ")[0]).thenComparing(k -> k.split(" ")[1]));
            for (String k : ks) { long[] v = st.get(k); long av = v[0] - v[1]; if (av < 5) { if (!flagged.contains(k)) { flagged.add(k); alerts.add("LOW " + k + " " + av); } } else flagged.remove(k); }
        }
        long dist(Object[] w, long x, long y) { return Math.abs((Long) w[1] - x) + Math.abs((Long) w[2] - y); }
        String desc(int i) { Object[] h = hs.get(i - 1); StringBuilder b = new StringBuilder("R" + i + " ");
            for (int k = 0; k < lines(h).size(); k++) { Object[] a = lines(h).get(k); b.append(k > 0 ? "," : "").append(a[0]).append(':').append(a[1]).append('=').append(a[2]); }
            return b + " until=" + h[1]; }
        long av(String w, String s) { long[] v = st.get(w + " " + s); return v == null ? -1 : v[0] - v[1]; }   // -1: never stocked
        String reserve(String key, long x, long y, String ls, long now) {
            tick(now);
            if (keys.containsKey(key)) { alertScan(); return desc(keys.get(key)) + " (same key)"; }
            Map<String, Long> want = new TreeMap<>(); for (String l : ls.split(",")) { String[] p = l.split(":"); want.put(p[0], want.getOrDefault(p[0], 0L) + Long.parseLong(p[1])); }
            List<Object[]> sorted = new ArrayList<>(wh);
            sorted.sort((a, b) -> dist(a, x, y) != dist(b, x, y) ? Long.compare(dist(a, x, y), dist(b, x, y)) : ((String) a[0]).compareTo((String) b[0]));
            List<Object[]> got = new ArrayList<>();
            Object[] one = null;
            for (Object[] w : sorted) { boolean ok = true; for (String s : want.keySet()) if (av((String) w[0], s) < want.get(s)) ok = false; if (ok) { one = w; break; } }
            if (one != null) for (String s : want.keySet()) got.add(new Object[]{one[0], s, want.get(s)});
            else for (String s : want.keySet()) {
                long need = want.get(s);
                for (Object[] w : sorted) { long a = av((String) w[0], s); if (a > 0 && need > 0) { long t = Math.min(a, need); need -= t; got.add(new Object[]{w[0], s, t}); c((String) w[0], s)[1] += t; } }
                if (need > 0) { for (Object[] g : got) if (g[1].equals(s)) c((String) g[0], s)[1] -= (Long) g[2]; alertScan(); return "OUT_OF_STOCK " + s; }   // earlier lines were already undone
                for (Object[] g : got) if (g[1].equals(s)) c((String) g[0], s)[1] -= (Long) g[2];   // undone here, applied once below
            }
            for (Object[] g : got) c((String) g[0], (String) g[1])[1] += (Long) g[2];
            hs.add(new Object[]{got, now + 15, "HELD"}); keys.put(key, hs.size()); alertScan(); return desc(hs.size());
        }
        String confirm(int i, long now) {
            tick(now); String r;
            if (i < 1 || i > hs.size()) r = "NO_SUCH";
            else { Object[] h = hs.get(i - 1);
                if (!h[2].equals("HELD")) r = "BAD_STATE " + h[2];
                else { for (Object[] a : lines(h)) { long[] v = c((String) a[0], (String) a[1]); v[0] -= (Long) a[2]; v[1] -= (Long) a[2]; } h[2] = "CONFIRMED"; r = "CONFIRMED R" + i; } }
            alertScan(); return r;
        }
        String cancel(int i, long now) {
            tick(now); String r;
            if (i < 1 || i > hs.size()) r = "NO_SUCH";
            else { Object[] h = hs.get(i - 1);
                if (h[2].equals("HELD")) { for (Object[] a : lines(h)) c((String) a[0], (String) a[1])[1] -= (Long) a[2]; h[2] = "CANCELLED"; r = "CANCELLED R" + i + " (released)"; }
                else if (h[2].equals("CONFIRMED")) { for (Object[] a : lines(h)) c((String) a[0], (String) a[1])[0] += (Long) a[2]; h[2] = "CANCELLED"; r = "CANCELLED R" + i + " (restocked)"; }
                else r = "BAD_STATE " + h[2]; }
            alertScan(); return r;
        }
    }

    interface Factory { Service make(); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Service s = f.make(); Model m = new Model(); long now = 0; String[] skus = {"apple", "milk", "rice"};
        for (int i = 1; i <= 3; i++) { long x = r.nextInt(6), y = r.nextInt(6); s.addWarehouse("W" + i, x, y); m.wh.add(new Object[]{"W" + i, x, y}); }
        for (int op = 0; op < 40; op++) {
            now += r.nextInt(5); int k = r.nextInt(10); String a, b;
            if (k < 3) { String w = "W" + (1 + r.nextInt(3)), sk = skus[r.nextInt(3)]; long q = 1 + r.nextInt(8);
                s.addStock(w, sk, q, now); m.tick(now); m.c(w, sk)[0] += q; m.alertScan(); a = b = "ok"; }
            else if (k < 7) { StringBuilder ls = new StringBuilder(); int n = 1 + r.nextInt(3);
                for (int j = 0; j < n; j++) ls.append(j > 0 ? "," : "").append(skus[r.nextInt(3)]).append(':').append(1 + r.nextInt(6));
                String key = "k" + r.nextInt(12); long x = r.nextInt(6), y = r.nextInt(6);
                a = s.reserve(key, x, y, ls.toString(), now); b = m.reserve(key, x, y, ls.toString(), now); }
            else if (k < 9) { int id = 1 + r.nextInt(Math.max(1, m.hs.size() + 1)); a = s.confirm(id, now); b = m.confirm(id, now); }
            else { int id = 1 + r.nextInt(Math.max(1, m.hs.size() + 1)); a = s.cancel(id, now); b = m.cancel(id, now); }
            if (!a.equals(b)) return false;
        }
        for (Object[] w : m.wh) for (String sk : skus) { long[] v = m.st.getOrDefault(w[0] + " " + sk, new long[2]); if (!s.stock((String) w[0], sk).equals(v[0] + "/" + v[1])) return false; }
        return s.alerts.equals(m.alerts);
    }

    static Service three(Factory f) {                                                 // W1 at (0,0), W2 at (3,0), W3 at (0,3)
        Service s = f.make(); s.addWarehouse("W1", 0, 0); s.addWarehouse("W2", 3, 0); s.addWarehouse("W3", 0, 3); return s;
    }
    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int p0 = passed, f0 = failed;
        { Service s = three(f); s.addStock("W1", "apple", 10, 0); s.addStock("W2", "apple", 10, 0); s.addStock("W2", "milk", 10, 0);
          check("one warehouse with everything beats a split from the nearest", s.reserve("a", 0, 0, "apple:2,milk:1", 0).equals("R1 W2:apple=2,W2:milk=1 until=15")); }
        { Service s = three(f); s.addStock("W2", "rice", 10, 0); s.addStock("W3", "rice", 10, 0);
          check("equal distance: the lower warehouse id wins", s.reserve("a", 0, 0, "rice:1", 0).startsWith("R1 W2:rice=1")); }
        { Service s = three(f); s.addStock("W1", "apple", 3, 0); s.addStock("W2", "apple", 10, 0); s.addStock("W3", "milk", 10, 0);
          check("no single warehouse: split line by line, nearest first", s.reserve("a", 0, 0, "apple:5,milk:2", 0).equals("R1 W1:apple=3,W2:apple=2,W3:milk=2 until=15")); }
        { Service s = three(f); s.addStock("W1", "apple", 10, 0); s.addStock("W2", "milk", 1, 0);
          String r = s.reserve("a", 0, 0, "apple:4,milk:2", 0);
          check("out of stock is all-or-nothing: nothing stays reserved", r.equals("OUT_OF_STOCK milk") && s.stock("W1", "apple").equals("10/0") && s.stock("W2", "milk").equals("1/0")); }
        { Service s = three(f); s.addStock("W1", "apple", 5, 0); s.reserve("a", 0, 0, "apple:4", 0);
          check("reserved stock isn't available to the next order", s.reserve("b", 0, 0, "apple:2", 1).equals("OUT_OF_STOCK apple") && s.available("apple", 1) == 1); }
        { Service s = three(f); s.addStock("W1", "apple", 5, 0); s.reserve("a", 0, 0, "apple:1", 0); s.reserve("b", 0, 0, "apple:1", 0);
          check("a hold made at 0 confirms at 14 and has expired at 15", s.confirm(1, 14).equals("CONFIRMED R1") && s.confirm(2, 15).equals("BAD_STATE EXPIRED")); }
        { Service s = three(f); s.addStock("W1", "apple", 5, 0); s.reserve("a", 0, 0, "apple:5", 0);
          check("expiry gives the stock back", s.available("apple", 14) == 0 && s.available("apple", 15) == 5 && s.stock("W1", "apple").equals("5/0")); }
        { Service s = three(f); s.addStock("W1", "apple", 5, 0); s.reserve("a", 0, 0, "apple:2", 0); s.confirm(1, 1);
          boolean conf = s.stock("W1", "apple").equals("3/0") && s.confirm(1, 2).equals("BAD_STATE CONFIRMED");
          check("confirm takes stock off the shelf; cancelling a confirmed order restocks; no double cancel",
              conf && s.cancel(1, 3).equals("CANCELLED R1 (restocked)") && s.stock("W1", "apple").equals("5/0") && s.cancel(1, 4).equals("BAD_STATE CANCELLED")); }
        { Service s = three(f); s.addStock("W1", "apple", 8, 0); s.reserve("a", 0, 0, "apple:4", 0); s.reserve("b", 0, 0, "apple:1", 1); s.available("apple", 2); s.cancel(1, 3); s.reserve("c", 0, 0, "apple:6", 4);
          check("a low-stock alert fires once per dip, again after recovering", s.alerts.equals(List.of("LOW W1 apple 4", "LOW W1 apple 1"))); }
        { Service s = three(f); s.addStock("W1", "apple", 5, 0); String x = s.reserve("a", 0, 0, "apple:3", 0), y = s.reserve("a", 0, 0, "apple:3", 1);
          check("a retry with the same key returns the same hold and doesn't reserve twice", y.equals(x + " (same key)") && s.available("apple", 1) == 2); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random sequences of 40 operations match the slow model", ok); }
        { Service s = f.make(); s.addWarehouse("W1", 0, 0); s.addStock("W1", "apple", 100, 0);
          ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<String>> fu = new ArrayList<>();
          for (int i = 0; i < 400; i++) { int n = i; fu.add(ex.submit(() -> s.reserve("o" + n, 0, 0, "apple:1", 0))); }
          int held = 0, oos = 0; for (Future<String> x : fu) try { String r = x.get(); if (r.startsWith("R")) held++; else if (r.equals("OUT_OF_STOCK apple")) oos++; } catch (Exception e) { }
          ex.shutdown(); check("400 orders for 100 apples on 8 threads: exactly 100 holds, 300 OUT_OF_STOCK, 100/100 reserved", held == 100 && oos == 300 && s.stock("W1", "apple").equals("100/100")); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Service s = new Service(); s.addWarehouse("CHN", 0, 0); s.addWarehouse("BLR", 4, 1); s.addWarehouse("HYD", 1, 5);
        s.addStock("CHN", "phone", 6, 0); s.addStock("CHN", "case", 2, 0); s.addStock("BLR", "phone", 20, 0); s.addStock("BLR", "case", 20, 0); s.addStock("HYD", "case", 9, 0);
        System.out.println("demo (km, minutes; CHN (0,0) phone 6 case 2, BLR (4,1) phone 20 case 20, HYD (1,5) case 9; alerts below 5 available):");
        System.out.println("  alerts after stocking                 -> " + s.alerts + "  (CHN has only 2 cases)");
        System.out.println("  ana at (0,0): phone 1, case 1         -> " + s.reserve("ana-1", 0, 0, "phone:1,case:1", 0) + "  (CHN has both and is nearest)");
        System.out.println("  ben at (0,0): phone 2, case 3         -> " + s.reserve("ben-1", 0, 0, "phone:2,case:3", 1) + "  (CHN has 1 case left: one parcel from BLR)");
        System.out.println("  chitra at (1,1): phone 30             -> " + s.reserve("chi-1", 1, 1, "phone:30", 2) + "  (5 + 18 = 23 left in total)");
        System.out.println("  available phones at minute 2          -> " + s.available("phone", 2));
        System.out.println("  dev at (1,1): phone 8                 -> " + s.reserve("dev-1", 1, 1, "phone:8", 3) + "  (CHN, 2 km away, has only 5: BLR, 3 km away, sends one parcel)");
        System.out.println("  esha at (0,4): phone 12, case 10      -> " + s.reserve("esha-1", 0, 4, "phone:12,case:10", 4) + "  (no single warehouse: split, nearest first)");
        System.out.println("  ana confirms R1 at minute 10          -> " + s.confirm(1, 10));
        System.out.println("  ben confirms R2 at minute 16          -> " + s.confirm(2, 16) + "  (the hold ended at minute 16)");
        System.out.println("  ana's retry with the same key         -> " + s.reserve("ana-1", 0, 0, "phone:1,case:1", 17));
        System.out.println("  ana cancels the confirmed R1          -> " + s.cancel(1, 18));
        System.out.println("  stock at minute 18 (onHand/reserved)  -> CHN phone " + s.stock("CHN", "phone") + ", CHN case " + s.stock("CHN", "case") + ", BLR phone " + s.stock("BLR", "phone") + ", BLR case " + s.stock("BLR", "case") + ", HYD case " + s.stock("HYD", "case"));
        System.out.println("  all alerts                            -> " + s.alerts);
        System.out.println("tests on the real design:");
        boolean ok = suite(Service::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("HoldInclusive", HoldInclusive::new); muts.put("ExpiryKeepsReservation", ExpiryKeepsReservation::new); muts.put("IgnoreReserved", IgnoreReserved::new); muts.put("NoSinglePreference", NoSinglePreference::new);
        muts.put("TieHigherId", TieHigherId::new); muts.put("PartialOnFailure", PartialOnFailure::new); muts.put("CancelConfirmedNoRestock", CancelConfirmedNoRestock::new); muts.put("AlertEveryTime", AlertEveryTime::new);
        int killed = 0;
        for (var m : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived;
            try { survived = suite(m.getValue(), false); } catch (RuntimeException e2) { survived = false; }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo (km, minutes; CHN (0,0) phone 6 case 2, BLR (4,1) phone 20 case 20, HYD (1,5) case 9; alerts below 5 available):
  alerts after stocking                 -> [LOW CHN case 2]  (CHN has only 2 cases)
  ana at (0,0): phone 1, case 1         -> R1 CHN:case=1,CHN:phone=1 until=15  (CHN has both and is nearest)
  ben at (0,0): phone 2, case 3         -> R2 BLR:case=3,BLR:phone=2 until=16  (CHN has 1 case left: one parcel from BLR)
  chitra at (1,1): phone 30             -> OUT_OF_STOCK phone  (5 + 18 = 23 left in total)
  available phones at minute 2          -> 23
  dev at (1,1): phone 8                 -> R3 BLR:phone=8 until=18  (CHN, 2 km away, has only 5: BLR, 3 km away, sends one parcel)
  esha at (0,4): phone 12, case 10      -> R4 HYD:case=9,CHN:case=1,CHN:phone=5,BLR:phone=7 until=19  (no single warehouse: split, nearest first)
  ana confirms R1 at minute 10          -> CONFIRMED R1
  ben confirms R2 at minute 16          -> BAD_STATE EXPIRED  (the hold ended at minute 16)
  ana's retry with the same key         -> R1 CHN:case=1,CHN:phone=1 until=15 (same key)
  ana cancels the confirmed R1          -> CANCELLED R1 (restocked)
  stock at minute 18 (onHand/reserved)  -> CHN phone 6/5, CHN case 2/1, BLR phone 20/7, BLR case 20/0, HYD case 9/9
  all alerts                            -> [LOW CHN case 2, LOW BLR phone 3, LOW CHN phone 0, LOW HYD case 0]
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  HoldInclusive: killed (3 failing tests)
  ExpiryKeepsReservation: killed (2 failing tests)
  IgnoreReserved: killed (6 failing tests)
  NoSinglePreference: killed (2 failing tests)
  TieHigherId: killed (2 failing tests)
  PartialOnFailure: killed (3 failing tests)
  CancelConfirmedNoRestock: killed (2 failing tests)
  AlertEveryTime: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the office cupboard.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeMap<String, Warehouse>` / `TreeMap<sku, long[]>` | red-black trees: iteration in key order, so alerts and allocations come out in a fixed order | `HashMap` + sorting | O(log n) |
| `record Alloc(...)` | a final class with fields, constructor, `equals`, `hashCode`, `toString` generated | a hand-written value class | - |
| `Comparator.comparingLong(...).thenComparing(...)` | distance first, then id | a hand-written compare | - |
| `List.sort(order(x, y))` | TimSort on the warehouses | one pass taking the minimum (the model sorts with a lambda) | O(w log w) |
| `TreeMap.merge(sku, q, Long::sum)` | adds up repeated lines in one lookup | `getOrDefault` + `put` | O(log n) |
| `computeIfAbsent(sku, k -> new long[2])` | creates the ledger row on first use | `get`, null check, `put` | O(log n) |
| `Set.add` returning `false` | "already flagged" in one call for alert-once | `contains` + `add` | O(1) |
| `synchronized` methods | one thread at a time in the service: check-then-reserve is atomic | `ReentrantLock`; per-SKU locks; DB row locks | uncontended: cheap |
| `StringJoiner(",")` | joins allocations without a trailing comma | `String.join` | O(length) |
| `AtomicLong.compareAndSet` (§10) | a CPU compare-and-swap: set only if still the value you read | a lock | O(1), retries under contention |

## 9. Dry run of the demo
> **In one line:** follow the stock ledger through the demo, call by call.
>
> **Picture:** the shelf notes changing as orders come in.

| Step | Call | What happens | CHN phone / case available | BLR phone / case available | HYD case available |
|---|---|---|---|---|---|
| 0 | stock | CHN 6/2, BLR 20/20, HYD 9; CHN case available 2 < 5 → alert | 6 / 2 | 20 / 20 | 9 |
| 1 | ana (0,0) phone 1 case 1 | CHN has both and is nearest → R1 | 5 / 1 | 20 / 20 | 9 |
| 2 | ben (0,0) phone 2 case 3 | CHN has 1 case: not enough; BLR (5 km) has both, HYD has no phones → R2 from BLR | 5 / 1 | 18 / 17 | 9 |
| 3 | chitra phone 30 | 5 + 18 = 23 < 30 → OUT_OF_STOCK, nothing changes | 5 / 1 | 18 / 17 | 9 |
| 4 | dev (1,1) phone 8 | CHN (2 km) has only 5; BLR (3 km) has 18 → one parcel R3 | 5 / 1 | 10 / 17 | 9 |
| 5 | esha (0,4) phone 12 case 10 | nobody has 12 phones → split. case: HYD (2 km) 9, then CHN (4 km) 1; phone: CHN 5, then BLR 7 → R4 | 0 / 0 | 3 / 17 | 0 |
| 6 | confirm R1 at 10 | valid (10 < 15): CHN phone on hand 6 → 5 | | | |
| 7 | confirm R2 at 16 | R2 was made at 1, valid while now < 16: expired, stock released → BAD_STATE EXPIRED | | 5 / 20 | |
| 8 | ana retries key ana-1 | the same R1 back, nothing reserved | | | |
| 9 | cancel R1 at 18 | confirmed → restocked: CHN phone on hand 6; dev's R3 expired at 18 too | | | |

- **Final ledger:** CHN phone 6 on hand / 5 reserved (esha), CHN case 2/1, BLR phone 20/7 (esha; dev's 8 released at 18), HYD case 9/9.
- **Alerts:** CHN case (step 0), BLR phone at 3 (step 5), CHN phone at 0 and HYD case at 0 (step 5). CHN case dipped further but stayed below 5, so no second alert.

## 10. Concurrency: never oversell
> **In one line:** "check available, then reserve" must be one atomic step; without it, two orders both see the last unit.
>
> **Picture:** two shop assistants both see one box on the shelf and both promise it.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// Why the reserve must be atomic: 8 threads try to reserve 1 unit each from 1,000 units, 4,000 attempts in total.
// "check then act" without a lock oversells; synchronized and a compare-and-set loop never do. Counts vary by run.
public class Oversell {
    static long stock; static final Object lock = new Object(); static final AtomicLong atomic = new AtomicLong();
    static int run(String mode) throws Exception {
        stock = 1_000; atomic.set(1_000); AtomicInteger sold = new AtomicInteger(); CountDownLatch go = new CountDownLatch(1);
        ExecutorService ex = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) ex.submit(() -> { go.await(); for (int i = 0; i < 500; i++) {
            switch (mode) {
                case "unsafe" -> { if (stock >= 1) { Thread.onSpinWait(); stock = stock - 1; sold.incrementAndGet(); } }   // read, check, write: three steps
                case "synchronized" -> { synchronized (lock) { if (stock >= 1) { stock--; sold.incrementAndGet(); } } }
                default -> { while (true) { long v = atomic.get(); if (v < 1) break; if (atomic.compareAndSet(v, v - 1)) { sold.incrementAndGet(); break; } } }
            } } return null; });
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES); return sold.get();
    }
    public static void main(String[] a) throws Exception {
        for (String mode : new String[]{"unsafe", "synchronized", "cas"}) {
            StringBuilder b = new StringBuilder(); int over = 0;
            for (int r = 0; r < 5; r++) { int s = run(mode); b.append(r > 0 ? ", " : "").append(String.format("%,d", s)); if (s > 1_000) over++; }
            System.out.printf("%-12s sold per run: %s  (oversold in %d of 5 runs)%n", mode, b, over);
        }
    }
}
```

Real output (JDK 21):

```text
unsafe       sold per run: 1,898, 2,636, 1,895, 1,357, 1,018  (oversold in 5 of 5 runs)
synchronized sold per run: 1,000, 1,000, 1,000, 1,000, 1,000  (oversold in 0 of 5 runs)
cas          sold per run: 1,000, 1,000, 1,000, 1,000, 1,000  (oversold in 0 of 5 runs)
```

- **The unsafe version oversold in most runs**, and by how much changes every run (across the four batches of 5 runs I made while writing this, totals ranged from exactly 1,000, no oversell, to 2,636 units sold from 1,000; the pasted batch is just one of them, and a batch with no overselling is possible too, which is why a passing test proves nothing here).
- **`synchronized` and a compare-and-set loop sold exactly 1,000 every time.** The main design uses `synchronized` methods, and its race test (400 orders for 100 apples on 8 threads) gives exactly 100 holds.
- **Finer locks:** one lock per SKU (or per warehouse–SKU) lets orders for different products run in parallel; take the locks of an order's SKUs **in sorted order** to avoid deadlock (backend Day 34).
- **In a database (as I know it; not run here):** a conditional update does the check and the act in one statement: `UPDATE stock SET reserved = reserved + :q WHERE wh = :w AND sku = :s AND on_hand - reserved >= :q`, then check the updated row count (0 means out of stock). Or `SELECT ... FOR UPDATE` in a transaction, or optimistic locking with a version column. In Redis, a Lua script or `DECRBY` with a check.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design bends for common follow-up questions.
>
> **Picture:** extra drawers added to the office cabinet.

- **Backorders / pre-orders:** allow available to go negative up to a limit, with a waitlist served in order when stock arrives.
- **Allocation strategy as a Strategy object:** nearest, cheapest shipping, or "keep stock balanced", chosen per region; the `order` and `preferSingle` hooks become one `AllocationPolicy` interface.
- **Batches and expiry dates:** stock per (SKU, batch); allocate first-expiry-first-out.
- **Events for other services:** publish `StockReserved`, `StockReleased`, `LowStock` (Observer, or the outbox pattern from backend Day 31) instead of a list of alerts.
- **Many nodes:** shard by SKU so one SKU's stock lives on one shard; reservations for several SKUs become a saga with compensations (release) on failure.
- **Hot SKUs (a flash sale):** split one SKU's stock into buckets (e.g. 10 rows of 100) to spread lock contention, as I know some systems do.

## 12. Common mistakes
> **In one line:** what costs points in the round.
>
> **Picture:** the warehouse's incident board.

1. One `quantity` field with no separate reserved count: a cancelled payment can't give stock back correctly.
2. Check-then-act without a lock or a conditional update (oversell).
3. Holds that never expire, or expire without releasing.
4. Partial reservations when a later line fails.
5. No idempotency: a retried request reserves twice.
6. Non-deterministic warehouse order (ties broken by hash order).
7. A timer thread per hold instead of lazy expiry or one sweeper.
8. Alerts on every change instead of once per dip.
9. Forgetting the restock path for cancelled confirmed orders.
10. Locking several SKUs in random order (deadlock).

## 13. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the end-of-shift checklist.

- On hand vs reserved vs available defined? Never negative?
- Hold length, and what happens at exactly the expiry minute?
- One parcel vs split: the rule and the tie-breaks?
- All-or-nothing, or partial orders allowed (some businesses allow them)?
- Confirm, cancel, restock, double-confirm and double-cancel behaviour?
- Concurrency: atomic check-and-reserve; lock order for many SKUs?
- Idempotency keys for retries?
- Alerts: threshold, once per dip, where they go?

## 14. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **Why separate reserved from on hand?** Unpaid orders must not be sold to others, but the units are still on the shelf; a failed payment releases them.
2. **How do you stop overselling?** Make "check available and reserve" atomic: a lock, a CAS, or a conditional `UPDATE ... WHERE available >= q`.
3. **How do holds expire?** Store an expiry time; check lazily on access and with a periodic sweeper; expiry releases the units.
4. **Single warehouse or split?** Prefer one parcel if possible; otherwise nearest first per line. It's a policy, so make it pluggable.
5. **What if the second line fails?** Undo the first: the order is all-or-nothing.
6. **What if the client retries?** An idempotency key returns the first result.
7. **How do you scale to many servers?** Shard stock by SKU; use DB row-level conditional updates; sagas for multi-SKU orders.
8. **How do you handle a flash sale on one SKU?** Split its stock into buckets, queue requests, or pre-allocate stock to regions.
9. **When is a low-stock alert sent?** When available crosses below the threshold, once per dip.
10. **What does cancel do after confirm?** Restocks on hand (before shipping); after shipping it becomes a return.

## 15. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the warehouse's incident log.

1. **"Sold 12 of an item with 10 in stock" during a sale.** Check-then-act race: atomic conditional update or a per-SKU lock.
2. **Available stock slowly drops to zero though nothing ships.** Expired holds don't release (or a crashed payment flow leaves holds): release on expiry; a sweeper.
3. **Customers get two parcels from different cities for a two-item order.** No single-warehouse preference: add it, or weigh parcel cost against distance.
4. **The purchasing team ignores low-stock alerts.** Alert fatigue from repeating alerts: once per dip, with a summary.
5. **A payment retry created two orders for one cart.** No idempotency key: key on the checkout attempt.
6. **Threads deadlock when two orders contain the same two SKUs.** Locks taken in different orders: sort the SKUs before locking.

## 16. Quick revision
> **In one line:** the inventory design on one card.
>
> **Picture:** the sticky note on the office monitor.

- Available = on hand − reserved; holds for 15 minutes (valid while now < expiry), released on expiry.
- One warehouse with everything (nearest, lower id); else split per line, nearest first; all-or-nothing.
- Confirm: on hand and reserved both down; cancel: release or restock.
- Atomic check-and-reserve (lock, CAS, conditional update); sorted lock order for many SKUs.
- Idempotency keys; low-stock alerts once per dip.
