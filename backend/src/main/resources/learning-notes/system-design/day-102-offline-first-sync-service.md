# System Design Day 102: An Offline-First Sync Service, like the sync behind Apple Notes and Reminders, Linear, Figma, Firestore or Replicache (let people **edit their data on any device, even with no network**, and have every device **agree on the same state** once they reconnect; never lose an edit, never apply one twice, never bring a deleted item back, and let a device that was away for weeks catch up cheaply)

**Goal:**
- Design sync end to end: **operations** instead of whole records, a **pending queue** on the device, **push** with retries and **idempotent** de-duplication by operation id, a **change log** with sequence numbers, **pull by cursor**, a **merge rule** that every replica applies in any order and still agrees (per-field last-writer-wins on a **hybrid logical clock**, a newest-delete marker, counters as increments), **log truncation** and **snapshot resync** for devices that were away too long, and sharding by **sync scope**.
- Understand why "send the record, last save wins" loses data, why wall-clock timestamps break "I edited it after I saw yours", why a delete must be remembered (a **tombstone**) and why the cursor and the local state must move together.
- Know the numbers: tens of thousands of operations per second, a few hundred GB of change log a day, a cursor of 8 bytes, one 8-byte number per device to de-duplicate pushes, and what merging, de-duplication, log reads and snapshots cost in Java.
- Ready for: "Design offline mode for a notes app", "How does sync work in Notion / Linear / Figma?", "How do you resolve conflicts?", "What is a hybrid logical clock?", "How do you make a retried request safe?", "How does a device that was offline for a month catch up?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real sync product was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The devices, networks and edits in the simulation are generated from seeds.
  - What I say about named products is as I know it from their public writing and talks; check their current documentation before quoting details.
- `SyncEstimates` and `SyncSim` print the same output every run: the same md5 on 6 runs (`84d44262` and `a4e1b253`), and the pasted outputs are a 7th run.
- `SyncBench` times merging, de-duplication, log reads and snapshot compression (best of 5 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`SyncSim`), with its checks:** 4 seeded worlds. Each has 8 devices and 40 shared records over 600 ticks. Devices go offline and online (two of them are "travellers" that stay offline for long spells), edit while offline (set a field, add to a counter, delete a record), push in batches whose replies are lost 10% of the time, pull 25-op pages and crash in the middle of a pull 3% of the time. The server crashes now and then and truncates its log every 50 ticks to the last 150 ops, so travellers must resync from a snapshot. Device clocks differ by up to 30 ms. Then 200 ticks with everyone online and no failures, so everything can settle.
  - **The truth:** the merge of every operation ever made, computed straight from the definition (in a shuffled order). The server must equal it exactly, every device must equal the server, no edits may be left pending, and no edit may lose to an edit its author had already seen.
  - **An independent check:** `xcheck.py` reads every operation from a dump mode of the same program and recomputes the final state in Python with `max()` over keys: `worlds 4, ops 6787, server text different from the Python merge: 0, edits that lost to an edit they had seen: 0`.
  - **10 planted bugs** must each fail at least one of those checks.
- **What I changed after a run:**
  - **The first run had 0 resyncs**, so the snapshot path and the two bugs on it (`RESYNC_MERGE_NO_TOMBSTONES`, `PENDING_DROPPED_ON_RESYNC`) were never exercised and caught 0 times. Offline spells averaged about 7 ticks, far shorter than the 300 ops the log kept. I made two devices travellers (1% chance per tick of coming back) and kept 150 ops; now there are 2 to 5 resyncs per world and both bugs are caught.
  - **`TIE_NO_CLIENT_ID` was caught 0 times** at first: clock offsets were any whole number from −30 to 30 ms, so two devices almost never produced the same time. Real clocks tick in coarse steps, so I put the offsets on a 10 ms grid; equal times now happen (the "same-time edit ties" column) and the bug is caught.
  - I added the tie count and the dump mode after the first runs, and simplified one line that computed the page's last sequence number in a roundabout way (same result).

## 1. The problem
> **In one line:** many copies of the same data, each changed independently while disconnected, must end up identical, and identical to what the users meant, without a central lock.
>
> **Picture:** a family shopping list on the fridge, and a photocopy in each person's pocket. Everyone scribbles on their copy in the shop. Back home, someone has to merge the copies onto the fridge list and tell everyone what changed, so that all copies match again, nothing anyone wrote is lost, and an item someone crossed out doesn't reappear because another copy still had it.

**Who uses it and how:**
- A user ticks off tasks on the underground with no signal; the phone shows the change at once and syncs when the train surfaces.
- Two colleagues rename the same project at the same moment on two laptops; both screens must settle on one name.
- A tablet left in a drawer for six weeks is switched on and must catch up without downloading everything again if it can avoid it.

**What makes it hard:**
- **Writes happen everywhere**, not only on the server, and they arrive late, out of order, twice, or (after a crash) not at all unless the design prevents it.
- **Conflicts:** two devices change the same thing. The rule that picks a winner must give the same answer on every replica, whatever order they see the edits in.
- **Deletes** are easy to lose: "this record is absent" looks the same as "I never heard of it".
- **Time** is unreliable: device clocks are wrong by seconds to hours.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Operation (op)** | One small change: "set field `title` of record 17 to X", "add 3 to `votes`", "delete record 17". Sync sends ops, not whole records. |
| **Op id** | (device id, device sequence number). Unique, assigned on the device, and the key for de-duplication. |
| **Pending queue** | Ops made on the device and not yet acknowledged by the server. Applied locally at once (optimistic), kept until acknowledged. |
| **Push** | Device → server: "here are my pending ops". Must be safe to repeat (idempotent). |
| **Change log** | The server's ordered list of accepted ops, each with a sequence number 1, 2, 3, … per sync scope. |
| **Cursor** | The last sequence number a device has applied. Pull = "give me ops after my cursor". |
| **Pull** | Server → device: the next page of the change log after the cursor. |
| **Merge rule / conflict resolution** | How a replica combines ops. Here: last-writer-wins per field, deletes as a newest-delete marker, counters as sums of increments. |
| **Convergence** | All replicas that have seen the same set of ops have the same state, whatever the order. Needs a rule that is commutative, associative and idempotent (or exactly-once delivery for the parts that are not). |
| **Hybrid logical clock (HLC)** | A timestamp (physical time, counter) that stays close to wall time but always moves forward past any timestamp the device has seen (Kulkarni et al., 2014). |
| **Tombstone** | A remembered delete: the record stays as a marker with the delete's timestamp, so older edits arriving later can't bring it back. |
| **Snapshot / resync** | The full current state at a log position, sent to a device whose cursor is older than the start of the truncated log. |
| **Sync scope** | The unit that has one change log: one user's data, or one shared workspace. Shards split by scope. |

## 3. Step 1: requirements
**Functional:**
- Create, edit and delete records (notes, tasks, lists) on any device, online or offline; changes show locally at once.
- Changes reach the user's other devices and collaborators within seconds when online.
- Conflicting edits resolve automatically and identically everywhere; the user can see the result.
- A device that was offline for any length of time catches up.

**Non-functional:**
- **Convergence:** after everyone syncs, every replica is identical. This is what the simulation checks.
- **No lost writes:** an op the device considered acknowledged is never lost, even if the server crashes.
- **Exactly-once effect:** a retried push doesn't double a counter.
- **Intent:** an edit made after seeing another edit wins over it (causality).
- **Deletes stick:** a deleted record never reappears because of an older edit or an old snapshot.
- **Cheap catch-up:** a short absence costs a small delta, a long one at most a snapshot.

