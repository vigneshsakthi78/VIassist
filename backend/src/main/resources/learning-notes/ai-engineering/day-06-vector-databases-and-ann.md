# AI Engineering Day 6: Vector Databases and ANN Search

**Goal:** understand how vector databases find the nearest vectors among millions in milliseconds: exact search vs approximate nearest neighbour (ANN) search, the ideas behind IVF and HNSW indexes, the knobs that trade speed for recall, and how to do it all in PostgreSQL with pgvector, including filters and multitenancy.

**Facts used today (from official docs, read without saving):**
- **pgvector README:** exact and approximate nearest-neighbour search inside PostgreSQL; operators `<->` L2 distance, `<#>` negative inner product, `<=>` cosine distance, `<+>` L1 distance; without an index it does exact search (perfect recall); approximate indexes trade some recall for speed, and results can change after adding one; **HNSW** builds a multilayer graph with a better speed–recall trade-off than IVFFlat but slower builds and more memory, needs no training step, options `m` (max connections per layer, 16 by default) and `ef_construction` (64 by default), query option `hnsw.ef_search` (40 by default); **IVFFlat** divides vectors into lists and searches the closest ones, builds faster with less memory, should be created after data is loaded, start with `lists` = rows ÷ 1000 up to 1M rows and √rows above that, and `ivfflat.probes` (1 by default) around √lists; the `vector` type can be indexed up to 2,000 dimensions and `halfvec` up to 4,000; with approximate indexes, filtering happens after the index scan, so a filter matching 10% of rows with ef_search 40 returns only about 4 rows on average, and iterative index scans can scan further; partial indexes and partitioning help filtering and multitenancy.

## 1. Words you need today
> **In one line:** a vector database stores vectors with their ids and metadata and answers "which stored vectors are nearest to this one?" fast, usually approximately.
>
> **Picture:** a huge library where books are shelved by meaning; an index is the system of signs and corridors that gets you to the right shelf without walking every aisle.

| Word | Plain meaning | Example |
|---|---|---|
| **k-NN search** | Find the k nearest vectors to a query | top 5 chunks for a question |
| **Exact search** | Compare with every vector (brute force) | perfect results, slow at millions |
| **ANN** | Approximate nearest neighbours: check only promising vectors | milliseconds, may miss a few |
| **Recall@k** | Share of the true top k that the ANN search returned | 9 of the true top 10 found = 0.9 |
| **IVF / IVFFlat** | Cluster vectors into lists; search only the closest lists | lists = 1,000, probes = 32 |
| **HNSW** | Hierarchical navigable small world: a layered graph walked greedily towards the query | m = 16, ef_search = 40 |
| **ef_search** | How many candidates HNSW keeps while searching | higher = better recall, slower |
| **Metadata filter** | A condition on other columns | `WHERE tenant_id = 42` |
| **Quantisation** | Store numbers with fewer bits | float32 → float16 (`halfvec`) or int8 |

## 2. Exact vs approximate, and recall
> **In one line:** exact search is always right but costs one comparison per vector; ANN search checks a small fraction and is judged by recall: how many of the true nearest neighbours it found.
>
> **Picture:** finding the five tallest people in a stadium by measuring everyone (exact) or by measuring only the people in the few rows where tall people tend to sit (approximate).

```java
import java.util.*;                                                             // sets and lists

public class RecallAtK {                                                        // compare an approximate result with the truth
    static double recall(List<Integer> truth, List<Integer> approx) {           // share of the true top k that were found
        Set<Integer> t = new HashSet<>(truth); int hit = 0;                     // the true set
        for (int id : approx) if (t.contains(id)) hit++;                        // count matches
        return (double) hit / truth.size();                                     // found ÷ k
    }                                                                           // end recall

    public static void main(String[] args) {                                    // one query, three index settings
        List<Integer> exact = List.of(17, 4, 92, 33, 8);                        // brute force: the true top 5
        Map<String, List<Integer>> runs = new LinkedHashMap<>();                // results from approximate settings
        runs.put("ef_search 10 ", List.of(17, 4, 51, 33, 70));                  // fast but missed two
        runs.put("ef_search 40 ", List.of(17, 4, 92, 33, 61));                  // missed one
        runs.put("ef_search 200", List.of(17, 4, 92, 33, 8));                   // found all
        for (var e : runs.entrySet()) System.out.printf("%s recall@5 = %.1f%n", e.getKey(), recall(exact, e.getValue())); // one line each
    }                                                                           // end main
}                                                                               // end class
```

