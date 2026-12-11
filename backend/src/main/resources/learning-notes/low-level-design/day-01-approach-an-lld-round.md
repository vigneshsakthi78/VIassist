# Day 1: How to Approach an LLD (Machine Coding) Round

**Goal:** learn the six steps that turn a one-line problem ("design a meeting-room booker") into clear classes, a class diagram, clean APIs and working, tested Java code in under an hour.

**How to run the code:** save the program as `MeetingRoomLld.java` and run `java MeetingRoomLld.java` on JDK 21. One file, no libraries.

---

## 1. Words you need today
> **In one line:** the small vocabulary every LLD interviewer uses.
>
> **Picture:** the labels on the drawers of a toolbox, so you can find each tool fast.

| Word | Meaning |
|---|---|
| LLD (low-level design) | designing the classes, methods and data of one program, as opposed to HLD (servers, databases, networks) |
| machine coding round | an LLD interview where you must also write runnable code, usually in 60 to 90 minutes |
| requirement | something the program must do (functional) or how well it must do it (non-functional, like "thread-safe") |
| entity | a "thing" in the problem that has data, such as `Room` or `Booking`; it usually becomes a class or record |
| API | the public methods other code calls, with their inputs, outputs and errors |
| class diagram | a picture of the classes, their fields and methods, and how they are connected |
| mermaid | a text format that draws diagrams; GitHub and many editors render it |
| extensibility | how easy it is to add a new feature without rewriting old code |
| strategy | an interface with several interchangeable implementations, chosen at run time |
| invariant | a rule that must always stay true, such as "no two bookings of one room overlap" |
| half-open interval | `[start, end)`: start is included, end is not, so 10:00–11:00 and 11:00–12:00 do not clash |
| test driver | a small `main` (or test class) that calls your API and checks the answers |
| mutant | a copy of your code with one small bug put in on purpose; good tests "kill" it by failing |

## 2. What the round looks like and how it is scored
> **In one line:** a vague problem, about an hour, and marks for clarity, correctness and how easily your design grows, not for clever algorithms.
>
> **Picture:** building a small Lego house from a one-line wish: the judge checks that it stands, that rooms can be added, and that you explained your plan.

Typical timeline for a 60-minute round:

| Minutes | Step | What you produce |
|---|---|---|
| 0–8 | requirements | a short written list, agreed with the interviewer |
| 8–15 | entities and relationships | a list of classes, then a class diagram |
| 15–20 | APIs | method signatures with return types and errors |
| 20–50 | code | the core classes and one happy path working, then edge cases |
| 50–60 | test and extend | a demo `main`, a few checks, and how you would add the next feature |

What interviewers score: **requirements clarity**, **object modelling** (right classes, right responsibilities), **code quality** (names, small methods, no duplication), **correctness and edge cases**, **extensibility** (patterns used where they help), and **communication**.

## 3. Step 1: requirements first
> **In one line:** spend the first minutes asking questions and writing down what is in and out of scope.
>
> **Picture:** a tailor measuring you before cutting the cloth.

Ask about four things, and write the answers where the interviewer can see them:

- **Users and actions:** who uses it, and what can they do? ("Employees book rooms; admins add rooms.")
- **Rules:** limits, conflicts and errors. ("Rooms have a capacity; two bookings of a room cannot overlap; times are within one day.")
- **Scale and concurrency:** one user at a time, or many threads? ("Single process, single thread for today; mention how to make it thread-safe.")
- **Out of scope:** what you will NOT build. ("No recurring meetings, no notifications, no persistence.")

Requirements for today's example, the meeting-room booker:

1. An admin adds rooms with a capacity.
2. A user books a room for `people` between `start` and `end` (minutes from midnight); the system chooses the room.
3. Choose the **smallest** free room that fits, so big rooms stay free for big meetings.
4. Two bookings of one room must not overlap; touching bookings (11:00 end, 11:00 start) are fine.
5. A user can cancel a booking; a room's schedule can be listed in time order.
6. Bad input (no people, end before start) is rejected with an exception; "no room fits" is a normal answer, not an error.

## 4. Step 2: entities and their jobs
> **In one line:** nouns become classes, verbs become methods, and every class gets one clear job.
>
> **Picture:** casting a school play: each child gets one role and knows exactly what to do on stage.

