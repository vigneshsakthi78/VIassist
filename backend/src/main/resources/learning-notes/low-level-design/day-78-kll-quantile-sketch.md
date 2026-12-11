# Day 78: Design a KLL Quantile Sketch (a small summary of a stream that answers "what is the p99?" and "how many values are at most x?" within a rank error set by k: levels of items with weights 1, 2, 4, …, a level sorted and halved with a random offset when it fills, capacities shrinking by 2/3 below the top, and merges across machines; for k = 200, a worst rank error of 0.82–1.42% over the 99 percentiles of 1,000,000 values with 387 items kept; and a warning: a 0.72-point rank error at p99 was a 42.8% error in milliseconds)

**Goal:**
- Design a **KLL sketch** (after Karnin, Lang and Liberty, 2016, as I know it): `update(x)`, `rank(x)` (about how many values are at most x), `quantile(q)` (a value whose rank is about q n), and `merge(other)`. The space depends on k, not on n: with k = 200 the sketch kept 148 items after 1,000 values, 387 after 1,000,000 and 319 after 10,000,000, and every level stays under its capacity (603 in all for k = 200 with 13 levels).
- Get the details right:
  - **Levels with weights 2^h:** an item at level h stands for 2^h values, so the weights always add up to n.
  - **Compaction:** sort the level, keep every other item of its even prefix starting at a **random offset** (0 or 1), move them one level up, and leave the largest item behind if the count is odd.
  - **Capacities:** the top level holds k, each level below 2/3 of the one above, never fewer than 2.
  - **Exact minimum and maximum,** kept beside the levels.
  - **Merge:** add the counts, append level by level, then compress.
- Know what interviewers probe:
  - why a random offset and not always the lower item;
  - what "rank error" means and why it is not an error in the value;
  - how merging works and why it makes distributed percentiles possible;
  - what k costs and buys;
  - when to use a KLL sketch against a histogram, t-digest or exact sorting (as I know them: Apache DataSketches implements KLL; Druid and others use it for approximate percentiles).
- Ready for: "Design p99 latency monitoring for 10,000 servers", "Compute percentiles over a stream in bounded memory", "How do you merge percentiles from many machines?", "Why can't you average p99s?".

