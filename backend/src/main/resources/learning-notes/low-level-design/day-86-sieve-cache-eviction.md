# Day 86: Design a SIEVE cache (a FIFO queue with one visited bit per entry and a hand that walks from the oldest entry towards the newest, clearing bits as it goes and evicting the first unvisited entry; it keeps its place between evictions, a hit moves nothing, and new keys go in at the head, so one-time keys are thrown out soon; on Zipf traffic it hit 56.3% where LRU hit 47.6% and ARC 55.8%, at 30–37 ns a request against 38–46 ns for a `LinkedHashMap` LRU, and its hits need no lock)

**Goal:**
- Design a **SIEVE cache** (Zhang, Yang, Yue, Vigfusson and Rashmi, "SIEVE is Simpler than LRU", NSDI 2024, as I know it): `get(k)`, `put(k, v)`, `remove(k)` and `size()`, with capacity c entries.
- Get the details right:
  - **One queue, newest at the head.** A new key is added at the head with its **visited** bit off. Nothing ever moves after that, except out.
  - **A hit sets the bit.** No unlinking, no relinking: that is why hits can skip the lock.
  - **The hand.** To evict, start at the hand (or at the tail, the oldest entry, if the hand is unset). While the entry there is visited, clear its bit and step towards the head; past the head, wrap to the tail. Evict the first unvisited entry and leave the hand on its newer neighbour.
  - **`remove`** of the entry under the hand moves the hand to that entry's newer neighbour.
- Know what interviewers probe: how SIEVE differs from CLOCK (same bit, different place for new keys), why it beats LRU on skewed traffic, where it loses (a hot set that moves), why its reads scale across threads, and what "lazy promotion" and "quick demotion" mean.
- Ready for: "Design an in-memory cache simpler than LRU", "LRU needs a lock on every read; fix that", "CLOCK vs LRU vs SIEVE", "Why does FIFO with a bit beat LRU?", "Your cache's hit ratio drops when a new product launches; why?".

**Run:** put Day 85's `TinyLab.java` in the same folder (the experiments compare against its ARC and W-TinyLFU), then `javac SieveLab.java TinyLab.java && java SieveLab` on JDK 21 (about 18 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, and the experiments). The timed part: `javac SieveLab.java TinyLab.java SieveTimed.java && java SieveTimed` (about 10 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `SieveLab` printed the same output on 6 runs (md5 `ccf04a6a`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks a capacity of 1, 2, 3, 5, 8, 20 or 150 and c + 1 to 4c keys, and makes 1 to 300 steps (1 to 3,000 when c = 150): a `get` (60% of steps; after a miss, a `put` 80% of the time), a `put` (35%) or a `remove` (5%).
  - **The model** is a second SIEVE written separately on an `ArrayList` (index 0 = oldest) with the hand as an index and the visited bits in a `HashSet`, so pointer mistakes in the linked list can't hide in both. Removing from the list shifts indices, so the model adjusts its hand by arithmetic, not by following links.
  - **Checked after every step:** the whole queue in order with every bit and the hand's position (`[1 (3*) 4]` means 1 is oldest, the hand is on 3, and 3 is visited), every `get` result, and the invariants (links both ways, map and list agree, size at most c, the hand on a live node).
  - 2,000 runs made 691,007 steps (414,844 gets, 442,867 puts, 34,534 removes) and 282,583 evictions.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **One unit of capacity per entry**, no sizes in bytes.
  - **The lab's `SieveCache` is single-threaded.** The timed program has a separate `ConcurrentSieve` (lock-free hits, locked misses) to measure the point of the design; it is not model-checked, only timed.
  - **No TTL.** `remove` exists; expiry would call it (section 11).
- **Things I changed after a run:**
  - **Tests 4 and 9 expected the wrong hand.** I wrote "[2 3 4]" for test 4, forgetting that after evicting 1 the hand stays on its newer neighbour, 2: the right answer is "[(2) 3 4]". Test 9 had the same slip ("[1 5 6]" for "[1 (5) 6]"). The code was right; the expected strings were not.
  - **Test 11 first failed for both caches.** The 5 hot keys were only ever requested after they had been evicted, so every request was a miss followed by a `put`, and a `put` of a new key leaves the bit off: SIEVE and LRU both missed all 2,495 times. A key has to be hit once to earn its bit. The test now reads each hot key once after inserting it; after that SIEVE never misses them and LRU misses all 2,500.
  - **The timed program first used 1,000,000 requests per thread** and took about 57 s, too close to my build script's 60 s limit; it now uses 250,000 per thread. The runs of the earlier version are not used; all the ranges below come from the final version.
- **What the runs showed (cache of 1,000):**
  - **Zipf 0.9 over 20,000 keys:** FIFO 43.3%, LRU 47.6%, CLOCK 48.9%, **SIEVE 56.3%**, ARC 55.8%, W-TinyLFU 56.9%, the offline optimum 67.0%. One bit, placed differently from CLOCK, gained 7.4 points over CLOCK.
  - **The same with scans:** SIEVE 41.9%, equal to ARC, against LRU's 34.9%.
  - **A loop over 1,200 keys:** 0.0% for every policy except W-TinyLFU (74.7%), which can refuse admission.
  - **1,500 hot keys that move every 50,000 requests:** SIEVE 56.7%, **9.0 points below LRU** (65.7%). Old hot keys sit behind the hand with their bits set; the hand stays among the newest keys and evicts the new hot keys before they are hit twice.
  - **Other sizes and skews:** SIEVE was within 1.8 points of W-TinyLFU on every Zipf run, and ahead of ARC at c = 100 (34.6% against 33.7%).
  - **The hand** looked at 1.00 to 1.41 entries per eviction on average: eviction is O(1) in practice, though one eviction can walk the whole queue.
  - **Timed, one thread:** SIEVE 30–37 ns a request, CLOCK 33–39 ns, LRU `LinkedHashMap` 38–46 ns.
  - **Timed, 8 threads, all hits:** SIEVE with lock-free hits 333–449 million requests a second; the same SIEVE behind one lock 2.8–4.1 million; LRU behind one lock 3.1–4.7 million.
- It builds on Day 10 (LRU and LFU caches), Day 84 (ARC) and Day 85 (W-TinyLFU), whose code and workloads are reused here unchanged, and Day 5 (concurrency in LLD).

---

## 1. Words you need today
> **In one line:** FIFO, visited bit, hand, CLOCK, lazy promotion, quick demotion, one-hit wonder.
>
> **Picture:** a queue of people on a bench, newest on the left. A guard walks from the right end towards the left with a stamp. Anyone who has been called on since he last passed gets their stamp rubbed off and stays seated; the first person without a stamp has to leave. The guard stops where he is and continues from there next time.

- **FIFO (first in, first out):** evict the entry that was inserted first, whatever happened since. Simple, but it throws out popular keys.
- **Visited bit:** one boolean per entry, set by a hit, cleared by the hand. It says "used at least once since the hand last looked".
- **Hand:** a pointer to the entry where the next eviction starts looking. In SIEVE it walks from the tail (oldest) towards the head (newest), then wraps back to the tail.
- **CLOCK (second chance):** the classic one-bit algorithm, from page replacement in operating systems. Slots in a ring and a hand; a new key takes the slot the hand stopped at, so it lands behind the hand and gets a full lap before it is looked at again. It approximates LRU.
- **Lazy promotion:** do as little as possible on a hit (here, set a bit), and decide later, at eviction time, what that hit was worth. LRU promotes eagerly: every hit moves the entry.
- **Quick demotion:** throw new entries out soon unless they prove themselves. In SIEVE the hand tends to sit among the newest entries, so a new key that is not hit quickly is the next to go.
- **One-hit wonder:** a key requested once and never again. Web traces are full of them; a cache that evicts them quickly has more room for the rest.
- **Hit ratio, Zipf, scan, Belady's optimum (OPT):** as on Days 84 and 85.