| Noun or verb in the requirements | Becomes | Why |
|---|---|---|
| room, capacity | `record Room(id, capacity)` | plain data that never changes: a record |
| booking, start, end, owner | `record Booking(id, roomId, start, end, owner)` | plain data; stores the room's id, not the whole room |
| "system chooses the room" | `interface RoomPicker` + `SmallestFit` | the rule may change: make it pluggable |
| book, cancel, list | `class BookingService` | one place that owns the bookings and enforces the no-overlap invariant |

Rule of thumb: **data classes** (records) hold facts; **service classes** hold rules and change state; **interfaces** mark the places where the interviewer is likely to ask for a change.

## 5. Step 3: the class diagram in mermaid
> **In one line:** draw the classes and arrows before coding, so you and the interviewer agree on the shape.
>
> **Picture:** an architect's floor plan, drawn before the bricks arrive.

```mermaid
classDiagram
    class BookingService {
        -List~Room~ rooms
        -Map~Integer,Booking~ bookings
        -RoomPicker picker
        +addRoom(id, capacity)
        +book(owner, people, start, end) Optional~Booking~
        +cancel(bookingId) boolean
        +forRoom(roomId) List~Booking~
    }
    class Room {
        +String id
        +int capacity
    }
    class Booking {
        +int id
        +String roomId
        +int start
        +int end
        +String owner
    }
    class RoomPicker {
        <<interface>>
        +pick(free, people) Optional~Room~
    }
    class SmallestFit
    BookingService "1" o-- "*" Room : has
    BookingService "1" *-- "*" Booking : owns
    BookingService --> RoomPicker : uses
    RoomPicker <|.. SmallestFit : implements
```

How to read it: `o--` is aggregation (rooms could exist without the service), `*--` is composition (bookings live and die with the service), `-->` is "uses", and `<|..` means "implements". Day 4 covers all the arrows.

## 6. Step 4: APIs with clear inputs, outputs and errors
> **In one line:** write the public method signatures and decide, for each, what a normal "no" and a real error look like.
>
> **Picture:** the buttons and screen of a vending machine: you can see what to press and what comes out, without opening it.

```java
void addRoom(String id, int capacity);                          // admin: add a room
Optional<Booking> book(String owner, int people, int start, int end); // empty = no free room (a normal answer)
boolean cancel(int bookingId);                                   // false = no such booking (already cancelled?)
List<Booking> forRoom(String roomId);                            // the room's bookings, sorted by start
```

- **Normal "no" vs error:** "no room fits" is a business outcome, so return `Optional.empty()`. "End before start" is a caller bug, so throw `IllegalArgumentException`.
- **Return ids, not internals:** callers get a `Booking` record (immutable), never the internal map, so they cannot break the invariant.
- **Name methods after actions in the requirements** (`book`, `cancel`), not after data structures (`putInMap`).

## 7. Step 5: code the core (the full program)
> **In one line:** code the entities, then the service, then a demo `main`, then tests; keep every method short.
>
> **Picture:** building a car: chassis first, then engine, then a test drive around the car park.

The program contains the design, a demo, a **test driver** (one test per requirement) and four **mutants** (copies with one bug each) to prove the tests are strong enough.

