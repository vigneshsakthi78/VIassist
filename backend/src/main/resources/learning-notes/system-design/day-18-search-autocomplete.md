# System Design Day 18: Design search autocomplete, like Google's search box or a shop's product search (requirements, estimates, API, data model, a trie with top-k at every node, sorted lists as an alternative, counting and decay, offline builds plus a trending layer, sharding by prefix, the client side, typo tolerance, personalisation, filtering and failures)

**Goal:**
- Design the service that suggests the best few completions while someone types, in well under the time between two keystrokes.
- Work through what makes it hard: answering every keystroke for billions of searches, ranking by popularity that changes by the hour, keeping the index small and fast, spreading uneven prefixes across servers, and keeping offensive or stale suggestions out.
- Size it and know which parts are offline and which are live.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, trie answers, sorted-range scans, decayed scores, merged layers, shard loads, debounced requests and typo distances were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **Elasticsearch's suggester documentation** (the `completion` suggester is optimised for speed and uses data structures that are fast to look up but costly to build and are kept in memory; it returns 5 suggestions by default; a single input is limited to 50 UTF-16 code points by default; fuzzy matching starts at 3 typed characters by default; suggestions are near real-time and deleted documents are never shown; a single-shard index is recommended for best completion performance) and **Google Search Help, "How Google autocomplete predictions work"** (predictions use the language and location of the query, trending interest and your past searches; automated systems and enforcement teams remove predictions that break policies, together with closely related variations; autocomplete doesn't simply show the most common queries, which is why it differs from Google Trends).
- The search volumes and letter shares in the examples are assumptions for practice, stated where they're used.

---

## 1. The problem
> **In one line:** as a user types a prefix, return the top 5 to 10 most useful completions (by popularity, freshness and context) within about 100 ms end to end, for every keystroke of every user.
>
> **Picture:** a librarian who hears the first letters of your question and, before you finish, holds up the five questions people ask most that start that way.

Typing "wea" should offer "weather", "weather tomorrow" and "wealth tax" before the next key lands. Without care you scan millions of queries per keystroke, rank by counts from last year, put every "s…" query on one overloaded server, and suggest something offensive on the home page. The hard parts are **a precomputed index that answers in microseconds**, **counts that track what's popular now**, and **serving at keystroke rate**.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the librarian's glossary.

| Term | Meaning in plain words |
|---|---|
| Prefix | What the user has typed so far, like "wea". |
| Completion / suggestion | A full query that starts with the prefix, like "weather tomorrow". |
| Trie | A tree of characters; each path from the root spells a prefix. |
| Top-k | The k best completions for a prefix (k is usually 5 to 10). |
| Popularity score | How often a query was searched, usually weighted toward recent searches. |
| Decay / half-life | Old searches count less; with a 6-hour half-life a search 6 hours ago counts half. |
| Debounce | The client waits for a short pause in typing before sending a request. |
| Edit distance | How many single-character inserts, deletes or changes turn one string into another. |

## 3. Step 1: requirements
> **In one line:** return the top completions for a prefix ranked by popularity and freshness, filtered by policy, optionally personalised and localised, within about 100 ms per keystroke at hundreds of thousands of requests a second; suggestions can lag real searches by minutes.
>
> **Picture:** the librarian's job description: fast, helpful, up to date by the hour, and never rude.

