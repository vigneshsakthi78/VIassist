# Day 7: Design an Elevator System

**Goal:** model several elevator cars in a building: hall calls (up/down buttons on each floor), car calls (floor buttons inside), a dispatcher that picks the best car, the LOOK movement rule, a tick-based simulation that makes behaviour testable, and thread-safe button presses.

**Run:** `java ElevatorLld.java` on JDK 21. **Practice set:** [Day 7 practice problems](day-07-practice-problems.md).

---

## 1. Words you need today
> **In one line:** the elevator vocabulary used in interviews.
>
> **Picture:** the button panels inside and outside a lift.

| Word | Meaning |
|---|---|
| car | one elevator cabin |
| hall call | pressing UP or DOWN on a landing; the system chooses which car comes |
| car call | pressing a floor number inside a car; that car must go there |
| dispatcher | the strategy that assigns a hall call to a car |
| stop set | the floors a car still has to visit, kept sorted (`TreeSet`) |
| LOOK | keep moving in the current direction while stops remain ahead, then turn around |
| SCAN | like LOOK but always goes to the end of the shaft before turning |
| SSTF | shortest seek time first: always go to the nearest stop (can zig-zag and starve far floors) |
| tick | one unit of simulated time; moving one floor, opening or closing doors each take one tick |
| cost function | a number estimating how long a car needs to reach a caller |
| starvation | a request that keeps waiting because others are always served first |

## 2. Requirements
> **In one line:** agree on cars, floors, buttons, how cars move and how hall calls are assigned.
>
> **Picture:** the building manager's spec sheet for the lift company.

**Questions to ask:** How many cars and floors? Do we simulate time or just compute assignments? Which movement rule? Capacity, maintenance, fire mode? Many buttons pressed at once?

**Functional (agreed):**

1. A building has floors `0..F-1` and `N` cars, each starting on a given floor.
2. Hall call `(floor, UP/DOWN)`: the dispatcher assigns one car; the system returns which car is coming.
3. Car call `(car, floor)`: adds a stop to that car.
4. Cars move with **LOOK**: continue in the current direction while stops lie ahead; when idle, head to the nearer side (ties go up).
5. At a stop the doors open for one tick and close the next tick; duplicate requests for one floor become one stop.
6. Floors outside the building are rejected.
7. A car with nothing to do is IDLE.

**Non-functional:** buttons can be pressed from many threads; the simulation is deterministic (time moves only on `tick()`).

**Out of scope here:** capacity, maintenance and fire mode (practice set), door sensors, real motors.

## 3. Entities and responsibilities
> **In one line:** cars move themselves; the controller owns cars and buttons; the dispatcher only decides.
>
> **Picture:** drivers (cars), a radio dispatcher (strategy) and the control room (controller).

| Class | Responsibility |
|---|---|
| `Dir` | UP, DOWN, IDLE |
| `Elevator` | floor, direction, doors, sorted stops; `step()` applies the timing model and LOOK (`nextDir`) |
| `Dispatcher` / `DirectionAwareNearest` | pick a car for a hall call using a travel-cost estimate |
| `Controller` | floors, cars, the arrival log, `hallCall`, `carCall`, `tick`, `runUntilIdle`; validates floors; synchronized |
| `CarFactory` | creates cars (lets tests swap in a buggy car) |

## 4. Class diagram
> **In one line:** one controller composes cars and uses a dispatcher strategy.
>
> **Picture:** the lift company's wiring diagram, simplified.

```mermaid
classDiagram
    class Controller {
        -int floors
        -List~Elevator~ cars
        -List~String~ log
        +hallCall(floor, Dir) int
        +carCall(carId, floor)
        +tick()
        +runUntilIdle(maxTicks) int
    }
    class Elevator {
        +int id
        +int floor
        +Dir dir
        +boolean doorsOpen
        +TreeSet~Integer~ stops
        +step()
        +nextDir() Dir
        +idle() boolean
    }
    class Dispatcher {
        <<interface>>
        +pick(cars, floor, Dir) Elevator
    }
    class Dir {
        <<enumeration>>
        UP
        DOWN
        IDLE
    }
    Controller "1" *-- "1..*" Elevator
    Controller --> Dispatcher
    Dispatcher <|.. DirectionAwareNearest
    Elevator --> Dir
```

## 5. APIs
> **In one line:** two button methods, a clock tick, and a simulation helper.
>
> **Picture:** the button panel and the clock on the control-room wall.