```java
import java.util.*;                                            // List, Map, Optional, TreeMap
import java.util.function.*;                                   // Supplier, Predicate

public class MeetingRoomLld {                                  // Day 1: a small LLD round done step by step
    record Room(String id, int capacity) {}                    // entity: a room and how many people fit
    record Booking(int id, String roomId, int start, int end, String owner) {} // entity: one reservation, times in minutes, [start, end)

    interface RoomPicker { Optional<Room> pick(List<Room> free, int people); } // extension point: how to choose among free rooms

    static class SmallestFit implements RoomPicker {           // default rule: the smallest room that still fits
        public Optional<Room> pick(List<Room> free, int people) { // free = rooms with no clash
            return free.stream().filter(r -> r.capacity() >= people) // only rooms big enough
                       .min(Comparator.comparingInt(Room::capacity).thenComparing(Room::id)); // smallest, then by id for a stable answer
        }
    }

    static class BookingService {                              // the API the interviewer asked for
        final List<Room> rooms = new ArrayList<>();            // all rooms, in the order they were added
        final Map<Integer, Booking> bookings = new TreeMap<>(); // id -> booking, sorted for stable printing
        final RoomPicker picker;                               // injected strategy
        int nextId = 1;                                        // simple id generator
        BookingService(RoomPicker picker) { this.picker = picker; } // constructor injection
        void addRoom(String id, int capacity) { rooms.add(new Room(id, capacity)); } // admin API

        boolean overlaps(Booking b, int start, int end) { return b.start() < end && start < b.end(); } // half-open: touching is fine

        Optional<Booking> book(String owner, int people, int start, int end) { // book any suitable room
            validate(people, start, end);                      // reject nonsense first
            List<Room> free = new ArrayList<>();               // rooms with no clash in [start, end)
            for (Room r : rooms) {                             // check every room
                boolean clash = false;                         // assume free
                for (Booking b : bookings.values()) if (b.roomId().equals(r.id()) && overlaps(b, start, end)) clash = true; // same room, overlapping time
                if (!clash) free.add(r);                       // keep the free ones
            }
            Optional<Room> chosen = picker.pick(free, people); // the strategy decides
            if (chosen.isEmpty()) return Optional.empty();     // nothing fits: say so, don't throw
            Booking b = new Booking(nextId++, chosen.get().id(), start, end, owner); // create the booking
            bookings.put(b.id(), b);                           // store it
            return Optional.of(b);                             // hand it back
        }

        void validate(int people, int start, int end) {        // input rules from the requirements
            if (people <= 0) throw new IllegalArgumentException("people must be positive"); // at least one person
            if (start < 0 || end > 24 * 60 || start >= end) throw new IllegalArgumentException("bad time range"); // inside one day, non-empty
        }

        boolean cancel(int bookingId) { return bookings.remove(bookingId) != null; } // true when something was removed

        List<Booking> forRoom(String roomId) {                 // read API: a room's schedule
            List<Booking> out = new ArrayList<>();             // result
            for (Booking b : bookings.values()) if (b.roomId().equals(roomId)) out.add(b); // filter by room
            out.sort(Comparator.comparingInt(Booking::start)); // by start time
            return out;                                        // the schedule
        }
    }

    // ---------- mutants: each one injects one realistic bug ----------
    static class ClosedIntervals extends BookingService {     // bug: 10:00-11:00 and 11:00-12:00 counted as a clash
        ClosedIntervals() { super(new SmallestFit()); }       // same strategy
        @Override boolean overlaps(Booking b, int s, int e) { return b.start() <= e && s <= b.end(); } // <= instead of <
    }
    static class FirstFit extends BookingService {             // bug: ignores the strategy and takes the first room that fits
        FirstFit() { super((free, p) -> free.stream().filter(r -> r.capacity() >= p).findFirst()); } // wastes big rooms
    }
    static class CancelDoesNothing extends BookingService {   // bug: cancel reports success but keeps the booking
        CancelDoesNothing() { super(new SmallestFit()); }     // same strategy
        @Override boolean cancel(int id) { return bookings.containsKey(id); } // forgets to remove
    }
    static class NoValidation extends BookingService {        // bug: accepts end <= start
        NoValidation() { super(new SmallestFit()); }          // same strategy
        @Override void validate(int p, int s, int e) { }      // checks nothing
    }

    // ---------- test driver ----------
    static BookingService fresh(Supplier<BookingService> make) { // the same three rooms for every test
        BookingService s = make.get();                         // new service
        s.addRoom("Big", 12); s.addRoom("Small", 4); s.addRoom("Mid", 8); // added out of size order on purpose
        return s;                                              // ready
    }
    static final Map<String, Predicate<Supplier<BookingService>>> TESTS = new LinkedHashMap<>(); // name -> test, in order
    static {                                                   // the tests, each one a requirement
        TESTS.put("picks the smallest room that fits", m -> fresh(m).book("asha", 3, 600, 660).get().roomId().equals("Small")); // 3 people -> Small
        TESTS.put("clash moves to the next room", m -> { var s = fresh(m); s.book("a", 3, 600, 660); return s.book("b", 3, 630, 690).get().roomId().equals("Mid"); }); // Small is busy
        TESTS.put("touching bookings share a room", m -> { var s = fresh(m); s.book("a", 3, 600, 660); return s.book("b", 3, 660, 720).get().roomId().equals("Small"); }); // [600,660) and [660,720)
        TESTS.put("too many people -> empty", m -> fresh(m).book("a", 13, 600, 660).isEmpty()); // no room for 13
        TESTS.put("cancel frees the room", m -> { var s = fresh(m); int id = s.book("a", 3, 600, 660).get().id(); s.cancel(id); return s.book("b", 3, 600, 660).get().roomId().equals("Small"); }); // reuse
        TESTS.put("cancel twice -> false", m -> { var s = fresh(m); int id = s.book("a", 3, 600, 660).get().id(); return s.cancel(id) && !s.cancel(id); }); // idempotent answer
        TESTS.put("end before start is rejected", m -> { try { fresh(m).book("a", 2, 700, 600); return false; } catch (IllegalArgumentException e) { return true; } }); // validation
        TESTS.put("schedule is sorted by start", m -> { var s = fresh(m); s.book("a", 3, 900, 960); s.book("b", 3, 600, 660); var l = s.forRoom("Small"); return l.size() == 2 && l.get(0).start() == 600; }); // read API
    }
    static int failures(Supplier<BookingService> make, boolean print) { // runs every test, returns how many failed
        int bad = 0;                                           // failure count
        for (var t : TESTS.entrySet()) {                       // each test
            boolean ok;                                        // result of this test
            try { ok = t.getValue().test(make); } catch (RuntimeException e) { ok = false; } // a crash counts as a failure
            if (!ok) bad++;                                    // count it
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show each result
        }
        return bad;                                            // 0 means all passed
    }

    public static void main(String[] args) {                   // demo, then tests, then mutants
        BookingService s = fresh(() -> new BookingService(new SmallestFit())); // the real design
        System.out.println("demo:");                           // a short story
        System.out.println("  " + s.book("asha", 3, 600, 660).orElseThrow()); // 10:00-11:00, 3 people
        System.out.println("  " + s.book("ravi", 6, 600, 690).orElseThrow()); // overlaps, needs 6
        System.out.println("  " + s.book("meena", 4, 660, 720).orElseThrow()); // starts when asha ends
        System.out.println("  13 people: " + s.book("all", 13, 600, 660)); // nothing fits
        System.out.println("tests on the real design:");       // every requirement
        int bad = failures(() -> new BookingService(new SmallestFit()), true); // print each line
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // do the tests catch real bugs?
        Map<String, Supplier<BookingService>> mutants = new LinkedHashMap<>(); // name -> factory
        mutants.put("closed intervals (<=)", ClosedIntervals::new); // bug 1
        mutants.put("first fit instead of smallest", FirstFit::new); // bug 2
        mutants.put("cancel does not remove", CancelDoesNothing::new); // bug 3
        mutants.put("no input validation", NoValidation::new);   // bug 4
        for (var m : mutants.entrySet()) {                     // run the same tests on each mutant
            int f = failures(m.getValue(), false);             // how many tests noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // a survivor means a missing test
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  Booking[id=1, roomId=Small, start=600, end=660, owner=asha]
  Booking[id=2, roomId=Mid, start=600, end=690, owner=ravi]
  Booking[id=3, roomId=Small, start=660, end=720, owner=meena]
  13 people: Optional.empty
tests on the real design:
  pass  picks the smallest room that fits
  pass  clash moves to the next room
  pass  touching bookings share a room
  pass  too many people -> empty
  pass  cancel frees the room
  pass  cancel twice -> false
  pass  end before start is rejected
  pass  schedule is sorted by start
  8/8 passed
mutants (each must be killed by at least one test):
  closed intervals (<=): killed by 1 test(s)
  first fit instead of smallest: killed by 5 test(s)
  cancel does not remove: killed by 2 test(s)
  no input validation: killed by 1 test(s)
```