## 2. Requirements
> **In one line:** a fixed-size cache with O(1) average operations, a hit ratio at least as good as LRU on skewed traffic, and hits that don't need a lock.
>
> **Picture:** a cache a junior engineer can write from memory in 50 lines and that a senior engineer can't easily beat.

- **Functional:** `get(k)` returns the value or `null`; `put(k, v)`; `remove(k)`; `size()`; counts of hits, misses, evictions and hand steps.
- **Guarantees:**
  - **Refuses** a capacity under 1 and `null` values (test 1).
  - **Hits** return the value; misses return `null`; both are counted (test 2).
  - **A hit sets the bit and moves nothing** (test 3).
  - **Without bits, eviction is FIFO**, and the hand stops on the next entry (test 4).
  - **A visited entry survives** the hand with its bit cleared (test 5).
  - **The hand keeps its place** between evictions (test 6).
  - **All visited:** the hand clears every bit, wraps, and evicts the oldest (test 7).
  - **New entries start unvisited;** a `put` on a resident key replaces the value and sets the bit (test 8).
  - **`remove` under the hand** moves the hand to the newer neighbour (test 9).
  - **Invariants** hold over 20,000 random requests with removes (test 10).
  - **Scan resistance:** hot keys that have been hit once survive endless one-time keys where an LRU loses them every round (test 11).
  - **A `put` on a resident key never evicts;** `remove` reports whether the key was there (test 12).
- **Not required:** sizes in bytes, expiry, admission control, a lock-free eviction path.

## 3. Entities and responsibilities
> **In one line:** a node, a map from key to node, a doubly linked list, a hand, plus a literal model and the comparison caches.
>
> **Picture:** the bench, the guard, and a clipboard saying who sits where.

- **`SieveCache.Node<K, V>`:** `key`, `value`, `visited`, `prev` (the newer neighbour, towards the head) and `next` (the older one, towards the tail).
- **`SieveCache<K, V>`:** `map` (`HashMap<K, Node>`), `head`, `tail`, `hand`, counters. `get`, `put`, `add`, `evict`, `remove`, `addAtHead`, `unlink`, `lists`.
- **`Model`:** the same rules on an `ArrayList` of keys, a `HashSet` of visited keys and an index hand.
- **`check`:** walks the list both ways and compares it with the map.
- **`ClockCache<K>` and `fifoRatio`:** the comparison policies. **`TinyLab`** (Day 85, unchanged) supplies LRU, ARC, W-TinyLFU, OPT and the Zipf generator.

## 4. The flow
> **In one line:** a hit flips a bit; a miss evicts if full, then adds at the head; eviction walks the hand over visited entries, clearing them.
>
> **Picture:** the guard's rounds.

1. **`get(k)`:** look up the node. Missing: count a miss, return `null`. Found: count a hit, set `visited`, return the value.
2. **`put(k, v)` on a resident key:** store the new value, set `visited`. Nothing moves, nothing is evicted.
3. **`put(k, v)` on a new key:** if the cache holds c entries, evict one; then add the new node at the head with `visited = false`.
4. **Evict:**
   - `o` = the hand, or the tail if the hand is `null`.
   - While `o.visited`: clear it; `o` = `o.prev` (newer), or the tail if `o` was the head.
   - The hand = `o.prev` (may be `null`, which means "start at the tail next time"); unlink `o`; remove it from the map.
5. **`remove(k)`:** if the node is under the hand, move the hand to `node.prev`; unlink; remove from the map.

## 5. APIs
> **In one line:** the same map-like surface as Days 84 and 85.
>
> **Picture:** the front desk's four buttons, again.

- `SieveCache(int c)`: throws `IllegalArgumentException` for c < 1.
- `V get(K k)`: the value or `null`.
- `void put(K k, V v)`: throws `NullPointerException` for a `null` value (it would look like a miss).
- `boolean remove(K k)`: true if the key was resident.
- `int size()`.
- `String lists()`: the queue oldest first, `*` for visited, the hand's entry in brackets, for tests.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the guard's rule card.

1. **A hit sets a bit; it doesn't move the entry.** Moving it to the head turns SIEVE into an LRU with extra steps, and needs the list lock on every read (5 tests, 1,951 runs).
2. **The bit buys one more lap.** A hand that ignores it is FIFO: 43.3% on Zipf instead of 56.3% (6 tests, 1,604 runs).
3. **The hand keeps its place.** Restarting at the tail every time re-examines the old, proven entries first instead of the new ones near the hand (3 tests, 1,298 runs). Keeping the place is what makes demotion quick.
4. **An unset hand starts at the tail,** the oldest entry, not the head (6 tests, 1,619 runs).
5. **Past the head, the hand wraps to the tail.** Wrapping to the head would examine the newest entry twice and skip the old ones (1 test, 836 runs; it needs every entry to be visited, which is rarer).
6. **After an eviction the hand rests on the newer neighbour.** Moving it towards the tail sends it back over entries it has just cleared (7 tests, 1,619 runs).
7. **New entries start unvisited.** Otherwise every one-time key gets a free lap and the cache behaves like FIFO with delays (9 tests, all 2,000 runs).
8. **A `put` on a resident key stores the new value** (1 test, 1,784 runs: stale reads).
9. **A `put` on a resident key counts as an access** and sets the bit, as a `get` would (2 tests, 1,930 runs).
10. **A `put` on a resident key never evicts:** the cache isn't growing (2 tests, 1,881 runs).
11. **Evict first, then insert.** Inserting first lets the hand, if it sits at the head, evict the key that was just added (2 tests, 1,457 runs).
12. **Removing the entry under the hand moves the hand to its newer neighbour,** not back to the tail; otherwise a `remove` silently resets where the hand is (1 test, 547 runs). Leaving the hand on the removed node would be worse: it would point at a node that is no longer in the list, which `check` reports.

**Where SIEVE loses, by design:** one bit can't tell "hit once, long ago" from "hit a thousand times", and entries behind the hand aren't looked at again until the hand gets round to them. When the hot set moves, the old hot keys linger and the new ones are evicted quickly: 56.7% against LRU's 65.7% in the run above.

## 7. The full program
> **In one line:** the cache, CLOCK and FIFO, the literal model, the checker, the tests, the random runs and the experiments, in one file that uses Day 85's `TinyLab` for the other caches.
>
> **Picture:** the bench, the guard, the inspector's notebook and the visitor statistics.

