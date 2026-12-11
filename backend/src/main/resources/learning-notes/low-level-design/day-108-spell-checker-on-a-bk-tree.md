# Day 108: Design a Spell Checker and Fuzzy Finder on a BK-Tree (find every dictionary word within **k typos** of what the user typed **without comparing against every word**: words hang in a tree on edges labelled with their edit distance, and the triangle inequality tells you which branches can't contain an answer, the idea behind "did you mean?", fuzzy product search and typo-tolerant commands)

**Goal:**
- Design the core of a typo-tolerant lookup:
  - **Edit distance:** the **Levenshtein distance** between two words is the smallest number of single-letter inserts, deletes and substitutions that turn one into the other ("book" → "bool" is 1). Computed with a small table, keeping only two rows.
  - **The BK-tree** (Burkhard and Keller, 1973): the first word is the root; every other word walks down from the root, computes its distance `d` to the node it is at, and goes to that node's child on edge `d` (or becomes that child if there is none).
  - **Search** `within(q, k)`: at a node with distance `d` to the query, report it if `d ≤ k`, and visit only the children whose edge is between `d − k` and `d + k`. Everything else is skipped, with a proof.
  - **Suggestions:** rank the hits by distance, then by how common the word is (frequency), then alphabetically; return the top few.
- Get the edge cases right: duplicate words (merge, add up frequencies), `k = 0` (exact lookup), short and long words, a query far from everything, ties in the ranking, and distances that **aren't** metrics (a "swap two letters" distance that breaks the tree).
- Know what interviewers probe: why the pruning is safe, how much of the tree a search touches as `k` grows, BK-tree vs trie vs n-gram index vs SymSpell, how to rank, how to make the distance itself faster.
- Ready for: "Design a spell checker", "Implement 'did you mean?'", "Fuzzy search over product names", "What is a BK-tree?", "Why does a BK-tree need a metric?".

