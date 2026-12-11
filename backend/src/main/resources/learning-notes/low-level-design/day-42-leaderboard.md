# Day 42: Design a Game Leaderboard (scores that go up and down; top-K; ranks where equal scores share a place, 1, 2, 2, 4; "who reached the score first" as the tie-break; the players around me; bans that take effect at once; seasons that archive and reset; a HashMap, a TreeSet and a score-count TreeMap kept in step; a list-sorting model on 2,000 random runs; 8 mutants; and 8 real threads where two thread-safe collections together leaked 60,000+ stale entries for 100 players)

**Goal:** design the leaderboard every game, quiz app and fitness challenge has. Interviewers ask it as "design a leaderboard", "top K players", or LeetCode 1244 ("Design A Leaderboard") turned into a full design. The data structures are simple; the questions that sink candidates are the **rules**: what rank do two equal scores get, who is listed first, what a penalty does, what "around me" shows at the edges, and how to keep two structures (a map to find a player and a sorted set to list them) in step, first in one thread and then in many. Proved with 12 tests (including 2,000 random runs against an independently written model) and 8 mutants, plus a real-thread race.

**Run:** `java LeaderboardLld.java` on JDK 21 (about a second, mostly random runs) and `java LeaderRace.java` (5–8 s; its numbers change every run). **Practice set:** [Day 42 practice problems](day-42-practice-problems.md). Related: [Day 10 LRU/LFU cache](day-10-lru-lfu-cache.md) (two structures kept in step), [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 41 connection pool](day-41-connection-pool.md) (the same test style).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `LeaderboardLld` was run 6 more times with identical output (md5 `cc553d06…` each time: 12/12 tests passed, all 8 mutants killed). Its times are plain numbers on a fake clock, so every run is the same. `LeaderRace` uses real threads; its ranges come from 7 runs and **change every run**. What Redis sorted sets do is described **as I know it, not run here**.

**Three things learned while building it:**
- **Changing a score while the entry sits in a `TreeSet` doesn't just give a wrong order; the set can no longer find the entry.** In the `StaleOrder` mutant, after two updates `order.contains(ann)` and `order.remove(ann)` both return `false`, so the stale entry can't even be cleaned up later. The rule: take it out, change it, put it back.
- **Every mutant is also caught by the random runs alone**, from 455 of 2,000 runs (`RefreshOnlyOnRise`: it needs a penalty on a player whose new score ties someone) to 1,927 (`NoFloor`). The real design failed 0 of 2,000. My first version of one hand-written test had a sub-check that compared a string with itself, so it couldn't fail; I merged it into a real check, which is why there are 12 tests, not 13.
- **Two thread-safe collections are not a thread-safe pair.** `ConcurrentHashMap.compute` kept every score right, but updating the `ConcurrentSkipListSet` after `compute` returned left 60,398–70,473 entries in the set for 100 players. Moving the set update inside `compute` fixed the final state, yet a reader scanning the set still saw a count other than 100 in 82–90% of its scans.

---

## 1. Words you need today
> **In one line:** the vocabulary of leaderboards.
>
> **Picture:** the results board at a school sports day.

| Word | Meaning |
|---|---|
| Leaderboard | players listed by score, best first |
| Top-K | the first K players on the board |
| Rank | a player's place number |
| Competition ranking ("1224") | equal scores share a rank, and the next rank skips: 1, 2, 2, 4. Used in most sports and here |
| Dense ranking ("1223") | equal scores share a rank, and the next rank doesn't skip: 1, 2, 2, 3 |
| Tie-break | the rule that decides the **listing order** of equal scores; here: who reached the score first |
| Around me | the players just above and below one player ("you are #57; here are #56 and #58") |
| Penalty | a negative score change; here the score never goes below 0 |
| Ban | removing a cheater at once and refusing their later scores |
| Season | a period after which the board is archived and reset |
| `TreeSet` | a sorted set (a red-black tree): ordered iteration, O(log n) add and remove |
| Order statistic tree | a balanced tree that also stores subtree sizes, so "what is my position?" is O(log n) |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the referee's rule card.

**Functional:**
- `add(name, delta, t)`: add points (positive or negative); a new player starts at 0; the score never goes below 0; returns the new score and rank.
- Equal scores share a rank (competition ranking); among equal scores, whoever reached that score first is listed first. Any real change (up **or** down) resets the time the score was reached; a change of 0, or a penalty stopped at 0, changes nothing.
- `top(k)`: the first k players with their ranks.
- `rank(name)`: 1 + the number of players with a strictly higher score.
- `around(name, n)`: up to n players above and n below; near the top or bottom show fewer, don't shift the window.
- `ban(name, t)`: removed at once, later scores refused, also across seasons.
- `reset(t)`: archive the top 3 and start an empty board; bans stay.

**Non-functional:** every write takes the time, so tests and the model are exact; clear error strings; the same answers on every run; safe under real threads (§10).

