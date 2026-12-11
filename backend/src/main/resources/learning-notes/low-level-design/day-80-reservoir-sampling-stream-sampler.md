# Day 80: Design a Stream Sampler with Reservoir Sampling (keep k items chosen uniformly at random from a stream whose length you never learn: Algorithm R, which draws a random number for every item, Algorithm L, which jumps straight to the next item it will keep and used 2,777 draws instead of 999,900 for a million items, a bottom-k sampler that gives each item a random key so that two shards' samples merge into a fair one, and weighted sampling with keys u^(1/w); plus a warning: merging two plain reservoirs by picking at random from both gave a shard holding 10% of the items 50% of the sample)

**Goal:**
- Design a **stream sampler**: `offer(x)` (or `offer(x, w)` for weighted), `sample()` (a sorted copy of the k items kept), `count()` (items offered) and, for keyed samplers, `merge(other)`. It keeps k items, never the stream, and at any moment every item seen so far has the same chance k/n of being in the sample (or, for weighted sampling, the chance that weighted draws without replacement would give it).
- Get the details right:
  - **Algorithm R:** the first k items fill the reservoir; item number n (counting from 0) draws j uniformly from [0, n] and, if j < k, replaces slot j.
  - **Algorithm L:** after the reservoir fills, keep a number W and jump over a random number of items, ⌊log u / log(1 − W)⌋, then replace a random slot and shrink W by a factor u^(1/k). The same distribution as R, with about 3 k ln(n/k) random draws instead of n − k.
  - **Bottom-k:** give every item a random key u in [0, 1) and keep the k smallest keys. The sample is uniform, and two samples merge by keeping the k smallest of both.
  - **Weighted (A-Res, Efraimidis and Spirakis):** key u^(1/w), kept as log(u)/w, and keep the k largest.
  - **Bad input:** k ≤ 0 and weights that are 0, negative, NaN or infinite are rejected.
