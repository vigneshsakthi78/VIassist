# Low-Level Design Scenario Bank

**How to use:** each scenario is a change request or an incident. Say what you would change (which class, which pattern, which test), then open the answer. Score yourself with the card at the end.

## How to use this bank
> **In one line:** read the scenario, answer in three parts (cause, change, test), then compare.
>
> **Picture:** a manager at your desk with a sticky note, and you sketching the fix.

- **Cause:** which rule or class is responsible?
- **Change:** which class do you add or edit? Prefer adding a class (Strategy, Decorator, State) over editing a big method.
- **Test:** which test would have caught it, and which mutant would it kill?
- 192 scenarios: 180 from the day notes and practice sets, plus 12 cross-day scenarios.

## Day 1 scenarios: How to Approach an LLD (Machine Coding) Round
> **In one line:** change requests and incidents about Day 1; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-01-approach-an-lld-round.md](../day-01-approach-an-lld-round.md)_

**1. The interviewer says only "design a parking lot" and stays silent. What do you do?**
<details><summary>Answer</summary>

Propose requirements yourself ("cars, bikes and trucks; spots of three sizes; ticket on entry; pay on exit; multiple floors") and ask "is that the right scope?"

</details>

**2. Halfway through, they add "rooms can be booked by teams, and a team booking must get adjacent rooms". How do you react?**
<details><summary>Answer</summary>

Restate it, say which classes change (a new picker that looks at room positions), and keep the existing API.

</details>

**3. Your code compiles but you have 10 minutes left and no tests.**
<details><summary>Answer</summary>

Write a demo `main` with the happy path and the two most dangerous edge cases (overlap boundary, invalid input), and talk through the rest.

</details>

**4. The interviewer asks "why not put everything in one class? It's shorter.**
<details><summary>Answer</summary>

Explain responsibilities: entities hold data, the service holds the rules, the picker holds the changeable policy; each can change without breaking the others.

</details>

**5. They ask "what happens if two people book the last room at the same moment?**
<details><summary>Answer</summary>

Today it is single-threaded; for concurrency, make the check-and-insert atomic (a lock per room, or `synchronized book`), as on Day 5.

</details>

**6. They ask for persistence.**
<details><summary>Answer</summary>

Add a `BookingRepository` interface with an in-memory implementation now and a database one later; the service depends on the interface.

</details>

**7. They say "your `book` is O(rooms × bookings)". Is it a problem?**
<details><summary>Answer</summary>

For an office it is fine; for millions of bookings, index by room with a sorted map.

</details>

**8. You realise mid-way that `Booking` should hold the people count too.**
<details><summary>Answer</summary>

Say so, add the field, and update the one place that creates bookings; records make this a small change.

</details>

## Day 2 scenarios: OOP and SOLID Applied in an LLD Round
> **In one line:** change requests and incidents about Day 2; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-02-oop-solid-in-lld.md](../day-02-oop-solid-in-lld.md)_

**1. Add UPI as a payment method.**
<details><summary>Answer</summary>

A new `Upi implements PaymentMethod` returning `Paid` or `Declined`; no other class changes.

</details>

**2. Marketing wants 'buy 2 notebooks, get Rs 10 off'.**
<details><summary>Answer</summary>

A new `DiscountRule` record that counts notebooks in `o.items()`; add it to the list in the composition root.

</details>

**3. Send an SMS too.**
<details><summary>Answer</summary>

Inject an `SmsSender` into the service (or a composite notifier); `EmailSender` stays as it is.

</details>

**4. Move orders to PostgreSQL.**
<details><summary>Answer</summary>

A new `JdbcOrderRepository implements OrderRepository`; the service and tests are untouched.

</details>

**5. A gift card can pay part of the amount.**
<details><summary>Answer</summary>

Change the contract honestly: a `PartiallyPaid(remaining)` case in the sealed result, and the compiler shows every `switch` that must handle it.

</details>

**6. A colleague writes `class AdminOrder extends Order` to skip the lock check.**
<details><summary>Answer</summary>

Reject it: it breaks LSP and the invariant; add an explicit, audited "amend order" use case instead.

</details>

**7. The interviewer asks why `PriceCalculator` is not an interface.**
<details><summary>Answer</summary>

There is one pricing algorithm; the variation lives in the rules. Make it an interface only when a second algorithm appears.

</details>

**8. Discount totals are sometimes negative in production.**
<details><summary>Answer</summary>

Add the clamp and the test "total never below zero", which kills the matching mutant.

</details>

## Day 3 scenarios: Design Patterns for LLD Rounds (and When to Use Each)
> **In one line:** change requests and incidents about Day 3; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-03-design-patterns-for-lld.md](../day-03-design-patterns-for-lld.md)_

