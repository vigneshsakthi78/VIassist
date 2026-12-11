# Day 85: Design a W-TinyLFU cache (a small LRU window that every new key enters, a main area split into probation and protected, and an admission filter that lets a key leaving the window into a full main area only if a count-min sketch of 4-bit counters says it was seen more often than the entry it would evict; the counters are halved every 10c additions so old popularity fades; on a loop of 1,200 keys in a cache of 1,000 it hit 74.7% where LRU and ARC hit 0.0%, at about 89–109 ns a request against 43–46 ns for a `LinkedHashMap` LRU)

**Goal:**
- Design a **W-TinyLFU cache** (Einziger, Friedman and Manes, "TinyLFU: A Highly Efficient Cache Admission Policy", 2017, as I know it): `get(k)`, `put(k, v)`, `remove(k)` and `size()`, with capacity c entries.
- Get the details right:
  - **Three LRU segments:** the window (1% of c, at least 1), probation and protected (protected at most 80% of the main area, main = c − window).
  - **Every new key enters the window.** When the window overflows, its oldest entry is the **candidate**.
  - **Admission:** if the main area has room, the candidate goes to probation. If not, the **victim** is probation's oldest entry, and the candidate replaces it only if its estimated frequency is **strictly greater**; otherwise the candidate is dropped.
  - **Promotion:** a hit in probation moves the key to protected; if protected is then over its share, its oldest entry goes back to probation.
  - **The sketch:** a count-min sketch, 4 rows of 4-bit counters (capped at 15), 16 counters packed in a `long`, about one `long` per entry. Every `get` and `put` adds 1 for the key; after 10c additions every counter is halved.
- Know what interviewers probe: why admission is a different question from eviction, why the window exists, why counters are 4 bits and why they are halved, why a tie keeps the victim, what count-min overestimates, how this compares with LRU, LFU and ARC, and where it loses.
- Ready for: "Design a cache that beats LRU on real traffic", "How does Caffeine decide what to keep?", "LFU without the memory of LFU", "Why does a scan not flush your cache?", "What is a count-min sketch for in a cache?".

