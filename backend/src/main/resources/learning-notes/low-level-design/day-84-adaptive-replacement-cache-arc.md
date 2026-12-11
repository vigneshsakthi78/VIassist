# Day 84: Design an Adaptive Replacement Cache, ARC (two LRU lists of resident entries, one for keys seen once lately and one for keys seen at least twice, two ghost lists that remember only the keys lately evicted from each, and one number p, the target size of the first list, that every ghost hit moves towards the side that would have hit; scan resistance for free, no tuning knob, O(1) per request; on a Zipf workload it hit 55.8% against LRU's 47.6% and an offline optimum of 67.0%, at about 81–100 ns a request against 41–48 ns for a `LinkedHashMap` LRU)

**Goal:**
- Design an **ARC cache**: `get(k)`, `put(k, v)`, `remove(k)` and `size()`, with capacity c entries, following Megiddo and Modha's 2003 paper.
- Get the details right:
  - **Four lists:** T1 (resident, seen once since it last entered the cache), T2 (resident, seen at least twice), B1 and B2 (ghosts: keys only, lately evicted from T1 and from T2). Each is in LRU order.
  - **Sizes:** |T1| + |T2| ≤ c; |T1| + |B1| ≤ c; all four together ≤ 2c.
  - **p, from 0 to c:** the size T1 should have. A hit in B1 means "a bigger T1 would have kept this", so p rises; a hit in B2 lowers it. The step is 1, or the ratio of the other ghost list's size to this one's when that is bigger.
  - **REPLACE:** when the cache is full, evict T1's LRU entry into B1 if |T1| > p (or = p on a B2 hit), else T2's LRU entry into B2.
  - **A brand-new key** goes to T1, after trimming B1 or B2 so that |L1| stays at most c and the four lists at most 2c, in the exact way the paper says (section 4).
- Know what interviewers probe: why LRU fails on scans and loops, what LFU gets wrong, what the ghosts buy and cost, why p moves the way it does, the cases of the algorithm, how to make it O(1), how it compares with 2Q, LRU-K and CLOCK, and where it doesn't help.
- Ready for: "Design a cache that survives a full table scan", "LRU or LFU?", "Implement ARC", "What does ZFS's ARC do?", "Why did PostgreSQL drop ARC?", "How would you tune a cache with no knobs?".

