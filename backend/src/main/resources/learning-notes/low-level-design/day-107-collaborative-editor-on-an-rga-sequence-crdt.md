# Day 107: Design the Core of a Collaborative Text Editor on a Sequence CRDT (RGA) (several people edit the same text **with no server in the middle**: every character gets a unique id, every edit says which character it was typed after, and replicas that receive the same edits **in any order, late or twice** end up with the same text, the idea behind Automerge, Yjs and other local-first editors)

**Goal:**
- Design the piece of a peer-to-peer editor that keeps copies in agreement without a server and without transforms:
  - **Ids:** each character gets an id `(counter, site)`: a **Lamport counter** (one more than the largest counter this replica has seen) plus the author's site id. Ids are unique and totally ordered.
  - **Insert** says "character c, id i, typed right after the character with id p (its parent)". **Delete** says "character id i is gone"; the character stays as a **tombstone** so later edits can still refer to it.
  - **The RGA rule:** put a new character right after its parent, but first **skip every node with a greater id**; the result is the same on every replica whatever the arrival order.
  - **Delivery:** edits can arrive in any order and more than once. A replica **holds** an edit until the character it refers to has arrived (causal delivery), and ignores an id it already has.
  - **Local edits** come by visible position ("type at position 5"); the replica turns that into "after the character currently visible at position 4".
- Get the edge cases right: concurrent inserts after the same character, an insert after a character someone else just deleted, an edit arriving before the one it depends on, duplicates, a replica that was offline for a long time, two words typed at the same spot at once.
- Know what interviewers probe: why ids instead of positions, why tombstones, what the Lamport counter is for, how ties are broken, why the skip rule converges, OT versus CRDT, how to keep tombstones from growing forever.
- Ready for: "Design a collaborative editor that works offline", "What is a CRDT for text?", "How do Automerge or Yjs merge edits?", "Implement insert and delete in an RGA", "OT or CRDT?".

