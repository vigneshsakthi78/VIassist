# Low-Level Design Flashcards (cumulative)

**How to use:** read the question, say your answer out loud (or write it), then open the answer. Mark the ones you missed and come back to them tomorrow (spaced repetition: you remember best what you almost forgot).

Answers are hidden inside ▶ **Answer** arrows (GitHub, VS Code preview and Obsidian fold them; a plain editor shows them directly below the question).

_Built from the interview sections of every LLD day note and practice set._

**Total cards: 443**

## LLD Day 1: How to Approach an LLD (Machine Coding) Round
> **In one line:** the questions an interviewer asks about Day 1, with short answers.
>
> **Picture:** a stack of index cards with Day 1 written on the corner.

_Source: [day-01-approach-an-lld-round.md](../day-01-approach-an-lld-round.md)_

**1. What is the difference between LLD and HLD?**
<details><summary>Answer</summary>

HLD picks servers, databases, queues and how they talk; LLD designs the classes, methods and data inside one service.

</details>

**2. What do you do in the first five minutes?**
<details><summary>Answer</summary>

Ask about users, actions, rules, scale and concurrency, and write the agreed requirements plus what is out of scope.

</details>

**3. How do you find the classes?**
<details><summary>Answer</summary>

Nouns with data become entities (records), verbs become methods, and rules that may change become interfaces.

</details>

**4. When do you use a record instead of a class?**
<details><summary>Answer</summary>

For immutable data with no behaviour beyond simple derived values: `Room`, `Booking`, `Money`.

</details>

**5. Should `Booking` hold a `Room` object or a room id?**
<details><summary>Answer</summary>

An id keeps records small and avoids stale copies; hold the object when you often need its fields and it never changes.

</details>

**6. When should a method throw, and when return `Optional`?**
<details><summary>Answer</summary>

Throw for caller mistakes (invalid input); return `Optional` or a result for normal business outcomes ("no room").

</details>

**7. What is an invariant? Give one here.**
<details><summary>Answer</summary>

A rule that must always hold: no two bookings of one room overlap. Only `BookingService.book` creates bookings, so it is enforced in one place.

</details>

**8. Why half-open intervals?**
<details><summary>Answer</summary>

`[start, end)` makes back-to-back meetings not clash and makes lengths simply `end - start`.

</details>

**9. How do you show extensibility?**
<details><summary>Answer</summary>

Point to an interface (`RoomPicker`) and show that a new rule is a new class, with no change to the service.

</details>

**10. How do you test without JUnit in an interview?**
<details><summary>Answer</summary>

A `main` with named checks per requirement, printing pass/fail; mention that in real code these become JUnit tests.

</details>

**11. What is mutation testing?**
<details><summary>Answer</summary>

Changing the code slightly on purpose; good tests fail. Tools such as PIT do it automatically in real projects.

</details>

**12. How do you manage time if you are behind?**
<details><summary>Answer</summary>

Get one happy path working end to end, then add edge cases; say clearly what is left and how you would do it.

</details>

**13. How detailed should the class diagram be?**
<details><summary>Answer</summary>

Main classes, key fields and methods, and relationships; skip getters and obvious details.

</details>

**14. How do you make the clash check faster?**
<details><summary>Answer</summary>

Keep bookings per room in a `TreeMap` by start time and check only the neighbours of the new interval: O(log n).

</details>

## LLD Day 2: OOP and SOLID Applied in an LLD Round
> **In one line:** the questions an interviewer asks about Day 2, with short answers.
>
> **Picture:** a stack of index cards with Day 2 written on the corner.

_Source: [day-02-oop-solid-in-lld.md](../day-02-oop-solid-in-lld.md)_

**1. Explain SRP with a real example.**
<details><summary>Answer</summary>

An `OrderManager` that prices, charges, saves and emails has four reasons to change; split it into a calculator, payment methods, a repository and a mailer, coordinated by a thin service.

</details>

**2. How does OCP show up in code?**
<details><summary>Answer</summary>

As an interface with several implementations chosen at run time; adding a feature adds a class instead of editing an `if`-chain.

</details>

**3. Give an LSP violation that compiles.**
<details><summary>Answer</summary>

A wallet subclass that throws on low balance when the interface promises a `Declined` result; or `Square extends Rectangle`.

</details>

**4. What is ISP and why does it matter?**
<details><summary>Answer</summary>

Clients should not depend on methods they do not use; fat interfaces force fake implementations that throw.

</details>

**5. DIP vs dependency injection?**
<details><summary>Answer</summary>

DIP is the principle (depend on abstractions); injection is the technique (pass the dependency in).

</details>

**6. Composition or inheritance for payment methods with cashback?**
<details><summary>Answer</summary>

Composition: a `PaymentMethod` plus a `DiscountRule` (or a decorator), not a subclass per combination.

</details>

**7. Why make `Item` a record?**
<details><summary>Answer</summary>

It is immutable data with value equality; its compact constructor validates once.

</details>

**8. How do you stop callers adding items after payment?**
<details><summary>Answer</summary>

Keep the list private, expose a read-only view, and check status inside `add`.

</details>

**9. Why use a sealed interface for the payment result?**
<details><summary>Answer</summary>

The compiler checks that the `switch` handles every case, and the type documents that "declined" is normal.

</details>

**10. Where do you create the concrete objects?**
<details><summary>Answer</summary>

In one place, the composition root (`main`, a factory, or a DI container).

</details>

**11. How do you test a service that sends emails?**
<details><summary>Answer</summary>

Inject a recording fake and assert on what it recorded.

</details>

**12. When is an interface overkill?**
<details><summary>Answer</summary>

When there is one implementation, no fake needed for tests, and no change expected.

</details>

**13. What does "closed for modification" really mean?**
<details><summary>Answer</summary>

Existing, tested code does not need edits for the new feature; it does not mean the code can never change.

</details>

**14. What is a fragile base class?**
<details><summary>Answer</summary>

A parent whose internal change breaks subclasses that depended on its behaviour.

</details>

**15. How does SOLID relate to design patterns?**
<details><summary>Answer</summary>

Patterns are ready-made applications of SOLID: strategy (OCP, DIP), adapter (ISP), decorator (OCP, SRP).

</details>

## LLD Day 3: Design Patterns for LLD Rounds (and When to Use Each)
> **In one line:** the questions an interviewer asks about Day 3, with short answers.
>
> **Picture:** a stack of index cards with Day 3 written on the corner.

_Source: [day-03-design-patterns-for-lld.md](../day-03-design-patterns-for-lld.md)_

**1. Strategy vs state?**
<details><summary>Answer</summary>

Both delegate to an interface. Strategy is chosen by the client and rarely changes itself; state objects change the context's state as part of their behaviour.

</details>

**2. Factory vs builder?**
<details><summary>Answer</summary>

A factory chooses *which* class to create; a builder controls *how* one complex object is assembled and validated.

</details>

**3. Why is an enum the best singleton in Java?**
<details><summary>Answer</summary>

The JVM guarantees one instance, thread-safe creation, and protection against reflection and serialization copies.

</details>

**4. Decorator vs inheritance?**
<details><summary>Answer</summary>

Decorators combine at run time in any order; inheritance would need a subclass per combination.

</details>

**5. Observer: push or pull?**
<details><summary>Answer</summary>

Push sends the changed data to listeners (`changed(o, from, to)`); pull sends a signal and listeners read what they need. Push is simpler; pull avoids sending large data.

</details>

**6. How do you avoid `ConcurrentModificationException` in an observer?**
<details><summary>Answer</summary>

Iterate over a copy (`List.copyOf`) or use `CopyOnWriteArrayList`.

</details>

**7. Where does chain of responsibility appear in real Java frameworks?**
<details><summary>Answer</summary>

Servlet filters, Spring Security filter chains, logging handlers.

</details>

**8. How would you add redo to the command example?**
<details><summary>Answer</summary>

A redo stack: undo pushes the command there, redo pops and re-executes, any new command clears it.

</details>

**9. When would you use an enum instead of state classes?**
<details><summary>Answer</summary>

When states have no behaviour and transitions fit in a table.

</details>

**10. What is the risk of a singleton in tests?**
<details><summary>Answer</summary>

Shared state leaks between tests; ids and caches depend on test order.

</details>

**11. What pattern is `Comparator` in `list.sort(cmp)`?**
<details><summary>Answer</summary>

Strategy: the sorting algorithm is fixed, the comparison is pluggable.

</details>

**12. What pattern is `java.io.BufferedInputStream`?**
<details><summary>Answer</summary>

Decorator: it wraps any `InputStream` and adds buffering.

</details>

**13. What pattern is `Runnable` submitted to an executor?**
<details><summary>Answer</summary>

Command: an action packaged as an object to run later.

</details>

**14. How do you make a builder enforce required fields at compile time?**
<details><summary>Answer</summary>

A step builder: each step returns an interface that only offers the next required step.

</details>

**15. Which pattern for "send email, SMS and push when an order ships"?**
<details><summary>Answer</summary>

Observer, with one listener per channel.

</details>

## LLD Day 4: UML and Modelling Relationships
> **In one line:** the questions an interviewer asks about Day 4, with short answers.
>
> **Picture:** a stack of index cards with Day 4 written on the corner.

_Source: [day-04-uml-and-relationships.md](../day-04-uml-and-relationships.md)_

**1. Aggregation vs composition?**
<details><summary>Answer</summary>

Both are "has-a". In composition the whole creates and owns the parts and they die with it; in aggregation parts exist independently and can be shared or moved.

</details>

**2. Association vs dependency?**
<details><summary>Answer</summary>

