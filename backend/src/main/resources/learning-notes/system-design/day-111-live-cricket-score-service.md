# System Design Day 111: A Live Cricket Score Service, like Cricbuzz, ESPNcricinfo or the score strip in JioHotstar (give every ball a **sequence number** in one log per match, **push** small deltas to 30 million phones, let each app apply them **in order, once**, repair gaps from a **snapshot** cached on a CDN, survive lossy stadium networks, reconnect storms and scorer corrections, and never show a score that **goes backwards**)

**Goal:**
- Design the system end to end: a **scorer console** that sends ball-by-ball events, one **match owner** that numbers them and writes them to a **log**, a **snapshot** of the scorecard that a **CDN** caches for a few seconds, **push servers** that hold millions of open connections and fan each delta out, **heartbeats** so an app knows when it missed something, and the **app logic** that applies, buffers, ignores and repairs.
- Understand the core idea: the score is a **fold** (a running total) over a numbered list of events. If every app applies event n+1 only after event n, never applies the same number twice, and replaces its state only with a **newer** snapshot, every app shows a score that really existed, and all of them end on the same final score.
- Know the trade-off between **polling** a CDN (simple, but every fan asks every few seconds) and **push** (tiny messages, but millions of connections), and why big apps do both: push for speed, the CDN snapshot for repair.
- Know the numbers: 30 million fans polling every 5 s is **6 million requests a second** at the edge but only **2,000 a second** at the origin; push needs about **150 servers** and sends **4.5 GB in the second after a ball**; and heartbeats can cost **more messages than the balls themselves**.
- Ready for: "Design Cricbuzz", "Design a live sports score app", "Push or poll?", "How do clients detect missed updates?", "How do you handle 30 million users at the last over?", "What happens when the scorer corrects a ball?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real score service was involved:
  - The sizes and rates in the estimates are my assumptions (30 million fans at once, 200 CDN sites, 200,000 connections per server); I didn't check any of them on the box.
  - The matches, the network's losses and delays, and the times apps go offline come from seeds.
  - What I say about how Cricbuzz, ESPNcricinfo, JioHotstar, CDNs, WebSockets and Server-Sent Events behave in practice is from memory, not checked on the box. The code is my model, not theirs.
