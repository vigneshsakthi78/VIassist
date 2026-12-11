# System Design Day 48: A Full-Text Search Engine (search over billions of posts: an inverted index built over 200,000 synthetic documents where gaps plus varints cut the postings 2.9×, four ways to AND two posting lists timed, BM25 against raw counts and TF-IDF on a keyword-stuffed page, the slowest of N shards setting the latency, and segment merging measured for an hour of updates)

**Goal:**
- Design the search box of a large site: index billions of posts, answer keyword queries in tens of milliseconds, rank the results well, and show new posts within seconds.
- Know the four choices that matter: **how the index is laid out** (terms → sorted posting lists, compressed), **how a query is answered** (intersect the lists, then rank only the matches), **how it is split across machines** (by document or by term), and **how new documents get in** (small immutable segments, merged in the background).
- Ready for: "Design Twitter search", "Design the search for an e-commerce site", "How does Elasticsearch work inside?", "How do you rank results?", "Why are search p99s so high?", "How do new documents show up so fast?".

**How this was verified, honestly:**
- All six programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The corpus, the queries and the shard latencies are synthetic, with assumed numbers. No Lucene, Elasticsearch or database was run; what I say about them is "as I know it" and marked so.
- Five programs print the same output every run (seeded): `SearchEstimates`, `InvertedIndex`, `Bm25Rank`, `ShardFanout` and `SegmentMerge`. Each gave the same md5 on 3 runs. Those 3 runs overlapped some of the timing runs below, which doesn't change seeded output.
- `IntersectTimed` is timed; its ranges come from 7 runs (6 before the build plus the one pasted). Some of those runs overlapped the md5 checks.
- **Three things a run showed me:**
  - **The best way to AND two lists depends on their sizes.** With a 1,000-id list against a 2,000,000-id list, binary search (0.103–0.116 ms) and galloping (0.108–0.134 ms) beat a plain merge (0.376–0.422 ms). With 100,000 or 2,000,000 ids, the merge won (1.544–1.670 and 16.653–17.663 ms), and binary search was the slowest (98.520–100.015 ms at equal sizes). A bitmap beat all three every time, but only because this list covers 20% of the id range.
  - **Raw term counts reward keyword stuffing; BM25 doesn't.** A page that says "java" 30 times came first by raw count (30.00) and by TF-IDF (12.16). BM25 put it third (0.90), behind two short pages that contain both query words.
  - **The slowest shard sets the latency.** With a 1% chance of a 100–300 ms pause per shard call, the share of queries that hit one was 21.4% with 24 shards and 63.6% with 100, matching 1 − 0.99^N. Asking a second replica after 30 ms brought the 24-shard p99 from 301.2 ms to 46.6 ms.
- Builds on system design [Day 18](day-18-search-autocomplete.md) (autocomplete), [Day 3](day-03-caching.md) (caching), [Day 4](day-04-databases-at-scale.md) (sharding), [Day 24](day-24-distributed-key-value-store.md) (LSM-style storage); backend [Day 51](../backend/day-51-collections-and-streams.md) (collections behind the programs).

---

## 1. The problem
> **In one line:** given a few words, find the matching documents among billions and show the best ten in well under a second.
>
> **Picture:** the index at the back of a textbook. You don't read every page looking for "recursion"; you look it up and get the page numbers 41, 97, 212. A search engine is that index for billions of pages, with a second step that decides which pages to show first.

- **Documents:** posts, products or pages, each with text fields (title, body) and filter fields (date, author, language, price).
- **Queries:** a few words, sometimes in quotes (a phrase), with filters ("from last week") and a sort (relevance or newest).
- **Results:** the top 10–20 documents with a snippet, then the next page on demand.

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the labels in a library's card catalogue.