```text
ef_search 10  recall@5 = 0.6
ef_search 40  recall@5 = 0.8
ef_search 200 recall@5 = 1.0
```

**Dry run: ef_search 10**

| Returned id | In the true top 5? | Hits so far |
|---|---|---|
| 17 | yes | 1 |
| 4 | yes | 2 |
| 51 | no | 2 |
| 33 | yes | 3 |
| 70 | no | 3 |

Recall@5 = 3 ÷ 5 = 0.6. In practice you measure recall over hundreds of test queries by running exact search (no index, or a brute-force job) as the truth, then tune the index until recall is high enough (often 0.95+) at acceptable latency. For RAG, missing the one chunk with the answer is what hurts, so recall matters more than shaving milliseconds.

## 3. IVF: search only the closest lists
> **In one line:** IVF splits vectors into clusters (lists) around centre points; a query is compared with the centres first, then only with vectors in the nearest few lists (probes).
>
> **Picture:** a city's post sorting: letters go to the right district first, and the postman only searches the streets of the one or two nearest districts.

```java
import java.util.*;                                                             // lists

public class ToyIvf {                                                           // inverted-file index in 2 dimensions
    static double d2(double[] a, double[] b) { return (a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]); } // squared distance

    public static void main(String[] args) {                                    // 4 lists, 12 points
        double[][] centre = {{0, 0}, {10, 0}, {0, 10}, {10, 10}};               // list centres (k-means would learn these)
        double[][] pts = {{1, 1}, {2, 0}, {0, 3}, {9, 1}, {11, 2}, {8, 0}, {1, 9}, {2, 11}, {0, 8}, {9, 9}, {11, 11}, {4.9, 4.9}}; // stored vectors
        List<List<Integer>> lists = new ArrayList<>(); for (int c = 0; c < 4; c++) lists.add(new ArrayList<>()); // empty lists
        for (int i = 0; i < pts.length; i++) {                                  // assign each point to its nearest centre
            int best = 0; for (int c = 1; c < 4; c++) if (d2(pts[i], centre[c]) < d2(pts[i], centre[best])) best = c; // nearest
            lists.get(best).add(i);                                             // file it there
        }                                                                       // end assignment
        System.out.println("lists: " + lists);                                  // what went where
        double[] q = {5.5, 5.0};                                                // a query near the middle
        Integer[] order = {0, 1, 2, 3};                                         // centres by distance to the query
        Arrays.sort(order, (a, b) -> Double.compare(d2(q, centre[a]), d2(q, centre[b]))); // nearest list first
        for (int probes = 1; probes <= 2; probes++) {                           // search 1 list, then 2
            int best = -1, checked = 0;                                         // best point and work done
            for (int p = 0; p < probes; p++) for (int i : lists.get(order[p])) { checked++; if (best < 0 || d2(q, pts[i]) < d2(q, pts[best])) best = i; } // scan chosen lists
            System.out.printf("probes %d: lists %s, checked %d points, nearest found = point %d %s%n", probes, Arrays.asList(order).subList(0, probes), checked, best, Arrays.toString(pts[best])); // result
        }                                                                       // end probes
        int truth = 0; for (int i = 1; i < pts.length; i++) if (d2(q, pts[i]) < d2(q, pts[truth])) truth = i; // brute force for comparison
        System.out.println("exact nearest = point " + truth + " " + Arrays.toString(pts[truth])); // the true answer
    }                                                                           // end main
}                                                                               // end class
```

```text
lists: [[0, 1, 2, 11], [3, 4, 5], [6, 7, 8], [9, 10]]
probes 1: lists [1], checked 3 points, nearest found = point 3 [9.0, 1.0]
probes 2: lists [1, 3], checked 5 points, nearest found = point 3 [9.0, 1.0]
exact nearest = point 11 [4.9, 4.9]
```

**Dry run: the query (5.5, 5.0)**

| Centre | Squared distance to query | Order |
|---|---|---|
| (10, 0) | 4.5² + 5² = 45.25 | 1st |
| (10, 10) | 4.5² + 5² = 45.25 | 2nd (tie, kept in index order) |
| (0, 0) | 5.5² + 5² = 55.25 | 3rd |
| (0, 10) | 5.5² + 5² = 55.25 | 4th |

