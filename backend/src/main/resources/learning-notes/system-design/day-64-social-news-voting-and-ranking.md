# System Design Day 64: A Social News Site with Votes and Ranking (Reddit / Hacker News: how posts and comments are voted on and ranked; 694 votes a second on average and 2,083 at peak, 1,424 GB of vote rows a year; in a 60-hour simulation where the front page feeds itself, HN-style gravity kept a 24-hour-old front page when the "new" page had 20 visitors a minute and a 3.4-hour-old one when it had 200; sorting comments by ratio put 16 comments with under 5 votes in the top 20 while the Wilson lower bound put 19 of the true best 100 there; one counter row at 2,778 updates a second fell 3.8 s behind in 10 s while 4 rows kept p99 at 1.016 ms; and, timed, a `LongAdder` counted one hot key at 457.4–648.2 million votes a second against 5.5–7.0 for a locked map)

**Goal:**
- Design a site where users post links and comments, vote them up or down, and see a **front page** ranked by votes and age, like Reddit or Hacker News: the vote path (one vote per user per item, changeable), the **ranking** of posts (gravity, "hot"), the **sorting** of comments (Wilson lower bound), the **hot counters** a viral post creates, and the caches that serve the front page.
- Know the trade-offs that decide quality and cost: how fast scores decay, how much exposure new posts get, ratio against confidence, exact counts against batched ones, and recomputing the ranking against updating it per vote.
- Ready for: "Design Reddit", "Design Hacker News", "How do you rank the front page?", "How do you sort comments?", "A post went viral and the database is melting", "How do you stop vote rings?", "Paginating a list that changes every minute".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic, the quality and voting model and the lock cost are assumptions; what I say about Reddit's and Hacker News's formulas, Redis and the JDK internals is as I know them; none of those systems ran today.
- `NewsEstimates`, `RankingSim`, `WilsonSim` and `CounterSim` print the same output every run: the same md5 on 6 runs (`2de6a03c`, `58fd3e67`, `d76893dd` and `f313cd69`), and the pasted output is a 7th. The simulations are seeded.
- `VoteBench` runs real threads; its numbers are ranges over 7 runs (6 before the build plus the one pasted), and every run checks that no vote was lost.
- It builds on [Day 13](day-13-news-feed.md) (feeds), [Day 22](day-22-leaderboard-and-trending-top-k.md) (top-k and trending), [Day 47](day-47-like-and-view-counters.md) (like and view counters), [Day 49](day-49-distributed-cache.md) (caches), LLD [Day 64](../low-level-design/day-64-sorted-set-skip-list.md) (a sorted set) and backend [Day 34](../backend/day-34-java-memory-model-concurrency.md) (atomics).
- **Things I changed after a run:**
  - My first `RankingSim` had so many front-page visitors that every ranking kept posts 16 to 29 hours old on top; I scaled visitors down to 100 a minute.
  - A column "posts with 0 votes" came out the same for every ranking (it depends on the new page, not the ranking), so I replaced it with "posts ever on the front page".
  - I added a second run with 200 visitors a minute on the new page, because the first run alone hid the main effect: how much the result depends on early exposure.
  - My first `VoteBench` timed one pass of 3.2 M votes; `LongAdder` on the hot key then took about 5 ms, and in the build's run it came out at 46.1 million a second against 403 to 616 in six earlier runs. Each measurement is now 5 passes (16 M votes), and the ranges below come from 7 fresh runs. One build run with 5 passes, not included in the ranges, still gave `LongAdder` only 255.0 against 25.9 for `AtomicLong` (9.8 times), so I report the smallest ratio measured instead of a fixed "10 times"; runs on a shared box can be this uneven.
- **What the runs showed:**
  - **Load:** 20 M daily users make 2,315 page views a second (6,944 at peak) and 694 votes (2,083 at peak). Vote rows take 3.9 GB a day. One post on top gets 208 votes a second at 10% of all votes, 833 at 40%; its view counter at 40% of peak views needs 2,778 updates a second, above the 2,000 one row can take at 0.5 ms each.
  - **Ranking:** the front page feeds itself: the posts on it get the votes that keep them there. With 20 new-page visitors a minute, total points, HN gravity and points per hour all kept a front page about 24 hours old, with 95.7% to 97.1% of it still there an hour later, and only 0.2% to 0.4% of new posts ever reached it. With 200, gravity's front page was 3.4 hours old, 69.2% stayed for an hour, 3.6% of posts reached it, and its mean quality was 0.973 (the best 30 have 0.996).
  - **Comments:** of 2,000 comments, sorting by ratio gave a top 20 with mean true share 0.677, 16 of them with under 5 votes; net score 0.873 (all huge threads, 4,380 votes on average); Wilson 0.935 and a Bayesian average 0.937, both with 19 of the true best 100 (the truly best 20 have 0.946).
  - **Hot counter:** a row lock of 0.5 ms per update keeps p99 waits under 1.4 ms at 833 a second, 9.9 ms at 1,800, and at 2,778 the queue grows without end (p99 3,782 ms after 10 s); splitting the counter into 4 rows brought p99 to 1.016 ms. Batching in 20 app servers turns 2,778 updates a second into 20.
  - **In-process counters, timed:** 8 threads counting one hot key: `synchronized HashMap` 5.5–7.0 million a second, `ConcurrentHashMap.merge` 4.0–5.9, an `AtomicLong` per key 21.5–30.4 and a `LongAdder` per key 457.4–648.2. Spread over 1 M keys: 2.7–4.8, 41.9–58.6, 48.3–66.7 and 38.5–55.7.

---

## 1. The problem
> **In one line:** let millions of people vote on posts and comments, and turn those votes into a front page that is fresh, good, and cheap to serve.
>
> **Picture:** a town notice board where anyone can pin a note and anyone can put a tick on one; the board keeper keeps rearranging the notes so the best recent ones are at eye level, and must stop one popular note from staying there forever.

A user submits a post (a link or text); others comment, reply to comments, and vote each item up or down. The site shows several lists: the **front page** (a ranking mixing votes and age), **new** (newest first), **top** (most votes over a period), per-community pages, and each post's **comment tree** sorted so good comments come first. The hard parts are not storing posts: they are making ranking fair (new posts must get a chance), resisting manipulation, and surviving the hot spot a viral post creates.

## 2. Key definitions
> **In one line:** the words of voting and ranking.
>
> **Picture:** the board keeper's rule book.

