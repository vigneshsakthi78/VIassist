# Day 35: Design a Car Rental System (branches and cars by category, bookings as half-open hour ranges with a 1-hour cleaning gap, the first free car chosen, a price with a daily cap, free cancellation 24+ hours ahead, a 2-hour pickup window and no-shows, a 1.5x late fee, no refund for early returns, moving or bumping the next booking when a car comes back late, checked against an hour-by-hour model on 2,000 random sequences, a 200-customer race on 8 threads, a live double-booking race, and 8 mutants)

**Goal:** design the core of a car rental service the way LLD rounds ask for it ("design a car rental system", "design Zoomcar/Hertz", "design a vehicle booking system"): a company has **branches**, each with **cars** of a **category** (economy, SUV); customers **reserve** a category at a branch for a range of hours and get a specific car (the **first free one**); every car needs **1 hour of cleaning** after each rental; the price is **hourly with a daily cap**; **cancellation** is free 24 or more hours ahead, else 20 %; **pickup** is allowed from the start to 2 hours after, later is a **no-show** (20 % fee, the car is freed); a **late return** costs 1.5x the hourly rate per late hour, an **early return** refunds nothing; and when a car comes back late (or isn't back when the next customer arrives), the next booking **moves to another free car of the same category, or is bumped**. Proved with 12 tests (including 2,000 random sequences against an hour-by-hour model and a 200-customer race on 8 threads) and 8 mutants.

**Run:** `java CarRentalLld.java` on JDK 21 (well under a second of work; the time varies by machine). **Practice set:** [Day 35 practice problems](day-35-practice-problems.md). Related: [Day 9 BookMyShow](day-09-bookmyshow-seat-booking.md) (holding a seat without double booking), [Day 22 meeting rooms](day-22-meeting-room-scheduler.md) (interval overlap), [Day 31 hotel reservations](day-31-hotel-reservation-system.md) (inventory per night and cancellation rules) and [Day 32 ride-hailing](day-32-ride-hailing-app.md) (assigning a vehicle now rather than later).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `BookingRace` program in §10 was run too; its counts **change every run**. Hours are whole numbers passed in, so every run of the main program is the same. The rules (1-hour cleaning, 24 hours, 20 %, 2 hours, 1.5x) are **this design's assumptions for the interview**; real rental companies each have their own (as I know it, many charge a full extra day after a short grace period, and many keep a booking on a category, not a car, until pickup).

**One thing learned while building it:** unlike Day 34, the random test **alone** caught all 8 mutants: from 219 of 2,000 sequences (`ClosedRanges`) up to all 2,000 (`NoDailyCap`). The reason is that every rule here sits on the path of ordinary operations: almost every booking is longer than a few hours (so the cap matters), and the random times are drawn near the rule boundaries (cancel 20–27 hours before the start, pick up from 1 hour early to 3 hours late, return from 6 hours early to 9 hours late). Choosing where random inputs land is half of random testing.

---

## 1. Words you need today
> **In one line:** the vocabulary of a rental desk.
>
> **Picture:** the counter at an airport rental office, with a board of car keys on hooks and a big wall calendar.

| Word | Meaning |
|---|---|
| Branch | a pickup location; cars belong to one branch here |
| Category | a kind of car with its prices (economy 100 an hour or 1,500 a day; SUV 200 or 3,000) |
| Booking (rental) | a customer, a branch, a category, a start and an end hour, a price and the car assigned |
| Half-open range `[start, end)` | includes the start hour, excludes the end hour; 10–20 and 20–30 don't overlap |
| Cleaning gap | 1 hour after each rental when the car can't be booked: 10–20 blocks the car until 21 |
| Daily cap | each 24-hour block costs at most the daily price |
| No-show | the customer didn't pick up within 2 hours of the start; the car is released |
| Late fee | extra hours after the end, at 1.5x the hourly price |
| Bumped | a booking that lost its car and no other car of its category was free |
| Status | `RESERVED`, `PICKED_UP`, `RETURNED`, `CANCELLED`, `NO_SHOW`, `BUMPED` |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the rules printed on the back of the rental agreement.

**Functional:**
- Branches have cars; each car has a category with an hourly and a daily price.
- Reserve a category at a branch for `[start, end)` (1 to 720 hours); assign the first free car; `SOLD_OUT` if none.
- A car is busy for each booking plus 1 hour of cleaning.
- Price: full days at the daily price, the remaining hours at the hourly price but never more than one day.
- Cancel: free when made 24 or more hours before the start, else 20 % of the price; only before pickup.
- Pickup: from the start to start + 2; earlier is `TOO_EARLY`, later is a no-show (20 % fee).
- Return: late hours cost 1.5x the hourly price; early returns pay the full booking but free the car sooner.
- A late return (or a car not back at pickup time) moves the affected booking to another free car of the same category at the branch, or bumps it.

**Non-functional:** a car is never given to two overlapping bookings, even with many customers booking at once; the same calls always give the same answers (no hidden clock).

**Out of scope (say so):** payments and deposits, one-way rentals between branches, insurance and extras, driver checks, damage and fuel, loyalty, dynamic prices, a search across many branches.

## 3. Entities and responsibilities
> **In one line:** a service owning categories, cars and bookings, with each rule as an overridable hook.
>
> **Picture:** the key board, the wall calendar and the price card.

| Class | Responsibility |
|---|---|
| `Service` | the operations; categories by name; cars in the order they were added; bookings by id; the rule hooks |
| `Category` (record) | name, hourly price, daily price |
| `Car` | id, branch, category |
| `Rental` | id, customer, branch, category, start, end, price, the car (can change), status, pickup and return hours |
| `Status` (enum) | the six states |
| rule hooks (`gap`, `overlaps`, `price`, `freeCancel`, `lateRate`, `charge`, `reassignWhenBlocked`, `pickupWindow`) | one rule each, so a variant (or a mutant) changes exactly one |

## 4. Class diagram
> **In one line:** one service, three collections, two small classes, a record and an enum.
>
> **Picture:** keys, calendar entries and the price card.

```text
Service
 │ cats: LinkedHashMap<name, Category>   cars: ArrayList<Car> (first added = first chosen)   rentals: TreeMap<id, Rental>
 │ hooks: gap · overlaps · price · freeCancel · lateRate · charge · reassignWhenBlocked · pickupWindow
 ├── record Category(name, hourly, daily)
 ├── Car(id, branch, cat)
 ├── Rental(id, customer, branch, cat, start, end, price, car, status, pickedAt, returnedAt)
 └── enum Status { RESERVED, PICKED_UP, RETURNED, CANCELLED, NO_SHOW, BUMPED }
```

One booking's life:

```text
              pickup in [start, start+2]            giveBack(t)
 RESERVED ─────────────────────────────► PICKED_UP ─────────────► RETURNED
   │  │  │
   │  │  └── pickup after start+2 ───────────────────────────────► NO_SHOW   (fee 20 %)
   │  └───── cancel ─────────────────────────────────────────────► CANCELLED (fee 0 or 20 %)
   └──────── its car is late and no other car is free ───────────► BUMPED
```

How long a booking keeps its car busy: `RESERVED` and `PICKED_UP` until `end + 1`, `RETURNED` until `returnedAt + 1`, the other three not at all.

## 5. APIs
> **In one line:** seven calls.
>
> **Picture:** the buttons on the desk clerk's screen.

```text
void   category(String name, long hourly, long daily)        void car(String id, String branch, String category)
String reserve(String customer, String branch, String category, long start, long end)   // "R1 car=E1 price=1000" / SOLD_OUT / errors
String cancel(int id, long hour)                              // "CANCELLED fee=300" / NOT_ACTIVE / NO_SUCH
String pickup(int id, long hour)                              // "PICKED_UP car=E2" / TOO_EARLY / "NO_SHOW fee=N" / BUMPED
String giveBack(int id, long hour)                            // "RETURNED total=1450 R2->E2 R6 BUMPED"
String status(int id)                                         // "RESERVED E1"
```

`giveBack` is the return call (`return` is a Java keyword).

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines on the price card.

1. **The cleaning gap:** a booking blocks its car until `end + 1` (mutant `NoGap` lets the next customer start at the very hour the car comes back).
2. **Half-open ranges:** the busy range is `[start, end + gap)`, so a booking can start exactly at `end + 1` (mutant `ClosedRanges` treats touching ranges as overlapping and wastes an hour of every car). Both 1 and 2 are tested on both sides: 20 is refused, 21 accepted.
3. **The daily cap:** `days × daily + min(rest × hourly, daily)` (mutant `NoDailyCap` charges 2,000 for 20 hours instead of 1,500).
4. **Free cancellation at exactly 24 hours ahead** (mutant `CancelStrict` charges at exactly 24). Say which side the boundary is on.
5. **Late hours at 1.5x** (mutant `LateFeeFlat` charges the normal rate, so returning late becomes a cheap extension).
6. **No refund for early returns** (mutant `EarlyRefund` charges only the hours used). The car is still freed early: the booking's busy range shrinks to `returnedAt + 1`.
7. **A late car moves the next booking** (mutant `NoReassign` leaves it on a car that isn't there). The check runs at two moments: when the late car is returned (bookings its new busy range now overlaps) and when the next customer arrives while the car is still out.
8. **The pickup window** of 2 hours (mutant `PickupAnyTime` keeps a car waiting forever for a customer who never comes).

Two more choices worth saying aloud: the **specific car is chosen at booking time** (the first free one in the order cars were added), which keeps the overlap check simple and makes the output predictable; real systems often book only the category and pick the car at pickup (§11). And **fees are whole numbers** (`price / 5` rounds down), stated once so nobody argues about paise.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working rental desk.

```java
import java.util.*; import java.util.concurrent.*;

// A car rental system: branches with cars by category, bookings as half-open hour ranges [start, end) plus a 1-hour
// cleaning gap, a price with a daily cap, free cancellation 24+ hours before the start (else 20 %), a 2-hour pickup
// window (later is a no-show, fee 20 %), a late fee at 1.5x the hourly rate, no refund for early returns, and the next
// booking on a car that comes back late (or isn't back at pickup time) moved to another free car, or bumped.
// Hours are whole numbers passed in, so every run is the same. Rules are this design's assumptions, not any company's.
public class CarRentalLld {
    enum Status { RESERVED, PICKED_UP, RETURNED, CANCELLED, NO_SHOW, BUMPED }
    record Category(String name, long hourly, long daily) {}
    static final class Car { final String id, branch; final Category cat; Car(String id, String branch, Category cat) { this.id = id; this.branch = branch; this.cat = cat; } }
    static final class Rental { final int id; final String customer, branch; final Category cat; final long start, end, price; Car car; Status status = Status.RESERVED; long pickedAt = -1, returnedAt = -1;
        Rental(int id, String customer, String branch, Category cat, long start, long end, long price, Car car) { this.id = id; this.customer = customer; this.branch = branch; this.cat = cat; this.start = start; this.end = end; this.price = price; this.car = car; } }

    static class Service {
        static final long MAX_HOURS = 720;
        final Map<String, Category> cats = new LinkedHashMap<>(); final List<Car> cars = new ArrayList<>(); final Map<Integer, Rental> rentals = new TreeMap<>(); int next = 1;

        // ----- hooks (each mutant overrides one) -----
        long gap() { return 1; }                                                                  // cleaning hours after every rental
        boolean overlaps(long aS, long aE, long bS, long bE) { return aS < bE && bS < aE; }        // half-open: touching ranges don't overlap
        long price(Category c, long hours) { long days = hours / 24, rest = hours % 24; return days * c.daily() + Math.min(rest * c.hourly(), c.daily()); }
        boolean freeCancel(long start, long t) { return start - t >= 24; }                         // exactly 24 hours before is still free
        long lateRate(Category c) { return c.hourly() * 3 / 2; }
        long charge(Rental r, long t) { return r.price; }                                         // early return: the booked price, no refund
        boolean reassignWhenBlocked() { return true; }
        long pickupWindow() { return 2; }                                                         // pickup allowed from start to start + 2

        long blockEnd(Rental r) { return switch (r.status) { case RESERVED, PICKED_UP -> r.end + gap(); case RETURNED -> r.returnedAt + gap(); default -> Long.MIN_VALUE; }; }
        boolean free(Car c, long s, long e, Rental ignore) {
            for (Rental r : rentals.values()) if (r != ignore && r.car == c && overlaps(s, e + gap(), r.start, blockEnd(r))) return false;
            return true;
        }
        boolean out(Car c, Rental ignore) { for (Rental r : rentals.values()) if (r != ignore && r.car == c && r.status == Status.PICKED_UP) return true; return false; }
        boolean move(Rental r) {                                                                  // to the first other free car of the same kind, else bumped
            for (Car c : cars) if (c != r.car && c.branch.equals(r.branch) && c.cat == r.cat && free(c, r.start, r.end, r)) { r.car = c; return true; }
            r.status = Status.BUMPED; return false;
        }

        synchronized void category(String name, long hourly, long daily) { cats.put(name, new Category(name, hourly, daily)); }
        synchronized void car(String id, String branch, String cat) { cars.add(new Car(id, branch, cats.get(cat))); }
        synchronized String reserve(String customer, String branch, String catName, long s, long e) {
            Category cat = cats.get(catName);
            if (cat == null || cars.stream().noneMatch(c -> c.branch.equals(branch) && c.cat == cat)) return "NO_SUCH";
            if (s < 0 || e <= s) return "BAD_TIME";
            if (e - s > MAX_HOURS) return "TOO_LONG";
            for (Car c : cars) if (c.branch.equals(branch) && c.cat == cat && free(c, s, e, null)) {
                Rental r = new Rental(next++, customer, branch, cat, s, e, price(cat, e - s), c); rentals.put(r.id, r);
                return "R" + r.id + " car=" + c.id + " price=" + r.price;
            }
            return "SOLD_OUT";
        }
        synchronized String cancel(int id, long t) {
            Rental r = rentals.get(id); if (r == null) return "NO_SUCH";
            if (r.status != Status.RESERVED) return "NOT_ACTIVE";
            r.status = Status.CANCELLED; return "CANCELLED fee=" + (freeCancel(r.start, t) ? 0 : r.price / 5);
        }
        synchronized String pickup(int id, long t) {
            Rental r = rentals.get(id); if (r == null) return "NO_SUCH";
            if (r.status != Status.RESERVED) return "NOT_ACTIVE";
            if (t < r.start) return "TOO_EARLY";
            if (t > r.start + pickupWindow()) { r.status = Status.NO_SHOW; return "NO_SHOW fee=" + r.price / 5; }
            if (out(r.car, r) && reassignWhenBlocked() && !move(r)) return "BUMPED";              // the previous renter hasn't brought it back
            r.status = Status.PICKED_UP; r.pickedAt = t; return "PICKED_UP car=" + r.car.id;
        }
        synchronized String giveBack(int id, long t) {
            Rental r = rentals.get(id); if (r == null) return "NO_SUCH";
            if (r.status != Status.PICKED_UP) return "NOT_ACTIVE";
            if (t < r.pickedAt) return "BAD_TIME";
            long late = Math.max(0, t - r.end), total = charge(r, t) + late * lateRate(r.cat);
            r.status = Status.RETURNED; r.returnedAt = t;
            StringBuilder b = new StringBuilder("RETURNED total=" + total);
            if (reassignWhenBlocked()) for (Rental o : rentals.values())                          // bookings this late return now blocks
                if (o.car == r.car && o.status == Status.RESERVED && !free(o.car, o.start, o.end, o)) b.append(move(o) ? " R" + o.id + "->" + o.car.id : " R" + o.id + " BUMPED");
            return b.toString();
        }
        synchronized String status(int id) { Rental r = rentals.get(id); return r == null ? "NO_SUCH" : r.status + " " + r.car.id; }
    }

    // ---------- the slow model: an hour-by-hour occupancy check, every rule written again ----------
    static final class Model {
        final List<String[]> cars = new ArrayList<>();                                            // {id, branch, cat}
        final Map<String, long[]> rates = new HashMap<>();                                        // cat -> {hourly, daily}
        final List<Object[]> rs = new ArrayList<>();                                              // {branch, cat, start, end, price, car[], status[], picked[], returned[]}
        void category(String n, long h, long d) { rates.put(n, new long[]{h, d}); }
        void car(String id, String b, String c) { cars.add(new String[]{id, b, c}); }
        long price(String cat, long hours) {                                                      // add hour by hour, capping each 24-hour chunk
            long[] rt = rates.get(cat); long total = 0, chunk = 0; int n = 0;
            for (long h = 0; h < hours; h++) { chunk += rt[0]; n++; if (n == 24 || h == hours - 1) { total += Math.min(chunk, rt[1]); chunk = 0; n = 0; } }
            return total;
        }
        Object[] g(int id) { return id >= 1 && id <= rs.size() ? rs.get(id - 1) : null; }
        static String st(Object[] r) { return ((String[]) r[6])[0]; }
        Set<Long> busy(int car, Object[] ignore) {                                                // every hour the car is taken, cleaning included
            Set<Long> hs = new HashSet<>();
            for (Object[] r : rs) {
                if (r == ignore || ((int[]) r[5])[0] != car) continue;
                long until = switch (st(r)) { case "RESERVED", "PICKED_UP" -> (long) r[3]; case "RETURNED" -> ((long[]) r[8])[0]; default -> -1; };
                for (long h = (long) r[2]; h <= until; h++) hs.add(h);
            }
            return hs;
        }
        boolean freeFor(int car, long s, long e, Object[] ignore) { Set<Long> b = busy(car, ignore); for (long h = s; h <= e; h++) if (b.contains(h)) return false; return true; }
        String reserve(String cust, String b, String cat, long s, long e) {
            boolean any = false; for (String[] c : cars) if (c[1].equals(b) && c[2].equals(cat)) any = true;
            if (!any) return "NO_SUCH"; if (s < 0 || e <= s) return "BAD_TIME"; if (e - s > 720) return "TOO_LONG";
            for (int i = 0; i < cars.size(); i++) { String[] c = cars.get(i); if (c[1].equals(b) && c[2].equals(cat) && freeFor(i, s, e, null)) {
                long p = price(cat, e - s); rs.add(new Object[]{b, cat, s, e, p, new int[]{i}, new String[]{"RESERVED"}, new long[]{-1}, new long[]{-1}}); return "R" + rs.size() + " car=" + c[0] + " price=" + p; } }
            return "SOLD_OUT";
        }
        String cancel(int id, long t) { Object[] r = g(id); if (r == null) return "NO_SUCH"; if (!st(r).equals("RESERVED")) return "NOT_ACTIVE";
            ((String[]) r[6])[0] = "CANCELLED"; return "CANCELLED fee=" + ((long) r[2] - t < 24 ? (long) r[4] / 5 : 0); }
        boolean moveIt(Object[] r) {
            int cur = ((int[]) r[5])[0];
            for (int i = 0; i < cars.size(); i++) if (i != cur && cars.get(i)[1].equals(r[0]) && cars.get(i)[2].equals(r[1]) && freeFor(i, (long) r[2], (long) r[3], r)) { ((int[]) r[5])[0] = i; return true; }
            ((String[]) r[6])[0] = "BUMPED"; return false;
        }
        String pickup(int id, long t) {
            Object[] r = g(id); if (r == null) return "NO_SUCH"; if (!st(r).equals("RESERVED")) return "NOT_ACTIVE";
            long s = (long) r[2]; if (t < s) return "TOO_EARLY";
            if (t - s >= 3) { ((String[]) r[6])[0] = "NO_SHOW"; return "NO_SHOW fee=" + (long) r[4] / 5; }
            boolean out = false; for (Object[] o : rs) if (o != r && ((int[]) o[5])[0] == ((int[]) r[5])[0] && st(o).equals("PICKED_UP")) out = true;
            if (out && !moveIt(r)) return "BUMPED";
            ((String[]) r[6])[0] = "PICKED_UP"; ((long[]) r[7])[0] = t; return "PICKED_UP car=" + cars.get(((int[]) r[5])[0])[0];
        }
        String giveBack(int id, long t) {
            Object[] r = g(id); if (r == null) return "NO_SUCH"; if (!st(r).equals("PICKED_UP")) return "NOT_ACTIVE"; if (t < ((long[]) r[7])[0]) return "BAD_TIME";
            long late = t > (long) r[3] ? t - (long) r[3] : 0, total = (long) r[4] + late * (rates.get((String) r[1])[0] * 3 / 2);
            ((String[]) r[6])[0] = "RETURNED"; ((long[]) r[8])[0] = t; StringBuilder b = new StringBuilder("RETURNED total=" + total);
            int car = ((int[]) r[5])[0];
            for (Object[] o : rs) if (((int[]) o[5])[0] == car && st(o).equals("RESERVED") && !freeFor(car, (long) o[2], (long) o[3], o))
                b.append(moveIt(o) ? " R" + (rs.indexOf(o) + 1) + "->" + cars.get(((int[]) o[5])[0])[0] : " R" + (rs.indexOf(o) + 1) + " BUMPED");
            return b.toString();
        }
        String status(int id) { Object[] r = g(id); return r == null ? "NO_SUCH" : st(r) + " " + cars.get(((int[]) r[5])[0])[0]; }
    }

    // ---------- mutants: each breaks one rule ----------
    static class NoGap extends Service { long gap() { return 0; } }
    static class ClosedRanges extends Service { boolean overlaps(long aS, long aE, long bS, long bE) { return aS <= bE && bS <= aE; } }
    static class NoDailyCap extends Service { long price(Category c, long hours) { return hours * c.hourly(); } }
    static class CancelStrict extends Service { boolean freeCancel(long start, long t) { return start - t > 24; } }
    static class LateFeeFlat extends Service { long lateRate(Category c) { return c.hourly(); } }
    static class EarlyRefund extends Service { long charge(Rental r, long t) { return t < r.end ? price(r.cat, Math.max(0, t - r.start)) : r.price; } }
    static class NoReassign extends Service { boolean reassignWhenBlocked() { return false; } }
    static class PickupAnyTime extends Service { long pickupWindow() { return Long.MAX_VALUE / 4; } }

    interface Factory { Service make(); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }

    static Service fleet(Factory f) {                                                             // BLR: E1, E2 economy and S1 SUV; MAA: E3
        Service s = f.make(); s.category("ECONOMY", 100, 1500); s.category("SUV", 200, 3000);
        s.car("E1", "BLR", "ECONOMY"); s.car("E2", "BLR", "ECONOMY"); s.car("S1", "BLR", "SUV"); s.car("E3", "MAA", "ECONOMY"); return s;
    }
    static Model modelFleet() { Model m = new Model(); m.category("ECONOMY", 100, 1500); m.category("SUV", 200, 3000);
        m.car("E1", "BLR", "ECONOMY"); m.car("E2", "BLR", "ECONOMY"); m.car("S1", "BLR", "SUV"); m.car("E3", "MAA", "ECONOMY"); return m; }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Service s = fleet(f); Model m = modelFleet(); String[] br = {"BLR", "MAA", "DEL"}, ct = {"ECONOMY", "SUV"};
        for (int op = 0; op < 40; op++) {
            int k = r.nextInt(10), id = 1 + r.nextInt(m.rs.size() + 1); String a, b;
            if (k < 4) { String bb = br[r.nextInt(10) == 0 ? 2 : r.nextInt(2)], cc = ct[r.nextInt(3) == 0 ? 1 : 0]; long st = r.nextInt(120), len = r.nextInt(12) == 0 ? 715 + r.nextInt(10) : r.nextInt(15) == 0 ? -r.nextInt(2) : 1 + r.nextInt(50);
                a = s.reserve("c" + op, bb, cc, st, st + len); b = m.reserve("c" + op, bb, cc, st, st + len); }
            else if (k < 5) { Object[] x = m.g(id); long t = (x == null ? 50 : (long) x[2]) - 20 - r.nextInt(8); a = s.cancel(id, t); b = m.cancel(id, t); }
            else if (k < 8) { Object[] x = m.g(id); long t = (x == null ? 50 : (long) x[2]) - 1 + r.nextInt(5); a = s.pickup(id, t); b = m.pickup(id, t); }
            else { Object[] x = m.g(id); long t = (x == null ? 50 : (long) x[3]) - 6 + r.nextInt(16); a = s.giveBack(id, t); b = m.giveBack(id, t); }
            if (!a.equals(b)) return false;
        }
        for (int i = 1; i <= m.rs.size(); i++) if (!s.status(i).equals(m.status(i))) return false;
        return true;
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int p0 = passed, f0 = failed;
        { Service s = fleet(f);
          check("the first free car of the kind is chosen; the branch sells out; SUVs are separate", s.reserve("a", "BLR", "ECONOMY", 10, 20).equals("R1 car=E1 price=1000") && s.reserve("b", "BLR", "ECONOMY", 12, 15).equals("R2 car=E2 price=300")
              && s.reserve("c", "BLR", "ECONOMY", 14, 16).equals("SOLD_OUT") && s.reserve("d", "BLR", "SUV", 14, 16).equals("R3 car=S1 price=400")); }
        { Service s = fleet(f); s.reserve("a", "MAA", "ECONOMY", 10, 20);
          check("a 1-hour cleaning gap: the next booking can start at 21, not 20", s.reserve("b", "MAA", "ECONOMY", 20, 30).equals("SOLD_OUT") && s.reserve("c", "MAA", "ECONOMY", 21, 30).startsWith("R2 car=E3")
              && s.reserve("d", "MAA", "ECONOMY", 0, 9).startsWith("R3 car=E3")); }
        { Service s = fleet(f);
          check("price: 100 an hour, at most 1,500 per 24-hour block", s.price(s.cats.get("ECONOMY"), 10) == 1000 && s.price(s.cats.get("ECONOMY"), 20) == 1500 && s.price(s.cats.get("ECONOMY"), 30) == 2100
              && s.price(s.cats.get("ECONOMY"), 48) == 3000 && s.reserve("a", "BLR", "SUV", 0, 26).equals("R1 car=S1 price=3400")); }
        { Service s = fleet(f);
          check("bad requests: empty range, more than 720 hours, unknown branch or kind", s.reserve("a", "BLR", "ECONOMY", 5, 5).equals("BAD_TIME") && s.reserve("a", "BLR", "ECONOMY", 0, 721).equals("TOO_LONG")
              && s.reserve("a", "BLR", "ECONOMY", 0, 720).equals("R1 car=E1 price=45000") && s.reserve("a", "DEL", "ECONOMY", 0, 5).equals("NO_SUCH") && s.reserve("a", "MAA", "SUV", 0, 5).equals("NO_SUCH")); }
        { Service s = fleet(f); s.reserve("a", "MAA", "ECONOMY", 50, 60); s.reserve("b", "BLR", "SUV", 50, 60);
          check("cancel: free at exactly 24 hours before, 20 % after that; a cancelled car is free again", s.cancel(1, 26).equals("CANCELLED fee=0") && s.cancel(2, 27).equals("CANCELLED fee=400")
              && s.cancel(1, 27).equals("NOT_ACTIVE") && s.reserve("c", "MAA", "ECONOMY", 50, 60).startsWith("R3 car=E3")); }
        { Service s = fleet(f); s.reserve("a", "MAA", "ECONOMY", 10, 20); s.reserve("b", "BLR", "ECONOMY", 10, 20);
          check("pickup from the start to start + 2; later is a no-show with a 20 % fee and frees the car", s.pickup(1, 9).equals("TOO_EARLY") && s.pickup(1, 12).equals("PICKED_UP car=E3")
              && s.pickup(2, 13).equals("NO_SHOW fee=200") && s.reserve("c", "BLR", "ECONOMY", 10, 20).startsWith("R3 car=E1")); }
        { Service s = fleet(f); s.reserve("a", "BLR", "SUV", 0, 10); s.pickup(1, 0);
          check("late return: 1.5x the hourly rate for each late hour", s.giveBack(1, 13).equals("RETURNED total=" + (2000 + 3 * 300))); }
        { Service s = fleet(f); s.reserve("a", "MAA", "ECONOMY", 0, 10); s.pickup(1, 0);
          check("early return: no refund, but the car is free one hour later", s.giveBack(1, 4).equals("RETURNED total=1000") && s.reserve("b", "MAA", "ECONOMY", 5, 8).startsWith("R2 car=E3")); }
        { Service s = fleet(f); s.reserve("a", "BLR", "ECONOMY", 0, 10); s.reserve("b", "BLR", "ECONOMY", 11, 20); s.reserve("x", "BLR", "ECONOMY", 0, 8);
          s.reserve("m", "MAA", "ECONOMY", 0, 10); s.reserve("n", "MAA", "ECONOMY", 11, 20); s.pickup(1, 0); s.pickup(4, 0);
          check("a late return moves the next booking to another free car, or bumps it", s.status(2).equals("RESERVED E1") && s.giveBack(1, 12).equals("RETURNED total=1300 R2->E2")
              && s.giveBack(4, 15).equals("RETURNED total=1750 R5 BUMPED") && s.pickup(5, 11).equals("NOT_ACTIVE")); }
        { Service s = fleet(f); s.reserve("a", "BLR", "ECONOMY", 0, 10); s.reserve("b", "BLR", "ECONOMY", 11, 20); s.reserve("m", "MAA", "ECONOMY", 0, 10); s.reserve("n", "MAA", "ECONOMY", 11, 20); s.pickup(1, 0); s.pickup(3, 0);
          check("pickup while the car is still out: another car if one is free, else bumped", s.pickup(2, 11).equals("PICKED_UP car=E2") && s.pickup(4, 11).equals("BUMPED")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random sequences of 40 operations match the slow model", ok); }
        { Service s = f.make(); s.category("ECONOMY", 100, 1500); for (int i = 1; i <= 5; i++) s.car("H" + i, "HYD", "ECONOMY");
          ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<String>> fu = new ArrayList<>();
          for (int i = 0; i < 200; i++) { int n = i; fu.add(ex.submit(() -> s.reserve("c" + n, "HYD", "ECONOMY", 100, 110))); }
          Set<String> carsTaken = new HashSet<>(); int ok = 0; for (Future<String> x : fu) try { String v = x.get(); if (v.startsWith("R")) { ok++; carsTaken.add(v.split(" ")[1]); } } catch (Exception e) { }
          ex.shutdown(); check("200 customers book the same 10 hours on 8 threads: exactly 5 bookings, on 5 different cars", ok == 5 && carsTaken.size() == 5); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Service s = fleet(Service::new);
        System.out.println("demo (BLR: E1, E2 economy at 100/h or 1,500/day, S1 SUV at 200/h or 3,000/day; MAA: E3 economy; hours are whole numbers):");
        System.out.println("  asha books BLR economy 10-20         -> " + s.reserve("asha", "BLR", "ECONOMY", 10, 20));
        System.out.println("  bala books BLR economy 23-40         -> " + s.reserve("bala", "BLR", "ECONOMY", 23, 40) + "  (17 h: capped at one day)");
        System.out.println("  chen books BLR economy 15-30         -> " + s.reserve("chen", "BLR", "ECONOMY", 15, 30));
        System.out.println("  dia books BLR economy 16-19          -> " + s.reserve("dia", "BLR", "ECONOMY", 16, 19) + "  (E1 is asha's until 21 with cleaning, E2 is chen's)");
        System.out.println("  eli books BLR SUV 0-30               -> " + s.reserve("eli", "BLR", "SUV", 0, 30) + "  (one day + 6 h x 200)");
        System.out.println("  chen cancels at hour 2               -> " + s.cancel(3, 2) + "  (13 hours before: 20 % of 1,500)");
        System.out.println("  dia tries again 16-19                -> " + s.reserve("dia", "BLR", "ECONOMY", 16, 19));
        System.out.println("  eli picks up at hour 4               -> " + s.pickup(4, 4) + "  (window was 0-2: no-show, 20 % of 4,200)");
        System.out.println("  asha picks up at 9, then at 11       -> " + s.pickup(1, 9) + ", " + s.pickup(1, 11));
        System.out.println("  dia picks up at 16, returns at 19    -> " + s.pickup(5, 16) + ", " + s.giveBack(5, 19));
        System.out.println("  asha returns at 23 (3 hours late)    -> " + s.giveBack(1, 23) + "  (E1 is clean at 24; bala starts at 23)");
        System.out.println("  bala picks up at 23                  -> " + s.pickup(2, 23));
        System.out.println("  meanwhile in MAA: gita books 0-10    -> " + s.reserve("gita", "MAA", "ECONOMY", 0, 10) + ", picks up at 0: " + s.pickup(6, 0));
        System.out.println("  fay books MAA 11-20                  -> " + s.reserve("fay", "MAA", "ECONOMY", 11, 20));
        System.out.println("  fay comes at 11; E3 is still out     -> " + s.pickup(7, 11) + "  (no other economy car in MAA)");
        System.out.println("tests on the real design:");
        boolean ok = suite(Service::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("NoGap", NoGap::new); muts.put("ClosedRanges", ClosedRanges::new); muts.put("NoDailyCap", NoDailyCap::new); muts.put("CancelStrict", CancelStrict::new);
        muts.put("LateFeeFlat", LateFeeFlat::new); muts.put("EarlyRefund", EarlyRefund::new); muts.put("NoReassign", NoReassign::new); muts.put("PickupAnyTime", PickupAnyTime::new);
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
demo (BLR: E1, E2 economy at 100/h or 1,500/day, S1 SUV at 200/h or 3,000/day; MAA: E3 economy; hours are whole numbers):
  asha books BLR economy 10-20         -> R1 car=E1 price=1000
  bala books BLR economy 23-40         -> R2 car=E1 price=1500  (17 h: capped at one day)
  chen books BLR economy 15-30         -> R3 car=E2 price=1500
  dia books BLR economy 16-19          -> SOLD_OUT  (E1 is asha's until 21 with cleaning, E2 is chen's)
  eli books BLR SUV 0-30               -> R4 car=S1 price=4200  (one day + 6 h x 200)
  chen cancels at hour 2               -> CANCELLED fee=300  (13 hours before: 20 % of 1,500)
  dia tries again 16-19                -> R5 car=E2 price=300
  eli picks up at hour 4               -> NO_SHOW fee=840  (window was 0-2: no-show, 20 % of 4,200)
  asha picks up at 9, then at 11       -> TOO_EARLY, PICKED_UP car=E1
  dia picks up at 16, returns at 19    -> PICKED_UP car=E2, RETURNED total=300
  asha returns at 23 (3 hours late)    -> RETURNED total=1450 R2->E2  (E1 is clean at 24; bala starts at 23)
  bala picks up at 23                  -> PICKED_UP car=E2
  meanwhile in MAA: gita books 0-10    -> R6 car=E3 price=1000, picks up at 0: PICKED_UP car=E3
  fay books MAA 11-20                  -> R7 car=E3 price=900
  fay comes at 11; E3 is still out     -> BUMPED  (no other economy car in MAA)
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  NoGap: killed (2 failing tests)
  ClosedRanges: killed (5 failing tests)
  NoDailyCap: killed (3 failing tests)
  CancelStrict: killed (2 failing tests)
  LateFeeFlat: killed (3 failing tests)
  EarlyRefund: killed (2 failing tests)
  NoReassign: killed (3 failing tests)
  PickupAnyTime: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the key cabinet.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `ArrayList<Car>` scanned in order | the first free car in insertion order wins | a `TreeMap` by car id; a free-list per category | O(cars) per booking here |
| `TreeMap<Integer, Rental>` | red-black tree: bookings in id order, so moves happen oldest booking first | a `HashMap` plus sorting when order matters | O(log n) |
| `free(car, s, e)` scanning all bookings | checks every booking of the car for overlap | an interval tree or a `TreeMap<start, Rental>` per car (check only the neighbours) | O(bookings) here; O(log n) with a sorted map per car |
| `record Category(...)` | final fields, constructor, `equals`/`hashCode`/`toString` generated | a hand-written value class | - |
| `switch` expression over an `enum` | returns a value per case; the compiler checks every case is covered when there is no `default` (here there is one) | `if`/`else` chains | O(1) |
| `Stream.noneMatch` | stops at the first match | a loop with `break` | O(cars) |
| `synchronized` methods | one thread at a time in the service: check-free-then-book is atomic | a lock per branch or per car; a database transaction | uncontended: cheap |
| `ConcurrentHashMap.putIfAbsent` (§10) | checks and inserts under the bin's lock in one step | `synchronized` check + put | O(1) average |
| `Collections.synchronizedList` (§10) | wraps each call in a lock on the list; **not** a sequence of calls | a `synchronized (list) { ... }` block around the whole check-then-add | O(n) for `contains` |
| `CountDownLatch` (§10) | threads wait at `await()` until the count reaches 0, so they start together | a barrier | - |

## 9. Dry run of the demo
> **In one line:** follow the wall calendar through the demo, call by call.
>
> **Picture:** sticky notes moving between key hooks.

| Step | Call | What happens | E1 | E2 | S1 |
|---|---|---|---|---|---|
| 1 | asha 10–20 | E1 is free: R1, 10 h = 1,000 | asha 10–21 | | |
| 2 | bala 23–40 | E1 is free from 21: R2, 17 h = 1,700, capped at 1,500 | + bala 23–41 | | |
| 3 | chen 15–30 | E1 busy (asha), E2 free: R3, 15 h = 1,500 (capped) | | chen 15–31 | |
| 4 | dia 16–19 | E1 busy until 21, E2 busy (chen) → `SOLD_OUT` | | | |
| 5 | eli SUV 0–30 | 3,000 + 6 × 200 = 4,200 | | | eli 0–31 |
| 6 | chen cancels at 2 | 15 − 2 = 13 < 24 → 20 % of 1,500 = 300; E2 free | | (free) | |
| 7 | dia 16–19 again | E2 free now: R5, 300 | | dia 16–20 | |
| 8 | eli picks up at 4 | 4 > 0 + 2 → `NO_SHOW`, 20 % of 4,200 = 840; S1 free | | | (free) |
| 9 | asha picks up at 9, at 11 | 9 < 10 → `TOO_EARLY`; 11 is inside 10–12 | asha out | | |
| 10 | dia picks up at 16, returns at 19 | on time: total 300; E2 busy until 20 | | dia 16–20 | |
| 11 | asha returns at 23 | 3 late × 150 = 450 → 1,450; E1 busy until 24, so bala (23–40) must move: E2 is free from 20 → `R2->E2` | asha 10–24 | bala 23–41 | |
| 12 | bala picks up at 23 | E2 isn't out → `PICKED_UP car=E2` | | bala out | |
| 13 | MAA: gita 0–10, picked up at 0; fay 11–20 | fay's booking is on E3, after gita plus cleaning | | | |
| 14 | fay comes at 11 | E3 is still out (gita hasn't returned), no other economy car in MAA → `BUMPED` | | | |

## 10. Concurrency: two customers, one car
> **In one line:** "is the car free? then book it" must be one atomic step.
>
> **Picture:** two clerks look at the same empty line on the wall calendar at the same moment, and both write a name on it.

```java
import java.util.*; import java.util.concurrent.*;

// Two ways to book a car's hours from 8 threads at once. Each thread tries to book every one of 2,000 one-hour slots.
// 1) "check, then add" on a synchronizedList: each call is thread-safe, the pair isn't -> a slot can be booked twice.
// 2) claim the slot with ConcurrentHashMap.putIfAbsent: check and insert are one step -> exactly one winner per slot.
public class BookingRace {
    static final int THREADS = 8, SLOTS = 2_000;
    static int run(boolean atomic) throws Exception {
        List<Integer> booked = Collections.synchronizedList(new ArrayList<>()); ConcurrentHashMap<Integer, Integer> claims = new ConcurrentHashMap<>();
        ExecutorService ex = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1); List<Future<Integer>> fu = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) { int me = t; fu.add(ex.submit(() -> { go.await(); int wins = 0;
            for (int slot = 0; slot < SLOTS; slot++) {
                if (atomic) { if (claims.putIfAbsent(slot, me) == null) wins++; }
                else if (!booked.contains(slot)) { booked.add(slot); wins++; }                    // check ... then act: another thread can get in between
            }
            return wins; })); }
        go.countDown(); int total = 0; for (Future<Integer> f : fu) total += f.get(); ex.shutdown(); return total;
    }
    public static void main(String[] a) throws Exception {
        for (int round = 1; round <= 5; round++) {
            int racy = run(false), safe = run(true);
            System.out.printf("run %d: check-then-add booked %,d times for %,d slots (%,d double bookings); putIfAbsent %,d%n", round, racy, SLOTS, racy - SLOTS, safe);
        }
    }
}
```

Real output (JDK 21):

```text
run 1: check-then-add booked 2,192 times for 2,000 slots (192 double bookings); putIfAbsent 2,000
run 2: check-then-add booked 2,262 times for 2,000 slots (262 double bookings); putIfAbsent 2,000
run 3: check-then-add booked 2,174 times for 2,000 slots (174 double bookings); putIfAbsent 2,000
run 4: check-then-add booked 2,052 times for 2,000 slots (52 double bookings); putIfAbsent 2,000
run 5: check-then-add booked 2,312 times for 2,000 slots (312 double bookings); putIfAbsent 2,000
```

- **"Check, then add" double-booked slots in every run I made, by a different amount each time:** across the four batches of 5 runs I made while writing this (the pasted one included), from 37 to 754 double bookings out of 2,000 slots. The list is a `synchronizedList`, so each call is safe; the problem is the gap between `contains` and `add`, where another thread can do the same check.
- **`putIfAbsent` was exact every time** (2,000 bookings for 2,000 slots): the check and the insert happen in one step under the map's lock for that key.
- **The main design uses `synchronized` methods.** Its race test (200 customers booking the same 10 hours at a branch with 5 cars, on 8 threads) gives exactly 5 bookings on 5 different cars.
- **In a database (as I know it; not run here):** lock the candidate car's row (`SELECT ... FOR UPDATE`) before checking its bookings, or let the database refuse overlaps itself; PostgreSQL has exclusion constraints for this (`EXCLUDE USING gist (car_id WITH =, during WITH &&)` on a range column, which needs the `btree_gist` extension for the `=` part). The second way is safer because no code path can forget the lock.
- **Lock size:** one lock for the whole service is simple and correct; a lock per branch is the natural next step, because bookings at different branches never touch the same car. Moving a booking stays inside one branch, so one branch lock is enough.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design bends for common follow-up questions.
>
> **Picture:** new hooks added to the key board.

- **Book the category, pick the car at pickup:** keep a count per (branch, category, hour) and check that bookings never exceed the cars; choose the car at the counter. It removes most moves, but needs a check that some assignment exists (for intervals on identical cars, the count per hour being within the number of cars is enough, as I know it, because interval graphs can be coloured greedily by start time).
- **One-way rentals:** a car's branch changes at return; availability becomes "where will this car be at hour h"; add a fee and a rebalancing job.
- **Prices:** a `PricingPolicy` (weekend rates, long-rental discounts, surge) replaces the `price` hook; coupons from [Day 23](day-23-coupon-discount-engine.md).
- **Extras and deposits:** child seats and GPS as inventory per branch; a deposit held at pickup and released at return (wallet ideas from [Day 21](day-21-digital-wallet.md)).
- **Maintenance:** block a car for service with a booking-like record whose status is `MAINTENANCE`; the same overlap check keeps customers off it.
- **Notifications:** publish `BookingMoved`, `BookingBumped`, `NoShow` events for SMS and email (Observer, [Day 30](day-30-notification-service.md)).
- **Bumped customers:** offer an upgrade (an SUV at the economy price) before bumping: try the next category up inside `move`.

## 12. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** the keys that end up on the wrong hook.

1. Closed ranges (`<=`) that refuse back-to-back bookings, or open ones with no cleaning time.
2. Checking only a booking's own hours and forgetting the gap belongs to the booking before it.
3. Charging hours × rate with no daily cap, or capping the whole rental at one day.
4. Leaving the cancellation boundary unstated (exactly 24 hours: free or not?).
5. Forgetting that a car can be late: the next customer arrives and the car isn't there.
6. Freeing a car only at the booked end, so early returns waste hours.
7. Keeping a car for a no-show forever.
8. "Check if free, then book" without a lock or a database constraint.
9. Storing the price only on the category, so a later price change rewrites old bookings (store the price on the booking).
10. Using `return` as a method name (it doesn't compile): call it `giveBack` or `checkIn`.

## 13. Every-corner checklist
> **In one line:** corners to test before saying "done".
>
> **Picture:** the inspector's walk around the car.

- A booking starting exactly at `end + 1` (allowed) and at `end` (refused); a booking ending exactly at another's start − 1.
- 0 hours, negative hours, 720 hours (allowed), 721 (refused); an unknown branch; a category the branch doesn't have.
- 23, 24 and 25 hours: price below, at and above one day; 48 hours exactly.
- Cancel at exactly 24 hours before, at 23, after pickup, twice.
- Pickup 1 hour early, exactly at the start, at start + 2, at start + 3.
- Return early, exactly on time, 1 hour late; return before pickup (refused).
- A late return that overlaps the next booking with a free car elsewhere, and without one.
- A pickup while the car is still out, with and without another free car.
- Many customers booking the same hours at once.

## 14. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How do you check that a car is free?** For each of its active bookings, test `s < otherEnd + gap && otherStart < e + gap` on half-open ranges; with a sorted map per car, look only at the neighbours.
2. **Why half-open ranges?** Back-to-back bookings don't overlap, durations are `end − start`, and the gap is one clear `+ 1`.
3. **How is the price computed?** Full days at the daily price plus the rest at the hourly price, capped at one day; stored on the booking.
4. **What if the previous renter is late?** On return, move every booking the late car now blocks to another free car of the same category; if none, bump and notify. Also check when the next customer arrives and the car is still out.
5. **Book a car or a category?** Car: simple and predictable, but moves are common. Category: fewer moves, but you must prove an assignment exists; many real systems do this, as I know it.
6. **How do you stop double booking under load?** One lock around check-and-book (per branch), or a database exclusion constraint or row lock on the car.
7. **What happens to a no-show?** After the window, mark it `NO_SHOW`, charge the fee and free the car.
8. **Why keep statuses instead of deleting bookings?** Fees and history need them, and only some statuses keep a car busy.
9. **How do you handle time zones?** Store instants (UTC) and show local times per branch; the hours here stand in for instants ([backend Day 37](../backend/day-37-dates-times-time-zones.md)).
10. **What design patterns fit?** Strategy (pricing, car choice), State (the booking's life), Observer (notifications), Template hooks (the rule methods).
11. **How would you search availability across many branches?** Precompute free counts per (branch, category, day) and refresh on each change; check exactly at booking time.
12. **How would you scale?** Partition by branch (bookings never cross branches here); cache the catalogue; a booking service per region.

## 15. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the rental office's incident book.

1. **Two customers arrived for the same car at 9 a.m.** Check-then-book without a lock: add the lock or the exclusion constraint; find other overlaps with a self-join on bookings.
2. **Customers complain they were charged 2,800 for a 28-hour rental with a 1,500 daily price.** No cap at all: 28 × 100 = 2,800, while the right price is 1,500 + 4 × 100 = 1,900. Fix `price`, then find every affected booking (the price is stored on each) and refund the difference.
3. **A car sat unused all day after its renter brought it back at 9 a.m. instead of 6 p.m.** The car stayed blocked until the booked end: shrink the busy range at return.
4. **Cleaners can't keep up at a busy airport branch.** Make the gap a per-branch setting (the hook takes the branch) and raise it there.
5. **A customer was bumped although an SUV stood idle.** Offer upgrades: try the next category before bumping.
6. **Late returns are rising and next customers wait.** Raise the late fee, send reminders before the end, and keep a buffer car per branch at peak.
7. **A booking cancelled exactly 24 hours ahead was charged.** The code used `>`: fix the boundary and match the terms and conditions word for word.

## 16. Quick revision
> **In one line:** the car rental design on one card.
>
> **Picture:** the sticky note on the key cabinet.

- Categories with hourly and daily prices; cars per branch; bookings with a status and a car.
- Busy range `[start, end + 1)` while `RESERVED`/`PICKED_UP`, `[start, returnedAt + 1)` after return, none otherwise.
- First free car in the order added; `SOLD_OUT` if none.
- Price: `days × daily + min(rest × hourly, daily)`, stored on the booking.
- Cancel free at ≥ 24 hours ahead, else 20 %; pickup in `[start, start + 2]`, later `NO_SHOW` 20 %.
- Late: 1.5x hourly per hour; early: no refund, car freed.
- A late car moves the next booking (on return and at pickup), else `BUMPED`.
- Concurrency: one lock around check-and-book; in a database, a row lock or an exclusion constraint; `putIfAbsent`, not `contains` + `add`.
- Tests: 12, including 2,000 random sequences against an hour-by-hour model; here the random test alone caught all 8 mutants, because its inputs were placed near the boundaries.