**Run:** `java ArcLab.java` on JDK 21 (about 3 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac ArcLab.java ArcTimed.java && java ArcTimed` (about 3 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `ArcLab` printed the same output on 6 runs (md5 `409ddfb5`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks a capacity of 1, 2, 3, 4 or 8 and c + 1 to 4c keys, and makes 1 to 200 steps: a `get` (half the steps; after a miss, a `put` 70% of the time), a `put` (45%), or a `remove` (5%).
  - **The model** is a second ARC written straight from the paper's pseudocode on `ArrayList`s (O(n) per step, index 0 = LRU), with the step size written the paper's way (1 if |B1| ≥ |B2|, else |B2| / |B1|) rather than as a `max`.
  - **Checked after every step:** the four lists, in order, and p equal to the model's; every resident value equal to the model's; and the invariants: the three size limits, p within [0, c], and no key in two lists.
  - 2,000 runs made 200,407 steps: 100,483 gets, 132,946 puts and 10,029 removes.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off. A harmless variant is a switch that changes the code but not the behaviour.
- **What I simplified, on purpose:**
  - **p is an integer, and the step uses integer division** (|B2| / |B1| rounded down). The paper uses real numbers; the integer version is common in implementations, as I know it, and the model uses the same rule.
  - **`remove(k)` is my addition.** The paper has no invalidation. After a remove the cache can have room while ghosts exist, so REPLACE does nothing when there is room. Without removes the cache is always full when REPLACE runs, as in the paper.
  - **One entry = one unit of capacity.** Real caches weigh entries by bytes; ZFS's ARC, as I know it, counts bytes and has many more rules.
  - **Not thread-safe:** one lock around it is the simple answer (section 10).
- **Things I changed after a run:**
  - **Test 12 first claimed** that on a loop of 10 keys in a cache of 8, with two accesses per visit, ARC would beat LRU. Both got exactly 500 hits, only the second access of each visit. The claim was wrong: ARC doesn't help on loops (the 1,200-key loop in the experiments gets 0.0% too). Test 12 now checks the step size, which no test covered: the "delta is always 1" bug had survived all 12 tests.
  - **Tests 6 and 12 needed exact traces** for the B2 tie and a step of 2. I found the shortest put sequences that tell the real design from each bug with a small search, then traced both by hand (section 9).
- **What the runs showed:**
  - **Zipf 0.9 over 20,000 keys, cache of 1,000:** LRU 47.6%, ARC 55.8%, the offline optimum (Belady) 67.0%. ARC closed 42% of the gap.
  - **The same with a 5,000-key scan every 20,000 requests:** LRU 34.9%, ARC 41.9%, optimum 50.2%; the scans flow through T1 and leave T2 alone.
  - **A loop over 1,200 keys:** LRU 0.0%, ARC 0.0%, optimum 82.5%. Every key is seen once per pass, T1 fills, and ARC drops T1's oldest entry without a ghost, so nothing ever adapts.
  - **1,500 hot keys that move every 50,000 requests:** LRU 65.7%, ARC 65.6%: no gain, and no loss.
  - **Across cache sizes (Zipf):** ARC's gain over LRU fell from 11.7 points at c = 100 to 2.3 points at c = 5,000.
  - **Timed:** 81–100 ns a request for ARC against 41–48 ns for an LRU `LinkedHashMap` (66.3% hits against 60.3%), and ARC tracks twice as many keys.
- It builds on Day 10 (LRU and LFU caches), Day 56 (a buffer pool manager), Day 76 (a count-min sketch, the frequency counter inside TinyLFU) and Day 3 of system design (caching).

---

## 1. Words you need today
> **In one line:** recency, frequency, hit ratio, scan, ghost entry, T1, T2, B1, B2, p, Belady's optimum.
>
> **Picture:** a library's display shelf with two halves, "new arrivals" and "borrowed again", and a notebook of titles recently taken off each half. When a reader asks for a title in the notebook, the librarian gives that half a little more room.

- **Recency:** how lately a key was used. LRU keeps the most recent keys.
- **Frequency:** how often a key is used. LFU keeps the most used keys.
- **Hit ratio:** the share of requests found in the cache.
- **Scan:** a run of keys each used once (a backup, a report, a full table read). It flushes an LRU cache.
- **Ghost entry:** a key without its value, kept to recognise a key that was evicted lately.
- **T1, T2:** resident entries seen once lately, and seen at least twice. **B1, B2:** ghosts of entries evicted from T1 and from T2. **L1 = T1 + B1, L2 = T2 + B2.**
- **p:** the target size of T1; T2's target is c − p.
- **Belady's optimum (OPT, MIN):** evict the key used furthest in the future. It needs the future, so it is only a yardstick, computed offline.

## 2. Requirements
> **In one line:** a fixed-size cache with O(1) operations, better hit ratios than LRU on mixed workloads, no tuning knob, and no loss to scans.
>
> **Picture:** the shelf's promise: "a reader who borrows 1,000 books once doesn't push the classics off the shelf."

- **Functional:** `get(k)` returns the value or `null`; `put(k, v)`; `remove(k)`; `size()`; counts of hits and misses.
- **Guarantees:**
  - **Refuses** a capacity under 1 and `null` values (test 1).
  - **Hits** return the value and count; misses return `null` and change nothing (test 2).
  - **Seen once stays in T1; seen twice moves to T2** (test 3).
  - **Ghosts:** an entry evicted from T1 becomes a B1 ghost with no value; a B1 hit raises p and brings the key into T2 (test 4); a B2 hit lowers p (test 5).
  - **The B2 tie:** after a B2 hit, if |T1| = p, the victim still comes from T1 (test 6).
  - **Scan resistance:** 50 keys used twice survive a scan of 1,000 new keys (test 7).
  - **Invariants** hold over 20,000 random requests (test 8).
  - **A put on a resident key** replaces the value and moves it to T2 (test 9).
  - **T1 alone full:** when T1 holds c keys and B1 is empty, a new key drops T1's oldest without a ghost (test 10).
  - **Remove** forgets a key in all four lists; the next new key fills the gap without evicting (test 11).
  - **The step:** a B1 hit with |B2| = 2 × |B1| raises p by 2 (test 12).
- **Not required:** thread safety beyond a lock, sizes in bytes, expiry by time (Day 20's TTL store does that), persistence.

## 3. Entities and responsibilities
> **In one line:** one cache class with four ordered collections and p, a literal model to check it, and the experiments.
>
> **Picture:** the two halves of the shelf, the two notebooks, and the librarian's dial that says how wide "new arrivals" should be.

- **`ArcCache<K, V>`:** `c`, `p`, `t1` and `t2` (`LinkedHashMap<K, V>` in insertion order, so the first key is the LRU one), `b1` and `b2` (`LinkedHashSet<K>`), and the hit and miss counters.
- **`get`:** case I for reads. **`put`:** cases I to IV. **`replace`:** the eviction rule. **`remove`:** invalidation.
- **`Model`:** the paper's pseudocode on `ArrayList`s, written separately, used only by the random runs.
- **`check`:** the invariants. **`suite`, `randomRun`, `experiments`:** the tests, the model check and the hit-ratio runs, including an LRU (`LinkedHashMap` in access order with `removeEldestEntry`) and Belady's optimum.

## 4. The flow
> **In one line:** four cases for a request, and one rule for who leaves.
>
> **Picture:** the librarian's flowchart, pinned behind the desk.

1. **Case I, a hit (k in T1 or T2):** move k to T2's MRU end. A `get` returns its value; a `put` replaces it.
2. **Case II, a B1 ghost hit:** p = min(c, p + max(1, |B2| / |B1|)); REPLACE; move k from B1 to T2's MRU end with its new value.
3. **Case III, a B2 ghost hit:** p = max(0, p − max(1, |B1| / |B2|)); REPLACE (with the B2 tie rule); move k from B2 to T2's MRU end.
4. **Case IV, a new key:**
   - **A: |L1| = c.** If |T1| < c, drop B1's oldest ghost and REPLACE. Otherwise (T1 is the whole of L1) drop T1's oldest entry, without a ghost.
   - **B: |L1| < c and the four lists hold at least c keys.** If they hold 2c, drop B2's oldest ghost. Then REPLACE.
   - Put k at T1's MRU end.
5. **REPLACE:** if T1 is not empty and (|T1| > p, or this is a B2 hit and |T1| = p), move T1's LRU key to B1's MRU end and drop its value; otherwise move T2's LRU key to B2. (With room in the cache, which only happens after a `remove`, do nothing.)
6. **`get` on a miss** changes nothing: the caller loads the value and calls `put`, which is where the ghost cases happen.

## 5. APIs
> **In one line:** a small map-like surface; the four lists are visible for tests only.
>
> **Picture:** the front desk's four buttons.

- `ArcCache(int c)`: throws `IllegalArgumentException` for c < 1.
- `V get(K k)`: the value or `null`; counts a hit or a miss.
- `void put(K k, V v)`: throws `NullPointerException` for a `null` value (a `null` would look like a miss to `get`).
- `boolean remove(K k)`: true if the key was in any list.
- `int size()`: |T1| + |T2|.
- `String lists()`: "T1[..] T2[..] B1[..] B2[..] p=..", LRU first, for tests.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the librarian's rules, each written after a lost classic.

1. **A hit in T1 moves the key to T2.** That is what makes T2 "seen at least twice". Without it, every key stayed in T1, and the 50 hot keys of test 7 were all lost to the scan, as in an LRU (5 tests, 1,859 of 2,000 random runs).
2. **A put on a resident key stores the new value.** Keeping the old one served stale data: "v1" after `put(1, "new")` (1 test, 1,916 runs).
3. **The step is the ratio of the ghost lists when it is bigger than 1.** p must move faster when the side that would have hit is the smaller ghost list, so one rare B1 hit among many B2 ghosts counts for more. A step of always 1 gave p = 2 instead of 3 in test 12 (1 test, 616 runs).
4. **p is capped at c (and floored at 0).** Without the cap p reached 11 with c = 10 within 325 requests (1 test, 224 runs).
5. **A ghost hit goes to T2.** The key has now been seen twice (once before its eviction, once now). Putting it in T1 made it the next victim (4 tests, 1,776 runs).
6. **A B2 ghost hit lowers p.** Raising it instead made the cache favour recency exactly when frequency would have hit (2 tests, 1,775 runs).
7. **Case IV-A drops a B1 ghost first when T1 isn't the whole of L1.** Always dropping T1's oldest entry instead dropped nothing when T1 was empty, and the cache overfilled: 11 resident entries with c = 10 (1 test, 1,186 runs).
8. **Case IV-B trims B2 when the directory holds 2c keys.** Without it the ghosts grew past their bound: 21 keys with c = 10 after 59 requests (1 test, 1,134 runs).
9. **The B2 tie goes to T1.** On a B2 hit, p just fell; if T1 is exactly at its target, evicting from T2 would undo the decision the hit just made (1 test, 614 runs).
10. **REPLACE evicts from T1 only when |T1| > p.** With ≥, T1 lost an entry when it was exactly at its target, so it never reached it (3 tests, 1,208 runs).
11. **Evicted keys become ghosts.** Without ghosts there are no cases II and III, p never moves, and ARC is a fixed split (5 tests, 1,898 runs).
12. **REPLACE takes the LRU end.** Evicting T1's newest entry threw out the key just used once, a key that may be about to be used again (2 tests, 1,161 runs).
- **Harmless:** looking at the ghost lists during a `get` miss (it changes nothing), adding the ghost before removing the entry (they are different collections), and trimming B2 at "2c or more" instead of "exactly 2c" (the directory can't exceed 2c). Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the cache, the literal model, the checker, the tests, the random runs and the experiments, in one file.
>
> **Picture:** the whole library, with the inspector's notebook and the visitor statistics.

```java
import java.util.*;
import java.util.function.Supplier;

public class ArcLab {
    static String BUG = "";                                                      // the planted bug for a mutant run ("" = the real design)
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }

    // ---------- the cache: ARC (Megiddo and Modha, 2003) ----------
    static final class ArcCache<K, V> {
        final int c;                                                             // capacity in entries
        int p = 0;                                                               // the target size of T1, moved by ghost hits
        final LinkedHashMap<K, V> t1 = new LinkedHashMap<>(), t2 = new LinkedHashMap<>();   // resident: seen once lately, seen at least twice; eldest (LRU) first
        final LinkedHashSet<K> b1 = new LinkedHashSet<>(), b2 = new LinkedHashSet<>();      // ghosts: keys lately evicted from T1 and from T2, without values
        long hits, misses;
        ArcCache(int c) { if (c < 1) throw new IllegalArgumentException("capacity " + c); this.c = c; }

        V get(K k) {                                                             // a read: a hit promotes to T2's MRU end; a miss changes nothing (the caller then puts)
            V v = t1.get(k);
            if (v != null) { hits++; if (!bug("a hit in T1 stays in T1")) { t1.remove(k); t2.put(k, v); } return v; }
            v = t2.get(k);
            if (v != null) { hits++; t2.remove(k); t2.put(k, v); return v; }
            if (bug("a get miss looks at the ghosts first")) { boolean g = b1.contains(k) || b2.contains(k); if (g) misses += 0; }
            misses++; return null;
        }

        void put(K k, V v) {                                                     // a write is an access too
            if (v == null) throw new NullPointerException("null value");
            if (t1.containsKey(k) || t2.containsKey(k)) {                         // case I: resident; move to T2's MRU end with the new value
                V old = t1.containsKey(k) ? t1.remove(k) : t2.remove(k);
                t2.put(k, bug("a put on a resident key keeps the old value") ? old : v); return;
            }
            if (b1.contains(k)) {                                                // case II: a bigger T1 would have kept it, so raise p
                int d = bug("delta is always 1") ? 1 : Math.max(1, b2.size() / b1.size());
                p = bug("p is not capped at c") ? p + d : Math.min(c, p + d);
                replace(false); b1.remove(k); (bug("a ghost hit goes to T1") ? t1 : t2).put(k, v); return;
            }
            if (b2.contains(k)) {                                                // case III: a bigger T2 would have kept it, so lower p
                int d = Math.max(1, b1.size() / b2.size());
                p = bug("a B2 ghost hit raises p") ? Math.min(c, p + d) : Math.max(0, p - d);
                replace(true); b2.remove(k); t2.put(k, v); return;
            }
            int l1 = t1.size() + b1.size(), total = l1 + t2.size() + b2.size();   // case IV: a key seen nowhere
            if (l1 == c) {
                if (t1.size() < c && !bug("a full L1 always drops from T1")) { removeEldest(b1); replace(false); }
                else removeEldest(t1);                                           // T1 alone is full: drop its LRU entry without a ghost
            } else if (total >= c) {
                if ((bug("case B trims B2 at 2c or more") ? total >= 2 * c : total == 2 * c) && !bug("ghost lists are never trimmed")) removeEldest(b2);
                replace(false);
            }
            t1.put(k, v);
        }

        void replace(boolean hitInB2) {                                          // evict one resident entry into its ghost list
            if (t1.size() + t2.size() < c) return;                               // room to spare (after a remove): nothing to evict
            boolean fromT1 = !t1.isEmpty() && (bug("replace compares with >=") ? t1.size() >= p : t1.size() > p
                || (hitInB2 && t1.size() == p && !bug("the B2 tie goes to T2")));
            LinkedHashMap<K, V> from = fromT1 ? t1 : t2; LinkedHashSet<K> ghost = fromT1 ? b1 : b2;
            K k = fromT1 && bug("replace evicts the newest entry of T1") ? newest(t1.keySet()) : eldest(from.keySet());
            if (bug("the ghost goes in before the entry leaves")) { if (!bug("evicted keys are not remembered")) ghost.add(k); from.remove(k); }
            else { from.remove(k); if (!bug("evicted keys are not remembered")) ghost.add(k); }
        }

        boolean remove(K k) { return t1.remove(k) != null | t2.remove(k) != null | b1.remove(k) | b2.remove(k); }   // invalidation: forget the key everywhere
        int size() { return t1.size() + t2.size(); }
        static <K> K eldest(Set<K> s) { return s.iterator().next(); }
        static <K> K newest(Set<K> s) { K last = null; for (K k : s) last = k; return last; }
        static <K> void removeEldest(Set<K> s) { if (!s.isEmpty()) s.remove(eldest(s)); }
        static <K, V> void removeEldest(LinkedHashMap<K, V> m) { if (!m.isEmpty()) m.remove(eldest(m.keySet())); }
        String lists() { return "T1" + t1.keySet() + " T2" + t2.keySet() + " B1" + b1 + " B2" + b2 + " p=" + p; }
    }

    // ---------- the model: the paper's pseudocode, literally, on ArrayLists (index 0 = LRU) ----------
    static final class Model {
        final int c; int p; final List<Integer> t1 = new ArrayList<>(), t2 = new ArrayList<>(), b1 = new ArrayList<>(), b2 = new ArrayList<>(); final Map<Integer, Integer> val = new HashMap<>();
        Model(int c) { this.c = c; }
        Integer get(int k) { if (t1.contains(k)) { t1.remove((Integer) k); t2.add(k); return val.get(k); } if (t2.contains(k)) { t2.remove((Integer) k); t2.add(k); return val.get(k); } return null; }
        void put(int k, int v) {
            if (t1.contains(k) || t2.contains(k)) { t1.remove((Integer) k); t2.remove((Integer) k); t2.add(k); val.put(k, v); return; }
            if (b1.contains(k)) { p = Math.min(c, p + (b1.size() >= b2.size() ? 1 : b2.size() / b1.size())); replace(k); b1.remove((Integer) k); t2.add(k); val.put(k, v); return; }
            if (b2.contains(k)) { p = Math.max(0, p - (b2.size() >= b1.size() ? 1 : b1.size() / b2.size())); replace(k); b2.remove((Integer) k); t2.add(k); val.put(k, v); return; }
            if (t1.size() + b1.size() == c) { if (t1.size() < c) { b1.remove(0); replace(k); } else val.remove(t1.remove(0)); }
            else if (t1.size() + b1.size() + t2.size() + b2.size() >= c) { if (t1.size() + b1.size() + t2.size() + b2.size() == 2 * c) b2.remove(0); replace(k); }
            t1.add(k); val.put(k, v);
        }
        void replace(int x) {
            if (t1.size() + t2.size() < c) return;
            if (!t1.isEmpty() && ((b2.contains(x) && t1.size() == p) || t1.size() > p)) { int k = t1.remove(0); b1.add(k); val.remove(k); }
            else { int k = t2.remove(0); b2.add(k); val.remove(k); }
        }
        void remove(int k) { t1.remove((Integer) k); t2.remove((Integer) k); b1.remove((Integer) k); b2.remove((Integer) k); val.remove(k); }
        String lists() { return "T1" + t1 + " T2" + t2 + " B1" + b1 + " B2" + b2 + " p=" + p; }
    }

    static String check(ArcCache<Integer, ?> a) {                                // the invariants from the paper
        int t1 = a.t1.size(), t2 = a.t2.size(), b1 = a.b1.size(), b2 = a.b2.size();
        if (t1 + t2 > a.c) return "resident " + (t1 + t2) + " > c " + a.c;
        if (t1 + b1 > a.c) return "|T1|+|B1| = " + (t1 + b1) + " > c";
        if (t1 + t2 + b1 + b2 > 2 * a.c) return "directory " + (t1 + t2 + b1 + b2) + " > 2c";
        if (a.p < 0 || a.p > a.c) return "p = " + a.p + " outside [0, c]";
        Set<Integer> all = new HashSet<>(); for (Collection<Integer> s : List.of(a.t1.keySet(), a.t2.keySet(), a.b1, a.b2)) for (int k : s) if (!all.add(k)) return "key " + k + " in two lists";
        return null;
    }

    // ---------- the tests ----------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName() + ": " + e.getMessage(); }
        if (got == null) passed++; else failed++; if (!quiet) System.out.println("  " + (got == null ? "PASS " : "FAIL ") + name + (got == null ? "" : "  got: " + got));
    }
    static String want(ArcCache<Integer, String> a, String lists) { String e = check(a); return e != null ? e : a.lists().equals(lists) ? null : a.lists() + ", want " + lists; }
    static void put(ArcCache<Integer, String> a, int... ks) { for (int k : ks) a.put(k, "v" + k); }
    static void get(ArcCache<Integer, String> a, int... ks) { for (int k : ks) a.get(k); }
    static <K, V> LinkedHashMap<K, V> lru(int c) { return new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > c; } }; }
    static void suite() {
        test("1. capacity 0 and null values are refused", () -> {
            boolean a = false, b = false; try { new ArcCache<Integer, String>(0); } catch (IllegalArgumentException e) { a = true; }
            try { new ArcCache<Integer, String>(2).put(1, null); } catch (NullPointerException e) { b = true; } return a && b ? null : "capacity 0 " + a + ", null " + b; });
        test("2. hits return the value; misses return null; both are counted", () -> { ArcCache<Integer, String> a = new ArcCache<>(2); put(a, 1, 2);
            String x = a.get(1), y = a.get(3); return "v1".equals(x) && y == null && a.hits == 1 && a.misses == 1 ? null : x + " " + y + " hits " + a.hits + " misses " + a.misses; });
        test("3. seen once stays in T1; seen twice moves to T2", () -> { ArcCache<Integer, String> a = new ArcCache<>(3); put(a, 1, 2, 3); get(a, 2); return want(a, "T1[1, 3] T2[2] B1[] B2[] p=0"); });
        test("4. an entry evicted from T1 becomes a B1 ghost; a B1 hit raises p and comes back into T2", () -> { ArcCache<Integer, String> a = new ArcCache<>(2);
            put(a, 1); get(a, 1); put(a, 2, 3); String e = want(a, "T1[3] T2[1] B1[2] B2[] p=0"); if (e != null) return e; if (a.get(2) != null) return "a ghost returned a value";
            put(a, 2); return want(a, "T1[3] T2[2] B1[] B2[1] p=1"); });
        test("5. a B2 hit lowers p and evicts from T1", () -> { ArcCache<Integer, String> a = new ArcCache<>(2); put(a, 1); get(a, 1); put(a, 2, 3, 2, 1); return want(a, "T1[] T2[2, 1] B1[3] B2[] p=0"); });
        test("6. the B2 tie: with |T1| = p after a B2 hit, the victim comes from T1", () -> { ArcCache<Integer, String> a = new ArcCache<>(3);
            put(a, TIE); return want(a, TIE_WANT); });
        test("7. scan resistance: 50 hot keys survive a scan of 1,000 new keys (an LRU loses all of them)", () -> {
            ArcCache<Integer, String> a = new ArcCache<>(100); LinkedHashMap<Integer, String> l = lru(100);
            for (int k = 0; k < 50; k++) { a.put(k, "h"); a.get(k); l.put(k, "h"); l.get(k); }
            for (int k = 1_000; k < 2_000; k++) { a.put(k, "s"); l.put(k, "s"); }
            int ah = 0, lh = 0; for (int k = 0; k < 50; k++) { if (a.get(k) != null) ah++; if (l.get(k) != null) lh++; }
            return ah == 50 && lh == 0 && check(a) == null ? null : "ARC kept " + ah + ", LRU " + lh + ", " + check(a); });
        test("8. the invariants hold over 20,000 random requests (c = 10, 40 keys)", () -> { ArcCache<Integer, String> a = new ArcCache<>(10); Random r = new Random(84);
            for (int i = 0; i < 20_000; i++) { int k = r.nextInt(40); if (a.get(k) == null) a.put(k, "v"); String e = check(a); if (e != null) return "request " + i + ": " + e; }
            return a.size() == 10 ? null : "size " + a.size(); });
        test("9. a put on a resident key replaces its value and moves it to T2", () -> { ArcCache<Integer, String> a = new ArcCache<>(3); put(a, 1, 2); a.put(1, "new");
            String e = want(a, "T1[2] T2[1] B1[] B2[] p=0"); return e != null ? e : "new".equals(a.get(1)) ? null : "value " + a.get(1); });
        test("10. T1 full of keys seen once and B1 empty: a new key drops T1's LRU entry without a ghost", () -> { ArcCache<Integer, String> a = new ArcCache<>(3); put(a, 1, 2, 3, 4);
            return want(a, "T1[2, 3, 4] T2[] B1[] B2[] p=0"); });
        test("11. remove forgets a key everywhere, and the next new key fills the gap without evicting", () -> { ArcCache<Integer, String> a = new ArcCache<>(2);
            put(a, 1); get(a, 1); put(a, 2, 3); boolean r1 = a.remove(2), r2 = a.remove(3), r3 = a.remove(9); put(a, 4);
            String e = want(a, "T1[4] T2[1] B1[] B2[] p=0"); return e == null && r1 && r2 && !r3 ? null : r1 + " " + r2 + " " + r3 + " " + e; });
        test("12. a B1 hit with |B2| = 2 x |B1| raises p by 2, not 1", () -> { ArcCache<Integer, String> a = new ArcCache<>(3);
            put(a, DELTA); return want(a, DELTA_WANT); });
    }
    static final int[] TIE = { 2, 1, 2, 4, 3, 1, 4, 2 }; static final String TIE_WANT = "T1[] T2[1, 4, 2] B1[3] B2[] p=1";
    static final int[] DELTA = { 1, 4, 5, 5, 3, 3, 1, 0, 2, 4 }; static final String DELTA_WANT = "T1[0, 2] T2[4] B1[] B2[5, 3, 1] p=3";   // both found by a search over short put sequences, then traced by hand (section 9)
    static int failsOf(String mutant) { BUG = mutant; quiet = true; int f0 = failed, p0 = passed; suite(); int f = failed - f0; failed = f0; passed = p0; quiet = false; BUG = ""; return f; }

    static final String[] MUTANTS = { "a hit in T1 stays in T1", "a put on a resident key keeps the old value", "delta is always 1", "p is not capped at c",
        "a ghost hit goes to T1", "a B2 ghost hit raises p", "a full L1 always drops from T1", "ghost lists are never trimmed",
        "the B2 tie goes to T2", "replace compares with >=", "evicted keys are not remembered", "replace evicts the newest entry of T1" };
    static final String[] HARMLESS = { "a get miss looks at the ghosts first", "the ghost goes in before the entry leaves", "case B trims B2 at 2c or more" };

    // ---------- the model check: the cache against the literal model, list by list ----------
    static String randomRun(long seed, long[] st) {
        Random r = new Random(seed); int[] cs = { 1, 2, 3, 4, 8 }; int c = cs[r.nextInt(cs.length)], keys = c + 1 + r.nextInt(3 * c);
        ArcCache<Integer, Integer> a = new ArcCache<>(c); Model m = new Model(c); int steps = 1 + r.nextInt(200);
        try {
            for (int step = 0; step < steps; step++) {
                st[0]++; int op = r.nextInt(20), k = r.nextInt(keys);
                if (op < 10) { Integer x = a.get(k), y = m.get(k); if (!Objects.equals(x, y)) return "step " + step + ": get " + k + " = " + x + ", want " + y; st[1]++;
                    if (x == null && r.nextInt(10) < 7) { int v = r.nextInt(1000); a.put(k, v); m.put(k, v); st[2]++; } }
                else if (op < 19) { int v = r.nextInt(1000); a.put(k, v); m.put(k, v); st[2]++; }
                else { a.remove(k); m.remove(k); st[3]++; }
                String e = check(a); if (e != null) return "step " + step + ": " + e;
                if (!a.lists().equals(m.lists())) return "step " + step + ": " + a.lists() + ", want " + m.lists();
                for (int q : a.t1.keySet()) if (!a.t1.get(q).equals(m.val.get(q))) return "step " + step + ": value of " + q;
                for (int q : a.t2.keySet()) if (!a.t2.get(q).equals(m.val.get(q))) return "step " + step + ": value of " + q;
            }
        } catch (RuntimeException ex) { return ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = randomRun(sd, st[sd]); return res; }

    // ---------- experiments: hit ratios of LRU, ARC and Belady's offline optimum ----------
    static int[] zipf(Random r, int n, int keys, double s) {
        double[] cum = new double[keys]; double t = 0; for (int i = 0; i < keys; i++) { t += 1 / Math.pow(i + 1, s); cum[i] = t; }
        int[] out = new int[n]; for (int i = 0; i < n; i++) { int j = Arrays.binarySearch(cum, r.nextDouble() * t); out[i] = j < 0 ? -j - 1 : j; } return out;
    }
    static double lruRatio(int[] req, int c) { LinkedHashMap<Integer, Boolean> l = lru(c); long h = 0; for (int k : req) { if (l.get(k) != null) h++; else l.put(k, true); } return 100.0 * h / req.length; }
    static double[] arcRatio(int[] req, int c) { ArcCache<Integer, Boolean> a = new ArcCache<>(c); double ps = 0; for (int k : req) { if (a.get(k) == null) a.put(k, true); ps += a.p; }
        return new double[] { 100.0 * a.hits / req.length, ps / req.length, a.p }; }
    static double optRatio(int[] req, int c) {                                   // Belady: on a miss with a full cache, evict the key used furthest in the future
        int n = req.length; int[] next = new int[n]; Map<Integer, Integer> last = new HashMap<>();
        for (int i = n - 1; i >= 0; i--) { Integer j = last.get(req[i]); next[i] = j == null ? Integer.MAX_VALUE : j; last.put(req[i], i); }
        TreeMap<Long, Integer> byNext = new TreeMap<>(); Map<Integer, Long> keyOf = new HashMap<>(); long h = 0;
        for (int i = 0; i < n; i++) {
            int k = req[i]; long nk = next[i] == Integer.MAX_VALUE ? (long) Integer.MAX_VALUE + k : next[i];   // unique ordering keys; never-again sorts last
            Long old = keyOf.remove(k);
            if (old != null) { h++; byNext.remove(old); }
            else if (keyOf.size() == c) { Map.Entry<Long, Integer> far = byNext.pollLastEntry(); keyOf.remove(far.getValue()); }
            byNext.put(nk, k); keyOf.put(k, nk);
        }
        return 100.0 * h / n;
    }
    static void experiments() {
        int c = 1_000; Random r = new Random(84);
        int[] w1 = zipf(r, 300_000, 20_000, 0.9);
        int[] w2 = w1.clone(); int fresh = 1_000_000; for (int i = 10_000; i < w2.length; i += 20_000) for (int j = 0; j < 5_000 && i + j < w2.length; j++) w2[i + j] = fresh++;   // a scan of 5,000 one-time keys every 20,000 requests
        int[] w3 = new int[120_000]; for (int i = 0; i < w3.length; i++) w3[i] = i % 1_200;
        int[] w4 = new int[300_000]; for (int i = 0; i < w4.length; i++) w4[i] = (i / 50_000) * 10_000 + r.nextInt(1_500);   // a working set of 1,500 keys that moves every 50,000 requests
        int[] w5 = new int[300_000]; int[] z5 = zipf(r, 300_000, 20_000, 0.9); for (int i = 0; i < w5.length; i++) w5[i] = (i / 25_000) % 2 == 0 ? z5[i] : 500_000 + (i % 1_100);   // phases: Zipf, then a loop of 1,100
        String[] names = { "Zipf 0.9 over 20,000 keys", "the same with a 5,000-key scan every 20,000", "a loop over 1,200 keys", "1,500 hot keys that move every 50,000", "Zipf and a 1,100-key loop, alternating every 25,000" };
        int[][] ws = { w1, w2, w3, w4, w5 };
        System.out.println("hit ratios, cache of 1,000 entries, every miss followed by a put:");
        System.out.println("  workload                                              requests     LRU     ARC     OPT   ARC's mean p (final)");
        for (int i = 0; i < ws.length; i++) { double[] a = arcRatio(ws[i], c);
            System.out.printf("  %-52s %,9d  %5.1f%%  %5.1f%%  %5.1f%%   %6.1f (%d)%n", names[i], ws[i].length, lruRatio(ws[i], c), a[0], optRatio(ws[i], c), a[1], (int) a[2]); }
        int[] small = zipf(new Random(7), 200_000, 20_000, 0.9);
        System.out.println("Zipf 0.9 at other cache sizes (200,000 requests):");
        for (int cc : new int[] { 100, 500, 2_000, 5_000 }) { double[] a = arcRatio(small, cc); System.out.printf("  c = %,5d: LRU %5.1f%%, ARC %5.1f%%, OPT %5.1f%%%n", cc, lruRatio(small, cc), a[0], optRatio(small, cc)); }
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][4]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd + ": " + res[sd]; }
            System.out.printf("  %-44s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][4]; String[] res = runs(st); long[] stats = new long[4]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 4; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (capacities 1, 2, 3, 4, 8; c+1 to 4c keys; 1-200 steps of gets, puts and removes): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (gets %,d, puts %,d, removes %,d)%n", stats[0], stats[1], stats[2], stats[3]);
        System.out.println("variants that look like bugs but never broke a test or a random run:");
        for (String mu : HARMLESS) { int fails = failsOf(mu); BUG = mu; String[] hr = runs(new long[2_001][4]); BUG = ""; int bad = 0; for (int sd = 1; sd <= 2_000; sd++) if (hr[sd] != null) bad++;
            System.out.printf("  %-44s %d failing tests, fails %d of 2,000%n", mu, fails, bad); }
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. capacity 0 and null values are refused
  PASS 2. hits return the value; misses return null; both are counted
  PASS 3. seen once stays in T1; seen twice moves to T2
  PASS 4. an entry evicted from T1 becomes a B1 ghost; a B1 hit raises p and comes back into T2
  PASS 5. a B2 hit lowers p and evicts from T1
  PASS 6. the B2 tie: with |T1| = p after a B2 hit, the victim comes from T1
  PASS 7. scan resistance: 50 hot keys survive a scan of 1,000 new keys (an LRU loses all of them)
  PASS 8. the invariants hold over 20,000 random requests (c = 10, 40 keys)
  PASS 9. a put on a resident key replaces its value and moves it to T2
  PASS 10. T1 full of keys seen once and B1 empty: a new key drops T1's LRU entry without a ghost
  PASS 11. remove forgets a key everywhere, and the next new key fills the gap without evicting
  PASS 12. a B1 hit with |B2| = 2 x |B1| raises p by 2, not 1
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  a hit in T1 stays in T1                      killed by 5 tests | random runs: fails 1,859 of 2,000; first: seed 1: step 2: T1[1] T2[] B1[] B2[] p=0, want T1[] T2[1] B1[] B2[] p=0
  a put on a resident key keeps the old value  killed by 1 test  | random runs: fails 1,916 of 2,000; first: seed 1: step 3: value of 1
  delta is always 1                            killed by 1 test  | random runs: fails   616 of 2,000; first: seed 4: step 45: T1[] T2[10, 3, 6] B1[] B2[8, 0, 2] p=2, want T1[] T2[10, 3, 6] B1[] B2[8, 0, 2] p=3
  p is not capped at c                         killed by 1 test  | random runs: fails   224 of 2,000; first: seed 11: step 58: p = 5 outside [0, c]
  a ghost hit goes to T1                       killed by 4 tests | random runs: fails 1,776 of 2,000; first: seed 1: step 20: T1[1] T2[] B1[] B2[0] p=1, want T1[] T2[1] B1[] B2[0] p=1
  a B2 ghost hit raises p                      killed by 2 tests | random runs: fails 1,775 of 2,000; first: seed 1: step 19: T1[] T2[0] B1[1] B2[] p=1, want T1[] T2[0] B1[1] B2[] p=0
  a full L1 always drops from T1               killed by 1 test  | random runs: fails 1,186 of 2,000; first: seed 1: step 38: resident 2 > c 1
  ghost lists are never trimmed                killed by 1 test  | random runs: fails 1,134 of 2,000; first: seed 1: step 21: directory 3 > 2c
  the B2 tie goes to T2                        killed by 1 test  | random runs: fails   614 of 2,000; first: seed 9: step 57: T1[9, 4] T2[7, 6, 0, 2, 10, 8] B1[12] B2[3, 1, 11] p=2, want T1[4] T2[11, 7, 6, 0, 2, 10, 8] B1[12, 9] B2[3, 1] p=2
  replace compares with >=                     killed by 3 tests | random runs: fails 1,208 of 2,000; first: seed 4: step 20: T1[0] T2[2, 10] B1[6, 3] B2[] p=1, want T1[3, 0] T2[10] B1[6] B2[2] p=1
  evicted keys are not remembered              killed by 5 tests | random runs: fails 1,898 of 2,000; first: seed 1: step 5: T1[0] T2[] B1[] B2[] p=0, want T1[0] T2[] B1[] B2[1] p=0
  replace evicts the newest entry of T1        killed by 2 tests | random runs: fails 1,161 of 2,000; first: seed 4: step 9: T1[3, 4] T2[2] B1[9] B2[] p=0, want T1[9, 4] T2[2] B1[3] B2[] p=0
  12/12 mutants killed