**1. Add a 'student discount' pricing on weekdays.**
<details><summary>Answer</summary>

A new `Pricing` strategy and a selection rule; existing strategies are untouched.

</details>

**2. Add oat milk that costs Rs 40.**
<details><summary>Answer</summary>

A new `OatMilk extends AddOn`; nothing else changes.

</details>

**3. Orders can be 'on hold' between PLACED and PREPARING.**
<details><summary>Answer</summary>

A new `OnHold` state; `Placed.next()` or a new `hold()` method returns it.

</details>

**4. Refunds above Rs 5000 go to the regional head.**
<details><summary>Answer</summary>

Append one more `Approver` to the chain.

</details>

**5. The till needs redo and an audit log of every action.**
<details><summary>Answer</summary>

Command: add a redo stack and log each executed command.

</details>

**6. The kitchen display is slow and blocks orders.**
<details><summary>Answer</summary>

Observer listeners run on an executor or receive events through a queue (Day 17).

</details>

**7. We need ids unique across two servers.**
<details><summary>Answer</summary>

The in-process singleton is not enough: use a prefix per server, a database sequence, or UUIDs.

</details>

**8. The interviewer says your state classes are overkill for three states.**
<details><summary>Answer</summary>

Agree if states have no behaviour; switch to an enum plus a transition map and keep the tests.

</details>

## Day 4 scenarios: UML and Modelling Relationships
> **In one line:** change requests and incidents about Day 4; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-04-uml-and-relationships.md](../day-04-uml-and-relationships.md)_

**1. Teachers can belong to two departments.**
<details><summary>Answer</summary>

Change the multiplicity to `0..*`, store a set of departments on the teacher, and remove the "leave old department" step; update the test.

</details>

**2. Record the date a student enrolled.**
<details><summary>Answer</summary>

Add `enrolledOn` to `Enrollment`; the association class absorbs link data.

</details>

**3. When a school closes, students move to another school.**
<details><summary>Answer</summary>

Students are aggregated (independent), so they need a "transfer" use case; classrooms are composed and close with the school.

</details>

**4. Show me the class diagram for a parking lot in two minutes.**
<details><summary>Answer</summary>

`ParkingLot *-- ParkingFloor *-- ParkingSpot`, `Vehicle <|-- Car, Bike, Truck`, `Ticket --> Vehicle, ParkingSpot`, `SpotAssignmentStrategy <|.. NearestFirst`.

</details>

**5. Your diagram has 25 classes.**
<details><summary>Answer</summary>

Cut to the 6–10 that carry the requirements; mention the rest verbally.

</details>

**6. A course can be cancelled; what happens to enrollments?**
<details><summary>Answer</summary>

Enrollments are composed into the link between student and course, so cancelling the course removes them from both sides through the registrar.

</details>

**7. Why didn't you use inheritance for Student and Teacher sharing contact details?**
<details><summary>Answer</summary>

Inheritance is fine for a true is-a; if a person can be both student and teacher, switch to composition with roles (`Person` has `List<Role>`).

</details>

**8. The interviewer asks for a sequence diagram of payment failure.**
<details><summary>Answer</summary>

Draw the happy path, then an `alt` block for the failure branch with the compensating actions.

</details>

## Day 5 scenarios: Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)
> **In one line:** change requests and incidents about Day 5; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-05-concurrency-in-lld.md](../day-05-concurrency-in-lld.md)_

**1. Two users click "book seat A5" in the same millisecond.**
<details><summary>Answer</summary>

One critical section around check-and-act (lock per seat or `putIfAbsent`); the loser gets "seat just taken".

</details>

**2. A user books A5 and A6 while another books A6 and A7.**
<details><summary>Answer</summary>

Lock both seats in sorted order, or claim with CAS and roll back on failure; exactly one gets A6.

</details>

**3. Transfer money between two wallets from many threads.**
<details><summary>Answer</summary>

Lock both wallets in id order, check balance, move money, unlock in `finally`.

</details>

**4. The global lock makes the booking service slow on a big release.**
<details><summary>Answer</summary>

Split the lock per show (or per seat), use `ConcurrentHashMap` per show, and measure.

</details>

**5. The team uses `Collections.synchronizedMap` and still double-books.**
<details><summary>Answer</summary>

They call `get` then `put`; replace with `putIfAbsent` or `compute`.

</details>

**6. Payment takes 5 seconds; should you hold the seat lock during payment?**
<details><summary>Answer</summary>

No: mark the seat HELD with an expiry inside a short critical section, release the lock, pay, then confirm or release.

</details>

**7. Two app servers book from one database.**
<details><summary>Answer</summary>

Add a unique key on `(show_id, seat_no)` and handle the duplicate-key error as "seat taken".

</details>

