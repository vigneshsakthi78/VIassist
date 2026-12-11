# System Design Day 21: Design collaborative editing like Google Docs (requirements, estimates, API, data model, high-level design, why naive merging breaks, operational transformation (OT) with a full transform function, the server-ordered OT protocol with one op in flight, CRDTs with a working RGA list, OT vs CRDT, the op log with snapshots and version history, cursors and presence, one owner server per document, offline editing, permissions, failures)

**Goal:**
- Design the system end to end: many people type into the same document at the same time, every keystroke shows instantly on the typist's screen, everyone else sees it within a fraction of a second, and **all copies end up exactly the same**, even when edits cross on the network.
- Understand the one truly hard part: **merging concurrent edits so all copies converge** while keeping each person's intention. Learn both standard answers: **OT** (rewrite the incoming edit so it fits) and **CRDT** (give every character an id so order never depends on arrival).
- Size it with numbers, and answer the follow-ups: version history, offline mode, cursors, a document with 200 editors, a server crash mid-edit.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 with fixed inputs or fixed random seeds, and the real outputs are pasted under it: the estimates, an OT transform function checked on 200,000 random pairs, a server + 3 clients OT simulation checked over 3,000 random network timings, and an RGA CRDT checked over 2,000 random 3-site runs. Each simulation also runs a **broken version** (one rule removed) to show the rule matters.
- Product facts are as I know them from public talks and papers, not re-read online today: Google Docs uses OT with a central server (its lineage goes back to the Jupiter system and Google Wave); Yjs and Automerge are popular open-source CRDT libraries; Figma described a server-authoritative design that borrows CRDT ideas. The OT and CRDT code here is a teaching version (plain text, insert and delete only), not a copy of any product.

---

## 1. The problem
> **In one line:** let several people edit the same document live, show their changes and cursors to each other quickly, keep every copy identical, and keep a full history.
>
> **Picture:** three kids colouring the same picture through three photocopies. Each colours their own copy right away, then shouts "I coloured square 5 red!". If one kid had added a new row at the top first, "square 5" now means a different square on the others' copies. The whole design is about making those shouted messages land on the right square.

Why it's hard:
- Every user must see **their own typing instantly** (no waiting for the server), so copies **disagree for a while**.
- Edits are described by **positions**, and positions shift whenever someone inserts or deletes before them.
- The network **reorders and delays** messages; two edits can be made at the same moment on two copies that each did not know about the other (they are **concurrent**).
- The goal is **convergence** (all copies equal once all messages arrive) plus **intention preservation** (my "insert after 'c'" still lands after 'c').

## 2. Key definitions
> **In one line:** the words this day uses, in plain language.
>
> **Picture:** the sticker sheet before a craft lesson.

| Term | Meaning in plain words |
|---|---|
| Operation (op) | One edit, e.g. `ins(3,"X")` = insert X at position 3, `del(2,4)` = delete 4 characters starting at position 2. |
| Replica / copy | One person's (or the server's) version of the document. |
| Concurrent edits | Two edits where neither author had seen the other's edit when making it. |
| Convergence | Once every replica has applied every op, all replicas hold the same text. |
| Intention preservation | An op does what its author meant even after other edits moved things around. |
| OT (operational transformation) | Before applying a remote op, **rewrite** it against the concurrent ops you already applied (shift its position, shrink a delete...). |
| `transform(a, b)` | Returns a version of `a` that can run **after** `b`, when `a` and `b` were both made on the same text. |
| TP1 | The rule a transform must satisfy: `apply(apply(S, a), transform(b, a)) == apply(apply(S, b), transform(a, b))`. |
| Revision (rev) | The server's counter: how many ops it has accepted. "My op is based on rev 41" means "I had seen 41 ops when I made it". |
| In-flight op | The op a client sent and is waiting to see acknowledged. |
| CRDT | Conflict-free replicated data type: a data structure whose merge always converges, whatever the delivery order, without a central rewriter. |
| RGA | Replicated growable array: a list CRDT where every character has a unique id and points to the character it was inserted after. |
| Lamport clock | A counter each site keeps: bump it for every own op, and jump to `max(mine, seen)` on every received op. Gives ids that order causally. |
| Tombstone | A deleted element that stays (hidden) so other ops can still point at it. |
| Snapshot | The full document text at some revision, so loading does not replay the whole history. |
| Presence | Who is in the document right now, and where their cursor and selection are. |
| WebSocket | A long-lived two-way connection between browser and server; used to push ops both ways. |

## 3. Step 1: requirements
> **In one line:** decide what we build before drawing boxes.
>
> **Picture:** the shopping list before the shop.

Functional:
- Create, open, edit, share a document (owner, editor, commenter, viewer).
- Real-time co-editing: my typing is local-instant; others see it in well under a second.
- See others' cursors and selections (presence).
- Version history: see and restore older versions.
- Comments anchored to text ranges (follow along when text moves).
- Offline editing that merges when back online (stretch goal).

Non-functional:
- **Convergence is non-negotiable**: a document that differs between two users is a data-loss bug.
- Low latency: remote edits visible in about 100–500 ms.
- Durable: an acknowledged op is never lost.
- Highly available for reading; for writing, a short pause on a server failover is acceptable (seconds), losing acknowledged edits is not.
- Scale: tens of millions of daily editors; most documents have 1–3 editors at once, a few have hundreds.

Out of scope today: rich formatting details (bold spans, tables), spreadsheets, full-text search across documents (mention only).

## 4. Step 2: estimates
> **In one line:** turn assumptions into the numbers that pick the design.
>
> **Picture:** counting the guests before buying chairs.