```java
import java.util.*;
import java.util.function.Supplier;

public class SieveLab {
    static String BUG = "";                                                      // the planted bug for a mutant run ("" = the real design)
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }

    // ---------- SIEVE: a FIFO queue, one visited bit per entry, and a hand that keeps its place ----------
    static final class SieveCache<K, V> {
        static final class Node<K, V> { final K key; V value; boolean visited; Node<K, V> prev, next;   // prev = the newer neighbour (towards head), next = the older one (towards tail)
            Node(K k, V v) { key = k; value = v; } }
        final int c; final HashMap<K, Node<K, V>> map = new HashMap<>();
        Node<K, V> head, tail, hand;                                             // head = newest, tail = oldest; hand = where the next eviction starts looking (null = at the tail)
        long hits, misses, evictions, steps;                                     // steps = nodes the hand looked at
        SieveCache(int c) { if (c < 1) throw new IllegalArgumentException("capacity " + c); this.c = c; }

        V get(K k) {
            Node<K, V> n = map.get(k);
            if (n == null) { misses++; return null; }
            hits++;
            if (bug("a hit moves the entry to the head")) { unlink(n); addAtHead(n); } else n.visited = true;
            return n.value;
        }
        void put(K k, V v) {
            if (v == null) throw new NullPointerException("null value");
            Node<K, V> n = map.get(k);
            if (n != null) {                                                     // resident: a write is an access; nothing moves
                if (!bug("a put on a resident key keeps the old value")) n.value = v;
                if (!bug("a put on a resident key is not an access")) n.visited = true;
                if (bug("a put on a resident key evicts when full") && map.size() == c) evict();
                return;
            }
            if (bug("insert first, then evict")) { add(k, v); if (map.size() > c) evict(); return; }
            if (map.size() == c) evict();
            add(k, v);
        }
        void add(K k, V v) { Node<K, V> n = new Node<>(k, v); n.visited = bug("new entries start visited"); map.put(k, n); addAtHead(n); }
        void evict() {
            Node<K, V> o = hand != null && !bug("the hand restarts at the tail every time") ? hand : (bug("an unset hand starts at the head") ? head : tail);
            while (true) {
                steps++;
                if (!o.visited || bug("the hand ignores the visited bit")) break;
                o.visited = false;                                               // a second chance: clear the bit, keep the entry where it is
                o = o.prev != null ? o.prev : (bug("the hand wraps to the head") ? head : tail);   // towards the head; past the head, back to the tail
            }
            hand = bug("after an eviction the hand moves towards the tail") ? o.next : o.prev;   // the newer neighbour, or null (= start at the tail next time)
            unlink(o); map.remove(o.key); evictions++;
        }
        boolean remove(K k) {
            Node<K, V> n = map.remove(k); if (n == null) return false;
            if (n == hand) hand = bug("removing the hand's entry resets the hand") ? null : n.prev;   // the hand must not point at a node that is gone
            unlink(n); return true;
        }
        void addAtHead(Node<K, V> n) { n.prev = null; n.next = head; if (head != null) head.prev = n; head = n; if (tail == null) tail = n; }
        void unlink(Node<K, V> n) {
            if (n.prev != null) n.prev.next = n.next; else head = n.next;
            if (n.next != null) n.next.prev = n.prev; else tail = n.prev;
            n.prev = n.next = null;
        }
        int size() { return map.size(); }
        String lists() {                                                         // oldest first; * = visited; the hand's entry in brackets
            StringBuilder b = new StringBuilder("[");
            for (Node<K, V> n = tail; n != null; n = n.prev) { if (n != tail) b.append(' '); b.append(n == hand ? "(" : "").append(n.key).append(n.visited ? "*" : "").append(n == hand ? ")" : ""); }
            return b.append(']').toString();
        }
    }

    // ---------- CLOCK (second chance) and FIFO, for comparison ----------
    static final class ClockCache<K> {                                           // c slots in a ring; a new key takes the slot the hand stops at, then the hand moves past it
        final int c; final Object[] slot; final boolean[] ref; final HashMap<K, Integer> where = new HashMap<>(); int hand, used; long hits;
        ClockCache(int c) { this.c = c; slot = new Object[c]; ref = new boolean[c]; }
        boolean access(K k) {                                                    // true on a hit; a miss inserts
            Integer i = where.get(k); if (i != null) { ref[i] = true; hits++; return true; }
            if (used < c) { slot[used] = k; where.put(k, used); used++; return false; }
            while (ref[hand]) { ref[hand] = false; hand = (hand + 1) % c; }
            @SuppressWarnings("unchecked") K old = (K) slot[hand]; where.remove(old);
            slot[hand] = k; ref[hand] = false; where.put(k, hand); hand = (hand + 1) % c; return false;
        }
    }
    static double fifoRatio(int[] req, int c) { ArrayDeque<Integer> q = new ArrayDeque<>(); HashSet<Integer> in = new HashSet<>(); long h = 0;
        for (int k : req) { if (in.contains(k)) { h++; continue; } if (q.size() == c) in.remove(q.poll()); q.add(k); in.add(k); } return 100.0 * h / req.length; }

    // ---------- the model: SIEVE on an ArrayList (index 0 = oldest), the hand as an index ----------
    static final class Model {
        final int c; final ArrayList<Integer> keys = new ArrayList<>(); final HashMap<Integer, Integer> val = new HashMap<>(); final HashSet<Integer> vis = new HashSet<>(); int hand = -1;
        Model(int c) { this.c = c; }
        Integer get(int k) { if (!val.containsKey(k)) return null; vis.add(k); return val.get(k); }
        void put(int k, int v) {
            if (val.containsKey(k)) { val.put(k, v); vis.add(k); return; }
            if (keys.size() == c) {
                int i = hand >= 0 ? hand : 0;
                while (vis.contains(keys.get(i))) { vis.remove(keys.get(i)); i = i + 1 == keys.size() ? 0 : i + 1; }
                int gone = keys.remove(i); val.remove(gone); hand = i < keys.size() ? i : -1;   // the next newer entry slid into index i
            }
            keys.add(k); val.put(k, v);
        }
        void remove(int k) {
            int j = keys.indexOf(k); if (j < 0) return;
            keys.remove(j); val.remove(k); vis.remove(k);
            if (j == hand) hand = j < keys.size() ? j : -1; else if (j < hand) hand--;
        }
        String lists() {
            StringBuilder b = new StringBuilder("[");
            for (int i = 0; i < keys.size(); i++) { int k = keys.get(i); if (i > 0) b.append(' '); b.append(i == hand ? "(" : "").append(k).append(vis.contains(k) ? "*" : "").append(i == hand ? ")" : ""); }
            return b.append(']').toString();
        }
    }

    // ---------- the invariants ----------
    static String check(SieveCache<?, ?> s) {
        int n = 0; SieveCache.Node<?, ?> last = null; boolean handSeen = s.hand == null;
        for (SieveCache.Node<?, ?> x = s.head; x != null; x = x.next) {
            if (x.prev != last) return "broken prev link at " + x.key;
            if (s.map.get(x.key) != x) return "node " + x.key + " not in the map";
            if (x == s.hand) handSeen = true; last = x; if (++n > s.c + 1) return "cycle";
        }
        if (last != s.tail) return "tail is not the last node";
        if (n != s.map.size()) return "list has " + n + " nodes, map " + s.map.size();
        if (n > s.c) return "size " + n + " over capacity " + s.c;
        if (!handSeen) return "the hand points at a node that is not in the list";
        return null;
    }

    // ---------- the tests ----------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = e.getClass().getSimpleName() + ": " + e.getMessage(); }
        if (err == null) { passed++; if (!quiet) System.out.println("  PASS " + name); } else { failed++; if (!quiet) System.out.println("  FAIL " + name + ": " + err); }
    }
    static void put(SieveCache<Integer, String> s, int... ks) { for (int k : ks) s.put(k, "v" + k); }
    static void get(SieveCache<Integer, String> s, int... ks) { for (int k : ks) s.get(k); }
    static String want(SieveCache<Integer, String> s, String w) { String e = check(s); if (e != null) return e; return s.lists().equals(w) ? null : s.lists() + ", want " + w; }
    static void suite() {
        test("1. capacity 0 and null values are refused", () -> {
            try { new SieveCache<Integer, String>(0); return "capacity 0 accepted"; } catch (IllegalArgumentException e) { }
            try { new SieveCache<Integer, String>(2).put(1, null); return "null accepted"; } catch (NullPointerException e) { return null; } });
        test("2. hits return the value; misses return null; both are counted", () -> { SieveCache<Integer, String> s = new SieveCache<>(2); put(s, 1);
            return "v1".equals(s.get(1)) && s.get(2) == null && s.hits == 1 && s.misses == 1 ? null : "hits " + s.hits + " misses " + s.misses; });
        test("3. a hit sets the visited bit and moves nothing", () -> { SieveCache<Integer, String> s = new SieveCache<>(3); put(s, 1, 2, 3); get(s, 1); return want(s, "[1* 2 3]"); });
        test("4. with no visited bits, eviction is FIFO from the tail, and the hand stops at the next entry", () -> { SieveCache<Integer, String> s = new SieveCache<>(3); put(s, 1, 2, 3, 4); return want(s, "[(2) 3 4]"); });
        test("5. a visited tail survives with its bit cleared; the hand stops at the newer neighbour of the victim", () -> { SieveCache<Integer, String> s = new SieveCache<>(3);
            put(s, 1, 2, 3); get(s, 1); put(s, 4); return want(s, "[1 (3) 4]"); });
        test("6. the hand keeps its place: it evicts 4, newer than the unvisited 1 behind it", () -> { SieveCache<Integer, String> s = new SieveCache<>(3);
            put(s, 1, 2, 3); get(s, 1); put(s, 4); get(s, 3); put(s, 5); return want(s, "[1 3 5]"); });
        test("7. all visited: the hand clears every bit, wraps to the tail and evicts the oldest", () -> { SieveCache<Integer, String> s = new SieveCache<>(3);
            put(s, 1, 2, 3); get(s, 1, 2, 3); put(s, 4); return want(s, "[(2) 3 4]"); });
        test("8. new entries start unvisited; a put on a resident key replaces the value, sets the bit, moves nothing", () -> { SieveCache<Integer, String> s = new SieveCache<>(3);
            put(s, 1, 2, 3); s.put(1, "new"); String e = want(s, "[1* 2 3]"); if (e != null) return e; put(s, 4); e = want(s, "[1 (3) 4]"); if (e != null) return e;
            return "new".equals(s.map.get(1).value) ? null : "value " + s.map.get(1).value; });
        test("9. removing the hand's entry moves the hand to its newer neighbour", () -> { SieveCache<Integer, String> s = new SieveCache<>(3);
            put(s, 1, 2, 3); get(s, 1); put(s, 4); String e = want(s, "[1 (3) 4]"); if (e != null) return e;
            boolean r = s.remove(3); e = want(s, "[1 (4)]"); if (e != null) return e; put(s, 5, 6); return r ? want(s, "[1 (5) 6]") : "remove returned false"; });
        test("10. the invariants hold over 20,000 random requests (c = 10, 40 keys)", () -> { SieveCache<Integer, String> s = new SieveCache<>(10); Random r = new Random(86);
            for (int i = 0; i < 20_000; i++) { int k = r.nextInt(40); if (s.get(k) == null) s.put(k, "v"); if (r.nextInt(50) == 0) s.remove(r.nextInt(40)); String e = check(s); if (e != null) return "request " + i + ": " + e; }
            return null; });
        test("11. scan resistance: 5 hot keys, read once to set their bits and then once after every 8 one-time keys, all stay (c = 10; an LRU loses them every round)", () -> {
            SieveCache<Integer, String> s = new SieveCache<>(10); var l = lru(10); int fresh = 1_000, sMiss = 0, lMiss = 0;
            for (int h = 1; h <= 5; h++) { s.put(h, "v"); s.get(h); l.put(h, "v"); }
            for (int round = 0; round < 500; round++) {
                for (int j = 0; j < 8; j++) { int k = fresh++; if (s.get(k) == null) s.put(k, "v"); if (l.get(k) == null) l.put(k, "v"); }
                for (int h = 1; h <= 5; h++) { if (s.get(h) == null) { s.put(h, "v"); sMiss++; } if (l.get(h) == null) { l.put(h, "v"); lMiss++; } }
            }
            return sMiss == 0 && lMiss == 500 * 5 ? null : "hot misses: SIEVE " + sMiss + ", LRU " + lMiss; });
        test("12. a put on a resident key in a full cache evicts nothing; remove reports whether the key was there", () -> { SieveCache<Integer, String> s = new SieveCache<>(3);
            put(s, 1, 2, 3); s.put(2, "x"); String e = want(s, "[1 2* 3]"); if (e != null) return e;
            boolean a = s.remove(2), b = s.remove(9); return a && !b && s.size() == 2 && s.evictions == 0 ? null : a + " " + b + " size " + s.size() + " evictions " + s.evictions; });
    }
    static <K, V> LinkedHashMap<K, V> lru(int c) { return new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > c; } }; }
    static int failsOf(String mutant) { BUG = mutant; quiet = true; int f0 = failed, p0 = passed; suite(); int f = failed - f0; failed = f0; passed = p0; quiet = false; BUG = ""; return f; }
    static final String[] MUTANTS = { "a hit moves the entry to the head", "the hand ignores the visited bit", "the hand restarts at the tail every time", "an unset hand starts at the head",
        "the hand wraps to the head", "after an eviction the hand moves towards the tail", "new entries start visited", "a put on a resident key keeps the old value",
        "a put on a resident key is not an access", "a put on a resident key evicts when full", "insert first, then evict", "removing the hand's entry resets the hand" };

    // ---------- the model check ----------
    static String randomRun(long seed, long[] st) {
        Random r = new Random(seed); int[] cs = { 1, 2, 3, 5, 8, 20, 150 }; int c = cs[r.nextInt(cs.length)], keys = c + 1 + r.nextInt(3 * c);
        SieveCache<Integer, Integer> a = new SieveCache<>(c); Model m = new Model(c); int steps = 1 + r.nextInt(c == 150 ? 3_000 : 300);
        try {
            for (int step = 0; step < steps; step++) {
                st[0]++; int op = r.nextInt(20), k = r.nextInt(keys);
                if (op < 12) { Integer x = a.get(k), y = m.get(k); if (!Objects.equals(x, y)) return "step " + step + ": get " + k + " = " + x + ", want " + y; st[1]++;
                    if (x == null && r.nextInt(10) < 8) { int v = r.nextInt(1000); a.put(k, v); m.put(k, v); st[2]++; } }
                else if (op < 19) { int v = r.nextInt(1000); a.put(k, v); m.put(k, v); st[2]++; }
                else { a.remove(k); m.remove(k); st[3]++; }
                String e = check(a); if (e != null) return "step " + step + ": " + e;
                if (!a.lists().equals(m.lists())) return "step " + step + ": " + a.lists() + ", want " + m.lists();
            }
            st[4] += a.evictions;
        } catch (RuntimeException ex) { return ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = randomRun(sd, st[sd]); return res; }

    // ---------- experiments: hit ratios against Day 84's and Day 85's caches ----------
    static double[] sieveRatio(int[] req, int c) { SieveCache<Integer, Boolean> s = new SieveCache<>(c); for (int k : req) if (s.get(k) == null) s.put(k, true);
        return new double[] { 100.0 * s.hits / req.length, (double) s.steps / Math.max(1, s.evictions) }; }
    static double clockRatio(int[] req, int c) { ClockCache<Integer> k = new ClockCache<>(c); for (int x : req) k.access(x); return 100.0 * k.hits / req.length; }
    static void experiments() {
        int c = 1_000; Random r = new Random(84);                                // the same seed and workloads as Days 84 and 85
        int[] w1 = TinyLab.zipf(r, 300_000, 20_000, 0.9);
        int[] w2 = w1.clone(); int fresh = 1_000_000; for (int i = 10_000; i < w2.length; i += 20_000) for (int j = 0; j < 5_000 && i + j < w2.length; j++) w2[i + j] = fresh++;
        int[] w3 = new int[120_000]; for (int i = 0; i < w3.length; i++) w3[i] = i % 1_200;
        int[] w4 = new int[300_000]; for (int i = 0; i < w4.length; i++) w4[i] = (i / 50_000) * 10_000 + r.nextInt(1_500);
        int[] w5 = new int[300_000]; int[] z5 = TinyLab.zipf(r, 300_000, 20_000, 0.9); for (int i = 0; i < w5.length; i++) w5[i] = (i / 25_000) % 2 == 0 ? z5[i] : 500_000 + (i % 1_100);
        String[] names = { "Zipf 0.9 over 20,000 keys", "the same with a 5,000-key scan every 20,000", "a loop over 1,200 keys", "1,500 hot keys that move every 50,000", "Zipf and a 1,100-key loop, alternating" };
        int[][] ws = { w1, w2, w3, w4, w5 };
        System.out.println("hit ratios, cache of 1,000 entries, every miss followed by a put (the workloads of Days 84 and 85):");
        System.out.println("  workload                                       FIFO    LRU  CLOCK  SIEVE    ARC  W-TinyLFU    OPT   hand steps per eviction");
        for (int i = 0; i < ws.length; i++) { double[] s = sieveRatio(ws[i], c);
            System.out.printf("  %-44s %5.1f%% %5.1f%% %5.1f%% %5.1f%% %5.1f%%    %5.1f%%  %5.1f%%   %.2f%n", names[i], fifoRatio(ws[i], c), TinyLab.lruRatio(ws[i], c), clockRatio(ws[i], c), s[0],
                TinyLab.arcRatio(ws[i], c), TinyLab.tinyRatio(ws[i], c)[0], TinyLab.optRatio(ws[i], c), s[1]); }
        int[] small = TinyLab.zipf(new Random(7), 200_000, 20_000, 0.9);
        System.out.println("Zipf 0.9 at other cache sizes (200,000 requests):");
        for (int cc : new int[] { 100, 500, 2_000, 5_000 }) System.out.printf("  c = %,5d: FIFO %5.1f%%, LRU %5.1f%%, CLOCK %5.1f%%, SIEVE %5.1f%%, ARC %5.1f%%, W-TinyLFU %5.1f%%%n", cc,
            fifoRatio(small, cc), TinyLab.lruRatio(small, cc), clockRatio(small, cc), sieveRatio(small, cc)[0], TinyLab.arcRatio(small, cc), TinyLab.tinyRatio(small, cc)[0]);
        System.out.println("Zipf at other skews (200,000 requests over 20,000 keys, c = 1,000):");
        for (double sk : new double[] { 0.6, 0.8, 1.0, 1.2 }) { int[] z = TinyLab.zipf(new Random(86), 200_000, 20_000, sk);
            System.out.printf("  s = %.1f: FIFO %5.1f%%, LRU %5.1f%%, CLOCK %5.1f%%, SIEVE %5.1f%%, ARC %5.1f%%, W-TinyLFU %5.1f%%, OPT %5.1f%%%n", sk, fifoRatio(z, 1_000), TinyLab.lruRatio(z, 1_000),
                clockRatio(z, 1_000), sieveRatio(z, 1_000)[0], TinyLab.arcRatio(z, 1_000), TinyLab.tinyRatio(z, 1_000)[0], TinyLab.optRatio(z, 1_000)); }
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][5]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd + ": " + res[sd]; }
            System.out.printf("  %-48s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][5]; String[] res = runs(st); long[] stats = new long[5]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 5; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (capacities 1, 2, 3, 5, 8, 20, 150; c+1 to 4c keys; gets, puts and removes): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (gets %,d, puts %,d, removes %,d); evictions %,d%n", stats[0], stats[1], stats[2], stats[3], stats[4]);
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. capacity 0 and null values are refused
  PASS 2. hits return the value; misses return null; both are counted
  PASS 3. a hit sets the visited bit and moves nothing
  PASS 4. with no visited bits, eviction is FIFO from the tail, and the hand stops at the next entry
  PASS 5. a visited tail survives with its bit cleared; the hand stops at the newer neighbour of the victim
  PASS 6. the hand keeps its place: it evicts 4, newer than the unvisited 1 behind it
  PASS 7. all visited: the hand clears every bit, wraps to the tail and evicts the oldest
  PASS 8. new entries start unvisited; a put on a resident key replaces the value, sets the bit, moves nothing
  PASS 9. removing the hand's entry moves the hand to its newer neighbour
  PASS 10. the invariants hold over 20,000 random requests (c = 10, 40 keys)
  PASS 11. scan resistance: 5 hot keys, read once to set their bits and then once after every 8 one-time keys, all stay (c = 10; an LRU loses them every round)
  PASS 12. a put on a resident key in a full cache evicts nothing; remove reports whether the key was there
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  a hit moves the entry to the head                killed by 5 tests | random runs: fails 1,951 of 2,000; first: seed 1: step 3: [9 4 12], want [12* 9 4]
  the hand ignores the visited bit                 killed by 6 tests | random runs: fails 1,604 of 2,000; first: seed 1: step 14: [(9) 4* 6* 1 0 2 11 8], want [12 (4*) 6* 1 0 2 11 8]
  the hand restarts at the tail every time         killed by 3 tests | random runs: fails 1,298 of 2,000; first: seed 1: step 18: [12 4 6 (0) 2* 11 8 9], want [12* 4 6 (0) 2* 11 8 9]
  an unset hand starts at the head                 killed by 6 tests | random runs: fails 1,619 of 2,000; first: seed 1: step 14: [12* 9 4* 6* 1 0 2 8], want [12 (4*) 6* 1 0 2 11 8]
  the hand wraps to the head                       killed by 1 test  | random runs: fails   836 of 2,000; first: seed 1: step 46: [12 6 9 10* 5 11 4 8], want [(6) 9 10* 5 11 4 7 8]
  after an eviction the hand moves towards the tail killed by 7 tests | random runs: fails 1,619 of 2,000; first: seed 1: step 14: [(12) 4* 6* 1 0 2 11 8], want [12 (4*) 6* 1 0 2 11 8]
  new entries start visited                        killed by 9 tests | random runs: fails 2,000 of 2,000; first: seed 1: step 0: [12*], want [12]
  a put on a resident key keeps the old value      killed by 1 test  | random runs: fails 1,784 of 2,000; first: seed 1: step 9: get 12 = 904, want 302
  a put on a resident key is not an access         killed by 2 tests | random runs: fails 1,930 of 2,000; first: seed 1: step 19: [12* 4 6 (0) 2* 11 8 9], want [12* 4 6 (0) 2* 11 8* 9]
  a put on a resident key evicts when full         killed by 2 tests | random runs: fails 1,881 of 2,000; first: seed 1: step 17: [12* 4 6 (0) 2* 11 8], want [12* (4*) 6* 1 0 2* 11 8]
  insert first, then evict                         killed by 2 tests | random runs: fails 1,457 of 2,000; first: seed 1: step 25: [12* 4 6 2 8 9 1 (10)], want [12* 4 6 2 8 9 1 10]
  removing the hand's entry resets the hand        killed by 1 test  | random runs: fails   547 of 2,000; first: seed 1: step 74: [9* 10* 7 8 0* 11 4], want [9* 10* 7 8 (0*) 11 4]
  12/12 mutants killed
random runs (capacities 1, 2, 3, 5, 8, 20, 150; c+1 to 4c keys; gets, puts and removes): real design fails 0 of 2,000
  steps 691,007 (gets 414,844, puts 442,867, removes 34,534); evictions 282,583
hit ratios, cache of 1,000 entries, every miss followed by a put (the workloads of Days 84 and 85):
  workload                                       FIFO    LRU  CLOCK  SIEVE    ARC  W-TinyLFU    OPT   hand steps per eviction
  Zipf 0.9 over 20,000 keys                     43.3%  47.6%  48.9%  56.3%  55.8%     56.9%   67.0%   1.04
  the same with a 5,000-key scan every 20,000   32.0%  34.9%  35.7%  41.9%  41.9%     42.5%   50.2%   1.02
  a loop over 1,200 keys                         0.0%   0.0%   0.0%   0.0%   0.0%     74.7%   82.5%   1.00
  1,500 hot keys that move every 50,000         65.7%  65.7%  65.7%  56.7%  65.6%     60.3%   87.6%   1.41
  Zipf and a 1,100-key loop, alternating        21.4%  23.4%  24.0%  27.6%  27.8%     35.6%   75.3%   1.01
Zipf 0.9 at other cache sizes (200,000 requests):
  c =   100: FIFO  18.8%, LRU  22.0%, CLOCK  23.2%, SIEVE  34.6%, ARC  33.7%, W-TinyLFU  33.9%
  c =   500: FIFO  34.6%, LRU  38.7%, CLOCK  40.0%, SIEVE  48.8%, ARC  48.6%, W-TinyLFU  49.3%
  c = 2,000: FIFO  52.6%, LRU  57.0%, CLOCK  58.2%, SIEVE  63.4%, ARC  63.1%, W-TinyLFU  64.4%
  c = 5,000: FIFO  67.5%, LRU  71.5%, CLOCK  72.3%, SIEVE  74.8%, ARC  73.8%, W-TinyLFU  75.4%
Zipf at other skews (200,000 requests over 20,000 keys, c = 1,000):
  s = 0.6: FIFO  14.0%, LRU  15.5%, CLOCK  16.3%, SIEVE  22.8%, ARC  23.2%, W-TinyLFU  24.6%, OPT  42.1%
  s = 0.8: FIFO  30.7%, LRU  34.4%, CLOCK  35.6%, SIEVE  43.3%, ARC  43.3%, W-TinyLFU  44.5%, OPT  57.4%
  s = 1.0: FIFO  56.9%, LRU  61.3%, CLOCK  62.4%, SIEVE  68.0%, ARC  67.9%, W-TinyLFU  68.6%, OPT  76.1%
  s = 1.2: FIFO  80.6%, LRU  83.6%, CLOCK  84.2%, SIEVE  86.5%, ARC  86.6%, W-TinyLFU  86.9%, OPT  90.1%
```

