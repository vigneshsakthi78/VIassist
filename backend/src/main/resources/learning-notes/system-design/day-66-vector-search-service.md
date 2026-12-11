# System Design Day 66: A Vector Search Service (how "find the items whose meaning is closest to this query" works at a billion vectors: 3.07 TB of float32 vectors shrink to 96 GB as product-quantized codes; an inverted-file index found recall@10 of 0.958 scanning 9.5% of the data; 8-byte codes alone found 0.287 of the true neighbours but 0.980 after re-ranking 500 candidates exactly; a filter matching 1% of the items left post-filtering with 1.1 results out of 10; and, timed, an IVF probe answered in 2.56–3.46 ms where a full scan of 200,000 vectors took 10.9–20.9 ms)

**Goal:**
- Design the retrieval service behind semantic search, recommendations ("more like this") and retrieval-augmented generation: items are turned into **embedding** vectors by a model, the service indexes them, and a query vector gets its **k nearest neighbours** in milliseconds. Cover the index (**IVF**, graph indexes such as **HNSW**), compression (**scalar** and **product quantization**), **re-ranking**, **metadata filters**, sharding and replication, fresh writes and deletes, and what happens when the embedding model changes.
- Know the trade-offs: recall against latency and memory, compressing against re-ranking, filtering before, during or after the search, and rebuilding an index against updating it.
- Ready for: "Design a vector database", "Design semantic search", "Design the retrieval part of a RAG system", "Design 'similar products'", "Why does my filtered vector search return too few results?", "How much memory do a billion embeddings need?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The data is synthetic: Gaussian clusters, not embeddings from a real model, so the recall figures show the shape of each trade-off, not what a real data set will give. Traffic and sizes are assumptions. What I say about HNSW, FAISS, real vector databases and embedding models is as I know them; I did not implement a graph index today.
- `VecEstimates`, `IvfSim` and `PqSim` print the same output every run: the same md5 on 6 runs (`535993cb`, `a8a2f077` and `956e202d`), and the pasted output is a 7th. Their data and k-means starts are seeded.
- `VecBench` times real searches; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Every pass checks that the parallel full scan gave the same nearest neighbour as the single-threaded one. Its recall line (top-1 found) doesn't depend on timing and was the same in every run.
- **What I changed after a run:**
  - My first `IvfSim` data was too easy: clusters with noise 0.6 around 100 centres were so far apart that recall@10 was 1.000 from 4 probed lists on. I tried noise 1.0 with 100 centres (still 0.999 at 4 lists) and 1.5 with 300 centres (0.890 even at 32 lists), and kept 1.2 with 200 centres, where the curve rises gradually.
  - The estimate for re-embedding a billion vectors first printed "0.1 hours"; it now prints minutes, and says that rebuilding the index comes on top. The server count now says it is before replicas.
- **What the runs showed:**
  - **Size:** a billion 768-dimension vectors are 3.07 TB as float32, 768.0 GB as int8, 96.0 GB as 96-byte PQ codes; a graph index with 32 neighbours per node adds 256.0 GB of links.
  - **Compute:** brute force is 1.54 TFLOP per query; an IVF index with 65,536 lists probing 64 scans 976,563 vectors (0.098%).
  - **IVF recall (50,000 vectors):** probing 1 of 128 lists found 0.854 of the true 10 nearest, 8 lists 0.958 (9.5% scanned), 32 lists 0.994 (35.6%).
  - **Compression:** int8 kept recall 0.982. 8-byte PQ codes alone gave 0.287, re-ranking the best 100 by exact distance 0.837, the best 500 0.980; 16-byte codes gave 0.579 alone and 0.996 after re-ranking 100.
  - **Filters:** with 1% of items tagged, taking IVF's top 100 and then filtering left 1.1 results with recall 0.107; filtering inside the scan gave 10 results with recall 0.500; an exact search over the tagged items alone scanned only 488 vectors and gave 1.000.
  - **Timed (200,000 × 128):** a full scan ran 9.6–18.3 million vectors a second on 1 thread (47.8–91.7 queries a second) and 137.6–158.4 million on 8 (687.8–792.0 queries); IVF with 8 of 256 lists answered in p50 2.56–3.46 ms, p99 3.49–5.34 ms, finding the true nearest neighbour for 0.963 of queries; scanning 16-byte PQ codes ran 126.0–159.8 million codes a second on 1 thread.
- It builds on [Day 18](day-18-search-autocomplete.md) and [Day 48](day-48-full-text-search-engine.md) (keyword search, which hybrid search combines with this), [Day 55](day-55-recommendation-system.md) (recommendations, whose candidate retrieval this is), [Day 24](day-24-distributed-key-value-store.md) (sharding and replication) and [Day 49](day-49-distributed-cache.md); backend [Day 67](../backend/day-67-parallel-streams-and-fork-join.md) covers parallel scans.

---

## 1. The problem
> **In one line:** given a vector, return the k stored vectors closest to it, quickly, from a billion, while items are added, deleted and filtered.
>
> **Picture:** a library where every book has been placed in a huge room by its meaning, so that similar books stand near each other; you are dropped at a spot and must name the ten nearest books without walking the whole room.

An **embedding model** turns a piece of text, an image or a user's history into a vector of a few hundred numbers, trained so that similar things get nearby vectors. Search then becomes geometry: embed the query, find the nearest stored vectors, return their items. Exact search compares the query with every vector, which is too slow at scale, so real systems use **approximate nearest neighbour (ANN)** indexes that look at a small part of the data and accept missing a few true neighbours. How many they find is **recall**.

## 2. Key definitions
> **In one line:** the words of vector search.
>
> **Picture:** the labels on the library's map.

- **Embedding:** a fixed-length vector (here 768 or 64 or 128 numbers) that represents an item. **Dimension:** its length.
- **Distance / similarity:** squared Euclidean (L2) distance, inner product, or cosine similarity (inner product of normalised vectors). The programs use L2.
- **k-NN / ANN:** the exact k nearest neighbours, and an approximate search for them.
- **Recall@k:** the share of the true k nearest that the search returned.
- **IVF (inverted file index):** k-means splits the vectors into `nlist` clusters (lists); a query is compared with the cluster centres and scans only the `nprobe` nearest lists.
- **HNSW (hierarchical navigable small world):** a graph where each vector links to its near neighbours, in layers; a search walks greedily toward the query. Fast and accurate, memory-hungry, as I know it.
- **Scalar quantization (SQ):** each number stored in fewer bits (int8: one byte per dimension).
- **Product quantization (PQ):** the vector is cut into `M` sub-vectors, each replaced by the id of its nearest of 256 centroids (one byte), so a vector becomes `M` bytes. Distances are computed from a per-query table of sub-vector distances (**asymmetric distance computation**).
- **Re-ranking:** take more candidates than needed using the cheap compressed distances, then compute exact distances for those and keep the best k.
- **Pre-, in- and post-filtering:** apply a metadata condition (language, tenant, price) before the search, during the scan, or to the results.
- **Hybrid search:** combine vector similarity with keyword scores (BM25), for example by reciprocal rank fusion.