**Run:** `java KllLab.java` on JDK 21 (about 26 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac KllLab.java KllTimed.java && java -Xmx2g KllTimed` (about 6 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `KllLab` printed the same output on 6 runs (md5 `fadff502`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks k from 2 to 24 (small on purpose, so levels fill and compact often), a sketch seed, values from a universe of 1 to 20 integers (many ties) or rounded Gaussians, and 1 to 800 operations: updates (85%), merges with a second sketch of 0 to 299 values (3%), and queries (12%) of `rank` and of `quantile`, at q = 0 or 1, at q = j / n (where ties with the cumulative weight are possible), or at a random q.
  - **The model** is the same algorithm written again from section 4, with levels as lists of boxed doubles, its own capacity code (repeated multiplication by 2/3 instead of `Math.pow`), its own rank and quantile code, and its own `Random` with the same seed.
  - **Checked after every operation:** the count equals the model's, the weights add up to the count, and no level is at or over its capacity. **Every query:** the rank and the quantile equal the model's. **At the end:** the number of levels and every level's contents (sorted) equal the model's.
  - 2,000 runs made 23,944 merges and compared 94,765 queries; the deepest run had 13 levels.
- **What I simplified, on purpose:**
  - **Eager compaction:** a level is compacted as soon as it reaches its capacity. As I know it, the DataSketches version compacts only when the whole sketch is over its total capacity, so it keeps more items and errs less for the same k; its error figures are not these.
  - Values are `double`s, every update has weight 1, and one thread uses the sketch (section 10 covers threads).
  - `quantile` sorts the kept items on every call; a real one caches the sorted view until the next update.
- **Things I changed after a run:**
  - **Test 11 was too weak.** It first said "1,000,000 values keep under 650 items", and the mutant "every level has capacity k" passed it with 500 items, its levels holding 0 or 100 each like a binary counter. Test 11 now checks the 13 capacities directly and keeps a bound of 3k = 600 items for 200,000 values; the mutant fails both.
  - **A "harmless" variant wasn't.** Compressing upward after a compaction before starting again from the bottom differed from the model in 21 of 2,000 runs, and every one of them had a merge before the point where it failed. I removed it from the harmless list and put "levels grow one slot at a time" in its place.
  - **The tests were too slow and their bounds too tight.** The first version took 77 s, over the 60-second limit of my build script, and its error tests (1% on 1,000,000 values) passed only for their seeds: the experiment below shows up to 1.42% for others. The error tests now use 200,000 values and a 2% bound.
  - **The quantile mutant (`>` instead of `>=`) failed 0 of 2,000 random runs** because a random q almost never makes q n a whole number. The runs now also ask at q = j / n; that mutant now fails 759.
  - **`cap(h)` called `Math.pow` on every level for every update** (269 ns per update in the first timed run). It now caches the capacities until the number of levels changes; the output (and its md5) did not change.
  - **The latency labels** printed 99.9 as a long binary fraction; they are now fixed strings.
- **What the runs showed:**
  - **Accuracy against k:** over 1,000,000 uniform values and three seeds, the worst rank error over the 99 percentiles was 4.91–5.94% at k = 50, 1.73–2.07% at k = 100, 0.82–1.42% at k = 200 and 0.48–0.55% at k = 400.
  - **Size:** 61, 205, 387 and 448 items for those k at n = 1,000,000; with k = 200, 148 items at 1,000 values and 319 at 10,000,000. The count was the same for all three seeds at each k.
  - **Order:** ascending and descending input erred 0.38–0.44% at k = 200, random input 1.11–1.36%.
  - **Merge:** 100 sketches of 10,000 values merged erred 1.056% with 233 items, against 1.332% and 387 items for one sketch of the same 1,000,000 values.
  - **Tails:** for log-normal latencies, the p99 answer had a true rank of 0.9972 and was 42.8% above the true p99 in milliseconds; the p99.9 answer was 105.4% above.
  - **Timed:** an update took 56.5–66.2 ns, a quantile query 8.3–9.3 us, and a merge 24.4–29.8 us; sorting all 10,000,000 values took 81.2–88.4 ns a value and 80 MB.
- It builds on Day 74 (Bloom filter), Day 75 (HyperLogLog), Day 76 (Count-Min sketch) and Day 77 (cuckoo filter): the same idea of trading exactness for a fixed size, applied to order statistics.

---

## 1. Words you need today
> **In one line:** ranks, quantiles, levels of weighted items, and compaction.
>
> **Picture:** a newsroom that can't keep every vote slip. It keeps a few slips on desks; slips on the top desk each stand for many votes. When a desk is full, the clerk sorts its slips, keeps every other one (starting with the first or the second at a coin toss), and sends the kept ones to the desk above, where each counts double.

- **Rank of x:** how many of the n values are at most x. **Normalised rank:** rank / n.
- **q-quantile:** a value whose normalised rank is q; the median is q = 0.5, p99 is q = 0.99.
- **Rank error:** for an answer v to "the q-quantile", |true normalised rank of v − q|. A sketch with rank error 1% may return, for p99, any value whose true rank is between 98% and 100%.
- **Level h (a compactor):** a buffer of items, each standing for 2^h values.
- **Capacity:** the most items a level may hold: the top level k, each level below 2/3 of the one above (rounded up), at least 2.
- **Compaction:** sort a full level, move every other item of its even prefix to the level above, starting at a random offset, and keep the largest item behind if the count is odd.
- **Merge:** combining two sketches into one that summarises both streams.

## 2. Requirements
> **In one line:** bounded memory, weights that always add up to n, exact ends, and a rank error that shrinks as k grows.
>
> **Picture:** the newsroom's promise: "I keep a few hundred slips whatever the turnout, every vote is counted once, and my median is close in rank."

- **Functional:** `update(x)`, `rank(x)`, `quantile(q)` (`NaN` when empty; q ≤ 0 gives the minimum and q ≥ 1 the maximum), `merge(other)`, `n`, `min`, `max`, `retained()`, `weight()`.
- **Guarantees:**
  - **The weights add up to n** after every update and merge (tests 3, 6 and 10, and every random run).
  - **Every level is under its capacity** after every call (tests 4 and 10, and every random run), so the items kept stay under the sum of the capacities: 603 for k = 200 with 13 levels, plus 2 for each further level at the bottom (test 11 checks the capacities, and fewer than 3k = 600 items for 200,000 values).
  - **Exact while small:** before the first compaction every answer is exact (test 2).
  - **Exact ends:** quantile(0) and quantile(1) are the true minimum and maximum (test 8).
  - **Rank error under 2%** with k = 200 for random, ascending, descending and merged input in the tests (tests 7, 9 and 10); section 7 measures it.
  - **Monotone answers:** quantile(q) never falls as q rises, and rank(quantile(q)) ≥ q n (test 12).
- **Not required:** deletes, weighted updates, a bound on the error in the value (section 7 shows why that matters), thread safety.

## 3. Entities and responsibilities
> **In one line:** a sketch class with small overridable steps, a factory, and a model written separately.
>
> **Picture:** the desks, the clerk's rulebook, and an auditor with her own copy of the rules.

- **`Sketch`:** k, its own `Random` for offsets, the levels (`a[h]` with `len[h]` items), the level count `H`, `n`, `min`, `max`, and cached capacities; `cap`, `push`, `update`, `compress`, `offset`, `compact`, `rank`, `quantile`, `merge`, `retained`, `weight`, `overfull`.
- **`Mk`:** `mk(k, seed)`. Each mutant and harmless variant is an `Mk` that overrides one small method.
- **The checker:** `suite` (12 tests), `randomRun` (the model check) and `Model` (the algorithm written again).

## 4. The flow
> **In one line:** append at level 0, compact the lowest full level until none is full, and answer from weighted items.
>
> **Picture:** the clerk's routine for each new slip.

1. **Update x:** update min and max; n += 1; append x to level 0.
2. **Compress:** find the lowest level h with `len[h] ≥ cap(h)`; compact it; look again from level 0; stop when no level is full. Capacities depend on the number of levels H, so a new top level lowers every capacity below it, and lower levels may then need compacting too.
3. **Compact level h:** sort its m items; let e = m rounded down to even; draw offset ∈ {0, 1}; move items offset, offset + 2, …, below e to level h + 1 (a new level if needed); if m is odd, level h keeps its largest item, else it is empty. e items of weight 2^h become e / 2 items of weight 2^(h+1), so the total weight is unchanged.
4. **Rank x:** the sum over levels of 2^h × (items ≤ x).
5. **Quantile q:** sort all kept items by value with their weights; return the first one whose cumulative weight reaches q n.
6. **Merge:** combine min, max and n; append every item of the other sketch to the same level here; compress.

## 5. APIs
> **In one line:** four calls for the caller, and the hooks a mutant replaces.
>
> **Picture:** the newsroom's counter.

- **Caller:** `new Sketch(k, seed)`, `update(x)`, `rank(x)`, `quantile(q)`, `merge(other)`, `n`, `min`, `max`, `retained()`.
- **Hooks:** `cap`, `push`, `compress`, `offset`, `compact`, `rank`, `quantile`, `merge`.
- **In Apache DataSketches, as I know it:** `KllDoublesSketch.newHeapInstance(k)` (k = 200 by default), `update`, `getQuantile`, `getRank`, `getCDF`, `getPMF`, `merge`, and a compact binary form for storage; its documentation gives the expected rank error for each k.

## 6. The key design decisions
> **In one line:** eleven decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the newsroom's rules, each written after a miscount.

1. **Halve on compaction.** Moving every item up doubles their weight instead of keeping it: the weights exceed the count and levels never empty; 10 tests failed (8 of them with an `ArrayIndexOutOfBoundsException`), and 1,978 random runs.
2. **A random offset.** Always keeping the lower item of each pair moves weight towards small values at every compaction, and the bias adds up instead of cancelling: test 7's worst rank error was 27.77% and test 10's 17.73% (tests 7 and 10, 1,919 runs).
3. **Promote exactly one level.** Skipping a level gives each promoted item 4 times the weight: 731,137,024 for a count of 100,000 in test 3 (6 tests, 1,978 runs).
4. **Capacities shrink by 2/3 below the top.** With capacity k at every level, the sketch still answered well, but its size grew with the number of levels: 600 items at 200,000 values (test 11 only, which checks the capacities themselves; 1,858 runs differed from the model).
5. **Sort before halving.** Halving an unsorted level keeps arbitrary items: test 5 promoted 7, 5, 3, 1 from a level filled in descending order, and the error rose to 7.16% (tests 5, 7 and 10, 1,918 runs).
6. **An odd level keeps one item behind.** Dropping it loses weight: 58,732 for a count of 100,000 in test 3 (6 tests, 1,954 runs).
7. **Quantile takes the first item whose cumulative weight reaches q n (≥).** With `>`, the median of 1..10 came out as 6 (test 2 only; 759 runs, which needed q = j / n to show it).
8. **Keep the exact minimum and maximum.** Compaction drops items at both ends; answering q = 0 and 1 from the kept items gave 0.0093 and 0.99965 instead of −5 and 7 (test 8 only; 1,190 runs).
9. **Merge adds the counts and compresses.** Without the count, test 10 saw n 100,000 for 200,000 values (1,919 runs); without compressing, level 2 held 20 items against a capacity of 12 (test 10 only, 1,908 runs).
10. **Compress every level, lowest first.** Looking only at level 0 lets the upper levels grow without limit: level 1 held 100,000 items after test 10's merge (tests 4, 10 and 11, 1,948 runs).
11. **Rank counts items ≤ x.** Counting only items < x gave rank(5) = 4 for 1..10 (tests 2 and 12, 901 runs).
- **Harmless:** rank by binary search in sorted copies of each level, quantile as the smallest kept value whose rank reaches q n, and levels grown one slot at a time. Each passed all 12 tests and all 2,000 random runs.
- **Not harmless, although it looks like it:** compressing upward after a compaction and only then starting again from the bottom. It differed from the model in 21 of 2,000 runs, each with a merge before the failure: after a merge several levels can be full at once, and the order of compactions decides which random offset each one gets. The error is not worse by any test, but the result is a different sketch.

## 7. The full program
> **In one line:** the sketch, its mutants, the tests, the model check, and the experiments, in one file.
>
> **Picture:** the whole newsroom, auditor included.

```java
import java.util.*;
import java.util.function.*;

public class KllLab {                                                           // KLL quantile sketch: levels of weight 2^h, random-offset compaction, rank/quantile, merge: 12 tests, mutants, a 2,000-seed model check
    static class Sketch {
        final int k; final Random rnd; double[][] a = new double[64][]; int[] len = new int[64]; int H = 1; long n; double min = Double.NaN, max = Double.NaN;
        Sketch(int k, long seed) { this.k = k; rnd = new Random(seed); a[0] = new double[8]; }
        int[] caps = new int[64]; int capsFor = 0;
        int cap(int h) {                                                        // the top level holds k, each level below 2/3 of the one above, at least 2; recomputed when the level count changes
            if (capsFor != H) { for (int i = 0; i < H; i++) caps[i] = Math.max(2, (int) Math.ceil(k * Math.pow(2.0 / 3, H - 1 - i))); capsFor = H; }
            return caps[h];
        }
        void push(int h, double x) { while (H <= h) { a[H] = new double[8]; H++; } if (len[h] == a[h].length) a[h] = Arrays.copyOf(a[h], len[h] * 2); a[h][len[h]++] = x; }
        void update(double x) { if (n == 0 || x < min) min = x; if (n == 0 || x > max) max = x; n++; push(0, x); compress(); }
        void compress() { for (int h = 0; h < H; h++) if (len[h] >= cap(h)) { compact(h); h = -1; } }   // compact the lowest full level, then look again from the bottom
        int offset() { return rnd.nextBoolean() ? 1 : 0; }
        void compact(int h) {                                                   // sort, keep every other item of the even prefix at twice the weight; an odd level keeps its largest item
            double[] x = a[h]; int m = len[h]; Arrays.sort(x, 0, m); int e = m - (m & 1), off = offset();
            double[] up = new double[e / 2]; for (int i = 0; i < e / 2; i++) up[i] = x[2 * i + off];
            double last = x[m - 1]; len[h] = 0; if ((m & 1) == 1) x[len[h]++] = last;
            for (double v : up) push(h + 1, v);
        }
        long rank(double q) { long r = 0; for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) if (a[h][i] <= q) r += 1L << h; return r; }   // estimated number of values <= q
        double quantile(double q) {
            if (n == 0) return Double.NaN; if (q <= 0) return min; if (q >= 1) return max;
            int t = retained(); double[] v = new double[t]; long[] w = new long[t]; int j = 0;
            for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) { v[j] = a[h][i]; w[j++] = 1L << h; }
            Integer[] ix = new Integer[t]; for (int i = 0; i < t; i++) ix[i] = i; Arrays.sort(ix, (p, r) -> Double.compare(v[p], v[r]));
            long cum = 0; double target = q * n; for (int i : ix) { cum += w[i]; if (cum >= target) return v[i]; } return v[ix[t - 1]];
        }
        void merge(Sketch o) {
            if (o.n == 0) return; if (n == 0 || o.min < min) min = o.min; if (n == 0 || o.max > max) max = o.max; n += o.n;
            for (int h = 0; h < o.H; h++) for (int i = 0; i < o.len[h]; i++) push(h, o.a[h][i]);
            compress();
        }
        int retained() { int t = 0; for (int h = 0; h < H; h++) t += len[h]; return t; }
        long weight() { long s = 0; for (int h = 0; h < H; h++) s += (long) len[h] << h; return s; }
        String overfull() { for (int h = 0; h < H; h++) if (len[h] >= cap(h)) return "level " + h + " holds " + len[h] + " of " + cap(h); return null; }
    }
    interface Mk { Sketch mk(int k, long seed); }
    static final Mk REAL = Sketch::new;
    static final Map<String, Mk> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("compaction promotes every item (no halving)", (k, s) -> new Sketch(k, s) { void compact(int h) { double[] x = a[h]; int m = len[h]; Arrays.sort(x, 0, m); offset(); double[] up = Arrays.copyOf(x, m); len[h] = 0; for (double v : up) push(h + 1, v); } });
        MUTANTS.put("the offset is always 0 (keeps the smaller of each pair)", (k, s) -> new Sketch(k, s) { int offset() { rnd.nextBoolean(); return 0; } });
        MUTANTS.put("promoted items skip a level (weight 4x)", (k, s) -> new Sketch(k, s) { void push(int h, double x) { super.push(h > 0 && pushing ? h + 1 : h, x); } boolean pushing;
            void compact(int h) { pushing = true; super.compact(h); pushing = false; } });
        MUTANTS.put("every level has capacity k", (k, s) -> new Sketch(k, s) { int cap(int h) { return k; } });
        MUTANTS.put("an odd level's leftover item is dropped", (k, s) -> new Sketch(k, s) { void compact(int h) { super.compact(h); if (len[h] == 1) len[h] = 0; } });
        MUTANTS.put("compaction doesn't sort the level", (k, s) -> new Sketch(k, s) { void compact(int h) { double[] x = a[h]; int m = len[h]; int e = m - (m & 1), off = offset();
            double[] up = new double[e / 2]; for (int i = 0; i < e / 2; i++) up[i] = x[2 * i + off]; double last = x[m - 1]; len[h] = 0; if ((m & 1) == 1) x[len[h]++] = last; for (double v : up) push(h + 1, v); } });
        MUTANTS.put("quantile needs cumulative weight > q n, not >=", (k, s) -> new Sketch(k, s) { double quantile(double q) { if (n == 0) return Double.NaN; if (q <= 0) return min; if (q >= 1) return max;
            int t = retained(); double[] v = new double[t]; long[] w = new long[t]; int j = 0; for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) { v[j] = a[h][i]; w[j++] = 1L << h; }
            Integer[] ix = new Integer[t]; for (int i = 0; i < t; i++) ix[i] = i; Arrays.sort(ix, (p, r) -> Double.compare(v[p], v[r])); long cum = 0; for (int i : ix) { cum += w[i]; if (cum > q * n) return v[i]; } return v[ix[t - 1]]; } });
        MUTANTS.put("min and max not kept (ends answered from retained items)", (k, s) -> new Sketch(k, s) { double quantile(double q) { if (n == 0) return Double.NaN;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY; for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) { lo = Math.min(lo, a[h][i]); hi = Math.max(hi, a[h][i]); }
            return q <= 0 ? lo : q >= 1 ? hi : super.quantile(q); } });
        MUTANTS.put("merge doesn't add the other sketch's count", (k, s) -> new Sketch(k, s) { void merge(Sketch o) { long before = n; super.merge(o); n = before; } });
        MUTANTS.put("merge doesn't compress", (k, s) -> new Sketch(k, s) { void merge(Sketch o) { if (o.n == 0) return; if (n == 0 || o.min < min) min = o.min; if (n == 0 || o.max > max) max = o.max; n += o.n;
            for (int h = 0; h < o.H; h++) for (int i = 0; i < o.len[h]; i++) push(h, o.a[h][i]); } });
        MUTANTS.put("compress looks only at level 0", (k, s) -> new Sketch(k, s) { void compress() { if (len[0] >= cap(0)) compact(0); } });
        MUTANTS.put("rank counts items < q, not <=", (k, s) -> new Sketch(k, s) { long rank(double q) { long r = 0; for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) if (a[h][i] < q) r += 1L << h; return r; } });
        HARMLESS.put("rank by binary search in sorted copies of each level", (k, s) -> new Sketch(k, s) { long rank(double q) { long r = 0; for (int h = 0; h < H; h++) { double[] c = Arrays.copyOf(a[h], len[h]); Arrays.sort(c);
            int lo = 0, hi = c.length; while (lo < hi) { int mid = (lo + hi) >>> 1; if (c[mid] <= q) lo = mid + 1; else hi = mid; } r += (long) lo << h; } return r; } });
        HARMLESS.put("quantile = smallest retained value whose rank reaches q n", (k, s) -> new Sketch(k, s) { double quantile(double q) { if (n == 0) return Double.NaN; if (q <= 0) return min; if (q >= 1) return max;
            double best = Double.NaN; for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) { double v = a[h][i]; if (rank(v) >= q * n && (Double.isNaN(best) || v < best)) best = v; }
            if (!Double.isNaN(best)) return best; double hi = Double.NEGATIVE_INFINITY; for (int h = 0; h < H; h++) for (int i = 0; i < len[h]; i++) hi = Math.max(hi, a[h][i]); return hi; } });
        HARMLESS.put("levels grow one slot at a time instead of doubling", (k, s) -> new Sketch(k, s) { void push(int h, double x) { while (H <= h) { a[H] = new double[1]; H++; } if (len[h] == a[h].length) a[h] = Arrays.copyOf(a[h], len[h] + 1); a[h][len[h]++] = x; } });
    }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) { String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); } expect(name, got == null, got); }
    static double maxRankError(Sketch s, double[] sorted) {                     // max over q = 1%..99% of |true rank of the answer / n - q|
        double worst = 0; for (int p = 1; p <= 99; p++) { double v = s.quantile(p / 100.0); worst = Math.max(worst, Math.abs(upper(sorted, v) / (double) sorted.length - p / 100.0)); } return worst;
    }
    static int upper(double[] a, double v) { int lo = 0, hi = a.length; while (lo < hi) { int m = (lo + hi) >>> 1; if (a[m] <= v) lo = m + 1; else hi = m; } return lo; }
    static double[] uniform(long seed, int n) { Random r = new Random(seed); double[] d = new double[n]; for (int i = 0; i < n; i++) d[i] = r.nextDouble(); return d; }
    static Sketch fill(Mk mk, int k, long seed, double[] d) { Sketch s = mk.mk(k, seed); for (double x : d) s.update(x); return s; }
    static double[] sortedCopy(double[] d) { double[] c = d.clone(); Arrays.sort(c); return c; }
    static void suite(Mk mk) {
        test("1 an empty sketch: count 0, rank 0, quantile NaN, nothing retained", () -> { Sketch s = mk.mk(50, 1); return s.n == 0 && s.rank(1) == 0 && Double.isNaN(s.quantile(0.5)) && s.retained() == 0 ? null : "n " + s.n; });
        test("2 ten values with k = 100 are exact: median 5, rank(5) = 5, rank(4.5) = 4, q 0.1 -> 1, q 1 -> 10", () -> { Sketch s = mk.mk(100, 1); for (int x = 10; x >= 1; x--) s.update(x);
            return s.quantile(0.5) == 5 && s.rank(5) == 5 && s.rank(4.5) == 4 && s.rank(0) == 0 && s.quantile(0.1) == 1 && s.quantile(1) == 10 ? null : s.quantile(0.5) + " " + s.rank(5) + " " + s.rank(4.5) + " " + s.quantile(0.1) + " " + s.quantile(1); });
        test("3 the weights add up to the count after 100,000 updates (k = 20)", () -> { Sketch s = fill(mk, 20, 2, uniform(3, 100_000)); return s.weight() == s.n && s.n == 100_000 ? null : "weight " + s.weight() + ", n " + s.n; });
        test("4 no level reaches its capacity after any of 200,000 updates (k = 50)", () -> { Sketch s = mk.mk(50, 4); Random r = new Random(5); for (int i = 0; i < 200_000; i++) { s.update(r.nextGaussian()); String o = s.overfull(); if (o != null) return "after " + (i + 1) + ": " + o; } return null; });
        test("5 compacting a level holding 1..8 moves 1,3,5,7 or 2,4,6,8 up and empties it", () -> { Sketch s = mk.mk(100, 6); for (int x = 8; x >= 1; x--) s.push(0, x); s.compact(0);
            String up = s.H > 1 ? Arrays.toString(Arrays.copyOf(s.a[1], s.len[1])) : "none"; return s.len[0] == 0 && (up.equals("[1.0, 3.0, 5.0, 7.0]") || up.equals("[2.0, 4.0, 6.0, 8.0]")) ? null : "level 0 " + s.len[0] + ", level 1 " + up; });
        test("6 compacting 1..9 keeps 9 behind and moves four items up", () -> { Sketch s = mk.mk(100, 6); for (int x = 1; x <= 9; x++) s.push(0, x); s.compact(0);
            return s.len[0] == 1 && s.a[0][0] == 9 && s.H > 1 && s.len[1] == 4 && s.weight() == 9 ? null : "level 0 " + s.len[0] + ", weight " + s.weight(); });
        test("7 200,000 uniform values, k = 200: rank error under 2% at every percentile", () -> { double[] d = uniform(7, 200_000); double e = maxRankError(fill(mk, 200, 8, d), sortedCopy(d)); return e < 0.02 ? null : String.format("%.4f", e); });
        test("8 min and max are exact: quantile(0) = -5 and quantile(1) = 7 among 100,000 values in [0, 1)", () -> { double[] d = uniform(9, 100_000); d[500] = -5; d[99_000] = 7; Sketch s = fill(mk, 50, 10, d);
            return s.quantile(0) == -5 && s.quantile(1) == 7 ? null : s.quantile(0) + " " + s.quantile(1); });
        test("9 ascending and descending input, 200,000 values, k = 200: rank error under 2%", () -> { double[] up = new double[200_000]; for (int i = 0; i < up.length; i++) up[i] = i; double[] down = new double[up.length]; for (int i = 0; i < up.length; i++) down[i] = up.length - 1 - i;
            double e1 = maxRankError(fill(mk, 200, 11, up), up), e2 = maxRankError(fill(mk, 200, 12, down), up); return e1 < 0.02 && e2 < 0.02 ? null : String.format("%.4f %.4f", e1, e2); });
        test("10 merging two sketches of 100,000: count, weights, capacities, and rank error under 2% of the union", () -> { double[] d = uniform(13, 200_000); Sketch x = mk.mk(200, 14), y = mk.mk(200, 15);
            for (int i = 0; i < d.length; i++) (i < 100_000 ? x : y).update(d[i] * (i < 100_000 ? 1 : 2)); double[] all = d.clone(); for (int i = 100_000; i < all.length; i++) all[i] *= 2; Arrays.sort(all);
            x.merge(y); String o = x.overfull(); double e = maxRankError(x, all); return x.n == 200_000 && x.weight() == x.n && o == null && e < 0.02 ? null : "n " + x.n + ", weight " + x.weight() + ", " + o + String.format(", error %.4f", e); });
        test("11 with 13 levels and k = 200 the capacities are 2 3 4 6 8 12 18 27 40 60 89 134 200, and 200,000 values keep under 3k = 600 items", () -> { Sketch c = mk.mk(200, 16); c.H = 13; StringBuilder sb = new StringBuilder(); for (int h = 0; h < 13; h++) sb.append(h > 0 ? " " : "").append(c.cap(h));
            Sketch s = fill(mk, 200, 16, uniform(17, 200_000)); return sb.toString().equals("2 3 4 6 8 12 18 27 40 60 89 134 200") && s.retained() < 600 ? null : sb + "; " + s.retained() + " items"; });
        test("12 quantiles rise with q, and rank(quantile(q)) >= q n, for q = 0, 0.01, ..., 1 (k = 50, 50,000 values)", () -> { Sketch s = fill(mk, 50, 18, uniform(19, 50_000)); double prev = Double.NEGATIVE_INFINITY;
            for (int p = 0; p <= 100; p++) { double v = s.quantile(p / 100.0); if (v < prev) return "falls at q " + p; if (p > 0 && p < 100 && s.rank(v) < p / 100.0 * s.n) return "rank below q n at q " + p; prev = v; } return null; });
    }
    static int failsOf(Mk mk) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(mk); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    // the model: the same algorithm written again from the description, with lists for levels and its own capacity, rank and quantile code
    static final class Model {
        final int k; final Random rnd; final List<List<Double>> lv = new ArrayList<>(); long n; Double lo, hi;
        Model(int k, long seed) { this.k = k; rnd = new Random(seed); lv.add(new ArrayList<>()); }
        int capOf(int h) { int depth = lv.size() - 1 - h; double c = k; for (int i = 0; i < depth; i++) c = c * 2 / 3; return Math.max(2, (int) Math.ceil(c - 1e-9)); }
        void add(int h, double x) { while (lv.size() <= h) lv.add(new ArrayList<>()); lv.get(h).add(x); }
        void put(double x) { lo = lo == null ? x : Math.min(lo, x); hi = hi == null ? x : Math.max(hi, x); n++; add(0, x); settle(); }
        void settle() { while (true) { int h = 0; while (h < lv.size() && lv.get(h).size() < capOf(h)) h++; if (h == lv.size()) return; halve(h); } }
        void halve(int h) {
            List<Double> l = lv.get(h); Collections.sort(l); Double odd = l.size() % 2 == 1 ? l.remove(l.size() - 1) : null; int off = rnd.nextBoolean() ? 1 : 0;
            List<Double> up = new ArrayList<>(); for (int i = off; i < l.size(); i += 2) up.add(l.get(i)); l.clear(); if (odd != null) l.add(odd); for (double v : up) add(h + 1, v);
        }
        long rankOf(double q) { long r = 0; for (int h = 0; h < lv.size(); h++) for (double v : lv.get(h)) if (v <= q) r += 1L << h; return r; }
        double quant(double q) {
            if (n == 0) return Double.NaN; if (q <= 0) return lo; if (q >= 1) return hi;
            List<double[]> p = new ArrayList<>(); for (int h = 0; h < lv.size(); h++) for (double v : lv.get(h)) p.add(new double[] { v, 1L << h });
            p.sort(Comparator.comparingDouble(e -> e[0])); double cum = 0; for (double[] e : p) { cum += e[1]; if (cum >= q * n) return e[0]; } return p.get(p.size() - 1)[0];
        }
        void absorb(Model o) { if (o.n == 0) return; lo = lo == null ? o.lo : Math.min(lo, o.lo); hi = hi == null ? o.hi : Math.max(hi, o.hi); n += o.n;
            for (int h = 0; h < o.lv.size(); h++) for (double v : o.lv.get(h)) add(h, v); settle(); }
    }
    static String randomRun(Mk mk, long seed, int[] st) {                       // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int k = 2 + r.nextInt(23), U = r.nextBoolean() ? 1 + r.nextInt(20) : 0; long sd = r.nextInt(1_000);
            Sketch s = mk.mk(k, sd); Model m = new Model(k, sd);
            for (int op = 0, ops = 1 + r.nextInt(800); op < ops; op++) {
                int kind = r.nextInt(100);
                if (kind < 85) { double x = U > 0 ? r.nextInt(U) : Math.round(r.nextGaussian() * 1000) / 10.0; s.update(x); m.put(x); }
                else if (kind < 88) { long sd2 = r.nextInt(1_000); Sketch s2 = mk.mk(k, sd2); Model m2 = new Model(k, sd2);
                    for (int i = 0, c = r.nextInt(300); i < c; i++) { double x = U > 0 ? r.nextInt(U) : Math.round(r.nextGaussian() * 1000) / 10.0; s2.update(x); m2.put(x); }
                    s.merge(s2); m.absorb(m2); if (st != null) st[0]++; }
                else { double u = r.nextDouble(), q = u < 0.1 ? r.nextInt(2) : u < 0.4 && s.n > 0 ? (double) r.nextInt((int) s.n + 1) / s.n : r.nextDouble(), x = U > 0 ? r.nextInt(U + 1) - 0.5 * r.nextInt(2) : r.nextGaussian() * 100;
                    long a1 = s.rank(x), b1 = m.rankOf(x); double a2 = s.quantile(q), b2 = m.quant(q);
                    if (a1 != b1) return "op " + op + ": rank(" + x + ") " + a1 + ", model " + b1; if (Double.compare(a2, b2) != 0) return "op " + op + ": quantile(" + q + ") " + a2 + ", model " + b2;
                    if (st != null) st[1]++; }
                if (s.n != m.n) return "op " + op + ": count " + s.n + ", model " + m.n;
                if (s.weight() != s.n) return "op " + op + ": weight " + s.weight() + " for count " + s.n;
                String o = s.overfull(); if (o != null) return "op " + op + ": " + o;
            }
            if (s.H != m.lv.size()) return "levels " + s.H + ", model " + m.lv.size();
            for (int h = 0; h < s.H; h++) { double[] x = Arrays.copyOf(s.a[h], s.len[h]); Arrays.sort(x); List<Double> y = new ArrayList<>(m.lv.get(h)); Collections.sort(y);
                if (x.length != y.size()) return "level " + h + " size " + x.length + ", model " + y.size(); for (int i = 0; i < x.length; i++) if (x[i] != y.get(i)) return "level " + h + " differs from the model"; }
            if (st != null) st[2] = Math.max(st[2], s.H);
            return null;
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }

    public static void main(String[] args) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            System.out.printf("  %-58s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        int[] st = new int[3]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (k 2-24, 1-800 updates, merges and queries, values with many ties or few): real design fails %d of 2,000%n", realBad);
        System.out.printf("  merges %,d; rank and quantile queries compared %,d; most levels in one run %d%n", st[0], st[1], st[2]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-58s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }

        System.out.println("rank error and size by k (1,000,000 uniform values, three data and sketch seeds; worst |error| over the 99 percentiles):");
        double[][] data = new double[3][], sorted = new double[3][]; for (int i = 0; i < 3; i++) { data[i] = uniform(100 + i, 1_000_000); sorted[i] = sortedCopy(data[i]); }
        for (int k : new int[] { 50, 100, 200, 400 }) { StringBuilder e = new StringBuilder(), z = new StringBuilder();
            for (int i = 0; i < 3; i++) { Sketch s = fill(REAL, k, 200 + i, data[i]); e.append(String.format(" %.3f%%", 100 * maxRankError(s, sorted[i]))); z.append(String.format(" %,d", s.retained())); }
            System.out.printf("  k %3d: worst rank error%s; items kept%s%n", k, e, z); }
        System.out.println("items kept as n grows (k = 200, uniform values):");
        { Sketch s = REAL.mk(200, 300); Random r = new Random(301); long next = 1_000; StringBuilder sb = new StringBuilder();
          for (long i = 1; i <= 10_000_000; i++) { s.update(r.nextDouble()); if (i == next) { sb.append(String.format("  n %,11d: %,4d items in %2d levels%n", i, s.retained(), s.H)); next *= 10; } } System.out.print(sb); }
        System.out.println("input order (1,000,000 values, k = 200, three sketch seeds):");
        { int N = 1_000_000; double[] up = new double[N]; for (int i = 0; i < N; i++) up[i] = i; double[] down = new double[N], saw = new double[N], rnd = uniform(400, N);
          for (int i = 0; i < N; i++) { down[i] = N - 1 - i; saw[i] = (i % 1_000) * 1_000 + i / 1_000; } double[] rs = sortedCopy(rnd);
          Object[][] cases = { { "random", rnd, rs }, { "ascending", up, up }, { "descending", down, up }, { "interleaved runs", saw, up } };
          for (Object[] c : cases) { StringBuilder e = new StringBuilder(); for (int i = 0; i < 3; i++) e.append(String.format(" %.3f%%", 100 * maxRankError(fill(REAL, 200, 410 + i, (double[]) c[1]), (double[]) c[2]))); System.out.printf("  %-17s worst rank error%s%n", c[0] + ":", e); } }
        System.out.println("merging 100 sketches of 10,000 values each vs one sketch of all 1,000,000 (k = 200):");
        { double[] d = data[0]; Sketch one = fill(REAL, 200, 500, d), all = REAL.mk(200, 501);
          for (int p = 0; p < 100; p++) { Sketch part = REAL.mk(200, 600 + p); for (int i = p * 10_000; i < (p + 1) * 10_000; i++) part.update(d[i]); all.merge(part); }
          System.out.printf("  one sketch: worst rank error %.3f%%, %d items; merged: worst rank error %.3f%%, %d items, count %,d, weights %,d%n", 100 * maxRankError(one, sorted[0]), one.retained(), 100 * maxRankError(all, sorted[0]), all.retained(), all.n, all.weight()); }
        System.out.println("latency tail (1,000,000 log-normal latencies, median 20 ms, k = 200):");
        { Random r = new Random(700); double[] d = new double[1_000_000]; for (int i = 0; i < d.length; i++) d[i] = 20 * Math.exp(0.8 * r.nextGaussian()); double[] s = sortedCopy(d); Sketch sk = fill(REAL, 200, 701, d);
          String[] lab = { "p50", "p99", "p99.9" }; double[] qs = { 0.5, 0.99, 0.999 };
          for (int i = 0; i < 3; i++) { double q = qs[i], tr = s[(int) Math.ceil(q * d.length) - 1], es = sk.quantile(q);
            System.out.printf("  %-6s true %8.2f ms, sketch %8.2f ms (%+.1f%% in value; the answer's true rank is %.4f)%n", lab[i], tr, es, 100 * (es - tr) / tr, upper(s, es) / (double) d.length); } }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 an empty sketch: count 0, rank 0, quantile NaN, nothing retained
  PASS 2 ten values with k = 100 are exact: median 5, rank(5) = 5, rank(4.5) = 4, q 0.1 -> 1, q 1 -> 10
  PASS 3 the weights add up to the count after 100,000 updates (k = 20)
  PASS 4 no level reaches its capacity after any of 200,000 updates (k = 50)
  PASS 5 compacting a level holding 1..8 moves 1,3,5,7 or 2,4,6,8 up and empties it
  PASS 6 compacting 1..9 keeps 9 behind and moves four items up
  PASS 7 200,000 uniform values, k = 200: rank error under 2% at every percentile
  PASS 8 min and max are exact: quantile(0) = -5 and quantile(1) = 7 among 100,000 values in [0, 1)
  PASS 9 ascending and descending input, 200,000 values, k = 200: rank error under 2%
  PASS 10 merging two sketches of 100,000: count, weights, capacities, and rank error under 2% of the union
  PASS 11 with 13 levels and k = 200 the capacities are 2 3 4 6 8 12 18 27 40 60 89 134 200, and 200,000 values keep under 3k = 600 items
  PASS 12 quantiles rise with q, and rank(quantile(q)) >= q n, for q = 0, 0.01, ..., 1 (k = 50, 50,000 values)
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  compaction promotes every item (no halving)                killed by 10 tests | random runs: fails 1,978 of 2,000; first: seed 1: ArrayIndexOutOfBoundsException
  the offset is always 0 (keeps the smaller of each pair)    killed by 2 tests | random runs: fails 1,919 of 2,000; first: seed 1: op 21: quantile(0.021519523961261666) -295.9, model -178.7
  promoted items skip a level (weight 4x)                    killed by 6 tests | random runs: fails 1,978 of 2,000; first: seed 1: op 13: weight 21 for count 11
  every level has capacity k                                 killed by 1 test  | random runs: fails 1,858 of 2,000; first: seed 1: op 21: rank(53.9868167891085) 13, model 14
  an odd level's leftover item is dropped                    killed by 6 tests | random runs: fails 1,954 of 2,000; first: seed 1: op 13: weight 10 for count 11
  compaction doesn't sort the level                          killed by 3 tests | random runs: fails 1,918 of 2,000; first: seed 1: op 21: rank(53.9868167891085) 12, model 14
  quantile needs cumulative weight > q n, not >=             killed by 1 test  | random runs: fails   759 of 2,000; first: seed 1: op 31: quantile(0.3076923076923077) -44.5, model -116.2
  min and max not kept (ends answered from retained items)   killed by 1 test  | random runs: fails 1,190 of 2,000; first: seed 1: op 81: quantile(1.0) 167.7, model 195.8
  merge doesn't add the other sketch's count                 killed by 1 test  | random runs: fails 1,919 of 2,000; first: seed 1: op 122: count 103, model 353
  merge doesn't compress                                     killed by 1 test  | random runs: fails 1,908 of 2,000; first: seed 1: op 122: level 1 holds 4 of 3
  compress looks only at level 0                             killed by 3 tests | random runs: fails 1,948 of 2,000; first: seed 1: op 30: level 1 holds 13 of 11
  rank counts items < q, not <=                              killed by 2 tests | random runs: fails   901 of 2,000; first: seed 2: op 78: rank(11.0) 141, model 269
  12/12 mutants killed