## 8. How the built-in pieces work inside
> **In one line:** a `HashMap` finds the node in O(1) on average, hand-written links keep the order, and in the concurrent version a `ConcurrentHashMap` read plus one `volatile` write is a whole hit.
>
> **Picture:** the clipboard (the map) says which seat; the bench (the list) says in what order.

- **`HashMap.get` and `put`:** hash the key, spread the bits (`h ^ (h >>> 16)`), index a power-of-two table with `& (n − 1)`, walk the short chain (a red-black tree once a bin passes 8 entries). O(1) on average, O(log n) in the worst case per bin. Space: roughly 36 to 40 bytes per entry for the table slot and the `HashMap.Node` with compressed pointers, as I know it, plus our own `Node`.
- **Why I wrote the list by hand instead of using `LinkedHashMap`:** SIEVE needs to walk from any node towards the head and to remove from the middle while keeping a pointer (the hand). `LinkedHashMap` hides its links. A simple equivalent of `LinkedHashMap`'s access-order `get`, which shows why LRU needs a lock even to read:
  ```java
  V get(K k) { Node n = map.get(k); if (n == null) return null;
      unlink(n); linkAtTail(n);   // 4 to 6 pointer writes on every hit: a structural change
      return n.value; }
  ```
  SIEVE's `get` is `n.visited = true`: one write to the entry itself, nothing shared.
