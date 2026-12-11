# Day 77: Design a Cuckoo Filter (a set-membership filter that, unlike a Bloom filter, can delete: each item stores a short fingerprint in one of two buckets, the second bucket found from the first and the fingerprint alone, so items can be kicked from bucket to bucket to make room; 4 slots per bucket reach about 95% load; false positives at most about 2b / 2^f; a one-slot stash so a failed insert loses nothing)

**Goal:**
- Design a **cuckoo filter**: `insert(item)`, `contains(item)` and `delete(item)` in m buckets of b slots, each slot holding an f-bit fingerprint. With b = 4 and f = 12 it answers "maybe present" wrongly for about 0.18% of absent items at 95% load, in **12.63 bits per item**, where a Bloom filter needs 13.12 for the same rate, and it can delete.
- Get the details right:
  - **Partial-key cuckoo hashing:** i2 = i1 XOR hash(fingerprint), so a stored fingerprint can move to its other bucket without the item.
  - **m a power of two,** so that XOR stays in range and is its own inverse.
  - **Fingerprint 0 reserved** for empty slots.
  - **Kicks** with a limit, and a **stash** that keeps the last kicked fingerprint instead of losing it.
  - **Deletes** that remove one copy, and only of items that were inserted.
  - **Sizing** from the load and the false-positive rate you need.