Association is a lasting reference (a field); dependency is temporary use (a parameter or local).

</details>

**3. How do you show an interface in a class diagram?**
<details><summary>Answer</summary>

`<<interface>>` on the class, and a dashed line with a hollow triangle from the implementer.

</details>

**4. What does `0..*` mean?**
<details><summary>Answer</summary>

Zero or more; `1..*` means at least one.

</details>

**5. How do you implement many-to-many in Java?**
<details><summary>Answer</summary>

Collections on both sides kept in sync by one method, or a link (association) class stored on both sides or in a registry.

</details>

**6. When do you need an association class?**
<details><summary>Answer</summary>

When the link has its own data, such as a grade, a date or a quantity.

</details>

**7. How do you enforce composition in Java?**
<details><summary>Answer</summary>

Private constructor for the part, created only by the owner, final back-reference, no public way to move it.

</details>

**8. Why prefer one-directional associations?**
<details><summary>Answer</summary>

Fewer references to keep consistent and fewer cycles.

</details>

**9. What is a sequence diagram used for in an interview?**
<details><summary>Answer</summary>

To explain the order of calls in a use case and to find missing methods or classes.

</details>

**10. What does a state diagram add?**
<details><summary>Answer</summary>

It lists every allowed transition, which turns directly into tests for allowed and forbidden moves.

</details>

**11. Is `Car` → `Wheel` composition or aggregation?**
<details><summary>Answer</summary>

It depends on the requirements: in a car-rental system wheels are part of the car (composition); in a tyre-shop system wheels move between cars (aggregation).

</details>

**12. What does the `#` symbol mean?**
<details><summary>Answer</summary>

Protected visibility.

</details>

**13. How do you show a static method?**
<details><summary>Answer</summary>

Underlined in classic UML; in mermaid, a `$` after the method.

</details>

**14. What does navigability mean?**
<details><summary>Answer</summary>

Which object can reach the other; an arrowhead shows the direction you can traverse.

</details>

## LLD Day 5: Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)
> **In one line:** the questions an interviewer asks about Day 5, with short answers.
>
> **Picture:** a stack of index cards with Day 5 written on the corner.

_Source: [day-05-concurrency-in-lld.md](../day-05-concurrency-in-lld.md)_

**1. What is a race condition?**
<details><summary>Answer</summary>

A bug where the result depends on thread timing, such as two threads both seeing a seat as free.

</details>

**2. `synchronized` vs `ReentrantLock`?**
<details><summary>Answer</summary>

Both give mutual exclusion and visibility. `ReentrantLock` adds `tryLock` with timeouts, interruptible waits, fairness and multiple conditions; it needs `unlock()` in `finally`.

</details>

**3. How do you avoid deadlock when booking several seats?**
<details><summary>Answer</summary>

Lock them in a global order (sorted seat ids), or use one coarse lock, or `tryLock` with timeout and retry.

</details>

**4. What is CAS and when is it better than a lock?**
<details><summary>Answer</summary>

An atomic "set if unchanged"; better for single-variable updates under contention because threads never block.

</details>

**5. Why is `count++` not thread-safe even with `volatile`?**
<details><summary>Answer</summary>

It is three steps (read, add, write); `volatile` gives visibility, not atomicity. Use `AtomicInteger` or a lock.

</details>

**6. Is `ConcurrentHashMap` enough to make booking safe?**
<details><summary>Answer</summary>

Only if the whole check-and-act is one atomic call (`putIfAbsent`, `compute`); separate `get` and `put` still race.

</details>

**7. What does a `CountDownLatch` do in a test?**
<details><summary>Answer</summary>

Holds many threads at a starting line and releases them together to maximise contention.

</details>

**8. How do you make a race reproducible in a test?**
<details><summary>Answer</summary>

Insert a hook in the gap and make both threads meet at a `CyclicBarrier` there.

</details>

**9. Coarse or fine-grained locks?**
<details><summary>Answer</summary>

Start coarse for correctness; go finer (per seat, per show) when contention is measured or expected.

</details>

**10. How do you handle the same booking race across many servers?**
<details><summary>Answer</summary>

A database unique constraint, `SELECT FOR UPDATE`, or an optimistic `version` column; Java locks only cover one JVM.

</details>

**11. What is a read-write lock good for?**
<details><summary>Answer</summary>

Many concurrent readers and rare writers, such as a seat map that is viewed far more than booked.

</details>

**12. What is lock contention?**
<details><summary>Answer</summary>

Threads waiting for the same lock; it lowers throughput and shows up as idle CPU with slow requests.

</details>

**13. Why unlock in reverse order?**
<details><summary>Answer</summary>

Not required for correctness, but it mirrors acquisition and keeps nested code clear; ordering *acquisition* is what prevents deadlock.

</details>

**14. What happens if a thread is interrupted while waiting in `tryLock`?**
<details><summary>Answer</summary>

It throws `InterruptedException`; restore the flag with `Thread.currentThread().interrupt()` and stop.

</details>

**15. Optimistic vs pessimistic locking?**
<details><summary>Answer</summary>

Pessimistic locks first and blocks others; optimistic proceeds and checks a version at write time, retrying on conflict. Optimistic wins when conflicts are rare.

</details>

## LLD Day 6: Design a Parking Lot
> **In one line:** the questions an interviewer asks about Day 6, with short answers.
>
> **Picture:** a stack of index cards with Day 6 written on the corner.

_Source: [day-06-parking-lot.md](../day-06-parking-lot.md) and [day-06-practice-problems.md](../day-06-practice-problems.md)_

**1. Why is `ParkingLot` a facade?**
<details><summary>Answer</summary>

Gates need two calls; the facade hides spots, tickets, strategy and fees, and enforces invariants in one place.

</details>

**2. Why not a subclass per spot type?**
<details><summary>Answer</summary>

Spots differ only by data (size), not behaviour; one class with an enum avoids duplicated code.

</details>

**3. How is the spot chosen?**
<details><summary>Answer</summary>

A `SpotStrategy`; today nearest floor, then smallest fitting size, then id.

</details>

**4. How do you add a new vehicle type, like an electric scooter?**
<details><summary>Answer</summary>

Add it to the enum; the exhaustive `switch` in `fits` will not compile until its rule is added.

</details>

**5. How is the fee computed?**
<details><summary>Answer</summary>

Started hours with ceiling division `(m + 59) / 60`, minimum one, times a per-type rate in paise.

</details>

**6. What if the lot is full?**
<details><summary>Answer</summary>

`park` returns `Optional.empty()`; the gate shows "full"; it is not exceptional.

</details>

**7. How do you stop a ticket being used twice?**
<details><summary>Answer</summary>

Remove it from `active` on exit; a second exit finds nothing and throws.

</details>

**8. How do you make it thread-safe?**
<details><summary>Answer</summary>

Make choose-and-occupy atomic with one lock; scale with per-floor locks or atomic free-spot queues.

</details>

**9. How would you find a free spot in O(1)?**
<details><summary>Answer</summary>

Keep a queue (or `TreeSet` by order) of free spots per size and floor; take from the first non-empty queue.

</details>

**10. How do you test fees without waiting hours?**
<details><summary>Answer</summary>

Pass time in, or inject a `java.time.Clock`.

</details>

**11. Where would payments go?**
<details><summary>Answer</summary>

At exit, call a `PaymentMethod` before opening the barrier; keep the ticket active if payment fails.

</details>

**12. How would you show free spots per floor on a display?**
<details><summary>Answer</summary>

Observers notified on each park/unpark, or query `freeBySize` per floor.

</details>

**13. Why record `type` on the ticket?**
<details><summary>Answer</summary>

The fee depends on it, and the exit gate should not need the vehicle again.

</details>

**14. Why store the spot id in the ticket instead of the `Spot`?**
<details><summary>Answer</summary>

Tickets are immutable records that can be printed or stored; the lot looks up the spot.

</details>

**15. Why is a charger a flag and not a new `SpotSize`?**
<details><summary>Answer</summary>

Size decides *what fits*; a charger is a feature. Mixing them would need sizes like `MEDIUM_EV`, `LARGE_EV`.

</details>

**16. Why change the `FeePolicy` signature for passes?**
<details><summary>Answer</summary>

The fee now depends on the plate; hiding a registry lookup elsewhere would be a hidden dependency.

</details>

**17. What if a pass holder loses the ticket?**
<details><summary>Answer</summary>

`lostTicket` uses the same fee policy, so the pass makes the fee 0 and only the penalty applies; decide with the business whether passes waive the penalty.

</details>

**18. Can someone exploit `lostTicket`?**
<details><summary>Answer</summary>

Only for a plate currently inside; add camera checks and ID for the car owner.

</details>

**19. How do you test the floor board without a real display?**
<details><summary>Answer</summary>

A listener that records calls, as in the test "floor board hears each change".

</details>

**20. What happens if a board listener throws?**
<details><summary>Answer</summary>

Today it would break `park`; production code catches and logs listener errors, or dispatches asynchronously.

</details>

**21. How do you keep EVs from hogging chargers after charging?**
<details><summary>Answer</summary>

An idle fee after the charge finishes, through a fee decorator that reads charger data.

</details>

**22. How do you add reservations without breaking the strategy?**
<details><summary>Answer</summary>

The strategy skips reserved spots unless the plate matches; tests cover "reserved for me" and "reserved for someone else".

</details>

**23. Which of these changes touched `ParkingLot` itself?**
<details><summary>Answer</summary>

Lost ticket and boards (new behaviour in the facade); EV spots and passes did not.

</details>

