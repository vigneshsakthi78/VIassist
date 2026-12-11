# Day 32: Design a Ride-Hailing App like Uber (drivers with type, location and rating, the nearest available driver within 3 km with rating tie-breaks, a trip state machine, fares with a minimum and a surge from demand vs supply per 2 km cell, cancellation and no-show fees, declines that re-match without the decliner, idempotency keys, checked against a slow model on 2,000 random sequences, a 400-rider race for 10 drivers on 8 threads, and 8 mutants)

**Goal:** design the low-level core of a ride-hailing service the way LLD rounds ask for it ("design Uber / Ola"): drivers go online with a vehicle type; a rider **requests** a ride and gets the **nearest free driver** of that type within 3 km (equal distance: higher rating, then lower id); the trip moves through **ACCEPTED → ARRIVED → IN_PROGRESS → COMPLETED** (or CANCELLED); the **fare** is base + distance + time with a minimum, multiplied by a **surge** that depends on recent requests vs free drivers in the pickup's area; **cancellations** cost nothing in the first 2 minutes, then 50, and 100 if the driver waited 5+ minutes; a driver who **declines** is replaced by the next nearest, never re-offered; a retried request with the same key doesn't take a second driver. Proved with 12 tests (including 2,000 random sequences against a slow model and a 400-request race on 8 threads) and 8 mutants.

**Run:** `java RideLld.java` on JDK 21 (a few seconds). **Practice set:** [Day 32 practice problems](day-32-practice-problems.md). Related: [Day 6 parking lot](day-06-parking-lot.md) (assigning a resource), [Day 12 vending machine](day-12-vending-machine.md) (state machines), [Day 31 hotel](day-31-hotel-reservation-system.md) (idempotency and fees) and [System Design Day 16](../system-design/day-16-ride-sharing.md) (ride sharing at scale).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `MatchScale` program in §8 was run too; it counts drivers looked at, not time. Positions are whole metres, times whole minutes and money whole rupees, and "now" is passed in, so every run is the same. No maps, payments or network are involved.