```java
public class DocsEstimates {                                                 // back-of-envelope numbers; every input is an assumption printed with it
    public static void main(String[] args) {
        long dau = 50_000_000L;                 // daily active editors (assumed)
        double minutesEditing = 30;             // per user per day (assumed)
        double peakFactor = 3;                  // peak hour vs average (assumed)
        double opsPerSecActive = 0.5;           // batched ops sent per active editor per second (client batches keystrokes)
        int bytesPerOp = 100;                   // op + ids + revision + timestamp in the log (assumed)
        double avgConcurrent = dau * minutesEditing / (24 * 60);
        double peakConcurrent = avgConcurrent * peakFactor;
        double peakOps = peakConcurrent * opsPerSecActive;
        double avgOps = avgConcurrent * opsPerSecActive;
        double logBytesPerDay = avgOps * 86_400 * bytesPerOp;
        System.out.printf("average concurrent editors = %,.0f%n", avgConcurrent);
        System.out.printf("peak concurrent editors    = %,.0f%n", peakConcurrent);
        System.out.printf("peak ops/s                 = %,.0f%n", peakOps);
        System.out.printf("op log per day             = %,.1f TB (before compaction)%n", logBytesPerDay / 1e12);
        int connsPerServer = 50_000;            // open WebSockets one edge server holds (assumed)
        System.out.printf("WebSocket servers at peak  = %,.0f (at %,d connections each)%n", Math.ceil(peakConcurrent / connsPerServer), connsPerServer);

        System.out.println();
        System.out.println("snapshot interval K | avg ops replayed on open | worst | snapshots kept for a 1,000,000-op doc | snapshot bytes (50 KB doc)");
        long lifetimeOps = 1_000_000; int docBytes = 50_000;
        for (int k : new int[]{ 10, 100, 1_000, 10_000 }) {
            double avgReplay = (k - 1) / 2.0;   // ops since the last snapshot, uniform over the interval
            long snaps = lifetimeOps / k;
            System.out.printf("%19d | %24.1f | %5d | %37d | %,.0f MB%n", k, avgReplay, k - 1, snaps, snaps * (double) docBytes / 1e6);
        }
    }
}
```

Real output (JDK 21):

```text
average concurrent editors = 1,041,667
peak concurrent editors    = 3,125,000
peak ops/s                 = 1,562,500
op log per day             = 4.5 TB (before compaction)
WebSocket servers at peak  = 63 (at 50,000 connections each)

snapshot interval K | avg ops replayed on open | worst | snapshots kept for a 1,000,000-op doc | snapshot bytes (50 KB doc)
                 10 |                      4.5 |     9 |                                100000 | 5,000 MB
                100 |                     49.5 |    99 |                                 10000 | 500 MB
               1000 |                    499.5 |   999 |                                  1000 | 50 MB
              10000 |                   4999.5 |  9999 |                                   100 | 5 MB
```

What the numbers say:
- About **1.5 M ops/s at peak** in total, but each document sees only a few ops per second. The load is **wide, not deep**: lots of small independent documents. That means we shard **by document**, and one server can own thousands of documents.
- About **3 M open WebSockets at peak** → tens of connection servers (at an assumed 50 k each). Connections are a bigger fleet concern than CPU.
- The op log grows by **terabytes per day** before compaction, so old history must be **compacted** (keep snapshots, merge old ops into coarser versions).
- The snapshot table shows the trade-off: snapshot more often → faster open, more snapshot storage. **K ≈ 1,000 ops** with only recent snapshots kept (older ones thinned) is a reasonable middle.

## 5. Step 3: the API
> **In one line:** a small REST API for documents, plus a WebSocket for the live edit stream.
>
> **Picture:** the front desk (REST) and the walkie-talkie (WebSocket).

REST:
```text
POST   /docs                              -> {docId}
GET    /docs/{docId}                      -> {title, snapshotText, rev, acl}     (the latest snapshot + ops after it, already applied)
GET    /docs/{docId}/history?before=rev   -> list of versions (rev, author, time)
POST   /docs/{docId}/restore {rev}        -> becomes a NEW op on top (history is never rewritten)
PUT    /docs/{docId}/acl                  -> share settings
```

WebSocket messages (JSON in real life; shown as text here):
```text
client -> server  {type:"op", docId, baseRev: 41, op: ins(10,"hi"), clientOpId: "c7-123"}
server -> author  {type:"ack", rev: 42, clientOpId: "c7-123"}
server -> others  {type:"op", rev: 42, op: ins(10,"hi"), author: "c7"}
client -> server  {type:"cursor", pos: 12, selEnd: 12}                (not stored, throttled)
server -> client  {type:"presence", users:[{name, colour, pos}]}
```
- `baseRev` tells the server which ops the client had seen, so it knows which ops to transform against.
- `clientOpId` makes resends **idempotent**: if the ack is lost and the client resends, the server sees the same id and only re-sends the ack.

## 6. Step 4: the data model
> **In one line:** documents, an append-only op log, periodic snapshots, and access control.
>
> **Picture:** a diary (op log) with a photo of the whole page glued in every few pages (snapshots).

```text
documents(doc_id PK, title, owner_id, created_at, latest_rev, owner_server_lease)
doc_ops(doc_id, rev, author_id, client_op_id, op_blob, created_at,  PK(doc_id, rev))      -- append-only
snapshots(doc_id, rev, content_blob, created_at,  PK(doc_id, rev))                        -- every ~K ops
acl(doc_id, principal_id, role,  PK(doc_id, principal_id))
comments(comment_id PK, doc_id, anchor_start_id, anchor_end_id, author_id, body, resolved)
```
- `doc_ops` is keyed by `(doc_id, rev)`: a **unique key on rev** means two writers can never both write rev 42 (a cheap safety net for split-brain, section 15).
- A wide-column or key-value store (Bigtable/Cassandra/DynamoDB style) fits the op log: huge volume, always "append for doc X" and "read doc X from rev N".
- Snapshots and big blobs can sit in object storage, with the table holding a pointer.

## 7. Step 5: the high-level design
> **In one line:** browsers keep a WebSocket to an edge gateway, which routes every op for a document to the one server that owns that document; that server orders, transforms, logs and broadcasts.
>
> **Picture:** a classroom where all notes go through the teacher: the teacher numbers each note, fixes its square numbers if needed, files a copy, and reads it to the class.

```text
 Browser (local editor + OT client) ──WebSocket──► Gateway (connections, auth)
                                                      │  route by docId (consistent hashing / lookup)
                                                      ▼
                                           Doc session server (owns doc X in memory)
                                             - assigns rev, transforms, applies
                                             - appends to op log (durable) BEFORE ack
                                             - broadcasts to all sessions of doc X
                                             - writes a snapshot every K ops (async)
                                                      │
                     ┌────────────────────────────────┼─────────────────────────┐
                     ▼                                ▼                         ▼
                Op log store                   Snapshot store             Presence (in memory,
             (doc_id, rev) unique            (object storage)            maybe pub/sub fan-out)
```