## 3. Step 1: requirements
> **In one line:** tens of milliseconds per query at high recall, filters that always return enough, and new items searchable within seconds.
>
> **Picture:** the librarian's promise on the door.

**Functional:**
- Upsert and delete vectors with an id and metadata (tenant, language, category, timestamps).
- Query: a vector, k, an optional filter, an optional recall/latency setting; return ids, scores and selected metadata.
- Several collections (indexes) with their own dimension, metric and embedding model version.
- Hybrid queries (vector + keyword) and "more like this item" by id.

**Non-functional (assumed):**
- 1 B vectors of 768 dimensions; 10 M new or changed a day; 20,000 queries a second at peak.
- p99 below 50 ms for the search itself (the query embedding and re-ranking model add their own time); recall@10 at least 0.95 against exact search.
- A new item is searchable within seconds; a delete takes effect at once (it must never be returned again, for example for legal removals).
- Tenants are isolated: a query never returns another tenant's vectors.

## 4. Step 2: estimates
> **In one line:** memory decides the design: raw vectors don't fit in RAM at this size, so either compress or keep them on SSD.
>
> **Picture:** the room is too big to light all at once.

```java
public class VecEstimates {                                                     // back-of-the-envelope numbers for a vector search service; every input is an assumption stated here
    static String gb(double bytes) { return bytes >= 1e12 ? String.format("%.2f TB", bytes / 1e12) : String.format("%.1f GB", bytes / 1e9); }
    public static void main(String[] a) {
        long n = 1_000_000_000L; int dim = 768; double peakQps = 20_000, newPerDay = 10_000_000;
        System.out.println("-- storage for " + String.format("%,d", n) + " vectors of " + dim + " dimensions --");
        double raw = (double) n * dim * 4; System.out.println("float32: " + dim * 4 + " bytes a vector -> " + gb(raw));
        System.out.println("float16: " + dim * 2 + " bytes -> " + gb(raw / 2) + "; int8: " + dim + " bytes -> " + gb(raw / 4));
        int pqBytes = 96; System.out.println("product quantization, 96 sub-vectors x 1 byte: " + pqBytes + " bytes -> " + gb((double) n * pqBytes) + " (" + dim * 4 / pqBytes + "x smaller than float32)");
        int m = 32; double graph = (double) n * m * 2 * 4; System.out.println("an HNSW-style graph with M = 32 (up to 64 links of 4 bytes on the bottom layer): " + gb(graph) + " of links on top of the vectors");
        double ram = 512e9; System.out.println("servers with 512 GB RAM for float32 vectors + graph: " + (int) Math.ceil((raw + graph) / (ram * 0.7)) + " (at 70% usable, before replicas); for PQ codes + graph: " + (int) Math.ceil(((double) n * pqBytes + graph) / (ram * 0.7)));
        System.out.println("-- compute per query --");
        double flops = (double) n * dim * 2; System.out.println("brute force: " + String.format("%.2f", flops / 1e12) + " TFLOP per query; at " + (int) peakQps + " queries/s, " + String.format("%,.0f", flops * peakQps / 1e15) + " PFLOP/s");
        int nlist = 65_536, nprobe = 64; double scanned = (double) n / nlist * nprobe;
        System.out.println("IVF with " + nlist + " lists, probing " + nprobe + ": " + String.format("%,.0f", scanned) + " vectors scanned per query (" + String.format("%.3f", 100.0 * nprobe / nlist) + "% of the data) plus " + nlist + " centroid distances");
        double adcOps = scanned * pqBytes; System.out.println("scanning them as PQ codes: " + String.format("%,.0f", adcOps) + " table look-ups per query; " + String.format("%.1f", adcOps * peakQps / 1e12) + " T look-ups/s at peak");
        System.out.println("-- ingestion and embedding --");
        System.out.println(String.format("%,.0f", newPerDay) + " new vectors a day = " + String.format("%.0f", newPerDay / 86_400) + " a second on average; " + gb(newPerDay * dim * 4) + " of float32 a day");
        double embedMs = 20; int batch = 64; System.out.println("query embedding at " + (int) embedMs + " ms per batch of " + batch + " on one accelerator: " + String.format("%.0f", peakQps / (batch * 1000 / embedMs)) + " accelerators for " + (int) peakQps + " queries/s (if batches fill)");
        System.out.println("re-embedding everything after a model change at 50,000 vectors/s per accelerator x 100 accelerators: " + String.format("%.0f", n / (50_000.0 * 100) / 60) + " minutes of compute, plus rebuilding every index");
    }
}
```

Real output (JDK 21):

```text
-- storage for 1,000,000,000 vectors of 768 dimensions --
float32: 3072 bytes a vector -> 3.07 TB
float16: 1536 bytes -> 1.54 TB; int8: 768 bytes -> 768.0 GB
product quantization, 96 sub-vectors x 1 byte: 96 bytes -> 96.0 GB (32x smaller than float32)
an HNSW-style graph with M = 32 (up to 64 links of 4 bytes on the bottom layer): 256.0 GB of links on top of the vectors
servers with 512 GB RAM for float32 vectors + graph: 10 (at 70% usable, before replicas); for PQ codes + graph: 1
-- compute per query --
brute force: 1.54 TFLOP per query; at 20000 queries/s, 31 PFLOP/s
IVF with 65536 lists, probing 64: 976,563 vectors scanned per query (0.098% of the data) plus 65536 centroid distances
scanning them as PQ codes: 93,750,000 table look-ups per query; 1.9 T look-ups/s at peak
-- ingestion and embedding --
10,000,000 new vectors a day = 116 a second on average; 30.7 GB of float32 a day
query embedding at 20 ms per batch of 64 on one accelerator: 6 accelerators for 20000 queries/s (if batches fill)
re-embedding everything after a model change at 50,000 vectors/s per accelerator x 100 accelerators: 3 minutes of compute, plus rebuilding every index
```

What it says:
- **Raw float32 vectors are 3.07 TB**; with a graph index on top, about 10 servers with 512 GB each just to hold one copy in RAM. PQ codes at 96 bytes bring the vectors to 96.0 GB, small enough that the graph's links (256.0 GB) cost more than the vectors.
- **Brute force is out:** 1.54 TFLOP per query, 31 PFLOP/s at peak. An index has to cut the work by a factor of about a thousand; IVF probing 64 of 65,536 lists scans 976,563 vectors, about 0.1%.
- **Ingestion is small** (116 vectors a second on average); the hard part of writes is keeping the index good as data changes, not the write rate.
- **Changing the embedding model re-embeds everything:** vectors from two models can't be compared, so a model change is a full rebuild of a new collection, then a switch (section 13).