- **Vote:** one user's +1 or −1 (or 0, withdrawn) on one item. The key is (user, item); a user can change a vote, never add a second.
- **Score (points):** ups minus downs, as stored per item; Hacker News shows points, which start at 1 for the submitter's own vote, as I know it.
- **Gravity ranking (Hacker News style):** score = (points − 1) / (age in hours + 2)^G, with G = 1.8 in the formula as published (as I know it; the live site adds penalties). Every post sinks with age; votes slow the sinking.
- **Hot (Reddit style):** score = sign × log10(max(|ups − downs|, 1)) + seconds since an epoch / 45,000, as in Reddit's old open-source code (as I know it). A post's score never decreases with time; newer posts simply start higher: 12.5 hours of age equals a factor of 10 in votes.
- **Wilson lower bound:** the lower end of a 95% confidence interval for an item's true upvote share, given ups and total votes. Few votes give a low bound; many votes give a bound close to the ratio.
- **Bayesian average:** (ups + prior ups) / (votes + prior votes); here 6 out of 10 imaginary votes, so a new comment starts at 0.6.
- **Hot key / hot counter:** one row or key receiving far more updates than the rest, here the counter of a viral post.
- **Sharded counter:** one logical counter stored as N rows; writes go to a random row, reads add them up.
- **Write coalescing (batching):** adding votes in memory and writing the sum every interval instead of one write per vote.
- **Brigading / vote ring:** a group, or one person with many accounts, voting together to push or bury an item.

## 3. Step 1: requirements
> **In one line:** voting must be exact per user and fast; counts and rankings may lag by seconds.
>
> **Picture:** the board keeper must never let one person tick twice, but may rearrange the board every few minutes.

**Functional:**
- Submit posts; comment and reply (a tree); vote up, down or withdraw on posts and comments; one vote per user per item.
- Lists: front page (ranked), new, top (day, week, all time), per community; a comment tree sorted by "best".
- Show a user their own votes on the items they see (the highlighted arrow).
- Moderation: remove items; ignore votes from banned or suspicious accounts.

**Non-functional (assumed):**
- 20 M daily users, 10 page views and 3 votes each a day; 500,000 posts and 5 M comments a day; peak 3× the average.
- A vote is acknowledged in under 100 ms and is never counted twice; the displayed score may lag a few seconds.
- The front page loads in under 200 ms at the 99th percentile and is mostly served from cache.
- A single viral post must not slow the rest of the site.

## 4. Step 2: estimates
> **In one line:** votes are cheap one by one, but they pile up into a big table, and they pile onto a few hot items.
>
> **Picture:** the keeper's tally for one busy day.

```java
public class NewsEstimates {                                                    // the back-of-envelope numbers for a Reddit/Hacker-News-like site; every input is an assumption written here
    public static void main(String[] args) {
        double dau = 20e6, views = 10, votes = 3, posts = 500_000, comments = 5e6, peak = 3, day = 86_400;
        System.out.println("-- traffic: 20 M daily users, 10 page views and 3 votes each a day, 500,000 posts and 5 M comments a day, peak 3x the average --");
        System.out.printf("page views %,.0f/s average, %,.0f/s at peak; votes %,.0f/s, %,.0f/s at peak; posts %.1f/s; comments %.0f/s%n",
            dau * views / day, dau * views / day * peak, dau * votes / day, dau * votes / day * peak, posts / day, comments / day);
        System.out.printf("reads to writes (views to votes + posts + comments): %.1f to 1%n", dau * views / (dau * votes + posts + comments));
        System.out.println("-- storage: a vote row (user 8 B, item 8 B, value 1 B, time 8 B) about 25 B plus about 40 B of index and row overhead --");
        double vrow = 65; System.out.printf("votes: %,.1f GB a day, %,.0f GB a year; posts at 1 KB: %,.2f GB a day; comments at 500 B: %,.1f GB a day%n",
            dau * votes * vrow / 1e9, dau * votes * vrow * 365 / 1e9, posts * 1000 / 1e9, comments * 500 / 1e9);
        System.out.println("-- the front page: ranked over the last 48 hours of posts --");
        double cand = posts * 2; System.out.printf("candidates %,.0f posts; scoring them all every 30 s: %,.0f scores/s, a sort of %,.0f items; one cached top-500 list serves %,.0f peak views/s%n",
            cand, cand / 30, cand, dau * views / day * peak);
        System.out.println("-- a hot post: at peak, one post on top of the front page gets 10% of all votes; a viral one 40% --");
        double vp = dau * votes / day * peak; System.out.printf("%,.0f votes/s and %,.0f votes/s on one counter; at 0.5 ms per locked row update, one row can take at most 2,000/s%n", vp * 0.1, vp * 0.4);
        System.out.printf("but a view counter on the viral post: 40%% of %,.0f peak views/s = %,.0f updates/s, above one row's 2,000%n", dau * views / day * peak, dau * views / day * peak * 0.4);
    }
}
```

Real output (JDK 21):

```text
-- traffic: 20 M daily users, 10 page views and 3 votes each a day, 500,000 posts and 5 M comments a day, peak 3x the average --
page views 2,315/s average, 6,944/s at peak; votes 694/s, 2,083/s at peak; posts 5.8/s; comments 58/s
reads to writes (views to votes + posts + comments): 3.1 to 1
-- storage: a vote row (user 8 B, item 8 B, value 1 B, time 8 B) about 25 B plus about 40 B of index and row overhead --
votes: 3.9 GB a day, 1,424 GB a year; posts at 1 KB: 0.50 GB a day; comments at 500 B: 2.5 GB a day
-- the front page: ranked over the last 48 hours of posts --
candidates 1,000,000 posts; scoring them all every 30 s: 33,333 scores/s, a sort of 1,000,000 items; one cached top-500 list serves 6,944 peak views/s
-- a hot post: at peak, one post on top of the front page gets 10% of all votes; a viral one 40% --
208 votes/s and 833 votes/s on one counter; at 0.5 ms per locked row update, one row can take at most 2,000/s
but a view counter on the viral post: 40% of 6,944 peak views/s = 2,778 updates/s, above one row's 2,000
```

What it says:
- Reads outnumber writes only about 3 to 1, much less than most sites, because votes are writes. The vote path must be designed as a write path, not as an afterthought.
- The vote table is the largest table: 1,424 GB a year is beyond one comfortable machine, so it is partitioned (by item, so counting an item stays on one partition, or by user, so "my votes" stays on one; section 6).
- Scoring a million candidates every 30 seconds is 33,333 scores a second, trivial for one machine; the expensive part would be doing it per request. One cached list serves every viewer.
- The counter of one viral post, not total traffic, is what breaks a single row first (section 10).

## 5. Step 3: the API
> **In one line:** an idempotent vote call, and list calls with cursors.
>
> **Picture:** the slots on the board: one to tick, others to read.

