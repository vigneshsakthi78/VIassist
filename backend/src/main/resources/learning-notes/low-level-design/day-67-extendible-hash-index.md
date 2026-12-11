# Day 67: Design an Extendible Hash Index: a Directory That Doubles, Buckets That Split One at a Time (a disk-friendly hash table: a directory of 2^globalDepth slots pointing at buckets that each carry a local depth; a full bucket splits by its own next hash bit, and the directory doubles only when that bucket is as deep as the directory; removes merge a bucket with its buddy and halve the directory when every pair matches; 12 tests, 12 planted bugs plus two harmless-looking variants, a model check on 2,000 random runs against a HashMap with the structural invariants after every operation; and, timed, 1,000,000 inserts, where no extendible put touched more than 64 entries and 16,384 directory slots while HashMap's last resize rehashed 786,432 entries)

**Goal:**
- Design the index behind many key-value stores and database hash indexes: **extendible hashing**. It grows one bucket at a time, so it never needs a stop-the-world rehash like an in-memory hash table's resize.
- Know what interviewers probe: what the **global depth** and the **local depth** are, why a split uses the bucket's **own** depth bit, when the directory **doubles** and when it doesn't, why every slot of a split bucket must be repointed, what happens when many keys share a hash (overflow), how **merging buddies** and **halving the directory** undo growth, and why `hash & (size − 1)` beats `hash % size`.
- Ready for: "Design a hash index for a storage engine", "How does a hash table grow without a full rehash?", "Implement extendible hashing", "Why did lookups miss keys after a split?", "Why is our directory huge although the table is small?", "Extendible or linear hashing?".