| Method | Returns | Errors |
|---|---|---|
| `hallCall(floor, dir)` | id of the assigned car | floor out of range |
| `carCall(carId, floor)` | nothing | floor out of range |
| `tick()` | nothing; every car takes one step | none |
| `runUntilIdle(maxTicks)` | ticks used until all cars are idle | throws if still busy after `maxTicks` (a stuck design) |

## 6. The movement rule: LOOK, step by step
> **In one line:** a car never turns around while it still has stops ahead, which is fair and avoids zig-zagging.
>
> **Picture:** a bus that finishes its route to the end of the line before coming back.

`Elevator.step()` in order:

1. If doors are open, close them (1 tick).
2. If the current floor is a stop, remove it, open the doors and log `E<id>@<floor>` (1 tick).
3. If no stops remain, become IDLE.
4. Otherwise pick a direction with `nextDir()` and move one floor (1 tick).

`nextDir()`: keep UP if any stop is above; keep DOWN if any stop is below; otherwise (idle start) go to the nearer side, ties going up.

Why not SSTF? At floor 5 heading up with stops {4, 7}, SSTF goes down to 4 first (nearer), then back up to 7. With constant new calls near the car, far floors can starve. LOOK goes 7 then 4. The test "LOOK keeps its direction before turning" catches the SSTF mutant exactly this way.

## 7. The dispatch rule: a travel-cost estimate
> **In one line:** assign the car that will physically reach the caller soonest, counting the detour of cars moving away.
>
> **Picture:** a taxi app that won't send a taxi driving away from you.

| Car situation | Cost |
|---|---|
| idle | `abs(car floor − call floor)` |
| moving toward the caller in the caller's direction | `abs(car floor − call floor)` (picks them up on the way) |
| anything else | distance to its turning floor (its last stop in its direction) plus distance back to the caller |

Ties go to the lower car id, so results are deterministic. The "dispatcher ignores direction" mutant picks the physically nearest car even when it is heading away; the test "direction beats raw distance" kills it.

## 8. The full program
> **In one line:** the design, a morning-rush demo, 12 tests (including 8 threads pressing buttons) and 4 mutants.
>
> **Picture:** a glass-walled model building with two lifts moving inside.

