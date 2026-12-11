# Backend Day 36: Full-text search in depth (analyzers step by step and where a crude stemmer breaks matching, an inverted index over 20,000 titles with merge and galloping intersections vs scanning every title, phrase queries with positions, postings 25 % of their size with delta + varint, raw counts vs TF-IDF vs BM25 with saturation and length normalisation, LIKE '%cat%' false matches, top-k heaps, deep paging vs search_after with shard costs, fuzzy matching with edit distance and a fixed prefix, Elasticsearch mappings and queries)

**Goal:**
- Understand what a search engine (Elasticsearch, OpenSearch, Solr, all built on Lucene, as I know them) does with your text, so you can design product search, log search or "search as you type" and explain relevance instead of guessing.
- Know why `LIKE '%term%'` doesn't scale or rank, how an **inverted index** answers queries, why **BM25** ranks the way it does, and the classic production traps: analyzers that don't match at index and query time, deep pagination, fuzzy queries that are slow or too loose.
- Ready for: "How does Elasticsearch work?", "Why is my search result missing?", "Explain TF-IDF/BM25", "How do you paginate 1 million hits?", "How do you handle typos?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026 with **no libraries and no search engine**: the analyzer, index, BM25, heaps and edit distance are hand-written so every step is visible. Lucene/Elasticsearch internals (FSTs, skip lists, block-max scoring) and the JSON mappings and queries in section 10 are **as I know them, not run here**.
- Costs are reported as **comparisons, DP cells and bytes**, which don't depend on the machine; I report no timings. Every program printed the same output on 3 repeated runs (same md5).
- Builds on backend [Day 3](day-03-indexes-and-btrees.md) (B-tree indexes), [Day 35](day-35-serialization-formats-compression.md) (varints) and system design [Day 18](../system-design/day-18-search-autocomplete.md) (autocomplete).

---

## 1. Simple explanation
> **In one line:** a search engine turns each document into a list of normalised words (terms), keeps for every term the list of documents that contain it, and answers a query by combining those lists and scoring each match.
>
> **Picture:** the index at the back of a book: look up "photosynthesis" and get page numbers, instead of reading every page.

- **Analyzing** turns text into terms: split, lowercase, remove accents and stop words, maybe stem (`running` → `run`). The **same** analysis must run on the query.
- **The inverted index** maps term → posting list (sorted doc ids, often with positions and counts).
- **Querying**: AND = intersect lists, OR = union, phrase = check positions.
- **Scoring**: rank matches by how well they match (BM25 by default in Lucene, as I know it).
- **A database B-tree** is great for exact values and prefixes (`name = 'x'`, `name LIKE 'sam%'`) but can't use an index for `LIKE '%term%'` and doesn't rank.

## 2. Key definitions
> **In one line:** the vocabulary of search.
>
> **Picture:** the labels in the library's catalogue room.