**8. A test for thread safety passes locally but fails in CI once a week.**
<details><summary>Answer</summary>

It relies on timing; rewrite with barriers, latches and hooks, and print only deterministic aggregates.

</details>

## Day 6 scenarios: Design a Parking Lot
> **In one line:** change requests and incidents about Day 6; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-06-parking-lot.md](../day-06-parking-lot.md) and [day-06-practice-problems.md](../day-06-practice-problems.md)_

**1. Trucks are blocked while large spots upstairs are empty.**
<details><summary>Answer</summary>

Check the strategy and the board; the nearest-floor rule still finds upstairs large spots, so verify fits and the free counts.

</details>

**2. Two cars got the same spot at peak hour.**
<details><summary>Answer</summary>

The choose-and-occupy step is not atomic; add the lock or atomic queues and a forced-race test.

</details>

**3. A driver lost the ticket.**
<details><summary>Answer</summary>

Look up the active ticket by plate and charge a lost-ticket penalty (practice set).

</details>

**4. Night parking 22:00–06:00 is a flat Rs 50.**
<details><summary>Answer</summary>

A new `FeePolicy` that splits the stay by time windows.

</details>

**5. Add a second building.**
<details><summary>Answer</summary>

A `ParkingComplex` holding several lots, or floors with a building id; the strategy sorts by building, then floor.

</details>

**6. The board is wrong after a crash.**
<details><summary>Answer</summary>

Persist tickets and rebuild spot states from active tickets on start-up.

</details>

**7. Bikes are taking large spots when small ones exist upstairs.**
<details><summary>Answer</summary>

By design (nearest floor first); if the business prefers tight fit, swap in a `SmallestAnyFloor` strategy.

</details>

**8. Charge EVs for electricity separately.**
<details><summary>Answer</summary>

A decorator fee policy adding energy cost from the charger reading.

</details>

## Day 7 scenarios: Design an Elevator System
> **In one line:** change requests and incidents about Day 7; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-07-elevator-system.md](../day-07-elevator-system.md) and [day-07-practice-problems.md](../day-07-practice-problems.md)_

**1. People on floor 1 wait ages at 9 a.m.**
<details><summary>Answer</summary>

Everyone goes up from the lobby: park idle cars at floor 0 in the morning (a parking strategy) and prefer empty cars for lobby calls.

</details>

**2. A car keeps passing my floor.**
<details><summary>Answer</summary>

It is moving the other way (LOOK); check that hall-call direction is respected and that the stop is added to the right car.

</details>

**3. Fire alarm!**
<details><summary>Answer</summary>

Fire mode: cancel all stops, send every car to the ground floor, open doors, ignore calls until reset (practice set).

</details>

**4. Car 2 is under maintenance.**
<details><summary>Answer</summary>

Remove it from dispatch, reassign its hall calls (practice set).

</details>

**5. Two people press 5 in the same car.**
<details><summary>Answer</summary>

The set merges them; doors open once.

</details>

**6. The building adds 10 floors.**
<details><summary>Answer</summary>

Configuration only; floors are a constructor parameter.

</details>

**7. Lifts are too slow at lunch.**
<details><summary>Answer</summary>

Measure average wait per floor; try a cost that includes the number of stops each car already has.

</details>

**8. The dispatcher crashed when a call came in during a tick.**
<details><summary>Answer</summary>

Missing synchronization; make tick and calls share the lock.

</details>

## Day 8 scenarios: Design Splitwise (Expense Sharing)
> **In one line:** change requests and incidents about Day 8; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-08-splitwise.md](../day-08-splitwise.md) and [day-08-practice-problems.md](../day-08-practice-problems.md)_

**1. Totals are off by a paisa after hundreds of expenses.**
<details><summary>Answer</summary>

A split drops remainders; add the rounding rule and exact-number tests.

</details>

**2. Ravi was charged twice for one dinner.**
<details><summary>Answer</summary>

Make `addExpense` idempotent with a client request id, so a retried request does not record a second expense.

</details>

**3. Asha paid but entered the wrong amount.**
<details><summary>Answer</summary>

Edit = reverse the old shares and apply new ones, recorded as two events for audit.

</details>

**4. Simplify told me to pay someone I've never met.**
<details><summary>Answer</summary>

That is expected in group simplification; offer a "pairwise only" view as well.

</details>

**5. We want a split where the host pays nothing.**
<details><summary>Answer</summary>

EXACT with zero for the host, or a share split with weight 0.

</details>

**6. A trip in Europe uses euros.**
<details><summary>Answer</summary>

Store currency per expense and keep balances per currency; convert only at settle time with a recorded rate.

</details>

**7. Two phones added the same expense at once and the balance doubled.**
<details><summary>Answer</summary>

