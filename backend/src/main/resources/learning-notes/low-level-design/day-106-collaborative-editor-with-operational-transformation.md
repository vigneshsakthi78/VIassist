# Day 106: Design the Core of a Collaborative Text Editor With Operational Transformation (several people type into the same document at once, each sees their own keystrokes instantly, and every copy ends up **identical** and **as each person meant it**: a central server puts all edits in one order, **transforms** each edit against the edits its author hadn't seen yet, and each client keeps **one edit in flight** and buffers the rest, the design used by Google Docs and ot.js)

**Goal:**
- Design the piece of a Google Docs-like editor that keeps the copies in agreement:
  - **Operations:** `insert(pos, ch)` and `delete(pos)` on a plain text, applied locally at once (no waiting for the network).
  - **Transform:** `tr(a, b)` rewrites edit a so that it can be applied after a concurrent edit b and still mean the same thing ("insert at 5" becomes "insert at 6" if b inserted a character before it). Ties (two inserts at the same place) are broken by a site id so both sides agree.
  - **TP1**, the one property a central-server design needs: applying a then `tr(b, a)` gives the same text as b then `tr(a, b)`.
  - **The server** keeps the history of edits in one order (revisions). An edit arrives with the revision its author had seen; the server transforms it against every later edit, appends it, sends an **ack** to the author and the transformed edit to everyone else.
  - **The client** has three states: synchronised, waiting for an ack (one edit in flight), and waiting with a buffer of further edits. Incoming edits are transformed against the in-flight edit and the buffer before they are applied.
- Get the edge cases right: two inserts at the same position, two deletes of the same character, an insert at the position being deleted, edits from several clients crossing on the network, a client typing many characters while its first edit is still in flight.
- Know what interviewers probe: why you can't just apply remote edits as they come, what TP1 says, why the client may have only one edit in flight, why the server needs the author's revision, OT versus CRDTs.
- Ready for: "Design Google Docs' editing core", "How do two people typing at once end up with the same text?", "What is operational transformation?", "Implement transform for insert and delete", "OT or CRDT?".

