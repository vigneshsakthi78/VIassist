# Day 103: Design an Event-Sourced Bank Account (store **every change as an event** in an append-only stream, rebuild the account by **replaying** its events, reject concurrent writers with **optimistic concurrency** on the stream version, make retried commands **idempotent**, speed up loading with **snapshots**, read old events through an **upcaster**, and keep a **projection** up to date with a crash-safe **checkpoint**)

**Goal:**
- Design the core of an event-sourced system, at a size you can write in an interview:
  - **The event store:** streams (one per account) of events with versions 1, 2, 3, …, plus a global log with positions. `append(stream, expectedVersion, events)` succeeds only if the stream is still at `expectedVersion`; a batch whose event ids are already stored is a retry and changes nothing.
  - **The aggregate:** an `Account` rebuilt by applying its events in order; `decide(state, command)` checks the business rules (open, not closed, enough money, zero balance to close) and returns the new events or a rejection.
  - **The command handler:** load → decide → append; on a version conflict, **reload and decide again**.
  - **Snapshots** every N events, so loading reads the snapshot plus the events after it.
  - **An upcaster** that turns old schema-1 events (amounts in rupees) into schema 2 (paise) when they are read, so old data never has to be rewritten.
  - **A projection** (balances and totals) fed from the global log in batches, with a checkpoint saved together with its state.
- Get the edge cases right: the same command sent twice after a lost reply, two withdrawals racing for the same money, a snapshot read from the wrong version, an aggregate version counted from the tail only, a projection crashing in the middle of a batch, and imported events in an old format.
- Know what interviewers probe: why events and not just the current row, how optimistic concurrency works on an append-only stream, why the retry must re-run the business rules, where idempotency comes from, when snapshots help, how schemas evolve, and how read models stay consistent.
- Ready for: "Design a bank account with event sourcing", "Implement an event store", "What is CQRS?", "How do you handle concurrent updates without locks?", "How do you rebuild a read model?", "How do you change an event's format after a year in production?".

**Run:** `javac EventStoreLab.java && java EventStoreLab` on JDK 21 (about 1.5 s: a demo, 4 random worlds of 3,000 commands, a fixed race between two writers, an 8-thread stress test, then 9 planted bugs each re-run on everything). The timed part uses the lab's classes: `javac EventStoreLab.java EventStoreTimed.java && java EventStoreTimed` (about 12 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `EventStoreLab` printed the same output on 6 runs (md5 `436f010d`), and the pasted output is a 7th. The stress test uses 8 real threads, so its interleavings differ between runs; it prints only facts that must hold in every interleaving (sums, no negative balance, no version gaps), which is why the md5 doesn't change.
- **Checks inside the lab:** 4 seeded worlds of 3,000 commands on 30 accounts (8 of them imported with schema-1 deposits), with 5% of commands sent twice as if the reply was lost, a snapshot every 5 events, and a projection that catches up every 97 commands and crashes in 30% of its batches.
  - **The truth:** the same business rules written a second time as a plain state machine on arrays, with no events at all. Every command's result must match, and every account's replayed state, its snapshot-plus-tail state, and the projection must equal the truth. Versions must have no gaps and no event id may appear twice.
  - **The race:** two handlers load an account with 100, both decide "withdraw 80", and both append, in that fixed order. The second must get a conflict, reload and be rejected.
- **Checked by a separate program:** `xcheck.py` reads a dump of every command and result from 2 worlds and replays them with the rules written again in Python: 0 differences in 6,278 results, in the final state of every account and in the projection's totals. It also shows that 7 of the 9 planted bugs change what it sees (section 7); the other two only show in the race.
- `EventStoreTimed` checks that the snapshot path gives the same state as a full replay. Times are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - **The planted bug `SNAPSHOT_SHARED_STATE`** (the snapshot and the loaded account were the same object) **was caught 0 times.** In my handler the loaded account is changed only by applying stored events, which also moves its version, so the shared object stayed consistent. That bug needs code that changes the aggregate before the append succeeds, which this design doesn't do. I replaced it with `EVENT_ID_PER_ATTEMPT` (event ids made fresh on each attempt instead of derived from the command id), a common way to defeat idempotency.
  - I added the demo, and later a `dump <bug>` option for `xcheck.py`; neither changes the normal output.
  - In `EventStoreTimed` the first version built the snapshot in a confusing way and measured a snapshot at the head (no tail); it now measures a snapshot 50 events behind. I also changed the contention mix from two-thirds withdrawals (most were rejected once the money ran out) to half and half. All 7 timed runs are from after these changes.
  - The md5 runs were after all of these.

**What you'll be able to do after this:**
- Write an event store with optimistic concurrency and idempotent appends, an aggregate, snapshots, an upcaster and a projection from memory.
- Explain how event sourcing avoids lost updates without locks, and what it costs.
- Answer "design a ledger / bank account / order system with an audit trail" with the right model in the first five minutes.

---

## 1. Words you need today

**One-line summary:** the events are the truth; everything else (the current balance, reports, search) is computed from them and can be rebuilt.

| Word | Meaning | Example |
|---|---|---|
| **Event** | A fact that happened, in the past tense, never changed or deleted | `DEPOSITED 10,000 paise` |
| **Command** | A request that may be rejected | `withdraw 30,000 from acct-a` |
| **Stream** | The ordered events of one aggregate | all events of `acct-a` |
| **Version** | An event's number inside its stream: 1, 2, 3, … with no gaps | the 4th event of `acct-a` has version 4 |
| **Global position** | An event's number in the log of all streams | used by projections |
| **Aggregate** | The object whose rules protect consistency, rebuilt from its stream | `Account` |
| **Rehydrate / replay** | Build the aggregate by applying its events in order | `for (e : events) a.apply(e)` |
| **Optimistic concurrency** | Append only if the stream is still at the version you read; otherwise conflict | `append("acct-a", 3, ...)` |
| **Idempotent** | Doing it twice has the same effect as once | a resent deposit adds money once |
| **Snapshot** | The aggregate's state at some version, saved to skip replaying from 1 | `open 35000 v3` |
| **Upcaster** | Code that converts an old event schema to the current one when reading | rupees → paise |
| **Projection / read model** | A view built from events for queries | balances, totals per day |
| **Checkpoint** | The last global position a projection has applied | resume from checkpoint + 1 |
| **CQRS** | Command Query Responsibility Segregation: writes go to aggregates, reads to projections | |
| **Catch-up subscription** | Read the global log from a position onward, in batches, then keep following | |

---

## 2. Requirements

**Functional:**
- Open an account, deposit, withdraw, close (only at zero balance).
- Reject a withdrawal larger than the balance, any operation on a closed or unopened account, and amounts ≤ 0.
- Show the current balance of any account and totals across accounts.
- Keep the full history: every change, in order, forever.
- Accept accounts imported from an old system whose deposits were recorded in rupees.

**Non-functional:**
- **No lost updates:** two concurrent withdrawals must not both spend the same money.
- **Exactly-once effect:** a command resent after a timeout must not apply twice.
- **Loads stay fast** for accounts with many events.
- **Read models are rebuildable** and never miss or double-count an event, even if they crash.
- **Schema evolution** without rewriting stored events.

