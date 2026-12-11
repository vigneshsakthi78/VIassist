# System Design Day 22: Design a real-time leaderboard and trending top-K (requirements, estimates, API, data model, high-level design, sorted sets and how "what's my rank?" is answered in O(log n), ties, a Fenwick-tree leaderboard checked against brute force, sharding with scatter-gather, friend and time-window leaderboards, trending hashtags with time buckets and a "rising" score, count-min sketch and space-saving for huge streams, the streaming pipeline, cheating, failures)

**Goal:**
- Design two systems interviewers love to ask together: a **game leaderboard** (top 100, my rank, players around me, friends, this week) and **trending top-K** (top hashtags or searches in the last few minutes).
- Understand the one data structure behind each: a **sorted set** (keeps players ordered by score so rank is fast) and a **counter over a sliding window** (with a small approximate sketch when the number of distinct keys is huge).
- Size it with numbers and answer the follow-ups: 100 million players, ties, sharding, cheating, a node crash, a burst from a celebrity post.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 with fixed inputs or fixed random seeds, and the real outputs are pasted under it: the estimates, a Fenwick-tree leaderboard whose rank was compared with a full scan 5,713 times, a sharded leaderboard compared with one big set 300 times, a sliding-window trending counter, and count-min sketch vs space-saving on a 1,000,000-event skewed stream.
- Redis facts are as I know them from its documentation, not re-read online today: a sorted set (`ZADD`, `ZINCRBY`, `ZREVRANK`, `ZREVRANGE ... WITHSCORES`, `ZCOUNT`) is a skip list plus a hash table, add and rank are O(log n), and members with equal scores are ordered by member name (byte order). The count-min sketch is from Cormode and Muthukrishnan (2005) and space-saving from Metwally, Agrawal and El Abbadi (2005), as I remember them.

---

## 1. The problem
> **In one line:** keep millions of scores ordered so "top 100" and "what is my rank?" answer in milliseconds, and find what is popular right now in a stream too big to count exactly.
>
> **Picture:** a school sports day. The scoreboard shows the top 10 runners, every kid wants to know "what place am I?", and the head teacher wants to know which game is getting the most cheers in the last 5 minutes.

Why it's hard:
- Sorting 100 million scores on every request is far too slow; the order must be **kept up to date as scores change**.
- "My rank" needs to know **how many players are above me**, not just the top few.
- Scores change thousands of times a second, and reads are even more frequent.
- For trending, there may be **tens of millions of distinct keys** per hour; keeping an exact counter for each one is expensive, and "trending" means **rising fast**, not just "big".

## 2. Key definitions
> **In one line:** the words this day uses, in plain language.
>
> **Picture:** the sticker sheet before a craft lesson.

| Term | Meaning in plain words |
|---|---|
| Leaderboard | A list of players ordered by score, highest first. |
| Rank | Your place: 1 + the number of players with a strictly higher score (so ties share a place). |
| Dense vs competition rank | Competition rank: 1, 2, 2, 4 (skip after a tie). Dense rank: 1, 2, 2, 3. Today uses competition rank. |
| Sorted set | A set where each member has a score and members are kept ordered by score (Redis `ZSET`). |
| Skip list | A linked list with "express lanes" on top, so searching skips most nodes: O(log n) expected. |
| Fenwick tree (binary indexed tree) | An array that answers "how many items are ≤ x?" and accepts "+1 at x" in O(log range). |
| Top-K | The K items with the biggest counts or scores. |
| Heavy hitter | An item that makes up a large share of a stream. |
| Sliding window | "The last 5 minutes", moving forward as time passes. |
| Bucket | One small slice of time (e.g. 1 minute) with its own counts; a window = several buckets. |
| Count-min sketch | A small table of counters with several hash functions; estimates any key's count and never under-counts. |
| Space-saving | Keeps only k counters; a new key replaces the smallest counter and inherits its count. |
| Scatter-gather | Ask every shard, then combine the answers. |
| Cheating / score validation | Checking that a submitted score is possible before it reaches the board. |

## 3. Step 1: requirements
> **In one line:** agree what the boards show and how fresh they must be before drawing boxes.
>
> **Picture:** asking the teacher "is the scoreboard for today or the whole year?" before painting it.

Functional (leaderboard):
- Submit a score (or add points) for a player after a match.
- Show the global top N (e.g. top 100) with scores.
- Show **my rank** and score, and the players **around me** (5 above, 5 below).
- Friends leaderboard; daily / weekly / season boards that reset.

Functional (trending):
- Count events (hashtags, searches, products viewed).
- Show the top K (e.g. 10) for the last 5 minutes / 1 hour, globally and per country.

Non-functional:
- Reads p99 under ~50 ms; a new score shows on the board within ~1 second.
- Very read-heavy; must survive a node crash without losing the season.
- Trending can be **approximate** (nobody notices if a count is 1% off), but the top items must be right.

Out of scope (say so): matchmaking, payments, the game itself.

## 4. Step 2: estimates
> **In one line:** turn assumptions into requests per second and memory.
>
> **Picture:** counting the runners before buying the medals.

