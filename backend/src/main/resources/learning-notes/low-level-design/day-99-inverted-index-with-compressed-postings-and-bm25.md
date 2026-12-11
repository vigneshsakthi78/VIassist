# Day 99: Design an Inverted Index with Compressed Postings, Skip Pointers and BM25 (for every word, a **posting list**: the documents that contain it, in increasing order, each with how often and where the word appears; stored as **gaps** in **varints** so most numbers take one byte; **skip pointers** let an AND query jump over long lists; **BM25** ranks the matches and a **size-k heap** keeps only the best)

**Goal:**
- Design `Index(docs)`, `Cursor.next()` / `Cursor.advance(target)`, and the queries `and`, `or`, `phrase` and `bm25(query, k)` the way Lucene-style engines do, at a size you can write in an interview:
  - **The tokenizer:** lower-case, split on anything that isn't an ASCII letter or digit.
  - **The posting list:** per document, `varint(doc − previous doc)`, `varint(tf)`, then `tf` varints of position gaps that **restart at 0 in each document**.
  - **Skip entries:** every ⌊√df⌋ postings, the posting index, its byte offset, and the doc just **before** it (the base for the next gap). `advance(target)` jumps to the furthest entry whose base doc is **below** the target, then decodes forward.
  - **AND** is a leapfrog over cursors sorted rarest first; **OR** is a min-heap of cursors; a **phrase** is an AND whose positions must line up as p, p + 1, p + 2.
  - **BM25** with Lucene's idf: idf = ln(1 + (N − df + 0.5)/(df + 0.5)), score = Σ idf × tf × (k1 + 1) / (tf + k1 × (1 − b + b × dl / avgdl)), k1 = 1.2, b = 0.75; top k by a min-heap of size k, ties to the lower doc id.
- Get the edge cases right: upper-case and punctuation, gaps of 128 or more (two-byte varints), a word repeated in a document, an `advance` target equal to a skip entry's base doc, a phrase in reverse order, a word in every document (its idf must stay positive), equal scores, unknown words, empty documents.
- Know what interviewers probe: why gaps and varints, how skip pointers trade space for speed, why rarest-first, how BM25 saturates tf and normalises length, why a heap and not a sort, and how the index grows (segments and merges).
- Ready for: "Design a search index", "Implement AND/OR queries over posting lists", "How does Lucene compress postings?", "Explain BM25", "Find the top 10 documents", "Support phrase queries".

**Run:** `javac IndexLab.java && java IndexLab` on JDK 21 (about 35 s: the demo, 14 tests, 2,000 random corpora checked against brute force, and 10 planted bugs each re-run on all 2,000). The timed part uses the lab's classes: `javac IndexLab.java IndexTimed.java && java IndexTimed` (about 9 s; times change on every run, sizes don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Lucene, Elasticsearch and other engines (their codecs, block sizes, skip lists, BM25 defaults) is as I know them; none of them were run.
- `IndexLab` printed the same output on 6 runs (md5 `2a1b3def`), and the pasted output is a 7th. All 14 tests passed, all 10 planted bugs failed at least one check, and the real design passed all 2,000 random corpora.
- **The checks on every random corpus:**
  - **Postings = brute force:** every term decodes to exactly the documents, tf values and positions found by scanning the token lists (from a second tokenizer written with a regular expression), and the list's byte length equals the sum of its varint lengths.
  - **advance = brute force:** with skips, `advance` to random increasing targets lands on the first document at or after the target, with the right tf.
  - **Queries = brute force:** 6 random queries per corpus (1–3 words, sometimes an unknown one): AND with and without skips, OR, a phrase (half of them copied from a real document so they match), and BM25 top k (k from 1 to 5): the same doc ids and **bit-identical** scores as scoring every document from its token list.
  - **The corpora:** seeds 99,000 to 100,999 (spread by multiplying by a large odd constant); half are 50–399 short documents (0–12 words), half are 1–20 long ones (0–300 words); 3–42 made-up words with a skewed frequency, 10% capitalised, some followed by commas.
- **A second, independent implementation:** a Python version (regular-expression tokenizer, its own varint encoder, set-based AND and OR, sublist phrase search, BM25 with `math.log`) produced exactly the Java's posting bytes for 300 corpora and the same AND, OR, phrase and top-k results for all 1,800 queries (scores within 10⁻¹² relative; 0 differences). The Java prints them with `java IndexLab dump`.
- `IndexTimed` checks that both AND versions and both top-k versions give the same results. Its size lines were identical on all 6 runs; times are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - Test 4's expected bytes for `brown` were **my** hand arithmetic, and wrong: I wrote `... 01 05 02 03 01 03 02`; positions 1 and 5 give gaps 1 and **4**, and positions 1, 4, 7 give gaps 1, 3, **3**. I fixed the expectation (section 9 does it by hand).
  - The first full run took 2 min 25 s because the brute-force BM25 recounted each word's document frequency for every document; I cached it per word (still counted from the token lists).
  - The planted bug `POS_NO_RESET` first read a stale slot of the positions array; I rewrote it to carry the previous document's last position, which is the mistake it is meant to show. It was caught both ways.
  - The planted bug `VARINT_MASK` (keeping the continuation bit) passed every test at first: test 3 used 195 and 130, and with those values the stray bit 7 lands exactly where bit 0 of the second byte goes, so the wrong decoder still got them right. I changed test 3 to 300 (`ac 02`), which it gets wrong.
  - The idf line of the demo printed three identical df-3 values; I changed it to df 1, 2, 3 and 6.
  - The md5 runs were after all of these.

**What you'll be able to do after this:**
- Encode a posting list by hand into bytes and decode it back.
- Run `advance` with skip entries by hand and say how many postings it decodes.
- Intersect, union and phrase-match posting lists with cursors.
- Compute a BM25 score by hand and explain each part.

---

## 1. Words you need today

**One-line summary:** a dictionary of words, each pointing to a compressed list of where it appears.

| Word | Meaning | Example from today |
|---|---|---|
| **Token / term** | A word after lower-casing and splitting | `"Fox news:"` → `fox`, `news` |
| **Posting** | One document in a term's list, with tf and positions | `brown` in doc 3: tf 3, positions 1, 4, 7 |
| **df / tf** | Documents containing the term / times the term appears in one document | `brown`: df 3; tf 3 in doc 3 |
| **Gap (delta) encoding** | Store differences between increasing numbers instead of the numbers | docs 0, 1, 3 → gaps 1, 1, 2 (from −1) |
| **Varint** | 7 bits per byte, high bit = more bytes follow | 300 → `ac 02`, 127 → `7f`, 128 → `80 01` |
| **Skip entry** | (posting index, byte offset, doc before it), every √df postings | 9 postings: entries at postings 3 and 6 |
| **Cursor** | An iterator over one posting list: `next()`, `advance(target)` | `advance(55)` → doc 60 |
| **Leapfrog** | AND by advancing every cursor to the largest current doc until all agree | `brown AND fox` → docs 0, 3 |
| **dl / avgdl** | A document's length in tokens / the average over the corpus | doc 4: 6 tokens; avgdl 6.8333 |
| **BM25** | A ranking function: idf × saturated tf, normalised by document length | `quick fox`: doc 4 scores 1.7165 |
| **Top-k heap** | A min-heap of size k holding the best k so far; the worst is at the top | k = 3 |

---

## 2. Requirements

**One-line summary:** answer word queries over many documents fast, from an index much smaller than the raw numbers.

