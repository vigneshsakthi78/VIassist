# Low-Level Design Weak Spots

**How to use:** these are the 239 mistakes collected from every day note's "Common mistakes" and every practice set's "Common mistakes in these changes". Tick a box only when you can say why it is wrong and what the right design is. Untick boxes are your study list.

## The five most common weak spots across the track
> **In one line:** the same few errors cause most failed LLD rounds.
>
> **Picture:** the five potholes everyone hits on the same road.

- [ ] **Check-then-act races:** finding a free resource and claiming it in two steps (Days 1, 5, 6, 9, 19).
- [ ] **Money in double, or rounding pieces separately:** use integer paise and allocate the leftover (Days 2, 6, 8, 19).
- [ ] **Boundaries:** closed intervals, `<=` vs `<` at expiry, off-by-one in fees and windows (Days 1, 6, 11, 20).
- [ ] **God classes and `if` chains on type:** use Strategy, State or polymorphism (Days 2, 3, 6, 12).
- [ ] **No proof:** no dry run, no tests, no planted bugs; say how you know it works (Day 1).

## Day 1: How to Approach an LLD (Machine Coding) Round
> **In one line:** the traps people fall into on Day 1; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-01-approach-an-lld-round.md](../day-01-approach-an-lld-round.md)_

- [ ] **Coding before asking questions:** you build the wrong thing and run out of time.
- [ ] **One giant class** with every field and method: no clear responsibilities, impossible to extend.
- [ ] **Classes for everything:** `RoomIdGenerator`, `RoomValidator`, `RoomFactoryManager` for a ten-line problem; keep it as simple as the requirements allow.
- [ ] **Exposing internals:** returning the internal `Map` lets callers add overlapping bookings.
- [ ] **Exceptions for normal outcomes** ("room full") or silent `null` returns; use `Optional` or a result type.
- [ ] **Closed intervals by accident** (`<=`), which rejects back-to-back meetings.
- [ ] **No demo or tests:** the interviewer cannot see that it works.
- [ ] **Patterns without a reason:** say which change a pattern protects you from.

## Day 2: OOP and SOLID Applied in an LLD Round
> **In one line:** the traps people fall into on Day 2; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-02-oop-solid-in-lld.md](../day-02-oop-solid-in-lld.md)_

- [ ] **Interfaces for everything:** one interface per class with one implementation forever adds noise. Add an interface where change is likely or where you need a fake.
- [ ] **Inheritance for code reuse only:** `class Wallet extends Order` to reuse a field. Use composition.
- [ ] **`double` for money:** `0.1 + 0.2 != 0.3`. Use `long` paise or `BigDecimal`.
- [ ] **Getters that leak:** returning the real `List` lets callers bypass rules. Return `List.copyOf` or an unmodifiable view.
- [ ] **Exceptions as normal flow** in an interface contract, which breaks substitution.
- [ ] **`instanceof` chains** on your own types instead of polymorphism (pattern matching over a *sealed* result type is fine and exhaustive).
- [ ] **Creating dependencies with `new` inside services**, which makes testing impossible.

## Day 3: Design Patterns for LLD Rounds (and When to Use Each)
> **In one line:** the traps people fall into on Day 3; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-03-design-patterns-for-lld.md](../day-03-design-patterns-for-lld.md)_

- [ ] **Naming patterns without a reason.** Always say which change the pattern protects you from.
- [ ] **Singleton everywhere**, which creates hidden global state and order-dependent tests.
- [ ] **State as a giant `switch`** spread over many methods; one forgotten case breaks the machine.
- [ ] **Observer that iterates the live list** while a listener unsubscribes, giving `ConcurrentModificationException`.
- [ ] **Decorator that forgets to call `inner`** (the mutant): totals silently drop the base price.
- [ ] **Builder that returns invalid objects** because `build()` does not validate.
- [ ] **Chain without an end**: a `NullPointerException` or a silently lost request.
- [ ] **Command undo that only pops** the history and never reverses the change.