Flow for one keystroke:
1. User types; the editor applies it locally **at once**, the OT client sends it (or buffers it, section 10).
2. The gateway forwards to the owner server of that doc.
3. The owner transforms it against ops the client had not seen, assigns the next rev, **appends to the op log**, then acks the author and broadcasts to the others.
4. Other clients transform it against their own unacked ops and apply it.

## 8. Deep dive: why naive merging breaks
> **In one line:** positions are relative to the text you saw, so applying someone else's op unchanged can hit the wrong place or fall off the end.
>
> **Picture:** "Sit in seat 3" works only until someone squeezes in a new chair at the front.

Dry run, document `abc`:

| Step | Copy at site 1 | Copy at site 2 |
|---|---|---|
| Start | `abc` | `abc` |
| Site 1 types X at 1: `ins(1,"X")` | `aXbc` | `abc` |
| Site 2 types Y at 2 (after `b`): `ins(2,"Y")` | `aXbc` | `abYc` |
| Each applies the other's op **unchanged** | `ins(2,"Y")` on `aXbc` → `aXYbc` | `ins(1,"X")` on `abYc` → `aXbYc` |

Site 1 now has `aXYbc`, site 2 has `aXbYc`: **diverged forever**. Site 2's intention ("Y after b") was broken on site 1 because X shifted b one place right. The fix at site 1 is to shift Y's position by 1 → `ins(3,"Y")` → `aXbYc`. That shift is exactly what OT does.

Locks ("only one person types at a time") or "last writer wins on the whole document" avoid the maths but destroy the product: nobody wants to wait or lose a paragraph.

## 9. Deep dive: operational transformation (OT)
> **In one line:** `transform(a, b)` rewrites op `a` so it means the same thing after op `b` has already been applied; four small cases cover insert and delete.
>
> **Picture:** a seat-number correction: "a chair was added before your seat, so your seat 5 is now seat 6".

The four cases (`a` is being fixed to run after `b`):

| a \ b | b = insert | b = delete |
|---|---|---|
| a = insert | if b is before a (or at the same spot and wins the tie) shift a right by b's length | if a is before the deleted range: same; after it: shift left by the deleted length; inside it: (our policy) drop a |
| a = delete | if b inserts before a: shift right; after a's range: same; inside a's range: (our policy) grow a to delete b's text too | remove the overlap b already deleted; shift left by what b removed before a |

Two rules people forget:
- **Ties need a fixed rule.** Two inserts at the same position: both sites must agree who goes first. Here the lower site id goes first. Without it, each site puts its own text first and they diverge.
- **The two "inside" policies must match.** If an insert lands inside a range someone else deleted, one side's transform cannot keep the insert while the other side's transform deletes it. Here both sides drop it (simple, but it loses the typed text). Real editors keep it by splitting the delete into two deletes around the insert; that needs ops made of several parts, which this teaching version skips.

```java
public class OtTransform {                                                   // operational transformation for plain text: insert and delete
    record Op(char kind, int pos, String text, int site) {                   // kind 'i' insert text at pos, 'd' delete text.length() chars at pos
        static Op ins(int p, String t, int s) { return new Op('i', p, t, s); }
        static Op del(int p, int n, int s) { return new Op('d', p, "x".repeat(n), s); }
        int len() { return text.length(); }
        public String toString() { return kind == 'i' ? "ins(" + pos + ",\"" + text + "\")@" + site : "del(" + pos + "," + len() + ")@" + site; }
    }
    static String apply(String doc, Op o) { return o.kind == 'i' ? doc.substring(0, o.pos) + o.text + doc.substring(o.pos) : doc.substring(0, o.pos) + doc.substring(o.pos + o.len()); }
    static Op transform(Op a, Op b) {                                        // rewrite a so it can run AFTER b (both were made on the same version)
        if (a.kind == 'i' && b.kind == 'i') {                                // two inserts
            boolean shift = b.pos < a.pos || (b.pos == a.pos && b.site < a.site); // same position: lower site id goes first (a fixed tie-break)
            return shift ? new Op('i', a.pos + b.len(), a.text, a.site) : a;
        }
        if (a.kind == 'i' && b.kind == 'd') {                                // insert after a delete
            if (a.pos <= b.pos) return a;                                    // before the deleted range: unchanged
            if (a.pos >= b.pos + b.len()) return new Op('i', a.pos - b.len(), a.text, a.site); // after it: shift left
            return new Op('i', b.pos, "", a.site);                           // inside it: the insert is dropped, matching the delete policy below
        }
        if (a.kind == 'd' && b.kind == 'i') {                                // delete after an insert
            if (b.pos <= a.pos) return new Op('d', a.pos + b.len(), a.text, a.site); // insert before: shift right
            if (b.pos >= a.pos + a.len()) return a;                          // insert after: unchanged
            return new Op('d', a.pos, "x".repeat(a.len() + b.len()), a.site); // insert inside the range: delete it too (one simple policy)
        }
        int aEnd = a.pos + a.len(), bEnd = b.pos + b.len();                  // two deletes: remove what b already removed
        int overlap = Math.max(0, Math.min(aEnd, bEnd) - Math.max(a.pos, b.pos));
        int newPos = a.pos <= b.pos ? a.pos : b.pos + Math.max(0, a.pos - bEnd); // shift left by what b removed before a
        return new Op('d', newPos, "x".repeat(a.len() - overlap), a.site);
    }
    static String naive(String doc, Op x, Op y) { try { return apply(apply(doc, x), y); } catch (StringIndexOutOfBoundsException e) { return "CRASH"; } } // positions no longer valid
    static void both(String doc, Op a, Op b) {                               // site 1 does a, site 2 does b, then they exchange
        String s1 = apply(apply(doc, a), transform(b, a));                   // site 1 receives b, transformed against a
        String s2 = apply(apply(doc, b), transform(a, b));                   // site 2 receives a, transformed against b
        String naive1 = naive(doc, a, b), naive2 = naive(doc, b, a);         // without OT
        System.out.printf("%-30s OT: %-14s %-14s converge=%-5s | no OT: %-14s %-14s converge=%s%n", a + " vs " + b, s1, s2, s1.equals(s2), naive1, naive2, naive1.contains("CRASH") || naive2.contains("CRASH") ? "n/a" : naive1.equals(naive2));
    }
    public static void main(String[] args) {
        both("abc", Op.ins(1, "X", 1), Op.ins(2, "Y", 2));                   // inserts at different places
        both("abc", Op.ins(1, "X", 1), Op.ins(1, "Y", 2));                   // same place: tie-break by site
        both("abcdef", Op.del(1, 2, 1), Op.ins(4, "Z", 2));                  // delete before an insert
        both("abcdef", Op.del(1, 3, 1), Op.del(2, 3, 2));                    // overlapping deletes
        both("abcdef", Op.del(1, 3, 1), Op.ins(2, "Z", 2));                  // insert inside a deleted range
        java.util.Random r = new java.util.Random(21); int bad = 0, n = 200_000; // brute force: random pairs on random docs
        for (int t = 0; t < n; t++) {
            String doc = "abcdefgh".substring(0, 1 + r.nextInt(8));
            Op a = randomOp(r, doc, 1), b = randomOp(r, doc, 2);
            if (!apply(apply(doc, a), transform(b, a)).equals(apply(apply(doc, b), transform(a, b)))) bad++;
        }
        System.out.println("random pairs tried=" + n + " diverged=" + bad);
    }
    public static Op randomOp(java.util.Random r, String doc, int site) {
        if (r.nextBoolean()) return Op.ins(r.nextInt(doc.length() + 1), site == 1 ? "X" : "YY", site);
        int p = r.nextInt(doc.length()); return Op.del(p, 1 + r.nextInt(doc.length() - p), site);
    }
}
```

