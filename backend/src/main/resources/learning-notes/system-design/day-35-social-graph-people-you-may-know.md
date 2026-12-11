# System Design Day 35: Design a Social Graph with "People You May Know" (requirements, estimates for 1 billion users and 100 billion friendships, friend requests that write two lists, adjacency lists vs a graph database, degree skew measured on a 20,000-user synthetic graph where the top 1 % of users cause 31.7 % of friends-of-friends work, sharding by user hash vs by community (94.3 % vs 49.3 % of friendships crossing shards), People You May Know tested on hidden friendships (Adamic-Adar 380 vs mutual friends 341 vs random 1), skipping very popular friends to save work, privacy checks, caching and failures)

**Goal:**
- Design the social graph behind a network like Facebook or LinkedIn: friend requests, friend lists, "are we friends?", mutual friends, and **People You May Know (PYMK)**.
- Be able to explain the hard parts: **storing edges** so both directions are fast, **degree skew** (a few users with huge friend lists make some queries far more expensive), **sharding** a graph (friends are rarely on the same machine), **friends-of-friends** at scale, and **ranking** candidates.
- Ready for: "Design Facebook's friend graph", "Design LinkedIn connections and degrees", "Design People You May Know", "How do you shard a graph?", "How do you compute mutual friends quickly?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries. They are **simulations with fixed seeds on a synthetic graph** (20,000 made-up users in 200 communities, grown by "people link to popular people, and to friends of friends"), so their numbers are exact and repeatable (the same md5 on 3 runs each) but describe the toy graph, not a real network. Real networks are much larger and more skewed, so treat the numbers as directions, not sizes.
- Descriptions of real systems (Facebook's TAO, LinkedIn's graph services, graph databases) are **as I know them, not run here**.
- Builds on [Day 4](day-04-databases-at-scale.md) (sharding), [Day 3](day-03-caching.md) (caching), [Day 13](day-13-news-feed.md) (fan-out and celebrities), [Day 24](day-24-distributed-key-value-store.md) (key-value storage) and [Day 33](day-33-content-delivery-network.md) (consistent hashing).

---

## 1. The problem
> **In one line:** store who is friends with whom for a billion people, answer "who are my friends?" and "are we friends?" in milliseconds, and suggest people you probably know.
>
> **Picture:** a giant school yearbook where every pupil has drawn lines to their friends, and a helper who suggests "you and Ravi have 12 friends in common".

- **Reads dominate:** friend lists and friendship checks happen on almost every page (who can see this post?).
- **Writes are small but touch two people:** a friendship is one fact stored in two places.
- **Some questions grow fast:** friends of friends is about degree², and a few people have huge friend lists.

## 2. Key definitions
> **In one line:** the vocabulary of graphs.
>
> **Picture:** dots and lines on the yearbook's back page.

| Term | Meaning |
|---|---|
| Node (vertex) | a user (or a page, a group) |
| Edge | a relationship; **undirected** for friendship, **directed** for following |
| Degree | how many edges a node has (its number of friends) |
| Adjacency list | for each node, the list of its neighbours; the usual way to store a sparse graph |
| 2-hop neighbourhood | friends of friends who aren't already friends: PYMK's candidates |
| Mutual friends | friends two users share |
| Adamic-Adar | a score: sum over mutual friends z of 1 / log(degree of z); a shared friend with few friends counts more |
| Degree skew | most users have few friends, a few have very many (a long tail) |
| Triadic closure | if A–B and B–C are friends, A–C are likely to become friends |
| Edge cut | the share of edges whose two ends sit on different shards |
| Hot shard | a shard that gets far more load than others, often because of one celebrity |
| precision@10 | of 10 suggestions, the share that were right |

## 3. Step 1: requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the yearbook's rules on its inside cover.

**Functional:**
- Send, accept, decline and cancel friend requests; unfriend; block.
- List a user's friends (paged, newest first or by name); count them.
- Check whether two users are friends (used by privacy checks everywhere).
- Mutual friends between two users, with a count.
- People You May Know: up to 20 suggestions, refreshed at least daily, never including friends, blocked users or people already declined.

**Non-functional:** friend list and friendship check in under ~10 ms at p99; PYMK in under ~200 ms (or precomputed); very high availability for reads; a friendship eventually visible from both sides within seconds; blocks take effect immediately.

**Out of scope (say so):** the news feed ([Day 13](day-13-news-feed.md)), messaging ([Day 12](day-12-chat-app.md)), groups and pages, search, ads.

## 4. Step 2: estimates
> **In one line:** the graph itself is small enough to keep in memory; the work is in reads and in friends of friends.
>
> **Picture:** a yearbook that fits on a shelf, but a helper who must flip through thousands of pages for each suggestion.

