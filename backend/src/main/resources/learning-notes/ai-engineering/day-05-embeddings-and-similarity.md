# AI Engineering Day 5: Embeddings and Vector Similarity

**Goal:** understand how text becomes a list of numbers (an embedding), how to measure how close two of those lists are (cosine similarity, built by hand in Java), why simple word counting fails where real embeddings succeed, and what that means for search, storage and cost.

**Facts used today (from official docs, read without saving):**
- **OpenAI embeddings guide:** an embedding is a vector of floating-point numbers, and the distance between two vectors measures how related the texts are (small distance = closely related); uses include search, clustering, recommendations, anomaly detection and classification; billing is by input tokens; `text-embedding-3-small` returns 1,536 numbers and `text-embedding-3-large` 3,072 by default; the `dimensions` parameter shortens them while keeping most of their meaning (for example, `-3-large` cut to 256 still beat the older `ada-002` at 1,536 on the MTEB benchmark); if you shorten a vector yourself, normalise it again; maximum input is 8,192 tokens.

## 1. Words you need today
> **In one line:** an embedding turns a piece of text into a fixed-length list of numbers so that texts with similar meaning end up close together, and cosine similarity measures that closeness.
>
> **Picture:** a huge map where every sentence gets a pin: "refund my order" and "I want my money back" are pinned next door, "the cat sat" is in another city.

| Word | Plain meaning | Example |
|---|---|---|
| **Vector** | A list of numbers; each number is one **dimension** | `[0.2, -0.1, 0.7]` has 3 dimensions |
| **Embedding** | A vector that represents the meaning of a text | 1,536 numbers for one sentence |
| **Embedding model** | A model trained to produce embeddings | `text-embedding-3-small` |
| **Dot product** | Multiply matching numbers and add them up | `[1,2]·[3,4] = 3 + 8 = 11` |
| **Length (norm)** | √(sum of squares) | `[3,4]` has length 5 |
| **Cosine similarity** | Dot product ÷ (length × length): the cosine of the angle between two vectors | 1 = same direction, 0 = unrelated, −1 = opposite |
| **Normalise** | Divide a vector by its length so its length is 1 | `[3,4]` → `[0.6, 0.8]` |
| **Bag of words** | Count each vocabulary word, ignore order | "the cat sat" → the:1, cat:1, sat:1 |
| **TF-IDF** | Word counts weighted down when the word is common in all documents | "the" counts for almost nothing |
| **Semantic search** | Find texts by meaning, not exact words | "money back" finds "refund policy" |

## 2. Text to vector: bag of words
> **In one line:** the simplest embedding gives each word in a fixed vocabulary one position and counts how many times it appears; easy to understand, but it only knows exact words.
>
> **Picture:** a tally sheet with one column per word: each sentence makes a row of tick counts.

```java
import java.util.*;                                                             // lists, arrays

public class BagOfWords {                                                       // count vocabulary words
    static final List<String> VOCAB = List.of("refund", "order", "money", "back", "cat", "late", "delivery"); // 7 dimensions

    static int[] embed(String text) {                                           // text -> counts
        int[] v = new int[VOCAB.size()];                                        // one slot per word
        for (String w : text.toLowerCase().split("\\W+")) {                     // each word
            int i = VOCAB.indexOf(w);                                           // its slot, or -1
            if (i >= 0) v[i]++;                                                 // count it
        }                                                                       // end words
        return v;                                                               // the vector
    }                                                                           // end embed

    public static void main(String[] args) {                                    // four texts
        System.out.println("vocab:                            " + VOCAB);          // the dimensions
        for (String t : List.of("Refund my order", "I want my money back", "My order is late, late delivery!", "The cat sat")) // examples
            System.out.printf("%-33s %s%n", t, Arrays.toString(embed(t)));      // text and vector
    }                                                                           // end main
}                                                                               // end class
```

