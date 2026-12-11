# Day 72: Design Chain Replication with CRAQ Reads: Strong Consistency, Failover and Reads from Every Replica (how a chain of replicas gives linearizable reads and writes: writes enter at the head and are committed when the tail applies them, acknowledgements flow back up, and CRAQ lets every node answer reads by asking the tail only for keys with a write in flight; head, middle and tail failures and new tails joining, with the "sent" list that makes failover lose nothing acknowledged; 12 tests, 9 planted bugs plus two harmless-looking variants, a model check of every read on 2,000 random runs with failures and joins against linearizability; read load on a 5-node chain: plain chain replication puts 100% of reads on the tail, CRAQ about 20% per node until writes back up; and, timed, a write through 3, 5 and 8 nodes)

**Goal:**
- Design **chain replication**: N replicas in a line, writes at the **head**, reads and commits at the **tail**, so every read sees every acknowledged write (linearizability) with only N − 1 messages per write in each direction.
- Then **CRAQ** (chain replication with apportioned queries, as I know it from Terrace and Freedman's 2009 paper): every node keeps a **clean** or **dirty** version per key, answers clean reads itself, and asks the tail only which version is committed when its newest is dirty.
- Know what interviewers probe:
  - when a write is acknowledged (when the tail applies it, never earlier);
  - what each node must remember so that a failure loses nothing acknowledged (the **sent** list of forwarded, unacknowledged writes);
  - what the new head, new tail and the predecessor of a failed middle node each do;
  - why a duplicate after a failure must be **acknowledged again**;
  - what limits CRAQ (a write-heavy load makes most versions dirty, and reads go back to the tail).
- Ready for: "Design a strongly consistent replicated key-value store", "How does chain replication compare to primary-backup and Raft?", "A node in the middle dies: what does its predecessor do?", "How can reads scale past one tail?", "Why did a read return a value the system later 'lost'?".

**Run:** `java ChainLab.java` on JDK 21 (about 2 s: the tests, the 9 mutants against the tests and against 2,000 random runs each, the real design, the two harmless variants, and the read-load experiment). The timed part: `javac ChainLab.java ChainTimed.java && java ChainTimed` (about 5 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- The nodes are objects in one thread. A message waits on a FIFO link between two nodes until the program delivers it, in an order chosen by a seeded `Random`, so updates and acknowledgements interleave in many ways. A failure removes a node and drops every message to or from it. A **configuration service** (as I know it, ZooKeeper-like, the paper's "master") is assumed: it tells each node its new neighbours instantly and never errs.
- What I say about the chain replication paper (van Renesse and Schneider, 2004), CRAQ, Raft, primary-backup systems and the products that use chains is as I know it; none of them ran today.
- `ChainLab` printed the same output on 6 runs (md5 `11deff15`), and the pasted output is a 7th. Its 12 tests passed, all 9 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run:** 2 to 5 nodes, 1 to 3 keys, 30 to 250 steps. A step is a write at the head (28%), the delivery of one message on a random link (40%), a read at a random node (22%), the failure of a random node while 2 or more remain (6%), or a new node joining at the tail while fewer than 6 (4%). Then every message is delivered.
  - **The oracle** records, for every write, when it was invoked, which nodes applied it, when a tail committed it, and when the client was answered.
  - **Checked at every read** (each read is one instant): the returned version was committed by a tail; it is not older than any write to that key already acknowledged; and it is not older than an earlier read of that key. For one key with reads at single instants and writes ordered by the head's sequence numbers, those three conditions make every read linearizable.
  - **Checked at the end:** every acknowledged write was committed; a write never acknowledged was held only by nodes that failed; every node has exactly one, clean, version per key, the same as the tail's; and a read at every node passes the checks above.
- **What I simplified, on purpose:**
  - One thread, so a node handles one message at a time, and a CRAQ "ask the tail" is an instant call instead of a round trip.
  - A failed node never comes back; a returning machine joins as a new node at the tail.
  - Writes carry whole values (no read-modify-write at the head); one global sequence number orders all keys.
- **Things I changed after a run:**
  - **A stronger end check.** My first version reported 22,380 writes "lost in a failed head" without checking that. I added an oracle record of which nodes applied each write, and a check that a write never acknowledged was held only by nodes that then failed. The real design still failed 0 of 2,000. Three mutants failed many more runs (no resend: 163 → 776; resend only the newest: 103 → 658; a new tail not committing: 920 → 1,127), because they leave writes stranded on live nodes.
  - **The load experiment:** I first printed a mean write latency in "steps", but a step there includes reads, so the number mixed two things. I replaced it with the number of messages still in flight at the end, and I added a 50%-writes row, where the chain falls behind.
  - **A no-op** I had typed into `send` (an `if` with an empty body) was removed before any run that is reported.

---

## 1. Words you need today
> **In one line:** the vocabulary of chains.
>
> **Picture:** a bucket brigade: buckets go down the line, and the last person shouts "got it" back up.

- **Chain:** replicas in a fixed order, head → … → tail.
- **Head:** accepts writes, numbers them, applies them, forwards them.
- **Tail:** the last node; applying a write there **commits** it, and the tail answers the client.
- **Sent list:** at each node except the tail, the writes it has forwarded whose acknowledgement hasn't come back.
- **Ack:** a message from the tail travelling back up; at each node it marks that write committed and trims the sent list.
- **Clean / dirty (CRAQ):** a node's version of a key is clean once its ack has arrived, dirty before.
- **Version query (CRAQ):** "which version of key k is committed?", asked of the tail when a node's newest version is dirty.
- **Linearizable:** every operation appears to take effect at one instant between its call and its reply, and reads see the latest such write.
- **Configuration service:** the outside authority that detects failures and tells nodes their new neighbours.

## 2. Requirements
> **In one line:** strongly consistent reads and writes on N replicas, surviving N − 1 failures, with reads spread over the replicas.
>
> **Picture:** the bucket brigade must never claim a bucket arrived that didn't, even when people drop out.

**Functional:**
- `put(key, value)` and `get(key)` with linearizable results.
- Survive the failure of any node (head, middle, tail) while at least one remains, without losing an acknowledged write.
- Add a node (at the tail) to restore the replica count.
- CRAQ: let any node serve a read.

**Non-functional:**
- N − 1 messages per write each way; no per-write quorum or leader election.
- Reads mostly served without contacting the tail when writes are rare.
- Failover in the time the configuration service takes to notice, not a long recovery.

**Out of scope:** detecting failures (the configuration service does it), persistence and recovery of a node's disk, multi-key transactions, and partitions that the configuration service itself can't see.

## 3. Entities and responsibilities
> **In one line:** a node holds versions and a sent list; the cluster holds the order and the links; the oracle holds the truth.
>
> **Picture:** each person in the brigade, the line itself, and a referee with a stopwatch.

| Entity | Owns | Key methods |
|---|---|---|
| `Node` | versions per key (`TreeMap<seq, Ver>`), the sent list, highest seq seen, highest seq acknowledged | – |
| `Ver` | seq, write id, value, clean flag | – |
| `Cluster` | the chain order, FIFO links, the hooks the mutants override, the oracle | `write`, `deliver`, `read`, `fail`, `join`, `verify` |
| `Upd`, `Msg` | an update (key, seq, write id, value); an update or an ack on a link | – |
| `W` (oracle) | per write: key, value, seq, when it was called | – |

## 4. The flow
> **In one line:** down the chain to commit, up the chain to clean, and each failure is repaired by the node next to it.
>
> **Picture:** buckets passed down, a shout passed up, and a gap in the line closed by the two neighbours.

**A write:**
1. The head gives it the next sequence number, stores it as a dirty version, adds it to its sent list, and forwards it.
2. Each middle node does the same with a write from its predecessor; if the seq is not new, it's a duplicate (step 6).
3. The tail stores it as clean: the write is **committed**, the client is answered, and an ack goes back up.
4. Each node receiving the ack marks that version clean, deletes older versions of the key, trims its sent list up to that seq, and passes the ack up.
5. **Reads:** plain chain replication reads at the tail. CRAQ reads anywhere: if the node's newest version is clean, return it; if dirty, ask the tail for its newest seq and return that version (the node still holds it).
6. **A duplicate** (after a failure): if this node is the tail, or has already seen the ack, it sends the ack up again; otherwise its ack is still coming.

**Failures:**
- **Head fails:** its successor becomes head and numbers new writes from the highest seq it has seen + 1. Writes that never left the old head are lost, and they were never acknowledged.
- **Tail fails:** its predecessor becomes tail and **commits everything on its sent list** (answers those clients and sends acks up). Those writes may already have been committed by the old tail; committing again is harmless.
- **A middle node fails:** its predecessor **resends its whole sent list** to its new successor, which drops duplicates (re-acknowledging them as in step 6).
- **A node joins:** it copies the tail's versions, then becomes the new tail; the old tail now forwards and keeps a sent list.

## 5. APIs
> **In one line:** a client API of two calls, and node-to-node messages of two kinds.
>
> **Picture:** what the customer says to the brigade, and what the brigade says to itself.

```text
client → head      put(key, value)               → reply from the tail when committed
client → any node  get(key) → value               (plain chain: the tail only; CRAQ: any node)
node → successor   UPDATE(key, seq, writeId, value)
node → predecessor ACK(key, seq, writeId)
node → tail        VERSION?(key) → seq            (CRAQ, only when the local newest is dirty)
config → nodes     NEW_NEIGHBOURS(pred, succ), YOU_ARE_HEAD, YOU_ARE_TAIL, RESEND_TO(succ)
```

## 6. The key design decisions
> **In one line:** nine decisions; each planted bug undoes one of them.
>
> **Picture:** the brigade's rules, each written after someone got wet.

1. **Commit at the tail, reply from the tail.** Mutant "the head answers the client" fails 5 tests and 1,995 of 2,000 runs: a read at the tail right after the reply misses the write, and a write lost with the head was already acknowledged.
2. **The new tail commits its sent list.** Without it ("new tail doesn't commit what it forwarded"), writes that had reached it stay dirty forever: CRAQ reads return versions no tail committed (1,127 runs).
3. **Resend the whole sent list after a middle failure.** No resend: 776 runs; resending only the newest pending write: 658 runs. Both strand writes that reached the predecessor but not the failed node's successor.
4. **An ack cleans exactly its own version.** Marking the key's newest version clean instead ("an ack marks the key's newest version clean") lets a later, uncommitted write be served as committed: 1,130 runs.
5. **A dirty read asks the tail.** Returning the newest local version is the obvious shortcut, and it failed 1,955 runs: a read sees a write the chain may still lose.
6. **A new head continues after the highest seq it has seen,** not after the highest acknowledged: otherwise it reuses the number of a write still in flight, and nodes downstream drop the new write as a duplicate (803 runs).
7. **After a join, only the new tail commits.** An old tail that keeps committing answers clients before the new tail has the write, and a read there misses it (1,673 runs).
8. **Re-acknowledge duplicates.** An ack that died with a failed node would otherwise never come, and the predecessor keeps a dirty version forever. This is the rarest failure: 6 runs of 2,000, found by test 11.
9. **Sequence numbers from the head, applied in order on FIFO links.** Every node sees the writes in the same order, which is why "the tail's newest" is always a version every upstream node still holds.

## 7. The full program
> **In one line:** nodes, links, the oracle, tests, mutants, the model check, harmless variants and the load experiment, in one file.
>
> **Picture:** the bucket brigade, run through 2,000 chaotic afternoons with a referee checking every bucket.

```java
import java.util.*;
import java.util.function.*;

public class ChainLab {                                                         // chain replication with CRAQ reads; 12 tests, 9 mutants, a model check of every read against linearizability
    record Upd(String key, long seq, int wid, String val) {}
    record Msg(boolean ack, Upd u) {}
    static final class Ver { final long seq; final int wid; final String val; boolean clean; Ver(long s, int w, String v, boolean c) { seq = s; wid = w; val = v; clean = c; } }
    static final Ver MISSING = new Ver(-1, -1, "?", false);
    static final class Node {
        final int id; final TreeMap<String, TreeMap<Long, Ver>> store = new TreeMap<>(); final ArrayDeque<Upd> sent = new ArrayDeque<>();
        long maxSeq, acked, nextSeq = 1; boolean wasTail;
        Node(int id) { this.id = id; }
        TreeMap<Long, Ver> vs(String k) { return store.computeIfAbsent(k, x -> new TreeMap<>()); }
    }
    record W(String key, String val, long seq, int inv) {}
    static class Cluster {
        // ---- hooks the mutants and variants override ----
        long newHeadSeq(Node h) { return h.maxSeq + 1; }                        // continue after every write the new head has seen
        void resend(Node p, Node s) { for (Upd u : p.sent) send(p, s, new Msg(false, u)); }   // everything p forwarded that isn't acknowledged
        boolean commitsHere(Node x) { return x == tail(); }
        boolean replyAtHead() { return false; }
        void markOnAck(Node x, Upd u) { Ver v = x.vs(u.key()).get(u.seq()); if (v != null) v.clean = true; }   // exactly the acknowledged version
        boolean dirtyReadAsksTail() { return true; }
        boolean commitSentOnTailFailure() { return true; }
        boolean reackDuplicates() { return true; }
        boolean trimSentOnAck() { return true; }
        boolean copyOnlyClean() { return false; }
        // ---- the chain ----
        final List<Node> chain = new ArrayList<>(); final TreeMap<Long, ArrayDeque<Msg>> links = new TreeMap<>(); int nextId, nextWid, step;
        final Map<Integer, W> writes = new HashMap<>(); final Map<Integer, Set<Integer>> appliedAt = new HashMap<>(); final Map<Integer, Integer> committed = new HashMap<>(), completed = new HashMap<>();
        final Map<String, Long> maxDone = new HashMap<>(), lastRead = new HashMap<>(); String bad;
        long reads, tailQueries, resent, dups, reacks, headFails, midFails, tailFails, joins;
        Cluster init(int n) { for (int i = 0; i < n; i++) chain.add(new Node(nextId++)); return this; }
        Node head() { return chain.get(0); } Node tail() { return chain.get(chain.size() - 1); }
        Node node(int id) { for (Node x : chain) if (x.id == id) return x; return null; }
        Node pred(Node x) { int i = chain.indexOf(x); return i > 0 ? chain.get(i - 1) : null; }
        Node succ(Node x) { int i = chain.indexOf(x); return i < chain.size() - 1 ? chain.get(i + 1) : null; }
        void send(Node a, Node b, Msg m) { links.computeIfAbsent(a.id * 1000L + b.id, x -> new ArrayDeque<>()).add(m); }
        void complete(int wid) { if (completed.putIfAbsent(wid, step) == null) { W w = writes.get(wid); maxDone.merge(w.key(), w.seq(), Math::max); } }
        void apply(Node x, Upd u) {
            appliedAt.computeIfAbsent(u.wid(), z -> new TreeSet<>()).add(x.id); x.maxSeq = Math.max(x.maxSeq, u.seq()); x.vs(u.key()).put(u.seq(), new Ver(u.seq(), u.wid(), u.val(), false));
            if (commitsHere(x)) commit(x, u);
            if (x != tail()) { x.sent.add(u); send(x, succ(x), new Msg(false, u)); }
        }
        void commit(Node x, Upd u) {                                            // the tail applies a write: it is now committed and the client is answered
            Ver v = x.vs(u.key()).get(u.seq()); if (v != null) v.clean = true; x.vs(u.key()).headMap(u.seq()).clear(); x.acked = Math.max(x.acked, u.seq());
            committed.putIfAbsent(u.wid(), step); if (!replyAtHead()) complete(u.wid()); ackUp(x, u);
        }
        void ackUp(Node x, Upd u) { Node p = pred(x); if (p != null) send(x, p, new Msg(true, u)); }
        void onUpd(Node x, Upd u) {
            if (u.seq() <= x.maxSeq) {                                          // a duplicate, resent after a failure
                dups++; if (reackDuplicates() && (commitsHere(x) || u.seq() <= x.acked)) { reacks++; ackUp(x, u); }   // its ack may have died with the failed node
                return;
            }
            apply(x, u);
        }
        void onAck(Node x, Upd u) {
            markOnAck(x, u); x.vs(u.key()).headMap(u.seq()).clear(); x.acked = Math.max(x.acked, u.seq());
            if (trimSentOnAck()) while (!x.sent.isEmpty() && x.sent.peek().seq() <= u.seq()) x.sent.poll();
            ackUp(x, u);
        }
        int write(String k, String val) {
            step++; Node h = head(); int wid = ++nextWid; long seq = h.nextSeq++;
            writes.put(wid, new W(k, val, seq, step)); if (replyAtHead()) complete(wid);
            apply(h, new Upd(k, seq, wid, val)); return wid;                  // the head numbers the write and applies it without a duplicate check
        }
        boolean deliver(long link) {
            ArrayDeque<Msg> q = links.get(link); if (q == null || q.isEmpty()) return false;
            step++; Msg m = q.poll(); if (q.isEmpty()) links.remove(link); Node to = node((int) (link % 1000));
            if (m.ack()) onAck(to, m.u()); else onUpd(to, m.u()); return true;
        }
        boolean deliver(int from, int to) { return deliver(from * 1000L + to); }
        void deliverAll() { while (!links.isEmpty()) deliver(links.firstKey()); }
        void dropLinks(Node x) { links.keySet().removeIf(l -> l / 1000 == x.id || l % 1000 == x.id); }
        void fail(int id) {
            step++; Node x = node(id); Node p = pred(x), s = succ(x); chain.remove(x); dropLinks(x);
            if (p == null) { headFails++; head().nextSeq = newHeadSeq(head()); }
            else if (s == null) { tailFails++; if (commitSentOnTailFailure()) { for (Upd u : new ArrayList<>(p.sent)) commit(p, u); p.sent.clear(); } }   // the new tail commits what it had forwarded
            else { midFails++; resent += p.sent.size(); resend(p, s); }
        }
        int join() {
            step++; joins++; Node t = tail(), nw = new Node(nextId++);
            for (var e : t.store.entrySet()) for (Ver v : e.getValue().values()) if (!copyOnlyClean() || v.clean) nw.vs(e.getKey()).put(v.seq, new Ver(v.seq, v.wid, v.val, true));
            nw.maxSeq = t.maxSeq; nw.acked = t.acked; t.wasTail = true; chain.add(nw); return nw.id;
        }
        Ver rawRead(Node x, String k) {
            TreeMap<Long, Ver> vs = x.vs(k); if (vs.isEmpty()) return null; Ver nw = vs.lastEntry().getValue();
            if (nw.clean || x == tail()) return nw;
            if (!dirtyReadAsksTail()) return nw;
            tailQueries++; TreeMap<Long, Ver> tv = tail().vs(k); if (tv.isEmpty()) return null;   // a dirty version: ask the tail which version is committed
            Ver v = vs.get(tv.lastKey()); return v == null ? MISSING : v;
        }
        String read(int id, String k) {                                         // a client read at any node, checked on the spot
            step++; reads++; Ver v = rawRead(node(id), k);
            if (v == MISSING && bad == null) bad = "node " + id + " lacks the committed version of " + k;
            long seq = v == null ? 0 : v.seq;
            if (v != null && v != MISSING && !committed.containsKey(v.wid) && bad == null) bad = "node " + id + " returned " + v.val + ", which no tail had committed";
            if (seq < maxDone.getOrDefault(k, 0L) && bad == null) bad = "node " + id + " returned " + (v == null ? "nothing" : v.val) + " after a later write to " + k + " had completed";
            if (seq < lastRead.getOrDefault(k, 0L) && bad == null) bad = "node " + id + " returned an older " + k + " than an earlier read";
            lastRead.merge(k, seq, Math::max); return v == null ? "-" : v.val;
        }
        String verify() {                                                       // call after deliverAll()
            if (bad != null) return bad;
            for (int wid : completed.keySet()) if (!committed.containsKey(wid)) return "write " + writes.get(wid).val() + " was acknowledged but never committed";
            for (int wid : writes.keySet()) if (!completed.containsKey(wid)) for (int at : appliedAt.get(wid)) if (node(at) != null) return "write " + writes.get(wid).val() + " reached surviving node " + at + " but never completed";
            Node t = tail(); Set<String> keys = new TreeSet<>(); for (Node x : chain) keys.addAll(x.store.keySet());
            for (String k : keys) {
                for (Node x : chain) {
                    TreeMap<Long, Ver> a = x.vs(k), b = t.vs(k);
                    if (a.size() > 1 || a.size() == 1 && !a.lastEntry().getValue().clean) return "node " + x.id + " still has an unacknowledged version of " + k;
                    if (a.size() != b.size() || a.size() == 1 && a.lastEntry().getValue().wid != b.lastEntry().getValue().wid) return "node " + x.id + " and the tail disagree on " + k;
                }
                for (Node x : chain) { read(x.id, k); if (bad != null) return bad; }
            }
            return null;
        }
    }
    static final Map<String, Supplier<Cluster>> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static final Supplier<Cluster> REAL = Cluster::new;
    static {
        MUTANTS.put("new tail doesn't commit what it forwarded", () -> new Cluster() { boolean commitSentOnTailFailure() { return false; } });
        MUTANTS.put("no resend after a middle node fails", () -> new Cluster() { void resend(Node p, Node s) { } });
        MUTANTS.put("resend only the newest pending write", () -> new Cluster() { void resend(Node p, Node s) { if (!p.sent.isEmpty()) send(p, s, new Msg(false, p.sent.peekLast())); } });
        MUTANTS.put("an ack marks the key's newest version clean", () -> new Cluster() { void markOnAck(Node x, Upd u) { var vs = x.vs(u.key()); if (!vs.isEmpty()) vs.lastEntry().getValue().clean = true; } });
        MUTANTS.put("a dirty read returns the newest local version", () -> new Cluster() { boolean dirtyReadAsksTail() { return false; } });
        MUTANTS.put("the head answers the client", () -> new Cluster() { boolean replyAtHead() { return true; } });
        MUTANTS.put("a new head numbers from its last committed", () -> new Cluster() { long newHeadSeq(Node h) { return h.acked + 1; } });
        MUTANTS.put("an old tail keeps committing after a join", () -> new Cluster() { boolean commitsHere(Node x) { return x == tail() || x.wasTail; } });
        MUTANTS.put("a duplicate is never re-acknowledged", () -> new Cluster() { boolean reackDuplicates() { return false; } });
        HARMLESS.put("a joining tail copies only clean versions", () -> new Cluster() { boolean copyOnlyClean() { return true; } });
        HARMLESS.put("the sent list is never trimmed", () -> new Cluster() { boolean trimSentOnAck() { return false; } });
    }
    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void suite(Supplier<Cluster> f) {
        { Cluster c = f.get().init(3); c.write("k", "a"); c.deliverAll(); String v = c.read(2, "k");
          expect("1. a write reaches the tail and is read there", v.equals("a") && c.completed.size() == 1 && c.verify() == null, v); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.deliverAll(); int b = c.write("k", "b"); String v = c.read(2, "k");
          expect("2. the tail doesn't show a write still on its way", v.equals("a") && !c.completed.containsKey(b) && c.bad == null, v + " " + c.bad); }
        { Cluster c = f.get().init(3); int a = c.write("k", "a"); c.deliver(0, 1); boolean early = c.completed.containsKey(a); c.deliver(1, 2);
          expect("3. a write completes when the tail applies it, not before", !early && c.completed.containsKey(a), early + " " + c.completed); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.deliverAll(); String v = c.read(0, "k");
          expect("4. a clean read at the head needs no tail query", v.equals("a") && c.tailQueries == 0, v + " q=" + c.tailQueries); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.write("k", "b"); c.deliver(0, 1); c.deliver(0, 1); c.deliver(1, 2); c.deliver(2, 1); String v = c.read(1, "k");
          expect("5. a dirty read returns the committed version", v.equals("a") && c.bad == null, v + " " + c.bad); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.deliverAll(); c.write("k", "b"); c.deliver(0, 1); c.deliver(1, 2); String v1 = c.read(0, "k"); long q = c.tailQueries; c.deliverAll(); String v2 = c.read(0, "k");
          expect("6. after the ack the head serves the new value itself", v1.equals("b") && v2.equals("b") && c.tailQueries == q && c.bad == null, v1 + " " + v2 + " q=" + c.tailQueries + " " + c.bad); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.deliverAll(); c.write("k", "b"); c.deliver(0, 1); int lost = c.write("j", "x"); c.fail(0); c.write("k", "c"); c.deliverAll(); String bad = c.verify();
          expect("7. head failure: a write that reached the next node survives; new writes get new numbers", bad == null && !c.completed.containsKey(lost) && c.read(2, "k").equals("c") && c.completed.size() == 3, bad + " " + c.completed.size()); }
        { Cluster c = f.get().init(3); int a = c.write("k", "a"); c.deliver(0, 1); c.fail(2); boolean done = c.completed.containsKey(a); c.deliverAll(); String bad = c.verify();
          expect("8. tail failure: the new tail commits what it had forwarded", done && bad == null && c.read(0, "k").equals("a"), done + " " + bad); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.write("j", "b"); c.deliver(0, 1); c.deliver(0, 1); c.fail(1); c.deliverAll(); String bad = c.verify();
          expect("9. middle failure: the predecessor resends what it had forwarded", bad == null && c.completed.size() == 2, bad + " " + c.completed.size()); }
        { Cluster c = f.get().init(2); c.write("k", "a"); c.deliverAll(); int n = c.join(); String v = c.read(n, "k"); int b = c.write("k", "b"); c.deliver(0, 1); boolean early = c.completed.containsKey(b); c.deliverAll(); String bad = c.verify();
          expect("10. a joining tail gets the data; writes complete only when it has them", v.equals("a") && !early && bad == null && c.read(n, "k").equals("b"), v + " " + early + " " + bad); }
        { Cluster c = f.get().init(3); c.write("k", "a"); c.deliver(0, 1); c.deliver(1, 2); c.fail(1); c.deliverAll(); String bad = c.verify();
          expect("11. an ack lost with a failed node is re-sent for the duplicate", bad == null, String.valueOf(bad)); }
        { String bad = randomRun(f, 72_072, null);
          expect("12. a busy chain with failures and joins, fixed seed, every read checked", bad == null, String.valueOf(bad)); }
    }
    static Cluster last;
    static String randomRun(Supplier<Cluster> f, long seed, long[] st) {
        Random r = new Random(seed); int n = 2 + r.nextInt(4), keys = 1 + r.nextInt(3), steps = 30 + r.nextInt(221);
        Cluster c = f.get().init(n); last = c;
        for (int i = 0; i < steps && c.bad == null; i++) {
            double op = r.nextDouble(); String k = "k" + r.nextInt(keys);
            if (op < 0.28) c.write(k, "v" + (c.nextWid + 1));
            else if (op < 0.68) { if (!c.links.isEmpty()) { List<Long> ls = new ArrayList<>(c.links.keySet()); c.deliver(ls.get(r.nextInt(ls.size()))); } }
            else if (op < 0.90) c.read(c.chain.get(r.nextInt(c.chain.size())).id, k);
            else if (op < 0.96) { if (c.chain.size() > 1) c.fail(c.chain.get(r.nextInt(c.chain.size())).id); }
            else if (c.chain.size() < 6) c.join();
        }
        while (!c.links.isEmpty() && c.bad == null) { List<Long> ls = new ArrayList<>(c.links.keySet()); c.deliver(ls.get(r.nextInt(ls.size()))); }
        String bad = c.verify();
        if (st != null) { st[0] += c.writes.size(); st[1] += c.completed.size(); st[2] += c.reads; st[3] += c.tailQueries; st[4] += c.headFails; st[5] += c.midFails; st[6] += c.tailFails; st[7] += c.joins; st[8] += c.resent; st[9] += c.dups; st[10] += c.reacks; }
        return bad;
    }
    static int failsOf(Supplier<Cluster> f) { int ps = passed, fl = failed; passed = failed = 0; suite(f); int fails = failed; passed = ps; failed = fl; return fails; }
    static long[] load(double writeFrac, boolean craq, long seed) {            // one 5-node chain, 20,000 operations, up to 3 messages delivered after each
        Random r = new Random(seed); Cluster c = new Cluster().init(5); long[] served = new long[5];
        for (int i = 0; i < 20_000; i++) {
            String k = "k" + r.nextInt(100);
            if (r.nextDouble() < writeFrac) c.write(k, "v" + i);
            else { int at = craq ? r.nextInt(5) : 4; long q = c.tailQueries; c.read(at, k); served[at]++; if (c.tailQueries > q) served[4]++; }
            for (int d = 0; d < 3 && !c.links.isEmpty(); d++) c.deliver(c.links.firstKey());
        }
        return new long[] { served[0], served[1], served[2], served[3], served[4], c.reads, c.tailQueries, c.links.values().stream().mapToLong(ArrayDeque::size).sum(), 0, c.bad == null ? 0 : 1 };
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test):"); quiet = true; int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            System.out.printf("  %-46s %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED");
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-46s fails %,5d of 2,000; first: %s%n", mu.getKey(), bad, first == null ? "-" : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs (2-5 nodes, 1-3 keys, 30-250 steps: writes, message deliveries in random order, reads at any node, node failures, joins at the tail, then every message delivered):"); System.out.print(alone);
        long[] st = new long[11]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("  %-46s fails %d of 2,000%n", "real design", realBad);
        System.out.printf("  what the 2,000 runs exercised: %,d writes (%,d completed, %,d never acknowledged, each held only by nodes that then failed), %,d reads (%,d asked the tail),%n    %,d head, %,d middle and %,d tail failures, %,d joins, %,d writes resent, %,d duplicates received, %,d acks re-sent%n",
            st[0], st[1], st[0] - st[1], st[2], st[3], st[4], st[5], st[6], st[7], st[8], st[9], st[10]);
        System.out.println("variants that look like bugs but pass everything (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-46s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        System.out.println("read load on a 5-node chain, 20,000 operations on 100 keys, up to 3 messages delivered after each (share of all reads each node serves; a CRAQ tail query counts for the tail too):");
        for (double wf : new double[] { 0.01, 0.10, 0.30, 0.50 }) for (boolean craq : new boolean[] { false, true }) {
            long[] x = load(wf, craq, 72); StringBuilder b = new StringBuilder();
            for (int i = 0; i < 5; i++) b.append(String.format(" %5.1f%%", 100.0 * x[i] / x[5]));
            System.out.printf("  writes %2.0f%% %-5s nodes 0-4:%s | tail queries %5.1f%% of reads | messages still in flight at the end %,6d | reads checked: %s%n", wf * 100, craq ? "CRAQ" : "CR", b, 100.0 * x[6] / x[5], x[7], x[9] == 0 ? "all linearizable" : "VIOLATION");
        }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. a write reaches the tail and is read there
  PASS 2. the tail doesn't show a write still on its way
  PASS 3. a write completes when the tail applies it, not before
  PASS 4. a clean read at the head needs no tail query
  PASS 5. a dirty read returns the committed version
  PASS 6. after the ack the head serves the new value itself
  PASS 7. head failure: a write that reached the next node survives; new writes get new numbers
  PASS 8. tail failure: the new tail commits what it had forwarded
  PASS 9. middle failure: the predecessor resends what it had forwarded
  PASS 10. a joining tail gets the data; writes complete only when it has them
  PASS 11. an ack lost with a failed node is re-sent for the duplicate
  PASS 12. a busy chain with failures and joins, fixed seed, every read checked
  12 passed, 0 failed
mutants (each must fail at least one test):
  new tail doesn't commit what it forwarded      killed by 1 test
  no resend after a middle node fails            killed by 2 tests
  resend only the newest pending write           killed by 1 test
  an ack marks the key's newest version clean    killed by 1 test
  a dirty read returns the newest local version  killed by 1 test
  the head answers the client                    killed by 5 tests
  a new head numbers from its last committed     killed by 1 test
  an old tail keeps committing after a join      killed by 1 test
  a duplicate is never re-acknowledged           killed by 1 test
  9/9 mutants killed
random runs (2-5 nodes, 1-3 keys, 30-250 steps: writes, message deliveries in random order, reads at any node, node failures, joins at the tail, then every message delivered):
  new tail doesn't commit what it forwarded      fails 1,127 of 2,000; first: seed 1: node 3 returned v15, which no tail had committed
  no resend after a middle node fails            fails   776 of 2,000; first: seed 6: write v2 reached surviving node 0 but never completed
  resend only the newest pending write           fails   658 of 2,000; first: seed 6: write v2 reached surviving node 0 but never completed
  an ack marks the key's newest version clean    fails 1,130 of 2,000; first: seed 2: node 0 returned v16, which no tail had committed
  a dirty read returns the newest local version  fails 1,955 of 2,000; first: seed 1: node 0 returned v2, which no tail had committed
  the head answers the client                    fails 1,995 of 2,000; first: seed 1: node 0 returned v1 after a later write to k1 had completed
  a new head numbers from its last committed     fails   803 of 2,000; first: seed 4: node 3 returned v22, which no tail had committed
  an old tail keeps committing after a join      fails 1,673 of 2,000; first: seed 4: node 7 returned nothing after a later write to k0 had completed
  a duplicate is never re-acknowledged           fails     6 of 2,000; first: seed 51: node 5 still has an unacknowledged version of k1
  real design                                    fails 0 of 2,000
  what the 2,000 runs exercised: 77,749 writes (55,369 completed, 22,380 never acknowledged, each held only by nodes that then failed), 72,397 reads (21,818 asked the tail),
    4,141 head, 4,895 middle and 3,989 tail failures, 10,252 joins, 30,720 writes resent, 4,586 duplicates received, 3,336 acks re-sent
variants that look like bugs but pass everything (so not counted as mutants):
  a joining tail copies only clean versions      0 failing tests, fails 0 of 2,000
  the sent list is never trimmed                 0 failing tests, fails 0 of 2,000
read load on a 5-node chain, 20,000 operations on 100 keys, up to 3 messages delivered after each (share of all reads each node serves; a CRAQ tail query counts for the tail too):
  writes  1% CR    nodes 0-4:   0.0%   0.0%   0.0%   0.0% 100.0% | tail queries   0.0% of reads | messages still in flight at the end      0 | reads checked: all linearizable
  writes  1% CRAQ  nodes 0-4:  19.7%  20.7%  19.7%  19.7%  20.1% | tail queries   0.0% of reads | messages still in flight at the end      0 | reads checked: all linearizable
  writes 10% CR    nodes 0-4:   0.0%   0.0%   0.0%   0.0% 100.0% | tail queries   0.0% of reads | messages still in flight at the end      0 | reads checked: all linearizable
  writes 10% CRAQ  nodes 0-4:  19.8%  20.6%  20.1%  19.8%  19.8% | tail queries   0.1% of reads | messages still in flight at the end      0 | reads checked: all linearizable
  writes 30% CR    nodes 0-4:   0.0%   0.0%   0.0%   0.0% 100.0% | tail queries   0.0% of reads | messages still in flight at the end      4 | reads checked: all linearizable
  writes 30% CRAQ  nodes 0-4:  19.4%  20.6%  20.1%  19.6%  22.2% | tail queries   1.9% of reads | messages still in flight at the end      5 | reads checked: all linearizable
  writes 50% CR    nodes 0-4:   0.0%   0.0%   0.0%   0.0% 100.0% | tail queries   0.0% of reads | messages still in flight at the end  4,865 | reads checked: all linearizable
  writes 50% CRAQ  nodes 0-4:  20.1%  20.4%  20.1%  19.7%  97.7% | tail queries  77.9% of reads | messages still in flight at the end  4,764 | reads checked: all linearizable
```

What it shows:
- **Every mutant is caught by a test and by the random runs.** The counts differ a lot. "A duplicate is never re-acknowledged" needs a middle failure exactly while an ack is between the dead node and its predecessor, and then a resend: 6 of 2,000 runs, so a focused test (11) matters more than the random search.
- **The workload is harsh on purpose:** 4,141 head, 4,895 middle and 3,989 tail failures and 10,252 joins over 2,000 runs, with messages delivered in random order. 22,380 of 77,749 writes were never acknowledged; every one of them was held only by nodes that failed, which is allowed: the client got no reply and must retry.
- **Failover machinery was used:** 30,720 writes resent after middle failures, 4,586 duplicates received, 3,336 acks re-sent for them.
- **CRAQ read load:** with 1% or 10% writes, each of the 5 nodes served about 20% of reads, and 0.0% or 0.1% needed a tail query. At 30% writes, 1.9% did, and the tail served 22.2%. At 50% writes, the 3 deliveries per operation couldn't keep up (4,764 messages were still in flight at the end), most newest versions were dirty, 77.9% of reads asked the tail, and the tail's share rose to 97.7%: no better than plain chain replication, where the tail serves 100% at every write rate.
- **Both harmless variants passed everything:** a joining tail copying only clean versions (the tail has nothing dirty to copy), and never trimming the sent list (only memory and resend work grow; duplicates are dropped).

## 8. How the built-in pieces work inside
> **In one line:** a few JDK collections carry the chain, and their costs are the costs in section 10.
>
> **Picture:** the buckets, the line on the ground, and the referee's clipboard.

- **`TreeMap<Long, Ver>` per key:** versions in seq order. `lastEntry()` is the newest (O(log v)); `headMap(seq).clear()` deletes every older version once an ack arrives; `get(tailSeq)` finds the committed version for a dirty read.
- **`ArrayDeque<Upd>` as the sent list:** writes are appended in seq order, and acks arrive in seq order, so trimming is `poll()` from the front while `seq ≤ acked`.
- **`TreeMap<Long, ArrayDeque<Msg>>` for links,** keyed by `from × 1000 + to`: each link is FIFO, like a TCP connection, and the sorted keys make random choices among links reproducible.
- **`record Upd`, `record Msg`, `record W`:** immutable messages and oracle entries with `equals` for free.
- **`Supplier<Cluster>` and anonymous subclasses:** each mutant overrides one hook, so each planted bug is a one-line change.
- **`HashMap`s in the oracle** (`committed`, `completed`, `appliedAt`, `maxDone`, `lastRead`) are the referee's notes; a real node has none of them.

## 9. Dry run of two tests
> **In one line:** trace the two tests that catch the two subtlest bugs.
>
> **Picture:** two buckets, step by step.

**Test 5: a dirty read returns the committed version (chain 0 → 1 → 2, key k).**

| Step | Node 0 | Node 1 | Node 2 (tail) | Why |
|---|---|---|---|---|
| write a, write b at the head | a(1) dirty, b(2) dirty | – | – | the head numbers them 1 and 2 |
| deliver 0→1 twice | | a(1), b(2) dirty | – | node 1 forwards both |
| deliver 1→2 once | | | a(1) clean | a is committed; ack(a) goes to node 1 |
| deliver the ack 2→1 | | a(1) clean, b(2) dirty | | only a is acknowledged |
| read k at node 1 | | newest is b(2), dirty → ask the tail: seq 1 | | returns **a** |

With "an ack marks the key's newest version clean", the ack for a marks b(2) clean, and node 1 returns b. The tail hasn't applied b, so if node 1 and the head failed now, b would be gone after a client had read it.

**Test 11: an ack lost with a failed node (chain 0 → 1 → 2).**

| Step | Node 0 | Node 1 | Node 2 (tail) | Why |
|---|---|---|---|---|
| write a; deliver 0→1; deliver 1→2 | a(1) dirty, sent [a] | a(1) dirty, sent [a] | a(1) clean, committed | ack(a) is on the link 2→1 |
| node 1 fails | | gone, with the ack | | links to and from node 1 dropped |
| node 0 resends its sent list to node 2 | | | a(1) is a duplicate (1 ≤ seq seen) | it is the tail: send ack(a) again |
| deliver the ack 2→0 | a(1) clean, sent [] | | | the chain is clean |

Without the re-ack, node 0 keeps a dirty and its sent list never shrinks; every CRAQ read of k at node 0 asks the tail forever, and the end check reports "node 0 still has an unacknowledged version".

## 10. Concurrency and time: the cost of a chain, timed
> **In one line:** in one process a write through the chain costs a few microseconds, growing with the nodes; on a network it costs N − 1 hops down and N − 1 back.
>
> **Picture:** how long a bucket takes to go down the line and the shout to come back.

```java
public class ChainTimed {                                                       // in-process timings of the ChainLab chain: a write through every node and back, and CRAQ reads clean and dirty
    public static void main(String[] a) {
        StringBuilder out = new StringBuilder();
        for (int round = 0; round < 2; round++) {
            out.setLength(0);
            for (int n : new int[] { 3, 5, 8 }) {
                ChainLab.Cluster c = new ChainLab.Cluster().init(n); int ops = 200_000; long sink = 0;
                long t0 = System.nanoTime();
                for (int i = 0; i < ops; i++) { c.write("k" + (i & 1023), "v"); c.deliverAll(); }   // forward n - 1 hops, commit, ack n - 1 hops
                double w = (System.nanoTime() - t0) / (double) ops;
                t0 = System.nanoTime(); for (int i = 0; i < ops; i++) sink += c.read(i % n, "k" + (i & 1023)).length();
                double clean = (System.nanoTime() - t0) / (double) ops;
                for (int i = 0; i < 1024; i++) { c.write("k" + i, "w"); for (int h = 0; h < n - 1; h++) c.deliver(c.chain.get(h).id, c.chain.get(h + 1).id); }   // every key dirty upstream, committed at the tail
                long q0 = c.tailQueries; t0 = System.nanoTime(); for (int i = 0; i < ops; i++) sink += c.read(c.head().id, "k" + (i & 1023)).length();
                double dirty = (System.nanoTime() - t0) / (double) ops;
                out.append(String.format("%d nodes: write through the chain and back %6.0f ns; clean read %4.0f ns; dirty read with a tail query %4.0f ns (%,d tail queries); reads checked: %s%n",
                    n, w, clean, dirty, c.tailQueries - q0, c.bad == null && sink > 0 ? "all linearizable" : "VIOLATION"));
            }
        }
        System.out.print(out);
    }
}
```

Real output (JDK 21):

```text
3 nodes: write through the chain and back   2406 ns; clean read  198 ns; dirty read with a tail query  261 ns (200,000 tail queries); reads checked: all linearizable
5 nodes: write through the chain and back   2766 ns; clean read  191 ns; dirty read with a tail query  203 ns (200,000 tail queries); reads checked: all linearizable
8 nodes: write through the chain and back   3862 ns; clean read  143 ns; dirty read with a tail query  229 ns (200,000 tail queries); reads checked: all linearizable
```

- **The setup:** 1,024 keys; 200,000 writes, each delivered all the way to the tail and its ack all the way back before the next; 200,000 clean reads spread over the nodes; then every key made dirty upstream (committed at the tail, ack not yet delivered) and 200,000 reads at the head. Over 7 runs (the 6 below and the pasted one):
  - **A write through the chain and back:** 2134–2506, 2406–3183 and 3490–4034 ns at 3, 5 and 8 nodes. The 8-node chain was the slowest in every run: each write is 2 × (N − 1) messages.
  - **A clean read:** 198–227, 177–210 and 135–245 ns. **A dirty read with a tail query:** 255–281, 189–249 and 203–321 ns.
- **What this can't show:** in one process, "asking the tail" is a method call, so a dirty read differed from a clean one at the same chain length by −42 to +125 ns per run. At 3 nodes it was slower in every run; at 5 and 8 nodes the ranges overlap. On a network a dirty read pays a round trip to the tail, and the tail's load is what limits CRAQ (section 7's 50% row). These times also include the oracle's bookkeeping on every operation.
- **Latency on a network:** a write needs N − 1 hops to commit, so a chain's write latency grows with its length, unlike primary-backup or Raft, where the leader sends to all followers in parallel. Its advantage is throughput: each node sends each write once, so no single node's network is split N ways.
- **Concurrency inside a node:** a real node handles messages from two neighbours and clients at once. Updates must be applied in seq order (FIFO links and a single thread per chain, or a lock per key), and a CRAQ read must not see a version between "stored" and "added to the sent list".

## 11. Extensibility: likely follow-ups
> **In one line:** many chains for scale, a configuration service for safety, and a few CRAQ refinements.
>
> **Picture:** more brigades, a foreman, and better shouting.

- **Many chains:** shard keys with consistent hashing (Day 49) and run one chain per shard, with each server in several chains, as head of some and tail of others, so load spreads.
- **The configuration service:** a Paxos or Raft group (Day 61), as I know it ZooKeeper in CRAQ's implementation, decides membership. Nodes must reject messages from a configuration they've left (an epoch number on every message), or a slow "dead" node can still act.
- **Rejoining nodes:** a node that comes back with an old disk joins at the tail and copies from the old tail; it can copy in the background and serve once caught up.
- **CRAQ's eventual reads:** a client may ask for the newest local version, dirty or not, with a staleness bound, when it doesn't need linearizability.
- **Multi-key operations:** the head can apply a mini-transaction across keys in one chain atomically, because it orders everything; across chains you need a commit protocol (Day 62).
- **Write throughput:** pipeline writes (don't wait for one to commit before forwarding the next), which the sent list already supports.

## 12. Common mistakes
> **In one line:** the errors that make a chain lose or invent data.
>
> **Picture:** the brigade's incident log.

1. **Replying from the head.** The write isn't safe until the tail has it.
2. **Forgetting the sent list,** or trimming it before the ack arrives: a middle failure then strands writes.
3. **Resending only part of the sent list** (the newest): earlier writes for other keys are lost downstream.
4. **A new tail that doesn't commit what it had forwarded:** dirty forever.
5. **Marking the newest version clean on any ack:** serves uncommitted data.
6. **Serving a dirty version in CRAQ** without asking the tail.
7. **A new head numbering from the last acknowledged write:** reuses sequence numbers still in flight.
8. **An old tail still committing after a join.**
9. **Dropping duplicates silently:** the predecessor never hears the ack.
10. **Letting the configuration service be one machine:** it becomes the single point of failure the chain was meant to remove.

## 13. Every-corner checklist
> **In one line:** what a complete answer covers.
>
> **Picture:** the foreman's clipboard.

- [ ] Writes at the head with sequence numbers; FIFO links.
- [ ] Commit and reply at the tail; acks flow back.
- [ ] Sent lists; trimming on ack.
- [ ] Head, middle and tail failure handling; a join at the tail.
- [ ] Duplicates dropped, and re-acknowledged when already committed.
- [ ] CRAQ: clean reads local, dirty reads ask the tail; old versions deleted on ack.
- [ ] Linearizability argument: every read returns a committed version not older than any acknowledged write.
- [ ] Configuration service: replicated, with epochs.
- [ ] Latency (N − 1 hops) against throughput; sharding into many chains.
- [ ] What happens under a write-heavy load (CRAQ falls back to the tail).

## 14. Interview questions with answers
> **In one line:** short answers backed by today's runs.
>
> **Picture:** the foreman's interview card.

1. **Why are reads at the tail linearizable?** The tail only holds committed writes, and a write is acknowledged only after the tail applies it, so a read there sees every acknowledged write.
2. **How does CRAQ serve reads anywhere?** Clean versions are committed; for a dirty one, ask the tail which version is committed and return it. At 1–10% writes each of 5 nodes served about 20% of reads and under 0.2% asked the tail.
3. **When does CRAQ stop helping?** When most versions are dirty: at 50% writes here 77.9% of reads asked the tail.
4. **What happens when the tail fails?** Its predecessor becomes the tail and commits everything on its sent list.
5. **And a middle node?** Its predecessor resends its sent list to the new successor, which drops duplicates and re-acknowledges the committed ones.
6. **And the head?** The successor becomes head, numbering from the highest seq it has seen; writes that never left the old head were never acknowledged.
7. **Chain replication against Raft?** Raft needs a majority for every write and elects leaders itself; a chain needs all N nodes for a write but tolerates N − 1 failures, and relies on an outside configuration service (which is itself usually Raft or Paxos).
8. **Why is a write slower in a chain?** N − 1 sequential hops to commit; 8 nodes was the slowest here in every run.
9. **What does a node keep per key in CRAQ?** The newest clean version and any newer dirty ones; older versions are deleted when an ack arrives.
10. **How do you scale it?** Many chains over sharded keys, each server in several chains.

## 15. Scenario-based questions
> **In one line:** symptoms, causes and fixes.
>
> **Picture:** calls to the foreman.

1. **After a middle node died, some keys never update on the tail.** The predecessor didn't resend its sent list (or only part of it).
2. **A client read a value that disappeared after a failover.** Something served an uncommitted version: a dirty read without a tail query, or an ack that cleaned the wrong version.
3. **One node's reads always go to the tail, long after a failure.** A duplicate was dropped without a re-ack; the node's version stays dirty. Re-acknowledge duplicates, or have the tail periodically re-send its committed seq.
4. **Read latency spikes during a write burst.** Dirty versions send CRAQ reads to the tail; scale out with more chains, or allow bounded-staleness reads for clients that can.
5. **Writes got slower after adding replicas.** Chain length adds hops; keep chains at 3 and add chains instead.
6. **Two nodes both think they're the tail after a network blip.** The configuration service must fence old configurations with epochs, and nodes must reject stale ones.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** a bucket, a line and a shout.

- **Practice:** [Day 72 practice problems](day-72-practice-problems.md): 6 change requests with model answers, and 6 Java problems (a write's journey through the chain, CRAQ reads, tail failure, middle failure and resend, head failure and numbering, and a joining tail).
- Writes at the head, commit and reply at the tail, acks back up.
- Every node keeps a sent list until the ack; failures are repaired by resending or committing it.
- CRAQ: clean → local; dirty → ask the tail; old versions dropped on ack.
- Duplicates: drop, but re-ack if committed.
- A chain's length costs latency, not consistency; scale with many short chains.