## 8. Dry run of the demo
> **In one line:** follow each `book` call by hand to see why each room was chosen.
>
> **Picture:** a referee replaying the match in slow motion.

Rooms: Big (12), Small (4), Mid (8).

| Call | Clashing rooms | Free rooms that fit | Smallest fit | Result |
|---|---|---|---|---|
| asha, 3 people, 600–660 | none | Big, Small, Mid | Small (4) | booking 1 in Small |
| ravi, 6 people, 600–690 | Small (600–660 overlaps) | Big, Mid | Mid (8) | booking 2 in Mid |
| meena, 4 people, 660–720 | Mid (600–690 overlaps 660–720); Small? `600 < 720` and `660 < 660` is false, so no clash | Big, Small | Small (4) | booking 3 in Small |
| all, 13 people, 600–660 | Small, Mid | none fits 13 | none | `Optional.empty` |

## 9. Step 6: extensibility, the follow-up questions
> **In one line:** expect "now add X"; a good design adds X with a new class, not by editing ten old ones.
>
> **Picture:** a power strip: plug in a new device without rewiring the house.

| Likely follow-up | Change in this design |
|---|---|
| "Prefer rooms on my floor" | new `RoomPicker` implementation; `BookingService` is untouched (open–closed principle) |
| "Rooms have equipment (projector)" | add a field to `Room`; a picker filters by it |
| "Recurring weekly meetings" | a `Recurrence` that expands into several `book` calls, all or nothing |
| "Many users at once" | make `book` atomic: a lock per room or one `synchronized` method (Day 5) |
| "Notify people on cancel" | an observer list in `BookingService` (Day 3) |
| "Faster clash checks" | per room, a `TreeMap<start, Booking>` and check only `floorEntry`/`ceilingEntry`: O(log n) instead of O(n) |