```text
vocab:                            [refund, order, money, back, cat, late, delivery]
Refund my order                   [1, 1, 0, 0, 0, 0, 0]
I want my money back              [0, 0, 1, 1, 0, 0, 0]
My order is late, late delivery!  [0, 1, 0, 0, 0, 2, 1]
The cat sat                       [0, 0, 0, 0, 1, 0, 0]
```

**Dry run: "My order is late, late delivery!"**

| Word | In vocabulary? | Slot | Vector after |
|---|---|---|---|
| my | no | | [0, 0, 0, 0, 0, 0, 0] |
| order | yes | 1 | [0, 1, 0, 0, 0, 0, 0] |
| is | no | | same |
| late | yes | 5 | [0, 1, 0, 0, 0, 1, 0] |
| late | yes | 5 | [0, 1, 0, 0, 0, 2, 0] |
| delivery | yes | 6 | [0, 1, 0, 0, 0, 2, 1] |

Notice the problem already: "Refund my order" and "I want my money back" mean nearly the same thing but share **no** counted word, so their vectors have nothing in common.

## 3. Cosine similarity, built by hand
> **In one line:** cosine similarity = dot product ÷ (length of A × length of B); it compares direction, not size, so a long and a short text about the same thing still score high.
>
> **Picture:** two torches pointing across a dark room: what matters is whether they point the same way, not how bright they are.

```java
public class Cosine {                                                           // dot, length, cosine, distance
    static double dot(double[] a, double[] b) { double s = 0; for (int i = 0; i < a.length; i++) s += a[i] * b[i]; return s; } // sum of products
    static double len(double[] a) { return Math.sqrt(dot(a, a)); }              // √(sum of squares)
    static double cos(double[] a, double[] b) { return dot(a, b) / (len(a) * len(b)); } // the angle's cosine
    static double dist(double[] a, double[] b) { double s = 0; for (int i = 0; i < a.length; i++) s += (a[i] - b[i]) * (a[i] - b[i]); return Math.sqrt(s); } // straight-line distance

    public static void main(String[] args) {                                    // three small vectors
        double[] a = {1, 2, 2}, b = {2, 4, 4}, c = {2, 0, -1};                  // b = 2 × a; c points elsewhere
        System.out.printf("dot(a,b) = %.1f, |a| = %.1f, |b| = %.1f%n", dot(a, b), len(a), len(b)); // pieces
        System.out.printf("cos(a,b) = %.4f  (same direction, different size)%n", cos(a, b)); // 1
        System.out.printf("cos(a,c) = %.4f  (at right angles: unrelated)%n", cos(a, c)); // 0
        System.out.printf("dist(a,b) = %.4f even though cos is 1%n", dist(a, b)); // distance cares about size
        double[] ua = {a[0] / len(a), a[1] / len(a), a[2] / len(a)}, ub = {b[0] / len(b), b[1] / len(b), b[2] / len(b)}; // normalised copies
        System.out.printf("after normalising: dot = %.4f, dist = %.4f%n", dot(ua, ub), dist(ua, ub)); // now dot = cos, dist = 0
    }                                                                           // end main
}                                                                               // end class
```

```text
dot(a,b) = 18.0, |a| = 3.0, |b| = 6.0
cos(a,b) = 1.0000  (same direction, different size)
cos(a,c) = 0.0000  (at right angles: unrelated)
dist(a,b) = 3.0000 even though cos is 1
after normalising: dot = 1.0000, dist = 0.0000
```

**Dry run: cos(a, b)**

| Step | Working | Value |
|---|---|---|
| dot | 1×2 + 2×4 + 2×4 | 18 |
| \|a\| | √(1 + 4 + 4) | 3 |
| \|b\| | √(4 + 16 + 16) | 6 |
| cos | 18 ÷ (3 × 6) | 1.0000 |

And cos(a, c) = (2 + 0 − 2) ÷ (3 × √5) = 0. Two facts to remember: once vectors are normalised to length 1, **cosine = dot product** (cheaper: no square roots), and distance and cosine rank results the same way, because for unit vectors distance² = 2 − 2 × cosine. That's why vector databases offer "cosine", "inner product" and "L2" options that often give the same ranking for normalised embeddings (Day 6).