```java
// Back-of-envelope numbers for a social graph with 1 billion users. Every input is an assumption, printed with the result.
public class GraphEstimates {
    public static void main(String[] a) {
        double users = 1e9, avgFriends = 200, dau = 0.5, sec = 86_400;
        double edges = users * avgFriends / 2, rows = edges * 2, rowBytes = 16, overhead = 2;
        System.out.printf("friendships: %,.0f users x %.0f friends / 2 = %,.0f undirected edges; stored both ways: %,.0f rows%n", users, avgFriends, edges, rows);
        System.out.printf("adjacency storage: %,.0f rows x %.0f B (two 8-byte ids) x %.0f (indexes, timestamps, overhead) = %,.1f TB; x3 replicas = %,.1f TB%n", rows, rowBytes, overhead, rows * rowBytes * overhead / 1e12, 3 * rows * rowBytes * overhead / 1e12);
        System.out.printf("so the whole graph fits in the RAM of a modest cluster: at 256 GB per machine, %,.0f machines hold one copy%n", Math.ceil(rows * rowBytes * overhead / 256e9));
        double checks = users * dau * 100;
        System.out.printf("\"are A and B friends?\" (privacy checks while showing content): %,.0f daily users x 100 = %,.0f a day = %,.0f per second on average%n", users * dau, checks, checks / sec);
        System.out.printf("friend list reads: %,.0f daily users x 10 = %,.0f per second on average%n", users * dau, users * dau * 10 / sec);
        double fof = avgFriends * avgFriends;
        System.out.printf("friends of friends, naively: %.0f x %.0f = %,.0f visits per user (before removing duplicates, and much more for users with big friends)%n", avgFriends, avgFriends, fof);
        System.out.printf("PYMK for every user once a day in a batch: %,.0f visits = %,.0f per second if spread over the day%n", users * fof, users * fof / sec);
        System.out.printf("PYMK only for daily users, on request: %,.0f visits a day; precomputing for all users does %.0fx the work of computing for daily users%n", users * dau * fof, 1 / dau);
        double newEdges = users * dau * 0.05;
        System.out.printf("new friendships: if 5%% of daily users add one: %,.0f a day = %,.0f per second; each touches 2 adjacency lists and both users' counts%n", newEdges, newEdges / sec);
    }
}
```

Real output (JDK 21):

```text
friendships: 1,000,000,000 users x 200 friends / 2 = 100,000,000,000 undirected edges; stored both ways: 200,000,000,000 rows
adjacency storage: 200,000,000,000 rows x 16 B (two 8-byte ids) x 2 (indexes, timestamps, overhead) = 6.4 TB; x3 replicas = 19.2 TB
so the whole graph fits in the RAM of a modest cluster: at 256 GB per machine, 25 machines hold one copy
"are A and B friends?" (privacy checks while showing content): 500,000,000 daily users x 100 = 50,000,000,000 a day = 578,704 per second on average
friend list reads: 500,000,000 daily users x 10 = 57,870 per second on average
friends of friends, naively: 200 x 200 = 40,000 visits per user (before removing duplicates, and much more for users with big friends)
PYMK for every user once a day in a batch: 40,000,000,000,000 visits = 462,962,963 per second if spread over the day
PYMK only for daily users, on request: 20,000,000,000,000 visits a day; precomputing for all users does 2x the work of computing for daily users
new friendships: if 5% of daily users add one: 25,000,000 a day = 289 per second; each touches 2 adjacency lists and both users' counts
```

- **Storage is modest:** about 6.4 TB for one copy of all edges, so the hot graph can live in RAM or a cache tier across a few dozen machines. Profiles, photos and posts are much bigger, but they're not the graph.
- **Friendship checks are the busiest call:** hundreds of thousands per second on average, more at peak. They must be served from memory.
- **Friends of friends is the expensive part:** tens of thousands of visits per user, so PYMK is usually computed in **batches** (offline) and refreshed incrementally, as I know it, rather than live for every page view.

## 5. Step 3: the API
> **In one line:** a few graph calls behind a social API.
>
> **Picture:** the buttons on a profile page.

```text
POST   /v1/friend-requests            {to}                       -> 201 {requestId}
POST   /v1/friend-requests/{id}/accept                           -> 200   (creates the friendship)
DELETE /v1/friends/{userId}                                      -> 204   (unfriend)
POST   /v1/blocks                     {userId}                   -> 204
GET    /v1/users/{id}/friends?cursor=&limit=50                   -> {friends: [...], nextCursor}
GET    /v1/users/{a}/friends/{b}                                 -> 200 / 404   (are they friends?)
GET    /v1/users/{a}/mutual-friends/{b}?limit=10                 -> {count, sample: [...]}
GET    /v1/me/people-you-may-know?limit=20                       -> [{userId, mutualCount, reason}]
POST   /v1/me/people-you-may-know/{userId}/dismiss               -> 204
```