Real output (JDK 21):

```text
ins(1,"X")@1 vs ins(2,"Y")@2   OT: aXbYc          aXbYc          converge=true  | no OT: aXYbc          aXbYc          converge=false
ins(1,"X")@1 vs ins(1,"Y")@2   OT: aXYbc          aXYbc          converge=true  | no OT: aYXbc          aXYbc          converge=false
del(1,2)@1 vs ins(4,"Z")@2     OT: adZef          adZef          converge=true  | no OT: adefZ          adZef          converge=false
del(1,3)@1 vs del(2,3)@2       OT: af             af             converge=true  | no OT: CRASH          CRASH          converge=n/a
del(1,3)@1 vs ins(2,"Z")@2     OT: aef            aef            converge=true  | no OT: aeZf           adef           converge=false
random pairs tried=200000 diverged=0
```

Reading the output:
- Every OT row converges; every "no OT" row diverges or crashes (the delete ran past the end of the text).
- Row 2 is the tie: both sites agree X (site 1) goes before Y (site 2).
- Row 5 is the "insert inside a deleted range" policy: both sides end with `aef`, the Z is dropped on both.
- 200,000 random pairs, 0 divergences: TP1 holds for this transform.

Dry run of row 2 (the tie) by hand, `abc`, a = `ins(1,"X")@1`, b = `ins(1,"Y")@2`:

| Site | Applies own op | Receives | Transform | Result |
|---|---|---|---|---|
| 1 | `aXbc` | `ins(1,"Y")@2` | `transform(b, a)`: a's position 1 equals b's, a's site 1 < 2 → a goes first → shift b to 2 | `ins(2,"Y")` → `aXYbc` |
| 2 | `aYbc` | `ins(1,"X")@1` | `transform(a, b)`: b's site 2 is not < 1 → no shift | `ins(1,"X")` → `aXYbc` |

## 10. Deep dive: the server-ordered OT protocol
> **In one line:** the server is the single judge of order; each client keeps at most one op in flight and buffers the rest, transforming incoming ops past its own unacked ones.
>
> **Picture:** one teacher, and each kid may hand in only one note at a time; while waiting, the kid keeps writing notes in a pocket and fixes them when other kids' notes are read out.

Why a central server: with only two-way transforms (TP1), you need **one agreed order**. Peer-to-peer OT needs a stronger property (TP2) that is notoriously hard to get right; many published transform functions were later shown to break it. A central server avoids the problem: every op is transformed only against the ops the server put before it.

Client state:
- `doc` (what the user sees), `rev` (last server revision seen), `inFlight` (sent, not yet acked), `buffer` (typed while waiting).

Rules:
- **Local edit:** apply to `doc`. If nothing is in flight, send it with `baseRev = rev`; else append to `buffer`.
- **Ack for my op:** clear `inFlight`; if `buffer` has ops, send the first one with the new rev.
- **Someone else's op:** transform it past `inFlight`, then past each buffered op (and transform those ops past it), then apply it to `doc`.

Server rules: for an incoming op with `baseRev = r`, transform it against `history[r..end]`, apply, append, broadcast with the new rev.