Concurrency was fine but the request was duplicated; see the idempotency answer.

</details>

**8. Show who owes the most.**
<details><summary>Answer</summary>

Sort nets ascending; the most negative owes the most.

</details>

## Day 9 scenarios: Design BookMyShow Seat Booking (with Concurrency)
> **In one line:** change requests and incidents about Day 9; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-09-bookmyshow-seat-booking.md](../day-09-bookmyshow-seat-booking.md) and [day-09-practice-problems.md](../day-09-practice-problems.md)_

**1. Two customers have tickets for the same seat.**
<details><summary>Answer</summary>

The check-and-mark step is not atomic, or two servers each locked in memory; move the guard to the database with a conditional update.

</details>

**2. Seats show as unavailable for hours after users left the payment page.**
<details><summary>Answer</summary>

Holds are not expiring; add expiry checks and a sweeper.

</details>

**3. My card was charged but I have no ticket.**
<details><summary>Answer</summary>

Payment succeeded after the hold expired; implement payment-in-progress or refund on conflict, and reconcile.

</details>

**4. Opening night: the booking service is slow for every movie.**
<details><summary>Answer</summary>

A global lock or a hot shard; use per-show locks and spread shows across shards.

</details>

**5. Users grab 10 seats and never pay.**
<details><summary>Answer</summary>

Shorter holds, per-user limits on active holds, and rate limiting (Day 11).

</details>

**6. Groups want seats together.**
<details><summary>Answer</summary>

Seat-selection rules: contiguous seats only, and no single empty seat left behind (practice set).

</details>

**7. A show is cancelled by the theatre.**
<details><summary>Answer</summary>

Bulk refund all bookings, release holds, notify users; mark the show cancelled so new holds are rejected.

</details>

**8. Add a recliner category at Rs 500.**
<details><summary>Answer</summary>

Add the category and price; layout gets a new row type; no logic changes.

</details>

## Day 10 scenarios: Design an LRU/LFU Cache Library
> **In one line:** change requests and incidents about Day 10; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-10-lru-lfu-cache.md](../day-10-lru-lfu-cache.md) and [day-10-practice-problems.md](../day-10-practice-problems.md)_

**1. Hit ratio dropped after a nightly report job.**
<details><summary>Answer</summary>

The job scans many one-off keys and flushes LRU; use LFU/W-TinyLFU or a separate cache for the job.

</details>

**2. The cache returns stale prices.**
<details><summary>Answer</summary>

Add TTL or invalidate on price change events.

</details>

**3. CPU is high in the cache under load.**
<details><summary>Answer</summary>

Lock contention; stripe the cache or use a concurrent library.

</details>

**4. After deploy the database is hammered.**
<details><summary>Answer</summary>

Cold cache plus stampede; warm the cache and use single-flight loading.

</details>

**5. Memory grows although capacity is 10,000.**
<details><summary>Answer</summary>

Entries are huge; limit by weight, not count.

</details>

**6. We need to know what was evicted.**
<details><summary>Answer</summary>

Eviction listeners with metrics or logs.

</details>

**7. Two threads loaded the same expensive key.**
<details><summary>Answer</summary>

`getOrLoad` with per-key futures (practice set).

</details>

**8. The product wants 'recently viewed' per user.**
<details><summary>Answer</summary>

A small LRU per user, bounded globally.

</details>

## Day 11 scenarios: Design a Rate Limiter Library
> **In one line:** change requests and incidents about Day 11; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-11-rate-limiter.md](../day-11-rate-limiter.md) and [day-11-practice-problems.md](../day-11-practice-problems.md)_

**1. Users get blocked right after midnight even though they made few requests.**
<details><summary>Answer</summary>

Probably a daily fixed window with a timezone bug; align windows explicitly and test.

</details>

**2. A bot sends 200 requests at 11:59:59 and 200 at 12:00:00.**
<details><summary>Answer</summary>

Fixed-window boundary burst; switch to sliding log, sliding counter or token bucket.

</details>

**3. Memory keeps growing on the gateway.**
<details><summary>Answer</summary>

Per-IP states are never removed; add TTL-based cleanup.

</details>

**4. Limits are exceeded under heavy load.**
<details><summary>Answer</summary>

Missing per-key atomicity; add the lock and a forced-race test.

</details>

**5. We added a second gateway and limits doubled.**
<details><summary>Answer</summary>

Each node counts separately; centralise state or split the budget.

</details>

**6. Premium users need higher limits.**
<details><summary>Answer</summary>

A registry of limiters per plan, chosen by the user's plan.

</details>

**7. Clients retry immediately and make it worse.**
<details><summary>Answer</summary>

Return `Retry-After`; clients use exponential backoff with jitter.

</details>