**24. How do you make lost-ticket lookup O(1)?**
<details><summary>Answer</summary>

A plate → ticket map maintained with the id map under the same lock.

</details>

**25. Where would you put the night rate's time zone?**
<details><summary>Answer</summary>

In the fee policy's constructor (`ZoneId`), injected from configuration.

</details>

**26. What would you test first after adding payments?**
<details><summary>Answer</summary>

Declined payment keeps the ticket active and the barrier closed; a retry with a card succeeds once.

</details>

## LLD Day 7: Design an Elevator System
> **In one line:** the questions an interviewer asks about Day 7, with short answers.
>
> **Picture:** a stack of index cards with Day 7 written on the corner.

_Source: [day-07-elevator-system.md](../day-07-elevator-system.md) and [day-07-practice-problems.md](../day-07-practice-problems.md)_

**1. Hall call vs car call?**
<details><summary>Answer</summary>

A hall call has a direction and needs a car chosen; a car call is a destination inside a specific car.

</details>

**2. Which movement algorithm and why?**
<details><summary>Answer</summary>

LOOK: it does not reverse while stops remain ahead, avoiding zig-zag and starvation, and it does not waste trips to the shaft end like SCAN.

</details>

**3. How do you choose which car answers?**
<details><summary>Answer</summary>

A cost function: travel distance, with a detour cost for cars moving away; ties by id.

</details>

**4. Why a `TreeSet` for stops?**
<details><summary>Answer</summary>

Sorted, no duplicates, and `higher`/`lower` find the next stop in each direction in O(log n).

</details>

**5. How do you test elevator behaviour without waiting?**
<details><summary>Answer</summary>

A tick-based simulation; tests call `tick()` and check positions and the arrival log.

</details>

**6. What state does a car have?**
<details><summary>Answer</summary>

Floor, direction, door state and stops; with more features, a state pattern (moving, doors open, maintenance, fire service).

</details>

**7. How would you add a capacity limit?**
<details><summary>Answer</summary>

Track load; when full, ignore hall calls (the dispatcher skips the car) but keep car calls so people can get out.

</details>

**8. How do you avoid starvation?**
<details><summary>Answer</summary>

LOOK guarantees each stop is reached within one sweep; for hall calls, add waiting-time to the cost.

</details>

**9. Where do patterns appear?**
<details><summary>Answer</summary>

Strategy (dispatcher), state (car modes), observer (displays), command (button presses queued).

</details>

**10. How do you make it thread-safe?**
<details><summary>Answer</summary>

A lock around controller methods, or per-car request queues with one thread per car.

</details>

**11. What if a car breaks while it has stops?**
<details><summary>Answer</summary>

Mark it out of service and re-dispatch its hall-call stops to other cars; car calls are lost (passengers re-press).

</details>

**12. How would you show the wait time on a landing?**
<details><summary>Answer</summary>

The chosen car's cost in ticks times the tick duration.

</details>

**13. Why log arrivals instead of printing?**
<details><summary>Answer</summary>

Tests compare the log; printing would make the output depend on timing.

</details>

**14. Why does a hall call at the car's current floor cost 0?**
<details><summary>Answer</summary>

The car is already there; the next tick opens the doors.

</details>

**15. Why mark the car out of service before re-dispatching?**
<details><summary>Answer</summary>

Otherwise the dispatcher might pick the same car for its own orphaned stops.

</details>

**16. What happens to passengers inside a car sent to maintenance?**
<details><summary>Answer</summary>

In reality it finishes its car calls first; model that with a DRAINING state before OUT_OF_SERVICE.

</details>

**17. Why still accept car calls in a full car?**
<details><summary>Answer</summary>

People inside must get out; refusing would trap them.

</details>

**18. How would you test fire mode timing?**
<details><summary>Answer</summary>

Count ticks until all cars are idle at floor 0, as the demo does.

</details>

**19. Should fire mode use the state pattern?**
<details><summary>Answer</summary>

Yes once modes have different rules for calls, doors and movement; an enum suffices while only calls are blocked.

</details>

**20. What if a car is in maintenance during a fire?**
<details><summary>Answer</summary>

It stays where it is; the recall only adds stop 0 for working cars.

</details>

**21. How is destination dispatch better?**
<details><summary>Answer</summary>

Fewer stops per trip by grouping passengers, at the cost of a more complex cost function.

</details>

**22. How do you avoid a thundering herd after fire reset?**
<details><summary>Answer</summary>

Calls were refused during the fire, so there is no backlog; passengers press again.

</details>

**23. How do you add load in kilograms?**
<details><summary>Answer</summary>

Store weight per boarding event; `full()` compares kilograms with the rated load.

</details>

**24. Which classes changed for these requests?**
<details><summary>Answer</summary>

The car (flags, load) and the building (mode, eligibility); the movement rule did not change.

</details>

**25. What metric shows a better dispatcher?**
<details><summary>Answer</summary>

Average and maximum waiting time per hall call in a replayed traffic pattern.

</details>

**26. How would you make maintenance reversible?**
<details><summary>Answer</summary>

`returnToService(id)` sets the flag back; the car becomes eligible on the next hall call.

</details>

## LLD Day 8: Design Splitwise (Expense Sharing)
> **In one line:** the questions an interviewer asks about Day 8, with short answers.
>
> **Picture:** a stack of index cards with Day 8 written on the corner.

_Source: [day-08-splitwise.md](../day-08-splitwise.md) and [day-08-practice-problems.md](../day-08-practice-problems.md)_

**1. Why a strategy for split types?**
<details><summary>Answer</summary>

Each type validates and computes differently; new types (shares, adjustments) are new classes.

</details>

**2. How do you handle Rs 100 split three ways?**
<details><summary>Answer</summary>

Integer paise: 34, 33, 33, with a stated rule for who gets leftover paise.

</details>

**3. How are balances stored?**
<details><summary>Answer</summary>

A map from ordered pair to amount, with only one direction per pair after netting.

</details>

**4. What does simplify debts do?**
<details><summary>Answer</summary>

Finds transfers that give everyone the same net with fewer payments; greedy largest-creditor/largest-debtor gives at most n−1.

</details>

**5. Is greedy optimal?**
<details><summary>Answer</summary>

Not always; the true minimum is NP-hard, but greedy is simple, fast and usually close.

</details>

**6. How do you check correctness of simplify?**
<details><summary>Answer</summary>

Apply the transfers to the nets and check every net becomes zero, with transfers only from debtors to creditors.

</details>

**7. Why are net balances guaranteed to sum to zero?**
<details><summary>Answer</summary>

Every debt subtracts from one person and adds to another by the same amount.

</details>

**8. How do you delete an expense?**
<details><summary>Answer</summary>

Apply its shares in reverse (creditor owes debtors), which netting turns back into the original state.

</details>

**9. How would groups work?**
<details><summary>Answer</summary>

A group owns its member list and expenses; balances can be per group or global across groups.

</details>

**10. How do you make it thread-safe?**
<details><summary>Answer</summary>

One lock (or transaction) per expense update, because several pairwise debts change together.

</details>

**11. Why record expenses if you already have balances?**
<details><summary>Answer</summary>

History, editing, auditing and recomputing balances after a bug.

</details>

**12. Where can precision still go wrong?**
<details><summary>Answer</summary>

Percent splits with fractional percents, and currency conversion; use basis points or `BigDecimal` with a stated rounding mode.

</details>

**13. How do you show "you owe" and "you are owed" for one user?**
<details><summary>Answer</summary>

Scan pairs where the user is debtor or creditor, or keep per-user indexes.

</details>

**14. What if a user leaves the group with a balance?**
<details><summary>Answer</summary>

Block leaving until settled, or transfer the balance to a settlement record.

</details>

**15. Why store computed shares on the expense?**
<details><summary>Answer</summary>

Deleting or auditing must reverse exactly what was applied, even if the split code changes later.

</details>

**16. Why should leftover paise skip weight-0 users?**
<details><summary>Answer</summary>

A weight of 0 means "pays nothing"; giving them a paisa breaks that promise.

</details>

**17. How do you show a user's total across groups?**
<details><summary>Answer</summary>

Sum their pair balances in every group, grouped by currency.

</details>

**18. Can a retry with the same id but a different amount happen?**
<details><summary>Answer</summary>

It indicates a client bug; return the stored expense and log a warning, or reject with a conflict error.

</details>

**19. What is the database version of netting?**
<details><summary>Answer</summary>

A row per ordered pair with a signed amount, or two rows updated together in one transaction.

</details>

**20. How would you test delete thoroughly?**
<details><summary>Answer</summary>

Add a random sequence of expenses, delete a random subset, and compare with a ledger built only from the remaining expenses.

</details>

**21. Why not delete by removing debts directly?**
<details><summary>Answer</summary>

Later expenses may have netted against them; reversing via netting keeps the arithmetic correct.

</details>

**22. How would group simplification interact with groups?**
<details><summary>Answer</summary>

Run it on the group's nets only; cross-group simplification needs user consent.

</details>

**23. Which patterns appear?**
<details><summary>Answer</summary>

Strategy (splits), factory (split by type), command-like events (add, delete) for the activity feed.

</details>

**24. Where is the lock now?**
<details><summary>Answer</summary>

On the ledger; with groups, a lock per group allows parallel updates in different groups.

</details>

**25. What new validation did groups add?**
<details><summary>Answer</summary>

Payer and participants must be members.

</details>

**26. How do you migrate old data to groups?**
<details><summary>Answer</summary>

Put existing expenses into a default "non-group" group, keeping keys unique.

</details>