The true nearest point (4.9, 4.9) sits in list 0, centred at (0, 0), which is only the 3rd-closest centre, so with 1 or 2 probes it's **missed**. That's IVF's weakness: points near cluster borders. More probes fix it at the cost of checking more points (probes = number of lists is exact search). pgvector's starting advice: lists = rows ÷ 1000 (up to 1M rows), probes ≈ √lists, and build the index **after** loading data, because the centres are learned from the data present.

## 4. HNSW: walking a graph towards the query
> **In one line:** HNSW links every vector to a few near neighbours, then searches by walking from an entry point to whichever neighbour is closer to the query, keeping a list of the best `ef` candidates so it doesn't get stuck in a dead end; upper layers with fewer nodes give long jumps first.
>
> **Picture:** finding a house in a new city: take the motorway to the right area (top layer), then main roads, then side streets (bottom layer), always turning towards the target, while remembering a few promising turns in case the street you chose is a dead end.

The program runs the bottom-layer search on a small hand-made graph. With `ef = 1` it's pure greedy and gets stuck; a bigger `ef` keeps alternative routes alive:

```java
import java.util.*;                                                             // queues, sets, lists

public class GraphSearch {                                                      // best-first search with a candidate list of size ef
    static final double[][] P = {{0, 0}, {2, 1}, {5, 2}, {6, 5}, {1, 4}, {2, 7}, {3, 9}, {9, 2}, {9, 5}, {7, 7}}; // node positions
    static final int[][] EDGES = {{1, 4}, {0, 2}, {1, 3, 7}, {2, 9, 8}, {0, 5}, {4, 6}, {5}, {2, 8}, {3, 7}, {3}}; // neighbours of each node
    static double d(int i, double[] q) { return Math.hypot(P[i][0] - q[0], P[i][1] - q[1]); } // distance to the query

    static String search(double[] q, int ef) {                                  // returns the best node found and the work done
        PriorityQueue<Integer> cand = new PriorityQueue<>(Comparator.comparingDouble(i -> d(i, q))); // nearest candidate first
        PriorityQueue<Integer> best = new PriorityQueue<>(Comparator.comparingDouble(i -> -d(i, q))); // farthest kept result first
        Set<Integer> seen = new HashSet<>(List.of(0)); cand.add(0); best.add(0); // start at the entry point, node 0
        int visits = 0;                                                         // nodes whose neighbours we looked at
        while (!cand.isEmpty()) {                                               // explore
            int c = cand.poll();                                                // closest unexplored candidate
            if (d(c, q) > d(best.peek(), q)) break;                             // worse than everything kept: stop
            visits++;                                                           // expand it
            for (int n : EDGES[c]) {                                            // its neighbours
                if (!seen.add(n)) continue;                                     // already seen
                if (best.size() < ef || d(n, q) < d(best.peek(), q)) {          // worth keeping?
                    cand.add(n); best.add(n);                                   // explore later and remember
                    if (best.size() > ef) best.poll();                          // keep only ef results
                }                                                               // end keep
            }                                                                   // end neighbours
        }                                                                       // end explore
        int top = best.stream().min(Comparator.comparingDouble(i -> d(i, q))).get(); // the nearest kept node
        return String.format("node %d at distance %.3f after expanding %d nodes", top, d(top, q), visits); // summary
    }                                                                           // end search

    public static void main(String[] args) {                                    // one query, several ef values
        double[] q = {8, 8};                                                    // near node 9 at (7, 7)
        for (int ef : new int[]{1, 2, 4, 8}) System.out.println("ef " + ef + ": " + search(q, ef)); // the trade-off
        int truth = 0; for (int i = 1; i < P.length; i++) if (d(i, q) < d(truth, q)) truth = i; // brute force
        System.out.printf("exact: node %d at distance %.3f%n", truth, d(truth, q)); // the right answer
    }                                                                           // end main
}                                                                               // end class
```

```text
ef 1: node 6 at distance 5.099 after expanding 4 nodes
ef 2: node 6 at distance 5.099 after expanding 4 nodes
ef 4: node 9 at distance 1.414 after expanding 9 nodes
ef 8: node 9 at distance 1.414 after expanding 10 nodes
exact: node 9 at distance 1.414
```

**Dry run: ef = 1 (pure greedy)**