- **`unlink` and `addAtHead`:** O(1) each, 2 to 4 pointer writes; `head` and `tail` change only at the ends.
- **`evict`:** O(1) amortised in practice (1.00 to 1.41 hand steps per eviction above), O(c) for a single eviction in the worst case (every bit set). Each step past the first clears a bit that a hit (or a `put` on a resident key) set, so the total steps can't exceed evictions plus such accesses.
- **`ConcurrentHashMap.get` (timed program):** no lock; it reads the table with volatile semantics and walks the bin. A `put` locks only the bin it changes.
- **`volatile boolean visited`:** a write is visible to the evicting thread. The hit path reads first and writes only if the bit is off (`if (!x.visited) x.visited = true`): a hot entry's bit is usually already set, so 8 threads hitting it don't keep invalidating each other's copy of its cache line.
- **`ArrayDeque`, `HashSet` (FIFO):** `poll`, `add`, `contains` are O(1). **`boolean[]` (CLOCK):** one byte per slot.
- **`Integer` caching:** keys above 127 are separate objects, so the timed program boxes each key once before timing, as on Day 85.

## 9. Dry run of four tests
> **In one line:** follow the queue, the bits and the hand by hand; `(x)` marks the hand, `*` a visited entry, oldest on the left.
>
> **Picture:** the guard's working on the back of a ticket.

