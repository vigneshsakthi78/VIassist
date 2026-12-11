# Low-Level Design Master Sheet

**How to use:** one screen per day. Read the map first, then the day you are about to practise. Before an interview, read only the map, the six steps and the pattern table at the end.

## 1. Map of the track
> **In one line:** five concept days, then fifteen classic problems, each proved by a JDK 21 program with a test driver and planted bugs (mutants).
>
> **Picture:** a metro map: one line for concepts, one for problems, with every station marked.

| Day | Topic | Main idea | Verified programs |
|---|---|---|---|
| 1 | [How to Approach an LLD (Machine Coding) Round](../day-01-approach-an-lld-round.md) | Strategy (room picker), facade service | MeetingRoomLld: 8 tests, 4 mutants |
| 2 | [OOP and SOLID Applied in an LLD Round](../day-02-oop-solid-in-lld.md) | SRP, OCP rules, LSP results, ISP senders, DIP repository | SolidCheckoutLld: 12 tests, 5 mutants |
| 3 | [Design Patterns for LLD Rounds (and When to Use Each)](../day-03-design-patterns-for-lld.md) | nine GoF patterns in one shop | CoffeeShopPatterns: 14 tests, 7 mutants |
| 4 | [UML and Modelling Relationships](../day-04-uml-and-relationships.md) | composition, aggregation, association class | SchoolUmlModel: 13 tests, 6 mutants |
| 5 | [Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)](../day-05-concurrency-in-lld.md) | one lock, ordered locks, CAS with rollback | SeatBookingConcurrency: 9 tests, 4 mutants |
| 6 | [Design a Parking Lot](../day-06-parking-lot.md) | Strategy (spot, fee), facade, atomic claim | ParkingLotLld: 12 tests, 6 mutants; ParkingExtensions: 9 tests, 4 mutants |
| 7 | [Design an Elevator System](../day-07-elevator-system.md) | LOOK sweep per car, Dispatcher picks the car | ElevatorLld: 12 tests, 4 mutants; ElevatorExtensions: 8 tests, 4 mutants |
| 8 | [Design Splitwise (Expense Sharing)](../day-08-splitwise.md) | Strategy (split), netting, idempotent ids | SplitwiseLld: 13 tests, 5 mutants; SplitwiseExtensions: 8 tests, 4 mutants |
| 9 | [Design BookMyShow Seat Booking (with Concurrency)](../day-09-bookmyshow-seat-booking.md) | hold with expiry, per-seat locking | BookMyShowLld: 13 tests, 5 mutants; BookingExtensions: 8 tests, 4 mutants |
| 10 | [Design an LRU/LFU Cache Library](../day-10-lru-lfu-cache.md) | HashMap + linked list, frequency buckets, decorator | CacheLibraryLld: 13 tests, 5 mutants; CacheExtensions: 7 tests, 4 mutants |
| 11 | [Design a Rate Limiter Library](../day-11-rate-limiter.md) | Strategy (algorithm), registry, integer maths | RateLimiterLld: 12 tests, 5 mutants; RateLimiterExtensions: 8 tests, 4 mutants |
| 12 | [Design a Vending Machine (State Pattern)](../day-12-vending-machine.md) | State pattern, idempotent callbacks | VendingMachineLld: 13 tests, 5 mutants; VendingExtensions: 9 tests, 4 mutants |
| 13 | [Design a Library Management System](../day-13-library-management.md) | policy objects, reservation queue, Observer | LibraryLld: 13 tests, 6 mutants; LibraryExtensions: 8 tests, 4 mutants |
| 14 | [Design Snake and Ladder](../day-14-snake-and-ladder.md) | board as data, dice Strategy, turn loop | SnakeLadderLld: 13 tests, 5 mutants; SnakeExtensions: 8 tests, 4 mutants |
| 15 | [Design Tic-Tac-Toe and Chess Move Validation](../day-15-tic-tac-toe-and-chess-moves.md) | O(1) win check, make–unmake legality | BoardGamesLld: 14 tests, 6 mutants; ChessExtensions: 10 tests, 5 mutants |
| 16 | [Design a Logger Framework](../day-16-logger-framework.md) | Chain of levels, appender Strategy, async queue | LoggerFrameworkLld: 13 tests, 6 mutants; LoggerExtensions: 8 tests, 4 mutants |
| 17 | [Design a Pub-Sub Message Queue](../day-17-pub-sub-message-queue.md) | partitions, offsets per group, rebalancing | PubSubQueueLld: 14 tests, 6 mutants; QueueExtensions: 8 tests, 5 mutants |
| 18 | [Design an ATM](../day-18-atm.md) | State, chain of dispensers with backtracking | AtmLld: 13 tests, 5 mutants; AtmExtensions: 10 tests, 5 mutants |
| 19 | [Design a Food Delivery Order Flow (Swiggy-Style)](../day-19-food-delivery-order-flow.md) | state machine table, dispatch Strategy, atomic rider claim | FoodDeliveryLld: 13 tests, 6 mutants; DeliveryExtensions: 8 tests, 4 mutants |
| 20 | [Design an In-Memory Key-Value Store with TTL](../day-20-kv-store-with-ttl.md) | lazy + active expiry, versioned heap entries | KvStoreLld: 14 tests, 5 mutants; KvExtensions: 9 tests, 5 mutants |