random runs (capacities 1, 2, 3, 4, 8; c+1 to 4c keys; 1-200 steps of gets, puts and removes): real design fails 0 of 2,000
  steps 200,407 (gets 100,483, puts 132,946, removes 10,029)
variants that look like bugs but never broke a test or a random run:
  a get miss looks at the ghosts first         0 failing tests, fails 0 of 2,000
  the ghost goes in before the entry leaves    0 failing tests, fails 0 of 2,000
  case B trims B2 at 2c or more                0 failing tests, fails 0 of 2,000
hit ratios, cache of 1,000 entries, every miss followed by a put:
  workload                                              requests     LRU     ARC     OPT   ARC's mean p (final)
  Zipf 0.9 over 20,000 keys                              300,000   47.6%   55.8%   67.0%     24.1 (34)
  the same with a 5,000-key scan every 20,000            300,000   34.9%   41.9%   50.2%     26.1 (30)
  a loop over 1,200 keys                                 120,000    0.0%    0.0%   82.5%      0.0 (0)
  1,500 hot keys that move every 50,000                  300,000   65.7%   65.6%   87.6%    200.0 (0)
  Zipf and a 1,100-key loop, alternating every 25,000    300,000   23.4%   27.8%   75.3%     25.2 (26)
Zipf 0.9 at other cache sizes (200,000 requests):
  c =   100: LRU  22.0%, ARC  33.7%, OPT  42.1%
  c =   500: LRU  38.7%, ARC  48.6%, OPT  59.0%
  c = 2,000: LRU  57.0%, ARC  63.1%, OPT  74.5%
  c = 5,000: LRU  71.5%, ARC  73.8%, OPT  84.1%