**Functional:**
1. `suggest(prefix)` returns up to 10 completions, best first.
2. Ranking by popularity with recent searches counting more; trending queries appear within minutes.
3. Filter suggestions that break policy (hateful, violent, private information…), plus removal on request.
4. Language and region aware; optional personalisation (the user's own recent searches).
5. Some typo tolerance ("wether" → "weather").

**Non-functional:**
- **Latency:** under about 100 ms end to end, so the server's share is about 10 to 20 ms.
- **Availability:** high; if autocomplete fails, search still works, so degrade quietly.
- **Freshness:** minutes for trends, hours or a day for the main index.
- **Scale:** 1 billion searches a day, about 6 suggestion requests per search after debouncing.
- **Consistency:** not critical; two users seeing slightly different suggestions is fine.

**Out of scope:** the search results page itself; spelling correction of whole queries after submit.

## 4. Step 2: estimates
> **In one line:** about 69,000 suggestion requests a second on average and 139,000 at peak, a main index of up to about 14 GB that fits in memory on every serving machine, and 50 GB of query logs a day feeding the counts.
>
> **Picture:** the librarian gets a question every few microseconds, so every answer must already be written on a card in his pocket.

Assumptions: 1 billion searches a day; about 6 suggestion requests per search after debouncing; peak 2 × average; the index keeps the top 10 million queries of about 20 characters each, at most one trie node per character (shared prefixes make it far fewer) at about 70 bytes per node (children plus a cached top-5 list of 8-byte references); each logged search is about 50 bytes.

```java
public class Estimate {                                                         // autocomplete sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double searches = 1e9, perSearch = 6;                                   // searches a day, requests per search
        double avg = searches * perSearch / 86_400;                             // requests per second on average
        System.out.printf("requests: %,.0f/day = %,.0f/s average, %,.0f/s peak%n", searches * perSearch, avg, avg * 2); // load
        double nodes = 10e6 * 20;                                               // worst case: one node per character
        System.out.printf("trie: at most %,.0f nodes x 70 B = %.0f GB%n", nodes, nodes * 70 / 1e9); // index size upper bound
        System.out.printf("logs: %.0f GB/day; 30 days = %.1f TB%n", searches * 50 / 1e9, searches * 50 * 30 / 1e12); // input to counting
        System.out.printf("budget: 100 ms per keystroke, server share about 10-20 ms; %d ms between keys at 5 keys/s%n", 1000 / 5); // latency
    }                                                                           // end main
}                                                                               // end class
```

```text
requests: 6,000,000,000/day = 69,444/s average, 138,889/s peak
trie: at most 200,000,000 nodes x 70 B = 14 GB
logs: 50 GB/day; 30 days = 1.5 TB
budget: 100 ms per keystroke, server share about 10-20 ms; 200 ms between keys at 5 keys/s
```

What the numbers decide: 139,000 requests a second is too many for a database query each, so **answers are precomputed** and served from memory. The index (at most 14 GB, usually much less) **fits in RAM**, so every serving machine can hold a full copy or a shard, and we scale reads by adding replicas. The logs are big but processed in batches and streams, **off the request path**.

## 5. Step 3: the API
> **In one line:** one cheap, cacheable GET per pause in typing, returning a short ranked list; search submissions are logged separately and feed the counts.
>
> **Picture:** a question slip with the first letters on it, and a card back with five answers.

```text
GET /v1/suggest?q=wea&lang=en&region=IN&limit=8
  -> 200 {prefix: "wea", suggestions: [{text: "weather", kind: "query"}, {text: "weather tomorrow"}, ...], version: "idx-2026-12-05T02"}
     Cache-Control: public, max-age=300        (shared caches and the browser can reuse it)
GET /v1/suggest?q=wea&...  with a signed-in user -> base list merged with the user's own recent searches (not cached publicly)
POST /v1/search  {q: "weather tomorrow", lang, region}   -> results page; the query is logged for counting
DELETE /v1/suggest/history/{query}    (a user removes their own past search)
POST /v1/suggest/report {prefix, suggestion, reason}     (report an offensive prediction)
```

## 6. Step 4: the data model
> **In one line:** raw query logs in object storage, aggregated counts per query per time window, a compiled trie (or sorted list) with top-k per prefix shipped as immutable snapshots, a small live trending table, a blocklist, and per-user history.
>
> **Picture:** the stack of question slips, the tally sheets, the printed pocket cards, the "hot today" note clipped on top, the list of forbidden answers, and each regular's own notebook.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Query logs | Kafka, then object storage | `{query, lang, region, time, user hash}` | 50 GB/day, kept 30 days |
| Aggregated counts | Columnar store or key-value | `(query, lang, region, day) → count` | Built by batch jobs |
| Main index snapshot | Files loaded into memory on servers | trie or sorted array with top-k per prefix | Rebuilt hourly or daily; versioned |
| Trending layer | In-memory key-value (Redis) | `(prefix, region) → top queries in the last hour` | Updated by a stream job every minute |
| Blocklist | Small replicated table | `query or pattern → reason` | Checked at build and at serve time |
| User history | Key-value by user | `user → recent queries` | Personal suggestions, deletable |

The index is **immutable**: a new snapshot is built offline, checked, and swapped in atomically on each server, so there's no locking on the read path and rolling back means loading the previous version.

## 7. Step 5: the high-level design
> **In one line:** an offline pipeline turns search logs into decayed counts and compiles a trie with top-k per prefix, a streaming job keeps a small trending layer fresh, suggestion servers hold both in memory behind caches and merge them per request, and the client debounces and caches.
>
> **Picture:** a back office that prints new pocket cards every hour, a runner who pins "hot right now" notes every minute, and clerks at the counter who read both and answer in an instant.

```text
 browser/app (debounce, local cache) ─► CDN / edge cache (per prefix, short TTL) ─► Suggest servers (in memory:
                                                                                     index snapshot + trending layer,
                                                                                     merge, filter, personalise)
                                                                                        ▲          ▲         ▲
                                       Index builder (hourly/daily) ─ snapshots ─► blob storage     │         │
                                           ▲  decayed counts, blocklist, top-k per prefix           │         │
 search service ─ query logs ─► Kafka ─────┼──► Batch aggregation (counts per window) ───────────────┘         │
                                           └──► Stream job (last hour per prefix and region) ─► Trending store ─┘
                                                                                User history store ─► (signed-in only)
```

Requests are **sharded by prefix** only if one copy doesn't fit; otherwise every server holds the whole index and a load balancer spreads requests.

## 8. Deep dive: a trie with top-k at every node
> **In one line:** store queries in a trie and cache the top-k completions at every node, computed bottom-up by merging each child's top-k with the node's own query, so a lookup is just a walk down the prefix: about as many steps as letters typed.
>
> **Picture:** a set of nested drawers, one per letter; each drawer has a card on its front listing the five best questions inside, so you never open the drawers below.

Nine queries with their counts; k = 3; ties go to alphabetical order:

```java
import java.util.*;                                                             // maps, lists

public class TrieTopK {                                                         // prefix tree with cached answers
    static final int K = 3;                                                     // answers per prefix
    static class Node { TreeMap<Character, Node> kids = new TreeMap<>(); long count; List<String> top = new ArrayList<>(); } // one letter
    static Node root = new Node(); static Map<String, Long> count = new HashMap<>(); static int nodes = 1; // tree, counts, node total
    static Comparator<String> best = (a, b) -> count.get(a).equals(count.get(b)) ? a.compareTo(b) : Long.compare(count.get(b), count.get(a)); // higher count, then a-z

    static void insert(String q, long c) {                                      // add one query
        Node n = root;                                                          // start at the top
        for (char ch : q.toCharArray()) { if (!n.kids.containsKey(ch)) { n.kids.put(ch, new Node()); nodes++; } n = n.kids.get(ch); } // walk or create
        n.count = c; count.put(q, c);                                           // a query ends here
    }                                                                           // end insert

    static List<String> build(Node n, String path) {                            // fill top-k bottom-up
        List<String> cand = new ArrayList<>();                                  // candidates for this node
        if (n.count > 0) cand.add(path);                                        // the node's own query
        for (Map.Entry<Character, Node> e : n.kids.entrySet()) cand.addAll(build(e.getValue(), path + e.getKey())); // each child's top-k only
        cand.sort(best); n.top = new ArrayList<>(cand.subList(0, Math.min(K, cand.size()))); // keep the best k
        return n.top;                                                           // hand up to the parent
    }                                                                           // end build

    static String suggest(String prefix) {                                      // answer one keystroke
        Node n = root; int steps = 0;                                           // walk from the top
        for (char ch : prefix.toCharArray()) { n = n.kids.get(ch); steps++; if (n == null) return prefix + " -> [] (no such prefix, " + steps + (steps == 1 ? " step)" : " steps)"); } // follow letters
        return prefix + " -> " + n.top + " (" + steps + (steps == 1 ? " step)" : " steps)"); // the cached card
    }                                                                           // end suggest

    public static void main(String[] args) {                                    // build, then query
        String[] data = {"car 90", "card 40", "care 35", "career 60", "carpet 20", "cart 55", "cat 70", "catch 25", "dog 80"}; // query count
        for (String d : data) { String[] p = d.split(" "); insert(p[0], Long.parseLong(p[1])); } // load
        build(root, "");                                                        // precompute every card
        System.out.println("nodes: " + nodes + " for " + data.length + " queries"); // size
        for (String q : new String[]{"c", "ca", "car", "care", "cart", "d", "x"}) System.out.println(suggest(q)); // keystrokes
    }                                                                           // end main
}                                                                               // end class
```

```text
nodes: 18 for 9 queries
c -> [car, cat, career] (1 step)
ca -> [car, cat, career] (2 steps)
car -> [car, career, cart] (3 steps)
care -> [career, care] (4 steps)
cart -> [cart] (4 steps)
d -> [dog] (1 step)
x -> [] (no such prefix, 1 step)
```

**Dry run (building the cards bottom-up):**

| Node | Own query | Children's cards | Card (top 3) |
|---|---|---|---|
| care | care 35 | career 60 | career, care |
| cart | cart 55 | – | cart |
| car | car 90 | card [card 40], care [career, care], carp… [carpet 20], cart [cart] | car 90, career 60, cart 55 |
| cat | cat 70 | catch 25 | cat, catch |
| ca | – | car [car, career, cart], cat [cat, catch] | car 90, cat 70, career 60 |

- **Why merging children's cards is enough:** anything in a child's subtree that isn't on the child's top-k card is beaten by k queries inside that child, so it can't be in the parent's top-k either.
- **Lookup cost:** one step per typed letter, then read the card: microseconds, independent of how many queries exist.
- **Cost:** memory for a card at every node (k references each) and a rebuild when counts change; that's why the index is rebuilt offline and swapped in.
- **Compact variants:** a radix tree merges single-child chains ("carpet" stores "pet" on one edge); finite-state transducers (as in Lucene, behind Elasticsearch's completion suggester) share both prefixes and suffixes and are very compact.

## 9. Deep dive: a sorted list as the simple alternative
> **In one line:** keep the queries sorted; all completions of a prefix sit in one contiguous range found by two binary searches; then pick the top-k from that range, which is fast for long prefixes but slow for one-letter prefixes unless you also cache answers for short prefixes.
>
> **Picture:** a dictionary: every word starting with "car" is on neighbouring pages; finding the page is quick, but reading every word under "c" takes a while.

```java
import java.util.*;                                                             // lists, sorting

public class SortedRange {                                                      // binary search for a prefix range
    static List<String> q = new ArrayList<>(); static Map<String, Long> cnt = new HashMap<>(); // sorted queries, counts

    static int lowerBound(String key) {                                         // first index with q[i] >= key
        int lo = 0, hi = q.size();                                              // search window
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (q.get(mid).compareTo(key) < 0) lo = mid + 1; else hi = mid; } // halve it
        return lo;                                                              // insertion point
    }                                                                           // end lowerBound

    public static void main(String[] args) {                                    // same data as the trie
        String[] data = {"car 90", "card 40", "care 35", "career 60", "carpet 20", "cart 55", "cat 70", "catch 25", "dog 80"}; // query count
        for (String d : data) { String[] p = d.split(" "); q.add(p[0]); cnt.put(p[0], Long.parseLong(p[1])); } // load
        Collections.sort(q);                                                    // dictionary order
        for (String prefix : new String[]{"c", "car", "care", "do", "x"}) {     // keystrokes
            int lo = lowerBound(prefix), hi = lowerBound(prefix + Character.MAX_VALUE); // the range [lo, hi)
            List<String> range = new ArrayList<>(q.subList(lo, hi));            // every completion
            range.sort((a, b) -> cnt.get(a).equals(cnt.get(b)) ? a.compareTo(b) : Long.compare(cnt.get(b), cnt.get(a))); // best first
            System.out.printf("%-5s range [%d, %d) scans %d -> %s%n", prefix, lo, hi, hi - lo, range.subList(0, Math.min(3, range.size()))); // answer and cost
        }                                                                       // end prefixes
    }                                                                           // end main
}                                                                               // end class
```

```text
c     range [0, 8) scans 8 -> [car, cat, career]
car   range [0, 6) scans 6 -> [car, career, cart]
care  range [2, 4) scans 2 -> [career, care]
do    range [8, 9) scans 1 -> [dog]
x     range [9, 9) scans 0 -> []
```

- **Same answers, different cost:** "car" and "care" scan only 6 and 2 entries, but "c" scans 8 here and would scan millions in a real index.
- **Hybrid that works well:** a sorted array (compact, cache-friendly, easy to build and ship as one file) plus precomputed top-k for every prefix up to, say, 4 characters; longer prefixes have small ranges and are scanned live.
- **Databases do this too:** a B-tree index on the query text finds the range with `WHERE q >= 'car' AND q < 'cas'`, fine for small catalogues (a shop's 50,000 product names) but not for keystroke-rate traffic on billions of queries.

## 10. Deep dive: counting what's popular now
> **In one line:** count searches from the logs per query per time window, and rank by a decayed score in which each search's weight halves every half-life, so a sudden trend can overtake a query that was steadily popular for weeks.
>
> **Picture:** the tally sheet where yesterday's ticks fade to half by lunchtime, so today's crowd shows up clearly.

"weather" gets 100 searches every hour of a day; "final score" gets none until the last three hours, then 600 an hour. Half-life 3 hours; scores are taken at the end of hour 23 (age = 23 − hour):

```java
public class DecayCounts {                                                      // raw totals vs decayed scores
    public static void main(String[] args) {                                    // one day, hour by hour
        double half = 3;                                                        // half-life in hours
        long rawW = 0, rawF = 0; double decW = 0, decF = 0;                     // totals and decayed scores
        for (int h = 0; h < 24; h++) {                                          // each hour
            int w = 100, f = h >= 21 ? 600 : 0;                                 // searches this hour
            double weight = Math.pow(0.5, (23 - h) / half);                     // older hours count less
            rawW += w; rawF += f; decW += w * weight; decF += f * weight;       // add up
            if (h == 0 || h == 20 || h >= 21) System.out.printf("hour %2d age %2d weight %.3f: weather %3d, final score %3d%n", h, 23 - h, weight, w, f); // sample rows
        }                                                                       // end hours
        System.out.printf("raw totals:     weather %d, final score %d -> %s first%n", rawW, rawF, rawW > rawF ? "weather" : "final score"); // last week's view
        System.out.printf("decayed scores: weather %.1f, final score %.1f -> %s first%n", decW, decF, decW > decF ? "weather" : "final score"); // today's view
    }                                                                           // end main
}                                                                               // end class
```

```text
hour  0 age 23 weight 0.005: weather 100, final score   0
hour 20 age  3 weight 0.500: weather 100, final score   0
hour 21 age  2 weight 0.630: weather 100, final score 600
hour 22 age  1 weight 0.794: weather 100, final score 600
hour 23 age  0 weight 1.000: weather 100, final score 600
raw totals:     weather 2400, final score 1800 -> weather first
decayed scores: weather 482.8, final score 1454.2 -> final score first
```

**Dry run (the rows that decide it):**

| Hour | Age | Weight | weather × weight | final score × weight |
|---|---|---|---|---|
| 0 | 23 | 0.005 | 0.5 | 0 |
| 20 | 3 | 0.500 | 50.0 | 0 |
| 21 | 2 | 0.630 | 63.0 | 378.0 |
| 22 | 1 | 0.794 | 79.4 | 476.2 |
| 23 | 0 | 1.000 | 100.0 | 600.0 |

- **Raw counts favour the steady query** (2,400 against 1,800); the decayed score puts the trend first, which is what a user typing "f…" tonight wants.
- **Keep it cheap:** store one decayed score per query and update it incrementally: `score = score × 0.5^(Δt / half-life) + new searches`.
- **Two time scales:** a long half-life (days) for the main index so it's stable, and a short one (an hour) for the trending layer.
- **Count people, not clicks:** count distinct users per query per window so one script can't push a suggestion up; drop very rare queries (say fewer than 50 distinct users), which also protects privacy.

## 11. Deep dive: an offline index plus a live trending layer
> **In one line:** serve suggestions from a big, stable index rebuilt hourly or daily, merge in a small trending layer updated every minute, apply the blocklist last, and keep the top k.
>
> **Picture:** the printed pocket card plus a sticky note of today's hot questions; the clerk reads both, crosses out anything forbidden, and reads out the best five.

For the prefix "wor": the index gives base scores; the trending layer gives last-hour scores that are boosted 4 ×; one trending query is on the blocklist:

```java
import java.util.*;                                                             // maps, lists

public class MergeLayers {                                                      // base + trending, then filter
    public static void main(String[] args) {                                    // one prefix
        Map<String, Long> base = new LinkedHashMap<>();                         // from the hourly index
        base.put("word", 900L); base.put("world map", 800L); base.put("workout", 700L); base.put("wordle", 650L); base.put("work from home", 600L); // top 5
        Map<String, Long> trend = Map.of("world cup final", 300L, "wordle", 100L, "world cup leak", 500L); // last hour, from the stream job
        Set<String> blocked = Set.of("world cup leak");                         // removed by policy
        long boost = 4;                                                         // trending weight
        Map<String, Long> score = new HashMap<>(base);                          // start from the base
        for (Map.Entry<String, Long> e : trend.entrySet()) score.merge(e.getKey(), e.getValue() * boost, Long::sum); // add boosted trends
        score.keySet().removeAll(blocked);                                      // filter last, so nothing sneaks in
        List<String> out = new ArrayList<>(score.keySet());                     // candidates
        out.sort((a, b) -> score.get(a).equals(score.get(b)) ? a.compareTo(b) : Long.compare(score.get(b), score.get(a))); // best first
        for (String s : out.subList(0, 5)) System.out.printf("%-16s %d%n", s, score.get(s)); // top 5
    }                                                                           // end main
}                                                                               // end class
```

```text
world cup final  1200
wordle           1050
word             900
world map        800
workout          700
```

- **Why two layers:** rebuilding the whole index every minute is expensive, but trends matter within minutes; the trending layer is small (only prefixes of a few thousand hot queries per region) and cheap to update.
- **Filter at both ends:** the builder drops blocked queries, and servers filter again at serve time so a newly blocked query disappears in seconds, not at the next rebuild.
- **Ship snapshots safely:** build, run checks (size, top answers for key prefixes, no blocked terms), publish a version, load it next to the old one, switch a pointer, keep the old one for rollback.

## 12. Deep dive: sharding by prefix and hot spots
> **In one line:** if one copy of the index doesn't fit or can't take the load, split it by prefix ranges, but cut the ranges by measured traffic, not by the alphabet, because first letters are wildly uneven; then add replicas for the hottest ranges.
>
> **Picture:** four librarians share the questions; giving each a quarter of the alphabet leaves the one with "s" swamped, so the cuts follow the queue, not the letters.

Assumed traffic shares by first letter (per 106 requests), split over 4 shards by alphabet and by traffic:

```java
public class ShardByPrefix {                                                    // alphabet cuts vs traffic cuts
    static String letters = "abcdefghijklmnopqrstuvwxyz";                       // in order
    static int[] share = {6, 6, 9, 5, 3, 4, 4, 4, 3, 1, 2, 4, 7, 3, 3, 8, 1, 5, 11, 6, 2, 2, 4, 1, 1, 1}; // assumed requests per letter

    static String show(String label, int[] cuts) {                              // cuts = end index of each shard
        StringBuilder sb = new StringBuilder(label); int from = 0;              // text and range start
        for (int c : cuts) { int load = 0; for (int i = from; i < c; i++) load += share[i]; sb.append(String.format(" %c-%c=%d", letters.charAt(from), letters.charAt(c - 1), load)); from = c; } // sum each range
        return sb.toString();                                                   // one line
    }                                                                           // end show

    public static void main(String[] args) {                                    // 4 shards
        int total = 0; for (int s : share) total += s;                          // 106
        System.out.println(show("by alphabet:", new int[]{7, 14, 20, 26}));      // a-g, h-n, o-t, u-z
        int[] cuts = new int[4]; cuts[3] = 26; int run = 0, k = 1;              // traffic cuts; last ends at z
        for (int i = 0; i < 26 && k < 4; i++) {                                 // walk the letters
            run += share[i];                                                    // running total through letter i
            double target = k * total / 4.0;                                    // where cut k should fall
            if (run >= target) { cuts[k - 1] = (target - (run - share[i]) < run - target) ? i : i + 1; k++; } // cut before or after i, whichever is closer
        }                                                                       // end letters
        System.out.println(show("by traffic: ", cuts) + "   (ideal " + total / 4.0 + " each)"); // closer to even
    }                                                                           // end main
}                                                                               // end class
```

```text
by alphabet: a-g=37 h-n=24 o-t=34 u-z=11
by traffic:  a-d=26 e-l=25 m-r=27 s-z=28   (ideal 26.5 each)
```

- **Letters aren't equal:** the alphabet split gives one shard far more traffic than another; cutting by measured traffic evens it out, and very hot prefixes ("s", "the ") can be split further by their second letter or simply get more replicas.
- **Often you don't need shards at all:** if the index fits in memory (it usually does after pruning rare queries), give every server a full copy and let the load balancer spread requests; Elasticsearch even recommends a single-shard index for the completion suggester when heap allows.
- **Shard by region and language first:** "en-IN" and "ja-JP" indexes are separate anyway, which also keeps local trends local.

## 13. Deep dive: the client side
> **In one line:** the client waits for a short pause before asking (debounce), caches answers by prefix, cancels or ignores replies for text that has since changed, and lets shared caches serve popular prefixes; together these cut requests several-fold.
>
> **Picture:** instead of shouting every letter at the librarian, you pause, ask once, and remember the answers you've already heard.

Someone types "weather", deletes the last letter and types it again. Debounce is 150 ms; a request fires only if no key follows within 150 ms; answers are cached by prefix:

```java
import java.util.*;                                                             // sets

public class Debounce {                                                         // fewer requests per search
    public static void main(String[] args) {                                    // the box's text after each key
        String[] keys = {"0 w", "90 we", "170 wea", "250 weat", "480 weath", "560 weathe", "640 weather", "1500 weathe", "1600 weather"}; // time-ms text
        long wait = 150; Set<String> cache = new HashSet<>(); int sent = 0, hits = 0; // debounce, cached prefixes, counters
        for (int i = 0; i < keys.length; i++) {                                 // each keystroke
            String[] p = keys[i].split(" "); long t = Long.parseLong(p[0]);     // time and text
            long next = i + 1 < keys.length ? Long.parseLong(keys[i + 1].split(" ")[0]) : Long.MAX_VALUE; // the following key
            if (next - t < wait) continue;                                      // still typing: wait
            if (cache.contains(p[1])) { hits++; System.out.printf("t=%d \"%s\": cache hit%n", t + wait, p[1]); } // answered locally
            else { cache.add(p[1]); sent++; System.out.printf("t=%d \"%s\": request sent%n", t + wait, p[1]); } // ask the server
        }                                                                       // end keys
        System.out.printf("keystrokes %d, requests %d, cache hits %d%n", keys.length, sent, hits); // the saving
    }                                                                           // end main
}                                                                               // end class
```

```text
t=400 "weat": request sent
t=790 "weather": request sent
t=1750 "weather": cache hit
keystrokes 9, requests 2, cache hits 1
```

**Dry run:**

| Key at | Text | Next key | Gap | Action |
|---|---|---|---|---|
| 0, 90, 170 | w, we, wea | 90, 170, 250 | under 150 | wait |
| 250 | weat | 480 | 230 | request at 400 |
| 480, 560 | weath, weathe | 560, 640 | 80 | wait |
| 640 | weather | 1500 | 860 | request at 790 |
| 1500 | weathe | 1600 | 100 | wait |
| 1600 | weather | – | – | cache hit at 1750 |

- **Ignore stale replies:** tag each request with its prefix (or a sequence number) and drop replies that don't match the current text, so a slow answer for "wea" can't overwrite the answer for "weather".
- **Cache everywhere:** browser cache by prefix, and public answers marked cacheable so a CDN serves popular prefixes ("a", "fa", "wea") without reaching the servers; personal suggestions are merged on top on the client or fetched separately.
- **Tune the pause:** too long feels sluggish, too short sends a request per key; 100 to 200 ms is a common range, and some apps fire immediately on the first key, then debounce.

## 14. Deep dive: tolerating typos
> **In one line:** allow completions whose beginning is within a small edit distance of what was typed (usually 1, only after 3 or more characters), rank exact matches above fuzzy ones, and keep it cheap by limiting the edits and the candidates.
>
> **Picture:** the librarian hears "wether" and still offers "weather" first, but only once you've said enough letters to be sure.

The distance from the typed text to the closest prefix of each candidate (inserts, deletes and substitutions); at most 1 edit, fuzzy only from 3 characters, as in Elasticsearch's default `min_length` of 3. (The 1-edit cap is this program's simplification: Elasticsearch's default `fuzziness` is `AUTO`, which allows 0 edits for 1–2 characters, 1 edit for 3–5 and 2 edits for longer input, and with its default `transpositions: true` a swap of two neighbouring letters counts as one edit, not two.)

```java
import java.util.*;                                                             // lists

public class FuzzyPrefix {                                                      // edit distance to the best prefix
    static int prefixDistance(String typed, String cand) {                      // min over prefixes of cand
        int n = typed.length(), m = cand.length(); int[][] d = new int[n + 1][m + 1]; // DP table
        for (int i = 0; i <= n; i++) d[i][0] = i;                               // delete typed letters
        for (int j = 0; j <= m; j++) d[0][j] = j;                               // insert candidate letters
        for (int i = 1; i <= n; i++) for (int j = 1; j <= m; j++)               // fill the table
            d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + (typed.charAt(i - 1) == cand.charAt(j - 1) ? 0 : 1)); // delete, insert, keep/change
        int best = Integer.MAX_VALUE; for (int j = 0; j <= m; j++) best = Math.min(best, d[n][j]); // any prefix of cand will do
        return best;                                                            // fewest edits
    }                                                                           // end prefixDistance

    public static void main(String[] args) {                                    // candidates with popularity
        String[] cands = {"weather 900", "whether 300", "wealth 200", "western 150", "wetsuit 120", "wet 80"}; // query count
        for (String typed : new String[]{"wether", "we", "wx"}) {               // what was typed
            int maxEd = typed.length() >= 3 ? 1 : 0;                            // no fuzziness for short prefixes
            List<String[]> hits = new ArrayList<>();                            // {query, distance, count}
            for (String c : cands) { String[] p = c.split(" "); int dist = prefixDistance(typed, p[0]); if (dist <= maxEd) hits.add(new String[]{p[0], "" + dist, p[1]}); } // keep close ones
            hits.sort((a, b) -> a[1].equals(b[1]) ? Long.compare(Long.parseLong(b[2]), Long.parseLong(a[2])) : a[1].compareTo(b[1])); // exact first, then popular
            StringJoiner out = new StringJoiner(", ");                          // the answer
            for (String[] h : hits) out.add(h[0] + "(" + h[1] + ")");           // query(edits)
            System.out.printf("%-7s -> %s%n", typed, out.length() == 0 ? "none" : out); // one line per input
        }                                                                       // end typed
    }                                                                           // end main
}                                                                               // end class
```

```text
wether  -> weather(1), whether(1)
we      -> weather(0), wealth(0), western(0), wetsuit(0), wet(0)
wx      -> none
```

- **Exact first:** "wetsuit" and "wet" match "wet…" exactly only for shorter input; for "wether" the exact candidates are gone, so the one-edit matches ("weather", "whether") are ranked by popularity.
- **Short prefixes stay exact:** with 2 letters, one edit matches almost everything, so suggestions would be noise.
- **Making it fast:** search the trie with a bounded edit budget (walk branches while the running distance stays ≤ 1), or precompute common misspellings from logs ("users who typed X then searched Y") and add them as extra entries pointing to the right query.

## 15. Deep dive: personalisation, safety, languages and failures
> **In one line:** blend in the user's own recent searches and their region's trends, filter by policy at build and serve time, keep separate indexes per language and region, protect privacy by only suggesting queries many people searched, and when anything fails return fewer suggestions or none, never an error.
>
> **Picture:** the librarian remembers your recent questions, never repeats a rude one, speaks your language, and if his card falls on the floor he just says nothing and lets you finish typing.

- **Personalisation:** merge the user's matching recent searches (from their history store) above or among the global list; let users delete their history; don't cache personalised answers in shared caches.
- **Context:** language and location change the best answer ("football" means different things in Delhi and Dallas); Google lists language, location, trending interest and past searches as inputs to its predictions.
- **Safety and policy:** a blocklist of queries and patterns applied when building and again when serving; reports from users; removal of a bad prediction should also remove close variations (as Google's help page describes), so match on normalised text (lower case, accents removed, extra spaces removed).
- **Privacy:** suggest only queries searched by many distinct users (a threshold like 50) so a rare query containing someone's phone number never becomes a suggestion.
- **Normalisation:** case, accents, extra spaces, and Unicode forms are folded when indexing and when looking up, so "Café", "cafe" and "CAFE " meet in one node.
- **Measuring quality:** how often a suggestion is picked, keystrokes saved per search, and how far down the list picks are; changes are tested as experiments on a slice of traffic.
- **Failures:** suggest servers are stateless apart from the snapshot, so a crashed one is replaced and loads the latest snapshot from blob storage; a bad snapshot is rolled back by switching to the previous version; if the trending store is down, serve the base index alone; if everything is down, the box just behaves like a normal text field.

## 16. Common mistakes
> **In one line:** the usual slips are querying a database per keystroke, ranking by all-time counts, sharding by alphabet, sending a request per key, and filtering offensive suggestions only at build time.
>
> **Picture:** a librarian who walks to the archive for every letter you say, recommends last year's questions, and has to reprint his cards to stop saying something rude.

1. **A database `LIKE 'wea%'` query per keystroke** at 139,000 requests a second instead of precomputed answers in memory.
2. **Collecting all completions under a node at query time** instead of caching the top-k on each node (a one-letter prefix would walk the whole subtree).
3. **Ranking by all-time counts**, so a trend never shows up (in section 10, raw totals put "weather" first, 2,400 against 1,800; decayed scores put "final score" first).
4. **Counting raw clicks**, so one bot can push a query to the top; count distinct users.
5. **Updating the live trie in place on every search**, with locks on the read path; build immutable snapshots offline and add a small trending layer.
6. **Sharding by equal letter ranges** (37 against 11 in section 12) instead of by measured traffic, or sharding at all when one copy fits in memory.
7. **No debounce or client cache** (9 keystrokes became 2 requests and 1 cache hit in section 13).
8. **Letting slow replies overwrite newer ones** because responses aren't matched to the current text.
9. **Fuzzy matching from the first letter**, which turns two letters into noise.
10. **Filtering only when building the index**, so a newly blocked query stays visible until the next rebuild.
11. **Suggesting rare queries**, which can leak private information; require a minimum number of distinct users.
12. **Caching personalised suggestions in a shared CDN**, showing one user's history to another.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call autocomplete designed.
>
> **Picture:** the librarian's opening checklist.

- [ ] Requirements: number of suggestions, latency budget per keystroke, freshness for trends and the main index, languages and regions, personalisation, typo tolerance, policy filtering?
- [ ] Estimates: searches per day, requests per search after debouncing, peak factor, index size, log volume?
- [ ] API: cacheable GET with prefix, language, region and limit; logging searches; deleting history; reporting predictions?
- [ ] Data model: logs, aggregated counts, index snapshots with versions, trending layer, blocklist, user history?
- [ ] Index structure: trie with top-k per node, radix tree or FST, or sorted array plus short-prefix cache; memory per node?
- [ ] Ranking: decayed popularity with a half-life, distinct users, minimum thresholds, context signals?
- [ ] Freshness: rebuild schedule, a streaming trending layer, merging with a boost, safe snapshot rollout and rollback?
- [ ] Scaling: full copies vs prefix shards cut by traffic, replicas for hot prefixes, per-region indexes?
- [ ] Client: debounce delay, local cache, ignoring stale replies, CDN caching of public answers?
- [ ] Typos: edit-distance limit, minimum prefix length, exact-first ranking, misspelling tables from logs?
- [ ] Safety and privacy: filtering at build and serve time, variations removed, normalisation, minimum users per query, history deletion?
- [ ] Failures and quality: stateless servers reload snapshots, degrade without trending or without suggestions, measured pick rate and keystrokes saved?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. What data structure would you use?**
A trie where each node caches the top-k completions under it, so a lookup is a walk down the typed letters and a read of the node's list. Compact versions (radix trees, FSTs) save memory; a sorted array with binary search plus cached answers for short prefixes also works.

**Q2. How do you compute the top-k at each node?**
Bottom-up at build time: each node's list is the best k of its own query plus its children's lists. Anything not on a child's list is beaten by k queries in that child, so it can't make the parent's list.

**Q3. How do you rank suggestions?**
By popularity with time decay: each search's weight halves every half-life, so recent interest counts more. Count distinct users, drop rare queries, and add context like language, region and the user's own history.

**Q4. How do trending queries appear quickly?**
A streaming job counts the last hour's searches per prefix and region and updates a small trending store every minute; servers merge it with the main index using a boost. The main index is rebuilt hourly or daily.

**Q5. How do you update the index without slowing reads?**
Build a new immutable snapshot offline, check it, publish it with a version, load it beside the old one on each server and switch atomically. No locks on reads, and rollback is switching back.

**Q6. How much traffic and memory is involved?**
With 1 billion searches a day and about 6 requests each after debouncing: 69,000 requests a second on average, 139,000 at peak. An index of the top 10 million queries is at most about 14 GB, so it fits in memory and scales with replicas.

**Q7. How do you shard it?**
Often you don't: every server holds a full copy. If you must, split by language and region first, then by prefix ranges cut by measured traffic, and add replicas for hot prefixes.

**Q8. What does the client do?**
Debounce for 100 to 200 ms, cache answers by prefix, ignore replies that don't match the current text, and use cacheable responses so a CDN serves popular prefixes.

**Q9. How do you handle typos?**
Allow one edit after 3 or more letters, rank exact matches first, and keep it cheap with a bounded trie search or a table of common misspellings learned from logs.

**Q10. How do you keep suggestions safe?**
A blocklist applied when building and again when serving, user reports, removal of close variations by matching normalised text, and a minimum number of distinct users per query for privacy.

**Q11. How does personalisation work?**
Fetch the user's recent searches matching the prefix and merge them with the global list; never cache personalised answers in shared caches, and let users delete their history.

**Q12. What happens when parts fail?**
Suggest servers just reload the latest snapshot; without the trending store they serve the base index; if everything fails, the box behaves like a normal text field and search still works.

## 19. Scenario-based questions
> **In one line:** real situations and the fix to reach for.
>
> **Picture:** the librarian's incident log.

1. **Suggestions take 300 ms and the database is at 100% CPU.** Prefix queries per keystroke; precompute top-k per prefix and serve from memory.
2. **A big match ends and the score query doesn't appear for hours.** Daily rebuild only; add a streaming trending layer merged with a boost.
3. **A meme from last year still tops "w".** All-time counts; rank by decayed scores with a half-life.
4. **A bot pushed a spam query into suggestions.** Raw counts; count distinct users, drop outliers, and filter at serve time.
5. **One server group is overloaded while others idle.** Alphabet sharding; cut ranges by measured traffic or keep full copies with replicas.
6. **Traffic doubled after a new mobile app launched.** No debounce; debounce on the client and cache by prefix.
7. **Users see suggestions for what they typed a moment ago.** Stale replies applied; tag requests and drop mismatched replies.
8. **An offensive prediction was reported and is still visible tonight.** Filter only at build time; serve-time blocklist with normalised matching and variations.
9. **A rare query with a phone number appeared as a suggestion.** No privacy threshold; require a minimum number of distinct users.
10. **A user sees someone else's past searches.** Personalised responses cached publicly; mark them private and merge on the client.
11. **After a deploy, every suggestion is empty.** A broken snapshot; validate before publishing and roll back by switching versions.
12. **Japanese users get English suggestions.** One global index; separate indexes per language and region.
13. **"cafe" and "Café" show different suggestions.** No normalisation; fold case, accents and spaces at index and lookup time.
14. **Product asks for suggestions of products, not queries, in a shop.** Index product names with popularity and stock as the weight, filter out-of-stock items at serve time, and show categories alongside.

## 20. Practice tasks
> **In one line:** change the programs above and predict the result before running them.
>
> **Picture:** practice drills at the librarian's counter.

1. In `Estimate`, cut requests per search from 6 to 4 with better debouncing. What's the peak rate?
2. In `TrieTopK`, set `K = 2` and add "cartoon 95". What are the cards for "c", "car" and "cart"?
3. In `SortedRange`, query "cat". What's the range, and how many entries are scanned?
4. In `DecayCounts`, change the half-life to 12 hours. Which query is first now?
5. In `MergeLayers`, change the boost to 2. What's the new top 5?
6. In `ShardByPrefix`, give "s" a share of 30. Where do the traffic cuts fall?
7. In `Debounce`, change the wait to 250 ms. How many requests are sent?
8. In `FuzzyPrefix`, type "waether". Which candidates are within one edit, and why does a swap of two letters cost two edits here (but one in Elasticsearch, which counts transpositions as one edit by default)?
9. Practice set: `day-18-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the librarian's pocket card.

- Requirements: top 5 to 10 completions per keystroke within about 100 ms; trends in minutes; safe, localised, optionally personal; degrade quietly.
- Estimates: 6 billion requests a day, 69,444/s average and 138,889/s at peak; index at most 14 GB (fits in memory); 50 GB of logs a day.
- Index: trie with top-k cached per node, built bottom-up from children's lists; lookup = letters typed; radix trees and FSTs are compact; sorted arrays plus short-prefix caches also work.
- Ranking: decayed counts (half-life), distinct users, thresholds, context.
- Freshness: immutable snapshots rebuilt hourly or daily, swapped atomically; a trending layer updated every minute, merged with a boost; blocklist at build and serve time.
- Scale: full copies first; shards by language, region and traffic-cut prefix ranges; replicas for hot prefixes.
- Client: debounce (100 to 200 ms), prefix cache, drop stale replies, CDN for public answers.
- Typos: one edit after 3 letters, exact matches first.
- Elasticsearch completion suggester: in-memory, fast to query, costly to build; 5 suggestions by default; single shard recommended when possible.
- Google's predictions use language, location, trending interest and past searches, and policy-breaking predictions and their variations are removed.

---

**Next:** [Day 19: design a distributed job scheduler](day-19-distributed-job-scheduler.md): running millions of timed and recurring jobs exactly when they're due, with leases, retries and no job run twice by accident, like cron at cloud scale.
