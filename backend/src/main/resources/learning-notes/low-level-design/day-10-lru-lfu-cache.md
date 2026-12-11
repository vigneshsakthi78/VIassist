# Day 10: Design an LRU/LFU Cache Library

**Goal:** build a small, reusable cache library: a thread-safe `Cache<K, V>` with a fixed capacity, a pluggable eviction policy (LRU and LFU, both O(1)), statistics, and eviction listeners, then prove the policies with exact tests and mutants.

**Run:** `java CacheLibraryLld.java` on JDK 21. **Practice set:** [Day 10 practice problems](day-10-practice-problems.md). The plain LRU algorithm also appears in the java-dsa track; today is about the *library design* around it.

---

## 1. Words you need today
> **In one line:** caching vocabulary.
>
> **Picture:** a small desk drawer holding the papers you use most, with the rest in a far cupboard.

| Word | Meaning |
|---|---|
| cache | a small fast store that keeps copies of data that is slow to get |
| hit / miss | the key was found / not found in the cache |
| capacity | the maximum number of entries |
| eviction | removing an entry to make room |
| eviction policy | the rule that picks which entry to evict |
| LRU | least recently used: evict the entry untouched for the longest time |
| LFU | least frequently used: evict the entry used the fewest times (ties: least recent) |
| FIFO | first in, first out: evict the oldest insert, ignoring reads |
| sentinel node | a dummy head/tail node in a linked list that removes null checks |
| read-through | on a miss, the caller (or cache) loads the value and stores it |
| hit ratio | hits ÷ (hits + misses) |
| TTL | time to live: an entry expires after a time (Day 20 and practice set) |

## 2. Requirements
> **In one line:** a generic, bounded, thread-safe cache with swappable eviction and visible statistics.
>
> **Picture:** the README of a small open-source library.

**Questions to ask:** Which policies? Is capacity in entries or bytes? Thread-safe? Null keys or values? TTL? Loader on miss? Metrics? Eviction callbacks?

**Functional (agreed):**

1. `Cache<K, V>` with `get`, `put`, `remove`, `size`, `stats`.
2. Capacity in entries, greater than 0. Null keys and values are rejected.
3. When full, inserting a **new** key evicts one entry chosen by the policy; updating an existing key never evicts.
4. LRU and LFU policies, both O(1) per operation; LFU ties go to the least recently used.
5. A miss does not change the policy state.
6. Statistics: hits, misses, evictions. Listeners are told each evicted key and value.

**Non-functional:** safe for many threads; the policy always tracks exactly the keys in the store (an invariant checked by tests).

**Out of scope:** TTL, loaders, size in bytes, write-back (practice set).

## 3. Entities and responsibilities
> **In one line:** the cache decides *when* to evict; the policy decides *who*.
>
> **Picture:** the librarian (cache) asks the rule book (policy) which book to remove from the full shelf.

| Class | Responsibility |
|---|---|
| `EvictionPolicy<K>` | `touched`, `added`, `removed`, `victim`, `tracked` |
| `LruPolicy<K>` | hash map + doubly linked list with sentinels; front = most recent |
| `LfuPolicy<K>` | key → count, count → keys in recency order (`LinkedHashSet`), `minFreq` |
| `Stats` | immutable snapshot of counters |
| `Cache<K, V>` | the store, capacity, statistics, listeners, the lock; calls the policy at the right moments |

## 4. Class diagram
> **In one line:** a generic cache composed with one policy strategy.
>
> **Picture:** a box with a removable rule cartridge.

```mermaid
classDiagram
    class Cache~K,V~ {
        -int capacity
        -Map~K,V~ store
        -EvictionPolicy~K~ policy
        -List evictionListeners
        +get(key) Optional~V~
        +put(key, value)
        +remove(key) boolean
        +size() int
        +stats() Stats
    }
    class EvictionPolicy~K~ {
        <<interface>>
        +touched(key)
        +added(key)
        +removed(key)
        +victim() K
        +tracked() int
    }
    class LruPolicy~K~ {
        -Map~K,Node~ nodes
        -Node head
        -Node tail
    }
    class LfuPolicy~K~ {
        -Map~K,Integer~ freq
        -Map~Integer,LinkedHashSet~ buckets
        -int minFreq
    }
    class Stats {
        +long hits
        +long misses
        +long evictions
    }
    Cache --> EvictionPolicy
    EvictionPolicy <|.. LruPolicy
    EvictionPolicy <|.. LfuPolicy
    Cache ..> Stats : creates
```