```

## 8. How the built-in pieces work inside
> **In one line:** `LinkedHashMap` keeps a doubly linked list through its entries, which makes every list operation here O(1).
>
> **Picture:** the shelf has a string running through the books in the order they were placed.

- **`LinkedHashMap` in insertion order:** a hash table whose entries also form a doubly linked list. `put` of a new key appends at the tail; `remove` unlinks in O(1); `keySet().iterator().next()` is the head, the LRU entry. Moving a key to the MRU end is `remove` then `put`. (A `put` of an existing key keeps its place in insertion order, which is why the code removes first.)
- **`LinkedHashMap` in access order** (`new LinkedHashMap<>(16, 0.75f, true)`): `get` moves the entry to the tail; with `removeEldestEntry` returning `size() > c` it is a complete LRU cache, used here as the baseline.
- **`LinkedHashSet`:** a `LinkedHashMap` with dummy values; the ghost lists need order and membership, nothing else.
- **`TreeMap.pollLastEntry`:** removes the largest key in O(log n); Belady's optimum keeps resident keys by next-use time and evicts the furthest.
- **`Integer` caching:** `Integer.valueOf` caches −128 to 127; bigger keys are new objects, so the timed program boxes every key once before timing, and both caches pay the same.
- **Ghost cost:** a ghost is a key and a hash-table entry with list links, about 40 to 60 bytes on a 64-bit JVM with compressed pointers, as I estimate it, not the value. For small values ARC's directory of 2c keys can double the cache's overhead.

## 9. Dry run of three tests
> **In one line:** follow the four lists and p by hand.
>
> **Picture:** the librarian's working on the back of a card.

- **Test 4, a B1 ghost (c = 2):** put 1 (T1[1]), get 1 (T2[1]), put 2 (T1[2]), put 3: a new key with |L1| = 1 < 2 and 2 keys in all, so case IV-B: REPLACE, |T1| = 1 > p = 0, so 2 goes to B1; then 3 into T1: "T1[3] T2[1] B1[2] B2[] p=0". `get(2)` is `null`: a ghost has no value. put 2: a B1 hit, step max(1, 0 / 1) = 1, so p = 1; REPLACE: |T1| = 1 is not > 1, so T2's 1 goes to B2; 2 enters T2: "T1[3] T2[2] B1[] B2[1] p=1".
- **Test 6, the B2 tie (c = 3), puts 2, 1, 2, 4, 3, 1, 4, 2:** after 2, 1, 2, 4: T1[1, 4], T2[2]. Put 3: REPLACE takes 1 from T1 into B1 (2 > 0). Put 1: a B1 hit, p = 1; REPLACE takes 4 from T1 (2 > 1) into B1; 1 enters T2: T1[3] T2[2, 1] B1[4]. Put 4: a B1 hit, p = 2; REPLACE: |T1| = 1 is not > 2, so T2's 2 goes to B2; 4 enters T2. Put 2: a B2 hit, p = 1; now |T1| = 1 = p and it is a B2 hit, so the tie rule takes 3 from T1 into B1: "T1[] T2[1, 4, 2] B1[3] B2[] p=1". The bug took 1 from T2 instead.
- **Test 12, a step of 2 (c = 3), puts 1, 4, 5, 5, 3, 3, 1, 0, 2, 4:** after 1, 4, 5, 5: T1[1, 4], T2[5]. Put 3 evicts 1 to B1; put 3 again moves 3 to T2: T1[4] T2[5, 3] B1[1]. Put 1: a B1 hit, p = 1, REPLACE takes 5 from T2 into B2: T2[3, 1]. Put 0: REPLACE takes 3 from T2 (|T1| = 1 is not > 1): B2[5, 3], T1[4, 0]. Put 2: REPLACE takes 4 from T1 (2 > 1) into B1: T1[0, 2]. Put 4: a B1 hit with |B1| = 1 and |B2| = 2, so the step is 2 and p = 3; REPLACE takes 1 from T2: "T1[0, 2] T2[4] B1[] B2[5, 3, 1] p=3".

## 10. Concurrency and time: what ARC costs, timed
> **In one line:** ARC costs about twice an LRU per request in this Java version, still well under a microsecond, and every request changes shared state, so one lock is the simple answer.
>
> **Picture:** the librarian checks two shelves and two notebooks instead of one shelf.

```java
import java.util.*;