**Functional:**
1. Build an index from a list of documents (doc ids are 0, 1, 2, … in order).
2. AND, OR and phrase queries return matching doc ids in increasing order.
3. `bm25(query, k)` returns the k best documents with their scores, best first; equal scores go to the lower doc id; repeated query words count once.
4. Unknown words: AND and phrase return nothing; OR and BM25 ignore them.

**Non-functional:**
- Postings stored as gaps in varints: about 3.6 bytes per posting with its positions on the timed corpus, against 12.8 as plain ints.
- AND cost close to the rarer list's length, not the common list's (skip pointers).
- Top k in O(matches × log k) time and O(k) memory.
- Deterministic results, so they can be tested exactly.

**Out of scope (say so in the interview):** adding and deleting documents after the build (segments and merges, section 11), stemming and synonyms, fields and boosting, distributed sharding (system design Day 48), and block-max WAND pruning.

---

## 3. Entities and responsibilities

**One-line summary:** a tokenizer, an encoder, a cursor, an index with four queries, and a brute-force twin for the checks.

| Class or method | Responsibility |
|---|---|
| `tokens(text)` | Lower-case and split on non-alphanumerics |
| `putVar`, `varLen`, `Bytes` | Write varints into a growable byte array |
| `encode(postings)` → `Postings` | Gaps, tf, position gaps; skip entries every ⌊√df⌋ postings; df and total tf |
| `Cursor` | Decodes one list: `next()` reads one posting; `advance(target)` uses skip entries, then `next()` |
| `Index` | Builds the term → `Postings` map, keeps document lengths; `and`, `phrase`, `or`, `bm25` |
| `idf`, `term` | The two BM25 formulas, shared by the index and the brute force (the checks compare data paths; the Python checks the formula) |
| `Brute` | The same answers from token lists, with a regular-expression tokenizer |

---

## 4. The flow

**One-line summary:** build once; at query time, open a cursor per word and walk the lists together.

```text
build:  for each doc d:  tokens → for each distinct word w: positions of w in d
        for each word w (sorted): encode [(d, positions), ...] → bytes + skip entries

AND q:  cursors c_i for each word (any missing → empty); sort by df
        target = c_0.next()
        loop: for each c: c.advance(target); if c.doc > target: target = c.doc, restart the loop
              all equal → emit target (phrase: only if positions line up); target = c_0.next()

OR q:   heap of cursors by current doc; pop the smallest, emit its doc once, c.next(), push back

BM25:   like OR, but at each doc sum idf × tf part for every cursor on that doc;
        offer (doc, score) to a min-heap of size k; at the end sort best first
```

```text
advance(55) on docs 0, 10, ..., 80 (skip entries: posting 3 after doc 20, posting 6 after doc 50):
  entry 0: base 20 < 55 → can jump;  entry 1: base 50 < 55 → can jump further;  no more entries
  jump to posting 6's bytes with doc = 50; next() reads gap 10 → doc 60 ≥ 55: done (1 posting decoded, 7 without skips)
```

---

## 5. APIs

**One-line summary:** a constructor, a cursor, four queries.

```java
Index(List<String> docs);                       // doc ids are list positions
Cursor cursor(String term, boolean useSkips);   // null if the term is unknown
boolean next();  boolean advance(int target);   // doc, tf and pos[0..tf) describe the current posting
List<Integer> and(List<String> q, boolean useSkips, Predicate<Cursor[]> onMatch);
List<Integer> phrase(List<String> q);
List<Integer> or(List<String> q);
List<double[]> bm25(List<String> q, int k);     // {doc, score}, best first
```

- **`onMatch` receives the cursors in query order:** AND reorders them by df internally, but the phrase check needs word i at position p + i.
- **`advance` never moves backwards:** a target at or below the current doc returns the current doc.

---

## 6. The key design decisions

**One-line summary:** seven choices, each with the alternative an interviewer may suggest.

1. **Gaps, then varints.** Doc ids grow to millions, but gaps in a common word's list are tiny, so most take one byte; positions restart in every document for the same reason. Plain ints cost 3.5× more on the timed corpus. Engines use block codecs (128 gaps bit-packed together, as Lucene does, as I know it), which decode faster than byte-at-a-time varints.
2. **Position gaps restart per document.** Carrying them across documents would make them larger and couple documents; the planted bug `POS_NO_RESET` (a decoder that forgets to restart) broke 1,939 of 2,000 corpora.
3. **Skip entries store the doc before the jump.** The next posting is a gap from that doc; without it the decoded ids are wrong (`SKIP_NO_BASE`, 1,935 corpora). Jump only while the base is **below** the target: a base **equal** to the target means the target itself is just before the jump (`SKIP_LE`, 1,939 corpora and 4 tests).
4. **√df spacing.** Fewer entries and each jump skips more but lands further from the target; more entries cost space. On the timed corpus they added 22.6% to the postings bytes, mostly in short lists that don't need them; engines (Lucene, as I know it) keep skip data per block of 128 postings, in several levels.
5. **Rarest first.** The rarest list drives the leapfrog, so the work is about its length times the cost of advancing in the others.
6. **Lucene's idf, `ln(1 + …)`.** The classic `ln((N − df + 0.5)/(df + 0.5))` turns negative for words in more than half the documents, so matching them would lower a score (`IDF_CLASSIC` changed all 2,000 corpora).
7. **A size-k heap with a full tie rule.** The heap keeps the k best in O(log k) per document; the tie rule (lower doc id wins) makes results reproducible (`TOPK_TIE` changed 526 corpora).

---

## 7. The full program

`IndexLab.java`: tokenizer, varints, postings with skip entries, cursors, AND/OR/phrase/BM25, the brute-force twin, 14 tests, 2,000 random corpora and 10 planted bugs.