## 5. APIs
> **In one line:** the public surface a library user sees.
>
> **Picture:** the method list in the library's Javadoc.

| Method | Behaviour |
|---|---|
| `new Cache<>(capacity, policy)` | throws if capacity ≤ 0 |
| `get(key)` | `Optional` value; counts hit or miss; a hit tells the policy `touched` |
| `put(key, value)` | update in place (policy `touched`) or insert (evict first if full, then `added`) |
| `remove(key)` | `true` if removed; policy `removed` |
| `size()`, `stats()` | current entries; snapshot of counters |
| `evictionListeners` | observers called with `(key, value)` after each eviction |

## 6. How LRU is O(1)
> **In one line:** a hash map finds the node instantly, and a doubly linked list moves it to the front or removes the tail in constant time.
>
> **Picture:** a queue of people where anyone called by name steps to the front, and the person at the back leaves when the room is full.

```text
head <-> [most recent] <-> ... <-> [least recent] <-> tail
touched(k): unlink node k, push it right after head      O(1)
added(k):   new node right after head                    O(1)
victim():   tail.prev                                    O(1)
```

Sentinels `head` and `tail` mean `unlink` and `pushFront` never check for null. Java shortcut: `new LinkedHashMap<>(16, 0.75f, true)` with `removeEldestEntry` gives an LRU map in a few lines; in an interview, mention it, then show you can build it.

## 7. How LFU is O(1)
> **In one line:** keep a bucket of keys per use count, in recency order, and remember the smallest non-empty count.
>
> **Picture:** shelves labelled 1, 2, 3 uses; a book moves up one shelf each time it is read; evict from the lowest shelf, oldest first.

- `bump(k)`: move `k` from bucket `f` to bucket `f+1` (appended, so newest); if bucket `f` became empty and was the minimum, the minimum becomes `f+1`.
- `added(k)`: count 1, bucket 1, and **`minFreq = 1`** (a new key is always the least used). The "LFU minimum not reset" mutant forgets this and evicts a popular key.
- `victim()`: first key of bucket `minFreq`. After an explicit `remove`, the minimum bucket may be empty; `lowest()` repairs it from the bucket keys (rare, small).
- Ties: `LinkedHashSet` keeps insertion order inside a bucket, so the first key is the least recent among equals.

## 8. The full program
> **In one line:** the generic cache, both policies, a demo comparing them on one access pattern, 13 tests and 5 mutants.
>
> **Picture:** two identical drawers with different tidy-up rules, filled with the same papers.

