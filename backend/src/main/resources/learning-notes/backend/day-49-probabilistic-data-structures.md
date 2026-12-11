# Backend Day 49: Probabilistic Data Structures (a Bloom filter whose false positives matched the formula to within 0.04 percentage points at 4–16 bits per key, and got 4 times worse with String.hashCode as its hash; a Count-Min sketch that counted a million events in 109 KB, never undercounted, but overcounted items seen 1–10 times by about 60 on average; HyperLogLog counting 1,500,000 distinct ids in 16 KB within 0.17%, where a HashSet needed about 94.5 MB; and what these structures cost and don't save)

**Goal:**
- Answer "have we seen this?", "how often?" and "how many different?" for huge streams in a fixed, small amount of memory, accepting a known, bounded error.
- Know which structure answers which question, how to size it from the error you can accept, and which errors go in which direction (a Bloom filter never says "no" wrongly; a Count-Min sketch never undercounts; HyperLogLog errs both ways).
- Ready for: "How would you check if a username is taken among a billion?", "How does a database avoid reading files that don't contain a key?", "Count unique visitors per page per day", "Find the top 10 search queries in a stream", "What's the false-positive rate of a Bloom filter and how do you size it?", "Why not just use a HashSet?"

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK. The structures are written by hand (about 20 lines each); no library was used. Real products that use them are described as I know them, not run.
- `BloomFilter`, `CountMinSketch` and `HyperLogLog` print the same output every run (fixed inputs, seeded random); each gave the same md5 on 3 runs.
- `ProbTimed` measures memory and nanoseconds; its ranges come from 7 runs (6 before the build plus the one pasted). Memory is measured from the heap after `System.gc()`, which is an estimate.
- **Three things a run showed me:**
  - **The hash matters as much as the size.** The same filter (10 bits per key, 7 hashes) gave 0.812% false positives with a mixed 64-bit hash and 3.416% with `String.hashCode` stretched into 7 indexes.
  - **The Bloom filter was slower than a `HashSet` in memory:** 84.3–113.7 ns per lookup against 30.2–44.2 ns. It hashes the whole string and touches 7 random places in a 1.25 MB array, while `String` caches its own hash code. Its win is memory (1.25 MB against about 42.5–42.6 MB) and the slow lookup it lets you skip, not speed in memory.
  - **A Count-Min sketch is for the heavy items, not the rare ones.** Items seen 1–10 times were overcounted by 60.6 on average with 2,719 × 5 counters. With only 2 rows, one rare item came out 29,501 too high: it shared a counter with a popular item in both rows.
- Builds on backend [Day 27](day-27-redis-in-depth.md) (Redis has HyperLogLog and, with a module, Bloom filters), [Day 36](day-36-full-text-search.md) (search indexes), [Day 43](day-43-applied-cryptography.md) (hashes); system design [Day 22](../system-design/day-22-leaderboard-and-trending-top-k.md) (top k), [Day 26](../system-design/day-26-ad-click-aggregation.md) (counting at scale).

---

## 1. Simple explanation
> **In one line:** give up a small, known amount of accuracy, and a question that needed gigabytes fits in kilobytes.
>
> **Picture:** a nightclub bouncer. Instead of a guest list (exact, huge), he has a stamp pad with 10 coloured dots per guest pressed on a wall: if any of your dots is missing, you certainly weren't here; if all are there, you probably were (Bloom filter). A tally sheet with a few rows of boxes, where everyone with your initials adds to the same box, gives an upper bound on how often you came (Count-Min sketch). And to guess how many different people came, he remembers only the longest run of heads anyone flipped (HyperLogLog).

| Question | Exact answer | Probabilistic answer | Error direction |
|---|---|---|---|
| Have I seen x? | a set: memory grows with every item | Bloom filter: about 10 bits per item for 1% | "no" is always right; "yes" may be wrong |
| How often did x occur? | a map of counters | Count-Min sketch: fixed rows × columns | never too low; may be too high |
| How many different items? | a set | HyperLogLog: 16 KB for about 0.8% | either way, about ±1.04/√m |

## 2. Key definitions
> **In one line:** the words in every sizing discussion.
>
> **Picture:** the bouncer's handbook glossary.

| Term | Meaning |
|---|---|
| False positive | the structure says "seen" for something never added |
| False negative | it says "not seen" for something added (a Bloom filter has none) |
| m, k, n (Bloom) | bits in the filter, hash functions per item, items added |
| Bits per key | m / n; about 10 gives about 1% false positives |
| Double hashing | making k indexes from two hashes: h1 + i × h2 |
| Width, depth (Count-Min) | columns per row, number of rows; error ≤ (e / width) × N with probability 1 − e^(−depth) |
| Conservative update | raising only the counters that are below the item's new estimate |
| Heavy hitter | an item with more than some share of all events |
| Register (HLL) | one small counter; the first p hash bits pick it, it keeps the longest run of leading zeros seen |
| p, m (HLL) | precision; m = 2^p registers; standard error about 1.04 / √m |
| Linear counting | the small-set correction: m × ln(m / empty registers) |
| Mergeable | two sketches of the same shape can be combined into the sketch of the union |

## 3. Bloom filter: "certainly not" or "probably yes"
> **In one line:** set k bits per item; an item is "maybe present" only if all its k bits are set.
>
> **Picture:** the wall of stamped dots: a missing dot proves you weren't here.