- Know what interviewers probe:
  - why every item ends with chance k/n (the telescoping product);
  - why R needs a draw per item and how L avoids it;
  - why you can't merge two plain reservoirs by picking at random from both, and what a keyed sample adds;
  - what "weighted" means once the sample can't repeat an item;
  - where the random numbers come from, and why seeds matter (today's own bug).
- Ready for: "Pick 100 random log lines from a stream of unknown size", "Sample 1% of requests for tracing, evenly over the day", "Show a random sample of tweets matching a filter", "Sample from each shard and combine", "Pick ads in proportion to their bids".

**Run:** `java SamplerLab.java` on JDK 21 (about 25 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac SamplerLab.java SamplerTimed.java && java SamplerTimed` (about 5 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `SamplerLab` printed the same output on 6 runs (md5 `ebd2dcfe`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks a sampler (R, L, bottom-k or weighted), k from 1 to 8, a seed, and 1 to 120 steps. A step offers one item or, a quarter of the time, up to 300 items (values 0 to 49, weights from {0.5, 1, 2, 3.7, 10}); for the keyed samplers, 10% of steps build a second sampler with its own seed and up to 59 items and merge it in.
  - **The model** is the same rules written again: R and L from the textbook pseudocode, counting items from 1 (so R draws from [0, n) where the design draws from [0, n] counting from 0, and L tracks the 1-based index of the next item to keep); the keyed samplers keep **every** (key, item) pair ever seen in order and take the first k, with no heap and no eviction. It uses the same random draws.
  - **Checked:** after every step, the sample and the count.
  - 2,000 runs offered 3,208,778 items, made 5,766 merges and compared 119,365 samples.
- **What I simplified, on purpose:**
  - **Items are `long`s;** a real sampler is generic, and keeping a reference is the same.
  - **One `Random` per sampler,** passed in, so tests can replay or script the draws. A production sampler would take a `RandomGenerator` and, across threads, one generator per thread.
  - **Doubles for keys.** `nextDouble()` has 2^53 possible values, so equal keys are very rare, and a tie would only decide which of two items is kept.
  - **Weighted merge needs the same key formula on both sides;** nothing checks that two samplers used the same one.
- **Things I changed after a run:**
  - **My own seeds were the biggest bug of the day.** The first run had 2 failing tests and chi-square values of 767 (R) and 367 (bottom-k) where about 990 was expected. Every run seeded `java.util.Random` with consecutive numbers (300, 301, 302, ...). `Random` only XORs the seed with a constant before its first step, so nearby seeds give nearly equal first draws: the first `nextDouble()` for seeds 300 to 307 was 0.7499 to 0.7527 in every case. A sampler whose first key was always about 0.75 made test 3 keep item 0 only 29,312 times against 30,000 ± 600. Every seed now goes through `mix` (one step of `SplittableRandom`, whose output for nearby seeds is unrelated), and the chi-square values came out 1,046.6, 960.0 and 1,003.8.
  - **Test 4's bound was wrong, not the design.** I first asked L to use under 1% of R's draws for n = 10,000 and k = 10. It used 413,614 over 2,000 runs, 207 a run against a theory of 3 × k (H_n − H_k) + 2 = 208, which is 2.07% of R's 9,990 a run. The bound is now 3%, and the experiment's printed theory uses the same formula (my first version said 3 k (1 + ln(n/k)), which overestimates by 3k).
  - **The model was too slow.** It sorted every entry it had seen after every step, and the lab took 113 s. It now keeps the entries in a `TreeSet`, still never evicting; the output was byte for byte the same and the run takes 25 s.
- **What the runs showed:**
  - **Uniform:** with n = 1,000 and k = 10 over 100,000 runs, R, L and bottom-k kept every item 902 to 1,106 times against 1,000 expected, with chi-square values within 1.3 standard deviations of 990.
  - **L skips almost everything:** for a million items and k = 100, R made 999,900 random draws and L 2,777 (theory 2,764).
  - **Weighted means "drawn without replacement in proportion to weight":** with weights 1 to 5 and k = 2, each item's share matched the exact successive-draw probability within 0.0023; weight 5 got 0.6109, not 2 × 5/15 = 0.6667.
  - **Merging needs keys:** with shards of 900,000 and 100,000 items, a merged bottom-k sample held 0.0997 from the small shard; two R samples merged by picking 100 of their 200 at random held 0.4997.
  - **Timed:** an offer cost 19.6–21.5 ns with R, 2.5–2.9 ns with L, 19.9–21.3 ns with bottom-k and 37.1–43.1 ns with weighted keys (k = 100).
- It builds on backend Day 73 (basic reservoir sampling) and on Days 74 to 79 (Bloom filter, HyperLogLog, Count-Min, cuckoo filter, KLL, MinHash): another small summary in place of the data, here a summary that is itself a piece of the data.

---

## 1. Words you need today
> **In one line:** a stream, a reservoir, a skip, a key.
>
> **Picture:** a gatekeeper at a festival who doesn't know how many people will come and may keep only k ticket stubs in a jar. She wants the jar, at closing time, to be a fair draw from everyone who came. Each newcomer's stub goes in with the right chance, pushing a random stub out.

- **Stream:** items arriving one at a time, seen once, with no total known in advance.
- **Reservoir:** the k items kept. A **uniform sample** of size k from n items: every set of k items is equally likely, so each item is in it with chance k/n.
- **Algorithm R:** the classic reservoir rule (as I know it, from Knuth, credited to Alan Waterman; Vitter named it R in 1985).
- **Skip:** the number of items passed over before the next one kept. **Algorithm L** (Kim-Hung Li, 1994) draws the skip directly.
- **Key:** a random number attached to an item; **bottom-k** keeps the k smallest. Also called priority sampling or a k-minimum-values sample.
- **Weighted sampling without replacement:** draw an item with chance proportional to its weight, remove it, draw again from the rest, k times.
- **Merge:** combine two samples of two streams into one sample of their concatenation, with the same guarantee.

## 2. Requirements
> **In one line:** a fixed-size sample, uniform (or weighted) at every moment, mergeable when keyed, reproducible from a seed, and bad input rejected.
>
> **Picture:** the gatekeeper's promise: "my jar is always a fair draw from everyone so far; two gates' jars can be combined fairly; and the same morning's draws give the same jar."

- **Functional:** `new ResR(k, rng)`, `new ResL(k, rng)`, `new BottomK(k, rng)`, `new Weighted(k, rng)` (all reject k ≤ 0), `offer(x)`, `offer(x, w)` (weighted rejects w ≤ 0, NaN and infinity), `sample()`, `count()`, `merge(other)` (keyed samplers of the same kind only).
- **Guarantees:**
  - **Fewer than k items are all kept,** and k items into R or L are exactly those k (test 1).
  - **R is exactly uniform:** for n = 5 and k = 2, the 60 equally likely draw sequences give each of the 10 pairs 6 times (test 2).
  - **R, L and bottom-k are uniform in practice:** n = 10, k = 3, 100,000 seeds: every item kept 30,000 ± 600 times (test 3); L keeps items evenly over a long stream with under 3% of R's draws (test 4).
  - **Weighted matches the exact probabilities:** with k = 1, chance proportional to weight (test 6); with k = 2, within 0.01 of successive draws (test 7).
  - **Merging is exact:** two keyed samples over shards, merged, equal one pass over the whole stream with the same keys, sample and count (tests 5 and 9); merging an empty sample changes nothing (test 11).
  - **R and L refuse to merge,** and keyed samplers of different kinds refuse each other (test 11).
  - **`sample()` is a sorted copy** (test 10), and the same seed gives the same sample (test 12).
- **Not required:** sampling over a sliding time window, deletions from the stream, distributed coordination, thread safety (section 10).

## 3. Entities and responsibilities
> **In one line:** an abstract sampler with four kinds, a random-number interface, a factory, and a model written separately.
>
> **Picture:** the jar, the gatekeeper's dice, and an auditor who writes down every stub.

- **`Rng`:** `nextDouble`, `nextLong(bound)`, `nextInt(bound)`. **`Seeded`** wraps `java.util.Random` (seeded through `mix`) and counts draws; **`Script`** plays a fixed list of choices and checks each bound; **`replay`** plays one seed's draws and then another's, so that one pass equals two shards.
- **`Sampler`:** k, the `Rng`, n; `offer`, `items`, `sample`, `count`, and a `merge` that throws `UnsupportedOperationException`.
- **`ResR`** (`draw`), **`ResL`** (`W`, `next`, `u`, `shrink`, `step`), **`Keyed`** (a `PriorityQueue<Entry>` with the worst kept key on top; `better`, `add`, `merge`), **`BottomK`** and **`Weighted`** (`key`, `check`).
- **`Kit`:** one factory (`Mk`) per kind. Each mutant and harmless variant is a `Kit` with one kind replaced by an anonymous subclass that overrides one small method.
- **The checker:** `suite` (12 tests), `randomRun` (the model check) and `Model` (the rules written again).

## 4. The flow
> **In one line:** fill, then replace with the right chance; or skip ahead; or keep the best keys.
>
> **Picture:** the gatekeeper's routine for each newcomer.

1. **R, item number n (from 0):** if fewer than k are kept, keep it. Otherwise draw j uniformly from [0, n]; if j < k, it replaces slot j. Then n increases.
2. **L:** while filling, keep each item; when the k-th arrives, set W = u^(1/k) and `next` = n + ⌊log u / log(1 − W)⌋ + 1 (each u a fresh draw from (0, 1]). When item `next` arrives, it replaces a random slot, W becomes W × u^(1/k), and `next` moves on the same way. Items in between cost one comparison.
3. **Bottom-k:** draw u in [0, 1); if fewer than k are kept, or u is smaller than the largest kept key, keep (u, item), evicting the largest.
4. **Weighted:** reject a bad weight; draw u; the key is log(u)/w (the logarithm of u^(1/w)); keep the k largest keys.
5. **Merge (keyed):** add every entry of the other heap by step 3 or 4, and add its count.
6. **`sample()`:** copy the kept items and sort them.

## 5. APIs
> **In one line:** four kinds behind one interface, and the hooks a mutant replaces.
>
> **Picture:** the festival's gate rules, posted.

- **Caller:** `offer(x)`, `offer(x, w)`, `sample()`, `count()`, `merge(other)`.
- **Hooks:** `draw` (R), `u`, `shrink`, `step` (L), `better`, `add`, `merge` (keyed), `key`, `check` (weighted), `offer` and `sample`.
- **In libraries, as I know them:** Guava has no reservoir sampler. Spark's `RDD.sample` and `takeSample` sample a whole dataset, and its internal `SamplingUtils.reservoirSampleAndCount` is Algorithm R. Python's `random.sample` needs the whole population. Dropwizard Metrics' `UniformReservoir` is Algorithm R over a histogram's values, and its `ExponentiallyDecayingReservoir` uses weighted keys so that recent values count more. In SQL, `TABLESAMPLE` samples pages or rows of a table, not a stream.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the gatekeeper's rules, each written after a mix-up.

1. **R draws from [0, n], not [0, n).** Item number n (from 0) is the (n + 1)-th item and must be kept with chance k/(n + 1). Drawing from [0, n) keeps it with k/n: too often, so late items crowd out early ones. Test 3 saw item 0 kept 22,223 times instead of 30,000, and test 2's scripted draws were asked for the wrong bound (2 tests, 483 random runs).
2. **R replaces a random slot, the one j names.** Always replacing slot n mod k, with the right chance of replacing at all, makes some pairs impossible: in test 2, 4 of the 10 pairs never appeared and others came 12 times; item 0 was kept 10,011 times in test 3 (2 tests, 416 runs).
3. **R fills all k slots first.** Starting to replace after k − 1 left a sampler of 3 items where 4 were asked for (test 10), skewed test 3 and asked test 2's script for the wrong bound (3 tests, 485 runs).
4. **L shrinks W after every replacement.** W is the largest key in the reservoir, viewed as a bottom-k sample; it must fall as the stream grows. Without the shrink, L keeps replacing at the same rate forever, so the sample is all from the end: in test 4, the first tenth of the stream held 0 kept items instead of 2,000 (2 tests, 511 runs).
5. **L's jump is skip + 1.** The skip counts items passed over, so the next item kept is that many plus one further on. Without the + 1, a skip of 0 points back at the item just kept, which has passed, so L never replaces again: item 0 was kept 88,631 times out of 100,000 in test 3, and test 4's first tenth held all 20,000 kept items (2 tests, 516 runs).
6. **`sample()` is a sorted copy.** Returning the reservoir itself hands the caller the internal list, unsorted; test 10 got [20, 2, 9, 4] (2 tests, 421 runs).
7. **A merge considers every entry of the other sample.** Stopping once the heap is full keeps the first k entries regardless of their keys, so the merged sample isn't the k best (tests 5 and 9; my override also skipped the kind check, so test 11 caught it as well; 3 tests, 625 runs).
8. **A merge adds the other count.** Otherwise `count()` is wrong after merging: 300 instead of 1,000 in test 5 (3 tests, 889 runs).
9. **The weighted key is u^(1/w), not u × w.** With weights 1, 2 and 7 and k = 1, u × w picked them 2,441 / 12,922 / 84,637 times instead of 10,000 / 20,000 / 70,000: it favours heavy items more than proportionally (tests 6 and 7, 452 runs).
10. **And not u^w.** That reverses the preference: the lightest item was picked 60,867 times (tests 6 and 7, 471 runs).
11. **The weighted heap evicts the worst key.** Evicting the best one keeps the k worst: weight 1 picked 64,134 times (tests 6 and 7, 473 runs).
12. **Reject weights that are 0, negative, NaN or infinite.** log(u)/0 is −∞ (never kept) or NaN, a negative weight turns the order around, and NaN keys break the heap's ordering silently. The mutant passed all 2,000 random runs, because the generator only uses good weights; only test 8 catches it (1 test, 0 runs).
- **Harmless:** evicting on a tie too (`<=` instead of `<`; ties between random doubles essentially never happen and only decide between two equally good items), computing the weighted key as u^(1/w) itself instead of its logarithm (the same order, since log is increasing), and writing R's test as `j <= k - 1` instead of `j < k` (the same condition for integers). Each passed all 12 tests and all 2,000 random runs. The logarithm still matters in production: 0.5^(1/0.0001) underflows to 0.0, so with tiny weights the u^(1/w) form makes many keys tie at zero, while log(0.5)/0.0001 = −6,931.5 is fine.

## 7. The full program
> **In one line:** the four samplers, their mutants, the tests, the model check, and the experiments, in one file.
>
> **Picture:** the whole gate, auditor included.

```java
import java.util.*; import java.util.function.*;

public class SamplerLab {                                                       // keep k items from a stream of unknown length, uniformly or by weight, and merge samples from shards
    static long mix(long seed) { return new SplittableRandom(seed).nextLong(); }   // spread nearby seeds: java.util.Random gives correlated first draws for seeds 1 apart
    interface Rng { double nextDouble(); long nextLong(long bound); int nextInt(int bound); }
    static final class Seeded implements Rng {                                   // java.util.Random, counting the draws
        final Random r; long draws; Seeded(long seed) { r = new Random(mix(seed)); }
        public double nextDouble() { draws++; return r.nextDouble(); } public long nextLong(long b) { draws++; return r.nextLong(b); } public int nextInt(int b) { draws++; return r.nextInt(b); }
    }

    static abstract class Sampler {
        final int k; final Rng rnd; long n;                                      // n: items offered so far
        Sampler(int k, Rng rnd) { if (k <= 0) throw new IllegalArgumentException("k must be positive"); this.k = k; this.rnd = rnd; }
        void offer(long x) { offer(x, 1.0); }
        abstract void offer(long x, double w);
        abstract List<Long> items();
        List<Long> sample() { List<Long> s = new ArrayList<>(items()); Collections.sort(s); return s; }   // a sorted copy
        long count() { return n; }
        void merge(Sampler o) { throw new UnsupportedOperationException("a plain reservoir doesn't keep what merging needs; use a keyed one"); }
    }

    static class ResR extends Sampler {                                          // Algorithm R: item number n (0-based) replaces a random slot with probability k / (n + 1)
        final ArrayList<Long> res = new ArrayList<>();
        ResR(int k, Rng r) { super(k, r); }
        long draw() { return rnd.nextLong(n + 1); }                              // uniform in [0, n]
        void offer(long x, double w) { if (res.size() < k) res.add(x); else { long j = draw(); if (j < k) res.set((int) j, x); } n++; }
        List<Long> items() { return res; }
    }

    static class ResL extends Sampler {                                          // Algorithm L (Li, 1994): jump straight to the next item that will be kept
        final ArrayList<Long> res = new ArrayList<>(); double W; long next;
        ResL(int k, Rng r) { super(k, r); }
        double u() { return 1 - rnd.nextDouble(); }                              // in (0, 1], so log(u) is finite
        void shrink() { W *= Math.exp(Math.log(u()) / k); }
        void step() { double g = Math.floor(Math.log(u()) / Math.log(1 - W)); next = g >= Long.MAX_VALUE - next - 1 ? Long.MAX_VALUE : next + (long) g + 1; }
        void offer(long x, double w) {
            if (res.size() < k) { res.add(x); if (res.size() == k) { W = Math.exp(Math.log(u()) / k); next = n; step(); } }
            else if (n == next) { res.set(rnd.nextInt(k), x); shrink(); step(); }
            n++;
        }
        List<Long> items() { return res; }
    }

    record Entry(double key, long item) {}
    static abstract class Keyed extends Sampler {                                // keep the k best random keys; two samples merge by keeping the k best of both
        final PriorityQueue<Entry> heap;                                         // the worst kept key on top, ready to be evicted
        Keyed(int k, Rng r, Comparator<Entry> worstFirst) { super(k, r); heap = new PriorityQueue<>(worstFirst); }
        abstract boolean better(double a, double b);
        void add(Entry e) { if (heap.size() < k) heap.add(e); else if (better(e.key(), heap.peek().key())) { heap.poll(); heap.add(e); } }
        List<Long> items() { List<Long> l = new ArrayList<>(); for (Entry e : heap) l.add(e.item()); return l; }
        void merge(Sampler o) { if (!(o instanceof Keyed q) || q.getClass() != getClass()) throw new IllegalArgumentException("can only merge the same kind"); for (Entry e : q.heap) add(e); n += q.n; }
    }
    static class BottomK extends Keyed {                                         // uniform: a random key per item, keep the k smallest
        BottomK(int k, Rng r) { super(k, r, (a, b) -> Double.compare(b.key(), a.key())); }
        boolean better(double a, double b) { return a < b; }
        void offer(long x, double w) { add(new Entry(rnd.nextDouble(), x)); n++; }
    }
    static class Weighted extends Keyed {                                        // A-Res (Efraimidis and Spirakis): key u^(1/w), kept as log(u) / w; keep the k largest
        Weighted(int k, Rng r) { super(k, r, Comparator.comparingDouble(Entry::key)); }
        boolean better(double a, double b) { return a > b; }
        double key(double w) { return Math.log(1 - rnd.nextDouble()) / w; }
        void check(double w) { if (!(w > 0) || Double.isInfinite(w)) throw new IllegalArgumentException("weight must be positive and finite: " + w); }
        void offer(long x, double w) { check(w); add(new Entry(key(w), x)); n++; }
    }

    interface Mk { Sampler mk(int k, Rng r); }
    record Kit(Mk r, Mk l, Mk bk, Mk w) {}
    static final Kit REAL = new Kit(ResR::new, ResL::new, BottomK::new, Weighted::new);
    static final Map<String, Kit> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static Kit withR(Mk m) { return new Kit(m, REAL.l(), REAL.bk(), REAL.w()); } static Kit withL(Mk m) { return new Kit(REAL.r(), m, REAL.bk(), REAL.w()); }
    static Kit withBk(Mk m) { return new Kit(REAL.r(), REAL.l(), m, REAL.w()); } static Kit withW(Mk m) { return new Kit(REAL.r(), REAL.l(), REAL.bk(), m); }
    static Kit withKeyed(Function<Boolean, Mk> f) { return new Kit(REAL.r(), REAL.l(), f.apply(false), f.apply(true)); }
    static {
        MUTANTS.put("R draws j from [0, n) instead of [0, n]", withR((k, r) -> new ResR(k, r) { long draw() { return rnd.nextLong(n); } }));
        MUTANTS.put("R keeps with probability k / (n + 1) but always replaces slot n mod k", withR((k, r) -> new ResR(k, r) { void offer(long x, double w) {
            if (res.size() < k) res.add(x); else { long j = draw(); if (j < k) res.set((int) (n % k), x); } n++; } }));
        MUTANTS.put("R fills only k - 1 slots before replacing", withR((k, r) -> new ResR(k, r) { void offer(long x, double w) {
            if (res.size() < k - 1) res.add(x); else { long j = draw(); if (j < k) { if (j < res.size()) res.set((int) j, x); else res.add(x); } } n++; } }));
        MUTANTS.put("L never shrinks W after a replacement", withL((k, r) -> new ResL(k, r) { void shrink() { u(); } }));
        MUTANTS.put("L's jump leaves out the + 1", withL((k, r) -> new ResL(k, r) { void step() { double g = Math.floor(Math.log(u()) / Math.log(1 - W)); next = next + (long) g; } }));
        MUTANTS.put("sample() returns the reservoir itself, unsorted", withR((k, r) -> new ResR(k, r) { List<Long> sample() { return res; } }));
        MUTANTS.put("merge stops adding once the heap is full", withKeyed(wt -> (k, r) -> {
            Sampler s = wt ? new Weighted(k, r) { void merge(Sampler o) { for (Entry e : ((Keyed) o).heap) if (heap.size() < k) add(e); n += o.n; } }
                           : new BottomK(k, r) { void merge(Sampler o) { for (Entry e : ((Keyed) o).heap) if (heap.size() < k) add(e); n += o.n; } }; return s; }));
        MUTANTS.put("merge doesn't add the other count", withKeyed(wt -> (k, r) -> {
            Sampler s = wt ? new Weighted(k, r) { void merge(Sampler o) { for (Entry e : ((Keyed) o).heap) add(e); } }
                           : new BottomK(k, r) { void merge(Sampler o) { for (Entry e : ((Keyed) o).heap) add(e); } }; return s; }));
        MUTANTS.put("weighted key u x w instead of u^(1/w)", withW((k, r) -> new Weighted(k, r) { double key(double w) { return (1 - rnd.nextDouble()) * w; } }));
        MUTANTS.put("weighted key u^w instead of u^(1/w)", withW((k, r) -> new Weighted(k, r) { double key(double w) { return Math.log(1 - rnd.nextDouble()) * w; } }));
        MUTANTS.put("weighted heap evicts the best key instead of the worst", withW((k, r) -> new Weighted(k, r) { boolean better(double a, double b) { return a < b; } }));
        MUTANTS.put("a weight of 0, a negative one or NaN is accepted", withW((k, r) -> new Weighted(k, r) { void check(double w) { } }));
        HARMLESS.put("evict on a tie too (<= instead of <)", withBk((k, r) -> new BottomK(k, r) { boolean better(double a, double b) { return a <= b; } }));
        HARMLESS.put("weighted key computed as u^(1/w) itself, not its log", withW((k, r) -> new Weighted(k, r) { double key(double w) { return Math.pow(1 - rnd.nextDouble(), 1 / w); } }));
        HARMLESS.put("R tests j <= k - 1 instead of j < k", withR((k, r) -> new ResR(k, r) { void offer(long x, double w) { if (res.size() < k) res.add(x); else { long j = draw(); if (j <= k - 1) res.set((int) j, x); } n++; } }));
    }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) { String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); } expect(name, got == null, got); }
    static final class Script implements Rng {                                   // plays a fixed list of choices, and checks each bound asked for
        final long[] c; final long[] bounds; int i; Script(long[] c, long[] bounds) { this.c = c; this.bounds = bounds; }
        public long nextLong(long b) { if (i >= c.length || b != bounds[i]) throw new IllegalStateException("bound " + b); return c[i++]; }
        public double nextDouble() { throw new IllegalStateException("double"); } public int nextInt(int b) { throw new IllegalStateException("int"); }
    }
    static Rng replay(long seedA, long nA, long seedB) {                         // seedA's draws for the first nA calls, then seedB's: one pass that equals two shards
        Random a = new Random(mix(seedA)), b = new Random(mix(seedB)); long[] used = { 0 };
        return new Rng() { Random pick() { return used[0]++ < nA ? a : b; } public double nextDouble() { return pick().nextDouble(); } public long nextLong(long x) { return pick().nextLong(x); } public int nextInt(int x) { return pick().nextInt(x); } };
    }
    static long[] counts(Mk mk, int n, int k, int runs, long seed0) { long[] c = new long[n]; for (int t = 0; t < runs; t++) { Sampler s = mk.mk(k, new Seeded(seed0 + t)); for (int i = 0; i < n; i++) s.offer(i); for (long x : s.sample()) c[(int) x]++; } return c; }
    static String within(long[] c, double want, double tol) { for (int i = 0; i < c.length; i++) if (Math.abs(c[i] - want) > tol) return "item " + i + ": " + c[i]; return null; }
    static void suite(Kit kit) {
        test("1 k = 8: 5 items are all kept and counted by all four; 8 items into R and L keep exactly those 8", () -> {
            for (Mk mk : List.of(kit.r(), kit.l(), kit.bk(), kit.w())) { Sampler s = mk.mk(8, new Seeded(1)); for (int i = 0; i < 5; i++) s.offer(10 + i); if (!s.sample().equals(List.of(10L, 11L, 12L, 13L, 14L)) || s.count() != 5) return s.sample() + " " + s.count(); }
            for (Mk mk : List.of(kit.r(), kit.l())) { Sampler s = mk.mk(8, new Seeded(2)); for (int i = 0; i < 8; i++) s.offer(i); if (!s.sample().equals(List.of(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L))) return s.sample().toString(); } return null; });
        test("2 R exactly: n = 5, k = 2 under all 60 equally likely draw sequences, each of the 10 pairs is the sample 6 times", () -> { Map<List<Long>, Integer> m = new HashMap<>();
            for (int a = 0; a < 3; a++) for (int b = 0; b < 4; b++) for (int c = 0; c < 5; c++) { Sampler s = kit.r().mk(2, new Script(new long[] { a, b, c }, new long[] { 3, 4, 5 })); for (int i = 0; i < 5; i++) s.offer(i); m.merge(s.sample(), 1, Integer::sum); }
            return m.size() == 10 && m.values().stream().allMatch(v -> v == 6) ? null : m.toString(); });
        test("3 n = 10, k = 3, 100,000 seeds: R, L and bottom-k keep every item 30,000 +- 600 times", () -> {
            for (Mk mk : List.of(kit.r(), kit.l(), kit.bk())) { String e = within(counts(mk, 10, 3, 100_000, 300), 30_000, 600); if (e != null) return e; } return null; });
        test("4 L, n = 10,000, k = 10, 2,000 seeds: each tenth of the stream holds 2,000 +- 200 kept items, using under 3% of R's draws", () -> { long[] dec = new long[10]; long draws = 0;
            for (int t = 0; t < 2_000; t++) { Seeded r = new Seeded(400 + t); Sampler s = kit.l().mk(10, r); for (int i = 0; i < 10_000; i++) s.offer(i); for (long x : s.sample()) dec[(int) (x / 1_000)]++; draws += r.draws; }
            String e = within(dec, 2_000, 200); if (e != null) return "tenth " + e; return draws < 0.03 * 2_000 * (10_000 - 10) ? null : draws + " draws"; });
        test("5 bottom-k merge: shards of 300 and 700 items merged equal one pass over the 1,000 with the same keys (sample and count)", () -> {
            for (int t = 0; t < 50; t++) { Sampler a = kit.bk().mk(20, new Seeded(500 + t)), b = kit.bk().mk(20, new Seeded(600 + t)), one = kit.bk().mk(20, replay(500 + t, 300, 600 + t));
                for (int i = 0; i < 300; i++) { a.offer(i); one.offer(i); } for (int i = 300; i < 1_000; i++) { b.offer(i); one.offer(i); }
                a.merge(b); if (!a.sample().equals(one.sample()) || a.count() != 1_000) return "run " + t + ": " + a.count(); } return null; });
        test("6 weighted, k = 1, weights 1, 2, 7, 100,000 seeds: picked 10,000 / 20,000 / 70,000 +- 700", () -> { long[] c = new long[3]; double[] w = { 1, 2, 7 };
            for (int t = 0; t < 100_000; t++) { Sampler s = kit.w().mk(1, new Seeded(700 + t)); for (int i = 0; i < 3; i++) s.offer(i, w[i]); c[(int) (long) s.sample().get(0)]++; }
            return Math.abs(c[0] - 10_000) <= 700 && Math.abs(c[1] - 20_000) <= 700 && Math.abs(c[2] - 70_000) <= 700 ? null : Arrays.toString(c); });
        test("7 weighted, k = 2, weights 1, 2, 3, 4, 100,000 seeds: each item's share within 0.01 of exact successive sampling", () -> { double[] w = { 1, 2, 3, 4 }, ex = exact2(w); long[] c = new long[4];
            for (int t = 0; t < 100_000; t++) { Sampler s = kit.w().mk(2, new Seeded(800 + t)); for (int i = 0; i < 4; i++) s.offer(i, w[i]); for (long x : s.sample()) c[(int) x]++; }
            for (int i = 0; i < 4; i++) if (Math.abs(c[i] / 100_000.0 - ex[i]) > 0.01) return String.format("item %d: %.4f, exact %.4f", i, c[i] / 100_000.0, ex[i]); return null; });
        test("8 rejected: k = 0 for all four; weights 0, -1, NaN and infinity for weighted", () -> { int ok = 0;
            for (Mk mk : List.of(kit.r(), kit.l(), kit.bk(), kit.w())) try { mk.mk(0, new Seeded(1)); } catch (IllegalArgumentException e) { ok++; }
            for (double w : new double[] { 0, -1, Double.NaN, Double.POSITIVE_INFINITY }) try { kit.w().mk(3, new Seeded(1)).offer(1, w); } catch (IllegalArgumentException e) { ok++; }
            return ok == 8 ? null : ok + " of 8 rejected"; });
        test("9 weighted merge: shards of 400 and 600 items with random weights equal one pass (sample and count)", () -> {
            for (int t = 0; t < 50; t++) { Random wr = new Random(mix(t)); double[] w = new double[1_000]; for (int i = 0; i < 1_000; i++) w[i] = 0.1 + 10 * wr.nextDouble();
                Sampler a = kit.w().mk(15, new Seeded(900 + t)), b = kit.w().mk(15, new Seeded(950 + t)), one = kit.w().mk(15, replay(900 + t, 400, 950 + t));
                for (int i = 0; i < 400; i++) { a.offer(i, w[i]); one.offer(i, w[i]); } for (int i = 400; i < 1_000; i++) { b.offer(i, w[i]); one.offer(i, w[i]); }
                a.merge(b); if (!a.sample().equals(one.sample()) || a.count() != 1_000) return "run " + t; } return null; });
        test("10 sample() is a sorted copy: clearing it changes nothing; count() counts every offer", () -> {
            for (Mk mk : List.of(kit.r(), kit.l(), kit.bk(), kit.w())) { Sampler s = mk.mk(4, new Seeded(3)); for (int i = 20; i > 0; i--) s.offer(i); List<Long> a = s.sample(); List<Long> sorted = new ArrayList<>(a); Collections.sort(sorted);
                if (!a.equals(sorted)) return "unsorted " + a; a.clear(); if (s.sample().size() != 4 || s.count() != 20) return s.sample() + " " + s.count(); } return null; });
        test("11 merging: an empty sampler changes nothing, into an empty one copies, R and L refuse, a different kind is refused", () -> {
            Sampler a = kit.bk().mk(5, new Seeded(4)); for (int i = 0; i < 50; i++) a.offer(i); List<Long> before = a.sample(); a.merge(kit.bk().mk(5, new Seeded(5)));
            if (!a.sample().equals(before) || a.count() != 50) return "empty merge"; Sampler e = kit.bk().mk(5, new Seeded(6)); e.merge(a); if (!e.sample().equals(before) || e.count() != 50) return "into empty";
            int refused = 0; for (Mk mk : List.of(kit.r(), kit.l())) try { mk.mk(3, new Seeded(1)).merge(mk.mk(3, new Seeded(2))); } catch (UnsupportedOperationException x) { refused++; }
            try { a.merge(kit.w().mk(5, new Seeded(7))); } catch (IllegalArgumentException x) { refused++; } return refused == 3 ? null : refused + " of 3 refused"; });
        test("12 the same seed gives the same sample twice, for all four", () -> {
            for (Mk mk : List.of(kit.r(), kit.l(), kit.bk(), kit.w())) { List<List<Long>> two = new ArrayList<>(); for (int z = 0; z < 2; z++) { Sampler s = mk.mk(6, new Seeded(42)); for (int i = 0; i < 500; i++) s.offer(i, 1 + i % 5); two.add(s.sample()); }
                if (!two.get(0).equals(two.get(1))) return two.toString(); } return null; });
    }
    static double[] exact2(double[] w) {                                         // P(item i is in a weighted sample of 2 without replacement), drawing proportional to weight
        double tot = Arrays.stream(w).sum(); double[] p = new double[w.length];
        for (int i = 0; i < w.length; i++) { p[i] = w[i] / tot; for (int j = 0; j < w.length; j++) if (j != i) p[i] += w[j] / tot * w[i] / (tot - w[j]); } return p;
    }
    static int failsOf(Kit kit) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(kit); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    // the model: the same rules written again, with the same random draws: R and L from the textbook pseudocode (1-based), keyed samplers by keeping every (key, item) ever seen in order
    static final class Model {
        final int kind, k; final Random rnd; long n; final List<Long> res = new ArrayList<>(); final TreeSet<double[]> all; long seq; double W; long i1;   // i1: 1-based index of the next item to keep (L)
        Model(int kind, int k, long seed) { this.kind = kind; this.k = k; rnd = new Random(mix(seed));
            all = new TreeSet<>((a, b) -> a[0] != b[0] ? (kind == 2 ? Double.compare(a[0], b[0]) : Double.compare(b[0], a[0])) : Double.compare(a[2], b[2])); }   // every entry ever seen, best first (never evicts)
        void offer(long x, double w) {
            n++;                                                                  // this item's 1-based index
            switch (kind) {
                case 0 -> { if (n <= k) res.add(x); else { long j = rnd.nextLong(n); if (j < k) res.set((int) j, x); } }
                case 1 -> { if (n <= k) { res.add(x); if (n == k) { W = Math.exp(Math.log(1 - rnd.nextDouble()) / k); i1 = k + skip(); } }
                            else if (n == i1) { res.set(rnd.nextInt(k), x); W = W * Math.exp(Math.log(1 - rnd.nextDouble()) / k); i1 = i1 + skip(); } }
                case 2 -> all.add(new double[] { rnd.nextDouble(), x, seq++ });
                default -> all.add(new double[] { Math.log(1 - rnd.nextDouble()) / w, x, seq++ });
            }
        }
        long skip() { double g = Math.floor(Math.log(1 - rnd.nextDouble()) / Math.log(1 - W)) + 1; return g > 1e18 ? (long) 1e18 : (long) g; }
        void absorb(Model o) { for (double[] e : o.all) all.add(new double[] { e[0], e[1], seq++ }); n += o.n; }
        List<Long> sample() {
            List<Long> s = new ArrayList<>();
            if (kind < 2) s.addAll(res);
            else { Iterator<double[]> it = all.iterator(); for (int i = 0; i < k && it.hasNext(); i++) s.add((long) it.next()[1]); }
            Collections.sort(s); return s;
        }
    }
    static String randomRun(Kit kit, long seed, int[] st) {                      // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int kind = r.nextInt(4), k = 1 + r.nextInt(8); long sd = r.nextInt(1_000_000); Mk mk = List.of(kit.r(), kit.l(), kit.bk(), kit.w()).get(kind);
            Sampler s = mk.mk(k, new Seeded(sd)); Model md = new Model(kind, k, sd); double[] ws = { 0.5, 1, 2, 3.7, 10 };
            for (int op = 0, ops = 1 + r.nextInt(120); op < ops; op++) {
                int c = r.nextInt(100);
                if (c < 70) { for (int t = 0, many = r.nextInt(4) == 0 ? 1 + r.nextInt(300) : 1; t < many; t++) { long x = r.nextInt(50); double w = ws[r.nextInt(5)]; s.offer(x, w); md.offer(x, w); if (st != null) st[0]++; } }
                else if (c < 80 && kind >= 2) { long sd2 = r.nextInt(1_000_000); Sampler o = mk.mk(k, new Seeded(sd2)); Model mo = new Model(kind, k, sd2);
                    for (int t = 0, many = r.nextInt(60); t < many; t++) { long x = 100 + r.nextInt(50); double w = ws[r.nextInt(5)]; o.offer(x, w); mo.offer(x, w); }
                    s.merge(o); md.absorb(mo); if (st != null) st[1]++; }
                if (!s.sample().equals(md.sample())) return "op " + op + " (kind " + kind + ", k " + k + "): " + s.sample() + ", model " + md.sample();
                if (s.count() != md.n) return "op " + op + ": count " + s.count() + ", model " + md.n;
                if (st != null) st[2]++;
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
            System.out.printf("  %-68s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first.length() > 90 ? first.substring(0, 90) + "..." : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        int[] st = new int[3]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (R, L, bottom-k or weighted; k 1-8; 1-120 steps of offers and merges): real design fails %d of 2,000%n", realBad);
        System.out.printf("  offers %,d; merges %,d; samples compared %,d%n", st[0], st[1], st[2]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-68s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        experiments();
    }
    static void experiments() {
        System.out.println("uniformity at scale (n = 1,000, k = 10, 100,000 seeds: each item expected 1,000 times; if uniform, the chi-square sum averages 1,000 x (1 - k / n) = 990, sd about 44.5):");
        String[] names = { "R", "L", "bottom-k" }; Mk[] mks = { REAL.r(), REAL.l(), REAL.bk() };
        for (int i = 0; i < 3; i++) { long[] c = counts(mks[i], 1_000, 10, 100_000, 10_000L * (i + 1)); long lo = Long.MAX_VALUE, hi = 0; double chi = 0;
            for (long x : c) { lo = Math.min(lo, x); hi = Math.max(hi, x); chi += (x - 1_000.0) * (x - 1_000.0) / 1_000; }
            System.out.printf("  %-9s kept each item %,d to %,d times; chi-square %.1f%n", names[i], lo, hi, chi); }
        double reps = 0; for (int i = 101; i <= 1_000_000; i++) reps += 100.0 / i;   // expected replacements: item i is kept with chance k / i
        System.out.println("random draws for n = 1,000,000 and k = 100 (theory for L: " + String.format("%,.1f", reps) + " expected replacements of 3 draws each, plus 2 = " + String.format("%,.0f", 3 * reps + 2) + "):");
        for (int i = 0; i < 2; i++) { long sum = 0; long rep = 0; for (int t = 0; t < 20; t++) { Seeded r = new Seeded(77 + t); Sampler s = mks[i].mk(100, r); for (int x = 0; x < 1_000_000; x++) s.offer(x); sum += r.draws; rep++; }
            System.out.printf("  %-2s %,10.0f draws on average over %d runs%n", names[i], sum / (double) rep, rep); }
        System.out.println("weighted inclusion, k = 2, weights 1 to 5, 200,000 seeds (measured / exact successive sampling):");
        double[] w = { 1, 2, 3, 4, 5 }, ex = exact2(w); long[] c = new long[5];
        for (int t = 0; t < 200_000; t++) { Sampler s = REAL.w().mk(2, new Seeded(2_000_000L + t)); for (int i = 0; i < 5; i++) s.offer(i, w[i]); for (long x : s.sample()) c[(int) x]++; }
        StringBuilder sb = new StringBuilder(" "); for (int i = 0; i < 5; i++) sb.append(String.format(" w %.0f: %.4f/%.4f", w[i], c[i] / 200_000.0, ex[i])); System.out.println(sb);
        System.out.printf("  (proportional to weight would be 0.1333 per unit of weight: w 5 would be %.4f, more than its exact share; a sample of 2 can't hold an item twice)%n", 2 * 5 / 15.0);
        System.out.println("merging shards of 900,000 and 100,000 items, k = 100, 200 runs: share of the sample from the small shard (true share 0.1000):");
        double naive = 0, keyed = 0;
        for (int t = 0; t < 200; t++) {
            Sampler a = REAL.r().mk(100, new Seeded(3_000 + t)), b = REAL.r().mk(100, new Seeded(4_000 + t)), ka = REAL.bk().mk(100, new Seeded(5_000 + t)), kb = REAL.bk().mk(100, new Seeded(6_000 + t));
            for (int i = 0; i < 900_000; i++) { a.offer(i); ka.offer(i); } for (int i = 900_000; i < 1_000_000; i++) { b.offer(i); kb.offer(i); }
            List<Long> u = new ArrayList<>(a.sample()); u.addAll(b.sample()); Collections.shuffle(u, new Random(mix(7_000 + t))); naive += u.subList(0, 100).stream().filter(x -> x >= 900_000).count() / 100.0;
            ka.merge(kb); keyed += ka.sample().stream().filter(x -> x >= 900_000).count() / 100.0;
        }
        System.out.printf("  two Algorithm R samples, then 100 picked at random from their 200: %.4f%n  two bottom-k samples merged by key: %.4f%n", naive / 200, keyed / 200);
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 k = 8: 5 items are all kept and counted by all four; 8 items into R and L keep exactly those 8
  PASS 2 R exactly: n = 5, k = 2 under all 60 equally likely draw sequences, each of the 10 pairs is the sample 6 times
  PASS 3 n = 10, k = 3, 100,000 seeds: R, L and bottom-k keep every item 30,000 +- 600 times
  PASS 4 L, n = 10,000, k = 10, 2,000 seeds: each tenth of the stream holds 2,000 +- 200 kept items, using under 3% of R's draws
  PASS 5 bottom-k merge: shards of 300 and 700 items merged equal one pass over the 1,000 with the same keys (sample and count)
  PASS 6 weighted, k = 1, weights 1, 2, 7, 100,000 seeds: picked 10,000 / 20,000 / 70,000 +- 700
  PASS 7 weighted, k = 2, weights 1, 2, 3, 4, 100,000 seeds: each item's share within 0.01 of exact successive sampling
  PASS 8 rejected: k = 0 for all four; weights 0, -1, NaN and infinity for weighted
  PASS 9 weighted merge: shards of 400 and 600 items with random weights equal one pass (sample and count)
  PASS 10 sample() is a sorted copy: clearing it changes nothing; count() counts every offer
  PASS 11 merging: an empty sampler changes nothing, into an empty one copies, R and L refuse, a different kind is refused
  PASS 12 the same seed gives the same sample twice, for all four
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  R draws j from [0, n) instead of [0, n]                              killed by 2 tests | random runs: fails   483 of 2,000; first: seed 12: op 10 (kind 0, k 5): [0, 10, 12, 13, 46], model [0, 10, 13, 46, 48]
  R keeps with probability k / (n + 1) but always replaces slot n mod k killed by 2 tests | random runs: fails   416 of 2,000; first: seed 12: op 10 (kind 0, k 5): [0, 10, 12, 13, 46], model [0, 10, 13, 46, 48]
  R fills only k - 1 slots before replacing                            killed by 3 tests | random runs: fails   485 of 2,000; first: seed 12: op 8 (kind 0, k 5): [0, 12, 13, 46], model [0, 12, 13, 46, 48]
  L never shrinks W after a replacement                                killed by 2 tests | random runs: fails   511 of 2,000; first: seed 2: op 2 (kind 1, k 7): [4, 7, 10, 20, 31, 34, 49], model [1, 13, 14, 23, 33, 35, 45]
  L's jump leaves out the + 1                                          killed by 2 tests | random runs: fails   516 of 2,000; first: seed 2: op 2 (kind 1, k 7): [11, 21, 23, 24, 39, 43, 45], model [1, 13, 14, 23, 33, 35, 45...
  sample() returns the reservoir itself, unsorted                      killed by 2 tests | random runs: fails   421 of 2,000; first: seed 12: op 1 (kind 0, k 5): [48, 12], model [12, 48]
  merge stops adding once the heap is full                             killed by 3 tests | random runs: fails   625 of 2,000; first: seed 1: op 3 (kind 3, k 1): [37], model [121]
  merge doesn't add the other count                                    killed by 3 tests | random runs: fails   889 of 2,000; first: seed 1: op 3: count 177, model 226
  weighted key u x w instead of u^(1/w)                                killed by 2 tests | random runs: fails   452 of 2,000; first: seed 1: op 1 (kind 3, k 1): [34], model [37]
  weighted key u^w instead of u^(1/w)                                  killed by 2 tests | random runs: fails   471 of 2,000; first: seed 1: op 1 (kind 3, k 1): [13], model [37]
  weighted heap evicts the best key instead of the worst               killed by 2 tests | random runs: fails   473 of 2,000; first: seed 1: op 1 (kind 3, k 1): [27], model [37]
  a weight of 0, a negative one or NaN is accepted                     killed by 1 test  | random runs: fails     0 of 2,000; first: -
  12/12 mutants killed
random runs (R, L, bottom-k or weighted; k 1-8; 1-120 steps of offers and merges): real design fails 0 of 2,000
  offers 3,208,778; merges 5,766; samples compared 119,365
variants that look like bugs but never broke a random run (tests they fail are shown):
  evict on a tie too (<= instead of <)                                 0 failing tests, fails 0 of 2,000
  weighted key computed as u^(1/w) itself, not its log                 0 failing tests, fails 0 of 2,000
  R tests j <= k - 1 instead of j < k                                  0 failing tests, fails 0 of 2,000
uniformity at scale (n = 1,000, k = 10, 100,000 seeds: each item expected 1,000 times; if uniform, the chi-square sum averages 1,000 x (1 - k / n) = 990, sd about 44.5):
  R         kept each item 906 to 1,106 times; chi-square 1046.6
  L         kept each item 902 to 1,088 times; chi-square 960.0
  bottom-k  kept each item 915 to 1,094 times; chi-square 1003.8
random draws for n = 1,000,000 and k = 100 (theory for L: 920.5 expected replacements of 3 draws each, plus 2 = 2,764):
  R     999,900 draws on average over 20 runs
  L       2,777 draws on average over 20 runs
weighted inclusion, k = 2, weights 1 to 5, 200,000 seeds (measured / exact successive sampling):
  w 1: 0.1502/0.1512 w 2: 0.2916/0.2913 w 3: 0.4183/0.4178 w 4: 0.5290/0.5267 w 5: 0.6109/0.6130
  (proportional to weight would be 0.1333 per unit of weight: w 5 would be 0.6667, more than its exact share; a sample of 2 can't hold an item twice)
merging shards of 900,000 and 100,000 items, k = 100, 200 runs: share of the sample from the small shard (true share 0.1000):
  two Algorithm R samples, then 100 picked at random from their 200: 0.4997
  two bottom-k samples merged by key: 0.0997
```

- **Uniformity at scale:** with n = 1,000 and k = 10, each item should be kept 1,000 times in 100,000 runs. The chi-square sum Σ (count − 1,000)² / 1,000 averages 1,000 × (1 − k/n) = 990 when each count is binomial with p = 0.01, with a spread of about 44.5. R gave 1,046.6 (+1.3 spreads), L 960.0 (−0.7) and bottom-k 1,003.8 (+0.3). Before the seeding fix, R gave 767 and bottom-k 367: too even, not too uneven, the sign of draws that are not independent.
- **Draws:** R draws once per item after the first k, so 999,900 for a million items. L draws 3 numbers per replacement (the slot, the shrink and the next skip) plus 2 at the start; the expected number of replacements is Σ k/i for i from k + 1 to n, 920.5 here, so 2,764 draws; measured 2,777 on average over 20 runs.
- **Weighted:** for weights 1 to 5 and k = 2, the exact chance that item i is in two successive weighted draws is w_i/W + Σ_{j≠i} (w_j/W) × w_i/(W − w_j); the measured shares were within 0.0023 of it. "In proportion to weight" can't hold exactly for k > 1: item 5 would need 0.6667 and gets 0.6130, because once drawn it can't be drawn again.
- **Merging:** the true share of the small shard is 0.1. Picking 100 of the 200 items in two R samples ignores that one sample stands for 900,000 items and the other for 100,000, and gives each half: 0.4997. Bottom-k keys are comparable across shards, so the merged sample is the bottom 100 of all keys: 0.0997.

## 8. How the built-in pieces work inside
> **In one line:** a few JDK pieces do the work, and one of them caused today's bug.
>
> **Picture:** the gatekeeper's dice, and how they are made.

- **`new Random(seed)`:** a 48-bit linear congruential generator. The seed is only XORed with 0x5DEECE66D, and each step multiplies by that constant and adds 11. Nearby seeds stay nearby through the first step's high bits, so the first draws of seeds 300 to 307 were all about 0.75. Use one generator and keep drawing from it, or spread seeds first.
- **`new SplittableRandom(seed).nextLong()`:** adds a large odd constant and runs a 64-bit mixing function (as I know it, a variant of MurmurHash3's finalizer), so seeds 1 apart give unrelated outputs. That is `mix`.
- **`Random.nextLong(bound)`:** a default method of `RandomGenerator` since JDK 17. It rejects and redraws values that would make the result uneven, so every value in [0, bound) is equally likely. `(int) (nextDouble() * n)` is nearly uniform but not exactly.
- **`1 - nextDouble()`:** `nextDouble()` returns [0, 1), so 1 − it is in (0, 1] and `Math.log` never sees 0 (log 0 is −∞, and −∞ / log(1 − W) would jump to the end of time).
- **`PriorityQueue` with the worst kept key on top:** `peek` is O(1) and `poll` plus `add` O(log k), so a non-kept item costs one comparison. Its iterator has no order, which is why `sample()` sorts.
- **`Math.floor(log u / log(1 − W))`:** the number of failures before the first success in trials with success chance W, a geometric draw by inversion. `step` saturates at `Long.MAX_VALUE` so a huge skip can't overflow.

## 9. Dry run of three tests
> **In one line:** follow the numbers by hand.
>
> **Picture:** the gatekeeper showing her working on a chalkboard.

- **Test 2, R with n = 5 and k = 2:** items 0 and 1 fill the slots. Item 2 draws from [0, 2] (3 choices), item 3 from [0, 3] (4), item 4 from [0, 4] (5): 3 × 4 × 5 = 60 sequences, each equally likely. There are C(5, 2) = 10 pairs, and each appeared 6 times. Why in general: item i (from 1) is kept on arrival with chance k/i, and survives item j > i with chance 1 − (k/j)(1/k) = (j − 1)/j, so it ends in the sample with (k/i) × (i/(i + 1)) × ... × ((n − 1)/n) = k/n.
- **Test 6, weighted with k = 1 and weights 1, 2, 7:** the item with the largest u^(1/w) wins. P(U^(1/w) ≤ t) = t^w, so the largest of independent keys is item i with chance w_i / Σ w: 0.1, 0.2 and 0.7, or 10,000 / 20,000 / 70,000 of 100,000, with a spread of at most 145. The bound of 700 is nearly 5 spreads.
- **Test 5, merging bottom-k:** one pass over items 0 to 999 uses seed A's draws for the first 300 and seed B's for the rest (`replay`), so every item gets the same key it gets in the two shards. The k smallest keys of the union are the k smallest of (the k smallest of shard A ∪ the k smallest of shard B), since a key that isn't among its own shard's k smallest can't be among the union's. So the merged sample equals the one-pass sample exactly, in all 50 runs.

## 10. Concurrency and time: the cost of an offer, timed
> **In one line:** tens of nanoseconds per item with a draw each, a few without, and merging is how threads share the work.
>
> **Picture:** the gatekeeper's speed with dice for everyone against a gatekeeper who knows how many to wave through.

```java
import java.util.*;

public class SamplerTimed {                                                      // the cost of one offer for each sampler; times change on every run
    static long sink;
    static double perOffer(SamplerLab.Mk mk, int k, long n, boolean weighted) {
        SamplerLab.Seeded r = new SamplerLab.Seeded(11); SamplerLab.Sampler s = mk.mk(k, r);
        long t0 = System.nanoTime(); for (long i = 0; i < n; i++) s.offer(i, weighted ? 1 + (i & 7) : 1.0); long t1 = System.nanoTime();
        sink += s.sample().get(0) + r.draws; return (t1 - t0) / (double) n;
    }
    public static void main(String[] a) {
        String[] names = { "Algorithm R", "Algorithm L", "bottom-k", "weighted (A-Res)" };
        SamplerLab.Mk[] mks = { SamplerLab.REAL.r(), SamplerLab.REAL.l(), SamplerLab.REAL.bk(), SamplerLab.REAL.w() };
        for (int i = 0; i < 4; i++) for (int w = 0; w < 3; w++) perOffer(mks[i], 100, 2_000_000, i == 3);              // warm-up
        System.out.println("ns per offer, n = 20,000,000 items, k = 100:");
        for (int i = 0; i < 4; i++) System.out.printf("  %-17s %6.2f ns%n", names[i], perOffer(mks[i], 100, 20_000_000, i == 3));
        System.out.println("ns per offer, n = 20,000,000 items, k = 10,000:");
        for (int i = 0; i < 4; i++) System.out.printf("  %-17s %6.2f ns%n", names[i], perOffer(mks[i], 10_000, 20_000_000, i == 3));
        SamplerLab.Sampler x = SamplerLab.REAL.bk().mk(10_000, new SamplerLab.Seeded(1)), y = SamplerLab.REAL.bk().mk(10_000, new SamplerLab.Seeded(2));
        for (int i = 0; i < 1_000_000; i++) { x.offer(i); y.offer(1_000_000 + i); }
        long t0 = System.nanoTime(); for (int t = 0; t < 50; t++) { SamplerLab.Sampler z = SamplerLab.REAL.bk().mk(10_000, new SamplerLab.Seeded(3)); z.merge(x); z.merge(y); sink += z.count(); } long t1 = System.nanoTime();
        System.out.printf("merging two bottom-k samples of 10,000 into an empty one: %.2f ms%n", (t1 - t0) / 1e6 / 50);
        if (sink == -1) System.out.println();
    }
}
```

Real output (JDK 21):

```text
ns per offer, n = 20,000,000 items, k = 100:
  Algorithm R        20.75 ns
  Algorithm L         2.63 ns
  bottom-k           20.02 ns
  weighted (A-Res)   38.28 ns
ns per offer, n = 20,000,000 items, k = 10,000:
  Algorithm R        20.09 ns
  Algorithm L         2.83 ns
  bottom-k           20.53 ns
  weighted (A-Res)   39.41 ns
merging two bottom-k samples of 10,000 into an empty one: 2.38 ms
```

- **Over 7 runs, k = 100:** an offer cost 19.6–21.5 ns with R, 2.5–2.9 ns with L, 19.9–21.3 ns with bottom-k and 37.1–43.1 ns with weighted keys (20,000,000 items each). With k = 10,000: 20.1–23.7, 2.8–3.3, 20.5–26.5 and 38.9–43.8 ns.
- **Why:** R and bottom-k make one random draw per item (`nextLong(bound)` or `nextDouble`, plus a comparison); weighted adds a `Math.log`; L makes about 3,700 draws in 20,000,000 items with k = 100 (about 228,000 with k = 10,000, from 3 k ln(n/k)) and otherwise only compares a counter. A larger k means more replacements and a deeper heap, a small cost.
- **Merging two bottom-k samples of 10,000 into an empty one:** 2.4–4.8 ms (20,000 heap insertions).
- **For concurrency:** a sampler is not thread-safe (`offer` updates n, the reservoir and W). Options: a lock around `offer` (simple, but an uncontended lock costs about as much as the 20 ns of work, and a contended one far more); one keyed sampler per thread, merged when a sample is read, which the merge tests make exact; or one sampler per partition of a stream (Kafka partitions, Spark tasks), merged at the end. Plain R samples need the counts to merge (section 11).

## 11. Extensibility: likely follow-ups
> **In one line:** merging plain reservoirs, time windows, distributed sampling, and bigger k.
>
> **Picture:** the festival's next season.

- **Merging two R samples correctly:** if the samples stand for n₁ and n₂ items, draw how many of the k come from the first from the hypergeometric distribution (k draws from n₁ + n₂ without replacement) and take that many at random from each. The lab's naive merge skipped the counts and gave the small shard half the sample.
- **Sampling the last hour, not all time:** a sliding window can't be done with a fixed reservoir. Options: bottom-k with timestamps, keeping more than k and dropping expired entries (priority sampling over a window), or one reservoir per minute merged on read.
- **Decay:** weighted keys with w = e^(λ t) make recent items count more; as I know it, Dropwizard's `ExponentiallyDecayingReservoir` does this and rescales keys periodically so that e^(λ t) doesn't overflow.
- **Distributed:** each node keeps a bottom-k sample with keys from a hash of the item instead of a random draw; then the same item gets the same key everywhere, duplicates collapse, and the merge is a k-smallest of the nodes' samples (the k-minimum-values sketch, a relative of Day 75's HyperLogLog).
- **Sampling a fixed fraction instead of a fixed count:** keep each item with chance p (Bernoulli sampling); the size varies, but nothing is ever evicted, and with hashed keys the decision is consistent across services (trace sampling).
- **Large k:** keep the reservoir in an array and generate skips with L; memory is k items.

## 12. Common mistakes
> **In one line:** each of these appeared in today's runs.
>
> **Picture:** the gatekeeper's mix-ups.

1. **Seeding runs with consecutive numbers in `java.util.Random`** (chi-square 367 where 990 was expected; first draws all about 0.75).
2. **Drawing from [0, n) instead of [0, n]** (late items favoured; item 0 kept 22,223 times instead of 30,000).
3. **Replacing a fixed slot** (4 of 10 pairs impossible).
4. **Forgetting to shrink W, or the + 1 in L's jump** (all samples from the end, or none after the first replacement).
5. **Merging plain reservoirs by picking at random** (0.4997 for a shard holding 0.1).
6. **Weighted keys u × w or u^w** (2,441 picks for weight 1 instead of 10,000; or the order reversed).
7. **Accepting a weight of 0, a negative weight or NaN** (no random run catches it; a test must).
8. **Returning the internal reservoir** (unsorted, and the caller can change it).
9. **Expecting "proportional to weight" for k > 1** (weight 5 of 15 gets 0.6130, not 0.6667).
10. **Setting a bound from intuition** (my 1% bound for L; the formula said 2.08%).

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the head gatekeeper's form.

- [ ] Fewer than k items: all kept; exactly k: all kept.
- [ ] R: j uniform in [0, n] counting from 0 (or [1, n] counting from 1); replace slot j if j < k.
- [ ] L: W starts at u^(1/k), shrinks by u^(1/k) per replacement; skip ⌊log u / log(1 − W)⌋, next = current + skip + 1; u in (0, 1]; no overflow.
- [ ] Bottom-k: keep the k smallest; evict the largest; ties don't matter.
- [ ] Weighted: key log(u)/w, keep the k largest; reject w ≤ 0, NaN, infinity.
- [ ] Merge: every entry of the other heap considered; counts added; same kind only; R and L refuse (or merge with counts).
- [ ] `sample()` returns a copy; order stated.
- [ ] Seeds spread (or one generator per sampler drawn from a single source); the same seed reproduces.
- [ ] Not shared between threads without a lock, or one per thread and merged.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the festival's FAQ.

1. **How do you pick k random items from a stream of unknown length?** Reservoir sampling: keep the first k; item number n (from 1) replaces a random kept item with chance k/n. Every item ends in the sample with chance k/n.
2. **Prove it.** Item i is kept on arrival with chance k/i and survives each later item j with chance (j − 1)/j; the product telescopes to k/n.
3. **Can you avoid a random draw per item?** Yes, Algorithm L draws how many items to skip: about 3 k ln(n/k) draws in total. Here 2,777 for a million items against R's 999,900, and about 2.5–2.9 ns an item against 19.6–21.5.
4. **How do you sample from each of several shards and combine?** Give every item a random key and keep the k smallest per shard; the merged sample is the k smallest of all of them, exactly what one pass would give. With plain reservoirs you need each shard's count and a hypergeometric split; picking at random from the samples gave a 10% shard 50% of the sample.
5. **Weighted sampling from a stream?** A-Res: key u^(1/w) (log(u)/w in practice), keep the k largest. For k = 1 the chance is proportional to weight; for k > 1 it equals drawing without replacement in proportion to weight.
6. **Why not keep a running random subset by flipping a coin per item?** That gives a sample of variable size (Bernoulli sampling); fine for "1% of traffic", but not for "exactly k".
7. **What breaks if the random numbers are poor?** The guarantee itself. Today: consecutive seeds made runs related and the counts were too even to be random.
8. **How would you sample the last hour only?** Keyed samples per time bucket merged on read, or a keyed sample that keeps timestamps and drops expired entries; a plain reservoir can't forget.
9. **Is it thread-safe?** No; use one keyed sampler per thread and merge, which avoids a lock around a 20 ns operation.
10. **What does it cost?** k items of memory, O(1) per item for R (one draw), O(log k) per kept item for keyed samplers, and almost nothing per skipped item for L.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the festival's incident log.

1. **"The sample is mostly from the last few minutes."** R drawing from [0, n), or L not shrinking W; check how often item 0 is kept over many seeds.
2. **"The sample never changes after the first minute."** L's jump missing its + 1 (pointing at an item already passed), or a skip that overflowed.
3. **"Shard A has 90% of the traffic but half the sample."** Plain reservoirs merged by picking at random; switch to keyed samples or merge with counts.
4. **"Our A/B test of the sampler shows suspiciously perfect uniformity."** Correlated random sources: consecutive seeds, or one seed reused per request.
5. **"Weighted picks ignore the weights, or favour the light items."** The key formula (u × w, u^w) or the heap direction.
6. **"The sampler throws or returns nothing for some items."** Weights of 0 or NaN reaching the key; validate at `offer`.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the gatekeeper's card, kept in her pocket.

- R: keep first k; item n (from 1) replaces slot j if j = rand[0, n) < k. Chance k/n for all; a draw per item.
- L: W = u^(1/k); skip ⌊log u / log(1 − W)⌋; next = current + skip + 1; replace random slot; W ×= u^(1/k). About 3 k ln(n/k) draws.
- Bottom-k: random key, keep the k smallest; merge = k smallest of both.
- Weighted (A-Res): key u^(1/w) (as log(u)/w), keep k largest; = successive weighted draws without replacement.
- Merge plain reservoirs only with counts (hypergeometric); reject bad weights; spread your seeds.
- Practice: [Day 80 practice problems](day-80-practice-problems.md).