## LLD Day 9: Design BookMyShow Seat Booking (with Concurrency)
> **In one line:** the questions an interviewer asks about Day 9, with short answers.
>
> **Picture:** a stack of index cards with Day 9 written on the corner.

_Source: [day-09-bookmyshow-seat-booking.md](../day-09-bookmyshow-seat-booking.md) and [day-09-practice-problems.md](../day-09-practice-problems.md)_

**1. Why hold seats before payment?**
<details><summary>Answer</summary>

Payment takes time; without a hold, the seat could be sold to someone else while the first user pays.

</details>

**2. How do you stop double booking?**
<details><summary>Answer</summary>

Make "check all seats free + mark held" atomic: a per-show lock in one JVM, a conditional update or unique constraint in a database.

</details>

**3. Why a lock per show, not per seat?**
<details><summary>Answer</summary>

A multi-seat hold needs all its seats at once; per-show locking is simple and avoids deadlock; per-seat locks would need ordered locking (Day 5).

</details>

**4. How are holds released?**
<details><summary>Answer</summary>

On expiry (lazy check plus an optional sweeper), on payment decline, or on explicit cancel.

</details>

**5. What if two confirms for one hold arrive together?**
<details><summary>Answer</summary>

`ConcurrentHashMap.remove` lets only one take the hold; the other gets "already used".

</details>

**6. Why not hold the lock during payment?**
<details><summary>Answer</summary>

It would block the whole show for seconds; use a payment-in-progress state instead.

</details>

**7. How do you scale to a big release with millions of users?**
<details><summary>Answer</summary>

Shard by show, keep seat maps in Redis with per-seat atomic operations, queue users in a virtual waiting room, and rate-limit.

</details>

**8. How would you test expiry?**
<details><summary>Answer</summary>

Pass time in (or inject a `Clock`) and test minute 9 vs minute 10.

</details>

**9. How do you price seats?**
<details><summary>Answer</summary>

Category price today; a `PricingStrategy` for dynamic pricing.

</details>

**10. What is the refund policy?**
<details><summary>Answer</summary>

Full refund here; a strategy based on time before the show in the practice set.

</details>

**11. What happens if the server crashes after charging but before booking?**
<details><summary>Answer</summary>

Store a payment record first; a reconciliation job books or refunds based on the gateway's status (idempotent with the hold id as the payment reference).

</details>

**12. How do you show live seat maps to thousands of viewers?**
<details><summary>Answer</summary>

Read from a cache updated on each state change, pushed over WebSockets; reads do not take the show lock.

</details>

**13. Why `Optional.empty()` for a taken seat instead of an exception?**
<details><summary>Answer</summary>

It is a normal outcome the UI must handle ("seat just taken").

</details>

**14. How do you avoid lost ids under concurrency?**
<details><summary>Answer</summary>

`AtomicInteger` or database sequences.

</details>

**15. Why compute the price at hold time?**
<details><summary>Answer</summary>

The user must pay the price they saw; demand may change while they pay.

</details>

**16. Should held seats count towards demand?**
<details><summary>Answer</summary>

Either choice is fine if stated; counting them reacts faster but can be gamed by holding seats.

</details>

**17. Why undo the tentative hold instead of checking first?**
<details><summary>Answer</summary>

Checking the gap rule needs the map *as it would be*; tentative marking under the lock is the simplest correct way.

</details>

**18. What stops PAYING seats being locked forever?**
<details><summary>Answer</summary>

A PAYING timeout plus reconciliation with the gateway's payment status.

</details>

**19. How do you test the payment-in-progress race without threads?**
<details><summary>Answer</summary>

Use a fake gateway that performs the competing action inside `charge`, as the test does.

</details>

**20. Where do coupons go in the flow?**
<details><summary>Answer</summary>

At confirm, before charging; store the applied discount on the booking for refunds.

</details>

**21. How do refunds interact with coupons?**
<details><summary>Answer</summary>

Refund what was actually paid; the coupon may or may not be restored, by policy.

</details>

**22. What metric tells you the waiting room is working?**
<details><summary>Answer</summary>

Booking-service latency and error rate stay flat while arrivals spike.

</details>

**23. Why must a coupon's use count be atomic?**
<details><summary>Answer</summary>

Two users could both see "1 use left" and both redeem it.

</details>

**24. Which classes changed for these requests?**
<details><summary>Answer</summary>

The show (states, gap rule, payment steps) and two new strategies; the search and catalogue did not change.

</details>

**25. What happens to a waitlisted user who does not respond?**
<details><summary>Answer</summary>

Their special hold expires and the seats go to the next user or back to general sale.

</details>

**26. How do you handle partial cancellation (cancel 1 of 3 seats)?**
<details><summary>Answer</summary>

Release only that seat, refund its share by the policy, and keep the booking with fewer seats; check the gap rule again if required.

</details>

## LLD Day 10: Design an LRU/LFU Cache Library
> **In one line:** the questions an interviewer asks about Day 10, with short answers.
>
> **Picture:** a stack of index cards with Day 10 written on the corner.

_Source: [day-10-lru-lfu-cache.md](../day-10-lru-lfu-cache.md) and [day-10-practice-problems.md](../day-10-practice-problems.md)_

**1. Why separate the cache from the eviction policy?**
<details><summary>Answer</summary>

Strategy pattern: the cache's bookkeeping stays the same; policies can be swapped or added.

</details>

**2. How is LRU O(1)?**
<details><summary>Answer</summary>

Hash map to find the node, doubly linked list to move it or drop the tail.

</details>

**3. How is LFU O(1)?**
<details><summary>Answer</summary>

Buckets by count with recency order, plus the minimum count.

</details>

**4. LRU vs LFU?**
<details><summary>Answer</summary>

LRU suits recency-heavy access; LFU suits stable popularity. Scans hurt LRU; old favourites hurt LFU.

</details>

**5. Why must `get` be synchronized?**
<details><summary>Answer</summary>

It changes the policy's lists; concurrent reads would corrupt them.

</details>

**6. What does `LinkedHashMap` give you?**
<details><summary>Answer</summary>

Access-order iteration and `removeEldestEntry`: a ready LRU map.

</details>

**7. How do you test an eviction policy?**
<details><summary>Answer</summary>

Exact sequences with known victims, ties, updates, removes, and invariant checks.

</details>

**8. What is a cache stampede?**
<details><summary>Answer</summary>

Many threads miss the same key and all load it; fix with per-key single-flight loading.

</details>

**9. How do you add TTL?**
<details><summary>Answer</summary>

Store expiry per entry; treat expired as a miss; remove lazily or with a sweeper.

</details>

**10. What is the hit ratio and why track it?**
<details><summary>Answer</summary>

Hits over all lookups; it tells you whether the cache is useful and sized well.

</details>

**11. Why reject null values?**
<details><summary>Answer</summary>

`get` returning `Optional.empty()` must mean "missing"; null values would be ambiguous.

</details>

**12. How would you limit by memory instead of count?**
<details><summary>Answer</summary>

A weigher per entry and a total weight; evict until it fits.

</details>

**13. What is W-TinyLFU?**
<details><summary>Answer</summary>

Caffeine's policy: a small LRU window plus a frequency sketch to admit only items likely to be reused.

</details>

**14. Why listeners on eviction?**
<details><summary>Answer</summary>

To close resources, write back dirty data, or record metrics.

</details>

**15. Why inject the clock for TTL?**
<details><summary>Answer</summary>

Tests can move time instantly and check exact boundaries.

</details>

**16. Lazy expiry or a sweeper?**
<details><summary>Answer</summary>

Lazy is simple and exact for reads; a sweeper frees memory for keys nobody reads again. Use both.

</details>

**17. Why remove a failed future?**
<details><summary>Answer</summary>

Otherwise every later caller gets the cached failure forever.

</details>

**18. What does `CompletableFuture.join` do on failure?**
<details><summary>Answer</summary>

Throws a `CompletionException` wrapping the cause.

</details>

**19. Can single-flight deadlock?**
<details><summary>Answer</summary>

If a loader calls `getOrLoad` for the same key recursively; guard against recursive loads.

</details>

**20. Should TTL reset on read?**
<details><summary>Answer</summary>

"Expire after write" vs "expire after access" are both valid; sessions often use access-based expiry.

</details>

**21. How does FIFO compare with LRU on hit ratio?**
<details><summary>Answer</summary>

Usually lower, but cheaper and with no read-side locking.

</details>

**22. How do you test write-through ordering?**
<details><summary>Answer</summary>

A fake repository that fails, then check that the cache did not change.

</details>

**23. What is the danger of invalidation races?**
<details><summary>Answer</summary>

A stale value can be re-inserted after invalidation; use versions or delete-after-commit with short TTLs.

</details>

**24. How do segments affect eviction?**
<details><summary>Answer</summary>

Each segment evicts independently; a hot segment may evict while others have room.

</details>

**25. Why is `LongAdder` good for counters?**
<details><summary>Answer</summary>

Many threads increment separate cells; summing is rare, so contention is low.

</details>

**26. What does an admission filter protect against?**
<details><summary>Answer</summary>

Scans and one-hit wonders evicting genuinely popular entries.

</details>

## LLD Day 11: Design a Rate Limiter Library
> **In one line:** the questions an interviewer asks about Day 11, with short answers.
>
> **Picture:** a stack of index cards with Day 11 written on the corner.

_Source: [day-11-rate-limiter.md](../day-11-rate-limiter.md) and [day-11-practice-problems.md](../day-11-practice-problems.md)_

**1. Which algorithm would you choose for an API?**
<details><summary>Answer</summary>