```java
import java.util.*;

public class ServerOt {                                                      // Google-Docs-style: one server orders all ops; each client has at most one op in flight
    record Msg(OtTransform.Op op, int baseRev, int from) {}                  // client -> server
    record Bcast(OtTransform.Op op, int rev, int author) {}                  // server -> every client

    static boolean serverSkipsTransform = false;                            // flip to see what breaks
    static final class Server {
        String doc; final List<OtTransform.Op> history = new ArrayList<>();
        Server(String d) { doc = d; }
        Bcast receive(Msg m) {
            OtTransform.Op op = m.op();
            if (!serverSkipsTransform) for (int i = m.baseRev(); i < history.size(); i++) op = OtTransform.transform(op, history.get(i)); // catch up with ops the client had not seen
            doc = OtTransform.apply(doc, op); history.add(op);
            return new Bcast(op, history.size(), m.from());
        }
    }
    static final class Client {
        final int id; String doc; int rev; OtTransform.Op inFlight; final Deque<OtTransform.Op> buffer = new ArrayDeque<>();
        Client(int id, String d) { this.id = id; doc = d; }
        Msg edit(OtTransform.Op op) {                                        // local edit shows instantly
            doc = OtTransform.apply(doc, op);
            if (inFlight == null) { inFlight = op; return new Msg(op, rev, id); }
            buffer.addLast(op); return null;                                 // wait for the ack before sending more
        }
        Msg onBroadcast(Bcast b) {
            rev = b.rev();
            if (b.author() == id) {                                          // our own op came back: it is the ack
                inFlight = null;
                if (buffer.isEmpty()) return null;
                inFlight = compose(); return new Msg(inFlight, rev, id);
            }
            OtTransform.Op remote = b.op();                                  // someone else's op: transform it past our unacked work
            if (inFlight != null) { OtTransform.Op mine = inFlight; inFlight = OtTransform.transform(mine, remote); remote = OtTransform.transform(remote, mine); }
            List<OtTransform.Op> nb = new ArrayList<>();
            for (OtTransform.Op mine : buffer) { nb.add(OtTransform.transform(mine, remote)); remote = OtTransform.transform(remote, mine); }
            buffer.clear(); buffer.addAll(nb);
            doc = OtTransform.apply(doc, remote);
            return null;
        }
        OtTransform.Op compose() { return buffer.pollFirst(); }              // simplest: send buffered ops one at a time
    }

    public static void main(String[] args) {
        run();
        serverSkipsTransform = true; System.out.print("server skips its transform -> "); run();
    }
    static void run() {
        Random r = new Random(21); int trials = 3000, diverged = 0; long maxBuffered = 0;
        int crashed = 0;
        for (int t = 0; t < trials; t++) { try {
            String start = "hello world";
            Server s = new Server(start); Client[] cs = { new Client(1, start), new Client(2, start), new Client(3, start) };
            List<Deque<Msg>> up = new ArrayList<>(); List<Deque<Bcast>> down = new ArrayList<>(); // FIFO network links
            for (int i = 0; i < 3; i++) { up.add(new ArrayDeque<>()); down.add(new ArrayDeque<>()); }
            int edits = 0;
            while (true) {
                int action = r.nextInt(3), c = r.nextInt(3);
                boolean idle = up.stream().allMatch(Deque::isEmpty) && down.stream().allMatch(Deque::isEmpty);
                if (edits >= 30 && idle) break;
                if (action == 0 && edits < 30) {                             // a user types
                    Client cl = cs[c];
                    OtTransform.Op op = cl.doc.isEmpty() ? new OtTransform.Op('i', 0, "Q", cl.id) : OtTransform.randomOp(r, cl.doc, cl.id);
                    Msg m = cl.edit(op); if (m != null) up.get(c).addLast(m); edits++;
                    maxBuffered = Math.max(maxBuffered, cl.buffer.size());
                } else if (action == 1 && !up.get(c).isEmpty()) {            // server handles one message
                    Bcast b = s.receive(up.get(c).pollFirst());
                    for (Deque<Bcast> d : down) d.addLast(b);
                } else if (action == 2 && !down.get(c).isEmpty()) {          // a client receives one broadcast
                    Msg m = cs[c].onBroadcast(down.get(c).pollFirst()); if (m != null) up.get(c).addLast(m);
                }
            }
            for (Client cl : cs) if (!cl.doc.equals(s.doc)) { diverged++; break; }
        } catch (StringIndexOutOfBoundsException e) { crashed++; } }   // an op pointed past the end of the text
        System.out.println("trials=" + trials + " (3 clients x 30 random edits each trial, random network timing) diverged=" + diverged + " crashed=" + crashed + " max ops buffered on one client=" + maxBuffered);
    }
}
```

Real output (JDK 21):

```text
trials=3000 (3 clients x 30 random edits each trial, random network timing) diverged=0 crashed=0 max ops buffered on one client=17
server skips its transform -> trials=3000 (3 clients x 30 random edits each trial, random network timing) diverged=11 crashed=2989 max ops buffered on one client=15
```

Reading the output: with the rules, 3,000 random runs end with all three clients equal to the server. With the server's catch-up transform removed, almost every run crashes (an op points past the end of the text) and the rest diverge.

Dry run by hand, document `hi`, two clients:

| Step | Server (doc, history) | Client 1 | Client 2 |
|---|---|---|---|
| C1 types `ins(2,"!")`, sends (base 0) | `hi`, [] | doc `hi!`, inFlight `ins(2,"!")` | `hi` |
| C2 types `ins(0,"> ")`, sends (base 0) | | | doc `> hi`, inFlight `ins(0,"> ")` |
| Server gets C1's op: nothing to catch up | `hi!`, [ins(2,!)] rev 1 | | |
| Server gets C2's op (base 0): transform against `ins(2,"!")`: 2 is not before 0 → unchanged | `> hi!`, rev 2 | | |
| C1 gets ack rev 1, then C2's op rev 2 (nothing in flight) | | `> hi!` | |
| C2 gets C1's op rev 1 while `ins(0,"> ")` in flight | | | remote becomes `transform(ins(2,"!"), ins(0,"> "))` = `ins(4,"!")` → `> hi!`; in-flight stays `ins(0,"> ")` |
| C2 gets its ack rev 2 | | | `> hi!` |

All three end with `> hi!`.

## 11. Deep dive: CRDTs (the RGA list)
> **In one line:** give every character a globally unique, ordered id and say "insert after id P" instead of "insert at position 3"; then the result never depends on arrival order.
>
> **Picture:** instead of seat numbers, every child gets a name tag and is told "sit right after Maya". A new chair at the front does not change who Maya is.

RGA rules (teaching version):
- An id is `(counter, site)`. Compare by counter, then site. A site's counter follows the **Lamport rule**: `counter = max(counter, seen) + 1` for its own ops.
- **Insert** `(id, parent, ch)`: find `parent`, then move right **past every element with a bigger id**, and insert there. (Bigger ids are newer inserts after the same parent, or things inserted after them; they stay first.)
- **Delete**: mark the element as a **tombstone**; never remove it, because a later insert may name it as its parent.
- Ops must arrive **causally** (an insert after its parent; a delete after the insert). Each site's own ops in order is enough here.