## 10. Proving your design with a test driver and mutants
> **In one line:** one small test per requirement, then break the code on purpose and check that some test notices.
>
> **Picture:** a fire drill: you set off the alarm on purpose to check that everyone reacts.

- Each test is named after a requirement ("touching bookings share a room"), so a failure tells you which rule broke.
- A **mutant** changes one thing: `<` to `<=`, skipping a removal, skipping validation, ignoring the strategy. If all tests still pass, the mutant **survived**, and a test is missing.
- In the output above every mutant was killed. The closed-interval mutant was caught only by the "touching bookings" test: without that one edge-case test, a real bug would slip through.
- In an interview, say this out loud: "These are my test cases: happy path, clash, touching boundary, too big, cancel, cancel twice, invalid input, ordering."

## 11. The concurrency angle: two people booking the same room
> **In one line:** today's `BookingService` is correct for one caller at a time; two callers at once can both get the same room, so name the race and one fix.
>
> **Picture:** two people tapping "book" on the last free room in the same second.

**The race, step by step:**

| Step | Thread A (Asha, 10:00–11:00) | Thread B (Ravi, 10:30–11:30) | Bookings |
|---|---|---|---|
| 1 | scans rooms: R1 is free | | none |
| 2 | | scans rooms: R1 is free | none |
| 3 | stores booking 1 in R1 | | Asha in R1 |
| 4 | | stores booking 2 in R1 | Asha and Ravi in R1: double booking |

Two more problems hide in the same code: `nextId++` is not atomic (two bookings can get the same id), and `TreeMap` is not safe to change from two threads (it can corrupt itself).

**Fixes, from simplest to most scalable:**

- **One lock:** mark `book` and `cancel` `synchronized`. The scan and the store become one step. Simple and correct; fine for one office.
- **A lock per room:** pick a candidate room, lock it, re-check for clashes, then store. Different rooms are booked in parallel. Re-checking after locking is essential, because the scan happened before the lock.
- **The database decides:** a unique constraint or an exclusion constraint on (room, time range) makes the second insert fail; the service retries with the next room.
- Ids come from an `AtomicInteger` or the database.

**What to say in the interview:** "The check-then-act in `book` is a race. I'll make it atomic with a lock per room and re-check after locking. Across several servers I'd let the database reject overlaps." Day 5 covers locks, ordering and compare-and-set in full.

## 12. Common mistakes
> **In one line:** the slips that cost the most marks in LLD rounds.
>
> **Picture:** potholes marked on a road map.

- **Coding before asking questions:** you build the wrong thing and run out of time.
- **One giant class** with every field and method: no clear responsibilities, impossible to extend.
- **Classes for everything:** `RoomIdGenerator`, `RoomValidator`, `RoomFactoryManager` for a ten-line problem; keep it as simple as the requirements allow.
- **Exposing internals:** returning the internal `Map` lets callers add overlapping bookings.
- **Exceptions for normal outcomes** ("room full") or silent `null` returns; use `Optional` or a result type.
- **Closed intervals by accident** (`<=`), which rejects back-to-back meetings.
- **No demo or tests:** the interviewer cannot see that it works.
- **Patterns without a reason:** say which change a pattern protects you from.

