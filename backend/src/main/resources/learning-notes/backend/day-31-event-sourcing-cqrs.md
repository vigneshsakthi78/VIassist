# Backend Day 31: Event sourcing and CQRS (storing facts instead of current state, aggregates rebuilt by replaying events, optimistic concurrency with an expected version measured with real threads, snapshots measured on 1.2 million events, projections and read models, checkpoints and duplicate events measured through 15 crashes, eventual consistency and read-your-writes, event versioning and upcasting, when not to use it, Axon and EventStoreDB as I know them)

**Goal:**
- Understand the idea: instead of overwriting a row with the **current state**, store every **change as an event** (`MoneyDeposited`, `MoneyWithdrawn`) and compute the state from them.
- Know the pieces you need to make it work: an **event store** with **expected-version** appends, **aggregates** that check rules, **snapshots** for long streams, **projections** that build read models (the **Q** in **CQRS**), and **upcasting** for old event versions.
- Be able to say honestly when it's worth it (audit, history, many read models) and when it's not (simple CRUD).

**How this was verified, honestly:**
- **No event store product (EventStoreDB, Axon Server, Kafka) or Spring is used on this machine; nothing was installed.** Their behaviour is described as I know it from their docs (not re-read online today) and marked as such.
- What *was* run with JDK 21 (21.0.13.1) on 6 Dec 2026, with real outputs pasted: an in-memory event store with expected-version appends, including **8 real threads** withdrawing from one account with and without it; loading a 1,234,567-event stream with and without snapshots (timings vary by run; the event counts don't); a projector that crashes at the same 15 points with and without a checkpoint stored with the view; and an upcaster chain reading three event versions.
- The thread race uses a simulated 20 µs database round trip between reading and writing, so the lost-update count **changes from run to run** (757–775 successful withdrawals where only 100 were possible, in my runs); the event-store numbers were the same every run.
- Builds on [Day 4](day-04-transactions-and-isolation.md) (lost updates and isolation), [Day 20](day-20-microservices-messaging.md) (messaging, the outbox) and [Day 25](day-25-kafka-in-depth.md) (logs and offsets).

---

## 1. Simple explanation
> **In one line:** keep the list of everything that happened, and work out the current state from that list.
>
> **Picture:** a school savings passbook: every deposit and withdrawal is written on a new line and never rubbed out; the balance is just the lines added up. A normal database is a slate where the balance is wiped and rewritten.

- **Normal (state-based) storage:** `UPDATE account SET balance = 700`. The old value and the reason are gone.
- **Event sourcing:** append `MoneyWithdrawn(300)`. The balance is the sum of the events. You can always answer "what was the balance on 1 March?" and "why?".
- **CQRS** (command query responsibility segregation): the **write side** (commands → events) and the **read side** (queries) use different models. Events feed **projections** that build tables shaped for each screen.
- The two are often used together, but either can be used alone.

## 2. Key definitions
> **In one line:** the words used in every event-sourcing discussion.
>
> **Picture:** labels on the passbook's cover.

| Term | Meaning |
|---|---|
| Event | A fact that happened, named in the past tense, never changed: `OrderPlaced`, `MoneyWithdrawn`. |
| Command | A request that may be refused: `WithdrawMoney(300)`. |
| Aggregate | An object that owns a consistency boundary (one account), checks commands against its state and emits events. |
| Stream | All events of one aggregate, in order (`account-42`). |
| Version | The number of events in the stream; used for **optimistic concurrency**. |
| Expected version | "Append only if the stream is still at version N"; otherwise a conflict. |
| Rehydrate / replay | Rebuild an aggregate's state by applying its events in order. |
| Snapshot | Saved state at version N, so loading only replays events after N. A cache, not the truth. |
| Projection / read model | A table built from events for queries (e.g. "orders per customer"). |
| Checkpoint | The last event position a projection has applied. |
| Eventual consistency | Read models catch up after a short delay. |
| Upcasting | Converting an old event version to the current shape when reading it. |

## 3. The event store and optimistic concurrency
> **In one line:** append events only if nobody else appended since you loaded; on a conflict, reload and decide again.
>
> **Picture:** two clerks with copies of the same passbook page: the second one to write sees the page has a new line and must re-check the balance before writing.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// A bank account two ways: a mutable balance row vs an append-only event stream with an expected version.
public class EventStore {
    sealed interface Event permits Deposited, Withdrawn {}
    record Deposited(long paise) implements Event {}
    record Withdrawn(long paise) implements Event {}
    static final class ConcurrencyException extends RuntimeException { ConcurrencyException(String m) { super(m); } }

    static final class Store {                                         // stream id -> events; append only if the stream is at the expected version
        private final Map<String, List<Event>> streams = new HashMap<>();
        synchronized List<Event> read(String id) { return List.copyOf(streams.getOrDefault(id, List.of())); }
        synchronized void append(String id, long expectedVersion, List<Event> events) {
            List<Event> s = streams.computeIfAbsent(id, k -> new ArrayList<>());
            if (s.size() != expectedVersion) throw new ConcurrencyException("expected version " + expectedVersion + " but stream is at " + s.size());
            s.addAll(events);
        }
    }
    static final class Account {                                       // the aggregate: state is a fold over its events
        long balance, version;
        static Account load(List<Event> evs) { Account a = new Account(); for (Event e : evs) a.apply(e); return a; }
        void apply(Event e) {
            switch (e) { case Deposited d -> balance += d.paise(); case Withdrawn w -> balance -= w.paise(); }
            version++;
        }
        List<Event> withdraw(long paise) {                             // the rule is checked against the state rebuilt from events
            if (paise > balance) throw new IllegalStateException("insufficient funds");
            return List.of(new Withdrawn(paise));
        }
    }

    public static void main(String[] args) throws Exception {
        Store store = new Store();
        store.append("acc-1", 0, List.of(new Deposited(100_000)));          // Rs 1,000.00
        Account a = Account.load(store.read("acc-1"));
        store.append("acc-1", a.version, a.withdraw(30_000));
        Account b = Account.load(store.read("acc-1"));
        System.out.println("events: " + store.read("acc-1") + " -> balance " + b.balance + " paise, version " + b.version);

        // two clerks load version 2 at the same time; both try to withdraw Rs 600 from Rs 700
        Account c1 = Account.load(store.read("acc-1")), c2 = Account.load(store.read("acc-1"));
        store.append("acc-1", c1.version, c1.withdraw(60_000));
        try { store.append("acc-1", c2.version, c2.withdraw(60_000)); }
        catch (ConcurrencyException e) {
            System.out.println("second clerk: " + e.getMessage());
            Account fresh = Account.load(store.read("acc-1"));
            try { fresh.withdraw(60_000); } catch (IllegalStateException e2) { System.out.println("  reload and retry -> " + e2.getMessage() + " (balance " + fresh.balance + ")"); }
        }

        // 8 threads x 500 attempts to withdraw Rs 10 from Rs 1,000: a balance row with read-then-write vs events with expected versions
        long start = 100_000, each = 1_000; int threads = 8, tries = 500;
        long[] row = {start}; AtomicLong rowOk = new AtomicLong();
        runAll(threads, () -> { for (int i = 0; i < tries; i++) { long bal = row[0]; if (bal >= each) { rtt(); row[0] = bal - each; rowOk.incrementAndGet(); } } });
        System.out.printf("balance row, read then write : %,d withdrawals succeeded, final balance %,d paise; money handed out %,d but balance fell only %,d%n",
            rowOk.get(), row[0], rowOk.get() * each, start - row[0]);

        Store es = new Store(); es.append("acc-2", 0, List.of(new Deposited(start)));
        AtomicLong evOk = new AtomicLong(), conflicts = new AtomicLong(), refused = new AtomicLong();
        runAll(threads, () -> {
            for (int i = 0; i < tries; i++) {
                while (true) {                                           // reload and retry on a version conflict
                    Account acc = Account.load(es.read("acc-2")); rtt();
                    try { es.append("acc-2", acc.version, acc.withdraw(each)); evOk.incrementAndGet(); break; }
                    catch (ConcurrencyException e) { conflicts.incrementAndGet(); }
                    catch (IllegalStateException e) { refused.incrementAndGet(); break; }
                }
            }
        });
        Account fin = Account.load(es.read("acc-2"));
        System.out.printf("event stream, expected version: %,d withdrawals succeeded, %,d refused (no money), final balance %,d; %d events; conflicts retried: %s%n",
            evOk.get(), refused.get(), fin.balance, es.read("acc-2").size(), conflicts.get() > 0 ? "yes" : "none this run");
    }
    static void rtt() { java.util.concurrent.locks.LockSupport.parkNanos(20_000); }   // a simulated database round trip between read and write
    static void runAll(int n, Runnable r) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(n); List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) fs.add(ex.submit(r));
        for (Future<?> f : fs) f.get();
        ex.shutdown();
    }
}
```

Real output (JDK 21):

```text
events: [Deposited[paise=100000], Withdrawn[paise=30000]] -> balance 70000 paise, version 2
second clerk: expected version 2 but stream is at 3
  reload and retry -> insufficient funds (balance 10000)