**Run:** `java TinyLab.java` on JDK 21 (about 30 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, and the experiments). The timed part: `javac TinyLab.java TinyTimed.java && java TinyTimed` (about 4 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `TinyLab` printed the same output on 6 runs (md5 `eb09c454`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks a capacity of 1, 2, 3, 5, 8, 20 or 150 and c + 1 to 4c keys, and makes 1 to 300 steps (1 to 3,000 when c = 150): a `get` (60% of steps; after a miss, a `put` 80% of the time), a `put` (35%) or a `remove` (5%).
  - **The model** is a second W-TinyLFU written separately on `ArrayList`s (index 0 = LRU) with its counters in a plain `int[4][width]`, no bit packing, so a packing, capping or halving mistake can't hide in both. It uses the same hash function, so it doesn't check hash quality; tests 7 and 12 do that on their own.
  - **Checked after every step:** the three segments, in order; every resident value; the estimate of every key against the model's; the count of additions; and the invariants (segment limits, no key in two segments).
  - 2,000 runs made 691,007 steps (414,670 gets, 443,244 puts, 34,475 removes), and in 1,595 of them the sketch halved at least once.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **The window is a fixed 1%.** Caffeine, as I know it, moves the split between window and main by hill climbing on the hit ratio; that is exactly what would help the "moving hot set" run, where this version loses to LRU (section 6, decision 12, and section 11).
  - **No doorkeeper.** The paper puts a Bloom filter in front of the sketch so keys seen once don't take counters, as I know it; here every key goes to the sketch.
  - **A miss followed by a `put` counts the key twice** (once in `get`, once in `put`). It keeps the code symmetric; it also means a one-time scan key has an estimate of 2, not 1, which matters in test 9.
  - **One entry = one unit of capacity**, and **not thread-safe**: one lock around it is the simple answer (section 10).
- **Things I changed after a run:**
  - **The first sketch was too narrow:** c counters per row. In test 9 a hot key with an estimate of 4 lost its contest to a scan key whose counters had collided up to 6. Rows are now 4 × (c rounded up to a power of two) wide, about one `long` (16 counters) per entry in all, which is how Caffeine sizes its table as I know it.
  - **Test 6 expected the wrong lists:** I forgot that `get(1)` promotes key 1 from probation to protected. The expected value is now "W[5] P[2] S[1]", traced in section 9.
  - **Test 8 first measured estimates on a 16-wide sketch** and got 7 instead of 4 from collisions; it now calls `reset()` on a wide sketch, and sets two neighbouring counters by hand (8 and 3) to check that halving gives 4 and 1 and no bit leaks across.
  - **Test 9 first claimed all 50 hot keys survive a scan.** 49 did. Key 49 was the last key of each round, so it was still in the window, where hits don't promote; the scan pushed it into probation, the sketch then halved (its estimate fell from 4 to 2), and a scan key with an estimate of 3 (2 from its miss and put, 1 from a collision) beat it. The test now checks the state before the scan ("W[49] P[] S: 49 keys") and that all 49 keys in protected survive. This is real behaviour, not a test artefact: a key that has just entered is only as safe as its count.
  - **The count of runs that halved was first a guess** (runs with more than 5c steps, 1,735); the sketch now counts its own halvings, and 1,595 runs really halved.
  - **Two planted bugs survived the first suite** ("halving forgets the mask" and "the estimate is the largest counter"), because only the old test 9 had caught them by accident. Test 8 now checks the mask directly, and test 12 now also asks that at least 90% of keys are estimated exactly: the real sketch got 2,300 of 2,425 exact; taking the largest counter got 158.
- **What the runs showed:**
  - **Zipf 0.9 over 20,000 keys, cache of 1,000:** LRU 47.6%, ARC 55.8%, W-TinyLFU 56.9%, the offline optimum 67.0%. W-TinyLFU closed 48% of LRU's gap; only 16.6% of candidates were admitted.
  - **The same with scans:** 42.5% against ARC's 41.9% and LRU's 34.9%.
  - **A loop over 1,200 keys:** LRU 0.0%, ARC 0.0%, W-TinyLFU 74.7%, optimum 82.5%. Rejecting newcomers keeps most of the loop resident, which no recency policy can do.
  - **1,500 hot keys that move every 50,000 requests:** W-TinyLFU 60.3% against LRU's 65.7%: it loses 5.4 points, because the new hot keys have to out-count the old ones first.
  - **Zipf and a loop, alternating:** 35.6% against ARC's 27.8%.
  - **Timed:** 89–109 ns a request for W-TinyLFU, 84–96 ns for ARC and 43–46 ns for an LRU `LinkedHashMap` (67.6%, 66.3% and 60.4% hits).
- It builds on Day 84 (ARC, whose code and workloads are reused here unchanged), Day 10 (LRU and LFU caches), Day 76 (a count-min sketch) and Day 3 of system design (caching).

---

## 1. Words you need today
> **In one line:** admission, eviction, window, probation, protected, candidate, victim, count-min sketch, aging.
>
> **Picture:** a club with a small lobby, a waiting room and a members' lounge. Everyone walks into the lobby. When the lobby is full, the person who has waited longest asks for a seat in the waiting room, and the doorman checks his tally book: you get in only if you have been here more often than the person you would replace.

- **Eviction:** which resident entry leaves. **Admission:** whether a new entry gets in at all. LRU and ARC always admit; TinyLFU may refuse.
- **Window:** a small LRU every new key enters first, so a burst of new keys gets a few hits before it is judged.
- **Probation / protected:** the two parts of the main area, a segmented LRU (SLRU). Probation holds keys seen once in the main area; a hit there promotes to protected.
- **Candidate:** the window's oldest entry when the window overflows. **Victim:** probation's oldest entry, the one the candidate would replace.
- **Count-min sketch:** d rows of counters; a key adds 1 to one counter per row, chosen by a hash; the estimate is the smallest of its d counters. It can overcount (collisions), never undercount, until counters are capped or halved.
- **Aging (reset):** halving every counter after a sample of additions, so the sketch reflects the recent past.
- **Hit ratio, scan, Belady's optimum:** as on Day 84.

## 2. Requirements
> **In one line:** a fixed-size cache with O(1) operations that keeps frequently used keys against scans and loops, using a few bytes per entry for frequency.
>
> **Picture:** the club's promise: "a crowd that comes once doesn't push the regulars out of the lounge."

- **Functional:** `get(k)` returns the value or `null`; `put(k, v)`; `remove(k)`; `size()`; counts of hits, misses, admitted and rejected candidates.
- **Guarantees:**
  - **Refuses** a capacity under 1 and `null` values (test 1).
  - **Hits** return the value; misses return `null`; both are counted (test 2).
  - **New keys enter the window;** the window's oldest goes to probation while the main area has room (test 3).
  - **Promotion and demotion:** a probation hit moves to protected; protected over 80% of main sends its oldest back to probation (test 4).
  - **Admission:** a candidate with a higher estimate replaces probation's oldest (test 5); one with an equal or lower estimate is dropped (test 6).
  - **The sketch:** a counter stops at 15 without spilling into its neighbour (test 7); `reset()` halves every counter and the count of additions, and runs at 10c additions (test 8); before the first halving no key is undercounted and at least 90% are exact (test 12).
  - **Scan resistance:** the 49 hot keys in protected survive a scan of 1,000 one-time keys; an LRU keeps none of the 50 (test 9).
  - **Invariants** hold over 20,000 random requests (test 10).
  - **A put on a resident key** replaces its value; `remove` forgets the key (test 11).
- **Not required:** thread safety beyond a lock, sizes in bytes, expiry by time, an adaptive window.

## 3. Entities and responsibilities
> **In one line:** a sketch class, a cache class with three ordered maps, a literal model to check them, and Day 84's ARC for comparison.
>
> **Picture:** the lobby, the waiting room, the lounge, and the doorman's tally book.

- **`Sketch`:** `table` (a `long[]`, 16 four-bit counters each), `width` (counters per row, a power of two), `sample` (10c), `additions`, `resets`. `increment(k)`, `estimate(k)`, `reset()`.
- **`TinyLfuCache<K, V>`:** `window`, `probation` and `prot` (`LinkedHashMap<K, V>` in insertion order, so the first key is the LRU one), the three limits, the sketch and the counters. `get`, `put`, `demote`, `evictFromWindow`, `remove`.
- **`Model`:** the same rules on `ArrayList`s and an `int[4][width]`, written separately, used only by the random runs.
- **`check`:** the invariants. **`suite`, `randomRun`, `experiments`:** the tests, the model check and the hit-ratio runs.
- **`ArcCache`:** Day 84's ARC, copied unchanged, with Day 84's LRU and Belady's optimum, for the comparison.

## 4. The flow
> **In one line:** every request counts in the sketch; hits move within their segment or up; a new key goes to the window; the window's overflow is judged at the door of the main area.
>
> **Picture:** the doorman's flowchart.

1. **Every `get` and every `put`** adds 1 to the key's four counters (each below 15). If any counter rose, `additions` goes up; at 10c it halves everything.
2. **A `get` hit in the window:** move to the window's MRU end. **In probation:** move to protected's MRU end, then demote if protected is over its limit. **In protected:** move to its MRU end. **A miss:** return `null`.
3. **A `put` on a resident key:** replace the value and treat it as a hit. **On a new key:** add it at the window's MRU end; if the window is over its limit, evict from the window.
4. **Evict from the window:** take the window's oldest entry, the candidate.
   - **The main area has room:** the candidate goes to probation's MRU end. No contest.
   - **Otherwise:** the victim is probation's oldest entry. If estimate(candidate) > estimate(victim), the victim leaves and the candidate joins probation's MRU end (admitted); otherwise the candidate leaves (rejected).
5. **Demote:** while protected is over 80% of main, its oldest entry moves to probation's MRU end.

## 5. APIs
> **In one line:** a small map-like surface; the segments and the sketch are visible for tests only.
>
> **Picture:** the front desk's four buttons.

- `TinyLfuCache(int c)`: throws `IllegalArgumentException` for c < 1. Window = max(1, c / 100), main = c − window, protected limit = main × 8 / 10 (integer division).
- `V get(K k)`: the value or `null`; counts a hit or a miss.
- `void put(K k, V v)`: throws `NullPointerException` for a `null` value (a `null` would look like a miss).
- `boolean remove(K k)`: true if the key was resident. The sketch keeps its counts: frequency is about the key, not the entry.
- `int size()`: window + probation + protected.
- `String lists()`: "W[..] P[..] S[..]", LRU first, for tests.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one of the first eleven, and the twelfth is the one this version gets wrong on purpose.
>
> **Picture:** the doorman's rules, each written after a regular was turned away.

1. **A probation hit promotes to protected.** It is what lets a key prove itself once it is in the main area, and protected is never a source of victims. Leaving hits in probation broke 3 tests and 1,370 of 2,000 random runs.
2. **A tie keeps the victim.** The victim is already resident and has earned its place at least once; admitting on a tie lets a stream of one-time keys churn probation, since many of them tie with a cold victim (1 test, 1,579 runs).
3. **Admission can say no.** Admitting every candidate turns the design into a plain LRU-plus-SLRU and loses the loop result (1 test, 1,612 runs).
4. **Counters are halved every 10c additions.** Without aging every counter saturates at 15 and nothing can tell old popularity from new: an estimate of 8 where the model had 4 after 72 steps (1 test, 1,595 runs).
5. **Counters stop at 15.** Four bits hold 0 to 15; adding past 15 carries into the neighbouring counter, which then reads a count it never had (1 test, 713 runs).
6. **Halving masks off the carried bit.** Shifting a whole `long` right by 1 moves each counter's low bit into the top of the counter below it; `& 0x7777…` clears it. Without the mask, counters 8 and 3 halve to 12 and 1 instead of 4 and 1 (1 test, 1,142 runs).
7. **The estimate is the smallest counter.** Every counter of a key is at least its true count; the smallest is the one with the fewest collisions. The largest got 158 of 2,425 keys exact against 2,300 (1 test, 1,908 runs).
8. **A `get` miss counts.** The point is to know how often a key is asked for, not how often it was found; a key that keeps missing must be able to win admission. Not counting misses: 1 test, 1,998 runs.
9. **Protected overflow demotes, not evicts.** A protected key that has gone cold gets one more chance in probation (1 test, 1,425 runs).
10. **The victim is probation's oldest entry.** The newest is the key that was just admitted; contesting it means a newcomer is judged against another newcomer while cold keys sit untouched (1 test, 1,159 runs).
11. **The window gives up its oldest entry, and a `put` on a resident key stores the new value.** Taking the newest ejected the key just inserted (6 tests, 1,995 runs); keeping the old value served stale data (1 test, 1,803 runs).
12. **A fixed 1% window (the simplification).** A small window favours frequency; on the moving hot set that cost 5.4 points against LRU, because each new hot key has to out-count an old one in a halving sketch. Caffeine, as I know it, sizes the window by hill climbing; that is the first follow-up (section 11).

## 7. The full program
> **In one line:** the sketch, the cache, the literal model, the checker, the tests, the random runs, Day 84's ARC and the experiments, in one file.
>
> **Picture:** the whole club, with the inspector's notebook and the visitor statistics.

```java
import java.util.*;
import java.util.function.Supplier;

public class TinyLab {
    static String BUG = "";                                                      // the planted bug for a mutant run ("" = the real design)
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }

    // ---------- the frequency sketch: count-min, depth 4, 4-bit counters packed 16 to a long ----------
    static final class Sketch {
        final long[] table; final int width, sample; int additions, resets;              // width counters per row (a power of two); halve everything after `sample` additions
        Sketch(int c) { int w = 4; while (w < c) w <<= 1; width = 4 * w; table = new long[4 * width / 16]; sample = 10 * c; }   // 4 rows of 4 x c counters: 16 per entry
        static int mix(int h) { h ^= h >>> 16; h *= 0x45d9f3b; h ^= h >>> 16; return h; }
        int index(int hash, int row) { int h = mix(hash + row * 0x9E3779B9); return row * width + (h & (width - 1)); }   // counter number in [0, 4 * width)
        int counter(int g) { return (int) ((table[g >>> 4] >>> ((g & 15) << 2)) & 0xF); }
        int estimate(Object k) { int h = k.hashCode(), m = Integer.MAX_VALUE;
            for (int r = 0; r < 4; r++) { int v = counter(index(h, r)); m = bug("the estimate is the largest counter") ? (m == Integer.MAX_VALUE ? v : Math.max(m, v)) : Math.min(m, v); }
            return m; }
        void increment(Object k) {
            int h = k.hashCode(); boolean added = false;
            for (int r = 0; r < 4; r++) { int g = index(h, r);
                if (counter(g) < 15 || bug("counters are not capped at 15")) { table[g >>> 4] += 1L << ((g & 15) << 2); added = true; } }
            if (added && ++additions >= sample && !bug("the sketch is never halved")) reset();
        }
        void reset() {                                                           // age every counter: halve it (dropping the low bit), and halve the count of additions
            for (int i = 0; i < table.length; i++) table[i] = bug("halving forgets the mask") ? table[i] >>> 1 : (table[i] >>> 1) & 0x7777_7777_7777_7777L;
            additions >>>= 1; resets++;
        }
    }

    // ---------- the cache: a window LRU, then a segmented LRU (probation, protected) behind an admission filter ----------
    static final class TinyLfuCache<K, V> {
        final int c, windowMax, mainMax, protectedMax; final Sketch sketch;
        final LinkedHashMap<K, V> window = new LinkedHashMap<>(), probation = new LinkedHashMap<>(), prot = new LinkedHashMap<>();   // eldest (LRU) first
        long hits, misses, admitted, rejected;
        TinyLfuCache(int c) {
            if (c < 1) throw new IllegalArgumentException("capacity " + c);
            this.c = c; windowMax = Math.max(1, c / 100); mainMax = c - windowMax; protectedMax = mainMax * 8 / 10; sketch = new Sketch(c);
        }
        V get(K k) {
            if (!bug("a get miss is not counted") || window.containsKey(k) || probation.containsKey(k) || prot.containsKey(k)) sketch.increment(k);
            V v = window.get(k);
            if (v != null) { hits++; window.remove(k); window.put(k, v); return v; }
            v = probation.get(k);
            if (v != null) { hits++; probation.remove(k); if (bug("a probation hit stays in probation")) probation.put(k, v); else { prot.put(k, v); demote(); } return v; }
            v = prot.get(k);
            if (v != null) { hits++; prot.remove(k); prot.put(k, v); return v; }
            misses++; return null;
        }
        void put(K k, V v) {
            if (v == null) throw new NullPointerException("null value");
            sketch.increment(k);
            V keep = null; boolean resident = true;
            if (window.containsKey(k)) { keep = window.remove(k); window.put(k, pick(keep, v)); }
            else if (probation.containsKey(k)) { keep = probation.remove(k); prot.put(k, pick(keep, v)); demote(); }
            else if (prot.containsKey(k)) { keep = prot.remove(k); prot.put(k, pick(keep, v)); }
            else resident = false;
            if (resident) return;
            window.put(k, v);
            if (window.size() > windowMax) evictFromWindow();
        }
        V pick(V old, V v) { return bug("a put on a resident key keeps the old value") ? old : v; }
        void demote() {                                                          // protected over its share: its LRU entry goes back to probation
            if (prot.size() > protectedMax) { K e = eldest(prot); V ev = prot.remove(e); if (!bug("protected overflow evicts instead of demoting")) probation.put(e, ev); }
        }
        void evictFromWindow() {
            K cand = bug("the window gives up its newest entry") ? newest(window) : eldest(window); V cv = window.remove(cand);
            if (probation.size() + prot.size() < mainMax) { probation.put(cand, cv); return; }   // room in the main area: no contest
            if (mainMax == 0) { rejected++; return; }
            K victim = bug("the victim is probation's newest entry") ? newest(probation) : eldest(probation);
            int cf = sketch.estimate(cand), vf = sketch.estimate(victim);
            boolean admit = bug("a tie admits the candidate") ? cf >= vf : cf > vf;
            if (bug("every candidate is admitted")) admit = true;
            if (admit) { probation.remove(victim); probation.put(cand, cv); admitted++; } else rejected++;
        }
        boolean remove(K k) { return window.remove(k) != null | probation.remove(k) != null | prot.remove(k) != null; }
        int size() { return window.size() + probation.size() + prot.size(); }
        static <K> K eldest(LinkedHashMap<K, ?> m) { return m.keySet().iterator().next(); }
        static <K> K newest(LinkedHashMap<K, ?> m) { K last = null; for (K k : m.keySet()) last = k; return last; }
        String lists() { return "W" + window.keySet() + " P" + probation.keySet() + " S" + prot.keySet(); }
    }

    // ---------- the model: the same rules on ArrayLists (index 0 = LRU) and plain int counters ----------
    static final class Model {
        final int c, wMax, mMax, sMax, width, sample; final int[][] cnt; int adds;
        final List<Integer> w = new ArrayList<>(), p = new ArrayList<>(), s = new ArrayList<>(); final Map<Integer, Integer> val = new HashMap<>();
        Model(int c) { this.c = c; wMax = Math.max(1, c / 100); mMax = c - wMax; sMax = mMax * 8 / 10; int x = 4; while (x < c) x *= 2; width = 4 * x; cnt = new int[4][width]; sample = 10 * c; }
        int col(int k, int row) { int h = Sketch.mix(Integer.hashCode(k) + row * 0x9E3779B9); return h & (width - 1); }
        int est(int k) { int m = 99; for (int r = 0; r < 4; r++) m = Math.min(m, cnt[r][col(k, r)]); return m; }
        void inc(int k) { boolean any = false; for (int r = 0; r < 4; r++) if (cnt[r][col(k, r)] < 15) { cnt[r][col(k, r)]++; any = true; }
            if (any) { adds++; if (adds >= sample) { for (int[] row : cnt) for (int j = 0; j < width; j++) row[j] /= 2; adds /= 2; } } }
        boolean resident(int k) { return w.contains(k) || p.contains(k) || s.contains(k); }
        Integer get(int k) {
            inc(k);
            if (w.contains(k)) { w.remove((Integer) k); w.add(k); return val.get(k); }
            if (p.contains(k)) { p.remove((Integer) k); s.add(k); if (s.size() > sMax) p.add(s.remove(0)); return val.get(k); }
            if (s.contains(k)) { s.remove((Integer) k); s.add(k); return val.get(k); }
            return null;
        }
        void put(int k, int v) {
            inc(k);
            if (resident(k)) { val.put(k, v);
                if (w.contains(k)) { w.remove((Integer) k); w.add(k); }
                else if (p.contains(k)) { p.remove((Integer) k); s.add(k); if (s.size() > sMax) p.add(s.remove(0)); }
                else { s.remove((Integer) k); s.add(k); } return; }
            w.add(k); val.put(k, v);
            if (w.size() > wMax) { int cand = w.remove(0);
                if (p.size() + s.size() < mMax) p.add(cand);
                else if (mMax == 0 || est(cand) <= est(p.get(0))) val.remove(cand);
                else { val.remove(p.remove(0)); p.add(cand); } }
        }
        void remove(int k) { w.remove((Integer) k); p.remove((Integer) k); s.remove((Integer) k); val.remove(k); }
        String lists() { return "W" + w + " P" + p + " S" + s; }
    }
    static String check(TinyLfuCache<Integer, ?> a) {
        if (a.window.size() > a.windowMax) return "window " + a.window.size() + " > " + a.windowMax;
        if (a.probation.size() + a.prot.size() > a.mainMax) return "main " + (a.probation.size() + a.prot.size()) + " > " + a.mainMax;
        if (a.prot.size() > a.protectedMax) return "protected " + a.prot.size() + " > " + a.protectedMax;
        Set<Integer> all = new HashSet<>(); for (Map<Integer, ?> m : List.of(a.window, a.probation, a.prot)) for (int k : m.keySet()) if (!all.add(k)) return "key " + k + " in two segments";
        return null;
    }

    // ---------- the tests ----------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String got; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName() + ": " + e.getMessage(); }
        if (got == null) passed++; else failed++; if (!quiet) System.out.println("  " + (got == null ? "PASS " : "FAIL ") + name + (got == null ? "" : "  got: " + got));
    }
    static String want(TinyLfuCache<Integer, String> a, String lists) { String e = check(a); return e != null ? e : a.lists().equals(lists) ? null : a.lists() + ", want " + lists; }
    static void put(TinyLfuCache<Integer, String> a, int... ks) { for (int k : ks) a.put(k, "v" + k); }
    static void get(TinyLfuCache<Integer, String> a, int... ks) { for (int k : ks) a.get(k); }
    static <K, V> LinkedHashMap<K, V> lru(int c) { return new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > c; } }; }
    static void suite() {
        test("1. capacity 0 and null values are refused", () -> {
            boolean a = false, b = false; try { new TinyLfuCache<Integer, String>(0); } catch (IllegalArgumentException e) { a = true; }
            try { new TinyLfuCache<Integer, String>(2).put(1, null); } catch (NullPointerException e) { b = true; } return a && b ? null : "capacity 0 " + a + ", null " + b; });
        test("2. hits return the value; misses return null; both are counted", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(5); put(a, 1, 2);
            String x = a.get(1), y = a.get(3); return "v1".equals(x) && y == null && a.hits == 1 && a.misses == 1 ? null : x + " " + y + " hits " + a.hits + " misses " + a.misses; });
        test("3. a new key enters the window; the window's oldest moves to probation while the main area has room", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(5);
            put(a, 1, 2, 3); return want(a, "W[3] P[1, 2] S[]"); });
        test("4. a probation hit moves to protected; protected over 80% of main demotes its oldest to probation", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(5);
            put(a, 1, 2, 3, 4, 5); get(a, 1, 2, 3, 4); return want(a, "W[5] P[1] S[2, 3, 4]"); });
        test("5. admission: a candidate seen more often than probation's oldest replaces it", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(3);
            put(a, 1, 2); get(a, 3, 3); put(a, 3, 4); return want(a, "W[4] P[2, 3] S[]"); });
        test("6. admission: a candidate seen no more often than the victim is dropped (a tie keeps the victim)", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(3);
            put(a, 1, 2, 3, 4); String e = want(a, "W[4] P[1, 2] S[]"); if (e != null) return e; get(a, 1); put(a, 5); return want(a, "W[5] P[2] S[1]"); });
        test("7. a counter stops at 15 and doesn't spill into its neighbour", () -> { Sketch s = new Sketch(1_000);
            for (int i = 0; i < 40; i++) s.increment(7); int e = s.estimate(7), other = 0; for (int k = 0; k < 64; k++) if (k != 7) other = Math.max(other, s.estimate(k));
            return e == 15 && other == 0 ? null : "estimate " + e + ", largest other " + other; });
        test("8. reset() halves every counter (no bit leaks from its neighbour) and the count of additions, and runs when the count reaches 10c", () -> { Sketch s = new Sketch(1_000);
            Sketch w = new Sketch(1); w.table[0] = 0x38L; w.reset(); if (w.counter(0) != 4 || w.counter(1) != 1) return "counters 8, 3 halved to " + w.counter(0) + ", " + w.counter(1);
            for (int i = 0; i < 9; i++) s.increment(1); for (int i = 0; i < 5; i++) s.increment(2); s.reset(); int e1 = s.estimate(1), e2 = s.estimate(2), n1 = s.additions;
            Sketch t = new Sketch(16); int prev = 0, max = 0; boolean halved = false;
            for (int i = 0; i < 400; i++) { t.increment(10_000 + i); if (t.additions < prev) halved = true; prev = t.additions; max = Math.max(max, t.additions); }
            return e1 == 4 && e2 == 2 && n1 == 7 && halved && max == 159 ? null : "estimates " + e1 + " " + e2 + ", additions " + n1 + ", halved " + halved + ", largest count " + max; });
        test("9. scan resistance: the 49 hot keys in protected survive a scan of 1,000 one-time keys (an LRU loses all 50)", () -> {
            TinyLfuCache<Integer, String> a = new TinyLfuCache<>(100); LinkedHashMap<Integer, String> l = lru(100);
            for (int round = 0; round < 3; round++) for (int k = 0; k < 50; k++) { if (a.get(k) == null) a.put(k, "h"); if (l.get(k) == null) l.put(k, "h"); }
            String before = a.lists().replaceAll("S\\[.*", "") + "S: " + a.prot.size() + " keys";   // key 49 is still in the window: hits there don't promote
            for (int k = 1_000; k < 2_000; k++) { if (a.get(k) == null) a.put(k, "s"); if (l.get(k) == null) l.put(k, "s"); }
            int ah = 0, lh = 0; for (int k = 0; k < 50; k++) { if (a.prot.containsKey(k)) ah++; if (l.containsKey(k)) lh++; }
            return before.equals("W[49] P[] S: 49 keys") && ah == 49 && lh == 0 && check(a) == null ? null : before + "; protected kept " + ah + ", LRU " + lh + ", " + check(a); });
        test("10. the invariants hold over 20,000 random requests (c = 10, 40 keys)", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(10); Random r = new Random(85);
            for (int i = 0; i < 20_000; i++) { int k = r.nextInt(40); if (a.get(k) == null) a.put(k, "v"); String e = check(a); if (e != null) return "request " + i + ": " + e; }
            return a.size() == 10 ? null : "size " + a.size(); });
        test("11. a put on a resident key replaces its value; remove forgets the key", () -> { TinyLfuCache<Integer, String> a = new TinyLfuCache<>(5); put(a, 1, 2, 3); a.put(1, "new");
            String e = want(a, "W[3] P[2] S[1]"); if (e != null) return e; if (!"new".equals(a.get(1))) return "value " + a.get(1);
            boolean r1 = a.remove(1), r2 = a.remove(9); return r1 && !r2 && a.size() == 2 ? null : r1 + " " + r2 + " size " + a.size(); });
        test("12. before the first halving the estimate never undercounts, and is exact for at least 90% of keys, over 5,000 random increments", () -> { Sketch s = new Sketch(1_000); Random r = new Random(12); Map<Integer, Integer> truth = new HashMap<>();
            for (int i = 0; i < 5_000; i++) { int k = r.nextInt(3_000); s.increment(k); truth.merge(k, 1, Integer::sum); }
            int over = 0; for (var e : truth.entrySet()) { int est = s.estimate(e.getKey()), t = Math.min(15, e.getValue()); if (est < t) return "key " + e.getKey() + ": estimate " + est + " < " + t; if (est > t) over++; }
            return over * 10 <= truth.size() ? null : over + " of " + truth.size() + " keys overcounted"; });
    }
    static int failsOf(String mutant) { BUG = mutant; quiet = true; int f0 = failed, p0 = passed; suite(); int f = failed - f0; failed = f0; passed = p0; quiet = false; BUG = ""; return f; }
    static final String[] MUTANTS = { "a probation hit stays in probation", "a tie admits the candidate", "every candidate is admitted", "the sketch is never halved",
        "counters are not capped at 15", "halving forgets the mask", "the estimate is the largest counter", "a get miss is not counted",
        "protected overflow evicts instead of demoting", "the victim is probation's newest entry", "the window gives up its newest entry", "a put on a resident key keeps the old value" };

    // ---------- the model check: the cache against the model, segment by segment ----------
    static String randomRun(long seed, long[] st) {
        Random r = new Random(seed); int[] cs = { 1, 2, 3, 5, 8, 20, 150 }; int c = cs[r.nextInt(cs.length)], keys = c + 1 + r.nextInt(3 * c);
        TinyLfuCache<Integer, Integer> a = new TinyLfuCache<>(c); Model m = new Model(c); int steps = 1 + r.nextInt(c == 150 ? 3_000 : 300);
        try {
            for (int step = 0; step < steps; step++) {
                st[0]++; int op = r.nextInt(20), k = r.nextInt(keys);
                if (op < 12) { Integer x = a.get(k), y = m.get(k); if (!Objects.equals(x, y)) return "step " + step + ": get " + k + " = " + x + ", want " + y; st[1]++;
                    if (x == null && r.nextInt(10) < 8) { int v = r.nextInt(1000); a.put(k, v); m.put(k, v); st[2]++; } }
                else if (op < 19) { int v = r.nextInt(1000); a.put(k, v); m.put(k, v); st[2]++; }
                else { a.remove(k); m.remove(k); st[3]++; }
                String e = check(a); if (e != null) return "step " + step + ": " + e;
                if (!a.lists().equals(m.lists())) return "step " + step + ": " + a.lists() + ", want " + m.lists();
                for (int q = 0; q < keys; q++) if (a.sketch.estimate(q) != m.est(q)) return "step " + step + ": estimate of " + q + " " + a.sketch.estimate(q) + ", want " + m.est(q);
                if (a.sketch.additions != m.adds) return "step " + step + ": additions " + a.sketch.additions + ", want " + m.adds;
            }
            st[4] += a.sketch.resets > 0 ? 1 : 0;
        } catch (RuntimeException ex) { return ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = randomRun(sd, st[sd]); return res; }

    // ---------- ARC, as written on Day 84 (its bug switches are never set here) ----------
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


    // ---------- experiments: hit ratios of LRU, ARC, W-TinyLFU and Belady's offline optimum ----------
    static int[] zipf(Random r, int n, int keys, double s) {
        double[] cum = new double[keys]; double t = 0; for (int i = 0; i < keys; i++) { t += 1 / Math.pow(i + 1, s); cum[i] = t; }
        int[] out = new int[n]; for (int i = 0; i < n; i++) { int j = Arrays.binarySearch(cum, r.nextDouble() * t); out[i] = j < 0 ? -j - 1 : j; } return out;
    }
    static double lruRatio(int[] req, int c) { LinkedHashMap<Integer, Boolean> l = lru(c); long h = 0; for (int k : req) { if (l.get(k) != null) h++; else l.put(k, true); } return 100.0 * h / req.length; }
    static double arcRatio(int[] req, int c) { ArcCache<Integer, Boolean> a = new ArcCache<>(c); for (int k : req) if (a.get(k) == null) a.put(k, true); return 100.0 * a.hits / req.length; }
    static double[] tinyRatio(int[] req, int c) { TinyLfuCache<Integer, Boolean> a = new TinyLfuCache<>(c); for (int k : req) if (a.get(k) == null) a.put(k, true);
        return new double[] { 100.0 * a.hits / req.length, 100.0 * a.admitted / Math.max(1, a.admitted + a.rejected) }; }
    static double optRatio(int[] req, int c) {                                   // Belady: on a miss with a full cache, evict the key used furthest in the future
        int n = req.length; int[] next = new int[n]; Map<Integer, Integer> last = new HashMap<>();
        for (int i = n - 1; i >= 0; i--) { Integer j = last.get(req[i]); next[i] = j == null ? Integer.MAX_VALUE : j; last.put(req[i], i); }
        TreeMap<Long, Integer> byNext = new TreeMap<>(); Map<Integer, Long> keyOf = new HashMap<>(); long h = 0;
        for (int i = 0; i < n; i++) {
            int k = req[i]; long nk = next[i] == Integer.MAX_VALUE ? (long) Integer.MAX_VALUE + k : next[i];
            Long old = keyOf.remove(k);
            if (old != null) { h++; byNext.remove(old); }
            else if (keyOf.size() == c) { Map.Entry<Long, Integer> far = byNext.pollLastEntry(); keyOf.remove(far.getValue()); }
            byNext.put(nk, k); keyOf.put(k, nk);
        }
        return 100.0 * h / n;
    }
    static void experiments() {
        int c = 1_000; Random r = new Random(84);                                // the same seed and workloads as Day 84
        int[] w1 = zipf(r, 300_000, 20_000, 0.9);
        int[] w2 = w1.clone(); int fresh = 1_000_000; for (int i = 10_000; i < w2.length; i += 20_000) for (int j = 0; j < 5_000 && i + j < w2.length; j++) w2[i + j] = fresh++;
        int[] w3 = new int[120_000]; for (int i = 0; i < w3.length; i++) w3[i] = i % 1_200;
        int[] w4 = new int[300_000]; for (int i = 0; i < w4.length; i++) w4[i] = (i / 50_000) * 10_000 + r.nextInt(1_500);
        int[] w5 = new int[300_000]; int[] z5 = zipf(r, 300_000, 20_000, 0.9); for (int i = 0; i < w5.length; i++) w5[i] = (i / 25_000) % 2 == 0 ? z5[i] : 500_000 + (i % 1_100);
        String[] names = { "Zipf 0.9 over 20,000 keys", "the same with a 5,000-key scan every 20,000", "a loop over 1,200 keys", "1,500 hot keys that move every 50,000", "Zipf and a 1,100-key loop, alternating every 25,000" };
        int[][] ws = { w1, w2, w3, w4, w5 };
        System.out.println("hit ratios, cache of 1,000 entries, every miss followed by a put (Day 84's workloads):");
        System.out.println("  workload                                              requests     LRU     ARC  W-TinyLFU    OPT   candidates admitted");
        for (int i = 0; i < ws.length; i++) { double[] t = tinyRatio(ws[i], c);
            System.out.printf("  %-52s %,9d  %5.1f%%  %5.1f%%   %5.1f%%   %5.1f%%   %5.1f%%%n", names[i], ws[i].length, lruRatio(ws[i], c), arcRatio(ws[i], c), t[0], optRatio(ws[i], c), t[1]); }
        int[] small = zipf(new Random(7), 200_000, 20_000, 0.9);
        System.out.println("Zipf 0.9 at other cache sizes (200,000 requests):");
        for (int cc : new int[] { 100, 500, 2_000, 5_000 }) System.out.printf("  c = %,5d: LRU %5.1f%%, ARC %5.1f%%, W-TinyLFU %5.1f%%, OPT %5.1f%%%n", cc, lruRatio(small, cc), arcRatio(small, cc), tinyRatio(small, cc)[0], optRatio(small, cc));
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][5]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd + ": " + res[sd]; }
            System.out.printf("  %-44s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first.length() > 90 ? first.substring(0, 90) + "..." : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][5]; String[] res = runs(st); long[] stats = new long[5]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 5; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (capacities 1, 2, 3, 5, 8, 20, 150; c+1 to 4c keys; gets, puts and removes): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (gets %,d, puts %,d, removes %,d); runs in which the sketch halved at least once: %,d%n", stats[0], stats[1], stats[2], stats[3], stats[4]);
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. capacity 0 and null values are refused
  PASS 2. hits return the value; misses return null; both are counted
  PASS 3. a new key enters the window; the window's oldest moves to probation while the main area has room
  PASS 4. a probation hit moves to protected; protected over 80% of main demotes its oldest to probation
  PASS 5. admission: a candidate seen more often than probation's oldest replaces it
  PASS 6. admission: a candidate seen no more often than the victim is dropped (a tie keeps the victim)
  PASS 7. a counter stops at 15 and doesn't spill into its neighbour
  PASS 8. reset() halves every counter (no bit leaks from its neighbour) and the count of additions, and runs when the count reaches 10c
  PASS 9. scan resistance: the 49 hot keys in protected survive a scan of 1,000 one-time keys (an LRU loses all 50)
  PASS 10. the invariants hold over 20,000 random requests (c = 10, 40 keys)
  PASS 11. a put on a resident key replaces its value; remove forgets the key
  PASS 12. before the first halving the estimate never undercounts, and is exact for at least 90% of keys, over 5,000 random increments
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  a probation hit stays in probation           killed by 3 tests | random runs: fails 1,370 of 2,000; first: seed 1: step 3: W[4] P[9, 12] S[], want W[4] P[9] S[12]
  a tie admits the candidate                   killed by 1 test  | random runs: fails 1,579 of 2,000; first: seed 1: step 14: W[8] P[1, 0, 2, 11] S[12, 6, 4], want W[8] P[9, 1, 0, 2] S[12, 6, 4]
  every candidate is admitted                  killed by 1 test  | random runs: fails 1,612 of 2,000; first: seed 1: step 14: W[8] P[1, 0, 2, 11] S[12, 6, 4], want W[8] P[9, 1, 0, 2] S[12, 6, 4]
  the sketch is never halved                   killed by 1 test  | random runs: fails 1,595 of 2,000; first: seed 1: step 72: estimate of 0 8, want 4
  counters are not capped at 15                killed by 1 test  | random runs: fails   713 of 2,000; first: seed 1: step 57: estimate of 1 0, want 3
  halving forgets the mask                     killed by 1 test  | random runs: fails 1,142 of 2,000; first: seed 1: step 175: estimate of 7 5, want 3
  the estimate is the largest counter          killed by 1 test  | random runs: fails 1,908 of 2,000; first: seed 1: step 0: estimate of 4 1, want 0
  a get miss is not counted                    killed by 1 test  | random runs: fails 1,998 of 2,000; first: seed 1: step 2: estimate of 4 1, want 2
  protected overflow evicts instead of demoting killed by 1 test  | random runs: fails 1,425 of 2,000; first: seed 1: step 20: W[8] P[0] S[4, 12, 2, 9, 1], want W[8] P[0, 6] S[4, 12, 2, 9, 1]
  the victim is probation's newest entry       killed by 1 test  | random runs: fails 1,159 of 2,000; first: seed 1: step 34: W[5] P[4, 12] S[2, 1, 9, 0, 6], want W[5] P[12, 10] S[2, 1, 9, 0, 6]
  the window gives up its newest entry         killed by 6 tests | random runs: fails 1,995 of 2,000; first: seed 1: step 1: W[12] P[9] S[], want W[9] P[12] S[]
  a put on a resident key keeps the old value  killed by 1 test  | random runs: fails 1,803 of 2,000; first: seed 1: step 9: get 12 = 904, want 302
  12/12 mutants killed
random runs (capacities 1, 2, 3, 5, 8, 20, 150; c+1 to 4c keys; gets, puts and removes): real design fails 0 of 2,000
  steps 691,007 (gets 414,670, puts 443,244, removes 34,475); runs in which the sketch halved at least once: 1,595
hit ratios, cache of 1,000 entries, every miss followed by a put (Day 84's workloads):
  workload                                              requests     LRU     ARC  W-TinyLFU    OPT   candidates admitted
  Zipf 0.9 over 20,000 keys                              300,000   47.6%   55.8%    56.9%    67.0%    16.6%
  the same with a 5,000-key scan every 20,000            300,000   34.9%   41.9%    42.5%    50.2%    13.9%
  a loop over 1,200 keys                                 120,000    0.0%    0.0%    74.7%    82.5%    35.6%
  1,500 hot keys that move every 50,000                  300,000   65.7%   65.6%    60.3%    87.6%    34.1%
  Zipf and a 1,100-key loop, alternating every 25,000    300,000   23.4%   27.8%    35.6%    75.3%    29.3%
Zipf 0.9 at other cache sizes (200,000 requests):
  c =   100: LRU  22.0%, ARC  33.7%, W-TinyLFU  33.9%, OPT  42.1%
  c =   500: LRU  38.7%, ARC  48.6%, W-TinyLFU  49.3%, OPT  59.0%
  c = 2,000: LRU  57.0%, ARC  63.1%, W-TinyLFU  64.4%, OPT  74.5%
  c = 5,000: LRU  71.5%, ARC  73.8%, W-TinyLFU  75.4%, OPT  84.1%
```

## 8. How the built-in pieces work inside
> **In one line:** `LinkedHashMap` gives O(1) ordered segments; a `long` gives sixteen 4-bit counters with shifts and masks.
>
> **Picture:** the tally book has sixteen tiny boxes per line, and the doorman can halve a whole line with one stroke.

- **Packing:** counter g lives in `table[g >>> 4]` at bit `(g & 15) << 2`. Reading is a shift and `& 0xF`; adding 1 is `+= 1L << shift`, safe only while the counter is below 15, which is why the cap matters.
- **Halving a `long` at once:** `(x >>> 1) & 0x7777_7777_7777_7777L` halves all 16 counters in one step; each nibble's top bit is cleared, removing the bit that slid in from the next counter up.
- **Indexing:** `mix(hash + row × 0x9E3779B9)`, a few shifts and one multiply, then `& (width − 1)`, which is why the width is a power of two. Mixing matters: `Integer.hashCode` is the value itself, so without it consecutive keys would land in consecutive counters in every row and always collide together.
- **Sizes:** for c = 10,000 the rows are 65,536 counters wide, 16,384 `long`s, 128 KB in all, about 13 bytes per entry; an LFU with an exact counter per key would also need to remember evicted keys to do the same job.
- **`LinkedHashMap` in insertion order:** as on Day 84, `remove` then `put` moves a key to the MRU end, and `keySet().iterator().next()` is the LRU end.
- **`newest`** (used only by two planted bugs) walks the whole map, O(n); the real design never calls it.
- **`Integer` caching:** keys above 127 are separate objects, so the timed program boxes every key once before timing.

## 9. Dry run of three tests
> **In one line:** follow the three segments and the counts by hand.
>
> **Picture:** the doorman's working on the back of a ticket.

- **Test 4, promotion and demotion (c = 5: window 1, main 4, protected limit 3):** puts 1 to 5: each new key pushes the window's previous key into probation while main has room: "W[5] P[1, 2, 3, 4] S[]". `get` 1, 2, 3: each is a probation hit and moves to protected: S[1, 2, 3]. `get` 4: S[1, 2, 3, 4] is over 3, so its oldest, 1, goes back to probation: "W[5] P[1] S[2, 3, 4]".
- **Test 5, an admission (c = 3: window 1, main 2, protected limit 1):** put 1, put 2: W[2] P[1]. `get` 3 twice: two misses, but key 3 now has a count of 2. Put 3 (count 3): the window overflows, candidate 2, main has room: W[3] P[1, 2]. Put 4: candidate 3 (estimate 3) against victim 1 (estimate 1): 3 > 1, admitted: "W[4] P[2, 3] S[]".
- **Test 6, a tie (c = 3):** puts 1, 2, 3, 4: at put 4 the candidate 3 (estimate 1) ties with the victim 1 (estimate 1), so 3 is dropped: "W[4] P[1, 2] S[]". `get` 1 promotes 1 to protected (this is what I forgot the first time). Put 5: candidate 4 (1) ties with victim 2 (1), dropped: "W[5] P[2] S[1]". With the tie bug, 3 already replaced 1 at put 4, and the first check failed.

## 10. Concurrency and time: what W-TinyLFU costs, timed
> **In one line:** about twice an LRU per request in this Java version, in the same range as ARC, with 128 KB of counters for 10,000 entries; every request writes the sketch, so a read is a write.
>
> **Picture:** the doorman makes a tally mark for every visitor, even a regular walking straight to the lounge.

```java
import java.util.*;

public class TinyTimed {                                                        // timed: ns per request for W-TinyLFU, ARC and an LRU LinkedHashMap on the same Zipf stream
    static int n = 2_000_000, keys = 100_000, c = 10_000; static int[] z; static Integer[] boxed;
    static long hits;
    static double tiny() {                                                       // one static method per measured kind, so the JIT compiles each loop on its own
        TinyLab.TinyLfuCache<Integer, Integer> t = new TinyLab.TinyLfuCache<>(c); long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (t.get(k) == null) t.put(k, k); }
        long t1 = System.nanoTime(); hits = t.hits; return (t1 - t0) / (double) n; }
    static double arc() {
        TinyLab.ArcCache<Integer, Integer> a = new TinyLab.ArcCache<>(c); long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (a.get(k) == null) a.put(k, k); }
        long t1 = System.nanoTime(); hits = a.hits; return (t1 - t0) / (double) n; }
    static double lru() {
        LinkedHashMap<Integer, Integer> l = TinyLab.lru(c); long h = 0; long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (l.get(k) != null) h++; else l.put(k, k); }
        long t1 = System.nanoTime(); hits = h; return (t1 - t0) / (double) n; }
    public static void main(String[] a) {
        z = TinyLab.zipf(new Random(85), n, keys, 0.9); boxed = new Integer[keys]; for (int i = 0; i < keys; i++) boxed[i] = i;   // boxed once, so all three pay the same
        double tNs = 0, aNs = 0, lNs = 0; long tH = 0, aH = 0, lH = 0;
        for (int round = 0; round < 8; round++) {                                // 8 rounds; the first 3 warm up the JIT and are not counted
            double x = tiny(); tH = hits; double y = arc(); aH = hits; double w = lru(); lH = hits;
            if (round >= 3) { tNs += x; aNs += y; lNs += w; }
        }
        System.out.printf("Zipf 0.9 over %,d keys, %,d requests, cache of %,d: W-TinyLFU hits %.1f%%, ARC %.1f%%, LRU %.1f%%%n", keys, n, c, 100.0 * tH / n, 100.0 * aH / n, 100.0 * lH / n);
        System.out.printf("W-TinyLFU: %.1f ns a request; ARC: %.1f ns; LRU (LinkedHashMap in access order): %.1f ns%n", tNs / 5, aNs / 5, lNs / 5);
        TinyLab.Sketch sk = new TinyLab.Sketch(c);
        System.out.printf("W-TinyLFU's sketch for %,d entries: 4 rows of %,d four-bit counters = %,d longs = %,d KB; it halves after %,d additions%n", c, sk.width, sk.table.length, sk.table.length * 8 / 1024, sk.sample);
    }
}
```

Real output (JDK 21):

```text
Zipf 0.9 over 100,000 keys, 2,000,000 requests, cache of 10,000: W-TinyLFU hits 67.6%, ARC 66.3%, LRU 60.4%
W-TinyLFU: 90.6 ns a request; ARC: 85.7 ns; LRU (LinkedHashMap in access order): 42.9 ns
W-TinyLFU's sketch for 10,000 entries: 4 rows of 65,536 four-bit counters = 16,384 longs = 128 KB; it halves after 100,000 additions
```

- **Over 7 runs:** W-TinyLFU took 89–109 ns a request, ARC 84–96 ns and the LRU `LinkedHashMap` 43–46 ns, on 2,000,000 Zipf requests over 100,000 keys with a cache of 10,000. W-TinyLFU hit 67.6%, ARC 66.3%, LRU 60.4%. An earlier set of 6 runs (before a small change that only adds a count of halvings and drops an unused switch) gave 81–86, 76–87 and 40–43 ns; the box is shared, so absolute times drift. W-TinyLFU and ARC overlap in both sets; LRU is about half of either in both.
- **Where the time goes:** every request hashes the key four times and touches four counters spread over 128 KB (likely cache misses); a hit also does a `remove` and a `put` in one or two maps; a miss with a full main area does two estimates.
- **When it pays:** 7.2 more hits per hundred requests than LRU here; if a miss costs a 100 µs read, that saves about 7 µs per request on average against about 50 ns of extra work.
- **Threads:** every request changes the sketch and usually a list, so one lock around `get` and `put` is the simple, correct answer. Caffeine, as I know it, avoids a lock on reads by recording accesses in striped ring buffers and replaying them into the policy in batches under a lock; a dropped record only costs a little accuracy, because the sketch is approximate anyway.
- **Space:** the sketch is a fixed 128 KB, about 13 bytes per entry; no ghost keys (ARC tracks 2c keys).
- **One machine's numbers:** another CPU or workload gives other numbers; the hit ratios are the point.

## 11. Extensibility: likely follow-ups
> **In one line:** an adaptive window, a doorkeeper, weights, lock-free reads, expiry, and sharding.
>
> **Picture:** the club's next branches.

- **Adaptive window (hill climbing):** every so many requests, move the window/main split by a step in one direction; if the hit ratio rose, keep going, else reverse and shrink the step. A larger window favours recency, which would help the moving hot set.
- **A doorkeeper:** a Bloom filter in front of the sketch; the first sighting of a key only sets its bits, and only later sightings reach the counters, so one-time keys don't pollute them (as I know it, from the paper).
- **Weights:** count each entry's size against c; the contest becomes "is the candidate worth the victims it would push out".
- **Lock-free reads:** buffer hits and replay them (section 10).
- **Expiry and invalidation:** `remove` already exists; TTLs can be checked on `get` (Day 20) or kept on a timer wheel.
- **Sharding:** independent caches by key hash, each with its own sketch and lock.
- **Defence against hash flooding:** an attacker who knows the hash can raise a victim's counters with colliding keys; a random seed in `mix` per cache stops that.

## 12. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the doorman's list of things never to do again.

1. **Admitting on a tie** (test 6): one-time keys churn probation.
2. **No aging** (test 8 and 1,595 random runs): the counters saturate and the cache stops adapting.
3. **Counters that overflow into each other** (test 7), or **halving without the mask** (test 8).
4. **Taking the largest counter as the estimate** (test 12): count-min is the smallest.
5. **Not counting `get` misses:** a key that keeps missing can never win.
6. **Too narrow a sketch:** with c counters per row, collisions inflated a scan key to 6 and beat a hot key's 4 (my first version).
7. **Contesting probation's newest entry,** or giving up the window's newest entry: the wrong end of an LRU.
8. **Forgetting that a hit in the window doesn't promote:** a key only reaches protected after it is hit in probation (test 9's key 49).
9. **Expecting it to follow shifts quickly:** it lost 5.4 points to LRU on the moving hot set; adapt the window.
10. **Counting the sketch as part of the cache:** it is 128 KB for 10,000 entries here, not free.

## 13. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the doorman's opening checklist.

- [ ] Capacity under 1 and `null` values refused.
- [ ] Window, main and protected limits computed for c = 1 (window 1, main 0: every candidate is dropped) and c = 2.
- [ ] Every `get` and `put` increments the sketch; misses too.
- [ ] Counters capped at 15; halving masks the carried bit; additions halved too.
- [ ] Estimate = min over rows; rows wide enough (about 16 counters per entry in all).
- [ ] Admission strict: candidate > victim; victim = probation's LRU entry; no contest while main has room.
- [ ] Probation hit → protected; protected over its limit → its LRU entry to probation.
- [ ] Invariants: three limits, no key in two segments.
- [ ] Measured against LRU, ARC and Belady on your own traces, including a shifting one.
- [ ] A lock, buffers, or shards for concurrent use.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the doorman's FAQ.

1. **What does TinyLFU add to a cache?** An admission decision: a newcomer must have been asked for more often than the entry it would replace. The eviction policy (here SLRU) only picks who is at risk.
2. **Why a window?** A key that arrives in a burst has a count of 1 or 2 at first and would always lose; the window gives it a few hits of recency before it is judged.
3. **Why a count-min sketch, not exact counts?** Exact counts need an entry per key ever seen; the sketch is fixed at about one `long` per cache entry and overestimates only by collisions.
4. **Why 4-bit counters?** With halving every 10c additions a count rarely needs to exceed 15 to rank keys; it fits 16 counters in a `long`.
5. **Why halve?** So popularity fades: a key hot last hour must not keep its place forever.
6. **Why does a tie keep the victim?** The victim already earned a place; on a tie, admitting costs a miss to the victim and gains nothing known.
7. **How does it do on scans and loops?** Scans: 42.5% against LRU's 34.9%. Loops larger than the cache: 74.7% against 0.0% for LRU and ARC, because the loop's newcomers are refused and the resident part stays.
8. **Where does it lose?** When popularity shifts: 60.3% against LRU's 65.7% on the moving hot set. An adaptive window fixes most of that (as I know it, Caffeine does it).
9. **Against ARC?** Similar on Zipf (56.9% against 55.8%), much better on loops, worse on shifts; no ghost keys, but a sketch.
10. **How would you make it concurrent?** A lock first; then buffer reads and replay them, or shard.

## 15. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the club's incident log.

1. **"New products don't get cached for hours after launch."** The sketch is dominated by old popular keys; check the halving period and the window size, or let the window adapt.
2. **"The admitted share is nearly 100%."** Either main isn't full yet, or the tie rule admits; check `admitted` against `rejected`.
3. **"Hit ratio dropped after we doubled the cache."** Check that the sketch was resized with it: a sketch sized for the old c collides twice as much and halves too early.
4. **"Hot keys get evicted during the nightly batch."** If they are in protected they can't be victims; check whether they were still in the window or probation when the batch began (test 9's key 49), and whether the batch reads each key twice.
5. **"Throughput falls under many threads."** The lock around the sketch; buffer the reads or shard.
6. **"An attacker makes a hot key miss."** Colliding keys inflate counters of its rivals; seed the hash per cache.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the doorman's card, kept in his pocket.

- Window (1%) → probation → protected (80% of main); all LRU.
- Every request counts: 4 rows, 4-bit counters, min of the four, halve every 10c additions.
- Window overflow: room in main → probation; else candidate vs probation's oldest, admit only if strictly greater.
- Probation hit → protected; protected over → back to probation.
- Beats LRU and ARC on loops (74.7% vs 0.0%) and matches ARC on Zipf; loses on fast shifts without an adaptive window.
- Practice: [Day 85 practice problems](day-85-practice-problems.md).