```java
import java.util.*;

public class BloomFilter {
    // 64-bit hash: FNV-1a over the chars, then the splitmix64 finaliser to spread the bits
    static long hash64(String s, long seed) {
        long h = 0xcbf29ce484222325L ^ seed;
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; }
        return mix(h);
    }
    static long mix(long h) {
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33; return h;
    }

    static class Bloom {
        final long[] bits; final long m; final int k; final boolean weak;
        Bloom(long m, int k, boolean weak) { this.m = m; this.k = k; this.weak = weak; bits = new long[(int) ((m + 63) / 64)]; }
        long index(String key, int i) {
            if (weak) { int h = key.hashCode(); return Math.floorMod(h + i * (h >>> 16), (int) m); }   // String.hashCode, 32 bits only
            long h1 = hash64(key, 0), h2 = mix(h1) | 1;                           // two hashes from one (Kirsch–Mitzenmacher)
            return Long.remainderUnsigned(h1 + i * h2, m);
        }
        void add(String key) { for (int i = 0; i < k; i++) { long b = index(key, i); bits[(int) (b >>> 6)] |= 1L << b; } }
        boolean mightContain(String key) {
            for (int i = 0; i < k; i++) { long b = index(key, i); if ((bits[(int) (b >>> 6)] & (1L << b)) == 0) return false; }
            return true;                                                         // "maybe": every bit was set
        }
        double fill() { long c = 0; for (long w : bits) c += Long.bitCount(w); return (double) c / m; }
    }

    static final int N = 100_000, TESTS = 1_000_000;
    static long[] run(int bitsPerKey, int k, boolean weak) {                     // {false positives, false negatives, fill x 1e6}
        Bloom b = new Bloom((long) N * bitsPerKey, k, weak);
        for (int i = 0; i < N; i++) b.add("user:" + i);
        long fn = 0; for (int i = 0; i < N; i++) if (!b.mightContain("user:" + i)) fn++;
        long fp = 0; for (int i = 0; i < TESTS; i++) if (b.mightContain("visitor:" + i)) fp++;
        return new long[]{fp, fn, Math.round(b.fill() * 1e6)};
    }
    static double theory(int bitsPerKey, int k) { return Math.pow(1 - Math.exp(-(double) k / bitsPerKey), k); }

    public static void main(String[] a) {
        System.out.printf("%,d keys added (user:0 ...), %,d keys never added (visitor:0 ...) tested%n", N, TESTS);
        System.out.println("1) bits per key, with the best k = bits x ln 2 (rounded):");
        System.out.println("  bits/key  k  memory     bits set  false positives  measured   formula   false negatives");
        for (int b : new int[]{4, 8, 10, 16}) {
            int k = (int) Math.round(b * Math.log(2));
            long[] r = run(b, k, false);
            System.out.printf("  %8d %2d  %,7d B  %6.1f%%  %,15d  %7.3f%%  %7.3f%%  %,d%n", b, k, (long) N * b / 8, r[2] / 1e4, r[0], 100.0 * r[0] / TESTS, 100 * theory(b, k), r[1]);
        }
        System.out.println("2) 10 bits per key, changing k:");
        for (int k : new int[]{1, 2, 4, 7, 10, 14, 20}) {
            long[] r = run(10, k, false);
            System.out.printf("  k=%2d  bits set %5.1f%%  false positives %6.3f%%  (formula %6.3f%%)%n", k, r[2] / 1e4, 100.0 * r[0] / TESTS, 100 * theory(10, k));
        }
        System.out.println("3) the same filter (10 bits/key, k=7) with String.hashCode as the only hash:");
        long[] w = run(10, 7, true), g = run(10, 7, false);
        System.out.printf("  64-bit mixed hash:  false positives %,d (%.3f%%)%n", g[0], 100.0 * g[0] / TESTS);
        System.out.printf("  String.hashCode:    false positives %,d (%.3f%%), bits set %.1f%%%n", w[0], 100.0 * w[0] / TESTS, w[2] / 1e4);
        System.out.println("4) what a full filter does: 10 bits/key sized for 100,000 keys, but more keys added:");
        for (int extra : new int[]{1, 2, 4}) {
            Bloom b = new Bloom(10L * N, 7, false);
            for (int i = 0; i < N * extra; i++) b.add("user:" + i);
            long fp = 0; for (int i = 0; i < TESTS; i++) if (b.mightContain("visitor:" + i)) fp++;
            System.out.printf("  %,7d keys: bits set %5.1f%%, false positives %6.2f%%%n", N * extra, b.fill() * 100, 100.0 * fp / TESTS);
        }
    }
}
```

Real output (JDK 21):