**8. Some endpoints are expensive.**
<details><summary>Answer</summary>

Weighted tokens: costly endpoints spend more tokens.

</details>

## Day 12 scenarios: Design a Vending Machine (State Pattern)
> **In one line:** change requests and incidents about Day 12; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-12-vending-machine.md](../day-12-vending-machine.md) and [day-12-practice-problems.md](../day-12-practice-problems.md)_

**1. A customer paid 20 for chips (14) and got nothing back.**
<details><summary>Answer</summary>

Change not available and the code dispensed anyway; check change before dispensing.

</details>

**2. The coin box report shows more 2s than were loaded.**
<details><summary>Answer</summary>

Change paid out without being deducted (the fifth mutant).

</details>

**3. Customers complain the machine keeps their money when they walk away.**
<details><summary>Answer</summary>

Add a timeout that refunds after inactivity.

</details>

**4. The operator restocked during a sale and the stock went negative.**
<details><summary>Answer</summary>

Restock only in maintenance, and maintenance only when no customer money is inside.

</details>

**5. Prices change every week.**
<details><summary>Answer</summary>

Load prices from configuration; a pricing strategy for discounts.

</details>

**6. We want to know when an item runs low.**
<details><summary>Answer</summary>

Observer on stock changes, notifying a monitoring service.

</details>

**7. The machine rejected a valid 5-rupee coin.**
<details><summary>Answer</summary>

Sensor issue; log rejected coins for maintenance.

</details>

**8. Remote double-click dispensed two items.**
<details><summary>Answer</summary>

Idempotency key per request.

</details>

## Day 13 scenarios: Design a Library Management System
> **In one line:** change requests and incidents about Day 13; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-13-library-management.md](../day-13-library-management.md) and [day-13-practice-problems.md](../day-13-practice-problems.md)_

**1. I returned on the due date and was fined.**
<details><summary>Answer</summary>

Off-by-one in the fine policy.

</details>

**2. Someone else got the book I reserved.**
<details><summary>Answer</summary>

Hold not respected when picking a copy.

</details>

**3. The book has been 'on hold' for a month.**
<details><summary>Answer</summary>

Hold-expiry job not running.

</details>

**4. I reserved first but my friend got it.**
<details><summary>Answer</summary>

Queue order bug.

</details>

**5. Two people were given the same copy.**
<details><summary>Answer</summary>

Missing atomic borrow.

</details>

**6. Staff should borrow 10 books for 30 days.**
<details><summary>Answer</summary>

Membership plans.

</details>

**7. Remind me two days before the due date.**
<details><summary>Answer</summary>

A daily job plus notifications.

</details>

**8. We opened a second branch.**
<details><summary>Answer</summary>

Copies belong to branches; reservations can be fulfilled by transfer.

</details>

## Day 14 scenarios: Design Snake and Ladder
> **In one line:** change requests and incidents about Day 14; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-14-snake-and-ladder.md](../day-14-snake-and-ladder.md) and [day-14-practice-problems.md](../day-14-practice-problems.md)_

**1. A player won by rolling 6 at 98.**
<details><summary>Answer</summary>

Overshoot clamped to 100.

</details>

**2. The same player keeps rolling.**
<details><summary>Answer</summary>

Rotation missing, or the six rule always on.

</details>

**3. A user reports an impossible move; we cannot reproduce.**
<details><summary>Answer</summary>

Seed the dice and log the seed with each game.

</details>

**4. The board editor let a designer place a snake that goes up.**
<details><summary>Answer</summary>

Validation in `Board` rejects it.

</details>

**5. Kids want 'bounce back' rules.**
<details><summary>Answer</summary>

Swap the overshoot strategy.

</details>

**6. We want four players and a leaderboard.**
<details><summary>Answer</summary>

Queue handles N players; record finishing order.

</details>

**7. A double-click rolled twice.**
<details><summary>Answer</summary>

Reject commands when it is not that player's turn or the command id repeats.

</details>

**8. Simulate 1 million games to balance the board.**
<details><summary>Answer</summary>

Seeded dice, no printing, a cap on turns, many threads with separate games.

</details>

## Day 15 scenarios: Design Tic-Tac-Toe and Chess Move Validation
> **In one line:** change requests and incidents about Day 15; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-15-tic-tac-toe-and-chess-moves.md](../day-15-tic-tac-toe-and-chess-moves.md) and [day-15-practice-problems.md](../day-15-practice-problems.md)_

**1. X won with a diagonal but the game went on.**
<details><summary>Answer</summary>

Anti-diagonal missing from the win check.

</details>

**2. A full board shows 'in progress'.**
<details><summary>Answer</summary>

No draw detection.

</details>

**3. My bishop jumped over a pawn.**
<details><summary>Answer</summary>