```java
import java.util.*;                                            // List, TreeSet, Map
import java.util.function.*;                                   // Predicate

// Timing model used everywhere below (one "tick" = one unit of time):
//   moving one floor = 1 tick, opening the doors at a stop = 1 tick, closing them = 1 tick.
// Movement rule (LOOK): keep the current direction while stops remain ahead; turn only when none do.
// Dispatch rule: a hall call goes to the car with the lowest travel cost; ties go to the lower car id.
// Thread safety: every public Controller method is synchronized, so buttons can be pressed from many threads.
// Determinism: time only moves when tick() is called, so tests never sleep or depend on the wall clock.
public class ElevatorLld {                                     // Day 7: elevator system with LOOK movement and a dispatcher
    enum Dir { UP, DOWN, IDLE }                                // where a car is heading

    static class Elevator {                                    // one car
        final int id;                                          // 1, 2, ...
        int floor;                                             // current floor
        Dir dir = Dir.IDLE;                                    // current heading
        boolean doorsOpen;                                     // true for one tick at a stop
        final TreeSet<Integer> stops = new TreeSet<>();        // floors to visit, sorted: no duplicates
        final List<String> log;                                // shared event log
        Elevator(int id, int floor, List<String> log) { this.id = id; this.floor = floor; this.log = log; } // constructor
        void step() {                                          // one tick of time
            if (doorsOpen) { doorsOpen = false; return; }      // doors close on the next tick
            if (stops.remove(floor)) { doorsOpen = true; log.add("E" + id + "@" + floor); return; } // arrived at a stop: open
            if (stops.isEmpty()) { dir = Dir.IDLE; return; }   // nothing to do
            dir = nextDir();                                   // LOOK decides
            floor += dir == Dir.UP ? 1 : -1;                   // move one floor
        }
        Dir nextDir() {                                        // LOOK: keep going while stops lie ahead, else turn
            if (dir == Dir.UP && stops.higher(floor) != null) return Dir.UP; // more above
            if (dir == Dir.DOWN && stops.lower(floor) != null) return Dir.DOWN; // more below
            Integer up = stops.higher(floor), down = stops.lower(floor); // nearest each way
            if (up == null) return Dir.DOWN;                   // only below
            if (down == null) return Dir.UP;                   // only above
            return up - floor <= floor - down ? Dir.UP : Dir.DOWN; // idle start: nearer side, ties go up
        }
        boolean idle() { return stops.isEmpty() && !doorsOpen; } // finished
    }

    interface Dispatcher { Elevator pick(List<Elevator> cars, int floor, Dir want); } // which car answers a hall call
    static class DirectionAwareNearest implements Dispatcher { // cost = floors the car must travel to reach the caller
        public Elevator pick(List<Elevator> cars, int floor, Dir want) { // choose
            return cars.stream().min(Comparator.comparingInt((Elevator e) -> cost(e, floor, want)).thenComparingInt(e -> e.id)).orElseThrow(); // cheapest, then lowest id
        }
        int cost(Elevator e, int floor, Dir want) {            // travel estimate
            if (e.stops.isEmpty()) return Math.abs(e.floor - floor); // idle: straight there
            boolean onTheWay = (e.dir == Dir.UP && want == Dir.UP && floor >= e.floor) || (e.dir == Dir.DOWN && want == Dir.DOWN && floor <= e.floor); // same direction, caller ahead
            if (onTheWay) return Math.abs(e.floor - floor);    // picks them up on the way
            int turn = e.dir == Dir.UP ? e.stops.last() : e.stops.first(); // where it will turn around
            return Math.abs(e.floor - turn) + Math.abs(turn - floor); // go to the end, then come back
        }
    }

    interface CarFactory { Elevator make(int id, int floor, List<String> log); } // lets mutants supply a different car

    static class Controller {                                  // the building's brain
        final int floors;                                      // floors 0..floors-1
        final List<Elevator> cars = new ArrayList<>();         // all cars
        final List<String> log = new ArrayList<>();            // arrivals in order
        final Dispatcher dispatcher;                           // injected strategy
        Controller(int floors, int[] starts, Dispatcher d, CarFactory make) { // build
            this.floors = floors; this.dispatcher = d;         // keep
            for (int i = 1; i <= starts.length; i++) this.cars.add(make.make(i, starts[i - 1], log)); // cars share this controller's log
        }
        void check(int floor) { if (floor < 0 || floor >= floors) throw new IllegalArgumentException("no floor " + floor); } // range rule
        synchronized int hallCall(int floor, Dir want) {       // button on a landing
            check(floor);                                      // valid?
            Elevator e = dispatcher.pick(cars, floor, want);   // strategy
            e.stops.add(floor);                                // add the stop (a set merges duplicates)
            return e.id;                                       // which car is coming
        }
        synchronized void carCall(int carId, int floor) { check(floor); cars.get(carId - 1).stops.add(floor); } // button inside a car
        synchronized void tick() { for (Elevator e : cars) e.step(); } // advance time
        int runUntilIdle(int maxTicks) {                       // simulate; returns ticks used
            for (int t = 0; t < maxTicks; t++) { if (cars.stream().allMatch(Elevator::idle)) return t; tick(); } // stop when all done
            throw new IllegalStateException("not idle after " + maxTicks + " ticks"); // a stuck design
        }
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // real parts
        Dispatcher dispatcher() { return new DirectionAwareNearest(); } // strategy
        Elevator car(int id, int floor, List<String> log) { return new Elevator(id, floor, log); } // movement
        Controller building(int floors, int... starts) { return new Controller(floors, starts, dispatcher(), this::car); } // cars start at the given floors
    }
    static class DistanceOnly extends Kit {                    // bug: ignores direction, picks the physically nearest car
        @Override Dispatcher dispatcher() { return (cars, f, w) -> cars.stream().min(Comparator.comparingInt((Elevator e) -> Math.abs(e.floor - f)).thenComparingInt(e -> e.id)).orElseThrow(); } // naive
    }
    static class NearestStopFirst extends Kit {                // bug: SSTF instead of LOOK, zig-zags
        @Override Elevator car(int id, int floor, List<String> log) { return new Elevator(id, floor, log) { @Override Dir nextDir() { Integer up = stops.higher(floor), down = stops.lower(floor); if (up == null) return Dir.DOWN; if (down == null) return Dir.UP; return up - floor <= floor - down ? Dir.UP : Dir.DOWN; } }; } // forgets the current heading
    }
    static class NoDoorStop extends Kit {                      // bug: passes through stops without opening
        @Override Elevator car(int id, int floor, List<String> log) { return new Elevator(id, floor, log) { @Override void step() { stops.remove(floor); if (stops.isEmpty()) { dir = Dir.IDLE; return; } dir = nextDir(); this.floor += dir == Dir.UP ? 1 : -1; } }; } // no doors, no log
    }
    static class NoRangeCheck extends Kit {                    // bug: accepts floor 99
        @Override Controller building(int floors, int... s) { return new Controller(floors, s, dispatcher(), this::car) { @Override void check(int f) { } }; } // check removed
    }

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("idle nearest car answers", k -> k.building(10, 0, 8).hallCall(6, Dir.UP) == 2); // car 2 is 2 floors away
        TESTS.put("equal cost goes to the lower id", k -> { Controller c = k.building(20, 0, 9); c.carCall(1, 15); c.tick(); c.tick(); c.tick(); return c.hallCall(6, Dir.UP) == 1; }); // car 1 at 3 going up: cost 3; car 2 idle at 9: cost 3
        TESTS.put("car going away is not chosen", k -> { Controller c = k.building(20, 5, 9); c.carCall(1, 0); c.tick(); return c.hallCall(6, Dir.UP) == 2; }); // car 1 at 4 heading down (cost 4+6=10), car 2 idle at 9 (cost 3)
        TESTS.put("direction beats raw distance", k -> { Controller c = k.building(20, 4, 7); c.carCall(2, 15); c.carCall(1, 0); c.tick(); return c.hallCall(9, Dir.UP) == 2; }); // car 1 at 3 going down, car 2 at 8 going up
        TESTS.put("LOOK keeps its direction before turning", k -> { Controller c = k.building(10, 4); c.carCall(1, 7); c.tick(); c.carCall(1, 4); c.runUntilIdle(50); return c.log.equals(List.of("E1@7", "E1@4")); }); // at 5 going up: 4 is nearer, but 7 comes first
        TESTS.put("stops are visited in floor order going up", k -> { Controller c = k.building(10, 0); c.carCall(1, 5); c.carCall(1, 2); c.carCall(1, 8); c.runUntilIdle(50); return c.log.equals(List.of("E1@2", "E1@5", "E1@8")); }); // sorted
        TESTS.put("doors open once per stop", k -> { Controller c = k.building(10, 0); c.carCall(1, 3); c.carCall(1, 3); c.runUntilIdle(50); return c.log.equals(List.of("E1@3")); }); // duplicate merged
        TESTS.put("call at the current floor opens without moving", k -> { Controller c = k.building(10, 4); c.hallCall(4, Dir.DOWN); c.tick(); return c.log.equals(List.of("E1@4")) && c.cars.get(0).floor == 4; }); // immediate
        TESTS.put("floor out of range is rejected", k -> throwsIt(() -> k.building(10, 0).carCall(1, 99))); // validation
        TESTS.put("tick count: 0 -> 5 takes 5 moves + 1 open + 1 close", k -> { Controller c = k.building(10, 0); c.carCall(1, 5); return c.runUntilIdle(50) == 7; }); // timing model
        TESTS.put("idle car reports IDLE", k -> { Controller c = k.building(10, 0); c.carCall(1, 1); c.runUntilIdle(50); c.tick(); return c.cars.get(0).dir == Dir.IDLE; }); // rest state
        TESTS.put("8 threads x 10 calls: every floor served once", k -> { Controller c = k.building(10, 0, 9); List<Thread> ts = new ArrayList<>(); for (int t = 0; t < 8; t++) { Thread th = new Thread(() -> { for (int f = 0; f < 10; f++) c.hallCall(f, Dir.UP); }); ts.add(th); th.start(); } for (Thread th : ts) { try { th.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } c.runUntilIdle(500); return c.log.stream().map(s -> s.substring(s.indexOf('@'))).distinct().count() == 10; }); // all 10 floors visited
    }
    static int failures(Kit kit, boolean print) {              // run all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Controller c = new Kit().building(10, 0, 9);           // 10 floors, car 1 at 0, car 2 at 9
        System.out.println("demo:");                           // morning rush
        System.out.println("  hall call 2 UP -> car " + c.hallCall(2, Dir.UP)); // car 1 is nearer
        System.out.println("  hall call 7 DOWN -> car " + c.hallCall(7, Dir.DOWN)); // car 2 is nearer
        c.carCall(1, 6);                                       // passenger in car 1 presses 6
        c.carCall(2, 0);                                       // passenger in car 2 presses 0
        int ticks = c.runUntilIdle(100);                       // simulate
        System.out.println("  arrivals: " + c.log);            // order of door openings
        System.out.println("  all idle after " + ticks + " ticks; cars at " + c.cars.get(0).floor + " and " + c.cars.get(1).floor); // final positions
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("dispatcher ignores direction", new DistanceOnly()); // bug 1
        mutants.put("nearest stop first (no LOOK)", new NearestStopFirst()); // bug 2
        mutants.put("passes stops without opening", new NoDoorStop()); // bug 3
        mutants.put("no floor range check", new NoRangeCheck()); // bug 4
        for (var m : mutants.entrySet()) {                     // each
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  hall call 2 UP -> car 1
  hall call 7 DOWN -> car 2
  arrivals: [E1@2, E2@7, E1@6, E2@0]
  all idle after 13 ticks; cars at 6 and 0
tests on the real design:
  pass  idle nearest car answers
  pass  equal cost goes to the lower id
  pass  car going away is not chosen
  pass  direction beats raw distance
  pass  LOOK keeps its direction before turning
  pass  stops are visited in floor order going up
  pass  doors open once per stop
  pass  call at the current floor opens without moving
  pass  floor out of range is rejected
  pass  tick count: 0 -> 5 takes 5 moves + 1 open + 1 close
  pass  idle car reports IDLE
  pass  8 threads x 10 calls: every floor served once
  12/12 passed
mutants (each must be killed by at least one test):
  dispatcher ignores direction: killed by 1 test(s)
  nearest stop first (no LOOK): killed by 1 test(s)
  passes stops without opening: killed by 6 test(s)
  no floor range check: killed by 1 test(s)
```