```text
100,000 keys added (user:0 ...), 1,000,000 keys never added (visitor:0 ...) tested
1) bits per key, with the best k = bits x ln 2 (rounded):
  bits/key  k  memory     bits set  false positives  measured   formula   false negatives
         4  3   50,000 B    52.8%          146,763   14.676%   14.689%  0
         8  6  100,000 B    52.7%           21,428    2.143%    2.158%  0
        10  7  125,000 B    50.3%            8,119    0.812%    0.819%  0
        16 11  200,000 B    49.7%              429    0.043%    0.046%  0
2) 10 bits per key, changing k:
  k= 1  bits set   9.5%  false positives  9.511%  (formula  9.516%)
  k= 2  bits set  18.1%  false positives  3.270%  (formula  3.286%)
  k= 4  bits set  33.0%  false positives  1.163%  (formula  1.181%)
  k= 7  bits set  50.3%  false positives  0.812%  (formula  0.819%)
  k=10  bits set  63.2%  false positives  1.024%  (formula  1.019%)
  k=14  bits set  75.3%  false positives  1.904%  (formula  1.898%)
  k=20  bits set  86.4%  false positives  5.418%  (formula  5.457%)
3) the same filter (10 bits/key, k=7) with String.hashCode as the only hash:
  64-bit mixed hash:  false positives 8,119 (0.812%)
  String.hashCode:    false positives 34,162 (3.416%), bits set 48.1%
4) what a full filter does: 10 bits/key sized for 100,000 keys, but more keys added:
  100,000 keys: bits set  50.3%, false positives   0.81%
  200,000 keys: bits set  75.4%, false positives  13.90%
  400,000 keys: bits set  94.0%, false positives  64.65%
```

- **The formula works:** false positives ≈ (1 − e^(−k n / m))^k. Measured and predicted agreed within 0.04 percentage points in every row (14.676% against 14.689% at 4 bits per key; 0.043% against 0.046% at 16).
- **Sizing rule:** about 10 bits per key and k = 7 for 1%; in theory every extra 4.8 bits per key divides the rate by about 10 (here 16 bits gave 0.043% against 0.812% at 10). The best k is (m / n) × ln 2, which leaves about half the bits set (50.3% at k = 7).
- **Too few or too many hashes both hurt:** with 10 bits per key, k = 1 gave 9.5% and k = 20 gave 5.4%; the bottom of the curve is flat (k = 4 to 10 all stayed between 0.8% and 1.2%).
- **No false negatives:** all 100,000 added keys answered "maybe", in every row. That's the property you build on: "no" lets you skip the expensive lookup.
- **The hash matters:** `String.hashCode` is 32 bits with patterns for similar strings ("user:1", "user:2"), and stretching it into 7 indexes made 4 times more false positives. Use a well-mixed 64-bit hash (here FNV-1a plus the splitmix64 finaliser; MurmurHash3 or xxHash in libraries, as I know them).
- **A full filter degrades fast:** sized for 100,000, it gave 13.9% at 200,000 keys and 64.6% at 400,000. Size for the expected maximum, or use a scalable design (a chain of filters, each new one larger).
- **You can't delete:** clearing a bit might remove other items. A counting Bloom filter (small counters instead of bits) or a cuckoo filter allows deletion, as I know them (not run).

## 4. Count-Min sketch: counts that are never too low
> **In one line:** each item adds 1 to one counter in each of d rows; its estimate is the smallest of its d counters.
>
> **Picture:** a tally sheet with a few rows of boxes; everyone who maps to a box adds to it, so a box can only overcount you, and the smallest of your boxes is the best guess.

```java
import java.util.*;

public class CountMinSketch {
    static long mix(long h) { h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33; return h; }

    static class Sketch {
        final int w, d; final long[][] t; final boolean conservative;
        Sketch(int w, int d, boolean conservative) { this.w = w; this.d = d; this.conservative = conservative; t = new long[d][w]; }
        int col(int item, int row) { return (int) Long.remainderUnsigned(mix(item * 0x9E3779B97F4A7C15L + row * 0xBF58476D1CE4E5B9L + 1), w); }
        void add(int item) {
            if (!conservative) { for (int r = 0; r < d; r++) t[r][col(item, r)]++; return; }
            long est = estimate(item) + 1;                                       // conservative update: raise only the counters below the new estimate
            for (int r = 0; r < d; r++) { int c = col(item, r); if (t[r][c] < est) t[r][c] = est; }
        }
        long estimate(int item) { long m = Long.MAX_VALUE; for (int r = 0; r < d; r++) m = Math.min(m, t[r][col(item, r)]); return m; }
    }

    static final int ITEMS = 100_000, EVENTS = 1_000_000;
    public static void main(String[] a) {
        double[] cdf = new double[ITEMS]; double s = 0;                          // Zipf with exponent 1.1: item 0 is the most popular
        for (int i = 0; i < ITEMS; i++) { s += 1 / Math.pow(i + 1, 1.1); cdf[i] = s; }
        Random rnd = new Random(49); int[] stream = new int[EVENTS]; long[] exact = new long[ITEMS];
        for (int e = 0; e < EVENTS; e++) {
            int i = Arrays.binarySearch(cdf, rnd.nextDouble() * s); if (i < 0) i = -i - 1;
            stream[e] = i; exact[i]++;
        }
        int distinct = 0, rare = 0; for (long c : exact) { if (c > 0) distinct++; if (c > 0 && c <= 10) rare++; }
        System.out.printf("%,d events over %,d possible items (Zipf 1.1): %,d distinct seen, %,d of them seen 1-10 times%n", EVENTS, ITEMS, distinct, rare);
        System.out.printf("exact counting: a map with %,d entries (each a boxed key and value plus a node: tens of bytes)%n", distinct);
        System.out.println("  width x depth  conservative  memory      top-1 true/est      top-10 worst error  rare items: mean error  within e/width x N  max error");
        int[][] shapes = {{272, 5}, {2_719, 5}, {2_719, 2}, {27_183, 5}};
        for (int[] sh : shapes) for (boolean cons : new boolean[]{false, true}) {
            if (sh[0] != 2_719 && cons) continue;                                    // conservative only for width 2,719, to keep the table short
            Sketch k = new Sketch(sh[0], sh[1], cons);
            for (int it : stream) k.add(it);
            long worstTop = 0; for (int i = 0; i < 10; i++) worstTop = Math.max(worstTop, k.estimate(i) - exact[i]);
            double rareErr = 0; long within = 0, maxErr = 0; double bound = Math.E / sh[0] * EVENTS;
            for (int i = 0; i < ITEMS; i++) {
                if (exact[i] == 0) continue;
                long err = k.estimate(i) - exact[i];
                if (err < 0) throw new AssertionError("underestimate");                // a count-min sketch never undercounts
                if (exact[i] <= 10) rareErr += err;
                if (err <= bound) within++; maxErr = Math.max(maxErr, err);
            }
            System.out.printf("  %,6d x %d     %-5s       %,9d B  %,7d/%,7d   %,8d            %,10.1f            %6.2f%%  %,8d%n",
                sh[0], sh[1], cons ? "yes" : "no", (long) sh[0] * sh[1] * 8, exact[0], k.estimate(0), worstTop, rareErr / rare, 100.0 * within / distinct, maxErr);
        }
        System.out.println("heavy hitters: items whose estimate is at least 0.5% of all events, with 2,719 x 5:");
        Sketch k = new Sketch(2_719, 5, false); for (int it : stream) k.add(it);
        List<Integer> flagged = new ArrayList<>(), real = new ArrayList<>();
        for (int i = 0; i < ITEMS; i++) { if (k.estimate(i) >= EVENTS / 200) flagged.add(i); if (exact[i] >= EVENTS / 200) real.add(i); }
        System.out.printf("  really above 0.5%%: %d items %s; flagged by the sketch: %d items, missed %d%n", real.size(), real, flagged.size(), real.stream().filter(x -> !flagged.contains(x)).count());
    }
}
```