Path check missing.

</details>

**4. The app let me move a pinned knight.**
<details><summary>Answer</summary>

Own-king safety not checked.

</details>

**5. My king captured a defended piece.**
<details><summary>Answer</summary>

Attacked-square check after the move is missing.

</details>

**6. A pawn captured straight ahead.**
<details><summary>Answer</summary>

Forward step must require an empty square.

</details>

**7. Two moves were applied when I double-tapped.**
<details><summary>Answer</summary>

Serialise moves per game; check turn and move number.

</details>

**8. Players want 5-in-a-row on 15×15 (gomoku).**
<details><summary>Answer</summary>

Count outward from the last move in four directions.

</details>

**9. A user castled after their rook was captured and a new rook arrived.**
<details><summary>Answer</summary>

Moved history includes captures on the start square; the rook there is not the original.

</details>

**10. Mate was announced but the user could block.**
<details><summary>Answer</summary>

Mate detection ignored non-king moves.

</details>

## Day 16 scenarios: Design a Logger Framework
> **In one line:** change requests and incidents about Day 16; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-16-logger-framework.md](../day-16-logger-framework.md) and [day-16-practice-problems.md](../day-16-practice-problems.md)_

**1. CPU is high and the profiler shows string building in debug calls.**
<details><summary>Answer</summary>

Use lazy suppliers or `isDebugEnabled()` guards.

</details>

**2. We set `com.shop` to DEBUG but `com.shop.db` stays quiet.**
<details><summary>Answer</summary>

Levels copied at creation instead of inherited; or the child has an explicit level.

</details>

**3. Every error appears twice.**
<details><summary>Answer</summary>

Appender attached to both child and root with additivity on.

</details>

**4. Requests slowed down when the log disk filled.**
<details><summary>Answer</summary>

Synchronous file appender; put it behind an async appender and handle failures.

</details>

**5. Logs from two threads are mixed on one line.**
<details><summary>Answer</summary>

Unsynchronized writer.

</details>

**6. After a crash, the last minutes of logs are missing.**
<details><summary>Answer</summary>

Async queue not flushed; add a shutdown hook and flush ERROR synchronously.

</details>

**7. We cannot trace one user's request across services.**
<details><summary>Answer</summary>

Add a trace id via MDC and propagate it in headers.

</details>

**8. The logging service bill doubled.**
<details><summary>Answer</summary>

Sample noisy INFO logs, raise levels, drop DEBUG in production.

</details>

**9. Logs show the wrong user id.**
<details><summary>Answer</summary>

MDC not cleared or shared across threads.

</details>

**10. A JSON parser rejects our logs.**
<details><summary>Answer</summary>

Unescaped quotes or newlines in messages.

</details>

**11. The disk filled with logs over a weekend.**
<details><summary>Answer</summary>

No size-based rolling or retention.

</details>

## Day 17 scenarios: Design a Pub-Sub Message Queue
> **In one line:** change requests and incidents about Day 17; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-17-pub-sub-message-queue.md](../day-17-pub-sub-message-queue.md) and [day-17-practice-problems.md](../day-17-practice-problems.md)_

**1. Order shipped was processed before order paid.**
<details><summary>Answer</summary>

Events for one order used different keys or random partitioning.

</details>

**2. After a deploy, emails were sent twice.**
<details><summary>Answer</summary>

At-least-once redelivery; make the email consumer idempotent.

</details>

**3. Some events were never processed after a crash.**
<details><summary>Answer</summary>

Commit before processing.

</details>

**4. Consumer lag keeps growing.**
<details><summary>Answer</summary>

Add consumers up to the partition count, add partitions, or speed up processing.

</details>

**5. One bad message blocks the partition.**
<details><summary>Answer</summary>

Retry a few times, then dead-letter it.

</details>

**6. We added a 7th consumer to 6 partitions and nothing improved.**
<details><summary>Answer</summary>

More consumers than partitions.

</details>

**7. A new analytics team needs last week's events.**
<details><summary>Answer</summary>

New group with offsets reset to a timestamp; retention must cover it.

</details>

**8. Rebalances happen every few minutes.**
<details><summary>Answer</summary>

Consumers miss heartbeats because processing is slow; tune timeouts or process asynchronously.

</details>

**9. Our DLQ has 10,000 messages.**
<details><summary>Answer</summary>

A downstream outage or a bad deploy; fix, then replay the DLQ.

</details>

**10. A replay sent duplicate emails.**
<details><summary>Answer</summary>

Consumers were not idempotent; add dedupe keys.

</details>

**11. Commits went backwards after a rebalance.**
<details><summary>Answer</summary>

No fencing; a zombie overwrote the new owner's offset.

</details>

