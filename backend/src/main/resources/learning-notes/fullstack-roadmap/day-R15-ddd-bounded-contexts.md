# Day R15: DDD and Bounded Contexts (Aggregates, Value Objects, Context Maps, Splitting a Monolith, a Three-Service Exercise)

> **Who this is for:** a Java developer who has split code into "controller, service, repository" layers, and is now asked "where should the microservice boundaries be?" or "why is this rule in three places?".
> **Goal for today:**
> - Speak the DDD vocabulary precisely: ubiquitous language, entity, value object, aggregate, domain event, repository, bounded context, context map.
> - Design an aggregate that protects its own rules.
> - Draw a context map (customer/supplier, anti-corruption layer, published language, ...).
> - Split a monolith along context boundaries, step by step.
> - Build three real services (Booking, Capacity, Billing) and watch eventual consistency, idempotency and an outbox at work, including two real bugs the design lets through.
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026: three real **Spring Boot 3.5.16** services (JDK 21.0.13), each in its own JVM on ports 18150 (Booking), 18151 (Capacity) and 18152 (Billing), called by a small Java `HttpClient` driver. Storage is in memory (maps and a queue) to keep the focus on boundaries. Anything marked **(from memory, not run on the box)** was not run.
>
> **Fixes after the first run (disclosed):** none to the code. The two design gaps in section 6.4 (an invoice for a cancelled booking, and a duplicate invoice under a new event id) are real results of the first run. I kept them on purpose and explain the fixes, but the fixes themselves were **not** implemented or run.

---

## 0. The big picture

**One line:** DDD says: model the software on the business's own language, and draw hard boundaries where that language changes meaning.

**Analogy:** in a shipping company, the word "booking" means different things on different floors. To sales, it's a customer's request with a price. To the operations floor, it's "slots held on a sailing". To finance, it's a reason to raise an invoice. If one `Booking` class tries to serve all three floors, it grows 80 fields and every change breaks someone. DDD gives each floor its own model (a **bounded context**) and makes the hand-overs between floors explicit.

