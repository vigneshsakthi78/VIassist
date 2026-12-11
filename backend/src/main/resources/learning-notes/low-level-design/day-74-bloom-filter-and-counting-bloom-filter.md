# Day 74: Design a Bloom Filter and a Counting Bloom Filter (a set that answers "definitely not" or "probably yes" in about 10 bits per key: k positions by double hashing, sizing from n and the false-positive rate, union, a count estimate, and counters that allow removal, with saturation that never creates a false negative)

**Goal:**
- Design a **Bloom filter**: an array of m bits and k hash positions per key. `add` sets the k bits, and `mightContain` answers "no" if any of them is 0. It can say "yes" for a key never added (a **false positive**), but never "no" for an added key (**no false negatives**).
- Size it: for n keys and a target false-positive rate p, **m = ⌈−n ln p / (ln 2)²⌉** bits and **k = round(m/n × ln 2)** hashes. For n = 1,000,000 and p = 1% that is 9,585,059 bits (1,170 KB) and k = 7.
- Design a **counting Bloom filter**: 4-bit counters instead of bits, so a key can be removed. A counter that reaches 15 stays at 15 forever, because it no longer knows how many keys share it.
- Know what interviewers probe:
  - why there are no false negatives, and what breaks that (removal from a plain filter, counter overflow, removing a key never added);
  - where the false-positive formula comes from and why k has an optimum;
  - how to get k positions cheaply (two hashes, h1 + i × h2) and why the hash must mix its input well;
  - when a Bloom filter beats a hash set, and when it doesn't (section 10 measures it);
  - where they are used: before a disk or network lookup that is usually a miss (as I know it, LSM-tree stores such as RocksDB and Cassandra keep one per file).
- Ready for: "Design a Bloom filter", "How many bits per key for 1% false positives?", "Can you delete from a Bloom filter?", "Why not just use a HashSet?", "Check 1 billion usernames for availability with little memory".