**Out of scope today:** a distributed event store (we use one in-memory store with a lock), event encryption and GDPR erasure (mentioned in section 11), sagas across accounts (Day 74's saga orchestrator).

---

## 3. Entities and responsibilities

| Class | Responsibility | Knows about |
|---|---|---|
| `Event` (record) | stream, version, global position, event id, type, schema, amount | nothing |
| `NewEvent` (record) | what `decide` returns: id, type, amount (no version yet) | nothing |
| `EventStore` | append with version check and id de-duplication; read a stream; read the global log; upcast on read | events |
| `Account` | state (opened, closed, balance, version) and `apply(event)` | events |
| `decide(account, command)` | the business rules; returns events or throws a rejection | `Account`, `Command` |
| `Repo` | load = snapshot (copy) + events after it; take a snapshot every N events | store, `Account` |
| `Handler` | the command loop: dedup check, load, decide, append, reload and retry on conflict | repo, `decide` |
| `BalanceProjection` | balances and totals from the global log, with a checkpoint | store |
| `Truth` | the rules again as a plain state machine, only for testing | nothing |

**Why `decide` is a pure function:** given the same state and command, it returns the same events. That makes the retry after a conflict safe (decide again on fresh state) and makes the rules easy to test without a store.

---

## 4. The flow

**A command, step by step:**
```text
client ──withdraw(id=2, acct-a, 30000)──► Handler
  1. store.contains(eventId = 2 * 4)?  yes → "ok (duplicate)"   (the reply to the first send was lost)
  2. a = repo.load(acct-a)              snapshot v3 (copy) + events v4.. → state, version
  3. events = decide(a, cmd)            rules → [WITHDRAWN 30000, id 8]  or "rejected: insufficient funds"
  4. store.append(acct-a, a.version, events)
        version still a.version? → assign v(a.version+1), position head+1, store
        no → Conflict(actual) → reload, decide again (the money may be gone now), retry
  5. maybe take a snapshot; reply "ok"
```

**The projection, step by step:**
```text
loop: batch = store.readAll(checkpoint + 1, 50)
      for each event: apply to balances/totals AND set checkpoint = event.position   (one transaction)
      crash anywhere → restart from the saved checkpoint: nothing missed, nothing applied twice
```

---

## 5. APIs

```java
long append(String stream, long expectedVersion, List<NewEvent> events)   // returns the new version; throws Conflict(actual)
List<Event> read(String stream, long fromVersion)                          // upcast to the current schema
List<Event> readAll(long fromPosition, int max)                            // the global log, for projections
boolean contains(long eventId)                                             // the idempotency check
Account load(String id)                                                    // snapshot + tail
String handle(Command c)                                                   // "ok", "ok (duplicate)", "rejected: <reason>", "gave up"
boolean catchUp(EventStore store, Random r, int crashPct)                  // projection; true if it crashed (test hook)
```

**Choices worth saying out loud:**
- `expectedVersion` is the version the caller **read**, not "whatever is there now". Passing the current version (or none) turns off the protection.
- Event ids come from the **command id** (`commandId * 4 + index`), so a resent command produces the same ids and the store recognises it.
- `read` always returns the **current** schema; callers never see schema 1.

---

## 6. The key design decisions

**1. Store events, not the current balance.** The balance is `sum(deposits) − sum(withdrawals)`, and the history is the audit trail. Banking ledgers have worked this way for centuries (you never erase a line; you add a correcting one).

**2. Optimistic concurrency on the stream version.** No locks while a user thinks or a service computes. Two writers both read version 2; the first to append makes it 3; the second's `append(…, 2, …)` fails. The lab's race:
```text
both load: open 100 v2 → both decide "withdraw 80" → first append ok (v3, balance 20)
second append(expected 2) → Conflict(actual 3) → reload: open 20 v3 → decide again → "insufficient funds"
```
Without the check (`NO_VERSION_CHECK`), or with a retry that just bumps the expected version and keeps the old decision (`RETRY_WITHOUT_RELOAD`), the account ends at **−60**.

**3. Idempotency by deterministic event ids.** The handler checks whether the command's first event id is stored; the store also ignores a batch whose ids are all present. If ids were random per attempt (`EVENT_ID_PER_ATTEMPT`), a resent deposit would be applied twice.

**4. Snapshots are a cache, never the truth.** Load = copy of the snapshot + events with version > snapshot version. Off by one (`SNAPSHOT_OFF_BY_ONE`, reading from the snapshot's own version) applies one event twice. The aggregate's version must come from the events (`e.version()`), not from counting what was replayed (`VERSION_COUNTS_TAIL_ONLY`, which made every append after a snapshot conflict and give up).

**5. Upcast on read.** Schema-1 deposits are stored in rupees; the store converts them to paise as it reads. Stored events are never rewritten. Skipping the upcaster (`UPCAST_SKIPPED`) makes imported balances 100× too small.

**6. Projections commit state and checkpoint together.** Checkpoint first (`CHECKPOINT_BEFORE_APPLY`) loses events on a crash; checkpoint once per batch, separately from the state (`PROJECTION_NOT_IDEMPOTENT`), re-applies part of a batch after a crash.

**7. One lock for the whole store, here.** `synchronized` methods make each append atomic. A real store uses a per-stream check inside a database transaction (a unique index on (stream, version) does the job).

---

## 7. The full program

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// An event-sourced bank account: an append-only event store with optimistic concurrency and idempotent appends, aggregates rebuilt
// from events (with snapshots), an upcaster for an old event schema, and a projection fed by a catch-up subscription with checkpoints.
public class EventStoreLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- events ----------
    enum Type { OPENED, DEPOSITED, WITHDRAWN, CLOSED }
    // schema 1 (legacy): DEPOSITED.amount is in rupees; schema 2: every amount is in paise
    record Event(String stream, long version, long position, long eventId, Type type, int schema, long amount) {}
    record NewEvent(long eventId, Type type, long amount) {}
    static final class Conflict extends RuntimeException { final long actual; Conflict(long a) { super(null, null, false, false); actual = a; } }

    // ---------- the event store ----------
    static final class EventStore {
        private final Map<String, List<Event>> streams = new HashMap<>();
        private final List<Event> all = new ArrayList<>();                     // the global log: position = index + 1
        private final Map<Long, Event> byId = new HashMap<>();
        synchronized long version(String s) { List<Event> l = streams.get(s); return l == null ? 0 : l.size(); }
        synchronized boolean contains(long eventId) { return byId.containsKey(eventId); }
        // append atomically if the stream is still at expectedVersion; a batch whose ids are all stored already is a retry and changes nothing
        synchronized long append(String s, long expectedVersion, List<NewEvent> evs) {
            if (!bug("DEDUP_MISSING") && evs.stream().allMatch(e -> byId.containsKey(e.eventId()))) return version(s);
            List<Event> l = streams.computeIfAbsent(s, k -> new ArrayList<>());
            if (!bug("NO_VERSION_CHECK") && l.size() != expectedVersion) throw new Conflict(l.size());
            for (NewEvent e : evs) { Event x = new Event(s, l.size() + 1, all.size() + 1, e.eventId(), e.type(), 2, e.amount()); l.add(x); all.add(x); byId.put(x.eventId(), x); }
            return l.size();
        }
        synchronized void appendLegacy(String s, long eventId, Type t, long amount) {   // imported from the old system, schema 1
            List<Event> l = streams.computeIfAbsent(s, k -> new ArrayList<>());
            Event x = new Event(s, l.size() + 1, all.size() + 1, eventId, t, 1, amount); l.add(x); all.add(x); byId.put(eventId, x);
        }
        synchronized List<Event> read(String s, long fromVersion) {           // events with version >= fromVersion, upcast to schema 2
            List<Event> l = streams.getOrDefault(s, List.of()); List<Event> out = new ArrayList<>();
            for (int i = (int) Math.max(0, fromVersion - 1); i < l.size(); i++) out.add(upcast(l.get(i)));
            return out;
        }
        synchronized List<Event> readAll(long fromPosition, int max) {
            List<Event> out = new ArrayList<>();
            for (int i = (int) Math.max(0, fromPosition - 1); i < all.size() && out.size() < max; i++) out.add(upcast(all.get(i)));
            return out;
        }
        synchronized long head() { return all.size(); }
        synchronized Set<String> streamIds() { return new TreeSet<>(streams.keySet()); }
        static Event upcast(Event e) {
            if (e.schema() == 1 && !bug("UPCAST_SKIPPED")) return new Event(e.stream(), e.version(), e.position(), e.eventId(), e.type(), 2, e.type() == Type.DEPOSITED ? e.amount() * 100 : e.amount());
            return e;
        }
    }

    // ---------- the aggregate ----------
    static final class Account {
        boolean opened, closed; long balance, version;
        Account copy() { Account a = new Account(); a.opened = opened; a.closed = closed; a.balance = balance; a.version = version; return a; }
        void apply(Event e) {
            switch (e.type()) { case OPENED -> opened = true; case DEPOSITED -> balance += e.amount(); case WITHDRAWN -> balance -= e.amount(); case CLOSED -> closed = true; }
            version = bug("VERSION_COUNTS_TAIL_ONLY") ? version + 1 : e.version();
        }
        String state() { return (opened ? closed ? "closed" : "open" : "none") + " " + balance + " v" + version; }
    }
    record Command(long id, String account, Type kind, long amount) {}
    // the business rules: returns the events to append, or throws with a reason
    static final AtomicLong FRESH = new AtomicLong(1L << 40);
    static List<NewEvent> decide(Account a, Command c) {
        long id = bug("EVENT_ID_PER_ATTEMPT") ? FRESH.incrementAndGet() * 4 : c.id() * 4;   // derived from the command id, so a resent command makes the same ids
        switch (c.kind()) {
            case OPENED: if (a.opened) throw new IllegalStateException("already open"); return List.of(new NewEvent(id, Type.OPENED, 0));
            case DEPOSITED: if (!a.opened || a.closed) throw new IllegalStateException("not open"); if (c.amount() <= 0) throw new IllegalStateException("bad amount");
                return List.of(new NewEvent(id, Type.DEPOSITED, c.amount()));
            case WITHDRAWN: if (!a.opened || a.closed) throw new IllegalStateException("not open"); if (c.amount() > a.balance) throw new IllegalStateException("insufficient funds");
                return List.of(new NewEvent(id, Type.WITHDRAWN, c.amount()));
            default: if (!a.opened || a.closed) throw new IllegalStateException("not open"); if (a.balance != 0) throw new IllegalStateException("balance not zero");
                return List.of(new NewEvent(id, Type.CLOSED, 0));
        }
    }

    // ---------- repository with snapshots, and the command handler ----------
    static final class Repo {
        final EventStore store; final int every; final Map<String, Account> snaps = new ConcurrentHashMap<>(); final AtomicLong snapLoads = new AtomicLong(), snapsTaken = new AtomicLong();
        Repo(EventStore s, int every) { store = s; this.every = every; }
        Account load(String id) {
            Account snap = snaps.get(id); Account a = snap == null ? new Account() : snap.copy();
            if (snap != null) snapLoads.incrementAndGet();
            long from = snap == null ? 1 : bug("SNAPSHOT_OFF_BY_ONE") ? snap.version : snap.version + 1;
            if (bug("VERSION_COUNTS_TAIL_ONLY")) a.version = 0;
            for (Event e : store.read(id, from)) a.apply(e);
            return a;
        }
        Account loadFull(String id) { Account a = new Account(); for (Event e : store.read(id, 1)) a.apply(e); return a; }
        void maybeSnapshot(String id, Account a) {
            Account s = snaps.get(id); long since = a.version - (s == null ? 0 : s.version);
            if (since >= every) { snaps.put(id, a.copy()); snapsTaken.incrementAndGet(); }
        }
    }
    static final class Handler {
        final Repo repo; final AtomicLong conflicts = new AtomicLong(), duplicates = new AtomicLong();
        Handler(Repo r) { repo = r; }
        String handle(Command c) {
            if (!bug("DEDUP_MISSING") && repo.store.contains(c.id() * 4)) { duplicates.incrementAndGet(); return "ok (duplicate)"; }
            Account a = repo.load(c.account()); List<NewEvent> evs;
            try { evs = decide(a, c); } catch (IllegalStateException e) { return "rejected: " + e.getMessage(); }
            for (int attempt = 0; attempt < 10; attempt++) {
                try { long v = repo.store.append(c.account(), a.version, evs); a = repo.load(c.account()); repo.maybeSnapshot(c.account(), a); return "ok"; }
                catch (Conflict x) {
                    conflicts.incrementAndGet();
                    if (bug("RETRY_WITHOUT_RELOAD")) { a.version = x.actual; continue; }  // keeps the stale decision
                    a = repo.load(c.account());                                       // reload and decide again on fresh state
                    try { evs = decide(a, c); } catch (IllegalStateException e) { return "rejected: " + e.getMessage(); }
                }
            }
            return "gave up";
        }
    }

    // ---------- a projection fed by a catch-up subscription ----------
    static final class BalanceProjection {
        final TreeMap<String, Long> balance = new TreeMap<>(); long checkpoint = 0, deposits = 0, withdrawals = 0, applied = 0;
        void apply(Event e) {
            applied++;
            switch (e.type()) { case DEPOSITED -> { balance.merge(e.stream(), e.amount(), Long::sum); deposits += e.amount(); } case WITHDRAWN -> { balance.merge(e.stream(), -e.amount(), Long::sum); withdrawals += e.amount(); } case OPENED -> balance.putIfAbsent(e.stream(), 0L); default -> { } }
        }
        // returns true if it crashed partway; the projection's state and checkpoint are what survive a crash
        boolean catchUp(EventStore st, Random r, int crashPct) {
            while (true) {
                List<Event> batch = st.readAll(checkpoint + 1, 50); if (batch.isEmpty()) return false;
                int crashAfter = r.nextInt(100) < crashPct ? r.nextInt(batch.size()) : -1;
                if (bug("CHECKPOINT_BEFORE_APPLY")) checkpoint = batch.get(batch.size() - 1).position();
                for (int i = 0; i < batch.size(); i++) {
                    apply(batch.get(i));
                    if (!bug("CHECKPOINT_BEFORE_APPLY") && !bug("PROJECTION_NOT_IDEMPOTENT")) checkpoint = batch.get(i).position();   // state + checkpoint in one transaction
                    if (i == crashAfter) return true;
                }
                if (bug("PROJECTION_NOT_IDEMPOTENT")) checkpoint = batch.get(batch.size() - 1).position();   // saved once per batch, separately from the state
            }
        }
    }

    // ---------- the truth: the same rules written as a plain state machine ----------
    static final class Truth {
        final Map<String, long[]> acc = new TreeMap<>();                       // {opened, closed, balance}
        final Set<Long> done = new HashSet<>();
        String handle(Command c) {
            if (done.contains(c.id())) return "ok (duplicate)";
            long[] s = acc.computeIfAbsent(c.account(), k -> new long[3]); String r;
            if (c.kind() == Type.OPENED) r = s[0] == 1 ? "rejected: already open" : "ok";
            else if (s[0] == 0 || s[1] == 1) r = "rejected: not open";
            else if (c.kind() == Type.DEPOSITED) r = c.amount() <= 0 ? "rejected: bad amount" : "ok";
            else if (c.kind() == Type.WITHDRAWN) r = c.amount() > s[2] ? "rejected: insufficient funds" : "ok";
            else r = s[2] != 0 ? "rejected: balance not zero" : "ok";
            if (r.equals("ok")) {
                done.add(c.id());
                switch (c.kind()) { case OPENED -> s[0] = 1; case DEPOSITED -> s[2] += c.amount(); case WITHDRAWN -> s[2] -= c.amount(); case CLOSED -> s[1] = 1; }
            }
            return r;
        }
    }

    static final List<String> DUMP = new ArrayList<>(); static boolean dumping = false;
    record World(String text, long failures) {}
    static World world(long seed) {
        Random r = new Random(seed); EventStore st = new EventStore(); Repo repo = new Repo(st, 5); Handler h = new Handler(repo); Truth t = new Truth();
        int nAcc = 30, nCmd = 3000; long legacy = 0;
        for (int i = 0; i < 8; i++) {                                           // accounts imported from the old system, with schema-1 deposits in rupees
            String a = String.format("acct-%02d", i); st.appendLegacy(a, -(i * 100L + 1), Type.OPENED, 0); t.acc.put(a, new long[]{1, 0, 0}); legacy++;
            for (int k = 0; k < 1 + r.nextInt(4); k++) { long rupees = 1 + r.nextInt(500); st.appendLegacy(a, -(i * 100L + 2 + k), Type.DEPOSITED, rupees); t.acc.get(a)[2] += rupees * 100; legacy++;
                if (dumping) DUMP.add("LEGACY " + a + " " + rupees); }
            if (dumping) DUMP.add("LEGACYOPEN " + a);
        }
        Map<String, Integer> results = new TreeMap<>(); long mismatches = 0, resends = 0, projCrashes = 0;
        BalanceProjection proj = new BalanceProjection(); Random pr = new Random(seed + 7);
        for (int i = 1; i <= nCmd; i++) {
            String a = String.format("acct-%02d", r.nextInt(nAcc)); int k = r.nextInt(100);
            Type kind = k < 8 ? Type.OPENED : k < 55 ? Type.DEPOSITED : k < 95 ? Type.WITHDRAWN : Type.CLOSED;
            long amount = kind == Type.DEPOSITED ? (r.nextInt(30) == 0 ? 0 : 1 + r.nextInt(50_000)) : kind == Type.WITHDRAWN ? 1 + r.nextInt(60_000) : 0;
            Command c = new Command(i, a, kind, amount);
            int sends = r.nextInt(100) < 5 ? 2 : 1; resends += sends - 1;           // the reply was lost: the client sends the same command again
            for (int s = 0; s < sends; s++) {
                String got = h.handle(c), want = t.handle(c);
                if (!got.equals(want)) mismatches++;
                results.merge(want, 1, Integer::sum);
                if (dumping) DUMP.add("CMD " + i + " " + a + " " + kind + " " + amount + " " + got);
            }
            if (i % 97 == 0 && proj.catchUp(st, pr, 30)) projCrashes++;
        }
        while (proj.catchUp(st, pr, 30)) projCrashes++;
        // checks
        long stateDiff = 0, snapDiff = 0, projDiff = 0, versionGaps = 0;
        for (var e : t.acc.entrySet()) {
            Account full = repo.loadFull(e.getKey()), viaSnap = repo.load(e.getKey()); long[] s = e.getValue();
            if (full.balance != s[2] || (full.opened ? 1 : 0) != s[0] || (full.closed ? 1 : 0) != s[1]) stateDiff++;
            if (!viaSnap.state().equals(full.state())) snapDiff++;
            if (s[0] == 1 && proj.balance.getOrDefault(e.getKey(), -1L) != s[2]) projDiff++;
            List<Event> l = st.read(e.getKey(), 1); for (int j = 0; j < l.size(); j++) if (l.get(j).version() != j + 1) versionGaps++;
        }
        Set<Long> ids = new HashSet<>(); long dupEvents = 0; for (Event e : st.readAll(1, Integer.MAX_VALUE)) if (!ids.add(e.eventId())) dupEvents++;
        long bal = 0; for (long[] s : t.acc.values()) bal += s[2];
        if (dumping) { DUMP.add("FINAL " + bal); for (var e : t.acc.entrySet()) DUMP.add("ACC " + e.getKey() + " " + repo.loadFull(e.getKey()).state()); DUMP.add("PROJ " + proj.deposits + " " + proj.withdrawals + " " + proj.balance); }
        StringBuilder res = new StringBuilder(); results.forEach((k2, v) -> res.append(k2).append(' ').append(v).append("; "));
        String text = String.format("world %d: %,d commands (%,d resent after a lost reply), %,d events (%d legacy schema-1), %d snapshots taken, %,d loads from a snapshot, %d projection crashes%n  results: %s%n  handler vs plain state machine: %d differences; replay vs truth: %d accounts differ; snapshot+tail vs full replay: %d differ; projection vs truth: %d differ; version gaps %d; duplicate event ids %d; total balance %,d paise",
            seed, nCmd, resends, st.head(), legacy, repo.snapsTaken.get(), repo.snapLoads.get(), projCrashes, res, mismatches, stateDiff, snapDiff, projDiff, versionGaps, dupEvents, bal);
        return new World(text, mismatches + stateDiff + snapDiff + projDiff + versionGaps + dupEvents);
    }

    // two handlers race on one account in a fixed interleaving: both load (balance 100), both decide "withdraw 80", then both append
    static String race() {
        EventStore st = new EventStore(); Repo repo = new Repo(st, 1000); Handler h = new Handler(repo);
        h.handle(new Command(1, "acct-x", Type.OPENED, 0)); h.handle(new Command(2, "acct-x", Type.DEPOSITED, 100));
        Account a1 = repo.load("acct-x"), a2 = repo.load("acct-x");
        List<NewEvent> e1 = decide(a1, new Command(3, "acct-x", Type.WITHDRAWN, 80)), e2 = decide(a2, new Command(4, "acct-x", Type.WITHDRAWN, 80));
        st.append("acct-x", a1.version, e1); String second;
        try { st.append("acct-x", a2.version, e2); second = "accepted"; }
        catch (Conflict c) {                                                    // what the handler does next: retry through handle()
            second = "conflict at version " + a2.version + " (stream is at " + c.actual + "), retried: ";
            if (bug("RETRY_WITHOUT_RELOAD")) { st.append("acct-x", c.actual, e2); second += "ok"; }
            else second += h.handle(new Command(4, "acct-x", Type.WITHDRAWN, 80));
        }
        return "first append accepted; second: " + second + "; final " + repo.loadFull("acct-x").state();
    }

    // 8 threads, 16 accounts with 1,000 each: withdrawals compete for the same money; checks only invariants (counts vary run to run)
    static String stress() throws Exception {
        EventStore st = new EventStore(); Repo repo = new Repo(st, 20); Handler h = new Handler(repo); AtomicLong ids = new AtomicLong(1000);
        for (int i = 0; i < 16; i++) { String a = "s" + i; h.handle(new Command(ids.incrementAndGet(), a, Type.OPENED, 0)); h.handle(new Command(ids.incrementAndGet(), a, Type.DEPOSITED, 1000)); }
        ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<long[]>> fs = new ArrayList<>();
        for (int th = 0; th < 8; th++) { int seed = th; fs.add(ex.submit(() -> {
            Random r = new Random(seed); long dep = 0, wd = 0;
            for (int i = 0; i < 3000; i++) {
                String a = "s" + r.nextInt(16); boolean d = r.nextInt(3) == 0; long amt = 1 + r.nextInt(d ? 50 : 120);
                String res = h.handle(new Command(ids.incrementAndGet(), a, d ? Type.DEPOSITED : Type.WITHDRAWN, amt));
                if (res.equals("ok")) { if (d) dep += amt; else wd += amt; } else if (!res.startsWith("rejected")) throw new IllegalStateException(res);
            }
            return new long[]{dep, wd}; })); }
        long dep = 16_000, wd = 0; for (Future<long[]> f : fs) { long[] x = f.get(); dep += x[0]; wd += x[1]; } ex.shutdown();
        long sum = 0, negative = 0, gaps = 0, snapDiff = 0;
        for (int i = 0; i < 16; i++) {
            Account a = repo.loadFull("s" + i); sum += a.balance;
            long run = 0; List<Event> l = st.read("s" + i, 1);
            for (int j = 0; j < l.size(); j++) { Event e = l.get(j); if (e.version() != j + 1) gaps++; run += e.type() == Type.DEPOSITED ? e.amount() : e.type() == Type.WITHDRAWN ? -e.amount() : 0; if (run < 0) negative++; }
            if (!repo.load("s" + i).state().equals(a.state())) snapDiff++;
        }
        return String.format("24,000 commands from 8 threads on 16 accounts: balances equal deposits - accepted withdrawals: %b; a balance ever below zero: %d times; version gaps: %d; snapshot+tail vs full replay: %d differ",
            sum == dep - wd, negative, gaps, snapDiff);
    }

    static void demo() {
        EventStore st = new EventStore(); Repo repo = new Repo(st, 3); Handler h = new Handler(repo);
        st.appendLegacy("acct-a", -1, Type.OPENED, 0); st.appendLegacy("acct-a", -2, Type.DEPOSITED, 250);   // imported: 250 rupees, schema 1
        Command[] cs = {new Command(1, "acct-a", Type.DEPOSITED, 10_000), new Command(2, "acct-a", Type.WITHDRAWN, 30_000), new Command(2, "acct-a", Type.WITHDRAWN, 30_000),
            new Command(3, "acct-a", Type.WITHDRAWN, 10_000), new Command(4, "acct-a", Type.CLOSED, 0), new Command(5, "acct-b", Type.DEPOSITED, 100)};
        for (Command c : cs) System.out.printf("  command %d %-9s %-7s %6d -> %s%n", c.id(), c.kind(), c.account(), c.amount(), h.handle(c));
        System.out.println("  stream acct-a as stored (version, global position, event id, type, schema, amount):");
        for (Event e : st.readAll(1, 100)) if (e.stream().equals("acct-a")) { Event raw = st.all.get((int) e.position() - 1);
            System.out.printf("    v%d pos %d id %d %s schema %d amount %d%s%n", raw.version(), raw.position(), raw.eventId(), raw.type(), raw.schema(), raw.amount(), raw.schema() == 1 && raw.type() == Type.DEPOSITED ? "  (read as schema 2: " + e.amount() + " paise)" : ""); }
        System.out.println("  snapshot of acct-a: " + repo.snaps.get("acct-a").state() + "; load = snapshot + events after it: " + repo.load("acct-a").state() + "; full replay: " + repo.loadFull("acct-a").state());
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("dump")) { dumping = true; if (args.length > 1) BUGS.add(args[1]); for (long s : new long[]{1031, 1032}) { world(s); DUMP.add("END"); } DUMP.forEach(System.out::println); return; }
        System.out.println("== demo ==");
        demo();
        System.out.println("== correct version ==");
        long[] seeds = {1031, 1032, 1033, 1034}; long fail = 0;
        for (long s : seeds) { World w = world(s); System.out.println(w.text()); fail += w.failures(); }
        System.out.println("all worlds: failures " + fail);
        System.out.println("race: " + race());
        System.out.println("stress: " + stress());
        System.out.println("== planted bugs ==");
        String[] bugs = {"NO_VERSION_CHECK", "RETRY_WITHOUT_RELOAD", "DEDUP_MISSING", "SNAPSHOT_OFF_BY_ONE", "EVENT_ID_PER_ATTEMPT", "VERSION_COUNTS_TAIL_ONLY", "UPCAST_SKIPPED", "CHECKPOINT_BEFORE_APPLY", "PROJECTION_NOT_IDEMPOTENT"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b); long f = 0;
            for (long s : seeds) f += world(s).failures();
            String rc = race(); boolean raceBad = rc.contains(" -");
            BUGS.clear(); if (f > 0 || raceBad) caught++;
            System.out.printf("%-26s world failures %,6d; race final %s%n", b, f, rc.substring(rc.indexOf("final ") + 6));
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== demo ==
  command 1 DEPOSITED acct-a   10000 -> ok
  command 2 WITHDRAWN acct-a   30000 -> ok
  command 2 WITHDRAWN acct-a   30000 -> ok (duplicate)
  command 3 WITHDRAWN acct-a   10000 -> rejected: insufficient funds
  command 4 CLOSED    acct-a       0 -> rejected: balance not zero
  command 5 DEPOSITED acct-b     100 -> rejected: not open
  stream acct-a as stored (version, global position, event id, type, schema, amount):
    v1 pos 1 id -1 OPENED schema 1 amount 0
    v2 pos 2 id -2 DEPOSITED schema 1 amount 250  (read as schema 2: 25000 paise)
    v3 pos 3 id 4 DEPOSITED schema 2 amount 10000
    v4 pos 4 id 8 WITHDRAWN schema 2 amount 30000
  snapshot of acct-a: open 35000 v3; load = snapshot + events after it: open 5000 v4; full replay: open 5000 v4
== correct version ==
world 1031: 3,000 commands (140 resent after a lost reply), 2,067 events (28 legacy schema-1), 399 snapshots taken, 4,435 loads from a snapshot, 23 projection crashes
  results: ok 2039; ok (duplicate) 91; rejected: already open 256; rejected: bad amount 37; rejected: balance not zero 150; rejected: insufficient funds 196; rejected: not open 371; 
  handler vs plain state machine: 0 differences; replay vs truth: 0 accounts differ; snapshot+tail vs full replay: 0 differ; projection vs truth: 0 differ; version gaps 0; duplicate event ids 0; total balance 6,019,424 paise
world 1032: 3,000 commands (138 resent after a lost reply), 2,083 events (24 legacy schema-1), 404 snapshots taken, 4,400 loads from a snapshot, 19 projection crashes
  results: ok 2059; ok (duplicate) 95; rejected: already open 214; rejected: bad amount 36; rejected: balance not zero 130; rejected: insufficient funds 179; rejected: not open 425; 
  handler vs plain state machine: 0 differences; replay vs truth: 0 accounts differ; snapshot+tail vs full replay: 0 differ; projection vs truth: 0 differ; version gaps 0; duplicate event ids 0; total balance 4,063,914 paise
world 1033: 3,000 commands (147 resent after a lost reply), 2,024 events (27 legacy schema-1), 391 snapshots taken, 4,271 loads from a snapshot, 20 projection crashes
  results: ok 1997; ok (duplicate) 97; rejected: already open 230; rejected: bad amount 39; rejected: balance not zero 145; rejected: insufficient funds 139; rejected: not open 500; 
  handler vs plain state machine: 0 differences; replay vs truth: 0 accounts differ; snapshot+tail vs full replay: 0 differ; projection vs truth: 0 differ; version gaps 0; duplicate event ids 0; total balance 6,512,756 paise
world 1034: 3,000 commands (142 resent after a lost reply), 2,224 events (25 legacy schema-1), 432 snapshots taken, 4,657 loads from a snapshot, 20 projection crashes
  results: ok 2199; ok (duplicate) 104; rejected: already open 237; rejected: bad amount 44; rejected: balance not zero 138; rejected: insufficient funds 153; rejected: not open 267; 
  handler vs plain state machine: 0 differences; replay vs truth: 0 accounts differ; snapshot+tail vs full replay: 0 differ; projection vs truth: 0 differ; version gaps 0; duplicate event ids 0; total balance 5,429,084 paise
all worlds: failures 0
race: first append accepted; second: conflict at version 2 (stream is at 3), retried: rejected: insufficient funds; final open 20 v3
stress: 24,000 commands from 8 threads on 16 accounts: balances equal deposits - accepted withdrawals: true; a balance ever below zero: 0 times; version gaps: 0; snapshot+tail vs full replay: 0 differ
== planted bugs ==
NO_VERSION_CHECK           world failures      0; race final open -60 v4
RETRY_WITHOUT_RELOAD       world failures      0; race final open -60 v4
DEDUP_MISSING              world failures  1,120; race final open 20 v3
SNAPSHOT_OFF_BY_ONE        world failures    650; race final open 20 v3
EVENT_ID_PER_ATTEMPT       world failures    760; race final open 20 v3
VERSION_COUNTS_TAIL_ONLY   world failures  8,794; race final open 20 v3
UPCAST_SKIPPED             world failures    144; race final open 20 v3
CHECKPOINT_BEFORE_APPLY    world failures    113; race final open 20 v3
PROJECTION_NOT_IDEMPOTENT  world failures    112; race final open 20 v3
9/9 planted bugs caught
```

**Reading the output:**
- **Demo:** the legacy deposit of 250 rupees is read as 25,000 paise; the resent command 2 is absorbed; the snapshot is at v3 and the load (snapshot + v4) equals the full replay.
- **Worlds:** 0 differences everywhere, through about 140 resent commands, about 400 snapshots and about 20 projection crashes per world.
- **Race and stress:** the race ends at 20 (correct); 8 threads never drove a balance below zero and never left a version gap.
- **Bugs:** all 9 caught. The two concurrency bugs pass every sequential world (0 failures) and are caught only by the race: sequential tests can't find lost updates. `DEDUP_MISSING` (1,120) and `EVENT_ID_PER_ATTEMPT` (760) both double resent commands; the first also stores the same event id twice, which the duplicate-id check counts as well.

**The independent check:** `xcheck.py` replays the dumped commands with the rules written again in Python:

```python
# Independent check of EventStoreLab: replay the dumped commands with the bank rules written again in Python,
# and compare every command's result, every account's final state (status, balance, number of events) and the projection's totals.
# Then the same for the planted bugs that show up in the random worlds (the two concurrency bugs only show in the race).
import subprocess, sys
def check(bug=None):
    out = subprocess.run(["java", "-cp", sys.argv[1], "EventStoreLab", "dump"] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout.splitlines()
    worlds, cur = [], []
    for l in out:
        if l == "END": worlds.append(cur); cur = []
        else: cur.append(l)
    cmds = res_diff = acc_diff = proj_diff = 0
    for w in worlds:
        acc, done, dep, wd = {}, set(), 0, 0   # acc: name -> [opened, closed, balance_paise, events]
        for l in w:
            t = l.split(" ", 5)
            if t[0] == "LEGACY":
                a = acc.setdefault(t[1], [True, False, 0, 1]); a[2] += int(t[2]) * 100; a[3] += 1; dep += int(t[2]) * 100
            elif t[0] == "LEGACYOPEN": acc.setdefault(t[1], [True, False, 0, 1])
            elif t[0] == "CMD":
                cmds += 1; i, name, kind, amt, got = int(t[1]), t[2], t[3], int(t[4]), t[5]
                a = acc.setdefault(name, [False, False, 0, 0])
                if i in done: want = "ok (duplicate)"
                elif kind == "OPENED": want = "rejected: already open" if a[0] else "ok"
                elif not a[0] or a[1]: want = "rejected: not open"
                elif kind == "DEPOSITED": want = "rejected: bad amount" if amt <= 0 else "ok"
                elif kind == "WITHDRAWN": want = "rejected: insufficient funds" if amt > a[2] else "ok"
                else: want = "rejected: balance not zero" if a[2] else "ok"
                if want == "ok":
                    done.add(i); a[3] += 1
                    if kind == "OPENED": a[0] = True
                    elif kind == "DEPOSITED": a[2] += amt; dep += amt
                    elif kind == "WITHDRAWN": a[2] -= amt; wd += amt
                    else: a[1] = True
                res_diff += want != got
            elif t[0] == "ACC":
                a = acc.get(t[1], [False, False, 0, 0]); st = ("closed" if a[1] else "open") if a[0] else "none"
                acc_diff += f"{st} {a[2]} v{a[3]}" != l.split(" ", 2)[2]
            elif t[0] == "PROJ":
                proj_diff += (int(t[1]), int(t[2])) != (dep, wd)
    return f"worlds {len(worlds)}, commands {cmds}: results differing from Python {res_diff}; account states differing {acc_diff}; projection totals differing {proj_diff}"
print("correct:", check())
for b in ["DEDUP_MISSING", "EVENT_ID_PER_ATTEMPT", "SNAPSHOT_OFF_BY_ONE", "VERSION_COUNTS_TAIL_ONLY", "UPCAST_SKIPPED", "CHECKPOINT_BEFORE_APPLY", "PROJECTION_NOT_IDEMPOTENT"]:
    print(f"{b}:", check(b).split(": ", 1)[1])
```

```text
correct: worlds 2, commands 6278: results differing from Python 0; account states differing 0; projection totals differing 0
DEDUP_MISSING: results differing from Python 275; account states differing 55; projection totals differing 2
EVENT_ID_PER_ATTEMPT: results differing from Python 275; account states differing 55; projection totals differing 2
SNAPSHOT_OFF_BY_ONE: results differing from Python 210; account states differing 47; projection totals differing 2
VERSION_COUNTS_TAIL_ONLY: results differing from Python 4191; account states differing 56; projection totals differing 2
UPCAST_SKIPPED: results differing from Python 37; account states differing 16; projection totals differing 2
CHECKPOINT_BEFORE_APPLY: results differing from Python 0; account states differing 0; projection totals differing 2
PROJECTION_NOT_IDEMPOTENT: results differing from Python 0; account states differing 0; projection totals differing 2
```

The two projection bugs change only the projection's totals (the accounts are right): a read model can be wrong while the source of truth is fine, which is why it must be rebuildable.

---

## 8. How the built-in pieces work inside

| Built-in | What it does here | Cost and inside |
|---|---|---|
| `record Event(...)` | immutable event | final fields; `equals`/`hashCode` generated |
| `synchronized` methods | one append at a time | a monitor per store; uncontended locking is cheap, contended threads park (section 10) |
| `HashMap<Long, Event> byId` | idempotency index | O(1) average; boxes the `long` key |
| `ArrayList<Event>` per stream | version = index + 1 | O(1) amortised append; O(1) read by version |
| `ConcurrentHashMap` (snapshots) | snapshots shared by threads | lock-free reads, per-bin locking on writes |
| `AtomicLong` | command ids, counters | a CAS loop (`lock xadd` on x86) |
| `ExecutorService` + `Future.get()` | the stress test | `get()` rethrows a worker's exception, so a failure can't be silent |
| `RuntimeException(msg, cause, false, false)` | `Conflict` without a stack trace | conflicts are normal control flow; skipping `fillInStackTrace` makes them cheap |
| `TreeMap` | sorted output for a stable md5 | O(log n) |

---

## 9. Dry run: the demo

| Step | Command | Load (snapshot + tail) | Decide | Append | Stream after |
|---|---|---|---|---|---|
| 0 | import | | | legacy v1 OPENED, v2 DEPOSITED 250 (schema 1) | v2 |
| 1 | deposit 10,000 (id 1) | no snapshot: replay v1, v2 → open 25,000 v2 (250 rupees upcast) | ok → [DEPOSITED 10,000, id 4] | expected 2 = actual 2 → v3 | v3; 3 events since 0 ≥ 3 → **snapshot open 35,000 v3** |
| 2 | withdraw 30,000 (id 2) | snapshot v3, tail none → open 35,000 v3 | 30,000 ≤ 35,000 → [WITHDRAWN, id 8] | expected 3 → v4 | v4, balance 5,000 |
| 3 | withdraw 30,000 (id 2 again) | — | — | id 8 already stored → **ok (duplicate)** | unchanged |
| 4 | withdraw 10,000 (id 3) | snapshot v3 + v4 → open 5,000 v4 | 10,000 > 5,000 → **rejected: insufficient funds** | none | unchanged |
| 5 | close (id 4) | open 5,000 v4 | balance ≠ 0 → **rejected: balance not zero** | none | unchanged |
| 6 | deposit 100 to acct-b (id 5) | empty stream → none 0 v0 | not open → **rejected: not open** | none | no stream created |

The final line of the demo checks the result: snapshot `open 35000 v3`, load `open 5000 v4`, full replay `open 5000 v4`.

---

## 10. Sizes and speed, measured

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// Timings for the event store (uses EventStoreLab's classes): appends, loading with and without snapshots, contention, and a projection rebuild.
public class EventStoreTimed {
    static volatile long sink;
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static String contended(int threads, int accounts, int perThread, boolean noCheck) throws Exception {
        EventStoreLab.BUGS.clear(); if (noCheck) EventStoreLab.BUGS.add("NO_VERSION_CHECK");
        var st = new EventStoreLab.EventStore(); var repo = new EventStoreLab.Repo(st, 50); var h = new EventStoreLab.Handler(repo); AtomicLong ids = new AtomicLong();
        for (int i = 0; i < accounts; i++) { h.handle(new EventStoreLab.Command(ids.incrementAndGet(), "a" + i, EventStoreLab.Type.OPENED, 0)); h.handle(new EventStoreLab.Command(ids.incrementAndGet(), "a" + i, EventStoreLab.Type.DEPOSITED, 5_000)); }
        ExecutorService ex = Executors.newFixedThreadPool(threads); List<Future<?>> fs = new ArrayList<>(); long t0 = System.nanoTime();
        for (int th = 0; th < threads; th++) { int seed = th; fs.add(ex.submit(() -> { Random r = new Random(seed);
            for (int i = 0; i < perThread; i++) { boolean d = r.nextInt(2) == 0;
                h.handle(new EventStoreLab.Command(ids.incrementAndGet(), "a" + r.nextInt(accounts), d ? EventStoreLab.Type.DEPOSITED : EventStoreLab.Type.WITHDRAWN, 1 + r.nextInt(100))); } })); }
        for (Future<?> f : fs) f.get(); double ms = (System.nanoTime() - t0) / 1e6; ex.shutdown();
        long negative = 0;
        for (int i = 0; i < accounts; i++) { long run = 0; for (var e : st.read("a" + i, 1)) { run += e.type() == EventStoreLab.Type.DEPOSITED ? e.amount() : e.type() == EventStoreLab.Type.WITHDRAWN ? -e.amount() : 0; if (run < 0) negative++; } }
        EventStoreLab.BUGS.clear();
        return String.format("%.0f ms, %,d commands/s, conflicts retried %,d, a balance below zero %,d times", ms, (long) (threads * perThread / ms * 1000), h.conflicts.get(), negative);
    }
    public static void main(String[] a) throws Exception {
        System.out.println("== 1. appending 1,000,000 events to 10,000 streams, one thread (best of 3) ==");
        double ta = best(3, () -> { var st = new EventStoreLab.EventStore();
            for (int i = 0; i < 1_000_000; i++) { String s = "s" + (i % 10_000); st.append(s, i / 10_000, List.of(new EventStoreLab.NewEvent(i, EventStoreLab.Type.DEPOSITED, 1))); } sink = st.head(); });
        System.out.printf("  %.0f ms = %,d appends/s (version check, id index, global log); head %,d%n", ta, (long) (1e9 / ta), sink);
        System.out.println("== 2. loading one account with 10,000 events ==");
        var st = new EventStoreLab.EventStore(); st.append("big", 0, List.of(new EventStoreLab.NewEvent(-1, EventStoreLab.Type.OPENED, 0)));
        for (int i = 1; i < 10_000; i++) st.append("big", i, List.of(new EventStoreLab.NewEvent(i, i % 3 == 0 ? EventStoreLab.Type.WITHDRAWN : EventStoreLab.Type.DEPOSITED, 7)));
        var full = new EventStoreLab.Repo(st, Integer.MAX_VALUE); var snap = new EventStoreLab.Repo(st, 100);
        var part = new EventStoreLab.Account(); for (var e : st.read("big", 1)) if (e.version() <= 9_950) part.apply(e); snap.snaps.put("big", part);   // a snapshot 50 events behind the head
        for (int w = 0; w < 200; w++) { full.load("big"); snap.load("big"); }
        double tf = best(5, () -> { long x = 0; for (int i = 0; i < 100; i++) x += full.load("big").balance; sink = x; }) / 100;
        double ts = best(5, () -> { long x = 0; for (int i = 0; i < 100; i++) x += snap.load("big").balance; sink = x; }) / 100;
        System.out.printf("  full replay %.3f ms per load; snapshot at v9,950 + 50 events %.4f ms per load; same state: %b%n", tf, ts, full.load("big").state().equals(snap.load("big").state()));
        System.out.println("== 3. contention: 8 threads x 20,000 commands (half withdrawals, amounts 1-100) ==");
        for (int accts : new int[]{1, 8, 1024}) System.out.printf("  %,5d account(s): %s%n", accts, contended(8, accts, 20_000, false));
        System.out.printf("  1 thread, 1 account:  %s%n", contended(1, 1, 160_000, false));
        System.out.printf("  the same 8 threads on 8 accounts with NO_VERSION_CHECK: %s%n", contended(8, 8, 20_000, true));
        System.out.println("== 4. rebuilding the projection from the global log ==");
        var big = new EventStoreLab.EventStore(); for (int i = 0; i < 1_000_000; i++) big.append("p" + (i % 5_000), i / 5_000, List.of(new EventStoreLab.NewEvent(i, i % 4 == 0 ? EventStoreLab.Type.WITHDRAWN : EventStoreLab.Type.DEPOSITED, 3)));
        Random never = new Random(1);
        double tp = best(3, () -> { var p = new EventStoreLab.BalanceProjection(); p.catchUp(big, never, 0); sink = p.applied; });
        System.out.printf("  %,d events in batches of 50: %.0f ms = %,d events/s%n", sink, tp, (long) (sink / tp * 1000));
    }
}
```

Real output (JDK 21):

```text
== 1. appending 1,000,000 events to 10,000 streams, one thread (best of 3) ==
  212 ms = 4,728,088 appends/s (version check, id index, global log); head 1,000,000
== 2. loading one account with 10,000 events ==
  full replay 0.136 ms per load; snapshot at v9,950 + 50 events 0.0008 ms per load; same state: true
== 3. contention: 8 threads x 20,000 commands (half withdrawals, amounts 1-100) ==
      1 account(s): 528 ms, 302,870 commands/s, conflicts retried 71,966, a balance below zero 0 times
      8 account(s): 429 ms, 372,800 commands/s, conflicts retried 15,857, a balance below zero 0 times
  1,024 account(s): 518 ms, 308,620 commands/s, conflicts retried 279, a balance below zero 0 times
  1 thread, 1 account:  151 ms, 1,056,552 commands/s, conflicts retried 0, a balance below zero 0 times
  the same 8 threads on 8 accounts with NO_VERSION_CHECK: 399 ms, 401,414 commands/s, conflicts retried 0, a balance below zero 11 times
== 4. rebuilding the projection from the global log ==
  1,000,000 events in batches of 50: 198 ms = 5,062,680 events/s
```

- **Appends:** one thread appended 1,000,000 events at 3.1–5.3 million appends a second (an `ArrayList` add, a `HashMap` put for the id, a version check and a global-log add under one lock). A durable store does far fewer per stream, because each append waits for a write to disk (and often to replicas); batching several events into one transaction is what makes it fast.
- **Loading:** a full replay of 10,000 events took 0.128–0.198 ms; a snapshot 50 events behind the head took 0.0007–0.0011 ms, the same state. Replaying is fast in memory; the real cost is reading 10,000 rows from disk or network, which is what snapshots save. A rule of thumb: snapshot when streams get past a few hundred events, not before.
- **Contention:** 8 threads on **1 account** retried 47,572–86,760 conflicts; on 8 accounts 11,007–15,857; on 1,024 accounts 197–305. Conflicts grow with the number of writers per stream, not with total load. On a hot stream they become most of the work; the fix is a different design (split the stream, or queue commands per aggregate), not more retries.
- **The bug, timed:** the same workload with `NO_VERSION_CHECK` drove balances below zero 4–14 times in 160,000 commands. The correct version: 0, in every run.
- **Projection rebuild:** 4.5–6.7 million events a second from the in-memory log. Rebuilding a read model from millions of events takes seconds to minutes, which is why "drop it and replay" is a normal operation.

---

## 11. Extensibility: likely follow-ups

1. **Transfers between accounts:** two streams can't be appended atomically in most stores. Use a saga: `TRANSFER_REQUESTED` on A (money reserved), `DEPOSITED` on B, `TRANSFER_COMPLETED` on A, with a compensating event if B fails (Day 74).
2. **Durable store:** a table `events(stream, version, position, id, type, schema, payload)` with a unique key on (stream, version) and on id; the unique key violation is the conflict. Postgres, or a purpose-built store (EventStoreDB, as I know it), or Kafka with care (Kafka has no per-key expected-version check by itself).
3. **Publishing events to other services:** write events and an outbox in one transaction, then relay; never "save, then publish" in two steps.
4. **Schema evolution:** add fields with defaults; for meaning changes, a new event type or an upcaster chain (v1 → v2 → v3). Never edit stored events.
5. **GDPR erasure:** events are immutable, so store personal data encrypted with a per-person key and delete the key ("crypto-shredding").
6. **Snapshot versioning:** a snapshot depends on the aggregate's code; store a snapshot schema version and drop old snapshots on change (they are only a cache).
7. **Read-your-writes:** a projection lags; return the new version from the command and let the query wait until the projection's checkpoint passes it, or read the aggregate directly.

---

## 12. Common mistakes

1. **Appending without an expected version**, or with the version re-read right before appending: lost updates.
2. **Retrying a conflict without re-running the rules:** the stale decision overdraws.
3. **Random event ids per attempt:** retries duplicate money.
4. **Snapshot off by one**, or a snapshot shared with live state.
5. **Counting the aggregate's version** instead of taking it from the events.
6. **Rewriting old events** to a new schema instead of upcasting.
7. **Projection checkpoint saved apart from its state.**
8. **Putting business rules in projections**: rules belong in `decide`; projections only summarise.
9. **Events named as commands** (`WithdrawMoney`): an event is a fact (`MoneyWithdrawn`) and can't be rejected.
10. **One giant stream** (all accounts in one stream): every write conflicts with every other.

---

## 13. Every-corner checklist

- [ ] Versions start at 1 and have no gaps; the append checks expected = actual atomically.
- [ ] On conflict: reload, decide again, retry a bounded number of times, then give up visibly.
- [ ] Event ids derived from the command id; the store ignores an already-stored batch.
- [ ] `decide` is pure; `apply` never throws (events are facts).
- [ ] Snapshot = a copy, with its version; load reads versions > snapshot version.
- [ ] The aggregate's version is set from the last event's version.
- [ ] Old schemas are upcast on read; stored events never change.
- [ ] Projections: state + checkpoint in one transaction; resume from checkpoint + 1; rebuildable from position 1.
- [ ] Amounts in the smallest unit (paise) as `long`; no `double`.
- [ ] Tests: random worlds vs an independent state machine, a fixed race, a multithreaded stress test with invariants, and planted bugs.

---

## 14. Interview questions with answers

1. **Why event sourcing for a bank account?** The history is the requirement (audit, disputes, statements); the balance is derived. It also gives temporal queries ("balance on 1 March") and rebuildable read models.
2. **How do you prevent two withdrawals from spending the same money?** Optimistic concurrency: append with the version you read; the store rejects it if another append happened; reload, re-check, retry.
3. **Why not a lock?** It would be held across network calls and user think time; optimistic concurrency costs nothing when there is no conflict, which is the usual case for one account.
4. **How do you make commands idempotent?** Deterministic event ids from the client's command id, and a unique index on event id; a resend becomes a no-op that returns success.
5. **When do you need snapshots?** When streams are long enough that reading them dominates load time (hundreds to thousands of events). They are a cache: delete them and nothing is lost.
6. **How do you change an event's format?** Add an upcaster that converts old events when read; for new meaning, add a new event type. Never rewrite history.
7. **What is CQRS and why does it pair with event sourcing?** Writes go through aggregates; reads come from projections designed for each query. Event sourcing provides the stream that feeds projections.
8. **How does a projection avoid missing or double-counting events?** It stores its checkpoint in the same transaction as its state and resumes from checkpoint + 1.
9. **What if a projection's logic was wrong for a month?** Fix it, reset the checkpoint to 0 (or into a new table), replay, and switch reads when it has caught up.
10. **What are the downsides?** More moving parts, eventual consistency of reads, schema evolution work, and hot streams that conflict.

---

## 15. Scenario-based questions

1. **"A customer was charged twice for one payment after a network timeout."** The retry produced new event ids (`EVENT_ID_PER_ATTEMPT`) or the store doesn't de-duplicate (`DEDUP_MISSING`). Derive ids from the client's request id; add a unique index on event id.
2. **"An account went to −60 during a load test, never in unit tests."** Lost update: the append doesn't check the version, or the retry keeps the stale decision. Sequential tests can't catch it; add a fixed-interleaving race test like the lab's.
3. **"After we added snapshots, some balances are off by exactly one transaction."** The load re-applies the snapshot's last event: read versions > snapshot version.
4. **"Imported accounts show balances 100 times too small."** The upcaster for the legacy schema isn't applied on some read path (the projection's, perhaps).
5. **"The daily totals report double-counts after every deploy."** The projection saves its checkpoint once per batch, apart from its state, so a restart re-applies part of a batch. Commit them together.
6. **"One corporate account with 200 payments a second gets constant conflicts."** A hot stream: queue its commands through a single writer, or split it (sub-accounts), instead of retrying harder.

---

## 16. Quick revision

- Events are facts with versions; the balance is a fold over them.
- `append(stream, expectedVersion, events)`: conflict → reload → decide again.
- Event ids from command ids → idempotent retries.
- Snapshot = copy + version; load versions > it; version from events.
- Upcast old schemas on read; never rewrite.
- Projection: state + checkpoint together; rebuild by replay.
- Measured: 3.1–5.3 million appends/s in memory, full replay of 10,000 events 0.128–0.198 ms vs 0.0007–0.0011 ms from a snapshot, conflicts grow with writers per stream.

**Practice:** [day-103-practice-problems.md](day-103-practice-problems.md).
