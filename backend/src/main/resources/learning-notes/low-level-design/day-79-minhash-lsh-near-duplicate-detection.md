# Day 79: Design MinHash and LSH for Near-Duplicate Detection (find the texts that are almost the same as a given one without comparing it with every other: word shingles, a signature of m minimum hashes whose share of equal rows estimates the Jaccard similarity, b bands of r rows hashed into buckets so that similar texts collide, and candidates checked against a threshold; among 10,500 texts with shared boilerplate, 765 candidate pairs instead of 55,119,750 and 73 of 81 near-duplicates kept, and a warning: with 2-row bands the same search had 444,243 candidates)

**Goal:**
- Design a **near-duplicate index**: `add(id, text)`, `remove(id)`, `query(text, t)` and `similarTo(id, t)` (the stored texts whose estimated similarity is at least t), and `estimate(x, y)`. It keeps a signature of m numbers per text, not the text, and answers a query from a few buckets instead of every stored text.
- Get the details right:
  - **Shingles:** the set of runs of w consecutive words; a text shorter than w words is one shingle, and an empty text has none.
  - **MinHash:** m hash functions h_i(x) = (a_i x + b_i) mod P with P = 2^31 − 1; row i of the signature is the smallest h_i over the text's shingles. For two texts, the share of equal rows estimates their **Jaccard similarity**, |A ∩ B| / |A ∪ B|.
  - **LSH banding:** split the m rows into b bands of r rows; two texts are **candidates** if they agree on every row of at least one band. The chance is 1 − (1 − J^r)^b, an S-shaped curve.
  - **Verify:** a candidate is returned only if its estimate reaches the threshold.
  - **Remove and re-add:** a text's buckets go with it.
- Know what interviewers probe:
  - why the share of equal minimums estimates the Jaccard similarity;
  - how b and r place the threshold and what a wrong choice costs;
  - why bands and not one big key or a key per row;
  - false positives against false negatives, and where each comes from;
  - when to use MinHash against SimHash, embeddings or exact matching (as I know them: MinHash with LSH is a standard way to remove near-duplicate web pages and training documents; SimHash, from Charikar, was used for web pages at Google).
- Ready for: "Detect near-duplicate web pages in a crawler", "Find plagiarised essays", "Remove near-duplicate documents from a training set", "Design 'similar items' for a catalogue".