```text
PUT  /items/{itemId}/vote        body {"value": 1 | -1 | 0}     -> 200 {"itemId", "value", "score"}   // idempotent: setting the same value twice changes nothing
POST /posts                      body {"community", "title", "url" | "text"}  -> 201 {"postId"}
POST /posts/{postId}/comments    body {"parentId" | null, "text"}            -> 201 {"commentId"}
GET  /front?community=&cursor=   -> 200 {"posts": [...], "nextCursor"}        // ranked; the cursor names a snapshot and a position
GET  /new?community=&before=     -> 200 {"posts": [...], "nextBefore"}        // keyset: posts created before (time, id)
GET  /posts/{postId}/comments?sort=best&depth=4  -> 200 {"tree": [...], "more": [...]}   // deep or large subtrees come back as "load more" stubs
GET  /me/votes?items=id1,id2,... -> 200 {"id1": 1, "id2": 0, ...}             // to highlight the user's arrows
```

The vote call *sets* a value instead of adding one, so a retried request cannot double-count. Lists use cursors, not page numbers (section 8, last part).

## 6. Step 4: the data model
> **In one line:** a vote table keyed by (item, user) is the truth; counts, scores and rankings are derived from it.
>
> **Picture:** the ticks are written in a ledger; the number on each note is copied from it.

```text
votes      (item_id, user_id) PRIMARY KEY, value smallint (-1, 1), created_at, updated_at    -- partitioned by item_id
user_votes (user_id, item_id) -> value                                                        -- second copy partitioned by user, for "my votes"
items      (item_id) -> type (post | comment), community, author, created_at, ups, downs, removed
comments   (comment_id) -> post_id, parent_id, path or depth, created_at, ups, downs         -- the tree, by parent
rankings   in a cache: per community and list, an ordered list of (item_id, score), rebuilt every 30 to 60 s
counters   (item_id, shard 0..N-1) -> ups, downs                                              -- only for items marked hot
```

- **Changing a vote** is a delta: from +1 to −1 is ups −1, downs +1. The delta is computed from the old row in the same transaction, which is why the vote row and the count must agree (practice C3).
- **ups and downs, not just the score:** Wilson needs both; the score is derived.
- **Two copies of votes:** writes go to the item-partitioned table, and an event (a change log or a queue) fills the user-partitioned one; a missing highlight for a second is acceptable.

## 7. Step 5: the high-level design
> **In one line:** the vote service writes the truth and emits events; counters and rankers consume them; the front page comes from a cache.
>
> **Picture:** clerks write ticks in the ledger and shout each one; a tally clerk updates the numbers; the board keeper rearranges the board every minute from the numbers.

```text
client -> API gateway (rate limits, auth)
   vote   -> Vote service: upsert votes(item, user) in one transaction with the count delta -> emit VoteChanged(item, user, old, new)
   read   -> Read service -> ranking cache (front, new, top per community) -> item cache (title, score) -> DB on a miss
   comment-> Comment service -> comments table -> emit CommentAdded

VoteChanged -> queue -> counter workers: coalesce per item for 1 s, apply sums to counters (sharded when hot)
            -> anti-abuse workers: discard votes from rings and new accounts (reverse them with negative deltas)
            -> user_votes table
Ranker (every 30-60 s per community): read the candidates (last 48 h) and their counts -> score -> top 500 -> ranking cache
```

- **Writes are exact where it matters:** the (item, user) row is the dedup; everything else may be late.
- **Ranking is batch, not per vote:** a full recompute every 30 to 60 s is cheap (section 4) and gives every viewer the same page, which makes caching and pagination simple.
- **The front page is shared:** one list per community (and per logged-out user), not per user; a personalised front page (practice B2) merges a few such lists.

## 8. Deep dive: ranking the front page
> **In one line:** a ranking decides who gets seen, and being seen decides who gets votes, so the formula and the exposure of new posts matter more than any single constant.
>
> **Picture:** notes at eye level get the most ticks, so a note that reaches eye level tends to stay there; the keeper must lower old notes on purpose and give new notes a turn.