## 9. Dry run of the demo
> **In one line:** follow both cars tick by tick.
>
> **Picture:** two lift indicators above the doors, changing number every second.

Assignment: hall call 2 UP: car 1 (idle at 0) costs 2, car 2 (idle at 9) costs 7 → car 1. Hall call 7 DOWN: car 1 now has a stop but is still IDLE, so its cost is distance to its turning floor 2 plus back to 7 = 2 + 5 = 7; car 2 idle costs 2 → car 2. Then car calls: car 1 → 6, car 2 → 0.

| Tick | Car 1 (stops {2, 6}) | Car 2 (stops {0, 7}) |
|---|---|---|
| 1 | 0 → 1 (UP) | 9 → 8 (DOWN, only stops below) |
| 2 | 1 → 2 | 8 → 7 |
| 3 | open at 2 (`E1@2`) | open at 7 (`E2@7`) |
| 4 | close | close |
| 5–8 | 2 → 6 | 7 → 3 |
| 9 | open at 6 (`E1@6`) | 3 → 2 |
| 10 | close | 2 → 1 |
| 11 | idle | 1 → 0 |
| 12 | idle | open at 0 (`E2@0`) |
| 13 | idle | close |

`runUntilIdle` sees every car idle at the start of tick 14 and returns 13.