## Day 4: UML and Modelling Relationships
> **In one line:** the traps people fall into on Day 4; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-04-uml-and-relationships.md](../day-04-uml-and-relationships.md)_

- [ ] **Diamond on the wrong end.** The diamond sits on the whole (owner), not on the part.
- [ ] **Inheritance for "has-a".** `Car extends Engine` is wrong; a car *has* an engine.
- [ ] **Two-way links updated in two places**, so they drift apart (the one-sided mutants).
- [ ] **Multiplicity drawn but never enforced** in code or tests.
- [ ] **Many-to-many with link data stuffed into one side** (a `grade` field on `Student`); use an association class.
- [ ] **Public constructor for a composed part**, so parts appear without an owner.
- [ ] **Drawing every getter and setter**: the diagram becomes unreadable; show the important members only.
- [ ] **Too much UML.** In a 60-minute round, one class diagram and maybe one sequence diagram is plenty.

## Day 5: Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)
> **In one line:** the traps people fall into on Day 5; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-05-concurrency-in-lld.md](../day-05-concurrency-in-lld.md)_

- [ ] **Locking writes but not reads**: readers may see stale or half-updated data.
- [ ] **Using a thread-safe map but racing between two calls** (`containsKey` then `put`).
- [ ] **Locking on different objects** in different methods, so the "lock" protects nothing.
- [ ] **Locks in inconsistent order** across code paths: deadlock.
- [ ] **Forgetting `unlock()` in `finally`**: one exception leaves the lock held forever.
- [ ] **`volatile` for compound actions**: `volatile int count; count++` is still a race.
- [ ] **Holding a lock while calling slow or unknown code** (network, listeners): everyone waits.
- [ ] **Testing with `Thread.sleep` hoping for a race**: flaky; use barriers and latches.
- [ ] **Assuming a Java lock works across servers.**

## Day 6: Design a Parking Lot
> **In one line:** the traps people fall into on Day 6; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-06-parking-lot.md](../day-06-parking-lot.md) and [day-06-practice-problems.md](../day-06-practice-problems.md)_

- [ ] Size rules scattered across classes (`if (vehicle instanceof Car && spot.size == ...)` everywhere).
- [ ] Inheritance trees like `CarSpot`, `BikeSpot`, `TruckSpot` with duplicated code; one `Spot` with a size is enough.
- [ ] Fees in `double`; minutes rounded down; no minimum charge.
- [ ] Forgetting "lot full" and "plate already inside".
- [ ] Tickets that can be reused; no check that exit time is after entry.
- [ ] Using `System.currentTimeMillis()` inside the logic, so tests cannot control time.
- [ ] No word about concurrent gates.
- [ ] Letting petrol cars take chargers "because they were free".
- [ ] Putting `if (pass)` inside every fee strategy instead of one decorator around any strategy.
- [ ] Charging the lost-ticket penalty but forgetting to free the spot.
- [ ] Searching tickets by plate without checking the ticket is still open.
- [ ] Board listeners that recount the whole building on every event (slow) or are called while a lock is held (deadlock risk).
- [ ] Forgetting that entry time for a lost ticket must come from the system's record, not the driver's word.

## Day 7: Design an Elevator System
> **In one line:** the traps people fall into on Day 7; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-07-elevator-system.md](../day-07-elevator-system.md) and [day-07-practice-problems.md](../day-07-practice-problems.md)_

