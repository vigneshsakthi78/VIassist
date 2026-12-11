# System Design Day 104: A Product Reviews and Ratings Service, like Amazon, Flipkart, Google Maps or Play Store reviews (store billions of reviews, show every product page a **star average, a count and a 5-bar histogram** in milliseconds, keep those numbers **exactly right** while reviews are written, edited, deleted and hidden by moderators and the events about them arrive late, twice or out of order, and rank products and reviews so that **one 5-star review doesn't beat two thousand 4.6-star ones**)

**Goal:**
- Design the service end to end: a **review store** that is the source of truth (one review per user and product, with a version number), a **change stream** out of it, an **aggregator** that keeps count, sum and histogram per product **incrementally** and **idempotently**, a **cache** in front of the product page with event-driven invalidation, **helpful votes**, **moderation** that hides reviews, and two rankings: products by a **Bayesian average**, reviews by the **Wilson lower bound** of their helpful votes.
- Understand why an edit must remove the old rating before adding the new one, why every event needs a version and why a deleted review must leave a **tombstone**, why "the mean of product averages" is the wrong prior, why sorting by the plain average or the plain helpful ratio puts the wrong things on top, and how stale a cached number may get.
- Know the numbers: about 350 review writes and 1,700 votes a second at peak against 170,000 product pages a second, 2 TB of review text, 36 GB of aggregates (they fit in memory), and what incremental updates, top-k selection and concurrent vote counting cost in Java.
- Ready for: "Design Amazon reviews", "How do you keep a product's average rating correct?", "How do you rank products by rating fairly?", "How do you sort reviews by helpfulness?", "What happens when an event is processed twice?", "How fresh must the star rating be?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real marketplace, database or message broker was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The users, products, reviews and delivery delays in the simulation are generated from seeds.
  - What I say about named products (Amazon, Google Play, Yelp, Kafka, Debezium, DynamoDB Streams) is as I know it from public documentation and talks; Amazon's own star rating, for example, is said to use a machine-learned weighting rather than a plain average, which I can't check. Check current documentation before quoting details.
- `ReviewEstimates` and `ReviewSim` print the same output every run: the same md5 on 6 runs (`b2ea513c` and `bd7c952b`), and the pasted outputs are a 7th run.
- `ReviewBench` times incremental updates, top-k selection and vote counting (best of 5 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`ReviewSim`), with its checks:** 4 seeded worlds of 300 products and 2,000 users over 20,000 ticks. Each tick has 3 changes to the review database: write or edit a review (55%), delete or restore one (10%), a moderator hides or unhides one (1%, or 5% in one world), or a helpful / not-helpful vote or taking a vote back. Popular products (low ids) get more reviews and better ratings. Every change is published as an event that reaches the aggregator after a random delay, and some events are delivered again much later (2% to 30% of them, up to 1,500 ticks late). Product pages read aggregates through a cache with a 300-tick TTL, invalidated by events that themselves take up to 5 ticks. One world sends half of all reviews to one hot product. After the writes stop, 2,000 ticks let every event arrive.
  - **The checks compare with a recomputation from the final database:** every product's count, sum, histogram and average; every review's helpful counts; the top 10 products by Bayesian average (m = 20, C = the mean of all visible ratings); the top 3 reviews of every product by Wilson lower bound; and no page read returning a cached aggregate staler than the 5-tick invalidation lag.
  - **An independent check:** `xcheck.py` reads the final review table, the votes, the aggregator's state, both rankings and every stale read from a dump mode of the same program and recomputes everything in Python (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - **My first correct run failed its own check** ("helpful counts wrong" in all 4 worlds): I keyed votes by `review * 31 + voter`, and with 2,000 possible voters different (review, voter) pairs collided, in the database model and in the aggregator alike. That was my test harness's bug, not a design point; votes now use a proper (review, voter) key.
  - **`GLOBAL_MEAN_OF_AVERAGES` was caught 0 times at first**, and `UNVOTE_NOT_REMOVED` only once or twice per world: ratings were uniform on every product, so the mean of product averages and the mean of all ratings were both about 3.0, and voters were drawn from 2,000 people, so almost nobody ever changed a vote. I made ratings depend on the product (popular products are better, as on real sites, so the two means differ) and drew voters from a pool of 50 per review. Both bugs are now caught in all 4 worlds.
  - `ReviewBench`'s incremental timing first included building the state; it now times only the edits.

## 1. The problem
> **In one line:** let people rate and review products, and show everyone else trustworthy numbers: a star average, a count, a histogram and the most useful reviews first, on every product page, instantly.
>
> **Picture:** a restaurant's guest book that a million diners write in, cross out and rewrite, with a scoreboard on the door that must always add up.

On a marketplace, reviews drive sales. Each product page shows:
1. **The summary:** 4.3 ★ from 12,481 ratings, with a bar per star.
2. **The best reviews first:** sorted by how many people found them helpful.
3. **Search and category pages** sorted or filtered by rating ("4 stars and up").

And behind it:
- **Writes:** a user writes one review per product, can edit it, delete it; moderators hide spam or abusive ones (and restore them on appeal).
- **Votes:** "Was this review helpful? Yes / No", which a user can change or take back.

**What makes it harder than it looks:** the summary is read 500 times for every write, so it must be precomputed, but it must also equal what you'd get by counting the visible reviews right now. Every edit, delete and hide changes it, and those changes reach the summary through a pipeline that delivers events late, twice and out of order.

## 2. Key definitions
> **In one line:** the review store is the truth, the aggregate is a derived summary, and versions and tombstones make the derivation safe.

| Term | Meaning |
|---|---|
| **Review** | One per (user, product): rating 1–5, title, text, status (visible, deleted, hidden), version |
| **Aggregate** | Per product: count, sum and a 5-bucket histogram of visible ratings; the average is sum / count |
| **Version** | A number that increases on every change to a review (or vote); the aggregator applies an event only if it's newer than what it has |
| **Tombstone** | A record that a review was deleted, kept (with its version) so that an older event arriving later can't bring the review back |
| **Change data capture (CDC)** | Turning every committed database change into an event (Day 59), e.g. Debezium reading the database log, or DynamoDB Streams |
| **At-least-once delivery** | Every event arrives, maybe more than once; the consumer must be idempotent |
| **Bayesian average** | `(m × C + sum) / (m + count)`: the product's average pulled towards the global mean C as if it had m extra ratings at C |
| **Wilson lower bound** | A conservative estimate of the true helpful fraction from `up` of `n` votes: high only when both the ratio and the number of votes are high |
| **Cache invalidation** | Deleting a cached value when its source changes, so the next read fetches the new one |
| **Staleness** | How long a reader can see an old value after the truth changed |

## 3. Step 1: requirements
> **In one line:** write, edit, delete, hide and vote; read summaries and sorted reviews fast; and keep every number equal to a recount.

**Functional:**
- Users create, edit and delete their review of a product (one per product, only for verified purchases if the business wants).
- Users vote a review helpful or not, change or remove their vote.
- Moderators hide and restore reviews; hidden reviews don't count anywhere.
- Product pages show the summary and the reviews sorted by helpfulness (and by newest, by rating).
- Category and search pages sort and filter products by rating.