**Out of scope (say so):** millions of players across servers (that's the system design version), time-window boards (daily, weekly), friends-only boards, and score validation against cheating (several are in the practice set).

## 3. Entities and responsibilities
> **In one line:** one entry per player, three structures that must agree, and one class with the rules.
>
> **Picture:** a card per runner, a board on the wall sorted by score, and a tally sheet of how many runners have each score.

| Class | Owns | Doesn't own |
|---|---|---|
| `Entry` | name, score, the time the score was reached (`at`), and an update counter (`seq`) to order two changes in the same millisecond | rules |
| `Board` | `players` (name → entry), `order` (sorted set of entries), `perScore` (score → how many players have it), bans, history, clock, season; every rule | storage, networking |
| `Model` (tests only) | one flat list of players, sorted and counted from scratch for every question | anything in production |

## 4. Class diagram and the data flow
> **In one line:** every score change updates all three structures, in a fixed order.
>
> **Picture:** the runner's card is taken off the wall, the number is changed, and it is pinned back in the right place; the tally sheet is updated too.

```text
Board ──owns──► players:  HashMap<name, Entry>          find a player: O(1)
      ──owns──► order:    TreeSet<Entry> by (score desc, at asc, seq asc)   top-K, around me: ordered walk
      ──owns──► perScore: TreeMap<score, count>         rank = 1 + sum of counts above my score
      ──owns──► banned: HashSet<name>, history: List<String>
add(name, d, t):  check time -> refused if banned -> new? create at 0 (in all three)
                  -> ns = max(0, score + d) -> changed?
                  -> order.remove(e) -> perScore: old -1, new +1 -> e.score = ns, e.at = t, e.seq++ -> order.add(e)
ban:   players.remove -> perScore -1 -> order.remove
reset: archive top(3) -> clear all three (bans stay)
```

## 5. APIs
> **In one line:** six methods; writes take the time.
>
> **Picture:** the buttons on the scorekeeper's tablet.

```java
String add(String name, long delta, long t)   // "kim 40 (#2)" / "ERR max is banned" / "ERR empty name"
String top(int k)                             // "1 max 70, 2 zoe 40, 2 amy 40" / "(empty)" / "ERR k must be at least 1"
String rank(String name)                      // "#4 of 4" / "ERR unknown player zed"
String around(String name, int n)             // "1 max 70, [2 amy 40], 2 kim 40"
String ban(String name, long t)               // "banned max" / "ERR max already banned"
String reset(long t)                          // "season 1: 1 amy 40, 1 kim 40, 3 zoe 35"
```

A time earlier than the last write throws `IllegalStateException("time went backwards")`.

## 6. The key design decisions
> **In one line:** rank by counting higher scores, list by a full tie-break, and never change a sorted key in place.
>
> **Picture:** the board on the wall decides who is written first; the tally sheet decides the place number.

1. **Two different questions: place number and listing order.** The rank comes from scores only (equal scores, equal rank); the listing order needs a total order, so the comparator adds the time and then the update counter. Mixing them up gives either "two players at rank 2 but one is 'really' 2nd" or a set that drops a player (a `TreeSet` treats compare = 0 as "the same element").
2. **Competition ranking, not dense.** 50, 40, 40, 40, 10 gives the last player #5: four players are ahead of them. Dense ranking would say #3, which overstates them. Ask the interviewer; sports and most games use competition ranking. The `DenseRank` mutant breaks this.
3. **The tie-break is "reached it first", and any change resets the clock.** A penalty from 50 to 40 means you reach 40 now, after someone who has had 40 for a while. A change of 0 isn't a change. The `RefreshOnlyOnRise` and `ZeroDeltaRefreshes` mutants each break one half. Ordering ties by name (the `TieByName` mutant) is the common shortcut that is simply unfair to players named "Zoe".
4. **Remove, change, re-add.** A `TreeSet` (and a `TreeMap`, a `PriorityQueue`, a `HashSet` with a mutable hash) places an element when it is added. Change its key in place and the element sits in the wrong spot; searches walk the tree by key and miss it (the third line of the program's last block).
5. **A tally of scores makes rank cheap.** `perScore.tailMap(score, false)` sums counts above a score: O(number of distinct higher scores), usually far fewer than players. With millions of players and many distinct scores you'd use an order statistic tree, a Fenwick tree over score buckets, or a skip list with spans; Redis sorted sets use a skip list plus a hash table and answer `ZREVRANK` in O(log n), as I know it.
6. **Floor at 0.** Penalties can't push players below 0; a penalty that hits the floor changes nothing (not even the time). The `NoFloor` mutant breaks it.
7. **Bans act now and remove everywhere.** The player goes from all three structures; a ban list (outside the board) refuses later scores, also after a season reset. The `GhostAfterBan` mutant leaves the entry in the sorted set, so the banned player still shows in top-K.
8. **"Around me" shows fewer at the edges.** The leader asking for 2 around gets themselves plus 2 below, not a shifted window of 5 that pretends to be centred. The `ShiftedWindow` mutant shifts. (Both are defensible products; pick one and state it.)

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests, 8 mutants and the random-run counts in one file.
>
> **Picture:** the working scoreboard.

```java
import java.util.*;
import java.util.concurrent.Callable;

public class LeaderboardLld {                                                   // a game leaderboard: scores, top-K, ranks with ties, "players around me", bans, seasons; an explicit clock so every run is the same
    static final class Entry { final String name; long score, at, seq; Entry(String n) { name = n; } }   // at = when the current score was reached; seq breaks ties within one millisecond

    static class Board {
        final Map<String, Entry> players = new HashMap<>();                    // name -> entry: find a player in O(1)
        final TreeSet<Entry> order = new TreeSet<>(this::compare);             // best first: iterate for top-K
        final TreeMap<Long, Integer> perScore = new TreeMap<>();               // score -> how many players have it: rank = 1 + players with a higher score
        final Set<String> banned = new HashSet<>(); final List<String> history = new ArrayList<>();
        long clock = 0, seq = 0; int season = 1;

        // ---- hooks: one rule each (the tests' mutants override them) ----
        boolean removeBeforeUpdate() { return true; }
        boolean tieByTime() { return true; }
        boolean competitionRank() { return true; }
        boolean floorAtZero() { return true; }
        boolean zeroChangeIsNoop() { return true; }
        boolean banRemovesFromOrder() { return true; }
        boolean clampAround() { return true; }
        boolean refreshOnDecrease() { return true; }

        int compare(Entry a, Entry b) {                                         // higher score first; equal scores: who reached it first; then the order of updates
            if (a.score != b.score) return Long.compare(b.score, a.score);
            if (!tieByTime()) return a.name.compareTo(b.name);
            return a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.seq, b.seq);
        }
        void time(long t) { if (t < clock) throw new IllegalStateException("time went backwards"); clock = t; }
        void count(long s, int d) { int c = perScore.merge(s, d, Integer::sum); if (c == 0) perScore.remove(s); }
        int rankOf(long s) { int r = 1; for (int c : perScore.tailMap(s, false).values()) r += competitionRank() ? c : 1; return r; }   // O(distinct higher scores)

        String add(String name, long delta, long t) {
            time(t);
            if (name.isEmpty()) return "ERR empty name";
            if (banned.contains(name)) return "ERR " + name + " is banned";
            Entry e = players.get(name);
            if (e == null) { e = new Entry(name); e.at = t; e.seq = ++seq; players.put(name, e); count(0, 1); order.add(e); }   // a new player starts at 0
            long ns = e.score + delta; if (floorAtZero() && ns < 0) ns = 0;
            boolean refresh = ns > e.score || ns < e.score && refreshOnDecrease() || ns == e.score && !zeroChangeIsNoop();
            if (ns != e.score || refresh) {
                if (removeBeforeUpdate()) order.remove(e);                      // a TreeSet places an entry when it is added: take it out BEFORE changing what it is sorted by
                count(e.score, -1); e.score = ns; count(ns, 1);
                if (refresh) { e.at = t; e.seq = ++seq; }
                if (removeBeforeUpdate()) order.add(e);
            }
            return name + " " + e.score + " (#" + rankOf(e.score) + ")";
        }
        String top(int k) {
            if (k < 1) return "ERR k must be at least 1";
            StringBuilder sb = new StringBuilder(); int pos = 0, rank = 0; long prev = Long.MIN_VALUE;
            for (Entry e : order) {
                if (pos == k) break;
                pos++; if (e.score != prev) { rank = competitionRank() ? pos : rank + 1; prev = e.score; }   // 1, 2, 2, 4: equal scores share a rank, the next rank skips
                sb.append(pos > 1 ? ", " : "").append(rank).append(' ').append(e.name).append(' ').append(e.score);
            }
            return pos == 0 ? "(empty)" : sb.toString();
        }
        String rank(String name) { Entry e = players.get(name); return e == null ? "ERR unknown player " + name : "#" + rankOf(e.score) + " of " + players.size(); }
        String around(String name, int n) {
            Entry e = players.get(name); if (e == null) return "ERR unknown player " + name; if (n < 0) return "ERR n must be at least 0";
            List<Entry> all = new ArrayList<>(order); int i = all.indexOf(e), lo = i - n, hi = i + n, last = all.size() - 1;
            if (clampAround()) { lo = Math.max(0, lo); hi = Math.min(last, hi); }        // near the top or bottom: show fewer, don't shift
            else { if (lo < 0) { hi -= lo; lo = 0; } if (hi > last) { lo = Math.max(0, lo - (hi - last)); hi = last; } hi = Math.min(last, hi); }
            StringBuilder sb = new StringBuilder();
            for (int j = lo; j <= hi; j++) { Entry x = all.get(j); String s = rankOf(x.score) + " " + x.name + " " + x.score; sb.append(j > lo ? ", " : "").append(x == e ? "[" + s + "]" : s); }
            return sb.toString();
        }
        String ban(String name, long t) {
            time(t); if (!banned.add(name)) return "ERR " + name + " already banned";
            Entry e = players.remove(name);
            if (e != null) { count(e.score, -1); if (banRemovesFromOrder()) order.remove(e); }
            return "banned " + name;
        }
        String reset(long t) {                                                  // a new season: archive the top 3 and start from nothing; bans stay
            time(t); String line = "season " + season + ": " + top(3); history.add(line); season++;
            players.clear(); order.clear(); perScore.clear(); return line;
        }
        String stats() { return "players=" + players.size() + " banned=" + banned.size() + " season=" + season; }
    }

    // ---- mutants: each breaks one rule ----
    static class StaleOrder extends Board { boolean removeBeforeUpdate() { return false; } }
    static class TieByName extends Board { boolean tieByTime() { return false; } }
    static class DenseRank extends Board { boolean competitionRank() { return false; } }
    static class NoFloor extends Board { boolean floorAtZero() { return false; } }
    static class ZeroDeltaRefreshes extends Board { boolean zeroChangeIsNoop() { return false; } }
    static class GhostAfterBan extends Board { boolean banRemovesFromOrder() { return false; } }
    static class ShiftedWindow extends Board { boolean clampAround() { return false; } }
    static class RefreshOnlyOnRise extends Board { boolean refreshOnDecrease() { return false; } }
    interface Factory { Board make(); }

    // ---- an independent model: one flat list, sorted and counted from scratch on every question ----
    static final class Model {
        static final class P { String name; long score, at, stamp; }
        final List<P> ps = new ArrayList<>(); final List<String> bans = new ArrayList<>(); long clock = 0, stamps = 0; int season = 1;
        void time(long t) { if (t < clock) throw new IllegalStateException("time went backwards"); clock = t; }
        P find(String n) { for (P p : ps) if (p.name.equals(n)) return p; return null; }
        List<P> sorted() {
            List<P> r = new ArrayList<>(ps);
            r.sort((x, y) -> x.score != y.score ? (y.score > x.score ? 1 : -1) : x.at != y.at ? (x.at < y.at ? -1 : 1) : Long.compare(x.stamp, y.stamp));
            return r;
        }
        int rank(long s) { int r = 1; for (P p : ps) if (p.score > s) r++; return r; }
        String add(String n, long d, long t) {
            time(t); if (n.isEmpty()) return "ERR empty name"; if (bans.contains(n)) return "ERR " + n + " is banned";
            P p = find(n); if (p == null) { p = new P(); p.name = n; p.at = t; p.stamp = ++stamps; ps.add(p); }
            long ns = Math.max(0, p.score + d); if (ns != p.score) { p.score = ns; p.at = t; p.stamp = ++stamps; }
            return n + " " + p.score + " (#" + rank(p.score) + ")";
        }
        String line(P p) { return rank(p.score) + " " + p.name + " " + p.score; }
        String top(int k) {
            if (k < 1) return "ERR k must be at least 1"; List<P> s = sorted(); if (s.isEmpty()) return "(empty)";
            List<String> out = new ArrayList<>(); for (int j = 0; j < Math.min(k, s.size()); j++) out.add(line(s.get(j))); return String.join(", ", out);
        }
        String rankQ(String n) { P p = find(n); return p == null ? "ERR unknown player " + n : "#" + rank(p.score) + " of " + ps.size(); }
        String around(String n, int w) {
            P p = find(n); if (p == null) return "ERR unknown player " + n; if (w < 0) return "ERR n must be at least 0";
            List<P> s = sorted(); int i = s.indexOf(p); List<String> out = new ArrayList<>();
            for (int j = Math.max(0, i - w); j <= Math.min(s.size() - 1, i + w); j++) out.add(j == i ? "[" + line(s.get(j)) + "]" : line(s.get(j)));
            return String.join(", ", out);
        }
        String ban(String n, long t) { time(t); if (bans.contains(n)) return "ERR " + n + " already banned"; bans.add(n); ps.remove(find(n)); return "banned " + n; }
        String reset(long t) { time(t); String l = "season " + season + ": " + top(3); season++; ps.clear(); return l; }
        String stats() { return "players=" + ps.size() + " banned=" + bans.size() + " season=" + season; }
    }

    static String err(Callable<String> c) { try { return c.call(); } catch (Exception e) { return "ERR " + e.getMessage(); } }
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Board b = f.make(); Model m = new Model();
        String[] names = {"ann", "bob", "cat", "dan", "eve", "fay"}; long[] deltas = {0, 5, -5, 10, 10, -10, 20, 30, -30};
        long now = 0, clk = 0; int ops = 10 + r.nextInt(50);
        for (int k = 0; k < ops; k++) {
            now += r.nextInt(3) == 0 ? 0 : r.nextInt(5); final long t = now; double x = r.nextDouble(); String n = names[r.nextInt(names.length)], a, c;
            if (x < .5) { long d = r.nextInt(4) == 0 ? r.nextInt(61) - 30 : deltas[r.nextInt(deltas.length)]; a = err(() -> b.add(n, d, t)); c = err(() -> m.add(n, d, t)); clk = t; }
            else if (x < .62) { int kk = r.nextInt(8); a = b.top(kk); c = m.top(kk); }
            else if (x < .72) { a = b.rank(n); c = m.rankQ(n); }
            else if (x < .84) { int w = r.nextInt(12) == 0 ? -1 : r.nextInt(4); a = b.around(n, w); c = m.around(n, w); }
            else if (x < .88) { a = err(() -> b.ban(n, t)); c = err(() -> m.ban(n, t)); clk = t; }
            else if (x < .92) { a = err(() -> b.reset(t)); c = err(() -> m.reset(t)); clk = t; }
            else if (x < .94 && clk > 0) { long back = Math.max(0, clk - 1 - r.nextInt(3)); a = err(() -> b.add(n, 1, back)); c = err(() -> m.add(n, 1, back)); if (!a.equals("ERR time went backwards")) return false; }
            else { a = err(() -> b.add("", 5, t)); c = err(() -> m.add("", 5, t)); clk = t; }
            if (!a.equals(c) || !b.top(100).equals(m.top(100)) || !b.stats().equals(m.stats())) return false;
        }
        return true;
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        { Board b = f.make(); b.add("ann", 50, 1); b.add("bob", 30, 2); b.add("cat", 10, 3);
          check("happy path: three players, top 3 is best first with ranks 1, 2, 3", b.top(3).equals("1 ann 50, 2 bob 30, 3 cat 10") && b.top(10).equals(b.top(3))); }
        { Board b = f.make(); b.add("zoe", 40, 1); b.add("amy", 40, 2); b.add("max", 60, 3); b.add("kim", 10, 4);
          check("ties: equal scores share a rank and the next rank skips (1, 2, 2, 4); who reached 40 first (zoe) is listed first",
              b.top(4).equals("1 max 60, 2 zoe 40, 2 amy 40, 4 kim 10") && b.rank("kim").equals("#4 of 4")); }
        { Board b = f.make(); b.add("ann", 10, 1); b.add("bob", 20, 2); b.add("cat", 30, 3); b.add("ann", 25, 4); b.add("bob", 20, 5);
          check("a changed score moves the player: ann 35 passes cat, bob 40 passes both; each player listed once",
              b.top(5).equals("1 bob 40, 2 ann 35, 3 cat 30") && b.order.size() == 3 && b.rank("ann").equals("#2 of 3")); }
        { Board b = f.make(); String x = b.add("dan", 5, 1), y = b.add("dan", -20, 2), z = b.add("dan", 3, 3);
          check("scores never go below 0: 5 - 20 = 0, then + 3 = 3", x.equals("dan 5 (#1)") && y.equals("dan 0 (#1)") && z.equals("dan 3 (#1)")); }
        { Board b = f.make(); b.add("zoe", 40, 1); b.add("amy", 40, 2); b.add("zoe", 0, 3); String first = b.top(2); b.add("amy", -50, 4); b.add("amy", 40, 5); b.add("ann", -5, 6); b.add("ann", 40, 7);
          check("a change of 0 keeps the time a score was reached (zoe stays ahead of amy at 40); a penalty stopped at 0 changes nothing either",
              first.equals("1 zoe 40, 1 amy 40") && b.top(3).equals("1 zoe 40, 1 amy 40, 1 ann 40")); }
        { Board b = f.make(); b.add("zoe", 50, 1); b.add("amy", 40, 2); b.add("zoe", -10, 3);
          check("a penalty also resets the time: zoe drops to 40 at time 3, after amy reached 40 at time 2, so amy is listed first", b.top(2).equals("1 amy 40, 1 zoe 40")); }
        { Board b = f.make(); b.add("ann", 50, 1); b.add("bot", 99, 2); b.add("bob", 30, 3); String x = b.ban("bot", 4); b.reset(5); String y = b.add("bot", 10, 6);
          Board c = f.make(); c.add("ann", 50, 1); c.add("bot", 99, 2); c.add("bob", 30, 3); c.ban("bot", 4);
          check("a ban removes the player from the board at once, refuses later scores, and survives a season reset",
              x.equals("banned bot") && c.top(3).equals("1 ann 50, 2 bob 30") && c.rank("bot").equals("ERR unknown player bot") && y.equals("ERR bot is banned")); }
        { Board b = f.make(); String[] ns = {"p1", "p2", "p3", "p4", "p5", "p6"}; for (int i = 0; i < 6; i++) b.add(ns[i], 60 - 10 * i, i + 1);
          check("around me: n = 1 shows one above and one below; at the top or the bottom it shows fewer instead of shifting",
              b.around("p3", 1).equals("2 p2 50, [3 p3 40], 4 p4 30") && b.around("p1", 2).equals("[1 p1 60], 2 p2 50, 3 p3 40") && b.around("p6", 1).equals("5 p5 20, [6 p6 10]")); }
        { Board b = f.make(); String e = b.reset(0); b.add("ann", 50, 1); b.add("bob", 50, 2); b.add("cat", 20, 3); b.add("dan", 10, 4); String s = b.reset(5);
          check("a season reset archives the top 3 (ties included as listed) and starts empty",
              e.equals("season 1: (empty)") && s.equals("season 2: 1 ann 50, 1 bob 50, 3 cat 20") && b.top(3).equals("(empty)") && b.stats().equals("players=0 banned=0 season=3")); }
        { Board b = f.make(); b.add("a", 50, 1); b.add("b", 40, 2); b.add("c", 40, 3); b.add("d", 40, 4); b.add("e", 10, 5);
          check("rank counts players with a strictly higher score: 50, 40, 40, 40, 10 gives the last player #5, not #3", b.rank("e").equals("#5 of 5") && b.rank("c").equals("#2 of 5")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random runs (scores up and down, ties, top-K, ranks, around me, bans, resets, bad input) match the list model", ok); }
        { Board b = f.make(); b.add("ann", 5, 10);
          check("bad input is refused: time going backwards, k < 1, an unknown player, an empty name, n < 0, a second ban",
              err(() -> b.add("ann", 5, 9)).equals("ERR time went backwards") && b.top(0).equals("ERR k must be at least 1") && b.rank("zed").equals("ERR unknown player zed")
              && b.add("", 5, 11).equals("ERR empty name") && b.around("ann", -1).equals("ERR n must be at least 0") && b.ban("x", 12).equals("banned x") && b.ban("x", 13).equals("ERR x already banned")); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo (time in seconds of a match):");
        Board g = new Board();
        Object[][] steps = {
            {"zoe scores 40 at 10", (Callable<String>) () -> g.add("zoe", 40, 10)},
            {"amy scores 40 at 12 (a tie)", (Callable<String>) () -> g.add("amy", 40, 12)},
            {"max scores 70 at 15", (Callable<String>) () -> g.add("max", 70, 15)},
            {"kim scores 25 at 15", (Callable<String>) () -> g.add("kim", 25, 15)},
            {"top 3", (Callable<String>) () -> g.top(3)},
            {"zoe gets a 0-point event at 20", (Callable<String>) () -> g.add("zoe", 0, 20) + " / " + g.top(3)},
            {"kim scores 15 at 22 (now 40 too)", (Callable<String>) () -> g.add("kim", 15, 22) + " / " + g.top(4)},
            {"zoe loses 5 at 30 (penalty)", (Callable<String>) () -> g.add("zoe", -5, 30)},
            {"around amy, n = 1", (Callable<String>) () -> g.around("amy", 1)},
            {"rank of zoe", (Callable<String>) () -> g.rank("zoe")},
            {"max is caught cheating at 40", (Callable<String>) () -> g.ban("max", 40) + " / " + g.top(3)},
            {"max tries to score at 41", (Callable<String>) () -> g.add("max", 10, 41)},
            {"season ends at 60", (Callable<String>) () -> g.reset(60) + " / " + g.stats()}};
        for (Object[] s : steps) { try { System.out.printf("  %-34s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        System.out.println("tests on the real design:");
        boolean ok = suite(Board::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("StaleOrder", StaleOrder::new); muts.put("TieByName", TieByName::new); muts.put("DenseRank", DenseRank::new); muts.put("NoFloor", NoFloor::new);
        muts.put("ZeroDeltaRefreshes", ZeroDeltaRefreshes::new); muts.put("GhostAfterBan", GhostAfterBan::new); muts.put("ShiftedWindow", ShiftedWindow::new); muts.put("RefreshOnlyOnRise", RefreshOnlyOnRise::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (RuntimeException e2) { survived = false; threw = e2.toString(); }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing tests, then a test threw: " + threw + ")" : "killed (" + fails + " failing tests)"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { boolean same; try { same = randomRun(mu.getValue(), sd); } catch (RuntimeException e3) { same = false; } if (!same) bad++; }
            alone.append(String.format("  %-18s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Board::new, sd)) realBad++;
        System.out.println("  real design        fails " + realBad + " of 2,000 random runs");
        System.out.println("what StaleOrder does (scores changed while the entries sit in the TreeSet):");
        Board st = new StaleOrder(); st.add("ann", 10, 1); st.add("bob", 20, 2); st.add("cat", 30, 3); st.add("ann", 25, 4); st.add("bob", 20, 5);
        Entry ann = st.players.get("ann");
        System.out.println("  top 3 = " + st.top(3) + "   (should be 1 bob 40, 2 ann 35, 3 cat 30)");
        System.out.println("  order.contains(ann) = " + st.order.contains(ann) + ", order.remove(ann) = " + st.order.remove(ann) + ", size after remove = " + st.order.size());
    }
}
```

Real output (JDK 21):

```text
demo (time in seconds of a match):
  zoe scores 40 at 10                -> zoe 40 (#1)
  amy scores 40 at 12 (a tie)        -> amy 40 (#1)
  max scores 70 at 15                -> max 70 (#1)
  kim scores 25 at 15                -> kim 25 (#4)
  top 3                              -> 1 max 70, 2 zoe 40, 2 amy 40
  zoe gets a 0-point event at 20     -> zoe 40 (#2) / 1 max 70, 2 zoe 40, 2 amy 40
  kim scores 15 at 22 (now 40 too)   -> kim 40 (#2) / 1 max 70, 2 zoe 40, 2 amy 40, 2 kim 40
  zoe loses 5 at 30 (penalty)        -> zoe 35 (#4)
  around amy, n = 1                  -> 1 max 70, [2 amy 40], 2 kim 40
  rank of zoe                        -> #4 of 4
  max is caught cheating at 40       -> banned max / 1 amy 40, 1 kim 40, 3 zoe 35
  max tries to score at 41           -> ERR max is banned
  season ends at 60                  -> season 1: 1 amy 40, 1 kim 40, 3 zoe 35 / players=0 banned=1 season=2
tests on the real design:
  PASS happy path: three players, top 3 is best first with ranks 1, 2, 3
  PASS ties: equal scores share a rank and the next rank skips (1, 2, 2, 4); who reached 40 first (zoe) is listed first
  PASS a changed score moves the player: ann 35 passes cat, bob 40 passes both; each player listed once
  PASS scores never go below 0: 5 - 20 = 0, then + 3 = 3
  PASS a change of 0 keeps the time a score was reached (zoe stays ahead of amy at 40); a penalty stopped at 0 changes nothing either
  PASS a penalty also resets the time: zoe drops to 40 at time 3, after amy reached 40 at time 2, so amy is listed first
  PASS a ban removes the player from the board at once, refuses later scores, and survives a season reset
  PASS around me: n = 1 shows one above and one below; at the top or the bottom it shows fewer instead of shifting
  PASS a season reset archives the top 3 (ties included as listed) and starts empty
  PASS rank counts players with a strictly higher score: 50, 40, 40, 40, 10 gives the last player #5, not #3
  PASS 2,000 random runs (scores up and down, ties, top-K, ranks, around me, bans, resets, bad input) match the list model
  PASS bad input is refused: time going backwards, k < 1, an unknown player, an empty name, n < 0, a second ban
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  StaleOrder: killed (4 failing tests)
  TieByName: killed (3 failing tests)
  DenseRank: killed (4 failing tests)
  NoFloor: killed (3 failing tests)
  ZeroDeltaRefreshes: killed (2 failing tests)
  GhostAfterBan: killed (2 failing tests)
  ShiftedWindow: killed (2 failing tests)
  RefreshOnlyOnRise: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  StaleOrder         fails 1,906 of 2,000 random runs
  TieByName          fails 1,544 of 2,000 random runs
  DenseRank          fails 1,017 of 2,000 random runs
  NoFloor            fails 1,927 of 2,000 random runs
  ZeroDeltaRefreshes fails 716 of 2,000 random runs
  GhostAfterBan      fails 874 of 2,000 random runs
  ShiftedWindow      fails 580 of 2,000 random runs
  RefreshOnlyOnRise  fails 455 of 2,000 random runs
  real design        fails 0 of 2,000 random runs
what StaleOrder does (scores changed while the entries sit in the TreeSet):
  top 3 = 1 ann 35, 2 bob 40, 3 cat 30   (should be 1 bob 40, 2 ann 35, 3 cat 30)
  order.contains(ann) = false, order.remove(ann) = false, size after remove = 3
```

## 8. How the built-in pieces work inside
> **In one line:** what the Java pieces used here do, with equivalent code and cost.
>
> **Picture:** the gears behind the board.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeSet<Entry>(comparator)` | a red-black tree (it is a `TreeMap` with a dummy value); every search walks from the root comparing keys | a sorted list with binary search, but O(log n) inserts | O(log n) add, remove, contains; ordered walk O(k) for k items |
| `new ArrayList<>(order)` + `indexOf` (around me) | copies the set in order, then a linear search by `equals` | walking the tree and counting | O(n): fine for a demo; use an order statistic tree at scale |
| `TreeMap.tailMap(score, false)` | a view of the keys above `score`; iterating it walks the tree from that key | a loop over sorted keys | O(log n + distinct higher scores) |
| `Map.merge(k, d, Integer::sum)` | get, combine, put in one call; returns the new value | `put(k, get(k) + d)` | O(1) for `HashMap`, O(log n) for `TreeMap` |
| `HashMap` (players) | buckets by hash | array of lists | O(1) average |
| `ConcurrentHashMap.compute` (§10) | locks the bucket's first node (or CAS on an empty bucket) and runs your function while holding it; other keys proceed in parallel | `synchronized` per key | O(1) + your function; keep it short, don't touch other keys of the same map inside |
| `ConcurrentSkipListSet` (§10) | a lock-free skip list (towers of linked nodes changed with compare-and-set); iterators are weakly consistent: they don't throw, but may or may not see changes made during the walk | a sorted set under a lock | O(log n) expected |
| `record E(...)` (§10) | an immutable class with `equals`/`hashCode` from its fields | a final class written by hand | O(1) |
| `Comparator.comparingLong(...).thenComparingLong(...)` | chains comparators: the next one is used only when the previous says equal | an `if` chain | O(1) |
| `CountDownLatch(1)` | threads wait until the count reaches 0, then all go together | a flag and `wait`/`notifyAll` | O(1) |

## 9. Dry run of the demo
> **In one line:** the demo's story, line by line.
>
> **Picture:** one minute of a match, with a scorekeeper calling out the board.

| Time (s) | Action | Rule at work | Result |
|---|---|---|---|
| 10 | zoe +40 | new player at 0, then 40, reached at 10 | zoe 40 (#1) |
| 12 | amy +40 | equal score shares the rank; listed after zoe (reached later) | amy 40 (#1) |
| 15 | max +70, kim +25 | ranks by higher scores | max #1; kim #4 (three players above) |
| | top 3 | competition ranking | 1 max 70, 2 zoe 40, 2 amy 40 |
| 20 | zoe +0 | no change: the time stays 10 | still ahead of amy |
| 22 | kim +15 | kim reaches 40 at 22, the latest | 2 zoe, 2 amy, 2 kim (all at 40) |
| 30 | zoe −5 | real change: 35, reached at 30 | zoe 35 (#4) |
| | around amy, 1 | amy now second in the list | 1 max 70, [2 amy 40], 2 kim 40 |
| 40 | ban max | removed from all three structures | 1 amy 40, 1 kim 40, 3 zoe 35 |
| 41 | max +10 | ban list | ERR max is banned |
| 60 | reset | archive top 3, clear; ban stays | players=0 banned=1 season=2 |

Notice that after the ban **two players share rank 1** and the next rank is 3: that's competition ranking doing its job, and the reason a UI should not show "1st" next to both without thought.

## 10. Concurrency: 8 threads, 100 players, 2,000,000 score updates
> **In one line:** a plain map loses updates; one lock is correct but slow; two concurrent collections updated in two steps fall apart; the per-key fix is correct for writers but readers still see torn states.
>
> **Picture:** eight scorekeepers updating one wall board at once: they rub out each other's numbers, or pin up a new card before the old one is taken down.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class LeaderRace {                                                       // 8 threads add +1 to random players among 100; 2,000,000 adds in total. Numbers change every run.
    static final int THREADS = 8, PLAYERS = 100, PER_THREAD = 250_000, TOTAL = THREADS * PER_THREAD;
    record E(String name, long score, long seq) {}
    static final Comparator<E> BEST = Comparator.comparingLong((E e) -> -e.score).thenComparingLong(E::seq).thenComparing(E::name);
    static final String[] NAMES = new String[PLAYERS]; static { for (int i = 0; i < PLAYERS; i++) NAMES[i] = "p" + i; }

    static long runThreads(Runnable job) throws Exception {                    // starts 8 daemon threads together; returns elapsed ms
        CountDownLatch go = new CountDownLatch(1); List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) { Thread t = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } job.run(); }); t.setDaemon(true); ts.add(t); t.start(); }
        long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(60_000); return (System.nanoTime() - t0) / 1_000_000;
    }
    static String check(Map<String, Long> scores, Set<E> set) {                // does the sorted set agree with the score map? (one entry per player, same score)
        Map<String, Integer> seen = new HashMap<>(); int wrong = 0;
        for (E e : set) { seen.merge(e.name(), 1, Integer::sum); if (scores.get(e.name()) != e.score()) wrong++; }
        int dup = 0, missing = 0; for (String n : NAMES) { int c = seen.getOrDefault(n, 0); if (c == 0) missing++; if (c > 1) dup++; }
        return "set size " + set.size() + ", players listed twice or more " + dup + ", missing " + missing + ", stale entries " + wrong;
    }
    static long sum(Map<String, Long> m) { long s = 0; for (long v : m.values()) s += v; return s; }

    public static void main(String[] args) throws Exception {
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT and is not printed
            boolean show = round == 1;
            // (a) a plain HashMap, get then put, no lock
            Map<String, Long> a = new HashMap<>(); for (String n : NAMES) a.put(n, 0L);
            long ta = runThreads(() -> { ThreadLocalRandom r = ThreadLocalRandom.current(); for (int i = 0; i < PER_THREAD; i++) { String n = NAMES[r.nextInt(PLAYERS)]; a.put(n, a.get(n) + 1); } });
            if (show) System.out.printf("(a) HashMap get+put, no lock:          %,d of %,d adds kept, %,d lost (%.1f%%), %d ms%n", sum(a), TOTAL, TOTAL - sum(a), 100.0 * (TOTAL - sum(a)) / TOTAL, ta);
            // (b) one lock around the map and the TreeSet
            Map<String, Long> bm = new HashMap<>(); TreeSet<E> bs = new TreeSet<>(BEST); Map<String, E> be = new HashMap<>(); long[] bseq = {0}; Object lock = new Object();
            for (String n : NAMES) { E e = new E(n, 0, bseq[0]++); bm.put(n, 0L); be.put(n, e); bs.add(e); }
            long tb = runThreads(() -> { ThreadLocalRandom r = ThreadLocalRandom.current(); for (int i = 0; i < PER_THREAD; i++) { String n = NAMES[r.nextInt(PLAYERS)];
                synchronized (lock) { E old = be.get(n); E ne = new E(n, old.score() + 1, bseq[0]++); bs.remove(old); bs.add(ne); be.put(n, ne); bm.put(n, ne.score()); } } });
            if (show) System.out.printf("(b) synchronized map + TreeSet:        %,d kept, %s, %d ms%n", sum(bm), check(bm, bs), tb);
            // (c) ConcurrentHashMap.compute for the score, ConcurrentSkipListSet updated AFTER compute returns
            ConcurrentHashMap<String, E> cm = new ConcurrentHashMap<>(); ConcurrentSkipListSet<E> cs = new ConcurrentSkipListSet<>(BEST); AtomicLong cseq = new AtomicLong();
            for (String n : NAMES) { E e = new E(n, 0, cseq.getAndIncrement()); cm.put(n, e); cs.add(e); }
            long tc = runThreads(() -> { ThreadLocalRandom r = ThreadLocalRandom.current(); for (int i = 0; i < PER_THREAD; i++) { String n = NAMES[r.nextInt(PLAYERS)]; E[] h = new E[2];
                cm.compute(n, (k, old) -> { h[0] = old; h[1] = new E(k, old.score() + 1, cseq.getAndIncrement()); return h[1]; });
                cs.remove(h[0]); cs.add(h[1]); } });                            // two thread-safe structures, two separate steps
            Map<String, Long> cScores = new HashMap<>(); cm.forEach((k, v) -> cScores.put(k, v.score()));
            if (show) System.out.printf("(c) CHM.compute, then set remove/add:  %,d kept, %s, %d ms%n", sum(cScores), check(cScores, cs), tc);
            // (d) the set update INSIDE compute (per-player lock), plus a reader that counts the entries it sees
            ConcurrentHashMap<String, E> dm = new ConcurrentHashMap<>(); ConcurrentSkipListSet<E> ds = new ConcurrentSkipListSet<>(BEST); AtomicLong dseq = new AtomicLong();
            for (String n : NAMES) { E e = new E(n, 0, dseq.getAndIncrement()); dm.put(n, e); ds.add(e); }
            AtomicBoolean done = new AtomicBoolean(); long[] reads = {0, 0};
            Thread reader = new Thread(() -> { while (!done.get()) { int c = 0; for (E e : ds) c++; reads[0]++; if (c != PLAYERS) reads[1]++; } }); reader.setDaemon(true); reader.start();
            long td = runThreads(() -> { ThreadLocalRandom r = ThreadLocalRandom.current(); for (int i = 0; i < PER_THREAD; i++) { String n = NAMES[r.nextInt(PLAYERS)];
                dm.compute(n, (k, old) -> { E ne = new E(k, old.score() + 1, dseq.getAndIncrement()); ds.remove(old); ds.add(ne); return ne; }); } });
            done.set(true); reader.join(10_000);
            Map<String, Long> dScores = new HashMap<>(); dm.forEach((k, v) -> dScores.put(k, v.score()));
            if (show) System.out.printf("(d) set update inside compute:         %,d kept, %s, %d ms; the reader saw %,d of %,d full scans with a count other than %d%n", sum(dScores), check(dScores, ds), td, reads[1], reads[0], PLAYERS);
            // (e) one thread, no sharing: the same 2,000,000 adds
            Map<String, E> em = new HashMap<>(); TreeSet<E> es = new TreeSet<>(BEST); long eseq = 0; for (String n : NAMES) { E e = new E(n, 0, eseq++); em.put(n, e); es.add(e); }
            long t0 = System.nanoTime(); ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < TOTAL; i++) { String n = NAMES[r.nextInt(PLAYERS)]; E old = em.get(n), ne = new E(n, old.score() + 1, eseq++); es.remove(old); es.add(ne); em.put(n, ne); }
            long te = (System.nanoTime() - t0) / 1_000_000;
            if (show) System.out.printf("(e) one thread, map + TreeSet:         %,d adds, %d ms%n", TOTAL, te);
        }
    }
}
```

Real output (JDK 21):

```text
(a) HashMap get+put, no lock:          1,708,723 of 2,000,000 adds kept, 291,277 lost (14.6%), 85 ms
(b) synchronized map + TreeSet:        2,000,000 kept, set size 100, players listed twice or more 0, missing 0, stale entries 0, 921 ms
(c) CHM.compute, then set remove/add:  2,000,000 kept, set size 69412, players listed twice or more 100, missing 0, stale entries 69312, 479 ms
(d) set update inside compute:         2,000,000 kept, set size 100, players listed twice or more 0, missing 0, stale entries 0, 574 ms; the reader saw 278,471 of 308,907 full scans with a count other than 100
(e) one thread, map + TreeSet:         2,000,000 adds, 383 ms
```

Results over 7 runs (6 before the build plus the one pasted above):

| Design | Adds kept of 2,000,000 | Sorted set at the end | Time |
|---|---|---|---|
| (a) `HashMap`, `put(get + 1)`, no lock | 1,708,723–1,783,140 (10.8–14.6% lost) | (not kept) | 77–158 ms |
| (b) one `synchronized` lock around map + `TreeSet` | all | 100 entries, all correct | 921–1,342 ms |
| (c) `ConcurrentHashMap.compute`, then set remove/add | all | **60,398–70,473 entries**, every player listed 2+ times, 60,298–70,373 stale | 453–881 ms |
| (d) set remove/add inside `compute` | all | 100 entries, all correct; a reader saw a count ≠ 100 in 82–90% of its scans | 574–1,123 ms |
| (e) one thread, map + `TreeSet`, no sharing | all | correct | 375–396 ms |

- **(a) Lost updates.** Two threads read 7, both write 8: one point is gone. 10.8–14.6% of the adds were lost here, about one in eight. (Before Java 8 a concurrent `HashMap` resize could even loop forever, as I know it; the map here was filled first, so it never resized.)
- **(b) Correct and the slowest.** Every update queues for one lock; 8 threads were 2.4–3.5× slower than one thread doing all the work alone (e). The lock is right for correctness, and wrong for throughput on one hot board.
- **(c) The trap.** `compute` makes the score right. But the set update happens after `compute` returns, in two steps. Thread A computes 5 → 6, thread B computes 6 → 7; B tries to remove the 6-entry before A has added it (remove finds nothing), B adds 7, then A removes 5 and adds 6. Now the player is in the set twice, at 6 and 7, and stays that way forever. Over 2 million updates that leaves tens of thousands of stale entries: top-K shows the same player many times.
- **(d) Per-key atomic for writers.** Inside `compute` the bucket is locked, so updates of one player are one after another, while different players proceed in parallel. The final state was right in 7 of 7 runs, and it was faster than (b) in each of the 7 runs (60–89% of (b)'s time in the same run). **But readers are not protected:** between `remove(old)` and `add(new)` the player is missing from the set, and a reader walking the set (weakly consistent) may see that. Here 82–90% of full scans saw a count other than 100 (the program counts them, it doesn't record which counts they were). For a leaderboard page that's often acceptable (dedupe by name, or skip the player once); if it isn't, readers must take the same lock, or read a snapshot (see below).
- **(e) Why one thread wins.** All 8 threads fight over the same 100 entries and one tree; the cache lines bounce between cores. That's why high-volume leaderboards often use **one writer per board** fed by a queue (the Day 41 system design auction used the same idea), and serve reads from a snapshot rebuilt every few hundred ms.
- **The main `Board` is not thread-safe by itself.** Put one lock around each public method (simple, like (b)), or use one writer thread.

## 11. Extensibility: likely follow-ups
> **In one line:** where the next requirement plugs in.
>
> **Picture:** spare boards on the wall.

- **Daily and weekly boards:** one `Board` per window key ("2026-12-06", "2026-W49"); every score goes to each current window; old windows are archived and dropped.
- **Friends-only board:** don't build a board per user; take the friend list (say 300 names), look up each score in `players`, sort those: O(f log f).
- **Huge boards (millions of players):** rank by score buckets (a Fenwick tree over counts per score), or the system design version with sharding and Redis sorted sets.
- **Top-K cache:** rebuild the first 100 every 200 ms; reads cost nothing; updates near the top can be up to 200 ms late on screen.
- **Score validation:** cap points per minute per player; flag improbable jumps for review before they reach the board.
- **Different tie-breaks:** fewer attempts, or a lower finish time, as a second key; the comparator changes, the rest doesn't.

## 12. Common mistakes
> **In one line:** the bugs that show up in real leaderboards.
>
> **Picture:** a scoreboard everyone argues about.

1. **Changing a score while the entry is in a sorted set** (StaleOrder): wrong order, and the entry can't be found or removed.
2. **A comparator that returns 0 for two different players** (score only): the `TreeSet` keeps one of them and silently drops the other.
3. **Ties ordered by name or id** instead of a fair rule.
4. **Dense ranks where the product means competition ranks** (or the other way round).
5. **Rank as "position in the list"**: equal scores get different ranks.
6. **Penalties that don't reset the time reached**, so a penalised player stays ahead of someone who got there first.
7. **Negative scores** where the product says 0 is the floor.
8. **A ban that hides the player in one place but not another** (ghost entries in top-K).
9. **"Around me" that shifts at the edges** without telling anyone, or crashes at the top.
10. **Two concurrent collections updated in two steps**: each is safe, the pair isn't (§10 (c)).
11. **Readers walking a structure that writers update in two steps**, expecting an exact snapshot.
12. **Resetting a season by creating a new board but forgetting bans**: cheaters are back next season.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the referee's checklist before the results go up.

- [ ] Comparator is a total order: score desc, time reached asc, update counter asc.
- [ ] Rank = 1 + players with a strictly higher score; equal scores equal rank; the next rank skips.
- [ ] Remove, change, re-add for every change to a sort key.
- [ ] Any real change resets the time; a change of 0 or a penalty at the floor changes nothing.
- [ ] Floor at 0.
- [ ] Ban removes from every structure and survives resets.
- [ ] Around me: correct at the top, the bottom, and n = 0; refuse n < 0.
- [ ] Reset archives the top 3 and clears all three structures.
- [ ] Time can't go backwards; bad k, unknown names and empty names refused.
- [ ] Under threads: one lock (or one writer) around both structures; readers either lock or read a snapshot.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Which data structures?** A hash map from name to entry, a sorted set of entries for listing, and a count per score for rank.
2. **Why not a heap for top-K?** A heap gives the top one cheaply but not the top 10 in order, and it can't update or remove a player cheaply. A sorted set does all of it in O(log n).
3. **How do you compute a rank?** 1 + the number of players with a higher score: from a count per score, a Fenwick tree, or an order statistic tree.
4. **How do you break ties?** Ask. A fair default is "who reached the score first"; store the time with the score, plus a counter for the same millisecond.
5. **What goes wrong if you update a score in place?** The sorted set no longer finds the entry; the order is wrong and the entry can't be removed.
6. **Competition vs dense ranking?** 1, 2, 2, 4 vs 1, 2, 2, 3. Sports use competition ranking.
7. **How do you handle a cheater?** Ban: remove from every structure at once, refuse later scores, keep the ban across seasons.
8. **How do you make it thread-safe?** One lock around both structures, or one writer thread with a queue. Not two concurrent collections updated in two steps.
9. **Isn't `ConcurrentHashMap.compute` enough?** It makes one key's update atomic, including anything you do inside it; readers of the sorted set still see the gap between remove and add.
10. **How would you serve top-100 to a million viewers?** Cache it and rebuild it every few hundred ms; nobody needs it fresher than that.
11. **How does Redis do it?** Sorted sets (`ZINCRBY`, `ZREVRANGE`, `ZREVRANK`), a skip list plus a hash table, O(log n), as I know it; equal scores are ordered by member name there, so "first to reach" has to be packed into the score.
12. **How did you test it?** Hand cases for each rule, a separately written model compared on 2,000 random sequences, 8 mutants, and a real-thread race.

## 15. Scenario-based questions
> **In one line:** real complaints and what you'd do.
>
> **Picture:** the game's support inbox.

1. **"I have more points than the player above me."** A score changed while in the sorted set; check every write path removes and re-adds.
2. **"Two of us have 40 points but I'm listed second, and I got there first."** The tie-break uses the name or id; store the time reached.
3. **"The banned cheater is still in the top 10."** The ban removed the player from one structure only; or a cache still has the old top-K; invalidate it on ban.
4. **"After the update, one player appears three times in the top 10."** Concurrent updates in two steps (§10 (c)); put both under one lock or one writer.
5. **"The board shows 99 players for a moment."** Readers see the gap between remove and add; serve from a snapshot.
6. **"My rank says #3 but there are four people above me."** Dense ranking where competition ranking was expected.
7. **"The leaderboard API is slow at the season finale."** Every request sorts or counts; cache top-K, compute ranks from score counts.

## 16. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the scorer's tablet.

- Map + sorted set + count per score.
- Order: score desc, reached asc, counter asc. Rank: 1 + strictly higher.
- Remove, change, re-add.
- Any real change resets the time; 0 change does nothing; floor 0.
- Ban everywhere, across seasons. Reset: archive top 3.
- Threads: one lock or one writer; readers lock or read a snapshot.