## 10. Extensibility: likely follow-ups
> **In one line:** most follow-ups are a new dispatcher, a new car state, or a controller mode.
>
> **Picture:** spare buttons on the control panel waiting to be wired.

| Follow-up | Change |
|---|---|
| maintenance: take a car out of service | car flag; dispatcher skips it; its stops are reassigned (practice set) |
| fire mode: all cars to the ground floor | controller mode; clear stops, send to 0, reject calls (practice set) |
| capacity / overload | load on the car; refuse to close doors or skip hall calls when full (practice set) |
| energy saving at night | a dispatcher that prefers already-moving cars |
| destination dispatch (choose floor on the landing) | hall call carries the destination; group riders by destination |
| VIP / express car | dispatcher filter: express car serves only certain floors |
| display panels | observer on arrival events |
| door sensor | doors stay open while blocked; an extra state |

## 11. Concurrency
> **In one line:** buttons arrive from many threads; the controller serialises them with one lock and time moves only on `tick()`.
>
> **Picture:** many people pressing buttons, one operator writing them into the log book one at a time.

- `hallCall`, `carCall` and `tick` are `synchronized`, so a `TreeSet` of stops is never changed by two threads at once and a tick never sees a half-added request.
- The test "8 threads × 10 calls" checks that every floor is still served once after a burst of concurrent presses.
- In a real system each car would run its own loop thread; requests then go through a thread-safe queue per car (`BlockingQueue`), and the dispatcher reads car states under a lock or from atomic snapshots.

## 12. Common mistakes
> **In one line:** elevator answers that interviewers push back on.
>
> **Picture:** a lift that goes up and down without stopping where people wait.