Token bucket: tiny state, allows reasonable bursts, steady average rate.

</details>

**2. What is the fixed-window problem?**
<details><summary>Answer</summary>

Up to twice the limit can pass in a short span across the boundary.

</details>

**3. How does the sliding log fix it?**
<details><summary>Answer</summary>

It counts requests in the last `windowMs` from *now*, so no span exceeds the limit.

</details>

**4. Why not always use the sliding log?**
<details><summary>Answer</summary>

Memory grows with the limit per key; for large limits use the sliding window counter.

</details>

**5. How do you keep token refills exact?**
<details><summary>Answer</summary>

Integer micro-tokens and computing refills from elapsed time, never rounding per call.

</details>

**6. How do you make it thread-safe?**
<details><summary>Answer</summary>

Atomic state creation per key and a per-key lock (or CAS on an immutable state).

</details>

**7. How do you rate-limit across many servers?**
<details><summary>Answer</summary>

Shared state in Redis with an atomic script per key, or local limits with a share of the global budget.

</details>

**8. What should the client see when rejected?**
<details><summary>Answer</summary>

HTTP 429 with `Retry-After`.

</details>

**9. How do you clean up state for millions of IPs?**
<details><summary>Answer</summary>

Store states in a cache with TTL; idle keys disappear.

</details>

**10. What is a template method here?**
<details><summary>Answer</summary>

`PerKeyLimiter.tryAcquire` fixes the steps; subclasses fill in `fresh` and `decide`.

</details>

**11. How do you test a rate limiter without sleeping?**
<details><summary>Answer</summary>

Pass times as numbers; tests jump the clock.

</details>

**12. Token bucket vs leaky bucket?**
<details><summary>Answer</summary>

Token bucket allows bursts up to capacity; leaky bucket queues and outputs at a constant rate.

</details>

**13. How do you combine per-second and per-day limits?**
<details><summary>Answer</summary>

Check all, and consume from all only if all allow.

</details>

**14. Where should the limiter run?**
<details><summary>Answer</summary>

At the edge (API gateway) for cheap rejection, plus inside services for internal protection.

</details>

**15. Why can the sliding counter allow slightly more than the limit?**
<details><summary>Answer</summary>

It assumes the previous window's requests were spread evenly; a burst at the end of the previous window is under-counted.

</details>

**16. Why round the retry hint up?**
<details><summary>Answer</summary>

Rounding down makes clients retry too early and get rejected again.

</details>

**17. Where do plan limits live?**
<details><summary>Answer</summary>

In configuration or a database, cached in memory, so they change without a deploy.

</details>

**18. What is the bug in partial consumption?**
<details><summary>Answer</summary>

Rejected requests still eat into other budgets, so legitimate requests later get blocked.

</details>

**19. Why use a Lua script with Redis?**
<details><summary>Answer</summary>

Several commands run atomically, so two gateways cannot both take the last token.

</details>

**20. How do you handle Redis being down?**
<details><summary>Answer</summary>

Fail open (allow) for availability or fail closed (reject) for protection; decide per endpoint.

</details>

**21. Can idle-key cleanup reset someone's limit early?**
<details><summary>Answer</summary>

For windows and buckets, an idle key's state would be "fresh" anyway; only very long windows need care.

</details>

**22. What happens with a cost larger than the capacity?**
<details><summary>Answer</summary>

It can never succeed; reject it with a clear error.

</details>

**23. Leaky bucket or token bucket for a payment API?**
<details><summary>Answer</summary>

Token bucket with small bursts; a queue adds latency that payment clients may time out on.

</details>

**24. How would you test the distributed version?**
<details><summary>Answer</summary>

Run several limiter instances against one Redis and check that the total allowed equals the limit.

</details>

**25. Why put the allow-list in a decorator?**
<details><summary>Answer</summary>

It keeps the algorithm untouched and makes exemptions explicit and testable.

</details>

**26. What does a heavy-hitter list help with?**
<details><summary>Answer</summary>

Finding abusive clients or misconfigured integrations quickly.

</details>

## LLD Day 12: Design a Vending Machine (State Pattern)
> **In one line:** the questions an interviewer asks about Day 12, with short answers.
>
> **Picture:** a stack of index cards with Day 12 written on the corner.

_Source: [day-12-vending-machine.md](../day-12-vending-machine.md) and [day-12-practice-problems.md](../day-12-practice-problems.md)_

**1. Why the state pattern here?**
<details><summary>Answer</summary>

Every button behaves differently per state; one class per state avoids scattered `if` chains and makes new states cheap.

</details>

**2. Who owns the data, the machine or the states?**
<details><summary>Answer</summary>

The machine (context); states are stateless behaviour objects, so they can even be shared singletons.

</details>

**3. Who performs transitions?**
<details><summary>Answer</summary>

Here the machine's helpers set the next state; alternatively each state returns the next state. Pick one and be consistent.

</details>

**4. Why is greedy change wrong here?**
<details><summary>Answer</summary>

With limited coin counts, the largest coin can block a valid answer (6 with {5×1, 2×3}).

</details>

**5. What if exact change is impossible?**
<details><summary>Answer</summary>

Abort before changing anything and refund all inserted coins.

</details>

**6. Why keep inserted coins in escrow?**
<details><summary>Answer</summary>

So cancel returns the same coins and the coin box only changes on a successful sale.

</details>

**7. How do you guarantee no money is lost?**
<details><summary>Answer</summary>

Atomic sale: check everything first, then apply all changes; tests compare the coin box before and after.

</details>

**8. How would you add card payment?**
<details><summary>Answer</summary>

A `PaymentPending` state; the gateway's callback moves to dispensing or back to idle.

</details>

**9. How do you handle a dispensing motor failure?**
<details><summary>Answer</summary>

A `Dispensing` state; on failure, refund and move to `Broken` until the operator fixes it.

</details>

**10. Can a customer change their choice?**
<details><summary>Answer</summary>

Yes, while in HAS_MONEY the money is kept after any refusal.

</details>

**11. How do you add an "exact change only" light?**
<details><summary>Answer</summary>

Before accepting a note, check whether common prices could still be changed with the current coin box.

</details>

**12. Where is the Open/Closed principle visible?**
<details><summary>Answer</summary>

New states and payment types are new classes; existing states stay untouched.

</details>

**13. Enum-based state machine or classes?**
<details><summary>Answer</summary>

An enum with abstract methods works for small fixed machines; classes are better when states need dependencies or data.

</details>

**14. How would you test it?**
<details><summary>Answer</summary>

One test per cell of the state table, plus change-making edge cases and atomicity checks; mutants prove the tests catch bugs.

</details>

**15. Why does only `HasMoney` react to ticks?**
<details><summary>Answer</summary>

Only that state holds customer money; the state pattern keeps the rule in one place.

</details>

**16. Why pass `now` instead of calling the system clock?**
<details><summary>Answer</summary>

Tests become instant and exact, including boundaries.

</details>

**17. What if the card callback never comes?**
<details><summary>Answer</summary>

A timeout in `CardPending` queries the gateway; if unpaid, return to IDLE.

</details>

**18. Why check stock before charging the card?**
<details><summary>Answer</summary>

So we never charge for an item we cannot give.

</details>

**19. What makes the callback idempotent?**
<details><summary>Answer</summary>

The payment id plus the state change after dispensing; repeats find IDLE and are ignored.

</details>

**20. Where should the low-stock notification go?**
<details><summary>Answer</summary>

In the single method that decreases stock, after the decrement.

</details>

**21. Observer pitfalls?**
<details><summary>Answer</summary>

A slow or failing listener blocks the sale; call listeners asynchronously or catch their errors.

</details>

**22. How do you add a "Broken" state?**
<details><summary>Answer</summary>

A new class refusing customer buttons; operator reset leads back to IDLE.

</details>

**23. How do you test multi-item checkout atomicity?**
<details><summary>Answer</summary>

Make one item sold out and verify nothing dispensed and money returned.

</details>

**24. Why an outbox for fleet events?**
<details><summary>Answer</summary>

Network drops; the outbox stores events until they are delivered.

</details>

**25. What does reconciliation catch?**
<details><summary>Answer</summary>

Money leaks such as change not deducted or refunds counted twice.

</details>

**26. Enum states or classes for CardPending?**
<details><summary>Answer</summary>

Classes, because the state carries data (product code and payment id).

</details>

## LLD Day 13: Design a Library Management System
> **In one line:** the questions an interviewer asks about Day 13, with short answers.
>
> **Picture:** a stack of index cards with Day 13 written on the corner.

_Source: [day-13-library-management.md](../day-13-library-management.md) and [day-13-practice-problems.md](../day-13-practice-problems.md)_

**1. Why separate `Book` and `Copy`?**
<details><summary>Answer</summary>

Searching and reserving work on titles; lending, fines and loss work on physical copies.

</details>

**2. Where do the rules live?**
<details><summary>Answer</summary>

In the facade's methods (or services behind it); entities hold data and simple state.

</details>

**3. Why a `FinePolicy` interface?**
<details><summary>Answer</summary>

Fine rules change (member type, holidays); the strategy pattern isolates them.

</details>

**4. How is the due-date boundary handled?**
<details><summary>Answer</summary>

`daysBetween(due, returned)`; only positive values are charged.

</details>

**5. Why a FIFO queue for reservations?**
<details><summary>Answer</summary>

Fairness: first to ask is first served.

</details>

**6. What happens when a reserved copy is returned?**
<details><summary>Answer</summary>

It goes ON_HOLD for the queue head until `holdUntil`.

</details>

**7. How do holds expire?**
<details><summary>Answer</summary>