balance row, read then write : 757 withdrawals succeeded, final balance 0 paise; money handed out 757,000 but balance fell only 100,000
event stream, expected version: 100 withdrawals succeeded, 3,900 refused (no money), final balance 0; 101 events; conflicts retried: yes
```

What it shows:
- The stream holds the facts (`Deposited(100000)`, `Withdrawn(30000)`); the balance (70,000 paise) is computed from them, and the **version** is the number of events.
- Two clerks loaded version 2. The first append succeeded; the second got **"expected version 2 but stream is at 3"**. After reloading, the rule check said **insufficient funds**. The expected version turns a race into a clean conflict.
- **8 threads, 500 tries each, Rs 10 at a time from Rs 1,000:**
  - A **balance row with read-then-write** handed out money for **757 withdrawals** (Rs 7,570) in the pasted run while the balance only fell by Rs 1,000. Updates overwrote each other: the classic **lost update** ([Day 4](day-04-transactions-and-isolation.md)). The exact number changes every run.
  - The **event stream with expected versions** allowed **exactly 100** withdrawals and refused the rest. The stream has 101 events, the balance is 0, and conflicts were retried.
- In a database, the expected-version check is a unique constraint on `(stream_id, version)`: two inserts for version 3 can't both succeed. EventStoreDB and Axon have it built in, as I know them.
- A rule that spans **two aggregates** (transfer between accounts) can't use one expected version: use a **saga / process manager** that reacts to events and issues compensating commands ([Day 20](day-20-microservices-messaging.md)).

```sql
-- not run: an event store table in PostgreSQL
CREATE TABLE events (
  global_position BIGSERIAL PRIMARY KEY,           -- order across all streams, for projections
  stream_id   TEXT NOT NULL,
  version     INT  NOT NULL,                        -- 1, 2, 3 ... within the stream
  type        TEXT NOT NULL, schema_version INT NOT NULL,
  data        JSONB NOT NULL, metadata JSONB,       -- metadata: user, correlation id, causation id, time
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (stream_id, version));                     -- the expected-version check
-- append at expected version 2: INSERT ... (stream_id, version) VALUES ('acc-1', 3) -> a unique violation means a conflict
```

## 4. Snapshots: fast loads for long streams
> **In one line:** save the state every N events, then load = the latest snapshot + the events after it.
>
> **Picture:** writing "balance carried forward" at the top of every new passbook page.

```java
import java.util.*;