`RankingSim` models 60 hours: 5 posts a minute with a hidden quality q (u², so most posts are poor). Each minute, 100 visitors look at the top 30, position i being seen with chance 1/√i, and some visitors look at the 30 newest. A visitor who sees a post upvotes it with chance q/20. The front page is recomputed every 5 minutes under four rankings: total points, HN gravity (votes / (age + 2)^1.8, which is the published formula with points = votes + 1), Reddit hot (log10(votes + 1) + seconds / 45,000; I count the submitter's vote by adding 1) and points per hour (votes / (age + 1)). The last 24 hours are measured.

```java
import java.util.*;

public class RankingSim {                                                       // 60 simulated hours of a news site under four front-page rankings; the front page is recomputed every 5 minutes
    static final int PER_MIN = 5, MINUTES = 60 * 60, TOP = 30, FRONT = 100;
    static int NEWPAGE;
    interface Rank { double score(int votes, double ageH, int bornMin); }
    static final String[] NAMES = {"total points", "HN gravity 1.8", "Reddit hot", "points per hour"};
    static final Rank[] RANKS = {
        (v, a, b) -> v,
        (v, a, b) -> v / Math.pow(a + 2, 1.8),                                  // (points - 1) / (age + 2)^1.8, with points = votes + 1
        (v, a, b) -> Math.log10(Math.max(v + 1, 1)) + b * 60 / 45_000.0,        // log10(points) + seconds since the epoch / 45,000; posts never go down
        (v, a, b) -> v / (a + 1),
    };
    public static void main(String[] args) {
        for (int np : new int[]{20, 200}) { NEWPAGE = np;
        System.out.println("-- " + PER_MIN + " posts a minute with hidden quality q (u^2, u uniform); each minute " + FRONT + " front-page visitors see the top 30 (position i seen with chance 1/sqrt(i)) and " + NEWPAGE + " see the 30 newest; a visitor who sees a post upvotes it with chance q/20 --");
        if (np == 20) System.out.println("-- candidates: posts younger than 48 h; measured over the last 24 of 60 hours, every 5 minutes --");
        if (np == 20) System.out.printf("%-16s | %-12s | %-14s | %-22s | %-22s | %s%n", "ranking", "mean age (h)", "mean q, top 30", "top 30 still there 1 h later", "votes to never-front posts", "posts ever on the front page");
        for (int k = 0; k < RANKS.length; k++) {
            Random r = new Random(64); int n = PER_MIN * MINUTES; double[] q = new double[n]; int[] votes = new int[n]; int[] born = new int[n]; boolean[] wasFront = new boolean[n];
            for (int i = 0; i < n; i++) { double u = r.nextDouble(); q[i] = u * u; born[i] = i / PER_MIN; }
            Random vr = new Random(6464); int[] front = new int[0]; double ageSum = 0, qSum = 0; long samples = 0, kept = 0, keptBase = 0; long totalVotes = 0, offFrontVotes = 0;
            Deque<int[]> history = new ArrayDeque<>();
            for (int t = 0; t < MINUTES; t++) {
                int alive = (t + 1) * PER_MIN, from = Math.max(0, alive - 48 * 60 * PER_MIN);
                if (t % 5 == 0) {                                               // recompute: score every candidate, keep the top 30 with a heap
                    PriorityQueue<double[]> h = new PriorityQueue<>(Comparator.comparingDouble((double[] x) -> x[0]).thenComparingDouble(x -> x[1]));
                    for (int i = from; i < alive; i++) { double ageH = (t - born[i]) / 60.0; h.add(new double[]{RANKS[k].score(votes[i], ageH, born[i]), i}); if (h.size() > TOP) h.poll(); }
                    int[] f = new int[h.size()]; for (int j = f.length - 1; j >= 0; j--) f[j] = (int) h.poll()[1];
                    front = f; for (int i : f) wasFront[i] = true;
                    if (t >= 36 * 60) {
                        for (int i : front) { ageSum += (t - born[i]) / 60.0; qSum += q[i]; }
                        samples += front.length; history.addLast(front);
                        if (history.size() > 12) { int[] old = history.pollFirst(); Set<Integer> now = new HashSet<>(); for (int i : front) now.add(i); for (int i : old) if (now.contains(i)) kept++; keptBase += old.length; }
                    }
                }
                for (int j = 0; j < front.length; j++) { double seen = FRONT / Math.sqrt(j + 1); int v = (int) Math.floor(seen * q[front[j]] / 20 + vr.nextDouble()); votes[front[j]] += v; if (t >= 36 * 60) totalVotes += v; }
                for (int i = Math.max(from, alive - 30); i < alive; i++) { int v = (int) Math.floor(NEWPAGE * q[i] / 20 + vr.nextDouble()); votes[i] += v; if (t >= 36 * 60) { totalVotes += v; if (!wasFront[i]) offFrontVotes += v; } }
            }
            int reached = 0, measured = 0; for (int i = 36 * 60 * PER_MIN; i < 59 * 60 * PER_MIN; i++) { measured++; if (wasFront[i]) reached++; }   // posts born in the measured day, up to an hour before the end
            System.out.printf("%-16s | %12.1f | %14.3f | %21.1f%% | %21.1f%% | %.1f%% of %,d%n", NAMES[k], ageSum / samples, qSum / samples, 100.0 * kept / keptBase, 100.0 * offFrontVotes / totalVotes, 100.0 * reached / measured, measured);
        }
        }
        Random r = new Random(64); double best = 0; double[] qs = new double[24 * 60 * PER_MIN]; for (int i = 0; i < PER_MIN * MINUTES; i++) { double u = r.nextDouble(); if (i >= 36 * 60 * PER_MIN) qs[i - 36 * 60 * PER_MIN] = u * u; }
        Arrays.sort(qs); for (int i = 0; i < TOP; i++) best += qs[qs.length - 1 - i];
        System.out.printf("for comparison: the 30 best posts of the measured 24 hours have mean q %.3f; a random post %.3f%n", best / TOP, Arrays.stream(qs).average().getAsDouble());
    }
}
```

Real output (JDK 21):

```text
-- 5 posts a minute with hidden quality q (u^2, u uniform); each minute 100 front-page visitors see the top 30 (position i seen with chance 1/sqrt(i)) and 20 see the 30 newest; a visitor who sees a post upvotes it with chance q/20 --
-- candidates: posts younger than 48 h; measured over the last 24 of 60 hours, every 5 minutes --
ranking          | mean age (h) | mean q, top 30 | top 30 still there 1 h later | votes to never-front posts | posts ever on the front page
total points     |         24.4 |          0.725 |                  95.7% |                  21.1% | 0.4% of 6,900
HN gravity 1.8   |         24.2 |          0.808 |                  97.1% |                  20.1% | 0.3% of 6,900
Reddit hot       |         17.1 |          0.841 |                  97.9% |                  19.7% | 0.2% of 6,900
points per hour  |         24.3 |          0.724 |                  95.7% |                  21.1% | 0.4% of 6,900
-- 5 posts a minute with hidden quality q (u^2, u uniform); each minute 100 front-page visitors see the top 30 (position i seen with chance 1/sqrt(i)) and 200 see the 30 newest; a visitor who sees a post upvotes it with chance q/20 --
total points     |         26.9 |          0.907 |                  95.7% |                  69.5% | 0.4% of 6,900
HN gravity 1.8   |          3.4 |          0.973 |                  69.2% |                  68.2% | 3.6% of 6,900
Reddit hot       |          8.6 |          0.979 |                  95.3% |                  68.1% | 0.5% of 6,900
points per hour  |         24.8 |          0.962 |                  92.9% |                  68.6% | 1.0% of 6,900
for comparison: the 30 best posts of the measured 24 hours have mean q 0.996; a random post 0.336
```

What it says:
- **The front page feeds itself.** With only 20 new-page visitors a minute, a new post gets on average q votes a minute (at most 1) for the 6 minutes it spends among the 30 newest, while the top front-page post gets 5q a minute for as long as it stays there. Even gravity, which divides by age^1.8, could not let new posts overtake: the front page stayed about 24 hours old and 97.1% of it was still there an hour later.
- **Exposure, not the formula, fixed it.** With 200 new-page visitors, gravity's front page became 3.4 hours old and 3.6% of posts reached it, and its quality was 0.973. Total points did not change much (26.9 hours, 0.4%): nothing in it ever ages out except the 48-hour window.
- **Reddit hot is milder:** it adds about 0.08 per hour of youth to log10(votes + 1), so 12.5 hours of age cost as much as a factor of 10 in votes; its front page was 8.6 hours old with 200 new-page visitors.
- **Quality:** every ranking beat a random post (0.336) by far, and all of them lost a little to the true best 30 (0.996). The front page's quality rose with the new page's audience in every ranking, because more early votes separate good posts from bad ones sooner.
- **The lesson for a design:** give new posts exposure on purpose (a "new" or "rising" list, or mixing a few new posts into the front page), and make old posts sink, which is what a gravity or "hot" formula does. This is a model with invented visitor counts; real sites tune their constants on real data.

**Pagination across changing rankings.** A ranking recomputed every minute shifts items between pages: with offset pagination (`?page=2`), a user can see a post twice or miss one. Two fixes: return a **cursor that names the snapshot** (the ranking version) so page 2 comes from the same list, or for time-ordered lists use **keyset pagination** ("created before (time, id)") which is stable under inserts (practice C5).

## 9. Deep dive: sorting comments
> **In one line:** sort comments by how sure you are that they are good, not by how good they look so far.
>
> **Picture:** a note with one tick out of one is not better than a note with 900 out of 1,000; the keeper should trust the second one more.

Comments have no age problem (a thread lives a day or two) but a sample-size problem. `WilsonSim` gives 2,000 comments a true upvote share between 0.30 and 0.95 and a number of votes log-uniform between 1 and 5,000, then sorts them four ways.

```java
import java.util.*;

public class WilsonSim {                                                        // sorting 2,000 comments by votes: net score, ratio, Wilson lower bound, and a Bayesian average
    static double wilson(int up, int n) {                                       // lower bound of the 95% Wilson interval for the true upvote share
        if (n == 0) return 0; double z = 1.96, p = (double) up / n, z2 = z * z;
        return (p + z2 / (2 * n) - z * Math.sqrt((p * (1 - p) + z2 / (4 * n)) / n)) / (1 + z2 / n);
    }
    public static void main(String[] args) {
        Random r = new Random(64); int N = 2_000; double[] p = new double[N]; int[] up = new int[N], n = new int[N];
        for (int i = 0; i < N; i++) {
            p[i] = 0.3 + 0.65 * r.nextDouble();                                 // true share of upvotes, 0.30 to 0.95
            n[i] = (int) Math.min(5_000, Math.floor(Math.exp(r.nextDouble() * Math.log(5_000))));   // votes: log-uniform, 1 to 5,000; most comments get few
            for (int k = 0; k < n[i]; k++) if (r.nextDouble() < p[i]) up[i]++;
        }
        Integer[] byTrue = new Integer[N]; for (int i = 0; i < N; i++) byTrue[i] = i; Arrays.sort(byTrue, (a, b) -> Double.compare(p[b], p[a]));
        Set<Integer> best100 = new HashSet<>(Arrays.asList(byTrue).subList(0, 100));
        int few = 0; for (int x : n) if (x < 5) few++;
        System.out.printf("-- %,d comments; true upvote share 0.30 to 0.95; votes per comment log-uniform from 1 to 5,000 (%d have fewer than 5); seed 64 --%n", N, few);
        System.out.printf("%-30s | %-16s | %-20s | %-16s | %s%n", "sort by", "mean true share", "top 20 with < 5 votes", "top 20 in true best 100", "mean votes, top 20");
        String[] names = {"net score (up - down)", "ratio up / n", "Wilson lower bound (95%)", "Bayesian average (+10 at 0.6)"};
        for (int k = 0; k < 4; k++) {
            final int kk = k; double[] s = new double[N];
            for (int i = 0; i < N; i++) s[i] = switch (kk) { case 0 -> 2 * up[i] - n[i]; case 1 -> (double) up[i] / n[i]; case 2 -> wilson(up[i], n[i]); default -> (up[i] + 6.0) / (n[i] + 10.0); };
            Integer[] o = new Integer[N]; for (int i = 0; i < N; i++) o[i] = i; Arrays.sort(o, (a, b) -> s[b] != s[a] ? Double.compare(s[b], s[a]) : Integer.compare(a, b));
            double tp = 0, mv = 0; int f = 0, in = 0; for (int j = 0; j < 20; j++) { int i = o[j]; tp += p[i]; mv += n[i]; if (n[i] < 5) f++; if (best100.contains(i)) in++; }
            System.out.printf("%-30s | %16.3f | %20d | %16d | %,.0f%n", names[k], tp / 20, f, in, mv / 20);
        }
        double tp = 0; for (int j = 0; j < 20; j++) tp += p[byTrue[j]]; System.out.printf("for comparison: the 20 truly best have mean share %.3f%n", tp / 20);
        System.out.printf("examples: 1 of 1 up: ratio 1.000, Wilson %.3f; 9 of 10: %.3f; 90 of 100: %.3f; 900 of 1,000: %.3f%n", wilson(1, 1), wilson(9, 10), wilson(90, 100), wilson(900, 1000));
    }
}
```

Real output (JDK 21):

```text
-- 2,000 comments; true upvote share 0.30 to 0.95; votes per comment log-uniform from 1 to 5,000 (363 have fewer than 5); seed 64 --
sort by                        | mean true share  | top 20 with < 5 votes | top 20 in true best 100 | mean votes, top 20
net score (up - down)          |            0.873 |                    0 |                3 | 4,380
ratio up / n                   |            0.677 |                   16 |                1 | 3
Wilson lower bound (95%)       |            0.935 |                    0 |               19 | 1,528
Bayesian average (+10 at 0.6)  |            0.937 |                    0 |               19 | 1,211
for comparison: the 20 truly best have mean share 0.946
examples: 1 of 1 up: ratio 1.000, Wilson 0.207; 9 of 10: 0.596; 90 of 100: 0.826; 900 of 1,000: 0.880
```

What it says:
- **Ratio** rewards luck: a comment with 1 up out of 1 has ratio 1.000; 16 of the top 20 had fewer than 5 votes and their true share averaged only 0.677.
- **Net score** rewards size: the top 20 averaged 4,380 votes, and only 3 were in the true best 100. A 60% comment with 5,000 votes beats a 95% comment with 100.
- **Wilson** balances both: 1 of 1 gives 0.207, 9 of 10 gives 0.596, 90 of 100 gives 0.826 and 900 of 1,000 gives 0.880, approaching the ratio 0.9 as votes grow. Its top 20 had 19 of the true best 100.
- **A Bayesian average** did as well here (0.937 against 0.935) and is simpler; its result depends on the prior (10 votes at 0.6 here), which must be tuned. Reddit's "best" comment sort uses the Wilson bound, as I know it.
- **Ties and stability:** both scores change with every vote, so the comment order must be recomputed often; computing it on read from ups and downs is cheap for a few hundred comments and is cached for big threads.

## 10. Deep dive: the hot counter
> **In one line:** one row can take only so many locked updates a second; past that, the queue grows without limit, so spread the writes or batch them.
>
> **Picture:** one tally clerk with a queue of people waiting to tick the same note; add clerks with separate tally sheets, or collect ticks in a basket and count the basket once a second.

`CounterSim` treats a counter row as a queue: updates arrive at random (Poisson) for 10 seconds, each holding the row's lock for 0.5 ms, so one row can take at most 2,000 a second. Splitting into 4 or 16 rows sends each update to a random row.

```java
import java.util.*;

public class CounterSim {                                                       // a hot counter as a queue: Poisson arrivals, each update holding a row lock for 0.5 ms; 1, 4 or 16 rows; and batching in memory
    static final double SERVICE = 0.5;                                          // ms per update with the row lock held
    static String sim(double rate, int shards, long seed) {
        Random r = new Random(seed); double t = 0, end = 10_000; double[] free = new double[shards]; List<Double> waits = new ArrayList<>(); int done = 0;
        while (true) {
            t += -Math.log(1 - r.nextDouble()) / rate * 1000;                 // ms to the next vote
            if (t > end) break;
            int s = r.nextInt(shards); double start = Math.max(t, free[s]); free[s] = start + SERVICE; waits.add(start - t); done++;
        }
        Collections.sort(waits); int m = waits.size();
        return String.format("%,6d updates | wait p50 %8.3f ms | p99 %9.3f ms | max %9.1f ms", done, waits.get(m / 2), waits.get((int) (m * 0.99)), waits.get(m - 1));
    }
    public static void main(String[] args) {
        System.out.println("-- 10 seconds of votes on one item; each update holds its row's lock for 0.5 ms (so one row takes at most 2,000/s); seed 64 --");
        for (double rate : new double[]{208, 833, 1_800, 2_778})
            for (int sh : new int[]{1, 4, 16}) System.out.printf("%,6.0f/s on %2d row%s | %s%n", rate, sh, sh == 1 ? " " : "s", sim(rate, sh, 64));
        System.out.println("-- batching instead: each of 20 app servers adds votes in memory and writes the sum once a second --");
        System.out.printf("2,778 votes/s -> 20 row updates/s on one row (10 ms of lock time a second); a crash loses at most 1 s of that server's votes (%.0f votes)%n", 2_778 / 20.0);
    }
}
```

Real output (JDK 21):

```text
-- 10 seconds of votes on one item; each update holds its row's lock for 0.5 ms (so one row takes at most 2,000/s); seed 64 --
   208/s on  1 row  |  2,134 updates | wait p50    0.000 ms | p99     0.493 ms | max       0.9 ms
   208/s on  4 rows |  2,134 updates | wait p50    0.000 ms | p99     0.308 ms | max       0.7 ms
   208/s on 16 rows |  2,134 updates | wait p50    0.000 ms | p99     0.000 ms | max       0.7 ms
   833/s on  1 row  |  8,326 updates | wait p50    0.000 ms | p99     1.339 ms | max       4.0 ms
   833/s on  4 rows |  8,326 updates | wait p50    0.000 ms | p99     0.485 ms | max       1.3 ms
   833/s on 16 rows |  8,326 updates | wait p50    0.000 ms | p99     0.290 ms | max       1.3 ms
 1,800/s on  1 row  | 17,953 updates | wait p50    1.421 ms | p99     9.903 ms | max      15.6 ms
 1,800/s on  4 rows | 17,953 updates | wait p50    0.000 ms | p99     0.762 ms | max       2.0 ms
 1,800/s on 16 rows | 17,953 updates | wait p50    0.000 ms | p99     0.422 ms | max       1.4 ms
 2,778/s on  1 row  | 27,635 updates | wait p50 1903.519 ms | p99  3782.166 ms | max    3818.6 ms
 2,778/s on  4 rows | 27,635 updates | wait p50    0.000 ms | p99     1.016 ms | max       2.6 ms
 2,778/s on 16 rows | 27,635 updates | wait p50    0.000 ms | p99     0.466 ms | max       1.4 ms
-- batching instead: each of 20 app servers adds votes in memory and writes the sum once a second --
2,778 votes/s -> 20 row updates/s on one row (10 ms of lock time a second); a crash loses at most 1 s of that server's votes (139 votes)
```

What it says:
- **Below capacity, waits are tiny:** at 208 and 833 a second (the hot post's votes), p99 stayed under 1.4 ms even on one row.
- **Near capacity, waits grow fast:** at 1,800 a second (90% of capacity), p99 was 9.9 ms on one row, against 0.762 ms on 4.
- **Above capacity, there is no steady state:** at 2,778 a second, 27,635 updates needed 13.8 s of lock time in 10 s, so the last ones waited 3.8 s and every second makes it worse; a real database would time out connections and slow every other query on that table. Four rows (2,000 a second each, 8,000 together, each receiving about 695 a second) brought p99 to 1.016 ms.
- **Batching removes the problem:** 20 app servers each adding votes in memory and writing the sum once a second make 20 updates a second however hot the post is; a crash loses at most the unflushed second (139 votes per server here), which is why the per-user vote row is written first and the counts can be rebuilt from it.
- **Reading a sharded counter** costs N reads (or one range read); keep N small, and shard only items that are hot (promote a counter when its update rate crosses a threshold).

## 11. Deep dive: counting votes inside one process (timed)
> **In one line:** inside one JVM, a hot key needs a counter that doesn't make every thread fight over one memory word.
>
> **Picture:** one tally sheet passed between eight clerks, against each clerk keeping a private tally that is added up when someone asks.

The coalescing worker of section 10 adds votes in memory from many threads before flushing. `VoteBench` has 8 threads each add their 400,000 votes 5 times (16 M votes in all, after a 1-pass warm-up round), all to one item or spread over 1 M items, with four designs, and checks that the totals add up.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class VoteBench {                                                        // counting votes in one process on 8 threads: one hot item or 1,000,000 items, four ways; times change every run
    interface Counter { void add(long item); long get(long item); }
    static Counter make(int k) {
        return switch (k) {
            case 0 -> new Counter() { final Map<Long, Long> m = new HashMap<>(); public synchronized void add(long i) { m.merge(i, 1L, Long::sum); } public synchronized long get(long i) { return m.getOrDefault(i, 0L); } };
            case 1 -> new Counter() { final ConcurrentHashMap<Long, Long> m = new ConcurrentHashMap<>(); public void add(long i) { m.merge(i, 1L, Long::sum); } public long get(long i) { return m.getOrDefault(i, 0L); } };
            case 2 -> new Counter() { final ConcurrentHashMap<Long, AtomicLong> m = new ConcurrentHashMap<>(); public void add(long i) { m.computeIfAbsent(i, x -> new AtomicLong()).incrementAndGet(); } public long get(long i) { AtomicLong a = m.get(i); return a == null ? 0 : a.get(); } };
            default -> new Counter() { final ConcurrentHashMap<Long, LongAdder> m = new ConcurrentHashMap<>(); public void add(long i) { m.computeIfAbsent(i, x -> new LongAdder()).increment(); } public long get(long i) { LongAdder a = m.get(i); return a == null ? 0 : a.sum(); } };
        };
    }
    static final String[] NAMES = {"synchronized HashMap", "ConcurrentHashMap.merge", "CHM + AtomicLong", "CHM + LongAdder"};
    public static void main(String[] args) throws Exception {
        int T = 8, PER = 400_000;
        System.out.println("-- 8 threads x 400,000 votes each, 5 passes (16,000,000 votes) after a 1-pass warm-up round; checked: the counts add up --");
        for (int round = 0; round < 2; round++) { final int passes = round == 0 ? 1 : 5; for (boolean hot : new boolean[]{true, false}) for (int k = 0; k < 4; k++) {
            Counter c = make(k); long[][] items = new long[T][PER];
            for (int t = 0; t < T; t++) { SplittableRandom r = new SplittableRandom(64 + t); for (int i = 0; i < PER; i++) items[t][i] = hot ? 7 : r.nextInt(1_000_000); }
            Thread[] th = new Thread[T]; CountDownLatch go = new CountDownLatch(1);
            for (int t = 0; t < T; t++) { final int tt = t; th[t] = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { } for (int p = 0; p < passes; p++) for (long x : items[tt]) c.add(x); }); th[t].start(); }
            long t0 = System.nanoTime(); go.countDown(); for (Thread x : th) x.join(); double ms = (System.nanoTime() - t0) / 1e6;
            long total = 0; if (hot) total = c.get(7); else { Set<Long> seen = new HashSet<>(); for (long[] a : items) for (long x : a) if (seen.add(x)) total += c.get(x); }
            if (total != (long) T * PER * passes) throw new AssertionError(NAMES[k] + " lost votes: " + total);
            if (round == 1) System.out.printf("%-10s | %-24s | %,8.1f ms | %6.1f M votes/s%n", hot ? "one item" : "1 M items", NAMES[k], ms, T * PER * passes / ms / 1000);
        } }
    }
}
```

Real output (JDK 21):

```text
-- 8 threads x 400,000 votes each, 5 passes (16,000,000 votes) after a 1-pass warm-up round; checked: the counts add up --
one item   | synchronized HashMap     |  2,551.5 ms |    6.3 M votes/s
one item   | ConcurrentHashMap.merge  |  2,735.6 ms |    5.8 M votes/s
one item   | CHM + AtomicLong         |    669.4 ms |   23.9 M votes/s
one item   | CHM + LongAdder          |     24.7 ms |  648.2 M votes/s
1 M items  | synchronized HashMap     |  3,541.4 ms |    4.5 M votes/s
1 M items  | ConcurrentHashMap.merge  |    355.6 ms |   45.0 M votes/s
1 M items  | CHM + AtomicLong         |    265.6 ms |   60.2 M votes/s
1 M items  | CHM + LongAdder          |    415.8 ms |   38.5 M votes/s
```

Over 7 runs (million votes a second):

| Design | One hot key | 1 M keys |
|---|---|---|
| `synchronized` `HashMap` | 5.5–7.0 | 2.7–4.8 |
| `ConcurrentHashMap.merge` | 4.0–5.9 | 41.9–58.6 |
| `ConcurrentHashMap` of `AtomicLong` | 21.5–30.4 | 48.3–66.7 |
| `ConcurrentHashMap` of `LongAdder` | 457.4–648.2 | 38.5–55.7 |

What it says:
- **One hot key:** `merge` locks the key's bin for every update (as I know the implementation), so it is no better than one big lock; an `AtomicLong` uses compare-and-set but all 8 threads fight over one cache line; a `LongAdder` gives contending threads separate cells and adds them on `sum()`, and was at least 15 times faster than any other design in every run (the smallest ratio of the 7 runs).
- **Spread keys:** with little contention the three `ConcurrentHashMap` designs are close and far ahead of the single lock, which serialises everything. Their ranges overlap from run to run, so I wouldn't rank the three from this.
- **The trade-off:** `LongAdder.sum()` is not an atomic snapshot while updates continue; for a counter that is flushed every second that is fine, because the flush subtracts what it wrote (`sumThenReset` or reading then adding the negative), as practice C4 does with plain numbers.

## 12. Consistency: what must be exact
> **In one line:** the vote row is exact and strongly consistent; counts, scores and rankings are eventually consistent.
>
> **Picture:** the ledger is written in ink; the numbers on the board are in pencil.

- **Exact:** one vote per (user, item), and the user's own view of their vote (read your own writes: show the arrow they clicked, from the client or from the primary).
- **Eventually consistent:** the displayed score (seconds), the front page (a minute), the "my votes" copy (seconds), the abuse filter's reversals (minutes to hours).
- **Fuzzing:** some sites show approximate or slightly randomised scores, partly so manipulators can't see the effect of their votes at once (Reddit did "vote fuzzing", as I know it).
- **Rebuilding:** because the vote table is the truth, any counter can be recomputed from it (a batch job per item or per day); this is the safety net for every shortcut above.

## 13. Failures
> **In one line:** a viral post, a lost flush, a vote ring, a stale cache, and a ranker that stops.
>
> **Picture:** the board on its worst day.

| Failure | Effect | Defence |
|---|---|---|
| A post goes viral | its counter row is updated thousands of times a second; the table's locks and connections back up | detect hot items, shard their counters, coalesce in memory; serve the post page from cache |
| A coalescing server crashes | up to one interval of votes missing from counts | the vote rows were written first; a reconciliation job recomputes counts from them |
| A queue consumer replays events | counts applied twice | events carry the vote's old and new value and a version per (user, item); apply only newer versions, or recompute |
| Vote ring / brigade | an item jumps to the front page | rate limits per account and per IP, account age and karma thresholds, detection of users who always vote together, reversals with negative deltas, ranking penalties |
| The ranker stops | the front page freezes | serve the last good list (with its age), alert on its age; never serve an empty page |
| Cache stampede on the front page | thousands of misses rebuild it at once | one rebuilder per key (a lock or request coalescing), serve stale while rebuilding |
| A huge comment thread | loading 100,000 comments is slow and big | load the top levels only with "load more" stubs, cache the sorted tree, paginate replies |
| Offset pagination | duplicates and gaps while the ranking changes | snapshot cursors or keyset cursors |

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the five programs use.
>
> **Picture:** the keeper's tools.

- `PriorityQueue` with a `Comparator`: a min-heap of the 30 best scores; adding all candidates and polling when it holds more than 30 keeps the top 30 in O(n log 30).
- `Math.pow`, `Math.log10`, `Math.sqrt`: the gravity, hot and Wilson formulas (the practice set replaces them with exact integer arithmetic so Java and Python agree to the digit).
- `java.util.Random(seed)` and `SplittableRandom(seed)`: seeded random numbers, so the simulations repeat exactly and the benchmark's inputs are the same in each run.
- `ConcurrentHashMap.merge(key, 1L, Long::sum)`: an atomic read-modify-write of one entry; `computeIfAbsent` creates the per-key counter once.
- `AtomicLong.incrementAndGet()`: one compare-and-set loop on a single variable.
- `LongAdder.increment()` and `sum()`: a striped counter, cheap to update under contention, more expensive to read.
- `CountDownLatch`: starts all 8 threads at the same moment so the timing covers only the counting.
- `ArrayDeque` as a queue of past front pages, to compare the page with the one from an hour before.

## 15. Common mistakes
> **In one line:** the ways a news site's voting usually goes wrong.
>
> **Picture:** the keeper's list of past blunders.

1. **Counting `INSERT` votes without a (user, item) key:** retries and double clicks count twice. Make the vote an idempotent set.
2. **Changing a vote by adding the new value:** going from +1 to −1 must move the score by −2 (ups −1, downs +1), not −1.
3. **Ranking by total points:** the front page never changes; old posts stay forever.
4. **Sorting comments by ratio:** one lucky vote puts a comment on top; use Wilson or a Bayesian average.
5. **Scoring per request:** computing the ranking for each page view instead of once a minute into a cache.
6. **One row per hot counter:** a viral post serialises on one lock; shard or batch.
7. **Treating the cached count as the truth:** it can't be rebuilt after a bug; the vote rows must be.
8. **No exposure for new posts:** the front page feeds itself (section 8); give new posts a list or a share of the page.
9. **Offset pagination over a changing ranking:** duplicates and gaps.
10. **Trusting votes from new or linked accounts the same as others:** cheap manipulation.
11. **Loading the whole comment tree:** a thread of 100,000 comments must be paged by level.
12. **Floating-point differences between services:** two services computing a score in different languages or orders can disagree on ties; define one order (score, then id) and, where it matters, exact arithmetic.

## 16. Every-corner checklist
> **In one line:** what to cover before calling the design done.
>
> **Picture:** the keeper's checklist before opening the board.

- [ ] Vote idempotency: (user, item) key, set semantics, changes as deltas, withdrawals (value 0).
- [ ] Counts: where they live, how often they are flushed, how they are rebuilt.
- [ ] Hot items: detection, sharded counters, coalescing, cached post pages.
- [ ] Ranking: the formula, its constants, the candidate window, recompute interval, ties (score then id).
- [ ] Exposure of new posts: a new list, rising, or mixing.
- [ ] Comment sort: Wilson or Bayesian; tree loading by level with "load more".
- [ ] Pagination: snapshot or keyset cursors.
- [ ] Abuse: rate limits, account trust, ring detection, reversals, fuzzing.
- [ ] Caches: front page per community, stampede protection, stale serving.
- [ ] Partitioning: votes by item (counting) and by user (my votes), and the event that links them.
- [ ] Failure of the ranker, of a flush, of the queue (replays).
- [ ] Metrics: votes a second, hottest item's rate, ranking age, flush lag, reconciliation differences.

## 17. Interview questions with answers
> **In one line:** short answers worth knowing by heart.
>
> **Picture:** the keeper's rehearsal cards.

1. **How do you make sure a user votes only once?** A primary key on (user, item) and a set operation (`PUT value`), so a retry or a second click updates the same row; the count changes by new value minus old value.
2. **What is the Hacker News formula, and why the +2?** (points − 1) / (hours + 2)^1.8, as I know it; the +2 keeps very new posts from having a huge score from dividing by a tiny age, and the exponent sets how fast posts sink.
3. **Why does Reddit's hot score use a logarithm?** So the first 10 votes count as much as the next 90; with time added linearly, 12.5 hours of age equal a factor of 10 in votes, and scores never need recomputing as time passes (only when votes change).
4. **Why not sort comments by ratio?** Few votes make ratios extreme by chance; in the simulation 16 of the top 20 had fewer than 5 votes. The Wilson lower bound penalises small samples.
5. **How do you serve the front page at 7,000 views a second?** Recompute the ranking every 30 to 60 s into a cache (one list per community), serve everyone from it, and merge in the user's own vote highlights separately.
6. **A post goes viral and its counter is the bottleneck. What do you do?** Coalesce votes in memory and flush sums each second; shard that item's counter into N rows; serve its page from cache; the per-user vote rows stay the truth.
7. **How do you paginate a ranking that changes every minute?** A cursor naming the ranking snapshot and an offset in it, or keyset pagination for time-ordered lists.
8. **How do you fight vote manipulation?** Rate limits, account age and reputation, weighting or ignoring suspicious votes, detecting groups that vote together, reversing votes later, and fuzzing displayed counts.
9. **Votes table partitioned by item or by user?** By item for counting and dedup on one partition; a second copy by user (filled from events) for "show my votes".
10. **What is lost if a counter cache dies?** Nothing permanent: counts are rebuilt from the vote rows; the site shows slightly stale numbers meanwhile.
11. **Why is `LongAdder` faster than `AtomicLong` for a hot counter?** It spreads contended increments over cells, so threads don't fight over one variable; reading it sums the cells.
12. **How do you give new posts a chance?** A new or rising list with its own audience, mixing a few new posts into the front page, or a ranking that favours age strongly; the simulation showed exposure matters more than the formula.

## 18. Scenario-based questions
> **In one line:** situations, and what I'd do.
>
> **Picture:** the keeper's busiest days.

1. **The front page has shown the same posts all day.** Check the new list's traffic and the ranking's decay: the page may be feeding itself. Increase decay, add rising posts to the front page, and check that the ranker is running (the age of its last list).
2. **A celebrity links a post and the database CPU is at 100%.** Find the hot rows (top updated keys); turn on coalescing and sharded counters for that item; serve its page from cache with a short TTL; shed or delay view counting.
3. **Scores jumped twice as high after a queue outage.** Events were replayed; apply events by (user, item) version or recompute counts from the vote table, then fix the consumer to be idempotent.
4. **A small group is pushing every post from one site to the top.** Detect accounts that vote on the same items within minutes; discount their votes, reverse past ones, and consider a per-domain penalty in ranking.
5. **Users complain that comment order jumps.** Wilson changes with each vote; cache the order for a short time per thread, and keep ties ordered by id so the order is stable between votes.
6. **Page 2 of "top today" shows posts from page 1.** The ranking changed between requests; switch to a snapshot cursor.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the keeper's homework and pocket card.

- **Practice:** [Day 64 practice problems](day-64-practice-problems.md): estimates (A1–A3), design answers (vote rings, a personalised front page, huge comment threads: B1–B3), and six coding tasks checked against Python (gravity ranking in exact integers, Wilson ranking, vote dedup and changes, write coalescing, keyset and snapshot pagination, a sorted comment tree with collapse: C1–C6).
- **Quick revision:**
  - Vote row (user, item) is the truth; counts are derived and rebuildable.
  - Gravity: (P − 1) / (T + 2)^1.8; hot: log10(votes) + seconds / 45,000.
  - Wilson lower bound for comments; ratio is a trap, net score favours size.
  - The front page feeds itself: give new posts exposure.
  - One row ≈ 1 / lock time updates a second; past that, shard or batch.
  - `LongAdder` for hot in-process counters.
  - Cursor pagination over changing lists.