A daily job releases holds past their date to the next reserver or the shelf.

</details>

**8. How do you stop two desks lending the last copy?**
<details><summary>Answer</summary>

Per-title lock or a conditional database update.

</details>

**9. How would you add renewals?**
<details><summary>Answer</summary>

Allowed if nobody is waiting and the member has no fines; new due date from today or from the old due date (decide).

</details>

**10. What is a facade and why use it?**
<details><summary>Answer</summary>

One simple entry point hiding the catalogue, loans and reservations; clients stay simple.

</details>

**11. How do you make search fast for a big catalogue?**
<details><summary>Answer</summary>

An inverted index (word → titles) or a search engine; here a simple scan.

</details>

**12. How would you add notifications?**
<details><summary>Answer</summary>

Observer events (`HoldReady`, `DueSoon`, `Overdue`) consumed by email or SMS senders.

</details>

**13. What about a lost book?**
<details><summary>Answer</summary>

Mark `LOST`, close the loan, charge a replacement fee, remove from available copies.

</details>

**14. How do you test it?**
<details><summary>Answer</summary>

Fixed dates, boundary cases (due date, hold end), and mutants for each rule.

</details>

**15. Why compute the new due date from the old one?**
<details><summary>Answer</summary>

So early renewal does not shorten the loan.

</details>

**16. Why refuse renewal when someone waits?**
<details><summary>Answer</summary>

Fairness: the reserver would otherwise wait indefinitely.

</details>

**17. Why put plan numbers in data?**
<details><summary>Answer</summary>

New plans need no code changes (open/closed).

</details>

**18. What if a member changes plan mid-loan?**
<details><summary>Answer</summary>

Keep existing due dates; new rules apply to new loans and renewals.

</details>

**19. Why an observer for notifications?**
<details><summary>Answer</summary>

The library should not know about email or SMS; senders subscribe.

</details>

**20. How do you avoid duplicate overdue notices?**
<details><summary>Answer</summary>

A flag per loan (or a "last notified" date) checked by the daily job.

</details>

**21. What if the notifier fails?**
<details><summary>Answer</summary>

Retry from an outbox; never roll back the return because a text failed.

</details>

**22. How do you test the daily job?**
<details><summary>Answer</summary>

Call it with fixed dates and count events.

</details>

**23. Should renewal be allowed with unpaid fines?**
<details><summary>Answer</summary>

A policy choice; often no. Put it in the plan.

</details>

**24. What is the risk of the inverted index?**
<details><summary>Answer</summary>

It must be updated on every add, edit and delete.

</details>

**25. How do you handle a copy returned at the wrong branch?**
<details><summary>Answer</summary>

Accept it, then transfer or keep based on demand.

</details>

**26. What does an e-book change in the model?**
<details><summary>Answer</summary>

Copies become licences; no physical holds or fines.

</details>

## LLD Day 14: Design Snake and Ladder
> **In one line:** the questions an interviewer asks about Day 14, with short answers.
>
> **Picture:** a stack of index cards with Day 14 written on the corner.

_Source: [day-14-snake-and-ladder.md](../day-14-snake-and-ladder.md) and [day-14-practice-problems.md](../day-14-practice-problems.md)_

**1. What are the main classes?**
<details><summary>Answer</summary>

Board, Dice (strategy), Player, Game, and a Turn record for the log.

</details>

**2. Why a map for jumps?**
<details><summary>Answer</summary>

O(1) lookup by cell and no `if` chains; snakes and ladders are just jumps with a direction.

</details>

**3. Why forbid chains?**
<details><summary>Answer</summary>

One move = at most one jump keeps the rules clear and prevents infinite loops.

</details>

**4. How do you test a random game?**
<details><summary>Answer</summary>

Inject `FixedDice`; for random games, seed the generator.

</details>

**5. What is the overshoot rule?**
<details><summary>Answer</summary>

Stay put if the roll goes past the end; some variants bounce back.

</details>

**6. How do you represent turn order?**
<details><summary>Answer</summary>

A queue: take the front player, move, put them at the back.

</details>

**7. How would you add an extra turn on six?**
<details><summary>Answer</summary>

Do not rotate when the rule is on and the roll is six.

</details>

**8. How do you stop after a win?**
<details><summary>Answer</summary>

Store the winner and throw (or return a status) on further turns.

</details>

**9. What patterns did you use?**
<details><summary>Answer</summary>

Strategy (dice, rules), builder-style board setup, and a simple state (playing or finished).

</details>

**10. How would you support 2nd and 3rd places?**
<details><summary>Answer</summary>

Remove finished players from the queue and record the finishing order.

</details>

**11. Can the game loop forever?**
<details><summary>Answer</summary>

With snakes it can in theory, but each turn makes progress with positive probability; for simulations, cap the number of turns.

</details>

**12. How do you make the board configurable?**
<details><summary>Answer</summary>

Load size and jumps from a file or JSON and validate on build.

</details>

**13. What would change for an online version?**
<details><summary>Answer</summary>

A server-side game object, per-game single-thread processing, and turn validation by player id.

</details>

**14. What does a good machine-coding submission include?**
<details><summary>Answer</summary>

Clear classes, validation, a runnable demo, and tests for every rule.

</details>

**15. Why is the overshoot rule a strategy?**
<details><summary>Answer</summary>

Variants change one decision; the turn loop stays the same.

</details>

**16. Where does the jump happen relative to the bounce?**
<details><summary>Answer</summary>

After it, on the final cell.

</details>

**17. What state does the three-sixes rule need?**
<details><summary>Answer</summary>

The streak count and the start position, both reset when the turn passes.

</details>

**18. What if a player wins on a six?**
<details><summary>Answer</summary>

They finish; the streak resets; the next player rolls.

</details>

**19. How do you end a game with places?**
<details><summary>Answer</summary>

When one player remains, rank them last.

</details>

**20. How do you test rule variants?**
<details><summary>Answer</summary>

Scripted dice with hand-computed expectations, plus a mutant per rule.

</details>

**21. How would you add doubles with two dice?**
<details><summary>Answer</summary>

Expose both faces; the extra-turn rule checks equality.

</details>

**22. Why store the seed and roll count in a save file?**
<details><summary>Answer</summary>

To replay the same random sequence after loading.

</details>

**23. How does undo work?**
<details><summary>Answer</summary>

Command pattern: each turn stores enough to restore the previous state.

</details>

**24. How do you prevent double rolls online?**
<details><summary>Answer</summary>

Command ids and turn ownership checks on the server.

</details>

**25. How would you check a board is "fun"?**
<details><summary>Answer</summary>

Simulate many games and look at average length and spread.

</details>

**26. What breaks if two threads play turns on one game?**
<details><summary>Answer</summary>

Positions and the queue can be corrupted; one thread per game avoids it.

</details>

## LLD Day 15: Design Tic-Tac-Toe and Chess Move Validation
> **In one line:** the questions an interviewer asks about Day 15, with short answers.
>
> **Picture:** a stack of index cards with Day 15 written on the corner.

_Source: [day-15-tic-tac-toe-and-chess-moves.md](../day-15-tic-tac-toe-and-chess-moves.md) and [day-15-practice-problems.md](../day-15-practice-problems.md)_

**1. How do you check a tic-tac-toe win in O(1)?**
<details><summary>Answer</summary>

Running sums per row, column and diagonal; check only the four lines through the last move.

</details>

**2. How do you detect a draw?**
<details><summary>Answer</summary>

Count moves; when it reaches N² without a win, it is a draw.

</details>

**3. How would you model chess pieces?**
<details><summary>Answer</summary>

An enum (or class hierarchy) where each kind implements its movement pattern; the board answers questions like "is the path clear?".

</details>

**4. Enum with methods or a class hierarchy?**
<details><summary>Answer</summary>

Enum is compact for a fixed set; classes help when pieces carry state (has moved, for castling).

</details>

**5. What is the difference between pseudo-legal and legal?**
<details><summary>Answer</summary>

Legal also requires your own king to be safe afterwards.

</details>

**6. How do you check for pins?**
<details><summary>Answer</summary>

Make the move, test whether your king is attacked, unmake it.

</details>

**7. Why are pawn attacks special?**
<details><summary>Answer</summary>

Pawns move straight but attack diagonally, so attacked-square checks must use the diagonal rule.

</details>

**8. How do you check that a sliding path is clear?**
<details><summary>Answer</summary>

Step from source to target with the sign of the difference and check each square in between.

</details>

**9. How do you detect checkmate?**
<details><summary>Answer</summary>

No legal moves while in check: try every move of every piece.

</details>

**10. How would you add castling?**
<details><summary>Answer</summary>

Track whether king and rook have moved; require empty squares and no attacked squares on the king's path.

</details>

**11. How would you support undo?**
<details><summary>Answer</summary>

Store each move with the captured piece and special flags; reverse it.

</details>

**12. How would you test chess rules?**
<details><summary>Answer</summary>

Small custom positions per rule (pins, blocks, captures) plus known games; mutants for each rule.

</details>

**13. What is a bitboard?**
<details><summary>Answer</summary>

A 64-bit number per piece type; fast move generation with bit operations, used by chess engines.

</details>

**14. How would you scale an online chess service?**
<details><summary>Answer</summary>

Each game is a small state machine processed on one thread; games are sharded across servers.

</details>

**15. How do you detect checkmate?**
<details><summary>Answer</summary>

No legal moves for the side to move, and its king is in check.

</details>

**16. Why is stalemate different?**
<details><summary>Answer</summary>

No legal moves but not in check: the game is a draw.

</details>