```java
import java.util.*;

public class IndexLab {                                                         // LLD Day 99: an inverted index with compressed postings, skip pointers and BM25
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final int NO_MORE = Integer.MAX_VALUE;
    static final double K1 = 1.2, B = 0.75;

    // ---------- tokenizer: lower-case, split on anything that is not an ASCII letter or digit ----------
    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>(); StringBuilder w = new StringBuilder();
        for (int i = 0; i <= text.length(); i++) {
            char c = i < text.length() ? text.charAt(i) : ' ';
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) w.append(c);
            else if (c >= 'A' && c <= 'Z') w.append(bug("TOKEN_CASE") ? c : (char) (c + 32));
            else if (w.length() > 0) { out.add(w.toString()); w.setLength(0); }
        }
        return out;
    }

    // ---------- varint (7 bits per byte, low bits first, high bit = more bytes follow) ----------
    static final class Bytes { byte[] a = new byte[16]; int n; void add(int b) { if (n == a.length) a = Arrays.copyOf(a, 2 * n); a[n++] = (byte) b; } }
    static void putVar(Bytes out, int v) { while ((v & ~0x7F) != 0) { out.add((v & 0x7F) | 0x80); v >>>= 7; } out.add(v); }
    static int varLen(int v) { int n = 1; while ((v & ~0x7F) != 0) { n++; v >>>= 7; } return n; }

    // ---------- postings: per document, varint(doc gap), varint(tf), then tf varints of position gaps (restarting at 0 in each document) ----------
    static final class Postings {
        byte[] data; int df; long totalTf;
        int[] skipLastDoc, skipOff, skipIdx;                                    // skip entry k: the posting index it jumps to, its byte offset, and the doc just before it (the delta base)
    }
    static Postings encode(List<int[]> docsAndPositions) {                      // each element: {doc, pos0, pos1, ...}
        Postings p = new Postings(); Bytes out = new Bytes(); int df = docsAndPositions.size(); p.df = df;
        int k = Math.max(1, (int) Math.sqrt(df)), ns = df > 1 ? (df - 1) / k : 0;
        p.skipLastDoc = new int[ns]; p.skipOff = new int[ns]; p.skipIdx = new int[ns];
        int prev = -1;
        for (int i = 0; i < df; i++) {
            int[] d = docsAndPositions.get(i);
            if (i > 0 && i % k == 0 && i / k - 1 < ns) { int s = i / k - 1; p.skipLastDoc[s] = prev; p.skipOff[s] = out.n; p.skipIdx[s] = i; }
            putVar(out, d[0] - prev); putVar(out, d.length - 1); int pp = 0;
            for (int j = 1; j < d.length; j++) { putVar(out, d[j] - pp); pp = d[j]; }
            prev = d[0]; p.totalTf += d.length - 1;
        }
        p.data = Arrays.copyOf(out.a, out.n); return p;
    }

    static long decoded;                                                        // postings decoded, for the work counters
    static final class Cursor {
        final Postings p; final boolean useSkips; int off, idx = -1, doc = -1, tf, nextSkip; int[] pos = new int[8];
        Cursor(Postings p, boolean useSkips) { this.p = p; this.useSkips = useSkips; }
        int var() { int v = 0, shift = 0; while (true) { int x = p.data[off++] & 0xFF; v |= (x & (bug("VARINT_MASK") ? 0xFF : 0x7F)) << shift; if (x < 0x80) return v; shift += 7; } }
        boolean next() {
            if (idx + 1 >= p.df) { doc = NO_MORE; return false; }
            int lastPos = idx >= 0 && tf > 0 ? pos[tf - 1] : 0;                 // only the planted bug uses it
            doc += var(); tf = var(); if (pos.length < tf) pos = Arrays.copyOf(pos, 2 * tf);
            int pp = bug("POS_NO_RESET") ? lastPos : 0;                         // position gaps restart in every document
            for (int j = 0; j < tf; j++) { pp += var(); pos[j] = pp; }
            idx++; decoded++; return true;
        }
        boolean advance(int target) {                                           // move to the first doc >= target
            if (doc >= target) return doc != NO_MORE;
            if (useSkips) {
                int jumped = -1;
                while (nextSkip < p.skipIdx.length && (bug("SKIP_LE") ? p.skipLastDoc[nextSkip] <= target : p.skipLastDoc[nextSkip] < target)) {
                    if (p.skipIdx[nextSkip] > idx + 1) jumped = nextSkip;       // only jump forward
                    nextSkip++;
                }
                if (jumped >= 0) { off = p.skipOff[jumped]; idx = p.skipIdx[jumped] - 1; if (!bug("SKIP_NO_BASE")) doc = p.skipLastDoc[jumped]; }
            }
            while (next()) if (doc >= target) return true;
            return false;
        }
    }

    // ---------- the index ----------
    static final class Index {
        Map<String, Postings> terms = new TreeMap<>(); int[] docLen; int n; long total;
        Index(List<String> docs) {
            n = docs.size(); docLen = new int[n]; Map<String, List<int[]>> acc = new TreeMap<>();
            for (int d = 0; d < n; d++) {
                List<String> t = tokens(docs.get(d)); docLen[d] = t.size(); total += t.size();
                Map<String, List<Integer>> here = new LinkedHashMap<>();
                for (int i = 0; i < t.size(); i++) here.computeIfAbsent(t.get(i), z -> new ArrayList<>()).add(i);
                for (var e : here.entrySet()) { int[] row = new int[e.getValue().size() + 1]; row[0] = d; for (int j = 0; j < e.getValue().size(); j++) row[j + 1] = e.getValue().get(j); acc.computeIfAbsent(e.getKey(), z -> new ArrayList<>()).add(row); }
            }
            for (var e : acc.entrySet()) terms.put(e.getKey(), encode(e.getValue()));
        }
        double avgdl() { return n == 0 ? 0 : total / (double) n; }
        Cursor cursor(String t, boolean skips) { Postings p = terms.get(t); return p == null ? null : new Cursor(p, skips); }

        // AND: leapfrog over the cursors, rarest first; onMatch sees the cursors in query order
        List<Integer> and(List<String> q, boolean skips, java.util.function.Predicate<Cursor[]> onMatch) {
            List<Integer> out = new ArrayList<>(); if (q.isEmpty()) return out;
            Cursor[] inQ = new Cursor[q.size()];
            for (int i = 0; i < q.size(); i++) { inQ[i] = cursor(q.get(i), skips); if (inQ[i] == null) return out; }
            Cursor[] cs = inQ.clone(); Arrays.sort(cs, Comparator.comparingInt(c -> c.p.df));
            if (!cs[0].next()) return out;
            int target = cs[0].doc;
            outer:
            while (true) {
                for (Cursor c : cs) { if (!c.advance(target)) return out; if (c.doc > target) { target = c.doc; continue outer; } }
                if (onMatch == null || onMatch.test(inQ)) out.add(target);
                if (!cs[0].next()) return out;
                target = cs[0].doc;
            }
        }
        List<Integer> phrase(List<String> q) {
            return and(q, true, cs -> {
                for (int a = 0; a < cs[0].tf; a++) {
                    int p0 = cs[0].pos[a]; boolean all = true;
                    for (int i = 1; i < cs.length && all; i++) all = Arrays.binarySearch(cs[i].pos, 0, cs[i].tf, bug("PHRASE_SIGN") ? p0 - i : p0 + i) >= 0;
                    if (all) return true;
                }
                return false;
            });
        }
        // OR: a min-heap of cursors by current doc
        List<Integer> or(List<String> q) {
            PriorityQueue<Cursor> h = new PriorityQueue<>(Comparator.comparingInt(c -> c.doc)); List<Integer> out = new ArrayList<>();
            for (String t : q) { Cursor c = cursor(t, false); if (c != null && c.next()) h.add(c); }
            while (!h.isEmpty()) {
                Cursor c = h.poll(); if (bug("OR_DUP") || out.isEmpty() || out.get(out.size() - 1) != c.doc) out.add(c.doc);
                if (c.next()) h.add(c);
            }
            return out;
        }
        // BM25 top-k, document at a time; contributions are summed in query order so the result is reproducible
        List<double[]> bm25(List<String> query, int k) {
            List<String> q = new ArrayList<>(new LinkedHashSet<>(query)); double avg = avgdl();
            PriorityQueue<Cursor> h = new PriorityQueue<>(Comparator.comparingInt(c -> c.doc)); Map<Cursor, Integer> qi = new HashMap<>(); double[] idf = new double[q.size()];
            for (int i = 0; i < q.size(); i++) { Cursor c = cursor(q.get(i), false); if (c == null) continue; idf[i] = idf(n, c.p.df); qi.put(c, i); if (c.next()) h.add(c); }
            PriorityQueue<double[]> top = new PriorityQueue<>((x, y) -> x[1] != y[1] ? Double.compare(x[1], y[1]) : Double.compare(y[0], x[0]));   // worst first: lower score, then higher doc
            double[] part = new double[q.size()];
            while (!h.isEmpty()) {
                int d = h.peek().doc; Arrays.fill(part, 0);
                while (!h.isEmpty() && h.peek().doc == d) { Cursor c = h.poll(); int i = qi.get(c); part[i] = term(idf[i], c.tf, bug("BM25_DL_AVG") ? avg : docLen[d], avg); if (c.next()) h.add(c); }
                double s = 0; for (double x : part) s += x;
                if (top.size() < k) top.add(new double[]{d, s});
                else { double[] w = top.peek(); if (s > w[1] || (s == w[1] && (bug("TOPK_TIE") ? d > w[0] : d < w[0]))) { top.poll(); top.add(new double[]{d, s}); } }
            }
            List<double[]> res = new ArrayList<>(top); res.sort((x, y) -> x[1] != y[1] ? Double.compare(y[1], x[1]) : Double.compare(x[0], y[0])); return res;
        }
    }
    static double idf(int n, int df) { return bug("IDF_CLASSIC") ? Math.log((n - df + 0.5) / (df + 0.5)) : Math.log(1 + (n - df + 0.5) / (df + 0.5)); }
    static double term(double idf, int tf, double dl, double avgdl) { return idf * (tf * (K1 + 1)) / (tf + K1 * (1 - B + B * dl / avgdl)); }

    // ---------- brute force on token lists (its own tokenizer) ----------
    static List<String> bruteTokens(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) if (!w.isEmpty()) out.add(w);
        return out;
    }
    static final class Brute {
        List<List<String>> d = new ArrayList<>(); double avg; Map<String, Integer> dfs = new HashMap<>();
        int df(String w) { return dfs.computeIfAbsent(w, z -> { int c = 0; for (List<String> x : d) if (x.contains(z)) c++; return c; }); }
        Brute(List<String> docs) { long t = 0; for (String s : docs) { d.add(bruteTokens(s)); t += d.get(d.size() - 1).size(); } avg = docs.isEmpty() ? 0 : t / (double) docs.size(); }
        int tf(int doc, String w) { return Collections.frequency(d.get(doc), w); }
        List<Integer> and(List<String> q) { List<Integer> o = new ArrayList<>(); if (q.isEmpty()) return o; for (int i = 0; i < d.size(); i++) { boolean all = true; for (String w : q) all &= d.get(i).contains(w); if (all) o.add(i); } return o; }
        List<Integer> or(List<String> q) { List<Integer> o = new ArrayList<>(); for (int i = 0; i < d.size(); i++) { boolean any = false; for (String w : q) any |= d.get(i).contains(w); if (any) o.add(i); } return o; }
        List<Integer> phrase(List<String> q) { List<Integer> o = new ArrayList<>(); if (q.isEmpty()) return o; for (int i = 0; i < d.size(); i++) if (Collections.indexOfSubList(d.get(i), q) >= 0) o.add(i); return o; }
        List<double[]> bm25(List<String> query, int k) {
            List<String> q = new ArrayList<>(new LinkedHashSet<>(query)); List<double[]> all = new ArrayList<>();
            for (int i = 0; i < d.size(); i++) {
                double s = 0; boolean any = false;
                for (String w : q) { int df = df(w), tf = tf(i, w); if (tf > 0) { any = true; s += term(Math.log(1 + (d.size() - df + 0.5) / (df + 0.5)), tf, d.get(i).size(), avg); } else s += 0; }
                if (any) all.add(new double[]{i, s});
            }
            all.sort((x, y) -> x[1] != y[1] ? Double.compare(y[1], x[1]) : Double.compare(x[0], y[0]));
            return all.subList(0, Math.min(k, all.size()));
        }
    }

    // ---------- random corpora ----------
    static String randomDoc(Random r, String[] vocab, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            int z = (int) Math.min(vocab.length - 1, Math.floor(vocab.length * Math.pow(r.nextDouble(), 2.5)));   // skewed: early words are common
            String w = vocab[z]; if (r.nextInt(10) == 0) w = Character.toUpperCase(w.charAt(0)) + w.substring(1);
            sb.append(w).append(r.nextInt(6) == 0 ? ", " : " ");
        }
        return sb.toString();
    }
    static String[] vocab(Random r, int v) { String[] a = new String[v]; for (int i = 0; i < v; i++) { StringBuilder s = new StringBuilder(); int L = 1 + r.nextInt(4); for (int j = 0; j < L; j++) s.append((char) ('a' + r.nextInt(6))); s.append(i); a[i] = s.toString(); } return a; }

    static int checkCorpus(long seed, StringBuilder dump) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); boolean many = r.nextBoolean();
        int n = many ? 50 + r.nextInt(350) : 1 + r.nextInt(20); String[] voc = vocab(r, 3 + r.nextInt(40));
        List<String> docs = new ArrayList<>(); for (int i = 0; i < n; i++) docs.add(randomDoc(r, voc, many ? r.nextInt(13) : r.nextInt(301)));
        Index ix = new Index(docs); Brute br = new Brute(docs); int bad = 0;
        // 1. every term decodes to exactly the brute-force postings; the byte count matches the varint formula
        Set<String> words = new TreeSet<>(); for (List<String> x : br.d) words.addAll(x);
        if (!words.equals(ix.terms.keySet())) bad++;
        for (String w : words) {
            Cursor c = ix.cursor(w, false); if (c == null) { bad++; continue; } int prev = -1; long bytes = 0;
            for (int d = 0; d < n; d++) {
                int tf = br.tf(d, w); if (tf == 0) continue;
                if (!c.next() || c.doc != d || c.tf != tf) { bad++; break; }
                bytes += varLen(d - prev) + varLen(tf); prev = d; int pp = 0, j = 0; boolean ok = true;
                for (int i = 0; i < br.d.get(d).size(); i++) if (br.d.get(d).get(i).equals(w)) { ok &= c.pos[j++] == i; bytes += varLen(i - pp); pp = i; }
                if (!ok) { bad++; break; }
            }
            if (c.next()) bad++;
            if (bytes != ix.terms.get(w).data.length) bad++;
            // 2. advance with skips to random increasing targets = the first doc >= target
            Cursor s = ix.cursor(w, true); int t = 0;
            while (true) {
                t += r.nextInt(Math.max(2, n / 4) + 1); boolean has = s.advance(t); int exp = NO_MORE;
                for (int d = t; d < n; d++) if (br.tf(d, w) > 0) { exp = d; break; }
                if ((has ? s.doc : NO_MORE) != exp || (has && s.tf != br.tf(exp, w))) { bad++; break; }
                if (!has) break;
            }
        }
        // 3. queries: AND (with and without skips), OR, phrase, BM25 top-k
        String[] wa = words.toArray(new String[0]);
        for (int qn = 0; qn < 6; qn++) {
            List<String> q = new ArrayList<>(); int len = 1 + r.nextInt(3);
            for (int i = 0; i < len; i++) q.add(wa.length == 0 || r.nextInt(12) == 0 ? "zz" + r.nextInt(3) : wa[r.nextInt(wa.length)]);
            if (!ix.and(q, true, null).equals(br.and(q)) || !ix.and(q, false, null).equals(br.and(q)) || !ix.or(q).equals(br.or(q))) bad++;
            List<String> ph = q;
            if (r.nextBoolean() && n > 0) { List<String> src = br.d.get(r.nextInt(n)); if (src.size() >= 2) { int a = r.nextInt(src.size() - 1); ph = new ArrayList<>(src.subList(a, Math.min(src.size(), a + 2 + r.nextInt(2)))); } }
            if (!ix.phrase(ph).equals(br.phrase(ph))) bad++;
            int k = 1 + r.nextInt(5); List<double[]> got = ix.bm25(q, k), exp = br.bm25(q, k);
            boolean same = got.size() == exp.size(); for (int i = 0; same && i < got.size(); i++) same = got.get(i)[0] == exp.get(i)[0] && got.get(i)[1] == exp.get(i)[1];
            if (!same) bad++;
            if (dump != null) {
                StringBuilder g = new StringBuilder(); for (double[] x : got) g.append((int) x[0]).append(':').append(Double.doubleToLongBits(x[1])).append(' ');
                dump.append("Q|").append(String.join(" ", q)).append('|').append(String.join(" ", ph)).append('|').append(k).append('|').append(ix.and(q, true, null)).append('|').append(ix.or(q)).append('|').append(ix.phrase(ph)).append('|').append(g.toString().trim()).append('\n');
            }
        }
        if (dump != null) {
            StringBuilder t = new StringBuilder(); for (var e : ix.terms.entrySet()) { t.append(e.getKey()).append('='); for (byte b : e.getValue().data) t.append(String.format("%02x", b)); t.append(' '); }
            dump.insert(0, "D|" + String.join("\u0001", docs) + "\nT|" + t.toString().trim() + "\n");
        }
        return bad;
    }

    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(s.length() == 0 ? "" : " ").append(String.format("%02x", x)); return s.toString(); }
    static String fmt(List<double[]> res) { StringBuilder s = new StringBuilder(); for (double[] x : res) s.append(s.length() == 0 ? "" : ", ").append(String.format("doc %d %.4f", (int) x[0], x[1])); return "[" + s + "]"; }
    static final List<String> DEMO = List.of(
        "The quick brown fox jumps over the lazy dog",
        "Quick brown dogs and quick brown foxes",
        "The lazy cat sleeps",
        "A brown fox, a brown dog, a brown cat",
        "Fox news: the fox is quick",
        "Dogs chase cats; cats chase mice");

    static List<String> runTests() {
        List<String> fails = new ArrayList<>(); Index ix = new Index(DEMO);
        java.util.function.BiConsumer<String, Boolean> t = (name, ok) -> { if (!ok) fails.add(name); };
        t.accept("1 tokens", tokens("Hello, World! hello-42").equals(List.of("hello", "world", "hello", "42")));
        Bytes b = new Bytes(); putVar(b, 300); putVar(b, 127); putVar(b, 128);
        t.accept("2 varint bytes", hex(Arrays.copyOf(b.a, b.n)).equals("ac 02 7f 80 01"));
        Cursor c = new Cursor(encode(List.of(new int[]{5, 3}, new int[]{305, 0, 300})), false);   // a doc gap of 300 and a position gap of 300: two bytes each (ac 02)
        t.accept("3 two-byte gaps decode", c.next() && c.doc == 5 && c.next() && c.doc == 305 && c.tf == 2 && c.pos[1] == 300);
        t.accept("4 brown postings", hex(ix.terms.get("brown").data).equals("01 01 02 01 02 01 04 02 03 01 03 03"));
        List<int[]> nine = new ArrayList<>(); for (int i = 0; i < 9; i++) nine.add(new int[]{10 * i, 0});
        Postings p9 = encode(nine);
        t.accept("5 skip entries every sqrt(df)", Arrays.equals(p9.skipIdx, new int[]{3, 6}) && Arrays.equals(p9.skipLastDoc, new int[]{20, 50}));
        Cursor s9 = new Cursor(p9, true);
        t.accept("6 advance to a skip's base doc", s9.advance(50) && s9.doc == 50 && s9.advance(51) && s9.doc == 60);
        t.accept("7 AND", ix.and(List.of("brown", "fox"), true, null).equals(List.of(0, 3)));
        t.accept("8 OR without duplicates", ix.or(List.of("cat", "cats", "lazy")).equals(List.of(0, 2, 3, 5)));
        t.accept("9 phrase order matters", ix.phrase(List.of("brown", "fox")).equals(List.of(0, 3)) && ix.phrase(List.of("fox", "brown")).isEmpty());
        t.accept("10 phrase in a later document", ix.phrase(List.of("quick", "brown")).equals(List.of(0, 1)));
        Index all = new Index(List.of("x y", "x", "x z z"));
        t.accept("11 idf stays positive for a word in every document", ix.bm25(List.of("the"), 3).get(0)[1] > 0 && all.bm25(List.of("x"), 3).get(0)[1] > 0);
        t.accept("12 shorter document wins at equal tf", all.bm25(List.of("x"), 3).get(0)[0] == 1);
        Index tie = new Index(List.of("a b", "c", "a b", "a b"));
        List<double[]> tr = tie.bm25(List.of("a"), 2);
        t.accept("13 ties go to the lower doc", tr.size() == 2 && tr.get(0)[0] == 0 && tr.get(1)[0] == 2);
        t.accept("14 unknown word", ix.and(List.of("brown", "zebra"), true, null).isEmpty() && ix.bm25(List.of("zebra"), 3).isEmpty());
        return fails;
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { for (long s = 99_000; s < 99_300; s++) { StringBuilder d = new StringBuilder(); checkCorpus(s, d); System.out.print(d.toString().replace("\n", "\u0002") + "\n"); } return; }
        System.out.println("== 1. The index of six short documents ==");
        Index ix = new Index(DEMO);
        for (int i = 0; i < DEMO.size(); i++) System.out.printf("  doc %d (%d tokens): %s%n", i, ix.docLen[i], DEMO.get(i));
        System.out.printf("  %d distinct terms, avgdl = %.4f%n", ix.terms.size(), ix.avgdl());
        for (String w : List.of("brown", "fox", "the")) {
            Postings p = ix.terms.get(w); Cursor c = new Cursor(p, false); StringBuilder s = new StringBuilder();
            while (c.next()) { s.append(" d").append(c.doc).append(" tf").append(c.tf).append(" @"); for (int j = 0; j < c.tf; j++) s.append(j == 0 ? "" : ",").append(c.pos[j]); s.append(';'); }
            System.out.printf("  %-6s df %d:%s  bytes: %s (%d bytes)%n", w, p.df, s, hex(p.data), p.data.length);
        }
        System.out.println("\n== 2. Skip pointers on a list of 9 postings (docs 0, 10, ..., 80) ==");
        List<int[]> nine = new ArrayList<>(); for (int i = 0; i < 9; i++) nine.add(new int[]{10 * i, 0});
        Postings p9 = encode(nine);
        System.out.printf("  every sqrt(9) = 3 postings: skip to posting %s at byte %s, delta base doc %s%n", Arrays.toString(p9.skipIdx), Arrays.toString(p9.skipOff), Arrays.toString(p9.skipLastDoc));
        for (int target : new int[]{25, 55, 81}) { decoded = 0; Cursor a = new Cursor(p9, true); boolean h = a.advance(target); long withS = decoded; decoded = 0; Cursor bb = new Cursor(p9, false); bb.advance(target);
            System.out.printf("  advance(%d) -> %s: %d postings decoded with skips, %d without%n", target, h ? "doc " + a.doc : "end", withS, decoded); }
        System.out.println("\n== 3. Queries ==");
        System.out.printf("  AND brown fox: %s%n", ix.and(List.of("brown", "fox"), true, null));
        System.out.printf("  OR cat cats lazy: %s%n", ix.or(List.of("cat", "cats", "lazy")));
        System.out.printf("  phrase \"brown fox\": %s; \"fox brown\": %s; \"quick brown\": %s%n", ix.phrase(List.of("brown", "fox")), ix.phrase(List.of("fox", "brown")), ix.phrase(List.of("quick", "brown")));
        System.out.printf("  idf with N = 6: df 1 (chase) %.4f, df 2 (lazy) %.4f, df 3 (fox) %.4f, df 6 (a word in every doc) %.4f%n", idf(6, 1), idf(6, 2), idf(6, 3), idf(6, 6));
        System.out.printf("  BM25 top 3 for \"quick fox\": %s%n", fmt(ix.bm25(List.of("quick", "fox"), 3)));
        System.out.printf("  BM25 top 3 for \"brown dog\": %s%n", fmt(ix.bm25(List.of("brown", "dog"), 3)));
        System.out.println("\n== 4. Tests ==");
        List<String> f = runTests(); System.out.printf("  %d/14 tests pass%s%n", 14 - f.size(), f.isEmpty() ? "" : " " + f);
        System.out.println("\n== 5. 2,000 random corpora against brute force ==");
        int badC = 0; for (long s = 99_000; s < 101_000; s++) badC += checkCorpus(s, null) > 0 ? 1 : 0;
        System.out.printf("  real design: %d of 2,000 corpora with a difference (postings, bytes, advance, AND, OR, phrase, BM25)%n", badC);
        String[] bugs = {"TOKEN_CASE", "VARINT_MASK", "POS_NO_RESET", "SKIP_LE", "SKIP_NO_BASE", "OR_DUP", "PHRASE_SIGN", "BM25_DL_AVG", "IDF_CLASSIC", "TOPK_TIE"}; int caught = 0;
        for (String bname : bugs) {
            BUGS.add(bname); int tf = runTests().size(), rc = 0; for (long s = 99_000; s < 101_000; s++) rc += checkCorpus(s, null) > 0 ? 1 : 0; BUGS.remove(bname);
            caught += tf + rc > 0 ? 1 : 0; System.out.printf("  planted bug %-13s %d tests failed, %,d of 2,000 corpora%n", bname, tf, rc);
        }
        System.out.printf("  %d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. The index of six short documents ==
  doc 0 (9 tokens): The quick brown fox jumps over the lazy dog
  doc 1 (7 tokens): Quick brown dogs and quick brown foxes
  doc 2 (4 tokens): The lazy cat sleeps
  doc 3 (9 tokens): A brown fox, a brown dog, a brown cat
  doc 4 (6 tokens): Fox news: the fox is quick
  doc 5 (6 tokens): Dogs chase cats; cats chase mice
  19 distinct terms, avgdl = 6.8333
  brown  df 3: d0 tf1 @2; d1 tf2 @1,5; d3 tf3 @1,4,7;  bytes: 01 01 02 01 02 01 04 02 03 01 03 03 (12 bytes)
  fox    df 3: d0 tf1 @3; d3 tf1 @2; d4 tf2 @0,3;  bytes: 01 01 03 03 01 02 01 02 00 03 (10 bytes)
  the    df 3: d0 tf2 @0,6; d2 tf1 @0; d4 tf1 @2;  bytes: 01 02 00 06 02 01 00 02 01 02 (10 bytes)

== 2. Skip pointers on a list of 9 postings (docs 0, 10, ..., 80) ==
  every sqrt(9) = 3 postings: skip to posting [3, 6] at byte [9, 18], delta base doc [20, 50]
  advance(25) -> doc 30: 1 postings decoded with skips, 4 without
  advance(55) -> doc 60: 1 postings decoded with skips, 7 without
  advance(81) -> end: 3 postings decoded with skips, 9 without

== 3. Queries ==
  AND brown fox: [0, 3]
  OR cat cats lazy: [0, 2, 3, 5]
  phrase "brown fox": [0, 3]; "fox brown": []; "quick brown": [0, 1]
  idf with N = 6: df 1 (chase) 1.5404, df 2 (lazy) 1.0296, df 3 (fox) 0.6931, df 6 (a word in every doc) 0.0741
  BM25 top 3 for "quick fox": [doc 4 1.7165, doc 0 1.2271, doc 1 0.9466]
  BM25 top 3 for "brown dog": [doc 3 1.9313, doc 0 1.5250, doc 1 0.9466]

== 4. Tests ==
  14/14 tests pass

== 5. 2,000 random corpora against brute force ==
  real design: 0 of 2,000 corpora with a difference (postings, bytes, advance, AND, OR, phrase, BM25)
  planted bug TOKEN_CASE    1 tests failed, 1,999 of 2,000 corpora
  planted bug VARINT_MASK   1 tests failed, 99 of 2,000 corpora
  planted bug POS_NO_RESET  3 tests failed, 1,939 of 2,000 corpora
  planted bug SKIP_LE       4 tests failed, 1,939 of 2,000 corpora
  planted bug SKIP_NO_BASE  1 tests failed, 1,935 of 2,000 corpora
  planted bug OR_DUP        1 tests failed, 1,991 of 2,000 corpora
  planted bug PHRASE_SIGN   2 tests failed, 1,938 of 2,000 corpora
  planted bug BM25_DL_AVG   1 tests failed, 1,939 of 2,000 corpora
  planted bug IDF_CLASSIC   2 tests failed, 2,000 of 2,000 corpora
  planted bug TOPK_TIE      1 tests failed, 526 of 2,000 corpora
  10/10 planted bugs caught
```

