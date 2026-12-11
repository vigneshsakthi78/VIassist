# System Design Day 46: Game Matchmaking (a service that puts players of similar skill, from nearby regions, into fair matches quickly: a skill window that widens with waiting time, which in a busy hour gave closer matches than a fixed ±50 window and lost no players to giving up; regions that only mix after a wait, which in a quiet mode cut South America's p95 wait from 230 s to 78 s for 8.1% of matches above 150 ms; team splits where sorting and alternating left a 189-point gap on average and the best of 126 splits 3.7; and a matchmaker that needed a sorted index only at 100,000 waiting players, 23–25 times faster than a scan)

**Goal:**
- Design matchmaking for an online game with millions of players: queue, find opponents of similar skill with low latency to a shared server, form balanced teams (with friends who queue together), start a game server, and update ratings afterwards.
- Know the trade-off at the heart of it: **wait time against match quality** (skill gap, ping, team balance), and how it changes between a busy evening and a quiet night or a niche game mode.
- Ready for: "Design matchmaking for a 5v5 game", "How do you match players by skill without long queues?", "What about players at the very top?", "How do you handle parties?", "How do you choose the region?", "How does it scale?", "How do you rate players?"

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK. Players, queues, regions and pings are simulated with assumed numbers; no game servers or networks were used. Real games' matchmakers and rating systems are described as I know them, not run.
- Four programs print the same output every run: `MatchEstimates`, `WideningWindow`, `RegionLatency` and `TeamBalance` (all seeded). Each gave the same md5 on 3 runs. Each simulation uses one seed, so small differences (a few seconds, a few players) shouldn't be over-read.
- `MatchThroughput` measures nanoseconds; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Three things a run showed me:**
  - **A widening window beat both fixed windows on what players notice.** In a busy hour it matched players closer than a fixed ±50 window (median gap 16 against 22) and nobody gave up (16 did with ±50), because it starts tight and loosens only for those who wait. A fixed ±200 window was fastest but put a median 76 points between opponents.
  - **Keeping parties together cost most of the balance.** The best of all 126 team splits left an average gap of 3.7 rating points; requiring a party of 3 and a party of 2 to stay together raised the average to 42.0, and above 100 in 971 of 10,000 lobbies.
  - **CPU wasn't the problem I expected.** Scanning every waiting player was as fast as a sorted tree at 1,000 waiting and still handled about 257,000–309,000 arrivals per second at 10,000, far more than the about 150 joins per second per region in the estimates. The sorted index mattered only at 100,000 waiting. The hard part is the rules, not the speed.
- Builds on system design [Day 16](day-16-ride-sharing.md) (matching supply and demand), [Day 22](day-22-leaderboard-and-trending-top-k.md) (rankings), [Day 19](day-19-distributed-job-scheduler.md) (allocating servers), [Day 38](day-38-distributed-lock-leader-election.md) (one owner per queue shard).

---

## 1. The problem
> **In one line:** gather players who press "Play" into fair matches, fast, on a server close to all of them.
>
> **Picture:** a sports club's pick-up games. People arrive one by one; the organiser wants evenly matched sides, doesn't want anyone standing around too long, groups of friends insist on playing together, and the game has to happen at a pitch everyone can reach.

- **Players** choose a mode (ranked 5v5, casual, 1v1) and press Play, alone or as a party.
- **The matchmaker** groups compatible tickets into matches, balances teams, and asks for a game server.
- **The game server** runs the match; at the end, results update ratings.
- The hard parts: wait vs quality, the tails (top players, small regions, quiet hours), parties, latency, and keeping one player in one match.

## 2. Key definitions
> **In one line:** the words in every matchmaking design.
>
> **Picture:** the organiser's notebook glossary.

| Term | Meaning |
|---|---|
| Ticket | one queue entry: a player or a party, with mode, ratings, region pings, time joined |
| Rating (MMR) | a hidden number estimating skill; Elo, Glicko-2 or TrueSkill style, as I know them |
| Skill window | the largest rating gap a ticket accepts; may widen with waiting time |
| Rating gap | the difference between matched players (1v1) or teams' totals or averages (teams) |
| Party | players who queue together and must be on the same team |
| Backfill | filling a slot in a running match after someone leaves |
| Region / data centre | where the game server runs; each player has a ping to each |
| Lobby | the group of players chosen for one match, before it starts |
| Accept / ready check | each player must confirm within a few seconds before the server starts |
| Abandonment | a player leaving the queue before being matched |
| Allocation | getting a game server instance for a new match (a fleet manager, as I know them) |

## 3. Step 1: requirements
> **In one line:** fair, fast, close, and never two matches for one player.
>
> **Picture:** the organiser's rules on the clubhouse wall.

**Functional:**
- Join and leave the queue (alone or as a party) for a mode; see the estimated wait.
- Matches by skill, latency and team balance; parties kept together.
- A ready check; players who decline go back or get a short penalty, and the others return to the front of the queue.
- A game server allocated in the right region; players get its address and a join token.
- Results update ratings; the queue uses the new ratings next time.

**Non-functional:**
- Median wait under about 30 s at busy times; p95 under about 2 minutes; nobody waits forever (a maximum, then a looser match or bots).
- Match quality targets: a team gap and a ping limit per mode (ranked stricter than casual).
- A player is never in two matches; a server is never given to two matches.
- Peak 2 million online (§4); spikes when a season starts or after an outage (everyone rejoins).

**Out of scope (say so):** the game server's simulation, anti-cheat, voice chat, the store.

## 4. Step 2: estimates
> **In one line:** Little's law turns players online into joins per second and players waiting.
>
> **Picture:** counting people through the club gate and on the bench.