random runs (k 2-24, 1-800 updates, merges and queries, values with many ties or few): real design fails 0 of 2,000
  merges 23,944; rank and quantile queries compared 94,765; most levels in one run 13
variants that look like bugs but never broke a random run (tests they fail are shown):
  rank by binary search in sorted copies of each level       0 failing tests, fails 0 of 2,000
  quantile = smallest retained value whose rank reaches q n  0 failing tests, fails 0 of 2,000
  levels grow one slot at a time instead of doubling         0 failing tests, fails 0 of 2,000
rank error and size by k (1,000,000 uniform values, three data and sketch seeds; worst |error| over the 99 percentiles):
  k  50: worst rank error 5.937% 4.911% 5.643%; items kept 61 61 61
  k 100: worst rank error 1.835% 2.069% 1.727%; items kept 205 205 205
  k 200: worst rank error 0.820% 1.420% 0.999%; items kept 387 387 387
  k 400: worst rank error 0.549% 0.484% 0.509%; items kept 448 448 448
items kept as n grows (k = 200, uniform values):
  n       1,000:  148 items in  4 levels
  n      10,000:  234 items in  7 levels
  n     100,000:  335 items in 10 levels
  n   1,000,000:  387 items in 13 levels
  n  10,000,000:  319 items in 17 levels
