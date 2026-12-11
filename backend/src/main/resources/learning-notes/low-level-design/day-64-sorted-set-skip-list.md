# Day 64: Design a Sorted Set with a Skip List (a Redis-style ZSET: a hash map for member → score plus a skip list ordered by (score, member); random node heights with p = 1/4; spans on every forward pointer so rank, "the k-th member" and counts by score are O(log n); score updates in place when the neighbours allow, otherwise remove and re-insert; back links for reverse ranges; Redis rules for negative and out-of-range indexes; 12 tests, 11 planted bugs plus two harmless-looking variants, a model check against a sorted copy of a hash map on 2,000 random runs; and, timed, a leaderboard workload on the skip list and on a sorted array at 10,000 and 100,000 members)

**Goal:**
- Design the structure behind leaderboards, priority feeds, rate-limit windows and delayed-job queues: a set of unique members, each with a score, that answers "what is my rank?", "who are the top 10?", "who scored between 300 and 500?" and "how many scored that much?", while scores change all the time.
- Know what interviewers probe: why a **skip list** instead of a balanced tree, how **random heights** give O(log n) on average, what a **span** is and why it makes **rank** O(log n), why the order must be **(score, member)**, how a **score update** works, why Redis also keeps a **hash map**, and the exact rules of **ZRANGE** with negative indexes.
- Ready for: "Implement a sorted set / ZADD, ZRANK, ZRANGE", "How does Redis implement sorted sets?", "Skip list or red-black tree?", "Get a player's rank in O(log n)", "Design a leaderboard for 100,000 players".