Internally the graph service exposes `edges(user, type)`, `hasEdge(a, b, type)`, `count(user, type)`, `addEdge`, `removeEdge`, the shape TAO-style systems use, as I know it.

## 6. Step 4: the data model
> **In one line:** one row per direction of each edge, keyed by the owner, so "my friends" is one read on one shard.
>
> **Picture:** each pupil's own page in the yearbook lists their friends; a friendship is written on both pages.

```text
edges        (owner_id, type, other_id, created_at, state)   PRIMARY KEY (owner_id, type, other_id)
                                                              index (owner_id, type, created_at) for "newest friends"
edge_counts  (owner_id, type, count)
requests     (id, from_id, to_id, state: PENDING/ACCEPTED/DECLINED/CANCELLED, created_at)
blocks       (owner_id, blocked_id, created_at)
pymk         (owner_id, candidate_id, score, reasons, computed_at)  -- precomputed suggestions
dismissed    (owner_id, candidate_id, at)
```

- **Both directions:** `(A, FRIEND, B)` and `(B, FRIEND, A)`. Each lives on its owner's shard, so listing either user's friends is a single-shard range read.
- **Counts are stored**, not computed by counting rows each time (a user with 5,000 friends would make every profile view scan 5,000 rows).
- **Why not a graph database?** For one- and two-hop queries on a huge, simple graph, sharded adjacency lists plus a cache scale predictably, as I know it. Graph databases shine for deep, varied traversals on graphs that fit a smaller cluster. Say this trade-off; either can be defended.

## 7. Step 5: the high-level design
> **In one line:** a graph service over a sharded edge store with a big read-through cache, an event stream for changes, and an offline pipeline for PYMK.
>
> **Picture:** a librarian (cache) at the front desk with the most-asked pages photocopied, the archive (edge store) in the back, and a night shift (batch jobs) preparing tomorrow's suggestions.

```text
clients ─► API gateway ─► social API ─► graph service ─┬─► graph cache (edges, counts; read-through, per shard)
                                          │             └─► edge store (sharded by owner_id, replicated)
                                          │                         │ change events (edge added/removed)
                                          │                         ▼
                                          │                 event stream ─► counters, search index, feed, notifications
                                          │                         │
                                          └─► PYMK service ◄── pymk table ◄── offline PYMK jobs (daily + incremental)
```

- **Writes:** accept request → write both edge rows (two shards) and both counts → publish `FriendshipCreated`. §11 covers doing that safely.
- **Reads:** friend lists and friendship checks go to the cache first; a miss loads the owner's edges from their shard.
- **PYMK:** batch jobs compute candidates from friends of friends (plus other signals) and store the top ones per user; the online service filters them at request time (new friends, blocks, dismissals) and adds fresh candidates from recent events.

## 8. Deep dive: degree skew
> **In one line:** most users have a handful of friends, a few have very many, and the few dominate the cost of friends-of-friends queries.
>
> **Picture:** in a school, most pupils have 5 friends, but the head prefect knows everyone, and everyone asking "who do my friends know?" has to read the prefect's whole list.

The synthetic graph used by the next three programs:

```java
import java.util.*;

// A synthetic social graph: 200 communities of 100 users; each new user links to 4 people chosen in proportion to their
// degree (60 % of picks inside their community), and after each link, half the time also to a friend of that person
// (triadic closure). Fixed seed: the same graph every run.
final class G {
    static final int N = 20_000, C = 200, M = 4; final int[] comm = new int[N]; final List<Set<Integer>> adj = new ArrayList<>();
    G(long seed) {
        Random r = new Random(seed); List<List<Integer>> commEnds = new ArrayList<>(); List<Integer> ends = new ArrayList<>();
        for (int c = 0; c < C; c++) commEnds.add(new ArrayList<>());
        for (int v = 0; v < N; v++) { adj.add(new LinkedHashSet<>()); comm[v] = v % C; }
        for (int v = 0; v < N; v++) {
            List<Integer> ce = commEnds.get(comm[v]);
            for (int k = 0; k < M; k++) {
                List<Integer> pool = r.nextDouble() < 0.6 ? ce : ends; if (pool.isEmpty()) continue;
                int t = pool.get(r.nextInt(pool.size())); link(v, t, commEnds, ends);
                if (r.nextDouble() < 0.5 && !adj.get(t).isEmpty()) { List<Integer> nb = new ArrayList<>(adj.get(t)); link(v, nb.get(r.nextInt(nb.size())), commEnds, ends); }
            }
            commEnds.get(comm[v]).add(v); ends.add(v);                          // every user can be picked at least once
        }
    }
    void link(int a, int b, List<List<Integer>> ce, List<Integer> ends) {
        if (a == b || !adj.get(a).add(b)) return; adj.get(b).add(a);
        ce.get(comm[a]).add(a); ce.get(comm[b]).add(b); ends.add(a); ends.add(b);  // more links, more likely to be picked again
    }
    int deg(int v) { return adj.get(v).size(); }
    long edges() { long s = 0; for (Set<Integer> x : adj) s += x.size(); return s / 2; }
    static int pct(int[] sorted, double p) { return sorted[(int) Math.min(sorted.length - 1, Math.floor(p * sorted.length))]; }
}
```