```java
import java.util.*;

public class RgaCrdt {                                                       // a list CRDT in the RGA style: every character has a unique id
    record Id(int counter, int site) implements Comparable<Id> {             // Lamport counter, then site id as tie-break
        public int compareTo(Id o) { return counter != o.counter ? Integer.compare(counter, o.counter) : Integer.compare(site, o.site); }
        public String toString() { return counter + "." + site; }
    }
    static boolean noSkip = false;                                          // flip to see why the skip rule matters
    static final Id HEAD = new Id(0, 0);                                     // invisible start-of-document marker
    record Op(boolean insert, Id id, Id parent, char ch) {}                  // insert ch with id after parent, or delete id (tombstone)
    static final class Node { final Id id; final char ch; boolean deleted; Node(Id i, char c) { id = i; ch = c; } }

    static final class Replica {
        final int site; int clock; final List<Node> seq = new ArrayList<>(); // seq.get(0) is HEAD
        Replica(int s) { site = s; seq.add(new Node(HEAD, '^')); }
        int indexOf(Id id) { for (int i = 0; i < seq.size(); i++) if (seq.get(i).id.equals(id)) return i; return -1; }
        void integrate(Op op) {
            clock = Math.max(clock, op.id.counter);                          // Lamport rule: never fall behind what we saw
            if (!op.insert) { seq.get(indexOf(op.id)).deleted = true; return; } // delete = tombstone, the node stays as an anchor
            int i = indexOf(op.parent) + 1;
            while (!noSkip && i < seq.size() && seq.get(i).id.compareTo(op.id) > 0) i++; // skip newer siblings and their subtrees: bigger id goes first
            seq.add(i, new Node(op.id, op.ch));
        }
        Op localInsert(int visiblePos, char ch) {                            // insert ch so it becomes visible character number visiblePos
            Id parent = HEAD; int seen = 0;
            for (Node n : seq) { if (n.id.equals(HEAD) || n.deleted) continue; if (seen == visiblePos) break; parent = n.id; seen++; }
            Op op = new Op(true, new Id(++clock, site), parent, ch); integrate(op); return op;
        }
        Op localDelete(int visiblePos) {
            int seen = 0;
            for (Node n : seq) { if (n.id.equals(HEAD) || n.deleted) continue; if (seen++ == visiblePos) { Op op = new Op(false, n.id, null, ' '); integrate(op); return op; } }
            return null;
        }
        String text() { StringBuilder b = new StringBuilder(); for (Node n : seq) if (!n.id.equals(HEAD) && !n.deleted) b.append(n.ch); return b.toString(); }
    }

    public static void main(String[] args) {
        Replica a = new Replica(1), b = new Replica(2);                      // tiny story first
        List<Op> fromA = new ArrayList<>(), fromB = new ArrayList<>();
        for (char c : "cat".toCharArray()) fromA.add(a.localInsert(a.text().length(), c));
        for (Op op : fromA) b.integrate(op);                                 // both now hold "cat"
        fromA.clear();
        fromA.add(a.localInsert(1, 'h'));                                    // A: "chat"
        fromB.add(b.localInsert(1, 'o'));                                    // B, at the same moment: "coat"
        fromB.add(b.localDelete(3));                                         // B deletes 't': "coa"
        System.out.println("before sync: A=" + a.text() + " B=" + b.text());
        for (Op op : fromB) a.integrate(op);
        for (Op op : fromA) b.integrate(op);
        System.out.println("after sync:  A=" + a.text() + " B=" + b.text());
        StringBuilder ids = new StringBuilder(); for (Node n : a.seq) ids.append(n.id).append(n.deleted ? "(" + n.ch + " tomb) " : "(" + n.ch + ") ");
        System.out.println("A's sequence with ids: " + ids.toString().trim());

        System.out.println("random 3-site trials=2000 diverged=" + bruteForce());
        noSkip = true;
        System.out.println("same trials with the skip rule removed: diverged=" + bruteForce());
    }
    static int bruteForce() {
        Random r = new Random(21); int trials = 2000, diverged = 0;          // brute force: 3 sites, concurrent rounds, random causal delivery order
        for (int t = 0; t < trials; t++) {
            Replica[] rs = { new Replica(1), new Replica(2), new Replica(3) };
            for (int round = 0; round < 4; round++) {
                List<List<Op>> out = new ArrayList<>();
                for (Replica x : rs) {                                       // each site edits its own copy, unaware of the others this round
                    List<Op> mine = new ArrayList<>();
                    for (int k = 0; k < 3; k++) {
                        int len = x.text().length();
                        Op op = (len > 0 && r.nextInt(3) == 0) ? x.localDelete(r.nextInt(len)) : x.localInsert(r.nextInt(len + 1), (char) ('a' + r.nextInt(26)));
                        mine.add(op);
                    }
                    out.add(mine);
                }
                for (int target = 0; target < 3; target++) {                 // deliver other sites' ops, interleaving sites randomly but keeping each site's order
                    int[] next = new int[3]; next[target] = 3;
                    while (true) {
                        List<Integer> ready = new ArrayList<>(); for (int s = 0; s < 3; s++) if (next[s] < 3) ready.add(s);
                        if (ready.isEmpty()) break;
                        int s = ready.get(r.nextInt(ready.size())); rs[target].integrate(out.get(s).get(next[s]++));
                    }
                }
            }
            if (!rs[0].text().equals(rs[1].text()) || !rs[1].text().equals(rs[2].text())) diverged++;
        }
        return diverged;
    }
}
```

Real output (JDK 21):

```text
before sync: A=chat B=coa
after sync:  A=coha B=coha
A's sequence with ids: 0.0(^) 1.1(c) 4.2(o) 4.1(h) 2.1(a) 3.1(t tomb)
random 3-site trials=2000 diverged=0
same trials with the skip rule removed: diverged=1989
```

Dry run of the "cat" story (the first three lines of output):

| Step | Site A | Site B |
|---|---|---|
| Start (A typed c, a, t) | `c 1.1`, `a 2.1`, `t 3.1` | same, clock 3 |
| A inserts `h` at position 1 → parent `c`, id `4.1` | c, h, a, t = `chat` | |
| B inserts `o` at position 1 → parent `c`, id `4.2`; deletes `t` | | c, o, a, (t) = `coa` |
| A receives `o 4.2` after `c`: next is `h 4.1`; is 4.1 > 4.2? no → insert here | c, o, h, a, t | |
| A receives delete `3.1` | c, o, h, a, (t) = `coha` | |
| B receives `h 4.1` after `c`: next is `o 4.2`; 4.2 > 4.1 → skip; next `a 2.1` < 4.1 → insert | | c, o, h, a, (t) = `coha` |

Both end with `coha`. The broken version (insert right after the parent, no skip) diverges in 1,989 of 2,000 random runs.

## 12. OT vs CRDT
> **In one line:** OT keeps ops small and needs a central server; CRDTs work peer-to-peer and offline but carry ids and tombstones.
>
> **Picture:** OT is a teacher fixing seat numbers; CRDT is name tags on every child.

| | OT (server-ordered) | CRDT (e.g. RGA, Yjs, Automerge) |
|---|---|---|
| Who orders ops | Central server | Nobody: ids decide |
| Op size | Small (position + text) | Bigger (ids, parent ids) |
| Memory | Plain text | Per-character metadata + tombstones (libraries compress runs of characters heavily) |
| Offline / peer-to-peer | Hard (long offline = long transform chains, needs the server) | Natural: merge whenever |
| Correctness risk | Transform functions are subtle (TP1/TP2) | Algorithm is subtle once; then merges are always safe |
| Used by (as I know it) | Google Docs | Many newer editors and local-first apps |

