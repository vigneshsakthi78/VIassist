# Day 62: Design a Two-Phase Commit Coordinator (presumed abort: PREPARE and votes, a forced COMMIT record as the one decision point, participants that wait and ask when in doubt, recovery from both sides' logs, 12 tests, 8 planted bugs, a chaos model of 2,000 random runs with 43,853 transactions, 7,261 coordinator crashes plus 875 at the commit decision and 22,159 participant crashes, checking atomicity throughout; and real fsyncs, timed)

**Goal:**
- Design two-phase commit (2PC) as in an LLD round: the coordinator and participant state machines, what each writes to its log and when, the messages, the timeouts, and recovery after a crash on either side.
- Know what interviewers probe: why a participant must **force PREPARED before voting yes**, why the coordinator's **forced COMMIT record is the commit point**, why a prepared participant **may not decide alone** (2PC blocks), what **presumed abort** saves and why it makes "unknown" mean abort, why the coordinator **keeps a COMMIT record until every ACK**, why COMMIT must be **idempotent**, and what all this costs in fsyncs.
- Ready for: "Implement a 2PC coordinator", "What happens if the coordinator crashes after sending some COMMITs?", "Why is 2PC called blocking?", "What's presumed abort?", "How many fsyncs does a distributed commit take?", "2PC or sagas?".

**Run:** `java TwoPC.java` on JDK 21 (a few seconds; most of it is the 18,000 random runs). The timed part: `java TwoPCTimed.java` (about 10 s; its numbers change every run, and it writes and deletes small files in the temp directory).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. `TwoPC`'s network is a list of messages in memory, delivered after a seeded random delay, in random order, sometimes dropped or duplicated; a crash is a method call that keeps the "disk" fields and clears the rest. What I say about XA, PostgreSQL, Spanner, Kafka and the presumed-abort paper is as I know them; none of them was run today.
- `TwoPC` printed the same output on 6 runs (md5 `30575f74`), and the pasted output is a 7th. Its 12 tests passed, all 8 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs. Each run has a coordinator and 3 participants and 400 steps of chaos (10% of messages dropped, 5% duplicated, 10% delayed up to 15 more steps, 1% crash chance per node per step with restarts, a 5% chance of a coordinator crash exactly at each commit decision, and new transactions on 1–3 participants touching keys `a`–`c`), then 400 calm steps with everyone up and no loss.
- Throughout every run the model checks: a transaction is never committed at one participant and aborted at another (**atomicity**); the coordinator never decides both ways; it commits only when every participant holds a PREPARED record; no participant applies a transaction twice; and no two prepared transactions hold the same key at one participant. At the end nothing may be in doubt, no lock held, no COMMIT record left, and each participant's data must equal the sum of the committed transactions' writes.
- `TwoPCTimed` uses real threads, real files and real `force`; its ranges come from 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** one coordinator (not replicated); writes are "add v to key", so the expected data is a sum; locks are exclusive and never wait (a conflict votes NO); "disk" is the fields that survive `crash()`: the coordinator's COMMIT records, and each participant's PREPARED records, outcome sets and data. Aborts are not logged by the coordinator (that is presumed abort).
- **Things I changed after a run:**
  - Tests 2 and 12 first failed on the real design: they stepped a fixed number of times and assumed a message had arrived by then. They (and test 11) now step until the state they need is reached.
  - Test 5 first didn't kill "send before logging": its first `quiet()` delivered the COMMIT messages before the test could drop the one to participant 2. It now stops as soon as the coordinator crashes.
  - Under the "missing vote = yes" mutant, the coordinator's `tick` threw a `NullPointerException`: a commit inside its timeout loop can hit the crash point, which clears the map being looped over. The loop now skips entries that are gone.
  - Mutant coordinators were first swapped in by reflection on a final field; the cluster now takes a coordinator factory (the output's md5 didn't change).
  - To name which tests kill each mutant (section 6), I ran a throwaway copy once with every failing test printed; that copy was deleted.
- **What the runs showed:**
  - **The runs exercised the hard cases:** 43,853 transactions begun: 16,903 committed, 24,135 aborted, and 2,815 never decided because the coordinator crashed while collecting votes (presumed aborted). There were 4,804 NO votes on lock conflicts, 20,703 vote timeouts, 72,644 QUERYs from participants in doubt and 31,023 answers by presumed abort.
  - **Chaos finds most bugs, not all quickly:** "commit applied twice" and "unknown = commit" failed all 2,000 runs, "missing vote = yes" 1,998, "no locks at prepare" 1,702, "end before acks" 1,384, "PREPARED not logged" 1,017, "in-doubt gives up" 592, but "send before logging" only 188, because it needs a crash in the instant between sending and logging.
  - **2PC costs a round of fsyncs:** one forced record per commit gave 9,554–12,063 commits a second on this box; 2PC over 3 participants 4,511–5,252 (39%–51% of it), with a median latency of 5.90–6.92 ms against 2.55–3.18 ms. Group commit (up to 64 records per fsync) raised them to 118,592–143,840 and 41,495–52,879.
- Builds on low-level design [Day 52](day-52-write-ahead-log.md) (each side's log is a WAL), [Day 57](day-57-lock-manager.md) (locks held from PREPARE to the outcome), [Day 60](day-60-aries-crash-recovery.md) (recovery from a log) and [Day 61](day-61-raft-log-replication.md) (how a coordinator's log can be replicated), and system design [Day 53](../system-design/day-53-workflow-orchestration-engine.md), where sagas with compensations were the alternative.

---

## 1. Words you need today
> **In one line:** the vocabulary of 2PC, with the names used in the code.
>
> **Picture:** a wedding: the officiant asks each person "do you?", and only after hearing yes from both says "I now pronounce you".

- **Coordinator:** runs the protocol for a transaction (here node 0). **Participant:** a resource manager holding part of the transaction's writes (a database shard, a queue).
- **Phase 1 (PREPARE / vote):** the coordinator asks each participant to prepare; a participant that can promise to commit later forces a **PREPARED record** (with its writes), keeps its locks and votes YES; otherwise it votes NO and forgets.
- **Phase 2 (decision):** if all voted YES, the coordinator forces a **COMMIT record**, the commit point, and sends COMMIT; otherwise it sends ABORT. Participants apply or discard, release locks and ACK.
- **In doubt:** a participant that voted YES and hasn't heard the outcome. It may not decide alone; it asks (**QUERY**).
- **Presumed abort:** the coordinator logs only COMMIT decisions; if asked about a transaction it has no record of and isn't working on, it answers ABORT.
- **END:** forgetting a COMMIT record (here deleting it) once every participant has ACKed.
- **Forced write:** a write followed by `fsync` (`FileChannel.force`), so it survives a power cut.

## 2. Requirements
> **In one line:** all participants commit or all abort, whatever crashes and messages are lost, and everything resolves once nodes are back.
>
> **Picture:** the wedding's rules.

**Functional:**
- `begin(txn, writes per participant)` runs the protocol; the client learns the outcome when it is decided.
- Participants vote NO when they can't commit (here: a key locked by another prepared transaction).
- Vote timeouts abort; lost decisions are resent; participants in doubt ask; both sides recover from their logs.

**Non-functional (the properties the model checks):**
- Atomicity, a single decision, commit only with all PREPARED, exactly-once apply, lock isolation (see "How this was verified").
- Liveness only when the coordinator is reachable again: 2PC is allowed to block, but never to be wrong.
- Cost: as few forced writes and message rounds as the guarantees allow (section 10).