## 13. Every-corner checklist
> **In one line:** tick each item before you say "done".
>
> **Picture:** a pilot's pre-flight checklist.

- [ ] Requirements written, with out-of-scope items.
- [ ] Entities named after nouns; each class has one job.
- [ ] A class diagram (even a rough one).
- [ ] Public API: inputs, outputs, normal "no" vs error decided.
- [ ] Invariants named and enforced in one place.
- [ ] Edge cases: zero, negative, empty, boundary (touching intervals), too big, duplicate action (cancel twice).
- [ ] Ids generated in one place; immutable data returned.
- [ ] Extension points (interfaces) where change is likely.
- [ ] Concurrency stated: single-threaded, or how it would be made safe.
- [ ] Demo `main` runs; tests named after requirements; mutants killed.

## 14. Interview questions with answers
> **In one line:** short answers to the questions interviewers ask about the approach itself.
>
> **Picture:** flashcards before an exam.

1. **What is the difference between LLD and HLD?** HLD picks servers, databases, queues and how they talk; LLD designs the classes, methods and data inside one service.
2. **What do you do in the first five minutes?** Ask about users, actions, rules, scale and concurrency, and write the agreed requirements plus what is out of scope.
3. **How do you find the classes?** Nouns with data become entities (records), verbs become methods, and rules that may change become interfaces.
4. **When do you use a record instead of a class?** For immutable data with no behaviour beyond simple derived values: `Room`, `Booking`, `Money`.
5. **Should `Booking` hold a `Room` object or a room id?** An id keeps records small and avoids stale copies; hold the object when you often need its fields and it never changes.
6. **When should a method throw, and when return `Optional`?** Throw for caller mistakes (invalid input); return `Optional` or a result for normal business outcomes ("no room").
7. **What is an invariant? Give one here.** A rule that must always hold: no two bookings of one room overlap. Only `BookingService.book` creates bookings, so it is enforced in one place.
8. **Why half-open intervals?** `[start, end)` makes back-to-back meetings not clash and makes lengths simply `end - start`.
9. **How do you show extensibility?** Point to an interface (`RoomPicker`) and show that a new rule is a new class, with no change to the service.
10. **How do you test without JUnit in an interview?** A `main` with named checks per requirement, printing pass/fail; mention that in real code these become JUnit tests.
11. **What is mutation testing?** Changing the code slightly on purpose; good tests fail. Tools such as PIT do it automatically in real projects.
12. **How do you manage time if you are behind?** Get one happy path working end to end, then add edge cases; say clearly what is left and how you would do it.
13. **How detailed should the class diagram be?** Main classes, key fields and methods, and relationships; skip getters and obvious details.
14. **How do you make the clash check faster?** Keep bookings per room in a `TreeMap` by start time and check only the neighbours of the new interval: O(log n).

## 15. Scenario-based questions
> **In one line:** real interview moments and what to say.
>
> **Picture:** a rehearsal before the real show.

1. **The interviewer says only "design a parking lot" and stays silent. What do you do?** Propose requirements yourself ("cars, bikes and trucks; spots of three sizes; ticket on entry; pay on exit; multiple floors") and ask "is that the right scope?"
2. **Halfway through, they add "rooms can be booked by teams, and a team booking must get adjacent rooms". How do you react?** Restate it, say which classes change (a new picker that looks at room positions), and keep the existing API.
3. **Your code compiles but you have 10 minutes left and no tests.** Write a demo `main` with the happy path and the two most dangerous edge cases (overlap boundary, invalid input), and talk through the rest.
4. **The interviewer asks "why not put everything in one class? It's shorter."** Explain responsibilities: entities hold data, the service holds the rules, the picker holds the changeable policy; each can change without breaking the others.
5. **They ask "what happens if two people book the last room at the same moment?"** Today it is single-threaded; for concurrency, make the check-and-insert atomic (a lock per room, or `synchronized book`), as on Day 5.
6. **They ask for persistence.** Add a `BookingRepository` interface with an in-memory implementation now and a database one later; the service depends on the interface.
7. **They say "your `book` is O(rooms × bookings)". Is it a problem?** For an office it is fine; for millions of bookings, index by room with a sorted map.
8. **You realise mid-way that `Booking` should hold the people count too.** Say so, add the field, and update the one place that creates bookings; records make this a small change.
9. **"Two people booked the same room for overlapping times through two servers."** The check and the insert ran separately on each server. Do both in one atomic step: a database exclusion constraint or a conditional insert, not an in-memory lock.
10. **"A 10:00–11:00 meeting blocks an 11:00–12:00 one."** The overlap test uses `<=`. Use half-open intervals: `a.start < b.end && b.start < a.end`.
11. **"The interviewer adds recurring meetings."** Store the rule (weekly on Mondays, until a date) and expand occurrences in a window when checking clashes; exceptions (one cancelled week) are stored separately.
12. **"You ran out of time before writing tests."** Name the three you would write first (a clash, a touching boundary, an invalid interval) and show one; it signals the habit even when time is short.