**17. What must be true to castle?**
<details><summary>Answer</summary>

King and rook unmoved, empty squares between, king not in, through or into check.

</details>

**18. Why track a moved set instead of current squares?**
<details><summary>Answer</summary>

A piece that moved and came back has lost its castling right.

</details>

**19. When is en passant allowed?**
<details><summary>Answer</summary>

Only immediately after the opponent's double step, onto the passed-over square.

</details>

**20. Why must make–unmake restore the en passant square?**
<details><summary>Answer</summary>

Otherwise testing a move would change future rules.

</details>

**21. How do you handle promotion choice in an API?**
<details><summary>Answer</summary>

An optional parameter, defaulting to a queen.

</details>

**22. How would you speed up move generation?**
<details><summary>Answer</summary>

Generate moves per piece pattern instead of all 4096 pairs; bitboards for engines.

</details>

**23. How do you implement threefold repetition?**
<details><summary>Answer</summary>

Hash positions including side to move, castling rights and en passant square; count occurrences.

</details>

**24. How do you undo a castling move?**
<details><summary>Answer</summary>

Store a flag in the move record and move the rook back too.

</details>

## LLD Day 16: Design a Logger Framework
> **In one line:** the questions an interviewer asks about Day 16, with short answers.
>
> **Picture:** a stack of index cards with Day 16 written on the corner.

_Source: [day-16-logger-framework.md](../day-16-logger-framework.md) and [day-16-practice-problems.md](../day-16-practice-problems.md)_

**1. What are the main components?**
<details><summary>Answer</summary>

Logger (whether), Appender (where), Formatter (how), LogManager (registry and configuration).

</details>

**2. How does level inheritance work?**
<details><summary>Answer</summary>

A logger without its own level uses the nearest ancestor's; computed on each call so changes apply at once.

</details>

**3. Why use a `Supplier<String>`?**
<details><summary>Answer</summary>

The message is built only when the level is enabled, saving CPU and garbage.

</details>

**4. What is additivity?**
<details><summary>Answer</summary>

Sending a record to ancestors' appenders as well; turn it off for a separate audit log.

</details>

**5. Which patterns appear?**
<details><summary>Answer</summary>

Singleton/registry (manager), strategy (formatter), decorator (async appender), chain of responsibility (walking up the tree), observer-like fan-out to appenders.

</details>

**6. How do you make logging thread-safe?**
<details><summary>Answer</summary>

Concurrent registry, copy-on-write appender lists, synchronized or single-writer output.

</details>

**7. Why an async appender?**
<details><summary>Answer</summary>

Disk or network writes are slow; callers should not wait for them.

</details>

**8. What happens when the async queue is full?**
<details><summary>Answer</summary>

Choose: drop and count, block, or drop low levels only. Never grow without bound.

</details>

**9. How do you avoid losing logs on shutdown?**
<details><summary>Answer</summary>

`close()` drains the queue; register a shutdown hook.

</details>

**10. What if an appender throws?**
<details><summary>Answer</summary>

Catch, count, maybe report to stderr; never propagate to the caller.

</details>

**11. How do you add a request id to every line?**
<details><summary>Answer</summary>

MDC: a thread-local map copied into each record; clear it at the end of the request.

</details>

**12. Why do libraries use a facade like SLF4J?**
<details><summary>Answer</summary>

Application and libraries share one API while the backend is chosen once.

</details>

**13. How would you rotate files?**
<details><summary>Answer</summary>

A rolling appender closes the current file at a size or time boundary and opens a new one, deleting the oldest.

</details>

**14. How do you test a logger?**
<details><summary>Answer</summary>

In-memory appenders, a fixed clock, and checks on exact lines; a multi-threaded stress test for safety.

</details>

**15. What is MDC?**
<details><summary>Answer</summary>

A per-thread map of context (request id, user id) added to each log record.

</details>

**16. Why snapshot the MDC?**
<details><summary>Answer</summary>

Async appenders format later; the context must be the one at log time.

</details>

**17. Why clear MDC in `finally`?**
<details><summary>Answer</summary>

Thread pools reuse threads; stale ids would appear in other requests.

</details>

**18. How do you pass MDC to another thread?**
<details><summary>Answer</summary>

Copy it when submitting the task and set it inside the task.

</details>

**19. When do you roll a file?**
<details><summary>Answer</summary>

Before writing a line that would exceed the size or when the time period changes.

</details>

**20. What does retention protect against?**
<details><summary>Answer</summary>

Filling the disk.

</details>

**21. Why JSON logs?**
<details><summary>Answer</summary>

Machines can search fields (level, request id) without fragile regexes.

</details>

**22. What is log injection?**
<details><summary>Answer</summary>

User input containing newlines or quotes that forges extra log lines or fields; escaping stops it.

</details>

**23. How do you hot-reload levels?**
<details><summary>Answer</summary>

Watch the config file and set logger levels; lookup-based inheritance applies them immediately.

</details>

## LLD Day 17: Design a Pub-Sub Message Queue
> **In one line:** the questions an interviewer asks about Day 17, with short answers.
>
> **Picture:** a stack of index cards with Day 17 written on the corner.

_Source: [day-17-pub-sub-message-queue.md](../day-17-pub-sub-message-queue.md) and [day-17-practice-problems.md](../day-17-practice-problems.md)_

**1. Why partitions?**
<details><summary>Answer</summary>

They let many consumers read in parallel while keeping order inside each partition.

</details>

**2. How do you keep events for one user in order?**
<details><summary>Answer</summary>

Use the user id as the key; all its events go to one partition.

</details>

**3. What is a consumer group?**
<details><summary>Answer</summary>

Consumers sharing a topic's partitions; each partition has one owner in the group.

</details>

**4. How is pub-sub different from a queue here?**
<details><summary>Answer</summary>

Different groups each get all messages; members of one group split them.

</details>

**5. What is an offset and who stores it?**
<details><summary>Answer</summary>

A position in a partition; the broker stores the committed offset per group and partition.

</details>

**6. At-least-once vs at-most-once?**
<details><summary>Answer</summary>

Commit after processing (may repeat) vs before (may lose).

</details>

**7. How do you handle duplicates with at-least-once?**
<details><summary>Answer</summary>

Idempotent consumers: dedupe by message id or use upserts.

</details>

**8. What triggers a rebalance?**
<details><summary>Answer</summary>

A consumer joining, leaving, crashing (missed heartbeats), or partitions being added.

</details>

**9. What if there are more consumers than partitions?**
<details><summary>Answer</summary>

The extras are idle; add partitions to scale.

</details>

**10. Pull or push?**
<details><summary>Answer</summary>

Pull gives back-pressure and replay; push gives lower latency but needs flow control.

</details>

**11. How would you implement retention?**
<details><summary>Answer</summary>

Delete old segments by age or size; consumers behind the log start skip ahead.

</details>

**12. What is a dead-letter queue?**
<details><summary>Answer</summary>

A topic for messages that keep failing, so they do not block the partition.

</details>

**13. How does exactly-once work in Kafka?**
<details><summary>Answer</summary>

Idempotent producers plus transactions that commit outputs and offsets together.

</details>

**14. Why does adding partitions break key ordering?**
<details><summary>Answer</summary>

`hash(key) mod N` changes when N changes, so a key can move partitions.

</details>

**15. Why do we need a DLQ?**
<details><summary>Answer</summary>

To stop one bad message from blocking a partition while keeping it for later analysis.

</details>

**16. When should a message go to the DLQ?**
<details><summary>Answer</summary>

After a bounded number of retries for errors that are unlikely to fix themselves.

</details>

**17. Why keep offsets unchanged after deletion?**
<details><summary>Answer</summary>

Committed offsets would point at the wrong messages otherwise.

</details>

**18. What should happen to a consumer behind the log start?**
<details><summary>Answer</summary>

Jump to the start and alert, because data was lost to it.

</details>

**19. How do you replay yesterday's events?**
<details><summary>Answer</summary>

Seek the group to a timestamp, if retention still holds them.

</details>

**20. What is a zombie consumer?**
<details><summary>Answer</summary>

One that lost its partitions (paused, partitioned network) but still tries to commit.

</details>

**21. How do generations fix zombies?**
<details><summary>Answer</summary>

Each rebalance bumps the number; old numbers are rejected.

</details>

**22. How would you implement delayed retries?**
<details><summary>Answer</summary>

Retry topics per delay or a timer wheel; republish when due.

</details>

**23. Why not priorities inside one partition?**
<details><summary>Answer</summary>

It breaks the append-only log model; use separate topics.

</details>

## LLD Day 18: Design an ATM
> **In one line:** the questions an interviewer asks about Day 18, with short answers.
>
> **Picture:** a stack of index cards with Day 18 written on the corner.

_Source: [day-18-atm.md](../day-18-atm.md) and [day-18-practice-problems.md](../day-18-practice-problems.md)_

**1. Which patterns fit an ATM?**
<details><summary>Answer</summary>

State (session), chain of responsibility (cassettes), command (transaction types), singleton-ish bank client, observer (low-cash alerts).

</details>

**2. Why plan cash before debiting?**
<details><summary>Answer</summary>

So the customer is never charged for cash the machine cannot give.

</details>

**3. Why is greedy not enough?**
<details><summary>Answer</summary>

With limited notes, taking the largest note can make the rest impossible; backtracking tries fewer large notes.

</details>

**4. How do you stop overdrafts with joint accounts?**
<details><summary>Answer</summary>

Check and debit atomically under a per-account lock or a conditional database update.

</details>

**5. Where should the daily limit be enforced?**
<details><summary>Answer</summary>