**Non-functional:**
- **Correct:** the summary equals a recount of visible reviews once the pipeline catches up; no double counting, no resurrected deletes.
- **Fresh enough:** a user sees their own review at once (read from the review store); everyone else's summary within seconds.
- **Fast reads:** product page summary in a few milliseconds at 170,000 pages a second.
- **Scale:** 500 million products, 2 billion reviews, hot products with millions of ratings.
- **Trustworthy:** resistant to spam and to small-sample tricks (one 5-star review shouldn't top a category).

## 4. Step 2: estimates
> **In one line:** writes are small (hundreds a second), reads are huge (170,000 pages a second), and the aggregates are small enough (36 GB) to keep in memory, so the design is "precompute, cache, update incrementally".
>
> **Picture:** a scoreboard read by the whole stadium and updated by a few scorers.

```java
// ReviewEstimates: back-of-the-envelope numbers for a reviews and ratings service at a large marketplace.
// Every input is an assumption, printed next to what follows from it.
public class ReviewEstimates {
    static void line(String what, String value) { System.out.printf("  %-68s %s%n", what, value); }
    public static void main(String[] args) {
        long products = 500_000_000L, reviews = 2_000_000_000L; int reviewBytes = 1_000;
        long newPerDay = 10_000_000L, votesPerDay = 50_000_000L, pageViewsPerDay = 5_000_000_000L; double peak = 3.0;
        System.out.println("== assumptions ==");
        line("products / reviews stored", String.format("%,d / %,d", products, reviews));
        line("average review (text, title, metadata)", reviewBytes + " bytes");
        line("new or edited reviews / helpful votes / product page views per day", String.format("%,d / %,d / %,d", newPerDay, votesPerDay, pageViewsPerDay));
        line("peak / average", String.format("%.0fx", peak));
        System.out.println("== writes ==");
        double w = newPerDay / 86_400.0, v = votesPerDay / 86_400.0;
        line("reviews written per second (average, peak)", String.format("%,.0f, %,.0f", w, w * peak));
        line("helpful votes per second (average, peak)", String.format("%,.0f, %,.0f", v, v * peak));
        line("moderation: ML spam score at 50 ms CPU per review, peak", String.format("%.0f cores", w * peak * 0.050));
        System.out.println("== reads ==");
        double pv = pageViewsPerDay / 86_400.0;
        line("product pages per second (average, peak)", String.format("%,.0f, %,.0f", pv, pv * peak));
        line("each page: 1 aggregate + the first page of reviews; with a 95% cache hit rate", String.format("%,.0f aggregate reads/s reach the store at peak", pv * peak * 0.05));
        System.out.println("== storage ==");
        double text = reviews * (double) reviewBytes;
        line("review text", String.format("%.1f TB (x3 replicas %.1f TB)", text / 1e12, 3 * text / 1e12));
        int aggBytes = 8 + 8 + 8 + 5 * 8 + 8;   // id, count, sum, histogram, version
        line("aggregate per product: id, count, sum, 5-bucket histogram, version", aggBytes + " bytes");
        line("all aggregates", String.format("%.0f GB: fits in memory on a few cache nodes", products * (double) aggBytes / 1e9));
        long votesStored = 20_000_000_000L;
        line("votes stored (one row per voter and review, 24 bytes)", String.format("%,d -> %.0f GB", votesStored, votesStored * 24.0 / 1e9));
        System.out.println("== why incremental aggregates ==");
        long bigProduct = 1_000_000;
        line("recompute a product with 1 M reviews on every write", String.format("reads %,d rows; at 2 writes/s that is %,d rows/s for one product", bigProduct, 2 * bigProduct));
        line("incremental: remove the old rating, add the new one", "2 counter updates per write, whatever the product size");
        System.out.println("== events ==");
        line("review + vote events per second at peak (x1.05 for redeliveries)", String.format("%,.0f", (w + v) * peak * 1.05));
        line("partitions at 1,000 events/s per consumer, keyed by product", String.format("%.0f, and more for headroom", Math.ceil((w + v) * peak * 1.05 / 1000)));
    }
}
```

Real output (JDK 21):

```text
== assumptions ==
  products / reviews stored                                            500,000,000 / 2,000,000,000
  average review (text, title, metadata)                               1000 bytes
  new or edited reviews / helpful votes / product page views per day   10,000,000 / 50,000,000 / 5,000,000,000
  peak / average                                                       3x
== writes ==
  reviews written per second (average, peak)                           116, 347
  helpful votes per second (average, peak)                             579, 1,736
  moderation: ML spam score at 50 ms CPU per review, peak              17 cores
== reads ==
  product pages per second (average, peak)                             57,870, 173,611
  each page: 1 aggregate + the first page of reviews; with a 95% cache hit rate 8,681 aggregate reads/s reach the store at peak
== storage ==
  review text                                                          2.0 TB (x3 replicas 6.0 TB)
  aggregate per product: id, count, sum, 5-bucket histogram, version   72 bytes
  all aggregates                                                       36 GB: fits in memory on a few cache nodes
  votes stored (one row per voter and review, 24 bytes)                20,000,000,000 -> 480 GB
== why incremental aggregates ==
  recompute a product with 1 M reviews on every write                  reads 1,000,000 rows; at 2 writes/s that is 2,000,000 rows/s for one product
  incremental: remove the old rating, add the new one                  2 counter updates per write, whatever the product size
== events ==
  review + vote events per second at peak (x1.05 for redeliveries)     2,188
  partitions at 1,000 events/s per consumer, keyed by product          3, and more for headroom
```

**What follows from these numbers:**
- **Read/write ratio about 500:1:** compute the summary on writes, not on reads.
- **Recomputing is impossible for big products:** a product with a million reviews would re-read a million rows for every new review. Incremental updates cost two counter changes whatever the size.
- **Aggregates fit in memory** (72 bytes × 500 million = 36 GB): a replicated key-value store or cache cluster holds all of them.
- **The event volume is small** (about 2,200 a second at peak), so a handful of partitions suffices; partition by product so one product's events go to one consumer in order.

## 5. Step 3: the API
```text
PUT    /products/{productId}/reviews/me          {rating, title, text}       -> 200 {reviewId, version}
DELETE /products/{productId}/reviews/me                                      -> 204
PUT    /reviews/{reviewId}/votes/me               {value: +1 | -1 | 0}        -> 200
POST   /admin/reviews/{reviewId}/visibility       {hidden: true|false, reason} -> 200
GET    /products/{productId}/rating-summary                                  -> {average, count, histogram[5], version}
GET    /products/{productId}/reviews?sort=helpful|newest|rating&cursor=...   -> {reviews[], nextCursor}
GET    /search?q=...&minRating=4&sort=rating                                  -> products ranked by Bayesian average
```
- **`PUT .../reviews/me`** is an upsert: one review per user and product, so a retry can't create two.
- **Votes are `PUT` with a value**, not "increment": resending it is harmless, and 0 takes the vote back.
- **The summary carries a version** so clients and caches can tell which is newer.

## 6. Step 4: the data model
```text
reviews        (product_id, user_id) PK, review_id, rating, title, text, status (visible|deleted|hidden), version, created_at, updated_at
               index: (product_id, helpful_score desc), (product_id, created_at desc), (user_id)
review_votes   (review_id, voter_id) PK, value (+1|-1|0), version
product_rating product_id PK, count, sum, hist_1..hist_5, version          -- the aggregate
review_help    review_id PK, up, total, wilson                            -- helpful counts
applied        (product_id, user_id) PK, applied_version, counted_rating   -- the aggregator's memory: what each review contributes now
```
- **Partition reviews by product id** so a product's reviews and its aggregate live together and its events stay in order.
- **Deleting is a status change, not a row delete:** the row (with its version) is the tombstone.
- **`applied`** is what makes the aggregator idempotent: it remembers which version of each review it has counted and with what rating. In a database it lives next to the aggregate and is updated in the same transaction.

## 7. Step 5: the high-level design
```text
 clients ──► API ──► review service ──► review store (truth, versioned rows)
                          │                    │ change data capture (log-based)
                          │                    ▼
                          │             event stream (partitioned by product, at least once)
                          │                    │
                          │        ┌───────────┼──────────────┬──────────────────┐
                          │        ▼           ▼              ▼                  ▼
                          │   aggregator   vote counter   search indexer    moderation (ML + humans)
                          │        │           │              │                  │ hide / restore
                          │        ▼           ▼              ▼                  └──► review service
                          │   product_rating  review_help   search index (rating as a field)
                          │        │ invalidate
                          ▼        ▼
 product page ──► summary cache ──► product_rating;  reviews list ──► review store (sorted by helpful score)
```
**One edit, step by step:**
1. The user changes a review from 5 to 2 stars. The review service updates the row (version 3 → 4) in the review store.
2. CDC publishes `{product, user, version 4, rating 2, visible}` to the product's partition.
3. The aggregator reads `applied` for (product, user): version 3, counted 5. Version 4 is newer, so in one transaction: count stays, sum −5 +2, hist[5] −1, hist[2] +1, `applied` = (4, 2), aggregate version +1.
4. It publishes an invalidation for the product's summary; the cache drops it; the next page view reloads it.
5. If the same event arrives again (a redelivery after a consumer restart), `applied` already says version 4: ignored.

## 8. Deep dive: idempotent aggregates: versions, tombstones and edits
> **In one line:** every event carries the review's version; the aggregator keeps, per review, the version and the rating it has counted, and turns each newer event into "take out the old contribution, add the new one".
>
> **Picture:** a ledger where each line says "replace entry 4,711 (version 7) with ..."; you only replace if your entry is older, and crossing out leaves the line number.

**The four rules, each guarding against a planted bug:**
1. **Ignore events not newer than what you applied** (`NO_VERSION_CHECK`): duplicates are normal with at-least-once delivery (in the "dups" world, 17,875 redeliveries were ignored). Without the check, product counts drifted on 7 to 54 products per world.
2. **An edit replaces, it doesn't add** (`EDIT_ADDS_NOT_REPLACES`): subtract the old rating's contribution before adding the new one. Without it every product's count and sum were wrong (300 of 300).
3. **Deleting keeps a tombstone** (`DELETE_DROPS_TOMBSTONE`): if the aggregator forgets a deleted review, an older event for it (late or redelivered) looks new and brings it back. That resurrected reviews on 3 to 56 products per world, the most in the "late" world, where redeliveries come up to 1,500 ticks later.
4. **Status decides counting, not existence** (`HIDDEN_STILL_COUNTED`): hidden and deleted reviews contribute nothing; restoring adds them back. Counting hidden reviews broke 204 to 293 products per world.

**Ordering helps but isn't enough:** partitioning by product keeps one product's events in order on the stream, but redeliveries after a consumer crash, replays, and backfills still bring old events back. The version check makes order irrelevant for correctness.

**Votes follow the same pattern** with `(review, voter)` as the key: the event is "voter V's vote is now +1/−1/0 at version k"; the counter subtracts the old value and adds the new. Taking a vote back must subtract (`UNVOTE_NOT_REMOVED` left 54 to 63 reviews per world with wrong counts).

**The averages:** show `sum / count` as a double (`AVG_INTEGER_DIVISION`, with integer division, made 4.6 show as 4.0 on 284 to 298 products per world), rounded only for display.

## 9. The simulation: reviews, edits, deletes, hides and votes through a late, duplicating pipeline
> **In one line:** 4 worlds of 300 products and 2,000 users, 60,000 changes each, delivered late and twice; at the end every number must equal a recount, and every planted bug must break one.
>
> **Picture:** the guest book and the scoreboard, with a mischievous messenger who sometimes delivers notes twice or a week late.

```java
import java.util.*;

// ReviewSim: reviews and ratings for products. The review database is the truth; every change is published as an event that
// reaches the aggregator at least once, late and out of order. The aggregator keeps per-product counts, sums and a histogram,
// helpful-vote counts per review, and the product page reads aggregates through a cache. Everything is checked against a
// recomputation from the truth.
public class ReviewSim {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final int TTL = 300, INVALIDATION_LAG = 5, M_PRIOR = 20, TOP = 10, TOP_REVIEWS = 3;
    static final double Z = 1.96;

    // ---- the truth: the review database ----
    static final class Review { final int user, product; int rating, version; boolean deleted, hidden; Review(int u, int p) { user = u; product = p; } }
    static long key(int user, int product) { return (long) user << 32 | product; }
    // ---- events ----
    record VKey(long review, int voter) {}
    record Ev(long at, long seq, boolean vote, long key, int version, int rating, boolean deleted, boolean hidden, int voter, int value) {}

    // ---- the aggregator ----
    static final class Agg { long count, sum; final long[] hist = new long[6]; }
    static final class Applied { int version, rating; boolean counted, tomb; }
    static final class VoteApplied { int version, value; }
    static final class Aggregator {
        final Map<Long, Applied> reviews = new HashMap<>(); final Map<VKey, VoteApplied> votes = new HashMap<>();
        final Map<Integer, Agg> products = new TreeMap<>(); final Map<Long, int[]> helpful = new HashMap<>();   // review -> {up, total}
        long duplicates, stale, applied;
        // returns the product whose aggregate changed, or -1
        int apply(Ev e) {
            if (e.vote()) return applyVote(e);
            Applied a = reviews.get(e.key());
            if (a != null && e.version() <= a.version && !bug("NO_VERSION_CHECK")) { if (e.version() == a.version) duplicates++; else stale++; return -1; }
            int product = (int) e.key(); Agg g = products.computeIfAbsent(product, k -> new Agg());
            if (a == null) { a = new Applied(); reviews.put(e.key(), a); }
            if (a.counted && !bug("EDIT_ADDS_NOT_REPLACES")) { g.count--; g.sum -= a.rating; g.hist[a.rating]--; }   // take out the old contribution
            boolean count = !e.deleted() && (!e.hidden() || bug("HIDDEN_STILL_COUNTED"));
            if (count) { g.count++; g.sum += e.rating(); g.hist[e.rating()]++; }
            a.version = e.version(); a.rating = e.rating(); a.counted = count; a.tomb = e.deleted(); applied++;
            if (e.deleted() && bug("DELETE_DROPS_TOMBSTONE")) reviews.remove(e.key());   // forgets that the review was deleted
            return product;
        }
        int applyVote(Ev e) {
            VKey vk = new VKey(e.key(), e.voter());
            VoteApplied v = votes.get(vk);
            if (v != null && e.version() <= v.version && !bug("NO_VERSION_CHECK")) { if (e.version() == v.version) duplicates++; else stale++; return -1; }
            if (v == null) { v = new VoteApplied(); votes.put(vk, v); }
            int[] h = helpful.computeIfAbsent(e.key(), k -> new int[2]);
            if (v.value != 0 && !(bug("UNVOTE_NOT_REMOVED") && e.value() == 0)) { if (v.value > 0) h[0]--; h[1]--; }
            if (e.value() != 0) { if (e.value() > 0) h[0]++; h[1]++; }
            if (!(bug("UNVOTE_NOT_REMOVED") && e.value() == 0)) v.value = e.value();
            v.version = e.version(); applied++;
            return -1;
        }
        double average(int p) { Agg g = products.get(p); if (g == null || g.count == 0) return 0; return bug("AVG_INTEGER_DIVISION") ? (double) (g.sum / g.count) : (double) g.sum / g.count; }
    }

    // ---- rankings, by definition ----
    static double wilson(int up, int n) {
        if (n == 0) return 0;
        double p = (double) up / n, z2 = Z * Z;
        return (p + z2 / (2 * n) - Z * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n))) / (1 + z2 / n);
    }
    static List<Integer> topProducts(Map<Integer, long[]> stats, double globalMean, boolean plain) {   // stats: product -> {count, sum}
        List<Integer> ids = new ArrayList<>(); for (var e : stats.entrySet()) if (e.getValue()[0] > 0) ids.add(e.getKey());
        Map<Integer, Double> score = new HashMap<>();
        for (int p : ids) { long[] s = stats.get(p); score.put(p, plain ? (double) s[1] / s[0] : (M_PRIOR * globalMean + s[1]) / (M_PRIOR + s[0])); }
        ids.sort((a, b) -> { int c = Double.compare(score.get(b), score.get(a)); return c != 0 ? c : Integer.compare(a, b); });
        return ids.subList(0, Math.min(TOP, ids.size()));
    }
    static List<Long> topReviews(List<Long> reviewKeys, Map<Long, int[]> helpful, boolean ratio) {
        List<Long> ks = new ArrayList<>(reviewKeys); Map<Long, Double> sc = new HashMap<>();
        for (long k : ks) { int[] h = helpful.getOrDefault(k, new int[2]); sc.put(k, ratio ? (h[1] == 0 ? 0 : (double) h[0] / h[1]) : wilson(h[0], h[1])); }
        ks.sort((a, b) -> { int c = Double.compare(sc.get(b), sc.get(a)); return c != 0 ? c : Long.compare(a, b); });
        return ks.subList(0, Math.min(TOP_REVIEWS, ks.size()));
    }

    static final class World { final String name; final long seed; final double dup, hot, moderation; final int maxDelay, redeliverDelay;
        World(String n, long s, double dup, int maxDelay, int redeliverDelay, double hot, double moderation) { name = n; seed = s; this.dup = dup; this.maxDelay = maxDelay; this.redeliverDelay = redeliverDelay; this.hot = hot; this.moderation = moderation; } }
    static final World[] WORLDS = {
        new World("calm", 10401, 0.02, 20, 100, 0.0, 0.01),
        new World("dups", 10402, 0.30, 20, 100, 0.0, 0.01),
        new World("late", 10403, 0.05, 200, 1500, 0.0, 0.01),
        new World("hot ", 10404, 0.05, 20, 300, 0.5, 0.05)};
    static final int PRODUCTS = 300, USERS = 2000, TICKS = 20_000, SETTLE = 2_000;

    static final class Result { List<String> violations = new ArrayList<>(); String line; }
    static Result run(World w, boolean dump) {
        Random r = new Random(w.seed); Result res = new Result();
        Map<Long, Review> db = new TreeMap<>(); Map<VKey, int[]> voteDb = new TreeMap<>(Comparator.comparingLong(VKey::review).thenComparingInt(VKey::voter));   // (review, voter) -> {value, version}
        List<Long> reviewKeys = new ArrayList<>();
        PriorityQueue<Ev> q = new PriorityQueue<>(Comparator.comparingLong(Ev::at).thenComparingLong(Ev::seq)); long seq = 0;
        Aggregator agg = new Aggregator();
        Map<Integer, long[]> cache = new HashMap<>();          // product -> {count, sum, cachedAt}
        Map<Integer, Long> changedSince = new HashMap<>();     // product -> first aggregate change after its cache fill
        PriorityQueue<long[]> invalidations = new PriorityQueue<>(Comparator.comparingLong((long[] x) -> x[0]).thenComparingLong(x -> x[1]));
        long reads = 0, staleReads = 0, maxStale = 0, events = 0, dupsSent = 0; int differAtEnd = 0;
        StringBuilder dumpReads = dump ? new StringBuilder() : null;
        for (long t = 0; t < TICKS + SETTLE; t++) {
            boolean active = t < TICKS;
            if (active) for (int k = 0; k < 3; k++) {                     // users and moderators change the database
                double x = r.nextDouble();
                if (x < 0.55 || reviewKeys.isEmpty()) {                   // write or edit a review
                    double pick = r.nextDouble();                          // popular products (low ids) get more reviews, and better ones
                    int u = r.nextInt(USERS), p = r.nextDouble() < w.hot ? 0 : (int) (PRODUCTS * pick * pick); long kk = key(u, p);
                    Review rv = db.get(kk); if (rv == null) { rv = new Review(u, p); db.put(kk, rv); reviewKeys.add(kk); }
                    double quality = 4.6 - 2.4 * p / PRODUCTS;
                    rv.rating = (int) Math.max(1, Math.min(5, Math.round(quality + r.nextGaussian()))); rv.deleted = false; rv.version++;
                    seq = publish(q, r, w, t, seq, rv, kk); events++;
                } else if (x < 0.65 || x >= 0.65 && x < 0.65 + w.moderation) {   // delete, or a moderator hides / unhides
                    long kk = reviewKeys.get(r.nextInt(reviewKeys.size())); Review rv = db.get(kk);
                    if (x < 0.65) rv.deleted = !rv.deleted; else rv.hidden = !rv.hidden;
                    rv.version++; seq = publish(q, r, w, t, seq, rv, kk); events++;
                } else {                                                  // a helpful / not helpful vote, or taking it back
                    long kk = reviewKeys.get(r.nextInt(reviewKeys.size())); int voter = r.nextInt(50);   // a small pool, so people change their votes
                    int[] v = voteDb.computeIfAbsent(new VKey(kk, voter), z -> new int[2]);
                    v[0] = r.nextInt(3) - 1; v[1]++;
                    Ev e = new Ev(t + r.nextInt(w.maxDelay + 1), seq++, true, kk, v[1], 0, false, false, voter, v[0]); q.add(e); events++;
                    if (r.nextDouble() < w.dup) { q.add(new Ev(t + r.nextInt(w.redeliverDelay + 1), seq++, true, kk, v[1], 0, false, false, voter, v[0])); }
                }
            }
            while (!q.isEmpty() && q.peek().at() <= t) {               // the aggregator consumes what has arrived
                int p = agg.apply(q.poll());
                if (p >= 0) {
                    changedSince.putIfAbsent(p, t);
                    if (!bug("NO_CACHE_INVALIDATION")) invalidations.add(new long[]{t + r.nextInt(INVALIDATION_LAG + 1), p});
                }
            }
            while (!invalidations.isEmpty() && invalidations.peek()[0] <= t) cache.remove((int) invalidations.poll()[1]);
            for (int k = 0; k < 5; k++) {                                // product pages read through the cache
                int p = r.nextDouble() < 0.3 ? r.nextInt(10) : r.nextInt(PRODUCTS); reads++;
                long[] c = cache.get(p); Agg g = agg.products.get(p); long cc = g == null ? 0 : g.count, cs = g == null ? 0 : g.sum;
                if (c == null || t - c[2] >= TTL) { cache.put(p, new long[]{cc, cs, t}); changedSince.remove(p); continue; }
                if (c[0] != cc || c[1] != cs) {
                    long stale = t - changedSince.get(p); staleReads++; maxStale = Math.max(maxStale, stale);
                    if (dump) dumpReads.append("S ").append(stale).append('\n');
                }
            }
            if (t == TICKS - 1) { long[][] T = truthAll(db); for (int p = 0; p < PRODUCTS; p++) if (!Arrays.equals(T[p], aggOf(agg, p))) differAtEnd++; }
        }
        // ---- checks against a recomputation from the truth ----
        int aggWrong = 0, histWrong = 0, avgWrong = 0;
        Map<Integer, long[]> truthStats = new TreeMap<>(), aggStats = new TreeMap<>(); long allCount = 0, allSum = 0;
        long[][] T = truthAll(db);
        for (int p = 0; p < PRODUCTS; p++) {
            long[] tr = T[p], ag = aggOf(agg, p);
            if (tr[0] != ag[0] || tr[1] != ag[1]) aggWrong++;
            for (int s = 1; s <= 5; s++) if (tr[1 + s] != ag[1 + s]) { histWrong++; break; }
            double avg = tr[0] == 0 ? 0 : (double) tr[1] / tr[0]; if (avg != agg.average(p)) avgWrong++;
            truthStats.put(p, new long[]{tr[0], tr[1]}); aggStats.put(p, new long[]{ag[0], ag[1]}); allCount += tr[0]; allSum += tr[1];
        }
        int helpWrong = 0;
        Map<Long, int[]> helpTruth = new HashMap<>();
        for (var e : voteDb.entrySet()) { long rk = e.getKey().review(); int[] h = helpTruth.computeIfAbsent(rk, z -> new int[2]); int v = e.getValue()[0]; if (v != 0) { h[1]++; if (v > 0) h[0]++; } }
        for (long rk : reviewKeys) if (!Arrays.equals(helpTruth.getOrDefault(rk, new int[2]), agg.helpful.getOrDefault(rk, new int[2]))) helpWrong++;
        double globalTruth = allCount == 0 ? 0 : (double) allSum / allCount;
        double globalAgg;
        if (bug("GLOBAL_MEAN_OF_AVERAGES")) { double s = 0; int n = 0; for (int p = 0; p < PRODUCTS; p++) if (aggStats.get(p)[0] > 0) { s += agg.average(p); n++; } globalAgg = s / n; }
        else { long c = 0, s = 0; for (long[] x : aggStats.values()) { c += x[0]; s += x[1]; } globalAgg = (double) s / c; }
        List<Integer> topTruth = topProducts(truthStats, globalTruth, false), topAgg = topProducts(aggStats, globalAgg, bug("PLAIN_AVERAGE_RANKING"));
        Map<Integer, List<Long>> visibleByProduct = new TreeMap<>();
        for (var e : db.entrySet()) { Review rv = e.getValue(); if (!rv.deleted && !rv.hidden) visibleByProduct.computeIfAbsent(rv.product, z -> new ArrayList<>()).add(e.getKey()); }
        int topRevWrong = 0;
        for (var e : visibleByProduct.entrySet()) if (!topReviews(e.getValue(), helpTruth, false).equals(topReviews(e.getValue(), agg.helpful, bug("RATIO_NOT_WILSON")))) topRevWrong++;
        if (aggWrong > 0) res.violations.add("product count/sum wrong " + aggWrong);
        if (histWrong > 0) res.violations.add("histogram wrong " + histWrong);
        if (avgWrong > 0) res.violations.add("average wrong " + avgWrong);
        if (helpWrong > 0) res.violations.add("helpful counts wrong " + helpWrong);
        if (!topTruth.equals(topAgg)) res.violations.add("top 10 differs");
        if (topRevWrong > 0) res.violations.add("top 3 reviews differ " + topRevWrong);
        if (maxStale > INVALIDATION_LAG) res.violations.add("stale read " + maxStale + " ticks (limit " + INVALIDATION_LAG + ")");
        long visible = db.values().stream().filter(v -> !v.deleted && !v.hidden).count(), hidden = db.values().stream().filter(v -> v.hidden && !v.deleted).count();
        res.line = String.format("%s: %,d reviews (%,d visible, %,d hidden), %,d events (%,d applied, %,d duplicates and %,d stale ignored); products differing from the truth when writes stopped %d, after settling %d; reads %,d (stale %,d, oldest %d ticks); top 10 %s",
            w.name, db.size(), visible, hidden, events, agg.applied, agg.duplicates, agg.stale, differAtEnd, aggWrong, reads, staleReads, maxStale, topAgg.subList(0, Math.min(5, topAgg.size())) + "...");
        if (dump) {
            StringBuilder sb = new StringBuilder("W " + w.name.trim() + "\n");
            for (Review rv : db.values()) sb.append("R ").append(rv.user).append(' ').append(rv.product).append(' ').append(rv.rating).append(' ').append(rv.deleted ? 1 : 0).append(' ').append(rv.hidden ? 1 : 0).append('\n');
            for (var e : voteDb.entrySet()) sb.append("V ").append(e.getKey().review()).append(' ').append(e.getKey().voter()).append(' ').append(e.getValue()[0]).append('\n');
            for (int p = 0; p < PRODUCTS; p++) { long[] ag = aggOf(agg, p); sb.append("A ").append(p); for (long x : ag) sb.append(' ').append(x); sb.append(' ').append(Double.toString(agg.average(p))).append('\n'); }
            for (var e : agg.helpful.entrySet()) sb.append("H ").append(e.getKey()).append(' ').append(e.getValue()[0]).append(' ').append(e.getValue()[1]).append('\n');
            sb.append("T"); for (int p : topAgg) sb.append(' ').append(p); sb.append('\n');
            for (var e : visibleByProduct.entrySet()) { sb.append("P ").append(e.getKey()); for (long k : topReviews(e.getValue(), agg.helpful, bug("RATIO_NOT_WILSON"))) sb.append(' ').append(k); sb.append('\n'); }
            sb.append(dumpReads).append("N ").append(reads).append('\n');
            System.out.print(sb);
        }
        return res;
    }
    static long publish(PriorityQueue<Ev> q, Random r, World w, long t, long seq, Review rv, long kk) {
        q.add(new Ev(t + r.nextInt(w.maxDelay + 1), seq++, false, kk, rv.version, rv.rating, rv.deleted, rv.hidden, 0, 0));
        if (r.nextDouble() < w.dup) q.add(new Ev(t + r.nextInt(w.redeliverDelay + 1), seq++, false, kk, rv.version, rv.rating, rv.deleted, rv.hidden, 0, 0));   // a redelivery, maybe much later
        return seq;
    }
    static long[][] truthAll(Map<Long, Review> db) {          // per product {count, sum, hist[1..5]}, recomputed from scratch
        long[][] a = new long[PRODUCTS][7];
        for (Review rv : db.values()) if (!rv.deleted && !rv.hidden) { long[] x = a[rv.product]; x[0]++; x[1] += rv.rating; x[1 + rv.rating]++; }
        return a;
    }
    static long[] aggOf(Aggregator agg, int p) { Agg g = agg.products.get(p); long[] a = new long[7]; if (g != null) { a[0] = g.count; a[1] = g.sum; for (int s = 1; s <= 5; s++) a[1 + s] = g.hist[s]; } return a; }

    static final String[] BUGS = {"NO_VERSION_CHECK", "EDIT_ADDS_NOT_REPLACES", "DELETE_DROPS_TOMBSTONE", "HIDDEN_STILL_COUNTED", "AVG_INTEGER_DIVISION",
        "PLAIN_AVERAGE_RANKING", "GLOBAL_MEAN_OF_AVERAGES", "UNVOTE_NOT_REMOVED", "RATIO_NOT_WILSON", "NO_CACHE_INVALIDATION"};
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { BUG = args.length > 1 ? args[1] : ""; for (World w : WORLDS) run(w, true); return; }
        System.out.println("== rankings by definition ==");
        System.out.printf("  Bayesian average with m = %d and global mean C = 4.0: 5 stars from 1 review %.3f, 4.8 from 50 reviews %.3f, 4.6 from 2,000 reviews %.3f%n",
            M_PRIOR, (M_PRIOR * 4.0 + 5) / (M_PRIOR + 1), (M_PRIOR * 4.0 + 4.8 * 50) / (M_PRIOR + 50), (M_PRIOR * 4.0 + 4.6 * 2000) / (M_PRIOR + 2000));
        System.out.printf("  Wilson lower bound (95%%): 1 of 1 helpful %.3f, 9 of 10 %.3f, 90 of 100 %.3f, 450 of 500 %.3f, 0 of 0 %.3f%n", wilson(1, 1), wilson(9, 10), wilson(90, 100), wilson(450, 500), wilson(0, 0));
        System.out.printf("== 4 worlds: %d products, %,d users, %,d ticks of writes (3 a tick), then %,d to settle; events late, duplicated, out of order ==%n", PRODUCTS, USERS, TICKS, SETTLE);
        for (World w : WORLDS) { Result R = run(w, false); System.out.println("  " + R.line); System.out.println("    checks: " + (R.violations.isEmpty() ? "all pass" : "FAIL " + R.violations)); }
        System.out.println("== planted bugs (each must fail a check) ==");
        int caught = 0;
        for (String b : BUGS) {
            BUG = b; StringJoiner sj = new StringJoiner("; "); int failing = 0;
            for (World w : WORLDS) { Result R = run(w, false); if (!R.violations.isEmpty()) { failing++; sj.add(w.name.trim() + ": " + R.violations); } }
            BUG = ""; caught += failing > 0 ? 1 : 0;
            System.out.printf("  %-24s worlds failing %d of 4  %s%n", b, failing, failing == 0 ? "NOT CAUGHT" : sj.toString());
        }
        System.out.println("  " + caught + "/" + BUGS.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== rankings by definition ==
  Bayesian average with m = 20 and global mean C = 4.0: 5 stars from 1 review 4.048, 4.8 from 50 reviews 4.571, 4.6 from 2,000 reviews 4.594
  Wilson lower bound (95%): 1 of 1 helpful 0.207, 9 of 10 0.596, 90 of 100 0.826, 450 of 500 0.871, 0 of 0 0.000
== 4 worlds: 300 products, 2,000 users, 20,000 ticks of writes (3 a tick), then 2,000 to settle; events late, duplicated, out of order ==
  calm: 31,046 reviews (26,471 visible, 425 hidden), 60,000 events (59,988 applied, 1,155 duplicates and 13 stale ignored); products differing from the truth when writes stopped 22, after settling 0; reads 110,000 (stale 2,283, oldest 4 ticks); top 10 [0, 14, 7, 8, 3]...
    checks: all pass
  dups: 31,103 reviews (26,461 visible, 463 hidden), 60,000 events (59,983 applied, 17,875 duplicates and 53 stale ignored); products differing from the truth when writes stopped 15, after settling 0; reads 110,000 (stale 2,371, oldest 4 ticks); top 10 [0, 3, 4, 14, 6]...
    checks: all pass
  late: 31,026 reviews (26,464 visible, 450 hidden), 60,000 events (59,914 applied, 2,839 duplicates and 132 stale ignored); products differing from the truth when writes stopped 129, after settling 0; reads 110,000 (stale 2,477, oldest 4 ticks); top 10 [0, 1, 9, 7, 2]...
    checks: all pass
  hot : 17,361 reviews (12,542 visible, 1,823 hidden), 60,000 events (59,958 applied, 2,979 duplicates and 129 stale ignored); products differing from the truth when writes stopped 10, after settling 0; reads 110,000 (stale 1,347, oldest 4 ticks); top 10 [0, 1, 2, 3, 7]...
    checks: all pass
== planted bugs (each must fail a check) ==
  NO_VERSION_CHECK         worlds failing 4 of 4  calm: [product count/sum wrong 7, histogram wrong 7, average wrong 7, top 10 differs]; dups: [product count/sum wrong 17, histogram wrong 17, average wrong 17]; late: [product count/sum wrong 54, histogram wrong 54, average wrong 54, helpful counts wrong 2, top 10 differs, top 3 reviews differ 1]; hot: [product count/sum wrong 12, histogram wrong 12, average wrong 10, top 10 differs]
  EDIT_ADDS_NOT_REPLACES   worlds failing 4 of 4  calm: [product count/sum wrong 300, histogram wrong 300, average wrong 299, top 10 differs]; dups: [product count/sum wrong 300, histogram wrong 300, average wrong 298, top 10 differs]; late: [product count/sum wrong 300, histogram wrong 300, average wrong 299, top 10 differs]; hot: [product count/sum wrong 300, histogram wrong 300, average wrong 298, top 10 differs]
  DELETE_DROPS_TOMBSTONE   worlds failing 4 of 4  calm: [product count/sum wrong 5, histogram wrong 5, average wrong 5]; dups: [product count/sum wrong 6, histogram wrong 6, average wrong 6]; late: [product count/sum wrong 56, histogram wrong 56, average wrong 56, top 10 differs]; hot: [product count/sum wrong 3, histogram wrong 3, average wrong 3, top 10 differs]
  HIDDEN_STILL_COUNTED     worlds failing 4 of 4  calm: [product count/sum wrong 206, histogram wrong 206, average wrong 206, top 10 differs]; dups: [product count/sum wrong 218, histogram wrong 218, average wrong 217, top 10 differs]; late: [product count/sum wrong 204, histogram wrong 204, average wrong 204, top 10 differs]; hot: [product count/sum wrong 293, histogram wrong 293, average wrong 287, top 10 differs]
  AVG_INTEGER_DIVISION     worlds failing 4 of 4  calm: [average wrong 294]; dups: [average wrong 296]; late: [average wrong 298]; hot: [average wrong 284]
  PLAIN_AVERAGE_RANKING    worlds failing 4 of 4  calm: [top 10 differs]; dups: [top 10 differs]; late: [top 10 differs]; hot: [top 10 differs]
  GLOBAL_MEAN_OF_AVERAGES  worlds failing 4 of 4  calm: [top 10 differs]; dups: [top 10 differs]; late: [top 10 differs]; hot: [top 10 differs]
  UNVOTE_NOT_REMOVED       worlds failing 4 of 4  calm: [helpful counts wrong 57, top 3 reviews differ 6]; dups: [helpful counts wrong 54, top 3 reviews differ 6]; late: [helpful counts wrong 57, top 3 reviews differ 8]; hot: [helpful counts wrong 63, top 3 reviews differ 4]
  RATIO_NOT_WILSON         worlds failing 4 of 4  calm: [top 3 reviews differ 239]; dups: [top 3 reviews differ 217]; late: [top 3 reviews differ 238]; hot: [top 3 reviews differ 181]
  NO_CACHE_INVALIDATION    worlds failing 4 of 4  calm: [stale read 298 ticks (limit 5)]; dups: [stale read 298 ticks (limit 5)]; late: [stale read 298 ticks (limit 5)]; hot: [stale read 298 ticks (limit 5)]
  10/10 planted bugs caught
```

**Reading the output:**
- **The rankings:** with m = 20 and C = 4.0, a single 5-star review scores 4.048, below 4.8 from 50 reviews (4.571) and 4.6 from 2,000 reviews (4.594). Wilson: 1 of 1 helpful is only 0.207, 9 of 10 is 0.596, 450 of 500 is 0.871: many votes beat a perfect tiny ratio.
- **Eventual consistency, measured:** when writes stopped, 10 to 129 products differed from the truth (the most in the "late" world), because events were still on their way; after settling, 0.
- **Duplicates and stale events ignored:** 1,155 to 17,875 duplicates and 13 to 132 stale events per world.
- **The cache:** 110,000 page reads per world; 1,347 to 2,477 of them saw an aggregate that had changed in the last few ticks, never older than 4 ticks (the invalidation lag is up to 5). Without invalidation (`NO_CACHE_INVALIDATION`), reads were up to 298 ticks stale: the TTL becomes the staleness.
- **The rankings bugs:** `PLAIN_AVERAGE_RANKING` (sort by sum / count) and `GLOBAL_MEAN_OF_AVERAGES` (C taken as the mean of product averages, which over-weights the many small, worse products) both change the top 10 in every world; `RATIO_NOT_WILSON` changes the top 3 reviews of 181 to 239 products per world.

**The independent check (`xcheck.py`, Python, from the dump):**
```python
# Independent check of ReviewSim from its dump (java ReviewSim dump [BUG]): Python rebuilds every product's count, sum, histogram
# and average from the final review table, the helpful counts from the final votes, and the two rankings from their definitions
# (Bayesian average with m = 20 and C = the mean of all visible ratings; Wilson lower bound at z = 1.96), then compares them with
# what the aggregator ended with. It also checks that no cached read was staler than the 5-tick invalidation lag.
import sys, math, subprocess, platform
from collections import defaultdict

def wilson(up, n, z=1.96):
    if n == 0: return 0.0
    p = up / n
    return (p + z * z / (2 * n) - z * math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n))) / (1 + z * z / n)

def check_world(lines):
    rev, votes, agg, helpful, top, top3, stale = [], [], {}, {}, [], {}, []
    for l in lines:
        t = l.split()
        if t[0] == 'R': rev.append(tuple(map(int, t[1:])))
        elif t[0] == 'V': votes.append((int(t[1]), int(t[2]), int(t[3])))
        elif t[0] == 'A': agg[int(t[1])] = (list(map(int, t[2:9])), float(t[9]))
        elif t[0] == 'H': helpful[int(t[1])] = (int(t[2]), int(t[3]))
        elif t[0] == 'T': top = list(map(int, t[1:]))
        elif t[0] == 'P': top3[int(t[1])] = list(map(int, t[2:]))
        elif t[0] == 'S': stale.append(int(t[1]))
    bad = defaultdict(int)
    stats = defaultdict(lambda: [0, 0, 0, 0, 0, 0, 0]); visible = defaultdict(list)
    for u, p, rating, deleted, hidden in rev:
        if deleted or hidden: continue
        s = stats[p]; s[0] += 1; s[1] += rating; s[1 + rating] += 1; visible[p].append((u << 32) | p)
    for p, (a, avg) in agg.items():
        s = stats[p]
        if a[:2] != s[:2]: bad['count/sum'] += 1
        if a[2:] != s[2:]: bad['histogram'] += 1
        if avg != (s[1] / s[0] if s[0] else 0.0): bad['average'] += 1
    h = defaultdict(lambda: [0, 0])
    for review, voter, value in votes:
        if value: h[review][1] += 1; h[review][0] += value > 0
    for review in set(h) | set(helpful):
        if tuple(h[review]) != helpful.get(review, (0, 0)): bad['helpful'] += 1
    n_all = sum(s[0] for s in stats.values()); c = sum(s[1] for s in stats.values()) / n_all
    score = {p: (20 * c + s[1]) / (20 + s[0]) for p, s in stats.items() if s[0] > 0}
    if top != sorted(score, key=lambda p: (-score[p], p))[:10]: bad['top 10'] += 1
    for p, ks in visible.items():
        want = sorted(ks, key=lambda k: (-wilson(*h[k]), k))[:3]
        if top3.get(p) != want: bad['top 3 reviews'] += 1
    if any(x > 5 for x in stale): bad['stale read'] += 1
    return len(rev), sum(len(v) for v in visible.values()), len(votes), len(stale), bad

def check(bug, d):
    out = subprocess.run(['java', '-cp', d, 'ReviewSim', 'dump'] + ([bug] if bug else []), capture_output=True, text=True).stdout.split('\n')
    worlds, cur = [], None
    for l in out:
        if l.startswith('W '): cur = []; worlds.append(cur)
        elif l and cur is not None: cur.append(l)
    tot = defaultdict(int); R = V = VO = S = 0
    for w in worlds:
        r, v, vo, s, bad = check_world(w); R += r; V += v; VO += vo; S += s
        for k, x in bad.items(): tot[k] += x
    summary = '; '.join(f'{k} {x}' for k, x in sorted(tot.items())) or 'no violations'
    return f'{len(worlds)} worlds, {R:,} reviews ({V:,} visible), {VO:,} votes, {S:,} stale reads: {summary}'

d = sys.argv[1]
print('Python', platform.python_version())
for b in [''] + ['NO_VERSION_CHECK', 'EDIT_ADDS_NOT_REPLACES', 'DELETE_DROPS_TOMBSTONE', 'HIDDEN_STILL_COUNTED', 'AVG_INTEGER_DIVISION', 'PLAIN_AVERAGE_RANKING', 'GLOBAL_MEAN_OF_AVERAGES', 'UNVOTE_NOT_REMOVED', 'RATIO_NOT_WILSON', 'NO_CACHE_INVALIDATION']:
    print(f'{b or "correct":24s} {check(b, d)}', flush=True)
```

**Its output:**
```text
Python 3.13.5
correct                  4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,478 stale reads: no violations
NO_VERSION_CHECK         4 worlds, 110,478 reviews (91,921 visible), 77,774 votes, 8,379 stale reads: average 88; count/sum 90; helpful 2; histogram 90; top 10 3; top 3 reviews 1
EDIT_ADDS_NOT_REPLACES   4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 7,521 stale reads: average 1194; count/sum 1200; histogram 1200; top 10 4
DELETE_DROPS_TOMBSTONE   4 worlds, 110,363 reviews (91,556 visible), 78,245 votes, 8,494 stale reads: average 70; count/sum 70; histogram 70; top 10 2
HIDDEN_STILL_COUNTED     4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,365 stale reads: average 914; count/sum 921; histogram 921; top 10 4
AVG_INTEGER_DIVISION     4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,478 stale reads: average 1172
PLAIN_AVERAGE_RANKING    4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,478 stale reads: top 10 4
GLOBAL_MEAN_OF_AVERAGES  4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,478 stale reads: top 10 4
UNVOTE_NOT_REMOVED       4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,478 stale reads: helpful 231; top 3 reviews 24
RATIO_NOT_WILSON         4 worlds, 110,536 reviews (91,938 visible), 78,032 votes, 8,478 stale reads: top 3 reviews 875
NO_CACHE_INVALIDATION    4 worlds, 110,574 reviews (92,085 visible), 78,011 votes, 199,038 stale reads: stale read 4
```
- Python agrees: no violations on the correct run, and each bug shows up as the kind of violation it should. (The planted bugs change the random sequence slightly, because the number of cache invalidations they schedule differs, so their worlds have slightly different review counts.)

## 10. Deep dive: ranking: Bayesian averages and the Wilson lower bound
> **In one line:** never rank by a raw ratio; rank by an estimate that accounts for how much evidence there is.

**Products: the Bayesian average.**
- `score = (m × C + sum) / (m + count)`. With few ratings the score stays near C, the mean of **all** visible ratings; with many it approaches the product's own average.
- **m** is how many ratings you need before trusting the product's own average (often around the median count in the category). **C** must be the mean of all ratings (total sum / total count), not the mean of product averages: the latter gives a tiny product with one rating the same weight as one with 10,000.
- Recompute C per category every few minutes; it moves slowly. The score is then a cheap formula on (count, sum), so it can be a field in the search index, updated from the aggregate stream.

**Reviews: the Wilson lower bound.**
- With `up` helpful of `n` votes and p = up / n, the lower bound of the 95% confidence interval: `(p + z²/2n − z √(p(1−p)/n + z²/4n²)) / (1 + z²/n)`, z = 1.96.
- It's 0 with no votes, low with few, and approaches p as n grows. "1 of 1" (0.207) ranks below "9 of 10" (0.596).
- Alternatives: up − down (favours old, popular reviews), time decay (favour recent reviews, e.g. for products that changed), and a per-reviewer reputation weight. Many sites blend helpfulness with recency and verified purchase.

**Top-k, not sort:** a category page needs the top 20 of maybe a million products; a heap of 20 (or the search engine's top-k) is much cheaper than sorting everything (section 11).

## 11. Deep dive: the costs, timed
> **In one line:** an incremental edit costs nanoseconds where a recount costs a pass over every rating; a top 10 by heap costs milliseconds where a full sort costs hundreds; and counting votes from many threads wants per-key adders, not one lock.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// ReviewBench: what the aggregator's work costs: incremental updates against recomputation, picking a top 10 among 1 M products
// with a small heap against a full sort, and counting votes from 8 threads. Times change on every run.
public class ReviewBench {
    static long sink;
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps + 2; i++) { long t = System.nanoTime(); r.run(); double ms = (System.nanoTime() - t) / 1e6; if (i >= 2) b = Math.min(b, ms); } return b; }
    public static void main(String[] args) throws Exception {
        Random rnd = new Random(1);
        System.out.println("== 1. one product with 1,000,000 ratings: 10,000 edits (best of 5) ==");
        int n = 1_000_000; byte[] ratings = new byte[n]; for (int i = 0; i < n; i++) ratings[i] = (byte) (1 + rnd.nextInt(5));
        int[] who = new int[10_000]; byte[] to = new byte[10_000]; for (int i = 0; i < who.length; i++) { who[i] = rnd.nextInt(n); to[i] = (byte) (1 + rnd.nextInt(5)); }
        double inc = 1e18;
        for (int rep = 0; rep < 7; rep++) {                      // the state is built outside the timing; only the edits are timed
            byte[] r = ratings.clone(); long sum = 0; long[] h = new long[6]; for (byte x : r) { sum += x; h[x]++; }
            long t0 = System.nanoTime();
            for (int i = 0; i < who.length; i++) { int old = r[who[i]]; sum += to[i] - old; h[old]--; h[to[i]]++; r[who[i]] = to[i]; }
            double ms = (System.nanoTime() - t0) / 1e6; if (rep >= 2) inc = Math.min(inc, ms); sink += sum + h[5];
        }
        double rec = best(2, () -> { byte[] r = ratings.clone(); long s = 0;
            for (int i = 0; i < 200; i++) { r[who[i]] = to[i]; long sum = 0; for (byte x : r) sum += x; s += sum; }
            sink += s; });
        System.out.printf("  incremental (take out the old rating, add the new one): %.3f ms for 10,000 edits = %.1f ns per edit%n", inc, inc * 1e6 / 10_000);
        System.out.printf("  recompute the sum after each edit: %.1f ms for 200 edits = %.3f ms per edit (%.0f ms for 10,000)%n", rec, rec / 200, rec / 200 * 10_000);
        System.out.println("== 2. top 10 of 1,000,000 products by Bayesian average (best of 5) ==");
        int P = 1_000_000; long[] cnt = new long[P], sum = new long[P]; for (int p = 0; p < P; p++) { cnt[p] = rnd.nextInt(500); sum[p] = cnt[p] == 0 ? 0 : cnt[p] + rnd.nextInt((int) (4 * cnt[p]) + 1); }
        double C = 4.0; int m = 20;
        int[] heapTop = new int[10], sortTop = new int[10];
        double heap = best(5, () -> {
            PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(b[1], a[1]));
            for (int p = 0; p < P; p++) { double s = (m * C + sum[p]) / (m + cnt[p]); if (pq.size() < 10) pq.add(new double[]{s, p}); else if (s > pq.peek()[0] || s == pq.peek()[0] && p < pq.peek()[1]) { pq.poll(); pq.add(new double[]{s, p}); } }
            List<double[]> l = new ArrayList<>(pq); l.sort((a, b) -> a[0] != b[0] ? Double.compare(b[0], a[0]) : Double.compare(a[1], b[1])); for (int i = 0; i < 10; i++) heapTop[i] = (int) l.get(i)[1]; });
        double sort = best(5, () -> {
            Integer[] ids = new Integer[P]; double[] sc = new double[P]; for (int p = 0; p < P; p++) { ids[p] = p; sc[p] = (m * C + sum[p]) / (m + cnt[p]); }
            Arrays.sort(ids, (a, b) -> sc[a] != sc[b] ? Double.compare(sc[b], sc[a]) : Integer.compare(a, b)); for (int i = 0; i < 10; i++) sortTop[i] = ids[i]; });
        System.out.printf("  heap of 10: %.2f ms; sort everything: %.1f ms; same top 10: %b%n", heap, sort, Arrays.equals(heapTop, sortTop));
        System.out.println("== 3. 8 threads x 1,000,000 helpful votes on 1,000 hot reviews (best of 5) ==");
        int T = 8, per = 1_000_000, R = 1_000;
        double chm = best(5, () -> { ConcurrentHashMap<Integer, Long> c = new ConcurrentHashMap<>(); run(T, t -> { Random r = new Random(t); for (int i = 0; i < per; i++) c.merge(r.nextInt(R), 1L, Long::sum); }); sink += c.values().stream().mapToLong(x -> x).sum(); });
        double adders = best(5, () -> { LongAdder[] a = new LongAdder[R]; for (int i = 0; i < R; i++) a[i] = new LongAdder(); run(T, t -> { Random r = new Random(t); for (int i = 0; i < per; i++) a[r.nextInt(R)].increment(); }); long s = 0; for (LongAdder x : a) s += x.sum(); sink += s; });
        double sync = best(5, () -> { HashMap<Integer, Long> c = new HashMap<>(); run(T, t -> { Random r = new Random(t); for (int i = 0; i < per; i++) { int k = r.nextInt(R); synchronized (c) { c.merge(k, 1L, Long::sum); } } }); sink += c.size(); });
        System.out.printf("  ConcurrentHashMap.merge: %.0f ms (%.1f M votes/s); LongAdder per review: %.0f ms (%.1f M/s); one lock around a HashMap: %.0f ms (%.1f M/s)%n",
            chm, T * per / chm / 1e3, adders, T * per / adders / 1e3, sync, T * per / sync / 1e3);
        System.out.println("(sink " + (sink != 42) + ")");
    }
    interface Body { void run(int t); }
    static void run(int threads, Body b) { Thread[] ts = new Thread[threads]; for (int t = 0; t < threads; t++) { int id = t; ts[t] = new Thread(() -> b.run(id)); ts[t].start(); } for (Thread t : ts) try { t.join(); } catch (InterruptedException e) { throw new RuntimeException(e); } }
}
```

Real output (JDK 21):

```text
== 1. one product with 1,000,000 ratings: 10,000 edits (best of 5) ==
  incremental (take out the old rating, add the new one): 0.039 ms for 10,000 edits = 3.9 ns per edit
  recompute the sum after each edit: 12.5 ms for 200 edits = 0.062 ms per edit (624 ms for 10,000)