| Step | At node | Neighbours (distance to (8, 8)) | Move to |
|---|---|---|---|
| 1 | 0 (0, 0), 11.31 | 1: 9.22, 4: 8.06 | 4 |
| 2 | 4 (1, 4), 8.06 | 5: 6.08 | 5 |
| 3 | 5 (2, 7), 6.08 | 6: 5.10 | 6 |
| 4 | 6 (3, 9), 5.10 | none new | stop: a dead end |

Node 6 is the best greedy could see, but node 9 at distance 1.414 was reachable through 1 → 2 → 3. With `ef` = 2 the search still drops node 1 too early; with `ef` = 4 it keeps node 1 in the list long enough to explore that route and finds node 9, at the cost of expanding 9 nodes instead of 4. That's exactly the `ef_search` trade-off: more work, better recall. Real HNSW adds upper layers (each holding a random fraction of nodes) so the search starts with long jumps and arrives near the right area before the careful bottom-layer search; that's why it usually needs only a few hundred distance computations even for millions of vectors.

## 5. The knobs and what they cost
> **In one line:** every ANN index trades recall against speed and memory; build-time knobs shape the index, query-time knobs decide how hard each search looks.
>
> **Picture:** a search party: more people and longer searching find the lost hiker more often, at a cost.

| Knob | Index | When set | Higher means |
|---|---|---|---|
| `m` (default 16) | HNSW | build | more links per node: better recall, more memory, slower build |
| `ef_construction` (default 64) | HNSW | build | better graph quality, slower build and inserts |
| `hnsw.ef_search` (default 40) | HNSW | each query | better recall, slower queries; must be ≥ the LIMIT you need |
| `lists` | IVFFlat | build | smaller lists: faster per probe, but more border misses |
| `ivfflat.probes` (default 1) | IVFFlat | each query | better recall, slower; probes = lists means exact |
| Dimensions / quantisation | both | design | fewer bits or dimensions: less memory, faster, slightly worse quality |

| | HNSW | IVFFlat |
|---|---|---|
| Speed–recall trade-off | better | worse |
| Build time and memory | slower, more | faster, less |
| Needs data before building | no (no training step) | yes (centres learned from the data) |
| Inserts after building | handled well | lists can drift as data changes; rebuild occasionally |

How to tune: build a test set of queries, compute exact top-k once, then raise `ef_search` (or `probes`) until recall@k meets your target (for example 0.95), and check p95 latency at that setting.

## 6. pgvector in practice
> **In one line:** pgvector adds a `vector` column type, distance operators and HNSW/IVFFlat indexes to PostgreSQL, so embeddings live next to your normal data with transactions, joins, backups and SQL filters.
>
> **Picture:** adding a new type of shelf to the warehouse you already run, instead of renting a second warehouse.

```sql
-- not run: needs PostgreSQL with the pgvector extension installed
CREATE EXTENSION IF NOT EXISTS vector;                         -- once per database
CREATE TABLE chunks (                                          -- one row per chunk of a document
  id          bigserial PRIMARY KEY,                           -- chunk id
  doc_id      bigint NOT NULL,                                 -- the source document, for citations
  tenant_id   bigint NOT NULL,                                 -- whose data this is
  content     text   NOT NULL,                                 -- the chunk text
  model       text   NOT NULL,                                 -- which embedding model made the vector
  embedding   vector(1536) NOT NULL                            -- vector type: indexable up to 2,000 dimensions
);                                                             -- end table
CREATE INDEX ON chunks USING hnsw (embedding vector_cosine_ops);   -- operator class must match the query operator
CREATE INDEX ON chunks (tenant_id);                            -- a normal B-tree index for the filter
SET hnsw.ef_search = 100;                                      -- look harder than the default 40
SELECT id, content, 1 - (embedding <=> :query_vec) AS cosine_similarity  -- <=> is cosine distance = 1 - similarity
FROM chunks                                                    -- the table
WHERE tenant_id = :tenant                                      -- only this tenant's rows
ORDER BY embedding <=> :query_vec                              -- ORDER BY + LIMIT is what uses the index
LIMIT 5;                                                       -- top 5
```