---

## 8. How the built-in pieces work inside

**One-line summary:** the heap does ranking, `TreeMap` keeps the dictionary sorted, and boxing hides in the maps.

| Built-in | What it does inside | Cost |
|---|---|---|
| `PriorityQueue<Cursor>` with `Comparator.comparingInt` | A binary heap in an array; `poll` moves the last element to the root and sifts it down | O(log m) per `poll`/`add` for m cursors |
| `PriorityQueue<double[]>` (top k) | The worst of the best k at the root; a new score replaces it only if better | O(log k) per replacement |
| `TreeMap<String, Postings>` | A red-black tree: sorted terms (useful for prefix queries and for writing segments in order) | O(log V) per lookup; a `HashMap` would be O(1) |
| `Arrays.binarySearch(int[], from, to, key)` | Checks whether a position exists in a document's sorted positions | O(log tf) |
| `Arrays.copyOf` | Grows the byte array and the positions buffer by doubling | Amortised O(1) per byte |
| `LinkedHashMap` / `LinkedHashSet` | Keep first-seen order: positions per word while building, distinct query words in query order | O(1) per operation |
| `Math.log` | The idf | A few nanoseconds; computed once per query word |
| `Collections.indexOfSubList` | The brute-force phrase search | O(n × m) |

---

## 9. Dry run: the posting list of `brown`, and the BM25 score of doc 4

