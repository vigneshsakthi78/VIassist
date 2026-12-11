# System Design Day 113: Online Presence and Last Seen, like WhatsApp's "online / last seen" or Slack's green dot (track every **device** as its own **session** kept alive by **heartbeats**, call a person online while **any** session is alive, decide a silent device is gone **90 s after its last heartbeat** at the moment you read, show **last seen** as the time of the person's **last activity** (not the time the server noticed), hide quick reconnects with a **15 s grace period**, **push** changes only to people **watching** that person, and apply **privacy** (everyone / contacts / nobody, blocks, and "hide yours, and you can't see others'") on every answer)

**Goal:**
- Design the system end to end: devices hold a connection to a **gateway**, send a **heartbeat** every 30 s, and the **presence service** keeps a table of sessions; reads answer "online", "last seen 9:41" or nothing; the people looking at a chat get **pushes** when the answer changes; the last-seen time is stored for good.
- Understand the core rules: a session is alive while it is open and less than 90 s have passed since its last heartbeat; a person is online if any session is alive, or the last one ended less than 15 s ago (the grace period); last seen is the newest **activity** (a heartbeat or a clean close); privacy is checked on every answer, using the **target's** setting and contact list, the viewer's own setting (reciprocity), and blocks.
- Know the trade-off between telling **every online contact** about every change (simple, enormous) and telling only the people **watching** (a subscription per open chat), and why a grace period removes most of the noise from bad networks.
- Know the numbers: 560 million sessions at the evening peak make about **18.7 million heartbeats a second**; about **1 million status changes a second** with a grace period; **1.5 million pushes a second** to watchers instead of **44 million** to all online contacts; a **56 GB** session table in memory.
- Ready for: "Design WhatsApp's online / last seen", "Design presence for a chat app", "How do you detect that a user went offline?", "A phone loses its network in a tunnel; what do you show?", "How do you avoid sending presence to millions?", "How does last-seen privacy work?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real chat app was involved:
  - The sizes and rates in the estimates are my assumptions (1.2 billion daily users, 400 million online at the peak, 1.4 devices each, a heartbeat every 30 s); I didn't check any of them.
  - The users, devices, networks and privacy settings come from seeds.
  - What I say about how WhatsApp, Slack, Facebook Messenger or Discord behave is from memory, not checked on the box. The code is my model, not theirs.
