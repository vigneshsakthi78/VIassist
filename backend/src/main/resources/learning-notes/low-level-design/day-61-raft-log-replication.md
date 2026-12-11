# Day 61: Design Raft Log Replication (terms, elections with the up-to-date rule, AppendEntries with its consistency check, commit by majority only for the leader's own term, what must survive a crash, a chaos model on 2,000 random runs with 17,081 crashes and 11,969 partitions checking the safety properties throughout, 9 mutants, and 5 real nodes fsyncing their logs, timed)

**Goal:**
- Design the core of a Raft node as in an LLD round: its persistent and volatile state, the two RPCs (RequestVote and AppendEntries) and their exact rules, how the leader tracks each follower, when an entry is committed, and what a node must keep across a crash.
- Know what interviewers probe: why a vote needs the **up-to-date check**, why **votedFor** must be written to disk, how the **prevIndex/prevTerm check** repairs a follower's divergent log, why a stale AppendEntries must **not truncate**, why a leader may not commit an **older term's entry** by counting replicas (Figure 8 of the Raft paper), why a follower commits only up to the **last entry the message verified**, and why batching is what makes it fast.
- Ready for: "Implement Raft's log replication", "What happens if two nodes start an election at once?", "Why can't the new leader just count replicas?", "A follower has entries the leader doesn't. What happens?", "What does Raft write to disk, and when?", "How do etcd or Consul get thousands of writes a second through it?".