```java
public class MatchEstimates {
    public static void main(String[] a) {
        long dau = 20_000_000, peakConcurrent = 2_000_000;                       // assumptions for a popular 5v5 game
        double inMatchShare = 0.8, matchSec = 30 * 60, queueWaitSec = 45;
        int perMatch = 10;
        double inMatches = peakConcurrent * inMatchShare;
        double matchesRunning = inMatches / perMatch;
        double matchesPerSec = matchesRunning / matchSec;                         // Little's law: L = lambda x W
        double joinsPerSec = matchesPerSec * perMatch;
        double waiting = joinsPerSec * queueWaitSec;
        System.out.printf("assumptions: %,d daily players, %,d online at peak, %.0f%% of them in a match, %d players per match, %.0f-minute matches, %.0f s average queue%n",
            dau, peakConcurrent, inMatchShare * 100, perMatch, matchSec / 60, queueWaitSec);
        System.out.printf("matches running at peak:     %,.0f%n", matchesRunning);
        System.out.printf("matches starting per second: %,.0f  (= running / match length)%n", matchesPerSec);
        System.out.printf("players joining the queue:   %,.0f per second%n", joinsPerSec);
        System.out.printf("players waiting at once:     %,.0f  (= joins per second x average wait)%n", waiting);
        int ticketBytes = 256;
        System.out.printf("queue state in memory:       %,.1f MB at %d bytes per ticket (id, rating, region pings, party, mode, times)%n", waiting * ticketBytes / 1e6, ticketBytes);
        int matchesPerServer = 25;
        System.out.printf("game servers:                %,.0f at %d matches per machine%n", Math.ceil(matchesRunning / matchesPerServer), matchesPerServer);
        int tick = 30, bytesPerPlayerTick = 150;
        double gbit = matchesRunning * perMatch * tick * bytesPerPlayerTick * 8 / 1e9;
        System.out.printf("game traffic to players:     %,.0f Gbit/s (%d updates/s x %d bytes x every player)%n", gbit, tick, bytesPerPlayerTick);
        System.out.printf("rating updates:              %,.0f writes per second (one per player per finished match)%n", joinsPerSec);
        double regions = 6;
        System.out.printf("per region (%.0f regions, evenly): %,.0f joins/s, %,.0f waiting; one matchmaker process per region and mode is enough for the CPU%n", regions, joinsPerSec / regions, waiting / regions);
    }
}
```

Real output (JDK 21):

```text
assumptions: 20,000,000 daily players, 2,000,000 online at peak, 80% of them in a match, 10 players per match, 30-minute matches, 45 s average queue
matches running at peak:     160,000
matches starting per second: 89  (= running / match length)
players joining the queue:   889 per second
players waiting at once:     40,000  (= joins per second x average wait)
queue state in memory:       10.2 MB at 256 bytes per ticket (id, rating, region pings, party, mode, times)
game servers:                6,400 at 25 matches per machine
game traffic to players:     58 Gbit/s (30 updates/s x 150 bytes x every player)
rating updates:              889 writes per second (one per player per finished match)
per region (6 regions, evenly): 148 joins/s, 6,667 waiting; one matchmaker process per region and mode is enough for the CPU
```