## 3. Entities and responsibilities
> **In one line:** a coordinator, participants, messages, a cluster that delivers them, and the checker.
>
> **Picture:** the officiant, the couple, the post, and the registrar.

| Class | Responsibility |
|---|---|
| `Msg` | one of PREPARE, VOTE, DECISION, ACK, QUERY, with the transaction id |
| `Coordinator` | `begin`, `receive`, `tick` (vote timeouts, resending COMMIT), `commit`, `abort`, `crash`, `restart`; COMMIT records survive; four hooks the mutants override |
| `Participant` | `receive` (prepare, apply, discard), `tick` (QUERY while in doubt), `crash`, `restart`; PREPARED records, outcomes and data survive; four hooks |
| `Cluster` | the network (delay, loss, duplication), the clock, and the checks: `onCommitDecision`, `onParticipantCommit`, `onParticipantAbort`, `onApply`, `finalCheck` |
| `Factory`, `Mutant` | build participants and coordinators, so a mutant can replace one rule |

## 4. The flow of one transaction
> **In one line:** prepare everywhere, decide once in the coordinator's log, then tell everyone until they acknowledge.
>
> **Picture:** two "I do"s, the pronouncement written in the register, then the news sent to every guest.

1. `begin`: the coordinator records the transaction in memory (not on disk: presumed abort) and sends PREPARE with each participant's writes.
2. A participant: if a key is locked by another prepared transaction, it records an abort and votes NO; else it **forces PREPARED with its writes**, takes the locks and votes YES.
3. The coordinator: on a NO, or if votes are missing after 8 ticks, it aborts: sends ABORT, logs nothing. On YES from all, it **forces the COMMIT record** (with the participant list), then sends COMMIT to each.
4. A participant on COMMIT applies its writes, records the outcome, releases locks and ACKs; on ABORT it discards and releases.
5. The coordinator resends COMMIT every 4 ticks to participants that haven't ACKed; when all have, it ends the record.
6. A participant in doubt sends QUERY every 5 ticks. The coordinator answers COMMIT if it has the record, says nothing while still collecting votes, and ABORT otherwise.
7. **Recovery:** a coordinator restarts with its COMMIT records and resends them; anything it was voting on is forgotten, so presumed aborted. A participant restarts with its PREPARED records, retakes their locks and starts asking.

## 5. APIs
> **In one line:** the entry points, as the code has them.
>
> **Picture:** the wedding's forms.

```java
// coordinator
boolean begin(int txn, Map<Integer, Map<String, Integer>> writes)   // false if the coordinator is down
void receive(Msg m)                    // VOTE, ACK, QUERY
void tick()                            // vote timeouts, resend COMMIT
void crash(); void restart()           // keep COMMIT records; rebuild "unacked" from them
// participant
void receive(Msg m)                    // PREPARE, DECISION
void tick()                            // QUERY for each transaction in doubt
void crash(); void restart()           // keep PREPARED, outcomes, data; retake locks
```

## 6. The key design decisions
> **In one line:** each rule below is a hook; turning it off is a planted bug; the tests and the model show what breaks.
>
> **Picture:** each wedding rule, and what happened at the wedding that ignored it.

- **Force PREPARED, with the writes, before voting YES** (killed by tests 4 and 6; the model: 1,017 failing runs; tests 2 and 10 also fail because they look at the PREPARED record itself). A YES is a promise to commit even after a crash; without the record, a participant that crashes forgets the writes, and a later COMMIT has nothing to apply.
- **Force the COMMIT record before any COMMIT message leaves** (test 5; 188 runs). If the coordinator sends first and crashes before logging, it restarts with no record, presumes abort, and tells the remaining participants ABORT while the first has committed. The log write is the commit point.
- **A prepared participant waits** (test 6; 592 runs). Giving up after a timeout looks reasonable and is wrong: the coordinator may have committed. This is why 2PC is called **blocking**: a participant in doubt holds its locks until it can reach the coordinator.
- **A missing vote is not a yes** (tests 3 and 7; 1,998 runs). Committing on a timeout with no NO votes commits transactions some participants never prepared.
- **Presumed abort: no record means ABORT** (tests 3 and 8; 2,000 runs). It saves forcing anything for aborts, and an abort needs no ACKs. It is safe only because a commit is always logged first, and because records are kept until all ACKs.
- **End a COMMIT record only after every ACK** (tests 11 and 12; 1,384 runs). Forgetting it earlier turns a later QUERY from a participant that missed COMMIT into a presumed ABORT.
- **COMMIT is idempotent** (tests 6, 9 and 12; 2,000 runs). Resends, answers to QUERYs and duplicated messages deliver COMMIT more than once; the trace in section 7 has two at once.
- **Lock at PREPARE** (tests 2 and 10; 1,702 runs). A YES must stay valid until the outcome, so the keys stay locked; two prepared transactions on one key could both be committed against the same old value.

## 7. The full program
> **In one line:** messages, the coordinator and participant with their hooks, the cluster with its checks, 8 mutants, 12 tests, the chaos model and a traced recovery.
>
> **Picture:** the wedding, the post and the registrar, built and run.

