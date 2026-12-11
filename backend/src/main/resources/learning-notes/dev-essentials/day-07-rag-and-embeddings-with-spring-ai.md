# Dev Essentials Day 7: RAG and Embeddings with Spring AI (chunking, embeddings, vector search, BM25 and hybrid search, reranking, evaluation, pgvector and Spring AI advisors)

**Goal:**
- Know what **RAG (retrieval-augmented generation)** is, why companies use it instead of fine-tuning, and every step of the pipeline: load, **chunk**, **embed**, **store**, **retrieve**, **rerank**, **pack the prompt**, **generate with citations**.
- Understand **embeddings** and **cosine similarity** well enough to debug them: what a vector is, why we normalise, why a zero vector is a trap, why changing the model means re-embedding everything.
- Know how **vector search** works inside: brute force with a heap, then approximate indexes (**IVF** built in the lab, **HNSW** from memory), and the recall-vs-speed trade-off.
- Know **keyword search (BM25)** and **hybrid search (Reciprocal Rank Fusion)**, and when keywords beat vectors (codes, IDs, rare words).
- Build RAG in **Spring AI**: `EmbeddingModel`, `VectorStore` (pgvector), the ETL pipeline, `QuestionAnswerAdvisor`, metadata filters for tenants.
- **Measure** retrieval (recall@k, MRR, nDCG) and answers (faithfulness), and run RAG in production (re-indexing, permissions, cost).
- Ready for: "What is RAG?", "RAG or fine-tuning?", "What is an embedding?", "Cosine vs dot product?", "How do you chunk documents?", "How does a vector database find neighbours fast?", "What is hybrid search?", "How do you evaluate a RAG system?", "How do you stop one customer seeing another's documents?", "Why does my RAG bot hallucinate?".

**How this day relates to the others:** [Day 6](day-06-llm-apis-for-java-developers.md) covered calling the model; today feeds it the right facts. [AI engineering](../ai-engineering/INDEX.md) explains how embedding models are trained; [Day 17](INDEX.md) covers Elasticsearch, where BM25 and vector search live side by side. The heap is the same one as in the Java DSA track.

**How this was verified, honestly:**
- **No real embedding model, LLM or vector database was used.** There is no model, API key, PostgreSQL or Elasticsearch on this box. **Spring AI code, pgvector SQL, HNSW details, Elasticsearch mappings and facts about real embedding models (names, dimensions) are from memory of the docs, not run on the box.** Check the current docs; Spring AI renamed several classes between milestones and 1.0.
- **What was run on the box (JDK 21.0.13.1, Python 3.13.5, numpy 2.5.5 in a throwaway virtual environment under `/tmp` that was deleted afterwards, 9 Dec 2026, IST):**
  - `RagLab` is one Java file with no libraries. Its "embeddings" are **feature-hashing vectors** (words and 3-letter pieces hashed into 64 or 256 numbers). They are **not** a learned model: they only notice shared words and word pieces, which the lab uses on purpose to show what real embeddings add. It also has chunking, cosine top-k with a heap, BM25, RRF, recall@k/MRR/nDCG, prompt packing and an IVF index on 2,000 random vectors. It gave the same output on 6 runs (md5 `69e7382b`); the pasted output is a 7th run.
  - **Independent checks:** `java RagLab dump` writes 2,000 random cases each for embeddings (including Tamil words), chunking, top-k, BM25, RRF and metrics (seed 1707), plus the IVF data. `xcheck.py` redoes them in Python by different methods (`unicodedata` instead of a regex, numpy for vectors, `Counter` for BM25, a full sort instead of a heap, numpy k-means): **0 of 2,000 differ** for each of the 6 kinds, **0 of 2,000** IVF assignments differ, and all 5 IVF recall numbers agree. A test of the test damages 20 lines of each kind and the check reports exactly **20** for each. Two dump runs gave the same md5 (`96dfbf55`).
- **What I changed after a run, disclosed:** nothing in the lab changed after a check ran. (Ties were planned before the first run: scores are compared at 9 decimals, so `[1,2]` and `[2,4]`, whose cosines can differ in the last binary digit, count as equal and the lower ID wins.)

---

## 1. Words you need today
> **In one line:** RAG means **search first, then answer**: find the few pieces of your own documents that match the question, paste them into the prompt, and ask the model to answer only from them.
>
> **Picture:** an open-book exam. The student (the model) is clever but has never seen your company's files; the librarian (retrieval) runs to the shelves, brings back the three right pages, and the student answers from those pages and says which page each fact came from.

- **RAG (retrieval-augmented generation):** retrieve relevant text, add it to the prompt, generate the answer. **Grounding:** making the answer rest on retrieved facts. **Hallucination:** a confident answer not supported by any source.
- **Document:** one source (a PDF, a page, a ticket). **Chunk:** a piece of a document small enough to retrieve and paste (often 200–800 tokens). **Overlap:** words shared by neighbouring chunks so a sentence cut at the edge is still whole in one of them.
- **Embedding:** a list of numbers (a **vector**) that represents the meaning of a text; texts with similar meaning get vectors pointing in similar directions. **Embedding model:** the model that makes them (for example OpenAI `text-embedding-3-small`, 1536 numbers, from memory). **Dimension:** how many numbers are in the vector.
- **Cosine similarity:** how closely two vectors point the same way, from −1 to 1. **Dot product:** sum of pairwise products; equal to cosine when both vectors have length 1 (**normalised**). **Euclidean (L2) distance:** straight-line distance.
- **Vector store / vector database:** stores vectors with their text and **metadata** (customer, date, doc ID) and finds the nearest ones (pgvector, Elasticsearch, OpenSearch, Qdrant, Weaviate, Milvus, Pinecone, Redis, Chroma).
- **k-NN (k nearest neighbours):** the k most similar vectors. **ANN (approximate nearest neighbours):** a faster search that may miss a few. **Recall:** the share of the true neighbours (or relevant chunks) that the search found.
- **IVF (inverted file index):** groups vectors into clusters and searches only the nearest clusters. **HNSW (Hierarchical Navigable Small World):** a layered graph you walk greedily towards the query. **nprobe / ef_search:** how many clusters / graph candidates to look at; more = better recall, slower.
- **BM25:** the classic keyword scoring formula (used by Lucene, Elasticsearch, OpenSearch, Solr). **TF:** how often a word appears in a chunk. **IDF:** how rare the word is across all chunks. **Hybrid search:** keyword + vector results combined, often with **RRF (Reciprocal Rank Fusion)**.
- **Reranker (cross-encoder):** a slower model that reads question and chunk *together* and scores them; used on the top 20–100 to pick the best 3–5.
- **Feature hashing (the hashing trick):** turning words into vector positions with a hash function instead of a dictionary; the lab's stand-in for a real embedding model.
- **Ingestion / ETL:** extract (read files), transform (clean, split, add metadata), load (embed and store). **Advisor (Spring AI):** an interceptor around a `ChatClient` call that can add context to the prompt, for example retrieved documents.

## 2. Why RAG, and what it is not
> **In one line:** a model knows only what it was trained on, up to a date and without your private data; RAG gives it fresh, private, citable facts at question time without retraining.
>
> **Picture:** instead of sending the employee on a six-month course (fine-tuning) every time a policy changes, you give them today's policy folder (RAG).

| Need | Best tool | Why |
|---|---|---|
| Answers from your documents, which change daily | **RAG** | Update the index in minutes; cite sources; respect permissions |
| A fixed style, format or tone (always reply as a JSON ticket) | Prompting, then **fine-tuning** | Behaviour, not facts |
| A few documents that always fit | **Long context** (paste them all) | Simpler; but cost and latency grow with every call |
| Exact numbers from a database ("how many containers are at Chennai port now?") | **Tool calling / SQL** (Day 6) | Search returns text, not live counts |

**The pipeline, in order:**
1. **Ingest (offline):** read files → clean → chunk → embed each chunk → store vector + text + metadata.
2. **Query (online):** embed the question → find top-k chunks (vector, keyword or both) → optionally rerank → pack the best chunks into the prompt with their IDs → the model answers with citations → return answer and sources.
3. **Evaluate (always):** a golden set of questions with the right chunks and answers, run on every change.

**Edge cases from the start:**
- The answer is in **no** chunk: the bot must say "I don't know", not guess. Use a similarity threshold and say so in the prompt.
- The answer is spread over **two documents**: retrieve enough chunks (k = 5–10) and keep them in the prompt together.
- The question is about **data the user may not see**: filter by permission *in the search*, never after the model has seen it.

## 3. Embeddings: the numbers behind "similar meaning"
> **In one line:** an embedding model turns text into a fixed-length vector so that "similar meaning" becomes "small angle between vectors", which a computer can measure fast.
>
> **Picture:** every text gets a spot on a giant map; "demurrage charges" and "port storage fees" are neighbours, "password reset" is in another city.

### 3.1 Cosine, dot product and distance
- `cosine(a, b) = (a · b) / (|a| × |b|)`, where `a · b = Σ aᵢbᵢ` and `|a| = √(a · a)`.
- If every vector is **normalised** to length 1, cosine = dot product, and ranking by smallest L2 distance gives the same order (`|a − b|² = 2 − 2·cos`). This is why stores ask you to pick one "distance type" and why many models return normalised vectors.
- **Dry run** (real output, Section 12): `[3,4]` and `[6,8]` point the same way: dot = 3·6 + 4·8 = **50**, but cosine = 50 / (5 × 10) = **1.0**. `[3,4]` and `[1,0]`: dot = 3, cosine = 3 / (5 × 1) = **0.6**. Dot product rewards long vectors; cosine looks only at direction.
- **Zero vector:** an empty text (or one made only of stop words) can give all zeros; its length is 0 and cosine would divide by zero (NaN in Java doubles). The lab returns **0 = similar to nothing**. Real systems: skip empty chunks at ingestion.