```java
import java.util.*;                                            // Map, HashMap, LinkedHashSet, Optional
import java.util.function.*;                                   // Predicate, BiConsumer, Supplier

public class CacheLibraryLld {                                 // Day 10: a cache library with pluggable LRU and LFU eviction
    interface EvictionPolicy<K> {                              // decides WHO leaves; the cache decides WHEN
        void touched(K key);                                   // key was read or updated
        void added(K key);                                     // new key stored
        void removed(K key);                                   // key deleted by the cache
        K victim();                                            // the key to evict now
        int tracked();                                         // how many keys the policy knows (must equal cache size)
    }

    static class LruPolicy<K> implements EvictionPolicy<K> {  // least recently used, O(1) with a hash map + doubly linked list
        final class Node { K key; Node prev, next; Node(K k) { key = k; } } // list node
        final Map<K, Node> nodes = new HashMap<>();            // key -> node
        final Node head = new Node(null), tail = new Node(null); // sentinels: head.next = most recent, tail.prev = least recent
        LruPolicy() { head.next = tail; tail.prev = head; }    // empty list
        void unlink(Node n) { n.prev.next = n.next; n.next.prev = n.prev; } // cut out
        void pushFront(Node n) { n.next = head.next; n.prev = head; head.next.prev = n; head.next = n; } // most recent
        public void touched(K k) { Node n = nodes.get(k); unlink(n); pushFront(n); } // move to front
        public void added(K k) { Node n = new Node(k); nodes.put(k, n); pushFront(n); } // new = most recent
        public void removed(K k) { Node n = nodes.remove(k); if (n != null) unlink(n); } // forget
        public K victim() { return tail.prev.key; }            // least recent
        public int tracked() { return nodes.size(); }          // size check
    }

    static class LfuPolicy<K> implements EvictionPolicy<K> {  // least frequently used; ties broken by least recent; O(1)
        final Map<K, Integer> freq = new HashMap<>();          // key -> use count
        final Map<Integer, LinkedHashSet<K>> buckets = new HashMap<>(); // count -> keys in recency order (oldest first)
        int minFreq = 0;                                       // smallest count present
        void bump(K k) {                                       // count + 1
            int f = freq.get(k);                               // old count
            LinkedHashSet<K> b = buckets.get(f);               // old bucket
            b.remove(k);                                       // leave it
            if (b.isEmpty()) { buckets.remove(f); if (minFreq == f) minFreq = f + 1; } // bucket gone: maybe raise minFreq
            freq.put(k, f + 1);                                // new count
            buckets.computeIfAbsent(f + 1, x -> new LinkedHashSet<>()).add(k); // newest in its bucket
        }
        public void touched(K k) { bump(k); }                  // read or update counts as a use
        public void added(K k) { freq.put(k, 1); buckets.computeIfAbsent(1, x -> new LinkedHashSet<>()).add(k); minFreq = 1; } // new keys start at 1
        public void removed(K k) {                             // forget
            Integer f = freq.remove(k);                        // its count
            if (f == null) return;                             // unknown
            LinkedHashSet<K> b = buckets.get(f);               // its bucket
            b.remove(k);                                       // out
            if (b.isEmpty()) buckets.remove(f);                // tidy; minFreq fixed lazily in victim()
        }
        int lowest() {                                         // the smallest count that really has keys
            if (buckets.isEmpty()) throw new IllegalStateException("nothing to evict"); // guard: never loop on an empty policy
            if (!buckets.containsKey(minFreq)) minFreq = Collections.min(buckets.keySet()); // repair after removals, O(#buckets), rare
            return minFreq;                                    // usually O(1)
        }
        public K victim() { return buckets.get(lowest()).iterator().next(); } // oldest key (first) in the lowest bucket
        public int tracked() { return freq.size(); }           // size check
    }

    record Stats(long hits, long misses, long evictions) {}    // observability

    static class Cache<K, V> {                                 // the library's main class; thread-safe
        final int capacity;                                    // max entries
        final Map<K, V> store = new HashMap<>();               // the data
        final EvictionPolicy<K> policy;                        // injected strategy
        final List<BiConsumer<K, V>> evictionListeners = new ArrayList<>(); // observer: told about evictions
        long hits, misses, evictions;                          // counters, guarded by the lock
        Cache(int capacity, EvictionPolicy<K> policy) {        // constructor
            if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive"); // guard
            this.capacity = capacity; this.policy = policy;    // keep
        }
        synchronized Optional<V> get(K key) {                  // read
            Objects.requireNonNull(key, "key");                // no null keys
            V v = store.get(key);                              // look up
            if (v == null) { misses++; return Optional.empty(); } // miss: state unchanged
            hits++; policy.touched(key);                       // hit: recency/frequency update
            return Optional.of(v);                             // value
        }
        synchronized void put(K key, V value) {                // write
            Objects.requireNonNull(key, "key"); Objects.requireNonNull(value, "value"); // no nulls
            if (store.containsKey(key)) { store.put(key, value); policy.touched(key); return; } // update: no eviction
            if (store.size() == capacity) evictOne();          // full: make room first
            store.put(key, value); policy.added(key);          // insert
        }
        void evictOne() {                                      // remove the policy's victim
            K k = policy.victim();                             // who
            V v = store.remove(k);                             // gone
            policy.removed(k);                                 // policy forgets
            evictions++;                                       // count
            for (BiConsumer<K, V> l : List.copyOf(evictionListeners)) l.accept(k, v); // notify
        }
        synchronized boolean remove(K key) { if (store.remove(key) == null) return false; policy.removed(key); return true; } // explicit delete
        synchronized int size() { return store.size(); }       // entries
        synchronized Stats stats() { return new Stats(hits, misses, evictions); } // snapshot
        synchronized boolean consistent() { return policy.tracked() == store.size() && store.size() <= capacity; } // invariant
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // builds caches
        <K> EvictionPolicy<K> lru() { return new LruPolicy<>(); } // real LRU
        <K> EvictionPolicy<K> lfu() { return new LfuPolicy<>(); } // real LFU
        <K, V> Cache<K, V> cache(int cap, EvictionPolicy<K> p) { return new Cache<>(cap, p); } // real cache
    }
    static class LruGetNoRefresh extends Kit {                 // bug: reads do not refresh recency (that is FIFO)
        @Override <K> EvictionPolicy<K> lru() { return new LruPolicy<K>() { @Override public void touched(K k) { } }; } // no move to front
    }
    static class LfuTieMostRecent extends Kit {                // bug: tie broken by MOST recent
        @Override <K> EvictionPolicy<K> lfu() { return new LfuPolicy<K>() { @Override public K victim() { K last = null; for (K k : buckets.get(lowest())) last = k; return last; } }; } // newest in bucket
    }
    static class LfuNoMinReset extends Kit {                   // bug: minFreq not reset to 1 for a new key
        @Override <K> EvictionPolicy<K> lfu() { return new LfuPolicy<K>() { @Override public void added(K k) { freq.put(k, 1); buckets.computeIfAbsent(1, x -> new LinkedHashSet<>()).add(k); if (minFreq == 0) minFreq = 1; } }; } // stale minFreq
    }
    static class UpdateEvicts extends Kit {                    // bug: updating an existing key evicts as if new
        @Override <K, V> Cache<K, V> cache(int cap, EvictionPolicy<K> p) { return new Cache<K, V>(cap, p) { @Override synchronized void put(K k, V v) { if (store.size() == capacity) evictOne(); if (store.containsKey(k)) { store.put(k, v); policy.touched(k); } else { store.put(k, v); policy.added(k); } } }; } // evicts first
    }
    static class MissNotCounted extends Kit {                  // bug: misses missing from stats
        @Override <K, V> Cache<K, V> cache(int cap, EvictionPolicy<K> p) { return new Cache<K, V>(cap, p) { @Override synchronized Optional<V> get(K k) { V v = store.get(k); if (v == null) return Optional.empty(); hits++; policy.touched(k); return Optional.of(v); } }; } // no misses++
    }

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("LRU evicts the least recently used", k -> { Cache<String, Integer> c = k.cache(2, k.lru()); c.put("a", 1); c.put("b", 2); c.put("c", 3); return c.get("a").isEmpty() && c.get("b").isPresent(); }); // a oldest
        TESTS.put("LRU get refreshes recency", k -> { Cache<String, Integer> c = k.cache(2, k.lru()); c.put("a", 1); c.put("b", 2); c.get("a"); c.put("c", 3); return c.get("a").isPresent() && c.get("b").isEmpty(); }); // b now oldest
        TESTS.put("update keeps size and evicts nothing", k -> { Cache<String, Integer> c = k.cache(2, k.lru()); c.put("a", 1); c.put("b", 2); c.put("a", 10); return c.get("a").get() == 10 && c.get("b").isPresent() && c.stats().evictions() == 0; }); // in-place
        TESTS.put("LFU evicts the least frequently used", k -> { Cache<String, Integer> c = k.cache(2, k.lfu()); c.put("a", 1); c.put("b", 2); c.get("a"); c.get("a"); c.get("b"); c.put("c", 3); return c.get("b").isEmpty() && c.get("a").isPresent(); }); // a=3, b=2
        TESTS.put("LFU tie goes to the least recent", k -> { Cache<String, Integer> c = k.cache(2, k.lfu()); c.put("a", 1); c.put("b", 2); c.put("c", 3); return c.get("a").isEmpty() && c.get("b").isPresent(); }); // both count 1, a older
        TESTS.put("LFU new key resets the minimum to 1", k -> { Cache<String, Integer> c = k.cache(3, k.lfu()); c.put("a", 1); c.get("a"); c.get("a"); c.put("b", 2); c.put("c", 3); c.put("d", 4); return c.get("b").isEmpty() && c.get("a").isPresent(); }); // a=3, b=1, c=1: b (oldest count-1 key) must go, not a
        TESTS.put("capacity 1 works", k -> { Cache<Integer, Integer> c = k.cache(1, k.lru()); c.put(1, 1); c.put(2, 2); return c.size() == 1 && c.get(2).isPresent(); }); // edge
        TESTS.put("capacity 0 and null key rejected", k -> throwsIt(() -> k.cache(0, k.lru())) && throwsIt(() -> k.<String, Integer>cache(2, k.lru()).put(null, 1))); // guards
        TESTS.put("stats count hits, misses, evictions", k -> { Cache<String, Integer> c = k.cache(1, k.lru()); c.put("a", 1); c.get("a"); c.get("x"); c.put("b", 2); return c.stats().equals(new Stats(1, 1, 1)); }); // observability
        TESTS.put("eviction listener gets key and value", k -> { Cache<String, Integer> c = k.cache(1, k.lfu()); List<String> seen = new ArrayList<>(); c.evictionListeners.add((key, v) -> seen.add(key + "=" + v)); c.put("a", 1); c.put("b", 2); return seen.equals(List.of("a=1")); }); // observer
        TESTS.put("a miss changes nothing", k -> { Cache<String, Integer> c = k.cache(2, k.lru()); c.put("a", 1); c.put("b", 2); c.get("zzz"); c.put("c", 3); return c.get("a").isEmpty(); }); // a still evicted first
        TESTS.put("remove keeps the policy in sync", k -> { Cache<String, Integer> c = k.cache(2, k.lfu()); c.put("a", 1); c.put("b", 2); c.remove("a"); c.put("c", 3); c.put("d", 4); return c.consistent() && c.get("b").isEmpty(); }); // b evicted when d arrives
        TESTS.put("8 threads x 2000 ops: size and policy stay consistent", k -> { for (EvictionPolicy<Integer> p : List.of(k.<Integer>lru(), k.<Integer>lfu())) { Cache<Integer, Integer> c = k.cache(50, p); List<Thread> ts = new ArrayList<>(); for (int t = 0; t < 8; t++) { int seed = t; Thread th = new Thread(() -> { Random r = new Random(seed); for (int i = 0; i < 2000; i++) { int key = r.nextInt(200); if (r.nextBoolean()) c.put(key, i); else c.get(key); } }); ts.add(th); th.start(); } for (Thread th : ts) { try { th.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } Stats s = c.stats(); if (!c.consistent()) return false; if (s.hits() + s.misses() + s.evictions() == 0) return false; } return true; }); // invariant under load (only timing-independent checks, so mutant kill counts stay stable)
    }
    static int failures(Kit kit, boolean print) {              // run all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Kit kit = new Kit();                                   // real parts
        System.out.println("demo:");                           // same requests, two policies
        for (String name : List.of("LRU", "LFU")) {            // compare
            Cache<String, String> c = kit.cache(3, name.equals("LRU") ? kit.lru() : kit.lfu()); // capacity 3
            List<String> evicted = new ArrayList<>();          // what left
            c.evictionListeners.add((key, v) -> evicted.add(key)); // observer
            for (String key : List.of("home", "home", "home", "cart", "deal1", "deal2", "deal3")) { if (c.get(key).isEmpty()) c.put(key, "page:" + key); } // read-through: load on miss
            System.out.println("  " + name + ": evicted " + evicted + ", stats " + c.stats() + ", home cached = " + c.get("home").isPresent()); // results
        }
        System.out.println("tests on the real design:");       // checks
        int bad = failures(kit, true);                         // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("LRU get does not refresh", new LruGetNoRefresh()); // bug 1
        mutants.put("LFU tie evicts the newest", new LfuTieMostRecent()); // bug 2
        mutants.put("LFU minimum not reset", new LfuNoMinReset()); // bug 3
        mutants.put("update evicts like an insert", new UpdateEvicts()); // bug 4
        mutants.put("misses not counted", new MissNotCounted()); // bug 5
        for (var m : mutants.entrySet()) {                     // each
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  LRU: evicted [home, cart], stats Stats[hits=2, misses=5, evictions=2], home cached = false
  LFU: evicted [cart, deal1], stats Stats[hits=2, misses=5, evictions=2], home cached = true
tests on the real design:
  pass  LRU evicts the least recently used
  pass  LRU get refreshes recency
  pass  update keeps size and evicts nothing
  pass  LFU evicts the least frequently used
  pass  LFU tie goes to the least recent
  pass  LFU new key resets the minimum to 1
  pass  capacity 1 works
  pass  capacity 0 and null key rejected
  pass  stats count hits, misses, evictions
  pass  eviction listener gets key and value
  pass  a miss changes nothing
  pass  remove keeps the policy in sync
  pass  8 threads x 2000 ops: size and policy stay consistent
  13/13 passed
mutants (each must be killed by at least one test):
  LRU get does not refresh: killed by 1 test(s)
  LFU tie evicts the newest: killed by 3 test(s)
  LFU minimum not reset: killed by 1 test(s)
  update evicts like an insert: killed by 2 test(s)
  misses not counted: killed by 1 test(s)
```