Real output (JDK 21):

```text
1,000,000 events over 100,000 possible items (Zipf 1.1): 64,642 distinct seen, 58,964 of them seen 1-10 times
exact counting: a map with 64,642 entries (each a boxed key and value plus a node: tens of bytes)
  width x depth  conservative  memory      top-1 true/est      top-10 worst error  rare items: mean error  within e/width x N  max error
     272 x 5     no             10,880 B  133,816/134,968      1,604               1,199.5            100.00%     5,671
   2,719 x 5     no            108,760 B  133,816/133,875         82                  60.6            100.00%       436
   2,719 x 5     yes           108,760 B  133,816/133,816          0                  34.6            100.00%       366
   2,719 x 2     no             43,504 B  133,816/133,875        218                  99.0             99.86%    29,501
   2,719 x 2     yes            43,504 B  133,816/133,816          1                  70.1             99.90%    29,322
  27,183 x 5     no          1,087,320 B  133,816/133,816          6                   1.4            100.00%        25
heavy hitters: items whose estimate is at least 0.5% of all events, with 2,719 x 5:
  really above 0.5%: 20 items [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]; flagged by the sketch: 20 items, missed 0
```

- **Never too low:** every one of the 64,642 items was checked; none was underestimated (the program would throw).
- **The bound held:** error ≤ (e / width) × N for 100% of items with depth 5 (the theory promises at least 1 − e^(−5), about 99.3%). With depth 2 (promise about 86%) it held for 99.86%.
- **Width sets the size of the error, depth sets how often it's exceeded.** Width 272 (ε = 1%): the most popular item was overcounted by 1,152; width 2,719 (ε = 0.1%): by 59; width 27,183: by 0. Depth 2 instead of 5 left one rare item 29,501 too high: it collided with a popular item in both rows.
- **Rare items are hopeless:** items seen 1–10 times got an average overestimate of 60.6 at width 2,719. Use the sketch for "which items are big", not "how many times did this rare item occur".
- **Conservative update** (raise only the counters that are too low) cut the rare items' error by about 40% (60.6 to 34.6) and made the top items exact, at the cost of a read before each write and of losing simple merging (two conservative sketches can't just be added, as I know it).
- **Heavy hitters:** with 109 KB the sketch flagged exactly the 20 items above 0.5% of events, missing none. In practice you keep a small heap of the current top candidates next to the sketch, since the sketch can't list its items.

## 5. HyperLogLog: how many different?
> **In one line:** hash each item; the first p bits pick a register, which keeps the longest run of leading zeros in the rest; a harmonic mean of 2^register gives the count.
>
> **Picture:** if someone in the room flipped 20 heads in a row, a lot of people must have been flipping coins.