- [ ] One class doing everything (movement, dispatch, buttons, display).
- [ ] No clear movement rule; or SSTF without noticing starvation.
- [ ] Real `Thread.sleep` timing, making tests slow and flaky; use ticks.
- [ ] Hall calls and car calls treated the same: a car call is bound to its car; a hall call needs dispatch.
- [ ] Duplicate stops in a list, causing repeated door openings; use a sorted set.
- [ ] No validation of floors.
- [ ] Ignoring direction in the hall call: a person wanting UP is picked up by a car going DOWN.
- [ ] Dropping a broken car's stops instead of handing them to another car.
- [ ] Checking capacity only when assigning, not when people board.
- [ ] Fire mode that clears stops but keeps accepting new hall calls.
- [ ] Counting ticks wrongly (forgetting the door open and close ticks).
- [ ] Treating "no car available" as an exception that crashes the controller instead of a queued or refused call.

## Day 8: Design Splitwise (Expense Sharing)
> **In one line:** the traps people fall into on Day 8; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-08-splitwise.md](../day-08-splitwise.md) and [day-08-practice-problems.md](../day-08-practice-problems.md)_

- [ ] `double` money; rounding without assigning the remainder.
- [ ] No validation that exact amounts or percents add up.
- [ ] Storing both "A owes B" and "B owes A".
- [ ] Letting the payer owe himself.
- [ ] Settle-up that accepts overpayment, silently turning a debtor into a creditor.
- [ ] Simplification that changes someone's net or makes creditors pay.
- [ ] Mixing up the sign convention for net balances; say "positive means gets money back".
- [ ] Dividing first and rounding each share, so shares no longer add up to the total.
- [ ] Mixing groups so a flat debt cancels a trip debt.
- [ ] Deleting by recomputing everything from scratch without the deleted expense, but forgetting idempotency ids.
- [ ] Treating a retry as a new expense (double charge).
- [ ] Storing both "A owes B 10" and "B owes A 10" instead of netting.

## Day 9: Design BookMyShow Seat Booking (with Concurrency)
> **In one line:** the traps people fall into on Day 9; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-09-bookmyshow-seat-booking.md](../day-09-bookmyshow-seat-booking.md) and [day-09-practice-problems.md](../day-09-practice-problems.md)_

- [ ] Booking directly without a hold, so the seat is taken while the user is paying.
- [ ] Checking all seats, then marking them in a separate unlocked step (the classic race).
- [ ] A global lock for all shows, so one blockbuster slows every booking.
- [ ] Holds that never expire, so seats disappear from sale.
- [ ] Off-by-one expiry; using wall-clock time inside the logic.
- [ ] Releasing seats on payment failure but forgetting on timeout (or vice versa).
- [ ] Allowing confirm twice, charging the card twice.
- [ ] Partial holds when one seat of a group is taken.
- [ ] Applying the multiplier to the total after rounding each seat differently.
- [ ] Checking only the left neighbour for the single-seat rule.
- [ ] Refund based on booking time instead of time before the show.
- [ ] Letting a hold expire while the card is being charged, then double-booking.
- [ ] Refunding the full price including fees the policy says are not refundable.

## Day 10: Design an LRU/LFU Cache Library
> **In one line:** the traps people fall into on Day 10; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-10-lru-lfu-cache.md](../day-10-lru-lfu-cache.md) and [day-10-practice-problems.md](../day-10-practice-problems.md)_

- [ ] Updating an existing key counts as an insert and evicts something.
- [ ] `get` does not refresh recency (that makes FIFO, not LRU).
- [ ] LFU forgets to reset the minimum count for a new key.
- [ ] LFU ties broken by the wrong end of the bucket.
- [ ] Policy and store drift apart after `remove`.
- [ ] Evicting **after** inserting, so the new key can be its own victim when the policy sees it as oldest.
- [ ] Unsynchronized `get` because "reads are safe": not for LRU/LFU.
- [ ] O(n) eviction by scanning all entries.
- [ ] Using `<=` in the expiry check, so entries live one tick too long.
- [ ] Reading the real clock inside the cache, which makes tests flaky; inject the clock.
- [ ] `get` then `put` for loading, so concurrent misses all call the database (cache stampede).
- [ ] Caching a failed load forever.
- [ ] Forgetting to remove expired entries, so the size limit counts dead data.