- Know what interviewers probe:
  - why the other bucket is computed from the fingerprint and not the item;
  - why deleting an item that was never inserted is dangerous;
  - why the same item can be inserted only 2b times;
  - how load depends on b;
  - when a cuckoo filter beats a Bloom filter (low false-positive rates, deletes) and when it doesn't (high rates, inserts near full);
  - where it is used (as I know them: Redis's `CF.*` commands in its probabilistic module, and a few databases and network systems that need deletable filters).
- Ready for: "Design a Bloom filter that supports deletes", "Design a filter for a cache of 1 billion keys with deletes", "How does a cuckoo filter work?", "Cuckoo filter vs counting Bloom filter".

**Run:** `java CuckooLab.java` on JDK 21 (about 2 s: the 12 tests, the 12 mutants against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac CuckooLab.java CuckooTimed.java && java -Xmx2g CuckooTimed` (about 3 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `CuckooLab` printed the same output on 6 runs (md5 `c51efdf0`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks 1 to 64 buckets (a power of two), 1 to 4 slots, 1- to 10-bit fingerprints (small on purpose, so fingerprints collide often), 0 to 30 kicks, a filter seed, and 1 to 400 operations over a universe of 1 to 30 or 1 to 500 items: inserts (55%), deletes of a random item the filter currently holds (25%), and lookups (20%).
  - **The model** is the same algorithm written again from the description in section 4, with its own hash, fingerprint and other-bucket functions (written with `Long.remainderUnsigned` instead of masks, and buckets as arrays instead of one flat array), and its own `Random` with the same seed.
  - **Checked after every operation:** the filter's answer equals the model's; an item held is never reported absent (no false negatives); the count equals the number of items held.
  - **Checked at the end:** every bucket and the stash equal the model's, and every held item is found.
- **What I simplified, on purpose:**
  - Items are strings hashed with 64-bit FNV-1a and the SplitMix64 finaliser (as I know them, two common public-domain mixes), XORed with a seed; the low bits pick the first bucket and the high 32 bits make the fingerprint. Real implementations use Murmur3 or xxHash.
  - Each fingerprint sits in an `int`, so the table takes 32 bits per slot; a real filter packs f bits per slot (section 10 gives both sizes). As I know it, the original paper also sorts the fingerprints inside a bucket to save one more bit per item ("semi-sorting"); not done here.
  - One thread. Section 10 says what a concurrent filter needs.
- **Things I changed after a run:**
  - **The first experiment's heading was wrong.** It said "16,384 buckets", but the program used 16,384 slots in 16,384 / b buckets, so the bucket count changed with b. I changed the experiment to 65,536 slots in 65,536 / b buckets and the heading to say so. The loads moved by up to 2.8 points (1 slot: 49.5%, 52.3% and 48.8% before, 51.9%, 50.3% and 51.6% after), about the seed-to-seed spread.
  - **A pointless expression in the model:** both branches of a `?:` in its free-slot search were the same, so I removed it. No test or check changed.

---

## 1. Words you need today
> **In one line:** short fingerprints in buckets of b slots, two possible buckets per item, and kicks to make room.
>
> **Picture:** a cloakroom with racks of 4 hooks. Each coat gets a small numbered tag and may hang on one of two racks: its own, or the rack you get by combining its own rack number with its tag. When both racks are full, the attendant moves a coat already hanging to that coat's other rack, which needs only the tag, not the coat's owner.

- **Fingerprint:** f bits taken from the item's hash, never 0 (0 marks an empty slot). Two items with the same fingerprint and the same buckets look identical to the filter.
- **Bucket, slot:** m buckets of b slots; m is a power of two.
- **First bucket i1:** the low bits of the hash. **Other bucket i2 = i1 XOR hash(fp), masked to m − 1.** Because XOR is its own inverse, i1 = i2 XOR hash(fp): either bucket and the fingerprint give the other.
- **Kick:** move a random fingerprint out of a full bucket to its other bucket, put the new one in its place, and repeat until something lands in a free slot or the limit is reached.
- **Stash (the "victim"):** one extra slot that keeps the last kicked fingerprint when the limit is reached. While it is taken the filter is full and refuses inserts; a later delete may make room for it.
- **Load α:** stored fingerprints / (m b).
- **False positive:** `contains` says yes for an item never inserted, because one of the 2b fingerprints it checks happens to be equal to its own. As I know it, from Fan et al.'s 2014 paper, the rate is at most about 2b / 2^f, and nearer α × 2b / 2^f.

## 2. Requirements
> **In one line:** membership with no false negatives, deletes, a false-positive rate you choose with f, and a load near 95%.
>
> **Picture:** the cloakroom's promise: "If you left a coat, I'll always say yes; if you didn't, I'll rarely say yes; and you can collect your coat."

- **Functional:** `insert(s)` (true if stored, false if the filter is full), `contains(s)`, `delete(s)` (true if a copy was removed), `count`, `load()`; `Filter.bucketsFor(n, b)` and `Filter.fingerprintBitsFor(ε, b)`.
- **Guarantees:**
  - **No false negatives** for items inserted and not deleted (tests 2, 6, 7, 11, and every random run).
  - **False positives near α × 2b / 2^f** (test 8; section 7).
  - **Deletes remove exactly one copy** (tests 9, 10, 12, and every random run).
  - **A failed insert loses nothing:** the stash keeps the last kicked fingerprint, and later inserts are refused (tests 11 and 12).
- **Not required:** listing the items, counting copies of one item, deleting items that were never inserted (it is unsafe: section 7), resizing.

## 3. Entities and responsibilities
> **In one line:** a filter class with small overridable steps, a kit that builds it, and a model written separately.
>
> **Picture:** the racks, the attendant's rulebook, and an auditor with her own copy of the rules.

- **`Filter`:** m, b, f, `maxKicks`, seed, the flat `slot` array (m × b ints), its own `Random` for kicks, `count`, the stash (`victimFp`, `victimAt`) and a `kicks` counter; `hash`, `index`, `fp`, `alt`, `put`, `has`, `take`, `insert` (with the hooks `second`, `next` and `stash`), `contains` (with `inStash`), `delete` (with `replace`).
- **`Kit`:** `make(m, b, f, kicks, seed)` and `buckets(n, b)`. Each mutant and harmless variant is a `Kit` that replaces one small method.
- **The checker:** `suite` (12 tests), `randomRun` (the model check) and `Model` (the algorithm written again).

## 4. The flow
> **In one line:** hash once; first bucket from the low bits, fingerprint from the high bits, other bucket from both; insert, kick, or stash.
>
> **Picture:** the attendant's routine for a new coat.

1. **Hash** the item once: h = mix(FNV-1a(item) XOR seed).
2. **First bucket** i1 = h & (m − 1); **fingerprint** fp = bits 32 to 32 + f − 1 of h, or 1 if those are 0; **other bucket** i2 = (i1 XOR mix(fp)) & (m − 1).
3. **Insert:** if the stash is taken, refuse. Put fp in the first free slot of i1, else of i2. Otherwise pick i1 or i2 at random; up to `maxKicks` times, swap fp with a random slot of that bucket and move the evicted fingerprint to *its* other bucket, alt(i, evicted); stop when it fits. If the limit is reached, the fingerprint in hand goes to the stash; the insert still succeeded, because the new item's fingerprint is in the table.
4. **Contains:** fp in i1, or in i2, or in the stash with the stash's bucket equal to i1 or i2.
5. **Delete:** remove one copy of fp from i1, else from i2; if that freed a slot and the stash is taken, try to put the stash back in its bucket or its other bucket. Else remove the stash if it matches. Else return false.

## 5. APIs
> **In one line:** a handful of calls for the caller, and the hooks a mutant replaces.
>
> **Picture:** the cloakroom's counter.

- **Caller:** `kit.make(m, b, f, kicks, seed)`, `insert(s)`, `contains(s)`, `delete(s)`, `count`, `load()`, `Filter.bucketsFor(n, b)`, `Filter.fingerprintBitsFor(eps, b)`.
- **Hooks:** `alt`, `fp`, `put`, `has`, `take`, `second`, `next`, `stash`, `contains`, `delete`.
- **In Redis, as I know it:** `CF.RESERVE key capacity [BUCKETSIZE b] [MAXITERATIONS kicks]`, `CF.ADD`, `CF.ADDNX` (add only if not already present), `CF.EXISTS`, `CF.DEL`, `CF.COUNT`; a full filter grows by adding another filter (sub-filters), not by resizing.

## 6. The key design decisions
> **In one line:** eleven decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the cloakroom's rules, each written after a lost coat.

1. **The other bucket is i XOR hash(fp), with m a power of two.** XOR within m − 1 is its own inverse, so a fingerprint moved during a kick can always move back, and a lookup finds it in one of two places. With (i + hash(fp)) mod m instead, the other bucket of the other bucket is a third bucket: test 5 found bucket 0 with fingerprint 1 sent to 37 and not back; tests 2, 6 and 12 and 1,316 random runs lost or miscounted items.
2. **Buckets rounded up to a power of two.** Without it, 1,000,000 items in 4-slot buckets at 95% load would get 263,158 buckets, and the XOR could leave the table or fail to come back. Only test 3 caught it (263,158 and 236,843 instead of 524,288 and 262,144), and no random run, because they choose m directly. The cost: the load can be as low as 48%, as at 1,000,000 items (524,288 buckets); Redis-style filters fix that by adding sub-filters, and others use a non-power-of-two table with a different other-bucket rule (as I know it).
3. **Fingerprint 0 is reserved.** If 0 is a fingerprint, an item with fp 0 "fills" a slot that still reads as empty, so it is never found (a false negative), and a later item takes that slot: tests 6 and 7, 940 runs.
4. **Fingerprint and bucket from different bits.** Taking the fingerprint from the low bits, which also choose the bucket, makes the fingerprint a function of the bucket (here fp = i1 & 15 with f = 4): every item in a bucket has the same fingerprint and the same other bucket. Test 8 measured 83,305 false positives in 100,000 lookups instead of under 3,125; test 7's filter was full at 459 items (45% of 1,024 slots) and refused 41 inserts; 1,739 random runs.
5. **Look in both buckets, and the stash.** Looking only in the first bucket loses every item placed in its second (tests 2, 6, 7 and 11, 1,454 runs); ignoring the stash loses the one item it holds (test 11, 602 runs).
6. **Try the second bucket before kicking.** Kicking as soon as the first bucket is full still stores everything, but moves fingerprints it didn't need to. Only test 10 checked placement directly (a second item for a full 1-slot bucket must land in its other bucket with no kick); 1,243 random runs differed from the model.
7. **A kicked fingerprint moves to its own other bucket.** The evicted fingerprint belongs to some earlier item, whose pair is (i, alt(i, evicted)), not the new item's pair. Sending it to the new item's other bucket loses it: tests 2, 6 and 7, 1,137 runs.
8. **Delete removes one copy, from either bucket.** Removing every equal fingerprint in the bucket deletes other copies of the same item, or other items that share the fingerprint (tests 9 and 12, 1,303 runs); looking only in the first bucket can't delete an item stored in its second (tests 10 and 12, 1,304 runs).
9. **A failed insert keeps the last fingerprint in the stash and counts it.** Dropping it silently loses an earlier item and never marks the filter full (tests 11 and 12, 1,674 runs); not counting it leaves the count one short and lets it go negative later (tests 11 and 12, 1,674 runs).
10. **Delete only what you inserted.** This is a contract, not code: section 7 shows a delete of an item never inserted removing another item's fingerprint.
11. **f from the rate you need:** f = ⌈log2(2b / ε)⌉, 13 bits for ε = 0.001 with b = 4 (test 4). Larger buckets raise the load but also the number of fingerprints compared per lookup, so they need more bits for the same rate.
- **Harmless:** finding the free slot from the last slot down (it still takes the lowest free slot), the lookup written as a stream, and applying the mask before the XOR instead of after (the same bits for a power-of-two m). Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the filter, the 12 tests, the mutants, the model check and the experiments, in one file.
>
> **Picture:** the cloakroom's whole rulebook, with its audit attached.

```java
import java.util.*;
import java.util.function.*;

public class CuckooLab {                                                        // cuckoo filter: fingerprints in two buckets, kicks, a one-slot stash, deletes: 12 tests, mutants, a 2,000-seed model check
    static long fnv(String s) { long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return h; }   // FNV-1a, 64 bits
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }       // SplitMix64 finaliser
    static class Filter {
        final int m, b, f, maxKicks; final long seed; final int[] slot; final Random rnd; int count, victimFp, victimAt; long kicks;   // slot value 0 = empty; victimFp 0 = no stash
        Filter(int m, int b, int f, int maxKicks, long seed) {
            if (m < 1 || Integer.bitCount(m) != 1) throw new IllegalArgumentException("buckets must be a power of two");
            if (b < 1 || f < 1 || f > 31 || maxKicks < 0) throw new IllegalArgumentException("bad shape");
            this.m = m; this.b = b; this.f = f; this.maxKicks = maxKicks; this.seed = seed; slot = new int[m * b]; rnd = new Random(seed);
        }
        static int bucketsFor(long n, int b) { long need = (long) Math.ceil(n / (b * 0.95)); long m = 1; while (m < need) m <<= 1; return (int) m; }   // load at most 95%, rounded up to a power of two
        static int fingerprintBitsFor(double eps, int b) { return (int) Math.ceil(Math.log(2.0 * b / eps) / Math.log(2)); }                       // false positives at most 2b / 2^f
        long hash(String s) { return mix(fnv(s) ^ seed); }
        int index(long h) { return (int) (h & (m - 1)); }                          // low bits pick the first bucket
        int fp(long h) { int x = (int) ((h >>> 32) & ((1L << f) - 1)); return x == 0 ? 1 : x; }   // high bits make the fingerprint; 0 is reserved for empty
        int alt(int i, int fp) { return (i ^ (int) mix(fp)) & (m - 1); }           // XOR with a hash of the fingerprint: alt(alt(i)) == i, needing only i and fp
        boolean put(int i, int x) { for (int j = 0; j < b; j++) if (slot[i * b + j] == 0) { slot[i * b + j] = x; return true; } return false; }
        boolean has(int i, int x) { for (int j = 0; j < b; j++) if (slot[i * b + j] == x) return true; return false; }
        boolean take(int i, int x) { for (int j = 0; j < b; j++) if (slot[i * b + j] == x) { slot[i * b + j] = 0; return true; } return false; }
        boolean insert(String s) {
            if (victimFp != 0) return false;                                       // full: the stash is taken
            long h = hash(s); int i1 = index(h), x = fp(h), i2 = alt(i1, x);
            if (put(i1, x) || second(i2, x)) { count++; return true; }
            int i = rnd.nextBoolean() ? i1 : i2;
            for (int k = 0; k < maxKicks; k++) {
                int j = rnd.nextInt(b), old = slot[i * b + j]; slot[i * b + j] = x; x = old; kicks++;
                i = next(i, x);
                if (put(i, x)) { count++; return true; }
            }
            stash(i, x); return true;                                              // nothing is lost: the last one out waits in the stash
        }
        boolean second(int i2, int x) { return put(i2, x); }
        int next(int i, int x) { return alt(i, x); }                               // the kicked fingerprint moves to ITS other bucket
        void stash(int i, int x) { victimFp = x; victimAt = i; count++; }
        boolean contains(String s) { long h = hash(s); int i1 = index(h), x = fp(h), i2 = alt(i1, x); return has(i1, x) || has(i2, x) || inStash(i1, i2, x); }
        boolean inStash(int i1, int i2, int x) { return victimFp == x && (victimAt == i1 || victimAt == i2); }
        boolean delete(String s) {                                                 // safe only for items that were inserted
            long h = hash(s); int i1 = index(h), x = fp(h), i2 = alt(i1, x);
            if (take(i1, x) || take(i2, x)) { count--; if (victimFp != 0) replace(); return true; }
            if (inStash(i1, i2, x)) { victimFp = 0; count--; return true; }
            return false;
        }
        void replace() { int v = victimFp, at = victimAt; victimFp = 0; if (!put(at, v) && !put(alt(at, v), v)) { victimFp = v; victimAt = at; } }   // a freed slot may take the stash back
        double load() { return (double) count / (m * b); }
    }

    static class Kit { Filter make(int m, int b, int f, int k, long seed) { return new Filter(m, b, f, k, seed); } int buckets(long n, int b) { return Filter.bucketsFor(n, b); } }
    static final Kit REAL = new Kit();
    static final Map<String, Kit> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    interface Mk { Filter mk(int m, int b, int f, int k, long seed); }
    static Kit kit(Mk g) { return new Kit() { Filter make(int m, int b, int f, int k, long seed) { return g.mk(m, b, f, k, seed); } }; }
    static {
        MUTANTS.put("other bucket (i + hash(fp)) mod m, not XOR", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { int alt(int i, int x) { return (int) Long.remainderUnsigned(i + mix(x), m); } }));
        MUTANTS.put("fingerprint 0 allowed (0 also means empty)", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { int fp(long h) { return (int) ((h >>> 32) & ((1L << f) - 1)); } }));
        MUTANTS.put("fingerprint from the index bits", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { int fp(long h) { int x = (int) (h & ((1L << f) - 1)); return x == 0 ? 1 : x; } }));
        MUTANTS.put("contains looks in the first bucket only", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean contains(String q) { long h = hash(q); int i1 = index(h), x = fp(h); return has(i1, x) || inStash(i1, alt(i1, x), x); } }));
        MUTANTS.put("insert kicks before trying the second bucket", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean second(int i2, int x) { return false; } }));
        MUTANTS.put("delete removes every copy in the bucket", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean take(int i, int x) { boolean any = false; for (int j = 0; j < b; j++) if (slot[i * b + j] == x) { slot[i * b + j] = 0; any = true; } return any; } }));
        MUTANTS.put("delete looks in the first bucket only", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean delete(String q) { long h = hash(q); int i1 = index(h), x = fp(h), i2 = alt(i1, x);
            if (take(i1, x)) { count--; if (victimFp != 0) replace(); return true; } if (inStash(i1, i2, x)) { victimFp = 0; count--; return true; } return false; } }));
        MUTANTS.put("a kicked fingerprint goes to the new item's other bucket", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { int i1, i2; boolean insert(String q) { long h = hash(q); i1 = index(h); i2 = alt(i1, fp(h)); return super.insert(q); }
            int next(int i, int x) { return i == i1 ? i2 : i1; } }));
        MUTANTS.put("the last kicked fingerprint is dropped (no stash)", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { void stash(int i, int x) { count++; } }));
        MUTANTS.put("contains ignores the stash", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean contains(String q) { long h = hash(q); int i1 = index(h), x = fp(h); return has(i1, x) || has(alt(i1, x), x); } }));
        MUTANTS.put("an insert that ends in the stash is not counted", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { void stash(int i, int x) { victimFp = x; victimAt = i; } }));
        MUTANTS.put("buckets not rounded up to a power of two", new Kit() { int buckets(long n, int b) { return (int) Math.ceil(n / (b * 0.95)); } });
        HARMLESS.put("free slot found from the last slot down", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean put(int i, int x) { for (int j = b - 1; j >= 0; j--) if (slot[i * b + j] == 0) { for (int q = 0; q < j; q++) if (slot[i * b + q] == 0) { slot[i * b + q] = x; return true; } slot[i * b + j] = x; return true; } return false; } }));
        HARMLESS.put("lookup with a stream over the bucket", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { boolean has(int i, int x) { return java.util.stream.IntStream.range(0, b).anyMatch(j -> slot[i * b + j] == x); } }));
        HARMLESS.put("mask applied before the XOR", kit((m, b, f, k, s) -> new Filter(m, b, f, k, s) { int alt(int i, int x) { return i ^ ((int) mix(x) & (m - 1)); } }));
    }

    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String got) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : "  got: " + got)); }
    static void test(String name, Supplier<String> body) { String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName(); } expect(name, got == null, got); }
    static String missing(Filter c, List<String> xs) { for (String x : xs) if (!c.contains(x)) return "lost " + x; return null; }
    static List<String> names(String p, int n) { List<String> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add(p + i); return l; }
    static void suite(Kit kit) {
        test("1 an empty filter holds nothing", () -> { Filter c = kit.make(64, 4, 12, 500, 1); return !c.contains("x") && !c.contains("") && c.count == 0 && !c.delete("x") ? null : "not empty"; });
        test("2 1,000 inserts at 49% load are all found", () -> { Filter c = kit.make(512, 4, 12, 500, 1); List<String> xs = names("a", 1_000); for (String x : xs) if (!c.insert(x)) return "refused " + x; String r = missing(c, xs); return r != null ? r : c.count == 1_000 ? null : "count " + c.count; });
        test("3 buckets for 1,000,000 and 900,000 items, 4 slots, 95% load: 524,288 and 262,144", () -> { int a = kit.buckets(1_000_000, 4), b = kit.buckets(900_000, 4); return a == 524_288 && b == 262_144 ? null : a + ", " + b; });
        test("4 fingerprint bits for eps 0.001 with 4 slots: 13", () -> { int f = Filter.fingerprintBitsFor(0.001, 4); return f == 13 ? null : "" + f; });
        test("5 the other bucket of the other bucket is the first one (64 buckets, every fingerprint of 8 bits)", () -> { Filter c = kit.make(64, 4, 8, 500, 1); for (int i = 0; i < 64; i++) for (int x = 1; x < 256; x++) { int j = c.alt(i, x); if (j < 0 || j >= 64 || c.alt(j, x) != i) return "bucket " + i + " fp " + x + " -> " + j; } return null; });
        test("6 a fill to 95% (4 slots, 16 bits) loses nothing after kicks", () -> { Filter c = kit.make(4_096, 4, 16, 500, 3); List<String> xs = names("k", 15_564); for (String x : xs) c.insert(x);
            String r = missing(c, xs); return r != null ? r : c.kicks > 0 && c.count == 15_564 ? null : "kicks " + c.kicks + ", count " + c.count; });
        test("7 with 4-bit fingerprints every inserted item is found", () -> { Filter c = kit.make(256, 4, 4, 500, 2); List<String> xs = names("s", 500); for (String x : xs) c.insert(x); return missing(c, xs); });
        test("8 false positives at 95% load with 8 bits and 4 slots stay under 2b / 2^f = 3.125%", () -> { Filter c = kit.make(4_096, 4, 8, 500, 4); for (String x : names("k", 15_564)) c.insert(x);
            int fp = 0; for (int i = 0; i < 100_000; i++) if (c.contains("q" + i)) fp++; return fp < 3_125 ? null : fp + " of 100,000"; });
        test("9 an item inserted twice survives one delete and goes with the second", () -> { Filter c = kit.make(64, 4, 12, 500, 1); c.insert("x"); c.insert("x"); boolean a = c.delete("x"), in = c.contains("x"), b = c.delete("x"), gone = !c.contains("x");
            return a && in && b && gone && c.count == 0 && !c.delete("x") ? null : a + " " + in + " " + b + " " + gone + " count " + c.count; });
        test("10 with 1 slot, a second item for the same bucket goes to its other bucket without a kick, and deletes from there", () -> { Filter c = kit.make(1_024, 1, 12, 500, 1);
            long hx = c.hash("x"); String y = null; for (int i = 0; y == null; i++) { long h = c.hash("y" + i); if (c.index(h) == c.index(hx) && c.alt(c.index(h), c.fp(h)) != c.index(h)) y = "y" + i; }
            c.insert("x"); c.insert(y); long hy = c.hash(y); boolean placed = c.slot[c.alt(c.index(hy), c.fp(hy))] == c.fp(hy) && c.kicks == 0, d = c.delete(y);
            return placed && d && c.contains("x") && !c.contains(y) && c.count == 1 ? null : y + ": placed " + placed + ", deleted " + d + ", x " + c.contains("x") + ", count " + c.count; });
        test("11 a full filter (2 buckets of 2) takes a fifth item into the stash, refuses the sixth, keeps all five", () -> { Filter c = kit.make(2, 2, 12, 20, 5); List<String> in = new ArrayList<>(); boolean refused = false;
            for (int i = 0; i < 6; i++) { boolean ok = c.insert("f" + i); if (ok) in.add("f" + i); else refused = i == 5; }
            String r = missing(c, in); return r != null ? r : in.size() == 5 && refused && c.count == 5 && c.victimFp != 0 ? null : in + " count " + c.count; });
        test("12 the same item fits 2b + 1 times (two buckets and the stash), then is refused", () -> { Filter c = kit.make(1_024, 2, 12, 50, 6); int ok = 0; for (int i = 0; i < 6; i++) if (c.insert("dup")) ok++;
            int del = 0; while (c.delete("dup")) del++; return ok == 5 && del == 5 && c.count == 0 ? null : ok + " accepted, " + del + " deleted, count " + c.count; });
    }
    static int failsOf(Kit kit) { int ps = passed, fl = failed; passed = failed = 0; boolean q = quiet; quiet = true; suite(kit); int f = failed; passed = ps; failed = fl; quiet = q; return f; }

    // the model: the same algorithm written again from the description, with its own hash, fingerprint and other-bucket functions
    static final class Model {
        final int m, b, f, maxKicks; final long seed; final int[][] bk; final Random rnd; int count, vFp, vAt; final List<Boolean> answers = new ArrayList<>();
        Model(int m, int b, int f, int k, long seed) { this.m = m; this.b = b; this.f = f; maxKicks = k; this.seed = seed; bk = new int[m][b]; rnd = new Random(seed); }
        long h(String s) { long z = 0xcbf29ce484222325L; for (char ch : s.toCharArray()) { z ^= ch; z *= 0x100000001b3L; } return mix(z ^ seed); }
        int[] where(String s) { long z = h(s); int i = (int) Long.remainderUnsigned(z, m), x = (int) ((z >>> 32) % (1L << f)); if (x == 0) x = 1; return new int[] { i, other(i, x), x }; }
        int other(int i, int x) { return (int) Long.remainderUnsigned(i ^ mix(x), m); }
        boolean free(int i, int x) { int j = firstZero(bk[i]); if (j < 0) return false; bk[i][j] = x; return true; }
        static int firstZero(int[] a) { for (int j = 0; j < a.length; j++) if (a[j] == 0) return j; return -1; }
        boolean ins(String s) {
            if (vFp != 0) return false; int[] w = where(s); int x = w[2];
            if (free(w[0], x) || free(w[1], x)) { count++; return true; }
            int i = rnd.nextBoolean() ? w[0] : w[1];
            for (int k = 0; k < maxKicks; k++) { int j = rnd.nextInt(b); int t = bk[i][j]; bk[i][j] = x; x = t; i = other(i, x); if (free(i, x)) { count++; return true; } }
            vFp = x; vAt = i; count++; return true;
        }
        boolean del(String s) {
            int[] w = where(s);
            for (int q = 0; q < 2; q++) for (int j = 0; j < b; j++) if (bk[w[q]][j] == w[2]) { bk[w[q]][j] = 0; count--;
                if (vFp != 0) { int v = vFp; vFp = 0; if (!free(vAt, v) && !free(other(vAt, v), v)) vFp = v; } return true; }
            if (vFp == w[2] && (vAt == w[0] || vAt == w[1])) { vFp = 0; count--; return true; }
            return false;
        }
        boolean has(String s) { int[] w = where(s); for (int q = 0; q < 2; q++) for (int y : bk[w[q]]) if (y == w[2]) return true; return vFp == w[2] && (vAt == w[0] || vAt == w[1]); }
    }
    static String randomRun(Kit kit, long seed, int[] st) {                     // null if every check held, else what broke
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        try {
            int m = 1 << r.nextInt(7), b = 1 + r.nextInt(4), f = 1 + r.nextInt(10), k = r.nextInt(31), U = 1 + r.nextInt(r.nextBoolean() ? 30 : 500); long sd = r.nextInt(1_000);
            Filter c = kit.make(m, b, f, k, sd); Model md = new Model(m, b, f, k, sd); List<String> held = new ArrayList<>();
            for (int op = 0, n = 1 + r.nextInt(400); op < n; op++) {
                int kind = r.nextInt(20);
                if (kind < 11) { String s = "u" + r.nextInt(U); boolean a = c.insert(s), w = md.ins(s); if (a != w) return "op " + op + ": insert " + s + " said " + a + ", model " + w; if (a) held.add(s); }
                else if (kind < 16) { if (held.isEmpty()) continue; String s = held.remove(r.nextInt(held.size())); boolean a = c.delete(s), w = md.del(s); if (!a || !w) return "op " + op + ": delete of held " + s + " said " + a + ", model " + w; }
                else { String s = "u" + r.nextInt(U); boolean a = c.contains(s), w = md.has(s); if (a != w) return "op " + op + ": contains " + s + " said " + a + ", model " + w; if (held.contains(s) && !a) return "op " + op + ": false negative " + s; if (st != null && !held.contains(s)) { st[0]++; if (a) st[1]++; } }
                if (c.count != held.size() || md.count != held.size()) return "op " + op + ": count " + c.count + ", model " + md.count + ", held " + held.size();
            }
            for (int i = 0; i < m; i++) for (int j = 0; j < b; j++) if (c.slot[i * b + j] != md.bk[i][j]) return "bucket " + i + " differs from the model";
            if (c.victimFp != md.vFp || (c.victimFp != 0 && c.victimAt != md.vAt)) return "stash differs from the model";
            for (String s : held) if (!c.contains(s)) return "false negative at the end: " + s;
            if (st != null && c.victimFp != 0) st[2]++;
            return null;
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }

    static int fillToFailure(Filter c, String p) { for (int i = 0; ; i++) { c.insert(p + i); if (c.victimFp != 0) return i + 1; } }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (var mu : MUTANTS.entrySet()) {
            int fails = failsOf(mu.getValue()); if (fails > 0) killed++;
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            System.out.printf("  %-56s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        int[] st = new int[3]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.printf("random runs (1-64 buckets, 1-4 slots, 1-10-bit fingerprints, 0-30 kicks, 1-400 inserts, deletes and lookups): real design fails %d of 2,000%n", realBad);
        System.out.printf("  lookups of items not held: %,d, false positives %,d (%.1f%%); runs that ended with the stash taken: %,d%n", st[0], st[1], 100.0 * st[1] / st[0], st[2]);
        System.out.println("variants that look like bugs but never broke a random run (tests they fail are shown):");
        for (var mu : HARMLESS.entrySet()) { int fails = failsOf(mu.getValue()); int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-56s %d failing tests, fails %d of 2,000%n", mu.getKey(), fails, bad); }

        System.out.println("load when the first insert needs the stash (65,536 slots in 65,536 / b buckets, 16-bit fingerprints, 500 kicks), three filter seeds:");
        for (int b : new int[] { 1, 2, 4, 8 }) { StringBuilder sb = new StringBuilder(); for (long sd = 1; sd <= 3; sd++) { Filter c = new Filter(65_536 / b, b, 16, 500, sd); int n = fillToFailure(c, "e"); sb.append(String.format(" %5.1f%%", 100.0 * n / (c.m * b))); }
            System.out.printf("  %d slot%s per bucket:%s%n", b, b > 1 ? "s" : " ", sb); }
        System.out.println("false positives at 95% load (65,536 buckets of 4 = 262,144 slots, 249,037 items), 1,000,000 lookups of absent items:");
        for (int f : new int[] { 8, 12, 16 }) { Filter c = new Filter(65_536, 4, f, 500, 7); for (int i = 0; i < 249_037; i++) c.insert("k" + i);
            int fp = 0; for (int i = 0; i < 1_000_000; i++) if (c.contains("q" + i)) fp++; double eps = fp / 1e6, bound = 8.0 / (1 << f), bits = (double) f * c.m * 4 / c.count;
            System.out.printf("  f %2d: %,6d false positives (%.4f%%), bound 2b/2^f %.4f%%; %.2f bits per item; a Bloom filter at the same rate needs %.2f; stash %s%n", f, fp, 100 * eps, 100 * bound, bits, 1.44 * Math.log(1 / eps) / Math.log(2), c.victimFp != 0 ? "taken" : "empty"); }
        System.out.println("kicks per insert by load band (65,536 buckets of 4, 16-bit fingerprints, filled to 95%):");
        { Filter c = new Filter(65_536, 4, 16, 500, 8); double[] edges = { 0.5, 0.8, 0.9, 0.95 }; long prevK = 0; int prevN = 0, e = 0; StringBuilder sb = new StringBuilder();
          for (int i = 0; e < edges.length; i++) { c.insert("k" + i); if (c.count >= edges[e] * c.m * 4) { sb.append(String.format("  up to %2.0f%%: %.3f", 100 * edges[e], (double) (c.kicks - prevK) / (c.count - prevN))); prevK = c.kicks; prevN = c.count; e++; } }
          System.out.println(sb); }
        System.out.println("deleting an item that was never inserted (1,024 buckets of 4, 8-bit fingerprints):");
        { Filter c = new Filter(1_024, 4, 8, 500, 9); Map<Long, String> seen = new HashMap<>(); String x = null, y = null;
          for (int i = 0; x == null; i++) { String s = "d" + i; long h = c.hash(s); int i1 = c.index(h), fp = c.fp(h), lo = Math.min(i1, c.alt(i1, fp)); long key = (long) lo << 32 | fp; String o = seen.putIfAbsent(key, s); if (o != null) { x = o; y = s; } }
          c.insert(x); boolean d = c.delete(y); System.out.printf("  %s and %s share a fingerprint and a bucket pair; insert %s, delete %s -> %s; contains(%s) -> %s%n", x, y, x, y, d, x, c.contains(x)); }
        System.out.println("other bucket without hashing the fingerprint (i XOR fp), 8-bit fingerprints, 16,384 buckets of 4:");
        for (boolean hashed : new boolean[] { true, false }) { StringBuilder sb = new StringBuilder(); for (long sd = 1; sd <= 3; sd++) {
            Filter c = hashed ? new Filter(16_384, 4, 8, 500, sd) : new Filter(16_384, 4, 8, 500, sd) { int alt(int i, int x) { return (i ^ x) & (m - 1); } };
            int n = fillToFailure(c, "e"); sb.append(String.format(" %5.1f%%", 100.0 * n / (c.m * 4))); }
          System.out.printf("  %-24s load at the first stash:%s%n", hashed ? "i XOR hash(fp) (real):" : "i XOR fp:", sb); }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1 an empty filter holds nothing
  PASS 2 1,000 inserts at 49% load are all found
  PASS 3 buckets for 1,000,000 and 900,000 items, 4 slots, 95% load: 524,288 and 262,144
  PASS 4 fingerprint bits for eps 0.001 with 4 slots: 13
  PASS 5 the other bucket of the other bucket is the first one (64 buckets, every fingerprint of 8 bits)
  PASS 6 a fill to 95% (4 slots, 16 bits) loses nothing after kicks
  PASS 7 with 4-bit fingerprints every inserted item is found
  PASS 8 false positives at 95% load with 8 bits and 4 slots stay under 2b / 2^f = 3.125%
  PASS 9 an item inserted twice survives one delete and goes with the second
  PASS 10 with 1 slot, a second item for the same bucket goes to its other bucket without a kick, and deletes from there
  PASS 11 a full filter (2 buckets of 2) takes a fifth item into the stash, refuses the sixth, keeps all five
  PASS 12 the same item fits 2b + 1 times (two buckets and the stash), then is refused
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  other bucket (i + hash(fp)) mod m, not XOR               killed by 4 tests | random runs: fails 1,316 of 2,000; first: seed 3: op 5: insert u0 said true, model false
  fingerprint 0 allowed (0 also means empty)               killed by 2 tests | random runs: fails   940 of 2,000; first: seed 2: op 10: contains u292 said true, model false
  fingerprint from the index bits                          killed by 2 tests | random runs: fails 1,739 of 2,000; first: seed 1: op 109: contains u3 said false, model true
  contains looks in the first bucket only                  killed by 4 tests | random runs: fails 1,454 of 2,000; first: seed 2: op 51: contains u36 said false, model true
  insert kicks before trying the second bucket             killed by 1 test  | random runs: fails 1,243 of 2,000; first: seed 2: op 36: insert u172 said false, model true
  delete removes every copy in the bucket                  killed by 2 tests | random runs: fails 1,303 of 2,000; first: seed 2: op 21: insert u382 said true, model false
  delete looks in the first bucket only                    killed by 2 tests | random runs: fails 1,304 of 2,000; first: seed 2: op 177: delete of held u413 said false, model true
  a kicked fingerprint goes to the new item's other bucket killed by 3 tests | random runs: fails 1,137 of 2,000; first: seed 2: op 146: insert u404 said false, model true
  the last kicked fingerprint is dropped (no stash)        killed by 2 tests | random runs: fails 1,674 of 2,000; first: seed 1: op 7: insert u2 said true, model false
  contains ignores the stash                               killed by 1 test  | random runs: fails   602 of 2,000; first: seed 1: op 109: contains u3 said false, model true
  an insert that ends in the stash is not counted          killed by 2 tests | random runs: fails 1,674 of 2,000; first: seed 1: op 5: count 1, model 2, held 2
  buckets not rounded up to a power of two                 killed by 1 test  | random runs: fails     0 of 2,000; first: -
  12/12 mutants killed
random runs (1-64 buckets, 1-4 slots, 1-10-bit fingerprints, 0-30 kicks, 1-400 inserts, deletes and lookups): real design fails 0 of 2,000
  lookups of items not held: 54,225, false positives 9,758 (18.0%); runs that ended with the stash taken: 902
variants that look like bugs but never broke a random run (tests they fail are shown):
  free slot found from the last slot down                  0 failing tests, fails 0 of 2,000
  lookup with a stream over the bucket                     0 failing tests, fails 0 of 2,000
  mask applied before the XOR                              0 failing tests, fails 0 of 2,000
load when the first insert needs the stash (65,536 slots in 65,536 / b buckets, 16-bit fingerprints, 500 kicks), three filter seeds:
  1 slot  per bucket:  51.9%  50.3%  51.6%
  2 slots per bucket:  87.6%  88.0%  87.6%
  4 slots per bucket:  96.6%  96.5%  96.7%
  8 slots per bucket:  99.3%  98.9%  99.2%
false positives at 95% load (65,536 buckets of 4 = 262,144 slots, 249,037 items), 1,000,000 lookups of absent items:
  f  8: 29,592 false positives (2.9592%), bound 2b/2^f 3.1250%; 8.42 bits per item; a Bloom filter at the same rate needs 7.31; stash empty
  f 12:  1,808 false positives (0.1808%), bound 2b/2^f 0.1953%; 12.63 bits per item; a Bloom filter at the same rate needs 13.12; stash empty
  f 16:    127 false positives (0.0127%), bound 2b/2^f 0.0122%; 16.84 bits per item; a Bloom filter at the same rate needs 18.64; stash empty
kicks per insert by load band (65,536 buckets of 4, 16-bit fingerprints, filled to 95%):
  up to 50%: 0.005  up to 80%: 0.281  up to 90%: 2.323  up to 95%: 11.396
deleting an item that was never inserted (1,024 buckets of 4, 8-bit fingerprints):
  d18 and d277 share a fingerprint and a bucket pair; insert d18, delete d277 -> true; contains(d18) -> false
other bucket without hashing the fingerprint (i XOR fp), 8-bit fingerprints, 16,384 buckets of 4:
  i XOR hash(fp) (real):   load at the first stash:  96.7%  96.4%  96.6%
  i XOR fp:                load at the first stash:  93.1%  87.5%  90.5%
```

- **The real design:** 12 of 12 tests passed and 0 of 2,000 random runs failed, so every answer, every bucket and the stash matched the separately written model, and no held item was ever reported absent. Those runs were crowded on purpose: of 54,225 lookups of items not held, 9,758 (18.0%) were false positives, because fingerprints were 1 to 10 bits; 902 runs ended with the stash taken.
- **Load by bucket size** (65,536 slots, 16-bit fingerprints, 500 kicks, three seeds): 50.3% to 51.9% with 1 slot per bucket, 87.6% to 88.0% with 2, 96.5% to 96.7% with 4, and 98.9% to 99.3% with 8. As I know it the paper reports about 50%, 84%, 95% and 98%. My 2-slot figure is higher; I did not find out why (the kick limit and the hash are two things I did not vary).
- **False positives at 95% load** (249,037 items in 262,144 slots, 1,000,000 lookups of absent items):
  - **f = 8:** 29,592 (2.96%) against 2b / 2^f = 3.13%; 8.42 bits per item, where a Bloom filter at the same rate needs 7.31.
  - **f = 12:** 1,808 (0.18%) against 0.20%; 12.63 bits per item against 13.12.
  - **f = 16:** 127 (0.0127%) against 0.0122%. That is above the "bound", which is an approximation of the expected rate, not a guarantee; α × 2b / 2^f = 0.0116% would predict about 116, and 127 is within one standard deviation (about 11) of it. 16.84 bits per item against 18.64.
  - **So:** the cuckoo filter used fewer bits than a Bloom filter at 0.18% and below, and more at 3%, as I know the paper says (it puts the crossover near 3%). Bits per item here are f / α, as if the slots were packed; the semi-sorting trick would save one more.
- **Kicks per insert** while filling 4-slot buckets to 95%: 0.005 up to 50% load, 0.281 from 50% to 80%, 2.323 from 80% to 90%, and 11.396 from 90% to 95%. Inserts get expensive near full; the cost is in the last few percent.
- **Deleting what was never inserted:** d18 and d277 share a fingerprint and a bucket pair. After inserting only d18, `delete("d277")` returned true and removed d18's fingerprint, so `contains("d18")` became false: a false negative, which a filter must never give. That is why deletes need a guarantee that the item was inserted (for example, the filter guards a store that knows).
- **Why hash the fingerprint:** with 8-bit fingerprints, i XOR fp only reaches 256 nearby buckets, so items crowd in neighbourhoods: the first stash came at 87.5% to 93.1% load, against 96.4% to 96.7% with i XOR hash(fp).

## 8. How the built-in pieces work inside
> **In one line:** a few JDK methods do the work.
>
> **Picture:** the attendant's tools.

- **`h & (m - 1)`:** the low bits of h; equal to `Long.remainderUnsigned(h, m)` when m is a power of two (the model uses the latter, so the two agree only because m is one).
- **`Integer.bitCount(m) != 1`:** the constructor's check that m is a power of two.
- **`java.util.Random(seed)`:** the kicks' random choices; seeded, so a filter's layout is reproducible, which is what lets the model replay it exactly.
- **`(h >>> 32) & ((1L << f) - 1)`:** the fingerprint from the high half; `>>>` shifts in zeros, and `1L <<` keeps the mask right for f up to 31.
- **`HashSet<String>`** (in the timed program): a `HashMap` underneath: a table of node objects, each holding a key reference, a value reference, a hash and a next pointer, which is why it takes many times the memory of a filter even when the strings are shared.

## 9. Dry run of three tests
> **In one line:** follow the numbers by hand.
>
> **Picture:** the attendant showing the working on a whiteboard.

- **Test 3, buckets for 1,000,000 items:** 1,000,000 / (4 × 0.95) = 263,157.9, rounded up to 263,158, then to the next power of two, 524,288 (2^19), a load of 47.7%. For 900,000: 236,842.1 → 236,843 → 262,144 (2^18), 85.8%.
- **Test 4, f for ε = 0.001 and b = 4:** 2b / ε = 8,000; log2(8,000) = 12.97, rounded up to 13 bits.
- **Test 12, the same item six times with 2-slot buckets:** its fingerprint fills both slots of i1 (inserts 1 and 2) and both of i2 (3 and 4). The fifth finds both full, kicks copies of the same fingerprint back and forth between i1 and i2 for 50 kicks, and ends with one copy in the stash: accepted, now full. The sixth is refused. Five deletes then remove the four table copies and the stash copy; the count goes back to 0.

## 10. Concurrency and time: the cost of a filter, timed
> **In one line:** a lookup reads two buckets; an insert near full kicks; memory is a few bits per item.
>
> **Picture:** the attendant's speed against a clerk who keeps the whole coat list.

```java
import java.util.*;

public class CuckooTimed {                                                     // cost of a cuckoo filter against a Bloom filter at a similar rate and a HashSet: times change on every run
    static final class Bloom {                                                 // k positions from two halves of one 64-bit hash (double hashing)
        final long[] bits; final long nbits; final int k;
        Bloom(long nbits, int k) { this.nbits = nbits; this.k = k; bits = new long[(int) ((nbits + 63) / 64)]; }
        void add(String s) { long h = CuckooLab.mix(CuckooLab.fnv(s)); long a = h >>> 32, b = h & 0xffffffffL; for (int i = 0; i < k; i++) { long p = Long.remainderUnsigned(a + i * b, nbits); bits[(int) (p >>> 6)] |= 1L << p; } }
        boolean has(String s) { long h = CuckooLab.mix(CuckooLab.fnv(s)); long a = h >>> 32, b = h & 0xffffffffL; for (int i = 0; i < k; i++) { long p = Long.remainderUnsigned(a + i * b, nbits); if ((bits[(int) (p >>> 6)] & (1L << p)) == 0) return false; } return true; }
    }
    static long used() { Runtime r = Runtime.getRuntime(); for (int i = 0; i < 3; i++) System.gc(); return r.totalMemory() - r.freeMemory(); }
    public static void main(String[] a) {
        int n = 1_000_000; String[] in = new String[n], out = new String[n]; for (int i = 0; i < n; i++) { in[i] = "k" + i; out[i] = "q" + i; }
        long sink = 0;
        for (int round = 0; round < 3; round++) {                              // rounds 0 and 1 warm up the JIT; round 2 is reported
            CuckooLab.Filter c = new CuckooLab.Filter(CuckooLab.Filter.bucketsFor(n, 4) / 2, 4, 12, 500, 1);   // 262,144 buckets of 4: 95.4% load
            long t0 = System.nanoTime(); for (String s : in) c.insert(s); long t1 = System.nanoTime();
            for (String s : in) if (c.contains(s)) sink++; long t2 = System.nanoTime();
            int fpc = 0; for (String s : out) if (c.contains(s)) fpc++; long t3 = System.nanoTime();
            Bloom bl = new Bloom(13L * n, 9); long t4 = System.nanoTime(); for (String s : in) bl.add(s); long t5 = System.nanoTime();
            int fpb = 0; for (String s : out) if (bl.has(s)) fpb++; long t6 = System.nanoTime();
            if (round < 2) { sink += fpc + fpb; continue; }
            long before = used(); Set<String> hs = new HashSet<>(); for (String s : in) hs.add(s); long after = used(); sink += hs.size();
            System.out.printf("cuckoo (262,144 buckets of 4, 12-bit fingerprints, load %.1f%%, %,d kicks, %.1f%% false positives): insert %.1f ns, lookup present %.1f ns, lookup absent %.1f ns%n", 100 * c.load(), c.kicks, fpc / 1e4, (t1 - t0) / (double) n, (t2 - t1) / (double) n, (t3 - t2) / (double) n);
            System.out.printf("bloom (13 bits per item, k 9, %.1f%% false positives): add %.1f ns, lookup absent %.1f ns%n", fpb / 1e4, (t5 - t4) / (double) n, (t6 - t5) / (double) n);
            System.out.printf("HashSet<String> of the same 1,000,000 keys: %.1f MB (cuckoo slots as int[] 4.2 MB, packed 12-bit 1.6 MB; bloom 1.6 MB)%n", (after - before) / 1e6);
        }
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
cuckoo (262,144 buckets of 4, 12-bit fingerprints, load 95.4%, 996,426 kicks, 0.2% false positives): insert 73.1 ns, lookup present 49.5 ns, lookup absent 35.7 ns
bloom (13 bits per item, k 9, 0.2% false positives): add 38.6 ns, lookup absent 39.1 ns
HashSet<String> of the same 1,000,000 keys: 41.5 MB (cuckoo slots as int[] 4.2 MB, packed 12-bit 1.6 MB; bloom 1.6 MB)
```

- **Over 7 runs**, with 1,000,000 items in 262,144 buckets of 4 (95.4% load, 996,426 kicks while filling, 12-bit fingerprints):
  - **Cuckoo:** an insert took 72.9–79.0 ns, a lookup of a present item 49.5–69.4 ns, and a lookup of an absent item 35.3–45.5 ns.
  - **Bloom filter** (13 bits per item, 9 positions, a similar rate of about 0.2%): an add took 38.0–49.2 ns and a lookup of an absent item 39.1–44.1 ns.
  - **So:** the cuckoo insert was slower than the Bloom add in every run. Filling to 95.4% made 996,426 kicks, about one per insert, but I did not separate their cost from the rest. Lookups of absent items were close to the Bloom filter's (35.3–45.5 against 39.1–44.1 ns). Lookups of present items were slower than of absent ones in every run; I did not measure why. As I know it, reading at most two buckets (two cache lines) per lookup is the cuckoo filter's main speed argument, and a timing on this box can't settle cache effects.
- **Memory:** a `HashSet<String>` of the same 1,000,000 keys took 41.5 MB beyond the strings themselves; the filter's slots are 4.2 MB as `int`s here and 1.6 MB packed at 12 bits, the same as the Bloom filter (13,000,000 bits).
- **For concurrency:** a lookup only reads, but an insert's chain of kicks moves several fingerprints, and a reader in the middle could miss a fingerprint that is in flight between buckets. Options: one lock (simple; inserts are short except near full); a lock per bucket pair taken in a fixed order for each move; or, as I know libcuckoo does for cuckoo hash tables, find the whole kick path first, then move the fingerprints from the end of the path backwards, so each one is copied to its new slot before its old slot is overwritten.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes for each common follow-up question.
>
> **Picture:** the cloakroom's next requests.

- **Growing:** a cuckoo filter can't be rehashed, because it doesn't keep the items. Add a second, larger filter when the first is full and check both (as I know it, Redis's `CF.RESERVE ... EXPANSION`), or rebuild from the source of truth.
- **Counting copies:** `count(s)` = the number of matching fingerprints in its two buckets and the stash; the limit of 2b copies (test 12) is why heavy duplicates need a counting structure instead.
- **Insert only if absent:** `CF.ADDNX`-style: `contains` first, which avoids filling both buckets with one item, but a false positive then blocks a real insert.
- **A smaller false-positive rate:** more fingerprint bits, or semi-sorting (as I know it) to save one bit per item with b = 4.
- **Deletes without trust:** if deletes of absent items are possible, keep a counting Bloom filter or a small exact set next to it, or delete only through the store that knows what was inserted.
- **Other filters:** as I know them, quotient filters (deletes and merges, cache-friendly) and XOR or binary-fuse filters (static sets, about 1.23 f bits per item, no inserts after building).

## 12. Common mistakes
> **In one line:** each of these appeared as a mutant today, or follows from the experiments.
>
> **Picture:** the cloakroom's list of lost coats.

1. **A non-XOR other bucket, or a table that isn't a power of two** (bucket 0 sent to 37 and not back).
2. **Fingerprint 0 allowed** (an item that is never found).
3. **Fingerprint and bucket from the same bits** (83,305 false positives in 100,000 lookups).
4. **Looking in one bucket, or not in the stash.**
5. **Kicking before trying the second bucket** (only a placement test caught it).
6. **Sending a kicked fingerprint to the new item's other bucket.**
7. **Deleting every copy, or only from the first bucket.**
8. **Losing the last kicked fingerprint, or not counting it.**
9. **Deleting items that were never inserted** (d18 disappeared when d277 was deleted).
10. **Expecting the 2b / 2^f figure to be a hard bound** (127 against a "bound" of 122 at f = 16).
11. **Inserting the same item many times** (only 2b + 1 copies fit).

## 13. Every-corner checklist
> **In one line:** tick each before you say "done".
>
> **Picture:** the auditor's form.

- [ ] m a power of two (test 3); i2 = (i1 XOR hash(fp)) & (m − 1); alt(alt(i)) = i (test 5).
- [ ] Fingerprint never 0 (test 7); fingerprint bits separate from bucket bits (test 8).
- [ ] Insert: i1, then i2, then kicks (test 10); a kicked fingerprint to its own other bucket (test 6).
- [ ] The stash keeps the last one, counts it, and makes the filter refuse (test 11).
- [ ] Contains: both buckets and the stash (tests 2 and 11).
- [ ] Delete: one copy, either bucket, then try to put the stash back (tests 9, 10 and 12).
- [ ] Deletes only of inserted items; duplicates limited to 2b + 1.
- [ ] f = ⌈log2(2b / ε)⌉ (test 4); load at most about 95% with b = 4.
- [ ] Concurrency: a lock, or kick paths moved from the end backwards.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the cloakroom's FAQ.

1. **Why compute the other bucket from the fingerprint?** During a kick the filter has only the fingerprint, not the item; i XOR hash(fp) lets it find the other bucket from where the fingerprint is now.
2. **Why hash the fingerprint before the XOR?** With i XOR fp, small fingerprints only reach nearby buckets; the filter filled at 87.5% to 93.1% instead of about 96.5% here.
3. **Why can't you delete an item you never inserted?** It can match another item's fingerprint in the same buckets and remove it, which creates a false negative (d18 and d277 here).
4. **What is the false-positive rate?** A lookup compares 2b fingerprints, each equal by chance with probability 1 / 2^f: about 2b / 2^f when full, α × 2b / 2^f in general; 0.18% with f = 12 and b = 4 here.
5. **Why 4 slots per bucket?** The load before failures rises from about 50% (b = 1) to about 96% (b = 4); bigger buckets fill further but compare more fingerprints, so they need more bits for the same rate.
6. **Cuckoo vs Bloom?** Cuckoo deletes, and at rates below about 3% it uses fewer bits (12.63 against 13.12 at 0.18%); Bloom inserts never fail, it is simpler, and at high rates it is smaller (7.31 against 8.42 at 3%).
7. **Cuckoo vs counting Bloom filter?** Both delete; a counting Bloom filter needs about 4 counter bits per position, so roughly 4 times a Bloom filter's memory, as I know it, while a cuckoo filter needs about f / α bits per item.
8. **What happens when it is full?** The last kicked fingerprint waits in the stash, the insert succeeds, and later inserts are refused until a delete makes room; then add a second filter or rebuild.

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the cloakroom's incident log.

1. **"Some inserted keys are reported absent after the filter got busy."** Kicks that send fingerprints to the wrong bucket, a non-XOR other bucket, or a dropped last fingerprint; check alt(alt(i)) = i and that the stash is kept.
2. **"Keys disappear after a cleanup job ran deletes."** The job deleted keys that were never inserted (or deleted twice); delete only through the source of truth.
3. **"Inserts started failing well below 95% load."** Buckets of 1 slot (about 50% here), an unhashed fingerprint in the XOR (from 87.5% with 8-bit fingerprints here), or many duplicates of one key.
4. **"The false-positive rate is ten times the design."** The fingerprint shares bits with the bucket index, or f is smaller than the calculation (f = ⌈log2(2b / ε)⌉).
5. **"Inserts got slow."** The load is near the limit (11.4 kicks per insert between 90% and 95% here); grow before 90%.
6. **"Readers sometimes miss a key during heavy inserts."** Unsynchronised kicks: a fingerprint was between buckets; lock, or move kick paths from the end.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the cloakroom tag and its two racks.

- fp = f bits of the hash, never 0; i1 = low bits; i2 = i1 XOR hash(fp), m a power of two.
- Insert: i1, i2, then kicks to each fingerprint's own other bucket; the stash holds the last one.
- Contains: two buckets and the stash. Delete: one copy, only of inserted items.
- False positives ≈ α × 2b / 2^f; f = ⌈log2(2b / ε)⌉; b = 4 reaches about 95% load.
- Beats Bloom below about 3% and when you need deletes; at most 2b + 1 copies of one item.