All 35 programs pass all their tests (377 tests in total), and every one of the 170 mutants is killed by at least one test.

## 2. Day 1: How to Approach an LLD (Machine Coding) Round
> **In one line:** Day 1 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-01-approach-an-lld-round.md](../day-01-approach-an-lld-round.md)_

- Six steps: **requirements → entities → class diagram → APIs → code → test and extend**.
- Records for data, a service for rules, interfaces for what will change.
- Normal "no" = `Optional`; caller bug = exception.
- Half-open intervals; name the invariant and enforce it in one place.
- Test per requirement; mutants prove the tests catch real bugs.

## 3. Day 2: OOP and SOLID Applied in an LLD Round
> **In one line:** Day 2 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-02-oop-solid-in-lld.md](../day-02-oop-solid-in-lld.md)_

- **S:** split by who asks for changes. **O:** new behaviour = new class. **L:** keep the contract; return results, do not surprise. **I:** small role interfaces. **D:** depend on interfaces, inject parts.
- Composition over inheritance; records for value objects; money in paise.
- Prove it with fakes, tests per rule, and mutants.
- Theory refresher: [java-dsa Day 51](../../java-dsa/day-51-solid-design-patterns.md).

## 4. Day 3: Design Patterns for LLD Rounds (and When to Use Each)
> **In one line:** Day 3 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-03-design-patterns-for-lld.md](../day-03-design-patterns-for-lld.md)_

- Strategy = "many ways". Factory = "make the right kind". Builder = "many fields, valid at birth". Singleton = "only one". Observer = "tell everyone". State = "depends on status". Decorator = "add-ons in any mix". Chain = "pass it up". Command = "undo, queue, log".
- Always state the change a pattern protects you from; skip it when nothing will change.

## 5. Day 4: UML and Modelling Relationships
> **In one line:** Day 4 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-04-uml-and-relationships.md](../day-04-uml-and-relationships.md)_

- `<|--` inheritance, `<|..` interface, `*--` owns (dies with), `o--` groups (survives), `-->` knows, `..>` uses.
- Diamond on the owner; triangle on the parent.
- Every multiplicity is a check and a test; two-way links change in one method.
- Class diagram for structure, sequence diagram for one flow, state diagram for one object's life.

## 6. Day 5: Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)
> **In one line:** Day 5 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-05-concurrency-in-lld.md](../day-05-concurrency-in-lld.md)_

- Find shared state; find check-then-act and read-modify-write.
- Fix: one lock → per-key locks in a global order → CAS with rollback; unlock in `finally`.
- Deadlock = circular wait; sort your locks.
- Test with hooks, barriers and latches; print only deterministic results.
- Across servers: unique key, row lock, or version column.

## 7. Day 6: Design a Parking Lot
> **In one line:** Day 6 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-06-parking-lot.md](../day-06-parking-lot.md) and [day-06-practice-problems.md](../day-06-practice-problems.md)_

- Enums + one `fits` rule; `Spot` with a size; immutable `Ticket` and `Receipt`.
- Strategy for spot choice, strategy for fees; facade `ParkingLot` with the invariants.
- Ceiling hours, minimum one hour, paise.
- Atomic choose-and-occupy; forced-race test.

## 8. Day 7: Design an Elevator System
> **In one line:** Day 7 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-07-elevator-system.md](../day-07-elevator-system.md) and [day-07-practice-problems.md](../day-07-practice-problems.md)_

- Cars own floor, direction, doors and a sorted stop set; `step()` = close, open at stop, idle, or move.
- LOOK: keep direction while stops lie ahead.
- Dispatcher: travel cost with a detour for cars moving away; ties by id.
- Ticks make tests deterministic; synchronized controller for concurrent buttons.

## 9. Day 8: Design Splitwise (Expense Sharing)
> **In one line:** Day 8 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-08-splitwise.md](../day-08-splitwise.md) and [day-08-practice-problems.md](../day-08-practice-problems.md)_