// Loading an aggregate with 1,234,567 events: full replay vs a snapshot every N events. Events are stored as text and parsed on load, like rows read from a store.
public class Snapshots {
        record Snapshot(long version, long balance) {}
    static long delta(String e) { long a = Long.parseLong(e, 2, e.length(), 10); return e.charAt(0) == 'D' ? a : -a; }   // parse "D:123" / "W:45"
    public static void main(String[] args) {
        int n = 1_234_567; Random r = new Random(31); String[] stream = new String[n]; long bal = 0;
        for (int i = 0; i < n; i++) { boolean dep = bal < 1_000 || r.nextBoolean(); long amt = 1 + r.nextInt(500); if (!dep && amt > bal) amt = bal; stream[i] = (dep ? "D:" : "W:") + amt; bal += dep ? amt : -amt; }
        long expected = bal;
        for (int every : new int[]{0, 100_000, 10_000, 1_000}) {
            List<Snapshot> snaps = new ArrayList<>();                    // written as the stream grew: one snapshot each `every` events
            if (every > 0) { long b = 0; for (int i = 0; i < n; i++) { b += delta(stream[i]); if ((i + 1) % every == 0) snaps.add(new Snapshot(i + 1, b)); } }
            long best = Long.MAX_VALUE, applied = 0, result = 0;
            for (int rep = 0; rep < 7; rep++) {                          // repeat; keep the fastest (the first runs warm up the JIT)
                long t0 = System.nanoTime();
                Snapshot s = snaps.isEmpty() ? new Snapshot(0, 0) : snaps.get(snaps.size() - 1);
                long b = s.balance(); applied = 0;
                for (int i = (int) s.version(); i < n; i++) { b += delta(stream[i]); applied++; }
                best = Math.min(best, System.nanoTime() - t0); result = b;
            }
            System.out.printf("%-26s: events applied on load %,9d, load time %,8.3f ms, balance correct: %s, snapshots stored %,d%n",
                every == 0 ? "no snapshots" : "snapshot every " + String.format("%,d", every), applied, best / 1e6, result == expected, snaps.size());
        }
        // a snapshot must never be the source of truth: change the code, and old snapshots are wrong
        long buggy = 0; for (int i = 0; i < n; i++) buggy += Math.abs(delta(stream[i]));   // imagine an old version that added withdrawals
        System.out.printf("a snapshot written by buggy code says %,d instead of %,d: delete snapshots and replay the events to fix it%n", buggy, expected);
    }
}
```

Real output (JDK 21):

```text
no snapshots              : events applied on load 1,234,567, load time   12.283 ms, balance correct: true, snapshots stored 0
snapshot every 100,000    : events applied on load    34,567, load time    0.331 ms, balance correct: true, snapshots stored 12
snapshot every 10,000     : events applied on load     4,567, load time    0.046 ms, balance correct: true, snapshots stored 123
snapshot every 1,000      : events applied on load       567, load time    0.005 ms, balance correct: true, snapshots stored 1,234
a snapshot written by buggy code says 309,472,871 instead of 97,993: delete snapshots and replay the events to fix it
```

What it shows:
- Replaying **1,234,567** events (parsed from text, like rows from a store) took about **12 ms** in memory. From disk or over a network it would be far slower.
- With a snapshot every 100,000 / 10,000 / 1,000 events, a load replayed only **34,567 / 4,567 / 567** events. The time fell with it (timings vary by run).
- More snapshots cost storage (12 / 123 / 1,234 of them). Most aggregates have short streams and need no snapshots at all; add them when you measure slow loads.
- **A snapshot is a cache.** If the code that built it had a bug, it's wrong (here 309,472,871 instead of 97,993). Delete the snapshots and replay the events, which were never wrong. Version your snapshot format, and rebuild snapshots when it changes.

## 5. Projections and read models (CQRS)
> **In one line:** a projector reads events in order and updates a read table; store its checkpoint **with** the table so a crash never applies an event twice.
>
> **Picture:** a class monitor copying passbook lines into a "total per child" chart, writing down the last line number copied on the same chart.

```java
import java.util.*;