## 16. Practice tasks
> **In one line:** small exercises that use today's steps.
>
> **Picture:** practice laps before the race.

1. Write the requirements (with out-of-scope items) for "design a library book reservation system" in five minutes.
2. Add a `PreferFloor` picker to the program and a test that proves it chooses a room on the requested floor.
3. Write a fifth mutant for the program that the current tests do NOT kill, then add the missing test.
4. Change the clash check to use a `TreeMap` per room and confirm all eight tests still pass.

## 17. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** a sticky note on your monitor.

- Six steps: **requirements → entities → class diagram → APIs → code → test and extend**.
- Records for data, a service for rules, interfaces for what will change.
- Normal "no" = `Optional`; caller bug = exception.
- Half-open intervals; name the invariant and enforce it in one place.
- Test per requirement; mutants prove the tests catch real bugs.

## 18. Audit additions (5 Dec 2026): corners, internals and a second dry run
> **In one line:** the boundary rule behind every booking design: half-open intervals `[start, end)` make back-to-back meetings legal and touching meetings never clash.
>
> **Picture:** a meeting room door: one group walks out at 11:00 as the next walks in at 11:00, and nobody is in the room twice.

**Corners the round often probes:**

| Corner | Wrong answer | Right answer |
|---|---|---|
| A meeting ending at 11:00 and one starting at 11:00 | clash | no clash with `[start, end)`: overlap is `a.start < b.end && b.start < a.end` |
| start equal to end | accept a zero-length booking | reject it in the constructor (invariant) |
| end before start | silently swap | reject: the caller has a bug |
| times in different time zones | compare local clock values | store instants (or one zone) and convert at the edges |
| "find a free room" with many rooms | first room that is free now | first room free for the *whole* interval, checked atomically with the booking |

**Internals, run on JDK 21:** the overlap test on the cases that trip people up.

```java
public class OverlapCheck {                                                     // half-open interval overlap
    record Slot(int start, int end) {                                           // minutes since midnight
        Slot { if (end <= start) throw new IllegalArgumentException("end must be after start"); } // invariant
        boolean overlaps(Slot o) { return start < o.end && o.start < end; }     // the one-line rule
    }
    public static void main(String[] args) {                                    // entry point
        int[][] cases = {{600, 660, 660, 720}, {600, 660, 659, 720}, {600, 720, 630, 650}, {630, 650, 600, 720}, {600, 660, 540, 600}}; // a.start, a.end, b.start, b.end
        System.out.println("== DR2");                                           // marker for the dry-run table
        System.out.println("| A | B | a.start < b.end | b.start < a.end | Overlap? |"); // header
        System.out.println("|---|---|---|---|---|");                           // separator
        for (int[] c : cases) {                                                 // each pair
            Slot a = new Slot(c[0], c[1]), b = new Slot(c[2], c[3]);            // build both slots
            System.out.println("| " + c[0] + "-" + c[1] + " | " + c[2] + "-" + c[3] + " | " + (a.start() < b.end()) + " | " + (b.start() < a.end()) + " | " + a.overlaps(b) + " |"); // one row
        }
        try { new Slot(600, 600); } catch (IllegalArgumentException e) { System.out.println("600-600 rejected: " + e.getMessage()); } // zero length
    }
}
```

```text
?
```

**Dry run 2: the overlap rule on boundary cases** (copied from the output above)

<!-- rows:DR2 -->

Both conditions must be true. Touching at 660 (11:00) makes the second condition false, so back-to-back meetings are fine, and containment (row 3 and 4) is caught both ways round.