Rules that bite people:
- **The operator must match the index's operator class:** an index built with `vector_cosine_ops` is used for `<=>`, not for `<->`.
- **`ORDER BY … LIMIT` is what uses the index;** a `WHERE embedding <=> q < 0.3` without ORDER BY/LIMIT won't.
- **`<#>` returns the negative inner product** (PostgreSQL index scans only go in ascending order), so multiply by −1 to show it.
- **More than 2,000 dimensions** can't be indexed with `vector`; use `halfvec` (up to 4,000, half the memory) or fewer dimensions.
- **From Java:** Spring's `JdbcTemplate` can pass the vector as a string like `'[0.1,0.2,…]'` cast with `::vector`, or use the pgvector-java library; Spring AI's `PgVectorStore` does it for you (Day 9).

## 7. Filters and multitenancy
> **In one line:** with an approximate index, the database first finds about `ef_search` nearest vectors and only then applies your WHERE filter, so a selective filter can leave too few results; fix it with iterative scans, an exact search over the filtered rows, partial indexes or partitions.
>
> **Picture:** a shop assistant fetches the 40 shirts closest to your style from the whole store, then removes everything not in your size, and you're left with 4.

The program simulates 1,000 chunks spread over 10 tenants (10% each). The index returns the 40 nearest overall; the filter keeps only tenant 3's:

```java
import java.util.*;                                                             // lists

public class PostFilter {                                                       // why filters after an ANN scan return too few rows
    public static void main(String[] args) {                                    // 1,000 rows, 10 tenants
        int n = 1000, efSearch = 40, want = 5, tenant = 3;                      // sizes and the query's tenant
        Integer[] byDistance = new Integer[n];                                  // row ids ordered by distance to the query
        for (int i = 0; i < n; i++) byDistance[i] = i;                          // ids
        Arrays.sort(byDistance, Comparator.comparingInt(i -> (i * 37) % n));    // a fixed pseudo-random distance order
        int kept = 0;                                                           // rows that pass the filter
        for (int k = 0; k < efSearch; k++) if (byDistance[k] % 10 == tenant) kept++; // post-filter the 40 candidates
        System.out.printf("post-filter: %d of %d candidates belong to tenant %d (wanted %d)%n", kept, efSearch, tenant, want); // too few
        int scanned = 0, found = 0;                                             // iterative scan: keep going until enough
        while (found < want) { if (byDistance[scanned] % 10 == tenant) found++; scanned++; } // scan further down the list
        System.out.printf("iterative scan: %d found after scanning %d candidates%n", found, scanned); // enough, more work
        System.out.printf("exact search on tenant %d only: %d rows to compare, all %d results correct%n", tenant, n / 10, want); // B-tree filter first, then brute force
    }                                                                           // end main
}                                                                               // end class
```

```text
post-filter: 4 of 40 candidates belong to tenant 3 (wanted 5)
iterative scan: 5 found after scanning 42 candidates
exact search on tenant 3 only: 100 rows to compare, all 5 results correct
```

| Approach | How (pgvector) | Good when |
|---|---|---|
| Raise `ef_search` | `SET hnsw.ef_search = 200` | Filter keeps a fair share of rows |
| Iterative index scans | `SET hnsw.iterative_scan = strict_order` (or `relaxed_order`) | Filter is selective; scans on until enough rows match |
| Filter first, then exact search | B-tree index on `tenant_id`; PostgreSQL may skip the vector index | Each tenant has few rows (thousands) |
| Partial index | `CREATE INDEX … WHERE (category_id = 123)` | A few fixed filter values |
| Partitioning | Partition the table by tenant or category | Many tenants, each large |
| Separate index or collection per tenant | Dedicated vector stores often call this a namespace | Strong isolation needed |

**Security note:** the tenant or permission filter must be added by your code from the logged-in user, never from the model or the user's text. A missing filter in a RAG system leaks other customers' documents (Day 12).

## 8. Choosing a vector store
> **In one line:** start with the database you already run (PostgreSQL + pgvector, or Elasticsearch/OpenSearch k-NN) unless scale, latency or features clearly need a dedicated vector database.
>
> **Picture:** before buying a van, check whether your car's boot is big enough.