**One-line summary:** encode by hand, then score by hand.

`brown` appears in doc 0 at position 2, in doc 1 at positions 1 and 5, and in doc 3 at positions 1, 4, 7.

| Doc | Doc gap (from −1) | tf | Positions | Position gaps (from 0) | Bytes |
|---|---|---|---|---|---|
| 0 | 0 − (−1) = 1 | 1 | 2 | 2 | `01 01 02` |
| 1 | 1 − 0 = 1 | 2 | 1, 5 | 1, 4 | `01 02 01 04` |
| 3 | 3 − 1 = 2 | 3 | 1, 4, 7 | 1, 3, 3 | `02 03 01 03 03` |

Twelve bytes, as the program printed: `01 01 02 01 02 01 04 02 03 01 03 03`. As plain ints (doc, tf, positions) it would be 12 numbers × 4 = 48 bytes.

BM25 for `quick fox` on doc 4 (`Fox news: the fox is quick`, dl = 6; N = 6; avgdl = 41 / 6 = 6.8333):
- `quick` appears in docs 0, 1, 4: df 3, idf = ln(1 + 3.5 / 3.5) = ln 2 = 0.6931. In doc 4, tf = 1.
- Length factor: 1 − 0.75 + 0.75 × 6 / 6.8333 = 0.25 + 0.6585 = 0.9085; times k1: 1.0902.
- `quick` part: 0.6931 × 1 × 2.2 / (1 + 1.0902) = 1.5249 / 2.0902 = 0.7295.
- `fox`: df 3 (docs 0, 3, 4), idf 0.6931, tf = 2: 0.6931 × 2 × 2.2 / (2 + 1.0902) = 3.0498 / 3.0902 = 0.9869.
- Total 0.7295 + 0.9869 = 1.7165: the program's top result. Doc 0 has each word once but is longer (9 tokens), so it scores 1.2271. tf 2 gave 0.9869, not twice 0.7295 = 1.4590: that is the saturation.