## 5. Step 3: the API
> **In one line:** upserts and deletes by id, and a query with k, a filter and a recall knob.
>
> **Picture:** the library's request slip.

```text
PUT    /collections/{c}/vectors/{id}    { vector: [..768 floats..], metadata: { tenant, lang, category, updated_at } }
DELETE /collections/{c}/vectors/{id}
POST   /collections/{c}/query           { vector | text | like_id, k: 10, filter: { tenant: "t1", lang: "en" },
                                          nprobe | ef_search, rerank: 100, include: ["category"] }
       200 { results: [{ id, score, metadata }], recall_mode, took_ms }
POST   /collections                     { name, dim: 768, metric: "cosine", model: "embed-v3", index: "ivf_pq" | "hnsw" }
```

- The collection records the **model version**: the service refuses vectors of the wrong dimension, and a query must use the same model as the stored vectors.
- `nprobe` / `ef_search` and `rerank` are the recall-against-latency knobs; most callers leave them at the collection's defaults.

## 6. Step 4: the data model
> **In one line:** an index of compressed vectors in RAM, full vectors and metadata on SSD or in a store, and a log of changes.
>
> **Picture:** a map of the room on the librarian's desk, the books themselves on the shelves.

- **Index segment** (in RAM, per shard): IVF centroids and lists of (internal id, PQ code), or an HNSW graph; immutable once built.
- **Full vectors** (SSD, per shard): float32 or float16, read only to re-rank candidates.
- **Metadata** (a column store or a key-value store per shard): tenant, category, timestamps; plus **bitmap indexes** per common filter value, so a filter becomes a set of internal ids.
- **Write log** (append-only): upserts and deletes since the last segment build; new vectors go to a small **fresh segment** searched by brute force or a small graph, and deletes go to a **tombstone** bitmap checked on every result.
- **Id mapping:** external id → (shard, segment, internal id), so an upsert can tombstone the old version.

## 7. Step 5: the high-level design
> **In one line:** a stateless query layer fans out to shards; each shard searches its segments and returns its best k; writes go through a log into fresh segments that are merged later.
>
> **Picture:** many librarians, each with a section of the room; the head librarian asks them all and keeps the best ten answers.

```text
client ──► embedding service (query text → vector, batched on accelerators)
       ──► query router (stateless): pick collection, auth, tenant filter
                │ fan out to every shard (or to the tenant's shards)
                ▼
          shard replicas: [ big IVF-PQ / HNSW segments (RAM) + fresh segment + tombstones + metadata bitmaps ]
                │ local top-k (after filter and tombstones), re-rank from SSD full vectors
                ▼
          router merges shard top-k lists ──► optional cross-encoder re-ranker ──► results
writes ──► write log (Kafka) ──► shard writers: fresh segment + tombstones ──► background build/merge of segments
```