- Strategies for EQUAL, EXACT, PERCENT with one remainder rule; integer paise.
- Netting keeps one direction per pair; payer excluded.
- Nets sum to zero; greedy simplify ≤ n−1 transfers, debtors pay creditors.
- Synchronized updates; tests with exact paise.

## 10. Day 9: Design BookMyShow Seat Booking (with Concurrency)
> **In one line:** Day 9 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-09-bookmyshow-seat-booking.md](../day-09-bookmyshow-seat-booking.md) and [day-09-practice-problems.md](../day-09-practice-problems.md)_

- AVAILABLE → HELD (10 min) → BOOKED; HELD → AVAILABLE on expiry or decline; BOOKED → AVAILABLE on cancel.
- Atomic all-or-nothing hold under a per-show lock; lazy expiry with injected time.
- Confirm once (atomic remove), payment outside the lock, payment-in-progress for safety.
- Multi-server: conditional updates or Redis `SET NX`.

## 11. Day 10: Design an LRU/LFU Cache Library
> **In one line:** Day 10 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-10-lru-lfu-cache.md](../day-10-lru-lfu-cache.md) and [day-10-practice-problems.md](../day-10-practice-problems.md)_

- Cache decides when; policy decides who.
- LRU: map + doubly linked list; LFU: count buckets + minFreq; ties least recent.
- Update never evicts; miss changes nothing; null rejected; stats and listeners.
- Synchronized because reads mutate policy state.

## 12. Day 11: Design a Rate Limiter Library
> **In one line:** Day 11 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-11-rate-limiter.md](../day-11-rate-limiter.md) and [day-11-practice-problems.md](../day-11-practice-problems.md)_

- Interface + per-key template + three algorithms + factory.
- Fixed: cheap, 2× boundary burst. Sliding log: exact, stores timestamps. Token bucket: bursts up to capacity, steady rate.
- Boundaries: next window at `>=`; drop at `>=`; micro-tokens; cap at capacity.
- `computeIfAbsent` + per-key lock; forced race; stampede.

## 13. Day 12: Design a Vending Machine (State Pattern)
> **In one line:** Day 12 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-12-vending-machine.md](../day-12-vending-machine.md) and [day-12-practice-problems.md](../day-12-practice-problems.md)_

- States: IDLE, HAS_MONEY, MAINTENANCE; one class each; the machine forwards buttons.
- Escrow until sale; exact change by search over limited coins; abort and refund if impossible.
- Sale is atomic: stock, coin box, change, state.

## 14. Day 13: Design a Library Management System
> **In one line:** Day 13 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-13-library-management.md](../day-13-library-management.md) and [day-13-practice-problems.md](../day-13-practice-problems.md)_

- Book (title) vs Copy (physical); Loan links Member and Copy.
- Borrow rules: limit 3, no fines, one per title; due +14 days.
- Fine strategy: 10/day after due. Reserve when none on shelf; FIFO; 3-day holds that expire.

## 15. Day 14: Design Snake and Ladder
> **In one line:** Day 14 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-14-snake-and-ladder.md](../day-14-snake-and-ladder.md) and [day-14-practice-problems.md](../day-14-practice-problems.md)_

- Board (validated jumps map) + Dice strategy + Game (queue, rules, winner).
- Turn: roll → overshoot? → move → one jump → win? → rotate unless six-rule.
- Tests use scripted dice; random dice are seeded.

## 16. Day 15: Design Tic-Tac-Toe and Chess Move Validation
> **In one line:** Day 15 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-15-tic-tac-toe-and-chess-moves.md](../day-15-tic-tac-toe-and-chess-moves.md) and [day-15-practice-problems.md](../day-15-practice-problems.md)_

- Tic-tac-toe: ±1 sums per line; win at ±N; draw at N² moves.
- Chess: turn → own-piece capture → piece pattern (blocking, pawn rules) → make, check king, unmake.
- Pawn attacks are diagonal; knights jump; sliding pieces need a clear path.

## 17. Day 16: Design a Logger Framework
> **In one line:** Day 16 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-16-logger-framework.md](../day-16-logger-framework.md) and [day-16-practice-problems.md](../day-16-practice-problems.md)_

- Logger decides whether (effective level, lazy message); appender decides where (threshold); formatter decides how.
- Tree by dots; inheritance by lookup; one logger per name.
- Additivity walks up; failures isolated; async = bounded queue + one worker + flush on close.

## 18. Day 17: Design a Pub-Sub Message Queue
> **In one line:** Day 17 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-17-pub-sub-message-queue.md](../day-17-pub-sub-message-queue.md) and [day-17-practice-problems.md](../day-17-practice-problems.md)_