**Run:** `java SkipListZSet.java` on JDK 21 (about 30 s; most of it is the 2,000-run model checks of the 11 mutants, the real design and the two harmless variants, and the level-0-only searches at the end). The timed part: `javac SkipListZSet.java ZSetTimed.java && java ZSetTimed` (about 6 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Redis (its `zskiplist`, the listpack encoding for small sets, its constants and its commands) and about Java's `ConcurrentSkipListMap` is as I know them; neither was run today.
- `SkipListZSet` printed the same output on 6 runs (md5 `1fc55eb0`), and the pasted output is a 7th. Node heights come from a `Random` seeded per set, so every run builds the same lists. Its 12 tests passed, all 11 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:** each random run picks 5 to 64 possible members and does 300 random operations: `zadd` (40%; scores 0 to 11, a quarter of them with .5, so ties are common), `zrem`, `zrank`, a forward and a reverse range with random indexes from −n−3 to n+3, a range by score and a count by score. The model is a plain `HashMap` sorted by (score, member) before every operation. Every answer must equal the model's, and the list's length must equal the model's size after every operation.
- `ZSetTimed` runs one seeded workload on the skip list and on a sorted `ArrayList`, and checks that both give the same answers (a hash of every rank and every top 10); its times are ranges over 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** one thread (Redis runs commands on one thread too); scores are `double`s and NaN is rejected; no small-set encoding (section 11); no persistence.
- **Things I changed after a run:**
  - My first list of planted bugs had "new level: head span 0" (when the list grows a level, the head's span on it starts at 0 instead of the length). It survived all 12 tests and all 2,000 random runs. It is harmless: a span is only read when its forward pointer is not null, and the moment a node is linked after the head on that level, the head's span is set from ranks (`rank[0] − rank[i] + 1`), not from the old value. The same holds for every node's span past the last node on a level (section 9 shows such spans in a real list). So it is now listed as a harmless variant, and its place among the mutants went to "score min exclusive".
  - To name which tests kill each mutant (section 6), I ran a throwaway copy once with every failing test printed; that copy was deleted. To draw section 9, I printed the nodes of two small lists from another throwaway program, also deleted.
- **What the runs showed:**
  - **The model exercised the hard cases:** 94,739 new members, 145,537 `zadd`s on an existing member (10,036 updated in place, 127,971 moved, and the other 7,530 repeated the same score), 72,126 removals; lists up to 7 levels high.
  - **Random runs found every bug:** all 11 mutants failed at least 1,999 of 2,000 runs. "Update always in place" didn't just answer wrong: it broke the order so badly that a later search couldn't find a member it had to remove.
  - **Shape:** 100,000 members gave 1.3325 forward pointers a node (theory: 1/(1 − p) = 1.3333), a height of 9, and 21.9 steps per `zrank`, against 50,550.7 steps when searching level 0 only.
  - **Timed:** at 10,000 members the sorted array was faster (140.2–172.8 ms against 231.6–276.9 ms for 300,000 operations); at 100,000 members the skip list was (589.3–773.1 ms against 1,571.2–1,670.6 ms), because each update in the array shifts about half of it twice.
- Builds on low-level design [Day 42](day-42-leaderboard.md) (a leaderboard on a `TreeSet`, where rank was not O(log n)), [Day 10](day-10-lru-lfu-cache.md) (a hash map and a list kept in step) and [Day 53](day-53-lsm-tree-key-value-store.md) (a sorted memtable), backend [Day 27](../backend/day-27-redis-in-depth.md) (Redis data types) and system design [Day 22](../system-design/day-22-leaderboard-and-trending-top-k.md) (leaderboards at scale).

---

## 1. Words you need today
> **In one line:** the vocabulary of sorted sets and skip lists, with the names used in the code.
>
> **Picture:** a street of houses in score order, with a local bus that stops at every house, an express that stops at about one in four, and a super-express at one in sixteen; each bus stop is labelled with how many houses the bus skips.

- **Sorted set (ZSET):** unique members, each with a score; ordered by score, then by member. **Rank:** 0-based position in that order (`zrank`).
- **Skip list:** a sorted linked list where each node also has a random number of higher-level forward pointers; level i links about a 1/4^i fraction of the nodes, so a search goes down from the top level, taking long jumps first. O(log n) expected (Pugh's paper, as I know it).
- **Height:** a node's number of levels; level 1 always, each further level with probability p = 1/4, up to 32. **Level** of the list: the highest height present.
- **Head:** a sentinel node with all 32 levels and no member. **Tail:** the last node. **Back link:** each node's pointer to the node before it on level 0, used for reverse ranges.
- **Span:** for each forward pointer, the number of level-0 steps it jumps. Summing spans along a search path gives a rank.
- **Update array (`upd`):** during a search, the last node before the target on each level; insert and delete change exactly those nodes.
- **In-place update:** if a new score keeps a member between its neighbours, only the score field changes.

## 2. Requirements
> **In one line:** add, update, remove, look up the score and the rank, and read ranges by rank (forward and reverse) and by score.
>
> **Picture:** the leaderboard clerk's job list.

**Functional:**
- `zadd(member, score)`: insert or update; returns true only if the member is new. A NaN score is rejected.
- `zrem(member)`: true if it was there. `zscore(member)`: the score or null. `zrank(member)`: 0-based rank or −1.
- `range(start, stop, reverse)` with Redis rules: negative indexes count from the end (−1 is the last), start is raised to 0, stop is lowered to the last index, and start > stop or start ≥ size gives an empty list; both ends inclusive.
- `rangeByScore(min, max)` and `zcount(min, max)`, both ends inclusive.

**Non-functional (what the tests and the model check):**
- Order: by score, then by member name, always.
- O(1) `zscore`; O(log n) expected for `zadd`, `zrem`, `zrank`, finding a range's start, and `zcount`; O(log n + k) for a range of k members.
- Every answer equals the sorted model's (section 7).

## 3. Entities and responsibilities
> **In one line:** nodes, the skip list with its hash map, mutants as subclasses, and the model.
>
> **Picture:** the houses, the bus routes, the address book, and an inspector with a sorted copy.

| Class | Responsibility |
|---|---|
| `Node` | member, score, forward pointers and spans (one each per level), back link |
| `ZSet` | the head, tail, level and length; the `dict` hash map; `insert`, `find`, `unlink`; the public `zadd`, `zrem`, `zscore`, `zrank`, `range`, `rangeByScore`, `zcount`; 13 hooks |
| `Factory`, `MUTANTS`, `HARMLESS` | build a set or a subclass with one rule changed |
| `suite`, `randomRun` | the 12 tests, and the model check against a sorted copy of a hash map |

## 4. The flow
> **In one line:** search from the top level down, remembering the last node before the target on each level and the rank so far; insert or unlink there, fixing spans on every level.
>
> **Picture:** riding the fastest bus as far as it goes without passing the house, then changing to a slower one.

1. **Search for (s, m):** x = head. For level i from the top down: while x's next node on level i comes before (s, m) (a smaller score, or the same score and a smaller member), add its span to `rank[i]` and move on. Record `upd[i] = x`.
2. **Insert:** draw a height h. If h is above the list's level, the new levels start at the head (`rank = 0`). Link the node after `upd[i]` on each of its levels; its span is `upd[i]`'s old span minus `(rank[0] − rank[i])`, and `upd[i]`'s span becomes `rank[0] − rank[i] + 1`. On the levels above h, `upd[i]`'s span grows by 1 (it now jumps over one more node). Set the back link and the next node's back link (or the tail).
3. **Unlink:** on each level, if `upd[i]` points at the node, take over its pointer and add its span minus 1; otherwise `upd[i]`'s span shrinks by 1. Fix the next node's back link (or the tail), and lower the list's level while the top level is empty.
4. **zadd on an existing member:** look up the old score in the map; if equal, return false. Find the node; if `(back is null or back.score < s)` and `(next is null or next.score > s)`, change the score in place; otherwise unlink and insert again. Return false.
5. **Rank:** the same search, also stepping onto the member itself; the sum of spans is its 1-based position, minus 1.
6. **Range by rank:** normalise the indexes, find the node at 1-based position start + 1 (or size − start for reverse) by summing spans, then walk level 0 forward (or the back links).
7. **By score:** search for the first node with score ≥ min, then walk while score ≤ max. **Count:** (number of nodes with score ≤ max) − (number with score < min), both from span sums, without walking.

## 5. APIs
> **In one line:** the entry points, as the code has them.
>
> **Picture:** the clerk's counter.

```java
ZSet(long seed)                                       // seeds the random heights
boolean zadd(String member, double score)             // true if new; false for an update or the same score; IllegalArgumentException for NaN
boolean zrem(String member)                           // true if it was there
Double zscore(String member)                          // null if absent
int size()
long zrank(String member)                             // 0-based; -1 if absent
List<String> range(long start, long stop, boolean reverse)   // ZRANGE / ZREVRANGE, inclusive, negative from the end
List<String> rangeByScore(double min, double max)    // inclusive
long zcount(double min, double max)                   // inclusive, O(log n)
```

## 6. The key design decisions
> **In one line:** each rule below is a hook; turning it off is a planted bug; the tests and the model show what breaks.
>
> **Picture:** each rule of the bus network, and the network that ignored it.

- **Order by (score, member)** (tests 1, 4, 5, 6, 8 and 9; the model: 2,000 failing runs). With ties in arbitrary order, ranges by score come out in insertion order, and worse, a search for one of several equal scores stops at the first of them, so ranks and removals find the wrong node. A total order is also what makes "rank" well defined.
- **An update removes the old node** (tests 3, 4 and 6; 2,000 runs). Inserting a second node leaves the member listed twice.
- **Update in place only when the neighbours allow** (tests 3 and 6; 2,000 runs). Redis's check, as I know it, compares scores only, strictly (back.score < s < next.score), which is safe for ties: an equal score always goes the slow way. Changing the score in place without the check breaks the order; in the model, a later search then couldn't find a member it had to remove. In the model, 10,036 of 138,007 real changes were done in place.
- **Fix spans on the levels above a new node** (tests 1, 3, 5, 6, 8 and 9; 2,000 runs) **and above a removed one** (tests 3, 6 and 8; 2,000 runs). A pointer that passes over the node jumps one more (or one fewer) level-0 step; forgetting either makes ranks, ranges by rank and counts wrong, while order and ranges by score stay right, which is why tests that only look at order can miss it.
- **Fix the back link on delete** (test 8; 1,999 runs). Otherwise a reverse range walks into a removed node. Only reverse ranges use back links, so only test 8 sees it.
- **Rank is 0-based, and range indexes are inclusive** (tests 3, 5, 6 and 10; and 1, 3, 4, 5, 6, 7, 8, 11 and 12, since `range(0, −1)` is how the tests read the whole set; 2,000 runs each). Redis's `ZRANK` is 0-based and `ZRANGE 0 -1` is the whole set, as I know it.
- **Score bounds are inclusive at both ends** (test 9 for each; 2,000 runs each). Redis spells exclusive bounds `(5`, and this design has no such syntax.
- **zadd returns true only for a new member** (test 2; 2,000 runs). Redis's `ZADD` returns the number of members added, not changed, as I know it.
- **Harmless: the head's span on a new level, and searching level 0 only** (0 failing tests, 0 of 2,000 runs each). The first is never read (see "Things I changed"); the second gives the same answers at O(n): 50,550.7 steps per rank against 21.9.

## 7. The full program
> **In one line:** nodes, the sorted set with its hooks, 11 mutants and 2 harmless variants, 12 tests, the model check, and the shape of a 100,000-member list.
>
> **Picture:** the bus network, built, inspected and checked against a sorted copy.

```java
import java.util.*;

public class SkipListZSet {                                                     // a Redis-style sorted set: a skip list with spans plus a hash map; 12 tests, 11 mutants, a model check
    static final int MAX = 32;
    static class Node {
        final String member; double score; final Node[] fwd; final int[] span; Node back;   // span[i]: how many level-0 steps fwd[i] jumps
        Node(String member, double score, int level) { this.member = member; this.score = score; fwd = new Node[level]; span = new int[level]; }
    }
    static class ZSet {
        final Node head = new Node(null, 0, MAX); Node tail; int level = 1, length; final Map<String, Double> dict = new HashMap<>();
        final Random rnd; long steps, inPlace, moved;
        ZSet(long seed) { rnd = new Random(seed); }
        // ---- hooks the mutants override ----
        boolean tieByMember() { return true; }
        boolean removeOldNode() { return true; }
        boolean checkNeighbours() { return true; }
        boolean spanAboveOnInsert() { return true; }
        boolean newLevelSpanIsLength() { return true; }                         // harmless if false: a span whose forward pointer is null is never read
        boolean spanAboveOnDelete() { return true; }
        boolean fixBackOnDelete() { return true; }
        boolean zeroBasedRank() { return true; }
        boolean stopInclusive() { return true; }
        boolean minInclusive() { return true; }
        boolean maxInclusive() { return true; }
        boolean updateReturnsFalse() { return true; }
        boolean searchFromTop() { return true; }                                // harmless if false: correct, but O(n)

        boolean before(Node x, double s, String m) { return x.score < s || (x.score == s && tieByMember() && x.member.compareTo(m) < 0); }
        int randomLevel() { int l = 1; while (l < MAX && rnd.nextInt(4) == 0) l++; return l; }   // p = 1/4, as Redis uses

        Node insert(double s, String m) {
            Node[] upd = new Node[MAX]; int[] rank = new int[MAX]; Node x = head;
            for (int i = level - 1; i >= 0; i--) {
                rank[i] = i == level - 1 ? 0 : rank[i + 1];
                while (x.fwd[i] != null && before(x.fwd[i], s, m)) { rank[i] += x.span[i]; x = x.fwd[i]; steps++; }
                upd[i] = x;
            }
            int lv = randomLevel();
            if (lv > level) { for (int i = level; i < lv; i++) { rank[i] = 0; upd[i] = head; head.span[i] = newLevelSpanIsLength() ? length : 0; } level = lv; }
            x = new Node(m, s, lv);
            for (int i = 0; i < lv; i++) {
                x.fwd[i] = upd[i].fwd[i]; upd[i].fwd[i] = x;
                x.span[i] = upd[i].span[i] - (rank[0] - rank[i]); upd[i].span[i] = rank[0] - rank[i] + 1;
            }
            if (spanAboveOnInsert()) for (int i = lv; i < level; i++) upd[i].span[i]++;
            x.back = upd[0] == head ? null : upd[0];
            if (x.fwd[0] != null) x.fwd[0].back = x; else tail = x;
            length++; return x;
        }
        Node find(double s, String m, Node[] upd) {                            // fills upd with the last node before (s, m) on each level
            Node x = head;
            for (int i = level - 1; i >= 0; i--) { while (x.fwd[i] != null && before(x.fwd[i], s, m)) { x = x.fwd[i]; steps++; } upd[i] = x; }
            x = x.fwd[0]; return x != null && x.score == s && x.member.equals(m) ? x : null;
        }
        void unlink(Node x, Node[] upd) {
            for (int i = 0; i < level; i++) {
                if (upd[i].fwd[i] == x) { upd[i].span[i] += x.span[i] - 1; upd[i].fwd[i] = x.fwd[i]; }
                else if (spanAboveOnDelete()) upd[i].span[i]--;
            }
            if (x.fwd[0] != null) { if (fixBackOnDelete()) x.fwd[0].back = x.back; } else tail = x.back;
            while (level > 1 && head.fwd[level - 1] == null) level--;
            length--;
        }
        boolean zadd(String m, double s) {                                      // true only if m is new
            if (Double.isNaN(s)) throw new IllegalArgumentException("score is NaN");
            Double old = dict.get(m);
            if (old == null) { insert(s, m); dict.put(m, s); return true; }
            if (old == s) return false;
            if (removeOldNode()) {
                Node[] upd = new Node[MAX]; Node x = find(old, m, upd);
                if (x == null) throw new IllegalStateException("member " + m + " missing from the list");
                if (!checkNeighbours() || ((x.back == null || x.back.score < s) && (x.fwd[0] == null || x.fwd[0].score > s))) { x.score = s; inPlace++; }
                else { unlink(x, upd); insert(s, m); moved++; }
            } else insert(s, m);
            dict.put(m, s); return !updateReturnsFalse();
        }
        boolean zrem(String m) {
            Double s = dict.remove(m); if (s == null) return false;
            Node[] upd = new Node[MAX]; Node x = find(s, m, upd);
            if (x == null) throw new IllegalStateException("member " + m + " missing from the list");
            unlink(x, upd); return true;
        }
        Double zscore(String m) { return dict.get(m); }
        int size() { return dict.size(); }
        long zrank(String m) {                                                  // 0-based; -1 if absent
            Double s = dict.get(m); if (s == null) return -1;
            long r = 0; Node x = head;
            for (int i = searchFromTop() ? level - 1 : 0; i >= 0; i--)
                while (x.fwd[i] != null && (before(x.fwd[i], s, m) || (x.fwd[i].score == s && x.fwd[i].member.equals(m)))) { r += x.span[i]; x = x.fwd[i]; steps++; }
            if (x.member == null || !x.member.equals(m)) throw new IllegalStateException("member " + m + " not reached");
            return zeroBasedRank() ? r - 1 : r;
        }
        Node nodeAt(long r) {                                                   // 1-based
            long t = 0; Node x = head;
            for (int i = searchFromTop() ? level - 1 : 0; i >= 0; i--) while (x.fwd[i] != null && t + x.span[i] <= r) { t += x.span[i]; x = x.fwd[i]; steps++; }
            return t == r ? x : null;
        }
        List<String> range(long start, long stop, boolean reverse) {           // ZRANGE / ZREVRANGE: negative indexes count from the end
            List<String> out = new ArrayList<>(); long len = length;
            if (start < 0) start += len; if (stop < 0) stop += len; if (start < 0) start = 0;
            if (start > stop || start >= len) return out;
            if (stop >= len) stop = len - 1;
            long n = stopInclusive() ? stop - start + 1 : stop - start;
            Node x = nodeAt(reverse ? len - start : start + 1);
            for (long k = 0; k < n && x != null; k++) { out.add(x.member); x = reverse ? x.back : x.fwd[0]; }
            return out;
        }
        List<String> rangeByScore(double min, double max) {                    // ZRANGEBYSCORE min max, both inclusive
            List<String> out = new ArrayList<>(); Node x = head;
            for (int i = level - 1; i >= 0; i--) while (x.fwd[i] != null && (minInclusive() ? x.fwd[i].score < min : x.fwd[i].score <= min)) x = x.fwd[i];
            for (x = x.fwd[0]; x != null && (maxInclusive() ? x.score <= max : x.score < max); x = x.fwd[0]) out.add(x.member);
            return out;
        }
        long zcount(double min, double max) {                                   // from two ranks, without walking the range
            long below = 0, upTo = 0; Node x = head;
            for (int i = level - 1; i >= 0; i--) while (x.fwd[i] != null && (minInclusive() ? x.fwd[i].score < min : x.fwd[i].score <= min)) { below += x.span[i]; x = x.fwd[i]; }
            x = head;
            for (int i = level - 1; i >= 0; i--) while (x.fwd[i] != null && (maxInclusive() ? x.fwd[i].score <= max : x.fwd[i].score < max)) { upTo += x.span[i]; x = x.fwd[i]; }
            return Math.max(0, upTo - below);
        }
    }
    interface Factory { ZSet make(long seed); }
    static final LinkedHashMap<String, Factory> MUTANTS = new LinkedHashMap<>();
    static {
        MUTANTS.put("ties not by member", sd -> new ZSet(sd) { boolean tieByMember() { return false; } });
        MUTANTS.put("update keeps old node", sd -> new ZSet(sd) { boolean removeOldNode() { return false; } });
        MUTANTS.put("update always in place", sd -> new ZSet(sd) { boolean checkNeighbours() { return false; } });
        MUTANTS.put("insert: spans above kept", sd -> new ZSet(sd) { boolean spanAboveOnInsert() { return false; } });
        MUTANTS.put("delete: spans above kept", sd -> new ZSet(sd) { boolean spanAboveOnDelete() { return false; } });
        MUTANTS.put("delete: back link kept", sd -> new ZSet(sd) { boolean fixBackOnDelete() { return false; } });
        MUTANTS.put("rank is 1-based", sd -> new ZSet(sd) { boolean zeroBasedRank() { return false; } });
        MUTANTS.put("range stop exclusive", sd -> new ZSet(sd) { boolean stopInclusive() { return false; } });
        MUTANTS.put("score min exclusive", sd -> new ZSet(sd) { boolean minInclusive() { return false; } });
        MUTANTS.put("score max exclusive", sd -> new ZSet(sd) { boolean maxInclusive() { return false; } });
        MUTANTS.put("update returns true", sd -> new ZSet(sd) { boolean updateReturnsFalse() { return false; } });
    }
    static final Factory REAL = ZSet::new;
    static final Factory LEVEL0 = sd -> new ZSet(sd) { boolean searchFromTop() { return false; } };
    static final LinkedHashMap<String, Factory> HARMLESS = new LinkedHashMap<>();   // same answers as the real design, so not counted as mutants
    static {
        HARMLESS.put("new level: head span 0", sd -> new ZSet(sd) { boolean newLevelSpanIsLength() { return false; } });
        HARMLESS.put("search on level 0 only", LEVEL0);
    }

    // ---- 12 tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static void test(String name, java.util.function.BooleanSupplier t) { boolean ok; try { ok = t.getAsBoolean(); } catch (RuntimeException e) { ok = false; } check(name, ok); }
    static List<String> all(ZSet z) { return z.range(0, -1, false); }
    static List<String> L(String... a) { return Arrays.asList(a); }
    static ZSet abc(Factory f) { ZSet z = f.make(1); z.zadd("a", 1); z.zadd("b", 2); z.zadd("c", 3); return z; }
    static ZSet big(Factory f, int n, long seed) { ZSet z = f.make(seed); Random r = new Random(seed); for (int i = 0; i < n; i++) z.zadd("m" + i, r.nextInt(50)); return z; }
    static boolean ranksMatch(ZSet z) { List<String> a = all(z); if (a.size() != z.size()) return false; for (int i = 0; i < a.size(); i++) if (z.zrank(a.get(i)) != i) return false; return true; }
    static boolean sorted(ZSet z) {
        List<String> a = all(z);
        for (int i = 1; i < a.size(); i++) { double p = z.zscore(a.get(i - 1)), q = z.zscore(a.get(i)); if (p > q || (p == q && a.get(i - 1).compareTo(a.get(i)) >= 0)) return false; }
        return true;
    }
    static boolean suite(Factory f) {
        int before = failed;
        test("1 members sort by score, ties by member name", () -> { ZSet z = f.make(1); z.zadd("b", 1); z.zadd("a", 1); z.zadd("c", 0); z.zadd("aa", 1); return all(z).equals(L("c", "a", "aa", "b")); });
        test("2 zadd is true for a new member only; an update changes the score", () -> { ZSet z = f.make(1); boolean n = z.zadd("a", 1), u = z.zadd("a", 2), same = z.zadd("a", 2); return n && !u && !same && z.zscore("a") == 2 && z.size() == 1; });
        test("3 an update that moves a member: no duplicate, new place", () -> { ZSet z = abc(f); z.zadd("a", 5); z.zadd("c", 0); return all(z).equals(L("c", "b", "a")) && z.zrank("a") == 2 && z.length == 3; });
        test("4 an update that keeps the place is done in place and stays sorted", () -> { ZSet z = abc(f); z.zadd("b", 2.5); z.zadd("b", 1); return all(z).equals(L("a", "b", "c")) && z.zscore("b") == 1 && sorted(z); });
        test("5 ranks of 300 members inserted in random order match their positions", () -> ranksMatch(big(f, 300, 5)));
        test("6 ranks still match after 150 removals and 100 updates", () -> { ZSet z = big(f, 300, 6); Random r = new Random(6); for (int i = 0; i < 150; i++) z.zrem("m" + r.nextInt(300)); for (int i = 0; i < 100; i++) z.zadd("m" + r.nextInt(300), r.nextInt(50)); return ranksMatch(z) && sorted(z); });
        test("7 range with negative and out-of-range indexes", () -> { ZSet z = abc(f); return z.range(-2, -1, false).equals(L("b", "c")) && z.range(-100, 1, false).equals(L("a", "b")) && z.range(1, 1, false).equals(L("b"))
                && z.range(2, 1, false).isEmpty() && z.range(5, 10, false).isEmpty() && z.range(1, 99, false).equals(L("b", "c")); });
        test("8 reverse range after removals walks the back links", () -> { ZSet z = big(f, 200, 8); Random r = new Random(8); for (int i = 0; i < 80; i++) z.zrem("m" + r.nextInt(200));
            List<String> a = new ArrayList<>(all(z)); Collections.reverse(a); return z.range(0, -1, true).equals(a) && z.range(0, 2, true).equals(a.subList(0, 3)); });
        test("9 range by score and count include both ends", () -> { ZSet z = f.make(1); for (int i = 0; i < 10; i++) z.zadd("m" + i, i); z.zadd("x", 4);
            return z.rangeByScore(3, 5).equals(L("m3", "m4", "x", "m5")) && z.zcount(3, 5) == 4 && z.zcount(5, 3) == 0 && z.rangeByScore(9.5, 20).isEmpty() && z.zcount(-1, 100) == 11; });
        test("10 rank is 0-based; an absent member has rank -1", () -> { ZSet z = abc(f); return z.zrank("a") == 0 && z.zrank("c") == 2 && z.zrank("nope") == -1; });
        test("11 zrem: true once, false for an absent member; size follows", () -> { ZSet z = abc(f); boolean a = z.zrem("b"), b = z.zrem("b"), c = z.zrem("zz"); return a && !b && !c && z.size() == 2 && all(z).equals(L("a", "c")) && z.zscore("b") == null; });
        test("12 a NaN score is rejected and changes nothing", () -> { ZSet z = abc(f); boolean nan = false; try { z.zadd("d", Double.NaN); } catch (IllegalArgumentException e) { nan = true; } return nan && z.size() == 3 && all(z).equals(L("a", "b", "c")); });
        return failed == before;
    }

    // ---- the model check: the same random operations on the skip list and on a sorted copy of a hash map ----
    static long[] stats = new long[10];
    static List<String> modelOrder(Map<String, Double> m) {
        List<String> a = new ArrayList<>(m.keySet()); a.sort((x, y) -> { int c = Double.compare(m.get(x), m.get(y)); return c != 0 ? c : x.compareTo(y); }); return a;
    }
    static List<String> modelRange(List<String> a, long start, long stop, boolean rev) {
        long n = a.size(); if (start < 0) start += n; if (stop < 0) stop += n; if (start < 0) start = 0;
        if (start > stop || start >= n) return new ArrayList<>(); if (stop >= n) stop = n - 1;
        List<String> b = new ArrayList<>(a); if (rev) Collections.reverse(b); return new ArrayList<>(b.subList((int) start, (int) stop + 1));
    }
    static String randomRun(Factory f, long seed, boolean count) {
        Random r = new Random(seed); ZSet z = f.make(seed); Map<String, Double> m = new HashMap<>(); int members = 5 + r.nextInt(60);
        try {
            for (int op = 0; op < 300; op++) {
                int u = r.nextInt(100); String k = "m" + r.nextInt(members); double s = r.nextInt(12) + (r.nextInt(4) == 0 ? 0.5 : 0);
                List<String> a = modelOrder(m); int n = a.size(); String what; Object got, want;
                if (u < 40) { what = "zadd " + k + " " + s; Double old = m.put(k, s); got = z.zadd(k, s); want = old == null; if (count) stats[old == null ? 0 : 1]++; }
                else if (u < 52) { what = "zrem " + k; got = z.zrem(k); want = m.remove(k) != null; if (count) stats[2]++; }
                else if (u < 62) { what = "zrank " + k; got = z.zrank(k); want = (long) a.indexOf(k); }
                else if (u < 74) { long st = r.nextInt(2 * n + 7) - n - 3, sp = r.nextInt(2 * n + 7) - n - 3; what = "range " + st + " " + sp; got = z.range(st, sp, false); want = modelRange(a, st, sp, false); }
                else if (u < 84) { long st = r.nextInt(2 * n + 7) - n - 3, sp = r.nextInt(2 * n + 7) - n - 3; what = "revrange " + st + " " + sp; got = z.range(st, sp, true); want = modelRange(a, st, sp, true); }
                else if (u < 92) { double lo = r.nextInt(13), hi = lo + r.nextInt(5) - 1; what = "rangebyscore " + lo + " " + hi; got = z.rangeByScore(lo, hi);
                    List<String> w = new ArrayList<>(); for (String x : a) if (m.get(x) >= lo && m.get(x) <= hi) w.add(x); want = w; }
                else { double lo = r.nextInt(13), hi = lo + r.nextInt(5) - 1; what = "zcount " + lo + " " + hi; got = z.zcount(lo, hi); long c = 0; for (String x : a) if (m.get(x) >= lo && m.get(x) <= hi) c++; want = c; }
                if (!got.equals(want)) return "op " + op + " (" + what + "): got " + got + ", expected " + want;
                if (z.length != m.size()) return "op " + op + " (" + what + "): list holds " + z.length + ", expected " + m.size();
            }
        } catch (RuntimeException e) { return "threw " + e.getClass().getSimpleName() + ": " + e.getMessage(); }
        if (count) { stats[3] += z.inPlace; stats[4] += z.moved; stats[5] = Math.max(stats[5], z.level); stats[6] += z.length; }
        return null;
    }

    public static void main(String[] args) {
        System.out.println("12 tests on the real design:");
        suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; boolean survived = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, false); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-25s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs against a sorted copy of a hash map (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, true); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design               fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d new members, %,d score changes or repeats, %,d removals; %,d updates in place, %,d moved; highest level %d; %,d members left%n",
            stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], stats[6]);
        System.out.println("variants that look like bugs but give the same answers (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, false) != null) bad++;
            System.out.printf("  %-25s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad);
        }
        System.out.println("the shape of one skip list with 100,000 members (seed 64, p = 1/4):");
        for (Factory fac : List.of(REAL, LEVEL0)) {
            ZSet z = fac.make(64); Random r = new Random(64); for (int i = 0; i < 100_000; i++) z.zadd("u" + i, r.nextInt(1_000_000));
            if (fac == REAL) {
                int[] byLevel = new int[MAX + 1]; long ptr = 0; for (Node x = z.head.fwd[0]; x != null; x = x.fwd[0]) { byLevel[x.fwd.length]++; ptr += x.fwd.length; }
                StringJoiner j = new StringJoiner(", "); for (int l = 1; l <= MAX; l++) if (byLevel[l] > 0) j.add("level " + l + ": " + String.format("%,d", byLevel[l]));
                System.out.println("  nodes by height: " + j);
                System.out.printf("  %.4f forward pointers a node (1/(1-p) = 1.3333); list height %d%n", ptr / 100_000.0, z.level);
            }
            z.steps = 0; for (int i = 0; i < 100_000; i += 10) z.zrank("u" + i);
            System.out.printf("  zrank of 10,000 members, %s: %,.1f steps each%n", fac == REAL ? "searching from the top level" : "level 0 only               ", z.steps / 10_000.0);
        }
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  ties not by member: killed (6 failing tests)
  update keeps old node: killed (3 failing tests)
  update always in place: killed (2 failing tests)
  insert: spans above kept: killed (6 failing tests)
  delete: spans above kept: killed (3 failing tests)
  delete: back link kept: killed (1 failing test)
  rank is 1-based: killed (4 failing tests)
  range stop exclusive: killed (9 failing tests)
  score min exclusive: killed (1 failing test)
  score max exclusive: killed (1 failing test)
  update returns true: killed (1 failing test)
  11/11 mutants killed
random runs against a sorted copy of a hash map (no hand-written test):
  ties not by member        fails 2,000 of 2,000 random runs; first: seed 1: op 12 (rangebyscore 1.0 3.0): got [m25, m26, m13], expected [m25, m13, m26]
  update keeps old node     fails 2,000 of 2,000 random runs; first: seed 1: op 52 (zadd m15 10.0): list holds 16, expected 15
  update always in place    fails 2,000 of 2,000 random runs; first: seed 1: threw IllegalStateException: member m45 missing from the list
  insert: spans above kept  fails 2,000 of 2,000 random runs; first: seed 1: op 13 (zcount 7.0 10.0): got 0, expected 1
  delete: spans above kept  fails 2,000 of 2,000 random runs; first: seed 1: op 65 (range -4 21): got [m36, m7, m5, m8], expected [m7, m5, m8, m31]
  delete: back link kept    fails 1,999 of 2,000 random runs; first: seed 1: op 70 (revrange 0 -8): got [m31, m8, m5, m13, m7, m36, m15, m45, m44, m9, m3, m28, m40], expected [m31, m8, m5, m13, m7, m36, m15, m44, m9, m3, m28, m40, m27]
  rank is 1-based           fails 2,000 of 2,000 random runs; first: seed 1: op 32 (zrank m7): got 11, expected 10
  range stop exclusive      fails 2,000 of 2,000 random runs; first: seed 1: op 16 (range 1 4): got [m13, m26, m28], expected [m13, m26, m28, m5]
  score min exclusive       fails 2,000 of 2,000 random runs; first: seed 1: op 9 (zcount 2.0 3.0): got 1, expected 2
  score max exclusive       fails 2,000 of 2,000 random runs; first: seed 1: op 9 (zcount 2.0 3.0): got 1, expected 2
  update returns true       fails 2,000 of 2,000 random runs; first: seed 1: op 52 (zadd m15 10.0): got true, expected false
  real design               fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 94,739 new members, 145,537 score changes or repeats, 72,126 removals; 10,036 updates in place, 127,971 moved; highest level 7; 51,180 members left
variants that look like bugs but give the same answers (so not counted as mutants):
  new level: head span 0    0 failing tests, fails 0 of 2,000 random runs
  search on level 0 only    0 failing tests, fails 0 of 2,000 random runs
the shape of one skip list with 100,000 members (seed 64, p = 1/4):
  nodes by height: level 1: 75,065, level 2: 18,679, level 3: 4,692, level 4: 1,201, level 5: 261, level 6: 80, level 7: 17, level 8: 3, level 9: 2
  1.3325 forward pointers a node (1/(1-p) = 1.3333); list height 9
  zrank of 10,000 members, searching from the top level: 21.9 steps each
  zrank of 10,000 members, level 0 only               : 50,550.7 steps each
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the design uses or competes with, and their costs.
>
> **Picture:** what's inside the drawers.

- **`HashMap<String, Double>`** (`dict`): O(1) member → score. The skip list alone can't find a member without its score, because it is ordered by score; Redis keeps the same pair, as I know it.
- **`java.util.Random`** with a seed: a 48-bit linear congruential generator, so heights are reproducible. `nextInt(4) == 0` is true with probability 1/4; heights follow a geometric distribution: 75,065 of 100,000 nodes had height 1 (expected 75%) and 18,679 height 2 (expected 18.75%).
- **`TreeMap` / `TreeSet`** (red-black trees): O(log n) add, remove and lookup, but no rank: `headSet(x).size()` walks the elements, O(n). An order-statistic tree (a size in every node) gives O(log n) rank, which is what spans give a skip list.
- **`ConcurrentSkipListMap`**: the JDK's skip list, lock-free with compare-and-set on the links, as I know it; no spans, so no O(log n) rank, and `size()` is O(n).
- **`ArrayList` with `Collections.binarySearch`** (section 10): O(log n) search, but insert and remove shift the elements after the position with `System.arraycopy`, O(n) memory moves that are fast for small n.
- **Anonymous subclasses** overriding one hook each are the mutants; the `Factory` lambda builds them, so the tests and the model run unchanged on each.

## 9. Dry run of two tests
> **In one line:** where the pointers and spans are, from a real run.
>
> **Picture:** the bus map after each change.

**Test 3 (seed 1): a, b, c with scores 1, 2, 3, then a → 5 and c → 0.** From the throwaway dump (a span after a null pointer is never read; the dump showed 0 or 1 there):
- After the three adds: list level 2. Head: level 0 → a (span 1), level 1 → b (span 2). a has height 1 (→ b, span 1). b has height 2 (level 0 → c, span 1; level 1 → nothing). c has height 1.
- `zadd a 5`: back is null, next is b with score 2, and 2 > 5 is false, so not in place. Unlink a: head's level-0 pointer takes a's (→ b, span 1 + 1 − 1 = 1); on level 1, head points at b, not a, so its span shrinks from 2 to 1. Insert a after c with a new height 3: the list grows to level 3, and the head's new level-2 pointer → a gets span 3 (rank[0] = 2 on the search, so 2 − 0 + 1). b's level-1 span becomes 2 (it now jumps over c to a).
- `zrank a`: level 2: head → a, span 3, and a is the target, so rank = 3; result 3 − 1 = 2.
- `zadd c 0`: c's back is b (score 2), and 2 < 0 is false: unlink and insert at the front. Final order c, b, a.

**A rank through express pointers (8 members m0 to m7 with scores 0 to 7, seed 1):** heights m1 = 2, m3 = 3, m7 = 3, the rest 1. Head's level 2 → m3, span 4.
- `zrank m6`: level 2: head → m3 (3 before 6), rank 4; m3 → m7 is past m6, go down. Level 1: m3 → m7, still past. Level 0: m4 (5), m5 (6), m6 is the member (7). Result 7 − 1 = 6, in 4 moves instead of 7 on level 0.

## 10. Concurrency and time: a leaderboard, timed
> **In one line:** at 10,000 members a sorted array was faster; at 100,000 the skip list was, by 2.2–2.7 times; ten times the members cost the array about ten times as much, the skip list under three times.
>
> **Picture:** a clerk who reshuffles a filing cabinet for each change, against one who rewires a few bus stops.

`ZSetTimed` gives every member a random starting score, then runs 300,000 operations: 70% add 1 to 100 points to a random member (a score update), 20% read a random member's rank, 10% read the top 10 (seed 64). It runs on the skip list and on a sorted `ArrayList` with a `HashMap` (binary search, then remove and insert by shifting), at 10,000 and at 100,000 members, twice each in one JVM, and prints the second round. Both must give the same answers hash.

```java
import java.util.*;

public class ZSetTimed {                                                        // a leaderboard workload on the skip list and on a sorted array, at two sizes
    static final class E { final String m; final double s; E(String m, double s) { this.m = m; this.s = s; } }
    static final Comparator<E> ORDER = (x, y) -> x.s != y.s ? Double.compare(x.s, y.s) : x.m.compareTo(y.m);
    interface Impl { void add(String m, double s); long rank(String m); List<String> top(int k); }
    static Impl make(int k) {
        if (k == 0) return new Impl() {
            final SkipListZSet.ZSet z = new SkipListZSet.ZSet(64);
            public void add(String m, double s) { z.zadd(m, s); }
            public long rank(String m) { return z.zrank(m); }
            public List<String> top(int k) { return z.range(0, k - 1, true); }
        };
        return new Impl() {                                                     // an ArrayList kept sorted: binary search, then shift with System.arraycopy
            final ArrayList<E> a = new ArrayList<>(); final HashMap<String, Double> d = new HashMap<>();
            int pos(E e) { return Collections.binarySearch(a, e, ORDER); }
            public void add(String m, double s) { Double o = d.put(m, s); if (o != null) a.remove(pos(new E(m, o))); E e = new E(m, s); a.add(-pos(e) - 1, e); }
            public long rank(String m) { Double s = d.get(m); return s == null ? -1 : pos(new E(m, s)); }
            public List<String> top(int k) { List<String> o = new ArrayList<>(); for (int i = a.size() - 1; i >= 0 && o.size() < k; i--) o.add(a.get(i).m); return o; }
        };
    }
    public static void main(String[] args) {
        String[] names = {"skip list (spans)", "sorted array"};
        System.out.println("-- members get random starting scores, then 300,000 ops: 70% add 1 to 100 points to a random member, 20% its rank, 10% the top 10; second of two rounds --");
        for (int n : new int[]{10_000, 100_000}) {
            String[] mem = new String[n]; for (int i = 0; i < n; i++) mem[i] = "player" + i;
            Random r = new Random(64); double[] start = new double[n]; for (int i = 0; i < n; i++) start[i] = r.nextInt(1_000_000);
            int OPS = 300_000; int[] kind = new int[OPS], who = new int[OPS], pts = new int[OPS];
            for (int i = 0; i < OPS; i++) { int u = r.nextInt(10); kind[i] = u < 7 ? 0 : u < 9 ? 1 : 2; who[i] = r.nextInt(n); pts[i] = 1 + r.nextInt(100); }
            for (int round = 0; round < 2; round++) for (int k = 0; k < 2; k++) {
                Impl m = make(k); double[] sc = start.clone(); for (int i = 0; i < n; i++) m.add(mem[i], sc[i]);
                long hash = 0, t0 = System.nanoTime();
                for (int i = 0; i < OPS; i++) {
                    if (kind[i] == 0) { sc[who[i]] += pts[i]; m.add(mem[who[i]], sc[who[i]]); }
                    else if (kind[i] == 1) hash = hash * 31 + m.rank(mem[who[i]]);
                    else hash = hash * 31 + m.top(10).hashCode();
                }
                double ms = (System.nanoTime() - t0) / 1e6;
                if (round == 1) System.out.printf("%,7d members | %-18s | %,8.1f ms | %,6.2f µs an op | answers hash %016x%n", n, names[k], ms, ms * 1000 / OPS, hash);
            }
        }
    }
}
```

Real output (JDK 21):

```text
-- members get random starting scores, then 300,000 ops: 70% add 1 to 100 points to a random member, 20% its rank, 10% the top 10; second of two rounds --
 10,000 members | skip list (spans)  |    276.9 ms |   0.92 µs an op | answers hash a9f289afc28ea5ae
 10,000 members | sorted array       |    170.3 ms |   0.57 µs an op | answers hash a9f289afc28ea5ae
100,000 members | skip list (spans)  |    773.1 ms |   2.58 µs an op | answers hash 17976f5d92dd03cd
100,000 members | sorted array       |  1,670.6 ms |   5.57 µs an op | answers hash 17976f5d92dd03cd
```

What 7 runs showed:
- **10,000 members:** the sorted array took 140.2–172.8 ms (0.47–0.58 µs an operation) and the skip list 231.6–276.9 ms (0.77–0.92 µs). Shifting a few thousand references with `System.arraycopy` is fast, contiguous work; the skip list chases pointers through nodes scattered in memory.
- **100,000 members:** the skip list took 589.3–773.1 ms (1.96–2.58 µs) and the sorted array 1,571.2–1,670.6 ms (5.24–5.57 µs), 2.2–2.7 times as long. Ten times the members made the skip list 2.3–2.8 times slower (log n, plus more cache misses) and the array 9.6–11.4 times slower (each update shifts about half of it, twice).
- **Correctness:** both gave the same answers hash in every run.
- **What this doesn't show:** threads (Redis is single-threaded per shard; the JDK alternative is `ConcurrentSkipListMap`, without ranks), and memory: the skip list holds a node with two arrays per member.

## 11. Extensibility: likely follow-ups
> **In one line:** small sets, threads, scale, and more commands.
>
> **Picture:** the same bus network, grown into a city.

- **Small sets:** Redis stores small sorted sets (up to 128 members of up to 64 bytes by default, as I know it) as a flat listpack, sorted, scanned linearly: section 10's 10,000-member result is the same idea at a larger scale. It converts to skip list plus hash table past the limit.
- **More commands:** `ZINCRBY` (zadd with old + delta), `ZPOPMIN` (unlink the first node), `ZRANGEBYLEX` (members with equal scores, by name), `ZREVRANK` (size − 1 − rank), exclusive bounds `(5`, and `LIMIT offset count` (find the start by rank).
- **Threads:** one thread owns the set, like Redis; or a lock around it; or `ConcurrentSkipListMap` for concurrent order without ranks.
- **Scale:** one set per shard by key (a leaderboard per game or per region); a global top-K merges each shard's top K (system design Day 22).
- **Persistence:** Redis writes an append-only file or snapshots (backend Day 27); a database index (B+ tree, Day 55) is the durable equivalent.

## 12. Common mistakes
> **In one line:** what breaks skip-list sorted sets.
>
> **Picture:** the bus company's incident book.

- Ordering by score only, so ties come out in insertion order and searches for one of several equal scores stop at the wrong node.
- Inserting the new score without removing the old node.
- Updating in place without checking both neighbours.
- Forgetting the spans of the pointers that pass over an inserted or removed node; ranks drift while order looks fine.
- Forgetting the back link of the node after a removed one; reverse ranges show removed members.
- 1-based ranks, exclusive range ends, or exclusive score bounds where the API says inclusive.
- Expecting a red-black `TreeSet` to give rank in O(log n); `headSet(x).size()` is O(n).
- An unseeded height generator in tests, so failures don't reproduce.

## 13. Every-corner checklist
> **In one line:** questions to answer before calling the sorted set done.
>
> **Picture:** the inspector's list for the bus network.

- [ ] Tie-break among equal scores, and is it the same in every operation?
- [ ] An update to the same score, to a score that keeps the place, and to one that moves it?
- [ ] Spans on every level after insert and delete, including levels above the node?
- [ ] Back links and the tail after delete?
- [ ] Negative, out-of-range and reversed indexes; an empty set?
- [ ] Inclusive or exclusive bounds? NaN and infinite scores?
- [ ] Return values: zadd for update, zrem for absent?
- [ ] Height probability and cap; the level shrinking when the top empties?
- [ ] Small sets: a flat array instead?
- [ ] Threads and persistence?

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the bus planner explaining the network.

1. **Why a skip list and not a balanced tree?** Similar O(log n) costs, simpler code (no rotations), easy range walks along level 0, and spans give rank cheaply; Redis's author gave much the same reasons, as I know it.
2. **Why is it O(log n)?** Each level keeps about 1/4 of the nodes of the level below, so there are about log₄ n levels and a few steps on each: 21.9 steps per rank with 100,000 members here.
3. **How does rank work?** Each forward pointer stores how many nodes it jumps; sum them along the search path.
4. **Why also a hash map?** For O(1) score lookup and to find a member's node: the list is ordered by score, so you need the score to search for the member.
5. **How does an update work?** In place if the new score stays between the neighbours; otherwise remove and insert.
6. **What memory does it use?** One node per member with 1.33 pointers and 1.33 spans on average at p = 1/4 (1.3325 measured), plus the hash map entry.
7. **Why p = 1/4?** Fewer pointers per node (1.33 against 2 at p = 1/2) for slightly longer searches; Redis uses 1/4, as I know it.
8. **ZRANGE 0 -1?** The whole set; negative indexes count from the end.

## 15. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the bus planner.

- **A game leaderboard needs "my rank" for 5 million players, instantly.** A Redis sorted set per leaderboard (`ZADD`, `ZREVRANK`), or this structure in a service; a `TreeSet`'s O(n) rank would not do.
- **Players with equal scores swap places between page loads.** Ties need a fixed order: by member name, or encode "who got there first" into the score (Day 42).
- **A delayed-job queue: run each job at its time.** Score = run time; `ZRANGEBYSCORE 0 now` then `ZREM`; the job is claimed by whoever removed it.
- **A sliding-window rate limiter per user.** Score = timestamp; remove scores older than the window, then `ZCARD`.
- **Leaderboard memory grows too large.** Keep only the top N (`ZREMRANGEBYRANK`), shard by region, or keep a count per score bucket for approximate ranks.

## 16. Quick revision
> **In one line:** the six lines to remember.
>
> **Picture:** the bus planner's card.

- Hash map for member → score; skip list ordered by (score, member).
- Heights: level 1, plus each further level with p = 1/4; search from the top down.
- Spans on every pointer; rank = sum of spans along the path, minus 1.
- Insert and delete fix spans on every level, including those above the node; delete fixes the back link.
- Update in place only between the neighbours; else remove and re-insert.
- Redis indexes: negative from the end, clamped, inclusive.