## Day 11: Design a Rate Limiter Library
> **In one line:** the traps people fall into on Day 11; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-11-rate-limiter.md](../day-11-rate-limiter.md) and [day-11-practice-problems.md](../day-11-practice-problems.md)_

- [ ] Using wall-clock time inside the algorithm, which makes tests flaky.
- [ ] Off-by-one at window boundaries.
- [ ] Losing fractional refills; letting tokens grow without a cap.
- [ ] A global lock for all keys (slow) or no lock at all (over-admits under load).
- [ ] Check and increment in two steps without atomicity.
- [ ] Unbounded per-key state for millions of IPs (memory leak).
- [ ] Composite limits that consume from one limiter even when another rejects.
- [ ] Creating a new limiter on every call, so nobody is ever limited.
- [ ] Spending a token in the first limiter of a composite before checking the second.
- [ ] Retry hints of 0 ms that cause clients to hammer the server.
- [ ] Unlimited users because a missing plan returned null and was treated as "no limit".
- [ ] Using wall-clock time, so a clock change refills every bucket.

## Day 12: Design a Vending Machine (State Pattern)
> **In one line:** the traps people fall into on Day 12; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-12-vending-machine.md](../day-12-vending-machine.md) and [day-12-practice-problems.md](../day-12-practice-problems.md)_

- [ ] Greedy change with limited coin counts.
- [ ] Mixing escrow coins into the coin box before the sale succeeds, so a cancel cannot return the exact coins.
- [ ] Dispensing first and checking change afterwards (item gone, no change).
- [ ] Forgetting to reduce the coin box when paying change.
- [ ] Giant `switch(state)` in every method instead of state classes.
- [ ] Letting maintenance accept coins, or restocking while a customer is mid-purchase.
- [ ] Not handling "sold out" and "unknown code" while keeping the money.
- [ ] Dispensing on the second callback (no idempotency by payment id).
- [ ] Holding coins forever when the customer walks away.
- [ ] Decrementing stock when the card is tapped instead of when the bank approves.
- [ ] Firing the alert on every sale below the threshold, flooding the operator.
- [ ] Accepting new coins while waiting for the bank.

## Day 13: Design a Library Management System
> **In one line:** the traps people fall into on Day 13; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-13-library-management.md](../day-13-library-management.md) and [day-13-practice-problems.md](../day-13-practice-problems.md)_

- [ ] Modelling only `Book` with a count, so you cannot say *which* copy is late.
- [ ] Fining the due date itself (off by one).
- [ ] Letting anyone borrow a copy on hold.
- [ ] Reservation queue as a stack (newest first).
- [ ] Ignoring unpaid fines or the loan limit.
- [ ] Holds that never expire, so a copy waits forever.
- [ ] Reservations allowed while a copy is on the shelf.
- [ ] Renewing from today instead of from the old due date (gives extra days).
- [ ] Ignoring the per-type renewal limit.
- [ ] Putting a returned copy back on the shelf while someone is waiting for the title.
- [ ] Daily jobs that resend the same notice every run.
- [ ] Fines computed with time-of-day instead of whole days, so returning at 9 am and 5 pm give different fines.

## Day 14: Design Snake and Ladder
> **In one line:** the traps people fall into on Day 14; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-14-snake-and-ladder.md](../day-14-snake-and-ladder.md) and [day-14-practice-problems.md](../day-14-practice-problems.md)_

- [ ] Clamping an overshoot to the last cell (an instant win).
- [ ] Not validating jumps (snake going up, jump on cell 100, two jumps on one cell, loops).
- [ ] Hard-coded `Random` with no seed, so tests are flaky.
- [ ] Turn order with an index that is never wrapped, or not rotated after a move.
- [ ] Continuing to accept turns after a win.
- [ ] Mixing board logic and game logic in one god class.
- [ ] Using `if` chains for every snake and ladder instead of a map.
- [ ] Applying the bounce but skipping the jump on the new cell.
- [ ] Undoing only the last six instead of the whole streak.
- [ ] A streak counter shared across players.
- [ ] Ending the game at the first winner when places were requested.
- [ ] Printing the wrong place number because the last player was added first.
- [ ] Hard-coding rule variants with `if` flags all over the turn loop instead of strategies.