- **Test 5 (c = 3):** puts 1, 2, 3: `[1 2 3]`, hand unset. `get 1`: `[1* 2 3]`. `put 4`: full, so evict. The hand is unset, so start at the tail, 1: visited, clear it, step to 2. 2 is unvisited: evict it; the hand goes to 2's newer neighbour, 3. Add 4 at the head: `[1 (3) 4]`.
- **Test 6 (continuing):** `get 3`: `[1 (3*) 4]`. `put 5`: start at the hand, 3: visited, clear, step to 4. 4 is unvisited: evict it. 4 was the head, so the hand becomes `null`. Add 5: `[1 3 5]`. The unvisited 1 behind the hand survived, and the newer 4 went: quick demotion. A hand that restarts at the tail would have evicted 1.
- **Test 7 (c = 3):** `[1* 2* 3*]`. `put 4`: 1 cleared, 2 cleared, 3 cleared; 3 is the head, so wrap to the tail, 1, which is now unvisited: evict it. The hand goes to 2: `[(2) 3 4]`.
- **Test 9 (c = 3):** from `[1 (3) 4]`, `remove 3`: it is under the hand, so the hand moves to 3's newer neighbour, 4: `[1 (4)]`. `put 5`: room, no eviction: `[1 (4) 5]`. `put 6`: start at 4, unvisited, evict; the hand goes to 5: `[1 (5) 6]`. Had `remove` reset the hand, the eviction would have started at the tail and taken 1.
- **Why test 11 works:** after the 5 hot keys are hit once, the first scan keys make the hand clear their bits and then evict scan keys. From then on the hand sits on the oldest scan key; each eviction removes it and stops on the next one, and new keys are added beyond it at the head. The hand never needs to wrap back to the hot keys, so they stay whether or not they are re-read. (I printed the queue each step to confirm: from the sixth scan key on it is always `[1* 2* 3* 4* 5* (oldest scan key) …]`.) This is also exactly why SIEVE lost on the moving hot set.

## 10. Concurrency and time: what SIEVE costs, timed
> **In one line:** on one thread SIEVE is a little faster than a `LinkedHashMap` LRU; with 8 threads and only hits, lock-free SIEVE hits ran about a hundred times faster than a cache that takes a lock to read; with a third of requests missing, the gain is much smaller.
>
> **Picture:** the guard needs the bench to himself only when someone has to leave; people being called just raise a hand.