## Day 18 scenarios: Design an ATM
> **In one line:** change requests and incidents about Day 18; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-18-atm.md](../day-18-atm.md) and [day-18-practice-problems.md](../day-18-practice-problems.md)_

**1. I was debited but got no cash.**
<details><summary>Answer</summary>

Debit before dispense without compensation; add planning first and reversal on hardware failure.

</details>

**2. Two of us withdrew at the same time and the account went negative.**
<details><summary>Answer</summary>

Check-then-act outside a lock.

</details>

**3. The ATM said it cannot give 600 but it had 200s.**
<details><summary>Answer</summary>

Greedy only; add backtracking.

</details>

**4. I withdrew 20,000 at one ATM and 20,000 at another on the same day.**
<details><summary>Answer</summary>

Limit enforced per machine, not per account.

</details>

**5. My card was retained after one wrong PIN.**
<details><summary>Answer</summary>

Counter not reset after earlier successful logins.

</details>

**6. The machine ran out of 500s every Friday.**
<details><summary>Answer</summary>

Low-cash alerts and better refill planning.

</details>

**7. The network dropped and I was debited twice.**
<details><summary>Answer</summary>

No idempotent transaction id.

</details>

**8. The ATM froze mid-session with my card inside.**
<details><summary>Answer</summary>

Session timeout that ejects or retains the card.

</details>

**9. A customer was debited twice after a network blip.**
<details><summary>Answer</summary>

Retry without an idempotency key.

</details>

**10. Our ledger shows more money than customers deposited.**
<details><summary>Answer</summary>

Reversal of an unrecorded or wrong amount (see CR4's story).

</details>

**11. The ATM kept a card after the user walked away.**
<details><summary>Answer</summary>

Second timer retained it: expected behaviour.

</details>

**12. A deposit was credited for a torn note.**
<details><summary>Answer</summary>

Validation before crediting.

</details>

## Day 19 scenarios: Design a Food Delivery Order Flow (Swiggy-Style)
> **In one line:** change requests and incidents about Day 19; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-19-food-delivery-order-flow.md](../day-19-food-delivery-order-flow.md) and [day-19-practice-problems.md](../day-19-practice-problems.md)_

**1. Two orders show the same rider.**
<details><summary>Answer</summary>

Non-atomic claim.

</details>

**2. The bill was off by one paisa.**
<details><summary>Answer</summary>

Floating-point arithmetic or inconsistent rounding.

</details>

**3. A customer cancelled after pickup and got a full refund.**
<details><summary>Answer</summary>

Transition table missing or bypassed.

</details>

**4. Orders placed at peak sat unassigned forever.**
<details><summary>Answer</summary>

No waiting list or no re-assignment on rider release.

</details>

**5. The coupon applied on a Rs 250 order.**
<details><summary>Answer</summary>

Minimum order not checked.

</details>

**6. Menu price changed and old orders changed too.**
<details><summary>Answer</summary>

Bill recomputed instead of stored.

</details>

**7. Riders from across the city were assigned.**
<details><summary>Answer</summary>

Nearest not computed, or zone limits missing.

</details>

**8. Notifications arrived out of order.**
<details><summary>Answer</summary>

Publish events with sequence numbers per order.

</details>

**9. Fees jumped to Rs 150 at midnight.**
<details><summary>Answer</summary>

No cap or a supply count bug.

</details>

**10. A customer got a full refund after eating.**
<details><summary>Answer</summary>

Refund policy ignored status.

</details>

**11. Orders kept bouncing between two riders.**
<details><summary>Answer</summary>

Rejections not remembered.

</details>

**12. Riders disappeared from the map after declining.**
<details><summary>Answer</summary>

Rejecting rider never freed.

</details>

## Day 20 scenarios: Design an In-Memory Key-Value Store with TTL
> **In one line:** change requests and incidents about Day 20; decide what you would change, then open the answer.
>
> **Picture:** a manager at your desk with a sticky note.

_Source: [day-20-kv-store-with-ttl.md](../day-20-kv-store-with-ttl.md) and [day-20-practice-problems.md](../day-20-practice-problems.md)_

**1. Memory keeps growing though all keys have TTLs.**
<details><summary>Answer</summary>

Only lazy expiry; add the sweeper.

</details>

**2. A user was logged out right after logging in again.**
<details><summary>Answer</summary>

The sweeper deleted the re-set session using a stale reminder.

</details>

**3. OTPs work one millisecond too long.**
<details><summary>Answer</summary>

Deadline compared with `>`.

</details>

**4. Page counters are lower than the access logs.**
<details><summary>Answer</summary>

Non-atomic increments.

</details>

**5. After overwriting a config key it disappeared an hour later.**
<details><summary>Answer</summary>

Overwrite kept the old TTL.

</details>