== 2. top 10 of 1,000,000 products by Bayesian average (best of 5) ==
  heap of 10: 1.80 ms; sort everything: 400.0 ms; same top 10: true
== 3. 8 threads x 1,000,000 helpful votes on 1,000 hot reviews (best of 5) ==
  ConcurrentHashMap.merge: 139 ms (57.6 M votes/s); LongAdder per review: 64 ms (125.2 M/s); one lock around a HashMap: 2047 ms (3.9 M/s)
(sink true)
```

- **Incremental versus recount:** 1.9–4.3 ns per edit against 0.061–0.067 ms to re-sum a product's 1,000,000 ratings: more than 10,000 times as long, and the recount would also have to read those rows from storage, which in-memory bytes don't show.
- **Top 10 of 1,000,000:** a heap of 10 took 1.8–3.0 ms; sorting all products 390–420 ms (boxed indices and a comparator). Same top 10.
- **Counting votes from 8 threads on 1,000 hot reviews:** `LongAdder` per review 119–132 M votes/s, `ConcurrentHashMap.merge` 48.5–57.6 M/s, one lock around a `HashMap` 2.8–5.1 M/s. In the real system the counter is a database row per review, and the same lesson applies: avoid one hot row for everything; batch votes per review in the consumer and write sums.

## 12. Deep dive: scaling: hot products, caches and the read path
> **In one line:** the read path is a cache in front of a small key-value store; the write path is a partitioned stream; the only hot spots are viral products and viral reviews.

- **Summary cache:** product id → {average, count, histogram, version}, in a distributed cache in front of `product_rating`. Invalidate on change (event-driven, a few seconds of lag), keep a TTL as a safety net. With 170,000 page views a second and a 95% hit rate, under 9,000 reads a second reach the store.
- **Read-your-own-write:** after a user posts, show their review from the review store and overlay it on the summary in their session; don't wait for the aggregate.
- **Hot products:** a launch can bring thousands of reviews a minute to one product, all on one partition. That's still small for one consumer, but the aggregate row is hot: batch the events per product in the consumer (sum the deltas of 100 events, write once).
- **Hot reviews:** a viral review gets thousands of votes a minute; batch per review the same way, or shard the counter into N rows and sum on read.
- **Reviews list:** stored per product, sorted by an indexed helpful score (Wilson); paginate with a cursor (score, review id), not offsets.
- **Search and categories:** the search index (Day 48) holds the Bayesian score as a field, updated from the aggregate stream; "4 stars and up" is a range filter on the average.
- **Backfill and repair:** a nightly or on-demand job recounts products from the review store and compares with the aggregate (the check the simulation does); differences are alerts, and a recount replaces the aggregate with the version bumped.

## 13. Failures
> **In one line:** duplicates, delays and crashes are absorbed by versions and tombstones; caches by invalidation plus TTL; drift by periodic recounts.

| Failure | What happens | Defence |
|---|---|---|
| Event delivered twice | Double counting | Version check per review (and per vote) |
| Old event arrives after a newer one | Rating goes back, deleted review returns | Versions; tombstones for deletes |
| Aggregator crashes mid-batch | Some events applied, offset not committed; replay | Apply + `applied` + offset in one transaction, or idempotent apply (versions) |
| Cache invalidation lost | Stale summary until TTL | TTL as a backstop; version in the cached value |
| CDC lag (stream behind) | Summaries minutes old | Lag alerts; read-your-own-write overlay; scale consumers |
| Bug in the aggregator | Wrong numbers everywhere | Recount job compares and repairs; versioned aggregates; replay from the stream |
| Spam wave on a product | Fake 5-star or 1-star reviews | Rate limits per user and product, verified-purchase weighting, ML scoring, hide (and the aggregate follows automatically) |
| Moderator hides by mistake | Review disappears | Restore is just another status change with a newer version |
| Hot product | One partition and row overloaded | Batch per product, scale the cache, shard counters |

## 14. Java built-ins used today, explained
| Built-in | What it does here | Note |
|---|---|---|
| `PriorityQueue` with a comparator | The event stream ordered by delivery time; the top-k heap | O(log n) add/poll |
| `TreeMap` | The review table and per-product stats in key order | Deterministic iteration, so output is the same every run |
| `record VKey(long review, int voter)` | A composite map key with `equals`/`hashCode` | What fixed my vote-key collision |
| `Map.computeIfAbsent`, `merge` | Create-on-first-use and counting | `merge(k, 1L, Long::sum)` |
| `LongAdder` | A counter split into cells per thread, summed on read | Fastest for hot counters; `sum()` isn't a snapshot |
| `ConcurrentHashMap.merge` | Atomic per-key update | Locks only one bin |
| `Double.compare`, `Math.sqrt` | Ranking scores | Compare doubles with `Double.compare`, never subtraction |

## 15. Common mistakes
1. **Recounting on every write** for big products.
2. **Counting events instead of applying versions:** duplicates double count.
3. **Edits that add without removing** the old rating.
4. **Deleting the aggregator's memory of deleted reviews:** late events resurrect them.
5. **Counting hidden or deleted reviews.**
6. **Integer division** for the average.
7. **Ranking by the raw average or raw helpful ratio:** tiny samples win.
8. **A prior from the mean of product averages** instead of all ratings.
9. **"+1" vote events instead of "my vote is now X":** retries and changes break counts.
10. **Caching without invalidation:** the TTL becomes the staleness.
11. **One hot counter row** for a viral product or review.

## 16. Every-corner checklist
- [ ] Create, edit (rating change), delete, restore, hide, unhide: each moves the aggregate correctly.
- [ ] Duplicates and old events ignored by version; deletes leave tombstones.
- [ ] Votes: set, change, take back; one per voter and review.
- [ ] Average as `sum / count` in floating point; 0 reviews handled.
- [ ] Bayesian prior C from all ratings; m chosen per category.
- [ ] Wilson lower bound with n = 0 handled.
- [ ] Cache invalidated on change with a TTL backstop; staleness measured.
- [ ] Read-your-own-write for the author.
- [ ] Recount job compares aggregates with the truth.
- [ ] Hot products and reviews batched.

## 17. Interview questions with answers
1. **How do you keep the average rating correct?** Store count, sum and a histogram per product, updated incrementally from a change stream: each review event carries a version; the aggregator remembers the version and rating it counted per review, ignores older events, and applies "minus old, plus new".
2. **Why not compute it on read?** Reads outnumber writes 500:1 and a popular product has millions of reviews.
3. **What if an event is processed twice?** The version check ignores it; votes and reviews are "state is now X at version k", not "+1".
4. **How do you handle deletes?** As a status change with a newer version; the aggregator keeps a tombstone so older events can't bring the review back.
5. **How do you rank products by rating?** Bayesian average `(m C + sum) / (m + n)` with C the mean of all ratings; or a lower confidence bound.
6. **How do you sort reviews by helpfulness?** Wilson lower bound of helpful/total, optionally blended with recency and verified purchase.
7. **How fresh is the summary?** Seconds: CDC lag plus aggregator lag plus invalidation lag; the author sees their own review at once.
8. **How do you handle a hot product?** Partition by product, batch events per product in the consumer, cache the summary, shard counters if needed.
9. **How do you know the numbers are right?** A recount job compares aggregates with the review store and repairs drift; the simulation did exactly that check.

## 18. Scenario-based questions
1. **"A product shows 1,203 ratings but the reviews list has 1,180."** Deleted or hidden reviews still counted, or duplicates applied. Check the version and status rules; run the recount job for that product and compare.
2. **"After a consumer restart, many products' counts jumped."** The stream replayed from an old offset and the aggregator counted events instead of applying versions. Add the version check (and commit offsets with the aggregate).
3. **"A deleted spam review came back in the summary a day later."** A redelivered older event re-added it: keep tombstones.
4. **"A new product with one 5-star review tops the 'best rated' list."** Raw average ranking: switch to a Bayesian average or a lower bound, with a minimum count.
5. **"The star rating on the product page lags edits by five minutes."** No invalidation, so the cache TTL is the staleness. Invalidate from the aggregate stream; keep the TTL as a backstop.
6. **"A celebrity's review is getting 5,000 votes a minute and the votes table is hot."** Batch votes per review in the consumer, or shard the counter; compute Wilson from the sums.

## 19. Practice tasks and quick revision
**Practice:** [day-104-practice-problems.md](day-104-practice-problems.md) has 6 change requests with model answers and 6 Java problems: an idempotent rating aggregator, tombstones against late events, helpful votes with take-backs, the Bayesian average ranking, the Wilson lower bound ranking, and cache staleness with invalidation. Each Java problem is checked against an independent Python model.

**Tasks:**
1. Add review **recency weighting** to the summary (ratings from the last year count double) and work out what the aggregator must store.
2. Make the aggregator **batch** events per product (apply 100 at a time) and show it gives the same result as one at a time, with versions.
3. Add **verified-purchase weighting** to the Bayesian average and decide how C is computed.
4. Write the **recount job**: compare every aggregate with a recount from the review store, report differences, and repair with a version bump.
5. Model a **consumer crash** in the simulation (apply some events, lose the offset, replay) and show the version check makes it harmless.

**Quick revision:**
- Truth: versioned reviews; derived: count, sum, histogram per product.
- Apply only newer versions; edit = minus old + plus new; delete = tombstone; hidden = not counted.
- Votes: "my vote is now X at version k" per (review, voter).
- Rank products by `(m C + sum) / (m + n)`, C from all ratings; reviews by Wilson lower bound.
- Cache with invalidation + TTL; read-your-own-write for the author.
- Batch hot keys; recount to catch drift.