```java
import java.util.*;
import java.util.concurrent.*;

public class SieveTimed {                                                       // timed: one thread (SIEVE, CLOCK, LRU) and 8 threads (lock-free SIEVE hits against locked caches)
    static final int keys = 100_000, c = 10_000, n = 2_000_000, T = 8, perThread = 250_000; static int[] z, hot; static Integer[] boxed; static long hits;

    static final class ConcurrentSieve<K, V> {                                  // reads take no lock: a hit is a map lookup and one write of a flag; misses take the lock
        static final class Node<K, V> { final K key; volatile V value; volatile boolean visited; Node<K, V> prev, next; Node(K k, V v) { key = k; value = v; } }
        final ConcurrentHashMap<K, Node<K, V>> map = new ConcurrentHashMap<>(); final Object lock = new Object(); Node<K, V> head, tail, hand; final int cap;
        ConcurrentSieve(int cap) { this.cap = cap; }
        V get(K k) { Node<K, V> x = map.get(k); if (x == null) return null; if (!x.visited) x.visited = true; return x.value; }   // read before write: a hot entry's flag is set already, so no store
        void put(K k, V v) { synchronized (lock) {
            Node<K, V> x = map.get(k); if (x != null) { x.value = v; x.visited = true; return; }
            if (map.size() >= cap) evict();
            x = new Node<>(k, v); x.next = head; if (head != null) head.prev = x; head = x; if (tail == null) tail = x; map.put(k, x); } }
        void evict() { Node<K, V> o = hand != null ? hand : tail;
            while (o.visited) { o.visited = false; o = o.prev != null ? o.prev : tail; }
            hand = o.prev; if (o.prev != null) o.prev.next = o.next; else head = o.next; if (o.next != null) o.next.prev = o.prev; else tail = o.prev; map.remove(o.key); }
    }
    static final class LockedSieve<K, V> {                                       // the same SIEVE with one lock around everything
        final SieveLab.SieveCache<K, V> s; LockedSieve(int cap) { s = new SieveLab.SieveCache<>(cap); }
        synchronized V get(K k) { return s.get(k); } synchronized void put(K k, V v) { s.put(k, v); }
    }
    static final class LockedLru<K, V> { final LinkedHashMap<K, V> m; LockedLru(int cap) { m = SieveLab.lru(cap); }
        synchronized V get(K k) { return m.get(k); } synchronized void put(K k, V v) { m.put(k, v); } }

    static double sieve1() { SieveLab.SieveCache<Integer, Integer> s = new SieveLab.SieveCache<>(c); long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (s.get(k) == null) s.put(k, k); } long t1 = System.nanoTime(); hits = s.hits; return (t1 - t0) / (double) n; }
    static double clock1() { SieveLab.ClockCache<Integer> s = new SieveLab.ClockCache<>(c); long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) s.access(boxed[z[i]]); long t1 = System.nanoTime(); hits = s.hits; return (t1 - t0) / (double) n; }
    static double lru1() { LinkedHashMap<Integer, Integer> l = SieveLab.lru(c); long h = 0; long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) { Integer k = boxed[z[i]]; if (l.get(k) != null) h++; else l.put(k, k); } long t1 = System.nanoTime(); hits = h; return (t1 - t0) / (double) n; }

    interface Cache { Integer get(Integer k); void put(Integer k, Integer v); }
    static double threads(Cache cache, int[] req) throws Exception {                        // million requests a second, all 8 threads together
        ExecutorService ex = Executors.newFixedThreadPool(T); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < T; t++) { int base = t * perThread; fs.add(ex.submit(() -> { go.await();
            for (int i = 0; i < perThread; i++) { Integer k = boxed[req[base + i]]; if (cache.get(k) == null) cache.put(k, k); } return null; })); }
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> f : fs) f.get(); long t1 = System.nanoTime(); ex.shutdown();
        return (double) T * perThread / ((t1 - t0) / 1e3); }

    public static void main(String[] a) throws Exception {
        z = TinyLab.zipf(new Random(86), T * perThread, keys, 0.9); boxed = new Integer[keys]; for (int i = 0; i < keys; i++) boxed[i] = i;
        double sN = 0, cN = 0, lN = 0; long sH = 0, cH = 0, lH = 0;
        for (int round = 0; round < 8; round++) {                                // 8 rounds; the first 3 warm up the JIT and are not counted
            double x = sieve1(); sH = hits; double y = clock1(); cH = hits; double w = lru1(); lH = hits;
            if (round >= 3) { sN += x; cN += y; lN += w; }
        }
        System.out.printf("one thread, Zipf 0.9 over %,d keys, %,d requests, cache of %,d: SIEVE hits %.1f%%, CLOCK %.1f%%, LRU %.1f%%%n", keys, n, c, 100.0 * sH / n, 100.0 * cH / n, 100.0 * lH / n);
        System.out.printf("SIEVE: %.1f ns a request; CLOCK: %.1f ns; LRU (LinkedHashMap in access order): %.1f ns%n", sN / 5, cN / 5, lN / 5);
        hot = new int[T * perThread]; Random r5 = new Random(5); for (int i = 0; i < hot.length; i++) hot[i] = r5.nextInt(5_000);   // 5,000 keys in a cache of 10,000: all hits after the first touch
        for (int[] req : new int[][] { z, hot }) {
            double cs = 0, ls = 0, ll = 0;
            for (int round = 0; round < 4; round++) {                            // 4 rounds; the first one warms up and is not counted
                ConcurrentSieve<Integer, Integer> q = new ConcurrentSieve<>(c); LockedSieve<Integer, Integer> p = new LockedSieve<>(c); LockedLru<Integer, Integer> r = new LockedLru<>(c);
                double x = threads(new Cache() { public Integer get(Integer k) { return q.get(k); } public void put(Integer k, Integer v) { q.put(k, v); } }, req);
                double y = threads(new Cache() { public Integer get(Integer k) { return p.get(k); } public void put(Integer k, Integer v) { p.put(k, v); } }, req);
                double w = threads(new Cache() { public Integer get(Integer k) { return r.get(k); } public void put(Integer k, Integer v) { r.put(k, v); } }, req);
                if (round >= 1) { cs += x; ls += y; ll += w; }
            }
            System.out.printf("%d threads, %,d requests each, %s: SIEVE with lock-free hits %.1f million requests a second; SIEVE behind one lock %.1f; LRU behind one lock %.1f%n",
                T, perThread, req == z ? "the same Zipf stream" : "5,000 keys (all hits)", cs / 3, ls / 3, ll / 3);
        }
    }
}
```

Real output (JDK 21):

```text
one thread, Zipf 0.9 over 100,000 keys, 2,000,000 requests, cache of 10,000: SIEVE hits 66.7%, CLOCK 61.5%, LRU 60.4%
SIEVE: 31.7 ns a request; CLOCK: 35.7 ns; LRU (LinkedHashMap in access order): 42.3 ns
8 threads, 250,000 requests each, the same Zipf stream: SIEVE with lock-free hits 4.0 million requests a second; SIEVE behind one lock 2.3; LRU behind one lock 2.3
8 threads, 250,000 requests each, 5,000 keys (all hits): SIEVE with lock-free hits 353.2 million requests a second; SIEVE behind one lock 3.3; LRU behind one lock 3.3
```