## Day 15: Design Tic-Tac-Toe and Chess Move Validation
> **In one line:** the traps people fall into on Day 15; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-15-tic-tac-toe-and-chess-moves.md](../day-15-tic-tac-toe-and-chess-moves.md) and [day-15-practice-problems.md](../day-15-practice-problems.md)_

- [ ] Scanning the whole board after every tic-tac-toe move (O(N²)) instead of O(1) sums.
- [ ] Forgetting the anti-diagonal, or adding the centre to only one diagonal.
- [ ] No draw detection.
- [ ] Sliding pieces that ignore blockers; knights that are blocked.
- [ ] Pawns capturing forward or moving diagonally to empty squares.
- [ ] Allowing capture of your own pieces.
- [ ] Ignoring pins and "king walks into check".
- [ ] Using pawn movement rules to decide attacked squares.
- [ ] Giant `switch` on piece type instead of polymorphism.
- [ ] Checking only king moves when detecting mate.
- [ ] Forgetting to move the rook during castling, or checking only the king's landing square.
- [ ] Using "is the king on e1 now" instead of a moved history.
- [ ] Keeping the en passant right for more than one move, or forgetting to remove the captured pawn.
- [ ] Not restoring extra state in make–unmake (castling rights, en passant square).
- [ ] Promoting only to a queen with no choice.

## Day 16: Design a Logger Framework
> **In one line:** the traps people fall into on Day 16; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-16-logger-framework.md](../day-16-logger-framework.md) and [day-16-practice-problems.md](../day-16-practice-problems.md)_

- [ ] Building expensive messages before checking the level (string concatenation in `debug(...)`).
- [ ] Copying the parent's level into the child at creation time, so later changes are ignored.
- [ ] Creating a new logger per call (no registry), losing configuration.
- [ ] Unsynchronized writes mixing lines from different threads.
- [ ] An appender exception propagating into business code.
- [ ] Unbounded async queues (out-of-memory under bursts) or forgetting to flush on shutdown.
- [ ] Duplicated lines because additivity sends records to both child and root appenders unintentionally.
- [ ] Substituting pattern tokens inside the user's message.
- [ ] A static (shared) context map instead of a thread-local one.
- [ ] Forgetting to clear the MDC, so pooled threads carry old request ids.
- [ ] Storing a reference to the live MDC map in the record instead of a copy.
- [ ] Rolling after writing, making files one line too long.
- [ ] Building JSON with string concatenation and no escaping.
- [ ] Rolling while another thread is writing.

## Day 17: Design a Pub-Sub Message Queue
> **In one line:** the traps people fall into on Day 17; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-17-pub-sub-message-queue.md](../day-17-pub-sub-message-queue.md) and [day-17-practice-problems.md](../day-17-practice-problems.md)_

- [ ] Promising global ordering; only per-partition ordering is real.
- [ ] Partitioning randomly, losing per-key order.
- [ ] One offset shared by all groups.
- [ ] Not reassigning partitions when a consumer dies (orphaned partitions).
- [ ] Giving one partition to two members of the same group (duplicate work).
- [ ] Committing before processing (at-most-once by accident).
- [ ] Letting a late commit move the offset backwards.
- [ ] More consumers than partitions and expecting more throughput.
- [ ] Retrying forever, blocking the partition.
- [ ] Dead-lettering without committing, so the message is consumed again.
- [ ] Renumbering offsets after deletion.
- [ ] Silently skipping deleted data for slow consumers.
- [ ] Off-by-one in time search (skipping the exact timestamp).
- [ ] Accepting commits from consumers that lost their partitions.