- One class doing everything (movement, dispatch, buttons, display).
- No clear movement rule; or SSTF without noticing starvation.
- Real `Thread.sleep` timing, making tests slow and flaky; use ticks.
- Hall calls and car calls treated the same: a car call is bound to its car; a hall call needs dispatch.
- Duplicate stops in a list, causing repeated door openings; use a sorted set.
- No validation of floors.
- Ignoring direction in the hall call: a person wanting UP is picked up by a car going DOWN.

## 13. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the inspection certificate inside the lift.

- [ ] Timing model stated (move, open, close).
- [ ] LOOK tested: stays in direction while stops are ahead.
- [ ] Stops sorted and de-duplicated; call at the current floor opens immediately.
- [ ] Dispatcher cost covers idle, on-the-way and moving-away cars; ties deterministic.
- [ ] Floor range validated for both call types.
- [ ] Idle state reported.
- [ ] Concurrent button presses safe.
- [ ] `runUntilIdle` has a maximum so a bug cannot loop forever.

## 14. Interview questions with answers
> **In one line:** common elevator-design questions.
>
> **Picture:** the interviewer's notes in the margin of your diagram.

1. **Hall call vs car call?** A hall call has a direction and needs a car chosen; a car call is a destination inside a specific car.
2. **Which movement algorithm and why?** LOOK: it does not reverse while stops remain ahead, avoiding zig-zag and starvation, and it does not waste trips to the shaft end like SCAN.
3. **How do you choose which car answers?** A cost function: travel distance, with a detour cost for cars moving away; ties by id.
4. **Why a `TreeSet` for stops?** Sorted, no duplicates, and `higher`/`lower` find the next stop in each direction in O(log n).
5. **How do you test elevator behaviour without waiting?** A tick-based simulation; tests call `tick()` and check positions and the arrival log.
6. **What state does a car have?** Floor, direction, door state and stops; with more features, a state pattern (moving, doors open, maintenance, fire service).
7. **How would you add a capacity limit?** Track load; when full, ignore hall calls (the dispatcher skips the car) but keep car calls so people can get out.
8. **How do you avoid starvation?** LOOK guarantees each stop is reached within one sweep; for hall calls, add waiting-time to the cost.
9. **Where do patterns appear?** Strategy (dispatcher), state (car modes), observer (displays), command (button presses queued).
10. **How do you make it thread-safe?** A lock around controller methods, or per-car request queues with one thread per car.
11. **What if a car breaks while it has stops?** Mark it out of service and re-dispatch its hall-call stops to other cars; car calls are lost (passengers re-press).
12. **How would you show the wait time on a landing?** The chosen car's cost in ticks times the tick duration.
13. **Why log arrivals instead of printing?** Tests compare the log; printing would make the output depend on timing.
14. **Why does a hall call at the car's current floor cost 0?** The car is already there; the next tick opens the doors.

## 15. Scenario-based questions
> **In one line:** incidents and change requests.
>
> **Picture:** the facilities manager's phone ringing.

1. **"People on floor 1 wait ages at 9 a.m."** Everyone goes up from the lobby: park idle cars at floor 0 in the morning (a parking strategy) and prefer empty cars for lobby calls.
2. **"A car keeps passing my floor."** It is moving the other way (LOOK); check that hall-call direction is respected and that the stop is added to the right car.
3. **"Fire alarm!"** Fire mode: cancel all stops, send every car to the ground floor, open doors, ignore calls until reset (practice set).
4. **"Car 2 is under maintenance."** Remove it from dispatch, reassign its hall calls (practice set).
5. **"Two people press 5 in the same car."** The set merges them; doors open once.
6. **"The building adds 10 floors."** Configuration only; floors are a constructor parameter.
7. **"Lifts are too slow at lunch."** Measure average wait per floor; try a cost that includes the number of stops each car already has.
8. **"The dispatcher crashed when a call came in during a tick."** Missing synchronization; make tick and calls share the lock.

## 16. Quick revision
> **In one line:** the elevator on one screen.
>
> **Picture:** the floor indicator above the door.

- Cars own floor, direction, doors and a sorted stop set; `step()` = close, open at stop, idle, or move.
- LOOK: keep direction while stops lie ahead.
- Dispatcher: travel cost with a detour for cars moving away; ties by id.
- Ticks make tests deterministic; synchronized controller for concurrent buttons.
- Practice: [Day 7 practice problems](day-07-practice-problems.md).