// A read model (orders per customer) built from the event log by a projector that may crash and see events twice.
public class Projections {
    record Ev(long position, String customer, long amount) {}
    public static void main(String[] args) {
        Random r = new Random(7); List<Ev> log = new ArrayList<>(); String[] cust = {"asha", "bala", "chitra", "dev"};
        for (int i = 1; i <= 10_000; i++) log.add(new Ev(i, cust[r.nextInt(4)], 1 + r.nextInt(1_000)));
        Map<String, Long> truth = new TreeMap<>(); for (Ev e : log) truth.merge(e.customer(), e.amount(), Long::sum);

        for (String mode : new String[]{"no checkpoint check", "checkpoint with the view"}) {
            Map<String, Long> view = new TreeMap<>(); long checkpoint = 0, committedCheckpoint = 0; int crashes = 0;
            Set<Long> crashAt = new HashSet<>(); Random cr = new Random(3); while (crashAt.size() < 15) crashAt.add(1L + cr.nextInt(10_000));   // the same 15 crash points in both runs
            long pos = 0;                                                // the projector restarts from the committed checkpoint
            while (pos < log.size()) {
                Ev e = log.get((int) pos);
                if (mode.startsWith("checkpoint") && e.position() <= checkpoint) { pos++; continue; }   // already applied: skip
                view.merge(e.customer(), e.amount(), Long::sum);
                if (mode.startsWith("checkpoint")) checkpoint = e.position();   // stored in the same transaction as the view row
                pos++;
                if (pos % 100 == 0) committedCheckpoint = pos;               // the consumer offset is committed every 100 events
                if (crashAt.remove(e.position())) { crashes++; pos = committedCheckpoint; }   // crash: re-read from the last committed offset
            }
            boolean ok = view.equals(truth);
            long over = 0; for (String c : cust) over += view.get(c) - truth.get(c);
            System.out.printf("%-26s: %d crashes, view correct: %s, overcounted by %,d%n", mode, crashes, ok, over);
        }

        // the lag: a user writes, then reads the view before the projector has caught up
        long writePos = 10_001, projected = 9_990;
        System.out.println("read right after write: the view is at position " + projected + ", the write is at " + writePos
            + " -> stale; fix: return the position with the write and wait (or read the aggregate) until view >= " + writePos);
    }
}
```

Real output (JDK 21):

```text
no checkpoint check       : 15 crashes, view correct: false, overcounted by 396,547
checkpoint with the view  : 15 crashes, view correct: true, overcounted by 0
read right after write: the view is at position 9990, the write is at 10001 -> stale; fix: return the position with the write and wait (or read the aggregate) until view >= 10001
```

What it shows:
- The projector consumed 10,000 events and crashed at the same **15** points both times. After each crash it re-read from the last **committed offset** (every 100 events), so some events arrived **twice**.
- **Without a checkpoint check**, the view **overcounted by 396,547**: duplicates were added again. This is at-least-once delivery ([Day 25](day-25-kafka-in-depth.md)).
- **With the checkpoint stored in the same transaction as the view rows**, already-applied positions were skipped and the view was **exactly right**. Other ways to get the same effect: idempotent updates (`SET total = ...` from a recomputation, or upserts keyed by event id).
- **Read models are eventually consistent.** Right after a write, the view may not have the new event yet. Options: return the event's position with the command result and let the client wait until the view reaches it; read the aggregate itself for "my own latest change"; or update the UI optimistically.
- **Rebuilding:** a new screen needs a new view? Create a new projection, replay all events from position 0 into a new table, then switch queries to it. This is one of event sourcing's biggest strengths.

## 6. Versioning events: upcasting
> **In one line:** events live forever but the code changes; convert old versions to the current shape when reading.
>
> **Picture:** old passbook pages in rupees and new pages in paise; the clerk converts the old lines while reading them.

```java
import java.util.*;
import java.util.function.*;