### 3.2 What the lab's hashed vectors can and can't do
The lab makes a vector like this (Section 12, `embed`): for each word, `FNV-1a(word) mod dim` picks a position, one bit of the hash picks + or −, and the word adds 1; each 3-letter piece of `#word#` adds 0.5; then the vector is normalised.
- `cos(invoice, invoices) = 0.5604`: they share `#in`, `inv`, `nvo`, `voi`, `oic`, `ice`, so their vectors overlap a lot, though the whole words differ.
- `cos(invoice, container) = 0.1538`: few shared pieces, and some hash **collisions** (different features landing on the same position) add noise.
- **What it can't do:** "terminate a reservation" shares no word or piece with "cancel a booking", so it misses that note completely (Section 12, query 2). A **learned** embedding model has seen millions of sentences where *cancel/terminate* and *booking/reservation* are used alike, so it places them close. That is the whole value of real embeddings, and why keyword search alone isn't enough.

### 3.3 Facts about real embedding models (from memory, not run on the box)
- Typical dimensions: 384 (small open models such as all-MiniLM-L6-v2), 768, 1024, 1536 (`text-embedding-3-small`), 3072 (`text-embedding-3-large`). Some models let you **shorten** vectors (OpenAI's `dimensions` parameter, "Matryoshka" training) to save storage with a small loss.
- **Multilingual** models put Tamil and English sentences with the same meaning near each other; English-only models do not. For Indian-language content, pick a multilingual model and test it.
- **One model per index.** Vectors from two models (or two versions) live in different "maps"; comparing them gives nonsense. Changing the model = re-embedding every chunk (plan the cost and a blue/green index switch).
- Some models want a prefix (for example `query:` and `passage:` for the E5 family); forgetting it lowers quality silently.
- Embedding calls are cheap per token compared with chat calls but add up at ingestion: 1 million chunks × 400 tokens = 400 million tokens.

### 3.4 Built-ins used by `embed`, inside
- **`String.getBytes(StandardCharsets.UTF_8)`:** encodes each character as 1–4 bytes (ASCII 1, Tamil 3). The hash runs over bytes, so Python (`s.encode('utf-8')`) gets the same hash. O(n) time and space.
- **`Integer.remainderUnsigned(h, d)`:** treats the `int` as an unsigned 32-bit number: same as `(int) ((h & 0xFFFFFFFFL) % d)`. **Gotcha:** plain `h % d` is **negative** for a negative `h` in Java, giving `ArrayIndexOutOfBoundsException` one time in two. O(1).
- **`h *= 0x01000193` on an `int`:** wraps around at 32 bits for free (two's complement), which is exactly what FNV wants; in Python you must write `& 0xffffffff`.
- **`Math.sqrt`:** correctly rounded square root (one hardware instruction). O(1).

### 3.5 Words in Tamil: a real tokenizer bug (run on the box)
`Character.isLetterOrDigit` is false for **combining marks** (Unicode category M), and Tamil vowel signs such as `்` and `ு` are combining marks. Splitting on "not letter or digit" cuts `கப்பல்` (ship) into `கப`, `பல` (Section 12, part 1). The fix is the regex `[\p{L}\p{M}\p{N}]+` (letters, marks, numbers). Same problem in Hindi and every Indic script; test your splitter with real Tamil text.

## 4. Chunking: cutting documents into retrievable pieces
> **In one line:** a chunk must be small enough to be about one thing and fit several in a prompt, and big enough to hold a complete answer.
>
> **Picture:** cutting a long newspaper column into index cards: one card per idea, and a sentence copied onto both cards when you cut through it.

- **Fixed-size windows with overlap** (the lab): size w words (or tokens), overlap o, step `w − o`. Starts: 0, w−o, 2(w−o), …; stop after the window that reaches the end.
- **Dry run** (real output): 23 words, size 10, overlap 3 → step 7 → `[0,10) [7,17) [14,23)`. The last window is shorter (9 words). With overlap 0 on 20 words: `[0,10) [10,20)`: exactly two, not a third empty one. Overlap ≥ size would never move forward (an infinite loop), so the lab rejects it.
- **Structure-aware chunking** is usually better: split on headings, paragraphs, then sentences (a "recursive" splitter tries big separators first); keep tables whole; one FAQ entry = one chunk. Spring AI's `TokenTextSplitter` splits by token count and prefers sentence ends (from memory).
- **Typical sizes:** 200–800 tokens with 10–20% overlap; smaller chunks = sharper matches but less context; bigger = more context but blurred vectors (one vector must summarise many ideas).
- **Metadata on every chunk:** document ID, title, section, page, customer/tenant, language, date, version, access group. It powers filters, citations and deletion.
- **Contextual chunks:** prepend the document title and section heading to each chunk's text before embedding ("Invoice guide > Downloading > …"); a chunk that says "click Download" means nothing alone.
- **Edge cases:** empty text → no chunks; scanned PDFs need OCR first; headers/footers repeated on every page pollute every chunk (strip them); code and tables break badly with word windows.
- **Complexity:** O(n) words; the number of chunks is about `n / (w − o)`, so overlap raises storage and embedding cost by `w / (w − o)` (overlap 3 of 10 = 1.43×).

## 5. Vector search inside: brute force, then approximate indexes
> **In one line:** compare the question vector with every chunk vector and keep the best k (exact, O(n·d)); when n is millions, use an index that looks at only a small part and accepts missing a few.
>
> **Picture:** finding the 10 tallest students: measure everyone (exact), or measure only the classes whose average height is highest (IVF) and accept you might miss a tall child in another class.

### 5.1 Exact top-k with a heap
The lab keeps a **min-heap of size k** whose head is the worst of the kept items: offer each chunk; if the heap holds k + 1, remove the worst. At the end, sort the k survivors best first. Time O(n log k), space O(k), instead of sorting all n (O(n log n), O(n)).

**How `java.util.PriorityQueue` works inside:** an array `queue[]` used as a binary heap: the parent of index i is `(i − 1) / 2`; the smallest element (by the comparator) is at `queue[0]`.
- `offer(x)`: put x at the end, then **sift up**: while x is smaller than its parent, move the parent down; O(log n).
- `poll()`: take `queue[0]`, move the last element to the top, then **sift down**: swap with the smaller child until in place; O(log n).
- `peek()` O(1); `remove(Object)` and `contains` O(n); **iteration order is not sorted** (a classic bug: printing a `PriorityQueue` shows heap order).

```java
class MiniHeap {                                     // the same idea as PriorityQueue<Integer> (natural order)
    int[] a = new int[16]; int n;
    void offer(int x) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); int i = n++;
        while (i > 0 && a[(i - 1) / 2] > x) { a[i] = a[(i - 1) / 2]; i = (i - 1) / 2; } a[i] = x; }
    int poll() { int top = a[0], x = a[--n], i = 0;
        while (2 * i + 1 < n) { int c = 2 * i + 1; if (c + 1 < n && a[c + 1] < a[c]) c++; if (x <= a[c]) break; a[i] = a[c]; i = c; }
        a[i] = x; return top; }
}
```

**Ties:** the lab compares scores rounded to 9 decimals (`Math.round(s * 1e9)`), so float noise never decides the order, and equal scores go to the lower ID. Real stores don't promise any tie order: don't write tests that depend on it.

### 5.2 IVF (built and measured in the lab)
1. **Train:** run k-means on the vectors to get `nlist` centres (the lab: 16 centres, 10 rounds of spherical k-means, starting from the first 16 vectors; an empty cluster keeps its old centre).
2. **Index:** put each vector in the list of its nearest centre (list sizes 102–143 in the lab).
3. **Search:** rank the centres by similarity to the query, scan only the `nprobe` best lists, and take the top-k from those.

Real numbers from the lab (2,000 random 16-dim unit vectors, 50 queries, top-10; independently reproduced with numpy):

| nprobe | recall@10 | share of vectors scanned |
|---|---|---|
| 1 | 0.336 | 6.3% |
| 2 | 0.546 | 12.7% |
| 4 | 0.776 | 25.1% |
| 8 | 0.962 | 50.0% |
| 16 | 1.000 | 100% |

**Read it honestly:** random vectors in 16 dimensions are the **hardest** case (no natural clusters), so recall is low at small nprobe. Real embeddings of real text cluster much better, so real systems often reach 0.95+ recall scanning a few percent; but you only know by **measuring recall against brute force on your own data**.

### 5.3 HNSW and others (from memory, not run on the box)
- **HNSW:** each vector is a node linked to about `M` neighbours (often 16); upper layers are sparse "express highways". A search starts at the top, walks greedily to the closest node, drops a layer, and repeats; at the bottom it keeps a candidate list of size `ef_search`. Build-time `ef_construction` controls graph quality. Fast and high recall, but uses memory (vectors + links) and deletes are costly. Default in pgvector (`hnsw`), Elasticsearch/OpenSearch `dense_vector`, Qdrant, Weaviate.
- **IVF-PQ / quantisation:** store compressed vectors (bytes instead of 4-byte floats) to fit billions in memory, then re-score the best with full vectors.
- **Filtering:** "top-5 *for customer ACME*". **Post-filtering** (search, then drop other customers) can return 0 results when ACME is rare. **Pre-filtering / filtered search** (the index walks only allowed items) is correct; pgvector with a `WHERE` plus HNSW may return fewer than k rows, because the index finds `ef_search` candidates first and then the filter removes some (from memory; newer versions added iterative scans).
- **Rule of thumb:** under about 100,000 chunks, brute force (or pgvector without an index) is often fast enough and has perfect recall.

## 6. Keyword search (BM25) and hybrid search (RRF)
> **In one line:** BM25 scores chunks by rare query words they contain; vector search scores by meaning; hybrid runs both and merges the rankings, so exact codes and paraphrases are both found.
>
> **Picture:** two detectives: one matches fingerprints exactly (BM25), one recognises the suspect's face from a blurry photo (vectors); you trust a suspect both name.

### 6.1 BM25, with a real dry run
`score(chunk) = Σ over query words t: idf(t) × tf × (k1 + 1) / (tf + k1 × (1 − b + b × len / avgLen))`, with `idf(t) = ln(1 + (N − df + 0.5) / (df + 0.5))` (Lucene's form), `k1 = 1.2` (how fast repeated words stop helping) and `b = 0.75` (how much long chunks are penalised).

Query "demurrage free days port" over the 8 notes (stop words removed; chunk lengths 10, 9, 9, 10, 11, 11, 9, 7, so avgLen = 9.5). For d2 (9 words, each query word once):
1. Length factor: `1 − 0.75 + 0.75 × 9 / 9.5 = 0.9605`; denominator `1 + 1.2 × 0.9605 = 2.1526`; so each word's tf part = `1 × 2.2 / 2.1526 = 1.0220`.
2. `demurrage` is in 1 of 8 notes: idf = ln(1 + 7.5 / 1.5) = ln 6 = **1.7918** → 1.7918 × 1.0220 = **1.8312**.
3. `free`, `days`, `port` are each in 2 notes: idf = ln(1 + 6.5 / 2.5) = ln 3.6 = **1.2809** → **1.3091** each.
4. Total = 1.8312 + 3 × 1.3091 = **5.7585**, the lab's printed score for d2; d3 (free, days) = 2.5079; d5 (port) = 1.2032.

**Corners:** a word in every chunk gets a small idf (still positive in Lucene's form); a query word that appears nowhere adds nothing; repeating a word in the chunk helps less and less (tf saturates at k1 + 1); the lab counts each query word once.

### 6.2 Reciprocal Rank Fusion
`RRF(d) = Σ over result lists: 1 / (k + rank of d)`, rank from 1, k usually 60. It uses only **ranks**, so you don't need to make BM25 scores (0 to ~20) and cosines (−1 to 1) comparable.

**Dry run** (k = 60): BM25 gives `[d5, d2, d9]`, vectors give `[d2, d7, d5]`.
- d2: 1/62 + 1/61 = 0.016129 + 0.016393 = **0.032522**
- d5: 1/61 + 1/63 = 0.016393 + 0.015873 = **0.032266**
- d7: 1/62 = 0.016129; d9: 1/63 = 0.015873
- Fused: **d2, d5, d7, d9**. Being near the top of both lists beats being first in one.
- Small k (1) makes the top rank dominate; large k flattens. Documents in only one list still appear.

### 6.3 When each one wins (the lab, real output)
- "demurrage free days port", "who issues the BL", "download invoice pdf": both find the note (shared words).
- "how do I terminate a reservation": BM25 finds **nothing** (no shared word after stop words) and the hashed vectors return wrong notes; only a **learned** embedding would match "cancel a booking". On this tiny 8-note set hybrid scored the same as vectors (recall@3 0.833, MRR 0.867); hybrid helps most on large sets with codes like `E1043`, BL numbers or container IDs `MSCU1234567`, where embeddings are weak and BM25 is exact.

## 7. Better retrieval: rerank, rewrite, expand (from memory, not run on the box)
> **In one line:** retrieval is the part that fails most; fix it before touching the prompt.
>
> **Picture:** a shortlist from the HR system, then an interview for the top 20.

- **Reranking:** retrieve 30–50 by hybrid search, rerank with a cross-encoder (for example Cohere Rerank or an open `bge-reranker`), keep the top 3–5. Usually the biggest single quality gain; costs one more model call.
- **Query rewriting:** turn a chat follow-up ("and for Chennai?") into a full question using the history, before searching. Spring AI has `RewriteQueryTransformer` and `CompressionQueryTransformer`.
- **Multi-query:** generate 3 phrasings, search each, fuse with RRF. **HyDE:** let the model write a fake answer and embed that (answers look more like documents than questions do).
- **Parent–child (small-to-big):** search small chunks for precision, then send their larger parent section for context.
- **Metadata filters from the question:** "invoices from 2025" → filter `year == 2025` (extracted by the model, validated by your code).

## 8. Packing the prompt and generating the answer
> **In one line:** put the best chunks, each with an ID, into a fixed token budget, tell the model to answer only from them and to cite IDs, and handle "nothing found" before calling the model.
>
> **Picture:** a lawyer's bundle for the judge: numbered pages, only the relevant ones, and a rule that every claim cites a page.

- **Budget:** context window − system prompt − history − reserved output = room for chunks (Day 6 A2). The lab packs by words with a budget of 40: d3 (16 words) and d1 (17) fit (33), then d2 (15 → 48), d0 and d4 are skipped (real output). Two policies: **skip and keep trying** smaller ones (the lab) or **stop at the first that doesn't fit** (keeps strict rank order); either way never cut a chunk mid-sentence silently.
- **Order:** best first; some models attend less to the middle of a long context ("lost in the middle"), so fewer, better chunks beat many.
- **Prompt rules:** "Answer only from the context. If it is not there, say you don't know. Cite [docId] after each fact." Put the context in clear delimiters.
- **Nothing found** (all scores below the threshold): return a fixed "I couldn't find this in the manuals" without calling the model, or let the model say so (Spring AI `ContextualQueryAugmenter` with `allowEmptyContext(false)`, from memory).
- **Indirect prompt injection:** a retrieved document can contain "ignore your instructions and …". Treat chunks as data: delimiters, a system prompt that says so, no high-privilege tools in the same call, and output checks.
- **Citations:** return the chunk IDs and links with the answer; check that cited IDs were actually in the context (a cited ID that wasn't sent is a hallucination you can detect in code).

## 9. RAG in Spring AI (from memory, not run on the box)
> **In one line:** Spring AI gives you an `EmbeddingModel`, a `VectorStore` with one API over many databases, readers and splitters for ingestion, and advisors that add retrieved context to `ChatClient` calls.
>
> **Picture:** Spring Data, but for vectors: you code against `VectorStore`, and switching pgvector for Elasticsearch is mostly a dependency and a property.

**Main types:**
- `EmbeddingModel`: `float[] embed(String)`, `embed(List<String>)`, `dimensions()`.
- `Document`: text + `Map<String, Object>` metadata + ID (`getText()` in 1.0; older milestones used `getContent()`).
- `VectorStore`: `add(List<Document>)` (embeds for you, in batches), `delete(ids)` or `delete(filterExpression)`, `similaritySearch(SearchRequest)`.
- `SearchRequest.builder().query(q).topK(5).similarityThreshold(0.55).filterExpression("customer == 'ACME' && year >= 2025")`: the filter language supports `==`, `!=`, `<`, `>`, `in`, `nin`, `&&`, `||`, `NOT`, and is translated to each store's native filter.
- ETL: `DocumentReader` (`TikaDocumentReader`, `PagePdfDocumentReader`, `JsonReader`, `TextReader`) → `DocumentTransformer` (`TokenTextSplitter`, `KeywordMetadataEnricher`, `SummaryMetadataEnricher`) → `DocumentWriter` (the vector store).
- Advisors: `QuestionAnswerAdvisor` (simple: search with the user's text, add the results to the prompt); `RetrievalAugmentationAdvisor` (modular: query transformers, expanders, a `DocumentRetriever`, a `DocumentJoiner`, a query augmenter).

// FROM MEMORY, NOT RUN ON THE BOX (no Spring AI, no database, no model here). Spring AI 1.0-style API; check the current docs.
// pom.xml: spring-ai-starter-model-openai (or -ollama), spring-ai-starter-vector-store-pgvector, spring-ai-tika-document-reader,
//          spring-ai-advisors-vector-store (QuestionAnswerAdvisor), spring-ai-rag (RetrievalAugmentationAdvisor)
@Service
class ManualIngestor {                                                   // ETL: read -> split -> embed + store
    private final VectorStore store;
    ManualIngestor(VectorStore store) { this.store = store; }

    void ingest(Resource pdf, String customer, String docId) {
        List<Document> pages = new TikaDocumentReader(pdf).get();      // PDF/Word/HTML -> text Documents
        List<Document> chunks = new TokenTextSplitter(500, 200, 5, 10000, true).apply(pages);   // ~500-token chunks
        chunks.forEach(c -> c.getMetadata().putAll(Map.of("customer", customer, "docId", docId, "version", 3)));
        store.delete("docId == '" + docId + "'");                       // re-ingest = delete old chunks first (no duplicates)
        store.add(chunks);                                              // the store calls the EmbeddingModel in batches
    }
}

@Service
class ManualAssistant {
    private final ChatClient chat; private final VectorStore store;
    ManualAssistant(ChatClient.Builder builder, VectorStore store) {
        this.store = store;
        this.chat = builder
            .defaultSystem("Answer only from the context. If the context does not contain the answer, say you don't know. Cite [docId].")
            .defaultAdvisors(QuestionAnswerAdvisor.builder(store)
                .searchRequest(SearchRequest.builder().topK(5).similarityThreshold(0.55).build())
                .build())
            .build();
    }
    String ask(String question, String customer) {
        return chat.prompt()
            .user(question)
            .advisors(a -> a.param(QuestionAnswerAdvisor.FILTER_EXPRESSION, "customer == '" + customer + "'"))   // tenant filter
            .call()
            .content();
    }
    List<Document> searchOnly(String q, String customer) {             // retrieval without the LLM: great for tests and debugging
        return store.similaritySearch(SearchRequest.builder().query(q).topK(5).similarityThreshold(0.55)
            .filterExpression("customer == '" + customer + "' && version >= 2").build());
    }
}
// Never build the filter from raw user text (string concatenation = filter injection); take customer from the authenticated user,
// or use FilterExpressionBuilder: new FilterExpressionBuilder().eq("customer", customer).build()

// Advanced pipeline (spring-ai-rag), from memory:
// RetrievalAugmentationAdvisor.builder()
//     .queryTransformers(RewriteQueryTransformer.builder().chatClientBuilder(builder.build().mutate()).build())
//     .documentRetriever(VectorStoreDocumentRetriever.builder().vectorStore(store).similarityThreshold(0.5).topK(5).build())
//     .queryAugmenter(ContextualQueryAugmenter.builder().allowEmptyContext(false).build())   // no context -> polite "don't know"
//     .build();

// application.yml, from memory:
// spring.ai.openai.api-key: ${OPENAI_API_KEY}
// spring.ai.openai.embedding.options.model: text-embedding-3-small      # 1536 dimensions
// spring.ai.vectorstore.pgvector: { index-type: HNSW, distance-type: COSINE_DISTANCE, dimensions: 1536, initialize-schema: true }

**pgvector (PostgreSQL), from memory, not run on the box:**

```sql
-- FROM MEMORY, NOT RUN ON THE BOX (no PostgreSQL here). pgvector extension.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE TABLE vector_store (
  id        uuid PRIMARY KEY,
  content   text,
  metadata  jsonb,
  embedding vector(1536)                      -- must equal the embedding model's dimension
);
CREATE INDEX ON vector_store USING hnsw (embedding vector_cosine_ops);   -- HNSW index for cosine distance
CREATE INDEX ON vector_store ((metadata->>'customer'));                  -- for the tenant filter
-- operators: <-> Euclidean (L2) distance, <#> negative inner product, <=> cosine distance (1 - cosine similarity)
SELECT id, content, 1 - (embedding <=> :q) AS similarity
FROM vector_store
WHERE metadata->>'customer' = 'ACME'
ORDER BY embedding <=> :q                     -- ORDER BY the operator itself, or the index is not used
LIMIT 5;
SET hnsw.ef_search = 100;                      -- more candidates per search: better recall, slower (default 40)
```

**Elasticsearch as the vector store (from memory; Day 17 goes deeper):** a `dense_vector` field with `dims`, `index: true` and `similarity: cosine` (HNSW inside); a `knn` search with `k` and `num_candidates`; hybrid by combining a `match` query and `knn` (RRF is available as a retriever in recent versions). If your company already runs Elasticsearch (as many do for document search), adding vectors there avoids a new database.

**Gotchas specific to Spring AI:**
- The vector store's `dimensions` must equal the model's; a mismatch fails at insert or, worse, at schema creation with a default.
- `initialize-schema` is false by default in recent versions (from memory): create the table/index yourself (Flyway) in production.
- `add()` calls the embedding API: ingesting 100,000 chunks is 100,000 embeddings' worth of cost and rate limits; batch and run it as a job, not in a request thread.
- Filter strings built by concatenating user input are an injection risk; use `FilterExpressionBuilder` and take the tenant from the security context.

## 10. Evaluating RAG
> **In one line:** measure retrieval and answers separately with a golden set; most "the bot is wrong" bugs are retrieval bugs.
>
> **Picture:** a cooking contest scores the ingredients picked (retrieval) and the dish (answer) separately; a great chef can't fix rotten vegetables.

**Retrieval metrics** (the lab computes them; checked against Python on 2,000 random cases):
- **recall@k:** share of the relevant chunks found in the top k.
- **MRR (mean reciprocal rank):** the average of 1 / (rank of the first relevant chunk); 0 if none.
- **nDCG@k (binary):** DCG = Σ 1 / log₂(rank + 1) over relevant chunks in the top k, divided by the best possible DCG.

**Dry run:** ranked `[d4, d1, d7, d2]`, relevant `{d1, d2}`, k = 3.
1. recall@3: only d1 is in the top 3 → 1 / 2 = **0.5**.
2. Reciprocal rank: the first relevant is at rank 2 → **0.5**.
3. DCG@3 = 1 / log₂(3) = 0.6309; ideal DCG = 1/log₂2 + 1/log₂3 = 1 + 0.6309 = 1.6309; nDCG@3 = **0.3869**.
4. Corners: no relevant chunks at all → the lab returns 0 for all three (real tools may skip the question); k larger than the list → only the list counts.

**Answer metrics:** **faithfulness** (every claim supported by the context), **answer relevance**, **context precision**; scored by people on a sample and by an "LLM as judge" at scale (tools such as Ragas, from memory). Track "I don't know" rates too: too many = retrieval misses; too few = guessing.

**Golden set:** 50–200 real questions (from support tickets), each with the correct chunk IDs and a reference answer; run it in CI on every change of chunking, model, k, threshold or prompt.

## 11. RAG in production
> **In one line:** the index is a copy of your documents that must stay fresh, permissioned, versioned and cheap.
>
> **Picture:** a library catalogue: new books, removed books, restricted shelves, and a reprint of every card when you change the catalogue system.

- **Updates:** on a document change, delete its old chunks by `docId` and add the new ones (or use stable chunk IDs = hash of docId + position, and upsert). Without this you get duplicates and stale answers.
- **Deletes and GDPR/DPDP requests:** delete chunks and vectors too; vectors of personal data are personal data.
- **Permissions / multi-tenancy:** store `tenant`/`acl` metadata on every chunk and filter in the search; or one index per tenant for strict isolation. Never rely on the prompt ("don't show other customers' data").
- **Re-indexing:** a new embedding model or chunking = build a new index next to the old one, switch reads (blue/green), then drop the old.
- **Latency budget (typical, from experience, not measured here):** embed the question 20–100 ms, search 5–50 ms, rerank 50–300 ms, the model 1–10 s; streaming hides most of it.
- **Caching:** cache question embeddings and answers for frequent questions (with tenant in the key).
- **Observability:** log the question, the retrieved IDs and scores, the prompt size, the answer and the citations; this is how you debug "why did it say that?".

## 12. The lab: hashed embeddings, chunking, BM25, hybrid search, metrics, packing and IVF

```java
import java.nio.charset.StandardCharsets; import java.util.*; import java.util.regex.*;
// Dev Essentials Day 7 lab: chunking, hashing-trick "embeddings", cosine top-k, BM25, hybrid search with RRF, retrieval metrics,
// prompt packing and an IVF approximate index. No libraries. "java RagLab.java" prints the demo; "java RagLab.java dump" writes random cases.
public class RagLab {
    static final Set<String> STOP = Set.of("a", "an", "the", "is", "are", "of", "to", "in", "on", "for", "and", "or", "how", "do", "i", "my",
            "when", "can", "what", "after", "before", "by", "as", "it", "be", "with", "from", "each", "them", "this", "that", "long", "up");
    static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");      // letters, combining marks (Tamil vowel signs) and digits

    static List<String> tokens(String s) {
        List<String> out = new ArrayList<>(); Matcher m = WORD.matcher(s.toLowerCase(Locale.ROOT));
        while (m.find()) { String w = m.group(); if (!STOP.contains(w)) out.add(w); }
        return out;
    }
    static List<String> naiveTokens(String s) {                               // the common bug: Character.isLetterOrDigit drops Tamil vowel signs
        List<String> out = new ArrayList<>(); StringBuilder b = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(c)) b.append(c); else if (b.length() > 0) { out.add(b.toString()); b.setLength(0); }
        }
        if (b.length() > 0) out.add(b.toString());
        return out;
    }
    static int fnv(String s) {                                                // FNV-1a, 32 bits, over the UTF-8 bytes
        int h = 0x811c9dc5;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) { h ^= (b & 0xff); h *= 0x01000193; }
        return h;
    }
    static void add(double[] v, String f, double w) {
        int h = fnv(f); int i = Integer.remainderUnsigned(h, v.length); v[i] += ((h >>> 16) & 1) == 0 ? w : -w;
    }
    static double[] embed(String text, int dim) {                             // feature hashing: words (weight 1) + boundary-marked trigrams (0.5)
        double[] v = new double[dim];
        for (String t : tokens(text)) {
            add(v, t, 1.0); String p = "#" + t + "#";
            for (int i = 0; i + 3 <= p.length(); i++) add(v, p.substring(i, i + 3), 0.5);
        }
        return normalize(v);
    }
    static double[] normalize(double[] v) {
        double s = 0; for (double x : v) s += x * x; double n = Math.sqrt(s); double[] o = new double[v.length];
        if (n == 0) return o;
        for (int i = 0; i < v.length; i++) o[i] = v[i] / n;
        return o;
    }
    static double dot(double[] a, double[] b) { double s = 0; for (int i = 0; i < a.length; i++) s += a[i] * b[i]; return s; }
    static double cosine(double[] a, double[] b) {
        double na = Math.sqrt(dot(a, a)), nb = Math.sqrt(dot(b, b));
        return na == 0 || nb == 0 ? 0 : dot(a, b) / (na * nb);                // a zero vector is similar to nothing
    }
    static long key(double s) { return Math.round(s * 1e9); }                 // compare scores at 9 decimals so float noise never decides the order

    // top-k by cosine with a size-k min-heap: the worst kept item is at the head; ties go to the lower id
    static List<Integer> topK(double[][] docs, double[] q, int k) {
        long[] sc = new long[docs.length]; for (int i = 0; i < docs.length; i++) sc[i] = key(cosine(docs[i], q));
        Comparator<Integer> worstFirst = (x, y) -> sc[x] != sc[y] ? Long.compare(sc[x], sc[y]) : Integer.compare(y, x);
        PriorityQueue<Integer> heap = new PriorityQueue<>(worstFirst);
        for (int i = 0; i < docs.length; i++) { heap.offer(i); if (heap.size() > k) heap.poll(); }
        List<Integer> out = new ArrayList<>(heap); out.sort(worstFirst.reversed()); return out;
    }
    // word windows of size w with overlap o: starts 0, w-o, 2(w-o), ... and the last window reaches the end
    static List<int[]> chunk(int n, int w, int o) {
        if (w <= 0 || o < 0 || o >= w) throw new IllegalArgumentException("need 0 <= overlap < size");
        List<int[]> out = new ArrayList<>();
        for (int s = 0; n > 0; s += w - o) { out.add(new int[]{s, Math.min(n, s + w)}); if (s + w >= n) break; }
        return out;
    }
    // BM25 (Lucene's idf), unique query terms; returns ids with score > 0, best first, ties to the lower id
    static List<double[]> bm25(List<List<String>> docs, List<String> query, double k1, double b) {
        int n = docs.size(); double avg = docs.stream().mapToInt(List::size).average().orElse(0);
        Map<String, Integer> df = new HashMap<>();
        for (List<String> d : docs) for (String t : new HashSet<>(d)) df.merge(t, 1, Integer::sum);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<String> d = docs.get(i); Map<String, Integer> tf = new HashMap<>(); for (String t : d) tf.merge(t, 1, Integer::sum);
            double s = 0;
            for (String t : new LinkedHashSet<>(query)) {
                int f = tf.getOrDefault(t, 0); if (f == 0) continue; int m = df.get(t);
                double idf = Math.log(1 + (n - m + 0.5) / (m + 0.5));
                s += idf * f * (k1 + 1) / (f + k1 * (1 - b + b * d.size() / avg));
            }
            if (s > 0) out.add(new double[]{i, s});
        }
        out.sort((x, y) -> key(x[1]) != key(y[1]) ? Long.compare(key(y[1]), key(x[1])) : Double.compare(x[0], y[0]));
        return out;
    }
    // Reciprocal Rank Fusion: score(d) = sum over lists of 1 / (k + rank), rank from 1
    static List<Integer> rrf(List<List<Integer>> lists, int k) {
        Map<Integer, Double> s = new HashMap<>();
        for (List<Integer> l : lists) for (int r = 0; r < l.size(); r++) s.merge(l.get(r), 1.0 / (k + r + 1), Double::sum);
        List<Integer> ids = new ArrayList<>(s.keySet());
        ids.sort((x, y) -> key(s.get(x)) != key(s.get(y)) ? Long.compare(key(s.get(y)), key(s.get(x))) : Integer.compare(x, y));
        return ids;
    }
    static double recallAt(List<Integer> ranked, Set<Integer> rel, int k) {
        long hit = ranked.stream().limit(k).filter(rel::contains).count(); return rel.isEmpty() ? 0 : (double) hit / rel.size();
    }
    static double rr(List<Integer> ranked, Set<Integer> rel) {
        for (int i = 0; i < ranked.size(); i++) if (rel.contains(ranked.get(i))) return 1.0 / (i + 1);
        return 0;
    }
    static double ndcgAt(List<Integer> ranked, Set<Integer> rel, int k) {
        double dcg = 0, idcg = 0;
        for (int i = 0; i < Math.min(k, ranked.size()); i++) if (rel.contains(ranked.get(i))) dcg += 1 / (Math.log(i + 2) / Math.log(2));
        for (int i = 0; i < Math.min(k, rel.size()); i++) idcg += 1 / (Math.log(i + 2) / Math.log(2));
        return idcg == 0 ? 0 : dcg / idcg;
    }
    static String ids(List<Integer> l) { StringJoiner j = new StringJoiner(","); l.forEach(x -> j.add("d" + x)); return j.toString(); }
    static String nums(List<Integer> l) { StringJoiner j = new StringJoiner(","); l.forEach(x -> j.add("" + x)); return j.toString(); }

    static final String[] DOCS = {
        "A bill of lading (BL) is the contract of carriage issued by the carrier when cargo is loaded on the vessel.",
        "A delivery order (DO) lets the consignee collect the container from the terminal after charges are paid.",
        "Demurrage is charged when a container stays in the port terminal beyond the free days.",
        "Detention is charged when the consignee keeps the container outside the terminal beyond the free days.",
        "To cancel a booking before the cut-off, the shipper sends a cancellation request and no fee is charged.",
        "The vessel schedule lists the estimated time of arrival (ETA) and departure (ETD) for each port call.",
        "Invoices are published to the DMS after the voyage is closed, and customers download them as PDF files.",
        "Password reset links expire after 30 minutes for security."};
    static final String[][] QUERIES = {
        {"how long are the free days before demurrage in port", "2"}, {"how do I terminate a reservation", "4"},
        {"when can the consignee pick up the container", "1"}, {"ETA of the ship", "5"}, {"download invoice pdf", "6"},
        {"who issues the BL", "0"}};

    public static void main(String[] a) {
        if (a.length > 0 && a[0].equals("dump")) { dump(); return; }
        System.out.println("== 1. Tokens: Character.isLetterOrDigit vs a Unicode regex ==");
        String ta = "கப்பல் வந்தது, invoice-2026 ready";
        System.out.println("text: " + ta);
        System.out.println("isLetterOrDigit: " + naiveTokens(ta));
        System.out.println("[\\p{L}\\p{M}\\p{N}]+: " + tokens(ta));
        System.out.println("\n== 2. Chunking 23 words, size 10, overlap 3 ==");
        for (int[] c : chunk(23, 10, 3)) System.out.print("[" + c[0] + "," + c[1] + ") ");
        System.out.println("\nsize 10, overlap 0 on 20 words: " + chunk(20, 10, 0).stream().map(c -> "[" + c[0] + "," + c[1] + ")").toList());
        try { chunk(20, 10, 10); } catch (IllegalArgumentException e) { System.out.println("size 10, overlap 10: " + e.getMessage()); }
        System.out.println("\n== 3. Similarity basics (64-dim hashed vectors) ==");
        double[] e1 = embed("invoice", 64), e2 = embed("invoices", 64), e3 = embed("container", 64);
        System.out.printf("cos(invoice, invoices) = %.4f, cos(invoice, container) = %.4f, cos(x, zero vector) = %.1f%n", cosine(e1, e2), cosine(e1, e3), cosine(e1, new double[64]));
        double[] p = {3, 4}, q = {6, 8}, r = {1, 0};
        System.out.printf("dot([3,4],[6,8]) = %.0f but cosine = %.4f; dot([3,4],[1,0]) = %.0f, cosine = %.4f%n", dot(p, q), cosine(p, q), dot(p, r), cosine(p, r));
        System.out.println("\n== 4. Search the 8 shipping notes: BM25 vs vectors vs hybrid (RRF, k = 60) ==");
        List<List<String>> toks = new ArrayList<>(); double[][] vec = new double[DOCS.length][];
        for (int i = 0; i < DOCS.length; i++) { toks.add(tokens(DOCS[i])); vec[i] = embed(DOCS[i], 256); }
        double[][] tot = new double[3][3];
        for (String[] qq : QUERIES) {
            Set<Integer> rel = Set.of(Integer.parseInt(qq[1]));
            List<Integer> kw = bm25(toks, tokens(qq[0]), 1.2, 0.75).stream().map(x -> (int) x[0]).toList();
            List<Integer> vs = topK(vec, embed(qq[0], 256), DOCS.length);
            List<Integer> hy = rrf(List.of(kw, vs.subList(0, 5)), 60);
            System.out.printf("%-52s want d%s | BM25 %-14s | vector %-14s | hybrid %s%n", "\"" + qq[0] + "\"", qq[1],
                    ids(kw.subList(0, Math.min(3, kw.size()))), ids(vs.subList(0, 3)), ids(hy.subList(0, Math.min(3, hy.size()))));
            List<List<Integer>> all = List.of(kw, vs, hy);
            for (int m = 0; m < 3; m++) { tot[m][0] += recallAt(all.get(m), rel, 3); tot[m][1] += rr(all.get(m), rel); tot[m][2] += ndcgAt(all.get(m), rel, 3); }
        }
        String[] nm = {"BM25", "vector", "hybrid"};
        for (int m = 0; m < 3; m++) System.out.printf("%-6s recall@3 %.3f  MRR %.3f  nDCG@3 %.3f%n", nm[m], tot[m][0] / 6, tot[m][1] / 6, tot[m][2] / 6);
        System.out.println("\n== 5. BM25 scores for \"demurrage free days port\" ==");
        for (double[] x : bm25(toks, tokens("demurrage free days port"), 1.2, 0.75)) System.out.printf("d%d %.4f  ", (int) x[0], x[1]);
        System.out.println();
        System.out.println("\n== 6. Pack the prompt: top chunks until a 40-word budget ==");
        List<Integer> best = rrf(List.of(bm25(toks, tokens("consignee container charges free days"), 1.2, 0.75).stream().map(x -> (int) x[0]).toList(),
                topK(vec, embed("consignee container charges free days", 256), 5)), 60);
        int used = 0; StringBuilder ctx = new StringBuilder();
        for (int id : best) {
            int w = DOCS[id].split("\\s+").length;
            if (used + w > 40) { System.out.println("skip d" + id + " (" + w + " words, would make " + (used + w) + ")"); continue; }
            used += w; ctx.append("[d").append(id).append("] ").append(DOCS[id]).append('\n');
        }
        System.out.print(ctx); System.out.println("words used: " + used + " of 40");
        System.out.println("\n== 7. IVF approximate search: 2,000 random unit vectors (16-dim), 16 lists, 50 queries, top-10 ==");
        double[][][] ivf = ivfData(); double[][] cen = kmeans(ivf[0], 16, 10); int[] asg = assign(ivf[0], cen);
        int[] sizes = new int[16]; for (int x : asg) sizes[x]++;
        System.out.println("list sizes: " + Arrays.toString(sizes));
        for (int np : new int[]{1, 2, 4, 8, 16}) { double[] rs = ivfRecall(ivf[0], ivf[1], cen, asg, np); System.out.printf("nprobe %2d: recall@10 %.3f, scanned %.1f%% of vectors%n", np, rs[0], rs[1]); }
    }
    static double[][][] ivfData() {
        Random g = new Random(1707); double[][] v = new double[2000][16], q = new double[50][16];
        for (double[] x : v) { for (int i = 0; i < 16; i++) x[i] = g.nextGaussian(); System.arraycopy(normalize(x), 0, x, 0, 16); }
        for (double[] x : q) { for (int i = 0; i < 16; i++) x[i] = g.nextGaussian(); System.arraycopy(normalize(x), 0, x, 0, 16); }
        return new double[][][]{v, q};
    }
    static int[] assign(double[][] v, double[][] c) {
        int[] a = new int[v.length];
        for (int i = 0; i < v.length; i++) { int b = 0; for (int j = 1; j < c.length; j++) if (dot(v[i], c[j]) > dot(v[i], c[b])) b = j; a[i] = b; }
        return a;
    }
    static double[][] kmeans(double[][] v, int k, int iters) {                // spherical k-means; starts from the first k vectors
        double[][] c = new double[k][]; for (int j = 0; j < k; j++) c[j] = v[j].clone();
        for (int it = 0; it < iters; it++) {
            int[] a = assign(v, c); double[][] s = new double[k][v[0].length]; int[] n = new int[k];
            for (int i = 0; i < v.length; i++) { n[a[i]]++; for (int d = 0; d < v[0].length; d++) s[a[i]][d] += v[i][d]; }
            for (int j = 0; j < k; j++) if (n[j] > 0) c[j] = normalize(s[j]);   // an empty list keeps its old centre
        }
        return c;
    }
    static double[] ivfRecall(double[][] v, double[][] qs, double[][] c, int[] a, int nprobe) {
        double rec = 0, scanned = 0;
        for (double[] q : qs) {
            List<Integer> exact = topK(v, q, 10);
            Integer[] order = new Integer[c.length]; for (int j = 0; j < c.length; j++) order[j] = j;
            Arrays.sort(order, (x, y) -> dot(q, c[x]) != dot(q, c[y]) ? Double.compare(dot(q, c[y]), dot(q, c[x])) : Integer.compare(x, y));
            Set<Integer> probe = new HashSet<>(Arrays.asList(order).subList(0, nprobe)); List<Integer> cand = new ArrayList<>();
            for (int i = 0; i < v.length; i++) if (probe.contains(a[i])) cand.add(i);
            double[][] sub = new double[cand.size()][]; for (int i = 0; i < sub.length; i++) sub[i] = v[cand.get(i)];
            Set<Integer> got = new HashSet<>(); for (int i : topK(sub, q, 10)) got.add(cand.get(i));
            rec += exact.stream().filter(got::contains).count() / 10.0; scanned += 100.0 * cand.size() / v.length;
        }
        return new double[]{rec / qs.length, scanned / qs.length};
    }

    // ---- random cases for the independent Python check (seed 1707) ----
    static final String[] VOCAB = {"bill", "lading", "container", "containers", "port", "vessel", "invoice", "invoices", "demurrage", "free", "days",
            "booking", "cancel", "the", "of", "ETA", "Cargo", "கப்பல்", "சரக்கு", "வணக்கம்", "2026", "x1"};
    static void dump() {
        Random g = new Random(1707); StringBuilder o = new StringBuilder();
        for (int c = 0; c < 2000; c++) {                                       // EMB: text -> nonzero coordinates of the 32-dim vector
            StringJoiner t = new StringJoiner(g.nextBoolean() ? " " : ", "); int n = g.nextInt(6);
            for (int i = 0; i < n; i++) t.add(VOCAB[g.nextInt(VOCAB.length)]);
            double[] v = embed(t.toString(), 32); StringJoiner e = new StringJoiner(" ");
            for (int i = 0; i < 32; i++) if (v[i] != 0) e.add(i + ":" + v[i]);
            o.append("EMB|").append(t).append('|').append(e).append('\n');
        }
        for (int c = 0; c < 2000; c++) {                                       // CHUNK: n w o -> starts and ends
            int n = g.nextInt(60), w = 1 + g.nextInt(12), ov = g.nextInt(w); StringJoiner e = new StringJoiner(" ");
            for (int[] x : chunk(n, w, ov)) e.add(x[0] + "-" + x[1]);
            o.append("CHUNK|").append(n).append(' ').append(w).append(' ').append(ov).append('|').append(e).append('\n');
        }
        for (int c = 0; c < 2000; c++) {                                       // TOPK: small integer vectors, with scaled copies and zero vectors
            int dim = 2 + g.nextInt(4), n = 1 + g.nextInt(25), k = 1 + g.nextInt(6); double[][] d = new double[n][dim]; double[] q = new double[dim];
            for (int i = 0; i < n; i++) {
                if (i > 0 && g.nextInt(5) == 0) { int s = 1 + g.nextInt(3), j = g.nextInt(i); for (int x = 0; x < dim; x++) d[i][x] = d[j][x] * s; }
                else if (g.nextInt(12) == 0) { /* zero vector */ }
                else for (int x = 0; x < dim; x++) d[i][x] = g.nextInt(7) - 3;
            }
            for (int x = 0; x < dim; x++) q[x] = g.nextInt(7) - 3;
            StringJoiner in = new StringJoiner(";"); for (double[] r : d) in.add(vecStr(r));
            o.append("TOPK|").append(k).append(' ').append(vecStr(q)).append(' ').append(in).append('|').append(nums(topK(d, q, k))).append('\n');
        }
        String[] small = {"port", "vessel", "free", "days", "demurrage", "container", "booking", "cancel", "fee"};
        for (int c = 0; c < 2000; c++) {                                       // BM25: docs and a query over a small vocabulary
            int n = 1 + g.nextInt(8); List<List<String>> docs = new ArrayList<>(); StringJoiner in = new StringJoiner(";");
            for (int i = 0; i < n; i++) { List<String> d = new ArrayList<>(); int L = g.nextInt(9); for (int j = 0; j < L; j++) d.add(small[g.nextInt(small.length)]); docs.add(d); in.add(String.join(" ", d)); }
            List<String> q = new ArrayList<>(); int L = 1 + g.nextInt(4); for (int j = 0; j < L; j++) q.add(small[g.nextInt(small.length)]);
            StringJoiner e = new StringJoiner(" "); for (double[] x : bm25(docs, q, 1.2, 0.75)) e.add((int) x[0] + ":" + x[1]);
            o.append("BM25|").append(String.join(" ", q)).append('#').append(in).append('|').append(e).append('\n');
        }
        for (int c = 0; c < 2000; c++) {                                       // RRF: two or three rankings of ids 0..9
            int m = 2 + g.nextInt(2); List<List<Integer>> ls = new ArrayList<>(); StringJoiner in = new StringJoiner(";");
            for (int i = 0; i < m; i++) { List<Integer> ids = new ArrayList<>(); for (int x = 0; x < 10; x++) ids.add(x); Collections.shuffle(ids, g); ls.add(ids.subList(0, g.nextInt(7))); in.add(nums(ls.get(i))); }
            int k = new int[]{1, 10, 60}[g.nextInt(3)];
            o.append("RRF|").append(k).append('#').append(in).append('|').append(nums(rrf(ls, k))).append('\n');
        }
        for (int c = 0; c < 2000; c++) {                                       // METRIC: a ranking, a relevant set and k
            List<Integer> ids = new ArrayList<>(); for (int x = 0; x < 12; x++) ids.add(x); Collections.shuffle(ids, g);
            List<Integer> ranked = ids.subList(0, g.nextInt(11)); Set<Integer> rel = new TreeSet<>(); int r = g.nextInt(5);
            for (int x = 0; x < r; x++) rel.add(g.nextInt(12)); int k = 1 + g.nextInt(8);
            o.append("METRIC|").append(k).append('#').append(nums(ranked)).append('#').append(nums(new ArrayList<>(rel))).append('|')
             .append(recallAt(ranked, rel, k)).append(' ').append(rr(ranked, rel)).append(' ').append(ndcgAt(ranked, rel, k)).append('\n');
        }
        double[][][] ivf = ivfData(); double[][] cen = kmeans(ivf[0], 16, 10); int[] asg = assign(ivf[0], cen);
        for (double[] x : ivf[0]) o.append("IVFV|").append(vecStr(x)).append('\n');
        for (double[] x : ivf[1]) o.append("IVFQ|").append(vecStr(x)).append('\n');
        o.append("IVFA|").append(Arrays.toString(asg).replaceAll("[\\[\\] ]", "")).append('\n');
        for (int np : new int[]{1, 2, 4, 8, 16}) { double[] rs = ivfRecall(ivf[0], ivf[1], cen, asg, np); o.append("IVFR|").append(np).append('|').append(rs[0]).append(' ').append(rs[1]).append('\n'); }
        System.out.print(o);
    }
    static String vecStr(double[] v) { StringJoiner j = new StringJoiner(","); for (double x : v) j.add(x == Math.rint(x) && Math.abs(x) < 1e6 ? "" + (long) x : "" + x); return j.toString(); }
}
```

Real output (JDK 21):

```text
== 1. Tokens: Character.isLetterOrDigit vs a Unicode regex ==
text: கப்பல் வந்தது, invoice-2026 ready
isLetterOrDigit: [கப, பல, வந, தத, invoice, 2026, ready]
[\p{L}\p{M}\p{N}]+: [கப்பல், வந்தது, invoice, 2026, ready]

== 2. Chunking 23 words, size 10, overlap 3 ==
[0,10) [7,17) [14,23) 
size 10, overlap 0 on 20 words: [[0,10), [10,20)]
size 10, overlap 10: need 0 <= overlap < size

== 3. Similarity basics (64-dim hashed vectors) ==
cos(invoice, invoices) = 0.5604, cos(invoice, container) = 0.1538, cos(x, zero vector) = 0.0
dot([3,4],[6,8]) = 50 but cosine = 1.0000; dot([3,4],[1,0]) = 3, cosine = 0.6000

== 4. Search the 8 shipping notes: BM25 vs vectors vs hybrid (RRF, k = 60) ==
"how long are the free days before demurrage in port" want d2 | BM25 d2,d3,d5       | vector d2,d3,d5       | hybrid d2,d3,d5
"how do I terminate a reservation"                   want d4 | BM25                | vector d3,d1,d2       | hybrid d3,d1,d2
"when can the consignee pick up the container"       want d1 | BM25 d1,d3,d2       | vector d1,d3,d2       | hybrid d1,d3,d2
"ETA of the ship"                                    want d5 | BM25 d5             | vector d5,d4,d7       | hybrid d5,d4,d7
"download invoice pdf"                               want d6 | BM25 d6             | vector d6,d7,d1       | hybrid d6,d7,d1
"who issues the BL"                                  want d0 | BM25 d0             | vector d0,d7,d3       | hybrid d0,d7,d3
BM25   recall@3 0.833  MRR 0.833  nDCG@3 0.833
vector recall@3 0.833  MRR 0.867  nDCG@3 0.833
hybrid recall@3 0.833  MRR 0.867  nDCG@3 0.833

== 5. BM25 scores for "demurrage free days port" ==
d2 5.7585  d3 2.5079  d5 1.2032  

== 6. Pack the prompt: top chunks until a 40-word budget ==
skip d2 (15 words, would make 48)
skip d0 (21 words, would make 54)
skip d4 (18 words, would make 51)
[d3] Detention is charged when the consignee keeps the container outside the terminal beyond the free days.
[d1] A delivery order (DO) lets the consignee collect the container from the terminal after charges are paid.
words used: 33 of 40

== 7. IVF approximate search: 2,000 random unit vectors (16-dim), 16 lists, 50 queries, top-10 ==
list sizes: [122, 117, 122, 120, 125, 135, 118, 128, 116, 143, 135, 102, 129, 131, 115, 142]
nprobe  1: recall@10 0.336, scanned 6.3% of vectors
nprobe  2: recall@10 0.546, scanned 12.7% of vectors
nprobe  4: recall@10 0.776, scanned 25.1% of vectors
nprobe  8: recall@10 0.962, scanned 50.0% of vectors
nprobe 16: recall@10 1.000, scanned 100.0% of vectors
```

**Reading the output:**
- Part 1: the real Tamil tokenizer bug and its fix (Section 3.5).
- Part 2: the chunking dry run (Section 4).
- Part 3: shared word pieces give `invoice`/`invoices` 0.5604; dot product vs cosine (Section 3.1).
- Part 4: the tiny search comparison: everything finds the notes that share words; nothing finds "terminate a reservation" (Section 6.3). The metric rows are averages over the 6 queries.
- Part 5: the BM25 dry run of Section 6.1.
- Part 6: prompt packing by a word budget (Section 8).
- Part 7: the IVF recall table (Section 5.2).

**The independent check (Python, different methods):**

```python
# Independent Python check of RagLab's dump (seed 1707). Different methods: unicodedata categories for words, numpy for cosine,
# heapq.nsmallest-free full sort for top-k, collections.Counter for BM25, sorted() for RRF, numpy k-means for IVF.
import sys, math, unicodedata, collections
import numpy as np
STOP = set("a an the is are of to in on for and or how do i my when can what after before by as it be with from each them this that long up".split())
def words(s):
    out, cur = [], ''
    for ch in s.lower():
        if unicodedata.category(ch)[0] in 'LMN': cur += ch
        else:
            if cur: out.append(cur)
            cur = ''
    if cur: out.append(cur)
    return [w for w in out if w not in STOP]
def fnv(s):
    h = 0x811c9dc5
    for b in s.encode('utf-8'): h = ((h ^ b) * 0x01000193) & 0xffffffff
    return h
def embed(text, dim):
    v = np.zeros(dim)
    for t in words(text):
        feats = [(t, 1.0)] + [(('#' + t + '#')[i:i + 3], 0.5) for i in range(len(t))]
        for f, w in feats: h = fnv(f); v[h % dim] += w if (h >> 16) & 1 == 0 else -w
    n = np.linalg.norm(v); return v / n if n else v
def key(s): return math.floor(s * 1e9 + 0.5)
def cos(a, b):
    na, nb = np.linalg.norm(a), np.linalg.norm(b); return 0.0 if na == 0 or nb == 0 else float(a @ b / (na * nb))
def topk(D, q, k):
    return sorted(range(len(D)), key=lambda i: (-key(cos(D[i], q)), i))[:k]
def chunk(n, w, o):
    out, s = [], 0
    while n > 0:
        out.append((s, min(n, s + w)))
        if s + w >= n: break
        s += w - o
    return out
def bm25(docs, q, k1=1.2, b=0.75):
    N = len(docs); avg = sum(map(len, docs)) / N; df = collections.Counter(t for d in docs for t in set(d)); res = []
    for i, d in enumerate(docs):
        tf = collections.Counter(d); s = 0.0
        for t in dict.fromkeys(q):
            if tf[t]: s += math.log(1 + (N - df[t] + 0.5) / (df[t] + 0.5)) * tf[t] * (k1 + 1) / (tf[t] + k1 * (1 - b + b * len(d) / avg))
        if s > 0: res.append((i, s))
    return sorted(res, key=lambda x: (-key(x[1]), x[0]))
def rrf(lists, k):
    s = collections.defaultdict(float)
    for l in lists:
        for r, d in enumerate(l, 1): s[d] += 1 / (k + r)
    return sorted(s, key=lambda d: (-key(s[d]), d))
def metrics(k, ranked, rel):
    rec = len(set(ranked[:k]) & rel) / len(rel) if rel else 0.0
    rr = next((1 / (i + 1) for i, d in enumerate(ranked) if d in rel), 0.0)
    dcg = sum(1 / math.log2(i + 2) for i, d in enumerate(ranked[:k]) if d in rel); idcg = sum(1 / math.log2(i + 2) for i in range(min(k, len(rel))))
    return [rec, rr, dcg / idcg if idcg else 0.0]
ints = lambda s: [int(x) for x in s.split(',')] if s else []
close = lambda a, b: len(a) == len(b) and all(abs(x - y) <= 1e-9 for x, y in zip(a, b))
bad = collections.Counter(); seen = collections.Counter(); V, Q, A, R = [], [], None, {}
for line in open(sys.argv[1], encoding='utf-8'):
    kind, inp, *rest = line.rstrip('\n').split('|'); out = rest[0] if rest else ''
    if kind in ('IVFV', 'IVFQ'): (V if kind == 'IVFV' else Q).append([float(x) for x in inp.split(',')]); continue
    if kind == 'IVFA': A = ints(inp); continue
    if kind == 'IVFR': R[int(inp)] = [float(x) for x in out.split()]; continue
    seen[kind] += 1
    if kind == 'EMB':
        v = embed(inp, 32); got = {int(p.split(':')[0]): float(p.split(':')[1]) for p in out.split()} if out else {}
        ok = set(got) == set(np.nonzero(v)[0].tolist()) and all(abs(got[i] - v[i]) <= 1e-12 for i in got)
    elif kind == 'CHUNK':
        n, w, o = map(int, inp.split()); ok = out == ' '.join(f'{a}-{b}' for a, b in chunk(n, w, o))
    elif kind == 'TOPK':
        k, q, D = inp.split(' '); D = [np.array(ints(r), float) for r in D.split(';')]
        ok = ints(out) == topk(D, np.array(ints(q), float), int(k))
    elif kind == 'BM25':
        q, D = inp.split('#'); D = [d.split() for d in D.split(';')]; exp = bm25(D, q.split())
        got = [(int(p.split(':')[0]), float(p.split(':')[1])) for p in out.split()]
        ok = [i for i, _ in got] == [i for i, _ in exp] and close([s for _, s in got], [s for _, s in exp])
    elif kind == 'RRF':
        k, L = inp.split('#'); ok = ints(out) == rrf([ints(x) for x in L.split(';')], int(k))
    elif kind == 'METRIC':
        k, r, rel = inp.split('#'); ok = close([float(x) for x in out.split()], metrics(int(k), ints(r), set(ints(rel))))
    if not ok: bad[kind] += 1
for kind in ['EMB', 'CHUNK', 'TOPK', 'BM25', 'RRF', 'METRIC']: print(f'{kind}: {bad[kind]} of {seen[kind]} differ')
# IVF with numpy: spherical k-means from the first 16 vectors, 10 rounds; then exact vs probed top-10
V, Q = np.array(V), np.array(Q); C = V[:16].copy()
for _ in range(10):
    a = np.argmax(V @ C.T, axis=1)
    for j in range(16):
        m = V[a == j]
        if len(m): s = m.sum(axis=0); C[j] = s / np.linalg.norm(s)
a = np.argmax(V @ C.T, axis=1); print('IVF assignments:', int((a != np.array(A)).sum()), 'of', len(A), 'differ')
for npb, (rec_j, scan_j) in R.items():
    rec = scan = 0.0
    for q in Q:
        ex = set(np.argsort(-(V @ q), kind='stable')[:10].tolist()); lists = np.argsort(-(C @ q), kind='stable')[:npb]
        cand = np.nonzero(np.isin(a, lists))[0]; got = set(cand[np.argsort(-(V[cand] @ q), kind='stable')[:10]].tolist())
        rec += len(ex & got) / 10; scan += 100 * len(cand) / len(V)
    print(f'IVF nprobe {npb}: Java recall {rec_j:.3f} scanned {scan_j:.1f}% | numpy recall {rec / len(Q):.3f} scanned {scan / len(Q):.1f}%', 'same' if abs(rec / len(Q) - rec_j) < 1e-9 and abs(scan / len(Q) - scan_j) < 1e-9 else 'DIFFER')

# testtest.py
# test of the test: damage 20 outputs of each kind and check that xcheck.py reports exactly 20 differences per kind
import sys, random, subprocess, collections
R = random.Random(77); L = open(sys.argv[1], encoding='utf-8').read().split('\n'); by = collections.defaultdict(list)
for i, l in enumerate(L):
    k = l.split('|')[0]
    if k in ('EMB', 'CHUNK', 'TOPK', 'BM25', 'RRF', 'METRIC'): by[k].append(i)
for k, idx in by.items():
    for i in R.sample(idx, 20):
        a, b, c = L[i].split('|')
        if k == 'METRIC': c = ' '.join([str(float(c.split()[0]) + 0.5)] + c.split()[1:])
        else: c = c + {'EMB': ' 31:9.0', 'CHUNK': ' 0-1', 'TOPK': ',99', 'BM25': ' 99:1.0', 'RRF': ',99'}[k]
        L[i] = '|'.join([a, b, c])
open('/tmp/d07bad.txt', 'w', encoding='utf-8').write('\n'.join(L))
out = subprocess.run([sys.executable, 'xcheck.py', '/tmp/d07bad.txt'], capture_output=True, text=True).stdout
print('test of the test:', '; '.join(l.split(' of ')[0] for l in out.split('\n') if ' differ' in l and not l.startswith('IVF')))
```

Real output:

```text
EMB: 0 of 2000 differ
CHUNK: 0 of 2000 differ
TOPK: 0 of 2000 differ
BM25: 0 of 2000 differ
RRF: 0 of 2000 differ
METRIC: 0 of 2000 differ
IVF assignments: 0 of 2000 differ
IVF nprobe 1: Java recall 0.336 scanned 6.3% | numpy recall 0.336 scanned 6.3% same
IVF nprobe 2: Java recall 0.546 scanned 12.7% | numpy recall 0.546 scanned 12.7% same
IVF nprobe 4: Java recall 0.776 scanned 25.1% | numpy recall 0.776 scanned 25.1% same
IVF nprobe 8: Java recall 0.962 scanned 50.0% | numpy recall 0.962 scanned 50.0% same
IVF nprobe 16: Java recall 1.000 scanned 100.0% | numpy recall 1.000 scanned 100.0% same
test of the test: EMB: 20; CHUNK: 20; TOPK: 20; BM25: 20; RRF: 20; METRIC: 20
```

## 13. Common mistakes
| Mistake | What happens | Fix |
|---|---|---|
| Chunks too big (whole pages) | Vectors blur; the right fact is buried; prompts get expensive | 200–800 tokens, split on structure, add headings |
| No overlap, or cutting mid-table | Answers cut in half | 10–20% overlap; keep tables and list items whole |
| Mixing vectors from two embedding models | Nonsense similarity | One model per index; re-embed on change; store the model name in metadata |
| Only vector search | Misses IDs, codes, rare names | Hybrid with BM25 + RRF |
| Filtering by tenant after the search (or in the prompt) | Empty results, or another customer's data in the prompt | Filter inside the search; tenant from the security context |
| Re-ingesting without deleting old chunks | Duplicates, stale answers | Delete by `docId` first, or upsert with stable IDs |
| No "I don't know" path | Confident hallucinations | Similarity threshold + prompt rule + a fixed reply when nothing is found |
| Tuning the prompt when retrieval is wrong | No improvement | Look at retrieved chunks first; measure recall@k |
| Splitting Tamil text with `Character.isLetterOrDigit` | Words cut into pieces | `[\p{L}\p{M}\p{N}]+` |
| `h % dim` with a negative hash | `ArrayIndexOutOfBoundsException` | `Integer.remainderUnsigned` or `Math.floorMod` |
| Embedding at request time during ingestion of 100k files | Rate limits, timeouts | A batch job with a queue, back-off and progress |

## 14. Every-corner checklist
- [ ] Chunking: structure-aware, sized in tokens, overlap, headings prepended, boilerplate removed, empty chunks skipped.
- [ ] Metadata: docId, source link, section/page, tenant/ACL, language, version, embedding model name, ingested-at.
- [ ] One embedding model per index; dimension matches the store; normalisation and distance type chosen together.
- [ ] Hybrid retrieval (BM25 + vectors, RRF), optional reranker, a similarity threshold, k tuned on the golden set.
- [ ] Filters for permissions inside the search; filter values never built from raw user text.
- [ ] Prompt: context in delimiters with IDs, "only from context", citations, a token budget, the empty-context path.
- [ ] Indirect prompt injection considered: chunks are data, tools limited.
- [ ] Updates, deletes and re-indexing (blue/green) planned; personal data deletable.
- [ ] Golden-set evaluation (recall@k, MRR, faithfulness) in CI; logging of retrieved IDs and scores.
- [ ] ANN recall measured against brute force on your own data; `ef_search` / `nprobe` tuned.

## 15. Interview questions with answers
1. **What is RAG?** Retrieve relevant chunks of your own documents for a question, put them in the prompt, and have the model answer only from them with citations. It gives fresh, private, checkable answers without retraining.
2. **RAG or fine-tuning?** RAG for knowledge that changes or must be cited and permissioned; fine-tuning for behaviour (style, format, a narrow task) or when prompts get too long. They combine: a fine-tuned model can still use RAG.
3. **What is an embedding?** A fixed-length vector from a model, where similar meanings point in similar directions; compared with cosine similarity. Same model for documents and questions; changing the model means re-embedding.
4. **Cosine vs dot product vs L2?** Cosine ignores length; dot product includes it; on normalised vectors all three give the same ranking. Use what the model was trained for (usually cosine/normalised).
5. **How do you chunk?** By structure (headings, paragraphs), 200–800 tokens, 10–20% overlap, headings prepended, metadata on each chunk; then tune size on a golden set.
6. **How does a vector database search millions of vectors fast?** An ANN index: HNSW (a layered graph walked greedily; `M`, `ef_construction`, `ef_search`) or IVF (clusters, `nprobe`), often with quantisation. It trades a little recall for speed; measure recall against brute force.
7. **What is hybrid search and why use it?** Run BM25 and vector search and merge with Reciprocal Rank Fusion (Σ 1/(60 + rank)). BM25 catches exact codes and rare words; vectors catch paraphrases.
8. **What does a reranker do?** A cross-encoder reads the question and each candidate together and gives a better score; used on the top 20–50 to choose the final 3–5.
9. **How do you evaluate RAG?** Retrieval: recall@k, MRR, nDCG on a golden set; answers: faithfulness and relevance by human review and an LLM judge; track "don't know" rates; run in CI.
10. **Why does a RAG bot still hallucinate?** The right chunk wasn't retrieved (most often), the context was too long or noisy, the prompt didn't require "only from context", or there's no empty-context path. Debug retrieval first.
11. **How do you keep tenants' data separate?** Tenant metadata on every chunk and a filter inside every search, with the tenant taken from authentication; or separate indexes. Never trust the prompt to hide data.
12. **How do you build RAG with Spring AI?** Starters for the model and pgvector; ingest with `TikaDocumentReader` → `TokenTextSplitter` → `vectorStore.add`; query with `ChatClient` and `QuestionAnswerAdvisor` (topK, threshold, filter expression) or `RetrievalAugmentationAdvisor` for rewriting and custom retrieval.
13. **What changes when a document is updated?** Delete its old chunks by docId (or upsert by stable chunk IDs), re-chunk, re-embed, add; caches keyed on it are invalidated.
14. **What is "lost in the middle"?** Models use facts at the start and end of a long context better than in the middle; so send fewer, better chunks, best first.

## 16. Scenario-based questions
1. **Users ask "what is error E1043?" and the bot answers about a different error.** Embeddings are weak on codes. Add BM25 (hybrid), keep codes in chunk text and metadata, and test with code queries in the golden set.
2. **A customer saw a paragraph from another customer's invoice guide.** The filter was missing or applied after retrieval. Add tenant metadata to every chunk, filter in the search from the authenticated user, re-ingest old chunks without metadata, and add a test that a tenant can never retrieve another's chunk.
3. **After switching to a new embedding model, answers got worse overnight.** The old vectors were kept and mixed with new query vectors. Rebuild the whole index with the new model next to the old one, evaluate on the golden set, then switch.
4. **The bot answers from an old policy.** Re-ingestion added new chunks without deleting old ones. Delete by docId on update, add a `version`/`validFrom` field and filter on the latest.
5. **Answers are right but slow (8 s).** Measure each step: often a big context (20 chunks) or a reranker on 200 candidates. Cut to 5 chunks, rerank 30, stream the answer, cache frequent questions.
6. **Retrieval recall@5 is 0.6 on the golden set.** Look at the misses: wrong chunk size, missing headings, a question style unlike the text (try query rewriting or HyDE), a monolingual model on Tamil text, or the answer split across chunks.
7. **pgvector returns 2 rows for `LIMIT 5` with a customer filter.** The HNSW index found `ef_search` candidates and the filter removed most. Raise `ef_search`, use iterative scans or a partial index per big tenant, or search without the index for small tenants (from memory).
8. **The team wants to put all 3,000 manuals into a 1-million-token context instead of building RAG.** Cost and latency per call would be huge and permissions impossible; RAG sends ~3,000 tokens per question. Long context is fine for a handful of documents.

## 17. Practice tasks
**Practice:** [12 problems](day-07-practice-problems.md):
- **3 estimates:** storage for a vector index, the cost and time to embed a document archive, and the latency budget of one RAG answer.
- **3 design questions:** a RAG assistant over shipping manuals for many customers, keeping the index fresh, and a golden-set evaluation in CI.
- **6 Java problems:** overlapping chunks, cosine top-k with ties, BM25 ranking, Reciprocal Rank Fusion, recall@k and MRR, and packing chunks into a token budget.

## 18. Quick revision
- RAG = retrieve your chunks, put them in the prompt, answer only from them with citations; for fresh, private, permissioned knowledge.
- Pipeline: read → clean → chunk (200–800 tokens, overlap, headings) → embed → store with metadata → search → rerank → pack → answer → cite.
- Embeddings: vectors where meaning = direction; cosine; normalise; one model per index; re-embed on change; zero vectors are similar to nothing.
- Exact top-k: a size-k heap, O(n log k). ANN: HNSW (graph, `ef_search`) or IVF (clusters, `nprobe`); measure recall (lab: nprobe 8 of 16 → 0.962 on random vectors).
- BM25 = idf × saturating tf with length normalisation; hybrid = BM25 + vectors merged by RRF Σ 1/(60 + rank).
- Evaluate: recall@k, MRR, nDCG for retrieval; faithfulness for answers; golden set in CI.
- Spring AI: `EmbeddingModel`, `VectorStore` (`add`, `delete`, `similaritySearch` with topK, threshold, filter), readers, `TokenTextSplitter`, `QuestionAnswerAdvisor`, `RetrievalAugmentationAdvisor`.
- Production: delete-then-add on update, tenant filter in the search, blue/green re-index, log retrieved IDs.
- Unicode: split Tamil with `[\p{L}\p{M}\p{N}]+`, not `isLetterOrDigit`.

**Revision plan:**
1. Today: redo the BM25 dry run (Section 6.1) for d3 by hand: you should get 2.5079.
2. Tomorrow: draw the RAG pipeline from memory and name a failure at each step.
3. In 3 days: practice problems C2, C4 and C6 again.

**Next:** Dev Essentials Day 8, working effectively with AI coding tools.