At the bank, per account, not per machine, because the user can use several ATMs.

</details>

**6. What happens if the dispenser jams after the debit?**
<details><summary>Answer</summary>

Reverse the debit (compensation) and mark the machine out of service.

</details>

**7. How do you handle a network timeout during withdrawal?**
<details><summary>Answer</summary>

Retry with the same transaction id; the bank applies it once (idempotency).

</details>

**8. Why retain the card after 3 wrong PINs?**
<details><summary>Answer</summary>

To stop guessing attacks; the count lives with the account so it works across machines.

</details>

**9. How would you add deposits?**
<details><summary>Answer</summary>

A deposit transaction, a note counter, and credit only after counting succeeds.

</details>

**10. How do you keep the ATM class small?**
<details><summary>Answer</summary>

Separate state handling, cash planning and bank communication into collaborators.

</details>

**11. How do you test it?**
<details><summary>Answer</summary>

One test per state transition and rule, cash-combination edge cases, and concurrency tests with forced races.

</details>

**12. Why print verdicts only for mutants here?**
<details><summary>Answer</summary>

Thread timing can change how many tests fail; whether a mutant is killed is stable.

</details>

**13. What does `synchronized` on the ATM protect?**
<details><summary>Answer</summary>

The session state and cassette counts of that machine.

</details>

**14. How would you support different currencies or note sets?**
<details><summary>Answer</summary>

The dispenser is built from a list of cassettes; configuration decides them.

</details>

**15. Why must the bank, not the ATM, decide the reversal amount?**
<details><summary>Answer</summary>

The bank's record is the source of truth; trusting the caller could create money.

</details>

**16. How do you make a withdrawal safe to retry?**
<details><summary>Answer</summary>

A unique transaction id; the bank stores and replays results.

</details>

**17. Why include the machine id in the transaction id?**
<details><summary>Answer</summary>

Sequence numbers restart per machine; without the prefix two machines collide.

</details>

**18. What happens if the reversal itself fails?**
<details><summary>Answer</summary>

Retry it (it is idempotent) and log for reconciliation.

</details>

**19. How do deposits differ from withdrawals?**
<details><summary>Answer</summary>

Money flows in; count and verify first; credit may be delayed.

</details>

**20. What does the timeout protect against?**
<details><summary>Answer</summary>

Abandoned sessions where someone else could use the card.

</details>

**21. How would you test the jam path?**
<details><summary>Answer</summary>

Inject a hardware stub that fails.

</details>

**22. How do you avoid deadlocks in transfers?**
<details><summary>Answer</summary>

Lock accounts in a fixed order.

</details>

## LLD Day 19: Design a Food Delivery Order Flow (Swiggy-Style)
> **In one line:** the questions an interviewer asks about Day 19, with short answers.
>
> **Picture:** a stack of index cards with Day 19 written on the corner.

_Source: [day-19-food-delivery-order-flow.md](../day-19-food-delivery-order-flow.md) and [day-19-practice-problems.md](../day-19-practice-problems.md)_

**1. Why one restaurant per cart?**
<details><summary>Answer</summary>

One kitchen, one pickup, one rider; mixing makes delivery and refunds complicated.

</details>

**2. Why store money in paise?**
<details><summary>Answer</summary>

Integers are exact; floating-point sums drift.

</details>

**3. Where do status rules live?**
<details><summary>Answer</summary>

In a transition table checked by one `move` method.

</details>

**4. When do you assign the rider?**
<details><summary>Answer</summary>

At acceptance, so travel overlaps cooking; some apps wait until food is nearly ready.

</details>

**5. How do you choose a rider?**
<details><summary>Answer</summary>

Nearest free rider here; real systems score distance, rating, current load and direction.

</details>

**6. How do you avoid assigning one rider twice?**
<details><summary>Answer</summary>

Choose and claim atomically.

</details>

**7. What if no rider is free?**
<details><summary>Answer</summary>

Queue the order and assign when one is released, oldest first.

</details>

**8. How are refunds decided?**
<details><summary>Answer</summary>

By status: full before cooking, partial or none after (policy object).

</details>

**9. Which patterns appear?**
<details><summary>Answer</summary>

State (table), strategy (coupons, pricing, assignment), observer (notifications), facade (platform).

</details>

**10. Why price at checkout and store the bill?**
<details><summary>Answer</summary>

The customer agreed to that amount; later changes must not affect it.

</details>

**11. How would you add surge pricing?**
<details><summary>Answer</summary>

A fee strategy using current demand and free riders in the area.

</details>

**12. How do you notify the customer reliably?**
<details><summary>Answer</summary>

Publish status events to a queue (Day 17); notification services consume them.

</details>

**13. How do you handle a rider rejecting an order?**
<details><summary>Answer</summary>

Free them, exclude them for this order, and re-run assignment.

</details>

**14. How do you scale assignment?**
<details><summary>Answer</summary>

Partition by geography (city/zone); one dispatcher per zone owns its riders and queue.

</details>

**15. How would you compute surge?**
<details><summary>Answer</summary>

Demand (waiting + new orders) over supply (free riders) per zone, mapped to capped tiers.

</details>

**16. Why cap surge?**
<details><summary>Answer</summary>

Fairness, regulation, and customer trust.

</details>

**17. Why freeze the fee at checkout?**
<details><summary>Answer</summary>

The customer agreed to it.

</details>

**18. Who decides refunds?**
<details><summary>Answer</summary>

A policy object based on status and reason.

</details>

**19. Why remember who rejected an order?**
<details><summary>Answer</summary>

To avoid offering it to them again.

</details>

**20. Should a rejecting rider be blocked?**
<details><summary>Answer</summary>

No; free them for other orders, track rates separately.

</details>

**21. What if all riders reject?**
<details><summary>Answer</summary>

The order waits; consider raising the rider's payout.

</details>

**22. How do you test surge?**
<details><summary>Answer</summary>

Construct states with exact waiting and free counts; check boundaries.

</details>

## LLD Day 20: Design an In-Memory Key-Value Store with TTL
> **In one line:** the questions an interviewer asks about Day 20, with short answers.
>
> **Picture:** a stack of index cards with Day 20 written on the corner.

_Source: [day-20-kv-store-with-ttl.md](../day-20-kv-store-with-ttl.md) and [day-20-practice-problems.md](../day-20-practice-problems.md)_

**1. How do you implement TTL?**
<details><summary>Answer</summary>

Store a deadline per key; treat `now >= deadline` as missing.

</details>

**2. Lazy or active expiry?**
<details><summary>Answer</summary>

Both: lazy keeps reads correct; active frees memory for untouched keys.

</details>

**3. How does the sweeper find due keys quickly?**
<details><summary>Answer</summary>

A min-heap ordered by deadline; pop while the top is due.

</details>

**4. What is a stale reminder and how do you handle it?**
<details><summary>Answer</summary>

A heap entry for an older version of a key; compare versions and skip it.

</details>

**5. How does Redis expire keys actively?**
<details><summary>Answer</summary>

It samples random keys with TTLs several times a second and deletes expired ones, repeating if many were expired.

</details>

**6. What happens to the TTL when you overwrite a key?**
<details><summary>Answer</summary>

In Redis, plain `SET` clears it; `INCR` and similar commands keep it.

</details>

**7. How do you make `INCR` thread-safe?**
<details><summary>Answer</summary>

Do the read and write in one atomic step: `compute`, a lock, or a single-threaded event loop.

</details>

**8. Why are entries immutable?**
<details><summary>Answer</summary>

Readers see either the old or the new entry, never a mix.

</details>

**9. What does `TTL` return for missing keys?**
<details><summary>Answer</summary>

−2; for keys without expiry −1.

</details>

**10. How would you add a memory limit?**
<details><summary>Answer</summary>

Track size and recency; evict by LRU/LFU or only among keys with TTLs (Redis policies).

</details>

**11. How would you persist the store?**
<details><summary>Answer</summary>

Append-only log of writes (replay on start) or periodic snapshots, or both.

</details>

**12. Why inject a clock?**
<details><summary>Answer</summary>

Exact, fast, deterministic tests of expiry.

</details>

**13. How is this different from a cache library (Day 10)?**
<details><summary>Answer</summary>

A store is the source of truth with commands and TTL; a cache sits in front of something slower and evicts freely.

</details>

**14. How would you scale it?**
<details><summary>Answer</summary>

Shard keys across nodes with consistent hashing; replicate each shard.

</details>

**15. How do you find the least recently used key in O(1)?**
<details><summary>Answer</summary>

A hash map plus a doubly linked list; `LinkedHashMap` with access order is exactly that.

</details>

**16. Why remove expired keys before evicting live ones?**
<details><summary>Answer</summary>

They are already dead, so removing them loses nothing.

</details>

**17. What makes EXEC atomic?**
<details><summary>Answer</summary>

Commands run one at a time; nothing else can run between the queued commands.

</details>

**18. Why is WATCH called optimistic?**
<details><summary>Answer</summary>

It assumes no conflict, checks at the end, and retries if wrong, instead of locking up front.

</details>

**19. Why log absolute deadlines?**
<details><summary>Answer</summary>

A relative TTL restarts on every replay and keys never die.

</details>

**20. Why log evictions?**
<details><summary>Answer</summary>

So the replayed data matches what clients saw.

</details>

**21. How do you stop the log growing forever?**
<details><summary>Answer</summary>

Rewrite it with only the live keys.

</details>

**22. What is lost if the process dies?**
<details><summary>Answer</summary>

Up to the last flush; with "every second" flushing, about one second of writes.

</details>