```java
import java.util.*;

public class TwoPC {                                                            // two-phase commit with presumed abort: 12 tests, 8 mutants, a chaos model with safety checks
    static final int PREPARE = 0, VOTE = 1, DECISION = 2, ACK = 3, QUERY = 4;
    static final String[] TYPE = {"PREPARE", "VOTE", "DECISION", "ACK", "QUERY"};
    static final int VOTE_TIMEOUT = 8, RESEND_EVERY = 4, QUERY_EVERY = 5, GIVE_UP_AFTER = 12;
    static class Msg { int type, from, to, txn; boolean yes; Map<String, Integer> writes; long at; }

    interface Factory { Participant make(int id, Cluster c); }

    static class Coordinator {                                                  // node 0
        final Cluster c; boolean up = true;
        final TreeMap<Integer, List<Integer>> log = new TreeMap<>();            // persistent: COMMIT records (txn -> participants); END deletes one
        final Map<Integer, Active> active = new TreeMap<>();                    // volatile: transactions still collecting votes
        final Map<Integer, Set<Integer>> unacked = new TreeMap<>();             // volatile: committed, waiting for ACKs
        int clock; boolean crashAtNextDecision;
        static class Active { Map<Integer, Map<String, Integer>> writes; Set<Integer> yes = new TreeSet<>(); int deadline; }
        Coordinator(Cluster c) { this.c = c; }
        // ---- hooks the mutants override ----
        boolean logBeforeSending() { return true; }                             // force the COMMIT record before any COMMIT message leaves
        boolean missingVoteMeansAbort() { return true; }                        // a timeout with votes missing aborts
        boolean unknownMeansAbort() { return true; }                            // presumed abort: no record and not active -> ABORT
        boolean endAfterAllAcks() { return true; }                              // forget a commit only when every participant has acknowledged it
        // ----
        boolean begin(int txn, Map<Integer, Map<String, Integer>> writes) {
            if (!up) return false;
            Active a = new Active(); a.writes = writes; a.deadline = clock + VOTE_TIMEOUT; active.put(txn, a); c.begun.put(txn, writes);
            for (var e : writes.entrySet()) { Msg m = new Msg(); m.type = PREPARE; m.txn = txn; m.writes = e.getValue(); c.send(0, e.getKey(), m); }
            return true;
        }
        void receive(Msg m) {
            if (m.type == VOTE) {
                Active a = active.get(m.txn); if (a == null) return;            // not voting any more (decided, or forgotten in a crash)
                if (!m.yes) { abort(m.txn, "a NO vote"); return; }
                a.yes.add(m.from); if (a.yes.equals(a.writes.keySet())) commit(m.txn);
            } else if (m.type == ACK) {
                Set<Integer> w = unacked.get(m.txn); if (w == null) return;
                w.remove(m.from); if (w.isEmpty()) { unacked.remove(m.txn); if (endAfterAllAcks()) log.remove(m.txn); }
            } else if (m.type == QUERY) {
                if (log.containsKey(m.txn)) decide(m.txn, m.from, true);
                else if (!active.containsKey(m.txn)) { c.stats[6]++; decide(m.txn, m.from, !unknownMeansAbort()); }
            }
        }
        void commit(int txn) {
            Active a = active.remove(txn); List<Integer> ps = new ArrayList<>(a.writes.keySet());
            c.onCommitDecision(txn, ps);
            if (logBeforeSending()) { log.put(txn, ps); if (crashPoint()) return; for (int p : ps) decide(txn, p, true); }
            else { for (int p : ps) decide(txn, p, true); if (crashPoint()) return; log.put(txn, ps); }
            unacked.put(txn, new TreeSet<>(ps));
            if (!endAfterAllAcks()) log.remove(txn);
        }
        boolean crashPoint() { if (!crashAtNextDecision && !c.chaosCrashAtDecision()) return false; crashAtNextDecision = false; c.stats[4]++; crash(); return true; }
        void abort(int txn, String why) {
            Active a = active.remove(txn); c.onAbortDecision(txn);
            for (int p : a.writes.keySet()) decide(txn, p, false);              // presumed abort: nothing is logged
        }
        void decide(int txn, int p, boolean commit) { Msg m = new Msg(); m.type = DECISION; m.txn = txn; m.yes = commit; c.send(0, p, m); }
        void tick() {
            if (!up) return; clock++;
            for (Integer t : new ArrayList<>(active.keySet())) {
                Active a = active.get(t); if (a == null || !up) continue;      // a commit inside this loop may have crashed us
                if (clock >= a.deadline) { if (missingVoteMeansAbort()) { c.stats[5]++; abort(t, "a vote timeout"); } else commit(t); }
            }
            if (clock % RESEND_EVERY == 0) for (var e : unacked.entrySet()) for (int p : e.getValue()) decide(e.getKey(), p, true);
        }
        void crash() { up = false; active.clear(); unacked.clear(); }
        void restart() { up = true; for (var e : log.entrySet()) unacked.put(e.getKey(), new TreeSet<>(e.getValue())); }   // resend every logged COMMIT
    }

    static class Participant {
        final int id; final Cluster c; boolean up = true;
        final Map<Integer, Map<String, Integer>> prepared = new TreeMap<>();    // persistent PREPARED records (txn -> its writes here)
        final Set<Integer> committed = new TreeSet<>(), aborted = new TreeSet<>();   // persistent outcome records
        final Map<String, Integer> store = new TreeMap<>();                     // persistent data, updated with the COMMITTED record
        Map<Integer, Map<String, Integer>> unlogged = new TreeMap<>();           // used only by the mutant that doesn't log PREPARED
        final Map<String, Integer> lockOwner = new HashMap<>(); final Map<Integer, Integer> doubtSince = new TreeMap<>();   // volatile
        int clock;
        Participant(int id, Cluster c) { this.id = id; this.c = c; }
        // ---- hooks the mutants override ----
        boolean logPrepare() { return true; }                                   // force PREPARED (with the writes) before voting YES
        boolean waitWhenInDoubt() { return true; }                              // a prepared participant never decides alone
        boolean ignoreDuplicateCommit() { return true; }                        // a second COMMIT for a committed txn changes nothing
        boolean lockAtPrepare() { return true; }                                // vote NO if another prepared txn holds one of the keys
        // ----
        Map<String, Integer> preparedWrites(int t) { Map<String, Integer> w = prepared.get(t); return w != null ? w : unlogged.get(t); }
        void receive(Msg m) {
            if (m.type == PREPARE) {
                if (committed.contains(m.txn) || preparedWrites(m.txn) != null) { vote(m.txn, true); return; }   // a duplicate
                if (aborted.contains(m.txn)) { vote(m.txn, false); return; }
                for (String k : m.writes.keySet()) {
                    Integer o = lockOwner.get(k);
                    if (o != null && o != m.txn) { if (lockAtPrepare()) { aborted.add(m.txn); c.stats[7]++; vote(m.txn, false); return; } c.checkLockFree(this, k, o, m.txn); }
                }
                if (logPrepare()) prepared.put(m.txn, new TreeMap<>(m.writes)); else unlogged.put(m.txn, new TreeMap<>(m.writes));
                for (String k : m.writes.keySet()) lockOwner.put(k, m.txn);
                doubtSince.put(m.txn, clock); vote(m.txn, true);
            } else if (m.type == DECISION) {
                if (m.yes) {
                    if (committed.contains(m.txn)) { if (!ignoreDuplicateCommit()) apply(m.txn, c.begun.get(m.txn).get(id)); ack(m.txn); return; }
                    Map<String, Integer> w = preparedWrites(m.txn);
                    if (w == null) { c.fail("participant " + id + " told to commit txn " + m.txn + (aborted.contains(m.txn) ? ", which it aborted" : ", which it has no PREPARED record of")); return; }
                    apply(m.txn, w); committed.add(m.txn); resolve(m.txn); c.onParticipantCommit(this, m.txn); ack(m.txn);
                } else {
                    if (committed.contains(m.txn)) return;                      // a stale answer to an old QUERY; already resolved
                    resolve(m.txn); aborted.add(m.txn); c.onParticipantAbort(this, m.txn);
                }
            }
        }
        void apply(int txn, Map<String, Integer> w) { for (var e : w.entrySet()) store.merge(e.getKey(), e.getValue(), Integer::sum); c.onApply(this, txn); }
        void resolve(int txn) { Map<String, Integer> w = preparedWrites(txn); if (w != null) for (String k : w.keySet()) lockOwner.remove(k, txn); prepared.remove(txn); unlogged.remove(txn); doubtSince.remove(txn); }
        void vote(int txn, boolean yes) { Msg m = new Msg(); m.type = VOTE; m.txn = txn; m.yes = yes; c.send(id, 0, m); }
        void ack(int txn) { Msg m = new Msg(); m.type = ACK; m.txn = txn; c.send(id, 0, m); }
        void tick() {
            if (!up) return; clock++;
            for (Integer t : new ArrayList<>(doubtSince.keySet())) {
                int since = clock - doubtSince.get(t);
                if (!waitWhenInDoubt() && since >= GIVE_UP_AFTER) { resolve(t); aborted.add(t); c.onParticipantAbort(this, t); continue; }
                if (since > 0 && since % QUERY_EVERY == 0) { Msg m = new Msg(); m.type = QUERY; m.txn = t; c.send(id, 0, m); c.stats[8]++; }
            }
        }
        void crash() { up = false; lockOwner.clear(); doubtSince.clear(); unlogged = new TreeMap<>(); }
        void restart() {                                                        // rebuild locks and the in-doubt list from PREPARED records
            up = true; for (var e : prepared.entrySet()) { for (String k : e.getValue().keySet()) lockOwner.put(k, e.getKey()); doubtSince.put(e.getKey(), clock - QUERY_EVERY + 1); }
        }
    }

    static class Cluster {
        final Random r; final Coordinator co; final Participant[] ps; final List<Msg> net = new ArrayList<>();
        long now; double drop, dup, late, crashAtDecision; String violation; boolean timers = true; List<String> trace;
        static String name(int id) { return id == 0 ? "coord" : "P" + id; }
        final Map<Integer, Map<Integer, Map<String, Integer>>> begun = new TreeMap<>(); final Map<Integer, Boolean> decided = new TreeMap<>();
        final Map<String, Integer> applies = new HashMap<>(); final long[] stats = new long[12];   // see main for what each counts
        Cluster(int n, long seed, Factory f, java.util.function.Function<Cluster, Coordinator> cf) { r = new Random(seed); co = cf.apply(this); ps = new Participant[n + 1]; for (int i = 1; i <= n; i++) ps[i] = f.make(i, this); }
        boolean isUp(int id) { return id == 0 ? co.up : ps[id].up; }
        void send(int from, int to, Msg m) {
            if (!isUp(from)) return;
            m.from = from; m.to = to;
            if (r.nextDouble() < drop) { stats[2]++; return; }
            m.at = now + 1 + r.nextInt(3) + (r.nextDouble() < late ? r.nextInt(15) : 0); net.add(m);
            if (r.nextDouble() < dup) { Msg d = copy(m); d.at = m.at + r.nextInt(10); net.add(d); stats[3]++; }
        }
        Msg copy(Msg m) { Msg d = new Msg(); d.type = m.type; d.from = m.from; d.to = m.to; d.txn = m.txn; d.yes = m.yes; d.writes = m.writes; return d; }
        boolean chaosCrashAtDecision() { return crashAtDecision > 0 && r.nextDouble() < crashAtDecision; }
        void step() {
            now++; List<Msg> due = new ArrayList<>();
            for (Iterator<Msg> it = net.iterator(); it.hasNext(); ) { Msg m = it.next(); if (m.at <= now) { due.add(m); it.remove(); } }
            due.sort(Comparator.comparingLong((Msg m) -> m.at).thenComparingInt(m -> m.to));
            if (trace == null) Collections.shuffle(due, r);
            for (Msg m : due) {
                if (trace != null) trace.add(String.format("  t=%2d  %-8s %s -> %s  txn %d%s%s", now, TYPE[m.type], name(m.from), name(m.to), m.txn, m.type == VOTE ? (m.yes ? " YES" : " NO") : m.type == DECISION ? (m.yes ? " COMMIT" : " ABORT") : "", isUp(m.to) ? "" : "  (lost: " + name(m.to) + " is down)"));
                if (isUp(m.to)) { if (m.to == 0) co.receive(m); else ps[m.to].receive(m); }   // a message sent before a crash still arrives
            }
            if (timers) { co.tick(); for (int i = 1; i < ps.length; i++) ps[i].tick(); }
        }
        void quiet() { boolean t = timers; timers = false; int g = 0; while (!net.isEmpty() && g++ < 10_000) step(); timers = t; }
        // ---- the safety checks ----
        void onCommitDecision(int txn, List<Integer> parts) {
            if (decided.containsKey(txn) && !decided.get(txn)) fail("txn " + txn + " committed after it was aborted");
            decided.put(txn, true);
            for (int p : parts) if (ps[p].preparedWrites(txn) == null && !ps[p].committed.contains(txn)) fail("txn " + txn + " committed without participant " + p + " prepared");
        }
        void onAbortDecision(int txn) { if (Boolean.TRUE.equals(decided.get(txn))) fail("txn " + txn + " aborted after it was committed"); decided.putIfAbsent(txn, false); }
        void onParticipantCommit(Participant p, int txn) { for (int i = 1; i < ps.length; i++) if (ps[i].aborted.contains(txn) && begun.get(txn).containsKey(i)) fail("txn " + txn + " committed at " + p.id + " but aborted at " + i); }
        void onParticipantAbort(Participant p, int txn) { for (int i = 1; i < ps.length; i++) if (ps[i].committed.contains(txn)) fail("txn " + txn + " aborted at " + p.id + " but committed at " + i); }
        void onApply(Participant p, int txn) { if (applies.merge(p.id + ":" + txn, 1, Integer::sum) > 1) fail("participant " + p.id + " applied txn " + txn + " twice"); }
        void checkLockFree(Participant p, String k, int owner, int txn) { fail("participant " + p.id + " prepared txn " + txn + " on key " + k + " held by prepared txn " + owner); }
        void fail(String s) { if (violation == null) violation = s; }
        String finalCheck() {                                                   // after the calm phase: everything resolved, stores match the committed txns
            if (violation != null) return violation;
            if (!co.active.isEmpty() || !co.unacked.isEmpty()) return "coordinator still has open txns";
            for (int i = 1; i < ps.length; i++) {
                Participant p = ps[i]; if (!p.prepared.isEmpty() || !p.lockOwner.isEmpty()) return "participant " + i + " still in doubt about " + p.prepared.keySet();
                Map<String, Integer> want = new TreeMap<>();
                for (var e : begun.entrySet()) if (Boolean.TRUE.equals(decided.get(e.getKey())) && e.getValue().containsKey(i)) for (var w : e.getValue().get(i).entrySet()) want.merge(w.getKey(), w.getValue(), Integer::sum);
                if (!want.equals(p.store)) return "participant " + i + " store " + p.store + ", committed txns say " + want;
            }
            if (!co.log.isEmpty()) return "COMMIT records never ended: " + co.log.keySet();
            return null;
        }
    }

    // ---- planted bugs (mutants) ----
    record Mutant(Factory f, java.util.function.Function<Cluster, Coordinator> co) {}
    static final LinkedHashMap<String, Mutant> MUTANTS = new LinkedHashMap<>();
    static Mutant pm(Factory f) { return new Mutant(f, Coordinator::new); }
    static Mutant cm(java.util.function.Function<Cluster, Coordinator> g) { return new Mutant(Participant::new, g); }
    static {
        MUTANTS.put("PREPARED not logged", pm((i, c) -> new Participant(i, c) { boolean logPrepare() { return false; } }));
        MUTANTS.put("send before logging", cm(c -> new Coordinator(c) { boolean logBeforeSending() { return false; } }));
        MUTANTS.put("in-doubt gives up", pm((i, c) -> new Participant(i, c) { boolean waitWhenInDoubt() { return false; } }));
        MUTANTS.put("missing vote = yes", cm(c -> new Coordinator(c) { boolean missingVoteMeansAbort() { return false; } }));
        MUTANTS.put("unknown = commit", cm(c -> new Coordinator(c) { boolean unknownMeansAbort() { return false; } }));
        MUTANTS.put("end before acks", cm(c -> new Coordinator(c) { boolean endAfterAllAcks() { return false; } }));
        MUTANTS.put("commit applied twice", pm((i, c) -> new Participant(i, c) { boolean ignoreDuplicateCommit() { return false; } }));
        MUTANTS.put("no locks at prepare", pm((i, c) -> new Participant(i, c) { boolean lockAtPrepare() { return false; } }));
    }
    static Cluster cluster(int n, long seed, Mutant mu) { return new Cluster(n, seed, mu.f(), mu.co()); }
    static final Mutant REAL = pm(Participant::new);

    // ---- 12 tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static Map<Integer, Map<String, Integer>> w(Object... kv) {                 // w(1, "a", 5, 2, "b", 3): participant 1 adds 5 to a, participant 2 adds 3 to b
        Map<Integer, Map<String, Integer>> m = new TreeMap<>();
        for (int i = 0; i < kv.length; i += 3) m.computeIfAbsent((Integer) kv[i], k -> new TreeMap<>()).put((String) kv[i + 1], (Integer) kv[i + 2]);
        return m;
    }
    static void run(Cluster c, int steps) { for (int i = 0; i < steps; i++) c.step(); }
    static void stepUntil(Cluster c, java.util.function.BooleanSupplier done) { for (int i = 0; i < 50 && !done.getAsBoolean(); i++) c.step(); }
    static void dropTo(Cluster c, int to, int type) { c.net.removeIf(m -> m.to == to && m.type == type); }
    static boolean suite(Mutant mu) {
        int before = failed;
        { Cluster c = cluster(2, 1, mu); c.co.begin(1, w(1, "a", 5, 2, "b", 3)); run(c, 30);
          check("1 both vote yes: committed and applied at both, the COMMIT record ended", c.ps[1].store.equals(Map.of("a", 5)) && c.ps[2].store.equals(Map.of("b", 3)) && c.co.log.isEmpty() && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5)); stepUntil(c, () -> c.ps[1].prepared.containsKey(1)); dropTo(c, 0, VOTE);
          c.co.begin(2, w(1, "a", 1, 2, "b", 1)); c.quiet(); boolean no = c.ps[1].aborted.contains(2) && c.ps[2].aborted.contains(2) && c.ps[2].lockOwner.isEmpty();
          c.ps[1].vote(1, true); c.quiet();
          check("2 a lock conflict votes NO: txn 2 aborts at both and frees participant 2; txn 1 still commits", no && c.ps[1].store.equals(Map.of("a", 5)) && c.ps[2].store.isEmpty() && c.ps[1].lockOwner.isEmpty() && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.ps[2].crash(); c.co.begin(1, w(1, "a", 5, 2, "b", 3)); run(c, 30); c.ps[2].restart(); run(c, 30);
          check("3 a participant that is down never votes: the vote timeout aborts, and participant 1 is released", c.ps[1].store.isEmpty() && c.ps[1].aborted.contains(1) && c.ps[1].lockOwner.isEmpty() && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); dropTo(c, 2, PREPARE); c.quiet(); c.ps[1].crash(); c.ps[1].restart();
          boolean doubt = c.ps[1].prepared.containsKey(1) && Integer.valueOf(1).equals(c.ps[1].lockOwner.get("a"));
          Msg p = new Msg(); p.type = PREPARE; p.txn = 1; p.writes = Map.of("b", 3); p.from = 0; p.to = 2; c.ps[2].receive(p); c.quiet();
          check("4 PREPARED survives a crash: participant 1 restarts in doubt, holding its lock, and commits when the decision comes", doubt && c.ps[1].store.equals(Map.of("a", 5)) && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.crashAtNextDecision = true; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); stepUntil(c, () -> !c.co.up); dropTo(c, 2, DECISION);
          c.quiet(); c.co.restart(); c.timers = true; run(c, 40);
          check("5 the coordinator crashes at the commit decision: recovery either resends COMMIT to both or everyone aborts, never a split", c.violation == null && c.ps[1].store.equals(c.ps[2].store.isEmpty() ? Map.of() : Map.of("a", 5)) && c.ps[1].prepared.isEmpty() && c.ps[2].prepared.isEmpty()); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); for (int i = 0; i < 2; i++) c.step();
          c.co.log.put(1, List.of(1, 2)); c.co.active.remove(1); c.co.crash(); c.quiet(); c.timers = true; run(c, 40); boolean waited = c.ps[1].prepared.containsKey(1) && c.ps[1].aborted.isEmpty();
          c.co.restart(); run(c, 40);
          check("6 in doubt, a participant waits for the coordinator however long it is down, then commits", waited && c.ps[1].store.equals(Map.of("a", 5)) && c.ps[2].store.equals(Map.of("b", 3)) && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); dropTo(c, 2, PREPARE); c.quiet(); c.timers = true; run(c, 40);
          check("7 a missing vote is not a yes: the timeout aborts and nobody commits", c.ps[1].store.isEmpty() && c.ps[1].prepared.isEmpty() && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); dropTo(c, 2, PREPARE); c.quiet(); c.co.crash(); c.co.restart(); c.timers = true; run(c, 40);
          check("8 presumed abort: after a coordinator crash during voting, the prepared participant asks and is told ABORT", c.ps[1].aborted.contains(1) && c.ps[1].store.isEmpty() && c.ps[1].lockOwner.isEmpty() && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); c.quiet(); Msg d = new Msg(); d.type = DECISION; d.txn = 1; d.yes = true; d.from = 0; d.to = 1; c.ps[1].receive(d);
          check("9 a duplicate COMMIT is applied once", c.ps[1].store.equals(Map.of("a", 5)) && c.violation == null); }
        { Cluster c = cluster(1, 1, mu); c.timers = false; c.co.begin(1, w(1, "k", 1)); c.co.begin(2, w(1, "k", 2)); dropTo(c, 0, VOTE);
          for (Msg m : new ArrayList<>(c.net)) { c.net.remove(m); c.ps[1].receive(m); }
          check("10 two concurrent txns on one key: the second to prepare votes NO", c.ps[1].prepared.size() == 1 && c.ps[1].aborted.size() == 1 && c.violation == null); }
        { Cluster c = cluster(2, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 5, 2, "b", 3)); stepUntil(c, () -> c.co.log.containsKey(1) || c.co.unacked.containsKey(1));
          dropTo(c, 2, DECISION); c.quiet(); boolean kept = c.co.log.containsKey(1);
          Msg q = new Msg(); q.type = QUERY; q.txn = 1; q.from = 2; q.to = 0; c.co.receive(q); c.quiet();
          check("11 the COMMIT record is kept until every ACK: a participant that missed COMMIT asks and is told COMMIT", kept && c.ps[2].store.equals(Map.of("b", 3)) && c.co.log.isEmpty() && c.violation == null); }
        { Cluster c = cluster(3, 1, mu); c.timers = false; c.co.begin(1, w(1, "a", 1, 2, "b", 2, 3, "c", 3)); stepUntil(c, () -> c.co.unacked.containsKey(1));
          c.net.removeIf(m -> m.type == DECISION && m.to != 1); c.co.crash(); c.quiet(); c.co.restart(); c.timers = true; run(c, 40);
          check("12 after a restart, the coordinator resends COMMIT from its log to everyone who hasn't acknowledged", c.ps[2].store.equals(Map.of("b", 2)) && c.ps[3].store.equals(Map.of("c", 3)) && c.co.log.isEmpty() && c.violation == null); }
        return failed == before;
    }

    // ---- the chaos model ----
    static long[] total = new long[12]; static int[] outcome = new int[3];
    static boolean randomRun(Mutant mu, long seed, boolean count) {
        Cluster c = cluster(3, seed, mu); Random r = c.r; c.drop = 0.10; c.dup = 0.05; c.late = 0.10; c.crashAtDecision = 0.05; int txn = 0;
        for (int s = 0; s < 400; s++) {
            if (r.nextDouble() < 0.06) {                                        // a client starts a txn on 1-3 participants, keys a-c
                Map<Integer, Map<String, Integer>> wr = new TreeMap<>(); int k = 1 + r.nextInt(3);
                List<Integer> who = new ArrayList<>(List.of(1, 2, 3)); Collections.shuffle(who, r);
                for (int i = 0; i < k; i++) { Map<String, Integer> m = new TreeMap<>(); m.put(String.valueOf((char) ('a' + r.nextInt(3))), 1 + r.nextInt(9)); wr.put(who.get(i), m); }
                if (c.co.begin(++txn, wr)) c.stats[1]++;
            }
            if (r.nextDouble() < 0.01) { if (c.co.up) { c.co.crash(); c.stats[9]++; } else c.co.restart(); }
            for (int i = 1; i <= 3; i++) if (r.nextDouble() < 0.01) { if (c.ps[i].up) { c.ps[i].crash(); c.stats[10]++; } else c.ps[i].restart(); }
            if (!c.co.up && r.nextDouble() < 0.1) c.co.restart();
            for (int i = 1; i <= 3; i++) if (!c.ps[i].up && r.nextDouble() < 0.1) c.ps[i].restart();
            c.step(); if (c.violation != null) break;
        }
        c.drop = c.dup = c.late = c.crashAtDecision = 0;                         // calm: everyone up, a reliable network
        if (!c.co.up) c.co.restart(); for (int i = 1; i <= 3; i++) if (!c.ps[i].up) c.ps[i].restart();
        for (int s = 0; s < 400 && c.violation == null; s++) c.step();
        String bad = c.finalCheck();
        if (count) {
            for (int i = 0; i < 12; i++) total[i] += c.stats[i];
            for (int t = 1; t <= txn; t++) { if (!c.begun.containsKey(t)) continue; Boolean d = c.decided.get(t); outcome[d == null ? 2 : d ? 0 : 1]++; }
            if (bad != null) System.out.println("  seed " + seed + ": " + bad);
        }
        return bad == null;
    }

    static void demo() {                                                        // a traced run: the coordinator crashes right after logging COMMIT
        System.out.println("trace: txn 7 on P1 and P2; the coordinator crashes right after forcing its COMMIT record, and restarts at t=20");
        Cluster c = cluster(2, 7, REAL); c.trace = new ArrayList<>(); c.co.crashAtNextDecision = true; c.co.begin(7, w(1, "a", 5, 2, "b", 3));
        boolean noted = false;
        for (int s = 0; s < 40; s++) {
            if (s == 20) { c.co.restart(); c.trace.add(String.format("  t=%2d  coordinator restarts; its log holds COMMIT 7 for P1, P2, so it will resend", c.now)); }
            c.step();
            if (!c.co.up && !noted) { c.trace.add(String.format("  t=%2d  coordinator forced COMMIT 7, then crashed before sending it", c.now)); noted = true; }
        }
        c.trace.forEach(System.out::println);
        System.out.println("  after: P1 " + c.ps[1].store + ", P2 " + c.ps[2].store + ", coordinator log " + c.co.log.keySet() + ", violation " + c.violation);
    }

    public static void main(String[] args) {
        System.out.println("12 tests on the real design:");
        boolean ok = suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; boolean survived = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(mu.getValue(), sd, false)) bad++;
            alone.append(String.format("  %-22s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs against the model alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(REAL, sd, true)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d txns begun (%,d committed, %,d aborted, %,d undecided when the coordinator crashed),%n", total[1], outcome[0], outcome[1], outcome[2]);
        System.out.printf("    %,d NO votes on a lock conflict, %,d vote timeouts, %,d coordinator crashes plus %,d at the commit decision, %,d participant crashes,%n", total[7], total[5], total[9], total[4], total[10]);
        System.out.printf("    %,d QUERYs from participants in doubt, %,d answered by presumed abort, %,d messages dropped, %,d duplicated%n", total[8], total[6], total[2], total[3]);
        demo();
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  PREPARED not logged: killed (4 failing tests)
  send before logging: killed (1 failing test)
  in-doubt gives up: killed (1 failing test)
  missing vote = yes: killed (2 failing tests)
  unknown = commit: killed (2 failing tests)
  end before acks: killed (2 failing tests)
  commit applied twice: killed (3 failing tests)
  no locks at prepare: killed (2 failing tests)
  8/8 mutants killed
random runs against the model alone (no hand-written test):
  PREPARED not logged    fails 1,017 of 2,000 random runs
  send before logging    fails 188 of 2,000 random runs
  in-doubt gives up      fails 592 of 2,000 random runs
  missing vote = yes     fails 1,998 of 2,000 random runs
  unknown = commit       fails 2,000 of 2,000 random runs
  end before acks        fails 1,384 of 2,000 random runs
  commit applied twice   fails 2,000 of 2,000 random runs
  no locks at prepare    fails 1,702 of 2,000 random runs
  real design            fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 43,853 txns begun (16,903 committed, 24,135 aborted, 2,815 undecided when the coordinator crashed),
    4,804 NO votes on a lock conflict, 20,703 vote timeouts, 7,261 coordinator crashes plus 875 at the commit decision, 22,159 participant crashes,
    72,644 QUERYs from participants in doubt, 31,023 answered by presumed abort, 46,778 messages dropped, 20,789 duplicated
trace: txn 7 on P1 and P2; the coordinator crashes right after forcing its COMMIT record, and restarts at t=20
  t= 1  PREPARE  coord -> P1  txn 7
  t= 1  PREPARE  coord -> P2  txn 7
  t= 2  VOTE     P1 -> coord  txn 7 YES
  t= 3  VOTE     P2 -> coord  txn 7 YES
  t= 3  coordinator forced COMMIT 7, then crashed before sending it
  t= 6  QUERY    P1 -> coord  txn 7  (lost: coord is down)
  t= 6  QUERY    P2 -> coord  txn 7  (lost: coord is down)
  t=11  QUERY    P2 -> coord  txn 7  (lost: coord is down)
  t=12  QUERY    P1 -> coord  txn 7  (lost: coord is down)
  t=16  QUERY    P1 -> coord  txn 7  (lost: coord is down)
  t=16  QUERY    P2 -> coord  txn 7  (lost: coord is down)
  t=20  coordinator restarts; its log holds COMMIT 7 for P1, P2, so it will resend
  t=21  QUERY    P1 -> coord  txn 7
  t=23  QUERY    P2 -> coord  txn 7
  t=23  DECISION coord -> P1  txn 7 COMMIT
  t=23  DECISION coord -> P1  txn 7 COMMIT
  t=23  DECISION coord -> P2  txn 7 COMMIT
  t=24  ACK      P1 -> coord  txn 7
  t=24  DECISION coord -> P2  txn 7 COMMIT
  t=25  ACK      P2 -> coord  txn 7
  t=26  ACK      P1 -> coord  txn 7
  t=27  ACK      P2 -> coord  txn 7
  after: P1 {a=5}, P2 {b=3}, coordinator log [], violation null
```

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real systems do in the same places, as I know them.
>
> **Picture:** the real weddings this one imitates.