```java
import java.util.*;

// How uneven the synthetic graph is, and what that does to friends-of-friends queries.
public class DegreeSkew {
    public static void main(String[] a) {
        G g = new G(35); int[] d = new int[G.N]; for (int v = 0; v < G.N; v++) d[v] = g.deg(v); int[] s = d.clone(); Arrays.sort(s);
        System.out.printf("graph: %,d users, %,d friendships, average degree %.1f%n", G.N, g.edges(), 2.0 * g.edges() / G.N);
        System.out.printf("degree: median %d, p90 %d, p99 %d, max %d%n", G.pct(s, .5), G.pct(s, .9), G.pct(s, .99), s[s.length - 1]);
        long top = 0, all = 0; for (int i = 0; i < s.length; i++) { all += s[i]; if (i >= s.length - G.N / 100) top += s[i]; }
        System.out.printf("the top 1%% of users by degree hold %.1f%% of all friendship ends%n", 100.0 * top / all);
        Random r = new Random(1); int S = 1000; int[] hop2 = new int[S], scan = new int[S];
        for (int i = 0; i < S; i++) {
            int u = r.nextInt(G.N); Set<Integer> seen = new HashSet<>(); int work = 0;
            for (int f : g.adj.get(u)) for (int x : g.adj.get(f)) { work++; if (x != u && !g.adj.get(u).contains(x)) seen.add(x); }
            hop2[i] = seen.size(); scan[i] = work;
        }
        Arrays.sort(hop2); Arrays.sort(scan);
        System.out.printf("friends of friends (not already friends), %d random users: median %,d, p90 %,d, p99 %,d, max %,d%n", S, G.pct(hop2, .5), G.pct(hop2, .9), G.pct(hop2, .99), hop2[S - 1]);
        System.out.printf("edges scanned to find them: median %,d, p90 %,d, p99 %,d, max %,d (each friend's whole list is read)%n", G.pct(scan, .5), G.pct(scan, .9), G.pct(scan, .99), scan[S - 1]);
        double sq = 0, sqTop = 0; for (int i = 0; i < s.length; i++) { sq += (double) s[i] * s[i]; if (i >= s.length - G.N / 100) sqTop += (double) s[i] * s[i]; }
        System.out.printf("all users' 2-hop scans together read sum(degree^2) = %,.0f entries; the top 1%% of users cause %.1f%% of that work (each of their friends reads their whole list)%n", sq, 100 * sqTop / sq);
    }
}
```

Real output (JDK 21):

```text
graph: 20,000 users, 111,768 friendships, average degree 11.2
degree: median 8, p90 20, p99 53, max 272
the top 1% of users by degree hold 7.0% of all friendship ends
friends of friends (not already friends), 1000 random users: median 147, p90 354, p99 797, max 1,883
edges scanned to find them: median 177, p90 417, p99 1,004, max 2,443 (each friend's whole list is read)
all users' 2-hop scans together read sum(degree^2) = 4,671,142 entries; the top 1% of users cause 31.7% of that work (each of their friends reads their whole list)
```

- **The middle is small, the tail is long:** median degree 8, p99 53, max 272 in this toy graph (real networks have far longer tails, as I know it, with limits such as 5,000 friends and unlimited followers).
- **The tail costs more than its size:** the top 1 % of users hold 7.0 % of friendship ends but cause **31.7 %** of all 2-hop scanning, because each of their friends reads their whole list (the work is the sum of degree², not of degree).
- **Query cost varies widely:** finding friends of friends scanned a median of 177 entries but 2,443 for the worst user in the sample, about 14x more. At real scale the ratio is far larger.
- **Design responses:** cap or sample neighbours with huge degree when expanding (§10), precompute for heavy users, keep celebrity lists in a separate cache tier, and model "follow" (directed, unlimited) separately from "friend".