**Run:** `javac OTLab.java && java OTLab` on JDK 21 (about 4 s: a worked example, TP1 checked exhaustively, 4 random worlds of clients editing over a slow network, then 9 planted bugs each re-run). The timed part uses the lab's classes: `javac OTLab.java OTTimed.java && java OTTimed` (about 20 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The protocol (one outstanding edit, a buffer, server-side transformation against the history since the client's revision) is the one ot.js and the Jupiter system describe, as I know them; what I say about Google Docs and other products is from public talks and posts, not checked.
- `OTLab` printed the same output on 6 runs (md5 `4168bd7f`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **TP1, exhaustively:** every pair of primitive edits (insert 'A' or 'B' at any position, delete any position) from two different sites on every document of length 0 to 4 over {x, y}: 4,414 pairs.
  - **4 seeded worlds** (2, 5, 4 and 8 clients; 1,000 to 1,500 edits each, 60% inserts; network delays of 1–5, 1–30, 1–20 and 1–200 ticks, each channel in order like a TCP connection; one world where everybody types at the same spot). Every character carries a hidden id, used only by the checks. After the network goes quiet: every client's text and ids equal the server's; every delete removed the character its author meant (on every copy); the final characters are exactly those inserted minus those deleted; and every surviving character typed between two neighbours is still between them if they survive.
  - **9 planted bugs** must each break TP1 or a world check.
- **Checked by a separate program:** `xcheck.py` reads a dump of the server's applied edits, every insert's neighbours, the deleted ids and every client's final ids, and redoes the world checks in Python; it also checks TP1 for its own transform, written from the rules, on all 4,414 primitive pairs and on 20,000 random pairs of edit lists (section 7).
- **Things I changed after a run:**
  - The first run of the planted bugs crashed in the TP1 check with `StringIndexOutOfBoundsException`: a broken transform produced a position outside the text. The TP1 helper now treats an out-of-range edit as a failure, and a copy of the document counts an out-of-range edit as a bad op (clamping it so the run can continue) instead of crashing; the correct code never produces one.
  - The tie and no-op counters counted each pair twice (`tr(a, b)` and `tr(b, a)` both count); the output now halves them.

**What you'll be able to do after this:**
- Write `tr` for insert and delete from memory, with the tie rule, and check TP1 on a whiteboard example.
- Explain the client's three states and the server's loop, and why each piece is there.
- Answer "how does Google Docs merge simultaneous typing?" with the right structure in the first five minutes.

---

## 1. Words you need today
> **In one line:** every client edits its own copy; edits travel through a server that fixes one order; transformation rewrites an edit's position so it keeps its meaning after edits it didn't know about.
>
> **Picture:** two people correcting printed copies of the same letter by phone. "Cross out the 5th word" means a different word if the other person has just added a word at the start; you have to say "the 6th" to them.

| Word | Meaning |
|---|---|
| **Operation (op)** | One edit: `insert(pos, ch)`, `delete(pos)`, or `noop` (an edit that turned out to do nothing) |
| **Site** | One editor (client); its id breaks ties |
| **Concurrent edits** | Two edits made without either author having seen the other |
| **Transform `tr(a, b)`** | Edit a rewritten to apply after b: same intent, adjusted position |
| **TP1** | `apply(apply(d, a), tr(b, a)) == apply(apply(d, b), tr(a, b))`: both orders give the same text |
| **Revision** | The number of edits in the server's history; a client's edit says which revision it was made on |
| **Outstanding edit** | The one edit a client has sent and not yet seen acknowledged |
| **Buffer** | Edits made while one is outstanding, sent together after the ack |
| **Convergence** | All copies equal once nothing is in flight |
| **Intention preservation** | Each edit has the effect its author saw: a typed character stays between the characters it was typed between |

## 2. Requirements
> **In one line:** local edits apply instantly, every copy converges, and every edit keeps its meaning, whatever the network does (as long as each connection delivers in order).

**Functional:**
- A client applies its own edit at once and shows it.
- Remote edits arrive in the server's order and are applied after transformation.
- After everyone stops typing and messages drain, all copies are identical.
- An insert lands between the characters it was typed between (if they still exist); a delete removes the character its author saw; two deletes of the same character delete it once.
- Ties are deterministic: two inserts at the same position appear in the same order on every copy.

**Non-functional:**
- The server does O(k) transforms for an edit k revisions behind; the client does O(size of its pending edits) per incoming edit.
- Works over any delays, as long as each client-server connection is FIFO (one TCP or WebSocket connection).
- Deterministic and testable core: no threads, no clock; a simulated network with seeded delays.

## 3. Entities and responsibilities
> **In one line:** an op record, one transform function, a server with a history, clients with a three-state protocol, and a simulated network.

| Class | Responsibility |
|---|---|
| `Op` | A record: type (insert, delete, noop), position, character, a hidden id for the checks, site |
| `tr(a, b)` / `xform(A, B)` | Transform one op against another; transform two op lists against each other (pairwise, keeping both sides updated) |
| `Doc` | The text (`StringBuilder`) plus each character's id; applying a delete checks it removes the intended id |
| Server state | `history` (one op list per revision), its own `Doc`; transforms each incoming list against `history[rev..]` |
| `Client` | `rev`, its `Doc`, `outstanding` (sent, not acked), `buffer` (typed meanwhile) |
| Network | A priority queue of events; each channel's delivery times never go down (FIFO) |

## 4. The flow
> **In one line:** type: apply, then send or buffer. Server: transform against what the author missed, append, ack, broadcast. Client on a remote edit: transform it past the outstanding edit and the buffer, then apply.

```text
client.localEdit(op)
  apply op to my text
  if nothing outstanding: send (rev, [op]); outstanding = [op]
  else: buffer += op

server.receive(client c, rev r, ops)
  for each list h in history[r ..]: ops = transform ops against h      (the edits c hadn't seen)
  history.append(ops); apply ops to the server's text
  send ack to c; send ops to every other client

client.receiveAck()
  rev += 1; outstanding = buffer; buffer = null
  if outstanding: send (rev, outstanding)

client.receiveRemote(ops)                                             (already in server order)
  rev += 1
  (outstanding, ops) = xform(outstanding, ops)                        (both sides move past each other)
  (buffer, ops)      = xform(buffer, ops)
  apply ops to my text

tr(a, b), a after b:
  ins/ins: a.pos < b.pos, or equal and a.site < b.site -> a;  else a.pos + 1
  ins/del: a.pos <= b.pos -> a; else a.pos - 1
  del/ins: a.pos <  b.pos -> a; else a.pos + 1
  del/del: a.pos < b.pos -> a; a.pos > b.pos -> a.pos - 1; equal -> noop
```

## 5. APIs
```java
record Op(int type, int pos, char ch, int id, int site) {}
static Op tr(Op a, Op b);                                      // a, rewritten to run after b
static List<List<Op>> xform(List<Op> a, List<Op> b);           // {a', b'}: a then b' == b then a'
interface Server { void receive(int client, int rev, List<Op> ops); }
interface Client { void localEdit(Op op); void receiveAck(); void receiveRemote(List<Op> ops); }
```
- **An edit carries its base revision.** Without it the server can't know which history entries the author had already seen.
- **Acks are separate from broadcasts.** The author already applied its own edit; it must not apply it again, only move its revision on and send its buffer.
- **Lists, not single ops, on the wire.** The buffer turns many keystrokes into one message: in the "laggy" world 8,000 edits became 370 revisions.

## 6. The key design decisions
> **In one line:** one order at the server, transform instead of lock, one edit in flight per client, and a tie rule everyone shares.

1. **Why not just apply remote edits as they come?** Positions refer to the text the author saw. In the demo, Alice inserted X at 1 while Bob deleted position 1 ('b'); Bob's raw "delete 1" on Alice's copy deletes her X instead ("abc"), while the transformed "delete 2" gives "aXc" on both.
2. **Why a central server?** It gives one total order, so only TP1 is needed. Peer-to-peer OT (no server) also needs TP2 (transforming against two edits in different orders gives the same result), which is notoriously hard; several published transform functions were later shown to violate it, as I know the literature. CRDTs (LLD Day 66 for counters, registers and sets) avoid transforms by giving each character a unique, ordered id instead.
3. **The tie rule must be shared.** Two inserts at the same position: one of them must go first on every copy. The lab uses the lower site id. `TIE_NO_SITE_PRIORITY` (both shift) failed 258 TP1 pairs and left all 19 clients differing from the server.
4. **Deletes of the same character become one.** The second becomes a noop; otherwise it deletes the next character. `DELETE_DELETE_NOT_NOOP` still **converged** (every copy equal), but 1,496 characters went missing: convergence alone isn't correctness, which is why the lab also checks intent.
5. **`<=` versus `<` matters.** An insert at the position being deleted stays where it is (`ins/del: a.pos <= b.pos`); the delete of a character at or after an insert shifts right (`del/ins: a.pos < b.pos`). Swapping one of them (`INSERT_DELETE_OFF_BY_ONE`) broke 392 TP1 pairs.
6. **One edit in flight per client.** The server transforms an edit against `history[rev..]`. If a client sent a second edit before the first was acknowledged, `history[rev..]` would include its own first edit, and the server would transform the second edit against an edit it was made *after*. `CLIENT_SENDS_WITHOUT_WAITING` broke every world. The buffer keeps typing instant anyway.
7. **The client transforms both ways.** An incoming edit moves past the outstanding edit and the buffer, **and** they move past it (they will be transformed by the server against it later). Forgetting either (`CLIENT_IGNORES_PENDING`, `BUFFER_NOT_TRANSFORMED`) broke every world.
8. **The revision counts both acks and remote edits.** `ACK_NO_REV_BUMP` made the client claim an older base, so the server transformed its next edit against its own previous one.
9. **The network must keep each connection in order.** OT over a central server assumes FIFO channels; `UNORDERED_NETWORK` (each message delayed independently) broke every world although the transform code was correct.

## 7. The full program
```java
import java.util.*;

// A collaborative text editor core with operational transformation (OT), the central-server design used by Google Docs
// and ot.js: every client edits its own copy at once; a server puts all edits in one order, transforming each against the
// edits its author hadn't seen; a client keeps at most one edit in flight and buffers the rest.
public class OTLab {
    enum Bug { NONE, TIE_NO_SITE_PRIORITY, DELETE_DELETE_NOT_NOOP, INSERT_DELETE_OFF_BY_ONE, SERVER_SKIPS_TRANSFORM,
               CLIENT_SENDS_WITHOUT_WAITING, CLIENT_IGNORES_PENDING, BUFFER_NOT_TRANSFORMED, ACK_NO_REV_BUMP, UNORDERED_NETWORK }
    static Bug bug = Bug.NONE;
    static final int INS = 0, DEL = 1, NOOP = 2;
    // pos: where; ch: the inserted character; id: the inserted character's id, or for a delete the id it meant to remove
    // (used only by the checks); site: the author, which breaks ties between inserts at the same place
    record Op(int type, int pos, char ch, int id, int site) {
        Op at(int p) { return new Op(type, p, ch, id, site); }
        Op noop() { return new Op(NOOP, 0, ch, id, site); }
        public String toString() { return type == INS ? "ins(" + pos + ",'" + ch + "')" : type == DEL ? "del(" + pos + ")" : "noop"; }
    }
    static long ties, noops;

    // a transformed so that it can run after b; tr(a, b) and tr(b, a) together make TP1 hold:
    // apply(apply(d, a), tr(b, a)) == apply(apply(d, b), tr(a, b))
    static Op tr(Op a, Op b) {
        if (a.type == NOOP || b.type == NOOP) return a;
        if (a.type == INS && b.type == INS) {
            if (a.pos < b.pos) return a;
            if (a.pos > b.pos) return a.at(a.pos + 1);
            ties++;
            if (bug == Bug.TIE_NO_SITE_PRIORITY) return a.at(a.pos + 1);   // both sides shift: the two copies disagree
            return a.site < b.site ? a : a.at(a.pos + 1);                  // the lower site's character goes first
        }
        if (a.type == INS) return (bug == Bug.INSERT_DELETE_OFF_BY_ONE ? a.pos < b.pos : a.pos <= b.pos) ? a : a.at(a.pos - 1);
        if (b.type == INS) return a.pos < b.pos ? a : a.at(a.pos + 1);
        if (a.pos < b.pos) return a;
        if (a.pos > b.pos) return a.at(a.pos - 1);
        if (bug == Bug.DELETE_DELETE_NOT_NOOP) return a;                   // deletes the next character too
        noops++; return a.noop();                                          // both deleted the same character: once is enough
    }
    // transform two op lists against each other: returns {a', b'} with apply(apply(d, a), b') == apply(apply(d, b), a')
    static List<List<Op>> xform(List<Op> a, List<Op> b) {
        List<Op> aOut = new ArrayList<>(), bCur = new ArrayList<>(b);
        for (Op x : a) {
            List<Op> bNext = new ArrayList<>();
            for (Op y : bCur) { Op x2 = tr(x, y), y2 = tr(y, x); x = x2; bNext.add(y2); }
            bCur = bNext; aOut.add(x);
        }
        return List.of(aOut, bCur);
    }

    static final class Doc {                                               // the text plus each character's id, for the checks
        final StringBuilder text = new StringBuilder(); final ArrayList<Integer> ids = new ArrayList<>(); long wrongDeletes;   // also ops outside the text
        Doc(String s) { text.append(s); for (int i = 0; i < s.length(); i++) ids.add(i); }
        void apply(Op o) {
            if (o.type == INS) { int p = o.pos; if (p < 0 || p > ids.size()) { wrongDeletes++; p = Math.max(0, Math.min(p, ids.size())); } text.insert(p, o.ch); ids.add(p, o.id); }
            else if (o.type == DEL) { if (o.pos < 0 || o.pos >= ids.size()) { wrongDeletes++; return; } if (ids.get(o.pos) != o.id) wrongDeletes++; text.deleteCharAt(o.pos); ids.remove(o.pos); }
        }
        void apply(List<Op> l) { for (Op o : l) apply(o); }
    }
    static String apply(String d, Op o) {                                  // for TP1: an op outside the text gives "invalid"
        if (d.equals("invalid") || o.type != NOOP && (o.pos < 0 || o.pos > d.length() - (o.type == DEL ? 1 : 0))) return "invalid";
        if (o.type == INS) return d.substring(0, o.pos) + o.ch + d.substring(o.pos);
        if (o.type == DEL) return d.substring(0, o.pos) + d.substring(o.pos + 1);
        return d;
    }

    // ---- the protocol ----
    record Msg(int kind, int client, int rev, List<Op> ops) {}               // kind 0: client -> server, 1: server op, 2: ack
    record Ev(long time, long seq, int kind, int client, Msg msg) {}        // kind 0: local edit, 1: delivery
    static final class Client {
        final int site; final Doc doc; int rev; List<Op> outstanding, buffer; int edits; int cursor;
        Client(int site, String init) { this.site = site; doc = new Doc(init); }
    }
    record World(String name, long seed, int clients, int edits, int maxDelay, double hotspot) {}
    static final World[] WORLDS = {
        new World("pair", 10600, 2, 1500, 5, 0.3), new World("team", 10601, 5, 1500, 30, 0.3),
        new World("hotspot", 10602, 4, 1500, 20, 1.0), new World("laggy", 10603, 8, 1000, 200, 0.3) };
    static final String INIT = "the quick brown fox";
    static StringBuilder dump;

    static PriorityQueue<Ev> q; static long seqNo, now; static long[] lastDelivery; static Random net;
    static void send(int channel, int client, Msg m, int maxDelay) {
        long t = now + 1 + net.nextInt(maxDelay);
        if (bug != Bug.UNORDERED_NETWORK) { t = Math.max(t, lastDelivery[channel]); lastDelivery[channel] = t; }   // FIFO, like one TCP connection
        q.add(new Ev(t, seqNo++, 1, client, m));
    }

    // returns {replicas differing, wrong deletes, missing chars, extra chars, inserts out of place, max gap, server transforms, revisions}
    static long[] run(World w, boolean print) {
        Random r = new Random(w.seed()); net = new Random(w.seed() + 1);
        q = new PriorityQueue<>(Comparator.comparingLong(Ev::time).thenComparingLong(Ev::seq)); seqNo = 0; now = 0; ties = 0; noops = 0;
        int n = w.clients(); lastDelivery = new long[2 * n];                // channel c: client c -> server; n + c: server -> client c
        Client[] cs = new Client[n]; for (int i = 0; i < n; i++) { cs[i] = new Client(i, INIT); cs[i].cursor = INIT.length() / 2; }
        Doc server = new Doc(INIT); List<List<Op>> history = new ArrayList<>(); long serverTr = 0, maxGap = 0, clientTr = 0;
        Map<Integer, int[]> neighbours = new HashMap<>(); Set<Integer> inserted = new HashSet<>(), deleted = new HashSet<>();
        for (int i = 0; i < INIT.length(); i++) inserted.add(i);
        int nextId = INIT.length();
        for (int i = 0; i < n; i++) q.add(new Ev(1 + r.nextInt(10), seqNo++, 0, i, null));
        while (!q.isEmpty()) {
            Ev e = q.poll(); now = e.time();
            if (e.kind() == 0) {                                            // a local edit, applied at once
                Client c = cs[e.client()]; Doc d = c.doc; Op op;
                int len = d.ids.size();
                if (len == 0 || r.nextInt(100) < 60) {
                    int p = r.nextDouble() < w.hotspot() ? Math.min(len, Math.max(0, len / 2 + r.nextInt(3) - 1)) : r.nextInt(len + 1);
                    op = new Op(INS, p, (char) ('a' + r.nextInt(26)), nextId++, c.site);
                    neighbours.put(op.id(), new int[] {p > 0 ? d.ids.get(p - 1) : -1, p < len ? d.ids.get(p) : -1}); inserted.add(op.id());
                } else {
                    int p = r.nextDouble() < w.hotspot() ? Math.min(len - 1, len / 2 + r.nextInt(3) - 1) : r.nextInt(len);
                    p = Math.max(0, p); op = new Op(DEL, p, ' ', d.ids.get(p), c.site); deleted.add(op.id());
                }
                d.apply(op); List<Op> one = List.of(op);
                if (c.outstanding == null || bug == Bug.CLIENT_SENDS_WITHOUT_WAITING) {
                    if (c.outstanding == null) c.outstanding = new ArrayList<>(one); else c.outstanding.addAll(one);
                    send(e.client(), e.client(), new Msg(0, e.client(), c.rev, one), w.maxDelay());
                } else { if (c.buffer == null) c.buffer = new ArrayList<>(); c.buffer.addAll(one); }
                if (++c.edits < w.edits()) q.add(new Ev(now + 1 + r.nextInt(2 * n + 4), seqNo++, 0, e.client(), null));
            } else {
                Msg m = e.msg();
                if (m.kind() == 0) {                                        // the server: transform against what the author hadn't seen
                    List<Op> ops = m.ops(); maxGap = Math.max(maxGap, history.size() - m.rev());
                    if (bug != Bug.SERVER_SKIPS_TRANSFORM)
                        for (int i = m.rev(); i < history.size(); i++) { ops = xform(ops, history.get(i)).get(0); serverTr++; }
                    history.add(ops); server.apply(ops);
                    if (dump != null) for (Op o : ops) dump.append("S ").append(o.type()).append(' ').append(o.pos()).append(' ').append(o.ch()).append(' ').append(o.id()).append('\n');
                    for (int i = 0; i < n; i++)
                        send(n + i, i, new Msg(i == m.client() ? 2 : 1, m.client(), history.size(), ops), w.maxDelay());
                } else {
                    Client c = cs[e.client()];
                    if (m.kind() == 2) {                                    // ack: my outstanding edit is in the history
                        if (bug == Bug.CLIENT_SENDS_WITHOUT_WAITING) { c.rev++; if (!c.outstanding.isEmpty()) c.outstanding.remove(0); if (c.outstanding.isEmpty()) c.outstanding = null; continue; }
                        if (bug != Bug.ACK_NO_REV_BUMP) c.rev++;
                        c.outstanding = c.buffer; c.buffer = null;
                        if (c.outstanding != null) send(e.client(), e.client(), new Msg(0, e.client(), c.rev, c.outstanding), w.maxDelay());
                    } else {                                                // someone else's edit, in server order
                        c.rev++; List<Op> ops = m.ops();
                        if (bug != Bug.CLIENT_IGNORES_PENDING) {
                            if (c.outstanding != null) { List<List<Op>> x = xform(c.outstanding, ops); c.outstanding = x.get(0); ops = x.get(1); clientTr++; }
                            if (c.buffer != null && bug != Bug.BUFFER_NOT_TRANSFORMED) { List<List<Op>> x = xform(c.buffer, ops); c.buffer = x.get(0); ops = x.get(1); clientTr++; }
                        }
                        c.doc.apply(ops);
                    }
                }
            }
        }
        long differ = 0, wrong = server.wrongDeletes; for (Client c : cs) { if (!c.doc.text.toString().equals(server.text.toString()) || !c.doc.ids.equals(server.ids)) differ++; wrong += c.doc.wrongDeletes; }
        Set<Integer> want = new HashSet<>(inserted); want.removeAll(deleted); Set<Integer> have = new HashSet<>(server.ids);
        long missing = 0, extra = 0; for (int x : want) if (!have.contains(x)) missing++; for (int x : have) if (!want.contains(x)) extra++;
        extra += server.ids.size() - have.size();                          // a character present twice
        Map<Integer, Integer> where = new HashMap<>(); for (int i = 0; i < server.ids.size(); i++) where.put(server.ids.get(i), i);
        long misplaced = 0;
        for (Map.Entry<Integer, int[]> en : neighbours.entrySet()) {
            Integer me = where.get(en.getKey()); if (me == null) continue;
            Integer l = en.getValue()[0] < 0 ? null : where.get(en.getValue()[0]), rr = en.getValue()[1] < 0 ? null : where.get(en.getValue()[1]);
            if ((l != null && l > me) || (rr != null && rr < me)) misplaced++;
        }
        if (dump != null) {
            dump.append("I"); for (int x : inserted) dump.append(' ').append(x); dump.append('\n');
            dump.append("X"); for (int x : deleted) dump.append(' ').append(x); dump.append('\n');
            for (Map.Entry<Integer, int[]> en : new TreeMap<>(neighbours).entrySet()) dump.append("N ").append(en.getKey()).append(' ').append(en.getValue()[0]).append(' ').append(en.getValue()[1]).append('\n');
            for (Client c : cs) { dump.append("C"); for (int x : c.doc.ids) dump.append(' ').append(x); dump.append('\n'); }
            dump.append("E\n");
        }
        if (print) {
            System.out.printf("  %-8s %d clients x %,d edits, delays 1-%d ticks: %,d revisions, server transforms %,d (gap up to %d), client transforms %,d,%n",
                w.name(), n, w.edits(), w.maxDelay(), history.size(), serverTr, maxGap, clientTr);
            System.out.printf("           pairs of inserts at the same position %,d, pairs deleting the same character (both made no-ops) %,d, final length %,d%n", ties / 2, noops / 2, server.text.length());
            System.out.printf("           replicas differing %d, ops that hit the wrong character or fell outside the text %d, missing %d, extra %d, inserts out of place %d%n", differ, wrong, missing, extra, misplaced);
        }
        return new long[] {differ, wrong, missing, extra, misplaced, maxGap, serverTr, history.size()};
    }

    // TP1 for every pair of primitive ops on every document of length 0-4 over the alphabet {x, y}
    static long[] tp1() {
        long pairs = 0, fail = 0;
        for (int len = 0; len <= 4; len++)
            for (int mask = 0; mask < (1 << len); mask++) {
                StringBuilder sb = new StringBuilder(); for (int i = 0; i < len; i++) sb.append((mask >> i & 1) == 0 ? 'x' : 'y'); String d = sb.toString();
                List<Op> ops = new ArrayList<>();
                for (int p = 0; p <= len; p++) for (char ch : new char[] {'A', 'B'}) ops.add(new Op(INS, p, ch, 0, 0));
                for (int p = 0; p < len; p++) ops.add(new Op(DEL, p, ' ', 0, 0));
                for (Op a0 : ops) for (Op b0 : ops) {
                    Op a = new Op(a0.type(), a0.pos(), a0.ch(), 0, 1), b = new Op(b0.type(), b0.pos(), b0.ch(), 0, 2);
                    pairs++;
                    String left = apply(apply(d, a), tr(b, a)), right = apply(apply(d, b), tr(a, b));
                    if (!left.equals(right) || left.equals("invalid")) fail++;
                }
            }
        return new long[] {pairs, fail};
    }

    static void demo() {
        System.out.println("1. Demo: the document is \"abc\"; at the same moment Alice (site 0) inserts 'X' at 1 and Bob (site 1) deletes position 1 ('b')");
        Op a = new Op(INS, 1, 'X', 100, 0), b = new Op(DEL, 1, ' ', 1, 1);
        Op a2 = tr(a, b), b2 = tr(b, a);
        System.out.printf("   Alice has %s, receives Bob's %s transformed to %s -> %s%n", apply("abc", a), b, b2, apply(apply("abc", a), b2));
        System.out.printf("   Bob has %s, receives Alice's %s transformed to %s -> %s%n", apply("abc", b), a, a2, apply(apply("abc", b), a2));
        System.out.printf("   without transforming, Alice would apply %s -> %s (her own X deleted)%n", b, apply(apply("abc", a), b));
        Op c = new Op(INS, 1, 'P', 101, 0), d = new Op(INS, 1, 'Q', 102, 1);
        System.out.printf("   both insert at 1 ('P' from site 0, 'Q' from site 1): %s and %s, the lower site first%n",
            apply(apply("abc", c), tr(d, c)), apply(apply("abc", d), tr(c, d)));
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) {
            bug = args.length > 1 ? Bug.valueOf(args[1]) : Bug.NONE; dump = new StringBuilder();
            for (World w : WORLDS) { dump.append("W ").append(w.name()).append(' ').append(INIT.length()).append('\n'); run(w, false); }
            System.out.print(dump); return;
        }
        demo();
        long[] t = tp1();
        System.out.printf("2. TP1 checked on every pair of primitive ops on every document of length 0-4: %,d pairs, %d failures%n", t[0], t[1]);
        System.out.println("3. Random worlds (FIFO channels with random delays; every client edits while edits from others are in flight):");
        boolean allPass = true;
        for (World w : WORLDS) { long[] res = run(w, true); for (int i = 0; i < 5; i++) if (res[i] != 0) allPass = false; }
        System.out.println("   checks: " + (allPass ? "all pass" : "FAILED"));
        System.out.println("4. Planted bugs (each must break TP1 or a check in some world):");
        int caught = 0; Bug[] bugs = Arrays.copyOfRange(Bug.values(), 1, Bug.values().length);
        for (Bug b : bugs) {
            bug = b; long tf = tp1()[1]; int failing = 0; long[] sum = new long[5];
            for (World w : WORLDS) { long[] res = run(w, false); boolean f = false; for (int i = 0; i < 5; i++) { sum[i] += res[i]; if (res[i] != 0) f = true; } if (f) failing++; }
            bug = Bug.NONE; boolean c = tf > 0 || failing > 0; if (c) caught++;
            System.out.printf("   %-28s TP1 failures %,5d; worlds failing %d of 4 (differing %d, wrong or outside ops %,d, missing %,d, extra %,d, misplaced %,d)%s%n",
                b, tf, failing, sum[0], sum[1], sum[2], sum[3], sum[4], c ? "" : " NOT CAUGHT");
        }
        System.out.printf("   %d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
1. Demo: the document is "abc"; at the same moment Alice (site 0) inserts 'X' at 1 and Bob (site 1) deletes position 1 ('b')
   Alice has aXbc, receives Bob's del(1) transformed to del(2) -> aXc
   Bob has ac, receives Alice's ins(1,'X') transformed to ins(1,'X') -> aXc
   without transforming, Alice would apply del(1) -> abc (her own X deleted)
   both insert at 1 ('P' from site 0, 'Q' from site 1): aPQbc and aPQbc, the lower site first
2. TP1 checked on every pair of primitive ops on every document of length 0-4: 4,414 pairs, 0 failures
3. Random worlds (FIFO channels with random delays; every client edits while edits from others are in flight):
  pair     2 clients x 1,500 edits, delays 1-5 ticks: 2,048 revisions, server transforms 1,987 (gap up to 3), client transforms 3,022,
           pairs of inserts at the same position 106, pairs deleting the same character (both made no-ops) 46, final length 641
           replicas differing 0, ops that hit the wrong character or fell outside the text 0, missing 0, extra 0, inserts out of place 0
  team     5 clients x 1,500 edits, delays 1-30 ticks: 1,639 revisions, server transforms 6,485 (gap up to 9), client transforms 11,489,
           pairs of inserts at the same position 1,651, pairs deleting the same character (both made no-ops) 466, final length 1,774
           replicas differing 0, ops that hit the wrong character or fell outside the text 0, missing 0, extra 0, inserts out of place 0
  hotspot  4 clients x 1,500 edits, delays 1-20 ticks: 1,733 revisions, server transforms 5,129 (gap up to 7), client transforms 8,953,
           pairs of inserts at the same position 5,407, pairs deleting the same character (both made no-ops) 1,060, final length 1,908
           replicas differing 0, ops that hit the wrong character or fell outside the text 0, missing 0, extra 0, inserts out of place 0
  laggy    8 clients x 1,000 edits, delays 1-200 ticks: 370 revisions, server transforms 2,548 (gap up to 14), client transforms 4,683,
           pairs of inserts at the same position 4,528, pairs deleting the same character (both made no-ops) 922, final length 2,220
           replicas differing 0, ops that hit the wrong character or fell outside the text 0, missing 0, extra 0, inserts out of place 0
   checks: all pass
4. Planted bugs (each must break TP1 or a check in some world):
   TIE_NO_SITE_PRIORITY         TP1 failures   258; worlds failing 4 of 4 (differing 19, wrong or outside ops 10,353, missing 667, extra 621, misplaced 404)
   DELETE_DELETE_NOT_NOOP       TP1 failures    30; worlds failing 4 of 4 (differing 0, wrong or outside ops 13,585, missing 1,496, extra 0, misplaced 0)
   INSERT_DELETE_OFF_BY_ONE     TP1 failures   392; worlds failing 4 of 4 (differing 19, wrong or outside ops 8,844, missing 583, extra 350, misplaced 421)
   SERVER_SKIPS_TRANSFORM       TP1 failures     0; worlds failing 4 of 4 (differing 19, wrong or outside ops 40,679, missing 3,498, extra 1,621, misplaced 1,592)
   CLIENT_SENDS_WITHOUT_WAITING TP1 failures     0; worlds failing 4 of 4 (differing 19, wrong or outside ops 35,855, missing 2,714, extra 2,091, misplaced 2,271)
   CLIENT_IGNORES_PENDING       TP1 failures     0; worlds failing 4 of 4 (differing 19, wrong or outside ops 41,219, missing 3,355, extra 1,789, misplaced 1,776)
   BUFFER_NOT_TRANSFORMED       TP1 failures     0; worlds failing 4 of 4 (differing 19, wrong or outside ops 37,503, missing 3,128, extra 1,777, misplaced 1,708)
   ACK_NO_REV_BUMP              TP1 failures     0; worlds failing 4 of 4 (differing 19, wrong or outside ops 36,990, missing 2,075, extra 3,537, misplaced 5,084)
   UNORDERED_NETWORK            TP1 failures     0; worlds failing 4 of 4 (differing 19, wrong or outside ops 36,007, missing 2,573, extra 1,469, misplaced 1,398)
   9/9 planted bugs caught
```

**The Python re-check** (`xcheck.py`): it runs `java OTLab dump [BUG]`, which prints every op the server applied (`S`), the inserted and deleted ids (`I`, `X`), each insert's neighbours when typed (`N`), and each client's final ids (`C`), then replays and checks with its own code:

```python
# Independent check of OTLab from its dump (java OTLab dump [BUG]). For each world Python replays the server's log of applied
# ops on the initial character ids, requires every client's final ids to equal the server's, checks each server delete removed
# the character its author meant, that the final characters are exactly "inserted minus deleted", and that every surviving
# insert still sits between its surviving neighbours from the moment it was typed. It also checks TP1 for its own transform,
# written from the rules, on every primitive pair and on 20,000 random pairs of op lists.
import subprocess, platform, random
from collections import defaultdict

def tr(a, b):                                   # ops are (kind, pos, site); kind 'i', 'd' or 'n'
    ka, pa, sa = a; kb, pb, sb = b
    if 'n' in (ka, kb): return a
    if ka == 'i' and kb == 'i': return a if (pa, sa) < (pb, sb) else ('i', pa + 1, sa)
    if ka == 'i': return a if pa <= pb else ('i', pa - 1, sa)
    if kb == 'i': return a if pa < pb else ('d', pa + 1, sa)
    return a if pa < pb else ('d', pa - 1, sa) if pa > pb else ('n', 0, sa)
def ap(doc, o, ch):
    k, p, _ = o
    return doc[:p] + ch + doc[p:] if k == 'i' else doc[:p] + doc[p + 1:] if k == 'd' else doc
def xform(A, B):
    out = []
    for a in A:
        nb = []
        for b in B: a, b2 = tr(a, b), tr(b, a); nb.append(b2)
        B = nb; out.append(a)
    return out, B
def tp1():
    bad = n = 0
    for L in range(5):
        for d in [''.join('xy'[(m >> i) & 1] for i in range(L)) for m in range(1 << L)]:
            ops = [('i', p, c) for p in range(L + 1) for c in 'AB'] + [('d', p, ' ') for p in range(L)]
            for ka, pa, ca in ops:
                for kb, pb, cb in ops:
                    a, b = (ka, pa, 1), (kb, pb, 2); n += 1
                    if ap(ap(d, a, ca), tr(b, a), cb) != ap(ap(d, b, cb), tr(a, b), ca): bad += 1
    R = random.Random(10600); lbad = 0
    def rnd(doc, site):                         # a random list of 1-3 ops valid on doc, with a character per insert
        ops, chars, cur = [], [], doc
        for _ in range(R.randint(1, 3)):
            if cur and R.random() < 0.4: o = ('d', R.randrange(len(cur)), site); ch = ''
            else: o = ('i', R.randint(0, len(cur)), site); ch = R.choice('ABCD' if site == 1 else 'WXYZ')
            ops.append(o); chars.append(ch); cur = ap(cur, o, ch)
        return ops, chars
    for _ in range(20000):
        d = ''.join(R.choice('xy') for _ in range(R.randint(0, 5)))
        A, ca = rnd(d, 1); B, cb = rnd(d, 2); A2, B2 = xform(A, B)
        def run(doc, ops, chars):
            for o, c in zip(ops, chars): doc = ap(doc, o, c)
            return doc
        if run(run(d, A, ca), B2, cb) != run(run(d, B, cb), A2, ca): lbad += 1
    return n, bad, lbad

def check(text):
    bad = defaultdict(int); st = defaultdict(int)
    for block in text.split('W ')[1:]:
        lines = block.strip('\n').split('\n'); L = int(lines[0].split()[1]); ids = list(range(L))
        inserted, deleted, neigh, clients = set(), set(), {}, []
        for l in lines[1:]:
            t = l.split(' ')
            if t[0] == 'S':
                k, p, cid = int(t[1]), int(t[2]), int(t[-1]); st['server ops'] += 1   # the character field may be a space
                if k == 0:
                    if not 0 <= p <= len(ids): bad['op outside the text'] += 1; p = max(0, min(p, len(ids)))
                    ids.insert(p, cid)
                elif k == 1:
                    if not 0 <= p < len(ids): bad['op outside the text'] += 1; continue
                    if ids[p] != cid: bad['delete hit the wrong character'] += 1
                    del ids[p]
            elif t[0] == 'I': inserted = set(map(int, t[1:]))
            elif t[0] == 'X': deleted = set(map(int, t[1:]))
            elif t[0] == 'N': neigh[int(t[1])] = (int(t[2]), int(t[3]))
            elif t[0] == 'C': clients.append(list(map(int, t[1:])))
        st['worlds'] += 1; st['clients'] += len(clients)
        bad['client differs from the server'] += sum(1 for c in clients if c != ids)
        want = inserted - deleted
        bad['missing characters'] += len(want - set(ids)); bad['extra characters'] += len(set(ids) - want) + len(ids) - len(set(ids))
        pos = {x: i for i, x in enumerate(ids)}
        for x, (l, r) in neigh.items():
            if x in pos and ((l in pos and pos[l] > pos[x]) or (r in pos and pos[r] < pos[x])): bad['insert out of place'] += 1
        st['final chars'] += len(ids)
    return st, bad

print('Python', platform.python_version())
n, b, lb = tp1()
print(f'own transform: TP1 on {n:,} primitive pairs: {b} failures; on 20,000 random pairs of op lists: {lb} failures')
for bug in ['correct', 'TIE_NO_SITE_PRIORITY', 'DELETE_DELETE_NOT_NOOP', 'INSERT_DELETE_OFF_BY_ONE', 'SERVER_SKIPS_TRANSFORM', 'CLIENT_SENDS_WITHOUT_WAITING',
            'CLIENT_IGNORES_PENDING', 'BUFFER_NOT_TRANSFORMED', 'ACK_NO_REV_BUMP', 'UNORDERED_NETWORK']:
    out = subprocess.run(['java', 'OTLab.java', 'dump'] + ([] if bug == 'correct' else [bug]), capture_output=True, text=True, check=True).stdout
    st, bad = check(out)
    v = '; '.join(f'{k} {v:,}' for k, v in sorted(bad.items()) if v) or 'no violations'
    print(f"{bug:28s} {st['worlds']} worlds, {st['clients']} clients, {st['server ops']:,} server ops, {st['final chars']:,} final chars: {v}")
```

```text
Python 3.13.5
own transform: TP1 on 4,414 primitive pairs: 0 failures; on 20,000 random pairs of op lists: 0 failures
correct                      4 worlds, 19 clients, 24,500 server ops, 6,543 final chars: no violations
TIE_NO_SITE_PRIORITY         4 worlds, 19 clients, 24,500 server ops, 6,832 final chars: client differs from the server 19; delete hit the wrong character 1,676; extra characters 621; insert out of place 404; missing characters 667
DELETE_DELETE_NOT_NOOP       4 worlds, 19 clients, 24,500 server ops, 5,076 final chars: delete hit the wrong character 2,070; missing characters 1,496; op outside the text 12
INSERT_DELETE_OFF_BY_ONE     4 worlds, 19 clients, 24,500 server ops, 6,552 final chars: client differs from the server 19; delete hit the wrong character 1,278; extra characters 350; insert out of place 421; missing characters 583; op outside the text 3
SERVER_SKIPS_TRANSFORM       4 worlds, 19 clients, 24,500 server ops, 5,535 final chars: client differs from the server 19; delete hit the wrong character 7,382; extra characters 1,621; insert out of place 1,592; missing characters 3,498; op outside the text 58
CLIENT_SENDS_WITHOUT_WAITING 4 worlds, 19 clients, 24,500 server ops, 6,890 final chars: client differs from the server 19; delete hit the wrong character 6,321; extra characters 2,091; insert out of place 2,271; missing characters 2,714; op outside the text 44
CLIENT_IGNORES_PENDING       4 worlds, 19 clients, 24,500 server ops, 5,902 final chars: client differs from the server 19; delete hit the wrong character 7,332; extra characters 1,789; insert out of place 1,776; missing characters 3,355; op outside the text 4
BUFFER_NOT_TRANSFORMED       4 worlds, 19 clients, 24,500 server ops, 6,297 final chars: client differs from the server 19; delete hit the wrong character 6,581; extra characters 1,777; insert out of place 1,708; missing characters 3,128; op outside the text 14
ACK_NO_REV_BUMP              4 worlds, 19 clients, 24,500 server ops, 9,326 final chars: client differs from the server 19; delete hit the wrong character 4,957; extra characters 3,537; insert out of place 5,084; missing characters 2,075; op outside the text 1,556
UNORDERED_NETWORK            4 worlds, 19 clients, 24,500 server ops, 6,228 final chars: client differs from the server 19; delete hit the wrong character 5,851; extra characters 1,469; insert out of place 1,398; missing characters 2,573; op outside the text 48
```

- The correct code: 24,500 server ops over 4 worlds, every one of the 19 clients equal to the server, no violations; Python's own transform passes TP1 on all 4,414 primitive pairs and on 20,000 random pairs of op lists.
- Every planted bug is flagged, and Python's missing, extra and out-of-place counts equal the lab's exactly (for example 667, 621 and 404 for `TIE_NO_SITE_PRIORITY`). Its "delete hit the wrong character" counts are lower than the lab's "wrong or outside ops" because Python replays only the server's log, while the lab counts bad ops on every client's copy too.

## 8. How the built-in pieces work inside
> **In one line:** a `StringBuilder` holds the text, a `PriorityQueue` is the network, `ArrayList`s are the history and the pending edits, and records keep the ops immutable.

- **`StringBuilder.insert` and `deleteCharAt`** shift every character after the position (a `System.arraycopy` of the tail): O(n) per edit. Fine for documents of thousands of characters (tens of nanoseconds), costly for millions (section 10); real editors use a rope or a piece table (LLD Day 83).
- **`PriorityQueue` with `comparingLong(time).thenComparingLong(seq)`** orders the events; the sequence number makes ties deterministic, which is what makes the run repeatable.
- **FIFO channels** are simulated by never letting a channel's delivery time go below its previous one (`Math.max(t, lastDelivery[channel])`).
- **Records** (`Op`, `Msg`, `Ev`, `World`) are immutable: `tr` returns a new `Op` instead of changing one that another list still holds, which avoids a whole class of aliasing bugs in `xform`.
- **`List.of(...)`** for single-op lists and the result pair: immutable, so a list on the "wire" can't be changed by the sender afterwards.

## 9. Dry run: the demo
> **In one line:** "abc"; Alice (site 0) inserts X at 1, Bob (site 1) deletes position 1, at the same time.

1. **Alice's copy:** "aXbc". Bob's `del(1)` arrives (through the server, already ordered after Alice's insert). Transformed against `ins(1, 'X')`: a delete at a position ≥ the insert moves right: `del(2)`. Result "aXc".
2. **Bob's copy:** "ac". Alice's `ins(1, 'X')` arrives. Transformed against `del(1)`: an insert at a position ≤ the delete stays: `ins(1, 'X')`. Result "aXc".
3. **Without transforming**, Alice would apply `del(1)` to "aXbc" and delete her own X: "abc", and the copies would disagree forever.
4. **Same-position inserts:** P from site 0 and Q from site 1, both at 1. Site 0 goes first on both copies: "aPQbc".

**The random worlds** (section 3 of the output): all four pass. The server transformed 1,987 to 6,485 edits per world, against edits up to 14 revisions behind; the "hotspot" world, where everyone types at the same place, met 5,407 transform steps in which two inserts were at the same position and 1,060 in which two deletes hit the same character, all resolved the same way on every copy.

## 10. Sizes and speed, measured
```java
import java.util.*;

// What OT costs: one transform, the server accepting an edit that is k revisions behind, applying an insert to the text,
// and transforming two batches against each other. Best of 5 rounds for each.
public class OTTimed {
    static long sink;
    static double best(Runnable r) { double b = Double.MAX_VALUE; for (int i = 0; i < 5; i++) { long s = System.nanoTime(); r.run(); b = Math.min(b, System.nanoTime() - s); } return b; }
    static OTLab.Op rnd(Random r, int len, int site) {
        return r.nextInt(10) < 6 ? new OTLab.Op(OTLab.INS, r.nextInt(len + 1), 'a', 0, site) : new OTLab.Op(OTLab.DEL, r.nextInt(len), ' ', 0, site);
    }
    public static void main(String[] args) {
        Random r = new Random(7); int n = 1_000_000; OTLab.Op[] a = new OTLab.Op[n], b = new OTLab.Op[n];
        for (int i = 0; i < n; i++) { a[i] = rnd(r, 1000, 1); b[i] = rnd(r, 1000, 2); }
        double t = best(() -> { long x = 0; for (int i = 0; i < n; i++) x += OTLab.tr(a[i], b[i]).pos(); sink += x; }) / n;
        System.out.printf("one transform tr(a, b): %.1f ns%n", t);
        StringBuilder sb = new StringBuilder("server accepting one edit that is k revisions behind:");
        for (int k : new int[] {1, 10, 100, 1000}) {
            List<List<OTLab.Op>> hist = new ArrayList<>(); for (int i = 0; i < k; i++) hist.add(List.of(rnd(r, 1000, 2)));
            int reps = 2_000_000 / k;
            double v = best(() -> { long x = 0; for (int j = 0; j < reps; j++) { List<OTLab.Op> ops = List.of(a[j % n]); for (List<OTLab.Op> h : hist) ops = OTLab.xform(ops, h).get(0); x += ops.get(0).pos(); } sink += x; }) / reps;
            sb.append(String.format(" k=%,d %,.0f ns;", k, v));
        }
        System.out.println(sb.substring(0, sb.length() - 1));
        StringBuilder sb2 = new StringBuilder("one insert at a random position into a StringBuilder of");
        for (int len : new int[] {10_000, 100_000, 1_000_000}) {
            StringBuilder doc = new StringBuilder(); for (int i = 0; i < len; i++) doc.append('x');
            int reps = 200_000; int[] pos = new int[reps]; for (int i = 0; i < reps; i++) pos[i] = r.nextInt(len);
            double v = best(() -> { for (int i = 0; i < reps; i++) { doc.insert(pos[i], 'y'); doc.deleteCharAt(pos[i]); } sink += doc.length(); }) / reps / 2;
            sb2.append(String.format(" %,d chars %,.0f ns;", len, v));
        }
        System.out.println(sb2.substring(0, sb2.length() - 1) + " (insert and delete averaged)");
        List<OTLab.Op> x50 = new ArrayList<>(), y50 = new ArrayList<>(); for (int i = 0; i < 50; i++) { x50.add(rnd(r, 1000, 1)); y50.add(rnd(r, 1000, 2)); }
        int reps = 20_000;
        double v = best(() -> { long x = 0; for (int i = 0; i < reps; i++) x += OTLab.xform(x50, y50).get(0).size(); sink += x; }) / reps / 1000;
        System.out.printf("transforming a batch of 50 ops against another of 50 (2,500 pairs): %.1f us%n", v);
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
one transform tr(a, b): 18.0 ns
server accepting one edit that is k revisions behind: k=1 57 ns; k=10 593 ns; k=100 5,991 ns; k=1,000 63,827 ns
one insert at a random position into a StringBuilder of 10,000 chars 36 ns; 100,000 chars 409 ns; 1,000,000 chars 7,730 ns (insert and delete averaged)
transforming a batch of 50 ops against another of 50 (2,500 pairs): 34.0 us
(sink true)
```

Over 7 runs (6 before the build, plus the pasted one):
- **One transform** costs 14.8–18.7 ns: a few comparisons and possibly a new record.
- **The server** spends about 48–57 ns accepting an edit 1 revision behind, 557–593 ns at 10, 5,603–6,095 ns at 100 and 57,936–63,827 ns at 1,000: linear in the gap, as expected. A client that was offline for a long time is expensive to merge; real systems bound the gap (reload the document if it's too far behind) or compact the history.
- **Applying an insert to a `StringBuilder`** costs 35–39 ns at 10,000 characters, 390–426 ns at 100,000 and 7,399–7,959 ns at 1,000,000: the tail shift dominates for big documents.
- **Transforming two batches of 50** (2,500 pairs) costs 32–37 µs: batches are cheap to send but quadratic to transform, so very large buffers should be sent in pieces.

## 11. Extensibility: likely follow-ups
1. **Rich text:** add `retain(n, attributes)` operations (bold, links) and transform them like inserts and deletes; ot.js and Quill's Delta model each edit as a sequence of retain/insert/delete.
2. **Undo:** undo your own edit by transforming its inverse against everything after it (selective undo), not by popping the global history.
3. **Cursors and selections** of other users: transform them like inserts (a cursor at position p moves right when someone inserts before it).
4. **Strings, not characters:** `insert(pos, "hello")` and `delete(pos, len)`; deletes overlapping a range need splitting, which is where most real transform bugs live.
5. **Offline editing:** a long-offline client has a big buffer and a big gap; transform its buffer against the history (section 10 costs), or switch to a CRDT for offline-heavy apps.
6. **Persistence and scale:** the history is an append-only log per document (snapshot plus ops); one document is served by one server process (Google Docs pins a document to a server, as I understand it), sharded by document id.

## 12. Common mistakes
1. **Applying remote edits without transforming** (positions point at the wrong characters).
2. **No tie rule, or one that depends on arrival order** (`TIE_NO_SITE_PRIORITY`): copies diverge.
3. **Two deletes of one character both applied** (`DELETE_DELETE_NOT_NOOP`): copies agree, but text is lost.
4. **Off-by-one between insert and delete** (`INSERT_DELETE_OFF_BY_ONE`).
5. **Server applying edits without transforming against the history since the author's revision** (`SERVER_SKIPS_TRANSFORM`).
6. **Several edits in flight per client** (`CLIENT_SENDS_WITHOUT_WAITING`).
7. **Client not transforming the outstanding edit or the buffer against incoming edits** (`CLIENT_IGNORES_PENDING`, `BUFFER_NOT_TRANSFORMED`).
8. **Not counting the ack as a revision** (`ACK_NO_REV_BUMP`).
9. **Assuming in-order delivery on a transport that doesn't give it** (`UNORDERED_NETWORK`).
10. **Testing only convergence.** A wrong transform can converge; also check intent (deleted ids, neighbours).

## 13. Every-corner checklist
- [ ] Insert/insert at the same position (site tie rule), before and after.
- [ ] Insert at the position being deleted, and just before and after it.
- [ ] Delete/delete of the same character (noop) and of neighbours.
- [ ] An edit against a noop (unchanged) and a noop against anything (stays a noop).
- [ ] Empty document; insert at the end (pos = length).
- [ ] A client typing many edits while one is outstanding (buffer).
- [ ] Remote edit arriving while outstanding and buffer are both non-empty.
- [ ] Ack bumps the revision and sends the buffer.
- [ ] Long delays and many clients (big gaps at the server).
- [ ] Final check: copies equal, deleted ids gone, survivors between their neighbours.

## 14. Interview questions with answers
1. **What is operational transformation?** Rewriting an edit's parameters (positions) so that it can be applied after concurrent edits and keep its meaning; all copies converge.
2. **What is TP1?** For concurrent a and b: a then `tr(b, a)` equals b then `tr(a, b)`. With a central server that orders everything, TP1 is all you need.
3. **How do you transform two inserts at the same position?** Break the tie by site id (or user id): the lower one stays, the other moves right; every copy uses the same rule.
4. **What about two deletes of the same character?** The second becomes a noop.
5. **Why does the client keep only one edit in flight?** So that the server's "history since your revision" contains only other people's edits; extra typing goes into a buffer sent after the ack.
6. **What does the client do with an incoming edit?** Transforms it against its outstanding edit and its buffer (and them against it), then applies it.
7. **What does the server do with an incoming edit?** Transforms it against all edits since the author's revision, appends it, acks the author and broadcasts it.
8. **OT or CRDT?** OT: small ops, a server, compact; tricky transforms; Google Docs uses it. CRDT: unique ids per character, no server needed, works offline and peer to peer; more metadata per character. Many newer editors use CRDTs (Yjs, Automerge).
9. **How do you test it?** Exhaustive TP1 on small documents, random multi-client simulations with delays, and checks for convergence and intent (deleted ids, neighbours).

## 15. Scenario-based questions
1. **"Two users typing at the same spot see their letters interleaved differently."** No (or an inconsistent) tie rule. Break ties by site id in `tr`, identically everywhere.
2. **"Sometimes a word disappears when two people delete it at once."** Delete/delete of the same position isn't turned into a noop; the second delete removes the next character.
3. **"Everything works on the office network but breaks on mobile."** The mobile path reorders or re-sends messages (several connections, retries). Keep one ordered stream per client with sequence numbers, or ack-based resending that preserves order.
4. **"A user who types fast sees their text jump around."** The client sends every keystroke without waiting for acks; the server transforms later keystrokes against earlier ones by the same user. Use one outstanding edit plus a buffer.
5. **"Merging a laptop that was offline for a day takes seconds and freezes the server."** The gap is huge: each buffered edit is transformed against thousands of history entries. Bound the gap, compact the history, or move offline-heavy use to a CRDT.
6. **"All copies match but a paragraph someone typed is in the wrong place."** Convergence without intent preservation: an off-by-one in a transform rule. Add neighbour checks to the tests.

## 16. Quick revision
- Local apply at once; server orders; transform for concurrency.
- `tr`: ins/ins tie by site; ins/del `<=`; del/ins `<`; del/del equal → noop.
- TP1: a·tr(b, a) = b·tr(a, b). Central server → TP1 is enough.
- Server: transform against `history[rev..]`, append, ack, broadcast.
- Client: one outstanding, buffer the rest; on remote: xform with outstanding and buffer, then apply; ack: rev++, send buffer.
- FIFO channels; check convergence **and** intent.
- Costs: tr 14.8–18.7 ns; server O(gap) (57,936–63,827 ns at 1,000); `StringBuilder` O(n) per edit (7,399–7,959 ns at 1M chars).