// Events are stored forever, but the code changes. Old versions are upgraded when read (upcasting).
public class Upcasting {
    record Stored(String type, int version, Map<String, String> data) {}
    record MoneyDeposited(long paise, String currency) {}                 // the current shape (v3)
    static final Map<Integer, UnaryOperator<Stored>> UP = Map.of(
        1, s -> new Stored(s.type(), 2, Map.of("paise", String.valueOf(Math.round(Double.parseDouble(s.data().get("rupees")) * 100)))),   // v1: "rupees" as a decimal string
        2, s -> new Stored(s.type(), 3, Map.of("paise", s.data().get("paise"), "currency", "INR")));                                     // v2 had no currency
    static MoneyDeposited read(Stored s) {
        while (s.version() < 3) s = UP.get(s.version()).apply(s);          // run the chain until the current version
        return new MoneyDeposited(Long.parseLong(s.data().get("paise")), s.data().get("currency"));
    }
    public static void main(String[] args) {
        List<Stored> stream = List.of(
            new Stored("MoneyDeposited", 1, Map.of("rupees", "250.50")),
            new Stored("MoneyDeposited", 2, Map.of("paise", "10000")),
            new Stored("MoneyDeposited", 3, Map.of("paise", "1999", "currency", "INR")),
            new Stored("MoneyDeposited", 1, Map.of("rupees", "0.10")));
        long total = 0;
        for (Stored s : stream) { MoneyDeposited m = read(s); total += m.paise(); System.out.println("  v" + s.version() + " " + new TreeMap<>(s.data()) + " -> " + m); }
        System.out.println("total " + total + " paise, from events written by three versions of the code");
        System.out.println("0.1 + 0.2 as doubles = " + (0.1 + 0.2) + " ; that's why the current version stores whole paise");
    }
}
```

Real output (JDK 21):

```text
  v1 {rupees=250.50} -> MoneyDeposited[paise=25050, currency=INR]
  v2 {paise=10000} -> MoneyDeposited[paise=10000, currency=INR]
  v3 {currency=INR, paise=1999} -> MoneyDeposited[paise=1999, currency=INR]
  v1 {rupees=0.10} -> MoneyDeposited[paise=10, currency=INR]