**New terms**
- **Domain:** the business area (container shipping). **Subdomain:** a part of it (booking, capacity, billing). **Core domain:** the part that makes the company special (worth the best developers). **Supporting / generic subdomain:** needed but not special (billing could be bought).
- **Ubiquitous language:** the exact words the business uses, used the same way in code, tests and conversations, **inside one context**.
- **Bounded context:** a boundary (often one service or module) inside which one model and one language apply.
- **Entity:** an object with an identity that stays the same while its data changes (a `Booking` with id B1001).
- **Value object:** an object defined only by its values, immutable, compared by value (`Teu(3)`, `Money(850, USD)`, `CustomerCode("C01")`).
- **Aggregate:** a cluster of entities and value objects changed together, with one **aggregate root** that's the only door in. It's the unit of consistency (one transaction).
- **Invariant:** a rule that must always be true (TEU between 1 and 8; a rejected booking can't be cancelled).
- **Domain event:** something that happened, named in the past tense (`BookingConfirmed`).
- **Repository (DDD sense):** stores and loads whole aggregates, one per aggregate root.
- **Context map:** a picture of the contexts and the relationship between each pair.

---

## 1. Building blocks, in code (all from the real Booking service)

### 1.1 Value objects: validation lives in the type
```java
record CustomerCode(String value) { CustomerCode { if (value == null || !value.matches("C\\d{2}")) throw new DomainException("bad customer code " + value); } }
record Teu(int value) { Teu { if (value < 1 || value > 8) throw new DomainException("TEU must be 1..8, got " + value); } }
```
A Java `record` is a natural value object: immutable, and `equals`/`hashCode` compare values. The **compact constructor** validates once, so an invalid `Teu` can't exist anywhere in the program. Compare `int teu` scattered across 20 methods, each maybe checking, maybe not.

### 1.2 The aggregate root protects the rules
```java
static class Booking {
  final String id; final CustomerCode customer; final String voyage; final Teu teu; Status status = Status.REQUESTED;
  final List<Object> events = new ArrayList<>();
  void confirm() { require(Status.REQUESTED, "confirm"); status = Status.CONFIRMED;
                   events.add(new BookingConfirmed(UUID.nameUUIDFromBytes(("conf-" + id).getBytes()).toString(), id, customer.value(), teu.value())); }
  void reject()  { require(Status.REQUESTED, "reject"); status = Status.REJECTED; }
  void cancel()  { if (status != Status.CONFIRMED && status != Status.REQUESTED) throw new DomainException("cannot cancel a " + status + " booking"); status = Status.CANCELLED; }
  private void require(Status s, String op) { if (status != s) throw new DomainException("cannot " + op + " a " + status + " booking"); }
}
```
- **Behaviour methods** (`confirm`, `cancel`), not setters. The state machine is: REQUESTED → CONFIRMED / REJECTED / CANCELLED; CONFIRMED → CANCELLED.
- The aggregate **records the domain event** when it changes; the application service publishes it.
- The event id is derived from the booking id (`nameUUIDFromBytes`), so re-running the same confirmation produces the **same event id**. That matters for de-duplication (section 6).
- This is the opposite of an **anemic domain model** (entities with only getters/setters, and all rules in "service" classes).

**Aggregate design rules (Vaughn Vernon's, from memory, not run on the box):** keep aggregates small; reference other aggregates **by id**, not by object; change **one aggregate per transaction**; use domain events and eventual consistency between aggregates.

### 1.3 Real output: the rules enforced through HTTP
```
POST   :18150/bookings   {"customer":"X1","voyage":"V100","teu":1}  -> 400 {"error":"bad customer code X1"}
POST   :18150/bookings   {"customer":"C04","voyage":"V100","teu":9} -> 400 {"error":"TEU must be 1..8, got 9"}
POST   :18150/bookings/B1003/cancel                                 -> 409 {"error":"cannot cancel a REJECTED booking"}
POST   :18150/bookings/B1001/cancel                                 -> 200 {"id":"B1001","status":"CANCELLED"}
POST   :18150/bookings/B1001/cancel                                 -> 409 {"error":"cannot cancel a CANCELLED booking"}
```

---

## 2. Bounded contexts and the context map

**One line:** each context owns its model and data; relationships between contexts are designed, named and documented.

Our three contexts:
| Context | Its word for the thing | Owns | Type |
|---|---|---|---|
| **Booking** (port 18150) | Booking (customer, voyage, TEU, status) | bookings, the outbox | core |
| **Capacity** (port 18151) | Hold of **slots** on a **sailing** (`SAIL-V100`) | sailings, holds | supporting |
| **Billing** (port 18152) | **Invoice** with an amount, referencing a booking id | invoices | generic (could be an ERP) |

**Context map** (U = upstream, D = downstream):
```
            Customer/Supplier (sync REST)                 Published Language (event)
 Booking (D) ───────────────────────────► Capacity (U)     Booking (U) ───── BookingConfirmed ─────► Billing (D)
     │  Anti-Corruption Layer: CapacityGateway                                (Billing conforms to the event)
     │  "3 TEU on V100"  ⇄  "hold 3 slots on SAIL-V100"
```
**Relationship patterns (one line each):**
- **Customer/Supplier:** the downstream's needs feed into the upstream's planning.
- **Conformist:** the downstream just accepts the upstream's model as is.
- **Anti-Corruption Layer (ACL):** the downstream translates the upstream's model into its own, so foreign words never leak in.
- **Open Host Service + Published Language:** the upstream offers a stable, documented API or event format for everyone.
- **Shared Kernel:** two teams share a small common model (risky: changes need both teams).
- **Separate Ways:** no integration at all.
- **Partnership:** two teams succeed or fail together and plan together.

**The ACL in the real code:**
```java
static class CapacityGateway {
  private final RestClient http = RestClient.create("http://127.0.0.1:18151");
  /** translates "booking for voyage V100, 3 TEU" into Capacity's language: "hold 3 slots on sailing SAIL-V100" */
  boolean reserve(Booking b) {
    try {
      http.post().uri("/sailings/{c}/holds", "SAIL-" + b.voyage).contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("holdKey", b.id, "slots", b.teu.value())).retrieve().toBodilessEntity();
      return true;
    } catch (HttpClientErrorException.Conflict e) { return false; }      // their 409 becomes our "rejected"
  }
}
```
"Sailing", "slots", "holdKey" and HTTP 409 never appear in the `Booking` aggregate. If Capacity renames things, only the gateway changes.

---

## 3. The three-service exercise, end to end (real output)

Capacity starts with `SAIL-V100` = 10 slots. **Billing is not started yet.**
```
POST   :18150/bookings   {"customer":"C01","voyage":"V100","teu":3} -> 200 {"id":"B1001","status":"CONFIRMED"}
POST   :18150/bookings   {"customer":"C02","voyage":"V100","teu":4} -> 200 {"id":"B1002","status":"CONFIRMED"}
POST   :18150/bookings   {"customer":"C03","voyage":"V100","teu":5} -> 200 {"id":"B1003","status":"REJECTED"}
GET    :18151/sailings/SAIL-V100  -> 200 {"sailingCode":"SAIL-V100","totalSlots":10,"holds":{"B1001":3,"B1002":4}}
POST   :18151/sailings/SAIL-V100/holds   {"holdKey":"B1002","slots":4} -> 200 {"holdKey":"B1002","slots":4,"replayed":true}
GET    :18150/outbox  -> 200 {"relayLog":["billing down, will retry B1001","billing down, will retry B1001","billing down, will retry B1001"],"pending":2}
```
**Dry run of B1003:** 3 + 4 = 7 slots used, 3 free. B1003 asks for 5 → Capacity answers 409 → the ACL returns `false` → `b.reject()` → REJECTED. Booking never sees "409".

**Idempotent hold:** sending the same `holdKey` B1002 again returned `replayed: true` and didn't take 4 more slots. Retries are safe.

**Booking keeps working while Billing is down.** The two `BookingConfirmed` events wait in the outbox. Then Billing was started:
```
GET    :18150/outbox    -> 200 {"relayLog":[... 23 × "billing down, will retry B1001" ..., "delivered B1001","delivered B1002"],"pending":0}
GET    :18152/invoices  -> 200 [{"invoiceNo":"INV-1","customerCode":"C01","reference":"B1001","amountUsd":2550},
                                {"invoiceNo":"INV-2","customerCode":"C02","reference":"B1002","amountUsd":3400}]
```
(The relay log had 23 identical "billing down" lines; I've shortened them here. The relay runs every 500 ms.)

This is **eventual consistency**: for about 12 seconds the system was "booked but not invoiced", then it converged by itself.

---

## 4. The outbox pattern

**One line:** save the aggregate change and the event in the **same transaction**, and let a separate relay publish the event later, retrying until it succeeds.

**Why:** "save to DB, then send to Kafka/HTTP" has a crash window. Saved but not sent = lost event. Sent but the DB rolled back = a ghost event. With an outbox table there's one local transaction, and the relay gives **at-least-once** delivery.

```java
repo.put(b.id, b);                                   // "one transaction": save the aggregate AND its events together
b.events.forEach(ev -> outbox.add((BookingConfirmed) ev)); b.events.clear();

@Scheduled(fixedDelay = 500)
void relay() {                                         // the outbox relay: at-least-once delivery to Billing
  BookingConfirmed e;
  while ((e = outbox.peek()) != null) {
    try { billing.post().uri("/events/booking-confirmed").contentType(MediaType.APPLICATION_JSON).body(e).retrieve().toBodilessEntity();
          outbox.poll(); relayLog.add("delivered " + e.bookingId()); }
    catch (ResourceAccessException ex) { relayLog.add("billing down, will retry " + e.bookingId()); return; }
  }
}
```
- **`peek` first, `poll` only after success.** If you `poll` first, an event sent to a dead Billing is gone (practice P2, mutant M1).
- **At-least-once means duplicates.** If Billing processes the event but the reply is lost, the relay sends it again. So the consumer must be **idempotent**:
```java
@PostMapping("/events/booking-confirmed")
Invoice on(@RequestBody BookingConfirmed e) {             // idempotent consumer: same eventId -> same invoice
  return byEvent.computeIfAbsent(e.eventId(), k -> new Invoice("INV-" + (byEvent.size() + 1), e.customerCode(), e.bookingId(), RATE.multiply(BigDecimal.valueOf(e.teu()))));
}
```
- **Head-of-line blocking:** all 23 retries were for B1001, and B1002 waited behind it. That keeps the order, which you want for one aggregate. For unrelated aggregates, use one queue per key (that's what Kafka partitions by key give you).
- In production (from memory, not run on the box): the outbox is a DB table written in the same `@Transactional` as the aggregate. The relay is a poller (`SELECT ... FOR UPDATE SKIP LOCKED`), or **Debezium** reading the outbox table from the WAL (R6's logical replication) into Kafka. The consumer stores processed event ids in its own table, in the same transaction as its own change.

---

## 5. Splitting a monolith along contexts

**One line:** first make the boundaries real **inside** the monolith (modules, no shared tables), then move one context out at a time.

**Steps (the strangler fig approach):**
1. **Event storming / language mapping:** list the business events ("Booking requested", "Slots held", "Invoice raised") and the words each team uses. Where a word changes meaning, there's a boundary.
2. **Modularize inside the monolith:** one package or Maven module per context, with only public "API" classes visible between them (ArchUnit or Spring Modulith can enforce it). **(tools from memory, not run on the box)**
3. **Split the data:** no module reads another's tables. Replace cross-context joins with API calls or replicated read models.
4. **Replace direct calls between contexts with events** where possible (the outbox inside the monolith already works).
5. **Extract one context** (often a supporting one, like Billing, first) behind its API; route traffic to it (a gateway, R14) while the old code path is removed: the strangler fig.
6. Repeat. Stop when the remaining monolith is one cohesive context. Not every context needs to be its own service.

**Signs of a wrong boundary:** two services always deploy together; a change in one needs a change in another every time; chatty synchronous calls in loops; a "shared database" that both write; a distributed transaction (2PC) to keep them consistent.

**Saga** = a business transaction across contexts as a series of local transactions + compensations. Ours is a tiny saga: book → hold slots → (later) invoice. Cancelling should **compensate**: release the hold and issue a credit note. **Choreography** = each service reacts to events; **orchestration** = one coordinator tells each step what to do. (Concepts; the compensation wasn't built here.)

---

## 6. What the real run exposed (design gaps worth knowing)

### 6.1 Cancel didn't release capacity
After `B1001` was cancelled, Capacity still showed `"holds":{"B1001":3,"B1002":4}`. Nothing told Capacity. **Fix:** the aggregate records `BookingCancelled`, and Capacity (or the gateway) releases the hold. That's a compensation step.

### 6.2 An invoice for a cancelled booking
`INV-1` was raised for B1001 although B1001 was cancelled **before** Billing even came up: the `BookingConfirmed` event was already in the outbox. Events are facts ("it was confirmed"); a later fact (`BookingCancelled`) must follow and Billing must react (a credit note). **Never delete events from the outbox to "undo" them.**

### 6.3 Same booking, new event id → duplicate invoice (real output)
```
POST   :18152/events/booking-confirmed   {"eventId":"replay-test","bookingId":"B1002","customerCode":"C02","teu":4} -> 200 {"invoiceNo":"INV-3",...,"reference":"B1002","amountUsd":3400}
POST   :18152/events/booking-confirmed   {"eventId":"replay-test",...}                                              -> 200 {"invoiceNo":"INV-3",...}
GET    :18152/invoices -> 200 [INV-1 (B1001), INV-2 (B1002), INV-3 (B1002)]
```
The same `eventId` twice → the same INV-3 (de-duplication worked). But a **different** event id for the same booking produced a second invoice for B1002. De-duplicating by message id only protects against transport retries; it doesn't stop a producer bug from emitting two different events for one fact. **Fix:** also make the **business key** unique in Billing (one invoice per booking id + reason), e.g. a unique constraint.

### 6.4 What "eventually consistent" really costs
For ~12 seconds the system was inconsistent (booked, not invoiced). The business must agree that this is fine, and the UI should say "invoice pending" instead of showing nothing.

---

## 7. Gotchas (quick list)
1. One giant shared `Booking` class across services = no bounded contexts, just a distributed monolith.
2. Setters on aggregates let any code break invariants (practice P1 mutant M1).
3. Reference other aggregates by id; don't load the world into one transaction.
4. A shared database between contexts silently couples them.
5. Without an ACL, the upstream's words leak into your core model.
6. `poll` before send = lost events. `peek` + `poll` after success = at-least-once = duplicates.
7. Consumers must be idempotent, by event id **and** by business key.
8. Events are facts: compensate with new events; never delete history.
9. Synchronous calls in a chain multiply latency and failure rates; use events when the caller doesn't need the answer now.
10. Not every context needs to be a microservice. A well-modularized monolith is often the right answer.

## 8. Interview questions and answers
1. **What is a bounded context?** A boundary inside which one model and language apply consistently; often one service or module.
2. **Entity vs value object?** An entity has an identity that persists through changes; a value object is defined by its values and is immutable (Java records fit well).
3. **What is an aggregate, and why keep it small?** A consistency boundary changed in one transaction through its root. Small aggregates mean fewer conflicts and faster transactions.
4. **What is an anti-corruption layer?** A translation layer that keeps another context's model out of yours (our `CapacityGateway`).
5. **Name the context map patterns.** Customer/Supplier, Conformist, ACL, Open Host Service, Published Language, Shared Kernel, Partnership, Separate Ways.
6. **How do aggregates in different services stay consistent?** Domain events + eventual consistency; sagas with compensations for multi-step processes.
7. **What is the outbox pattern?** Store the event in the same local transaction as the state change; a relay publishes it at least once.
8. **Why must consumers be idempotent?** At-least-once delivery produces duplicates (lost acks, retries).
9. **How do you split a monolith?** Find contexts (event storming), modularize inside, split data, use events, extract one context at a time (strangler fig).
10. **Anemic domain model?** Entities with only data and rules in services; DDD prefers behaviour on the aggregate.
11. **Core vs supporting vs generic subdomain?** Where the business differentiates (invest), needed but not special (build simply), commodity (buy).

## 9. Scenario questions
1. **"Our Booking table has 120 columns used by sales, ops and finance."** Identify contexts; give each its own model; publish events so others build their own views.
2. **"Invoices sometimes appear twice."** At-least-once delivery without idempotent consumption, or two events for one fact. Dedupe by event id and add a unique business key.
3. **"Cancelling a booking leaves capacity blocked."** Missing compensation: publish `BookingCancelled` and release the hold.
4. **"Every Billing outage takes Booking down."** Booking calls Billing synchronously. Use an outbox/event so Booking doesn't depend on Billing's availability.
5. **"Capacity renamed 'slots' to 'units', and 30 classes in Booking broke."** No ACL. Put a translation layer at the edge.
6. **"Should Billing be a microservice?"** Only if it has its own team, release cadence, scaling needs or data ownership. Otherwise a module with a clear API is enough.

## 10. Revision summary
- Language changes meaning → context boundary. Each context owns its model and data.
- Value objects validate in the constructor (records). The aggregate root protects the invariants through behaviour methods and records domain events.
- Context map: Booking → Capacity (customer/supplier + ACL: TEU ⇄ slots, 409 ⇄ rejected), Booking → Billing (published language event).
- Real run: 3 + 4 confirmed, 5 rejected (3 free); idempotent hold replay; Billing down → 23 retries, then both delivered; eventual consistency in ~12 s.
- Outbox: `peek`, send, `poll`. At-least-once → idempotent consumers.
- Real gaps: no capacity release on cancel, an invoice for a cancelled booking, and a duplicate invoice under a new event id. Fix with compensating events and a business-key unique constraint.
- Split a monolith: modularize, split data, add events, extract one context at a time.

Practice: [day-R15-practice.md](day-R15-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).