- **Sharding:** by vector id hash (every query visits every shard; balanced) or by tenant (a query visits only its tenant's shards; isolation, but uneven sizes). Each shard has replicas for read throughput and failover.
- **The merge is exact:** each shard returns its best k by its own scores, and the router keeps the best k overall, as in the scatter-gather of [Day 48](day-48-full-text-search-engine.md).

## 8. Deep dive: an inverted-file index and its recall
> **In one line:** cluster the vectors, search only the clusters nearest the query, and buy recall with more clusters probed.
>
> **Picture:** instead of walking the whole room, you walk to the few aisles whose signs are nearest your spot.

`IvfSim` makes 50,000 vectors of 64 dimensions around 200 random centres, plus 200 queries from the same distribution; it builds 128 lists with 8 rounds of k-means and compares each search with an exact one.

```java
import java.util.*;

public class IvfSim {                                                           // seeded synthetic data; exact search is the ground truth for recall
    static final int D = 64, N = 50_000, Q = 200, K = 10, CLUSTERS = 200, NLIST = 128;
    static float[][] data = new float[N][], queries = new float[Q][], cent; static int[] assign; static List<List<Integer>> lists = new ArrayList<>();
    static float d2(float[] x, float[] y) { float s = 0; for (int i = 0; i < D; i++) { float t = x[i] - y[i]; s += t * t; } return s; }
    static float[] point(Random r, float[][] centres) { float[] c = centres[r.nextInt(centres.length)], p = new float[D]; for (int i = 0; i < D; i++) p[i] = c[i] + (float) (r.nextGaussian() * 1.2); return p; }
    static int[] topK(int[] ids, int n, float[] q, int k, float[][] vs) {     // the k nearest of ids[0..n) by exact distance
        PriorityQueue<long[]> h = new PriorityQueue<>((x, y) -> Float.compare(Float.intBitsToFloat((int) y[0]), Float.intBitsToFloat((int) x[0])));
        for (int j = 0; j < n; j++) { float d = d2(q, vs[ids[j]]); if (h.size() < k) h.add(new long[]{Float.floatToIntBits(d), ids[j]}); else if (d < Float.intBitsToFloat((int) h.peek()[0])) { h.poll(); h.add(new long[]{Float.floatToIntBits(d), ids[j]}); } }
        int[] out = new int[h.size()]; for (int i = out.length - 1; i >= 0; i--) out[i] = (int) h.poll()[1]; return out;
    }
    static double recall(int[] got, int[] truth) { Set<Integer> t = new HashSet<>(); for (int x : truth) t.add(x); int hit = 0; for (int x : got) if (t.contains(x)) hit++; return truth.length == 0 ? 1 : hit / (double) truth.length; }
    static int[] probe(float[] q, int nprobe) { Integer[] o = new Integer[NLIST]; for (int i = 0; i < NLIST; i++) o[i] = i; final float[] dc = new float[NLIST]; for (int i = 0; i < NLIST; i++) dc[i] = d2(q, cent[i]); Arrays.sort(o, (x, y) -> Float.compare(dc[x], dc[y])); int[] p = new int[nprobe]; for (int i = 0; i < nprobe; i++) p[i] = o[i]; return p; }
    public static void main(String[] args) {
        Random r = new Random(66); float[][] centres = new float[CLUSTERS][D]; for (float[] c : centres) for (int i = 0; i < D; i++) c[i] = (float) r.nextGaussian();
        for (int i = 0; i < N; i++) data[i] = point(r, centres); for (int i = 0; i < Q; i++) queries[i] = point(r, centres);
        // k-means for the coarse quantizer: 8 rounds of Lloyd's algorithm, centroids started from random data points
        cent = new float[NLIST][]; for (int i = 0; i < NLIST; i++) cent[i] = data[r.nextInt(N)].clone(); assign = new int[N];
        for (int it = 0; it < 8; it++) {
            for (int i = 0; i < N; i++) { int b = 0; float bd = Float.MAX_VALUE; for (int c = 0; c < NLIST; c++) { float d = d2(data[i], cent[c]); if (d < bd) { bd = d; b = c; } } assign[i] = b; }
            double[][] sum = new double[NLIST][D]; int[] cnt = new int[NLIST];
            for (int i = 0; i < N; i++) { cnt[assign[i]]++; for (int j = 0; j < D; j++) sum[assign[i]][j] += data[i][j]; }
            for (int c = 0; c < NLIST; c++) if (cnt[c] > 0) for (int j = 0; j < D; j++) cent[c][j] = (float) (sum[c][j] / cnt[c]);
        }
        for (int c = 0; c < NLIST; c++) lists.add(new ArrayList<>()); for (int i = 0; i < N; i++) lists.get(assign[i]).add(i);
        int mn = N, mx = 0, empty = 0; for (List<Integer> l : lists) { mn = Math.min(mn, l.size()); mx = Math.max(mx, l.size()); if (l.isEmpty()) empty++; }
        System.out.println("-- data: " + N + " vectors, " + D + " dimensions, " + CLUSTERS + " natural clusters; " + Q + " queries; recall@" + K + " against exact search --");
        System.out.println("IVF with " + NLIST + " lists (k-means, 8 rounds): list sizes " + mn + " to " + mx + " (mean " + N / NLIST + "), empty lists " + empty);
        int[] all = new int[N]; for (int i = 0; i < N; i++) all[i] = i; int[][] truth = new int[Q][]; for (int q = 0; q < Q; q++) truth[q] = topK(all, N, queries[q], K, data);
        System.out.println(String.format("%-8s %-10s %-22s %s", "nprobe", "recall@10", "vectors scanned", "share of the data"));
        for (int np : new int[]{1, 2, 4, 8, 16, 32, 128}) {
            double rec = 0; long sc = 0;
            for (int q = 0; q < Q; q++) { int[] ids = new int[N]; int n = 0; for (int p : probe(queries[q], np)) for (int id : lists.get(p)) ids[n++] = id; sc += n; rec += recall(topK(ids, n, queries[q], K, data), truth[q]); }
            System.out.println(String.format("%-8d %-10.3f %-22s %.1f%%", np, rec / Q, String.format("%,.0f", sc / (double) Q), 100.0 * sc / Q / N));
        }
        System.out.println("-- filtered search: each vector has a tag with probability s; the query wants the 10 nearest WITH the tag --");
        System.out.println(String.format("%-6s %-38s %-38s %s", "s", "post-filter (IVF top-100, then filter)", "in-scan filter (IVF, nprobe 8)", "pre-filter (exact over tagged)"));
        for (double s : new double[]{0.5, 0.1, 0.01}) {
            Random tr = new Random(6600 + (int) (s * 1000)); boolean[] tag = new boolean[N]; int tagged = 0; for (int i = 0; i < N; i++) if (tag[i] = tr.nextDouble() < s) tagged++;
            int[] tids = new int[tagged]; int t = 0; for (int i = 0; i < N; i++) if (tag[i]) tids[t++] = i;
            double rPost = 0, rIn = 0, nPost = 0, nIn = 0; long scPre = 0;
            for (int q = 0; q < Q; q++) {
                int[] ft = topK(tids, tagged, queries[q], K, data); scPre += tagged;
                int[] ids = new int[N]; int n = 0; for (int p : probe(queries[q], 8)) for (int id : lists.get(p)) ids[n++] = id;
                int[] cand = topK(ids, n, queries[q], 100, data); List<Integer> post = new ArrayList<>(); for (int id : cand) if (tag[id] && post.size() < K) post.add(id);
                int[] fids = new int[n]; int m = 0; for (int j = 0; j < n; j++) if (tag[ids[j]]) fids[m++] = ids[j]; int[] in = topK(fids, m, queries[q], K, data);
                rPost += recall(post.stream().mapToInt(Integer::intValue).toArray(), ft); nPost += post.size(); rIn += recall(in, ft); nIn += in.length;
            }
            System.out.println(String.format("%-6s %-38s %-38s %s", (int) (s * 100) + "%", String.format("%.1f results, recall %.3f", nPost / Q, rPost / Q), String.format("%.1f results, recall %.3f", nIn / Q, rIn / Q), String.format("10 results, recall 1.000, %,d scanned", scPre / Q)));
        }
    }
}
```

Real output (JDK 21):

```text
-- data: 50000 vectors, 64 dimensions, 200 natural clusters; 200 queries; recall@10 against exact search --
IVF with 128 lists (k-means, 8 rounds): list sizes 4 to 997 (mean 390), empty lists 0
nprobe   recall@10  vectors scanned        share of the data
1        0.854      504                    1.0%
2        0.895      1,109                  2.2%
4        0.926      2,348                  4.7%
8        0.958      4,741                  9.5%
16       0.979      9,291                  18.6%
32       0.994      17,814                 35.6%
128      1.000      50,000                 100.0%
-- filtered search: each vector has a tag with probability s; the query wants the 10 nearest WITH the tag --
s      post-filter (IVF top-100, then filter) in-scan filter (IVF, nprobe 8)         pre-filter (exact over tagged)
50%    10.0 results, recall 0.945             10.0 results, recall 0.945             10 results, recall 1.000, 24,890 scanned
10%    8.8 results, recall 0.809              10.0 results, recall 0.869             10 results, recall 1.000, 4,969 scanned
1%     1.1 results, recall 0.107              10.0 results, recall 0.500             10 results, recall 1.000, 488 scanned
```

What it shows (first table):
- **One list already found 0.854 of the true neighbours** while scanning 1.0% of the data; the misses are neighbours that sit just across a cluster boundary.
- **Recall rises slowly after that:** 8 lists 0.958 (9.5% scanned), 32 lists 0.994 (35.6%). The last few per cent of recall are the most expensive, so the target recall should be a product decision, not "as high as possible".
- **List sizes ranged from 4 to 997** around a mean of 390. Uneven lists make latency uneven (a query near a big cluster scans more), which is why real systems use more lists than this and balance them, as I know it.
- At a billion vectors, the centroid comparison itself (65,536 centroids) is noticeable; it can use a small index of its own.

## 9. Deep dive: compressing the vectors, and re-ranking
> **In one line:** compressed vectors make the scan cheap and the index fit in RAM; a re-rank with exact distances buys back the accuracy.
>
> **Picture:** a sketch of each book's position is enough to shortlist a hundred candidates; you then walk to those hundred to measure exactly.

`PqSim` uses the same data and scans all 50,000 vectors in compressed form, so that only the compression's effect shows.

```java
import java.util.*;

public class PqSim {                                                            // the same seeded data as IvfSim; compressed vectors scored against exact search
    static final int D = 64, N = 50_000, Q = 200, K = 10, CLUSTERS = 200;
    static float d2(float[] x, float[] y, int from, int to) { float s = 0; for (int i = from; i < to; i++) { float t = x[i] - y[i]; s += t * t; } return s; }
    static float[] point(Random r, float[][] centres) { float[] c = centres[r.nextInt(centres.length)], p = new float[D]; for (int i = 0; i < D; i++) p[i] = c[i] + (float) (r.nextGaussian() * 1.2); return p; }
    static int[] topK(float[] score, int k) {                                   // indexes of the k smallest scores, nearest first
        PriorityQueue<Integer> h = new PriorityQueue<>((x, y) -> score[y] != score[x] ? Float.compare(score[y], score[x]) : Integer.compare(y, x));
        for (int i = 0; i < score.length; i++) { h.add(i); if (h.size() > k) h.poll(); }
        int[] o = new int[h.size()]; for (int i = o.length - 1; i >= 0; i--) o[i] = h.poll(); return o;
    }
    static double recall(int[] got, int[] truth) { Set<Integer> t = new HashSet<>(); for (int x : truth) t.add(x); int h = 0; for (int x : got) if (t.contains(x)) h++; return h / (double) truth.length; }
    public static void main(String[] args) {
        Random r = new Random(66); float[][] centres = new float[CLUSTERS][D]; for (float[] c : centres) for (int i = 0; i < D; i++) c[i] = (float) r.nextGaussian();
        float[][] data = new float[N][], qs = new float[Q][]; for (int i = 0; i < N; i++) data[i] = point(r, centres); for (int i = 0; i < Q; i++) qs[i] = point(r, centres);
        int[][] truth = new int[Q][]; float[][] exact = new float[Q][N];
        for (int q = 0; q < Q; q++) { for (int i = 0; i < N; i++) exact[q][i] = d2(qs[q], data[i], 0, D); truth[q] = topK(exact[q], K); }
        System.out.println("-- " + N + " vectors, " + D + " dimensions (" + D * 4 + " bytes as float32); recall@" + K + " of a full scan over compressed vectors, against exact search --");
        // scalar quantization: each dimension to one byte between its min and max
        float[] lo = new float[D], hi = new float[D]; Arrays.fill(lo, Float.MAX_VALUE); Arrays.fill(hi, -Float.MAX_VALUE);
        for (float[] v : data) for (int i = 0; i < D; i++) { lo[i] = Math.min(lo[i], v[i]); hi[i] = Math.max(hi[i], v[i]); }
        float[][] sq = new float[N][D]; for (int n = 0; n < N; n++) for (int i = 0; i < D; i++) { int b = Math.round((data[n][i] - lo[i]) / (hi[i] - lo[i]) * 255); sq[n][i] = lo[i] + b * (hi[i] - lo[i]) / 255; }
        double rs = 0; for (int q = 0; q < Q; q++) { float[] sc = new float[N]; for (int i = 0; i < N; i++) sc[i] = d2(qs[q], sq[i], 0, D); rs += recall(topK(sc, K), truth[q]); }
        System.out.println(String.format("int8 scalar quantization (%d bytes, %dx smaller): recall %.3f", D, 4, rs / Q));
        for (int M : new int[]{8, 16}) {
            int sub = D / M, C = 256; float[][][] cb = new float[M][C][]; byte[][] code = new byte[N][M];
            for (int m = 0; m < M; m++) {                                       // k-means per sub-space on a sample of 10,000, 8 rounds
                final int from = m * sub, to = from + sub; Random kr = new Random(660 + m); int[] sample = new int[10_000]; for (int i = 0; i < sample.length; i++) sample[i] = kr.nextInt(N);
                for (int c = 0; c < C; c++) cb[m][c] = data[sample[kr.nextInt(sample.length)]].clone();
                for (int it = 0; it < 8; it++) {
                    double[][] sum = new double[C][D]; int[] cnt = new int[C];
                    for (int id : sample) { int b = 0; float bd = Float.MAX_VALUE; for (int c = 0; c < C; c++) { float d = d2(data[id], cb[m][c], from, to); if (d < bd) { bd = d; b = c; } } cnt[b]++; for (int j = from; j < to; j++) sum[b][j] += data[id][j]; }
                    for (int c = 0; c < C; c++) if (cnt[c] > 0) for (int j = from; j < to; j++) cb[m][c][j] = (float) (sum[c][j] / cnt[c]);
                }
                for (int n = 0; n < N; n++) { int b = 0; float bd = Float.MAX_VALUE; for (int c = 0; c < C; c++) { float d = d2(data[n], cb[m][c], from, to); if (d < bd) { bd = d; b = c; } } code[n][m] = (byte) b; }
            }
            int[] reranks = {10, 20, 50, 100, 200, 500}; double[] rr = new double[reranks.length];
            for (int q = 0; q < Q; q++) {
                float[][] table = new float[M][C]; for (int m = 0; m < M; m++) for (int c = 0; c < C; c++) table[m][c] = d2(qs[q], cb[m][c], m * sub, m * sub + sub);   // distance tables: one per query
                float[] sc = new float[N]; for (int n = 0; n < N; n++) { float s = 0; for (int m = 0; m < M; m++) s += table[m][code[n][m] & 0xFF]; sc[n] = s; }
                for (int k = 0; k < reranks.length; k++) {                     // keep the best R by code, then re-rank them by exact distance
                    int[] cand = topK(sc, reranks[k]); float[] ex = new float[cand.length]; for (int j = 0; j < cand.length; j++) ex[j] = exact[q][cand[j]];
                    int[] best = topK(ex, K); int[] ids = new int[best.length]; for (int j = 0; j < best.length; j++) ids[j] = cand[best[j]]; rr[k] += recall(ids, truth[q]);
                }
            }
            StringBuilder sb = new StringBuilder(String.format("PQ with %d sub-vectors x 256 centroids (%d bytes, %dx smaller):", M, M, D * 4 / M));
            for (int k = 0; k < reranks.length; k++) sb.append(String.format(" %s %.3f", k == 0 ? "codes only" : "re-rank " + reranks[k] + ":", rr[k] / Q).replace("codes only", "codes only:"));
            System.out.println(sb);
        }
    }
}
```

Real output (JDK 21):

```text
-- 50000 vectors, 64 dimensions (256 bytes as float32); recall@10 of a full scan over compressed vectors, against exact search --
int8 scalar quantization (64 bytes, 4x smaller): recall 0.982
PQ with 8 sub-vectors x 256 centroids (8 bytes, 32x smaller): codes only: 0.287 re-rank 20: 0.434 re-rank 50: 0.676 re-rank 100: 0.837 re-rank 200: 0.924 re-rank 500: 0.980
PQ with 16 sub-vectors x 256 centroids (16 bytes, 16x smaller): codes only: 0.579 re-rank 20: 0.796 re-rank 50: 0.964 re-rank 100: 0.996 re-rank 200: 1.000 re-rank 500: 1.000
```

What it shows:
- **int8 scalar quantization lost almost nothing** (recall 0.982) for 4× less memory.
- **8-byte PQ codes (32× smaller) found only 0.287 of the true 10 alone**: the compressed distances rank close candidates wrongly. Re-ranking fixes it: the best 100 by code, re-ranked exactly, gave 0.837; the best 500 gave 0.980.
- **16 bytes per vector (16× smaller) is a much better point here:** 0.579 alone, 0.964 after re-ranking 50 and 0.996 after 100. The general rule: more bytes per code means fewer candidates to re-rank.
- Re-ranking needs the full vectors, which live on SSD: 100 candidates × 3 KB (768 float32) is about 300 KB of reads per query, which local NVMe can serve in well under a millisecond, as I know it. That is the usual IVF-PQ + re-rank design (FAISS's `IndexIVFPQ` with a refine step, as I know it).

## 10. Deep dive: filters
> **In one line:** filtering after the search throws away most results when the filter is selective; filter inside the search, or search only the matching items.
>
> **Picture:** if only 1% of the books are in French, finding the ten nearest books and then keeping the French ones leaves you with almost none.

The second table of `IvfSim` tags each vector with probability s and asks for the 10 nearest tagged ones.

- **Post-filtering** (IVF top 100, then filter) works at 50%, but at 1% it returned **1.1 results** on average instead of 10, with recall 0.107.
- **In-scan filtering** (skip untagged vectors while scanning 8 lists) always returned 10, but at 1% its recall was 0.500: the 8 lists nearest the query hold too few tagged vectors, so the right ones are elsewhere.
- **Pre-filtering** (an exact search over the tagged vectors only) was perfect and, at 1%, scanned only 488 vectors: when the filter is selective, the filtered set is small enough to search exactly.
- **So the planner chooses by selectivity:** estimate how many items match (from the bitmap's size); below a threshold, search them exactly; above it, filter inside the index and probe more lists (or raise `ef_search`) as the filter gets tighter. Graph indexes have the same problem in a worse form, since a filtered walk can get stuck in regions with no matching nodes, as I know it.
- **Tenants** are the most common filter: give large tenants their own index (or shard), and search small ones exactly.

## 11. Deep dive: the scan inside one server (timed)
> **In one line:** a brute-force scan is memory-bound and parallelises; an index wins by scanning less, not by scanning faster.
>
> **Picture:** many people reading the whole room at once against one person reading a few aisles.

```java
import java.util.*;
import java.util.concurrent.*;

public class VecBench {                                                         // timed: a full scan, a parallel full scan, an IVF probe and a PQ code scan; each case runs twice, the second is printed
    static final int D = 128, N = 200_000, NLIST = 256, NPROBE = 8, M = 16, Q = 400;
    static float[] data = new float[N * D];
    static float d2(float[] q, int id) { float s = 0; int o = id * D; for (int i = 0; i < D; i++) { float t = q[i] - data[o + i]; s += t * t; } return s; }
    static int nearest(float[] q, int[] ids, int n) { int b = -1; float bd = Float.MAX_VALUE; for (int j = 0; j < n; j++) { float d = d2(q, ids[j]); if (d < bd) { bd = d; b = ids[j]; } } return b; }
    static int scanAll(float[] q) { int b = -1; float bd = Float.MAX_VALUE; for (int i = 0; i < N; i++) { float d = d2(q, i); if (d < bd) { bd = d; b = i; } } return b; }
    public static void main(String[] a) throws Exception {
        Random r = new Random(6606); float[][] centres = new float[400][D]; for (float[] c : centres) for (int i = 0; i < D; i++) c[i] = (float) r.nextGaussian();
        for (int n = 0; n < N; n++) { float[] c = centres[r.nextInt(400)]; for (int i = 0; i < D; i++) data[n * D + i] = c[i] + (float) (r.nextGaussian() * 1.2); }
        float[][] qs = new float[Q][D]; for (float[] q : qs) { float[] c = centres[r.nextInt(400)]; for (int i = 0; i < D; i++) q[i] = c[i] + (float) (r.nextGaussian() * 1.2); }
        // coarse quantizer: centroids from 4 rounds of k-means on a 20,000-vector sample (enough for timing; recall is IvfSim's job)
        float[][] cent = new float[NLIST][D]; int[] sample = new int[20_000]; for (int i = 0; i < sample.length; i++) sample[i] = r.nextInt(N);
        for (int c = 0; c < NLIST; c++) System.arraycopy(data, sample[c * 7] * D, cent[c], 0, D);
        for (int it = 0; it < 4; it++) { double[][] sum = new double[NLIST][D]; int[] cnt = new int[NLIST];
            for (int id : sample) { int b = 0; float bd = Float.MAX_VALUE; for (int c = 0; c < NLIST; c++) { float s = 0; for (int i = 0; i < D; i++) { float t = cent[c][i] - data[id * D + i]; s += t * t; } if (s < bd) { bd = s; b = c; } } cnt[b]++; for (int i = 0; i < D; i++) sum[b][i] += data[id * D + i]; }
            for (int c = 0; c < NLIST; c++) if (cnt[c] > 0) for (int i = 0; i < D; i++) cent[c][i] = (float) (sum[c][i] / cnt[c]); }
        List<List<Integer>> lists = new ArrayList<>(); for (int c = 0; c < NLIST; c++) lists.add(new ArrayList<>());
        for (int n = 0; n < N; n++) { int b = 0; float bd = Float.MAX_VALUE; for (int c = 0; c < NLIST; c++) { float s = 0; for (int i = 0; i < D; i++) { float t = cent[c][i] - data[n * D + i]; s += t * t; } if (s < bd) { bd = s; b = c; } } lists.get(b).add(n); }
        int[][] arr = new int[NLIST][]; for (int c = 0; c < NLIST; c++) arr[c] = lists.get(c).stream().mapToInt(Integer::intValue).toArray();
        byte[] codes = new byte[N * M]; for (int i = 0; i < codes.length; i++) codes[i] = (byte) r.nextInt(256);   // random codes: only the scan speed is measured here
        int[] truth = new int[Q]; for (int q = 0; q < Q; q++) truth[q] = scanAll(qs[q]);
        double fullQps = 0, parQps = 0, p50 = 0, p99 = 0, ivfHit = 0, pqRate = 0; double scannedAvg = 0;
        for (int rep = 0; rep < 2; rep++) {
            long t0 = System.nanoTime(); for (int q = 0; q < 50; q++) if (scanAll(qs[q]) != truth[q]) throw new AssertionError(); fullQps = 50 / ((System.nanoTime() - t0) / 1e9);
            ExecutorService pool = Executors.newFixedThreadPool(8); List<Future<Integer>> fs = new ArrayList<>(); t0 = System.nanoTime();
            for (int q = 0; q < 200; q++) { final int qq = q; fs.add(pool.submit(() -> scanAll(qs[qq]))); }
            for (int q = 0; q < 200; q++) if (fs.get(q).get() != truth[q]) throw new AssertionError(); parQps = 200 / ((System.nanoTime() - t0) / 1e9); pool.shutdown();
            long[] lat = new long[Q]; int hit = 0; long sc = 0;
            for (int q = 0; q < Q; q++) {
                long s = System.nanoTime(); float[] dc = new float[NLIST]; Integer[] o = new Integer[NLIST];
                for (int c = 0; c < NLIST; c++) { float x = 0; for (int i = 0; i < D; i++) { float t = cent[c][i] - qs[q][i]; x += t * t; } dc[c] = x; o[c] = c; }
                Arrays.sort(o, (x, y) -> Float.compare(dc[x], dc[y])); int[] ids = new int[N]; int n = 0; for (int p = 0; p < NPROBE; p++) for (int id : arr[o[p]]) ids[n++] = id;
                int got = nearest(qs[q], ids, n); lat[q] = System.nanoTime() - s; if (got == truth[q]) hit++; sc += n;
            }
            Arrays.sort(lat); p50 = lat[Q / 2] / 1e6; p99 = lat[(int) (Q * 0.99)] / 1e6; ivfHit = hit / (double) Q; scannedAvg = sc / (double) Q;
            float[] table = new float[M * 256]; for (int i = 0; i < table.length; i++) table[i] = r.nextFloat(); t0 = System.nanoTime(); float best = Float.MAX_VALUE; int bi = -1;
            for (int k = 0; k < 20; k++) for (int n = 0; n < N; n++) { float s = 0; int o = n * M; for (int m = 0; m < M; m++) s += table[m * 256 + (codes[o + m] & 0xFF)]; if (s < best) { best = s; bi = n; } }
            if (bi < 0) throw new AssertionError(); pqRate = 20.0 * N / ((System.nanoTime() - t0) / 1e9);
        }
        System.out.println(N + " vectors x " + D + " dimensions (float32, " + N * D * 4 / 1_000_000 + " MB); " + Runtime.getRuntime().availableProcessors() + " CPUs");
        System.out.println(String.format("full scan, 1 thread             | %8.1f queries/s | %6.1f M vectors/s", fullQps, fullQps * N / 1e6));
        System.out.println(String.format("full scan, 8 threads            | %8.1f queries/s | %6.1f M vectors/s", parQps, parQps * N / 1e6));
        System.out.println(String.format("IVF %d lists, nprobe %d, 1 thread | p50 %.3f ms, p99 %.3f ms | %,.0f vectors scanned | top-1 found %.3f", NLIST, NPROBE, p50, p99, scannedAvg, ivfHit));
        System.out.println(String.format("PQ code scan (%d bytes), 1 thread | %6.1f M codes/s", M, pqRate / 1e6));
        System.out.println("every full-scan answer matched the single-threaded exact answer");
    }
}
```

Real output (JDK 21):

```text
200000 vectors x 128 dimensions (float32, 102 MB); 8 CPUs
full scan, 1 thread             |     47.8 queries/s |    9.6 M vectors/s
full scan, 8 threads            |    712.4 queries/s |  142.5 M vectors/s
IVF 256 lists, nprobe 8, 1 thread | p50 3.139 ms, p99 4.174 ms | 14,396 vectors scanned | top-1 found 0.963
PQ code scan (16 bytes), 1 thread |  150.5 M codes/s
every full-scan answer matched the single-threaded exact answer
```

| Measure (ranges over 7 runs) | Result |
|---|---|
| full scan, 1 thread | 47.8–91.7 queries/s (9.6–18.3 M vectors/s) |
| full scan, 8 threads | 687.8–792.0 queries/s (137.6–158.4 M vectors/s) |
| 8 threads against 1 | 7.9–14.9× |
| IVF, 8 of 256 lists, 1 thread | p50 2.56–3.46 ms, p99 3.49–5.34 ms; 14,396 vectors scanned; true nearest found for 0.963 of queries |
| PQ code scan, 16 bytes, 1 thread | 126.0–159.8 M codes/s |

- **A full scan of 200,000 × 128 floats took 10.9–20.9 ms per query on one thread**; IVF probing 8 lists scanned 7.2% of the vectors and answered at least 3 times faster at the median, and found the true nearest neighbour 96.3% of the time.
- **8 threads gave 7.9–14.9 times the queries a second of 1 thread.** A ratio above 8 doesn't mean 8 threads beat 8 cores: the 1-thread figure is timed over only 50 queries and halved in some runs (47.8–91.7 queries a second), while the 8-thread one stayed within 687.8–792.0. Brute force parallelises well across queries, and it is the right choice for small collections (a small tenant, the fresh segment, a pre-filtered set).
- **Scanning 16-byte codes was faster than scanning 512-byte float vectors** (126.0–159.8 against 9.6–18.3 million a second on 1 thread), as well as 32× smaller. My code scan used random codes and a random table; it measures speed, not recall.
- The single-thread full-scan figure varied the most between runs; this box's CPUs are shared, so read it as a range, as the table gives it.

## 12. Consistency: what must be exact
> **In one line:** deletes and tenant isolation are exact; recall is approximate by design; new writes are visible within seconds.
>
> **Picture:** a removed book must never be handed out, even if the map still shows it.

- **Exact:** a deleted or replaced vector is never returned (the tombstone bitmap is checked on every candidate, before the shard returns it); a tenant filter is always applied, ideally by separate indexes, never by post-filtering the final top k.
- **Approximate:** which neighbours are found; tuned by `nprobe`/`ef_search` and re-ranking, and monitored by sampling queries against an exact search offline.
- **Eventual:** a new vector is searchable once its shard has applied the log (the fresh segment), typically seconds; replicas may differ for that long.

## 13. Failures and changes
> **In one line:** a slow shard, a model change, index drift and memory pressure, each with a plan.
>
> **Picture:** the librarians' emergency card.

- **A slow or dead shard:** query a replica; with a deadline, return partial results flagged as such rather than waiting, the same trade as an ad exchange's timeout ([Day 65](day-65-real-time-bidding-ad-exchange.md)).
- **A new embedding model:** build a new collection in the background (re-embed everything; 3 minutes of compute in the estimate, plus rebuilding every index), double-write new items to both, compare quality on real queries, then switch the alias; never mix vectors of two models in one index.
- **Index drift:** k-means centroids trained on last year's data fit this year's worse, and lists become uneven; rebuild segments periodically and merge fresh segments into them.
- **Memory pressure:** move full vectors to SSD and keep compressed codes in RAM; or fewer replicas of cold collections.
- **Hot queries:** cache results for repeated query vectors or texts (an exact-match cache keyed by the query text and filter), with a short TTL because new items change answers.

## 14. Java built-ins used today, explained
> **In one line:** arrays of floats, a heap for the top k, and a thread pool for the parallel scan.
>
> **Picture:** the librarian's measuring tape and shortlist.

- `float[]` laid out flat (`data[id * D + i]`): one contiguous block, so the scan streams through memory; an array of arrays adds a pointer per vector.
- `PriorityQueue` as a bounded **max-heap** of the k best so far: O(n log k) for a top-k.
- `Random(seed).nextGaussian()`: the seeded clusters and queries.
- `Executors.newFixedThreadPool(8)` and `Future.get()`: one query per task for the parallel scan.
- `Arrays.sort` with a comparator over centroid distances: choosing the `nprobe` nearest lists. A partial selection would do; with 256 lists it doesn't matter.
- `byte` codes read as `codes[i] & 0xFF`: Java's `byte` is signed, and a PQ code is 0–255.

## 15. Common mistakes
> **In one line:** the usual ways a vector search is slow, wrong or empty.
>
> **Picture:** the librarians' list of lessons learned.

1. Brute force at scale: 1.54 TFLOP per query at a billion vectors.
2. Keeping a billion float32 vectors in RAM when compressed codes and an SSD re-rank would do.
3. PQ without re-ranking: recall 0.287 for 8-byte codes here.
4. Post-filtering a selective filter: 1.1 results out of 10 at 1%.
5. Tenant isolation by post-filtering the final results.
6. Mixing vectors from two embedding models (or two versions) in one index.
7. Choosing `nprobe` once and never measuring recall again as the data changes.
8. Deleting by rebuilding: deletes need tombstones that every search checks.
9. Normalising vectors for cosine on one path but not the other.
10. Forgetting that the query also needs an embedding: the model's latency and capacity are part of the budget.
11. Uneven IVF lists from too few k-means rounds or a stale training sample.
12. Reporting recall on the training queries or on vectors that are in the index.

## 16. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the librarians' walk around the room before opening.

- Dimension, metric, normalisation and model version per collection.
- Index type and parameters, and the measured recall/latency curve that chose them.
- Memory: codes in RAM, full vectors on SSD, replicas.
- Re-ranking depth and its SSD reads.
- Filter planner: selectivity estimate, exact search below a threshold.
- Tenants: separate indexes for big tenants; isolation tested.
- Writes: log, fresh segment, tombstones, merges; time until searchable.
- Model change: new collection, double-writing, comparison, alias switch.
- Monitoring: sampled recall against exact search, p99 per shard, list or graph balance.
- Hybrid search and the final re-ranker, if the product needs them.

## 17. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards from the librarian's pocket.

1. **How much memory do a billion 768-dimension embeddings need?** 3.07 TB as float32, 768.0 GB as int8, 96.0 GB as 96-byte PQ codes; plus the index (256.0 GB of links for a 32-neighbour graph).
2. **Why not brute force?** 1.54 TFLOP per query at that size; fine for small sets (a full scan of 200,000 vectors took 10.9–20.9 ms on one thread here), hopeless for a billion.
3. **How does IVF work, and what is `nprobe`?** k-means lists; scan only the lists nearest the query; more lists probed, more recall: 0.854 with 1, 0.958 with 8, 0.994 with 32 here.
4. **IVF or HNSW?** HNSW usually gives better recall per millisecond but needs the vectors and links in RAM and is costly to update and delete from; IVF-PQ is compact and fits a billion vectors on few servers, as I know it.
5. **What is product quantization?** Cut the vector into sub-vectors and store the nearest of 256 centroids for each, one byte each; distances come from a per-query table. 8 bytes per vector here.
6. **Why re-rank?** Compressed distances blur close neighbours: 8-byte codes found 0.287 alone, 0.980 after re-ranking 500 exactly.
7. **Why does a filtered search return too few results?** It filters after the search; at 1% selectivity 100 candidates held 1.1 matches. Filter in the scan, or search the matching set exactly when it is small.
8. **How do you shard?** By id hash for balance (every query visits every shard), or by tenant for isolation; each shard returns its top k and the router merges.
9. **How do new items become searchable quickly?** A write log feeds a small fresh segment, searched by brute force, merged into the big index later.
10. **How do you delete?** Tombstones checked for every candidate; physical removal at the next merge.
11. **What happens when the embedding model changes?** Re-embed everything into a new collection, double-write, compare, switch an alias; vectors of two models aren't comparable.
12. **How do you know recall in production?** Sample live queries and run them exactly offline; track recall@k next to latency.

## 18. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the librarians' incident book.

1. **Search results for one small customer are often empty.** Their tenant filter is applied after the search; their items are a tiny share of the index. Pre-filter (exact search over their items) or give them their own index.
2. **Recall dropped over six months with no code change.** The data drifted away from the k-means centroids, and lists became uneven; rebuild the index on recent data.
3. **Memory ran out after a growth spurt.** Full float32 vectors in RAM; move them to SSD for re-ranking and keep PQ or int8 codes in RAM.
4. **After a model upgrade, results look random.** New query vectors are compared with old item vectors; re-embed the items into a new collection before switching.
5. **p99 latency is high but p50 is fine.** Uneven IVF lists or one slow shard; balance lists, hedge requests to a second replica, and set a deadline.
6. **A removed item keeps appearing in results.** The delete reached the store but not the index; check tombstones on every candidate, and test it.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the librarian's homework and pocket card.

- **Practice:** [Day 66 practice problems](day-66-practice-problems.md): estimates (A1–A3), design answers (hybrid search, a RAG retrieval layer with permissions, re-embedding without downtime: B1–B3), and six coding tasks checked against Python (exact top-k with ties, recall@k, choosing IVF lists to probe, a PQ distance table, a selectivity-based filter planner, and merging shard top-k lists with tombstones: C1–C6).
- **Quick revision:**
  - Bytes per vector × count decides the design; compress to fit RAM.
  - IVF: lists by k-means, `nprobe` buys recall.
  - PQ: M bytes a vector; re-rank with full vectors from SSD.
  - Filters: exact search for selective filters, in-index filtering otherwise; never post-filter tenants.
  - Shards return top k; the router merges.
  - Fresh segment + tombstones for writes and deletes.
  - New model, new collection.