**Run:** `java HashLab.java` on JDK 21 (about 9 s; most of it is the 2,000-run model checks of the 12 mutants, the real design and the two harmless variants). The timed part: `javac HashLab.java HashTimed.java && java HashTimed` (about 12 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about databases and storage engines is as I know them; none of them ran today.
- `HashLab` printed the same output on 6 runs (md5 `b8931735`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 12 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:** each random run picks a bucket capacity of 1 to 4, a key range of 5 to 64 keys (a third of them negative) and one of two hash functions: a mixing hash, or a clustered one (`(k % 7) | ((k / 7) << 9)`, only 7 values in the low 9 bits) that forces deep splits and overflow at the maximum depth of 12. Then 300 steps: a put (50%), a remove (30%) or a get (20%), compared with a `HashMap`. After every step it checks the invariants: the directory has 2^globalDepth slots; each bucket of local depth d has exactly 2^(globalDepth − d) slots, all sharing the same low d bits; every key sits in the bucket its slot points at; no bucket is over capacity unless it is at the maximum depth; every key of the `HashMap` is found with its value. After every remove it also checks **compactness**: no two buddies that fit in one bucket are left unmerged, and the directory can't be halved.
- `HashTimed` inserts the same 1,000,000 random keys into a `HashMap` and into the index (buckets of 64, maximum depth 30), timing every single put; its times are ranges over 7 runs (6 before the build plus the one pasted). Every run checks that both hold all keys and that the index's invariants hold.
- **What I simplified, on purpose:** the buckets are `TreeMap`s in memory, not disk pages; one thread; no write-ahead log; overflow at the maximum depth is just a bucket allowed to grow (a real engine chains overflow pages).
- **Things I changed after a run:**
  - My first run hung. The invariant check compared every slot with every other (quadratic), and some mutants never stopped splitting. I killed my own process, rewrote the check as one pass over the directory, and added a guard: `put` and the merge loop throw after 64 rounds, which the model check reports as "threw".
  - Three mutants on the remove path (merging and repointing) survived my first 12 tests, so I rewrote tests 9 and 11. Test 9 now removes key 3 from a bucket of depth 2 that has 4 slots in a directory of depth 4, so the merge must repoint all of them; test 11 removes the only key of a bucket of depth 1 whose buddy has been split to depth 2.
  - **Two pairs of mutants have the same counts, and I checked why.** "Split repoints one slot" and "split by the global bit" fail on exactly the same 1,725 seeds: both are wrong only when a split bucket has 4 or more slots (one has two slots, and the correct one-slot repoint and the global bit are then right). In 205 of those seeds their first failure differs. "Merge repoints two slots" and "buddy by the global bit" fail on exactly the same 1,766 seeds, by my reading of the code both being wrong only when the bucket that merges is shallower than the directory (it then has 2 or more slots); their first failure differs in all 1,766. Each pair is two different bugs with one trigger, so I count them as separate mutants and say so here.
  - `HashTimed` first used the maximum depth of 12 from the lab. With 1,000,000 keys, 4,096 buckets of 64 can't hold them, so buckets overflowed and the timing measured overflow, not splitting. The maximum depth is now a constructor argument (30 in the timed run; it reached 15).
  - At first the timed loop boxed each `long` key inside the timed put. HashMap's 5 slowest puts were then resize points in only 2 to 4 of them per run, and GC ran during its inserts. The keys are now boxed once before timing, and the numbers below are from that version. Garbage collection still runs during the index's inserts, and section 10 says what that does to its worst case.

---

## 1. Words you need today
> **In one line:** the vocabulary of a hash table that grows one bucket at a time.
>
> **Picture:** a filing cabinet with an index card per drawer label; when a drawer overflows, you split only that drawer and, if you run out of labels, you double the index cards, not the drawers.

- **Bucket:** a fixed-capacity container of entries (on disk, one page).
- **Directory:** an array of 2^globalDepth slots, each pointing at a bucket; several slots may point at the same bucket.
- **Global depth:** how many low hash bits the directory uses to pick a slot: `slot = hash & (2^globalDepth − 1)`.
- **Local depth** (of a bucket): how many low hash bits all its keys are known to share. A bucket of local depth d is pointed at by 2^(globalDepth − d) slots.
- **Split:** a full bucket of local depth d becomes two buckets of depth d + 1, separated by hash bit d.
- **Directory doubling:** when the full bucket's local depth equals the global depth, there is no spare slot to point the new bucket at, so the directory doubles first (every new slot copies the pointer of its twin).
- **Buddy:** the bucket that differs from this one in bit d − 1 only; the two came from one split and can merge back.
- **Overflow:** keys whose hashes agree in every bit the directory may use can't be separated by splitting; past a maximum depth, the bucket just grows (or chains overflow pages).

## 2. Requirements
> **In one line:** O(1) lookups, growth that touches one bucket, and shrinkage after deletes.
>
> **Picture:** the cabinet must find any file with one look at the index cards and one drawer, and it must never empty every drawer to reorganise.

**Functional:**
- `put(k, v)` inserts or replaces; `get(k)` returns the value or nothing; `remove(k)` deletes and says whether it existed.
- Any number of keys, negative keys and colliding hashes included.

**Non-functional:**
- A lookup reads one directory slot and one bucket.
- A put moves at most one bucket's entries (plus, rarely, a directory copy of pointers).
- After deletes, buddies merge and the directory shrinks, so the structure matches the data.
- No bucket over capacity unless its keys can't be separated.

## 3. Entities and responsibilities
> **In one line:** an index object owns a directory; buckets hold entries and their depth; a factory makes the real design or a mutant.
>
> **Picture:** the cabinet, its index cards and its drawers.

| Entity | Holds | Does |
|---|---|---|
| `Ext` (the index) | `dir` (array of buckets), `globalDepth`, `cap`, `maxDepth`, the hash function, counters | `put`, `get`, `remove`, `split`, `check` (invariants), `compactness` |
| `Bucket` | `depth` (local depth), `items` (a `TreeMap`) | — |
| `Factory` | — | makes the real design or a mutant (a subclass that overrides one hook) |
| hash functions | `ID` (tests pick keys by their low bits), `MIX` (well spread), `CLUSTER` (forces deep splits) | — |

## 4. The flow
> **In one line:** look up by the low bits; split the full bucket by its own next bit; double only if it is as deep as the directory.
>
> **Picture:** splitting one drawer by the next letter of the label, and printing more index cards only when the labels run out.

```text
slot(k):     hash(k) & (dir.length - 1)
get(k):      dir[slot(k)].items.get(k)
put(k, v):   loop:
               b = dir[slot(k)]
               if b has k: replace, return                  (an update never splits)
               if b has room or b.depth == maxDepth: insert, return
               split(slot(k)); look again                   (the keys may all have gone to one side)
split(s):    old = dir[s]
             if old.depth == globalDepth: double dir (new half = copy of old half), globalDepth++
             bit = old.depth; new = Bucket(old.depth + 1); old.depth++
             move every key of old with hash bit `bit` set into new
             every slot i pointing at old with bit `bit` of i set -> new
remove(k):   delete k from its bucket; then loop:
               b = dir[slot(k)]; if b.depth == 0 stop
               buddy = dir[slot(k) xor (1 << (b.depth - 1))]
               if buddy is b, or buddy.depth != b.depth, or together they exceed cap: stop
               move b's items into buddy; buddy.depth--; every slot pointing at b -> buddy
             while every slot i and i + half point at the same bucket: halve dir, globalDepth--
```

## 5. APIs
> **In one line:** the index's surface.
>
> **Picture:** what the cabinet keeper will do on request.

```text
Ext(int cap, LongUnaryOperator hash)                // maximum depth 12
Ext(int cap, LongUnaryOperator hash, int maxDepth)
void    put(long k, String v)       String  get(long k)        boolean remove(long k)
int     size()                      Set<Bucket> buckets()       // distinct buckets, by identity
String  check()                     // null if every structural invariant holds, else the first broken one
String  compactness()               // null if no buddies could merge and the directory can't halve
```

## 6. The key design decisions
> **In one line:** low bits, local depths, one-bucket splits, doubling only when needed, repointing every slot, and merges that mirror splits.
>
> **Picture:** the cabinet keeper's rules for splitting and merging drawers.

1. **The slot is the low bits, taken with a mask.** `hash & (size − 1)` with a power-of-two size keeps the slots of one bucket a regular pattern (all share the low d bits) and never goes negative. `hash % size` is a mutant: for non-negative hashes it gives the same slot, but a negative hash gives a negative index (test 12, and every random run, because half of the mixed hashes are negative).
2. **A bucket keeps its own depth.** Splitting by the **local** depth bit d separates exactly the keys that the bucket's slots disagree on next. Splitting by the global bit is a mutant: it is the same bit only when the bucket is as deep as the directory.
3. **Double only when the bucket is as deep as the directory.** A shallower bucket already has 2 or more slots to share between its halves. Doubling on every split still finds every key, but it wastes directory space; the model check catches it after a remove, when the directory could be halved (1,787 runs), and test 5 catches it directly.
4. **Doubling copies pointers.** The new slot i + size must point where slot i points: the keys there haven't moved. Pointing it at a fresh empty bucket is a mutant that loses keys at once (10 tests, all 2,000 runs).
5. **A split repoints every slot of the old bucket that has the bit set,** not only the slot that overflowed: a bucket of depth d below the global depth has 2^(globalDepth − d) slots, and half of them must move. Both halves get depth d + 1; leaving the old half at depth d is a mutant (10 tests).
6. **Look again after a split.** All keys may have gone to one half, which is still full; the loop splits again until the key fits (or the maximum depth is reached). Inserting without looking again overfills a bucket (tests 4 to 9).
7. **An update never splits.** Replacing the value of a key that is already there doesn't need room; checking "full" first splits for nothing (test 2; the model check finds it through the compactness rule, 1,999 runs).
8. **Merges mirror splits:** only with the buddy of the **same** local depth (a deeper buddy has been split further and its slots can't be shared), repointing **every** slot of the absorbed bucket, and the buddy found by bit **d − 1** of the slot. Then the directory halves only when **every** slot i equals slot i + half.

## 7. The full program
> **In one line:** the index, the tests, the mutants, the model check and the harmless variants, in one file.
>
> **Picture:** the cabinet keeper's rule book with every rule tried out.

```java
import java.util.*;
import java.util.function.*;

public class HashLab {                                                          // an extendible hash index: a directory of 2^globalDepth slots over buckets with local depths; 12 tests, 12 mutants, a model check
    static final int MAXD = 12;                                                 // deepest a bucket may split; past it, a bucket may overflow
    static final class Bucket { int depth; final TreeMap<Long, String> items = new TreeMap<>(); Bucket(int d) { depth = d; } }
    static class Ext {
        final int cap, maxDepth; final LongUnaryOperator hash; int globalDepth = 0; Bucket[] dir = { new Bucket(0) };
        long splits, doublings, merges, halvings, maxScanned, maxCopied;
        Ext(int cap, LongUnaryOperator hash) { this(cap, hash, MAXD); }
        Ext(int cap, LongUnaryOperator hash, int maxDepth) { this.cap = cap; this.hash = hash; this.maxDepth = maxDepth; }
        // ---- hooks the mutants override ----
        boolean doublingCopiesPointers() { return true; }                       // the new half points at the same buckets as the old half
        boolean splitRepointsAllSlots() { return true; }                        // every slot of the old bucket with the new bit set moves to the new bucket
        boolean splitByLocalBit() { return true; }                              // entries move by bit `depth` (the local depth before the split)
        boolean splitDeepensOld() { return true; }                              // both halves get depth + 1
        boolean doubleOnlyWhenNeeded() { return true; }                         // double only when the full bucket's depth equals the global depth
        boolean recheckAfterSplit() { return true; }                            // after a split, look again: the target may still be full
        boolean updateBeforeFullCheck() { return true; }                        // replacing a key's value never splits
        boolean mergeNeedsSameDepth() { return true; }                          // merge only with a buddy of the same local depth
        boolean mergeRepointsAllSlots() { return true; }                        // every slot of either bucket points at the merged one
        boolean shrinkNeedsAllPairs() { return true; }                          // halve only if every slot i and i + half point at the same bucket
        boolean indexByMask() { return true; }                                  // slot = hash & (size - 1), never negative
        boolean buddyByLocalBit() { return true; }                              // the buddy differs in bit depth - 1
        boolean mergeIntoBuddy() { return true; }                               // harmless if false: the buddy's items move into this bucket instead
        boolean splitScanAscending() { return true; }                           // harmless if false: entries are visited in descending key order when split
        // ---- the index ----
        int slot(long k) { long h = hash.applyAsLong(k); return indexByMask() ? (int) (h & (dir.length - 1)) : (int) (h % dir.length); }
        String get(long k) { return dir[slot(k)].items.get(k); }
        void put(long k, String v) {
            for (int guard = 0; ; guard++) {
                if (guard > 64) throw new IllegalStateException("put did not converge");
                Bucket b = dir[slot(k)];
                if (updateBeforeFullCheck() && b.items.containsKey(k)) { b.items.put(k, v); return; }
                if (b.items.size() < cap || b.depth >= maxDepth) { b.items.put(k, v); return; }   // room, or as deep as allowed: overflow
                split(slot(k));
                if (!recheckAfterSplit()) { dir[slot(k)].items.put(k, v); return; }
            }
        }
        void split(int s) {
            Bucket old = dir[s];
            if (old.depth == globalDepth || !doubleOnlyWhenNeeded()) {          // the directory doubles
                Bucket[] nd = new Bucket[dir.length * 2];
                for (int i = 0; i < dir.length; i++) { nd[i] = dir[i]; nd[i + dir.length] = doublingCopiesPointers() ? dir[i] : new Bucket(globalDepth + 1); }
                maxCopied = Math.max(maxCopied, dir.length); dir = nd; globalDepth++; doublings++;
            }
            int bit = splitByLocalBit() ? old.depth : globalDepth - 1; Bucket nb = new Bucket(old.depth + 1); if (splitDeepensOld()) old.depth++;
            List<Long> keys = new ArrayList<>(old.items.keySet()); if (!splitScanAscending()) Collections.reverse(keys); maxScanned = Math.max(maxScanned, keys.size());
            for (long key : keys) if (((hash.applyAsLong(key) >>> bit) & 1) == 1) nb.items.put(key, old.items.remove(key));
            for (int i = 0; i < dir.length; i++)
                if (dir[i] == old && ((i >>> bit) & 1) == 1 && (splitRepointsAllSlots() || i == (s | (1 << bit)))) dir[i] = nb;
            splits++;
        }
        boolean remove(long k) {
            int s = slot(k); Bucket b = dir[s]; if (b.items.remove(k) == null) return false;
            for (int guard = 0; ; guard++) {                                    // merge with the buddy while both fit in one bucket, then shrink the directory
                if (guard > 64) throw new IllegalStateException("merge did not converge");
                b = dir[slot(k)]; s = slot(k); if (b.depth <= 0) break;
                int bit = buddyByLocalBit() ? b.depth - 1 : globalDepth - 1; Bucket buddy = dir[s ^ (1 << bit)];
                if (buddy == b || (mergeNeedsSameDepth() && buddy.depth != b.depth) || b.items.size() + buddy.items.size() > cap) break;
                Bucket into = mergeIntoBuddy() ? buddy : b, from = into == buddy ? b : buddy;
                into.items.putAll(from.items); from.items.clear(); into.depth--; merges++;
                for (int i = 0; i < dir.length; i++) if (dir[i] == from && (mergeRepointsAllSlots() || i == (s ^ (1 << bit)) || i == s)) dir[i] = into;
            }
            while (globalDepth > 0) {
                int half = dir.length / 2; boolean all = true, any = false;
                for (int i = 0; i < half; i++) { if (dir[i] == dir[i + half]) any = true; else all = false; }
                if (!(shrinkNeedsAllPairs() ? all : any)) break;
                dir = Arrays.copyOf(dir, half); globalDepth--; halvings++;
            }
            return true;
        }
        int size() { int n = 0; for (Bucket b : buckets()) n += b.items.size(); return n; }
        Set<Bucket> buckets() { Set<Bucket> s = Collections.newSetFromMap(new IdentityHashMap<>()); s.addAll(Arrays.asList(dir)); return s; }
        String check() {                                                        // the structural invariants; null if they all hold
            if (dir.length != 1 << globalDepth) return "directory size " + dir.length + " for global depth " + globalDepth;
            IdentityHashMap<Bucket, int[]> seen = new IdentityHashMap<>();       // bucket -> {first slot, slot count}, in one pass
            for (int i = 0; i < dir.length; i++) {
                Bucket b = dir[i]; if (b == null) return "slot " + i + " is empty";
                if (b.depth < 0 || b.depth > globalDepth) return "local depth " + b.depth + " with global depth " + globalDepth;
                int[] fc = seen.computeIfAbsent(b, x -> new int[]{-1, 0}); if (fc[0] < 0) fc[0] = i; fc[1]++;
                int m = (1 << b.depth) - 1; if ((i & m) != (fc[0] & m)) return "a bucket's slots don't share its low " + b.depth + " bits";
            }
            for (var en : seen.entrySet()) {
                Bucket b = en.getKey(); int count = en.getValue()[1];
                if (count != 1 << (globalDepth - b.depth)) return "a bucket of depth " + b.depth + " has " + count + " slots, not " + (1 << (globalDepth - b.depth));
                for (long k : b.items.keySet()) if (dir[(int) (hash.applyAsLong(k) & (dir.length - 1))] != b) return "key " + k + " is in the wrong bucket";
                if (b.items.size() > cap && b.depth < maxDepth) return "a bucket of depth " + b.depth + " holds " + b.items.size() + " > " + cap;
            }
            return null;
        }
        String compactness() {                                                  // after a remove: no mergeable buddies left, and the directory can't be halved
            IdentityHashMap<Bucket, Integer> firstSlot = new IdentityHashMap<>(); for (int i = 0; i < dir.length; i++) firstSlot.putIfAbsent(dir[i], i);
            for (var en : firstSlot.entrySet()) { Bucket b = en.getKey(); if (b.depth == 0) continue; int s = en.getValue();
                Bucket buddy = dir[s ^ (1 << (b.depth - 1))]; if (buddy.depth == b.depth && buddy != b && b.items.size() + buddy.items.size() <= cap) return "two buddies of depth " + b.depth + " fit in one bucket"; }
            if (globalDepth > 0) { int half = dir.length / 2; boolean all = true; for (int i = 0; i < half; i++) if (dir[i] != dir[i + half]) all = false; if (all) return "the directory could be halved"; }
            return null;
        }
    }
    interface Factory { Ext make(int cap, LongUnaryOperator h); }
    static final Factory REAL = Ext::new;
    static final LongUnaryOperator ID = k -> k;                                 // tests choose keys by their low bits
    static final LongUnaryOperator MIX = k -> { long x = k * 0x9E3779B97F4A7C15L; x ^= x >>> 29; x *= 0xBF58476D1CE4E5B9L; return x ^ (x >>> 32); };
    static final LongUnaryOperator CLUSTER = k -> (k % 7) | ((k / 7) << 9);     // only 7 values in the low 9 bits: forces deep splits and overflow
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("doubling adds empty buckets", (c, h) -> new Ext(c, h) { boolean doublingCopiesPointers() { return false; } });
        MUTANTS.put("split repoints one slot", (c, h) -> new Ext(c, h) { boolean splitRepointsAllSlots() { return false; } });
        MUTANTS.put("split by the global bit", (c, h) -> new Ext(c, h) { boolean splitByLocalBit() { return false; } });
        MUTANTS.put("old half keeps its depth", (c, h) -> new Ext(c, h) { boolean splitDeepensOld() { return false; } });
        MUTANTS.put("doubles on every split", (c, h) -> new Ext(c, h) { boolean doubleOnlyWhenNeeded() { return false; } });
        MUTANTS.put("no recheck after a split", (c, h) -> new Ext(c, h) { boolean recheckAfterSplit() { return false; } });
        MUTANTS.put("an update can split", (c, h) -> new Ext(c, h) { boolean updateBeforeFullCheck() { return false; } });
        MUTANTS.put("merge ignores buddy depth", (c, h) -> new Ext(c, h) { boolean mergeNeedsSameDepth() { return false; } });
        MUTANTS.put("merge repoints two slots", (c, h) -> new Ext(c, h) { boolean mergeRepointsAllSlots() { return false; } });
        MUTANTS.put("shrink if any pair matches", (c, h) -> new Ext(c, h) { boolean shrinkNeedsAllPairs() { return false; } });
        MUTANTS.put("slot by hash % size", (c, h) -> new Ext(c, h) { boolean indexByMask() { return false; } });
        MUTANTS.put("buddy by the global bit", (c, h) -> new Ext(c, h) { boolean buddyByLocalBit() { return false; } });
        HARMLESS.put("merge into this bucket", (c, h) -> new Ext(c, h) { boolean mergeIntoBuddy() { return false; } });
        HARMLESS.put("split scans keys downward", (c, h) -> new Ext(c, h) { boolean splitScanAscending() { return false; } });
    }
    interface Check { boolean ok(); }
    static int passed, failed; static boolean quiet;
    static void test(String name, Check c) {
        boolean ok; try { ok = c.ok(); } catch (RuntimeException e) { ok = false; }
        if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name);
    }
    static Ext with(Factory f, int cap, long... keys) { Ext e = f.make(cap, ID); for (long k : keys) e.put(k, "v" + k); return e; }
    static boolean all(Ext e, long... keys) { for (long k : keys) if (!("v" + k).equals(e.get(k))) return false; return e.check() == null; }
    static boolean suite(Factory f) {
        int before = failed;
        test("1 put, get, and a missing key", () -> { Ext e = with(f, 2, 5, 9); return all(e, 5, 9) && e.get(7) == null && e.size() == 2; });
        test("2 replacing a value in a full bucket doesn't split", () -> { Ext e = with(f, 2, 0, 2); e.put(2, "new"); return "new".equals(e.get(2)) && e.globalDepth == 0 && e.splits == 0; });
        test("3 the first split doubles the directory: depth 1, two buckets", () -> { Ext e = with(f, 2, 0, 1, 2); return all(e, 0, 1, 2) && e.globalDepth == 1 && e.buckets().size() == 2; });
        test("4 keys sharing low bits double until they separate: 0, 2, 4 need depth 2", () -> { Ext e = with(f, 2, 0, 2, 4); return all(e, 0, 2, 4) && e.globalDepth == 2 && e.buckets().size() == 3 && e.doublings == 2; });
        test("5 a split below the global depth doesn't double", () -> { Ext e = with(f, 2, 0, 2, 4, 1, 3); long d = e.doublings; e.put(5, "v5"); return all(e, 0, 2, 4, 1, 3, 5) && e.doublings == d && e.globalDepth == 2; });
        test("6 a split repoints every slot of the old bucket", () -> { Ext e = with(f, 2, 0, 8, 16, 1, 3); e.put(5, "v5"); e.put(7, "v7"); return all(e, 0, 8, 16, 1, 3, 5, 7); });
        test("7 a split moves entries by the bucket's own depth bit", () -> { Ext e = with(f, 2, 0, 4, 8, 1, 5); e.put(9, "v9"); e.put(13, "v13"); return all(e, 0, 4, 8, 1, 5, 9, 13); });
        test("8 identical hashes overflow at the maximum depth and stay findable", () -> { Ext e = f.make(2, k -> 3); for (long k = 0; k < 6; k++) e.put(k, "v" + k); return all(e, 0, 1, 2, 3, 4, 5) && e.globalDepth == MAXD; });
        test("9 a remove merges buddies and repoints all their slots", () -> { Ext e = with(f, 2, 0, 8, 16, 1, 3, 5); return e.remove(3) && !e.remove(3) && e.get(3) == null && all(e, 0, 8, 16, 1, 5) && e.size() == 5 && e.compactness() == null; });
        test("10 removes merge buddies and shrink the directory back to depth 0", () -> { Ext e = with(f, 2, 0, 2, 4, 1); e.remove(4); e.remove(2); e.remove(1); return all(e, 0) && e.globalDepth == 0 && e.buckets().size() == 1 && e.compactness() == null; });
        test("11 a bucket doesn't merge with a deeper-split buddy", () -> { Ext e = with(f, 2, 1, 0, 2, 4); e.remove(1); return all(e, 0, 2, 4) && e.get(1) == null && e.compactness() == null; });
        test("12 negative keys use the low bits too", () -> { Ext e = with(f, 2, -1, -2, -3, -4, 7); e.remove(-2); return all(e, -1, -3, -4, 7) && e.get(-2) == null; });
        return failed == before;
    }
    // ---- the model check: random puts, gets and removes against a HashMap; the invariants after every operation ----
    static long[] stats = new long[8];
    static String randomRun(Factory f, long seed, boolean count) {
        Random r = new Random(seed); int cap = 1 + r.nextInt(4), keys = 5 + r.nextInt(60); LongUnaryOperator h = r.nextInt(3) == 0 ? CLUSTER : MIX;
        Ext e = f.make(cap, h); Map<Long, String> ref = new HashMap<>();
        try {
            for (int step = 1; step <= 300; step++) {
                long k = r.nextInt(keys) - keys / 3; int u = r.nextInt(100);
                if (u < 50) { String v = "s" + step; e.put(k, v); ref.put(k, v); if (count) stats[0]++; }
                else if (u < 80) { boolean a = e.remove(k), b = ref.remove(k) != null; if (a != b) return "step " + step + ": remove(" + k + ") returned " + a; String c = e.compactness(); if (c != null) return "step " + step + ": after a remove, " + c; if (count) stats[1]++; }
                else { if (!Objects.equals(e.get(k), ref.get(k))) return "step " + step + ": get(" + k + ") = " + e.get(k) + ", expected " + ref.get(k); if (count) stats[2]++; }
                String c = e.check(); if (c != null) return "step " + step + ": " + c;
                if (e.size() != ref.size()) return "step " + step + ": size " + e.size() + ", expected " + ref.size();
                for (Map.Entry<Long, String> x : ref.entrySet()) if (!x.getValue().equals(e.get(x.getKey()))) return "step " + step + ": key " + x.getKey() + " lost";
            }
        } catch (RuntimeException ex) { return "threw " + ex.getClass().getSimpleName(); }
        if (count) { stats[3] += e.splits; stats[4] += e.doublings; stats[5] += e.merges; stats[6] += e.halvings; stats[7] = Math.max(stats[7], e.globalDepth); }
        return null;
    }
    public static void main(String[] args) {
        System.out.println("12 tests on the real design:");
        suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; boolean survived = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, false); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-28s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first.length() > 90 ? first.substring(0, 90) + "..." : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs against a HashMap, with the invariants checked after every operation (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, true); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                  fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d puts, %,d removes, %,d gets; %,d bucket splits, %,d directory doublings, %,d merges, %,d halvings; deepest directory: global depth %d%n", stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], stats[6], stats[7]);
        System.out.println("variants that look like bugs but give the same answers (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, false) != null) bad++;
            System.out.printf("  %-28s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad);
        }
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  PASS 1 put, get, and a missing key
  PASS 2 replacing a value in a full bucket doesn't split
  PASS 3 the first split doubles the directory: depth 1, two buckets
  PASS 4 keys sharing low bits double until they separate: 0, 2, 4 need depth 2
  PASS 5 a split below the global depth doesn't double
  PASS 6 a split repoints every slot of the old bucket
  PASS 7 a split moves entries by the bucket's own depth bit
  PASS 8 identical hashes overflow at the maximum depth and stay findable
  PASS 9 a remove merges buddies and repoints all their slots
  PASS 10 removes merge buddies and shrink the directory back to depth 0
  PASS 11 a bucket doesn't merge with a deeper-split buddy
  PASS 12 negative keys use the low bits too
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  doubling adds empty buckets: killed (10 failing tests)
  split repoints one slot: killed (3 failing tests)
  split by the global bit: killed (3 failing tests)
  old half keeps its depth: killed (10 failing tests)
  doubles on every split: killed (1 failing test)
  no recheck after a split: killed (6 failing tests)
  an update can split: killed (1 failing test)
  merge ignores buddy depth: killed (2 failing tests)
  merge repoints two slots: killed (1 failing test)
  shrink if any pair matches: killed (3 failing tests)
  slot by hash % size: killed (1 failing test)
  buddy by the global bit: killed (1 failing test)
  12/12 mutants killed
random runs against a HashMap, with the invariants checked after every operation (no hand-written test):
  doubling adds empty buckets  fails 2,000 of 2,000 random runs; first: seed 1: step 22: a bucket of depth 1 has 1 slots, not 2
  split repoints one slot      fails 1,725 of 2,000 random runs; first: seed 1: step 44: a bucket's slots don't share its low 2 bits
  split by the global bit      fails 1,725 of 2,000 random runs; first: seed 1: step 44: a bucket's slots don't share its low 2 bits
  old half keeps its depth     fails 2,000 of 2,000 random runs; first: seed 1: step 13: a bucket of depth 0 has 1 slots, not 2
  doubles on every split       fails 1,787 of 2,000 random runs; first: seed 1: step 45: after a remove, the directory could be halved
  no recheck after a split     fails 1,636 of 2,000 random runs; first: seed 1: step 44: a bucket of depth 2 holds 4 > 3
  an update can split          fails 1,999 of 2,000 random runs; first: seed 1: step 16: after a remove, two buddies of depth 2 fit in one bucket
  merge ignores buddy depth    fails 1,897 of 2,000 random runs; first: seed 1: step 136: a bucket's slots don't share its low 3 bits
  merge repoints two slots     fails 1,766 of 2,000 random runs; first: seed 1: step 112: a bucket of depth 3 has 1 slots, not 2
  shrink if any pair matches   fails 1,924 of 2,000 random runs; first: seed 1: threw ArrayIndexOutOfBoundsException
  slot by hash % size          fails 2,000 of 2,000 random runs; first: seed 1: threw ArrayIndexOutOfBoundsException
  buddy by the global bit      fails 1,766 of 2,000 random runs; first: seed 1: step 112: after a remove, two buddies of depth 3 fit in one bucket
  real design                  fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 300,024 puts, 179,681 removes, 120,295 gets; 83,391 bucket splits, 28,433 directory doublings, 60,405 merges, 18,600 halvings; deepest directory: global depth 11
variants that look like bugs but give the same answers (so not counted as mutants):
  merge into this bucket       0 failing tests, fails 0 of 2,000 random runs
  split scans keys downward    0 failing tests, fails 0 of 2,000 random runs
```

What the output says:
- **Every mutant is caught twice:** by the 12 tests and by the model check. The ones that break a structural invariant at once (doubling into empty buckets, the old half keeping its depth, `%` for negative hashes) fail all 2,000 runs. "Doubles on every split" and "an update can split" break no invariant that a lookup notices: the index still finds every key. Only the compactness rule after a remove catches them (the directory could be halved; two buddies that fit in one bucket were split for nothing).
- **The first failure of each mutant names the broken rule:** for example "a bucket's slots don't share its low 2 bits" (a slot left pointing at the wrong half) or "a bucket of depth 1 has 1 slots, not 2" (a slot that should share a bucket points elsewhere).
- **The real design fails none,** over 300,024 puts, 179,681 removes and 120,295 gets, which made 83,391 splits, 28,433 doublings, 60,405 merges and 18,600 halvings; the clustered hash drove the directory to global depth 11.
- **The two harmless variants:** merging the buddy into this bucket instead of this bucket into the buddy, and scanning keys downward during a split, passed every test and every run: which object survives and the order keys are moved in don't change where they end up.

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the design leans on.
>
> **Picture:** the cabinet keeper's tools.

- **`&` and `>>>` on `long`:** `h & (size − 1)` is the low bits for a power-of-two size, always ≥ 0; `(h >>> bit) & 1` reads one bit without sign extension. `%` on a negative `long` returns a negative remainder, which is exactly the mutant.
- **`IdentityHashMap` and `Collections.newSetFromMap`:** buckets are compared by identity (two empty buckets are still two buckets), so counting slots per bucket and the distinct buckets uses `==`, not `equals`.
- **`TreeMap` buckets:** sorted, so a split visits keys in a fixed order and every run prints the same output; a disk page would be a small array instead (section 10 shows the cost).
- **`Arrays.copyOf(dir, half)`:** halving keeps the first half, which is correct only when every slot i equals slot i + half.
- **`LongUnaryOperator`:** the hash is a parameter, so tests use the identity (keys chosen by their bits) and the model check uses mixed and clustered hashes.
- **`System.nanoTime` and `GarbageCollectorMXBean.getCollectionCount`:** per-put times, and how many collections ran during each set of inserts.

## 9. Dry run of two tests
> **In one line:** a split that must double twice, and a merge that must not happen.
>
> **Picture:** following one drawer through two splits, then refusing to glue two drawers of different sizes.

**Test 4 (0, 2, 4 with capacity 2 need depth 2):** with the identity hash, 0, 2 and 4 all have bit 0 clear. Puts of 0 and 2 fill bucket B (depth 0). `put(4)`: B is full and its depth equals the global depth 0, so the directory doubles to [B, B] (depth 1); B splits by bit 0 into B (depth 1) and a new bucket N1 (depth 1), and slot 1 points at N1. Neither 0 nor 2 has bit 0 set, so both stay. Looking again, slot 0 is still B, still full, and depth 1 equals the global depth: the directory doubles to [B, N1, B, N1] (depth 2); B splits by bit 1: key 2 (binary 10) moves to N2 (depth 2), and slot 2 points at N2. Looking again, B holds only 0, so 4 (binary 100, slot 0) goes there. Result: global depth 2, three buckets, two doublings. Without "look again", 4 would be put into the still-full B.

**Test 11 (a bucket doesn't merge with a deeper-split buddy):** keys 1, 0, 2, 4, capacity 2. After the puts: slot 0 → B {0, 4} (depth 2), slots 1 and 3 → N1 {1} (depth 1), slot 2 → N2 {2} (depth 2). `remove(1)` empties N1 (depth 1). Its buddy is the slot that differs in bit 0, slot 0, which is B with depth 2. The depths differ, so no merge: B has been split further, and N1's two slots can't all point at it. The mutant that ignores the depth merges N1 into B (2 items fit), gives B depth 1 and points slots 0, 1 and 3 at it, and the check reports "a bucket's slots don't share its low 1 bits" (slot 1 has bit 0 set, slot 0 doesn't).

## 10. Concurrency and time: one bucket at a time, timed
> **In one line:** a HashMap resize rehashes everything at once; the extendible index never moves more than one bucket, but on this JVM its worst puts were still milliseconds.
>
> **Picture:** one cabinet emptied and refilled whenever it gets crowded, against one that splits a single drawer.

```java
import java.lang.management.*;
import java.util.*;

public class HashTimed {                                                        // the latency of single inserts: HashMap rehashes everything at a resize, extendible hashing splits one bucket
    static final int N = 1_000_000;
    static boolean resizePoint(int i) { for (long cap = 16; cap <= 1L << 30; cap <<= 1) if (i == cap * 3 / 4) return true; return false; }   // HashMap resizes when the (0.75 × capacity + 1)-th entry arrives
    static long gcs() { long n = 0; for (GarbageCollectorMXBean g : ManagementFactory.getGarbageCollectorMXBeans()) n += g.getCollectionCount(); return n; }
    public static void main(String[] args) {
        Long[] keys = new Long[N]; Random r = new Random(67); for (int i = 0; i < N; i++) keys[i] = r.nextLong();   // boxed once, so the timed puts allocate only the maps' own entries
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is reported
            long[] hm = new long[N], ex = new long[N]; boolean[] split = new boolean[N]; System.gc();
            long g0 = gcs(); HashMap<Long, String> m = new HashMap<>(); long t0 = System.nanoTime();
            for (int i = 0; i < N; i++) { long s = System.nanoTime(); m.put(keys[i], "v"); hm[i] = System.nanoTime() - s; }
            double hmMs = (System.nanoTime() - t0) / 1e6; long hmGc = gcs() - g0; System.gc();
            g0 = gcs(); HashLab.Ext e = new HashLab.Ext(64, HashLab.MIX, 30); t0 = System.nanoTime();
            for (int i = 0; i < N; i++) { long sp = e.splits, s = System.nanoTime(); e.put(keys[i], "v"); ex[i] = System.nanoTime() - s; split[i] = e.splits != sp; }
            double exMs = (System.nanoTime() - t0) / 1e6; long exGc = gcs() - g0;
            if (m.size() != N || e.size() != N || e.check() != null) throw new AssertionError("lost entries");
            if (round == 0) continue;
            for (int which = 0; which < 2; which++) {
                long[] t = which == 0 ? hm : ex; Integer[] idx = new Integer[N]; for (int i = 0; i < N; i++) idx[i] = i; Arrays.sort(idx, (a, b) -> Long.compare(t[b], t[a]));
                long[] sorted = t.clone(); Arrays.sort(sorted); int marked = 0; for (int j = 0; j < 5; j++) if (which == 0 ? resizePoint(idx[j]) : split[idx[j]]) marked++;
                System.out.printf("%-26s total %,8.1f ms | p50 %,6d ns | p99.9 %,8d ns | slowest put %,9.1f us | of the 5 slowest, %s: %d | GCs during the inserts: %d%n",
                    which == 0 ? "HashMap" : "extendible, buckets of 64", which == 0 ? hmMs : exMs, sorted[N / 2], sorted[(int) (N * 0.999)], sorted[N - 1] / 1e3, which == 0 ? "at a resize" : "with a split", marked, which == 0 ? hmGc : exGc);
            }
            long splitPuts = 0, splitNs = 0; for (int i = 0; i < N; i++) if (split[i]) { splitPuts++; splitNs = Math.max(splitNs, ex[i]); }
            System.out.printf("extendible index: global depth %d, %,d buckets, %,d splits in %,d puts (the slowest of those %,.1f us), %d directory doublings%n", e.globalDepth, e.buckets().size(), e.splits, splitPuts, splitNs / 1e3, e.doublings);
            int lastResize = 0; for (int i = 0; i < N; i++) if (resizePoint(i)) lastResize = i;
            System.out.printf("most work in one put: extendible, a split scanned at most %d entries and the largest doubling copied %,d slots; HashMap's last resize point (from the 0.75 load factor) is the put at index %,d, which rehashes the %,d entries already there%n", e.maxScanned, e.maxCopied, lastResize, lastResize);
        }
    }
}
```

Real output (JDK 21):

```text
HashMap                    total    216.4 ms | p50     94 ns | p99.9    1,001 ns | slowest put  32,456.5 us | of the 5 slowest, at a resize: 5 | GCs during the inserts: 0
extendible, buckets of 64  total  1,452.7 ms | p50    598 ns | p99.9   67,502 ns | slowest put  17,385.2 us | of the 5 slowest, with a split: 2 | GCs during the inserts: 4
extendible index: global depth 15, 21,624 buckets, 21,623 splits in 21,623 puts (the slowest of those 17,385.2 us), 15 directory doublings
most work in one put: extendible, a split scanned at most 64 entries and the largest doubling copied 16,384 slots; HashMap's last resize point (from the 0.75 load factor) is the put at index 786,432, which rehashes the 786,432 entries already there
```

Over 7 runs:
- **HashMap:** 1,000,000 puts took 211–250 ms, with a median put of 94–140 ns. The slowest put took 28.6–34.4 ms, and **all 5 of the slowest puts were resize points in every run** (puts at index 0.75 × capacity, when the table doubles and every entry is moved). No GC ran during its inserts.
- **The extendible index:** the same puts took 1,453–1,692 ms (at least 6 times as long), with a median of 598–759 ns (at least 4 times HashMap's) and a 99.9th percentile of 63–73 µs. A `TreeMap` per bucket, a mixing hash and the directory hop cost much more than one array slot.
- **The work per put is the solid fact:** no split scanned more than 64 entries and the largest directory doubling copied 16,384 pointers, against 786,432 entries rehashed by HashMap's last resize (that index is computed from its 0.75 load factor, as I know HashMap's code).
- **The times don't show the same gap:** the index's slowest put still took 16.9–20.4 ms; of its 5 slowest puts, 1–5 included a split, and the slowest put with a split ranged 0.7–20.4 ms. GC ran 4–9 times during its inserts in every run (its buckets allocate tree nodes), and a collection that lands inside one put makes that put slow whatever it does. So on this box the timing shows HashMap's resize spikes clearly, but it can't show the index's bounded worst case; the counts of work above can.

**Concurrency in a real index:** a lookup reads one slot and one bucket, so readers lock (or latch) the directory shared and the bucket shared; a split locks one bucket and, only when it doubles, the directory exclusively. Since doublings are rare (15 in 1,000,000 inserts here), most writers contend only on their bucket. That is the main reason storage engines like this structure, as I know them.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes when the interviewer pushes further.
>
> **Picture:** the cabinet keeper's next requests.

- **Disk pages:** each bucket a page, the directory cached in memory (it is small: one page id per slot); a lookup costs one page read.
- **Overflow chains:** past the maximum depth, chain overflow pages instead of growing a bucket without a limit.
- **Linear hashing:** no directory at all; buckets split in round-robin order, so growth is smooth but a hot bucket may wait its turn to split (as I know the scheme).
- **Concurrent splits:** latch the bucket, then the directory only to double; readers that find a bucket of the wrong depth retry.
- **Range scans:** a hash index can't give keys in order; use a B-tree for ranges.
- **Resizing in-memory tables gradually:** incremental rehashing (two tables, a few buckets moved per operation) is the other way to avoid one giant pause, as I know Redis's dictionaries do.

## 12. Common mistakes
> **In one line:** the ways extendible hashing usually goes wrong.
>
> **Picture:** the cabinet keeper's list of past blunders.

1. Taking the slot with `%`, which breaks for negative hashes.
2. Splitting by the global bit instead of the bucket's own depth.
3. Doubling the directory on every split.
4. Pointing new directory slots at empty buckets instead of copying pointers.
5. Repointing only the overflowing slot after a split.
6. Forgetting to deepen the old half.
7. Inserting after one split without checking that the bucket now has room.
8. Splitting on an update of an existing key.
9. Merging with a buddy of a different depth.
10. Repointing only two slots after a merge.
11. Halving the directory when only some pairs match.
12. No limit on depth: identical hashes split forever.

## 13. Every-corner checklist
> **In one line:** what to cover before calling the design done.
>
> **Picture:** the cabinet keeper's checklist.

- [ ] Slot by mask on a power-of-two directory; negative hashes.
- [ ] Local depth per bucket; 2^(global − local) slots per bucket.
- [ ] Split by the local bit; both halves deepened; all slots repointed.
- [ ] Double only when local = global; copy pointers.
- [ ] Look again after a split; maximum depth and overflow.
- [ ] Updates never split.
- [ ] Merge with a same-depth buddy only; repoint all slots; halve when every pair matches.
- [ ] Invariants checked after every operation in tests.
- [ ] Locking: bucket latches, the directory only for doubling.
- [ ] Memory: the directory size is 2^global, which skewed hashes inflate.

## 14. Interview questions with answers
> **In one line:** short answers worth knowing by heart.
>
> **Picture:** the cabinet keeper's rehearsal cards.

1. **What are the global and local depths?** The global depth is how many hash bits the directory uses; a bucket's local depth is how many bits its keys are known to share. A bucket has 2^(global − local) slots.
2. **When does the directory double?** When a full bucket's local depth equals the global depth; otherwise the bucket already has spare slots to share with its new half.
3. **What does a split cost?** One bucket's entries plus the slots that point at it; a doubling copies the directory's pointers, not the entries.
4. **Why must every slot be repointed?** A shallow bucket has several slots; the half with the new bit set must point at the new bucket, or keys there are looked up in the wrong place.
5. **What if many keys share a hash?** Splitting can't separate them; cap the depth and overflow (chain pages).
6. **How does it shrink?** After a remove, merge with the same-depth buddy if both fit; halve the directory when every slot i equals slot i + half.
7. **Why a mask, not modulo?** It is the low bits, always non-negative, and matches the bit pattern of a bucket's slots.
8. **Extendible or linear hashing?** Extendible splits the full bucket at once but needs a directory; linear needs none but splits in a fixed order.
9. **Why is this good for disks?** A lookup is one directory slot (in memory) and one page; growth rewrites one or two pages, never the whole table.
10. **What is the worst-case directory size?** 2^maxDepth slots, reached when a few keys share many low bits; bad hashes blow it up.
11. **How do you test it?** Random puts, removes and gets against a plain map, with the depth and slot invariants checked after every operation, plus a compactness check after removes.
12. **How do you make it concurrent?** Shared latches for lookups, an exclusive bucket latch for a split, and the directory latched exclusively only to double or halve.

## 15. Scenario-based questions
> **In one line:** situations, and what I'd do.
>
> **Picture:** the cabinet keeper's worst days.

1. **After a split, some keys can no longer be found.** Slots weren't all repointed, or the split used the wrong bit; run the invariant check after every operation.
2. **The directory has a million slots for a few thousand keys.** A skewed hash (many keys share low bits) or doubling on every split; fix the hash, and double only when local = global.
3. **Lookups crash with a negative index.** The slot is computed with `%`; use a mask.
4. **Inserts never return for one key pattern.** Identical hashes split forever; cap the depth and allow overflow.
5. **p99 latency spikes every so often in a cache built on HashMap.** Resizes rehash everything; presize the map, or use a structure that grows by bucket or incrementally.

## 16. Quick revision
> **In one line:** the design on one card.
>
> **Picture:** the cabinet keeper's pocket card.

- Slot = hash & (2^global − 1).
- Bucket of local depth d: 2^(global − d) slots, sharing the low d bits.
- Full: double if d = global (copy pointers); split by bit d; both halves d + 1; repoint all slots; look again.
- Updates don't split; past the maximum depth, overflow.
- Remove: merge with the same-depth buddy if both fit; halve when every pair matches.
- One split moves one bucket; HashMap's resize moves everything.
- **Practice:** [Day 67 practice problems](day-67-practice-problems.md): six change requests with model answers (A1–A6) and six Java problems checked against Python (C1–C6).