- Topic → partitions (append-only logs, offsets). Key → partition → order per key.
- Group: one owner per partition; rebalance on join/leave; extras idle.
- Poll from committed offset; process; commit (at-least-once); offsets per group, monotonic.

## 19. Day 18: Design an ATM
> **In one line:** Day 18 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-18-atm.md](../day-18-atm.md) and [day-18-practice-problems.md](../day-18-practice-problems.md)_

- States: IDLE → CARD_INSERTED → AUTHENTICATED; 3 wrong PINs retain.
- Withdraw: validate → plan notes (chain + backtracking) → bank check + debit under the account lock → take notes.
- Bank enforces balance and daily limit; reverse on dispense failure.

## 20. Day 19: Design a Food Delivery Order Flow (Swiggy-Style)
> **In one line:** Day 19 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-19-food-delivery-order-flow.md](../day-19-food-delivery-order-flow.md) and [day-19-practice-problems.md](../day-19-practice-problems.md)_

- Cart: one restaurant. Bill: subtotal − coupon + 5% tax + (20 + 5/km) in paise, stored at checkout.
- Status table; one `move`; cancel only before cooking; refunds.
- Assign nearest free rider at ACCEPTED with an atomic claim; FIFO waiting list; release on delivery or cancel.

## 21. Day 20: Design an In-Memory Key-Value Store with TTL
> **In one line:** Day 20 on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

_Source: [day-20-kv-store-with-ttl.md](../day-20-kv-store-with-ttl.md) and [day-20-practice-problems.md](../day-20-practice-problems.md)_

- Entry(value, expiresAt, version), immutable; expired when `now >= expiresAt`.
- Lazy expiry on access + heap sweeper with version checks.
- SET clears TTL; INCR keeps it; TTL codes −1/−2; `compute` for atomic per-key changes.

## 22. The six steps on one card
> **In one line:** requirements, entities, class diagram, APIs, code the core, then extend and prove.
>
> **Picture:** six numbered sticky notes on a whiteboard.

1. **Requirements (5 min):** ask about scale, users, the must-have actions, money and time rules, and what is out of scope. Write them as a numbered list.
2. **Entities (5 min):** nouns become classes; give each one job. Mark values (records) versus things with identity.
3. **Class diagram (5 min):** boxes and arrows with multiplicity; name the extension points (interfaces).
4. **APIs (5 min):** method names, inputs, outputs and errors ("returns empty when full", "throws on bad input").
5. **Code the core (20 min):** the facade, the main rule, one strategy, a small demo.
6. **Extend and prove (5–10 min):** answer follow-ups by adding classes; mention concurrency; show tests or a dry run.

## 23. Which pattern for which phrase
> **In one line:** listen for the trigger phrase, then name the pattern and the change it protects you from.
>
> **Picture:** a phrasebook for interview questions.

| You hear | Pattern | Seen on |
|---|---|---|
| "different ways to pick / price / split" | Strategy | Days 1, 6, 8, 11, 19 |
| "behaves differently by status" | State | Days 3, 7, 12, 18 |
| "notify when something happens" | Observer | Days 3, 6, 12, 13 |
| "add-ons in any combination" | Decorator | Days 3, 6, 10 |
| "pass it on until someone handles it" | Chain of responsibility | Days 3, 16, 18 |
| "undo, queue, replay" | Command | Day 3; Day 20 practice (queued MULTI/EXEC commands) |
| "many optional fields, valid at creation" | Builder | Day 3 |
| "exactly one" | Singleton (enum) | Days 3, 16 |
| "create the right kind" | Factory | Day 3, and the `Kit` factory in every test driver |

## 24. Concurrency moves across the problems
> **In one line:** almost every problem has one check-then-act that must become atomic; name it and pick the smallest safe tool.
>
> **Picture:** one red circle on each class diagram, around the risky step.

| Problem | The risky step | Fix used |
|---|---|---|
| Meeting rooms, parking, BookMyShow | find free → claim | lock per room/floor/seat, or CAS; re-check after locking |
| Splitwise | update two balances of one expense | lock per group; idempotency with `putIfAbsent` |
| Cache | miss → load → put | `computeIfAbsent` with a future (load once) |
| Rate limiter | refill → spend | lock or CAS per bucket; `computeIfAbsent` for the registry |
| Vending, ATM, food delivery | state change from a callback | one lock or event queue per machine/order; idempotent ids |
| Logger | many threads writing | async queue with one writer; MDC in `ThreadLocal` |
| Pub-sub queue | commit offsets, rebalance | per-partition ownership, generation fencing |
| KV store | expire vs re-set | version numbers on heap entries; single command thread |
