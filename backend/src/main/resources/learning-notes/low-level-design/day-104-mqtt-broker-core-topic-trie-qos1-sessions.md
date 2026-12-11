# Day 104: Design the Core of an MQTT-Style Broker (route each publish to its subscribers through a **topic trie** with `+` and `#` wildcards, keep the last **retained** message per topic, give clients **persistent sessions** that queue messages while they're away, deliver **QoS 1** with packet ids, an inflight window and **redelivery** marked DUP, and publish a client's **last will** when its connection dies)

**Goal:**
- Design the broker side of the protocol devices use (System Design Day 103 used it from the outside), at a size you can write in an interview:
  - **Topic filters:** levels split on `/`; `+` matches exactly one level, `#` matches the rest **including the parent** (`home/#` matches `home`); topics starting with `$` (like `$SYS/...`) are not matched by a leading wildcard; invalid filters (`home/#/temp`, `home+`) are rejected.
  - **A trie of filters** so a publish visits only the branches that can match, instead of testing every subscription.
  - **One copy per client** even when several of its subscriptions match, at the highest QoS granted; the delivered QoS is the lower of the publish QoS and the subscription QoS.
  - **Retained messages:** the last retained message per topic is stored and sent to every new matching subscription; an empty retained payload deletes it.
  - **Sessions:** a persistent session keeps subscriptions and QoS 1 messages while the client is offline (QoS 0 messages are dropped); a clean session is discarded on disconnect.
  - **QoS 1:** packet ids per session, never reused while waiting for a PUBACK, a small inflight window with a queue behind it, PUBACKs in receive order, and every unacknowledged message resent with the DUP flag on reconnect.
  - **Last will:** published for the client when its connection drops, not when it disconnects politely.
- Get the edge cases right: the parent match of `#`, `$SYS` topics, overlapping subscriptions, QoS downgrade, an empty retained message, a QoS 0 message for an offline client, a reconnect with messages in flight, packet id reuse, and the will on a clean disconnect.
- Know what interviewers probe: why a trie, what QoS 1 actually promises (at least once, so duplicates), what a persistent session costs the broker, how retained messages work, and where the delivery guarantee ends (at the PUBACK, not at the application).
- Ready for: "Design a pub/sub broker with topic wildcards", "Implement MQTT topic matching", "How does QoS 1 work?", "What happens to messages for an offline client?", "What is a retained message / last will?".