```java
public class LeaderboardEstimates {                                      // back-of-envelope; every input is an assumption printed with it
    public static void main(String[] args) {
        long players = 100_000_000L;            // players with a score this season (assumed)
        long dau = 20_000_000L;                 // daily active players (assumed)
        double gamesPerDay = 8;                 // score updates per active player per day (assumed)
        double peakFactor = 4;                  // peak hour vs average (assumed)
        double readsPerUpdate = 5;              // leaderboard / rank views per score update (assumed)
        int bytesPerEntry = 100;                // sorted-set entry: member id + score + skiplist and hash overhead (rough, assumed)
        double avgWrites = dau * gamesPerDay / 86_400, peakWrites = avgWrites * peakFactor;
        System.out.printf("score updates: average %,.0f/s, peak %,.0f/s%n", avgWrites, peakWrites);
        System.out.printf("rank/top reads at peak: %,.0f/s%n", peakWrites * readsPerUpdate);
        System.out.printf("one global sorted set: %,d entries x %d B = %.1f GB in memory%n", players, bytesPerEntry, players * bytesPerEntry / 1e9);
        long friendsPerPlayer = 200;
        System.out.printf("friend leaderboards computed on read: %d score lookups per view%n", friendsPerPlayer);
        long hashtagsPerSec = 500_000; int distinctPerHour = 50_000_000; int cmsWidth = 2_000_000, cmsDepth = 5;
        System.out.printf("trending: %,d hashtag events/s; exact counts for %,d distinct tags/hour = %.1f GB (40 B each) vs a count-min sketch %d x %,d x 4 B = %.0f MB%n",
            hashtagsPerSec, distinctPerHour, distinctPerHour * 40 / 1e9, cmsDepth, cmsWidth, cmsDepth * (double) cmsWidth * 4 / 1e6);
    }
}
```

Real output (JDK 21):

```text
score updates: average 1,852/s, peak 7,407/s
rank/top reads at peak: 37,037/s
one global sorted set: 100,000,000 entries x 100 B = 10.0 GB in memory
friend leaderboards computed on read: 200 score lookups per view
trending: 500,000 hashtag events/s; exact counts for 50,000,000 distinct tags/hour = 2.0 GB (40 B each) vs a count-min sketch 5 x 2,000,000 x 4 B = 40 MB
```

What the numbers say:
- ~7,400 writes/s and ~37,000 reads/s at peak: **one** Redis node handles this order of load (it is roughly 100,000 simple ops/s per node as commonly quoted; treat that as an assumption), but we want replicas for reads and failover.
- 10 GB for one global sorted set fits in RAM on one machine, but it is big for one key: failover, backups and resharding get slow. That is why we discuss sharding in section 11.
- Trending: an exact counter map per hour is ~2 GB per window per region; a count-min sketch is ~40 MB. Exact is still doable for one hour on one big machine; the sketch matters when you need many windows, many regions, or many dimensions (country × category).

## 5. Step 3: the API
> **In one line:** a few small endpoints.
>
> **Picture:** the buttons on the scoreboard remote.

```text
POST /v1/scores                 {matchId, playerId, points, signature}   -> 202 Accepted
GET  /v1/boards/{boardId}/top?n=100                                      -> [{rank, playerId, name, score}]
GET  /v1/boards/{boardId}/players/{playerId}?around=5                    -> {rank, score, neighbours:[...]}
GET  /v1/boards/{boardId}/friends/{playerId}                             -> [{rank, playerId, score}]
POST /v1/events                 {type:"hashtag", key:"#budget", country:"IN", ts}  (batched by the producer)
GET  /v1/trending?window=5m&country=IN&k=10                              -> [{key, count, score}]
```

- `boardId` names the board and period, e.g. `global:season-7`, `global:week-2026-49`, `country-IN:day-2026-12-05`.
- `matchId` makes score submission **idempotent**: the same match result sent twice adds points once.

## 6. Step 4: the data model
> **In one line:** a sorted set per board in memory, plus a durable store of the facts it was built from.
>
> **Picture:** the scoreboard on the wall (fast to read) and the referee's notebook (the truth, used to rebuild the board).

| Store | Key / table | Contents |
|---|---|---|
| Redis sorted set | `lb:{boardId}` | member = playerId, score = points |
| Redis hash (optional) | `player:{id}` | name, avatar, country (for showing the board) |
| Database (durable) | `match_results(match_id PK, player_id, points, created_at)` | every accepted result; the source of truth |
| Database | `season_totals(board_id, player_id, total)` | periodic snapshot to rebuild the sorted set fast |
| Stream (Kafka) | topic `score-events`, key = playerId | accepted results flowing to the board updaters |
| Trending | per minute: `trend:{country}:{minute}` counts | sketch or hash of counts per bucket, expires after the longest window |

The board is a **derived view**: if Redis is lost, replay `season_totals` + recent `match_results` to rebuild it.

## 7. Step 5: the high-level design
> **In one line:** validate scores, write them durably, stream them to the board updaters; serve reads from the in-memory boards.
>
> **Picture:** the referee checks the race, writes the result in the notebook, then a helper runs to update the scoreboard.

```text
 game servers --POST /scores--> Score API --(validate, dedupe by matchId)--> DB match_results
                                    |                                               |
                                    +--> Kafka score-events (key=playerId) ---------+
                                                    |
                                        Board updater workers --ZINCRBY--> Redis sorted sets (primary + replicas)
                                                                                    ^
 clients --GET top / my rank--> Leaderboard API (+ short cache for top 100) --------+

 apps --events--> Kafka events --> stream job (per-minute counts per key, top-K per bucket) --> trending store --> Trending API (cached 10-30 s)
```