---

## 10. Sizes and speed, measured

**One-line summary:** gaps and varints shrink the index 3.5×; skips cut an AND's work 7×; a size-10 heap beats keeping everything.

```java
import java.util.*;

public class IndexTimed {                                                       // LLD Day 99: index size and query speed on a synthetic corpus (sizes fixed, times vary)
    public static void main(String[] a) {
        Random r = new Random(99); int N = 100_000, V = 50_000;
        double[] cdf = new double[V]; double z = 0; for (int i = 0; i < V; i++) { z += 1.0 / (i + 1); cdf[i] = z; }   // Zipf, s = 1
        List<String> docs = new ArrayList<>(N);
        for (int d = 0; d < N; d++) { int len = 20 + r.nextInt(61); StringBuilder sb = new StringBuilder();
            for (int i = 0; i < len; i++) { int w = Arrays.binarySearch(cdf, r.nextDouble() * z); if (w < 0) w = -w - 1; sb.append('w').append(Math.min(w, V - 1)).append(' '); }
            docs.add(sb.toString()); }
        long t0 = System.nanoTime(); IndexLab.Index ix = new IndexLab.Index(docs); double buildMs = (System.nanoTime() - t0) / 1e6;
        long postings = 0, positions = 0, bytes = 0, skips = 0; for (IndexLab.Postings p : ix.terms.values()) { postings += p.df; positions += p.totalTf; bytes += p.data.length; skips += p.skipIdx.length; }
        System.out.printf("== 1. Size: %,d documents, %,d tokens, %,d distinct terms (Zipf vocabulary of %,d) ==%n", N, ix.total, ix.terms.size(), V);
        System.out.printf("  postings %,d, positions %,d%n", postings, positions);
        System.out.printf("  as int[] (doc, tf, positions, 4 B each): %,d bytes%n", 4 * (2 * postings + positions));
        System.out.printf("  varint gaps: %,d bytes = %.2f bytes per posting with its positions, %.1fx smaller%n", bytes, bytes / (double) postings, 4.0 * (2 * postings + positions) / bytes);
        System.out.printf("  skip entries: %,d (12 B each = %,d bytes, %.1f%% extra)%n", skips, 12 * skips, 1200.0 * skips / bytes);
        // AND of a rare and a common term, with and without skips
        String[] common = {"w0", "w1", "w2", "w3", "w4"}; List<String[]> pairs = new ArrayList<>();
        for (int i = 0; i < 200; i++) pairs.add(new String[]{"w" + (2000 + r.nextInt(8000)), common[r.nextInt(5)]});
        System.out.printf("%n== 2. 200 AND queries, a rare term (rank 2,000-9,999) with a common one (rank 0-4), best of 5 ==%n");
        long[] dec = new long[2], hits = new long[2]; double[] ms = new double[2];
        for (int mode = 0; mode < 2; mode++) {
            double best = Double.MAX_VALUE;
            for (int rep = 0; rep < 5; rep++) { IndexLab.decoded = 0; long h = 0; long s = System.nanoTime();
                for (String[] q : pairs) h += ix.and(Arrays.asList(q), mode == 0, null).size();
                best = Math.min(best, (System.nanoTime() - s) / 1e6); dec[mode] = IndexLab.decoded; hits[mode] = h; }
            ms[mode] = best;
        }
        System.out.printf("  with skips:    %,10d postings decoded, %6.1f ms (%,d matches)%n", dec[0], ms[0], hits[0]);
        System.out.printf("  without skips: %,10d postings decoded, %6.1f ms (%,d matches)%n", dec[1], ms[1], hits[1]);
        System.out.printf("  same matches: %b%n", hits[0] == hits[1]);
        // top-10 BM25: a size-10 heap against scoring every match and sorting
        List<List<String>> qs = new ArrayList<>(); for (int i = 0; i < 50; i++) qs.add(List.of("w" + r.nextInt(20), "w" + (20 + r.nextInt(200))));
        System.out.printf("%n== 3. 50 two-term BM25 queries (a very common and a common term), top 10, best of 5 ==%n");
        double heapMs = Double.MAX_VALUE, sortMs = Double.MAX_VALUE; boolean same = true; long scored = 0;
        for (int rep = 0; rep < 5; rep++) {
            long s = System.nanoTime(); List<List<double[]>> h = new ArrayList<>(); for (List<String> q : qs) h.add(ix.bm25(q, 10)); heapMs = Math.min(heapMs, (System.nanoTime() - s) / 1e6);
            s = System.nanoTime(); List<List<double[]>> f = new ArrayList<>(); scored = 0;
            for (List<String> q : qs) { List<double[]> all = ix.bm25(q, Integer.MAX_VALUE); scored += all.size(); f.add(all.subList(0, Math.min(10, all.size()))); }
            sortMs = Math.min(sortMs, (System.nanoTime() - s) / 1e6);
            for (int i = 0; i < qs.size(); i++) for (int j = 0; j < h.get(i).size(); j++) same &= h.get(i).get(j)[0] == f.get(i).get(j)[0] && h.get(i).get(j)[1] == f.get(i).get(j)[1];
        }
        System.out.printf("  %,d matching documents scored in all%n", scored);
        System.out.printf("  top 10 with a heap of 10:      %6.1f ms%n  keep every score, then sort:   %6.1f ms%n  same top 10: %b%n", heapMs, sortMs, same);
        System.out.printf("%nbuild: %,.0f ms%n", buildMs);
    }
}
```