## 9. Dry run of the demo
> **In one line:** the same seven requests with capacity 3; LRU throws away the popular page, LFU keeps it.
>
> **Picture:** a shopper who checks the home page often, then browses one-off deals.

Requests: `home, home, home, cart, deal1, deal2, deal3` (read-through: on a miss, put).

| Request | LRU contents (most recent first) | LFU counts | Note |
|---|---|---|---|
| home | home | home 1 | miss, put |
| home ×2 | home | home 3 | 2 hits |
| cart | cart, home | home 3, cart 1 | miss, put |
| deal1 | deal1, cart, home | + deal1 1 | miss, put (full) |
| deal2 | evict **home** → deal2, deal1, cart | evict **cart** (count 1, oldest) | miss |
| deal3 | evict **cart** → deal3, deal2, deal1 | evict **deal1** (count 1, oldest) | miss |

Both: 2 hits, 5 misses, 2 evictions. Afterwards `home` is cached only with LFU. This is the classic trade-off: LRU adapts quickly to new patterns but forgets popular items after a burst of one-off reads (a "scan"); LFU keeps popular items but can hold stale favourites for too long.

## 10. Extensibility: likely follow-ups
> **In one line:** new policies, TTL, loaders and size limits plug into the same design.
>
> **Picture:** extra cartridges for the cache box.