**Out of scope today:** real-time character-by-character text editing (Day 21's OT/CRDT territory), end-to-end encryption, attachments (store them as blobs by hash and sync only the reference), and permissions beyond "who belongs to a scope".

## 4. Step 2: estimates
> **In one line:** about 35,000 ops per second on average and 100,000 at peak, a few hundred GB of log a day, and almost all reads are "anything new?"; the cheap answers are one 8-byte cursor per device and one 8-byte number per device for de-duplication.
>
> **Picture:** a post office where most visitors only ask "any mail for me?". A doorbell (push notification) that rings only when there is mail saves almost all the visits.

```java
// Back-of-the-envelope numbers for an offline-first sync service (a notes / tasks app on phones, tablets and laptops). Every input is an assumption, printed with its result.
public class SyncEstimates {
    static String f(double x) { return String.format("%,.0f", x); }
    static String g(double x) { return String.format("%,.1f", x); }
    public static void main(String[] a) {
        double users = 60e6, dau = 20e6, devices = 1.6, edits = 150, opBytes = 120;
        System.out.println("== writes ==");
        double ops = dau * edits, avg = ops / 86_400, peak = avg * 3;
        System.out.println(f(dau) + " daily users x " + f(edits) + " edits = " + f(ops) + " ops/day = " + f(avg) + "/s average, " + f(peak) + "/s at a 3x peak");
        System.out.println("each op about " + f(opBytes) + " bytes (ids, field, value, clock key): " + g(ops * opBytes / 1e9) + " GB/day of change log");
        double keepDays = 30;
        System.out.println("keep " + f(keepDays) + " days of log for devices that come back: " + g(ops * opBytes * keepDays / 1e12) + " TB (x 3 replicas = " + g(ops * opBytes * keepDays * 3 / 1e12) + " TB)");
        double recs = 5_000, recBytes = 300, snap = recs * recBytes;
        System.out.println("current state: " + f(users) + " users x " + f(recs) + " records x " + f(recBytes) + " bytes = " + g(users * snap / 1e12) + " TB; one user's snapshot " + g(snap / 1e6) + " MB (about " + g(snap / 3 / 1e6) + " MB gzipped at 3:1)");
        System.out.println("== reads ==");
        double fgHours = 1, pollSec = 30, polls = dau * devices * fgHours * 3600 / pollSec;
        System.out.println("polling every " + f(pollSec) + " s for " + f(fgHours) + " foreground hour per device: " + f(polls) + " pulls/day = " + f(polls / 86_400) + "/s, and most of them return nothing");
        double fanout = devices - 1 + 0.5;                                 // the user's other devices plus collaborators on shared lists (assumed 0.5)
        double useful = ops * fanout;
        System.out.println("useful deliveries: each op goes to " + g(fanout) + " other devices = " + f(useful) + "/day = " + f(useful / 86_400) + "/s; with a push poke instead of polling, pulls happen only when there is something to pull");
        double online = 0.2, perHost = 50_000, conns = dau * devices * online;
        System.out.println("open connections at peak (" + f(online * 100) + "% of daily devices): " + f(conns) + " / " + f(perHost) + " per gateway host = " + f(Math.ceil(conns / perHost)) + " hosts");
        System.out.println("== de-duplication and cursors ==");
        double retry = 0.05;
        System.out.println("assume " + f(retry * 100) + "% of pushes are retried after a lost reply: " + f(ops * retry) + " duplicate ops/day the server must recognise");
        double setBytes = 16, seqBytes = 8, totalDevices = users * 2.2;
        System.out.println("remembering every op id for 30 days: " + g(ops * keepDays * setBytes / 1e12) + " TB; remembering only the highest seq per device (pushes are in order): " + f(totalDevices) + " devices x " + f(seqBytes) + " bytes = " + g(totalDevices * seqBytes / 1e9) + " GB");
        System.out.println("cursor per device per scope: one 8-byte sequence number on the device; the server keeps none for pulls");
        double perScope = edits / 86_400 * 3 * 50;                          // a busy shared list: 50 people at the peak rate each
        System.out.println("one sequencer per sync scope (a user, or one shared list): a busy 50-person list peaks near " + g(perScope) + " ops/s; scopes are independent, so they shard by scope id");
        System.out.println("== catching up ==");
        double away = 14, back = edits * away * 0.8;
        System.out.println("a device away " + f(away) + " days pulls the user's ~" + f(back) + " ops x " + f(opBytes) + " bytes = " + g(back * opBytes / 1e3) + " KB; past the " + f(keepDays) + "-day log it downloads the " + g(snap / 3 / 1e6) + " MB snapshot instead");
    }
}
```

Real output (JDK 21):

```text
== writes ==
20,000,000 daily users x 150 edits = 3,000,000,000 ops/day = 34,722/s average, 104,167/s at a 3x peak
each op about 120 bytes (ids, field, value, clock key): 360.0 GB/day of change log
keep 30 days of log for devices that come back: 10.8 TB (x 3 replicas = 32.4 TB)
current state: 60,000,000 users x 5,000 records x 300 bytes = 90.0 TB; one user's snapshot 1.5 MB (about 0.5 MB gzipped at 3:1)
== reads ==
polling every 30 s for 1 foreground hour per device: 3,840,000,000 pulls/day = 44,444/s, and most of them return nothing
useful deliveries: each op goes to 1.1 other devices = 3,300,000,000/day = 38,194/s; with a push poke instead of polling, pulls happen only when there is something to pull
open connections at peak (20% of daily devices): 6,400,000 / 50,000 per gateway host = 128 hosts
== de-duplication and cursors ==
assume 5% of pushes are retried after a lost reply: 150,000,000 duplicate ops/day the server must recognise
remembering every op id for 30 days: 1.4 TB; remembering only the highest seq per device (pushes are in order): 132,000,000 devices x 8 bytes = 1.1 GB
cursor per device per scope: one 8-byte sequence number on the device; the server keeps none for pulls
one sequencer per sync scope (a user, or one shared list): a busy 50-person list peaks near 0.3 ops/s; scopes are independent, so they shard by scope id
== catching up ==
a device away 14 days pulls the user's ~1,680 ops x 120 bytes = 201.6 KB; past the 30-day log it downloads the 0.5 MB snapshot instead
```

**What the numbers say:**
- **Writes are many but small**, and they split into millions of independent scopes. Even a busy shared list sees well under one op per second, so one sequencer per scope is easy; the total load is a sharding problem, not a single-log problem.
- **Polling would be mostly wasted** (44,000 empty pulls per second just to check). Keep a connection (WebSocket, or the platform's push service on mobile) and send a tiny "scope 42 has new ops" poke; the device then pulls.
- **De-duplication is nearly free** if each device pushes in order: the server keeps the highest sequence number it has accepted per device (1.1 GB for every device) instead of every op id (1.4 TB). Replicache documents exactly this: a per-client "last mutation id", as I know it.
- **Truncating the log is safe** because a device older than the log can fall back to a snapshot, which is about as big as two weeks of edits here. Keep the log long enough that most absences fit in it.

## 5. Step 3: the API
```text
POST /scopes/{scope}/push
  body: { deviceId, ops: [ { seq, ts, record, kind: set|incr|delete, field, value }, ... ] }   (in seq order)
  reply: { acceptedThrough: <highest seq stored for this device> }        (the device drops pending ops with seq <= it)

GET /scopes/{scope}/pull?after=<cursor>&limit=500
  reply: { ops: [ { logSeq, deviceId, seq, ts, record, kind, field, value }, ... ], more: true|false }
  or     { resync: true }  when after < the first sequence number still in the log

GET /scopes/{scope}/snapshot
  reply: { atSeq, acceptedThrough: { deviceId: seq, ... }, records: [ ... including tombstones and per-field keys ... ] }

WS  /scopes/{scope}/watch      server -> device: { scope, head: <newest logSeq> }   (a poke; the device pulls)
```
- **Push is idempotent:** sending the same batch twice changes nothing the second time, and the reply says how far the server has got, so the device can drop what is already stored even if an earlier reply was lost.
- **Pull is a pure read** at a position; the server keeps no per-device state for it. Cursors live on the devices.
- **The snapshot carries `acceptedThrough`**, so a device that resyncs knows which of its pending ops are already inside the snapshot (re-applying those would double counters).
- **Ops carry their keys** (`ts`, device, seq) so that every replica can merge without asking the server.

## 6. Step 4: the data model
| Store | Key | Value | Notes |
|---|---|---|---|
| Change log | (scope, logSeq) | the op | append-only; truncated from the front after N days or N ops |
| Accepted-through | (scope, deviceId) | highest device seq stored | the de-duplication table, updated in the same transaction as the log append |
| Current state | (scope, record) | per field: value + key; existence key; newest-delete key; increments | what snapshots are made from; tombstones kept |
| Device registry | (user, deviceId) | last seen, push token | for pokes and for deciding when a tombstone can be dropped |
| On the device | record → same shape as current state; `cursor`; pending queue; own op ids | | one local database transaction per applied op (state + cursor) |

**The merge rule used everywhere (server, devices, and the simulation's truth):**
- Every op has a key `(ts, deviceId, seq)`, compared in that order. No two ops have the same key.
- A field's value is the value of the set-op with the largest key.
- A record exists if the op with the largest key among all its ops is not a delete.
- A delete also clears everything older: a field or an increment shows only if its key is larger than the newest delete's key.
- A counter is the sum of the increments newer than the newest delete.
- Each part is a maximum or a sum, so the order of arrival doesn't matter. A maximum is also unchanged by a duplicate; a sum is not, which is why increments need exactly-once delivery (de-duplication by op id).

## 7. Step 5: the high-level design
```text
 device                                     sync gateway (WebSocket / HTTPS)            scope shard (owner of scope 42)
 ┌────────────────────────────┐   push ops     ┌──────────────┐   route by scope   ┌──────────────────────────────────────┐
 │ UI ─► local DB (state)     │ ─────────────► │  auth, rate  │ ─────────────────► │ 1. drop ops with seq <= acceptedThru │
 │        ▲     pending queue │ ◄───────────── │  limits,     │ ◄───────────────── │ 2. append to log, apply to state,    │
 │        │     cursor        │  acceptedThru  │  connections │   poke: head=981   │    raise acceptedThru: ONE txn       │
 │  pull: apply op + cursor   │ ◄──── pull ─── │              │ ◄──── poke ─────── │ 3. reply, then poke watchers          │
 │  in one local transaction  │                └──────────────┘                    │ log truncation + snapshots (tombstones)│
 └────────────────────────────┘                                                    └──────────────────────────────────────┘
```
**A push, step by step:**
1. The user edits; the app writes the op to the local state and the pending queue in one local transaction, and the screen updates.
2. When online, the device sends the oldest pending ops (up to a batch size) in seq order.
3. The shard skips ops with seq ≤ acceptedThrough for that device, appends the rest to the log, applies them to the current state and raises acceptedThrough, all in one durable transaction.
4. Only then does it reply `acceptedThrough`, and the device removes those ops from its queue. If the reply is lost, the device sends them again; step 3 skips them.
5. The shard pokes the scope's other connected devices.

**A pull, step by step:**
1. The device asks for ops after its cursor.
2. For each op: if it is the device's own op (already applied when it was made), it skips applying it and just drops it from pending; otherwise it merges it. It also advances its HLC past the op's timestamp. The op and the new cursor are written in one local transaction.
3. If the server says `resync`, the device downloads a snapshot, replaces its state with it, re-applies its pending ops that the snapshot doesn't contain (seq > acceptedThrough), and sets its cursor to the snapshot's position.

## 8. Deep dive: conflicts, clocks and the merge rule
> **In one line:** give every op a key that sorts the same way everywhere and that is larger than every key its author had seen; then "largest key wins" per field is both convergent and respects intent.
>
> **Picture:** numbered tickets at a counter. Everyone agrees on the order because it's printed on the ticket, not decided by who shouts first.

**Why "the server's arrival order wins" is not enough:** devices apply their own edits immediately, so the server's arrival order is not the order every device saw. A device that applied A then got B from the server, and another that applied B then got A, would end with different values unless the rule depends only on the ops themselves.

**Why per field and not per record:** if Asha changes the title and Ben changes the due date of the same task while both are offline, per-record LWW keeps one whole record and throws away the other edit. Per-field LWW keeps both. Figma has described per-property last-writer-wins for its multiplayer document model, as I know it.

**Why wall clocks are not enough (the simulation's `WALL_CLOCK_TS`):**
- Device A's clock is 30 ms fast. A sets the title at its time 1,030.
- Device B (clock correct) pulls A's edit at real time 1,010 and, having seen it, changes the title at its time 1,020.
- By wall clock, B's later edit (1,020) loses to A's earlier one (1,030). The user who saw A's title and replaced it sees their change undone. In the simulation, this happened to 11 edits under the bug, and to 0 with the HLC.

**The hybrid logical clock, by hand** (time `l`, counter `c`; the key prints as l.c):
| Event | wall time | state before | rule | state after / key |
|---|---|---|---|---|
| B makes an edit | 1,000 | 0.0 | wall time is larger: l = 1,000, c = 0 | **1000.0** |
| B makes another edit in the same ms | 1,000 | 1000.0 | wall time not larger: c + 1 | **1000.1** |
| B receives A's op with key 1030.0 | 1,010 | 1000.1 | l = max(1000, 1010, 1030) = 1030, from the remote: c = 0 + 1 | 1030.1 |
| B makes an edit | 1,020 | 1030.1 | wall time 1,020 is not larger than 1,030: c + 1 | **1030.2** > 1030.0 ✓ |
| B makes an edit later | 1,040 | 1030.2 | wall time larger: l = 1,040, c = 0 | **1040.0** |

So the key stays within the clock skew of real time but never goes backwards past anything seen. Ties are still possible between devices that never saw each other's ops (both 1000.0), and then **any fixed tie-break works, as long as everyone uses the same one**: here the device id, then the seq. Without it (`TIE_NO_CLIENT_ID`), replicas keep whichever arrived first, and they disagree.

**Deletes, by hand.** Record 7 has title "Milk" with key 1000.0 on all devices.
1. Device A deletes record 7 at key 1050.0. Device B, offline, changes its title to "Oat milk" at key 1040.0 (earlier).
2. The server gets A's delete first, then B's set. Without a tombstone it would have nothing to compare B's set with and would create the record again: the deleted item comes back.
3. With the rule: existence = the op with the largest key = the delete (1050.0 > 1040.0), so the record stays deleted, and B's set is older than the newest delete, so it would stay hidden even if the record were re-created later at key 1060.0.
4. If B's edit had been *after* the delete (key 1070.0), the record would come back with only that new field: "edit wins over an older delete". That is a product choice; the alternative ("delete always wins") is equally convergent. What matters is that it's the same everywhere.

**Counters.** Two devices each add 1 to `votes` = 5 while offline. LWW on the value would give 6; the users meant 7. So counters are stored as increments and summed. The price: a duplicate increment would count twice, so increments rely on exactly-once delivery: de-duplication at the server (`NO_PUSH_DEDUP` breaks it) and skipping one's own ops on pull (`CLIENT_DOUBLE_APPLY_OWN` breaks it).

**What LWW can't do:** merge two edits to the same text field (both typed into the same note body). For that you need a text CRDT or OT inside that field. Many apps use LWW for structured fields and a CRDT only for long text.

## 9. The simulation: convergence under lost replies, crashes, truncation and skewed clocks
> **In one line:** let 8 devices misbehave for 600 ticks, then let them settle, and check that every replica equals the merge of every op by definition; then plant 10 realistic bugs and check that each one breaks it.
>
> **Picture:** the fridge list experiment run a thousand times, with people losing their copies, the postman losing letters and the fridge occasionally falling over.

```java
import java.util.*;

// Offline-first sync: clients edit a shared set of records while offline, push their pending operations when online (retried, so the server
// de-duplicates by operation id), pull the server's change log by cursor, and resync from a snapshot when the log has been truncated past them.
// Merge rule: per-field last-writer-wins on a hybrid logical clock key (time, counter, client), deletes as a newest-delete marker, counters as
// increments newer than the last delete. After the last sync every client must equal the server, and the server must equal the merge of every
// operation ever made, computed straight from the definition.
public class SyncSim {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final int SET = 0, INCR = 1, DEL = 2, FIELDS = 3;

    // key = (ts, client, seq); ts is a hybrid logical clock: (physical << 8) | counter
    record Op(int client, int seq, long ts, int rec, int kind, int field, int value, long seenKeyTs, int seenClient, int seenSeq) {
        long id() { return (long) client << 32 | seq; }
    }
    static int cmp(long ts1, int c1, int s1, long ts2, int c2, int s2) {
        if (ts1 != ts2) return Long.compare(ts1, ts2);
        if (bug("TIE_NO_CLIENT_ID")) return 0;                                   // equal times: whoever arrived first stays
        if (c1 != c2) return Integer.compare(c1, c2);
        return Integer.compare(s1, s2);
    }
    static int cmp(Op a, Op b) { return a == null ? (b == null ? 0 : -1) : b == null ? 1 : cmp(a.ts, a.client, a.seq, b.ts, b.client, b.seq); }

    // ---------- one replica's state: the same code runs on the server and on every client ----------
    static final class Rec {
        Op[] field = new Op[FIELDS]; Op exists; Op lastDelete; List<Op> incs = new ArrayList<>();
        Rec copy() { Rec r = new Rec(); r.field = field.clone(); r.exists = exists; r.lastDelete = lastDelete; r.incs = new ArrayList<>(incs); return r; }
    }
    static final class Store {
        TreeMap<Integer, Rec> recs = new TreeMap<>();
        void apply(Op o) {                                                      // not idempotent on purpose: counters add; callers de-duplicate
            Rec r = recs.computeIfAbsent(o.rec, k -> new Rec());
            if (cmp(o, r.exists) > 0) r.exists = o;
            if (o.kind == DEL) { if (cmp(o, r.lastDelete) > 0) r.lastDelete = o; }
            else if (o.kind == SET) { if (cmp(o, r.field[o.field]) > 0) r.field[o.field] = o; }
            else r.incs.add(o);
        }
        Op winner(int rec, int f) { Rec r = recs.get(rec); return r == null ? null : r.field[f]; }
        String visible() {
            StringBuilder sb = new StringBuilder();
            for (var e : recs.entrySet()) {
                Rec r = e.getValue(); if (r.exists == null || r.exists.kind == DEL) continue;
                sb.append(e.getKey()).append('{');
                for (int f = 0; f < FIELDS; f++) { Op w = r.field[f]; if (w != null && (bug("DELETE_LOSES_TO_OLD_SET") || cmp(w, r.lastDelete) > 0)) sb.append(f).append('=').append(w.value).append(' '); }
                long c = 0; for (Op i : r.incs) if (cmp(i, r.lastDelete) > 0) c += i.value;
                sb.append("n=").append(c).append("} ");
            }
            return sb.toString();
        }
        Store copy(boolean withTombstones) {
            Store s = new Store();
            for (var e : recs.entrySet()) if (withTombstones || (e.getValue().exists != null && e.getValue().exists.kind != DEL)) s.recs.put(e.getKey(), e.getValue().copy());
            return s;
        }
    }

    // ---------- the server: change log with sequence numbers, de-duplication, truncation, snapshots ----------
    static final class Server {
        Store state = new Store(); List<Op> log = new ArrayList<>(); long base = 0;   // log.get(i) has sequence number base + i + 1
        Set<Long> applied = new HashSet<>(); Map<Integer, Integer> maxSeq = new HashMap<>(); List<Op> buffer = new ArrayList<>();
        long dupSuppressed, lostInCrash, truncations;
        long head() { return base + log.size(); }
        void accept(Op o) {
            if (!bug("NO_PUSH_DEDUP") && applied.contains(o.id())) { dupSuppressed++; return; }
            applied.add(o.id()); state.apply(o); log.add(o); maxSeq.merge(o.client, o.seq, Math::max);
        }
        // returns true if acknowledged
        boolean push(List<Op> ops) {
            if (bug("ACK_BEFORE_DURABLE")) { for (Op o : ops) if (!applied.contains(o.id()) && buffer.stream().noneMatch(b -> b.id() == o.id())) buffer.add(o); return true; }
            for (Op o : ops) accept(o);                                         // applied and durable before the acknowledgement
            return true;
        }
        void flush() { for (Op o : buffer) accept(o); buffer.clear(); }
        void crash() { lostInCrash += buffer.size(); buffer.clear(); }          // anything not yet durable is gone
        List<Op> pull(long cursor, int limit) {
            int from = (int) (cursor - base); List<Op> out = new ArrayList<>();
            for (int i = from; i < log.size() && out.size() < limit; i++) out.add(log.get(i));
            return out;
        }
        void truncate(long keep) { long cut = head() - keep; if (cut > base) { log.subList(0, (int) (cut - base)).clear(); base = cut; truncations++; } }
    }

    // ---------- a client ----------
    static final class Client {
        final int id; final long skew; Store store = new Store(); long cursor = 0; List<Op> pending = new ArrayList<>(); Set<Long> own = new HashSet<>();
        long l = 0; int c = 0; int seq = 0; boolean online = true;
        Client(int id, long skew) { this.id = id; this.skew = skew; }
        long now(int tick) { return tick * 10L + skew; }
        long stamp(int tick) {                                                   // hybrid logical clock for a local event
            long pt = now(tick);
            if (bug("WALL_CLOCK_TS")) return pt << 8;
            if (pt > l) { l = pt; c = 0; } else c++;
            return l << 8 | c;
        }
        void observe(long ts, int tick) {                                        // hybrid logical clock on receiving a remote key
            if (bug("WALL_CLOCK_TS")) return;
            long rl = ts >> 8; int rc = (int) (ts & 0xFF); long pt = now(tick);
            long nl = Math.max(Math.max(l, rl), pt);
            if (nl == l && nl == rl) c = Math.max(c, rc) + 1; else if (nl == l) c++; else if (nl == rl) c = rc + 1; else c = 0;
            l = nl;
        }
    }

    record World(String text, long ops, long violations) {}
    static World run(long seed) {
        Random r = new Random(seed); int nClients = 8, ticks = 600, nRecs = 40;
        Server sv = new Server(); List<Client> cs = new ArrayList<>(); List<Op> all = new ArrayList<>();
        for (int i = 0; i < nClients; i++) cs.add(new Client(i + 1, (r.nextInt(7) - 3) * 10L));   // clocks up to 30 ms apart, on a 10 ms grid so equal times happen
        long pushes = 0, lostAcks = 0, resyncs = 0, clientCrashes = 0, serverCrashes = 0, pulled = 0;
        for (int t = 1; t <= ticks + 200; t++) {
            boolean finalPhase = t > ticks;
            for (Client cl : cs) {
                int back = cl.id >= 7 ? 1 : 15;                                    // clients 7 and 8 are travellers: long spells offline
                if (!finalPhase && r.nextInt(100) < (cl.online ? 6 : back)) cl.online = !cl.online;
                if (finalPhase) cl.online = true;
                if (!finalPhase && r.nextInt(100) < 35) {                        // make a local edit, online or not
                    int rec = r.nextInt(nRecs), k = r.nextInt(100), kind = k < 70 ? SET : k < 90 ? INCR : DEL, f = r.nextInt(FIELDS);
                    Op seen = kind == SET ? cl.store.winner(rec, f) : null; long ts = cl.stamp(t);
                    Op o = new Op(cl.id, ++cl.seq, ts, rec, kind, f, kind == INCR ? 1 + r.nextInt(5) : r.nextInt(1000),
                        seen == null ? -1 : seen.ts, seen == null ? 0 : seen.client, seen == null ? 0 : seen.seq);
                    cl.store.apply(o); cl.pending.add(o); cl.own.add(o.id()); all.add(o);
                }
                if (!cl.online) continue;
                if (!cl.pending.isEmpty()) {                                      // push a batch; the reply can be lost
                    List<Op> batch = new ArrayList<>(cl.pending.subList(0, Math.min(20, cl.pending.size()))); pushes++;
                    boolean ok = sv.push(batch);
                    if (ok && (finalPhase || r.nextInt(100) >= 10)) cl.pending.removeAll(batch); else lostAcks++;
                }
                if (cl.cursor < sv.base) {                                       // the log no longer reaches back to us: snapshot resync
                    resyncs++;
                    if (bug("RESYNC_MERGE_NO_TOMBSTONES")) { Store snap = sv.state.copy(false); for (var e : snap.recs.entrySet()) cl.store.recs.put(e.getKey(), e.getValue()); }
                    else cl.store = sv.state.copy(true);
                    int known = sv.maxSeq.getOrDefault(cl.id, 0);
                    cl.pending.removeIf(o -> o.seq <= known);                    // the server already has these
                    if (bug("PENDING_DROPPED_ON_RESYNC")) cl.pending.clear();
                    for (Op o : cl.pending) cl.store.apply(o);                   // re-apply what the server hasn't seen yet
                    cl.cursor = sv.head();
                    for (Rec rc : cl.store.recs.values()) for (Op o : rc.field) if (o != null) cl.observe(o.ts, t);
                }
                for (int page = 0; page < 5; page++) {                           // pull up to 5 pages of 25
                    List<Op> got = sv.pull(cl.cursor, 25); if (got.isEmpty()) break;
                    boolean crash = !finalPhase && r.nextInt(100) < 3; int stopAt = crash ? got.size() / 2 : got.size();
                    long last = cl.cursor + got.size();
                    if (bug("CURSOR_BEFORE_APPLY")) cl.cursor = last;
                    for (int i = 0; i < stopAt; i++) {
                        Op o = got.get(i); pulled++;
                        if (bug("CLIENT_DOUBLE_APPLY_OWN") || !cl.own.contains(o.id())) cl.store.apply(o);
                        cl.observe(o.ts, t);
                        if (!bug("CURSOR_BEFORE_APPLY")) cl.cursor++;               // the state and the cursor move together
                    }
                    if (crash) { clientCrashes++; break; }
                    if (bug("PULL_LIMIT_OFF_BY_ONE") && got.size() == 25) cl.cursor++;
                    if (got.size() < 25) break;
                }
            }
            if (!finalPhase && r.nextInt(100) < 2) { serverCrashes++; sv.crash(); }
            sv.flush();
            if (t % 50 == 0 && !finalPhase) sv.truncate(150);
        }
        // the truth: merge every operation ever made, by the definition, in creation order (the order doesn't matter for a correct merge)
        Store ref = new Store(); Set<String> save = new HashSet<>(BUGS); BUGS.removeAll(Set.of("NO_PUSH_DEDUP", "CLIENT_DOUBLE_APPLY_OWN"));
        boolean tieBug = BUGS.remove("TIE_NO_CLIENT_ID"), delBug = BUGS.remove("DELETE_LOSES_TO_OLD_SET");
        List<Op> shuffled = new ArrayList<>(all); Collections.shuffle(shuffled, new Random(seed + 1));
        for (Op o : shuffled) ref.apply(o);
        String refText = ref.visible();
        long violations = 0;                                                     // an edit made after seeing another must beat it
        for (Op o : all) if (o.kind == SET && o.seenKeyTs >= 0 && cmp(o.seenKeyTs, o.seenClient, o.seenSeq, o.ts, o.client, o.seq) >= 0) violations++;
        BUGS.addAll(save); if (tieBug) BUGS.add("TIE_NO_CLIENT_ID"); if (delBug) BUGS.add("DELETE_LOSES_TO_OLD_SET");
        Map<String, Set<Integer>> byTime = new HashMap<>(); long ties = 0;     // edits to the same field at the same clock time by different clients
        for (Op o : all) if (o.kind == SET) byTime.computeIfAbsent(o.rec + ":" + o.field + ":" + o.ts, k -> new HashSet<>()).add(o.client);
        for (Set<Integer> v : byTime.values()) if (v.size() > 1) ties++;
        if (DUMP != null) { for (Op o : all) DUMP.add(o.client + " " + o.seq + " " + o.ts + " " + o.rec + " " + o.kind + " " + o.field + " " + o.value + " " + o.seenKeyTs + " " + o.seenClient + " " + o.seenSeq); DUMP.add("SERVER " + sv.state.visible()); }
        String svText = sv.state.visible(); int diverged = 0; long pendingLeft = 0;
        for (Client cl : cs) { if (!cl.store.visible().equals(svText)) diverged++; pendingLeft += cl.pending.size(); }
        boolean serverOk = svText.equals(refText);
        int live = refText.isEmpty() ? 0 : refText.split("} ").length;
        String text = String.format("world %d: %,d ops (%d clients, %d records, %d live at the end), %,d pushes, %,d lost replies, %,d duplicates suppressed, %,d ops pulled, %d resyncs, %d client crashes mid-pull, %d server crashes (%d ops lost), %d truncations, %d same-time edit ties%n  server equals the merge of all ops: %s; clients different from the server: %d of %d; ops still pending: %d; edits that lost to an edit they had seen: %d",
            seed, all.size(), nClients, nRecs, live, pushes, lostAcks, sv.dupSuppressed, pulled, resyncs, clientCrashes, serverCrashes, sv.lostInCrash, sv.truncations, ties, serverOk, diverged, nClients, pendingLeft, violations);
        return new World(text, (serverOk ? 0 : 1) + diverged, violations);
    }

    static List<String> DUMP = null;
    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--dump")) { DUMP = new ArrayList<>(); for (long s : new long[]{102, 103, 104, 105}) { run(s); DUMP.add("END"); } DUMP.forEach(System.out::println); return; }
        System.out.println("== correct version ==");
        long[] seeds = {102, 103, 104, 105}; long bad = 0, viol = 0;
        for (long s : seeds) { World w = run(s); System.out.println(w.text()); bad += w.ops(); viol += w.violations(); }
        System.out.println("all worlds: failures " + bad + ", causality violations " + viol);
        System.out.println("== planted bugs (failures = server wrong + clients diverged, over 4 worlds) ==");
        String[] bugs = {"NO_PUSH_DEDUP", "CLIENT_DOUBLE_APPLY_OWN", "CURSOR_BEFORE_APPLY", "PULL_LIMIT_OFF_BY_ONE", "TIE_NO_CLIENT_ID", "WALL_CLOCK_TS", "RESYNC_MERGE_NO_TOMBSTONES", "PENDING_DROPPED_ON_RESYNC", "DELETE_LOSES_TO_OLD_SET", "ACK_BEFORE_DURABLE"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b); long f = 0, v = 0, serverWrong = 0;
            for (long s : seeds) { World w = run(s); f += w.ops(); v += w.violations(); if (w.text().contains("all ops: false")) serverWrong++; }
            BUGS.clear(); if (f + v > 0) caught++;
            System.out.printf("%-27s failures %2d (server wrong in %d of 4 worlds), causality violations %,d%n", b, f, serverWrong, v);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== correct version ==
world 102: 1,681 ops (8 clients, 40 records, 39 live at the end), 1,127 pushes, 104 lost replies, 157 duplicates suppressed, 11,456 ops pulled, 4 resyncs, 86 client crashes mid-pull, 8 server crashes (0 ops lost), 11 truncations, 1 same-time edit ties
  server equals the merge of all ops: true; clients different from the server: 0 of 8; ops still pending: 0; edits that lost to an edit they had seen: 0
world 103: 1,703 ops (8 clients, 40 records, 36 live at the end), 1,167 pushes, 120 lost replies, 187 duplicates suppressed, 11,061 ops pulled, 5 resyncs, 80 client crashes mid-pull, 15 server crashes (0 ops lost), 11 truncations, 6 same-time edit ties
  server equals the merge of all ops: true; clients different from the server: 0 of 8; ops still pending: 0; edits that lost to an edit they had seen: 0
world 104: 1,678 ops (8 clients, 40 records, 33 live at the end), 1,114 pushes, 112 lost replies, 240 duplicates suppressed, 11,250 ops pulled, 2 resyncs, 85 client crashes mid-pull, 8 server crashes (0 ops lost), 11 truncations, 4 same-time edit ties
  server equals the merge of all ops: true; clients different from the server: 0 of 8; ops still pending: 0; edits that lost to an edit they had seen: 0
world 105: 1,725 ops (8 clients, 40 records, 35 live at the end), 1,115 pushes, 113 lost replies, 146 duplicates suppressed, 11,855 ops pulled, 3 resyncs, 70 client crashes mid-pull, 25 server crashes (0 ops lost), 11 truncations, 2 same-time edit ties
  server equals the merge of all ops: true; clients different from the server: 0 of 8; ops still pending: 0; edits that lost to an edit they had seen: 0
all worlds: failures 0, causality violations 0
== planted bugs (failures = server wrong + clients diverged, over 4 worlds) ==
NO_PUSH_DEDUP               failures 18 (server wrong in 4 of 4 worlds), causality violations 0
CLIENT_DOUBLE_APPLY_OWN     failures 32 (server wrong in 0 of 4 worlds), causality violations 0
CURSOR_BEFORE_APPLY         failures 19 (server wrong in 0 of 4 worlds), causality violations 0
PULL_LIMIT_OFF_BY_ONE       failures 23 (server wrong in 0 of 4 worlds), causality violations 0
TIE_NO_CLIENT_ID            failures  5 (server wrong in 2 of 4 worlds), causality violations 0
WALL_CLOCK_TS               failures  0 (server wrong in 0 of 4 worlds), causality violations 11
RESYNC_MERGE_NO_TOMBSTONES  failures  8 (server wrong in 0 of 4 worlds), causality violations 0
PENDING_DROPPED_ON_RESYNC   failures  4 (server wrong in 4 of 4 worlds), causality violations 0
DELETE_LOSES_TO_OLD_SET     failures  4 (server wrong in 4 of 4 worlds), causality violations 0
ACK_BEFORE_DURABLE          failures 16 (server wrong in 3 of 4 worlds), causality violations 0
10/10 planted bugs caught
```

**Reading the output:**
- **Correct version:** in all 4 worlds the server equals the merge of all ops, 0 of 8 devices differ, nothing is pending, and no edit lost to one its author had seen. That holds through 104 to 120 lost replies per world (all recognised: the "duplicates suppressed" column), 70 to 86 crashes in the middle of a pull, 2 to 5 snapshot resyncs and 8 to 25 server crashes.
- **"0 ops lost" in server crashes** is because the correct server makes ops durable before acknowledging them, so a crash has nothing unacknowledged to lose.
- **Each bug fails, and how it fails is informative:**
  - `NO_PUSH_DEDUP`: retried pushes are applied twice; counters are too large on the server (wrong in 4 of 4 worlds) and so on everyone.
  - `CLIENT_DOUBLE_APPLY_OWN`: the server is right, but each device counts its own increments twice: every device differs (32 = 8 × 4).
  - `CURSOR_BEFORE_APPLY`: the device saves the new cursor first, crashes halfway through the page and never asks for the rest: devices miss ops for good.
  - `PULL_LIMIT_OFF_BY_ONE`: after each full page the device sets the cursor one too far and skips an op.
  - `TIE_NO_CLIENT_ID`: equal timestamps are rare (1 to 6 ties per world), but each one can split the replicas.
  - `WALL_CLOCK_TS`: every replica agrees (they all use the same wrong keys), so convergence alone would never catch it. Only the intent check does: 11 edits lost to edits their authors had already seen.
  - `RESYNC_MERGE_NO_TOMBSTONES`: the snapshot leaves out deleted records and the device merges it into its old state, so records deleted while it was away stay on the device forever.
  - `PENDING_DROPPED_ON_RESYNC`: the device throws away its unsent edits when it resyncs: lost writes (the server is wrong in every world).
  - `DELETE_LOSES_TO_OLD_SET`: fields older than the delete reappear when the record is re-created; all replicas agree on the wrong answer, so only the comparison with the definition catches it.
  - `ACK_BEFORE_DURABLE`: the server replies before the op is durable; a crash in between loses ops the device has already dropped.
- **Two lessons from the bug list:** checking that replicas agree is not enough (3 of the 10 bugs make everyone agree on a wrong state), and the riskiest code is the rare path (resync) that normal testing never reaches; the first version of this simulation didn't reach it either.

## 10. Deep dive: exactly-once effects, cursors and catching up
> **In one line:** at-least-once delivery plus an idempotent receiver gives exactly-once effects; a cursor written in the same transaction as the state makes pulls crash-safe; a snapshot with tombstones and acceptedThrough makes truncation safe.
>
> **Picture:** a bank paying a cheque: the cheque number (op id) is recorded with the payment, so presenting the same cheque twice does nothing, and the statement page you have read up to (cursor) is written on the same page as the balance.

**Push: why the device can't simply "send once".** The network can fail after the server applied the batch but before the reply arrives. The device can't tell that from "the batch never arrived", so it must retry, so the server must de-duplicate. Two ways:
- **Remember every op id** (a set). Works for any order but grows without bound (1.4 TB for 30 days in the estimates, and 1,670–1,813 ms for 2.1 million checks in the benchmark, mostly allocation).
- **Remember the highest seq per device** and require in-order pushes. One number per device, 2.1–2.3 ms for the same checks, the same answer. The device must then never skip a seq and must resend from the oldest unacknowledged op.

**Ack after durable.** The reply means "you can forget this op". If the server replies before the op is written durably (`ACK_BEFORE_DURABLE`), a crash loses an op that no one has any more. Write the log entry, the state change and acceptedThrough in one transaction, then reply.

**Pull: the cursor and the state move together.** The device applies op 41 and saves cursor 41 in one local transaction. If it crashes after op 41, it resumes at 42: nothing missed and nothing applied twice. If it saves the cursor first (`CURSOR_BEFORE_APPLY`) it skips ops; if it saves it much later it re-applies ops, which is harmless for LWW but double-counts increments unless it also de-duplicates by op id.

**Own ops come back.** A device's own op appears in the log too. The device already applied it, so it must not apply it again (for increments), but it uses it as an acknowledgement and to keep its clock moving.

**Catching up after a long absence.**
1. The server truncates the log to keep it bounded (here: the last 150 ops; in production: 30 days, or until every active device has passed a point).
2. A device whose cursor is before the first kept op gets `resync`.
3. It downloads the snapshot, which includes **tombstones and per-field keys**, not just the visible values; otherwise its later merges would have nothing to compare with.
4. It **replaces** its local state (merging an old local state into a snapshot without tombstones brings deleted records back on that device: `RESYNC_MERGE_NO_TOMBSTONES`).
5. It re-applies its pending ops with seq > acceptedThrough and keeps them queued to push (dropping them is `PENDING_DROPPED_ON_RESYNC`).

**When can a tombstone be forgotten?** Only when no op older than it can still arrive: every device that might hold such an op has pushed past it, or is forced to resync and drop its stale ops. Systems pick a horizon (e.g. 30–90 days) and refuse pushes from devices older than that (they must resync first). Apple's CloudKit, for example, gives devices a server change token and can tell a device its token has expired so it must refetch everything, as I know it.

**Delta or snapshot?** The benchmark (section 11) measured a snapshot of 5,000 records at 272,760 bytes gzipped; a delta of 1,000 ops was 7% of that and 10,000 ops 68%. So send deltas while the gap is small and switch to a snapshot when the delta would be larger, or when the log no longer reaches back.

## 11. Deep dive: the costs, timed
> **In one line:** merging is tens of millions of ops per second per core, de-duplication by highest seq is hundreds of times cheaper than a set of ids, a page of the log by index is about ten times cheaper than through a tree, and a snapshot is worth a few thousand ops.

```java
import java.io.*;
import java.util.*;
import java.util.zip.*;

// Costs behind sync, measured: merging ops into state, de-duplicating op ids, reading a page of the change log, and snapshot vs delta sizes.
public class SyncBench {
    static volatile long sink;
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    public static void main(String[] a) throws IOException {
        Random r = new Random(1021); int N = 2_000_000, RECS = 100_000, F = 4;
        long[] ts = new long[N]; int[] rec = new int[N], fld = new int[N], val = new int[N], cli = new int[N], seq = new int[N];
        int[] perClient = new int[1000];
        for (int i = 0; i < N; i++) { ts[i] = (i / 4 + r.nextInt(200)) << 8; rec[i] = r.nextInt(RECS); fld[i] = r.nextInt(F); val[i] = r.nextInt(1_000_000); cli[i] = r.nextInt(1000); seq[i] = ++perClient[cli[i]]; }
        System.out.println("== 1. merging " + String.format("%,d", N) + " ops into " + String.format("%,d", RECS) + " records, last writer wins per field (best of 5) ==");
        Runnable lwwArr = () -> {
            long[] kt = new long[RECS * F]; int[] kc = new int[RECS * F], v = new int[RECS * F]; Arrays.fill(kt, -1);
            for (int i = 0; i < N; i++) { int s = rec[i] * F + fld[i]; if (ts[i] > kt[s] || ts[i] == kt[s] && cli[i] > kc[s]) { kt[s] = ts[i]; kc[s] = cli[i]; v[s] = val[i]; } }
            long h = 0; for (int x : v) h = h * 31 + x; sink = h;
        };
        Runnable lwwMap = () -> {
            HashMap<Long, long[]> m = new HashMap<>();
            for (int i = 0; i < N; i++) { long k = (long) rec[i] * F + fld[i]; long[] w = m.get(k);
                if (w == null) m.put(k, new long[]{ts[i], cli[i], val[i]}); else if (ts[i] > w[0] || ts[i] == w[0] && cli[i] > w[1]) { w[0] = ts[i]; w[1] = cli[i]; w[2] = val[i]; } }
            long h = 0; for (long q = 0; q < (long) RECS * F; q++) { long[] w = m.get(q); h = h * 31 + (w == null ? 0 : w[2]); } sink = h;
        };
        for (int w = 0; w < 2; w++) { lwwArr.run(); lwwMap.run(); }
        double t1 = best(5, lwwArr); long h1 = sink; double t2 = best(5, lwwMap); long h2 = sink;
        System.out.printf("  flat arrays: %.1f ms (%.0f million ops/s); HashMap<Long,long[]>: %.1f ms (%.0f million ops/s); same state %b%n", t1, N / t1 / 1e3, t2, N / t2 / 1e3, h1 == h2);
        System.out.println("== 2. de-duplicating pushes: 2,000,000 op ids, then 100,000 of them re-sent ==");
        int D = N + N / 20; int[] order = new int[D]; for (int i = 0; i < N; i++) order[i] = i; for (int i = N; i < D; i++) order[i] = r.nextInt(N);
        // every client pushes in seq order; the 100,000 re-sends come after the originals, as a retry does
        Runnable set = () -> { HashSet<Long> seen = new HashSet<>(); long dup = 0; for (int k = 0; k < D; k++) { int i = order[k]; if (!seen.add((long) cli[i] << 32 | seq[i])) dup++; } sink = dup; };
        Runnable max = () -> { int[] hi = new int[1000]; long dup = 0; for (int k = 0; k < D; k++) { int i = order[k]; if (seq[i] <= hi[cli[i]]) dup++; else hi[cli[i]] = seq[i]; } sink = dup; };
        for (int w = 0; w < 2; w++) { set.run(); max.run(); }
        double ts1 = best(5, set); long d1 = sink; double ts2 = best(5, max); long d2 = sink;
        System.out.printf("  HashSet of every id: %.1f ms, duplicates found %,d; highest seq per client: %.1f ms, duplicates found %,d%n", ts1, d1, ts2, d2);
        System.out.println("== 3. reading the change log: 100,000 pulls of a 50-op page from a random cursor ==");
        ArrayList<Integer> log = new ArrayList<>(N); TreeMap<Long, Integer> tlog = new TreeMap<>();
        long base = 5_000_000; for (int i = 0; i < N; i++) { log.add(i); tlog.put(base + i * 3L, i); }   // TreeMap keys with gaps, as after compaction
        int[] cur = new int[100_000]; for (int i = 0; i < cur.length; i++) cur[i] = r.nextInt(N - 50);
        Runnable byIndex = () -> { long s = 0; for (int c : cur) for (int i = c; i < c + 50; i++) s += log.get(i); sink = s; };
        Runnable byTree = () -> { long s = 0; for (int c : cur) { int n = 0; for (int v : tlog.tailMap(base + c * 3L, true).values()) { s += v; if (++n == 50) break; } } sink = s; };
        for (int w = 0; w < 2; w++) { byIndex.run(); byTree.run(); }
        double tl1 = best(5, byIndex); long s1 = sink; double tl2 = best(5, byTree); long s2 = sink;
        System.out.printf("  ArrayList by seq - base: %.1f ms (%.2f us per pull); TreeMap.tailMap: %.1f ms (%.2f us per pull); same sum %b%n", tl1, tl1 * 1000 / cur.length, tl2, tl2 * 1000 / cur.length, s1 == s2);
        System.out.println("== 4. catching up: delta vs snapshot for one user (5,000 records x 4 fields) ==");
        int U = 5_000; Random q = new Random(7);
        ByteArrayOutputStream snapRaw = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(snapRaw);
        String[] words = {"buy", "milk", "call", "mum", "fix", "bike", "book", "flight", "pay", "rent", "draft", "report", "plan", "trip"};
        for (int i = 0; i < U; i++) { o.writeInt(i); for (int f = 0; f < F; f++) { o.writeLong(q.nextLong() >>> 20); o.writeInt(q.nextInt(1000)); o.writeUTF(words[q.nextInt(words.length)] + " " + words[q.nextInt(words.length)] + " " + q.nextInt(100)); } }
        byte[] raw = snapRaw.toByteArray();
        double[] tz = new double[1]; byte[][] gz = new byte[1][];
        Runnable zip = () -> { try { ByteArrayOutputStream b = new ByteArrayOutputStream(); try (GZIPOutputStream z = new GZIPOutputStream(b)) { z.write(raw); } gz[0] = b.toByteArray(); } catch (IOException e) { throw new UncheckedIOException(e); } };
        for (int w = 0; w < 3; w++) zip.run();
        tz[0] = best(5, zip);
        System.out.printf("  snapshot: %,d bytes raw, %,d bytes gzipped (%.1f:1), gzip %.1f ms%n", raw.length, gz[0].length, raw.length / (double) gz[0].length, tz[0]);
        for (int k : new int[]{100, 1_000, 10_000}) {
            ByteArrayOutputStream d = new ByteArrayOutputStream(); DataOutputStream od = new DataOutputStream(d);
            for (int i = 0; i < k; i++) { od.writeInt(q.nextInt(1000)); od.writeInt(q.nextInt(1 << 20)); od.writeLong(q.nextLong() >>> 20); od.writeInt(q.nextInt(U)); od.writeByte(q.nextInt(4)); od.writeUTF(words[q.nextInt(words.length)] + " " + q.nextInt(100)); }
            ByteArrayOutputStream b = new ByteArrayOutputStream(); try (GZIPOutputStream z = new GZIPOutputStream(b)) { z.write(d.toByteArray()); }
            System.out.printf("  delta of %,6d ops: %,9d bytes raw, %,9d gzipped (%.0f%% of the gzipped snapshot)%n", k, d.size(), b.size(), 100.0 * b.size() / gz[0].length);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. merging 2,000,000 ops into 100,000 records, last writer wins per field (best of 5) ==
  flat arrays: 31.8 ms (63 million ops/s); HashMap<Long,long[]>: 179.2 ms (11 million ops/s); same state true
== 2. de-duplicating pushes: 2,000,000 op ids, then 100,000 of them re-sent ==
  HashSet of every id: 1759.0 ms, duplicates found 100,000; highest seq per client: 2.3 ms, duplicates found 100,000
== 3. reading the change log: 100,000 pulls of a 50-op page from a random cursor ==
  ArrayList by seq - base: 16.0 ms (0.16 us per pull); TreeMap.tailMap: 201.5 ms (2.02 us per pull); same sum true
== 4. catching up: delta vs snapshot for one user (5,000 records x 4 fields) ==
  snapshot: 540,795 bytes raw, 272,760 bytes gzipped (2.0:1), gzip 39.0 ms
  delta of    100 ops:     3,013 bytes raw,     2,087 gzipped (1% of the gzipped snapshot)
  delta of  1,000 ops:    29,979 bytes raw,    18,888 gzipped (7% of the gzipped snapshot)
  delta of 10,000 ops:   299,912 bytes raw,   184,366 gzipped (68% of the gzipped snapshot)
```

- **Merging:** 2 million ops into 100,000 records × 4 fields took 28.4–31.8 ms with flat arrays (63–70 million ops/s) and 146.3–218.3 ms through a `HashMap<Long, long[]>` (9–14 million ops/s), with the same final state. Even the slow version handles the whole estimated peak (about 100,000 ops/s) on a fraction of a core; the server's cost is the durable write, not the merge.
- **De-duplication:** a `HashSet<Long>` of every op id took 1,670–1,813 ms for 2.1 million checks (most of it boxing 2 million `Long`s and growing the table); the highest seq per device took 2.1–2.3 ms. Both found the same 100,000 duplicates.
- **Log pages:** 100,000 pulls of 50 ops took 16.0–32.3 ms when the log is an array indexed by seq − base (0.16–0.32 µs per pull) and 201.5–272.0 ms through `TreeMap.tailMap` (2.02–2.72 µs per pull). Dense sequence numbers per scope make the cheap version possible; in a database, the same thing is a range scan on the primary key (scope, logSeq).
- **Snapshots:** gzip took 39.0–42.3 ms for 541 KB, and the text-like test data compressed only 2:1 (the estimate assumed 3:1). The delta sizes grow linearly with the number of ops, crossing the snapshot near 15,000 ops for this user.

## 12. Deep dive: scaling, sharding and real-time delivery
- **Shard by scope.** All ops of one scope go to one shard (one leader), which hands out logSeq numbers without coordination. Scopes are small and many, so consistent hashing of scope ids spreads them; a very large shared workspace may get a shard of its own.
- **Per-user and shared scopes.** A user's private data is one scope; each shared list is another. A device syncs several scopes, with one cursor each.
- **Gateways hold connections** (about 50,000 per host in the estimates), authenticate, and route by scope. Pokes go from shard to the gateways that have watchers for that scope (a pub/sub topic per scope, or a gateway lookup table).
- **Replication of a shard:** the log is replicated (Raft or a replicated database) before the reply, which is the "durable" in ack-after-durable.
- **Server-authoritative variants.** Some products (Linear's sync engine, Replicache's model, as I know them) let the server run the mutation and push the authoritative result; the device keeps optimistic changes and re-bases them on each server update. That allows server-side validation ("you can't move a task into an archived project") at the cost of needing the server to confirm.
- **Validation and permissions** happen when the server accepts an op: an op that is not allowed is rejected and the device rolls back its optimistic change (and shows why).
- **Schema changes:** ops carry a schema version; old clients' ops are upgraded on the server, and a client too old to understand new fields is told to update.

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| Reply to a push lost | device retries | server de-duplicates by (device, seq): highest seq per device |
| Server crashes after accepting | ops must not be lost | durable (replicated) append before the reply |
| Device crashes mid-pull | partial page applied | op + cursor in one local transaction; resume after the cursor |
| Device offline for months | cursor older than the log | resync from a snapshot with tombstones; re-apply pending ops not yet accepted |
| Device clock hours wrong | its edits win or lose unfairly | HLC: never behind what it has seen; optionally bound skew (reject keys too far ahead of server time) |
| Duplicate device id (restored backup) | two devices share a seq space | new device id on reinstall or restore; server detects seq going backwards |
| Poison op (crashes the merge or fails validation) | the scope's log is stuck | reject with a reason, device rolls back; never append invalid ops |
| Gateway or poke lost | device not told | devices also pull on app start and every few minutes; pokes are hints, not the source of truth |
| Shard overloaded by one huge scope | latency for its users | move it to its own shard; batch ops; rate-limit the noisy device |

## 14. Java built-ins used today, explained
| Built-in | What it does | Cost |
|---|---|---|
| `record Op(...)` | immutable value class with equals/hashCode/toString | construction O(1) |
| `TreeMap<Integer, Rec>` | records in id order, so the printed state is deterministic | get/put O(log n) |
| `HashMap.computeIfAbsent(k, f)` | get or create a record's entry in one call | O(1) average |
| `HashSet<Long>.add(id)` | returns false if already present: de-duplication in one call | O(1) average, plus a `Long` box per id |
| `Map.merge(k, v, Math::max)` | keep the highest seq per device | O(1) average |
| `ArrayList.subList(0, k).clear()` | truncate the front of the log | O(n) shift |
| `List.removeIf(pred)` | drop pending ops the server already has | O(n) |
| `Collections.shuffle(list, rnd)` | apply ops in a different order for the truth (convergence must not depend on order) | O(n) |
| `TreeMap.tailMap(k, true)` | view of entries from k on, for the log benchmark | O(log n) to find the start |
| `GZIPOutputStream`, `DataOutputStream` | compress and encode the snapshot and deltas | O(n) |
| `Long.compare`, `Integer.compare` | the key comparison (ts, device, seq) without overflow | O(1) |

## 15. Common mistakes
1. **Syncing whole records with "last save wins"**: concurrent edits to different fields are lost.
2. **Using the device's wall clock as the version**: a fast clock wins every conflict; a slow one loses edits made after seeing others.
3. **No tie-break**: equal timestamps resolved by arrival order make replicas disagree.
4. **Deleting by removing**: without a tombstone, an older edit or an old snapshot brings the record back.
5. **Pushes that are not idempotent**: retries double counters or duplicate items.
6. **Acknowledging before durable**.
7. **Saving the cursor separately from the state**.
8. **Snapshots without metadata** (keys and tombstones), or merging a snapshot into stale local state instead of replacing it.
9. **Forgetting pending ops on resync**, or re-applying ones the snapshot already contains.
10. **Treating "replicas agree" as "correct"**: they can agree on the wrong answer.

## 16. Every-corner checklist
- [ ] Every op has a unique id (device, seq) and a key (HLC ts, device, seq) that sorts identically everywhere.
- [ ] The merge rule is per field, uses only max and sum, and depends only on the ops, never on arrival order.
- [ ] Increments are de-duplicated by op id at every hop.
- [ ] The HLC advances on every received op.
- [ ] Deletes leave tombstones; older edits stay hidden; the policy for "edit after delete" is chosen and documented.
- [ ] Pushes are in seq order; the server keeps acceptedThrough per device and replies with it.
- [ ] Log append + state + acceptedThrough in one durable transaction, then the reply.
- [ ] Device applies op + cursor in one local transaction; skips its own ops.
- [ ] Pagination: the next cursor is the last op returned, not +1.
- [ ] Truncated log → resync: snapshot with tombstones, keys and acceptedThrough; replace local state; re-apply pending with seq > acceptedThrough.
- [ ] Tombstones are dropped only after a horizon; older devices must resync.
- [ ] Pokes are hints; devices also pull on start and periodically.
- [ ] Tests: random worlds with lost replies, crashes, truncation and skewed clocks, checked against the definition, plus an intent check.

## 17. Interview questions with answers
1. **How do you resolve conflicts?** Per field, the op with the largest key wins; the key is (HLC timestamp, device id, seq). Deletes are tombstones compared by the same key; counters are sums of increments. All replicas apply the same rule, so they converge.
2. **Why not use timestamps from the device clock?** Clocks are wrong; an edit made after seeing another can get a smaller timestamp and lose. An HLC fixes that by never going behind any timestamp seen.
3. **What is a hybrid logical clock?** A (time, counter) pair: on a local event take max(own time, wall time), bumping the counter if time didn't move; on receipt also take the max with the remote time. It is close to wall time and respects causality.
4. **How do you make retries safe?** Op ids and server-side de-duplication; with in-order pushes, one highest-seq number per device suffices.
5. **How does a device know what's new?** It keeps a cursor (last log seq applied) and pulls ops after it; the server pokes connected devices when a scope's head moves.
6. **What happens to a device offline for 3 months?** Its cursor predates the truncated log, so it resyncs from a snapshot (with tombstones and acceptedThrough) and re-applies its unsent edits.
7. **Why tombstones?** Without them an absent record and a deleted record look the same, and an older edit or stale replica recreates it.
8. **LWW vs CRDT vs OT?** LWW per field is simple and enough for structured data. Counters, sets and text need CRDTs (or OT with a central server) to merge rather than pick. Many products mix: LWW for fields, a CRDT for rich text.
9. **How do you shard?** By sync scope (a user or a shared workspace). One leader per scope assigns log sequence numbers; scopes are independent.
10. **How do you validate edits from offline devices?** The server checks each op when it accepts it and rejects invalid ones; the device rolls back its optimistic change. Server-authoritative designs re-run the mutation on the server.
11. **How do you test it?** Randomised simulation with lost replies, crashes, reordering and clock skew, compared with the merge of all ops by definition, plus planted bugs to show the checks have teeth.

## 18. Scenario-based questions
1. **"Users report that votes on a shared poll sometimes jump by 2 when they tap once."** Increments are applied twice: either retried pushes aren't de-duplicated (`NO_PUSH_DEDUP`) or devices re-apply their own ops when they come back in the pull (`CLIENT_DOUBLE_APPLY_OWN`). Check whether the server's count or only the device's is wrong; the simulation showed the two signatures (server wrong in 4 of 4 worlds vs every device wrong with the server right).
2. **"Items I deleted on my phone come back on my old iPad."** The iPad resynced after the log was truncated and merged a snapshot without tombstones into its old state. Send tombstones in snapshots and replace local state.
3. **"I renamed a task after my colleague did, but their name won."** Their device clock is ahead and you're comparing wall clocks. Switch to an HLC (and consider bounding how far ahead of server time a key may be).
4. **"After the train tunnel, some of my edits were never saved."** Pending ops were dropped: on resync (`PENDING_DROPPED_ON_RESYNC`), or because the server acknowledged before durable and then crashed. Check both paths.
5. **"Two laptops show different titles for the same project and never agree."** A tie with no tie-break, or a merge that depends on arrival order. Add the device id to the key; test with shuffled orders.
6. **"Sync traffic doubled after we added polling every 10 s."** Replace polling with a poke over the open connection; pull only on poke, start-up and a slow periodic check.

## 19. Practice tasks and quick revision
**Practice:** [day-102-practice-problems.md](day-102-practice-problems.md) has 6 problems (C1–C6): compare op keys and merge LWW fields, run a hybrid logical clock, de-duplicate pushes by highest seq, apply pages with a crash-safe cursor, resync from a snapshot with pending ops, and decide delta vs snapshot from sizes. Each is checked against an independent Python model.

**Tasks:**
1. Change the delete policy to "delete always wins" and re-run the simulation: does it still converge? Which bug signatures change?
2. Add a list-ordering field (fractional indexes) so devices can reorder tasks offline; check that two concurrent moves converge.
3. Add server-side validation that rejects 2% of ops; devices must roll back. Check that replicas still converge and no rejected op shows anywhere.
4. Implement tombstone garbage collection with a horizon and a "too old, resync" rule for pushes; plant a bug that drops tombstones too early.
5. Replace the in-order acceptedThrough with a set of op ids and allow devices to push out of order; measure memory.

**Quick revision:**
- Ops with id (device, seq) and key (HLC ts, device, seq); merge per field by largest key; deletes = tombstones; counters = increments.
- Push: in order, retried, de-duplicated by acceptedThrough; reply only after durable.
- Pull: by cursor; op + cursor in one transaction; skip own ops.
- Truncate the log; old devices resync from a snapshot with tombstones and acceptedThrough; re-apply pending.
- Shard by scope; pokes over open connections instead of polling.
- Measured: merge 9–14 (HashMap) to 63–70 (flat arrays) million ops/s, highest-seq de-dup ≈ 2.1–2.3 ms vs 1,670–1,813 ms for a set, log page by index ≈ 0.16–0.32 µs.