**Run:** `java BloomLab.java` on JDK 21 (about 8 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, four harmless variants, and the false-positive and hash-quality experiments). The timed part: `javac BloomLab.java BloomTimed.java && java -Xmx2g BloomTimed` (about 10 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `BloomLab` printed the same output on 6 runs (md5 `20b6d2bb`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks m from 64 to 4,096 (usually not a multiple of 64), k from 1 to 8, and a universe of 50 to 2,049 keys. It does 100 to 999 operations on a plain filter (a third adds, the rest queries), then 100 to 999 on a counting filter over 5 to 204 keys: 40% adds, 30% removes and 30% queries. A remove takes a key that is present, or a key that is absent and that the filter itself says is absent.
  - **The ground truth** is an exact `HashSet` for the plain filter and a `HashMap` of counts (a multiset) for the counting one.
  - **Checked:**
    - no false negative, ever, in either filter;
    - at most k × (distinct keys) bits are set;
    - the same keys added in a shuffled order give exactly the same bits;
    - the counting filter never refuses to remove a present key, and refuses an absent one without changing anything;
    - when no counter ever reached 15, every counter equals a recount from the keys still present.
- **What I simplified, on purpose:**
  - Keys are strings, hashed with 64-bit FNV-1a and then the SplitMix64 finaliser (as I know them, two common public-domain mixes). Real libraries use stronger or faster hashes such as Murmur3 or xxHash.
  - One thread. Section 10 says what a concurrent filter needs.
  - Counters are one byte each, holding the 4-bit values 0 to 15. A real one packs two counters per byte.
- **Things I changed after a run:**
  - **My saturation flag was wrong.** On the first run, the real design "failed" 7 of 2,000 random runs with messages like `counter 351 is 15, recount 11`. The filter was right: a counter that reaches exactly 15 stays there, by design. But my flag that switches off the exact recount was set only when an add found a counter *already* at 15. The flag is now set when a counter reaches 15, and the real design fails 0 runs.
  - **The hash-quality experiment** first listed its two hashes with `Map.of`, whose iteration order can change between JVM runs. That would have broken the stable md5, so it now uses a `LinkedHashMap`. I also added a third row, `String.hashCode` without mixing, because the first two rows were identical.
  - **The saturation line** printed a literal 15 for the counter before the removes; it now reads the counter.

---

## 1. Words you need today
> **In one line:** a bit array, k positions per key, and a probability you choose in advance.
>
> **Picture:** a cloakroom wall of hooks: each coat hangs a tag on 7 hooks. If any of your 7 hooks is empty, your coat is not here. If all 7 have tags, it probably is, but the tags may belong to other coats.

- **m, n, k:** bits in the filter, keys added, positions per key.
- **False positive:** "probably yes" for a key never added. Its rate after n keys is about **(1 − e^(−kn/m))^k**, the chance that all k positions were set by other keys.
- **False negative:** "no" for a key that was added. A correct Bloom filter never gives one.
- **Bits per key:** m / n. About 9.6 bits per key give 1%, and each extra 4.8 bits divide the rate by 10.
- **Double hashing:** position i = (h1 + i × h2) mod m, for i = 0 to k − 1, from two 64-bit hashes (as I know it, Kirsch and Mitzenmacher showed this keeps the false-positive rate of k independent hashes).
- **Counting Bloom filter:** a small counter per position instead of a bit; add increments, remove decrements.
- **Saturation:** a 4-bit counter stops at 15. From then on, it never goes down.

## 2. Requirements
> **In one line:** never say "no" to an added key, keep false positives near the target, and fit in about 10 bits per key.
>
> **Picture:** the cloakroom's promise: "if we say your coat isn't here, it really isn't".

- **Functional:**
  - `add(key)`, `mightContain(key)`; sizing from (n, p); `union` of two filters with the same m and k; an estimate of how many keys were added.
  - The counting variant adds `remove(key)`, which is allowed only for keys that were added.
- **Guarantees:**
  - **No false negatives,** in both filters, including after saturation.
  - A false-positive rate close to the formula (test 5; 5.62% measured against 5.60% predicted over 622,095 random queries).
  - The bits depend only on the set of keys, not on the order they were added (checked in every random run).
- **Not required:** listing the keys (a filter can't), exact counts, removal from the plain filter.

## 3. Entities and responsibilities
> **In one line:** a hashing base class, two storages, and a kit that builds them.
>
> **Picture:** the hook numbering rule, the wall of hooks, the wall of tally counters, and the cloakroom manager who decides how many hooks to put up.

- **`Hashed`:** m and k; `h1` (FNV-1a then SplitMix64), `h2` (a second mix, forced odd), `index(h1, h2, i)` with `Math.floorMod`, and `positions(key)`.
- **`Bloom extends Hashed`:** a `long[]` of ⌈m / 64⌉ words; `set`, `get`, `add`, `mightContain`, `bitCount`, `union`, `estimateCount`, `expectedFpp`.
- **`Counting extends Hashed`:** a `byte[]` of m counters and a `saturated` flag; `add`, `remove`, `mightContain`.
- **`Kit`:** the factories `bloom(m, k)` and `counting(m, k)`, plus `optimalM(n, p)` and `optimalK(n, m)`. Each mutant is a `Kit` that replaces one small method.

## 4. The flow
> **In one line:** hash once, derive k positions, set or test them.
>
> **Picture:** reading your ticket number, working out your 7 hooks, then hanging tags or checking them.

1. **Hash** the key: h1 = mix(FNV-1a(key)); h2 = mix(h1 xor a constant) with the lowest bit set.
2. **Positions:** p_i = floorMod(h1 + i × h2, m) for i = 0 to k − 1. The sum may overflow and be negative, which is why it uses `floorMod`.
3. **Add:** set bit p_i in word p_i >>> 6 (`bits[p >>> 6] |= 1L << p`).
4. **Query:** if any bit p_i is 0, answer "definitely not"; otherwise "probably yes".
5. **Counting add:** each counter p_i goes up by 1 unless it is at 15.
6. **Counting remove:** first check `mightContain`. If the key is surely absent, refuse. Otherwise each counter p_i goes down by 1 unless it is at 15.

## 5. APIs
> **In one line:** five methods a caller needs, and the hooks a mutant replaces.
>
> **Picture:** the cloakroom counter's buttons.

- **Caller:** `kit.bloom(m, k)`, `add(s)`, `mightContain(s)`, `union(other)`, `estimateCount()`; `kit.counting(m, k)`, `add(s)`, `remove(s)` (returns false when refused), `mightContain(s)`; `kit.optimalM(n, p)`, `kit.optimalK(n, m)`.
- **Hooks:** `h1`, `h2`, `hashes`, `index`, `words`, `set`, `get`, `combine` (OR for union), `inc`, `dec`.
- **In a real library,** as I know Guava's `BloomFilter`, the caller gives the expected n and p and never sees m or k, and `put` returns whether any bit changed.

## 6. The key design decisions
> **In one line:** nine decisions; each planted bug undoes one of them, and four tempting changes turn out not to matter.
>
> **Picture:** the cloakroom's rules, each written after a lost coat.

1. **`floorMod`, not `%`.** h1 + i × h2 is negative about half the time, and `%` keeps the sign: the mutant threw `ArrayIndexOutOfBoundsException` in 7 tests and all 2,000 random runs.
2. **All k positions, each from h1 + i × h2.** Using k − 1 positions, or i × h1 (position 0 for every key, so effectively one position fewer), still never gives a false negative. Only the false-positive tests catch them: test 5 (measured against the formula) and test 8 (the count estimate). Both passed all 2,000 random runs, because those check correctness, not rates.
3. **"All positions set", not "any".** "Any" makes nearly everything look present. Test 5 caught it, and the random runs didn't: an over-eager "yes" is never a false negative.
4. **Words of 64 bits, and ⌈m / 64⌉ of them.** `i >>> 5` indexes the wrong word (7 tests, 2,000 runs). Rounding the word count down loses the last partial word, the bits from 64 × ⌊m / 64⌋ to m − 1 (5 tests, 1,873 runs). The other 127 runs had m a multiple of 64, or no position landed in the lost bits.
5. **Sizing with natural logarithms, k rounded to nearest.** `log10` gives a filter ln 10 = 2.3 times too small, and so k = 3 (test 4: m 4,162,738). Rounding k down gives 6 instead of 7 for 1% (test 4). Rounding k up is listed as harmless: at 10 bits per key, k = 6, 7 and 8 measured 0.82%, 0.77% and 0.81% (section 7's table).
6. **Union is OR.** OR of two filters with the same m, k and hashes is exactly the filter of the union (test 7). AND is *not* the filter of the intersection: it can have extra bits set, so it only gives an upper bound.
7. **Counters saturate at 15 and then never move.** Wrapping from 15 to 0 creates false negatives (test 11; 278 runs). Lowering a saturated counter also does, more rarely (test 11; 2 runs): the counter doesn't know how many keys share it, so going down can reach 0 while a key still needs it.
8. **Refuse to remove a key the filter says is absent.** Without the check, removing a never-added key lowers other keys' counters (test 12; 2,000 runs). The check can't catch a never-added key that is a false positive, so the rule for callers is still: **only remove what you added.**
9. **Mix the hash.** `String.hashCode` followed by SplitMix64 did as well as FNV-1a. Without the mixing step, sequential keys gave 6.5 times the target rate (section 7).

**The four harmless-looking variants** (0 of 2,000 runs, 0 tests each):
- **h2 not forced odd:** odd matters when m is a power of two (an even step can't reach odd positions from an even start), and it guards against h2 = 0. With a 64-bit mixed h2, h2 = 0 is so unlikely that no run hit it.
- **`String.hashCode` instead of FNV-1a:** fine here, because SplitMix64 mixes it. But it has only 2^32 values and known collisions (as I know it, "Aa" and "BB" have the same hashCode), and colliding keys always share all k positions.
- **8-bit counters:** saturate at 127 instead of 15; they cost twice the memory, and no run came close.
- **Optimal k rounded up:** fails no test (test 4 asks for 7, and 6.64 rounds up to 7 too), and the rate barely changes near the optimum.

## 7. The full program
> **In one line:** hashing, two filters, a kit, 12 tests, 12 mutants, the model check, variants and two experiments, in one file.
>
> **Picture:** the cloakroom, run through 2,000 busy evenings with an auditor who knows exactly which coats came in.

```java
import java.util.*;
import java.util.function.*;

public class BloomLab {                                                         // Bloom filter and counting Bloom filter: 12 tests, 12 mutants, a 2,000-seed model check
    static long fnv(String s) { long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return h; }   // FNV-1a, 64 bits
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }       // SplitMix64 finaliser
    static abstract class Hashed {                                              // k positions from two hashes: h1 + i × h2 (double hashing)
        final int m, k;
        Hashed(int m, int k) { if (m < 1 || k < 1) throw new IllegalArgumentException("m and k must be positive"); this.m = m; this.k = k; }
        long h1(String s) { return mix(fnv(s)); }
        long h2(long h1) { return mix(h1 ^ 0x9E3779B97F4A7C15L) | 1; }          // odd, so it is never 0
        int hashes() { return k; }
        int index(long h1, long h2, int i) { return (int) Math.floorMod(h1 + i * h2, (long) m); }   // floorMod: h1 + i × h2 may be negative
        int[] positions(String s) { long a = h1(s), b = h2(a); int[] p = new int[hashes()]; for (int i = 0; i < p.length; i++) p[i] = index(a, b, i); return p; }
    }
    static class Bloom extends Hashed {
        final long[] bits; int added;
        Bloom(int m, int k) { super(m, k); bits = new long[words(m)]; }
        int words(int m) { return (m + 63) >>> 6; }                             // round up: m need not be a multiple of 64
        void set(int i) { bits[i >>> 6] |= 1L << i; }                           // a long shift uses the low 6 bits of i
        boolean get(int i) { return (bits[i >>> 6] & 1L << i) != 0; }
        void add(String s) { for (int p : positions(s)) set(p); added++; }
        boolean mightContain(String s) { for (int p : positions(s)) if (!get(p)) return false; return true; }
        int bitCount() { int c = 0; for (long w : bits) c += Long.bitCount(w); return c; }
        long combine(long a, long b) { return a | b; }
        Bloom union(Bloom o) {
            if (o.m != m || o.k != k) throw new IllegalArgumentException("union needs the same m and k");
            Bloom u = new Bloom(m, k); for (int i = 0; i < bits.length; i++) u.bits[i] = combine(bits[i], o.bits[i]); u.added = added + o.added; return u;
        }
        double estimateCount() { return -(double) m / k * Math.log(1 - (double) bitCount() / m); }   // from the fraction of bits set
        double expectedFpp(long n) { return Math.pow(1 - Math.exp(-(double) k * n / m), k); }
    }
    static class Counting extends Hashed {                                      // 4-bit counters; a counter that reaches 15 stays 15 forever
        final byte[] c; boolean saturated;
        Counting(int m, int k) { super(m, k); c = new byte[m]; }
        void add(String s) { for (int p : positions(s)) inc(p); }
        void inc(int p) { if (c[p] < 15) c[p]++; if (c[p] == 15) saturated = true; }   // from 15 on, the counter is stuck
        void dec(int p) { if (c[p] < 15) c[p]--; }                              // a saturated counter can't know how many items share it, so it never goes down
        boolean mightContain(String s) { for (int p : positions(s)) if (c[p] <= 0) return false; return true; }
        boolean remove(String s) { if (!mightContain(s)) return false; for (int p : positions(s)) dec(p); return true; }   // only remove what you added
    }
    static class Kit {                                                          // factories and sizing, so a mutant can replace one piece
        Bloom bloom(int m, int k) { return new Bloom(m, k); }
        Counting counting(int m, int k) { return new Counting(m, k); }
        int optimalM(long n, double p) { return (int) Math.ceil(-n * Math.log(p) / (Math.log(2) * Math.log(2))); }
        int optimalK(long n, long m) { return Math.max(1, (int) Math.round((double) m / n * Math.log(2))); }
    }
    static final Kit REAL = new Kit();
    static final Map<String, Kit> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("position with % instead of floorMod", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { int index(long a, long b, int i) { return (int) ((a + i * b) % m); } }; } });
        MUTANTS.put("one hash fewer (loop to k - 1)", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { int hashes() { return k - 1; } }; } });
        MUTANTS.put("positions i x h1 (position 0 for every key)", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { int index(long a, long b, int i) { return (int) Math.floorMod(i * a, (long) m); } }; } });
        MUTANTS.put("mightContain if any position is set", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { boolean mightContain(String s) { for (int p : positions(s)) if (get(p)) return true; return false; } }; } });
        MUTANTS.put("word index i >>> 5", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { void set(int i) { bits[i >>> 5] |= 1L << i; } boolean get(int i) { return (bits[i >>> 5] & 1L << i) != 0; } }; } });
        MUTANTS.put("m / 64 words (rounded down)", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { int words(int m) { return m >>> 6; } }; } });
        MUTANTS.put("optimal m with log10", new Kit() { int optimalM(long n, double p) { return (int) Math.ceil(-n * Math.log10(p) / (Math.log(2) * Math.log(2))); } });
        MUTANTS.put("optimal k rounded down", new Kit() { int optimalK(long n, long m) { return Math.max(1, (int) ((double) m / n * Math.log(2))); } });
        MUTANTS.put("union with AND", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { long combine(long a, long b) { return a & b; } }; } });
        MUTANTS.put("counting: add wraps at 16", new Kit() { Counting counting(int m, int k) { return new Counting(m, k) { void inc(int p) { c[p] = (byte) ((c[p] + 1) & 15); } }; } });
        MUTANTS.put("counting: remove lowers a saturated counter", new Kit() { Counting counting(int m, int k) { return new Counting(m, k) { void dec(int p) { if (c[p] > 0) c[p]--; } }; } });
        MUTANTS.put("counting: remove without the membership check", new Kit() { Counting counting(int m, int k) { return new Counting(m, k) { boolean remove(String s) { for (int p : positions(s)) dec(p); return true; } }; } });
        HARMLESS.put("h2 not forced odd", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { long h2(long a) { return mix(a ^ 0x9E3779B97F4A7C15L); } }; } });
        HARMLESS.put("String.hashCode instead of FNV-1a", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { long h1(String s) { return mix(s.hashCode()); } }; } });
        HARMLESS.put("counting: 8-bit counters (saturate at 127)", new Kit() { Counting counting(int m, int k) { return new Counting(m, k) { void inc(int p) { if (c[p] < 127) c[p]++; if (c[p] == 127) saturated = true; } void dec(int p) { if (c[p] < 127) c[p]--; } }; } });
        HARMLESS.put("optimal k rounded up", new Kit() { int optimalK(long n, long m) { return Math.max(1, (int) Math.ceil((double) m / n * Math.log(2))); } });
    }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) {                      // body returns null on success, or what it got
        String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); }
        expect(name, got == null, got);
    }
    static String keys(String p, int i) { return p + i; }
    static void suite(Kit kit) {
        test("1 an empty filter contains nothing", () -> { Bloom b = kit.bloom(1_000, 4); for (int i = 0; i < 100; i++) if (b.mightContain(keys("k", i))) return "k" + i; return b.bitCount() == 0 ? null : "bits " + b.bitCount(); });
        test("2 no false negatives for 1,000 added keys", () -> { Bloom b = kit.bloom(10_000, 7); for (int i = 0; i < 1_000; i++) b.add(keys("user:", i)); for (int i = 0; i < 1_000; i++) if (!b.mightContain(keys("user:", i))) return "missing user:" + i; return null; });
        test("3 one key sets 1 to k bits; adding it again changes nothing", () -> { Bloom b = kit.bloom(10_000, 7); b.add("x"); int c = b.bitCount(); b.add("x"); return c >= 1 && c <= 7 && b.bitCount() == c ? null : c + " then " + b.bitCount(); });
        test("4 sizing for n = 1,000,000 and p = 1%: m 9,585,059 bits, k 7", () -> { int m = kit.optimalM(1_000_000, 0.01), k = kit.optimalK(1_000_000, m); return m == 9_585_059 && k == 7 ? null : "m " + m + ", k " + k; });
        test("5 false-positive rate within 20% of the formula (m 10,000, k 3, n 1,000)", () -> { Bloom b = kit.bloom(10_000, 3); for (int i = 0; i < 1_000; i++) b.add(keys("in:", i));
            int fp = 0; for (int i = 0; i < 100_000; i++) if (b.mightContain(keys("out:", i))) fp++; double got = fp / 100_000.0, want = b.expectedFpp(1_000);
            return Math.abs(got - want) <= 0.2 * want ? null : String.format("%.4f vs %.4f", got, want); });
        test("6 m = 1,000 (not a multiple of 64) works to the last bit", () -> { Bloom b = kit.bloom(1_000, 4); for (int i = 0; i < 300; i++) b.add(keys("e", i)); for (int i = 0; i < 300; i++) if (!b.mightContain(keys("e", i))) return "missing e" + i; return b.bitCount() <= 1_000 ? null : "bits " + b.bitCount(); });
        test("7 union equals the filter of both sets; different sizes refused", () -> { Bloom a = kit.bloom(4_096, 5), b = kit.bloom(4_096, 5), all = kit.bloom(4_096, 5);
            for (int i = 0; i < 500; i++) { a.add(keys("a", i)); all.add(keys("a", i)); } for (int i = 0; i < 500; i++) { b.add(keys("b", i)); all.add(keys("b", i)); }
            if (!Arrays.equals(a.union(b).bits, all.bits)) return "bits differ";
            try { a.union(kit.bloom(2_048, 5)); return "no exception"; } catch (IllegalArgumentException e) { return null; } });
        test("8 the count estimate from the bits is within 3% of 1,000", () -> { Bloom b = kit.bloom(10_000, 3); for (int i = 0; i < 1_000; i++) b.add(keys("c", i)); double e = b.estimateCount(); return Math.abs(e - 1_000) <= 30 ? null : String.format("%.1f", e); });
        test("9 counting: add 100 keys, remove them all, every counter is 0", () -> { Counting c = kit.counting(2_000, 4); for (int i = 0; i < 100; i++) c.add(keys("r", i)); for (int i = 0; i < 100; i++) if (!c.remove(keys("r", i))) return "refused r" + i;
            for (byte x : c.c) if (x != 0) return "counter " + x; return null; });
        test("10 counting: a key added 3 times survives 2 removes, not 3", () -> { Counting c = kit.counting(1_000, 4); for (int i = 0; i < 3; i++) c.add("x"); c.remove("x"); c.remove("x"); boolean still = c.mightContain("x"); c.remove("x");
            return still && !c.mightContain("x") ? null : "after 2: " + still + ", after 3: " + c.mightContain("x"); });
        test("11 counting: a key added 20 times is still there after 19 removes", () -> { Counting c = kit.counting(1_000, 4); for (int i = 0; i < 20; i++) c.add("hot"); for (int i = 0; i < 19; i++) c.remove("hot"); return c.mightContain("hot") ? null : "gone"; });
        test("12 counting: removing a key never added is refused and changes nothing", () -> { Counting c = kit.counting(1_000, 4); for (int i = 0; i < 20; i++) c.add(keys("p", i)); String ghost = null;
            for (int i = 0; ghost == null; i++) if (!c.mightContain(keys("ghost", i))) ghost = keys("ghost", i);
            byte[] before = c.c.clone(); boolean r = c.remove(ghost); return !r && Arrays.equals(before, c.c) ? null : "removed " + r; });
    }
    static int failsOf(Kit kit) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(kit); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    static String randomRun(Kit kit, long seed, long[] st) {                    // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int m = 64 + r.nextInt(4_033), k = 1 + r.nextInt(8), U = 50 + r.nextInt(2_000);   // m from 64 to 4,096, k from 1 to 8
            Bloom b = kit.bloom(m, k); Set<String> in = new HashSet<>(); List<String> order = new ArrayList<>();
            for (int op = 0, n = 100 + r.nextInt(900); op < n; op++) {
                String s = "u" + r.nextInt(U);
                if (r.nextInt(3) == 0) { b.add(s); if (in.add(s)) order.add(s); }
                else { boolean got = b.mightContain(s); if (in.contains(s) && !got) return "bloom: false negative for " + s;
                    if (st != null && !in.contains(s)) { st[0]++; if (got) st[1]++; st[2] += Math.round(1e6 * b.expectedFpp(in.size())); } }
            }
            if (b.bitCount() > (long) k * in.size()) return "bloom: more bits than k x keys";
            Bloom again = kit.bloom(m, k); Collections.shuffle(order, r); for (String s : order) again.add(s);
            if (!Arrays.equals(again.bits, b.bits)) return "bloom: bits depend on insertion order";
            Counting c = kit.counting(m, k); Map<String, Integer> bag = new HashMap<>(); int U2 = 5 + r.nextInt(200);
            for (int op = 0, n = 100 + r.nextInt(900); op < n; op++) {
                String s = "v" + r.nextInt(U2); int x = r.nextInt(10), have = bag.getOrDefault(s, 0);
                if (x < 4) { c.add(s); bag.merge(s, 1, Integer::sum); if (st != null) st[3]++; }
                else if (x < 7) { if (have > 0) { if (!c.remove(s)) return "counting: refused to remove a present key " + s; bag.merge(s, -1, Integer::sum); if (st != null) st[4]++; }
                    else if (!c.mightContain(s)) { byte[] before = c.c.clone(); if (c.remove(s) || !Arrays.equals(before, c.c)) return "counting: removed an absent key " + s; if (st != null) st[5]++; } }
                else if (have > 0 && !c.mightContain(s)) return "counting: false negative for " + s;
            }
            for (var e : bag.entrySet()) if (e.getValue() > 0 && !c.mightContain(e.getKey())) return "counting: false negative for " + e.getKey() + " at the end";
            if (!c.saturated) {                                                 // nothing ever saturated: the counters must equal a recount of what is present
                int[] want = new int[m]; for (var e : bag.entrySet()) for (int j = 0; j < e.getValue(); j++) for (int p : c.positions(e.getKey())) want[p]++;
                for (int p = 0; p < m; p++) if (c.c[p] != want[p]) return "counting: counter " + p + " is " + c.c[p] + ", recount " + want[p];
            } else if (st != null) st[6]++;
            return null;
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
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
        long[] st = new long[8]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (m 64-4,096, k 1-8; adds and queries on a plain filter, then adds, removes and queries on a counting one): real design fails %d of 2,000%n", realBad);
        System.out.printf("  %,d queries for absent keys: %,d false positives (%.2f%%); the formula at each query predicted %.2f%%%n", st[0], st[1], 100.0 * st[1] / st[0], st[2] / 1e4 / st[0]);
        System.out.printf("  counting: %,d adds, %,d removes of present keys, %,d refused removes of absent keys; %,d runs saturated a counter%n", st[3], st[4], st[5], st[6]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-48s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }
        System.out.println("false positives against the formula, 10,000 keys, 200,000 absent keys queried:");
        for (int bitsPer : new int[] { 8, 10 }) {
            StringBuilder line = new StringBuilder(String.format("  %2d bits per key (optimal k %d): ", bitsPer, REAL.optimalK(10_000, 10_000L * bitsPer)));
            for (int k = 1; k <= 10; k++) { Bloom b = REAL.bloom(10_000 * bitsPer, k); for (int i = 0; i < 10_000; i++) b.add("key:" + i);
                int fp = 0; for (int i = 0; i < 200_000; i++) if (b.mightContain("miss:" + i)) fp++;
                line.append(String.format("k%d %.2f/%.2f%s", k, 100.0 * fp / 200_000, 100 * b.expectedFpp(10_000), k < 10 ? "  " : "")); }
            System.out.println(line + "  (measured/formula, %)");
        }
        System.out.println("hash quality: 10,000 keys user:0..user:9999, m 95,851, k 7, 200,000 absent keys user:10000..");
        Map<String, Kit> hk = new LinkedHashMap<>(); hk.put("FNV-1a + SplitMix64", REAL); hk.put("String.hashCode + SplitMix64", HARMLESS.get("String.hashCode instead of FNV-1a"));
        hk.put("String.hashCode, no mixing", new Kit() { Bloom bloom(int m, int k) { return new Bloom(m, k) { long h1(String s) { return s.hashCode(); } long h2(long a) { return (a >>> 16) | 1; } }; } });
        for (var e : hk.entrySet()) {
            Bloom b = e.getValue().bloom(95_851, 7); for (int i = 0; i < 10_000; i++) b.add("user:" + i); int fp = 0; for (int i = 10_000; i < 210_000; i++) if (b.mightContain("user:" + i)) fp++;
            System.out.printf("  %-30s %,d false positives (%.3f%%), formula %.3f%%%n", e.getKey(), fp, 100.0 * fp / 200_000, 100 * b.expectedFpp(10_000));
        }
        Counting cs = REAL.counting(1_000, 4); for (int i = 0; i < 20; i++) cs.add("hot"); int pos = cs.positions("hot")[0], before = cs.c[pos];
        System.out.printf("saturation: 'hot' added 20 times, its first counter reads %d; after 19 removes it reads %d and 'hot' is still there: %b%n", before, removeN(cs, "hot", 19, pos), cs.mightContain("hot"));
    }
    static int removeN(Counting c, String s, int n, int pos) { for (int i = 0; i < n; i++) c.remove(s); return c.c[pos]; }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 an empty filter contains nothing
  PASS 2 no false negatives for 1,000 added keys
  PASS 3 one key sets 1 to k bits; adding it again changes nothing
  PASS 4 sizing for n = 1,000,000 and p = 1%: m 9,585,059 bits, k 7
  PASS 5 false-positive rate within 20% of the formula (m 10,000, k 3, n 1,000)
  PASS 6 m = 1,000 (not a multiple of 64) works to the last bit
  PASS 7 union equals the filter of both sets; different sizes refused
  PASS 8 the count estimate from the bits is within 3% of 1,000
  PASS 9 counting: add 100 keys, remove them all, every counter is 0
  PASS 10 counting: a key added 3 times survives 2 removes, not 3
  PASS 11 counting: a key added 20 times is still there after 19 removes
  PASS 12 counting: removing a key never added is refused and changes nothing
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  position with % instead of floorMod              killed by 7 tests | random runs: fails 2,000 of 2,000; first: seed 1: ArrayIndexOutOfBoundsException
  one hash fewer (loop to k - 1)                   killed by 2 tests | random runs: fails     0 of 2,000; first: -
  positions i x h1 (position 0 for every key)      killed by 2 tests | random runs: fails     0 of 2,000; first: -
  mightContain if any position is set              killed by 1 test  | random runs: fails     0 of 2,000; first: -
  word index i >>> 5                               killed by 7 tests | random runs: fails 2,000 of 2,000; first: seed 1: ArrayIndexOutOfBoundsException
  m / 64 words (rounded down)                      killed by 5 tests | random runs: fails 1,873 of 2,000; first: seed 1: ArrayIndexOutOfBoundsException
  optimal m with log10                             killed by 1 test  | random runs: fails     0 of 2,000; first: -
  optimal k rounded down                           killed by 1 test  | random runs: fails     0 of 2,000; first: -
  union with AND                                   killed by 1 test  | random runs: fails     0 of 2,000; first: -
  counting: add wraps at 16                        killed by 1 test  | random runs: fails   278 of 2,000; first: seed 3: counting: false negative for v6 at the end
  counting: remove lowers a saturated counter      killed by 1 test  | random runs: fails     2 of 2,000; first: seed 1134: counting: refused to remove a present key v7
  counting: remove without the membership check    killed by 1 test  | random runs: fails 2,000 of 2,000; first: seed 1: counting: removed an absent key v40
  12/12 mutants killed
random runs (m 64-4,096, k 1-8; adds and queries on a plain filter, then adds, removes and queries on a counting one): real design fails 0 of 2,000
  622,095 queries for absent keys: 34,960 false positives (5.62%); the formula at each query predicted 5.60%
  counting: 445,235 adds, 178,467 removes of present keys, 152,403 refused removes of absent keys; 305 runs saturated a counter
variants that look like bugs but never broke a random run (tests they fail are shown):
  h2 not forced odd                                0 failing tests, fails 0 of 2,000
  String.hashCode instead of FNV-1a                0 failing tests, fails 0 of 2,000
  counting: 8-bit counters (saturate at 127)       0 failing tests, fails 0 of 2,000
  optimal k rounded up                             0 failing tests, fails 0 of 2,000
false positives against the formula, 10,000 keys, 200,000 absent keys queried:
   8 bits per key (optimal k 6): k1 11.85/11.75  k2 4.82/4.89  k3 3.00/3.06  k4 2.38/2.40  k5 2.21/2.17  k6 2.22/2.16  k7 2.42/2.29  k8 2.69/2.55  k9 3.03/2.92  k10 3.53/3.42  (measured/formula, %)
  10 bits per key (optimal k 7): k1 9.50/9.52  k2 3.26/3.29  k3 1.71/1.74  k4 1.18/1.18  k5 0.92/0.94  k6 0.82/0.84  k7 0.77/0.82  k8 0.81/0.85  k9 0.85/0.91  k10 0.97/1.02  (measured/formula, %)
hash quality: 10,000 keys user:0..user:9999, m 95,851, k 7, 200,000 absent keys user:10000..
  FNV-1a + SplitMix64            1,976 false positives (0.988%), formula 1.004%
  String.hashCode + SplitMix64   1,974 false positives (0.987%), formula 1.004%
  String.hashCode, no mixing     13,067 false positives (6.534%), formula 1.004%
saturation: 'hot' added 20 times, its first counter reads 15; after 19 removes it reads 15 and 'hot' is still there: true
```

What it shows:
- **Two kinds of bug.**
  - Four mutants (`%`, `>>> 5`, rounded-down words, no membership check) break correctness, and the random runs catch them in 1,873 to 2,000 of 2,000 runs.
  - Six others (one hash fewer, i × h1, "any position", `log10`, k rounded down, AND for union) never give a false negative, so they pass all 2,000 random runs. Only tests that check *rates* and *exact values* catch them.
  - A Bloom filter can be wrong in a way no correctness check sees: too many false positives.
- **The counter bugs are rare in random runs:** wrapping at 16 failed 278 runs and lowering a saturated counter only 2, because few runs add one key 15 or more times. Test 11 targets them on purpose.
- **The formula is accurate:** over the random runs, 5.62% false positives against 5.60% predicted at each query. In the table, measured and predicted agree within 0.14 points everywhere, and the minimum is near the optimal k (k = 5 to 6 at 8 bits per key, k = 7 at 10).
- **Hash quality:** for the keys user:0 to user:9999, `String.hashCode` with SplitMix64 gave 0.987% (target 1.004%), the same as FNV-1a. Without mixing, it gave 6.534%. Neighbouring keys have hashCodes that differ by small amounts, so their h1 values are close and their h2 = h1 >>> 16 values are often equal; their positions then sit at nearly the same offsets, and they clump.
- **Saturation is sticky on purpose:** "hot" added 20 times reads 15, still reads 15 after 19 removes, and is still found.

## 8. How the built-in pieces work inside
> **In one line:** a `long[]` with shifts, `Long.bitCount`, `Math.floorMod`, and a `byte[]` of counters.
>
> **Picture:** the hooks, 64 to a rail, and a tally counter under each hook on the second wall.

- **`1L << i`:** Java uses only the low 6 bits of the shift count for a `long` (as I know the language rule), so `1L << i` is bit i mod 64 of its word, and `i >>> 6` picks the word. That is why `set` and `get` need no `% 64`.
- **`Long.bitCount`:** counts the set bits of a word. As I know it, the JIT turns it into the CPU's popcount instruction, so `bitCount()` over 150,000 words is fast. `estimateCount` uses it: n ≈ −(m/k) ln(1 − X/m), where X is the number of bits set.
- **`Math.floorMod(long, long)`:** a result in [0, m) even when the dividend is negative, unlike `%`.
- **`byte[]`:** one counter per byte, with values 0 to 15. A real counting filter packs two 4-bit counters per byte, so it is 4 times a plain filter's size.
- **`HashSet` and `HashMap` in the model check:** the exact truth the filters are compared with.
- **Seeds:** `new Random(seed × 0x9E3779B97F4A7C15L)`, because neighbouring small seeds give correlated first values from `java.util.Random` (I found that on Day 73).

## 9. Dry run of three tests
> **In one line:** trace the tests behind the last partial word, saturation and refusing a ghost.
>
> **Picture:** three evenings at the cloakroom, hook by hook.

- **Test 6, m = 1,000.**
  - Words = (1,000 + 63) >>> 6 = 16, so 1,024 bits, of which positions 0 to 999 are used (`floorMod` with m = 1,000).
  - Position 999 is in word 15 (999 >>> 6), bit 39.
  - With m / 64 = 15 words (the mutant), position 960 or above indexes word 15, which doesn't exist: `ArrayIndexOutOfBoundsException`. With 300 keys × 4 positions, landing in the 40 positions from 960 to 999 is practically certain, and it happened.
- **Test 11, saturation.**
  - "hot" is added 20 times. Its 4 counters go 1, 2, ..., 15 and then stay at 15 for the last 5 adds.
  - 19 removes: each finds `mightContain` true and calls `dec`, which does nothing at 15. "hot" is still found.
  - **Lowering a saturated counter (mutant):** the counters reach 0 after 15 removes. The 16th remove is refused, so "hot", added 20 times and removed 15, is gone: a false negative.
  - **Wrapping at 16 (mutant):** the 16th add wraps to 0, and after 20 adds the counters read 4. 4 removes empty them.
- **Test 12, a ghost.**
  - 20 keys are added to 1,000 counters. The test takes the first "ghostN" that `mightContain` says is absent.
  - `remove(ghost)` checks `mightContain` first, gets false, and returns false. No counter changes.
  - **The mutant** lowers the ghost's 4 counters anyway. Any that were 0 become −1 (a `byte` can be negative), and any that were 1 become 0, which can hide one of the 20 real keys.

## 10. Concurrency and time: the cost of a lookup, timed
> **In one line:** in memory, a `HashSet` of the same strings was faster; a Bloom filter wins on memory and when the alternative is a disk or network read.
>
> **Picture:** checking 7 hooks across the wall against glancing at one numbered shelf, when the shelf is right next to you.

```java
import java.util.*;
public class BloomTimed {                                                       // in-process cost of a Bloom filter against a HashSet of the same 1,000,000 strings
    public static void main(String[] a) {
        int n = 1_000_000; String[] in = new String[n], out = new String[n];
        for (int i = 0; i < n; i++) { in[i] = "user:" + i; out[i] = "miss:" + i; }
        BloomLab.Kit kit = BloomLab.REAL; int m = kit.optimalM(n, 0.01), k = kit.optimalK(n, m);
        StringBuilder res = new StringBuilder(); long sink = 0;
        for (int round = 0; round < 3; round++) {                               // the first rounds warm up the JIT; the last is printed
            res.setLength(0);
            long t0 = System.nanoTime(); BloomLab.Bloom b = kit.bloom(m, k); for (String s : in) b.add(s); double add = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); int hit = 0; for (String s : in) if (b.mightContain(s)) hit++; double qh = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); int fp = 0; for (String s : out) if (b.mightContain(s)) fp++; double qm = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); HashSet<String> h = new HashSet<>(); for (String s : in) h.add(s); double hadd = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); int hh = 0; for (String s : in) if (h.contains(s)) hh++; double hqh = (System.nanoTime() - t0) / (double) n;
            t0 = System.nanoTime(); int hm = 0; for (String s : out) if (h.contains(s)) hm++; double hqm = (System.nanoTime() - t0) / (double) n;
            sink += hit + fp + hh + hm;
            res.append(String.format("Bloom (m %,d bits = %,d KB, k %d): add %.1f ns, hit %.1f ns, miss %.1f ns; %,d of %,d present found, %,d false positives (%.2f%%)%n",
                m, b.bits.length * 8 / 1024, k, add, qh, qm, hit, n, fp, 100.0 * fp / n));
            res.append(String.format("HashSet<String>: add %.1f ns, hit %.1f ns, miss %.1f ns; %,d found, %,d false positives%n", hadd, hqh, hqm, hh, hm));
        }
        System.out.print(res); if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
Bloom (m 9,585,059 bits = 1,170 KB, k 7): add 102.1 ns, hit 75.6 ns, miss 88.8 ns; 1,000,000 of 1,000,000 present found, 9,943 false positives (0.99%)
HashSet<String>: add 35.2 ns, hit 10.6 ns, miss 11.1 ns; 1,000,000 found, 0 false positives
```

- **The setup:** 1,000,000 strings `user:i` added and queried, and 1,000,000 `miss:i` queried, in a filter sized for 1% (9,585,059 bits, 1,170 KB, k = 7), against a `HashSet<String>`. Three rounds; the last is printed. Over 7 runs (the 6 below and the pasted one):
  - **Bloom:** add 95.5–123.6 ns, hit 75.1–104.8 ns, miss 84.6–104.1 ns. 9,943 false positives (0.99%) in every run, and every present key found.
  - **`HashSet`:** add 34.3–56.9 ns, hit 10.1–13.2 ns, miss 10.6–21.2 ns.
  - The `HashSet` was faster at all three in every run.
- **Why the filter lost here:**
  - It hashes every character of the key on every call. As I know it, a `String` caches its `hashCode`, so the `HashSet` hashed each string once.
  - It makes 7 reads scattered over 1.17 MB, and my `positions` allocates an `int[]` per call.
  - Its hits query the very `String` objects that were added, and as I know it `String.equals` returns at once for the same object.
  - **A miss didn't run faster than a hit,** although it could stop at the first 0 bit: `positions` computes all k positions first. Computing them one at a time and stopping early is an easy improvement.
- **Why it still wins:**
  - **Memory:** 1,170 KB for 1,000,000 keys. As I know it, a `HashSet` of a million short strings takes tens of megabytes (each String, its byte array and a hash-table node). I didn't measure that today.
  - **What it saves:** in an LSM-tree, a "no" from a file's filter skips a disk read of microseconds to milliseconds (as I know it, that is why RocksDB and Cassandra keep one per file). At 0.1 µs a check, the filter is nearly free next to that.
- **Concurrency:** setting a bit is `bits[w] |= mask`, a read-modify-write. Two threads adding at once can lose a bit, and a lost bit is a **false negative**. A concurrent filter needs a compare-and-set loop per word (for example on an `AtomicLongArray`) or a lock per stripe of words. Queries can then read without a lock: a bit, once set, never clears. A counting filter needs the same for its counters, and remove makes lock-free reads harder.

## 11. Extensibility: likely follow-ups
> **In one line:** grow it, delete from it, shrink it, or use it across machines.
>
> **Picture:** the cloakroom gets a second wall, a coat-return desk and a branch across town.

- **A growing set:** a filter can't be resized, because the keys are gone. Stack filters: when one is full, start a larger one with a tighter target (as I know it, "scalable Bloom filters"). A query checks all of them.
- **Removal without counters:** as I know them, cuckoo filters store short fingerprints in a cuckoo hash table, support delete, and use less space than a counting Bloom filter for low false-positive rates.
- **Rebuild instead of remove:** many systems never delete. They rebuild the filter when its file is rewritten (LSM compaction), which also resets any saturation.
- **Shipping a filter:** two services with the same m, k and hash can send each other filters and union them with OR (test 7). It is a cheap "do you probably have this?" across a network.
- **Count-min sketch:** the same hashing idea with counters, answering "how many times?" with an overestimate.
- **Blocked Bloom filters:** all k positions inside one 64-byte cache line, so a lookup costs 1 cache miss instead of k, at a slightly higher false-positive rate.

## 12. Common mistakes
> **In one line:** each of these is a mutant, a variant or a real-world bug.
>
> **Picture:** the ways the cloakroom lost a coat, or claimed to have one it didn't.

1. **`%` on a possibly negative hash** (mutant: every random run).
2. **An undersized word array** for m not a multiple of 64 (mutant: 1,873 runs).
3. **Removing from a plain filter by clearing bits:** clears bits other keys share, which gives false negatives. That is why the counting filter exists.
4. **Counters that wrap** (mutant: 278 runs), or **that go down after saturating** (mutant: 2 runs, test 11).
5. **Removing a key that was never added** (mutant: 2,000 runs). Even with the membership check, a never-added key that is a false positive can't be told apart, so callers must remove only what they added.
6. **Weak hashing:** an unmixed `String.hashCode` gave 6.5 times the target rate on sequential keys.
7. **Sizing with the wrong logarithm, or k rounded down** (mutants: test 4). Rate-only bugs pass every correctness check.
8. **Treating AND as an intersection:** it overestimates.
9. **Unsynchronised adds from several threads:** a lost update is a lost bit, and a false negative.
10. **Expecting it to beat an in-memory `HashSet` on speed:** it didn't, in section 10.

## 13. Every-corner checklist
> **In one line:** tick each before you say "done".
>
> **Picture:** the auditor's form.

- [ ] Positions with `floorMod` (or an unsigned reduction), never `%` on a signed value.
- [ ] ⌈m / 64⌉ words; m not a multiple of 64 tested (test 6).
- [ ] k positions from h1 + i × h2, with h2 non-zero.
- [ ] A well-mixed 64-bit hash; sequential keys tested.
- [ ] `optimalM` with natural logs; `optimalK` rounded to nearest, at least 1 (test 4).
- [ ] False-positive rate measured against the formula (test 5).
- [ ] Union refuses different m or k (test 7).
- [ ] Counting: saturate and stay saturated (test 11); refuse surely-absent removes (test 12); document "remove only what you added".
- [ ] Concurrency: CAS or striped locks for adds, if shared.
- [ ] Memory and lookup time measured against the alternative you are replacing.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the cloakroom's FAQ.

1. **Why no false negatives?** Adding a key sets all its k bits, and bits are never cleared, so a later query finds them all set.
2. **Bits per key for 1%?** About 9.6, with k = 7. For 0.1%, about 14.4 with k = 10.
3. **Why is there an optimal k?** More hashes give more chances to hit a 0 bit for an absent key, but they also fill the array faster. The rate is lowest at k = (m/n) ln 2, where about half the bits are set.
4. **Can you delete?** Not from a plain filter. A counting filter can (4 bits per position, 4 times the size), as long as you delete only what you added and counters that saturate stay saturated. Or rebuild, or use a cuckoo filter.
5. **Why not a `HashSet`?** Memory: about 10 bits per key against tens of bytes, and no keys stored at all, which can matter for privacy. In memory, a `HashSet` was faster (section 10).
6. **How do you get k hashes cheaply?** Two 64-bit hashes and h1 + i × h2 (double hashing).
7. **How do you estimate how many keys are in it?** From the fraction of bits set: n ≈ −(m/k) ln(1 − X/m), within 3% in test 8.
8. **1 billion usernames, "is it taken?"** A 1.2 GB filter at 1% (by the formula: 9.6 bits × 10⁹). Answer "available" on a "no", and on a "probably yes" check the database. 99% of available names never touch the database.

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the cloakroom's incident log.

1. **"After a deploy, some existing rows are reported missing."** A false negative: check for a concurrent add without CAS, a resize that kept the old bits with a new m, or a hash function that changed between writing and reading (the filter must be rebuilt with the same hash).
2. **"Disk reads per lookup went up 5x, and nothing is wrong functionally."** The false-positive rate is too high: more keys than the filter was sized for, a sizing bug, or a weak hash. Measure the fraction of bits set (about half is the design point).
3. **"The counting filter forgot a hot key after a burst of deletes."** Counters that wrap, or that go down after saturating; or someone removed keys that were never added.
4. **"Union of two shards' filters is garbage."** Different m, k or hash seeds. Refuse the union (test 7).

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** 7 hooks per coat; an empty hook means "not here".

- m = ⌈−n ln p / (ln 2)²⌉, k = round((m/n) ln 2); 9.6 bits per key and k = 7 for 1%.
- Positions floorMod(h1 + i × h2, m); a mixed 64-bit hash.
- No false negatives; false positives ≈ (1 − e^(−kn/m))^k, measured within 0.14 points of it in section 7's table.
- Counting: 4-bit counters, saturate at 15 and stay; refuse surely-absent removes; remove only what you added.
- Union = OR. AND overestimates the intersection.
- In memory a `HashSet` was faster; the filter wins on memory and in front of slow lookups.
- Practice: [day-74-practice-problems.md](day-74-practice-problems.md).