| Term | Meaning |
|---|---|
| Document | one searchable item (a product, a log line) |
| Token / term | a piece of text after splitting / after normalisation (what's indexed) |
| Analyzer | tokenizer + filters (lowercase, ASCII folding, stop words, stemming, synonyms) |
| Inverted index | term → posting list |
| Posting list | the sorted ids of documents containing a term (plus positions, frequencies) |
| Term frequency (tf) | how many times a term occurs in one document |
| Document frequency (df) / idf | how many documents contain the term / a weight that is high for rare terms |
| BM25 | the ranking formula: idf × saturated tf, normalised by document length |
| Precision / recall | how many results are relevant / how many relevant documents were found |
| Edge n-gram | prefixes of a term (`sa`, `sam`, ...), indexed for search-as-you-type |
| Edit (Levenshtein) distance | insertions, deletions and substitutions to turn one word into another |
| Shard / segment | a slice of the index on one node / an immutable piece of a Lucene index |

## 3. Analyzers: the step everyone gets wrong
> **In one line:** split, lowercase, fold accents, drop stop words, stem; and run the same steps on the query, or matches silently disappear.
>
> **Picture:** washing and cutting vegetables the same way before they go into the pot and before you taste.

```java
import java.text.Normalizer;
import java.util.*;

// What a search analyzer does to text before indexing: split, lowercase, fold accents, drop stop words, stem, edge n-grams.
public class Analyzer {
    static final Set<String> STOP = Set.of("a", "an", "the", "and", "or", "for", "with", "of", "to", "in", "is");
    static List<String> tokens(String s) {                                      // split on anything that isn't a letter or digit
        List<String> out = new ArrayList<>(); for (String t : s.split("[^\\p{L}\\p{N}]+")) if (!t.isEmpty()) out.add(t); return out;
    }
    static String fold(String t) { return Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}", ""); }   // café -> cafe
    static String stem(String t) {                                              // a tiny suffix stripper (real stemmers have many more rules)
        for (String suf : new String[]{"ing", "ers", "es", "er", "s"}) if (t.length() > suf.length() + 2 && t.endsWith(suf)) return t.substring(0, t.length() - suf.length());
        return t;
    }
    static List<String> analyze(String s) {
        List<String> out = new ArrayList<>();
        for (String t : tokens(s)) { t = fold(t.toLowerCase(Locale.ROOT)); if (!STOP.contains(t)) out.add(stem(t)); }
        return out;
    }
    public static void main(String[] a) {
        String doc = "The Running Shoes for Runners, with Café-Style Laces (2-Pack)!";
        System.out.println("text:        " + doc);
        System.out.println("tokens:      " + tokens(doc));
        List<String> low = new ArrayList<>(); for (String t : tokens(doc)) low.add(fold(t.toLowerCase(Locale.ROOT)));
        System.out.println("lower+fold:  " + low);
        System.out.println("analyzed:    " + analyze(doc));
        for (String q : new String[]{"running shoe", "RUNNER", "cafe laces", "the shoes"}) System.out.println("query '" + q + "' -> " + analyze(q));
        String w = "samsung"; List<String> g = new ArrayList<>(); for (int n = 2; n <= Math.min(6, w.length()); n++) g.add(w.substring(0, n));
        System.out.println("edge n-grams of 'samsung' (2..6) for search-as-you-type: " + g);
        System.out.println("'ı' (Turkish dotless i) upper-cased in ROOT locale: " + "ı".toUpperCase(Locale.ROOT) + "; 'I' lower-cased in Turkish: " + "I".toLowerCase(Locale.forLanguageTag("tr")) + " (why analyzers fix the locale)");
        System.out.println("over-stemming: " + stem("news") + " / " + stem("new") + ", " + stem("glasses") + " / " + stem("glass") + "  (a stemmer trades precision for recall)");
    }
}
```

Real output (JDK 21):

```text
text:        The Running Shoes for Runners, with Café-Style Laces (2-Pack)!
tokens:      [The, Running, Shoes, for, Runners, with, Café, Style, Laces, 2, Pack]
lower+fold:  [the, running, shoes, for, runners, with, cafe, style, laces, 2, pack]
analyzed:    [runn, sho, runn, cafe, style, lac, 2, pack]
query 'running shoe' -> [runn, shoe]
query 'RUNNER' -> [runn]
query 'cafe laces' -> [cafe, lac]
query 'the shoes' -> [sho]
edge n-grams of 'samsung' (2..6) for search-as-you-type: [sa, sam, sams, samsu, samsun]
'ı' (Turkish dotless i) upper-cased in ROOT locale: I; 'I' lower-cased in Turkish: ı (why analyzers fix the locale)
over-stemming: new / new, glass / glas  (a stemmer trades precision for recall)
```

- **Each step widens matching (recall):** `Runners` and `RUNNER` both became `runn`; `Café` matched `cafe`.
- **My crude stemmer broke a match**, which is the lesson: `shoes` became `sho` (the `es` rule) but `shoe` stayed `shoe`, so a query for "running shoe" **misses** a title with "Shoes". It also merged `news` with `new` and split `glasses` (`glass`) from `glass` (`glas`). Real stemmers (Porter/Snowball, or a dictionary-based "lemmatiser") are much more careful, as I know them, but every stemmer trades precision for recall. Test the analyzer on your real vocabulary.
- **Stop words:** dropping `the` saves space but breaks phrases like "The Who" or "to be or not to be"; modern setups often keep them (as I know Elasticsearch's standard analyzer does by default).
- **Locale:** lowercase with a fixed locale (`Locale.ROOT`); in Turkish, `I` lower-cases to dotless `ı`, which would never match `i`.
- **Edge n-grams** at index time give instant prefix matches for search-as-you-type, at the cost of a bigger index (the query side should **not** be n-grammed).

## 4. The inverted index
> **In one line:** for 20,000 titles, intersecting posting lists took 1,400–11,600 comparisons where scanning every title took about 100,000, with the same results.
>
> **Picture:** for each word, a sorted list of page numbers; finding pages with both words is walking two lists side by side.

```java
import java.util.*;

// An inverted index over 20,000 generated product titles: AND by merging sorted postings vs scanning every document,
// phrase queries with positions, and postings sizes raw vs delta + varint.
public class InvertedIndex {
    static final String[] BRAND = {"samsung", "apple", "oneplus", "xiaomi", "boat", "sony", "lenovo", "hp"};
    static final String[] THING = {"phone", "case", "charger", "cable", "earbuds", "laptop", "watch", "speaker", "tablet", "cover"};
    static final String[] ADJ = {"black", "red", "blue", "fast", "wireless", "slim", "pro", "mini", "usb", "type", "c", "128gb", "magnetic", "leather"};
    static List<String[]> docs = new ArrayList<>();
    static Map<String, List<long[]>> postings = new TreeMap<>();                 // term -> [(doc, position)...] in doc order
    static long cmp;                                                            // comparisons, as a cost that doesn't depend on the machine

    static int[] docsOf(String t) { List<long[]> p = postings.getOrDefault(t, List.of()); return p.stream().mapToInt(x -> (int) x[0]).distinct().toArray(); }
    static int[] and(int[] a, int[] b) {                                        // merge two sorted lists
        int i = 0, j = 0, n = 0; int[] out = new int[Math.min(a.length, b.length)];
        while (i < a.length && j < b.length) { cmp++; if (a[i] == b[j]) { out[n++] = a[i]; i++; j++; } else if (a[i] < b[j]) i++; else j++; }
        return Arrays.copyOf(out, n);
    }
    static int[] gallop(int[] small, int[] big) {                               // for each item of the short list, jump ahead in the long one
        int[] out = new int[small.length]; int n = 0, lo = 0;
        for (int x : small) {
            int step = 1, hi = lo;
            while (hi < big.length) { cmp++; if (big[hi] >= x) break; lo = hi + 1; hi += step; step *= 2; }   // 1, 2, 4, 8... ahead
            hi = Math.min(hi, big.length - 1);
            while (lo <= hi) { int m = (lo + hi) >>> 1; cmp++; if (big[m] < x) lo = m + 1; else hi = m - 1; }   // binary search in the gap
            if (lo < big.length && big[lo] == x) out[n++] = x;
            if (lo >= big.length) break;
        }
        return Arrays.copyOf(out, n);
    }
    static boolean galloping;
    static int[] andAll(String... terms) {
        int[][] ls = new int[terms.length][]; for (int i = 0; i < terms.length; i++) ls[i] = docsOf(terms[i]);
        Arrays.sort(ls, Comparator.comparingInt(x -> x.length));                // rarest first keeps the running result small
        int[] r = ls[0]; for (int i = 1; i < ls.length; i++) r = galloping ? gallop(r, ls[i]) : and(r, ls[i]); return r;
    }
    static List<Integer> scan(String... terms) {                                // no index: look at every word of every document
        List<Integer> r = new ArrayList<>();
        for (int d = 0; d < docs.size(); d++) { boolean all = true;
            for (String t : terms) { boolean f = false; for (String w : docs.get(d)) { cmp++; if (w.equals(t)) { f = true; break; } } if (!f) { all = false; break; } }
            if (all) r.add(d); }
        return r;
    }
    static List<Integer> phrase(String a, String b) {                           // b right after a
        Map<Integer, Set<Integer>> posA = new HashMap<>(); for (long[] p : postings.getOrDefault(a, List.of())) posA.computeIfAbsent((int) p[0], k -> new HashSet<>()).add((int) p[1]);
        TreeSet<Integer> r = new TreeSet<>(); for (long[] p : postings.getOrDefault(b, List.of())) { Set<Integer> s = posA.get((int) p[0]); if (s != null && s.contains((int) p[1] - 1)) r.add((int) p[0]); }
        return new ArrayList<>(r);
    }
    static int varintLen(long v) { int n = 1; while ((v >>>= 7) != 0) n++; return n; }

    public static void main(String[] a) {
        Random r = new Random(36);
        for (int d = 0; d < 20_000; d++) {
            List<String> w = new ArrayList<>(); w.add(BRAND[r.nextInt(BRAND.length)]);
            int adj = 1 + r.nextInt(4); for (int i = 0; i < adj; i++) w.add(ADJ[r.nextInt(ADJ.length)]);
            w.add(THING[r.nextInt(THING.length)]); if (r.nextInt(3) == 0) w.add(THING[r.nextInt(THING.length)]);
            if (r.nextInt(100) == 0) w.add("refurbished");                        // a rare term: about 1 title in 100
            docs.add(w.toArray(new String[0]));
            for (int p = 0; p < w.size(); p++) postings.computeIfAbsent(w.get(p), k -> new ArrayList<>()).add(new long[]{d, p});
        }
        long words = docs.stream().mapToLong(x -> x.length).sum();
        System.out.printf("20,000 titles, %,d words, %d distinct terms; e.g. doc 0 = %s%n", words, postings.size(), String.join(" ", docs.get(0)));
        for (String[] q : new String[][]{{"red", "phone"}, {"samsung", "leather", "case"}, {"apple", "128gb", "magnetic", "watch"}, {"refurbished", "phone"}, {"refurbished", "apple", "watch"}}) {
            cmp = 0; int[] x = andAll(q); long ci = cmp; galloping = true; cmp = 0; int[] g = andAll(q); long cg = cmp; galloping = false;
            cmp = 0; List<Integer> y = scan(q); long cs = cmp;
            System.out.printf("AND %-28s %,4d hits; comparisons: merge %,6d, galloping %,6d, scanning every title %,7d; same docs: %b%n",
                String.join(" ", q), x.length, ci, cg, cs, Arrays.equals(x, y.stream().mapToInt(i -> i).toArray()) && Arrays.equals(x, g));
        }
        List<Integer> ph = phrase("phone", "case"), both = new ArrayList<>(); for (int d : andAll("phone", "case")) both.add(d);
        System.out.printf("phrase \"phone case\": %,d titles; both words anywhere: %,d (positions make the difference)%n", ph.size(), both.size());
        long raw = 0, delta = 0;
        for (var e : postings.entrySet()) { int[] ds = docsOf(e.getKey()); raw += 4L * ds.length; int prev = 0; for (int d : ds) { delta += varintLen(d - prev); prev = d; } }
        System.out.printf("doc-id postings: %,d bytes as 4-byte ints, %,d bytes as delta + varint (%.0f%%)%n", raw, delta, 100.0 * delta / raw);
        System.out.printf("posting list lengths (documents): apple %,d, red %,d, phone %,d, leather %,d, watch %,d, refurbished %,d%n", docsOf("apple").length, docsOf("red").length, docsOf("phone").length, docsOf("leather").length, docsOf("watch").length, docsOf("refurbished").length);
    }
}
```

Real output (JDK 21):

```text
20,000 titles, 96,475 words, 33 distinct terms; e.g. doc 0 = sony 128gb black slim laptop
AND red phone                     473 hits; comparisons: merge  5,478, galloping  8,354, scanning every title 106,069; same docs: true
AND samsung leather case           51 hits; comparisons: merge  8,343, galloping  9,702, scanning every title 100,154; same docs: true
AND apple 128gb magnetic watch      7 hits; comparisons: merge 11,565, galloping 10,040, scanning every title 100,310; same docs: true
AND refurbished phone              31 hits; comparisons: merge  2,790, galloping  1,442, scanning every title  97,574; same docs: true
AND refurbished apple watch         4 hits; comparisons: merge  5,167, galloping  1,777, scanning every title  97,640; same docs: true
phrase "phone case": 62 titles; both words anywhere: 137 (positions make the difference)
doc-id postings: 370,020 bytes as 4-byte ints, 92,565 bytes as delta + varint (25%)
posting list lengths (documents): apple 2,468, red 3,321, phone 2,631, leather 3,331, watch 2,564, refurbished 195
```

- **Merge intersection** walks two sorted lists with two pointers: cost ≈ the sum of their lengths. Doing the **rarest list first** keeps the running result small for later terms.
- **Galloping (exponential) search** jumps ahead in the long list: it lost when the lists had similar lengths (`red phone`: 8,354 vs 5,478) and **won when one term was rare** (`refurbished phone`: 1,442 vs 2,790; `refurbished apple watch`: 1,777 vs 5,167). Lucene uses skip data in postings for the same effect, as I know it.
- **Scanning every title** cost about 100,000 comparisons for every query, and it grows with the number of documents, not with the number of matches. That's `LIKE '%...%'` in a database.
- **Phrases need positions:** "phone case" as a phrase matched 62 titles, but both words anywhere matched 137.
- **Compression:** sorted doc ids stored as gaps with varints (backend Day 35) took **25 %** of 4-byte ints. Smaller postings mean more of the index fits in the OS page cache, which is the real speed win.

## 5. Ranking: TF-IDF and BM25
> **In one line:** raw counts reward keyword stuffing; TF-IDF weights rare terms; BM25 also saturates repeated terms and favours shorter documents.
>
> **Picture:** judging an essay on a topic: mentioning the topic ten times doesn't make it ten times better, and a short focused essay beats a long rambling one.

```java
import java.util.*;

// Ranking: raw term frequency vs TF-IDF vs BM25 on six small documents, showing saturation, length normalisation and rare terms.
public class Bm25 {
    static String[][] docs = {
        {"d1", "samsung galaxy phone with fast charger"},
        {"d2", "phone phone phone phone phone phone phone phone phone phone case"},
        {"d3", "leather phone case for samsung galaxy"},
        {"d4", "a very long product description of a samsung phone stand holder mount for desk car bike and kitchen use with many words"},
        {"d5", "magnetic phone case"},
        {"d6", "usb cable"}};
    static List<String> words(String s) { return Arrays.asList(s.split(" ")); }
    static double bm25(String doc, String q, double k1, double b) {
        int N = docs.length; double avg = Arrays.stream(docs).mapToInt(d -> words(d[1]).size()).average().orElse(1); double s = 0; List<String> w = words(doc);
        for (String t : q.split(" ")) {
            long n = Arrays.stream(docs).filter(d -> words(d[1]).contains(t)).count(); long tf = w.stream().filter(t::equals).count();
            double idf = Math.log(1 + (N - n + 0.5) / (n + 0.5));                  // the idf form Lucene uses, as I know it
            s += idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * w.size() / avg));
        }
        return s;
    }
    static double tfidf(String doc, String q) {
        double s = 0; List<String> w = words(doc);
        for (String t : q.split(" ")) { long n = Arrays.stream(docs).filter(d -> words(d[1]).contains(t)).count(); long tf = w.stream().filter(t::equals).count(); if (n > 0) s += tf * Math.log((double) docs.length / n); }
        return s;
    }
    static void rank(String q, String name, java.util.function.ToDoubleFunction<String> f) {
        List<String[]> l = new ArrayList<>(Arrays.asList(docs)); l.sort(Comparator.comparingDouble((String[] d) -> -f.applyAsDouble(d[1])).thenComparing(d -> d[0]));
        StringJoiner j = new StringJoiner("  "); for (String[] d : l) { double v = f.applyAsDouble(d[1]); if (v > 0) j.add(String.format("%s %.2f", d[0], v)); }
        System.out.printf("  %-22s %s%n", name, j);
    }
    public static void main(String[] a) {
        for (String[] d : docs) System.out.printf("%s (%2d words): %s%n", d[0], words(d[1]).size(), d[1]);
        for (String q : new String[]{"phone case", "samsung phone", "magnetic case"}) {
            System.out.println("query '" + q + "':");
            rank(q, "raw term counts", d -> { double s = 0; for (String t : q.split(" ")) s += words(d).stream().filter(t::equals).count(); return s; });
            rank(q, "TF-IDF", d -> tfidf(d, q));
            rank(q, "BM25 k1=1.2 b=0.75", d -> bm25(d, q, 1.2, 0.75));
            rank(q, "BM25 b=0 (no length)", d -> bm25(d, q, 1.2, 0));
        }
        System.out.print("BM25 term-frequency part for tf = 1, 2, 5, 10, 100 (k1 = 1.2, average length):");
        for (int tf : new int[]{1, 2, 5, 10, 100}) System.out.printf(" %.2f", tf * 2.2 / (tf + 1.2));
        System.out.println("  (it saturates at k1 + 1 = 2.2)");
        String[] words = {"cat", "category", "concatenate", "scatter", "cats", "black cat collar"};
        StringJoiner like = new StringJoiner(", "), tok = new StringJoiner(", ");
        for (String w : words) { if (w.contains("cat")) like.add(w); if (Arrays.asList(w.split(" ")).contains("cat")) tok.add(w); }
        System.out.println("SQL LIKE '%cat%' matches: " + like + "; token 'cat' matches: " + tok + " (and 'cats' only with stemming)");
    }
}
```

Real output (JDK 21):

```text
d1 ( 6 words): samsung galaxy phone with fast charger
d2 (11 words): phone phone phone phone phone phone phone phone phone phone case
d3 ( 6 words): leather phone case for samsung galaxy
d4 (22 words): a very long product description of a samsung phone stand holder mount for desk car bike and kitchen use with many words
d5 ( 3 words): magnetic phone case
d6 ( 2 words): usb cable
query 'phone case':
  raw term counts        d2 11.00  d3 2.00  d5 2.00  d1 1.00  d4 1.00
  TF-IDF                 d2 2.52  d3 0.88  d5 0.88  d1 0.18  d4 0.18
  BM25 k1=1.2 b=0.75     d5 1.27  d2 1.07  d3 1.06  d1 0.27  d4 0.14
  BM25 b=0 (no length)   d2 1.17  d3 0.93  d5 0.93  d1 0.24  d4 0.24
query 'samsung phone':
  raw term counts        d2 10.00  d1 2.00  d3 2.00  d4 2.00  d5 1.00
  TF-IDF                 d2 1.82  d1 0.88  d3 0.88  d4 0.88  d5 0.18
  BM25 k1=1.2 b=0.75     d1 1.06  d3 1.06  d4 0.56  d2 0.46  d5 0.33
  BM25 b=0 (no length)   d1 0.93  d3 0.93  d4 0.93  d2 0.47  d5 0.24
query 'magnetic case':
  raw term counts        d5 2.00  d2 1.00  d3 1.00
  TF-IDF                 d5 2.48  d2 0.69  d3 0.69
  BM25 k1=1.2 b=0.75     d5 3.03  d3 0.78  d2 0.61
  BM25 b=0 (no length)   d5 2.23  d2 0.69  d3 0.69
BM25 term-frequency part for tf = 1, 2, 5, 10, 100 (k1 = 1.2, average length): 1.00 1.38 1.77 1.96 2.17  (it saturates at k1 + 1 = 2.2)
SQL LIKE '%cat%' matches: cat, category, concatenate, scatter, cats, black cat collar; token 'cat' matches: cat, black cat collar (and 'cats' only with stemming)
```

- **Keyword stuffing:** d2 says `phone` ten times. Raw counts and TF-IDF put it **first** for "phone case" and "samsung phone"; BM25 drops it to second for "phone case" and to fourth for "samsung phone" (it doesn't even mention samsung).
- **Saturation:** BM25's tf part grows 1.00 → 1.38 → 1.77 → 1.96 → 2.17 for tf 1, 2, 5, 10, 100, never above k1 + 1 = 2.2.
- **Length normalisation (b):** with b = 0.75, the short d5 ("magnetic phone case") ranks first for "phone case"; with b = 0, d2's length is ignored and it wins again. Long descriptions (d4) get pushed down.
- **Rare terms dominate:** `magnetic` appears in one document, so for "magnetic case" it outweighs `case` (in three) by a lot.
- **k1 and b are tunable** per field in Elasticsearch (as I know it); most teams keep the defaults (1.2, 0.75) and tune with **boosts** (title over description), **function scores** (popularity, stock, recency) and **learning to rank** instead.
- **LIKE '%cat%'** matched `category`, `concatenate` and `scatter`; token matching found only `cat` and `black cat collar` (and `cats` only with stemming).

## 6. Top-k, deep paging and search_after
> **In one line:** a 10-slot heap finds the top 10 of a million hits in about one comparison per hit; page 1,000 needs a 10,000-slot heap on every shard, and with 5 shards the coordinator receives 50,000 hits to show 10.
>
> **Picture:** keeping only the ten tallest people while a crowd walks past, instead of lining up the whole crowd.

```java
import java.util.*;

// Top-k with a bounded heap vs sorting everything, and why deep paging (from = 10,000) is expensive but search_after isn't.
public class TopK {
    static long cmp;
    static final Comparator<long[]> BEST = (x, y) -> { cmp++; return x[1] != y[1] ? Long.compare(y[1], x[1]) : Long.compare(x[0], y[0]); };   // higher score, then lower id
    static List<long[]> top(long[][] hits, int k, long[] after) {
        PriorityQueue<long[]> heap = new PriorityQueue<>(BEST.reversed());      // the worst kept hit on top
        for (long[] h : hits) {
            if (after != null && BEST.compare(h, after) <= 0) continue;         // search_after: only hits ranked after the cursor
            if (heap.size() < k) heap.add(h); else if (BEST.compare(h, heap.peek()) < 0) { heap.poll(); heap.add(h); }
        }
        List<long[]> l = new ArrayList<>(heap); l.sort(BEST); return l;
    }
    public static void main(String[] a) {
        Random r = new Random(36); long[][] hits = new long[1_000_000][];
        for (int i = 0; i < hits.length; i++) hits[i] = new long[]{i, r.nextInt(1_000_000)};
        cmp = 0; long[][] all = hits.clone(); Arrays.sort(all, BEST); long sortCmp = cmp;
        cmp = 0; List<long[]> t10 = top(hits, 10, null); long heapCmp = cmp;
        System.out.printf("1,000,000 matching docs: sorting all %,d comparisons; a 10-slot heap %,d; same top 10: %b%n", sortCmp, heapCmp,
            Arrays.deepEquals(t10.toArray(), Arrays.copyOf(all, 10)));
        for (int page : new int[]{0, 99, 999}) {
            int from = page * 10; cmp = 0; List<long[]> l = top(hits, from + 10, null); List<long[]> pg = l.subList(from, from + 10);
            System.out.printf("page %4d (from=%,6d): heap of %,6d entries, %,10d comparisons; first hit id %d%n", page + 1, from, from + 10, cmp, pg.get(0)[0]);
        }
        long[] cursor = all[9_989]; cmp = 0; List<long[]> next = top(hits, 10, cursor);
        System.out.printf("search_after the last hit of page 999: %,d comparisons with a 10-slot heap, first hit id %d (the same as page 1,000: %b)%n", cmp, next.get(0)[0], next.get(0)[0] == all[9_990][0]);
        int shards = 5;                                                         // each shard sends its own top (from + size) to the coordinator
        for (int from : new int[]{0, 990, 9_990}) System.out.printf("with %d shards, from=%,5d: the coordinator receives %,6d hits to keep 10; search_after: %d%n", shards, from, shards * (from + 10), shards * 10);
    }
}
```

Real output (JDK 21):

```text
1,000,000 matching docs: sorting all 18,640,935 comparisons; a 10-slot heap 1,000,758; same top 10: true
page    1 (from=     0): heap of     10 entries,  1,000,758 comparisons; first hit id 91844
page  100 (from=   990): heap of  1,000 entries,  1,139,473 comparisons; first hit id 424483
page 1000 (from= 9,990): heap of 10,000 entries,  2,289,737 comparisons; first hit id 302242
search_after the last hit of page 999: 1,990,829 comparisons with a 10-slot heap, first hit id 302242 (the same as page 1,000: true)
with 5 shards, from=    0: the coordinator receives     50 hits to keep 10; search_after: 50
with 5 shards, from=  990: the coordinator receives  5,000 hits to keep 10; search_after: 50
with 5 shards, from=9,990: the coordinator receives 50,000 hits to keep 10; search_after: 50
```

- **Heap vs sort:** 1.0 M comparisons vs 18.6 M for sorting everything, the same top 10. The engine never sorts all hits.
- **Deep paging:** page 1,000 (`from = 9,990`) needed a heap of 10,000 and 2.3 M comparisons on one node. The bigger cost is **distributed**: every shard sends its top `from + size` to the coordinator, so 5 shards send 50,000 hits to show 10. Elasticsearch refuses `from + size > 10,000` by default (`index.max_result_window`, as I know it).
- **search_after** passes the last hit's sort values (score, then a unique tie-breaker like id) as a cursor: a 10-slot heap on each shard and 50 hits to the coordinator for any page. On a single node it saved only about 13 % of comparisons here, because every hit is still checked; the win is memory and shard traffic. For exports, use a point-in-time + search_after (or scroll, as I know it).
- **Always add a tie-breaker** (id) to the sort, or equal scores reorder between pages and users see duplicates or gaps.

## 7. Typos: fuzzy matching
> **In one line:** compare the query with dictionary terms by edit distance ≤ 2; fixing the first letter cut the work about 20 times but missed `xphone` → `iphone`.
>
> **Picture:** a librarian who knows "iphnoe" probably means "iphone", but checks only books whose titles start with the same letter.

```java
import java.util.*;

// Typo-tolerant search: Levenshtein distance <= 2 against the term dictionary, with and without a fixed first letter.
public class Fuzzy {
    static long cells;
    static int lev(String a, String b, int max) {                               // dynamic programming, stopping early once a row exceeds max
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i; int best = cur[0];
            for (int j = 1; j <= b.length(); j++) { cells++; cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1)); best = Math.min(best, cur[j]); }
            if (best > max) return max + 1;
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
    public static void main(String[] a) {
        Random r = new Random(36); TreeSet<String> dict = new TreeSet<>(List.of("iphone", "phone", "samsung", "charger", "charge", "change", "earphone", "headphone", "samsonite", "chair", "cable", "table"));
        String abc = "abcdefghijklmnopqrstuvwxyz";
        while (dict.size() < 50_000) { int n = 4 + r.nextInt(7); StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(abc.charAt(r.nextInt(26))); dict.add(b.toString()); }
        System.out.println("dictionary: 50,000 terms (12 real words + random filler)");
        for (String q : new String[]{"iphnoe", "samsng", "chargr", "tabel", "xphone"}) {
            for (int prefix : new int[]{0, 1}) {
                cells = 0; List<String> hit = new ArrayList<>(); int scanned = 0;
                for (String t : dict) {
                    if (prefix == 1 && t.charAt(0) != q.charAt(0)) continue;
                    if (Math.abs(t.length() - q.length()) > 2) continue;           // the length alone rules it out
                    scanned++; int d = lev(q, t, 2); if (d <= 2) hit.add(t + ":" + d);
                }
                hit.sort(Comparator.comparingInt((String s) -> Integer.parseInt(s.split(":")[1])).thenComparing(s -> s));
                System.out.printf("'%s' first letter fixed=%s: %,6d terms compared, %,9d DP cells, matches %s%n", q, prefix == 1 ? "yes" : "no ", scanned, cells, hit.size() > 6 ? hit.subList(0, 6) + " +" + (hit.size() - 6) : hit);
            }
        }
    }
}
```

Real output (JDK 21):

```text
dictionary: 50,000 terms (12 real words + random filler)
'iphnoe' first letter fixed=no : 35,521 terms compared,   690,785 DP cells, matches [iphone:2, ippnor:2]
'iphnoe' first letter fixed=yes:  1,313 terms compared,    33,471 DP cells, matches [iphone:2, ippnor:2]
'samsng' first letter fixed=no : 35,521 terms compared,   690,993 DP cells, matches [samsung:1]
'samsng' first letter fixed=yes:  1,407 terms compared,    35,373 DP cells, matches [samsung:1]
'chargr' first letter fixed=no : 35,521 terms compared,   691,121 DP cells, matches [charge:1, charger:1, chair:2, change:2, dargr:2, hrgr:2]
'chargr' first letter fixed=yes:  1,385 terms compared,    35,179 DP cells, matches [charge:1, charger:1, chair:2, change:2]
'tabel' first letter fixed=no : 28,408 terms compared,   505,907 DP cells, matches [anel:2, iael:2, raben:2, sabzl:2, table:2, taey:2] +6
'tabel' first letter fixed=yes:  1,072 terms compared,    24,998 DP cells, matches [table:2, taey:2, taez:2, tbxl:2, tmbzl:2, trel:2] +1
'xphone' first letter fixed=no : 35,521 terms compared,   691,227 DP cells, matches [iphone:1, phone:1, wkhone:2]
'xphone' first letter fixed=yes:  1,394 terms compared,    35,053 DP cells, matches []
```

- **Edit distance 1–2 catches most typos:** `samsng` → `samsung` (1), `chargr` → `charger`/`charge` (1). But distance 2 over a large dictionary also returns junk (`ippnor`, `dargr`), so rank fuzzy matches **below** exact ones and prefer distance 1.
- **Transpositions:** `tabel` → `table` is 2 in plain Levenshtein; Damerau-Levenshtein counts a swap of neighbours as 1 (Elasticsearch's fuzzy queries count transpositions by default, as I know it).
- **A fixed prefix** (`prefix_length` in Elasticsearch): comparing only terms with the same first letter cut the dynamic-programming work from ~690,000 cells to ~35,000, but `xphone` found nothing. People rarely mistype the first letter, so 1 is a common choice.
- **Real engines don't scan the dictionary:** Lucene builds a Levenshtein automaton and walks it against the term dictionary (an FST), as I know it. Still, fuzzy queries are among the most expensive; use `fuzziness: AUTO` (0 for short words, 1 for 3–5 letters, 2 for longer, as I know it).
- **Alternatives:** "did you mean" suggestions from query logs, phonetic matching for names, n-gram similarity.

## 8. Keeping the index up to date
> **In one line:** the database is the source of truth; the search index is a copy updated from changes, with a short delay.
>
> **Picture:** the book's index is reprinted after the chapters change, not before.

- **Dual writes** (app writes DB then index) drift when one write fails. Prefer **change data capture** or the **outbox** pattern (backend Days 25 and 31): the DB change becomes an event that an indexer consumes, retries and replays.
- **Near-real-time:** Lucene writes new segments and makes them searchable on refresh (1 s by default in Elasticsearch, as I know it), so a document isn't searchable immediately; don't read-your-write through search.
- **Segments are immutable:** updates are delete + re-add; merges clean up deleted docs in the background.
- **Reindexing:** analyzer or mapping changes need a full reindex into a **new index** and an alias switch (zero downtime), like a blue-green deploy.
- **Version or sequence checks:** ignore an event older than the indexed version, or out-of-order events overwrite newer data.

## 9. Search at scale
> **In one line:** shard to spread data and work, replicate for reads and failover, route queries to every shard and merge.
>
> **Picture:** the encyclopedia split into volumes, with copies in several libraries.

- **Shards:** a query fans out to all shards; each returns its top hits; the coordinator merges (section 6). Too many small shards waste memory; too few large ones limit parallelism (tens of GB per shard is a common guideline, as I know it).
- **Replicas** serve reads and take over on failure.
- **Scores across shards:** idf is computed per shard, so small shards with skewed data give slightly different scores; usually acceptable.
- **Filters vs queries:** filters (in stock, category, price range) don't score and are cached; put them in `filter`, not `must`.
- **Facets/aggregations** use columnar doc values, not the inverted index.

## 10. Elasticsearch mappings and queries (not run)
> **In one line:** a mapping chooses the analyzer per field; a query combines scoring clauses with non-scoring filters.
>
> **Picture:** the catalogue card layout and the questions you're allowed to ask.

```json
PUT /products
{
  "settings": { "analysis": { "analyzer": {
      "en_text":  { "tokenizer": "standard", "filter": ["lowercase", "asciifolding", "porter_stem"] },
      "prefix":   { "tokenizer": "standard", "filter": ["lowercase", "asciifolding", "edge3_15"] } },
    "filter": { "edge3_15": { "type": "edge_ngram", "min_gram": 3, "max_gram": 15 } } } },
  "mappings": { "properties": {
      "title":   { "type": "text", "analyzer": "en_text",
                   "fields": { "prefix": { "type": "text", "analyzer": "prefix", "search_analyzer": "standard" },
                               "raw":    { "type": "keyword" } } },
      "brand":   { "type": "keyword" },
      "price":   { "type": "scaled_float", "scaling_factor": 100 },
      "inStock": { "type": "boolean" } } }
}

GET /products/_search
{
  "query": { "bool": {
      "must":   [ { "multi_match": { "query": "samsng phone case", "fields": ["title^3", "title.prefix"], "fuzziness": "AUTO", "prefix_length": 1 } } ],
      "filter": [ { "term": { "inStock": true } }, { "range": { "price": { "lte": 2000 } } } ] } },
  "sort": [ "_score", { "id": "asc" } ],
  "size": 10,
  "search_after": [ 12.7, "p-1042" ]
}
```

- `keyword` fields are not analyzed: exact filters, sorting and aggregations. `text` fields are analyzed for full-text search.
- `search_analyzer: standard` on the prefix field keeps the **query** from being n-grammed.
- In Spring, Spring Data Elasticsearch or the official Java client send the same JSON (not run here).
- **PostgreSQL** has full-text search too (`tsvector`, `tsquery`, GIN indexes, `ts_rank`), good enough for many apps before a separate engine (as I know it; not run, and no database was used today).

## 11. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the catalogue cabinet.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `String.split("[^\\p{L}\\p{N}]+")` | regex split on runs of non-letters/digits (Unicode classes) | a char loop with `Character.isLetterOrDigit` | O(n) |
| `Normalizer.normalize(s, NFD)` + `replaceAll("\\p{M}", "")` | splits `é` into `e` + a combining accent, then removes accents | a lookup table | O(n) |
| `toLowerCase(Locale.ROOT)` | locale-independent case mapping | per-char `Character.toLowerCase` | O(n) |
| `TreeMap<String, List<long[]>>` | the term dictionary, sorted (like Lucene's, which is an FST) | `HashMap` | O(log terms) |
| two-pointer merge | intersection of sorted arrays | `retainAll` on sets | O(a + b) |
| exponential + binary search | galloping intersection | `Arrays.binarySearch` per item | O(a log(b / a)) |
| `Math.log` | natural logarithm for idf | - | O(1) |
| `PriorityQueue` with a comparator | a binary heap; `peek` = the worst kept hit | sorting everything | O(n log k) |
| `Arrays.sort(Object[], cmp)` | TimSort (merge-based, stable) | - | O(n log n) |
| rolling two-row DP arrays | Levenshtein with O(m) memory and an early exit | the full m × n table | O(m · n) cells |

## 12. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the misfiled cards in the catalogue.

1. `LIKE '%term%'` for user search: full scans, no ranking, `cat` in `category`.
2. Different analyzers at index and query time (or a stemmer that isn't consistent, as above).
3. Using `text` fields for exact filters or sorting (use `keyword`).
4. Deep pagination with `from`/`size` instead of `search_after`.
5. No tie-breaker in the sort.
6. Fuzzy queries with distance 2 on short words, or no prefix length.
7. Dual writes from the app without retries or reconciliation.
8. Changing an analyzer without a reindex.
9. Expecting a write to be searchable instantly.
10. Putting filters in scoring clauses.
11. Ranking on text only, without business signals (stock, popularity).
12. Hundreds of tiny shards.

## 13. Every-corner checklist
> **In one line:** questions to ask before shipping search.
>
> **Picture:** the librarian's opening checklist.

- Which fields are full-text, which are exact (keyword), which are numbers/dates?
- Analyzer per field, tested on real data, the same at query time (or a deliberate search analyzer)?
- Synonyms, stemming, accents, languages, locales?
- Typos: fuzziness, prefix length, suggestions?
- Ranking: field boosts, business signals, ties broken?
- Pagination: search_after; a result window limit?
- Index updates: CDC/outbox, refresh delay, versions, reindex with aliases?
- Shards and replicas sized; slow query logging?

## 14. Interview questions with answers
> **In one line:** short answers for the search round.
>
> **Picture:** the whiteboard round.

1. **What's an inverted index?** Term → sorted list of documents (with positions and counts).
2. **Why not `LIKE '%x%'`?** It can't use a B-tree, scans everything, matches inside words and doesn't rank.
3. **What's an analyzer?** Tokenizer + filters; the same pipeline must run on queries.
4. **Explain BM25.** idf × saturated term frequency with document-length normalisation (k1, b).
5. **TF-IDF vs BM25?** BM25 saturates tf and normalises length, so stuffing and long documents don't win.
6. **How do AND queries run fast?** Intersect sorted postings, rarest first; skip/gallop in long lists.
7. **How do phrase queries work?** Positions in postings: the second term at position + 1.
8. **Why is deep paging slow?** Every shard returns from + size hits; use search_after with a tie-breaker.
9. **How do you handle typos?** Edit distance (fuzziness AUTO, prefix length 1), suggestions, n-grams.
10. **How does search-as-you-type work?** Edge n-grams at index time (or a completion suggester), not at query time.
11. **How do you keep the index in sync?** CDC/outbox events, idempotent indexer, versions, alias-based reindex.
12. **Why isn't my new document found?** Not refreshed yet (near-real-time), or the analyzers differ.
13. **text vs keyword?** Analyzed full-text vs exact value for filters, sorting and aggregations.
14. **Why compress postings?** More of the index fits in memory; delta + varint is about 4× smaller here.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the librarian's incident notebook.

1. **Searching "shoe" doesn't find "Running Shoes".** Inconsistent stemming or a missing plural rule: check `_analyze` on both, use a proper stemmer.
2. **Users get errors on page 1,001.** `max_result_window`: switch to search_after (and nobody reads page 1,001; cap the UI).
3. **Products appear on two pages.** Sorting by score only: add an id tie-breaker.
4. **Out-of-stock products rank first.** Text-only ranking: filter or demote by stock, boost popularity.
5. **Search CPU spikes when users type fast.** Fuzzy + prefix queries per keystroke: debounce, edge n-grams, fuzziness only on full words.
6. **A price change takes minutes to show in search.** The indexer lags or failed: monitor consumer lag, retry, version checks.
7. **After changing synonyms nothing changed.** Index-time synonyms need a reindex (or use search-time synonyms).
8. **"iphnoe" returns nothing.** No fuzziness: add fuzziness AUTO with prefix length 1, or "did you mean".

## 16. Practice tasks and quick revision
> **In one line:** the 12-problem set is [day-36-practice-problems.md](day-36-practice-problems.md); the card below is search on one page.
>
> **Picture:** the sticky note on the catalogue cabinet.

- Practice: tokens with positions, boolean AND/OR/NOT queries, phrase queries, BM25 scores, highlighting, top-k with ties, search_after pages, Levenshtein with an early exit, edge n-gram autocomplete, synonym expansion, gap + varint postings, Levenshtein vs transpositions.
- Analyze the same way at index and query time; test the analyzer.
- Inverted index: postings sorted, intersect rarest first; positions for phrases; delta + varint.
- BM25: idf × saturated tf with length normalisation; boosts and business signals on top.
- Top-k heaps; search_after with a tie-breaker instead of deep `from`.
- Fuzziness AUTO with a prefix of 1; fuzzy below exact.
- The DB is the truth; index via CDC/outbox; reindex with aliases.
