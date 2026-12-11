# Day 75: Design a HyperLogLog Cardinality Estimator (count distinct items in 12 KB with about 0.8% error: p bits of a 64-bit hash pick one of m registers, each keeps the longest run of leading zeros it has seen, the harmonic mean turns them into an estimate, linear counting fixes small counts, a sparse start saves memory, and merge is a register-wise max)

**Goal:**
- Design a **HyperLogLog** sketch: `add(item)` and `estimate()` of how many **distinct** items were added, in a fixed m registers of 6 bits, whatever the number of items. With p = 14 (m = 16,384 registers, 12,288 bytes), the standard error is **1.04 / √m = 0.81%**.
- Get the details right: which hash bits pick the register and which give the rank, the bias constant α, the **harmonic** mean, **linear counting** when registers are still empty, a **sparse** representation for small sketches, and **merge** = max per register (so sketches of shards combine exactly into the sketch of the union).
- Know what interviewers probe:
  - why the longest run of leading zeros says anything about a count;
  - why one register is not enough, and why m registers give 1.04 / √m;
  - why the harmonic mean and not the arithmetic mean;
  - what happens at small counts and how linear counting fixes it;
  - why merge is exact while intersection is not;
  - where it is used (as I know them: Redis `PFADD`/`PFCOUNT`/`PFMERGE` with p = 14, `APPROX_COUNT_DISTINCT` in BigQuery, Presto, Snowflake and Spark, and unique-visitor counts in analytics).
- Ready for: "Count unique visitors per page per day for 1 billion events", "How does Redis count unique items in 12 KB?", "Merge daily uniques into weekly uniques", "Why is HyperLogLog's error 1.04 / √m?", "Design APPROX_COUNT_DISTINCT".