| Term | Meaning |
|---|---|
| Token / term | a word after analysis (lower-cased, maybe stemmed); the unit the index stores |
| Analyzer | the steps that turn text into terms: split, lower-case, remove accents, stem, maybe drop stop words |
| Inverted index | a map from each term to the documents that contain it |
| Posting / posting list | one (term, document) entry; the sorted list of document ids for one term |
| Document frequency (df) | how many documents contain the term |
| Term frequency (tf) | how many times the term appears in one document |
| Positions | where in the document each occurrence is; needed for phrase queries |
| Gap (delta) encoding | storing differences between sorted ids instead of the ids themselves |
| Varint | a variable-length integer: small numbers take 1 byte, larger ones more |
| BM25 | the standard ranking formula: term frequency with saturation, rarity (idf), and length normalisation |
| Segment | an immutable mini-index; new documents go into new segments that are merged later |
| Refresh | making recently added documents searchable by opening a new segment |
| Doc-partitioned / term-partitioned | sharding by document (each shard has a full index of its docs) / by term (each shard owns some terms' lists) |
| Scatter-gather | sending a query to all shards and merging their top-k |
| Hedged request | sending a second copy of a slow request to another replica and taking the first answer |

## 3. Step 1: requirements
> **In one line:** agree the scale, the freshness and the query types before drawing boxes.
>
> **Picture:** the brief for building the library: how many books, how fast new ones reach the shelves, how readers ask.

**Functional:**
- Keyword search over title and body, with AND semantics by default, and phrases in quotes.
- Filters (time range, language, author) and two sorts: relevance and newest.
- New and edited posts searchable within a few seconds; deleted posts gone at once.
- Pagination for the first few pages.

**Non-functional:**
- 2 billion documents, 50 million new or edited a day, 300 million daily users (assumed, see estimates).
- p99 latency under about 200 ms for the search call; p50 much lower.
- Highly available: a lost shard copy must not fail queries.
- Freshness of seconds is fine; exactness of the hit count is not needed ("about 1,200,000 results").

**Out of scope here:** query autocomplete ([Day 18](day-18-search-autocomplete.md)), learning-to-rank models and personalisation (mentioned in section 13), and web crawling ([Day 23](day-23-web-crawler.md)).

## 4. Step 2: estimates
> **In one line:** the index is about a terabyte before replicas, and every query touches every shard.
>
> **Picture:** sizing the card catalogue before ordering the cabinets.

All inputs are assumptions written in the program: 2 B documents, 300 words each (150 different), 1.5 bytes per compressed posting and 1.2 per position, 300 M daily users with 5 searches each, and a peak of 3× the average.

```java
public class SearchEstimates {                                                      // back-of-envelope numbers for a full-text search service (all inputs are assumptions)
    public static void main(String[] a) {
        long docs = 2_000_000_000L; int tokensPerDoc = 300, distinctPerDoc = 150;       // assumed: 2 B posts, 300 words each, 150 different words
        long postings = docs * distinctPerDoc;                                          // one posting per (term, doc)
        double bytesPerPostingDocOnly = 1.5, bytesPerPosition = 1.2;                    // compressed doc-id gaps and position gaps (assumed, typical order)
        double docIdBytes = postings * bytesPerPostingDocOnly, posBytes = docs * (double) tokensPerDoc * bytesPerPosition;
        double rawDocBytes = docs * 2_000.0;                                            // 2 KB of stored source per doc
        System.out.printf("postings: %,d (%.0f billion)%n", postings, postings / 1e9);
        System.out.printf("doc-id lists: %.0f GB; positions: %.0f GB; stored source: %.0f TB%n", docIdBytes / 1e9, posBytes / 1e9, rawDocBytes / 1e12);
        double indexBytes = docIdBytes + posBytes; int shardGb = 50;
        long shards = (long) Math.ceil(indexBytes / 1e9 / shardGb);
        System.out.printf("index (ids + positions): %.0f GB -> %d shards of %d GB, x3 replicas = %d shard copies%n", indexBytes / 1e9, shards, shardGb, shards * 3);
        long dau = 300_000_000L; int searchesPerUser = 5; double peak = 3;
        double qps = dau * searchesPerUser / 86_400.0, peakQps = qps * peak;
        System.out.printf("queries: %,.0f per second average, %,.0f at peak%n", qps, peakQps);
        System.out.printf("doc-partitioned: every query hits all %d shards -> %,.0f shard requests per second at peak%n", shards, peakQps * shards);
        int qpsPerCopy = 500;                                                           // assumed per shard copy for a 2-term query
        System.out.printf("at %d queries/s per shard copy, each shard needs %.0f copies at peak (vs 3 for safety)%n", qpsPerCopy, Math.ceil(peakQps / qpsPerCopy));
        double newDocsPerSec = 50_000_000 / 86_400.0;                                   // assumed 50 M new or edited posts a day
        System.out.printf("indexing: %,.0f docs per second, %,.0f new postings per second%n", newDocsPerSec, newDocsPerSec * distinctPerDoc);
    }
}
```

Real output (JDK 21):

```text
postings: 300,000,000,000 (300 billion)
doc-id lists: 450 GB; positions: 720 GB; stored source: 4 TB
index (ids + positions): 1170 GB -> 24 shards of 50 GB, x3 replicas = 72 shard copies
queries: 17,361 per second average, 52,083 at peak
doc-partitioned: every query hits all 24 shards -> 1,250,000 shard requests per second at peak
at 500 queries/s per shard copy, each shard needs 105 copies at peak (vs 3 for safety)
indexing: 579 docs per second, 86,806 new postings per second
```

- **Postings dominate:** 300 billion (term, doc) pairs. Positions cost more than the ids, which is why some systems index positions only for the fields that need phrases.
- **The index fits on tens of machines** (24 shards of 50 GB), but **query load decides the replica count:** at an assumed 500 queries/s per shard copy, 52,083 peak queries/s needs about 105 copies of each shard, far more than the 3 needed for safety. This is why the number of replicas in search clusters is usually set by traffic, not by data size.
- **Indexing is light by comparison:** 579 docs/s. Freshness, not throughput, is the hard part of writing.

## 5. Step 3: the API
> **In one line:** one search call with query, filters, sort and a cursor; one indexing call that is idempotent per document id and version.
>
> **Picture:** the librarian's desk: one window for questions, one slot for new books.

```text
GET /search?q=java+stream&lang=en&since=2026-11-01&sort=relevance&size=10&cursor=...
  -> 200 { "total_estimate": 1240000, "hits": [ { "id": "p91", "score": 7.21, "snippet": "...<b>java</b> <b>stream</b>..." } ], "next_cursor": "..." }

PUT /index/posts/{id}   { "version": 17, "title": "...", "body": "...", "lang": "en", "created": "..." }
  -> 202 Accepted (searchable after the next refresh, about 1 s)
DELETE /index/posts/{id}?version=18
```

- **The version makes indexing idempotent:** a retry or an out-of-order update with an older version is ignored.
- **Deep pagination is limited:** page 500 means every shard must find its top 5,000. A cursor of the form "after (score, id)" is cheaper. As I know it, Elasticsearch caps `from + size` at 10,000 by default and offers `search_after` instead.

## 6. Step 4: the data model
> **In one line:** a term dictionary pointing at compressed, sorted posting lists, plus per-document stored fields and columns for filters and sorts.
>
> **Picture:** the back-of-book index (terms → pages), the pages themselves, and a spreadsheet with one row per page for dates and authors.

| Structure | Holds | Used for |
|---|---|---|
| Term dictionary | every term → where its list starts, its df | finding a term's list; prefix lookups |
| Posting lists | sorted doc ids (gap + varint), term frequencies, positions | matching and scoring |
| Stored fields | the original document (or the fields to show) | snippets, the result page |
| Column store per field ("doc values") | one value per doc: date, author, price | filters, sorting, facets |
| Live-docs bitmap per segment | which docs are deleted | hiding deletes until a merge |

The source of truth is the posts database. The index is derived from it and can always be rebuilt, which shapes the failure plan in section 14.

## 7. Step 5: the high-level design
> **In one line:** writes flow from the database through a log into indexers that build segments; reads scatter to every shard and gather the top-k.
>
> **Picture:** a newsroom (writes) feeding a library with many identical reading rooms (replicas), each holding one volume of the catalogue (a shard).

```text
 posts DB --change events--> log (Kafka-style, keyed by doc id)
                                   |
                         indexer per shard: analyze -> in-memory buffer -> segment every ~1 s
                                   |
                     shard copies (replicas) on search nodes   <---- background merges
                                   ^
 client -> API -> query coordinator --scatter--> one copy of every shard
                         ^                          |
                         +------ gather top-k ------+   (+ hedge to another copy if slow)
                  -> fetch stored fields for the final 10 -> snippets -> response
```

1. A post is written to the database. Its change event goes to a log partitioned by doc id, so updates to one document stay in order.
2. The indexer for the doc's shard analyses the text and adds it to an in-memory buffer. Every refresh (about 1 s) the buffer becomes a new immutable segment and is searchable.
3. A query reaches a coordinator. It analyses the query with the **same analyzer** used at indexing, sends it to one copy of every shard, and asks each for its top k.
4. Each shard intersects the posting lists, scores only the matches with BM25, applies the filters, and returns its top k (id, score).
5. The coordinator merges the shard lists into a global top k, then fetches stored fields for just those to build the snippets.

### A dry run with three documents

| Doc | Text | Terms after analysis |
|---|---|---|
| 1 | "Java streams in practice" | java, stream, practice |
| 2 | "A stream of Java tips" | stream, java, tip |
| 3 | "Pasta in practice" | pasta, practice |

- **Index:** java → [1, 2]; stream → [1, 2]; practice → [1, 3]; tip → [2]; pasta → [3]. Stop words "in", "a" and "of" were dropped, and "streams" and "tips" were stemmed (assumed analyzer).
- **Query "java practice":** java [1, 2] AND practice [1, 3]. The merge walks both lists: 1 = 1, a hit; then 2 < 3, so java moves on and ends. Result: [1].
- **Query "Java Streams":** analysed the same way, it becomes java AND stream: [1, 2] AND [1, 2] = [1, 2]. If the query side had not stemmed "streams", it would have found nothing; this is why both sides must use the same analyzer.
- **Gaps:** a list [3, 7, 8, 150] is stored as gaps 4, 4, 1, 142 (the first counted from −1, as in the program). Each fits in one varint byte except 142, which needs two.

## 8. Deep dive: building and compressing the index
> **In one line:** word frequencies follow a Zipf curve, so a few terms are in almost every document and most are rare, and sorted ids compress well as gaps.
>
> **Picture:** a city phone book where "Smith" fills pages and most names have one line.

`InvertedIndex` draws 200,000 documents of 50–150 words from a 50,000-word vocabulary with Zipf weights (word number r has weight 1/r), then builds the lists and measures them.

```java
import java.util.*;
public class InvertedIndex {                                                        // build an inverted index over a Zipf-shaped synthetic corpus and measure it
    static int[][] post; static int[] len;
    static void add(int t, int d) { if (len[t] == post[t].length) post[t] = Arrays.copyOf(post[t], post[t].length * 2); post[t][len[t]++] = d; }
    static int varint(int v) { int n = 1; while ((v >>>= 7) != 0) n++; return n; }
    public static void main(String[] x) {
        int V = 50_000, N = 200_000; double s = 1.0; Random r = new Random(48);
        double[] cdf = new double[V]; double z = 0; for (int i = 0; i < V; i++) { z += 1 / Math.pow(i + 1, s); cdf[i] = z; }
        post = new int[V][4]; len = new int[V]; long tokens = 0; boolean[] seen = new boolean[V]; int[] buf = new int[200];
        for (int d = 0; d < N; d++) {
            int L = 50 + r.nextInt(101), u = 0; tokens += L;
            for (int k = 0; k < L; k++) {
                int t = Arrays.binarySearch(cdf, r.nextDouble() * z); if (t < 0) t = -t - 1;
                if (!seen[t]) { seen[t] = true; buf[u++] = t; add(t, d); }       // doc ids arrive in order, so every list stays sorted
            }
            for (int k = 0; k < u; k++) seen[buf[k]] = false;
        }
        long postings = 0, raw = 0, packed = 0; int used = 0;                        // each gap is stored as a varint; the first gap counts from -1
        for (int t = 0; t < V; t++) { if (len[t] > 0) used++; postings += len[t]; int prev = -1; for (int i = 0; i < len[t]; i++) { packed += varint(post[t][i] - prev); prev = post[t][i]; } }
        raw = postings * 4;
        System.out.printf("docs %,d, tokens %,d, terms used %,d of %,d, postings %,d (%.1f per doc)%n", N, tokens, used, V, postings, postings / (double) N);
        for (int rank : new int[]{1, 10, 100, 1_000, 10_000, 40_000}) System.out.printf("  term rank %,6d: in %,7d docs (%.2f%%)%n", rank, len[rank - 1], 100.0 * len[rank - 1] / N);
        long top10 = 0; for (int t = 0; t < 10; t++) top10 += len[t];
        System.out.printf("top 10 terms hold %.1f%% of all postings%n", 100.0 * top10 / postings);
        System.out.printf("posting bytes: 4-byte ints %,d, gap + varint %,d (%.2f bytes each, %.1fx smaller)%n", raw, packed, packed / (double) postings, raw / (double) packed);
        int[] a = Arrays.copyOf(post[0], len[0]), b = Arrays.copyOf(post[4_999], len[4_999]); int i = 0, j = 0, hit = 0;
        while (i < a.length && j < b.length) { if (a[i] < b[j]) i++; else if (a[i] > b[j]) j++; else { hit++; i++; j++; } }
        System.out.printf("query rank1 AND rank5000: lists %,d and %,d -> %,d docs%n", a.length, b.length, hit);
    }
}
```

Real output (JDK 21):

```text
docs 200,000, tokens 19,979,934, terms used 50,000 of 50,000, postings 15,736,857 (78.7 per doc)
  term rank      1: in 199,764 docs (99.88%)
  term rank     10: in 114,199 docs (57.10%)
  term rank    100: in  16,741 docs (8.37%)
  term rank  1,000: in   1,780 docs (0.89%)
  term rank 10,000: in     182 docs (0.09%)
  term rank 40,000: in      46 docs (0.02%)
top 10 terms hold 10.0% of all postings
posting bytes: 4-byte ints 62,947,428, gap + varint 21,447,489 (1.36 bytes each, 2.9x smaller)
query rank1 AND rank5000: lists 199,764 and 361 -> 361 docs
```

- **A Zipf vocabulary makes a few terms huge:** the top term is in 99.88% of documents and term 10,000 in 0.09%. A query that ANDs a common and a rare term should be driven by the rare list (361 ids), not by the common one (199,764).
- **The top 10 terms hold 10.0% of all postings.** Dropping stop words saves space, but phrases like "to be or not to be" then can't be found, so many engines keep them and rely on compression and skipping (as I know it).
- **Gaps plus varints cut the lists 2.9×** (1.36 bytes per posting instead of 4). Real engines use block codecs that do better, as I know it, such as packing 128 gaps into the fewest bits that fit the largest one. The idea is the same: sorted ids give small gaps.

## 9. Deep dive: answering an AND query (timed)
> **In one line:** walk both lists together when they are similar in size; jump through the long one when one list is much shorter.
>
> **Picture:** two people with sorted guest lists finding the names on both: if the lists are equally long, they read down together; if one has three names, that person looks each one up in the other's list.

`IntersectTimed` ANDs a 2,000,000-id list (20% of a 10,000,000-id range) with lists of 1,000, 100,000 and 2,000,000 ids, four ways: a two-pointer merge, a binary search per short-list id, galloping (step 1, 2, 4, 8… from the last position, then binary search), and a bitmap lookup. All four agree on the hit count every time. Ranges are from 7 runs.

```java
import java.util.*;
public class IntersectTimed {                                                       // AND of a long posting list with a short one: four ways, timed
    static int merge(int[] a, int[] b) { int i = 0, j = 0, h = 0; while (i < a.length && j < b.length) { if (a[i] < b[j]) i++; else if (a[i] > b[j]) j++; else { h++; i++; j++; } } return h; }
    static int binary(int[] a, int[] b) { int h = 0; for (int v : b) if (Arrays.binarySearch(a, v) >= 0) h++; return h; }
    static int gallop(int[] a, int[] b) {                                           // from the last position, step 1, 2, 4, ... then binary search inside the step
        int h = 0, lo = 0;
        for (int v : b) {
            int step = 1, hi = lo; while (hi < a.length && a[hi] < v) { lo = hi; hi += step; step <<= 1; }
            int k = Arrays.binarySearch(a, lo, Math.min(hi + 1, a.length), v);
            if (k >= 0) { h++; lo = k + 1; } else lo = -k - 1;
            if (lo >= a.length) break;
        }
        return h;
    }
    static int bits(long[] a, int[] b) { int h = 0; for (int v : b) if ((a[v >>> 6] & (1L << v)) != 0) h++; return h; }
    static int[] sample(Random r, int n, int range) { BitSet s = new BitSet(range); while (s.cardinality() < n) s.set(r.nextInt(range)); return s.stream().toArray(); }
    public static void main(String[] x) {
        Random r = new Random(48); int range = 10_000_000; int[] big = sample(r, 2_000_000, range);
        long[] bitmap = new long[range / 64 + 1]; for (int v : big) bitmap[v >>> 6] |= 1L << v;
        System.out.printf("long list: %,d ids out of %,d; bitmap %,d bytes, int array %,d bytes%n", big.length, range, bitmap.length * 8L, big.length * 4L);
        for (int n : new int[]{1_000, 100_000, 2_000_000}) {
            int[] small = sample(r, n, range); String[] nm = {"merge", "binary search", "gallop", "bitmap"};
            int[] hits = new int[4]; double[] ms = new double[4];
            for (int round = 0; round < 2; round++) for (int m = 0; m < 4; m++) {   // round 0 warms up
                int reps = n >= 2_000_000 ? 5 : 20; long t0 = System.nanoTime(); int h = 0;
                for (int k = 0; k < reps; k++) h = switch (m) { case 0 -> merge(big, small); case 1 -> binary(big, small); case 2 -> gallop(big, small); default -> bits(bitmap, small); };
                ms[m] = (System.nanoTime() - t0) / 1e6 / reps; hits[m] = h;
            }
            System.out.printf("short list %,9d (hits %,d, all four agree: %b):", n, hits[0], hits[0] == hits[1] && hits[1] == hits[2] && hits[2] == hits[3]);
            for (int m = 0; m < 4; m++) System.out.printf(" %s %.3f ms;", nm[m], ms[m]);
            System.out.println();
        }
    }
}
```

Real output (JDK 21):

```text
long list: 2,000,000 ids out of 10,000,000; bitmap 1,250,008 bytes, int array 8,000,000 bytes
short list     1,000 (hits 183, all four agree: true): merge 0.422 ms; binary search 0.107 ms; gallop 0.129 ms; bitmap 0.021 ms;
short list   100,000 (hits 20,153, all four agree: true): merge 1.589 ms; binary search 6.738 ms; gallop 2.628 ms; bitmap 0.105 ms;
short list 2,000,000 (hits 400,668, all four agree: true): merge 17.235 ms; binary search 99.642 ms; gallop 21.016 ms; bitmap 1.585 ms;
```

| Short list | Merge | Binary search | Gallop | Bitmap |
|---|---|---|---|---|
| 1,000 | 0.376–0.422 ms | 0.103–0.116 ms | 0.108–0.134 ms | 0.020–0.021 ms |
| 100,000 | 1.544–1.670 ms | 6.652–7.131 ms | 2.554–2.791 ms | 0.087–0.113 ms |
| 2,000,000 | 16.653–17.663 ms | 98.520–100.015 ms | 20.966–21.629 ms | 1.568–1.585 ms |

- **A merge is O(m + n):** it reads the long list even when the short one has 1,000 ids. **Binary search is O(m log n):** it wins when m is tiny and loses badly when the lists are similar.
- **Galloping is O(m log(n/m)):** it was close to binary search for the short list and close to the merge for equal lists, with no switch needed. Real engines get the same effect with skip lists inside the posting lists, as I know it.
- **A bitmap check is O(m)** and was the fastest every time. But this list covers 20% of the range: 1,250,008 bytes as a bitmap against 8,000,000 as ints. A rare term covering 0.01% would waste almost all of its bitmap, which is why compressed bitmaps (for example Roaring, as I know it) switch between bitmap and array per block.
- **The rule:** order the terms by df, start from the rarest list, and look its ids up in the others.

## 10. Deep dive: ranking with BM25
> **In one line:** score a match by how rare each query word is, how often it appears (with diminishing returns), and how long the document is.
>
> **Picture:** judging an essay on a topic: mentioning the key word helps, mentioning it 30 times doesn't help 30 times as much, and a rare word counts for more than "the".

For each query term t in document d: **idf(t) × tf × (k1 + 1) / (tf + k1 × (1 − b + b × len(d) / avgLen))**, with k1 = 1.2, b = 0.75 and idf = ln(1 + (N − df + 0.5) / (df + 0.5)). These are the defaults and the idf form used by Lucene, as I know it. `Bm25Rank` ranks six small documents for "java stream".

```java
import java.util.*;
public class Bm25Rank {                                                             // the same query ranked by raw counts, TF-IDF and BM25
    static String[] docs = {
        "java stream tutorial with examples",                                                 // d0 short, both words
        "java " .repeat(30) + "jobs salary",                                                // d1 keyword stuffing
        "a long guide to the java collections framework and how a stream of data flows through maps sets and lists in real code",  // d2 long, both once
        "stream river stream water stream fish stream stream bank",                         // d3 'stream' many times, no java
        "java stream api java stream collectors",                                           // d4 both twice
        "cooking pasta with tomato and basil"                                               // d5 unrelated
    };
    public static void main(String[] a) {
        String[] q = {"java", "stream"}; int N = docs.length; List<List<String>> toks = new ArrayList<>(); double avg = 0;
        for (String d : docs) { List<String> t = List.of(d.trim().split("\\s+")); toks.add(t); avg += t.size(); }
        avg /= N; Map<String, Integer> df = new HashMap<>();
        for (List<String> t : toks) for (String w : new HashSet<>(t)) df.merge(w, 1, Integer::sum);
        double k1 = 1.2, b = 0.75;
        double[][] sc = new double[3][N];
        for (int d = 0; d < N; d++) for (String w : q) {
            int tf = Collections.frequency(toks.get(d), w); int n = df.getOrDefault(w, 0);
            double idf = Math.log(1 + (N - n + 0.5) / (n + 0.5));                       // Lucene's BM25 idf
            sc[0][d] += tf; sc[1][d] += tf * Math.log((double) N / Math.max(1, n));
            sc[2][d] += idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * toks.get(d).size() / avg));
        }
        System.out.printf("avg doc length %.1f tokens; df java=%d stream=%d of %d%n", avg, df.get("java"), df.get("stream"), N);
        String[] name = {"raw count", "TF-IDF", "BM25"};
        for (int m = 0; m < 3; m++) {
            Integer[] o = {0, 1, 2, 3, 4, 5}; final int mm = m;
            Arrays.sort(o, (p, r) -> sc[mm][r] != sc[mm][p] ? Double.compare(sc[mm][r], sc[mm][p]) : p - r);
            StringBuilder s = new StringBuilder(); for (int d : o) s.append(String.format(" d%d=%.2f", d, sc[m][d]));
            System.out.printf("%-9s:%s%n", name[m], s);
        }
        double idf = Math.log(1 + (N - 4 + 0.5) / (4 + 0.5)); StringBuilder s = new StringBuilder();
        for (int tf : new int[]{1, 2, 3, 5, 10, 30, 100}) s.append(String.format(" tf%d=%.2f", tf, idf * tf * (k1 + 1) / (tf + k1)));
        System.out.printf("one term, doc of average length, idf %.3f:%s (limit %.2f)%n", idf, s, idf * (k1 + 1));
        StringBuilder l = new StringBuilder();
        for (int L : new int[]{5, 12, 24, 48}) l.append(String.format(" len%d=%.2f", L, idf * 1 * (k1 + 1) / (1 + k1 * (1 - b + b * L / 12.0))));
        System.out.printf("tf 1, avg length 12, b 0.75:%s%n", l);
    }
}
```

Real output (JDK 21):

```text
avg doc length 13.5 tokens; df java=4 stream=4 of 6
raw count: d1=30.00 d3=5.00 d4=4.00 d0=2.00 d2=2.00 d5=0.00
TF-IDF   : d1=12.16 d3=2.03 d4=1.62 d0=0.81 d2=0.81 d5=0.00
BM25     : d4=1.44 d0=1.19 d1=0.90 d3=0.82 d2=0.69 d5=0.00
one term, doc of average length, idf 0.442: tf1=0.44 tf2=0.61 tf3=0.69 tf5=0.78 tf10=0.87 tf30=0.93 tf100=0.96 (limit 0.97)
tf 1, avg length 12, b 0.75: len5=0.58 len12=0.44 len24=0.31 len48=0.20
```

- **Raw counts and TF-IDF both crowned the keyword-stuffed d1** ("java" 30 times, no "stream"). BM25 put the short pages with both words first (d4 1.44, d0 1.19) and d1 third (0.90).
- **Saturation:** for one term in a doc of average length, tf 1 → 0.44, tf 10 → 0.87, tf 100 → 0.96, never above the limit idf × (k1 + 1) = 0.97. Extra repeats add almost nothing.
- **Length normalisation:** one occurrence in a 5-word doc scored 0.58, and in a 48-word doc 0.20 (average 12). A match in a short title means more than one in a long body.
- **In production, BM25 is the first stage:** each shard scores its matches cheaply, and a heavier model re-ranks the top few hundred with signals such as freshness, popularity and the user's language. As I know it, that is the usual two-stage design.

## 11. Deep dive: sharding and the slowest shard
> **In one line:** shard by document so each query is answered in parallel everywhere, and fight the tail with replicas, hedging and fewer, larger shards.
>
> **Picture:** a quiz with 24 teams, where the round ends when the last team answers: one slow team holds everyone up.

**By document:** each shard holds a complete index for its documents, and every query goes to every shard. It is simple, it balances well, and adding documents only touches one shard. The cost is fan-out.

**By term:** each shard owns some terms' full lists, so a two-word query touches at most two shards. But a very common term's list (close to all 2 B ids for a word like "the"; the program's top term was in 99.88% of docs) must be shipped across the network to be intersected, and hot terms make hot shards. As I know it, large engines mostly shard by document.

`ShardFanout` simulates queries that wait for all N shards. Each shard call takes about 8 ms (log-normal), and 1% of calls hit a 100–300 ms pause, like a GC pause or a busy disk. The hedged version asks a second replica after 30 ms and takes whichever answers first.

```java
import java.util.*;
public class ShardFanout {                                                          // a query that waits for every shard: how the slowest one sets the latency
    static Random r = new Random(4848);
    static double one() { double t = 8 * Math.exp(0.4 * r.nextGaussian()); return r.nextDouble() < 0.01 ? t + 100 + 200 * r.nextDouble() : t; }  // 1% of calls hit a 100-300 ms pause
    static double pct(double[] v, double p) { double[] c = v.clone(); Arrays.sort(c); return c[(int) Math.min(c.length - 1, Math.floor(p * c.length))]; }
    public static void main(String[] a) {
        int Q = 20_000;
        System.out.println("shards | p50 ms | p99 ms | queries with a slow shard | p99 with hedge after 30 ms");
        for (int S : new int[]{1, 10, 24, 50, 100}) {
            double[] plain = new double[Q], hedged = new double[Q]; int slow = 0;
            for (int q = 0; q < Q; q++) {
                double mx = 0, mh = 0; boolean any = false;
                for (int s = 0; s < S; s++) {
                    double t = one(); if (t > 100) any = true; mx = Math.max(mx, t);
                    double h = t > 30 ? Math.min(t, 30 + one()) : t;                // ask a second replica after 30 ms, take whichever answers first
                    mh = Math.max(mh, h);
                }
                plain[q] = mx; hedged[q] = mh; if (any) slow++;
            }
            System.out.printf("%6d | %6.1f | %6.1f | %5.1f%% | %6.1f%n", S, pct(plain, .5), pct(plain, .99), 100.0 * slow / Q, pct(hedged, .99));
        }
        System.out.printf("chance at least one of N shards is slow, 1 - 0.99^N: N=24 %.1f%%, N=100 %.1f%%%n", 100 * (1 - Math.pow(.99, 24)), 100 * (1 - Math.pow(.99, 100)));
    }
}
```

Real output (JDK 21):

```text
shards | p50 ms | p99 ms | queries with a slow shard | p99 with hedge after 30 ms
     1 |    8.1 |  115.6 |   1.0% |   34.3
    10 |   15.1 |  288.4 |   9.6% |   43.8
    24 |   18.4 |  301.2 |  21.4% |   46.6
    50 |   23.1 |  304.7 |  39.0% |   49.9
   100 |  170.3 |  307.0 |  63.6% |   66.7
chance at least one of N shards is slow, 1 - 0.99^N: N=24 21.4%, N=100 63.4%
```

- **The tail becomes the median:** with one shard, p99 was 115.6 ms and p50 8.1 ms. With 100 shards, even the p50 was 170.3 ms, because 63.6% of queries hit at least one slow call.
- **Hedging fixed most of it:** p99 with 24 shards went from 301.2 ms to 46.6 ms. Only calls slower than 30 ms send a second copy, and in this model those are mostly the 1% of slow calls, so the extra load is small (not measured here).
- **Fewer, bigger shards** also shrink N. That trades against how long one shard takes to search and to recover.

## 12. Deep dive: new documents in seconds (segments and merges)
> **In one line:** never edit the index in place; write small immutable segments often, and merge them in the background.
>
> **Picture:** new library books go on a "new arrivals" cart each hour; carts are shelved into the main stacks in batches, and withdrawn books get a red sticker until the next reshelving.

`SegmentMerge` simulates one hour at 1,000 docs/s: a 1,000-doc segment per second, and 20% of each second's docs replacing an older doc (the old copy is marked deleted). A tiered policy merges segments of similar size, `factor` at a time, and drops deleted docs as it rewrites.

```java
import java.util.*;
public class SegmentMerge {                                                         // near-real-time indexing: a small segment every second, merged in tiers
    record Seg(int docs, int dead) {}
    static void run(String name, int factor, Random r) {
        List<Seg> segs = new ArrayList<>(); long written = 0, ingested = 0; int maxSegs = 0; long segSum = 0; int T = 3_600;
        for (int sec = 0; sec < T; sec++) {
            int upd = 0;
            for (int k = 0; k < 200 && !segs.isEmpty(); k++) {                      // 200 of each second's 1,000 docs replace an older doc: mark it deleted
                int i = r.nextInt(segs.size()); Seg s = segs.get(i);
                if (s.dead < s.docs) { segs.set(i, new Seg(s.docs, s.dead + 1)); upd++; }
            }
            segs.add(new Seg(1_000, 0)); written += 1_000; ingested += 1_000;
            if (factor > 0) {
                boolean merged = true;
                while (merged) {                                                    // merge `factor` segments of the same size tier into one, dropping deleted docs
                    merged = false; Map<Integer, List<Integer>> tier = new TreeMap<>();
                    for (int i = 0; i < segs.size(); i++) tier.computeIfAbsent((int) Math.floor(Math.log(Math.max(1, segs.get(i).docs - segs.get(i).dead) / 1_000.0) / Math.log(factor) + 1e-9), t -> new ArrayList<>()).add(i);
                    for (List<Integer> ids : tier.values()) if (ids.size() >= factor) {
                        int live = 0; List<Integer> pick = ids.subList(0, factor);
                        for (int i : pick) live += segs.get(i).docs - segs.get(i).dead;
                        for (int k = pick.size() - 1; k >= 0; k--) segs.remove((int) pick.get(k));
                        segs.add(new Seg(live, 0)); written += live; merged = true; break;
                    }
                }
            }
            maxSegs = Math.max(maxSegs, segs.size()); segSum += segs.size();
        }
        long stored = 0, dead = 0; for (Seg s : segs) { stored += s.docs; dead += s.dead; }
        System.out.printf("%-17s | segments avg %6.1f, max %5d, at end %5d | docs written %,11d (%.1fx ingested) | deleted still stored %5.1f%%%n",
                name, segSum / (double) T, maxSegs, segs.size(), written, written / (double) ingested, 100.0 * dead / stored);
    }
    public static void main(String[] a) {
        System.out.println("one hour at 1,000 docs/s, a 1,000-doc segment per second, 20% of docs are updates");
        run("no merging", 0, new Random(48)); run("merge 2 at a time", 2, new Random(48)); run("merge 10", 10, new Random(48)); run("merge 30", 30, new Random(48));
    }
}
```

Real output (JDK 21):

```text
one hour at 1,000 docs/s, a 1,000-doc segment per second, 20% of docs are updates
no merging        | segments avg 1800.5, max  3600, at end  3600 | docs written   3,600,000 (1.0x ingested) | deleted still stored  19.9%
merge 2 at a time | segments avg    5.9, max    12, at end     4 | docs written  39,284,631 (10.9x ingested) | deleted still stored   1.0%
merge 10          | segments avg   15.3, max    29, at end    18 | docs written  12,244,157 (3.4x ingested) | deleted still stored   4.0%
merge 30          | segments avg   30.6, max    61, at end    33 | docs written   9,616,779 (2.7x ingested) | deleted still stored   1.8%
```

- **No merging means 3,600 segments after an hour:** every query would search each one, and 19.9% of stored docs are dead.
- **Merging two at a time keeps about 6 segments, but rewrites each doc about 11 times** (10.9× ingested). Merging 10 at a time kept 15.3 on average with 3.4× rewriting; merging 30 kept 30.6 with 2.7×. This is the read-versus-write trade-off of LSM trees ([Day 24](day-24-distributed-key-value-store.md)).
- **Deletes are cheap at first and paid for later:** a delete is a bit in the live-docs bitmap, and the space comes back only when the segment is merged.
- **Refresh is not durability:** making a segment searchable every second is separate from making it crash-safe. As I know it, engines keep a write-ahead log (Elasticsearch calls it the translog) and replay it after a crash, and the log of change events can rebuild everything else.

## 13. Query features
> **In one line:** phrases need positions, prefixes need a sorted dictionary, typos need fuzzy matching, and filters should run as bitmaps.
>
> **Picture:** the extra tabs in a card catalogue: exact titles, "starts with", "sounds like", and coloured dots for language and year.

- **Phrase "java stream":** intersect the doc ids, then check that a position of "stream" equals a position of "java" plus 1.
- **Prefix "jav*":** walk the sorted term dictionary from "jav" to "jaw" and OR the lists, capping the number of terms expanded.
- **Typos:** expand the query term to dictionary terms within edit distance 1–2. As I know it, Lucene does this with automata over its term dictionary.
- **Filters** (language, date) become bitmaps or column scans that are ANDed with the matches. They don't change the score, so they can be cached.
- **Sorting by newest** can stop early if each segment is sorted by time, as I know it. Relevance with top-k can skip documents that cannot beat the current k-th score (WAND-style pruning, as I know it).
- **Hit counts** above a threshold are usually estimates ("about 1,200,000"). Counting exactly would mean visiting every match.

## 14. Failures
> **In one line:** the index is a copy, so lose it calmly, rebuild it from the source, and never let one slow shard fail the page.
>
> **Picture:** if a reading room floods, readers use the others while the volumes are reprinted from the publisher's master.

| Failure | Effect | Response |
|---|---|---|
| A shard copy dies | queries routed to it fail or stall | route to other replicas; re-replicate from a healthy copy |
| All copies of one shard down | that slice of documents missing | return partial results with a flag, rather than fail the whole query |
| A slow copy (GC, disk) | tail latency for everyone | hedged requests, timeouts per shard, take it out of rotation |
| Indexer crash | recent updates not yet in a segment | replay the change log from the last committed offset (versioned writes make replays harmless) |
| Analyzer change | old and new segments tokenise differently | build a new index in the background, then switch an alias |
| Corrupt or wrong index | bad results | rebuild from the posts database; keep the last good snapshot |
| A "query of death" (huge wildcard) | one shard pegged | query cost limits, a cap on expanded terms, per-query timeouts |

## 15. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `Arrays.binarySearch(a, from, to, key)` | binary search in a sorted range; returns −(insertion point) − 1 if missing | binary-search and galloping intersection, Zipf sampling over a CDF |
| `Arrays.copyOf` | a new array of a given length with the old contents | growing posting lists, trimming them |
| `BitSet` / `stream()` | a growable bitmap; streams set-bit indexes in order | making sorted random id lists |
| `long[]` with `>>> 6` and `1L << v` | a hand-made bitmap: word index and bit within the word | the bitmap intersection |
| `Random(seed)`, `nextGaussian()` | repeatable pseudo-random numbers, normal samples | the corpus, log-normal latencies |
| `Math.exp`, `Math.log`, `Math.pow` | exponent, natural log, power | Zipf weights, idf, latency model |
| `Collections.frequency` | counts equal elements in a collection | term frequency in BM25 |
| `HashMap.merge(k, 1, Integer::sum)` | inserts or adds | document frequency |
| `TreeMap.computeIfAbsent` | grouping by a sorted key | segments by size tier |
| `record` | a small immutable data class | `Seg(docs, dead)` |
| `System.nanoTime()` | a monotonic clock for durations | timing the intersections |

## 16. Common mistakes
> **In one line:** the slips that make search slow, wrong or stale.
>
> **Picture:** the warning signs in the library.

- **Different analyzers at index and query time:** "Streams" indexed as "stream" but searched as "streams" finds nothing.
- **Scanning the common list first:** start from the rarest term; the program's rank-1 term has 199,764 ids, while rank 5,000 has 361.
- **Ranking by raw term counts:** keyword stuffing wins (d1 came first by both counts and TF-IDF).
- **Scoring every document:** score only the matches, and prune what can't reach the top k.
- **Tiny, many shards:** more fan-out means more queries hit a slow call (63.6% with 100 shards in the model).
- **No hedging or per-shard timeouts:** one GC pause becomes everyone's p99.
- **Updating the index in place:** use immutable segments; deletes are bits until a merge.
- **Merging too eagerly or too lazily:** 10.9× rewriting at factor 2, against 3,600 segments with no merging.
- **Treating refresh as durability:** a searchable segment isn't crash-safe without a log.
- **Deep pagination with offsets:** page 500 costs every shard its top 5,000; use cursors.
- **Exact hit counts at any cost:** show an estimate past a threshold.

## 17. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Scale: documents, size, updates a day, queries per second at peak.
- [ ] Analyzer: language, stemming, stop words, the same on both sides.
- [ ] Index layout: dictionary, sorted posting lists, compression, positions only where needed.
- [ ] Query plan: rarest term first, merge or gallop, filters as bitmaps, phrases with positions.
- [ ] Ranking: BM25 first stage, re-ranking of the top few hundred, freshness and popularity.
- [ ] Sharding: by document; shard size; replicas set by QPS.
- [ ] Tail latency: per-shard timeouts, hedged requests, partial results.
- [ ] Freshness: refresh interval, segments, a merge policy, deletes as bitmaps.
- [ ] Durability: change log with versions, a write-ahead log, rebuild from the source.
- [ ] Changes: reindex into a new index behind an alias.
- [ ] Limits: deep pagination, wildcard expansion, query timeouts.
- [ ] Monitoring: p50/p99 per shard, refresh lag, segment count, merge backlog, zero-result rate.

## 18. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **What is an inverted index?** A map from each term to the sorted list of documents containing it, usually with frequencies and positions.
2. **How do you answer "a AND b"?** Get both lists and intersect them, starting from the shorter. Merge when they are similar in size, and gallop or skip when one is much shorter (the timings in section 9).
3. **Why sort and compress posting lists?** Sorted lists allow merging and skipping, and give small gaps that compress: 2.9× with plain varints in the program.
4. **What is BM25, and why not TF-IDF?** It is TF-IDF with saturation (repeats help less and less) and length normalisation, so keyword stuffing and long documents don't win.
5. **Shard by document or by term?** By document: queries run in parallel on every shard and stay balanced. By term saves fan-out but ships huge lists for common terms and creates hot shards.
6. **Why are search p99s high?** Fan-out: the query waits for the slowest shard. With a 1% slow chance and 24 shards, 21.4% of queries hit a slow call.
7. **How do you cut tail latency?** Hedged requests, per-shard timeouts with partial results, fewer and bigger shards, and replicas to spread load.
8. **How do new documents show up in a second?** Buffer them in memory and write a small immutable segment at each refresh; merge segments in the background.
9. **How are deletes handled?** A bit in each segment's live-docs bitmap hides the doc; the space comes back when the segment is merged.
10. **How do you change the analyzer without downtime?** Build a new index from the source in the background, then switch an alias.
11. **How do you do phrase search?** Intersect doc ids, then check positions: position(b) = position(a) + 1.
12. **How do you avoid scoring millions of matches?** Each shard keeps a top-k heap and prunes documents whose best possible score can't beat the k-th (WAND-style, as I know it).

## 19. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Searching 'the iphone' is slow."** "The" is in nearly every doc. Plan from the rarest term ("iphone"), gallop through or skip in the common list, or treat "the" as optional. Check the query plan with a profile.
2. **"p99 jumps every few minutes."** That points to GC or merges on some node. Check which shard is slow; add hedging and per-shard timeouts; throttle merges; move hot shards.
3. **"New posts take 30 seconds to appear."** Check the refresh interval, the indexer lag in the change log, and the merge backlog. A refresh of about 1 s should give second-level freshness.
4. **"Results for 'running shoes' miss 'run shoe'."** The analyzer lacks stemming, or uses it on one side only. Fix the analyzer and reindex behind an alias.
5. **"Deleted posts still show up."** The delete event was lost or applied out of order. Use versioned writes from the change log, and filter by the database for sensitive deletes until the index catches up.
6. **"Disk usage keeps growing even though the post count is flat."** Updates leave deleted docs in old segments. Check the deleted-docs ratio and the merge policy (19.9% dead without merging in the model).
7. **"Traffic triples for a live event."** Replicas, not shards, add query capacity (105 copies per shard at the assumed peak); add copies ahead of time and cache popular queries for seconds.

## 20. Practice tasks
> **In one line:** do these before the practice file.
>
> **Picture:** the warm-up laps.

1. Change `InvertedIndex` to drop the top 10 terms and measure the space saved; then write down which queries break.
2. Add a skip pointer every √n ids to the merge in `IntersectTimed` and compare it with galloping.
3. Change `ShardFanout` so the hedge fires at the p95 of a single call instead of 30 ms, and compare the p99.
4. In `SegmentMerge`, merge only segments whose deleted share is over 20% and compare the rewriting.

**Practice:** [Day 48 practice problems](day-48-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 coding problems checked against independent Python versions.

## 21. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Index: term → sorted doc ids (gaps + varints), tf, positions; a dictionary on top.
- Query: same analyzer; rarest list first; merge similar lists, gallop for skewed ones; filters as bitmaps.
- Rank: BM25 on matches (saturation + idf + length), then re-rank the top few hundred.
- Shards: by document; replicas set by QPS; hedge a little above the normal call time (30 ms in the model); partial results.
- Writes: change log → buffer → segment per second → tiered merges; deletes as bits.
- Durability: versioned events, a write-ahead log, rebuild from the source behind an alias.