```java
import java.util.*;

public class HyperLogLog {
    static long mix(long h) { h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33; return h; }

    static class HLL {
        final int p, m; final byte[] reg;
        HLL(int p) { this.p = p; m = 1 << p; reg = new byte[m]; }
        void add(long item, long salt) {
            long h = mix(item * 0x9E3779B97F4A7C15L ^ salt);
            int idx = (int) (h >>> (64 - p));                                    // the first p bits pick a register
            long rest = h << p;                                                   // the other bits: count leading zeros
            int rho = Math.min(Long.numberOfLeadingZeros(rest), 64 - p) + 1;
            if (rho > reg[idx]) reg[idx] = (byte) rho;
        }
        double estimate(boolean smallRangeFix) {
            double sum = 0; int zeros = 0;
            for (byte r : reg) { sum += Math.pow(2, -r); if (r == 0) zeros++; }
            double alpha = 0.7213 / (1 + 1.079 / m), e = alpha * m * m / sum;
            if (smallRangeFix && e <= 2.5 * m && zeros > 0) e = m * Math.log((double) m / zeros);   // linear counting for small sets
            return e;
        }
        HLL merge(HLL o) { HLL u = new HLL(p); for (int i = 0; i < m; i++) u.reg[i] = (byte) Math.max(reg[i], o.reg[i]); return u; }
    }

    public static void main(String[] a) {
        int trials = 20;
        System.out.printf("relative error over %d independent hash salts (each a fresh sketch):%n", trials);
        System.out.println("  p   registers  memory     distinct    mean |error|  worst |error|  1.04/sqrt(m)");
        for (int p : new int[]{10, 12, 14}) for (int n : new int[]{1_000, 100_000, 1_000_000}) {
            double sumAbs = 0, worst = 0;
            for (int t = 0; t < trials; t++) {
                HLL h = new HLL(p); long salt = 1000L * t + p;
                for (long i = 0; i < n; i++) h.add(i, salt);
                double err = Math.abs(h.estimate(true) - n) / n; sumAbs += err; worst = Math.max(worst, err);
            }
            System.out.printf("  %2d  %,9d  %,7d B  %,9d  %10.2f%%   %10.2f%%    %8.2f%%%n", p, 1 << p, 1 << p, n, 100 * sumAbs / trials, 100 * worst, 104 / Math.sqrt(1 << p));
        }
        System.out.println("small sets with p=14 (16,384 registers), one salt: the raw formula vs with linear counting:");
        for (int n : new int[]{10, 100, 1_000, 10_000, 40_000, 100_000}) {
            HLL h = new HLL(14); for (long i = 0; i < n; i++) h.add(i, 7);
            System.out.printf("  %,7d distinct: raw %,12.1f   with the fix %,10.1f%n", n, h.estimate(false), h.estimate(true));
        }
        System.out.println("duplicates don't count: 1,000,000 adds of only 5,000 different ids, p=14:");
        HLL d = new HLL(14); Random r = new Random(49); for (int i = 0; i < 1_000_000; i++) d.add(r.nextInt(5_000), 3);
        System.out.printf("  estimate %,.0f%n", d.estimate(true));
        System.out.println("merging (union) and intersection, p=14: A = ids 0..599,999, B = ids 400,000..999,999:");
        HLL A = new HLL(14), B = new HLL(14);
        for (long i = 0; i < 600_000; i++) A.add(i, 11);
        for (long i = 400_000; i < 1_000_000; i++) B.add(i, 11);
        double ea = A.estimate(true), eb = B.estimate(true), eu = A.merge(B).estimate(true), ei = ea + eb - eu;
        System.out.printf("  A %,.0f (true 600,000)  B %,.0f (true 600,000)  A or B %,.0f (true 1,000,000, error %.2f%%)%n", ea, eb, eu, 100 * (eu - 1e6) / 1e6);
        System.out.printf("  A and B by inclusion-exclusion %,.0f (true 200,000, error %.2f%%)%n", ei, 100 * (ei - 2e5) / 2e5);
        HLL S = new HLL(14), T = new HLL(14);
        for (long i = 0; i < 1_000_000; i++) S.add(i, 11);
        for (long i = 995_000; i < 1_005_000; i++) T.add(i, 11);
        double es = S.estimate(true), et = T.estimate(true), eu2 = S.merge(T).estimate(true);
        System.out.printf("  small overlap: S = 1,000,000 ids, T = 10,000 ids, true overlap 5,000: estimated %,.0f%n", es + et - eu2);
    }
}
```

Real output (JDK 21):

```text
relative error over 20 independent hash salts (each a fresh sketch):
  p   registers  memory     distinct    mean |error|  worst |error|  1.04/sqrt(m)
  10      1,024    1,024 B      1,000        2.68%         6.02%        3.25%
  10      1,024    1,024 B    100,000        2.35%         5.28%        3.25%
  10      1,024    1,024 B  1,000,000        2.72%         6.55%        3.25%
  12      4,096    4,096 B      1,000        1.00%         3.04%        1.63%
  12      4,096    4,096 B    100,000        1.23%         3.20%        1.63%
  12      4,096    4,096 B  1,000,000        1.14%         3.03%        1.63%
  14     16,384   16,384 B      1,000        0.60%         1.60%        0.81%
  14     16,384   16,384 B    100,000        0.66%         1.98%        0.81%
  14     16,384   16,384 B  1,000,000        0.44%         1.39%        0.81%
small sets with p=14 (16,384 registers), one salt: the raw formula vs with linear counting:
       10 distinct: raw     11,822.1   with the fix       10.0
      100 distinct: raw     11,866.6   with the fix       99.3
    1,000 distinct: raw     12,302.5   with the fix      995.6
   10,000 distinct: raw     17,317.7   with the fix    9,892.0
   40,000 distinct: raw     41,306.9   with the fix   41,306.9
  100,000 distinct: raw    100,678.9   with the fix  100,678.9
duplicates don't count: 1,000,000 adds of only 5,000 different ids, p=14:
  estimate 5,018
merging (union) and intersection, p=14: A = ids 0..599,999, B = ids 400,000..999,999:
  A 601,087 (true 600,000)  B 608,019 (true 600,000)  A or B 1,001,195 (true 1,000,000, error 0.12%)
  A and B by inclusion-exclusion 207,912 (true 200,000, error 3.96%)
  small overlap: S = 1,000,000 ids, T = 10,000 ids, true overlap 5,000: estimated 4,287
```