- **Over 7 runs, one thread** (2,000,000 Zipf requests over 100,000 keys, cache of 10,000): SIEVE 30–37 ns a request, CLOCK 33–39 ns, LRU 38–46 ns. Hits: SIEVE 66.7%, CLOCK 61.5%, LRU 60.4%. SIEVE does less per hit (one store) and misses less often.
- **8 threads on the same Zipf stream** (250,000 requests each): lock-free SIEVE 4.0–4.5 million requests a second, SIEVE behind one lock 2.1–2.4, LRU behind one lock 2.1–2.4. A third of the requests miss, and every miss takes the one lock, so the gain is modest.
- **8 threads, all hits** (5,000 keys in a cache of 10,000): lock-free SIEVE 333–449 million a second against 2.8–4.1 and 3.1–4.7 for the locked caches. Hits never touch the lock; the locked caches serialise every read.
- **The race, and why it is acceptable:** a reader can set a bit just after the evicting thread checked it and evicted the node. The reader still returns the value it found; the entry is gone a moment later, which looks the same as a request that arrived a moment later. Bits are hints, not promises. The evicting thread also clears bits other threads may be setting; losing one such hit costs at most one lap.
- **Space:** one `boolean` and two pointers per entry, plus the map. No ghost keys (ARC keeps up to c), no sketch (W-TinyLFU's 128 KB for 10,000 entries).
- **One machine's numbers:** another CPU gives other numbers; the ratios are the point, and the all-hit number mostly shows that nothing is shared on the hit path.

## 11. Extensibility: likely follow-ups
> **In one line:** concurrency, more bits, sizes, TTLs, an adaptive guard against moving hot sets, and sharding.
>
> **Picture:** the bench in a bigger building.

- **Concurrent misses:** the timed version locks misses; striping by key hash into independent SIEVE shards (each with its own hand) removes most of that.
- **More than one bit:** a 2-bit counter (practice C5) makes the hand take one off per lap, so a key hit three times survives three laps; closer to frequency, at the cost of slower eviction of keys that were popular once.
- **Sizes in bytes:** evict until the new entry fits; the hand just keeps walking.
- **TTL:** check the expiry time on `get` and treat an expired entry as a miss (`remove` it); the hand can also evict expired entries on sight regardless of their bit.
- **Moving hot sets:** keep a small ghost list of recently evicted keys; a miss on a ghost key could insert it as visited (an idea from ARC and S3-FIFO, as I know them). It adds state, so measure it.
- **Admission:** put a TinyLFU filter (Day 85) in front if loops or scans of a bigger-than-cache set are common.

## 12. Common mistakes
> **In one line:** each of these is a planted bug above, or a line in the outputs.
>
> **Picture:** the guard's list of things never to do again.

1. **Moving the entry on a hit** (decision 1): you have rebuilt LRU, lock and all.
2. **Restarting the hand at the tail** (decision 3): you lose quick demotion.
3. **Inserting new keys at the hand, as CLOCK does:** a different algorithm; it scored 48.9% where SIEVE scored 56.3% on Zipf.
4. **New entries visited** (decision 7).
5. **Forgetting the hand in `remove`** (decision 12): a dangling pointer, or a hand that jumps back to the tail.
6. **Insert-then-evict** (decision 11): the newcomer can evict itself.
7. **Expecting a hit to rescue a key whose only requests were misses** (test 11's first version): a bit is earned by a hit.
8. **Assuming SIEVE always wins:** it lost 9.0 points to LRU on a moving hot set.

## 13. Every-corner checklist
> **In one line:** the cases a reviewer will ask about.
>
> **Picture:** the guard's pre-shift checklist.

- c = 1: every miss evicts the only entry; the hand is always `null` afterwards (covered by the random runs).
- The hand on the tail, on the head, on a removed node, and `null`.
- Every entry visited: one full lap, then the oldest goes (test 7).
- `put` on a resident key: value, bit, no move, no eviction (tests 8 and 12).
- `remove` of a key that isn't there returns false (test 12).
- `null` values refused; a `null` would look like a miss.
- Map and list in sync after every operation (`check`, every step of every random run).

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the flashcards for this day.

1. **What is SIEVE in one sentence?** A FIFO queue with a visited bit per entry and a hand that walks from old to new, clearing bits and evicting the first unvisited entry, staying where it stopped.
2. **How is it different from CLOCK?** Both use one bit and a hand. CLOCK puts a new key where the evicted one was, behind the hand, so the new key gets a full lap. SIEVE puts new keys at the head, beyond the hand, and the hand tends to stay among the newest keys, so new keys that aren't hit soon are evicted soon. On Zipf: CLOCK 48.9%, SIEVE 56.3%.
3. **Why can SIEVE beat LRU when it does less work?** LRU gives every new key a full trip down the list before it can be evicted, so one-hit wonders occupy space for a long time. SIEVE evicts them early (quick demotion) and keeps keys that have been hit at least once.
4. **Why does a hit need no lock?** It writes one bit on the entry and changes no shared structure. LRU's hit relinks the list, which must be done under a lock.
5. **What is the worst case for one eviction?** O(c): every entry visited, so the hand clears them all and wraps. Amortised, each step clears a bit that some hit set, so it is O(1) per request.
6. **Where does SIEVE do badly?** When popularity moves: old hot keys keep winning laps and new hot keys are demoted before their second hit. In the run: 56.7% against LRU's 65.7%.
7. **What happens to the hand on `remove`?** If it points at the removed node, it moves to that node's newer neighbour.
8. **Why evict before inserting?** If the hand is at the head, inserting first could make the new key the victim.
9. **Does a `put` on a resident key count as an access?** Yes, here: it sets the bit, like a `get`. It must not evict anything.
10. **What does SIEVE cost in memory?** Two pointers and a bit per entry, plus the map. No ghost entries, no counters.
11. **Name the two ideas behind SIEVE.** Lazy promotion (decide what a hit was worth only at eviction time) and quick demotion (evict new keys soon unless they prove themselves).
12. **When would you still pick W-TinyLFU?** When the workload has loops or large scans bigger than the cache, or when the extra points matter more than simplicity; it scored 74.7% on the loop where SIEVE scored 0.0%.

## 15. Scenario-based questions
> **In one line:** what you would do, and why.
>
> **Picture:** situations from on-call.

1. **"Our LRU cache's read path shows lock contention at 32 threads."** Replace it with SIEVE: hits become a map read and one bit write; keep a lock (or shards) only for misses. Measure: in the run, all-hit throughput rose from 3.1–4.7 to 333–449 million a second on 8 threads.
2. **"After a product launch our hit ratio fell for an hour."** A moving hot set is SIEVE's weak spot. Check whether the new keys are being evicted before their second hit (count evictions of keys younger than one lap). Options: a ghost list that lets a recently evicted key come back visited, a bigger cache, or a policy with a recency window (W-TinyLFU's window, or LRU).
3. **"A nightly batch job scans the whole catalogue through the cache."** SIEVE keeps keys that have been hit once (test 11), so the regulars survive; better still, let the batch job bypass the cache.
4. **"We need a cache in C with no dependencies, in an afternoon."** SIEVE: a hash table, a doubly linked list and a pointer. Fewer edge cases than ARC, no sketch to size.
5. **"Can we drop the linked list and use an array ring like CLOCK?"** Yes, with care: then new keys go into the slot the hand frees, which is CLOCK, a different and on this data worse policy. To keep SIEVE's behaviour in an array, keep insertion order and compact survivors as the hand passes, at the cost of copying.

## 16. Quick revision
> **In one line:** a FIFO, a bit, a hand that keeps its place; new keys at the head, unvisited; a hit sets the bit; evict the first unvisited entry from the hand towards the head.
>
> **Picture:** the guard with the stamp, walking right to left and stopping where he last stopped.

- **Hit:** set the bit. Nothing moves. No lock needed.
- **Miss:** evict if full, then add at the head with the bit off.
- **Evict:** from the hand (or the tail), clear visited entries while stepping towards the head, wrap at the head, evict the first unvisited one, leave the hand on its newer neighbour.
- **`remove`:** under the hand, move the hand to the newer neighbour.
- **Numbers (cache of 1,000, Zipf 0.9):** FIFO 43.3%, LRU 47.6%, CLOCK 48.9%, SIEVE 56.3%, ARC 55.8%, W-TinyLFU 56.9%, OPT 67.0%. Moving hot set: SIEVE 56.7%, LRU 65.7%.
- **Speed:** one thread 30–37 ns against LRU's 38–46 ns; 8 threads all hits: 333–449 against 3.1–4.7 million requests a second.
- **Practice:** [day-86-practice-problems.md](day-86-practice-problems.md): 6 change requests and 6 Java problems (FIFO, CLOCK, SIEVE with removes, Belady's optimum, SIEVE with 2-bit counters, LRU hits for every size in one pass).