- `PresenceEstimates` and `PresenceSim` print the same output every run: the same md5 on 6 runs (`8d953082` and `07a2850d`), and the pasted outputs are a 7th run.
- `PresenceBench` times three ways of finding silent sessions. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`PresenceSim`), with its checks:** 120 users with 1 to 3 devices each, **2 hours, second by second**. Devices connect, send heartbeats (some get lost on the way), close the app cleanly, or **lose their network silently**; a gateway sometimes reports a lost connection **late** (5 to 60 s afterwards, maybe after the device has already reconnected); a heartbeat sometimes arrives **after** the app was closed; in one world whole **gateways crash**. People change their privacy setting, their contacts and their blocks, open and close chats (each open chat **watches** one person), and ask about people at random. Two worlds: **normal** and **metro** (a phone on the Chennai metro: 8 times more silent drops, 20% of heartbeats lost, gateway crashes).
  - **The checks:** after every query (3 a second), and every 30 s for every open chat screen, the service's answer is compared with a **brute-force truth** computed from scratch from the full log of every session's events, with no session table and no timers: **status wrong**, **last seen wrong**, **privacy leaks** (something shown that should be hidden), **screens wrong** (what a watcher's screen shows, built only from pushes), and **stray pushes** (a push to someone not watching).
  - Each world ran with **no grace period** and with a **15 s** one.
  - **An independent check:** `xcheck.py` replays the dumped events of both 15 s runs in Python, recomputes every answer from scratch, and compares them with the Java service's answers (section 9).
  - **12 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - In the first run `TIMER_NOT_MOVED` failed only in the metro world (3 wrong screens, 0 in the normal one). The reason was my cost counter: for every status change it asked "is this contact online?" through the service's normal read, which expires silent sessions lazily and so **repaired** the bug by accident. I changed the counter to a read with no side effects (`looksOnline`), and also counted the snapshots sent when someone opens a chat separately from the pushes after a change. The service rules did not change; the correct runs passed before and after, and the bug now fails in both worlds (5 and 4 wrong screens; section 10 explains why it is still small).
  - Every correct run passed every check on the first run, and `xcheck.py` agreed on its first run. To make sure it can disagree at all, I ran it once with a 14 s grace period: it then disagreed on 18 and 26 queries.

**What you'll be able to do after this:**
- Design presence for any app (chat, games, collaborative editors, delivery riders) with exact rules for "online", "offline since" and privacy.
- Explain heartbeats, timeouts, lazy expiry and timers, and why "last seen" must not be the time the server noticed.
- Explain the cost of presence fan-out and how subscriptions and a grace period cut it.

---

## 1. The problem
Amma in Madurai opens WhatsApp at 9:40 pm to see if Karthik in Bengaluru is free to talk. Karthik has the app on his **phone** and on his **laptop**. He closed the app on the phone at 9:38, but the laptop is still open: Amma must see **online**. At 9:41 the laptop's wifi dies without a word; nobody tells the server. A minute and a half later the server gives up on the laptop, and Amma must see **last seen 9:41**, not 9:42:30 when the server noticed. On the way home Karthik's phone goes in and out of the metro tunnel ten times; Amma's screen should not blink online-offline-online every few seconds. Karthik's office colleague Suresh is not in his contacts, and Karthik shows last seen only to contacts: Suresh must see **nothing**, and so must Karthik's ex, whom he blocked. And Divya, who hides her own last seen, cannot see anyone else's.

## 2. Key definitions
- **Presence:** whether a person is online now, and if not, when they were last online (**last seen**).
- **Device and session:** each device (phone, laptop, tablet) holds one connection at a time; each connection is a **session** with its own id. A device that reconnects gets a **new** session id.
- **Gateway:** the server a device's connection (a WebSocket or a long-lived TCP connection) is attached to. It forwards events about sessions to the presence service.
- **Heartbeat:** a tiny message a device sends every 30 s to say "still here".
- **Timeout:** if no heartbeat arrived for 90 s (three missed heartbeats), the session is **dead**. A heartbeat arriving later is refused, and the device must open a new session.
- **Clean close:** the app tells the server it is going away (a user action), e.g. closing the app.
- **Lost report:** the gateway noticed that a connection died (TCP reset, a failed write). It is **not** something the user did, and it may arrive late.
- **Alive session:** opened, not closed or lost, and less than 90 s since its last heartbeat (or since it opened).
- **Online:** at least one alive session. **Shown online:** online, or the last session ended less than 15 s ago (the **grace period**).
- **Last activity of a session:** the time of its clean close, or else its last heartbeat (or its opening). **Last seen** = the newest last activity of all the person's ended sessions.
- **Flapping:** going offline and online again quickly, many times (bad network).
- **Watching (a subscription):** a viewer has a chat or profile with that person open on screen, so the server pushes changes to them.
- **Snapshot:** the current answer sent once when a viewer starts watching.
- **Lazy expiry:** deciding at read time that a silent session is dead, instead of waiting for a background job.
- **Timer:** a reminder "look at this person again at time T", used to push changes that happen only because time passed (a timeout, the end of a grace period).
- **Privacy setting:** who may see my online and last seen: **everyone**, **my contacts**, or **nobody**. **Reciprocity:** if I choose nobody, I cannot see anyone else's either (WhatsApp works this way for last seen, from memory).
- **Contact:** a person saved in **my** address book. "My contacts" means the people I saved, not the people who saved me.

## 3. Step 1: requirements
**Functional:**
- Show, for any person a viewer asks about: "online", "last seen <time>", "never" (never connected) or nothing (hidden).
- Support many devices per person; one device going away must not make the person offline while another is connected.
- Push changes to people who have that person's chat open, within a second or two.
- Privacy: everyone / contacts / nobody; blocks; reciprocity.

**Non-functional:**
- **Correct by the rules at every second:** no stale "online" after the timeout plus grace, no wrong last seen, never a privacy leak.
- **Huge, cheap writes:** millions of heartbeats a second; each must cost almost nothing.
- **Low fan-out:** the number of pushes must grow with the number of watchers, not with the number of contacts.
- **Calm on bad networks:** a flapping phone should not cause a storm of pushes.
- **Survive crashes:** a gateway or presence server going down must not lose last-seen times or leave people "online" forever.

**Out of scope today:** the chat itself and message delivery (Day 12), typing indicators (a short-lived cousin of presence; Task 2 in section 19), live location (Day 87), and machine health checks (Day 63).

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for an online-presence service (WhatsApp size). Every input is an assumption.
public class PresenceEstimates {
    public static void main(String[] args) {
        double dau = 1.2e9;                  // people who open the app on a day (assumption)
        double peakOnline = 400e6, devices = 1.4;   // connected at the evening peak, devices per connected person (assumption)
        double beatSec = 30;                 // one heartbeat every 30 s per connected device (assumption)
        double sessionsPerDay = 50;          // times a person comes online in a day (assumption)
        double flapShare = 0.30;             // share of offlines followed by a reconnect within 15 s (assumption)
        double watchers = 1.5;               // people looking at a person's chat or profile when they change (assumption)
        double contacts = 150, onlineShare = 0.30;   // contacts per person, share of them online (assumption)
        double day = 86_400, peak = 2;       // evening peak against the average (assumption)
        double sessions = peakOnline * devices;
        System.out.printf("connected sessions at peak: %,.0f (%,.0f people x %.1f devices)%n", sessions, peakOnline, devices);
        System.out.printf("heartbeats: %,.0f per second at peak (one per session every %.0f s)%n", sessions / beatSec, beatSec);
        double changes = dau * sessionsPerDay * 2 / day;
        System.out.printf("status changes without a grace period: %,.0f per second on average, %,.0f at peak%n", changes, changes * peak);
        double withGrace = changes * (1 - flapShare);
        System.out.printf("with a 15 s grace period: %,.0f per second (%.0f%% of offlines were quick reconnects, both changes vanish)%n", withGrace, flapShare * 100);
        System.out.printf("pushes to people watching: %,.0f per second (%.1f watchers per change)%n", withGrace * watchers, watchers);
        System.out.printf("pushes to every online contact instead: %,.0f per second (%.0f contacts x %.0f%% online = %.0f each), %.0f times more%n",
            withGrace * contacts * onlineShare, contacts, onlineShare * 100, contacts * onlineShare, contacts * onlineShare / watchers);
        double perSession = 100;            // bytes in memory per session: ids, last heartbeat, gateway (assumption)
        System.out.printf("session table: %,.0f GB in memory (%.0f bytes each), %,.0f shards of 5 million sessions%n", sessions * perSession / 1e9, perSession, sessions / 5e6);
        double accounts = 2e9;
        System.out.printf("last-seen store: %,.0f accounts x 16 bytes = %,.0f GB on disk; %,.0f writes per second (one per offline)%n",
            accounts, accounts * 16 / 1e9, withGrace / 2);
        System.out.printf("a gateway with 1 million connections crashes: 1,000,000 sessions time out together 90 s after their last heartbeat%n");
    }
}
```

Real output (JDK 21):

```text
connected sessions at peak: 560,000,000 (400,000,000 people x 1.4 devices)
heartbeats: 18,666,667 per second at peak (one per session every 30 s)
status changes without a grace period: 1,388,889 per second on average, 2,777,778 at peak
with a 15 s grace period: 972,222 per second (30% of offlines were quick reconnects, both changes vanish)
pushes to people watching: 1,458,333 per second (1.5 watchers per change)
pushes to every online contact instead: 43,750,000 per second (150 contacts x 30% online = 45 each), 30 times more
session table: 56 GB in memory (100 bytes each), 112 shards of 5 million sessions
last-seen store: 2,000,000,000 accounts x 16 bytes = 32 GB on disk; 486,111 writes per second (one per offline)
a gateway with 1 million connections crashes: 1,000,000 sessions time out together 90 s after their last heartbeat
```

- **Heartbeats dominate:** 18.7 million a second, each a few bytes, all of them only updating one number in memory. They never touch a disk.
- **Status changes** are 13 times fewer (about 1.4 million a second, 1 million with the grace period), and only the offline ones write the last-seen store (486,000 writes a second, 16 bytes each).
- **Fan-out is the real cost:** telling every online contact would be 44 million pushes a second, 30 times more than telling the 1.5 people who are actually looking.
- **Memory:** 56 GB of sessions fits easily on a few dozen servers; partition by user id.
- **Crashes come in herds:** one gateway with a million connections going down means a million timeouts in the same second 90 s later, and a million reconnects soon after.

## 5. Step 3: the API
```text
(device -> gateway, on its long-lived connection)
CONNECT    {user, device}                  -> {session_id}
HEARTBEAT  {session_id}                    -> ok | "unknown session" (open a new one)
CLOSE      {session_id}                    (the user closed the app)

(gateway -> presence service, internal)
session_opened / heartbeat / session_closed / session_lost {session_id, user, device, at}

(apps -> API)
GET    /users/{id}/presence               -> {state: "online" | "last_seen" | "never" | "hidden", last_seen_at?}
WATCH  {user}  / UNWATCH {user}           (on the open connection: start/stop pushes for that person; WATCH returns a snapshot)
PUT    /me/privacy/last_seen              {everyone | contacts | nobody}
POST   /me/blocks/{user}
```
- The **server's clock** gives every event its time; a device's clock is never trusted.
- "hidden" is shown by the app as nothing at all (no "online", no time), so a hidden person looks like someone who never connected (from memory, WhatsApp does not tell you that you are hidden).

## 6. Step 4: the data model
| Store | Key | Columns | Notes |
|---|---|---|---|
| `sessions` (in memory) | session_id | user, device, gateway, last_heartbeat, open/ended | the hot table; rebuilt from heartbeats after a crash |
| `user_sessions` (in memory) | user | the open session ids | answers "online?" without a scan |
| `last_seen` (on disk) | user | last_seen_at, last_end_at | written when a session ends; survives everything |
| `watchers` (in memory) | user | the viewers watching them, with their gateway | who to push to |
| `privacy` | user | setting | cached next to presence |
| `contacts`, `blocks` | (user, other) | - | the social graph; "contacts" is one direction |
| timers (in memory) | time slot | user ids | a timing wheel (section 11) |

## 7. Step 5: the high-level design
```text
 device ==WebSocket==> Gateway --(open/heartbeat/close/lost, with the server time)--> Presence service (partitioned by user id)
                          ^                                                           |  sessions + user_sessions in memory
                          |                                                           |  timers (timing wheel)
                          |<------------- push "Karthik: last seen 9:41" -------------+  watchers in memory
                          |                                                           |
 app --GET presence-----> API --> Presence service --> privacy check --> answer       +--> last_seen store (disk, on every session end)
```
- **Gateways are thin:** they hold connections and forward events. They know which of their connections watch whom, so a push goes to the right gateway, which writes it to the right socket.
- **The presence service owns the truth** for its users: sessions, last seen, watchers, timers. One user's events all go to one partition, so no locks across servers are needed.
- **Reads are lazy:** answering "is Karthik online?" first ends every one of his sessions that has been silent for 90 s. That makes reads correct even if no timer fired.
- **Timers make pushes timely:** a heartbeat moves Karthik's timer to "last heartbeat + 90 s"; a session end sets one for "end + 15 s". When a timer fires, the service recomputes his answer for each watcher and pushes only if it changed.

## 8. Deep dive: the rules at read time
**Session s is alive at time t** if it was opened, has no clean close or lost report at or before t, and `t − last_heartbeat < 90`. Its end, once it has one, is the earliest of: the close time, the lost-report time, or `last_heartbeat + 90`. After its end it is dead for good: a late heartbeat is refused.

**Person u, seen by viewer v, at time t:**
1. **Hidden** if u blocked v, or u's setting is nobody, or v's own setting is nobody (reciprocity), or u's setting is contacts and v is **not in u's contacts**.
2. **Online** if some session of u is alive, or `t − (latest end) < 15` (grace).
3. Otherwise **last seen** = the newest last activity among u's sessions: the close time for a clean close, the last heartbeat (or open) for a timeout or a lost report.
4. **Never** if u has no session at all.

**Why last seen is not the end time:** a timeout ends the session at `last heartbeat + 90`, and a lost report may come a minute late. Neither is a moment when Karthik used the app. Showing 9:42:30 for a person who left at 9:41 is a small lie that people notice (the `LAST_SEEN_WHEN_NOTICED` bug).

**Why per session, not per device or per person:**
- Per person ("the user's session"): the phone's close would make Karthik offline while the laptop is open (`ONE_SESSION_PER_USER`).
- Per device: the phone drops in a tunnel and reconnects as session 4; the gateway's late lost report for the old session 3 must not end session 4 (`CLOSE_BY_DEVICE`).

**The grace period:** with grace 0, a phone that loses the network for 5 s produces "offline" then "online" for every watcher. With 15 s, the person stays shown as online through short gaps, and only real departures reach watchers. The price: a real departure is shown 15 s late (and its last seen is still the true one).

## 9. The simulation: two worlds, two grace periods
> **In one line:** a scripted demo first, then 120 people with phones and laptops for 2 simulated hours in two worlds, with every answer compared with a brute-force truth, an independent Python replay, and 12 planted bugs.
>
> **Picture:** a school attendance register where each student signs a sheet every 30 s; the teacher marks them absent after 90 s without a signature, writes down the time of their **last signature**, and only tells the parents who are looking at the register right now.

```java
import java.io.*;
import java.util.*;

// An online-presence service (per-device sessions, heartbeats, last seen, grace period, privacy, pushes to watchers)
// checked against a brute-force truth from the per-session event log after every query and every 30 s for every screen.
public class PresenceSim {
    static final int TIMEOUT = 90, EVERYONE = 0, CONTACTS = 1, NOBODY = 2, NEVER = -1_000_000;
    static final String[] PRIV = {"everyone", "contacts", "nobody"};

    // ================= the service =================
    static final class Svc {
        static final class Sess { int sid, u, dev, lastBeat; boolean closed; }
        record Push(int v, int u, String d) {}
        final int U, grace; final String bug;
        final Map<Integer, Sess> sess = new HashMap<>();
        final List<List<Sess>> open = new ArrayList<>();
        final int[] lastEnd, lastSeen, priv; final boolean[][] contact, blocked;     // contact[u][v]: u has v saved; blocked[u][v]: u blocked v
        final PriorityQueue<int[]> timers = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
        final List<TreeSet<Integer>> watchers = new ArrayList<>(), watching = new ArrayList<>();   // watchers[u]: who sees u on screen
        final Map<Long, String> pushed = new HashMap<>();
        final TreeSet<Integer> dirtyU = new TreeSet<>(), dirtyV = new TreeSet<>(); final TreeSet<Long> dirtyPair = new TreeSet<>();
        final String[] raw; long pushes, snapshots, changes, allContactPushes, timeouts;
        Svc(int U, int grace, String bug) {
            this.U = U; this.grace = grace; this.bug = bug;
            lastEnd = new int[U]; lastSeen = new int[U]; priv = new int[U]; contact = new boolean[U][U]; blocked = new boolean[U][U]; raw = new String[U];
            Arrays.fill(lastEnd, NEVER); Arrays.fill(lastSeen, -1); Arrays.fill(raw, "never");
            for (int i = 0; i < U; i++) { open.add(new ArrayList<>()); watchers.add(new TreeSet<>()); watching.add(new TreeSet<>()); }
        }
        boolean is(String b) { return bug.equals(b); }
        static long key(int v, int u) { return (long) v * 100_000 + u; }
        void schedule(int t, int u) { timers.add(new int[]{t, u}); }
        void end(Sess s, int endT, int act) {
            s.closed = true; open.get(s.u).remove(s);
            lastEnd[s.u] = Math.max(lastEnd[s.u], endT); lastSeen[s.u] = Math.max(lastSeen[s.u], act);
            schedule(endT + grace, s.u);
        }
        boolean doExpire(int u, int t) {          // lazy: a session is dead once TIMEOUT seconds passed since its last heartbeat
            boolean any = false;
            for (Sess s : new ArrayList<>(open.get(u)))
                if (t - s.lastBeat >= TIMEOUT) { int e = s.lastBeat + TIMEOUT; end(s, e, is("LAST_SEEN_WHEN_NOTICED") ? e : s.lastBeat); timeouts++; any = true; }
            return any;
        }
        void expire(int u, int t) { if (!is("EXPIRY_BY_SWEEPER")) doExpire(u, t); }
        // ---- events from gateways ----
        void open(int t, int sid, int u, int dev) {
            if (is("ONE_SESSION_PER_USER")) for (Sess o : new ArrayList<>(open.get(u))) { o.closed = true; open.get(u).remove(o); }
            Sess s = new Sess(); s.sid = sid; s.u = u; s.dev = dev; s.lastBeat = t;
            sess.put(sid, s); open.get(u).add(s); schedule(t + TIMEOUT, u); dirtyU.add(u);
        }
        boolean beat(int t, int sid) {
            Sess s = sess.get(sid);
            if (s == null) return false;
            if (!s.closed) expire(s.u, t);
            if (s.closed) {
                if (!is("BEAT_REVIVES_SESSION")) return false;      // the device must open a new session
                s.closed = false; open.get(s.u).add(s); s.lastBeat = t; schedule(t + TIMEOUT, s.u); dirtyU.add(s.u); return true;
            }
            s.lastBeat = t;
            if (!is("TIMER_NOT_MOVED")) schedule(t + TIMEOUT, s.u);
            return true;
        }
        void close(int t, int sid, boolean lost) {    // lost = the gateway noticed the connection died (not something the user did)
            Sess s = sess.get(sid);
            if (s == null) return;
            if (is("CLOSE_BY_DEVICE")) for (Sess o : open.get(s.u)) if (o.dev == s.dev) s = o;   // newest session of that device
            if (s.closed) return;
            expire(s.u, t);
            if (s.closed) return;
            end(s, t, lost && !is("LAST_SEEN_WHEN_NOTICED") ? s.lastBeat : t);
            dirtyU.add(s.u);
        }
        // ---- privacy and screens ----
        void setPriv(int u, int p) { priv[u] = p; if (!is("PRIVACY_NOT_PUSHED")) { dirtyU.add(u); dirtyV.add(u); } }
        void setContact(int u, int v, boolean on) { contact[u][v] = on; if (!is("PRIVACY_NOT_PUSHED")) dirtyPair.add(key(v, u)); }
        void setBlock(int u, int v, boolean on) { blocked[u][v] = on; if (!is("PRIVACY_NOT_PUSHED")) dirtyPair.add(key(v, u)); }
        String subscribe(int t, int v, int u) {
            watchers.get(u).add(v); watching.get(v).add(u);
            String d = show(t, v, u); pushed.put(key(v, u), d); snapshots++; return d;
        }
        void unsubscribe(int v, int u) {
            if (is("UNSUBSCRIBE_IGNORED")) return;
            watchers.get(u).remove(v); watching.get(v).remove(u); pushed.remove(key(v, u));
        }
        boolean hidden(int v, int u) {
            if (blocked[u][v] && !is("BLOCK_IGNORED")) return true;
            if (priv[u] == NOBODY) return true;
            if (priv[v] == NOBODY && !is("RECIPROCITY_IGNORED")) return true;          // hide yours, and you can't see others'
            if (priv[u] == CONTACTS) return !(is("CONTACTS_WRONG_SIDE") ? contact[v][u] : contact[u][v]);
            return false;
        }
        String rawShow(int t, int u) {
            expire(u, t);
            if (!open.get(u).isEmpty()) return "online";
            if (!is("GRACE_IGNORED") && t - lastEnd[u] < grace) return "online";
            return lastSeen[u] < 0 ? "never" : "seen@" + lastSeen[u];
        }
        boolean looksOnline(int t, int w) {      // for the cost counter only: no lazy expiry, so counting cannot change what the service does
            for (Sess s : open.get(w)) if (t - s.lastBeat < TIMEOUT) return true;
            return t - lastEnd[w] < grace;
        }
        String show(int t, int v, int u) { return hidden(v, u) ? "hidden" : rawShow(t, u); }
        void tick(int t, List<Push> out) {
            if (is("EXPIRY_BY_SWEEPER") && t % 10 == 0) for (int u = 0; u < U; u++) if (doExpire(u, t)) dirtyU.add(u);
            while (!timers.isEmpty() && timers.peek()[0] <= t) dirtyU.add(timers.poll()[1]);
            TreeSet<Long> pairs = new TreeSet<>(dirtyPair);
            for (int u : dirtyU) for (int v : watchers.get(u)) pairs.add(key(v, u));
            for (int v : dirtyV) for (int u : watching.get(v)) pairs.add(key(v, u));
            for (long k : pairs) {
                int v = (int) (k / 100_000), u = (int) (k % 100_000);
                if (!watchers.get(u).contains(v)) continue;
                String d = show(t, v, u);
                if (!d.equals(pushed.get(k))) { pushed.put(k, d); out.add(new Push(v, u, d)); pushes++; }
            }
            for (int u : dirtyU) {
                String r = rawShow(t, u);
                if (!r.equals(raw[u])) {
                    raw[u] = r; changes++;
                    for (int w = 0; w < U; w++) if (w != u && contact[w][u] && looksOnline(t, w)) allContactPushes++;
                }
            }
            dirtyU.clear(); dirtyV.clear(); dirtyPair.clear();
        }
    }

    // ================= the world and the brute-force truth =================
    record World(String name, long seed, int users, int devMax, double connP, double closeP, double dropP, double quickP, double lateLostP,
                 double lossP, int crashEvery, double lateBeatP) {}
    static final class TS { int u; final List<int[]> ev = new ArrayList<>(); }   // ev: {type, t}; type 0 open, 1 beat, 2 close, 3 lost
    static final class Dev { int u, d, sid = -1, nextBeat, reconnectAt = -1; boolean on; }

    static final class Sim {
        final World w; final int grace; final String bug; final PrintWriter dump; final Random r; final Svc svc; final int U;
        final Map<Integer, TS> ts = new HashMap<>(); final List<List<TS>> tsBy = new ArrayList<>();
        final int[] priv; final boolean[][] contact, blocked;
        final List<TreeSet<Integer>> subs = new ArrayList<>();
        final Map<Long, String> screen = new HashMap<>();
        final List<Dev> devs = new ArrayList<>();
        final Map<Integer, List<int[]>> later = new HashMap<>();      // time -> {type, sid}: late beats (1) and late "lost" reports (3)
        int nextSid, now;
        long opens, beats, lostBeats, closes, losts, crashes, rejected, queries, screenChecks;
        int statusWrong, lastSeenWrong, leaks, screensWrong, stray;
        Sim(World w, int grace, String bug, PrintWriter dump) {
            this.w = w; this.grace = grace; this.bug = bug; this.dump = dump; r = new Random(w.seed()); U = w.users(); svc = new Svc(U, grace, bug);
            priv = new int[U]; contact = new boolean[U][U]; blocked = new boolean[U][U];
            for (int u = 0; u < U; u++) { tsBy.add(new ArrayList<>()); subs.add(new TreeSet<>()); }
        }
        void log(String s) { if (dump != null) dump.println(s); }
        // ---- truth, from the event log only ----
        String truth(int t, int v, int u) {
            if (blocked[u][v] || priv[u] == NOBODY || priv[v] == NOBODY || (priv[u] == CONTACTS && !contact[u][v])) return "hidden";
            boolean online = false; int lastEnd = NEVER, seen = -1;
            for (TS s : tsBy.get(u)) {
                int b = s.ev.get(0)[1], end = NEVER, act = -1;
                for (int i = 1; i < s.ev.size() && end == NEVER; i++) {
                    int type = s.ev.get(i)[0], x = s.ev.get(i)[1];
                    if (x - b >= TIMEOUT) { end = b + TIMEOUT; act = b; }
                    else if (type == 1) b = x;
                    else { end = x; act = type == 2 ? x : b; }
                }
                if (end == NEVER && t - b >= TIMEOUT) { end = b + TIMEOUT; act = b; }
                if (end == NEVER) online = true; else { lastEnd = Math.max(lastEnd, end); seen = Math.max(seen, act); }
            }
            if (online || t - lastEnd < grace) return "online";
            return seen < 0 ? "never" : "seen@" + seen;
        }
        void ev(int type, int sid) {
            TS s = ts.get(sid); s.ev.add(new int[]{type, now});
            log("EBCX".charAt(type) + " " + now + " " + sid);
        }
        void openSession(Dev d) {
            int sid = nextSid++; TS s = new TS(); s.u = d.u; s.ev.add(new int[]{0, now}); ts.put(sid, s); tsBy.get(d.u).add(s);
            log("O " + now + " " + sid + " " + d.u + " " + d.d);
            svc.open(now, sid, d.u, d.d); opens++;
            d.on = true; d.sid = sid; d.nextBeat = now + 25 + r.nextInt(11); d.reconnectAt = -1;
        }
        void sendBeat(Dev d, int sid) { ev(1, sid); beats++; if (!svc.beat(now, sid) && d != null && d.on && d.sid == sid) { rejected++; openSession(d); } }
        void later(int at, int type, int sid) { later.computeIfAbsent(at, k -> new ArrayList<>()).add(new int[]{type, sid}); }
        void drop(Dev d) {   // silent: the phone lost its network; the server hears nothing now
            d.on = false;
            if (r.nextDouble() < w.lateLostP()) later(now + 5 + r.nextInt(56), 3, d.sid);
            if (r.nextDouble() < w.quickP()) d.reconnectAt = now + 2 + r.nextInt(19);
        }
        void setPriv(int u, int p) { priv[u] = p; svc.setPriv(u, p); log("P " + now + " " + u + " " + p); }
        void setContact(int u, int v, boolean on) { contact[u][v] = on; svc.setContact(u, v, on); log("K " + now + " " + u + " " + v + " " + (on ? 1 : 0)); }
        void setBlock(int u, int v, boolean on) { blocked[u][v] = on; svc.setBlock(u, v, on); log("L " + now + " " + u + " " + v + " " + (on ? 1 : 0)); }
        int pickTarget(int v) {
            double x = r.nextDouble();
            List<Integer> c = new ArrayList<>();
            if (x < 0.5) { for (int u = 0; u < U; u++) if (contact[v][u]) c.add(u); }
            else if (x < 0.8) { for (int u = 0; u < U; u++) if (contact[u][v]) c.add(u); }
            int u = c.isEmpty() ? r.nextInt(U) : c.get(r.nextInt(c.size()));
            return u == v ? (u + 1) % U : u;
        }
        void deliver(List<Svc.Push> ps) {
            for (Svc.Push p : ps) { if (!subs.get(p.v()).contains(p.u())) stray++; else screen.put(Svc.key(p.v(), p.u()), p.d()); }
        }
        void step() {
            List<int[]> due = later.remove(now);
            if (due != null) for (int[] e : due) { if (e[0] == 1) sendBeat(null, e[1]); else { ev(3, e[1]); losts++; svc.close(now, e[1], true); } }
            if (w.crashEvery() > 0 && r.nextInt(w.crashEvery()) == 0) {
                int g = r.nextInt(4); crashes++; log("# crash gateway " + g + " at " + now);
                for (Dev d : devs) if (d.on && d.sid % 4 == g) { d.on = false; d.reconnectAt = now + 5 + r.nextInt(36); }
            }
            for (Dev d : devs) {
                if (!d.on) { if (d.reconnectAt == now || (d.reconnectAt < 0 && r.nextDouble() < w.connP())) openSession(d); continue; }
                double x = r.nextDouble();
                if (x < w.closeP()) {
                    ev(2, d.sid); closes++; svc.close(now, d.sid, false); d.on = false;
                    if (r.nextDouble() < w.lateBeatP()) later(now + 1 + r.nextInt(3), 1, d.sid);
                } else if (x < w.closeP() + w.dropP()) drop(d);
                else if (now == d.nextBeat) {
                    d.nextBeat = now + 25 + r.nextInt(11);
                    if (r.nextDouble() < w.lossP()) lostBeats++; else sendBeat(d, d.sid);
                }
            }
            for (int u = 0; u < U; u++) {
                if (r.nextInt(15_000) == 0) setPriv(u, r.nextInt(3));
                if (r.nextInt(15_000) == 0) { int v = pickTarget(u); setContact(u, v, !contact[u][v]); }
                if (r.nextInt(40_000) == 0) { int v = pickTarget(u); setBlock(u, v, !blocked[u][v]); }
                if (subs.get(u).size() < 5 && r.nextInt(100) == 0) {
                    int t = pickTarget(u);
                    if (subs.get(u).add(t)) { String d = svc.subscribe(now, u, t); screen.put(Svc.key(u, t), d); log("S+ " + now + " " + u + " " + t + " " + d); }
                }
                for (int t : new ArrayList<>(subs.get(u))) if (r.nextInt(80) == 0) { subs.get(u).remove(t); screen.remove(Svc.key(u, t)); svc.unsubscribe(u, t); log("S- " + now + " " + u + " " + t); }
            }
            List<Svc.Push> ps = new ArrayList<>(); svc.tick(now, ps); deliver(ps);
            for (int q = 0; q < 3; q++) {
                int v = r.nextInt(U), u = pickTarget(v);
                String a = svc.show(now, v, u), e = truth(now, v, u); queries++;
                log("Q " + now + " " + v + " " + u + " " + a);
                if (!a.equals(e)) {
                    statusWrong++;
                    if (e.equals("hidden")) leaks++;
                    if (a.startsWith("seen@") && e.startsWith("seen@")) lastSeenWrong++;
                }
            }
            if (now % 30 == 0) for (int v = 0; v < U; v++) for (int u : subs.get(v)) {
                String s = screen.get(Svc.key(v, u)), e = truth(now, v, u); screenChecks++;
                log("V " + now + " " + v + " " + u + " " + s);
                if (!e.equals(s)) { screensWrong++; if (e.equals("hidden")) leaks++; }
            }
        }
        void run(int seconds) {
            for (int u = 0; u < U; u++) {
                int n = 1 + r.nextInt(w.devMax());
                for (int d = 0; d < n; d++) { Dev x = new Dev(); x.u = u; x.d = d; devs.add(x); }
                double p = r.nextDouble(); setPriv(u, p < 0.5 ? EVERYONE : p < 0.85 ? CONTACTS : NOBODY);
            }
            for (int u = 0; u < U; u++) for (int k = 0; k < 12; k++) {
                int v = r.nextInt(U); if (v == u || contact[u][v]) continue;
                setContact(u, v, true); if (r.nextDouble() < 0.7 && !contact[v][u]) setContact(v, u, true);
            }
            for (now = 0; now < seconds; now++) step();
        }
        int failures() { return statusWrong + lastSeenWrong + leaks + screensWrong + stray; }
        String checks() {
            return String.format("status wrong %,d, last seen wrong %,d, privacy leaks %,d, screens wrong %,d, stray pushes %,d", statusWrong, lastSeenWrong, leaks, screensWrong, stray);
        }
    }

    static final World NORMAL = new World("normal", 11301, 120, 3, 1.0 / 400, 1.0 / 200, 1.0 / 2000, 0.5, 0.5, 0.03, 0, 0.1);
    static final World METRO = new World("metro", 11302, 120, 3, 1.0 / 300, 1.0 / 250, 1.0 / 250, 0.8, 0.7, 0.20, 1800, 0.2);
    static final int SECONDS = 7200;

    static Sim run(World w, int grace, String bug, PrintWriter dump) { Sim m = new Sim(w, grace, bug, dump); m.run(SECONDS); return m; }

    static String fmt(String d) {
        if (!d.startsWith("seen@")) return d;
        int s = Integer.parseInt(d.substring(5));
        return String.format("last seen %d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }
    static String clock(int s) { return String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60); }

    static void demo() {
        Svc s = new Svc(8, 15, "NONE");
        s.contact[4][5] = true; s.contact[6][4] = true;           // 4 saved 5; 6 saved 4 (but 4 did not save 6)
        List<Svc.Push> got = new ArrayList<>(); StringBuilder pushLog = new StringBuilder();
        for (int t = 0; t <= 200; t++) {
            List<String> say = new ArrayList<>();
            switch (t) {
                case 0 -> { s.open(t, 1, 0, 0); s.open(t, 3, 1, 0); s.open(t, 5, 2, 0); s.subscribe(t, 5, 0); }
                case 10 -> s.open(t, 2, 0, 1);
                case 20 -> s.open(t, 4, 1, 0);                    // user 1's phone dropped silently and came back with session 4
                case 30 -> { s.beat(t, 1); s.close(t, 5, false); }
                case 32 -> say.add("late heartbeat for user 2's closed session 5 accepted? " + s.beat(t, 5));
                case 40 -> s.beat(t, 2);
                case 45 -> { s.close(t, 3, true); say.add("late 'lost' report for user 1's old session 3: user 1 is " + fmt(s.show(t, 7, 1)) + " (session 4 still open)"); }
                case 50 -> { s.close(t, 1, false); say.add("user 0's phone closes the app: user 0 is " + fmt(s.show(t, 7, 0)) + " (the laptop is still connected)"); }
                case 70 -> s.beat(t, 2);                          // the laptop's last heartbeat; then its wifi dies silently
                case 100 -> { s.setPriv(3, NOBODY); s.setPriv(4, CONTACTS); }
            }
            if (t == 44) say.add("user 2 at 0:00:44: " + fmt(s.show(t, 7, 2)) + " (closed at 0:00:30; 15 s grace over at 0:00:45)");
            if (t == 45) say.add("user 2 at 0:00:45: " + fmt(s.show(t, 7, 2)) + " (the time of the close)");
            if (t == 159) say.add("user 0 at 0:02:39: " + fmt(s.show(t, 7, 0)) + " (89 s since the laptop's last heartbeat)");
            if (t == 160) say.add("user 0 at 0:02:40: " + fmt(s.show(t, 7, 0)) + " (90 s: the session is dead, the grace period starts)");
            if (t == 175) say.add("user 0 at 0:02:55: " + fmt(s.show(t, 7, 0)) + " (its last heartbeat, not 0:02:40 when the server noticed)");
            if (t == 100) {
                say.add("viewer 3 (who hides their own last seen) asks about user 0: " + fmt(s.show(t, 3, 0)));
                say.add("user 4 shows contacts only: viewer 5 (in 4's contacts) sees " + fmt(s.show(t, 5, 4)) + ", viewer 6 (who saved 4, not the other way) sees " + fmt(s.show(t, 6, 4)));
            }
            got.clear(); s.tick(t, got);
            for (Svc.Push p : got) if (p.v() == 5) pushLog.append(", ").append(fmt(p.d())).append(" at ").append(clock(t));
            for (String x : say) System.out.println("  " + x);
        }
        System.out.println("  pushes to viewer 5, who watches user 0: online at 0:00:00 (on subscribe)" + pushLog);
    }

    public static void main(String[] args) throws IOException {
        System.out.println("== demo (one tick = one second, timeout 90 s, grace 15 s) ==");
        demo();
        PrintWriter dump = args.length > 0 ? new PrintWriter(new BufferedWriter(new FileWriter(args[0]))) : null;
        System.out.println();
        System.out.println("== simulation: 120 users, 1-3 devices each, 2 hours by the second ==");
        for (World w : new World[]{NORMAL, METRO}) {
            for (int grace : new int[]{0, 15}) {
                if (dump != null && grace == 15) dump.println("W " + w.name());
                Sim m = run(w, grace, "NONE", grace == 15 ? dump : null);
                System.out.printf("%-6s grace %2d s: sessions %,d, heartbeats %,d (lost on the way %,d, refused %,d), closes %,d, lost reports %,d, timeouts %,d, gateway crashes %d%n",
                    w.name(), grace, m.opens, m.beats, m.lostBeats, m.rejected, m.closes, m.losts, m.svc.timeouts, m.crashes);
                System.out.printf("                 queries %,d, screen checks %,d: %s -> %s%n", m.queries, m.screenChecks, m.checks(), m.failures() == 0 ? "pass" : "FAIL");
                System.out.printf("                 status changes %,d; snapshots on subscribe %,d; pushes to watchers %,d; pushes if every online contact were told %,d%n", m.svc.changes, m.svc.snapshots, m.svc.pushes, m.svc.allContactPushes);
            }
        }
        if (dump != null) dump.close();
        System.out.println();
        System.out.println("== planted bugs (grace 15 s, both worlds) ==");
        String[] bugs = {"EXPIRY_BY_SWEEPER", "ONE_SESSION_PER_USER", "CLOSE_BY_DEVICE", "BEAT_REVIVES_SESSION", "LAST_SEEN_WHEN_NOTICED", "GRACE_IGNORED",
            "TIMER_NOT_MOVED", "RECIPROCITY_IGNORED", "CONTACTS_WRONG_SIDE", "BLOCK_IGNORED", "PRIVACY_NOT_PUSHED", "UNSUBSCRIBE_IGNORED"};
        int caught = 0;
        for (String b : bugs) {
            int fails = 0; StringBuilder sb = new StringBuilder();
            for (World w : new World[]{NORMAL, METRO}) { Sim m = run(w, 15, b, null); if (m.failures() > 0) fails++; sb.append("\n    ").append(w.name()).append(": ").append(m.checks()); }
            if (fails > 0) caught++;
            System.out.println(b + ": worlds failing " + fails + " of 2" + sb);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== demo (one tick = one second, timeout 90 s, grace 15 s) ==
  late heartbeat for user 2's closed session 5 accepted? false
  user 2 at 0:00:44: online (closed at 0:00:30; 15 s grace over at 0:00:45)
  late 'lost' report for user 1's old session 3: user 1 is online (session 4 still open)
  user 2 at 0:00:45: last seen 0:00:30 (the time of the close)
  user 0's phone closes the app: user 0 is online (the laptop is still connected)
  viewer 3 (who hides their own last seen) asks about user 0: hidden
  user 4 shows contacts only: viewer 5 (in 4's contacts) sees never, viewer 6 (who saved 4, not the other way) sees hidden
  user 0 at 0:02:39: online (89 s since the laptop's last heartbeat)
  user 0 at 0:02:40: online (90 s: the session is dead, the grace period starts)
  user 0 at 0:02:55: last seen 0:01:10 (its last heartbeat, not 0:02:40 when the server noticed)
  pushes to viewer 5, who watches user 0: online at 0:00:00 (on subscribe), last seen 0:01:10 at 0:02:55

== simulation: 120 users, 1-3 devices each, 2 hours by the second ==
normal grace  0 s: sessions 3,380, heartbeats 17,466 (lost on the way 561, refused 4), closes 2,992, lost reports 162, timeouts 143, gateway crashes 0
                 queries 21,600, screen checks 22,268: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 0, stray pushes 0 -> pass
                 status changes 3,785; snapshots on subscribe 8,415; pushes to watchers 1,405; pushes if every online contact were told 37,671
normal grace 15 s: sessions 3,380, heartbeats 17,466 (lost on the way 561, refused 4), closes 2,992, lost reports 162, timeouts 143, gateway crashes 0
                 queries 21,600, screen checks 22,268: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 0, stray pushes 0 -> pass
                 status changes 3,471; snapshots on subscribe 8,415; pushes to watchers 1,280; pushes if every online contact were told 36,517
metro  grace  0 s: sessions 5,780, heartbeats 16,298 (lost on the way 3,893, refused 215), closes 2,678, lost reports 1,863, timeouts 1,241, gateway crashes 3
                 queries 21,600, screen checks 21,469: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 0, stray pushes 0 -> pass
                 status changes 3,842; snapshots on subscribe 8,313; pushes to watchers 1,645; pushes if every online contact were told 42,694
metro  grace 15 s: sessions 5,780, heartbeats 16,298 (lost on the way 3,893, refused 215), closes 2,678, lost reports 1,863, timeouts 1,241, gateway crashes 3
                 queries 21,600, screen checks 21,469: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 0, stray pushes 0 -> pass
                 status changes 3,174; snapshots on subscribe 8,313; pushes to watchers 1,353; pushes if every online contact were told 36,882

== planted bugs (grace 15 s, both worlds) ==
EXPIRY_BY_SWEEPER: worlds failing 2 of 2
    normal: status wrong 8, last seen wrong 8, privacy leaks 0, screens wrong 5, stray pushes 0
    metro: status wrong 184, last seen wrong 91, privacy leaks 0, screens wrong 180, stray pushes 0
ONE_SESSION_PER_USER: worlds failing 2 of 2
    normal: status wrong 216, last seen wrong 37, privacy leaks 0, screens wrong 189, stray pushes 0
    metro: status wrong 209, last seen wrong 39, privacy leaks 0, screens wrong 174, stray pushes 0
CLOSE_BY_DEVICE: worlds failing 2 of 2
    normal: status wrong 18, last seen wrong 0, privacy leaks 0, screens wrong 1, stray pushes 0
    metro: status wrong 110, last seen wrong 11, privacy leaks 0, screens wrong 102, stray pushes 0
BEAT_REVIVES_SESSION: worlds failing 2 of 2
    normal: status wrong 564, last seen wrong 358, privacy leaks 0, screens wrong 583, stray pushes 0
    metro: status wrong 1,037, last seen wrong 541, privacy leaks 0, screens wrong 1,016, stray pushes 0
LAST_SEEN_WHEN_NOTICED: worlds failing 2 of 2
    normal: status wrong 244, last seen wrong 244, privacy leaks 0, screens wrong 301, stray pushes 0
    metro: status wrong 764, last seen wrong 764, privacy leaks 0, screens wrong 775, stray pushes 0
GRACE_IGNORED: worlds failing 2 of 2
    normal: status wrong 323, last seen wrong 0, privacy leaks 0, screens wrong 324, stray pushes 0
    metro: status wrong 354, last seen wrong 0, privacy leaks 0, screens wrong 361, stray pushes 0
TIMER_NOT_MOVED: worlds failing 2 of 2
    normal: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 5, stray pushes 0
    metro: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 4, stray pushes 0
RECIPROCITY_IGNORED: worlds failing 2 of 2
    normal: status wrong 3,377, last seen wrong 0, privacy leaks 6,832, screens wrong 3,455, stray pushes 0
    metro: status wrong 2,613, last seen wrong 0, privacy leaks 5,208, screens wrong 2,595, stray pushes 0
CONTACTS_WRONG_SIDE: worlds failing 2 of 2
    normal: status wrong 868, last seen wrong 0, privacy leaks 1,160, screens wrong 886, stray pushes 0
    metro: status wrong 1,422, last seen wrong 0, privacy leaks 1,900, screens wrong 1,554, stray pushes 0
BLOCK_IGNORED: worlds failing 2 of 2
    normal: status wrong 40, last seen wrong 0, privacy leaks 102, screens wrong 62, stray pushes 0
    metro: status wrong 40, last seen wrong 0, privacy leaks 96, screens wrong 56, stray pushes 0
PRIVACY_NOT_PUSHED: worlds failing 2 of 2
    normal: status wrong 0, last seen wrong 0, privacy leaks 19, screens wrong 28, stray pushes 0
    metro: status wrong 0, last seen wrong 0, privacy leaks 26, screens wrong 32, stray pushes 0
UNSUBSCRIBE_IGNORED: worlds failing 2 of 2
    normal: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 0, stray pushes 29,058
    metro: status wrong 0, last seen wrong 0, privacy leaks 0, screens wrong 0, stray pushes 31,266
12/12 planted bugs caught
```

**Reading the demo:**
- User 2 closed the app at 0:00:30. The late heartbeat at 0:00:32 is refused. The grace period keeps user 2 shown as online until 0:00:44; at 0:00:45 it is "last seen 0:00:30", the time of the close.
- User 1's phone dropped and reconnected as session 4; the gateway's late lost report for the old session 3 at 0:00:45 ends only session 3, and user 1 stays online.
- User 0's phone closed at 0:00:50, but the laptop is connected, so user 0 is still online. The laptop's last heartbeat was at 0:01:10; at 0:02:39 (89 s) it is still alive, at 0:02:40 (90 s) it is dead and the grace period starts, and at 0:02:55 user 0 shows "last seen 0:01:10".
- Viewer 3 hides their own last seen, so they see nothing of user 0. User 4 shows contacts only: user 5, whom 4 saved, sees "never" (user 4 never connected); user 6 saved 4, but 4 did not save 6, so 6 sees nothing.
- Viewer 5, watching user 0 the whole time, got exactly **one** push: "last seen 0:01:10" at 0:02:55. The phone's close, the laptop's death and the start of the grace period changed nothing on screen, so nothing was sent.

**Reading the worlds:**
- **All four correct runs pass every check**: 21,600 queries and 22,268 and 21,469 screen checks per world, with and without the grace period.
- **The metro world is hard:** 5,780 sessions instead of 3,380 for the same people, 3,893 heartbeats lost on the way, 215 refused heartbeats (the server had already given up and the phone had to reconnect), 1,241 timeouts and 3 gateway crashes.
- **The grace period cuts noise where networks are bad:** status changes fell from 3,842 to 3,174 (−17%) in the metro world and from 3,785 to 3,471 (−8%) in the normal one; pushes after changes fell from 1,645 to 1,353 and from 1,405 to 1,280.
- **Watchers, not contacts:** with grace 15 s the service sent 1,280 and 1,353 pushes after changes (plus about 8,400 snapshots when people opened a chat). Telling every online contact about every change would have been 36,517 and 36,882 pushes, about **27 to 29 times more**.

**Reading the planted bugs:**
- `EXPIRY_BY_SWEEPER` (no lazy expiry; a sweeper ends silent sessions every 10 s): online shown up to 10 s too long (8 and 184 wrong answers; many more in the metro world, where silent drops are common).
- `ONE_SESSION_PER_USER`: a new session replaces the person's other sessions, so a phone's close or the old laptop session's refusal makes a connected person offline (216 and 209).
- `CLOSE_BY_DEVICE`: a late lost report ends the device's **new** session (18 and 110 wrong answers).
- `BEAT_REVIVES_SESSION`: a late heartbeat after a close, or after a timeout, brings the session back (564 and 1,037).
- `LAST_SEEN_WHEN_NOTICED`: last seen is the time the server noticed (244 and 764 wrong last-seen times).
- `GRACE_IGNORED`: offline shown at once, even though the service promises 15 s of grace (323 and 354).
- `TIMER_NOT_MOVED`: heartbeats do not move the timer, so a timeout is pushed only if something else looks at that person (5 and 4 wrong screens; section 10).
- `RECIPROCITY_IGNORED`: people who hide their own last seen still see everyone's (6,832 and 5,208 leaks).
- `CONTACTS_WRONG_SIDE`: "contacts only" checked with the **viewer's** address book (1,160 and 1,900 leaks).
- `BLOCK_IGNORED`: 102 and 96 leaks.
- `PRIVACY_NOT_PUSHED`: a privacy change updates answers but not the screens of people already watching (19 and 26 leaks on screens).
- `UNSUBSCRIBE_IGNORED`: closed chats keep getting pushes (29,058 and 31,266 stray pushes). Nobody sees anything wrong, which is why it needs its own check: it is pure waste, and at the scale of section 4 it is most of the traffic.

**The independent Python check (`xcheck.py`)** replays the dumped events of both 15 s runs (sessions with every heartbeat, close and lost report in arrival order, privacy settings, contacts, blocks, watches) and recomputes every answer from scratch:

```python
# Independent check: replay PresenceSim's dumped events (grace 15 s runs) and recompute every answer from scratch.
import sys
TIMEOUT, GRACE = 90, 15

def truth(t, v, u, S):
    if (u, v) in S['blocked'] or S['priv'].get(u) == 2 or S['priv'].get(v) == 2: return 'hidden'
    if S['priv'].get(u) == 1 and (u, v) not in S['contact']: return 'hidden'
    online, last_end, seen = False, None, -1
    for sid in S['by'].get(u, []):
        ev = S['ev'][sid]; b = ev[0][1]; end = act = None
        for kind, x in ev[1:]:
            if x - b >= TIMEOUT: end, act = b + TIMEOUT, b; break
            if kind == 'B': b = x
            else: end, act = x, (x if kind == 'C' else b); break
        if end is None and t - b >= TIMEOUT: end, act = b + TIMEOUT, b
        if end is None: online = True
        else: last_end = end if last_end is None else max(last_end, end); seen = max(seen, act)
    if online or (last_end is not None and t - last_end < GRACE): return 'online'
    return 'never' if seen < 0 else f'seen@{seen}'

worlds = []
for line in open(sys.argv[1]):
    p = line.split()
    if p[0] == 'W':
        S = {'name': p[1], 'priv': {}, 'contact': set(), 'blocked': set(), 'ev': {}, 'by': {}, 'subs': set(), 'q': 0, 'v': 0, 'bad_q': 0, 'bad_v': 0, 'bad_sub': 0}
        worlds.append(S); continue
    if p[0] == '#': continue
    k, t = p[0], int(p[1])
    if k == 'O': sid, u = int(p[2]), int(p[3]); S['ev'][sid] = [('O', t)]; S['by'].setdefault(u, []).append(sid)
    elif k in 'BCX': S['ev'][int(p[2])].append((k, t))
    elif k == 'P': S['priv'][int(p[2])] = int(p[3])
    elif k in 'KL':
        pair, s = (int(p[2]), int(p[3])), S['contact'] if k == 'K' else S['blocked']
        (s.add if p[4] == '1' else s.discard)(pair)
    elif k == 'S+':
        v, u = int(p[2]), int(p[3]); S['subs'].add((v, u))
        S['bad_sub'] += truth(t, v, u, S) != p[4]
    elif k == 'S-': S['subs'].discard((int(p[2]), int(p[3])))
    elif k == 'Q': S['q'] += 1; S['bad_q'] += truth(t, int(p[2]), int(p[3]), S) != p[4]
    elif k == 'V':
        v, u = int(p[2]), int(p[3]); S['v'] += 1
        S['bad_v'] += (v, u) not in S['subs'] or truth(t, v, u, S) != p[4]
for S in worlds:
    print(f"{S['name']}: sessions {len(S['ev']):,}, queries {S['q']:,}, screen checks {S['v']:,}; Python disagrees with Java on: queries {S['bad_q']}, screens {S['bad_v']}, subscribe snapshots {S['bad_sub']}")
```

```text
normal: sessions 3,380, queries 21,600, screen checks 22,268; Python disagrees with Java on: queries 0, screens 0, subscribe snapshots 0
metro: sessions 5,780, queries 21,600, screen checks 21,469; Python disagrees with Java on: queries 0, screens 0, subscribe snapshots 0
```

- Every one of the 43,200 query answers, 43,737 screens and every snapshot equals the Python answer. It agreed on its first run; run with a 14 s grace period it disagreed on 18 and 26 queries, so it can tell.

## 10. Deep dive: timeouts, lazy expiry and timers
- **Lazy expiry makes reads right; timers make pushes right.** A read can always decide on the spot whether a session is dead (`now − last_heartbeat ≥ 90`). But a watcher's screen changes only when the server pushes, and nobody reads when time simply passes. So the server needs a reminder at `last_heartbeat + 90` and at `end + 15`.
- **Move the timer on every heartbeat** (or check, when it fires, whether a newer heartbeat came: the old reminder then finds the person still online and does nothing). Without that (`TIMER_NOT_MOVED`), the only reminder is the one set when the session opened, and a later timeout is never pushed.
- **Why that bug failed only 5 and 4 times:** any **read** of the person (a query from someone else) ends the dead session lazily, and ending a session sets the grace timer, which then pushes the right answer. With 3 queries a second spread over 120 people, each person is asked about roughly every 40 s on average (my arithmetic, not measured), so a stale screen is usually repaired soon, and the screens are checked only every 30 s. In a real system with fewer reads per person the same bug would leave people "online" for hours. The lesson: a check that passes often is not proof; count how often the bug could show at all.
- **Refused heartbeats** are how a phone learns that the server gave up on it (after 90 s with lost heartbeats). The phone reconnects at once with a new session; the person flickers offline only if that took longer than the grace period.
- **Gateway crash:** a million sessions stop at once and time out together 90 s later. Spread the work: timers in a wheel cost the same per session whether they come in a herd or not, and the reconnects should come with random back-off (from memory, the usual advice for reconnect storms).

## 11. Deep dive: finding silent sessions, timed
```java
import java.util.*;

// Finding sessions whose heartbeats stopped: scan every session every second, a priority queue of deadlines, or a timing wheel.
public class PresenceBench {
    static final int N = 200_000, T = 600, TIMEOUT = 90, SLOTS = 128;
    static int[][] beatsAt;                 // beatsAt[t] = sessions whose heartbeat arrives at second t
    static int[] firstBeat;

    static void build() {
        Random r = new Random(11303);
        List<List<Integer>> at = new ArrayList<>();
        for (int t = 0; t < T; t++) at.add(new ArrayList<>());
        firstBeat = new int[N];
        for (int s = 0; s < N; s++) {
            int t = r.nextInt(30); firstBeat[s] = t;
            while (true) { t += 25 + r.nextInt(11); if (t >= T || r.nextInt(100) == 0) break; at.get(t).add(s); }   // 1 in 100 beats: the phone goes silent
        }
        beatsAt = new int[T][];
        for (int t = 0; t < T; t++) beatsAt[t] = at.get(t).stream().mapToInt(Integer::intValue).toArray();
    }
    // each returns {timeouts found, checksum of (session, second found)}
    static long[] scan() {
        int[] last = firstBeat.clone(); boolean[] dead = new boolean[N]; long n = 0, sum = 0;
        for (int t = 0; t < T; t++) {
            for (int s : beatsAt[t]) last[s] = t;
            for (int s = 0; s < N; s++) if (!dead[s] && t - last[s] >= TIMEOUT) { dead[s] = true; n++; sum += (long) s * 31 + t; }
        }
        return new long[]{n, sum};
    }
    static long[] queue() {
        int[] last = firstBeat.clone(); long n = 0, sum = 0;
        PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.comparingLong((long[] a) -> a[0]));
        for (int s = 0; s < N; s++) q.add(new long[]{last[s] + TIMEOUT, s});
        for (int t = 0; t < T; t++) {
            for (int s : beatsAt[t]) { last[s] = t; q.add(new long[]{t + TIMEOUT, s}); }
            while (!q.isEmpty() && q.peek()[0] <= t) {
                long[] e = q.poll(); int s = (int) e[1];
                if (last[s] + TIMEOUT == e[0]) { n++; sum += (long) s * 31 + t; }     // otherwise a newer heartbeat moved the deadline
            }
        }
        return new long[]{n, sum};
    }
    static long[] wheel() {
        int[] last = firstBeat.clone(); long n = 0, sum = 0;
        int[][] slot = new int[SLOTS][16]; int[] size = new int[SLOTS];
        for (int s = 0; s < N; s++) { int k = (last[s] + TIMEOUT) % SLOTS; if (size[k] == slot[k].length) slot[k] = Arrays.copyOf(slot[k], size[k] * 2); slot[k][size[k]++] = s; }
        for (int t = 0; t < T; t++) {
            for (int s : beatsAt[t]) {
                last[s] = t; int k = (t + TIMEOUT) % SLOTS;
                if (size[k] == slot[k].length) slot[k] = Arrays.copyOf(slot[k], size[k] * 2);
                slot[k][size[k]++] = s;
            }
            int k = t % SLOTS;
            for (int i = 0; i < size[k]; i++) { int s = slot[k][i]; if (last[s] + TIMEOUT == t) { n++; sum += (long) s * 31 + t; } }
            size[k] = 0;
        }
        return new long[]{n, sum};
    }
    public static void main(String[] args) {
        build();
        long beats = 0; for (int[] b : beatsAt) beats += b.length;
        String[] names = {"scan every session every second", "priority queue of deadlines", "timing wheel, 128 one-second slots"};
        double[][] ms = new double[3][7]; long[][] res = new long[3][];
        for (int round = 0; round < 7; round++)
            for (int k = 0; k < 3; k++) {
                long t0 = System.nanoTime();
                res[k] = k == 0 ? scan() : k == 1 ? queue() : wheel();
                ms[k][round] = (System.nanoTime() - t0) / 1e6;
            }
        System.out.printf("%,d sessions, %,d s, %,d heartbeats, timeout %d s%n", N, T, beats, TIMEOUT);
        for (int k = 0; k < 3; k++) {
            double[] m = Arrays.copyOfRange(ms[k], 2, 7); Arrays.sort(m);
            System.out.printf("%-36s %,6.1f ms (median of rounds 3-7), %,d timeouts%n", names[k] + ":", m[2], res[k][0]);
        }
        System.out.println("same timeouts at the same seconds all three ways: " + (Arrays.equals(res[0], res[1]) && Arrays.equals(res[1], res[2])));
    }
}
```

Real output (JDK 21):

```text
200,000 sessions, 600 s, 3,440,015 heartbeats, timeout 90 s
scan every session every second:      209.8 ms (median of rounds 3-7), 31,637 timeouts
priority queue of deadlines:          911.1 ms (median of rounds 3-7), 31,637 timeouts
timing wheel, 128 one-second slots:    19.9 ms (median of rounds 3-7), 31,637 timeouts
same timeouts at the same seconds all three ways: true
```

Ranges over 7 runs (each the median of rounds 3–7):

| Way | ms for 600 simulated seconds | work |
|---|---|---|
| scan every session every second | 208.7–214.7 | 200,000 checks a second, beats or not |
| priority queue of deadlines | 742.8–911.1 | one `log n` insert per heartbeat (3.4 million), plus an object each |
| timing wheel, 128 one-second slots | 15.2–20.2 | one array append per heartbeat, one slot read per second |

- **All three find the same 31,637 timeouts at the same seconds.**
- **The timing wheel is about 10 to 14 times faster than scanning and 39 to 50 times faster than the priority queue.** A heartbeat just appends the session to the slot `(t + 90) mod 128`; each second the service reads one slot and keeps only the sessions whose deadline is still exactly now (a newer heartbeat has added them to a later slot).
- **The priority queue was the slowest** here, slower even than scanning: it pays a `log n` insert and a new `long[]` for every one of 3.4 million heartbeats, while the scan pays a simple loop. That is a property of this mix (many heartbeats, a short timeout); with fewer events and many more idle sessions the order changes.
- **The wheel needs the timeout to be shorter than the wheel** (90 < 128 slots). Longer deadlines need a bigger wheel or wheels of wheels (hierarchical timing wheels, as in Kafka's purgatory or Netty's `HashedWheelTimer`, from memory).

## 12. Deep dive: who gets told
- **Pull only** (ask when the screen opens, never push): cheap, but an open chat shows a stale "online" forever. Fine for a contact list that refreshes when you open it.
- **Push to every online contact:** simple, and 27 to 29 times the traffic in the simulation (30 times in the estimates), most of it to people who are not looking. Big apps with large contact lists avoid it (from memory, Facebook's chat moved to subscriptions for this reason).
- **Push to watchers** (today's design): a WATCH when a chat or profile opens, an UNWATCH when it closes, a snapshot on WATCH, then only changes. The gateway removes all watches of a connection when it dies, so stray pushes cannot pile up.
- **Very popular people:** a celebrity with 100,000 watchers turns one change into 100,000 pushes. Batch them through the gateways (one message per gateway, fanned out locally), or show coarse presence ("active today") for accounts with huge audiences.
- **The grace period** sits in front of all of this: it removed 17% of the changes in the metro world for the price of 15 s of delay on a real departure.

## 13. Failures
- **A gateway crashes:** its sessions go silent; they time out 90 s after their last heartbeat; last seen is the last heartbeat, which is right. The devices reconnect to other gateways with random back-off.
- **A presence server crashes:** sessions are memory only. The replacement starts empty; within 30 s every connected device has sent a heartbeat, and the gateways can resend their open sessions at once. During those seconds, show the stored last seen rather than "offline now". Last seen itself is on disk, written at every session end.
- **The last-seen store is slow:** buffer the writes (they are tiny and only the newest per user matters) and keep the newest value in memory until it is written.
- **Events out of order:** one session's events all pass through one gateway and arrive in order; different sessions are independent by design, which is why everything is keyed by session id.
- **Clock skew:** only the presence server's clock stamps events. Device clocks are ignored.
- **A region is cut off:** people in it look offline from outside after the timeout; their last seen is the last heartbeat that crossed. That is the honest answer.

## 14. Java built-ins used today, explained
- **`PriorityQueue<int[]>` with a comparator:** the service's timers, smallest time first. `peek()` looks at the soonest without removing it; `poll()` removes it. Stale entries are allowed and simply find nothing to do.
- **`TreeSet<Integer>` and `TreeSet<Long>`:** watcher sets and dirty sets, kept sorted so the pushes come out in the same order on every run (a `HashSet` would also be repeatable in practice, but its order says nothing about the data).
- **`HashMap<Long, String>` with a packed key** `v * 100,000 + u`: one map for "what did I last push to viewer v about u", without a pair class.
- **Iterating over a copy** (`new ArrayList<>(open.get(u))`) while ending sessions, because `end` removes from the list being looped over; removing from the list in a for-each loop would throw `ConcurrentModificationException`.
- **`record Push(int v, int u, String d)`:** a small immutable value with `equals`, `hashCode` and accessors for free.
- **`switch` with arrows** (`case 0 -> { ... }`) in the demo: no fall-through, so no `break` needed.
- **`Random(seed)`:** the same seed gives the same world on every run; that is what makes the md5s repeat.
- **`System.nanoTime()`** in the bench: for measuring intervals, not the time of day.

## 15. Common mistakes
1. **One status per user** instead of one session per device: the phone's close hides the laptop.
2. **Ending sessions by device id**: a late lost report kills the new connection.
3. **Last seen = when the server noticed**, off by the timeout or more.
4. **Trusting a sweeper** to make reads correct: online shown up to one sweep too long.
5. **Accepting heartbeats on dead sessions**: closed apps come back to life.
6. **No grace period** on mobile: watchers' screens blink with every tunnel.
7. **Timers that do not follow heartbeats**: a timeout is never pushed.
8. **"Contacts only" checked on the wrong side**: strangers who saved you can see you.
9. **Forgetting reciprocity or blocks** on one of the paths (the answer, the snapshot, or the push).
10. **Not pushing privacy changes** to current watchers: their screens keep showing what they may no longer see.
11. **Never unwatching**: pushes to closed chats, the biggest waste at scale.
12. **Pushing to all contacts**: 30 times the traffic for the same screens.

## 16. Every-corner checklist
- [ ] Session ids are new per connection; every event names one.
- [ ] Alive = open and `now − last heartbeat < 90`; dead is final; late heartbeats refused; the device reconnects.
- [ ] Online = any alive session; shown online through a 15 s grace after the last end.
- [ ] Last seen = newest close time or last heartbeat; never a detection time.
- [ ] Late lost reports end only their own session; lost reports for dead sessions do nothing.
- [ ] Reads expire lazily; timers at `last heartbeat + 90` and `end + 15` drive pushes.
- [ ] Hidden if blocked, nobody, viewer's own nobody, or contacts-only without the viewer in the target's contacts; the same check on reads, snapshots and pushes.
- [ ] Privacy, contact and block changes re-push to current watchers.
- [ ] Watch gives a snapshot; unwatch (and a dead connection) stops pushes.
- [ ] Only changes are pushed; nothing is pushed when the shown answer is the same.
- [ ] Last seen written to disk at every end; sessions rebuilt from heartbeats after a crash.
- [ ] Reconnect storms spread with random back-off.

## 17. Interview questions with answers
1. **How do you know a user went offline?** Either they told you (a clean close) or they stopped talking: no heartbeat for 90 s. You cannot rely on the TCP connection noticing; a phone in a tunnel just goes silent.
2. **Why heartbeats every 30 s and a 90 s timeout?** Three missed beats before you give up: one lost heartbeat does not make anyone offline. Shorter means faster detection and more traffic (18.7 million a second already).
3. **A person has a phone and a laptop. When are they online?** When any session is alive. Keep one record per session, not per person.
4. **What do you show as last seen?** The last time they did something: the close, or the last heartbeat. Not the moment the timeout fired.
5. **How do you stop the green dot from blinking on a bad network?** A grace period: show online until the last session has been gone for 15 s. In the simulation it removed 17% of the changes on the metro.
6. **How do you avoid sending presence to millions?** Push only to watchers (people with that chat open), only when the shown answer changes; snapshot on watch. 27 to 29 times fewer pushes than telling all online contacts in the simulation.
7. **How do you find silent sessions among 5 million?** A timing wheel: each heartbeat appends the session to the slot of its deadline; each second you read one slot. 10 to 14 times faster than scanning in section 11.
8. **How does "contacts only" work?** The target's address book decides: you see me if **I** saved you.
9. **What is reciprocity?** If you hide your last seen, you cannot see anyone else's. It is checked on every answer.
10. **The presence server crashes. What now?** Sessions come back with the next heartbeats (within 30 s); last seen is on disk; meanwhile show the stored last seen.

## 18. Scenario-based questions
1. **"People complain they look online after closing the app."** Check whether the close reached the server (a clean close) and whether late heartbeats are refused; if only timeouts end sessions, they look online for 90 s plus grace.
2. **"Last seen is always a minute and a half after the real time."** It is the timeout's detection time; store the last heartbeat instead.
3. **"My laptop is open but my mother sees me offline when I close the app on my phone."** Status is kept per user or per device instead of per session.
4. **"A stranger can see my last seen even though I chose contacts only."** The check uses the viewer's contacts; use the target's.
5. **"After a gateway crash, a million people went offline in the same second, and then the presence service fell over."** Herd timeouts and reconnects: a timing wheel, batched pushes, random reconnect back-off.
6. **"Presence traffic is half of all our traffic."** Pushes to all contacts or to closed chats; switch to watch/unwatch with snapshots, and count stray pushes.

## 19. Practice tasks and quick revision
**Practice:** [day-113-practice-problems.md](day-113-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: when a session is alive, a person's status from many sessions with the grace period, last seen from session ends, the privacy rule, pushes only on change to watchers, and a timing wheel against a scan.

**Tasks:**
1. Add an "away" state: connected, but no user action for 10 minutes (Slack shows a hollow dot for this, from memory), with its own timer.
2. Add a typing indicator: shown for 5 s after the last keystroke event, only to the one person in that chat.
3. Add WhatsApp's separate "who can see when I'm online" setting (from memory, "same as last seen" or "everyone") and check both rules.
4. Make the gateways resend their open sessions after a presence-server crash, and measure how long screens are wrong.
5. Add random back-off to reconnects after a gateway crash and plot reconnects per second.

**Quick revision:**
- One session per connection; alive while heartbeats come; dead 90 s after the last one, for good.
- Online = any alive session, plus 15 s of grace.
- Last seen = the last activity, never the detection time.
- Hidden: block, nobody, my own nobody, or "contacts" without me in **their** contacts.
- Lazy expiry for reads, timers for pushes; push to watchers, only on change.