- **Error shrinks with the square root of memory:** 1 KB gave a mean error of 2.35–2.72%, 4 KB 1.00–1.23%, 16 KB 0.44–0.66%; quadrupling the registers halves the error. The printed 1.04/√m is the standard deviation; the mean absolute error of a normal distribution is about 0.8 of it, which is what the runs show.
- **The count doesn't matter, only the memory:** 16 KB counted 1,000 or 1,000,000 distinct items with similar relative error. 2^64 hash values leave room for counts far beyond any real stream.
- **The small-set fix is essential:** without it, 10 distinct items were estimated as 11,822. Linear counting (based on the empty registers) gave 10.0. Real implementations switch between the two, and some (HLL++, as I know it) store small sets exactly.
- **Duplicates are free:** a million adds of 5,000 ids gave 5,018. That's why it counts unique visitors: re-adding the same visitor changes nothing.
- **Union is exact merging; intersection isn't.** Merging two sketches (the maximum of each register) estimated A ∪ B within 0.12%. The intersection by A + B − (A ∪ B) was 3.96% off for an overlap of 200,000, because the errors of three large numbers land on one small one. For a small overlap (5,000 in 1,000,000) the error of each of the three estimates is about 8,000 or more, so the 4,287 printed here was luck: it could have been negative. Use exact sets or a different sketch (MinHash, as I know it) for intersections.

## 6. What they save and what they cost (timed)
> **In one line:** measure memory and time against the exact structures.
>
> **Picture:** the bouncer's stamp pad against a printed guest list, on a scale and with a stopwatch.

```java
import java.util.*;

public class ProbTimed {
    static long mix(long h) { h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33; return h; }
    static long hash64(String s) { long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return mix(h); }

    static final long M = 10_000_000; static final int K = 7;                   // 10 bits per key for 1,000,000 keys
    static long[] bits = new long[(int) (M / 64 + 1)];
    static void add(String s) { long h1 = hash64(s), h2 = mix(h1) | 1; for (int i = 0; i < K; i++) { long b = Long.remainderUnsigned(h1 + i * h2, M); bits[(int) (b >>> 6)] |= 1L << b; } }
    static boolean has(String s) { long h1 = hash64(s), h2 = mix(h1) | 1; for (int i = 0; i < K; i++) { long b = Long.remainderUnsigned(h1 + i * h2, M); if ((bits[(int) (b >>> 6)] & (1L << b)) == 0) return false; } return true; }

    static long used() {
        Runtime r = Runtime.getRuntime();
        for (int i = 0; i < 4; i++) { System.gc(); try { Thread.sleep(50); } catch (InterruptedException e) { } }
        return r.totalMemory() - r.freeMemory();
    }

    public static void main(String[] a) {
        int n = 1_000_000;
        String[] keys = new String[n], probes = new String[2 * n];
        for (int i = 0; i < n; i++) keys[i] = "user:" + i;
        for (int i = 0; i < 2 * n; i++) probes[i] = i % 2 == 0 ? keys[(int) ((i * 7919L) % n)] : "visitor:" + i;   // half present, half absent
        long base = used();
        HashSet<String> set = new HashSet<>(); for (String k : keys) set.add(k);
        long setBytes = used() - base;                                           // the strings themselves already exist: this is the set's own cost
        long bloomBytes = (long) bits.length * 8;
        for (String k : keys) add(k);

        long sink = 0;
        for (int w = 0; w < 3; w++) for (String p : probes) { if (set.contains(p)) sink++; if (has(p)) sink++; }   // warm-up
        long t0 = System.nanoTime(); long inSet = 0; for (String p : probes) if (set.contains(p)) inSet++;
        long t1 = System.nanoTime(); long inBloom = 0; for (String p : probes) if (has(p)) inBloom++;
        long t2 = System.nanoTime();

        long base2 = used();
        HashSet<Long> ids = new HashSet<>(); byte[] reg = new byte[1 << 14];
        long t3 = System.nanoTime(); for (long i = 0; i < 2_000_000; i++) ids.add(i % 1_500_000);
        long t4 = System.nanoTime();
        for (long i = 0; i < 2_000_000; i++) { long h = mix((i % 1_500_000) * 0x9E3779B97F4A7C15L); int idx = (int) (h >>> 50); int rho = Math.min(Long.numberOfLeadingZeros(h << 14), 50) + 1; if (rho > reg[idx]) reg[idx] = (byte) rho; }
        long t5 = System.nanoTime();
        long idsBytes = used() - base2;
        double sum = 0; int zeros = 0; for (byte r : reg) { sum += Math.pow(2, -r); if (r == 0) zeros++; }
        double est = 0.7213 / (1 + 1.079 / 16384) * 16384.0 * 16384 / sum;            // the HLL estimate (large range: no fix needed)
        java.lang.ref.Reference.reachabilityFence(keys); java.lang.ref.Reference.reachabilityFence(probes);
        java.lang.ref.Reference.reachabilityFence(set); java.lang.ref.Reference.reachabilityFence(ids);

        System.out.printf("1,000,000 keys; 2,000,000 lookups, half of them for keys never added%n");
        System.out.printf("  HashSet<String>: its own memory about %.1f MB (on top of the strings); lookups %.1f ns each; found %,d%n", setBytes / 1e6, (t1 - t0) / 2e6, inSet);
        System.out.printf("  Bloom filter 10 bits/key, k=7: memory %.2f MB; lookups %.1f ns each; said maybe %,d (%,d false positives)%n", bloomBytes / 1e6, (t2 - t1) / 2e6, inBloom, inBloom - inSet);
        System.out.printf("counting 1,500,000 distinct ids among 2,000,000 adds:%n");
        System.out.printf("  HashSet<Long>: about %.1f MB (boxed Longs included), %.1f ns per add, exact %,d%n", idsBytes / 1e6, (t4 - t3) / 2e6, ids.size());
        System.out.printf("  HyperLogLog p=14: 16,384 B, %.1f ns per add, estimate %,.0f (%+.2f%%)%n", (t5 - t4) / 2e6, est, 100 * (est - 1.5e6) / 1.5e6);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
1,000,000 keys; 2,000,000 lookups, half of them for keys never added
  HashSet<String>: its own memory about 42.6 MB (on top of the strings); lookups 30.2 ns each; found 1,000,000
  Bloom filter 10 bits/key, k=7: memory 1.25 MB; lookups 86.5 ns each; said maybe 1,008,199 (8,199 false positives)
counting 1,500,000 distinct ids among 2,000,000 adds:
  HashSet<Long>: about 94.5 MB (boxed Longs included), 58.0 ns per add, exact 1,500,000
  HyperLogLog p=14: 16,384 B, 5.2 ns per add, estimate 1,502,614 (+0.17%)
```