| Follow-up | Change |
|---|---|
| FIFO or random eviction | new `EvictionPolicy` (practice set: FIFO) |
| TTL per entry | store expiry with the value; expired = miss; lazy removal (practice set) |
| loading cache (`getOrLoad`) | a loader function called on a miss, once per key even under concurrency (practice set) |
| capacity by bytes | a weigher function; evict until total weight fits |
| write-through / write-back to a database | decorator around `put` |
| metrics export | read `stats()` periodically |
| distributed cache | consistent hashing across nodes (system-design topic) |

## 11. Concurrency
> **In one line:** every public method is `synchronized`, because even `get` changes the policy's internal lists.
>
> **Picture:** one librarian at the desk; readers queue briefly.

- A "read" is a write for LRU and LFU (it moves nodes or buckets), so a read-write lock does not help unless you relax the policy.
- The stress test runs 8 threads × 2000 random operations on both policies and checks the invariant `policy.tracked() == store.size() == capacity`.
- Scaling options: lock striping (several independent caches by key hash), buffered recency updates (Caffeine's approach), or approximate LRU (sampled eviction, as Redis does).

## 12. Common mistakes
> **In one line:** cache bugs that interviewers look for.
>
> **Picture:** a drawer that throws out the paper you just used.

- Updating an existing key counts as an insert and evicts something.
- `get` does not refresh recency (that makes FIFO, not LRU).
- LFU forgets to reset the minimum count for a new key.
- LFU ties broken by the wrong end of the bucket.
- Policy and store drift apart after `remove`.
- Evicting **after** inserting, so the new key can be its own victim when the policy sees it as oldest.
- Unsynchronized `get` because "reads are safe": not for LRU/LFU.
- O(n) eviction by scanning all entries.

## 13. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the library's release checklist.

- [ ] Capacity validated; null keys and values rejected.
- [ ] Insert when full evicts exactly one; update evicts none.
- [ ] LRU: get refreshes; victim is least recent.
- [ ] LFU: counts, tie by recency, minimum reset on insert, repair after remove.
- [ ] Miss changes nothing.
- [ ] Stats and listeners correct.
- [ ] Policy and store sizes always equal.
- [ ] Thread-safe; stress test.
- [ ] O(1) operations explained.

## 14. Interview questions with answers
> **In one line:** cache-library questions.
>
> **Picture:** the interviewer's checklist next to your code.

1. **Why separate the cache from the eviction policy?** Strategy pattern: the cache's bookkeeping stays the same; policies can be swapped or added.
2. **How is LRU O(1)?** Hash map to find the node, doubly linked list to move it or drop the tail.
3. **How is LFU O(1)?** Buckets by count with recency order, plus the minimum count.
4. **LRU vs LFU?** LRU suits recency-heavy access; LFU suits stable popularity. Scans hurt LRU; old favourites hurt LFU.
5. **Why must `get` be synchronized?** It changes the policy's lists; concurrent reads would corrupt them.
6. **What does `LinkedHashMap` give you?** Access-order iteration and `removeEldestEntry`: a ready LRU map.
7. **How do you test an eviction policy?** Exact sequences with known victims, ties, updates, removes, and invariant checks.
8. **What is a cache stampede?** Many threads miss the same key and all load it; fix with per-key single-flight loading.
9. **How do you add TTL?** Store expiry per entry; treat expired as a miss; remove lazily or with a sweeper.
10. **What is the hit ratio and why track it?** Hits over all lookups; it tells you whether the cache is useful and sized well.
11. **Why reject null values?** `get` returning `Optional.empty()` must mean "missing"; null values would be ambiguous.
12. **How would you limit by memory instead of count?** A weigher per entry and a total weight; evict until it fits.
13. **What is W-TinyLFU?** Caffeine's policy: a small LRU window plus a frequency sketch to admit only items likely to be reused.
14. **Why listeners on eviction?** To close resources, write back dirty data, or record metrics.

## 15. Scenario-based questions
> **In one line:** production situations.
>
> **Picture:** a dashboard with a falling hit-ratio line.

1. **"Hit ratio dropped after a nightly report job."** The job scans many one-off keys and flushes LRU; use LFU/W-TinyLFU or a separate cache for the job.
2. **"The cache returns stale prices."** Add TTL or invalidate on price change events.
3. **"CPU is high in the cache under load."** Lock contention; stripe the cache or use a concurrent library.
4. **"After deploy the database is hammered."** Cold cache plus stampede; warm the cache and use single-flight loading.
5. **"Memory grows although capacity is 10,000."** Entries are huge; limit by weight, not count.
6. **"We need to know what was evicted."** Eviction listeners with metrics or logs.
7. **"Two threads loaded the same expensive key."** `getOrLoad` with per-key futures (practice set).
8. **"The product wants 'recently viewed' per user."** A small LRU per user, bounded globally.

## 16. Quick revision
> **In one line:** the cache library on one screen.
>
> **Picture:** the cache box with its rule cartridge.

- Cache decides when; policy decides who.
- LRU: map + doubly linked list; LFU: count buckets + minFreq; ties least recent.
- Update never evicts; miss changes nothing; null rejected; stats and listeners.
- Synchronized because reads mutate policy state.
- Practice: [Day 10 practice problems](day-10-practice-problems.md).