## 9. Deep dive: sharding a graph
> **In one line:** hashing user ids spreads load evenly but puts almost every friendship across shards; placing communities together cuts that roughly in half here, at the cost of uneven shards.
>
> **Picture:** seating a school in 16 classrooms: by surname (random), almost every pair of friends sits in different rooms; by club, friends sit together, but the biggest club's room is crowded.

```java
import java.util.*;

// Where to put each user's friend list: by a hash of the user id, or by community (friends tend to share one).
// For a 2-hop query, every friend's list must be read: how many shards does one query touch?
public class ShardFanout {
    static int mix(int v) { int h = v * 0x9E3779B1; return (h ^ (h >>> 16)) & 0x7fffffff; }
    public static void main(String[] a) {
        G g = new G(35); int K = 16;
        int[] byHash = new int[G.N], byComm = new int[G.N];
        for (int v = 0; v < G.N; v++) { byHash[v] = mix(v) % K; byComm[v] = mix(g.comm[v] + 1_000_000) % K; }
        for (int[] place : new int[][]{byHash, byComm}) {
            String name = place == byHash ? "hash of user id     " : "hash of community id";
            long cross = 0, all = 0; long[] load = new long[K];
            for (int v = 0; v < G.N; v++) { load[place[v]] += g.deg(v); for (int f : g.adj.get(v)) { all++; if (place[f] != place[v]) cross++; } }
            Random r = new Random(2); int S = 1000; int[] touched = new int[S];
            for (int i = 0; i < S; i++) { int u = r.nextInt(G.N); Set<Integer> sh = new HashSet<>(); sh.add(place[u]); for (int f : g.adj.get(u)) sh.add(place[f]); touched[i] = sh.size(); }
            Arrays.sort(touched); long max = Arrays.stream(load).max().getAsLong(), sum = Arrays.stream(load).sum();
            System.out.printf("%s: %.1f%% of friendships cross shards; a 2-hop query reads lists on median %d, p90 %d of %d shards; busiest shard holds %.2fx the average edges%n",
                name, 100.0 * cross / all, G.pct(touched, .5), G.pct(touched, .9), K, max / (sum / (double) K));
        }
        int[] commSize = new int[K]; for (int c = 0; c < G.C; c++) commSize[mix(c + 1_000_000) % K]++;
        System.out.println("communities per shard with the community hash: " + Arrays.toString(commSize) + " (200 communities over 16 shards are not spread evenly)");
    }
}
```

Real output (JDK 21):

```text
hash of user id     : 94.3% of friendships cross shards; a 2-hop query reads lists on median 7, p90 12 of 16 shards; busiest shard holds 1.02x the average edges
hash of community id: 49.3% of friendships cross shards; a 2-hop query reads lists on median 4, p90 8 of 16 shards; busiest shard holds 1.20x the average edges
communities per shard with the community hash: [12, 9, 12, 15, 14, 12, 12, 13, 13, 15, 12, 11, 10, 14, 13, 13] (200 communities over 16 shards are not spread evenly)
```