| Option | Strengths | Watch out for |
|---|---|---|
| PostgreSQL + pgvector | One system: SQL filters, joins, transactions, backups; Spring support | Tuning memory for HNSW builds; very large scale needs care (partitioning, replicas) |
| Elasticsearch / OpenSearch k-NN | Keyword (BM25) and vectors together: natural hybrid search | Another cluster to run if you don't have one |
| Dedicated vector DBs (for example Pinecone, Qdrant, Weaviate, Milvus) | Built for vectors at scale; managed options; rich filtering | Another system: data sync, security, cost |
| Redis with vector search | Very low latency, in memory | Memory cost for large corpora |
| In-process library (brute force or an ANN library) | Simplest for small, static sets | No persistence, scaling or filters by default |

Questions to ask: how many vectors now and in 2 years, queries per second and latency target, filtering and multitenancy needs, hybrid search, update rate, who operates it, and data-residency rules. Measure recall and latency on your own data before choosing.

## 9. Common mistakes
> **In one line:** most vector-search problems come from untested recall, filters that starve results, mismatched operators and treating the index as exact.
>
> **Picture:** a satnav set to the wrong country, guiding confidently.

1. **Never measuring recall:** ANN quietly misses the chunk with the answer, and nobody knows.
2. **Selective filters with a small `ef_search`:** queries return 1–2 results instead of 5.
3. **Index operator class doesn't match the query operator** (cosine index, L2 query), so the index isn't used.
4. **Building IVFFlat on an empty or tiny table:** the centres don't represent the real data.
5. **`ef_search` lower than the LIMIT,** so it can't return enough rows.
6. **Forgetting memory for HNSW builds** (`maintenance_work_mem`), making builds crawl.
7. **Mixing embedding models in one column.**
8. **Tenant filters coming from user input or missing entirely.**
9. **Choosing a dedicated vector DB before checking whether pgvector would do,** adding a system to sync and secure.
10. **Expecting identical results before and after adding an index:** approximate search changes results.

## 10. Every-corner checklist
> **In one line:** settle these before a vector index goes to production.
>
> **Picture:** the inspection list before a bridge opens.

- [ ] Exact top-k computed for a test set; recall@k measured for the chosen settings?
- [ ] Index type (HNSW / IVFFlat) and parameters chosen with build time and memory in mind?
- [ ] Operator class matches the query operator and the embedding's normalisation?
- [ ] `ef_search` / `probes` set per query type; ≥ LIMIT?
- [ ] Filters tested for selectivity; iterative scans, partial indexes or partitions where needed?
- [ ] Tenant and permission filters added by code from the session?
- [ ] Dimensions within index limits (2,000 for `vector`, 4,000 for `halfvec`)?
- [ ] Memory and storage sized (vectors + index), backups and replicas planned?
- [ ] Re-index plan for model changes and large data changes?
- [ ] Latency monitored (p95) along with recall on a sampled set?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Why do we need ANN search?**
Exact search compares the query with every vector, which is too slow at millions of vectors. ANN checks a small, promising subset in milliseconds and accepts occasionally missing a neighbour.

**Q2. What is recall@k?**
The share of the true top k (from exact search) that the approximate search returned. 0.9 means 9 of the 10 true neighbours were found.

**Q3. How does IVF work?**
Vectors are clustered into lists around centres. A query finds the closest centres and searches only those lists (probes). More probes = better recall, slower; points near list borders are the weak spot.

**Q4. How does HNSW work?**
A layered graph: each node links to near neighbours. Search starts at the top layer with long jumps, then walks greedily towards the query on lower layers, keeping a candidate list of size ef so it doesn't get stuck.

**Q5. HNSW vs IVFFlat?**
HNSW: better speed–recall trade-off, no training step, but slower builds and more memory. IVFFlat: faster builds, less memory, needs data before building, lower recall at the same speed.

**Q6. What do m, ef_construction and ef_search control?**
m = links per node; ef_construction = candidate list size while building (both: quality vs build time and memory); ef_search = candidate list size per query (recall vs speed).

**Q7. Why do filters cause problems with ANN?**
The index returns about ef_search candidates and the filter is applied afterwards; a filter matching 10% leaves about 4 of 40. Use iterative scans, higher ef_search, filter-first exact search, partial indexes or partitions.

**Q8. Which pgvector operators exist?**
`<->` L2 distance, `<#>` negative inner product, `<=>` cosine distance, `<+>` L1. Cosine similarity = 1 − `<=>`.

**Q9. When would you choose pgvector over a dedicated vector DB?**
When you already run PostgreSQL, the data fits comfortably, and you value SQL filters, joins, transactions and one system to operate. Choose dedicated when scale or features demand it, after measuring.

