# Backend Day 65: In-Process Caching (eviction policies measured on four request patterns: FIFO, LRU, LFU, CLOCK, segmented LRU and W-TinyLFU against Bélády's optimal bound, where on Zipf traffic LFU beat LRU by 9 points and W-TinyLFU came within 8 of the optimum; scans, loops and a moving hot set, where LFU's never-decaying counts fell to 18.4%; TTL jitter flattening a 10,000-reload second to 64; and, timed with 32 threads, a cache stampede: 544 loads without protection against 17 with single-flight or stale-while-revalidate)

**Goal:**
- Choose and tune a cache inside a JVM service: what to evict, when to admit, how long entries live, and what happens at the moment a hot entry expires.
- Know the policies by how they behave, not by name: **FIFO**, **LRU**, **LFU**, **CLOCK**, **segmented LRU**, **W-TinyLFU** (a count-min sketch deciding admission), and **Bélády's OPT** as the ceiling no real cache reaches.
- Know the expiry problems: **TTL jitter** against synchronised expiry, the **stampede** (thundering herd) on a hot key, **single-flight** loading, **stale-while-revalidate**, and **negative caching**.
- Ready for: "Implement an LRU cache", "LRU or LFU for our product catalogue?", "Why did the hit ratio drop after the nightly report ran?", "Our database spikes every five minutes on the hour", "A hot key expired and the database fell over. Fix it", "What does Caffeine do that a LinkedHashMap doesn't?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Caffeine, Guava, Redis and Go's `singleflight` is as I know them; none was run today, and today's W-TinyLFU is my small version of the idea, not Caffeine's code.
- `CacheSim` is deterministic (seeded traces, no clocks): the same md5 on 6 runs (`50771403`), and the pasted output is a 7th. It replays 500,000-request traces through each policy and counts hits.
- `StampedeBench` runs real threads against a real 20 ms loader for 2 s per strategy. Its load counts were the same in all 7 runs (6 before the build plus the one pasted); its request counts and latencies are given as ranges over the 7.
- This builds on [Day 19](day-19-caching-scheduling-async-events.md) (Spring's cache abstraction), [Day 27](day-27-redis-in-depth.md) (Redis eviction), [Day 49](day-49-probabilistic-data-structures.md) (count-min sketch), [Day 51](day-51-collections-and-streams.md) (`LinkedHashMap`, `TreeSet`) and [Day 52](day-52-completablefuture-async-composition.md) (`CompletableFuture`). For a cache shared between services, see system design [Day 3](../system-design/day-03-caching.md) and [Day 49](../system-design/day-49-distributed-cache.md).
- **Things I changed after a run:**
  - My first single-flight called the 20 ms loader inside `ConcurrentHashMap.computeIfAbsent` (through `supplyAsync(..., Runnable::run)`, which runs synchronously). It loaded once per expiry, but the waiting threads were blocked on the map's internal bin lock, not on the future: the very mistake section 7 warns about. It now puts an incomplete future with `putIfAbsent` and loads outside the map. Over 6 runs each, the tail went from 20.85–21.39 ms (p99.9) and 23.29–25.21 ms (max) to the numbers in section 4; the load count (17) didn't change.
  - I expected W-TinyLFU's main area to freeze on the loop trace (every key has the same frequency, and a candidate must be strictly more frequent to get in), which would give about 990/1,200 = 82.5%. It scored 79.1%, so I added a count of admissions: 19,587 of 103,574 candidates got in. Count-min overestimates from hash collisions, and the periodic halving, let some candidates win.
  - `StampedeBench` printed p50 as `0.000 ms`; it now prints microseconds. I also removed a formatting call in `CacheSim` that did nothing.
- **What the runs showed:**
  - **Zipf 0.9 over 100,000 keys, cache of 1,000:** FIFO 30.8%, LRU 34.3%, LFU 43.7%, SLRU 44.1%, W-TinyLFU 45.4%, OPT 53.4%. With a cache of 10,000 the order was the same and the gaps smaller.
  - **One-off scans** (20% of requests): at a cache of 10,000, the recency policies lost about 5 points beyond the requests the scans replaced, the frequency policies 1 to 2.
  - **A loop over 1,200 keys in a cache of 1,000:** every policy except W-TinyLFU hit 0.0%; W-TinyLFU 79.1%, OPT 83.1%.
  - **The hot set moves halfway:** in the last 100,000 requests, LFU hit 18.4% against LRU's 34.0% and W-TinyLFU's 45.4%.
  - **TTL jitter:** 10,000 keys loaded in the same second all expired in one second without jitter, in every cycle; with ±5%, the busiest second had 368 reloads, then fewer each cycle down to 206; with ±20%, 106 down to 64.
  - **Stampede (timed):** checking then loading made 544 loads in 2 s, up to 32 at once; single-flight and stale-while-revalidate made 17, one at a time. Stale-while-revalidate's p99.9 was 0.01 ms against about 20 ms for the other two, at the price of serving values up to 122–124 ms old against a 100 ms TTL.

---

## 1. Simple explanation
> **In one line:** a cache keeps a small copy of what is asked for often, and its whole quality comes down to two choices: what to throw out when it is full, and what to do when an entry runs out of time.
>
> **Picture:** a chef's counter next to a big walk-in fridge. The counter holds only a few ingredients. Throw out the one used longest ago (LRU), the one used least (LFU), or only let a new ingredient on if it is used more than the one it would replace (TinyLFU). And when the milk on the counter goes off, one cook fetches more; the others don't all run to the fridge at once.

- A cache in the JVM's heap (a `Map` with rules) answers in well under a microsecond (0.1–0.2 µs median here). A network cache like Redis answers in about a millisecond round trip, and a database often more, as I know it. That is why services keep a small local cache even when they also have a shared one.
- **Hit ratio** is the share of requests answered from the cache. It depends on the traffic as much as on the policy: on today's loop trace the same 1,000 slots gave 0% or 79%.
- **Expiry** (a TTL) bounds how stale a value can be. It also creates moments when many requests miss at once, and that is where outages come from.

## 2. Key definitions
> **In one line:** the words of caching.
>
> **Picture:** the counter, the fridge, the labels and the cooks.

- **Hit, miss, hit ratio:** a request answered from the cache, one that has to go to the source, and hits / requests.
- **Eviction policy:** which entry to remove when the cache is full and a new one arrives. **Admission policy:** whether the new one gets in at all.
- **FIFO:** evict the oldest insertion, ignoring use. **LRU:** evict the least recently used. **LFU:** evict the least frequently used (here, the least recent among ties, and counts never decay).
- **CLOCK (second chance):** a ring of slots with one bit each; a hit sets the bit; to evict, a hand moves round clearing set bits and evicts the first slot whose bit is already clear. An approximation of LRU with no list to update on a hit.
- **Segmented LRU (SLRU):** two LRU lists. New entries go on *probation*; a second hit promotes them to *protected* (80% here); entries pushed out of protected drop back to probation. A one-off key never displaces a protected one.
- **Count-min sketch:** a few rows of counters; a key increments one counter per row (chosen by a hash per row), and its estimate is the minimum. It never underestimates, and collisions make it overestimate (Day 49).
- **TinyLFU:** an admission filter using such a sketch: on eviction, compare the candidate's estimated frequency with the victim's and keep the more frequent. **Aging (reset):** halve every counter after a fixed number of additions (10 × capacity here), so old popularity fades. **W-TinyLFU:** a small LRU *window* (1% here) in front, so a new key gets a chance to build up a count, then TinyLFU admission into an SLRU main area.
- **Bélády's OPT:** evict the entry whose next use is furthest in the future. Optimal but needs the future, so it is a ceiling for comparison only.
- **TTL (time to live), expire-after-write, expire-after-access:** an entry dies a fixed time after it was written, or after it was last read.
- **TTL jitter:** add a random ± fraction to each TTL so entries written together don't expire together.
- **Stampede (thundering herd, dogpile):** many requests miss the same key at once and all load it from the source.
- **Single-flight (request coalescing):** the first miss loads; concurrent misses for the same key wait for that one result.
- **Stale-while-revalidate (refresh-ahead):** after expiry, keep serving the old value while one background load fetches the new one.
- **Negative caching:** cache "not found" too (usually with a shorter TTL), so a flood of requests for a missing key doesn't reach the database.

## 3. Eviction policies on four request patterns
> **In one line:** frequency beats recency on skewed, stable traffic; recency adapts when popularity moves; an admission filter is what survives loops and scans; and on plain Zipf no policy came within 8 points of the optimum.
>
> **Picture:** the same counter run by six chefs with different habits, scored on how often the next ingredient was already out.

`CacheSim` builds four traces of 500,000 requests (seed 65):
- **Zipf 0.9** over 100,000 keys: rank *i* is asked with probability proportional to 1/*i*^0.9, so a few keys are very popular and most are rare, roughly like product pages or user profiles.
- **Zipf plus scans:** the same, but every 50,000 requests, 10,000 requests in a row go to keys never seen before (a report or a crawler); 100,000 requests in all, 20%.
- **A loop** over 1,200 keys, in order, again and again: a batch job slightly bigger than the cache.
- **Zipf with a moving hot set:** halfway through, every rank is mapped to a different key, so yesterday's popular keys become rare.

Part A replays each trace through each policy at a cache of 1,000 and of 10,000 entries (the loop only at 1,000) and prints the hit ratio, with OPT for comparison. W-TinyLFU's admission counts on the loop are printed under the table. Part B gives the hit ratio of the last 100,000 requests of the moving trace. Part C has nothing to do with eviction: it loads 10,000 keys within the same second with a 300 s TTL, reloads each one when it expires (with a new random jitter each time), and prints the reloads in the busiest second of each of 6 cycles.

```java
import java.util.*;

public class CacheSim {                                                         // hit ratios of eviction policies on four request patterns, against the optimal (Belady) bound
    interface Cache { boolean get(int key); }                                   // true on a hit; on a miss the key is loaded (and something may be evicted)

    static class Fifo implements Cache {
        final int cap; final ArrayDeque<Integer> q = new ArrayDeque<>(); final Set<Integer> in = new HashSet<>();
        Fifo(int cap) { this.cap = cap; }
        public boolean get(int k) { if (in.contains(k)) return true; if (q.size() == cap) in.remove(q.poll()); q.add(k); in.add(k); return false; }
    }
    static class Lru implements Cache {
        final int cap; final LinkedHashMap<Integer, Boolean> m = new LinkedHashMap<>(16, 0.75f, true);   // access order: get() moves a key to the end
        Lru(int cap) { this.cap = cap; }
        public boolean get(int k) { if (m.get(k) != null) return true; if (m.size() == cap) { var it = m.keySet().iterator(); it.next(); it.remove(); } m.put(k, true); return false; }
    }
    static class Lfu implements Cache {                                         // evict the least frequently used, the least recent among ties; counts never decay
        final int cap; final Map<Integer, long[]> st = new HashMap<>(); long clock;   // key -> {count, last access}
        final TreeSet<Integer> order = new TreeSet<>((a, b) -> { long[] x = st.get(a), y = st.get(b); return x[0] != y[0] ? Long.compare(x[0], y[0]) : x[1] != y[1] ? Long.compare(x[1], y[1]) : Integer.compare(a, b); });
        Lfu(int cap) { this.cap = cap; }
        public boolean get(int k) {
            clock++; long[] s = st.get(k);
            if (s != null) { order.remove(k); s[0]++; s[1] = clock; order.add(k); return true; }
            if (st.size() == cap) { int v = order.pollFirst(); st.remove(v); }
            st.put(k, new long[]{1, clock}); order.add(k); return false;
        }
    }
    static class Clock implements Cache {                                       // second chance: a hit sets a bit; the hand clears bits until it finds an unset one
        final int[] keys; final boolean[] ref; final Map<Integer, Integer> slot = new HashMap<>(); int hand, size;
        Clock(int cap) { keys = new int[cap]; ref = new boolean[cap]; }
        public boolean get(int k) {
            Integer s = slot.get(k); if (s != null) { ref[s] = true; return true; }
            if (size < keys.length) { keys[size] = k; slot.put(k, size++); return false; }
            while (ref[hand]) { ref[hand] = false; hand = (hand + 1) % keys.length; }
            slot.remove(keys[hand]); keys[hand] = k; slot.put(k, hand); hand = (hand + 1) % keys.length; return false;
        }
    }
    static class Slru {                                                         // segmented LRU: new keys on probation; a second hit promotes to protected (80%)
        final int protCap; final int cap; final LinkedHashMap<Integer, Boolean> prob = new LinkedHashMap<>(16, 0.75f, true), prot = new LinkedHashMap<>(16, 0.75f, true);
        Slru(int cap) { this.cap = cap; protCap = Math.max(1, cap * 8 / 10); }
        boolean contains(int k) { return prob.containsKey(k) || prot.containsKey(k); }
        boolean hit(int k) {
            if (prot.get(k) != null) return true;
            if (prob.remove(k) == null) return false;
            prot.put(k, true);
            if (prot.size() > protCap) { var it = prot.keySet().iterator(); int d = it.next(); it.remove(); prob.put(d, true); }   // demote to probation's newest end
            return true;
        }
        int size() { return prob.size() + prot.size(); }
        Integer victim() { if (!prob.isEmpty()) return prob.keySet().iterator().next(); return prot.keySet().iterator().next(); }
        void remove(int k) { if (prob.remove(k) == null) prot.remove(k); }
        void add(int k) { prob.put(k, true); }
    }
    static class SlruCache implements Cache {
        final Slru s; SlruCache(int cap) { s = new Slru(cap); }
        public boolean get(int k) { if (s.hit(k)) return true; if (s.size() == s.cap) s.remove(s.victim()); s.add(k); return false; }
    }
    static class Sketch {                                                       // count-min with 4 rows of 4-bit counters (capped at 15), halved every 10 x capacity additions
        final int[][] c; final int mask; int adds; final int resetAt;
        Sketch(int cap) { int w = Integer.highestOneBit(Math.max(16, cap * 8 - 1)) * 2; c = new int[4][w]; mask = w - 1; resetAt = 10 * cap; }
        int idx(int k, int row) { long h = (k + 1) * 0x9E3779B97F4A7C15L + row * 0xBF58476D1CE4E5B9L; h ^= h >>> 31; h *= 0x94D049BB133111EBL; return (int) (h >>> 40) & mask; }
        void add(int k) { for (int r = 0; r < 4; r++) { int i = idx(k, r); if (c[r][i] < 15) c[r][i]++; } if (++adds >= resetAt) { for (int[] row : c) for (int i = 0; i < row.length; i++) row[i] >>= 1; adds = 0; } }
        int est(int k) { int m = 15; for (int r = 0; r < 4; r++) m = Math.min(m, c[r][idx(k, r)]); return m; }
    }
    static class WTinyLfu implements Cache {                                    // a 1% LRU window in front of a 99% SLRU; a window evictee enters main only if more frequent than main's victim
        long admitted, rejected; final int winCap; final Lru window; final Slru main; final Sketch f;
        WTinyLfu(int cap) { winCap = Math.max(1, cap / 100); window = new Lru(winCap); main = new Slru(cap - winCap); f = new Sketch(cap); }
        public boolean get(int k) {
            f.add(k);
            if (window.m.get(k) != null || main.hit(k)) return true;
            if (window.m.size() < winCap) { window.m.put(k, true); return false; }
            var it = window.m.keySet().iterator(); int cand = it.next(); it.remove(); window.m.put(k, true);
            if (main.size() < main.cap) { main.add(cand); return false; }
            int v = main.victim();
            if (f.est(cand) > f.est(v)) { main.remove(v); main.add(cand); admitted++; } else rejected++;   // admission: otherwise the candidate is dropped
            return false;
        }
    }
    static double opt(int[] t, int cap) {                                       // Belady: evict the key used furthest in the future
        int n = t.length; int[] next = new int[n]; Map<Integer, Integer> last = new HashMap<>();
        for (int i = n - 1; i >= 0; i--) { next[i] = last.getOrDefault(t[i], Integer.MAX_VALUE); last.put(t[i], i); }
        TreeSet<long[]> byNext = new TreeSet<>((a, b) -> a[0] != b[0] ? Long.compare(b[0], a[0]) : Long.compare(a[1], b[1]));
        Map<Integer, long[]> in = new HashMap<>(); long hits = 0;
        for (int i = 0; i < n; i++) {
            long[] e = in.get(t[i]);
            if (e != null) { hits++; byNext.remove(e); e[0] = next[i]; byNext.add(e); continue; }
            if (in.size() == cap) { long[] far = byNext.pollFirst(); in.remove((int) far[1]); }
            long[] ne = {next[i], t[i]}; in.put(t[i], ne); byNext.add(ne);
        }
        return 100.0 * hits / n;
    }
    static int[] zipf(Random r, int n, int keys, double s, int shiftAt) {       // rank i with probability ~ 1/i^s; after shiftAt, ranks map to different keys
        double[] cdf = new double[keys]; double sum = 0; for (int i = 0; i < keys; i++) { sum += 1 / Math.pow(i + 1, s); cdf[i] = sum; }
        int[] t = new int[n];
        for (int i = 0; i < n; i++) { int rank = Arrays.binarySearch(cdf, r.nextDouble() * sum); if (rank < 0) rank = -rank - 1; t[i] = i < shiftAt ? rank : (rank + keys / 2) % keys; }
        return t;
    }
    public static void main(String[] args) {
        Random r = new Random(65); int N = 500_000;
        int[] z = zipf(r, N, 100_000, 0.9, N);
        int[] scan = zipf(r, N, 100_000, 0.9, N); int fresh = 1_000_000;
        for (int i = 0; i < N; i += 50_000) for (int j = 0; j < 10_000 && i + j < N; j++) scan[i + j] = fresh++;   // every 50,000 requests, a scan of 10,000 keys never seen again
        int[] loop = new int[N]; for (int i = 0; i < N; i++) loop[i] = i % 1_200;
        int[] shift = zipf(r, N, 100_000, 0.9, N / 2);
        String[] names = {"FIFO", "LRU", "LFU", "CLOCK", "SLRU", "W-TinyLFU"};
        Object[][] runs = {{"zipf 0.9, 100,000 keys", z, 1_000}, {"zipf 0.9, 100,000 keys", z, 10_000}, {"zipf + one-off scans", scan, 1_000}, {"zipf + one-off scans", scan, 10_000},
                           {"loop over 1,200 keys", loop, 1_000}, {"zipf, hot set moves at half", shift, 1_000}, {"zipf, hot set moves at half", shift, 10_000}};
        System.out.println("-- A. hit ratio (%) on 500,000 requests; OPT is Belady's optimal, which knows the future --");
        System.out.printf("%-28s %7s |%6s %6s %6s %6s %6s %10s | %6s%n", "trace", "size", names[0], names[1], names[2], names[3], names[4], names[5], "OPT");
        String note = "";
        for (Object[] run : runs) {
            int[] t = (int[]) run[1]; int cap = (Integer) run[2]; StringBuilder b = new StringBuilder(String.format("%-28s %,7d |", run[0], cap));
            for (int p = 0; p < names.length; p++) {
                Cache c = switch (p) { case 0 -> new Fifo(cap); case 1 -> new Lru(cap); case 2 -> new Lfu(cap); case 3 -> new Clock(cap); case 4 -> new SlruCache(cap); default -> new WTinyLfu(cap); };
                long h = 0; for (int k : t) if (c.get(k)) h++;
                b.append(String.format(p == 5 ? " %10.1f" : " %6.1f", 100.0 * h / t.length));
                if (c instanceof WTinyLfu w && t == loop) note = String.format("  W-TinyLFU on the loop: %,d window evictees admitted to main, %,d rejected%n", w.admitted, w.rejected);
            }
            b.append(String.format(" | %6.1f", opt(t, cap))); System.out.println(b);
        }
        System.out.print(note);
        System.out.println("-- B. the hot set moves at request 250,000: hit ratio in the last 100,000 requests, cache of 1,000 --");
        for (int p = 0; p < names.length; p++) {
            Cache c = switch (p) { case 0 -> new Fifo(1_000); case 1 -> new Lru(1_000); case 2 -> new Lfu(1_000); case 3 -> new Clock(1_000); case 4 -> new SlruCache(1_000); default -> new WTinyLfu(1_000); };
            long h = 0; for (int i = 0; i < N; i++) { boolean hit = c.get(shift[i]); if (i >= N - 100_000 && hit) h++; }
            System.out.printf("  %-10s %5.1f%%%n", names[p], h / 1_000.0);
        }
        System.out.println("-- C. 10,000 keys loaded in the same second, TTL 300 s, each reloaded when it expires: reloads in the busiest second --");
        for (double jit : new double[]{0, 0.05, 0.10, 0.20}) {
            Random q = new Random(6565); double[] exp = new double[10_000]; for (int i = 0; i < exp.length; i++) exp[i] = q.nextDouble();
            StringBuilder b = new StringBuilder(String.format("  jitter +-%2.0f%%:", jit * 100));
            for (int cycle = 1; cycle <= 6; cycle++) {
                int[] perSec = new int[4_000];
                for (int i = 0; i < exp.length; i++) { exp[i] += 300 * (1 + jit * (2 * q.nextDouble() - 1)); perSec[(int) exp[i]]++; }
                int peak = 0; for (int v : perSec) peak = Math.max(peak, v);
                b.append(String.format(" cycle %d %,6d", cycle, peak)).append(cycle < 6 ? "," : "");
            }
            System.out.println(b);
        }
    }
}
```

Real output (JDK 21):

```text
-- A. hit ratio (%) on 500,000 requests; OPT is Belady's optimal, which knows the future --
trace                           size |  FIFO    LRU    LFU  CLOCK   SLRU  W-TinyLFU |    OPT
zipf 0.9, 100,000 keys         1,000 |   30.8   34.3   43.7   35.5   44.1       45.4 |   53.4
zipf 0.9, 100,000 keys        10,000 |   56.3   60.3   65.4   61.4   65.5       66.8 |   75.6
zipf + one-off scans           1,000 |   24.3   27.1   35.0   27.9   35.1       35.9 |   42.4
zipf + one-off scans          10,000 |   42.5   44.3   51.5   45.1   51.5       51.8 |   60.0
loop over 1,200 keys           1,000 |    0.0    0.0    0.0    0.0    0.0       79.1 |   83.1
zipf, hot set moves at half    1,000 |   30.6   34.2   30.6   35.3   43.1       44.6 |   53.1
zipf, hot set moves at half   10,000 |   56.0   59.8   55.5   60.8   61.2       61.1 |   74.6
  W-TinyLFU on the loop: 19,587 window evictees admitted to main, 83,987 rejected
-- B. the hot set moves at request 250,000: hit ratio in the last 100,000 requests, cache of 1,000 --
  FIFO        30.5%
  LRU         34.0%
  LFU         18.4%
  CLOCK       35.2%
  SLRU        44.4%
  W-TinyLFU   45.4%
-- C. 10,000 keys loaded in the same second, TTL 300 s, each reloaded when it expires: reloads in the busiest second --
  jitter +- 0%: cycle 1 10,000, cycle 2 10,000, cycle 3 10,000, cycle 4 10,000, cycle 5 10,000, cycle 6 10,000
  jitter +- 5%: cycle 1    368, cycle 2    337, cycle 3    268, cycle 4    247, cycle 5    220, cycle 6    206
  jitter +-10%: cycle 1    194, cycle 2    183, cycle 3    131, cycle 4    131, cycle 5    118, cycle 6    115
  jitter +-20%: cycle 1    106, cycle 2     98, cycle 3     78, cycle 4     71, cycle 5     67, cycle 6     64
```

What the numbers say:
- **Stable skew (Zipf):** at 1,000 entries, LFU's 43.7% beat LRU's 34.3%. On a stable distribution, how often a key was used predicts its next use better than how recently: LRU keeps a rare key just because it was asked a moment ago. SLRU (44.1%) got nearly the same by a cheaper route: a key must be hit twice to be protected. W-TinyLFU was best (45.4%) and OPT 53.4%: 8 points no online policy here closed. With 10 times the memory, everything rose by 21 to 26 points, and the policies came closer together (60.3% to 66.8%). A bigger cache often helps more than a better policy.
- **FIFO against LRU and CLOCK:** FIFO was 3.5 to 4 points below LRU on the plain Zipf traces; CLOCK was 1 point *above* LRU on every Zipf trace. I didn't expect that; my reading is that CLOCK gives each hit key one full sweep of the ring as protection, a little like a second segment, but I didn't test that.
- **Scans:** 20% of the requests were one-offs, which no cache can hit, so I divide each hit ratio by 0.8 to compare with plain Zipf. At 10,000 entries: LRU 44.3 / 0.8 = 55.4 against 60.3 (5 points lost to the scans), CLOCK 56.4 against 61.4 (5), LFU 64.4 against 65.4 (1), SLRU 64.4 against 65.5 (1), W-TinyLFU 64.8 against 66.8 (2). Each scan of 10,000 keys flushed an LRU cache of 10,000 completely; the frequency-aware policies kept their hot keys. At 1,000 entries the losses were under a point for every policy, because the Zipf hot set refills a small cache within a few thousand requests.
- **The loop:** 1,200 keys in order through 1,000 slots is LRU's worst case: the evicted key is always the next one needed, so LRU, FIFO, CLOCK and SLRU hit 0.0%. LFU also hit 0.0%: every resident key has a count of 1 when it's evicted, and the tie-break by recency makes it LRU. W-TinyLFU hit 79.1%, because admission refuses most candidates (83,987 of 103,574) and keeps a mostly stable set. OPT's 83.1% is close to the best possible: with 1,000 slots for 1,200 keys, about 999 of every 1,199 requests can hit, 83.3%.
- **The hot set moves:** LFU fell to 30.6% overall and 18.4% in the last 100,000 requests, *below FIFO*: keys that were hot in the first half kept their counts (by my estimate, about 11,000 for the top key and tens for rank 1,000), which the new hot keys could not reach in time, so they sat in the cache unused. This is why plain LFU is rare in practice and LFU implementations decay counts (Redis's LFU mode does, as I know it). W-TinyLFU halves its sketch every 10,000 additions (at a cache of 1,000), so old popularity fades within a few tens of thousands of requests; it hit 45.4% in the last 100,000, as high as on unchanging Zipf.
- **At 10,000 entries on the moving trace,** SLRU (61.2%) and W-TinyLFU (61.1%) tied, and LFU (55.5%) was again the worst. W-TinyLFU's sketch halves only every 100,000 additions at this size, so it adapts more slowly; Caffeine also resizes its window by hill climbing to handle this, as I know it, which my version doesn't.
- **TTL jitter:** without jitter, all 10,000 keys came back in the same second in every cycle: a reload spike that never goes away. With ±5% of 300 s, expiries spread over a 30 s window, 10,000 / 30 ≈ 333 a second on average, and the busiest second had 368. Each later cycle adds another random offset, so the spread keeps widening (206 by cycle 6). ±10% halved that, ±20% halved it again (106, then 64). The peak in the first cycle is about N / (2 · jitter · TTL), plus random bunching.

## 4. A cache stampede, three ways (timed)
> **In one line:** without protection, every thread that saw the hot key expired loaded it, 32 at once; single-flight made it one load and the others waited; stale-while-revalidate made it one load and nobody waited.
>
> **Picture:** the milk runs out and all 32 cooks run to the fridge; then one cook goes while the others wait; then one cook goes while the others keep using the last of the old carton.

`StampedeBench` has one hot key with a 100 ms TTL and a loader that takes 20 ms (a `Thread.sleep`, standing in for a database query) and counts how many loads run at once. 32 threads each ask for the key, then pause 0.2 ms, for 2 s. It prints the number of requests, the loads, the latency of `get` (median, 99.9th percentile, maximum), and the age of the oldest value any request was given (the time since its load finished). The three strategies:
- **Check then load:** read the entry; if it is missing or expired, call the loader and store the result. The usual first version.
- **Single-flight:** a `ConcurrentHashMap` of `CompletableFuture`s. The first thread to miss puts an incomplete future with `putIfAbsent`, loads outside the map, and completes it; the others `join` that future. An expired future is removed with `remove(key, future)`, so only the thread that saw it removes it.
- **Stale-while-revalidate:** once a value exists, `get` always returns it at once. If it has expired, the first thread to flip an `AtomicBoolean` submits one reload to a background executor.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;

public class StampedeBench {                                                    // one hot key, a 100 ms TTL, a 20 ms loader, 32 threads: what each refresh strategy costs
    record Entry(long value, long expiresAt) {}
    static final long TTL = 100_000_000L, LOAD_MS = 20;
    static final AtomicInteger loads = new AtomicInteger(), concurrent = new AtomicInteger(), maxConcurrent = new AtomicInteger();
    static long load() {                                                        // the "database": 20 ms, and we count how many run at once
        loads.incrementAndGet(); int c = concurrent.incrementAndGet(); maxConcurrent.accumulateAndGet(c, Math::max);
        try { Thread.sleep(LOAD_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        concurrent.decrementAndGet(); return System.nanoTime();
    }
    interface Strategy { long get(); }
    static class Naive implements Strategy {                                    // check, and on a miss every caller loads and stores
        volatile Entry e;
        public long get() { Entry x = e; if (x != null && System.nanoTime() < x.expiresAt()) return x.value(); long v = load(); e = new Entry(v, System.nanoTime() + TTL); return v; }
    }
    static class SingleFlight implements Strategy {                             // on a miss, one caller loads; the others wait on its future, not on a lock
        final ConcurrentHashMap<String, CompletableFuture<Entry>> m = new ConcurrentHashMap<>();
        public long get() {
            while (true) {
                CompletableFuture<Entry> f = m.get("k");
                if (f == null) {
                    CompletableFuture<Entry> mine = new CompletableFuture<>();
                    f = m.putIfAbsent("k", mine);                               // the winner's future goes in; the load runs outside the map
                    if (f == null) {
                        try { mine.complete(new Entry(load(), System.nanoTime() + TTL)); }
                        catch (RuntimeException ex) { m.remove("k", mine); mine.completeExceptionally(ex); throw ex; }   // a failed load must not stay cached
                        f = mine;
                    }
                }
                Entry x = f.join();
                if (System.nanoTime() < x.expiresAt()) return x.value();
                m.remove("k", f);                                               // expired: the first to notice removes it, and the next loop loads once
            }
        }
    }
    static class StaleWhileRevalidate implements Strategy {                     // serve the old value after expiry while one background refresh runs
        volatile Entry e; final AtomicBoolean refreshing = new AtomicBoolean(); final ExecutorService bg = Executors.newSingleThreadExecutor();
        public long get() {
            Entry x = e;
            if (x == null) { synchronized (this) { if (e == null) e = new Entry(load(), System.nanoTime() + TTL); return e.value(); } }
            if (System.nanoTime() >= x.expiresAt() && refreshing.compareAndSet(false, true))
                bg.submit(() -> { try { e = new Entry(load(), System.nanoTime() + TTL); } finally { refreshing.set(false); } });
            return x.value();
        }
    }
    static void measure(String name, Strategy s) throws Exception {
        loads.set(0); maxConcurrent.set(0); int T = 32; long end = System.nanoTime() + 2_000_000_000L;
        ConcurrentLinkedQueue<long[]> lat = new ConcurrentLinkedQueue<>(); AtomicLong maxAge = new AtomicLong();
        Thread[] th = new Thread[T];
        for (int i = 0; i < T; i++) { th[i] = new Thread(() -> {
            long[] buf = new long[400_000]; int n = 0;
            while (System.nanoTime() < end) {
                long t0 = System.nanoTime(); long v = s.get(); long t1 = System.nanoTime();
                if (n < buf.length) buf[n++] = t1 - t0; maxAge.accumulateAndGet(t1 - v, Math::max);
                LockSupport.parkNanos(200_000);                                 // a request every 0.2 ms per thread
            }
            lat.add(Arrays.copyOf(buf, n)); }); th[i].start(); }
        for (Thread t : th) t.join();
        long[] all = lat.stream().flatMapToLong(Arrays::stream).sorted().toArray();
        System.out.printf("%-24s | %,7d requests | %3d loads, at most %2d at once | p50 %5.1f us, p99.9 %6.2f ms, max %6.2f ms | oldest value served %5.0f ms%n",
                name, all.length, loads.get(), maxConcurrent.get(), all[all.length / 2] / 1e3, all[(int) (all.length * 0.999)] / 1e6, all[all.length - 1] / 1e6, maxAge.get() / 1e6);
        if (s instanceof StaleWhileRevalidate w) w.bg.shutdown();
    }
    public static void main(String[] args) throws Exception {
        System.out.println("-- 32 threads, each asking every 0.2 ms for 2 s; the value lives 100 ms; loading it takes 20 ms --");
        measure("check then load", new Naive());
        measure("single flight", new SingleFlight());
        measure("stale while revalidate", new StaleWhileRevalidate());
    }
}
```

Real output (JDK 21):

```text
-- 32 threads, each asking every 0.2 ms for 2 s; the value lives 100 ms; loading it takes 20 ms --
check then load          | 204,455 requests | 544 loads, at most 32 at once | p50   0.1 us, p99.9  20.16 ms, max  23.15 ms | oldest value served   100 ms
single flight            | 205,924 requests |  17 loads, at most  1 at once | p50   0.1 us, p99.9  20.30 ms, max  21.65 ms | oldest value served   100 ms
stale while revalidate   | 245,918 requests |  17 loads, at most  1 at once | p50   0.2 us, p99.9   0.01 ms, max  21.12 ms | oldest value served   124 ms
```

What 7 runs showed:
- **Check then load:** 544 loads in every run, exactly 17 expiries × 32 threads. Every thread asks every 0.2 ms, the load takes 20 ms, so every thread sees the expired entry before the first load finishes, and all 32 load at once. Against a real database, that is 32 identical queries arriving together, every 120 ms, for one key; with many hot keys expiring at once (section 3, part C), it is an outage. Its p99.9 was 20.15–20.20 ms (the waits) and its maximum 23.15–26.34 ms. My guess for the extra few milliseconds is that 32 threads waking at once queue for 8 CPUs, but I didn't measure it.
- **Single-flight:** 17 loads, one at a time, in every run. The other threads still waited the 20 ms, so the p99.9 (20.27–20.35 ms) was the same, and the oldest value served was the TTL (100 ms). This protects the source, not the latency.
- **Stale-while-revalidate:** also 17 loads, and the p99.9 fell to 0.01 ms, because no request ever waits for a reload; the maximum (20.70–21.66 ms) is the one cold start, when there was no old value to serve. Since no thread was ever blocked, it served 245,310–246,082 requests against 202,436–204,556 (check then load) and 204,022–206,240 (single-flight): 17 waits of 20 ms are 340 ms of the 2 s, about 17% of each thread's time. The price is staleness: values up to 122–124 ms old against a 100 ms TTL, the TTL plus the 20 ms reload plus scheduling. If a value must never be older than X, set the TTL to X minus the reload time.
- **Why 17 loads:** a value lives 100 ms after its load finishes, and reloading takes 20 ms, so one load about every 120 ms, 2,000 / 120 ≈ 16.7, plus the first.

## 5. Patterns in production practice
> **In one line:** use a library, bound the cache by size, add jitter, coalesce loads, and measure the hit ratio.
>
> **Picture:** the kitchen's standing rules for the counter.

- **Use Caffeine for a local cache** (`Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(5)).recordStats().build(loader)`). As I know it, it uses W-TinyLFU with an adaptive window, coalesces concurrent loads of the same key in `get(key, mappingFunction)` and `LoadingCache.get`, and offers `refreshAfterWrite` (stale-while-revalidate: the first read after the refresh time triggers an asynchronous reload and still gets the old value). Spring's `@Cacheable` can use it as the backing store (Day 19).
- **A `LinkedHashMap` LRU** (access order plus `removeEldestEntry`) is fine for a small, single-threaded cache or an interview. It is not thread-safe; wrapping it in `Collections.synchronizedMap` makes every read take one lock, because a read in access order moves the entry.
- **Bound by size, not only by time.** An unbounded `ConcurrentHashMap` used as a cache grows until the heap fills; it's a classic memory leak (Day 33).
- **Add jitter to every TTL** written in bulk (a cache warmed at startup, a nightly import, Redis keys set in a loop). ±10% removed 98% of the peak here.
- **Coalesce loads** for hot keys: single-flight in the process (Caffeine, or a map of futures as in section 4). Across many instances of a service, each instance still loads once per expiry; for a key hot across the whole fleet, use refresh-ahead or a short lock in the shared cache, as I know it (system design Day 49).
- **Negative caching:** cache "not found" for a shorter time, so a bot asking for random ids can't push every request to the database. Combine with a Bloom filter of existing ids for very large key spaces (Day 49).
- **Measure.** Export the hit ratio, load count, load time and eviction count (Caffeine's `recordStats`), and look at the ratio by key group. A falling hit ratio after a deploy or a nightly job is a scan or a moving hot set, the cases in section 3.

## 6. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels on the kitchen's drawers.

- `LinkedHashMap(16, 0.75f, true)`: the third argument, `accessOrder`, makes `get` move an entry to the end, so iteration starts at the least recently used. `keySet().iterator().next()` and `remove()` evict it. (`removeEldestEntry` is the usual hook; today's code evicts by hand to count.)
- `ArrayDeque` (FIFO queue), `HashSet`, `HashMap`, `HashMap.getOrDefault`; `TreeSet` with a `Comparator` (LFU's and OPT's ordered sets). A `TreeSet` element must be removed *before* the fields its comparator reads are changed, then re-added; otherwise the set can no longer find it.
- `Integer.highestOneBit` (a power-of-two sketch width, so `& mask` replaces `%`), `>>>` and `>>=` (hash mixing and halving the counters).
- `Arrays.binarySearch` (sampling Zipf from a cumulative table), `Arrays.copyOf`, `Arrays.stream`, `LongStream.sorted` (latency percentiles).
- `ConcurrentHashMap.get`, `putIfAbsent`, and `remove(key, value)`, which removes only if the key still maps to that value. `CompletableFuture`: `new`, `complete`, `completeExceptionally`, `join`.
- `AtomicInteger.incrementAndGet`, `accumulateAndGet(x, Math::max)` (a lock-free maximum), `AtomicLong`, `AtomicBoolean.compareAndSet` (one refresher at a time); `volatile` fields (a reader sees the latest written entry; Day 34).
- `Executors.newSingleThreadExecutor`, `submit`, `shutdown`; `Thread`, `join`; `LockSupport.parkNanos` (a pause shorter than a millisecond); `ConcurrentLinkedQueue`; `System.nanoTime`; `record`; `switch` expressions and `instanceof` patterns.

## 7. Common mistakes
> **In one line:** the bugs that make caches slow, stale or dangerous.
>
> **Picture:** the kitchen's incident book.

- A "cache" with no size bound: a `HashMap` that only grows.
- Running the slow load inside `ConcurrentHashMap.compute` or `computeIfAbsent` when other keys share the bin, or doing it recursively: other threads block on the map's internal lock, and a recursive update of the same map can throw `IllegalStateException` or deadlock, as I know it. Put a future in the map and load outside it (section 4).
- Leaving a failed load's future in the map, so every later request gets the same exception until restart. Remove it on failure.
- The same TTL for everything written together: a reload spike every TTL (part C).
- Plain LFU with counts that never decay: stuck with yesterday's hot keys (18.4% here).
- LRU in front of scans or loops: a report or a batch slightly bigger than the cache flushes it or never hits.
- Caching mutable objects and changing them after `put`: every reader sees the change, and other threads may see half of it.
- Caching per user without the user in the key, and serving one user's data to another.
- Mutating a field a `TreeSet` comparator uses while the element is in the set.
- Judging a policy by one trace: in today's runs, the ranking changed with the trace and the size.

## 8. Every-corner checklist
> **In one line:** questions to answer before adding a cache.
>
> **Picture:** the inspector's list for the counter.

- [ ] What is the source's cost (latency, load) and what hit ratio do I need for it to help?
- [ ] How stale may a value be? Who changes it, and does a change invalidate the cache or wait for the TTL?
- [ ] What bounds the size: entries, or weight in bytes? How much heap is that?
- [ ] What does the traffic look like: skewed and stable, scans, loops, a hot set that moves?
- [ ] Is there jitter on TTLs written together?
- [ ] What happens when a hot key expires: how many concurrent loads, and does anyone wait?
- [ ] Are misses for non-existent keys cached, and for how long?
- [ ] Does a failed load get cached by mistake? Is there a timeout on the load?
- [ ] Is the key complete (tenant, user, locale, version)?
- [ ] Are hits, misses, loads, load time and evictions exported?

## 9. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the chef explaining the counter.

1. **Implement an LRU cache with O(1) get and put.** A hash map from key to a node in a doubly linked list; a hit moves the node to the head; eviction removes the tail. In Java, `LinkedHashMap` with access order and `removeEldestEntry`.
2. **LRU or LFU?** LFU (with decay) for stable skew: 43.7% against 34.3% here. LRU when popularity moves fast: plain LFU fell to 18.4% after a shift. W-TinyLFU did best or tied in every case here.
3. **What is W-TinyLFU?** A small LRU window, then a count-min sketch that admits a candidate only if it is more frequent than the victim, with periodic halving so it forgets. It resists scans and loops (79.1% where LRU hit 0.0%).
4. **Why can't a cache reach OPT?** OPT evicts the key used furthest in the future, which needs the future. It is the ceiling: 53.4% against W-TinyLFU's 45.4% here.
5. **What is a cache stampede and how do you stop it?** Many misses on one hot key at once: 544 loads against 17 here. Single-flight (one load, others wait), stale-while-revalidate (one background load, nobody waits), and TTL jitter for many keys.
6. **Expire-after-write or after-access?** After-write bounds staleness. After-access keeps hot entries forever, so stale data can live as long as someone asks for it.
7. **Why is CLOCK used in operating systems?** A hit only sets a bit, with no list to reorder, and its hit ratio was close to LRU's (slightly above, in today's runs).
8. **Local cache or Redis?** Local: a fraction of a microsecond, but per instance, so N copies to invalidate. Redis: about a millisecond, shared and consistent across instances. Often both, with a short local TTL.

## 10. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the kitchen.

- **The database load spikes every five minutes, exactly.** A bulk-written set of keys with the same 5 minute TTL; add ±10% jitter, or refresh ahead.
- **After a hot product's entry expired, the database's connection pool was exhausted.** A stampede; single-flight in each instance and stale-while-revalidate for hot keys.
- **The hit ratio drops from 80% to 40% every night around 2 a.m.** A report or crawler scanning cold keys through an LRU cache; use W-TinyLFU (Caffeine), or route the scan around the cache.
- **The service runs out of memory a few days after each deploy.** An unbounded map used as a cache; bound it by size or weight and export the size.
- **A bot is hammering random product ids that don't exist.** Every request misses and reaches the database; cache the not-found with a short TTL, and rate-limit.
- **After a big sale, the cache keeps the sale's products and misses the new popular ones.** Counts that don't decay; use a policy with aging.

## 11. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on caches; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-65-practice-problems.md](day-65-practice-problems.md).

- Recency (LRU, CLOCK) adapts; frequency (LFU, TinyLFU) wins on stable skew; frequency without aging gets stuck.
- Admission matters as much as eviction: scans and loops beat LRU.
- OPT is the ceiling; a bigger cache often beats a better policy.
- Jitter every TTL written in bulk.
- Coalesce loads (single-flight); serve stale while one load refreshes.
- Bound by size, cache not-found briefly, never cache a failure, measure the hit ratio.
