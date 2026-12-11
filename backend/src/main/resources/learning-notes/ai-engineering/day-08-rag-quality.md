# AI Engineering Day 8: RAG Quality

**Goal:** learn how to tell whether a RAG system is good and how to make it better: build a golden question set, measure retrieval (hit rate, recall@k, MRR), catch hallucinations (claims the sources don't support), add keyword search with BM25, combine keyword and vector results with reciprocal rank fusion, rerank the top results, and compare versions before shipping. Every idea has a small JDK 21 program you can run with no libraries and no network.

**Facts used today (from official docs, read without saving):**
- **Elasticsearch reciprocal rank fusion docs:** RRF combines several result sets: each document scores the sum of 1 ÷ (k + rank) over the lists it appears in, with rank starting at 1; "RRF requires no tuning", and the rank constant k defaults to 60. Each child retriever carries equal weight.
- **OWASP LLM01 (Day 3):** evaluate RAG with the "RAG triad": context relevance, groundedness and answer relevance.
- **OpenAI embeddings guide (Day 5):** embeddings capture meaning, so exact strings such as product codes are better matched by keyword search, which is why hybrid search exists.

## 1. Words you need today
> **In one line:** RAG quality means three things: the right chunks were retrieved, the answer sticks to them, and the answer actually addresses the question; you measure each one on a fixed set of test questions.
>
> **Picture:** a school inspection: did the student pick the right books (retrieval), copy facts correctly (groundedness), and answer the question asked (relevance)?

| Word | Plain meaning | Example |
|---|---|---|
| **Golden set (evaluation set)** | Test questions with known relevant chunks and good answers | 200 real support questions, labelled |
| **Hit rate@k** | Share of questions where at least one relevant chunk is in the top k | 0.90 |
| **Recall@k** | Share of all relevant chunks that appear in the top k | 3 of 4 relevant = 0.75 |
| **Precision@k** | Share of the top k that are relevant | 2 of 5 = 0.4 |
| **MRR** | Mean reciprocal rank: average of 1 ÷ (rank of the first relevant chunk) | first hit at rank 2 → 0.5 |
| **Groundedness (faithfulness)** | Every claim in the answer is supported by the sources | no invented numbers |
| **Answer relevance** | The answer addresses the question asked | not a lecture about something else |
| **Hallucination** | A confident claim the sources don't support | "15 days" when the source says 5 |
| **BM25** | Classic keyword ranking: rare words matching count more, long documents count less | finds "XR-2201" exactly |
| **Hybrid search** | Keyword search and vector search combined | BM25 + embeddings |
| **RRF** | Reciprocal rank fusion: combine ranked lists by 1 ÷ (k + rank) | k = 60 |
| **Reranker** | A slower, more precise model that re-scores the top candidates | top 50 → best 5 |
| **LLM-as-judge** | Using a model with a rubric to grade answers | "Is every claim supported? yes/no" |

## 2. Where RAG goes wrong: the triad
> **In one line:** a bad answer has one of three causes: wrong or missing chunks (context relevance), claims not in the chunks (groundedness), or an answer to a different question (answer relevance); find which before fixing anything.
>
> **Picture:** a bad meal: wrong ingredients from the store, the cook ignoring the recipe, or cooking a different dish from the one ordered.

| Failure | What you see | Where to look | Typical fixes |
|---|---|---|---|
| Context relevance | The right chunk isn't in the top k | Retrieval logs: ids and scores | Better chunking, hybrid search, reranking, query rewriting, metadata filters |
| Groundedness | The answer states things the chunks don't say | Compare claims with the sent chunks | Stricter prompt, citation checks, lower temperature, smaller and cleaner context |
| Answer relevance | The answer is correct but off-topic or incomplete | Question vs answer | Prompt: answer the question first, format rules; query rewriting for follow-ups |
| Coverage | The documents simply don't contain the answer | Search the corpus by hand | Add documents; make "I don't know" the expected answer |

**Rule of thumb:** measure retrieval first. If the right chunk isn't retrieved, no prompt or model change can fix the answer.

## 3. Measuring retrieval with a golden set
> **In one line:** for each test question, label which chunks are relevant, run retrieval, and compute hit rate, recall@k, precision@k and MRR; track them on every change.
>
> **Picture:** a treasure hunt scored three ways: did you find any treasure, how much of it, and how early.

```java
import java.util.*;                                                             // lists, sets

public class RetrievalEval {                                                    // hit rate, recall, precision and MRR at k = 3
    public static void main(String[] args) {                                    // four labelled questions
        List<Set<String>> relevant = List.of(Set.of("c3"), Set.of("c2", "c5"), Set.of("c8"), Set.of("c4", "c6")); // the golden labels
        List<List<String>> retrieved = List.of(List.of("c3", "c7", "c1"), List.of("c9", "c2", "c4"), List.of("c1", "c4", "c6"), List.of("c2", "c6", "c4")); // what retrieval returned
        double hits = 0, recall = 0, precision = 0, rr = 0;                     // running totals
        for (int i = 0; i < relevant.size(); i++) {                             // each question
            int found = 0, first = 0;                                           // relevant found, rank of the first one
            for (int r = 0; r < 3; r++) if (relevant.get(i).contains(retrieved.get(i).get(r))) { found++; if (first == 0) first = r + 1; } // top 3 only
            double rri = first == 0 ? 0 : 1.0 / first;                          // reciprocal rank
            System.out.printf("q%d found %d/%d, first at %s, rr %.3f%n", i + 1, found, relevant.get(i).size(), first == 0 ? "-" : first, rri); // per question
            hits += found > 0 ? 1 : 0; recall += (double) found / relevant.get(i).size(); precision += found / 3.0; rr += rri; // add up
        }                                                                       // end questions
        int n = relevant.size();                                                // questions
        System.out.printf("hit@3 %.3f  recall@3 %.3f  precision@3 %.3f  MRR %.3f%n", hits / n, recall / n, precision / n, rr / n); // averages
    }                                                                           // end main
}                                                                               // end class
```

```text
q1 found 1/1, first at 1, rr 1.000
q2 found 1/2, first at 2, rr 0.500
q3 found 0/1, first at -, rr 0.000
q4 found 2/2, first at 2, rr 0.500
hit@3 0.750  recall@3 0.625  precision@3 0.333  MRR 0.500
```

**Dry run: the averages**

| Question | Found / relevant | First rank | Recall | Precision | RR |
|---|---|---|---|---|---|
| q1 | 1/1 | 1 | 1.0 | 1/3 | 1.0 |
| q2 | 1/2 | 2 | 0.5 | 1/3 | 0.5 |
| q3 | 0/1 | - | 0.0 | 0 | 0.0 |
| q4 | 2/2 | 2 | 1.0 | 2/3 | 0.5 |
| **Average** | hit 3 of 4 = 0.75 | | 2.5 ÷ 4 = 0.625 | 4/3 ÷ 4 = 0.333 | 2.0 ÷ 4 = 0.5 |

| Metric | Tells you | Watch for |
|---|---|---|
| Hit rate@k | Can the model possibly answer? | Hides how many relevant chunks were missed |
| Recall@k | How complete the context is | Needs all relevant chunks labelled |
| Precision@k | How much noise the model must ignore | Low precision costs tokens and distracts |
| MRR | How high the first good chunk ranks | Only the first hit counts |

**Building the golden set:** start with 50–200 real questions from logs or support tickets, label relevant chunks (or documents) and a reference answer, include questions the documents can't answer (the right answer is "I don't know"), and keep it versioned. When chunking changes, label by document and section rather than chunk id so labels survive.

## 4. Hallucination and groundedness checks
> **In one line:** a hallucination is a claim the sources don't support; check each claim against the best-matching source sentence for missing support, changed numbers and flipped negations.
>
> **Picture:** a proof-reader comparing a news story line by line with the press release.

| Kind of hallucination | Example (source: "Refunds are paid within 5 working days") |
|---|---|
| Changed number | "within 15 working days" |
| Flipped negation | Source "Sale items cannot be refunded" → "Sale items can be refunded" |
| Invented fact | "We also offer a lifetime warranty" |
| Over-generalisation | "All items can be returned at any time" |
| Wrong source | Correct claim, but it cites a source that doesn't say it |
| Outdated | Quoting last year's version still in the index |

```java
import java.util.*;                                                             // sets, lists

public class GroundedCheck {                                                    // claim-by-claim checks against the context
    static final Set<String> STOP = Set.of("are", "is", "be", "can", "the", "a", "we", "within", "over", "also"); // words that prove nothing
    static final Set<String> NEG = Set.of("not", "cannot", "never", "no");      // negation words

    static List<String> tokens(String s) { return Arrays.asList(s.toLowerCase().split("[^a-z0-9]+")); } // simple split

    static Set<String> keys(String s) {                                         // key words: not stop, negation or number
        Set<String> k = new HashSet<>();                                        // result
        for (String t : tokens(s)) if (!t.isEmpty() && !STOP.contains(t) && !NEG.contains(t) && !t.matches("\\d+")) k.add(t); // filter
        return k;                                                               // key words
    }                                                                           // end keys

    static Set<String> numbers(String s) { Set<String> n = new HashSet<>(); for (String t : tokens(s)) if (t.matches("\\d+")) n.add(t); return n; } // numbers in a text

    static boolean negated(String s) { for (String t : tokens(s)) if (NEG.contains(t)) return true; return false; } // has a negation word

    public static void main(String[] args) {                                    // context and five claims
        String[] context = {"Refunds are paid within 5 working days.", "Sale items cannot be refunded.", "Orders over 50 pounds ship free."}; // source sentences
        String[] claims = {"Refunds are paid within 5 working days.", "Refunds are paid within 15 working days.", "Sale items can be refunded.", "Orders over 50 pounds ship free.", "We also offer a lifetime warranty."}; // the answer, split into claims
        for (String c : claims) {                                               // check each claim
            Set<String> ck = keys(c); String best = context[0]; double cover = -1; // best-matching source sentence
            for (String s : context) {                                          // try each sentence
                Set<String> sk = keys(s); int f = 0; for (String w : ck) if (sk.contains(w)) f++; // shared key words
                double cv = ck.isEmpty() ? 0 : (double) f / ck.size();          // coverage of the claim
                if (cv > cover) { cover = cv; best = s; }                       // keep the first best
            }                                                                   // end sentences
            String v;                                                           // verdict
            if (cover < 0.6) v = "NOT IN CONTEXT";                              // no sentence says this
            else if (!numbers(best).containsAll(numbers(c))) v = "NUMBER MISMATCH"; // a number changed
            else if (negated(best) != negated(c)) v = "NEGATION MISMATCH";      // meaning flipped
            else v = "SUPPORTED";                                               // passes all checks
            System.out.printf("%-17s %.2f  %s%n", v, cover, c);                 // report
        }                                                                       // end claims
    }                                                                           // end main
}                                                                               // end class
```

```text
SUPPORTED         1.00  Refunds are paid within 5 working days.
NUMBER MISMATCH   1.00  Refunds are paid within 15 working days.
NEGATION MISMATCH 1.00  Sale items can be refunded.
SUPPORTED         1.00  Orders over 50 pounds ship free.
NOT IN CONTEXT    0.00  We also offer a lifetime warranty.
```

**Dry run: "Refunds are paid within 15 working days."**

| Step | Value |
|---|---|
| Key words of the claim | refunds, paid, working, days (stop words and "15" removed) |
| Coverage by sentence 1 | 4/4 = 1.00 (best) |
| Numbers: claim vs sentence 1 | {15} vs {5}: 15 missing |
| Verdict | **NUMBER MISMATCH** |

Rules like these catch the cheap, common cases. For meaning-level checks, production systems ask a judge model per claim ("Does the source support this sentence? Answer yes or no"), which is slower and costs tokens, so it is often run on a sample or only when cheap checks pass.

## 5. Keyword search with BM25
> **In one line:** BM25 scores a document by the query words it contains: rare words count more (IDF), repeats help less and less (saturation), and long documents are penalised a little; it finds exact codes and names that embeddings blur.
>
> **Picture:** a librarian scanning an index of words: a rare word like "XR-2201" points straight at one page, while "the" points everywhere and is ignored.

For each query word: score += IDF × tf × (k1 + 1) ÷ (tf + k1 × (1 − b + b × length ÷ average length)), with IDF = ln(1 + (N − n + 0.5) ÷ (n + 0.5)), where N is the number of documents and n the documents containing the word. Common settings: k1 = 1.2, b = 0.75.

```java
import java.util.*;                                                             // maps, lists

public class Bm25 {                                                             // keyword ranking with k1 = 1.2, b = 0.75
    static List<String> tokens(String s) { return Arrays.asList(s.toLowerCase().split("[^a-z0-9-]+")); } // keep codes like xr-2201 whole

    public static void main(String[] args) {                                    // four short documents
        String[] docs = {"Error XR-2201 means the payment card was declined", "Card payments are declined when the bank blocks the transaction", "How to reset your password after too many failed logins", "Error XR-3100 means the delivery address is invalid"}; // d1..d4
        double k1 = 1.2, b = 0.75, avg = 0;                                     // BM25 settings, average length
        List<List<String>> toks = new ArrayList<>(); Map<String, Integer> df = new HashMap<>(); // tokens per doc, document frequency
        for (String d : docs) { List<String> t = tokens(d); toks.add(t); avg += t.size(); for (String w : new HashSet<>(t)) df.merge(w, 1, Integer::sum); } // count
        avg /= docs.length; int n = docs.length;                                // average document length
        for (String q : List.of("error xr-2201", "card payment refused")) {     // two questions
            List<double[]> res = new ArrayList<>();                             // (score, doc)
            for (int i = 0; i < n; i++) {                                       // score each doc
                double s = 0; List<String> t = toks.get(i);                     // its tokens
                for (String w : tokens(q)) {                                    // each query word
                    int nq = df.getOrDefault(w, 0); if (nq == 0) continue;      // word in no document
                    double idf = Math.log(1 + (n - nq + 0.5) / (nq + 0.5));     // rare words weigh more
                    int tf = Collections.frequency(t, w);                       // times in this doc
                    s += idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * t.size() / avg)); // saturating, length-normalised
                }                                                               // end words
                if (s > 0) res.add(new double[]{s, i});                         // only matching docs
            }                                                                   // end docs
            res.sort((x, y) -> Double.compare(y[0], x[0]));                     // best first
            StringBuilder sb = new StringBuilder(q + " ->");                    // report line
            for (double[] r : res) sb.append(String.format(" d%d %.3f", (int) r[1] + 1, r[0])); // doc and score
            System.out.println(sb);                                             // show
        }                                                                       // end questions
    }                                                                           // end main
}                                                                               // end class
```

```text
error xr-2201 -> d1 1.987 d4 0.726
card payment refused -> d1 1.987 d2 0.663
```

**Dry run: "xr-2201" in d1**

| Item | Working | Value |
|---|---|---|
| N, n | 4 documents, 1 contains it | |
| IDF | ln(1 + 3.5 ÷ 1.5) | 1.204 |
| d1 length vs average | 8 words vs (8 + 10 + 10 + 8) ÷ 4 = 9 | |
| Term part | 1 × 2.2 ÷ (1 + 1.2 × (0.25 + 0.75 × 8 ÷ 9)) = 2.2 ÷ 2.1 | 1.048 |
| Contribution | 1.204 × 1.048 | 1.261 |

"error" (in 2 documents, IDF ln 2 = 0.693) adds 0.693 × 1.048 = 0.726, so d1 scores 1.261 + 0.726 = 1.987, matching the program; d4 contains only "error", so it scores 0.726.

What BM25 can't do: "refused" matches nothing (the documents say "declined") and "payment" misses "payments" (no stemming in this toy; real engines add stemming and synonyms). That's the gap vector search fills.

## 6. Hybrid search with reciprocal rank fusion
> **In one line:** run keyword search and vector search, then merge the two ranked lists with RRF: each document gets the sum of 1 ÷ (60 + rank) over the lists it appears in, so documents ranked well by both rise to the top, with no score tuning.
>
> **Picture:** two judges each rank the singers; instead of mixing their very different score sheets, you award points by position and add them up.

BM25 scores (around 0–2 here) and cosine similarities (0–1) aren't comparable, so adding raw scores is fragile. RRF only uses ranks. The vector lists below are what an embedding search might return (simulated): it understands "refused" ≈ "declined" but confuses the two error codes.

```java
import java.util.*;                                                             // maps, lists

public class RrfFusion {                                                        // reciprocal rank fusion with k = 60
    static List<Map.Entry<String, Double>> fuse(List<List<String>> lists, int k) { // lists of doc ids, best first
        Map<String, Double> score = new TreeMap<>();                            // doc -> fused score (sorted ids for stable ties)
        for (List<String> l : lists) for (int r = 0; r < l.size(); r++) score.merge(l.get(r), 1.0 / (k + r + 1), Double::sum); // rank starts at 1
        List<Map.Entry<String, Double>> out = new ArrayList<>(score.entrySet()); // to a list
        out.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));         // best first; stable sort keeps id order on ties
        return out;                                                             // fused ranking
    }                                                                           // end fuse

    public static void main(String[] args) {                                    // two questions
        Map<String, List<List<String>>> q = new LinkedHashMap<>();              // question -> [BM25 list, vector list]
        q.put("error xr-2201", List.of(List.of("d1", "d4"), List.of("d4", "d2", "d1"))); // vector search mixes up the codes
        q.put("card payment refused", List.of(List.of("d1", "d2"), List.of("d2", "d1", "d3"))); // keyword search misses "refused"
        for (var e : q.entrySet()) {                                            // each question
            StringBuilder sb = new StringBuilder(e.getKey() + " ->");           // report line
            for (var d : fuse(e.getValue(), 60)) sb.append(String.format(" %s %.5f", d.getKey(), d.getValue())); // fused list
            System.out.println(sb);                                             // show
        }                                                                       // end questions
    }                                                                           // end main
}                                                                               // end class
```

```text
error xr-2201 -> d4 0.03252 d1 0.03227 d2 0.01613
card payment refused -> d1 0.03252 d2 0.03252 d3 0.01587
```

**Dry run: "error xr-2201"**

| Doc | BM25 rank | Vector rank | RRF score |
|---|---|---|---|
| d4 | 2 | 1 | 1/62 + 1/61 = 0.01613 + 0.01639 = 0.03252 |
| d1 | 1 | 3 | 1/61 + 1/63 = 0.01639 + 0.01587 = 0.03227 |
| d2 | - | 2 | 1/62 = 0.01613 |

Fusion's job is **recall**: both candidate documents are now in the top 2 whichever search found them. It doesn't guarantee the best one is first (d4 edges out d1 here, and in the second question d1 and d2 tie exactly, broken by id). Putting the best first is the reranker's job.

| Combining method | How | Trade-off |
|---|---|---|
| RRF | Sum of 1 ÷ (k + rank) | No tuning; ignores how much better one result is |
| Weighted scores | α × normalised vector + (1 − α) × normalised BM25 | Can be better, but needs normalisation and tuning α |
| Keyword first, vector fallback | Exact code search, else semantic | Simple; good for ID-heavy domains |

## 7. Reranking the top candidates
> **In one line:** retrieve generously (say 50 by hybrid search), then let a slower, more precise reranker score each question–chunk pair and keep the best 5 for the prompt.
>
> **Picture:** a quick first interview by phone for 50 applicants, then careful in-person interviews for the top few.

A real reranker is a cross-encoder model that reads the question and the chunk together and outputs a relevance score; it's too slow to run over the whole corpus but fine for 50 candidates. This toy reranker gives 1 point for each question word found exactly and 0.8 for a known synonym, divided by the number of question words:

```java
import java.util.*;                                                             // maps, lists

public class ToyReranker {                                                      // re-score fused candidates more carefully
    static final Map<String, String> SYN = Map.of("refused", "declined", "payment", "payments"); // a tiny synonym list

    static double score(String q, String doc) {                                 // relevance of one pair
        List<String> d = Arrays.asList(doc.toLowerCase().split("[^a-z0-9-]+")); // doc words
        String[] qw = q.split(" "); double s = 0;                               // question words
        for (String w : qw) s += d.contains(w) ? 1.0 : (SYN.containsKey(w) && d.contains(SYN.get(w)) ? 0.8 : 0); // exact or synonym
        return s / qw.length;                                                   // 0..1
    }                                                                           // end score

    public static void main(String[] args) {                                    // rerank the fused lists from section 6
        Map<String, String> docs = Map.of("d1", "Error XR-2201 means the payment card was declined", "d2", "Card payments are declined when the bank blocks the transaction", "d3", "How to reset your password after too many failed logins", "d4", "Error XR-3100 means the delivery address is invalid"); // the corpus
        Map<String, List<String>> fused = new LinkedHashMap<>();                // question -> fused candidates
        fused.put("error xr-2201", List.of("d4", "d1", "d2"));                  // from RRF
        fused.put("card payment refused", List.of("d1", "d2", "d3"));           // from RRF
        for (var e : fused.entrySet()) {                                        // each question
            List<String> c = new ArrayList<>(e.getValue());                     // copy to sort
            c.sort(Comparator.comparingDouble((String id) -> -score(e.getKey(), docs.get(id)))); // best first, stable on ties
            StringBuilder sb = new StringBuilder(e.getKey() + " ->");           // report
            for (String id : c) sb.append(String.format(" %s %.3f", id, score(e.getKey(), docs.get(id)))); // reranked list
            System.out.println(sb);                                             // show
        }                                                                       // end questions
    }                                                                           // end main
}                                                                               // end class
```

```text
error xr-2201 -> d1 1.000 d4 0.500 d2 0.000
card payment refused -> d1 0.933 d2 0.867 d3 0.000
```

The reranker puts d1 (the exact code) first for the first question. For the second, d1 (0.933) and d2 (0.867) are both relevant and both stay in the top results.

| Step | Typical size | Cost |
|---|---|---|
| Hybrid retrieval | top 20–100 | milliseconds |
| Reranker (cross-encoder) | scores those 20–100 pairs | tens to hundreds of milliseconds |
| Prompt | best 3–8 chunks | tokens = money and latency |

Reranking usually raises precision@5 and lets you send fewer chunks (cheaper, less distraction). Measure it: compare recall@5 and answer quality with and without the reranker on the golden set.

## 8. Comparing versions before shipping
> **In one line:** every change (chunk size, model, prompt, reranker) runs against the same golden set; compare metrics and list regressions, questions the old version got right and the new one gets wrong, before shipping.
>
> **Picture:** a car's MOT after a repair: it must still pass every test it passed before, not just the one you fixed.

```java
import java.util.*;                                                             // lists

public class EvalCompare {                                                      // old vs new version on the same golden set
    record Result(String q, String cat, boolean hitA, boolean groundedA, boolean hitB, boolean groundedB) {} // per question, both versions

    public static void main(String[] args) {                                    // eight labelled questions
        List<Result> rs = List.of(                                              // results of both runs
            new Result("refund time", "billing", true, true, true, true),       // fine in both
            new Result("sale refunds", "billing", false, false, true, true),    // fixed by B
            new Result("xr-2201 meaning", "errors", false, false, true, true),  // fixed by hybrid search
            new Result("reset password", "account", true, true, true, true),    // fine in both
            new Result("locked account", "account", true, true, true, false),   // B hallucinates
            new Result("delivery time", "shipping", true, true, true, true),    // fine in both
            new Result("express cost", "shipping", true, false, true, true),    // fixed grounding
            new Result("card declined", "billing", true, true, false, false));  // B lost the chunk
        int ha = 0, hb = 0, ga = 0, gb = 0;                                     // counters
        List<String> regress = new ArrayList<>();                               // got worse
        for (Result r : rs) {                                                   // tally
            ha += r.hitA() ? 1 : 0; hb += r.hitB() ? 1 : 0; ga += r.groundedA() ? 1 : 0; gb += r.groundedB() ? 1 : 0; // counts
            boolean okA = r.hitA() && r.groundedA(), okB = r.hitB() && r.groundedB(); // fully correct?
            if (okA && !okB) regress.add(r.q() + " (" + r.cat() + ")");         // a regression
        }                                                                       // end tally
        int n = rs.size();                                                      // questions
        System.out.printf("hit rate   A %d/%d  B %d/%d%n", ha, n, hb, n);        // retrieval
        System.out.printf("grounded   A %d/%d  B %d/%d%n", ga, n, gb, n);        // groundedness
        System.out.println("regressions: " + regress);                          // what broke
        System.out.println(regress.isEmpty() ? "ship B" : "don't ship yet: investigate " + regress.size() + " regressions"); // decision
    }                                                                           // end main
}                                                                               // end class
```

```text
hit rate   A 6/8  B 7/8
grounded   A 5/8  B 6/8
regressions: [locked account (account), card declined (billing)]
don't ship yet: investigate 2 regressions
```

B looks better on averages (hit rate 6 → 7 of 8, grounded 5 → 6 of 8) yet broke two questions that used to work. Averages hide regressions; read them one by one.

| Evaluation method | What it measures | Cost |
|---|---|---|
| Retrieval metrics on labels | Hit rate, recall@k, MRR | Cheap, automatic |
| Rule checks | Citations exist, numbers match, "I don't know" when expected | Cheap |
| LLM-as-judge with a rubric | Groundedness, relevance, completeness per answer | Tokens; check the judge against human labels |
| Human review | Final quality, tone, safety | Slow; sample |
| Online signals | Thumbs up/down, escalations to humans, follow-up rephrasing | Real users; noisy and delayed |

## 9. Common mistakes
> **In one line:** most quality work fails because nobody measures, or measures only averages, or tunes the prompt when retrieval is the problem.
>
> **Picture:** adjusting the oven when the ingredients were wrong.

1. **No golden set:** changes are judged by trying three questions by hand.
2. **Tuning the prompt when the right chunk was never retrieved:** check retrieval metrics first.
3. **Looking only at averages:** a better average can hide regressions on important questions.
4. **No "should say I don't know" questions in the test set,** so over-answering is never caught.
5. **Labels tied to chunk ids,** which break whenever chunking changes; label documents and sections.
6. **Adding raw BM25 and cosine scores** without normalisation; use RRF or normalise and tune.
7. **Pure vector search for codes, names and IDs** that embeddings blur.
8. **Reranking too few candidates** (if the right chunk isn't in the top 50, the reranker can't save it), or too many (latency).
9. **Trusting an LLM judge blindly:** check its verdicts against human labels on a sample.
10. **Testing once at launch:** documents, models and users change; evaluate on every change and monitor online.

## 10. Every-corner checklist
> **In one line:** settle these before claiming a RAG system is good.
>
> **Picture:** the inspection sheet you sign before handing over the keys.

- [ ] Golden set of real questions with labelled relevant documents and reference answers, versioned?
- [ ] Includes unanswerable questions, follow-ups, codes/IDs and each user group?
- [ ] Retrieval metrics tracked: hit rate@k, recall@k, precision@k, MRR?
- [ ] Groundedness checked: rule checks plus a judge model validated on human labels?
- [ ] Answer relevance and "I don't know" accuracy measured?
- [ ] Hybrid search (BM25 + vectors) considered for exact terms?
- [ ] Reranker tried and measured for precision and latency?
- [ ] Version comparison lists regressions, not just averages?
- [ ] Online signals monitored: feedback, escalations, rephrasing, cost and latency?
- [ ] Failure analysis routine: sample bad answers weekly and classify them with the triad?

## 11. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How do you evaluate a RAG system?**
Build a golden set of real questions with labelled relevant documents and reference answers. Measure retrieval (hit rate, recall@k, MRR), groundedness (claims supported by the sources) and answer relevance, using rules, an LLM judge checked against humans, and online feedback.

**Q2. What is the RAG triad?**
Context relevance (were the right chunks retrieved?), groundedness (does the answer stick to them?) and answer relevance (does it answer the question?).

**Q3. Recall@k vs MRR?**
Recall@k is the share of relevant chunks found in the top k; MRR is the average of 1 ÷ rank of the first relevant chunk, so it rewards putting a good chunk early.

**Q4. How do you reduce hallucinations in RAG?**
Better retrieval so the facts are present, a threshold with an "I don't know" path, strict grounding rules, citations checked in code, groundedness checks on claims, low temperature, and less but cleaner context.

**Q5. What is BM25 and why use it alongside vectors?**
A keyword ranking function: rare matching words count more, repeats saturate, long documents are normalised. It finds exact codes, names and rare terms that embeddings blur; vectors find meaning and synonyms.

**Q6. How does reciprocal rank fusion work?**
Each document scores the sum of 1 ÷ (k + rank) across the result lists it appears in (k is often 60). It uses only ranks, so different score scales don't matter and it needs no tuning.

**Q7. What does a reranker do?**
A more precise, slower model (usually a cross-encoder reading question and chunk together) re-scores the top candidates from retrieval, so the best few go into the prompt.

**Q8. What is LLM-as-judge and what are its risks?**
Using a model with a rubric to grade answers (supported? relevant?). Risks: bias toward long or confident answers, inconsistency, cost; validate it against human labels and keep the rubric specific.

**Q9. How do you decide whether to ship a change?**
Run old and new versions on the same golden set, compare metrics, list every regression and review them, check latency and cost, then roll out gradually and watch online signals.

**Q10. What online metrics matter?**
Thumbs up/down, escalation to a human, users rephrasing the same question, citation clicks, "I don't know" rate, latency and cost per answer.

## 12. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for RAG quality.

1. **The team rewrote the prompt three times, but answers about error codes are still wrong.** Check retrieval: the code chunks probably aren't retrieved because embeddings blur codes. Add BM25 (hybrid search) and measure hit rate on code questions.
2. **A new chunking scheme raised the average score but the CFO's favourite question now fails.** Regression hidden by averages. List regressions per question, investigate, and add critical questions as must-pass tests.
3. **The bot says "15 days" when the policy says 5.** Groundedness failure. Add number checks against cited sources, lower temperature, and tighten the prompt; log and review.
4. **Precision@5 is 0.2: the model gets four irrelevant chunks for each good one.** Add a reranker over the top 50, a score threshold, and better metadata filters; send fewer chunks.
5. **Recall@50 is high but recall@5 is low.** The right chunk is found but ranked low: exactly the case for a reranker.
6. **Recall@50 itself is low.** The right chunk isn't found at all: fix chunking, add hybrid search, rewrite queries, or add missing documents. A reranker can't help.
7. **The LLM judge says 95% grounded, but users complain.** Validate the judge on 100 human-labelled answers; refine the rubric (claim by claim), and add online signals.
8. **Follow-up questions like "and in Germany?" get bad answers.** Retrieval sees a vague question. Rewrite it into a standalone question using the chat history, then evaluate follow-ups separately.
9. **After adding a reranker, p95 latency jumped by 800 ms.** Rerank fewer candidates (50 → 20), use a smaller reranker model, or run it only when retrieval confidence is low; measure the quality trade-off.
10. **The golden set breaks every time chunking changes.** Labels use chunk ids. Label documents and sections (or text spans) instead.
11. **The bot never says "I don't know" even for unrelated questions.** Add unanswerable questions to the golden set, tune the score threshold on them, and test the fallback phrase.
12. **Hybrid search with weighted scores behaves oddly after adding documents.** BM25 scales shift with the corpus. Switch to RRF, or normalise scores per query.
13. **Product asks "how accurate is the bot?"** Report the triad on the golden set (for example hit rate 0.92, grounded 0.95, correct "I don't know" 0.88) plus online thumbs-up rate, not a single number.
14. **Quality slowly drops over months without code changes.** Documents changed, new topics appeared, or the model provider updated a model. Refresh the golden set from recent logs, re-run evaluation regularly, and pin model versions.

## 13. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `RetrievalEval`, change q4's retrieved list to c6, c4, c2. What is MRR now?
2. In `GroundedCheck`, add the claim "Orders over 40 pounds ship free." What verdict do you get, and why?
3. In `Bm25`, set b = 0. How do the scores change, and what does b control?
4. In `RrfFusion`, set k to 1. Does d1 now beat d4 for "error xr-2201"?
5. In `ToyReranker`, remove "payment" from the synonym map. What is d2's score?
6. In `EvalCompare`, fix "card declined" for version B. Would you ship now?

## 14. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- RAG triad: context relevance, groundedness, answer relevance; find which one failed first.
- Golden set: real questions, labelled documents, reference answers, unanswerable ones, versioned.
- Hit rate@k (any relevant found), recall@k (share found), precision@k (share relevant), MRR (1 ÷ first rank).
- If the right chunk isn't retrieved, no prompt fixes it.
- Hallucination checks: missing support, changed numbers, flipped negations; judge models for meaning.
- BM25: rare words weigh more, repeats saturate (k1), long documents normalised (b); great for codes.
- Hybrid search + RRF: sum of 1 ÷ (60 + rank); ranks only, no tuning.
- Reranker: precise model over the top 20–100 candidates; raises precision, costs latency.
- Compare versions on the same set and read every regression, not just averages.
- Watch online signals: feedback, escalations, rephrasing, "I don't know" rate, cost, latency.

---

**Next:** [Day 8 practice set](day-08-practice-problems.md), then [Day 9: Spring AI concepts](day-09-spring-ai-concepts.md).
