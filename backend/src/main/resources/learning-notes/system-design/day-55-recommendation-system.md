# System Design Day 55: A Recommendation System ("recommended for you" on a video or shopping site: sizing for 100M daily users and 50M items; why ranking every item is impossible and a two-stage design is not; co-visitation candidates against popularity on 10,000 synthetic users, where raw counts found 30.5% of held-out clicks and popularity 3.3%, and normalising traded recall for coverage; a feedback loop where greedy policies never showed 20 better new items and Thompson sampling gave them 98.2% of impressions; exact retrieval against an IVF index, timed)

**Goal:**
- Design the system behind a home feed, "up next" or "customers also bought": collect behaviour, generate candidates from millions of items, rank them with a model, and serve the result in about 100 ms.
- Know the choices that matter: **two stages** (cheap candidate generation, then expensive ranking), **where candidates come from** (co-visitation, embeddings, popularity, follows), **how to find nearest neighbours fast** (approximate indexes such as IVF), **how the system's own choices bias what it learns** (feedback loops, exploration, cold start), **how to measure** (offline recall, online A/B tests), and **freshness** (batch against streaming features).
- Ready for: "Design YouTube recommendations", "Design 'customers who bought this also bought'", "How do you recommend to a new user?", "How do you give new items a chance?", "How do you search 50 million embeddings in 10 ms?", "How do you know a new model is better?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. User counts, item counts, rates and model costs are assumptions. The users, items and clicks are synthetic, generated from seeded random numbers with topics and Zipf popularity, so the numbers show how the methods behave against each other, not what any real site gets. What I say about real systems (YouTube, Amazon, FAISS and others) is as I know them; none of them was run.
- `RecEstimates`, `CoVisit` and `FeedbackLoop` print the same output every run; each gave the same md5 on 6 runs, and the pasted output is a 7th.
- `RecCost` measures real time; its ranges come from 7 runs (6 before the build plus the one pasted). Its recall and its counts of items scored were the same in all 7 runs, because the data and the index are seeded.
- **Things I changed after a run:**
  - My first `CoVisit` had a fourth method, "cosine with popular items filling short lists". Its numbers were within 0.2 points of plain cosine, because only 74 of 10,000 users had fewer than 20 candidates, so it taught nothing. I replaced it with a middle setting (dividing by the square root of the candidate's popularity only) and printed the 74 instead.
  - That added count was first computed before the popularity method filled its list, so it said popularity left 10,000 users with short lists. I moved the count after the fill; it says 0.
- **Three things a run showed me:**
  - **Co-visitation beat popularity by 9x on held-out clicks** (30.5% against 3.3% recall@20), and on newcomers with only 1–2 clicks too (38.5% against 6.1%). But raw counts spent 19.2% of all slots on the top 1% of items and showed only 25.3% of the catalogue; dividing by popularity showed 91.9% of the catalogue and found 19.7%. That is a choice, not a free improvement.
  - **A recommender that only exploits never learns about new items:** greedy and "most clicks" never showed any of 20 new items that were better than every old one. One random slot in ten found one by round 62; Thompson sampling found them in the round they launched and had the best click rate after the oracle (5.25% against 5.97%).
  - **An approximate index scored 1.5% of the items and kept 99.5% recall:** probing 4 of 256 lists took 66.7–74.2 µs per query against 1,049.3–1,146.3 µs for scanning all 100,000 items (15.0–16.5x faster).
- Builds on system design [Day 3](day-03-caching.md) (caching), [Day 6](day-06-message-queues-event-driven.md) (event streams), [Day 13](day-13-news-feed.md) (feeds), [Day 18](day-18-search-autocomplete.md) and [Day 48](day-48-full-text-search-engine.md) (retrieval and ranking), [Day 26](day-26-ad-click-aggregation.md) (click streams), [Day 37](day-37-feature-flags-remote-config.md) (experiments), [Day 47](day-47-like-and-view-counters.md) (counters).

---

## 1. The problem
> **In one line:** every time a user opens the app, choose the 20 items most worth showing them out of 50 million, in about 100 ms, and get better at it from what they do next.
>
> **Picture:** a bookshop with 50 million books and one assistant per customer, who must hand each customer 20 books in a second, remembering what this customer and everyone like them picked before.

- **Collect:** impressions (what was shown), clicks, watch time, purchases, skips, likes.
- **Generate candidates:** a few thousand plausible items per request, from several sources.
- **Rank:** score each candidate with a model that predicts what the user will do (click, watch long, buy).
- **Re-rank and serve:** diversity, freshness, business rules, removing what was already seen; return the page.
- **Learn:** train models on logged behaviour; measure new versions with experiments.

## 2. Key definitions
> **In one line:** the words used in every recommendation design.
>
> **Picture:** the labels on the bookshop's shelves and on the assistant's notebook.

- **Candidate generation (retrieval):** cheap methods that reduce millions of items to hundreds or thousands. **Ranking:** an expensive model applied only to those.
- **Co-visitation (item-to-item):** items that appear close together in many users' histories are related; "people who watched A then watched B".
- **Collaborative filtering:** recommending from the behaviour of similar users or items, without looking at the content.
- **Embedding:** a vector for each user and item, learned so that a user's vector scores high with items they like (usually by dot product).
- **ANN (approximate nearest neighbour):** an index that finds most of the closest vectors without comparing against all of them. **IVF** (inverted file) clusters the vectors and searches only the clusters nearest the query; HNSW (a graph) is the other common kind.
- **Recall@K:** of the items the user actually engaged with next, the share that were in the top K. **Coverage:** the share of the catalogue that is ever recommended.
- **Popularity bias:** popular items get recommended, so they get more clicks, so they look even more popular.
- **Exploration:** showing items whose value is uncertain, to learn about them. **ε-greedy** uses a random slot some of the time; **Thompson sampling** ranks by a random draw from each item's uncertain click-rate estimate.
- **Cold start:** a new user (no history) or a new item (no interactions) that behaviour-based methods can't handle.
- **Position bias:** items shown higher get clicked more because they are higher, not only because they are better.

## 3. Step 1: requirements
> **In one line:** a personalised list in 100 ms for 100 million people a day, learning from them without trapping them.
>
> **Picture:** the shop's promise to each customer.

**Functional:**
- A home feed of 20 items per page, "more like this" for one item, and "up next".
- Personalised from history; sensible for new users; new items get a chance.
- Remove what the user already watched or bought, and what they asked never to see.
- Business rules: no unavailable items, regional rights, age limits.

**Non-functional:**
- About 100 ms per request at the 99th percentile, at 70,000 requests/s at peak (section 4).
- Behaviour shows up in recommendations within minutes for the session, and in models within a day.
- Available: if personalisation fails, fall back to popular items, never to an empty page.
- Measurable: every change goes through an experiment.

## 4. Step 2: estimates
> **In one line:** the numbers say you can't score everything, and you shouldn't precompute everything.
>
> **Picture:** the shop's back-of-the-envelope before hiring assistants.

```java
public class RecEstimates {                                                     // sizing a recommendation system: every input below is an assumption
    static void row(String what, String value, String how) { System.out.printf("%-46s %-20s %s%n", what, value, how); }
    public static void main(String[] a) {
        long users = 500_000_000L, dau = 100_000_000L, items = 50_000_000L;
        System.out.println("assumptions: 500M users, 100M daily active; 50M items (videos); 20 home-page loads per active user per day, peak = 3x average");
        System.out.println("             200 logged events (impressions, clicks, watches) per active user per day, 100 bytes each");
        System.out.println("             64-dimension float embeddings; scoring one item with the ranking model takes 20 us; a dot product takes 30 ns");
        System.out.println();
        double qps = dau * 20.0 / 86_400, peak = qps * 3;
        row("home-page requests/s (average)", String.format("%,.0f", qps), "100M x 20 / 86,400");
        row("home-page requests/s (peak)", String.format("%,.0f", peak), "3x average");
        double events = dau * 200.0;
        row("events/day", String.format("%,.0f B", events / 1e9), "100M x 200");
        row("events/s (average)", String.format("%,.0f", events / 86_400), "the logging pipeline's load");
        row("event log per day", String.format("%.1f TB", events * 100 / 1e12), "20 B x 100 bytes");
        row("item embeddings", String.format("%.1f GB", items * 64 * 4 / 1e9), "50M x 64 x 4 bytes: fits in one machine's memory");
        row("user embeddings", String.format("%.0f GB", users * 64 * 4 / 1e9), "500M x 64 x 4 bytes: a key-value store");
        double rankAll = items * 20e-6;
        row("ranking model on every item, per request", String.format("%,.0f s", rankAll), "50M x 20 us: impossible");
        row("dot product with every item, per request", String.format("%.1f s", items * 30e-9), "50M x 30 ns: still too slow, hence ANN");
        row("ranking 1,000 candidates, per request", String.format("%.0f ms", 1_000 * 20e-6 * 1e3), "1,000 x 20 us: the two-stage design");
        row("ranker CPU-seconds per second at peak", String.format("%,.0f", peak * 1_000 * 20e-6), "peak x 20 ms: cores busy ranking");
        row("precompute 100 recs for every user, daily", String.format("%,.0f B rows", users * 100 / 1e9), "500M x 100");
        row("  of which for users who come back that day", String.format("%.0f%%", 100.0 * dau / users), "the rest is wasted work");
        row("co-visitation table, 100 neighbours per item", String.format("%.0f GB", items * 100 * 12 / 1e9), "50M x 100 x (8-byte id + 4-byte score)");
    }
}
```

Real output (JDK 21):

```text
assumptions: 500M users, 100M daily active; 50M items (videos); 20 home-page loads per active user per day, peak = 3x average
             200 logged events (impressions, clicks, watches) per active user per day, 100 bytes each
             64-dimension float embeddings; scoring one item with the ranking model takes 20 us; a dot product takes 30 ns

home-page requests/s (average)                 23,148               100M x 20 / 86,400
home-page requests/s (peak)                    69,444               3x average
events/day                                     20 B                 100M x 200
events/s (average)                             231,481              the logging pipeline's load
event log per day                              2.0 TB               20 B x 100 bytes
item embeddings                                12.8 GB              50M x 64 x 4 bytes: fits in one machine's memory
user embeddings                                128 GB               500M x 64 x 4 bytes: a key-value store
ranking model on every item, per request       1,000 s              50M x 20 us: impossible
dot product with every item, per request       1.5 s                50M x 30 ns: still too slow, hence ANN
ranking 1,000 candidates, per request          20 ms                1,000 x 20 us: the two-stage design
ranker CPU-seconds per second at peak          1,389                peak x 20 ms: cores busy ranking
precompute 100 recs for every user, daily      50 B rows            500M x 100
  of which for users who come back that day    20%                  the rest is wasted work
co-visitation table, 100 neighbours per item   60 GB                50M x 100 x (8-byte id + 4-byte score)
```

**What they mean:**
- **The two-stage design is forced:** the ranking model on all 50 million items would take 1,000 s per request, and even a dot product with every item would take 1.5 s. Ranking 1,000 candidates takes 20 ms. Candidate generation must reduce 50M to about 1,000 in a few milliseconds.
- **The 30 ns dot product is realistic:** `RecCost` measured 10.5–11.5 ns for 32 dimensions in plain Java, so about twice that for 64.
- **Item embeddings fit in memory** (12.8 GB), so an ANN index can live on every retrieval server. User embeddings (128 GB) live in a key-value store, read once per request.
- **Precomputing every user's list daily** is 50 billion rows, 80% of them for users who won't come back that day, and stale for those who do. Compute online per request, cache for a short time, and precompute only expensive parts (item neighbours, embeddings).
- **Logging is a big pipeline of its own:** 231,000 events/s and 2 TB a day.

## 5. Step 3: the API
> **In one line:** a few read endpoints, and one firehose of events.
>
> **Picture:** the assistant's counter, and the notebook everybody writes in.

```
GET  /v1/feed?user=u42&page_token=...&limit=20        -> items[], next_page_token, request_id
GET  /v1/items/{id}/similar?user=u42&limit=20          -> items[]
POST /v1/events   [{request_id, user, item, type: impression|click|watch|purchase|dismiss, position, ms_watched, ts}]
```

- **`request_id` ties events to the list that was shown:** to learn, you must know what was shown, in which position, and what the user did with it. A click without its impression is useless for training.
- **Events are batched by the client** and sent asynchronously; losing a few is acceptable, blocking the app is not.
- **Dismiss and "not interested"** are events too, and must apply immediately (a filter), not after the next training run.

## 6. Step 4: the data model
> **In one line:** an event log as the source of truth, and serving stores built from it.
>
> **Picture:** the notebook, and the index cards copied from it for quick use.

| Store | Holds | Shape and access |
|---|---|---|
| Event log (stream + data lake) | every impression, click, watch, purchase | append-only, partitioned by day and user; read by training and by stream jobs |
| User features (key-value store) | embedding, recent items, counts per topic, last session | one read per request; recent items updated by a stream job within seconds |
| Item features (key-value store / in memory) | embedding, popularity, freshness, category, availability | read for every candidate; small enough to cache |
| Item neighbours | top-100 co-visited items per item (60 GB) | rebuilt daily or hourly, served from memory |
| ANN index | item embeddings clustered into lists | rebuilt with each model; one copy per retrieval server |
| Seen and blocked items | per user | a filter (a set, or a Bloom filter for very long histories) |

## 7. Step 5: the high-level design
> **In one line:** a request fans out to several candidate sources, merges them, ranks them and filters them; events flow back into features and models.
>
> **Picture:** several shop assistants each pulling books from their own section, a senior assistant choosing from the pile, and a clerk writing down what the customer did.

```
client ──> API gateway ──> Recommendation service
                             │ 1. read user features (recent items, embedding)
                             │ 2. candidate sources, in parallel, each ~5 ms:
                             │      co-visitation of recent items · ANN on the user embedding
                             │      popular in the user's region and topics · new items (exploration) · follows
                             │ 3. merge and dedupe (~2,000) → filter seen, blocked, unavailable
                             │ 4. ranking model on ~1,000 (features joined) → scores
                             │ 5. re-rank: diversity, freshness, business rules, exploration slots → 20 items
                             └─> response with request_id
client events ──> event collector ──> stream (Kafka-like) ──> stream jobs: recent items, counters (seconds)
                                                       └──> data lake ──> daily: co-visitation, embeddings, ranking model, ANN index
```

- **Every source is optional:** if ANN times out, the others still fill the page; if everything fails, serve cached popular items.
- **Streaming for the session, batch for the models:** "you just watched X" must change the next page in seconds (recent items via the stream); the model itself is retrained daily.
- **Training and serving must compute features the same way,** ideally with the same code, or the model sees different numbers in production than in training (training-serving skew).

## 8. Deep dive: where candidates come from
> **In one line:** compare sources on what the user really did next, not on how plausible they look.
>
> **Picture:** testing each assistant by whether the book they'd have handed over is the one the customer actually picked up next.

The program generates 20,000 items in 40 topics with Zipf popularity inside each topic, and 10,000 users with 1–3 favourite topics whose sessions stay on a topic for a while; 20% are newcomers with only 1–2 clicks. Each user's last click is held out. Every method recommends 20 items the user hasn't seen, and scores a hit if the held-out item is among them.

```java
import java.util.*;
public class CoVisit {                                                          // candidate generation on synthetic users: popularity vs co-visitation, measured on a held-out click
    static final int ITEMS = 20_000, TOPICS = 40, PER = ITEMS / TOPICS, USERS = 10_000, K = 20, WINDOW = 5;
    static double[] zipf = new double[PER];                                     // cumulative Zipf(1) weights inside a topic
    static int pick(Random r, int topic) { double x = r.nextDouble() * zipf[PER - 1]; int lo = 0, hi = PER - 1; while (lo < hi) { int m = (lo + hi) / 2; if (zipf[m] < x) lo = m + 1; else hi = m; } return topic * PER + lo; }
    public static void main(String[] a) {
        double c = 0; for (int i = 0; i < PER; i++) { c += 1.0 / (i + 1); zipf[i] = c; }
        Random r = new Random(55); List<int[]> hist = new ArrayList<>();
        for (int u = 0; u < USERS; u++) {
            int nt = 1 + r.nextInt(3); int[] fav = new int[nt]; for (int i = 0; i < nt; i++) fav[i] = r.nextInt(TOPICS);
            int len = r.nextDouble() < 0.2 ? 2 + r.nextInt(2) : 5 + r.nextInt(36);   // 20% are newcomers with 1-2 events before the test
            LinkedHashSet<Integer> h = new LinkedHashSet<>(); int topic = fav[0];
            while (h.size() < len) { if (r.nextDouble() < 0.3) topic = r.nextDouble() < 0.9 ? fav[r.nextInt(nt)] : r.nextInt(TOPICS); h.add(pick(r, topic)); }   // sessions stay on a topic for a while
            hist.add(h.stream().mapToInt(Integer::intValue).toArray());
        }
        int[] pop = new int[ITEMS]; List<Map<Integer, Integer>> co = new ArrayList<>(); for (int i = 0; i < ITEMS; i++) co.add(new HashMap<>());
        long pairs = 0;
        for (int[] h : hist) for (int i = 0; i < h.length - 1; i++) {           // training: everything except each user's last item
            pop[h[i]]++;
            for (int j = Math.max(0, i - WINDOW); j < i; j++) { co.get(h[j]).merge(h[i], 1, Integer::sum); co.get(h[i]).merge(h[j], 1, Integer::sum); pairs++; }
        }
        Integer[] byPop = new Integer[ITEMS]; for (int i = 0; i < ITEMS; i++) byPop[i] = i; Arrays.sort(byPop, (x, y) -> pop[y] != pop[x] ? pop[y] - pop[x] : x - y);
        Set<Integer> top1 = new HashSet<>(Arrays.asList(byPop).subList(0, ITEMS / 100));
        int unseen = 0; for (int[] h : hist) if (pop[h[h.length - 1]] == 0) unseen++;
        System.out.printf("%,d items in %d topics, %,d users; training: %,d events, %,d co-visit pairs (window %d); each user's last item is held out%n", ITEMS, TOPICS, USERS, Arrays.stream(pop).sum(), pairs, WINDOW);
        int fresh = 0; for (int[] h : hist) if (h.length - 1 <= 2) fresh++;
        System.out.printf("held-out items never seen in training: %,d of %,d (no method that learns from clicks can find them); newcomers with 1-2 training events: %,d%n", unseen, USERS, fresh);
        String[] names = {"most popular overall", "co-visitation counts", "damped: count / sqrt(pop of candidate)", "cosine: count / sqrt(pop x pop)"};
        System.out.printf("%-40s %9s %15s %9s %15s %12s%n", "top-20 candidates by", "recall@20", "newcomers (<=2)", "coverage", "slots on top 1%", "short lists");
        for (int m = 0; m < 4; m++) {
            int hit = 0, newHit = 0, newcomers = 0, slots = 0, topSlots = 0, shortLists = 0; Set<Integer> shown = new HashSet<>();
            for (int[] h : hist) {
                int n = h.length - 1, target = h[n]; Set<Integer> seen = new HashSet<>(); for (int i = 0; i < n; i++) seen.add(h[i]);
                List<Integer> recs = new ArrayList<>();
                if (m > 0) {
                    Map<Integer, Double> score = new HashMap<>();
                    for (int i = Math.max(0, n - WINDOW); i < n; i++) for (var e : co.get(h[i]).entrySet()) {
                        if (seen.contains(e.getKey())) continue;
                        double s = m == 1 ? e.getValue() : m == 2 ? e.getValue() / Math.sqrt(pop[e.getKey()]) : e.getValue() / Math.sqrt((double) pop[h[i]] * pop[e.getKey()]);
                        score.merge(e.getKey(), s, Double::sum);
                    }
                    List<Map.Entry<Integer, Double>> l = new ArrayList<>(score.entrySet());
                    l.sort((x, y) -> !x.getValue().equals(y.getValue()) ? Double.compare(y.getValue(), x.getValue()) : x.getKey() - y.getKey());
                    for (int i = 0; i < Math.min(K, l.size()); i++) recs.add(l.get(i).getKey());
                }
                if (m == 0) for (int i = 0; recs.size() < K && i < ITEMS; i++) if (!seen.contains(byPop[i]) && !recs.contains(byPop[i])) recs.add(byPop[i]);
                if (recs.size() < K) shortLists++;                                    // fewer than K candidates: fill from popular items in production
                if (recs.contains(target)) hit++;
                if (n <= 2) { newcomers++; if (recs.contains(target)) newHit++; }
                for (int x : recs) { shown.add(x); slots++; if (top1.contains(x)) topSlots++; }
            }
            System.out.printf("%-40s %8.1f%% %14.1f%% %8.1f%% %14.1f%% %,12d%n", names[m], 100.0 * hit / USERS, 100.0 * newHit / newcomers, 100.0 * shown.size() / ITEMS, 100.0 * topSlots / Math.max(1, slots), shortLists);
        }
    }
}
```

Real output (JDK 21):

```text
20,000 items in 40 topics, 10,000 users; training: 172,789 events, 730,407 co-visit pairs (window 5); each user's last item is held out
held-out items never seen in training: 159 of 10,000 (no method that learns from clicks can find them); newcomers with 1-2 training events: 2,043
top-20 candidates by                     recall@20 newcomers (<=2)  coverage slots on top 1%  short lists
most popular overall                          3.3%            6.1%      0.1%          100.0%            0
co-visitation counts                         30.5%           38.5%     25.3%           19.2%           74
damped: count / sqrt(pop of candidate)       22.9%           26.2%     82.7%           13.8%           74
cosine: count / sqrt(pop x pop)              19.7%           25.1%     91.9%           12.9%           74
```

**What it shows:**
- **Popularity alone is a poor recommender:** 3.3% recall, all slots on the top 1% of items, 0.1% of the catalogue shown. It is still the right fallback for a user with no history at all.
- **Co-visitation of recent items is strong and cheap:** 30.5%, and 38.5% even for newcomers with 1–2 clicks, because the next click is often in the same session's topic. "Cold start" is mostly a problem for the first click, not the second.
- **Raw counts favour popular items:** popular items co-occur with everything. Dividing by popularity (cosine) showed 91.9% of the catalogue and put only 12.9% of slots on the top 1%, but found fewer held-out clicks (19.7%). The damped version sits between them (22.9% and 82.7%). In this simulation, held-out clicks themselves follow popularity, so offline recall rewards popular recommendations. Whether diversity is worth that recall is a product decision, measured online.
- **159 held-out items had never been clicked in training:** no method that learns from clicks can recommend them. That is the item cold-start problem, and section 9 is about it.
- **74 users had fewer than 20 co-visitation candidates:** in production, other sources (popular, embeddings) fill the list.

## 9. Deep dive: feedback loops, exploration and new items
> **In one line:** the system learns only from what it chose to show, so a system that never takes chances never finds anything better.
>
> **Picture:** an assistant who only ever hands out last year's bestsellers, and so never learns that a new book is better.

A catalogue of 1,000 items with hidden click rates (most between 1% and 2%, a few up to 5%), only 100 of them with history. Each round, 1,000 pages of 10 slots are filled by a policy, and clicks are drawn from the true rates. At round 50, 20 new items with a 7% click rate (better than any old one) arrive with no history.

```java
import java.util.*;
public class FeedbackLoop {                                                     // a recommender learns from its own impressions: exploit, explore, and new items
    static final int OLD = 1_000, NEW = 20, ROUNDS = 100, PAGES = 1_000, SLOTS = 10, BATCH = 100, LAUNCH = 50;
    static double gamma(Random r, double k) {                                   // Marsaglia-Tsang, for k >= 1
        double d = k - 1.0 / 3, c = 1 / Math.sqrt(9 * d);
        while (true) { double x = r.nextGaussian(), v = 1 + c * x; if (v <= 0) continue; v = v * v * v; double u = r.nextDouble();
            if (Math.log(u) < 0.5 * x * x + d - d * v + d * Math.log(v)) return d * v; }
    }
    public static void main(String[] a) {
        String[] names = {"oracle (knows true CTR)", "most clicks so far", "greedy on estimated CTR", "epsilon-greedy (1 of 10 slots random)", "Thompson sampling"};
        System.out.printf("%,d items (100 established with history, the rest never shown), %d rounds of %,d pages x %d slots; at round %d, %d new items better than any old one arrive%n", OLD, ROUNDS, PAGES, SLOTS, LAUNCH, NEW);
        System.out.printf("%-40s %8s %13s %22s %20s%n", "policy", "CTR", "items shown", "new items' impressions", "first new in top 10");
        for (int p = 0; p < 5; p++) {
            Random world = new Random(5), pol = new Random(55 + p);
            int n = OLD + NEW; double[] ctr = new double[n]; long[] imp = new long[n], clk = new long[n];
            for (int i = 0; i < OLD; i++) { double u = world.nextDouble(); ctr[i] = 0.01 + 0.04 * u * u * u; }
            for (int i = OLD; i < n; i++) ctr[i] = 0.07;
            for (int i = 0; i < 100; i++) { imp[i] = 2_000; clk[i] = Math.round(2_000 * ctr[i]); }   // established items' past
            long totalImp = 0, totalClk = 0, newImp = 0, lateImp = 0; int firstNew = -1; boolean[] shown = new boolean[n];
            for (int round = 0; round < ROUNDS; round++) {
                int live = round >= LAUNCH ? n : OLD;
                for (int b = 0; b < PAGES / BATCH; b++) {
                    double[] score = new double[live];
                    for (int i = 0; i < live; i++) score[i] = switch (p) {
                        case 0 -> ctr[i];
                        case 1 -> clk[i];
                        case 4 -> { double x = gamma(pol, clk[i] + 1), y = gamma(pol, imp[i] - clk[i] + 49); yield x / (x + y); }
                        default -> (clk[i] + 1.0) / (imp[i] + 50);              // prior mean 0.02
                    };
                    Integer[] ids = new Integer[live]; for (int i = 0; i < live; i++) ids[i] = i;
                    final double[] sc = score; Arrays.sort(ids, (x, y) -> sc[x] != sc[y] ? Double.compare(sc[y], sc[x]) : x - y);
                    if (firstNew < 0) for (int s = 0; s < SLOTS; s++) if (ids[s] >= OLD) { firstNew = round; break; }
                    for (int pg = 0; pg < BATCH; pg++) {
                        Set<Integer> page = new LinkedHashSet<>(); for (int s = 0; s < (p == 3 ? SLOTS - 1 : SLOTS); s++) page.add(ids[s]);
                        while (page.size() < SLOTS) page.add(pol.nextInt(live));  // the exploration slot
                        for (int i : page) { imp[i]++; shown[i] = true; totalImp++; if (i >= OLD) newImp++; if (round >= LAUNCH) lateImp++;
                            if (world.nextDouble() < ctr[i]) { clk[i]++; totalClk++; } }
                    }
                }
            }
            int nShown = 0; for (boolean s : shown) if (s) nShown++;
            System.out.printf("%-40s %7.2f%% %,6d of %,d %21.1f%% %20s%n", names[p], 100.0 * totalClk / totalImp, nShown, n, 100.0 * newImp / lateImp, firstNew < 0 ? "never" : "round " + firstNew);
        }
    }
}
```

Real output (JDK 21):

```text
1,000 items (100 established with history, the rest never shown), 100 rounds of 1,000 pages x 10 slots; at round 50, 20 new items better than any old one arrive
policy                                        CTR   items shown new items' impressions  first new in top 10
oracle (knows true CTR)                     5.97%     20 of 1,020                 100.0%             round 50
most clicks so far                          4.52%     10 of 1,020                   0.0%                never
greedy on estimated CTR                     4.50%     14 of 1,020                   0.0%                never
epsilon-greedy (1 of 10 slots random)       4.72%  1,020 of 1,020                  19.7%             round 62
Thompson sampling                           5.25%    930 of 1,020                  98.2%             round 50
```

**What it shows:**
- **Greedy policies lock in:** "most clicks" and "highest estimated rate" kept showing the 100 established items; the new items' estimate stayed at the prior (2%), below the best established items (up to about 5%), so they were never shown and never learned about. Their 0.0% is the rich-get-richer loop.
- **A little randomness helps a little:** one random slot in ten showed every item at least once and got a new item into the top 10 by round 62, but spent 10% of slots on mostly bad items.
- **Thompson sampling explores where it is uncertain:** it showed a new item in the top 10 in the launch round and gave new items 98.2% of impressions afterwards, with the best click rate after the oracle. It still spent some impressions on 930 different items to learn about them.
- **In production, as I know it:** new items get a guaranteed "boost" or exploration slots; item content (title, category, an embedding from the video itself) predicts a click rate before any clicks; and logged data is corrected for what was shown and where (position bias), for example by also logging the probability of each choice.

## 10. Deep dive: finding nearest embeddings fast (timed)
> **In one line:** cluster the item vectors once, and per request search only the few clusters closest to the user.
>
> **Picture:** a library sorted into 256 sections: go to the 4 sections that match your taste, not along every shelf.

100,000 item vectors in 32 dimensions, clustered around 200 topics, and 300 user vectors mixing two topics. The IVF index runs k-means (5 iterations on a 10% sample) to get 256 centroids, and puts every item in the list of its nearest centroid. A query scores the 256 centroids, picks the best `probe` lists and scores only their items. Recall is measured against the exact top 10.

```java
import java.util.*;
public class RecCost {                                                          // candidate retrieval: an exact scan vs an inverted-file (IVF) index, timed
    static final int N = 100_000, D = 32, TOPICS = 200, LISTS = 256, Q = 300, K = 10;
    static float dot(float[] a, int ai, float[] b, int bi) { float s = 0; for (int d = 0; d < D; d++) s += a[ai + d] * b[bi + d]; return s; }
    static int[] topK(float[] items, int[] which, int count, float[] q, int qi) {        // the K best of `count` candidates by dot product
        int[] best = new int[K]; float[] bs = new float[K]; Arrays.fill(bs, Float.NEGATIVE_INFINITY); Arrays.fill(best, -1);
        for (int c = 0; c < count; c++) { int i = which == null ? c : which[c]; float s = dot(items, i * D, q, qi);
            if (s > bs[K - 1] || (s == bs[K - 1] && best[K - 1] >= 0 && i < best[K - 1])) { int p = K - 1; while (p > 0 && (s > bs[p - 1] || (s == bs[p - 1] && i < best[p - 1]))) { bs[p] = bs[p - 1]; best[p] = best[p - 1]; p--; } bs[p] = s; best[p] = i; } }
        return best;
    }
    public static void main(String[] a) {
        Random r = new Random(55); float[] topic = new float[TOPICS * D], items = new float[N * D], qs = new float[Q * D];
        for (int i = 0; i < topic.length; i++) topic[i] = (float) r.nextGaussian();
        for (int i = 0; i < N; i++) { int t = r.nextInt(TOPICS); for (int d = 0; d < D; d++) items[i * D + d] = topic[t * D + d] + 0.6f * (float) r.nextGaussian(); }
        for (int q = 0; q < Q; q++) { int t1 = r.nextInt(TOPICS), t2 = r.nextInt(TOPICS); for (int d = 0; d < D; d++) qs[q * D + d] = 0.7f * topic[t1 * D + d] + 0.3f * topic[t2 * D + d] + 0.3f * (float) r.nextGaussian(); }
        // build: k-means on a 10% sample, 5 iterations, then put every item in its nearest list
        float[] cent = new float[LISTS * D]; for (int c = 0; c < LISTS; c++) System.arraycopy(items, r.nextInt(N) * D, cent, c * D, D);
        int sample = N / 10;
        for (int it = 0; it < 5; it++) { float[] sum = new float[LISTS * D]; int[] cnt = new int[LISTS];
            for (int i = 0; i < sample; i++) { int c = nearest(cent, items, i * 10 * D); cnt[c]++; for (int d = 0; d < D; d++) sum[c * D + d] += items[i * 10 * D + d]; }
            for (int c = 0; c < LISTS; c++) if (cnt[c] > 0) for (int d = 0; d < D; d++) cent[c * D + d] = sum[c * D + d] / cnt[c]; }
        List<List<Integer>> lists = new ArrayList<>(); for (int c = 0; c < LISTS; c++) lists.add(new ArrayList<>());
        for (int i = 0; i < N; i++) lists.get(nearest(cent, items, i * D)).add(i);
        int[][] inv = new int[LISTS][]; for (int c = 0; c < LISTS; c++) inv[c] = lists.get(c).stream().mapToInt(Integer::intValue).toArray();
        int[][] exact = new int[Q][]; for (int q = 0; q < Q; q++) exact[q] = topK(items, null, N, qs, q * D);
        System.out.printf("%,d items and %d queries, %d dimensions, clustered around %d topics; IVF with %d lists (k-means on a 10%% sample); times are the median of 5 trials after 2 warm-ups%n", N, Q, D, TOPICS, LISTS);
        System.out.printf("%-24s %12s %18s %10s%n", "retrieval", "us/query", "items scored/query", "recall@10");
        double exactUs = time(() -> { for (int q = 0; q < Q; q++) sinkAdd(topK(items, null, N, qs, q * D)[0]); }) / Q;
        System.out.printf("%-24s %12.1f %,18d %9.1f%%%n", "exact scan", exactUs, N, 100.0);
        for (int probe : new int[]{1, 4, 16}) {
            int[] scored = new int[1]; double rec = 0;
            for (int q = 0; q < Q; q++) { int[] cand = candidates(cent, inv, qs, q * D, probe); scored[0] += cand.length;
                int[] got = topK(items, cand, cand.length, qs, q * D); Set<Integer> e = new HashSet<>(); for (int x : exact[q]) e.add(x); for (int x : got) if (e.contains(x)) rec++; }
            double us = time(() -> { for (int q = 0; q < Q; q++) { int[] cand = candidates(cent, inv, qs, q * D, probe); sinkAdd(topK(items, cand, cand.length, qs, q * D)[0]); } }) / Q;
            System.out.printf("%-24s %12.1f %,18d %9.1f%%%n", "IVF, probe " + probe + " of " + LISTS, us, scored[0] / Q, 100.0 * rec / (Q * K));
        }
        System.out.printf("one %d-dimension dot product in the exact scan: %.1f ns%n", D, exactUs * 1000 / N);
    }
    static long sink; static void sinkAdd(int x) { sink += x; }
    static int nearest(float[] cent, float[] v, int vi) { int b = 0; float bd = Float.MAX_VALUE; for (int c = 0; c < LISTS; c++) { float s = 0; for (int d = 0; d < D; d++) { float x = cent[c * D + d] - v[vi + d]; s += x * x; } if (s < bd) { bd = s; b = c; } } return b; }
    static int[] candidates(float[] cent, int[][] inv, float[] q, int qi, int probe) {   // the lists whose centroids score highest for the query
        Integer[] cs = new Integer[LISTS]; float[] sc = new float[LISTS]; for (int c = 0; c < LISTS; c++) { cs[c] = c; sc[c] = dot(cent, c * D, q, qi); }
        Arrays.sort(cs, (x, y) -> Float.compare(sc[y], sc[x])); int n = 0; for (int i = 0; i < probe; i++) n += inv[cs[i]].length;
        int[] out = new int[n]; int k = 0; for (int i = 0; i < probe; i++) for (int x : inv[cs[i]]) out[k++] = x; return out;
    }
    static double time(Runnable job) { double[] t = new double[5]; for (int i = -2; i < 5; i++) { long t0 = System.nanoTime(); job.run(); if (i >= 0) t[i] = (System.nanoTime() - t0) / 1e3; } Arrays.sort(t); return t[2]; }
}
```

Real output (JDK 21):

```text
100,000 items and 300 queries, 32 dimensions, clustered around 200 topics; IVF with 256 lists (k-means on a 10% sample); times are the median of 5 trials after 2 warm-ups
retrieval                    us/query items scored/query  recall@10
exact scan                     1102.6            100,000     100.0%
IVF, probe 1 of 256             100.5                432      83.3%
IVF, probe 4 of 256              66.7              1,494      99.5%
IVF, probe 16 of 256            205.0              5,970     100.0%
one 32-dimension dot product in the exact scan: 11.0 ns
```

**Over 7 runs:**
- **Exact scan:** 1,049.3–1,146.3 µs per query; 10.5–11.5 ns per dot product.
- **IVF, probe 4:** 66.7–74.2 µs (15.0–16.5x faster), scoring 1,494 items, with 99.5% recall. **Probe 16:** 196.9–228.1 µs and 100% recall here, scoring 5,970.
- **Probe 1** found only 83.3% of the exact top 10, and it wasn't reliably faster than probe 4 (65.5–103.2 µs; faster in 2 of 7 runs): both are dominated by scoring and sorting the 256 centroids. With 50 million items, the lists are bigger and the probe count matters more.
- **The knobs:** more lists (smaller lists, but more centroids to score), more probes (better recall, slower), and compressing vectors (product quantisation) to fit more in memory, as libraries such as FAISS do, as I know them. HNSW graphs are the other common choice: faster at high recall, more memory, slower to build.
- **Recall@10 of 99.5% against the exact answer is not 99.5% of user value:** the exact top 10 by dot product is itself only a candidate list for the ranker.

## 11. Ranking and re-ranking
> **In one line:** the ranker predicts several outcomes and combines them; the re-ranker makes the page good as a whole.
>
> **Picture:** the senior assistant scoring each book, then arranging the 20 so they aren't all the same author.

- **Ranking model:** features of the user, the item and the context (time, device, position) → predicted probabilities of click, long watch, like, purchase, dismiss. Common models are gradient-boosted trees or neural networks, as I know them.
- **Combining objectives:** a weighted score (for example the expected watch time minus a penalty for dismissal). Optimising clicks alone rewards clickbait; watch time or satisfaction surveys correct it.
- **Re-ranking rules:** at most 2 items per creator or category in a row, some fresh items, exploration slots (section 9), and removal of near-duplicates.
- **Latency budget (about 100 ms):** features 10 ms, candidates 15 ms in parallel, ranking 30–40 ms on 1,000 items, re-ranking and filters 5 ms, the rest network.

## 12. The data pipeline: logging, features, training
> **In one line:** the logs decide what the models can learn.
>
> **Picture:** the notebook: if it only records sales and not what was on the table, you can't tell a bad book from an unseen one.

- **Log impressions, not only clicks,** with position and `request_id`, so a non-click is a negative example and position bias can be corrected.
- **Join events to the features as they were at serving time** (log them, or reconstruct them "as of" the timestamp); joining today's features to last week's clicks leaks the future into training.
- **Freshness:** recent items and counters via a stream (seconds); embeddings and models daily; item neighbours hourly or daily.
- **Training data is biased by the old model:** it only contains what the old model showed. Exploration traffic (section 9) is also the least biased training data.

## 13. Evaluation: offline and online
> **In one line:** offline metrics pick candidates for an experiment; only an A/B test decides.
>
> **Picture:** testing assistants on past receipts, then letting the best two serve real customers side by side.

- **Offline:** recall@K and ranking metrics (NDCG) on held-out events, as in section 8. Cheap, but biased towards whatever the old system showed.
- **Online A/B test:** split users randomly, compare watch time, retention and dismissals over weeks, and guard against novelty effects. The experiment platform is feature flags plus metrics ([Day 37](day-37-feature-flags-remote-config.md)).
- **Guardrails:** latency, coverage, the share of new items and creators, and complaints, not only the main metric.

## 14. Privacy, safety and abuse
> **In one line:** a recommender amplifies whatever it is fed, including what it shouldn't.
>
> **Picture:** the assistant who must not recommend what the customer asked never to see again, or what spammers paid fake customers to buy.

- **User control:** "not interested", clearing history, and pausing personalisation, all applied immediately.
- **Sensitive inferences:** don't target on health, religion or similar categories; minimise and expire raw history.
- **Manipulation:** fake views and clicks inflate co-visitation and popularity; filter bots, and weight trusted signals (purchases, long watches) over cheap ones.
- **Harmful content:** policy filters before ranking, and limits on amplifying borderline items.

## 15. Failures
> **In one line:** degrade to less personal, never to empty.
>
> **Picture:** when the senior assistant is out, hand out the shop's bestsellers.

| Failure | Effect | Mitigation |
|---|---|---|
| Feature store slow | no user history | a timeout; rank with item features only |
| ANN or co-visitation source times out | fewer candidates | other sources fill; per-source timeouts and budgets |
| Ranking service down | no scores | serve candidates in source order, or cached popular lists |
| Bad model deployed | engagement drops | canary rollout with automatic metric checks; keep the previous model to roll back |
| Event pipeline lagging | stale session updates | read recent items from the client's request as a fallback |
| Feedback loop to one topic | narrowing feeds | diversity rules, exploration, and monitoring coverage |

## 16. Java built-ins used today, explained
> **In one line:** the few JDK pieces the four programs use.
>
> **Picture:** the shop's tools.

- **`float[]` in one flat array** (`items[i * D + d]`) for vectors: no object per vector, and memory laid out for a fast scan.
- **`HashMap.merge`** for co-visitation counts, and **`Arrays.sort` with a comparator** over `Integer[]` ids for ranking.
- **`Random.nextGaussian`** for synthetic vectors, and a Marsaglia-Tsang gamma sampler for Thompson sampling's Beta draws (Beta = X ÷ (X + Y) for two gamma draws).
- **`System.nanoTime`** with warm-ups and the median of 5 trials for the retrieval timings.

## 17. Common mistakes
> **In one line:** designs that look personal and quietly aren't.
>
> **Picture:** an assistant who recommends whatever sold most last year to everyone.

- Ranking every item, or precomputing every user's list daily.
- Logging clicks without impressions and positions.
- Judging only by offline recall: it rewards popular items (section 8).
- No exploration: new items never get shown (section 9).
- Training on features computed differently from serving (skew), or joined with future data (leakage).
- No fallback: an empty home page when one dependency fails.
- Applying "not interested" only after the next training run.

## 18. Every-corner checklist
> **In one line:** what to cover before the interviewer asks.
>
> **Picture:** the shop's opening checklist.

- New user with zero history: popular in their region and language, then onboarding choices.
- New item: content features, exploration slots, a boost for a limited time.
- A user who watched one thing once: session-based co-visitation (section 8).
- Repeat consumption (music, groceries) vs once-only (movies): whether to filter seen items.
- Very popular items: cap their share, or normalise (section 8).
- Multiple sources disagreeing: merge, dedupe, and let the ranker decide.
- Region, rights, age limits, and availability: filters after retrieval.
- Latency budget per stage, with a timeout for each.
- Experiments, guardrails and rollback for every model.

## 19. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **Why two stages?** Ranking every item costs 1,000 s per request; candidate generation cuts 50M to about 1,000 in milliseconds, and ranking those takes about 20 ms.
2. **Where do candidates come from?** Co-visitation of recent items, embedding nearest neighbours, popular in region and topic, follows and subscriptions, and new items for exploration.
3. **How do you find the nearest embeddings among millions?** An ANN index; IVF probing 4 of 256 lists kept 99.5% recall while scoring 1.5% of the items, 15.0–16.5x faster than a scan.
4. **New user?** Popular items for their context, then their first clicks: co-visitation found 38.5% for users with 1–2 clicks against 6.1% for popularity.
5. **New item?** Content features and exploration; without exploration, greedy policies never showed 20 better new items.
6. **What is popularity bias, and does fixing it help?** Raw co-visitation put 19.2% of slots on the top 1% and showed 25.3% of the catalogue; normalising showed 91.9% but recall fell from 30.5% to 19.7%. Decide with an A/B test.
7. **Precompute or online?** Online for the list (fresh, no waste on absent users); precompute neighbours, embeddings and indexes.
8. **How do you evaluate?** Offline recall and NDCG to choose candidates, then an online A/B test with guardrails.
9. **What do you log?** Impressions with position and `request_id`, then clicks, watch time and dismissals joined to them.
10. **How do you keep it fresh within a session?** Stream the recent items into the user's features within seconds, and use them as co-visitation seeds.

## 20. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the product review on Monday morning.

1. **Creators complain their new videos get no views for days.** No exploration for new items (section 9): add exploration slots or a content-based prior, and monitor new items' share of impressions.
2. **A new model wins offline but loses the A/B test.** Offline data is biased towards the old model's choices, or the model optimises clicks rather than satisfaction; check the guardrail metrics and the training labels.
3. **Home-page latency p99 doubled.** Find the slow stage: an ANN index that grew, a ranking model that got bigger, or a feature-store timeout; set per-stage budgets.
4. **Feeds became all one topic for many users.** A feedback loop; add diversity rules and exploration, and track coverage.
5. **A bot farm pushed one product into "also bought" everywhere.** Filter bots, weight purchases over views, and cap any one item's share.
6. **The recommendation service is down during a sale.** Serve cached popular lists per region and category; the page must never be empty.

## 21. Quick revision
- Two stages: cheap candidates (about 1,000), then an expensive ranker.
- Sources: co-visitation, embeddings with ANN, popular, follows, new items.
- Co-visitation 30.5% vs popularity 3.3%; normalising trades recall for coverage.
- Explore, or new items are never shown; Thompson sampling did best here.
- IVF probe 4 of 256: 99.5% recall, 1.5% of the items scored.
- Log impressions with positions; watch training-serving skew.
- Offline metrics to shortlist, A/B tests to decide; always a popular fallback.

**Practice:** [Day 55 practice problems](day-55-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems checked against independent Python versions.