Over 7 runs:

| Structure | Memory | Time per operation | Answer |
|---|---|---|---|
| `HashSet<String>`, 1,000,000 keys | about 42.5–42.6 MB of its own (the strings existed already) | 30.2–44.2 ns per lookup | exact |
| Bloom filter, 10 bits/key, k = 7 | 1.25 MB | 84.3–113.7 ns per lookup | 8,199 false positives of 1,000,000 absent keys |
| `HashSet<Long>`, 1,500,000 ids | about 94.5 MB | 44.4–58.0 ns per add | exact 1,500,000 |
| HyperLogLog, p = 14 | 16,384 B | 4.9–6.1 ns per add | 1,502,614 (+0.17%) |

- **Memory is the win:** the Bloom filter used about 1/34 of the set's own memory, and HyperLogLog about 1/5,800 of the id set's.
- **Speed in memory is not:** the Bloom filter lookup was slower than a `HashSet` lookup. A Bloom filter pays off when a "no" saves something much slower: a disk read, a network call, a database query (microseconds to milliseconds, not nanoseconds).
- **HyperLogLog adds were about 10 times faster** than adding to a `HashSet<Long>`: one hash, one array write, no allocation.
- **Where they shine is across machines:** a 16 KB sketch per page per day can be stored, sent and merged; a set of visitor ids per page can't, at scale.

## 7. Where these live in real systems
> **In one line:** you've used them without seeing them.
>
> **Picture:** the city's other bouncers.

| Where | What it does (as I know it, not run) |
|---|---|
| LSM-tree databases (RocksDB, Cassandra, HBase) | a Bloom filter per data file, so a read for a missing key skips files without touching disk |
| Redis | `PFADD`/`PFCOUNT`/`PFMERGE` (HyperLogLog, 12 KB per key, about 0.81% error); Bloom and Count-Min in the RedisBloom module |
| Analytics engines (BigQuery, Druid, Presto/Trino, Postgres extensions) | `APPROX_COUNT_DISTINCT` and similar functions, based on HyperLogLog |
| Browsers and CDNs | Bloom filters of known-bad URLs or of cached items |
| Stream processing | Count-Min sketches for trending items, rate-limiting by key, detecting heavy users |
| Guava, stream-lib, Apache DataSketches | Java libraries with tested implementations |

## 8. Choosing and sizing
> **In one line:** start from the question and the error you can accept, then compute the memory.
>
> **Picture:** the order form for a stamp pad, a tally sheet or a coin-flip counter.

| Need | Choose | Size it with |
|---|---|---|
| Skip an expensive lookup for keys that don't exist | Bloom filter (cuckoo filter if you must delete) | m/n = −ln(p) / (ln 2)² bits per key (9.6 for 1%, 14.4 for 0.1%); k = (m/n) × ln 2 |
| Top items or heavy users in a stream | Count-Min sketch + a small heap | width = ⌈e / ε⌉, depth = ⌈ln(1/δ)⌉ (ε = 0.1%, δ = 0.7% → 2,719 × 5) |
| Distinct counts, mergeable across time and servers | HyperLogLog | m = (1.04 / error)²; p = 14 for about 0.8% |
| Exact answers or a small data set | a set or a map | measure: under a few million items, exact is often fine |

- Write the error budget down ("1% of signups may hit the database for nothing"), not just "approximate".
- Fix the hash function and the seeds in the stored format: two services that hash differently can't merge or share sketches.

## 9. Java built-ins used today, explained
> **In one line:** the JDK parts behind the four programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `long[]` with `bits[i >>> 6] \|= 1L << i` | a bit array; Java shifts use only the low 6 bits of the count | the Bloom filter |
| `Long.bitCount` | counts set bits in a word | how full the filter is |
| `Long.remainderUnsigned` | treats a negative `long` as a large positive one | turning a 64-bit hash into an index |
| `Long.numberOfLeadingZeros` | the zeros before the first 1 bit | the HLL register value |
| `String.hashCode` | a 32-bit hash, cached in the string | the weak hash in §3, and why `HashSet` lookups are fast |
| `Arrays.binarySearch` on a cumulative array | picks a random item with given weights | the Zipf stream in §4 |
| `Random(seed)` | repeatable random numbers | the same output every run |
| `Runtime.totalMemory() - freeMemory()` after `System.gc()` | approximate heap in use | §6 memory |
| `Reference.reachabilityFence` | keeps an object alive up to that point | my first §6 run measured a negative size because the JIT had let the arrays be collected |
| `System.nanoTime()` | a clock for intervals | §6 timings |