## 4. From words to meaning: a toy "concept" embedding
> **In one line:** real embedding models place words and sentences by meaning, so synonyms land close together even with no shared words; you can feel the idea with hand-made "concept" vectors averaged over a sentence.
>
> **Picture:** instead of a tally sheet of exact words, each word gets coordinates on a few themes (money, delivery, animals), and a sentence's position is the average of its words.

Real models learn hundreds or thousands of dimensions from huge amounts of text, and they aren't readable themes. These 3 hand-made dimensions are only to show the idea:

```java
import java.util.*;                                                             // maps and lists

public class ConceptEmbedding {                                                 // average hand-made word vectors
    static final Map<String, double[]> WORD = Map.of(                           // themes: money, delivery, animal
        "refund", new double[]{0.9, 0.1, 0.0}, "money", new double[]{1.0, 0.0, 0.0}, // money words
        "back", new double[]{0.5, 0.2, 0.0}, "order", new double[]{0.4, 0.6, 0.0},   // mixed words
        "late", new double[]{0.0, 0.9, 0.0}, "parcel", new double[]{0.1, 1.0, 0.0},  // delivery words
        "cat", new double[]{0.0, 0.0, 1.0}, "kitten", new double[]{0.0, 0.1, 0.9});  // animal words

    static double[] embed(String text) {                                        // sentence vector = average of known words
        double[] v = new double[3]; int n = 0;                                  // running sum and count
        for (String w : text.toLowerCase().split("\\W+")) {                     // each word
            double[] e = WORD.get(w); if (e == null) continue;                  // unknown words carry no meaning here
            for (int i = 0; i < 3; i++) v[i] += e[i]; n++;                      // add it
        }                                                                       // end words
        for (int i = 0; i < 3; i++) v[i] /= Math.max(n, 1);                     // average
        return v;                                                               // the sentence vector
    }                                                                           // end embed

    static double cos(double[] a, double[] b) {                                 // cosine similarity
        double d = 0, x = 0, y = 0;                                             // dot and squared lengths
        for (int i = 0; i < a.length; i++) { d += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i]; } // one pass
        return d / Math.sqrt(x * y);                                            // the cosine
    }                                                                           // end cos

    public static void main(String[] args) {                                    // compare pairs
        String q = "Refund my order";                                           // the query
        for (String t : List.of("I want my money back", "My parcel is late", "The kitten sat")) // candidates
            System.out.printf("cos(\"%s\", \"%s\") = %.3f%n", q, t, cos(embed(q), embed(t))); // meaning-based score
        System.out.printf("cos(\"cat\", \"kitten\") = %.3f%n", cos(embed("cat"), embed("kitten"))); // synonyms
    }                                                                           // end main
}                                                                               // end class
```

```text
cos("Refund my order", "I want my money back") = 0.935
cos("Refund my order", "My parcel is late") = 0.520
cos("Refund my order", "The kitten sat") = 0.052
cos("cat", "kitten") = 0.994
```

**Dry run: "Refund my order" vs "I want my money back"**

| Step | Working | Value |
|---|---|---|
| Query vector | average of refund (0.9, 0.1, 0) and order (0.4, 0.6, 0) | (0.65, 0.35, 0) |
| Candidate vector | average of money (1, 0, 0) and back (0.5, 0.2, 0) | (0.75, 0.10, 0) |
| Dot | 0.65 × 0.75 + 0.35 × 0.10 | 0.5225 |
| Lengths | √(0.4225 + 0.1225) × √(0.5625 + 0.01) | 0.7382 × 0.7566 |
| Cosine | 0.5225 ÷ 0.5586 | 0.935 |

The bag of words scored this pair 0 (no shared words); the concept vectors score it 0.935. That's the whole reason embeddings power search: they match **meaning**. Real models also handle word order and context ("bank" of a river vs a bank account) far better than averaging.