**Run:** `javac BrokerLab.java && java BrokerLab` on JDK 21 (about 25 s: a matching table, a scripted session, 20,000 random trie checks, 4 random worlds, then 10 planted bugs each re-run on everything). The timed part uses the lab's classes: `javac BrokerLab.java BrokerTimed.java && java BrokerTimed` (about 22 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real MQTT broker or client library was involved; what I say about the MQTT 3.1.1 and 5 specifications and about real brokers is as I know them, so check the specification before quoting details.
- `BrokerLab` printed the same output on 6 runs (md5 `e0467402`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **The trie against the definition:** 20,000 random sets of up to 12 subscriptions (levels drawn from `home`, `car`, `temp`, `door`, `$SYS`, empty, `+`, `#`, …) and a random topic each; the trie's answer (client → QoS) must equal a direct check of every filter with a 10-line `matches()` written from the rules.
  - **4 seeded worlds:** 30 clients (a quarter of them clean-session, a third with a will) for 2,000 ticks: each tick a client may connect, drop its connection or disconnect politely, subscribe (filters and QoS at random, some invalid), unsubscribe, publish (QoS 0 or 1, a fifth retained, some retained empty), or handle and acknowledge up to 2 of its oldest QoS 1 messages. A dropped connection loses the client's unacknowledged messages, so the broker must send them again. Then 400 ticks with everyone online acknowledging everything, so it can settle.
  - **The truth is a ledger kept outside the broker:** at each publish, the test works out from its own copy of each client's subscriptions (with `matches()`, not the trie) who must get it, at which QoS, and whether the client is online. It then checks: every QoS 1 message is handled (acknowledged) by every client that should get it unless that client's clean session ended first; every QoS 0 message reaches the clients that were online; nothing reaches anyone else; QoS is right; a repeat is always marked DUP; no QoS 0 message reaches a client that was offline; QoS 1 messages first arrive in publish order; retained copies on subscribe are exactly the stored messages the filter matches; the retained store equals the last non-empty retained publish per topic; no packet id is handed out while still in flight; and the number of wills equals the number of dropped connections with a will.
- **Checked by a separate program:** `xcheck.py` replays a dump of every connect, subscribe, publish, delivery and acknowledgement in Python, with its own matcher and its own session rules (it decides itself when a session survives), and checks every delivery against them (section 9).
- **Things I changed after a run:**
  - **My first check of retained copies failed on the correct broker:** I compared the copies delivered during the subscribe call, but QoS 1 copies beyond the inflight window wait in the queue and arrive later. The broker was right; the check was wrong. `subscribe` now returns the copies it scheduled, and the check compares those.
  - **`INFLIGHT_DROPPED_ON_RECONNECT` was caught only by that wrong check at first.** The test counted a message as "had" as soon as it was delivered, so a broker that forgot unacknowledged messages looked fine. Real at-least-once means "until acknowledged": the client now keeps its unacknowledged messages, loses them when its connection drops, and a QoS 1 message counts only when the client has handled and acknowledged it. Now the bug loses 927 messages in the first world. The test client also first acknowledged ids it read from the broker's own state; it now acknowledges from what it received.
  - The scripted demo first acknowledged packet id 2 before 1, which MQTT doesn't allow (PUBACKs go in receive order); it now acknowledges 1 and 2.
  - To keep the lab under the build's 60-second limit, the bug loop uses 5,000 trie cases per bug instead of 20,000.
  - In `BrokerTimed` the first version checked every filter for 1,000 topics and ran 1,000 fan-out publishes; one run took 2.5 minutes. It now uses 100 topics and 200 publishes (the per-publish numbers are what matter). The 7 timed runs (6 before, the pasted one in section 10) are all from after this change.
  - I added the dump mode for `xcheck.py` and, on the connect line, the will topic; the normal output doesn't change.

**What you'll be able to do after this:**
- Write MQTT topic matching and a topic trie from memory, with the `#`-parent and `$` rules.
- Implement QoS 1 delivery with sessions, an inflight window and redelivery, and explain exactly what it guarantees.
- Answer "design a pub/sub broker for devices" with the right structures in the first five minutes.

---

## 1. Words you need today
> **In one line:** a topic is where a message is published, a filter is what a client subscribes with, and the broker's job is to find every filter that matches a topic.
>
> **Picture:** a post office sorting room: letters (publishes) carry an address (topic); pigeonholes (subscriptions) have address patterns ("anything on Home Street", "any kitchen in any house").

| Word | Meaning |
|---|---|
| **Topic** | A `/`-separated name a message is published to: `home/kitchen/temp`. Levels may be empty (`car//x`, `home/`) |
| **Filter** | What a client subscribes with; like a topic but may contain `+` (one level) and `#` (the rest, last level only) |
| **Retained message** | A message stored by the broker as "the current value" of a topic; new subscribers get it at once |
| **Session** | The broker's state for one client id: subscriptions, queued and in-flight messages. **Persistent** (clean session off) survives disconnects; **clean** is thrown away |
| **QoS 0 / 1** | At most once (fire and forget) / at least once (resend until PUBACK; duplicates possible) |
| **Packet id** | A 16-bit number (1–65,535) on each QoS 1 message to one client, echoed in its PUBACK |
| **Inflight window** | How many unacknowledged QoS 1 messages a client may have at once (MQTT 5's Receive Maximum) |
| **DUP flag** | Set on a resent QoS 1 message, so the receiver knows it may be a repeat |
| **Last will** | A message the client registers at connect; the broker publishes it if the connection dies without a DISCONNECT |

## 2. Requirements
> **In one line:** route each publish to exactly the right clients, once each, at the right QoS, with retained values, offline queues, redelivery and wills.

**Functional:**
- `connect(clientId, cleanSession, will)`, `disconnect(clientId, graceful)`, `subscribe(clientId, filter, qos)`, `unsubscribe`, `publish(topic, payload, qos, retain)`, `puback(clientId, packetId)`.
- Validate filters; reject invalid ones.
- Deliver to every client with a matching subscription, one copy each, at min(publish QoS, highest matching subscription QoS).
- Retained: store or delete per topic; send matching retained messages on subscribe, flagged as retained.
- Persistent sessions keep QoS 1 messages while offline; QoS 0 messages for offline clients are dropped.
- QoS 1: packet ids unique among in-flight messages, a window of 4, a queue behind it, resend all in-flight messages with DUP on reconnect.
- Publish the will on a dropped connection only.

**Non-functional:**
- A publish costs time proportional to the matching branches, not to the number of subscriptions.
- Deterministic and testable: no wall clock, no threads in the core (a real broker adds them around it).
- Memory per offline persistent session grows with its queue: a limit is a follow-up (section 11).

## 3. Entities and responsibilities
> **In one line:** a trie answers "who matches", sessions remember "what each client is owed", and the broker ties them together.

| Class | Responsibility |
|---|---|
| `Trie` / `Node` | Filters by level; each node holds the subscribers (client → QoS) whose filter ends there; `match(topic)` walks exact, `+` and `#` branches and merges one entry per client at its highest QoS |
| `Session` | Client id, clean flag, online flag, subscriptions, the queue, the inflight map (packet id → message, in send order), the next packet id, the will |
| `Msg` | A published message: id, topic, payload, QoS, retain flag, publisher |
| `Out` | One delivery of a message to one client: the delivered QoS, the packet id, DUP, and whether it's a retained copy |
| `Broker` | Sessions by client id, the retained store, the trie; implements the operations; hands deliveries to a `Wire` |
| `Wire` | The network, as a callback: `deliver(client, out)` (the test records them) |
| `matches(filter, topic)` | The rules written directly, used as the oracle |

## 4. The flow
> **In one line:** publish → trie match → per client: downgrade QoS → online? send or queue : persistent? queue QoS 1 : drop.

```text
publish(topic, payload, qos, retain)
  if retain: empty payload -> delete retained[topic], else retained[topic] = msg
  for (client, subQos) in trie.match(topic):          one entry per client, highest QoS
      q = min(qos, subQos)
      session offline: q == 1 -> queue, q == 0 -> drop
      session online:  q == 0 -> deliver now
                       q == 1 -> queue, then pump: while inflight < 4, take from queue, give it a free packet id, deliver

puback(client, pid)   -> remove from inflight, pump
connect(client, clean, will)
  existing persistent session and not clean -> resume: resend every inflight message with DUP (same packet id), then pump
  otherwise -> drop any old session, start a new one
disconnect(client, graceful)
  not graceful and a will -> publish the will
  clean session -> drop it (and its trie entries)
subscribe(client, filter, qos)
  validate; add to trie; for each retained message whose topic matches: schedule a copy at min(qos, its QoS), flagged retained
```

## 5. APIs
```java
final class Broker {
    void connect(String clientId, boolean cleanSession, String willTopic);
    void disconnect(String clientId, boolean graceful);
    List<Out> subscribe(String clientId, String filter, int qos);  // returns the retained copies scheduled
    void unsubscribe(String clientId, String filter);
    long publish(String from, String topic, String payload, int qos, boolean retain);
    void puback(String clientId, int packetId);
}
static boolean validFilter(String filter);
static boolean matches(String filter, String topic);
```
- `split("/", -1)` keeps empty levels: `"home/".split("/", -1)` is `["home", ""]`, so `home/+` matches `home/` (the empty level is a level).
- The broker never calls the network directly; the `Wire` callback keeps it single-threaded and testable.

## 6. The key design decisions
> **In one line:** a trie for matching, the oracle for testing it, one copy per client, ids that are never reused early, and redelivery driven by the PUBACK.

1. **A trie by level, walked with three branches.** At each level the walk follows the exact child, the `+` child, and collects the `#` child's subscribers. At the end of the topic, it collects the node's own subscribers **and the `#` child's** (the parent rule). Cost: proportional to the branches that can match, not to the number of filters (section 10: about 5 µs against 18,000 µs for 100,000 filters).
2. **`$` topics are special at the first level only.** A leading `+` or `#` doesn't match `$SYS/...`, so a client subscribed to `#` doesn't receive the broker's internal statistics. `$SYS/#` matches them.
3. **One copy per client at its highest QoS.** MQTT 3.1.1 says the server must deliver the message at the maximum QoS of all matching subscriptions when it sends one copy; I send one copy (MQTT 5 allows more, with subscription identifiers). `NO_DEDUP_OVERLAP` sends a copy per matching filter: duplicates without the DUP flag.
4. **Downgrade, never upgrade.** A QoS 0 publish is delivered at QoS 0 even to a QoS 1 subscription, and vice versa (`QOS_NOT_DOWNGRADED` breaks that and also makes offline clients receive messages they should have lost).
5. **Packet ids from a cycling counter that skips ids in flight.** `inflight.size() + 1` looks right and isn't: after the client acknowledges ids 1 and 2, two in flight (3, 4) make the next id 3 again (`PACKET_ID_REUSED_EARLY`: 8,199 collisions in the first world, and the overwritten messages are lost).
6. **Redelivery on reconnect, not on a timer.** MQTT 3.1.1 and 5 resend unacknowledged messages when the session resumes (TCP already retransmits within a connection). The inflight map keeps send order, so redelivery preserves it.
7. **The retained store is a map from topic to message**, and the subscribe path scans it. That scan is the slow part for big stores; section 10 shows the fix (a range over the literal prefix of the filter in a sorted map).
8. **The test is the design's other half.** The ledger computes recipients from its own copy of each client's subscriptions with `matches()`; the broker uses the trie. They are independent paths to the same answer.

## 7. The full program
```java
import java.util.*;

// BrokerLab: the core of an MQTT-style broker: a topic trie with + and # wildcards, retained messages, persistent sessions,
// QoS 1 with packet ids, an inflight window and redelivery, and last wills. Checked against definitions in 4 seeded worlds.
public class BrokerLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final int WINDOW = 4;

    // ---- topic filters, by definition (the oracle) ----
    static boolean validFilter(String f) {
        if (f.isEmpty()) return false;
        String[] l = f.split("/", -1);
        for (int i = 0; i < l.length; i++) {
            if (l[i].contains("#") && (!l[i].equals("#") || i != l.length - 1)) return false;
            if (l[i].contains("+") && !l[i].equals("+")) return false;
        }
        return true;
    }
    static boolean matches(String filter, String topic) {
        String[] f = filter.split("/", -1), t = topic.split("/", -1);
        if (t[0].startsWith("$") && (f[0].equals("+") || f[0].equals("#"))) return false;   // $SYS-style topics hide from leading wildcards
        for (int i = 0; i < f.length; i++) {
            if (f[i].equals("#")) return true;                                    // also matches the parent: "a/#" matches "a"
            if (i >= t.length) return false;
            if (!f[i].equals("+") && !f[i].equals(t[i])) return false;
        }
        return f.length == t.length;
    }

    // ---- the trie ----
    static final class Node { final TreeMap<String, Node> kids = new TreeMap<>(); final TreeMap<String, Integer> subs = new TreeMap<>(); }
    static final class Trie {
        final Node root = new Node(); int nodes = 1;
        void add(String filter, String client, int qos) {
            Node n = root; for (String l : filter.split("/", -1)) { Node k = n.kids.get(l); if (k == null) { k = new Node(); n.kids.put(l, k); nodes++; } n = k; }
            n.subs.put(client, qos);
        }
        void remove(String filter, String client) {
            Node n = root; for (String l : filter.split("/", -1)) { n = n.kids.get(l); if (n == null) return; }
            n.subs.remove(client);                                                // empty nodes are left in place (pruning is a follow-up)
        }
        List<String[]> match(String topic) {                                     // {client, qos}; one entry per client at its highest QoS
            String[] t = topic.split("/", -1); List<String[]> raw = new ArrayList<>(); walk(root, t, 0, raw);
            if (bug("NO_DEDUP_OVERLAP")) return raw;
            TreeMap<String, Integer> best = new TreeMap<>();
            for (String[] r : raw) best.merge(r[0], Integer.parseInt(r[1]), Math::max);
            List<String[]> out = new ArrayList<>(); best.forEach((c, q) -> out.add(new String[]{c, "" + q})); return out;
        }
        void walk(Node n, String[] t, int i, List<String[]> out) {
            boolean dollar = i == 0 && t[0].startsWith("$") && !bug("DOLLAR_MATCHED_BY_WILDCARD");
            Node hash = dollar ? null : n.kids.get("#");
            if (hash != null && (i < t.length || !bug("HASH_NOT_MATCH_PARENT"))) hash.subs.forEach((c, q) -> out.add(new String[]{c, "" + q}));
            if (i == t.length) { n.subs.forEach((c, q) -> out.add(new String[]{c, "" + q})); return; }
            Node exact = n.kids.get(t[i]); if (exact != null) walk(exact, t, i + 1, out);
            Node plus = dollar ? null : n.kids.get("+");
            if (plus != null) { walk(plus, t, i + 1, out); if (bug("PLUS_MATCHES_MANY")) for (int j = i + 2; j <= t.length; j++) walk(plus, t, j, out); }
        }
    }

    // ---- the broker ----
    record Msg(long gid, String topic, String payload, int qos, boolean retain, String from) {}
    static final class Out { final Msg m; final int qos; int pid; boolean dup; final boolean retainFlag; Out(Msg m, int qos, boolean r) { this.m = m; this.qos = qos; this.retainFlag = r; } }
    static final class Session {
        final String id; final boolean clean; final int epoch; boolean online; final TreeMap<String, Integer> subs = new TreeMap<>();
        final ArrayDeque<Out> queue = new ArrayDeque<>(); final LinkedHashMap<Integer, Out> inflight = new LinkedHashMap<>(); int nextId = 1; Msg will;
        Session(String id, boolean clean, int epoch) { this.id = id; this.clean = clean; this.epoch = epoch; }
    }
    interface Wire { void deliver(String client, Out o); }
    static final class Broker {
        final Trie trie = new Trie(); final TreeMap<String, Session> sessions = new TreeMap<>(); final TreeMap<String, Msg> retained = new TreeMap<>();
        final Wire wire; long gid = 0; int epochs = 0, willsSent = 0, idCollisions = 0; StringBuilder log;
        Broker(Wire w) { wire = w; }
        void ev(String s) { if (log != null) log.append(s).append('\n'); }
        void connect(String c, boolean clean, String willTopic) {
            Session s = sessions.get(c);
            if (s != null && (clean || s.clean)) { drop(s); s = null; }
            boolean resumed = s != null;
            if (s == null) { s = new Session(c, clean, ++epochs); sessions.put(c, s); }
            s.online = true; s.will = willTopic == null ? null : new Msg(0, willTopic, c + " offline", 1, false, c);
            ev("C " + c + " " + (clean ? 1 : 0) + " " + (resumed ? 1 : 0) + " " + (willTopic == null ? "-" : willTopic));
            if (resumed) {
                if (bug("INFLIGHT_DROPPED_ON_RECONNECT")) s.inflight.clear();
                for (Out o : s.inflight.values()) { o.dup = true; wire.deliver(c, o); }   // resend every unacknowledged QoS 1 message, marked DUP
                pump(s);
            }
        }
        void disconnect(String c, boolean graceful) {
            Session s = sessions.get(c); if (s == null || !s.online) return;
            s.online = false; ev("X " + c + " " + (graceful ? 1 : 0));
            Msg w = s.will; s.will = null;
            if (w != null && (!graceful || bug("WILL_ON_CLEAN_DISCONNECT"))) { willsSent++; publish(c, w.topic(), w.payload(), 1, false); }
            if (s.clean) drop(s);
        }
        void drop(Session s) { for (String f : s.subs.keySet()) trie.remove(f, s.id); sessions.remove(s.id); ev("E " + s.id); }
        List<Out> subscribe(String c, String filter, int qos) {                 // returns the retained copies it scheduled
            Session s = sessions.get(c); List<Out> sent = new ArrayList<>(); if (s == null || !s.online || !validFilter(filter)) return sent;
            s.subs.put(filter, qos); trie.add(filter, c, qos); ev("S " + c + " " + filter + " " + qos);
            for (Msg r : retained.values()) if (matches(filter, r.topic())) { Out o = new Out(r, Math.min(qos, r.qos()), true); sent.add(o); send(s, o); }
            return sent;
        }
        void unsubscribe(String c, String filter) {
            Session s = sessions.get(c); if (s == null || !s.online || s.subs.remove(filter) == null) return;
            trie.remove(filter, c); ev("U " + c + " " + filter);
        }
        long publish(String from, String topic, String payload, int qos, boolean retain) {
            Msg m = new Msg(++gid, topic, payload, qos, retain, from);
            ev("P " + m.gid() + " " + from + " " + topic + " " + qos + " " + (retain ? 1 : 0) + " " + (payload.isEmpty() ? 1 : 0));
            if (retain) { if (payload.isEmpty() && !bug("RETAIN_EMPTY_NOT_DELETE")) retained.remove(topic); else retained.put(topic, m); }
            for (String[] r : trie.match(topic)) {
                Session s = sessions.get(r[0]); int q = bug("QOS_NOT_DOWNGRADED") ? qos : Math.min(qos, Integer.parseInt(r[1]));
                send(s, new Out(m, q, false));
            }
            return m.gid();
        }
        void send(Session s, Out o) {
            if (!s.online) { if (o.qos == 1 || bug("QOS0_QUEUED_OFFLINE")) s.queue.add(o); return; }   // offline: QoS 1 waits in the session, QoS 0 is dropped
            if (o.qos == 0) { wire.deliver(s.id, o); return; }
            s.queue.add(o); pump(s);
        }
        void pump(Session s) {                                                    // move queued messages into the inflight window
            while (s.online && !s.queue.isEmpty() && (s.queue.peek().qos == 0 || s.inflight.size() < WINDOW)) {
                Out o = s.queue.poll();
                if (o.qos == 0) { wire.deliver(s.id, o); continue; }
                o.pid = allocate(s); if (s.inflight.containsKey(o.pid)) idCollisions++;
                s.inflight.put(o.pid, o); wire.deliver(s.id, o);
            }
        }
        int allocate(Session s) {
            if (bug("PACKET_ID_REUSED_EARLY")) return s.inflight.size() + 1;
            while (s.inflight.containsKey(s.nextId)) s.nextId = s.nextId % 65535 + 1;  // never reuse an id still waiting for its PUBACK
            int id = s.nextId; s.nextId = s.nextId % 65535 + 1; return id;
        }
        void puback(String c, int pid) {
            Session s = sessions.get(c); if (s == null || !s.online) return;
            if (s.inflight.remove(pid) != null) { ev("A " + c + " " + pid); pump(s); }
        }
    }

    // ---- the simulation ----
    record Got(long gid, int qos, boolean dup, boolean retainFlag, int pid) {}
    static final String[] LV = {"home", "car", "+", "#", "temp", "door", "$SYS", "", "k1", "k2"};
    static String topic(Random r) {
        int n = 1 + r.nextInt(4); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) sb.append('/'); String l; do l = LV[r.nextInt(LV.length)]; while (l.equals("+") || l.equals("#") || (l.equals("$SYS") && i > 0)); sb.append(l); }
        return sb.toString();
    }
    static String filter(Random r) {
        int n = 1 + r.nextInt(4); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) sb.append('/'); String l = LV[r.nextInt(LV.length)]; if (l.equals("#") && i < n - 1) l = "+"; if (l.equals("$SYS") && i > 0) l = "k1"; sb.append(l); }
        return sb.toString();
    }

    static final class Result { int retainedOnSubscribeWrong, deliveries, dups, retainedSent, lost, unexpected, wrongQos, dupNoFlag, outOfOrder, offlineQos0, retainedWrong, idCollisions, willsSent, willsExpected, trieMismatch; long published; int excused; }

    static Result world(long seed, int clients, int ticks, StringBuilder dump) {
        Random r = new Random(seed);
        String[] ids = new String[clients]; boolean[] cleanPref = new boolean[clients]; String[] willT = new String[clients];
        for (int i = 0; i < clients; i++) { ids[i] = String.format("c%02d", i); cleanPref[i] = r.nextInt(4) == 0; willT[i] = r.nextInt(3) == 0 ? "home/status/" + ids[i] : null; }
        TreeMap<String, List<Got>> got = new TreeMap<>(); for (String c : ids) got.put(c, new ArrayList<>());
        Map<String, ArrayDeque<long[]>> pending = new HashMap<>(); Map<String, Set<Long>> processed = new HashMap<>();   // the client: QoS 1 messages not yet acked, and those handled
        for (String c : ids) { pending.put(c, new ArrayDeque<>()); processed.put(c, new HashSet<>()); }
        Broker b = new Broker((c, o) -> { if (dump != null) dump.append("R " + c + " " + o.m.gid() + " " + o.qos + " " + (o.dup ? 1 : 0) + " " + (o.retainFlag ? 1 : 0) + " " + o.pid + "\n"); got.get(c).add(new Got(o.m.gid(), o.qos, o.dup, o.retainFlag, o.pid)); if (o.qos == 1) pending.get(c).add(new long[]{o.pid, o.m.gid()}); });
        if (dump != null) b.log = dump;
        // the ledger: what each client must or must not get, from definitions, kept independently of the broker's routing
        Map<Long, Map<String, int[]>> expect = new HashMap<>();                  // gid -> client -> {qos, epoch, mustNot}
        TreeMap<String, TreeMap<String, Integer>> mySubs = new TreeMap<>(); Map<String, Integer> epochOf = new HashMap<>(); Set<String> online = new HashSet<>();
        Map<String, Msg> retainedTruth = new TreeMap<>(); int willsExpected = 0; Result R = new Result();
        for (int t = 0; t < ticks + 400; t++) {
            boolean settle = t >= ticks;
            for (int i = 0; i < clients; i++) {
                String c = ids[i]; boolean on = online.contains(c);
                if (!on) {
                    if (settle || r.nextInt(20) == 0) {
                        boolean clean = !settle && cleanPref[i];
                        Session before = b.sessions.get(c);
                        b.connect(c, clean, willT[i]); online.add(c);
                        Session s = b.sessions.get(c);
                        if (before == null || before != s) { mySubs.put(c, new TreeMap<>()); epochOf.put(c, s.epoch); }
                    }
                    continue;
                }
                double u = r.nextDouble();
                if (!settle && u < 0.03) {                                         // leave: gracefully or by losing the connection
                    boolean graceful = r.nextBoolean(); Session s = b.sessions.get(c);
                    if (!graceful && s.will != null) willsExpected++;
                    // the will is a publish: put it in the ledger before the broker routes it
                    if (!graceful && s.will != null) ledger(expect, b.gid + 1, s.will.topic(), 1, mySubs, epochOf, online, c);
                    b.disconnect(c, graceful); online.remove(c); pending.get(c).clear();   // unacked messages die with the connection; the broker must resend them
                    if (s.clean) { mySubs.remove(c); epochOf.remove(c); }
                    continue;
                }
                if (!settle && u < 0.08) {
                    String f = filter(r); int q = r.nextInt(2); if (validFilter(f)) mySubs.get(c).put(f, q);
                    List<Out> sent = b.subscribe(c, f, q);
                    TreeMap<Long, Integer> want = new TreeMap<>(), have = new TreeMap<>();   // retained copies: exactly the stored messages the filter matches
                    if (validFilter(f)) for (Msg m : retainedTruth.values()) if (matches(f, m.topic())) want.put(m.gid(), Math.min(q, m.qos()));
                    for (Out o : sent) have.put(o.m.gid(), o.qos);
                    if (!want.equals(have)) R.retainedOnSubscribeWrong++;
                    continue;
                }
                if (!settle && u < 0.10 && !mySubs.get(c).isEmpty()) { String f = mySubs.get(c).firstKey(); mySubs.get(c).remove(f); b.unsubscribe(c, f); continue; }
                if (!settle && u < 0.25) {
                    String tp = topic(r); int q = r.nextInt(2); boolean ret = r.nextInt(5) == 0; String pay = ret && r.nextInt(4) == 0 ? "" : "v" + t;
                    ledger(expect, b.gid + 1, tp, q, mySubs, epochOf, online, null);
                    long g = b.publish(c, tp, pay, q, ret); R.published++;
                    if (ret) { if (pay.isEmpty()) retainedTruth.remove(tp); else retainedTruth.put(tp, new Msg(g, tp, pay, q, true, c)); }
                    continue;
                }
                // handle and ack the oldest QoS 1 deliveries in receive order (MQTT requires PUBACKs in that order)
                int n = settle ? 1000 : r.nextInt(3); ArrayDeque<long[]> pq = pending.get(c);
                for (int j = 0; j < n && !pq.isEmpty(); j++) { long[] x = pq.poll(); processed.get(c).add(x[1]); b.puback(c, (int) x[0]); }
            }
        }
        // checks
        R.idCollisions = b.idCollisions; R.willsSent = b.willsSent; R.willsExpected = willsExpected;
        for (String c : ids) {
            Set<Long> seen = new HashSet<>(); Map<String, Long> lastByPubTopic = new HashMap<>();
            for (Got x : got.get(c)) {
                R.deliveries++; if (x.retainFlag()) { R.retainedSent++; continue; }   // retained copies are checked against the store, below
                Map<String, int[]> e = expect.getOrDefault(x.gid(), Map.of()); int[] want = e.get(c);
                if (!seen.add(x.gid())) { R.dups++; if (!x.dup()) R.dupNoFlag++; continue; }
                if (want == null) { R.unexpected++; continue; }
                if (want[2] == 1) { R.offlineQos0++; continue; }
                if (want[0] != x.qos()) R.wrongQos++;
            }
            for (var e : expect.entrySet()) { int[] w = e.getValue().get(c); if (w == null || w[2] == 1) continue;
                if (w[0] == 1 ? !processed.get(c).contains(e.getKey()) : !seen.contains(e.getKey())) { Integer ep = epochOf.get(c); if (ep == null || ep != w[1]) R.excused++; else R.lost++; } }   // excused: the session it was meant for has ended
            List<Long> firsts = new ArrayList<>(); Set<Long> s2 = new HashSet<>();
            for (Got x : got.get(c)) if (!x.retainFlag() && x.qos() == 1 && s2.add(x.gid())) firsts.add(x.gid());
            for (int i = 1; i < firsts.size(); i++) if (firsts.get(i) < firsts.get(i - 1)) R.outOfOrder++;   // QoS 1 messages arrive first in publish order
        }
        for (String k : union(b.retained.keySet(), retainedTruth.keySet())) { Msg x = b.retained.get(k), y = retainedTruth.get(k); if (x == null || y == null || x.gid() != y.gid()) R.retainedWrong++; }
        return R;
    }
    static Set<String> union(Set<String> a, Set<String> b) { TreeSet<String> s = new TreeSet<>(a); s.addAll(b); return s; }
    static void ledger(Map<Long, Map<String, int[]>> expect, long gid, String topic, int qos, TreeMap<String, TreeMap<String, Integer>> subs, Map<String, Integer> epochOf, Set<String> online, String exclude) {
        Map<String, int[]> e = new HashMap<>();
        for (var en : subs.entrySet()) {
            int best = -1; for (var f : en.getValue().entrySet()) if (matches(f.getKey(), topic)) best = Math.max(best, f.getValue());
            if (best < 0) continue;
            int q = Math.min(qos, best); boolean on = online.contains(en.getKey()) && !en.getKey().equals(exclude);
            e.put(en.getKey(), new int[]{q, epochOf.get(en.getKey()), (!on && q == 0) ? 1 : 0});
        }
        expect.put(gid, e);
    }

    // trie vs definition on random subscription sets
    static int trieCheck(long seed, int cases) {
        Random r = new Random(seed); int bad = 0;
        for (int k = 0; k < cases; k++) {
            Trie t = new Trie(); List<String[]> subs = new ArrayList<>();
            for (int i = 0; i < 1 + r.nextInt(12); i++) { String f = filter(r); if (!validFilter(f)) continue; String c = "c" + r.nextInt(5); int q = r.nextInt(2); t.add(f, c, q); subs.add(new String[]{f, c, "" + q}); }
            String tp = topic(r); TreeMap<String, Integer> want = new TreeMap<>();
            Map<String, Map<String, Integer>> last = new HashMap<>();
            for (String[] s : subs) last.computeIfAbsent(s[1], x -> new HashMap<>()).put(s[0], Integer.parseInt(s[2]));   // a re-subscription replaces the QoS
            for (var e : last.entrySet()) for (var f : e.getValue().entrySet()) if (matches(f.getKey(), tp)) want.merge(e.getKey(), f.getValue(), Math::max);
            List<String[]> got = t.match(tp); TreeMap<String, Integer> g = new TreeMap<>(); boolean dupl = false;
            for (String[] x : got) if (g.put(x[0], Integer.parseInt(x[1])) != null) dupl = true;
            if (dupl || !g.equals(want)) bad++;
        }
        return bad;
    }

    static List<String> violations(Result R) {
        List<String> v = new ArrayList<>();
        if (R.lost > 0) v.add("lost " + R.lost); if (R.unexpected > 0) v.add("unexpected " + R.unexpected); if (R.wrongQos > 0) v.add("wrong QoS " + R.wrongQos);
        if (R.dupNoFlag > 0) v.add("duplicate without DUP " + R.dupNoFlag); if (R.offlineQos0 > 0) v.add("QoS 0 delivered after being offline " + R.offlineQos0);
        if (R.retainedWrong > 0) v.add("retained store wrong " + R.retainedWrong); if (R.retainedOnSubscribeWrong > 0) v.add("retained on subscribe wrong " + R.retainedOnSubscribeWrong);
        if (R.idCollisions > 0) v.add("packet id still in use " + R.idCollisions); if (R.outOfOrder > 0) v.add("out of order " + R.outOfOrder);
        if (R.willsSent != R.willsExpected) v.add("wills " + R.willsSent + " vs " + R.willsExpected);
        return v;
    }
    static final long[] SEEDS = {1041, 1042, 1043, 1044};
    static void demo() {
        System.out.println("== which filters match which topics (by definition; the trie agrees) ==");
        String[] fs = {"home/+/temp", "home/#", "#", "+/+", "home/+", "$SYS/#", "+/broker/#"}, ts = {"home/kitchen/temp", "home", "home/kitchen", "$SYS/broker/load", "car//x", "home/"};
        System.out.printf("  %-18s", ""); for (String f : fs) System.out.printf("%-12s", f); System.out.println();
        for (String tp : ts) {
            Trie tr = new Trie(); for (int i = 0; i < fs.length; i++) tr.add(fs[i], "f" + i, 0);
            Set<String> hit = new TreeSet<>(); for (String[] x : tr.match(tp)) hit.add(x[0]);
            System.out.printf("  %-18s", tp);
            for (int i = 0; i < fs.length; i++) { boolean d = matches(fs[i], tp); System.out.printf("%-12s", (d ? "yes" : "-") + (d != hit.contains("f" + i) ? " (TRIE DIFFERS)" : "")); }
            System.out.println();
        }
        System.out.println("  invalid filters rejected: " + Arrays.stream(new String[]{"home/#/temp", "home+", "a/b#", ""}).filter(f -> !validFilter(f)).map(f -> "\"" + f + "\"").toList());
        System.out.println("== a persistent session, QoS 1 and a redelivery ==");
        List<String> log = new ArrayList<>();
        Broker b = new Broker((c, o) -> log.add(String.format("%s <- #%d %s q%d%s%s", c, o.m.gid(), o.m.topic(), o.qos, o.qos == 1 ? " pid " + o.pid : "", (o.dup ? " DUP" : "") + (o.retainFlag ? " RETAINED" : ""))));
        b.connect("sensor", true, "home/status/sensor"); b.connect("app", false, null);
        b.publish("sensor", "home/kitchen/temp", "21.5", 1, true);
        b.subscribe("app", "home/#", 1); b.subscribe("app", "home/+/temp", 0);
        b.disconnect("app", true);
        b.publish("sensor", "home/kitchen/temp", "22.0", 1, false); b.publish("sensor", "home/hall/door", "open", 0, false); b.publish("sensor", "home/hall/temp", "19.0", 1, false);
        log.add("(app reconnects: the QoS 0 message published while it was away is gone, the QoS 1 ones were kept)");
        b.connect("app", false, null);
        log.add("(app acks pids 1 and 2 in order, then loses its connection)"); b.puback("app", 1); b.puback("app", 2); b.disconnect("app", false);
        log.add("(app reconnects: the unacknowledged message comes again, marked DUP, with the same packet id)"); b.connect("app", false, null);
        log.add("(the sensor's connection drops: the broker publishes its will)"); b.disconnect("sensor", false);
        for (String l : log) System.out.println("  " + l);
    }
    public static void main(String[] a) {
        if (a.length > 0 && a[0].equals("dump")) { BUG = a.length > 1 ? a[1] : ""; for (long s : SEEDS) { StringBuilder sb = new StringBuilder(); world(s, 30, 2000, sb); System.out.print("W " + s + "\n" + sb); } return; }
        demo();
        System.out.println("== trie against the definition: 20,000 random subscription sets and topics ==");
        System.out.println("  differences: " + trieCheck(104, 20000));
        System.out.println("== 4 worlds: 30 clients, 2,000 ticks of connects, drops, subscriptions and publishes, then 400 ticks online to settle ==");
        for (long seed : SEEDS) {
            Result R = world(seed, 30, 2000, null); List<String> v = violations(R);
            System.out.printf("  world %d: %,d published, %,d delivered (%,d retained copies, %,d DUP redeliveries); %d QoS 1 messages excused (their clean session ended first); wills %d; checks: %s%n",
                seed, R.published, R.deliveries, R.retainedSent, R.dups, R.excused, R.willsSent, v.isEmpty() ? "all pass" : v);
        }
        String[] bugs = {"PLUS_MATCHES_MANY", "HASH_NOT_MATCH_PARENT", "DOLLAR_MATCHED_BY_WILDCARD", "NO_DEDUP_OVERLAP", "QOS_NOT_DOWNGRADED", "RETAIN_EMPTY_NOT_DELETE", "QOS0_QUEUED_OFFLINE", "INFLIGHT_DROPPED_ON_RECONNECT", "PACKET_ID_REUSED_EARLY", "WILL_ON_CLEAN_DISCONNECT"};
        System.out.println("== planted bugs (each must break a check) ==");
        int caught = 0;
        for (String bg : bugs) {
            BUG = bg; int tc = trieCheck(104, 5000); StringBuilder line = new StringBuilder(); int worlds = 0;
            for (long seed : SEEDS) { List<String> v = violations(world(seed, 30, 2000, null)); if (!v.isEmpty()) { worlds++; if (line.length() == 0) line.append(" first: ").append(v); } }
            if (tc > 0 || worlds > 0) caught++;
            System.out.printf("  %-30s trie differences %,5d of 5,000; worlds failing %d of 4%s%n", bg, tc, worlds, line);
        }
        BUG = ""; System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== which filters match which topics (by definition; the trie agrees) ==
                    home/+/temp home/#      #           +/+         home/+      $SYS/#      +/broker/#  
  home/kitchen/temp yes         yes         yes         -           -           -           -           
  home              -           yes         yes         -           -           -           -           
  home/kitchen      -           yes         yes         yes         yes         -           -           
  $SYS/broker/load  -           -           -           -           -           yes         -           
  car//x            -           -           yes         -           -           -           -           
  home/             -           yes         yes         yes         yes         -           -           
  invalid filters rejected: ["home/#/temp", "home+", "a/b#", ""]
== a persistent session, QoS 1 and a redelivery ==
  app <- #1 home/kitchen/temp q1 pid 1 RETAINED
  app <- #1 home/kitchen/temp q0 RETAINED
  (app reconnects: the QoS 0 message published while it was away is gone, the QoS 1 ones were kept)
  app <- #1 home/kitchen/temp q1 pid 1 DUP RETAINED
  app <- #2 home/kitchen/temp q1 pid 2
  app <- #4 home/hall/temp q1 pid 3
  (app acks pids 1 and 2 in order, then loses its connection)
  (app reconnects: the unacknowledged message comes again, marked DUP, with the same packet id)
  app <- #4 home/hall/temp q1 pid 3 DUP
  (the sensor's connection drops: the broker publishes its will)
  app <- #5 home/status/sensor q1 pid 4
== trie against the definition: 20,000 random subscription sets and topics ==
  differences: 0
== 4 worlds: 30 clients, 2,000 ticks of connects, drops, subscriptions and publishes, then 400 ticks online to settle ==
  world 1041: 5,585 published, 41,448 delivered (14,106 retained copies, 1,074 DUP redeliveries); 30 QoS 1 messages excused (their clean session ended first); wills 196; checks: all pass
  world 1042: 5,693 published, 39,369 delivered (14,033 retained copies, 973 DUP redeliveries); 196 QoS 1 messages excused (their clean session ended first); wills 172; checks: all pass
  world 1043: 5,690 published, 49,578 delivered (17,135 retained copies, 1,238 DUP redeliveries); 26 QoS 1 messages excused (their clean session ended first); wills 229; checks: all pass
  world 1044: 5,728 published, 41,980 delivered (16,734 retained copies, 1,004 DUP redeliveries); 126 QoS 1 messages excused (their clean session ended first); wills 197; checks: all pass
== planted bugs (each must break a check) ==
  PLUS_MATCHES_MANY              trie differences   443 of 5,000; worlds failing 4 of 4 first: [unexpected 7616, wrong QoS 430, QoS 0 delivered after being offline 205]
  HASH_NOT_MATCH_PARENT          trie differences    47 of 5,000; worlds failing 4 of 4 first: [lost 1609, wrong QoS 157]
  DOLLAR_MATCHED_BY_WILDCARD     trie differences    84 of 5,000; worlds failing 4 of 4 first: [unexpected 1594, wrong QoS 11, QoS 0 delivered after being offline 13]
  NO_DEDUP_OVERLAP               trie differences    13 of 5,000; worlds failing 4 of 4 first: [wrong QoS 811, duplicate without DUP 3934]
  QOS_NOT_DOWNGRADED             trie differences     0 of 5,000; worlds failing 4 of 4 first: [wrong QoS 5274, QoS 0 delivered after being offline 2974]
  RETAIN_EMPTY_NOT_DELETE        trie differences     0 of 5,000; worlds failing 4 of 4 first: [retained store wrong 124, retained on subscribe wrong 548]
  QOS0_QUEUED_OFFLINE            trie differences     0 of 5,000; worlds failing 4 of 4 first: [QoS 0 delivered after being offline 9280]
  INFLIGHT_DROPPED_ON_RECONNECT  trie differences     0 of 5,000; worlds failing 4 of 4 first: [lost 927]
  PACKET_ID_REUSED_EARLY         trie differences     0 of 5,000; worlds failing 4 of 4 first: [lost 3263, packet id still in use 8199]
  WILL_ON_CLEAN_DISCONNECT       trie differences     0 of 5,000; worlds failing 4 of 4 first: [unexpected 426, wills 402 vs 196]
  10/10 planted bugs caught
```

**The separate check, `xcheck.py`** (run as `python3 xcheck.py <dir with BrokerLab.class>`; it runs `java BrokerLab dump [BUG]` for the correct broker and each bug):
```python
# Independent check of BrokerLab from its dump (java BrokerLab dump [BUG]): Python replays connects, subscriptions and
# publishes with its own matcher and session rules, and checks every delivery and acknowledgement against them.
import sys, subprocess, platform
from collections import defaultdict, Counter
def matches(f, t):
    f, t = f.split('/'), t.split('/')
    if t[0][:1] == '$' and f[0] in ('+', '#'): return False
    for i, x in enumerate(f):
        if x == '#': return True
        if i >= len(t) or (x != '+' and x != t[i]): return False
    return len(f) == len(t)
def check(lines):
    E = defaultdict(int); worlds = 0
    for block in '\n'.join(lines).split('W ')[1:]:
        worlds += 1; L = block.split('\n')[1:]
        sess = {}                    # client -> dict(clean, online, subs, epoch, out: pid->gid)
        epoch = 0; retained = {}; expect = defaultdict(dict); acked = defaultdict(set); got = defaultdict(set); will = {}; pend_will = None; owed = defaultdict(Counter)   # retained copies each subscribe still owes
        for l in L:
            if not l: continue
            p = l.split(' '); k = p[0]
            if k == 'C':
                c, clean, resumed, w = p[1], p[2] == '1', p[3] == '1', p[4]
                s = sess.get(c); res = s is not None and not clean and not s['clean']
                if res != resumed: E['resumed flag differs'] += 1
                if not res: epoch += 1; sess[c] = s = dict(clean=clean, subs={}, epoch=epoch, out={})
                if not res: owed[c].clear()
                s['online'] = True; will[c] = None if w == '-' else w
            elif k == 'X':
                c, graceful = p[1], p[2] == '1'; sess[c]['online'] = False
                pend_will = (c, will[c]) if (not graceful and will[c]) else None; will[c] = None
                if sess[c]['clean']: del sess[c]; owed[c].clear()
            elif k == 'E': pass                                              # the broker's own note of a dropped session; Python decides drops itself
            elif k == 'S':
                c, f, q = p[1], p[2], int(p[3]); sess[c]['subs'][f] = q
                for top, (g, rq) in retained.items():
                    if matches(f, top): owed[c][(g, min(q, rq))] += 1
            elif k == 'U': sess[p[1]]['subs'].pop(p[2], None)
            elif k == 'P':
                g, frm, top, q, ret, empty = int(p[1]), p[2], p[3], int(p[4]), p[5] == '1', p[6] == '1'
                if pend_will is not None:
                    if not (frm == pend_will[0] and top == pend_will[1]): E['will missing'] += 1
                    pend_will = None
                elif top.startswith('home/status/') and frm in will and q == 1 and not ret: E['unexpected will'] += 1
                if ret:
                    if empty: retained.pop(top, None)
                    else: retained[top] = (g, q)
                for c, s in sess.items():
                    best = max([q2 for f, q2 in s['subs'].items() if matches(f, top)], default=-1)
                    if best >= 0: expect[g][c] = (min(q, best), s['epoch'], s['online'])
            elif k == 'R':
                c, g, q, dup, rf, pid = p[1], int(p[2]), int(p[3]), p[4] == '1', p[5] == '1', int(p[6]); s = sess[c]
                if rf:
                    if not dup:
                        if owed[c][(g, q)] > 0: owed[c][(g, q)] -= 1
                        else: E['retained copy not expected'] += 1
                else:
                    w = expect[g].get(c)
                    if w is None: E['unexpected delivery'] += 1
                    elif w[0] != q: E['wrong QoS'] += 1
                    elif w[0] == 0 and not w[2]: E['QoS 0 delivered after offline'] += 1
                    if g in got[c] and not dup: E['duplicate without DUP'] += 1
                    got[c].add(g)
                if q == 1:
                    if not dup and pid in s['out']: E['packet id in use'] += 1
                    s['out'][pid] = g
            elif k == 'A':
                c, pid = p[1], int(p[2]); g = sess[c]['out'].pop(pid, None)
                if g is None: E['ack for unknown id'] += 1
                else: acked[c].add(g)
        E['retained copies never sent'] += sum(sum(v for v in o.values() if v > 0) for o in owed.values())
        if not E['retained copies never sent']: del E['retained copies never sent']
        for g, m in expect.items():
            for c, (q, ep, on) in m.items():
                s = sess.get(c)
                if q == 1 and g not in acked[c] and s is not None and s['epoch'] == ep: E['lost'] += 1
                if q == 0 and on and g not in got[c] and s is not None and s['epoch'] == ep: E['lost'] += 1
    return dict(E), worlds
def run(cp, bug):
    out = subprocess.run(['java', '-cp', cp, 'BrokerLab', 'dump'] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout
    return check(out.split('\n')), out.count('\nR ')
if __name__ == '__main__':
    print('Python', platform.python_version())
    for bug in ['', 'PLUS_MATCHES_MANY', 'HASH_NOT_MATCH_PARENT', 'DOLLAR_MATCHED_BY_WILDCARD', 'NO_DEDUP_OVERLAP', 'QOS_NOT_DOWNGRADED', 'RETAIN_EMPTY_NOT_DELETE', 'QOS0_QUEUED_OFFLINE', 'INFLIGHT_DROPPED_ON_RECONNECT', 'PACKET_ID_REUSED_EARLY', 'WILL_ON_CLEAN_DISCONNECT']:
        (e, w), nr = run(sys.argv[1], bug)
        print(f'{bug or "correct":30s} {w} worlds, {nr:,} deliveries replayed: ' + ('; '.join(f'{k} {v}' for k, v in sorted(e.items())) or 'no violations'))
```

**Its output:**
```text
Python 3.13.5
correct                        4 worlds, 172,375 deliveries replayed: no violations
PLUS_MATCHES_MANY              4 worlds, 209,169 deliveries replayed: unexpected delivery 36158; wrong QoS 2278
HASH_NOT_MATCH_PARENT          4 worlds, 166,501 deliveries replayed: lost 5883; wrong QoS 472
DOLLAR_MATCHED_BY_WILDCARD     4 worlds, 178,832 deliveries replayed: unexpected delivery 6466; wrong QoS 136
NO_DEDUP_OVERLAP               4 worlds, 190,752 deliveries replayed: duplicate without DUP 18112; wrong QoS 4374
QOS_NOT_DOWNGRADED             4 worlds, 187,242 deliveries replayed: wrong QoS 35900
RETAIN_EMPTY_NOT_DELETE        4 worlds, 191,515 deliveries replayed: retained copy not expected 18975
QOS0_QUEUED_OFFLINE            4 worlds, 209,539 deliveries replayed: QoS 0 delivered after offline 37164
INFLIGHT_DROPPED_ON_RECONNECT  4 worlds, 166,541 deliveries replayed: lost 3794
PACKET_ID_REUSED_EARLY         4 worlds, 170,481 deliveries replayed: lost 20309; packet id in use 33806
WILL_ON_CLEAN_DISCONNECT       4 worlds, 174,968 deliveries replayed: unexpected will 834
```

## 8. How the built-in pieces work inside
| Built-in | What it does here | Note |
|---|---|---|
| `String.split("/", -1)` | Splits into levels **keeping trailing empty strings** | Without `-1`, `"home/"` would become `["home"]` and match `home/#`'s parent rule wrongly as `home` |
| `TreeMap<String, Node>` for children | Sorted children, deterministic iteration | A `HashMap` is faster; I wanted the same output every run |
| `LinkedHashMap<Integer, Out>` for inflight | Packet id → message, **iterating in insertion order** | Redelivery in the order first sent |
| `ArrayDeque<Out>` | The session's queue | O(1) at both ends |
| `TreeMap.subMap(from, true, to, true)` | A view of the keys in a range, found in O(log n) | Retained lookup by the literal prefix of a filter |
| `Math::max` in `merge` | One entry per client, keeping the higher QoS | `best.merge(client, qos, Math::max)` |
| records (`Msg`, `Got`) | Immutable values with `equals`/`hashCode` | Messages are shared by many deliveries, so immutability matters |

## 9. Dry run: the demo
> **In one line:** follow one sensor, one app and four messages through retained storage, a queue, a redelivery and a will.

1. **The table:** `home/#` matches `home` (the parent rule) and `home/` (an empty last level); `+/+` matches `home/kitchen` and `home/`, not `home` (one level only); `#` matches everything except `$SYS/broker/load`; `+/broker/#` doesn't match `$SYS/broker/load` either (a leading `+`), while `$SYS/#` does. `car//x` has an empty middle level, which only `#` covers here.
2. `sensor` publishes `21.5` to `home/kitchen/temp` retained (message #1) before anyone subscribes.
3. `app` (persistent) subscribes `home/#` at QoS 1: it gets #1 at once as a retained copy, QoS 1, packet id 1. It subscribes `home/+/temp` at QoS 0: another retained copy of #1, at QoS 0 (each SUBSCRIBE gets its matching retained messages).
4. `app` disconnects politely. `sensor` publishes #2 (QoS 1), #3 `home/hall/door` (QoS 0), #4 `home/hall/temp` (QoS 1). The session queues #2 and #4; #3 is dropped (QoS 0, offline).
5. `app` reconnects: first #1 again (still unacknowledged, DUP, same packet id 1), then #2 (id 2) and #4 (id 3).
6. `app` acknowledges ids 1 and 2, then its connection drops. On the next reconnect only #4 comes back, DUP, id 3.
7. `sensor`'s connection drops: the broker publishes its will (#5, `home/status/sensor`), which `app` receives through `home/#`, packet id 4.

**Reading the worlds and bugs:**
- All four worlds pass every check, through 973 to 1,238 DUP redeliveries per world. 26 to 196 QoS 1 messages per world were "excused": they were meant for clean sessions that ended before the message was acknowledged, which is exactly what a clean session means.
- Matching bugs (`PLUS_MATCHES_MANY`, `HASH_NOT_MATCH_PARENT`, `DOLLAR_MATCHED_BY_WILDCARD`, `NO_DEDUP_OVERLAP`) show up both in the trie check and as unexpected or lost deliveries.
- `QOS0_QUEUED_OFFLINE` delivered 9,280 QoS 0 messages to clients that had been offline: harmless-looking, but it means unbounded queues for clients that asked for "at most once".
- `INFLIGHT_DROPPED_ON_RECONNECT` lost 927 messages in the first world: delivered once, never acknowledged, never resent. This is the bug the first version of my test couldn't see.
- `WILL_ON_CLEAN_DISCONNECT` sent 402 wills instead of 196: every polite logout looked like a crash to whoever watched `home/status/#`.
- The Python replay agrees on every point: no violations on the correct broker, and each bug shows up as the kind of violation you'd expect.

## 10. Sizes and speed, measured
```java
import java.util.*;

// BrokerTimed: what topic matching, fan-out and retained lookups cost (uses BrokerLab's Trie and matches()).
public class BrokerTimed {
    static volatile long sink;
    static double best(int reps, Runnable r) { double b = Double.MAX_VALUE; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    public static void main(String[] a) {
        Random r = new Random(7);
        int SUBS = 100_000; List<String> filters = new ArrayList<>(); BrokerLab.Trie trie = new BrokerLab.Trie();
        for (int i = 0; i < SUBS; i++) {
            int site = r.nextInt(1000), dev = r.nextInt(100); int k = r.nextInt(10);
            String f = k < 6 ? "site/" + site + "/dev/" + dev + "/temp" : k < 8 ? "site/" + site + "/+/" + dev + "/#" : k < 9 ? "site/" + site + "/#" : "+/" + site + "/dev/+/temp";
            filters.add(f); trie.add(f, "c" + i, r.nextInt(2));
        }
        String[] topics = new String[100_000]; for (int i = 0; i < topics.length; i++) topics[i] = "site/" + r.nextInt(1000) + "/dev/" + r.nextInt(100) + "/temp";
        System.out.println("== 1. matching a topic against 100,000 subscriptions (best of 5 after 2 warm-ups) ==");
        long[] cnt = new long[2];
        Runnable viaTrie = () -> { long n = 0; for (String t : topics) n += trie.match(t).size(); cnt[0] = n; };
        Runnable brute = () -> { long n = 0; for (int i = 0; i < 100; i++) { for (int j = 0; j < SUBS; j++) if (BrokerLab.matches(filters.get(j), topics[i])) n++; } cnt[1] = n; };
        best(2, viaTrie); best(2, brute);
        double tt = best(5, viaTrie), bt = best(5, brute);
        long trie1000 = 0; for (int i = 0; i < 100; i++) trie1000 += trie.match(topics[i]).size();
        System.out.printf("  trie: 100,000 topics in %.1f ms = %.2f us per publish (%,d matches; the trie's %,d nodes)%n", tt, tt * 1000 / topics.length, cnt[0], trie.nodes);
        System.out.printf("  every filter checked: 100 topics in %.1f ms = %.0f us per publish (%,d matches; the trie found %,d for the same 100)%n", bt, bt * 1000 / 100, cnt[1], trie1000);
        System.out.println("== 2. fan-out: one topic with 10,000 subscribers (best of 5) ==");
        BrokerLab.Trie fan = new BrokerLab.Trie(); for (int i = 0; i < 10_000; i++) fan.add("alerts/all", "c" + i, 1);
        Runnable fanout = () -> { long n = 0; for (int i = 0; i < 200; i++) n += fan.match("alerts/all").size(); sink += n; };
        best(2, fanout); double ft = best(5, fanout);
        System.out.printf("  200 publishes x 10,000 subscribers: %.1f ms = %.1f ns per delivery decision (before any network write)%n", ft, ft * 1e6 / 2e6);
        System.out.println("== 3. retained messages for a new subscription \"site/42/#\" among 1,000,000 retained topics (best of 5) ==");
        TreeMap<String, Integer> ret = new TreeMap<>(); for (int i = 0; i < 1_000_000; i++) ret.put("site/" + (i % 1000) + "/dev/" + (i / 1000 % 100) + "/m" + (i / 100_000), i);
        long[] rc = new long[2];
        Runnable scan = () -> { long n = 0; for (String t : ret.keySet()) if (BrokerLab.matches("site/42/#", t)) n++; rc[0] = n; };
        Runnable range = () -> { long n = 0; for (String t : ret.subMap("site/42/", true, "site/42/\uffff", true).keySet()) if (BrokerLab.matches("site/42/#", t)) n++; rc[1] = n; };   // the literal prefix before the first wildcard
        best(2, scan); best(2, range); double st = best(5, scan), rt = best(5, range);
        System.out.printf("  scan every retained topic: %.1f ms (%,d found)%n  range of the literal prefix \"site/42/\" in a TreeMap: %.3f ms (%,d found)%n", st, rc[0], rt, rc[1]);
        System.out.println("(sink " + (sink != 42) + ")");
    }
}
```

Real output (JDK 21):

```text
== 1. matching a topic against 100,000 subscriptions (best of 5 after 2 warm-ups) ==
  trie: 100,000 topics in 494.3 ms = 4.94 us per publish (2,075,656 matches; the trie's 134,211 nodes)
  every filter checked: 100 topics in 1862.9 ms = 18629 us per publish (2,195 matches; the trie found 2,195 for the same 100)
== 2. fan-out: one topic with 10,000 subscribers (best of 5) ==
  200 publishes x 10,000 subscribers: 366.4 ms = 183.2 ns per delivery decision (before any network write)
== 3. retained messages for a new subscription "site/42/#" among 1,000,000 retained topics (best of 5) ==
  scan every retained topic: 164.6 ms (1,000 found)
  range of the literal prefix "site/42/" in a TreeMap: 0.261 ms (1,000 found)
(sink true)
```

- **Matching:** with 100,000 subscriptions, the trie matched a topic in 4.53–4.94 µs (about 21 matches each); checking every filter took 18,048–19,155 µs per topic, several thousand times slower. Same matches either way.
- **Fan-out:** a topic with 10,000 subscribers cost 177.4–184.3 ns per subscriber just to decide the delivery list. Much of that is my trie building a small `String[]` pair per match (and a `TreeMap` merge); a production broker keeps subscribers as ints in arrays. The lesson stands: fan-out to many subscribers is linear in subscribers, and the network write per subscriber costs far more.
- **Retained lookup:** for `site/42/#` among 1,000,000 retained topics, scanning every topic took 153.2–165.8 ms; a range over the literal prefix `site/42/` in a `TreeMap` took 0.231–0.267 ms, with the same 1,000 results. A filter starting with a wildcard (`+/42/#`) can't use the prefix; keep a second index or a trie of retained topics for those.

## 11. Extensibility: likely follow-ups
- **QoS 2** (exactly once on one hop): PUBREC/PUBREL/PUBCOMP, the receiver stores packet ids until PUBREL. Add a second inflight state.
- **Queue limits** for offline persistent sessions: a maximum count or bytes, then drop the oldest or refuse; MQTT 5 adds message and session expiry.
- **Shared subscriptions** (`$share/group/filter`): one subscriber in the group gets each message (round robin or least loaded): load balancing for back-end consumers.
- **Pruning** empty trie nodes on unsubscribe (I leave them).
- **Many threads:** partition clients across event loops; make the trie copy-on-write or guard it with a read-write lock (reads vastly outnumber subscription changes).
- **A cluster:** subscriptions replicated to every node (or a routing table of which node has subscribers for which filter), sessions stored in a replicated store so a client can resume on another node.
- **Authorization:** per-client allowed topic patterns, checked on publish and subscribe (in System Design Day 103, each device may only use its own topics).

## 12. Common mistakes
1. **`#` not matching the parent** (`home/#` must match `home`): subscribers miss the top-level value.
2. **`+` matching more than one level:** extra deliveries.
3. **Wildcards matching `$SYS`:** every `#` subscriber gets broker internals.
4. **`split("/")` without `-1`:** trailing empty levels disappear.
5. **A copy per matching filter:** duplicates without DUP; the client can't tell them from new messages.
6. **Not downgrading QoS:** QoS 1 deliveries to QoS 0 subscribers, queued for offline clients forever.
7. **Queuing QoS 0 for offline clients:** unbounded memory for "at most once".
8. **Forgetting in-flight messages on reconnect:** at-least-once becomes at-most-once.
9. **Packet ids from `inflight.size() + 1`:** reuse while in flight.
10. **Publishing the will on a polite disconnect.**
11. **Testing with "delivered" instead of "acknowledged":** hides lost messages (it hid one in my first test).

## 13. Every-corner checklist
- [ ] `#` only as the whole last level; `+` only as a whole level; empty filter rejected.
- [ ] `#` matches the parent level; empty levels are levels.
- [ ] Leading `+`/`#` don't match `$` topics.
- [ ] One delivery per client at the highest matching QoS; QoS = min(publish, subscription).
- [ ] Retained: store, replace, delete on empty payload; copies on every SUBSCRIBE, flagged retained, at min QoS.
- [ ] Offline: QoS 1 queued for persistent sessions, QoS 0 dropped; clean sessions dropped on disconnect.
- [ ] Packet ids never reused while in flight; window respected; PUBACKs in order.
- [ ] Reconnect resends every in-flight message with DUP and the same id, then the queue.
- [ ] Will on dropped connections only.
- [ ] Tests count a QoS 1 message as received only when acknowledged.

## 14. Interview questions with answers
1. **How do you match a topic against many wildcard subscriptions?** A trie by level; at each level follow the exact child and the `+` child, and collect the `#` child; at the end also collect `#` (parent rule). Cost depends on matching branches, not on the number of filters.
2. **What does QoS 1 guarantee?** At least once to the next hop: the sender keeps the message until the PUBACK and resends it (with DUP) after a reconnect. Duplicates are possible, so receivers must be idempotent.
3. **What happens to messages for an offline client?** With a persistent session, QoS 1 messages are queued and sent on reconnect; QoS 0 messages are dropped. With a clean session, the session and its subscriptions are gone.
4. **What is a retained message?** The broker keeps the last retained message per topic and sends it to each new matching subscriber, so a new subscriber learns the current value without waiting. An empty retained payload clears it.
5. **Why is `$SYS` special?** Broker-internal topics shouldn't flood `#` subscribers; a leading wildcard doesn't match topics starting with `$`.
6. **Two of a client's subscriptions match a message. How many copies?** One, at the highest QoS of the matching subscriptions (MQTT 3.1.1); MQTT 5 can send one per subscription when subscription identifiers are used.
7. **How do you allocate packet ids?** A per-session counter from 1 to 65,535 that skips ids still in flight; an id is free again only after its PUBACK.
8. **When is a will published?** When the network connection ends without a DISCONNECT packet (or a keepalive timeout); never after a polite disconnect.
9. **How do you test a broker?** Compare against a definition: an independent matcher and a ledger of who must get what, with random clients that drop connections; count "acknowledged", not "delivered".

## 15. Scenario-based questions
1. **"Dashboards subscribed to `building/#` don't show the building's own status published on `building`."** The `#` parent rule is missing. Fix the trie's end-of-topic case.
2. **"After every deploy, devices report processing some commands twice."** Normal QoS 1 behaviour on reconnect: the broker resent unacknowledged commands with DUP. Make command handling idempotent (a command id) and acknowledge only after handling.
3. **"Broker memory grows when a fleet of sensors is offline for a weekend."** Persistent sessions queue every QoS 1 message. Set per-session queue limits and message expiry, use QoS 0 for telemetry that's stale in minutes, and keep only the latest value with retained messages.
4. **"A mobile app sees 'device offline' alerts every time a user logs out."** The will is published on polite disconnects; publish it only when the connection drops.
5. **"Publishing got slow after we reached 2 million subscriptions."** Matching scans every subscription. Use a trie (or a hash on exact topics plus a trie for wildcard filters).
6. **"New subscribers to `site/+/temp` take seconds to get their retained values."** The retained store is scanned in full. Index it: a trie of retained topics walked with the filter, or a sorted map with a range for the literal prefix.

## 16. Quick revision
- `+` one level, `#` the rest **and the parent**; no leading wildcard on `$` topics; `split("/", -1)`.
- Trie walk: exact + `+` + collect `#`; at the end, node subscribers + `#`.
- One copy per client at the highest QoS; deliver at min(publish, subscription).
- Retained: last per topic, empty deletes, copies on subscribe.
- Persistent session: QoS 1 queued, QoS 0 dropped; clean: dropped on disconnect.
- QoS 1: free packet ids only after PUBACK; window; resend in-flight with DUP on reconnect.
- Will only on a dropped connection.
- Test with an independent matcher and "acknowledged", not "delivered".