total 37059 paise, from events written by three versions of the code
0.1 + 0.2 as doubles = 0.30000000000000004 ; that's why the current version stores whole paise
```

What it shows:
- Three versions of `MoneyDeposited` were in one stream: v1 stored rupees as a decimal string, v2 stored paise without a currency, and v3 has both. A chain of **upcasters** (v1→v2, v2→v3) turned every event into the current record, and the total (37,059 paise) is right.
- **Never edit stored events.** Add new versions and upcasters, or a new event type. Breaking changes (renaming the meaning of a field) are new event types.
- Store **money as integers** (paise): `0.1 + 0.2` as doubles printed `0.30000000000000004`.
- Other options, as I know them: weak schema (tolerant readers that ignore unknown fields and default missing ones), or copy-and-transform the whole store into a new one (a big migration, rarely needed).

## 7. When to use it, and when not
> **In one line:** use it where history, audit and many views matter; avoid it for simple CRUD.
>
> **Picture:** a passbook is perfect for a bank; for a school's lost-and-found list, a slate is fine.

Good fits:
- Money, ledgers, orders, inventory, bookings: where "what happened and why" is a requirement.
- Many different read models from the same facts (reports, search, dashboards).
- Temporal questions ("state at time T") and debugging by replay.

Costs:
- More moving parts (store, projectors, checkpoints, upcasters), eventual consistency for reads, and harder ad-hoc queries on the write side.
- **Deleting personal data** (GDPR, as I know it) conflicts with "never change events": keep personal data out of events, or encrypt it with a per-user key and delete the key ("crypto-shredding").
- Teams new to it often model events as CRUD (`AccountUpdated`), which keeps all the costs and loses the benefits.

## 8. Tools in Spring (as I know them, not run)
> **In one line:** Axon Framework gives aggregates, an event store and projections; EventStoreDB is a database made for streams; Kafka is a log, not an aggregate store.
>
> **Picture:** buying a ready-made passbook system instead of ruling your own pages.

```java
// not run: Axon Framework style (annotations as I know them)
@Aggregate
class BankAccount {
  @AggregateIdentifier String id; long balance;
  @CommandHandler BankAccount(OpenAccount c) { AggregateLifecycle.apply(new AccountOpened(c.id())); }
  @CommandHandler void handle(WithdrawMoney c) { if (c.paise() > balance) throw new InsufficientFunds(); AggregateLifecycle.apply(new MoneyWithdrawn(id, c.paise())); }
  @EventSourcingHandler void on(AccountOpened e) { id = e.id(); }
  @EventSourcingHandler void on(MoneyWithdrawn e) { balance -= e.paise(); }
}
@Component class BalanceProjection { @EventHandler void on(MoneyWithdrawn e) { /* update the read table */ } }
```

- **EventStoreDB**: append with an expected revision, subscriptions for projections, and per-stream reads, as I know it.
- **Kafka** is great for **publishing** events to other services (via the outbox, [Day 20](day-20-microservices-messaging.md)), but it has no per-key expected-version append, so it's a poor primary store for aggregates.
- A plain **PostgreSQL** table (§3) is a perfectly good event store for many systems.

## 9. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the passbook printer.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `sealed interface Event permits ...` + `switch (e) { case Deposited d -> ... }` | the compiler knows every subtype, so the switch must cover them all (no `default` needed); pattern matching binds `d` | `if (e instanceof Deposited d) ... else if ...` | O(1) |
| `record Deposited(long paise)` | a final class with a constructor, accessors, `equals`, `hashCode`, `toString` | a hand-written immutable class | - |
| `List.copyOf(list)` | an unmodifiable copy (or the same list if already unmodifiable) | `Collections.unmodifiableList(new ArrayList<>(l))` | O(n) |
| `synchronized` methods on the store | one lock for the store object; the size check and the append happen together | a database unique constraint on (stream, version) | lock per call |
| `AtomicLong.incrementAndGet` | a CAS loop on a long | `synchronized` counter | O(1) |
| `Long.parseLong(s, 2, s.length(), 10)` | parses part of a string without making a substring | `Long.parseLong(s.substring(2))` | O(length) |
| `Map.of(...)` | an immutable map whose **iteration order is unspecified** (it can differ between JVM runs) | `new HashMap<>()` + puts | O(1) get; print through a `TreeMap` for a fixed order |
| `UnaryOperator<Stored>` | a `Function<T, T>`; the upcaster chain is a map from version to function | an interface with `apply` | O(1) per step |

## 10. Common mistakes
> **In one line:** the ways event-sourced systems go wrong.
>
> **Picture:** the bank's list of passbook accidents.

1. **No expected-version check**, so two writers both append and break a rule.
2. **CRUD events** (`AccountUpdated` with the whole row) instead of meaningful facts.
3. **Editing or deleting stored events** to fix a bug, instead of new correcting events.
4. **Treating snapshots as the truth** and never rebuilding them.
5. **Projections without checkpoints or idempotency**: duplicates after restarts.
6. **Reading the view right after writing** and showing stale data with no plan.
7. **Personal data inside events** with no deletion strategy.
8. **Huge aggregates** (all orders of a customer in one stream): long loads and constant conflicts; keep aggregates small.
9. **Using Kafka as the aggregate store** without per-key optimistic concurrency.
10. **Event sourcing everything**, including simple settings and lookup tables.

## 11. Every-corner checklist
> **In one line:** questions to ask for each aggregate and projection.
>
> **Picture:** the auditor's clipboard.

- What is the aggregate boundary? Which rules must be checked inside it?
- Event names in the past tense, with only the needed data, money as integers, and metadata (user, correlation id)?
- Expected-version appends, with reload-and-retry or a clear error on conflict?
- Stream length: are snapshots needed? Is the snapshot format versioned?
- Each projection: its checkpoint stored with its data, idempotent, rebuildable from position 0?
- How do users see their own writes (positions, reading the aggregate, optimistic UI)?
- How are old event versions read (upcasters, tolerant readers)?
- How is personal data deleted?

## 12. Interview questions with answers
> **In one line:** short answers that show you've built one.
>
> **Picture:** the whiteboard round.

1. **What is event sourcing?** Storing every state change as an immutable event and deriving the state by replaying them.
2. **What is CQRS?** Separate models for writes (commands) and reads (queries); read models are built from events or changes.
3. **How do you prevent two writers from breaking a rule?** Append with an expected version (a unique (stream, version) constraint); on conflict, reload and re-check.
4. **Why snapshots and when?** To load long streams quickly; add them when loads are measurably slow; they are caches you can rebuild.
5. **How do projections handle duplicates?** Store the checkpoint with the view in one transaction, or make updates idempotent.
6. **How do you deal with eventual consistency?** Return the position, wait for the view, read the aggregate for one's own writes, or update the UI optimistically.
7. **How do you change an event's shape?** New versions with upcasters (or tolerant readers); never edit stored events.
8. **How do you handle a transaction across aggregates?** A saga or process manager with compensating events.
9. **How do you delete personal data?** Keep it out of events, or encrypt per user and delete the key.
10. **Is Kafka an event store?** It's a great log for publishing events; it lacks per-aggregate optimistic appends, so it's not ideal as the source of truth for aggregates.
11. **What's the outbox's role here?** With event sourcing the event store *is* the outbox: a publisher reads new events and sends them to other services.
12. **When would you not use it?** Simple CRUD with no need for history, audit or multiple views.

## 13. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Two withdrawals together made a balance negative.** Appends without an expected version; add the unique (stream, version) constraint and retry on conflict.
2. **After a deployment, balances on the dashboard are doubled.** The projector restarted from an old offset and re-applied events; store the checkpoint with the view.
3. **Loading big customer accounts takes seconds.** Very long streams; add snapshots or split the aggregate.
4. **A bug wrote wrong snapshots.** Delete them; replay from events; version the snapshot format.
5. **Users don't see the order they just placed.** The read model lags; return the position and wait, or show the order from the command result.
6. **Old events fail to deserialize after a refactor.** Add an upcaster for the old version; keep a test with real old events.
7. **A user asks for their data to be deleted.** Crypto-shredding or keeping personal data in a separate deletable store referenced by id.
8. **Every change to a "Customer" aggregate conflicts.** The aggregate is too big and busy; split it by what must be consistent together.

## 14. Practice tasks
> **In one line:** the 12-problem set is [day-31-practice-problems.md](day-31-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Rehydrating an aggregate, expected-version appends, a command handler with rules, a snapshot plus tail load, a projection with a checkpoint, an idempotent projection by event id, read-your-writes waiting on a position, upcasting a chain of versions, a saga with compensation, temporal queries ("balance at time T"), rebuilding a projection with a catch-up switch, and crypto-shredding.

## 15. Quick revision
> **In one line:** event sourcing on one card.
>
> **Picture:** the sticky note on the passbook.

- Store facts (past-tense events); state = replaying them; never edit events.
- Append with an expected version; on conflict reload and re-check.
- Snapshots are rebuildable caches for long streams.
- Projections build read models; checkpoint with the data; rebuild by replay; reads are eventually consistent.
- Upcast old versions; money as integers; plan personal-data deletion; don't use it for plain CRUD.
