# Day 76: Design a Count-Min Sketch and a Heavy-Hitters Tracker (count how often each item appears in a fixed d × w table of counters: each item adds to one counter per row, the estimate is the smallest of its d counters, so it is never too low and too high by at most ε × total with probability 1 − δ when w = ⌈e / ε⌉ and d = ⌈ln(1 / δ)⌉; conservative update raises only the counters that need it; sketches merge by adding tables; a min-heap on top keeps the top k)

**Goal:**
- Design a **Count-Min sketch**: `add(item, count)` and `estimate(item)`, in a fixed table of d rows × w counters, whatever the number of distinct items. With ε = 0.001 and δ = 0.01 that is w = 2,719 and d = 5: **108,760 bytes**, and each estimate is at most 0.1% of the total count too high, with probability at least 99%.
- Get the details right: one hash per row, the **minimum** over rows, **never underestimating**, the **conservative update** that cuts the overestimate, **merge** by adding tables (only between sketches with the same shape and hash functions), and a **top-k tracker** that keeps the heaviest items in a min-heap keyed by their estimates.
- Know what interviewers probe:
  - why the minimum and not the average;
  - where ε × total and 1 − δ come from, and why the error is relative to the total, not to the item;
  - what conservative update changes and what it costs (merging stays valid, deleting no longer is);
  - why a top-k needs both a sketch and a heap, and how ties are broken;
  - where it is used (as I know them: Redis's `CMS.*` and `TOPK.*` commands in its probabilistic module, heavy-hitter detection in network monitoring, trending items, caching admission such as Caffeine's TinyLFU, and query planners' frequency estimates).
- Ready for: "Find the top 10 search queries in a stream of a billion", "Count page views per URL in fixed memory", "Detect IPs sending too many requests", "Design TOPK in Redis", "How does Count-Min Sketch differ from a Bloom filter?".

**Run:** `java CmsLab.java` on JDK 21 (about 13 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, four harmless variants, and the error experiments). The timed part: `javac CmsLab.java CmsTimed.java && java -Xmx2g CmsTimed` (about 2 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `CmsLab` printed the same output on 6 runs (md5 `552ac5e7`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks w from 1 to 64, d from 1 to 6, plain or conservative update, a seed, and a universe of 1 to 20 or 1 to 2,000 items. It adds 1 to 1,500 items with counts of 1 or (a quarter of the time) up to 50, a third of them to sketch b and the rest to sketch a, then merges a and b. A top-k tracker with k from 1 to 5 follows sketch a's adds.
  - **The ground truth** is a `HashMap` of exact counts for a, b and both, and the log of every add.
  - **Checked for a, b and the merge:**
    - the table equals a slow replay of the log, written again without the class's `add` (for the merge: the sum of the two replays);
    - the total equals the sum of the exact counts;
    - every estimate equals the minimum of the replayed counters for that item, and is never below the exact count.
  - **Checked for the top-k:** its list equals a second implementation of the same rule with a sorted list instead of a heap.
- **What I simplified, on purpose:**
  - Items are strings hashed with 64-bit FNV-1a and the SplitMix64 finaliser (as I know them, two common public-domain mixes), XORed with a seed; each row re-mixes that one hash with a different constant, instead of d independent hash functions. Real implementations use Murmur3 or xxHash, or pairwise-independent hashes in the proofs.
  - Counters are `long`; real sketches often use 32-bit or smaller counters to save memory.
  - One thread. Section 10 says what a concurrent sketch needs.
- **Things I changed after a run:**
  - **My merge built its result as a plain `Cms`,** so a sketch whose subclass hashed differently merged into a table that was then read with the default hash. That is how the "different odd multiplier per row" variant, which should be harmless, first failed 1,966 random runs, and part of why "every row uses the same index" failed 1,644. A merge now copies the sketch itself (`clone`) with an empty table, so the result keeps its own hash functions. Then the variant failed 0 runs, and "every row uses the same index" also failed 0: it is consistent with itself, and only test 10 catches it (section 6).

---

## 1. Words you need today
> **In one line:** d rows of w counters, one hash per row, and the minimum as the answer.
>
> **Picture:** d tally boards in a busy hall, each with w columns. Every visitor makes a mark on one column of each board, chosen by their name. To ask how often someone came, look at their column on every board and take the lowest tally: other people's marks can only add to a column, never take away.

- **Frequency:** how many times an item was added (with counts, the sum of its counts).
- **w, d:** the width (counters per row) and the depth (rows).
- **Row index h_i(x):** which of the w counters item x uses in row i.
- **Estimate:** min over the d rows of `t[i][h_i(x)]`. Every counter of x holds x's own count plus the counts of whatever else landed there, so the estimate is never below the true count.
- **Total N:** the sum of all counts added.
- **The guarantee (as I know it, from Cormode and Muthukrishnan's 2005 paper):** with w = ⌈e / ε⌉ and d = ⌈ln(1 / δ)⌉, estimate ≤ true + ε N with probability at least 1 − δ, for each query.
- **Conservative update:** on `add(x, c)`, raise each of x's counters to at least (current estimate + c), not by c. Counters that are already higher stay as they are.
- **Heavy hitter:** an item whose count is a large share of N; **top-k:** the k items with the largest estimates.

## 2. Requirements
> **In one line:** fixed memory, estimates that are never too low, an error you choose with w and d, merges, and a top k.
>
> **Picture:** the hall manager's promise: "I'll never say you came fewer times than you did, and I'll be off by at most a tenth of a percent of all visits, nearly always".

- **Functional:** `add(item, count)` with count ≥ 1 (refused otherwise), `estimate(item)`, `total`, `merge(other)` with the same w, d and seed (refused otherwise), `widthFor(ε)` and `depthFor(δ)`; a `TopK(k, sketch)` with `add` and `top()`.
- **Guarantees:**
  - Never below the true count (test 5, and every random run).
  - At most δ of the items over by more than ε N (test 6; section 7: 0 items over the bound in all six configurations).
  - Conservative update: never below the true count and never above plain (test 7).
  - Merge equals the sketch of both streams, counter for counter (test 8, and every random run).
  - Top-k: counts descending, ties by key, a held key updated in place (tests 10 to 12, and every random run against the sorted-list version).
- **Not required:** listing the items, exact counts, deleting from a conservative sketch.

## 3. Entities and responsibilities
> **In one line:** a sketch class with small overridable steps, a top-k class on top of it, and a kit that builds both.
>
> **Picture:** the tally boards, the leaderboard by the door, and the office that sets them up.

- **`Cms`:** w, d, seed, `conservative`, the table `t[d][w]`, `total`; `hash`, `index(row, h)`, `add`, `raise` (the conservative step), `estimate`, `merge` with `combine` (sum) and `blank()` (an empty copy of the same kind).
- **`TopK`:** k, the sketch, a `HashMap` from held key to its estimate, and a `PriorityQueue` whose root is the weakest held key; `order`, `beats`, `add`, `top`.
- **`Kit`:** the factory `cms(w, d, seed, cu)` and `topk(k, cms)`. Each mutant and harmless variant is a `Kit` that replaces one small method.
- **The checker:** `suite` (12 tests), `randomRun` (the model check), `replay` and `slowTop` (the rules written again).

## 4. The flow
> **In one line:** hash once, index per row, add (or raise), and read back the minimum.
>
> **Picture:** a visitor's name decides one column per board; the tally goes up on each.

1. **Hash** the item once: h = mix(FNV-1a(item) XOR seed).
2. **Index per row:** j_i = mix(h + (i + 1) × 0x9E3779B97F4A7C15) mod w, unsigned.
3. **Plain add:** t[i][j_i] += c for every row; total += c.
4. **Conservative add:** target = (current estimate) + c; t[i][j_i] = max(t[i][j_i], target) for every row.
5. **Estimate:** the minimum of t[i][j_i] over the rows.
6. **Merge:** check w, d and seed; a new table with t[i][j] = a[i][j] + b[i][j]; total = a.total + b.total.
7. **Top-k add:** add to the sketch, read the item's estimate e; if held, update its entry (remove and re-insert in the heap); else if fewer than k are held, insert; else if e beats the weakest (higher, or equal with a smaller key), replace it.

## 5. APIs
> **In one line:** a handful of calls for the caller, and the hooks a mutant replaces.
>
> **Picture:** the hall's forms.

- **Caller:** `kit.cms(w, d, seed, cu)`, `add(s, c)`, `estimate(s)`, `merge(other)`, `Cms.widthFor(eps)`, `Cms.depthFor(delta)`, `kit.topk(k, cms)`, `topk.add(s, c)`, `topk.top()`.
- **Hooks:** `index`, `raise`, `estimateOf`, `combine`, `merge`, `add`, `order`, `beats`.
- **In Redis, as I know it:** `CMS.INITBYPROB key error probability` or `CMS.INITBYDIM key width depth`, `CMS.INCRBY key item count`, `CMS.QUERY key item`, `CMS.MERGE dest n key...`; and `TOPK.RESERVE key k`, `TOPK.ADD`, `TOPK.LIST`, which as I know it uses a different structure (HeavyKeeper) rather than a Count-Min sketch with a heap.

## 6. The key design decisions
> **In one line:** ten decisions; each planted bug undoes one, and four tempting changes turn out not to matter.
>
> **Picture:** the hall's rules, each written after a bad count.

1. **The minimum over rows.** Every counter is an overestimate, so the smallest is the best. Taking the maximum reads the worst collision instead: tests 6, 7 and 10 and 1,489 random runs caught it (test 7 found a key with a true count of 5 estimated at 5,874).
2. **Every row counts, with a different index.** Reading only row 0, or using the same index in every row, makes the sketch a single row of w counters. It is still never too low and still consistent, so the error-bound test (test 6) passed; only test 10, the top 10 of a Zipf stream, caught both. "Row 0 only" also failed 1,374 random runs, because its estimate differs from the minimum of the replayed rows; "the same index" failed none, because the replay uses the sketch's own index. Depth is what turns "usually close" into "close with probability 1 − δ".
3. **An unsigned remainder for the index.** `h % w` on a signed `long` is negative half the time: `ArrayIndexOutOfBoundsException` in 9 tests and 1,948 runs. `Long.remainderUnsigned` (or `Math.floorMod`) is always in range.
4. **Conservative update raises, never lowers.** Writing (estimate + c) into every counter overwrites counters that other items had raised higher, so those items become underestimated: tests 7 and 10, 723 runs (a heavy key with a true count of 5,105 read as 46).
5. **Merge is a sum, and only of sketches with the same w, d and seed.** The max of two tables undercounts an item split across both streams: test 8, 1,985 runs. Without the shape check, tables of different shapes add up to nonsense; only test 9 caught it, because every random run merges equal shapes.
6. **The total counts amounts, not calls.** With counts, `total` is the ε N of the guarantee; counting calls made it 472 instead of 3,098 in the first failing run: test 2, 1,992 runs.
7. **w = ⌈e / ε⌉.** With 1 / ε the table is 2.7 times narrower than the guarantee needs: only test 4 caught it, and no random run (they pick w directly).
8. **A held key gets its new estimate.** Ignoring the update for a key already in the top-k leaves it at its first estimate, and a later key overtakes it: test 12 (`[w=4, z=3, y=2]` instead of `[x=6, w=4, z=3]`), 1,231 runs.
9. **The heap's root is the weakest.** With the strongest at the root, every newcomer evicts the leader: tests 10 to 12, 1,404 runs.
10. **Ties are broken by key, the same way everywhere.** Keeping the old key on an equal estimate gives a different, order-dependent answer: test 11, and 27 random runs where a tie with the weakest decided the list.
- **Harmless:** the minimum with `IntStream.min`, a different odd multiplier for the row indexes, `add(x, c)` as c calls of `add(x, 1)` (also with conservative update: by hand, raising rows to max(r, m + 1) c times gives max(r, m + c)), and the conservative raise written with an `if`. Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the sketch, the top-k, the 12 tests, the mutants, the model check and the error experiments, in one file.
>
> **Picture:** the hall's whole rulebook, with its audit attached.

```java
import java.util.*;
import java.util.function.*;

public class CmsLab {                                                           // Count-Min sketch with conservative update, merge and a top-k tracker: 12 tests, mutants, a 2,000-seed model check
    static long fnv(String s) { long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return h; }   // FNV-1a, 64 bits
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }       // SplitMix64 finaliser
    static class Cms implements Cloneable {
        final int w, d; final long seed; final boolean conservative; long[][] t; long total;
        Cms(int w, int d, long seed, boolean conservative) {
            if (w < 1 || d < 1) throw new IllegalArgumentException("w and d must be at least 1");
            this.w = w; this.d = d; this.seed = seed; this.conservative = conservative; t = new long[d][w];
        }
        static int widthFor(double eps) { return (int) Math.ceil(Math.E / eps); }                 // error at most eps * total ...
        static int depthFor(double delta) { return (int) Math.ceil(Math.log(1 / delta)); }        // ... with probability at least 1 - delta
        long hash(String s) { return mix(fnv(s) ^ seed); }
        int index(int row, long h) { return (int) Long.remainderUnsigned(mix(h + (row + 1) * 0x9E3779B97F4A7C15L), w); }   // one 64-bit hash, re-mixed per row
        void add(String s, long c) {
            if (c <= 0) throw new IllegalArgumentException("count must be positive");
            long h = hash(s); total += c;
            if (!conservative) { for (int i = 0; i < d; i++) t[i][index(i, h)] += c; return; }
            long target = estimateOf(h) + c;                                     // conservative: raise each row only as far as the new minimum needs
            for (int i = 0; i < d; i++) { int j = index(i, h); t[i][j] = raise(t[i][j], target); }
        }
        long raise(long cell, long target) { return Math.max(cell, target); }
        long estimate(String s) { return estimateOf(hash(s)); }
        long estimateOf(long h) { long m = Long.MAX_VALUE; for (int i = 0; i < d; i++) m = Math.min(m, t[i][index(i, h)]); return m; }
        Cms merge(Cms o) {
            if (o.w != w || o.d != d || o.seed != seed) throw new IllegalArgumentException("different shape or seed");
            Cms u = blank(); u.total = total + o.total;
            for (int i = 0; i < d; i++) for (int j = 0; j < w; j++) u.t[i][j] = combine(t[i][j], o.t[i][j]);
            return u;
        }
        Cms blank() {                                                           // an empty sketch of the same kind: same shape, seed and hash functions
            try { Cms u = (Cms) clone(); u.t = new long[d][w]; u.total = 0; return u; } catch (CloneNotSupportedException e) { throw new AssertionError(e); }
        }
        long combine(long a, long b) { return a + b; }
    }
    static class TopK {                                                         // the k keys with the largest estimates seen so far: a min-heap by (estimate, then key descending) plus a map
        final int k; final Cms cms; final Map<String, Long> best = new HashMap<>();
        final PriorityQueue<String> heap;
        TopK(int k, Cms cms) { this.k = k; this.cms = cms; heap = new PriorityQueue<>(order()); }
        Comparator<String> order() { return (a, b) -> { int c = Long.compare(best.get(a), best.get(b)); return c != 0 ? c : b.compareTo(a); }; }   // the root is the weakest
        void add(String s, long c) {
            cms.add(s, c); long e = cms.estimate(s);
            if (best.containsKey(s)) { heap.remove(s); best.put(s, e); heap.add(s); return; }        // re-insert so the heap sees the new estimate
            if (heap.size() < k) { best.put(s, e); heap.add(s); return; }
            String weakest = heap.peek(); long we = best.get(weakest);
            if (beats(e, s, we, weakest)) { heap.poll(); best.remove(weakest); best.put(s, e); heap.add(s); }
        }
        boolean beats(long e, String s, long we, String weakest) { return e > we || (e == we && s.compareTo(weakest) < 0); }
        List<String> top() {
            List<String> l = new ArrayList<>(best.keySet());
            l.sort((a, b) -> { int c = Long.compare(best.get(b), best.get(a)); return c != 0 ? c : a.compareTo(b); });
            List<String> out = new ArrayList<>(); for (String s : l) out.add(s + "=" + best.get(s)); return out;
        }
    }

    static class Kit { Cms cms(int w, int d, long seed, boolean cu) { return new Cms(w, d, seed, cu); } TopK topk(int k, Cms c) { return new TopK(k, c); } }
    static final Kit REAL = new Kit();
    static final Map<String, Kit> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static Kit cms(BiFunction<int[], Object[], Cms> f) { return new Kit() { Cms cms(int w, int d, long seed, boolean cu) { return f.apply(new int[] { w, d }, new Object[] { seed, cu }); } }; }
    static Kit top(BiFunction<Integer, Cms, TopK> f) { return new Kit() { TopK topk(int k, Cms c) { return f.apply(k, c); } }; }
    static {
        MUTANTS.put("estimate is the max over rows, not the min", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { long estimateOf(long h) { long m = 0; for (int i = 0; i < d; i++) m = Math.max(m, t[i][index(i, h)]); return m; } }));
        MUTANTS.put("estimate reads row 0 only", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { long estimateOf(long h) { return t[0][index(0, h)]; } }));
        MUTANTS.put("every row uses the same index", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { int index(int row, long h) { return (int) Long.remainderUnsigned(mix(h + 0x9E3779B97F4A7C15L), w); } }));
        MUTANTS.put("index with % on a signed long", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { int index(int row, long h) { return (int) (mix(h + (row + 1) * 0x9E3779B97F4A7C15L) % w); } }));
        MUTANTS.put("conservative update overwrites with min + c", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { long raise(long cell, long target) { return target; } }));
        MUTANTS.put("merge takes the max, not the sum", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { long combine(long a, long b) { return Math.max(a, b); } }));
        MUTANTS.put("merge without the shape and seed check", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { Cms merge(Cms x) { Cms u = blank(); u.total = total + x.total;
            for (int i = 0; i < d; i++) for (int j = 0; j < w; j++) u.t[i][j] = t[i][j] + (i < x.d && j < x.w ? x.t[i][j] : 0); return u; } }));
        MUTANTS.put("total counts adds, not amounts", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { void add(String s, long c) { super.add(s, c); total -= c - 1; } }));
        MUTANTS.put("width 1 / eps instead of e / eps", new Kit() { Cms cms(int w, int d, long seed, boolean cu) { return new Cms(w, d, seed, cu); } int width(double eps) { return (int) Math.ceil(1 / eps); } });
        MUTANTS.put("top-k ignores a new estimate for a key it holds", top((k, c) -> new TopK(k, c) { void add(String s, long n) { if (best.containsKey(s)) { cms.add(s, n); return; } super.add(s, n); } }));
        MUTANTS.put("top-k heap with the strongest at the root", top((k, c) -> new TopK(k, c) { Comparator<String> order() { return super.order().reversed(); } }));
        MUTANTS.put("top-k keeps the old key on a tie", top((k, c) -> new TopK(k, c) { boolean beats(long e, String s, long we, String weakest) { return e > we; } }));
        HARMLESS.put("min over rows with a stream", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { long estimateOf(long h) { return java.util.stream.IntStream.range(0, d).mapToLong(i -> t[i][index(i, h)]).min().getAsLong(); } }));
        HARMLESS.put("a different odd multiplier per row", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { int index(int row, long h) { return (int) Long.remainderUnsigned(mix(h + (row + 1) * 0xC2B2AE3D27D4EB4FL), w); } }));
        HARMLESS.put("add(x, c) as c calls of add(x, 1)", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { void add(String s, long c) { if (c <= 0) throw new IllegalArgumentException(); for (long i = 0; i < c; i++) super.add(s, 1); } }));
        HARMLESS.put("conservative raise written with an if", cms((wd, o) -> new Cms(wd[0], wd[1], (long) o[0], (boolean) o[1]) { long raise(long cell, long target) { if (cell < target) return target; return cell; } }));
    }
    static int width(Kit kit, double eps) { try { return (int) kit.getClass().getDeclaredMethod("width", double.class).invoke(kit, eps); } catch (NoSuchMethodException e) { return Cms.widthFor(eps); } catch (Exception e) { throw new RuntimeException(e); } }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) { String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); } expect(name, got == null, got); }
    static String[] zipf(long seed, int n, int universe, double s) {           // a skewed stream: key i with weight 1 / (i + 1)^s
        double[] cdf = new double[universe]; double z = 0; for (int i = 0; i < universe; i++) { z += 1 / Math.pow(i + 1, s); cdf[i] = z; }
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); String[] out = new String[n];
        for (int i = 0; i < n; i++) { double u = r.nextDouble() * z; int j = Arrays.binarySearch(cdf, u); out[i] = "k" + (j < 0 ? -j - 1 : j); }
        return out;
    }
    static Map<String, Long> exact(String[] xs) { Map<String, Long> m = new HashMap<>(); for (String x : xs) m.merge(x, 1L, Long::sum); return m; }
    static void suite(Kit kit) {
        test("1 an empty sketch estimates 0", () -> { Cms c = kit.cms(100, 4, 1, false); return c.estimate("x") == 0 && c.estimate("") == 0 ? null : "" + c.estimate("x"); });
        test("2 add(x, 5) then add(x, 2) estimates 7 in a wide sketch", () -> { Cms c = kit.cms(1_000, 4, 1, false); c.add("x", 5); c.add("x", 2); return c.estimate("x") == 7 && c.total == 7 ? null : c.estimate("x") + ", total " + c.total; });
        test("3 counts of 0 or below are refused", () -> { Cms c = kit.cms(10, 2, 1, false); int ok = 0; for (long n : new long[] { 0, -1 }) try { c.add("x", n); } catch (IllegalArgumentException e) { ok++; } return ok == 2 ? null : ok + " of 2 refused"; });
        test("4 eps 0.001, delta 0.01 -> w 2,719, d 5", () -> { int w = width(kit, 0.001), d = Cms.depthFor(0.01); return w == 2_719 && d == 5 ? null : w + ", " + d; });
        test("5 never below the true count: 200,000 Zipf adds, w 272, d 4", () -> { Cms c = kit.cms(272, 4, 7, false); String[] xs = zipf(5, 200_000, 50_000, 1.1); for (String x : xs) c.add(x, 1);
            for (var e : exact(xs).entrySet()) if (c.estimate(e.getKey()) < e.getValue()) return e.getKey() + ": " + c.estimate(e.getKey()) + " < " + e.getValue(); return null; });
        test("6 at most delta of the keys over by more than eps * total (eps 0.01, delta 0.05)", () -> { Cms c = kit.cms(width(kit, 0.01), Cms.depthFor(0.05), 3, false); String[] xs = zipf(6, 100_000, 20_000, 1.0); for (String x : xs) c.add(x, 1);
            Map<String, Long> ex = exact(xs); long over = ex.entrySet().stream().filter(e -> c.estimate(e.getKey()) - e.getValue() > 0.01 * c.total).count(); return c.total == 100_000 && over <= 0.05 * ex.size() ? null : over + " of " + ex.size() + " keys, total " + c.total; });
        test("7 conservative update: never below the true count, never above plain", () -> { Cms p = kit.cms(200, 3, 9, false), q = kit.cms(200, 3, 9, true); String[] xs = zipf(7, 50_000, 10_000, 1.0); for (String x : xs) { p.add(x, 1); q.add(x, 1); }
            for (var e : exact(xs).entrySet()) { long a = p.estimate(e.getKey()), b = q.estimate(e.getKey()); if (b < e.getValue() || b > a) return e.getKey() + ": true " + e.getValue() + ", cu " + b + ", plain " + a; } return null; });
        test("8 merge equals the sketch of both streams", () -> { Cms a = kit.cms(300, 4, 2, false), b = kit.cms(300, 4, 2, false), all = kit.cms(300, 4, 2, false);
            String[] xs = zipf(8, 20_000, 5_000, 1.0); for (int i = 0; i < xs.length; i++) { (i % 3 == 0 ? a : b).add(xs[i], 1 + i % 4); all.add(xs[i], 1 + i % 4); }
            Cms u = a.merge(b); return Arrays.deepEquals(u.t, all.t) && u.total == all.total ? null : "tables or totals differ"; });
        test("9 merge refuses a different width, depth or seed", () -> { Cms a = kit.cms(100, 3, 1, false); int ok = 0;
            for (Cms o : new Cms[] { kit.cms(101, 3, 1, false), kit.cms(100, 4, 1, false), kit.cms(100, 3, 2, false) }) try { a.merge(o); } catch (IllegalArgumentException e) { ok++; } return ok == 3 ? null : ok + " of 3 refused"; });
        test("10 top-10 of 300,000 Zipf adds finds the true top 10 (w 2,719, d 5)", () -> { TopK t = kit.topk(10, kit.cms(2_719, 5, 4, true)); String[] xs = zipf(10, 300_000, 100_000, 1.1); for (String x : xs) t.add(x, 1);
            List<String> want = exact(xs).entrySet().stream().sorted((p, q) -> Long.compare(q.getValue(), p.getValue())).limit(10).map(Map.Entry::getKey).sorted().toList();
            List<String> got = t.top().stream().map(s -> s.substring(0, s.indexOf('='))).sorted().toList(); return got.equals(want) ? null : got + " vs " + want; });
        test("11 top-2 order: counts descending, ties by key; a tie with the weakest goes to the smaller key", () -> { TopK t = kit.topk(2, kit.cms(1_000, 4, 1, false)); t.add("b", 5); t.add("c", 3); t.add("a", 3);
            return t.top().equals(List.of("b=5", "a=3")) ? null : t.top().toString(); });
        test("12 a key already held is updated, not duplicated, and order follows", () -> { TopK t = kit.topk(3, kit.cms(1_000, 4, 1, false)); t.add("x", 1); t.add("y", 2); t.add("z", 3); t.add("x", 5); t.add("w", 4);
            return t.top().equals(List.of("x=6", "w=4", "z=3")) ? null : t.top().toString(); });
    }
    static int failsOf(Kit kit) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(kit); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    static String randomRun(Kit kit, long seed, double[] st) {                  // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int w = 1 + r.nextInt(64), d = 1 + r.nextInt(6), U = 1 + r.nextInt(r.nextBoolean() ? 20 : 2_000), k = 1 + r.nextInt(5); boolean cu = r.nextBoolean(); long sd = r.nextInt(3);
            Cms a = kit.cms(w, d, sd, cu), b = kit.cms(w, d, sd, cu); TopK tk = kit.topk(k, kit.cms(w, d, sd, cu));
            Map<String, Long> inA = new HashMap<>(), inB = new HashMap<>(); List<String> keysA = new ArrayList<>(); List<Long> cntA = new ArrayList<>(), cntB = new ArrayList<>(); List<String> keysB = new ArrayList<>();
            for (int op = 0, n = 1 + r.nextInt(1_500); op < n; op++) {
                String s = "u" + r.nextInt(U); long c = r.nextInt(4) == 0 ? 1 + r.nextInt(50) : 1;
                if (r.nextInt(3) == 0) { b.add(s, c); inB.merge(s, c, Long::sum); keysB.add(s); cntB.add(c); } else { a.add(s, c); inA.merge(s, c, Long::sum); keysA.add(s); cntA.add(c); tk.add(s, c); }
            }
            Cms u = a.merge(b);
            long[][] ra = replay(a, keysA, cntA, cu), rb = replay(a, keysB, cntB, cu), ru = new long[d][w];
            for (int i = 0; i < d; i++) for (int j = 0; j < w; j++) ru[i][j] = ra[i][j] + rb[i][j];
            Map<String, Long> all = new HashMap<>(inA); inB.forEach((x, c) -> all.merge(x, c, Long::sum));
            for (Object[] c : new Object[][] { { a, ra, inA, "a" }, { b, rb, inB, "b" }, { u, ru, all, "merge" } }) {
                Cms s = (Cms) c[0]; long[][] want = (long[][]) c[1]; @SuppressWarnings("unchecked") Map<String, Long> ex = (Map<String, Long>) c[2];
                if (!Arrays.deepEquals(s.t, want)) return c[3] + ": table differs from a slow replay";
                long tot = ex.values().stream().mapToLong(Long::longValue).sum(); if (s.total != tot) return c[3] + ": total " + s.total + ", want " + tot;
                for (var e : ex.entrySet()) {
                    long est = s.estimate(e.getKey()), slow = Long.MAX_VALUE; long h = a.hash(e.getKey());
                    for (int i = 0; i < d; i++) slow = Math.min(slow, want[i][a.index(i, h)]);
                    if (est != slow) return c[3] + ": estimate " + est + ", min of the replayed rows " + slow;
                    if (est < e.getValue()) return c[3] + ": estimate " + est + " below the true " + e.getValue();
                }
            }
            List<String> wantTop = slowTop(a, keysA, cntA, k, cu); if (!tk.top().equals(wantTop)) return "top-k " + tk.top() + ", slow " + wantTop;
            if (st != null) for (var e : all.entrySet()) { long over = u.estimate(e.getKey()) - e.getValue(); st[cu ? 1 : 0] += over; st[cu ? 3 : 2]++; }
            return null;
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }
    static long[][] replay(Cms shape, List<String> keys, List<Long> cnt, boolean cu) {   // the table rebuilt from the log, written again without the class's add
        long[][] t = new long[shape.d][shape.w];
        for (int q = 0; q < keys.size(); q++) {
            long h = shape.hash(keys.get(q)); int[] at = new int[shape.d]; for (int i = 0; i < shape.d; i++) at[i] = shape.index(i, h);
            long lo = Long.MAX_VALUE; for (int i = 0; i < shape.d; i++) lo = Math.min(lo, t[i][at[i]]);
            for (int i = 0; i < shape.d; i++) t[i][at[i]] = cu ? Math.max(t[i][at[i]], lo + cnt.get(q)) : t[i][at[i]] + cnt.get(q);
        }
        return t;
    }
    static List<String> slowTop(Cms shape, List<String> keys, List<Long> cnt, int k, boolean cu) {   // the same rule with a sorted list instead of a heap
        long[][] t = new long[shape.d][shape.w]; List<String> held = new ArrayList<>(); Map<String, Long> v = new HashMap<>();
        for (int q = 0; q < keys.size(); q++) {
            String s = keys.get(q); long h = shape.hash(s); int[] at = new int[shape.d]; for (int i = 0; i < shape.d; i++) at[i] = shape.index(i, h);
            long lo = Long.MAX_VALUE; for (int i = 0; i < shape.d; i++) lo = Math.min(lo, t[i][at[i]]);
            for (int i = 0; i < shape.d; i++) t[i][at[i]] = cu ? Math.max(t[i][at[i]], lo + cnt.get(q)) : t[i][at[i]] + cnt.get(q);
            long e = Long.MAX_VALUE; for (int i = 0; i < shape.d; i++) e = Math.min(e, t[i][at[i]]);
            if (!held.contains(s) && held.size() == k) {
                String weak = held.get(0); for (String x : held) if (v.get(x) < v.get(weak) || (v.get(x).equals(v.get(weak)) && x.compareTo(weak) > 0)) weak = x;
                if (e > v.get(weak) || (e == v.get(weak) && s.compareTo(weak) < 0)) { held.remove(weak); v.remove(weak); } else continue;
            }
            if (!held.contains(s)) held.add(s); v.put(s, e);
        }
        held.sort((x, y) -> !v.get(x).equals(v.get(y)) ? Long.compare(v.get(y), v.get(x)) : x.compareTo(y));
        List<String> out = new ArrayList<>(); for (String s : held) out.add(s + "=" + v.get(s)); return out;
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            System.out.printf("  %-48s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        double[] st = new double[4]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (w 1-64, d 1-6, plain or conservative, 1-1,500 adds split over two sketches, merged, and a top-k): real design fails %d of 2,000%n", realBad);
        System.out.printf("  mean overestimate per key in the merged sketches: plain %.2f, conservative %.2f%n", st[0] / st[2], st[1] / st[3]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-48s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        System.out.println("error on 1,000,000 Zipf adds (s 1.1, 200,000 keys), eps * total = the bound for w = e / eps:");
        String[] xs = zipf(76, 1_000_000, 200_000, 1.1); Map<String, Long> ex = exact(xs);
        for (int w : new int[] { 272, 2_719, 27_183 }) for (boolean cu : new boolean[] { false, true }) {
            Cms c = new Cms(w, 5, 11, cu); for (String x : xs) c.add(x, 1);
            long worst = 0, exactN = 0, overBound = 0; double sum = 0, eps = Math.E / w;
            for (var e : ex.entrySet()) { long o = c.estimate(e.getKey()) - e.getValue(); sum += o; worst = Math.max(worst, o); if (o == 0) exactN++; if (o > eps * c.total) overBound++; }
            System.out.printf("  w %,6d d 5 %-12s %,9d bytes: eps*total %,7.0f; mean over %,9.2f, worst %,6d; exact %5.1f%% of %,d keys; over the bound %d%n", w, cu ? "conservative" : "plain", (long) w * 5 * 8, eps * c.total, sum / ex.size(), worst, 100.0 * exactN / ex.size(), ex.size(), overBound);
        }
        List<Map.Entry<String, Long>> trueTop = ex.entrySet().stream().sorted((p, q) -> !p.getValue().equals(q.getValue()) ? Long.compare(q.getValue(), p.getValue()) : p.getKey().compareTo(q.getKey())).limit(10).toList();
        for (int w : new int[] { 272, 2_719 }) {
            TopK t = new TopK(10, new Cms(w, 5, 11, true)); for (String x : xs) t.add(x, 1);
            Set<String> want = new HashSet<>(); trueTop.forEach(e -> want.add(e.getKey())); long hit = t.top().stream().filter(s -> want.contains(s.substring(0, s.indexOf('=')))).count();
            System.out.printf("  top-10 with w %,5d (conservative): %d of the true top 10; reported %s%n", w, hit, t.top().subList(0, 3));
        }
        System.out.printf("  true top 3: %s%n", trueTop.subList(0, 3));
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 an empty sketch estimates 0
  PASS 2 add(x, 5) then add(x, 2) estimates 7 in a wide sketch
  PASS 3 counts of 0 or below are refused
  PASS 4 eps 0.001, delta 0.01 -> w 2,719, d 5
  PASS 5 never below the true count: 200,000 Zipf adds, w 272, d 4
  PASS 6 at most delta of the keys over by more than eps * total (eps 0.01, delta 0.05)
  PASS 7 conservative update: never below the true count, never above plain
  PASS 8 merge equals the sketch of both streams
  PASS 9 merge refuses a different width, depth or seed
  PASS 10 top-10 of 300,000 Zipf adds finds the true top 10 (w 2,719, d 5)
  PASS 11 top-2 order: counts descending, ties by key; a tie with the weakest goes to the smaller key
  PASS 12 a key already held is updated, not duplicated, and order follows
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  estimate is the max over rows, not the min       killed by 3 tests | random runs: fails 1,489 of 2,000; first: seed 1: a: table differs from a slow replay
  estimate reads row 0 only                        killed by 1 test  | random runs: fails 1,374 of 2,000; first: seed 2: a: estimate 10, min of the replayed rows 7
  every row uses the same index                    killed by 1 test  | random runs: fails     0 of 2,000; first: -
  index with % on a signed long                    killed by 9 tests | random runs: fails 1,948 of 2,000; first: seed 1: ArrayIndexOutOfBoundsException
  conservative update overwrites with min + c      killed by 2 tests | random runs: fails   723 of 2,000; first: seed 1: a: table differs from a slow replay
  merge takes the max, not the sum                 killed by 1 test  | random runs: fails 1,985 of 2,000; first: seed 1: merge: table differs from a slow replay
  merge without the shape and seed check           killed by 1 test  | random runs: fails     0 of 2,000; first: -
  total counts adds, not amounts                   killed by 1 test  | random runs: fails 1,992 of 2,000; first: seed 1: a: total 472, want 3098
  width 1 / eps instead of e / eps                 killed by 1 test  | random runs: fails     0 of 2,000; first: -
  top-k ignores a new estimate for a key it holds  killed by 1 test  | random runs: fails 1,231 of 2,000; first: seed 1: top-k [u7=494, u4=414, u2=369, u6=369, u3=348], slow [u7=556, u4=425, u2=409, u6=399, u3=382]
  top-k heap with the strongest at the root        killed by 3 tests | random runs: fails 1,404 of 2,000; first: seed 1: top-k [u7=556, u2=409, u0=347, u5=338, u1=242], slow [u7=556, u4=425, u2=409, u6=399, u3=382]
  top-k keeps the old key on a tie                 killed by 1 test  | random runs: fails    27 of 2,000; first: seed 38: top-k [u75=1], slow [u1010=1]
  12/12 mutants killed
random runs (w 1-64, d 1-6, plain or conservative, 1-1,500 adds split over two sketches, merged, and a top-k): real design fails 0 of 2,000
  mean overestimate per key in the merged sketches: plain 423.11, conservative 325.05
variants that look like bugs but never broke a random run (tests they fail are shown):
  min over rows with a stream                      0 failing tests, fails 0 of 2,000
  a different odd multiplier per row               0 failing tests, fails 0 of 2,000
  add(x, c) as c calls of add(x, 1)                0 failing tests, fails 0 of 2,000
  conservative raise written with an if            0 failing tests, fails 0 of 2,000
error on 1,000,000 Zipf adds (s 1.1, 200,000 keys), eps * total = the bound for w = e / eps:
  w    272 d 5 plain           10,880 bytes: eps*total   9,994; mean over  1,244.58, worst  6,167; exact   0.0% of 88,149 keys; over the bound 0
  w    272 d 5 conservative    10,880 bytes: eps*total   9,994; mean over    707.29, worst  2,866; exact   0.1% of 88,149 keys; over the bound 0
  w  2,719 d 5 plain          108,760 bytes: eps*total   1,000; mean over     69.40, worst    375; exact   0.0% of 88,149 keys; over the bound 0
  w  2,719 d 5 conservative   108,760 bytes: eps*total   1,000; mean over     38.13, worst    219; exact   1.0% of 88,149 keys; over the bound 0
  w 27,183 d 5 plain        1,087,320 bytes: eps*total     100; mean over      2.14, worst     32; exact  18.0% of 88,149 keys; over the bound 0
  w 27,183 d 5 conservative 1,087,320 bytes: eps*total     100; mean over      0.83, worst     24; exact  44.4% of 88,149 keys; over the bound 0
  top-10 with w   272 (conservative): 10 of the true top 10; reported [k0=130963, k1=61111, k2=39099]
  top-10 with w 2,719 (conservative): 10 of the true top 10; reported [k0=130963, k1=61111, k2=39099]
  true top 3: [k0=130963, k1=61111, k2=39099]
```

- **The real design:** 12 of 12 tests passed and 0 of 2,000 random runs failed, so every table matched a slow replay, every estimate was the minimum of its replayed counters and never below the truth, and every top-k list matched the sorted-list version. In those small, crowded random sketches the mean overestimate of a merged sketch was 423.11 per key with plain update and 325.05 with conservative update.
- **The error table:** 1,000,000 adds from a Zipf distribution (exponent 1.1) over 200,000 keys, of which 88,149 appeared, with d = 5:
  - **w = 272 (ε = 0.01, 10,880 bytes):** ε N = 9,994; the mean overestimate was 1,244.58 plain and 707.29 conservative, the worst 6,167 and 2,866.
  - **w = 2,719 (ε = 0.001, 108,760 bytes):** ε N = 1,000; mean 69.40 and 38.13, worst 375 and 219.
  - **w = 27,183 (ε = 0.0001, 1,087,320 bytes):** ε N = 100; mean 2.14 and 0.83, worst 32 and 24; 18.0% of the keys were exact with plain update and 44.4% with conservative.
  - **No key was over the bound** in any of the six, where up to δ ≈ 0.7% (d = 5) would be allowed. The bound is a worst case; this skewed stream stayed well inside it, with the worst key at 62%, 38% and 32% of ε N (plain update, by hand).
  - **Conservative update cut the mean overestimate by 43% to 61%** here (by hand, 707.29 / 1,244.58 = 0.57, 38.13 / 69.40 = 0.55, 0.83 / 2.14 = 0.39).
- **Top-10:** with w = 272 and with w = 2,719 (conservative), the tracker found all 10 of the true top 10, and its top 3 counts equalled the true ones (130,963, 61,111 and 39,099). Those counts are several times ε N even at w = 272 (9,994).

## 8. How the built-in pieces work inside
> **In one line:** a few JDK methods do the work.
>
> **Picture:** the hall clerk's tools.

- **`Long.remainderUnsigned(h, w)`:** treats h as an unsigned 64-bit number, so the index is in [0, w); `h % w` keeps the sign of h.
- **`PriorityQueue<String>` with a comparator over a `HashMap`:** the heap orders keys by their current estimate. Changing a key's estimate while it is in the heap would break the heap, so `add` removes the key first (`remove(Object)` is O(k), fine for small k) and re-inserts it after updating the map.
- **`Object.clone()`:** a shallow copy that keeps the runtime class, so `blank()` returns a sketch of the same kind; the table is then replaced, because a shallow copy would share it.
- **`Math.ceil(Math.E / eps)` and `Math.ceil(Math.log(1 / delta))`:** the sizing; `Math.log` is the natural log, as the bound needs.
- **`com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes()`** (in the timed program): bytes allocated by this thread, unaffected by other threads or by the garbage collector's timing.

## 9. Dry run of three tests
> **In one line:** follow the numbers by hand.
>
> **Picture:** the hall clerk showing the working on a whiteboard.

- **Test 2, add(x, 5) then add(x, 2) at w = 1,000, d = 4:** x's four counters become 5, then 7, and nothing else was added, so the minimum is 7 and the total is 7. "Total counts adds" gave a total of 2.
- **Test 4, ε = 0.001, δ = 0.01:** e / 0.001 = 2,718.28, rounded up to 2,719; ln(100) = 4.61, rounded up to 5.
- **Test 11, top-2 with b = 5, c = 3, a = 3:** b and c are held; a arrives with estimate 3, equal to the weakest (c). With ties broken by key, a < c, so a replaces c and the list is `[b=5, a=3]`. Keeping the old key on a tie gives `[b=5, c=3]`.

## 10. Concurrency and time: the cost of a sketch, timed
> **In one line:** an add is d hashes and d memory touches; conservative update adds a read pass; memory is fixed.
>
> **Picture:** the clerk's speed with the tally boards against a clerk who keeps a ledger page per visitor.

```java
import java.lang.management.*; import java.util.*; import java.util.function.*;

public class CmsTimed {                                                         // the cost of add and estimate, plain vs conservative, against an exact HashMap; times change every run
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    static long allocated() { return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes(); }
    public static void main(String[] a) {
        String[] xs = CmsLab.zipf(76, 1_000_000, 200_000, 1.1); int n = xs.length;
        double plain = median(() -> { CmsLab.Cms c = new CmsLab.Cms(2_719, 5, 11, false); long t0 = System.nanoTime(); for (String x : xs) c.add(x, 1); sink += c.total; return (System.nanoTime() - t0) / (double) n; });
        double cons = median(() -> { CmsLab.Cms c = new CmsLab.Cms(2_719, 5, 11, true); long t0 = System.nanoTime(); for (String x : xs) c.add(x, 1); sink += c.total; return (System.nanoTime() - t0) / (double) n; });
        double map = median(() -> { HashMap<String, Long> m = new HashMap<>(); long t0 = System.nanoTime(); for (String x : xs) m.merge(x, 1L, Long::sum); sink += m.size(); return (System.nanoTime() - t0) / (double) n; });
        CmsLab.Cms c = new CmsLab.Cms(2_719, 5, 11, true); for (String x : xs) c.add(x, 1);
        double est = median(() -> { long t0 = System.nanoTime(); long s = 0; for (String x : xs) s += c.estimate(x); sink += s; return (System.nanoTime() - t0) / (double) n; });
        double top = median(() -> { CmsLab.TopK t = new CmsLab.TopK(10, new CmsLab.Cms(2_719, 5, 11, true)); long t0 = System.nanoTime(); for (String x : xs) t.add(x, 1); sink += t.top().size(); return (System.nanoTime() - t0) / (double) n; });
        long b0 = allocated(); HashMap<String, Long> m = new HashMap<>(); for (String x : xs) m.merge(x, 1L, Long::sum); long mapBytes = allocated() - b0; sink += m.size();
        System.out.printf("1,000,000 Zipf adds (88,149 distinct keys): plain %5.1f ns per add, conservative %5.1f ns, HashMap.merge %5.1f ns%n", plain, cons, map);
        System.out.printf("estimate %5.1f ns; top-10 tracker add (conservative sketch + heap) %5.1f ns%n", est, top);
        System.out.printf("memory: sketch 108,760 bytes of counters; HashMap counting allocated %5.1f MB (entries, table resizes, boxed Longs)%n", mapBytes / 1e6);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
1,000,000 Zipf adds (88,149 distinct keys): plain  24.6 ns per add, conservative  41.1 ns, HashMap.merge  49.6 ns
estimate  25.7 ns; top-10 tracker add (conservative sketch + heap)  92.1 ns
memory: sketch 108,760 bytes of counters; HashMap counting allocated  18.7 MB (entries, table resizes, boxed Longs)
```

- **Over 7 runs:** an add took 24.1–30.4 ns plain, 38.0–48.4 ns conservative (it reads the d counters first, then raises them) and 45.7–53.2 ns with `HashMap.merge`; an estimate took 25.7–31.4 ns; a top-10 tracker add (conservative sketch, estimate and heap) took 92.1–118.1 ns.
- **Memory:** the sketch is 108,760 bytes of counters, fixed; counting the same stream exactly in a `HashMap<String, Long>` allocated 18.7 MB (entries, table resizes and boxed `Long` counts), and it grows with the number of distinct keys. For 88,149 keys a map is fine; the sketch is for millions of keys, for many counters at once, or for summaries that must merge.
- **For concurrency:** plain update is commutative, so threads can share the table with `AtomicLongArray.addAndGet` per counter, or keep a sketch per thread and merge them, which is exact. Conservative update reads and then writes, so concurrent adds can interleave; each counter must be raised with a compare-and-set loop to max(current, target), and an add's target may be computed from a slightly stale minimum, which still never underestimates. The top-k heap needs a lock or a single writer.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes for each common follow-up question.
>
> **Picture:** the hall's next requests.

- **Sliding windows:** a sketch per minute, merged for the last hour, dropping the oldest (merge is a sum, so it is exact).
- **Deletes:** plain Count-Min allows negative updates (the "turnstile" model, as I know it) as long as the final counts are non-negative; conservative update does not, because a counter it didn't raise can't be lowered correctly.
- **Count-Mean-Min:** subtract an estimate of the noise per row; useful when counts can be negative or data is not skewed (as I know it).
- **Cache admission:** TinyLFU, as I know it in Caffeine, keeps a small Count-Min sketch of 4-bit counters and halves all counters periodically to age old popularity.
- **Heavy hitters without a heap:** Misra–Gries or Space-Saving keep k counters directly, with a guaranteed error of N / k (as I know them).
- **Inner products and join sizes:** the sum over j of a[i][j] × b[i][j], minimised over rows, estimates the size of a join between two streams.

## 12. Common mistakes
> **In one line:** each of these appeared as a mutant today, or follows from the experiments.
>
> **Picture:** the hall's list of past miscounts.

1. **The maximum instead of the minimum** (a key of 5 estimated at 5,874).
2. **One effective row** (row 0 only, or the same index everywhere): the error bound still passed; only the top 10 caught it.
3. **A signed remainder for the index** (`ArrayIndexOutOfBoundsException` in 9 tests).
4. **A conservative update that overwrites** (a key of 5,105 read as 46).
5. **Merging with max, or across different shapes or seeds.**
6. **A total that counts calls** when adds carry counts.
7. **w = 1 / ε** (2.7 times too narrow).
8. **A top-k that doesn't update held keys, or a heap with the wrong root.**
9. **Ties broken differently in different places** (27 random runs).
10. **Expecting exact counts for light items:** at w = 2,719 almost no key was exact (0.0% plain, 1.0% conservative).
11. **Building a merged sketch with different hash functions** (my own first merge).

## 13. Every-corner checklist
> **In one line:** tick each before you say "done".
>
> **Picture:** the auditor's form.

- [ ] w = ⌈e / ε⌉ and d = ⌈ln(1 / δ)⌉ from the error you need (test 4).
- [ ] A well-mixed hash; a different index per row; an unsigned remainder.
- [ ] The minimum over rows; never below the truth (tests 5 and 6).
- [ ] Counts must be positive (test 3); total counts amounts (test 2).
- [ ] Conservative update raises to max(cell, estimate + c) (test 7).
- [ ] Merge = sum, same w, d, seed and hash functions (tests 8 and 9).
- [ ] Top-k: a min-heap with the weakest at the root, held keys updated, ties by key (tests 10 to 12).
- [ ] Concurrency: per-thread sketches merged, or atomic counters.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the hall's FAQ.

1. **Why the minimum?** Every counter holds the item's count plus collisions, which are never negative; the smallest has the fewest collisions.
2. **Where does ε N come from?** As I know the proof: in one row, the expected collision mass in x's counter is at most N / w; by Markov's inequality it exceeds e N / w = ε N with probability at most 1 / e, and d independent rows all exceeding it happen with probability e^−d = δ.
3. **Why is the error relative to N, not to the item?** A light item shares counters with heavy ones, so its error depends on everything else in the stream. Count-Min is accurate for heavy items and useless for light ones.
4. **What does conservative update do?** It raises an item's counters only as far as its new minimum needs, so counters gather less noise (43% to 61% less mean error here); the price is that deletes no longer work.
5. **How do you find the top 10?** A sketch for the counts and a min-heap of 10 keyed by estimate; a new item replaces the weakest when its estimate beats it.
6. **Count-Min vs Bloom filter?** A Bloom filter answers "seen or not" with bits; a counting Bloom filter or Count-Min answers "how often" with counters; Count-Min keeps d separate rows and takes the minimum.
7. **How do you merge sketches from 100 servers?** Add the tables, if they share w, d and hash functions; the sum is exactly the sketch of the combined stream.
8. **Memory for 0.1% error at 99%?** w = 2,719, d = 5: 13,595 counters, 108,760 bytes as longs, half that with 32-bit counters.

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the hall's incident log.

1. **"The top-10 list is full of unpopular items."** One effective row (the same hash for every row), or the maximum instead of the minimum; check that estimates equal the minimum over distinct rows.
2. **"Counts from merged sketches are lower than either server's."** Merging with max, or different seeds or hash functions; sum the tables and refuse mismatches.
3. **"Random crashes with ArrayIndexOutOfBoundsException."** A signed `%` on a 64-bit hash.
4. **"After switching to conservative update, some heavy items read too low."** The update overwrites instead of raising (decision 4).
5. **"A once-popular item stays in the top 10 forever."** No decay: use windows or periodic halving.
6. **"The leaderboard flickers between equal items."** Ties broken differently in the heap and in the report; break them the same way everywhere.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** d tally boards and the lowest tally.

- d × w counters; one index per row; estimate = min; never too low.
- w = ⌈e / ε⌉, d = ⌈ln(1 / δ)⌉: error ≤ ε N with probability 1 − δ.
- Conservative update: raise each counter to max(cell, estimate + c).
- Merge = sum of tables, same shape and hashes.
- Top-k: a min-heap with the weakest at the root, updated in place, ties by key.