- **`TreeMap` and `TreeSet`** everywhere state is iterated, so iteration order (and the output's md5) doesn't depend on hashing; **`Collections.shuffle(due, r)`** with a seeded `Random` gives random but repeatable delivery order. The trace sorts instead of shuffling, so it reads in time order.
- **Anonymous subclasses** override one hook each (`new Participant(i, c) { boolean logPrepare() { return false; } }`); **`record Mutant`** holds a participant factory and a coordinator factory (`java.util.function.Function`). **`BooleanSupplier`** lets tests step until a condition holds.
- **XA** (X/Open distributed transactions) is this protocol between a transaction manager and resource managers: `xa_prepare`, `xa_commit`, `xa_rollback`, and `xa_recover` to list in-doubt transactions after a restart. **PostgreSQL's `PREPARE TRANSACTION`** keeps a prepared transaction, with its locks, across a restart until `COMMIT PREPARED` or `ROLLBACK PREPARED`, as I know it.
- **Presumed abort** comes from IBM's R* work (Mohan, Lindsay and Obermarck, 1986, as I know it), along with presumed commit and the read-only optimisation.
- **Real systems avoid the blocking coordinator:** Spanner runs 2PC between Paxos groups, so the coordinator is itself replicated; Kafka's transaction coordinator writes its decisions to a replicated internal log, as I know them.

## 9. Dry run of two tests and the traced recovery
> **In one line:** the commit point and presumed abort are clearest with two participants.
>
> **Picture:** replaying the wedding video at the moment the officiant faints.

**Test 5 (the coordinator crashes at the commit decision):**
1. Txn 1 writes `a += 5` on P1 and `b += 3` on P2. Both force PREPARED and vote YES. The coordinator is told to crash at its next decision.
2. Real design: it forces COMMIT 1, then crashes before sending anything. On restart its log holds COMMIT 1, so it resends to both; the participants were in doubt all along, and both commit.
3. With "send before logging": it sends COMMIT to both, then crashes before logging. The test drops the message to P2. P1 commits. On restart the coordinator has no record; P2's QUERY gets a presumed ABORT. P1 committed, P2 aborted: the checker reports the split.

**Test 8 (presumed abort after a crash during voting):**
1. Txn 1 on P1 and P2; the PREPARE to P2 is dropped. P1 prepares and votes YES.
2. The coordinator crashes and restarts: it has no record of txn 1 and isn't voting on it any more.
3. P1, in doubt, sends QUERY; the answer is ABORT; P1 records the abort and frees key `a`. Nobody had committed, and nobody can: P2 never prepared.
4. With "unknown = commit", P1 would be told COMMIT for a transaction P2 never prepared.

**The traced recovery in the output:** the coordinator forces COMMIT 7 at t=3 and crashes. P1 and P2 ask six times between t=6 and t=16, and every QUERY is lost (the coordinator is down); they keep their locks and wait. At t=20 it restarts with COMMIT 7 in its log. At t=23 P1 gets two COMMITs at once (the answer to its QUERY and the periodic resend) and applies once; P2 likewise at t=23 and t=24. Every ACK arrives by t=27, and the record is ended: the log is empty.

## 10. Concurrency and time: what the forced writes cost (timed)
> **In one line:** a local commit needs one fsync before the client hears; 2PC needs two in a row (PREPARED everywhere, then COMMIT), and group commit is what makes either fast.
>
> **Picture:** one signature at the registry against collecting three, then one more.

`TwoPCTimed` runs a log-writer thread per node, each appending to its own file and calling `force` before completing the records it wrote. A writer takes up to "limit" waiting records per fsync. 32 client threads run transactions one after another for 2 s after 0.3 s of warm-up. "One node" forces one COMMIT record per transaction. "2PC" forces PREPARED on 3 participants in parallel, then COMMIT on the coordinator; the client hears then; the participants' COMMITTED records are forced in the background. There is no network: messages are in-process queues, so this measures only the forced writes.

```java
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class TwoPCTimed {                                                       // real threads and real fsyncs: one local commit against two-phase commit, with and without group commit
    record Rec(byte[] bytes, CompletableFuture<Void> done) {}
    static class LogWriter implements Runnable {                                // one node's log: a thread that writes queued records and forces them, up to 'limit' per fsync
        final BlockingQueue<Rec> q = new LinkedBlockingQueue<>(); final FileChannel ch; final int limit; final AtomicLong forces = new AtomicLong(); volatile boolean stop; final Path path;
        LogWriter(String name, int limit) throws IOException { path = Files.createTempFile("twopc-" + name, ".log"); ch = FileChannel.open(path, StandardOpenOption.WRITE); this.limit = limit; }
        CompletableFuture<Void> append(String s) { CompletableFuture<Void> f = new CompletableFuture<>(); q.add(new Rec((s + "\n").getBytes(), f)); return f; }
        public void run() {
            List<Rec> batch = new ArrayList<>();
            try {
                while (!stop) {
                    Rec r = q.poll(50, TimeUnit.MILLISECONDS); if (r == null) continue;
                    batch.add(r); q.drainTo(batch, limit - 1);
                    for (Rec x : batch) ch.write(ByteBuffer.wrap(x.bytes()));
                    ch.force(false); forces.incrementAndGet();
                    for (Rec x : batch) x.done().complete(null);
                    batch.clear();
                }
                ch.close(); Files.deleteIfExists(path);
            } catch (IOException | InterruptedException e) { throw new RuntimeException(e); }
        }
    }
    static void measure(String label, boolean twoPhase, int limit, int clients, long millis) throws Exception {
        int nodes = twoPhase ? 4 : 1; LogWriter[] w = new LogWriter[nodes]; Thread[] th = new Thread[nodes];
        for (int i = 0; i < nodes; i++) { w[i] = new LogWriter(i == 0 ? "coord" : "p" + i, limit); th[i] = new Thread(w[i]); th[i].start(); }
        AtomicLong txn = new AtomicLong(); ConcurrentLinkedQueue<Long> lat = new ConcurrentLinkedQueue<>();
        long warm = System.nanoTime() + 300_000_000L, end = warm + millis * 1_000_000L; long[] f0 = new long[nodes];
        ExecutorService pool = Executors.newFixedThreadPool(clients); CountDownLatch done = new CountDownLatch(clients); AtomicBoolean marked = new AtomicBoolean();
        for (int c = 0; c < clients; c++) pool.submit(() -> {
            try {
                while (System.nanoTime() < end) {
                    long t = txn.incrementAndGet(), t0 = System.nanoTime();
                    if (System.nanoTime() >= warm && marked.compareAndSet(false, true)) for (int i = 0; i < nodes; i++) f0[i] = w[i].forces.get();
                    if (!twoPhase) w[0].append("COMMIT " + t).get();             // the decision is one forced record
                    else {
                        CompletableFuture<?>[] prep = new CompletableFuture<?>[3];
                        for (int p = 1; p <= 3; p++) prep[p - 1] = w[p].append("PREPARED " + t);   // phase 1: every participant forces PREPARED, in parallel
                        CompletableFuture.allOf(prep).get();
                        w[0].append("COMMIT " + t).get();                       // the decision: the coordinator forces COMMIT; the client hears now
                        for (int p = 1; p <= 3; p++) w[p].append("COMMITTED " + t);   // phase 2 continues in the background
                    }
                    if (t0 >= warm) lat.add(System.nanoTime() - t0);
                }
            } catch (Exception e) { throw new RuntimeException(e); } finally { done.countDown(); }
        });
        done.await(); pool.shutdown(); long forces = 0; for (int i = 0; i < nodes; i++) forces += w[i].forces.get() - f0[i];
        for (int i = 0; i < nodes; i++) w[i].stop = true; for (Thread t : th) t.join();
        long[] v = lat.stream().mapToLong(Long::longValue).sorted().toArray(); double secs = millis / 1000.0;
        System.out.printf("%-26s | %,7.0f commits/s | %4.2f fsyncs per commit | p50 %6.2f ms, p99 %6.2f ms%n", label, v.length / secs, (double) forces / v.length, v[v.length / 2] / 1e6, v[(int) (v.length * 0.99)] / 1e6);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("-- 32 clients, each running one transaction after another for 2 s (after 0.3 s of warm-up); every node forces its own log file --");
        measure("one node, 1 per fsync", false, 1, 32, 2000);
        measure("one node, group commit", false, 64, 32, 2000);
        measure("2PC (3 parts), 1 per fsync", true, 1, 32, 2000);
        measure("2PC (3 parts), group", true, 64, 32, 2000);
    }
}
```

Real output (JDK 21):

```text
-- 32 clients, each running one transaction after another for 2 s (after 0.3 s of warm-up); every node forces its own log file --
one node, 1 per fsync      |  12,003 commits/s | 1.00 fsyncs per commit | p50   2.58 ms, p99   4.91 ms
one node, group commit     | 143,840 commits/s | 0.04 fsyncs per commit | p50   0.18 ms, p99   0.71 ms
2PC (3 parts), 1 per fsync |   5,252 commits/s | 7.02 fsyncs per commit | p50   5.90 ms, p99   8.25 ms
2PC (3 parts), group       |  41,495 commits/s | 0.45 fsyncs per commit | p50   0.72 ms, p99   2.02 ms
```

What 7 runs showed:
- **One record per fsync:** one node gave 9,554–12,063 commits a second (median 2.55–3.18 ms, p99 4.44–8.46 ms); 2PC gave 4,511–5,252 (median 5.90–6.92 ms, p99 8.25–15.85 ms), 39%–51% of the throughput, with 7.02–7.03 fsyncs per commit: 3 PREPARED, 1 COMMIT, 3 COMMITTED.
- **The latency is two fsyncs in a row:** PREPARED on the three participants runs in parallel, but COMMIT can't start until all three finish, so the median about doubled. A real network adds at least two round trips on top.
- **Group commit:** with up to 64 records per fsync, one node reached 118,592–143,840 commits a second (0.04 fsyncs per commit, median 0.18–0.20 ms) and 2PC 41,495–52,879 (0.43–0.45 fsyncs per commit, median 0.57–0.72 ms, p99 1.03–2.02 ms), 29%–43% of the local rate. Batching raised both about tenfold; 2PC stayed at roughly a third to a half of the local rate, as without batching.
- **This virtual disk forces quickly** (one fsync at a time served about 9,554–12,063 a second, so each took about a tenth of a millisecond). On a disk where an fsync takes milliseconds, the same structure would give far smaller numbers; all four nodes here share one disk.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up removes a write, a round trip, or the blocking.
>
> **Picture:** shorter weddings, and ones that can go on if the officiant faints.

- **Read-only optimisation:** a participant with no writes votes READ-ONLY, releases its locks and drops out of phase 2.
- **One-phase commit:** with a single participant, skip PREPARE and let it commit directly.
- **Presumed commit:** log the participant list at `begin` instead, so commits need no ACKs; better when most transactions commit, as I know it.
- **A replicated coordinator:** put the coordinator's decisions in a Raft or Paxos log ([Day 61](day-61-raft-log-replication.md)), so its crash no longer blocks anyone.
- **Cooperative termination:** a participant in doubt asks the other participants; if any has committed or never prepared, it can decide.
- **Three-phase commit** adds a pre-commit round so participants can decide on a timeout, but it is safe only without network partitions, as I know it, which is why replicated coordinators won.
- **Heuristic decisions:** operators can force an in-doubt participant to commit or abort; a mismatch with the real outcome is "heuristic damage" that must be reported.

## 12. Common mistakes
> **In one line:** the 2PC bugs that pass a demo.
>
> **Picture:** the registrar's incident book.

- Voting YES before forcing PREPARED with the writes.
- Sending COMMIT before the COMMIT record is forced.
- Letting a prepared participant time out and abort (or commit).
- Treating a missing vote as YES, or a missing record as COMMIT under presumed abort.
- Forgetting the decision before every participant has ACKed.
- Applying a duplicate COMMIT twice.
- Releasing locks at PREPARE.
- Reusing transaction ids after a coordinator restart (a stale vote or QUERY would match a new transaction).

## 13. Every-corner checklist
> **In one line:** questions to answer before calling the protocol done.
>
> **Picture:** the registrar's list.

- [ ] What does each side force, and before which message?
- [ ] What is the commit point?
- [ ] What does the coordinator answer about a transaction it has no record of?
- [ ] When may a participant decide alone, and when never?
- [ ] When is a COMMIT record forgotten?
- [ ] What happens to duplicate, late and lost messages of each type?
- [ ] What does recovery rebuild on each side, including locks?
- [ ] How many fsyncs and round trips does a commit cost, and how are they batched?

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the officiant explaining the ceremony.

1. **What is the commit point?** The coordinator's forced COMMIT record; before it the transaction can still abort, after it it must commit everywhere.
2. **Why is 2PC blocking?** A participant that voted YES can't decide alone; if the coordinator is down, it waits with its locks held.
3. **What does presumed abort save?** Nothing is logged for aborts and they need no ACKs; "no record" means abort.
4. **Coordinator crashes after sending some COMMITs?** It logged COMMIT first, so on restart it resends to everyone who hasn't ACKed; duplicates are ignored.
5. **Participant crashes after voting YES?** It restarts with its PREPARED record, retakes its locks and asks.
6. **How many fsyncs?** One per participant for PREPARED (in parallel), one for the coordinator's COMMIT before the client hears, and the participants' outcome records after: 7.02–7.03 per commit here without batching.
7. **How do you make it fast?** Group commit on every log, the read-only and one-phase optimisations, and fewer participants per transaction.
8. **2PC or sagas?** 2PC gives atomic commit with locks held across the round; sagas commit each step locally and undo with compensations, trading isolation for availability and no blocking.

## 15. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the registrar's office.

- **Rows stay locked after a coordinator outage.** Prepared transactions in doubt; bring the coordinator back (or fail it over if replicated); list them with `xa_recover` or the database's prepared-transaction view.
- **After a deploy, some orders are paid but not shipped.** Check that the COMMIT record is forced before messages, and that participants force PREPARED.
- **Distributed commits are slow.** Count fsyncs and round trips per commit; add group commit and the read-only optimisation; reduce participants.
- **An operator aborted an in-doubt transaction by hand.** Find whether the coordinator committed it; reconcile the heuristic damage.
- **The coordinator is a single point of failure.** Replicate its log with Raft or Paxos, as Spanner and Kafka do.

## 16. Quick revision
> **In one line:** the practice set has 6 short design questions and 6 Java problems on 2PC's rules; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-62-practice-problems.md](day-62-practice-problems.md).

- Participant: force PREPARED with the writes, keep locks, then vote YES.
- Coordinator: force COMMIT, then send; the record is the commit point.
- In doubt: wait and ask; never decide alone.
- Presumed abort: no record and not voting means ABORT.
- Keep COMMIT records until every ACK; COMMIT is idempotent.
- Group commit; 2PC costs a second fsync round and more round trips.