**Two mistakes caught while building it:** two of my own tests were wrong on the first run, not the code: I expected a 200 % surge where demand was 2 and supply 1 (that's ≤ 2× supply, so 150 %), and one surge test asked for a ride when the only driver was still busy, so it got `NO_DRIVER` instead of a price. The demo also showed a real design effect I hadn't planned: a driver 100 m away but **across a 2 km cell border** doesn't count as supply, so the rider pays a 200 % surge (§9, step 9).

---

## 1. Words you need today
> **In one line:** the vocabulary of ride hailing.
>
> **Picture:** a town square with taxis parked around it, a dispatcher with a radio, and a fare meter in every car.

| Word | Meaning |
|---|---|
| rider / driver | the person asking for a ride / the person driving; a driver has a vehicle type (MINI, SEDAN, SUV) and a rating |
| available | online and not on a trip |
| matching | choosing which driver gets a request |
| trip state | ACCEPTED (driver assigned), ARRIVED (at pickup), IN_PROGRESS, COMPLETED, CANCELLED |
| fare | base + per km + per minute, at least a minimum, times the surge |
| surge | a multiplier when demand (recent requests) beats supply (free drivers) in the pickup's area |
| cell | a 2 km × 2 km square used to count demand and supply |
| decline | the assigned driver refuses; the trip is offered to the next driver |
| no-show fee | charged when the rider cancels after the driver waited at pickup for 5+ minutes |
| idempotency key | an id sent with the request; a retry with the same key gets the same trip |

## 2. Requirements
> **In one line:** agree on the rules before the classes.
>
> **Picture:** the rule card glued to the dispatcher's desk.

Functional:
- `addDriver`, `setOnline`, `move` (location updates; ignored while on a trip).
- `request(rider, type, pickup, drop, now, key)` → `T<id> driver <d> <distance>m surge <pct>%` or `NO_DRIVER`. The nearest available driver of the type within 3,000 m inclusive; ties by higher rating, then lower id.
- Surge: demand = requests in the pickup's 2 km cell in the last 10 minutes (including this one); supply = free online drivers (any type) in that cell. 100 % if demand ≤ supply, 150 % if ≤ 2 × supply, else 200 %. Fixed when the trip is created.
- `arrive`, `start`, `complete(meters)`: only in the right state, else `BAD_STATE <state>`. Fare = max(80, 50 + 12 per km + 2 per minute of ride) × surge.
- `cancel(now)`: in ACCEPTED or ARRIVED only. Fee 0 within 2 minutes of the match, else 50; 100 if the driver has waited at pickup 5+ minutes.
- `decline(now)`: the assigned driver refuses; match again without anyone who declined this trip; if nobody is left, the trip is cancelled.
- After a trip the driver is free at the drop point; after a cancel or decline, free where they were.

Non-functional: correct under concurrent requests (never one driver on two trips); deterministic and testable (time passed in).

Out of scope (say so): routing and ETAs ([System Design Day 31](../system-design/day-31-maps-navigation.md)), payments, ratings after trips, pooled rides, scheduled rides, driver incentives (§11).

## 3. Entities and responsibilities
> **In one line:** a service owning drivers, trips and keys, with each rule as an overridable hook.
>
> **Picture:** the dispatcher, the board of cars, the trip sheets and the fare card.

| Class | Responsibility |
|---|---|
| `Service` | the operations; drivers by id; trips by id; keys; recent requests for surge; the rule hooks |
| `Driver` | id, type, position, rating, online, busy |
| `Trip` | id, rider, type, pickup, drop, surge, driver, state, times, the set of drivers who declined |
| `Type`, `State` (enums) | vehicle types; trip states |
| rule hooks (`within`, `order`, `can`, `surge`, `fare`, `cancelFee`, `release`, `offered`) | one rule each, so a variant (or a mutant) changes exactly one |

## 4. Class diagram
> **In one line:** one service, three maps, two small classes and two enums.
>
> **Picture:** the dispatcher's desk with the car board and the trip sheets.

```text
Service
 │ drivers: TreeMap<id, Driver>     trips: Map<id, Trip>     byKey: Map<key, Trip>
 │ requests: List<{time, cellX, cellY}>                       (for surge)
 │ hooks: within · order · can · surge · fare · cancelFee · release · offered
 ├── Driver(id, type, x, y, rating, online, busy)
 ├── Trip(id, rider, type, pickup, drop, surge, driver, state, acceptedAt, arrivedAt, startedAt, declined)
 ├── enum Type {MINI, SEDAN, SUV}
 └── enum State {ACCEPTED, ARRIVED, IN_PROGRESS, COMPLETED, CANCELLED}
```

State machine:

```text
request ──► ACCEPTED ──arrive──► ARRIVED ──start──► IN_PROGRESS ──complete──► COMPLETED
               │  ▲                 │
       decline ┘  └ (next driver)   │
               │                    │
               └──cancel──► CANCELLED ◄──cancel──┘        (decline with nobody left → CANCELLED)
```

## 5. APIs
> **In one line:** nine calls.
>
> **Picture:** the buttons on the driver's and the rider's app.

```text
void   addDriver(String id, Type t, long x, long y, int rating10)     setOnline(String id, boolean on)     move(String id, long x, long y)
String request(String rider, Type t, long px, long py, long dx, long dy, long now, String key)
String decline(int tripId, long now)       arrive(int tripId, long now)       start(int tripId, long now)
String complete(int tripId, long meters, long now)                           cancel(int tripId, long now)
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines on the dispatcher's rule card.

1. **Radius inclusive.** A driver exactly 3,000 m away counts (mutant `RadiusExclusive` uses `<`). Distances are compared **squared**, in whole metres, so no square roots or floating point in decisions.
2. **Deterministic tie-breaks.** Equal distance: higher rating, then lower id (mutant `IgnoreRating`). Without a full order, two runs (or the model) can pick different drivers.
3. **An explicit state machine.** Each action names the one state it's allowed from (mutant `CompleteWithoutStart` lets a trip complete from ARRIVED, i.e. a fare with no ride).
4. **Surge tiers with ≤.** Demand equal to supply is no surge; exactly twice is 150 % (mutant `SurgeTierOffByOne` uses `<`). The surge is fixed when the trip is created, so the rider pays what they were shown.
5. **The minimum fare before the surge.** max(80, raw) × surge (mutant `MinAfterSurge` applies the minimum after, so short surge trips are too cheap).
6. **Fees that depend on time.** Free for 2 minutes, then 50, and a 100 no-show fee after 5 minutes of waiting (mutant `FreeCancelForever`).
7. **Free the driver at the right place.** After a trip the driver is at the drop point (mutant `DriverStaysAtPickup` leaves them at pickup, so later matches use a wrong position).
8. **Declines are remembered per trip.** The next match skips everyone who declined (mutant `DeclinerReoffered` offers the same driver again); idempotency keys stop a retry from booking a second driver.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working dispatch office.

```java
import java.util.*; import java.util.concurrent.*;

// Ride hailing (an Uber-like core): drivers with a vehicle type, location and rating; the nearest available driver within
// 3 km (ties: higher rating, then lower id); a trip state machine; fares with a minimum and a surge from demand vs supply
// in the pickup's 2 km cell; cancellation fees; declines that re-match without the decliner; idempotency keys.
// Coordinates are whole metres, times whole minutes, money whole rupees; "now" is passed in, so every run is the same.
public class RideLld {
    enum Type { MINI, SEDAN, SUV }
    enum State { ACCEPTED, ARRIVED, IN_PROGRESS, COMPLETED, CANCELLED }
    static final class Driver { final String id; final Type type; long x, y; final int rating; boolean online = true, busy;   // rating x10: 48 = 4.8
        Driver(String id, Type type, long x, long y, int rating) { this.id = id; this.type = type; this.x = x; this.y = y; this.rating = rating; } }
    static final class Trip { final int id; final String rider; final Type type; final long px, py, dx, dy; final int surge; Driver driver; State state = State.ACCEPTED;
        long acceptedAt, arrivedAt, startedAt; final Set<String> declined = new HashSet<>();
        Trip(int id, String rider, Type type, long px, long py, long dx, long dy, int surge) { this.id = id; this.rider = rider; this.type = type; this.px = px; this.py = py; this.dx = dx; this.dy = dy; this.surge = surge; } }

    static class Service {
        final Map<String, Driver> drivers = new TreeMap<>(); final Map<Integer, Trip> trips = new HashMap<>(); final Map<String, Trip> byKey = new HashMap<>();
        final List<long[]> requests = new ArrayList<>(); int nextId = 1;        // {time, cellX, cellY} for surge

        // ----- hooks (each mutant overrides one) -----
        boolean within(long d2) { return d2 <= 3000L * 3000; }                  // 3 km, inclusive
        Comparator<Object[]> order() { return Comparator.comparingLong((Object[] c) -> (Long) c[0]).thenComparingInt(c -> -((Driver) c[1]).rating).thenComparing(c -> ((Driver) c[1]).id); }
        boolean can(State s, String action) { return switch (action) { case "arrive" -> s == State.ACCEPTED; case "start" -> s == State.ARRIVED; case "complete" -> s == State.IN_PROGRESS;
            case "cancel", "decline" -> s == State.ACCEPTED || (action.equals("cancel") && s == State.ARRIVED); default -> false; }; }
        int surge(long demand, long supply) { return demand <= supply ? 100 : demand <= 2 * supply ? 150 : 200; }
        long fare(long raw, int surge) { return Math.max(80, raw) * surge / 100; }   // the minimum fare first, then the surge
        long cancelFee(Trip t, long now) {
            if (t.state == State.ARRIVED && now - t.arrivedAt >= 5) return 100;     // the driver waited 5+ minutes: no-show fee
            return now - t.acceptedAt < 2 ? 0 : 50; }                          // free for 2 minutes after a driver is assigned
        void release(Trip t, boolean completed) { t.driver.busy = false; if (completed) { t.driver.x = t.dx; t.driver.y = t.dy; } }   // the driver ends at the drop
        boolean offered(Trip t, Driver d) { return t.declined.contains(d.id); }

        synchronized void addDriver(String id, Type type, long x, long y, int rating) { drivers.put(id, new Driver(id, type, x, y, rating)); }
        synchronized void setOnline(String id, boolean on) { Driver d = drivers.get(id); if (d != null) d.online = on; }
        synchronized void move(String id, long x, long y) { Driver d = drivers.get(id); if (d != null && !d.busy) { d.x = x; d.y = y; } }

        Driver match(Type type, long px, long py, Trip t) {
            List<Object[]> c = new ArrayList<>();
            for (Driver d : drivers.values()) {
                if (!d.online || d.busy || d.type != type || (t != null && offered(t, d))) continue;
                long d2 = (d.x - px) * (d.x - px) + (d.y - py) * (d.y - py);
                if (within(d2)) c.add(new Object[]{d2, d});
            }
            c.sort(order()); return c.isEmpty() ? null : (Driver) c.get(0)[1];
        }
        synchronized String request(String rider, Type type, long px, long py, long dx, long dy, long now, String key) {
            Trip old = byKey.get(key); if (old != null) return describe(old) + " (same key)";
            long cx = px / 2000, cy = py / 2000; requests.add(new long[]{now, cx, cy});
            long demand = requests.stream().filter(r -> r[1] == cx && r[2] == cy && r[0] > now - 10 && r[0] <= now).count();
            long supply = drivers.values().stream().filter(d -> d.online && !d.busy && d.x / 2000 == cx && d.y / 2000 == cy).count();
            int s = surge(demand, supply);
            Driver d = match(type, px, py, null); if (d == null) return "NO_DRIVER";
            Trip t = new Trip(nextId++, rider, type, px, py, dx, dy, s); t.driver = d; d.busy = true; t.acceptedAt = now;
            trips.put(t.id, t); byKey.put(key, t); return describe(t);
        }
        synchronized String decline(int id, long now) {                         // the assigned driver says no: try the next one
            Trip t = trips.get(id); if (t == null) return "UNKNOWN"; if (!can(t.state, "decline")) return "BAD_STATE " + t.state;
            t.declined.add(t.driver.id); release(t, false);
            Driver d = match(t.type, t.px, t.py, t);
            if (d == null) { t.state = State.CANCELLED; return "NO_DRIVER (trip cancelled)"; }
            t.driver = d; d.busy = true; t.acceptedAt = now; return describe(t);
        }
        synchronized String arrive(int id, long now) { return step(id, "arrive", State.ARRIVED, now); }
        synchronized String start(int id, long now) { return step(id, "start", State.IN_PROGRESS, now); }
        String step(int id, String action, State to, long now) {
            Trip t = trips.get(id); if (t == null) return "UNKNOWN"; if (!can(t.state, action)) return "BAD_STATE " + t.state;
            t.state = to; if (to == State.ARRIVED) t.arrivedAt = now; else t.startedAt = now; return "T" + t.id + " " + to;
        }
        synchronized String complete(int id, long meters, long now) {
            Trip t = trips.get(id); if (t == null) return "UNKNOWN"; if (!can(t.state, "complete")) return "BAD_STATE " + t.state;
            long raw = 50 + meters * 12 / 1000 + (now - t.startedAt) * 2;       // base + Rs 12 per km + Rs 2 per minute
            t.state = State.COMPLETED; release(t, true); return "T" + t.id + " COMPLETED fare " + fare(raw, t.surge);
        }
        synchronized String cancel(int id, long now) {
            Trip t = trips.get(id); if (t == null) return "UNKNOWN"; if (!can(t.state, "cancel")) return "BAD_STATE " + t.state;
            long fee = cancelFee(t, now); t.state = State.CANCELLED; release(t, false); return "T" + t.id + " CANCELLED fee " + fee;
        }
        String describe(Trip t) { long d2 = (t.driver.x - t.px) * (t.driver.x - t.px) + (t.driver.y - t.py) * (t.driver.y - t.py);
            return "T" + t.id + " driver " + t.driver.id + " " + (long) Math.sqrt((double) d2) + "m surge " + t.surge + "%"; }
    }

    // ---------- mutants ----------
    static class RadiusExclusive extends Service { boolean within(long d2) { return d2 < 3000L * 3000; } }
    static class IgnoreRating extends Service { Comparator<Object[]> order() { return Comparator.comparingLong((Object[] c) -> (Long) c[0]).thenComparing(c -> ((Driver) c[1]).id); } }
    static class CompleteWithoutStart extends Service { boolean can(State s, String a) { return a.equals("complete") ? s == State.IN_PROGRESS || s == State.ARRIVED : super.can(s, a); } }
    static class SurgeTierOffByOne extends Service { int surge(long d, long s) { return d < s ? 100 : d < 2 * s ? 150 : 200; } }
    static class MinAfterSurge extends Service { long fare(long raw, int s) { return Math.max(80, raw * s / 100); } }
    static class FreeCancelForever extends Service { long cancelFee(Trip t, long now) { return 0; } }
    static class DriverStaysAtPickup extends Service { void release(Trip t, boolean c) { t.driver.busy = false; if (c) { t.driver.x = t.px; t.driver.y = t.py; } } }
    static class DeclinerReoffered extends Service { boolean offered(Trip t, Driver d) { return false; } }

    // ---------- the slow model: plain arrays, every rule written again ----------
    static final class Model {
        final List<Object[]> dr = new ArrayList<>();                            // {id, type, x, y, rating, online, busy}
        final Map<Integer, Object[]> tr = new HashMap<>(); final Map<String, Integer> keys = new HashMap<>(); final List<long[]> req = new ArrayList<>(); int next = 1;
        // trip: {rider, type, px, py, dx, dy, surge, driverIdx, state, acceptedAt, arrivedAt, startedAt, declinedSet}
        Object[] find(String id) { for (Object[] d : dr) if (d[0].equals(id)) return d; return null; }
        void add(String id, Type t, long x, long y, int r) { Object[] d = find(id); if (d != null) dr.remove(d); dr.add(new Object[]{id, t, x, y, r, true, false}); dr.sort(Comparator.comparing(o -> (String) o[0])); }
        long d2(Object[] d, long px, long py) { long ax = (Long) d[2] - px, ay = (Long) d[3] - py; return ax * ax + ay * ay; }
        Object[] best(Type t, long px, long py, Set<String> no) {
            Object[] b = null;
            for (Object[] d : dr) {
                if (!(Boolean) d[5] || (Boolean) d[6] || d[1] != t || no.contains(d[0]) || d2(d, px, py) > 9_000_000L) continue;
                if (b == null) { b = d; continue; }
                long a = d2(d, px, py), c = d2(b, px, py);
                if (a < c || (a == c && ((Integer) d[4] > (Integer) b[4] || ((Integer) d[4]).equals(b[4]) && ((String) d[0]).compareTo((String) b[0]) < 0))) b = d;
            }
            return b;
        }
        String desc(int id) { Object[] t = tr.get(id); Object[] d = (Object[]) t[7]; return "T" + id + " driver " + d[0] + " " + (long) Math.sqrt((double) d2(d, (Long) t[2], (Long) t[3])) + "m surge " + t[6] + "%"; }
        String request(String rider, Type ty, long px, long py, long dx, long dy, long now, String key) {
            if (keys.containsKey(key)) return desc(keys.get(key)) + " (same key)";
            req.add(new long[]{now, px / 2000, py / 2000}); long dem = 0, sup = 0;
            for (long[] r : req) if (r[1] == px / 2000 && r[2] == py / 2000 && now - r[0] < 10) dem++;
            for (Object[] d : dr) if ((Boolean) d[5] && !(Boolean) d[6] && (Long) d[2] / 2000 == px / 2000 && (Long) d[3] / 2000 == py / 2000) sup++;
            int s = dem <= sup ? 100 : dem <= 2 * sup ? 150 : 200;
            Object[] d = best(ty, px, py, Set.of()); if (d == null) return "NO_DRIVER";
            d[6] = true; int id = next++; tr.put(id, new Object[]{rider, ty, px, py, dx, dy, s, d, "ACCEPTED", now, 0L, 0L, new HashSet<String>()}); keys.put(key, id); return desc(id);
        }
        @SuppressWarnings("unchecked") String decline(int id, long now) {
            Object[] t = tr.get(id); if (t == null) return "UNKNOWN"; if (!t[8].equals("ACCEPTED")) return "BAD_STATE " + t[8];
            Object[] d = (Object[]) t[7]; ((Set<String>) t[12]).add((String) d[0]); d[6] = false;
            Object[] n = best((Type) t[1], (Long) t[2], (Long) t[3], (Set<String>) t[12]);
            if (n == null) { t[8] = "CANCELLED"; return "NO_DRIVER (trip cancelled)"; }
            n[6] = true; t[7] = n; t[9] = now; return desc(id);
        }
        String step(int id, String need, String to, long now) {
            Object[] t = tr.get(id); if (t == null) return "UNKNOWN"; if (!t[8].equals(need)) return "BAD_STATE " + t[8];
            t[8] = to; if (to.equals("ARRIVED")) t[10] = now; else t[11] = now; return "T" + id + " " + to;
        }
        String complete(int id, long m, long now) {
            Object[] t = tr.get(id); if (t == null) return "UNKNOWN"; if (!t[8].equals("IN_PROGRESS")) return "BAD_STATE " + t[8];
            long raw = 50 + m * 12 / 1000 + (now - (Long) t[11]) * 2; if (raw < 80) raw = 80;
            Object[] d = (Object[]) t[7]; d[6] = false; d[2] = t[4]; d[3] = t[5]; t[8] = "COMPLETED"; return "T" + id + " COMPLETED fare " + raw * (Integer) t[6] / 100;
        }
        String cancel(int id, long now) {
            Object[] t = tr.get(id); if (t == null) return "UNKNOWN"; if (!t[8].equals("ACCEPTED") && !t[8].equals("ARRIVED")) return "BAD_STATE " + t[8];
            long fee = t[8].equals("ARRIVED") && now - (Long) t[10] >= 5 ? 100 : now - (Long) t[9] >= 2 ? 50 : 0;
            ((Object[]) t[7])[6] = false; t[8] = "CANCELLED"; return "T" + id + " CANCELLED fee " + fee;
        }
    }
    interface Factory { Service make(); }
    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Service s = f.make(); Model m = new Model(); long now = 0;
        for (int i = 0; i < 8; i++) { String id = "d" + i; Type t = Type.values()[r.nextInt(3)]; long x = r.nextInt(8000), y = r.nextInt(8000); int rt = 40 + r.nextInt(3); s.addDriver(id, t, x, y, rt); m.add(id, t, x, y, rt); }
        for (int step = 0; step < 40; step++) {
            now += r.nextInt(4); int k = r.nextInt(12); String a, b;
            int id = 1 + r.nextInt(Math.max(1, m.next));
            if (k < 4) { Type t = Type.values()[r.nextInt(3)]; long px = r.nextInt(8000), py = r.nextInt(8000), dx = r.nextInt(8000), dy = r.nextInt(8000); String key = "k" + r.nextInt(15);
                a = s.request("r", t, px, py, dx, dy, now, key); b = m.request("r", t, px, py, dx, dy, now, key); }
            else if (k == 4) { a = s.decline(id, now); b = m.decline(id, now); }
            else if (k == 5) { a = s.arrive(id, now); b = m.step(id, "ACCEPTED", "ARRIVED", now); }
            else if (k == 6) { a = s.start(id, now); b = m.step(id, "ARRIVED", "IN_PROGRESS", now); }
            else if (k == 7) { long mt = r.nextInt(15000); a = s.complete(id, mt, now); b = m.complete(id, mt, now); }
            else if (k == 8) { a = s.cancel(id, now); b = m.cancel(id, now); }
            else if (k == 9) { String d = "d" + r.nextInt(8); long x = r.nextInt(8000), y = r.nextInt(8000); s.move(d, x, y); Object[] md = m.find(d); if (!(Boolean) md[6]) { md[2] = x; md[3] = y; } a = b = "moved"; }
            else { String d = "d" + r.nextInt(8); boolean on = r.nextBoolean(); s.setOnline(d, on); m.find(d)[5] = on; a = b = "online"; }
            if (!a.equals(b)) return false;
        }
        return true;
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static boolean suite(Factory f, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { Service s = f.make(); s.addDriver("far", Type.MINI, 3001, 0, 50); s.addDriver("edge", Type.MINI, 0, 3000, 40);
          check("the nearest driver within 3 km is matched, exactly 3,000 m included", s.request("ana", Type.MINI, 0, 0, 5000, 0, 0, "a").startsWith("T1 driver edge 3000m")); }
        { Service s = f.make(); s.addDriver("a", Type.SEDAN, 600, 800, 45); s.addDriver("b", Type.SEDAN, 0, 1000, 49);
          check("equally near drivers: the higher rating wins", s.request("ana", Type.SEDAN, 0, 0, 1, 1, 0, "a").startsWith("T1 driver b 1000m")); }
        { Service s = f.make(); s.addDriver("suv", Type.SUV, 10, 0, 50); s.addDriver("off", Type.MINI, 20, 0, 50); s.addDriver("busy", Type.MINI, 30, 0, 50); s.addDriver("ok", Type.MINI, 900, 0, 40);
          s.setOnline("off", false); s.request("x", Type.MINI, 30, 0, 1, 1, 0, "x");
          check("other vehicle types, offline and busy drivers are skipped", s.request("ana", Type.MINI, 0, 0, 1, 1, 0, "a").startsWith("T2 driver ok")); }
        { Service s = f.make(); s.addDriver("d", Type.MINI, 0, 0, 45); s.request("ana", Type.MINI, 0, 0, 1000, 0, 0, "a");
          check("the trip state machine: complete before start and a second arrive are refused",
              s.complete(1, 1000, 3).equals("BAD_STATE ACCEPTED") && s.arrive(1, 3).equals("T1 ARRIVED") && s.arrive(1, 4).equals("BAD_STATE ARRIVED")
              && s.complete(1, 1000, 4).equals("BAD_STATE ARRIVED") && s.start(1, 4).equals("T1 IN_PROGRESS")); }
        { Service s = f.make(); s.addDriver("d", Type.MINI, 0, 0, 45); s.addDriver("e", Type.MINI, 100, 0, 45);
          s.request("ana", Type.MINI, 0, 0, 0, 0, 0, "a"); s.arrive(1, 1); s.start(1, 2); String f1 = s.complete(1, 10_000, 22);        // 50 + 120 + 40 = 210
          s.request("ben", Type.MINI, 0, 0, 0, 0, 30, "b"); String c3 = s.request("cy", Type.MINI, 100, 0, 0, 0, 30, "c");         // cy: demand 2 vs supply 1 -> 150%
          s.arrive(3, 31); s.start(3, 31); String f3 = s.complete(3, 500, 33);                                                     // raw 50 + 6 + 4 = 60 -> minimum 80, then x1.5
          check("fare = base 50 + 12/km + 2/min; the minimum fare 80 applies before the surge", f1.equals("T1 COMPLETED fare 210") && c3.endsWith("surge 150%") && f3.equals("T3 COMPLETED fare 120")); }
        { Service s = f.make(); for (int i = 0; i < 2; i++) s.addDriver("d" + i, Type.MINI, 100 + i, 100, 45);                    // 2 drivers in cell (0,0)
          String a = s.request("r1", Type.MINI, 10, 10, 0, 0, 0, "1"), b = s.request("r2", Type.MINI, 10, 10, 0, 0, 0, "2");      // demand 1 vs 2, then 2 vs 1
          Service s2 = f.make(); s2.addDriver("d", Type.MINI, 100, 100, 45); String c0 = s2.request("r", Type.MINI, 10, 10, 0, 0, 0, "1"); s2.cancel(1, 0);   // 1 vs 1
          String c = s2.request("r", Type.MINI, 10, 10, 0, 0, 0, "2");                                                              // demand 2 vs supply 1: exactly 2x
          Service s3 = f.make(); s3.addDriver("d", Type.MINI, 100, 100, 45); for (int i = 0; i < 2; i++) { s3.request("r", Type.MINI, 10, 10, 0, 0, i, "x" + i); s3.cancel(i + 1, i); }
          String e = s3.request("r", Type.MINI, 10, 10, 0, 0, 2, "z"); s3.cancel(3, 2);                                           // demand 3 vs 1 -> 200
          String g = s3.request("r", Type.MINI, 10, 10, 0, 0, 12, "w");                                                             // 10 minutes later the old ones don't count
          check("surge tiers: demand <= supply 100%, <= 2x supply 150%, more 200%; requests older than 10 minutes don't count",
              a.endsWith("surge 100%") && b.endsWith("surge 150%") && c0.endsWith("surge 100%") && c.endsWith("surge 150%") && e.endsWith("surge 200%") && g.endsWith("surge 100%")); }
        { Service s = f.make(); for (int i = 0; i < 4; i++) s.addDriver("d" + i, Type.MINI, i * 10, 0, 45);
          for (int i = 0; i < 4; i++) s.request("r" + i, Type.MINI, 0, 0, 0, 0, 0, "k" + i);
          s.arrive(3, 1); s.arrive(4, 1); s.start(4, 2);
          check("cancel: free within 2 minutes, then 50; 100 after the driver waited 5 minutes; not once the ride started",
              s.cancel(1, 1).equals("T1 CANCELLED fee 0") && s.cancel(2, 2).equals("T2 CANCELLED fee 50") && s.cancel(3, 6).equals("T3 CANCELLED fee 100")
              && s.cancel(4, 6).equals("BAD_STATE IN_PROGRESS") && s.cancel(1, 9).equals("BAD_STATE CANCELLED")); }
        { Service s = f.make(); s.addDriver("d", Type.MINI, 0, 0, 45); s.request("ana", Type.MINI, 0, 0, 9000, 0, 0, "a"); s.arrive(1, 2); s.start(1, 2); s.complete(1, 9000, 20);
          check("after a trip the driver is free at the drop point", s.request("ben", Type.MINI, 9500, 0, 0, 0, 21, "b").startsWith("T2 driver d 500m")); }
        { Service s = f.make(); s.addDriver("a", Type.MINI, 100, 0, 45); s.addDriver("b", Type.MINI, 200, 0, 45);
          s.request("ana", Type.MINI, 0, 0, 1, 1, 0, "a"); String r1 = s.decline(1, 1), r2 = s.decline(1, 2);
          check("a decline re-matches to the next driver, never back to one who declined", r1.startsWith("T1 driver b") && r2.equals("NO_DRIVER (trip cancelled)") && s.decline(1, 3).equals("BAD_STATE CANCELLED")); }
        { Service s = f.make(); s.addDriver("a", Type.MINI, 100, 0, 45); s.addDriver("b", Type.MINI, 200, 0, 45);
          String x = s.request("ana", Type.MINI, 0, 0, 1, 1, 0, "same"), y = s.request("ana", Type.MINI, 0, 0, 1, 1, 0, "same");
          check("a retry with the same key returns the same trip and doesn't take a second driver", y.equals(x + " (same key)") && s.request("ben", Type.MINI, 0, 0, 1, 1, 0, "b").startsWith("T2 driver b")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random sequences of 40 operations match the slow model", ok); }
        { Service s = f.make(); for (int i = 0; i < 10; i++) s.addDriver("d" + i, Type.MINI, i * 100, 0, 45);
          ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<String>> fu = new ArrayList<>();
          for (int i = 0; i < 400; i++) { int n = i; fu.add(ex.submit(() -> s.request("r" + n, Type.MINI, 500, 0, 0, 0, 0, "t" + n))); }
          int ok = 0, none = 0; Set<String> used = new HashSet<>();
          for (Future<String> x : fu) try { String r = x.get(); if (r.startsWith("T")) { ok++; used.add(r.split(" ")[2]); } else if (r.equals("NO_DRIVER")) none++; } catch (Exception e) { }
          ex.shutdown(); check("400 riders on 8 threads, 10 drivers: exactly 10 trips, 10 different drivers, 390 NO_DRIVER", ok == 10 && used.size() == 10 && none == 390); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Service s = new Service();
        s.addDriver("ravi", Type.MINI, 1200, 900, 47); s.addDriver("meena", Type.MINI, 600, 800, 49); s.addDriver("arun", Type.SEDAN, 300, 400, 46); s.addDriver("kavya", Type.MINI, 2500, 2500, 48);
        System.out.println("demo (metres, minutes, rupees; drivers ravi (1200,900) 4.7, meena (600,800) 4.9, arun SEDAN (300,400), kavya (2500,2500) 4.8):");
        System.out.println("  ana MINI at (0,0) to (8000,0), minute 0 -> " + s.request("ana", Type.MINI, 0, 0, 8000, 0, 0, "a1") + "  (meena is 1000 m away, ravi 1500)");
        System.out.println("  ana retries with the same key        -> " + s.request("ana", Type.MINI, 0, 0, 8000, 0, 0, "a1"));
        System.out.println("  meena declines at minute 1           -> " + s.decline(1, 1));
        System.out.println("  ben MINI at (100,0), minute 1        -> " + s.request("ben", Type.MINI, 100, 0, 500, 0, 1, "b1") + "  (2 requests, 2 free drivers in the cell)");
        System.out.println("  cy MINI at (0,100), minute 2         -> " + s.request("cy", Type.MINI, 0, 100, 0, 0, 2, "c1") + "  (ravi and meena are busy; kavya is 3,466 m away)");
        System.out.println("  ravi arrives (3), starts (4)         -> " + s.arrive(1, 3) + ", " + s.start(1, 4));
        System.out.println("  ana's trip completes: 8 km, minute 24 -> " + s.complete(1, 8000, 24) + "  (50 + 96 + 40)");
        System.out.println("  ben cancels at minute 4              -> " + s.cancel(2, 4) + "  (3 minutes after the match)");
        System.out.println("  dan MINI at (7900,0), minute 25      -> " + s.request("dan", Type.MINI, 7900, 0, 0, 0, 25, "d1") + "  (ravi is at ana's drop (8000,0), which is in the next 2 km cell)");
        System.out.println("tests on the real design:");
        boolean ok = suite(Service::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("RadiusExclusive", RadiusExclusive::new); muts.put("IgnoreRating", IgnoreRating::new); muts.put("CompleteWithoutStart", CompleteWithoutStart::new); muts.put("SurgeTierOffByOne", SurgeTierOffByOne::new);
        muts.put("MinAfterSurge", MinAfterSurge::new); muts.put("FreeCancelForever", FreeCancelForever::new); muts.put("DriverStaysAtPickup", DriverStaysAtPickup::new); muts.put("DeclinerReoffered", DeclinerReoffered::new);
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
demo (metres, minutes, rupees; drivers ravi (1200,900) 4.7, meena (600,800) 4.9, arun SEDAN (300,400), kavya (2500,2500) 4.8):
  ana MINI at (0,0) to (8000,0), minute 0 -> T1 driver meena 1000m surge 100%  (meena is 1000 m away, ravi 1500)
  ana retries with the same key        -> T1 driver meena 1000m surge 100% (same key)
  meena declines at minute 1           -> T1 driver ravi 1500m surge 100%
  ben MINI at (100,0), minute 1        -> T2 driver meena 943m surge 100%  (2 requests, 2 free drivers in the cell)
  cy MINI at (0,100), minute 2         -> NO_DRIVER  (ravi and meena are busy; kavya is 3,466 m away)
  ravi arrives (3), starts (4)         -> T1 ARRIVED, T1 IN_PROGRESS
  ana's trip completes: 8 km, minute 24 -> T1 COMPLETED fare 186  (50 + 96 + 40)
  ben cancels at minute 4              -> T2 CANCELLED fee 50  (3 minutes after the match)
  dan MINI at (7900,0), minute 25      -> T3 driver ravi 100m surge 200%  (ravi is at ana's drop (8000,0), which is in the next 2 km cell)
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  RadiusExclusive: killed (1 failing tests)
  IgnoreRating: killed (1 failing tests)
  CompleteWithoutStart: killed (2 failing tests)
  SurgeTierOffByOne: killed (3 failing tests)
  MinAfterSurge: killed (2 failing tests)
  FreeCancelForever: killed (2 failing tests)
  DriverStaysAtPickup: killed (2 failing tests)
  DeclinerReoffered: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the dispatcher's cupboard.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeMap<String, Driver>` | drivers kept sorted by id, so iteration order is fixed | a `HashMap` + sorting | O(log n) |
| `Comparator.comparingLong(...).thenComparingInt(...).thenComparing(...)` | compare by distance, then by −rating, then by id | a hand-written compare | - |
| `List.sort(order())` | TimSort on the candidates | taking the minimum in one pass (the model does that) | O(k log k) |
| `switch` expression on a `String` | the state rule per action, returning a value | an `EnumMap<Action, State>` | O(1) |
| `Math.sqrt((double) d2)` | only to print the distance; decisions use the squared value | - | O(1) |
| `stream().filter(...).count()` | counts recent requests and free drivers in a cell | a loop | O(n) |
| `synchronized` methods | one monitor per service: matching and marking busy are one step | a `ReentrantLock` | cheap uncontended |
| `ExecutorService` + `Future.get()` | 8 threads run 400 requests; `get` waits for each | raw threads | - |

How many drivers each approach looks at, for 100,000 requests among 50,000 drivers in a 100 km × 100 km city (`MatchScale`):

```java
import java.util.*;

// Finding the nearest driver within 3 km among 50,000 drivers in a 100 km x 100 km city: scanning everyone vs a grid of
// 3 km cells (only the pickup's cell and its 8 neighbours can hold a driver within 3 km). Counts, not timings.
public class MatchScale {
    public static void main(String[] a) {
        Random r = new Random(32); int n = 50_000; long[] x = new long[n], y = new long[n]; int[] rating = new int[n];
        long cell = 3000; Map<Long, List<Integer>> grid = new HashMap<>();
        for (int i = 0; i < n; i++) { x[i] = r.nextInt(100_000); y[i] = r.nextInt(100_000); rating[i] = 40 + r.nextInt(11);
            grid.computeIfAbsent((x[i] / cell) * 1_000_000 + y[i] / cell, k -> new ArrayList<>()).add(i); }
        long scanLooks = 0, gridLooks = 0; int agree = 0, found = 0, Q = 100_000;
        for (int q = 0; q < Q; q++) {
            long px = r.nextInt(100_000), py = r.nextInt(100_000); int best1 = -1, best2 = -1;
            for (int i = 0; i < n; i++) { scanLooks++; best1 = better(i, best1, px, py, x, y, rating); }
            for (long cx = px / cell - 1; cx <= px / cell + 1; cx++) for (long cy = py / cell - 1; cy <= py / cell + 1; cy++)
                for (int i : grid.getOrDefault(cx * 1_000_000 + cy, List.of())) { gridLooks++; best2 = better(i, best2, px, py, x, y, rating); }
            if (best1 == best2) agree++; if (best1 >= 0) found++;
        }
        System.out.printf("%,d requests, %,d drivers: a driver within 3 km for %,d; the grid and the full scan agreed on %,d%n", Q, n, found, agree);
        System.out.printf("drivers looked at per request: full scan %,d, grid of 3 km cells %,.1f (%,.0fx fewer)%n", scanLooks / Q, (double) gridLooks / Q, (double) scanLooks / gridLooks);
    }
    static int better(int i, int b, long px, long py, long[] x, long[] y, int[] rt) {
        long d = (x[i] - px) * (x[i] - px) + (y[i] - py) * (y[i] - py); if (d > 9_000_000L) return b; if (b < 0) return i;
        long e = (x[b] - px) * (x[b] - px) + (y[b] - py) * (y[b] - py);
        return d < e || (d == e && (rt[i] > rt[b] || rt[i] == rt[b] && i < b)) ? i : b;
    }
}
```

Real output (JDK 21):

```text
100,000 requests, 50,000 drivers: a driver within 3 km for 100,000; the grid and the full scan agreed on 100,000
drivers looked at per request: full scan 50,000, grid of 3 km cells 387.4 (129x fewer)
```

- The full scan looked at **all 50,000** drivers per request; a **grid of 3 km cells** (the pickup's cell and its 8 neighbours always contain every driver within 3 km) looked at **387 on average, 129× fewer**, and both picked the same driver on all 100,000 requests.
- In this lesson's `Service` the scan is fine (a handful of drivers); a city-sized version swaps `match` for a grid or geohash index ([System Design Day 25](../system-design/day-25-proximity-service.md)), and the hooks don't change.

## 9. Dry run of the demo
> **In one line:** follow the demo, line by line.
>
> **Picture:** the dispatcher's log for one morning.

1. ana asks for a MINI at (0,0). MINI drivers: meena 1,000 m, ravi 1,500 m, kavya 3,536 m (outside 3 km). **meena** is matched. Surge: 1 request vs 3 free drivers in cell (0,0) (ravi, meena and arun the SEDAN) → **100 %**.
2. ana retries with the same key: the same trip, `(same key)`.
3. meena declines at minute 1: she's added to the trip's declined set and freed; the next nearest is **ravi** at 1,500 m; the trip's match time becomes minute 1.
4. ben asks at (100,0), minute 1: 2 requests vs 2 free drivers in the cell (meena, arun) → 100 %; meena is 943 m away.
5. cy asks at (0,100), minute 2: ravi and meena are busy and kavya is 3,466 m away → **NO_DRIVER**.
6. ravi arrives at 3 and starts at 4.
7. ana's trip completes at minute 24 after 8 km: 50 + 8 × 12 + 20 × 2 = **186** (no surge). ravi is now at (8000,0).
8. ben cancels at minute 4, 3 minutes after his match → fee **50**.
9. dan asks at (7900,0), minute 25: ravi is only **100 m** away, but at (8000,0), which is cell (4,0), while the pickup is in cell (3,0): supply there is 0, so the surge is **200 %**. A real surge system smooths across neighbouring cells (as I know it, hexagonal grids such as H3 are often used for this) to avoid exactly this edge effect.

## 10. Concurrency
> **In one line:** "find the nearest free driver, then mark them busy" must be one atomic step.
>
> **Picture:** two dispatchers with one radio: only one may send a given car.

- Every operation is `synchronized`. In the race test, **400 requests on 8 threads for 10 drivers** produced exactly **10 trips with 10 different drivers and 390 NO_DRIVER**.
- **Finer locks:** one lock per city or per grid region (requests in different cities never compete). A request near a region border needs both regions' locks, taken in a fixed order (see [Backend Day 34](../backend/day-34-java-memory-model-concurrency.md)).
- **At scale (as I know it):** drivers' states live in a fast store; the match is a conditional update ("set busy where id = d and busy = false"), and a failed update means "try the next candidate". Offers go to the driver's phone with a timeout (an unanswered offer is a decline).

## 11. Extensibility: likely follow-ups
> **In one line:** how the design grows when the interviewer adds rules.
>
> **Picture:** new pages in the dispatcher's binder.

- **Matching strategies:** nearest by straight line (here), by road ETA, batch matching every few seconds to minimise total pickup time, driver preferences: a `MatchStrategy` interface in place of `match` + `order`.
- **Pricing:** per-type rate cards, tolls, waiting-time charges, time-of-day rates: a list of `FareRule`s; surge from a separate pricing service with smoothing.
- **Pool rides:** a trip with several riders and stops; matching considers detours.
- **Scheduled rides:** a priority queue of future requests, matched some minutes before pickup.
- **Ratings:** both sides rate after completion; the rating is a running average (keep count and sum).
- **Payments:** charge on completion, cancellation fees, refunds, all idempotent ([Day 21](day-21-digital-wallet.md)).

## 12. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** complaints in the rider app's reviews.

1. Matching and marking busy in two unsynchronised steps (one driver, two trips).
2. No tie-break: nondeterministic matches, flaky tests.
3. Floating-point distances and money.
4. A state machine with booleans (`isStarted`, `isDone`) instead of one state.
5. Recomputing the surge at the end of the trip (the rider sees a different price).
6. Applying the minimum fare after the surge.
7. Charging a cancellation fee the moment a driver is matched.
8. Forgetting where the driver is after a trip.
9. Re-offering a trip to the driver who just declined.
10. No idempotency: a retry on a bad network books two cars.

## 13. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the dispatch office.

- Matching: radius boundary, type filter, offline and busy drivers, ties, nobody available?
- States: every action from every state, repeated actions, actions on unknown trips?
- Fares: the minimum, surge tiers at the boundaries, rounding, zero-distance trips?
- Surge: the window boundary, supply zero, cell borders?
- Cancels: at 1 and 2 minutes, after arrival with 4 and 5 minutes of waiting, after start?
- Declines: the next driver, nobody left, decline after arrival?
- Retries with the same key; concurrency for the last free driver?

## 14. Interview questions with answers
> **In one line:** short answers for the ride-hailing round.
>
> **Picture:** the whiteboard round.

1. **How do you find the nearest driver?** Filter available drivers of the type, compare squared distances within a radius; at scale, a grid/geohash index of driver positions.
2. **How do you avoid assigning one driver twice?** Make "pick and mark busy" atomic (a lock, or a conditional update).
3. **How do you model a trip's lifecycle?** An enum state machine; each action allowed from one state.
4. **How is the fare computed?** Base + per km + per minute, a minimum, then the surge fixed at request time; integers.
5. **How is surge decided?** Recent demand vs free supply in the pickup's area, in tiers or a smooth function, smoothed across neighbouring areas.
6. **What happens when a driver declines?** Remember the decliner for this trip and match the next one; cancel if nobody is left.
7. **How do you handle cancellations?** A fee policy based on time since the match and waiting at pickup.
8. **How do you handle retries?** Idempotency keys stored with the trip.
9. **How would you test it?** Rule tests, a slow model on random sequences, mutants, a thread race.
10. **What changes at city scale?** Spatial indexes, partitioned state per region, offers with timeouts, ETA-based matching.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the dispatch office's incident notebook.

1. **Two riders got the same driver.** Matching and marking busy weren't atomic.
2. **A rider 100 m from a driver paid 2× surge.** Cell edges: smooth surge across neighbouring cells.
3. **A driver kept getting the same trip after declining.** No per-trip declined set.
4. **Riders were charged for trips that never started.** Completion allowed from ARRIVED.
5. **A rider was charged 50 one second after booking.** No free-cancellation window.
6. **Drivers got requests from where they started their shift.** Positions not updated after trips.
7. **A flaky network created duplicate trips.** No idempotency key.
8. **Short trips at surge cost less than the minimum fare.** The minimum applied after the surge, or not at all.

## 16. Quick revision
> **In one line:** the ride-hailing core on one card.
>
> **Picture:** the sticky note on the dispatcher's radio.

- Match: available + type + within 3 km (squared, inclusive); ties: rating, then id; atomic with "busy".
- Trip: ACCEPTED → ARRIVED → IN_PROGRESS → COMPLETED, cancel from the first two; decline → next driver.
- Fare: max(80, 50 + 12/km + 2/min) × surge; surge from 10-minute demand vs free supply in a 2 km cell.
- Fees: free 2 minutes, then 50; 100 after 5 minutes of waiting.
- Idempotency keys; the driver ends at the drop point; grids for scale.