## 5. TF-IDF: weighting words by how rare they are
> **In one line:** TF-IDF multiplies a word's count in a document (term frequency) by how rare it is across all documents (inverse document frequency), so words like "the" stop dominating; it's still exact-word matching, and it's the idea behind keyword search engines' scoring.
>
> **Picture:** in a class where everyone wears a school jumper, the jumper tells you nothing; the one person in a red hat is easy to find.

idf(word) = ln(N ÷ df), where N is the number of documents and df the number containing the word. The program computes TF-IDF vectors for three short documents and shows which words matter:

```java
import java.util.*;                                                             // maps, sets

public class TfIdf {                                                            // weight words by rarity
    public static void main(String[] args) {                                    // three documents
        String[] docs = {"the refund policy for the order", "the delivery of the order is late", "the cat sat on the mat"}; // tiny corpus
        int n = docs.length; Map<String, Integer> df = new TreeMap<>();         // document frequency, sorted for printing
        for (String d : docs) for (String w : new HashSet<>(Arrays.asList(d.split(" ")))) df.merge(w, 1, Integer::sum); // count docs per word
        for (String w : List.of("the", "order", "refund")) System.out.printf("idf(%s) = ln(%d/%d) = %.4f%n", w, n, df.get(w), Math.log((double) n / df.get(w))); // rarity weights
        Map<String, Double> v = new TreeMap<>();                                // TF-IDF of document 1
        for (String w : docs[0].split(" ")) v.merge(w, Math.log((double) n / df.get(w)), Double::sum); // count × idf, added once per occurrence
        StringJoiner sj = new StringJoiner(", ");                               // pretty print
        for (var e : v.entrySet()) sj.add(e.getKey() + "=" + String.format("%.3f", e.getValue())); // word=weight
        System.out.println("doc 1 vector: " + sj);                              // "the" weighs 0
    }                                                                           // end main
}                                                                               // end class
```

```text
idf(the) = ln(3/3) = 0.0000
idf(order) = ln(3/2) = 0.4055
idf(refund) = ln(3/1) = 1.0986
doc 1 vector: for=1.099, order=0.405, policy=1.099, refund=1.099, the=0.000
```

"the" appears twice in document 1 but has weight 0, because every document contains it; "refund", which appears only here, gets the highest weight (ln 3 ≈ 1.099). Keyword engines (BM25 in Elasticsearch, OpenSearch and PostgreSQL full-text search use related ideas) are excellent at exact terms like product codes and error numbers, which embeddings can blur. Day 8 combines both in hybrid search.

## 6. Semantic search: embed, compare, rank
> **In one line:** embed every document once and store the vectors; at query time embed the question with the same model, compute similarity with every stored vector, and return the top few.
>
> **Picture:** a librarian who has pinned every book on the meaning map; for your question she drops a pin and hands you the nearest books.

```java
import java.util.*;                                                             // lists, arrays

public class TinySearch {                                                       // brute-force semantic search
    static final Map<String, double[]> WORD = Map.of(                           // the same toy concept vectors
        "refund", new double[]{0.9, 0.1, 0.0}, "money", new double[]{1.0, 0.0, 0.0}, // money
        "back", new double[]{0.5, 0.2, 0.0}, "order", new double[]{0.4, 0.6, 0.0},   // mixed
        "late", new double[]{0.0, 0.9, 0.0}, "parcel", new double[]{0.1, 1.0, 0.0},  // delivery
        "cat", new double[]{0.0, 0.0, 1.0}, "kitten", new double[]{0.0, 0.1, 0.9});  // animals

    static double[] unit(String text) {                                         // embed and normalise to length 1
        double[] v = new double[3];                                             // sum of word vectors
        for (String w : text.toLowerCase().split("\\W+")) { double[] e = WORD.get(w); if (e != null) for (int i = 0; i < 3; i++) v[i] += e[i]; } // add known words
        double len = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);        // its length
        for (int i = 0; i < 3; i++) v[i] /= len;                                // now length 1
        return v;                                                               // unit vector
    }                                                                           // end unit

    public static void main(String[] args) {                                    // index once, query many times
        String[] docs = {"Refund policy: money back within 30 days", "Late parcel? Track your order", "Adopt a kitten or cat", "Order changes and refund timing"}; // the documents
        double[][] index = new double[docs.length][];                           // stored unit vectors
        for (int i = 0; i < docs.length; i++) index[i] = unit(docs[i]);         // done once, at indexing time
        double[] q = unit("I want my money back");                              // the query, same model
        Integer[] order = {0, 1, 2, 3};                                         // document positions
        double[] score = new double[docs.length];                               // similarity per document
        for (int i = 0; i < docs.length; i++) score[i] = q[0] * index[i][0] + q[1] * index[i][1] + q[2] * index[i][2]; // dot = cosine for unit vectors
        Arrays.sort(order, (a, b) -> Double.compare(score[b], score[a]));       // best first
        for (int i : order) System.out.printf("%.3f  %s%n", score[i], docs[i]); // ranked results
        System.out.println("top 2 go to the LLM as context (Day 7)");           // what RAG does next
    }                                                                           // end main
}                                                                               // end class
```