**Run:** `java Raft.java` on JDK 21 (about 15 s; most of it is the 20,000 random runs). The timed part: `java RaftBatch.java` (a few seconds; its numbers change every run, and it writes and deletes small files in the temp directory).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. `Raft`'s network is a list of messages in memory, delivered after a seeded random delay, in random order, sometimes dropped or duplicated; a crash is a method call that keeps the persistent fields and resets the rest. What I say about the Raft paper, etcd, Consul and other systems is as I know them; none of them was run today.
- `Raft` printed the same output on 6 runs (md5 `37c6ef19`), and the pasted output is a 7th. Its 12 tests passed, all 9 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs. Each run has 5 nodes and 600 steps of chaos (10% of messages dropped, 5% duplicated, 10% delayed by up to 30 more steps, random crashes, restarts and partitions, and commands to whichever node thinks it is leader), then 600 calm steps with everyone restarted and connected, in which one last command must commit everywhere.
- Throughout every run the model checks Raft's safety properties: at most one leader per term (**election safety**); every new leader holds every entry anyone has applied (**leader completeness**); no two nodes apply different entries at one index (**state machine safety**); and, every 10 steps, any two logs with the same term at an index are identical up to it (**log matching**). At the end all 5 nodes must have applied the same commands, including the last one.
- `RaftBatch` uses real threads, real files and real `fsync`; its ranges come from 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** commands are strings and the state machine is the list of applied commands. There's no snapshotting, no membership change and no client deduplication (section 11). On a failed AppendEntries the leader backs off one entry at a time. "Disk" is the node's own fields: `term`, `votedFor` and `log` survive a crash; `role`, `commit`, `applied` and the state machine don't.
- **Things I changed after a run:**
  - My first test 10 (grants from an earlier election don't count) failed on the real design: I had written the condition backwards (`!countStaleVotes`). I fixed it and made the rule a hook like the other eight.
  - My first planted bug "commit to lastIndex" (a follower commits up to its last entry instead of the last entry the message verified) was never caught by 2,000 random runs. That turned out to be because the leader always sent its whole suffix, so `leaderCommit` was never above the last new entry and the bug changed nothing. Real implementations cap entries per message, so I added a cap of 4. After that, the random runs caught it 24 times and test 9 kills it.
  - My first chaos (1% crash a step, delays of up to 4 steps) caught "vote not persisted", "count stale votes" and "commit old terms" in 0 of 2,000 runs. I doubled the crash rate and made 10% of messages up to 30 steps late (beyond an election timeout of 10–19 steps). "count stale votes" then failed 2 runs and "commit to lastIndex" 8 (it had been 24); the other two stayed at 0. Those two are killed only by tests 5 and 8, which build the exact sequence.
  - My first `RaftBatch` stopped its threads with `interrupt()` while they were inside `force`, which closes the channel and printed exceptions (the numbers were right). It now treats that exception as the end of the row. I didn't use that first run in the ranges.
  - To name which tests kill each mutant (section 6), I ran a throwaway copy of `Raft` once with every failing test printed; that copy was deleted.
- **What the runs showed:**
  - **The 2,000 runs exercised the hard cases:** 87,345 elections (most failed, as split votes and partitions do) electing 9,082 leaders, 17,081 crashes and restarts, 11,969 partitions, 453,244 AppendEntries refused by the consistency check and 2,073 conflicting entries dropped from followers.
  - **Accepted isn't committed:** leaders accepted 216,573 commands; 202,285 of them ended in every node's state machine (the final logs hold 204,285 entries, including the 2,000 last commands). The other 14,288 (6.6%) were accepted by a leader that crashed or was cut off before a majority stored them, which is why a client must wait for the commit.
  - **Most rules are caught by chaos, two only by a test:** ignoring logs in a vote failed 1,433 runs, a second vote in a term 1,151, always truncating 630, skipping the prevTerm check 367, accepting a stale leader 91; forgetting `votedFor` and committing an older term's entry never showed up in 2,000 random runs.
  - **Batching is the throughput:** with 64 waiting clients and 5 nodes fsyncing, one entry per message and fsync gave 5,720–8,114 commits a second; up to 8, 34,093–51,651; up to 64, 45,271–84,145; up to 512, 60,048–92,658, because the leader took only what was waiting (12.8–21.4 entries per fsync on average).
- Builds on low-level design [Day 52](day-52-write-ahead-log.md) (a node's log is a WAL), [Day 50](day-50-lease-lock-with-fencing-tokens.md) (terms are fencing tokens) and system design [Day 38](../system-design/day-38-distributed-lock-leader-election.md) and [Day 24](../system-design/day-24-distributed-key-value-store.md), where consensus appeared as a box.

---

## 1. Words you need today
> **In one line:** the vocabulary of the Raft paper, with the variable names used in the code.
>
> **Picture:** a club that elects a secretary each term; only the secretary writes in the minute book, and members copy it.

- **Term (`term`):** a number that only grows; each term has at most one leader. Every message carries the sender's term; a node that sees a larger term adopts it and becomes a follower.
- **Roles:** follower (passive), candidate (asking for votes), leader (accepts commands and replicates them).
- **Log (`log`):** entries `term:command`, indexed from 1. `lastIndex` and `termAt(i)`; index 0 has term 0.
- **RequestVote:** `term, lastIndex, lastTerm`. **AppendEntries:** `term, prevIndex, prevTerm, entries, leaderCommit`; with no entries it is a heartbeat.
- **Up-to-date:** log A is at least as up to date as B if A's last term is higher, or equal with A at least as long.
- **`nextIndex[p]`:** the next entry the leader will send p. **`matchIndex[p]`:** the highest index known to be on p.
- **Committed (`commit`):** stored on a majority, under the rule of section 6. **Applied (`applied`):** executed by the state machine; always ≤ commit.
- **Persistent state:** `term`, `votedFor`, `log`, written to disk before answering any message (here: kept across `crash()`).

## 2. Requirements
> **In one line:** a replicated log that never loses or reorders a committed entry while a majority is up.
>
> **Picture:** the minute book's rules.

**Functional:**
- A client sends a command to the leader; the leader appends it and replies once it is committed; every node applies committed entries in index order.
- Elect a new leader when the old one fails, within a few election timeouts.
- Repair a follower whose log is behind or has entries no one committed.

**Non-functional (the safety properties the model checks):**
- Election safety, leader completeness, state machine safety, log matching (the "How this was verified" section).
- Any failure of a minority of nodes, message loss, duplication, delay and reordering is tolerated; with no majority, nothing commits but nothing wrong happens either.
- Throughput: thousands of commits a second with batching (section 10).

## 3. Entities and responsibilities
> **In one line:** a node, its messages, a cluster that delivers them, and the checker.
>
> **Picture:** the members, the post, and the auditor.

| Class | Responsibility |
|---|---|
| `Entry(term, cmd)` | one log entry |
| `Vote`, `VoteResp`, `Append`, `AppendResp` | the two RPCs and their replies, each with the sender's term |
| `Node` | persistent state, volatile state, `receive`, `tick`, `propose`, `startElection`, `advanceCommit`, `apply`, `crash`, `restart`; nine hooks the mutants override |
| `Cluster` | the network (delay, loss, duplication, partitions), the clock, and the safety checks: `onLeader`, `onApply`, `checkLogMatching` |
| `Factory` | builds a node, so a mutant can replace one rule |

## 4. The flow of an election and of a command
> **In one line:** a timeout starts an election; a majority of votes makes a leader; the leader's AppendEntries both repairs logs and carries commands.
>
> **Picture:** the secretary is elected, then reads out each new minute and waits for most members to copy it.

1. A follower hears nothing for its election timeout (10–19 ticks here, random so that candidates rarely collide). It increments `term`, votes for itself and sends RequestVote.
2. A node grants its vote if the term is its current term, it hasn't voted for someone else in this term, and the candidate's log is at least as up to date. Granting resets its own timeout.
3. With a majority of votes, the candidate becomes leader: `nextIndex` = its lastIndex + 1, `matchIndex` = 0, and it sends AppendEntries at once and then every 3 ticks.
4. A client's command is appended to the leader's log and sent in AppendEntries (up to 4 entries a message here).
5. The follower checks `prevIndex/prevTerm`; on a mismatch it refuses and the leader steps `nextIndex` back and retries; on a match it appends, replacing any conflicting entries, and replies with the last index it now matches.
6. The leader sets `matchIndex`, and commits the highest N held by a majority whose entry is of the leader's own term; earlier entries commit with it. Followers learn the commit index from the next AppendEntries.

## 5. APIs
> **In one line:** the node's entry points, as the code has them.
>
> **Picture:** the club's forms.

```java
boolean propose(String cmd)            // leader only: append and replicate; false elsewhere (the client tries another node)
void receive(Msg m)                    // every message; first adopts any newer term
void tick()                            // one clock tick: heartbeat (leader) or election timeout (others)
void crash(); void restart()           // keep term, votedFor, log; reset the rest
// on the leader:
void sendAppend(int p)                 // prevIndex = nextIndex[p] - 1, up to BATCH entries, leaderCommit
void advanceCommit()                   // highest N with a majority of matchIndex >= N and termAt(N) == term
```

## 6. The key design decisions
> **In one line:** each rule below is a hook; turning it off is a planted bug; the tests and the model show what breaks.
>
> **Picture:** each rule in the club's constitution, and what happened when a branch ignored it.

- **The up-to-date check on votes** (killed by test 4; the model: 1,433 failing runs). Without it, a node missing committed entries can become leader and overwrite them. It is what gives leader completeness: a committed entry is on a majority, a winner needs a majority, the two overlap, and that overlapping voter refuses anyone behind it.
- **One vote per term** (tests 3 and 5; 1,151 runs). Two votes allow two leaders in one term.
- **`votedFor` written to disk** (test 5; 0 runs). A node that votes, crashes and restarts in the same term could vote again. The model never produced that interleaving in 2,000 runs, which is a reason to write tests for rules you can't wait for chaos to find.
- **Only current-term grants count** (test 10; 2 runs). A grant delayed from an earlier election says nothing about this one.
- **The prevIndex/prevTerm check** (test 6; 367 runs). It's what makes log matching inductive: an entry is accepted only after the one before it matches, so equal terms at an index imply equal logs up to it.
- **Truncate only on a conflict** (test 7; 630 runs). A delayed AppendEntries carrying fewer entries must not remove later entries the follower already has, because they may be committed.
- **Commit only entries of the leader's term by counting** (test 8; 0 runs). In the Raft paper's Figure 8, an entry from an earlier term can be on a majority and still be overwritten by a later leader that never had it. Committing the leader's own entry first makes everything before it safe.
- **A follower commits only up to the last entry this message verified** (test 9; 8 runs). Entries beyond it may be a dead leader's uncommitted tail, not yet checked against the leader.
- **Refuse AppendEntries from an older term** (test 11; 91 runs). A deposed leader that is still sending would otherwise overwrite followers; its reply tells it the newer term, so it steps down.

## 7. The full program
> **In one line:** messages, the node with its hooks, the cluster with its checks, nine mutants, 12 tests, the chaos model and a traced repair.
>
> **Picture:** the club, its post and its auditor, built and run.

```java
import java.util.*;

public class Raft {                                                             // Raft: elections, log replication, commit; 12 tests, 8 mutants, a chaos model with safety checks
    record Entry(int term, String cmd) { public String toString() { return term + ":" + cmd; } }
    static final int FOLLOWER = 0, CANDIDATE = 1, LEADER = 2;
    static final String[] ROLE = {"follower", "candidate", "leader"};
    static final int BATCH = 4;
    static class Msg { int from, to, term; long at; }
    static final class Vote extends Msg { int lastIndex, lastTerm; }            // RequestVote
    static final class VoteResp extends Msg { boolean granted; }
    static final class Append extends Msg { int prevIndex, prevTerm, leaderCommit; List<Entry> entries; }
    static final class AppendResp extends Msg { boolean success; int match; }

    static class Node {
        final int id, n; final Cluster c;
        int term, votedFor = -1; final List<Entry> log = new ArrayList<>();     // persistent: survive a crash (log index i is log.get(i - 1))
        int role = FOLLOWER, commit, applied, timer; boolean up = true;         // volatile
        final Set<Integer> votes = new TreeSet<>(); int[] next, match; int hb; final List<String> sm = new ArrayList<>();   // sm = the commands applied, in order
        Node(int id, int n, Cluster c) { this.id = id; this.n = n; this.c = c; timer = c.timeout(); }
        // ---- hooks the mutants override ----
        boolean voteChecksUpToDate() { return true; }                           // refuse a candidate whose log is behind ours
        boolean oneVotePerTerm() { return true; }                               // at most one vote in a term
        boolean persistVote() { return true; }                                  // votedFor survives a crash
        boolean appendChecksPrev() { return true; }                             // reject if our entry at prevIndex has another term
        boolean truncateOnlyOnConflict() { return true; }                       // never drop entries a (stale) AppendEntries doesn't contradict
        boolean commitOnlyCurrentTerm() { return true; }                        // count replicas only for entries of the leader's own term
        boolean followerCommitMin() { return true; }                            // a follower commits no further than the last entry this message verified
        boolean rejectStaleLeader() { return true; }                            // ignore AppendEntries from an older term
        boolean countOnlyCurrentTermVotes() { return true; }                    // a grant from an earlier election doesn't count
        // ----
        int lastIndex() { return log.size(); }
        int termAt(int i) { return i == 0 ? 0 : log.get(i - 1).term(); }
        void stepDown(int t) { if (t > term) { term = t; votedFor = -1; } role = FOLLOWER; }
        void startElection() {
            term++; role = CANDIDATE; votedFor = id; votes.clear(); votes.add(id); timer = c.timeout(); c.stats[0]++;
            for (int p = 0; p < n; p++) if (p != id) { Vote v = new Vote(); v.lastIndex = lastIndex(); v.lastTerm = termAt(lastIndex()); c.send(this, p, v); }
            if (votes.size() > n / 2) becomeLeader();
        }
        void becomeLeader() {
            role = LEADER; next = new int[n]; match = new int[n]; Arrays.fill(next, lastIndex() + 1); match[id] = lastIndex(); hb = 0;
            c.onLeader(this); broadcast();
        }
        void broadcast() { for (int p = 0; p < n; p++) if (p != id) sendAppend(p); }
        void sendAppend(int p) {
            Append a = new Append(); a.prevIndex = next[p] - 1; a.prevTerm = termAt(a.prevIndex); a.leaderCommit = commit;
            a.entries = List.copyOf(log.subList(a.prevIndex, Math.min(log.size(), a.prevIndex + BATCH))); c.send(this, p, a);   // at most BATCH entries a message
        }
        boolean propose(String cmd) {
            if (!up || role != LEADER) return false;
            log.add(new Entry(term, cmd)); match[id] = lastIndex(); broadcast(); advanceCommit(); return true;
        }
        void tick() {
            if (!up) return;
            if (role == LEADER) { if (++hb >= 3) { hb = 0; broadcast(); } }
            else if (--timer <= 0) startElection();
        }
        void receive(Msg m) {
            if (m.term > term) stepDown(m.term);                                // any newer term: become its follower
            if (m instanceof Vote v) {
                boolean upToDate = v.lastTerm > termAt(lastIndex()) || (v.lastTerm == termAt(lastIndex()) && v.lastIndex >= lastIndex());
                boolean grant = v.term == term && (votedFor == -1 || votedFor == v.from || !oneVotePerTerm()) && (upToDate || !voteChecksUpToDate());
                if (grant) { votedFor = v.from; timer = c.timeout(); }
                VoteResp r = new VoteResp(); r.granted = grant; c.send(this, v.from, r);
            } else if (m instanceof VoteResp r) {
                if (role == CANDIDATE && r.granted && (r.term == term || !countOnlyCurrentTermVotes())) { votes.add(r.from); if (votes.size() > n / 2) becomeLeader(); }
            } else if (m instanceof Append a) {
                AppendResp r = new AppendResp();
                if (a.term < term && rejectStaleLeader()) { c.send(this, a.from, r); return; }
                if (a.term >= term) role = FOLLOWER;                            // a candidate that hears the leader of its term gives up
                timer = c.timeout();
                if (a.prevIndex > lastIndex() || (appendChecksPrev() && termAt(a.prevIndex) != a.prevTerm)) { c.stats[1]++; c.send(this, a.from, r); return; }
                if (!truncateOnlyOnConflict()) while (log.size() > a.prevIndex) log.remove(log.size() - 1);
                int idx = a.prevIndex;
                for (Entry e : a.entries) {
                    idx++;
                    if (idx <= lastIndex() && termAt(idx) != e.term()) { while (log.size() >= idx) log.remove(log.size() - 1); c.stats[2]++; }   // conflict: drop it and all after
                    if (idx > lastIndex()) log.add(e);
                }
                int lastNew = a.prevIndex + a.entries.size();
                if (a.leaderCommit > commit) commit = Math.max(commit, Math.min(a.leaderCommit, followerCommitMin() ? lastNew : lastIndex()));
                apply(); r.success = true; r.match = lastNew; c.send(this, a.from, r);
            } else if (m instanceof AppendResp r) {
                if (role != LEADER || r.term != term) return;
                if (r.success) { match[r.from] = Math.max(match[r.from], r.match); next[r.from] = Math.max(next[r.from], r.match + 1); advanceCommit(); }
                else { next[r.from] = Math.max(1, next[r.from] - 1); sendAppend(r.from); }
            }
        }
        void advanceCommit() {
            for (int N = lastIndex(); N > commit; N--) {
                int cnt = 0; for (int p = 0; p < n; p++) if (match[p] >= N) cnt++;
                if (cnt > n / 2 && (termAt(N) == term || !commitOnlyCurrentTerm())) { commit = N; break; }
            }
            apply();
        }
        void apply() { while (applied < commit) { applied++; Entry e = log.get(applied - 1); sm.add(e.cmd()); c.onApply(this, applied, e); } }
        void crash() { up = false; }
        void restart() { up = true; role = FOLLOWER; commit = 0; applied = 0; sm.clear(); votes.clear(); timer = c.timeout(); if (!persistVote()) votedFor = -1; }
    }

    interface Factory { Node make(int id, int n, Cluster c); }
    static class Cluster {
        final Node[] nodes; final Random r; final List<Msg> net = new ArrayList<>(); final boolean[] side; boolean split, timers = true;
        double drop, dup, slow; int maxDelay, slowDelay; long now; String violation;
        final Map<Integer, Integer> leaderOf = new HashMap<>(); final Map<Integer, Entry> committed = new HashMap<>(); final long[] stats = new long[9];
        // stats: elections, appends rejected by the check, conflicting entries dropped, leaders, crashes, restarts, partitions, commands proposed, dropped messages
        Cluster(int n, long seed, Factory f) { r = new Random(seed); side = new boolean[n]; nodes = new Node[n]; for (int i = 0; i < n; i++) nodes[i] = f.make(i, n, this); }
        int timeout() { return 10 + r.nextInt(10); }
        void send(Node from, int to, Msg m) {
            m.from = from.id; m.to = to; m.term = from.term;
            if (r.nextDouble() < drop) { stats[8]++; return; }
            m.at = now + 1 + (maxDelay == 0 ? 0 : r.nextInt(maxDelay + 1)) + (r.nextDouble() < slow ? r.nextInt(slowDelay + 1) : 0); net.add(m);   // a few messages are very late
            if (r.nextDouble() < dup) { Msg d = copy(m); d.at = now + 1 + r.nextInt(maxDelay + 1); net.add(d); }
        }
        static Msg copy(Msg m) {
            Msg d;
            if (m instanceof Vote v) { Vote x = new Vote(); x.lastIndex = v.lastIndex; x.lastTerm = v.lastTerm; d = x; }
            else if (m instanceof VoteResp v) { VoteResp x = new VoteResp(); x.granted = v.granted; d = x; }
            else if (m instanceof Append a) { Append x = new Append(); x.prevIndex = a.prevIndex; x.prevTerm = a.prevTerm; x.leaderCommit = a.leaderCommit; x.entries = a.entries; d = x; }
            else { AppendResp a = (AppendResp) m; AppendResp x = new AppendResp(); x.success = a.success; x.match = a.match; d = x; }
            d.from = m.from; d.to = m.to; d.term = m.term; return d;
        }
        boolean linked(int a, int b) { return !split || side[a] == side[b]; }
        void step() {
            now++; List<Msg> due = new ArrayList<>();
            for (Iterator<Msg> it = net.iterator(); it.hasNext(); ) { Msg m = it.next(); if (m.at <= now) { due.add(m); it.remove(); } }
            Collections.shuffle(due, r);
            for (Msg m : due) if (nodes[m.to].up && nodes[m.from].up && linked(m.from, m.to)) nodes[m.to].receive(m);
            if (timers) for (Node x : nodes) x.tick();
            if (now % 10 == 0) checkLogMatching();
        }
        void quiet() { boolean t = timers; timers = false; int guard = 0; while (!net.isEmpty() && guard++ < 10_000) step(); timers = t; }
        Node leader() { Node best = null; for (Node x : nodes) if (x.up && x.role == LEADER && (best == null || x.term > best.term)) best = x; return best; }
        void onLeader(Node l) {
            stats[3]++;
            Integer prev = leaderOf.putIfAbsent(l.term, l.id);
            if (prev != null && prev != l.id) fail("two leaders in term " + l.term);
            for (var e : committed.entrySet()) if (l.lastIndex() < e.getKey() || !l.log.get(e.getKey() - 1).equals(e.getValue())) fail("leader " + l.id + " of term " + l.term + " lacks committed entry " + e.getKey());
        }
        void onApply(Node x, int i, Entry e) { Entry prev = committed.putIfAbsent(i, e); if (prev != null && !prev.equals(e)) fail("node " + x.id + " applied " + e + " at " + i + ", another applied " + prev); }
        void checkLogMatching() {
            for (int a = 0; a < nodes.length; a++) for (int b = a + 1; b < nodes.length; b++) {
                Node x = nodes[a], y = nodes[b];
                for (int i = Math.min(x.lastIndex(), y.lastIndex()); i >= 1; i--) if (x.termAt(i) == y.termAt(i)) { if (!x.log.subList(0, i).equals(y.log.subList(0, i))) fail("logs of " + a + " and " + b + " share a term at " + i + " but differ before it"); break; }
            }
        }
        void fail(String s) { if (violation == null) violation = s; }
    }

    // ---- planted bugs (mutants) ----
    static final LinkedHashMap<String, Factory> MUTANTS = new LinkedHashMap<>();
    static {
        MUTANTS.put("vote ignores logs", (i, n, c) -> new Node(i, n, c) { boolean voteChecksUpToDate() { return false; } });
        MUTANTS.put("two votes a term", (i, n, c) -> new Node(i, n, c) { boolean oneVotePerTerm() { return false; } });
        MUTANTS.put("vote not persisted", (i, n, c) -> new Node(i, n, c) { boolean persistVote() { return false; } });
        MUTANTS.put("count stale votes", (i, n, c) -> new Node(i, n, c) { boolean countOnlyCurrentTermVotes() { return false; } });
        MUTANTS.put("no prevTerm check", (i, n, c) -> new Node(i, n, c) { boolean appendChecksPrev() { return false; } });
        MUTANTS.put("always truncate", (i, n, c) -> new Node(i, n, c) { boolean truncateOnlyOnConflict() { return false; } });
        MUTANTS.put("commit old terms", (i, n, c) -> new Node(i, n, c) { boolean commitOnlyCurrentTerm() { return false; } });
        MUTANTS.put("commit to lastIndex", (i, n, c) -> new Node(i, n, c) { boolean followerCommitMin() { return false; } });
        MUTANTS.put("accept stale leader", (i, n, c) -> new Node(i, n, c) { boolean rejectStaleLeader() { return false; } });
    }

    // ---- 12 tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static Cluster quietCluster(int n, Factory f) { Cluster c = new Cluster(n, 1, f); c.timers = false; return c; }
    static Msg lastFrom(Cluster c, int id) { for (int i = c.net.size() - 1; i >= 0; i--) if (c.net.get(i).from == id) return c.net.get(i); return null; }
    static void setLog(Node x, String spec) { x.log.clear(); if (!spec.isEmpty()) for (String t : spec.split(" ")) { String[] p = t.split(":"); x.log.add(new Entry(Integer.parseInt(p[0]), p[1])); } }
    static Vote vote(int from, int term, int li, int lt) { Vote v = new Vote(); v.from = from; v.term = term; v.lastIndex = li; v.lastTerm = lt; return v; }
    static Append append(int from, int term, int pi, int pt, String entries, int lc) {
        Append a = new Append(); a.from = from; a.term = term; a.prevIndex = pi; a.prevTerm = pt; a.leaderCommit = lc; List<Entry> es = new ArrayList<>();
        if (!entries.isEmpty()) for (String t : entries.split(" ")) { String[] p = t.split(":"); es.add(new Entry(Integer.parseInt(p[0]), p[1])); }
        a.entries = es; return a;
    }
    static boolean suite(Factory f) {
        int before = failed;
        { Cluster c = quietCluster(3, f); c.nodes[0].startElection(); c.quiet();
          check("1 one election in a quiet cluster: one leader, everyone in its term", c.nodes[0].role == LEADER && c.nodes[1].role == FOLLOWER && c.nodes[2].term == 1 && c.leaderOf.size() == 1); }
        { Cluster c = quietCluster(3, f); c.nodes[0].startElection(); c.quiet(); c.nodes[0].propose("x"); c.quiet(); c.nodes[0].broadcast(); c.quiet();
          check("2 a proposed command commits and is applied everywhere", c.nodes[0].commit == 1 && c.nodes[1].sm.equals(List.of("x")) && c.nodes[2].sm.equals(List.of("x"))); }
        { Cluster c = quietCluster(3, f); Node b = c.nodes[1]; b.receive(vote(0, 1, 0, 0)); boolean g1 = ((VoteResp) lastFrom(c, 1)).granted;
          b.receive(vote(2, 1, 0, 0)); boolean g2 = ((VoteResp) lastFrom(c, 1)).granted;
          check("3 one vote per term: the second candidate of term 1 is refused", g1 && !g2); }
        { Cluster c = quietCluster(3, f); Node b = c.nodes[1]; setLog(b, "1:a"); b.term = 1;
          b.receive(vote(0, 2, 0, 0)); boolean shorter = ((VoteResp) lastFrom(c, 1)).granted; b.receive(vote(2, 2, 3, 0)); boolean olderTerm = ((VoteResp) lastFrom(c, 1)).granted;
          check("4 election restriction: a shorter log, or a longer log with an older last term, gets no vote", !shorter && !olderTerm); }
        { Cluster c = quietCluster(3, f); Node b = c.nodes[1]; b.receive(vote(0, 1, 0, 0)); b.crash(); b.restart(); b.receive(vote(2, 1, 0, 0));
          check("5 the vote survives a crash: after a restart in term 1 the other candidate is refused", !((VoteResp) lastFrom(c, 1)).granted); }
        { Cluster c = quietCluster(3, f); Node a = c.nodes[0], b = c.nodes[1]; setLog(a, "1:a 2:b"); a.term = 2; setLog(b, "1:a 1:x 1:y"); b.term = 2; c.nodes[2].term = 2;
          a.startElection(); c.quiet(); boolean repaired = b.log.equals(a.log); a.propose("c"); c.quiet(); a.broadcast(); c.quiet();
          check("6 a follower's divergent tail (1:x 1:y) is found by the prevTerm check and replaced", a.role == LEADER && repaired && b.log.toString().equals("[1:a, 2:b, 3:c]") && b.sm.equals(List.of("a", "b", "c"))); }
        { Cluster c = quietCluster(3, f); Node b = c.nodes[1]; b.term = 1; setLog(b, "1:a 1:b"); b.receive(append(0, 1, 0, 0, "1:a", 0));
          check("7 a delayed AppendEntries with fewer entries doesn't drop the follower's later entry", b.log.toString().equals("[1:a, 1:b]")); }
        { Cluster c = quietCluster(3, f); Node a = c.nodes[0]; setLog(a, "2:old"); setLog(c.nodes[1], "2:old"); for (Node x : c.nodes) x.term = 3;
          a.startElection(); c.quiet(); int early = a.commit; a.propose("new"); c.quiet();
          check("8 an entry from an older term isn't committed by counting replicas; it commits with the first entry of the new term", a.role == LEADER && early == 0 && a.commit == 2 && a.sm.equals(List.of("old", "new"))); }
        { Cluster c = quietCluster(3, f); Node b = c.nodes[1]; b.term = 1; setLog(b, "1:a 1:x"); b.receive(append(0, 2, 1, 1, "", 2));
          check("9 a follower commits only up to the last entry the message verified, not its unverified tail", b.commit == 1 && b.sm.equals(List.of("a"))); }
        { Cluster c = quietCluster(5, f); Node a = c.nodes[0]; a.term = 2; a.startElection();
          for (int p = 1; p <= 2; p++) { VoteResp r = new VoteResp(); r.from = p; r.term = 2; r.granted = true; a.receive(r); }
          check("10 grants from an earlier term's election are not counted", a.role == CANDIDATE && a.votes.size() == 1); }
        { Cluster c = quietCluster(3, f); Node a = c.nodes[0], b = c.nodes[1]; a.term = 1; a.startElection(); c.quiet(); b.term = 3;
          b.receive(append(0, 2, 0, 0, "2:z", 1)); Msg resp = lastFrom(c, 1); a.receive(resp);
          check("11 AppendEntries from an older term is refused, and the old leader steps down on the reply", b.log.isEmpty() && b.sm.isEmpty() && !((AppendResp) resp).success && a.role == FOLLOWER && a.term == 3); }
        { Cluster c = quietCluster(5, f); Node a = c.nodes[0]; a.startElection(); c.quiet();
          c.split = true; c.side[0] = c.side[1] = true; a.propose("lost"); c.quiet(); int minority = a.commit;
          Node b = c.nodes[2]; b.startElection(); c.quiet(); b.propose("kept"); c.quiet();
          c.split = false; b.broadcast(); c.quiet(); b.broadcast(); c.quiet();
          boolean ok = minority == 0 && b.role == LEADER && a.role == FOLLOWER;
          for (Node x : c.nodes) ok &= x.sm.equals(List.of("kept")) && x.log.stream().noneMatch(e -> e.cmd().equals("lost"));
          check("12 a leader cut off in a minority can't commit; after healing its entry is replaced everywhere", ok); }
        return failed == before;
    }

    // ---- the model: random chaos, then a heal; safety checked throughout, convergence at the end ----
    static final long[] total = new long[9]; static long finalCommitted;
    static boolean randomRun(Factory f, long seed, boolean record) {
        Cluster c = new Cluster(5, seed, f); c.drop = 0.1; c.dup = 0.05; c.maxDelay = 4; c.slow = 0.1; c.slowDelay = 30; int cmd = 0;
        for (int t = 0; t < 600 && c.violation == null; t++) {
            double u = c.r.nextDouble();
            if (u < 0.02) { Node x = c.nodes[c.r.nextInt(5)]; if (x.up) { x.crash(); c.stats[4]++; } }
            else if (u < 0.06) { Node x = c.nodes[c.r.nextInt(5)]; if (!x.up) { x.restart(); c.stats[5]++; } }
            else if (u < 0.07) { c.split = true; for (int i = 0; i < 5; i++) c.side[i] = c.r.nextBoolean(); c.stats[6]++; }
            else if (u < 0.09) c.split = false;
            if (c.r.nextDouble() < 0.3) { List<Node> ls = new ArrayList<>(); for (Node x : c.nodes) if (x.up && x.role == LEADER) ls.add(x); if (!ls.isEmpty() && ls.get(c.r.nextInt(ls.size())).propose("c" + cmd)) { cmd++; c.stats[7]++; } }
            c.step();
        }
        c.split = false; c.drop = 0; c.dup = 0; c.slow = 0; for (Node x : c.nodes) if (!x.up) { x.restart(); c.stats[5]++; }
        boolean last = false;
        for (int t = 0; t < 600 && c.violation == null; t++) { if (t >= 200 && !last) { Node l = c.leader(); if (l != null) last = l.propose("final"); } c.step(); }
        c.checkLogMatching();
        boolean ok = c.violation == null && last;
        for (Node x : c.nodes) ok &= x.sm.equals(c.nodes[0].sm) && x.sm.contains("final");
        if (record) { for (int i = 0; i < 9; i++) total[i] += c.stats[i]; finalCommitted += c.nodes[0].sm.size(); }
        return ok;
    }

    static void demo() {
        System.out.println("traced repair (test 6): leader 0 has [1:a, 2:b] in term 2; follower 1 has [1:a, 1:x, 1:y]");
        Cluster c = quietCluster(3, Node::new); Node a = c.nodes[0], b = c.nodes[1]; setLog(a, "1:a 2:b"); a.term = 2; setLog(b, "1:a 1:x 1:y"); b.term = 2; c.nodes[2].term = 2;
        a.startElection(); int guard = 0;
        while (!c.net.isEmpty() && guard++ < 50) {
            c.now++; List<Msg> due = new ArrayList<>(c.net); c.net.clear();
            for (Msg m : due) {
                if (m.to == 1 || m.from == 1) System.out.println("  " + describe(m));
                c.nodes[m.to].receive(m);
            }
        }
        System.out.println("  follower 1 now: " + b.log + ", leader " + a.id + " term " + a.term + " (" + ROLE[a.role] + "), commit " + a.commit + " (nothing of term 3 yet)");
    }
    static String describe(Msg m) {
        String h = m.from + "->" + m.to + " term " + m.term + " ";
        if (m instanceof Vote v) return h + "RequestVote lastIndex " + v.lastIndex + " lastTerm " + v.lastTerm;
        if (m instanceof VoteResp v) return h + "vote " + (v.granted ? "granted" : "refused");
        if (m instanceof Append a) return h + "AppendEntries prev " + a.prevIndex + ":" + a.prevTerm + " entries " + a.entries + " commit " + a.leaderCommit;
        AppendResp a = (AppendResp) m; return h + (a.success ? "ok, match " + a.match : "rejected");
    }

    public static void main(String[] args) {
        System.out.println("tests on the real design:"); suite(Node::new); System.out.println("  " + passed + " passed, " + failed + " failed");
        LinkedHashMap<String, Factory> muts = MUTANTS;
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd, false)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-22s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs against the model alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Node::new, sd, true)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d elections, %,d leaders, %,d crashes, %,d restarts, %,d partitions, %,d messages dropped,%n", total[0], total[3], total[4], total[5], total[6], total[8]);
        System.out.printf("    %,d AppendEntries refused by the prevTerm check, %,d conflicting entries dropped, %,d commands accepted by a leader, %,d committed%n", total[1], total[2], total[7], finalCommitted);
        demo();
    }
}
```

Real output (JDK 21):

```text
tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  vote ignores logs: killed (1 failing test)
  two votes a term: killed (2 failing tests)
  vote not persisted: killed (1 failing test)
  count stale votes: killed (1 failing test)
  no prevTerm check: killed (1 failing test)
  always truncate: killed (1 failing test)
  commit old terms: killed (1 failing test)
  commit to lastIndex: killed (1 failing test)
  accept stale leader: killed (1 failing test)
  9/9 mutants killed
random runs against the model alone (no hand-written test):
  vote ignores logs      fails 1,433 of 2,000 random runs
  two votes a term       fails 1,151 of 2,000 random runs
  vote not persisted     fails 0 of 2,000 random runs
  count stale votes      fails 2 of 2,000 random runs
  no prevTerm check      fails 367 of 2,000 random runs
  always truncate        fails 630 of 2,000 random runs
  commit old terms       fails 0 of 2,000 random runs
  commit to lastIndex    fails 8 of 2,000 random runs
  accept stale leader    fails 91 of 2,000 random runs
  real design            fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 87,345 elections, 9,082 leaders, 17,081 crashes, 17,081 restarts, 11,969 partitions, 382,602 messages dropped,
    453,244 AppendEntries refused by the prevTerm check, 2,073 conflicting entries dropped, 216,573 commands accepted by a leader, 204,285 committed
traced repair (test 6): leader 0 has [1:a, 2:b] in term 2; follower 1 has [1:a, 1:x, 1:y]
  0->1 term 3 RequestVote lastIndex 2 lastTerm 2
  1->0 term 3 vote granted
  0->1 term 3 AppendEntries prev 2:2 entries [] commit 0
  1->0 term 3 rejected
  0->1 term 3 AppendEntries prev 1:1 entries [2:b] commit 0
  1->0 term 3 ok, match 2
  follower 1 now: [1:a, 2:b], leader 0 term 3 (leader), commit 0 (nothing of term 3 yet)
```

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real Raft systems do in the same places, as I know them.
>
> **Picture:** the real clubs this one imitates.

- **`record Entry`** gives `equals` and `hashCode` on term and command, which the safety checks compare; **sealed-style `instanceof` patterns** (`m instanceof Vote v`) dispatch the four message types.
- **`List.copyOf(log.subList(...))`** copies the entries at send time, so a later change to the leader's log can't change a message in flight.
- **`Collections.shuffle(due, r)`** with a seeded `Random` makes delivery order random but repeatable.
- **`TreeSet`** for votes and **`HashMap`** for the leader of each term and the committed entries.
- **etcd's `raft` library** (Go) is a state machine with no I/O, as here: the caller persists state, sends messages and applies entries, as I know it. **Consul** and **Nomad** use HashiCorp's `raft` library; **CockroachDB** and **TiKV** run one Raft group per range of keys.
- **Real systems add:** PreVote (a candidate checks it could win before raising the term, so a partitioned node doesn't disrupt the cluster when it returns), leader leases for reads, snapshots to cut the log, and joint consensus or one-at-a-time membership changes, as I know them.

## 9. Dry run of two tests and the traced repair
> **In one line:** the consistency check and the commit rule are easiest to see on two-entry logs.
>
> **Picture:** comparing two minute books line by line.

**Test 8 (an older term's entry isn't committed by counting):**
1. Node 0 and node 1 hold `[2:old]`; node 2 holds nothing; everyone is in term 3. Node 0 starts an election (term 4) and wins: node 1 grants because node 0's log is as up to date as its own, node 2 because its own log is empty.
2. Node 0 sends AppendEntries; node 1 already matches index 1, node 2 receives `2:old`. `matchIndex` is 1 on all three, a majority, but the entry is of term 2, not 4, so `commit` stays 0.
3. Node 0 accepts `new` as `4:new` at index 2; once a majority stores it, commit becomes 2, and `old` commits with it: the state machine is `[old, new]`.
4. With `commit old terms`, step 2 commits index 1 at once. The test fails on `early == 0`. In the paper's Figure 8 the danger is that another node with a term-3 entry at index 1 could still win an election and replace `old` after it was applied.

**Test 9 (a follower commits only what the message verified):**
1. Node 1 has `[1:a, 1:x]`; `x` was never committed (a dead leader's tail). The new leader of term 2 sends a heartbeat with prevIndex 1, prevTerm 1, no entries and leaderCommit 2 (its own index 2 is something else).
2. The check passes at index 1. The last entry this message verified is 1, so commit = min(2, 1) = 1, and node 1 applies only `a`.
3. With `commit to lastIndex`, commit = min(2, 2) = 2 and node 1 applies `x`, which the leader's next message will replace: two nodes would apply different entries at index 2.

**The traced repair in the output:** node 0 has `[1:a, 2:b]`, node 1 has `[1:a, 1:x, 1:y]`. Node 0 wins term 3 (its last term, 2, beats node 1's 1). Its first AppendEntries says prev 2:2; node 1's entry 2 is `1:x`, so it refuses. The leader steps back: prev 1:1 with `[2:b]` matches, so node 1 drops `1:x` and `1:y` (they conflict with `2:b`) and takes `2:b`. Commit stays 0, as test 8 requires: nothing of term 3 is replicated yet.

## 10. Concurrency and time: 5 nodes fsyncing, and what batching buys (timed)
> **In one line:** every committed entry must be on disk on 3 of 5 nodes, and an fsync per entry limits a cluster to thousands of commits a second; taking whatever is waiting in one fsync gives tens of thousands.
>
> **Picture:** the secretary can post one minute at a time and wait for copies, or post the whole page.

`RaftBatch` runs a leader thread and 4 follower threads, each appending to its own file and calling `force` before it acknowledges. The leader takes whatever commands are waiting (up to the batch limit), writes and fsyncs them, and sends the batch to all followers without waiting for the previous one (pipelining). A tracker marks an entry committed when 3 of the 5 nodes have it on disk. 64 client threads each send a 100-byte command and wait for its commit, 6,000 commands per row.

```java
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class RaftBatch {                                                        // timed: a leader and 4 followers, each fsyncing its own log file; commit = 3 of 5 durable
    static final int FOLLOWERS = 4, CLIENTS = 64, OPS = 6_000, ENTRY = 100;
    record Req(long submit, CompletableFuture<Void> done) {}
    record Ack(int node, long upTo) {}
    static FileChannel open(Path p) throws Exception { return FileChannel.open(p, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND); }
    static void writeAndForce(FileChannel ch, int entries) throws Exception { ByteBuffer b = ByteBuffer.allocate(entries * ENTRY); while (b.hasRemaining()) ch.write(b); ch.force(false); }

    static String run(int limit, Path dir) throws Exception {
        LinkedBlockingQueue<Req> in = new LinkedBlockingQueue<>(); LinkedBlockingQueue<Ack> acks = new LinkedBlockingQueue<>();
        List<LinkedBlockingQueue<long[]>> toF = new ArrayList<>(); for (int f = 0; f < FOLLOWERS; f++) toF.add(new LinkedBlockingQueue<>());
        ConcurrentHashMap<Long, Req> byIndex = new ConcurrentHashMap<>(); AtomicLong batches = new AtomicLong(); List<Thread> ts = new ArrayList<>();
        ts.add(new Thread(() -> {                                               // the leader: take what is waiting (up to the limit), append, fsync, send
            try (FileChannel ch = open(dir.resolve("leader-" + limit))) {
                long next = 1; List<Req> got = new ArrayList<>();
                while (true) {
                    got.clear(); got.add(in.take()); in.drainTo(got, limit - 1);
                    long first = next; for (Req r : got) byIndex.put(next++, r);
                    writeAndForce(ch, got.size()); batches.incrementAndGet();
                    acks.put(new Ack(0, next - 1)); for (var q : toF) q.put(new long[]{first, next - 1});
                }
            } catch (InterruptedException | java.nio.channels.ClosedByInterruptException e) { } catch (Exception e) { throw new RuntimeException(e); }   // interrupted at the end of a row
        }));
        for (int f = 0; f < FOLLOWERS; f++) { int id = f + 1; LinkedBlockingQueue<long[]> q = toF.get(f);
            ts.add(new Thread(() -> {                                           // a follower: append and fsync each batch, then acknowledge it
                try (FileChannel ch = open(dir.resolve("f" + id + "-" + limit))) {
                    while (true) { long[] b = q.take(); writeAndForce(ch, (int) (b[1] - b[0] + 1)); acks.put(new Ack(id, b[1])); }
                } catch (InterruptedException | java.nio.channels.ClosedByInterruptException e) { } catch (Exception e) { throw new RuntimeException(e); }   // interrupted at the end of a row
            })); }
        ts.add(new Thread(() -> {                                               // commit tracker: the 3rd highest durable index of 5 is committed
            long[] m = new long[FOLLOWERS + 1]; long commit = 0;
            try { while (true) { Ack a = acks.take(); m[a.node()] = Math.max(m[a.node()], a.upTo());
                long[] s = m.clone(); Arrays.sort(s); long c = s[FOLLOWERS + 1 - 3];
                for (long i = commit + 1; i <= c; i++) byIndex.remove(i).done().complete(null); commit = Math.max(commit, c); } }
            catch (InterruptedException e) { }
        }));
        for (Thread t : ts) { t.setDaemon(true); t.start(); }
        long[] lat = new long[OPS]; AtomicInteger issued = new AtomicInteger(); CountDownLatch end = new CountDownLatch(CLIENTS);
        long t0 = System.nanoTime();
        for (int c = 0; c < CLIENTS; c++) new Thread(() -> {                    // closed loop: each client waits for its command to commit
            try { int k; while ((k = issued.getAndIncrement()) < OPS) { Req r = new Req(System.nanoTime(), new CompletableFuture<>()); in.put(r); r.done().get(); lat[k] = System.nanoTime() - r.submit(); } }
            catch (Exception e) { throw new RuntimeException(e); } finally { end.countDown(); }
        }).start();
        end.await(); double secs = (System.nanoTime() - t0) / 1e9; for (Thread t : ts) t.interrupt(); for (Thread t : ts) t.join();
        Arrays.sort(lat);
        return String.format("batch limit %3d | %,7.0f commits/s | %,5d leader fsyncs, %5.1f entries each | p50 %6.2f ms, p99 %6.2f ms", limit, OPS / secs, batches.get(), (double) OPS / batches.get(), lat[OPS / 2] / 1e6, lat[OPS * 99 / 100] / 1e6);
    }
    public static void main(String[] a) throws Exception {
        Path dir = Files.createTempDirectory("raftbatch");
        try {
            System.out.println("-- 5 nodes on one box, each fsyncing its own file; 64 clients, each waiting for its 100-byte command to commit; 6,000 commands per row --");
            for (int lim : new int[]{1, 8, 64, 512}) System.out.println(run(lim, dir));
        } finally { try (var s = Files.list(dir)) { for (Path p : s.toList()) Files.deleteIfExists(p); } Files.deleteIfExists(dir); }
    }
}
```

Real output (JDK 21):

```text
-- 5 nodes on one box, each fsyncing its own file; 64 clients, each waiting for its 100-byte command to commit; 6,000 commands per row --
batch limit   1 |   7,298 commits/s | 6,000 leader fsyncs,   1.0 entries each | p50   8.46 ms, p99  20.06 ms
batch limit   8 |  34,093 commits/s | 1,104 leader fsyncs,   5.4 entries each | p50   1.79 ms, p99   5.24 ms
batch limit  64 |  45,271 commits/s |   963 leader fsyncs,   6.2 entries each | p50   1.45 ms, p99   2.36 ms
batch limit 512 |  92,658 commits/s |   332 leader fsyncs,  18.1 entries each | p50   0.62 ms, p99   1.93 ms
```

What 7 runs showed:
- **One entry per fsync:** 5,720–8,114 commits a second, with a median wait of 7.70–10.94 ms: 64 clients queue behind one fsync at a time on each node.
- **Up to 8 entries:** 34,093–51,651 a second (5.4–8.0 entries per fsync on average), median 1.17–1.79 ms.
- **Up to 64 and up to 512:** 45,271–84,145 and 60,048–92,658 a second, median 0.64–1.45 and 0.62–0.89 ms. The two ranges overlap: raising the limit past 64 changed little, because the leader only takes what is waiting: with 64 clients and a few batches in flight, a batch held 6.2–20.9 entries (limit 64) and 12.8–21.4 (limit 512).
- **The p99** was 12.30–36.27 ms at one entry per fsync and 1.14–3.05 ms at a limit of 512.
- **As I know it, etcd and other Raft systems** batch the same way: the leader writes many entries per fsync, sends them in one message per follower, and pipelines messages; followers' fsyncs run in parallel with the leader's. All five nodes here share one virtual disk, so a real cluster's numbers would differ.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up adds state that must also obey the safety rules.
>
> **Picture:** a bigger club with more rules.

- **Snapshots and log compaction:** the state machine is saved at an index, the log before it deleted, and a follower too far behind gets the snapshot (InstallSnapshot) instead of entries.
- **Membership changes:** add or remove one node at a time (each change is a log entry), or use joint consensus for larger changes, so two majorities never disagree.
- **Faster backoff:** a refused AppendEntries returns the conflicting term and its first index, so the leader skips a whole term at a time instead of one entry.
- **Client deduplication:** each command carries a client id and sequence number; the state machine ignores repeats, so a client that retries after a timeout (its command may have committed) doesn't apply it twice.
- **Linearizable reads:** a read goes through the log, or the leader confirms it is still leader with a round of heartbeats (ReadIndex) before answering, or relies on a lease.
- **PreVote and check-quorum:** a partitioned node asks first whether it could win; a leader that can't reach a majority steps down.

## 12. Common mistakes
> **In one line:** the Raft bugs that pass a demo.
>
> **Picture:** the club's incident book.

- Granting a vote without comparing logs, or twice in a term.
- Not persisting `term`, `votedFor` and new entries before replying.
- Truncating the follower's log on every AppendEntries.
- Committing an earlier term's entry by counting replicas.
- Setting a follower's commit to `leaderCommit` without capping it at the last verified entry.
- Accepting messages or replies from older terms (stale votes, stale AppendEntries, stale replies updating `matchIndex`).
- Replying to the client when the leader appended, not when the entry committed (6.6% of accepted commands were lost here).
- Fixed election timeouts, so candidates collide forever.

## 13. Every-corner checklist
> **In one line:** questions to answer before calling the node done.
>
> **Picture:** the auditor's list.

- [ ] What is persisted, and before which reply?
- [ ] What makes a vote valid, and can a node vote twice in a term?
- [ ] What does a follower do with a mismatching prevTerm, a conflicting entry, a stale message?
- [ ] When does the leader commit, and what about entries from earlier terms?
- [ ] How far may a follower advance its commit index?
- [ ] What does a node do on seeing a higher term in any message?
- [ ] How are entries batched, and how many fsyncs does a commit cost?
- [ ] What happens to a command whose leader dies before it commits?

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the secretary explaining the constitution.

1. **Why random election timeouts?** So that one candidate usually starts first and wins before the others time out; with fixed timeouts, split votes repeat.
2. **Why the up-to-date check?** A committed entry is on a majority; any winner needs a majority; at least one voter has the entry and refuses a candidate without it.
3. **Why can't a leader commit an old-term entry by counting?** It could still be overwritten by a leader that never had it (Figure 8); committing a current-term entry on a majority prevents such a leader from being elected.
4. **How does a follower with a different log get fixed?** The leader's prevIndex/prevTerm check fails; the leader steps back until they match; the follower drops its conflicting entries and takes the leader's.
5. **What must be on disk?** term, votedFor and the log, before replying to the message that changed them.
6. **What does a client see if the leader dies?** A timeout; it retries on the new leader, so commands need ids to be applied once.
7. **How is Raft fast?** Batching many entries per fsync and per message, and pipelining (5,720–8,114 commits a second unbatched against 60,048–92,658 here).
8. **Raft or Paxos?** The same guarantees as Multi-Paxos with one strong leader; Raft was designed to be easier to understand and implement, as I know it.

## 15. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the club's office.

- **A node rejoins after a partition and the cluster keeps electing new leaders.** It raised its term while isolated; add PreVote, so it can't disrupt a healthy leader.
- **Writes are slow and the disk is idle most of the time.** One fsync per entry; batch and pipeline.
- **A follower's disk was replaced and it restarted with an empty log but its old vote.** It must not vote in its old terms as if it had a log; treat a lost disk as a new member (remove and re-add it).
- **A client wrote twice after a timeout.** Add client ids and sequence numbers; deduplicate in the state machine.
- **The log grows without bound.** Snapshot the state machine and truncate the log; send snapshots to far-behind followers.

## 16. Quick revision
> **In one line:** the practice set has 6 short design questions and 6 Java problems on Raft's rules; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-61-practice-problems.md](day-61-practice-problems.md).

- Terms only grow; a higher term makes anyone a follower.
- One vote a term, persisted, only for an up-to-date log.
- AppendEntries: check prevIndex/prevTerm, replace only conflicts, commit ≤ the last verified entry.
- Commit = a majority holds it and it is of the leader's term.
- Persist term, vote and log before replying; reply to clients only after commit.
- Batch and pipeline for throughput.