Real output (JDK 21):

```text
== 1. Size: 100,000 documents, 4,996,470 tokens, 50,000 distinct terms (Zipf vocabulary of 50,000) ==
  postings 4,206,811, positions 4,996,470
  as int[] (doc, tf, positions, 4 B each): 53,640,368 bytes
  varint gaps: 15,170,062 bytes = 3.61 bytes per posting with its positions, 3.5x smaller
  skip entries: 285,187 (12 B each = 3,422,244 bytes, 22.6% extra)

== 2. 200 AND queries, a rare term (rank 2,000-9,999) with a common one (rank 0-4), best of 5 ==
  with skips:     2,105,025 postings decoded,   35.7 ms (13,446 matches)
  without skips: 14,781,112 postings decoded,  238.3 ms (13,446 matches)
  same matches: true

== 3. 50 two-term BM25 queries (a very common and a common term), top 10, best of 5 ==
  2,185,933 matching documents scored in all
  top 10 with a heap of 10:        82.9 ms
  keep every score, then sort:    532.0 ms
  same top 10: true

build: 2,828 ms
```

- **Size:** 4,206,811 postings with 4,996,470 positions took 15,170,062 bytes: 3.61 bytes per posting including its positions, against 53,640,368 bytes as plain ints (3.5× smaller). Most gaps are under 128 because common words fill most of the postings.
- **Skips:** 200 queries pairing a rare word with a very common one decoded 2,105,025 postings with skips against 14,781,112 without (7.0× fewer), and took 35.6–41.1 ms against 238.3–266.4 ms. Each `advance` still decodes up to √df postings of the common list after the jump (about 240–315 for these words, which appear in 59–99% of the documents by my estimate); finer skips or several levels would cut that further.
- **Top 10:** 79.5–87.3 ms with a heap of 10, against 502.6–566.0 ms when the heap holds every match (2,185,933 documents scored over 50 queries) and is sorted at the end; the scores are the same, the memory and the sorting aren't.
- **Build:** 2,563–2,828 ms for 100,000 documents, dominated by tokenising and the per-document maps; engines build in memory per segment and flush.