Interview answer: "For a Google-Docs-like product with an always-online server, server-ordered OT is proven and compact. If offline-first or peer-to-peer is a requirement, I would use a CRDT library rather than invent one."

## 13. Deep dive: the op log, snapshots and version history
> **In one line:** the op log is the source of truth; snapshots make loading fast; versions are just named revisions.
>
> **Picture:** the diary plus photos glued in every few pages; "show me last Tuesday" means find the photo just before Tuesday and read forward.

- **Open a document:** read the latest snapshot (rev S), then ops `S+1..latest`, apply, send the result with `rev = latest`.
- **Write ordering:** append to the op log **before** acking. An ack means "durable".
- **Snapshots:** written asynchronously every K ops (or every few minutes of activity) by the owner server. A snapshot write failing is harmless; loading just replays more ops.
- **Version history:** group ops into versions (e.g. per author per few minutes of activity). "Restore version 12" = compute the text at that rev and submit **one new op** that turns the current text into it. History is append-only; nothing is rewritten.
- **Compaction:** for old history, keep coarse versions (hourly, daily) and drop per-keystroke ops; the estimates showed raw logs are terabytes per day.

## 14. Deep dive: cursors, presence and comments
> **In one line:** cursors are positions too, so they get transformed exactly like inserts; presence is ephemeral and never stored in the op log.
>
> **Picture:** a cursor is a tiny invisible chair; when someone adds chairs before it, it slides along.

- A remote cursor at position p moves right by n when someone inserts n characters before p, and left when text before it is deleted (to the start of the deleted range if it was inside it). Same rules as an insert of nothing.
- Cursor messages are **throttled** (say every 50–100 ms) and sent through the same doc server, but **not logged**. If one is lost, the next one fixes it.
- Comments anchor to **character ids** (CRDT) or to positions that are transformed on every op (OT), so the highlight follows the text. If the anchored text is deleted, the comment shows as "orphaned" rather than jumping somewhere random.

## 15. Deep dive: scaling: one owner server per document
> **In one line:** every op for a document must pass through one ordering point, so route each document to exactly one server and hold it there with a lease.
>
> **Picture:** one teacher per classroom; the school office (coordinator) decides which teacher has which room, and teachers' room keys expire unless renewed.

- **Routing:** `docId → owner server` via consistent hashing on the doc id, or a lookup table in a coordinator (ZooKeeper/etcd-style) with a **lease**. Gateways cache the mapping.
- **Split-brain protection:** a server stops accepting ops when its lease expires; the op log's unique `(doc_id, rev)` key (or a fencing token stored with each write) rejects a stale owner that still thinks it owns the doc.
- **Failover:** a new owner loads snapshot + op log (everything acked is there), clients reconnect, resend their in-flight op (same `clientOpId`, so no duplicate), and continue. Users see a short "reconnecting".
- **Hot documents** (200+ editors, a live company all-hands doc): ordering is still one server, which can easily do thousands of tiny ops per second; the cost is **fan-out**. Batch broadcasts (every 50 ms send everything new), and cap presence (show 20 avatars, count the rest). Viewers can read from a fan-out tier instead of the owner.
- **Memory:** a doc session is only loaded while someone has it open; unload after idle.

## 16. Deep dive: offline editing, permissions and failures
> **In one line:** offline means a long in-flight buffer, every op is a permission check, and the system must fail closed without losing acked edits.
>
> **Picture:** a kid writing notes on a bus with no teacher; when the bus arrives, the notes are handed in and fixed one by one.

- **Offline (OT):** queue ops locally with the last seen rev; on reconnect, send them; the server transforms them against everything that happened meanwhile. Long offline periods mean long transform chains; that is where CRDTs shine.
- **Permissions:** check the user's role on **every op** at the owner server (cache the ACL per session, invalidate on ACL change). A viewer's socket only receives; a removed user's sessions are closed.
- **Abuse limits:** max document size, max op size, ops per second per user.
- **Lost ack:** the client resends with the same `clientOpId`; the server finds it already in the log and re-acks without applying twice.
- **Client bug causing divergence:** clients send a checksum of their text every N revisions; on mismatch, the client reloads from the server (the server is the truth).

## 17. Java built-ins used today, explained
> **In one line:** what each library call in the programs does inside, an equivalent hand-written version, and its cost.
>
> **Picture:** opening the toy to see the gears.

| Call | What it does inside | Equivalent code | Cost |
|---|---|---|---|
| `s.substring(a, b)` | Checks bounds (throws `StringIndexOutOfBoundsException`, the "CRASH" above), then copies characters a..b-1 into a new string | `char[] c = new char[b-a]; for (i..) c[i-a] = s.charAt(i); new String(c)` | O(b − a) time and memory |
| `s1 + s2` | Compiled to a string concatenation helper that allocates one array of the total length and copies both | `StringBuilder sb = new StringBuilder(); sb.append(s1).append(s2)` | O(len1 + len2) |
| `"x".repeat(n)` | Allocates n characters and fills them (doubling copy) | `StringBuilder sb; for (i<n) sb.append('x')` | O(n) |
| `list.add(i, x)` (ArrayList) | Grows the array if full (about 1.5×), shifts elements i..end one right with `System.arraycopy`, writes x | `for (j = size; j > i; j--) a[j] = a[j-1]; a[i] = x;` | O(n − i); amortised O(1) growth |
| `ArrayDeque.addLast / pollFirst` | Circular array with head and tail indexes; doubles when full | `a[tail] = x; tail = (tail+1) % cap` / `x = a[head]; head = (head+1) % cap` | O(1) amortised |
| `Math.max(a, b)` | `a >= b ? a : b` | same | O(1) |
| `Integer.compare(a, b)` | `a < b ? -1 : (a == b ? 0 : 1)`, safe from the overflow bug of `a - b` | same | O(1) |
| record `equals` | Generated: compares each component with `==` (primitives) or `equals` (objects) | `o instanceof Id x && counter == x.counter && site == x.site` | O(components) |
| `new Random(seed).nextInt(n)` | A 48-bit linear congruential generator; same seed → same sequence (why outputs are reproducible) | `seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L<<48)-1)` then scale | O(1) |

Complexity of the teaching code: OT `apply` is O(document length) because strings are immutable (real editors use a rope or piece table, O(log n)). RGA `indexOf` is a linear scan, O(n) per op; real libraries index ids in a map or tree.