## 10. Common mistakes
> **In one line:** each of these turns "approximate" into "wrong".
>
> **Picture:** the incident board.

1. Using a weak or 32-bit hash, or one hash function reused with tiny changes (§3: 4 times the false positives).
2. Sizing a Bloom filter for today's data and letting it fill (§3: 64.6% false positives at 4 times the planned keys).
3. Treating a Bloom filter "yes" as proof (it's "probably"); always confirm with the real store.
4. Trying to delete from a plain Bloom filter.
5. Reading Count-Min counts for rare items as if they were exact (§4: +60 on counts of 1–10).
6. Too few rows in a Count-Min sketch (§4: one item 29,501 too high with 2 rows).
7. HyperLogLog without the small-range correction (§5: 11,822 for 10 items).
8. Computing small intersections from HyperLogLog unions (§5).
9. Merging sketches built with different sizes, hashes or seeds.
10. Choosing a probabilistic structure where an exact set fits in memory anyway and the answer must be exact (billing, permissions).

## 11. Every-corner checklist
> **In one line:** go through this before you ship one.
>
> **Picture:** the pre-flight card.

- [ ] The question (membership, frequency, distinct count) and the error budget written down.
- [ ] Sized from the formula for the maximum expected volume, with headroom.
- [ ] A good 64-bit hash with fixed seeds, documented as part of the format.
- [ ] Error direction understood: Bloom "no" is certain; Count-Min never undercounts; HLL either way.
- [ ] Tested against exact answers on real-shaped data (skewed, with duplicates), as the programs here do.
- [ ] Small-set behaviour checked (HLL correction; empty filter).
- [ ] Rebuild or rotation plan (Bloom filters that fill; daily HLL keys that expire).
- [ ] Metrics: measured false-positive rate in production (the real store's "not found" after a "maybe").

## 12. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **What is a Bloom filter?** A bit array with k hash functions: add sets k bits; a lookup says "certainly not" if any bit is clear, "probably" if all are set.
2. **Its false-positive rate?** About (1 − e^(−kn/m))^k; with about 10 bits per key and k = 7, about 1%. Measured here: 0.812%.
3. **Can it have false negatives?** No, unless items are deleted or bits are lost; that's why "no" lets you skip a disk read.
4. **How do you delete?** Use a counting Bloom filter or a cuckoo filter, or rebuild periodically.
5. **How do you find the top queries in a huge stream?** A Count-Min sketch for counts plus a small heap of candidates; or Space-Saving / Misra-Gries counters (as I know them).
6. **Why does a Count-Min sketch never undercount?** Every counter an item touches includes all its own adds; collisions only add more, and the minimum is still at least the true count.
7. **How does HyperLogLog work?** Hash each item; the leading zeros in the hash show how rare a value you've seen; m registers and a harmonic mean give about 1.04/√m error.
8. **Unique visitors per page per day, for a million pages?** One HLL per page per day (12–16 KB, or less for small ones in sparse form), merged for weeks and months.
9. **Why not a HashSet?** Memory grows with every item (here about 94.5 MB for 1.5 million ids against 16 KB), and sets don't merge cheaply across servers.
10. **What's the catch?** A known error, no listing of items, no deletion (Bloom, HLL), and the need for a good hash and correct sizing.

## 13. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **"Our username-taken check now hits the database for 30% of new names."** The Bloom filter has filled past its design size; rebuild it bigger (§3).
2. **"The filter's false-positive rate is 4 times what the formula says."** Check the hash: a 32-bit or poorly mixed hash, or correlated hash functions (§3).
3. **"A new user was told their username was taken."** A false positive treated as an answer; confirm a "maybe" with the database.
4. **"Trending shows a query nobody searches."** A rare item colliding with heavy ones in a too-narrow or too-shallow Count-Min sketch (§4).
5. **"Daily unique visitors on small pages are wildly off."** The HLL lacks the small-range correction or a sparse mode (§5).
6. **"Weekly uniques don't match the merged dailies."** Sketches built with different precision or hash seeds can't be merged correctly.
7. **"Marketing wants 'users who visited both A and B' from our HLLs."** Explain that intersections from unions are noisy for small overlaps (§5); offer exact sets for small segments or a different sketch.

## 14. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 49 practice problems](day-49-practice-problems.md): 12 problems that implement these rules by hand.

**Quick revision:**
- Bloom: k bits per item; "no" is certain; ~10 bits/key and k = 7 for 1%; good 64-bit hash; size for the maximum; no deletes.
- Count-Min: d rows × w columns; minimum of the counters; never low; error ≤ e/w × N with probability 1 − e^(−d); for heavy hitters.
- HyperLogLog: 2^p registers of leading zeros; error 1.04/√m (16 KB ≈ 0.8%); small-range correction; union by register max; intersections are noisy.
- Value is memory and mergeability, and skipping slow lookups; not raw speed in memory.
