# System Design Day 13: Design a news feed (requirements, estimates, API, data model, fan-out on write vs read vs hybrid, celebrity fan-out delay, merging and hydrating a feed, the timeline cache, ranking with weighted engagement predictions, paging a ranked feed, counters for hot posts, deletes and privacy, failures)

**Goal:**
- Design a Twitter/Instagram/Facebook-style home feed: posts from the people you follow (and recommendations), loaded in a few hundred milliseconds, at hundreds of thousands of feed reads per second.
- Master the central trade-off: do the work when a post is written (copy it into followers' feeds) or when a feed is read (gather it then), and why real systems mix both because of celebrity accounts.
- Add ranking, paging, counters and deletion without breaking the latency budget.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, fan-out costs, delays, scores and counter numbers were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **High Scalability's July 2013 summary of Raffi Krikorian's QCon talk "Timelines at Scale"** (Twitter then: 150 million active users, about 300,000 queries per second reading timelines vs about 6,000 per second writing, 400 million tweets a day; fan-out on write into a Redis cluster where each home timeline is a list of at most 800 entries holding the tweet id, the author id and a few flag bits; fan-out pipelined 4,000 destinations at a time; delivering a tweet from an account with 31 million followers could take up to 5 minutes, so replies could arrive before the original; moving work to read time for accounts with huge followings) and from **Twitter's open-sourced recommendation code** (`the-algorithm` README: an in-network candidate source supplies about 50% of "For You" posts; the `the-algorithm-ml` heavy-ranker README: a neural network predicts probabilities of engagements such as like, retweet, reply and report, combined by a weighted sum, with the published weights of 5 April 2023: like 0.5, retweet 1.0, reply 13.5, good profile click 12.0, reply engaged by the author 75.0, good click 11.0, negative feedback −74.0, report −369.0, among others).

---

## 1. The problem
> **In one line:** when someone opens the app, show the newest and most interesting posts from the accounts they follow (plus some recommendations) within a few hundred milliseconds, even though they may follow hundreds of accounts and some accounts are followed by tens of millions.
>
> **Picture:** a morning newspaper made for each reader: either printed overnight by copying every article into each subscriber's edition, or assembled at the doorstep from the latest pages of every columnist they like.

Reading dominates: Twitter served about 300,000 timeline reads per second against about 6,000 writes. A naive feed is "select the latest posts from everyone I follow, sorted by time", which Twitter tried and abandoned at scale: it's a giant query on every app open. The design is about moving that work somewhere cheaper.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the newsroom's glossary.

| Term | Meaning in plain words |
|---|---|
| User timeline | All posts by one author, newest first. |
| Home feed (home timeline) | The merged posts of everyone a user follows, possibly ranked. |
| Fan-out on write (push) | When a post is created, insert its id into every follower's stored feed. |
| Fan-out on read (pull) | When a feed is read, fetch recent posts from every followee and merge. |
| Hybrid | Push for ordinary authors, pull for authors with huge followings. |
| Hydration | Turning post ids into full posts (text, author, media, counts) from caches. |
| Candidate | A post that might go into the feed; ranking picks among candidates. |
| Ranking | Ordering candidates by predicted interest instead of by time. |
| Social graph | Who follows whom; queried for followers (fan-out) and followees (pull). |

## 3. Step 1: requirements
> **In one line:** post, follow, and read a home feed of followed accounts (chronological and ranked) in under about 300 ms at p99; feeds can be a few seconds stale; hundreds of millions of daily users.
>
> **Picture:** the newspaper's promise: on your doorstep fast, mostly fresh, never empty.

**Functional:**
1. Create a post (text up to 500 characters, images, video); delete it.
2. Follow and unfollow accounts.
3. Home feed: posts from followed accounts, newest first or ranked, with infinite scroll.
4. Likes, replies and reposts with counts shown on each post.
5. Recommendations from accounts you don't follow (about half of a ranked feed at Twitter).
6. Mute and block; private accounts visible only to approved followers.

**Non-functional:**
- **Latency:** feed load p99 under 300 ms; posting returns in under a second (fan-out may continue afterwards).
- **Freshness:** a new post appears in followers' feeds within about 5 seconds normally; longer is tolerable for celebrity posts.
- **Availability:** 99.99% for reading the feed; serving a slightly stale feed beats an error.
- **Scale:** 300 million daily users; reads far outnumber writes.
- **Consistency:** eventual; a deleted post must disappear quickly everywhere.

**Out of scope:** search, trends, ads auction internals, direct messages (Day 12).

## 4. Step 2: estimates
> **In one line:** about 35,000 feed reads per second on average and 104,000 at peak, about 1,700 posts per second, but about 350,000 feed inserts per second if every post is pushed to every follower; a capped feed of 800 entries for 300 million users is about 4.8 TB of memory.
>
> **Picture:** counting newspapers to print, articles written, and how many copies each article needs.

Assumptions: 300 million daily active users; each opens the feed 10 times a day; 0.5 posts per user per day; 200 followers on average; peak 3 × average; a feed entry of 20 bytes (post id 8, author id 8, flags 4, like Twitter's); 800 entries per feed; 1 KB per post record; 20% of posts carry a 500 KB image.

```java
public class Estimate {                                                         // news feed sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double dau = 300e6, reads = dau * 10, posts = dau * 0.5, day = 86_400;  // users, feed reads and posts per day
        System.out.printf("feed reads: %,.0f/s average, %,.0f/s peak%n", reads / day, reads / day * 3); // read load
        System.out.printf("posts: %,.0f/s average, %,.0f/s peak%n", posts / day, posts / day * 3); // write load
        System.out.printf("fan-out on write at 200 followers: %,.0f inserts/s average, %,.0f/s peak%n", posts * 200 / day, posts * 200 / day * 3); // the push cost
        System.out.printf("feed cache: %,.0f users x 800 x 20 B = %.1f TB (x3 replicas %.1f TB)%n", dau, dau * 800 * 20 / 1e12, dau * 800 * 20 * 3 / 1e12); // memory
        System.out.printf("post storage: %.0f GB/day of records, %.0f TB/day of images%n", posts * 1_000 / 1e9, posts * 0.2 * 500_000 / 1e12); // storage
    }                                                                           // end main
}                                                                               // end class
```

```text
feed reads: 34,722/s average, 104,167/s peak
posts: 1,736/s average, 5,208/s peak
fan-out on write at 200 followers: 347,222 inserts/s average, 1,041,667/s peak
feed cache: 300,000,000 users x 800 x 20 B = 4.8 TB (x3 replicas 14.4 TB)
post storage: 150 GB/day of records, 15 TB/day of images
```

What the numbers decide: reads are 20 times posts, so make reads cheap; but pushing every post to every follower multiplies writes by 200 (and by millions for celebrities). Memory for precomputed feeds is a few TB, affordable in a Redis-like cluster if we keep only **active** users' feeds (Twitter's cluster had "a couple of terabytes" of RAM). Media dominates storage and goes to object storage and a CDN.

## 5. Step 3: the API
> **In one line:** create and delete posts, follow and unfollow, and read the feed with a cursor; every response is hydrated posts, never raw ids.
>
> **Picture:** the newsroom's counter: hand in an article, subscribe to a columnist, pick up today's paper and the next few pages.

```text
POST   /v1/posts                 {text, media_ids, reply_to?}      -> {post_id}        (idempotency key)
DELETE /v1/posts/{id}
POST   /v1/users/{id}/follow  /  DELETE /v1/users/{id}/follow
GET    /v1/feed?mode=ranked|latest&cursor=...&limit=20
       -> {posts: [{id, author{…}, text, media, counts{likes, replies, reposts}, liked_by_me}], next_cursor}
POST   /v1/posts/{id}/like  /  DELETE /v1/posts/{id}/like
GET    /v1/users/{id}/posts?cursor=...                              (user timeline)
```

`next_cursor` is opaque: for the latest-first feed it encodes the last post id seen; for a ranked feed it points into a ranked snapshot (section 13).

## 6. Step 4: the data model
> **In one line:** posts by id in a sharded store, each author's post ids in time order, the social graph in both directions, precomputed feeds as capped lists of ids in memory, and counters kept separately.
>
> **Picture:** an archive of articles, each columnist's index card, a subscriber list both ways, each reader's clipping tray, and a tally board.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Posts | Sharded key-value / wide-column | `post_id → {author_id, text, media, created_at, reply_to, visibility}` | Snowflake ids (time-sortable, Day 12) |
| User timelines | Wide-column | `author_id → [post_id…]` newest first | Pulled for celebrities, rebuilds |
| Social graph | Sharded store, both directions | `followers(user) → [ids]`, `following(user) → [ids]` | Celebrity follower lists are huge: page through them |
| Home feeds | Redis-like cluster | `feed:{user} → list of (post_id, author_id, flags)`, capped at 800 | Only active users; rebuilt on demand |
| Counters | Sharded counters + cache | `post_id → {likes, replies, reposts}` | Hot posts need sharding (section 14) |
| Likes | Wide-column | `(post_id, user_id)` and `(user_id, post_id)` | "Liked by me" and lists |
| Media | Object storage + CDN | `media_id → blob` | Uploaded before the post is created |

## 7. Step 5: the high-level design
> **In one line:** a post is stored, then a fan-out service pushes its id into followers' cached feeds (skipping huge accounts); a feed read takes the cached ids, merges in recent posts from followed celebrities and recommendations, ranks, hydrates from caches and returns a page.
>
> **Picture:** a printing room that slips each new article into subscribers' trays, and a front desk that adds the big columnists' latest pages at pickup.

```text
 Write path:
 client ─► API ─► Post service ─► posts store + author's user timeline
                       │ event "post created"
                       ▼
                 Queue ─► Fan-out workers ─► social graph: followers of author (paged, 4,000 at a time)
                                   └─► for each active follower: LPUSH feed:{f} id ; LTRIM 0..799
                                       (skip if author has > 1M followers: pulled at read time)
 Read path:
 client ─► API ─► Feed service
                   1. ids from feed:{user} (cache; rebuild if missing)
                   2. + recent posts of followed celebrities (their user timelines, cached)
                   3. + recommended candidates (ranked feed only)
                   4. filter (deleted, muted, blocked, already seen) and rank
                   5. hydrate: post cache, user cache, counter cache (batched multi-gets)
                   6. page with a cursor
```

**Why a queue between posting and fan-out?** The author's request returns once the post is stored; fan-out can take seconds (minutes for big accounts) and is retried by workers. Fan-out is idempotent if a post id already in a feed is skipped.

## 8. Deep dive: fan-out on write, on read, or both
> **In one line:** pushing every post into every follower's feed makes reads one cache lookup but costs writes proportional to followers, which explodes for celebrities; pulling at read time costs a lookup per followee on every read; the hybrid pushes ordinary authors and pulls the few huge ones.
>
> **Picture:** slipping each article into every subscriber's tray, vs each reader visiting every columnist's desk each morning, vs trays for most columnists and a quick stop at the three famous ones.

The program models 300 million authors in four groups (ordinary, popular, big, celebrity) with different follower counts and posting rates, and 3 billion feed reads a day.

```java
public class FanoutCost {                                                       // push vs pull vs hybrid, per second
    public static void main(String[] args) {                                    // four groups of authors
        String[] group = {"ordinary", "popular", "big", "celebrity"};           // names
        double[] count = {299_000_000, 990_000, 9_900, 100};                    // authors in each group (300 million in total)
        double[] followers = {150, 5_000, 200_000, 20_000_000};                 // followers per author
        double[] postsPerDay = {0.5, 2, 5, 10};                                 // posts per author per day
        double day = 86_400, reads = 3e9, users = 300e6;                        // seconds, feed reads per day, users
        double pushAll = 0, edges = 0, celebEdges = 0;                          // inserts per day, follow edges
        for (int g = 0; g < 4; g++) {                                           // each group
            double inserts = count[g] * followers[g] * postsPerDay[g];          // feed inserts per day if pushed
            System.out.printf("%-9s push inserts %,15.0f/day%n", group[g], inserts); // per group
            pushAll += inserts; edges += count[g] * followers[g];               // totals
            if (followers[g] > 1_000_000) celebEdges += count[g] * followers[g]; // follows of celebrities
        }                                                                       // end groups
        double celebInserts = 100 * 20_000_000 * 10.0;                          // the celebrity group's share
        double followees = edges / users, celebsFollowed = celebEdges / users;  // per user, on average
        System.out.printf("push everything: %,.0f inserts/s, reads 1 lookup each%n", pushAll / day); // fan-out on write
        System.out.printf("pull everything: 0 inserts, reads %.1f lookups each = %,.0f lookups/s%n", followees, reads * followees / day); // fan-out on read
        System.out.printf("hybrid (pull > 1M followers): %,.0f inserts/s, reads %.2f lookups each = %,.0f lookups/s%n", (pushAll - celebInserts) / day, 1 + celebsFollowed, reads * (1 + celebsFollowed) / day); // both
    }                                                                           // end main
}                                                                               // end class
```

```text
ordinary  push inserts  22,425,000,000/day
popular   push inserts   9,900,000,000/day
big       push inserts   9,900,000,000/day
celebrity push inserts  20,000,000,000/day
push everything: 720,197 inserts/s, reads 1 lookup each
pull everything: 0 inserts, reads 179.3 lookups each = 6,224,537 lookups/s
hybrid (pull > 1M followers): 488,715 inserts/s, reads 7.67 lookups each = 266,204 lookups/s
```

Celebrities are 100 of 300 million authors but would cause almost a third of all pushed inserts (20 billion a day), and each of their posts is 20 million writes. Pulling everything instead turns every feed load into about 180 lookups (6 million per second). The hybrid keeps writes at the push level for everyone else and adds only a few lookups per read, and those lookups hit a tiny, extremely hot set (100 celebrities' recent posts), which sits in every feed server's local cache.

**Choosing the threshold:** not just follower count; also how often the author posts and how many followers are active. A threshold can be soft: an author crossing it keeps being pushed to their most active followers. Twitter described moving more work to read time "for high value users".

**Inactive users:** don't push to feeds of users who haven't opened the app for, say, 30 days; rebuild their feed by pulling when they return (one slow first load).

## 9. Deep dive: how long does a celebrity's post take to arrive?
> **In one line:** a post to tens of millions of followers takes minutes to push even with a big worker fleet, and posts queued behind it wait too, so replies can arrive before the original; pulling celebrity posts at read time or giving big fan-outs their own queue fixes both.
>
> **Picture:** one columnist's article needs 31 million trays filled; the printing room has spare capacity for 240,000 trays a second, and two more famous columnists file articles while it's still working.

The fan-out fleet can insert 1.2 million entries per second at peak and normal traffic already uses 80% of it. Three celebrities post 5 seconds apart, and their fan-outs queue one after another:

```java
public class FanoutLatency {                                                    // fan-out time for huge accounts
    public static void main(String[] args) {                                    // capacity left after normal traffic
        double spare = 1_200_000 * (1 - 0.80);                                  // inserts per second free for big fan-outs
        long[] followers = {31_000_000, 20_000_000, 50_000_000};                // three celebrities
        double[] postedAt = {0, 5, 10};                                         // seconds
        double free = 0;                                                        // when the big-fan-out queue is next idle
        for (int i = 0; i < 3; i++) {                                           // in posting order
            double start = Math.max(postedAt[i], free), took = followers[i] / spare; // waits for the one before it
            free = start + took;                                                // finished at
            System.out.printf("celebrity %d (%,d followers): posted t=%.0f s, fan-out t=%.1f..%.1f s, last follower waits %.1f min%n", i + 1, followers[i], postedAt[i], start, free, (free - postedAt[i]) / 60); // one line
        }                                                                       // end celebrities
        double reply = 20 + 200 / spare;                                        // a reply at t=20 s by an author with 200 followers, on its own queue
        System.out.printf("a reply posted at t=20 s reaches its 200 followers by t=%.3f s; celebrity 1's last followers get the original at t=%.1f s%n", reply, 31_000_000 / spare); // out of order
    }                                                                           // end main
}                                                                               // end class
```

```text
celebrity 1 (31,000,000 followers): posted t=0 s, fan-out t=0.0..129.2 s, last follower waits 2.2 min
celebrity 2 (20,000,000 followers): posted t=5 s, fan-out t=129.2..212.5 s, last follower waits 3.5 min
celebrity 3 (50,000,000 followers): posted t=10 s, fan-out t=212.5..420.8 s, last follower waits 6.8 min
a reply posted at t=20 s reaches its 200 followers by t=20.001 s; celebrity 1's last followers get the original at t=129.2 s
```

This matches what Twitter reported: up to 5 minutes for a tweet to reach 31 million followers, and replies arriving before the original. Fixes:
- **Pull celebrity posts at read time** (the hybrid): they're visible on the next feed load, everywhere at once.
- **Separate queues by fan-out size**, so one 50-million fan-out never delays millions of ordinary posts (the reply above used its own queue; on a shared FIFO queue it would have waited behind all three, until t=420.8 s, almost 7 minutes).
- **Push to active followers first** (those online now), the rest later.
- **Client-side fix for replies:** when a reply's parent isn't in the feed yet, fetch the parent and show it with the reply.

## 10. Deep dive: reading a feed (merge, filter, hydrate)
> **In one line:** a feed read merges the pushed ids from the cache with the recent posts of followed celebrities, newest first, skipping duplicates, deleted posts and blocked authors, then hydrates the page with batched cache reads.
>
> **Picture:** the front desk shuffles today's tray together with the famous columnists' latest pages, removes withdrawn articles and anything from people you blocked, and staples the first few pages.

Asha's cached feed holds pushed ids; she follows two celebrities whose posts are pulled. `star2` crossed the celebrity threshold recently, so its post 115 was pushed before and is also in its timeline. Post 117 has been deleted, and Asha blocked author 9. Posts are ordered by Snowflake id (newer = larger). A priority queue does a **k-way merge** of the three newest-first lists:

```java
import java.util.*;                                                             // lists, maps, priority queue

public class HybridMerge {                                                      // merge pushed and pulled posts into one page
    public static void main(String[] args) {                                    // asha opens the app
        Map<Long, Integer> author = Map.of(120L, 7, 117L, 3, 115L, 200, 111L, 9, 104L, 7, 98L, 3, 119L, 100, 112L, 100, 118L, 200, 101L, 200); // post -> author
        List<String> names = List.of("feed cache", "star1 (100)", "star2 (200)"); // the three sources
        List<long[]> src = List.of(new long[]{120, 117, 115, 111, 104, 98},     // pushed into feed:asha, newest first
                                   new long[]{119, 112},                        // star1's recent posts
                                   new long[]{118, 115, 101});                  // star2's recent posts
        Set<Long> deleted = Set.of(117L); Set<Integer> blocked = Set.of(9);     // filters
        PriorityQueue<int[]> pq = new PriorityQueue<>((x, y) -> Long.compare(src.get(y[0])[y[1]], src.get(x[0])[x[1]])); // largest id first; entry = {source, index}
        for (int s = 0; s < src.size(); s++) pq.add(new int[]{s, 0});           // the head of each list
        List<Long> page = new ArrayList<>(); long last = -1;                    // the page, and the last id popped
        while (!pq.isEmpty() && page.size() < 6) {                              // until the page is full
            int[] top = pq.poll(); long id = src.get(top[0])[top[1]];           // the newest remaining post
            if (top[1] + 1 < src.get(top[0]).length) pq.add(new int[]{top[0], top[1] + 1}); // advance that list
            String what = id == last ? "duplicate, skipped" : deleted.contains(id) ? "deleted, skipped" : blocked.contains(author.get(id)) ? "blocked author, skipped" : "shown"; // the filters
            if (what.equals("shown")) page.add(id);                             // keep it
            System.out.printf("pop %d from %-11s -> %s%n", id, names.get(top[0]), what); // trace
            last = id;                                                          // for duplicate detection
        }                                                                       // end merge
        System.out.println("page " + page + ", next_cursor=" + page.get(page.size() - 1)); // the response
    }                                                                           // end main
}                                                                               // end class
```

```text
pop 120 from feed cache  -> shown
pop 119 from star1 (100) -> shown
pop 118 from star2 (200) -> shown
pop 117 from feed cache  -> deleted, skipped
pop 115 from star2 (200) -> shown
pop 115 from feed cache  -> duplicate, skipped
pop 112 from star1 (100) -> shown
pop 111 from feed cache  -> blocked author, skipped
pop 104 from feed cache  -> shown
page [120, 119, 118, 115, 112, 104], next_cursor=104
```

**Dry run (first five pops):**

| Pop | Queue heads before (feed, star1, star2) | Taken | Decision |
|---|---|---|---|
| 1 | 120, 119, 118 | 120 (feed) | shown |
| 2 | 117, 119, 118 | 119 (star1) | shown |
| 3 | 117, 112, 118 | 118 (star2) | shown |
| 4 | 117, 112, 115 | 117 (feed) | deleted |
| 5 | 115, 112, 115 | 115 (one of them) | shown; the other 115 is next and skipped as a duplicate |

Because every list is newest-first, equal ids come out back to back, so comparing with the last popped id removes duplicates. The next page starts with `before=104`. **Hydration** then fetches the 6 posts, their authors and counters with three batched multi-gets from caches (post cache, user cache, counter cache); a cache miss falls through to the stores. Keep the whole read under budget: cache list read ~1 ms, celebrity timelines from local memory, ranking (section 12) a few tens of ms, hydration a few ms.

## 11. Deep dive: the timeline cache
> **In one line:** each active user's feed is a capped list of small entries in a replicated in-memory cluster; new ids go on the front and the list is trimmed; feeds of inactive users aren't kept, and a missing feed is rebuilt by pulling.
>
> **Picture:** a clipping tray with room for 800 slips: a new slip goes on top and the oldest falls out the bottom; trays of people on long holidays are emptied and refilled when they return.

- **Shape:** Twitter stored the post id, the author id and 4 bytes of flags (retweet, reply…) per entry, in a Redis list capped at 800 entries, replicated 3 times. At 20 bytes an entry that's 16 KB per user: 4.8 TB for 300 million users, 14.4 TB with replicas; keeping only users active in the last month (say 60%) cuts it to about 8.6 TB with replicas.
- **Insert:** `LPUSH feed:{u} entry` then `LTRIM feed:{u} 0 799`, pipelined for thousands of followers at a time (Twitter used batches of 4,000).
- **Scrolling past 800:** older posts come from a pull (merging followees' user timelines), which is slower but rare.
- **Rebuild on miss:** a returning user's feed is built by pulling the latest posts of everyone they follow (about 180 lookups once), then cached; protect against thundering herds with request coalescing.
- **Follow and unfollow:** a new follow can push the followee's latest few posts into the feed immediately; an unfollow filters that author at read time and lets their entries age out (rewriting the list is optional).
- **Losing a cache node:** its feeds are rebuilt on demand from the stores; replicas make that rare.

## 12. Deep dive: ranking
> **In one line:** a ranked feed gathers candidates (followed accounts plus recommendations), predicts for each the probability of several engagements, and sorts by a weighted sum in which negative signals (hide, mute, report) carry large negative weights; the newest post is not always the best one.
>
> **Picture:** an editor who guesses, for each article, how likely you are to read it, reply or complain, and arranges the front page by the total.

Ranking runs as a funnel: **candidate sourcing** (cheap: the pushed feed, celebrities, posts liked by people you follow, topic and similarity-based recommendations; Twitter's in-network source supplied about half of "For You"), a **light ranker** to cut thousands of candidates to hundreds, a **heavy ranker** (a neural network predicting engagement probabilities), then **filters and mixing rules** (no more than two posts in a row from one author, mix in ads, remove seen posts). The program uses seven of the weights Twitter published for its heavy ranker on 5 April 2023, with made-up probabilities for five posts:

```java
import java.util.*;                                                             // lists and comparators

public class Ranker {                                                           // weighted sum of predicted engagement probabilities
    public static void main(String[] args) {                                    // five candidate posts
        String[] kinds = {"like", "repost", "reply", "profile", "click", "negative", "report"}; // predicted engagements
        double[] w = {0.5, 1.0, 13.5, 12.0, 11.0, -74.0, -369.0};               // Twitter's published weights (April 2023)
        String[] name = {"A friend's photo", "B news link", "C rage bait", "D old friend", "E promo spam"}; // candidates
        int[] ageMin = {5, 20, 2, 60, 1};                                       // minutes since posting
        double[][] p = {{.30, .02, .05, .01, .10, .001, .0001},                 // A
                        {.10, .08, .01, .005, .15, .01, .0005},                 // B
                        {.20, .10, .12, .02, .20, .05, .004},                   // C: engaging, but people hide and report it
                        {.25, .01, .08, .03, .12, .002, 0},                     // D: older, but close friends reply
                        {.01, 0, .001, .001, .02, .08, .01}};                   // E: spam
        Integer[] idx = {0, 1, 2, 3, 4}; double[] score = new double[5];        // order and scores
        for (int i = 0; i < 5; i++) {                                           // score each candidate
            for (int k = 0; k < w.length; k++) score[i] += w[k] * p[i][k];      // weighted sum
            System.out.printf("%-17s age %2d min  score %7.4f%n", name[i], ageMin[i], score[i]); // one row
        }                                                                       // end scoring
        Integer[] byTime = idx.clone(); Arrays.sort(byTime, Comparator.comparingInt(i -> ageMin[i])); // newest first
        Arrays.sort(idx, (a, b) -> Double.compare(score[b], score[a]));         // highest score first
        StringJoiner t = new StringJoiner(", "), r = new StringJoiner(", ");    // the two orders
        for (int i : byTime) t.add(name[i].substring(0, 1)); for (int i : idx) r.add(name[i].substring(0, 1)); // first letters
        System.out.println("latest-first: " + t + "   ranked: " + r);           // compare
        System.out.println("weights: " + String.join(" ", kinds));              // reminder of the columns
    }                                                                           // end main
}                                                                               // end class
```

```text
A friend's photo  age  5 min  score  1.9541
B news link       age 20 min  score  1.0505
C rage bait       age  2 min  score -0.9160
D old friend      age 60 min  score  2.7470
E promo spam      age  1 min  score -9.3595
latest-first: E, C, A, B, D   ranked: D, A, B, C, E
weights: like repost reply profile click negative report
```

**Dry run (A, a friend's photo):**

| Engagement | Weight | Probability | Contribution |
|---|---|---|---|
| like | 0.5 | 0.30 | 0.150 |
| repost | 1.0 | 0.02 | 0.020 |
| reply | 13.5 | 0.05 | 0.675 |
| profile click | 12.0 | 0.01 | 0.120 |
| click | 11.0 | 0.10 | 1.100 |
| negative feedback | −74.0 | 0.001 | −0.074 |
| report | −369.0 | 0.0001 | −0.0369 |
| **Total** | | | **1.9541** |

The rage-bait post would top a latest-first feed and win on replies and clicks, but its 5% chance of "show less" and 0.4% chance of a report cost 3.7 + 1.476 points, so it sinks. Twitter's README notes the weights were first set so each engagement contributes about equally on average, then tuned to platform metrics. Practical points:
- **Latency budget:** score only a few hundred candidates with the heavy model (batched on GPUs or CPUs), within tens of milliseconds.
- **Features** come from a feature store: author–viewer relationship, the post's early engagement, the viewer's history, freshness.
- **Freshness and diversity rules** keep the feed from showing yesterday's hit or ten posts by one author.
- **Offer a "Latest" mode** (pure reverse-chronological) for users who want it; it's the cheap path.

## 13. Deep dive: paging a ranked feed
> **In one line:** offset paging breaks when the ranking changes between page loads (duplicates and missed posts), and an id cursor doesn't work because the order isn't by id; store the ranked list for the session and page through that snapshot, announcing newer posts separately.
>
> **Picture:** printing today's edition once and handing out pages from it, instead of reprinting the whole paper between page two and page three.

Page size 3. The first page comes from ranking v1; before the user scrolls, two new posts arrive and p6's score jumps (ranking v2):

```java
import java.util.*;                                                             // lists

public class RankedPaging {                                                     // offset paging vs a ranked snapshot
    public static void main(String[] args) {                                    // the user loads page 1, then page 2
        List<String> v1 = List.of("p9", "p8", "p7", "p6", "p5", "p4", "p3", "p2"); // ranking when page 1 was served
        List<String> v2 = List.of("p11", "p6", "p10", "p9", "p8", "p7", "p5", "p4", "p3", "p2"); // ranking a minute later
        List<String> page1 = v1.subList(0, 3);                                  // what the user saw first
        List<String> offset2 = v2.subList(3, 6);                                // offset paging: ranks 4-6 of the NEW ranking
        List<String> snap2 = v1.subList(3, 6);                                  // snapshot paging: ranks 4-6 of the SAME ranking
        List<String> dup = new ArrayList<>(offset2); dup.retainAll(page1);      // shown twice
        List<String> missed = new ArrayList<>(snap2); missed.removeAll(offset2); // should have come next but didn't
        System.out.println("page 1:                  " + page1);                // first page
        System.out.println("page 2 by offset on v2:  " + offset2 + "  duplicates " + dup + ", missed " + missed); // broken
        System.out.println("page 2 from snapshot v1: " + snap2 + "  (p11, p10 shown as '2 new posts' on refresh)"); // consistent
    }                                                                           // end main
}                                                                               // end class
```

```text
page 1:                  [p9, p8, p7]
page 2 by offset on v2:  [p9, p8, p7]  duplicates [p9, p8, p7], missed [p6, p5, p4]
page 2 from snapshot v1: [p6, p5, p4]  (p11, p10 shown as '2 new posts' on refresh)
```

With offset paging the whole second page repeats the first; p6 is lost for good (it moved above the user's position), and p5 and p4 only slip to a later page. An id cursor (`before=p7`) doesn't help either, because a ranked feed isn't ordered by id.

**How the snapshot works:** when a session opens the feed, the server ranks a few hundred candidates and stores the ordered ids under a session key (`rank:{session}` → 200 ids, about 1.6 KB, TTL 30 minutes). The cursor is `(session, position)`. Pages come from the snapshot; when it runs out, the server ranks the next batch, excluding ids already served. New posts trigger a "new posts" pill; pulling to refresh starts a new snapshot. A **latest-first** feed doesn't need this: `before=<last id>` is stable because ids never change order (Day 8).

## 14. Deep dive: counters for hot posts
> **In one line:** a viral post can get tens of thousands of likes a second, more than one database row can take; split its counter into shards that are summed on read (and cached), or batch increments in memory, and count likes from a deduplicated set so retries never inflate them.
>
> **Picture:** one tally sheet passed around a stadium is hopeless; give each section its own sheet and add them up at half-time.

```java
public class ShardedCounter {                                                   // a viral post: 50,000 likes per second
    public static void main(String[] args) {                                    // one second of likes
        int rate = 50_000, rowLimit = 5_000;                                    // likes per second, safe updates per second on one row
        int shards = (int) Math.ceil(rate / (rowLimit * 0.5));                  // keep each shard at 50% of a row's limit
        System.out.printf("one row: %,d updates/s against a limit of %,d (%.0fx over)%n", rate, rowLimit, (double) rate / rowLimit); // the problem
        long[] c = new long[shards]; long x = 42;                               // per-shard counts, a seeded random generator
        for (int i = 0; i < rate; i++) {                                        // each like picks a random shard
            x = x * 6364136223846793005L + 1442695040888963407L;                // 64-bit linear congruential step
            c[(int) ((x >>> 33) % shards)]++;                                   // increment that shard
        }                                                                       // end likes
        long sum = 0, min = Long.MAX_VALUE, max = 0;                            // totals
        for (long v : c) { sum += v; min = Math.min(min, v); max = Math.max(max, v); } // read = sum of shards
        System.out.printf("%d shards: busiest %,d/s, quietest %,d/s, sum %,d (a read touches %d rows; cache it for 1 s)%n", shards, max, min, sum, shards); // spread
        System.out.printf("batching in 200 API servers, flushing every second: %d writes/s carrying the same %,d likes%n", 200, rate); // alternative
        int retries = 1_500;                                                    // clients that retried a like after a timeout
        System.out.printf("with retries: naive counter %,d, counted from the (user, post) like set %,d%n", rate + retries, rate); // idempotency
    }                                                                           // end main
}                                                                               // end class
```

```text
one row: 50,000 updates/s against a limit of 5,000 (10x over)
20 shards: busiest 2,567/s, quietest 2,409/s, sum 50,000 (a read touches 20 rows; cache it for 1 s)
batching in 200 API servers, flushing every second: 200 writes/s carrying the same 50,000 likes
with retries: naive counter 51,500, counted from the (user, post) like set 50,000
```

- **The truth** is the like set `(post_id, user_id)`: inserting an existing pair does nothing, so retries and double taps can't inflate the count, and "liked by me" is a lookup. The counter is a derived, slightly lagging number.
- **Sharded counters** (pick a random shard on write, sum on read, cache the sum for a second) or **batching** (aggregate in memory per server, flush once a second, as in Day 10's click aggregation) both cut write contention; most posts need neither, so shard only when a post gets hot.
- **Display** rounded counts ("12.4K") from a cache; exact counts don't matter to readers.

## 15. Deep dive: deletes, privacy, failures and regions
> **In one line:** deleted and hidden posts are filtered at read time immediately and cleaned from feeds later; visibility rules are checked when serving, not only when fanning out; and every failure degrades to a staler or less personalised feed instead of an error.
>
> **Picture:** a withdrawn article is blacked out at the front desk the moment it's withdrawn, and the clippings are cleared from trays overnight.

**Deletes and edits:** mark the post deleted (a tombstone) in the post store and cache; every feed read hydrates through the post cache, so the post disappears from all feeds at once. A background job removes its id from feeds (optional, since lists are capped and the filter catches it). Edits update the post record; feeds hold only ids, so they show the new version automatically.

**Privacy and blocks:** a private account's posts fan out only to approved followers; removing a follower stops future pushes, and read-time checks hide earlier entries. Blocks and mutes are checked at read time (section 10), because they can change after fan-out.

**Failures:**

| Failure | Effect | Response |
|---|---|---|
| Feed cache node lost | Some feeds missing | Replicas; rebuild by pulling on demand, with request coalescing |
| Fan-out backlog (big event) | New posts appear late | Separate queues by fan-out size, push to active users first; pull-on-read fills the gap |
| Ranking service slow | Feed latency budget blown | Time out and fall back to the latest-first feed from the cache |
| Social graph service down | Fan-out stalls | Queue holds events; feed reads still work from the cache |
| Counter service down | Counts missing | Show posts without counts (or cached counts) |
| Post store region down | Hydration misses | Serve from replicas; skip posts that can't be hydrated |

**Multi-region:** posts and the social graph replicate to all regions; each user's feed lives in their home region, and fan-out for a follower runs in that follower's region (the post event is replicated to every region, and each region pushes to its own users). Celebrity posts are pulled locally, so they appear everywhere at once.

## 16. Common mistakes
> **In one line:** the usual slips are building feeds with one giant query, pushing celebrity posts to everyone, keeping feeds for inactive users, paging a ranked feed by offset, and counting likes on one hot row.
>
> **Picture:** a newsroom that reprints every subscriber's paper on each request and photocopies the star columnist 20 million times.

1. **Fan-out on read for everyone**: about 180 lookups per feed load (6 million a second).
2. **Fan-out on write for everyone**, including celebrities (a third of all inserts; minutes of delay).
3. **One shared fan-out queue**, so a celebrity post delays everyone's posts.
4. **Precomputing feeds for inactive users.**
5. **Storing whole posts in feeds** instead of ids, so edits, deletes and counts go stale and memory explodes.
6. **Filtering blocks and deletes only at fan-out time**; they must also be checked at read time.
7. **Ranking every candidate with the heavy model** and blowing the latency budget.
8. **Ranking only by engagement**, ignoring negative feedback (rage bait wins).
9. **Offset paging over a changing ranked list** (a whole page of duplicates).
10. **A single counter row for a viral post** (10× over its limit), or counting retries twice.
11. **No fallback** when ranking is slow: serve the latest-first feed instead.
12. **Hydrating posts one by one** instead of batched multi-gets.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call the news feed designed.
>
> **Picture:** the editor's checklist before the presses roll.

- [ ] Requirements: latest-first and/or ranked, recommendations, media, counts, privacy, blocks, deletes, freshness target?
- [ ] Estimates: feed reads and posts per second (peak), fan-out inserts, feed cache memory, post and media storage?
- [ ] API: create/delete post, follow, feed with opaque cursor, likes, user timeline?
- [ ] Data model: posts by id, user timelines, social graph both ways, capped feed lists of ids, like sets, counters?
- [ ] Fan-out: push, pull or hybrid; celebrity threshold; inactive users skipped?
- [ ] Fan-out delays: separate queues by size, active followers first, replies before originals?
- [ ] Read path: merge sources newest-first, dedupe, filter deleted/blocked/muted, batched hydration?
- [ ] Feed cache: entry size, cap (800), replicas, rebuild on miss with coalescing, follow/unfollow handling?
- [ ] Ranking: candidate sources, light and heavy rankers, weighted engagement predictions including negatives, diversity rules, latency budget, fallback?
- [ ] Paging: id cursor for latest-first, ranked snapshot per session for ranked, "new posts" pill?
- [ ] Counters: like set as truth, sharded or batched counters for hot posts, cached display counts?
- [ ] Failures and regions: cache loss, fan-out backlog, ranking timeout, per-region feeds and fan-out?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Fan-out on write or on read?**
Write (push) makes reads one cache lookup and suits ordinary authors; read (pull) avoids write amplification and suits authors with millions of followers. Use a hybrid: push for most, pull for celebrities, merge at read time.

**Q2. How do you handle celebrities?**
Don't push their posts; store them in their user timeline (cached everywhere, it's tiny and hot) and merge into followers' feeds at read time. That removes about a third of all inserts in the note's model and makes their posts visible at once.

**Q3. What's in the feed cache?**
A capped list per active user of small entries: post id, author id, a few flag bits (Twitter: 800 entries in Redis, replicated 3 times). About 16 KB per user, so a few TB for hundreds of millions of users.

**Q4. How does a feed read work?**
Read cached ids, merge in followed celebrities' recent posts and recommendations, dedupe and filter (deleted, blocked, muted, seen), rank, hydrate with batched cache reads, return a page with a cursor.

**Q5. How long does fan-out take for a huge account?**
Minutes: 31 million inserts at 240,000 a second of spare capacity is over 2 minutes, and queued posts wait behind it. Twitter saw up to 5 minutes. Hence pull for celebrities and separate queues.

**Q6. How does ranking work?**
Candidate sourcing, a light ranker, a heavy model predicting engagement probabilities, a weighted sum (Twitter: reply 13.5, report −369, …), then diversity and freshness rules. Score a few hundred candidates in tens of milliseconds; fall back to latest-first on timeout.

**Q7. How do you paginate?**
Latest-first: a `before=<id>` cursor. Ranked: store the session's ranked ids and page through that snapshot; show new posts as a pill on refresh. Offset paging over a changing ranking repeats and loses posts.

**Q8. How do you delete a post everywhere quickly?**
Tombstone it in the post store and cache; feeds hold ids and hydrate through the cache, so it vanishes from every feed immediately; clean the ids out of feeds lazily.

**Q9. How do you count likes on a viral post?**
The like set `(post, user)` is the truth (idempotent); the displayed count comes from sharded counters or batched increments, cached for a second and rounded.

**Q10. What happens when a user follows someone new?**
Push the followee's latest few posts into the feed right away (or merge them at read time for the next load); future posts arrive by normal fan-out.

**Q11. How do you serve users who've been away for months?**
Their feed isn't cached; build it by pulling from the people they follow on their first visit, cache it, and resume pushing while they're active.

**Q12. How do you go multi-region?**
Replicate posts and the graph everywhere, keep each user's feed in their home region, and run fan-out per region for that region's followers; celebrity posts are pulled locally.

## 19. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for feed trouble.

1. **During a final, posts take minutes to appear.** The fan-out queue is backed up behind huge accounts; separate queues by fan-out size, push to active users first, pull celebrities.
2. **A deleted post still shows in some feeds.** Feeds stored whole posts or a stale cache; store ids, tombstone and invalidate the post cache.
3. **Replies show up before the post they reply to.** Big fan-out lag; fetch missing parents on the client and pull celebrity posts.
4. **Feed cache memory keeps growing.** Feeds kept for inactive users or uncapped lists; cap at 800, drop feeds of users inactive for 30 days, rebuild on return.
5. **Users complain the feed is full of outrage.** Engagement-only ranking; add strong negative weights for hides, mutes and reports, and diversity rules.
6. **Scrolling shows the same posts again.** Offset paging over a re-ranked list; use a ranked snapshot per session.
7. **A viral post's like button times out.** One hot counter row; shard or batch the counter, keep the like set as truth.
8. **The ranking service is slow during a launch.** Time out at the budget and serve the latest-first feed from the cache.
9. **A user who blocked someone still sees their posts.** Blocks checked only at fan-out; check at read time too.
10. **Someone with 20 million followers turns their account private.** Stop pushing to non-approved followers and filter at read time; with pull for celebrities, the visibility check at read time does it.
11. **Feeds rebuild slowly after a cache node fails.** Thundering herd on rebuild; request coalescing, replicas, rebuild the most active users first.
12. **The graph service is down for 10 minutes.** Fan-out events queue up; feed reads keep working from caches; the backlog drains afterwards.
13. **Product wants posts from people you don't follow.** Add recommendation candidate sources (posts liked by your network, similar topics) to the ranked feed's funnel.
14. **Engineers want to store whole feeds per user in the database.** Explain the write amplification and staleness; keep ids in a capped cache and posts in one place.

## 20. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `Estimate`, make users open the feed 25 times a day. What's the peak read rate?
2. In `FanoutCost`, also pull the "big" group (200,000 followers). What happens to inserts and lookups?
3. In `FanoutLatency`, double the spare capacity. When does the third celebrity's fan-out finish?
4. In `HybridMerge`, unblock author 9 and make the page 8 long. Trace it.
5. In `Ranker`, set the report weight to 0. Where does the rage-bait post land?
6. In `RankedPaging`, make v2 identical to v1. Does offset paging still go wrong?
7. In `ShardedCounter`, use 10 shards. What's the busiest shard's load?
8. Practice set: `day-13-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole design in a few lines.
>
> **Picture:** the back of a postcard.

- Requirements: post, follow, latest-first and ranked feeds, counts, recommendations; p99 under 300 ms; a few seconds stale is fine.
- Estimates: 34,722 reads/s (104,167 peak), 1,736 posts/s, 347,222 fan-out inserts/s, feed cache 4.8 TB (14.4 TB with replicas).
- Fan-out: hybrid; push for most, pull for celebrities (a third of inserts in the model); skip inactive users.
- Celebrity delay: minutes on a shared queue (Twitter: up to 5); separate queues, pull, active followers first.
- Read path: cached ids + celebrity posts + recommendations → dedupe, filter, rank, batched hydration.
- Cache: capped lists of ids (Twitter: 800 entries of id, author, flags).
- Ranking: funnel; weighted engagement predictions with big negative weights (reply 13.5, report −369).
- Paging: id cursor for latest-first; ranked snapshot per session.
- Counters: like set is the truth; sharded or batched counters for hot posts.
- Deletes and blocks: tombstones and read-time filters; feeds hold ids only.

---

**Next:** [Day 14: design a notification system](day-14-notification-system.md): push, email and SMS at scale, with preferences, deduplication and retries.