- **Matches starting per second = matches running / match length** (Little's law): about 89 per second, so about 889 players join the queue per second at peak.
- **Players waiting = joins per second × average wait**: about 40,000 at once, 10 MB of queue state. That fits in the memory of one machine; it's split by region and mode for latency and fault isolation, not for size.
- **The big numbers are elsewhere:** 6,400 game servers and about 58 Gbit/s of game traffic. Matchmaking is a small service controlling an expensive fleet.

## 5. Step 3: the API
> **In one line:** a ticket in, a match out, over a push channel.
>
> **Picture:** the sign-up sheet and the organiser's whistle.

| Call | Purpose |
|---|---|
| `POST /queue {mode, partyId?}` | create a ticket (the server adds ratings and pings it measured); returns `ticketId` and an estimated wait |
| `DELETE /queue/{ticketId}` | leave the queue |
| push `match.found {matchId, deadline}` | over the player's open connection (WebSocket), as in [Day 12](day-12-chat-app.md) |
| `POST /matches/{id}/accept` / `decline` | the ready check |
| push `match.ready {server, port, joinToken}` | after all accept and a server is allocated |
| `POST /matches/{id}/result` (server to service) | the winner, stats; triggers rating updates |

- **Pings** are measured by the client against each region's ping beacons before queueing and sent with the ticket; the server should check them for sanity (clients can lie, as I know it).
- **Idempotency:** a repeated `POST /queue` from the same player returns the existing ticket ([LLD Day 46](../low-level-design/day-46-idempotency-keys.md)).

## 6. Step 4: the data model
> **In one line:** tickets live in memory in the matchmaker that owns their region and mode; ratings and match history live in a database.
>
> **Picture:** the bench (fast, temporary) and the club records (slow, permanent).

| Data | Where | Fields |
|---|---|---|
| Ticket | in memory, in the region and mode's matchmaker (with a replica or a log) | ticketId, playerIds, mode, ratings, pings per region, joinedAt, partyId |
| Player state | a key-value store, `player → {state, ticketId or matchId}` | idle, queued, in ready check, in match: the "one match per player" guard |
| Rating | a database, per player per mode | rating, uncertainty, games played, last played |
| Match | a database | matchId, players, teams, region, server, start, end, result |
| Server fleet | the fleet manager | servers per region, free slots |

## 7. Step 5: the high-level design
> **In one line:** a front door, matchmakers per region and mode, a director that starts matches, a fleet of game servers, and a rating service.
>
> **Picture:** the club's gate, the organisers per pitch, the groundskeeper and the scorer.

```text
 client ── WebSocket ──► gateway ── POST /queue ──► queue service ── player state: queued (conditional write)
                                                          │ ticket
                                                          ▼
                              matchmaker per (region group, mode)   ◄── ratings (cache)
                                each tick (0.5–1 s): window by wait time, find groups, balance teams
                                                          │ proposal
                                                          ▼
                              director: ready check ──► fleet manager: allocate server in region ──► push match.ready
                                                          │
                              game server ── result ──► rating service ── writes ratings, match history
```

- **Matchmakers are partitioned** by region group and mode, so each one owns its tickets in memory and needs no locks across machines; a leader per partition ([Day 38](day-38-distributed-lock-leader-election.md)).
- **Ticks, not per-arrival matching:** looking at the whole queue every 0.5–1 s finds better groups (5v5 needs 10 compatible tickets) than matching each arrival greedily.
- **The director** owns the ready check and allocation, so a matchmaker can't hand one server to two matches.

## 8. Deep dive: the skill window
> **In one line:** start strict and loosen with waiting time, so the busy middle gets close matches and the tails still get a game.
>
> **Picture:** the organiser first looks for someone exactly your level, and the longer you wait, the more he's willing to accept.

```java
import java.util.*;

public class WideningWindow {
    record P(int id, double rating, double arrived) {}
    interface Policy { double window(double waited); String name(); }
    static Policy fixed(double w) { return new Policy() { public double window(double t) { return w; } public String name() { return "fixed +-" + (int) w; } }; }
    static Policy widening(double start, double perSec, double max) {
        return new Policy() { public double window(double t) { return Math.min(max, start + perSec * t); }
            public String name() { return "widen " + (int) start + "+" + (int) perSec + "/s to " + (int) max; } };
    }

    // one hour of 1v1 queueing; every 0.5 s the matchmaker pairs players, oldest first, with the closest acceptable rating
    static void simulate(Policy pol, double perSecond, long seed) {
        Random rnd = new Random(seed); List<P> queue = new ArrayList<>();
        List<Double> waits = new ArrayList<>(), gaps = new ArrayList<>(), topWaits = new ArrayList<>();
        int abandoned = 0, topAbandoned = 0, id = 0; double nextArrival = -Math.log(1 - rnd.nextDouble()) / perSecond;
        for (double now = 0; now < 3600; now += 0.5) {
            while (nextArrival <= now) {
                double r = Math.max(0, Math.min(3000, 1500 + 300 * rnd.nextGaussian()));
                queue.add(new P(id++, r, nextArrival)); nextArrival += -Math.log(1 - rnd.nextDouble()) / perSecond;
            }
            Iterator<P> it = queue.iterator();
            while (it.hasNext()) { P p = it.next(); if (now - p.arrived() > 300) { abandoned++; if (p.rating() >= 2100) topAbandoned++; it.remove(); } }
            boolean[] used = new boolean[queue.size()];
            for (int i = 0; i < queue.size(); i++) {                             // the queue is in arrival order: oldest first
                if (used[i]) continue;
                P a = queue.get(i); int best = -1; double bestGap = Double.MAX_VALUE;
                for (int j = 0; j < queue.size(); j++) {
                    if (j == i || used[j]) continue;
                    P b = queue.get(j); double gap = Math.abs(a.rating() - b.rating());
                    double allowed = Math.min(pol.window(now - a.arrived()), pol.window(now - b.arrived()));   // both must accept
                    if (gap <= allowed && gap < bestGap) { bestGap = gap; best = j; }
                }
                if (best >= 0) {
                    used[i] = used[best] = true; P b = queue.get(best); gaps.add(bestGap);
                    waits.add(now - Math.min(a.arrived(), b.arrived()));                  // the match's queue time: the longer of the two waits
                    for (P x : new P[]{a, b}) if (x.rating() >= 2100) topWaits.add(now - x.arrived());
                }
            }
            List<P> left = new ArrayList<>(); for (int i = 0; i < queue.size(); i++) if (!used[i]) left.add(queue.get(i)); queue = left;
        }
        System.out.printf("  %-22s %,7d matches  longer wait median %5.1f s  p95 %6.1f s  gap median %5.0f  p95 %5.0f  abandoned %,5d  | rated 2100+: wait p95 %6.1f s, abandoned %d%n",
            pol.name(), waits.size(), pct(waits, 50), pct(waits, 95), pct(gaps, 50), pct(gaps, 95), abandoned, pct(topWaits, 95), topAbandoned);
    }
    static double pct(List<Double> v, double q) { if (v.isEmpty()) return Double.NaN; List<Double> s = new ArrayList<>(v); Collections.sort(s); return s.get((int) Math.min(s.size() - 1, Math.ceil(q / 100 * s.size()) - 1)); }

    public static void main(String[] a) {
        Policy[] ps = {fixed(50), fixed(200), widening(25, 5, 400)};
        System.out.println("1v1, ratings normal(1500, 300); players give up after 300 s; one simulated hour each;\n  'longer wait' = the queue time of the player in each match who waited longer; 2100+ is about the top 2.3%");
        for (double rate : new double[]{5, 0.2}) {
            System.out.printf("%s: %.1f players join per second%n", rate >= 1 ? "busy hour" : "quiet hour", rate);
            for (Policy p : ps) simulate(p, rate, 46);
        }
    }
}
```

Real output (JDK 21):

```text
1v1, ratings normal(1500, 300); players give up after 300 s; one simulated hour each;
  'longer wait' = the queue time of the player in each match who waited longer; 2100+ is about the top 2.3%
busy hour: 5.0 players join per second
  fixed +-50               9,119 matches  longer wait median   2.0 s  p95   12.6 s  gap median    22  p95    47  abandoned    16  | rated 2100+: wait p95   96.4 s, abandoned 8
  fixed +-200              9,130 matches  longer wait median   0.8 s  p95    3.2 s  gap median    76  p95   185  abandoned     4  | rated 2100+: wait p95   18.5 s, abandoned 1
  widen 25+5/s to 400      9,126 matches  longer wait median   2.7 s  p95   12.5 s  gap median    16  p95    41  abandoned     0  | rated 2100+: wait p95   43.3 s, abandoned 0
quiet hour: 0.2 players join per second
  fixed +-50                 320 matches  longer wait median  47.5 s  p95  183.4 s  gap median    27  p95    47  abandoned    22  | rated 2100+: wait p95  277.2 s, abandoned 6
  fixed +-200                333 matches  longer wait median  12.4 s  p95   67.9 s  gap median    84  p95   190  abandoned     3  | rated 2100+: wait p95  270.2 s, abandoned 2
  widen 25+5/s to 400        334 matches  longer wait median  21.4 s  p95   86.4 s  gap median    48  p95   201  abandoned     2  | rated 2100+: wait p95  266.2 s, abandoned 1
```

| Busy hour (5 players/s) | Wait median / p95 | Gap median / p95 | Gave up | 2100+ wait p95 |
|---|---|---|---|---|
| Fixed ±50 | 2.0 / 12.6 s | 22 / 47 | 16 | 96.4 s |
| Fixed ±200 | 0.8 / 3.2 s | 76 / 185 | 4 | 18.5 s |
| Widening 25 + 5/s, max 400 | 2.7 / 12.5 s | 16 / 41 | 0 | 43.3 s |

- **Busy hour:** the widening window gave the closest matches and lost nobody; its p95 wait was the same as ±50. A fixed wide window was fastest but gave opponents 76 points apart at the median.
- **The tails pay:** players rated 2100+ (about the top 2.3%) waited 96.4 s at p95 with ±50 and 8 of them gave up; widening halved that wait. With fewer people near them, they need a window that grows.
- **Quiet hour (0.2 players/s):** everyone's wait went up by a factor of 10 or more; widening reached its 400 cap for some (gap p95 201) and the top players waited 266–277 s at p95 under every policy. At that volume no window fixes it: merge queues (modes, regions), allow bots, or show the honest estimated wait.
- **How wait is counted:** my first version counted every player's wait, which put the median near 0.5 s because the second player of each pair is matched almost at once. The table uses the longer of the two waits in each match, which is what the queue feels like.
- **Both players must accept the gap** (`min` of their two windows), so a newcomer with a strict window isn't matched far away just because the other has waited.

## 9. Deep dive: regions and latency
> **In one line:** match within a region first; allow neighbouring regions only after a wait, and never above a ping limit.
>
> **Picture:** play at the nearest pitch if you can; travel to the next town only if nobody local turns up.

```java
import java.util.*;

public class RegionLatency {
    static final String[] REG = {"EU", "NA", "SA"};
    static final double[] SHARE = {0.50, 0.35, 0.15};
    static final int[][] PING = {{30, 90, 190}, {90, 30, 120}, {190, 120, 30}};       // assumed round trips, ms: player region x server region
    record P(int region, double arrived) {}

    // 1v1 ignoring skill; at most one match per player; the server is in the region of the player who waited longer
    static void simulate(String name, double crossAfter, double perSecond) {
        Random rnd = new Random(4646); List<P> q = new ArrayList<>();
        @SuppressWarnings("unchecked") List<Double>[] waits = new List[3]; for (int i = 0; i < 3; i++) waits[i] = new ArrayList<>();
        int matches = 0, highPing = 0, abandoned = 0; double next = -Math.log(1 - rnd.nextDouble()) / perSecond;
        for (double now = 0; now < 3600; now += 0.5) {
            while (next <= now) { double u = rnd.nextDouble(); int r = u < SHARE[0] ? 0 : u < SHARE[0] + SHARE[1] ? 1 : 2; q.add(new P(r, next)); next += -Math.log(1 - rnd.nextDouble()) / perSecond; }
            final double t = now; int before = q.size(); q.removeIf(p -> t - p.arrived() > 300); abandoned += before - q.size();   // gave up after 300 s
            boolean[] used = new boolean[q.size()];
            for (int i = 0; i < q.size(); i++) {
                if (used[i]) continue; P a = q.get(i); int pick = -1;
                for (int j = i + 1; j < q.size() && pick < 0; j++) if (!used[j] && q.get(j).region() == a.region()) pick = j;   // same region first
                if (pick < 0 && now - a.arrived() >= crossAfter)
                    for (int j = i + 1; j < q.size(); j++) if (!used[j] && now - q.get(j).arrived() >= crossAfter && (pick < 0 || PING[q.get(j).region()][a.region()] < PING[q.get(pick).region()][a.region()])) pick = j;
                if (pick < 0) continue;
                used[i] = used[pick] = true; P b = q.get(pick); matches++;
                if (PING[b.region()][a.region()] > 150) highPing++;
                waits[a.region()].add(now - a.arrived()); waits[b.region()].add(now - b.arrived());
            }
            List<P> left = new ArrayList<>(); for (int i = 0; i < q.size(); i++) if (!used[i]) left.add(q.get(i)); q = left;
        }
        System.out.printf("  %-24s %,6d matches, %4.1f%% with a player above 150 ms, %,4d gave up", name, matches, 100.0 * highPing / Math.max(1, matches), abandoned);
        for (int r = 0; r < 3; r++) System.out.printf(" | %s wait p95 %5.1f s", REG[r], pct(waits[r], 95));
        System.out.println();
    }

    static double pct(List<Double> v, double q) { if (v.isEmpty()) return Double.NaN; List<Double> s = new ArrayList<>(v); Collections.sort(s); return s.get((int) Math.ceil(q / 100 * s.size()) - 1); }

    public static void main(String[] a) {
        System.out.println("1v1 across EU (50% of players), NA (35%), SA (15%); assumed pings EU-NA 90, NA-SA 120, EU-SA 190 ms, 30 within a region");
        for (double rate : new double[]{0.1, 0.03}) {
            System.out.printf("%.2f players join per second (a quiet hour or a small game mode):%n", rate);
            simulate("own region only", Double.MAX_VALUE, rate);
            simulate("cross-region after 60 s", 60, rate);
            simulate("cross-region after 10 s", 10, rate);
        }
    }
}
```

Real output (JDK 21):

```text
1v1 across EU (50% of players), NA (35%), SA (15%); assumed pings EU-NA 90, NA-SA 120, EU-SA 190 ms, 30 within a region
0.10 players join per second (a quiet hour or a small game mode):
  own region only             194 matches,  0.0% with a player above 150 ms,    0 gave up | EU wait p95  41.7 s | NA wait p95  62.4 s | SA wait p95 138.1 s
  cross-region after 60 s     194 matches,  1.0% with a player above 150 ms,    0 gave up | EU wait p95  48.2 s | NA wait p95  56.2 s | SA wait p95 138.1 s
  cross-region after 10 s     194 matches,  7.7% with a player above 150 ms,    0 gave up | EU wait p95  27.7 s | NA wait p95  35.0 s | SA wait p95  42.1 s
0.03 players join per second (a quiet hour or a small game mode):
  own region only              60 matches,  0.0% with a player above 150 ms,    2 gave up | EU wait p95 164.5 s | NA wait p95 136.7 s | SA wait p95 229.9 s
  cross-region after 60 s      61 matches,  3.3% with a player above 150 ms,    0 gave up | EU wait p95  90.0 s | NA wait p95 136.7 s | SA wait p95 191.5 s
  cross-region after 10 s      62 matches,  8.1% with a player above 150 ms,    0 gave up | EU wait p95  57.1 s | NA wait p95  81.5 s | SA wait p95  78.1 s
```

- **Small regions suffer first:** with only own-region matches, South America (15% of players) had the longest p95 wait in both quiet settings (138.1 s and 229.9 s).
- **Crossing after 10 s** cut SA's p95 to 42.1 s and 78.1 s, at the cost of 7.7–8.1% of matches having a player above 150 ms. Crossing after 60 s helped less: both players must have waited 60 s, which is rare when few people play.
- **The numbers are small** (60–194 matches in an hour, one seed); the direction is what matters. In a busy hour (not shown in the table; I ran it at 2 players/s first) every region's p95 wait was under 8 s and the cross-region rule never triggered, so the three policies printed identical rows.
- **In practice,** choose the server region minimising the worst player's ping, set per-mode ping limits (stricter for ranked), and let players opt out of far regions (as I know common games do).

## 10. Deep dive: balanced teams and parties
> **In one line:** with 10 players, try all 126 splits; with parties, constrain the split, and match parties against parties when you can.
>
> **Picture:** picking sides for a kick-about: captains choosing in turns is fast, but trying every split is fairer, and friends who insist on the same side make it harder.

```java
import java.util.*;

public class TeamBalance {
    // split 10 players into two teams of 5; the score is |sum(A) - sum(B)| in rating points
    static int diff(int[] r, int mask) { int a = 0, b = 0; for (int i = 0; i < 10; i++) if ((mask >> i & 1) == 1) a += r[i]; else b += r[i]; return Math.abs(a - b); }
    static int arrival(int[] r) { return diff(r, 0b11111); }                         // first 5 who joined vs last 5
    static int pattern(int[] r, String p) {                                         // sort by rating, then deal by a pattern (A = team 1)
        Integer[] o = new Integer[10]; for (int i = 0; i < 10; i++) o[i] = i;
        Arrays.sort(o, (x, y) -> r[y] - r[x]); int mask = 0;
        for (int i = 0; i < 10; i++) if (p.charAt(i) == 'A') mask |= 1 << o[i];
        return diff(r, mask);
    }
    static int greedy(int[] r) {                                                    // strongest first, each to the weaker team that still has room
        Integer[] o = new Integer[10]; for (int i = 0; i < 10; i++) o[i] = i;
        Arrays.sort(o, (x, y) -> r[y] - r[x]); int mask = 0, sa = 0, sb = 0, na = 0, nb = 0;
        for (int i : o) { if (nb == 5 || (na < 5 && sa <= sb)) { mask |= 1 << i; sa += r[i]; na++; } else { sb += r[i]; nb++; } }
        return diff(r, mask);
    }
    static int best(int[] r, int[] party) {                                         // every split with player 0 in team A: 126 of them
        int bestD = Integer.MAX_VALUE;
        for (int mask = 0; mask < 1024; mask++) {
            if (Integer.bitCount(mask) != 5 || (mask & 1) == 0) continue;
            boolean ok = true;                                                      // players in one party stay together
            for (int i = 0; i < 10 && ok; i++) for (int j = 0; j < 10; j++) if (party[i] >= 0 && party[i] == party[j] && ((mask >> i & 1) != (mask >> j & 1))) { ok = false; break; }
            if (ok) bestD = Math.min(bestD, diff(r, mask));
        }
        return bestD;
    }
    static double mean(int[] v) { double s = 0; for (int x : v) s += x; return s / v.length; }
    static int p95(int[] v) { int[] s = v.clone(); Arrays.sort(s); return s[(int) Math.ceil(0.95 * s.length) - 1]; }

    public static void main(String[] a) {
        int lobbies = 10_000; Random rnd = new Random(46);
        int[][] res = new int[6][lobbies]; int bestHits = 0, partyWorse = 0, partyBig = 0;
        String[] names = {"by arrival (first 5 vs last 5)", "sorted, alternate ABABABABAB", "sorted, snake ABBAABBAAB", "greedy: strongest to weaker team", "best of all 126 splits", "best split, a party of 3 and one of 2"};
        for (int l = 0; l < lobbies; l++) {
            int[] r = new int[10];
            int centre = (int) (1500 + 300 * rnd.nextGaussian());                     // one lobby: players near a centre rating
            for (int i = 0; i < 10; i++) r[i] = Math.max(0, centre + (int) (100 * rnd.nextGaussian()));
            int[] noParty = new int[10]; Arrays.fill(noParty, -1);
            int[] party = noParty.clone(); party[0] = party[1] = party[2] = 0; party[3] = party[4] = 1;   // players 0-2 queued together, 3-4 together
            res[0][l] = arrival(r); res[1][l] = pattern(r, "ABABABABAB"); res[2][l] = pattern(r, "ABBAABBAAB");
            res[3][l] = greedy(r); res[4][l] = best(r, noParty); res[5][l] = best(r, party);
            if (res[3][l] == res[4][l]) bestHits++;
            if (res[5][l] > res[4][l]) partyWorse++;
            if (res[5][l] > 100) partyBig++;
        }
        System.out.printf("%,d lobbies of 10 players, ratings within a lobby about +-100 around its centre; team difference = |sum A - sum B|%n", lobbies);
        for (int i = 0; i < 6; i++) System.out.printf("  %-40s mean %6.1f  p95 %4d  max %4d%n", names[i], mean(res[i]), p95(res[i]), Arrays.stream(res[i]).max().getAsInt());
        System.out.printf("  greedy found the best split in %,d lobbies (%.1f%%)%n", bestHits, 100.0 * bestHits / lobbies);
        System.out.printf("  keeping the two parties together made the best split worse in %,d lobbies (%.1f%%); difference above 100 in %,d%n", partyWorse, 100.0 * partyWorse / lobbies, partyBig);
    }
}
```

Real output (JDK 21):

```text
10,000 lobbies of 10 players, ratings within a lobby about +-100 around its centre; team difference = |sum A - sum B|
  by arrival (first 5 vs last 5)           mean  251.2  p95  623  max 1206
  sorted, alternate ABABABABAB             mean  188.7  p95  325  max  556
  sorted, snake ABBAABBAAB                 mean   88.5  p95  220  max  519
  greedy: strongest to weaker team         mean   45.0  p95  130  max  279
  best of all 126 splits                   mean    3.7  p95   11  max  117
  best split, a party of 3 and one of 2    mean   42.0  p95  144  max  601
  greedy found the best split in 809 lobbies (8.1%)
  keeping the two parties together made the best split worse in 8,806 lobbies (88.1%); difference above 100 in 971
```

- **Arrival order is terrible** (mean gap 251.2), and "sort then alternate" still gives one side the best player in every pair (188.7). The snake draft halves that (88.5); greedy halves it again (45.0) but found the best split in only 8.1% of lobbies.
- **Exhaustive is cheap here:** 126 splits of 10 players (C(10,5) / 2) is nothing for a computer; the best split averaged 3.7 points. For larger matches (e.g. 12v12) use greedy plus a few swaps.
- **Parties cost balance:** keeping a party of 3 and a party of 2 together made the best split worse in 88.1% of lobbies, to 42.0 on average. Real matchmakers try to put parties against parties of the same size, and add a small rating bonus for coordination (as I know it).
- **The gap measured here is team totals;** some games also cap the spread inside a team (one 2,400 player with four 1,200s is unfun even if the totals match).

## 11. Deep dive: how fast must the matchmaker be? (timed)
> **In one line:** measure one matchmaker's lookups against the queue sizes the estimates predict.
>
> **Picture:** how long the organiser takes to scan the bench, with 1,000 or 100,000 people on it.

```java
import java.util.*;

public class MatchThroughput {
    // a queue of N waiting players; each arrival is paired with the closest rating within +-50, else it joins the queue
    static long ops; static int matched;
    static double scan(int n, long seed, int arrivals) {
        Random r = new Random(seed); double[] q = new double[n * 2]; int size = 0;
        for (int i = 0; i < n; i++) q[size++] = 1500 + 300 * r.nextGaussian();
        matched = 0; long t0 = System.nanoTime();
        for (int k = 0; k < arrivals; k++) {
            double x = 1500 + 300 * r.nextGaussian(); int best = -1; double bg = 50.0000001;
            for (int i = 0; i < size; i++) { double g = Math.abs(q[i] - x); if (g < bg) { bg = g; best = i; } }   // look at every waiting player
            if (best >= 0) { q[best] = 1500 + 300 * r.nextGaussian(); matched++; }   // matched; a new player replaces the pair so the size stays N
            else q[r.nextInt(size)] = x;                                         // not matched: replace a random waiter (keeps N fixed)
        }
        return (System.nanoTime() - t0) / (double) arrivals;
    }
    static double tree(int n, long seed, int arrivals) {
        Random r = new Random(seed); TreeMap<Double, Integer> q = new TreeMap<>(); List<Double> keys = new ArrayList<>();
        for (int i = 0; i < n; i++) { double v = 1500 + 300 * r.nextGaussian(); q.merge(v, 1, Integer::sum); }
        matched = 0; long t0 = System.nanoTime();
        for (int k = 0; k < arrivals; k++) {
            double x = 1500 + 300 * r.nextGaussian();
            Double lo = q.floorKey(x), hi = q.ceilingKey(x), pick = null;        // the nearest rating on each side: O(log N)
            if (lo != null && x - lo <= 50) pick = lo;
            if (hi != null && hi - x <= 50 && (pick == null || hi - x < x - pick)) pick = hi;
            if (pick != null) { if (q.merge(pick, -1, Integer::sum) == 0) q.remove(pick); matched++; q.merge(1500 + 300 * r.nextGaussian(), 1, Integer::sum); }
            else { Double any = q.higherKey(1500 + 300 * r.nextGaussian()); if (any == null) any = q.firstKey(); if (q.merge(any, -1, Integer::sum) == 0) q.remove(any); q.merge(x, 1, Integer::sum); }
        }
        return (System.nanoTime() - t0) / (double) arrivals;
    }
    public static void main(String[] a) {
        for (int w = 0; w < 3; w++) { scan(10_000, w, 20_000); tree(10_000, w, 200_000); }   // warm-up
        System.out.println("one matchmaker thread; each arrival looks for a rating within +-50; the queue size is held at N");
        for (int n : new int[]{1_000, 10_000, 100_000}) {
            int arrivals = n >= 100_000 ? 2_000 : 20_000;
            double s = scan(n, 7, arrivals); int ms = matched;
            double t = tree(n, 7, 200_000); int mt = matched;
            System.out.printf("  N = %,7d waiting: scan %,10.0f ns per arrival (%,9.0f arrivals/s, %.1f%% matched) | sorted tree %,5.0f ns (%,10.0f arrivals/s, %.1f%% matched) | %,.0fx%n",
                n, s, 1e9 / s, 100.0 * ms / arrivals, t, 1e9 / t, 100.0 * mt / 200_000, s / t);
        }
    }
}
```

Real output (JDK 21):

```text
one matchmaker thread; each arrival looks for a rating within +-50; the queue size is held at N
  N =   1,000 waiting: scan        437 ns per arrival (2,286,567 arrivals/s, 99.9% matched) | sorted tree   499 ns ( 2,002,194 arrivals/s, 99.8% matched) | 1x
  N =  10,000 waiting: scan      3,364 ns per arrival (  297,257 arrivals/s, 100.0% matched) | sorted tree   777 ns ( 1,287,304 arrivals/s, 100.0% matched) | 4x
  N = 100,000 waiting: scan     30,874 ns per arrival (   32,390 arrivals/s, 100.0% matched) | sorted tree 1,315 ns (   760,601 arrivals/s, 100.0% matched) | 23x
```

Over 7 runs:

| Waiting | Scan every ticket | Sorted tree by rating | Tree is faster by |
|---|---|---|---|
| 1,000 | 437–452 ns | 475–525 ns | about 1x (the scan was a little faster) |
| 10,000 | 3,235–3,893 ns | 726–784 ns | 4–5x |
| 100,000 | 30,802–32,403 ns | 1,225–1,390 ns | 23–25x |

- **The estimates say** about 150 joins per second and about 6,700 waiting per region. A scan handles hundreds of thousands of arrivals per second at that size, so one thread per region and mode is plenty.
- **The sorted index** (`TreeMap` by rating: nearest neighbour on each side in O(log N)) matters only for very large pools, such as one global queue for a huge casual mode.
- **What does cost CPU** is team formation: choosing 10 compatible tickets and balancing them is a search, not one lookup. Run it per tick over buckets of similar rating, not over the whole queue.
- **The measurement is single-threaded and in memory;** it measures lookup cost, not match quality (almost every arrival matched, because the simulated queue is dense).

## 12. Ratings
> **In one line:** a number per player per mode that moves after each match by how surprising the result was.
>
> **Picture:** the club's ladder, where beating someone far above you moves you up a lot.

- **Elo (as I know it):** expected score E = 1 / (1 + 10^((Rb − Ra)/400)); after the match R' = R + K × (S − E), with S = 1 for a win, 0 for a loss, and K about 16–40. For teams, use team averages.
- **Uncertainty (Glicko-2, TrueSkill, as I know them):** new players have a wide uncertainty and move fast; it shrinks with games and grows again after a break. Matchmaking can widen windows for uncertain players.
- **Separate visible rank from hidden rating** so players see stable progress while matching uses the precise number.
- **Writes:** about 889 per second at peak (§4); batch them per match and make the update idempotent by match id, so a repeated result doesn't apply twice.

## 13. Concurrency: one player, one match
> **In one line:** the player-state record is the lock; every transition is a conditional write.
>
> **Picture:** a name tag on the bench: once you're picked, your tag goes onto that team's sheet, and nobody else can pick it.

- **Queued → proposed → in match** are conditional updates on the player state ("set proposed for match M if state is queued with ticket T"). If any player's update fails (they left, or another matchmaker took them), the proposal is cancelled and the others go back to the front of the queue.
- **Partitioning avoids most races:** each ticket belongs to one matchmaker partition. Races remain for players in two queues at once (some games allow it, as I know it); the conditional write handles them.
- **Ready check:** if anyone declines or times out, the rest return with their original join time (they shouldn't lose their place), and the decliner gets a short cooldown.
- **Server allocation** is one atomic claim per server slot in the fleet manager, with a lease, so a crash between "allocated" and "match started" frees it ([LLD Day 46](../low-level-design/day-46-idempotency-keys.md) is the same pattern).

## 14. Failures
> **In one line:** a matchmaker crash must not lose the queue or put people in two games.
>
> **Picture:** if the organiser faints, someone else picks up his notebook.

| Failure | Effect | Handling |
|---|---|---|
| Matchmaker process dies | tickets in memory lost | rebuild from the queue service's ticket log or ask clients to rejoin automatically; the new leader starts after a lease |
| Ready check never completes | players stuck | deadlines; a sweeper resets stale "proposed" states |
| No free servers in a region | matches can't start | queue at the director with an honest wait; scale the fleet; offer the next region |
| Thundering rejoin after an outage | everyone queues at once | admission control: a waiting room, staggered retries |
| Rating service down | results can't be written | store results durably (outbox) and apply later; matchmaking uses cached ratings |
| A player disconnects mid-queue | a ghost ticket | heartbeat on the connection; remove after a few missed beats |

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the five programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `Random(seed).nextGaussian()` | normal random numbers, repeatable | ratings |
| `-Math.log(1 - u) / rate` | exponential gaps between arrivals (a Poisson process) | joins |
| `record` | small immutable data | tickets |
| `ArrayList` + `boolean[] used` | a queue scanned in arrival order | the tick-based matchers |
| `TreeMap.floorKey` / `ceilingKey` | nearest keys below and above in O(log N) | §11 |
| `Integer.bitCount`, bit masks | one int per team split | §10's 126 splits |
| `Arrays.sort` with a comparator on indexes | sort players by rating | snake draft, greedy |
| `List.removeIf` | drop tickets that gave up | §9 |
| `System.nanoTime()` | a clock for intervals | §11 |

## 16. Common mistakes
> **In one line:** each of these makes players quit the game.
>
> **Picture:** the club's complaint box.

1. A fixed skill window: either long waits for the tails (§8: 96.4 s p95 for top players) or poor matches for everyone.
2. Tuning only on busy hours: quiet hours and small modes behave completely differently (§8, §9).
3. Matching only within a region with no fallback, or mixing regions without a ping limit.
4. Splitting teams by arrival order or by alternating sorted players (§10).
5. Ignoring parties: a party of five friends against five strangers is not a fair 5v5.
6. Matching each arrival greedily instead of looking at the queue each tick (worse groups for team modes).
7. No "one match per player" guard: double matches after a retry or a second device.
8. Losing queue position after someone else declines the ready check.
9. Building a distributed matching cluster for a queue that fits in one process (§4, §11).
10. Trusting client-reported pings and ratings.

## 17. Every-corner checklist
> **In one line:** go through this before you say "done".
>
> **Picture:** the pre-flight card.

- [ ] Modes, team sizes, party sizes and quality targets (skill gap, ping limit) per mode.
- [ ] Window policy: start, widening rate, cap; per-mode and per-time-of-day tuning; tails checked.
- [ ] Region selection by worst ping; cross-region fallback after a wait; opt-outs.
- [ ] Team balancing: exhaustive for small teams, parties as units, party-vs-party preference.
- [ ] Ticket state machine with conditional writes; ready check with deadlines; requeue at original time.
- [ ] Partitioned matchmakers with leaders; ticket log for recovery.
- [ ] Server allocation with leases; fleet scaling ahead of peaks.
- [ ] Ratings idempotent per match; uncertainty for new players.
- [ ] Metrics: wait percentiles per region, mode and rating band; gaps; abandonment; declines.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **How do you match by skill without long waits?** A window that starts tight and widens with waiting time, up to a cap; both tickets must accept the gap.
2. **What about top players?** They have few peers: widen faster for them, allow wider caps, accept longer waits for ranked, or mix in slightly lower players; measure their waits separately.
3. **How do you pick the region?** Minimise the worst player's ping among regions under the limit; cross regions only after a wait.
4. **How do you balance 5v5?** Try all 126 splits and take the smallest gap; keep parties together; prefer parties against parties.
5. **How does it scale?** Partition by region and mode; each partition is one in-memory matchmaker with a leader; the queue is small (about 40,000 tickets at peak in my estimate).
6. **How do you stop a player being in two matches?** A player-state record updated with conditional writes at each transition.
7. **What if someone declines the ready check?** Cancel, return the others with their original join time, give the decliner a cooldown.
8. **How are ratings computed?** Elo-style updates by surprise, or Glicko/TrueSkill with uncertainty; separate hidden rating from visible rank.
9. **Why ticks instead of matching each arrival at once?** Team modes need groups of compatible tickets; looking at the whole queue every half-second finds better groups.
10. **What do you monitor?** Wait p50/p95 per region, mode and rating band; skill and ping gaps; abandonment; ready-check declines; server allocation time.

## 19. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the support queue.

1. **"Top players wait 10 minutes for ranked."** The window's cap or widening rate is too low for the tail (§8); widen faster above a rating threshold.
2. **"South American players complain about lag."** Cross-region fallback triggers too early or has no ping limit (§9).
3. **"Matches feel one-sided."** Check how teams are split (§10) and whether parties of five meet solo players.
4. **"After the outage, the queue took 20 minutes to recover."** Everyone rejoined at once; add a waiting room and stagger reconnects.
5. **"A player was put in two matches."** The state transition wasn't conditional, or two partitions owned the same player.
6. **"Wait times doubled at 3 a.m."** Normal for the population; merge modes or regions at night and show honest estimates.
7. **"Ratings jumped twice after one game."** The result was delivered twice; make the update idempotent by match id.

## 20. Practice tasks
> **In one line:** do the set, then come back to the checklist.
>
> **Picture:** the training ground.

**Practice:** [Day 46 practice problems](day-46-practice-problems.md): 3 estimates, 3 designs with model answers and 6 Java problems.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the card in your pocket.

- Little's law: joins/s = matches/s × players per match; waiting = joins/s × wait; the queue is small, the fleet is big.
- Window starts tight, widens with wait, capped; both accept; watch the tails and quiet hours.
- Region by worst ping; cross after a wait with a ping limit.
- Teams: all 126 splits for 5v5; parties as units, parties vs parties.
- Partition by region and mode; ticks; conditional player-state writes; ready check with requeue at the original time.
- Ratings: Elo-style surprise, uncertainty, idempotent per match.