---

## 11. Extensibility: likely follow-ups

**One-line summary:** the same structures grow into a real engine.

| Follow-up | Change |
|---|---|
| "Add documents continuously" | Buffer new documents in memory, flush an immutable **segment** (its own dictionary and postings) every so often, search all segments, merge small segments in the background (Lucene's design, as I know it) |
| "Delete or update a document" | A deletion bitmap per segment (LLD Day 82's roaring bitmap fits); an update is delete + add; merges drop deleted postings |
| "Faster decoding" | Blocks of 128 gaps bit-packed with one bit width per block (or PForDelta / SIMD-BP128) instead of byte varints |
| "Faster top k" | WAND / block-max WAND: store each block's maximum possible score and skip blocks that can't beat the current k-th score |
| "Prefix or fuzzy queries" | A sorted dictionary or an FST over terms (Day 45's trie is the simple version); expand to matching terms, then OR them |
| "Fields and boosts" | One index per field (title, body) or field-prefixed terms; combine scores with weights (BM25F) |
| "Shard across machines" | Split documents across shards, query all, merge the top k of each (system design Day 48); idf from global statistics |

---

## 12. Common mistakes

**One-line summary:** off-by-one boundaries, wrong bases, and formulas copied without their fine print.

1. **Storing doc ids instead of gaps.** Every number takes 3–4 bytes instead of 1.
2. **Not restarting position gaps per document** (`POS_NO_RESET`).
3. **Keeping the continuation bit when decoding a varint** (`VARINT_MASK`): wrong only for some values ≥ 128, so small tests pass. It broke 99 of 2,000 corpora; test 3 with 300 catches it.
4. **Jumping past the target in `advance`** (`<=` instead of `<` on the skip base, `SKIP_LE`).
5. **Forgetting the delta base after a jump** (`SKIP_NO_BASE`).
6. **Emitting duplicates in OR** when several lists contain the same doc (`OR_DUP`, 1,991 corpora).
7. **Checking phrase positions in the wrong direction** (`PHRASE_SIGN`): "fox brown" matched "brown fox".
8. **Dropping length normalisation** (`BM25_DL_AVG`): long documents win just by being long.
9. **The negative idf** (`IDF_CLASSIC`).
10. **No tie rule in top k** (`TOPK_TIE`): results flicker between runs or machines.
11. **Lower-casing inconsistently** between indexing and querying (`TOKEN_CASE`: "Quick" never found by "quick").

---

## 13. Every-corner checklist

**One-line summary:** tick each before calling it done.

- [ ] Upper-case, punctuation, digits in words (`hello-42` → `hello`, `42`).
- [ ] An empty document (length 0; it still counts in N and avgdl).
- [ ] A word repeated in a document: tf and every position.
- [ ] Doc and position gaps of 128 and more (two-byte varints).
- [ ] `advance` to a target equal to a skip base, beyond the last doc, and below the current doc.
- [ ] A one-posting list (no skip entries) and a two-posting list (one entry, at posting 1).
- [ ] AND with an unknown word (empty); OR with only unknown words (empty).
- [ ] A phrase that appears reversed only; a phrase with a repeated word ("a a").
- [ ] A word in every document: idf small but positive.
- [ ] Equal BM25 scores: lower doc id first; k larger than the number of matches.
- [ ] Repeated words in a BM25 query count once.

---

## 14. Interview questions with answers

**One-line summary:** short answers worth memorising.

1. **What is an inverted index?** A map from each term to the sorted list of documents containing it (with tf and positions); queries walk these lists instead of scanning documents.
2. **Why store gaps?** Sorted ids make gaps small, and small numbers fit in one varint byte; positions restart per document for the same reason.
3. **How does a varint work?** 7 bits of the number per byte, low bits first; the high bit says another byte follows. 300 = `ac 02`.
4. **What do skip pointers do?** Let `advance` jump over blocks whose docs are all below the target; each entry stores the byte offset and the doc before the block (the gap base).
5. **How do you intersect lists?** Leapfrog: start from the rarest, advance the others to the current candidate, move the candidate up whenever one overshoots; emit when all agree.
6. **How do you answer a phrase query?** AND, then for each candidate document check positions p, p + 1, … across the words.
7. **Explain BM25.** idf rewards rare words; tf × (k1 + 1)/(tf + k1 × norm) grows with tf but saturates; norm = 1 − b + b × dl/avgdl penalises long documents; k1 ≈ 1.2, b ≈ 0.75.
8. **Why a heap of size k?** O(n log k) time and O(k) memory against O(n log n) and O(n) for sorting everything.
9. **How do you handle new documents?** Immutable segments flushed from a memory buffer and merged in the background; deletes as bitmaps.
10. **What would you change at scale?** Block codecs, multi-level skips, WAND/block-max WAND, sharding with a top-k merge.
11. **AND vs OR cost?** AND ≈ rarest list × advance cost; OR touches every posting of every list (unless pruned with WAND).
12. **Why not a database `LIKE '%word%'`?** It scans every row; an index answers from the term's list, and ranks.

---

## 15. Scenario-based questions

**One-line summary:** short scenarios with the answer to give.

1. **"Queries with 'the' are slow."** Its list is huge; AND with it is cheap if the other word is rare (rarest first, skips); for OR/BM25 use WAND or treat it as a stop word for recall but not for scoring.
2. **"Search for 'New York' returns pages about 'York, new edition'."** Use a phrase query (positions), or index word pairs as extra terms.
3. **"The index doubled when we added positions."** Positions are often most of the postings bytes (here 5.0 million of them against 4.2 million postings); store them in a separate file and read them only for phrase queries (as Lucene does, as I know it).
4. **"Long documents always rank first."** Check b (0.75) and that dl/avgdl is used; tf without saturation would do that too.
5. **"Results change order between runs."** No tie rule in the top-k; break ties by doc id (or a stable secondary key).
6. **"We need deletes."** A deletion bitmap per segment checked during iteration; merges reclaim space.

---

## 16. Quick revision

**One-line summary:** the whole day in a few lines.

- Posting = varint(doc gap), varint(tf), tf varints of position gaps (restart per doc).
- Varint: 7 bits per byte, low first, high bit = more; 300 → `ac 02`.
- Skip entry = (posting index, byte offset, doc before); jump while base < target; restore the base.
- AND: leapfrog, rarest first; OR: heap, dedupe; phrase: AND + positions p + i.
- BM25: idf = ln(1 + (N − df + 0.5)/(df + 0.5)); tf × 2.2 / (tf + 1.2 × (0.25 + 0.75 × dl/avgdl)).
- Top k: min-heap of size k, ties to the lower doc.
- Measured: 3.61 bytes per posting with positions (3.5× smaller), skips 7× fewer postings decoded, heap of 10 several times faster than keeping every score.