- **Hash by user id:** 94.3 % of friendships crossed shards (random placement predicts 1 − 1/16 = 93.75 %); the median friends-of-friends query read lists on 7 of 16 shards. Load was even (1.02x).
- **Hash by community:** 49.3 % crossed (friends outside one's community still cross), the median query touched 4 shards, and the busiest shard held 1.20x the average: 200 communities over 16 shards gave 9 to 15 communities per shard.
- **In practice (as I know it):** large networks mostly shard by user id because it's simple and balanced, then make cross-shard reads cheap with **caching** and **batching** (one request per shard, not per friend). Locality-aware placement (graph partitioning) helps some workloads but needs rebalancing as friendships change.
- **The friendship check `hasEdge(a, b)`** needs only one shard (A's), whichever scheme you choose.

## 10. Deep dive: People You May Know
> **In one line:** candidates come mostly from friends of friends; ranking by mutual friends works, weighting shared friends by how selective they are works better, and skipping very popular friends saves work at little cost.
>
> **Picture:** the helper suggests people your friends know, and trusts a quiet friend's introduction more than the head prefect's, who knows everyone.

```java
import java.util.*;

// People You May Know, tested honestly: hide 10% of friendships, recommend 10 people to 1,000 users from what is left,
// and count how many hidden friendships come back. Also: skipping very popular friends while expanding.
public class Pymk {
    public static void main(String[] a) {
        G full = new G(35); Random r = new Random(7);
        List<Set<Integer>> adj = new ArrayList<>(); for (int v = 0; v < G.N; v++) adj.add(new HashSet<>(full.adj.get(v)));
        List<Set<Integer>> hidden = new ArrayList<>(); for (int v = 0; v < G.N; v++) hidden.add(new HashSet<>());
        for (int v = 0; v < G.N; v++) for (int f : full.adj.get(v)) if (v < f && r.nextDouble() < 0.10 && adj.get(v).size() > 1 && adj.get(f).size() > 1) {
            adj.get(v).remove(f); adj.get(f).remove(v); hidden.get(v).add(f); hidden.get(f).add(v); }
        long hid = 0; for (Set<Integer> h : hidden) hid += h.size(); System.out.printf("hidden friendships: %,d (each counted from both sides: %,d)%n", hid / 2, hid);
        List<Integer> users = new ArrayList<>(); while (users.size() < 1000) { int u = r.nextInt(G.N); if (!hidden.get(u).isEmpty() && !users.contains(u)) users.add(u); }
        int possible = 0; for (int u : users) possible += Math.min(10, hidden.get(u).size());
        System.out.printf("1,000 users with at least one hidden friend; the best any method could find in a top 10: %,d%n", possible);
        System.out.println("method                          found   precision@10   entries scanned");
        for (String m : new String[]{"random user", "random in same community", "mutual friends", "Adamic-Adar", "mutual, skip friends >100", "mutual, skip friends >40"}) {
            Random rr = new Random(11); int found = 0; long scanned = 0;
            for (int u : users) {
                List<Integer> top = new ArrayList<>();
                if (m.startsWith("random")) {
                    while (top.size() < 10) { int x = m.equals("random user") ? rr.nextInt(G.N) : full.comm[u] + G.C * rr.nextInt(G.N / G.C); if (x != u && !adj.get(u).contains(x) && !top.contains(x)) top.add(x); }
                } else {
                    int cap = m.endsWith(">100") ? 100 : m.endsWith(">40") ? 40 : Integer.MAX_VALUE; Map<Integer, Double> score = new HashMap<>();
                    for (int f : adj.get(u)) {
                        if (adj.get(f).size() > cap) continue;                                 // a very popular friend says little about who u knows
                        double w = m.equals("Adamic-Adar") ? 1 / Math.log(adj.get(f).size()) : 1;   // shared friends with few friends count more
                        for (int x : adj.get(f)) { scanned++; if (x != u && !adj.get(u).contains(x)) score.merge(x, w, Double::sum); }
                    }
                    score.entrySet().stream().sorted((p, q) -> !p.getValue().equals(q.getValue()) ? Double.compare(q.getValue(), p.getValue()) : Integer.compare(p.getKey(), q.getKey()))
                         .limit(10).forEach(e -> top.add(e.getKey()));
                }
                for (int x : top) if (hidden.get(u).contains(x)) found++;
            }
            System.out.printf("%-30s %6d %13.1f%% %17s%n", m, found, 100.0 * found / (10 * users.size()), m.startsWith("random") ? "-" : String.format("%,d", scanned));
        }
    }
}
```

Real output (JDK 21):

```text
hidden friendships: 10,986 (each counted from both sides: 21,972)
1,000 users with at least one hidden friend; the best any method could find in a top 10: 1,833
method                          found   precision@10   entries scanned
random user                         1           0.0%                 -
random in same community           88           0.9%                 -
mutual friends                    341           3.4%           216,987
Adamic-Adar                       380           3.8%           216,987
mutual, skip friends >100         341           3.4%           186,006
mutual, skip friends >40          322           3.2%           134,920
```

- **How it was tested:** 10 % of friendships were hidden, and each method suggested 10 people to 1,000 users from what was left. A suggestion is "right" if it is a hidden friendship. This is a standard offline test, as I know it. Real teams then run A/B tests on acceptance rates, because offline hits are only a proxy.
- **Random guesses were useless:** 1 hit for random users, 88 for random people in the same community.
- **Mutual friends found 341; Adamic-Adar found 380 (+11 %)**, with the same work. Weighting by 1 / log(degree) trusts shared friends who have few friends.
- **Skipping popular friends while expanding:** ignoring friends with more than 100 friends found the **same 341** with **14 % fewer** entries scanned; a cap of 40 found 322 (6 % fewer hits) with 38 % less scanning. At real scale, where the biggest lists are thousands long, such caps (or sampling) matter much more.
- **Out of 1,833 possible hits, the best method found 380 (about 21 %).** In a separate check with the same seeds, 557 of these users' 1,848 hidden friendships (30 %) had no mutual friend left, so no friends-of-friends method could find them; most of the rest were outranked by other candidates in a top 10 of hundreds. Real systems add other signals (shared schools or workplaces, contacts the user uploaded with consent, profile views, groups), as I know it.
- **Filtering at serve time:** remove existing friends, pending requests, blocks in either direction and dismissed people; respect privacy settings ("don't suggest me").

## 11. Deep dive: friend requests and keeping both sides consistent
> **In one line:** one friendship is two rows on two shards, so write them in a way that always finishes and can be retried.
>
> **Picture:** writing the friendship on both pupils' pages: if the pen runs out after the first page, someone must come back and finish the second.

- **Request state machine:** `PENDING → ACCEPTED | DECLINED | CANCELLED`; accepting is a conditional update (`WHERE state = 'PENDING'`) so a double click or a race with "cancel" has one winner.
- **Two shards, no distributed transaction (as I know it, the usual choice):** write the accepted request and an outbox event in A's shard in one local transaction; a worker applies the edge rows on both shards with **idempotent upserts** (`INSERT ... ON CONFLICT DO NOTHING`) and retries until both exist. For a few seconds one side may see the friendship before the other; the API can hide this by reading the request state.
- **Unfriend and block** go the same way, but **blocks must apply at once:** check the `blocks` table (cached) on every read that shows one user to another, without waiting for edges to be removed.
- **Counts:** update with the edge write (or recompute from events); a periodic job repairs drift.

## 12. Caching and privacy checks
> **In one line:** keep edge lists and counts in a read-through cache, invalidate on change, and make "are we friends?" a memory lookup.
>
> **Picture:** the front-desk librarian keeps photocopies of the most-read pages and swaps a page when it changes.

- **Cache by owner:** `edges:{user}:{type}` (a sorted list or a set) and `count:{user}:{type}`; `hasEdge` is a set lookup in A's entry.
- **Invalidation:** the edge write path deletes or updates both owners' cache entries after the database write. Use versioned entries or a short TTL as a safety net, so a race doesn't leave a stale list for long.
- **Hot keys:** celebrity lists are read by many; replicate them to several cache nodes or keep a local copy in each graph service instance for a few seconds (as I know it, the usual fix for hot keys).
- **Mutual friends:** intersect two sorted friend lists (merge in O(a + b)), or loop over the smaller list and look each id up in the larger list's set. For the count only, keep it approximate for huge lists (e.g. sketches; as I know it, not run).

## 13. Failures
> **In one line:** what breaks, and what the user sees.
>
> **Picture:** the yearbook office during a power cut.

| Failure | Effect | Response |
|---|---|---|
| A cache node dies | misses spike on its keys; edge store load jumps | consistent hashing spreads keys; request coalescing; rate-limit cold loads |
| An edge-store shard primary dies | writes for its users fail briefly | failover to a replica; queued edge writes retry (idempotent) |
| The edge worker falls behind | one side sees the friendship late | monitor lag; the API reads the request state to stay consistent for the two users |
| The PYMK batch fails | yesterday's suggestions are served | suggestions carry `computed_at`; serve-time filtering still removes new friends and blocks |
| A celebrity goes viral | a hot cache key and big fan-outs | replicate hot keys; cap expansions through them |
| A bug removes edges | friendships vanish | soft deletes with `state` and an audit log; replay events to restore |

## 14. Java built-ins used today, explained
> **In one line:** what the programs lean on.
>
> **Picture:** the toolbox under the yearbook desk.

| Built-in | What it does | Cost / watch out |
|---|---|---|
| `List<Set<Integer>>` adjacency | one set of neighbour ids per user | boxed `Integer`s use far more memory than `int[]`; real graph stores use compact arrays, as I know it |
| `LinkedHashSet` | a set that keeps insertion order | used so iteration (and the random picks from it) is the same every run |
| `HashSet.contains` | "is x a friend?" | O(1) average |
| `HashMap.merge(x, w, Double::sum)` | adds a score to a candidate in one call | O(1) average per update |
| `Random(seed)` | a repeatable sequence of random numbers | same seed, same graph |
| `Stream.sorted(...).limit(10)` | sorts all candidates, then takes 10 | O(c log c); a size-10 heap gives O(c log 10) |
| `Arrays.sort` on `int[]` | dual-pivot quicksort for percentiles | O(n log n) |
| `Math.log` | natural log for Adamic-Adar | degree 1 would give 1 / 0 = infinity; a friend through whom u reaches x has degree ≥ 2, so it can't happen here |
| `x * 0x9E3779B1` then `^ (h >>> 16)` | a cheap integer hash to spread ids over shards | not cryptographic; fine for placement |

## 15. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** smudged lines in the yearbook.

1. Storing a friendship once, so one direction needs a full scan.
2. Counting friends by counting rows on every profile view.
3. Computing friends of friends live for every request, ignoring degree skew.
4. Ignoring celebrities (hot keys and huge fan-outs).
5. A distributed transaction across two shards for every friendship, or no retry at all, leaving one-sided friendships.
6. Applying blocks lazily.
7. Suggesting existing friends, pending requests, blocked or dismissed users.
8. Assuming a graph database removes the need to think about sharding.
9. Evaluating PYMK only by "it looks right"; use held-out edges offline, then A/B tests.
10. Forgetting privacy: friend lists may be hidden, suggestions may reveal who knows whom.

## 16. Every-corner checklist
> **In one line:** questions to answer before saying "done".
>
> **Picture:** the yearbook editor's list.

- Both users send requests to each other at the same time (merge into one friendship).
- Accept and cancel race; double accept.
- Unfriend, then befriend again (history, counts).
- Block while a request is pending; block an existing friend.
- A user with 0 friends (PYMK from other signals); a user at the friend limit.
- A celebrity in many users' 2-hop paths.
- A deleted or suspended account in friend lists and suggestions.
- Cache entries for both users after every change.
- Suggestions computed before the user added that person as a friend.

## 17. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How do you store friendships?** Two rows per friendship, `(owner, type, other)`, sharded by owner; counts stored separately.
2. **Why both directions?** So "my friends" and "are we friends?" are single-shard reads for either user.
3. **How do you shard a graph?** Usually by user id hash for balance; cross-shard reads are batched and cached. Community-based placement cuts cross-shard edges but needs rebalancing.
4. **How do you compute mutual friends?** Intersect two sorted lists or probe the larger set with the smaller; cache the result for popular pairs.
5. **How does PYMK work?** Candidates from friends of friends (and other signals), ranked by mutual friends weighted by how selective they are (Adamic-Adar), filtered at serve time, mostly precomputed.
6. **How do you handle celebrities?** Model follows separately; cap or sample high-degree neighbours in expansions; replicate hot cache keys.
7. **How do you keep both edge rows consistent?** A local transaction with an outbox, then idempotent writes to both shards with retries.
8. **How fast must blocks apply?** Immediately: check a cached block list on every relevant read.
9. **Graph database or key-value store?** For 1–2 hops at huge scale, sharded adjacency plus a cache; for deep, varied queries on a smaller graph, a graph database.
10. **How do you test PYMK?** Hide some edges and measure hits (precision@k), then A/B test acceptance.
11. **How do you compute degrees of separation (LinkedIn's 1st/2nd/3rd)?** Bidirectional BFS from both users, limited to 3 hops, with caps on expansion; cache 2nd-degree sets for active users.
12. **What changes for a follow graph (Twitter)?** Directed edges, two lists (followers and following), no limit on followers, and a fan-out choice for feeds ([Day 13](day-13-news-feed.md)).

## 18. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the yearbook office's incident board.

1. **Users see a friend in their list, but the friend doesn't see them.** The second edge write failed without retry: add the outbox and idempotent retries, and run a repair job that compares both directions.
2. **Friend counts drift from the real lists.** Counts updated outside the edge write path: update them in the same flow, plus a nightly repair.
3. **Profile pages of one celebrity slow down a cache node.** A hot key: replicate it, add a local in-process cache, and coalesce requests.
4. **PYMK suggests someone the user blocked yesterday.** The precomputed list was not filtered at serve time: always filter blocks, friends and dismissals when serving.
5. **The nightly PYMK job takes longer every month.** Friends-of-friends work grows with degree²: cap expansions through huge lists, compute incrementally from new edges, and prioritise active users.
6. **A privacy complaint: "you showed my ex that we have 30 mutual friends".** Respect friend-list visibility in mutual-friend views and suggestions; let users opt out of suggestions.

## 19. Practice tasks
> **In one line:** do the practice set.
>
> **Picture:** homework next to the yearbook.

[Day 35 practice problems](day-35-practice-problems.md): 3 estimates, 3 designs with model answers, 6 Java problems.

## 20. Quick revision
> **In one line:** the social graph on one card.
>
> **Picture:** the sticky note on the yearbook cover.

- Edge rows both ways, sharded by owner; counts stored; graph fits in RAM across a few dozen machines (6.4 TB per copy at 1 B users × 200 friends).
- Friendship checks are the hottest call: cache, set lookup.
- Degree skew: the top 1 % caused 31.7 % of 2-hop work here; cap or sample big lists.
- Hash sharding: about 94 % of friendships cross 16 shards; community placement about 49 %, but uneven; batch and cache cross-shard reads.
- PYMK: friends of friends, ranked by Adamic-Adar (380 vs mutual 341 vs random 1 on hidden edges), precomputed, filtered at serve time.
- Two shards per friendship: outbox plus idempotent retries; blocks apply immediately.