**6. `TTL` returns 0 for keys that do not exist.**
<details><summary>Answer</summary>

Use −2 for missing keys.

</details>

**7. The sweeper pauses the server.**
<details><summary>Answer</summary>

It scans the whole map; use the heap or bounded sampling per run.

</details>

**8. After a restart all data was gone.**
<details><summary>Answer</summary>

No persistence; add an append-only log.

</details>

**9. Logged-out sessions came back after a restart.**
<details><summary>Answer</summary>

Deletes or expiries were not written to the log.

</details>

**10. OTPs stayed valid for hours after a crash loop.**
<details><summary>Answer</summary>

The log stored relative TTLs.

</details>

**11. Two clients both moved money and one change vanished.**
<details><summary>Answer</summary>

No WATCH, or WATCH not checked at EXEC.

</details>

**12. The hottest key keeps getting evicted.**
<details><summary>Answer</summary>

Reads do not refresh recency, or eviction removes from the wrong end.

</details>

## Cross-day scenarios
> **In one line:** the same idea showing up in several problems.
>
> **Picture:** one key that opens several doors.

**1. The parking lot, the cinema and the meeting-room booker all double-book under load. What single idea fixes all three?**
<details><summary>Answer</summary>

Each has a find-then-claim step. Make the claim atomic (lock per resource or compare-and-set) and re-check after acquiring. Add a forced-race test with a barrier (Days 5, 6, 9).

</details>

**2. A payment callback arrives twice for the vending machine, the ATM and food delivery. What is the shared fix?**
<details><summary>Answer</summary>

Idempotency: remember handled ids and make the check and the effect one atomic step. A second callback returns the first result (Days 12, 18, 19).

</details>

**3. Product wants a new pricing rule every month in three different systems. How do you stop editing core classes?**
<details><summary>Answer</summary>

Put pricing behind a Strategy interface; each rule is a new class; compose them in order with a policy object (Days 2, 6, 9, 19).

</details>

**4. Tests pass but a planted bug also passes. What does that tell you?**
<details><summary>Answer</summary>

The tests do not check that behaviour. Add a test that would fail with the bug (kill the mutant). A surviving mutant is a missing test (all days).

</details>

**5. After a restart, logged-out sessions, evicted cache keys and old offsets all came back. What is the shared mistake?**
<details><summary>Answer</summary>

Deletions were not persisted. Log deletes and evictions, store absolute deadlines, and commit offsets durably (Days 10, 17, 20).

</details>

**6. An interviewer asks to 'make it distributed' halfway through the parking lot. What do you say?**
<details><summary>Answer</summary>

In-memory locks only cover one JVM. Move the claim into the database (conditional update or unique constraint) or use a distributed lock with a fencing token; keep the object model the same.

</details>

**7. Every class in your design has 'Manager' in its name. What does the interviewer think?**
<details><summary>Answer</summary>

Responsibilities are vague. Rename by job (SpotFinder, FeeCalculator, TicketStore) and give each one reason to change (Day 2).

</details>

**8. A notification listener throws and the booking fails. How do you design observers so this never happens?**
<details><summary>Answer</summary>

Call listeners after the main change commits, outside locks, catch and log their failures, or deliver asynchronously through a queue (Days 3, 13, 17).

</details>

**9. Times are wrong at boundaries in the rate limiter, the parking fee and the KV store. What is the common rule?**
<details><summary>Answer</summary>

Use half-open intervals [start, end), integer time units, and inject the clock. Test exactly at the boundary (Days 1, 6, 11, 20).

</details>

**10. You have 45 minutes and the problem is huge (food delivery). What do you cut?**
<details><summary>Answer</summary>

Agree the core flow (place, accept, assign, deliver), code the state machine and one dispatch strategy, list the rest as extensions. Breadth in the diagram, depth in one flow (Days 1, 19).

</details>

**11. Money totals are off by a paisa in Splitwise and the food bill. Why?**
<details><summary>Answer</summary>

Using double or rounding each part separately. Use integer paise, compute totals first and give the leftover paisa to a fixed party (Days 8, 19).

</details>

**12. The interviewer asks how you know your design works without a framework. What do you show?**
<details><summary>Answer</summary>

A demo with real output, a dry-run table, a small test driver with named checks, and mutants that the tests kill (Day 1 method).

</details>

## Scorecard
> **In one line:** count your answers in three bands and repeat the weak days.
>
> **Picture:** a traffic light next to each day.

| Band | Meaning | Action |
|---|---|---|
| Green | cause, change and test all right | revisit in two weeks |
| Amber | right change, missing the test or cause | redo that day's practice set tomorrow |
| Red | wrong change | reread the day's note and its common mistakes today |

Write the date and the count per band at the bottom of this file each time you go through a day.