## Day 18: Design an ATM
> **In one line:** the traps people fall into on Day 18; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-18-atm.md](../day-18-atm.md) and [day-18-practice-problems.md](../day-18-practice-problems.md)_

- [ ] Debiting before confirming the machine can pay.
- [ ] Greedy note selection without backtracking.
- [ ] Checking balance outside the lock (overdraft under concurrency).
- [ ] Not resetting the wrong-PIN counter after success, or not retaining the card.
- [ ] Allowing operations before authentication.
- [ ] Forgetting the daily limit across several withdrawals.
- [ ] Not updating cassette counts.
- [ ] One giant class doing session, cash and banking.
- [ ] Reversing an amount sent by the caller instead of the recorded one.
- [ ] Transaction ids unique only per machine (the bug this program first had).
- [ ] Retrying a debit without an id (double debit).
- [ ] Crediting deposits before counting, or crediting fake notes.
- [ ] Timeout counting from login instead of the last action.
- [ ] Forgetting to take a faulty machine out of service.

## Day 19: Design a Food Delivery Order Flow (Swiggy-Style)
> **In one line:** the traps people fall into on Day 19; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-19-food-delivery-order-flow.md](../day-19-food-delivery-order-flow.md) and [day-19-practice-problems.md](../day-19-practice-problems.md)_

- [ ] Allowing items from two restaurants in one cart.
- [ ] Floating-point rupees (rounding errors); use paise.
- [ ] Recomputing the bill later from current prices.
- [ ] Status changes scattered across classes with no transition rules.
- [ ] Allowing cancellation after the food is cooked or picked up without a policy.
- [ ] Picking the first free rider instead of the nearest (or best) one.
- [ ] Choosing and claiming a rider in two steps (double assignment).
- [ ] Dropping orders when no rider is free instead of queueing them.
- [ ] Uncapped surge.
- [ ] Recomputing the fee after checkout.
- [ ] Refunding in full regardless of status (or never refunding).
- [ ] Re-offering the order to the rider who just declined.
- [ ] Forgetting to free a declining rider.
- [ ] Banning a rider from all orders after one rejection.

## Day 20: Design an In-Memory Key-Value Store with TTL
> **In one line:** the traps people fall into on Day 20; tick each one you can explain and avoid.
>
> **Picture:** warning signs along a mountain road.

_Source: [day-20-kv-store-with-ttl.md](../day-20-kv-store-with-ttl.md) and [day-20-practice-problems.md](../day-20-practice-problems.md)_

- [ ] Off-by-one at the deadline (`>` instead of `>=`), or mixing seconds and milliseconds.
- [ ] Keeping an old TTL after a plain overwrite (or dropping it on `INCR`).
- [ ] A sweeper that trusts stale heap entries and deletes re-set keys.
- [ ] Only lazy expiry: memory grows forever with keys nobody reads.
- [ ] Scanning the whole map to sweep (O(n) per run).
- [ ] `get` then `put` for increments (lost updates).
- [ ] Unconditional `remove(k)` when expiring, deleting a value written a moment later.
- [ ] In tests: sharing a mutable clock between tests without resetting it (this program's first run failed 6 tests for exactly that reason).
- [ ] Evicting the newest key (iterating from the wrong end).
- [ ] Using an insertion-ordered map, so reads never refresh recency.
- [ ] Evicting live keys while expired ones are still sitting in memory.
- [ ] Applying queued commands immediately instead of at EXEC.
- [ ] Ignoring WATCH, which brings back the lost-update bug.
- [ ] Logging relative TTLs, which restart at every replay.
- [ ] Not logging evictions and expiry deletions, so replay resurrects them.
- [ ] Replaying expired keys and relying on the sweeper to clean them later (a short window serves stale data).
