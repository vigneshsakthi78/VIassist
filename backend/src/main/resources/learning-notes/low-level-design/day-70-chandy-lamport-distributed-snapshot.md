# Day 70: Design a Distributed Snapshot (Chandy–Lamport): Markers, Channel State and a Consistent Cut (how to photograph a running system of processes that keep sending money to each other, without stopping it, so the photo adds up: each process records its own state when the snapshot first reaches it and passes a marker down every outgoing channel; each channel's state is what arrives on it after the receiver recorded and before that channel's marker; it needs FIFO channels, and the snapshot is complete only when every process has a marker from every incoming channel; 12 tests, 8 planted bugs plus two harmless-looking variants, a model check on 2,000 random runs with 3,973 snapshots, some started by two processes at once; and, timed, 10 snapshots during 1,000,000 steps on 64 processes)

**Goal:**
- Design a **global snapshot** of a distributed system: a record of every process's state and every channel's in-flight messages that could have happened at one instant, taken while the system keeps running.
- Know what interviewers probe:
  - why you can't just ask every process for its state "at noon" (clocks and messages in flight);
  - what a **consistent cut** is, and what goes wrong with an inconsistent one (money counted twice, or lost);
  - what the **marker** does, and why the algorithm needs **FIFO** channels;
  - what exactly goes into a channel's recorded state;
  - when the snapshot is complete, and who knows it;
  - how this underlies checkpointing in stream processors (as I know it, Flink's barriers) and deadlock or termination detection.
- Ready for: "How do you checkpoint a distributed stream job?", "Take a consistent backup of a sharded ledger without stopping it", "Why must channels be FIFO?", "What if two nodes start a snapshot at once?", "How do you restore from it?".

**Run:** `java SnapLab.java` on JDK 21 (about a second: the tests, the 8 mutants against the tests and against 2,000 random runs each, the real design, and the two harmless variants). The timed part: `javac SnapLab.java SnapTimed.java && java SnapTimed` (about 2 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- The processes and channels are simulated in one thread. A channel is a queue; "the network" picks a random non-empty channel and delivers its head. Each event (a send, a receive) is atomic, so nothing interleaves inside one.
- What I say about the original paper (Chandy and Lamport, 1985), Lai–Yang, and Flink is as I know it; none of them ran today.
- `SnapLab` printed the same output on 6 runs (md5 `bf9d03bd`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 8 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run:** 2 to 6 processes with 0–100 each; a complete graph, or (one run in three) a one-way ring; 30 to 300 steps, each a transfer of 1–50 (45%) or a delivery; 1 to 3 snapshots started at random steps by random processes, and sometimes a second process starts one of the same snapshots too. Then every channel is drained.
  - **Each snapshot is checked the moment it is marked complete:**
    - every snapshot that was started exists and completed;
    - its recorded balances plus its recorded channel messages equal the money in the system;
    - **the cut is consistent:** no transfer is recorded as received whose send is not recorded;
    - a transfer is in a recorded channel **exactly** when it was sent before its sender recorded and received after its receiver recorded.
- **What I simplified, on purpose:**
  - One thread, so "recording the state" is instant. In a real process it means "before handling or sending anything else".
  - The state is one number (a balance). Real states (a stream operator's window, a shard's table) are big, and copying them is the cost (section 10).
  - Every snapshot is kept forever, and the checker sees every message. A real system keeps the last few completed snapshots.
- **Things I changed after a run:**
  - **The checker:** my first random runs checked only the snapshots that existed, after the channels drained. Two mutants failed 0 of 2,000 runs. One shared one state for all snapshots: the second snapshot silently never happened, and the one that existed looked fine. The other declared a snapshot complete when the initiator was done: by the time of the end-of-run check, the rest had finished too. The checker now asks for every started snapshot by id, and checks each one at the moment it is collected, which is when a real system would use it. They now fail 1,313 and 457 runs.
  - **The timed driver:** it rescanned all n² channels after every marker to find new non-empty ones. At 64 processes that is 4,032 × 4,096 checks a snapshot, and it made snapshots look three times as costly (197–209 ns a step against 63–66 on two runs). That was my driver's cost, not the algorithm's, so the driver now hears about each marker through an override of `sendMarkers`.

---

## 1. Words you need today
> **In one line:** the vocabulary of photographing a moving system.
>
> **Picture:** a bank with branches that phone money to each other all day; an auditor wants the bank's total at one moment without closing it.

- **Global state:** every process's local state plus every channel's in-flight messages.
- **Cut:** for each process, a point in its history; events before it are "in the photo".
- **Consistent cut:** if a receive is in the photo, its send is too. (A send in the photo whose receive is not is fine: that message is in flight, so it goes into the channel state.)
- **Marker:** a special message, sent on every outgoing channel right after a process records, that separates "before the snapshot" from "after" on that channel.
- **Channel state:** the messages that arrive on a channel after its receiver recorded and before that channel's marker.
- **Initiator:** a process that starts a snapshot by recording itself. Any process can; several can start the same snapshot.
- **FIFO channel:** messages on one channel arrive in the order sent. The algorithm needs it; without it, use Lai–Yang (as I know it: piggyback a colour bit on every message).
- **Collect:** gathering the pieces once the snapshot is complete, to store or use them.

## 2. Requirements
> **In one line:** a photo of a running system that adds up, taken without stopping it.
>
> **Picture:** the auditor's rule: every branch's till plus every cash bag in a courier van equals the bank's total.

**Functional:**
- Any process can start a snapshot; snapshots have ids, and several can run at once.
- The result: a balance per process and a list of in-flight transfers per channel.
- The result is a consistent cut: it could have been the system's state at one instant, even if it never actually was.
- Know when it's complete, and only then use it.

**Non-functional:**
- No pause: transfers keep flowing while the snapshot is taken.
- O(channels) extra messages a snapshot: one marker per channel.
- Works on any strongly connected graph of FIFO channels (here, complete graphs and one-way rings).

## 3. Entities and responsibilities
> **In one line:** processes that record and forward markers, channels that keep order, and a snapshot object per id.
>
> **Picture:** the branches, the courier vans, and the auditor's form for each audit.

| Entity | Responsibility |
|---|---|
| `World` | processes' balances, the FIFO channels `ch(from, to)`, the event counters, the snapshots |
| `Msg` | a transfer (amount) or a marker (snapshot id), with the sender's and receiver's event numbers |
| `Snap` | per snapshot: who has recorded, their balances and event numbers, which channels are being recorded, the recorded messages, markers seen |
| `record(s, p, from)` | record p's balance, start recording every incoming channel except the marker's own, send markers on every outgoing channel |
| `deliver(f, t)` | deliver the head of channel f→t: a transfer is applied (and recorded if t is recording that channel); a marker records t or stops recording that channel |
| `complete(s)` / `collect()` | every process recorded and has a marker from every incoming channel |
| `verify` / `check` | the four checks above |

## 4. The flow
> **In one line:** record yourself and send markers on the first marker; record each incoming channel until its marker arrives.
>
> **Picture:** a branch, on hearing "audit", counts its till, tells every branch it sends to, then writes down each van that arrives until that branch's "audit" note comes in.

```text
process p, snapshot s:
  first marker for s arrives on channel q→p   (or p starts s itself, with no q)
      record p's balance
      record channel q→p as EMPTY               (everything sent on it before the marker has already arrived: FIFO)
      start recording every other incoming channel r→p
      send a marker for s on every outgoing channel p→x
  a transfer arrives on r→p while p records r→p
      apply it, and add it to s's state for r→p
  a later marker for s arrives on r→p
      stop recording r→p                         (what came after it was sent after r recorded)
  p is done with s when it has a marker on every incoming channel; s is complete when every p is
```

## 5. APIs
> **In one line:** a handful of calls carry the algorithm.
>
> **Picture:** the auditor's instructions, on one page.

```java
void    initiate(int p, int id)         // p records itself for snapshot id and sends markers
void    send(int f, int t, long amt)    // an ordinary transfer on channel f→t
boolean deliver(int f, int t)           // deliver the head of f→t; a marker drives the protocol
boolean complete(Snap s)                // all recorded, all markers in
void    collect()                       // mark complete snapshots, and check each one then
String  verify(World w, Snap s)         // null if the snapshot adds up and its cut is consistent
```

## 6. The key design decisions
> **In one line:** record at the first marker, the marker's own channel is empty, stop each channel at its marker, FIFO, pass markers on, separate state per snapshot, wait for everyone.
>
> **Picture:** the auditor's rules, each learned from a botched audit.

1. **Record the moment the first marker arrives,** before handling anything else.
   - Recording at the process's *next* event instead (a mutant) let a transfer sent after the sender recorded land in the receiver's balance: test 3 counted 120 of 100, and 1,907 random runs failed.
   - It also hung test 2: process 0 got its marker and then did nothing more, so it never recorded.
   - In test 4 it produced a *different* consistent snapshot, which added up (`null` from the checker) but wasn't the one the test expected. Many consistent cuts exist; the algorithm picks one.
2. **Record channel state at all:** with only the balances (a mutant), test 2 totalled 80 of 100: the 20 in flight was lost. That failed 8 tests and 1,373 random runs.
3. **Stop recording a channel at its marker.** Recording on (a mutant) added a transfer sent after the sender recorded: test 6 counted 105 of 100. Failed 997 runs.
4. **The marker's own channel is empty.** FIFO means everything sent before the marker already arrived. Recording it anyway (a mutant) caught a later transfer: test 3 counted 120. Failed 1,326 runs.
5. **FIFO channels.** A network that reorders (a mutant) let a transfer overtake the marker sent before it, so the receiver recorded 70 instead of 50 in test 3. Failed 6 tests and 1,427 runs. Without FIFO, as I know it, Lai–Yang colours every message instead of relying on order.
6. **Every process passes markers on,** not just the initiator. If only the initiator sends them (a mutant), nobody else's channels ever get a marker, and no snapshot completes: 11 tests and all 2,000 runs.
7. **Separate state per snapshot id.** One shared state (a mutant) made the second snapshot a no-op, since every process had "already recorded": tests 9 and 12, and 1,313 runs.
8. **Complete only when every process has every marker.** Declaring it done when the initiator has its markers (a mutant) failed only test 7 and 457 runs, because often the rest finish soon after. A restore from such a snapshot misses whatever the others haven't recorded yet.
9. **Harmless here: send the markers before recording, and send them in reverse order** (section 7). In this simulation, recording and sending markers happen in one atomic event, so their order doesn't matter, and markers on different channels never race each other. In a real process the rule is: record, and send no ordinary message before the markers are out.

## 7. The full program
> **In one line:** processes, channels, the protocol, tests, mutants, model check and harmless variants, in one file.
>
> **Picture:** the auditor's training bank, with every botched audit replayed.

```java
import java.util.*;

public class SnapLab {                                                          // a Chandy-Lamport snapshot of processes moving money over FIFO channels; 12 tests, 8 mutants, a model check
    static final int TRANSFER = 0, MARKER = 1;
    static final class Msg { final int kind, id, snap; final long amt; final int from, to; int sendEv, recvEv = -1; Msg(int k, int id, int snap, long amt, int f, int t) { kind = k; this.id = id; this.snap = snap; this.amt = amt; from = f; to = t; } }
    static final class Snap {                                                   // one snapshot's state in every process
        final int id, initiator; final boolean[] recorded; final long[] bal; final int[] recEv, markers; final boolean[][] recording; final List<List<Msg>> chan = new ArrayList<>(); boolean collected; String verdict;
        Snap(int id, int initiator, int n) { this.id = id; this.initiator = initiator; recorded = new boolean[n]; bal = new long[n]; recEv = new int[n]; markers = new int[n]; recording = new boolean[n][n]; for (int i = 0; i < n * n; i++) chan.add(new ArrayList<>()); }
    }
    static class World {
        final int n; final long[] bal; final boolean[][] link; final int[] inDeg, ev; final List<ArrayDeque<Msg>> ch = new ArrayList<>(); final long total;
        final Map<Integer, Snap> snaps = new TreeMap<>(); final List<Msg> all = new ArrayList<>(); final List<Snap> done = new ArrayList<>(); final Set<Long> late = new LinkedHashSet<>(); final Set<Integer> asked = new TreeSet<>();
        Random rnd = new Random(0); int nextId; long markersSent, transfersSent, recordedInFlight;
        World(long[] bal, boolean[][] link) {
            n = bal.length; this.bal = bal.clone(); this.link = link; inDeg = new int[n]; ev = new int[n]; long t = 0;
            for (int i = 0; i < n; i++) { t += bal[i]; for (int j = 0; j < n; j++) { ch.add(new ArrayDeque<>()); if (link[i][j]) inDeg[j]++; } } total = t;
        }
        ArrayDeque<Msg> ch(int f, int t) { return ch.get(f * n + t); }
        // ---- hooks the mutants and variants override ----
        boolean recordChannels() { return true; }
        boolean stopOnMarker() { return true; }
        boolean fifo() { return true; }
        boolean passMarkersOn() { return true; }
        boolean recordAtMarker() { return true; }
        boolean perSnapshotState() { return true; }
        boolean waitForAll() { return true; }
        boolean markerChannelEmpty() { return true; }
        boolean recordBeforeMarkers() { return true; }
        boolean reverseMarkerOrder() { return false; }
        // ---- the protocol ----
        Snap snap(int id, int initiator) { return snaps.computeIfAbsent(perSnapshotState() ? id : 0, k -> new Snap(id, initiator, n)); }
        void send(int f, int t, long amt) {
            if (!link[f][t] || amt <= 0 || amt > bal[f]) return;
            bal[f] -= amt; Msg m = new Msg(TRANSFER, nextId++, -1, amt, f, t); m.sendEv = ev[f]++; ch(f, t).add(m); all.add(m); transfersSent++;
            recordLate(f);
        }
        void sendMarkers(Snap s, int p) {
            if (!passMarkersOn() && p != s.initiator) return;
            for (int k = 0; k < n; k++) { int q = reverseMarkerOrder() ? n - 1 - k : k; if (link[p][q]) { Msg m = new Msg(MARKER, nextId++, s.id, 0, p, q); m.sendEv = ev[p]; ch(p, q).add(m); markersSent++; } }
        }
        void recordState(Snap s, int p, int markerFrom) {                       // my balance, and start recording every incoming channel except the marker's own (it is empty)
            s.recorded[p] = true; s.bal[p] = bal[p]; s.recEv[p] = ev[p];
            for (int q = 0; q < n; q++) if (link[q][p]) s.recording[q][p] = !(q == markerFrom && markerChannelEmpty());
        }
        void record(Snap s, int p, int markerFrom) {
            if (recordBeforeMarkers()) { recordState(s, p, markerFrom); sendMarkers(s, p); } else { sendMarkers(s, p); recordState(s, p, markerFrom); }
        }
        void initiate(int p, int id) { asked.add(id); Snap s = snap(id, p); if (!s.recorded[p]) record(s, p, -1); }
        void recordLate(int p) {                                                // the mutant's deferred recording: after this event, not at the marker
            for (Iterator<Long> it = late.iterator(); it.hasNext(); ) { long k = it.next(); if (k / 1000 == p) { it.remove(); Snap s = snaps.get(perSnapshotState() ? (int) (k % 1000) : 0); if (!s.recorded[p]) recordState(s, p, -1); } }
        }
        boolean deliver(int f, int t) {
            ArrayDeque<Msg> q = ch(f, t); if (q.isEmpty()) return false;
            Msg m;
            if (fifo() || q.size() == 1) m = q.poll(); else { List<Msg> l = new ArrayList<>(q); m = l.remove(rnd.nextInt(l.size())); q.clear(); q.addAll(l); }   // a network that reorders
            m.recvEv = ev[t]++;
            boolean wasLate = false; for (long k : late) wasLate |= k / 1000 == t;
            if (m.kind == TRANSFER) {
                bal[t] += m.amt;
                if (recordChannels()) for (Snap s : snaps.values()) if (s.recorded[t] && s.recording[f][t]) { s.chan.get(f * n + t).add(m); recordedInFlight++; }
            } else {
                Snap s = snap(m.snap, -1); s.markers[t]++;
                boolean waiting = late.contains((long) t * 1000 + m.snap);
                if (!s.recorded[t] && !waiting) {
                    if (recordAtMarker()) record(s, t, f);
                    else { sendMarkers(s, t); late.add((long) t * 1000 + m.snap); }
                } else if (stopOnMarker()) s.recording[f][t] = false;
            }
            if (wasLate) recordLate(t);
            return true;
        }
        boolean complete(Snap s) {
            if (!waitForAll()) return s.recorded[s.initiator] && s.markers[s.initiator] >= inDeg[s.initiator];
            for (int p = 0; p < n; p++) if (!s.recorded[p] || s.markers[p] < inDeg[p]) return false;
            return true;
        }
        void collect() { for (Snap s : snaps.values()) if (!s.collected && complete(s)) { s.collected = true; s.verdict = check(this, s); done.add(s); } }
        long snapTotal(Snap s) { long t = 0; for (int p = 0; p < n; p++) t += s.bal[p]; for (List<Msg> l : s.chan) for (Msg m : l) t += m.amt; return t; }
        boolean deliverRandom() {
            List<Integer> ne = new ArrayList<>(); for (int c = 0; c < n * n; c++) if (!ch.get(c).isEmpty()) ne.add(c);
            if (ne.isEmpty()) return false; int c = ne.get(rnd.nextInt(ne.size())); deliver(c / n, c % n); collect(); return true;
        }
        void drain() { while (deliverRandom()) { } collect(); }
    }
    // the checks: a snapshot is right if it completed, its total is the money in the system, and its cut is consistent
    static String verify(World w, Snap s) { return s.collected ? s.verdict : "snapshot " + s.id + " never completed"; }
    static String check(World w, Snap s) {                                      // run the moment the snapshot is collected: what a restore would use
        long t = w.snapTotal(s); if (t != w.total) return "snapshot " + s.id + " totals " + t + ", not " + w.total;
        for (Msg m : w.all) {
            boolean sentBefore = m.sendEv < s.recEv[m.from], recvBefore = m.recvEv >= 0 && m.recvEv < s.recEv[m.to], inChan = s.chan.get(m.from * w.n + m.to).contains(m);
            if (recvBefore && !sentBefore) return "snapshot " + s.id + " has transfer " + m.id + " received but not sent";
            if (inChan != (sentBefore && !recvBefore)) return "snapshot " + s.id + " has transfer " + m.id + (inChan ? " in a channel it isn't in" : " missing from its channel");
        }
        return null;
    }
    static String verifyAll(World w) { for (int id : w.asked) if (w.snaps.values().stream().noneMatch(x -> x.id == id)) return "snapshot " + id + " was never taken"; for (Snap s : w.snaps.values()) { String v = verify(w, s); if (v != null) return v; } return null; }
    interface Factory { World make(long[] bal, boolean[][] link); }
    static final Factory REAL = World::new;
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("no channel state recorded", (b, l) -> new World(b, l) { boolean recordChannels() { return false; } });
        MUTANTS.put("recording never stops on a marker", (b, l) -> new World(b, l) { boolean stopOnMarker() { return false; } });
        MUTANTS.put("channels that reorder messages", (b, l) -> new World(b, l) { boolean fifo() { return false; } });
        MUTANTS.put("markers not passed on", (b, l) -> new World(b, l) { boolean passMarkersOn() { return false; } });
        MUTANTS.put("state recorded at the next event", (b, l) -> new World(b, l) { boolean recordAtMarker() { return false; } });
        MUTANTS.put("one state shared by all snapshots", (b, l) -> new World(b, l) { boolean perSnapshotState() { return false; } });
        MUTANTS.put("done when the initiator is done", (b, l) -> new World(b, l) { boolean waitForAll() { return false; } });
        MUTANTS.put("the marker's channel recorded too", (b, l) -> new World(b, l) { boolean markerChannelEmpty() { return false; } });
        HARMLESS.put("markers sent before recording", (b, l) -> new World(b, l) { boolean recordBeforeMarkers() { return false; } });
        HARMLESS.put("markers sent in reverse order", (b, l) -> new World(b, l) { boolean reverseMarkerOrder() { return true; } });
    }
    static boolean[][] complete(int n) { boolean[][] l = new boolean[n][n]; for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) l[i][j] = i != j; return l; }
    static boolean[][] ring(int n) { boolean[][] l = new boolean[n][n]; for (int i = 0; i < n; i++) l[i][(i + 1) % n] = true; return l; }
    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String detail) { if (ok) passed++; else failed++; if (!quiet) System.out.printf("  %-58s %s%n", name, ok ? "PASS" : "FAIL " + detail); }
    static String bals(Snap s) { return Arrays.toString(s.bal); }
    static String chan(World w, Snap s, int f, int t) { StringJoiner j = new StringJoiner(",", "[", "]"); for (Msg m : s.chan.get(f * w.n + t)) j.add(String.valueOf(m.amt)); return j.toString(); }
    static void suite(Factory f) {
        { World w = f.make(new long[]{ 10, 20, 30 }, complete(3)); w.initiate(0, 1); w.drain(); Snap s = w.snaps.values().iterator().next(); String v = verifyAll(w);
          expect("1. a quiet system: the snapshot is the balances", v == null && bals(s).equals("[10, 20, 30]"), v + " " + bals(s)); }
        { World w = f.make(new long[]{ 50, 50 }, complete(2)); w.send(0, 1, 20); w.initiate(1, 1); w.deliver(0, 1); w.deliver(1, 0); w.deliver(0, 1); w.collect(); w.drain(); Snap s = w.snaps.values().iterator().next(); String v = verifyAll(w);
          expect("2. a transfer in flight is recorded in its channel", v == null && chan(w, s, 0, 1).equals("[20]") && bals(s).equals("[30, 50]"), v + " " + bals(s) + " " + chan(w, s, 0, 1)); }
        { World w = f.make(new long[]{ 50, 50 }, complete(2)); w.initiate(0, 1); w.send(0, 1, 20); w.deliver(0, 1); w.deliver(0, 1); w.drain(); Snap s = w.snaps.values().iterator().next(); String v = verifyAll(w);
          expect("3. a transfer sent after the sender recorded stays out", v == null && bals(s).equals("[50, 50]") && chan(w, s, 0, 1).equals("[]"), v + " " + bals(s) + " " + chan(w, s, 0, 1)); }
        { World w = f.make(new long[]{ 50, 50, 50 }, complete(3)); w.send(0, 2, 5); w.initiate(0, 1); w.deliver(0, 1); w.deliver(1, 2); w.deliver(0, 2); w.deliver(0, 2); w.drain(); Snap s = w.snaps.values().iterator().next(); String v = verifyAll(w);
          expect("4. sent before one recorded, received after the other did", v == null && chan(w, s, 0, 2).equals("[5]"), v + " " + chan(w, s, 0, 2)); }
        { World w = f.make(new long[]{ 30, 30, 30 }, complete(3)); w.send(1, 0, 7); w.initiate(0, 1); w.initiate(2, 1); w.send(1, 2, 4); w.drain(); String v = verifyAll(w);
          expect("5. two processes start the same snapshot at once", v == null && w.snaps.size() == 1, String.valueOf(v)); }
        { World w = f.make(new long[]{ 50, 50 }, complete(2)); w.initiate(0, 1); w.send(1, 0, 10); w.deliver(0, 1); w.send(1, 0, 5); w.deliver(1, 0); w.deliver(1, 0); w.deliver(1, 0); w.drain(); Snap s = w.snaps.values().iterator().next(); String v = verifyAll(w);
          expect("6. recorded until the channel's marker, not after", v == null && chan(w, s, 1, 0).equals("[10]") && bals(s).equals("[50, 40]"), v + " " + bals(s) + " " + chan(w, s, 1, 0)); }
        { World w = f.make(new long[]{ 5, 5, 5, 5 }, complete(4)); w.initiate(0, 1); for (int q = 1; q < 4; q++) w.deliver(0, q); for (int q = 1; q < 4; q++) w.deliver(q, 0); w.collect(); boolean early = w.done.size() > 0; w.drain(); String v = verifyAll(w);
          expect("7. not complete while other processes wait for markers", !early && v == null, "complete early: " + early + ", " + v); }
        { World w = f.make(new long[]{ 10, 10, 10 }, ring(3)); w.send(0, 1, 3); w.initiate(0, 1); w.send(1, 2, 4); w.drain(); String v = verifyAll(w);
          expect("8. a ring: markers must be passed on", v == null, String.valueOf(v)); }
        { World w = f.make(new long[]{ 40, 40, 40 }, complete(3)); w.initiate(0, 1); w.deliver(0, 1); w.send(1, 2, 9); w.initiate(2, 2); w.send(2, 0, 6); w.deliver(1, 2); w.drain(); String v = verifyAll(w);
          expect("9. two snapshots in a row keep separate state", v == null && w.done.size() == 2, String.valueOf(v)); }
        { World w = f.make(new long[]{ 20, 0, 0, 0 }, ring(4)); w.send(0, 1, 20); w.deliver(0, 1); w.send(1, 2, 15); w.initiate(3, 1); w.deliver(1, 2); w.send(2, 3, 15); w.drain(); String v = verifyAll(w);
          expect("10. money moving round a ring while the snapshot runs", v == null, String.valueOf(v)); }
        { World w = f.make(new long[]{ 50, 50 }, complete(2)); w.send(0, 1, 30); w.initiate(1, 1); w.deliver(0, 1); w.drain(); Snap s = w.snaps.values().iterator().next();
          long[] r = s.bal.clone(); for (int a = 0; a < 2; a++) for (int b = 0; b < 2; b++) for (Msg m : s.chan.get(a * 2 + b)) r[b] += m.amt;
          expect("11. restoring: state plus channels adds up", r[0] + r[1] == 100 && Arrays.toString(r).equals("[20, 80]"), Arrays.toString(r)); }
        { World w = f.make(new long[]{ 100, 100, 100, 100, 100 }, complete(5)); Random r = new Random(12); w.rnd = new Random(13);
          for (int step = 0; step < 300; step++) { if (step == 50) w.initiate(1, 1); if (step == 120) w.initiate(3, 2); if (r.nextDouble() < 0.5) { int a = r.nextInt(5), b = r.nextInt(5); w.send(a, b, 1 + r.nextInt(30)); } else w.deliverRandom(); w.collect(); }
          w.drain(); String v = verifyAll(w); expect("12. a busy system, two snapshots, fixed seed", v == null && w.done.size() == 2, String.valueOf(v)); }
    }
    static long[] stats = new long[6];
    static String randomRun(Factory f, long seed, boolean count) {
        Random r = new Random(seed); int n = 2 + r.nextInt(5); boolean isRing = r.nextInt(3) == 0;
        long[] b = new long[n]; for (int i = 0; i < n; i++) b[i] = r.nextInt(101);
        World w = f.make(b, isRing ? ring(n) : complete(n)); w.rnd = new Random(seed * 31 + 7);
        int steps = 30 + r.nextInt(271), snaps = 1 + r.nextInt(3); int[] at = new int[4], who = new int[4], id = new int[4];
        for (int k = 0; k < 4; k++) { at[k] = r.nextInt(steps); who[k] = r.nextInt(n); id[k] = k < snaps ? k + 1 : 1 + r.nextInt(snaps); }   // a 4th start re-uses an id: two initiators of one snapshot
        for (int step = 0; step < steps; step++) {
            for (int k = 0; k < 4; k++) if (at[k] == step && (k < snaps || r.nextInt(2) == 0)) w.initiate(who[k], id[k]);
            if (r.nextDouble() < 0.45) { int p = r.nextInt(n), q = r.nextInt(n); if (w.bal[p] > 0) w.send(p, q, 1 + r.nextInt((int) Math.min(w.bal[p], 50))); }
            else w.deliverRandom();
            w.collect();
        }
        w.drain();
        if (count) { stats[0]++; stats[1] += w.snaps.size(); stats[2] += w.transfersSent; stats[3] += w.markersSent; stats[4] += w.recordedInFlight; stats[5] += n; }
        return verifyAll(w);
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test):"); quiet = true; int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; passed = failed = 0; suite(mu.getValue()); int fails = failed; passed = ps; failed = fl;
            if (fails > 0) killed++;
            System.out.printf("  %-38s %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED");
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, false); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-38s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs (2-6 processes, complete graphs and rings, 1-3 snapshots, some started twice, transfers throughout), each snapshot checked when collected:"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, true); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                            fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d processes, %,d snapshots, %,d transfers, %,d markers, %,d transfers recorded as in flight%n", stats[5], stats[1], stats[2], stats[3], stats[4]);
        System.out.println("variants that look like bugs but pass everything (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; passed = failed = 0; suite(mu.getValue()); int fails = failed; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, false) != null) bad++;
            System.out.printf("  %-38s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad);
        }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  1. a quiet system: the snapshot is the balances            PASS
  2. a transfer in flight is recorded in its channel         PASS
  3. a transfer sent after the sender recorded stays out     PASS
  4. sent before one recorded, received after the other did  PASS
  5. two processes start the same snapshot at once           PASS
  6. recorded until the channel's marker, not after          PASS
  7. not complete while other processes wait for markers     PASS
  8. a ring: markers must be passed on                       PASS
  9. two snapshots in a row keep separate state              PASS
  10. money moving round a ring while the snapshot runs      PASS
  11. restoring: state plus channels adds up                 PASS
  12. a busy system, two snapshots, fixed seed               PASS
  12 passed, 0 failed
mutants (each must fail at least one test):
  no channel state recorded              killed by 8 tests
  recording never stops on a marker      killed by 2 tests
  channels that reorder messages         killed by 6 tests
  markers not passed on                  killed by 11 tests
  state recorded at the next event       killed by 9 tests
  one state shared by all snapshots      killed by 2 tests
  done when the initiator is done        killed by 1 test
  the marker's channel recorded too      killed by 3 tests
  8/8 mutants killed
random runs (2-6 processes, complete graphs and rings, 1-3 snapshots, some started twice, transfers throughout), each snapshot checked when collected:
  no channel state recorded              fails 1,373 of 2,000 random runs; first: seed 1: snapshot 1 totals 43, not 62
  recording never stops on a marker      fails   997 of 2,000 random runs; first: seed 3: snapshot 1 totals 393, not 308
  channels that reorder messages         fails 1,427 of 2,000 random runs; first: seed 3: snapshot 1 totals 356, not 308
  markers not passed on                  fails 2,000 of 2,000 random runs; first: seed 1: snapshot 1 never completed
  state recorded at the next event       fails 1,907 of 2,000 random runs; first: seed 1: snapshot 1 totals 67, not 62
  one state shared by all snapshots      fails 1,313 of 2,000 random runs; first: seed 1: snapshot 2 was never taken
  done when the initiator is done        fails   457 of 2,000 random runs; first: seed 5: snapshot 3 totals 84, not 86
  the marker's channel recorded too      fails 1,326 of 2,000 random runs; first: seed 2: snapshot 1 totals 320, not 230
  real design                            fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 8,006 processes, 3,973 snapshots, 76,460 transfers, 42,913 markers, 9,355 transfers recorded as in flight
variants that look like bugs but pass everything (so not counted as mutants):
  markers sent before recording          0 failing tests, fails 0 of 2,000 random runs
  markers sent in reverse order          0 failing tests, fails 0 of 2,000 random runs
```

What the output says:
- **Every mutant is killed by the tests,** and every one also fails random runs. The first failure names what broke: a total that doesn't match, a snapshot that never completed, or one that was never taken.
- **The real design fails none** over 3,973 snapshots on 8,006 processes, with 76,460 transfers and 42,913 markers; 9,355 transfers were caught in flight and recorded in a channel.
- **The rarest by chance is "done when the initiator is done"** (457 of 2,000), and only test 7 aims at it. It's also the most dangerous in practice: the snapshot looks finished.
- **The two harmless variants** passed every test and run, for the reasons in section 6, item 9.

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the simulation leans on.
>
> **Picture:** the auditor's stationery.

- **`ArrayDeque` per channel:** a FIFO queue, `add` at the tail and `poll` at the head, both O(1).
- **`TreeMap<Integer, Snap>`:** the snapshots by id, iterated in id order so the output is the same every run.
- **`LinkedHashSet<Long>`:** the mutant's "record later" list, in insertion order, keyed `process × 1000 + snapshot`.
- **Anonymous subclasses overriding hooks:** each mutant and variant is one overridden method, so the real code is the same everywhere. `SnapTimed` uses the same trick to watch markers go out.
- **Event counters per process:** each send and receive gets the process's next number; "before the record" is `ev < recEv[p]`, which is how the checker tests the cut.

## 9. Dry run of two tests
> **In one line:** a transfer behind a marker, and a snapshot that isn't done yet.
>
> **Picture:** a cash bag in the van behind the "audit" note; a branch that hasn't heard from everyone.

**Test 3 (a transfer sent after the sender recorded stays out):** two processes with 50 each.
- Process 0 starts snapshot 1: it records 50 and puts a marker on 0→1.
- Then 0 sends 20 to 1. On 0→1 the queue is now `[marker, 20]`.
- The marker arrives first (FIFO): 1 records 50. Channel 0→1 is the marker's own, so it is recorded as empty.
- The 20 arrives; 1 isn't recording 0→1, so it is not in the snapshot. Process 1 sends a marker on 1→0; 0 receives it and stops recording 1→0 (nothing came).
- Snapshot: `[50, 50]`, channels empty, total 100. The 20 belongs to "after".
- With reordering, the 20 can arrive first: 1 records 70, total 120. With the marker's channel recorded, 1 records 50 but adds the 20 to channel 0→1: 120 again. Recording at the next event: 1 waits, receives the 20, then records 70.

**Test 7 (not complete while others wait for markers):** four processes, complete graph.
- Process 0 records and sends markers to 1, 2 and 3. The test delivers those three: each of 1, 2, 3 records and sends markers to the other three.
- The test then delivers the markers 1→0, 2→0 and 3→0. Process 0 now has a marker on all 3 incoming channels.
- But process 1 still waits for markers on 2→1 and 3→1 (and likewise 2 and 3), so `complete` is false. The real design doesn't collect.
- The mutant checks only the initiator and collects here. The test sees "complete early: true".
- After draining, the real snapshot completes and verifies.

## 10. Concurrency and time: the cost of snapshots, timed
> **In one line:** a snapshot costs n(n−1) markers plus recording; the per-step cost in this simulation stayed under 100 ns.
>
> **Picture:** the audit notes add a little to the vans' load; counting the tills is the real work.

```java
import java.util.*;

public class SnapTimed {                                                        // what taking snapshots costs a busy system, in one process (uses SnapLab's World)
    public static void main(String[] a) {
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            for (int n : new int[]{ 4, 16, 64 }) for (int snaps : new int[]{ 0, 10 }) {
                long[] b = new long[n]; Arrays.fill(b, 1_000);
                int steps = 1_000_000, cc = n * n; int[] live = new int[cc], pos = new int[cc], nl = { 0 }; Arrays.fill(pos, -1); Random r = new Random(70);
                SnapLab.World w = new SnapLab.World(b, SnapLab.complete(n)) {           // the driver keeps a list of non-empty channels; markers join it here
                    @Override void sendMarkers(SnapLab.Snap s, int p) { super.sendMarkers(s, p); for (int q = 0; q < n; q++) { int c = p * n + q; if (pos[c] < 0 && !ch.get(c).isEmpty()) { pos[c] = nl[0]; live[nl[0]++] = c; } } }
                };
                long t0 = System.nanoTime();
                for (int step = 0; step < steps; step++) {
                    if (snaps > 0 && step % (steps / snaps) == steps / snaps / 2) { w.initiate(r.nextInt(n), step); }
                    if (nl[0] < 4 * n && r.nextBoolean()) {
                        int f = r.nextInt(n), t = r.nextInt(n - 1); if (t >= f) t++;
                        w.send(f, t, 1 + r.nextInt(10)); int c = f * n + t; if (pos[c] < 0 && !w.ch.get(c).isEmpty()) { pos[c] = nl[0]; live[nl[0]++] = c; }
                    } else if (nl[0] > 0) {
                        int c = live[r.nextInt(nl[0])]; w.deliver(c / n, c % n);
                        if (w.ch.get(c).isEmpty()) { int k = pos[c], last = live[--nl[0]]; live[k] = last; pos[last] = k; pos[c] = -1; }
                    }
                }
                double ms = (System.nanoTime() - t0) / 1e6;
                w.drain(); String bad = SnapLab.verifyAll(w);
                if (round == 0) continue;
                System.out.printf("%2d processes, %2d snapshots | %6.1f ms, %4.0f ns a step | %,d transfers, %,d markers (%,d a snapshot) | %,d transfers recorded in flight | snapshots %s%n",
                    n, snaps, ms, ms * 1e6 / steps, w.transfersSent, w.markersSent, snaps == 0 ? 0 : w.markersSent / snaps, w.recordedInFlight, bad == null ? "all consistent" : bad);
            }
        }
    }
}
```

Real output (JDK 21):

```text
 4 processes,  0 snapshots |   43.3 ms,   43 ns a step | 497,304 transfers, 0 markers (0 a snapshot) | 0 transfers recorded in flight | snapshots all consistent
 4 processes, 10 snapshots |   91.2 ms,   91 ns a step | 496,359 transfers, 120 markers (12 a snapshot) | 1,278 transfers recorded in flight | snapshots all consistent
16 processes,  0 snapshots |   42.4 ms,   42 ns a step | 495,688 transfers, 0 markers (0 a snapshot) | 0 transfers recorded in flight | snapshots all consistent
16 processes, 10 snapshots |   52.5 ms,   53 ns a step | 494,691 transfers, 2,400 markers (240 a snapshot) | 405 transfers recorded in flight | snapshots all consistent
64 processes,  0 snapshots |   69.4 ms,   69 ns a step | 498,500 transfers, 0 markers (0 a snapshot) | 0 transfers recorded in flight | snapshots all consistent
64 processes, 10 snapshots |   71.0 ms,   71 ns a step | 478,527 transfers, 40,320 markers (4,032 a snapshot) | 1,515 transfers recorded in flight | snapshots all consistent
```

Over 7 runs (the counts were the same in every run):
- **Markers:** exactly n(n−1) a snapshot: 12, 240 and 4,032 for 4, 16 and 64 processes. On a complete graph, that's the quadratic cost to remember; on sparse graphs it's one per channel.
- **Time a step without snapshots:** 43–51, 42–60 and 46–69 ns at 4, 16 and 64 processes. **With 10 snapshots:** 78–91, 52–72 and 63–84 ns. With 4 processes it was slower in every run. I didn't profile why; one cost visible in the code is that every transfer is checked against every snapshot kept (`for (Snap s : snaps.values())`), and finished ones are never dropped. A real system drops finished snapshots from that loop.
- **Recorded in flight:** 405 to 1,515 transfers over 10 snapshots. In this simulation channel state is small. In a stream processor, it's the data between operators, and (as I know it) Flink's aligned checkpoints avoid storing it by holding back a channel until all its barriers arrive. Unaligned checkpoints store it, like here.
- **Transfers:** fewer with snapshots at 64 processes (478,527 against 498,500), because the 40,320 markers take delivery steps.

**Concurrency in a real system:**
- "Record" must be atomic with respect to the process's own events: take the state under the same lock or on the same thread that handles messages. Copy-on-write or a fork keeps that short when the state is big.
- Markers go out before any later ordinary message on each channel; on a TCP connection this order is kept for free.
- Several snapshots can overlap. Each has its own id and its own per-channel recording flags (decision 7).
- Storing a big state is asynchronous: record a reference (a copy-on-write version), then upload in the background.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes when the interviewer pushes further.
>
> **Picture:** the auditor's harder banks.

- **Restore:** set each process to its recorded state and replay each channel's recorded messages in order (test 11 adds them up). Sources must also rewind; for a stream job, as I know it, that means Kafka offsets stored in the snapshot.
- **Non-FIFO channels:** Lai–Yang, or sequence numbers per channel, so a process knows which messages were sent before the sender recorded.
- **Stream processors:** barriers flow with the data (sources inject them). An operator with several inputs aligns them, or records in-flight data (unaligned).
- **Detecting termination or deadlock:** a snapshot of "who waits for whom" is a stable property: once true, it stays true, so seeing it in a consistent snapshot proves it.
- **Incremental snapshots:** store only what changed since the last one (as I know it, RocksDB-backed state in Flink does this).
- **Who collects:** each process sends its part to the initiator or to a store. The snapshot is complete when every part, with its channel states, is in.

## 12. Common mistakes
> **In one line:** the snapshot bugs that make the photo not add up.
>
> **Picture:** the audits that found money that didn't exist.

1. Taking each process's state at the same wall-clock time and calling it a snapshot.
2. Forgetting channel state: money in flight vanishes.
3. Recording a channel past its marker: money counted twice.
4. Recording the marker's own channel.
5. Running on channels that reorder, with an algorithm that assumes FIFO.
6. Recording late (at the next event, or after handling the marker's batch).
7. Only the initiator sends markers.
8. One snapshot's flags reused by the next.
9. Declaring the snapshot done when the initiator is.
10. Sending an ordinary message on a channel before the marker, after recording.
11. Copying a huge state on the hot path instead of copy-on-write.
12. Restoring the processes but not replaying the channel state, or not rewinding the sources.

## 13. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the auditor's checklist before signing.

- Channels are FIFO, or the algorithm doesn't need them to be.
- Record on the first marker, before anything else. Send markers before any later message.
- The marker's channel is empty. The others record until their marker.
- Snapshots have ids, and state is kept per id; several initiators of one id are fine.
- Complete only when every process has every marker. Who collects, and where it's stored.
- Restore replays channel state and rewinds sources.
- Old snapshots are dropped; big states use copy-on-write and asynchronous upload.

## 14. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards in the auditor's pocket.

1. **Why not ask everyone for their state at 12:00?** Clocks differ, and money in flight is in no process. A transfer sent at 11:59:59 and received at 12:00:01 by a fast clock is lost or counted twice.
2. **What is a consistent cut?** No receive without its send. The checker tests exactly that for every transfer.
3. **What does the marker do?** It splits each channel into "before" and "after" the sender recorded.
4. **Why FIFO?** So nothing sent after the marker overtakes it: reordering failed 1,427 of 2,000 runs.
5. **What is in a channel's state?** What arrives after the receiver recorded and before that channel's marker. Test 2 recorded the 20 in flight.
6. **Is the marker's own channel empty?** Yes, by FIFO; recording it counted 120 of 100 in test 3.
7. **When is it complete?** When every process has recorded and has a marker on every incoming channel: test 7.
8. **Two initiators at once?** Fine: both record and send markers with the same id; the others record on the first one: test 5.
9. **Does the snapshot match a real past instant?** Not necessarily; it's a state the system *could* have been in, which is enough for totals, restore and stable properties.
10. **What does it cost?** One marker per channel, n(n−1) on a complete graph: 4,032 for 64 processes. Plus copying the states.
11. **How does Flink use it?** As I know it, barriers are the markers; aligned checkpoints wait on each input's barrier, unaligned ones record in-flight data.
12. **How do you test it?** Conservation and the cut check on every snapshot, at the moment it's collected, over random runs: 0 of 2,000 failed here, while each planted bug failed 457 to 2,000.

## 15. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the auditor's complaints file.

1. **The restored ledger is short by exactly the money that was in transit.** Channel state wasn't recorded or replayed; record it, and replay it on restore.
2. **The snapshot total is sometimes higher than the real total.** A channel was recorded past its marker, or the marker's channel was recorded; stop each at its marker.
3. **Snapshots broke after moving to a UDP-based transport.** Reordering; add sequence numbers per channel, or use a colouring algorithm.
4. **The second checkpoint of the day is always identical to the first.** State shared across snapshot ids; key it by id.
5. **Restores sometimes miss a whole node's latest writes.** The snapshot was used when the initiator finished; wait for every node.
6. **Checkpoints stall the pipeline for seconds.** State is copied on the hot path; use copy-on-write and upload in the background.

## 16. Quick revision
> **In one line:** the rules on one card.
>
> **Picture:** the auditor's card.

- First marker: record, mark that channel empty, record the others, send markers.
- Each channel: record until its marker.
- FIFO, or colour the messages.
- State per snapshot id; complete only when everyone has every marker.
- Restore = states + replayed channels + rewound sources.
- Practice: [Day 70 practice problems](day-70-practice-problems.md).