public class ArcTimed {                                                         // timed: ns per request for ARC and for an LRU LinkedHashMap on the same Zipf stream
    public static void main(String[] a) {
        int n = 2_000_000, keys = 100_000, c = 10_000;
        int[] z = ArcLab.zipf(new Random(84), n, keys, 0.9); Integer[] boxed = new Integer[keys]; for (int i = 0; i < keys; i++) boxed[i] = i;   // boxed once, so both pay the same
        double arcNs = 0, lruNs = 0; long arcHits = 0, lruHits = 0; int arcDir = 0;
        for (int round = 0; round < 8; round++) {                                // 8 rounds; the first 3 warm up the JIT and are not counted
            ArcLab.ArcCache<Integer, Integer> arc = new ArcLab.ArcCache<>(c);
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (arc.get(k) == null) arc.put(k, k); }
            long t1 = System.nanoTime();
            LinkedHashMap<Integer, Integer> lru = ArcLab.lru(c); long lh = 0;
            long t2 = System.nanoTime();
            for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (lru.get(k) != null) lh++; else lru.put(k, k); }
            long t3 = System.nanoTime();
            if (round >= 3) { arcNs += (t1 - t0) / (double) n; lruNs += (t3 - t2) / (double) n; }
            arcHits = arc.hits; lruHits = lh; arcDir = arc.t1.size() + arc.t2.size() + arc.b1.size() + arc.b2.size();
        }
        System.out.printf("Zipf 0.9 over %,d keys, %,d requests, cache of %,d: ARC hits %.1f%%, LRU %.1f%%; ARC tracks %,d keys (resident and ghost), LRU %,d%n",
            keys, n, c, 100.0 * arcHits / n, 100.0 * lruHits / n, arcDir, c);
        System.out.printf("ARC: %.1f ns a request; LRU (LinkedHashMap in access order): %.1f ns a request%n", arcNs / 5, lruNs / 5);
    }
}
```

Real output (JDK 21):

```text
Zipf 0.9 over 100,000 keys, 2,000,000 requests, cache of 10,000: ARC hits 66.3%, LRU 60.3%; ARC tracks 20,000 keys (resident and ghost), LRU 10,000
ARC: 81.0 ns a request; LRU (LinkedHashMap in access order): 41.3 ns a request
```

- **Over 7 runs:** ARC took 81–100 ns a request and the LRU `LinkedHashMap` 41–48 ns, on 2,000,000 Zipf requests over 100,000 keys with a cache of 10,000. ARC hit 66.3% against 60.3%.
- **Where the time goes:** a hit in ARC is two lookups (T1, then T2), a `remove` and a `put`, against one lookup and a relink in the access-ordered map; a miss also probes both ghost sets and touches up to three collections.
- **When it pays:** if a miss costs a disk read of 100 µs, six more hits per hundred requests save 6 µs per request on average, against about 40 ns of extra work.
- **Threads:** every request, even a hit, moves entries, so a read is a write. One `ReentrantLock` (or `synchronized`) around `get` and `put` is correct and simple. At high request rates the lock is the bottleneck; the usual answers are sharding by key hash into independent ARC caches, or CLOCK-style approximations (CAR, as I know it) where a hit only sets a bit.
- **Space:** ARC tracks 20,000 keys here (resident and ghosts) against the LRU's 10,000.
- **One machine's numbers:** another CPU or workload gives other numbers; the ratio and the hit ratios are the point.

## 11. Extensibility: likely follow-ups
> **In one line:** bytes instead of entries, CLOCK instead of lists, sharding, expiry, and the family of related policies.
>
> **Picture:** the library's next branches.

- **Sizes in bytes:** count each entry's size against c and evict until the new entry fits; the ghost lists then need their own byte or count budget. ZFS's ARC, as I know it, does this and adds more lists for metadata and for prefetched blocks.
- **CAR (Clock with Adaptive Replacement, Bansal and Modha, 2004):** T1 and T2 become CLOCK rings with a reference bit; a hit sets a bit instead of moving an entry, so hits need no lock on the list.
- **Sharding:** 16 independent caches by key hash, each of c / 16, each with its own lock; each adapts on its own.
- **Expiry and invalidation:** `remove` already exists; a TTL can be checked on `get` (Day 20) and an expired entry removed.
- **Other policies:** **2Q** (a FIFO for new keys and an LRU for keys seen twice, with fixed sizes), **LRU-K** (evict by the K-th most recent access), **LIRS**, and **TinyLFU / W-TinyLFU** (a frequency sketch, like Day 76's count-min sketch, decides admission; Caffeine uses it, as I know it). ARC's selling point is that it has no size knob.
- **A database buffer pool:** as I know it, PostgreSQL used ARC in 8.0, replaced it with 2Q in 8.0.2 because of IBM's patent, and then with a clock sweep in 8.1.

## 12. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the librarian's list of things never to do again.

1. **Leaving T1 hits in T1:** ARC becomes an LRU and loses to scans (test 7).
2. **Storing values in the ghost lists:** they would double the memory and could serve evicted data; ghosts are keys only (test 4).
3. **Moving p the wrong way on a B2 hit** (test 5).
4. **A step of always 1** (test 12): p adapts too slowly when one ghost list is much bigger.
5. **Forgetting the cap and floor on p** (test 8).
6. **Forgetting the B2 tie rule** (test 6).
7. **Not trimming the ghost lists:** the directory grows past 2c (test 8).
8. **Treating `put` of an existing key in a `LinkedHashMap` as a move to the end:** in insertion order it keeps its place; remove first.
9. **Expecting ARC to fix loops:** a loop bigger than the cache gets 0.0% with ARC as with LRU.
10. **Using a `get`-miss to change state:** the ghost cases belong to the `put` that follows, or a miss without a put would still move p.
11. **One global lock at very high rates** without measuring it: shard or use a CLOCK variant.

## 13. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the librarian's opening checklist.

- [ ] Capacity under 1 and `null` values refused.
- [ ] Case I: hits move to T2's MRU end, from T1 or T2.
- [ ] Case II and III: p moves by max(1, ratio), capped to [0, c]; the key goes to T2.
- [ ] Case IV-A: B1 trimmed and REPLACE, or T1's oldest dropped without a ghost.
- [ ] Case IV-B: B2 trimmed at 2c; REPLACE.
- [ ] REPLACE: T1 if |T1| > p or (B2 hit and |T1| = p); the LRU end; the value dropped.
- [ ] Invariants: |T1| + |T2| ≤ c, |L1| ≤ c, directory ≤ 2c, no key in two lists.
- [ ] Removal and expiry don't break the invariants; REPLACE does nothing with room to spare.
- [ ] Measured against LRU and Belady on your own traces before choosing it.
- [ ] A lock, or shards, for concurrent use.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the librarian's FAQ.

1. **Why does LRU fail on scans?** A scan of keys used once pushes everything else out; in test 7, an LRU kept 0 of 50 hot keys and ARC 50.
2. **Why not LFU?** It needs counts, adapts slowly when popularity changes, and old popular keys linger; ARC balances recency and frequency by the hits it would have had.
3. **What are the ghost lists for?** They tell ARC which side would have hit: a B1 hit says T1 should be bigger, a B2 hit says T2 should. They cost keys, not values.
4. **How does p move?** Up on a B1 hit, down on a B2 hit, by 1 or by the ratio of the other ghost list's size to this one's when that is bigger, within [0, c].
5. **Is it O(1)?** Yes: four linked hash collections, each operation a constant number of lookups and relinks.
6. **Where doesn't it help?** Loops larger than the cache (0.0% for both) and uniform working sets (65.6% against 65.7%).
7. **How much better than LRU?** On the Zipf runs, 8.2 points at c = 1,000 and 11.7 at c = 100; 2.3 at c = 5,000. Measure on your own traces.
8. **ARC against 2Q?** 2Q has fixed sizes for its queues; ARC adapts its split with p. Both resist scans.
9. **How would you make it concurrent?** A lock first; then shards by key hash, or CAR with reference bits.
10. **What does Belady's optimum tell you?** The best any policy could do with the future known: 67.0% on the Zipf run; ARC closed 42% of LRU's gap to it.

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the library's incident log.

1. **"The hit ratio drops every night at 2 a.m."** A batch job scans the data. With LRU, switch to ARC or 2Q; with ARC, check the scan's keys aren't being read twice (that would move them to T2).
2. **"Memory use is higher than the cache size suggests."** The ghost lists: up to c keys without values. Count keys in the size budget, or cap the ghosts lower.
3. **"p is always 0."** No B1 ghost hits: either the workload has no reuse at recency distance, or ghosts are not being recorded (bug 11).
4. **"ARC is no better than LRU on our trace."** Loops or uniform access; compare with Belady's optimum to see whether any policy could do better, then consider a bigger cache.
5. **"Throughput falls under many threads."** The single lock; shard it, or move to a CLOCK variant.
6. **"A key returns an old value after an update."** A `put` on a resident key didn't replace the value (bug 2), or an update went to the database without invalidating the cache.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the librarian's card, kept in her pocket.

- T1: seen once; T2: seen twice or more; B1, B2: ghosts of each; p: T1's target.
- Hit: move to T2. B1 hit: p up, key to T2. B2 hit: p down, key to T2. New: into T1.
- REPLACE: from T1 if |T1| > p (or = p on a B2 hit), else from T2; LRU end; keep the key as a ghost.
- Bounds: |T1| + |T2| ≤ c, |L1| ≤ c, directory ≤ 2c.
- Beats LRU on Zipf and scans; no help on loops; no knob.
- Practice: [Day 84 practice problems](day-84-practice-problems.md).