**Run:** `javac BKLab.java && java BKLab` on JDK 21 (about 20 s: a worked example, every word over {a, b, c} up to 4 letters searched exhaustively, 4 random worlds compared with brute force, then 9 planted bugs each re-run). The timed part uses the lab's classes: `javac BKLab.java BKTimed.java && java BKTimed` (about 20 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The BK-tree is Burkhard and Keller's structure as I know it; what I say about other products and libraries (SymSpell, Lucene, Elasticsearch) is from their public descriptions, not checked here.
- `BKLab` printed the same output on 6 runs (md5 `07edcbd6`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **The metric, exhaustively:** for all 120 words over {a, b, c} of length 1 to 4, all 1,728,000 ordered triples: Levenshtein never breaks identity, symmetry or the triangle inequality. The same triples for **OSA** (Levenshtein plus "swap two neighbouring letters" for 1) break the triangle inequality 252 times.
  - **Search, exhaustively:** 20 random insertion orders of those 120 words, every word as a query, `k` = 0 to 3: 9,600 searches with 439,200 expected answers, each compared with a brute-force scan. A tree built with OSA misses 329 answers on the same searches.
  - **4 seeded worlds** (2,573 English-like words; 946 words over {a, b, c}; 4,000 adds drawn from 1,000 words, so lots of duplicates; 800 words of 15 to 30 letters), 600 queries each (half are dictionary words with 1 to 4 random typos, half random), `k` = 0 to 3: every answer compared with a brute-force scan (missing, extra), every tree edge recomputed, the number of distinct words checked, and the top-5 suggestions at `k = 2` compared with a brute-force ranking.
  - **9 planted bugs** must each break the exhaustive search or a world check.
- **Checked by a separate program:** `java BKLab DIR` writes the English-like world for the correct code and for each planted bug; `xcheck.py` computes distances with a **bit-parallel** algorithm (Hyyrö's version of Myers' algorithm, which never builds a table; itself tested against a memoised recursion on 3,000 random pairs), rebuilds the dictionary from the adds, and recounts missing, extra, wrong edges, wrong size and wrong top-5 for every setting (section 7).
- **What I changed after a run:** in the first run the exhaustive part used words over {a, b} up to 6 letters; with only two letters OSA never broke the triangle inequality (0), so I switched to {a, b, c} up to 4 letters. The first run also took 40 s because the checks recomputed the brute-force distances for every planted bug; they are now computed once per world (the checks' own table, never planted). The exhaustive "wrong" counter was rewritten to count every extra and every missing answer exactly (the first version could net them against each other). The lab's own worlds and numbers were otherwise unchanged; `xcheck.py` agreed on its first run.

**What you'll be able to do after this:**
- Write Levenshtein, BK-tree insert and the pruned search from memory, and prove the pruning is safe.
- Say how many words a search touches as `k` grows, and when a BK-tree is the wrong tool.
- Design the ranking and the edge cases of "did you mean?".

---

## 1. Words you need today
> **In one line:** edit distance counts the typos between two words; a BK-tree files words by their distance to other words, so a search can skip whole branches.
>
> **Picture:** a city where every house is labelled with how far it is from the house it was built next to. If you're looking for houses within 1 km of you and you're 5 km from a house, its neighbours labelled "1 km" can't be anywhere near you, so you don't walk there.

| Word | Meaning |
|---|---|
| **Edit (typo)** | One insert, delete or substitution of a single letter |
| **Levenshtein distance** | The smallest number of edits that turn word a into word b |
| **Metric** | A distance with: d(a, b) = 0 only when a = b; d(a, b) = d(b, a); and the **triangle inequality** d(a, c) ≤ d(a, b) + d(b, c) |
| **Triangle inequality** | Going from a to c directly is never longer than going through b; it is what makes the pruning safe |
| **BK-tree** | A tree where each child hangs on an edge labelled with its distance to its parent; each node has at most one child per distance |
| **Edge** | The label on the link from a node to a child: their distance |
| **Pruning** | Skipping children that provably can't contain an answer |
| **Frequency** | How often a word is used (from a corpus or from search logs); used to rank suggestions |
| **OSA** | Optimal string alignment: Levenshtein plus "swap two neighbouring letters" for 1, but no substring edited twice; **not** a metric |
| **Dynamic programming (DP) table** | `t[i][j]` = distance between the first i letters of a and the first j letters of b, filled from smaller answers |

## 2. Requirements
> **In one line:** add words (with counts), find every word within k edits of a query, rank the best few, and never miss an answer.

**Functional:**
- `add(word, freq)`: a word seen again adds to its frequency; the tree holds each distinct word once.
- `within(q, k)`: **exactly** the words at distance ≤ k, none missing, none twice.
- `suggest(q, k, n)`: the n best hits by (distance, frequency high first, word).
- `k = 0` is an exact lookup.

**Non-functional:**
- A search computes far fewer distances than the dictionary size for small k (measured in section 10).
- Distance in O(|a|·|b|) time and O(|b|) memory.
- Deterministic and testable: no threads, seeded worlds, brute force as the oracle.

## 3. Entities and responsibilities
> **In one line:** a distance function, a node with children by edge, a tree, a hit record, and a brute-force checker.

| Class | Responsibility |
|---|---|
| `lev(a, b)` | Levenshtein with two rows (the code the tree uses) |
| `refLev(a, b)` | the checks' own full-table Levenshtein, written separately and never planted with a bug |
| `osa(a, b)` | the swap-aware distance, only to show why a BK-tree needs a metric |
| `Node` | `word`, `freq`, `kids` (`TreeMap<Integer, Node>`: edge → child) |
| `BKTree` | `root`, `size`, `add`, `within`, `suggest` |
| `Hit` | a record: word, distance, frequency |
| `World` / `runWorld` | seeded adds and queries; every answer compared with brute force |

## 4. The flow
> **In one line:** add: walk down by distance until the edge is free. Search: visit a node, report it if close, then follow only the edges in [d − k, d + k].

```text
add(w, freq)
  if the tree is empty: w becomes the root
  n = root
  loop:
    d = lev(w, n.word)
    if d == 0: n.freq += freq; return          (a duplicate)
    if n has no child on edge d: hang w there; return
    n = that child

within(q, k)
  stack = [root]
  while stack not empty:
    n = pop; d = lev(q, n.word)
    if d <= k: report (n.word, d)
    push every child whose edge e has d - k <= e <= d + k

suggest(q, k, n)
  sort within(q, k) by (distance, -freq, word); return the first n
```

**Why the pruning is safe:** a child c hangs on edge e = lev(n, c). Suppose c is an answer: lev(q, c) ≤ k. By the triangle inequality, e = lev(n, c) ≤ lev(n, q) + lev(q, c) ≤ d + k, and d = lev(q, n) ≤ lev(q, c) + lev(c, n) ≤ k + e, so e ≥ d − k. The same holds for every word in c's subtree, because each of them is at distance exactly e from n (that's how it got into c's subtree). So any subtree whose edge is outside [d − k, d + k] contains no answer.

## 5. APIs
```java
final class BKTree {
    void add(String word, long freq);              // a duplicate adds to the frequency
    List<Hit> within(String q, int k);             // every word at distance <= k, each once
    List<Hit> suggest(String q, int k, int n);     // best n by (distance, frequency desc, word)
}
record Hit(String word, int dist, long freq) {}
```
- **`within` returns distances**, so the caller can rank without recomputing them.
- **`k` is the caller's choice:** short words tolerate fewer typos (a common rule: k = 1 up to about 4 letters, 2 beyond), because at k = 2 "cat" is close to hundreds of words.
- **Normalise before both `add` and `within`** (lower case, trimmed, Unicode normalised); the tree compares exact characters.

## 6. The key design decisions
> **In one line:** a metric distance, one child per edge, prune by the triangle inequality, merge duplicates, rank by distance then frequency.

1. **The distance must be a metric.** The proof in section 4 uses only the triangle inequality. Levenshtein passed all 1,728,000 triples; OSA broke 252 (for example osa(ab, bca) = 3 but osa(ab, ba) + osa(ba, bca) = 1 + 1, because OSA may not edit the swapped pair again). A BK-tree built with OSA **missed 329 answers** in the exhaustive searches, silently. If you want transpositions, use the true Damerau–Levenshtein distance (which is a metric) or check candidates with OSA after a Levenshtein search with k + 1.
2. **Keep the boundaries inclusive.** `PRUNE_STRICT` (edges strictly inside (d − k, d + k)) missed 69,388 answers in the worlds; `PRUNE_LOWER_ONLY` (only edges from d up) missed 295,285. Both return a plausible-looking subset: nothing crashes.
3. **Don't stop at a match.** A matching node's subtree can hold more matches. `STOP_AT_MATCH` missed 316,915 answers.
4. **Get the distance right.** `NO_SUBSTITUTION` (a substitution costs 2: the insert/delete distance, which is still a metric) misses words one substitution away and files edges wrongly against the real distance (4,784 wrong edges); `ROW_INIT_ZERO` (the first row starts at 0 instead of j) makes the distance lopsided, so it isn't a metric: 438,824 extra answers.
5. **Merge duplicates.** `DUPLICATE_ADDED` (hang a duplicate on edge 0) stored 4,593 extra nodes and returned the same word several times (946,057 extra answers).
6. **Compute the distance to each node on the way down.** `EDGE_FROM_ROOT` (reuse the distance to the root at every level, a tempting "optimisation") put words on wrong edges (6,039) and the search then missed 52,055 answers.
7. **Rank on the full candidate list.** `TRUNCATE_BEFORE_SORT` (keep the first 5 found, then sort) and `RANK_IGNORES_FREQ` returned a wrong top-5 for 1,009 and 1,080 queries; every hit was correct, only the order was wrong.
8. **`TreeMap.subMap(d − k, d + k)`** finds the children in range directly; with a small array indexed by edge it works the same, since edges are at most the longest word's length.

## 7. The full program
```java
import java.io.*;
import java.util.*;

// A spell checker / fuzzy finder on a BK-tree (Burkhard-Keller tree). Every word is a node; a child hangs under its parent
// on an edge labelled with their Levenshtein distance. To find all words within distance k of a query, the triangle
// inequality says only children whose edge lies in [d - k, d + k] can hold an answer, so most of the tree is never visited.
public class BKLab {
    enum Bug { NONE, PRUNE_STRICT, PRUNE_LOWER_ONLY, NO_SUBSTITUTION, ROW_INIT_ZERO, DUPLICATE_ADDED, STOP_AT_MATCH,
               EDGE_FROM_ROOT, TRUNCATE_BEFORE_SORT, RANK_IGNORES_FREQ }
    static Bug bug = Bug.NONE;
    static long distCalls;                                          // distance computations made by the tree (not by the checks)

    // Levenshtein distance with two rows: prev = row i-1, cur = row i; O(|a|·|b|) time, O(|b|) space
    static int lev(String a, String b) {
        distCalls++;
        int n = a.length(), m = b.length();
        int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = bug == Bug.ROW_INIT_ZERO ? 0 : j;   // "" -> b[0..j) costs j inserts
        for (int i = 1; i <= n; i++) {
            cur[0] = i; char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : (bug == Bug.NO_SUBSTITUTION ? 2 : 1);
                cur[j] = Math.min(prev[j - 1] + cost, Math.min(prev[j] + 1, cur[j - 1] + 1));
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[m];
    }
    // optimal string alignment: Levenshtein plus swapping two adjacent letters for 1 (each substring edited once). NOT a metric.
    static int osa(String a, String b) {
        distCalls++;
        int n = a.length(), m = b.length(); int[][] d = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) d[i][0] = i;
        for (int j = 0; j <= m; j++) d[0][j] = j;
        for (int i = 1; i <= n; i++) for (int j = 1; j <= m; j++) {
            int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
            d[i][j] = Math.min(d[i - 1][j - 1] + cost, Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1));
            if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
        }
        return d[n][m];
    }
    // the checks' own distance: a full table, written separately, never planted with a bug
    static int refLev(String a, String b) {
        int[][] t = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) for (int j = 0; j <= b.length(); j++)
            t[i][j] = i == 0 ? j : j == 0 ? i : Math.min(t[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1), Math.min(t[i - 1][j], t[i][j - 1]) + 1);
        return t[a.length()][b.length()];
    }

    static final class Node { final String word; long freq; final TreeMap<Integer, Node> kids = new TreeMap<>(); Node(String w, long f) { word = w; freq = f; } }
    record Hit(String word, int dist, long freq) {}

    static final class BKTree {
        final boolean useOsa; Node root; int size; int merged;
        BKTree(boolean useOsa) { this.useOsa = useOsa; }
        int dist(String a, String b) { return useOsa ? osa(a, b) : lev(a, b); }
        void add(String w, long freq) {
            if (root == null) { root = new Node(w, freq); size++; return; }
            Node n = root; int d0 = bug == Bug.EDGE_FROM_ROOT ? dist(w, root.word) : -1;
            while (true) {
                int d = d0 >= 0 ? d0 : dist(w, n.word);
                if (d == 0 && (bug != Bug.DUPLICATE_ADDED) && (d0 < 0 || n == root)) { n.freq += freq; merged++; return; }   // a duplicate: add up the counts
                Node c = n.kids.get(d);
                if (c == null) { n.kids.put(d, new Node(w, freq)); size++; return; }
                n = c;
            }
        }
        List<Hit> within(String q, int k) {
            List<Hit> out = new ArrayList<>(); if (root == null) return out;
            ArrayDeque<Node> stack = new ArrayDeque<>(); stack.push(root);
            while (!stack.isEmpty()) {
                Node n = stack.pop(); int d = dist(q, n.word);
                if (d <= k) { out.add(new Hit(n.word, d, n.freq)); if (bug == Bug.STOP_AT_MATCH) continue; }
                int lo = d - k, hi = d + k;                           // triangle inequality: only edges in [d-k, d+k] can lead to answers
                if (bug == Bug.PRUNE_STRICT) { lo++; hi--; }
                if (bug == Bug.PRUNE_LOWER_ONLY) lo = d;
                if (lo > hi) continue;
                for (Node c : n.kids.subMap(lo, true, hi, true).values()) stack.push(c);
            }
            return out;
        }
        static final Comparator<Hit> RANK = Comparator.comparingInt(Hit::dist).thenComparing(Comparator.comparingLong(Hit::freq).reversed()).thenComparing(Hit::word);
        List<Hit> suggest(String q, int k, int n) {
            List<Hit> h = within(q, k);
            if (bug == Bug.TRUNCATE_BEFORE_SORT && h.size() > n) h = new ArrayList<>(h.subList(0, n));
            h.sort(bug == Bug.RANK_IGNORES_FREQ ? Comparator.comparingInt(Hit::dist).thenComparing(Hit::word) : RANK);
            return h.size() > n ? h.subList(0, n) : h;
        }
    }

    // ---------- worlds ----------
    static final String CONS = "bcdfghklmnprstvz", VOW = "aeiou";
    static String syllables(Random r) {
        StringBuilder sb = new StringBuilder(); int s = 1 + r.nextInt(4);
        for (int i = 0; i < s; i++) { sb.append(CONS.charAt(r.nextInt(CONS.length()))).append(VOW.charAt(r.nextInt(5))); if (r.nextInt(3) == 0) sb.append(CONS.charAt(r.nextInt(CONS.length()))); }
        return sb.toString();
    }
    static String randWord(Random r, String alpha, int lo, int hi) {
        int len = lo + r.nextInt(hi - lo + 1); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(alpha.charAt(r.nextInt(alpha.length())));
        return sb.toString();
    }
    static String typo(Random r, String w, String alpha, int edits) {      // random inserts, deletes, substitutions, swaps
        StringBuilder sb = new StringBuilder(w);
        for (int e = 0; e < edits; e++) {
            int op = r.nextInt(4), p = sb.length() == 0 ? 0 : r.nextInt(sb.length());
            char c = alpha.charAt(r.nextInt(alpha.length()));
            if (op == 0 || sb.length() < 2) sb.insert(r.nextInt(sb.length() + 1), c);
            else if (op == 1) sb.deleteCharAt(p);
            else if (op == 2) sb.setCharAt(p, c);
            else { int q = Math.min(p, sb.length() - 2); char t = sb.charAt(q); sb.setCharAt(q, sb.charAt(q + 1)); sb.setCharAt(q + 1, t); }
        }
        return sb.toString();
    }
    record World(String name, String desc, List<String> adds, List<Long> freqs, List<String> queries) {}
    static World world(int which) {
        Random r = new Random(10800 + which); List<String> adds = new ArrayList<>(), qs = new ArrayList<>(); List<Long> fs = new ArrayList<>();
        String alpha = "abcdefghijklmnopqrstuvwxyz";
        switch (which) {
            case 0 -> { for (int i = 0; i < 3000; i++) { adds.add(syllables(r)); fs.add(1L + (long) (1000 / (1 + r.nextInt(200)))); } }
            case 1 -> { alpha = "abc"; for (int i = 0; i < 2000; i++) { adds.add(randWord(r, alpha, 1, 8)); fs.add(1L + r.nextInt(50)); } }
            case 2 -> { List<String> pool = new ArrayList<>(); for (int i = 0; i < 1000; i++) pool.add(syllables(r));
                        for (int i = 0; i < 4000; i++) { adds.add(pool.get(r.nextInt(pool.size()))); fs.add(1L + r.nextInt(9)); } }
            default -> { alpha = "abcdef"; for (int i = 0; i < 800; i++) { adds.add(randWord(r, alpha, 15, 30)); fs.add(1L + r.nextInt(100)); } }
        }
        String qa = which == 1 ? "abc" : which == 3 ? "abcdef" : "abcdefghiklmnoprstuvz";
        for (int i = 0; i < 600; i++) {
            if (i % 2 == 0) qs.add(typo(r, adds.get(r.nextInt(adds.size())), qa, 1 + r.nextInt(which == 3 ? 4 : 2)));
            else qs.add(which == 1 ? randWord(r, "abc", 1, 8) : which == 3 ? randWord(r, "abcdef", 15, 30) : syllables(r));
        }
        String[] names = { "english", "abc", "dupes", "long" };
        String[] descs = { "3,000 adds of English-like words (3-12 letters)", "2,000 adds of random {a,b,c} words (1-8 letters)",
                           "4,000 adds drawn from 1,000 words", "800 adds of {a..f} words (15-30 letters)" };
        return new World(names[which], descs[which], adds, fs, qs);
    }
    static final class Counts { long missing, extra, edges, size, rank, queries; long[] calls = new long[4]; int distinct; int depth;
        boolean ok() { return missing + extra + edges + size + rank == 0; } }

    static final Map<World, int[][]> TRUTH = new IdentityHashMap<>();   // refLev(query, word) per world, computed once (never planted)
    static Counts runWorld(World w, PrintWriter dump) {
        BKTree t = new BKTree(false);
        Map<String, Long> truth = new TreeMap<>();
        for (int i = 0; i < w.adds().size(); i++) { t.add(w.adds().get(i), w.freqs().get(i)); truth.merge(w.adds().get(i), w.freqs().get(i), Long::sum); }
        Counts c = new Counts(); c.distinct = truth.size(); c.depth = depth(t.root);
        if (t.size != truth.size()) c.size += Math.abs(t.size - truth.size());
        ArrayDeque<Node> st = new ArrayDeque<>(); if (t.root != null) st.push(t.root);
        while (!st.isEmpty()) { Node n = st.pop(); for (var e : n.kids.entrySet()) { if (refLev(n.word, e.getValue().word) != e.getKey()) c.edges++; st.push(e.getValue());
            if (dump != null) dump.println("E " + n.word + " " + e.getValue().word + " " + e.getKey()); } }
        if (dump != null) for (int i = 0; i < w.adds().size(); i++) dump.println("A " + w.adds().get(i) + " " + w.freqs().get(i));
        List<String> words = new ArrayList<>(truth.keySet());
        int[][] all = TRUTH.computeIfAbsent(w, x -> { int[][] m = new int[x.queries().size()][];
            for (int qi = 0; qi < m.length; qi++) { m[qi] = new int[words.size()]; for (int i = 0; i < words.size(); i++) m[qi][i] = refLev(x.queries().get(qi), words.get(i)); } return m; });
        for (int qi = 0; qi < w.queries().size(); qi++) {
            String q = w.queries().get(qi); int[] dq = all[qi];
            for (int k = 0; k <= 3; k++) {
                long before = distCalls; List<Hit> got = t.within(q, k); c.calls[k] += distCalls - before; c.queries += k == 0 ? 1 : 0;
                Map<String, Integer> seen = new HashMap<>(); for (Hit h : got) seen.merge(h.word(), 1, Integer::sum);
                Set<String> want = new TreeSet<>(); for (int i = 0; i < words.size(); i++) if (dq[i] <= k) want.add(words.get(i));
                for (String s : want) if (!seen.containsKey(s)) c.missing++;
                for (var e : seen.entrySet()) c.extra += want.contains(e.getKey()) ? e.getValue() - 1 : e.getValue();
                if (dump != null) { List<String> g = new ArrayList<>(); for (Hit h : got) g.add(h.word()); Collections.sort(g); dump.println("Q " + q + " " + k + " " + String.join(",", g)); }
            }
            List<Hit> best = new ArrayList<>(); for (int i = 0; i < words.size(); i++) if (dq[i] <= 2) best.add(new Hit(words.get(i), dq[i], truth.get(words.get(i))));
            best.sort(BKTree.RANK); if (best.size() > 5) best = best.subList(0, 5);
            List<Hit> s = t.suggest(q, 2, 5);
            List<String> a = new ArrayList<>(), b = new ArrayList<>(); for (Hit h : s) a.add(h.word()); for (Hit h : best) b.add(h.word());
            if (!a.equals(b)) c.rank++;
            if (dump != null) dump.println("S " + q + " " + String.join(",", a));
        }
        if (dump != null) dump.println("C " + c.missing + " " + c.extra + " " + c.edges + " " + c.size + " " + c.rank);
        return c;
    }
    static int depth(Node n) { if (n == null) return 0; int m = 0; for (Node c : n.kids.values()) m = Math.max(m, depth(c)); return m + 1; }

    // ---------- exhaustive: every word over {a,b,c} of length 1-4 ----------
    static List<String> allABC() { List<String> w = new ArrayList<>(); int p = 1; for (int len = 1; len <= 4; len++) { p *= 3; for (int m = 0; m < p; m++) {
        StringBuilder sb = new StringBuilder(); for (int i = 0, x = m; i < len; i++, x /= 3) sb.insert(0, (char) ('a' + x % 3)); w.add(sb.toString()); } } return w; }
    static long exhaustive(boolean useOsa, boolean print) {           // 20 insertion orders x 126 queries x k 0-3 vs brute force
        List<String> w = allABC(); int n = w.size(); int[][] D = new int[n][n];
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) D[i][j] = useOsa ? osa(w.get(i), w.get(j)) : refLev(w.get(i), w.get(j));
        Random r = new Random(108); long bad = 0, answers = 0;
        for (int o = 0; o < 20; o++) {
            List<String> order = new ArrayList<>(w); Collections.shuffle(order, r);
            BKTree t = new BKTree(useOsa); for (String s : order) t.add(s, 1);
            for (int qi = 0; qi < n; qi++) for (int k = 0; k <= 3; k++) {
                Set<String> got = new HashSet<>();
                for (Hit h : t.within(w.get(qi), k)) if (D[qi][w.indexOf(h.word())] > k || !got.add(h.word())) bad++;   // extra: too far, or twice
                for (int j = 0; j < n; j++) if (D[qi][j] <= k) { answers++; if (!got.contains(w.get(j))) bad++; }       // missing
            }
        }
        if (print) System.out.printf("   %d words, 20 insertion orders x %d queries x k 0-3 = %,d searches, %,d expected answers: wrong %,d%n", n, n, 20 * n * 4, answers, bad);
        return bad;
    }
    static void metric() {
        List<String> w = allABC(); int n = w.size(); int[][] L = new int[n][n], O = new int[n][n];
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) { L[i][j] = refLev(w.get(i), w.get(j)); O[i][j] = osa(w.get(i), w.get(j)); }
        long id = 0, sym = 0, triL = 0, triO = 0; String ex = null;
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
            if ((L[i][j] == 0) != (i == j)) id++; if (L[i][j] != L[j][i]) sym++;
            for (int k = 0; k < n; k++) { if (L[i][k] > L[i][j] + L[j][k]) triL++;
                if (O[i][k] > O[i][j] + O[j][k]) { triO++; if (ex == null) ex = String.format("osa(%s,%s) = %d > osa(%s,%s) + osa(%s,%s) = %d + %d", w.get(i), w.get(k), O[i][k], w.get(i), w.get(j), w.get(j), w.get(k), O[i][j], O[j][k]); } }
        }
        System.out.printf("   Levenshtein over %,d ordered triples: identity broken %d, symmetry broken %d, triangle broken %d%n", (long) n * n * n, id, sym, triL);
        System.out.printf("   OSA (adjacent swap = 1) over the same triples: triangle broken %,d, e.g. %s%n", triO, ex);
    }

    public static void main(String[] args) throws IOException {
        String dumpDir = args.length > 0 ? args[0] : null;
        System.out.println("1. Demo: 8 words, inserted in this order: book books cake boo boon cook cape cart");
        BKTree t = new BKTree(false); for (String s : "book books cake boo boon cook cape cart".split(" ")) t.add(s, 1);
        printTree(t.root, 0, "   ");
        String q = "bool"; int k = 1;
        System.out.println("   within(\"bool\", 1), step by step:");
        ArrayDeque<Node> st = new ArrayDeque<>(); st.push(t.root);
        while (!st.isEmpty()) { Node n = st.pop(); int d = lev(q, n.word);
            List<Integer> go = new ArrayList<>(n.kids.subMap(d - k, true, d + k, true).keySet()), skip = new ArrayList<>(n.kids.keySet()); skip.removeAll(go);
            System.out.printf("     visit %-5s d=%d %s; edges kept %s, edges pruned %s%n", n.word, d, d <= k ? "MATCH" : "     ", go, skip);
            for (Node c : n.kids.subMap(d - k, true, d + k, true).values()) st.push(c); }
        List<String> r1 = new ArrayList<>(); for (Hit h : t.within(q, 1)) r1.add(h.word() + "(" + h.dist() + ")"); Collections.sort(r1);
        System.out.println("   result " + r1 + "; brute force agrees: " + check8(t, q, 1));
        BKTree f = new BKTree(false); String[] ws = "the then than that this they them thin tho he".split(" "); long[] fr = { 900, 300, 200, 500, 400, 350, 250, 20, 5, 600 };
        for (int i = 0; i < ws.length; i++) f.add(ws[i], fr[i]); f.add("the", 100);
        List<String> s1 = new ArrayList<>(); for (Hit h : f.suggest("thn", 2, 5)) s1.add(h.word() + " d" + h.dist() + " f" + h.freq());
        System.out.println("   suggest(\"thn\", k 2, top 5) by (distance, frequency high first, word): " + s1 + "; \"the\" added twice -> 1 node, freq " + f.root.freq);
        System.out.println("2. Exhaustive: every word over {a,b,c} of length 1 to 4");
        metric();
        exhaustive(false, true);
        long bo = exhaustive(true, false);
        System.out.printf("   the same searches on a BK-tree built with OSA distance (not a metric), against brute-force OSA: answers missed %,d%n", bo);
        System.out.println("3. Random worlds (600 queries each: half typos of dictionary words, half random; k = 0..3; top-5 suggestions at k 2)");
        boolean all = true; World[] W = new World[4]; for (int i = 0; i < 4; i++) W[i] = world(i);
        PrintWriter dw = dumpDir == null ? null : new PrintWriter(new FileWriter(dumpDir + "/NONE.txt"));
        for (int i = 0; i < 4; i++) {
            Counts c = runWorld(W[i], i == 0 ? dw : null); all &= c.ok();
            double dict = c.distinct;
            System.out.printf("   %-8s %s: %,d distinct, depth %d; distance calls per query k0 %.1f%% k1 %.1f%% k2 %.1f%% k3 %.1f%% of the words%n", W[i].name(), W[i].desc(), c.distinct, c.depth,
                100.0 * c.calls[0] / c.queries / dict, 100.0 * c.calls[1] / c.queries / dict, 100.0 * c.calls[2] / c.queries / dict, 100.0 * c.calls[3] / c.queries / dict);
            System.out.printf("            missing %d, extra %d, edges wrong %d, size wrong %d, top-5 wrong %d%n", c.missing, c.extra, c.edges, c.size, c.rank);
        }
        if (dw != null) dw.close();
        System.out.println("   checks: " + (all ? "all pass" : "FAIL"));
        System.out.println("4. Planted bugs (each must break the exhaustive search or a world check):");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; bug = b;
            long ex = exhaustive(false, false); long[] s = new long[5]; int fail = 0;
            for (int i = 0; i < 4; i++) {
                PrintWriter pw = dumpDir != null && i == 0 ? new PrintWriter(new FileWriter(dumpDir + "/" + b + ".txt")) : null;
                Counts c = runWorld(W[i], pw); if (pw != null) pw.close();
                s[0] += c.missing; s[1] += c.extra; s[2] += c.edges; s[3] += c.size; s[4] += c.rank; if (!c.ok()) fail++;
            }
            boolean got = ex > 0 || fail > 0; caught += got ? 1 : 0;
            System.out.printf("   %-21s exhaustive wrong %,7d; worlds failing %d of 4 (missing %,d, extra %,d, edges %,d, size %,d, top-5 %,d)%s%n", b, ex, fail, s[0], s[1], s[2], s[3], s[4], got ? "" : "  NOT CAUGHT");
        }
        bug = Bug.NONE;
        System.out.println("   " + caught + "/" + (Bug.values().length - 1) + " planted bugs caught");
    }
    static boolean check8(BKTree t, String q, int k) {
        Set<String> a = new TreeSet<>(), b = new TreeSet<>(); for (Hit h : t.within(q, k)) a.add(h.word());
        for (String s : "book books cake boo boon cook cape cart".split(" ")) if (refLev(q, s) <= k) b.add(s); return a.equals(b);
    }
    static void printTree(Node n, int edge, String ind) {
        System.out.println(ind + (edge == 0 ? "" : "-" + edge + "- ") + n.word);
        for (var e : n.kids.entrySet()) printTree(e.getValue(), e.getKey(), ind + "    ");
    }
}
```

Real output (JDK 21):

```text
1. Demo: 8 words, inserted in this order: book books cake boo boon cook cape cart
   book
       -1- books
           -2- boo
               -1- boon
               -2- cook
       -4- cake
           -1- cape
           -2- cart
   within("bool", 1), step by step:
     visit book  d=1 MATCH; edges kept [1], edges pruned [4]
     visit books d=2      ; edges kept [2], edges pruned []
     visit boo   d=1 MATCH; edges kept [1, 2], edges pruned []
     visit cook  d=2      ; edges kept [], edges pruned []
     visit boon  d=1 MATCH; edges kept [], edges pruned []
   result [boo(1), book(1), boon(1)]; brute force agrees: true
   suggest("thn", k 2, top 5) by (distance, frequency high first, word): [the d1 f1000, then d1 f300, than d1 f200, thin d1 f20, tho d1 f5]; "the" added twice -> 1 node, freq 1000
2. Exhaustive: every word over {a,b,c} of length 1 to 4
   Levenshtein over 1,728,000 ordered triples: identity broken 0, symmetry broken 0, triangle broken 0
   OSA (adjacent swap = 1) over the same triples: triangle broken 252, e.g. osa(ab,bca) = 3 > osa(ab,ba) + osa(ba,bca) = 1 + 1
   120 words, 20 insertion orders x 120 queries x k 0-3 = 9,600 searches, 439,200 expected answers: wrong 0
   the same searches on a BK-tree built with OSA distance (not a metric), against brute-force OSA: answers missed 329
3. Random worlds (600 queries each: half typos of dictionary words, half random; k = 0..3; top-5 suggestions at k 2)
   english  3,000 adds of English-like words (3-12 letters): 2,573 distinct, depth 17; distance calls per query k0 0.3% k1 9.1% k2 33.0% k3 54.1% of the words
            missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 0
   abc      2,000 adds of random {a,b,c} words (1-8 letters): 946 distinct, depth 9; distance calls per query k0 0.5% k1 13.0% k2 45.9% k3 74.7% of the words
            missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 0
   dupes    4,000 adds drawn from 1,000 words: 888 distinct, depth 17; distance calls per query k0 0.7% k1 13.1% k2 37.8% k3 58.4% of the words
            missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 0
   long     800 adds of {a..f} words (15-30 letters): 800 distinct, depth 6; distance calls per query k0 0.5% k1 5.2% k2 18.8% k3 37.8% of the words
            missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 0
   checks: all pass
4. Planted bugs (each must break the exhaustive search or a world check):
   PRUNE_STRICT          exhaustive wrong  94,431; worlds failing 4 of 4 (missing 69,388, extra 0, edges 0, size 0, top-5 400)
   PRUNE_LOWER_ONLY      exhaustive wrong 327,386; worlds failing 4 of 4 (missing 295,285, extra 0, edges 0, size 0, top-5 1,329)
   NO_SUBSTITUTION       exhaustive wrong 214,320; worlds failing 4 of 4 (missing 226,158, extra 0, edges 4,784, size 0, top-5 1,111)
   ROW_INIT_ZERO         exhaustive wrong 132,960; worlds failing 4 of 4 (missing 3,484, extra 438,824, edges 2,187, size 6, top-5 1,103)
   DUPLICATE_ADDED       exhaustive wrong       0; worlds failing 3 of 4 (missing 0, extra 946,057, edges 0, size 4,593, top-5 1,106)
   STOP_AT_MATCH         exhaustive wrong 400,139; worlds failing 3 of 4 (missing 316,915, extra 0, edges 0, size 0, top-5 954)
   EDGE_FROM_ROOT        exhaustive wrong  46,578; worlds failing 4 of 4 (missing 52,055, extra 841,091, edges 6,039, size 4,551, top-5 1,327)
   TRUNCATE_BEFORE_SORT  exhaustive wrong       0; worlds failing 3 of 4 (missing 0, extra 0, edges 0, size 0, top-5 1,009)
   RANK_IGNORES_FREQ     exhaustive wrong       0; worlds failing 3 of 4 (missing 0, extra 0, edges 0, size 0, top-5 1,080)
   9/9 planted bugs caught
```

**The Python re-check** (`xcheck.py`): `java BKLab DIR` writes one file per bug setting for the English-like world with every add (`A word freq`), every edge (`E parent child edge`), every search result (`Q query k words`), every top-5 (`S query words`) and the lab's counts (`C`); Python recomputes everything with its own distance:

```python
# Independent check of BKLab's dumps (java BKLab DIR): one file per bug setting for the "english" world, with every add
# (A word freq), every tree edge (E parent child edge), every search result (Q query k words), every top-5 (S query words)
# and the lab's own counts (C missing extra edges size top5). Distances here use Hyyro's bit-parallel algorithm (Myers 1999),
# not a table, and the dictionary, the brute-force answers and the ranking are rebuilt from the adds.
import sys, os, random
d = sys.argv[1]
bugs = ['NONE', 'PRUNE_STRICT', 'PRUNE_LOWER_ONLY', 'NO_SUBSTITUTION', 'ROW_INIT_ZERO', 'DUPLICATE_ADDED', 'STOP_AT_MATCH', 'EDGE_FROM_ROOT', 'TRUNCATE_BEFORE_SORT', 'RANK_IGNORES_FREQ']
def lev(a, b):                                  # bit-parallel: one machine word (here a Python int) per column of the table
    if not a: return len(b)
    m = len(a); peq = {}; mask = (1 << m) - 1; hb = 1 << (m - 1)
    for i, c in enumerate(a): peq[c] = peq.get(c, 0) | 1 << i
    pv, mv, score = mask, 0, m
    for c in b:
        eq = peq.get(c, 0); xv = eq | mv; xh = (((eq & pv) + pv) ^ pv) | eq
        ph = mv | ~(xh | pv); mh = pv & xh
        if ph & hb: score += 1
        elif mh & hb: score -= 1
        ph = (ph << 1) | 1; mh <<= 1
        pv = (mh | ~(xv | ph)) & mask; mv = ph & xv & mask
    return score
def slow(a, b):                                 # plain recursion with memo, only to test lev itself
    from functools import lru_cache
    @lru_cache(None)
    def f(i, j):
        if i == 0 or j == 0: return i + j
        return min(f(i - 1, j - 1) + (a[i - 1] != b[j - 1]), f(i - 1, j) + 1, f(i, j - 1) + 1)
    return f(len(a), len(b))
R = random.Random(108); bad = 0
for _ in range(3000):
    a = ''.join(R.choice('abcd') for _ in range(R.randint(0, 12))); b = ''.join(R.choice('abcd') for _ in range(R.randint(0, 12))); bad += lev(a, b) != slow(a, b)
print(f'self-test: bit-parallel vs memo recursion on 3,000 random pairs: {bad} differ')
cache = {}
def D(a, b):
    k = (a, b)
    if k not in cache: cache[k] = lev(a, b)
    return cache[k]
for b in bugs:
    L = [l.split(' ') for l in open(os.path.join(d, b + '.txt')).read().split('\n') if l]
    freq = {}
    for t in L:
        if t[0] == 'A': freq[t[1]] = freq.get(t[1], 0) + int(t[2])
    words = sorted(freq); edges = [t for t in L if t[0] == 'E']
    ew = sum(D(p, c) != int(e) for _, p, c, e in edges)
    size = abs(len(edges) + 1 - len(words))
    miss = extra = rank = nq = 0
    for t in L:
        if t[0] == 'Q':
            q, k = t[1], int(t[2]); got = t[3].split(',') if len(t) > 3 and t[3] else []
            want = {w for w in words if D(q, w) <= k}
            miss += len(want - set(got)); extra += len(got) - len(set(got) & want); nq += 1
        elif t[0] == 'S':
            q = t[1]; got = t[2].split(',') if len(t) > 2 and t[2] else []
            best = sorted((D(q, w), -freq[w], w) for w in words if D(q, w) <= 2)[:5]
            rank += [w for _, _, w in best] != got
    lab = [int(x) for x in next(t for t in L if t[0] == 'C')[1:]]
    mine = [miss, extra, ew, size, rank]
    tag = 'correct' if b == 'NONE' else ('-> flagged' if any(mine) else '-> NOT flagged')
    print(f'{b:21s} {len(words):,} words, {len(edges):,} edges, {nq:,} searches: missing {miss:,}, extra {extra:,}, edges wrong {ew:,}, size wrong {size:,}, top-5 wrong {rank:,}; equal to the lab: {mine == lab} {tag}')
print(f'distinct (query, word) distances computed here: {len(cache):,}')
```

```text
self-test: bit-parallel vs memo recursion on 3,000 random pairs: 0 differ
NONE                  2,573 words, 2,572 edges, 2,400 searches: missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 0; equal to the lab: True correct
PRUNE_STRICT          2,573 words, 2,572 edges, 2,400 searches: missing 8,877, extra 0, edges wrong 0, size wrong 0, top-5 wrong 127; equal to the lab: True -> flagged
PRUNE_LOWER_ONLY      2,573 words, 2,572 edges, 2,400 searches: missing 94,583, extra 0, edges wrong 0, size wrong 0, top-5 wrong 343; equal to the lab: True -> flagged
NO_SUBSTITUTION       2,573 words, 2,572 edges, 2,400 searches: missing 87,546, extra 0, edges wrong 2,533, size wrong 0, top-5 wrong 283; equal to the lab: True -> flagged
ROW_INIT_ZERO         2,573 words, 2,572 edges, 2,400 searches: missing 0, extra 165,354, edges wrong 823, size wrong 0, top-5 wrong 287; equal to the lab: True -> flagged
DUPLICATE_ADDED       2,573 words, 2,999 edges, 2,400 searches: missing 0, extra 133,330, edges wrong 0, size wrong 427, top-5 wrong 196; equal to the lab: True -> flagged
STOP_AT_MATCH         2,573 words, 2,572 edges, 2,400 searches: missing 101,390, extra 0, edges wrong 0, size wrong 0, top-5 wrong 227; equal to the lab: True -> flagged
EDGE_FROM_ROOT        2,573 words, 2,996 edges, 2,400 searches: missing 2,754, extra 125,118, edges wrong 1,781, size wrong 424, top-5 wrong 309; equal to the lab: True -> flagged
TRUNCATE_BEFORE_SORT  2,573 words, 2,572 edges, 2,400 searches: missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 228; equal to the lab: True -> flagged
RANK_IGNORES_FREQ     2,573 words, 2,572 edges, 2,400 searches: missing 0, extra 0, edges wrong 0, size wrong 0, top-5 wrong 260; equal to the lab: True -> flagged
distinct (query, word) distances computed here: 1,475,855
```

- The bit-parallel distance agreed with a memoised recursion on all 3,000 random pairs, and Python's counts equal the lab's counts for the correct code and all 9 planted bugs (for this world only; the lab's lines above add up all 4 worlds).

## 8. How the built-in pieces work inside
> **In one line:** a `TreeMap` per node finds the children in an edge range, two `int[]` rows hold the DP table, an `ArrayDeque` is the search stack, and a `Comparator` chain ranks.

- **`TreeMap<Integer, Node>`** is a red-black tree; `subMap(lo, true, hi, true)` returns a **view** (no copy) of the keys in [lo, hi]; iterating it costs O(log c + r) for c children and r in range. Edges are small integers (at most the longest word's length), so an `ArrayList` or a `Node[]` indexed by edge is a valid, faster choice; the `TreeMap` makes the range explicit.
- **`subMap` throws `IllegalArgumentException` when lo > hi**, which is why the code checks `lo > hi` first (it can only happen with the planted `PRUNE_STRICT` at k = 0, but real code paths have a way of finding such cases).
- **Two rows instead of a table:** row i of the DP only needs row i − 1, so the code keeps `prev` and `cur` and swaps the references: O(|b|) memory instead of O(|a|·|b|). Swapping the arrays (not copying) is O(1).
- **`ArrayDeque` as a stack:** `push`/`pop` at the head, O(1), no synchronisation (unlike the old `Stack` class, which extends `Vector`).
- **`Comparator.comparingInt(Hit::dist).thenComparing(comparingLong(Hit::freq).reversed()).thenComparing(Hit::word)`:** each `thenComparing` is consulted only on a tie; `reversed()` applies only to the frequency part. `List.sort` is TimSort (backend Day 100): O(h log h) for h hits.
- **`String.charAt`** on a Latin-1 compact string reads one byte; Levenshtein over `char`s treats a character outside the Basic Multilingual Plane (an emoji) as two letters. Normalise and compare code points if that matters.

## 9. Dry run: the demo
> **In one line:** 8 words, then "bool" with k = 1.

1. **Building:** "book" is the root. "books": lev(books, book) = 1, so it hangs on edge 1. "cake": lev = 4 from book, edge 4. "boo": 1 from book, edge 1 is taken by "books", so go there: lev(boo, books) = 2, hang on edge 2. "boon": 1 from book → books: 2 → boo: 1, hang there. "cook": 1 → books: 2 → boo: lev(cook, boo) = 2, edge 2 under boo. "cape" and "cart" go under cake on edges 1 and 2.
2. **Searching "bool", k = 1:** at book, d = 1, a match; keep edges in [0, 2]: edge 1 (books); edge 4 (cake and its whole subtree) is pruned without computing a single distance in it.
3. At books, d = 2: no match; keep edges [1, 3]: edge 2 (boo). At boo, d = 1: a match; edges [0, 2]: both boon (1) and cook (2). cook: d = 2, no. boon: d = 1, a match.
4. **Result:** boo, book, boon, with 5 distance computations instead of 8. Brute force agrees.
5. **Suggestions for "thn":** the, then, than, thin, tho all at distance 1, ordered by frequency (the 1,000 after its two adds of 900 and 100, then 300, …); "he" is at distance 2 and doesn't make the top 5.

**The random worlds:** all four pass. The share of the dictionary a search touches grows fast with k: in the English-like world 0.3% at k = 0, 9.1% at k = 1, 33.0% at k = 2 and 54.1% at k = 3. Over {a, b, c} (where every word is close to every other) k = 3 touches 74.7%.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Timings for BKLab's tree (times change on every run). Run: javac BKLab.java BKTimed.java && java BKTimed
public class BKTimed {
    static long sink;
    public static void main(String[] args) {
        Random r = new Random(1);
        List<String> words = new ArrayList<>(); Set<String> seen = new HashSet<>();
        while (words.size() < 100_000) { String w = BKLab.syllables(r); if (seen.add(w)) words.add(w); }
        String[] a = new String[1000], b = new String[1000];
        for (int i = 0; i < 1000; i++) { a[i] = BKLab.randWord(r, "abcdefghij", 8, 8); b[i] = BKLab.randWord(r, "abcdefghij", 8, 8); }
        for (int rep = 0; rep < 3; rep++) { long t0 = System.nanoTime(); for (int x = 0; x < 2000; x++) for (int i = 0; i < 1000; i++) sink += BKLab.lev(a[i], b[i]);
            if (rep == 2) System.out.printf("Levenshtein of two 8-letter words: %.0f ns%n", (System.nanoTime() - t0) / 2e6); }
        BKLab.BKTree t = null;
        for (int rep = 0; rep < 3; rep++) { long t0 = System.nanoTime(); t = new BKLab.BKTree(false); for (String w : words) t.add(w, 1);
            if (rep == 2) System.out.printf("build a tree of 100,000 distinct words: %.0f ms (depth %d)%n", (System.nanoTime() - t0) / 1e6, BKLab.depth(t.root)); }
        String[] qs = new String[500]; for (int i = 0; i < 500; i++) qs[i] = BKLab.typo(r, words.get(r.nextInt(words.size())), "abcdefghiklmnoprstuvz", 1 + r.nextInt(2));
        for (int k = 1; k <= 2; k++) {
            double us = 0; long calls = 0;
            for (int rep = 0; rep < 3; rep++) { long c0 = BKLab.distCalls, t0 = System.nanoTime(); for (String q : qs) sink += t.within(q, k).size();
                us = (System.nanoTime() - t0) / 1e3 / qs.length; calls = (BKLab.distCalls - c0) / qs.length; }
            System.out.printf("search k=%d: %.0f us per query, %,d distance calls (%.1f%% of the words)%n", k, us, calls, 100.0 * calls / words.size());
        }
        double scan = 0;
        for (int rep = 0; rep < 3; rep++) { long t0 = System.nanoTime(); for (int i = 0; i < 100; i++) { int c = 0; for (String w : words) if (BKLab.lev(qs[i], w) <= 1) c++; sink += c; }
            scan = (System.nanoTime() - t0) / 1e3 / 100; }
        System.out.printf("linear scan (Levenshtein against every word): %.0f us per query%n", scan);
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
Levenshtein of two 8-letter words: 125 ns
build a tree of 100,000 distinct words: 242 ms (depth 20)
search k=1: 1119 us per query, 3,697 distance calls (3.7% of the words)
search k=2: 7710 us per query, 27,905 distance calls (27.9% of the words)
linear scan (Levenshtein against every word): 19938 us per query
(sink true)
```

- **One Levenshtein of two 8-letter words** costs 124–143 ns: 64 table cells, a few nanoseconds each.
- **Building a tree of 100,000 distinct words** took 211–264 ms; the tree was 20 levels deep.
- **A search with k = 1** took 1,098–1,148 µs and computed 3,697 distances (3.7% of the words); **k = 2** took 7,705–7,991 µs and 27,905 distances (27.9%). **A linear scan** took 19,214–20,691 µs. So the tree was 17 to 19 times faster than the scan at k = 1 and only 2.4 to 2.6 times at k = 2 (each run's scan time divided by its search time): BK-trees shine for small k on big dictionaries.
- **Memory:** a node is the word, a frequency and a `TreeMap` (a map object plus an entry per child): roughly 100 to 150 bytes per word by my count of the object layouts (not measured).
- **Making it faster:** cut each distance off early once a whole row exceeds k (the "bounded" distance, practice C2), use a bit-parallel distance (the one `xcheck.py` uses), or switch structures: SymSpell-style indexes precompute deletions of every dictionary word so a lookup is a few hash probes, at the cost of much more memory (as I know them).

## 11. Extensibility: likely follow-ups
1. **Transpositions ("teh" → "the")**: use true Damerau–Levenshtein (a metric), or search with Levenshtein at k + 1 and filter with OSA.
2. **Keyboard-aware costs:** substituting neighbouring keys costs less. Weighted edit distance is still a metric if the weights are symmetric and obey the triangle inequality; check that before using it in the tree.
3. **Deletes:** mark nodes as deleted (a tombstone) and skip them in results; rebuild the tree when too many are dead, because removing a node would orphan its subtree.
4. **Phrases and multi-word queries:** check each word, then rank whole phrases with a language model or co-occurrence counts.
5. **Huge dictionaries / many queries:** shard by length (words whose lengths differ by more than k can't match), cache popular queries, or use an n-gram index for candidates.
6. **Personal words:** a per-user tree for names and jargon, searched together with the shared one, results merged by the same ranking.

## 12. Common mistakes
1. **Using a distance that isn't a metric** (OSA, a lopsided table): misses answers silently.
2. **Exclusive or one-sided pruning bounds** (`PRUNE_STRICT`, `PRUNE_LOWER_ONLY`).
3. **Stopping at the first match** (`STOP_AT_MATCH`).
4. **Wrong DP initialisation** (`ROW_INIT_ZERO`) or wrong substitution cost (`NO_SUBSTITUTION`).
5. **Storing duplicates as separate nodes** (`DUPLICATE_ADDED`).
6. **Reusing the distance to the root** while inserting (`EDGE_FROM_ROOT`).
7. **Truncating before sorting** (`TRUNCATE_BEFORE_SORT`) or ignoring frequency (`RANK_IGNORES_FREQ`).
8. **Using one k for every word length:** k = 2 on a 3-letter word matches almost anything.
9. **Not normalising case and Unicode** before add and search.
10. **Testing only that results are close enough:** half of the planted bugs returned only correct words; they were wrong because answers were missing.

## 13. Every-corner checklist
- [ ] Empty tree; a single word; k = 0 (exact match and no match).
- [ ] A duplicate word: one node, frequencies added.
- [ ] A query equal to the root; a query farther than k from everything.
- [ ] Words of very different lengths (the distance is at least the length difference).
- [ ] Edges at exactly d − k and d + k (inclusive).
- [ ] A match whose subtree holds more matches.
- [ ] Ties in the ranking: same distance and frequency (alphabetical).
- [ ] A swap-aware distance (not a metric) rejected or handled.
- [ ] Final check: same answers as a brute-force scan, every edge equal to the real distance, one node per distinct word.

## 14. Interview questions with answers
1. **What is a BK-tree?** A tree for a metric space: each child hangs under its parent on an edge equal to their distance; at most one child per distance.
2. **Why can a search skip children?** By the triangle inequality, an answer below a child on edge e must have |e − d| ≤ k, where d is the query's distance to the parent; other edges can be skipped with their whole subtrees.
3. **How fast is a search?** It depends on k and the data: in the measurements, about 4% of 100,000 words at k = 1 and 28% at k = 2. Worst case it visits everything.
4. **How do you compute edit distance in O(m) memory?** Keep two rows of the DP table and swap them.
5. **Why not OSA in a BK-tree?** It breaks the triangle inequality (252 of 1,728,000 triples over {a, b, c}), so the pruning can skip real answers (329 missed here).
6. **How do you rank suggestions?** Distance first, then word frequency (or a probability from a language model), then a stable tie-break.
7. **BK-tree vs trie vs SymSpell?** Trie with a DP row per node: good for prefixes and small k, shares work across words with common prefixes. SymSpell: precomputed deletes, very fast lookups, a lot of memory. BK-tree: simple, works for any metric (not only strings), good for small k.
8. **How do you delete a word?** Tombstone it; rebuild periodically.
9. **How would you test it?** Exhaustively over a small alphabet against brute force, random worlds with typos and duplicates, every edge recomputed, and the ranking against a brute-force sort.

## 15. Scenario-based questions
1. **"Some obvious suggestions never show up."** Check the pruning bounds (inclusive?), whether the search stops at a match, and whether the distance is a metric (a custom weighting may not be).
2. **"'teh' doesn't suggest 'the'."** Levenshtein counts a swap as 2; use Damerau–Levenshtein or search at k + 1 and filter.
3. **"The same suggestion appears twice."** Duplicates were inserted as nodes; merge on d = 0.
4. **"Searches got 10× slower after we raised k to 3."** At k = 3 a search touches over half of the tree (54.1% in the lab); keep k small, scale it by word length, or use a different index.
5. **"The suggestion list puts a rare word first."** The ranking ignores frequency, or truncates before sorting.
6. **"Results differ between two servers with the same dictionary."** The tree shape depends on insertion order, but the **answers** must not; if they differ, one server has a bug (or a different normalisation).

## 16. Quick revision
- Levenshtein: inserts, deletes, substitutions; two DP rows.
- BK-tree: child on edge = distance to parent; one child per distance.
- Search: report if d ≤ k; follow edges in [d − k, d + k], inclusive.
- Needs a metric: OSA broke 252 triangles and missed 329 answers.
- Duplicates merge; rank by (distance, frequency desc, word) on the full list.
- Costs: lev 124–143 ns (8 letters); 100,000 words: k = 1 1,098–1,148 µs (3.7% touched), k = 2 7,705–7,991 µs (27.9%), scan 19,214–20,691 µs.