**Run:** `java HllLab.java` on JDK 21 (about 10 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, four harmless variants, and the error and small-count experiments). The timed part: `javac HllLab.java HllTimed.java && java -Xmx2g HllTimed` (about 1 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `HllLab` printed the same output on 6 runs (md5 `76a83c76`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks p from 4 to 12 and a universe of 1 to 200 or 1 to 40,000 items, adds 1 to 3,000 random items, a third of them to sketch b and the rest to sketch a, and merges a and b.
  - **The ground truth** is a `HashSet` of the items added to each sketch and to both.
  - **Checked for a, b and the merge:**
    - every register equals a recount from the exact set of items: the top p bits of each item's hash pick the register, the first 1 among the other bits gives the rank, and the register holds the maximum;
    - the estimate equals a second, slow implementation of the formula written from the definitions (its own α table, `1.0 / (1L << r)`, its own linear-counting rule);
    - the estimate is 0 exactly when no item was added;
    - a sparse sketch never holds more than m / 4 entries.
  - The error of each merged estimate against the exact count is collected over all runs, not checked per run, because a random sketch can be several standard errors off by design.
- **What I simplified, on purpose:**
  - Items are strings, hashed with 64-bit FNV-1a and then the SplitMix64 finaliser (as I know them, two common public-domain mixes). Real implementations use Murmur3 (Redis, as I know it) or xxHash.
  - Registers are a `byte[]`, not packed into 6 bits. The sparse form is a `HashMap`, not the compressed, higher-precision list of HyperLogLog++ (as I know Google's paper), and I left out HLL++'s empirical bias correction (section 7 shows where it would help).
  - One thread. Section 10 says what a concurrent sketch needs.
- **Things I changed after a run:**
  - **Test 10 had a bug, not the sketch.** It rebuilt a second sketch from the same items to compare with, but that one had already gone dense, and calling `toDense()` on it threw `NullPointerException`. The test now compares the registers after the switch with a direct recount of the items.
  - **The model check first recounted with the real hash** instead of the sketch's own, so the "String.hashCode" variant failed all 2,000 runs, although it is a valid sketch with a different hash. The recount now uses the sketch's own hash function and recomputes index and rank itself, which still catches every index and rank mutant.
  - **One "harmless" variant was not harmless.** "α from the formula 0.7213 / (1 + 1.079 / m) for every m" differs from the table values at m = 16, 32 and 64, and failed 508 random runs against the slow formula. It really changes the estimate (by about 0.4% at m = 16, by hand), so I removed it from the harmless list and replaced it with "rank capped at 64 − p + 1 with `Math.min`", a change that really cannot alter any result.
  - **The first mutant carried a leftover override** that made `merge` return the sketch itself; I removed it, so it now differs from the real design only in its rank.

---

## 1. Words you need today
> **In one line:** a hash, m registers, a rank per item, and an estimate from all registers together.
>
> **Picture:** 16,384 people each flipping coins for the items they're handed and remembering only their longest run of tails before the first head. Long runs are rare, so the longest run anyone saw tells you roughly how many flips happened.

- **Cardinality:** the number of distinct items. Adding the same item twice changes nothing.
- **p, m:** the number of hash bits that pick a register, and m = 2^p registers.
- **Rank ρ:** the position of the first 1 bit in the remaining 64 − p bits of the hash, counting from 1. A random hash has rank r with probability 2^−r, so seeing rank r suggests about 2^r items in that register.
- **Register M[j]:** the largest rank seen among items whose hash picks register j. 6 bits are enough: the largest rank is 64 − p + 1.
- **Raw estimate:** E = α_m × m² / Σ_j 2^(−M[j]), the harmonic mean of the 2^M[j], times m, times a bias constant α_m (0.673 for m = 16, 0.697 for 32, 0.709 for 64, 0.7213 / (1 + 1.079 / m) above).
- **Linear counting:** when E ≤ 2.5 m and V registers are still 0, use m ln(m / V) instead. That is the expected count from the fraction of empty registers, like the Bloom filter count estimate of Day 74.
- **Standard error:** about 1.04 / √m relative error (as I know it, from Flajolet, Fusy, Gandouet and Meunier's 2007 paper).
- **Sparse representation:** while few registers are non-zero, store only (register, rank) pairs.
- **Merge:** M[j] = max(A[j], B[j]) gives exactly the sketch of A ∪ B.

## 2. Requirements
> **In one line:** a fixed few kilobytes per counter, an error you choose with p, and exact merges.
>
> **Picture:** the census office's promise: "we'll tell you how many different people came, within 1%, from one sheet of paper per district".

- **Functional:** `add(item)`, `estimate()`, `merge(other)` with the same p (refused otherwise), `isSparse()`.
- **Guarantees:**
  - Adding an item already added changes nothing; the order of adds doesn't matter (test 6, and every random run).
  - Merge equals the sketch of the union, register for register (test 7, and every random run).
  - Relative error near 1.04 / √m for large counts (tests 4 and 12; section 7's table), and close to exact for small counts (test 3; a mean absolute error of 0.905 items over 367 random runs with at most m / 10 items).
- **Not required:** listing the items, removing an item (a register can't forget), exact intersections.

## 3. Entities and responsibilities
> **In one line:** one sketch class with small overridable steps, and a kit that builds it.
>
> **Picture:** the coin-flipping people, the sheet they write on, and the office that adds up their sheets.

- **`Hll`:** p, m; `hash`, `index` (top p bits), `rank` (first 1 in the other bits); storage as `sparse` (a `HashMap<Integer, Integer>`) until it has more than `threshold()` = m / 4 entries, then `reg` (a `byte[m]`); `put` keeps the maximum; `estimate` with `alpha` and `small` (linear counting); `merge` with `combine` (max).
- **`Kit`:** the factory `hll(p)`. Each mutant and harmless variant is a `Kit` that replaces one small method.
- **The checker:** `suite` (12 tests), `randomRun` (the model check) and `slowEstimate` (the formula written again).

## 4. The flow
> **In one line:** hash, split, keep the maximum; to estimate, sum 2^−M over all registers.
>
> **Picture:** each person hears the item, flips (hashes), and updates their best run.

1. **Hash** the item to 64 bits: h = mix(FNV-1a(item)).
2. **Register:** j = h >>> (64 − p), the top p bits.
3. **Rank:** w = h << p (the other bits, moved to the top); r = numberOfLeadingZeros(w) + 1, or 64 − p + 1 if w = 0.
4. **Update:** M[j] = max(M[j], r). In sparse mode, `sparse.merge(j, r, Math::max)`, then switch to dense once there are more than m / 4 entries.
5. **Estimate:** Z = Σ 2^(−M[j]) over all m registers (empty ones count 1); E = α m² / Z; if E ≤ 2.5 m and some registers are 0, return m ln(m / V) instead.
6. **Merge:** for every j, max of the two registers, into a new sketch.

## 5. APIs
> **In one line:** three calls for the caller, and the hooks a mutant replaces.
>
> **Picture:** the census office's forms.

- **Caller:** `kit.hll(p)`, `add(s)`, `estimate()`, `merge(other)`, `isSparse()`.
- **Hooks:** `hash`, `index`, `rank`, `threshold`, `put`, `toDense`, `alpha`, `small`, `combine`, `estimate`, `merge`.
- **In Redis, as I know it:** `PFADD key item...` returns 1 if any register changed; `PFCOUNT key...` estimates one key or the union of several; `PFMERGE dest key...` stores the union. It uses p = 14 and a sparse encoding for small sketches, like this one.

## 6. The key design decisions
> **In one line:** ten decisions; each planted bug undoes one, and four tempting changes turn out not to matter.
>
> **Picture:** the census office's rules, each written after a bad count.

1. **Rank counts from 1.** Without the + 1 every register is one lower and the estimate halves: 5 tests and all 2,000 random runs caught it.
2. **Index and rank from separate bits.** Taking the rank from the whole hash includes the p index bits, so register j's rank depends on j (register 0 gets long runs, high registers rank 1): 3 tests, 1,998 runs. Indexing by the low bits and ranking by the high bits is a different layout that is statistically fine, but it disagrees with the defined one, so a sketch built that way can't be merged with standard ones. Only the rank unit test (test 5) and the recount (2,000 runs) caught it.
3. **Linear counting for small counts.** Without it, empty registers each add 1 to Z and the raw formula says 742.7 for 10 items at m = 1,024 (section 7): 3 tests, 1,392 runs.
4. **α.** With α = 1 every estimate is about 1 / 0.7213 = 1.39 times too high (by hand): 2 tests, 833 runs.
5. **The harmonic mean.** The arithmetic mean of 2^M is dominated by the one register with the luckiest long run: 2 tests, 1,317 runs.
6. **Linear counting uses the empty registers, V.** Using the non-empty ones turns 100 items into a large error: 3 tests, 1,390 runs.
7. **Keep the maximum.** Overwriting a register with the latest rank loses the evidence of earlier items: 6 tests, 1,778 runs.
8. **Merge is max, and only between equal p.** Min gives something like an intersection, which is wrong: 2 tests, 1,445 runs. Without the p check, sketches of different sizes combine into nonsense; test 7 caught it, and no random run did, because every run merges sketches with the same p.
9. **The switch to dense copies the sparse entries.** Forgetting them loses every register set so far: 4 tests, 901 runs.
10. **Start sparse.** Going dense at the first add gives the same answers, so only test 9 caught it, and no random run. It is a memory decision: at p = 14 a sketch with 100 items holds 100 map entries instead of a 16,384-byte array, which matters when there are millions of sketches (one per page per day).
- **Harmless:** capping the rank with `Math.min` (it can't exceed 64 − p + 1 anyway), `String.hashCode` mixed through SplitMix64 instead of FNV-1a (a different but well-mixed hash), going dense at m / 16 entries instead of m / 4, and `Math.pow(2, -r)` instead of `Math.scalb(1.0, -r)`. Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the sketch, the 12 tests, the mutants, the model check and two experiments, in one file.
>
> **Picture:** the census office's whole rulebook, with its audit attached.

```java
import java.util.*;
import java.util.function.*;

public class HllLab {                                                           // HyperLogLog with a sparse start, merge and small-range correction: 12 tests, 12 mutants, a 2,000-seed model check
    static long fnv(String s) { long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return h; }   // FNV-1a, 64 bits
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }       // SplitMix64 finaliser
    static class Hll {
        final int p, m; byte[] reg; Map<Integer, Integer> sparse = new HashMap<>();   // sparse: register -> rank, until it would cost more than the dense array
        Hll(int p) { if (p < 4 || p > 18) throw new IllegalArgumentException("p must be 4..18"); this.p = p; m = 1 << p; }
        long hash(String s) { return mix(fnv(s)); }
        int index(long h) { return (int) (h >>> (64 - p)); }                    // the top p bits pick the register
        int rank(long h) { long w = h << p; return w == 0 ? 64 - p + 1 : Long.numberOfLeadingZeros(w) + 1; }   // position of the first 1 in the other 64 - p bits
        int threshold() { return m / 4; }
        void add(String s) { long h = hash(s); put(index(h), rank(h)); }
        void put(int j, int r) {
            if (reg != null) { if (r > reg[j]) reg[j] = (byte) r; return; }
            sparse.merge(j, r, Math::max);
            if (sparse.size() > threshold()) toDense();
        }
        void toDense() { reg = new byte[m]; for (var e : sparse.entrySet()) reg[e.getKey()] = (byte) (int) e.getValue(); sparse = null; }
        boolean isSparse() { return reg == null; }
        int get(int j) { return reg != null ? reg[j] : sparse.getOrDefault(j, 0); }
        double alpha() { return m == 16 ? 0.673 : m == 32 ? 0.697 : m == 64 ? 0.709 : 0.7213 / (1 + 1.079 / m); }
        double estimate() {
            double z = 0; int zeros = 0; for (int j = 0; j < m; j++) { int r = get(j); z += Math.scalb(1.0, -r); if (r == 0) zeros++; }   // 2^-r exactly
            double e = alpha() * m * m / z;                                     // the harmonic mean of 2^r, times m and a bias constant
            return e <= 2.5 * m && zeros > 0 ? small(zeros) : e;                // small counts: linear counting from the empty registers
        }
        double small(int zeros) { return m * Math.log((double) m / zeros); }
        int combine(int a, int b) { return Math.max(a, b); }
        Hll merge(Hll o) {
            if (o.p != p) throw new IllegalArgumentException("merge needs the same p");
            Hll u = newLike(); for (int j = 0; j < m; j++) { int r = combine(get(j), o.get(j)); if (r > 0) u.put(j, r); } return u;
        }
        Hll newLike() { return new Hll(p); }
    }
    static class Kit { Hll hll(int p) { return new Hll(p); } }
    static final Kit REAL = new Kit();
    static final Map<String, Kit> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static Kit kit(Function<Integer, Hll> f) { return new Kit() { Hll hll(int p) { return f.apply(p); } }; }
    static {
        MUTANTS.put("rank without the + 1", kit(p -> new Hll(p) { int rank(long h) { long w = h << p; return w == 0 ? 64 - p : Long.numberOfLeadingZeros(w); } }));
        MUTANTS.put("rank from the whole hash (index bits too)", kit(p -> new Hll(p) { int rank(long h) { return Long.numberOfLeadingZeros(h) + 1; } }));
        MUTANTS.put("index from the low bits, rank from the high", kit(p -> new Hll(p) { int index(long h) { return (int) (h & (m - 1)); } int rank(long h) { return Math.min(64 - p + 1, Long.numberOfLeadingZeros(h) + 1); } }));
        MUTANTS.put("no small-range correction", kit(p -> new Hll(p) { double small(int zeros) { return alpha() * m * m / zSum(this); } }));
        MUTANTS.put("alpha = 1", kit(p -> new Hll(p) { double alpha() { return 1; } }));
        MUTANTS.put("arithmetic mean of 2^r instead of harmonic", kit(p -> new Hll(p) { double estimate() { double s = 0; int zeros = 0; for (int j = 0; j < m; j++) { s += Math.scalb(1.0, get(j)); if (get(j) == 0) zeros++; } double e = alpha() * m * (s / m); return e <= 2.5 * m && zeros > 0 ? small(zeros) : e; } }));
        MUTANTS.put("linear counting from the non-empty registers", kit(p -> new Hll(p) { double small(int zeros) { return m * Math.log((double) m / Math.max(1, m - zeros)); } }));
        MUTANTS.put("register overwritten, not max", kit(p -> new Hll(p) { void put(int j, int r) { if (reg != null) { reg[j] = (byte) r; return; } sparse.put(j, r); if (sparse.size() > threshold()) toDense(); } }));
        MUTANTS.put("merge with min", kit(p -> new Hll(p) { int combine(int a, int b) { return Math.min(a, b); } }));
        MUTANTS.put("merge without the same-p check", kit(p -> new Hll(p) { Hll merge(Hll o) { Hll u = new Hll(p); for (int j = 0; j < m; j++) { int r = Math.max(get(j), j < o.m ? o.get(j) : 0); if (r > 0) u.put(j, r); } return u; } }));
        MUTANTS.put("switch to dense forgets the sparse entries", kit(p -> new Hll(p) { void toDense() { reg = new byte[m]; sparse = null; } }));
        MUTANTS.put("dense after the first add (threshold 0)", kit(p -> new Hll(p) { int threshold() { return 0; } }));
        HARMLESS.put("rank capped at 64 - p + 1 with Math.min", kit(p -> new Hll(p) { int rank(long h) { return Math.min(64 - p + 1, Long.numberOfLeadingZeros(h << p) + 1); } }));
        HARMLESS.put("String.hashCode instead of FNV-1a", kit(p -> new Hll(p) { long hash(String s) { return mix(s.hashCode() * 0x9E3779B97F4A7C15L); } }));
        HARMLESS.put("sparse until m / 16 entries", kit(p -> new Hll(p) { int threshold() { return m / 16; } }));
        HARMLESS.put("2^-r with Math.pow", kit(p -> new Hll(p) { double estimate() { double z = 0; int zeros = 0; for (int j = 0; j < m; j++) { z += Math.pow(2, -get(j)); if (get(j) == 0) zeros++; } double e = alpha() * m * m / z; return e <= 2.5 * m && zeros > 0 ? small(zeros) : e; } }));
    }
    static double zSum(Hll h) { double z = 0; for (int j = 0; j < h.m; j++) z += Math.scalb(1.0, -h.get(j)); return z; }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) { String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); } expect(name, got == null, got); }
    static int[] regs(Hll h) { int[] r = new int[h.m]; for (int j = 0; j < h.m; j++) r[j] = h.get(j); return r; }
    static Hll fill(Kit kit, int p, String pre, int from, int to) { Hll h = kit.hll(p); for (int i = from; i < to; i++) h.add(pre + i); return h; }
    static String within(double e, double want, double tol) { return Math.abs(e - want) <= tol * want ? null : String.format("%.1f, want %.0f within %.1f%%", e, want, 100 * tol); }
    static void suite(Kit kit) {
        test("1 an empty sketch estimates 0", () -> { double e = kit.hll(14).estimate(); return e == 0 ? null : "" + e; });
        test("2 one key added 1,000 times estimates 1", () -> { Hll h = kit.hll(14); for (int i = 0; i < 1_000; i++) h.add("same"); return Math.round(h.estimate()) == 1 ? null : String.format("%.3f", h.estimate()); });
        test("3 100 keys at p 14 within 2% (linear counting)", () -> within(fill(kit, 14, "s", 0, 100).estimate(), 100, 0.02));
        test("4 100,000 keys at p 14 within 2.4% (3 x 1.04 / sqrt m)", () -> within(fill(kit, 14, "k", 0, 100_000).estimate(), 100_000, 3 * 1.04 / 128));
        test("5 rank: first bit after the index set -> 1; all zero -> 64 - p + 1", () -> { Hll h = kit.hll(10); int a = h.rank(1L << 53), b = h.rank(0x7FL << 57); return a == 1 && b == 55 ? null : a + ", " + b; });
        test("6 the same keys in another order give the same registers", () -> { Hll a = kit.hll(8), b = kit.hll(8); for (int i = 0; i < 3_000; i++) a.add("o" + i); for (int i = 2_999; i >= 0; i--) b.add("o" + i); return Arrays.equals(regs(a), regs(b)) ? null : "differ"; });
        test("7 merge equals the sketch of the union; different p refused", () -> { Hll a = fill(kit, 12, "a", 0, 5_000), b = fill(kit, 12, "a", 3_000, 9_000), all = fill(kit, 12, "a", 0, 9_000);
            if (!Arrays.equals(regs(a.merge(b)), regs(all))) return "registers differ"; try { a.merge(kit.hll(11)); return "no exception"; } catch (IllegalArgumentException e) { return null; } });
        test("8 merge with itself changes nothing", () -> { Hll a = fill(kit, 10, "i", 0, 2_000); return Arrays.equals(regs(a.merge(a)), regs(a)) ? null : "changed"; });
        test("9 sparse for 100 keys at p 14, dense after 5,000", () -> { Hll h = fill(kit, 14, "d", 0, 100); boolean s1 = h.isSparse(); for (int i = 100; i < 5_000; i++) h.add("d" + i); return s1 && !h.isSparse() ? null : s1 + ", " + h.isSparse(); });
        test("10 the switch to dense keeps every register", () -> { Hll a = kit.hll(8); int n = 0; while (a.isSparse() && n < 10_000) a.add("w" + n++); if (a.isSparse()) return "never dense";
            int[] want = new int[a.m]; for (int i = 0; i < n; i++) { long x = a.hash("w" + i); want[a.index(x)] = Math.max(want[a.index(x)], a.rank(x)); }   // a recount with the sketch's own functions
            return Arrays.equals(regs(a), want) ? null : "lost registers after " + n + " adds"; });
        test("11 overlapping sets: 60,000 + 60,000 with 20,000 shared -> 100,000 within 3%", () -> within(fill(kit, 14, "x", 0, 60_000).merge(fill(kit, 14, "x", 40_000, 100_000)).estimate(), 100_000, 0.03));
        test("12 20 sketches of 50,000 keys at p 10: RMS error under 1.5 x 1.04 / sqrt m", () -> { double s = 0; for (int t = 0; t < 20; t++) { double e = fill(kit, 10, "t" + t + ":", 0, 50_000).estimate() / 50_000 - 1; s += e * e; }
            double rms = Math.sqrt(s / 20); return rms <= 1.5 * 1.04 / 32 ? null : String.format("%.4f", rms); });
    }
    static int failsOf(Kit kit) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(kit); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    static double slowEstimate(int[] r) {                                       // the estimate written again from the paper's definitions, without the class
        int m = r.length; double a = switch (m) { case 16 -> 0.673; case 32 -> 0.697; case 64 -> 0.709; default -> 0.7213 / (1 + 1.079 / m); };
        double z = 0; int v = 0; for (int x : r) { z += 1.0 / (1L << x); if (x == 0) v++; }
        double e = a * m * m / z; if (e <= 5.0 * m / 2 && v != 0) e = m * Math.log(m / (double) v); return e;
    }
    static String randomRun(Kit kit, long seed, double[] st) {                  // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int p = 4 + r.nextInt(9), U = 1 + r.nextInt(r.nextBoolean() ? 200 : 40_000);    // p from 4 to 12; a small or a large universe
            Hll a = kit.hll(p), b = kit.hll(p); Set<String> inA = new HashSet<>(), inB = new HashSet<>();
            for (int op = 0, n = 1 + r.nextInt(3_000); op < n; op++) { String s = "u" + r.nextInt(U); if (r.nextInt(3) == 0) { b.add(s); inB.add(s); } else { a.add(s); inA.add(s); } }
            Hll u = a.merge(b); Set<String> all = new HashSet<>(inA); all.addAll(inB);
            for (Object[] c : new Object[][] { { a, inA, "a" }, { b, inB, "b" }, { u, all, "merge" } }) {
                Hll h = (Hll) c[0]; @SuppressWarnings("unchecked") Set<String> keys = (Set<String>) c[1];
                int[] want = new int[1 << p]; for (String s : keys) { long x = a.hash(s); int j = (int) (x >>> (64 - p)); long w = x << p; int rk = w == 0 ? 65 - p : Long.numberOfLeadingZeros(w) + 1; want[j] = Math.max(want[j], rk); }
                if (!Arrays.equals(regs(h), want)) return c[2] + ": registers differ from a recount of the keys";
                double e = h.estimate(), se = slowEstimate(want); if (Math.abs(e - se) > 1e-9 * Math.max(1, se)) return c[2] + ": estimate " + e + ", slow formula " + se;
                if (keys.isEmpty() != (e == 0)) return c[2] + ": estimate " + e + " for " + keys.size() + " keys";
                if (h.isSparse() && h.sparse.size() > h.m / 4) return c[2] + ": sparse past its threshold";
            }
            if (st != null) { double err = u.estimate() / all.size() - 1, sd = 1.04 / Math.sqrt(1 << p); st[0]++; st[1] += err * err / (sd * sd); st[2] = Math.max(st[2], Math.abs(err) / sd); if (all.size() <= (1 << p) / 10) { st[3]++; st[4] += Math.abs(u.estimate() - all.size()); } }
            return null;
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            System.out.printf("  %-46s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        double[] st = new double[5]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (p 4-12, 1-3,000 adds split over two sketches, then merged; registers vs a recount, estimate vs a slow formula): real design fails %d of 2,000%n", realBad);
        System.out.printf("  merged estimates: RMS error %.2f standard errors (1.04 / sqrt m), worst %.2f; %,.0f runs with at most m / 10 keys: mean absolute error %.3f keys%n", Math.sqrt(st[1] / st[0]), st[2], st[3], st[4] / st[3]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-46s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        System.out.println("error against 1.04 / sqrt m, 100,000 distinct keys, 40 sketches per p:");
        for (int p = 4; p <= 16; p += 2) { double s = 0, mean = 0; for (int t = 0; t < 40; t++) { double e = fill(REAL, p, "e" + t + "-", 0, 100_000).estimate() / 100_000 - 1; s += e * e; mean += e; }
            System.out.printf("  p %2d, m %,6d, %,7d bytes at 6 bits a register: RMS error %6.2f%% (formula %5.2f%%), mean error %+6.2f%%%n", p, 1 << p, (1 << p) * 6 / 8, 100 * Math.sqrt(s / 40), 104 / Math.sqrt(1 << p), 100 * mean / 40); }
        System.out.println("small counts at p 10 (m 1,024), mean of 40 sketches: linear counting vs the raw formula:");
        Kit raw = MUTANTS.get("no small-range correction");
        for (int n : new int[] { 10, 100, 1_000, 2_000, 2_560, 3_000, 10_000 }) { double lc = 0, rw = 0; for (int t = 0; t < 40; t++) { lc += fill(REAL, 10, "n" + t + "-", 0, n).estimate(); rw += fill(raw, 10, "n" + t + "-", 0, n).estimate(); }
            System.out.printf("  n %,6d: with correction %,9.1f (%+6.2f%%), raw formula %,9.1f (%+7.2f%%)%n", n, lc / 40, 100 * (lc / 40 / n - 1), rw / 40, 100 * (rw / 40 / n - 1)); }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 an empty sketch estimates 0
  PASS 2 one key added 1,000 times estimates 1
  PASS 3 100 keys at p 14 within 2% (linear counting)
  PASS 4 100,000 keys at p 14 within 2.4% (3 x 1.04 / sqrt m)
  PASS 5 rank: first bit after the index set -> 1; all zero -> 64 - p + 1
  PASS 6 the same keys in another order give the same registers
  PASS 7 merge equals the sketch of the union; different p refused
  PASS 8 merge with itself changes nothing
  PASS 9 sparse for 100 keys at p 14, dense after 5,000
  PASS 10 the switch to dense keeps every register
  PASS 11 overlapping sets: 60,000 + 60,000 with 20,000 shared -> 100,000 within 3%
  PASS 12 20 sketches of 50,000 keys at p 10: RMS error under 1.5 x 1.04 / sqrt m
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  rank without the + 1                           killed by 5 tests | random runs: fails 2,000 of 2,000; first: seed 1: a: registers differ from a recount of the keys
  rank from the whole hash (index bits too)      killed by 3 tests | random runs: fails 1,998 of 2,000; first: seed 1: a: registers differ from a recount of the keys
  index from the low bits, rank from the high    killed by 1 test  | random runs: fails 2,000 of 2,000; first: seed 1: a: registers differ from a recount of the keys
  no small-range correction                      killed by 3 tests | random runs: fails 1,392 of 2,000; first: seed 1: b: estimate 826.9327089556665, slow formula 705.7982569870519
  alpha = 1                                      killed by 2 tests | random runs: fails   833 of 2,000; first: seed 1: a: estimate 1997.5923113272486, slow formula 1437.833212994678
  arithmetic mean of 2^r instead of harmonic     killed by 2 tests | random runs: fails 1,317 of 2,000; first: seed 1: a: estimate 8422.901992090889, slow formula 1437.833212994678
  linear counting from the non-empty registers   killed by 3 tests | random runs: fails 1,390 of 2,000; first: seed 1: b: estimate 148.62829355973724, slow formula 705.7982569870519
  register overwritten, not max                  killed by 6 tests | random runs: fails 1,778 of 2,000; first: seed 1: a: registers differ from a recount of the keys
  merge with min                                 killed by 2 tests | random runs: fails 1,445 of 2,000; first: seed 1: merge: registers differ from a recount of the keys
  merge without the same-p check                 killed by 1 test  | random runs: fails     0 of 2,000; first: -
  switch to dense forgets the sparse entries     killed by 4 tests | random runs: fails   901 of 2,000; first: seed 1: a: registers differ from a recount of the keys
  dense after the first add (threshold 0)        killed by 1 test  | random runs: fails     0 of 2,000; first: -
  12/12 mutants killed
random runs (p 4-12, 1-3,000 adds split over two sketches, then merged; registers vs a recount, estimate vs a slow formula): real design fails 0 of 2,000
  merged estimates: RMS error 0.80 standard errors (1.04 / sqrt m), worst 3.38; 367 runs with at most m / 10 keys: mean absolute error 0.905 keys
variants that look like bugs but never broke a random run (tests they fail are shown):
  rank capped at 64 - p + 1 with Math.min        0 failing tests, fails 0 of 2,000
  String.hashCode instead of FNV-1a              0 failing tests, fails 0 of 2,000
  sparse until m / 16 entries                    0 failing tests, fails 0 of 2,000
  2^-r with Math.pow                             0 failing tests, fails 0 of 2,000
error against 1.04 / sqrt m, 100,000 distinct keys, 40 sketches per p:
  p  4, m     16,      12 bytes at 6 bits a register: RMS error  26.35% (formula 26.00%), mean error  -8.36%
  p  6, m     64,      48 bytes at 6 bits a register: RMS error  12.85% (formula 13.00%), mean error  -0.13%
  p  8, m    256,     192 bytes at 6 bits a register: RMS error   5.84% (formula  6.50%), mean error  -0.86%
  p 10, m  1,024,     768 bytes at 6 bits a register: RMS error   3.09% (formula  3.25%), mean error  -0.62%
  p 12, m  4,096,   3,072 bytes at 6 bits a register: RMS error   1.54% (formula  1.63%), mean error  -0.18%
  p 14, m 16,384,  12,288 bytes at 6 bits a register: RMS error   0.68% (formula  0.81%), mean error  -0.06%
  p 16, m 65,536,  49,152 bytes at 6 bits a register: RMS error   0.37% (formula  0.41%), mean error  -0.06%
small counts at p 10 (m 1,024), mean of 40 sketches: linear counting vs the raw formula:
  n     10: with correction      10.0 ( -0.01%), raw formula     742.7 (+7326.51%)
  n    100: with correction     100.7 ( +0.67%), raw formula     787.5 (+687.47%)
  n  1,000: with correction   1,003.7 ( +0.37%), raw formula   1,333.9 ( +33.39%)
  n  2,000: with correction   2,002.7 ( +0.13%), raw formula   2,122.9 (  +6.14%)
  n  2,560: with correction   2,619.0 ( +2.31%), raw formula   2,630.3 (  +2.74%)
  n  3,000: with correction   3,047.4 ( +1.58%), raw formula   3,047.4 (  +1.58%)
  n 10,000: with correction  10,002.9 ( +0.03%), raw formula  10,002.9 (  +0.03%)
```

- **The real design:** 12 of 12 tests passed and 0 of 2,000 random runs failed, so its registers always matched a recount and its estimates always matched the slow formula. Over those runs, the merged estimates had an RMS error of 0.80 standard errors (the 1.04 / √m of each run's m), the worst 3.38; in the 367 runs with at most m / 10 items, the estimate was off by 0.905 items on average.
- **The error table:** from p = 6 to p = 16, the RMS error over 40 sketches of 100,000 items was at or below the formula: 3.09% against 3.25% at p = 10, 0.68% against 0.81% at p = 14 (Redis's setting, 12,288 bytes), 0.37% against 0.41% at p = 16. At p = 4 (16 registers) it was 26.35% against 26.00%, with a mean error of −8.36%: with so few registers the estimate is biased as well as noisy.
- **Small counts:** linear counting was within 0.67% for 10 to 2,000 items at m = 1,024, where the raw formula was off by +7,326.51% at 10 items, +687.47% at 100 and +33.39% at 1,000. At 2,560 items (exactly 2.5 m, the switch-over) the corrected estimate was +2.31% and the raw one +2.74%: the raw formula still has a bias there. As I know it, HyperLogLog++ fixes this region with an empirical bias table; from 3,000 items on, both agree (+1.58%, then +0.03% at 10,000).

## 8. How the built-in pieces work inside
> **In one line:** a few JDK methods do the bit work.
>
> **Picture:** the clerk's tools.

- **`Long.numberOfLeadingZeros(w)`:** the rank in one call; as I know it, the JIT turns it into a single `lzcnt` instruction on modern x86 CPUs. For w = 0 it returns 64, which is why the rank special-cases w = 0 (64 − p + 1).
- **`h >>> (64 - p)` and `h << p`:** the unsigned shift gives the top p bits as a non-negative int; the left shift drops them and moves the rest to the top.
- **`Math.scalb(1.0, -r)`:** 2^−r exactly, by changing the exponent of 1.0; `Math.pow(2, -r)` gives the same doubles for these small integers (the harmless variant).
- **`HashMap.merge(j, r, Math::max)`:** inserts r or keeps the larger of the two, in one call.
- **`Math.log`:** the natural log of linear counting; with `log10` it would be 2.3 times too small.

## 9. Dry run of three tests
> **In one line:** follow the numbers by hand.
>
> **Picture:** the census clerk showing the working on a whiteboard.

- **Test 2, one item added 1,000 times (p = 14):** every add hashes to the same register and rank, so exactly one register is non-zero and V = 16,383. Z = 16,383 + 2^−r ≈ 16,383, so the raw estimate is E ≈ 0.7213 × 16,384² / 16,383 ≈ 11,818. That is below 2.5 m = 40,960 and V > 0, so linear counting gives 16,384 × ln(16,384 / 16,383) ≈ 1.00003, which rounds to 1.
- **Test 5, the rank at p = 10:** for h = 1 << 53, w = h << 10 = 1 << 63, so the first bit of w is 1 and the rank is 0 + 1 = 1. For h = 0x7F << 57 (only the top 7 bits set), all of them are index bits, w = 0, and the rank is 64 − 10 + 1 = 55.
- **Test 3, 100 items at p = 14:** about 100 registers are hit (by hand, the expected number of pairs sharing a register is 100 × 99 / 2 / 16,384 ≈ 0.3), so V ≈ 16,284, and 16,384 × ln(16,384 / 16,284) ≈ 100.3. The test allows 2%.

## 10. Concurrency and time: the cost of a sketch, timed
> **In one line:** an add is a hash and a compare; an estimate is a pass over the registers; memory is fixed.
>
> **Picture:** the clerk's speed with the coin against a clerk who writes down every name.

```java
import java.util.*;
import java.util.function.*;

public class HllTimed {                                                         // the cost of add, estimate and merge, against an exact HashSet; times and memory change every run
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    static long used() { Runtime r = Runtime.getRuntime(); for (int i = 0; i < 3; i++) System.gc(); return r.totalMemory() - r.freeMemory(); }
    public static void main(String[] a) {
        int n = 1_000_000; String[] keys = new String[n]; for (int i = 0; i < n; i++) keys[i] = "user:" + i;
        double hAdd = median(() -> { HllLab.Hll h = new HllLab.Hll(14); long t0 = System.nanoTime(); for (String k : keys) h.add(k); sink += (long) h.estimate(); return (System.nanoTime() - t0) / (double) n; });
        double sAdd = median(() -> { HashSet<String> s = new HashSet<>(); long t0 = System.nanoTime(); for (String k : keys) s.add(k); sink += s.size(); return (System.nanoTime() - t0) / (double) n; });
        HllLab.Hll x = new HllLab.Hll(14), y = new HllLab.Hll(14); for (int i = 0; i < n; i++) (i % 2 == 0 ? x : y).add(keys[i]);
        double est = median(() -> { long t0 = System.nanoTime(); double e = 0; for (int i = 0; i < 100; i++) e += x.estimate(); sink += (long) e; return (System.nanoTime() - t0) / 100e3; });
        double mrg = median(() -> { long t0 = System.nanoTime(); long c = 0; for (int i = 0; i < 100; i++) c += x.merge(y).m; sink += c; return (System.nanoTime() - t0) / 100e3; });
        long before = used(); HashSet<String> set = new HashSet<>(Arrays.asList(keys)); long setBytes = used() - before; sink += set.size();
        System.out.printf("add 1,000,000 distinct keys: HyperLogLog p 14 %6.1f ns per add; HashSet %6.1f ns per add%n", hAdd, sAdd);
        System.out.printf("estimate at p 14 (16,384 registers) %6.1f us; merge of two sketches %6.1f us%n", est, mrg);
        System.out.printf("memory: HashSet of 1,000,000 keys %6.1f MB (the strings already existed); the sketch's registers 16,384 bytes%n", setBytes / 1e6);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
add 1,000,000 distinct keys: HyperLogLog p 14   10.8 ns per add; HashSet   62.4 ns per add
estimate at p 14 (16,384 registers)   24.5 us; merge of two sketches  102.9 us
memory: HashSet of 1,000,000 keys   41.5 MB (the strings already existed); the sketch's registers 16,384 bytes
```

- **Over 7 runs:** adding 1,000,000 distinct items took 10.3–11.8 ns per add to the sketch and 52.2–65.7 ns to a `HashSet<String>`, 4.5–5.8 times as long. The set needs 41.5 MB for its table and nodes alone (the strings already existed), against 16,384 bytes of registers, about 2,500 times less.
- **An estimate** at p = 14 took 23.0–24.5 µs (a pass over 16,384 registers), and a merge 94.7–112.9 µs; my merge builds its result through `put`, so it starts sparse and switches to dense on the way.
- **For concurrency:** a register update is a monotonic max, so threads can share a dense sketch with a compare-and-set loop per register (`AtomicIntegerArray` or a `VarHandle` on the byte array), or each thread can keep its own sketch and merge them at the end, which is exact. The sparse-to-dense switch needs a lock or a single writer.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes for each common follow-up question.
>
> **Picture:** the census office's next requests.

- **Unique visitors per page per day:** one sketch per (page, day); weekly uniques = merge of 7 daily sketches, exactly (not a sum of daily counts, which counts a returning visitor 7 times).
- **Intersections:** |A ∩ B| ≈ |A| + |B| − |A ∪ B| by inclusion–exclusion, with an error relative to the union, so it is useless when the intersection is small. For that, as I know them, MinHash or theta sketches are better.
- **Serialisation:** p, a format version and the registers; refuse to merge sketches with a different hash or version.
- **Sliding windows:** keep a sketch per hour and merge the last 24, or keep the timestamp of each register's maximum (as I know it, "sliding HyperLogLog").
- **Higher accuracy for small counts:** HyperLogLog++'s sparse mode with p' = 25 and its bias table.
- **SQL:** `APPROX_COUNT_DISTINCT(col)` builds one sketch per group in each worker and merges them, as I know it in BigQuery, Presto/Trino, Snowflake and Spark.

## 12. Common mistakes
> **In one line:** each of these appeared as a mutant today, or follows from the experiments.
>
> **Picture:** the census office's list of past miscounts.

1. **Rank from 0** (estimates halve; 5 tests).
2. **Rank bits overlapping the index bits** (3 tests, 1,998 runs).
3. **No small-range correction** (+7,326.51% at 10 items).
4. **Forgetting α** (about 1.39 times too high).
5. **The arithmetic mean** (2 tests, 1,317 runs).
6. **Overwriting registers instead of taking the maximum** (6 tests).
7. **Merging with min, or across different p** (min: 1,445 runs; different p: caught only by test 7).
8. **Losing sparse entries when switching to dense** (901 runs).
9. **Summing daily unique counts** instead of merging sketches.
10. **Expecting good intersections** from inclusion–exclusion.
11. **Choosing p = 4 for "small memory"** (26.35% error and a −8.36% bias).

## 13. Every-corner checklist
> **In one line:** tick each before you say "done".
>
> **Picture:** the auditor's form.

- [ ] A well-mixed 64-bit hash; the same hash and version for every sketch that will be merged.
- [ ] Index from the top p bits, rank from the rest, rank counted from 1, w = 0 handled (test 5).
- [ ] Registers keep the maximum; order and duplicates don't matter (tests 2 and 6).
- [ ] α for the chosen m; the harmonic mean.
- [ ] Linear counting when E ≤ 2.5 m and some registers are empty (test 3).
- [ ] Merge = max, same p required (test 7); merge with itself changes nothing (test 8).
- [ ] Sparse start and a correct switch to dense (tests 9 and 10).
- [ ] Error measured against 1.04 / √m (tests 4 and 12).
- [ ] Concurrency: per-thread sketches merged, or CAS on registers.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the census office's FAQ.

1. **Why do leading zeros count anything?** A random hash starts with r − 1 zeros and then a 1 with probability 2^−r, so a maximum rank of r suggests about 2^r distinct items. Duplicates hash the same, so they don't count twice.
2. **Why m registers?** One maximum is very noisy (a factor of 2 either way); averaging m of them divides the relative error by √m, giving 1.04 / √m.
3. **Why the harmonic mean?** It damps the one register that got an unusually long run; the arithmetic mean is dominated by it (1,317 failing runs here).
4. **How much memory for 1% error?** 1.04 / √m = 1% gives m ≈ 10,816, so p = 14 (16,384 registers, 12 KB, 0.81%).
5. **What about small counts?** Most registers are empty and the raw formula is far too high; linear counting from the empty registers is accurate there.
6. **How do you merge?** Max per register; the result is exactly the sketch of the union, so merging is lossless.
7. **Can you delete an item?** No: a register doesn't know which items set it. Rebuild from the source, or keep sketches per time bucket and drop old buckets.
8. **Unique visitors this week from daily sketches?** Merge the 7 daily sketches, then estimate. Summing daily counts counts returning visitors several times.

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the census office's incident log.

1. **"Weekly uniques are lower than Monday's uniques."** Merging with min, or estimating each day and taking a maximum; merge registers with max.
2. **"Small pages show 700 visitors when they had 10."** No linear counting (section 7: 742.7 for 10 at m = 1,024).
3. **"Counts jumped 39% after a refactor."** α dropped or changed; test against known sizes (test 4).
4. **"Merged sketches from two services are nonsense."** Different p, different hash functions, or a different bit layout (decision 2); version the format and refuse mismatches.
5. **"Memory grew 100 times with a million tiny counters."** Every sketch dense from the first add; start sparse.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** 16,384 coin-flippers, each remembering their longest run.

- Top p bits pick the register; rank = leading zeros of the rest + 1; register = max.
- E = α m² / Σ 2^−M; linear counting m ln(m / V) when E ≤ 2.5 m and V > 0.
- Error 1.04 / √m: p = 14 gives 0.81% in 12 KB.
- Merge = max per register, exact; intersections are not.
- Start sparse; switch to dense at a size threshold, copying every entry.
