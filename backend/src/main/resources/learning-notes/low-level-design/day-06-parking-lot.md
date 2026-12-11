# Day 6: Design a Parking Lot

**Goal:** the most common LLD question, done end to end: requirements, entities, class diagram, APIs, a working multi-floor parking lot with a pluggable spot strategy and fee policy, a thread-safe entry gate, tests and mutants.

**Run:** `java ParkingLotLld.java` on JDK 21. **Practice set:** [Day 6 practice problems](day-06-practice-problems.md) (change requests with model answers and a verified extension program).

---

## 1. Words you need today
> **In one line:** parking-lot terms used in this design.
>
> **Picture:** the signboard at the entrance of a mall car park.

| Word | Meaning |
|---|---|
| spot | one parking place; has a size and a floor |
| spot size | SMALL, MEDIUM or LARGE; decides which vehicles fit |
| ticket | proof of entry: ticket id, plate, spot, entry time |
| receipt | proof of exit: minutes parked and the fee |
| entry gate / exit gate | where `park` and `unpark` are called; several gates run at once |
| spot strategy | the rule that picks a free spot (nearest, tightest fit, ...) |
| fee policy | the rule that turns time parked into money |
| availability board | the display showing free spots per size |
| facade | one class (`ParkingLot`) that gates talk to, hiding the parts inside |
| started hour | any part of an hour counts as a full hour: 61 minutes = 2 hours |

## 2. Requirements
> **In one line:** agree on vehicles, spot sizes, how a spot is chosen, how fees work, and what happens when the lot is full.
>
> **Picture:** the rule card printed on the back of a parking ticket.

**Questions to ask first:** Which vehicle types? How many floors and gates? How is a spot chosen? How are fees computed? Do we need payments, reservations, EV charging? Many gates at once?

**Functional (agreed for today):**

1. Vehicles: bike, car, truck. Spots: small, medium, large. Bike fits any spot, car fits medium or large, truck fits large only.
2. Several floors; on entry the system picks the **nearest floor first**, then the **smallest size that fits**, then the lowest spot id.
3. Entry issues a ticket; if no spot fits, the answer is "full" (not an error).
4. A plate cannot be inside twice.
5. Exit takes the ticket, frees the spot and returns a receipt. Fee per **started hour**, minimum one hour: bike Rs 10, car Rs 20, truck Rs 50.
6. A ticket cannot be used twice; exit time cannot be before entry time.
7. An availability board shows free spots per size.

**Non-functional:** several entry gates call `park` at the same time; no spot may be given twice. Times are passed in (minutes), so tests control the clock.

**Out of scope:** payment gateways, reservations, EV charging, monthly passes (see the practice set), persistence.

## 3. Entities and responsibilities
> **In one line:** vehicles and spots are data; strategy and fees are pluggable rules; the lot is the facade that enforces invariants.
>
> **Picture:** the attendant (lot), the rule book (strategy, fees) and the spaces painted on the floor (spots).