## 18. Common mistakes
> **In one line:** the traps that make a design converge on the whiteboard and diverge in production.
>
> **Picture:** the potholes on the road, painted bright yellow.

1. Applying remote ops without transforming (section 8: divergence or crashes).
2. No tie-break rule for inserts at the same position.
3. Mismatched policies for an insert inside a deleted range (one side keeps it, the other deletes it).
4. Acking before the op is durable; a crash then loses an edit the user saw "saved".
5. Letting two servers order the same document (split brain) with no lease or unique rev key.
6. Storing cursors in the op log (huge volume, no value).
7. Restoring a version by rewriting history instead of adding a new op.
8. Deleting CRDT elements for real instead of tombstoning; later inserts lose their parent.
9. Using wall-clock time as the CRDT order (clocks skew); use Lamport counters + site id.
10. Replaying the whole history on every open (no snapshots).
11. Sharding ops by user instead of by document (ops for one doc must meet in one place).

## 19. Every-corner checklist
> **In one line:** tick these before you say "done" in an interview.
>
> **Picture:** the pilot's pre-flight card.

- [ ] Local echo (instant typing) and why copies then disagree
- [ ] Convergence + intention, with a two-site example
- [ ] OT or CRDT chosen and justified; tie-break mentioned
- [ ] Central ordering: one owner per doc, lease, fencing / unique rev
- [ ] Protocol: baseRev, one op in flight, buffer, clientOpId idempotency
- [ ] Op log append before ack; snapshots every K; version history as new ops
- [ ] Cursors transformed, throttled, not logged
- [ ] Permissions per op; ACL change kicks sessions
- [ ] Hot doc fan-out batching; presence cap
- [ ] Offline mode and its cost
- [ ] Failure: owner crash, lost ack, client divergence checksum
- [ ] Numbers: ops/s, sockets, log growth

## 20. Interview questions with answers
> **In one line:** short, confident answers to the usual questions.
>
> **Picture:** flash cards.

1. **Why not just lock the paragraph being edited?** Locks make people wait and break when a client disappears holding a lock; real-time typing needs merges, not turns.
2. **What does `transform(a, b)` return?** A version of `a` that has the same intention when applied after `b`, given both were made on the same text.
3. **What is TP1 and who needs TP2?** TP1: two orders of the same two ops give the same text. TP2 is needed when ops can be transformed along different paths (peer-to-peer); a central server that fixes one order needs only TP1.
4. **Why does the client keep only one op in flight?** So the server's history after `baseRev` is exactly what the client must catch up on, and the client only transforms incoming ops against its in-flight op and buffer. It keeps both sides' bookkeeping simple.
5. **How do you avoid applying a resent op twice?** A `clientOpId` stored with each op; duplicates are detected and only re-acked.
6. **How does a CRDT converge without a server?** Order is decided by unique ids compared the same way everywhere; the insert rule is deterministic, so any causal delivery order gives the same list.
7. **Why tombstones?** Later or delayed inserts may refer to a deleted character as their parent; removing it would leave them nowhere to go.
8. **How is version history stored?** As the op log plus snapshots; versions are named revisions; restore appends a new op.
9. **How do you scale to millions of documents?** Shard by document id; each owner server holds thousands of light document sessions; gateways hold the sockets.
10. **What happens when the owner server dies?** The lease expires, a new owner loads snapshot + log (all acked ops are there), clients reconnect and resend in-flight ops idempotently.
11. **How do cursors stay correct?** They are transformed like zero-length inserts on every remote op, and corrected by the next cursor update anyway.
12. **OT or CRDT for a new product?** Always-online with a server: OT is fine and compact. Offline-first or peer-to-peer: a mature CRDT library.

## 21. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Two users report seeing different text after a network blip.** A client applied a remote op without transforming it past its buffer after reconnect. Add the periodic checksum; on mismatch force reload; fix the reconnect path to resend in-flight then rebase the buffer.
2. **A shared all-hands agenda with 300 editors lags by seconds.** Fan-out per op to 300 sockets plus presence storms. Batch broadcasts every 50 ms, throttle and cap presence, move viewers to a read fan-out tier.
3. **After a deploy, some edits from the last 2 seconds vanished.** The server acked from memory and wrote the log asynchronously. Append durably before ack; drain sessions gracefully on deploy.
4. **Two servers both thought they owned a doc after a network partition; history has two rev 512s.** No fencing. Make `(doc_id, rev)` unique (second write fails), use leases with fencing tokens, and have the losing server drop its sessions.
5. **Opening a 5-year-old document takes 20 seconds.** Snapshots stopped being written long ago (job failing silently). Alert on "ops since last snapshot", write one on open if over a threshold.
6. **Restoring an old version wiped a colleague's edit made one second later.** Restore computed the diff on a stale rev. Submit restore as a normal op with its baseRev so it is transformed like any other edit.
7. **A user comes back from a 6-hour flight with 2,000 offline ops; merge takes ages and looks odd.** Long transform chain plus intention loss. Show a "merging" state, merge in batches; for heavy offline use, consider a CRDT model.
8. **A removed collaborator can still type for a minute.** The ACL was cached per session without invalidation. Publish ACL changes to the owner server and close or downgrade sessions at once.

## 22. Practice tasks
> **In one line:** the 12-problem set is [day-21-practice-problems.md](day-21-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- 3 estimation exercises, 3 design exercises with model answers, 6 Java problems (apply ops, transform pairs, transform a cursor, snapshot replay counts, compare version vectors, RGA insert order), each checked against an independent Python version.

## 23. Quick revision
> **In one line:** the whole design on one screen.
>
> **Picture:** the sticky note.

- Local echo → copies disagree → need convergence + intention.
- OT: `transform(a, b)` with 4 cases, a tie-break, matching policies; TP1; central server → only TP1 needed.
- Protocol: baseRev, one op in flight, buffer, rebase on remote ops, clientOpId.
- CRDT (RGA): ids `(lamport, site)`, insert after parent skipping bigger ids, tombstones, causal delivery.
- Storage: append before ack, snapshot every ~1,000 ops, versions = revisions, restore = new op.
- Scale: shard by doc, one owner with a lease and fencing, gateways for sockets, batch fan-out for hot docs.
- Numbers (today's assumptions): ~1.5 M ops/s peak, ~3 M sockets, ~4.5 TB/day raw op log.