```text
1.000  Refund policy: money back within 30 days
0.935  Order changes and refund timing
0.324  Late parcel? Track your order
0.007  Adopt a kitten or cat
top 2 go to the LLM as context (Day 7)
```

This is **brute force**: one dot product per document. For 1 million documents of 1,536 dimensions that's about 1.5 billion multiplications per query, fine for thousands of documents and slow for millions, which is why Day 6 introduces approximate nearest-neighbour indexes such as HNSW.

## 7. Real embedding APIs: size, cost and rules
> **In one line:** an embedding API takes text (up to a token limit) and returns a long vector; store it with the text and an id, always use the same model for documents and queries, and plan storage: dimensions × 4 bytes per vector.
>
> **Picture:** a passport photo booth: every photo must come from the same booth, or faces can't be compared.

Request and response shape (OpenAI embeddings endpoint):

```text
POST https://api.openai.com/v1/embeddings
{"model": "text-embedding-3-small", "input": ["Refund policy: money back within 30 days", "Late parcel? Track your order"]}

-> {"data": [{"index": 0, "embedding": [-0.0069, -0.0053, ...1,536 numbers...]},
             {"index": 1, "embedding": [...]}],
    "usage": {"prompt_tokens": 14, "total_tokens": 14}}
```

| Rule | Why |
|---|---|
| Same model (and same `dimensions`) for documents and queries | Vectors from different models live on different maps; comparing them is meaningless |
| Switching models means re-embedding everything | Plan it as a migration: embed into a new column or index, then switch |
| Send many texts per request (a list) | Fewer calls, same tokens; stay under input and rate limits |
| Respect the input limit (8,192 tokens for OpenAI's current models) | Longer text must be split into chunks (Day 7) |
| Store id, text (or a pointer), model name and version with each vector | Needed for citations, debugging and migrations |
| If you shorten vectors yourself, normalise again | Otherwise cosine-as-dot-product breaks |

**Storage:** 1,000,000 chunks × 1,536 dimensions × 4 bytes (float32) = 6.1 GB of raw vectors, before index overhead; at 3,072 dimensions it's 12.3 GB; at 256 dimensions 1.0 GB. The `dimensions` parameter trades a little quality for a lot of memory and speed.

**Cost:** embeddings are billed per input token and are much cheaper than chat models; the big cost is usually embedding the whole corpus once (and again on every model change), not the queries.

## 8. Using similarity well
> **In one line:** similarity scores rank results but aren't probabilities or truth; thresholds must be tuned per model on your own data, and the same tools work for clustering, deduplication and classification.
>
> **Picture:** a "people who look alike" app: great for spotting twins, useless for proving who's honest.

| Use | How |
|---|---|
| Search / RAG | Top k nearest chunks to the question |
| Deduplication | Pairs above a high similarity (for example 0.95, tuned) flagged as near-duplicates |
| Classification | Compare with labelled examples or label descriptions; take the nearest |
| Clustering | Group nearby vectors (k-means) to find topics in tickets |
| Recommendations | Items near what the user liked |
| Anomaly detection | Items far from everything else |

Pitfalls: scores from different models aren't comparable (one model's 0.8 can be another's 0.5); "similar" isn't "answers the question" (a question and a wrong answer on the same topic are close); negation is weak ("refunds allowed" vs "refunds not allowed" are often very close); and very short texts (one word) give noisy vectors.

## 9. Common mistakes
> **In one line:** most embedding bugs come from mixing models, forgetting normalisation, trusting raw scores as truth, and underestimating storage.
>
> **Picture:** comparing photos taken with different cameras, at different zoom levels, and calling the blurry match a positive ID.

1. **Embedding documents with one model and queries with another** (or after an upgrade, only new documents).
2. **Shortening vectors by hand without normalising again.**
3. **Using a fixed threshold copied from a blog** instead of tuning on your data and model.
4. **Treating similarity as correctness:** a near chunk can be on-topic but wrong or outdated.
5. **Embedding whole long documents in one vector:** the meaning blurs and input limits are exceeded; chunk them (Day 7).
6. **Not storing the model name with vectors,** so nobody knows which need re-embedding.
7. **Relying only on embeddings for exact identifiers** (order numbers, error codes), where keyword search is better.
8. **Forgetting storage and memory:** 1,536 floats × 4 bytes × millions of chunks, plus index overhead.
9. **Re-embedding unchanged documents on every run** instead of hashing content and skipping unchanged ones.
10. **Ignoring negation and short texts,** where embeddings are weakest.

## 10. Every-corner checklist
> **In one line:** settle these before embeddings go into a product.
>
> **Picture:** the measuring tape and spirit level checked before the shelves go up.

- [ ] One embedding model and dimension size chosen and recorded per vector?
- [ ] Documents chunked to fit the input limit and keep one idea per chunk?
- [ ] Vectors normalised (or the distance metric matches how they're produced)?
- [ ] Storage and memory sized: count × dimensions × 4 bytes plus index overhead?
- [ ] Batch embedding with rate limits and retries; unchanged content skipped by hash?
- [ ] Similarity thresholds tuned on labelled examples?
- [ ] Keyword search available for exact identifiers (hybrid, Day 8)?
- [ ] A migration plan for changing the embedding model?
- [ ] Ids, source and text kept with vectors for citations?
- [ ] Access control: users only retrieve documents they may read (Day 12)?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. What is an embedding?**
A fixed-length vector of numbers from an embedding model that represents a text's meaning, so similar texts get nearby vectors.

**Q2. What is cosine similarity?**
Dot product divided by the product of the lengths: the cosine of the angle between vectors. 1 means same direction, 0 unrelated. It ignores length, so long and short texts compare fairly.

**Q3. Cosine vs dot product vs Euclidean distance?**
For vectors normalised to length 1, cosine equals the dot product, and Euclidean distance gives the same ranking (distance² = 2 − 2cos). For unnormalised vectors they can differ.

**Q4. Why are embeddings better than keyword matching for search?**
They match meaning: "money back" finds "refund policy" with no shared words. Keyword matching is still better for exact terms like codes and names, so many systems use both.

**Q5. What is TF-IDF?**
Term frequency times inverse document frequency (ln N/df): word counts weighted down when a word appears in many documents. It's a classic keyword-relevance score.

**Q6. Can you compare embeddings from two different models?**
No. Each model has its own vector space. Changing models means re-embedding all documents.

**Q7. How much storage do embeddings need?**
Count × dimensions × 4 bytes for float32: 1 million × 1,536 × 4 = about 6.1 GB, plus index overhead. Fewer dimensions or quantisation reduce it.

**Q8. What does the `dimensions` parameter do?**
Returns a shorter vector from newer models while keeping most of the quality, trading a little accuracy for less storage and faster search.

**Q9. What are embeddings used for besides search?**
Clustering, classification, deduplication, recommendations and anomaly detection.

**Q10. What are the weaknesses of embeddings?**
Negation, exact identifiers, very short texts, and the fact that similar isn't correct; scores aren't comparable across models, and thresholds need tuning.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for vectors.

1. **After upgrading the embedding model for new documents only, search quality collapsed.** Old and new vectors live in different spaces. Re-embed everything with the new model, building a new index, then switch over.
2. **Searching for "ERR-4031" returns generic error articles, not the one about that code.** Embeddings blur exact identifiers. Add keyword search (hybrid) or an exact-match filter on codes.
3. **A dedupe job flags many different tickets as duplicates at threshold 0.8.** The threshold isn't tuned for this model. Label 200 pairs, pick the threshold that gives the precision you need, and re-check after model changes.
4. **"Can I get a refund?" retrieves "Refunds are not available for sale items" and the bot says yes.** Similar isn't the same as correct, and negation is weak. Ground the answer in the retrieved text and test negation cases (Day 8).
5. **The vector store needs 40 GB of RAM and the budget allows 16.** Use fewer dimensions (the `dimensions` parameter), quantisation, or a disk-based index; estimate count × dimensions × bytes first.
6. **Embedding the whole knowledge base costs more than expected every night.** Hash each chunk and only embed new or changed ones.
7. **A 40-page PDF is embedded as one vector and never matches specific questions.** One vector can't hold 40 pages of meaning; chunk into passages of a few hundred tokens (Day 7).
8. **The team shortened 1,536-dim vectors to 512 by slicing and results got strange.** Re-normalise after slicing, or request `dimensions=512` from the API.
9. **Product wants to show "similarity 87%" to users as confidence.** Cosine isn't a probability; show rankings, or calibrate a score on labelled data first.
10. **Queries in Spanish don't find English documents.** Use a multilingual embedding model and test cross-language retrieval, or translate queries.
11. **A classifier compares tickets with label names ("billing", "tech") and is mediocre.** Compare with several real examples per label (nearest neighbours), or describe each label in a sentence.
12. **Search for one-word queries like "refund" gives noisy results.** Short texts embed poorly; expand the query (for example "refund policy and how to get a refund") or combine with keyword search.
13. **A user found a document they shouldn't see through search.** Similarity search ignores permissions unless you filter. Store access metadata with each vector and filter by the user's rights at query time.
14. **Brute-force search over 5 million vectors takes 2 seconds per query.** Move to an approximate index such as HNSW (Day 6).

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `BagOfWords`, add "refund" twice to a sentence. How does its vector change, and does cosine with "Refund my order" change?
2. In `Cosine`, compute cos for a = (1, 0) and b = (−1, 0) by hand, then in code.
3. In `ConceptEmbedding`, add the word "cash" = (0.95, 0, 0) and compare "cash back" with "Refund my order".
4. In `TfIdf`, add a fourth document "refund the cat". Predict the new idf of "refund".
5. In `TinySearch`, add the document "Kitten food delivery" and search for "late parcel". Where does it rank?
6. Work out the storage for 3 million chunks at 1,536 and at 256 dimensions.

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- An embedding is a fixed-length vector representing meaning; close vectors = related texts.
- Cosine = dot ÷ (|a| × |b|); 1 same direction, 0 unrelated; ignores length.
- Normalised vectors: cosine = dot product; distance gives the same ranking (d² = 2 − 2cos).
- Bag of words counts exact words; misses synonyms ("refund" vs "money back" scored 0).
- Meaning-based vectors put synonyms close (0.935 for the same pair in the toy).
- TF-IDF = count × ln(N/df): common words weigh nothing; good for exact terms.
- Semantic search: embed docs once, embed the query with the same model, rank by similarity, take top k.
- Brute force = one dot product per document; millions need ANN indexes (Day 6).
- Same model for docs and queries; switching models = re-embed; store model name per vector.
- Storage = count × dims × 4 bytes (1M × 1,536 ≈ 6.1 GB); `dimensions` shrinks it.

---

**Next:** [Day 5 practice set](day-05-practice-problems.md), then [Day 6: Vector databases and ANN search](day-06-vector-databases-and-ann.md).