| Class | Kind | Responsibility |
|---|---|---|
| `VehicleType`, `SpotSize` | enums | fixed lists; `fits(v, s)` is the single size rule |
| `Vehicle` | record | plate and type |
| `Spot` | class | id, floor, size, current plate (mutable, guarded by the lot's lock) |
| `Ticket`, `Receipt` | records | immutable proofs of entry and exit |
| `SpotStrategy` / `NearestSmallestFirst` | strategy | choose a free spot that fits |
| `FeePolicy` / `HourlyFee` | strategy | minutes → paise |
| `ParkingLot` | facade + service | floors and spots, `park`, `unpark`, `freeBySize`, invariants, lock |

## 4. Class diagram
> **In one line:** a lot composes spots and uses two strategies; tickets refer to spots by id.
>
> **Picture:** a site plan pinned in the attendant's booth.

```mermaid
classDiagram
    class ParkingLot {
        -List~Spot~ spots
        -Map~Integer,Ticket~ active
        -Set~String~ parkedPlates
        +addFloor(floor, small, medium, large)
        +park(Vehicle, nowMin) Optional~Ticket~
        +unpark(ticketId, nowMin) Receipt
        +freeBySize() Map~SpotSize,Long~
    }
    class Spot {
        +String id
        +int floor
        +SpotSize size
        +String plate
    }
    class Vehicle {
        +String plate
        +VehicleType type
    }
    class Ticket {
        +int id
        +String plate
        +String spotId
        +long entryMin
    }
    class Receipt {
        +long minutes
        +long feePaise
    }
    class SpotStrategy {
        <<interface>>
        +choose(spots, type) Optional~Spot~
    }
    class FeePolicy {
        <<interface>>
        +fee(type, minutes) long
    }
    ParkingLot "1" *-- "1..*" Spot : owns
    ParkingLot "1" *-- "0..*" Ticket : active
    ParkingLot --> SpotStrategy
    ParkingLot --> FeePolicy
    SpotStrategy <|.. NearestSmallestFirst
    FeePolicy <|.. HourlyFee
    ParkingLot ..> Vehicle : uses
    ParkingLot ..> Receipt : creates
```

## 5. APIs
> **In one line:** two gate calls and one board call, with clear normal answers and errors.
>
> **Picture:** the two buttons on a ticket machine and the screen above it.

| Method | Returns | Normal "no" | Errors (exceptions) |
|---|---|---|---|
| `park(vehicle, nowMin)` | `Optional<Ticket>` | empty when no spot fits | plate already inside |
| `unpark(ticketId, nowMin)` | `Receipt` | none | unknown or used ticket; exit before entry |
| `freeBySize()` | `Map<SpotSize, Long>` | none | none |

## 6. Key design decisions
> **In one line:** each decision answers "what will the interviewer change next?".
>
> **Picture:** signposts at a junction, each explaining why the road goes that way.

- **Size rule in one function** (`fits`): adding an electric-car or oversize type changes one `switch`, and the compiler flags missing cases.
- **Strategy for spot choice:** "nearest to the lift", "fill top floors first" or "reserved for disabled" are new classes.
- **Fee policy as a strategy:** weekend rates, flat night rates and monthly passes are new classes (practice set).
- **Money in paise (`long`)**, never `double`.
- **Time passed in as minutes:** tests control time; production passes `Instant` from an injected `Clock`.
- **One lock on the lot** (`synchronized park`, `unpark`, `freeBySize`): simple and correct; per-floor locks are the scaling follow-up.
- **"Nearest floor beats a tighter fit":** a car on floor 0 takes the large spot there before a medium spot upstairs. This is a product decision; the test "nearest floor beats a tighter fit upstairs" pins it down so nobody changes it by accident.

## 7. Sequence: a car enters and leaves
> **In one line:** park chooses and occupies under the lock; unpark closes the ticket, frees the spot and prices the stay.
>
> **Picture:** a comic strip of the entry and exit barriers.

```mermaid
sequenceDiagram
    actor Driver
    participant Gate as Entry gate
    participant Lot as ParkingLot
    participant St as SpotStrategy
    participant Fee as FeePolicy
    Driver->>Gate: arrive (KA02-C, CAR)
    Gate->>Lot: park(vehicle, 545)
    Lot->>St: choose(spots, CAR)
    St-->>Lot: F0-M2
    Lot-->>Gate: Ticket 2 (F0-M2, 545)
    Driver->>Gate: exit with ticket 2 at 606
    Gate->>Lot: unpark(2, 606)
    Lot->>Fee: fee(CAR, 61)
    Fee-->>Lot: 4000 paise
    Lot-->>Gate: Receipt(61 min, Rs 40.00)
```

## 8. The full program
> **In one line:** the design, a morning demo, 12 tests and 6 mutants (including a lock-free gate that double-assigns a spot under a forced race).
>
> **Picture:** a scale model of the car park with toy cars driving through it.

```java
import java.util.*;                                            // List, Map, Optional
import java.util.concurrent.*;                                 // CyclicBarrier, TimeUnit, CountDownLatch
import java.util.concurrent.atomic.AtomicInteger;              // counters
import java.util.function.*;                                   // Predicate

public class ParkingLotLld {                                   // Day 6: parking lot, full design
    enum VehicleType { BIKE, CAR, TRUCK }                      // what arrives
    enum SpotSize { SMALL, MEDIUM, LARGE }                     // what we have, in size order
    static boolean fits(VehicleType v, SpotSize s) {           // the size rule in one place
        return switch (v) {                                    // exhaustive over the enum
            case BIKE -> true;                                 // a bike fits anywhere
            case CAR -> s != SpotSize.SMALL;                   // medium or large
            case TRUCK -> s == SpotSize.LARGE;                 // large only
        };
    }

    record Vehicle(String plate, VehicleType type) {}          // entity: immutable
    static final class Spot {                                  // entity: a place on a floor
        final String id;                                       // e.g. "F0-S1"
        final int floor;                                       // 0 = ground
        final SpotSize size;                                   // fixed
        String plate;                                          // null when free; guarded by the lot's lock
        Spot(String id, int floor, SpotSize size) { this.id = id; this.floor = floor; this.size = size; } // constructor
        boolean free() { return plate == null; }               // convenience
    }
    record Ticket(int id, String plate, VehicleType type, String spotId, long entryMin) {} // given at the gate
    record Receipt(int ticketId, String plate, long minutes, long feePaise) {} // given at exit

    interface SpotStrategy { Optional<Spot> choose(List<Spot> spots, VehicleType v); } // which free spot
    static class NearestSmallestFirst implements SpotStrategy { // lowest floor, then smallest size that fits, then id
        public Optional<Spot> choose(List<Spot> spots, VehicleType v) { // pick one
            return spots.stream().filter(s -> s.free() && fits(v, s.size)) // free and big enough
                    .min(Comparator.comparingInt((Spot s) -> s.floor).thenComparing(s -> s.size).thenComparing(s -> s.id)); // nearest, tightest
        }
    }

    interface FeePolicy { long fee(VehicleType v, long minutes); } // pricing is pluggable
    static class HourlyFee implements FeePolicy {              // per started hour, at least one hour
        final Map<VehicleType, Long> rate = Map.of(VehicleType.BIKE, 1000L, VehicleType.CAR, 2000L, VehicleType.TRUCK, 5000L); // paise per hour
        public long fee(VehicleType v, long minutes) {         // compute
            long hours = Math.max(1, hours(minutes));          // minimum charge is one hour
            return hours * rate.get(v);                        // rate times hours
        }
        long hours(long minutes) { return (minutes + 59) / 60; } // ceiling division: 61 min -> 2 h
    }

    static class ParkingLot {                                  // the facade the gates call
        final List<Spot> spots = new ArrayList<>();            // all spots, all floors
        final Map<Integer, Ticket> active = new HashMap<>();   // open tickets
        final Set<String> parkedPlates = new HashSet<>();      // a plate can be inside only once
        final SpotStrategy strategy;                           // injected
        final FeePolicy fees;                                  // injected
        volatile Runnable gap = () -> { };                     // test hook between choose and occupy
        int nextTicket = 1;                                    // id generator, guarded by the lock
        ParkingLot(SpotStrategy strategy, FeePolicy fees) { this.strategy = strategy; this.fees = fees; } // constructor injection
        void addFloor(int floor, int small, int medium, int large) { // build a floor
            int n = 1;                                         // spot number within the floor
            for (int i = 0; i < small; i++) spots.add(new Spot("F" + floor + "-S" + n++, floor, SpotSize.SMALL)); // small spots
            for (int i = 0; i < medium; i++) spots.add(new Spot("F" + floor + "-M" + n++, floor, SpotSize.MEDIUM)); // medium spots
            for (int i = 0; i < large; i++) spots.add(new Spot("F" + floor + "-L" + n++, floor, SpotSize.LARGE)); // large spots
        }
        synchronized Optional<Ticket> park(Vehicle v, long nowMin) { return parkUnlocked(v, nowMin); } // one gate at a time
        Optional<Ticket> parkUnlocked(Vehicle v, long nowMin) { // the logic, without the lock
            if (parkedPlates.contains(v.plate())) throw new IllegalStateException(v.plate() + " is already inside"); // same car twice
            Optional<Spot> s = strategy.choose(spots, v.type()); // strategy decides
            if (s.isEmpty()) return Optional.empty();          // full for this type: a normal answer
            gap.run();                                         // test hook: the dangerous gap
            Spot spot = s.get();                               // chosen spot
            if (!spot.free()) throw new IllegalStateException("spot " + spot.id + " taken twice"); // detects a race in tests
            spot.plate = v.plate();                            // occupy
            parkedPlates.add(v.plate());                       // remember the plate
            Ticket t = new Ticket(nextTicket++, v.plate(), v.type(), spot.id, nowMin); // issue
            active.put(t.id(), t);                             // open
            return Optional.of(t);                             // hand it over
        }
        synchronized Receipt unpark(int ticketId, long nowMin) { // exit gate
            Ticket t = active.remove(ticketId);                // close the ticket
            if (t == null) throw new IllegalArgumentException("unknown or used ticket " + ticketId); // lost, fake or reused
            if (nowMin < t.entryMin()) throw new IllegalArgumentException("exit before entry"); // clock sanity
            free(t);                                           // release the spot
            long minutes = nowMin - t.entryMin();              // time inside
            return new Receipt(t.id(), t.plate(), minutes, fees.fee(t.type(), minutes)); // pay
        }
        void free(Ticket t) {                                  // release spot and plate
            for (Spot s : spots) if (s.id.equals(t.spotId())) s.plate = null; // spot free again
            parkedPlates.remove(t.plate());                    // plate may come back
        }
        synchronized Map<SpotSize, Long> freeBySize() {        // display board
            Map<SpotSize, Long> m = new EnumMap<>(SpotSize.class); // in enum order
            for (SpotSize z : SpotSize.values()) m.put(z, spots.stream().filter(s -> s.size == z && s.free()).count()); // count free
            return m;                                          // e.g. {SMALL=1, MEDIUM=0, LARGE=1}
        }
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // builds a lot: floor 0 = 1S 1M 1L, floor 1 = 1S 2M 1L
        ParkingLot lot() { return build(new NearestSmallestFirst(), new HourlyFee()); } // real parts
        ParkingLot build(SpotStrategy st, FeePolicy f) { ParkingLot p = make(st, f); p.addFloor(0, 1, 1, 1); p.addFloor(1, 1, 2, 1); return p; } // same layout for all
        ParkingLot make(SpotStrategy st, FeePolicy f) { return new ParkingLot(st, f); } // overridable
    }
    static class CarFitsSmall extends Kit {                    // bug: size rule wrong for cars
        @Override ParkingLot lot() { return build((spots, v) -> spots.stream().filter(Spot::free).filter(s -> v != VehicleType.TRUCK || s.size == SpotSize.LARGE).min(Comparator.comparingInt((Spot s) -> s.floor).thenComparing(s -> s.size)), new HourlyFee()); } // cars allowed in small
    }
    static class FloorHours extends Kit {                      // bug: 61 minutes billed as 1 hour
        @Override ParkingLot lot() { return build(new NearestSmallestFirst(), new HourlyFee() { @Override long hours(long m) { return m / 60; } }); } // floor instead of ceiling
    }
    static class LargestFirst extends Kit {                    // bug: wastes big spots on small vehicles
        @Override ParkingLot lot() { return build((spots, v) -> spots.stream().filter(s -> s.free() && fits(v, s.size)).max(Comparator.comparing((Spot s) -> s.size)), new HourlyFee()); } // largest
    }
    static class UnparkKeepsSpot extends Kit {                 // bug: exit does not free the spot
        @Override ParkingLot make(SpotStrategy st, FeePolicy f) { return new ParkingLot(st, f) { @Override void free(Ticket t) { parkedPlates.remove(t.plate()); } }; } // spot stays taken
    }
    static class DuplicatePlates extends Kit {                 // bug: same plate parks twice
        @Override ParkingLot make(SpotStrategy st, FeePolicy f) { return new ParkingLot(st, f) { @Override Optional<Ticket> parkUnlocked(Vehicle v, long n) { parkedPlates.remove(v.plate()); return super.parkUnlocked(v, n); } }; } // forgets the check
    }
    static class NoLock extends Kit {                          // bug: park is not synchronized
        @Override ParkingLot make(SpotStrategy st, FeePolicy f) { return new ParkingLot(st, f) { @Override Optional<Ticket> park(Vehicle v, long n) { return parkUnlocked(v, n); } }; } // two gates race
    }

    // ---------- test driver ----------
    static Vehicle car(String p) { return new Vehicle(p, VehicleType.CAR); } // helper
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static Runnable rendezvous(CyclicBarrier b) {              // meet the other thread or time out
        return () -> { try { b.await(500, TimeUnit.MILLISECONDS); } catch (TimeoutException | BrokenBarrierException e) { } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }; // never forever
    }
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per requirement
        TESTS.put("bike takes the nearest small spot", k -> k.lot().park(new Vehicle("B1", VehicleType.BIKE), 0).get().spotId().equals("F0-S1")); // tightest fit
        TESTS.put("car never takes a small spot", k -> k.lot().park(car("C1"), 0).get().spotId().equals("F0-M2")); // medium on floor 0
        TESTS.put("truck only takes large", k -> { ParkingLot p = k.lot(); return p.park(new Vehicle("T1", VehicleType.TRUCK), 0).get().spotId().equals("F0-L3") && p.park(new Vehicle("T2", VehicleType.TRUCK), 0).get().spotId().equals("F1-L4") && p.park(new Vehicle("T3", VehicleType.TRUCK), 0).isEmpty(); }); // 2 large spots
        TESTS.put("nearest floor beats a tighter fit upstairs", k -> { ParkingLot p = k.lot(); p.park(car("C0"), 0); return p.park(car("C1"), 0).get().spotId().equals("F0-L3"); }); // floor first, then size
        TESTS.put("full lot -> empty, not an error", k -> { ParkingLot p = k.lot(); for (int i = 0; i < 5; i++) p.park(car("C" + i), 0); return p.park(car("X"), 0).isEmpty(); }); // 3M + 2L = 5 car spots
        TESTS.put("same plate cannot park twice", k -> { ParkingLot p = k.lot(); p.park(car("C1"), 0); return throwsIt(() -> p.park(car("C1"), 5)); }); // invariant
        TESTS.put("exit frees the spot", k -> { ParkingLot p = k.lot(); int id = p.park(car("C1"), 0).get().id(); p.unpark(id, 30); return p.park(car("C2"), 40).get().spotId().equals("F0-M2"); }); // reused
        TESTS.put("61 minutes = 2 hours", k -> k.lot().fees.fee(VehicleType.CAR, 61) == 4000); // ceiling
        TESTS.put("0 minutes = 1 hour minimum", k -> k.lot().fees.fee(VehicleType.BIKE, 0) == 1000); // minimum
        TESTS.put("ticket cannot be used twice", k -> { ParkingLot p = k.lot(); int id = p.park(car("C1"), 0).get().id(); p.unpark(id, 10); return throwsIt(() -> p.unpark(id, 20)); }); // reuse
        TESTS.put("exit before entry is rejected", k -> { ParkingLot p = k.lot(); int id = p.park(car("C1"), 100).get().id(); return throwsIt(() -> p.unpark(id, 50)); }); // clock sanity
        TESTS.put("forced race: two gates, one spot each", k -> { ParkingLot p = k.lot(); p.gap = rendezvous(new CyclicBarrier(2)); AtomicInteger errors = new AtomicInteger(); List<Thread> ts = new ArrayList<>(); for (String pl : List.of("A", "B")) { Thread t = new Thread(() -> { try { p.park(car(pl), 0); } catch (IllegalStateException e) { errors.incrementAndGet(); } }); ts.add(t); t.start(); } for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } return errors.get() == 0 && p.active.size() == 2 && p.active.values().stream().map(Ticket::spotId).distinct().count() == 2; }); // two tickets, two different spots
    }
    static final boolean DEBUG = Boolean.getBoolean("debug"); // java -Ddebug=true shows which tests kill each mutant
    static int failures(Kit kit, boolean print) {              // run all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each test
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
            if (DEBUG && !ok) System.out.println("    failed: " + t.getKey()); // debugging aid, off in the notes
        }
        return bad;                                            // 0 = all passed
    }
    static String rs(long p) { return String.format("Rs %d.%02d", p / 100, p % 100); } // paise to rupees

    public static void main(String[] args) {                   // demo, tests, mutants
        ParkingLot lot = new Kit().lot();                      // 2 floors
        System.out.println("demo:");                           // a morning at the lot
        System.out.println("  free at open: " + lot.freeBySize()); // board
        Ticket b = lot.park(new Vehicle("KA01-B", VehicleType.BIKE), 540).orElseThrow(); // 09:00
        Ticket c = lot.park(car("KA02-C"), 545).orElseThrow(); // 09:05
        Ticket t = lot.park(new Vehicle("KA03-T", VehicleType.TRUCK), 550).orElseThrow(); // 09:10
        for (Ticket x : List.of(b, c, t)) System.out.println("  ticket " + x.id() + ": " + x.plate() + " " + x.type() + " -> " + x.spotId()); // where each went
        System.out.println("  free now: " + lot.freeBySize()); // board
        Receipt r = lot.unpark(c.id(), 545 + 61);              // car leaves after 61 minutes
        System.out.println("  exit: " + r.plate() + " " + r.minutes() + " min -> " + rs(r.feePaise())); // 2 hours
        try { lot.unpark(c.id(), 700); } catch (IllegalArgumentException e) { System.out.println("  reuse: " + e.getMessage()); } // used ticket
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("car fits small", new CarFitsSmall());     // bug 1
        mutants.put("hours rounded down", new FloorHours());   // bug 2
        mutants.put("largest spot first", new LargestFirst()); // bug 3
        mutants.put("exit keeps the spot", new UnparkKeepsSpot()); // bug 4
        mutants.put("duplicate plates allowed", new DuplicatePlates()); // bug 5
        mutants.put("park without the lock", new NoLock());    // bug 6
        for (var m : mutants.entrySet()) {                     // each mutant
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  free at open: {SMALL=2, MEDIUM=3, LARGE=2}
  ticket 1: KA01-B BIKE -> F0-S1
  ticket 2: KA02-C CAR -> F0-M2
  ticket 3: KA03-T TRUCK -> F0-L3
  free now: {SMALL=1, MEDIUM=2, LARGE=1}
  exit: KA02-C 61 min -> Rs 40.00
  reuse: unknown or used ticket 2
tests on the real design:
  pass  bike takes the nearest small spot
  pass  car never takes a small spot
  pass  truck only takes large
  pass  nearest floor beats a tighter fit upstairs
  pass  full lot -> empty, not an error
  pass  same plate cannot park twice
  pass  exit frees the spot
  pass  61 minutes = 2 hours
  pass  0 minutes = 1 hour minimum
  pass  ticket cannot be used twice
  pass  exit before entry is rejected
  pass  forced race: two gates, one spot each
  12/12 passed
mutants (each must be killed by at least one test):
  car fits small: killed by 4 test(s)
  hours rounded down: killed by 1 test(s)
  largest spot first: killed by 4 test(s)
  exit keeps the spot: killed by 1 test(s)
  duplicate plates allowed: killed by 1 test(s)
  park without the lock: killed by 1 test(s)
```

## 9. Dry run of the demo
> **In one line:** why each vehicle got its spot, and how the fee was computed.
>
> **Picture:** the attendant's notebook for the morning.

Layout: floor 0 = `F0-S1` (small), `F0-M2` (medium), `F0-L3` (large); floor 1 = `F1-S1`, `F1-M2`, `F1-M3`, `F1-L4`.

| Event | Candidates (free and fits) | Rule applied | Result |
|---|---|---|---|
| bike at 540 | all 7 | floor 0 first, smallest size | `F0-S1` |
| car at 545 | `F0-M2`, `F0-L3`, `F1-M2`, `F1-M3`, `F1-L4` | floor 0 first, medium before large | `F0-M2` |
| truck at 550 | `F0-L3`, `F1-L4` | floor 0 first | `F0-L3` |
| board | small 2−1, medium 3−1, large 2−1 | count free | `{SMALL=1, MEDIUM=2, LARGE=1}` |
| car exits at 606 | 61 minutes | ceil(61/60) = 2 hours × Rs 20 | Rs 40.00 |
| same ticket again | not in `active` | reuse check | `unknown or used ticket 2` |

## 10. Extensibility: likely follow-ups
> **In one line:** each follow-up maps to one new class or one small change.
>
> **Picture:** spare sockets on a power strip.

| Follow-up | Change |
|---|---|
| EV spots with chargers | new `SpotSize`/feature flag + strategy that prefers EV spots for EVs (practice set) |
| different pricing on weekends | new `FeePolicy` chosen by day |
| monthly pass holders park free | `FeePolicy` decorator that checks a pass registry (practice set) |
| lost ticket | fixed penalty; find the ticket by plate (practice set) |
| reserved or disabled spots | spot attribute + strategy filter |
| display board per floor | observer on park/unpark events |
| multiple entry gates at scale | per-floor locks or a free-spot queue per size |
| payments | `PaymentMethod` strategy from Day 2, called before the barrier opens |

## 11. Concurrency
> **In one line:** choosing a spot and marking it taken must be one atomic step.
>
> **Picture:** two drivers racing for the last space; only one can stop in it.

- The race: gate A and gate B both run `choose`, both get `F0-M2`, both write their plate. The mutant "park without the lock" does exactly this; the hook `gap` and a `CyclicBarrier` force the timing, and the test checks for two tickets on two different spots.
- Fix used: `synchronized` on `park`, `unpark` and `freeBySize` (the board must not read half-updated state).
- Scaling: keep a `ConcurrentLinkedDeque<Spot>` of free spots per (floor, size) and `poll()` one atomically; or lock per floor.
- Across servers: a database row per spot with a conditional update `WHERE plate IS NULL`.

## 12. Common mistakes
> **In one line:** traps in parking-lot answers.
>
> **Picture:** a car parked across two spaces.

- Size rules scattered across classes (`if (vehicle instanceof Car && spot.size == ...)` everywhere).
- Inheritance trees like `CarSpot`, `BikeSpot`, `TruckSpot` with duplicated code; one `Spot` with a size is enough.
- Fees in `double`; minutes rounded down; no minimum charge.
- Forgetting "lot full" and "plate already inside".
- Tickets that can be reused; no check that exit time is after entry.
- Using `System.currentTimeMillis()` inside the logic, so tests cannot control time.
- No word about concurrent gates.

## 13. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the attendant's closing checklist.

- [ ] Size rule correct for every vehicle × size pair.
- [ ] Spot choice order defined (floor, size, id) and tested.
- [ ] Full lot returns empty; duplicate plate throws.
- [ ] Exit frees the spot and the plate; reuse and time travel rejected.
- [ ] Fee: ceiling hours, minimum one hour, per type, integer paise.
- [ ] Board counts consistent with tickets.
- [ ] Atomic choose-and-occupy across gates.
- [ ] Clock injected; extension points named.

## 14. Interview questions with answers
> **In one line:** questions asked about this design.
>
> **Picture:** an interviewer's checklist with your answers next to it.

1. **Why is `ParkingLot` a facade?** Gates need two calls; the facade hides spots, tickets, strategy and fees, and enforces invariants in one place.
2. **Why not a subclass per spot type?** Spots differ only by data (size), not behaviour; one class with an enum avoids duplicated code.
3. **How is the spot chosen?** A `SpotStrategy`; today nearest floor, then smallest fitting size, then id.
4. **How do you add a new vehicle type, like an electric scooter?** Add it to the enum; the exhaustive `switch` in `fits` will not compile until its rule is added.
5. **How is the fee computed?** Started hours with ceiling division `(m + 59) / 60`, minimum one, times a per-type rate in paise.
6. **What if the lot is full?** `park` returns `Optional.empty()`; the gate shows "full"; it is not exceptional.
7. **How do you stop a ticket being used twice?** Remove it from `active` on exit; a second exit finds nothing and throws.
8. **How do you make it thread-safe?** Make choose-and-occupy atomic with one lock; scale with per-floor locks or atomic free-spot queues.
9. **How would you find a free spot in O(1)?** Keep a queue (or `TreeSet` by order) of free spots per size and floor; take from the first non-empty queue.
10. **How do you test fees without waiting hours?** Pass time in, or inject a `java.time.Clock`.
11. **Where would payments go?** At exit, call a `PaymentMethod` before opening the barrier; keep the ticket active if payment fails.
12. **How would you show free spots per floor on a display?** Observers notified on each park/unpark, or query `freeBySize` per floor.
13. **Why record `type` on the ticket?** The fee depends on it, and the exit gate should not need the vehicle again.
14. **Why store the spot id in the ticket instead of the `Spot`?** Tickets are immutable records that can be printed or stored; the lot looks up the spot.

## 15. Scenario-based questions
> **In one line:** change requests and incidents.
>
> **Picture:** a manager walking in with a list of complaints.

1. **"Trucks are blocked while large spots upstairs are empty."** Check the strategy and the board; the nearest-floor rule still finds upstairs large spots, so verify fits and the free counts.
2. **"Two cars got the same spot at peak hour."** The choose-and-occupy step is not atomic; add the lock or atomic queues and a forced-race test.
3. **"A driver lost the ticket."** Look up the active ticket by plate and charge a lost-ticket penalty (practice set).
4. **"Night parking 22:00–06:00 is a flat Rs 50."** A new `FeePolicy` that splits the stay by time windows.
5. **"Add a second building."** A `ParkingComplex` holding several lots, or floors with a building id; the strategy sorts by building, then floor.
6. **"The board is wrong after a crash."** Persist tickets and rebuild spot states from active tickets on start-up.
7. **"Bikes are taking large spots when small ones exist upstairs."** By design (nearest floor first); if the business prefers tight fit, swap in a `SmallestAnyFloor` strategy.
8. **"Charge EVs for electricity separately."** A decorator fee policy adding energy cost from the charger reading.

## 16. Quick revision
> **In one line:** the parking lot on one screen.
>
> **Picture:** the ticket in your pocket.

- Enums + one `fits` rule; `Spot` with a size; immutable `Ticket` and `Receipt`.
- Strategy for spot choice, strategy for fees; facade `ParkingLot` with the invariants.
- Ceiling hours, minimum one hour, paise.
- Atomic choose-and-occupy; forced-race test.
- Practice: [Day 6 practice problems](day-06-practice-problems.md).
