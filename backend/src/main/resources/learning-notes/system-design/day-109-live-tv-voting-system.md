# System Design Day 109: A Live TV Voting System, like Indian Idol, Bigg Boss or Eurovision televoting (take **a million votes a second** in the last two minutes of a show, count every vote **exactly once**, enforce **10 votes per person**, close at the second the host says "lines are closed", show a live board that **never goes backwards**, and announce a result that an auditor can **recount**)

**Goal:**
- Design the system end to end: **edges** that take vote requests from the app, website and SMS gateway; **owner shards** that each own a slice of voters and decide every vote (deadline, **duplicate request id**, **per-voter limit**) and append accepted votes to a **durable log**; an **aggregator** that turns the logs into tallies with **numbered batches** applied exactly once; **checkpoints**; a **public board**; and a final **recount** from the logs.
- Understand the three ways a count goes wrong: counting a retry twice, letting one person vote more than the limit, and losing or double-adding a batch inside the counting pipeline.
- Understand why the deadline uses the **server's clock at arrival**, never the phone's clock, and why the board is published only from **checkpointed** state.
- Know the numbers: 300 million votes a night, **1,000,000 votes a second** at the peak, 128 owner shards, 15 million retries that must count once, and why one counter row for the favourite would need **60 times** what a row can take.
- Ready for: "Design a voting system for a TV show", "How do you count votes exactly once?", "How do you stop someone voting 1,000 times?", "Design a live poll for 100 million viewers", "How do you handle a hot counter?", "How do you make the result auditable?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real voting system, phone network or TV channel was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The voters, votes, retries, delays and crashes in the simulation come from seeds.
  - What I say about named shows and systems (Indian Idol and Bigg Boss app voting, Eurovision televoting with its per-phone vote cap, American Idol's online votes, SMS short codes) is as I know it from public reporting. I didn't call any of them; rules change every season.
- `VoteEstimates` and `VoteSim` print the same output every run: the same md5 on 6 runs (`7ec442bf` and `9037980e`), and the pasted outputs are a 7th run.
- `VoteBench` times the hot counter and the owner's per-request work. Its timings are ranges over 7 runs (6 before the build plus the one pasted); its totals are the same in every run.
- **The simulation (`VoteSim`), with its checks:** a 900-second voting window (one tick is one second), 20,000 voters who each try 1 to 14 votes for 6 contestants (limit 10), 8 edges, 16 owner shards, an aggregator that receives a numbered batch from each shard every 5 ticks (6% delayed by a round, 10% delivered twice, arrivals in one round shuffled), checkpoints every 20 ticks, and **two aggregator crashes** (tick 400, and tick 910 during the final count) with a 15-tick restart. Two worlds:
  1. **Normal:** 25% of votes in the last minute, 5% retried, 2% sent after the close with a phone clock that claims they were in time.
  2. **Finale surge:** 60% in the last minute, 15% retried, 5% late.
  - **The checks:** no duplicate, late or over-limit vote accepted; no valid vote rejected; the final tally equals the **truth** (one plain loop over every request with the rules) and equals a **recount of the logs**; the board **never drops** and is never above the final.
  - **An independent check:** `xcheck.py` reads a dump of every request, every accepted vote, every board snapshot and the final tally for all 22 runs, rebuilds the truth in Python and recomputes every check number (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - In the first run every check passed, but no batch ever arrived out of order (a delayed batch was still delivered before the next one), so the gap buffer was never used and `HWM_SKIPS_GAP` was not caught. I shuffled the batches that arrive in the same round, as a real network may; the buffer then held 162 and 150 batches, and the bug is caught.
  - In that run `BOARD_FROM_MEMORY` wasn't caught either: resent batches arrived in the same tick as the crash, so the in-memory tally recovered before anyone saw it. I added a 15-tick restart (closer to a real one); the bug now shows the board going backwards.
  - `VoteBench` used the deprecated `Thread.getId()`; I changed it to `threadId()` before the timed runs.

**What you'll be able to do after this:**
- Design a high-rate voting or polling system that counts exactly once and enforces per-person limits.
- Explain idempotent requests, owner shards, numbered batches with a high-water mark, checkpoints and replay.
- Explain hot counters and the three fixes (striping, batching, `LongAdder` inside a process).

---

## 1. The problem
The finale of a singing show. The host says "voting is open for 15 minutes", and 50 million people pick up their phones. Most wait until the end: in the last two minutes a million votes arrive every second. Each person may cast 10 votes. Phones on bad networks send the same vote twice. Some phones have wrong clocks, and some people try to vote after the lines close. During the show a board says "Contestant A is leading"; after the close the host reads out the winner, and the next morning a newspaper asks the auditor to confirm the count.

> **Picture:** a polling station with many doors. Each voter's name is on exactly one register (their **owner shard**); whichever door they walk in, the clerk sends them to their register. The register clerk ticks them off (at most 10 ticks), checks the time on the **station clock** (not the voter's watch), and drops the vote into that register's sealed box. Every few minutes a runner carries a **numbered slip** with the box's new counts to the counting room, which adds slip 1, then slip 2, never slip 2 twice, and never slip 3 before slip 2. The big board in the hall is updated only when the counting room has written its totals into the official book.

**How it works in one paragraph:** the app sends `POST /votes` with a **request id** made on the phone, the voter's token and the contestant. An **edge** checks the token and forwards the request to the **owner shard** for that voter (hash of the voter id). The owner, alone for its voters, decides: arrived after the close → reject; request id already seen → return the earlier answer; voter has 10 votes → reject; otherwise accept, append to its **durable log** and answer "counted". Every few seconds each shard sends the aggregator a **numbered batch** of per-contestant counts since the last batch. The aggregator applies batch n of a shard only after n − 1 and never twice, keeps its tallies with the per-shard positions in a **checkpoint**, and the **board** reads the checkpoint. After the close the aggregator drains the last batches and the result is announced; the logs can be recounted at any time.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Vote request** | One "I vote for X" message from a phone: request id, voter, contestant, the phone's time |
| **Request id (idempotency key)** | A unique id the phone makes for each vote and reuses on retry, so the server can count it once |
| **Retry** | The same request sent again because the phone didn't get an answer |
| **Per-voter limit** | The most votes one voter may cast in a window (10 here) |
| **Owner shard** | The one server that owns a slice of voters and decides every vote for them |
| **Durable log** | An append-only, replicated list of accepted votes; the source of truth |
| **Batch** | Counts per contestant for a range of one shard's log, with a number (0, 1, 2, …) |
| **High-water mark (next expected number)** | For each shard, the number of the next batch the aggregator will apply |
| **Checkpoint** | A saved copy of the tallies **and** the per-shard positions, written together |
| **Replay** | After a crash, resending every batch from the checkpoint's positions |
| **Board** | The live public view of the counts |
| **Hot key (hot counter)** | One counter that gets a large share of all writes, like the favourite's total |
| **Truth / recount** | The count computed again from the raw requests or the logs with the plain rules |

## 3. Step 1: requirements
**Functional:**
- Cast a vote for a contestant from the app, the website or SMS during an open window; get "counted", "limit reached" or "voting closed".
- At most N votes per voter per window (10 here), and a voter must be a real person (signed in, a verified phone number).
- Open and close windows exactly on the producer's command; a vote counts if it **arrived** by the close.
- A live board during the show (counts or percentages, maybe delayed on purpose), and a final result soon after the close.
- An audit: recount from the stored votes, and explain every rejected vote by its reason.

**Non-functional:**
- **Exactly once:** no vote lost, none counted twice, even with retries, crashes and duplicated messages.
- **Peak rate:** a million votes a second for two minutes, after quiet hours; scale up before the show.
- **Low latency per vote:** the answer in under a second, so people don't tap again.
- **Fairness and abuse resistance:** bots and SIM farms shouldn't swing the result.
- **Fast result:** the announced number within about a minute of the close.
- **Durability:** an accepted vote is on disks in more than one zone before the phone hears "counted".

**Out of scope:** the TV broadcast, payment for paid SMS votes, and deep bot detection (Day 57's fraud detection covers scoring).

## 4. Step 2: estimates
> **In one line:** 50 million voters cast 300 million votes; 40% arrive in the last two minutes, a million a second; 128 owner shards each take about 8,000 a second at the peak; the dedup set is about 14 GB in total; and one counter row for the favourite would need 300,000 increments a second, so the tally must be batched.
>
> **Picture:** the station manager's sheet: doors, registers, clerks and how fast the runners must be.

```java
// Back-of-the-envelope numbers for a finale-night vote. Every input is an assumption, written next to its name.
public class VoteEstimates {
    public static void main(String[] args) {
        double viewers = 200e6, voterShare = 0.25, votesEach = 6, windowS = 15 * 60, lastShare = 0.40, lastS = 120;
        double voters = viewers * voterShare, votes = voters * votesEach;
        System.out.printf("voters: %,.0f viewers x %.0f%% = %,.0f; votes: x %.0f = %,.0f%n", viewers, voterShare * 100, voters, votesEach, votes);
        double avg = votes / windowS, peak = votes * lastShare / lastS;
        System.out.printf("rate: average %,.0f/s over %.0f min; %.0f%% in the last %.0f s = %,.0f/s at the peak (%.1fx the average)%n", avg, windowS / 60, lastShare * 100, lastS, peak, peak / avg);
        double reqBytes = 600;
        System.out.printf("ingress at the peak: %,.0f/s x %.0f bytes = %.2f GB/s = %.1f Gbit/s%n", peak, reqBytes, peak * reqBytes / 1e9, peak * reqBytes * 8 / 1e9);
        double perShard = 25_000, shards = Math.ceil(peak / perShard);
        System.out.printf("owner shards at %,.0f decisions/s each: %.0f at the peak; with 2x headroom %.0f -> use 128%n", perShard, shards, shards * 2);
        double idBytes = 48, cntBytes = 40, logBytes = 40;
        System.out.printf("memory: dedup set %,.0f ids x %.0f B = %.1f GB (%.0f MB per shard of 128); per-voter counts %,.0f x %.0f B = %.1f GB%n",
            votes, idBytes, votes * idBytes / 1e9, votes * idBytes / 128 / 1e6, voters, cntBytes, voters * cntBytes / 1e9);
        System.out.printf("durable vote log: %,.0f x %.0f B = %.1f GB for the night, written at %.0f MB/s at the peak (x3 replicas = %.0f MB/s)%n", votes, logBytes, votes * logBytes / 1e9, peak * logBytes / 1e6, peak * logBytes * 3 / 1e6);
        double hot = 0.30, rowWrites = 5_000;
        System.out.printf("one counter row for the favourite (%.0f%% of votes): %,.0f increments/s at the peak = %.0fx what one row takes (%,.0f/s)%n", hot * 100, peak * hot, peak * hot / rowWrites, rowWrites);
        double batchPerS = 1;
        System.out.printf("batched instead: 128 shards x %.0f batch/s = %.0f tally writes/s, whatever the vote rate%n", batchPerS, 128 * batchPerS);
        double retry = 0.05;
        System.out.printf("retries at %.0f%%: %,.0f duplicate requests a night that must count once%n", retry * 100, votes * retry);
        double drainS = 15, ckptS = 20;
        System.out.printf("result ready after close: last batch (<= 5 s) + delays (%.0f s worst) + checkpoint (<= %.0f s) = about %.0f s; a crash adds a restart (15 s)%n", drainS, ckptS, 5 + drainS + ckptS);
    }
}
```

Real output (JDK 21):

```text
voters: 200,000,000 viewers x 25% = 50,000,000; votes: x 6 = 300,000,000
rate: average 333,333/s over 15 min; 40% in the last 120 s = 1,000,000/s at the peak (3.0x the average)
ingress at the peak: 1,000,000/s x 600 bytes = 0.60 GB/s = 4.8 Gbit/s
owner shards at 25,000 decisions/s each: 40 at the peak; with 2x headroom 80 -> use 128
memory: dedup set 300,000,000 ids x 48 B = 14.4 GB (113 MB per shard of 128); per-voter counts 50,000,000 x 40 B = 2.0 GB
durable vote log: 300,000,000 x 40 B = 12.0 GB for the night, written at 40 MB/s at the peak (x3 replicas = 120 MB/s)
one counter row for the favourite (30% of votes): 300,000 increments/s at the peak = 60x what one row takes (5,000/s)
batched instead: 128 shards x 1 batch/s = 128 tally writes/s, whatever the vote rate
retries at 5%: 15,000,000 duplicate requests a night that must count once
result ready after close: last batch (<= 5 s) + delays (15 s worst) + checkpoint (<= 20 s) = about 40 s; a crash adds a restart (15 s)
```

- **The peak is the design:** the average (333,333 a second) is only a third of the last two minutes. Size for 1,000,000 a second and test it before the show.
- **Owner shards:** at 25,000 decisions a second each (dedup lookup, count, replicated log append), 40 shards carry the peak; 128 give headroom for a skewed hash and a lost zone.
- **Memory:** the dedup set holds every request id of the night (14.4 GB in total, 113 MB a shard); it can be dropped after the window closes and the audit is done.
- **The favourite:** 300,000 increments a second on one row is 60 times what one database row takes. The tally is never a row updated per vote; it is the sum of batches (128 writes a second).
- **Retries:** 15 million duplicates in a night. Counting them would move the result by 5%.

## 5. Step 3: the API
```http
POST /v1/windows/{windowId}/votes
Authorization: Bearer <voter token>
Idempotency-Key: 6f1c0e5a-...-91             (made on the phone, the same on every retry)
{ "contestant": "C4", "clientTime": "2026-12-08T21:44:58+05:30" }

200 { "status": "counted", "votesUsed": 7, "votesLeft": 3 }
200 { "status": "counted", "votesUsed": 7, "votesLeft": 3, "replayed": true }   (a retry of the same key: the first answer)
409 { "status": "limit_reached", "votesUsed": 10 }
410 { "status": "closed", "closedAt": "2026-12-08T21:45:00+05:30" }

GET /v1/windows/{windowId}/board   -> { "asOf": "...", "counts": {...} }   (from the last checkpoint, cached at the CDN for a few seconds)
POST /admin/windows/{windowId}/open | /close   (producer console; the close time is set by the server)
GET /admin/windows/{windowId}/audit -> totals from a recount of the logs, rejected votes by reason
```
- **The idempotency key is the heart of exactly once at the front:** a retry carries the same key and gets the stored first answer, so the voter can retry safely.
- **`clientTime` is kept for analysis, never for the deadline.**
- **SMS votes** arrive through a gateway (the operator sends "C4" from a phone number); the gateway makes the request id from the operator's message id, so its retries dedupe too.

## 6. Step 4: the data model
| Store | Key | Value | Size and notes |
|---|---|---|---|
| Window config | window id | contestants, limit, open time, close time (set by the server), state | tiny; cached on every edge |
| Dedup set (owner shard) | request id | the first answer | 300 M entries a night, 14.4 GB over 128 shards; in RAM with the log for recovery; dropped after the audit |
| Voter counts (owner shard) | (window, voter) | votes used | 50 M entries, 2 GB |
| Vote log (per shard) | (shard, offset) | request id, voter, contestant, arrival time | 12 GB a night; replicated to 3 zones; the source of truth |
| Batches | (shard, number) | log offsets from–to, counts per contestant | made from the log; can be rebuilt any time |
| Aggregator checkpoint | window | tallies + next batch number per shard | small; written atomically every few seconds |
| Board | window | the counts from the last checkpoint | served through the CDN |

- **Dedup set and counts live with the log on the owner shard:** the decision, the count and the append are one local step, so there's no race between two servers deciding for the same voter.
- **The log is what the audit recounts;** everything else (batches, tallies, board) is derived and can be rebuilt.

## 7. Step 5: the high-level design
```text
 phones / web / SMS gateway
        |  POST /votes (Idempotency-Key)
        v
  [ edges x N ]  auth, window open?, route by hash(voter) ----------------+
        |                                                                  |
        v                                                                  v
 [ owner shard 0 ] [ owner shard 1 ] ... [ owner shard 127 ]   each: dedup set, voter counts, vote log (3 zones)
        |   numbered batches every few seconds (counts per contestant)
        v
 [ aggregator ]  per shard: apply batch n only after n-1, never twice; buffer early ones
        |  checkpoint (tallies + positions) every few seconds
        v
 [ checkpoint store ] ---> [ board API + CDN ] ---> TV graphics, app
        |
 [ audit job ]  recount the logs, compare with the final tally
```
1. **The edges** are stateless: they check the token, check that the window is open (a cached copy; the owner decides for real), and forward to the owner.
2. **The owner** decides with the server's arrival time, dedupes by request id, applies the limit, appends to the replicated log and answers.
3. **Each shard** ships a numbered batch of new counts every few seconds.
4. **The aggregator** applies batches in order per shard, exactly once, and checkpoints.
5. **The board** reads the checkpoint; the final result is the checkpoint after the drain.
6. **The audit** recounts the logs and must match.

## 8. Deep dive: exactly once from the phone to the tally
- **At the front, the request id:** a phone that doesn't hear back retries with the same id; the owner returns the stored first answer. Without it (`NO_REQUEST_DEDUP`), the normal world counted **3,212 extra votes** and, worse, the duplicates used up voters' limits, so **3,030 real votes were rejected**.
- **A duplicate must not touch the count:** `DUP_COUNTS_TOWARDS_LIMIT` rejected the duplicate correctly but still added 1 to the voter's count: 3,030 valid votes rejected, the same people as above.
- **The limit needs one decider per voter:** if each edge kept its own counts (`EDGE_LOCAL_LIMIT`), a voter whose requests were spread over 8 edges could vote up to 80 times: **11,923 over-limit votes**. Routing every request for a voter to one owner makes "check then add" one local step.
- **Off by one:** `count > LIMIT` instead of `count >= LIMIT` let everyone cast 11: **5,181 extra**.
- **The deadline is the server's arrival time:** a vote counts if it arrived at or before the close. Trusting the phone's clock (`CLIENT_CLOCK_DEADLINE`) accepted **2,179 late votes** (phones that claimed an earlier time); using `arrive >= CLOSE` instead of `> CLOSE` (`DEADLINE_EXCLUSIVE`) threw away **365 valid votes** that arrived in the closing second.
- **Inside the pipeline, numbered batches:** the network may deliver a batch twice, late, or out of order. The aggregator keeps, per shard, the number of the next batch it expects:
  - a batch with a smaller number was already applied: ignore it;
  - the expected number: apply it, then apply any buffered batches that now follow;
  - a larger number: buffer it until the gap fills.
  - Applying everything (`NO_BATCH_DEDUP`) more than doubled the tally (+194,603); jumping the mark over a gap (`HWM_SKIPS_GAP`) lost **5,851** votes when the late batch arrived and was ignored as old.
- **Checkpoint the tallies and the positions together:** after a crash, the aggregator loads both and asks the shards to resend from those positions. Restoring old tallies with newer positions (`CHECKPOINT_TALLIES_ONLY`) lost **1,805** votes: the batches between the checkpoint and the crash were never resent.
- **The board reads only the checkpoint:** an in-memory tally goes backwards when a crash rolls the aggregator back (`BOARD_FROM_MEMORY`: **6 drops** seen by viewers). Read from checkpoints, the board can lag by a few seconds but never drops.

## 9. The simulation: a normal night and a finale surge
> **In one line:** 20,000 voters, 158,347 and 173,072 requests, two aggregator crashes, batches delayed, doubled and reordered: every check is zero in both worlds, the final tally equals the truth and a recount of the logs, and all 10 planted bugs fail a check.
>
> **Picture:** a rehearsal with fake voters, a runner who sometimes trips or runs twice, and a counting room that loses power twice.

```java
import java.io.*;
import java.util.*;

// Live TV voting, simulated tick by tick (1 tick = 1 second of the voting window). Deterministic: every random choice comes from seeds.
public class VoteSim {
    enum Bug { NONE, NO_REQUEST_DEDUP, EDGE_LOCAL_LIMIT, LIMIT_OFF_BY_ONE, DUP_COUNTS_TOWARDS_LIMIT, CLIENT_CLOCK_DEADLINE,
               DEADLINE_EXCLUSIVE, NO_BATCH_DEDUP, HWM_SKIPS_GAP, CHECKPOINT_TALLIES_ONLY, BOARD_FROM_MEMORY }
    static final int C = 6, LIMIT = 10, CLOSE = 900, EDGES = 8, SHARDS = 16, ROUND = 5, CKPT = 20, END = CLOSE + 80, RESTART = 15;   // a restart takes 15 ticks before resent batches arrive
    static final int[] CRASH = { 400, 910 };                       // the aggregator dies at these ticks and restarts from its last checkpoint
    static final int[] WEIGHT = { 30, 25, 18, 12, 10, 5 };          // how popular each contestant is
    record Req(long id, int voter, int cand, int sent, int claimed, int arrive, int edge) {}
    record Batch(int shard, int no, int from, int to, long[] counts) {}
    record World(String name, long seed, int voters, double surge, double retry, double late) {}

    static List<Req> generate(World w) {
        Random r = new Random(w.seed()); List<Req> out = new ArrayList<>();
        for (int v = 0; v < w.voters(); v++) {
            int k = 1 + r.nextInt(14);                               // votes this voter tries to cast; 4 in 14 try more than the limit
            for (int n = 0; n < k; n++) {
                int x = r.nextInt(100), cand = 0; while (x >= WEIGHT[cand]) x -= WEIGHT[cand++];
                int sent, claimed;
                if (r.nextDouble() < w.late()) { sent = CLOSE + 1 + r.nextInt(30); claimed = CLOSE - r.nextInt(20); }   // too late, with a clock that says otherwise
                else { sent = r.nextDouble() < w.surge() ? CLOSE - 60 + r.nextInt(64) : r.nextInt(CLOSE); claimed = sent + r.nextInt(5) - 2; }
                long id = (long) v * 100 + n; int arrive = sent + r.nextInt(4);
                out.add(new Req(id, v, cand, sent, claimed, arrive, r.nextInt(EDGES)));
                if (r.nextDouble() < w.retry()) out.add(new Req(id, v, cand, sent, claimed, arrive + 1 + r.nextInt(5), r.nextInt(EDGES)));   // the app retried: same id
            }
        }
        out.sort(Comparator.comparingInt(Req::arrive)); return out;   // stable sort: equal arrivals keep generation order
    }

    static class Result { List<long[]> accepted = new ArrayList<>(); long[] fin = new long[C]; List<long[]> board = new ArrayList<>(); int[] rej = new int[3];
        int batches, dupDeliveries, delayed, buffered, replayed, oldIgnored; }

    static Result run(List<Req> reqs, Bug bug, long seed) {
        Random net = new Random(seed); Result res = new Result();
        Set<Long> seen = new HashSet<>(); Map<Long, Integer> count = new HashMap<>();
        List<List<Integer>> log = new ArrayList<>(); for (int s = 0; s < SHARDS; s++) log.add(new ArrayList<>());
        int[] sentUpTo = new int[SHARDS], nextNo = new int[SHARDS]; List<List<Batch>> made = new ArrayList<>(); for (int s = 0; s < SHARDS; s++) made.add(new ArrayList<>());
        long[] tally = new long[C]; int[] expect = new int[SHARDS]; List<TreeMap<Integer, Batch>> buf = new ArrayList<>(); for (int s = 0; s < SHARDS; s++) buf.add(new TreeMap<>());
        long[] ckTally = new long[C]; int[] ckExpect = new int[SHARDS];
        List<Object[]> inflight = new ArrayList<>();                 // {deliverAt, Batch}
        int qi = 0;
        for (int t = 0; t <= END; t++) {
            for (; qi < reqs.size() && reqs.get(qi).arrive() == t; qi++) {           // 1. the voter-shard owners decide on each request
                Req q = reqs.get(qi);
                boolean late = bug == Bug.CLIENT_CLOCK_DEADLINE ? q.claimed() > CLOSE : bug == Bug.DEADLINE_EXCLUSIVE ? q.arrive() >= CLOSE : q.arrive() > CLOSE;
                if (late) { res.rej[0]++; continue; }
                long key = bug == Bug.EDGE_LOCAL_LIMIT ? (long) q.edge() * 10_000_000L + q.voter() : q.voter();
                if (bug != Bug.NO_REQUEST_DEDUP && seen.contains(q.id())) { res.rej[1]++; if (bug == Bug.DUP_COUNTS_TOWARDS_LIMIT) count.merge(key, 1, Integer::sum); continue; }
                int c = count.getOrDefault(key, 0);
                if (bug == Bug.LIMIT_OFF_BY_ONE ? c > LIMIT : c >= LIMIT) { res.rej[2]++; continue; }
                seen.add(q.id()); count.put(key, c + 1);
                log.get(q.voter() % SHARDS).add(q.cand()); res.accepted.add(new long[] { q.id(), q.cand(), q.arrive() });
            }
            for (int cr : CRASH) if (t == cr) {                                     // 2. a crash: memory is lost, restart from the checkpoint
                tally = ckTally.clone(); for (TreeMap<Integer, Batch> b : buf) b.clear(); inflight.clear();
                if (bug != Bug.CHECKPOINT_TALLIES_ONLY) expect = ckExpect.clone();
                for (int s = 0; s < SHARDS; s++) for (Batch b : made.get(s)) if (b.no() >= expect[s]) { inflight.add(new Object[] { t + RESTART, b }); res.replayed++; }   // shards resend from the checkpoint
            }
            if (t % ROUND == 0) {                                                   // 3. each shard ships what is new as one numbered batch
                for (int s = 0; s < SHARDS; s++) {
                    List<Integer> L = log.get(s); if (sentUpTo[s] == L.size()) continue;
                    long[] cnt = new long[C]; for (int i = sentUpTo[s]; i < L.size(); i++) cnt[L.get(i)]++;
                    Batch b = new Batch(s, nextNo[s]++, sentUpTo[s], L.size(), cnt); sentUpTo[s] = L.size(); made.get(s).add(b); res.batches++;
                    boolean slow = net.nextDouble() < 0.06; if (slow) res.delayed++;
                    inflight.add(new Object[] { t + (slow ? ROUND : 0), b });
                    if (net.nextDouble() < 0.10) { inflight.add(new Object[] { t + ROUND * (1 + net.nextInt(2)), b }); res.dupDeliveries++; }
                }
                List<Object[]> now = new ArrayList<>(), later = new ArrayList<>();
                for (Object[] f : inflight) ((int) f[0] <= t ? now : later).add(f); inflight = later;
                Collections.shuffle(now, net);                                      // the network may reorder what arrives in one round
                for (Object[] f : now) {                                            // 4. the aggregator applies batches exactly once, in order per shard
                    Batch b = (Batch) f[1]; int s = b.shard();
                    if (bug == Bug.NO_BATCH_DEDUP) { add(tally, b); continue; }
                    if (b.no() < expect[s] || buf.get(s).containsKey(b.no())) { res.oldIgnored++; continue; }
                    if (b.no() > expect[s] && bug != Bug.HWM_SKIPS_GAP) { buf.get(s).put(b.no(), b); res.buffered++; continue; }
                    add(tally, b); expect[s] = b.no() + 1;
                    for (Batch n; (n = buf.get(s).remove(expect[s])) != null; expect[s]++) add(tally, n);
                }
                if (bug == Bug.BOARD_FROM_MEMORY) res.board.add(tally.clone());
            }
            if (t % CKPT == 0) {                                                    // 5. checkpoint tallies + per-shard positions together; publish the board from it
                ckTally = tally.clone(); ckExpect = expect.clone();
                if (bug != Bug.BOARD_FROM_MEMORY) res.board.add(ckTally.clone());
            }
        }
        res.fin = tally.clone(); return res;
    }
    static void add(long[] tally, Batch b) { for (int c = 0; c < C; c++) tally[c] += b.counts()[c]; }

    // the truth, written separately: one loop over the requests in arrival order with the plain rules
    static Set<Long> truth(List<Req> reqs) {
        Set<Long> ok = new LinkedHashSet<>(); int[] per = new int[200_000];
        for (Req q : reqs) if (q.arrive() <= CLOSE && !ok.contains(q.id()) && per[q.voter()] < LIMIT) { ok.add(q.id()); per[q.voter()]++; }
        return ok;
    }

    // every check, as numbers; all zero means pass
    static long[] checks(List<Req> reqs, Set<Long> truth, Result r) {
        Map<Long, Integer> candOf = new HashMap<>(); for (Req q : reqs) candOf.put(q.id(), q.cand());
        Set<Long> acc = new HashSet<>(); long dup = 0, late = 0, over = 0;
        for (long[] a : r.accepted) { if (!acc.add(a[0])) { dup++; continue; } if (a[2] > CLOSE) late++; else if (!truth.contains(a[0])) over++; }
        long validRej = 0; for (long id : truth) if (!acc.contains(id)) validRej++;
        long[] tr = new long[C], lg = new long[C]; for (long id : truth) tr[candOf.get(id)]++; for (long[] a : r.accepted) lg[(int) a[1]]++;
        long lostT = 0, extraT = 0, lostL = 0, extraL = 0;
        for (int c = 0; c < C; c++) { lostT += Math.max(0, tr[c] - r.fin[c]); extraT += Math.max(0, r.fin[c] - tr[c]); lostL += Math.max(0, lg[c] - r.fin[c]); extraL += Math.max(0, r.fin[c] - lg[c]); }
        long drops = 0, above = 0;
        for (int i = 0; i < r.board.size(); i++) for (int c = 0; c < C; c++) { if (i > 0 && r.board.get(i)[c] < r.board.get(i - 1)[c]) drops++; if (r.board.get(i)[c] > r.fin[c]) above++; }
        return new long[] { dup, late, over, validRej, lostT, extraT, lostL, extraL, drops, above };
    }
    static String fmt(long[] k) {
        return String.format("dup %,d, late %,d, over-limit %,d, valid rejected %,d, final vs truth lost %,d extra %,d, final vs logs lost %,d extra %,d, board drops %,d, board above final %,d",
            k[0], k[1], k[2], k[3], k[4], k[5], k[6], k[7], k[8], k[9]);
    }
    static boolean pass(long[] k) { for (long x : k) if (x != 0) return false; return true; }

    static void demo() {
        System.out.println("== Demo: one voter, limit " + LIMIT + ", voting closes at tick " + CLOSE);
        List<Req> q = new ArrayList<>();
        for (int n = 0; n < 11; n++) q.add(new Req(700 + n, 7, n % 3, 100 + n * 70, 100 + n * 70, 100 + n * 70 + 1, n % EDGES));
        q.add(3, new Req(701, 7, 1, 170, 170, 175, 5));                       // a retry of vote 701 arriving 4 ticks later on another edge
        q.set(11, new Req(710, 7, 1, 899, 899, 900, 2));                       // the 11th vote arrives exactly at the close
        q.add(new Req(711, 7, 2, 905, 898, 906, 3));                            // sent after the close, with a clock that claims 898
        q.sort(Comparator.comparingInt(Req::arrive));
        Set<Long> seen = new HashSet<>(); int c = 0;
        for (Req r : q) {
            String why = r.arrive() > CLOSE ? "reject: late (arrived " + r.arrive() + " > " + CLOSE + "; the client's clock said " + r.claimed() + ")"
                : seen.contains(r.id()) ? "reject: duplicate request id (a retry; counted once)" : c >= LIMIT ? "reject: limit (" + c + " of " + LIMIT + " used)" : null;
            if (why == null) { seen.add(r.id()); c++; why = "accept -> vote " + c + " of " + LIMIT; }
            System.out.printf("  id %d contestant %d arrives %3d at edge %d: %s%n", r.id(), r.cand(), r.arrive(), r.edge(), why);
        }
    }

    public static void main(String[] args) throws IOException {
        demo();
        World[] worlds = { new World("normal", 109001, 20_000, 0.25, 0.05, 0.02), new World("finale surge", 109002, 20_000, 0.60, 0.15, 0.05) };
        Map<Bug, Integer> failing = new EnumMap<>(Bug.class); Map<Bug, String> first = new EnumMap<>(Bug.class);
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        for (World w : worlds) {
            List<Req> reqs = generate(w); Set<Long> tr = truth(reqs);
            if (dump != null) { dump.println("W " + w.name()); for (Req q : reqs) dump.println("R " + q.id() + " " + q.voter() + " " + q.cand() + " " + q.claimed() + " " + q.arrive()); }
            for (Bug bug : Bug.values()) {
                Result r = run(reqs, bug, w.seed() * 31); long[] k = checks(reqs, tr, r);
                if (dump != null) { dump.println("B " + bug); for (long[] a : r.accepted) dump.println("A " + a[0] + " " + a[1] + " " + a[2]);
                    dump.println("F " + Arrays.toString(r.fin)); for (long[] b : r.board) dump.println("P " + Arrays.toString(b)); dump.println("K " + Arrays.toString(k)); }
                if (bug == Bug.NONE) {
                    long retries = reqs.size() - reqs.stream().map(Req::id).distinct().count(), lateTries = reqs.stream().filter(x -> x.arrive() > CLOSE).count();
                    long atClose = reqs.stream().filter(x -> x.arrive() == CLOSE).count(), last60 = reqs.stream().filter(x -> x.arrive() > CLOSE - 60 && x.arrive() <= CLOSE).count();
                    System.out.printf("%n== World '%s': %,d voters, limit %d, %d edges, %d shards, close at %d, aggregator crashes at %d and %d%n", w.name(), w.voters(), LIMIT, EDGES, SHARDS, CLOSE, CRASH[0], CRASH[1]);
                    System.out.printf("  requests %,d (retries %,d, arriving after the close %,d, exactly at the close %,d, in the last 60 ticks %,d = %.1f%%)%n", reqs.size(), retries, lateTries, atClose, last60, 100.0 * last60 / reqs.size());
                    System.out.printf("  owners: accepted %,d, rejected late %,d, duplicate %,d, over the limit %,d%n", r.accepted.size(), r.rej[0], r.rej[1], r.rej[2]);
                    System.out.printf("  batches %,d (delayed %,d, delivered twice %,d), held until the gap filled %,d, ignored as already applied %,d, resent after crashes %,d%n", r.batches, r.delayed, r.dupDeliveries, r.buffered, r.oldIgnored, r.replayed);
                    System.out.println("  final tally " + Arrays.toString(r.fin) + ", board snapshots " + r.board.size());
                    System.out.println("  checks: " + fmt(k) + (pass(k) ? " -> pass" : " -> FAIL"));
                } else {
                    if (!pass(k)) { failing.merge(bug, 1, Integer::sum); first.putIfAbsent(bug, w.name() + ": " + fmt(k)); }
                    else failing.putIfAbsent(bug, 0);
                }
            }
        }
        if (dump != null) dump.close();
        System.out.println("\n== Planted bugs (each must fail a check)");
        int caught = 0;
        for (Bug b : Bug.values()) { if (b == Bug.NONE) continue; int f = failing.get(b); if (f > 0) caught++;
            System.out.printf("  %-25s worlds failing %d of 2%s%n", b, f, f > 0 ? "; first: " + first.get(b) : " NOT CAUGHT"); }
        System.out.println("  " + caught + "/10 planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== Demo: one voter, limit 10, voting closes at tick 900
  id 700 contestant 0 arrives 101 at edge 0: accept -> vote 1 of 10
  id 701 contestant 1 arrives 171 at edge 1: accept -> vote 2 of 10
  id 701 contestant 1 arrives 175 at edge 5: reject: duplicate request id (a retry; counted once)
  id 702 contestant 2 arrives 241 at edge 2: accept -> vote 3 of 10
  id 703 contestant 0 arrives 311 at edge 3: accept -> vote 4 of 10
  id 704 contestant 1 arrives 381 at edge 4: accept -> vote 5 of 10
  id 705 contestant 2 arrives 451 at edge 5: accept -> vote 6 of 10
  id 706 contestant 0 arrives 521 at edge 6: accept -> vote 7 of 10
  id 707 contestant 1 arrives 591 at edge 7: accept -> vote 8 of 10
  id 708 contestant 2 arrives 661 at edge 0: accept -> vote 9 of 10
  id 709 contestant 0 arrives 731 at edge 1: accept -> vote 10 of 10
  id 710 contestant 1 arrives 900 at edge 2: reject: limit (10 of 10 used)
  id 711 contestant 2 arrives 906 at edge 3: reject: late (arrived 906 > 900; the client's clock said 898)

== World 'normal': 20,000 voters, limit 10, 8 edges, 16 shards, close at 900, aggregator crashes at 400 and 910
  requests 158,347 (retries 7,669, arriving after the close 6,057, exactly at the close 674, in the last 60 ticks 43,405 = 27.4%)
  owners: accepted 133,094, rejected late 6,057, duplicate 6,733, over the limit 12,463
  batches 2,894 (delayed 173, delivered twice 290), held until the gap filled 162, ignored as already applied 285, resent after crashes 48
  final tally [39645, 33639, 23819, 16135, 13258, 6598], board snapshots 50
  checks: dup 0, late 0, over-limit 0, valid rejected 0, final vs truth lost 0 extra 0, final vs logs lost 0 extra 0, board drops 0, board above final 0 -> pass

== World 'finale surge': 20,000 voters, limit 10, 8 edges, 16 shards, close at 900, aggregator crashes at 400 and 910
  requests 173,072 (retries 22,676, arriving after the close 16,286, exactly at the close 1,552, in the last 60 ticks 95,103 = 54.9%)
  owners: accepted 128,437, rejected late 16,286, duplicate 18,885, over the limit 9,464
  batches 2,891 (delayed 177, delivered twice 301), held until the gap filled 150, ignored as already applied 298, resent after crashes 51
  final tally [38749, 31903, 23073, 15204, 13065, 6443], board snapshots 50
  checks: dup 0, late 0, over-limit 0, valid rejected 0, final vs truth lost 0 extra 0, final vs logs lost 0 extra 0, board drops 0, board above final 0 -> pass

== Planted bugs (each must fail a check)
  NO_REQUEST_DEDUP          worlds failing 2 of 2; first: normal: dup 6,242, late 0, over-limit 0, valid rejected 3,030, final vs truth lost 0 extra 3,212, final vs logs lost 0 extra 0, board drops 0, board above final 0
  EDGE_LOCAL_LIMIT          worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 11,923, valid rejected 0, final vs truth lost 0 extra 11,923, final vs logs lost 0 extra 0, board drops 0, board above final 0
  LIMIT_OFF_BY_ONE          worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 5,181, valid rejected 0, final vs truth lost 0 extra 5,181, final vs logs lost 0 extra 0, board drops 0, board above final 0
  DUP_COUNTS_TOWARDS_LIMIT  worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 0, valid rejected 3,030, final vs truth lost 3,030 extra 0, final vs logs lost 0 extra 0, board drops 0, board above final 0
  CLIENT_CLOCK_DEADLINE     worlds failing 2 of 2; first: normal: dup 0, late 2,179, over-limit 1, valid rejected 88, final vs truth lost 0 extra 2,092, final vs logs lost 0 extra 0, board drops 0, board above final 0
  DEADLINE_EXCLUSIVE        worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 0, valid rejected 365, final vs truth lost 365 extra 0, final vs logs lost 0 extra 0, board drops 0, board above final 0
  NO_BATCH_DEDUP            worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 0, valid rejected 0, final vs truth lost 0 extra 194,603, final vs logs lost 0 extra 194,603, board drops 0, board above final 0
  HWM_SKIPS_GAP             worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 0, valid rejected 0, final vs truth lost 5,851 extra 0, final vs logs lost 5,851 extra 0, board drops 0, board above final 0
  CHECKPOINT_TALLIES_ONLY   worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 0, valid rejected 0, final vs truth lost 1,805 extra 0, final vs logs lost 1,805 extra 0, board drops 0, board above final 0
  BOARD_FROM_MEMORY         worlds failing 2 of 2; first: normal: dup 0, late 0, over-limit 0, valid rejected 0, final vs truth lost 0 extra 0, final vs logs lost 0 extra 0, board drops 6, board above final 0
  10/10 planted bugs caught
```

**Reading the output:**
- **The demo** is one voter: the retry of `701` is counted once, vote 11 is refused by the limit even though it arrived in time, and `711` is refused as late although the phone claimed 898.
- **The normal world:** of 158,347 requests, 133,094 were accepted; 6,057 arrived after the close, 6,733 were retries, 12,463 were over the limit. 162 batches arrived before the batch they follow and waited in the buffer; 285 copies were ignored as already applied; 48 batches were resent after the two crashes.
- **The finale surge:** 54.9% of requests in the last minute and three times the retries; the same zeros.
- **The bugs** fall into three groups: wrong decisions at the owner (dedup, limit, deadline), wrong arithmetic in the aggregator (batches twice or lost), and a board that went backwards.

**The independent check in Python (`xcheck.py`):**
```python
# Independent check of VoteSim's dump in Python: rebuilds the truth from the raw requests (arrival order, deadline by the
# server's clock, one vote per request id, at most 10 per voter), then recomputes every check number from the accepted
# list, the final tally and the board snapshots, and compares them with the numbers the Java program printed.
import sys, collections
CLOSE, LIMIT, C = 900, 10, 6
runs, world, reqs = 0, None, []
equal = True; out = []
def checks(reqs, acc, fin, board):
    truth, per = {}, collections.Counter()
    for rid, voter, cand, claimed, arrive in reqs:          # the dump is in arrival order already
        if arrive <= CLOSE and rid not in truth and per[voter] < LIMIT: truth[rid] = cand; per[voter] += 1
    ids = [a[0] for a in acc]; first = set(); dup = late = over = 0
    for rid, cand, arrive in acc:
        if rid in first: dup += 1; continue
        first.add(rid)
        if arrive > CLOSE: late += 1
        elif rid not in truth: over += 1
    valid = sum(1 for rid in truth if rid not in first)
    tr = collections.Counter(truth.values()); lg = collections.Counter(a[1] for a in acc)
    lostT = sum(max(0, tr[c] - fin[c]) for c in range(C)); extraT = sum(max(0, fin[c] - tr[c]) for c in range(C))
    lostL = sum(max(0, lg[c] - fin[c]) for c in range(C)); extraL = sum(max(0, fin[c] - lg[c]) for c in range(C))
    drops = sum(1 for i in range(1, len(board)) for c in range(C) if board[i][c] < board[i - 1][c])
    above = sum(1 for b in board for c in range(C) if b[c] > fin[c])
    return [dup, late, over, valid, lostT, extraT, lostL, extraL, drops, above], tr
def flush():
    global runs, equal
    if bug is None: return
    k, tr = checks(reqs, acc, fin, board); same = k == javak; equal &= same; runs += 1
    extra = f', final = Python truth {[tr[c] for c in range(C)] == fin}' if bug == 'NONE' else ''
    out.append(f'{world:13} {bug:25} accepted {len(acc):>7,} board {len(board)} checks {k} java {"equal" if same else "DIFFERENT"}{extra}')
bug = None
for line in open(sys.argv[1]):
    t, *rest = line.split(' ', 1); rest = rest[0].strip() if rest else ''
    if t == 'W': flush(); bug = None; world = rest; reqs = []
    elif t == 'R': reqs.append(tuple(map(int, rest.split())))
    elif t == 'B': flush(); bug = rest; acc, board = [], []
    elif t == 'A': acc.append(tuple(map(int, rest.split())))
    elif t == 'F': fin = [int(x) for x in rest.strip('[]').split(', ')]
    elif t == 'P': board.append([int(x) for x in rest.strip('[]').split(', ')])
    elif t == 'K': javak = [int(x) for x in rest.strip('[]').split(', ')]
flush()
print('\n'.join(out)); print(f'runs {runs}, all equal: {equal}')
```

Its output on the dump of all 22 runs (2 worlds × the correct version and 10 bugs):

```text
normal        NONE                      accepted 133,094 board 50 checks [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] java equal, final = Python truth True
normal        NO_REQUEST_DEDUP          accepted 136,306 board 50 checks [6242, 0, 0, 3030, 0, 3212, 0, 0, 0, 0] java equal
normal        EDGE_LOCAL_LIMIT          accepted 145,017 board 50 checks [0, 0, 11923, 0, 0, 11923, 0, 0, 0, 0] java equal
normal        LIMIT_OFF_BY_ONE          accepted 138,275 board 50 checks [0, 0, 5181, 0, 0, 5181, 0, 0, 0, 0] java equal
normal        DUP_COUNTS_TOWARDS_LIMIT  accepted 130,064 board 50 checks [0, 0, 0, 3030, 3030, 0, 0, 0, 0, 0] java equal
normal        CLIENT_CLOCK_DEADLINE     accepted 135,186 board 50 checks [0, 2179, 1, 88, 0, 2092, 0, 0, 0, 0] java equal
normal        DEADLINE_EXCLUSIVE        accepted 132,729 board 50 checks [0, 0, 0, 365, 365, 0, 0, 0, 0, 0] java equal
normal        NO_BATCH_DEDUP            accepted 133,094 board 50 checks [0, 0, 0, 0, 0, 194603, 0, 194603, 0, 0] java equal
normal        HWM_SKIPS_GAP             accepted 133,094 board 50 checks [0, 0, 0, 0, 5851, 0, 5851, 0, 0, 0] java equal
normal        CHECKPOINT_TALLIES_ONLY   accepted 133,094 board 50 checks [0, 0, 0, 0, 1805, 0, 1805, 0, 0, 0] java equal
normal        BOARD_FROM_MEMORY         accepted 133,094 board 197 checks [0, 0, 0, 0, 0, 0, 0, 0, 6, 0] java equal
finale surge  NONE                      accepted 128,437 board 50 checks [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] java equal, final = Python truth True
finale surge  NO_REQUEST_DEDUP          accepted 137,742 board 50 checks [16661, 0, 0, 7356, 0, 9305, 0, 0, 0, 0] java equal
finale surge  EDGE_LOCAL_LIMIT          accepted 136,829 board 50 checks [0, 0, 8392, 0, 0, 8392, 0, 0, 0, 0] java equal
finale surge  LIMIT_OFF_BY_ONE          accepted 132,568 board 50 checks [0, 0, 4131, 0, 0, 4131, 0, 0, 0, 0] java equal
finale surge  DUP_COUNTS_TOWARDS_LIMIT  accepted 121,081 board 50 checks [0, 0, 0, 7356, 7356, 0, 0, 0, 0, 0] java equal
finale surge  CLIENT_CLOCK_DEADLINE     accepted 134,129 board 50 checks [0, 5878, 2, 188, 0, 5692, 0, 0, 0, 0] java equal
finale surge  DEADLINE_EXCLUSIVE        accepted 127,566 board 50 checks [0, 0, 0, 871, 871, 0, 0, 0, 0, 0] java equal
finale surge  NO_BATCH_DEDUP            accepted 128,437 board 50 checks [0, 0, 0, 0, 0, 162101, 0, 162101, 0, 0] java equal
finale surge  HWM_SKIPS_GAP             accepted 128,437 board 50 checks [0, 0, 0, 0, 3652, 0, 3652, 0, 0, 0] java equal
finale surge  CHECKPOINT_TALLIES_ONLY   accepted 128,437 board 50 checks [0, 0, 0, 0, 970, 0, 970, 0, 0, 0] java equal
finale surge  BOARD_FROM_MEMORY         accepted 128,437 board 197 checks [0, 0, 0, 0, 0, 0, 0, 0, 6, 0] java equal
runs 22, all equal: True
```

- Every one of the 22 lines equals the Java numbers, and both correct runs have a final tally equal to the Python truth.

## 10. Deep dive: hot counters and the peak
- **The problem:** the favourite gets 30% of votes. A single `UPDATE tally SET n = n + 1` row takes a few thousand writes a second; at the peak it would need 300,000.
- **Fix 1: batch.** Count locally on each shard and send one batch every few seconds: the tally store sees 128 writes a second whatever the vote rate. This is what the simulation does.
- **Fix 2: stripe.** Keep N sub-counters (`favourite#0` … `favourite#63`), add to a random one, sum them to read. Good when you must write per vote.
- **Fix 3 inside one process: `LongAdder`.** It is striping built into the JDK: each thread adds to its own cell, and `sum()` adds the cells (section 11 times it).
- **Prepare for the peak:** pre-scale the edges and shards before the show (don't wait for autoscaling, which reacts in minutes), warm caches with the window config, and load-test at 1.5× the expected peak.
- **Shed politely:** if overloaded, an edge answers "busy, retry in 2 s" with jitter and the same request id, rather than timing out; the phone retries and dedup makes it safe.

## 11. Deep dive: the costs, timed
```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// Times the hot pieces: 8 threads adding to one contestant's counter three ways, and the owner's per-request work.
public class VoteBench {
    static final int THREADS = 8, PER = 2_000_000;
    static double time(Runnable body) throws Exception {
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            ExecutorService ex = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) fs.add(ex.submit(() -> { go.await(); body.run(); return null; }));
            long t0 = System.nanoTime(); go.countDown(); for (Future<?> f : fs) f.get(); long t1 = System.nanoTime(); ex.shutdown();
            best = Math.min(best, (t1 - t0) / 1e6);
        }
        return best;
    }
    public static void main(String[] args) throws Exception {
        AtomicLong a = new AtomicLong(); LongAdder la = new LongAdder(); AtomicLongArray stripes = new AtomicLongArray(64 * 16);
        double ta = time(() -> { for (int i = 0; i < PER; i++) a.incrementAndGet(); });
        double tl = time(() -> { for (int i = 0; i < PER; i++) la.increment(); });
        double ts = time(() -> { int s = (int) (Thread.currentThread().threadId() % 64) * 16; for (int i = 0; i < PER; i++) stripes.incrementAndGet(s); });
        long sum = 0; for (int i = 0; i < 64; i++) sum += stripes.get(i * 16);
        System.out.printf("8 threads x %,d increments of one counter (best of 5):%n", PER);
        System.out.printf("  AtomicLong: %.1f ms (%.1f M/s)%n  LongAdder: %.1f ms (%.1f M/s)%n  64 padded stripes: %.1f ms (%.1f M/s)%n",
            ta, THREADS * PER / ta / 1e3, tl, THREADS * PER / tl / 1e3, ts, THREADS * PER / ts / 1e3);
        System.out.println("  totals equal: " + (a.get() == la.sum() && la.sum() == sum && sum == 5L * THREADS * PER));
        // the owner's work per request: dedup set + per-voter count + log append, single thread
        Random r = new Random(1); int n = 1_000_000; long[] ids = new long[n]; int[] voter = new int[n];
        for (int i = 0; i < n; i++) { voter[i] = r.nextInt(150_000); ids[i] = (long) voter[i] * 100 + r.nextInt(12); }
        double best = Double.MAX_VALUE; int acc = 0;
        for (int round = 0; round < 7; round++) {
            HashSet<Long> seen = new HashSet<>(); HashMap<Integer, Integer> cnt = new HashMap<>(); int[] log = new int[n]; int m = 0;
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) { if (seen.contains(ids[i])) continue; int c = cnt.getOrDefault(voter[i], 0); if (c >= 10) continue; seen.add(ids[i]); cnt.put(voter[i], c + 1); log[m++] = i; }
            best = Math.min(best, (System.nanoTime() - t0) / (double) n); acc = m;
        }
        System.out.printf("owner decision (dedup + limit + append), 1,000,000 requests: %.1f ns each, accepted %,d%n", best, acc);
    }
}
```

Real output (JDK 21):

```text
8 threads x 2,000,000 increments of one counter (best of 5):
  AtomicLong: 229.9 ms (69.6 M/s)
  LongAdder: 17.6 ms (908.7 M/s)
  64 padded stripes: 9.7 ms (1654.8 M/s)
  totals equal: true
owner decision (dedup + limit + append), 1,000,000 requests: 139.8 ns each, accepted 766,514
```

- One `AtomicLong` hit by 8 threads: **225–248 ms** for 16 million increments. Every increment fights for the same cache line.
- `LongAdder`: **17.0–20.5 ms**, more than ten times faster: the threads write to different cells.
- 64 padded stripes in an `AtomicLongArray` (each 16 longs apart, so on different cache lines): **9.3–14.1 ms**, a little faster than `LongAdder` here because each thread has its stripe from the start (`LongAdder` creates cells only after it sees contention).
- The owner's whole decision (dedup set lookup, count, append) for one request: **114–160 ns** in one thread. That's 6 to 9 million a second per core in memory; the real limit per shard is the replicated log write, which is why the estimate uses 25,000 a second.

## 12. Deep dive: fairness, bots and the audit
- **One person, one limit:** tie the limit to a verified identity (a signed-in account with a verified phone number), not to a device or IP; for SMS, to the sending number.
- **Bots and SIM farms:** rate-limit sign-ups, score accounts (age, device, behaviour), and count suspicious votes separately so they can be excluded with a published rule rather than silently.
- **Audit:** the logs keep every accepted vote with its arrival time; rejected requests are logged with their reason. The recount must equal the announced result; the simulation's "final vs logs" check is that recount.
- **Close exactly:** the server stamps the close; requests already in flight that arrived before it count. Announce the rule ("votes received by 21:45:00").
- **Show percentages with a delay** if the producer doesn't want the board to influence late voters.

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| Phone loses the answer | It retries with the same request id | Dedup set returns the first answer |
| Edge dies | Requests go to another edge | Edges are stateless |
| Owner shard dies | Its voters can't vote for a few seconds | A replica takes over from the replicated log; dedup set and counts rebuilt from the log |
| Batch lost, doubled or reordered | Tally wrong if applied naively | Numbered batches, next expected number, buffer |
| Aggregator crashes | Memory lost | Checkpoint of tallies + positions; replay from positions |
| Board rolls back | Viewers see counts drop | Board reads only checkpoints |
| Clock skew on phones | Late votes claim to be early | Deadline by server arrival time |
| Overload at the peak | Timeouts, people tap again | Pre-scaling, "retry in 2 s" with jitter, idempotency |
| A zone goes down | A third of capacity lost | Logs in 3 zones; 2x headroom |

## 14. Java built-ins used today, explained
| Built-in | What it does inside | Cost |
|---|---|---|
| `HashSet<Long>` | A `HashMap` with a dummy value; a boxed `Long` per entry | O(1) average; about 48 bytes per id |
| `HashMap.merge(k, 1, Integer::sum)` | Finds the bucket once and adds or inserts | O(1) average |
| `TreeMap<Integer, Batch>` | A red-black tree; `remove(key)` returns the value or null | O(log n) |
| `Collections.shuffle(list, rnd)` | Fisher–Yates from the end, swapping with a random earlier index | O(n) |
| `AtomicLong.incrementAndGet` | A CAS loop (or one atomic add instruction) on one memory word | Slow when many threads share it |
| `LongAdder` | A base value plus an array of padded cells; contended threads pick their own cell | Fast adds, `sum()` is O(cells) |
| `AtomicLongArray` | Atomic operations on each element of a `long[]` | Like `AtomicLong` per slot |
| `List.sort(Comparator.comparingInt(...))` | TimSort, **stable**: equal arrival times keep their order | O(n log n) |

## 15. Common mistakes
- Deduping by (voter, contestant, minute) instead of a request id: two real votes for the same contestant in a minute become one.
- Counting a vote before it's durable: a crash loses votes that the phone was told were counted.
- Deciding the limit on several servers at once (edges or replicas) without one owner per voter.
- Using the phone's timestamp for the deadline.
- Updating one counter row per vote.
- Applying batches by "add whatever arrives".
- Checkpointing the tallies and the positions at different times.
- Publishing the board from memory and watching it go backwards after a restart.
- Forgetting that retries also count against capacity at the peak.

## 16. Every-corner checklist
- [ ] A request id made on the phone, reused on every retry, stored with the first answer.
- [ ] One owner per voter decides deadline, dedup and limit in one local step.
- [ ] A duplicate changes nothing (not the count, not the log).
- [ ] Deadline: server arrival time, inclusive of the close second, announced.
- [ ] Accepted only after the log append is replicated.
- [ ] Batches numbered per shard; aggregator: ignore older, apply expected, buffer newer.
- [ ] Checkpoint tallies and positions together; replay from positions.
- [ ] Board from checkpoints only; it may lag, never drop.
- [ ] Final result after the drain; audit recount equals it.
- [ ] Pre-scaled for the peak; polite shedding with retry hints.
- [ ] Limit tied to a verified identity; suspicious votes counted separately.

## 17. Interview questions with answers
1. **How do you count each vote exactly once?** Idempotency key per vote at the front (dedup at the owner, stored first answer), and numbered batches with a per-shard next-expected number at the back; checkpoints that save tallies and positions together.
2. **How do you enforce 10 votes per person at a million votes a second?** Shard voters by id to owners; each owner checks and increments its own voters' counts locally, so there's no cross-server race. 128 shards make it about 8,000 a second each.
3. **Why not just use a database counter?** The favourite's row would need 300,000 updates a second; batch per shard or stripe the counter.
4. **Which clock decides the deadline?** The server's at arrival. Phones can be wrong or lie.
5. **What if the aggregator crashes?** Restart from the checkpoint and replay batches from its positions; logs are durable, so nothing is lost and nothing doubles.
6. **Why can the board go backwards and how do you prevent it?** If it reads in-memory state that a crash rolls back; read only checkpoints.
7. **How do you make the result auditable?** Keep every accepted vote in the replicated log with its arrival time, log rejections with reasons, and recount after the show.
8. **How do you handle SMS votes?** A gateway turns each message into a request with an id from the operator's message id, voter = phone number; the same pipeline.
9. **What would you do with bots?** Verified identity for the limit, scoring, and counting suspicious votes separately with a published rule.
10. **How fast is the result after the close?** One batch period, plus the slowest delivery, plus one checkpoint: about 40 seconds in the estimate; a crash adds its restart time.

## 18. Scenario-based questions
1. **"The producer extends voting by 2 minutes, live."** The server updates the window's close time; owners read it before deciding. Votes rejected as late in the meantime? There are none if the change is made before the original close.
2. **"A shard's primary dies in the final minute."** The replica takes over from the replicated log and rebuilds the dedup set and counts from it; phones retry with the same ids and get the stored answers. Votes the phone never heard back about are retried and counted once.
3. **"Newspapers say contestant B was robbed."** Run the audit: recount the logs, show rejections by reason (late, over-limit, duplicate), and compare with the announced numbers.
4. **"We want to show live percentages every second."** Checkpoint every second (small: 6 numbers plus 128 positions), cache the board at the CDN for a second.
5. **"Votes cost ₹1 each by SMS."** Charging must be exactly once too: charge only accepted votes, with the vote's request id as the payment idempotency key (Day 17's payment system).
6. **"Give each voter a receipt they can check."** Return the request id and log offset; a lookup page shows "your vote X was counted" from the log.

## 19. Practice tasks and quick revision
**Practice:** [day-109-practice-problems.md](day-109-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: the owner's decision, the per-voter limit with retries, the deadline, applying numbered batches, checkpoint and replay, and a board that never drops.

**Tasks:**
1. Add an owner-shard failover: a replica rebuilds the dedup set and counts from the log, and phones retry; check nothing doubles.
2. Make the limit "10 per contestant" instead of "10 in total" and see which checks change.
3. Add SMS votes with their own retry pattern (the operator resends after 30 s).
4. Stripe the favourite's counter in a database model and measure the writes per stripe.
5. Add a producer "extend by 2 minutes" command during the surge.

**Quick revision:**
- Request id from the phone; dedup at the owner; a duplicate changes nothing.
- One owner per voter: deadline (server arrival, inclusive), dedup, limit, append.
- Numbered batches: older ignore, expected apply, newer buffer.
- Checkpoint tallies + positions together; replay; the board reads checkpoints.
- Hot counter: batch, stripe, `LongAdder`.