**Run:** `java MinHashLab.java` on JDK 21 (about 27 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac MinHashLab.java MinHashTimed.java && java MinHashTimed` (about 8 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `MinHashLab` printed the same output on 6 runs (md5 `63cd51c2`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks b from 1 to 8, r from 1 to 4, w from 1 to 3, a vocabulary of 2 to 8 words (so texts share shingles often), a hash seed, and 1 to 120 operations on ids 0 to 9: adds (45%, often of an id already stored), removes (15%), queries by text (20%, at thresholds 0, 0.5, 1 or a whole number of rows over m), `similarTo` (15%) and estimates between two stored ids (5%). Texts have 0 to 12 words, sometimes with extra spaces.
  - **The model** is the same rules written again from section 4: its own word splitter (`StringTokenizer`), its own FNV-1a in `BigInteger`, the hashes computed in `BigInteger`, no buckets at all (candidates are found by comparing every stored signature band by band), and the same `Random` draws for a_i and b_i.
  - **Checked:** every query's result and its candidates, every `similarTo` and estimate, and, after every operation, the number of buckets against the number of distinct (band, rows) pairs among the stored texts.
  - 2,000 runs made 54,489 adds (31,099 of them re-adds of a stored id) and compared 42,346 queries and 2,391 estimates.
- **What I simplified, on purpose:**
  - **Word shingles of a fixed w**, split on whitespace, with no lower-casing or punctuation handling; a real pipeline normalises first.
  - **P = 2^31 − 1,** so a x + b fits in a `long`. As I know it, production code often uses 2^61 − 1 with a 128-bit product, or 64-bit hashes of the shingle with a different seed per row; the idea is the same.
  - **Affine hashes are not exactly min-wise independent** (as I know it, the theory wants a stronger family), but the measured means below were within 0.008 of the true Jaccard.
  - **The verify step uses the estimate,** because the index keeps only signatures; keeping the shingle sets would allow an exact check (section 11).
- **Things I changed after a run:**
  - **A mutant that wasn't a bug.** My first list had "the signature keeps the maximum, not the minimum". It passed the accuracy test, and it should: the largest value under one hash function is the smallest under the reversed order, so the share of equal maximums estimates the Jaccard similarity just as well. Only the exact-value tests caught it. I replaced it with a real bug: each row starting at 0 instead of the largest value.
  - **Test 9 was too weak.** The mutant "query returns candidates without checking the estimate" passed every test at first, because test 9's near-copies were all above its threshold. Test 9 now adds a text with 15 of 200 words replaced (estimate 0.602), checks that it is a candidate, and asks at 0.8; the mutant now returns it.
  - **The corpus was too easy.** Its first version used random words only; 735 of 55,119,750 pairs shared any shingle, so every band shape looked good. Real collections share boilerplate, so each text now has one of 50 shared footers and half have one of 20 shared headers; 1,746,331 pairs then share a shingle, and 2-row bands make 444,243 candidates.
- **What the runs showed:**
  - **The estimate's spread is the binomial one:** for J = 0.2, 0.5 and 0.8, the measured standard deviation was 0.100–0.126 with m = 16, 0.049–0.064 with m = 64 and 0.025–0.030 with m = 256, each within 0.005 of √(J(1 − J)/m).
  - **The S-curve matches 1 − (1 − J^r)^b** (within 0.025 in all 15 cells): with b = 20 and r = 5, pairs at J = 0.3 became candidates 6.2% of the time (formula 4.7%), at 0.5 49.4% (47.0%), at 0.7 97.8% (97.5%).
  - **Band shape decides the work:** in the corpus (10,500 texts, 81 pairs at J ≥ 0.8), 50 bands of 2 rows made 444,243 candidate pairs, 20 bands of 5 made 765 and 10 bands of 10 made 116; the first two kept the same 73 true pairs and the third 70.
  - **The errors sit at the threshold:** with 5-row bands, the 11 false pairs kept had a true Jaccard of 0.735–0.798 and the 8 missed ones 0.800–0.832.
  - **Timed:** a signature took 21.3–25.7 us a text (2.2–2.6 ns a hash), an LSH query 14.0–17.1 us, against 542–598 us to compare a query with every signature and 44,990–52,366 us with every shingle set.
- It builds on Day 74 (Bloom filter), Day 75 (HyperLogLog), Day 76 (Count-Min sketch), Day 77 (cuckoo filter) and Day 78 (KLL): the same idea of a small summary in place of the data, here a summary of a set that can be compared with another.

---

## 1. Words you need today
> **In one line:** shingles, Jaccard similarity, minimum hashes, and bands.
>
> **Picture:** a library that receives thousands of manuscripts and must spot the ones copied from each other. A clerk can't read every pair. She gives each manuscript a card of 100 lottery draws ("which of its phrases comes first in shuffle number i?"); two manuscripts that share most phrases win most of the same draws. The cards are filed by groups of 5 draws, and only manuscripts filed together in some group are read side by side.

- **Shingle:** a run of w consecutive words; "the cat sat" has the 2-word shingles "the cat" and "cat sat". A text's shingles are a **set**, so order and repeats of whole shingles don't count.
- **Jaccard similarity:** J(A, B) = |A ∩ B| / |A ∪ B|, from 0 (nothing shared) to 1 (the same set). Two empty sets count as 1 here.
- **MinHash:** for a hash function h, min over A of h(x). For a random h, the chance that A and B have the same minimum is J(A, B): the smallest value over A ∪ B belongs to one element, and the minimums are equal exactly when that element is in A ∩ B.
- **Signature:** the m minimums under m hash functions; the share of equal rows estimates J.
- **Band:** a group of r consecutive rows; m = b × r.
- **Bucket:** the texts whose rows in one band are all equal.
- **Candidate:** a stored text that shares at least one bucket with the query.
- **False positive / false negative:** a pair returned below the threshold / a pair at or above it not returned.

## 2. Requirements
> **In one line:** a fixed-size signature per text, candidates from buckets only, the threshold checked, and an index that stays right through removes and re-adds.
>
> **Picture:** the library's promise: "one card per manuscript, whatever its length; I read only the ones filed together; and when a manuscript is withdrawn, its card leaves every drawer."

- **Functional:** `new Index(m, b, w, seed)` (rejects m or b ≤ 0, b not dividing m, and w ≤ 0), `add(id, text)` (replaces an existing id), `remove(id)`, `query(text, t)`, `similarTo(id, t)` (never the id itself), `estimate(x, y)`, `candidates(signature)`, `bucketCount()`.
- **Guarantees:**
  - **Exact hashing:** every h_i(x) is (a_i x + b_i) mod P exactly, and row i of the signature of {x} is h_i(x) (test 2).
  - **The same set gives the same signature,** whatever the order or repeats (tests 3 and 6), and the signature of A ∪ B is the row-by-row minimum of the two (test 5), so signatures can be built in pieces.
  - **The estimate is close:** within 0.12 of J for 30 pairs at m = 256 (test 4); section 7 measures the spread.
  - **Candidates follow the S-curve:** with b = 20 and r = 5, at least 190 of 200 pairs at J = 0.8 and at most 10 of 200 at J = 0.2 (test 11).
  - **Queries are verified, sorted and exclude the text itself** (tests 3, 8 and 9).
  - **Remove and re-add leave nothing behind** (test 10, and the bucket count in every random run).
  - **Few comparisons:** 2,000 texts with 100 near-copies: all found, under 1% of pairs examined (test 12).
- **Not required:** exact similarity, ranking by similarity, character shingles or normalisation, persistence, thread safety (section 10).

## 3. Entities and responsibilities
> **In one line:** an index class with small overridable steps, a factory, and a model written separately.
>
> **Picture:** the card maker, the filing drawers, and an auditor who reads every card herself.

- **`Index`:** m, b, r, w; the hash coefficients `A` and `B`; `sigs` (id → signature); `buckets` (one map per band, from the band's rows to the ids); `shingleHash`, `shingles`, `h`, `empty`, `signature`, `estimate`, `band`, `add`, `addSet`, `remove`, `candidates`, `query`, `similarTo`, `bucketCount`.
- **`Mk`:** `mk(m, b, w, seed)`. Each mutant and harmless variant is an `Mk` that overrides one small method.
- **The checker:** `suite` (12 tests), `randomRun` (the model check) and `Model` (the rules written again).

## 4. The flow
> **In one line:** shingle, hash, take minimums, file by band; to query, collect the band-mates and check each estimate.
>
> **Picture:** the clerk's routine for each new manuscript.

1. **Shingles:** split the text on whitespace into words; if there are none, the set is empty; if fewer than w, the one shingle is all the words joined by single spaces; otherwise every run of w words, joined by single spaces. Each shingle becomes a number: its 64-bit FNV-1a hash of the UTF-8 bytes, read as unsigned, mod P.
2. **Signature:** start every row at the largest value (`Long.MAX_VALUE`); for each shingle x and each row i, keep min(row i, (a_i x + b_i) mod P). a_i is drawn from [1, P) and b_i from [0, P) by one seeded `Random`.
3. **Add id:** remove the id if present; store the signature; for each band j, add the id to the bucket keyed by rows j r to j r + r − 1.
4. **Remove id:** take its stored signature, remove the id from each of its b buckets, and delete a bucket that becomes empty.
5. **Candidates of a signature:** the union of the b buckets it falls in, sorted by id.
6. **Query:** every candidate (other than the id itself, for `similarTo`) whose estimate, equal rows / m, is at least t.

## 5. APIs
> **In one line:** four calls for the caller, and the hooks a mutant replaces.
>
> **Picture:** the library's front desk.

- **Caller:** `new Index(m, b, w, seed)`, `add(id, text)`, `remove(id)`, `query(text, t)`, `similarTo(id, t)`, `estimate(x, y)`.
- **Hooks:** `shingles`, `h`, `empty`, `signature`, `estimate`, `band`, `addSet`, `remove`, `candidates`, `query`, `similarTo`.
- **In libraries, as I know them:** Python's `datasketch` has `MinHash(num_perm=128)` with `update(bytes)` and `jaccard`, and `MinHashLSH(threshold, num_perm)` that picks b and r for a threshold and offers `insert(key, minhash)`, `query(minhash)` and `remove(key)`; Apache Spark ML has `MinHashLSH` with `approxSimilarityJoin`.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the library's rules, each written after a mix-up.

1. **Start each row at the largest value.** Starting at 0 makes every row 0 whatever the text, so every pair estimates 1.0 and every text shares every bucket: test 9's query at 0.8 returned all 39 other texts, and test 12 examined 199,900 pairs instead of about 100 (7 tests, 1,951 random runs).
2. **A different hash function per row.** With one function, all m rows hold the same minimum and the estimate can only be 0 or 1: a pair with J = 0.44 estimated 1.0 (5 tests, 1,685 runs).
3. **Hash in `long` arithmetic.** Computing a x + b in `int` wraps around; the result is still a scrambled number, so the estimates looked normal and only test 2's exact check caught it (1,522 runs). It is still a bug: the function is no longer the one the design is analysed for, and with P = 2^61 − 1 the same mistake would be made in `long` without a 128-bit product.
4. **The estimate is the share of equal rows, position by position.** Treating the two signatures as sets of values and taking their Jaccard similarity throws away which row each value came from: a pair with J = 0.44 estimated 0.29 (tests 4 and 9, 877 runs).
5. **Bands are OR, rows within a band are AND.** Requiring every band to match is the same as requiring the whole signature to match: test 11 found 0 of 200 pairs at J = 0.8, and test 12 found 2 of 100 near-copies (3 tests, 1,154 runs).
6. **A band's key is all r of its rows.** Leaving one out makes bands of r − 1 rows: the curve moves left and more dissimilar pairs become candidates; test 11 saw 12 of 200 at J = 0.2 against a bound of 10 (test 11 only, 1,594 runs).
7. **Verify every candidate.** Returning candidates unchecked returned test 9's doc 3, a candidate with an estimate of 0.602 for a threshold of 0.8 (test 9 only, 1,011 runs).
8. **`similarTo` leaves out the id itself.** A text is always its own best match (3 tests, 1,677 runs).
9. **Remove from every band.** Clearing only the first band's bucket leaves the id in the others; the next query finds it there, looks up a signature that is gone, and throws a `NullPointerException` (test 10, 1,612 runs).
10. **Re-adding an id removes its old buckets first.** Otherwise the old buckets keep the id: a query for the old text still gets it as a candidate, and after a remove the lookup of its signature throws as in 9 (test 10, 1,808 runs).
11. **Every run of w words is a shingle.** Stopping one early drops the last shingle: 'the cat sat on the mat' gave 4 shingles instead of 5 (test 1, 1,701 runs).
12. **A text shorter than w words is one shingle,** not none; otherwise every short text is empty and all of them look identical to each other (test 1, 977 runs).
- **Harmless:** computing the signature hash by hash instead of shingle by shingle (the same minimums), keying a band by a 64-bit hash of its rows instead of the rows (a collision would only add a candidate, which the verify step checks), and starting an empty text's rows at P instead of `Long.MAX_VALUE` (no hash reaches P, so either marks "no shingle"). Each passed all 12 tests and all 2,000 random runs.
- **Disjoint sets always estimate 0:** for a ≠ 0, x ↦ (a x + b) mod P is a one-to-one map of [0, P), so two different shingle hashes never give the same value in a row, and two texts with no shingle hash in common can't share a minimum. Two different shingles can still hash to the same number mod P, with a chance of about n² / 2P for n shingles.

## 7. The full program
> **In one line:** the index, its mutants, the tests, the model check, and the experiments, in one file.
>
> **Picture:** the whole library, auditor included.

```java
import java.math.BigInteger; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.function.*;

public class MinHashLab {                                                        // MinHash signatures and LSH banding: find near-duplicate texts without comparing every pair
    static final long P = 2_147_483_647L;                                        // 2^31 - 1, a prime: every hash value is in [0, P), and a x + b stays inside a long
    static List<String> words(String text) { List<String> w = new ArrayList<>(); for (String t : text.trim().split("\\s+")) if (!t.isEmpty()) w.add(t); return w; }
    static long fnv(String s) { long h = 0xcbf29ce484222325L; for (byte c : s.getBytes(StandardCharsets.UTF_8)) { h ^= c & 0xff; h *= 0x100000001b3L; } return h; }   // 64-bit FNV-1a

    static class Index {
        final int m, b, r, w; final long[] A, B; final Map<Integer, long[]> sigs = new HashMap<>(); final List<Map<Object, Set<Integer>>> buckets = new ArrayList<>();
        Index(int m, int b, int w, long seed) {
            if (m <= 0 || b <= 0 || m % b != 0 || w <= 0) throw new IllegalArgumentException("need m > 0, b > 0, b dividing m, w > 0");
            this.m = m; this.b = b; this.r = m / b; this.w = w; A = new long[m]; B = new long[m]; Random rnd = new Random(seed);
            for (int i = 0; i < m; i++) { A[i] = 1 + Math.floorMod(rnd.nextLong(), P - 1); B[i] = Math.floorMod(rnd.nextLong(), P); }   // a in [1, P), b in [0, P)
            for (int j = 0; j < b; j++) buckets.add(new HashMap<>());
        }
        long shingleHash(String sh) { return Long.remainderUnsigned(fnv(sh), P); }
        Set<Long> shingles(String text) {                                        // every run of w consecutive words, hashed; a shorter text is one shingle
            List<String> ws = words(text); Set<Long> s = new HashSet<>(); if (ws.isEmpty()) return s;
            if (ws.size() < w) { s.add(shingleHash(String.join(" ", ws))); return s; }
            for (int i = 0; i + w <= ws.size(); i++) s.add(shingleHash(String.join(" ", ws.subList(i, i + w)))); return s;
        }
        long h(int i, long x) { return (A[i] * x + B[i]) % P; }                  // < 2^62 before the remainder: no overflow
        long empty() { return Long.MAX_VALUE; }
        long[] signature(Set<Long> s) { long[] sig = new long[m]; Arrays.fill(sig, empty()); for (long x : s) for (int i = 0; i < m; i++) sig[i] = Math.min(sig[i], h(i, x)); return sig; }
        double estimate(long[] x, long[] y) { int eq = 0; for (int i = 0; i < m; i++) if (x[i] == y[i]) eq++; return eq / (double) m; }
        Object band(long[] sig, int j) { return List.of(Arrays.stream(sig, j * r, (j + 1) * r).boxed().toArray(Long[]::new)); }   // the exact rows j r .. j r + r - 1
        void add(int id, String text) { addSet(id, shingles(text)); }
        void addSet(int id, Set<Long> s) { remove(id); long[] sig = signature(s); sigs.put(id, sig); for (int j = 0; j < b; j++) buckets.get(j).computeIfAbsent(band(sig, j), z -> new TreeSet<>()).add(id); }
        void remove(int id) { long[] sig = sigs.remove(id); if (sig == null) return;
            for (int j = 0; j < b; j++) { Object k = band(sig, j); Set<Integer> s = buckets.get(j).get(k); s.remove(id); if (s.isEmpty()) buckets.get(j).remove(k); } }
        Set<Integer> candidates(long[] sig) { Set<Integer> c = new TreeSet<>(); for (int j = 0; j < b; j++) { Set<Integer> s = buckets.get(j).get(band(sig, j)); if (s != null) c.addAll(s); } return c; }
        List<Integer> query(long[] sig, double t, int self) { List<Integer> out = new ArrayList<>(); for (int id : candidates(sig)) if (id != self && estimate(sig, sigs.get(id)) >= t) out.add(id); return out; }
        List<Integer> query(String text, double t) { return query(signature(shingles(text)), t, Integer.MIN_VALUE); }
        List<Integer> similarTo(int id, double t) { long[] s = sigs.get(id); return s == null ? List.of() : query(s, t, id); }
        double estimate(int x, int y) { return estimate(sigs.get(x), sigs.get(y)); }
        int bucketCount() { int c = 0; for (var mp : buckets) c += mp.size(); return c; }
    }
    interface Mk { Index mk(int m, int b, int w, long seed); }
    static final Mk REAL = Index::new;
    static final Map<String, Mk> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("each row starts at 0 instead of the largest value", (m, b, w, s) -> new Index(m, b, w, s) { long empty() { return 0; } });
        MUTANTS.put("every row uses the same hash function", (m, b, w, s) -> new Index(m, b, w, s) { long h(int i, long x) { return super.h(0, x); } });
        MUTANTS.put("a x + b computed in int arithmetic", (m, b, w, s) -> new Index(m, b, w, s) { long h(int i, long x) { return Math.floorMod((int) A[i] * (int) x + (int) B[i], (int) P); } });
        MUTANTS.put("the estimate is the Jaccard of the signature values as sets", (m, b, w, s) -> new Index(m, b, w, s) { double estimate(long[] x, long[] y) { Set<Long> a = new HashSet<>(), u = new HashSet<>();
            for (long v : x) { a.add(v); u.add(v); } Set<Long> bb = new HashSet<>(); for (long v : y) { bb.add(v); u.add(v); } a.retainAll(bb); return a.size() / (double) u.size(); } });
        MUTANTS.put("a candidate must match in every band (AND, not OR)", (m, b, w, s) -> new Index(m, b, w, s) { Set<Integer> candidates(long[] sig) { Set<Integer> c = null;
            for (int j = 0; j < b; j++) { Set<Integer> st = buckets.get(j).get(band(sig, j)); Set<Integer> x = st == null ? new TreeSet<>() : new TreeSet<>(st); if (c == null) c = x; else c.retainAll(x); } return c; } });
        MUTANTS.put("a band leaves out its last row", (m, b, w, s) -> new Index(m, b, w, s) { Object band(long[] sig, int j) { return List.of(Arrays.stream(sig, j * r, (j + 1) * r - 1).boxed().toArray(Long[]::new)); } });
        MUTANTS.put("query returns candidates without checking the estimate", (m, b, w, s) -> new Index(m, b, w, s) { List<Integer> query(long[] sig, double t, int self) { List<Integer> o = new ArrayList<>(); for (int id : candidates(sig)) if (id != self) o.add(id); return o; } });
        MUTANTS.put("similarTo returns the document itself", (m, b, w, s) -> new Index(m, b, w, s) { List<Integer> similarTo(int id, double t) { long[] sg = sigs.get(id); return sg == null ? List.of() : query(sg, t, Integer.MIN_VALUE); } });
        MUTANTS.put("remove clears only the first band's bucket", (m, b, w, s) -> new Index(m, b, w, s) { void remove(int id) { long[] sig = sigs.remove(id); if (sig == null) return;
            Object k = band(sig, 0); Set<Integer> st = buckets.get(0).get(k); st.remove(id); if (st.isEmpty()) buckets.get(0).remove(k); } });
        MUTANTS.put("re-adding an id leaves its old buckets behind", (m, b, w, s) -> new Index(m, b, w, s) { void addSet(int id, Set<Long> st) { long[] sig = signature(st); sigs.put(id, sig);
            for (int j = 0; j < b; j++) buckets.get(j).computeIfAbsent(band(sig, j), z -> new TreeSet<>()).add(id); } });
        MUTANTS.put("shingling stops one shingle early", (m, b, w, s) -> new Index(m, b, w, s) { Set<Long> shingles(String text) { List<String> ws = words(text); Set<Long> st = new HashSet<>(); if (ws.isEmpty()) return st;
            if (ws.size() < w) { st.add(shingleHash(String.join(" ", ws))); return st; } for (int i = 0; i + w < ws.size(); i++) st.add(shingleHash(String.join(" ", ws.subList(i, i + w)))); return st; } });
        MUTANTS.put("a text shorter than w words gets no shingle", (m, b, w, s) -> new Index(m, b, w, s) { Set<Long> shingles(String text) { return words(text).size() < w ? new HashSet<>() : super.shingles(text); } });
        HARMLESS.put("the signature loops hash by hash instead of shingle by shingle", (m, b, w, s) -> new Index(m, b, w, s) { long[] signature(Set<Long> st) { long[] sig = new long[m];
            for (int i = 0; i < m; i++) { long best = empty(); for (long x : st) best = Math.min(best, h(i, x)); sig[i] = best; } return sig; } });
        HARMLESS.put("a band's key is a 64-bit hash of its rows, not the rows", (m, b, w, s) -> new Index(m, b, w, s) { Object band(long[] sig, int j) { long k = 1125899906842597L; for (int i = j * r; i < (j + 1) * r; i++) k = 31 * k + sig[i]; return k; } });
        HARMLESS.put("an empty text's rows hold P instead of Long.MAX_VALUE", (m, b, w, s) -> new Index(m, b, w, s) { long empty() { return P; } });
    }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) { String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); } expect(name, got == null, got); }
    static double jaccard(Set<Long> a, Set<Long> b) { if (a.isEmpty() && b.isEmpty()) return 1; Set<Long> i = new HashSet<>(a); i.retainAll(b); return i.size() / (double) (a.size() + b.size() - i.size()); }
    static Set<Long>[] pair(Random rnd, int inter, int onlyA, int onlyB) {         // two sets with |A n B| = inter: Jaccard = inter / (inter + onlyA + onlyB)
        Set<Long> u = new HashSet<>(); while (u.size() < inter + onlyA + onlyB) u.add((long) rnd.nextInt((int) P)); List<Long> l = new ArrayList<>(u); Collections.shuffle(l, rnd);
        @SuppressWarnings("unchecked") Set<Long>[] p = new Set[] { new HashSet<>(l.subList(0, inter + onlyA)), new HashSet<>(l.subList(0, inter)) }; p[1].addAll(l.subList(inter + onlyA, l.size())); return p;
    }
    static String text(Random rnd, int n, int vocab) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(i > 0 ? " " : "").append("w").append(rnd.nextInt(vocab)); return sb.toString(); }
    static String edit(Random rnd, String t, int edits, int vocab) { String[] ws = t.split(" "); for (int e = 0; e < edits; e++) ws[rnd.nextInt(ws.length)] = "w" + rnd.nextInt(vocab); return String.join(" ", ws); }
    static void suite(Mk mk) {
        test("1 shingles (w = 2): 'the cat sat on the mat' 5, 'the the the' 1, 'hello' 1, '' 0; w = 1: '  a   b  ' 2", () -> { Index x = mk.mk(4, 2, 2, 1), y = mk.mk(4, 2, 1, 1), z = mk.mk(4, 2, 3, 1);
            int[] c = { x.shingles("the cat sat on the mat").size(), x.shingles("the the the").size(), z.shingles("hello").size(), x.shingles("").size(), y.shingles("  a   b  ").size() };
            return Arrays.equals(c, new int[] { 5, 1, 1, 0, 2 }) ? null : Arrays.toString(c); });
        test("2 h(i, x) = (a x + b) mod P exactly, for 1,000 random rows and shingles and x = P - 1", () -> { Index x = mk.mk(64, 8, 2, 2); Random r = new Random(3); BigInteger p = BigInteger.valueOf(P);
            for (int t = 0; t < 1_000; t++) { int i = r.nextInt(64); long v = t == 0 ? P - 1 : r.nextInt((int) P); long want = BigInteger.valueOf(x.A[i]).multiply(BigInteger.valueOf(v)).add(BigInteger.valueOf(x.B[i])).mod(p).longValue();
                if (x.h(i, v) != want) return "row " + i + " x " + v + ": " + x.h(i, v) + " not " + want; long[] sg = x.signature(Set.of(v)); if (sg[i] != want) return "signature of {x} row " + i + ": " + sg[i]; } return null; });
        test("3 the same text twice: estimate 1.0, and each finds the other in all 16 bands", () -> { Index x = mk.mk(64, 16, 3, 4); String t = text(new Random(5), 40, 50); x.add(1, t); x.add(2, t);
            int shared = 0; for (int j = 0; j < 16; j++) { Set<Integer> s = x.buckets.get(j).get(x.band(x.sigs.get(1), j)); if (s != null && s.contains(2)) shared++; }
            return x.estimate(1, 2) == 1.0 && shared == 16 && x.similarTo(1, 1.0).equals(List.of(2)) ? null : x.estimate(1, 2) + ", shared bands " + shared; });
        test("4 m = 256: the estimate is within 0.12 of the true Jaccard for 30 pairs with Jaccard 0.1 to 0.9", () -> { Index x = mk.mk(256, 32, 1, 6); Random r = new Random(7);
            for (int t = 0; t < 30; t++) { int inter = 10 + r.nextInt(81), only = 100 - inter; Set<Long>[] p = pair(r, inter, only / 2, only - only / 2); double tr = jaccard(p[0], p[1]), es = x.estimate(x.signature(p[0]), x.signature(p[1]));
                if (Math.abs(es - tr) > 0.12) return String.format("true %.3f, estimate %.3f", tr, es); } return null; });
        test("5 the signature of A u B is the row-by-row minimum of A's and B's", () -> { Index x = mk.mk(32, 4, 1, 8); Random r = new Random(9); Set<Long>[] p = pair(r, 20, 30, 25); Set<Long> u = new HashSet<>(p[0]); u.addAll(p[1]);
            long[] a = x.signature(p[0]), bb = x.signature(p[1]), c = x.signature(u); for (int i = 0; i < 32; i++) if (c[i] != Math.min(a[i], bb[i])) return "row " + i; return null; });
        test("6 order and repeats don't matter: 'a b c a b c' and 'b c a b c a' (w = 2) have the same shingles and signature", () -> { Index x = mk.mk(16, 4, 2, 10);
            return x.shingles("a b c a b c").equals(x.shingles("b c a b c a")) && Arrays.equals(x.signature(x.shingles("a b c a b c")), x.signature(x.shingles("b c a b c a"))) ? null : "differ"; });
        test("7 the constructor rejects m = 100 with b = 7, m = 0, and w = 0", () -> { int ok = 0; for (int[] c : new int[][] { { 100, 7, 2 }, { 0, 1, 2 }, { 8, 2, 0 } }) try { mk.mk(c[0], c[1], c[2], 1); } catch (IllegalArgumentException e) { ok++; }
            return ok == 3 ? null : ok + " of 3 rejected"; });
        test("8 two empty texts: estimate 1.0 and found; an empty text and 'a b' (w = 1): estimate 0.0", () -> { Index x = mk.mk(16, 4, 1, 11); x.add(1, ""); x.add(2, "   "); x.add(3, "a b");
            return x.estimate(1, 2) == 1.0 && x.estimate(1, 3) == 0.0 && x.similarTo(1, 0.5).equals(List.of(2)) ? null : x.estimate(1, 2) + " " + x.estimate(1, 3) + " " + x.similarTo(1, 0.5); });
        test("9 query at 0.8: two near-copies of doc 0 found, sorted, without doc 0; doc 3 is a candidate but below 0.8; an unrelated text finds nothing at 0.3", () -> { Index x = mk.mk(128, 32, 3, 12); Random r = new Random(13); String base = text(r, 200, 400);
            x.add(0, base); x.add(4, edit(r, base, 2, 400)); x.add(2, edit(r, base, 4, 400)); x.add(3, edit(r, base, 15, 400)); for (int i = 5; i < 40; i++) x.add(i, text(r, 200, 400)); x.add(1, edit(r, base, 150, 400));
            List<Integer> got = x.similarTo(0, 0.8), none = x.query(text(r, 200, 400), 0.3); boolean c3 = x.candidates(x.sigs.get(0)).contains(3);
            return got.equals(List.of(2, 4)) && c3 && none.isEmpty() ? null : got + " " + c3 + " " + none + String.format(" (doc 3 estimate %.3f)", x.estimate(0, 3)); });
        test("10 re-add id 1 with a new text, then remove it: no bucket left, and neither text finds it", () -> { Index x = mk.mk(32, 8, 2, 14); Random r = new Random(15); String t1 = text(r, 30, 60), t2 = text(r, 30, 60);
            x.add(1, t1); x.add(1, t2); x.add(2, t2); x.remove(1); return x.query(t1, 0.0).isEmpty() && x.query(t2, 0.0).equals(List.of(2)) && x.bucketCount() == 8 ? null : x.query(t1, 0.0) + " " + x.query(t2, 0.0) + " buckets " + x.bucketCount(); });
        test("11 b = 20, r = 5: pairs with Jaccard 0.8 are candidates at least 190 times of 200, pairs with 0.2 at most 10", () -> { Random r = new Random(16); int hi = 0, lo = 0;
            for (int t = 0; t < 200; t++) { Index x = mk.mk(100, 20, 1, 100 + t); Set<Long>[] p = pair(r, 80, 10, 10); x.addSet(1, p[0]); if (x.candidates(x.signature(p[1])).contains(1)) hi++;
                Set<Long>[] q = pair(r, 20, 40, 40); x.addSet(2, q[0]); if (x.candidates(x.signature(q[1])).contains(2)) lo++; } return hi >= 190 && lo <= 10 ? null : hi + " and " + lo; });
        test("12 2,000 documents with 100 near-copies (Jaccard >= 0.8 by construction): all 100 found, under 1% of pairs examined", () -> { Index x = mk.mk(100, 20, 3, 17); Random r = new Random(18); String[] d = new String[2_000];
            for (int i = 0; i < 1_900; i++) d[i] = text(r, 100, 5_000); for (int i = 1_900; i < 2_000; i++) d[i] = edit(r, d[i - 1_900], 1, 5_000); for (int i = 0; i < 2_000; i++) x.add(i, d[i]);
            int found = 0; long examined = 0; for (int i = 1_900; i < 2_000; i++) { Set<Integer> c = x.candidates(x.sigs.get(i)); examined += c.size() - 1; if (x.similarTo(i, 0.5).contains(i - 1_900)) found++; }
            return found == 100 && examined < 0.01 * 100 * 1_999 ? null : found + " found, " + examined + " examined"; });
    }
    static int failsOf(Mk mk) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(mk); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    // the model: the same rules written again from section 4, with BigInteger arithmetic, its own word splitter and FNV-1a, and candidates found by comparing every stored document band by band
    static final class Model {
        final int m, b, r, w; final BigInteger p = BigInteger.valueOf(P); final BigInteger[] a, c; final TreeMap<Integer, long[]> docs = new TreeMap<>();
        Model(int m, int b, int w, long seed) { this.m = m; this.b = b; r = m / b; this.w = w; a = new BigInteger[m]; c = new BigInteger[m]; Random rnd = new Random(seed);
            for (int i = 0; i < m; i++) { a[i] = BigInteger.valueOf(rnd.nextLong()).mod(p.subtract(BigInteger.ONE)).add(BigInteger.ONE); c[i] = BigInteger.valueOf(rnd.nextLong()).mod(p); } }
        long shHash(String s) { BigInteger h = new BigInteger("14695981039346656037"), mod = BigInteger.ONE.shiftLeft(64), pr = new BigInteger("1099511628211");
            for (char ch : s.toCharArray()) h = h.xor(BigInteger.valueOf(ch)).multiply(pr).mod(mod); return h.mod(p).longValue(); }
        long[] sig(String text) { StringTokenizer st = new StringTokenizer(text, " "); List<String> ws = new ArrayList<>(); while (st.hasMoreTokens()) ws.add(st.nextToken());
            TreeSet<Long> sh = new TreeSet<>(); int n = ws.size(); if (n > 0 && n < w) sh.add(shHash(String.join(" ", ws))); for (int i = 0; i + w <= n; i++) sh.add(shHash(String.join(" ", ws.subList(i, i + w))));
            long[] s = new long[m]; for (int i = 0; i < m; i++) { BigInteger best = null; for (long x : sh) { BigInteger v = a[i].multiply(BigInteger.valueOf(x)).add(c[i]).mod(p); if (best == null || v.compareTo(best) < 0) best = v; } s[i] = best == null ? -1 : best.longValue(); } return s; }
        double est(long[] x, long[] y) { int e = 0; for (int i = 0; i < m; i++) if (x[i] == y[i]) e++; return (double) e / m; }
        boolean shareBand(long[] x, long[] y) { for (int j = 0; j < b; j++) if (Arrays.equals(x, j * r, j * r + r, y, j * r, j * r + r)) return true; return false; }
        List<Integer> cands(long[] s) { List<Integer> o = new ArrayList<>(); for (var e : docs.entrySet()) if (shareBand(s, e.getValue())) o.add(e.getKey()); return o; }
        List<Integer> q(long[] s, double t, Integer self) { List<Integer> o = new ArrayList<>(); for (int id : cands(s)) if (!Objects.equals(id, self) && est(s, docs.get(id)) >= t) o.add(id); return o; }
        int buckets() { Set<String> k = new HashSet<>(); for (long[] s : docs.values()) for (int j = 0; j < b; j++) k.add(j + ":" + Arrays.toString(Arrays.copyOfRange(s, j * r, j * r + r))); return k.size(); }
    }
    static String randomRun(Mk mk, long seed, int[] st) {                       // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int bb = 1 + r.nextInt(8), rr = 1 + r.nextInt(4), w = 1 + r.nextInt(3), V = 2 + r.nextInt(7); long sd = r.nextInt(1_000);
            Index x = mk.mk(bb * rr, bb, w, sd); Model md = new Model(bb * rr, bb, w, sd); Map<Integer, String> texts = new HashMap<>();
            for (int op = 0, ops = 1 + r.nextInt(120); op < ops; op++) {
                int kind = r.nextInt(100), id = r.nextInt(10); String t = (r.nextInt(4) == 0 ? "  " : "") + text(r, r.nextInt(13), V) + (r.nextInt(4) == 0 ? " " : "");
                double th = switch (r.nextInt(4)) { case 0 -> 0.0; case 1 -> 0.5; case 2 -> 1.0; default -> r.nextInt(bb * rr + 1) / (double) (bb * rr); };
                if (kind < 45) { if (texts.containsKey(id) && st != null) st[3]++; x.add(id, t); md.docs.put(id, md.sig(t)); texts.put(id, t); if (st != null) st[0]++; }
                else if (kind < 60) { x.remove(id); md.docs.remove(id); texts.remove(id); }
                else if (kind < 80) { long[] s = md.sig(t); List<Integer> a1 = x.query(t, th), b1 = md.q(s, th, null); if (!a1.equals(b1)) return "op " + op + ": query " + a1 + ", model " + b1;
                    List<Integer> a2 = new ArrayList<>(x.candidates(x.signature(x.shingles(t)))), b2 = md.cands(s); if (!a2.equals(b2)) return "op " + op + ": candidates " + a2 + ", model " + b2; if (st != null) st[1]++; }
                else if (kind < 95) { List<Integer> a1 = x.similarTo(id, th), b1 = md.docs.containsKey(id) ? md.q(md.docs.get(id), th, id) : List.of(); if (!a1.equals(b1)) return "op " + op + ": similarTo(" + id + ") " + a1 + ", model " + b1; if (st != null) st[1]++; }
                else { int y = r.nextInt(10); if (md.docs.containsKey(id) && md.docs.containsKey(y)) { double e1 = x.estimate(id, y), e2 = md.est(md.docs.get(id), md.docs.get(y)); if (e1 != e2) return "op " + op + ": estimate " + e1 + ", model " + e2; if (st != null) st[2]++; } }
                if (x.bucketCount() != md.buckets()) return "op " + op + ": " + x.bucketCount() + " buckets, model " + md.buckets();
            }
            return null;
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }

    public static void main(String[] args) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            System.out.printf("  %-60s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        int[] st = new int[4]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (b 1-8, r 1-4, w 1-3, 2-8 distinct words, 1-120 adds, removes and queries): real design fails %d of 2,000%n", realBad);
        System.out.printf("  adds %,d (re-adds of a stored id %,d); queries compared %,d; estimates compared %,d%n", st[0], st[3], st[1], st[2]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-60s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        System.out.println("estimate against m (1,000 fresh pairs of 200-element unions and fresh hash seeds per cell; theory: sd = sqrt(J (1 - J) / m)):");
        for (double J : new double[] { 0.2, 0.5, 0.8 }) { StringBuilder sb = new StringBuilder(String.format("  J %.1f:", J)); Random r = new Random(800 + (int) (J * 10));
            for (int m : new int[] { 16, 64, 256 }) { double sum = 0, sq = 0; int inter = (int) Math.round(200 * J), only = 200 - inter;
                for (int t = 0; t < 1_000; t++) { Index x = REAL.mk(m, 1, 1, r.nextLong()); Set<Long>[] p = pair(r, inter, only / 2, only - only / 2); double e = x.estimate(x.signature(p[0]), x.signature(p[1])); sum += e; sq += e * e; }
                double mean = sum / 1_000, sd = Math.sqrt(sq / 1_000 - mean * mean); sb.append(String.format("  m %3d mean %.3f sd %.3f (theory %.3f)", m, mean, sd, Math.sqrt(J * (1 - J) / m))); }
            System.out.println(sb); }
        System.out.println("chance that a pair becomes a candidate (m = 100, 1,000 fresh pairs per cell, measured / 1 - (1 - J^r)^b):");
        for (int[] br : new int[][] { { 50, 2 }, { 20, 5 }, { 10, 10 } }) { StringBuilder sb = new StringBuilder(String.format("  b %2d r %2d (threshold about %.2f):", br[0], br[1], Math.pow(1.0 / br[0], 1.0 / br[1]))); Random r = new Random(900 + br[0]);
            for (int jj = 1; jj <= 9; jj += 2) { double J = jj / 10.0; int hit = 0; for (int t = 0; t < 1_000; t++) { Index x = REAL.mk(100, br[0], 1, r.nextLong()); Set<Long>[] p = pair(r, jj * 10, 50 - jj * 5, 50 - jj * 5);
                    x.addSet(1, p[0]); if (x.candidates(x.signature(p[1])).contains(1)) hit++; }
                sb.append(String.format("  J %.1f: %.3f/%.3f", J, hit / 1_000.0, 1 - Math.pow(1 - Math.pow(J, br[1]), br[0]))); }
            System.out.println(sb); }
        System.out.println("near-duplicate search: 10,000 texts (80 random words of 20,000, one of 50 shared 20-word footers, half with one of 20 shared 10-word headers), plus 500 copies of random texts with 1-20 words replaced (w = 3, m = 100, keep estimate >= 0.8):");
        { Random r = new Random(1000); int N = 10_000, C = 500; String[] d = new String[N + C]; String[] foot = new String[50], head = new String[20]; for (int i = 0; i < 50; i++) foot[i] = text(r, 20, 20_000); for (int i = 0; i < 20; i++) head[i] = text(r, 10, 20_000);
          for (int i = 0; i < N; i++) d[i] = (r.nextBoolean() ? head[r.nextInt(20)] + " " : "") + text(r, 80, 20_000) + " " + foot[r.nextInt(50)]; for (int i = N; i < N + C; i++) d[i] = edit(r, d[r.nextInt(N)], 1 + r.nextInt(20), 20_000);
          Index sh = REAL.mk(1, 1, 3, 1); List<Set<Long>> S = new ArrayList<>(); Map<Long, List<Integer>> inv = new HashMap<>(); for (int i = 0; i < d.length; i++) { Set<Long> s = sh.shingles(d[i]); S.add(s); for (long v : s) inv.computeIfAbsent(v, z -> new ArrayList<>()).add(i); }
          Map<Long, Integer> shared = new HashMap<>(); for (List<Integer> l : inv.values()) for (int a = 0; a < l.size(); a++) for (int c = a + 1; c < l.size(); c++) shared.merge((long) l.get(a) * 100_000 + l.get(c), 1, Integer::sum);
          Map<Long, Double> J = new HashMap<>(); int hi = 0, mid = 0; for (var e : shared.entrySet()) { int a = (int) (e.getKey() / 100_000), c = (int) (e.getKey() % 100_000); double j = e.getValue() / (double) (S.get(a).size() + S.get(c).size() - e.getValue()); J.put(e.getKey(), j); if (j >= 0.8) hi++; else if (j >= 0.5) mid++; }
          long all = (long) d.length * (d.length - 1) / 2; System.out.printf("  exact (inverted index): %,d of %,d pairs share a shingle; %,d have Jaccard >= 0.8, %,d between 0.5 and 0.8%n", shared.size(), all, hi, mid);
          for (int[] br : new int[][] { { 50, 2 }, { 20, 5 }, { 10, 10 } }) { Index x = REAL.mk(100, br[0], 3, 1001); for (int i = 0; i < d.length; i++) x.addSet(i, S.get(i));
            Set<Long> cand = new HashSet<>(); for (var mp : x.buckets) for (Set<Integer> s : mp.values()) { Integer[] ids = s.toArray(new Integer[0]); for (int a = 0; a < ids.length; a++) for (int c = a + 1; c < ids.length; c++) cand.add((long) ids[a] * 100_000 + ids[c]); }
            int tp = 0, fp = 0, fn; double fpLo = 1, fpHi = 0, fnLo = 1, fnHi = 0; for (long k : cand) { int a = (int) (k / 100_000), c = (int) (k % 100_000); double j = J.getOrDefault(k, 0.0); if (x.estimate(a, c) >= 0.8) { if (j >= 0.8) tp++; else { fp++; fpLo = Math.min(fpLo, j); fpHi = Math.max(fpHi, j); } } else if (j >= 0.8) { fnLo = Math.min(fnLo, j); fnHi = Math.max(fnHi, j); } } fn = hi - tp;
            int lost = 0; for (var e : J.entrySet()) if (e.getValue() >= 0.8 && !cand.contains(e.getKey())) { lost++; fnLo = Math.min(fnLo, e.getValue()); fnHi = Math.max(fnHi, e.getValue()); }
            System.out.printf("  b %2d r %2d: candidate pairs %,7d (%.4f%% of all); kept %,d: %,d true (Jaccard >= 0.8), %,d false; missed %,d (%,d never candidates, %,d estimated below 0.8)%n", br[0], br[1], cand.size(), 100.0 * cand.size() / all, tp + fp, tp, fp, fn, lost, fn - lost);
            System.out.printf("             true Jaccard of the false ones %.3f-%.3f, of the missed ones %.3f-%.3f%n", fpLo, fpHi, fnLo, fnHi); } }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 shingles (w = 2): 'the cat sat on the mat' 5, 'the the the' 1, 'hello' 1, '' 0; w = 1: '  a   b  ' 2
  PASS 2 h(i, x) = (a x + b) mod P exactly, for 1,000 random rows and shingles and x = P - 1
  PASS 3 the same text twice: estimate 1.0, and each finds the other in all 16 bands
  PASS 4 m = 256: the estimate is within 0.12 of the true Jaccard for 30 pairs with Jaccard 0.1 to 0.9
  PASS 5 the signature of A u B is the row-by-row minimum of A's and B's
  PASS 6 order and repeats don't matter: 'a b c a b c' and 'b c a b c a' (w = 2) have the same shingles and signature
  PASS 7 the constructor rejects m = 100 with b = 7, m = 0, and w = 0
  PASS 8 two empty texts: estimate 1.0 and found; an empty text and 'a b' (w = 1): estimate 0.0
  PASS 9 query at 0.8: two near-copies of doc 0 found, sorted, without doc 0; doc 3 is a candidate but below 0.8; an unrelated text finds nothing at 0.3
  PASS 10 re-add id 1 with a new text, then remove it: no bucket left, and neither text finds it
  PASS 11 b = 20, r = 5: pairs with Jaccard 0.8 are candidates at least 190 times of 200, pairs with 0.2 at most 10
  PASS 12 2,000 documents with 100 near-copies (Jaccard >= 0.8 by construction): all 100 found, under 1% of pairs examined
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  each row starts at 0 instead of the largest value            killed by 7 tests | random runs: fails 1,951 of 2,000; first: seed 1: op 3: query [2], model []
  every row uses the same hash function                        killed by 5 tests | random runs: fails 1,685 of 2,000; first: seed 1: op 10: 21 buckets, model 20
  a x + b computed in int arithmetic                           killed by 1 test  | random runs: fails 1,522 of 2,000; first: seed 1: op 12: query [7], model []
  the estimate is the Jaccard of the signature values as sets  killed by 2 tests | random runs: fails   877 of 2,000; first: seed 1: op 34: query [], model [7]
  a candidate must match in every band (AND, not OR)           killed by 3 tests | random runs: fails 1,154 of 2,000; first: seed 1: op 12: candidates [], model [7]
  a band leaves out its last row                               killed by 1 test  | random runs: fails 1,594 of 2,000; first: seed 1: op 3: candidates [2], model []
  query returns candidates without checking the estimate       killed by 1 test  | random runs: fails 1,011 of 2,000; first: seed 1: op 12: query [7], model []
  similarTo returns the document itself                        killed by 3 tests | random runs: fails 1,677 of 2,000; first: seed 1: op 18: similarTo(5) [5], model []
  remove clears only the first band's bucket                   killed by 1 test  | random runs: fails 1,612 of 2,000; first: seed 1: op 4: 13 buckets, model 7
  re-adding an id leaves its old buckets behind                killed by 1 test  | random runs: fails 1,808 of 2,000; first: seed 1: op 4: 14 buckets, model 7
  shingling stops one shingle early                            killed by 1 test  | random runs: fails 1,701 of 2,000; first: seed 1: op 10: 19 buckets, model 20
  a text shorter than w words gets no shingle                  killed by 1 test  | random runs: fails   977 of 2,000; first: seed 1: op 11: 20 buckets, model 27
  12/12 mutants killed
random runs (b 1-8, r 1-4, w 1-3, 2-8 distinct words, 1-120 adds, removes and queries): real design fails 0 of 2,000
  adds 54,489 (re-adds of a stored id 31,099); queries compared 42,346; estimates compared 2,391
variants that look like bugs but never broke a random run (tests they fail are shown):
  the signature loops hash by hash instead of shingle by shingle 0 failing tests, fails 0 of 2,000
  a band's key is a 64-bit hash of its rows, not the rows      0 failing tests, fails 0 of 2,000
  an empty text's rows hold P instead of Long.MAX_VALUE        0 failing tests, fails 0 of 2,000
estimate against m (1,000 fresh pairs of 200-element unions and fresh hash seeds per cell; theory: sd = sqrt(J (1 - J) / m)):
  J 0.2:  m  16 mean 0.197 sd 0.100 (theory 0.100)  m  64 mean 0.197 sd 0.052 (theory 0.050)  m 256 mean 0.199 sd 0.026 (theory 0.025)
  J 0.5:  m  16 mean 0.492 sd 0.126 (theory 0.125)  m  64 mean 0.503 sd 0.064 (theory 0.063)  m 256 mean 0.499 sd 0.030 (theory 0.031)
  J 0.8:  m  16 mean 0.803 sd 0.100 (theory 0.100)  m  64 mean 0.800 sd 0.049 (theory 0.050)  m 256 mean 0.800 sd 0.025 (theory 0.025)
chance that a pair becomes a candidate (m = 100, 1,000 fresh pairs per cell, measured / 1 - (1 - J^r)^b):
  b 50 r  2 (threshold about 0.14):  J 0.1: 0.408/0.395  J 0.3: 0.992/0.991  J 0.5: 1.000/1.000  J 0.7: 1.000/1.000  J 0.9: 1.000/1.000
  b 20 r  5 (threshold about 0.55):  J 0.1: 0.000/0.000  J 0.3: 0.062/0.047  J 0.5: 0.494/0.470  J 0.7: 0.978/0.975  J 0.9: 1.000/1.000
  b 10 r 10 (threshold about 0.79):  J 0.1: 0.000/0.000  J 0.3: 0.000/0.000  J 0.5: 0.009/0.010  J 0.7: 0.236/0.249  J 0.9: 0.987/0.986
near-duplicate search: 10,000 texts (80 random words of 20,000, one of 50 shared 20-word footers, half with one of 20 shared 10-word headers), plus 500 copies of random texts with 1-20 words replaced (w = 3, m = 100, keep estimate >= 0.8):
  exact (inverted index): 1,746,331 of 55,119,750 pairs share a shingle; 81 have Jaccard >= 0.8, 251 between 0.5 and 0.8
  b 50 r  2: candidate pairs 444,243 (0.8060% of all); kept 84: 73 true (Jaccard >= 0.8), 11 false; missed 8 (0 never candidates, 8 estimated below 0.8)
             true Jaccard of the false ones 0.735-0.798, of the missed ones 0.800-0.832
  b 20 r  5: candidate pairs     765 (0.0014% of all); kept 84: 73 true (Jaccard >= 0.8), 11 false; missed 8 (0 never candidates, 8 estimated below 0.8)
             true Jaccard of the false ones 0.735-0.798, of the missed ones 0.800-0.832
  b 10 r 10: candidate pairs     116 (0.0002% of all); kept 78: 70 true (Jaccard >= 0.8), 8 false; missed 11 (7 never candidates, 4 estimated below 0.8)
             true Jaccard of the false ones 0.735-0.798, of the missed ones 0.800-0.862
```

- **The estimate behaves like a coin count:** each row is an independent-looking trial that succeeds with chance J, so the estimate's standard deviation is √(J(1 − J)/m). Measured: 0.100 at J = 0.2 and m = 16 (theory 0.100), 0.064 at J = 0.5 and m = 64 (0.063), 0.025 at J = 0.8 and m = 256 (0.025). Four times the rows halves the error. The means were within 0.008 of J in every cell.
- **The S-curve:** the measured chance of becoming a candidate stayed within 0.025 of 1 − (1 − J^r)^b in every cell. Its steep part sits near (1/b)^(1/r): 0.14 for b = 50 and r = 2, 0.55 for b = 20 and r = 5, 0.79 for b = 10 and r = 10. With 10 bands of 10 rows, pairs at J = 0.7 became candidates only 23.6% of the time, so a threshold of 0.8 needs that shape or one close to it, and pays for it in misses just above 0.8.
- **The corpus:**
  - **The truth:** an inverted index from shingle to texts counted the shared shingles of every pair that shares any: 1,746,331 of the 55,119,750 pairs, nearly all through the shared footers and headers; 81 pairs have J ≥ 0.8 and 251 have J between 0.5 and 0.8.
  - **2-row bands** made 444,243 candidate pairs (0.81% of all pairs): with b = 50 and r = 2 a pair at J = 0.1 is a candidate about 40% of the time, and boilerplate makes such pairs common.
  - **5-row bands** made 765 (0.0014%), and **10-row bands** 116. All three used the same seed and m = 100, so their signatures and estimates were the same; they differ only in which pairs become candidates. 5-row bands kept as many pairs as 2-row bands (84: 73 true and 11 false) from 1/580 of the candidates; 10-row bands kept 78, and 7 of their 11 misses never became candidates.
  - **The errors sit at the threshold:** the false pairs kept had a true J of 0.735–0.798 for every shape, and the missed ones 0.800–0.832 (0.800–0.862 with 10-row bands). With m = 100 the estimate's spread near J = 0.8 is 0.04, so pairs within about two spreads of the threshold can fall either way; an exact check on the candidates (section 11) removes the false ones, and a lower LSH threshold with an exact check recovers the missed ones.

## 8. How the built-in pieces work inside
> **In one line:** a few JDK pieces do the work.
>
> **Picture:** the clerk's tools.

- **`Long.remainderUnsigned(h, P)`:** reads the 64-bit FNV-1a value as unsigned before taking the remainder; `Math.floorMod` would treat half of all hashes as negative numbers and give different (still valid, but different) values.
- **`Random(seed).nextLong()` with `Math.floorMod`:** draws a_i in [1, P) and b_i in [0, P); the same seed gives the same hash functions, which is what lets two machines compare signatures. Signatures made with different seeds or a different m can't be compared at all.
- **`List.of(Long...)` as a `HashMap` key:** `List.equals` compares element by element and `List.hashCode` combines the elements' hash codes, so equal bands find the same bucket. Boxing costs memory; a production index stores a 64-bit hash of the band instead (the harmless variant above), accepting rare extra candidates.
- **`TreeSet<Integer>` per bucket:** keeps ids sorted, so `candidates` returns them in id order without a sort.
- **`String.join` and `subList`:** build each shingle; for long texts, hashing a rolling window of word hashes avoids building strings.
- **A `long` product:** a_i < 2^31 and x < 2^31, so a_i x + b_i < 2^63 and fits in a signed `long`.

## 9. Dry run of three tests
> **In one line:** follow the numbers by hand.
>
> **Picture:** the clerk showing the working on a whiteboard.

- **Test 1, 'the cat sat on the mat' with w = 2:** six words give 6 − 2 + 1 = 5 runs: "the cat", "cat sat", "sat on", "on the", "the mat", all different, so 5 shingles. 'the the the' has two runs, both "the the", so 1. 'hello' with w = 3 is shorter than w, so 1 shingle; '' has none; '  a   b  ' with w = 1 splits into "a" and "b", so 2.
- **Test 5, the union:** row i of the signature of A ∪ B is the minimum of h_i over A ∪ B, which is the smaller of the minimum over A and the minimum over B. So a signature can be built from parts (pages, chunks, machines) and combined with a row-by-row minimum.
- **Test 11, b = 20 and r = 5:** for J = 0.8, one band matches with chance 0.8^5 = 0.328, and at least one of 20 with 1 − 0.672^20 = 0.9996: about 200 of 200. For J = 0.2, one band matches with chance 0.2^5 = 0.00032, and one of 20 with 1 − 0.99968^20 = 0.0064: about 1 of 200. The bounds of 190 and 10 leave room for chance.

## 10. Concurrency and time: the cost of MinHash and LSH, timed
> **In one line:** a signature is tens of microseconds, a query about as fast, and the alternative is comparing with every stored text.
>
> **Picture:** the clerk's speed against a clerk who reads the new manuscript beside every one on the shelves.

```java
import java.util.*;

public class MinHashTimed {                                                     // the cost of MinHash and LSH against comparing every document; times change on every run
    public static void main(String[] a) {
        Random r = new Random(1); int N = 10_500; String[] d = new String[N]; for (int i = 0; i < N; i++) d[i] = MinHashLab.text(r, 100, 20_000);
        MinHashLab.Index x = new MinHashLab.Index(100, 20, 3, 2); List<Set<Long>> S = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) x.signature(x.shingles(d[i]));                                      // warm-up
        long t0 = System.nanoTime(); for (int i = 0; i < N; i++) S.add(x.shingles(d[i])); long t1 = System.nanoTime();
        long[][] sg = new long[N][]; for (int i = 0; i < N; i++) sg[i] = x.signature(S.get(i)); long t2 = System.nanoTime();
        System.out.printf("shingles: %.1f us a text (100 words, 98 shingles of 3 words); signature: %.1f us a text (98 x 100 hashes, %.1f ns a hash)%n", (t1 - t0) / 1e3 / N, (t2 - t1) / 1e3 / N, (t2 - t1) / (double) N / 98 / 100);
        t0 = System.nanoTime(); for (int i = 0; i < N; i++) x.addSet(i, S.get(i)); t1 = System.nanoTime();
        System.out.printf("add: %.1f us a text into 20 bands (%,d texts, %,d buckets)%n", (t1 - t0) / 1e3 / N, N, x.bucketCount());
        int sink = 0; for (int i = 0; i < 2_000; i++) sink += x.query(sg[i], 0.8, i).size();             // warm-up
        t0 = System.nanoTime(); for (int q = 0; q < 20_000; q++) sink += x.query(sg[q % N], 0.8, q % N).size(); t1 = System.nanoTime();
        System.out.printf("LSH query: %.1f us (candidates from 20 buckets, then the estimate)%n", (t1 - t0) / 1e3 / 20_000);
        for (int q = 0; q < 200; q++) for (int j = 0; j < N; j++) if (x.estimate(sg[q], sg[j]) >= 0.8) sink++;   // warm-up
        t0 = System.nanoTime(); for (int q = 0; q < 1_000; q++) for (int j = 0; j < N; j++) if (x.estimate(sg[q], sg[j]) >= 0.8) sink++; t1 = System.nanoTime();
        System.out.printf("brute force on signatures: %.1f us a query (%,d estimates of 100 rows)%n", (t1 - t0) / 1e3 / 1_000, N);
        for (int q = 0; q < 20; q++) for (int j = 0; j < N; j++) if (MinHashLab.jaccard(S.get(q), S.get(j)) >= 0.8) sink++;   // warm-up
        t0 = System.nanoTime(); for (int q = 0; q < 100; q++) for (int j = 0; j < N; j++) if (MinHashLab.jaccard(S.get(q), S.get(j)) >= 0.8) sink++; t1 = System.nanoTime();
        System.out.printf("brute force on exact Jaccard: %.1f us a query (%,d set intersections)%n", (t1 - t0) / 1e3 / 100, N);
        System.out.printf("memory: signatures %,d bytes as longs (%,d as ints, since every value is below 2^31)%n", (long) N * 100 * 8, (long) N * 100 * 4);
        if (sink == -1) System.out.println();
    }
}
```

Real output (JDK 21):

```text
shingles: 27.3 us a text (100 words, 98 shingles of 3 words); signature: 22.4 us a text (98 x 100 hashes, 2.3 ns a hash)
add: 38.3 us a text into 20 bands (10,500 texts, 210,000 buckets)
LSH query: 14.9 us (candidates from 20 buckets, then the estimate)
brute force on signatures: 541.9 us a query (10,500 estimates of 100 rows)
brute force on exact Jaccard: 47220.4 us a query (10,500 set intersections)
memory: signatures 8,400,000 bytes as longs (4,200,000 as ints, since every value is below 2^31)
```

- **Over 7 runs:** building the shingles of a 100-word text took 26.7–32.4 us, its signature 21.3–25.7 us (98 shingles × 100 hashes, 2.2–2.6 ns a hash), and adding it to 20 bands 34.5–39.2 us. These texts are random words without boilerplate, so the buckets are small.
- **A query:** 14.0–17.1 us with LSH, against 542–598 us to estimate against all 10,500 signatures and 44,990–52,366 us to intersect with all 10,500 shingle sets. My `jaccard` copies a `HashSet` for every pair, so the exact figure is slow; a merge of sorted `long` arrays would be faster, but it still grows with the number of stored texts, and LSH doesn't.
- **Memory:** 10,500 signatures of 100 `long`s are 8,400,000 bytes; every value is below 2^31, so `int`s would halve that. The buckets add 20 entries per text.
- **For concurrency:** the index is not thread-safe; `add` updates the signature map and b bucket maps. Options: one read-write lock (queries read; adds and removes write); a concurrent map per band with the signature written before the buckets and removed after them, accepting that a query can briefly see a text in some bands but not others; or, for batch deduplication, build signatures in parallel (they are independent) and band them in one pass, as Spark does.

## 11. Extensibility: likely follow-ups
> **In one line:** exact checks, cheaper signatures, other similarities, scale, and streams.
>
> **Picture:** the library's next projects.

- **An exact check:** keep each text's shingle hashes (sorted `long[]`) and verify candidates with the true Jaccard; the 11 false pairs in section 7 would go. To recover misses near the threshold, band for a lower threshold (say 0.7) and let the exact check decide.
- **Cheaper signatures:** as I know them, one-permutation hashing (one hash, its range split into m bins) and b-bit MinHash (keep only the lowest bits of each row) cut the cost of computing and storing a signature.
- **Weighted or other similarities:** MinHash estimates Jaccard on sets; for cosine similarity of vectors, SimHash (random hyperplanes) and its bands work the same way; for weighted sets, weighted MinHash.
- **Choosing b and r:** for a threshold t and m rows, search the pairs (b, r) with b r = m for the smallest weighted sum of the false-positive area (below t) and the false-negative area (above t), as I know `datasketch` does.
- **Scale:** shard the buckets by (band, key) across machines; each band's buckets are independent. Batch deduplication becomes a join on (band, key).
- **Normalisation:** lower-case, strip punctuation and markup, and pick w for the corpus; character shingles for short texts.

## 12. Common mistakes
> **In one line:** each of these appeared in today's runs, except 9, which follows from the S-curve.
>
> **Picture:** the library's mix-ups.

1. **Starting each row at 0** (every pair estimated 1.0; test 12 examined 199,900 pairs).
2. **One hash function for every row** (estimates of only 0 or 1).
3. **Comparing signatures as sets of values** (0.29 for a pair at 0.44).
4. **Requiring every band to match** (2 of 100 near-copies found).
5. **Returning candidates without the threshold check** (a text at 0.602 returned for 0.8).
6. **Forgetting buckets on remove or re-add** (a `NullPointerException` on the next query).
7. **Off-by-one shingling, or no shingle for short texts.**
8. **Band shapes chosen without the S-curve:** 2-row bands made 444,243 candidates in a corpus with shared boilerplate.
9. **Expecting LSH to find everything above t:** pairs just above the threshold are missed at a rate the S-curve predicts (with 10 bands of 10 rows only 23.6% of pairs at J = 0.7 became candidates, and 7 of the 11 pairs missed in the corpus never did).
10. **Comparing signatures made with different seeds or m.**

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the head librarian's form.

- [ ] Shingles: runs of w words; a short text is one shingle; an empty text none; repeats don't count.
- [ ] Hashes: a different (a_i, b_i) per row, a ≠ 0, arithmetic that can't overflow, the same seed everywhere.
- [ ] Rows start at a value above every hash; minimums, not maximums of a different convention mixed in.
- [ ] Estimate = equal rows at the same position / m.
- [ ] m = b × r; a band key uses all r rows; any band matching makes a candidate.
- [ ] b and r chosen from the S-curve for the threshold; the steep part near (1/b)^(1/r).
- [ ] Candidates verified; the query text itself left out.
- [ ] Remove and re-add clear every band's bucket; empty buckets deleted.
- [ ] Not shared between threads without a lock.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the library's FAQ.

1. **How do you find near-duplicate documents among millions?** Shingle each document, compute a MinHash signature, band it with LSH so similar documents share a bucket, and compare only bucket-mates; here 765 candidate pairs instead of 55 million.
2. **Why does MinHash estimate Jaccard?** For a random hash, the element of A ∪ B with the smallest hash is equally likely to be any of them, and the two minimums are equal exactly when it is in A ∩ B, which happens with chance J.
3. **How many hash functions?** The error is √(J(1 − J)/m): at J = 0.8, 0.050 for m = 64 and 0.025 for m = 256 (measured 0.049 and 0.025). Four times the rows halves it.
4. **How do b and r set the threshold?** A pair is a candidate with chance 1 − (1 − J^r)^b; the jump is near (1/b)^(1/r). More rows per band move it right and sharpen it; more bands move it left.
5. **Why not one key for the whole signature?** Two texts at J = 0.8 have all 100 rows equal with chance 0.8^100, almost never. Why not a key per row? Every pair sharing one row, most pairs with any overlap, becomes a candidate.
6. **Where do false positives and false negatives come from?** Candidates below the threshold (removed by verification) and pairs above it that never share a band or estimate below t; both sit near the threshold.
7. **Can signatures be merged?** Yes: the signature of a union is the row-by-row minimum.
8. **MinHash or SimHash?** MinHash for Jaccard on sets (shingles); SimHash for cosine similarity of weighted features. As I know it, both are used for web-page deduplication.
9. **Could you keep the maximum instead of the minimum?** Yes, consistently: it estimates Jaccard just as well (the maximum under one order is the minimum under the reversed one); the bug is mixing conventions or starting rows at the wrong value.
10. **What does it cost?** A signature is m hashes per shingle (2.2–2.6 ns each here), and a query reads b buckets.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the library's incident log.

1. **"Deduplication is suddenly comparing millions of pairs."** A new shared template or boilerplate; check the band shape against the S-curve, and strip boilerplate before shingling.
2. **"Two obvious copies weren't flagged."** Their similarity is near the threshold, or the texts differ in formatting; check normalisation, then lower the LSH threshold and verify exactly.
3. **"Everything is similar to everything."** Rows starting at 0, or every short text empty; check the signature of an empty and a one-word text.
4. **"Similarities from the new service don't match the old ones."** A different seed, m, w or shingle hash; signatures from different settings can't be compared.
5. **"A deleted document still shows up, or a query crashes."** Buckets left behind by a remove or a re-add.
6. **"Short product titles never match."** w larger than the title; use character shingles or a smaller w.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the manuscript's card of draws, filed by groups of five.

- Shingles = runs of w words, as a set; J = |A ∩ B| / |A ∪ B|.
- Row i = min over shingles of (a_i x + b_i) mod P; P(equal row) = J; estimate = equal rows / m; sd √(J(1 − J)/m).
- Bands: m = b r; candidate if any band equal; chance 1 − (1 − J^r)^b; jump near (1/b)^(1/r).
- Verify candidates; leave out self; remove from every band; same seed everywhere.
- Union = row-by-row minimum; disjoint sets estimate 0.
- Practice: [Day 79 practice problems](day-79-practice-problems.md).