- `ScoreEstimates` and `ScoreSim` print the same output every run: the same md5 on 6 runs (`d3b57220` and `ebedd650`), and the pasted outputs are a 7th run.
- `ScoreBench` times fan-out encoding and applying a delta. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`ScoreSim`), with its checks:** one T20 match (two innings of up to 120 legal balls, with wides, no-balls, wickets and scorer **corrections**), 300 apps, one tick ≈ one second. Every delta for every app is dropped, delayed by 1–5 ticks, or duplicated, at random; apps go offline for 5–30 ticks at random; and the match owner **fails over** to a standby half-way through. Two worlds:
  1. **Normal:** 2% of deltas lost, 1% duplicated, 3% delayed, rare disconnects.
  2. **Stadium** (a crowded mobile network): 15% lost, 5% duplicated, 15% delayed, disconnects 15 times as often.
  - Each world ran with **push + repair** (deltas, heartbeats, snapshots from the CDN when behind) and with **poll only** (every app asks the CDN every 6 ticks).
  - **The checks, on every app at every tick:** the score on screen must equal the true score after exactly the events the app claims to have (**wrong score shown**); an app's version must never go down (**went backwards**); at the end, after 80 quiet ticks, every app must show the final score (**not converged**); and the log must hold every event the scorer sent (**events lost**).
  - **An independent check:** `xcheck.py` re-runs the four correct runs in Python from the dumped fates and offline times, with its own app logic, and must produce exactly the same version, score, request, applied and ignored counts for every app, and the same totals (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - In the first run the heartbeat said "latest is #n" including the event published **in the same tick**, whose delta can only arrive one tick later. Apps therefore looked "behind" all the time and asked for snapshots they didn't need (5,373 CDN requests in the normal world). I made the heartbeat carry the latest number published **before** the current tick; requests in the normal world fell to 2,514 and every check still passed.
  - In the first run `ACCEPT_OLDER_SNAPSHOT` was **not caught**: with a CDN TTL of 2 ticks a snapshot was almost never older than what an app already had. A real CDN TTL is a few seconds, so I raised the TTL to 5 ticks; then the bug made apps go backwards (1 time in the normal world, 48 in the stadium).
  - `SEND_BEFORE_LOG` was first caught in only one world. In the stadium match the event lost at failover was a `B 4` and the next event, which took its number, was also a `B 4`, so every app's score happened to be right; the match had silently lost four runs. No app-side check can see that, so I added the publisher-side check **events lost** (the scorer's count against the log's). Now both failover bugs fail in both worlds.
  - `xcheck.py` agreed with the Java program on its first run.

**What you'll be able to do after this:**
- Design a live update service where every client shows a correct, never-backwards view, whatever the network does.
- Explain sequence numbers, deltas, snapshots, heartbeats and gap repair, and test them.
- Size push against poll, and explain how a CDN shields the origin during a reconnect storm.

---

## 1. The problem
India need 12 off the last over. Thirty million people have Cricbuzz open, some on home Wi-Fi, some in the stadium on a mobile network that is barely working. A ball is bowled: "FOUR!" Everyone wants to see 187/4 within a second or two. Then the umpire signals a no-ball, then the scorer **corrects** the previous ball from 2 runs to 3. Some phones lose messages, some get them twice, some get them in the wrong order, and some go into a tunnel for 20 seconds. The service must make sure that **no phone ever shows a score that never happened** (like 190/4 when it was 187/4), that a phone's score **never goes back** (from 187/4 to 183/4), and that after the noise **everyone shows the same final score**.

## 2. Key definitions
- **Event:** one thing the scorer records: a ball with runs, a wicket, a wide, a no-ball, a correction, the innings break.
- **Sequence number (seq):** the event's position in the match's log: #1, #2, #3 … Given by one owner, with no gaps and no repeats.
- **Log:** the ordered list of all events of a match, stored durably before anyone is told. The truth.
- **Fold:** computing a result by applying events one by one to a starting value (like adding up a bill line by line). The score is a fold over the log.
- **Delta:** a small message with one event and its seq: "#57: B 4".
- **Snapshot:** the whole current scorecard with its **version** (the seq of the last event included): "v57: 187/4 (17.3)".
- **Heartbeat:** a tiny periodic message "the latest is #57", so an app that missed the last delta knows it is behind even when nothing new happens.
- **Gap:** an app has #55 and receives #57; #56 is missing.
- **Buffer:** where an app keeps deltas that arrived early (#57 while waiting for #56).
- **Idempotent apply:** applying the same delta twice has the same effect as once. Here: "ignore any seq I already have".
- **CDN (Content Delivery Network):** caching servers in many cities (**PoPs**, points of presence) that answer requests near the user. The **origin** is our own server behind them.
- **TTL (time to live):** how long a cached copy may be served before it must be fetched again.
- **Request collapsing:** when many requests for the same expired item arrive at a cache together, it sends **one** request to the origin and answers all of them with it.
- **Fan-out:** sending one message to many receivers.
- **WebSocket / SSE / long polling:** ways for a server to push to a browser or app over an open connection. WebSocket is two-way; SSE (Server-Sent Events) is one-way server → client over HTTP; long polling is a request the server holds open until there is news.
- **Failover:** a standby takes over when the owner dies.
- **Reconnect storm:** many clients reconnecting at the same moment (a network blip, a server restart) and all asking for a snapshot.

## 3. Step 1: requirements
**Functional:**
- Scorers enter events ball by ball; corrections are allowed at any time.
- Fans see the live score, the last few balls and commentary, updated within about **1–2 seconds** of the scorer's entry.
- A fan who opens the app (or comes back from a tunnel) sees the current score at once.
- Several matches at once; most fans follow one or two.

**Non-functional:**
- **Correctness of what's shown:** every screen shows a score that existed (no mixes of two states, no double-counted balls), never goes backwards, and converges to the true score.
- **Huge, spiky read load:** tens of millions of fans; the last over of a big match is the peak. Reads outnumber writes by about a billion to one.
- **Tolerant of bad networks:** loss, duplication, reordering, disconnects.
- **Writes are tiny but precious:** one event every ~48 seconds per match; losing one is unacceptable.
- **Cheap:** don't send a 2 KB scorecard every 5 seconds to everyone if 150 bytes per ball will do.

**Out of scope today:** video, betting odds, user comments (Day 39 covers live comments), the scorer UI itself.

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for a live cricket score service on the night of a big match. Every input is an assumption.
public class ScoreEstimates {
    public static void main(String[] args) {
        long fans = 30_000_000L;           // apps and web pages following the score at the same moment (assumption)
        double pollEvery = 5;              // seconds between polls when apps poll
        int pops = 200, nodesPerPop = 10;  // CDN points of presence and cache servers in each (assumption)
        double cdnTtl = 1;                 // seconds a snapshot stays in a CDN cache
        int snapshotBytes = 2_000, deltaBytes = 150, hbBytes = 20;
        double eventsPerInnings = 130, inningsSeconds = 6_300;   // about 130 scorer events per innings, 1 h 45 min each
        double secPerEvent = inningsSeconds / eventsPerInnings;
        long perServer = 200_000;          // open connections one push server holds (assumption: about 20 KB each)
        double hbEvery = 10;               // seconds between heartbeats

        System.out.printf("one scorer event every %.1f s; the write side is %.3f events/s per match%n", secPerEvent, 1 / secPerEvent);
        double poll = fans / pollEvery;
        System.out.printf("polling every %.0f s: %,.0f requests/s at the CDN edge, %,.0f MB/s (%.0f Gbit/s) of snapshots%n", pollEvery, poll, poll * snapshotBytes / 1e6, poll * snapshotBytes * 8 / 1e9);
        double origin = pops * nodesPerPop / cdnTtl;
        System.out.printf("with a %.0f s TTL and one fetch per cache server: %,.0f origin requests/s (%.4f%% of the edge), whatever the number of fans%n", cdnTtl, origin, origin / poll * 100);
        System.out.printf("push: %,d connections / %,d per server = %,d push servers%n", fans, perServer, (fans + perServer - 1) / perServer);
        double burst = fans;               // every fan gets the delta within about a second of the ball
        System.out.printf("push, one delta to everyone: %,.0f messages = %,.0f MB per event; sent within 1 s that is %,.0f messages/s per server%n", burst, burst * deltaBytes / 1e6, burst / ((fans + perServer - 1) / perServer));
        System.out.printf("push average: %,.0f messages/s, %.0f MB/s%n", fans / secPerEvent, fans / secPerEvent * deltaBytes / 1e6);
        System.out.printf("heartbeats every %.0f s: %,.0f messages/s, %.1f times the average delta rate%n", hbEvery, fans / hbEvery, (fans / hbEvery) / (fans / secPerEvent));
        System.out.printf("bytes per fan per innings: polling %,.0f KB, push %,.0f KB (deltas %,.0f + heartbeats %,.0f)%n",
            inningsSeconds / pollEvery * snapshotBytes / 1e3, (eventsPerInnings * deltaBytes + inningsSeconds / hbEvery * hbBytes) / 1e3, eventsPerInnings * deltaBytes / 1e3, inningsSeconds / hbEvery * hbBytes / 1e3);
        long reconnect = fans / 10;        // a mobile network blip drops 10% of connections at once (assumption)
        System.out.printf("a blip that drops %,d connections: %,d snapshot requests in a few seconds, about %,.0f origin requests/s with the CDN in front%n", reconnect, reconnect, origin);
        System.out.printf("the match log: %.0f events x 2 innings x 200 bytes = %.0f KB per match%n", eventsPerInnings, eventsPerInnings * 2 * 200 / 1e3);
    }
}
```

Real output (JDK 21):

```text
one scorer event every 48.5 s; the write side is 0.021 events/s per match
polling every 5 s: 6,000,000 requests/s at the CDN edge, 12,000 MB/s (96 Gbit/s) of snapshots
with a 1 s TTL and one fetch per cache server: 2,000 origin requests/s (0.0333% of the edge), whatever the number of fans
push: 30,000,000 connections / 200,000 per server = 150 push servers
push, one delta to everyone: 30,000,000 messages = 4,500 MB per event; sent within 1 s that is 200,000 messages/s per server
push average: 619,048 messages/s, 93 MB/s
heartbeats every 10 s: 3,000,000 messages/s, 4.8 times the average delta rate
bytes per fan per innings: polling 2,520 KB, push 32 KB (deltas 20 + heartbeats 13)
a blip that drops 3,000,000 connections: 3,000,000 snapshot requests in a few seconds, about 2,000 origin requests/s with the CDN in front
the match log: 130 events x 2 innings x 200 bytes = 52 KB per match
```

- **The write side is nothing:** one event per match every 48 seconds. One small server could own every match in the world. The whole log of a match is about 52 KB.
- **Polling is simple but loud:** 30 million fans asking every 5 s is **6,000,000 requests a second** and **96 Gbit/s** of 2 KB snapshots at the edge. A CDN can take that (it's what CDNs are for), and the origin sees only one request per cache server per TTL: **2,000 a second**, no matter how many fans.
- **Push is quiet on average but bursty:** each ball sends one 150-byte message to each of 30 million connections, **4.5 GB in about a second**, then silence for 48 seconds. That's **150 servers** holding 200,000 connections each.
- **Heartbeats are not free:** one every 10 s is **3 million messages a second, 4.8 times the average delta rate**. Make them tiny, piggyback them on deltas, or rely on the connection's own ping.
- **Per fan per innings:** polling downloads 2.5 MB; push about 32 KB. On a slow mobile plan this matters.
- **Reconnect storms** are the dangerous moment: 3 million apps asking for a snapshot within seconds. With the snapshot on a CDN with request collapsing, the origin still sees about 2,000 a second.

## 5. Step 3: the API
```text
Scorer (authenticated, idempotent by event id):
  POST /matches/{id}/events      {eventId, type, runs, extra, correctsSeq?}   -> {seq}
Fans:
  GET  /matches/{id}/snapshot                -> {version, score, lastBalls[], commentary[]}   (CDN-cached, TTL 1-5 s)
  WS   /live?matches=IND-PAK,AUS-ENG         <- {match, seq, event, scoreAfter}               (deltas)
                                             <- {match, latest}                               (heartbeat)
  GET  /matches/{id}/events?after=55         -> [#56, #57]   (optional: fill a small gap without a whole snapshot)
```
- The scorer's `eventId` makes a retried POST safe (the owner returns the same seq).
- Deltas carry `scoreAfter` as well as the event, so an app can sanity-check its own fold (a cheap extra guard; my simulation doesn't use it).
- Snapshots carry their **version**. Without it an app can't know whether a snapshot is newer than what it has.

## 6. Step 4: the data model
| Store | Key | Value | Notes |
|---|---|---|---|
| Match log | (matchId, seq) | event, eventId, time | Append-only, replicated before acknowledging; the truth |
| Event ids | (matchId, eventId) | seq | Makes scorer retries idempotent |
| Snapshot | matchId | version, scorecard JSON | Recomputed after every event; served through the CDN |
| Connection registry | push server | matchIds it has fans for | So the fan-out goes only to servers with interested fans |
| App state (on the phone) | matchId | version, score, buffer of early deltas | Lives in the app; rebuilt from a snapshot at any time |

## 7. Step 5: the high-level design
```text
 scorer console ──POST event──▶ match owner (one per match; standby replays the log)
                                    │ 1. append to the replicated log (seq n)
                                    │ 2. update the snapshot (version n)
                                    ▼
                               pub/sub topic "match.IND-PAK"
                                    │ (one copy per push server)
              ┌─────────────────────┼─────────────────────┐
              ▼                     ▼                     ▼
         push server 1        push server 2   ...   push server 150     (200k WebSockets each; heartbeats)
              │                     │                     │
            apps ◀──── deltas, heartbeats ───────────────┘
              │
              └──GET snapshot──▶ CDN (200 sites, TTL 1-5 s, request collapsing) ──▶ origin snapshot service
```
1. **The scorer's event** goes to the match owner, which gives it the next seq, appends it to the replicated log, and only then updates the snapshot and publishes it.
2. **Pub/sub** gives one copy to each push server that has fans of the match (not one per fan).
3. **Each push server** encodes the delta once and writes it to every interested connection. It also sends heartbeats.
4. **The app** applies deltas in order, ignores repeats, buffers early ones, and asks for a snapshot through the CDN when it has been behind for a few seconds or has just reconnected.
5. **Polling clients** (old apps, web widgets, smart TVs) just fetch the snapshot every few seconds through the CDN.

## 8. Deep dive: the app's rules (apply in order, once, never backwards)
- **Apply only the next number:** if `seq == last + 1`, apply it and then apply any buffered `last + 1` again and again. If `seq <= last`, ignore it (a duplicate). If `seq > last + 1`, keep it in the buffer.
  - Applying duplicates (`APPLY_DUPLICATES`) double-counted balls: **wrong score** on **94,754 app-ticks** in the normal world.
  - Applying early deltas straight away (`APPLY_GAPS`) skipped the missing ball: **124,312 app-ticks** wrong.
- **Know when you're behind:** a missing last delta leaves the buffer empty, so only the **heartbeat** shows the gap. An app that ignored heartbeats (`NO_HEARTBEAT_CHECK`) still followed the match while later deltas kept arriving, but **11 apps (normal) and 28 (stadium) never showed the final score**: the last event they missed had nothing after it.
- **Repair with a snapshot, but only a newer one:** behind for 3 ticks → ask the CDN. Take the snapshot only if `version > last`, set `last = version`, throw away buffered deltas up to it, and drain the rest.
  - Accepting an older snapshot (`ACCEPT_OLDER_SNAPSHOT`) made the score **go backwards** (1 time in the normal world, 48 in the stadium): the CDN's copy can be up to a TTL old, older than the deltas the app already applied.
  - Taking the snapshot's score but keeping the old version (`SNAPSHOT_KEEPS_OLD_SEQ`) made the app apply the next deltas on top of a score that already contained them: wrong on **189,059 app-ticks**.
- **Back online → snapshot at once:** whatever arrived while offline is gone.
- **The app's fold must match the scorer's rules:** counting a no-ball as a legal ball (`NOBALL_IS_LEGAL`) or a correction as a new ball (`CORRECTION_AS_NEW_BALL`) showed wrong overs or runs on every app (95,222 and 102,559 app-ticks in the normal world). A snapshot **hides** such a bug for a while, because it replaces the wrong state with the server's correct one (in the stadium, where apps fetch snapshots often, only 7 and 15 apps were still wrong at the end). That's why my checks look at **every tick**, not just at the end.

## 9. The simulation: two networks, push against poll
> **In one line:** a seven-event demo with a trace first, then two worlds with every check on every app at every tick, push against poll, an independent Python re-run, and 10 planted bugs.
>
> **Picture:** 300 people in a stadium, each with a scoreboard notebook, and an inspector who after every second compares every notebook with the official scorebook.

```java
import java.util.*;
import java.io.*;

// A live cricket score service, the way an app like Cricbuzz can push ball-by-ball updates (my model, not any company's code).
// The scorer's events get sequence numbers in one log per match. The server pushes each event as a small delta with its number;
// a heartbeat says "the latest is #n". An app applies delta n+1 only after n, ignores numbers it has seen, keeps early ones in a
// buffer, and when it stays behind it fetches a snapshot (score + version) from a CDN that caches it for a short TTL.
public class ScoreSim {
    static String BUG = "";                                   // the planted bug for this run, "" when correct
    static boolean bug(String b) { return BUG.equals(b); }
    static final int G = 3, TTL = 5, POLL = 6, QUIET = 80;    // gap patience (ticks), CDN TTL (ticks), poll period, quiet ticks at the end

    // B a: legal ball, a runs. O: wicket (legal ball). W a: wide, 1 + a runs. N a: no-ball, 1 + a runs.
    // C k d: the scorer corrects ball #k by d runs. I: innings break (the target becomes the first innings + 1).
    record Ev(char type, int a, int d) {
        public String toString() { return type == 'C' ? "C " + a + " " + d : type == 'O' || type == 'I' ? "" + type : type + " " + a; }
    }
    record Score(int inn, int runs, int wkts, int balls, int target) {
        String show() { return runs + "/" + wkts + " (" + balls / 6 + "." + balls % 6 + ")" + (inn == 2 ? " chasing " + target : ""); }
    }
    static final Score START = new Score(1, 0, 0, 0, 0);

    // the app's code: apply one event to the score on screen
    static Score apply(Score s, Ev e) {
        return switch (e.type()) {
            case 'B' -> new Score(s.inn(), s.runs() + e.a(), s.wkts(), s.balls() + 1, s.target());
            case 'O' -> new Score(s.inn(), s.runs(), s.wkts() + 1, s.balls() + 1, s.target());
            case 'W' -> new Score(s.inn(), s.runs() + 1 + e.a(), s.wkts(), s.balls(), s.target());
            case 'N' -> new Score(s.inn(), s.runs() + 1 + e.a(), s.wkts(), s.balls() + (bug("NOBALL_IS_LEGAL") ? 1 : 0), s.target());
            case 'C' -> bug("CORRECTION_AS_NEW_BALL") ? new Score(s.inn(), s.runs() + e.d(), s.wkts(), s.balls() + 1, s.target())
                                                      : new Score(s.inn(), s.runs() + e.d(), s.wkts(), s.balls(), s.target());
            case 'I' -> new Score(2, 0, 0, 0, s.runs() + 1);
            default -> throw new IllegalArgumentException("event " + e);
        };
    }

    // the checker's truth: written separately with plain counters, rebuilt from the log when the log changes
    static List<Score> truth(List<Ev> log) {
        List<Score> at = new ArrayList<>(); int inn = 1, runs = 0, wk = 0, balls = 0, target = 0; at.add(START);
        for (Ev e : log) {
            char t = e.type();
            if (t == 'I') { inn = 2; target = runs + 1; runs = 0; wk = 0; balls = 0; }
            else {
                if (t == 'B' || t == 'W' || t == 'N') runs += e.a();
                if (t == 'W' || t == 'N') runs += 1;
                if (t == 'C') runs += e.d();
                if (t == 'B' || t == 'O') balls++;
                if (t == 'O') wk++;
            }
            at.add(new Score(inn, runs, wk, balls, target));
        }
        return at;
    }

    record Sched(int tick, Ev ev) {}
    // a T20 match: up to 120 legal balls or 10 wickets per innings; the chase stops when the target is reached
    static List<Sched> match(long seed) {
        Random r = new Random(seed); List<Sched> out = new ArrayList<>(); int t = 3; int target = 0;
        for (int inn = 1; inn <= 2; inn++) {
            int balls = 0, wk = 0, runs = 0; List<int[]> recent = new ArrayList<>();   // {event number, runs} of recent legal balls
            while (balls < 120 && wk < 10 && !(inn == 2 && runs >= target)) {
                t += 1 + r.nextInt(5); double x = r.nextDouble(); Ev e;
                if (x < 0.03 && !recent.isEmpty()) {
                    int[] b = recent.get(r.nextInt(recent.size())); int nr = r.nextInt(7); if (nr == b[1]) nr = (nr + 1) % 7;
                    e = new Ev('C', b[0], nr - b[1]); runs += nr - b[1]; b[1] = nr;
                } else if (x < 0.07) { e = new Ev('W', r.nextInt(5) == 0 ? 4 : 0, 0); runs += 1 + e.a(); }
                else if (x < 0.10) { e = new Ev('N', new int[] { 0, 1, 4, 6 }[r.nextInt(4)], 0); runs += 1 + e.a(); }
                else if (x < 0.15) { e = new Ev('O', 0, 0); wk++; balls++; }
                else {
                    double y = r.nextDouble(); int a = y < 0.35 ? 0 : y < 0.70 ? 1 : y < 0.80 ? 2 : y < 0.82 ? 3 : y < 0.94 ? 4 : 6;
                    e = new Ev('B', a, 0); runs += a; balls++;
                    recent.add(new int[] { out.size() + 1, a }); if (recent.size() > 6) recent.remove(0);
                }
                out.add(new Sched(t, e));
            }
            if (inn == 1) { target = runs + 1; t += 20; out.add(new Sched(t, new Ev('I', 0, 0))); }
        }
        return out;
    }

    // a world: the match, every delta's fate for every app, every app's offline ticks, the failover tick
    static final class World {
        final String name; final int n, T, F; final List<Sched> ev; final int[][] fate; final boolean[][] off;
        // fate: -1 dropped, else delay (0..5) + 8 if duplicated
        World(String name, long seed, int n, double pDrop, double pDup, double pReorder, double pDisc) {
            this.name = name; this.n = n; ev = match(seed); T = ev.get(ev.size() - 1).tick() + QUIET; F = ev.get(ev.size() / 2).tick() + 1;
            Random r = new Random(seed + 1); fate = new int[ev.size()][n];
            for (int i = 0; i < ev.size(); i++) for (int c = 0; c < n; c++) {
                boolean drop = r.nextDouble() < pDrop; int delay = r.nextDouble() < pReorder ? 1 + r.nextInt(5) : 0; boolean dup = r.nextDouble() < pDup;
                fate[i][c] = drop ? -1 : delay + (dup ? 8 : 0);
            }
            Random q = new Random(seed + 2); off = new boolean[n][T + 1];
            for (int c = 0; c < n; c++) for (int t = 0; t < T - QUIET; ) {
                if (q.nextDouble() < pDisc) { int len = 5 + q.nextInt(26); for (int k = t; k < t + len && k <= T; k++) off[c][k] = true; t += len; } else t++;
            }
        }
        World(String name, List<Sched> ev, int[][] fate, boolean[][] off, int F) {   // a hand-made world for the demo
            this.name = name; this.ev = ev; this.fate = fate; this.off = off; this.F = F; n = fate[0].length; T = ev.get(ev.size() - 1).tick() + 12;
        }
    }

    static final class App {
        Score st = START; int last, hb, prevLast, behindFor, requests, applied, ignored; boolean inFlight, wasOff;
        final TreeMap<Integer, Ev> buf = new TreeMap<>();
    }
    record Msg(int app, int seq, Ev ev, Score snap) {}        // snap == null: a delta; else a snapshot at version seq

    record Result(long wrongTicks, int wrongApps, int backwards, int notConverged, long cdnReq, int origin, long sent,
                  double lagMean, int lagP99, int lagMax, int logSize, int lost, App[] apps) {
        boolean pass() { return wrongTicks == 0 && backwards == 0 && notConverged == 0 && lost == 0; }
    }

    static Result run(World w, boolean push, boolean trace) {
        List<Ev> log = new ArrayList<>(); List<Integer> pubTick = new ArrayList<>(); List<Score> truth = truth(log);
        App[] apps = new App[w.n]; for (int c = 0; c < w.n; c++) apps[c] = new App();
        List<List<Msg>> inbox = new ArrayList<>(); for (int t = 0; t <= w.T + 10; t++) inbox.add(new ArrayList<>());
        int cdnVer = -1, cdnTime = -1, origin = 0, next = 0; long cdnReq = 0, sent = 0, wrongTicks = 0; Score cdnSnap = null;
        boolean[] wrongApp = new boolean[w.n]; int backwards = 0; long[] lagHist = new long[5000]; long lagN = 0, lagSum = 0;
        for (int t = 0; t <= w.T; t++) {
            int before = log.size();                          // the heartbeat at this tick says what was published before it
            // 1. failover, then the scorer's event: logged first, then pushed
            if (t == w.F) {
                if (bug("SEND_BEFORE_LOG") && !log.isEmpty()) { log.remove(log.size() - 1); pubTick.remove(pubTick.size() - 1); }
                if (bug("PUBLISHER_REUSES_SEQ")) { int keep = log.size() / 10 * 10; while (log.size() > keep) { log.remove(log.size() - 1); pubTick.remove(pubTick.size() - 1); } }
                truth = truth(log);
                if (trace) System.out.printf("tick %2d: the publisher fails over; the new one continues after #%d%n", t, log.size());
            }
            while (next < w.ev.size() && w.ev.get(next).tick() == t) {
                Ev e = w.ev.get(next).ev(); log.add(e); pubTick.add(t); truth.add(apply0(truth.get(truth.size() - 1), e)); int seq = log.size();
                if (trace) System.out.printf("tick %2d: scorer: #%d %s -> %s%n", t, seq, e, truth.get(seq).show());
                if (push) for (int c = 0; c < w.n; c++) {
                    int f = w.fate[next][c]; if (f < 0 || w.off[c][t]) continue;
                    inbox.get(t + 1 + (f & 7)).add(new Msg(c, seq, e, null)); sent++;
                    if (f >= 8) { inbox.get(t + 2 + (f & 7)).add(new Msg(c, seq, e, null)); sent++; }
                }
                next++;
            }
            // 2. deliveries (an app that is offline loses what arrives)
            for (Msg m : inbox.get(t)) {
                App k = apps[m.app()]; if (w.off[m.app()][t]) continue;
                if (m.snap() == null) onDelta(k, m.seq(), m.ev(), trace, t); else onSnapshot(k, m.seq(), m.snap(), trace, t);
            }
            // 3. heartbeat "latest is #n" (published before this tick) to connected apps; 4. each app decides whether to fetch a snapshot
            for (int c = 0; c < w.n; c++) {
                App k = apps[c];
                if (w.off[c][t]) { if (!k.wasOff && trace) System.out.printf("tick %2d: app offline%n", t); k.wasOff = true; k.inFlight = false; continue; }
                boolean ask;
                if (!push) ask = (t + c) % POLL == 0 && !k.inFlight;
                else {
                    k.hb = Math.min(before, log.size());
                    if (k.wasOff) ask = !k.inFlight;
                    else {
                        boolean behind = (!bug("NO_HEARTBEAT_CHECK") && k.hb > k.last) || !k.buf.isEmpty();
                        k.behindFor = behind ? k.behindFor + 1 : 0; ask = k.behindFor >= G && !k.inFlight;
                    }
                }
                if (ask) {
                    if (trace) System.out.printf("tick %2d: app %s: asks the CDN for a snapshot%n", t, k.wasOff ? "back online" : "behind for " + k.behindFor + " ticks");
                    k.behindFor = 0; k.inFlight = true; k.requests++; cdnReq++;
                    boolean expired = cdnTime < 0 || (t - cdnTime >= TTL && !bug("CDN_NEVER_EXPIRES"));
                    if (expired) { cdnVer = log.size(); cdnSnap = truth.get(cdnVer); cdnTime = t; origin++; }
                    inbox.get(t + 1).add(new Msg(c, cdnVer, null, cdnSnap));
                }
                k.wasOff = false;
            }
            // 5. checks on every app, every tick
            for (int c = 0; c < w.n; c++) {
                App k = apps[c];
                if (k.last > log.size() || !k.st.equals(truth.get(k.last))) { wrongTicks++; wrongApp[c] = true; }
                if (k.last < k.prevLast) backwards++;
                k.prevLast = k.last;
                int lag = k.last < log.size() ? t - pubTick.get(k.last) : 0; lagHist[Math.min(lag, 4999)]++; lagN++; lagSum += lag;
            }
        }
        int nc = 0, wa = 0;
        for (int c = 0; c < w.n; c++) { App k = apps[c]; if (k.last != log.size() || !k.st.equals(truth.get(log.size()))) nc++; if (wrongApp[c]) wa++; }
        int p99 = 0, max = 0; long acc = 0;
        for (int i = 0; i < 5000; i++) { if (lagHist[i] > 0) max = i; if (acc < lagN * 99 / 100) { acc += lagHist[i]; p99 = i; } }
        return new Result(wrongTicks, wa, backwards, nc, cdnReq, origin, sent, (double) lagSum / lagN, p99, max, log.size(), w.ev.size() - log.size(), apps);   // lost: scorer events missing from the log
    }
    static Score apply0(Score s, Ev e) { String b = BUG; BUG = ""; Score r = apply(s, e); BUG = b; return r; }   // truth.add for one event (checked against truth() below)

    static void onDelta(App k, int seq, Ev e, boolean trace, int t) {
        if (seq <= k.last && !bug("APPLY_DUPLICATES")) { k.ignored++; if (trace) System.out.printf("tick %2d: app got #%d again: ignored%n", t, seq); return; }
        if (seq == k.last + 1 || bug("APPLY_GAPS") || seq <= k.last) {
            k.st = apply(k.st, e); k.last = Math.max(k.last, seq); k.applied++;
            if (trace) System.out.printf("tick %2d: app got #%d: applied -> %s%n", t, seq, k.st.show());
            drain(k, trace, t);
        } else { k.buf.put(seq, e); if (trace) System.out.printf("tick %2d: app got #%d early (has #%d): kept in the buffer%n", t, seq, k.last); }
    }
    static void drain(App k, boolean trace, int t) {
        k.buf.headMap(k.last, true).clear();
        while (!k.buf.isEmpty() && k.buf.firstKey() == k.last + 1) {
            Ev e = k.buf.pollFirstEntry().getValue(); k.st = apply(k.st, e); k.last++; k.applied++;
            if (trace) System.out.printf("tick %2d: app applies #%d from the buffer -> %s%n", t, k.last, k.st.show());
        }
    }
    static void onSnapshot(App k, int v, Score s, boolean trace, int t) {
        k.inFlight = false;
        if (v <= k.last && !bug("ACCEPT_OLDER_SNAPSHOT")) { if (trace) System.out.printf("tick %2d: app got snapshot v%d, has #%d: ignored%n", t, v, k.last); return; }
        k.st = s; if (!bug("SNAPSHOT_KEEPS_OLD_SEQ")) k.last = v;
        if (trace) System.out.printf("tick %2d: app got snapshot v%d -> %s%n", t, v, s.show());
        drain(k, trace, t);
    }

    static void demo() {
        System.out.println("Demo: one app, seven events; #2 arrives twice, #3 is lost, #4 arrives early, #6 is late, then the app goes offline");
        Ev[] es = { new Ev('B', 4, 0), new Ev('B', 1, 0), new Ev('O', 0, 0), new Ev('W', 0, 0), new Ev('C', 1, 2), new Ev('B', 6, 0), new Ev('N', 4, 0) };
        int[] ticks = { 1, 2, 3, 4, 9, 10, 14 }; List<Sched> ev = new ArrayList<>();
        for (int i = 0; i < es.length; i++) ev.add(new Sched(ticks[i], es[i]));
        int[][] fate = { { 0 }, { 8 }, { -1 }, { 0 }, { 0 }, { 2 }, { 0 } }; boolean[][] off = new boolean[1][40];
        off[0][15] = off[0][16] = true;
        Result r = run(new World("demo", ev, fate, off, -1), true, true);
        System.out.printf("demo checks: wrong score shown %d ticks, went backwards %d, not converged %d, events lost %d -> %s%n", r.wrongTicks(), r.backwards(), r.notConverged(), r.lost(), r.pass() ? "pass" : "FAIL");
    }

    static String line(String name, World w, Result r) {
        return String.format("%-22s %d apps, %,d ticks, log %d events, failover at tick %d%n    pushed %,d deltas, CDN requests %,d, origin fetches %,d; lag mean %.2f ticks, p99 %d, max %d%n"
            + "    wrong score shown %d app-ticks (%d apps), went backwards %d, not converged %d, events lost %d -> %s",
            name, w.n, w.T + 1, r.logSize(), w.F, r.sent(), r.cdnReq(), r.origin(), r.lagMean(), r.lagP99(), r.lagMax(), r.wrongTicks(), r.wrongApps(), r.backwards(), r.notConverged(), r.lost(), r.pass() ? "pass" : "FAIL");
    }

    public static void main(String[] args) throws IOException {
        demo();
        World[] worlds = { new World("normal", 11101, 300, 0.02, 0.01, 0.03, 0.0002), new World("stadium", 11102, 300, 0.15, 0.05, 0.15, 0.003) };
        for (World w : worlds) {   // the incremental truth used in run() equals the rebuilt one
            List<Ev> lg = new ArrayList<>(); List<Score> inc = new ArrayList<>(List.of(START));
            for (Sched s : w.ev) { lg.add(s.ev()); inc.add(apply0(inc.get(inc.size() - 1), s.ev())); }
            List<Score> tr = truth(lg);
            System.out.printf("%nmatch %s: %d events, first innings %s, final %s; two folds agree: %b%n", w.name, w.ev.size(),
                tr.get(w.ev.stream().map(Sched::ev).toList().indexOf(new Ev('I', 0, 0))).show(), tr.get(tr.size() - 1).show(), inc.equals(tr));
        }
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        for (World w : worlds) for (boolean push : new boolean[] { true, false }) {
            Result r = run(w, push, false);
            System.out.println(line(w.name + (push ? ", push+repair" : ", poll every " + POLL), w, r));
            if (dump != null) {
                dump.println("W " + w.name + " " + (push ? "push" : "poll") + " " + w.n + " " + w.T + " " + w.F);
                for (int i = 0; i < w.ev.size(); i++) {
                    StringBuilder f = new StringBuilder();
                    for (int c = 0; c < w.n; c++) { int x = w.fate[i][c]; f.append(x < 0 ? 'x' : x >= 8 ? (char) ('a' + (x & 7)) : (char) ('0' + x)); }
                    dump.println("E " + w.ev.get(i).tick() + " " + w.ev.get(i).ev() + " | " + f);
                }
                for (int c = 0; c < w.n; c++) {
                    StringBuilder s = new StringBuilder("O");
                    for (int t = 0; t <= w.T; t++) if (w.off[c][t] && (t == 0 || !w.off[c][t - 1])) { int e = t; while (e + 1 <= w.T && w.off[c][e + 1]) e++; s.append(' ').append(t).append('-').append(e); }
                    dump.println(s);
                }
                for (int c = 0; c < w.n; c++) { App k = r.apps()[c]; dump.println("A " + k.last + " " + k.st.runs() + " " + k.st.wkts() + " " + k.st.balls() + " " + k.st.inn() + " " + k.st.target() + " " + k.requests + " " + k.applied + " " + k.ignored); }
                dump.printf("S %d %d %d %d %d %d %.6f %d %d%n", r.wrongTicks(), r.backwards(), r.notConverged(), r.cdnReq(), r.origin(), r.sent(), r.lagMean(), r.lagP99(), r.lagMax());
            }
        }
        if (dump != null) dump.close();
        String[] bugs = { "APPLY_DUPLICATES", "APPLY_GAPS", "ACCEPT_OLDER_SNAPSHOT", "SNAPSHOT_KEEPS_OLD_SEQ", "NO_HEARTBEAT_CHECK",
                          "CDN_NEVER_EXPIRES", "CORRECTION_AS_NEW_BALL", "NOBALL_IS_LEGAL", "PUBLISHER_REUSES_SEQ", "SEND_BEFORE_LOG" };
        System.out.println("\nplanted bugs (push+repair, both worlds):");
        int caught = 0;
        for (String b : bugs) {
            BUG = b; int failing = 0; StringBuilder why = new StringBuilder();
            for (World w : worlds) {
                Result r = run(w, true, false); if (!r.pass()) failing++;
                List<String> s = new ArrayList<>();
                if (r.wrongTicks() > 0) s.add(String.format("wrong score %,d app-ticks (%d apps)", r.wrongTicks(), r.wrongApps()));
                if (r.backwards() > 0) s.add("went backwards " + r.backwards());
                if (r.notConverged() > 0) s.add("not converged " + r.notConverged());
                if (r.lost() > 0) s.add("events lost " + r.lost());
                why.append(w.name).append(": ").append(s.isEmpty() ? "nothing" : String.join(", ", s)).append("; ");
            }
            if (failing > 0) caught++;
            System.out.printf("  %-23s worlds failing %d of 2 (%s)%n", b, failing, why.substring(0, why.length() - 2));
        }
        BUG = "";
        System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
Demo: one app, seven events; #2 arrives twice, #3 is lost, #4 arrives early, #6 is late, then the app goes offline
tick  1: scorer: #1 B 4 -> 4/0 (0.1)
tick  2: scorer: #2 B 1 -> 5/0 (0.2)
tick  2: app got #1: applied -> 4/0 (0.1)
tick  3: scorer: #3 O -> 5/1 (0.3)
tick  3: app got #2: applied -> 5/0 (0.2)
tick  4: scorer: #4 W 0 -> 6/1 (0.3)
tick  4: app got #2 again: ignored
tick  5: app got #4 early (has #2): kept in the buffer
tick  6: app behind for 3 ticks: asks the CDN for a snapshot
tick  7: app got snapshot v4 -> 6/1 (0.3)
tick  9: scorer: #5 C 1 2 -> 8/1 (0.3)
tick 10: scorer: #6 B 6 -> 14/1 (0.4)
tick 10: app got #5: applied -> 8/1 (0.3)
tick 13: app got #6: applied -> 14/1 (0.4)
tick 14: scorer: #7 N 4 -> 19/1 (0.4)
tick 15: app offline
tick 17: app back online: asks the CDN for a snapshot
tick 18: app got snapshot v7 -> 19/1 (0.4)
demo checks: wrong score shown 0 ticks, went backwards 0, not converged 0, events lost 0 -> pass

match normal: 210 events, first innings 210/5 (20.0), final 126/10 (11.2) chasing 211; two folds agree: true

match stadium: 250 events, first innings 189/8 (20.0), final 190/8 (17.2) chasing 190; two folds agree: true
normal, push+repair    300 apps, 735 ticks, log 210 events, failover at tick 326
    pushed 62,148 deltas, CDN requests 2,514, origin fetches 109; lag mean 0.12 ticks, p99 3, max 33
    wrong score shown 0 app-ticks (0 apps), went backwards 0, not converged 0, events lost 0 -> pass
normal, poll every 6   300 apps, 735 ticks, log 210 events, failover at tick 326
    pushed 0 deltas, CDN requests 36,642, origin fetches 147; lag mean 2.72 ticks, p99 9, max 44
    wrong score shown 0 app-ticks (0 apps), went backwards 0, not converged 0, events lost 0 -> pass
stadium, push+repair   300 apps, 840 ticks, log 250 events, failover at tick 387
    pushed 63,588 deltas, CDN requests 17,043, origin fetches 149; lag mean 1.04 ticks, p99 18, max 54
    wrong score shown 0 app-ticks (0 apps), went backwards 0, not converged 0, events lost 0 -> pass
stadium, poll every 6  300 apps, 840 ticks, log 250 events, failover at tick 387
    pushed 0 deltas, CDN requests 40,095, origin fetches 168; lag mean 3.57 ticks, p99 25, max 67
    wrong score shown 0 app-ticks (0 apps), went backwards 0, not converged 0, events lost 0 -> pass

planted bugs (push+repair, both worlds):
  APPLY_DUPLICATES        worlds failing 2 of 2 (normal: wrong score 94,754 app-ticks (293 apps), not converged 131; stadium: wrong score 85,411 app-ticks (300 apps), not converged 105)
  APPLY_GAPS              worlds failing 2 of 2 (normal: wrong score 124,312 app-ticks (295 apps), not converged 181; stadium: wrong score 149,285 app-ticks (300 apps), not converged 190)
  ACCEPT_OLDER_SNAPSHOT   worlds failing 2 of 2 (normal: went backwards 1; stadium: went backwards 48)
  SNAPSHOT_KEEPS_OLD_SEQ  worlds failing 2 of 2 (normal: wrong score 189,059 app-ticks (299 apps), not converged 298; stadium: wrong score 245,278 app-ticks (300 apps), not converged 300)
  NO_HEARTBEAT_CHECK      worlds failing 2 of 2 (normal: not converged 11; stadium: not converged 28)
  CDN_NEVER_EXPIRES       worlds failing 2 of 2 (normal: not converged 297; stadium: not converged 300)
  CORRECTION_AS_NEW_BALL  worlds failing 2 of 2 (normal: wrong score 102,559 app-ticks (300 apps), not converged 248; stadium: wrong score 17,948 app-ticks (297 apps), not converged 15)
  NOBALL_IS_LEGAL         worlds failing 2 of 2 (normal: wrong score 95,222 app-ticks (300 apps), not converged 108; stadium: wrong score 35,051 app-ticks (300 apps), not converged 7)
  PUBLISHER_REUSES_SEQ    worlds failing 2 of 2 (normal: wrong score 36,085 app-ticks (300 apps), not converged 15, events lost 6; stadium: wrong score 13,224 app-ticks (296 apps), events lost 6)
  SEND_BEFORE_LOG         worlds failing 2 of 2 (normal: wrong score 30,308 app-ticks (286 apps), not converged 12, events lost 1; stadium: events lost 1)
10/10 planted bugs caught
```

**Reading the demo:**
- #2 arrived twice; the second copy was **ignored**. #3 was **lost**; #4 arrived and was **kept in the buffer**.
- The heartbeat said "latest is #4" while the app had #2, so after 3 ticks behind it asked the CDN and got **snapshot v4** (6/1), which already contains #3 and #4.
- #5 is a **correction**: the scorer changed ball #1 from 4 to 6 runs, so the score moved from 6/1 to 8/1 without a ball being added.
- #6 arrived 2 ticks late but in order, so it was simply applied. Then the app went offline for ticks 15–16, missed #7, and asked for a snapshot the moment it came back.

**Reading the worlds:**
- **All four correct runs pass every check**: no wrong score on any of 300 apps at any tick, nothing backwards, everyone converged, nothing lost.
- **Push is faster:** mean lag (how long an app has been behind the oldest event it lacks) **0.12 ticks** with push in the normal world against **2.72** with polling every 6 ticks; p99 **3** against **9**. In the stadium push still wins (**1.04** against **3.57**, p99 18 against 25) even with 15% of deltas lost.
- **Push is lighter on the CDN:** 2,514 snapshot requests in the normal world against **36,642** for polling, because an app asks only when it is behind. In the stadium push needed 17,043 requests, still less than half of polling's 40,095.
- **The origin is shielded either way:** the CDN fetched from the origin at most once per TTL (5 ticks): **147 origin fetches** in 735 ticks for polling, exactly the most possible, and 109 for push. Three hundred apps or thirty million, the origin sees the same.
- **The worst lags (33 and 54 ticks)** are apps that were offline; they catch up with one snapshot the moment they return.

**Reading the planted bugs:**
- Every bug failed at least one check, and in both worlds. The failover bugs:
  - `PUBLISHER_REUSES_SEQ`: the standby restarted numbering from its last checkpoint (every 10 events) instead of the log's end. The next events reused numbers that apps already had, so apps **ignored them as duplicates**: wrong score on **36,085 app-ticks**, and 6 events gone from the log.
  - `SEND_BEFORE_LOG`: the owner pushed an event before writing it to the log and then died. Apps had it; the log didn't; the standby gave its number to the next event. In the stadium the lost event and its replacement were both `B 4`, so **every app looked right** while the match had lost 4 runs. Only the publisher-side count caught it (**events lost 1**).

**The independent Python check (`xcheck.py`)** re-runs the four correct runs from the dump: the same fates for every delta, the same offline times, but its own code for the app (a dict for the buffer), the CDN and the score (recomputed from the whole log prefix every time, instead of step by step). In the correct runs the failover changes nothing, so the Python doesn't model it.

```python
# Independent check of ScoreSim: re-runs the four correct worlds from the dump (the match, every delta's fate for every app, the
# offline intervals) with its own code: a score recomputed from the whole log prefix, a dict buffer, and plain lists for the inbox.
# It compares every app's final version, score, snapshot requests, applied and ignored counts, and the world totals.
import sys
def score(log):                               # recompute from scratch: (inn, runs, wkts, balls, target)
    inn, runs, wk, balls, target = 1, 0, 0, 0, 0
    for e in log:
        k = e[0]
        if k == 'I': inn, target, runs, wk, balls = 2, runs + 1, 0, 0, 0
        elif k == 'C': runs += e[2]
        elif k in 'WN': runs += 1 + e[1]
        elif k == 'B': runs += e[1]; balls += 1
        elif k == 'O': wk += 1; balls += 1
    return (inn, runs, wk, balls, target)
def parse(tok): return (tok[0], int(tok[1]) if len(tok) > 1 else 0, int(tok[2]) if len(tok) > 2 else 0)
def sim(n, T, F, push, ev, fates, off):
    log, pub = [], []; at = [score([])]
    apps = [dict(last=0, sc=at[0], buf={}, hb=0, bf=0, fl=False, wo=False, req=0, ap=0, ig=0, prev=0) for _ in range(n)]
    inbox = {}; cdn = None; ctime = -1; origin = creq = sent = 0; wrong = back = 0; lags = []
    nxt = 0; offset = lambda c, t: any(a <= t <= b for a, b in off[c])
    offm = [[offset(c, t) for t in range(T + 1)] for c in range(n)]
    def applyto(a, e):
        a['sc'] = score_step(a['sc'], e); a['ap'] += 1
    def drain(a):
        for k in [k for k in a['buf'] if k <= a['last']]: del a['buf'][k]
        while a['last'] + 1 in a['buf']: applyto(a, a['buf'].pop(a['last'] + 1)); a['last'] += 1
    for t in range(T + 1):
        before = len(log)
        while nxt < len(ev) and ev[nxt][0] == t:
            e = ev[nxt][1]; log.append(e); pub.append(t); at.append(score(log)); seq = len(log)
            if push:
                for c in range(n):
                    f = fates[nxt][c]
                    if f == 'x' or offm[c][t]: continue
                    d = int(f) if f.isdigit() else ord(f) - ord('a')
                    inbox.setdefault(t + 1 + d, []).append((c, 'D', seq, e)); sent += 1
                    if not f.isdigit(): inbox.setdefault(t + 2 + d, []).append((c, 'D', seq, e)); sent += 1
            nxt += 1
        for c, kind, v, x in inbox.pop(t, []):
            if offm[c][t]: continue
            a = apps[c]
            if kind == 'D':
                if v <= a['last']: a['ig'] += 1
                elif v == a['last'] + 1: applyto(a, x); a['last'] = v; drain(a)
                else: a['buf'][v] = x
            else:
                a['fl'] = False
                if v > a['last']: a['sc'], a['last'] = x, v; drain(a)
        for c in range(n):
            a = apps[c]
            if offm[c][t]: a['wo'] = True; a['fl'] = False; continue
            if not push: ask = (t + c) % 6 == 0 and not a['fl']
            else:
                a['hb'] = min(before, len(log))
                if a['wo']: ask = not a['fl']
                else:
                    behind = a['hb'] > a['last'] or bool(a['buf']); a['bf'] = a['bf'] + 1 if behind else 0; ask = a['bf'] >= 3 and not a['fl']
            if ask:
                a['bf'] = 0; a['fl'] = True; a['req'] += 1; creq += 1
                if ctime < 0 or t - ctime >= 5: cdn = (len(log), at[len(log)]); ctime = t; origin += 1
                inbox.setdefault(t + 1, []).append((c, 'S', cdn[0], cdn[1]))
            a['wo'] = False
        for a in apps:
            if a['sc'] != at[a['last']]: wrong += 1
            if a['last'] < a['prev']: back += 1
            a['prev'] = a['last']; lags.append(t - pub[a['last']] if a['last'] < len(log) else 0)
    nc = sum(1 for a in apps if a['last'] != len(log) or a['sc'] != at[-1])
    lags.sort(); p99 = lags[(len(lags) * 99 + 99) // 100 - 1]
    return apps, (wrong, back, nc, creq, origin, sent, sum(lags) / len(lags), p99, lags[-1])
def score_step(s, e):                          # one step, written the other way round (used by the apps; checked against score())
    inn, runs, wk, balls, target = s; k = e[0]
    if k == 'I': return (2, 0, 0, 0, runs + 1)
    return (inn, runs + {'B': e[1], 'W': 1 + e[1], 'N': 1 + e[1], 'C': e[2]}.get(k, 0), wk + (k == 'O'), balls + (k in 'BO'), target)
L = open(sys.argv[1]).read().split('\n'); i = 0; allok = True
while i < len(L) and L[i]:
    _, name, mode, n, T, F = L[i].split(); n, T, F = int(n), int(T), int(F); i += 1; ev, fates, off = [], [], []
    while L[i].startswith('E '):
        a, f = L[i][2:].split(' | '); tk = a.split(); ev.append((int(tk[0]), parse(tk[1:]))); fates.append(f); i += 1
    for c in range(n): off.append([tuple(map(int, x.split('-'))) for x in L[i].split()[1:]]); i += 1
    javaapps = [list(map(int, L[i + c].split()[1:])) for c in range(n)]; i += n
    js = L[i].split()[1:]; i += 1
    apps, tot = sim(n, T, F, mode == 'push', ev, fates, off)
    mine = [[a['last'], a['sc'][1], a['sc'][2], a['sc'][3], a['sc'][0], a['sc'][4], a['req'], a['ap'], a['ig']] for a in apps]
    diff = sum(1 for x, y in zip(mine, javaapps) if x != y)
    jt = [int(x) for x in js[:6]] + [float(js[6]), int(js[7]), int(js[8])]
    same_tot = jt[:6] == list(tot[:6]) and abs(jt[6] - tot[6]) < 1e-6 and jt[7:] == list(tot[7:])
    ok = diff == 0 and same_tot; allok &= ok
    print(f"{name} {mode}: {len(ev)} events, {n} apps, apps differing {diff}, totals equal {same_tot} (wrong {tot[0]}, backwards {tot[1]}, not converged {tot[2]}, "
          f"CDN requests {tot[3]}, origin {tot[4]}, pushed {tot[5]}, lag mean {tot[6]:.2f} p99 {tot[7]} max {tot[8]})")
print('all equal:', allok)
```

```text
normal push: 210 events, 300 apps, apps differing 0, totals equal True (wrong 0, backwards 0, not converged 0, CDN requests 2514, origin 109, pushed 62148, lag mean 0.12 p99 3 max 33)
normal poll: 210 events, 300 apps, apps differing 0, totals equal True (wrong 0, backwards 0, not converged 0, CDN requests 36642, origin 147, pushed 0, lag mean 2.72 p99 9 max 44)
stadium push: 250 events, 300 apps, apps differing 0, totals equal True (wrong 0, backwards 0, not converged 0, CDN requests 17043, origin 149, pushed 63588, lag mean 1.04 p99 18 max 54)
stadium poll: 250 events, 300 apps, apps differing 0, totals equal True (wrong 0, backwards 0, not converged 0, CDN requests 40095, origin 168, pushed 0, lag mean 3.57 p99 25 max 67)
all equal: True
```

- All 300 apps in all four runs end with the same version, score, number of snapshot requests, deltas applied and deltas ignored as in Java; the totals (wrong, backwards, not converged, CDN requests, origin fetches, pushes, lag mean, p99 and max) are equal too. It agreed on its first run.

## 10. Deep dive: the log, failover and corrections
- **Log first, then tell anyone:** the owner appends the event to a replicated log (a quorum of 3, Day 24's ideas) and only then updates the snapshot and pushes. If it dies after the append, the standby has the event; if it dies before, nobody has seen it and the scorer's retry (same `eventId`) gets it in. `SEND_BEFORE_LOG` broke this rule and lost an event.
- **The standby continues from the log's end, not from a checkpoint:** a checkpoint is a speed-up for rebuilding the snapshot; the numbering must come from the log itself (`PUBLISHER_REUSES_SEQ`). A **fencing token** (an epoch number, Day 38) stops the old owner, if it is only slow and not dead, from appending after the standby has taken over.
- **Corrections are new events, not edits:** "ball #57 is 3 runs, not 2" is event #63 with `+1`. The log stays append-only, every app's fold stays simple, and a snapshot at v63 includes it. Editing #57 in place would leave every app that already applied #57 wrong forever (their version says they have it).
- **Corrections carry the difference:** an app that joined by snapshot doesn't have ball #57, so "#57 is now 3" means nothing to it; "+1 run to the total, and the ball list entry #57 becomes 3" does.
- **Out-of-order scorer input:** two scorers (a backup) may both send. The owner accepts one as primary; the other's events are only used if the primary goes silent (the real arrangement is from memory: big providers have two independent scorers per match and reconcile).

## 11. Deep dive: the costs, timed
```java
import java.nio.charset.StandardCharsets;
import java.util.*;

// Times the two costs that matter on the push servers and in the app:
// (a) fan-out: encode a delta once and hand the same bytes to every connection, versus encoding it again for each connection;
// (b) the app: apply one delta to the score, versus recomputing the score from the whole log of the match.
public class ScoreBench {
    public static void main(String[] args) {
        int conns = 200_000; byte[][] out = new byte[conns][]; long sink = 0;
        int seq = 4711; String json = null;
        double tOnce = 1e18, tEach = 1e18;
        for (int rep = 0; rep < 9; rep++) {
            long t0 = System.nanoTime();
            byte[] shared = ("{\"m\":\"IND-PAK\",\"seq\":" + seq + ",\"ev\":\"B\",\"runs\":4,\"score\":\"187/4\",\"ov\":\"17.3\"}").getBytes(StandardCharsets.UTF_8);
            for (int c = 0; c < conns; c++) out[c] = shared;
            long t1 = System.nanoTime();
            for (int c = 0; c < conns; c++) out[c] = ("{\"m\":\"IND-PAK\",\"seq\":" + seq + ",\"ev\":\"B\",\"runs\":4,\"score\":\"187/4\",\"ov\":\"17.3\"}").getBytes(StandardCharsets.UTF_8);
            long t2 = System.nanoTime();
            if (rep >= 2) { tOnce = Math.min(tOnce, (t1 - t0) / (double) conns); tEach = Math.min(tEach, (t2 - t1) / (double) conns); }
            sink += out[conns - 1].length; json = new String(out[0], StandardCharsets.UTF_8);
        }
        List<ScoreSim.Sched> m = ScoreSim.match(11101); List<ScoreSim.Ev> log = new ArrayList<>(); for (ScoreSim.Sched s : m) log.add(s.ev());
        ScoreSim.Score s = ScoreSim.START; double tApply = 1e18, tRebuild = 1e18; boolean same = true;
        for (int rep = 0; rep < 9; rep++) {
            long t0 = System.nanoTime(); s = ScoreSim.START;
            for (int k = 0; k < 2000; k++) { s = ScoreSim.START; for (ScoreSim.Ev e : log) s = ScoreSim.apply(s, e); }
            long t1 = System.nanoTime(); List<ScoreSim.Score> tr = null;
            for (int k = 0; k < 2000; k++) tr = ScoreSim.truth(log);
            long t2 = System.nanoTime();
            same &= tr.get(tr.size() - 1).equals(s);
            if (rep >= 2) { tApply = Math.min(tApply, (t1 - t0) / (2000.0 * log.size())); tRebuild = Math.min(tRebuild, (t2 - t1) / 2000.0); }
        }
        System.out.println("delta: " + json + " (" + json.length() + " bytes)");
        System.out.printf("encode once, share: %.2f ns per connection%n", tOnce);
        System.out.printf("encode per connection: %.1f ns per connection%n", tEach);
        System.out.printf("apply one delta: %.1f ns; recompute from the whole log (%d events): %.0f ns; same final score: %b%n", tApply, log.size(), tRebuild, same);
        if (sink < 0) System.out.println(sink);
    }
}
```

Real output (JDK 21):

```text
delta: {"m":"IND-PAK","seq":4711,"ev":"B","runs":4,"score":"187/4","ov":"17.3"} (72 bytes)
encode once, share: 6.84 ns per connection
encode per connection: 30.3 ns per connection
apply one delta: 18.7 ns; recompute from the whole log (210 events): 5694 ns; same final score: true
```

- **Encode once and share:** writing the same byte array to each connection took **6.3–7.4 ns** per connection; building the JSON again for each one took **30–37 ns**, 4 to 6 times more. On a push server with 200,000 connections that's 1.3 ms against about 7 ms per ball, so neither is the bottleneck; the real cost is the network write and, with TLS, encrypting the bytes **once per connection** (TLS can't be shared; this last point is from memory, not measured).
- **Apply a delta, don't recompute:** applying one event took **18–21 ns**; recomputing the score from the whole 210-event log took **5,408–6,388 ns**. Recomputing was about 300 times slower in every run. Tiny either way for one app, but it's why the server keeps the snapshot up to date step by step and hands it out, instead of every client replaying the log.

## 12. Deep dive: push, poll, or both
| | Poll the CDN | Push (WebSocket/SSE) | Both (what big apps do) |
|---|---|---|---|
| Freshness | TTL + half the poll period | about one network trip | push speed |
| Edge load | every fan every few seconds | one message per fan per event | push + repair requests |
| Origin load | one per cache server per TTL | the fan-out tier | the same |
| Lost update | fixed at the next poll | needs heartbeat + repair | repair from the CDN |
| Works everywhere | yes (plain HTTP, caches) | needs open connections | falls back to polling |
- **Both** gives push's freshness and polling's robustness: the snapshot on the CDN is the repair path, the reconnect path and the fallback for clients that can't hold a connection (a TV widget, a news site's embedded scorecard).
- **Adaptive polling:** between overs and during breaks, poll every 30 s; in the last over, every 2 s. Push can also reduce heartbeat frequency when nothing happens.
- **Request collapsing and short TTLs** keep the origin flat during reconnect storms. **Jitter** (each app waits a random 0–3 s before reconnecting) spreads the storm.
- **Shard push servers by match interest:** a server subscribes to a match's topic only if one of its fans follows it, so a quiet county game doesn't wake all 150 servers.

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| Delta lost | App misses a ball | Heartbeat shows the gap; snapshot repairs |
| Delta duplicated | Ball counted twice | Ignore `seq <= last` |
| Deltas reordered | Ball applied out of order | Buffer until `last + 1` arrives |
| App offline | Misses events | Snapshot on reconnect |
| CDN serves an old snapshot | Score goes backwards | Accept only `version > last` |
| Owner dies | Scorer's events have nowhere to go | Standby replays the log, continues at its end, fenced by epoch |
| Owner pushed before logging | Event lost at failover | Log first, then push |
| Scorer corrects a ball | Clients' totals off | Correction is a new event with the difference |
| Reconnect storm | Millions of snapshot requests | CDN with request collapsing, jittered reconnects |
| Push server dies | 200k apps disconnected | They reconnect (with jitter) elsewhere and fetch a snapshot |
| Heartbeat flood | More messages than events | Tiny heartbeats, piggyback on deltas, use transport pings |

## 14. Java built-ins used today, explained
| Built-in | What it does inside | Cost |
|---|---|---|
| `record Score(...)` | A final class with fields, `equals`, `hashCode`, `toString`; `equals` compares every field | like a normal class |
| `switch` with `->` returning a value | A switch expression: each case yields a value; no fall-through | O(1) |
| `TreeMap<Integer, Ev>` | Red-black tree: `firstKey`, `pollFirstEntry`, `headMap(k, true).clear()` | O(log n) per step |
| `headMap(k, true)` | A live view of the keys ≤ k; clearing it removes them from the map | O(m log n) for m removed |
| `List.equals` | Same size and every element `equals` in order | O(n) |
| `String.getBytes(UTF_8)` | Encodes to a new byte array (a fast path for ASCII-only strings) | O(length) |
| `java.util.Random(seed)` | 48-bit linear congruential generator: same seed, same sequence | O(1) per number |
| `String.format("%,d")` | Parses the format, prints with grouping commas (Backend Day 113) | O(length) |

## 15. Common mistakes
- Pushing whole scorecards every few seconds to everyone instead of small numbered deltas.
- Deltas without sequence numbers, so apps can't tell a duplicate, a gap or a reorder.
- Snapshots without a version, or accepting any snapshot even if older.
- No heartbeat, so a lost **last** event is never noticed.
- Editing a past event in place instead of appending a correction.
- Pushing before the event is safely in the log; numbering from a checkpoint after failover.
- Letting the reconnect storm hit the origin (no CDN, no collapsing, no jitter).
- Testing only the final state: snapshots hide fold bugs.

## 16. Every-corner checklist
- [ ] One owner per match numbers events; scorer retries idempotent by event id.
- [ ] Log append (replicated) before the snapshot and the push.
- [ ] Standby continues from the log's end; epoch fencing.
- [ ] Deltas: seq + event (+ score after).
- [ ] App: apply `last + 1`, ignore `<= last`, buffer `> last + 1`, drain.
- [ ] Heartbeats with the latest seq published.
- [ ] Repair: behind for a few seconds → snapshot; accept only `version > last`; set `last = version`; drain.
- [ ] Reconnect → snapshot, with jitter.
- [ ] Snapshot on a CDN: short TTL, request collapsing.
- [ ] Corrections as new events carrying the difference.
- [ ] Poll fallback for clients without connections; adaptive poll rate.
- [ ] Check every client at every step in tests, and the log against the scorer's count.

## 17. Interview questions with answers
1. **Push or poll?** Both: push small numbered deltas for speed; keep a versioned snapshot on a CDN for joins, reconnects, repairs and clients that can't hold a connection.
2. **How does a client know it missed an update?** Sequence numbers: a jump shows a gap; a heartbeat with the latest seq shows a missing last update.
3. **How do you avoid double counting?** Idempotent apply: ignore any seq ≤ the last applied.
4. **How do you keep the score from going backwards?** Accept a snapshot only if its version is greater than the client's; apply only the next seq.
5. **How do you survive 30 million users?** The CDN takes reads (origin sees one fetch per cache server per TTL); push servers hold connections (about 150 at 200k each); the owner handles a few events a minute.
6. **What happens on a reconnect storm?** Jittered reconnects; snapshots from the CDN with request collapsing; the origin load stays flat.
7. **What if the scorer corrects a ball?** Append a correction event with the difference; every client applies it like any event.
8. **What if the owner dies?** A standby replays the replicated log, continues numbering at its end, fenced by an epoch; the scorer retries with the same event id.
9. **Why must the event be logged before being pushed?** Otherwise a crash can leave clients with an event the log doesn't have, and the next event takes its number.
10. **WebSocket or SSE?** SSE is enough for one-way score updates, works over plain HTTP and reconnects with `Last-Event-ID` (a built-in "send me what's after #n"); WebSocket if the app also sends (chat, predictions).

## 18. Scenario-based questions
1. **"A fan says the score jumped from 187/4 to 183/4."** An older snapshot was accepted, or a client used two sources without versions. Check that every source (push, snapshot, gap fill) carries a version and the app takes only newer.
2. **"The stadium has terrible coverage."** Expect 15% loss: buffer, heartbeat, repair; make snapshots small; the app shows "updating…" while behind.
3. **"Add ball-by-ball commentary text."** Commentary is another event stream with its own seq (or the same log with text events); the snapshot holds the last 20 lines.
4. **"A smart TV widget can't hold a connection."** Poll the CDN snapshot every 5 s; it gets the same correct scores, a little later.
5. **"The CDN bill is too high."** Raise TTLs between overs, adapt poll rates, move more clients to push, compress snapshots.
6. **"Two scorers sent the same ball."** Event ids make the owner accept one; a backup scorer's events are ignored unless the primary is silent.

## 19. Practice tasks and quick revision
**Practice:** [day-111-practice-problems.md](day-111-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: an app applying deltas in order, the score fold with extras and corrections, choosing whether to take a snapshot, request collapsing at a CDN node, the run rate and required rate, and sequence numbering with idempotent scorer retries.

**Tasks:**
1. Add a "gap fill" call (`GET events?after=n`) to `ScoreSim` and compare it with whole snapshots.
2. Make the poll period adaptive (fast in the last over) and measure lag and CDN requests.
3. Add jittered reconnects after a push-server crash that drops 100 apps at once; count origin fetches.
4. Give the owner an epoch and let the old owner keep sending for a while; show that fenced apps ignore it.
5. Add the "last six balls" list to the snapshot and to the fold, and check it on every tick.

**Quick revision:**
- Score = fold over a numbered log; one owner numbers; log before push.
- App: apply `last + 1`, ignore `<= last`, buffer the rest; heartbeat shows a missing last event.
- Repair from a versioned snapshot, only if newer; reconnect → snapshot.
- CDN + request collapsing: origin load = cache servers / TTL.
- Push for speed, poll/CDN for robustness; corrections are events.