**Run:** `javac RGALab.java && java RGALab` on JDK 21 (about 2 s: a worked example, every delivery order of 300 small histories, 4 random worlds of replicas sending each other edits over a network that reorders and duplicates, then 9 planted bugs each re-run). The timed part uses the lab's classes: `javac RGALab.java RGATimed.java && java RGATimed` (a few seconds; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The algorithm is RGA as published by Roh and others (2011), as I know it; what I say about Automerge, Yjs and other products is from their public descriptions, not checked here.
- `RGALab` printed the same output on 6 runs (md5 `f1341cbe`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **Order independence, exhaustively:** 300 random histories of 5 to 7 edits by 3 sites that sync with each other at random moments; for each, every delivery order that respects dependencies (an insert after its parent, a delete after its character) is replayed on a fresh replica: 117,671 orders. Each history must give exactly one result.
  - **4 seeded worlds** (2, 5, 4 and 3 sites; 1,196 to 1,485 edits each, 60% inserts; every edit sent to every other site with random delays of 1–5, 1–30, 1–20 and 1–10 ticks, so edits arrive out of order; 5% and 2% of messages sent twice in two worlds; everyone typing in the middle of the text in one; one site offline for 800 ticks in another). After the network goes quiet: every replica's node list (ids and tombstones) is identical; every insert sits **between** the two nodes it was typed between on its author's copy; the visible characters are exactly those inserted minus those deleted, none missing, none twice; no edit is still held; and every local edit landed exactly where its author typed it.
  - **9 planted bugs** must each break order independence or a world check.
- **Checked by a separate program:** `xcheck.py` reads a dump of every edit and every replica's final node list and rebuilds the order a different way: as a **tree** (each character a child of its parent, siblings by descending id, read depth first). It compares every replica with that tree, checks the tombstones, that every character's counter is larger than its parent's, and recounts the world checks (section 7).
- **What I changed after a run:** in the first run the demo printed site 3's held-edit count after all three early edits had arrived, so its "then del b" number repeated the first one; the demo now prints the count after each edit (1, 2, 3). Nothing else changed after the first run.

**What you'll be able to do after this:**
- Write RGA insert, delete, the causal buffer and the local-position translation from memory.
- Explain why it converges (the skip rule and the tree view) and what tombstones cost.
- Answer "OT or CRDT?" with the real trade-offs.

---

## 1. Words you need today
> **In one line:** every character has a unique, ordered id and a parent; edits name ids, not positions; deleted characters stay as tombstones; replicas merge in any order.
>
> **Picture:** a guest book where every line is written on a numbered sticky note that says "goes right after note 17". You can receive the notes in any order; as long as everyone files them by the same rule, every copy of the book reads the same.

| Word | Meaning |
|---|---|
| **CRDT** | Conflict-free replicated data type: replicas that apply the same operations in any order reach the same state, with no coordination |
| **Replica / site** | One copy of the document and its editor; the site id breaks ties |
| **Lamport counter** | A number that is one more than the largest counter a replica has seen; it makes a character's id larger than every id its author had seen |
| **Id** | `(counter, site)`, compared counter first, then site; packed into one `long` as `counter × 64 + site` |
| **Parent** | The character a new one was typed right after (the root for the start of the text) |
| **Tombstone** | A deleted character kept in the list, invisible, so edits that refer to it still work |
| **Causal delivery** | Applying an edit only after the edits it depends on; edits that arrive early are held |
| **Idempotent** | Applying the same edit twice has the same effect as once |
| **Convergence** | All replicas equal once they have received the same edits |
| **Intention preservation** | Each character stays between the characters it was typed between |

## 2. Requirements
> **In one line:** local edits apply instantly, any delivery order or duplicate gives the same text, and typed characters stay where they were typed; no server, no locks.

**Functional:**
- A replica applies its own edit at once and sends it to every other replica.
- A remote edit is applied when what it refers to has arrived; earlier it is held; a duplicate is ignored.
- After everyone has received everything, all replicas have the same text (and the same tombstones).
- An insert lands between the characters it was typed between; a delete removes exactly the character its author saw; two deletes of one character delete it once.
- Concurrent inserts at the same place appear in the same order everywhere.

**Non-functional:**
- Remote insert in O(1) expected plus the nodes skipped; delete in O(1) with a map from id to node.
- Works over any delays, reordering and duplication; no server needed (a server may still relay and store).
- Deterministic and testable core: no threads, no clock; a simulated network with seeded delays.

## 3. Entities and responsibilities
> **In one line:** an op record, a node in a linked list, a replica with a map, a held-edits list and a Lamport counter, and a simulated network.

| Class | Responsibility |
|---|---|
| `Op` | A record: type (insert or delete), the id, the parent id, the character; `right` (the node after the parent on the author's copy) only for the checks |
| `Node` | id, character, `deleted` flag, `next` pointer |
| `Replica` | the list from a root node, `byId` (`HashMap<Long, Node>`), `pending` (held edits), `clock` (Lamport counter), `visible` count |
| `integrate(op)` | the RGA rule for inserts, tombstones for deletes; returns false if a dependency is missing |
| `receive(op)` | integrate or hold; after a success, retry the held edits until nothing more applies |
| `localInsert(pos, ch)` / `localDelete(pos)` | visible position → parent or target id; a new id from the clock |
| Network | a priority queue of deliveries with random delays, duplicates and an offline window |

## 4. The flow
> **In one line:** type: new id, find the parent, integrate, broadcast. Receive: if the parent (or target) is here, integrate and retry held edits; if not, hold it.

```text
localInsert(pos, ch)
  parent = the visible character at pos - 1 (the root if pos = 0)
  clock += 1; id = (clock, mySite)
  integrate(Insert(id, parent, ch)); broadcast it

localDelete(pos)
  target = the visible character at pos
  integrate(Delete(target.id)); broadcast it

integrate(Insert(id, parent, ch))
  if id is already here: done (a duplicate)
  if parent isn't here: not yet (hold)
  clock = max(clock, id.counter)
  prev = parent
  while prev.next exists and prev.next.id > id: prev = prev.next        (the skip rule)
  link the new node after prev

integrate(Delete(id))
  if id isn't here: not yet (hold)
  mark it deleted (a tombstone; it stays in the list)

receive(op)
  if not integrate(op): pending.add(op); return
  repeat: try every held op again, until a pass applies none
```

## 5. APIs
```java
record Op(int type, long id, long parent, char ch, long right) {}
final class Replica {
    Op localInsert(int pos, char ch);      // apply locally, return the op to broadcast
    Op localDelete(int pos);
    void receive(Op op);                   // any order, any number of times
    String text();                         // visible characters
}
```
- **Ops name ids, not positions.** "After 1.1" means the same character on every replica; "position 1" doesn't. That is what removes the need for transforms.
- **The op carries everything needed to apply it.** No replica has to ask anyone; that is what makes it peer to peer and offline-friendly.
- **`receive` must be safe to call with anything:** early, late, twice. The network layer can then be simple (gossip, retries, store-and-forward through a server).

## 6. The key design decisions
> **In one line:** unique ordered ids, the parent plus skip rule, Lamport counters, tombstones, and holding early edits.

1. **Why ids instead of positions?** A position depends on what the author saw; an id doesn't. In the demo, site 2 deleted `b` while site 1 typed Z after `b`: on site 2, Z's parent is a tombstone, and Z still lands right after it ("aYXZ" on both). With positions this needed OT's transforms (Day 106).
2. **The skip rule.** Concurrent inserts after the same parent are ordered by id, greatest first; skipping every node with a greater id also skips that node's descendants, because a descendant always has a greater counter than its ancestor (Lamport). So the list is the **depth-first order of a tree** whose siblings are sorted by descending id, the same on every replica. `xcheck.py` rebuilds exactly that tree and finds every replica in its order. `NO_SKIP` (insert right after the parent) gave a different result in all 300 small histories.
3. **Ties need the site.** Two sites can pick the same counter; comparing counters only (`TIE_IGNORES_SITE`) leaves the order to arrival: 293 of 300 histories had several results, and 10 replicas in the worlds differed.
4. **The Lamport counter matters for intent, not only uniqueness.** If a replica doesn't raise its counter to the largest it has received (`CLOCK_NOT_MERGED`), a new character can get a smaller id than characters it was typed after; the skip rule then files it in the wrong place. The copies still **agreed**, but 1,348 out-of-place checks failed and 310 local edits landed away from where they were typed; `xcheck.py` found 360 characters not newer than their parent. Small histories didn't show it (0 of 300): it needs long runs.
5. **Tombstones, not removal.** A deleted character can still be someone's parent (an edit in flight typed after it). `DELETE_UNLINKS` (remove the node) left 7,774 edits held forever and 1,779 characters missing.
6. **Hold early edits; ignore duplicates.** `NO_CAUSAL_BUFFER` (put an orphan at the start) broke 3 worlds; `EARLY_DELETE_DROPPED` (drop a delete that came before its insert) brought back 151 deleted characters; `NOT_IDEMPOTENT` (insert a duplicate again) added 220 characters, in the two worlds that send duplicates.
7. **The local position must count visible characters only.** `INDEX_COUNTS_TOMBSTONES` (count tombstones too) still converged everywhere, but 5,182 local edits went to the wrong place: the author's own keystrokes jumped.
8. **Two words typed at the same spot never interleave.** Each letter of "cat" is a child of the previous letter, so the whole word is one branch of the tree; the demo gives "dogcat" on both sites, never "dcoagt". (Some position-based sequence CRDTs can interleave, as I know the literature.)

## 7. The full program
```java
import java.util.*;

// A collaborative text editor core on a sequence CRDT: RGA (replicated growable array). No server: every replica applies
// its own edits at once and sends them to every other replica; edits may arrive late, out of order or twice, and every
// replica still ends with the same text, because each character has a unique id and a fixed place relative to its parent.
public class RGALab {
    enum Bug { NONE, TIE_IGNORES_SITE, NO_SKIP, SKIP_SMALLER, CLOCK_NOT_MERGED, DELETE_UNLINKS, NO_CAUSAL_BUFFER,
               EARLY_DELETE_DROPPED, NOT_IDEMPOTENT, INDEX_COUNTS_TOMBSTONES }
    static Bug bug = Bug.NONE;
    static final int SITES = 64;                                   // id = counter * 64 + site: (counter, site) order as one long
    static final int INS = 0, DEL = 1;
    static long counter(long id) { return id / SITES; }
    static int site(long id) { return (int) (id % SITES); }
    static String name(long id) { return id == 0 ? "root" : counter(id) + "." + site(id); }
    // an insert: the new character's id, the id of the character it was typed after (its parent), the character;
    // right = the node that followed the parent on the author's copy (only for the checks); a delete: the id it removes
    record Op(int type, long id, long parent, char ch, long right) {}

    static final class Node { final long id; final char ch; boolean deleted; Node next; Node(long id, char ch) { this.id = id; this.ch = ch; } }

    static boolean after(long a, long b) {                         // does a node with id a stay in front of a new node with id b?
        if (bug == Bug.SKIP_SMALLER) return a < b;
        if (bug == Bug.TIE_IGNORES_SITE) return counter(a) > counter(b);
        return a > b;
    }

    static final class Replica {
        final int site; long clock; int visible; final Node head = new Node(0, '^');
        final HashMap<Long, Node> byId = new HashMap<>(); final ArrayList<Op> pending = new ArrayList<>(); long localIntent;
        Replica(int site) { this.site = site; byId.put(0L, head); }

        boolean integrate(Op o) {                                  // false: a dependency hasn't arrived, keep the op for later
            if (o.type == INS) {
                if (byId.containsKey(o.id) && bug != Bug.NOT_IDEMPOTENT) return true;          // a duplicate: already applied
                Node p = byId.get(o.parent);
                if (p == null) { if (bug != Bug.NO_CAUSAL_BUFFER) return false; p = head; }   // the bug: put it at the start
                if (bug != Bug.CLOCK_NOT_MERGED) clock = Math.max(clock, counter(o.id));
                Node prev = p;
                if (bug != Bug.NO_SKIP) while (prev.next != null && after(prev.next.id, o.id)) prev = prev.next;
                Node n = new Node(o.id, o.ch); n.next = prev.next; prev.next = n; byId.put(o.id, n); visible++;
                return true;
            }
            Node t = byId.get(o.id);
            if (t == null) return bug == Bug.EARLY_DELETE_DROPPED;                             // the bug drops it for good
            if (!t.deleted) { t.deleted = true; visible--; }
            if (bug == Bug.DELETE_UNLINKS) {                                                    // no tombstone: the node is gone
                Node q = head; while (q.next != t) q = q.next; q.next = t.next; byId.remove(o.id);
            }
            return true;
        }
        void receive(Op o) {
            if (!integrate(o)) { pending.add(o); return; }
            boolean progress = true;
            while (progress && !pending.isEmpty()) {
                progress = false;
                for (Iterator<Op> it = pending.iterator(); it.hasNext(); ) { Op q = it.next(); if (integrate(q)) { it.remove(); progress = true; } }
            }
        }
        Node visibleAt(int k) {                                    // the k-th visible character (1-based); 0 = the root
            Node n = head; int seen = 0;
            if (bug == Bug.INDEX_COUNTS_TOMBSTONES) { while (seen < k && n.next != null) { n = n.next; seen++; } return n; }
            while (seen < k) { n = n.next; if (!n.deleted) seen++; }
            return n;
        }
        int visibleIndex(long id) { int i = 0; for (Node n = head.next; n != null; n = n.next) { if (n.id == id) return i; if (!n.deleted) i++; } return -1; }
        Op localInsert(int pos, char ch) {                         // type ch so that it becomes visible character number pos (0-based)
            Node p = visibleAt(pos); long id = ++clock * SITES + site;
            Op o = new Op(INS, id, p.id, ch, p.next == null ? -1 : p.next.id);
            integrate(o); if (visibleIndex(id) != pos) localIntent++;
            return o;
        }
        Op localDelete(int pos) {
            Node meant = null; { Node n = head; int seen = 0; while (seen <= pos) { n = n.next; if (!n.deleted) seen++; } meant = n; }
            Node t = visibleAt(pos + 1); if (t == head) t = meant;
            if (t != meant) localIntent++;
            Op o = new Op(DEL, t.id, 0, ' ', 0); integrate(o); return o;
        }
        String text() { StringBuilder sb = new StringBuilder(); for (Node n = head.next; n != null; n = n.next) if (!n.deleted) sb.append(n.ch); return sb.toString(); }
        String full() { StringBuilder sb = new StringBuilder(); for (Node n = head.next; n != null; n = n.next) sb.append(n.ch).append(n.deleted ? "\u0336" : ""); return sb.toString(); }
        List<Long> ids() { List<Long> l = new ArrayList<>(); for (Node n = head.next; n != null; n = n.next) l.add(n.id); return l; }
    }

    // ---------- 1. the demo ----------
    static void demo() {
        System.out.println("1. Demo");
        Replica a = new Replica(1), b = new Replica(2);
        List<Op> start = new ArrayList<>(); start.add(a.localInsert(0, 'a')); start.add(a.localInsert(1, 'b'));
        for (Op o : start) b.receive(o);
        System.out.printf("   both copies: %s (ids a=%s, b=%s)%n", b.text(), name(start.get(0).id), name(start.get(1).id));
        Op x = a.localInsert(1, 'X'), y = b.localInsert(1, 'Y');
        System.out.printf("   site 1 types X after a: id %s, parent a -> %s | site 2 types Y after a: id %s, parent a -> %s%n", name(x.id), a.text(), name(y.id), b.text());
        Op d = b.localDelete(2), z = a.localInsert(3, 'Z');
        System.out.printf("   site 2 deletes b -> %s | site 1 types Z after b: id %s, parent b -> %s%n", b.text(), name(z.id), a.text());
        a.receive(y); a.receive(d); b.receive(z); b.receive(x);       // site 2 gets Z before X, and Z's parent b is a tombstone there
        System.out.printf("   site 1 receives Y, del b -> %s | site 2 receives Z, then X -> %s%n", a.text(), b.text());
        System.out.printf("   with tombstones: site 1 %s, site 2 %s (X and Y share parent a: the greater id %s goes first)%n", a.full(), b.full(), name(Math.max(x.id, y.id)));
        Replica c = new Replica(3); c.receive(z); int p1 = c.pending.size(); c.receive(d); int p2 = c.pending.size(); c.receive(x);
        System.out.printf("   a new site 3 gets Z first: held (pending %d, its parent b is unknown); then del b: held (pending %d); then X: held (pending %d)%n", p1, p2, c.pending.size());
        for (Op o : start) c.receive(o); c.receive(y);
        System.out.printf("   site 3 after a, b, Y arrive: %s, pending %d%n", c.text(), c.pending.size());
        Replica p = new Replica(1), q = new Replica(2); Op root = p.localInsert(0, '|'); q.receive(root);
        List<Op> ps = new ArrayList<>(), qs = new ArrayList<>();
        for (char ch : "cat".toCharArray()) ps.add(p.localInsert(ps.size() + 1, ch));
        for (char ch : "dog".toCharArray()) qs.add(q.localInsert(qs.size() + 1, ch));
        for (Op o : qs) p.receive(o);
        for (int i = ps.size() - 1; i >= 0; i--) q.receive(ps.get(i));   // even in reverse order (held until parents arrive)
        System.out.printf("   two words typed at the same spot at once: site 1 %s, site 2 %s (never interleaved letter by letter)%n", p.text(), q.text());
    }

    // ---------- 2. every causal order of small histories gives the same sequence ----------
    static long[] orders() {
        Random r = new Random(107); long histories = 0, orders = 0, bad = 0;
        for (int h = 0; h < 300; h++) {
            Replica[] rs = { new Replica(1), new Replica(2), new Replica(3) }; List<Op> ops = new ArrayList<>(); List<List<Op>> seen = new ArrayList<>();
            for (int i = 0; i < 3; i++) seen.add(new ArrayList<>());
            int target = 5 + r.nextInt(3);
            while (ops.size() < target) {
                int s = r.nextInt(3);
                if (r.nextInt(3) == 0) { int from = r.nextInt(3); for (Op o : seen.get(from)) if (!seen.get(s).contains(o)) { rs[s].receive(o); seen.get(s).add(o); } continue; }
                Op o = rs[s].visible > 0 && r.nextInt(10) < 3 ? rs[s].localDelete(r.nextInt(rs[s].visible)) : rs[s].localInsert(r.nextInt(rs[s].visible + 1), (char) ('a' + ops.size()));
                ops.add(o); seen.get(s).add(o);
            }
            histories++; Set<String> results = new HashSet<>(); long[] cnt = {0};
            permute(ops, new boolean[ops.size()], new ArrayList<>(), results, cnt);
            orders += cnt[0]; if (results.size() > 1) bad++;
        }
        return new long[] {histories, orders, bad};
    }
    static boolean ready(Op o, List<Op> done) {
        long need = o.type == INS ? o.parent : o.id; if (need == 0) return true;
        for (Op d : done) if (d.type == INS && d.id == need) return true;
        return false;
    }
    static void permute(List<Op> ops, boolean[] used, List<Op> done, Set<String> results, long[] cnt) {
        if (done.size() == ops.size()) {
            Replica x = new Replica(9); for (Op o : done) x.receive(o);
            results.add(x.full() + "|" + x.ids() + "|" + x.pending.size()); cnt[0]++; return;
        }
        for (int i = 0; i < ops.size(); i++) if (!used[i] && ready(ops.get(i), done)) {
            used[i] = true; done.add(ops.get(i)); permute(ops, used, done, results, cnt); done.remove(done.size() - 1); used[i] = false;
        }
    }

    // ---------- 3. random worlds: every replica sends every edit to every other one ----------
    record World(String name, int sites, int ticks, double rate, int maxDelay, double dup, boolean hotspot, int offFrom, int offTo, long seed) {}
    static final World[] WORLDS = {
        new World("pair", 2, 1200, 0.5, 5, 0, false, -1, -1, 1071),
        new World("team", 5, 1000, 0.3, 30, 0.05, false, -1, -1, 1072),
        new World("hotspot", 4, 1000, 0.3, 20, 0.02, true, -1, -1, 1073),
        new World("offline", 3, 1500, 0.3, 10, 0, false, 300, 1100, 1074) };
    static StringBuilder dump;
    record Ev(long time, long seq, int to, Op op) {}

    static long[] run(World w, boolean print) {
        Random r = new Random(w.seed); Replica[] rs = new Replica[w.sites]; for (int i = 0; i < w.sites; i++) rs[i] = new Replica(i + 1);
        PriorityQueue<Ev> q = new PriorityQueue<>(Comparator.comparingLong(Ev::time).thenComparingLong(Ev::seq)); long seq = 0;
        List<Op> all = new ArrayList<>(); long maxPending = 0, deliveries = 0;
        for (int t = 0; ; t++) {
            while (!q.isEmpty() && q.peek().time <= t) { Ev e = q.poll(); rs[e.to].receive(e.op); deliveries++; maxPending = Math.max(maxPending, rs[e.to].pending.size()); }
            if (t >= w.ticks) { if (q.isEmpty()) break; continue; }
            for (int s = 0; s < w.sites; s++) {
                if (r.nextDouble() >= w.rate) continue;
                Replica me = rs[s]; Op o;
                if (me.visible > 0 && r.nextDouble() < 0.4) o = me.localDelete(r.nextInt(me.visible));
                else o = me.localInsert(w.hotspot ? me.visible / 2 : r.nextInt(me.visible + 1), (char) ('a' + r.nextInt(26)));
                all.add(o);
                for (int to = 0; to < w.sites; to++) {
                    if (to == s) continue;
                    int copies = r.nextDouble() < w.dup ? 2 : 1;
                    for (int c = 0; c < copies; c++) {
                        long at = t + 1 + r.nextInt(w.maxDelay);
                        if ((s == 0 || to == 0) && t >= w.offFrom && t < w.offTo) at = w.offTo + 1 + r.nextInt(w.maxDelay);   // site 0 is offline
                        q.add(new Ev(at, seq++, to, o));
                    }
                }
            }
        }
        // checks
        Map<Long, Op> ins = new LinkedHashMap<>(); Set<Long> del = new HashSet<>();
        for (Op o : all) if (o.type == INS) ins.put(o.id, o); else del.add(o.id);
        List<Long> ref = rs[0].ids(); String refFull = rs[0].full(); long differing = 0, intent = 0, missing = 0, extra = 0, stuck = 0, local = 0;
        for (Replica x : rs) {
            if (!x.ids().equals(ref) || !x.full().equals(refFull)) differing++;
            Map<Long, Integer> pos = new HashMap<>(); int i = 0; for (long id : x.ids()) pos.putIfAbsent(id, i++);
            for (Op o : ins.values()) {
                Integer me = pos.get(o.id), lp = o.parent == 0 ? Integer.valueOf(-1) : pos.get(o.parent), rp = o.right == -1 ? Integer.valueOf(Integer.MAX_VALUE) : pos.get(o.right);
                if (me != null && ((lp != null && lp >= me) || (rp != null && rp <= me))) intent++;
            }
            Map<Long, Integer> vis = new HashMap<>(); for (Node n = x.head.next; n != null; n = n.next) if (!n.deleted) vis.merge(n.id, 1, Integer::sum);
            for (long id : ins.keySet()) if (!del.contains(id) && !vis.containsKey(id)) missing++;
            for (Map.Entry<Long, Integer> e : vis.entrySet()) extra += del.contains(e.getKey()) || !ins.containsKey(e.getKey()) ? e.getValue() : e.getValue() - 1;
            stuck += x.pending.size(); local += x.localIntent;
        }
        long tomb = 0; for (Node n = rs[0].head.next; n != null; n = n.next) if (n.deleted) tomb++;
        if (print) {
            System.out.printf("   %-8s %d sites, %,5d edits (%,d inserts), %,6d deliveries (delays 1-%d%s%s): final text %,d chars + %,d tombstones; most edits held at once %d%n",
                w.name, w.sites, all.size(), ins.size(), deliveries, w.maxDelay, w.dup > 0 ? String.format(", %.0f%% sent twice", 100 * w.dup) : "",
                w.offFrom >= 0 ? String.format(", site 1 offline ticks %d-%d", w.offFrom, w.offTo) : "", rs[0].visible, tomb, maxPending);
            System.out.printf("            replicas differing %d, inserts out of place %d, missing %d, extra %d, edits stuck %d, local edits that missed %d%n", differing, intent, missing, extra, stuck, local);
        }
        if (dump != null) {
            dump.append("W ").append(w.name).append(' ').append(w.sites).append('\n');
            for (Op o : all) dump.append(o.type == INS ? "I " + o.id + " " + o.parent + " " + o.right + " " + (int) o.ch : "D " + o.id).append('\n');
            for (Replica x : rs) {
                dump.append("R ").append(x.site);
                for (Node n = x.head.next; n != null; n = n.next) dump.append(' ').append(n.id).append(n.deleted ? "d" : "");
                dump.append('\n');
            }
            dump.append("C ").append(differing).append(' ').append(intent).append(' ').append(missing).append(' ').append(extra).append(' ').append(stuck).append(' ').append(local).append('\n');
        }
        return new long[] {differing, intent, missing, extra, stuck, local};
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {                                     // dump mode for xcheck.py: java RGALab DIR
            java.nio.file.Path dir = java.nio.file.Path.of(args[0]); java.nio.file.Files.createDirectories(dir);
            for (Bug b : Bug.values()) { bug = b; dump = new StringBuilder(); for (World w : WORLDS) run(w, false); java.nio.file.Files.writeString(dir.resolve(b + ".txt"), dump); }
            return;
        }
        demo();
        long[] o = orders();
        System.out.printf("2. Every causal delivery order of %d random histories (5-7 edits from 3 sites): %,d orders replayed, histories with more than one result %d%n", o[0], o[1], o[2]);
        System.out.println("3. Random worlds (every edit sent to every other replica; random delays, so edits arrive out of order):");
        boolean pass = true; for (World w : WORLDS) for (long v : run(w, true)) if (v != 0) pass = false;
        System.out.println("   checks: " + (pass ? "all pass" : "FAILED"));
        System.out.println("4. Planted bugs (each must break order independence or a world check):");
        int caught = 0; Bug[] bugs = Arrays.copyOfRange(Bug.values(), 1, Bug.values().length);
        for (Bug b : bugs) {
            bug = b; long ob = orders()[2]; int failing = 0; long[] sum = new long[6];
            for (World w : WORLDS) { long[] res = run(w, false); boolean f = false; for (int i = 0; i < 6; i++) { sum[i] += res[i]; if (res[i] != 0) f = true; } if (f) failing++; }
            bug = Bug.NONE; boolean c = ob > 0 || failing > 0; if (c) caught++;
            System.out.printf("   %-24s histories with several results %3d; worlds failing %d of 4 (differing %d, out of place %,d, missing %,d, extra %,d, stuck %,d, local %,d)%s%n",
                b, ob, failing, sum[0], sum[1], sum[2], sum[3], sum[4], sum[5], c ? "" : " NOT CAUGHT");
        }
        System.out.printf("   %d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
1. Demo
   both copies: ab (ids a=1.1, b=2.1)
   site 1 types X after a: id 3.1, parent a -> aXb | site 2 types Y after a: id 3.2, parent a -> aYb
   site 2 deletes b -> aY | site 1 types Z after b: id 4.1, parent b -> aXbZ
   site 1 receives Y, del b -> aYXZ | site 2 receives Z, then X -> aYXZ
   with tombstones: site 1 aYXb̶Z, site 2 aYXb̶Z (X and Y share parent a: the greater id 3.2 goes first)
   a new site 3 gets Z first: held (pending 1, its parent b is unknown); then del b: held (pending 2); then X: held (pending 3)
   site 3 after a, b, Y arrive: aYXZ, pending 0
   two words typed at the same spot at once: site 1 |dogcat, site 2 |dogcat (never interleaved letter by letter)
2. Every causal delivery order of 300 random histories (5-7 edits from 3 sites): 117,671 orders replayed, histories with more than one result 0
3. Random worlds (every edit sent to every other replica; random delays, so edits arrive out of order):
   pair     2 sites, 1,196 edits (722 inserts),  1,196 deliveries (delays 1-5): final text 252 chars + 470 tombstones; most edits held at once 1
            replicas differing 0, inserts out of place 0, missing 0, extra 0, edits stuck 0, local edits that missed 0
   team     5 sites, 1,485 edits (906 inserts),  6,252 deliveries (delays 1-30, 5% sent twice): final text 357 chars + 549 tombstones; most edits held at once 10
            replicas differing 0, inserts out of place 0, missing 0, extra 0, edits stuck 0, local edits that missed 0
   hotspot  4 sites, 1,201 edits (711 inserts),  3,668 deliveries (delays 1-20, 2% sent twice): final text 244 chars + 467 tombstones; most edits held at once 7
            replicas differing 0, inserts out of place 0, missing 0, extra 0, edits stuck 0, local edits that missed 0
   offline  3 sites, 1,430 edits (866 inserts),  2,860 deliveries (delays 1-10, site 1 offline ticks 300-1100): final text 345 chars + 521 tombstones; most edits held at once 152
            replicas differing 0, inserts out of place 0, missing 0, extra 0, edits stuck 0, local edits that missed 0
   checks: all pass
4. Planted bugs (each must break order independence or a world check):
   TIE_IGNORES_SITE         histories with several results 293; worlds failing 4 of 4 (differing 10, out of place 126, missing 0, extra 0, stuck 0, local 0)
   NO_SKIP                  histories with several results 300; worlds failing 4 of 4 (differing 10, out of place 1,128, missing 0, extra 0, stuck 0, local 0)
   SKIP_SMALLER             histories with several results   0; worlds failing 4 of 4 (differing 0, out of place 11,243, missing 0, extra 0, stuck 0, local 3,149)
   CLOCK_NOT_MERGED         histories with several results   0; worlds failing 4 of 4 (differing 0, out of place 1,348, missing 0, extra 0, stuck 0, local 310)
   DELETE_UNLINKS           histories with several results  47; worlds failing 4 of 4 (differing 10, out of place 0, missing 1,779, extra 1, stuck 7,774, local 0)
   NO_CAUSAL_BUFFER         histories with several results   0; worlds failing 3 of 4 (differing 9, out of place 895, missing 0, extra 0, stuck 0, local 0)
   EARLY_DELETE_DROPPED     histories with several results   0; worlds failing 3 of 4 (differing 9, out of place 0, missing 0, extra 151, stuck 0, local 0)
   NOT_IDEMPOTENT           histories with several results   0; worlds failing 2 of 4 (differing 7, out of place 186, missing 0, extra 220, stuck 0, local 92)
   INDEX_COUNTS_TOMBSTONES  histories with several results   0; worlds failing 4 of 4 (differing 0, out of place 0, missing 0, extra 0, stuck 0, local 5,182)
   9/9 planted bugs caught
```

**The Python re-check** (`xcheck.py`): `java RGALab DIR` writes one file per bug setting with every edit (`I id parent right char`, `D id`), each replica's final node list (`R site id id d …`, `d` = tombstone) and the lab's counts (`C`); Python rebuilds the order as a tree and checks:

```python
# Independent check of RGALab's dumps (java RGALab DIR). The order of an RGA is rebuilt here a different way: as a tree
# (each character a child of the character it was typed after, siblings by descending id), read in preorder.
import sys, os
d = sys.argv[1]; S = 64
bugs = ['NONE', 'TIE_IGNORES_SITE', 'NO_SKIP', 'SKIP_SMALLER', 'CLOCK_NOT_MERGED', 'DELETE_UNLINKS', 'NO_CAUSAL_BUFFER', 'EARLY_DELETE_DROPPED', 'NOT_IDEMPOTENT', 'INDEX_COUNTS_TOMBSTONES']

def worlds(path):
    cur = None
    for line in open(path):
        f = line.split()
        if f[0] == 'W': cur = {'name': f[1], 'ins': {}, 'order': [], 'dels': set(), 'reps': [], 'c': None}; continue
        if f[0] == 'I':
            i, p, r, ch = map(int, f[1:]); cur['ins'].setdefault(i, (p, r, ch)); cur['order'].append(i)
        elif f[0] == 'D': cur['dels'].add(int(f[1]))
        elif f[0] == 'R': cur['reps'].append([(int(t.rstrip('d')), t.endswith('d')) for t in f[2:]])
        else: cur['c'] = list(map(int, f[1:])); yield cur

def tree_order(ins):
    kids = {}
    for i, (p, r, ch) in ins.items(): kids.setdefault(p, []).append(i)
    out, stack = [], sorted(kids.get(0, []))            # ascending, so the greatest id is popped first
    while stack:
        x = stack.pop(); out.append(x); stack.extend(sorted(kids.get(x, [])))
    return out

def counts(w):
    ins, dels, reps = w['ins'], w['dels'], w['reps']; ref = reps[0]
    differing = sum(1 for r in reps if r != ref); intent = missing = extra = 0
    for r in reps:
        pos = {}
        for k, (i, _) in enumerate(r): pos.setdefault(i, k)
        for i, (p, rt, ch) in ins.items():
            if i not in pos: continue
            lp = -1 if p == 0 else pos.get(p); rp = 10**9 if rt == -1 else pos.get(rt)
            if (lp is not None and lp >= pos[i]) or (rp is not None and rp <= pos[i]): intent += 1
        vis = {}
        for i, dd in r:
            if not dd: vis[i] = vis.get(i, 0) + 1
        missing += sum(1 for i in ins if i not in dels and i not in vis)
        extra += sum(v if (i in dels or i not in ins) else v - 1 for i, v in vis.items())
    return [differing, intent, missing, extra]

for b in bugs:
    tot = [0] * 4; tree_bad = lam = tomb = 0; eq = 0; nw = 0; reps = chars = 0; c6 = [0] * 6
    for w in worlds(os.path.join(d, b + '.txt')):
        nw += 1; mine = counts(w); tot = [a + x for a, x in zip(tot, mine)]; eq += mine == w['c'][:4]; c6 = [a + x for a, x in zip(c6, w['c'])]
        t = tree_order(w['ins'])
        for r in w['reps']:
            reps += 1; chars += len(r)
            if [i for i, _ in r] != t: tree_bad += 1
            if {i for i, dd in r if dd} != (w['dels'] & set(w['ins'])): tomb += 1
        lam += sum(1 for i, (p, r_, ch) in w['ins'].items() if p != 0 and i // S <= p // S)
    flagged = any(tot) or tree_bad or tomb or lam
    if b == 'NONE':
        print(f'correct: {nw} worlds, {reps} replicas, {chars:,} nodes: replicas differing from the tree order {tree_bad}, tombstone sets wrong {tomb}, '
              f'children not newer than their parent {lam}; differing/out of place/missing/extra {tot}; equal to the lab\'s counts in {eq}/{nw} worlds')
    else:
        print(f'{b:24s} differing {tot[0]}, out of place {tot[1]:,}, missing {tot[2]:,}, extra {tot[3]:,} (lab\'s counts equal in {eq}/{nw} worlds); '
              f'replicas not in tree order {tree_bad}, tombstone sets wrong {tomb}, children not newer than parent {lam} -> {"flagged" if flagged else "not flagged here (the lab: stuck " + str(c6[4]) + ", local " + str(c6[5]) + ")"}')
```

```text
correct: 4 worlds, 14 replicas, 11,416 nodes: replicas differing from the tree order 0, tombstone sets wrong 0, children not newer than their parent 0; differing/out of place/missing/extra [0, 0, 0, 0]; equal to the lab's counts in 4/4 worlds
TIE_IGNORES_SITE         differing 10, out of place 126, missing 0, extra 0 (lab's counts equal in 4/4 worlds); replicas not in tree order 13, tombstone sets wrong 0, children not newer than parent 0 -> flagged
NO_SKIP                  differing 10, out of place 1,128, missing 0, extra 0 (lab's counts equal in 4/4 worlds); replicas not in tree order 14, tombstone sets wrong 0, children not newer than parent 0 -> flagged
SKIP_SMALLER             differing 0, out of place 11,243, missing 0, extra 0 (lab's counts equal in 4/4 worlds); replicas not in tree order 14, tombstone sets wrong 0, children not newer than parent 0 -> flagged
CLOCK_NOT_MERGED         differing 0, out of place 1,348, missing 0, extra 0 (lab's counts equal in 4/4 worlds); replicas not in tree order 14, tombstone sets wrong 0, children not newer than parent 360 -> flagged
DELETE_UNLINKS           differing 10, out of place 0, missing 1,779, extra 1 (lab's counts equal in 4/4 worlds); replicas not in tree order 14, tombstone sets wrong 14, children not newer than parent 0 -> flagged
NO_CAUSAL_BUFFER         differing 9, out of place 895, missing 0, extra 0 (lab's counts equal in 4/4 worlds); replicas not in tree order 12, tombstone sets wrong 0, children not newer than parent 0 -> flagged
EARLY_DELETE_DROPPED     differing 9, out of place 0, missing 0, extra 151 (lab's counts equal in 4/4 worlds); replicas not in tree order 0, tombstone sets wrong 12, children not newer than parent 0 -> flagged
NOT_IDEMPOTENT           differing 7, out of place 186, missing 0, extra 220 (lab's counts equal in 4/4 worlds); replicas not in tree order 9, tombstone sets wrong 0, children not newer than parent 0 -> flagged
INDEX_COUNTS_TOMBSTONES  differing 0, out of place 0, missing 0, extra 0 (lab's counts equal in 4/4 worlds); replicas not in tree order 0, tombstone sets wrong 0, children not newer than parent 0 -> not flagged here (the lab: stuck 0, local 5182)
```

- The correct code: 14 replicas over 4 worlds, 11,416 nodes, every replica exactly in tree order, tombstones exactly the deleted ids, every character newer than its parent; Python's recount equals the lab's in all 4 worlds.
- 8 of 9 planted bugs are flagged by Python's own checks, with the lab's exact counts. `INDEX_COUNTS_TOMBSTONES` isn't: every replica is consistent and in tree order; the bug is that the **author** chose the wrong parent, which only the lab's local check can see (5,182), because the dump doesn't record where the author meant to type.

## 8. How the built-in pieces work inside
> **In one line:** a hand-written singly linked list holds the sequence, a `HashMap<Long, Node>` finds any id in O(1), an `ArrayList` holds early edits, and a `PriorityQueue` is the network.

- **The linked list** makes inserting after a known node O(1): no shifting like `StringBuilder.insert` (Day 106's cost). The price is finding a **visible position**: a walk from the start, O(n) (section 10). Real editors index the list with a balanced tree or a B-tree of runs that stores visible counts per subtree (Yjs and Automerge do something like this, as I know them).
- **`HashMap<Long, Node>`**: the id packed in a `long` (`counter × 64 + site`) is boxed to `Long` as the key; `hashCode` is `(int)(value ^ (value >>> 32))`. Lookups are tens of nanoseconds.
- **Packing the id**: counter first, site in the low 6 bits, so one `long` comparison is the `(counter, site)` order. 64 sites is enough here; real systems use bigger site ids (random 64-bit actor ids in Automerge, as I know it) and compare pairs.
- **`ArrayList<Op>` with an `Iterator`** for the held edits: `it.remove()` while iterating is the safe way to drop applied edits; the outer loop repeats until a pass applies nothing, because applying one held edit can unblock another.
- **`PriorityQueue` with `comparingLong(time).thenComparingLong(seq)`** orders deliveries; the sequence number makes ties deterministic, which is what makes the run repeatable. Unlike Day 106, nothing keeps a channel in order: the CRDT doesn't need it.

## 9. Dry run: the demo
> **In one line:** "ab" on two sites; site 1 types X after a, site 2 types Y after a and deletes b, site 1 types Z after b; deliveries cross.

1. **Ids:** a = 1.1, b = 2.1 (counter.site). Site 1's X gets 3.1 (one more than the largest counter it has seen, 2); site 2's Y gets 3.2.
2. **Site 1 receives Y (3.2), parent a:** after a comes X (3.1); is 3.1 greater than 3.2? No, so Y goes right after a: "aYXb…". Then del b: b becomes a tombstone. Text "aYXZ".
3. **Site 2 receives Z (4.1), parent b:** b is a tombstone on site 2 but still in the list, so Z goes after it. Then X (3.1), parent a: after a comes Y (3.2), greater, so skip it; next is b (2.1), smaller, so X goes after Y: "aYX b̶ Z". Same text, same tombstone.
4. **A new site 3 gets Z, del b and X first:** none of their parents or targets is there, so all three are held (1, 2, 3). When a, b and Y arrive, the held edits apply one after another: "aYXZ", nothing held.
5. **"cat" and "dog" typed after `|` at once:** c (2.1) and d (2.2) are both children of `|`; d's id is greater, so the whole "dog" branch comes first on both sites: "|dogcat", even when site 2 receives "cat" in reverse order (t and a are held until c arrives).

**The random worlds** (section 3 of the output): all four pass. Tombstones are 60% to 66% of the nodes at the end (for example 252 visible characters and 470 tombstones in "pair"), because 40% of edits are deletes. The offline site had up to 152 edits held at once when it came back, and they all applied in dependency order.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Timings for RGALab's replica (times change on every run). Run: javac RGALab.java RGATimed.java && java RGATimed
public class RGATimed {
    static long sink;
    static RGALab.Op ins(long id, long parent, char ch) { return new RGALab.Op(RGALab.INS, id, parent, ch, -1); }
    public static void main(String[] a) {
        int n = 200_000; Random r = new Random(7);
        RGALab.Op[] chain = new RGALab.Op[n], rand = new RGALab.Op[n];
        for (int i = 0; i < n; i++) { long id = (i + 1L) * 64 + 2; chain[i] = ins(id, i == 0 ? 0 : i * 64L + 2, 'x'); rand[i] = ins(id, i == 0 ? 0 : (1 + r.nextInt(i)) * 64L + 2, 'y'); }
        double tc = 0, tr = 0;
        for (int round = 0; round < 6; round++) {
            long t0 = System.nanoTime(); RGALab.Replica x = new RGALab.Replica(1); for (RGALab.Op o : chain) x.receive(o); long t1 = System.nanoTime(); sink += x.visible;
            RGALab.Replica y = new RGALab.Replica(1); for (RGALab.Op o : rand) y.receive(o); long t2 = System.nanoTime(); sink += y.visible;
            if (round >= 3) { tc += (t1 - t0) / (double) n / 3; tr += (t2 - t1) / (double) n / 3; }
        }
        System.out.printf("remote insert, typing in a row (each after the previous character), 200,000 inserts: %.0f ns each%n", tc);
        System.out.printf("remote insert after a random earlier character, 200,000 inserts: %.0f ns each%n", tr);
        for (int size : new int[] {10_000, 100_000, 1_000_000}) {
            RGALab.Replica x = new RGALab.Replica(1);
            for (int i = 0; i < size; i++) x.receive(ins((i + 1L) * 64 + 2, i == 0 ? 0 : i * 64L + 2, 'z'));
            int reps = 20_000_000 / size; long best = Long.MAX_VALUE;
            for (int round = 0; round < 5; round++) {
                long t0 = System.nanoTime(); for (int k = 0; k < reps; k++) sink += x.visibleAt(x.visible / 2).id; long el = (System.nanoTime() - t0) / reps; best = Math.min(best, el);
            }
            System.out.printf("finding the visible character in the middle of a %,d-character document (a walk from the start): %,d ns%n", size, best);
        }
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
remote insert, typing in a row (each after the previous character), 200,000 inserts: 112 ns each
remote insert after a random earlier character, 200,000 inserts: 275 ns each
finding the visible character in the middle of a 10,000-character document (a walk from the start): 7,764 ns
finding the visible character in the middle of a 100,000-character document (a walk from the start): 79,456 ns
finding the visible character in the middle of a 1,000,000-character document (a walk from the start): 1,048,647 ns
(sink true)
```

Over 7 runs (6 before the build, plus the pasted one):
- **A remote insert** costs 102–156 ns when typing in a row and 207–275 ns after a random earlier character: one `HashMap` lookup, usually no skipping, one new node and one boxed key.
- **Finding a visible position by walking** costs 7,748–22,624 ns in a 10,000-character document, 72,016–441,924 ns at 100,000 and 955,207–1,048,647 ns at 1,000,000: every local keystroke pays this in the lab's design. The 100,000 case varied several-fold between runs (it depends on where the nodes sit in memory and in the CPU caches), so read these as orders of magnitude: microseconds at 10,000 characters, about a millisecond at a million. That is the main thing to fix for big documents (an order-statistics tree over the list, section 8).
- **Memory:** each character is a node object (id, character, flag, pointer: about 32 bytes with headers) plus a map entry and a boxed `Long`: roughly 100 bytes per character by my count of the object layouts (not measured), tombstones included, against 1 or 2 bytes in a `String`. Real CRDT libraries store runs of consecutive characters from one author as one item to cut this down, as I know them.

## 11. Extensibility: likely follow-ups
1. **Runs instead of characters:** "site 3 typed 'hello' with counters 10–14 after 7.1" as one item, split only when someone inserts inside it. This is the biggest saving in practice.
2. **Tombstone collection:** a tombstone can be removed once every replica has seen the delete **and** no edit referring to it can still arrive (causal stability); that needs knowing every replica's version vector, which is hard with replicas that go offline for months. Many systems keep tombstones, compress them, or reset the document with a snapshot that all replicas agree on.
3. **Rich text:** formatting as marks attached to id ranges (start id, end id) rather than positions (Peritext describes this for Automerge, as I know it).
4. **Cursors:** store another user's cursor as "after id X": it never needs adjusting, unlike OT positions.
5. **Undo:** undoing my insert is a delete of its id; undoing my delete needs "un-tombstone", which must itself be an ordered operation (for example a counter per character) so that concurrent undo and redo converge.
6. **Sync between replicas:** send version vectors (the highest counter seen per site) and exchange only missing ops; a server can relay and store ops for offline peers without understanding them.

## 12. Common mistakes
1. **Using positions in the ops** (that needs OT).
2. **Ordering ties by counter only** (`TIE_IGNORES_SITE`): copies diverge.
3. **Inserting right after the parent without skipping greater ids** (`NO_SKIP`): copies diverge.
4. **Skipping the wrong way** (`SKIP_SMALLER`): copies may agree but characters land in the wrong place (11,243 out-of-place checks).
5. **Not merging the Lamport counter on receive** (`CLOCK_NOT_MERGED`).
6. **Removing deleted nodes** (`DELETE_UNLINKS`): edits referring to them can never apply.
7. **Applying an orphan somewhere instead of holding it** (`NO_CAUSAL_BUFFER`).
8. **Dropping a delete that arrives before its insert** (`EARLY_DELETE_DROPPED`): deleted text comes back.
9. **Not ignoring duplicates** (`NOT_IDEMPOTENT`).
10. **Counting tombstones when translating a local position** (`INDEX_COUNTS_TOMBSTONES`).
11. **Testing only convergence:** three of the planted bugs converged everywhere and were still wrong.

## 13. Every-corner checklist
- [ ] Insert at the start (parent = root), at the end, after a tombstone.
- [ ] Concurrent inserts after the same parent from 2 and 3 sites (greater id first).
- [ ] An insert whose parent hasn't arrived (held), and a chain of them (each unblocks the next).
- [ ] A delete that arrives before its insert (held, not dropped).
- [ ] The same op delivered twice (ignored), including a duplicate of a deleted character.
- [ ] Two deletes of the same character (one tombstone).
- [ ] Local position with tombstones in between (count visible only).
- [ ] Lamport counter raised on every received insert.
- [ ] A replica offline for a long time, then flooded.
- [ ] Final check: same nodes and tombstones everywhere, each insert between its creation neighbours, nothing missing, nothing twice, nothing held.

## 14. Interview questions with answers
1. **What is a sequence CRDT?** A list type whose replicas converge without coordination: each element gets a unique, ordered id and a position defined relative to other ids, so concurrent edits commute.
2. **How does RGA place a new character?** Right after its parent, skipping every node with a greater id; ids are `(Lamport counter, site)`.
3. **Why does that converge?** The result equals a depth-first walk of the tree of parents with siblings in descending id order, which doesn't depend on arrival order; the Lamport counter guarantees descendants have greater ids than their ancestors, so skipping greater ids skips whole subtrees.
4. **Why keep tombstones?** In-flight edits may refer to a deleted character as their parent; removing it would leave them nowhere to go.
5. **What if an edit arrives before the one it depends on?** Hold it until the dependency arrives; with a server or a log you can also request missing ops by version vector.
6. **What do you do with duplicates?** Ignore an id you already have; deletes are naturally idempotent.
7. **OT or CRDT?** OT: small ops and metadata, needs a central server to order edits (TP1 only), transforms are subtle; Google Docs. CRDT: no server needed, works offline and peer to peer, any order; costs ids and tombstones per character (mitigated with runs and compression); Automerge, Yjs and many local-first apps.
8. **How do you make local editing fast?** Index the list with a tree that keeps visible counts per subtree, so position → node is O(log n); store runs instead of single characters.
9. **How do you test it?** Replay every causal order of small histories; random worlds with reordering, duplicates and offline peers; check convergence **and** intent (neighbours, deleted ids, local placement).

## 15. Scenario-based questions
1. **"Two users' copies differ after a day of offline editing."** Look for ties broken by arrival (no site in the id order) or a missing skip; replay both users' ops in different orders on a test replica to reproduce.
2. **"Text someone deleted reappeared."** A delete that arrived before its insert was dropped; hold deletes until their target arrives.
3. **"After sync, a paragraph appears in the wrong place, but everyone sees the same thing."** The Lamport counter isn't merged on receive, or the skip comparison is reversed; check that every character's counter is larger than its parent's.
4. **"Typing gets slow in a 500-page document."** Position → node walks the list; add an order-statistics tree; also check tombstones (a document edited for years can be mostly tombstones).
5. **"The sync server's storage keeps growing."** It keeps every op forever; snapshot the document state with its version vector and drop ops older than what every active replica has acknowledged.
6. **"A user's keystrokes appear one character to the right of where they typed."** The local position counts tombstones; count visible characters only.

## 16. Quick revision
- Id = (Lamport counter, site); counter = max seen + 1.
- Insert: after parent, skip greater ids; delete: tombstone.
- Hold edits whose parent/target is missing; ignore duplicates.
- Order = DFS of the parent tree, siblings by descending id.
- Local position counts visible characters only.
- Check convergence **and** intent; three bugs converged and were wrong.
- Costs: remote insert about 102–156 ns (typing in a row) to 207–275 ns (random parent); position walk O(n) (955,207–1,048,647 ns at 1M chars); about 100 bytes per character in this design.