input order (1,000,000 values, k = 200, three sketch seeds):
  random:           worst rank error 1.355% 1.123% 1.110%
  ascending:        worst rank error 0.386% 0.382% 0.379%
  descending:       worst rank error 0.385% 0.437% 0.434%
  interleaved runs: worst rank error 1.262% 0.649% 1.166%
merging 100 sketches of 10,000 values each vs one sketch of all 1,000,000 (k = 200):
  one sketch: worst rank error 1.332%, 387 items; merged: worst rank error 1.056%, 233 items, count 1,000,000, weights 1,000,000
latency tail (1,000,000 log-normal latencies, median 20 ms, k = 200):
  p50    true    20.02 ms, sketch    20.08 ms (+0.3% in value; the answer's true rank is 0.5013)
  p99    true   128.84 ms, sketch   183.98 ms (+42.8% in value; the answer's true rank is 0.9972)
  p99.9  true   236.51 ms, sketch   485.88 ms (+105.4% in value; the answer's true rank is 1.0000)
```

- **k buys accuracy, not much space:** from k = 50 to 400 the worst rank error fell from 4.91–5.94% to 0.48–0.55%, while the items kept at n = 1,000,000 went from 61 to 448. The counts were the same for all three seeds because which level compacts when depends only on the level lengths, and those depend only on n (and on merges), not on the values.
- **Space barely grows with n:** with k = 200, 148 items at 1,000 values, 335 at 100,000, 387 at 1,000,000, and 319 at 10,000,000, in 4 to 17 levels. The count moves up and down as levels fill and empty.
- **Order:** sorted input (ascending or descending) erred less here, 0.38–0.44%, than random input, 1.11–1.36%. Interleaved runs erred 0.65–1.26%. I didn't separate why.
- **Merge is as good as one sketch here:** 100 sketches of 10,000 values merged into one erred 1.056% with 233 items, and one sketch of the same values 1.332% with 387. The count and the weights were both exactly 1,000,000.
- **Rank error is not value error:** for log-normal latencies with a median of 20 ms, the median answer was 0.3% off, but the p99 answer had a true rank of 0.9972, 0.72 points of rank, and was 42.8% too high in milliseconds; the p99.9 answer was 105.4% too high. In a long tail, a small step in rank is a large step in value. As I know them, relative-error sketches (DDSketch, the REQ sketch in DataSketches) or log-bucketed histograms (HdrHistogram) bound the error in the value instead.

## 8. How the built-in pieces work inside
> **In one line:** a few JDK methods do the work.
>
> **Picture:** the clerk's tools.

- **`Arrays.sort(double[], from, to)`:** sorts a primitive range in place; as I know it, a dual-pivot quicksort for primitives in the JDK, so no boxing and no extra array.
- **`Arrays.copyOf`:** grows a level's array by doubling, so appends are amortised O(1).
- **`Random(seed).nextBoolean()`:** the offsets; seeded, so the model can replay exactly the same sketch.
- **`Math.pow` and `Math.ceil`:** the capacities, computed once per level count and cached. When they were computed on every update, an update took 269 ns in one run, against 56.5–66.2 ns after caching.
- **`Integer[]` with a comparator:** sorts item indexes by value for `quantile`; boxing is acceptable for a few hundred items per query.
- **`1L << h`:** the weight of level h as a `long`, so weights don't overflow an `int` at 10,000,000 values.

## 9. Dry run of three tests
> **In one line:** follow the numbers by hand.
>
> **Picture:** the clerk showing the working on a whiteboard.

- **Test 2, ten values 10, 9, …, 1 with k = 100:** level 0's capacity is 100, so nothing compacts; every item has weight 1. For q = 0.5, the target is 5; the cumulative weights of the sorted items 1, 2, 3, … reach 5 at the value 5. rank(5) counts 1 to 5 = 5; rank(4.5) = 4.
- **Test 5, compacting 1..8:** sorted 1..8, m = 8 = e. Offset 0 keeps positions 0, 2, 4, 6, the values 1, 3, 5, 7; offset 1 keeps 2, 4, 6, 8. Level 0 is empty and the weight is 4 × 2 = 8. **Test 6, 1..9:** e = 8, the same four go up, and 9 stays at level 0: 1 + 4 × 2 = 9.
- **Test 11, capacities for H = 13 and k = 200:** the top is 200; then 200 × 2/3 = 133.3 → 134, 88.9 → 89, 59.3 → 60, 39.5 → 40, 26.3 → 27, 17.6 → 18, 11.7 → 12, 7.8 → 8, 5.2 → 6, 3.5 → 4, 2.3 → 3, 1.5 → 2. Their sum is 603, and a level always holds fewer than its capacity, so at most 603 − 13 = 590 items can be kept, under 3k = 600.

## 10. Concurrency and time: the cost of a sketch, timed
> **In one line:** an update is tens of nanoseconds amortised, a merge tens of microseconds, and the space a few kilobytes.
>
> **Picture:** the clerk's speed against a clerk who keeps every slip and sorts them at the end.

```java
import java.util.*;

public class KllTimed {                                                         // the cost of a KLL sketch against keeping and sorting every value; times change on every run
    public static void main(String[] a) {
        int N = 10_000_000; Random r = new Random(1); double[] d = new double[N]; for (int i = 0; i < N; i++) d[i] = r.nextDouble();
        { KllLab.Sketch w = new KllLab.Sketch(200, 9); for (int i = 0; i < 2_000_000; i++) w.update(d[i]); }   // warm-up
        KllLab.Sketch s = new KllLab.Sketch(200, 2); long t0 = System.nanoTime(); for (double x : d) s.update(x); long t1 = System.nanoTime();
        System.out.printf("update: %.1f ns a value (10,000,000 values, k = 200); %d items kept, %d levels; weights %,d for count %,d%n", (t1 - t0) / (double) N, s.retained(), s.H, s.weight(), s.n);
        double sink = 0; for (int i = 0; i < 2_000; i++) sink += s.quantile((i % 99 + 1) / 100.0);   // warm-up
        t0 = System.nanoTime(); for (int i = 0; i < 20_000; i++) sink += s.quantile((i % 99 + 1) / 100.0); t1 = System.nanoTime();
        System.out.printf("quantile: %.1f us a query (sorts the %d kept items each time)%n", (t1 - t0) / 1e3 / 20_000, s.retained());
        KllLab.Sketch[] parts = new KllLab.Sketch[100]; for (int p = 0; p < 100; p++) { parts[p] = new KllLab.Sketch(200, 100 + p); for (int i = p * 100_000; i < (p + 1) * 100_000; i++) parts[p].update(d[i]); }
        KllLab.Sketch m = new KllLab.Sketch(200, 3); t0 = System.nanoTime(); for (KllLab.Sketch p : parts) m.merge(p); t1 = System.nanoTime();
        System.out.printf("merge: %.1f us a sketch (100 sketches of 100,000 values); merged count %,d, weights %,d%n", (t1 - t0) / 1e3 / 100, m.n, m.weight());
        double[] c = d.clone(); t0 = System.nanoTime(); Arrays.sort(c); t1 = System.nanoTime();
        System.out.printf("exact: Arrays.sort of all 10,000,000 values %.1f ns a value, %d MB of doubles; the sketch keeps %d bytes of values%n", (t1 - t0) / (double) N, N * 8 / 1_000_000, s.retained() * 8);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
update: 57.4 ns a value (10,000,000 values, k = 200); 319 items kept, 17 levels; weights 10,000,000 for count 10,000,000
quantile: 9.0 us a query (sorts the 319 kept items each time)
merge: 29.8 us a sketch (100 sketches of 100,000 values); merged count 10,000,000, weights 10,000,000
exact: Arrays.sort of all 10,000,000 values 81.2 ns a value, 80 MB of doubles; the sketch keeps 2552 bytes of values
```

- **Over 7 runs:** an update took 56.5–66.2 ns (most updates only append; a compaction sorts a level), a quantile query 8.3–9.3 us (it sorts the 319 kept items each time), and merging one sketch of 100,000 values 24.4–29.8 us.
- **Against keeping everything:** sorting all 10,000,000 values took 81.2–88.4 ns a value, more than an update in every run, and needs all 80 MB in memory at once; the sketch's values take 2,552 bytes. The comparison favours the sketch more than these numbers show, because it streams and merges.
- **For concurrency:** the sketch is not thread-safe; `compact` rewrites a level while `rank` might read it. Options: one lock (updates are short); a sketch per thread or per shard, merged when queried (a merge is tens of microseconds); or, for monitoring, a sketch per server per minute sent to a central store and merged there, which is how merging makes fleet-wide percentiles possible.

## 11. Extensibility: likely follow-ups
> **In one line:** lazy compaction, serialisation, time windows, weights, and relative error.
>
> **Picture:** the newsroom's next projects.

- **Lazy compaction:** compact only when the whole sketch is over its total capacity, lowest full level first, as I know DataSketches does; more items kept between compactions, lower error for the same k.
- **Serialisation:** k, n, min, max, the level boundaries and the items; a sketch per minute per server is a few kilobytes.
- **Time windows:** sketches can't delete, so keep one per minute and merge the last 60 for "p99 over the last hour".
- **Weighted updates:** an item of weight w can enter at the levels of w's binary digits.
- **Relative error in the value:** for latency SLOs at p99 and beyond, a log-bucketed histogram or a relative-error sketch (section 7).
- **Generic types:** any `Comparator<T>`; the code needs only comparisons, not arithmetic.

## 12. Common mistakes
> **In one line:** each of these appeared in today's runs, except 8, which follows from what a percentile is.
>
> **Picture:** the newsroom's miscounts.

1. **Always keeping the lower item** (27.77% rank error in test 7).
2. **Not halving, or promoting two levels** (weights that no longer add up to n).
3. **Dropping an odd level's leftover** (58,732 weight for 100,000 values).
4. **Halving without sorting** (7.16% rank error).
5. **Not keeping min and max** (q = 0 and 1 answered 0.0093 and 0.99965 instead of −5 and 7).
6. **Merging without adding counts or compressing.**
7. **Reading rank error as value error** (42.8% too high at p99 with a 0.72-point rank error).
8. **Averaging percentiles from many servers** instead of merging sketches: an average of p99s is not a p99 of anything.
9. **A small k for tails** (4.91–5.94% worst rank error at k = 50).
10. **Testing an error bound on one seed** (the first 1% bound held only for its seed).

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the newsroom manager's form.

- [ ] Weights add up to n after every update and merge.
- [ ] Every level under its capacity; capacities k × (2/3)^depth, at least 2, recomputed when a level is added.
- [ ] Sort, random offset, odd leftover kept, one level up.
- [ ] Exact min and max; q ≤ 0 and q ≥ 1 handled; empty sketch answers NaN.
- [ ] Quantile uses ≥ q n; rank counts ≤ x.
- [ ] Merge: counts, min/max, append by level, compress.
- [ ] k chosen from the rank error needed; value error checked separately for tails.
- [ ] Not shared between threads without a lock; per-thread sketches merged instead.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the newsroom's FAQ.

1. **How do you compute p99 over a stream in bounded memory?** A quantile sketch such as KLL: levels of weighted items, halved with a random offset when full; a few hundred items for about 1% rank error with k = 200.
2. **Why the random offset?** Keeping the lower (or upper) item every time biases every compaction the same way and the errors add up (27.77% here); a coin toss makes each error equally likely up or down, so they mostly cancel.
3. **What does a 1% error mean?** The answer's true rank is within 1 point of q; in a long tail that can be a large error in value.
4. **How do you get fleet-wide percentiles?** A sketch per server per interval, merged centrally; never average percentiles.
5. **What does k cost?** Space grows roughly linearly with k (61 to 448 items from k = 50 to 400 here), error falls roughly as 1/k.
6. **KLL or a histogram?** A histogram with fixed or log buckets bounds the value error and is trivially mergeable, but needs a known range; KLL needs no range and bounds the rank error.
7. **Can a KLL sketch delete?** No; use windows of sketches.
8. **Why keep min and max separately?** Compaction drops items at the ends, and q = 0 and 1 should be exact.
9. **How is it different from t-digest?** As I know it, t-digest keeps centroids sized to be small near the ends, so it is very accurate in the tails in practice but has weaker formal guarantees; KLL has a proven rank-error bound.
10. **What does a merge cost?** Appending the other's items and compressing, tens of microseconds here.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the newsroom's incident log.

1. **"Our p99 dashboard jumps by 40% between refreshes."** Rank error at the tail of a skewed distribution; raise k, or use a relative-error sketch for latency.
2. **"The fleet p99 is lower than every server's p99 in a bad hour."** Someone averaged percentiles; merge sketches instead.
3. **"The sketch's median drifts low over days."** A compaction without a random offset (or a broken random source).
4. **"Memory per sketch keeps growing."** Upper levels never compacted, or capacities not shrinking below the top.
5. **"The p100 doesn't match the maximum in the logs."** Min and max not tracked separately.
6. **"Percentiles differ between two replicas fed the same data."** Different seeds or a different compaction order (section 6: the same values, a different sketch); compare error, not bits.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the desks of slips, each slip worth twice the one below.

- Level h items weigh 2^h; weights add up to n.
- Full level: sort, coin-toss offset, keep every other item, move up; odd leftover stays.
- Capacities: k at the top, × 2/3 per level down, at least 2; about 3k in all, plus 2 per extra bottom level.
- Rank = Σ 2^h × (items ≤ x); quantile = first cumulative weight ≥ q n; exact min and max.
- Merge = add counts, append by level, compress. Rank error ≠ value error.
- Practice: [Day 78 practice problems](day-78-practice-problems.md).