**Q10. How do you tune an ANN index?**
Compute exact results for test queries, then increase ef_search or probes until recall meets the target, and check p95 latency and memory at that setting.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for vector search.

1. **After adding an HNSW index, some questions the bot used to answer now fail.** ANN recall is below 1. Measure recall@k against exact search; raise `ef_search` until recall is acceptable.
2. **A query with `WHERE tenant_id = 42 LIMIT 5` returns only 2 rows.** Post-filtering after the ANN scan. Enable iterative scans, raise `ef_search`, or rely on a B-tree filter plus exact search for small tenants.
3. **The vector index isn't used: queries take 3 seconds.** Check that the index operator class matches the operator (`vector_cosine_ops` with `<=>`) and that the query uses `ORDER BY … LIMIT`.
4. **An IVFFlat index built at launch with 1,000 rows now serves 2 million and recall is poor.** Lists were learned from the tiny early data. Rebuild with lists ≈ √rows and tune probes, or switch to HNSW.
5. **HNSW index build on 10 million rows is taking days.** Increase `maintenance_work_mem` so the graph fits, use parallel build workers, consider fewer dimensions or `halfvec`, and keep defaults for m and ef_construction unless recall needs more.
6. **The embedding model has 3,072 dimensions and pgvector refuses to index it.** `vector` indexes up to 2,000 dimensions. Use `halfvec` (up to 4,000) or ask the API for fewer dimensions.
7. **A customer saw another customer's document in an answer.** The tenant filter was missing or came from user input. Enforce it in code from the session, add tests, and consider per-tenant partitions or row-level security.
8. **The team wants a dedicated vector DB for 200,000 chunks.** pgvector or even brute force handles that easily; avoid a new system unless there's a measured need.
9. **p95 latency doubled after raising `ef_search` to 400.** Find the smallest `ef_search` that meets the recall target; use different settings for interactive and batch queries.
10. **Search results change slightly after every reindex.** Normal for approximate indexes. Evaluate quality on a test set rather than expecting identical results.
11. **A search needs both an error code match and meaning.** Use hybrid search: keyword (BM25 / full text) plus vectors, combined (Day 8), or Elasticsearch/OpenSearch where both live together.
12. **Inserts slow down a lot once the HNSW index exists.** Each insert updates the graph. Batch inserts, build the index after bulk loads, or accept the cost for live updates.
13. **A product manager asks "is vector search accurate?"** Explain recall: show recall@5 on your test set (for example 0.97) and how the answer step handles misses.
14. **Memory on the database server is exhausted after adding embeddings.** Size vectors plus index (HNSW adds graph links per node); use fewer dimensions, `halfvec`, a replica for search, or a separate store.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `RecallAtK`, compute recall@3 for each run using only the first 3 ids of each list.
2. In `ToyIvf`, how many probes find point 11? Change the loop to go up to 4 and check.
3. In `ToyIvf`, move point 11 to (3, 3). Which list is it in, and is it found with 1 probe for query (2, 2)?
4. In `GraphSearch`, add an edge 6 → 9 (and 9 → 6). What does `ef 1` find now?
5. In `PostFilter`, set `efSearch` to 100. How many tenant-3 rows survive?
6. Write the pgvector query for the top 10 by inner product, showing the positive inner product.

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Exact search = compare with everything: perfect but slow at scale; ANN = check a promising subset.
- Recall@k = true top-k found ÷ k; measure it against exact search on test queries.
- IVF: cluster into lists, search the nearest `probes` lists; border points are the weak spot.
- HNSW: layered graph, greedy walk with an `ef`-sized candidate list; better speed–recall, more memory.
- HNSW knobs: m (16), ef_construction (64), ef_search (40); IVFFlat: lists, probes (1).
- pgvector operators: `<->` L2, `<#>` negative inner product, `<=>` cosine distance, `<+>` L1.
- The index operator class must match the query operator; ORDER BY … LIMIT uses the index.
- `vector` indexes up to 2,000 dims, `halfvec` up to 4,000.
- Filters apply after the ANN scan: use iterative scans, higher ef_search, partial indexes, partitions.
- Tenant filters come from the session; start with pgvector unless a dedicated store is clearly needed.

---

**Next:** [Day 6 practice set](day-06-practice-problems.md), then [Day 7: RAG end to end](day-07-rag-end-to-end.md).