Why this shape:
- The game server, not the phone, submits the result (the client can't be trusted, section 15).
- Writing to the DB first means the board can always be rebuilt.
- Kafka keyed by player keeps each player's updates in order and lets updaters scale out.
- The global top 100 is the same for everyone: cache it for a second or two and most reads never touch Redis.

## 8. Deep dive: sorted sets and how rank is fast
> **In one line:** keep players ordered all the time, and keep counts in the structure so "how many are above me?" is a short walk, not a full scan.
>
> **Picture:** a library with a sign at every shelf saying how many books are on it, so to find book number 5,000 you hop shelf to shelf instead of counting every book.

How Redis does it (as I know it):
- A **hash table** maps member → score (so "what is Asha's score?" is O(1)).
- A **skip list** keeps members ordered by (score, member). Each express-lane link stores its **span** (how many nodes it jumps over). To find a rank, walk down from the top lane and add up spans: O(log n) expected.
- `ZINCRBY lb 50 asha` = look up the score, remove the node, insert it at the new place: O(log n).
- `ZREVRANK lb asha` = rank from the top, 0-based. `ZREVRANGE lb 0 99 WITHSCORES` = top 100: O(log n + 100).
- Ties: Redis orders equal scores by member name, so `ZREVRANK` gives tied players **different** ranks. `ZREVRANGE` reverses the whole order, so among equal scores the names come out in **descending** order (as I know it). The programs below use "score high first, then name A→Z" instead; whatever you pick, write it down. If the product wants "tied players share a place", compute `ZCOUNT lb (score +inf` (players strictly above) + 1.

A from-scratch version with the same idea (counts kept per score so rank is a short walk), checked against a full scan:

```java
import java.util.*;                                                     // TreeMap, TreeSet, Random

public class RankLeaderboard {                                          // top-N and "what's my rank" in O(log n), checked against brute force
    static final int MAX_SCORE = 1_000_000;
    final long[] fen = new long[MAX_SCORE + 2];                         // Fenwick tree: how many players have each score
    final TreeMap<Integer, TreeSet<String>> byScore = new TreeMap<>(Comparator.reverseOrder()); // highest score first
    final Map<String, Integer> score = new HashMap<>();

    void fenAdd(int s, long d) { for (int i = s + 1; i < fen.length; i += i & -i) fen[i] += d; }   // O(log MAX)
    long fenCountUpTo(int s) { long c = 0; for (int i = s + 1; i > 0; i -= i & -i) c += fen[i]; return c; } // players with score <= s
    void set(String user, int s) {
        Integer old = score.put(user, s);
        if (old != null) { fenAdd(old, -1); byScore.get(old).remove(user); if (byScore.get(old).isEmpty()) byScore.remove(old); }
        fenAdd(s, +1); byScore.computeIfAbsent(s, k -> new TreeSet<>()).add(user);
    }
    void incr(String user, int d) { set(user, Math.min(MAX_SCORE, score.getOrDefault(user, 0) + d)); }
    long rank(String user) { int s = score.get(user); return score.size() - fenCountUpTo(s) + 1; } // 1 + players strictly above: ties share a rank
    List<String> top(int n) {                                           // walk from the highest score; equal scores by name
        List<String> out = new ArrayList<>();
        for (var e : byScore.entrySet()) for (String u : e.getValue()) { if (out.size() == n) return out; out.add(u + ":" + e.getKey()); }
        return out;
    }

    public static void main(String[] args) {
        RankLeaderboard lb = new RankLeaderboard();
        lb.set("asha", 900); lb.set("ravi", 1200); lb.set("meena", 900); lb.set("dev", 400); lb.incr("dev", 600);
        System.out.println("top 3: " + lb.top(3));
        System.out.println("ranks: ravi=" + lb.rank("ravi") + " dev=" + lb.rank("dev") + " asha=" + lb.rank("asha") + " meena=" + lb.rank("meena") + "  (asha and meena tie at 900: both rank 3)");

        Random r = new Random(22); RankLeaderboard x = new RankLeaderboard(); Map<String, Integer> ref = new HashMap<>(); int checks = 0, bad = 0;
        for (int t = 0; t < 20_000; t++) {                              // random updates, compared with a slow scan
            String u = "u" + r.nextInt(2_000); int op = r.nextInt(3);
            if (op == 0) { int s = r.nextInt(5_000); x.set(u, s); ref.put(u, s); }
            else if (op == 1) { int d = r.nextInt(300); x.incr(u, d); ref.put(u, Math.min(MAX_SCORE, ref.getOrDefault(u, 0) + d)); }
            else if (ref.containsKey(u)) {
                int s = ref.get(u); long slow = 1 + ref.values().stream().filter(v -> v > s).count(); checks++;
                if (slow != x.rank(u)) bad++;
            }
        }
        System.out.println("rank checked against a full scan " + checks + " times, mismatches=" + bad);
    }
}
```

Real output (JDK 21):

```text
top 3: [ravi:1200, dev:1000, asha:900]
ranks: ravi=1 dev=2 asha=3 meena=3  (asha and meena tie at 900: both rank 3)
rank checked against a full scan 5713 times, mismatches=0
```

Dry run of the first part:
- After the five updates: ravi 1200, dev 1000 (400 + 600), asha 900, meena 900.
- `rank(asha)`: the scores are 1200, 1000, 900, 900. Players with score ≤ 900 = 2 (asha, meena). Players above = 4 − 2 = 2, so rank = 2 + 1 = 3. meena gets the same: ties share rank 3.
- `top(3)`: walk scores from the highest: 1200 (ravi), 1000 (dev), 900 (asha, then meena by name) → stop after 3.

How the Fenwick tree counts "≤ s" (the `i & -i` trick):
- `i & -i` keeps only the lowest set bit of `i` (for 12 = 1100₂ it is 4). Box `i` stores the total of the last `i & -i` scores ending at `i`.
- Counting up to 12: box 12 (covers 9..12) + box 8 (covers 1..8) → 2 hops instead of 12 additions. Adding at 5: update boxes 5, 6, 8, 16, ... → O(log range).
- It needs scores in a bounded integer range (here 0..1,000,000). Redis's skip list has no such limit; that is the trade-off.

## 9. Deep dive: ties, "around me", and big scores
> **In one line:** decide the tie rule up front, and make the score encode it if needed.
>
> **Picture:** two runners cross the line together: do they both get silver, or does the one who finished first in time get it?

- **Who reached it first wins the tie:** encode it into one number, e.g. `score * 10^10 + (MAX_TS - achievedAtSeconds)`. A 64-bit double holds integers exactly only up to 2^53 ≈ 9 × 10^15 (Redis scores are doubles), so check the range: points up to 900,000 × 10^10 = 9 × 10^15 fits, bigger does not.
- **Around me:** `r = ZREVRANK(me)`, then `ZREVRANGE lb r-5 r+5 WITHSCORES`. Two O(log n) calls.
- **Friends board:** usually computed on read: fetch the ~200 friends' scores with one `ZMSCORE` (Redis 6.2+, as I recall) or a pipeline, sort 200 numbers in the API. Keeping a sorted set per player for friends would be 100 M sets updated on every score change: too costly.
- **Percentile instead of exact rank for the long tail:** "you are in the top 12%" needs only an approximate count above you; a histogram of scores by bucket is enough and much cheaper.

## 10. Deep dive: time-window boards (daily, weekly, season)
> **In one line:** one sorted set per period, created on first write and expiring afterwards.
>
> **Picture:** a fresh scoreboard each Monday; last week's board goes to the archive cupboard.

- Write each result to every active board: `lb:global:season-7`, `lb:global:week-2026-49`, `lb:country-IN:day-2026-12-05` (one pipeline, a few `ZINCRBY` calls).
- Set an expiry on short boards (e.g. day boards expire after 7 days) after snapshotting the final top 1,000 to the database for "last week's winners".
- "Last 7 days rolling" is harder: either keep 7 day boards and merge on read with `ZUNIONSTORE` (cost grows with board size), or accept fixed calendar weeks. Most games pick calendar periods because players understand "resets Monday 00:00".
- Time zones: pick one (often UTC) and show the reset time to players.

## 11. Deep dive: sharding a giant leaderboard
> **In one line:** split players across shards; top-N merges each shard's top-N, and rank adds up "players above me" from every shard.
>
> **Picture:** eight classrooms each keep their own scoreboard; to find the school top 10, each class sends its top 10 and the head teacher picks the best 10 of those 80.

Two ways to split:
1. **By player (hash of playerId):** writes spread evenly. Top-N = ask every shard for its top N and merge (correct because each player lives on one shard). Rank = ask every shard "how many above score s?" and add: always touches all shards.
2. **By score range** (shard 1 = 0-999, shard 2 = 1,000-4,999, ...): rank = count of players on higher shards (cacheable) + rank within my shard, so one shard per query. But a player moves between shards when the score crosses a boundary, and shards are uneven (most players have low scores).

Scatter-gather checked against a single big set:

```java
import java.util.*;                                                     // TreeMap, PriorityQueue, Random

public class ShardedLeaderboard {                                       // players split over shards: global top-N and rank by scatter-gather
    static class Shard {
        final Map<String, Integer> score = new HashMap<>();
        final TreeMap<Integer, Integer> countAt = new TreeMap<>();      // score -> how many players on this shard have it
        void set(String u, int s) {
            Integer old = score.put(u, s);
            if (old != null) countAt.merge(old, -1, (a, b) -> a + b == 0 ? null : a + b);
            countAt.merge(s, 1, Integer::sum);
        }
        long countAbove(int s) { long c = 0; for (int v : countAt.tailMap(s, false).values()) c += v; return c; } // fine for a demo; O(distinct scores above)
        List<Map.Entry<String, Integer>> top(int n) {
            return score.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(n).toList();
        }
    }
    final Shard[] shards;
    ShardedLeaderboard(int n) { shards = new Shard[n]; for (int i = 0; i < n; i++) shards[i] = new Shard(); }
    Shard shardOf(String u) { return shards[Math.floorMod(u.hashCode(), shards.length)]; }
    void set(String u, int s) { shardOf(u).set(u, s); }
    List<String> top(int n) {                                           // ask every shard for its own top n, then merge: correct because players do not repeat across shards
        PriorityQueue<Map.Entry<String, Integer>> all = new PriorityQueue<>(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        for (Shard sh : shards) all.addAll(sh.top(n));
        List<String> out = new ArrayList<>(); while (out.size() < n && !all.isEmpty()) out.add(all.poll().getKey()); return out;
    }
    long rank(String u) { int s = shardOf(u).score.get(u); long above = 0; for (Shard sh : shards) above += sh.countAbove(s); return above + 1; }

    public static void main(String[] args) {
        Random r = new Random(22); ShardedLeaderboard sharded = new ShardedLeaderboard(8); Shard single = new Shard(); int bad = 0, checks = 0;
        for (int t = 0; t < 30_000; t++) {
            String u = "p" + r.nextInt(3_000); int s = r.nextInt(10_000); sharded.set(u, s); single.set(u, s);
            if (t % 100 == 0) {
                checks++;
                List<String> one = single.top(10).stream().map(Map.Entry::getKey).toList();
                if (!one.equals(sharded.top(10))) bad++;
                if (single.countAbove(single.score.get(u)) + 1 != sharded.rank(u)) bad++;
            }
        }
        System.out.println("8 shards vs one big set: " + checks + " checks of top-10 and rank, mismatches=" + bad);
        int[] sizes = new int[8]; for (Shard sh : sharded.shards) sizes[Arrays.asList(sharded.shards).indexOf(sh)] = sh.score.size();
        System.out.println("players per shard: " + Arrays.toString(sizes));
        System.out.println("a rank query touched all 8 shards; a top-10 query read 8 x 10 = 80 entries to return 10");
    }
}
```

Real output (JDK 21):

```text
8 shards vs one big set: 300 checks of top-10 and rank, mismatches=0
players per shard: [379, 376, 373, 372, 372, 373, 376, 379]
a rank query touched all 8 shards; a top-10 query read 8 x 10 = 80 entries to return 10
```

Notes:
- Each top-10 query read 80 entries to return 10: fine for 8 shards, but cost grows with shards × N. Cache the global top-N for a second.
- For "my rank" at huge scale, an **approximate** rank from a score histogram ("about #1,204,000") is usually acceptable for players far from the top; exact ranks matter only near the top, which is small.

## 12. Deep dive: trending with time buckets
> **In one line:** count per minute, keep a running total for the window, subtract the bucket that falls out; rank by how far above normal a key is.
>
> **Picture:** a cheer-meter that keeps 5 jars, one per minute; every minute the oldest jar is emptied and a new one starts.

```java
import java.util.*;                                                     // ArrayDeque, HashMap

public class WindowedTrending {                                         // "top in the last 5 minutes" with per-minute buckets, and "rising" vs baseline
    final int windowMinutes;
    final ArrayDeque<Map<String, Integer>> buckets = new ArrayDeque<>(); // newest at the end
    final Map<String, Integer> windowTotal = new HashMap<>();             // running sum of all buckets in the window
    WindowedTrending(int windowMinutes) { this.windowMinutes = windowMinutes; buckets.add(new HashMap<>()); }
    void add(String tag, int n) { buckets.peekLast().merge(tag, n, Integer::sum); windowTotal.merge(tag, n, Integer::sum); }
    void tickMinute() {                                                 // open a new bucket; drop the oldest once the window is full
        buckets.addLast(new HashMap<>());
        if (buckets.size() > windowMinutes) {
            for (var e : buckets.pollFirst().entrySet())               // subtract instead of re-summing: O(tags in that bucket)
                windowTotal.computeIfPresent(e.getKey(), (k, v) -> v - e.getValue() == 0 ? null : v - e.getValue());
        }
    }
    List<String> top(int k) {
        return windowTotal.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
            .limit(k).map(e -> e.getKey() + "=" + e.getValue()).toList();
    }

    public static void main(String[] args) {
        WindowedTrending w = new WindowedTrending(5);
        Map<String, Integer> baseline = Map.of("#cricket", 300, "#weather", 200, "#budget", 10);   // usual count per 5 minutes (assumed history)
        for (int minute = 1; minute <= 8; minute++) {
            w.add("#cricket", 60); w.add("#weather", 40);              // steady chatter
            if (minute >= 6) w.add("#budget", 50 * (minute - 5));       // a burst starts at minute 6
            System.out.printf("minute %d  top by volume %s%n", minute, w.top(3));
            if (minute < 8) w.tickMinute();
        }
        System.out.println("rising score = window count / (usual count + 50):");
        for (String t : List.of("#cricket", "#weather", "#budget")) {
            int now = w.windowTotal.getOrDefault(t, 0);
            System.out.printf("  %-9s now %3d usual %3d score %.2f%n", t, now, baseline.get(t), now / (baseline.get(t) + 50.0));
        }
    }
}
```

Real output (JDK 21):

```text
minute 1  top by volume [#cricket=60, #weather=40]
minute 2  top by volume [#cricket=120, #weather=80]
minute 3  top by volume [#cricket=180, #weather=120]
minute 4  top by volume [#cricket=240, #weather=160]
minute 5  top by volume [#cricket=300, #weather=200]
minute 6  top by volume [#cricket=300, #weather=200, #budget=50]
minute 7  top by volume [#cricket=300, #weather=200, #budget=150]
minute 8  top by volume [#budget=300, #cricket=300, #weather=200]
rising score = window count / (usual count + 50):
  #cricket  now 300 usual 300 score 0.86
  #weather  now 200 usual 200 score 0.80
  #budget   now 300 usual  10 score 5.00
```

Dry run:
- Minutes 1-5: cricket +60 and weather +40 each minute; the window holds all 5 buckets → 300 and 200.
- Minute 6: a new bucket opens, the window now has 6 buckets, so the oldest (minute 1) is subtracted: cricket stays 300 (−60 + 60). Budget adds 50.
- Minute 8: budget has 50 + 100 + 150 = 300, tied with cricket; ties are broken by name, so `#budget` comes first.
- **Volume** says budget only ties cricket. The **rising score** (window count ÷ (usual count + 50)) says budget is 5.00 vs about 0.8: it is the real trend. The `+ 50` stops a key going from 1 to 3 from looking like a 300% rise.

Real pipelines (as I know them): Kafka → a stream processor (Flink or Kafka Streams) with tumbling 1-minute windows keyed by (country, key) → per-minute counts → a job that merges the last N minutes and keeps the top K. Producers pre-aggregate a few seconds of events in memory so a celebrity tag doesn't send millions of tiny messages to one partition.

## 13. Deep dive: count-min sketch and space-saving
> **In one line:** when there are too many distinct keys to count exactly, use a small table that may over-count a little but never under-counts, or keep only the top few hundred counters.
>
> **Picture:** instead of one jar per child, you have 4 rows of 1,000 jars; each child drops a marble into one jar per row (picked by 4 different rules). To guess a child's marbles, look at their 4 jars and take the smallest: other children's marbles can only make a jar bigger, never smaller.

```java
import java.util.*;                                                     // HashMap, PriorityQueue, Random

public class TrendingTopK {                                             // exact counts vs count-min sketch vs space-saving on a skewed stream
    static class CountMin {
        final int w, d; final int[][] t; final int[] seeds;
        CountMin(int w, int d) { this.w = w; this.d = d; t = new int[d][w]; seeds = new int[d]; Random r = new Random(7); for (int i = 0; i < d; i++) seeds[i] = r.nextInt() | 1; }
        int col(int row, String k) { int h = k.hashCode() * seeds[row]; h ^= h >>> 15; h *= 0x2c1b3c6d; h ^= h >>> 12; return Math.floorMod(h, w); }
        void add(String k) { for (int i = 0; i < d; i++) t[i][col(i, k)]++; }
        int estimate(String k) { int m = Integer.MAX_VALUE; for (int i = 0; i < d; i++) m = Math.min(m, t[i][col(i, k)]); return m; } // never below the true count
    }
    static class SpaceSaving {                                          // keeps at most k counters; replaces the smallest
        final int k; final Map<String, Integer> c = new HashMap<>();
        SpaceSaving(int k) { this.k = k; }
        void add(String key) {
            if (c.containsKey(key)) { c.merge(key, 1, Integer::sum); return; }
            if (c.size() < k) { c.put(key, 1); return; }
            String minKey = null; int min = Integer.MAX_VALUE;           // O(k) scan to stay short; real versions use a linked "stream summary"
            for (var e : c.entrySet()) if (e.getValue() < min) { min = e.getValue(); minKey = e.getKey(); }
            c.remove(minKey); c.put(key, min + 1);                       // the newcomer inherits the evicted count: an overestimate
        }
    }
    static List<String> topK(Map<String, Integer> m, int k) {
        PriorityQueue<Map.Entry<String, Integer>> heap = new PriorityQueue<>(Map.Entry.comparingByValue()); // min-heap of size k
        for (var e : m.entrySet()) { heap.add(e); if (heap.size() > k) heap.poll(); }
        List<String> out = new ArrayList<>(); while (!heap.isEmpty()) out.add(heap.poll().getKey()); Collections.reverse(out); return out;
    }

    public static void main(String[] args) {
        int distinct = 100_000, events = 1_000_000, K = 10; Random r = new Random(22);
        double[] cdf = new double[distinct]; double sum = 0;            // Zipf-like: tag i has weight 1/(i+1)
        for (int i = 0; i < distinct; i++) { sum += 1.0 / (i + 1); cdf[i] = sum; }
        Map<String, Integer> exact = new HashMap<>(); CountMin small = new CountMin(1_000, 4), big = new CountMin(20_000, 4); SpaceSaving ss = new SpaceSaving(200);
        Map<String, Integer> cand = new HashMap<>();                    // streaming: keep only the K tags with the largest sketch estimates
        for (int e = 0; e < events; e++) {
            int i = Arrays.binarySearch(cdf, r.nextDouble() * sum); if (i < 0) i = -i - 1; String tag = "#t" + i;
            exact.merge(tag, 1, Integer::sum); small.add(tag); big.add(tag); ss.add(tag);
            cand.put(tag, small.estimate(tag));
            if (cand.size() > K) cand.remove(Collections.min(cand.entrySet(), Map.Entry.comparingByValue()).getKey()); // O(K) per event
        }
        List<String> truth = topK(exact, K);
        for (CountMin cm : List.of(small, big)) {
            long overSum = 0; int overMax = 0; Map<String, Integer> est = new HashMap<>();
            for (var e : exact.entrySet()) { int o = cm.estimate(e.getKey()) - e.getValue(); overSum += o; overMax = Math.max(overMax, o); est.put(e.getKey(), cm.estimate(e.getKey())); }
            List<String> got = topK(est, K); long hit = got.stream().filter(truth::contains).count();
            System.out.printf("count-min %,d x %d (%,d KB): top-%d recall %d/%d, average overcount %.1f, worst overcount %,d%n",
                cm.w, cm.d, cm.w * cm.d * 4 / 1024, K, hit, K, overSum / (double) exact.size(), overMax);
        }
        List<String> got = topK(ss.c, K); long hit = got.stream().filter(truth::contains).count();
        System.out.printf("streaming top-%d from the small sketch (no full key list kept): recall %d/%d%n", K, cand.keySet().stream().filter(truth::contains).count(), K);
        System.out.printf("space-saving with 200 counters: top-%d recall %d/%d%n", K, hit, K);
        System.out.println("true top 5: " + truth.subList(0, 5) + " counts " + truth.subList(0, 5).stream().map(exact::get).toList());
        System.out.println("distinct tags seen: " + exact.size());
    }
}
```

Real output (JDK 21):

```text
count-min 1,000 x 4 (15 KB): top-10 recall 10/10, average overcount 371.8, worst overcount 1,847
count-min 20,000 x 4 (312 KB): top-10 recall 10/10, average overcount 5.9, worst overcount 81
streaming top-10 from the small sketch (no full key list kept): recall 10/10
space-saving with 200 counters: top-10 recall 10/10
true top 5: [#t0, #t1, #t2, #t3, #t4] counts [83017, 41295, 27608, 20339, 16444]
distinct tags seen: 80638
```

What this shows:
- Count-min estimates are always ≥ the truth. With width 1,000 the average over-count was ~372; with width 20,000 it fell to ~6. Rule of thumb (from the paper, as I recall it): error ≤ (e / width) × total events with probability 1 − e^(−depth).
- With a very skewed stream (a few tags dominate), even a tiny sketch finds the top 10. The errors hurt the **tail** (is a tag #500 or #900?), which matters less for "trending".
- The sketch stores counts, not keys: to list the top K you keep a small **candidate set** of keys with the biggest estimates as events arrive (the streaming line above).
- Space-saving with 200 counters also found the top 10. Its counts over-estimate by at most the smallest counter value.
- Sketches **merge** by adding tables cell by cell (same width, depth and hash seeds), so each server or minute can keep its own sketch and the window = sum of sketches.

## 14. Deep dive: the write path at scale
> **In one line:** batch, pre-aggregate, and keep each player's updates in one place.
>
> **Picture:** collecting marbles in a bag for a few seconds before pouring them into the jar, instead of walking to the jar for each one.

- **Batch** `ZINCRBY`s with a pipeline: one network round trip for many updates.
- **Hot key:** one global sorted set is one Redis key on one node; all writes go there. At ~7,400 writes/s that is fine. At 500,000/s, shard by player (section 11) or pre-aggregate in the updaters (sum a player's points over 1 s, then one `ZINCRBY`).
- **Idempotency:** the DB unique key on `match_id` stops double counting; updaters commit Kafka offsets after Redis is updated, so a crash may replay a few events. To make replays safe, store "last applied match per player" or rebuild totals from the DB rather than blindly re-incrementing.
- **Reads:** replicas serve `top` and `rank` (a replica may be a few ms behind; fine for a leaderboard).

## 15. Deep dive: cheating, failures and resets
> **In one line:** never trust the client's score, and make the board rebuildable.
>
> **Picture:** the referee, not the runner, writes the time.

Cheating:
- Scores come from the game server, signed; reject impossible values (more points than the game allows per minute), and flag outliers for review.
- Keep the raw match records, so a banned player can be removed with `ZREM` and their matches voided.

Failures:
- **Redis primary dies:** a replica is promoted (Sentinel or Cluster). Writes acknowledged by the old primary but not yet copied can be lost (replication is asynchronous), so rebuild the last minute from Kafka / DB.
- **Whole cache lost:** rebuild from `season_totals` snapshot + `match_results` since the snapshot; show "board updating" meanwhile.
- **Stream job restarts:** trending counts resume from Kafka offsets and checkpointed state; a 1-minute gap in trending is acceptable.

Resets:
- New season = new key name; the old one is snapshotted then expired. No "delete 100 M members at midnight" job.

## 16. Java built-ins used today, explained
> **In one line:** what each library call in the programs does inside, an equivalent hand-written version, and its cost.
>
> **Picture:** opening the toy to see the gears.

| Call | What it does inside | Equivalent code | Cost |
|---|---|---|---|
| `new TreeMap<>(Comparator.reverseOrder())` | A red-black tree ordered by the comparator; `reverseOrder()` flips `compareTo`, so the biggest key comes first | write `compare(a, b) = b.compareTo(a)` yourself | put/get/remove O(log n) |
| `treeMap.tailMap(s, false)` | A live view of the keys greater than `s` (no copy); iterating it walks the tree from the first key > s | `for (k : map.keySet()) if (k > s) ...` but starting from the right node | O(log n) to start, O(1) per step |
| `map.merge(k, 1, Integer::sum)` | Looks up k; if absent puts 1, else puts `sum(old, 1)`; if the function returns `null` the key is removed | `Integer o = m.get(k); m.put(k, o == null ? 1 : o + 1);` | O(1) for HashMap, O(log n) for TreeMap |
| `map.computeIfPresent(k, f)` | Only if k exists: new = f(k, old); `null` removes the key | `if (m.containsKey(k)) { v = f(k, m.get(k)); if (v == null) m.remove(k); else m.put(k, v); }` | same as get + put |
| `PriorityQueue` (min-heap) | An array-backed binary heap; `add` sifts up, `poll` moves the last element to the root and sifts down | parent of i is (i−1)/2; swap while smaller than parent | add/poll O(log n), peek O(1) |
| `Map.Entry.comparingByValue()` | A comparator that compares `e.getValue()` with `compareTo` | `(a, b) -> a.getValue().compareTo(b.getValue())` | O(1) per compare |
| `Collections.min(coll, cmp)` | One pass keeping the smallest seen | `best = first; for (x : c) if (cmp(x, best) < 0) best = x;` | O(n) |
| `Arrays.binarySearch(a, x)` | Halving search on a sorted array; returns the index, or `-(insertionPoint) - 1` when absent | `lo=0, hi=n-1; while (lo<=hi) { mid=(lo+hi)>>>1; ... }` | O(log n) |
| `Math.floorMod(h, n)` | `h % n`, then adds `n` if the result is negative, so the bucket is always 0..n−1 | `int m = h % n; return m < 0 ? m + n : m;` | O(1) |
| `i & -i` | Two's complement: `-i = ~i + 1`, so only the lowest set bit survives the AND | loop: `low = 1; while ((i & low) == 0) low <<= 1;` | O(1) |
| `stream().sorted(...).limit(k)` | Collects all elements and sorts them (TimSort), then takes k; it does **not** do a partial sort | copy to a list, `list.sort(cmp)`, `subList(0, k)` | O(n log n) |

Complexity of the programs: Fenwick rank O(log MAX), `top(n)` O(n) after the first entry; sharded rank O(shards × log n) in Redis (the demo `countAbove` walks distinct scores, fine for a demo); count-min add/estimate O(depth); space-saving add O(k) here (a real "stream summary" list makes it O(1)).

## 17. Common mistakes
> **In one line:** the traps that make a leaderboard slow, wrong, or unfair.
>
> **Picture:** the potholes on the road, painted bright yellow.

1. Sorting the whole table (`ORDER BY score DESC`) on every request; or `COUNT(*) WHERE score > ?` on a 100 M-row table per rank request.
2. Using `ZREVRANK` and promising "ties share a place" (Redis breaks ties by member name).
3. Packing a timestamp into the score beyond 2^53 and silently losing precision.
4. Letting the phone submit its own score.
5. No idempotency on match results: a retry doubles a player's points.
6. One sorted set per player for friends (100 M sets to update on every score).
7. Treating "trending" as "biggest count": the same big topics win every day.
8. Rescanning all buckets every minute instead of subtracting the bucket that leaves the window.
9. Forgetting that count-min over-counts: showing its numbers as exact.
10. Merging sketches built with different widths or hash seeds.
11. Deleting a season board in one giant command at midnight instead of switching key names.
12. No way to rebuild the board after losing Redis.

## 18. Every-corner checklist
> **In one line:** tick these before you say "done" in an interview.
>
> **Picture:** the pilot's pre-flight card.

- [ ] Requirements: top N, my rank, around me, friends, periods, freshness
- [ ] Numbers: writes/s, reads/s, memory per board
- [ ] Sorted set and why rank is O(log n); tie rule stated
- [ ] Score writes: server-side, validated, idempotent by matchId
- [ ] Durable source of truth + rebuild plan
- [ ] Period boards via key names and expiry
- [ ] Sharding choice (by player vs by score) and its query cost
- [ ] Caching the global top N
- [ ] Trending: buckets, window subtraction, rising score vs volume
- [ ] Approximate counting: count-min / space-saving, error and merge rules
- [ ] Hot keys and pre-aggregation
- [ ] Failures: Redis failover, stream restart, cheating removal

## 19. Interview questions with answers
> **In one line:** short, confident answers to the usual questions.
>
> **Picture:** flash cards.

1. **Why not a SQL query with ORDER BY?** Works for thousands of rows; for 100 M rows and 37,000 reads/s, each rank query would scan or sort far too much. An in-memory sorted set answers in O(log n).
2. **How does Redis compute rank fast?** A skip list where each link stores how many nodes it skips; summing spans on the way down gives the rank.
3. **How do you handle ties?** Pick a rule: shared place (count strictly greater + 1) or first-to-reach wins (encode time into the score within 2^53).
4. **How do you show players around me?** Get my rank, then fetch the range rank−5..rank+5.
5. **Friends leaderboard?** Compute on read: fetch ~200 friends' scores and sort them in the API.
6. **Weekly board?** A new key per week, written alongside the season key, expired after it's archived.
7. **The board is too big for one node?** Shard by player and scatter-gather (top-N merge, rank = sum of counts above), or shard by score range; or approximate rank for the long tail.
8. **What if Redis dies?** Promote a replica; rebuild missing recent updates from Kafka or the DB; the DB is the source of truth.
9. **How do you stop cheaters?** Server-authoritative scores, signatures, plausibility checks, review queue, `ZREM` on ban.
10. **How do you find trending hashtags?** Per-minute counts in a stream job, a sliding window by summing buckets, rank by rise over the usual level, top-K with a heap.
11. **What is a count-min sketch and when would you use it?** A depth × width counter table; add increments one cell per row, estimate takes the minimum. Use it when distinct keys are too many to count exactly; it never under-counts.
12. **Top-K over 10 servers?** Each sends its top K plus counts (or its sketch); merge. With exact per-server top-K the merge can miss a key that is moderately popular everywhere, so send more than K (e.g. 3K) or merge sketches.

## 20. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Players complain two people with the same score have different ranks.** `ZREVRANK` orders ties by member name. Show rank as `ZCOUNT (score +inf` + 1, or tell players the tie-break rule.
2. **After a deploy, some players' points doubled.** The updater replayed Kafka events after a crash and re-incremented. Make updates idempotent (track applied matchIds per player) or rebuild totals from the DB.
3. **Monday 00:00 UTC: the weekly reset froze the board for 40 seconds.** A job deleted the old 50 M-member set in one command. Switch to new key names; delete old keys lazily (`UNLINK` frees memory in the background, as I know it).
4. **A celebrity posts and one hashtag sends 2 M events/s to one Kafka partition.** Pre-aggregate in producers for a few seconds, or salt the key (`#tag#0..#tag#15`) and sum the salts in the next stage.
5. **"Trending" always shows the same five topics.** It ranks by volume; rank by rise over a baseline instead.
6. **Trending counts in the UI jump around by a few hundred.** They come from a small count-min sketch; widen it, or show the sketch only to pick candidates and count candidates exactly.
7. **A hacked client posts a score of 2 billion.** Accepting scores from clients. Move to server-side results, cap per-match points, and remove the score.
8. **Redis failover lost the last 2 seconds of updates.** Asynchronous replication. Replay the stream from the last checkpoint into the new primary.

## 21. Practice tasks
> **In one line:** the 12-problem set is [day-22-practice-problems.md](day-22-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- 3 estimation exercises, 3 design exercises with model answers, 6 Java problems (competition and dense ranks, Fenwick counts, around-me window, sliding-window top-K, count-min estimates, space-saving), each checked against an independent Python version.

## 22. Quick revision
> **In one line:** the whole design on one screen.
>
> **Picture:** the sticky note.

- Leaderboard = sorted set (skip list + hash): add O(log n), rank O(log n), top N O(log n + N).
- Rank = 1 + count strictly above (ties share). Redis ties → by member name.
- Writes: game server → validate → DB (matchId unique) → Kafka → `ZINCRBY`. Reads: cached top N, replicas.
- Periods = separate keys with expiry. Friends = compute on read.
- Sharding: by player (scatter-gather) or by score range (one shard per rank query).
- Trending = per-minute buckets, window = running sum minus expired bucket, score = rise over baseline.
- Huge key space: count-min (never under-counts, error ~ e/width × total) or space-saving (k counters).
- Numbers (today's assumptions): ~7,400 writes/s, ~37,000 reads/s, 10 GB per 100 M-player board.
